package com.synohub.feature.photos

import com.synohub.core.dsm.DsmFormatters
import com.synohub.core.dsm.bi
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import okhttp3.Request
import java.io.IOException

internal data class ExactCopies(val hash: ContentHash, val photos: List<PhotoItem>)
internal data class DuplicateResult(val groups: List<ExactCopies>, val candidates: Int, val unreadable: Int)
internal suspend fun exactDuplicates(photos: List<PhotoItem>, digest: suspend (PhotoItem)->ContentHash,
                                     progress: (Int,Int)->Unit={ _,_ -> }): DuplicateResult {
    val candidates=photos.filter { !it.isVideo && it.filesize>0 }.distinctBy { it.space to it.id }
        .groupBy {it.filesize}.values.filter { it.size>1 }.flatten()
    val hashes=linkedMapOf<ContentHash,MutableList<PhotoItem>>()
    var unreadable=0; progress(0,candidates.size)
    candidates.forEachIndexed { i,item ->
        try {
            val actual=digest(item)
            if(actual.size==item.filesize) hashes.getOrPut(actual){mutableListOf()}+=item else unreadable++
        } catch(e:CancellationException){throw e} catch(e:IOException){unreadable++}
        progress(i+1,candidates.size)
    }
    return DuplicateResult(hashes.filterValues {it.size>1}.map {ExactCopies(it.key,it.value)},candidates.size,unreadable)
}
internal suspend fun PhotosRepository.originalHash(item:PhotoItem):ContentHash = withContext(Dispatchers.IO) {
    require(!item.receivedAlbum && item.albumId==null && !item.isVideo)
    val url=client.buildDirectUrl("${item.space.apiPrefix}.Download",2,"download",
        mapOf("unit_id" to "[${item.unitId ?: item.id}]"))
    val req=Request.Builder().url(url).get().build()
    val ctx=currentCoroutineContext()
    client.mediaCallFactory().newCall(req).execute().use { response ->
        val body=response.body ?: throw IOException("Empty original")
        val type=body.contentType()
        if(!response.isSuccessful || type?.type=="text" || type?.subtype=="json") throw IOException("Original is unavailable")
        body.byteStream().use {hashMedia(it){ctx.ensureActive()}}
    }
}
internal suspend fun verifyDeleteSelection(groups:List<ExactCopies>,selected:Set<Long>,digest:suspend(PhotoItem)->ContentHash,
                                           remove:suspend(PhotoItem)->Unit) {
    for (group in groups) {
        val chosen=group.photos.filter { it.id in selected }
        if(chosen.isEmpty()) continue
        val keeper=group.photos.firstOrNull { it.id !in selected } ?: error(bi("每组至少保留一张","Keep at least one photo per group"))
        check(digest(keeper)==group.hash){bi("保留的原图已变更；请重新扫描","The copy to keep has changed; scan again")}
        chosen.forEach {
            check(digest(it)==group.hash){bi("待处理原图已变更；请重新扫描","The selected original has changed; scan again")}
            remove(it)
        }
    }
}
@Composable
internal fun DuplicatePhotoDialog(host:PhotoBackupHost,onDismiss:()->Unit) {
    var space by remember{mutableStateOf(PhotoSpace.PERSONAL)}
    val scope=rememberCoroutineScope();var job by remember {mutableStateOf<Job?>(null)}
    var busy by remember {mutableStateOf(false)};var deleting by remember {mutableStateOf(false)}
    var result by remember {mutableStateOf<DuplicateResult?>(null)}
    var selected by remember {mutableStateOf(emptySet<Long>())}
    var message by remember {mutableStateOf("")};var confirm by remember {mutableStateOf(false)}
    val account=remember{host.photoBackupAccount()}
    fun checkAccount(){check(account!=null && account==host.photoBackupAccount()){bi("帐号已切换，请重新扫描","Account changed; scan again")}}
    fun scan() {
        busy=true;selected=emptySet();result=null;message=bi("列出照片…","Listing photos…")
        job=scope.launch {
            try {
                checkAccount(); val repo=PhotosRepository(host.photoBackupClient())
                val items=mutableListOf<PhotoItem>();val pageSize=100;var offset=0
                do { checkAccount();val page=repo.listItems(space,offset,pageSize,mediaFilter=TimelineMedia.PHOTO);items.addAll(page);offset+=page.size
                    message=bi("已列出 $offset 张","Listed $offset photos")
                } while(page.size==pageSize)
                result=exactDuplicates(items,{checkAccount();repo.originalHash(it)}){n,all->message=bi("核对原图：$n / $all","Checking originals: $n / $all")}
                message=bi("完全相同：${result!!.groups.size} 组；未能核对：${result!!.unreadable} 张。",
                    "Exact matches: ${result!!.groups.size} groups; ${result!!.unreadable} unreadable.")
            }catch(e:CancellationException){throw e}catch(e:Exception){message=e.localizedMessage.orEmpty()}finally{busy=false}
        }
    }
    AlertDialog(onDismissRequest={if(!deleting){job?.cancel();onDismiss()}},title={Text(bi("NAS 重复照片","Duplicate NAS photos"))},
        text={Column(verticalArrangement=Arrangement.spacedBy(7.dp)){
            Text(bi("先按文件大小初筛，再读取候选原图核对 SHA-256。会消耗网络流量，不查相似画面，不自动删除。",
                "Only same-size candidates are streamed and checked by SHA-256. Uses network data; no visual-similarity matching or automatic deletion."),style=MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement=Arrangement.spacedBy(5.dp)){PhotoSpace.entries.forEach { s->
                FilterChip(space==s,{space=s;result=null;selected=emptySet();message=""},{Text(if(s==PhotoSpace.PERSONAL)bi("个人","Personal") else bi("共享","Shared"))},enabled=!busy)
            }}
            if(message.isNotEmpty())Text(message,style=MaterialTheme.typography.bodySmall)
            LazyColumn(Modifier.fillMaxWidth().heightIn(max=300.dp)){
                items(result?.groups.orEmpty(),key={it.hash.sha}){g->
                    Text(DsmFormatters.formatBytes(g.hash.size)+" × "+g.photos.size,style=MaterialTheme.typography.titleSmall)
                    g.photos.forEach { p->
                        val checked=p.id in selected;val keepOne=g.photos.count{it.id !in selected}>1
                        Row(verticalAlignment=Alignment.CenterVertically){
                            Checkbox(checked,{yes->selected=if(yes) selected+p.id else selected-p.id},enabled=!busy&&(checked||keepOne))
                            Text(p.filename+"  #"+p.id+"\n"+p.dateGroupLabel(),style=MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            if(selected.isNotEmpty())OutlinedButton(onClick={confirm=true},enabled=!busy){Text(bi("处理选中的 ${selected.size} 张","Review ${selected.size} selected"))}
        }},confirmButton={TextButton(onClick=::scan,enabled=!busy){Text(bi("扫描原图","Scan originals"))}},
        dismissButton={TextButton(enabled=!deleting,onClick={job?.cancel();onDismiss()}){Text(if(busy) bi("取消扫描","Cancel") else bi("关闭","Close"))}})
    if(confirm) AlertDialog(onDismissRequest={confirm=false},title={Text(bi("从 NAS 删除选中的原图？","Delete the selected originals from the NAS?"))},
        text={Text(bi("将删除 ${selected.size} 张，并重新核验每组至少保留一份。不保证可恢复。","Delete ${selected.size} photos after verifying a matching copy remains in each group. Recovery is not guaranteed."))},
        dismissButton={TextButton(onClick={confirm=false}){Text(bi("取消","Cancel"))}},
        confirmButton={TextButton(onClick={
            confirm=false;busy=true;deleting=true
            job=scope.launch {
                var submitted=0
                try{checkAccount();val repo=PhotosRepository(host.photoBackupClient())
                    verifyDeleteSelection(result!!.groups,selected,{checkAccount();repo.originalHash(it)}) {
                        checkAccount();repo.deleteItems(space,listOf(it));submitted++
                    }
                    message=bi("已向 NAS 提交 $submitted 项，请重新扫描核实。","Submitted $submitted to the NAS; rescan to verify.")
                }catch(e:CancellationException){throw e}catch(e:Exception){message=bi("已提交 $submitted 项：","Submitted $submitted: ")+e.localizedMessage}
                finally {result=null;selected=emptySet();deleting=false;busy=false}
            }
        }) {Text(bi("确认删除","Delete"))}})
}
