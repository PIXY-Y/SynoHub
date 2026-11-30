package com.synohub.feature.dashboard

import com.synohub.core.dsm.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class DashboardPowerScheduleTest {
    private val sunday = """{"id":19,"enabled":false,"hour":6,"min":15,"weekdays":"0","vendor":{"tag":7}}"""
    private val off = """{"id":55,"enabled":true,"hour":22,"min":1,"weekdays":"0,6"}"""
    private val additional = """{"id":99,"enabled":true,"hour":14,"min":0,"weekdays":"3"}"""
    private fun table(on: String = sunday, down: String = off) = """{"poweron_tasks":[$on],"poweroff_tasks":[$down]}"""
    private fun MockWebServer.reply(data: String) { enqueue(MockResponse().setBody("""{"success":true,"data":$data}""")) }
    private fun MockWebServer.service(): DashboardPowerSchedule {
        val store = object : ProfileRepository {
            override val profileFlow = MutableStateFlow<ServerProfile?>(ServerProfile())
            override fun load() = profileFlow.value
            override fun save(profile: ServerProfile) { profileFlow.value = profile }
            override fun clear() { profileFlow.value = null }
        }
        val registry = DsmApiRegistry().apply { loadFromJson(
            """{"success":true,"data":{"SYNO.Core.Hardware.PowerSchedule":{"path":"power.cgi","minVersion":1,"maxVersion":1}}}"""
        ) }
        val base = { url("/").toString().removeSuffix("/") }
        val http = OkHttpClient()
        reply("""{"sid":"fixture"}""")
        return DashboardPowerSchedule(DsmClient(registry, DsmSessionManager(store, registry, base, { http }), base, { http }))
    }
    private fun MockWebServer.popSave(): Map<String, JsonArray> {
        val req = takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/webapi/power.cgi", req.requestUrl!!.encodedPath)
        val form = ("http://localhost/?" + req.body.readUtf8()).toHttpUrl()
        assertEquals("SYNO.Core.Hardware.PowerSchedule", form.queryParameter("api"))
        assertEquals("1", form.queryParameter("version"))
        assertEquals("save", form.queryParameter("method"))
        return listOf("poweron_tasks","poweroff_tasks").associateWith { Json.parseToJsonElement(form.queryParameter(it)!!).jsonArray }
    }
    private fun row(raw: String) = Json.parseToJsonElement(raw)

    @Test fun editsSelectedRowAfterReorderAndPreservesIdsUnknownFieldsAndOtherArray() = runBlocking {
        MockWebServer().use { server ->
            val service = server.service()
            server.reply(table())
            val selected = service.load().first()
            assertEquals(PowerScheduleEntry(PowerScheduleAction.STARTUP,6,15,setOf(0),false), selected.entry)
            server.takeRequest() // login
            assertEquals("load", server.takeRequest().requestUrl!!.queryParameter("method"))
            server.reply(table("$additional,$sunday")); server.reply("{}")
            service.save(selected, selected.entry.copy(hour=7, minute=30, weekdays=setOf(6,0), enabled=true))
            server.takeRequest() // re-load
            val sent = server.popSave()
            assertEquals(listOf(row(additional), row("""{"id":19,"enabled":true,"hour":7,"min":30,"weekdays":"0,6","vendor":{"tag":7}}""")), sent["poweron_tasks"])
            assertEquals(listOf(row(off)), sent["poweroff_tasks"])
        }
    }

    @Test fun createsAndRemovesOnlyTheChosenShutdownRule() = runBlocking {
        MockWebServer().use { server ->
            val service = server.service()
            server.reply(table()); server.reply("{}")
            service.save(null, PowerScheduleEntry(PowerScheduleAction.SHUTDOWN,14,0,setOf(3)))
            server.takeRequest(); server.takeRequest()
            val sent = server.popSave()
            assertEquals(listOf(row(sunday)), sent["poweron_tasks"])
            assertEquals(listOf(row(off),row("""{"enabled":true,"hour":14,"min":0,"weekdays":"3"}""")), sent["poweroff_tasks"])
            server.reply(table(down="$off,$additional"))
            val selected = service.load().last()
            server.takeRequest()
            server.reply(table(down="$off,$additional")); server.reply("{}")
            service.remove(selected)
            server.takeRequest()
            val removed = server.popSave()
            assertEquals(listOf(row(off)), removed["poweroff_tasks"])
            assertEquals(listOf(row(sunday)), removed["poweron_tasks"])
        }
    }

    @Test fun staleSelectionOrIncompleteServerResponseNeverWrites() = runBlocking {
        MockWebServer().use { server ->
            val service = server.service()
            server.reply(table())
            val selected = service.load().first()
            server.reply(table(on=additional))
            assertTrue(runCatching { service.remove(selected) }.exceptionOrNull() is IllegalStateException)
            server.reply("""{"poweron_tasks":[]}""")
            assertTrue(runCatching { service.save(null, selected.entry) }.exceptionOrNull() is IllegalStateException)
            assertEquals(4, server.requestCount) // login and three reads, no save.
        }
    }
}
