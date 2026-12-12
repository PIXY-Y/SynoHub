package com.synohub.feature.files

import com.synohub.core.dsm.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*
import java.io.InputStream

private const val INSTALL = "SYNO.Core.Package.Installation"
private const val PACKAGE = "SYNO.Core.Package"
private const val UPLOAD_INFO = """["description","maintainer","distributor","startable","status","install_reboot","install_type","install_on_cold_storage","break_pkgs","replace_pkgs"]"""

// Not a model allowlist. Only reject positively identified incompatible targets; Package Center checks INFO.
internal fun bundledPackageIncompatibility(system: JsonObject): String? {
    val arch=listOf("cpu_arch","arch","cpu_vendor","cpu_family","cpu_series","cpu_model").map { system.str(it) }.joinToString(" ")
    if(Regex("""(?i)\b(arm(?:v\d\w*|64)?|aarch64|armada|annapurna|realtek|marvell|freescale|powerpc|ppc\w*|mips\w*|i[3-6]86)\b""").containsMatchIn(arch))
        return bi("此 NAS 的处理器不匹配。内置 NAS 套件仅支持 x86_64 群晖，不支持 ARM 或 32 位系统。",
            "These packages require an x86_64 Synology NAS; ARM and 32-bit NAS processors are not supported.")
    val version=Regex("""(?:DSM\s*)?(\d+)\.(\d+)""").find(system.str("firmware_ver"))?.destructured
    if(version!=null) {
        val (m,n)=version; val major=m.toIntOrNull(); val minor=n.toIntOrNull()
        if(major!=null&&minor!=null&&(major<7 || major==7&&minor<2))
            return bi("此套件要求 DSM 7.2-64570 或更新版本。","These packages require DSM 7.2-64570 or later.")
    }
    return null
}

private fun JsonObject.value(key: String) =
    ((this["additional"] as? JsonObject)?.get(key) ?: get(key))?.takeUnless { it === JsonNull }
private fun JsonObject.field(key: String) = (value(key) as? JsonPrimitive)?.content.orEmpty()
private fun JsonObject.hasContent(key: String) = when(val v=value(key)) {
    null -> false
    is JsonPrimitive -> v.content.isNotBlank()
    is JsonArray -> v.isNotEmpty()
    is JsonObject -> v.isNotEmpty()
}

/** Stage reference returned by Package Center, never a path supplied by the phone user. */
private fun JsonObject.staging(): Pair<String,JsonPrimitive> {
    val task=value("task_id") as? JsonPrimitive
    if(task!=null && (if(task.isString) task.content.isNotBlank() else (task.longOrNull ?: 0)>0)) return "task_id" to task
    (get("filename") as? JsonPrimitive)?.takeIf { it.isString && it.content.isNotBlank() }?.let { return "path" to it }
    error(bi("DSM 未返回安装任务编号或暂存文件", "DSM returned no installation task ID or staged file"))
}

/** The manual wizard sends one typed Entry.Request: dependency check, apply, then read the package. */
private fun applyWizard(pkg:NasPackageSpec,uploaded:JsonObject,reference:Pair<String,JsonPrimitive>,volume:String,
                        agreed:Boolean,upgrading:Boolean,firstPassword:String?):JsonArray {
    fun wizardValue(key:String)=(uploaded["additional"] as? JsonObject)?.get(key) ?: uploaded[key] ?: JsonPrimitive("")
    fun dep(key:String)=wizardValue(key).let { if(it==JsonPrimitive("")) JsonNull else it }
    fun call(api:String,method:String,version:Int,params:JsonObjectBuilder.()->Unit)=buildJsonObject {
        put("api",api);put("method",method);put("version",version);params()
    }
    return buildJsonArray {
        add(call(INSTALL,"check",2) {
            put("id",pkg.id);put("install_type",wizardValue("install_type"))
            put("install_on_cold_storage",wizardValue("install_on_cold_storage"))
            put("breakpkgs",dep("break_pkgs"));put("blCheckDep",true);put("replacepkgs",dep("replace_pkgs"))
        })
        add(call(INSTALL,if(upgrading)"upgrade" else "install",1) {
            put("volume_path",volume);put("extra_values",buildJsonObject { if(pkg==NasInstallPackage.CLOUD && !upgrading && firstPassword!=null) put("wizard_openlist_password",firstPassword) }.toString());put("type",0);put("check_codesign",!agreed)
            put("force",false);put("installrunpackage",!upgrading || uploaded.field("status") in setOf("run","running"))
            put(reference.first,reference.second)
        })
        add(call(PACKAGE,"get",1) {put("id",pkg.id);put("additional",buildJsonArray {add("status");add("dsm_apps")})})
    }
}

