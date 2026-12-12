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

private val obsoleteBundledPeerSets = setOf(
    listOf("tcp://public.easytier.top:11010"),
    listOf("tcp://dreamlife.indevs.in:11010", "wss://easytier-us.slarker.me:11011")
)
private fun CloudPkgStatus.suppliesNewPeers() = status=="running" && (version=="0.1.0-5" || canUpgradeBundled("0.1.0-5",version))

internal fun migratedConnectProfile(local:ServerProfile, status:CloudPkgStatus, exported:String):ServerProfile? {
    val old=local.easyTier
    if(old.peers !in obsoleteBundledPeerSets || old.networkName.isBlank() || old.networkSecret.isBlank() || old.nasVirtualIp.isBlank()) return null
    if(!status.suppliesNewPeers()) return null
    val actual=ProfileImportParser.parseAndMerge(exported,ServerProfile(easyTier=EasyTierConfig(peers=emptyList()))).profile.easyTier
    if(actual.networkName!=old.networkName || actual.networkSecret!=old.networkSecret ||
        actual.nasVirtualIp!=old.nasVirtualIp || actual.peers!=CONNECT_BOOTSTRAP_PEERS) return null
    return local.copy(easyTier=old.copy(peers=actual.peers))
}

/** Resolve an obsolete built-in peer only from this logged-in NAS's own verified pairing profile. */
suspend fun refreshBundledConnectPeers(client:DsmClient,profiles:ProfileRepository):ServerProfile? {
    val before=profiles.load() ?: return null
    if(before.easyTier.peers !in obsoleteBundledPeerSets || before.easyTier.networkSecret.isBlank() || client.sessionManager.packageLanIdentity()==null) return null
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

@Composable
fun ConnectSetupDialog(client:DsmClient, profiles:ProfileRepository, onConfigured:(ServerProfile)->Unit, onDismiss:()->Unit) {
    val who=remember { profiles.load()?.loginKey() }
    val base=remember { runCatching{client.activeBaseUrl()}.getOrDefault("") }
    var step by remember { mutableStateOf("check") }
    var state by remember { mutableStateOf(CloudPkgStatus()) }
    var note by remember { mutableStateOf("") }
    var offer by remember { mutableStateOf<ConnectPairRead.DifferentNetwork?>(null) }
    var offeredFor by remember { mutableStateOf<ServerProfile?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    fun current():ServerProfile {
        val p=profiles.load()
        check(p!=null && p.loginKey()==who && client.sessionManager.packageLanIdentity()!=null && client.activeBaseUrl()==base) { bi("首次配对请连接 NAS 局域网并登录 DSM。","First connect to the NAS on your LAN and sign in to DSM.") }
        requireConnectHttps(base, p)
        return p
    }
    LaunchedEffect(step,attempt) {
        try {
            if(step=="check" || step=="confirm"){
                val p=current()
                val confirmed=if(step=="confirm"){
                    check(p==offeredFor && offer!=null){bi("账号或配置已更改，请重试。","The account or configuration changed. Please retry.")}
                    offer
                }else null
                when(val read=readBoundConnectPairing(client,profiles,p,confirmed)) {
                    is ConnectPairRead.Found -> {
                        check(current()==p){bi("账号或配置已更改，请重试。","The account or configuration changed. Please retry.")}
                        if(read.profile!=p) profiles.save(read.profile)
                        onConfigured(read.profile)
                        note=bi("已从群晖读取并核对 EasyTier 配置。","EasyTier settings were read and verified against this NAS.")
                        step="done"
                    }
                    is ConnectPairRead.DifferentNetwork -> {
                        offeredFor=p;offer=read
                        note=bi("群晖返回的 EasyTier 网络与手机配置不同。要将这台手机改配到此群晖的网络吗？DSM 登录信息不变。","This NAS returned a different EasyTier network. Switch this phone to that network? Your DSM sign-in will stay the same.")
                        step="different"
                    }
                    is ConnectPairRead.NeedsSetup -> {
                        offer=null;offeredFor=null
                        state=CloudPkgStatus(read.version,read.status)
                        step="install"
                    }
                }
            }
        } catch(e:CancellationException){throw e}
        catch(e:Exception){note=e.localizedMessage ?: bi("配置失败，请重试。","Setup failed. Please retry.");step="error"}
    }
    AlertDialog(onDismissRequest=onDismiss,title={Text(bi("配置 EasyTier 远程连接","Set up EasyTier remote access"))},text={
        Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
            when(step){
                "install" -> { NativeInstallButton(client,base,NasInstallPackage.CONNECT,
                    stopped=state.status=="stopped" && !canUpgradeBundled(state.version,NasInstallPackage.CONNECT.version),
                    upgradeFrom=state.version.takeIf { canUpgradeBundled(it,NasInstallPackage.CONNECT.version) }) {step="check"}
                    if (!androidx.compose.ui.platform.LocalContext.current.resources.getBoolean(com.synohub.core.dsm.R.bool.synohub_bundles_nas_packages))
                        TextButton({step="check"}) {Text(bi("刷新安装状态","Refresh package status"))}
                }
                "done","error","different" -> Text(note)
                else -> {LinearProgressIndicator(Modifier.fillMaxWidth());Text(if(step=="check")bi("正在核对当前账号和已有配置…","Checking this NAS account and existing configuration…") else bi("正在通过 DSM HTTPS 配对…","Pairing over DSM HTTPS…"))}
            }
        }
    },confirmButton={if(step=="different") TextButton(onClick={step="confirm"}){Text(bi("改用此群晖的网络","Use this NAS network"))}
        else TextButton(onClick=onDismiss){Text(bi("关闭","Close"))}},
        dismissButton={if(step=="different") TextButton(onClick=onDismiss){Text(bi("保留原配置","Keep current settings"))}
            else if(step=="error")TextButton(onClick={attempt++;step="check"}){Text(bi("重试","Retry"))}})
}
