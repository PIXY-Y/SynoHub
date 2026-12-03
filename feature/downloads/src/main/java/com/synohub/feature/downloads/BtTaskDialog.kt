package com.synohub.feature.downloads

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.synohub.core.dsm.bi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

data class IncomingTorrent(val uri: Uri, val name: String, val size: Long)

@Composable
internal fun BtTaskDialog(repo: BtPackageRepository, allShares: Boolean, onClose: () -> Unit, onSubmitted: (String) -> Unit,
    initial: IncomingTorrent? = null, defaultDownloads:String? = null, onDefaultChosen:(String)->Unit = {},
    onDefaultUnavailable:(String)->Unit = {},
    pickFolder:@Composable (String,Boolean,(String)->Unit,()->Unit)->Unit) {
    val resolver=LocalContext.current.contentResolver
    val scope=rememberCoroutineScope()
    var magnet by remember{mutableStateOf("")}
    var uri by remember{mutableStateOf(initial?.uri)}
    var name by remember{mutableStateOf(initial?.name.orEmpty())}
    var size by remember{mutableLongStateOf(initial?.size ?: -1L)}
    var directory by remember{mutableStateOf(defaultDownloads.orEmpty())}
    var selecting by remember{mutableStateOf(allShares && defaultDownloads.isNullOrBlank())}
    var busy by remember{mutableStateOf(false)}
    var error by remember{mutableStateOf("")}
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){u->
        if(u!=null){
            uri=null
            try {
                val pair=resolver.query(u,arrayOf(OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE),null,null,null)?.use{
                    check(it.moveToFirst());it.getString(0).orEmpty() to if(it.isNull(1))-1L else it.getLong(1)
                }?:error(bi("读不到种子文件","Cannot read torrent"))
                require(pair.first.endsWith(".torrent",true)&&pair.second<=MAX_TORRENT_BYTES){bi("请选择不超过 4 MiB 的 .torrent 文件","Choose a .torrent file up to 4 MiB")}
                name=pair.first;size=pair.second;uri=u;magnet="";error=""
            }catch(e:Exception){error=e.localizedMessage ?: "Error"}
        }
    }
    if(selecting){
        pickFolder(directory,allShares,{ selected ->
            if (defaultDownloads.isNullOrBlank()) onDefaultChosen(selected)
            directory=selected;error="";selecting=false
        },{selecting=false})
        return
    }
    AlertDialog(onDismissRequest={if(!busy)onClose()}, title={Text(bi("添加到 NAS 的 BT 队列","Add to NAS BT queue"))},
        text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text(bi("输入磁力链接，或选择种子文件。手机只发送元数据，文件由 NAS 下载到下方选择的位置。",
                "Paste a magnet or choose a torrent. The phone sends only metadata; the NAS downloads to the location below."))
            OutlinedTextField(magnet,{magnet=it;uri=null;error=""},enabled=!busy,label={Text(bi("磁力链接","Magnet link"))})
            OutlinedButton({picker.launch(arrayOf("*/*"))},enabled=!busy){Text(if(uri==null)bi("选择 .torrent 文件","Choose .torrent") else name)}
            Text(bi("保存位置", "Save to"), style=MaterialTheme.typography.labelLarge)
            OutlinedButton({selecting=true},enabled=!busy && allShares){
                Text(if (directory.isBlank()) bi("选择目录", "Choose folder") else "$directory · " + bi("更改本次位置", "Change for this task"))
            }
            if (directory.isBlank() && allShares) Text(bi("首次选择的文件夹将设为此账号的默认下载目录。", "The first folder you choose becomes this account’s default download folder."))
            if (!allShares) Text(bi("升级 BT 套件后可选择其他共享目录。", "Upgrade the BT package to choose another share."))
            if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
            if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
        }},confirmButton={Button({busy=true;scope.launch{
            try {val file=uri; val id=if(file==null)repo.addMagnet(magnet,directory,allShares) else repo.addTorrent(name,size,directory,allShares){
                resolver.openInputStream(file)?:error(bi("种子不可读","Cannot open torrent"))
            };onSubmitted(id)}
            catch(e:BtDestinationUnavailable){
                if (directory == defaultDownloads) onDefaultUnavailable(directory)
                directory="";error=e.message.orEmpty()
            }
            catch(e:CancellationException){throw e}
            catch(e:Exception){error=e.localizedMessage ?: "Error"}
            finally{busy=false}
        }},enabled=!busy&&allShares&&directory.isNotBlank()&&(uri!=null||validMagnet(magnet.trim()))){Text(bi("提交给 NAS","Submit to NAS"))}},
        dismissButton={TextButton(onClose,enabled=!busy){Text(bi("取消","Cancel"))}})
}
