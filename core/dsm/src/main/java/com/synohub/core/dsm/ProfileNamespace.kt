package com.synohub.core.dsm

/** Keeps local transfer settings isolated by DSM account/NAS, including tunnel-only installations. */
fun ServerProfile.storageNamespace(): String {
    val id = listOf(username, lanHost, lanPort.toString(), easyTier.networkName, easyTier.nasVirtualIp).joinToString("\u0000")
    return java.security.MessageDigest.getInstance("SHA-256").digest(id.toByteArray()).joinToString("") { "%02x".format(it) }
}
