package com.synohub.feature.files

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.synohub.core.dsm.DsmClient
import com.synohub.core.dsm.bi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable internal fun ShareRemovalDialog(client:DsmClient,item:NasFileItem,dismiss:()->Unit,removed:()->Unit)=key(item.path){
    val scope=rememberCoroutineScope()
    var plan by remember{mutableStateOf<ShareRemoval?>(null)}
    var problem by remember{mutableStateOf("")}
    var typed by remember{mutableStateOf("")}
    var password by remember{mutableStateOf("")}
    var busy by remember{mutableStateOf(false)}
    LaunchedEffect(item.path){try{plan=client.prepareShareRemoval(item)}catch(e:CancellationException){throw e}catch(e:Exception){problem=e.localizedMessage.orEmpty()}}
    AlertDialog(onDismissRequest={if(!busy)dismiss()},title={Text(bi("删除共享文件夹","Delete shared folder"))},
        text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text("「"+item.name+"」")
            if(plan==null&&problem.isEmpty())Text(bi("正在向 DSM 检查共享…","Checking this share with DSM…"))
            if(plan!=null){
                Text(bi("将永久删除整个共享文件夹及其所有内容，不经过回收站。","This permanently deletes the entire shared folder and all its contents, without using the recycle bin."))
                plan?.warnings?.forEach{Text(it)}
                OutlinedTextField(typed,{typed=it},enabled=!busy,singleLine=true,label={Text(bi("输入完整共享名","Type the exact share name"))})
                OutlinedTextField(password,{password=it},enabled=!busy,singleLine=true,label={Text(bi("当前 DSM 管理员密码","Current DSM administrator password"))},
                    keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password),visualTransformation=PasswordVisualTransformation())
            }
            if(problem.isNotEmpty())Text(problem,color=MaterialTheme.colorScheme.error)
        }},
        confirmButton={if(plan!=null)TextButton(enabled=!busy&&typed==plan?.name&&password.isNotEmpty(),onClick={
            val chosen=plan?:return@TextButton;val entered=password;password="";busy=true
            scope.launch { try{client.deleteConfirmedShare(item,chosen,typed,entered);removed()}
                catch(e:CancellationException){throw e}catch(e:Exception){problem=e.localizedMessage.orEmpty();plan=null}
                finally{busy=false} }
        }){Text(bi("永久删除","Delete permanently"),color=MaterialTheme.colorScheme.error)}},
        dismissButton={TextButton(onClick=dismiss,enabled=!busy){Text(bi("关闭","Close"))}})
}
