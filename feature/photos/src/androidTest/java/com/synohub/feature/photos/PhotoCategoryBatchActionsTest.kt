package com.synohub.feature.photos

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import coil.ImageLoader
import com.synohub.core.dsm.*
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

class PhotoCategoryBatchActionsTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun recentPhotosDragSelectThenBackAndDeleteInsideTheCategory() {
        val base = "https://category-test.invalid"
        val deletes = CopyOnWriteArrayList<String>()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            check(request.url.host == "category-test.invalid")
            val body = request.body as? FormBody
            fun param(key: String) = request.url.queryParameter(key) ?: body?.let {
                (0 until it.size).firstOrNull { i -> it.name(i) == key }?.let(it::value)
            }
            val data = when (param("api") to param("method")) {
                "SYNO.API.Auth" to "login" -> """{"sid":"category-fixture"}"""
                "SYNO.Foto.Browse.RecentlyAdded" to "list" -> """{"list":[
                    {"id":1,"filename":"Recent-1.jpg","additional":{"folder":"/test"}},
                    {"id":2,"filename":"Recent-2.jpg","additional":{"folder":"/test"}},
                    {"id":3,"filename":"Recent-3.jpg","additional":{"folder":"/test"}}]}"""
                "SYNO.Foto.Browse.Item" to "delete" -> { deletes += checkNotNull(param("id")); "{}" }
                else -> """{"list":[]}"""
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"success":true,"data":$data}""".toResponseBody("application/json".toMediaType())).build()
        }.build()
        val registry = DsmApiRegistry().apply { loadFromJson("""{"success":true,"data":{
            "SYNO.API.Auth":{"path":"entry.cgi","minVersion":1,"maxVersion":7},
            "SYNO.Foto.Browse.Item":{"path":"entry.cgi","minVersion":1,"maxVersion":7},
            "SYNO.Foto.Browse.RecentlyAdded":{"path":"entry.cgi","minVersion":1,"maxVersion":6}}}""") }
        val store = object : ProfileRepository {
            override val profileFlow = MutableStateFlow<ServerProfile?>(ServerProfile(username = "fixture"))
            override fun load() = profileFlow.value
            override fun save(profile: ServerProfile) { profileFlow.value = profile }
            override fun clear() { profileFlow.value = null }
        }
        val session = DsmSessionManager(store, registry, { base }, { http })
        val client = DsmClient(registry, session, { base }, { http })
        val vm = PhotosViewModel(PhotosRepository(client), TransferManager(ui.activity, client))
        val images = ImageLoader.Builder(ui.activity).okHttpClient { http }.build()
        var opened = 0
        ui.setContent { MaterialTheme { PhotoDiscovery(vm, PhotoSpace.PERSONAL, base, images, { _, _ -> opened++ }) } }
        ui.onNodeWithText(DiscoveryCategory.RECENT.title).performClick()
        ui.waitUntil(8_000) { ui.onAllNodesWithContentDescription("Recent-3.jpg").fetchSemanticsNodes().isNotEmpty() }

        val grid = ui.onNode(hasScrollAction() and hasAnyDescendant(hasContentDescription("Recent-1.jpg")))
        fun dragFirstRow() {
            grid.performTouchInput { down(Offset(width / 6f, width / 6f)) }
            ui.mainClock.advanceTimeBy(750)
            grid.performTouchInput { moveTo(Offset(width * 5f / 6f, width / 6f)); up() }
            ui.onAllNodes(isSelected() and hasContentDescription("Recent", substring = true)).assertCountEquals(3)
            assertEquals(0, opened)
        }

        dragFirstRow()
        ui.runOnUiThread { ui.activity.onBackPressedDispatcher.onBackPressed() }
        ui.onNodeWithContentDescription("Recent-3.jpg").assertIsDisplayed().assertIsNotSelected()
        ui.onNodeWithText(DiscoveryCategory.RECENT.title).assertIsDisplayed()

        dragFirstRow()
        ui.onNodeWithText(bi("移动", "Move")).assertIsDisplayed()
        ui.onNodeWithText(bi("删除", "Delete")).performClick()
        ui.onNode(hasText(bi("删除", "Delete")) and hasAnyAncestor(isDialog())).performClick()
        ui.waitUntil(8_000) { deletes.isNotEmpty() }
        ui.waitUntil(8_000) { ui.onAllNodesWithContentDescription("Recent-3.jpg").fetchSemanticsNodes().isEmpty() }
        assertEquals(listOf("[1,2,3]"), deletes.toList())
    }
}
