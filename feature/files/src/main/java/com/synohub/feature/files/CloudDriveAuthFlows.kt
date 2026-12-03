package com.synohub.feature.files

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.synohub.core.dsm.bi
import com.synohub.core.dsm.str
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URI
import java.net.URLDecoder
import java.util.concurrent.TimeUnit

private val QUARK_AUTH_COOKIE_KEYS = setOf(
    "__pus", "__puus", "b-user-id", "ctoken", "kps", "sign", "vcode", "p_skey"
)
private val COOKIE_ATTR_KEYS = setOf("path", "domain", "expires", "max-age", "samesite", "priority")

/** Merges semicolon-separated Cookie header strings in order, deduplicating by cookie name. */
internal fun mergeQuarkCookies(rawCookieLists: List<String?>): String {
    val merged = linkedMapOf<String, String>()
    rawCookieLists.forEach { raw ->
        if (raw.isNullOrBlank()) return@forEach
        raw.split(';').forEach { part ->
            val trimmed = part.trim()
            val eq = trimmed.indexOf('=')
            if (eq <= 0) return@forEach
            val key = trimmed.substring(0, eq).trim()
            val value = trimmed.substring(eq + 1).trim()
            if (key.isEmpty() || value.isEmpty() || key.lowercase() in COOKIE_ATTR_KEYS) return@forEach
            merged[key] = value
        }
    }
    return merged.entries.joinToString("; ") { "${it.key}=${it.value}" }
}

internal fun looksLikeQuarkAuthCookie(cookie: String): Boolean {
    if (cookie.isBlank()) return false
    val parsed = linkedMapOf<String, String>()
    cookie.split(';').forEach { part ->
        val trimmed = part.trim()
        val eq = trimmed.indexOf('=')
        if (eq > 0) {
            val k = trimmed.substring(0, eq).trim()
            val v = trimmed.substring(eq + 1).trim()
            if (k.isNotEmpty() && v.isNotEmpty()) parsed[k.lowercase()] = v
        }
    }
    if (parsed.keys.any { it in QUARK_AUTH_COOKIE_KEYS }) return true
    return parsed.size >= 4 && parsed.values.any { it.length >= 16 }
}

internal class AliyunQrSession(
    val qrUrl: String,
    val sid: String,
    internal val http: OkHttpClient
)

internal sealed interface AliyunQrPollResult {
    data object Waiting : AliyunQrPollResult
    data object Scanned : AliyunQrPollResult
    data class Authorized(val refreshToken: String) : AliyunQrPollResult
    data class Failed(val message: String) : AliyunQrPollResult
}

private class InMemoryBrokerCookieJar : CookieJar {
    private val store = mutableListOf<Cookie>()
    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        synchronized(store) {
            cookies.forEach { incoming ->
                store.removeAll { it.name == incoming.name && it.domain == incoming.domain && it.path == incoming.path }
                store.add(incoming)
            }
        }
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val now = System.currentTimeMillis()
        return synchronized(store) {
            store.removeAll { it.expiresAt < now }
            store.filter { it.matches(url) }
        }
    }
}

