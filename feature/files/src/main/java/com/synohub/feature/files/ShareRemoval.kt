package com.synohub.feature.files

import com.synohub.core.dsm.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink

private const val SHARE = "SYNO.Core.Share"
private const val AUTH = "SYNO.Core.User.PasswordConfirm"
internal val NasFileItem.isShareRoot get() = isDir && name.isNotEmpty() && name !in setOf(".", "..") && '/' !in name && path == "/"+name
internal data class ShareRemoval(val name:String,val uuid:String,val volume:String,val base:String,val owner:String,val warnings:List<String>)
private fun JsonObject.s(k:String)=(get(k) as? JsonPrimitive)?.contentOrNull.orEmpty()
private fun shareArgs(name:String)=mapOf("name" to JsonArray(listOf(JsonPrimitive(name))).toString())
private fun JsonElement.hasImpact():Boolean=when(this){
    JsonNull -> false; is JsonObject -> values.any{it.hasImpact()};is JsonArray -> any{it.hasImpact()};is JsonPrimitive -> content.isNotEmpty()&&content!="false"
}
private fun JsonElement.impactLabels():List<String> = when(this){
    JsonNull -> emptyList()
    is JsonArray -> flatMap{it.impactLabels()}
    is JsonObject -> if("task" in this)(listOf(s("task"))+this["args"]?.impactLabels().orEmpty()).filter(String::isNotBlank)
        else values.flatMap{it.impactLabels()}
    is JsonPrimitive -> if(isString&&content.trimStart().startsWith("{"))
        runCatching{Json.parseToJsonElement(content).jsonObject.let{listOf(it.s("task"))+it["args"]?.impactLabels().orEmpty()}}.getOrDefault(emptyList())
        else if(isString)listOf(content) else emptyList()
}

/** Share management is separate from File Station's per-file recycle/delete APIs. */
internal suspend fun DsmClient.prepareShareRemoval(item:NasFileItem):ShareRemoval {
    require(item.isShareRoot && item.name!="home"){bi("个人 home 是账号目录，不是可删除的共享文件夹。","The personal home is an account alias, not a removable share.")}
    val base=activeBaseUrl();val owner=checkNotNull(sessionManager.gatewayAccountScope())
    val url=base.toHttpUrl()
    check(url.isHttps || url.host in setOf("127.0.0.1","::1","localhost")){bi("删除共享文件夹需要确认管理员密码，请切换到 DSM HTTPS 或 EasyTier 隧道。","Use DSM HTTPS or the EasyTier tunnel to confirm your administrator password.")}
    check(packageInstallAdmin()==true){bi("只有 DSM 管理员可以删除共享文件夹。","Only a DSM administrator can delete a shared folder.")}
    val n=item.name
    val info=get(SHARE,1,"get",mapOf("name" to JsonPrimitive(n).toString(),"additional" to """["is_c2_share","is_tiering_bucket","is_tierfs_share","load_worm_attr"]"""))
    check(info.s("name")==n && info.s("uuid").isNotBlank()){bi("DSM 未确认此共享的标识。", "DSM did not confirm the shared folder ID.")}
    check(Regex("/volume[1-9][0-9]*").matches(info.s("vol_path")) && listOf("is_usb_share","is_c2_share","is_tierfs_share","is_tiering_bucket").none{info.s(it)=="true"} && info.s("worm_subvol_mode") in setOf("","normal")) {
        bi("此共享由外部存储、分层存储或不可变策略管理，请在 DSM 处理。","This share is managed by external storage, tiering or an immutable policy; manage it in DSM.")
    }
    val impact=try{ get(SHARE,1,"validate_delete",shareArgs(n)) }
        catch(e:DsmException){ if(e.isSessionInvalid)throw e;throw IllegalStateException(bi("DSM 未允许删除此共享文件夹（${e.code}）。","DSM declined removal of this shared folder (${e.code})."),e)}
    check((impact["hard"] as? JsonObject)?.isNotEmpty()!=true && impact["hard"]?.hasImpact()!=true && impact["errors"]?.hasImpact()!=true){bi("此共享文件夹被套件或系统服务占用，DSM 阻止删除。","DSM blocked deletion: this shared folder is needed by a package or system service.")}
    val warnings=impact.filterValues{it.hasImpact()}.map{(k,v)->when(k){
        "soft"->listOf(bi("DSM 提示此共享仍被使用。","DSM reports that this share is in use."),v.impactLabels().distinct().joinToString(" · ")).filter(String::isNotBlank).joinToString(" ")
        "warning_sd_destination","warning_usb_destination"->bi("有备份任务使用此目的地。","A backup task uses this destination.")
        "warning_disable_service"->listOf(bi("DSM 提示相关服务可能停用。","DSM reports that services may be disabled."),v.impactLabels().distinct().joinToString(" · ")).filter(String::isNotBlank).joinToString(" ")
        else->bi("DSM 返回其他限制，请在 DSM 查看后处理。","DSM reported an additional restriction. Inspect it in DSM.").let{error(it)}
    }}.sorted()
    check(owner==sessionManager.gatewayAccountScope() && samePackageOrigin(base,activeBaseUrl())){bi("NAS 或账号已变化，请重新选择。", "The NAS or account changed. Select again.")}
    return ShareRemoval(n,info.s("uuid"),info.s("vol_path"),base,owner,warnings)
}

