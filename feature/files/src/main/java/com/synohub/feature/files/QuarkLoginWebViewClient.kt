package com.synohub.feature.files

import android.graphics.Bitmap
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient

internal open class QuarkLoginWebViewClient(
    private val onAddress: (String) -> Unit,
    private val onDownloadLoop: () -> Unit
) : WebViewClient() {
    private val navigation = QuarkDownloadNavigation()

    fun retryFromHome(view: WebView) {
        navigation.retry()
        view.loadUrl(QUARK_PAN_HOME_URL)
    }

    private fun intercept(view: WebView, url: String, mainFrame: Boolean, alreadyStarted: Boolean = false): Boolean {
        when (navigation.navigate(url, mainFrame)) {
            QuarkNavigationAction.ALLOW -> return false
            QuarkNavigationAction.RETURN_HOME -> {
                view.stopLoading()
                view.loadUrl(QUARK_PAN_HOME_URL)
            }
            QuarkNavigationAction.PAUSE -> {
                view.stopLoading()
                onDownloadLoop()
            }
            QuarkNavigationAction.BLOCK -> if (alreadyStarted) view.stopLoading()
        }
        return true
    }

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
        intercept(view, request.url.toString(), request.isForMainFrame)

    // Covers top-level loads which do not go through shouldOverrideUrlLoading.
    override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
        if (!intercept(view, url, true, alreadyStarted = true)) onAddress(url)
    }

    // A finish callback may be delivered for an older load; it must not spend the retry budget.
    override fun onPageFinished(view: WebView, url: String) {
        if (!navigation.paused && view.url == url && !isQuarkMobileDownloadRedirect(url)) onAddress(url)
    }
}
