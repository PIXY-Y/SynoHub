package com.synohub.core.network

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

// The vendor supplies the sharing path; the sender's loopback forward belongs to that phone only.
fun NetworkConfig.photoShareLink(activeBase: String, serverLink: String): String? {
    val active = activeBase.toHttpUrlOrNull() ?: return null
    val link = serverLink.takeIf(String::isNotBlank)?.let(active::resolve)?.takeIf { it.isPhotoShare() } ?: return null
    val address = overlayPhotoOrigin() ?: active.takeIf { !it.isLoopback() } ?: return null
    return address.withSharePath(link)
}

/** Translate a link for this NAS to the receiving phone's current LAN / EasyTier route. */
fun NetworkConfig.openPhotoShareLink(activeBase: String, received: String): String? {
    val link = received.trim().toHttpUrlOrNull()?.takeIf { it.isPhotoShare() && !it.isLoopback() } ?: return null
    val origins = listOfNotNull(overlayPhotoOrigin(), lanBaseUrl().toHttpUrlOrNull())
    if (origins.none { it.scheme == link.scheme && it.host == link.host && it.port == link.port }) return null
    return activeBase.toHttpUrlOrNull()?.withSharePath(link)
}

private fun NetworkConfig.overlayPhotoOrigin(): HttpUrl? {
    if (!easyTier.isConfigured() || easyTier.nasPort !in 1..65535) return null
    return runCatching {
        HttpUrl.Builder().scheme(if (useHttps) "https" else "http")
            .host(easyTier.nasVirtualIp.trim()).port(easyTier.nasPort).build()
    }.getOrNull()?.takeUnless { it.isLoopback() }
}

private fun HttpUrl.withSharePath(link: HttpUrl): String =
    newBuilder().encodedUsername("").encodedPassword("").encodedPath(link.encodedPath)
        .encodedQuery(link.encodedQuery).encodedFragment(link.encodedFragment).build().toString()

private fun HttpUrl.isLoopback() = host == "::1" || host == "localhost" || host.startsWith("127.")

private fun HttpUrl.isPhotoShare(): Boolean {
    if (username.isNotEmpty() || password.isNotEmpty() ||
        queryParameterNames.any { it.equals("_sid", true) || it.equals("SynoToken", true) }) return false
    // DSM Login Portal can put the same route under a Photos alias, e.g. /photos/mo/sharing/...
    val parts = pathSegments.dropLastWhile { it.isEmpty() }
    val share = when (parts.size) {
        3 -> parts
        4 -> parts.drop(1)
        else -> emptyList()
    }
    return (share.size == 3 && share[0] == "mo" && share[1] in setOf("sharing", "request") &&
        share[2].isNotBlank() && parts.none { '/' in it || '\\' in it }) ||
        (encodedPath == "/" && queryParameter("launchApp") == "SYNO.Foto.Sharing.AppInstance" &&
            !queryParameter("passphrase").isNullOrBlank())
}
