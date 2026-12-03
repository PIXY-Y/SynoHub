package com.synohub.feature.files

import com.synohub.core.dsm.bi
import com.synohub.core.dsm.DsmClient
import com.synohub.core.dsm.arr
import com.synohub.core.dsm.obj
import com.synohub.core.dsm.longVal
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.*

/** A remote row is identified by package ID and release channel, not its translated name. */
data class DsmMarketPackage(
    val id:String, val name:String, val version:String, val installedVersion:String?=null,
    val isBeta:Boolean=false, val canUpdate:Boolean=false, val platform:String="",
    val link:String="", val md5:String="", val size:Long=0, val sha256:String="",
    val isOfficial:Boolean=false, val status:String="", val description:String="", val fromDownloadCenter:Boolean=false, val startable:Boolean?=null,
    val catalogIcon:String?=null, val uninstallable:Boolean?=null
) {
    val canInstall:Boolean get() = isOfficial && link.isNotBlank() && size>0 && (fromDownloadCenter || md5.isNotEmpty() || sha256.isNotEmpty()) &&
        (md5.isEmpty() || md5Hex.matches(md5)) && (sha256.isEmpty() || shaHex.matches(sha256)) &&
        (installedVersion == null || canUpdate)
}
data class DsmMarketCatalog(val packages:List<DsmMarketPackage>, val catalogWarning:String?=null, val chatWarning:String?=null)

