package com.synohub.feature.files

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.synohub.core.dsm.DsmException
import com.synohub.core.dsm.DsmClient
import com.synohub.core.dsm.bi
import kotlinx.coroutines.CancellationException
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal fun cloudPackageCenterUrl(base: String): String = base.toHttpUrl().newBuilder()
    .username("").password("").encodedPath("/").query(null).fragment(null)
    .addQueryParameter("forceDesktop","1").addQueryParameter("launchApp","SYNO.SDS.PkgManApp.Instance").build().toString()

internal fun samePackageOrigin(base: String, other: String?): Boolean {
    val a = base.toHttpUrlOrNull() ?: return false
    val b = other?.toHttpUrlOrNull() ?: return false
    return a.scheme == b.scheme && a.host == b.host && a.port == b.port && b.username.isEmpty() && b.password.isEmpty()
}

@Composable
fun CloudPackageInstall(client: DsmClient, baseUrl: String, onSwitchAccount: (() -> Unit)? = null, onReady: () -> Unit = {}) = NasPackageInstall(client, baseUrl, NasInstallPackage.CLOUD, onSwitchAccount, onReady)

@Composable
fun BtPackageInstall(client: DsmClient, baseUrl: String, onSwitchAccount: (() -> Unit)? = null, onReady: () -> Unit = {}) = NasPackageInstall(client, baseUrl, NasInstallPackage.BT, onSwitchAccount, onReady)

/** Changes are made only by an explicit user action, never when merely looking at this screen. */
@Composable
internal fun NasPackageInstall(client: DsmClient, baseUrl: String, pkg: NasInstallPackage, onSwitchAccount: (() -> Unit)?, onReady: () -> Unit = {}) = key(client, baseUrl, pkg, client.sessionManager.packageWizardAccount.collectAsState(initial = null).value) {
    var status by remember { mutableStateOf<CloudPkgStatus?>(null) }
    var admin by remember { mutableStateOf<Boolean?>(null) }
    var denied by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }

    var refresh by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf("") }
    LaunchedEffect(refresh) {
        loading = true
        denied = false
        admin = try { client.packageInstallAdmin() } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
        try {
            check(samePackageOrigin(baseUrl, client.activeBaseUrl())) { bi("连接已切换，请重新打开此页", "Connection changed; reopen this page") }
            status = client.cloudPackageStatus(pkg)
            message = ""
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            denied = e is DsmException && e.code == DsmException.CODE_NO_PERMISSION
            status = null
            message = e.localizedMessage ?: bi("套件状态读取失败", "Could not read package status")
        }
        finally { loading = false }
    }
    val s = status
    val bundles = androidx.compose.ui.platform.LocalContext.current.resources.getBoolean(com.synohub.core.dsm.R.bool.synohub_bundles_nas_packages)
    val installed = s != null && pkg.canUpgradeFromState(s.status)
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(pkg.title, style = MaterialTheme.typography.titleMedium)
            Text("DSM · x86_64 · " + (baseUrl.toHttpUrlOrNull()?.host ?: "—"))
            Text(when (s?.status) {
                null -> bi("套件状态未确认", "Package status not confirmed")
                "non_installed" -> bi("未安装", "Not installed")
                "running" -> bi("已安装，运行中", "Installed and running") + " · " + s.version
                "stopped" -> bi("已安装，已停止", "Installed and stopped") + " · " + s.version
                "start_failed" -> bi("已安装，启动失败", "Installed, start failed") + " · " + s.version
                else -> "DSM: " + s.status + " · " + s.version
            })
            if (s?.status == "start_failed" && pkg == NasInstallPackage.BT) {
                Text(
                    bi(
                        "旧版 BT 套件在非管理员写入 /SynoHub 时会拦截启动。升级到 0.2.0-1 后已改用 DSM 同源接口并按账号隔离任务队列。",
                        "Older SynoHub BT versions refuse to start if non-admins can write to /SynoHub. Updating to 0.2.0-1 switches to DSM same-origin CGI with per-account queues."
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
            if (bundles) Text(bi("直接使用当前 DSM 登录安装，无需 SSH 或手动选择文件。任务在 NAS 上运行。",
                "Install with your current DSM login. No SSH or file picker. Tasks run on the NAS."),
                style = MaterialTheme.typography.bodySmall)
            if (message.isNotBlank()) Text(message, style = MaterialTheme.typography.bodySmall)
            if (admin == false || denied) {
                if (!bundles && (s == null || s.status == "non_installed" || canUpgradeBundled(s.version,pkg.version))) ManualPackageDownload(pkg)
                Text(bi("请切换 DSM 管理员账号后安装", "Switch to a DSM administrator account to install."), color = MaterialTheme.colorScheme.error)
                if (onSwitchAccount != null) TextButton(onClick = onSwitchAccount) { Text(bi("切换账号", "Switch account")) }
            } else if (!loading && admin == true && s!=null) {
                val canUpgrade = installed && canUpgradeBundled(s.version,pkg.version)
                if(canUpgrade)
                    NativeInstallButton(client,baseUrl,pkg,stopped=false,upgradeFrom=s.version) { refresh++; onReady() }
                if(s.status == "non_installed" || (!canUpgrade && s.status in setOf("stopped","start_failed")) || s.status == "start_failed")
                    NativeInstallButton(client,baseUrl,pkg,stopped=s.status!="non_installed",retryStart=s.status=="start_failed") { refresh++; onReady() }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { refresh++ }) { Text(bi("刷新状态", "Refresh")) }
            }
        }
    }
}
