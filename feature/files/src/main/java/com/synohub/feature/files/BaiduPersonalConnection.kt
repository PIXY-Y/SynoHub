package com.synohub.feature.files

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.synohub.core.dsm.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest

// Cloud Sync owns this OAuth session. SynoHub reads job metadata, not account grants.
internal data class SynologyCloudSync(override val version:String=""):NasPackageSpec {
    override val id="CloudSync"; override val title="Synology Cloud Sync"; override val asset="CloudSync.spk"
}
internal fun baiduDsmWizard(base:String):String=base.toHttpUrl().newBuilder()
    .username("").password("").encodedPath("/").query(null).fragment(null)
    .addQueryParameter("forceDesktop","1").addQueryParameter("launchApp","SYNO.SDS.DSCloudSync.Instance").build().toString()
internal fun baiduConnections(data:JsonObject):List<JsonObject> =
    data.arr("conn").orEmpty().filterIsInstance<JsonObject>().filter { it.str("type")=="bd" || it.str("client_type")=="bd" }
internal suspend fun DsmClient.installCloudSync(context:Context, report:(String)->Unit) {
    val base=activeBaseUrl()
    require(packageInstallAdmin()==true){bi("请切换 DSM 管理员账号安装 Cloud Sync","Sign in as a DSM administrator to install Cloud Sync")}
    val row=get("SYNO.Core.Package.Server",2,"list",mapOf("blforcereload" to "false","blloadothers" to "false"))
        .arr("packages").orEmpty().filterIsInstance<JsonObject>().single { it.str("id")=="CloudSync" && it.str("source")=="syno" }
    val pkg=SynologyCloudSync(row.str("version"))
    val url=row.str("link").toHttpUrl()
    require(url.isHttps && url.username.isEmpty() && url.password.isEmpty() && url.port==443 &&
        (url.host=="synologydownload.com" || url.host.endsWith(".synologydownload.com") || url.host=="global.download.synology.com" || url.host=="cndl.synology.cn"))
    require(row.boolVal("silent_install",false) && listOf("eula","licence","replacepkgs","breakpkgs","deppkgs").none { row[it]?.let { x-> x!=JsonNull && x.toString() !in setOf("{}", "[]", "\"\"") }==true }) {
        bi("此版本需要在群晖套件中心检查依赖或条款。","This version requires Package Center to review dependencies or terms.")
    }
    val size=row.longVal("size",0); require(size in 1..64L*1024*1024)
    val file=File.createTempFile("synology-cloudsync-",".spk",context.cacheDir)
    try {
        report(bi("正在获取群晖签名套件…","Fetching Synology’s signed package…"))
        withContext(Dispatchers.IO) {
            val digest=MessageDigest.getInstance("MD5");var n=0L
            OkHttpClient.Builder().followRedirects(false).build().newCall(Request.Builder().url(url).build()).execute().use { resp ->
                check(resp.isSuccessful);resp.body!!.byteStream().use { src->file.outputStream().use { dst->
                    val buf=ByteArray(65536)
                    while(true){val count=src.read(buf);if(count<0)break;n+=count;check(n<=size);digest.update(buf,0,count);dst.write(buf,0,count)}
                } }
            }
            check(n==size && digest.digest().joinToString(""){"%02x".format(it)}.equals(row.str("md5"),true))
        }
        // Even a matching catalog digest is not a signature. Never override a DSM publisher warning here.
        installNativePackage(pkg,base,size,{file.inputStream()},confirmPublisher={false},chooseVolume={null},report=report)
    } finally {file.delete()}
}

@Composable
internal fun BaiduPersonalConnection(client:DsmClient) {
    val ctx=LocalContext.current; val scope=rememberCoroutineScope()
    val base=client.activeBaseUrl()
    var state by remember(base){mutableStateOf("")};var count by remember(base){mutableStateOf<Int?>(null)}
    var checking by remember(base){mutableStateOf(false)};var note by remember(base){mutableStateOf("")}
    suspend fun refresh(){
        state=client.cloudPackageStatus(SynologyCloudSync()).status
        if(state=="running" && !client.isApiAvailable("SYNO.CloudSync")) client.sessionManager.ensureApiRegistry(force=true)
        count=if(state=="running") baiduConnections(client.get("SYNO.CloudSync",1,"list_conn",mapOf("is_tray" to "false"))).size else null
    }
    fun action(block:suspend ()->Unit){if(checking)return;checking=true;scope.launch {
        try{note="";block()}catch(e:CancellationException){throw e}catch(e:Exception){note=e.localizedMessage.orEmpty()}finally{checking=false}
    }}
    LaunchedEffect(base){try{refresh()}catch(e:CancellationException){throw e}catch(e:Exception){note=e.localizedMessage.orEmpty()}}
    Column(verticalArrangement=Arrangement.spacedBy(5.dp)){
        Text(bi("使用个人百度网盘账号","Use a personal Baidu account"),style=MaterialTheme.typography.titleMedium)
        Text(bi("不用 AppKey 或 SecretKey。由群晖 Cloud Sync 保存授权并在 NAS 上同步，手机不转发文件。","No developer keys. Synology Cloud Sync holds the grant and syncs on the NAS; your phone does not relay files."),style=MaterialTheme.typography.bodySmall)
        if(state=="running"){
            Text(when(val n=count){null->bi("连接状态尚未核实","Connection not verified");0->bi("尚未绑定百度账号","No Baidu account linked");else->bi("群晖已登记的百度连接：","Baidu connections registered on this NAS: ")+n})
            Button({action { ctx.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(baiduDsmWizard(base)))) }},enabled=!checking,modifier=Modifier.fillMaxWidth()){
                Text(bi("打开群晖向导，连接百度网盘","Open Synology wizard to connect Baidu"))
            }
            Text(bi("在向导选「百度云」，在百度页面确认后选择 NAS 与网盘目录以及同步方向。仅选测试目录；首次同步会处理所选目录的内容。完成后返回并刷新。","Choose Baidu in the wizard, approve on Baidu, then choose the NAS folder, cloud folder and sync direction. Start with a test folder; the first sync processes its contents. Return and refresh."),style=MaterialTheme.typography.bodySmall)
        }else if(state in setOf("non_installed","stopped")){
            Button({ action {client.installCloudSync(ctx){note=it};refresh()} },enabled=!checking){
                Text(bi("安装或启动群晖 Cloud Sync","Install or start Synology Cloud Sync"))
            }
        }
        TextButton({action {refresh()}},enabled=!checking){ Text(bi("刷新百度绑定状态","Refresh Baidu connection")) }
        if(note.isNotEmpty())Text(note,style=MaterialTheme.typography.bodySmall)
    }
}
