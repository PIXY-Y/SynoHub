package com.synohub.feature.files

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.synohub.core.dsm.DsmClient
import com.synohub.core.dsm.TransferManager
import com.synohub.core.dsm.bi
import com.synohub.core.dsm.ensureSafFolderPath
import com.synohub.core.dsm.formatTreeUriDisplayName
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class PickerMode(private val zh: String, private val en: String) {
    MOVE("移动", "Move"),
    COPY("复制", "Copy"),
    UPLOAD_DEST("上传", "Upload");
    val label get() = bi(zh, en)
}

internal fun sanitizeUploadSegment(raw: String): String {
    val clean = raw.substringAfterLast('/').substringAfterLast('\\')
        .filter { it.code >= 32 && it.code != 127 }
        .trim()
    return if (clean.isEmpty() || clean == "." || clean == "..") "" else clean
}

internal fun sanitizeUploadRelativePath(raw: String): List<String> =
    raw.split('/', '\\')
        .map { sanitizeUploadSegment(it) }
        .filter { it.isNotEmpty() }

internal fun joinNasFolderPath(basePath: String, segments: List<String>): String {
    val cleanBase = "/" + basePath.trim('/')
    if (cleanBase == "/") return ""
    val cleanSegs = segments.flatMap { sanitizeUploadRelativePath(it) }
    return if (cleanSegs.isEmpty()) cleanBase else "$cleanBase/${cleanSegs.joinToString("/")}"
}

internal fun resolveUploadDestination(overridePath: String?, currentPath: String): String =
    overridePath?.trim()?.takeIf { it.isNotBlank() } ?: currentPath.trim()

private data class LocalTreeFile(
    val uri: Uri,
    val name: String,
    val mimeType: String,
    val size: Long,
    val relativeFolders: List<String>
)

