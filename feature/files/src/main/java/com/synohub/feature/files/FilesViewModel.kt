package com.synohub.feature.files

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.synohub.core.dsm.DsmClient
import com.synohub.core.dsm.TransferManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class PickerMode(val label: String) {
    MOVE("移动"),
    COPY("复制")
}

data class PendingUploadConflict(
    val uri: Uri,
    val destPath: String,
    val fileName: String,
    val mime: String,
    val size: Long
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
    val selectedPaths: Set<String> = emptySet(),
    val pickerMode: PickerMode? = null,
    val pickerPath: String = "",
    val pickerFolders: List<NasFileItem> = emptyList(),
    val isPickerLoading: Boolean = false,
    val pendingUploadConflict: PendingUploadConflict? = null,
    val pendingCopyMoveConflict: PendingCopyMoveConflict? = null,
    val previewTextItem: NasFileItem? = null,
    val previewTextContent: String? = null,
    val isLoadingPreview: Boolean = false,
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

    init {
        loadPath("")
    }

    fun loadPath(path: String) {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(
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
                _uiState.value = _uiState.value.copy(items = list, isLoading = false)
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    error = e.message ?: "读取目录失败"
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
        if (current.isBlank()) return false
        val parent = current.substringBeforeLast('/', "")
        loadPath(if (parent.count { it == '/' } == 0) "" else parent)
        return true
    }

    fun refresh() {
        loadPath(_uiState.value.currentPath)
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
                    error = e.message ?: "读取目标目录失败"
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
                _uiState.value = _uiState.value.copy(error = e.message ?: "新建文件夹失败")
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
                    error = e.message ?: "${mode.label}失败"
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
                    error = e.message ?: "${conflict.mode.label}失败"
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
            message = "已${mode.label} ${paths.size} 项到 $destPath"
        )
        loadPath(refreshPath)
    }

    fun deleteSelected() {
        val paths = _uiState.value.selectedPaths.toList()
        if (paths.isEmpty()) return
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true, error = null)
            try {
                repository.deleteMultiple(paths)
                _uiState.value = _uiState.value.copy(
                    selectedPaths = emptySet(),
                    message = "已删除 ${paths.size} 项"
                )
                refresh()
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    error = e.message ?: "批量删除失败"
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
        _uiState.value = _uiState.value.copy(message = "已加入传输队列: ${item.name}")
    }

    fun downloadSelected(baseUrl: String) {
        val files = _uiState.value.items.filter { it.path in _uiState.value.selectedPaths && !it.isDir }
        if (files.isEmpty()) {
            _uiState.value = _uiState.value.copy(message = "请选择非文件夹文件进行下载")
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
            message = "已加入传输队列（共 ${files.size} 项）"
        )
    }

    fun search(query: String) {
        val trimmed = query.trim()
        val path = _uiState.value.currentPath
        if (trimmed.isEmpty() || path.isBlank()) {
            loadPath(path)
            return
        }
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(
                searchQuery = trimmed,
                isSearching = true,
                isLoading = true,
                error = null
            )
            try {
                val results = repository.search(path, trimmed)
                _uiState.value = _uiState.value.copy(items = results, isLoading = false)
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    error = e.message ?: "搜索失败"
                )
            }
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
                _uiState.value = _uiState.value.copy(error = e.message ?: "新建文件夹失败")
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
                _uiState.value = _uiState.value.copy(error = e.message ?: "重命名失败")
            }
        }
    }

    fun deleteItem(item: NasFileItem) {
        viewModelScope.launch {
            try {
                repository.delete(item.path)
                refresh()
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(error = e.message ?: "删除失败")
            }
        }
    }

    fun uploadUri(context: Context, uri: Uri) {
        val destPath = _uiState.value.currentPath
        if (destPath.isBlank()) {
            _uiState.value = _uiState.value.copy(error = "请先进入一个共享文件夹再上传")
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
        val hasCollision = _uiState.value.items.any { it.name.equals(fileName, ignoreCase = true) }
        if (hasCollision) {
            _uiState.value = _uiState.value.copy(
                pendingUploadConflict = PendingUploadConflict(
                    uri = uri,
                    destPath = destPath,
                    fileName = fileName,
                    mime = mime,
                    size = size
                )
            )
            return
        }
        enqueueUploadInternal(context, uri, destPath, fileName, mime, size, overwrite = false)
    }

    fun resolveUploadConflict(context: Context, overwrite: Boolean) {
        val conflict = _uiState.value.pendingUploadConflict ?: return
        _uiState.value = _uiState.value.copy(pendingUploadConflict = null)
        val finalName = if (overwrite) {
            conflict.fileName
        } else {
            val existingNames = _uiState.value.items.map { it.name.lowercase() }.toSet()
            uniqueFileName(conflict.fileName, existingNames)
        }
        enqueueUploadInternal(
            context = context,
            uri = conflict.uri,
            destPath = conflict.destPath,
            fileName = finalName,
            mime = conflict.mime,
            size = conflict.size,
            overwrite = overwrite
        )
    }

    fun dismissUploadConflict() {
        _uiState.value = _uiState.value.copy(pendingUploadConflict = null)
    }

    private fun enqueueUploadInternal(
        context: Context,
        uri: Uri,
        destPath: String,
        fileName: String,
        mime: String,
        size: Long,
        overwrite: Boolean
    ) {
        val appContext = context.applicationContext
        transferManager.enqueueUpload(
            destFolderPath = destPath,
            fileName = fileName,
            mimeType = mime,
            contentLength = size,
            overwrite = overwrite,
            openStream = { appContext.contentResolver.openInputStream(uri) ?: error("无法读取选中的文件") },
            onCompleted = {
                if (_uiState.value.currentPath == destPath) {
                    loadPath(destPath)
                }
            }
        )
        _uiState.value = _uiState.value.copy(message = "已加入上传队列: $fileName")
    }

    private fun uniqueFileName(original: String, existingLower: Set<String>): String {
        val dot = original.lastIndexOf('.')
        val base = if (dot > 0) original.substring(0, dot) else original
        val ext = if (dot > 0) original.substring(dot) else ""
        var idx = 1
        while (true) {
            val candidate = "$base ($idx)$ext"
            if (candidate.lowercase() !in existingLower) return candidate
            idx++
        }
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
                    error = e.message ?: "读取文件预览失败"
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
