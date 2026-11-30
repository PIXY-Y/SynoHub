package com.synohub.feature.dsmweb

import android.app.Application
import androidx.lifecycle.viewModelScope
import com.synohub.core.dsm.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

class ChatConversationTest {
    @Test fun hideActionWaitsForUnreadBadgeNotEveryChannelMessage() {
        fun badge(fields: String) = hasUnreadBadge(Json.parseToJsonElement("{$fields}").jsonObject)
        assertTrue(badge(""""type":"anonymous","unread":1"""))
        assertFalse(badge(""""type":"public","unread":3,"unread_mention":0"""))
        assertTrue(badge(""""type":"public","unread_mention":1"""))
        assertTrue(badge(""""type":"anonymous","unread_thread":{"12":1}"""))
    }
    private val peer = ChatUser(9, "peer", "同事", "human", "", "", 0)
    private val room = """{"channel_id":52,"type":"anonymous","members":[7,9]}"""

    @Test fun initiateOpensReturnedRoomEvenBeforeJoinedListIncludesIt() {
        val initiated = CopyOnWriteArrayList<Map<String, String?>>()
        val postRequests = CopyOnWriteArrayList<String?>()
        withChat({ api, method, params ->
            when (api to method) {
                "SYNO.Chat.Channel" to "list" -> """{"channels":[]}"""
                "SYNO.Chat.Channel.Anonymous" to "initiate" -> { initiated += params; room }
                "SYNO.Chat.Post" to "list" -> {
                    postRequests += params["channel_id"]
                    """{"posts":[]}"""
                }
                else -> "{}"
            }
        }) { vm ->
            vm.startDirectChat(peer)
            val opened = vm.uiState.first { it.selectedChannel != null && !it.isLoadingPosts }
            assertEquals(listOf(52L), opened.channels.map { it.channelId })
            assertEquals("同事", vm.displayChannelName(opened.selectedChannel!!))
            assertEquals(listOf("52"), postRequests.toList())
            val params = initiated.single()
            assertEquals("2", params["version"])
            assertEquals("[7,9]", params["user_ids"])
            assertEquals("false", params["encrypted"])
            assertEquals("[]", params["channel_key_encs"])

            vm.closeChannel()
            val list = vm.uiState.first { it.selectedChannel == null && !it.isLoadingChannels }
            assertEquals(52L, list.channels.single().channelId)
            vm.startDirectChat(peer)
            assertEquals(1, vm.uiState.first { it.selectedChannel != null }.channels.size)
        }
    }

    @Test fun hidingRemovesRoomAcrossReloadsAndExplicitReopenRestoresIt() {
        val hidden = AtomicBoolean(false)
        val calls = CopyOnWriteArrayList<String>()
        fun channel() = room.dropLast(1) + ""","last_hide_at":${if (hidden.get()) 83 else 0},"last_view_at":73}"""
        withChat({ api, method, params ->
            when (api to method) {
                "SYNO.Chat.Channel" to "list" -> """{"channels":[${channel()}]}"""
                "SYNO.Chat.Channel" to "hide", "SYNO.Chat.Channel" to "show" -> {
                    calls += "$method:${params["version"]}:${params["channel_id"]}"
                    hidden.set(method == "hide")
                    "{}"
                }
                "SYNO.Chat.Channel.Anonymous" to "initiate" -> channel()
                "SYNO.Chat.Post" to "list" -> """{"posts":[]}"""
                else -> "{}"
            }
        }) { vm ->
            val initial = vm.uiState.value.channels.single()
            vm.openChannel(initial)
            vm.uiState.first { !it.isLoadingPosts }
            vm.hideChannel(initial)
            vm.uiState.first { it.infoMessage.orEmpty().startsWith("已隐藏") && !it.isLoadingChannels }
            vm.refreshChannels()
            val hiddenList = vm.uiState.first { !it.isLoadingChannels }
            assertTrue(hiddenList.channels.isEmpty())
            assertNull(hiddenList.selectedChannel)

            vm.startDirectChat(peer)
            vm.uiState.first { it.selectedChannel?.channelId == 52L }
            assertEquals(listOf("hide:2:52", "show:2:52"), calls.toList())
            vm.closeChannel()
            assertEquals(52L, vm.uiState.first { !it.isLoadingChannels }.channels.single().channelId)
        }
    }