internal suspend fun DsmClient.deleteConfirmedShare(item:NasFileItem,plan:ShareRemoval,typed:String,password:String,
    wait:suspend ()->Unit={delay(400)}) {
    require(typed==plan.name && item.name==plan.name && password.isNotEmpty()){bi("请完整输入共享名和 DSM 管理员密码。", "Enter the full shared folder name and DSM administrator password.")}
    check(prepareShareRemoval(item)==plan){bi("共享、使用情况或账号已变化；请重新确认。", "The shared folder, its usage, or your account changed. Confirm again.")}
    val sid=checkNotNull(sessionManager.sid.value)
    // DSM's own shared-folder deletion dialog uses PasswordConfirm v2, not a comparison to a cached login password.
    val auth=shareActionOnce(plan.base,sid,AUTH,2,"auth",mapOf("password" to JsonPrimitive(password).toString()))
    check(auth.s("SynoConfirmPWToken").isNotBlank()){bi("DSM 未确认管理员密码。","DSM did not confirm the administrator password.")}
    check(sid==sessionManager.sid.value&&plan.owner==sessionManager.gatewayAccountScope()&&samePackageOrigin(plan.base,activeBaseUrl())){bi("NAS 或账号已变化，请重新确认。", "The NAS or account changed. Confirm again.")}
    shareActionOnce(plan.base,sid,SHARE,1,"delete",shareArgs(plan.name))
    repeat(8){
        check(plan.owner==sessionManager.gatewayAccountScope()&&samePackageOrigin(plan.base,activeBaseUrl())){bi("NAS 或账号已变化，请刷新。", "The NAS or account changed. Refresh the list.")}
        try{val row=get(SHARE,1,"get",mapOf("name" to JsonPrimitive(plan.name).toString()))
            check(row.s("uuid")==plan.uuid){bi("已出现同名新共享，请刷新。", "A new share with the same name appeared. Refresh the list.")}
        }catch(e:DsmException){if(e.code==402)return else throw e}
        if(it<7)wait()
    }
    error(bi("DSM 已接收删除请求，尚未确认共享消失。请刷新查看，无需重复删除。","DSM accepted deletion; refresh to check completion without resubmitting."))
}

/** Credentials and the destructive command stay on the already confirmed DSM origin; neither is replayed. */
private suspend fun DsmClient.shareActionOnce(base:String,sid:String,api:String,version:Int,method:String,args:Map<String,String>):JsonObject {
    val endpoint=apiRegistry.require(api,version)
    val form=FormBody.Builder().add("api",api).add("version",endpoint.version.toString()).add("method",method)
        .add("_sid",sid).apply{args.forEach{(k,v)->add(k,v)}}.build()
    val once=object:RequestBody(){override fun contentType()=form.contentType();override fun contentLength()=form.contentLength()
        override fun isOneShot()=true;override fun writeTo(sink:BufferedSink)=form.writeTo(sink)}
    return withContext(Dispatchers.IO){
        packageControlCalls().newCall(Request.Builder().url(base.trimEnd('/')+"/webapi/"+endpoint.path).post(once).build()).execute().use{ r->
            check(r.isSuccessful){bi("DSM HTTP ${r.code}；未重新发送，请刷新。", "DSM returned HTTP ${r.code}. The request was not repeated. Refresh the list.")}
            val out=json.parseToJsonElement(r.body!!.string()).jsonObject
            if(out.s("success")!="true"){
                val code=(out["error"] as? JsonObject)?.s("code").orEmpty()
                error(if(api==AUTH)bi("DSM 管理员密码验证未通过（$code）。","DSM administrator password verification failed ($code).")
                    else bi("DSM 未确认删除（$code）。","DSM did not confirm deletion ($code)."))
            }
            out["data"] as? JsonObject ?: JsonObject(emptyMap())
        }
    }
}
