package com.synohub.ui.dsmusers

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.synohub.core.dsm.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.net.URLEncoder
import java.time.LocalDate

private const val USERS="SYNO.Core.User"
internal data class DsmInfo(val name:String,val description:String,val email:String,val expires:String,
    val lockPassword:Boolean?,val neverExpires:Boolean?,val passwordPending:Boolean?,val lastChange:Long?)
private fun JsonObject.boolOrNull(k:String)=(get(k) as? JsonPrimitive)?.booleanOrNull
private fun dateWire(s:String):String {
    val p=s.trim().replace('-','/').split('/')
    val date=runCatching{require(p.size==3);LocalDate.of(p[0].toInt(),p[1].toInt(),p[2].toInt())}.getOrNull()
    require(date!=null && date>=LocalDate.of(2003,2,1)&&date<=LocalDate.of(2038,1,19)){bi("日期格式为 YYYY-MM-DD，范围 2003-02-01 至 2038-01-19", "Enter a date from 2003-02-01 to 2038-01-19 in YYYY-MM-DD format.")}
    return "${date.year}/${date.monthValue}/${date.dayOfMonth}"
}
private fun normalizeExpire(s:String)=if(s in setOf("normal","now"))s else runCatching{dateWire(s)}.getOrDefault(s)
private fun infoOf(row:JsonObject)=DsmInfo(row.str("name"),row.str("description"),row.str("email"),normalizeExpire(row.str("expired")),
    row.boolOrNull("cannot_chg_passwd"),row.boolOrNull("passwd_never_expire"),row.boolOrNull("is_password_pending"),
    (row["password_last_change"] as? JsonPrimitive)?.longOrNull)
private fun DsmInfo.fields()=mapOf("description" to description,"email" to email,"expired" to expires,
    "cannot_chg_passwd" to lockPassword.toString(),"passwd_never_expire" to neverExpires.toString())

internal fun userInfoPatch(old:DsmInfo,edit:DsmInfo,actor:String):Map<String,String> = buildMap {
    require(old.name==edit.name && old.name.isNotBlank())
    val self=old.name.equals(actor,true);val special=old.name.lowercase() in setOf("admin","guest","http")
    if(old.description!=edit.description)put("description",edit.description)
    if(old.email!=edit.email){
        require(edit.email.length<=512){bi("邮箱过长", "The email address is too long.")};put("email",edit.email)
    }
    if(old.expires!=edit.expires){
        require(!self&&!special&&old.expires.isNotBlank()){bi("当前登录或内置账号的状态请在 DSM 核对", "Check the status of the signed-in account or built-in accounts in DSM.")}
        put("expired",when(edit.expires){"normal","now"->edit.expires;else->dateWire(edit.expires)})
    }
    if(old.lockPassword!=edit.lockPassword){
        require(!self&&!special&&old.lockPassword!=null&&edit.lockPassword!=null)
        put("cannot_chg_passwd",edit.lockPassword.toString())
    }
    if(old.neverExpires!=edit.neverExpires){
        require(!special&&old.neverExpires!=null&&edit.neverExpires!=null)
        put("passwd_never_expire",edit.neverExpires.toString())
    }
}
private suspend fun DsmClient.readUserInfo(name:String):DsmInfo{
    val data=get(USERS,1,"get",mapOf("name" to name,"additional" to
        """["description","email","expired","cannot_chg_passwd","passwd_never_expire","password_last_change","is_password_pending"]"""))
    return data.arr("users")?.map{infoOf(it.jsonObject)}?.singleOrNull{it.name==name}?:error(bi("DSM 未返回所选用户", "DSM did not return the selected user."))
}
private suspend fun DsmClient.canExemptPassword()=isApiAvailable("SYNO.Core.User.PasswordExpiry") &&
    get("SYNO.Core.User.PasswordExpiry",1,"get").boolOrNull("password_expire_enable")==true

