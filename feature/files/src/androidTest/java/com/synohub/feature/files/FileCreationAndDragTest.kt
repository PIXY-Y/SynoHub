package com.synohub.feature.files

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import coil.ImageLoader
import com.synohub.core.dsm.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** Production FilesScreen and its DSM wire calls; all data stays in this in-process fixture. */
class FileCreationAndDragTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    private class Fixture(private val admin: Boolean = true) {
        private val base = "https://files-fixture.invalid"
        private val profile = ServerProfile(username = "fixture", lanHost = "files-fixture.invalid")
        private val profiles = object : ProfileRepository {
            override val profileFlow = MutableStateFlow<ServerProfile?>(profile)
            override fun load() = profile
            override fun save(profile: ServerProfile) = Unit
            override fun clear() = Unit
        }
        private val endpoints = listOf("SYNO.API.Auth", "SYNO.Core.Share", "SYNO.Core.Storage.Volume",
            "SYNO.FileStation.Info", "SYNO.FileStation.List", "SYNO.FileStation.CreateFolder")
        private val registry = DsmApiRegistry().apply {
            val definition = endpoints.joinToString(",") {
                """"$it":{"path":"entry.cgi","minVersion":1,"maxVersion":7}"""
            }
            loadFromJson("""{"success":true,"data":{$definition}}""")
        }
        @Volatile var createdShare: JsonObject? = null
        @Volatile var subfolder: String? = null
        @Volatile var volumeReads = 0
        private val http = OkHttpClient.Builder().addInterceptor { chain ->
            val r = chain.request()
            check(r.url.host == "files-fixture.invalid")
            val f = r.body as? FormBody
            fun arg(name: String) = r.url.queryParameter(name) ?: f?.let { form ->
                (0 until form.size).firstOrNull { form.name(it) == name }?.let(form::value)
            }
            fun entry(name: String, parent: String, folder: Boolean) = buildJsonObject {
                put("name", name); put("path", "$parent/$name"); put("isdir", folder)
            }
            val data = when (arg("api") to arg("method")) {
                "SYNO.API.Auth" to "login" -> """{"sid":"fixture"}"""
                "SYNO.API.Info" to "query" -> buildJsonObject {
                    endpoints.forEach { put(it, buildJsonObject { put("path","entry.cgi"); put("minVersion",1); put("maxVersion",7) }) }
                }.toString()
                "SYNO.FileStation.Info" to "get" -> """{"is_manager":$admin}"""
                "SYNO.Core.Storage.Volume" to "list" -> {
                    assertEquals("\"internal\"", arg("location"))
                    volumeReads++
                    """{"volumes":[{"volume_path":"/volume1","display_name":"Primary","readonly":false},{"volume_path":"/volume2","display_name":"Secondary","readonly":false},{"volume_path":"/volume3","display_name":"Offline","readonly":true},{"volume_path":"/volumeUSB1","display_name":"USB"}]}"""
                }
                "SYNO.Core.Share" to "create" -> {
                    val share = Json.parseToJsonElement(checkNotNull(arg("shareinfo"))).jsonObject
                    assertEquals("POST", r.method)
                    assertEquals("1", arg("version"))
                    assertEquals(share.getValue("name").toString(), arg("name"))
                    createdShare = share
                    "{}"
                }
                "SYNO.FileStation.CreateFolder" to "create" -> {
                    assertEquals("2", arg("version"))
                    assertEquals("""["/QA"]""", arg("folder_path"))
                    subfolder = Json.parseToJsonElement(checkNotNull(arg("name"))).jsonArray.single().jsonPrimitive.content
                    "{}"
                }
                "SYNO.FileStation.List" to "list_share" -> buildJsonObject {
                    put("shares", buildJsonArray {
                        add(entry("QA", "", true))
                        createdShare?.getValue("name")?.jsonPrimitive?.content?.let { add(entry(it, "", true)) }
                    })
                }.toString()
                "SYNO.FileStation.List" to "list" -> buildJsonObject {
                    put("files", buildJsonArray {
                        for (i in 1..24) add(entry("file-${i.toString().padStart(2,'0')}", "/QA", false))
                        subfolder?.let { add(entry(it, "/QA", true)) }
                    })
                }.toString()
                else -> error("Unexpected fixture request")
            }
            Response.Builder().request(r).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"success":true,"data":$data}""".toResponseBody("application/json".toMediaType())).build()
        }.build()
        val client = DsmClient(registry, DsmSessionManager(profiles,registry,{base},{http}),{base},{http})
        fun model(context: ComponentActivity) = FilesViewModel(FileStationRepository(client), TransferManager(context, client, OperationTaskCenter()))
    }

    private fun setup(f: Fixture): FilesViewModel {
        val model = ui.runOnIdle { f.model(ui.activity) }
        val loader = ImageLoader(ui.activity)
        ui.setContent { MaterialTheme { FilesScreen(model, "https://files-fixture.invalid", loader) } }
        seen("QA")
        return model
    }

    private fun seen(label: String) = ui.waitUntil(10_000) { ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }

    @Test fun createsRootShareOnChosenVolumeAndNestedFolderWithoutMixingApis() {
        val f = Fixture()
        val model = setup(f)
        ui.onNodeWithContentDescription(bi("新建共享文件夹", "New shared folder"))
            .performSemanticsAction(SemanticsActions.OnClick) { it.invoke() }
        val primary = hasText("Primary", substring = true) and hasClickAction() and isEnabled()
        try {
            ui.waitUntil(10_000) { ui.onAllNodes(primary).fetchSemanticsNodes().isNotEmpty() }
        } catch (e: ComposeTimeoutException) {
            val roots = ui.onAllNodes(isRoot())
            fail("Volume not displayed after ${f.volumeReads} reads: " +
                roots.fetchSemanticsNodes().indices.joinToString("\n") { roots[it].printToString() })
        }
        ui.onNode(primary).performClick()
        ui.onNodeWithText("Offline").assertDoesNotExist()
        ui.onNodeWithText("USB").assertDoesNotExist()
        ui.onNodeWithText("Secondary").performClick()
        ui.onNodeWithText(bi("共享文件夹名称", "Shared folder name")).performTextInput("新共享")
        ui.onNodeWithText(bi("新建", "Create")).performClick()
        seen("新共享")
        assertEquals("/volume2", f.createdShare?.getValue("vol_path")?.jsonPrimitive?.content)
        ui.runOnIdle { model.loadPath("/QA") }
        seen("file-01")
        ui.onNodeWithContentDescription(bi("新建文件夹", "New folder")).performClick()
        ui.onNode(hasSetTextAction()).performTextInput("区域, 2026")
        ui.onNodeWithText(bi("确定", "OK")).performClick()
        ui.waitUntil(10_000) { model.uiState.value.items.any { it.name == "区域, 2026" } }
        assertEquals("区域, 2026", f.subfolder)
    }

    @Test fun nonAdministratorCannotSubmitRootCreation() {
        val f = Fixture(admin = false)
        setup(f)
        ui.onNodeWithContentDescription(bi("新建共享文件夹", "New shared folder")).performClick()
        // A dialog launched before first locale recomposition may format its async error
        // in either supported language. Verify the permissions message, not the startup order.
        val adminNotice = hasText("DSM 管理员账号", substring = true) or
            hasText("DSM administrator account", substring = true)
        ui.waitUntil(15_000) { ui.onAllNodes(adminNotice).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText(bi("新建", "Create")).assertIsNotEnabled()
        assertEquals(0, f.volumeReads)
        assertNull(f.createdShare)
    }

    @Test fun longPressDragAcrossListAndGridAddsEveryCrossedFileWithoutTogglingItBack() {
        val model = setup(Fixture())
        ui.runOnIdle { model.loadPath("/QA") }
        seen("file-03")
        val root = ui.onRoot()
        fun pos(label: String): Offset = ui.onNodeWithText(label).fetchSemanticsNode().boundsInRoot.center
        fun sweep(start: Offset, end: Offset) {
            root.performTouchInput { down(start) }
            ui.mainClock.advanceTimeBy(700)
            root.performTouchInput {
                moveTo(end, 45)
                moveTo(start, 45)
                up()
            }
        }
        val expected = (1..3).map { "/QA/file-0$it" }.toSet()
        sweep(pos("file-01"), pos("file-03"))
        ui.runOnIdle { assertEquals(expected, model.uiState.value.selectedPaths); model.clearSelection(); model.toggleViewMode() }
        seen("file-03")
        sweep(pos("file-01"), pos("file-03"))
        ui.runOnIdle { assertEquals(expected, model.uiState.value.selectedPaths) }
    }
}
