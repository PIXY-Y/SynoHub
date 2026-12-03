package com.synohub.feature.files

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.synohub.core.dsm.DsmClient
import com.synohub.core.dsm.TransferManager
import com.synohub.core.dsm.bi
import kotlinx.serialization.json.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class PickerMode(private val zh: String, private val en: String) {
    MOVE("移动", "Move"),
    COPY("复制", "Copy");
    val label get() = bi(zh, en)
}

data class PendingCopyMoveConflict(
    val mode: PickerMode,
    val paths: List<String>,
    val destPath: String,
    val conflictingNames: List<String>
)

data class FilesUiState(
    val currentPath: String = "",
    val items: List<NasFileItem> = emptyList(),
    val isLoading: Boolean = true,
    val isGridView: Boolean = false,
    val searchQuery: String = "",
    val isSearching: Boolean = false,
    val searchedFolders: Int = 0,
    val skippedFolders: Int = 0,
    val selectedPaths: Set<String> = emptySet(),
    val pickerMode: PickerMode? = null,
    val pickerPath: String = "",
    val pickerFolders: List<NasFileItem> = emptyList(),
    val isPickerLoading: Boolean = false,
    val pendingCopyMoveConflict: PendingCopyMoveConflict? = null,
    val previewTextItem: NasFileItem? = null,
    val previewTextContent: String? = null,
    val isLoadingPreview: Boolean = false,
    val archiveBusy: Boolean = false,
    val deleteBusy: Boolean = false,
    val message: String? = null,
    val error: String? = null
) {
    val isSelectionMode: Boolean get() = selectedPaths.isNotEmpty()
}

