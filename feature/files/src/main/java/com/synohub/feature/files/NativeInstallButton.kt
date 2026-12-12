package com.synohub.feature.files

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.synohub.core.dsm.*
import kotlinx.coroutines.*

@Composable
internal fun NativeInstallButton(client:DsmClient, base:String, pkg:NasInstallPackage, stopped:Boolean, upgradeFrom:String?=null, retryStart:Boolean=false, installed:()->Unit) {
    val context=LocalContext.current
    if (!stopped && !context.resources.getBoolean(com.synohub.core.dsm.R.bool.synohub_bundles_nas_packages)) {
        ManualPackageDownload(pkg)
        return
    }
    val scope=rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    val account by client.sessionManager.packageWizardAccount.collectAsState(initial=null)
    var volumes by remember { mutableStateOf<Pair<List<String>,CompletableDeferred<String?>>?>(null) }
    if(!stopped) Text(bi(
        "签名 APK 内置的 ${pkg.title} · ${pkg.version} 是第三方套件，不是群晖发布。仅在你信任此包时点击下方按钮：这表示你同意在当前 NAS 安装并运行此包，包含 DSM 本次的第三方发布者提示（4532）。其他套件和以后的安装不在本次同意范围内。",
        "${pkg.title} · ${pkg.version} is a third-party package bundled with this signed APK, not published by Synology. Click below only if you trust it. This approves installation and startup on the current NAS, including DSM's third-party publisher notice (4532), for this package and this installation only."),
        style=MaterialTheme.typography.bodySmall)
    val newGateway = !stopped && upgradeFrom == null && pkg == NasInstallPackage.CLOUD
    val vault=remember(newGateway){if(newGateway) GatewayInstallCredential(context) else null}
    val accountScope=if(newGateway) client.sessionManager.gatewayAccountScope() else null
    var firstPassword by remember(base,account,accountScope) { mutableStateOf(if(accountScope!=null) vault?.initial(accountScope).orEmpty() else "") }
    if(upgradeFrom!=null) Text(bi("原位更新：$upgradeFrom → ${pkg.version}。保留数据，使用原安装卷，更新后启动。",
        "In-place update: $upgradeFrom → ${pkg.version}. Keep data and the original installation volume, then start."),style=MaterialTheme.typography.bodySmall)
    Button(enabled=!busy&&!account.isNullOrBlank() && (!newGateway || (firstPassword.length>=12 && firstPassword.none { it.isISOControl() })),onClick={
        if(busy)return@Button
        val byAccount=account ?: return@Button
        busy=true
        scope.launch {
            try {
                if (!stopped) note=bi("正在校验内置 SPK…","Checking the bundled SPK…")
                val uri=if(stopped) null else bundledSpkUri(context,pkg)
                val size=if(stopped) 0L else withContext(Dispatchers.IO) {
                    context.assets.open(pkg.asset.removeSuffix(".spk")+".meta").bufferedReader().use { it.readLine().toLong() }
                }
                if(newGateway) vault!!.save(checkNotNull(accountScope),firstPassword)
                client.installNativePackage(pkg,base,size,{checkNotNull(context.contentResolver.openInputStream(checkNotNull(uri)))},
                    // This capability exists only inside this click. The verified file is the named signed-APK asset;
                    // installNativePackage also checks the uploaded package ID/version, DSM account and origin.
                    confirmPublisher={ code -> !stopped && code==4532 }, chooseVolume={ choices ->
                        val answer=CompletableDeferred<String?>()
                        volumes=choices to answer
                        try { answer.await() } finally { volumes=null }
                    },report={ note=it },clickedAccount=byAccount,startOnly=stopped,upgradeFrom=upgradeFrom,firstPassword=firstPassword.takeIf { newGateway })
                firstPassword=""
                installed()
            } catch(e:CancellationException){throw e}
            catch(e:Exception){note=e.localizedMessage ?: "DSM installation error"}
            finally { busy=false }
        }
    }) {
        Text(if(stopped) (if(retryStart) bi("重试启动","Retry start") else bi("启动套件","Start package")) else if(upgradeFrom!=null)
            bi("同意并更新到 NAS","Agree and update on NAS") else when(pkg) {
                NasInstallPackage.CLOUD -> bi("一键安装网盘套件","Install drive package")
                NasInstallPackage.CONNECT -> bi("一键安装并配对","Install and pair")
                NasInstallPackage.RECYCLE -> bi("一键安装回收站套件","Install recycle bin")
                else -> bi("同意并安装到 NAS","Agree and install on NAS")
            })
    }
    if(busy) LinearProgressIndicator()
    if(note.isNotEmpty()) Text(note,style=MaterialTheme.typography.bodySmall)
    volumes?.let { (choices,answer) ->
        AlertDialog(onDismissRequest={answer.complete(null)},title={Text(bi("选择安装存储卷","Select installation volume"))},
            text={Column { choices.forEach { v -> TextButton({answer.complete(v)}) {Text(v)} } }},
            confirmButton={},dismissButton={TextButton({answer.complete(null)}) {Text(bi("取消","Cancel"))}})
    }
}
