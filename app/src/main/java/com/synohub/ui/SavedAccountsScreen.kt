package com.synohub.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.synohub.core.dsm.ServerProfile
import com.synohub.core.dsm.bi
import com.synohub.core.dsm.loginKey

@Composable
internal fun SavedAccountsScreen(accounts: List<ServerProfile>, current: ServerProfile?,
    onChoose: (ServerProfile)->Unit, onAdd: ()->Unit, onRemove:(ServerProfile)->Unit,
    onClose:(()->Unit)?=null) {
    var removing by remember { mutableStateOf<ServerProfile?>(null) }
    LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
        item {
            Text(bi("本机登录账号","Saved logins"),style=MaterialTheme.typography.headlineSmall)
            Text(bi("切换这台手机登录 DSM 的账号。安装 NAS 套件需要管理员；之后可以切回日常账号。",
                "Switch the DSM account on this device. Use an administrator to install NAS packages, then switch back."))
            Row {
                Button(onAdd) { Text(bi("添加账号","Add account")) }
                if (onClose!=null) TextButton(onClose) { Text(bi("返回","Back")) }
            }
        }
        items(accounts,key={it.loginKey()}) { profile ->
            val active=profile.loginKey()==current?.loginKey()
            ElevatedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp)) {
                    Text(profile.username + if(active) bi(" · 当前"," · Current") else "",style=MaterialTheme.typography.titleMedium)
                    Text(if(profile.lanHost.isNotBlank()) profile.lanHost+":"+profile.lanPort else profile.easyTier.nasVirtualIp)
                    Row {
                        if(!active) TextButton({onChoose(profile)}) { Text(bi("切换","Switch")) }
                        TextButton({removing=profile}) { Text(bi("从本机移除","Remove from device")) }
                    }
                }
            }
        }
    }
    removing?.let { p -> AlertDialog(onDismissRequest={removing=null},
        title={Text(bi("移除已保存登录？","Remove saved login?"))},
        text={Text(p.username + " · " + bi(
            if(p.loginKey()==current?.loginKey()) "当前账号会退出；NAS 用户与文件不受影响。" else "只移除本机保存的登录信息，不删除 NAS 用户或文件。",
            if(p.loginKey()==current?.loginKey()) "This signs out the current account. NAS users and files are unchanged." else "Only this device's saved login is removed. NAS users and files are unchanged."))},
        confirmButton={TextButton({removing=null;onRemove(p)}){Text(bi("移除","Remove"))}},
        dismissButton={TextButton({removing=null}){Text(bi("取消","Cancel"))}}) }
}
