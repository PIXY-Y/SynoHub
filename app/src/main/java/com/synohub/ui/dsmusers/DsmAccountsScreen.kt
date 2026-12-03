package com.synohub.ui.dsmusers

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.synohub.core.dsm.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*

internal data class NasUser(val name:String,val description:String,val email:String,val expired:String)
internal fun userRows(data:JsonObject):List<NasUser> =
    checkNotNull(data.arr("users")){bi("DSM 未返回用户列表", "DSM did not return a user list.")}.map { element ->
        val row=element.jsonObject
        NasUser(row.str("name").also { require(it.isNotBlank()) },row.str("description"),row.str("email"),row.str("expired"))
    }

internal suspend fun listNasUsers(page:suspend(Int,Int)->JsonObject):List<NasUser>{
    val users=linkedMapOf<String,NasUser>()
    var offset=0
    while(true) {
        val data=page(offset,100)
        val rows=userRows(data)
        val previous=users.size
        rows.forEach { users[it.name]=it }
        offset+=rows.size
        if(rows.isEmpty() || (data.intVal("total",-1).let { it>=0 && offset>=it }) ||
            (data.intVal("total",-1)<0 && rows.size<100)) return users.values.toList()
        check(users.size>previous){bi("DSM 重复返回同一页，请刷新用户列表", "DSM returned the same page twice. Refresh the user list.")}
    }
}

private enum class Detail(val cn:String,val en:String) {
    INFO("信息","Info"), GROUPS("用户群组","Groups"), SHARES("共享文件夹权限","Shared folders"),
    QUOTA("配额","Quota"), APPS("应用程序权限","Applications"), SPEED("速度限制","Speed limits")
}
private fun RightValue.label():String=when(this) {
    RightValue.MEMBER->bi("已加入","Member"); RightValue.NOT_MEMBER->bi("未加入","Not a member")
    RightValue.INHERIT->bi("继承","Inherit");RightValue.READ->bi("只读","Read only");RightValue.WRITE->bi("读写","Read / write")
    RightValue.ALLOW->bi("允许","Allow");RightValue.DENY->bi("拒绝","Deny");RightValue.CUSTOM->bi("自定义","Custom")
}

@Composable internal fun DsmAccountsScreen(client:DsmClient,actor:String,saved:@Composable ()->Unit) {
    val origin=client.activeBaseUrl()
    key(client,origin,actor) {
        var local by remember {mutableStateOf(false)}
        var current by remember {mutableStateOf<NasUser?>(null)}
        var rev by remember {mutableIntStateOf(0)}
        var admin by remember {mutableStateOf<Boolean?>(null)}
        var users by remember {mutableStateOf<List<NasUser>?>(null)}
        var error by remember {mutableStateOf("")}
        var query by remember {mutableStateOf("")}
        LaunchedEffect(rev) {
            error=""; users=null; admin=null
            try {
                admin=client.get("SYNO.FileStation.Info",2,"get")["is_manager"]?.jsonPrimitive?.booleanOrNull
                    ?: error(bi("DSM 未返回管理员身份", "DSM did not report whether this account is an administrator."))
                if(admin==true) users=listNasUsers { offset,limit->
                    client.get("SYNO.Core.User",1,"list",mapOf("type" to "local","offset" to "$offset","limit" to "$limit",
                        "additional" to """["description","email","expired"]""","sort_by" to "name","sort_direction" to "ASC"))
                }
            }catch(e:CancellationException){throw e}catch(e:Exception){error=e.localizedMessage.orEmpty()}
        }
        BackHandler(enabled=current!=null || local){if(current!=null)current=null else local=false}
        Column(Modifier.fillMaxSize()) {
            if(current==null) {
                TabRow(if(local)1 else 0) {
                    Tab(!local,{local=false},text={Text(bi("DSM 用户","DSM users"))})
                    Tab(local,{local=true},text={Text(bi("切换登录账号","Switch login"))})
                }
                if(local){ saved();return@Column }
                Row(Modifier.fillMaxWidth().padding(12.dp),horizontalArrangement=Arrangement.SpaceBetween){
                    Text(bi("NAS 本地用户","Local users on NAS"),style=MaterialTheme.typography.titleLarge)
                    TextButton({rev++}){Text(bi("刷新","Refresh"))}
                }
                if(error.isNotEmpty()){Text(error,Modifier.padding(12.dp),color=MaterialTheme.colorScheme.error);return@Column}
                if(admin==false){Column(Modifier.padding(16.dp)){
                    Text(bi("管理 NAS 用户需要 DSM 管理员账号。","A DSM administrator is required to manage NAS users."))
                    Button({local=true}){Text(bi("切换管理员账号","Switch to an administrator"))}
                };return@Column}
                val rows=users
                if(rows==null){LinearProgressIndicator(Modifier.fillMaxWidth());return@Column}
                OutlinedTextField(query,{query=it},singleLine=true,label={Text(bi("搜索 NAS 用户","Find a NAS user"))},
                    modifier=Modifier.fillMaxWidth().padding(horizontal=12.dp))
                val shown=rows.filter{it.name.contains(query,true)||it.description.contains(query,true)}
                if(shown.isEmpty()) Text(bi("没有匹配的用户","No matching users"),Modifier.padding(16.dp))
                LazyColumn { items(shown,key={it.name}){u->
                    ListItem(headlineContent={Text(u.name)},supportingContent={
                        Text(listOf(u.description,u.email).filter(String::isNotBlank).joinToString(" · "))
                    },trailingContent={Text("›")},modifier=Modifier.clickable{current=u})
                }}
            } else {
                val u=current!!
                key(u.name){
                    var tab by remember {mutableStateOf(Detail.INFO)}
                    Row(Modifier.fillMaxWidth().padding(8.dp),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
                        TextButton({current=null;rev++}){Text(bi("‹ 所有用户","‹ All users"))}
                        Text(u.name,style=MaterialTheme.typography.titleLarge)
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal=8.dp),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                        Detail.entries.forEach { t -> FilterChip(tab==t,{tab=t},{Text(bi(t.cn,t.en))}) }
                    }
                    key(tab){ when(tab) {
                        Detail.INFO->NasUserInfo(client,u,actor)
                        Detail.QUOTA,Detail.SPEED->DsmUserLimits(client,u.name,if(tab==Detail.QUOTA)"quota" else "speed")
                        else->RightsPanel(client,u.name,RightsSection.valueOf(tab.name))
                    } }
                }
            }
        }
    }
}

