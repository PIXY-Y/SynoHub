package com.synohub.feature.photos

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import coil.ImageLoader
import com.synohub.core.dsm.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger

class FavoriteGridGroupingTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun defaultsToDateThenGroupsByFolderWithoutLosingSelection() {
        val previousLanguage = AppLocale.language.value
        val previousSystem = if (AppLocale.isEnglish) "en" else "zh"
        ui.runOnIdle { AppLocale.update(AppLanguage.ZH) }
        val recent = Instant.parse("2024-12-21T12:00:00Z").epochSecond
        val older = Instant.parse("2024-11-20T12:00:00Z").epochSecond
        val favoriteReads = AtomicInteger(0)
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            check(request.url.host == "fixture.invalid")
            val form = request.body as? FormBody
            val method = request.url.queryParameter("method") ?: form?.let {
                (0 until it.size).firstOrNull { index -> it.name(index) == "method" }?.let(it::value)
            }
            val data = when (method) {
                "login" -> """{"sid":"local-fixture"}"""
                "list" -> if (request.url.queryParameter("favorite_only") == "true") {
                    favoriteReads.incrementAndGet()
                    // Return the older image first, in the same folder as one of the recent images.
                    """{"list":[
                        {"id":43,"filename":"43.jpg","time":$older,"additional":{"folder":"/出游/海边"}},
                        {"id":41,"filename":"41.jpg","time":$recent,"additional":{"folder":"/出游/海边"}},
                        {"id":42,"filename":"42.jpg","time":$recent,"additional":{"folder":"/出游/山路"}}
                    ]}"""
                } else """{"list":[]}"""
                "get" -> "{}"
                "delete", "set_favorite" -> error("Changing the grouping must not modify any photo")
                else -> "{}"
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"success":true,"data":$data}""".toResponseBody("application/json".toMediaType())).build()
        }.build()
        val registry = DsmApiRegistry().apply { loadFromJson("""{"success":true,"data":{
            "SYNO.Foto.Browse.Item":{"path":"entry.cgi","minVersion":1,"maxVersion":7},
            "SYNO.Foto.Thumbnail":{"path":"entry.cgi","minVersion":1,"maxVersion":2}}}""") }
        val profiles = object : ProfileRepository {
            override val profileFlow = MutableStateFlow<ServerProfile?>(ServerProfile(username = "grouping-fixture"))
            override fun load() = profileFlow.value
            override fun clear() { profileFlow.value = null }
            override fun save(profile: ServerProfile) { profileFlow.value = profile }
        }
        val base = "https://fixture.invalid"
        val session = DsmSessionManager(profiles, registry, { base }, { http })
        runBlocking { session.refreshSession() }
        val client = DsmClient(registry, session, { base }, { http })
        val model = PhotosViewModel(PhotosRepository(client), TransferManager(ui.activity, client, OperationTaskCenter()))
        val loader = ImageLoader.Builder(ui.activity).okHttpClient { http }.build()
        var openedId: Long? = null
        fun rowTop(node: SemanticsNodeInteraction): Float = node.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top
        fun assertUnder(file: String, header: String, otherHeader: String) {
            val group = rowTop(ui.onNodeWithText(header))
            val other = rowTop(ui.onNodeWithText(otherHeader))
            val tile = rowTop(ui.onNodeWithContentDescription(file))
            assertTrue("$file should be under $header, not $otherHeader", tile > group && (other < group || tile < other))
        }
        try {
            ui.setContent {
                MaterialTheme {
                    PhotoFavoriteBrowser(model, PhotoSpace.PERSONAL, base, loader) { items, index ->
                        openedId = items[index].id
                    }
                }
            }
            val recentTitle = "2024年12月21日"
            val oldTitle = "2024年11月20日"
            ui.waitUntil(8_000) { ui.onAllNodesWithText(recentTitle).fetchSemanticsNodes().size == 1 }
            ui.onNodeWithText("按日期").assertIsDisplayed()
            assertTrue(rowTop(ui.onNodeWithText(recentTitle)) < rowTop(ui.onNodeWithText(oldTitle)))
            assertUnder("41.jpg", recentTitle, oldTitle)
            assertUnder("42.jpg", recentTitle, oldTitle)
            assertUnder("43.jpg", oldTitle, recentTitle)

            ui.onNodeWithContentDescription("43.jpg").performTouchInput { longClick() }
            ui.onNodeWithContentDescription("43.jpg").assertIsSelected()
            ui.onNodeWithText("按文件夹").performClick()
            ui.onNodeWithText(recentTitle).assertDoesNotExist()
            assertUnder("41.jpg", "海边", "山路")
            assertUnder("43.jpg", "海边", "山路")
            assertUnder("42.jpg", "山路", "海边")
            ui.onNodeWithContentDescription("43.jpg").assertIsSelected().performClick()
            ui.onNodeWithContentDescription("43.jpg").assertIsNotSelected().performClick()
            ui.runOnIdle { assertEquals(43L, openedId) }

            ui.onNodeWithText("按日期").performClick()
            ui.onNodeWithText(recentTitle).assertIsDisplayed()
            ui.onNodeWithText("山路").assertDoesNotExist()
            assertEquals(1, favoriteReads.get())
        } finally {
            loader.shutdown()
            ui.runOnIdle { AppLocale.update(previousLanguage, previousSystem) }
        }
    }
}
