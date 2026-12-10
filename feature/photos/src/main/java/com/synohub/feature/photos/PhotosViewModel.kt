package com.synohub.feature.photos

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.synohub.core.dsm.DsmException
import com.synohub.core.dsm.TransferManager
import com.synohub.core.dsm.intVal
import com.synohub.feature.files.FileRecycleClient
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.FileNotFoundException
import java.io.InputStream

import com.synohub.core.dsm.bi

enum class PhotosTab(val label: String, val labelEn: String) {
    TIMELINE("时间轴", "Timeline"),
    FOLDERS("文件夹", "Folders"),
    ALBUMS("相册", "Albums"),
    DISCOVERY("分类", "Explore"),
    SHARING("分享", "Sharing"),
    FAVORITES("收藏夹", "Favorites");

    fun displayLabel(): String = bi(label, labelEn)
}

internal data class PickedMedia(val name: String, val mime: String, val size: Long,
                                val capturedOn: java.time.YearMonth? = null,
                                val sourceUri: Uri? = null, val open: () -> InputStream)

data class PhotosUiState(
    val space: PhotoSpace = PhotoSpace.PERSONAL,
    val uploadRevision: Long = 0,
    val removedFilePaths: PhotoPathChanges = PhotoPathChanges(),
    val tab: PhotosTab = PhotosTab.TIMELINE,
    val mediaFilter: TimelineMedia = TimelineMedia.ALL,
    val filters: PhotoFilters = PhotoFilters(),
    val anchor: TimelineDay? = null,
    val timelineDays: List<TimelineDay> = emptyList(),
    val isAvailable: Boolean = true,
    val isLoading: Boolean = true,
    val isLoadingMore: Boolean = false,
    val hasMore: Boolean = true,
    val pagingError: String? = null,
    val items: List<PhotoItem> = emptyList(),
    val albums: List<PhotoAlbum> = emptyList(),
    val selectedAlbum: PhotoAlbum? = null,
    val selectedKeys: Set<String> = emptySet(),
    val message: String? = null,
    val error: String? = null
) {
    val isSelectionMode: Boolean get() = selectedKeys.isNotEmpty()
    val selectedPhotos: List<PhotoItem> get() = items.filter { it.viewerIdentity() in selectedKeys }
    val selectedIds: Set<Long> get() = selectedPhotos.map(PhotoItem::id).toSet()
}

