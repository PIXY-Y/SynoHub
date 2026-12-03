package com.synohub.feature.files

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.net.http.SslCertificate
import android.net.http.SslError
import android.view.View
import android.webkit.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import com.synohub.core.dsm.DsmClient
import com.synohub.core.dsm.bi
import com.synohub.core.network.HttpClientFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.DigestInputStream
import java.security.MessageDigest

class InstallSpkProvider : FileProvider()

/** The picker may provide one APK-bundled file, not the device's filesystem. */
internal suspend fun bundledSpkUri(context: Context, pkg: NasInstallPackage): Uri = withContext(Dispatchers.IO) {
    val (size, expected, version) = context.assets.open(pkg.asset.removeSuffix(".spk") + ".meta").bufferedReader().use { it.readLines() }
    check(version==pkg.version) { "Bundled SPK version does not match reviewed version" }
    val dir = File(context.cacheDir, "verified-spk").apply { mkdirs() }
    val dest = File(dir, pkg.asset)
    val tmp = File.createTempFile("verify-", ".tmp", dir)
    try {
        val digest = MessageDigest.getInstance("SHA-256")
        val count = context.assets.open(pkg.asset).use { asset ->
            DigestInputStream(asset, digest).use { src -> tmp.outputStream().buffered().use { dst -> src.copyTo(dst) } }
        }
        val sha = digest.digest().joinToString("") { "%02x".format(it) }
        check(count == size.toLong() && sha.equals(expected, ignoreCase = true)) { "Bundled SPK verification failed: " + pkg.id }
        Files.move(tmp.toPath(), dest.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        FileProvider.getUriForFile(context, context.packageName + ".installspk", dest)
    } finally { tmp.delete() }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun BundledPackageWizard(client: DsmClient, baseUrl: String, pkg: NasInstallPackage, forInstall: Boolean, close: () -> Unit) {
    val context = LocalContext.current
    val url = remember(baseUrl) { cloudPackageCenterUrl(baseUrl) }
    var attachment by remember { mutableStateOf<Uri?>(null) }
    var problem by remember { mutableStateOf("") }
    var ready by remember { mutableStateOf(false) }
    LaunchedEffect(pkg, url) {
        try {
            check(samePackageOrigin(url, client.activeBaseUrl())) { bi("连接已切换，请重新打开", "Connection changed; reopen the installer") }
            if (forInstall) attachment = bundledSpkUri(context, pkg)
            ready = true
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { problem = e.localizedMessage ?: "SPK error" }
    }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().systemBarsPadding()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(pkg.title, Modifier.weight(1f).padding(vertical = 8.dp), style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = close) { Text(bi("关闭并核对", "Close & check")) }
                }
                if (forInstall) Text(bi("DSM 套件中心 → 手动安装 → 浏览。浏览时会自动选中内置 SPK；按 DSM 提示审核并应用。如提示登录，请登录当前 NAS。",
                    "DSM Package Center → Manual Install → Browse. Browse selects the bundled SPK; review and apply in DSM. Sign in to this NAS if prompted."),
                    Modifier.padding(horizontal = 10.dp), style = MaterialTheme.typography.bodySmall)
                if (problem.isNotBlank()) Text(problem, Modifier.padding(10.dp), color = MaterialTheme.colorScheme.error)
                if (!ready && problem.isBlank()) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (ready) AndroidView(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
                            settings.apply {
                                javaScriptEnabled = true // DSM's own interface; no JS bridge or injected scripts
                                domStorageEnabled = true
                                // Request the desktop Package Center instead of DSM's mobile landing page.
                                userAgentString = userAgentString.replace(Regex("\\(Linux;[^)]*Android[^)]*\\)"), "(X11; Linux x86_64)").replace(" Mobile Safari/", " Safari/")
                                allowFileAccess = false
                                allowContentAccess = false
                                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                useWideViewPort = true
                                loadWithOverviewMode = true
                                builtInZoomControls = true
                                displayZoomControls = false
                            }
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
                            fun allowed(target: String?) = samePackageOrigin(url, target) && samePackageOrigin(url, client.activeBaseUrl())
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                                    !allowed(request.url.toString())
                                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                                    val target = request.url
                                    return if (target.scheme in listOf("http","https") && !allowed(target.toString()))
                                        WebResourceResponse("text/plain", "utf-8", 403, "Outside NAS", emptyMap(), null)
                                    else super.shouldInterceptRequest(view, request)
                                }
                                override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                                    val bytes = SslCertificate.saveState(error.certificate)?.getByteArray("x509-certificate")
                                    val pin = client.sessionManager.packageWizardTlsPin()
                                    if (allowed(error.url) && bytes != null && pin != null && HttpClientFactory.sha256Hex(bytes).equals(pin, true))
                                        handler.proceed()
                                    else {
                                        handler.cancel()
                                        problem = bi("DSM 证书未通过本 NAS 已保存的信任校验。请核对连接地址及证书。", "The certificate did not match this NAS profile. Verify the address and certificate.")
                                    }
                                }
                            }
                            webChromeClient = object : WebChromeClient() {
                                override fun onShowFileChooser(view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
                                    val chosen = attachment
                                    callback.onReceiveValue(if (chosen != null && allowed(view.url) && params.mode == FileChooserParams.MODE_OPEN) arrayOf(chosen) else null)
                                    return true
                                }
                            }
                            loadUrl(url)
                        }
                    },
                    onRelease = { it.stopLoading(); it.webChromeClient = null; it.destroy() }
                )
            }
        }
    }
}
