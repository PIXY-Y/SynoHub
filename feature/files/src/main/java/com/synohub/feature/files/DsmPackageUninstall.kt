package com.synohub.feature.files

import com.synohub.core.dsm.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.*
import okio.BufferedSink
import java.net.URLDecoder

private const val UNINSTALL_API = "SYNO.Core.Package.Uninstallation"
private const val PKG_API = "SYNO.Core.Package"

private fun JsonObject.removeText(key:String)=(get(key) as? JsonPrimitive)?.contentOrNull
private fun emptyUninstallInfo(v:JsonElement?):Boolean=when(v) {
    JsonNull -> true
    is JsonArray -> v.isEmpty()
    is JsonObject -> v.isEmpty()
    is JsonPrimitive -> v.content.trim() in setOf("", "null", "[]", "{}")
    else -> false
}

private fun wizardRetentionFields(id:String,meta:JsonObject):JsonObject? {
    val wizard=(meta["is_uninstall_pages"] as? JsonPrimitive)?.booleanOrNull
    val pages=meta["uninstall_pages"]
    if(wizard==false && emptyUninstallInfo(pages))return null
    val help=bi("该套件的卸载向导包含未支持的数据选项；未执行卸载。", "This uninstall wizard has unsupported data options. Nothing was uninstalled.")
    val expected=when(id){"Chat"->"pkgwizard_remove_data";"CloudSync"->"pkgwizard_remove_config";else->error(help)}
    check(wizard==true){help}
    val parsed=when(pages){
        is JsonArray -> pages
        is JsonPrimitive -> {
            val raw=pages.content
            val src=if(raw.trimStart().startsWith("["))raw else URLDecoder.decode(raw,"UTF-8")
            Json.parseToJsonElement(src) as? JsonArray ?: error(help)
        }
        else->error(help)
    }
    val page=parsed.singleOrNull() as? JsonObject ?:error(help)
    check(page.keys.all{it in setOf("step_title","items")}){help}
    val items=page["items"] as? JsonArray?:error(help);var found=false
    for(item in items){
        val row=item as? JsonObject?:error(help)
        if(row.keys==setOf("desc"))continue
        check(!found && row.keys==setOf("type","subitems") && row.removeText("type")=="multiselect"){help}
        val input=(row["subitems"] as? JsonArray)?.singleOrNull() as? JsonObject?:error(help)
        check(input.keys==setOf("key","desc") && input.removeText("key")==expected &&
            input.removeText("desc")=="pkgmgr:uninstall_wizard_confirm_description"){help}
        found=true
    }
    check(found){help}
    return buildJsonObject { put(expected,false) } // Exactly as leaving DSM's "remove data" checkbox unchecked.
}

private suspend fun DsmClient.uninstallInventory(protecting:String?=null):Map<String,String>{
    val fields=if(protecting==null)emptyMap() else mapOf("additional" to """["dependent_packages"]""")
    val rows=get(PKG_API,2,"list",fields).arr("packages")?:error(bi("DSM 未返回已安装套件清单。", "DSM did not return the list of installed packages."))
    return rows.associate { row->val pkg=row.jsonObject
        val id=requireNotNull(pkg.removeText("id")).also{check(it.isNotBlank())}
        if(protecting!=null && protecting!=id){
            // DSM's dependent_packages lists what *this row* needs. Invert it, never block the target's own libraries.
            val deps=pkg.obj("additional")?.get("dependent_packages")
            val needs=when(deps){
                is JsonObject -> protecting in deps
                is JsonArray -> deps.any{(it as? JsonPrimitive)?.contentOrNull==protecting}
                else -> false
            }
            check(!needs){bi("套件 $id 仍依赖此套件；未执行卸载。", "Package $id still depends on this package. Nothing was uninstalled.")}
        }
        id to requireNotNull(pkg.removeText("version"))
    }
}

// The DSM Package Center submits this endpoint directly. Never repeat a destructive request after an ambiguous network result.
private suspend fun DsmClient.sendUninstallOnce(base:String,id:String,apps:JsonElement,keep:JsonObject?) {
    val endpoint=apiRegistry.require(UNINSTALL_API,1)
    val sid=sessionManager.sid.value?:error(bi("会话已变化，请重新选择套件。", "Your session changed. Select the package again."))
    val form=FormBody.Builder().add("api",endpoint.api).add("version",endpoint.version.toString()).add("method","uninstall")
                .add("id",JsonPrimitive(id).toString()).add("dsm_apps",apps.toString()).add("_sid",sid)
        .apply { if(keep!=null)add("extra_values",JsonPrimitive(keep.toString()).toString()) }.build()
    val body=object:RequestBody(){
        override fun contentType()=form.contentType()
        override fun contentLength()=form.contentLength()
        override fun isOneShot()=true
        override fun writeTo(sink:BufferedSink)=form.writeTo(sink)
    }
    val req=Request.Builder().url(base.trimEnd('/')+"/webapi/"+endpoint.path).post(body).build()
    val calls=packageControlCalls()
    withContext(Dispatchers.IO){
        calls.newCall(req).execute().use{ response ->
            check(response.isSuccessful){"HTTP ${response.code}"}
            val output=json.parseToJsonElement(response.body?.string()?:error(bi("DSM 未返回结果", "DSM returned no result"))).jsonObject
            if ((output["success"] as? JsonPrimitive)?.booleanOrNull!=true)
                throw DsmException.fromCode((output["error"] as? JsonObject)?.get("code")?.jsonPrimitive?.intOrNull?:100,UNINSTALL_API)
            val ack=(output["data"] as? JsonObject)?.removeText("id")
            check(ack==null||ack==id){bi("DSM 回执套件不匹配。", "The DSM response refers to a different package.")}
        }
    }
}

