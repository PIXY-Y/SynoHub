package com.synohub.feature.files

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import coil.ImageLoader
import com.synohub.core.dsm.*
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class FileCloudEntryTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun rowMenuActionSheetAndMultiSelectPassFullNasPaths() {
        val base = "https://file-cloud.invalid"
        val profile = ServerProfile(username = "fixture", lanHost = "file-cloud.invalid")
        val profiles = object : ProfileRepository {
            override val profileFlow = MutableStateFlow<ServerProfile?>(profile)
            override fun load() = profile
            override fun save(profile: ServerProfile) = Unit
            override fun clear() = Unit
        }
        val registry = DsmApiRegistry().apply {
            loadFromJson("""{"success":true,"data":{"SYNO.API.Auth":{"path":"auth.cgi","minVersion":1,"maxVersion":7},"SYNO.FileStation.List":{"path":"entry.cgi","minVersion":1,"maxVersion":2}}}""")
        }
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val r = chain.request()
            val form = r.body as? FormBody
            val method = r.url.queryParameter("method") ?: form?.let { f ->
                (0 until f.size).firstOrNull { f.name(it) == "method" }?.let(f::value)
            }
            val data = when (method) {
                "login" -> """{"sid":"fixture"}"""
                "list_share" -> """{"shares":[{"name":"Fixture","path":"/Fixture","isdir":true}]}"""
                "list" -> """{"files":[{"name":"a.bin","path":"/Fixture/a.bin","isdir":false},{"name":"b.bin","path":"/Fixture/b.bin","isdir":false}]}"""
                else -> error("Unexpected fixture operation: $method")
            }
            Response.Builder().request(r).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"success":true,"data":$data}""".toResponseBody("application/json".toMediaType())).build()
        }.build()
        val client = DsmClient(registry, DsmSessionManager(profiles,registry,{base},{http}),{base},{http})
        val model = FilesViewModel(FileStationRepository(client), TransferManager(ui.activity, client))
        val images = ImageLoader(ui.activity)
        val requests = mutableListOf<List<String>>()
        ui.setContent { MaterialTheme { FilesScreen(model, base, images, onUploadToCloud = { requests.add(it) }) } }
        fun waitFor(text: String) = ui.waitUntil(8000) { ui.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        val action = bi("上传到网盘", "Upload to drive")
        waitFor("Fixture")
        ui.onNodeWithText("Fixture").performClick()
        waitFor("a.bin")
        ui.onAllNodesWithContentDescription("更多操作")[0].performClick()
        ui.onNodeWithText(action).performClick()
        ui.onNodeWithText("b.bin").performClick()
        ui.onNodeWithText(action).performClick()
        ui.onNodeWithText("a.bin").performTouchInput { longClick() }
        ui.onNodeWithText("b.bin").performClick()
        ui.onNodeWithText(action).performClick()
        ui.runOnIdle {
            assertEquals(listOf(listOf("/Fixture/a.bin"), listOf("/Fixture/b.bin"),
                listOf("/Fixture/a.bin","/Fixture/b.bin")), requests)
        }
    }
}
