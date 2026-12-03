package com.synohub.feature.files

import java.net.URI
import java.net.URISyntaxException
import java.util.Locale

internal const val QUARK_PAN_HOME_URL = "https://pan.quark.cn/"

private val mobileEntryPath = Regex("""/blm/mobile-entry(?:-[0-9]+)?(?:/.*)?""")

private fun parseUrl(rawUrl: String): URI? =
    try { URI(rawUrl.trim()) } catch (_: URISyntaxException) { null }

private fun URI.isWebLoginOrigin(): Boolean =
    scheme.equals("https", ignoreCase = true) && host.equals("pan.quark.cn", ignoreCase = true) &&
        rawUserInfo == null && (port == -1 || port == 443)

/** Match the download destinations, not words in a share name, login callback, or query. */
internal fun isQuarkMobileDownloadRedirect(rawUrl: String): Boolean =
    parseUrl(rawUrl)?.isDownloadDestination() == true

private fun URI.isDownloadDestination(): Boolean {
    if (rawUserInfo != null) return false
    val host = host?.lowercase(Locale.ROOT) ?: return false
    val path = rawPath.orEmpty()
    return when (scheme?.lowercase(Locale.ROOT)) {
        "https" -> (port == -1 || port == 443) && when (host) {
            "h5.sm.cn" -> mobileEntryPath.matches(path)
            "pan.quark.cn" -> path == "/download" || path.startsWith("/download/")
            else -> false
        }
        "quark" -> host == "pan" && path == "/home"
        "intent" -> host == "pan.quark.cn" && (path.isEmpty() || path == "/")
        // A store link is unambiguous only if its id is the Quark package, not an arbitrary app.
        "market" -> host == "details" && path.isEmpty() && rawQuery.orEmpty().split('&')
            .filter { it.substringBefore('=') == "id" } == listOf("id=com.quark.clouddrive")
        else -> false
    }
}

internal enum class QuarkNavigationAction { ALLOW, RETURN_HOME, PAUSE, BLOCK }

/** One automatic recovery per attempt. Seeing the home URL is not evidence that login succeeded. */
internal class QuarkDownloadNavigation {
    private var returnedHome = false
    var paused = false
        private set

    fun navigate(url: String, isMainFrame: Boolean): QuarkNavigationAction {
        if (!isMainFrame) return QuarkNavigationAction.ALLOW
        if (paused) return QuarkNavigationAction.BLOCK
        val uri = parseUrl(url) ?: return QuarkNavigationAction.BLOCK
        return when {
            !uri.isDownloadDestination() -> if (uri.isWebLoginOrigin()) QuarkNavigationAction.ALLOW else QuarkNavigationAction.BLOCK
            !returnedHome -> { returnedHome = true; QuarkNavigationAction.RETURN_HOME }
            else -> { paused = true; QuarkNavigationAction.PAUSE }
        }
    }

    fun retry() {
        returnedHome = false
        paused = false
    }
}
