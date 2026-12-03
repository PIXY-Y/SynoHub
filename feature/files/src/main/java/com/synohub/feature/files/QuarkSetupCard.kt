package com.synohub.feature.files

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.synohub.core.dsm.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.util.UUID
import java.net.URI

internal fun quarkOfficialUrl(raw:String)=cloudAuthorizationUrl("quark",raw)
internal data class QuarkTicket(val id:String,val alias:String)
internal fun quarkLoginCommand(t:QuarkTicket)=buildJsonObject{
    require(UUID.fromString(t.id).toString()==t.id && remoteAlias.matches(t.alias) && t.alias!="folders")
    put("version",1);put("id",t.id);put("direction","quark_official_login");put("remote",t.alias)
}
internal sealed interface QuarkReply {
    data object Wait:QuarkReply
    data object Bound:QuarkReply
    data class Consent(val link:String):QuarkReply
    data class Failed(val reason:String):QuarkReply
}
internal fun quarkReply(ticket:QuarkTicket,r:JsonObject,now:Long=System.currentTimeMillis()/1000):QuarkReply{
    require(r.str("id")==ticket.id && r.longVal("version",0)==1L)
    return when(r.str("state")){
        "queued"->QuarkReply.Wait
        "running"->if(r.str("authState")=="pending"){
            val link=r.str("authorizationUrl")
            require(quarkOfficialUrl(link) && !URI(link).rawQuery.isNullOrEmpty())
            if(r.longVal("expiresAt",0)>now) QuarkReply.Consent(link) else QuarkReply.Wait
        }else QuarkReply.Wait
        "succeeded"->{check(r.str("authState")=="connected");QuarkReply.Bound}
        "failed"->QuarkReply.Failed(r.str("errorCode"))
        else->error("Invalid Quark job receipt")
    }
}
private fun quarkProblem(code:String):String=when(code){
    "quark_runtime_unsupported"->bi("夸克官方组件拒绝了这台独立 NAS 客户端（-104），没有签发登录链接。不是账号或密码错误。","Quark declined this standalone NAS client (−104) before issuing a sign-in link. This is not a password error.")
    "authorization_expired"->bi("本次夸克授权已过期，可重新发起。","The Quark login expired. Start a new request.")
    "quark_already_bound"->bi("此 NAS 已绑定夸克账号。请使用现有连接。","This NAS already has a bound Quark account. Use the existing connection.")
    "exists"->bi("此连接名已存在，请换一个名字。","That connection name already exists.")
    else->bi("夸克未确认授权：","Quark did not confirm authorization: ")+code
}