private data class LocalTreeScan(
    val rootFolderName: String,
    val files: List<LocalTreeFile>,
    val emptyFolders: List<List<String>>
)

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
    val archiveName: String? = null,
    val archiveProgress: Float? = null,
    val archiveDetail: String = "",
    val deleteBusy: Boolean = false,
    val isPreparingFolderDownload: Boolean = false,
    val isPreparingFolderUpload: Boolean = false,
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
    private val _recycleEvents = MutableSharedFlow<Int>(extraBufferCapacity = 8)
    val recycleEvents: SharedFlow<Int> = _recycleEvents.asSharedFlow()
    val dsmClient: DsmClient get() = repository.client

    private var listingJob: kotlinx.coroutines.Job? = null

    init {
        loadPath("")
        val account = repository.client.sessionManager.gatewayAccountScope()
        viewModelScope.launch {
            val username = repository.client.sessionManager.packageWizardAccount.first()
            repository.client.libraryFileChanges.collect { change ->
                if (change.account != account || change.account != repository.client.sessionManager.gatewayAccountScope()) return@collect
                if (!change.restored) {
                    forgetRemoved(change.paths, username)
                    return@collect
                }
                val state = _uiState.value
                if (!showsRestoredPath(state.currentPath, state.isSearching, change.paths, username)) return@collect
                if (state.isSearching) search(state.searchQuery, keepView = true)
                else listPath(state.currentPath, keepView = true)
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

    internal fun selectPaths(paths: Set<String>) {
        val state = _uiState.value
        val selection = state.selectedPaths + paths
        if (selection != state.selectedPaths) _uiState.value = state.copy(selectedPaths = selection)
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
        if (mode == PickerMode.UPLOAD_DEST) {
            closeFolderPicker()
            return
        }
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
        val recycle = FileRecycleClient(dsmClient, owner, origin)
        if (recycleReady != (owner to origin)) {
            recycle.verifyReady()
            recycleReady = owner to origin
        }
        val result = recycle.trash(paths) { forgetRemoved(it) }
        val moved = result.moved.size
        val remaining = result.remaining.size
        if (moved > 0) _recycleEvents.tryEmit(moved)
        if (remaining == 0) null
        else bi("$remaining 项未移入回收站", "$remaining item(s) not moved to Recycle Bin") +
            result.firstError?.let { "：$it" }.orEmpty()
    }

    fun deleteFiles(paths: List<String>) = removeFiles(paths) {
        val owner = dsmClient.sessionManager.gatewayAccountScope()
        repository.deleteMultiple(paths)
        forgetRemoved(paths.toSet())
        dsmClient.notifyLibraryFilesChanged(owner, paths.toSet())
        bi("已删除 ${paths.size} 项","Deleted ${paths.size} items")
    }

    private fun forgetRemoved(removed: Set<String>, username: String = "") {
        if (removed.isEmpty()) return
        val normalized = removed.map { filePathForAccount(it, username) }.toSet()
        fun removedPath(raw: String): Boolean {
            val path = filePathForAccount(raw, username)
            return path in normalized || normalized.any { path.startsWith("$it/") }
        }
        val state = _uiState.value
        _uiState.value = state.copy(items = state.items.filterNot { removedPath(it.path) },
            selectedPaths = state.selectedPaths.filterNot(::removedPath).toSet())
    }

    private fun removeFiles(paths: List<String>, action: suspend () -> String?) {
        if (_uiState.value.deleteBusy || paths.isEmpty() || paths.any { it.trim('/').indexOf('/') < 0 }) return
        _uiState.value = _uiState.value.copy(deleteBusy = true, error = null, message = null)
        viewModelScope.launch {
            try {
                val result = action()
                if (result != null) {
                    _uiState.value = _uiState.value.copy(message = result)
                }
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
        val destFilePath = "${parent.trimEnd('/')}/$filename"
        val center = transferManager.operations
        val op = center.begin(com.synohub.core.dsm.OperationSource.ARCHIVE, filename, com.synohub.core.dsm.bi("正在提交到群晖", "Submitting to NAS"))
        _uiState.value = state.copy(
            archiveBusy = true,
            archiveName = filename,
            archiveProgress = null,
            archiveDetail = "",
            error = null,
            message = null
        )
        viewModelScope.launch {
            var submitted = false
            try {
                val task = repository.startArchive(state.selectedPaths.toList(), parent, stem, format, password)
                submitted = true
                val compressing = com.synohub.core.dsm.bi("群晖后台压缩中", "Compressing on NAS")
                center.report(op, compressing)
                if (_uiState.value.currentPath == parent && _uiState.value.selectedPaths == state.selectedPaths) clearSelection()
                repository.awaitArchiveProgress(task, destFilePath) { update ->
                    val stage = listOfNotNull(compressing, update.currentFile).joinToString(" · ")
                    center.report(op, stage, update.progress, update.doneBytes, update.totalBytes)
                    val pctText = update.progress?.let { "${(it * 100).toInt().coerceIn(0, 100)}%" }
                    val bytesText = when {
                        update.doneBytes != null && update.totalBytes != null ->
                            "${com.synohub.core.dsm.DsmFormatters.formatBytes(update.doneBytes)} / ${com.synohub.core.dsm.DsmFormatters.formatBytes(update.totalBytes)}"
                        update.doneBytes != null && update.doneBytes > 0L ->
                            com.synohub.core.dsm.bi("已生成 ${com.synohub.core.dsm.DsmFormatters.formatBytes(update.doneBytes)}", "${com.synohub.core.dsm.DsmFormatters.formatBytes(update.doneBytes)} written")
                        else -> null
                    }
                    val detail = listOfNotNull(pctText, bytesText, update.currentFile).joinToString(" · ")
                    _uiState.value = _uiState.value.copy(
                        archiveProgress = update.progress,
                        archiveDetail = detail
                    )
                }
                center.complete(op, com.synohub.core.dsm.bi("已创建", "Created") + " " + filename)
                _uiState.value = _uiState.value.copy(message = bi("已创建 $filename", "Created $filename"))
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
                _uiState.value = _uiState.value.copy(
                    archiveBusy = false,
                    archiveName = null,
                    archiveProgress = null,
                    archiveDetail = ""
                )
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
            selectedPaths = emptySet()
        )
    }

    fun downloadItemsToTree(
        context: Context,
        items: List<NasFileItem>,
        baseUrl: String,
        treeUri: Uri
    ) {
        if (items.isEmpty()) return
        val appContext = context.applicationContext ?: context
        runCatching {
            appContext.contentResolver.takePersistableUriPermission(
                treeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        }
        val displayRoot = formatTreeUriDisplayName(treeUri)
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(
                selectedPaths = emptySet(),
                isPreparingFolderDownload = true,
                error = null,
                message = bi("正在扫描文件夹内容…", "Scanning folder contents…")
            )
            try {
                val plan = repository.collectFilesForDownload(items)
                withContext(Dispatchers.IO) {
                    for (emptySub in plan.emptyFolders) {
                        ensureSafFolderPath(appContext, treeUri, emptySub)
                    }
                }
                plan.files.forEach { planned ->
                    transferManager.enqueueDownload(
                        fileName = planned.item.name,
                        url = repository.buildDownloadUrl(planned.item.path, baseUrl),
                        expectedSize = planned.item.sizeBytes,
                        subfolder = planned.relativeSubfolder,
                        targetTreeUri = treeUri,
                        targetDisplayRoot = displayRoot
                    )
                }
                val msg = when {
                    plan.files.isEmpty() && plan.emptyFolders.isNotEmpty() -> bi(
                        "已在 $displayRoot 创建空文件夹",
                        "Created empty folder(s) in $displayRoot"
                    )
                    plan.files.isEmpty() -> bi("所选目录没有可下载的文件", "No files found in the selected folder")
                    plan.skippedFolders > 0 -> bi(
                        "已跳过 ${plan.skippedFolders} 个无权限子目录",
                        "Skipped ${plan.skippedFolders} restricted folder(s)"
                    )
                    else -> null
                }
                _uiState.value = _uiState.value.copy(
                    isPreparingFolderDownload = false,
                    message = msg
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isPreparingFolderDownload = false,
                    error = e.message ?: bi("读取文件夹内容失败", "Could not read folder contents")
                )
            }
        }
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
                if (_uiState.value.currentPath == parent) refresh()
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(error = e.message ?: bi("新建文件夹失败", "Could not create the folder"))
            }
        }
    }

    internal suspend fun shareCreationVolumes(): List<ShareVolume> = dsmClient.writableShareVolumes()

    internal fun createShare(name: String, volume: ShareVolume) {
        viewModelScope.launch {
            try {
                dsmClient.createFileStationShare(name.trim(), volume)
                if (_uiState.value.currentPath.isBlank()) refresh()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                _uiState.value = _uiState.value.copy(error = e.localizedMessage ?: bi("新建共享文件夹失败", "Could not create the shared folder"))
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

    fun uploadUri(context: Context, uri: Uri, targetDestPath: String? = null) {
        uploadUris(context, listOf(uri), targetDestPath)
    }

    fun uploadUris(context: Context, uris: List<Uri>, targetDestPath: String? = null) {
        if (uris.isEmpty()) return
        val destPath = resolveUploadDestination(targetDestPath, _uiState.value.currentPath)
        if (destPath.isBlank()) {
            _uiState.value = _uiState.value.copy(error = bi("请先选择要上传到的 NAS 文件夹", "Choose a destination NAS folder before uploading"))
            return
        }
        val resolver = context.contentResolver
        val appContext = context.applicationContext
        uris.forEach { uri ->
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
            try {
                resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: SecurityException) {
                // Some document providers only grant access for the current session.
            }
            transferManager.enqueueUpload(
                destFolderPath = destPath,
                fileName = fileName,
                mimeType = mime,
                contentLength = size,
                sourceUri = uri,
                openStream = { appContext.contentResolver.openInputStream(uri) ?: error(bi("无法读取选中的文件", "Could not read the selected file")) }
            )
        }
    }

    fun uploadTreeUri(context: Context, treeUri: Uri, targetDestPath: String? = null) {
        val destBase = resolveUploadDestination(targetDestPath, _uiState.value.currentPath)
        if (destBase.isBlank()) {
            _uiState.value = _uiState.value.copy(error = bi("请先选择要上传到的 NAS 文件夹", "Choose a destination NAS folder before uploading"))
            return
        }
        val appContext = context.applicationContext ?: context
        runCatching {
            appContext.contentResolver.takePersistableUriPermission(treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isPreparingFolderUpload = true, error = null)
            try {
                val scan = withContext(Dispatchers.IO) { scanLocalDocumentTree(appContext, treeUri) }
                val rootSegment = sanitizeUploadSegment(scan.rootFolderName).ifEmpty { "upload_${System.currentTimeMillis()}" }
                val createdFolders = mutableSetOf<String>()
                repository.ensureFolderPath(destBase, listOf(rootSegment), createdFolders)
                for (emptySub in scan.emptyFolders) {
                    repository.ensureFolderPath(destBase, listOf(rootSegment) + emptySub, createdFolders)
                }
                val folderPathByRel = mutableMapOf<List<String>, String>()
                scan.files.forEach { file ->
                    val nasFolder = folderPathByRel.getOrPut(file.relativeFolders) {
                        repository.ensureFolderPath(destBase, listOf(rootSegment) + file.relativeFolders, createdFolders)
                    }
                    val docUri = file.uri
                    transferManager.enqueueUpload(
                        destFolderPath = nasFolder,
                        fileName = file.name,
                        mimeType = file.mimeType,
                        contentLength = file.size,
                        sourceUri = docUri,
                        openStream = { appContext.contentResolver.openInputStream(docUri) ?: error(bi("无法读取选中的文件", "Could not read the selected file")) }
                    )
                }
                if (_uiState.value.currentPath == destBase) {
                    refresh()
                }
                val emptyMsg = if (scan.files.isEmpty()) {
                    bi("已在 $destBase 创建空文件夹「$rootSegment」", "Created empty folder \"$rootSegment\" in $destBase")
                } else null
                _uiState.value = _uiState.value.copy(isPreparingFolderUpload = false, message = emptyMsg)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isPreparingFolderUpload = false,
                    error = e.message ?: bi("读取或创建上传文件夹失败", "Could not prepare folder upload")
                )
            }
        }
    }

    private fun scanLocalDocumentTree(context: Context, treeUri: Uri): LocalTreeScan {
        val resolver = context.contentResolver
        val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val rootUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocId)
        val rootNameRaw = resolver.query(
            rootUri,
            arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null,
            null,
            null
        )?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null
        } ?: treeDocId.substringAfterLast(':', "folder").substringAfterLast('/', "folder")
        val rootName = sanitizeUploadSegment(rootNameRaw).ifEmpty { "folder_${System.currentTimeMillis()}" }

        val collectedFiles = mutableListOf<LocalTreeFile>()
        val emptyDirs = mutableListOf<List<String>>()
        val visitedIds = mutableSetOf(treeDocId)

        fun walk(parentDocId: String, relFolders: List<String>, depth: Int) {
            if (depth > 32) return
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE
            )
            val subDirs = mutableListOf<Pair<String, String>>()
            var hasAnyChild = false
            resolver.query(childrenUri, projection, null, null, null)?.use { c ->
                val idIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val sizeIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                while (c.moveToNext()) {
                    val childId = if (idIdx >= 0 && !c.isNull(idIdx)) c.getString(idIdx) else continue
                    val rawName = if (nameIdx >= 0 && !c.isNull(nameIdx)) c.getString(nameIdx) else continue
                    val name = sanitizeUploadSegment(rawName)
                    if (name.isEmpty()) continue
                    val mime = (if (mimeIdx >= 0 && !c.isNull(mimeIdx)) c.getString(mimeIdx) else null)
                        ?: "application/octet-stream"
                    hasAnyChild = true
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        if (visitedIds.add(childId)) {
                            subDirs += childId to name
                        }
                    } else {
                        val size = if (sizeIdx >= 0 && !c.isNull(sizeIdx)) c.getLong(sizeIdx) else -1L
                        val childDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId)
                        collectedFiles += LocalTreeFile(
                            uri = childDocUri,
                            name = name,
                            mimeType = mime,
                            size = size,
                            relativeFolders = relFolders
                        )
                    }
                }
            }
            if (!hasAnyChild && relFolders.isNotEmpty()) {
                emptyDirs += relFolders
            }
            for ((dirId, dirName) in subDirs) {
                walk(dirId, relFolders + dirName, depth + 1)
            }
        }

        walk(treeDocId, emptyList(), 0)
        return LocalTreeScan(rootFolderName = rootName, files = collectedFiles, emptyFolders = emptyDirs)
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
