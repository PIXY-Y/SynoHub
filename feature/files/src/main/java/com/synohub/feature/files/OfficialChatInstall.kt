package com.synohub.feature.files

import android.content.Context
import com.synohub.core.dsm.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

internal fun officialSpkUrl(url:String):HttpUrl {
    val u=url.toHttpUrlOrNull()
    // These are first-party package/CDN zones, not Package Center's optional third-party sources.
    check(u!=null && u.isHttps && u.port==443 && u.username.isEmpty() && u.password.isEmpty() &&
        u.fragment==null && (u.host in setOf("archive.synology.com","global.download.synology.com","cndl.synology.cn","synologydownload.com") || u.host.endsWith(".synologydownload.com"))) {
        bi("下载地址不是群晖官方 HTTPS 软件源。","This is not an official Synology HTTPS download source.")
    }
    return u
}

internal data class OfficialSpec(override val id:String,override val title:String, override val version:String):NasPackageSpec{
    override val asset:String get()=id+".spk"
}

private val officialDownloads=OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
    .readTimeout(40,TimeUnit.SECONDS).build()

// SynoHub release observation of the original Synology CDN file (not a checksum published by Synology).
internal fun observedChatHash(pkg:DsmMarketPackage):String? = if(pkg.id=="Chat" && pkg.version=="2.4.9-22206" && pkg.platform=="x86_64" &&
    pkg.size==37267499L && officialSpkUrl(pkg.link).pathSegments.last()=="Chat-x86_64-2.4.9-22206.spk")
    "b3f9e7e889e6aad387b5d2220bd2a6c0f365ea4f9604c248111782741cd69699" else null

internal suspend fun stageOfficialSpk(cache:File, link:String, bytes:Long, md5:String, http:Call.Factory=officialDownloads,sha256:String="",allowSignatureOnly:Boolean=false,
                                     use:suspend(File)->Unit) {
    var url=officialSpkUrl(link)
    // Content length is the DSM catalog's byte count; its digest complements the final DSM signature check.
    require(bytes>0 && (sha256.isNotEmpty() || md5.isNotEmpty() || allowSignatureOnly) && (sha256.isEmpty() || sha256.matches(Regex("[A-Fa-f0-9]{64}"))) && (md5.isEmpty() || md5.matches(Regex("[A-Fa-f0-9]{32}")))) { bi("套件目录缺少有效的下载校验信息。","Package catalog did not supply a valid size and digest.") }
    val f=File(cache,"synohub-official-${java.util.UUID.randomUUID()}.spk")
    var created=false
    try {
        withContext(Dispatchers.IO){
            check(f.createNewFile());created=true
            var redirects=0
            while(true){
                val call=http.newCall(Request.Builder().url(url).build())
                val cancel=launch(start=CoroutineStart.UNDISPATCHED){try{awaitCancellation()}finally{call.cancel()}}
                try{
                    val next=call.execute().use response@{r ->
                        // A test factory or interceptor must not silently switch origin either.
                        check(r.request.url==url) { "Unexpected redirect" }
                        if(r.code in setOf(301,302,303,307,308)){
                            check(++redirects<=5) { bi("群晖下载重定向次数过多。","Too many package redirects.") }
                            return@response officialSpkUrl(checkNotNull(url.resolve(r.header("Location").orEmpty())).toString())
                        }
                        check(r.code==200){ "Synology download: HTTP "+r.code }
                        val body=checkNotNull(r.body)
                        val reported=body.contentLength()
                        check(reported<0 || reported==bytes){bi("下载大小与套件中心不符。","Download size does not match Package Center.")}
                        val digests=listOf("SHA-256" to sha256,"MD5" to md5).filter{it.second.isNotEmpty()}.map{(name,expect)->MessageDigest.getInstance(name) to expect};var count=0L
                        body.byteStream().use { source -> f.outputStream().buffered().use { dest ->
                            val buf=ByteArray(64*1024)
                            while(true){ensureActive();val n=source.read(buf);if(n<0)break;count+=n;check(count<=bytes){"Package too large"};digests.forEach{(d,_)->d.update(buf,0,n)};dest.write(buf,0,n)}
                        } }
                        check(count==bytes && digests.all { (d,expect)->d.digest().joinToString(""){"%02x".format(it)}.equals(expect,true) }){
                            bi("套件不完整或校验失败，未提交安装。","Package verification failed. Nothing was submitted.")
                        }
                        null
                    }
                    if(next==null) break else url=next
                }finally{cancel.cancel()}
            }
        }
        currentCoroutineContext().ensureActive();use(f)
    }finally{if(created) withContext(NonCancellable+Dispatchers.IO){f.delete()}}
}

suspend fun DsmClient.installOfficialSpk(context:Context, base:String, pkg:DsmMarketPackage,
    chooseVolume:suspend(List<String>)->String?, report:(String)->Unit) =
    installOfficialSpk(context.cacheDir,officialDownloads,base,pkg,chooseVolume,report)

internal suspend fun DsmClient.installOfficialSpk(cache:File, downloads:Call.Factory, base:String, pkg:DsmMarketPackage,
    chooseVolume:suspend(List<String>)->String?, report:(String)->Unit){
    val who=sessionManager.packageWizardAccount.first()
    val scope=sessionManager.gatewayAccountScope()
    fun same(){check(who.isNotBlank() && scope!=null && scope==sessionManager.gatewayAccountScope() && samePackageOrigin(base,activeBaseUrl())){bi("DSM 账号或 NAS 已切换，请重新选择套件。","The account or NAS changed. Select the package again.")}}
    same();check(packageInstallAdmin()==true){bi("请切换 DSM 管理员账号安装。","Switch to a DSM administrator to install packages.")}
    val current=verifyOfficialMarketSelection(pkg);same()
    val spec=OfficialSpec(current.id,current.name,current.version)
    check(current.installedVersion.isNullOrBlank() || current.canUpdate) { bi("当前没有可安装的更新。","No update is available for this installation.") }
    report(bi("正在从群晖官方下载并校验套件…","Downloading and verifying the package from Synology…"))
    val sha=current.sha256.ifEmpty { observedChatHash(current).orEmpty() }
    stageOfficialSpk(cache,current.link,current.size,current.md5,downloads,sha256=sha,allowSignatureOnly=current.fromDownloadCenter){ spk ->
        same()
        installNativePackage(spec,base,spk.length(),{spk.inputStream()},
            confirmPublisher={error(bi("DSM 未能确认群晖官方签名，已中止安装。","DSM could not verify Synology's signature. Installation stopped."))},
            chooseVolume=chooseVolume,report=report,clickedAccount=who,upgradeFrom=current.installedVersion?.takeIf{it.isNotBlank()})
    }
}