@Composable
internal fun QuarkSetupCard(repo:FileStationRepository,state:WorkerInfo,onManage:()->Unit,onBound:(String)->Unit={},
                            openConsentPage:((String)->Boolean)?=null,accountKey:String="default",onRefresh:()->Unit){
    val context=LocalContext.current
    val life=LocalLifecycleOwner.current
    val scope=rememberCoroutineScope()
    val prefs=remember(accountKey){context.getSharedPreferences("cloud-auth-quark-"+accountKey,Context.MODE_PRIVATE)}
    var ticket by remember(prefs){mutableStateOf(prefs.getString("id",null)?.let{id->prefs.getString("alias",null)?.let{QuarkTicket(id,it)}})}
    var alias by remember(prefs){mutableStateOf(ticket?.alias?:newCloudAlias("quark",state.remotes))}
    var submitting by remember{mutableStateOf(false)}
    var msg by remember{mutableStateOf("")}
    var url by remember{mutableStateOf("")}
    var openOnReady by remember{mutableStateOf(false)}
    var retry by remember{mutableIntStateOf(0)}
    val launchPage by rememberUpdatedState(openConsentPage ?: {link:String->context.openCloudAuthorization("quark",link)})
    val bound by rememberUpdatedState(onBound)
    fun finish(){prefs.edit().remove("id").remove("alias").apply();ticket=null;url="";openOnReady=false}
    LaunchedEffect(ticket,retry,state.quarkNativeAuth,life){
        val t=ticket?:return@LaunchedEffect
        if(!state.quarkNativeAuth)return@LaunchedEffect
        life.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED){
            var readMisses=0
            while(isActive){
                val raw=try{repo.controlRead(t.id)}catch(e:CancellationException){throw e}catch(_:Exception){null}
                if(raw==null){
                    if(++readMisses>=12){msg=bi("尚未读到这次 NAS 回执，恢复连接后可继续检查。","No NAS receipt yet. Reconnect and check the same request.");break}
                }else {
                    readMisses=0
                    when(val r=try{quarkReply(t,raw)}catch(_:Exception){QuarkReply.Failed("invalid_authorization_receipt")}){
                        is QuarkReply.Consent->{
                            url=r.link
                            if(openOnReady){openOnReady=false
                                if(!launchPage(r.link))msg=bi("没有可打开夸克授权页的应用。","No app could open the Quark consent page.")}
                        }
                        is QuarkReply.Bound->{finish();bound(t.alias);break}
                        is QuarkReply.Failed->{finish();msg=quarkProblem(r.reason);break}
                        QuarkReply.Wait->url=""
                    }
                }
                delay(1200)
            }
        }
    }
    Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
        when {
            !state.quarkNativeAuth -> {
                Text(bi("请通过 SynoHub 更新同一个网盘套件以使用登录回执。","Update the same cloud package in SynoHub for the new sign-in flow."))
                TextButton(onManage){Text(bi("更新网盘套件","Update cloud package"))}
            }
            !state.quarkInstalled || !state.quarkNode -> {
                Text(when(state.quarkComponentState){
                    "error"->bi("网盘套件准备夸克失败：","The cloud package could not prepare Quark: ")+state.quarkComponentError
                    "retrying"->bi("暂时连不上夸克官方下载服务，网盘套件将自动重试。","The Quark download service is unavailable; the cloud package will retry.")
                    else->bi("网盘套件正在自动准备夸克组件，无需另装套件。","The cloud package is preparing Quark automatically; no second package is needed.")
                })
                if(state.quarkComponentState!="error")LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            else -> {
                OutlinedTextField(alias,{alias=it},modifier=Modifier.fillMaxWidth(),label={Text(bi("连接名","Connection name"))},singleLine=true,enabled=ticket==null&&!submitting)
                if(ticket==null){
                    Button(onClick={submitting=true;msg="";scope.launch{
                        try{
                            val t=QuarkTicket(UUID.randomUUID().toString(),alias)
                            repo.submitCloud(quarkLoginCommand(t))
                            prefs.edit().putString("id",t.id).putString("alias",t.alias).apply()
                            openOnReady=true;ticket=t
                        }catch(e:CancellationException){throw e}catch(e:Exception){msg=e.localizedMessage?:"NAS request failed"}
                        finally{submitting=false}
                    }},enabled=!submitting && remoteAlias.matches(alias) && alias!="folders" && alias !in state.remotes,
                        modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(12.dp)){
                        Text(bi("前往夸克授权","Continue to Quark authorization"))
                    }
                    Text(bi("NAS 先向夸克请求专属链接；若获准，手机打开官方授权页。同意后切回，账号自动绑定，无需复制授权码。","The NAS requests a sign-in link from Quark. If issued, approve in the official app or browser, then return here. No code to copy."),
                        style=MaterialTheme.typography.bodySmall)
                }else if(msg.isEmpty()){
                    Text(if(url.isEmpty())bi("正在等待 NAS 的授权回执…","Waiting for the NAS login receipt…") else bi("在夸克同意后，切回 SynoHub 即可。","Approve at Quark, then return to SynoHub."))
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                if(url.isNotBlank())TextButton({if(!launchPage(url))msg=bi("未找到可打开夸克授权页的应用。","No app can open this link.")}){
                    Text(bi("重新打开本次夸克授权页","Reopen this Quark request"))
                }
                if(ticket!=null && msg.isNotEmpty())TextButton({msg="";retry++}){Text(bi("重新检查本次请求","Check this request again"))}
                if(ticket!=null && msg.isNotEmpty())TextButton({finish();msg=""}){Text(bi("忘记本次请求","Forget this request"))}
            }
        }
        if(msg.isNotBlank())Text(msg,color=MaterialTheme.colorScheme.error)
        TextButton(onRefresh,enabled=!submitting){Text(bi("刷新套件状态","Refresh package status"))}
    }
}
