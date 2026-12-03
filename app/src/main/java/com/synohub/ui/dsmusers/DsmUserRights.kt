package com.synohub.ui.dsmusers

import com.synohub.core.dsm.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*

internal enum class RightsSection { GROUPS, SHARES, APPS }
internal enum class RightValue { MEMBER, NOT_MEMBER, INHERIT, READ, WRITE, ALLOW, DENY, CUSTOM }
internal data class DsmRight(val id:String, val title:String, val value:RightValue, val inherited:String, val options:List<RightValue>,
    val allowIp:List<String> = emptyList(), val denyIp:List<String> = emptyList())

/** DSM Control Panel's local-user permission endpoints. All writes are for one selected entity. */
internal class DsmUserRights(private val client:DsmClient) {
    private val group="SYNO.Core.Group"
    private val userGroup="SYNO.Core.User.Group"
    private val share="SYNO.Core.Share.Permission"
    private val app="SYNO.Core.AppPriv.App"
    private val rule="SYNO.Core.AppPriv.Rule"
    private val shareArgs=mapOf("user_group_type" to "local_user",
        "share_type" to """["dec","local","usb","sata","cluster","c2","cold_storage","worm"]""",
        "additional" to """["hidden","encryption","is_aclmode"]""")

    private fun JsonObject.text(key:String)=(get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()
    private fun JsonObject.flag(key:String)=(get(key) as? JsonPrimitive)?.booleanOrNull
    private fun JsonObject.rows(key:String):List<JsonObject> =
        (get(key) as? JsonArray ?: error(bi("DSM 未返回 $key", "DSM did not return $key"))).map { it.jsonObject }
    private fun JsonObject.words(key:String):List<String> = when(val x=get(key)){
        is JsonArray -> x.mapNotNull{(it as? JsonPrimitive)?.contentOrNull}
        is JsonPrimitive -> x.contentOrNull.orEmpty().split(' ', ',').filter(String::isNotEmpty)
        else -> emptyList()
    }
    private fun JsonObject.need(key:String)=text(key).also { check(it.isNotBlank()){bi("DSM 未返回 $key", "DSM did not return $key")} }
    private fun strings(vararg values:String)=JsonArray(values.map(::JsonPrimitive)).toString()

    private suspend fun groups(user:String):List<DsmRight> {
        val self=client.sessionManager.packageWizardAccount.first()
        val data=client.get(group,1,"list",mapOf("name_only" to "false","user" to user,"type" to "local","offset" to "0","limit" to "-1"))
        return data.rows("groups").map { g->
            val name=g.need("name")
            val member=checkNotNull(g.flag("is_member")){bi("DSM 未返回组成员状态", "DSM did not return the group membership status.")}
            val locked=name=="users" || name=="administrators" && user in setOf("guest","admin",self)
            DsmRight(name,name,if(member) RightValue.MEMBER else RightValue.NOT_MEMBER,"",
                if(locked) emptyList() else listOf(RightValue.MEMBER,RightValue.NOT_MEMBER))
        }
    }

    private suspend fun shares(user:String):List<DsmRight> {
        val data=client.get(share,1,"list_by_user",shareArgs+("name" to user))
        val records=data.rows("shares")
        val admin=records.any{it.flag("is_aclmode")==true} && groups(user).any { it.id=="administrators" && it.value==RightValue.MEMBER }
        return records.map { s->
            val name=s.need("name")
            val current=when {
                s.flag("is_deny")==true -> RightValue.DENY
                s.flag("is_custom")==true -> RightValue.CUSTOM
                s.flag("is_writable")==true -> RightValue.WRITE
                s.flag("is_readonly")==true -> RightValue.READ
                else -> RightValue.INHERIT
            }
            val options=if(s.flag("is_mask")==true) emptyList() else buildList {
                add(RightValue.INHERIT)
                if(!(admin&&s.flag("is_aclmode")==true)) add(RightValue.READ)
                add(RightValue.WRITE);add(RightValue.DENY)
            }
            DsmRight(name,name,current,s.text("inherit"),options)
        }
    }

    private suspend fun apps(user:String):List<DsmRight> {
        if(user in setOf("admin","guest")) return emptyList() // DSM hides the app-privileges tab for these built-ins.
        val catalog=client.get(app,2,"list",mapOf("offset" to "0","limit" to "-1")).rows("applications")
        val ent=mapOf("entity_type" to "user","entity_name" to user)
        val rules=client.get(rule,1,"get",ent).rows("rules").associateBy{it.need("app_id")}
        val inherited=client.get(app,2,"preview",mapOf("username" to user,"include_user" to "false"))
            .rows("applications").associateBy{it.need("app_id")}
        return catalog.filter { "local" in it.words("grant_type") }.map { a->
            val id=a.need("app_id")
            val r=rules[id]
            val value=when{
                r==null -> RightValue.INHERIT
                r.words("allow_ip")==listOf("0.0.0.0") && r.words("deny_ip").isEmpty() -> RightValue.ALLOW
                r.words("deny_ip")==listOf("0.0.0.0") && r.words("allow_ip").isEmpty() -> RightValue.DENY
                else -> RightValue.CUSTOM
            }
            // "privilelge" is the field used by DSM's own AppRulePrivileges grid.
            val preview=inherited[id]
            DsmRight(id,a.text("name").ifBlank {id},value,preview?.text("privilelge").orEmpty().ifBlank{preview?.text("privilege").orEmpty()},
                buildList { add(RightValue.INHERIT); add(RightValue.ALLOW); add(RightValue.DENY)
                    if(a.flag("supportIP")==true && user !in setOf("admin","guest","SynologyCMS")) add(RightValue.CUSTOM)
                },r?.words("allow_ip").orEmpty(),r?.words("deny_ip").orEmpty())
        }.sortedBy { it.title.lowercase() }
    }

    suspend fun list(user:String,section:RightsSection):List<DsmRight> {
        require(user.isNotBlank())
        return when(section){RightsSection.GROUPS->groups(user); RightsSection.SHARES->shares(user); RightsSection.APPS->apps(user)}
    }

    suspend fun set(user:String,section:RightsSection,id:String,value:RightValue):List<DsmRight> {
        val origin=client.activeBaseUrl()
        val actor=client.sessionManager.packageWizardAccount.first()
        suspend fun sameSession(){
            check(client.activeBaseUrl()==origin && client.sessionManager.packageWizardAccount.first()==actor){bi("DSM 连接或登录账号已切换，请重新打开用户页面", "The DSM connection or account changed. Reopen the user settings.")}
        }
        check(client.get("SYNO.FileStation.Info",2,"get").flag("is_manager")==true){bi("请使用 DSM 管理员账号编辑用户权限", "Sign in as a DSM administrator to edit user permissions.")}
        sameSession()
        val current=list(user,section)
        val row=current.singleOrNull{it.id==id} ?: error(bi("DSM 上没有这个权限项", "DSM no longer lists this permission."))
        if(row.value==value)return current
        require(value in row.options){bi("DSM 未允许这项修改", "DSM does not allow this change.")}
        require(value!=RightValue.CUSTOM){bi("请在 IP 规则编辑器中保存自定义允许和拒绝列表", "Use the IP rule editor to save custom allow and deny lists.")}
        sameSession()
        when(section){
            RightsSection.GROUPS -> {
                val joining=value==RightValue.MEMBER
                val response=client.post(userGroup,1,"join",mapOf("name" to user,
                    "join_group" to if(joining) strings(id) else "[]","leave_group" to if(joining) "[]" else strings(id)))
                val task=response.text("task_id")
                if(task.isNotBlank()) {
                    var finished=false
                    for(i in 0 until 30) {
                        sameSession()
                        val state=client.get(userGroup,1,"join_status",mapOf("task_id" to task))
                        if(state.flag("finish")==true){finished=true;break}
                        if(i==0 || i%3==0) {
                            val check=list(user,section)
                            if(check.any{it.id==id&&it.value==value}) return check
                        }
                        delay(1000)
                    }
                    check(finished){bi("DSM 的组成员变更仍在处理，请刷新核对", "DSM is still updating group membership. Refresh to check it.")}
                }
            }
            RightsSection.SHARES -> {
                val change=buildJsonObject {
                    put("name",id);put("is_readonly",value==RightValue.READ);put("is_writable",value==RightValue.WRITE)
                    put("is_deny",value==RightValue.DENY);put("is_custom",false)
                }
                client.post(share,1,"set_by_user_group",mapOf("name" to user,"user_group_type" to "local_user",
                    "permissions" to JsonArray(listOf(change)).toString()))
            }
            RightsSection.APPS -> {
                val change=buildJsonObject {
                    put("entity_type","user");put("entity_name",user);put("app_id",id)
                    if(value!=RightValue.INHERIT) put(if(value==RightValue.ALLOW) "allow_ip" else "deny_ip",
                        JsonArray(listOf(JsonPrimitive("0.0.0.0"))))
                }
                client.post(rule,1,if(value==RightValue.INHERIT) "delete" else "set",mapOf("rules" to JsonArray(listOf(change)).toString()))
            }
        }
        sameSession()
        return list(user,section).also{ rows->check(rows.any{it.id==id && it.value==value}){bi("DSM 尚未确认本项权限变化，请刷新核对", "DSM has not confirmed the permission change. Refresh to check it.")} }
    }

    suspend fun setAppIps(user:String,before:DsmRight,allow:List<String>,deny:List<String>):List<DsmRight> {
        fun clean(entries:List<String>)=entries.map(String::trim).filter(String::isNotEmpty).distinct()
        val a=clean(allow);val d=clean(deny)
        // Preserve existing DSM rules byte-for-byte; users may enter the host or host/netmask syntax of DSM.
        require((a+d).none { it.any(Char::isWhitespace) || it.any(Char::isISOControl) }){bi("IP 或子网掩码中不应包含空格", "Enter the IP address or subnet mask without spaces.")}
        val origin=client.activeBaseUrl();val actor=client.sessionManager.packageWizardAccount.first()
        suspend fun checkSession()=check(origin==client.activeBaseUrl() && actor==client.sessionManager.packageWizardAccount.first()){bi("DSM 连接或登录账号已切换", "The DSM connection or account changed.")}
        check(client.get("SYNO.FileStation.Info",2,"get").flag("is_manager")==true){bi("请使用 DSM 管理员账号编辑用户权限", "Sign in as a DSM administrator to edit user permissions.")}
        checkSession()
        val current=apps(user)
        val row=checkNotNull(current.singleOrNull { it.id==before.id }){bi("这个应用已不在 DSM 目录中", "DSM no longer lists this application.")}
        require(RightValue.CUSTOM in row.options){bi("DSM 不支持为此用户或应用配置 IP 规则", "DSM does not support IP rules for this user or application.")}
        check(row.allowIp.toSet()==before.allowIp.toSet() && row.denyIp.toSet()==before.denyIp.toSet()){bi("IP 规则已经发生变化，请刷新后编辑", "The IP rules changed. Refresh before editing.")}
        if(row.allowIp.toSet()==a.toSet() && row.denyIp.toSet()==d.toSet())return current
        val deleting=a.isEmpty() && d.isEmpty()
        val changes=buildJsonObject {
            put("entity_type","user");put("entity_name",user);put("app_id",row.id)
            if(!deleting){put("allow_ip",JsonArray(a.map(::JsonPrimitive)));put("deny_ip",JsonArray(d.map(::JsonPrimitive)))}
        }
        checkSession()
        client.post(rule,1,if(deleting) "delete" else "set",mapOf("rules" to JsonArray(listOf(changes)).toString()))
        checkSession()
        return apps(user).also { result->check(result.any { it.id==row.id && it.allowIp.toSet()==a.toSet() && it.denyIp.toSet()==d.toSet() }){bi("DSM 尚未确认 IP 规则变更，请刷新核对", "DSM has not confirmed the IP rule changes. Refresh to check them.")} }
    }
}
