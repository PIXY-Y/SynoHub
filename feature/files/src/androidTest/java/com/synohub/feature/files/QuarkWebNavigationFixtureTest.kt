package com.synohub.feature.files

import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.test.core.app.ActivityScenario
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Real Android WebView with the production navigation client. Every URL (including favicon and
 * subframes) receives synthetic HTML, so the tests use no live account, login or NAS.
 */
class QuarkWebNavigationFixtureTest {
    private val home = "https://pan.quark.cn/"
    private val landing = "https://h5.sm.cn/blm/mobile-entry-97/index"
    private val ordinary = home + "auth?next=mobile-entry&file=guide.apk"
    private val unrelated = "https://unrelated.invalid/landing"
    private val readyHtml = "<html><title>qa-ready</title><body>Ready</body></html>"
    private fun redirect(url: String) =
        "<html><body>Navigation<script>setTimeout(()=>location.assign('$url'),850)</script></body></html>"

    private inner class Fixture(val mode: String) {
        val homes = AtomicInteger()
        val frames = AtomicInteger()
        val ordinaryRequests = AtomicInteger()
        val unrelatedRequests = AtomicInteger()
        val loopCount = AtomicInteger()
        val manual = AtomicBoolean()
        val ready = CountDownLatch(1)
        val loop = CountDownLatch(1)
        lateinit var view: WebView
        lateinit var client: QuarkLoginWebViewClient

        fun host(activity: ComponentActivity) {
            client = object : QuarkLoginWebViewClient({}, { loopCount.incrementAndGet(); loop.countDown() }) {
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                    val body = when (request.url.toString()) {
                        home -> {
                            val n = homes.incrementAndGet()
                            when (mode) {
                                "once" -> if (n == 1) redirect(landing) else readyHtml
                                // The newly requested attempt must get its own single automatic recovery.
                                "repeat" -> if (!manual.get() || n == 3) redirect(landing) else readyHtml
                                "query" -> redirect(ordinary)
                                "external" -> """<html><body><script>
                                    setTimeout(()=>location.assign('$unrelated'),700);
                                    setTimeout(()=>location.assign('$ordinary'),1500)
                                </script></body></html>"""
                                "frame" -> """<html><body><iframe src="${home}inner"></iframe>
                                    <script>setTimeout(()=>document.title='qa-ready',2800)</script></body></html>"""
                                else -> error("Unexpected fixture")
                            }
                        }
                        home + "inner" -> { frames.incrementAndGet(); redirect(landing) }
                        ordinary -> { ordinaryRequests.incrementAndGet(); readyHtml }
                        unrelated -> { unrelatedRequests.incrementAndGet(); "<html>Wrong origin</html>" }
                        else -> "<html></html>"
                    }
                    return WebResourceResponse("text/html","UTF-8",body.byteInputStream())
                }
            }
            view = WebView(activity).apply {
                settings.javaScriptEnabled = true
                settings.cacheMode = WebSettings.LOAD_NO_CACHE
                webViewClient = client
                webChromeClient = object : WebChromeClient() {
                    override fun onReceivedTitle(view: WebView?, title: String?) {
                        if (title == "qa-ready") ready.countDown()
                    }
                }
            }
            activity.setContentView(view)
            view.loadUrl(home)
        }

        fun awaitReady() = assertTrue("WebView did not reach the synthetic ready page", ready.await(20, TimeUnit.SECONDS))
    }

    private fun run(mode: String, check: (Fixture, ActivityScenario<ComponentActivity>) -> Unit) {
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            val f = Fixture(mode)
            scenario.onActivity { f.host(it) }
            try { check(f, scenario) } finally {
                scenario.onActivity { a ->
                    a.setContentView(android.view.View(a))
                    f.view.stopLoading()
                    f.view.destroy()
                }
            }
        }
    }

    @Test fun oneLandingRedirectReturnsToReadyPage() = run("once") { f, _ ->
        f.awaitReady()
        assertEquals(2, f.homes.get())
        assertEquals(0, f.loopCount.get())
    }

    @Test fun repeatedRedirectStopsUntilExplicitRetryAndNewAttemptCanRecover() = run("repeat") { f, scenario ->
        assertTrue("Repeated download redirect did not stop", f.loop.await(20, TimeUnit.SECONDS))
        // Wait beyond the fixture's redirect interval to distinguish a real stop from another reload.
        Thread.sleep(1200)
        assertEquals(2, f.homes.get())
        assertEquals(1, f.loopCount.get())
        f.manual.set(true)
        scenario.onActivity { f.client.retryFromHome(f.view) }
        f.awaitReady()
        assertEquals(4, f.homes.get())
        assertEquals(1, f.loopCount.get())
    }

    @Test fun ordinaryLoginQueryIsNotMistakenForADownload() = run("query") { f, _ ->
        f.awaitReady()
        assertEquals(1, f.homes.get())
        assertEquals(1, f.ordinaryRequests.get())
        assertEquals(0, f.loopCount.get())
    }

    @Test fun unknownTopLevelNavigationIsCanceledWithoutLosingTheOfficialHome() = run("external") { f, _ ->
        f.awaitReady()
        assertEquals(0, f.unrelatedRequests.get())
        assertEquals(1, f.homes.get())
        assertEquals(1, f.ordinaryRequests.get())
        assertEquals(0, f.loopCount.get())
    }

    @Test fun subframeNavigationDoesNotReloadMainDocument() = run("frame") { f, _ ->
        f.awaitReady()
        assertTrue("No subframe loaded",f.frames.get() > 0)
        assertEquals(1, f.homes.get())
        assertEquals(0, f.loopCount.get())
    }
}