class FilesViewModel(
    private val repository: FileStationRepository,
    private val transferManager: TransferManager
) : ViewModel() {

    private val _uiState = MutableStateFlow(FilesUiState())
    val uiState: StateFlow<FilesUiState> = _uiState.asStateFlow()
    val dsmClient: DsmClient get() = repository.client

    private var listingJob: kotlinx.coroutines.Job? = null

    init {
        loadPath("")
        val account = repository.client.sessionManager.gatewayAccountScope()
        viewModelScope.launch {
            transferManager.confirmedUploads.collect { upload ->
                if (upload.account != account || upload.account != repository.client.sessionManager.gatewayAccountScope()) return@collect
                val state = _uiState.value
                val folder = upload.directory.trimEnd('/')
                val current = state.currentPath.trimEnd('/')
                if (state.isSearching && (folder == current || folder.startsWith("$current/"))) {
                    search(state.searchQuery, keepView = true)
                } else if (!state.isSearching && folder == current) {
                    listPath(state.currentPath, keepView = true)
                }
            }
        }
    }

    fun loadPath(path: String) = listPath(path, keepView = false)

    private fun listPath(path: String, keepView: Boolean) {
        listingJob?.cancel()
        listingJob = viewModelScope.launch {
            if (!keepView) _uiState.value = _uiState.value.copy(
                currentPath = path,
                isLoading = true,
                isSearching = false,
                searchQuery = "",
                selectedPaths = emptySet(),
                error = null
            )
            try {
                val list = if (path.isBlank()) {
                    repository.listShares()
                } else {
                    repository.listFolder(path)
                }
                _uiState.value = _uiState.value.copy(items = list, isLoading = false, error = null)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    error = e.message ?: bi("读取目录失败", "Could not read the folder")
                )
            }
        }
    }

    fun toggleViewMode() {
        _uiState.value = _uiState.value.copy(isGridView = !_uiState.value.isGridView)
    }

    fun navigateUp(): Boolean {
        if (_uiState.value.isSelectionMode) {
            clearSelection()
            return true
        }
        val current = _uiState.value.currentPath
        if (_uiState.value.isSearching) { loadPath(current); return true }
        if (current.isBlank()) return false
        val parent = current.substringBeforeLast('/', "")
        loadPath(if (parent.count { it == '/' } == 0) "" else parent)
        return true
    }

    fun refresh() {
        val st = _uiState.value
        if (st.isSearching) search(st.searchQuery) else loadPath(st.currentPath)
    }

    fun toggleSelection(path: String) {
        val current = _uiState.value.selectedPaths
        val next = if (path in current) current - path else current + path
        _uiState.value = _uiState.value.copy(selectedPaths = next)
    }

    fun selectSingleAndOpenPicker(path: String, mode: PickerMode) {
        _uiState.value = _uiState.value.copy(selectedPaths = setOf(path))
        openFolderPicker(mode)
    }

    fun selectAll() {
        val allSelectable = _uiState.value.items
            .filter { it.path.count { ch -> ch == '/' } > 1 }
            .map { it.path }
            .toSet()
        _uiState.value = _uiState.value.copy(selectedPaths = allSelectable)
    }

    fun enterSelectionMode() {
        val first = _uiState.value.items.firstOrNull { it.path.count { ch -> ch == '/' } > 1 } ?: return
        _uiState.value = _uiState.value.copy(selectedPaths = setOf(first.path))
    }

    fun clearSelection() {
        _uiState.value = _uiState.value.copy(selectedPaths = emptySet())
    }

    fun openFolderPicker(mode: PickerMode) {
        val startPath = _uiState.value.currentPath
        _uiState.value = _uiState.value.copy(pickerMode = mode)
        loadPickerPath(startPath)
    }

    fun closeFolderPicker() {
        _uiState.value = _uiState.value.copy(pickerMode = null, pickerFolders = emptyList())
    }

    fun loadPickerPath(path: String) {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(
                pickerPath = path,
                isPickerLoading = true
            )
            try {
                val list = if (path.isBlank()) {
                    repository.listShares()
                } else {
                    repository.listFolder(path).filter { it.isDir }
                }
                _uiState.value = _uiState.value.copy(
                    pickerFolders = list,
                    isPickerLoading = false
                )
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isPickerLoading = false,
                    error = e.message ?: bi("读取目标目录失败", "Could not read the destination")
                )
            }
        }
    }

    fun navigatePickerUp() {
        val current = _uiState.value.pickerPath
        if (current.isBlank()) return
        val parent = current.substringBeforeLast('/', "")
        loadPickerPath(if (parent.count { it == '/' } == 0) "" else parent)
    }

    fun createFolderInPicker(name: String) {
        val parent = _uiState.value.pickerPath
        if (parent.isBlank() || name.isBlank()) return
        viewModelScope.launch {
            try {
                repository.createFolder(parent, name.trim())
                loadPickerPath(parent)
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(error = e.message ?: bi("新建文件夹失败", "Could not create the folder"))
            }
        }
    }

    fun confirmCopyOrMove() {
        val state = _uiState.value
        val mode = state.pickerMode ?: return
        val destPath = state.pickerPath
        val paths = state.selectedPaths.toList()
        if (destPath.isBlank() || paths.isEmpty()) return

        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(
                pickerMode = null,
                isLoading = true,
                error = null
            )
            try {
                val destNames = repository.listFolder(destPath).map { it.name.lowercase() }.toSet()
                val collisions = paths.map { it.substringAfterLast('/') }
                    .filter { it.lowercase() in destNames }
                if (collisions.isNotEmpty()) {
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        pendingCopyMoveConflict = PendingCopyMoveConflict(
                            mode = mode,
                            paths = paths,
                            destPath = destPath,
                            conflictingNames = collisions
                        )
                    )
                    return@launch
                }
                executeCopyOrMove(mode, paths, destPath, overwrite = false, refreshPath = state.currentPath)
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    error = e.message ?: bi("${mode.label}失败", "${mode.label} failed")
                )
            }
        }
    }

    fun resolveCopyMoveConflict(overwrite: Boolean) {
        val conflict = _uiState.value.pendingCopyMoveConflict ?: return
        val refreshPath = _uiState.value.currentPath
        _uiState.value = _uiState.value.copy(
            pendingCopyMoveConflict = null,
            isLoading = true,
            error = null
        )
        viewModelScope.launch {
            try {
                executeCopyOrMove(
                    mode = conflict.mode,
                    paths = conflict.paths,
                    destPath = conflict.destPath,
                    overwrite = overwrite,
                    refreshPath = refreshPath
                )
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    error = e.message ?: bi("${conflict.mode.label}失败", "${conflict.mode.label} failed")
                )
            }
        }
    }

    fun dismissCopyMoveConflict() {
        _uiState.value = _uiState.value.copy(pendingCopyMoveConflict = null)
    }

    private suspend fun executeCopyOrMove(
        mode: PickerMode,
        paths: List<String>,
        destPath: String,
        overwrite: Boolean,
        refreshPath: String
    ) {
        repository.copyOrMove(
            paths = paths,
            destFolderPath = destPath,
            removeSrc = mode == PickerMode.MOVE,
            overwrite = overwrite
        )
        _uiState.value = _uiState.value.copy(
            selectedPaths = emptySet(),
            message = bi("已${mode.label} ${paths.size} 项到 $destPath", "${mode.label} complete: ${paths.size} items → $destPath")
        )
        loadPath(refreshPath)
    }

    private var recycleReady: Pair<String, String>? = null

    fun recycleFiles(paths: List<String>, origin: String, owner: String) = removeFiles(paths) {
        val api = NasDriveControl(dsmClient, owner, origin, PackageControlEndpoint.RECYCLE)
        if (recycleReady != (owner to origin)) {
            check(api.call("list").jsonObject["central_storage"]?.jsonPrimitive?.booleanOrNull == true) {
                bi("请在工作台安装或更新回收站套件。","Install or update the recycle package in Workspace.")
            }
            recycleReady = owner to origin
        }
        var moved = 0
        var reason: String? = null
        for (batch in paths.chunked(150)) {
            val rows = api.call("trash", buildJsonObject { put("paths", JsonArray(batch.map(::JsonPrimitive))) })
                .jsonObject.getValue("items").jsonArray.map { it.jsonObject }
            val done = batch.toSet() - remainingRecyclePaths(batch, rows).toSet()
            forgetRemoved(done)
            dsmClient.notifyLibraryFilesChanged(owner, done)
            moved += done.size
            if (reason == null) reason = rows.firstOrNull { it["ok"]?.jsonPrimitive?.booleanOrNull != true }
                ?.get("error")?.jsonPrimitive?.contentOrNull
        }
        val remaining = paths.size - moved
        if (remaining == 0) bi("已移入回收站 $moved 项","Moved $moved items to the recycle bin")
        else bi("已移入 $moved 项，$remaining 项未移入","Moved $moved items; $remaining not moved") +
            reason?.let { "：$it" }.orEmpty()
    }

    fun deleteFiles(paths: List<String>) = removeFiles(paths) {
        val owner = dsmClient.sessionManager.gatewayAccountScope()
        repository.deleteMultiple(paths)
        forgetRemoved(paths.toSet())
        dsmClient.notifyLibraryFilesChanged(owner, paths.toSet())
        bi("已删除 ${paths.size} 项","Deleted ${paths.size} items")
    }

    private fun forgetRemoved(removed: Set<String>) {
        if (removed.isEmpty()) return
        fun removedPath(path: String) = path in removed || removed.any { path.startsWith("$it/") }
        val state = _uiState.value
        _uiState.value = state.copy(items = state.items.filterNot { removedPath(it.path) },
            selectedPaths = state.selectedPaths.filterNot(::removedPath).toSet())
    }

    private fun removeFiles(paths: List<String>, action: suspend () -> String) {
        if (_uiState.value.deleteBusy || paths.isEmpty() || paths.any { it.trim('/').indexOf('/') < 0 }) return
        _uiState.value = _uiState.value.copy(deleteBusy = true, error = null, message = null)
        viewModelScope.launch {
            try {
                val result = action()
                _uiState.value = _uiState.value.copy(message = result)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { _uiState.value = _uiState.value.copy(error = e.message ?: bi("删除失败","Delete failed")) }
            finally { _uiState.value = _uiState.value.copy(deleteBusy = false) }
        }
    }

    internal fun archiveSelected(stem: String, format: ArchiveFormat, password: String) {
        val state = _uiState.value
        if (state.archiveBusy || state.currentPath.isBlank() || state.selectedPaths.isEmpty()) return
        val parent = state.currentPath
        val filename = archiveName(stem, format) ?: return
        val center = transferManager.operations
        val op = center.begin(com.synohub.core.dsm.OperationSource.ARCHIVE, filename, com.synohub.core.dsm.bi("正在提交到群晖", "Submitting to NAS"))
        _uiState.value = state.copy(archiveBusy = true, error = null, message = null)
        viewModelScope.launch {
            var submitted = false
            try {
                val task = repository.startArchive(state.selectedPaths.toList(), parent, stem, format, password)
                submitted = true
                val compressing = com.synohub.core.dsm.bi("群晖后台压缩中", "Compressing on NAS")
                center.report(op, compressing)
                if (_uiState.value.currentPath == parent && _uiState.value.selectedPaths == state.selectedPaths) clearSelection()
                repository.awaitArchive(task) { progress -> center.report(op, compressing, progress) }
                center.complete(op, com.synohub.core.dsm.bi("已创建", "Created") + " " + filename)
                _uiState.value = _uiState.value.copy(message = bi("已创建 ${archiveName(stem, format)}", "Created ${archiveName(stem, format)}"))
                if (_uiState.value.currentPath == parent && !_uiState.value.isSelectionMode) refresh()
            } catch (e: CancellationException) {
                if (submitted) center.unconfirmed(op, com.synohub.core.dsm.bi("已停止查询，请在群晖查看任务结果", "Monitoring stopped; check the NAS for the result"))
                else center.unconfirmed(op, com.synohub.core.dsm.bi("提交中断，结果未确认", "Submission interrupted; outcome unknown"))
                throw e
            } catch (e: Exception) {
                val pollingInterrupted = submitted && (e is java.io.IOException || e is com.synohub.core.dsm.DsmException && e.code !in 1300..1301)
                val reason = if (pollingInterrupted) bi("已提交到群晖，进度查询中断；请查看 File Station 后台任务", "Submitted to DSM. Progress updates stopped; check File Station background tasks.") else e.message ?: bi("创建压缩包失败", "Could not create the archive")
                if (pollingInterrupted) center.unconfirmed(op, reason) else center.fail(op, reason)
                _uiState.value = _uiState.value.copy(error = reason)
            } finally {
                _uiState.value = _uiState.value.copy(archiveBusy = false)
            }
        }
    }

    fun downloadItem(item: NasFileItem, baseUrl: String) {
        if (item.isDir) return
        transferManager.enqueueDownload(
            fileName = item.name,
            url = repository.buildDownloadUrl(item.path, baseUrl),
            expectedSize = item.sizeBytes,
            subfolder = "SynoHub"
        )
        _uiState.value = _uiState.value.copy(message = bi("已加入传输队列: ${item.name}", "Queued: ${item.name}"))
    }

    fun downloadSelected(baseUrl: String) {
        val files = _uiState.value.items.filter { it.path in _uiState.value.selectedPaths && !it.isDir }
        if (files.isEmpty()) {
            _uiState.value = _uiState.value.copy(message = bi("请选择非文件夹文件进行下载", "Select files rather than folders to download"))
            return
        }
        files.forEach { file ->
            transferManager.enqueueDownload(
                fileName = file.name,
                url = repository.buildDownloadUrl(file.path, baseUrl),
                expectedSize = file.sizeBytes,
                subfolder = "SynoHub"
            )
        }
        _uiState.value = _uiState.value.copy(
            selectedPaths = emptySet(),
            message = bi("已加入传输队列（共 ${files.size} 项）", "${files.size} items queued")
        )
    }

    fun search(query: String) = search(query, keepView = false)

    private fun search(query: String, keepView: Boolean) {
        val term = query.trim()
        val path = _uiState.value.currentPath
        if (term.isEmpty()) { loadPath(path); return }
        listingJob?.cancel()
        listingJob = viewModelScope.launch {
            if (!keepView) _uiState.value = _uiState.value.copy(searchQuery=term,isSearching=true,isLoading=true,searchedFolders=0,skippedFolders=0,
                items=emptyList(),selectedPaths=emptySet(),error=null)
            try {
                val results=repository.search(path,term) { hits,folders,skipped ->
                    val state = _uiState.value
                    _uiState.value = state.copy(items=if (keepView) state.items else hits,searchedFolders=folders,skippedFolders=skipped)
                }
                _uiState.value = _uiState.value.copy(items=results,isLoading=false,error=null)
            } catch(e:kotlinx.coroutines.CancellationException) {throw e}
            catch(e:Exception) {_uiState.value=_uiState.value.copy(isLoading=false,error=e.localizedMessage?:bi("搜索失败", "Search failed"))}
        }
    }

    fun createFolder(name: String) {
        val parent = _uiState.value.currentPath
        if (parent.isBlank() || name.isBlank()) return
        viewModelScope.launch {
            try {
                repository.createFolder(parent, name.trim())
                loadPath(parent)
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(error = e.message ?: bi("新建文件夹失败", "Could not create the folder"))
            }
        }
    }

    fun renameItem(item: NasFileItem, newName: String) {
        if (newName.isBlank()) return
        viewModelScope.launch {
            try {
                repository.rename(item.path, newName.trim())
                refresh()
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(error = e.message ?: bi("重命名失败", "Rename failed"))
            }
        }
    }

    fun uploadUri(context: Context, uri: Uri) {
        val destPath = _uiState.value.currentPath
        if (destPath.isBlank()) {
            _uiState.value = _uiState.value.copy(error = bi("请先进入一个共享文件夹再上传", "Open a shared folder before uploading"))
            return
        }
        val resolver = context.contentResolver
        var fileName = "upload_${System.currentTimeMillis()}"
        var size = -1L
        resolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIdx >= 0 && !cursor.isNull(nameIdx)) fileName = cursor.getString(nameIdx) ?: fileName
                if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) size = cursor.getLong(sizeIdx)
            }
        }
        if (size <= 0L) {
            size = runCatching {
                resolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
            }.getOrDefault(-1L)
        }
        val mime = resolver.getType(uri) ?: "application/octet-stream"
        val appContext = context.applicationContext
        transferManager.enqueueUpload(
            destFolderPath = destPath,
            fileName = fileName,
            mimeType = mime,
            contentLength = size,
            openStream = { appContext.contentResolver.openInputStream(uri) ?: error(bi("无法读取选中的文件", "Could not read the selected file")) }
        )
        _uiState.value = _uiState.value.copy(message = bi("已加入上传队列: $fileName", "Upload queued: $fileName"))
    }

    fun streamUrl(item: NasFileItem, baseUrl: String): String = repository.buildStreamUrl(item.path, baseUrl)

    fun thumbnailModel(item: NasFileItem, size: String, baseUrl: String): Any? =
        repository.thumbnailModel(item, size, baseUrl)

    fun openTextPreview(item: NasFileItem) {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(
                previewTextItem = item,
                previewTextContent = null,
                isLoadingPreview = true
            )
            try {
                val text = repository.readTextPreview(item)
                _uiState.value = _uiState.value.copy(
                    previewTextContent = text,
                    isLoadingPreview = false
                )
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    previewTextItem = null,
                    isLoadingPreview = false,
                    error = e.message ?: bi("读取文件预览失败", "Could not load the file preview")
                )
            }
        }
    }

    fun closeTextPreview() {
        _uiState.value = _uiState.value.copy(
            previewTextItem = null,
            previewTextContent = null,
            isLoadingPreview = false
        )
    }

    fun consumeMessage() {
        _uiState.value = _uiState.value.copy(message = null, error = null)
    }
}
