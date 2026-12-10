package com.synohub.feature.photos

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Exercises the real confirmation/picker with a local interceptor; no NAS data is modified. */
class PhotoBatchActionDialogsTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    private val calls = CopyOnWriteArrayList<Request>()
    private val completed = CopyOnWriteArrayList<Pair<PhotoBatchAction, PhotoItem>>()

    @Test fun confirmedDeleteRoutesOriginalIdsToTheirOwnSpaces() {
        val personal = item(PhotoSpace.PERSONAL, 17)
        val shared = item(PhotoSpace.SHARED, 17) // Same number, different original space.
        val sharedSecond = item(PhotoSpace.SHARED, 19)
        val selected = listOf(personal, shared, sharedSecond)
        display(PhotoBatchAction.DELETE, selected)

        awaitText(bi("删除原始文件", "Delete originals"))
        assertTrue(calls.none { it.method == "delete" })
        ui.onNodeWithText(bi("删除", "Delete")).performClick()
        ui.waitUntil(8_000) { completed.size == selected.size }

        assertEquals(selected.toSet(), completed.map { it.second }.toSet())
        assertEquals(setOf(PhotoBatchAction.DELETE), completed.map { it.first }.toSet())
        assertEquals(setOf(
            "SYNO.Foto.BackgroundTask.File" to "[17]",
            "SYNO.FotoTeam.BackgroundTask.File" to "[17,19]"
        ), calls.filter { it.method == "delete" }.map { it.api to it.ids }.toSet())
        assertEquals(setOf("[501]", "[502]"), calls.filter { it.method == "get_status" }.map { it.ids }.toSet())
    }

    @Test fun moveUsesSelectedSameSpaceFolderAndFinishesNasTask() {
        val shared = listOf(item(PhotoSpace.SHARED, 42), item(PhotoSpace.SHARED, 43))
        display(PhotoBatchAction.MOVE, shared)

        awaitText("Fixture destination")
        assertTrue(calls.none { it.method == "move" })
        ui.onNodeWithText("Fixture destination").performClick()
        awaitText(bi("目标目录：Fixture destination", "Destination: Fixture destination"))
        ui.onNodeWithText(bi("移动到此目录", "Move to this folder")).performClick()
        ui.waitUntil(8_000) { completed.size == shared.size }

        assertEquals(listOf(Request("SYNO.FotoTeam.BackgroundTask.File", "move", "[42,43]", "93")),
            calls.filter { it.method == "move" })
        assertTrue(calls.any { it.api == "SYNO.FotoTeam.Browse.Folder" && it.method == "list" && it.ids == "92" })
        assertTrue(calls.none { it.api == "SYNO.Foto.Browse.Folder" })
        assertTrue(calls.any { it.method == "get_status" && it.ids == "[502]" })
        assertEquals(shared.toSet(), completed.map { it.second }.toSet())
        assertEquals(setOf(PhotoBatchAction.MOVE), completed.map { it.first }.toSet())
    }

    private fun awaitText(text: String) {
        ui.waitUntil(8_000) { ui.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText(text).assertIsDisplayed()
    }

    private data class Request(val api: String, val method: String, val ids: String?, val target: String?)

    private fun display(action: PhotoBatchAction, items: List<PhotoItem>) {
        val base = "https://photo-batch-fixture.invalid"
        val apis = buildList {
            add("SYNO.API.Auth")
            add("SYNO.Foto.BackgroundTask.Info")
            for (space in PhotoSpace.entries) {
                add("${space.apiPrefix}.Browse.Item")
                add("${space.apiPrefix}.Browse.Folder")
                add("${space.apiPrefix}.BackgroundTask.File")
            }
        }.joinToString(",") { """"$it":{"path":"entry.cgi","minVersion":1,"maxVersion":7}""" }
        val registry = DsmApiRegistry().apply { loadFromJson("""{"success":true,"data":{$apis}}""") }
        val profiles = object : ProfileRepository {
            override val profileFlow = MutableStateFlow<ServerProfile?>(ServerProfile(username = "batch-fixture"))
            override fun load() = profileFlow.value
            override fun save(profile: ServerProfile) { profileFlow.value = profile }
            override fun clear() { profileFlow.value = null }
        }
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            check(request.url.host == "photo-batch-fixture.invalid")
            val form = request.body as? FormBody
            fun param(key: String): String? = request.url.queryParameter(key) ?: form?.let { body ->
                (0 until body.size).firstOrNull { body.name(it) == key }?.let(body::value)
            }
            val api = checkNotNull(param("api"))
            val method = checkNotNull(param("method"))
            val ids = param("item_id") ?: param("id")
            calls += Request(api, method, ids, param("target_folder_id"))
            val task = if (api.startsWith("SYNO.FotoTeam.")) 502 else 501
            val data = when {
                api == "SYNO.API.Auth" && method == "login" -> """{"sid":"fixture"}"""
                api.endsWith(".Browse.Item") && method == "list" -> """{"list":[]}"""
                api.endsWith(".Browse.Folder") && method == "get" -> """{"folder":{"id":92}}"""
                api.endsWith(".Browse.Folder") && method == "list" -> {
                    if (ids == "92") """{"list":[{"id":93,"name":"Fixture destination"}]}""" else """{"list":[]}"""
                }
                api.endsWith(".BackgroundTask.File") && method in listOf("delete", "move") ->
                    """{"task_info":{"id":$task,"status":"waiting"}}"""
                api == "SYNO.Foto.BackgroundTask.Info" && method == "get_status" ->
                    """{"list":[{"id":501,"status":"done","error":0,"skip":0},{"id":502,"status":"done","error":0,"skip":0}]}"""
                else -> error("Unexpected fixture API: $api.$method")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"success":true,"data":$data}""".toResponseBody("application/json".toMediaType())).build()
        }.build()
        val session = DsmSessionManager(profiles, registry, { base }, { http })
        val client = DsmClient(registry, session, { base }, { http })
        val request = mutableStateOf<PhotoBatchActionRequest?>(PhotoBatchActionRequest(action, items))
        lateinit var vm: PhotosViewModel
        ui.runOnUiThread { vm = PhotosViewModel(PhotosRepository(client), TransferManager(ui.activity, client, OperationTaskCenter())) }
        ui.setContent {
            MaterialTheme {
                PhotoBatchActionDialogs(vm, request.value, dismiss = { request.value = null }) { done, kind ->
                    completed.addAll(done.map { kind to it })
                }
            }
        }
    }

    private fun item(space: PhotoSpace, id: Long) = PhotoItem(id, "fixture-${space.name}-$id.jpg", 3, 0, "photo", "", 0, space)
}
