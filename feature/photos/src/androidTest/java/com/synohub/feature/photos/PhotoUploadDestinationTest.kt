package com.synohub.feature.photos

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.synohub.core.dsm.*
import com.synohub.feature.files.FileStationRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/** Files are entirely synthetic; the interceptor prevents network traffic. */
class PhotoUploadDestinationTest {
    @get:Rule val ui = createComposeRule()
    private val calls = CopyOnWriteArrayList<String>()
    private var result: String? = "not chosen"
    private val useFolder get() = bi("选此目录并挑照片", "Use this folder and pick photos")

    @Test fun personalPhotoLibraryIsTheDefaultEvenWhenBrowsingAChild() {
        display(PhotoSpace.PERSONAL)
        waitForValue("旅行")
        ui.onNodeWithText("/home/Photos").assertIsDisplayed()
        ui.onNodeWithText("Outside").assertDoesNotExist()
        ui.onNodeWithText(bi("↑ 上一级", "↑ Parent folder")).assertDoesNotExist()
        ui.onNodeWithText(bi("默认：PhotoLibrary（按年/月整理）", "Default: PhotoLibrary (group by year/month)")).performClick()
        ui.runOnIdle {
            assertNull("The default mode does not select a literal directory", result)
            assertEquals(listOf("list:/home/Photos"), calls.toList())
        }
    }

    @Test fun sharedRootCanStillBeSelectedExplicitly() {
        display(PhotoSpace.SHARED)
        waitForValue("旅行")
        ui.onNodeWithText("/photo").assertIsDisplayed()
        val ready = hasText(useFolder) and hasClickAction() and isEnabled()
        ui.waitUntil(6_000) { ui.onAllNodes(ready).fetchSemanticsNodes().isNotEmpty() }
        ui.onNode(ready).assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick) { it.invoke() }
        ui.runOnIdle { assertEquals("/photo", result) }
    }

    @Test fun sharedPickerCanCreateAndSelectANestedFolder() {
        display(PhotoSpace.SHARED)
        waitForValue("旅行")
        ui.onNodeWithText("旅行").performClick()
        waitForValue("/photo/旅行")
        ui.onNodeWithText(bi("新建文件夹", "New folder")).performClick()
        ui.onNodeWithText(bi("文件夹名称", "Folder name")).performTextInput("新建一组")
        ui.onNodeWithText(bi("创建", "Create")).performClick()
        waitForValue("/photo/旅行/新建一组")
        ui.waitUntil(6_000) { calls.contains("list:/photo/旅行/新建一组") }
        ui.onNodeWithText(useFolder).assertIsEnabled().performClick()
        ui.runOnIdle {
            assertEquals("/photo/旅行/新建一组", result)
            assertTrue(calls.contains("create:/photo/旅行/新建一组"))
            assertTrue(calls.all { it.substringAfter(':').let { path -> path == "/photo" || path.startsWith("/photo/") } })
        }
    }

    private fun waitForValue(text: String) = ui.waitUntil(6_000) { ui.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    private fun display(space: PhotoSpace) {
        val root = space.uploadFolder
        val base = "https://fixture.invalid"
        val registry = DsmApiRegistry().apply {
            val entries = listOf("API.Auth", "FileStation.List", "FileStation.CreateFolder").joinToString(",") {
                """"SYNO.$it":{"path":"entry.cgi","minVersion":1,"maxVersion":2}"""
            }
            loadFromJson("""{"success":true,"data":{$entries}}""")
        }
        val profiles = object : ProfileRepository {
            override val profileFlow = MutableStateFlow<ServerProfile?>(ServerProfile(username = "fixture"))
            override fun load() = profileFlow.value
            override fun save(profile: ServerProfile) { profileFlow.value = profile }
            override fun clear() { profileFlow.value = null }
        }
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val r = chain.request()
            check(r.url.host == "fixture.invalid")
            val f = r.body as? FormBody
            fun param(k: String) = r.url.queryParameter(k) ?: f?.let { (0 until it.size).firstOrNull { i -> it.name(i) == k }?.let(it::value) }
            fun singleString(k: String): String {
                val v = checkNotNull(param(k))
                return if (v.startsWith("[")) Json.parseToJsonElement(v).jsonArray.single().jsonPrimitive.content else v
            }
            val data = when (param("api")) {
                "SYNO.API.Auth" -> """{"sid":"local"}"""
                "SYNO.FileStation.List" -> {
                    val path = checkNotNull(param("folder_path"))
                    calls.add("list:$path")
                    if (path == root) """{"files":[{"name":"旅行","path":"$root/旅行","isdir":true},{"name":"Outside","path":"${root}Other/Outside","isdir":true}]}"""
                    else """{"files":[]}"""
                }
                "SYNO.FileStation.CreateFolder" -> {
                    calls.add("create:${singleString("folder_path")}/${singleString("name")}")
                    "{}"
                }
                else -> error("Unexpected scoped fixture request")
            }
            Response.Builder().request(r).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .header("Content-Type", "application/json")
                .body("""{"success":true,"data":$data}""".toResponseBody("application/json".toMediaType())).build()
        }.build()
        val dsm = DsmClient(registry, DsmSessionManager(profiles, registry, { base }, { http }), { base }, { http })
        val repo = FileStationRepository(dsm)
        ui.setContent { MaterialTheme { PhotoUploadDestination(repo, space, "$root/旅行", {}) { result = it } } }
    }
}

