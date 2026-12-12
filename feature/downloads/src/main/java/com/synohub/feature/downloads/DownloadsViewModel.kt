package com.synohub.feature.downloads

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.synohub.core.dsm.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal data class BtUiState(val checking:Boolean=true,val worker:BtWorker?=null,val tasks:List<BtTask> = emptyList(),
    val error:String?=null,val notice:String?=null,val busy:Boolean=false)

class DownloadsViewModel(
    internal val repository:BtPackageRepository, private val center:OperationTaskCenter, private val account:String,
    private val installedState: suspend () -> String
):ViewModel() {
    private val state=MutableStateFlow(BtUiState())
    internal val uiState=state.asStateFlow()
    private val readLock=Mutex()
    init {
        center.bindRemoteControl("synohubbt:$account") { id, action ->
            repository.worker() // This action can be invoked from Transfers before the BT screen was opened.
            val receipt = when (action) {
                "delete_output" -> repository.remove(id, true)
                "discard" -> {
                    val current = repository.tasks().firstOrNull { it.id == id }
                    check(current == null || current.state != "completed") { bi("任务已完成，请重新查看", "Task has completed; reopen the queue") }
                    repository.remove(id, true)
                }
                "resume" -> repository.control(id, "resume")
                else -> error("Unsupported BT task action")
            }
            repository.awaitReceipt(receipt, requireAck=true)
        }
    }
    override fun onCleared() {
        center.removeRemoteControl("synohubbt:$account")
        super.onCleared()
    }
    private suspend fun readQueue(checkInventory:Boolean=false)=readLock.withLock {
        var worker:BtWorker?=null
        try {
            if(checkInventory) {
                val pkg = try { installedState() } catch(e:CancellationException){throw e}
                    catch(_:Exception){null} // A non-admin may have File Station access but not Package Center.
                if(pkg=="non_installed" || pkg=="stopped" || pkg=="start_failed" || pkg in setOf("broken","non_support","volume_unmounted","broken_by_other")) {
                    val message = when(pkg) {
                        "non_installed" -> bi("BT 后台未安装。请在下方直接安装。","BT service not installed. Install it below.")
                        "stopped" -> bi("BT 后台已停止。请在下方启动。","BT service stopped. Start it below.")
                        "start_failed" -> bi(
                            "BT 套件在 DSM 上启动失败（start_failed），不是时钟问题。请先点下方「更新」升级到 0.2.0-1（已改用 DSM 鉴权通道，不再受 /SynoHub 非管理员读写权限影响）或点「重试启动」。",
                            "SynoHub BT failed to start on DSM (start_failed). Tap Update below to upgrade to 0.2.0-1 (uses DSM CGI auth and works even when non-admins have write access on /SynoHub) or tap Retry Start."
                        )
                        else -> bi(
                            "BT 套件状态异常（$pkg），请到 DSM 套件中心检查存储卷或重新安装。",
                            "SynoHub BT is in an unhealthy DSM state ($pkg). Check its volume or reinstall in DSM Package Center."
                        )
                    }
                    state.update { it.copy(checking=false,worker=null,error=message) }
                    return@withLock
                }
            }
            worker=repository.worker()
            val rows=repository.tasks()
            rows.forEach{publishBtSnapshot(center,account,it)}
            center.pruneRemoteQueue("synohubbt:$account", rows.mapTo(mutableSetOf()) { it.id })
            state.update{it.copy(checking=false,worker=worker,tasks=rows,error=null)}
        } catch (e:CancellationException){throw e}
        catch(e:Exception){state.update{it.copy(checking=false,worker=worker,error=e.localizedMessage?:bi("读取失败","Read failed"))}}
    }
    fun refresh(){viewModelScope.launch{readQueue(true)}}
    suspend fun observeWhileVisible(){
        var first=true
        do { readQueue(first || state.value.worker==null); first=false; delay(if(state.value.worker==null) 12000L else 3500L) } while(currentCoroutineContext().isActive)
    }
    private suspend fun receive(id:String, addedTask:Boolean=false) {
        state.update{it.copy(notice=bi("已投递到 NAS，等待回执…","Submitted to NAS; awaiting receipt…"))}
        try {val outcome=repository.awaitReceipt(id,addedTask);state.update{it.copy(notice=outcome)}}
        catch(e:CancellationException){throw e}
        catch(e:Exception){state.update{it.copy(notice=e.localizedMessage)}}
        readQueue()
    }
    internal fun submitted(id:String){viewModelScope.launch { receive(id,addedTask=true) }}
    internal fun control(task:BtTask,action:String) = change { repository.control(task.id,action) }
    internal fun remove(task:BtTask,deleteFiles:Boolean) = change { repository.remove(task.id,deleteFiles) }
    private fun change(post:suspend () -> String){
        if(state.value.busy)return
        state.update{it.copy(busy=true)}
        viewModelScope.launch {
            try{receive(post())}
            catch(e:CancellationException){throw e}
            catch(e:Exception){state.update{it.copy(notice=e.localizedMessage)}}
            finally{state.update{it.copy(busy=false)}}
        }
    }
}
internal fun btStage(raw:String):String=when(raw){
    "queued"->bi("排队中","Queued");"metadata"->bi("获取种子元数据","Fetching metadata")
    "downloading"->bi("下载中","Downloading");"checking"->bi("校验中","Checking");"paused"->bi("已暂停","Paused")
    "publishing"->bi("整理已下载文件","Placing files");"completed"->bi("已完成","Completed");"failed"->bi("失败","Failed")
    else->bi("状态未确认","Unconfirmed")
}
internal fun publishBtSnapshot(center:OperationTaskCenter,account:String,task:BtTask){
    val status=when(task.state){
        "queued"->TransferStatus.QUEUED;"metadata","downloading","checking","publishing"->TransferStatus.RUNNING
        "completed"->TransferStatus.COMPLETED;"failed"->TransferStatus.FAILED;"paused"->TransferStatus.PAUSED
        else->TransferStatus.UNCONFIRMED
    }
    center.upsertRemote("synohubbt:$account:${task.id}",OperationSource.BT,task.name,
        btStage(task.state)+(if(task.error.isBlank()) "" else " · "+task.error),task.progress,task.bytes,task.total,status,
        downloadBytesPerSec = task.downRate, uploadBytesPerSec = task.upRate,
        canDeleteNasOutput = task.state == "completed",
        canResumeRemote = task.state == "paused", canDiscardRemote = task.state in setOf("failed", "paused"))
}
