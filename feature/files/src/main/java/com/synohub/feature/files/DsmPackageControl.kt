package com.synohub.feature.files

import com.synohub.core.dsm.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.json.*

private const val PACKAGE_CTL="SYNO.Core.Package.Control"
private const val CORE_PKG="SYNO.Core.Package"

private fun JsonObject.ctlText(key:String)=(this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
private fun normalState(state:String)=when(state){"run","running"->"running";"stop","stopped"->"stopped";else->state}
private data class ControlRecord(val version:String,val state:String,val startable:Boolean?,val beta:Boolean,val apps:List<String>)

private suspend fun DsmClient.controlRecord(id:String):ControlRecord {
    val data=get(CORE_PKG,2,"list",mapOf("additional" to """["status","startable","beta","dsm_apps"]"""))
    val row=data.arr("packages").orEmpty().filterIsInstance<JsonObject>().singleOrNull{it.ctlText("id")==id}
        ?: error(bi("当前 DSM 账号的已安装列表中没有此套件，请刷新。", "This package is not in the current DSM account’s installed list. Refresh the list."))
    val ex=row.obj("additional")?:error(bi("DSM 未返回套件运行状态，请刷新。", "DSM did not report the package’s running state. Refresh the list."))
    val apps=when(val list=ex["dsm_apps"]){
        is JsonArray->list.mapNotNull{(it as? JsonPrimitive)?.contentOrNull}
        is JsonPrimitive->list.contentOrNull.orEmpty().split(Regex("\\s+")).filter(String::isNotBlank)
        else->emptyList()
    }
    return ControlRecord(row.ctlText("version"),normalState(ex.ctlText("status")),(ex["startable"] as? JsonPrimitive)?.booleanOrNull,
        (ex["beta"] as? JsonPrimitive)?.booleanOrNull?:false,apps)
}

internal fun requireSingleControlStep(queue:JsonObject,id:String,operation:String){
    val steps=queue.arr("steps")?:error(bi("DSM 未返回套件操作预览；没有发送指令。", "DSM did not return a preview. No command was sent."))
    val only=steps.singleOrNull() as? JsonObject
    check(only?.ctlText("pkg")==id && only.ctlText("operation")==operation){
        bi("DSM 的操作计划不只包含所选套件；为避免连带操作，未发送指令。", "The plan includes other packages. No command was sent.")
    }
}

suspend fun DsmClient.setPackageRunning(base:String,selected:DsmMarketPackage,running:Boolean,
                                         expectedScope:String?=sessionManager.gatewayAccountScope()):String=
    controlSelectedPackage(base,selected,running,expectedScope){delay(1000)}

internal suspend fun DsmClient.controlSelectedPackage(base:String,selected:DsmMarketPackage,running:Boolean,
                                                       expectedScope:String?,wait:suspend ()->Unit):String {
    fun checkSession(){ check(expectedScope!=null && expectedScope==sessionManager.gatewayAccountScope() && samePackageOrigin(base,activeBaseUrl())){
        bi("NAS 或账号已切换，请重新选择套件。", "The NAS or account changed. Select the package again.")
    }}
    checkSession()
    val id=selected.id
    require(selected.installedVersion?.isNotBlank()==true && id.isNotBlank()){bi("请先选择已安装的套件。", "Select an installed package first.")}
    check(packageInstallAdmin()==true){bi("请切换 DSM 管理员账号启用或停用套件。", "Switch to a DSM administrator account to start or stop packages.")}
    checkSession()
    val target=if(running)"running" else "stopped"
    val op=if(running)"start" else "stop"
    val allowedFrom=if(running) setOf("stopped","start_failed") else setOf("running")
    check(normalState(selected.status) in allowedFrom || normalState(selected.status)==target){bi("当前套件状态不支持此操作。", "This action is unavailable in the current package state.")}
    check(isApiAvailable(PACKAGE_CTL)){bi("这台 DSM 未提供套件启停接口。", "This DSM does not expose package start and stop controls.")}
    val before=controlRecord(id)
    check(before.version==selected.installedVersion){bi("已安装版本已变化，请刷新后重试。", "The installed version changed. Refresh and try again.")}
    if(before.state==target)return target
    check(before.state in allowedFrom && normalState(selected.status) in allowedFrom){bi("运行状态已变化，请刷新后重试。", "The running state changed. Refresh and try again.")}
    check(if(running) before.startable!=false else before.startable==true){bi("DSM 未允许手动启停此套件。", "DSM does not allow this package to be started or stopped manually.")}
    val operations=buildJsonArray{add(buildJsonObject{
        put("pkg",id);put("version",before.version);put("beta",before.beta);put("operation",op)
    })}
    checkSession()
    requireSingleControlStep(post(CORE_PKG,1,"get_queue",mapOf("operations" to operations.toString())),id,op)
    checkSession()
    val ids=buildJsonArray {add(id)}
    try{post(CORE_PKG,1,"feasibility_check",mapOf("type" to "${op}_check","packages" to ids.toString()))}
    catch(e:DsmException){throw IllegalStateException(bi("DSM 拒绝本次启停的前置检查（${e.code}），未执行。", "DSM rejected the preflight check (${e.code}). No action was taken."),e)}
    checkSession()
    // One-shot authenticated submission. Never replay start/stop on network/session ambiguity.
    val command=buildJsonObject{put("api",PACKAGE_CTL);put("version",1);put("method",op);put("id",id)
        if(running)put("dsm_apps",buildJsonArray{before.apps.forEach{add(it)}})}
    val response=try{submitPackageWizard(buildJsonArray{add(command)})}
        catch(e:CancellationException){throw e}
        catch(e:Exception){throw IllegalStateException(bi("未收到 DSM 启停回执；未重复发送，请刷新套件状态。", "DSM did not acknowledge the action. It was not sent again; refresh the status."),e)}
    val row=response.arr("result")?.singleOrNull() as? JsonObject
    check(row?.ctlText("api")==PACKAGE_CTL && row.ctlText("method")==op &&
        (row["success"] as? JsonPrimitive)?.booleanOrNull==true && (response["has_fail"] as? JsonPrimitive)?.booleanOrNull==false){
        val detail = row?.obj("error")?.ctlText("code")?.ifBlank{null} ?: bi("无回执","no acknowledgement")
        bi("DSM 未确认本次启停成功（$detail），请刷新状态。", "DSM did not confirm the action ($detail). Refresh the status.")
    }
    repeat(25){n->
        checkSession()
        val current=controlRecord(id)
        check(current.version==before.version){bi("DSM 上的套件版本已改变，请刷新。", "The package version on DSM changed. Refresh the list.")}
        if(current.state==target)return target
        if(n<24)wait()
    }
    error(bi("DSM 已接收指令，但尚未确认目标状态；请稍后刷新。", "DSM accepted the command but has not confirmed its final state. Refresh later."))
}
