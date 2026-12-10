package com.synohub.feature.files

import com.synohub.core.dsm.*
import com.synohub.core.network.EasyTierConfig
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Pairing material is independent of whether the user has enabled the tunnel. */
fun EasyTierConfig.hasUsablePairing() = networkName.isNotBlank() && networkSecret.isNotBlank() &&
    nasVirtualIp.isNotBlank() && nasPort in 1..65535 && peers.any { it.isNotBlank() }

sealed interface ConnectPairRead {
    class Found(val profile:ServerProfile, val source:String):ConnectPairRead
    /** Kept in the setup dialog only; no printable credential-bearing data class. */
    class DifferentNetwork internal constructor(internal val offered:EasyTierConfig):ConnectPairRead
    data class NeedsSetup(val status:String, val version:String):ConnectPairRead
}

private fun incomplete():Nothing = error(bi("群晖未返回完整的 EasyTier 配对资料。","The NAS did not return a complete EasyTier pairing profile."))

private fun pairedConfig(toml:String):EasyTierConfig {
    // The authenticated package exports client TOML. Never fill missing fields from this phone.
    val blank=EasyTierConfig(peers=emptyList(),nasPort=0)
    val cfg=ProfileImportParser.parseAndMerge(toml,ServerProfile(easyTier=blank)).profile.easyTier
    return cfg.takeIf { it.hasUsablePairing() } ?: incomplete()
}

private fun mergePairing(current:ServerProfile, found:EasyTierConfig, source:String,
    confirmed:ConnectPairRead.DifferentNetwork?=null):ConnectPairRead {
    if(!found.hasUsablePairing()) incomplete()
    val old=current.easyTier
    fun conflicts(a:String,b:String)=a.isNotBlank() && a!=b
    val different=conflicts(old.networkName,found.networkName) || conflicts(old.networkSecret,found.networkSecret) ||
        conflicts(old.nasVirtualIp,found.nasVirtualIp)
    if(different && confirmed?.offered!=found) return ConnectPairRead.DifferentNetwork(found)
    // A complete, matching manual profile may have custom peers, forwards or an assigned phone IP.
    val config=if(different) found.copy(localForwardPort=old.localForwardPort)
        else if(old.hasUsablePairing()) old.copy(nasPort=found.nasPort) else found.copy(
        ipv4=old.ipv4.ifBlank { found.ipv4 },localForwardPort=old.localForwardPort,
        extraForwards=old.extraForwards.ifEmpty { found.extraForwards })
    return ConnectPairRead.Found(current.copy(easyTier=config.copy(directUplink=old.directUplink)),source)
}

internal fun connectProfile(text:String,current:ServerProfile):ServerProfile =
    (mergePairing(current,pairedConfig(text),"SynoHub Connect") as? ConnectPairRead.Found)?.profile
        ?: error(bi("手机上的 EasyTier 网络与群晖返回的不同，已保留原配置。","The NAS returned a different EasyTier network. Your settings were kept."))

/** Read-only decision shared by first login, the manual read action and the setup dialog. */
internal suspend fun resolveConnectPairing(current:ServerProfile,status:CloudPkgStatus,
    pair:suspend ()->String, legacy:suspend ()->EasyTierConfig?,confirmed:ConnectPairRead.DifferentNetwork?=null):ConnectPairRead {
    fun setup()=ConnectPairRead.NeedsSetup(status.status,status.version)
    return when(status.status) {
        "running" -> if(canUpgradeBundled(status.version,"0.1.0-3")) setup() else
            mergePairing(current,pairedConfig(pair()),"SynoHub Connect",confirmed)
        "non_installed" -> legacy()?.let { mergePairing(current,it,bi("已有 EasyTier 配置","Existing EasyTier installation"),confirmed) } ?: setup()
        "stopped" -> setup()
        else -> error(bi("DSM 尚未确认远程连接套件状态，请稍后重试。","DSM has not confirmed the remote access package status. Please retry."))
    }
}

internal fun requireConnectHttps(base:String, profile:ServerProfile) {
    check(base.toHttpUrlOrNull()?.isHttps==true) {
        bi("当前是 HTTP。请在「修改配置」中开启 HTTPS，用 DSM 的 HTTPS 端口（默认 5001）重新登录后再配对。","This connection uses HTTP. In Edit Server, select HTTPS and sign in again on your DSM HTTPS port (normally 5001), then pair.")
    }
    check(!profile.trustSelfSigned || profile.pinnedCertSha256.isNotBlank()) {
        bi("尚未确认此 NAS 的 HTTPS 证书。自签证书请先通过 HTTPS 重新登录；若使用系统信任的证书，可在修改配置中关闭「信任自签名证书」再登录。","This NAS has no saved certificate fingerprint. For a self-signed certificate, sign in again over HTTPS. For a publicly trusted certificate, turn off Trust self-signed cert in Edit Server and sign in again.")
    }
}

/** Never send a pairing request to a different NAS/account or fall through to legacy discovery on errors. */
suspend fun readConnectPairing(client:DsmClient,profiles:ProfileRepository,expected:ServerProfile):ConnectPairRead =
    readBoundConnectPairing(client,profiles,expected,null)

/** The dialog passes confirmation only after an explicit click, not from background readers. */
internal suspend fun readBoundConnectPairing(client:DsmClient,profiles:ProfileRepository,expected:ServerProfile,
    confirmed:ConnectPairRead.DifferentNetwork?):ConnectPairRead {
    val origin=client.activeBaseUrl()
    val identity=client.sessionManager.packageLanIdentity()
    val owner=client.sessionManager.gatewayAccountScope()
    fun checkBound() {
        check(identity!=null && owner!=null && identity==client.sessionManager.packageLanIdentity() &&
            owner==client.sessionManager.gatewayAccountScope() && profiles.load()==expected && origin==client.activeBaseUrl()) {
            bi("请在当前 NAS 的局域网登录 DSM 后重试。","Sign in to this NAS over its LAN and try again.")
        }
        requireConnectHttps(origin, expected)
    }
    checkBound()
    check(client.packageInstallAdmin()==true) { bi("请切换 DSM 管理员账号后配置。","Switch to a DSM administrator to set up remote access.") }
    checkBound()
    val status=client.cloudPackageStatus(NasInstallPackage.CONNECT)
    checkBound()
    val result=resolveConnectPairing(expected,status,pair={
        val data=NasDriveControl(client,checkNotNull(owner),origin,PackageControlEndpoint.CONNECT).call("pair")
        (data as? JsonPrimitive)?.takeIf { it.isString }?.content ?: incomplete()
    },legacy={ EasyTierAutoDetector(client).detect(expected.lanPort)?.config },confirmed=confirmed)
    checkBound()
    return result
}
