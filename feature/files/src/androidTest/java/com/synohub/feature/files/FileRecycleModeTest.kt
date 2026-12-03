package com.synohub.feature.files

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import coil.ImageLoader
import com.synohub.core.dsm.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/** Real Files UI and view model; all NAS calls are served in-process. */
class FileRecycleModeTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val a = "/Fixture/a.bin"
    private val b = "/Fixture/b.bin"
    private val live = CopyOnWriteArrayList(listOf(a,b))
    private val trash = CopyOnWriteArrayList<List<String>>()
    private val deletes = CopyOnWriteArrayList<List<String>>()

    private fun show(enabled: Boolean, deny: Set<String> = emptySet()) {
        val origin = "https://file-recycle.invalid"
        val profile = ServerProfile(username="fixture", lanHost="file-recycle.invalid")
        val profiles = object : ProfileRepository {
            override val profileFlow = MutableStateFlow<ServerProfile?>(profile)
            override fun load() = profile
            override fun save(profile:ServerProfile) = Unit
            override fun clear() = Unit
        }
        val registry = DsmApiRegistry().apply {
            val apis = listOf("SYNO.API.Auth", "SYNO.FileStation.List", "SYNO.FileStation.Delete")
            loadFromJson("""{"success":true,"data":{""" +
                apis.joinToString(",") { """"$it":{"path":"entry.cgi","minVersion":1,"maxVersion":7}""" } + "}}")
        }
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            val reply = if (req.url.encodedPath.endsWith("/recycle.cgi")) {
                val body = Buffer().let { buf -> req.body!!.writeTo(buf); Json.parseToJsonElement(buf.readUtf8()).jsonObject }
                val data = when (body.getValue("action").jsonPrimitive.content) {
                    "list" -> """{"central_storage":true,"items":[],"retention_days":0}"""
                    "trash" -> {
                        val paths = body.getValue("paths").jsonArray.map { it.jsonPrimitive.content }
                        trash.add(paths)
                        val rows = buildJsonArray {
                            for (path in paths) add(buildJsonObject {
                                put("path", path); put("ok", path !in deny)
                                if (path in deny) put("error","fixture: access denied") else live.remove(path)
                            })
                        }
                        """{"items":$rows}"""
                    }
                    else -> error("Unexpected recycle action")
                }
                """{"code":200,"data":$data}"""
            } else {
                val form = req.body as? FormBody
                fun param(k:String) = req.url.queryParameter(k) ?: form?.let { f ->
                    (0 until f.size).find { f.name(it) == k }?.let(f::value)
                }
                val data = when (param("method")) {
                    "login" -> """{"sid":"fixture"}"""
                    "list_share" -> """{"shares":[{"name":"Fixture","path":"/Fixture","isdir":true}]}"""
                    "list" -> """{"files":""" + buildJsonArray { live.forEach { path -> add(buildJsonObject {
                        put("name", path.substringAfterLast('/')); put("path", path); put("isdir",false)
                    }) } } + "}"
                    "delete" -> {
                        check(param("api") == "SYNO.FileStation.Delete")
                        val paths = Json.parseToJsonElement(checkNotNull(param("path"))).jsonArray.map { it.jsonPrimitive.content }
                        deletes.add(paths); live.removeAll(paths.toSet()); "{}"
                    }
                    else -> error("Unexpected DSM operation: " + param("method"))
                }
                """{"success":true,"data":$data}"""
            }
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK").header("Content-Type","application/json")
                .body(reply.toResponseBody("application/json".toMediaType())).build()
        }.build()
        val client = DsmClient(registry,DsmSessionManager(profiles,registry,{origin},{http}),{origin},{http})
        val vm = FilesViewModel(FileStationRepository(client),TransferManager(ui.activity,client))
        val images = ImageLoader(ui.activity)
        val recycle: ((List<String>)->Unit)? = if (!enabled) null else { paths ->
            vm.recycleFiles(paths, origin, checkNotNull(client.sessionManager.gatewayAccountScope()))
        }
        ui.setContent { MaterialTheme { FilesScreen(vm,origin,images,onRecycle=recycle) } }
        waitFor("Fixture"); ui.onNodeWithText("Fixture").performClick(); waitFor("a.bin")
    }

    private fun waitFor(label:String) = ui.waitUntil(8000) { ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
    private fun deleteFirst() {
        ui.onAllNodesWithContentDescription("更多操作")[0].performClick()
        ui.onNodeWithText("删除").performClick()
    }
    private fun deleteBoth() {
        ui.onNodeWithText("a.bin").performTouchInput { longClick() }
        ui.onNodeWithText("b.bin").performClick()
        ui.onNodeWithText("删除").performClick()
    }
    private fun waitForUpdatedDirectory() = ui.waitUntil(8000) {
        trash.isNotEmpty() && ui.onAllNodesWithText("a.bin").fetchSemanticsNodes().isEmpty() &&
            ui.onAllNodesWithText("b.bin").fetchSemanticsNodes().isNotEmpty()
    }

    @Test fun enabled_singleClickTrashesOnceAndRefreshesWithoutLeavingFiles() {
        show(enabled=true); deleteFirst()
        waitForUpdatedDirectory()
        ui.onNodeWithText("b.bin").assertIsDisplayed()
        assertEquals(listOf(listOf(a)), trash.toList())
        assertTrue(deletes.isEmpty())
    }

    @Test fun enabled_partialBatchDoesNotDeleteOrRetryTheFailedItem() {
        show(enabled=true, deny=setOf(b)); deleteBoth()
        waitForUpdatedDirectory()
        ui.onNodeWithText("b.bin").assertIsDisplayed()
        assertEquals(listOf(listOf(a,b)), trash.toList())
        assertEquals(listOf(b), live.toList())
        assertTrue(deletes.isEmpty())
    }

    @Test fun disabled_cancelDoesNothingAndConfirmationDeletesOnlyTheSelectedPaths() {
        show(enabled=false); deleteFirst()
        ui.onNodeWithText(bi("取消","Cancel")).performClick()
        assertTrue(deletes.isEmpty()); assertTrue(trash.isEmpty()); assertEquals(listOf(a,b),live.toList())
        deleteBoth()
        val confirm = ui.onNode(hasText(bi("永久删除","Delete permanently")) and hasClickAction())
        confirm.assertIsDisplayed()
        assertTrue(deletes.isEmpty())
        confirm.performClick()
        ui.waitUntil(8000) { deletes.isNotEmpty() }
        assertEquals(listOf(listOf(a,b)), deletes.toList()); assertTrue(trash.isEmpty())
    }
}
