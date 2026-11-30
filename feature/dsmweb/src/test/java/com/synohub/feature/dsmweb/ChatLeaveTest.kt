package com.synohub.feature.dsmweb

import android.app.Application
import com.synohub.core.dsm.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

class ChatLeaveTest {
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun leavingUsesDisjoinAndReloadsJoinedChannelsFromTheServer() = runBlocking {
        val joined = AtomicBoolean(true)
        val requests = CopyOnWriteArrayList<String>()
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = request.body.readUtf8()
                val query = request.requestUrl!!
                val data = when {
                    "api=SYNO.API.Auth" in body -> """{"sid":"fixture"}"""
                    query.queryParameter("api") == "SYNO.Chat.Channel" && query.queryParameter("method") == "list" -> {
                        requests += "list:${query.queryParameter("version")}:${query.queryParameter("is_joined")}"
                        if (joined.get()) """{"channels":[{"channel_id":20,"type":"public"}]}""" else """{"channels":[]}"""
                    }
                    "api=SYNO.Chat.Channel.Named" in body -> {
                        val params = body.split("&").map { it.substringBefore("=") to it.substringAfter("=") }.toMap()
                        requests += listOf(request.method, params["api"], params["version"], params["method"], params["channel_id"]).joinToString(":")
                        if (params["version"] == "1" && params["method"] == "disjoin" && params["channel_id"] == "20") joined.set(false)
                        "{}"
                    }
                    else -> "{}"
                }
                return MockResponse().setBody("""{"success":true,"data":$data}""")
            }
        }
        server.start()
        Dispatchers.setMain(UnconfinedTestDispatcher())
        try {
            val store = object : ProfileRepository {
                override val profileFlow = MutableStateFlow<ServerProfile?>(ServerProfile())
                override fun load() = profileFlow.value
                override fun save(profile: ServerProfile) { profileFlow.value = profile }
                override fun clear() { profileFlow.value = null }
            }
            val registry = DsmApiRegistry().apply {
                loadFromJson("""{"success":true,"data":{
                    "SYNO.Chat.Channel":{"path":"entry.cgi","minVersion":1,"maxVersion":5},
                    "SYNO.Chat.Channel.Named":{"path":"entry.cgi","minVersion":1,"maxVersion":1},
                    "SYNO.Chat.Post":{"path":"entry.cgi","minVersion":1,"maxVersion":5},
                    "SYNO.Chat.User":{"path":"entry.cgi","minVersion":1,"maxVersion":3}}}""")
            }
            val endpoint = { server.url("/").toString().removeSuffix("/") }
            val http = OkHttpClient()
            val client = DsmClient(registry, DsmSessionManager(store, registry, endpoint, { http }), endpoint, { http })
            val app = object : Application() { override fun getApplicationContext() = this }
            val vm = ChatViewModel(ChatRepository(client), TransferManager(app, client))
            withTimeout(5000) {
                val channel = vm.uiState.first { it.channels.isNotEmpty() }.channels.single()
                vm.openChannel(channel)
                vm.leaveChannel(channel)
                val left = vm.uiState.first { it.infoMessage?.startsWith("已退出频道") == true }
                assertNull(left.selectedChannel)
                assertEquals(emptyList<ChatChannel>(), left.channels)
                assertEquals(listOf("list:5:true", "POST:SYNO.Chat.Channel.Named:1:disjoin:20", "list:5:true"), requests.toList())

                joined.set(true) // A fresh server membership must not be suppressed by local UI state.
                vm.refreshChannels()
                assertEquals(20L, vm.uiState.first { it.channels.isNotEmpty() }.channels.single().channelId)
            }
        } finally {
            Dispatchers.resetMain()
            server.shutdown()
        }
    }
}
