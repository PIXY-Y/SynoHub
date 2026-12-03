package com.synohub.feature.downloads

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import kotlinx.coroutines.runBlocking
import java.util.concurrent.atomic.AtomicReference
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import java.io.File
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.synohub.core.dsm.*
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

class BtDefaultScreenTest {
    @get:Rule val ui = createComposeRule()

    @Test fun longFolderOnNarrowScreenKeepsChangeVisibleInLightAndDark() {
        val path="/media/" + "Long folder name/".repeat(16) + "BT"
        val dark=mutableStateOf(false)
        var clicks=0
        // Record the tested composable itself. Window PixelCopy can include the test Activity's action bar.
        val rendered = AtomicReference<Pair<Boolean, GraphicsLayer>?>()
        val lightScheme = lightColorScheme()
        val darkScheme = darkColorScheme()
        var first:Bitmap? = null
        ui.setContent {
            val mode=dark.value
            MaterialTheme(colorScheme = if (mode) darkScheme else lightScheme) {
                val layer = rememberGraphicsLayer()
                Box(Modifier.width(280.dp).drawWithContent {
                    layer.record { this@drawWithContent.drawContent() }
                    drawLayer(layer)
                    rendered.set(mode to layer)
                }) { BtDefaultFolderRow(path) { clicks++ } }
            }
        }
        for (mode in listOf(false,true)) {
            ui.runOnIdle { dark.value=mode }
            val node=ui.onNodeWithTag("bt-default-folder-path")
            node.assertTextEquals(path)
            node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action ->
                val layouts=mutableListOf<TextLayoutResult>()
                assertTrue(action(layouts)); assertTrue(layouts.single().isLineEllipsized(0))
            }
            val change = ui.onNodeWithText(bi("更改","Change"))
            change.assertIsDisplayed().assertHasClickAction()
            ui.waitUntil(10000) { rendered.get()?.first == mode }
            ui.waitForIdle()
            val image = runBlocking { rendered.get()!!.second.toImageBitmap() }
                .asAndroidBitmap().copy(Bitmap.Config.ARGB_8888,false)
            val scheme = if(mode) darkScheme else lightScheme
            fun closeColor(color:Int,expected:Int) = listOf(0,8,16).all { shift ->
                kotlin.math.abs((color ushr shift and 255) - (expected ushr shift and 255)) <= 12
            }
            val px=IntArray(image.width * image.height)
            image.getPixels(px,0,image.width,0,0,image.width,image.height)
            assertTrue("Card background was not drawn",px.count { closeColor(it,scheme.surfaceContainerLow.toArgb()) && it ushr 24 == 255 } > px.size/2)
            for ((label,range) in listOf("folder" to (0 until image.width/6),"action" to (3*image.width/4 until image.width))) {
                assertTrue("Missing $label in the recorded row",px.indices.count {
                    (it % image.width) in range && closeColor(px[it],scheme.primary.toArgb()) && px[it] ushr 24 == 255
                } > 5)
            }
            if (first != null) assertFalse("Light/dark captures are identical", first.sameAs(image))
            else first=image
            val ctx=InstrumentationRegistry.getInstrumentation().targetContext
            val dir=File(ctx.getExternalFilesDir(null), "ui-checks").also { it.mkdirs() }
            val file=File(dir,if(mode) "bt-default-folder-dark.png" else "bt-default-folder-light.png")
            file.outputStream().use { assertTrue(image.compress(Bitmap.CompressFormat.PNG,100,it)) }
            change.performClick()
        }
        ui.runOnIdle { assertEquals(2,clicks) }
    }

    @Test fun changingDefaultInDownloadsPersistsAcrossNavigationAndNeverMovesExistingTask() {
        val owner = "fixture/" + UUID.randomUUID()
        val a = "/volume-fixture-A/BT"
        val b = "/volume-fixture-B/download"
        val id = UUID.randomUUID().toString()
        val requests = CopyOnWriteArrayList<String>()
        val profiles = object : ProfileRepository {
            override val profileFlow = MutableStateFlow<ServerProfile?>(ServerProfile())
            override fun load() = profileFlow.value
            override fun save(profile: ServerProfile) { profileFlow.value = profile }
            override fun clear() { profileFlow.value = null }
        }
        val registry = DsmApiRegistry().apply { loadFromJson("""{"success":true,"data":{"SYNO.FileStation.Download":{"path":"entry.cgi","minVersion":1,"maxVersion":2}}}""") }
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val r=chain.request()
            val path=r.url.queryParameter("path")
            val raw=when {
                (r.body as? FormBody)?.let { form -> (0 until form.size).any { form.name(it)=="method" && form.value(it)=="login" } } == true -> {
                    requests.add("login");"""{"success":true,"data":{"sid":"fixture"}}"""
                }
                path=="$BT_CONTROL/status/worker.json" -> {
                    requests.add("worker");"""{"version":1,"state":"ready","updatedAt":${System.currentTimeMillis()/1000},"removeTask":true,"shareDestinations":true}"""
                }
                path=="$BT_CONTROL/status/tasks.json" -> {
                    requests.add("tasks");"""{"version":1,"tasks":[{"id":"$id","name":"keep-existing-task","state":"paused","path":"$a/old.dat"}]}"""
                }
                else -> { requests.add("unexpected");error("Unexpected DSM command: "+r.method+" "+path) }
            }
            Response.Builder().request(r).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(raw.toResponseBody()).build()
        }.build()
        val base={"https://bt-test.invalid"}
        val vm=DownloadsViewModel(BtPackageRepository(DsmClient(registry,DsmSessionManager(profiles,registry,base,{http}),base,{http})),OperationTaskCenter(),owner) { "running" }
        val prefs=BtFolderPreferences(InstrumentationRegistry.getInstrumentation().targetContext)
        val visible=mutableStateOf(true)
        try {
            prefs.set(owner,a)
            ui.setContent {
                MaterialTheme {
                    if(visible.value) DownloadsScreen(vm,owner,installer={}) { initial, all, pick, _ ->
                        check(initial.isEmpty() && all)
                        TextButton(onClick={pick(b)}){Text("Pick fixture B")}
                    } else Text("Other screen")
                }
            }
            ui.runOnIdle { vm.refresh() }
            ui.waitUntil(10000) { vm.uiState.value.worker != null }
            ui.onNodeWithTag("bt-default-folder-path").assertTextEquals(a)
            ui.onNodeWithText(bi("更改","Change")).performClick()
            ui.onNodeWithText("Pick fixture B").performClick()
            ui.runOnIdle { visible.value=false }
            ui.onNodeWithText("Other screen").assertExists()
            ui.runOnIdle { visible.value=true }
            ui.onNodeWithTag("bt-default-folder-path").assertTextEquals(b)
            ui.onNodeWithText(bi("更改","Change")).assertHasClickAction()
            ui.runOnIdle {
                assertEquals(b,prefs.get(owner))
                val task=vm.uiState.value.tasks.single()
                assertEquals(id,task.id);assertEquals("$a/old.dat",task.path)
                assertEquals(listOf("login","worker","tasks"),requests.toList())
            }
        } finally { prefs.set(owner,null) }
    }
}