private fun verifyWizard(data:JsonObject,requested:JsonArray) {
    val results=data["result"] as? JsonArray ?: error(bi("DSM 套件中心未返回逐项结果", "DSM Package Center did not report individual results"))
    for((i,op) in requested.withIndex()){
        val step=op.jsonObject; val name=step.field("method")
        val result=results.getOrNull(i) as? JsonObject
        check(result!=null && result.field("api")==step.field("api") && result.field("method")==name) {
            bi("DSM 套件中心未确认：$name", "DSM Package Center did not confirm: $name")
        }
        check((result["success"] as? JsonPrimitive)?.booleanOrNull==true) {
            val code=((result["error"] as? JsonObject)?.get("code") as? JsonPrimitive)?.intOrNull
            bi("DSM 套件中心：$name · ${code ?: "未确认"}", "DSM Package Center: $name · ${code ?: "unconfirmed"}")
        }
    }
    check((data["has_fail"] as? JsonPrimitive)?.booleanOrNull==false) { bi("DSM 套件中心未确认操作成功", "DSM Package Center did not confirm completion") }
}

/** DSM package versions use dotted numerical components followed by a package revision. Never guess prereleases. */
internal fun canUpgradeBundled(installed:String,to:String):Boolean {
    fun parts(s:String):Pair<List<Long>,Long>? {
        if(!Regex("""[0-9]+(?:\.[0-9]+)*-[0-9]+""").matches(s)) return null
        val release=s.substringBefore('-').split('.').map { it.toLongOrNull() ?: return null }
        return release to (s.substringAfter('-').toLongOrNull() ?: return null)
    }
    val (left,lr)=parts(installed)?:return false; val (right,rr)=parts(to)?:return false
    for(i in 0 until maxOf(left.size,right.size)){
        val l=left.getOrElse(i){0L}; val r=right.getOrElse(i){0L}
        if(l!=r)return l<r
    }
    return lr<rr
}

/** A failed recycle or BT worker is still installed: DSM can upgrade its existing volume in place. */
internal fun NasPackageSpec.canUpgradeFromState(status:String) =
    status in setOf("run","running","stop","stopped") || (this in setOf(NasInstallPackage.RECYCLE, NasInstallPackage.BT) && status=="start_failed")

