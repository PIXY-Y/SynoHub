package com.synohub.feature.photos

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import coil.ImageLoader
import com.synohub.core.dsm.DsmApiRegistry
import com.synohub.core.dsm.DsmClient
import com.synohub.core.dsm.DsmSessionManager
import com.synohub.core.dsm.OperationTaskCenter
import com.synohub.core.dsm.ProfileRepository
import com.synohub.core.dsm.ServerProfile
import com.synohub.core.dsm.TransferManager
import com.synohub.core.dsm.bi
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class PhotoFolderSelectionActionsTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun folderLongPressAndDragThenBackLeavesTheFolderAndPhotosIntact() = withFolder { deletes ->
        selectPair()
        ui.runOnUiThread { ui.activity.onBackPressedDispatcher.onBackPressed() }
        ui.onAllNodesWithContentDescription(bi("已选", "Selected")).assertCountEquals(0)
        ui.onNodeWithText("fixture-folder").assertIsDisplayed()
        ui.onNodeWithContentDescription("fixture-1.jpg").assertIsDisplayed()
        ui.onNodeWithContentDescription("fixture-2.jpg").assertIsDisplayed()
        assertEquals(emptyList<String>(), deletes)
    }

    @Test fun folderBatchShowsMoveCopyAndDeletesOnlyAfterConfirmation() = withFolder { deletes ->
        selectPair()
        ui.onNodeWithContentDescription(bi("移动", "Move")).assertIsDisplayed()
        ui.onNodeWithContentDescription(bi("复制", "Copy")).assertIsDisplayed()
        ui.onNodeWithContentDescription(bi("删除", "Delete")).performClick()
        ui.onNodeWithText(bi("删除原始文件", "Delete originals")).assertIsDisplayed()
        assertEquals(emptyList<String>(), deletes)
        ui.onNode(hasText(bi("删除", "Delete")) and hasAnyAncestor(isDialog())).performClick()
        ui.waitUntil(8_000) { ui.onAllNodesWithContentDescription("fixture-1.jpg").fetchSemanticsNodes().isEmpty() }
        ui.onAllNodesWithContentDescription("fixture-2.jpg").assertCountEquals(0)
        assertEquals(listOf("[1,2]"), deletes)
    }

    private fun selectPair() {
        val first = ui.onNodeWithContentDescription("fixture-1.jpg")
        val second = ui.onNodeWithContentDescription("fixture-2.jpg")
        val grid = ui.onNode(
            SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex) and
                hasAnyDescendant(hasContentDescription("fixture-1.jpg"))
        )
        val origin = grid.fetchSemanticsNode().boundsInRoot.topLeft
        val from = first.fetchSemanticsNode().boundsInRoot.center - origin
        val to = second.fetchSemanticsNode().boundsInRoot.center - origin
        grid.performTouchInput { down(from) }
        ui.mainClock.advanceTimeBy(750)
        grid.performTouchInput { moveTo(to); up() }
        ui.onAllNodesWithContentDescription(bi("已选", "Selected")).assertCountEquals(2)
    }

    private fun withFolder(test: (List<String>) -> Unit) {
        val base = "https://folder-actions.invalid"
        val deletes = CopyOnWriteArrayList<String>()
        val registry = DsmApiRegistry().apply {
            val entries = listOf("SYNO.API.Auth", "SYNO.Foto.Browse.Folder", "SYNO.Foto.Browse.Item").joinToString(",") {
                """"$it":{"path":"entry.cgi","minVersion":1,"maxVersion":7}"""
            }
            loadFromJson("""{"success":true,"data":{$entries}}""")
        }
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals("folder-actions.invalid", request.url.host)
            val form = request.body as? FormBody
            fun param(name: String) = request.url.queryParameter(name) ?: form?.let { body ->
                (0 until body.size).firstOrNull { body.name(it) == name }?.let(body::value)
            }
            val data = when (param("api") to param("method")) {
                "SYNO.API.Auth" to "login" -> """{"sid":"fixture"}"""
                "SYNO.Foto.Browse.Folder" to "get" -> """{"folder":{"id":100}}"""
                "SYNO.Foto.Browse.Folder" to "list" -> if (param("id") == "100")
                    """{"list":[{"id":200,"name":"/fixture-folder"}]}""" else """{"list":[]}"""
                "SYNO.Foto.Browse.Item" to "list" -> if (param("folder_id") == "200")
                    """{"list":[{"id":1,"filename":"fixture-1.jpg","additional":{"folder":"/fixture-folder"}},
                        {"id":2,"filename":"fixture-2.jpg","additional":{"folder":"/fixture-folder"}}]}"""
                    else """{"list":[]}"""
                "SYNO.Foto.Browse.Item" to "delete" -> {
                    deletes.add(checkNotNull(param("id")))
                    "{}"
                }
                else -> error("Unexpected fixture request")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"success":true,"data":$data}""".toResponseBody("application/json".toMediaType())).build()
        }.build()
        val profile = object : ProfileRepository {
            override val profileFlow = MutableStateFlow<ServerProfile?>(ServerProfile(username = "fixture"))
            override fun load() = profileFlow.value
            override fun save(profile: ServerProfile) { profileFlow.value = profile }
            override fun clear() { profileFlow.value = null }
        }
        val client = DsmClient(registry, DsmSessionManager(profile, registry, { base }, { http }), { base }, { http })
        val loader = ImageLoader.Builder(ui.activity).okHttpClient(http).build()
        lateinit var viewModel: PhotosViewModel
        ui.runOnUiThread { viewModel = PhotosViewModel(PhotosRepository(client), TransferManager(ui.activity, client, OperationTaskCenter())) }
        try {
            ui.setContent { MaterialTheme { PhotoLibraryBrowser(viewModel, PhotoSpace.PERSONAL, 0L, base, loader, { _, _ -> }) {} } }
            val folder = ui.onNodeWithText("fixture-folder")
            ui.waitUntil(8_000) { runCatching { folder.fetchSemanticsNode() }.isSuccess }
            folder.performClick()
            ui.waitUntil(8_000) { ui.onAllNodesWithContentDescription("fixture-1.jpg").fetchSemanticsNodes().size == 1 }
            test(deletes)
        } finally { loader.shutdown() }
    }
}
