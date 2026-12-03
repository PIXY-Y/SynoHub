package com.synohub.feature.files

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.synohub.core.dsm.*
import com.synohub.core.network.EasyTierConfig
import com.synohub.core.network.CONNECT_BOOTSTRAP_PEERS
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal fun EasyTierConfig.hasPairing() = networkName.isNotBlank() || networkSecret.isNotBlank() || nasVirtualIp.isNotBlank()
private val obsoleteBundledPeers = listOf("tcp://public.easytier.top:11010")
private fun CloudPkgStatus.suppliesNewPeers() = status=="running" && (version=="0.1.0-4" || canUpgradeBundled("0.1.0-4",version))

internal fun migratedConnectProfile(local:ServerProfile, status:CloudPkgStatus, exported:String):ServerProfile? {
    val old=local.easyTier
    if(old.peers!=obsoleteBundledPeers || old.networkName.isBlank() || old.networkSecret.isBlank() || old.nasVirtualIp.isBlank()) return null
    if(!status.suppliesNewPeers()) return null
    val actual=ProfileImportParser.parseAndMerge(exported,ServerProfile(easyTier=EasyTierConfig(peers=emptyList()))).profile.easyTier
    if(actual.networkName!=old.networkName || actual.networkSecret!=old.networkSecret ||
        actual.nasVirtualIp!=old.nasVirtualIp || actual.peers!=CONNECT_BOOTSTRAP_PEERS) return null
    return local.copy(easyTier=old.copy(peers=actual.peers))
}

/** Resolve an obsolete built-in peer only from this logged-in NAS's own verified pairing profile. */
suspend fun refreshBundledConnectPeers(client:DsmClient,profiles:ProfileRepository):ServerProfile? {
    val before=profiles.load() ?: return null
    if(before.easyTier.peers!=obsoleteBundledPeers || before.easyTier.networkSecret.isBlank() || client.sessionManager.packageLanIdentity()==null) return null
    return try {
        val base=client.activeBaseUrl()
        if(base.toHttpUrlOrNull()?.isHttps!=true || (before.trustSelfSigned && before.pinnedCertSha256.isBlank())) return null
        val status=client.cloudPackageStatus(NasInstallPackage.CONNECT)
        if(!status.suppliesNewPeers() || client.packageInstallAdmin()!=true) return null
        val owner=client.sessionManager.gatewayAccountScope() ?: return null
        val text=NasDriveControl(client,owner,base,PackageControlEndpoint.CONNECT).call("pair").jsonPrimitive.content
        val updated=migratedConnectProfile(before,status,text) ?: return null
        if(profiles.load()!=before || client.activeBaseUrl()!=base || client.sessionManager.packageLanIdentity()==null) return null
        profiles.save(updated)
        updated
    } catch(e:CancellationException){ throw e } catch(_:Exception){ null }
}

internal fun connectProfile(text:String, current:ServerProfile):ServerProfile {
    check(!current.easyTier.hasPairing()) { bi("已有 EasyTier 配置，已保留。","Existing EasyTier settings were preserved.") }
    val cfg=ProfileImportParser.parseAndMerge(text,ServerProfile()).profile.easyTier
    check(cfg.isConfigured() && cfg.networkSecret.isNotBlank() && cfg.peers.isNotEmpty()) { bi("套件尚未返回完整配对资料。","The package did not return a complete pairing profile.") }
    return current.copy(easyTier=cfg)
}

