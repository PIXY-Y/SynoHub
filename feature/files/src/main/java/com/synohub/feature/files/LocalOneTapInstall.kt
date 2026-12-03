package com.synohub.feature.files

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.synohub.core.dsm.DsmClient
import com.synohub.core.dsm.bi
import kotlinx.coroutines.*

@Composable
internal fun LocalOneTapInstall(client: DsmClient, packageId: String, assetName: String, onInstalled: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val pkg = sshInstallPackages.singleOrNull { it.id == packageId && it.asset == assetName } ?: return
    val identity = client.sessionManager.packageLanIdentity()
    if (identity == null || !privateLanV4(identity.host)) {
        Text(bi("局域网一键安装需要通过 NAS 的私有 IPv4 登录；当前可用下面的 DSM 向导。","Direct installation needs a private LAN IPv4 connection. Use the DSM wizard below on this connection."),
            style=MaterialTheme.typography.bodySmall)
        return
    }
    key(identity, pkg) {
        val scope = rememberCoroutineScope()
        val pins = remember { context.getSharedPreferences("nas_install_ssh_host_keys", 0) }
        val pinKey = identity.host + ":22"
        var pending by remember { mutableStateOf<ObservedKey?>(null) }
        var busy by remember { mutableStateOf(false) }
        var message by remember { mutableStateOf("") }
        val callback by rememberUpdatedState(onInstalled)
        fun start(pin: String?) {
            if (busy) return
            busy = true
            scope.launch {
                try {
                    check(client.sessionManager.packageLanIdentity() == identity)
                    if (pin == null) {
                        message = bi("读取 SSH 主机公钥（不发送密码）…","Reading SSH host key without a password…")
                        pending = probePackageKey(identity.host)
                        message = ""
                    } else {
                        message = bi("正在校验内置安装包…", "Checking bundled package…")
                        val uri = bundledSpkUri(context, pkg)
                        val digest = withContext(Dispatchers.IO) {
                            context.assets.open(pkg.asset.removeSuffix(".spk") + ".meta").bufferedReader().use { it.readLines()[1].trim().lowercase() }
                        }
                        sshInstallBundled(client, identity, pkg, pin, digest, {
                            checkNotNull(context.contentResolver.openInputStream(uri))
                        }, { stage -> scope.launch { message = stage } })
                        message = bi("DSM 已确认套件正在运行。","DSM confirmed the package is running.")
                        callback()
                    }
                } catch (e:CancellationException) { throw e }
                catch (e:Exception) { message = (e.localizedMessage ?: "SSH error") + " · " +
                    bi("可使用下方 DSM 向导。","You can use the DSM wizard below.") }
                finally { busy=false }
            }
        }
        Column(verticalArrangement=Arrangement.spacedBy(4.dp)) {
            Button(onClick={ start(pins.getString(pinKey,null)) },enabled=!busy) {
                Text(bi("局域网一键安装","Install on LAN"))
            }
            Text(bi("使用 NAS 已开启的 SSH（22）；不更改服务、端口或 DSM 签名设置。",
                "Uses existing LAN SSH (22); leaves services, ports and DSM signing policy unchanged."),style=MaterialTheme.typography.bodySmall)
            if(busy) LinearProgressIndicator(modifier=Modifier.fillMaxWidth())
            if(message.isNotBlank()) Text(message,style=MaterialTheme.typography.bodySmall)
        }
        pending?.let { seen ->
            AlertDialog(onDismissRequest={pending=null},
                title={Text(bi("首次连接：核对 NAS 的 SSH 指纹","First connection: verify the NAS SSH fingerprint"))},
                text={Text(identity.host + ":22 · " + seen.algorithm + "\n\n" + seen.fingerprint + "\n\n" +
                    bi("请与可信管理员或已验证终端记录的指纹核对。只有完全一致才继续。确认后才会使用当前 DSM 账号安装；指纹改变将中止。",
                        "Compare with the fingerprint recorded on a trusted console or by your administrator. Only confirm an exact match. Your DSM login is used after confirmation. A changed key stops installation."))},
                confirmButton={TextButton({pending=null
                    if(pins.edit().putString(pinKey,seen.fingerprint).commit()) start(seen.fingerprint)
                    else message=bi("保存主机指纹失败","Could not save host fingerprint")
                }){Text(bi("指纹一致，安装","Fingerprint matches · Install"))}},
                dismissButton={TextButton({pending=null}){Text(bi("取消","Cancel"))}})
        }
    }
}
