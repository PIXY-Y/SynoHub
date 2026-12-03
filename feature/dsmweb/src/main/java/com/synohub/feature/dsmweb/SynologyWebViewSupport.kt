package com.synohub.feature.dsmweb

import com.synohub.core.dsm.bi
import android.annotation.SuppressLint
import android.net.Uri
import android.net.http.SslError
import android.util.Log
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient

private const val DESKTOP_USER_AGENT =
    "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"

@SuppressLint("SetJavaScriptEnabled")
internal fun WebView.configureForSynology(
    baseUrl: String,
    sid: String?,
    trustSelfSigned: Boolean,
    pinnedCertSha256: String = "",
    onProgress: (Int) -> Unit,
    onErrorMessage: (String?) -> Unit,
    onFileChooser: ((ValueCallback<Array<Uri>>?) -> Boolean)? = null
) {
    layoutParams = ViewGroup.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.MATCH_PARENT
    )

    val cookieManager = CookieManager.getInstance()
    cookieManager.setAcceptCookie(true)
    cookieManager.setAcceptThirdPartyCookies(this, true)
    if (!sid.isNullOrBlank()) {
        cookieManager.setCookie(baseUrl, "id=$sid; Path=/")
        cookieManager.setCookie(baseUrl, "stay_login=1; Path=/")
        cookieManager.flush()
    }

    settings.apply {
        javaScriptEnabled = true
        domStorageEnabled = true
        @Suppress("DEPRECATION")
        databaseEnabled = true
        useWideViewPort = true
        loadWithOverviewMode = true
        javaScriptCanOpenWindowsAutomatically = true
        setSupportZoom(true)
        builtInZoomControls = true
        displayZoomControls = false
        mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        userAgentString = DESKTOP_USER_AGENT
    }

    webChromeClient = object : WebChromeClient() {
        override fun onProgressChanged(view: WebView?, newProgress: Int) {
            onProgress(newProgress)
        }

        override fun onConsoleMessage(consoleMessage: ConsoleMessage): Boolean {
            Log.d("SynoHub-WebView", "${consoleMessage.messageLevel()}: ${consoleMessage.message()}")
            return super.onConsoleMessage(consoleMessage)
        }

        override fun onShowFileChooser(
            webView: WebView?,
            filePathCallback: ValueCallback<Array<Uri>>?,
            fileChooserParams: FileChooserParams?
        ): Boolean = onFileChooser?.invoke(filePathCallback) ?: false
    }

    webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = false

        override fun onPageFinished(view: WebView?, url: String?) {
            Log.i("SynoHub-WebView", "Finished loading: $url")
            super.onPageFinished(view, url)
        }

        override fun onReceivedError(
            view: WebView?,
            request: WebResourceRequest?,
            error: WebResourceError?
        ) {
            if (request?.isForMainFrame == true) {
                val msg = bi("页面加载失败: ${error?.description ?: "未知错误"} (${error?.errorCode})", "Could not load page: ${error?.description ?: "Unknown error"} (${error?.errorCode})")
                Log.e("SynoHub-WebView", "$msg url=${request.url}")
                onErrorMessage(msg)
            }
        }

        @SuppressLint("WebViewClientOnReceivedSslError")
        override fun onReceivedSslError(
            view: WebView?,
            handler: SslErrorHandler?,
            error: SslError?
        ) {
            if (!trustSelfSigned || handler == null || error == null) {
                handler?.cancel()
                return
            }
            val expectedHost = runCatching { Uri.parse(baseUrl).host?.lowercase() }.getOrNull().orEmpty()
            val errorHost = runCatching { Uri.parse(error.url).host?.lowercase() }.getOrNull().orEmpty()
            val hostAllowed = expectedHost.isNotEmpty() &&
                (errorHost == expectedHost || errorHost == "127.0.0.1" || errorHost == "localhost")
            if (!hostAllowed) {
                handler.cancel()
                return
            }
            val pin = pinnedCertSha256.trim()
            if (pin.isNotEmpty() && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                val x509 = error.certificate?.x509Certificate
                if (x509 != null) {
                    val actualPin = com.synohub.core.network.HttpClientFactory.certSha256Hex(x509)
                    if (!actualPin.equals(pin, ignoreCase = true)) {
                        onErrorMessage(bi("网页 HTTPS 证书指纹与已固定的群晖证书不匹配", "The HTTPS certificate does not match the pinned NAS certificate"))
                        handler.cancel()
                        return
                    }
                }
            }
            handler.proceed()
        }
    }
}
