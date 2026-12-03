package com.synohub.feature.files

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.synohub.core.dsm.DsmFormatters
import com.synohub.core.dsm.bi
import com.synohub.core.network.GatewayEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*

internal data class DriveRoot(val name: String, val path: String, val driver: String = "", val ready: Boolean = true)
internal data class DriveBatch(val dir: String, val names: List<String>)
internal data class DriveTransfer(val toNas: Boolean, val batch: DriveBatch? = null, val currentCloud: String = "",
    val otherBatches: List<DriveBatch> = emptyList(), val pickMountFirst: Boolean = false)
internal fun driveRootOf(path: String, roots: List<DriveRoot>) =
    roots.filter { path == it.path || path.startsWith(it.path + "/") }.maxByOrNull { it.path.length }
internal fun startDriveFolder(roots: List<DriveRoot>, preferred: String, previous: String): String =
    listOf(preferred, previous).firstOrNull { driveRootOf(it, roots) != null }
        ?: roots.singleOrNull()?.path.orEmpty()
internal fun driveDestinationKey(account:String,toNas:Boolean) = account + if(toNas) ":to-nas" else ":to-drive"
internal fun driveCopyBody(batch:DriveBatch, destination:String) = buildJsonObject {
    put("dir",batch.dir);put("destination",destination)
    put("names",JsonArray(batch.names.map(::JsonPrimitive)))
}
internal fun drivePage(data:JsonObject): Pair<List<GatewayEntry>,Int> {
    val rows=(data["content"] as? JsonArray).orEmpty().map { raw ->
        val j=raw.jsonObject
        GatewayEntry(j.getValue("name").jsonPrimitive.content,j.getValue("is_dir").jsonPrimitive.boolean,j.getValue("size").jsonPrimitive.long)
    }
    return rows to data.getValue("total").jsonPrimitive.int
}
internal fun driveCopyDestination(parent:String, folder:String?):String =
    if(folder==null || parent.substringAfterLast('/')==folder) parent else "$parent/$folder"

internal suspend fun ensureDriveFolder(parent:String,folder:String,call:suspend (String,JsonObject)->JsonElement):String {
    val dest=driveCopyDestination(parent,folder)
    if(dest!=parent){
        var page=1
        while(true){
            val (entries,total)=drivePage(call("list",buildJsonObject {put("dir",parent);put("page",page)}).jsonObject)
            val existing=entries.find{it.name==folder}
            if(existing!=null){
                check(existing.directory){bi("同名文件已存在：$dest，请选择其他目录。","A file already exists at $dest. Choose another folder.")}
                break
            }
            if(page*80>=total){
                call("mkdir", buildJsonObject {put("dir",parent);put("name",folder)})
                break
            }
            page++
        }
    }
    return dest
}
internal class MountedDriveFolders(
    private val owner:String, private val prepared:(String)->Boolean, private val markPrepared:(String)->Unit
) {
    private val lock=Mutex()
    suspend fun prepareMountedDriveFolder(driver:String,nas:List<DriveRoot>,call:suspend (String,JsonObject)->JsonElement):String? = lock.withLock {
        val folder=checkNotNull(driveDownloadFolder(driver)){bi("来源网盘类型未知。","Unknown drive type.")}
        val root=nas.firstOrNull{it.path=="/NAS"} ?: nas.firstOrNull()
            ?: error(bi("套件没有可写的 NAS 共享目录。","No writable NAS share is available to the package."))
        val key=JsonArray(listOf(owner,root.path,driver).map(::JsonPrimitive)).toString()
        if(prepared(key)) return@withLock null
        val target=ensureDriveFolder(root.path,folder,call)
        markPrepared(key)
        root.name+target.removePrefix(root.path)
    }
}
internal suspend fun submitDriveCopy(batch:DriveBatch,parent:String,folder:String?,call:suspend (String,JsonObject)->JsonElement):Int {
    val dest=if(folder==null)parent else ensureDriveFolder(parent,folder,call)
    return call("copy",driveCopyBody(batch,dest)).jsonPrimitive.int
}
@Composable internal fun DriveCheck(name:String,chosen:Boolean,enabled:Boolean=true,toggle:()->Unit){
    val label=bi("选择 $name","Select $name")
    Checkbox(checked=chosen,onCheckedChange={toggle()},enabled=enabled,modifier=Modifier.semantics { contentDescription=label })
}