/** Talks to OpenList's hosted Aliyun Open QR endpoint without needing user app keys. */
internal class AliyunQrAuthClient(
    private val baseUrl: HttpUrl = "https://api.oplist.org".toHttpUrl(),
    private val baseHttp: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followRedirects(false)
        .build()
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun start(): AliyunQrSession = withContext(Dispatchers.IO) {
        val sessionHttp = baseHttp.newBuilder()
            .cookieJar(InMemoryBrokerCookieJar())
            .followRedirects(false)
            .build()
        val url = baseUrl.newBuilder()
            .addPathSegments("alicloud/requests")
            .addQueryParameter("client_uid", "")
            .addQueryParameter("client_key", "")
            .addQueryParameter("driver_txt", "alicloud_qr")
            .addQueryParameter("server_use", "true")
            .build()
        sessionHttp.newCall(Request.Builder().url(url).get().build()).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            val body = json.parseToJsonElement(resp.body!!.string()).jsonObject
            val qrText = body.str("text")
            val sid = body.str("sid")
            val parsed = qrText.toHttpUrlOrNull()
            require(
                parsed != null &&
                    parsed.isHttps &&
                    parsed.username.isEmpty() &&
                    parsed.password.isEmpty() &&
                    (parsed.host == "openapi.alipan.com" || parsed.host == "openapi.aliyundrive.com") &&
                    sid.isNotBlank() &&
                    sid.length <= 2048
            ) { "Invalid Aliyun QR challenge" }
            AliyunQrSession(parsed.toString(), sid, sessionHttp)
        }
    }

    suspend fun poll(session: AliyunQrSession): AliyunQrPollResult = withContext(Dispatchers.IO) {
        val url = baseUrl.newBuilder()
            .addPathSegments("alicloud/callback")
            .addQueryParameter("code", session.sid)
            .addQueryParameter("sid", session.sid)
            .addQueryParameter("server_use", "true")
            .addQueryParameter("grant_type", "authorization_code")
            .build()
        session.http.newCall(Request.Builder().url(url).get().build()).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            val body = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull()
            when (resp.code) {
                200 -> {
                    val refresh = body?.str("refresh_token").orEmpty()
                    if (refresh.isNotBlank()) AliyunQrPollResult.Authorized(refresh)
                    else AliyunQrPollResult.Failed(bi("未收到阿里云盘 Refresh Token", "Missing refresh_token from Aliyun Drive"))
                }
                401 -> when (val text = body?.str("text").orEmpty()) {
                    "Login failed:WaitLogin" -> AliyunQrPollResult.Waiting
                    "Login failed:ScanSuccess" -> AliyunQrPollResult.Scanned
                    "Login failed:QRCodeExpired" -> AliyunQrPollResult.Failed(bi("二维码已过期，请刷新后重试", "QR code expired. Refresh and try again."))
                    else -> AliyunQrPollResult.Failed(text.ifBlank { bi("阿里云盘授权未通过", "Aliyun Drive authorization declined") })
                }
                else -> AliyunQrPollResult.Failed("HTTP ${resp.code}")
            }
        }
    }
}

internal data class HostedOAuthStart(val authUrl: String, val brokerCookies: List<String>)

internal sealed interface HostedOAuthCallback {
    data class Tokens(val accessToken: String, val refreshToken: String) : HostedOAuthCallback
    data class Error(val message: String) : HostedOAuthCallback
}

/** Parses the OAuth fragment returned by OpenList's hosted callback page (`#...`). */
internal fun parseOpenListCallbackFragment(url: String, brokerHost: String = "api.oplist.org"): HostedOAuthCallback? {
    val parsed = url.toHttpUrlOrNull() ?: return null
    if (!parsed.host.equals(brokerHost, ignoreCase = true)) return null
    val rawFragment = runCatching { URI(url).rawFragment }.getOrNull().orEmpty()
    if (rawFragment.isBlank()) return null
    val params = linkedMapOf<String, String>()
    rawFragment.split('&').forEach { part ->
        val eq = part.indexOf('=')
        if (eq > 0) {
            val k = runCatching { URLDecoder.decode(part.substring(0, eq), "UTF-8") }.getOrDefault(part.substring(0, eq))
            val v = runCatching { URLDecoder.decode(part.substring(eq + 1), "UTF-8") }.getOrDefault(part.substring(eq + 1))
            params[k] = v
        }
    }
    val err = params["message_err"].orEmpty()
    if (err.isNotBlank() && err != "undefined") return HostedOAuthCallback.Error(err)
    val refresh = params["refresh_token"].orEmpty()
    if (refresh.isNotBlank() && refresh != "undefined") {
        val access = params["access_token"].orEmpty().takeIf { it != "undefined" }.orEmpty()
        return HostedOAuthCallback.Tokens(accessToken = access, refreshToken = refresh)
    }
    return null
}