private fun JsonObject.text(k:String):String=(this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
private fun JsonObject.flag(k:String):Boolean=text(k) in setOf("true","1","yes")
internal fun JsonObject.catalogIconUrl(): String? = listOf("thumbnail_retina","thumbnail","icon").asSequence().flatMap { k ->
    when(val v=get(k)){is JsonArray -> v.asReversed().asSequence().filterIsInstance<JsonPrimitive>().mapNotNull{it.contentOrNull}
        is JsonPrimitive -> sequenceOf(v.contentOrNull.orEmpty());else -> emptySequence()}
}.firstOrNull { value -> runCatching { val u=value.toHttpUrl()
    u.isHttps && u.username.isEmpty() && u.password.isEmpty() && listOf("synology.com","synologydownload.com","synology.cn").any{u.host==it || u.host.endsWith("."+it)}
}.getOrDefault(false) }
private fun JsonObject.rows(k:String):List<JsonObject> = requireNotNull(arr(k)){bi("DSM 未返回套件目录", "DSM returned no package catalog")}.filterIsInstance<JsonObject>()

internal fun parseMarketCatalog(installed:JsonObject,server:JsonObject?,warning:String?=null):DsmMarketCatalog {
    val local=installed.rows("packages").filter{it.text("id").isNotBlank()}.associateBy{it.text("id")}
    val remote=mutableListOf<DsmMarketPackage>()
    val seen=mutableSetOf<Pair<String,Boolean>>()
    if(server!=null) for((bucket,betaBucket) in listOf("packages" to false,"beta_packages" to true)){
        val rows=if(betaBucket && bucket !in server) emptyList() else server.rows(bucket)
        for(row in rows) {
            val id=row.text("id");val version=row.text("version")
            if(id.isBlank()||version.isBlank()||row.text("source")!="syno")continue
            val beta=betaBucket || row.flag("beta")
            if(!seen.add(id to beta))continue
            val current=local[id];val old=current?.text("version")?.takeIf(String::isNotBlank)
            val extra=current?.obj("additional")
            // DSM advertises an operation per installed package. A replacement/repair is not
            // an ordinary update. Never infer an update from an arbitrary newer-looking URL.
            val op=extra?.obj("available_operation")?.get("upgrade")
            val approved=when(op){
                is JsonObject -> (op.text("package").ifBlank{op.text("id")}.ifBlank{id}==id) &&
                    (op.text("version").isBlank() || op.text("version")==version) &&
                    (op.flag("beta")==beta)
                is JsonPrimitive -> op.booleanOrNull==true && !beta
                else -> extra?.get("available_operation")==null && row.flag("blupgrade")
            }
            val mark=old!=null && old!=version && approved &&
                (!numericPackageVersion.matches(old)||!numericPackageVersion.matches(version)||canUpgradeBundled(old,version))
            val link=row.text("link").takeIf { runCatching{officialSpkUrl(it)}.isSuccess }.orEmpty()
            remote+=DsmMarketPackage(id=id,name=row.text("dname").ifBlank{current?.text("name").orEmpty().ifBlank{id}},
                version=version,installedVersion=old,isBeta=beta,canUpdate=mark,
                platform=row.text("arch").ifBlank{row.obj("info")?.text("arch").orEmpty()},
                link=link,md5=row.text("md5"),size=row.longVal("size"),sha256=row.text("sha256"),
                isOfficial=true,status=extra?.text("status").orEmpty(),description=row.text("desc").ifBlank{extra?.text("description").orEmpty()},startable=(extra?.get("startable") as? JsonPrimitive)?.booleanOrNull,
                catalogIcon=row.catalogIconUrl(),uninstallable=(extra?.get("ctl_uninstall") as? JsonPrimitive)?.booleanOrNull)
        }
    }
    val remoteIds=remote.mapTo(mutableSetOf()){it.id}
    for((id,row) in local)if(id !in remoteIds){
        val extra=row.obj("additional");val version=row.text("version")
        remote+=DsmMarketPackage(id,row.text("name").ifBlank{id},version,installedVersion=version,
            isBeta=extra?.flag("beta")==true,status=extra?.text("status").orEmpty(),description=extra?.text("description").orEmpty(),startable=(extra?.get("startable") as? JsonPrimitive)?.booleanOrNull,
            uninstallable=(extra?.get("ctl_uninstall") as? JsonPrimitive)?.booleanOrNull)
    }
    return DsmMarketCatalog(remote,warning)
}
private val md5Hex=Regex("[A-Fa-f0-9]{32}")
private val shaHex=Regex("[A-Fa-f0-9]{64}")
private val numericPackageVersion=Regex("""[0-9]+(?:\.[0-9]+)*-[0-9]+""")

suspend fun DsmClient.dsmPackageCatalog():DsmMarketCatalog {
    val scope=sessionManager.gatewayAccountScope()
    val local=get("SYNO.Core.Package",2,"list",mapOf("additional" to """["status","beta","available_operation","description","startable","ctl_uninstall"]"""))
    val remote=try{
        get("SYNO.Core.Package.Server",2,"list",mapOf("blforcereload" to "false","blloadothers" to "false")).also {
            require(it["packages"] is JsonArray && (it["beta_packages"]==null || it["beta_packages"] is JsonArray)){bi("DSM 未返回官方目录", "DSM returned no official package catalog")}
        }
    } catch(e:CancellationException){throw e} catch(_:Exception){null}
    check(scope==sessionManager.gatewayAccountScope()){bi("DSM 账号或 NAS 已切换，请刷新套件列表", "The NAS or account changed. Refresh the package list.")}
    val base=parseMarketCatalog(local,remote, if(remote==null)bi("官方套件目录暂不可用，仅显示已安装套件。", "The official catalog is unavailable. Only installed packages are shown.") else null)
    if(remote==null || base.packages.any{it.id=="Chat"&&it.isOfficial&&!it.isBeta})return base
    val found=try{
        val target=downloadCenterTarget(get("SYNO.Core.System",1,"info")) ?: error(bi("DSM 未返回机型与版本", "DSM did not return its model and version"))
        downloadCenterChat(target,base.packages.firstOrNull{it.id=="Chat"})
    }catch(e:CancellationException){throw e}catch(_:Exception){null}
    check(scope==sessionManager.gatewayAccountScope()){bi("DSM 账号或 NAS 已切换，请刷新套件列表", "The NAS or account changed. Refresh the package list.")}
    return if(found!=null)base.copy(packages=base.packages.filterNot{it.id=="Chat"&&!it.isOfficial}+found) else base.copy(chatWarning=bi("群晖下载中心未能确认适用于当前机型和 DSM 的 Chat 安装包。", "Synology Download Center did not confirm a Chat package for this model and DSM version."))
}

/** Never install a UI-supplied URL. Re-read this NAS's official source and bind the selected release. */
suspend fun DsmClient.verifyOfficialMarketSelection(selected:DsmMarketPackage):DsmMarketPackage =
    verifyOfficialMarketSelection(selected,dsmPackageCatalog())

internal fun verifyOfficialMarketSelection(selected:DsmMarketPackage,catalog:DsmMarketCatalog):DsmMarketPackage {
    check(catalog.catalogWarning==null){bi("官方套件目录暂不可用，请稍后刷新", "The official package catalog is unavailable. Refresh later.")}
    val current=catalog.packages.singleOrNull{it.isOfficial && it.id==selected.id && it.isBeta==selected.isBeta}
    check(current!=null && current.canInstall && selected.isOfficial && current.version==selected.version &&
        current.installedVersion==selected.installedVersion && current.fromDownloadCenter==selected.fromDownloadCenter && current.link==selected.link && current.size==selected.size &&
        current.sha256.equals(selected.sha256,true) && current.md5.equals(selected.md5,true)){bi("套件版本或安装状态已变化，请刷新后再试", "The package version or installation state changed. Refresh and try again.")}
    return current
}

internal data class DcTarget(val model:String,val branch:String,val build:Long)
private val firmware=Regex("""(?:DSM\s*)?(\d+)\.(\d+)(?:\.\d+)?-(\d+)""")
internal fun downloadCenterTarget(system:JsonObject):DcTarget? {
    val model=system.text("model")
    if(model.isBlank()||model.length>64||model.any{it.isISOControl()||it=='/'||it=='\\'})return null
    val match=firmware.find(system.text("firmware_ver"))?:return null
    return DcTarget(model,match.groupValues[1]+"."+match.groupValues[2],match.groupValues[3].toLongOrNull()?:return null)
}
private val downloadCenterHttp=OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
    .callTimeout(9,TimeUnit.SECONDS).build()

/** No NAS address, DSM session, serial number or account in these public Download Center requests. */
internal suspend fun downloadCenterChat(target:DcTarget,installed:DsmMarketPackage?):DsmMarketPackage?=withContext(Dispatchers.IO){
    val url="https://www.synology.com/api/support/findDownloadInfo".toHttpUrl().newBuilder()
        .addQueryParameter("lang","en-global").addQueryParameter("product",target.model)
        .addQueryParameter("major",target.branch.substringBefore('.')).addQueryParameter("minor",target.branch.substringAfter('.')).build()
    val body=downloadCenterHttp.newCall(Request.Builder().url(url).build()).execute().use { r ->
        if(!r.isSuccessful)return@withContext null
        val src=r.body?.source()?:return@withContext null
        if(src.request(6L*1024*1024+1))return@withContext null
        Json.parseToJsonElement(src.readUtf8()) as? JsonObject?:return@withContext null
    }
    val candidate=downloadCenterChatRow(target,body,installed)?:return@withContext null
    val size=downloadCenterHttp.newCall(Request.Builder().url(candidate.link).head().build()).execute().use{r->
        if(!r.isSuccessful)return@withContext null
        r.header("Content-Length")?.toLongOrNull()?.takeIf{it>0}?:return@withContext null
    }
    candidate.copy(size=size)
}

internal fun downloadCenterChatRow(target:DcTarget,body:JsonObject,installed:DsmMarketPackage?):DsmMarketPackage? {
    if(!body.flag("success"))return null
    val info=body.obj("info")?:return null
    if(info.text("productVer")!=target.branch)return null
    val rows=info.obj("packages")?.arr("detail").orEmpty().filterIsInstance<JsonObject>()
        .flatMap{it.arr("items").orEmpty().filterIsInstance<JsonObject>()}
    val row=rows.singleOrNull{it.text("package")=="Chat"&&!it.flag("beta")}?:return null
    val version=row.text("version").takeIf(numericPackageVersion::matches)?:return null
    val file=row.arr("files").orEmpty().filterIsInstance<JsonObject>().mapNotNull { raw->
        val link=runCatching{officialSpkUrl(raw.text("url"))}.getOrNull()?:return@mapNotNull null
        if(link.queryParameter("model")!=target.model||
            link.queryParameter("dsm_version")?.split('.')?.take(2)?.joinToString(".")!=target.branch ||
            link.queryParameter("build_number")?.toLongOrNull()?.let{it>0 && it<=target.build}!=true)return@mapNotNull null
        val segments=link.pathSegments
        if(segments.size!=6 || segments.take(5)!=listOf("download","Package","spk","Chat",version))return@mapNotNull null
        val name=segments.last();val arch=name.removePrefix("Chat-").removeSuffix("-$version.spk")
        if(!Regex("[A-Za-z0-9_]+").matches(arch)||name!="Chat-$arch-$version.spk")return@mapNotNull null
        link to arch
    }.singleOrNull()?:return null
    val old=installed?.installedVersion
    return DsmMarketPackage("Chat",row.text("dname").ifBlank{"Synology Chat Server"},version,
        installedVersion=old,platform=file.second,link=file.first.toString(),isOfficial=true,
        canUpdate=old!=null && canUpgradeBundled(old,version),status=installed?.status.orEmpty(),
        description=row.text("descr").ifBlank{installed?.description.orEmpty()},fromDownloadCenter=true,startable=installed?.startable,
        catalogIcon=row.catalogIconUrl()?:installed?.catalogIcon,uninstallable=installed?.uninstallable)
}
