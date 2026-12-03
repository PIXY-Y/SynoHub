package com.synohub.feature.photos

import android.os.ParcelFileDescriptor
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import coil.ImageLoader
import com.synohub.core.dsm.*
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class AlbumBackupNavigationTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun backupOpensInsideSharedAlbumsAndBothBackActionsRestoreThatView() {
        val base = "https://album-backup.invalid"
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            check(chain.request().url.host == "album-backup.invalid")
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"success":true,"data":{"sid":"fixture","list":[]}}""".toResponseBody("application/json".toMediaType())).build()
        }.build()
        val registry = DsmApiRegistry().apply {
            loadFromJson("""{"success":true,"data":{
                "SYNO.Foto.Browse.Item":{"path":"entry.cgi","minVersion":1,"maxVersion":7},
                "SYNO.FotoTeam.Browse.Item":{"path":"entry.cgi","minVersion":1,"maxVersion":7},
                "SYNO.Foto.Browse.Album":{"path":"entry.cgi","minVersion":1,"maxVersion":5}}}""")
        }
        val profiles = object : ProfileRepository {
            override val profileFlow = MutableStateFlow<ServerProfile?>(ServerProfile())
            override fun load() = profileFlow.value
            override fun save(profile:ServerProfile) { profileFlow.value = profile }
            override fun clear() { profileFlow.value = null }
        }
        val session = DsmSessionManager(profiles, registry, { base }, { http })
        val client = DsmClient(registry, session, { base }, { http })
        val model = PhotosViewModel(PhotosRepository(client), TransferManager(ui.activity, client))
        val images = ImageLoader.Builder(ui.activity).okHttpClient { http }.build()
        ui.setContent { MaterialTheme { PhotosScreen(base, model, images) } }
        ui.onNodeWithText(bi("共享","Shared")).performClick()
        ui.onNodeWithText(PhotosTab.ALBUMS.displayLabel()).performClick()
        val back = bi("返回相册","Back to photos")
        fun assertOriginalAlbums() {
            ui.onNodeWithContentDescription(back).assertDoesNotExist()
            ui.onNodeWithTag("album-backup-open").assertIsDisplayed()
            assertEquals(PhotoSpace.SHARED, model.uiState.value.space)
            assertEquals(PhotosTab.ALBUMS, model.uiState.value.tab)
        }
        for (systemBack in listOf(false, true)) {
            ui.onNodeWithTag("album-backup-open").performClick()
            ui.onNodeWithText(bi("来源文件夹","Source folders")).assertIsDisplayed()
            if (systemBack) {
                ui.waitUntil(5_000) { !ui.activity.hasWindowFocus() }
                val output = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("input keyevent KEYCODE_BACK")
                ParcelFileDescriptor.AutoCloseInputStream(output).use { it.readBytes() }
            } else ui.onNodeWithContentDescription(back).performClick()
            ui.waitForIdle()
            assertEquals("backup subpage should close (systemBack=$systemBack)", 0,
                ui.onAllNodesWithContentDescription(back).fetchSemanticsNodes().size)
            assertOriginalAlbums()
        }
    }
}
