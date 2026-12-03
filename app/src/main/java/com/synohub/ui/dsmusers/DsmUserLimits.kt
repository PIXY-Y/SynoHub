package com.synohub.ui.dsmusers

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.synohub.core.dsm.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.net.URLEncoder

private const val QUOTA = "SYNO.Core.Quota"
private const val VOLUME = "SYNO.Core.Storage.Volume"
private const val BANDWIDTH = "SYNO.Core.BandwidthControl"
private fun JsonObject.number(key:String)=(get(key) as? JsonPrimitive)?.longOrNull
private fun JsonObject.flag(key:String)=(get(key) as? JsonPrimitive)?.booleanOrNull
private fun JsonObject.text(key:String)=(get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()
private fun JsonObject.rows(key:String)=(get(key) as? JsonArray ?: error(bi("DSM 未返回 $key", "DSM did not return $key"))).map { it.jsonObject }

internal data class UserQuotaRow(val target:String,val name:String,val volume:String,val display:String,val mb:Long,
    val usedBytes:Long?,val inheritedBytes:Long?,val totalMB:Long?,val editable:Boolean,val recalculate:Boolean)

internal fun decodeUserQuota(data:JsonObject, volumes:JsonObject, admin:Boolean?):List<UserQuotaRow>{
    val byPath=volumes.rows("volumes").associateBy { it.text("volume_path") }
    return data.rows(if(data.containsKey("user_quota")) "user_quota" else "quota").flatMap { entry ->
        val path=entry.text("volume");val v=byPath[path]
        val label=v?.text("display_name").orEmpty().ifBlank{path}
        val total=v?.number("size_total_byte")?.div(1024*1024)
        val perShare=entry.flag("support_share_quota")==true
        val target=if(perShare)"share" else "volume"
        (if(perShare)entry.rows("shares") else listOf(entry)).map { q ->
            val name=if(perShare)q.text("name") else path
            UserQuotaRow(target,name,path,if(perShare)"$label / $name" else label,q.number("quota")?:0,
                q.number("used"),q.number("group_limit"),total,admin==false && name.isNotEmpty() && total!=null &&
                    total>0 && v?.flag("readonly")!=true && entry.text("quota_status")!="incompatible",
                entry.text("quota_status")=="v1" && entry.flag("deduped")==true)
        }
    }
}
internal fun userQuotaPatch(q:UserQuotaRow, user:String, mb:Long):Map<String,String>{
    require(q.editable && q.target in setOf("share","volume") && q.name.isNotEmpty()){bi("此目标在 DSM 中为只读", "This destination is read-only in DSM.")}
    require(mb>=0 && mb<checkNotNull(q.totalMB)){bi("配额必须低于卷总容量", "The quota must be smaller than the volume capacity.")}
    require(q.target!="volume" || mb<4L*1024*1024){bi("该卷的用户配额必须低于 4 TiB", "User quotas on this volume must be less than 4 TiB.")}
    val changed=buildJsonArray{add(buildJsonObject{put(q.target,q.name);put("quota",mb)})}
    return mapOf("name" to user,"user_quota" to changed.toString())
}

internal data class UserSpeedRow(val protocol:String,val policy:String,val up:Long,val down:Long,val resultUp:Long?,
    val resultDown:Long?,val raw:JsonObject) {
    val editable get()=protocol.isNotEmpty() && policy in setOf("disabled","notexist","enabled","scheduled") &&
        raw.text("owner_type") in setOf("","local_user") && raw.flag("readonly")!=true
}
internal fun decodeUserSpeed(data:JsonObject)=data.rows("bandwidths").map { row ->
    val p=when(row.text("policy")){"false"->"disabled";"true"->"enabled";else->row.text("policy")}
    UserSpeedRow(row.text("protocol"),p,row.number("upload_limit_1")?:0,row.number("download_limit_1")?:0,
        row.number("upload_result"),row.number("download_result"),row)
}
internal fun speedPolicy(p:String)=if(p=="notexist")"disabled" else p
internal fun userSpeedPatch(row:UserSpeedRow,user:String,policy:String,up:Long,down:Long):Map<String,String>{
    require(row.editable && policy in setOf("disabled","enabled")){bi("此模式请用 DSM 用户管理编辑", "Edit this mode in DSM user settings.")}
    if(policy=="enabled"){
        require(up in 0..999999999 && down in 0..999999999){bi("速率为 0–999999999 KB/s 的整数", "Enter a whole number from 0 to 999999999 KB/s.")}
        require(row.protocol!="FileStation" || up !in 1..9 && down !in 1..9){bi("File Station 限速为 0 或至少 10 KB/s", "For File Station, enter 0 or at least 10 KB/s.")}
    }
    val changed=buildJsonObject{
        // Preserve this specific protocol's existing second schedule tier and 7×24-hour plan.
        for(k in listOf("protocol_ui","schedule_plan","upload_limit_2","download_limit_2"))row.raw[k]?.let{put(k,it)}
        put("name",user);put("owner_type","local_user");put("protocol",row.protocol);put("policy",policy)
        put("upload_limit_1",if(policy=="enabled")up else row.up)
        put("download_limit_1",if(policy=="enabled")down else row.down)
    }
    return mapOf("bandwidths" to buildJsonArray{add(changed)}.toString())
}
private suspend fun DsmClient.readQuota(user:String):List<UserQuotaRow>{
    require(isApiAvailable(QUOTA)&&isApiAvailable(VOLUME)){bi("这台 DSM 未提供用户配额接口", "This NAS does not support user quota settings through the DSM API.")}
    val group=get("SYNO.Core.Group",1,"list",mapOf("user" to user,"type" to "local","name_only" to "false",
        "offset" to "0","limit" to "-1")).rows("groups").singleOrNull{it.text("name")=="administrators"}
    val v=get(VOLUME,1,"list",mapOf("option" to "include_cold_storage","location" to "internal","offset" to "0","limit" to "-1"))
    return decodeUserQuota(get(QUOTA,1,"get",mapOf("name" to user,"support_share_quota" to "true")),v,group?.flag("is_member"))
}
private suspend fun DsmClient.readSpeed(user:String):List<UserSpeedRow>{
    require(isApiAvailable(BANDWIDTH)){bi("这台 DSM 未提供用户限速接口", "This NAS does not support user speed limits through the DSM API.")}
    return decodeUserSpeed(get(BANDWIDTH,2,"get",mapOf("name" to user,"owner_type" to "local_user")))
}
private fun kb(value:Long?)=when(value){null->bi("未返回", "Not reported");0L->bi("不限", "Unlimited");else->"$value KB/s"}
private fun effective(r:UserQuotaRow)=when{r.mb>0->"${r.mb} MiB";(r.inheritedBytes?:0)>0->bi("继承组：${DsmFormatters.formatBytes(r.inheritedBytes!!)}", "Inherited from group: ${DsmFormatters.formatBytes(r.inheritedBytes!!)}");else->bi("不限", "Unlimited")}

@Composable internal fun DsmUserLimits(client:DsmClient,user:String,kind:String){
    key(client,user,kind){ LimitsForm(client,user,kind=="quota") }
}
@Composable private fun LimitsForm(client:DsmClient,user:String,quota:Boolean){
    var quotas by remember{mutableStateOf(emptyList<UserQuotaRow>())}
    var speeds by remember{mutableStateOf(emptyList<UserSpeedRow>())}
    var editQ by remember{mutableStateOf<UserQuotaRow?>(null)}
    var editS by remember{mutableStateOf<UserSpeedRow?>(null)}
    var loading by remember{mutableStateOf(true)}
    var working by remember{mutableStateOf(false)}
    var account by remember{mutableStateOf("")}
    val origin=remember(client){client.activeBaseUrl()}
    var msg by remember{mutableStateOf("")};var problem by remember{mutableStateOf("")}
    var seq by remember{mutableIntStateOf(0)}
    val scope= rememberCoroutineScope();val context= LocalContext.current
    LaunchedEffect(seq){loading=true;problem=""
        try{account=client.sessionManager.packageWizardAccount.first()
            if(quota)quotas=client.readQuota(user) else speeds=client.readSpeed(user)}
        catch(e:CancellationException){throw e}catch(e:Exception){problem=e.message?:bi("读取失败", "Could not load settings.")}
        finally{loading=false}
    }
    fun original(){
        val param="fn=SYNO.SDS.AdminCenter.User.Main&userEditDialog=true&user="+URLEncoder.encode(user,"UTF-8")
        val url=client.activeBaseUrl().toHttpUrl().newBuilder().username("").password("").encodedPath("/").query(null).fragment(null)
            .addQueryParameter("forceDesktop","1").addQueryParameter("launchApp","SYNO.SDS.AdminCenter.Application")
            .addQueryParameter("launchParam",param).build()
        context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(url.toString())))
    }
    Column(Modifier.fillMaxSize().padding(horizontal=12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
        Row{TextButton({seq++},enabled=!working&&!loading){Text(bi("刷新", "Refresh"))};TextButton({original()}){Text(bi("DSM 原版用户设置", "Open DSM user settings"))}}
        Text(if(quota)bi("个人配额优先；设为 0 后沿用群组限制。", "A personal quota overrides the group quota. Set it to 0 to use the group quota.") else bi("按服务设置。使用群组规则和自定义固定速率是两种不同模式。", "For each service, choose the group limit or set a fixed speed."),style=MaterialTheme.typography.bodySmall)
        if(msg.isNotBlank())Text(msg)
        if(problem.isNotBlank())Text(problem,color=MaterialTheme.colorScheme.error)
        if(loading||working)LinearProgressIndicator(Modifier.fillMaxWidth())
        if(!loading&&problem.isEmpty()&&(if(quota)quotas.isEmpty() else speeds.isEmpty()))Text(bi("DSM 没有为此账号返回可配置项目。", "DSM returned no settings for this account."))
        LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)){
            if(quota)items(quotas){r->ListItem(headlineContent={Text(r.display)},supportingContent={Text(bi("配额：${effective(r)}", "Quota: ${effective(r)}")+
                (r.usedBytes?.let{bi("　已用：${DsmFormatters.formatBytes(it)}", " · Used: ${DsmFormatters.formatBytes(it)}")}?:"")+(if(!r.editable)bi("　只读", " · Read only") else ""))},
                trailingContent={TextButton({editQ=r;problem=""},enabled=!working&&r.editable){Text(bi("编辑", "Edit"))}})}
            else items(speeds){r->ListItem(headlineContent={Text(r.protocol)},supportingContent={
                Text(when(speedPolicy(r.policy)){
                    "enabled"->bi("固定：上传 ${kb(r.up)} / 下载 ${kb(r.down)}", "Fixed: upload ${kb(r.up)} / download ${kb(r.down)}")
                    "disabled"->bi("继承群组：上传 ${kb(r.resultUp)} / 下载 ${kb(r.resultDown)}", "From group: upload ${kb(r.resultUp)} / download ${kb(r.resultDown)}")
                    "scheduled"->bi("按计划限速 · 可在 DSM 原版编辑时段", "Scheduled speed limits · Edit the schedule in DSM");else->bi("DSM 模式：${r.policy}", "DSM mode: ${r.policy}")
                })
            },trailingContent={TextButton({editS=r;problem=""},enabled=!working&&r.editable){Text(bi("编辑", "Edit"))}})}
        }
    }
    val q=editQ;val s=editS
    if(q!=null||s!=null)key(q,s){
        var first by remember{mutableStateOf((q?.mb?:s!!.up).toString())}
        var second by remember{mutableStateOf((s?.down?:0).toString())}
        var mode by remember{mutableStateOf(speedPolicy(s?.policy.orEmpty()))}
        var error by remember{mutableStateOf("")}
        val close={if(!working){editQ=null;editS=null}}
        AlertDialog(onDismissRequest=close,title={Text(q?.display?:s!!.protocol)},text={Column(verticalArrangement=Arrangement.spacedBy(5.dp)){
            if(s!=null) {
                Row {TextButton({mode="disabled"},enabled=!working&&mode!="disabled"){Text(bi("继承群组", "Use group limit"))};TextButton({mode="enabled"},enabled=!working&&mode!="enabled"){Text(bi("固定速率", "Fixed speed"))}}
                TextButton({original()},enabled=!working){Text(bi("编辑 DSM 时段计划", "Edit schedule in DSM"))}
            }
            if(q!=null||mode=="enabled"){
                OutlinedTextField(first,{first=it},label={Text(if(q!=null)bi("个人配额（MiB）", "Personal quota (MiB)") else bi("上传（KB/s）", "Upload (KB/s)"))},singleLine=true,
                    enabled=!working,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number))
                if(s!=null)OutlinedTextField(second,{second=it},label={Text(bi("下载（KB/s）", "Download (KB/s)"))},singleLine=true,
                    enabled=!working,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number))
                Text(if(q!=null)bi("0 = 继承群组配额；无群组限额时不限。1 GiB = 1024 MiB。", "0 uses the group quota. If the group has no quota, storage is unlimited. 1 GiB = 1024 MiB.") else bi("0 = 该方向不限速。", "0 means no speed limit in this direction."),style=MaterialTheme.typography.bodySmall)
            }
            if(q?.recalculate==true)Text(bi("此卷已启用去重；DSM 变更配额后可能重新计算，保存即确认。", "Deduplication is enabled on this volume. Saving may cause DSM to recalculate quotas."))
            if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
        }},confirmButton={TextButton(enabled=!working&&mode!="scheduled",onClick={
            working=true;error="";msg=""
            scope.launch{try{
                suspend fun sameAccount(){check(account.isNotBlank() && client.activeBaseUrl()==origin &&
                    client.sessionManager.packageWizardAccount.first()==account){bi("登录账号或 NAS 刚已切换，请重新进入此页", "The account or NAS changed. Reopen this page.")}}
                sameAccount();check(client.get("SYNO.FileStation.Info",2,"get").flag("is_manager")==true){bi("请使用 DSM 管理员账号", "Sign in as a DSM administrator.")}
                if(q!=null){
                    val value=first.toLongOrNull()?:error(bi("请输入非负整数 MiB", "Enter a whole number of MiB, zero or greater."))
                    val actual=client.readQuota(user).singleOrNull{it.target==q.target&&it.name==q.name}?:error(bi("DSM 上此目标已改变", "This destination changed on the NAS."))
                    check(actual.mb==q.mb){bi("DSM 上此配额已改变，请刷新", "This quota changed on the NAS. Refresh to see it.")}
                    val params=userQuotaPatch(actual,user,value)
                    if(value!=q.mb){sameAccount();client.post(QUOTA,1,"set",params)}
                    sameAccount()
                    quotas=client.readQuota(user);check(quotas.singleOrNull{it.target==q.target&&it.name==q.name}?.mb==value){bi("DSM 回读的配额与提交值不同", "The quota reported by DSM differs from the value you saved.")}
                }else if(s!=null){
                    val up=if(mode=="enabled")first.toLongOrNull()?:error(bi("请输入非负整数 KB/s", "Enter a whole number of KB/s, zero or greater.")) else s.up
                    val down=if(mode=="enabled")second.toLongOrNull()?:error(bi("请输入非负整数 KB/s", "Enter a whole number of KB/s, zero or greater.")) else s.down
                    val actual=client.readSpeed(user).singleOrNull{it.protocol==s.protocol}?:error(bi("DSM 上已没有此协议", "DSM no longer lists this protocol."))
                    check(actual.policy==s.policy && actual.up==s.up && actual.down==s.down){bi("DSM 上此规则已改变，请刷新", "This rule changed in DSM. Refresh to see it.")}
                    val params=userSpeedPatch(actual,user,mode,up,down)
                    if(mode!=speedPolicy(s.policy)||(mode=="enabled"&&(up!=s.up||down!=s.down))){sameAccount();client.post(BANDWIDTH,1,"set",params)}
                    sameAccount()
                    speeds=client.readSpeed(user);val found=speeds.singleOrNull{it.protocol==s.protocol}
                    check(found!=null && speedPolicy(found.policy)==mode && (mode!="enabled"||found.up==up&&found.down==down)){bi("DSM 回读的速率规则与提交值不同", "The speed limits reported by DSM differ from the values you saved.")}
                }
                msg=if(q!=null)bi("DSM 已确认配额。", "DSM confirmed the quota.") else bi("DSM 已确认用户规则。是否生效还取决于该服务的全局限速开关；此操作未修改全局设置。", "DSM confirmed the user rule. It only takes effect if the service has speed limits enabled. The global setting was not changed.")
                editQ=null;editS=null
            }catch(e:CancellationException){throw e}catch(e:Exception){error=e.message?:bi("保存失败", "Could not save changes.")}finally{working=false}}
        }){Text(if(working)bi("保存中…", "Saving…") else bi("保存", "Save"))}},dismissButton={TextButton(close,enabled=!working){Text(bi("关闭", "Close"))}})
    }
}
