package com.synohub.feature.photos

import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.dp
import coil.ImageLoader
import com.synohub.core.dsm.DsmApiRegistry
import com.synohub.core.dsm.DsmClient
import com.synohub.core.dsm.DsmSessionManager
import com.synohub.core.dsm.FirstVisitGuide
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

class PhotoTimelinePaginationTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun horizontalSwipesLoadAndCrossTheNasPageWhileViewerStaysOpen() = withTimeline { fixture ->
        // The first group header occupies index 0. Keep the visible grid far enough
        // from the page boundary that only the viewer can trigger the next request.
        val opened = 30
        photoGridAtTop().performScrollToIndex(opened)
        ui.onNodeWithContentDescription(name(opened)).assertIsDisplayed().performClick()
        awaitViewerPhoto(opened)
        assertEquals(listOf(0), fixture.offsets.toList())

        for (id in opened until 63) {
            ui.onNode(hasContentDescription(name(id)) and hasAnyAncestor(isDialog()))
                .performTouchInput { swipeLeft(durationMillis = 180) }
            awaitViewerPhoto(id + 1)
        }

        assertEquals(listOf(0, 60), fixture.offsets.toList())
        assertEquals((1L..64L).toList(), fixture.model.uiState.value.items.map { it.id })
        ui.onNodeWithContentDescription(bi("关闭", "Close")).performClick()
        ui.onNodeWithContentDescription(name(63)).assertIsDisplayed()
    }

    @Test fun approachingTheEndOfTheTimelineGridAutomaticallyRequestsTheNextPage() = withTimeline { fixture ->
        assertEquals(listOf(0), fixture.offsets.toList())
        photoGridAtTop().performScrollToIndex(56)
        ui.waitUntil(8_000) { fixture.model.uiState.value.items.lastOrNull()?.id == 64L }
        assertEquals(listOf(0, 60), fixture.offsets.toList())
        assertEquals((1L..64L).toList(), fixture.model.uiState.value.items.map { it.id })
    }

    @Test fun backFromHeldPhotoSelectionClearsSelectionWithoutCrashing() = withTimeline { fixture ->
        val first = ui.onNodeWithContentDescription(name(1))
        first.performTouchInput { down(center) }
        ui.mainClock.advanceTimeBy(750)
        first.performTouchInput { up() }
        ui.runOnIdle { assertEquals(setOf(1L), fixture.model.uiState.value.selectedIds) }

        ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }
        ui.mainClock.advanceTimeBy(500)
        ui.runOnIdle { assertEquals(emptySet<Long>(), fixture.model.uiState.value.selectedIds) }
        first.assertIsDisplayed()
    }

    private fun photoGridAtTop() = ui.onNode(
        SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex) and
            hasAnyDescendant(hasContentDescription(name(1)))
    )

    private fun awaitViewerPhoto(id: Int) {
        ui.waitUntil(8_000) { ui.onAllNodesWithText(name(id)).fetchSemanticsNodes().size == 1 }
        ui.onNodeWithText(name(id)).assertIsDisplayed()
    }

    private data class Fixture(val model: PhotosViewModel, val offsets: List<Int>)

    private fun withTimeline(test: (Fixture) -> Unit) {
        val base = "https://photo-pagination.invalid"
        val offsets = CopyOnWriteArrayList<Int>()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            check(request.url.host == "photo-pagination.invalid")
            val form = request.body as? FormBody
            fun field(key: String) = request.url.queryParameter(key) ?: form?.let { body ->
                (0 until body.size).firstOrNull { body.name(it) == key }?.let(body::value)
            }
            val data = when (field("api") to field("method")) {
                "SYNO.API.Auth" to "login" -> """{"sid":"fixture"}"""
                "SYNO.Foto.Browse.Item" to "list" -> {
                    val offset = checkNotNull(field("offset")).toInt()
                    val limit = checkNotNull(field("limit")).toInt()
                    offsets.add(offset)
                    val rows = (offset + 1..minOf(64, offset + limit)).joinToString(",") { id ->
                        """{"id":$id,"filename":"${name(id)}","time":86400,"type":"photo"}"""
                    }
                    """{"list":[$rows]}"""
                }
                "SYNO.Foto.Browse.Item" to "get" ->
                    """{"list":[{"additional":{"favorite":false,"rating":0}}]}"""
                else -> error("Unexpected fixture API")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"success":true,"data":$data}""".toResponseBody("application/json".toMediaType()))
                .build()
        }.build()
        val registry = DsmApiRegistry().apply {
            loadFromJson("""{"success":true,"data":{
                "SYNO.API.Auth":{"path":"entry.cgi","minVersion":1,"maxVersion":7},
                "SYNO.Foto.Browse.Item":{"path":"entry.cgi","minVersion":1,"maxVersion":7}}}""")
        }
        val profile = object : ProfileRepository {
            override val profileFlow = MutableStateFlow<ServerProfile?>(ServerProfile(username = "pagination-fixture"))
            override fun load() = profileFlow.value
            override fun save(profile: ServerProfile) { profileFlow.value = profile }
            override fun clear() { profileFlow.value = null }
        }
        val session = DsmSessionManager(profile, registry, { base }, { http })
        val client = DsmClient(registry, session, { base }, { http })
        val loader = ImageLoader.Builder(ui.activity).okHttpClient { http }.build()
        val tour = FirstVisitGuide.KEY_PHOTO_VIEWER_TOUR_V1
        val restoreTour = FirstVisitGuide.isPending(ui.activity, tour)
        FirstVisitGuide.dismiss(ui.activity, tour)
        lateinit var model: PhotosViewModel
        ui.runOnUiThread {
            model = PhotosViewModel(PhotosRepository(client), TransferManager(ui.activity, client, OperationTaskCenter()))
        }
        try {
            ui.setContent {
                MaterialTheme {
                    val configuration = Configuration(LocalConfiguration.current).apply { screenWidthDp = 320 }
                    CompositionLocalProvider(LocalConfiguration provides configuration) {
                        Box(Modifier.width(320.dp).height(410.dp)) {
                            PhotosScreen(base, model, loader)
                        }
                    }
                }
            }
            ui.waitUntil(8_000) { model.uiState.value.items.size == 60 }
            ui.onNodeWithContentDescription(name(1)).assertIsDisplayed()
            test(Fixture(model, offsets))
        } finally {
            loader.shutdown()
            if (restoreTour) FirstVisitGuide.reset(ui.activity, tour)
        }
    }

    private fun name(id: Int) = "fixture-photo-$id.jpg"
}
