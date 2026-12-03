package com.synohub.ui

import android.graphics.Rect
import android.os.SystemClock
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import com.synohub.core.dsm.*
import com.synohub.feature.files.BtPackageInstall
import com.synohub.feature.files.CloudPackageInstall
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** Localhost only: exercises the real Android WebView picker with each SPK from the real APK. */
class BundledSpkWizardTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    private fun fixtureClient(base: String): DsmClient {
            val api = DsmApiRegistry().apply { loadFromJson("""{"success":true,"data":{"SYNO.Core.Package":{"path":"entry.cgi","minVersion":1,"maxVersion":2},"SYNO.FileStation.Info":{"path":"entry.cgi","minVersion":2,"maxVersion":2}}}""") }
            val store=object : ProfileRepository {
                override val profileFlow = MutableStateFlow<ServerProfile?>(ServerProfile(username="fixture-user"))
                override fun load() = profileFlow.value
                override fun save(profile:ServerProfile) { profileFlow.value=profile }
                override fun clear() { profileFlow.value=null }
            }
            val http=OkHttpClient()
            return DsmClient(api,DsmSessionManager(store,api,{base},{http}),{base},{http})
    }

    @Test fun officialFilePickerReceivesOnlySelectedApkAsset() {
        val fake = MockWebServer()
        val reports = LinkedBlockingQueue<String>()
        fake.dispatcher = object : Dispatcher() {
            override fun dispatch(req: RecordedRequest): MockResponse {
                val url = req.requestUrl!!
                if (url.encodedPath == "/selected") {
                    reports.offer(req.body.readUtf8()); return MockResponse().setBody("{}")
                }
                if (url.encodedPath.startsWith("/webapi/")) {
                    val payload = when (url.queryParameter("api")) {
                        "SYNO.FileStation.Info" -> """{"is_manager":null}""" // wizard path; no SSH
                        "SYNO.Core.Package" -> """{"packages":[]}"""
                        else -> """{"sid":"fixture-only"}"""
                    }
                    return MockResponse().setBody("""{"success":true,"data":$payload}""")
                }
                return MockResponse().addHeader("Content-Type","text/html; charset=utf-8").setBody("""
                    <meta name="viewport" content="width=device-width,initial-scale=1">
                    <input id="file" type="file" aria-label="Pick bundled SPK"
                      style="position:fixed;inset:0;width:100%;height:100%">
                    <script>file.onchange = async () => {
                      const f = file.files[0];
                      const a = new Uint8Array(await f.slice(0,12).arrayBuffer());
                      await fetch('/selected',{method:'POST',body:f.name+'|'+f.size+'|'+Array.from(a).join(',')});
                    }</script>
                """.trimIndent())
            }
        }
        fake.use {
            val base = fake.url("/").toString().trimEnd('/')
            val client=fixtureClient(base)
            val cloud = mutableStateOf(true)
            ui.setContent {
                if (cloud.value) CloudPackageInstall(client,base) else BtPackageInstall(client,base)
            }
            val instr=InstrumentationRegistry.getInstrumentation()
            val assets=instr.targetContext.assets
            for (name in listOf("SynoHubCloud-x86_64", "SynoHubBT-x86_64")) {
                ui.waitUntil(10000) { ui.onAllNodes(androidx.compose.ui.test.hasText(bi("未安装","Not installed"))).fetchSemanticsNodes().isNotEmpty() }
                ui.onNodeWithText(bi("DSM 安装向导","DSM install wizard")).performClick()
                var lastTap = 0L
                ui.waitUntil(60000) {
                    if (reports.isNotEmpty()) return@waitUntil true
                    val now = SystemClock.uptimeMillis()
                    if (now-lastTap < 800) return@waitUntil false
                    fun webView(n: AccessibilityNodeInfo): AccessibilityNodeInfo? {
                        if (n.className?.toString() == "android.webkit.WebView") return n
                        return (0 until n.childCount).firstNotNullOfOrNull { n.getChild(it)?.let(::webView) }
                    }
                    val root = instr.uiAutomation.rootInActiveWindow ?: return@waitUntil false
                    val node = webView(root) ?: return@waitUntil false
                    val box = Rect().also(node::getBoundsInScreen)
                    if (box.isEmpty) return@waitUntil false
                    // The fixture's native file input fills the web viewport. Dispatch a real tap.
                    val x=box.exactCenterX(); val y=box.exactCenterY()
                    for(action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                        val e=MotionEvent.obtain(now,SystemClock.uptimeMillis(),action,x,y,0)
                        try { instr.sendPointerSync(e) } finally { e.recycle() }
                    }
                    lastTap=now
                    false
                }
                val count=assets.open("$name.meta").bufferedReader().use { it.readLine() }
                val head=assets.open("$name.spk").use { val a=ByteArray(12); assertEquals(12,it.read(a)); a.joinToString(",") { b -> (b.toInt() and 255).toString() } }
                assertEquals("$name.spk|$count|$head",reports.poll(30, TimeUnit.SECONDS))
                ui.onNodeWithText(bi("关闭并核对","Close & check")).performClick()
                ui.runOnIdle { cloud.value=false }
            }
        }
    }

    @Test fun nonAdminGetsAccountSwitchAndNoInstallAction() {
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(req: RecordedRequest): MockResponse {
                    val payload = when(req.requestUrl!!.queryParameter("api")) {
                        "SYNO.FileStation.Info" -> """{"is_manager":false}"""
                        "SYNO.Core.Package" -> """{"packages":[]}"""
                        else -> """{"sid":"fixture-only"}"""
                    }
                    return MockResponse().setBody("""{"success":true,"data":$payload}""")
                }
            }
            val base=server.url("/").toString().trimEnd('/')
            val client=fixtureClient(base)
            var switches=0
            ui.setContent { BtPackageInstall(client,base) { switches++ } }
            val prompt=bi("请切换 DSM 管理员账号后安装", "Switch to a DSM administrator account to install.")
            ui.waitUntil(15000) { ui.onAllNodes(androidx.compose.ui.test.hasText(prompt)).fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithText(bi("DSM 安装向导","DSM install wizard")).assertIsNotEnabled()
            val before=server.requestCount
            ui.onNodeWithText(bi("切换账号","Switch account")).performClick()
            ui.runOnIdle { assertEquals(1,switches) }
            assertEquals(before,server.requestCount)
        }
    }
}
