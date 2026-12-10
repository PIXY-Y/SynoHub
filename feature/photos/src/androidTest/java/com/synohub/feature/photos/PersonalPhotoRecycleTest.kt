package com.synohub.feature.photos

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import com.synohub.feature.files.FileStationRepository
import com.synohub.feature.files.FilesViewModel
import com.synohub.feature.files.RecycleScreen
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class PersonalPhotoRecycleTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun twoSuccessiveDeletesAppearInRecycleAndRestoreToTheirOwnOriginalFolders() {
        val base = "https://personal-photo-recycle.invalid"
        val firstPath = "/home/Photos/first/same.webp"
        val firstFolder = firstPath.substringBeforeLast('/')
        val secondPath = "/home/Photos/other/nested/same.webp"
        val deleteCalls = CopyOnWriteArrayList<List<String>>()
        val restorePaths = CopyOnWriteArrayList<String>()
        val folderLookups = CopyOnWriteArrayList<String>()
        val bin = ConcurrentHashMap<String, String>()
        val failFirstRestore = AtomicBoolean(true)
        val directoryReads = AtomicInteger()
        val registry = DsmApiRegistry().apply {
            val apis = listOf("SYNO.API.Auth", "SYNO.FileStation.Info", "SYNO.FileStation.List", "SYNO.Foto.Browse.Item", "SYNO.Foto.Browse.Folder")
            val endpoints = apis.joinToString(",") { """"$it":{"path":"entry.cgi","minVersion":1,"maxVersion":7}""" }
            loadFromJson("""{"success":true,"data":{$endpoints}}""")
        }
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            check(request.url.host == "personal-photo-recycle.invalid")
            val packagePath = "/webman/3rdparty/SynoHubRecycle/recycle.cgi"
            val payload = if (request.url.encodedPath == packagePath) {
                check(request.header("X-SynoHub-Recycle") == "1")
                val json = Json.parseToJsonElement(Buffer().apply { request.body!!.writeTo(this) }.readUtf8()).jsonObject
                check(json.getValue("sid").jsonPrimitive.content == "fixture-sid")
                fun values(key: String) = json.getValue(key).jsonArray.map { it.jsonPrimitive.content }
                val data = when (json.getValue("action").jsonPrimitive.content) {
                    "list" -> {
                        val rows = bin.entries.sortedBy { it.key }.joinToString(",") { (id, path) ->
                            """{"id":"$id","name":"same.webp","path":"$path","status":"stored","deleted_at":0}"""
                        }
                        """{"central_storage":true,"retention_days":0,"items":[$rows]}"""
                    }
                    "trash" -> {
                        val paths = values("paths")
                        deleteCalls.add(paths)
                        val rows = paths.joinToString(",") { path ->
                            val id = when (path) { firstPath -> "row-1"; secondPath -> "row-2"; else -> error("Wrong recycle path") }
                            check(bin.putIfAbsent(id, path) == null)
                            """{"ok":true,"path":"$path","id":"$id"}"""
                        }
                        """{"items":[$rows]}"""
                    }
                    "restore" -> {
                        val rows = values("ids").joinToString(",") { id ->
                            if (id == "row-1" && failFirstRestore.getAndSet(false)) {
                                return@joinToString """{"id":"$id","path":"${bin.getValue(id)}","ok":false,"error":"fixture blocked"}"""
                            }
                            val path = checkNotNull(bin.remove(id))
                            restorePaths.add(path)
                            val canonical = path.replaceFirst("/home/", "/homes/fixture-owner/")
                            """{"id":"$id","path":"$canonical","ok":true}"""
                        }
                        """{"items":[$rows]}"""
                    }
                    else -> error("Unexpected recycle request")
                }
                """{"code":200,"data":$data}"""
            } else {
                val form = request.body as? FormBody
                fun param(name: String) = request.url.queryParameter(name) ?: form?.let { body ->
                    (0 until body.size).firstOrNull { body.name(it) == name }?.let(body::value)
                }
                val data = when (param("api") to param("method")) {
                    "SYNO.API.Auth" to "login" -> """{"sid":"fixture-sid"}"""
                    "SYNO.FileStation.Info" to "get" -> """{"is_manager":false}"""
                    "SYNO.FileStation.List" to "list_share" -> """{"shares":[]}"""
                    "SYNO.FileStation.List" to "list" -> {
                        check(param("folder_path") == firstFolder)
                        directoryReads.incrementAndGet()
                        val row = if (bin.containsKey("row-1")) "" else """{"path":"$firstPath","name":"same.webp","isdir":false}"""
                        """{"files":[$row]}"""
                    }
                    "SYNO.FileStation.List" to "getinfo" -> {
                        val paths = Json.parseToJsonElement(checkNotNull(param("path"))).jsonArray
                        val rows = paths.joinToString(",") { value ->
                            val path = value.jsonPrimitive.content
                            if (bin.containsValue(path)) """{"path":"$path","code":408}"""
                            else """{"path":"$path","isdir":false}"""
                        }
                        """{"files":[$rows]}"""
                    }
                    // Deliberately keep the stale index even after the worker moved the originals.
                    "SYNO.Foto.Browse.Item" to "list" -> """{"list":[
                        {"id":1,"filename":"same.webp","additional":{"folder":"/first"}},
                        {"id":2,"filename":"same.webp","additional":{"folder":"/other/nested"}}]}"""
                    "SYNO.Foto.Browse.Item" to "get" -> {
                        check(param("id") == "[2]")
                        """{"list":[{"id":2,"filename":"same.webp","folder_id":23}]}"""
                    }
                    "SYNO.Foto.Browse.Folder" to "get" -> {
                        folderLookups.add(checkNotNull(param("id")))
                        """{"folder":{"id":23,"name":"/other/nested"}}"""
                    }
                    else -> error("Unexpected file API (including permanent delete)")
                }
                """{"success":true,"data":$data}"""
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .header("Content-Type", "application/json")
                .body(payload.toResponseBody("application/json".toMediaType())).build()
        }.build()
        val profiles = object : ProfileRepository {
            override val profileFlow = MutableStateFlow<ServerProfile?>(ServerProfile(username = "fixture-owner"))
            override fun load() = profileFlow.value
            override fun save(profile: ServerProfile) { profileFlow.value = profile }
            override fun clear() { profileFlow.value = null }
        }
        val session = DsmSessionManager(profiles, registry, { base }, { http })
        val client = DsmClient(registry, session, { base }, { http })
        lateinit var photos: PhotosViewModel
        lateinit var files: FilesViewModel
        ui.runOnUiThread {
            val transfers = TransferManager(ui.activity, client, OperationTaskCenter())
            photos = PhotosViewModel(PhotosRepository(client), transfers, recycleEnabled = { true })
            files = FilesViewModel(FileStationRepository(client), transfers)
        }
        fun awaitTimeline(vararg ids: Long) = ui.waitUntil(8_000) {
            val state = photos.uiState.value.withFileChanges()
            !state.isLoading && state.items.map { it.id } == ids.toList()
        }
        fun awaitText(value: String) = ui.waitUntil(8_000) { ui.onAllNodesWithText(value).fetchSemanticsNodes().size == 1 }
        fun awaitDirectory(vararg paths: String) = ui.waitUntil(8_000) {
            val state = files.uiState.value
            !state.isLoading && state.currentPath == firstFolder && state.items.map { it.path } == paths.toList()
        }
        ui.setContent {
            MaterialTheme {
                var recycle by remember { mutableStateOf(false) }
                var request by remember { mutableStateOf<PhotoBatchActionRequest?>(null) }
                if (recycle) RecycleScreen(client, base, checkNotNull(session.gatewayAccountScope())) {}
                else Column {
                    TextButton(onClick = {
                        val item = photos.uiState.value.items.single { it.id == 1L }
                        request = PhotoBatchActionRequest(PhotoBatchAction.DELETE, listOf(item))
                    }) { Text("recycle first") }
                    TextButton(onClick = {
                        val item = photos.uiState.value.items.single { it.id == 2L }
                        request = PhotoBatchActionRequest(PhotoBatchAction.DELETE, listOf(item.copy(folder = null)))
                    }) { Text("recycle second") }
                    TextButton(onClick = { recycle = true }) { Text("open recycle") }
                    PhotoBatchActionDialogs(photos, request, dismiss = { request = null }) { _, _ -> }
                }
            }
        }
        awaitTimeline(1, 2)
        ui.onNodeWithText("recycle first").performClick()
        awaitTimeline(2)
        ui.onNodeWithText("recycle second").performClick()
        awaitTimeline()
        assertEquals(listOf(listOf(firstPath), listOf(secondPath)), deleteCalls)
        assertEquals(listOf("23"), folderLookups)
        ui.runOnUiThread { files.loadPath(firstFolder) }
        awaitDirectory()
        val directoryReadsBeforeRestore = directoryReads.get()

        ui.onNodeWithText("open recycle").performClick()
        awaitText(firstPath)
        ui.onNodeWithText(secondPath).assertIsDisplayed()
        ui.onNodeWithText(firstPath).performClick()
        ui.onNodeWithText(bi("恢复", "Restore")).performClick()
        awaitText(bi("成功 0 项；fixture blocked", "Succeeded: 0; fixture blocked"))
        awaitDirectory()
        assertEquals(directoryReadsBeforeRestore, directoryReads.get())
        ui.onNodeWithText(bi("恢复", "Restore")).performClick()
        awaitTimeline(1)
        awaitDirectory(firstPath)
        assertEquals(directoryReadsBeforeRestore + 1, directoryReads.get())
        awaitText(secondPath)
        ui.onNodeWithText(secondPath).performClick()
        ui.onNodeWithText(bi("恢复", "Restore")).performClick()
        awaitTimeline(1, 2)
        awaitText(bi("回收站为空", "Recycle bin is empty"))
        awaitDirectory(firstPath)
        assertEquals(directoryReadsBeforeRestore + 1, directoryReads.get())
        assertEquals(listOf(firstPath, secondPath), restorePaths)
    }
}