@Composable private fun UserInfoSwitch(label:String,value:Boolean,enabled:Boolean,change:(Boolean)->Unit){
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically){
        Text(label,Modifier.weight(1f));Switch(value,change,enabled=enabled)
    }
}
@Composable internal fun NasUserInfo(client:DsmClient,u:NasUser,actor:String) {
    val scope= rememberCoroutineScope();val context=LocalContext.current
    val origin=remember(client,u.name,actor){client.activeBaseUrl()}
    var old by remember{mutableStateOf<DsmInfo?>(null)}
    var draft by remember{mutableStateOf<DsmInfo?>(null)}
    var expiryCapability by remember{mutableStateOf(false)}
    var busy by remember{mutableStateOf(true)};var err by remember{mutableStateOf("")};var info by remember{mutableStateOf("")}
    var rev by remember{mutableIntStateOf(0)}
    LaunchedEffect(client,u.name,actor,rev){
        busy=true;err=""
        try{
            val d=client.readUserInfo(u.name);old=d;draft=d
            expiryCapability=try { client.canExemptPassword() } catch(e:CancellationException){throw e}catch(_:Exception){false}
        }catch(e:CancellationException){throw e}catch(e:Exception){err=e.localizedMessage?:bi("读取失败", "Could not load settings.")}
        finally{busy=false}
    }
    val before=old;val d=draft
    val own=u.name.equals(actor,true);val system=u.name.lowercase() in setOf("admin","guest","http")
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
        if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
        if(err.isNotBlank())Text(err,color=MaterialTheme.colorScheme.error)
        if(info.isNotBlank())Text(info)
        if(d!=null&&before!=null){
            OutlinedTextField(d.description,{draft=d.copy(description=it)},enabled=!busy,label={Text(bi("描述","Description"))},modifier=Modifier.fillMaxWidth())
            OutlinedTextField(d.email,{draft=d.copy(email=it.trim())},enabled=!busy,singleLine=true,label={Text(bi("电子邮件","Email"))},modifier=Modifier.fillMaxWidth())
            Text(bi("账号状态","Account status"),style=MaterialTheme.typography.titleSmall)
            val isDate=d.expires !in setOf("normal","now")
            if(!own&&!system&&before.expires.isNotBlank()){
                Row(horizontalArrangement=Arrangement.spacedBy(5.dp)){
                    listOf("normal" to bi("启用","Enabled"),"now" to bi("禁用","Disabled"),"date" to bi("指定到期","Expiry date")).forEach{(key,title)->
                        FilterChip(selected=if(key=="date")isDate else key==d.expires,onClick={draft=d.copy(expires=if(key=="date"){
                            if(isDate)d.expires else LocalDate.now().plusDays(1).toString()
                        }else key)},label={Text(title)},enabled=!busy)
                    }
                }
                if(isDate)OutlinedTextField(d.expires,{draft=d.copy(expires=it)},enabled=!busy,
                    label={Text(bi("停用日期 YYYY-MM-DD","Disable date YYYY-MM-DD"))},singleLine=true)
            }else Text(when(d.expires){"normal"->bi("启用","Enabled");"now"->bi("禁用","Disabled");else->d.expires}+" · "+bi("只读","Read only"))
            d.lockPassword?.let{v->UserInfoSwitch(bi("禁止此用户自行更改密码","Disallow password changes"),v,!busy&&!own&&!system){draft=d.copy(lockPassword=it)}}
            if(expiryCapability)d.neverExpires?.let{v->UserInfoSwitch(bi("密码永不过期","Password never expires"),v,!busy&&!system){draft=d.copy(neverExpires=it)}}
            if(d.passwordPending==true)Text(bi("此用户尚待设置密码。","Password setup is pending."))
            d.lastChange?.let{days->
                if(days==0L)Text(bi("下次登录时必须更改密码","Password change required at next login"))
                else if(days>0)Text(bi("密码上次更改：","Password last changed: ")+LocalDate.ofEpochDay(days))
            }
            Button(enabled=!busy&&d!=before,onClick={
                busy=true;err="";info=""
                scope.launch{try{
                    suspend fun sameAccount(){check(client.activeBaseUrl()==origin && client.sessionManager.packageWizardAccount.first()==actor){bi("登录账号或 NAS 已切换，请重新进入此页", "The account or NAS changed. Reopen this page.")}}
                    sameAccount();check(client.get("SYNO.FileStation.Info",2,"get").boolOrNull("is_manager")==true){bi("请切换 DSM 管理员账号", "Switch to a DSM administrator account.")}
                    val attrs=userInfoPatch(before,d,actor)
                    if("passwd_never_expire" in attrs)check(client.canExemptPassword()){bi("DSM 密码到期策略已变更", "The DSM password expiration policy changed.")}
                    val fresh=client.readUserInfo(u.name)
                    // A concurrent editor may have changed unrelated fields; never send those fields back.
                    val prior=before.fields();val existing=fresh.fields()
                    check(attrs.keys.all{prior[it]==existing[it]}){ bi("DSM 上此项刚被修改，请刷新后重试", "This setting changed in DSM. Refresh and try again.") }
                    if(attrs.isNotEmpty()){sameAccount();client.post(USERS,1,"set",attrs+("name" to u.name))}
                    sameAccount();val actual=client.readUserInfo(u.name)
                    val returned=actual.fields()
                    check(attrs.all{(k,v)->returned[k]==v}){bi("DSM 回读结果与修改不一致，请刷新", "The values reported by DSM differ from your changes. Refresh to check them.")}
                    old=actual;draft=actual;info=bi("DSM 已确认修改","DSM confirmed the change")
                }catch(e:CancellationException){throw e}catch(e:Exception){err=e.localizedMessage?:bi("保存失败", "Could not save changes.")}finally{busy=false}}
            }){Text(bi("保存用户信息","Save user info"))}
        }
        TextButton({rev++},enabled=!busy){Text(bi("重新读取","Reload"))}
        TextButton({
            val params="fn=SYNO.SDS.AdminCenter.User.Main&userEditDialog=true&user="+URLEncoder.encode(u.name,"UTF-8")
            val url=origin.toHttpUrl().newBuilder().username("").password("").encodedPath("/").query(null).fragment(null)
                .addQueryParameter("forceDesktop","1").addQueryParameter("launchApp","SYNO.SDS.AdminCenter.Application")
                .addQueryParameter("launchParam",params).build().toString()
            context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(url)))
        }){Text(bi("密码重置、双重验证等：打开 DSM 原版用户设置","Password reset, 2FA and more: open DSM user settings"))}
    }
}
