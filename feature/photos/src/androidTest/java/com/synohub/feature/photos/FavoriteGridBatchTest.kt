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
import org.junit.Rule
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList

class FavoriteGridBatchTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun oneButtonSubmitsAllIdsAndRetriesOnlyTheUnconfirmedTiles() {
        val writes = CopyOnWriteArrayList<String>()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val r = chain.request()
            val f = r.body as? FormBody
            fun param(key: String) = r.url.queryParameter(key) ?: f?.let {
                (0 until it.size).firstOrNull { i -> it.name(i) == key }?.let(it::value)
            }
            val data = when (param("method")) {
                "login" -> """{"sid":"local-fixture"}"""
                "list" -> """{"list":[{"id":41,"filename":"41.jpg"},{"id":42,"filename":"42.jpg"},{"id":43,"filename":"43.jpg"}]}"""
                "set_favorite" -> {
                    assertEquals("false", param("favorite"))
                    writes += param("id")!!
                    when (writes.size) {
                        1 -> """{"error_list":[42]}"""
                        2 -> throw IOException("fixture offline")
                        else -> "{}"
                    }
                }
                "delete" -> error("Removing favorites must not delete media")
                else -> "{}"
            }
            Response.Builder().request(r).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"success":true,"data":$data}""".toResponseBody("application/json".toMediaType())).build()
        }.build()
        val registry = DsmApiRegistry().apply { loadFromJson("""{"success":true,"data":{
            "SYNO.Foto.Browse.Item":{"path":"entry.cgi","minVersion":1,"maxVersion":7},
            "SYNO.Foto.Thumbnail":{"path":"entry.cgi","minVersion":1,"maxVersion":2}}}""") }
        val store = object : ProfileRepository {
            override val profileFlow = MutableStateFlow<ServerProfile?>(ServerProfile())
            override fun load() = profileFlow.value
            override fun clear() { profileFlow.value = null }
            override fun save(profile: ServerProfile) { profileFlow.value = profile }
        }
        val base = "https://fixture.invalid"
        val session = DsmSessionManager(store,registry,{base},{http})
        runBlocking { session.refreshSession() }
        val client = DsmClient(registry,session,{base},{http})
        val model = PhotosViewModel(PhotosRepository(client),TransferManager(ui.activity,client))
        val loader = ImageLoader.Builder(ui.activity).okHttpClient { http }.build()
        val remove = bi("取消收藏", "Remove favorites")
        ui.setContent { MaterialTheme { PhotoFavoriteBrowser(model,PhotoSpace.PERSONAL,base,loader) { _, _ ->
            error("A selected tile should not open")
        } } }
        fun awaitRows(matcher: SemanticsMatcher, size: Int) =
            ui.waitUntil(8_000) { ui.onAllNodes(matcher).fetchSemanticsNodes().size == size }
        awaitRows(hasContentDescription("41.jpg"), 1)
        ui.onNodeWithContentDescription("41.jpg").performTouchInput { longClick() }
        ui.onNodeWithContentDescription("42.jpg").performClick()
        ui.onNodeWithText(remove).performClick()
        awaitRows(hasContentDescription("41.jpg"), 0)
        ui.onNodeWithContentDescription("42.jpg").assertIsSelected()
        ui.onNodeWithContentDescription("43.jpg").assertIsNotSelected()
        ui.onNodeWithText(remove).performClick()
        awaitRows(hasText("fixture offline", substring = true), 1)
        ui.onNodeWithContentDescription("42.jpg").assertIsSelected()
        ui.onNodeWithText(remove).performClick()
        awaitRows(hasContentDescription("42.jpg"), 0)
        ui.onNodeWithContentDescription("43.jpg").assertExists()
        ui.onNodeWithText(remove).assertDoesNotExist()
        ui.onNodeWithContentDescription("43.jpg").performTouchInput { longClick() }
        ui.onNodeWithText(remove).performClick()
        awaitRows(hasText("${PhotoSpace.PERSONAL.label}还没有收藏的照片"), 1)
        ui.onNodeWithContentDescription("43.jpg").assertDoesNotExist()
        assertEquals(listOf("[41,42]","[42]","[42]","[43]"), writes.toList())
    }
}