class PhotosViewModel(
    internal val repository: PhotosRepository,
    private val transferManager: TransferManager,
    private val recycleEnabled: () -> Boolean = { false }
) : ViewModel() {

    private val _uiState = MutableStateFlow(PhotosUiState())
    val uiState: StateFlow<PhotosUiState> = _uiState.asStateFlow()
    internal val favoriteRevision = MutableStateFlow(0)

    private var loadJob: Job? = null
    private var timelineIndexJob: Job? = null
    private var uploadIndexRefresh: Job? = null
    private var loadGeneration: Long = 0L
    private var nextPhotoOffset = 0
    private var fileIndexRefresh: Job? = null

    init {
        reload()
        val account = repository.client.sessionManager.gatewayAccountScope()
        viewModelScope.launch {
            val username = repository.client.sessionManager.packageWizardAccount.first()
            repository.client.libraryFileChanges.collect { change ->
                if (change.account != account || repository.client.sessionManager.gatewayAccountScope() != account) return@collect
                val paths = change.paths.mapNotNull { photoLibraryPath(it, username) }.toSet()
                if (paths.isEmpty()) return@collect
                val previous = _uiState.value.removedFilePaths
                val hidden = previous.changed(paths, change.restored)
                if (change.restored && hidden == previous) return@collect
                _uiState.value = _uiState.value.copy(removedFilePaths = hidden)
                refreshAfterFileChange()
                fileIndexRefresh?.cancel()
                fileIndexRefresh = launch {
                    // Older Photos versions may omit the folder field. Give the NAS index time
                    // to catch up. A timer or an incomplete page is never proof that a path was recreated.
                    for (wait in listOf(3000L, 12000L)) {
                        delay(wait)
                        val state = _uiState.value
                        val stillIndexed = state.items.any { hidden.hides(it) ||
                            it.folder == null && paths.any { p -> p.startsWith(it.space.uploadFolder + "/") } }
                        if (change.restored || stillIndexed || state.tab == PhotosTab.FOLDERS || state.tab == PhotosTab.ALBUMS)
                            refreshAfterFileChange()
                    }
                }
            }
        }
    }

    internal suspend fun reconcileIndexedFiles(items: List<PhotoItem>) {
        val mask = _uiState.value.removedFilePaths
        if (mask.isEmpty()) return
        val candidates = items.filter(mask::hides).mapNotNull(PhotoItem::ownFilePath).toSet()
        val found = repository.existingIndexedFiles(candidates)
        if (found.isNotEmpty() && _uiState.value.removedFilePaths === mask)
            _uiState.value = _uiState.value.copy(removedFilePaths = mask.changed(found, restored = true))
    }

    private fun refreshAfterFileChange() {
        _uiState.value = _uiState.value.copy(uploadRevision = _uiState.value.uploadRevision + 1)
        favoriteRevision.value++
        reload()
    }

    private fun invalidateLoads() {
        loadGeneration++
        loadJob?.cancel()
        loadJob = null
        timelineIndexJob?.cancel()
        timelineIndexJob = null
    }

    fun uploadMedia(resolver: ContentResolver, destination: PhotoSpace, uris: List<Uri>, folder: String? = null) {
        viewModelScope.launch {
            val media = try {
                withContext(Dispatchers.IO) {
                    uris.map { uri ->
                        val columns = arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
                        val (name, size) = resolver.query(uri, columns, null, null, null)?.use { row ->
                            if (!row.moveToFirst() || row.isNull(0)) null
                            else row.getString(0) to if (row.isNull(1)) -1L else row.getLong(1)
                        } ?: throw FileNotFoundException(bi("无法读取选中的媒体文件", "Could not read the selected media file"))
                        val mime = resolver.getType(uri) ?: "application/octet-stream"
                        val capturedOn = if (folder == null) captureMonth(resolver, uri, mime) else null
                        try {
                            resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        } catch (_: SecurityException) {
                            // Providers that return transient grants can still be read by the queue now.
                        }
                        PickedMedia(name, mime, size, capturedOn, uri) {
                            resolver.openInputStream(uri) ?: throw FileNotFoundException(name)
                        }
                    }
                }
            } catch (e: FileNotFoundException) {
                _uiState.value = _uiState.value.copy(error = e.message)
                return@launch
            } catch (e: SecurityException) {
                _uiState.value = _uiState.value.copy(error = bi("所选媒体的读取授权已失效，请重新选择", "Read access to the selected media has expired. Select it again."))
                return@launch
            }
            enqueueMedia(destination, media, folder)
        }
    }

    internal fun enqueueMedia(destination: PhotoSpace, media: List<PickedMedia>, folder: String? = null) {
        val now = java.time.YearMonth.now()
        for (item in media) {
            val target = manualUploadDestination(destination, folder, item.capturedOn, now)
            transferManager.enqueueUpload(target, item.name, item.mime, item.size,
                source = com.synohub.core.dsm.OperationSource.PHOTOS, sourceUri = item.sourceUri, openStream = item.open,
                onCompleted = { storedName -> onManualUploadConfirmed(destination, storedName) })
        }
        _uiState.value = _uiState.value.copy(
            message = if (folder != null) bi("${media.size} 项已加入传输队列 → $folder", "Queued ${media.size} items → $folder")
            else bi("${media.size} 项已加入队列，将按年/月传到 ${destination.defaultManualUploadFolder}",
                "Queued ${media.size} items for ${destination.defaultManualUploadFolder}, grouped by year/month")
        )
    }

    // File Station confirms storage before Photos finishes indexing. Refresh the visible
    // space immediately; coalesce the delayed index checks for a multi-file upload.
    private fun onManualUploadConfirmed(destination: PhotoSpace, filename: String) {
        if (_uiState.value.space != destination) return
        viewModelScope.launch {
            if (_uiState.value.space != destination) return@launch
            uploadIndexRefresh?.cancel()
            fun refreshVisible() {
                _uiState.value = _uiState.value.copy(uploadRevision = _uiState.value.uploadRevision + 1)
                if (_uiState.value.tab == PhotosTab.TIMELINE) reload()
            }
            refreshVisible()
            uploadIndexRefresh = launch indexCheck@{
                // Indexing is NAS-side and asynchronous. Stop as soon as the file appears;
                // a picture with older EXIF time need not be on the timeline's first page.
                for (wait in listOf(1500L, 3500L, 7000L)) {
                    delay(wait)
                    val state = _uiState.value
                    if (state.space != destination || state.tab !in listOf(PhotosTab.FOLDERS, PhotosTab.TIMELINE)) return@indexCheck
                    if (state.tab == PhotosTab.TIMELINE && state.items.any { it.filename == filename }) return@indexCheck
                    val indexed = try {
                        repository.libraryMedia(destination, null, filename, 0).any { it.filename == filename }
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        false
                    }
                    if (indexed || wait == 7000L) {
                        if (_uiState.value.space == destination) refreshVisible()
                        return@indexCheck
                    }
                }
            }
        }
    }

    fun selectSpace(space: PhotoSpace) {
        if (_uiState.value.space == space) return
        uploadIndexRefresh?.cancel()
        invalidateLoads()
        _uiState.value = _uiState.value.copy(
            space = space,
            filters = PhotoFilters(),
            anchor = null,
            timelineDays = emptyList(),
            selectedAlbum = null,
            selectedKeys = emptySet(),
            items = emptyList(),
            albums = emptyList(),
            hasMore = true,
            error = null
        )
        reload()
    }

    fun selectTab(tab: PhotosTab) {
        if (_uiState.value.tab == tab && _uiState.value.selectedAlbum == null) return
        invalidateLoads()
        _uiState.value = _uiState.value.copy(
            tab = tab,
            anchor = null, timelineDays = emptyList(), items = emptyList(), albums = emptyList(),
            selectedAlbum = null,
            selectedKeys = emptySet(),
            error = null
        )
        reload()
    }

    fun openAlbum(album: PhotoAlbum) {
        invalidateLoads()
        _uiState.value = _uiState.value.copy(selectedAlbum = album, anchor = null, selectedKeys = emptySet(), items = emptyList())
        loadTimeline(reset = true)
    }

    fun selectMedia(media: TimelineMedia) {
        if (media == _uiState.value.mediaFilter) return
        _uiState.value = _uiState.value.copy(mediaFilter = media, anchor = null, timelineDays = emptyList(), items = emptyList(), selectedKeys = emptySet())
        reload()
    }

    fun jumpTo(day: TimelineDay?) {
        _uiState.value = _uiState.value.copy(anchor = day, items = emptyList(), selectedKeys = emptySet())
        reload()
    }

    fun selectFilters(filters: PhotoFilters) {
        _uiState.value = _uiState.value.copy(filters = filters, anchor = null, timelineDays = emptyList(), items = emptyList(), selectedKeys = emptySet())
        reload()
    }

    fun closeAlbum() {
        invalidateLoads()
        _uiState.value = _uiState.value.copy(selectedAlbum = null, selectedKeys = emptySet(), items = emptyList())
        reload()
    }

    fun toggleSelect(item: PhotoItem) {
        val id = item.viewerIdentity()
        val current = _uiState.value.selectedKeys
        val next = if (id in current) current - id else current + id
        _uiState.value = _uiState.value.copy(selectedKeys = next)
    }

    internal fun applyDragSelection(ids: Set<String>) {
        _uiState.value = _uiState.value.copy(selectedKeys = ids)
    }

    fun enterSelectionMode() {
        val first = _uiState.value.items.firstOrNull() ?: return
        _uiState.value = _uiState.value.copy(selectedKeys = setOf(first.viewerIdentity()))
    }

    fun selectAll() {
        val allIds = _uiState.value.items.map(PhotoItem::viewerIdentity).toSet()
        _uiState.value = _uiState.value.copy(selectedKeys = allIds)
    }

    fun clearSelection() {
        _uiState.value = _uiState.value.copy(selectedKeys = emptySet())
    }

    fun ensureAlbumsLoaded() {
        if (_uiState.value.albums.isNotEmpty()) return
        viewModelScope.launch {
            runCatching { repository.listAlbums() }
                .onSuccess { albums ->
                    _uiState.value = _uiState.value.copy(albums = albums)
                }
        }
    }

    fun createAlbum(name: String, addSelected: Boolean = false) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        val state = _uiState.value
        val selectedItems = if (addSelected) {
            state.selectedPhotos
        } else {
            emptyList()
        }
        viewModelScope.launch {
            try {
                repository.createAlbum(trimmed, selectedItems)
                val updatedAlbums = runCatching { repository.listAlbums() }.getOrNull()
                _uiState.value = _uiState.value.copy(
                    albums = updatedAlbums ?: _uiState.value.albums,
                    selectedKeys = if (addSelected) emptySet() else _uiState.value.selectedKeys,
                    message = if (selectedItems.isNotEmpty()) {
                        bi("已创建相册「$trimmed」并加入 ${selectedItems.size} 项", "Created “$trimmed” and added ${selectedItems.size} items")
                    } else {
                        bi("已创建相册「$trimmed」", "Created “$trimmed”")
                    }
                )
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(error = e.message ?: bi("创建相册失败", "Could not create album"))
            }
        }
    }

    fun addSelectedToAlbum(album: PhotoAlbum) {
        val state = _uiState.value
        val selectedItems = state.selectedPhotos
        if (selectedItems.isEmpty()) return
        viewModelScope.launch {
            try {
                check(album.type == "normal") { bi("条件相册由 NAS 自动收录照片", "The NAS automatically adds items to conditional albums") }
                repository.addItemsToAlbum(album.id, selectedItems)
                _uiState.value = _uiState.value.copy(
                    selectedKeys = emptySet(),
                    message = bi("已将 ${selectedItems.size} 项加入「${album.name}」", "Added ${selectedItems.size} items to “${album.name}”")
                )
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(error = e.message ?: bi("加入相册失败", "Could not add items to album"))
            }
        }
    }

    internal fun manageAlbum(action: AlbumAction) {
        val albumId = _uiState.value.selectedAlbum?.id
        viewModelScope.launch {
            try {
                repository.changeAlbum(action)
                if (_uiState.value.selectedAlbum?.id == albumId) {
                    clearSelection()
                    reload()
                }
                _uiState.value = _uiState.value.copy(message = when (action) {
                    is AlbumAction.Cover -> bi("已设置相册封面", "Album cover set")
                    is AlbumAction.RemoveMembers -> bi("已从相册移出，原件保留", "Removed items from the album. Originals kept.")
                    is AlbumAction.Delete -> bi("已删除相册，原件保留", "Album deleted. Originals kept.")
                    is AlbumAction.Rename -> bi("已更新相册名称", "Album name updated")
                })
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { _uiState.value = _uiState.value.copy(error = e.message ?: bi("更新相册失败", "Could not update album")) }
        }
    }

    fun downloadItem(item: PhotoItem, baseUrl: String) {
        transferManager.enqueueDownload(
            fileName = item.filename.ifBlank { "photo_${item.id}" },
            url = repository.downloadUrl(item, baseUrl),
            expectedSize = item.filesize,
            subfolder = "SynoHub/Photos", source = com.synohub.core.dsm.OperationSource.PHOTOS
        )
        _uiState.value = _uiState.value.copy(message = bi("已加入传输队列: ${item.filename}", "Added to transfers: ${item.filename}"))
    }

    fun downloadSelected(baseUrl: String) {
        val selected = _uiState.value.selectedPhotos
        if (selected.isEmpty()) return
        selected.forEach { item ->
            transferManager.enqueueDownload(
                fileName = item.filename.ifBlank { "photo_${item.id}" },
                url = repository.downloadUrl(item, baseUrl),
                expectedSize = item.filesize,
                subfolder = "SynoHub/Photos", source = com.synohub.core.dsm.OperationSource.PHOTOS
            )
        }
        _uiState.value = _uiState.value.copy(
            selectedKeys = emptySet(),
            message = bi("已加入传输队列（共 ${selected.size} 项）", "Added ${selected.size} items to transfers")
        )
    }

    internal fun usesRecycleBin(): Boolean = recycleEnabled()

    internal suspend fun deleteOriginalPhotos(items: List<PhotoItem>) {
        val selected = items.distinctBy(PhotoItem::viewerIdentity)
        require(selected.isNotEmpty() && selected.all(PhotoItem::canManageOriginal))
        val acknowledged = mutableListOf<PhotoItem>()
        val recycledPaths = mutableSetOf<String>()
        val recycle = usesRecycleBin()
        try {
            if (recycle) {
                val client = repository.client
                val owner = checkNotNull(client.sessionManager.gatewayAccountScope())
                val bin = FileRecycleClient(client, owner, client.activeBaseUrl())
                bin.verifyReady()
                val paths = selected.map { it to repository.photoRecyclePath(it) }
                val result = bin.trash(paths.map { it.second }.distinct()) { moved ->
                    recycledPaths += moved
                    acknowledged += paths.filter { it.second in moved }.map { it.first }
                }
                check(result.remaining.isEmpty()) {
                    result.firstError ?: bi("有照片未移入回收站，原文件已保留。", "Some photos were not recycled. Their originals were kept.")
                }
            } else {
                for ((space, group) in selected.groupBy(PhotoItem::space)) {
                    repository.deleteItems(space, group.map { it.copy(albumId = null) })
                    acknowledged += group
                }
            }
        } finally {
            if (acknowledged.isNotEmpty()) {
                val current = _uiState.value
                val paths = if (recycle) recycledPaths else acknowledged.mapNotNull(PhotoItem::ownFilePath).toSet()
                val removed = acknowledged.map(PhotoItem::viewerIdentity).toSet()
                val remaining = current.items.filterNot { it.viewerIdentity() in removed }
                _uiState.value = current.copy(
                    items = remaining,
                    selectedKeys = current.selectedKeys - removed,
                    removedFilePaths = current.removedFilePaths.changed(paths, restored = false),
                    message = if (recycle) bi("已移入回收站 ${acknowledged.size} 项", "Moved ${acknowledged.size} items to the recycle bin")
                        else bi("已删除 ${acknowledged.size} 项", "Deleted ${acknowledged.size} items")
                )
                refreshAfterFileChange()
            }
        }
    }

    internal suspend fun finishPhotoTransfer(taskId: Long): Boolean {
        return try {
            val task = repository.libraryFinishedTask(taskId)
            val failed = task.intVal("error")
            val skipped = task.intVal("skip")
            val message = when {
                failed > 0 -> bi("有 $failed 项未处理，请查看目标目录", "$failed items failed. Check the destination.")
                skipped > 0 -> bi("有 $skipped 项同名，已跳过", "$skipped items with the same name were skipped.")
                else -> bi("操作完成", "Operation completed")
            }
            _uiState.value = _uiState.value.copy(message = message)
            refreshAfterFileChange()
            failed == 0 && skipped == 0
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            _uiState.value = _uiState.value.copy(error = e.message ?: bi("照片操作失败", "Photo operation failed"))
            false
        }
    }

    fun reload() {
        invalidateLoads()
        val state = _uiState.value
        val available = if (state.tab == PhotosTab.ALBUMS) repository.client.isApiAvailable("SYNO.Foto.Browse.Album")
            else repository.isPhotosAvailable(state.space)
        if (!available) {
            _uiState.value = state.copy(isAvailable = false, isLoading = false, items = emptyList(), albums = emptyList())
            return
        }
        _uiState.value = state.copy(isAvailable = true)
        if (state.tab == PhotosTab.TIMELINE || state.selectedAlbum != null) {
            loadTimeline(reset = true)
            if (state.tab == PhotosTab.TIMELINE && state.selectedAlbum == null) {
                refreshTimelineIndex()
            }
        } else if (state.tab == PhotosTab.ALBUMS) {
            loadAlbums()
        } else {
            _uiState.value = _uiState.value.copy(isLoading = false, isLoadingMore = false)
        }
    }

    private fun refreshTimelineIndex() {
        timelineIndexJob?.cancel()
        val state = _uiState.value
        val requestGen = loadGeneration
        val requestSpace = state.space
        val requestMedia = state.mediaFilter
        val requestFilters = state.filters
        timelineIndexJob = viewModelScope.launch {
            try {
                val days = repository.timelineDays(requestSpace, requestMedia, requestFilters)
                val cur = _uiState.value
                if (requestGen == loadGeneration &&
                    cur.space == requestSpace &&
                    cur.tab == PhotosTab.TIMELINE &&
                    cur.selectedAlbum == null &&
                    cur.mediaFilter == requestMedia &&
                    cur.filters == requestFilters
                ) {
                    _uiState.value = cur.copy(timelineDays = days)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                // Keep loaded-item dates if timeline summary endpoint is temporarily unavailable.
            }
        }
    }

    fun loadMore(retry: Boolean = false) {
        val state = _uiState.value
        if (state.isLoading || state.isLoadingMore || !state.hasMore) return
        if ((state.pagingError != null) != retry) return
        loadTimeline(reset = false)
    }

    private fun isSameRequestContext(
        requestGen: Long,
        requestSpace: PhotoSpace,
        requestTab: PhotosTab,
        requestAlbumId: Long?
    ): Boolean {
        val cur = _uiState.value
        return requestGen == loadGeneration &&
            cur.space == requestSpace &&
            cur.tab == requestTab &&
            cur.selectedAlbum?.id == requestAlbumId
    }

    private fun loadTimeline(reset: Boolean) {
        if (reset) {
            loadJob?.cancel()
        }
        val state = _uiState.value
        val requestGen = loadGeneration
        val requestSpace = state.space
        val requestTab = state.tab
        val requestAlbumId = state.selectedAlbum?.id
        val offset = if (reset) state.anchor?.offset ?: 0 else nextPhotoOffset
        _uiState.value = state.copy(
            isLoading = reset,
            isLoadingMore = !reset,
            error = if (reset) null else state.error,
            pagingError = null
        )
        loadJob = viewModelScope.launch {
            try {
                val page = repository.listItems(
                    space = requestSpace,
                    offset = offset,
                    limit = PAGE_SIZE,
                    albumId = requestAlbumId,
                    mediaFilter = state.mediaFilter, filters = state.filters
                )
                if (!isSameRequestContext(requestGen, requestSpace, requestTab, requestAlbumId)) {
                    return@launch
                }
                reconcileIndexedFiles(page)
                if (!isSameRequestContext(requestGen, requestSpace, requestTab, requestAlbumId)) return@launch
                val latest = _uiState.value
                val existing = if (reset) emptyList() else latest.items
                val merged = (existing + page).distinctBy(PhotoItem::viewerIdentity)
                nextPhotoOffset = offset + page.size
                _uiState.value = latest.copy(
                    isLoading = false,
                    isLoadingMore = false,
                    items = merged,
                    hasMore = page.size >= PAGE_SIZE && merged.size > existing.size
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!isSameRequestContext(requestGen, requestSpace, requestTab, requestAlbumId)) {
                    return@launch
                }
                val friendlyError = if (e is DsmException && e.code == 801 && requestSpace == PhotoSpace.SHARED) {
                    bi("群晖 Photos 尚未开启「共享空间」，请先在群晖 Photos 网页端设置中启用共享空间", "Shared Space is disabled. Enable it in the Synology Photos web app first.")
                } else {
                    e.message ?: bi("加载照片失败", "Could not load photos")
                }
                val latest = _uiState.value
                _uiState.value = latest.copy(
                    isLoading = false,
                    isLoadingMore = false,
                    items = if (reset) emptyList() else latest.items,
                    hasMore = if (e is DsmException && e.code == 801) false else latest.hasMore,
                    error = if (reset) friendlyError else latest.error,
                    pagingError = if (reset) null else friendlyError
                )
            }
        }
    }

    private fun loadAlbums() {
        loadJob?.cancel()
        val state = _uiState.value
        val requestGen = loadGeneration
        val requestSpace = state.space
        val requestTab = state.tab
        val requestAlbumId = state.selectedAlbum?.id
        loadJob = viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true, error = null)
            try {
                val albums = repository.listAlbums()
                if (!isSameRequestContext(requestGen, requestSpace, requestTab, requestAlbumId)) {
                    return@launch
                }
                _uiState.value = _uiState.value.copy(isLoading = false, albums = albums)
            } catch (e: Exception) {
                if (!isSameRequestContext(requestGen, requestSpace, requestTab, requestAlbumId)) {
                    return@launch
                }
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    error = e.message ?: bi("加载相册失败", "Could not load albums")
                )
            }
        }
    }

    fun thumbUrl(item: PhotoItem, large: Boolean, baseUrl: String): String =
        repository.itemThumbnailUrl(item, large, baseUrl)

    fun thumbnailModel(item: PhotoItem, large: Boolean, baseUrl: String): Any? =
        repository.thumbnailModel(item, large, baseUrl)

    fun albumCoverUrl(album: PhotoAlbum, baseUrl: String): String? {
        if (album.itemCount <= 0 && album.coverUnitId == null) return null
        return repository.thumbnailUrl(PhotoSpace.PERSONAL, album.coverUnitId ?: album.id, album.coverCacheKey.orEmpty(), "sm", baseUrl,
            albumId = album.id, type = if (album.coverUnitId == null) "album" else "unit")
    }

    fun originalUrl(item: PhotoItem, baseUrl: String): String = repository.downloadUrl(item, baseUrl)

    fun consumeMessage() {
        _uiState.value = _uiState.value.copy(message = null, error = null)
    }

    companion object {
        private const val PAGE_SIZE = 60
    }
}
