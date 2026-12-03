package com.synohub.feature.photos

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import coil.ImageLoader
import com.synohub.core.dsm.*
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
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

class ViewerFavoriteTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun heartFollowsThePageAndConfirmedWritesWhileDetailsStillOpenOnSwipe() {
        val states = ConcurrentHashMap(mapOf(41L to false, 42L to true))
        val ratings = ConcurrentHashMap(mapOf(41L to 0, 42L to 0))
        val deny = AtomicBoolean(false)
        val failFirstRead = AtomicBoolean(true)
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            val form = req.body as? FormBody
            fun param(k: String) = req.url.queryParameter(k) ?: form?.let { f ->
                (0 until f.size).firstOrNull { f.name(it) == k }?.let { f.value(it) }
            }
            val id = param("id")?.trim('[', ']')?.toLongOrNull()
            val data = when (param("method")) {
                "login" -> """{"sid":"local-fixture"}"""
                "get" -> """{"list":[{"id":$id,"additional":{"favorite":${states[id] == true},"rating":${ratings[id] ?: 0}}}]}"""
                "set_favorite" -> if (deny.get()) """{"error_list":[$id]}""" else {
                    states[requireNotNull(id)] = param("favorite").toBoolean()
                    "{}"
                }
                "set" -> if (deny.get()) """{"error_list":[$id]}""" else {
                    ratings[requireNotNull(id)] = param("rating")?.toIntOrNull() ?: 0
                    "{}"
                }
                else -> """{"list":[]}"""
            }
            val body = if (param("method") == "get" && failFirstRead.compareAndSet(true,false))
                """{"success":false,"error":{"code":105}}""" else """{"success":true,"data":$data}"""
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toResponseBody("application/json".toMediaType())).build()
        }.build()
        val store = object : ProfileRepository {
            override val profileFlow = MutableStateFlow<ServerProfile?>(ServerProfile())
            override fun load() = profileFlow.value
            override fun clear() { profileFlow.value = null }
            override fun save(profile: ServerProfile) { profileFlow.value = profile }
        }
        val registry = DsmApiRegistry().apply { loadFromJson("""{"success":true,"data":{
            "SYNO.Foto.Browse.Item":{"path":"entry.cgi","minVersion":1,"maxVersion":7}}}""") }
        val base = "https://fixture.invalid"
        val session = DsmSessionManager(store,registry,{ base },{ http })
        runBlocking { session.refreshSession() }
        val client = DsmClient(registry,session,{ base },{ http })
        val model = PhotosViewModel(PhotosRepository(client),TransferManager(ui.activity,client))
        val images = listOf(41L,42L,43L).map {
            PhotoItem(it,"photo-$it.jpg",20,0,"photo","",0,PhotoSpace.PERSONAL, receivedAlbum = it == 43L)
        }
        val loader = ImageLoader.Builder(ui.activity).build()
        val add = bi("加入收藏夹","Add to favorites")
        val remove = bi("取消收藏","Remove from favorites")
        fun awaitHeart(label: String) {
            ui.waitUntil(8_000) { ui.onAllNodesWithContentDescription(label).fetchSemanticsNodes().size == 1 }
        }
        val dismissed = java.util.concurrent.atomic.AtomicLong()
        ui.setContent { MaterialTheme { PhotoViewerDialog(base,images,0,model,loader,{}, { dismissed.set(it.id) }) } }
        val retry = bi("重试读取收藏状态","Retry loading favorite status")
        awaitHeart(retry)
        ui.onNodeWithContentDescription(retry).performClick()
        awaitHeart(add)
        ui.onNodeWithContentDescription(add).assertIsOff().performClick()
        awaitHeart(remove)
        assertEquals(true,states[41L])
        ui.onNodeWithContentDescription("photo-41.jpg").performTouchInput { swipeLeft() }
        ui.waitUntil(8_000) { ui.onAllNodesWithText("photo-42.jpg").fetchSemanticsNodes().size == 1 }
        awaitHeart(remove)
        deny.set(true)
        ui.onNodeWithContentDescription(remove).assertIsOn().performClick()
        ui.waitUntil(8_000) { ui.onAllNodesWithText(bi("未能更改收藏","Could not update favorite"),substring=true)
            .fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithContentDescription(remove).assertIsOn()
        assertEquals(1,model.favoriteRevision.value)
        deny.set(false)
        ui.onNodeWithContentDescription(remove).performClick()
        awaitHeart(add)
        assertEquals(false,states[42L])
        assertEquals(2,model.favoriteRevision.value)
        ui.onNodeWithContentDescription("photo-42.jpg").performTouchInput { swipeLeft() }
        ui.waitUntil(8_000) { ui.onAllNodesWithText("photo-43.jpg").fetchSemanticsNodes().size == 1 }
        ui.onNodeWithContentDescription(add).assertDoesNotExist()
        ui.onNodeWithContentDescription(remove).assertDoesNotExist()
        ui.onNodeWithContentDescription("photo-43.jpg").performTouchInput { swipeRight() }
        awaitHeart(add)
        ui.onNodeWithContentDescription("photo-42.jpg").performTouchInput { swipeRight() }
        awaitHeart(remove)
        ui.onNodeWithContentDescription("photo-41.jpg").performTouchInput { swipeUp() }
        val rate4 = bi("评为 4 星", "Rate 4 stars")
        val rate2 = bi("评为 2 星", "Rate 2 stars")
        ui.waitUntil(8_000) { ui.onAllNodesWithContentDescription(rate4).fetchSemanticsNodes().isNotEmpty() }
        ui.waitUntil(8_000) { ui.onAllNodes(hasContentDescription(rate4) and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithContentDescription(rate4).performClick()
        ui.waitUntil(8_000) { ratings[41L] == 4 }
        ui.waitUntil(8_000) { ui.onAllNodesWithText("4 / 5", substring = true).fetchSemanticsNodes().isNotEmpty() }

        deny.set(true)
        ui.onNodeWithContentDescription(rate2).performClick()
        ui.waitUntil(8_000) { ui.onAllNodesWithText("群晖未保存", substring = true).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(4, ratings[41L])
        ui.waitUntil(8_000) { ui.onAllNodesWithText("4 / 5", substring = true).fetchSemanticsNodes().isNotEmpty() }
        deny.set(false)

        androidx.test.espresso.Espresso.pressBack()
        ui.waitUntil(8_000) { ui.onAllNodesWithContentDescription(rate4).fetchSemanticsNodes().isEmpty() }

        ui.onNodeWithContentDescription("photo-41.jpg").performTouchInput { swipeDown() }
        ui.waitUntil(8_000) { ui.onAllNodesWithText("照片评级").fetchSemanticsNodes().isNotEmpty() }
        ui.waitUntil(8_000) { ui.onAllNodesWithText("4 / 5 星", substring = true).fetchSemanticsNodes().isNotEmpty() }
        androidx.test.espresso.Espresso.pressBack()
        ui.onNodeWithContentDescription("photo-41.jpg").performTouchInput { swipeLeft() }
        ui.waitUntil(8_000) { ui.onAllNodesWithText("photo-42.jpg").fetchSemanticsNodes().size == 1 }
        ui.onNodeWithContentDescription("关闭").performClick()
        assertEquals(42L, dismissed.get())
    }
}
