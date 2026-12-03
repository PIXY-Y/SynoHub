package com.synohub.core.dsm

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** The first TLS handshake can save a pin after the login form's immutable draft was created. */
internal fun ServerProfile.withVerifiedLoginPin(saved:ServerProfile?,origin:String,handshakePin:String?=null):ServerProfile {
    val url=origin.toHttpUrlOrNull() ?: return this
    if(!useHttps || !trustSelfSigned || pinnedCertSha256.isNotBlank() || saved==null ||
        !saved.useHttps || !saved.trustSelfSigned ||
        saved.loginKey()!=loginKey() || !url.isHttps) return this
    // Outside-LAN sessions terminate on a local forward; only reuse a pin already bound to this
    // saved NAS+account. Never transplant a newly learned pin from an unrelated HTTP endpoint.
    val direct=url.host.equals(lanHost.trim(),true) && url.port==lanPort
    val tunnel=url.host in setOf("127.0.0.1","localhost","::1") && url.port==easyTier.localForwardPort &&
        easyTier.isConfigured() && easyTier==saved.easyTier
    val pin=saved.pinnedCertSha256.ifBlank { handshakePin.orEmpty() }
    return if((direct || tunnel) && pin.isNotBlank()) copy(pinnedCertSha256=pin) else this
}
