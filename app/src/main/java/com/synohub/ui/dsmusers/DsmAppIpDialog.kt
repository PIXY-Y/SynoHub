package com.synohub.ui.dsmusers

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.synohub.core.dsm.bi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun DsmAppIpDialog(repo:DsmUserRights,user:String,right:DsmRight,onDismiss:()->Unit,onSaved:(List<DsmRight>)->Unit) {
    var allow by remember(user,right){mutableStateOf(right.allowIp.joinToString("\n"))}
    var deny by remember(user,right){mutableStateOf(right.denyIp.joinToString("\n"))}
    var busy by remember{mutableStateOf(false)}
    var status by remember{mutableStateOf("")}
    val scope=rememberCoroutineScope()
    AlertDialog(onDismissRequest={if(!busy)onDismiss()},title={Text(right.title+" · "+bi("IP 规则","IP rules"))},
        text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Text(bi("每行一个 IP，或 IP/子网掩码。DSM 用 0.0.0.0 表示所有来源。两栏都清空会移除此用户在该应用上的规则，恢复继承。",
                "Enter one IP or IP/subnet mask per line. DSM uses 0.0.0.0 for all sources. Clear both lists to inherit permissions for this application."))
            OutlinedTextField(allow,{allow=it},Modifier.fillMaxWidth(),enabled=!busy,label={Text(bi("允许的 IP","Allowed IPs"))},minLines=2,maxLines=5)
            OutlinedTextField(deny,{deny=it},Modifier.fillMaxWidth(),enabled=!busy,label={Text(bi("拒绝的 IP","Denied IPs"))},minLines=2,maxLines=5)
            if(status.isNotEmpty())Text(status,color=MaterialTheme.colorScheme.error)
            if(busy)LinearProgressIndicator()
        }},
        confirmButton={TextButton(enabled=!busy,onClick={
            busy=true;status=""
            scope.launch {try{onSaved(repo.setAppIps(user,right,allow.lines(),deny.lines()))}
                catch(e:CancellationException){throw e}
                catch(e:Exception){status=e.message.orEmpty()}
                finally{busy=false}}
        }){Text(bi("保存","Save"))}},
        dismissButton={TextButton(enabled=!busy,onClick=onDismiss){Text(bi("取消","Cancel"))}})
}