@Composable
fun ConnectSetupDialog(client:DsmClient, profiles:ProfileRepository, onConfigured:(ServerProfile)->Unit, onDismiss:()->Unit) {
    val who=remember { profiles.load()?.loginKey() }
    val base=remember { runCatching{client.activeBaseUrl()}.getOrDefault("") }
    var step by remember { mutableStateOf("check") }
    var state by remember { mutableStateOf(CloudPkgStatus()) }
    var note by remember { mutableStateOf("") }
    var attempt by remember { mutableIntStateOf(0) }
    fun current():ServerProfile {
        val p=profiles.load()
        check(p!=null && p.loginKey()==who && client.sessionManager.packageLanIdentity()!=null && client.activeBaseUrl()==base) { bi("首次配对请连接 NAS 局域网并登录 DSM。","First connect to the NAS on your LAN and sign in to DSM.") }
        check(base.toHttpUrlOrNull()?.isHttps==true && (!p.trustSelfSigned || !p.pinnedCertSha256.isNullOrBlank())) { bi("配对需要经过验证的 DSM HTTPS：请在「修改配置」选择 HTTPS 并确认该 NAS 的证书后重试。","Use verified DSM HTTPS for first pairing. Select HTTPS in Edit Server and confirm this NAS certificate.") }
        return p
    }
    LaunchedEffect(step,attempt) {
        try {
            if(step=="check"){
                val p=current()
                if(p.easyTier.hasPairing()){note=bi("这台手机已有 EasyTier 配置，已保留，无需安装。","Existing EasyTier settings on this phone were left intact.");step="done";return@LaunchedEffect}
                check(client.packageInstallAdmin()==true) {bi("请切换 DSM 管理员账号后配置。","Switch to a DSM administrator to set up remote access.")}
                state=client.cloudPackageStatus(NasInstallPackage.CONNECT)
                if(state.status=="non_installed"){
                    val legacy=EasyTierAutoDetector(client).detect(p.lanPort)
                    if(legacy!=null && legacy.config.isConfigured() && legacy.config.networkSecret.isNotBlank()){
                        val latest=current()
                        check(!latest.easyTier.hasPairing()){bi("已有配置，已保留。","Existing settings preserved.")}
                        val updated=latest.copy(easyTier=legacy.config)
                        profiles.save(updated);onConfigured(updated)
                        note=bi("已从已有的 EasyTier 配置完成配对，未安装新套件。","Paired with the existing EasyTier installation; no new package installed.");step="done";return@LaunchedEffect
                    }
                }
                step=if(state.status=="running" && !canUpgradeBundled(state.version,NasInstallPackage.CONNECT.version)) "pair" else "install"
            }else if(step=="pair"){
                current()
                val scope=checkNotNull(client.sessionManager.gatewayAccountScope())
                val profile=NasDriveControl(client,scope,base,PackageControlEndpoint.CONNECT).call("pair").jsonPrimitive.content
                val updated=connectProfile(profile,current())
                profiles.save(updated);onConfigured(updated)
                note=bi("已配对到当前 NAS 账号。离开局域网后会按网络策略使用 EasyTier。","Paired with this NAS account. EasyTier is available away from your LAN.");step="done"
            }
        } catch(e:CancellationException){throw e}
        catch(e:Exception){note=e.localizedMessage ?: bi("配置失败，请重试。","Setup failed. Please retry.");step="error"}
    }
    AlertDialog(onDismissRequest=onDismiss,title={Text(bi("配置 EasyTier 远程连接","Set up EasyTier remote access"))},text={
        Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
            when(step){
                "install" -> { NativeInstallButton(client,base,NasInstallPackage.CONNECT,
                    stopped=state.status=="stopped" && !canUpgradeBundled(state.version,NasInstallPackage.CONNECT.version),
                    upgradeFrom=state.version.takeIf { canUpgradeBundled(it,NasInstallPackage.CONNECT.version) }) {step="pair"}
                    if (!androidx.compose.ui.platform.LocalContext.current.resources.getBoolean(com.synohub.core.dsm.R.bool.synohub_bundles_nas_packages))
                        TextButton({step="check"}) {Text(bi("刷新安装状态","Refresh package status"))}
                }
                "done","error" -> Text(note)
                else -> {LinearProgressIndicator(Modifier.fillMaxWidth());Text(if(step=="check")bi("正在核对当前账号和已有配置…","Checking this NAS account and existing configuration…") else bi("正在通过 DSM HTTPS 配对…","Pairing over DSM HTTPS…"))}
            }
        }
    },confirmButton={TextButton(onClick=onDismiss){Text(bi("关闭","Close"))}},dismissButton={if(step=="error")TextButton(onClick={attempt++;step="check"}){Text(bi("重试","Retry"))}})
}