suspend fun DsmClient.uninstallMarketPackage(base:String,selected:DsmMarketPackage,
                                             expectedScope:String?=sessionManager.gatewayAccountScope()) =
    uninstallSelectedPackage(base,selected,expectedScope){delay(1000)}

internal suspend fun DsmClient.uninstallSelectedPackage(base:String,selected:DsmMarketPackage,
                                                        expectedScope:String?,wait:suspend ()->Unit) {
    fun verifyConnection() {check(expectedScope!=null&&expectedScope==sessionManager.gatewayAccountScope()&&samePackageOrigin(base,activeBaseUrl())){
        bi("NAS 或账号已切换；请重新选择套件。", "The NAS or account changed. Select the package again.")
    }}
    verifyConnection()
    val id=selected.id
    val version=selected.installedVersion
    require(!version.isNullOrBlank() && id.isNotBlank() && selected.uninstallable==true){bi("DSM 未将此套件标记为可卸载。", "DSM does not mark this package as removable.")}
    check(packageInstallAdmin()==true){bi("请使用 DSM 管理员账号卸载套件。", "Use a DSM administrator account to uninstall packages.")}
    check(isApiAvailable(UNINSTALL_API)){bi("当前 DSM 未提供套件卸载接口。", "This DSM does not expose an uninstall API.")}
    verifyConnection()
    val before=uninstallInventory(id)
    check(before[id]==version){bi("套件或已安装版本已变化，请刷新。", "The package or its installed version changed. Refresh the list.")}
    val detail=get(PKG_API,1,"get",mapOf("id" to JsonPrimitive(id).toString(),
        "additional" to """["ctl_uninstall","beta","uninstall_pages","is_uninstall_pages","dependent_packages","dsm_apps"]"""))
    check(detail.removeText("id")==id && detail.removeText("version")==version){bi("DSM 返回的套件或版本已变化。", "DSM reported a different package or version.")}
    val meta=detail.obj("additional")?:error(bi("DSM 未返回卸载详情。", "DSM returned no uninstall details."))
    check((meta["ctl_uninstall"] as? JsonPrimitive)?.booleanOrNull==true){bi("此套件受 DSM 保护，未执行卸载。", "DSM protects this package. Nothing was uninstalled.")}
    val keep=wizardRetentionFields(id,meta)
    val apps=when(val v=meta["dsm_apps"]){
        is JsonArray -> v.also{ check(it.all { app->app is JsonPrimitive && app.isString }) }
        is JsonPrimitive -> if(v.contentOrNull.isNullOrBlank()) JsonArray(emptyList()) else v
        else -> error(bi("DSM 未返回套件应用信息。", "DSM returned no application information for this package."))
    }
    val op=buildJsonArray { add(buildJsonObject {
        put("pkg",id);put("version",version);put("beta",(meta["beta"] as? JsonPrimitive)?.booleanOrNull?:selected.isBeta);put("operation","uninstall")
    }) }
    verifyConnection()
    requireSingleControlStep(post(PKG_API,1,"get_queue",mapOf("operations" to op.toString())),id,"uninstall")
    post(PKG_API,1,"feasibility_check",mapOf("type" to "uninstall_check","packages" to buildJsonArray{add(id)}.toString()))
    verifyConnection()
    try{ sendUninstallOnce(base,id,apps,keep) }
    catch(e:CancellationException){ throw e }
    catch(e:DsmException){ throw e }
    catch(e:Exception){ throw IllegalStateException(bi("未收到 DSM 卸载回执；未重复发送，请刷新已安装列表。", "No uninstall acknowledgement from DSM. Refresh the installed list; the command was not repeated."),e) }
    repeat(60){n->
        verifyConnection()
        val current=uninstallInventory()
        check((before.keys-id).all{it in current}){bi("DSM 返回的其他套件发生变化，请检查套件中心。", "Other package states changed. Check Package Center.")}
        if(id !in current)return
        check(current[id]==version){bi("套件版本已变化，请刷新。", "The package version changed. Refresh the list.")}
        if(n<59)wait()
    }
    error(bi("DSM 已接收卸载请求，但仍列出该套件，请稍后刷新。", "DSM accepted the uninstall request but still lists the package. Refresh later."))
}