/** Optional source selection followed by an explicit destination confirmation. Neither side streams bytes here. */
@Composable internal fun DriveTransferPicker(
    transfer:DriveTransfer, owner:String, nas:List<DriveRoot>, clouds:List<DriveRoot>,
    call:suspend (String,JsonObject)->JsonElement, close:()->Unit, submitted:(Int)->Unit
) {
    val prefs=LocalContext.current.getSharedPreferences("nas_drive_destinations",0)
    val destKey=driveDestinationKey(owner,transfer.toNas)
    var batch by remember(transfer){mutableStateOf(transfer.batch)}
    val choosingSource=batch==null
    val roots=if(choosingSource||transfer.toNas) nas else clouds
    val sourceFolder=if(transfer.toNas) driveRootOf(transfer.batch?.dir.orEmpty(),clouds)?.let{driveDownloadFolder(it.driver)} else null
    val last=remember(destKey){prefs.getString(destKey,null).orEmpty()}
    key(choosingSource,transfer){
        val initial=if(transfer.pickMountFirst) "" else if(choosingSource) startDriveFolder(roots,"","") else startDriveFolder(roots,transfer.currentCloud,last)
        var dir by remember {mutableStateOf(initial)}
        var restore by remember {mutableStateOf(!choosingSource && initial.isNotBlank() && initial==last)}
        var page by remember(dir){mutableIntStateOf(1)}
        var reload by remember {mutableIntStateOf(0)}
        var rows by remember(dir,page,reload){mutableStateOf(emptyList<GatewayEntry>())}
        var total by remember(dir,page,reload){mutableIntStateOf(0)}
        var loaded by remember(dir,page,reload){mutableStateOf(false)}
        var selection by remember(dir){mutableStateOf(emptySet<String>())}
        var note by remember {mutableStateOf("")}
        var busy by remember {mutableStateOf(false)}
        var folderName by remember {mutableStateOf<String?>(null)}
        var sentGroups by remember {mutableIntStateOf(0)}
        var sentTasks by remember {mutableIntStateOf(0)}
        val batches=listOfNotNull(batch)+transfer.otherBatches
        val itemCount=batches.sumOf { it.names.size }
        val scope=rememberCoroutineScope()
        fun navigate(p:String){if(!busy && sentGroups==0){restore=false;note="";dir=p}}
        fun work(block:suspend ()->Unit){if(busy)return;busy=true;note="";scope.launch{
            try{block()}catch(e:CancellationException){throw e}catch(e:Exception){note=e.message.orEmpty()}finally{busy=false}
        }}
        val root=driveRootOf(dir,roots)
        LaunchedEffect(dir,page,reload){
            if(dir.isEmpty())return@LaunchedEffect
            try{
                val data=call("list",buildJsonObject{put("dir",dir);put("page",page)}).jsonObject
                val (items,count)=drivePage(data);rows=items;total=count;loaded=true;restore=false
            }catch(e:CancellationException){throw e}catch(e:Exception){
                if(restore&&root!=null&&dir!=root.path){restore=false;dir=root.path;note=bi("上次的目录无法打开，已返回挂载根目录。","Previous folder unavailable; showing the drive root.")}
                else note=e.message.orEmpty()
            }
        }
        Dialog(onDismissRequest={if(!busy)close()},properties=DialogProperties(usePlatformDefaultWidth=false)){
            Surface(modifier=Modifier.fillMaxWidth(.94f).widthIn(max=680.dp).fillMaxHeight(.88f),
                shape=RoundedCornerShape(20.dp),color=MaterialTheme.colorScheme.surface) {
                Column(Modifier.fillMaxSize().padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                    Text(if(choosingSource)bi("选择 NAS 文件或文件夹","Select files or folders on NAS")
                        else if(transfer.toNas)bi("选择 NAS 目标目录","Select NAS destination") else bi("选择网盘目标目录","Select cloud destination"),
                        style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
                    if(!choosingSource)Text(bi("将复制 $itemCount 项 · 由 NAS 在后台传输","Copy $itemCount items · runs on NAS"),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    if(sentGroups>0 && sentGroups<batches.size)Text(bi("已提交 $sentGroups/${batches.size} 组，再点上传仅提交剩余项。","Submitted $sentGroups/${batches.size} groups. Upload again to submit the remaining groups."),style=MaterialTheme.typography.bodySmall)
                    if(transfer.toNas && sourceFolder==null)Text(bi("来源网盘类型未知，请刷新网盘后重试。","Source drive type unavailable. Refresh the drive and try again."),color=MaterialTheme.colorScheme.error)
                    if(root!=null){
                        Surface(shape=RoundedCornerShape(10.dp),color=MaterialTheme.colorScheme.surfaceContainerLow,modifier=Modifier.fillMaxWidth()){
                            Text(root.name+dir.removePrefix(root.path), maxLines=2,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.titleSmall,modifier=Modifier.padding(horizontal=10.dp,vertical=8.dp))
                        }
                        if(transfer.toNas && sourceFolder!=null){
                            val dest=root.name+driveCopyDestination(dir,sourceFolder).removePrefix(root.path)
                            Text(bi("实际保存到：$dest","Save to: $dest"),style=MaterialTheme.typography.bodySmall)
                        }
                        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(4.dp)){
                            TextButton({navigate(if(dir==root.path) "" else dir.substringBeforeLast('/'))}, enabled=!busy&&sentGroups==0){Text(bi("‹ 上一级","‹ Up"),maxLines=1,softWrap=false)}
                            if(!choosingSource){
                                TextButton({navigate("")}, enabled=!busy&&sentGroups==0){Text(bi("更改目标位置","Change location"),maxLines=1,softWrap=false)}
                                TextButton({folderName=""},enabled=!busy&&loaded&&sentGroups==0){Text(bi("新建文件夹","New folder"),maxLines=1,softWrap=false)}
                            }
                        }
                    }
                    if(note.isNotBlank())Text(note,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.primary)
                    if(busy || (dir.isNotEmpty()&&!loaded&&note.isEmpty())) LinearProgressIndicator(Modifier.fillMaxWidth())
                    LazyColumn(Modifier.weight(1f).fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(6.dp)){
                        if(dir==""){
                            items(roots,key={it.path}){r->Surface(shape=RoundedCornerShape(12.dp),color=MaterialTheme.colorScheme.surfaceContainerLow,modifier=Modifier.fillMaxWidth()){ListItem(headlineContent={Text(r.name)},leadingContent={Icon(Icons.Outlined.Folder,null)},
                                trailingContent=if(!r.ready) {{ Text(bi("暂不可用","Unavailable")) }} else null,
                                modifier=Modifier.clickable(enabled=!busy&&r.ready){navigate(r.path)})}}
                            if(roots.isEmpty())item{Text(bi("尚无可用挂载，请先添加网盘。","No available mount. Add a drive first."))}
                        }else{
                            val visible=if(choosingSource) rows else rows.filter{it.directory}
                            items(visible,key={it.name}){row->
                                val toggle={selection=if(row.name in selection)selection-row.name else selection+row.name}
                                Surface(shape=RoundedCornerShape(12.dp),color=if(choosingSource&&row.name in selection) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,modifier=Modifier.fillMaxWidth()){
                                    Row(Modifier.fillMaxWidth().clickable(enabled=!busy){
                                        if(row.directory)navigate(dir+"/"+row.name) else if(choosingSource)toggle()
                                    }.padding(horizontal=10.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically){
                                        Icon(gatewayEntryIcon(row),null,tint=if(row.directory)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant);Spacer(Modifier.width(10.dp))
                                        Column(Modifier.weight(1f)){
                                            Text(row.name,maxLines=2,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.bodyMedium)
                                            if(!row.directory) Text(DsmFormatters.formatBytes(row.size),style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        if(choosingSource)DriveCheck(row.name,row.name in selection,!busy,toggle)
                                    }
                                }
                            }
                            if(loaded&&visible.isEmpty())item{Text(if(choosingSource)bi("目录为空","Empty folder") else bi("本页没有子文件夹","No folders on this page"),color=MaterialTheme.colorScheme.onSurfaceVariant)}
                            if(!loaded&&note.isNotBlank())item{TextButton({note="";reload++}){Text(bi("重试","Retry"))}}
                        }
                    }
                    if(page>1||page*80<total)Row(verticalAlignment=Alignment.CenterVertically){
                        TextButton({page--},enabled=!busy&&page>1){Text("‹")};Text("$page")
                        TextButton({page++},enabled=!busy&&page*80<total){Text("›")}
                    }
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End){
                        TextButton(close,enabled=!busy){Text(bi("取消","Cancel"))}
                        if(choosingSource){
                            Button(enabled=loaded&&selection.isNotEmpty()&&!busy,onClick={batch=DriveBatch(dir,selection.toList())}){
                                Text(bi("下一步（${selection.size}）","Next (${selection.size})"))}
                        }else{
                            Button(enabled=dir.isNotBlank()&&loaded&&!busy&&(!transfer.toNas||sourceFolder!=null),onClick={work{
                                while(sentGroups<batches.size){
                                    sentTasks += submitDriveCopy(batches[sentGroups],dir,sourceFolder,call)
                                    sentGroups++
                                }
                                prefs.edit().putString(destKey,dir).apply();submitted(sentTasks)
                            }}){Text(if(transfer.toNas)bi("下载到这里","Download here") else bi("上传到这里","Upload here"))}
                        }
                    }
                }
            }
        }
        folderName?.let{value->
            AlertDialog(onDismissRequest={if(!busy)folderName=null},title={Text(bi("新建文件夹","New folder"))},text={Column{
                OutlinedTextField(value,{folderName=it},singleLine=true,enabled=!busy,label={Text(bi("文件夹名称","Folder name"))})
                if(note.isNotBlank())Text(note,style=MaterialTheme.typography.bodySmall)
            }},confirmButton={val name=value.trim();TextButton(enabled=!busy&&name.isNotEmpty()&&name!="."&&name!=".."&&'/' !in name&&'\\' !in name,
                onClick={work{call("mkdir",buildJsonObject{put("dir",dir);put("name",name)});folderName=null;dir+="/"+name}}){Text(bi("创建并进入","Create and open"))}},
                dismissButton={TextButton({folderName=null},enabled=!busy){Text(bi("取消","Cancel"))}})
        }
    }
}