@Composable private fun RightsPanel(client:DsmClient,user:String,section:RightsSection){
    val repo=remember(client){DsmUserRights(client)}
    val scope=rememberCoroutineScope()
    var rows by remember{mutableStateOf<List<DsmRight>?>(null)}
    var rev by remember{mutableIntStateOf(0)}
    var error by remember{mutableStateOf("")}
    var busy by remember{mutableStateOf(false)}
    var edit by remember{mutableStateOf<DsmRight?>(null)}
    var ipRule by remember {mutableStateOf<DsmRight?>(null)}
    var choice by remember{mutableStateOf(RightValue.INHERIT)}
    LaunchedEffect(rev){error="";rows=null;try{rows=repo.list(user,section)}
        catch(e:CancellationException){throw e}catch(e:Exception){error=e.localizedMessage.orEmpty()}}
    Column(Modifier.fillMaxSize()){
        if(error.isNotBlank()){Text(error,Modifier.padding(12.dp),color=MaterialTheme.colorScheme.error); TextButton({rev++}){Text(bi("重试","Retry"))}}
        if((rows==null&&error=="")||busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if(rows?.isEmpty()==true) Text(bi("DSM 没有返回可管理的项目","DSM returned no items to manage"),Modifier.padding(16.dp))
        LazyColumn {items(rows.orEmpty(),key={it.id}){ row->
            ListItem(headlineContent={Text(row.title)},supportingContent={if(row.inherited.isNotEmpty())Text(bi("继承：","Inherited: ")+row.inherited)},
                trailingContent={Text(row.value.label())},modifier=Modifier.clickable(enabled=!busy&&row.options.isNotEmpty()){edit=row;choice=row.value})
        }}
    }
    edit?.let{ row-> AlertDialog(onDismissRequest={if(!busy)edit=null},title={Text(row.title)},text={
        Column {Text(user);row.options.forEach{v->
            Row(Modifier.fillMaxWidth().clickable(enabled=!busy){choice=v},verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
                RadioButton(choice==v,{choice=v},enabled=!busy);Text(v.label())
            }
        }}},confirmButton={TextButton(enabled=!busy&&(choice!=row.value || (choice==RightValue.CUSTOM && section==RightsSection.APPS)),onClick={
            if(choice==RightValue.CUSTOM && section==RightsSection.APPS){edit=null;ipRule=row;return@TextButton}
            busy=true; val v=choice;edit=null
            scope.launch {try{rows=repo.set(user,section,row.id,v);error=""}catch(e:CancellationException){throw e}
                catch(e:Exception){error=e.localizedMessage.orEmpty()}finally{busy=false}}
        }){Text(bi("保存到 DSM","Save to DSM"))}},dismissButton={TextButton({edit=null},enabled=!busy){Text(bi("取消","Cancel"))}})}
    ipRule?.let { row -> DsmAppIpDialog(repo,user,row,onDismiss={ipRule=null},onSaved={rows=it;error="";ipRule=null}) }
}