/** Fetches the upstream hosted OAuth start URL + transaction cookies for Baidu Netdisk and 115 Open. */
internal class OpenListHostedOAuthClient(
    private val baseUrl: HttpUrl = "https://api.oplist.org".toHttpUrl(),
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followRedirects(false)
        .build()
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun start(driver: String): HostedOAuthStart = withContext(Dispatchers.IO) {
        val (route, driverTxt, allowedDomains, includeSecret) = when (driver) {
            "BaiduNetdisk" -> HostedSpec("baiduyun", "baiduyun_go", setOf("baidu.com"), true)
            "115 Open" -> HostedSpec("115cloud", "115cloud_go", setOf("115.com"), false)
            else -> error("Unsupported hosted OAuth driver: $driver")
        }
        val reqUrl = baseUrl.newBuilder()
            .addPathSegments("$route/requests")
            .addQueryParameter("client_uid", "")
            .addQueryParameter("client_key", "")
            .apply { if (includeSecret) addQueryParameter("secret_key", "") }
            .addQueryParameter("driver_txt", driverTxt)
            .addQueryParameter("server_use", "true")
            .build()
        http.newCall(Request.Builder().url(reqUrl).get().build()).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            val body = json.parseToJsonElement(resp.body!!.string()).jsonObject
            val authText = body.str("text")
            val authUrl = authText.toHttpUrlOrNull()
            require(
                authUrl != null &&
                    authUrl.isHttps &&
                    authUrl.username.isEmpty() &&
                    authUrl.password.isEmpty() &&
                    (allowedDomains.any { d -> authUrl.host == d || authUrl.host.endsWith(".$d") } || authUrl.host == baseUrl.host)
            ) { "Invalid hosted OAuth URL" }
            HostedOAuthStart(authUrl.toString(), resp.headers("Set-Cookie"))
        }
    }

    private data class HostedSpec(
        val route: String,
        val driverTxt: String,
        val allowedDomains: Set<String>,
        val includeSecret: Boolean
    )
}

internal fun encodeQrMatrix(content: String, sizePx: Int = 512): BooleanArray {
    val hints = mapOf(
        EncodeHintType.MARGIN to 1,
        EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
        EncodeHintType.CHARACTER_SET to "UTF-8"
    )
    val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
    val w = matrix.width
    val h = matrix.height
    val bits = BooleanArray(w * h)
    for (y in 0 until h) {
        val rowOffset = y * w
        for (x in 0 until w) {
            bits[rowOffset + x] = matrix[x, y]
        }
    }
    return bits
}

internal fun generateQrBitmap(content: String, sizePx: Int = 512): Bitmap {
    val bits = encodeQrMatrix(content, sizePx)
    val pixels = IntArray(bits.size) { i -> if (bits[i]) Color.BLACK else Color.WHITE }
    return Bitmap.createBitmap(pixels, sizePx, sizePx, Bitmap.Config.ARGB_8888)
}

private fun clearWebViewSessionState() {
    runCatching {
        CookieManager.getInstance().apply {
            removeAllCookies(null)
            flush()
        }
        WebStorage.getInstance().deleteAllData()
    }
}

private const val QUARK_DESKTOP_USER_AGENT =
    "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

/**
 * Rewrites an Android WebView User-Agent into a desktop Chrome User-Agent so `pan.quark.cn`
 * serves the web login portal instead of redirecting to the mobile app download landing page.
 */
internal fun desktopQuarkUserAgent(defaultUa: String): String {
    val trimmed = defaultUa.trim()
    if (trimmed.isEmpty()) return QUARK_DESKTOP_USER_AGENT
    val rewritten = trimmed
        .replace(Regex("""\([^)]*Android[^)]*\)""", RegexOption.IGNORE_CASE), "(X11; Linux x86_64)")
        .replace("; wv)", ")")
        .replace(Regex("""\s+Mobile(?=\s+Safari/)""", RegexOption.IGNORE_CASE), "")
        .replace(Regex("""\s{2,}"""), " ")
        .trim()
    return if (
        rewritten.isEmpty() ||
        rewritten.contains("Android", ignoreCase = true) ||
        !rewritten.contains("Mozilla/", ignoreCase = true)
    ) {
        QUARK_DESKTOP_USER_AGENT
    } else {
        rewritten
    }
}

/**
 * Detects backend/gateway error messages indicating that a mounted Quark Drive cookie has expired
 * or become invalid and requires re-login renewal.
 */