    @Test fun malformedInitiateDoesNotSelectAnUnrelatedConversationOrReportSuccess() {
        withChat({ api, method, _ ->
            if (api == "SYNO.Chat.Channel" && method == "list") """{"channels":[{"channel_id":23,"type":"anonymous","members":[7,9,10]}]}""" else "{}"
        }) { vm ->
            vm.startDirectChat(peer)
            val state = vm.uiState.first { it.errorMessage != null }
            assertNull(state.selectedChannel)
            assertNull(state.infoMessage)
            assertFalse(state.channels.single().isDirectMessage)
        }
    }

    @Test fun hiddenTimestampsAndUnreadActivityDetermineVisibilityNotMembership() {
        fun hidden(type: String, fields: String = "") = isHiddenFromConversationList(Json.parseToJsonElement(
            """{"channel_id":45,"type":"$type","last_hide_at":90,"last_view_at":${if (fields == "viewed") 91 else 90}${if (fields == "viewed") "" else fields}}"""
        ).jsonObject)
        assertTrue(hidden("anonymous"))
        assertFalse(hidden("anonymous", "viewed"))
        assertFalse(hidden("anonymous", ""","unread_thread":{"31":1}"""))
        assertFalse(hidden("anonymous", ""","unread":1"""))
        assertFalse(hidden("synobot"))
        assertTrue(hidden("private", ""","unread":1"""))
        assertFalse(hidden("private", ""","unread_mention":1"""))
        assertFalse(hidden("public", ""","unread":1,"preferences":{"notification_desktop":"all"}"""))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun withChat(
        respond: (api: String, method: String, params: Map<String, String?>) -> String,
        check: suspend (ChatViewModel) -> Unit
    ) = runBlocking {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val params = if (request.method == "POST") {
                    ("http://fixture/?" + request.body.readUtf8()).toHttpUrl()
                } else request.requestUrl!!
                val api = params.queryParameter("api").orEmpty()
                val method = params.queryParameter("method").orEmpty()
                val data = when (api) {
                    "SYNO.API.Auth" -> """{"sid":"fixture"}"""
                    "SYNO.Chat.User" -> when (method) {
                        "get" -> """{"user":{"user_id":7,"username":"me"}}"""
                        "list" -> """{"users":[{"user_id":9,"username":"peer","nickname":"同事"}]}"""
                        else -> "{}"
                    }
                    else -> respond(api, method, params.queryParameterNames.associateWith { params.queryParameter(it) })
                }
                return MockResponse().setBody("""{"success":true,"data":$data}""")
            }
        }
        server.start()
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val store = object : ProfileRepository {
            override val profileFlow = MutableStateFlow<ServerProfile?>(ServerProfile())
            override fun load() = profileFlow.value
            override fun save(profile: ServerProfile) { profileFlow.value = profile }
            override fun clear() { profileFlow.value = null }
        }
        val registry = DsmApiRegistry().apply {
            loadFromJson("""{"success":true,"data":{
                "SYNO.Chat.Channel":{"path":"entry.cgi","minVersion":1,"maxVersion":9},
                "SYNO.Chat.Channel.Anonymous":{"path":"entry.cgi","minVersion":1,"maxVersion":3},
                "SYNO.Chat.User":{"path":"entry.cgi","minVersion":1,"maxVersion":3},
                "SYNO.Chat.Post":{"path":"entry.cgi","minVersion":1,"maxVersion":8}}}""")
        }
        val endpoint = { server.url("/").toString().removeSuffix("/") }
        val http = OkHttpClient()
        val client = DsmClient(registry, DsmSessionManager(store, registry, endpoint, { http }), endpoint, { http })
        val app = object : Application() { override fun getApplicationContext() = this }
        val vm = ChatViewModel(ChatRepository(client), TransferManager(app, client))
        try {
            withTimeout(5000) {
                vm.uiState.first { !it.isLoadingChannels }
                check(vm)
            }
        } finally {
            vm.viewModelScope.cancel()
            Dispatchers.resetMain()
            server.shutdown()
        }
    }
}
