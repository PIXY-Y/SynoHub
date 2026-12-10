package com.synohub.feature.files

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.synohub.core.dsm.DsmClient
import com.synohub.core.dsm.bi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable internal fun ShareRemovalDialog(client:DsmClient,item:NasFileItem,dismiss:()->Unit,removed:()->Unit)=key(item.path){
    val scope=rememberCoroutineScope()
    var plan by remember{mutableStateOf<ShareRemoval?>(null)}
    var problem by remember{mutableStateOf("")}
    var step by remember{mutableIntStateOf(1)}
    var busy by remember{mutableStateOf(false)}
    LaunchedEffect(item.path){try{plan=client.prepareShareRemoval(item)}catch(e:CancellationException){throw e}catch(e:Exception){problem=e.localizedMessage.orEmpty()}}
    val displayedStep=step
    val title=when(displayedStep){
        1->bi("是否删除共享文件夹？","Delete this shared folder?")
        2->bi("是否真的要删除？","Are you sure you want to delete it?")
        else->bi("执行删除后无法找回","This deletion cannot be undone")
    }
    val confirmLabel=when(displayedStep){
        1->bi("删除","Delete")
        2->bi("确认删除","Confirm deletion")
        else->bi("永久删除","Delete permanently")
    }
    AlertDialog(onDismissRequest={if(!busy)dismiss()},title={Text(title)},
        text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text("「"+item.name+"」")
            if(plan==null&&problem.isEmpty())Text(bi("正在向 DSM 检查共享…","Checking this share with DSM…"))
            if(plan!=null){
                when(displayedStep){
                    1->plan?.warnings?.forEach{Text(it)}
                    2->Text(bi("将删除整个共享文件夹及其中的所有文件。","The entire shared folder and all of its files will be deleted."))
                    else->Text(bi("共享文件夹及其内容不会进入回收站。","The shared folder and its contents will not go to the recycle bin."))
                }
            }
            if(problem.isNotEmpty())Text(problem,color=MaterialTheme.colorScheme.error)
        }},
        confirmButton={if(plan!=null)TextButton(enabled=!busy,onClick={
            if(busy || step!=displayedStep)return@TextButton
            val chosen=plan?:return@TextButton
            if(displayedStep<3){step++;return@TextButton}
            busy=true
            scope.launch { try{client.deleteConfirmedShare(item,chosen);removed()}
                catch(e:CancellationException){throw e}catch(e:Exception){problem=e.localizedMessage.orEmpty();plan=null}
                finally{busy=false} }
        }){Text(confirmLabel,color=MaterialTheme.colorScheme.error)}},
        dismissButton={TextButton(onClick=dismiss,enabled=!busy){Text(bi("取消","Cancel"))}})
}