internal suspend fun DsmClient.installNativePackage(
    pkg: NasPackageSpec, base: String, size: Long, open: () -> InputStream,
    confirmPublisher: suspend (Int) -> Boolean,
    chooseVolume: suspend (List<String>) -> String?,
    report: (String) -> Unit,
    waitForStatus: suspend () -> Unit = { delay(1500) },
    clickedAccount:String? = null,
    startOnly:Boolean = false,
    upgradeFrom:String? = null,
    firstPassword:String? = null
) {
    val who = sessionManager.packageWizardAccount.first()
    check(clickedAccount==null || who==clickedAccount) { bi("DSM 登录账号已切换，请重新打开安装页","DSM account changed; reopen the installation page.") }
    suspend fun checkTarget() {
        check(samePackageOrigin(base,activeBaseUrl()) && who == sessionManager.packageWizardAccount.first()) {
            bi("账号或 NAS 连接已切换，请重新打开安装页", "The account or NAS connection changed. Reopen the installer.")
        }
    }
    checkTarget()
    check(packageInstallAdmin() == true) { bi("请切换 DSM 管理员账号后安装", "Switch to a DSM administrator account to install.") }
    checkTarget()
    val before=cloudPackageStatus(pkg)
    if(upgradeFrom!=null) check(!startOnly && before.version==upgradeFrom && canUpgradeBundled(upgradeFrom,pkg.version) &&
        pkg.canUpgradeFromState(before.status)) { bi("已安装版本或状态已变，未更新。请刷新。",
            "Installed version or state changed. Refresh; no update submitted.") }
    else if(before.status=="running") return
    suspend fun start() {
        checkTarget()
        post("SYNO.Core.Package.Control",1,"start",mapOf("id" to pkg.id,"dsm_apps" to "[]"))
    }
    suspend fun awaitRunning(alreadyStarted:Boolean,expected:String) {
        var started=alreadyStarted
        report(bi("正在向 DSM 核对运行状态…", "Checking the package's running state…"))
        repeat(40) {
            checkTarget()
            val current=cloudPackageStatus(pkg)
            if(current.version!=expected){waitForStatus();return@repeat}
            val state=current.status
            when(state) {
                "running" -> return
                "stopped" -> if(!started) { start(); started=true }
                "start_failed" -> if (!started && upgradeFrom!=null && pkg in setOf(NasInstallPackage.RECYCLE, NasInstallPackage.BT) && before.status=="start_failed") {
                    start();started=true
                } else error("DSM: ${pkg.title} · $state")
                "broken","non_support","volume_unmounted","broken_by_other" -> error("DSM: ${pkg.title} · $state")
            }
            waitForStatus()
        }
        error(bi("DSM 尚未确认服务正在运行，请刷新状态", "DSM has not confirmed that the service is running. Refresh status."))
    }
    if(upgradeFrom==null && before.status in setOf("stopped","start_failed")) { start(); awaitRunning(true,before.version); return }
    check(!startOnly) { bi("套件已不处于停止状态，请刷新。没有提交安装。","Package state changed. Refresh; no installation was submitted.") }
    check(upgradeFrom!=null || before.status=="non_installed") { "DSM: ${pkg.title} · ${before.status}" }
    checkTarget()
    check(isApiAvailable("SYNO.Entry.Request")) { bi("此 DSM 未提供套件中心手动安装向导接口","This DSM does not expose the Package Center wizard API.") }
    if(pkg is NasInstallPackage && isApiAvailable("SYNO.Core.System")) {
        val incompatible=bundledPackageIncompatibility(get("SYNO.Core.System",3,"info"))
        check(incompatible==null){ incompatible.orEmpty() }; checkTarget()
    }
    report(bi("正在上传已校验的 SPK 到当前 NAS…","Uploading the verified SPK to this NAS…"))
    val uploaded=try { postMultipart(INSTALL,1,"upload",mapOf("additional" to UPLOAD_INFO), "file",pkg.asset,
        "application/octet-stream",size,openStream=open) } catch(e:DsmException) {
        if(pkg !is NasInstallPackage) throw e
        throw IllegalStateException(bi("DSM 未接受安装包；内置包要求 x86_64 和 DSM 7.2-64570 或更新版本。",
            "DSM did not accept the SPK. The bundled packages require x86_64 and DSM 7.2-64570 or later.")+" "+e.localizedMessage,e)
    }
    val reference=uploaded.staging()
    var dispatched=false
    try {
        check(uploaded.field("id")==pkg.id && uploaded.field("version")==pkg.version) {
            bi("DSM 识别的套件编号或版本与内置包不符","DSM reported a different package ID or version.")
        }
        val uploadedStatus=uploaded.field("status")
        check(if(upgradeFrom==null) uploadedStatus=="non_installed" else pkg.canUpgradeFromState(uploadedStatus)) {
            bi("套件状态已变，请刷新","Package status changed; refresh.") }
        val handledGatewayPage = pkg == NasInstallPackage.CLOUD && upgradeFrom == null && (firstPassword?.length ?: 0) >= 12
        check(listOf("licence","break_pkgs","replace_pkgs").none(uploaded::hasContent) && (!uploaded.hasContent("install_pages") || handledGatewayPage)) {
            bi("DSM 要求额外审核，请使用 DSM 向导","DSM requires additional review. Use the DSM wizard.")
        }
        checkTarget()
        post(PACKAGE,1,"feasibility_check",mapOf("type" to "install_check","packages" to """["${pkg.id}"]"""))
        val warning=uploaded.value("codesign_error")
        val agreed=if(pkg is OfficialSpec) {
            // Some DSM revisions omit the field on success, others return 0. Insist on DSM signature validation below in both cases.
            check(warning==null || (warning as? JsonPrimitive)?.intOrNull==0) {bi("DSM 未能验证群晖官方签名，已中止安装。","DSM could not verify Synology's package signature. Installation stopped.")};false
        }else if(warning!=null) {
            val code=(warning as? JsonPrimitive)?.intOrNull
            // Only the two named, explicitly confirmable publisher warnings in the DSM 7 wizard.
            // The meaning of 4533 (missing or expired signature) differs between DSM versions;
            // let the live Package Center interpret anything other than a known third-party publisher.
            check(code==4532) { bi("DSM 拒绝安装或需要套件中心处理（${code ?: "codesign"}）", "DSM rejected the installation or requires action in Package Center (${code ?: "codesign"}).") }
            check(confirmPublisher(code)) { bi("已取消安装","Installation cancelled.") }
            true
        } else false
        checkTarget()
        suspend fun newInstallVolume():String {
        val settings=get("SYNO.Core.Package.Setting",1,"get")
        val candidates=settings.arr("volume_list").orEmpty().filterIsInstance<JsonObject>()
            .map { it.field("mount_point") }.filter { Regex("/volume[1-9][0-9]*").matches(it) }.distinct()
        check(candidates.isNotEmpty()) { bi("DSM 没有可安装套件的存储卷","DSM reports no available installation volume.") }
        checkTarget()
        return if(candidates.size==1) candidates.single() else {
            val default=if(isApiAvailable("SYNO.Core.Package.Setting.Volume")) try {
                get("SYNO.Core.Package.Setting.Volume",1,"get").field("default_vol")
            } catch(e:DsmException) {
                // Some DSM versions return 4501 when there is no default package volume.
                if(e.code !in setOf(102,103,104,105,4501)) throw e
                ""
            } else ""
            if(default in candidates) default else chooseVolume(candidates)?.takeIf { it in candidates }
                ?: error(bi("已取消安装","Installation cancelled."))
        }
        }
        val newVolume=if(upgradeFrom==null) newInstallVolume() else null
        report(if(upgradeFrom==null) bi("DSM 正在检查依赖并安装、启动服务…","DSM is checking requirements, installing and starting the service…")
            else bi("DSM 正在检查依赖并原位更新，保留套件数据…","DSM is checking requirements and updating the installed package in place…"))
        checkTarget()
        val checks=buildMap {
            put("id",pkg.id); put("blCheckDep","true")
            for(k in listOf("install_type","install_on_cold_storage")) uploaded.value(k)?.let { put(k,uploaded.field(k)) }
        }
        val vol=newVolume ?: run {
            // Read the installed volume before building the atomic wizard submission.
            val checked=post(INSTALL,2,"check",checks)
            check((checked.value("is_occupied") as? JsonPrimitive)?.booleanOrNull!=true) {
                bi("套件中心正在处理另一个操作。请稍后刷新。","Package Center is busy; refresh later.")
            }
            checked.field("volume_path").takeIf{Regex("/volume[1-9][0-9]*").matches(it)}
                ?: error(bi("DSM 未确认现有套件的安装卷，没有提交更新。","DSM did not identify the existing installation volume; no update submitted."))
        }
        checkTarget()
        if(upgradeFrom!=null){
            val ready=cloudPackageStatus(pkg)
            check(ready.version==upgradeFrom && pkg.canUpgradeFromState(ready.status)){
                bi("已安装版本或状态已变化，没有提交更新。","Installed version or state changed; no update submitted.")
            }
            checkTarget()
        }
        val wizard=applyWizard(pkg,uploaded,reference,vol,agreed,upgradeFrom!=null,firstPassword)
        dispatched=true
        val submitted=try { submitPackageWizard(wizard) } catch(e:CancellationException) { throw e } catch(e:Exception) {
            // The write may already have reached DSM. Only read; never replay, start or delete staging here.
            checkTarget()
            val latest=try { cloudPackageStatus(pkg) } catch(cancel:CancellationException){throw cancel} catch(_:Exception){ null }
            if(latest?.version==pkg.version && latest.status=="running") return
            val action=if(upgradeFrom==null) "install" else "upgrade"
            val state=latest?.let { " · ${it.version} ${it.status}" }.orEmpty()
            error("DSM Package Center ($action): ${e.localizedMessage}$state · " +
                bi("未自动重试，请刷新状态。","No automatic retry. Refresh status."))
        }
        verifyWizard(submitted,wizard)
        awaitRunning(false,pkg.version)
    } finally {
        // A timed-out install may still be using its staging data. Only discard items not handed to DSM.
        if(!dispatched) withContext(NonCancellable) {
            runCatching {
                checkTarget()
                post(INSTALL,1,if(reference.first=="task_id") "clean" else "delete",mapOf(reference.first to reference.second.content))
            }
        }
    }
}
