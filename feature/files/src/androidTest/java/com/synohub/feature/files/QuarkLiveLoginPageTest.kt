package com.synohub.feature.files

import android.graphics.Bitmap
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inspector.WindowInspector
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/** Explicit opt-in, fresh emulator only. Observes rendered anonymous web content, not the dialog title. */
class QuarkLiveLoginPageTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val ins get() = InstrumentationRegistry.getInstrumentation()

    @Test fun officialSignInControlsAreVisible() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("liveQuarkLogin") == "true")
        assertTrue("Use a disposable API 29+ emulator", Build.VERSION.SDK_INT >= 29 &&
            Build.HARDWARE in setOf("goldfish", "ranchu"))
        val shot = File(ins.targetContext.cacheDir, "quark-live-login-label.png")
        if (shot.exists()) check(shot.delete()) // stale evidence must never pass
        ui.setContent { MaterialTheme { QuarkWebImportDialog("test-nas", { error("No credential import in this test") }, {}) } }

        val deadline = SystemClock.elapsedRealtime() + 90_000
        var clicked = false
        var official = false
        var sawWeb = false
        var seenMarkers = emptySet<String>()
        while (SystemClock.elapsedRealtime() < deadline) {
            var parsed: Uri? = null
            ins.runOnMainSync {
                val web = WindowInspector.getGlobalWindowViews().asSequence().flatMap { descendants(it) }
                    .filterIsInstance<WebView>().firstOrNull { it.isShown }
                parsed = web?.url?.let(Uri::parse)
            }
            val host = parsed?.host.orEmpty().lowercase()
            official = parsed?.scheme == "https" && (host == "quark.cn" || host.endsWith(".quark.cn"))
            val root = ins.uiAutomation.rootInActiveWindow
            val nodes = mutableListOf<AccessibilityNodeInfo>()
            var hasImage = false
            fun walk(n: AccessibilityNodeInfo, inWeb: Boolean) {
                val webNode = n.className?.toString() == "android.webkit.WebView"
                if (webNode) sawWeb = true
                if (n.isVisibleToUser && inWeb && !webNode) {
                    if (n.className?.toString() == "android.widget.ImageView") hasImage = true
                    else nodes += n // images, QR content and web document titles are never inspected
                }
                for (i in 0 until n.childCount) n.getChild(i)?.let { walk(it, inWeb || webNode) }
            }
            if (root != null) walk(root, false)
            if (official) {
                val labels = nodes.associateWith { n ->
                    if (n.isEditable) "" else (n.text ?: n.contentDescription)?.toString()?.trim().orEmpty()
                        .takeIf { it.length in 1..48 && !it.contains("://") }.orEmpty()
                }
                fun find(r: Regex) = labels.filterValues { r.containsMatchIn(it) }.keys
                val qr = find(Regex("(扫码|扫一扫|扫描.{0,4}二维码).{0,10}(登录|登入)|scan.{0,12}(to )?(log|sign) in", RegexOption.IGNORE_CASE))
                val instruction = find(Regex("(使用|打开|请用|推荐).{0,20}(扫码|扫一扫|扫描)|二维码.{0,5}(失效|过期)|刷新二维码|扫码后"))
                val modes = find(Regex("(手机号|手机号码|短信|验证码|密码).{0,4}登录|其他(方式|登录方式)|其他方式登录|短信验证码|获取验证码|发送验证码"))
                val sendCode = find(Regex("获取验证码|发送验证码|重新获取|send code", RegexOption.IGNORE_CASE))
                val entry = nodes.any { it.isEditable }
                seenMarkers = buildSet {
                    if (qr.isNotEmpty()) add("scan-sign-in")
                    if (instruction.isNotEmpty()) add("scan-instructions")
                    if (modes.isNotEmpty()) add("alternate-method")
                    if (entry) add("field")
                    if (sendCode.isNotEmpty()) add("code-button")
                }
                // A download page or a lone homepage Sign in button is not the sign-in form.
                val qrForm = qr.isNotEmpty() && (hasImage || modes.isNotEmpty() || instruction.any { it !in qr })
                val smsForm = entry && sendCode.isNotEmpty()
                if (qrForm || smsForm) {
                    val safeLabel = Regex("^(扫码登录|扫码快速登录|手机扫码登录|使用夸克.{0,3}扫码登录|手机号登录|手机号码登录|短信登录|短信验证码登录|验证码登录|密码登录|获取验证码|发送验证码|其他方式登录|其他登录方式|登录|Sign in|Log in)$", RegexOption.IGNORE_CASE)
                    val cropNode = (qr + modes + sendCode + labels.keys).firstOrNull {
                        it.childCount == 0 && safeLabel.matches(labels[it].orEmpty()) && validCrop(it) != null
                    }
                    val crop = cropNode?.let(::validCrop)?.let { saveLabelCrop(it, shot) } == true
                    ins.sendStatus(0, Bundle().apply { putString("quarkLiveEvidence",
                        "official-https; rendered-web-form=${if(qrForm) "qr" else "sms"}; markers=${seenMarkers.sorted()}; labelCrop=$crop") })
                    return
                }
                if (!clicked) {
                    val button = labels.entries.firstOrNull { (_, label) -> label in setOf("登录", "立即登录", "去登录", "登录/注册", "登录 / 注册", "Sign in", "Log in") }?.key
                    var target = button
                    repeat(3) { if (target != null && target?.isClickable == false) target = target?.parent }
                    if (target?.isClickable == true && target?.isVisibleToUser == true)
                        clicked = target?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
                }
            }
            SystemClock.sleep(600)
        }
        throw AssertionError("No rendered official sign-in controls. official=$official web=$sawWeb clickedEntry=$clicked visibleMarkers=${seenMarkers.sorted()}")
    }

    private fun descendants(v: View): Sequence<View> = sequence {
        yield(v)
        if (v is ViewGroup) for (i in 0 until v.childCount) yieldAll(descendants(v.getChildAt(i)))
    }

    private fun validCrop(n: AccessibilityNodeInfo): Rect? {
        val r = Rect().also(n::getBoundsInScreen)
        val d = ins.targetContext.resources.displayMetrics.density
        return r.takeIf { it.width() in 10..(205*d).toInt() && it.height() in 7..(36*d).toInt() && it.width() >= 2*it.height() }
    }

    private fun saveLabelCrop(rect: Rect, out: File): Boolean {
        val frame = ins.uiAutomation.takeScreenshot() ?: return false
        try {
            if (rect.left < 0 || rect.top < 0 || rect.right > frame.width || rect.bottom > frame.height) return false
            val label = Bitmap.createBitmap(frame, rect.left, rect.top, rect.width(), rect.height())
            return try { out.outputStream().use { label.compress(Bitmap.CompressFormat.PNG, 100, it) } }
                finally { label.recycle() }
        } finally { frame.recycle() } // full screen stays in memory; never save a QR image
    }
}
