package com.synohub.feature.photos

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import coil.ImageLoader
import com.synohub.core.dsm.*
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentHashMap

class PhotoFolderCoverTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun sharedFolderCardFetchesFourNasThumbnailsWithoutDownloadingOriginals() = assertFolderCovers(
        folders = mapOf("100" to listOf(108 to "海岸", 110 to "空文件夹")),
        photos = mapOf("108" to (1..4).toList()),
        expectedFolders = setOf("108", "110")
    )

    @Test fun folderWithOnlyNestedFoldersUsesGrandchildPhotosForItsCover() = assertFolderCovers(
        folders = mapOf(
            "100" to listOf(120 to "旅行", 110 to "空文件夹"),
            "120" to listOf(130 to "第一天"),
            "130" to listOf(140 to "海边")
        ),
        photos = mapOf("140" to (1..4).toList()),
        expectedFolders = setOf("120", "130", "140", "110")
    )

    private fun assertFolderCovers(
        folders: Map<String, List<Pair<Int, String>>>,
        photos: Map<String, List<Int>>,
        expectedFolders: Set<String>
    ) {
        val ctx = ui.activity
        val base = "https://fixture.invalid"
        val ids = ConcurrentHashMap.newKeySet<String>()
        val coveredFolders = ConcurrentHashMap.newKeySet<String>()
        val preview = Bitmap.createBitmap(12, 12, Bitmap.Config.ARGB_8888).apply { eraseColor(0xff297892.toInt()) }
        val png = ByteArrayOutputStream().apply { preview.compress(Bitmap.CompressFormat.PNG, 100, this) }.toByteArray()
        preview.recycle()
        val registry = DsmApiRegistry().apply {
            val rows = listOf("API.Auth", "Foto.Browse.Item", "FotoTeam.Browse.Item", "FotoTeam.Browse.Folder", "FotoTeam.Thumbnail").joinToString(",") {
                """"SYNO.$it":{"path":"entry.cgi","minVersion":1,"maxVersion":7}"""
            }
            loadFromJson("""{"success":true,"data":{$rows}}""")
        }
        val profile = object : ProfileRepository {
            override val profileFlow = MutableStateFlow<ServerProfile?>(ServerProfile(username = "fixture"))
            override fun load() = profileFlow.value
            override fun save(profile: ServerProfile) { profileFlow.value = profile }
            override fun clear() { profileFlow.value = null }
        }
        val calls = OkHttpClient.Builder().addInterceptor { chain ->
            val r = chain.request()
            check(r.url.host == "fixture.invalid")
            fun param(k: String) = r.url.queryParameter(k)
            fun json(data: String) = """{"success":true,"data":$data}""".toResponseBody("application/json".toMediaType())
            val body = when (param("api")) {
                "SYNO.FotoTeam.Browse.Folder" -> if (param("method") == "get") json("""{"folder":{"id":100}}""")
                    else {
                        val entries = folders[checkNotNull(param("id"))].orEmpty().joinToString(",") { (id, name) ->
                            """{"id":$id,"name":"/$name"}"""
                        }
                        json("""{"list":[$entries]}""")
                    }
                "SYNO.FotoTeam.Browse.Item" -> {
                    val folder = param("folder_id")
                    if (folder != null && folder != "100") {
                        check(checkNotNull(param("limit")).toInt() in 1..4)
                        coveredFolders.add(folder)
                    }
                    val entries = folder?.let(photos::get).orEmpty().joinToString(",") {
                        """{"id":$it,"filename":"tile-$it.jpg","type":"photo","additional":{"thumbnail":{"cache_key":"fixture-$it"}}}"""
                    }
                    json("""{"list":[$entries]}""")
                }
                "SYNO.FotoTeam.Thumbnail" -> {
                    check(param("size") == "sm")
                    ids.add(checkNotNull(param("id")))
                    png.toResponseBody("image/png".toMediaType())
                }
                "SYNO.Foto.Browse.Item" -> json("""{"list":[]}""")
                null, "SYNO.API.Auth" -> json("""{"sid":"local"}""")
                else -> error("No originals or real connections in this test")
            }
            Response.Builder().request(r).code(200).protocol(Protocol.HTTP_1_1).message("OK")
                .header("Content-Type", body.contentType().toString()).body(body).build()
        }.build()
        val client = DsmClient(registry, DsmSessionManager(profile, registry, { base }, { calls }), { base }, { calls })
        val loader = ImageLoader.Builder(ctx).okHttpClient(calls).build()
        lateinit var vm: PhotosViewModel
        ui.runOnUiThread { vm = PhotosViewModel(PhotosRepository(client), TransferManager(ctx, client, OperationTaskCenter())) }
        try {
            ui.setContent { MaterialTheme { PhotoLibraryBrowser(vm, PhotoSpace.SHARED, 0L, base, loader, { _, _ -> }) {} } }
            ui.waitUntil(12_000) { ids.size == 4 && coveredFolders.containsAll(expectedFolders) }
            folders.getValue("100").forEach { (_, name) -> ui.onNodeWithText(name).assertIsDisplayed() }
            assertEquals(expectedFolders, coveredFolders)
            assertEquals(setOf("1", "2", "3", "4"), ids)
        } finally { loader.shutdown() }
    }
}

