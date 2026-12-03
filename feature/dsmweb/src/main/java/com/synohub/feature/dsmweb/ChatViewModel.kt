package com.synohub.feature.dsmweb

import com.synohub.core.dsm.bi
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.synohub.core.dsm.TransferManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

data class ChatUiState(
    val isLoadingChannels: Boolean = true,
    val isLoadingPosts: Boolean = false,
    val isSending: Boolean = false,
    val isUpdatingAvatar: Boolean = false,
    val currentUser: ChatUser? = null,
    val usersById: Map<Long, ChatUser> = emptyMap(),
    val channels: List<ChatChannel> = emptyList(),
    val selectedChannel: ChatChannel? = null,
    val posts: List<ChatPost> = emptyList(),
    val searchQuery: String = "",
    val errorMessage: String? = null,
    val infoMessage: String? = null
)

class ChatViewModel(
    private val repository: ChatRepository,
    private val transferManager: TransferManager
) : ViewModel() {

    private val _uiState = MutableStateFlow(ChatUiState())
    val uiState: StateFlow<ChatUiState> = _uiState.asStateFlow()

    private var pollingJob: Job? = null
    private var channelRefreshJob: Job? = null
    // An initiated (especially empty) conversation can be returned before it appears in Channel.list.
    private val newlyInitiated = mutableMapOf<Long, ChatChannel>()

    init {
        refreshChannels()
    }

    fun refreshChannels() = refreshChannels(afterLeave = null)

    private fun refreshChannels(afterLeave: ChatChannel?) {
        if (!repository.isChatAvailable()) {
            _uiState.value = _uiState.value.copy(isLoadingChannels = false)
            return
        }
        channelRefreshJob?.cancel()
        channelRefreshJob = viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoadingChannels = true, errorMessage = null)
            try {
                repository.ensureChatLogin()
                val me = runCatching { repository.getCurrentUser() }.getOrNull()
                val users = runCatching { repository.listUsers() }.getOrElse { emptyList() }
                val usersMap = users.associateBy { it.userId }.let { map ->
                    if (me != null) map + (me.userId to me) else map
                }
                val joined = repository.listChannels()
                val old = _uiState.value
                joined.forEach { newlyInitiated.remove(it.channelId) }
                val channels = newlyInitiated.values + joined.filter { !it.isHidden || it.channelId == old.selectedChannel?.channelId }
                val selected = channels.find { it.channelId == old.selectedChannel?.channelId }
                if (old.selectedChannel != null && selected == null) {
                    pollingJob?.cancel()
                    pollingJob = null
                }
                _uiState.value = old.copy(
                    isLoadingChannels = false,
                    currentUser = me ?: old.currentUser,
                    usersById = usersMap,
                    channels = channels,
                    selectedChannel = selected,
                    posts = if (selected == null) emptyList() else old.posts,
                    isLoadingPosts = selected != null && old.isLoadingPosts,
                    infoMessage = if (afterLeave != null && channels.none { it.channelId == afterLeave.channelId })
                        bi("已退出频道「${displayChannelName(afterLeave)}」", "Left “${displayChannelName(afterLeave)}”") else old.infoMessage
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isLoadingChannels = false,
                    errorMessage = formatChatError(e, bi("加载频道列表失败", "Could not load channels"))
                )
            }
        }
    }

    fun updateSearchQuery(query: String) {
        _uiState.value = _uiState.value.copy(searchQuery = query)
    }

    suspend fun channelMemberIds(channelId: Long): List<Long> = repository.channelMemberIds(channelId)

    fun avatarUrl(user: ChatUser, baseUrl: String, size: String = "S"): String? =
        repository.avatarUrl(user, baseUrl, size)

    fun updateMyAvatar(context: Context, uri: Uri) {
        applyAvatarMutation(errorFallback = bi("更换头像失败", "Could not change avatar"), successMessage = bi("头像已更新", "Avatar updated")) {
            val bytes = withContext(Dispatchers.IO) { encodeSquareAvatarJpeg(context, uri) }
            repository.uploadAvatar(
                fileName = "avatar.jpg",
                mimeType = "image/jpeg",
                contentLength = bytes.size.toLong()
            ) { bytes.inputStream() }
        }
    }

    fun removeMyAvatar() {
        applyAvatarMutation(errorFallback = bi("恢复默认头像失败", "Could not restore default avatar"), successMessage = bi("已恢复默认头像", "Default avatar restored")) {
            repository.removeAvatar()
        }
    }

    private fun applyAvatarMutation(
        errorFallback: String,
        successMessage: String,
        mutation: suspend () -> Unit
    ) {
        if (_uiState.value.isUpdatingAvatar) return
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isUpdatingAvatar = true, errorMessage = null)
            try {
                mutation()
                val me = runCatching { repository.getCurrentUser() }.getOrNull()
                val users = runCatching { repository.listUsers() }.getOrElse { emptyList() }
                val old = _uiState.value
                val mergedUsers = (old.usersById + users.associateBy { it.userId }).let { map ->
                    if (me != null) map + (me.userId to me) else map
                }
                _uiState.value = old.copy(
                    isUpdatingAvatar = false,
                    currentUser = me ?: old.currentUser,
                    usersById = mergedUsers,
                    infoMessage = successMessage
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isUpdatingAvatar = false,
                    errorMessage = formatChatError(e, errorFallback)
                )
            }
        }
    }

    private fun encodeSquareAvatarJpeg(context: Context, uri: Uri): ByteArray {
        val decoded = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val source = ImageDecoder.createSource(context.contentResolver, uri)
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val minSide = minOf(info.size.width, info.size.height)
                if (minSide > 512) {
                    val scale = minSide / 512f
                    decoder.setTargetSize(
                        (info.size.width / scale).toInt().coerceAtLeast(1),
                        (info.size.height / scale).toInt().coerceAtLeast(1)
                    )
                }
            }
        } else {
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
        } ?: error(bi("无法读取所选图片，请换一张 JPG/PNG 图片重试", "Could not read this image. Try a JPG or PNG."))

        var cropped: Bitmap? = null
        var scaled: Bitmap? = null
        return try {
            val side = minOf(decoded.width, decoded.height).coerceAtLeast(1)
            val left = (decoded.width - side) / 2
            val top = (decoded.height - side) / 2
            cropped = if (decoded.width == decoded.height) decoded
            else Bitmap.createBitmap(decoded, left, top, side, side)
            val targetSide = minOf(side, 512)
            scaled = if (cropped.width == targetSide && cropped.height == targetSide) cropped
            else Bitmap.createScaledBitmap(cropped, targetSide, targetSide, true)

            val out = ByteArrayOutputStream()
            check(scaled.compress(Bitmap.CompressFormat.JPEG, 90, out)) { bi("无法读取所选图片，请换一张 JPG/PNG 图片重试", "Could not read this image. Try a JPG or PNG.") }
            out.toByteArray().also {
                check(it.isNotEmpty()) { bi("无法读取所选图片，请换一张 JPG/PNG 图片重试", "Could not read this image. Try a JPG or PNG.") }
            }
        } finally {
            if (scaled != null && scaled !== cropped && scaled !== decoded) scaled.recycle()
            if (cropped != null && cropped !== decoded) cropped.recycle()
            decoded.recycle()
        }
    }

    fun openChannel(channel: ChatChannel) {
        _uiState.value = _uiState.value.copy(
            selectedChannel = channel,
            isLoadingPosts = true,
            posts = emptyList(),
            errorMessage = null
        )
        loadPosts(channel.channelId, silent = false)
        startPolling(channel.channelId)
    }

    fun closeChannel() {
        pollingJob?.cancel()
        pollingJob = null
        _uiState.value = _uiState.value.copy(selectedChannel = null, posts = emptyList())
        refreshChannels()
    }

    fun reloadCurrentChannel() {
        val ch = _uiState.value.selectedChannel ?: return
        loadPosts(ch.channelId, silent = false)
    }

    private fun startPolling(channelId: Long) {
        pollingJob?.cancel()
        pollingJob = viewModelScope.launch {
            while (isActive) {
                delay(3000)
                if (_uiState.value.selectedChannel?.channelId != channelId) break
                loadPosts(channelId, silent = true)
            }
        }
    }

    private fun loadPosts(channelId: Long, silent: Boolean) {
        viewModelScope.launch {
            if (!silent) {
                _uiState.value = _uiState.value.copy(isLoadingPosts = true, errorMessage = null)
            }
            try {
                val posts = repository.listPosts(channelId)
                if (_uiState.value.selectedChannel?.channelId == channelId) {
                    _uiState.value = _uiState.value.copy(
                        isLoadingPosts = false,
                        posts = posts
                    )
                    val newestTs = posts.maxOfOrNull { it.createAt } ?: System.currentTimeMillis()
                    if (newestTs > 0L) {
                        repository.markChannelViewed(channelId, newestTs)
                    }
                }
            } catch (e: Exception) {
                if (!silent) {
                    _uiState.value = _uiState.value.copy(
                        isLoadingPosts = false,
                        errorMessage = formatChatError(e, bi("加载消息失败", "Could not load messages"))
                    )
                }
            }
        }
    }

    fun sendText(text: String) {
        val channel = _uiState.value.selectedChannel ?: return
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return

        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isSending = true, errorMessage = null)
            try {
                repository.sendTextMessage(channel.channelId, trimmed)
                _uiState.value = _uiState.value.copy(isSending = false)
                loadPosts(channel.channelId, silent = true)
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isSending = false,
                    errorMessage = formatChatError(e, bi("发送消息失败", "Could not send message"))
                )
            }
        }
    }

    fun sendAttachment(context: Context, channelId: Long, uri: Uri, asPhoto: Boolean) {
        if (_uiState.value.selectedChannel?.channelId != channelId || _uiState.value.isSending) return
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isSending = true, errorMessage = null)
            try {
                val (fileName, size, mime) = withContext(Dispatchers.IO) {
                    resolveUriMeta(context, uri)
                }
                if (size < 0L) {
                    error(bi("无法读取文件大小", "Could not read file size"))
                }
                repository.sendFileMessage(
                    channelId = channelId,
                    fileName = fileName,
                    mimeType = mime,
                    contentLength = size
                ) {
                    context.contentResolver.openInputStream(uri) ?: error(bi("无法打开所选文件", "Could not open the selected file"))
                }
                _uiState.value = _uiState.value.copy(isSending = false)
                if (_uiState.value.selectedChannel?.channelId == channelId) loadPosts(channelId, silent = true)
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isSending = false,
                    errorMessage = formatChatError(e, if (asPhoto) bi("发送照片失败", "Could not send photo") else bi("发送文件失败", "Could not send file"))
                )
            }
        }
    }

    fun deletePost(post: ChatPost) {
        val channelId = post.channelId
        viewModelScope.launch {
            try {
                repository.deletePost(post.postId)
                _uiState.value = _uiState.value.copy(
                    posts = _uiState.value.posts.filterNot { it.postId == post.postId },
                    infoMessage = bi("已撤回消息", "Message unsent")
                )
                loadPosts(channelId, silent = true)
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(errorMessage = formatChatError(e, bi("撤回失败", "Could not unsend message")))
            }
        }
    }

    fun createChannel(name: String, isPrivate: Boolean) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            try {
                repository.createChannel(trimmed, isPrivate)
                _uiState.value = _uiState.value.copy(infoMessage = bi("已创建频道「$trimmed」", "Created channel “$trimmed”"))
                refreshChannels()
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(errorMessage = formatChatError(e, bi("创建频道失败", "Could not create channel")))
            }
        }
    }

    fun startDirectChat(targetUser: ChatUser) {
        viewModelScope.launch {
            try {
                val me = _uiState.value.currentUser ?: repository.getCurrentUser() ?: error(bi("Chat 未返回当前用户", "Chat did not return the current user"))
                val target = repository.initiateDirectChannel(me.userId, targetUser.userId)
                // A joined-list request started before initiate must not discard the returned conversation.
                channelRefreshJob?.cancel()
                val state = _uiState.value
                newlyInitiated[target.channelId] = target
                _uiState.value = state.copy(
                    channels = listOf(target) + state.channels.filterNot { it.channelId == target.channelId },
                    currentUser = me,
                    usersById = state.usersById + (targetUser.userId to targetUser),
                    isLoadingChannels = false,
                    searchQuery = ""
                )
                openChannel(target)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(errorMessage = formatChatError(e, bi("发起私聊失败", "Could not start a direct message")))
            }
        }
    }

    fun closeChannel(channel: ChatChannel) {
        val title = displayChannelName(channel)
        viewModelScope.launch {
            try {
                repository.closeChannel(channel.channelId)
                newlyInitiated.remove(channel.channelId)
                pollingJob?.cancel()
                pollingJob = null
                _uiState.value = _uiState.value.copy(
                    selectedChannel = if (_uiState.value.selectedChannel?.channelId == channel.channelId) null else _uiState.value.selectedChannel,
                    posts = emptyList(),
                    infoMessage = bi("已关闭频道「$title」", "Closed “$title”")
                )
                refreshChannels()
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(errorMessage = formatChatError(e, bi("关闭频道失败", "Could not close channel")))
            }
        }
    }

    fun leaveChannel(channel: ChatChannel) {
        if (!channel.supportsLeave) return
        viewModelScope.launch {
            try {
                repository.leaveChannel(channel.channelId)
                refreshChannels(afterLeave = channel)
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(errorMessage = formatChatError(e, bi("退出频道失败", "Could not leave channel")))
            }
        }
    }

    fun hideChannel(channel: ChatChannel) {
        if (!channel.supportsHide) return
        val title = displayChannelName(channel)
        viewModelScope.launch {
            try {
                repository.hideChannel(channel.channelId)
                newlyInitiated.remove(channel.channelId)
                val state = _uiState.value
                val wasSelected = state.selectedChannel?.channelId == channel.channelId
                if (wasSelected) {
                    pollingJob?.cancel()
                    pollingJob = null
                }
                _uiState.value = state.copy(
                    channels = state.channels.filterNot { it.channelId == channel.channelId },
                    selectedChannel = if (wasSelected) null else state.selectedChannel,
                    posts = if (wasSelected) emptyList() else state.posts,
                    isLoadingPosts = !wasSelected && state.isLoadingPosts,
                    infoMessage = bi("已隐藏对话「$title」", "Hid “$title”")
                )
                refreshChannels()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(errorMessage = formatChatError(e, bi("隐藏对话失败", "Could not hide conversation")))
            }
        }
    }

    private fun formatChatError(err: Throwable, fallback: String): String {
        return err.message?.let { "$fallback：$it" } ?: fallback
    }

    fun downloadPostFile(post: ChatPost, baseUrl: String) {
        val name = post.fileName.ifBlank { "chat_file_${post.postId}" }
        transferManager.enqueueDownload(
            fileName = name,
            url = repository.buildFileDownloadUrl(post.postId, baseUrl),
            expectedSize = post.fileSize,
            subfolder = "SynoHub/Chat", source = com.synohub.core.dsm.OperationSource.CHAT
        )
        _uiState.value = _uiState.value.copy(infoMessage = bi("已加入「传输」队列：$name", "Added to Transfers: $name"))
    }

    fun fileThumbUrl(postId: Long, baseUrl: String, expanded: Boolean = false): String =
        repository.buildFileThumbUrl(postId, baseUrl, expanded)

    fun displayChannelName(channel: ChatChannel): String {
        val state = _uiState.value
        val myId = state.currentUser?.userId
        return when {
            channel.type == "synobot" || channel.name.equals("synobot", ignoreCase = true) -> bi("群晖小助手", "Synology Assistant")
            channel.isDirectMessage -> {
                val otherId = channel.memberIds.firstOrNull { it != myId }
                otherId?.let { state.usersById[it]?.displayName }
                    ?: channel.name.ifBlank { bi("私聊", "Direct message") }
            }
            channel.type == "anonymous" -> channel.name.ifBlank {
                channel.memberIds.filter { it != myId }.mapNotNull { state.usersById[it]?.displayName }
                    .joinToString(bi("、", ", ")).ifBlank { bi("群聊", "Group chat") }
            }
            channel.name.isNotBlank() -> channel.name
            channel.channelId == 1L -> bi("通用频道", "General")
            channel.channelId == 2L -> bi("闲聊频道", "Random")
            else -> bi("频道 #${channel.channelId}", "Channel #${channel.channelId}")
        }
    }

    fun formatSystemMessage(post: ChatPost): String {
        val userName = _uiState.value.usersById[post.systemTargetUserId]?.displayName
            ?: _uiState.value.usersById[post.creatorId]?.displayName
            ?: bi("成员", "Member")
        return when (post.systemEvent) {
            "channel.join" -> bi("$userName 加入了频道", "$userName joined the channel")
            "channel.leave" -> bi("$userName 离开了频道", "$userName left the channel")
            "welcome.message" -> bi("欢迎使用 Synology Chat", "Welcome to Synology Chat")
            "welcome.nativeapp" -> bi("手机与桌面端消息实时同步", "Messages sync across mobile and desktop")
            else -> post.message.ifBlank { post.systemEvent.ifBlank { bi("系统通知", "System notification") } }
        }
    }

    fun consumeMessages() {
        _uiState.value = _uiState.value.copy(errorMessage = null, infoMessage = null)
    }

    override fun onCleared() {
        pollingJob?.cancel()
        super.onCleared()
    }

    private fun resolveUriMeta(context: Context, uri: Uri): Triple<String, Long, String> {
        var name = "file_${System.currentTimeMillis()}"
        var size = -1L
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIdx >= 0) name = cursor.getString(nameIdx)?.takeIf { it.isNotBlank() } ?: name
                if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) size = cursor.getLong(sizeIdx)
            }
        }
        val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
        return Triple(name, size, mime)
    }
}