internal fun looksLikeQuarkCookieExpired(message: String): Boolean {
    val trimmed = message.trim()
    if (trimmed.isEmpty()) return false
    val lower = trimmed.lowercase()
    return listOf(
        "cookie",
        "401",
        "unauthorized",
        "expired",
        "invalid token",
        "token invalid",
        "not login",
        "need login",
        "please login",
        "relogin",
        "re-login",
        "过期",
        "失效",
        "未登录",
        "重新登录",
        "凭证"
    ).any { lower.contains(it) }
}

@Composable
internal fun QuarkWebImportDialog(
    nasLabel: String,
    onImported: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var progress by remember { mutableIntStateOf(0) }
    var currentUrl by remember { mutableStateOf(QUARK_PAN_HOME_URL) }
    var errorNote by remember { mutableStateOf("") }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var downloadPaused by remember { mutableStateOf(false) }
    val navigationClient = remember {
        QuarkLoginWebViewClient(onAddress = { currentUrl = it }, onDownloadLoop = { downloadPaused = true })
    }
    fun retryDesktopHome() {
        webViewRef?.let { view ->
            downloadPaused = false
            errorNote = ""
            navigationClient.retryFromHome(view)
        }
    }

    DisposableEffect(Unit) {
        clearWebViewSessionState()
        onDispose {
            clearWebViewSessionState()
            webViewRef?.apply {
                stopLoading()
                loadUrl("about:blank")
                destroy()
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .widthIn(max = 720.dp)
                .fillMaxHeight(0.90f),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface
        ) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            bi("登录夸克网盘并导入", "Sign in to Quark and import"),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            currentUrl,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                    IconButton(onClick = { if (downloadPaused) retryDesktopHome() else webViewRef?.reload() }) {
                        Icon(Icons.Outlined.Refresh, bi("刷新页面", "Reload"))
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Outlined.Close, bi("关闭", "Close"))
                    }
                }

                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow
                ) {
                    Text(
                        bi(
                            "夸克暂无官方第三方授权接口。请在下方登录本人账号后点击「确认导入」，凭证仅直接写入你的群晖 NAS（$nasLabel），提交后立即清空手机临时会话。",
                            "Quark has no public OAuth API. Sign in below and tap Confirm Import to save your credential directly to your NAS ($nasLabel); local browser data is cleared afterward."
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(10.dp)
                    )
                }

                if (progress in 1..99) {
                    LinearProgressIndicator(
                        progress = { progress / 100f },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp)
                    )
                } else {
                    HorizontalDivider(Modifier.padding(top = 6.dp))
                }

                AndroidView(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                            CookieManager.getInstance().setAcceptCookie(true)
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                            settings.apply {
                                javaScriptEnabled = true
                                domStorageEnabled = true
                                useWideViewPort = true
                                loadWithOverviewMode = true
                                setSupportZoom(true)
                                builtInZoomControls = true
                                displayZoomControls = false
                                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                userAgentString = desktopQuarkUserAgent(userAgentString.orEmpty())
                            }
                            webViewClient = navigationClient
                            webChromeClient = object : WebChromeClient() {
                                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                    progress = newProgress
                                }
                            }
                            loadUrl(QUARK_PAN_HOME_URL)
                            webViewRef = this
                        }
                    }
                )

                HorizontalDivider()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (downloadPaused) {
                        Text(
                            bi("夸克再次跳向 App 下载页，已停止跳转。", "Quark tried to open the app download page again. Navigation has been stopped."),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                        TextButton(onClick = { retryDesktopHome() }) {
                            Text(bi("重新打开夸克网页版", "Retry Quark web sign-in"))
                        }
                    } else if (errorNote.isNotBlank()) {
                        Text(
                            errorNote,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(onClick = onDismiss) {
                            Text(bi("取消", "Cancel"))
                        }
                        Spacer(Modifier.weight(1f))
                        Button(
                            shape = RoundedCornerShape(12.dp),
                            onClick = {
                                val cm = CookieManager.getInstance()
                                cm.flush()
                                val merged = mergeQuarkCookies(
                                    listOf(
                                        cm.getCookie("https://quark.cn"),
                                        cm.getCookie("https://uop.quark.cn"),
                                        cm.getCookie("https://pan.quark.cn"),
                                        cm.getCookie("https://drive-pc.quark.cn")
                                    )
                                )
                                if (!looksLikeQuarkAuthCookie(merged)) {
                                    errorNote = bi(
                                        "暂未检测到夸克登录凭证，请先在上方页面完成登录并进入网盘后再点确认。",
                                        "Quark session not detected yet. Finish signing in above before confirming."
                                    )
                                } else {
                                    clearWebViewSessionState()
                                    onImported(merged)
                                }
                            }
                        ) {
                            Text(bi("我已登录，确认导入到 NAS", "Signed in, import to NAS"))
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun AliyunQrAuthDialog(
    onAuthorized: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var reloadKey by remember { mutableIntStateOf(0) }
    var session by remember { mutableStateOf<AliyunQrSession?>(null) }
    var qrBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var statusText by remember { mutableStateOf("正在生成阿里云盘授权二维码…" to "Generating Aliyun Drive QR code…") }
    var errorText by remember { mutableStateOf("") }
    var scanned by remember { mutableStateOf(false) }

    LaunchedEffect(reloadKey) {
        session = null
        qrBitmap = null
        errorText = ""
        scanned = false
        statusText = "正在生成阿里云盘授权二维码…" to "Generating Aliyun Drive QR code…"
        try {
            val client = AliyunQrAuthClient()
            val s = client.start()
            val bmp = withContext(Dispatchers.Default) { generateQrBitmap(s.qrUrl, 512) }
            session = s
            qrBitmap = bmp
            statusText = "请使用「阿里云盘」App 扫码，或点下方在本机打开授权" to "Scan with the Aliyun Drive app or open it directly below"
            while (true) {
                delay(2000)
                when (val res = client.poll(s)) {
                    AliyunQrPollResult.Waiting -> Unit
                    AliyunQrPollResult.Scanned -> {
                        scanned = true
                        statusText = "已扫码！请在阿里云盘 App 点击「确认登录」" to "Scanned! Tap Confirm inside the Aliyun Drive app."
                    }
                    is AliyunQrPollResult.Authorized -> {
                        onAuthorized(res.refreshToken)
                        return@LaunchedEffect
                    }
                    is AliyunQrPollResult.Failed -> {
                        errorText = res.message
                        return@LaunchedEffect
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            errorText = e.message ?: bi("获取二维码失败", "Could not request QR code")
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(bi("阿里云盘扫码授权", "Aliyun Drive QR Authorization")) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        val bmp = qrBitmap
                        if (bmp != null) {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = bi("阿里云盘授权二维码", "Aliyun Drive authorization QR code"),
                                modifier = Modifier
                                    .size(200.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(androidx.compose.ui.graphics.Color.White)
                                    .padding(6.dp)
                            )
                        } else if (errorText.isEmpty()) {
                            Box(Modifier.size(200.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator()
                            }
                        } else {
                            Box(Modifier.size(140.dp), contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Outlined.QrCode2,
                                    contentDescription = null,
                                    modifier = Modifier.size(56.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                Text(
                    text = errorText.ifBlank { bi(statusText.first,statusText.second) },
                    style = MaterialTheme.typography.bodySmall,
                    color = when {
                        errorText.isNotBlank() -> MaterialTheme.colorScheme.error
                        scanned -> MaterialTheme.colorScheme.primary
                        else -> MaterialTheme.colorScheme.onSurface
                    }
                )

                session?.let { s ->
                    FilledTonalButton(
                        onClick = {
                            val opened = runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(s.qrUrl)))
                                true
                            }.getOrDefault(false)
                            if (!opened) {
                                errorText = bi("未检测到阿里云盘应用，请用另一台设备扫码", "Aliyun Drive app not installed; scan the QR code instead.")
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(bi("在本机打开阿里云盘直接确认", "Open Aliyun Drive app to approve"))
                    }
                }

                Text(
                    bi(
                        "使用 OpenList 上游托管扫码服务（api.oplist.org），无需自行申请开发者账号。",
                        "Uses OpenList's hosted OAuth broker (api.oplist.org). No developer app keys required."
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            if (errorText.isNotBlank()) {
                TextButton(onClick = { reloadKey++ }) {
                    Text(bi("刷新二维码", "Refresh QR"))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(bi("取消", "Cancel"))
            }
        }
    )
}

@Composable
internal fun OpenListOAuthWebDialog(
    providerTitle: String,
    driver: String,
    onAuthorized: (Map<String, String>) -> Unit,
    onDismiss: () -> Unit
) {
    var startInfo by remember { mutableStateOf<HostedOAuthStart?>(null) }
    var progress by remember { mutableIntStateOf(0) }
    var errorNote by remember { mutableStateOf("") }
    var completed by remember { mutableStateOf(false) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    val latestOnAuthorized by rememberUpdatedState(onAuthorized)

    LaunchedEffect(driver) {
        errorNote = ""
        startInfo = null
        completed = false
        clearWebViewSessionState()
        try {
            val s = OpenListHostedOAuthClient().start(driver)
            val cm = CookieManager.getInstance()
            cm.setAcceptCookie(true)
            s.brokerCookies.forEach { cookieHeader ->
                cm.setCookie("https://api.oplist.org/", cookieHeader)
            }
            cm.flush()
            startInfo = s
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            errorNote = e.message ?: bi("发起授权失败", "Failed to start authorization")
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            clearWebViewSessionState()
            webViewRef?.apply {
                stopLoading()
                loadUrl("about:blank")
                destroy()
            }
        }
    }

    fun inspectUrl(url: String?) {
        if (completed || url.isNullOrBlank()) return
        when (val cb = parseOpenListCallbackFragment(url)) {
            is HostedOAuthCallback.Error -> {
                completed = true
                errorNote = cb.message
            }
            is HostedOAuthCallback.Tokens -> {
                if (driver == "115 Open" && cb.accessToken.isBlank()) {
                    completed = true
                    errorNote = bi("115 未返回 access_token，请重试授权", "Missing access_token from 115; please try again.")
                    return
                }
                completed = true
                val values = if (driver == "115 Open") {
                    mapOf("access_token" to cb.accessToken, "refresh_token" to cb.refreshToken)
                } else {
                    mapOf("refresh_token" to cb.refreshToken)
                }
                clearWebViewSessionState()
                latestOnAuthorized(values)
            }
            null -> Unit
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .widthIn(max = 720.dp)
                .fillMaxHeight(0.88f),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface
        ) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        bi("$providerTitle 一键授权", "$providerTitle Authorization"),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Outlined.Close, bi("关闭", "Close"))
                    }
                }

                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow
                ) {
                    Text(
                        bi(
                            "使用 OpenList 上游托管授权服务（api.oplist.org）。登录后点击同意授权，凭证会自动回填并挂载到你的群晖 NAS。",
                            "Uses OpenList's hosted OAuth broker (api.oplist.org). Sign in and approve; tokens are returned automatically to mount on your NAS."
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(10.dp)
                    )
                }

                if (progress in 1..99 || (startInfo == null && errorNote.isEmpty())) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp)
                    )
                } else {
                    HorizontalDivider(Modifier.padding(top = 6.dp))
                }

                if (errorNote.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(20.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(errorNote, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                            OutlinedButton(onClick = onDismiss) { Text(bi("返回", "Back")) }
                        }
                    }
                } else {
                    val info = startInfo
                    if (info != null) {
                        AndroidView(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            factory = { ctx ->
                                WebView(ctx).apply {
                                    layoutParams = ViewGroup.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.MATCH_PARENT
                                    )
                                    CookieManager.getInstance().setAcceptCookie(true)
                                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                                    settings.apply {
                                        javaScriptEnabled = true
                                        domStorageEnabled = true
                                        useWideViewPort = true
                                        loadWithOverviewMode = true
                                        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                    }
                                    webViewClient = object : WebViewClient() {
                                        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                            inspectUrl(request?.url?.toString())
                                            return completed
                                        }

                                        override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                                            inspectUrl(url)
                                        }

                                        override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                                            inspectUrl(url)
                                        }

                                        override fun onPageFinished(view: WebView?, url: String?) {
                                            inspectUrl(url)
                                        }
                                    }
                                    webChromeClient = object : WebChromeClient() {
                                        override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                            progress = newProgress
                                        }
                                    }
                                    loadUrl(info.authUrl)
                                    webViewRef = this
                                }
                            }
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(bi("正在准备授权页面…", "Preparing authorization page…"), style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        }
    }
}
