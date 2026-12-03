package com.synohub.feature.dsmweb

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Photo
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.compose.AsyncImagePainter
import coil.compose.SubcomposeAsyncImage
import coil.compose.SubcomposeAsyncImageContent
import coil.compose.rememberAsyncImagePainter
import com.synohub.core.dsm.AppLocale
import com.synohub.core.dsm.DsmFormatters
import com.synohub.core.dsm.bi
import kotlinx.coroutines.CancellationException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val AVATAR_PALETTE = listOf(
    Color(0xFF262626),
    Color(0xFF3D3D3D),
    Color(0xFF525252),
    Color(0xFF686868),
    Color(0xFF474747),
    Color(0xFF333333)
)

@Composable
fun NativeChatScreen(
    viewModel: ChatViewModel,
    imageLoader: ImageLoader,
    baseUrl: String,
    sid: String?,
    trustSelfSigned: Boolean,
    pinnedCertSha256: String = "",
    isChatInstalled: Boolean,
    resolvePhotoShare: (String) -> String?,
    onOpenWorkspace: () -> Unit,
    onInRoomChanged: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier
) {
    var useWebFallback by remember { mutableStateOf(false) }

    if (!isChatInstalled) {
        LaunchedEffect(Unit) { onInRoomChanged(false) }
        Box(
            modifier = modifier
                .fillMaxSize()
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    Icons.AutoMirrored.Outlined.Chat,
                    contentDescription = null,
                    modifier = Modifier.size(44.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
                Text(
                    bi("当前登录尚未发现 Synology Chat 服务", "Synology Chat was not found for this account"),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    bi("点下方按钮查看适用于这台 NAS 的 Chat Server。选定安装后才下载安装包，安装完成会清理手机上的临时文件。", "Check Chat Server availability for this NAS. The package is downloaded only when you choose to install it; temporary files are removed afterward."),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(4.dp))
                Button(onClick = onOpenWorkspace) {
                    Text(bi("查看并安装 Chat Server", "View and install Chat Server"))
                }
            }
        }
        return
    }

    if (useWebFallback) {
        LaunchedEffect(Unit) { onInRoomChanged(false) }
        BackHandler { useWebFallback = false }
        Column(modifier = modifier.fillMaxSize()) {
            Surface(tonalElevation = 1.dp) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = { useWebFallback = false }) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(bi("切回原生移动聊天", "Back to native chat"))
                    }
                }
            }
            key(baseUrl, sid) {
                ChatWebScreen(
                    baseUrl = baseUrl,
                    sid = sid,
                    trustSelfSigned = trustSelfSigned,
                    pinnedCertSha256 = pinnedCertSha256,
                    isChatInstalled = true,
                    onOpenWorkspace = onOpenWorkspace,
                    modifier = Modifier.weight(1f).fillMaxWidth()
                )
            }
        }
        return
    }

    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val isEnglish by AppLocale.isEnglishFlow.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var showSearch by remember { mutableStateOf(false) }
    var showCreateChannel by remember { mutableStateOf(false) }
    var showAvatarSheet by remember { mutableStateOf(false) }
    var deleteConfirmChannel by remember { mutableStateOf<ChatChannel?>(null) }

    val isTwoPane = LocalConfiguration.current.screenWidthDp >= 680

    LaunchedEffect(state.selectedChannel != null, isTwoPane) {
        onInRoomChanged(state.selectedChannel != null && !isTwoPane)
    }
    DisposableEffect(Unit) {
        onDispose { onInRoomChanged(false) }
    }

    LaunchedEffect(state.errorMessage, state.infoMessage) {
        if (state.errorMessage != null || state.infoMessage != null) {
            kotlinx.coroutines.delay(2800)
            viewModel.consumeMessages()
        }
    }

    val activeChannel = state.selectedChannel
    val channelListPane: @Composable (Modifier) -> Unit = { paneModifier ->
        TelegramChannelList(
            baseUrl = baseUrl,
            state = state,
            imageLoader = imageLoader,
            viewModel = viewModel,
            showSearch = showSearch,
            onToggleSearch = {
                showSearch = !showSearch
                if (!showSearch) viewModel.updateSearchQuery("")
            },
            onOpenCreateChannel = { showCreateChannel = true },
            onSwitchToWeb = { useWebFallback = true },
            onOpenChannel = { viewModel.openChannel(it) },
            onHideChannel = { viewModel.hideChannel(it) },
            onLeaveChannel = { viewModel.leaveChannel(it) },
            onRequestDeleteChannel = { deleteConfirmChannel = it },
            onOpenMyAvatar = { showAvatarSheet = true },
            modifier = paneModifier
        )
    }

    if (isTwoPane) {
        Row(modifier = modifier.fillMaxSize()) {
            channelListPane(Modifier.width(290.dp).fillMaxHeight())
            VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
            Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                if (activeChannel != null) {
                    BackHandler { viewModel.closeChannel() }
                    TelegramChatRoom(
                        baseUrl = baseUrl,
                        resolvePhotoShare = resolvePhotoShare,
                        channel = activeChannel,
                        channelTitle = viewModel.displayChannelName(activeChannel),
                        state = state,
                        imageLoader = imageLoader,
                        viewModel = viewModel,
                        onBack = { viewModel.closeChannel() },
                        onRefresh = { viewModel.reloadCurrentChannel() },
                        onSendText = { viewModel.sendText(it) },
                        onDownloadFile = { viewModel.downloadPostFile(it, baseUrl) },
                        onCopyText = { text -> clipboard.setText(AnnotatedString(text)) },
                        onDeletePost = { viewModel.deletePost(it) },
                        onHideChannel = { viewModel.hideChannel(activeChannel) },
                        onLeaveChannel = { viewModel.leaveChannel(activeChannel) },
                        onRequestDeleteChannel = { deleteConfirmChannel = activeChannel },
                        onOpenMyAvatar = { showAvatarSheet = true },
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Column(
                        modifier = Modifier.align(Alignment.Center).padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            Icons.AutoMirrored.Outlined.Chat,
                            contentDescription = null,
                            modifier = Modifier.size(40.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                        )
                        Text(
                            bi("选择一个会话开始聊天", "Select a conversation"),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    } else if (activeChannel != null) {
        BackHandler { viewModel.closeChannel() }
        TelegramChatRoom(
            baseUrl = baseUrl,
            resolvePhotoShare = resolvePhotoShare,
            channel = activeChannel,
            channelTitle = viewModel.displayChannelName(activeChannel),
            state = state,
            imageLoader = imageLoader,
            viewModel = viewModel,
            onBack = { viewModel.closeChannel() },
            onRefresh = { viewModel.reloadCurrentChannel() },
            onSendText = { viewModel.sendText(it) },
            onDownloadFile = { viewModel.downloadPostFile(it, baseUrl) },
            onCopyText = { text -> clipboard.setText(AnnotatedString(text)) },
            onDeletePost = { viewModel.deletePost(it) },
            onHideChannel = { viewModel.hideChannel(activeChannel) },
            onLeaveChannel = { viewModel.leaveChannel(activeChannel) },
            onRequestDeleteChannel = { deleteConfirmChannel = activeChannel },
            onOpenMyAvatar = { showAvatarSheet = true },
            modifier = modifier
        )
    } else {
        channelListPane(modifier)
    }

    if (showAvatarSheet) {
        val currentUser = state.currentUser
        if (currentUser != null) {
            ChatAvatarSheet(
                user = currentUser,
                avatarUrl = viewModel.avatarUrl(currentUser, baseUrl, size = "L"),
                imageLoader = imageLoader,
                isUpdating = state.isUpdatingAvatar,
                errorMessage = state.errorMessage,
                onUploadAvatar = { uri -> viewModel.updateMyAvatar(context, uri) },
                onRemoveAvatar = { viewModel.removeMyAvatar() },
                onDismiss = { showAvatarSheet = false }
            )
        }
    }

    if (showCreateChannel) {
        var name by remember { mutableStateOf("") }
        var isPrivate by remember { mutableStateOf(false) }
        val otherHumans = remember(state.usersById, state.currentUser) {
            state.usersById.values.filter { u ->
                u.type == "human" && u.userId != state.currentUser?.userId
            }
        }
        AlertDialog(
            onDismissRequest = { showCreateChannel = false },
            title = { Text(bi("新建频道 / 发起私聊", "New channel or direct message")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text(bi("新建群组频道名称", "New channel name")) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.clickable { isPrivate = !isPrivate }
                    ) {
                        Checkbox(checked = isPrivate, onCheckedChange = { isPrivate = it })
                        Text(bi("设为私人频道（仅受邀成员可见）", "Private channel (invitees only)"), style = MaterialTheme.typography.bodyMedium)
                    }
                    if (otherHumans.isNotEmpty()) {
                        HorizontalDivider()
                        Text(
                            bi("或点击用户发起私聊：", "Or choose someone to message:"),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            otherHumans.take(5).forEach { target ->
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            showCreateChannel = false
                                            viewModel.startDirectChat(target)
                                        }
                                ) {
                                    Text(
                                        "@${target.displayName}",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = name.isNotBlank(),
                    onClick = {
                        viewModel.createChannel(name, isPrivate)
                        showCreateChannel = false
                    }
                ) {
                    Text(bi("创建频道", "Create channel"))
                }
            },
            dismissButton = {
                TextButton(onClick = { showCreateChannel = false }) {
                    Text(bi("取消", "Cancel"))
                }
            }
        )
    }

    deleteConfirmChannel?.let { target ->
        val title = viewModel.displayChannelName(target)
        AlertDialog(
            onDismissRequest = { deleteConfirmChannel = null },
            title = { Text(bi("关闭频道？", "Close channel?")) },
            text = { Text(bi("关闭「$title」后，所有成员都将无法继续在该频道收发消息，已有消息将归档。", "Closing “$title” stops all members from sending or receiving messages in this channel. Existing messages will be archived.")) },
            confirmButton = {
                Button(onClick = {
                    deleteConfirmChannel = null
                    viewModel.closeChannel(target)
                }) {
                    Text(bi("关闭频道", "Close channel"))
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteConfirmChannel = null }) {
                    Text(bi("取消", "Cancel"))
                }
            }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TelegramChannelList(
    baseUrl: String,
    state: ChatUiState,
    imageLoader: ImageLoader,
    viewModel: ChatViewModel,
    showSearch: Boolean,
    onToggleSearch: () -> Unit,
    onOpenCreateChannel: () -> Unit,
    onSwitchToWeb: () -> Unit,
    onOpenChannel: (ChatChannel) -> Unit,
    onHideChannel: (ChatChannel) -> Unit,
    onLeaveChannel: (ChatChannel) -> Unit,
    onRequestDeleteChannel: (ChatChannel) -> Unit,
    onOpenMyAvatar: () -> Unit,
    modifier: Modifier = Modifier
) {
    val filteredChannels = remember(state.channels, state.searchQuery, state.usersById) {
        val q = state.searchQuery.trim()
        if (q.isEmpty()) state.channels
        else state.channels.filter {
            viewModel.displayChannelName(it).contains(q, ignoreCase = true) ||
                it.purpose.contains(q, ignoreCase = true)
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        Surface(tonalElevation = 1.dp) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val me = state.currentUser
                    if (me != null) {
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable(onClick = onOpenMyAvatar)
                        ) {
                            ChatUserAvatar(
                                user = me,
                                avatarUrl = viewModel.avatarUrl(me, baseUrl),
                                imageLoader = imageLoader,
                                sizeDp = 34
                            )
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .size(15.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        Icons.Outlined.PhotoCamera,
                                        contentDescription = bi("更换头像", "Change avatar"),
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(9.dp)
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.width(10.dp))
                    }
                    Text(
                        bi("消息", "Messages"),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onToggleSearch) {
                        Icon(
                            if (showSearch) Icons.Outlined.Close else Icons.Outlined.Search,
                            contentDescription = bi("搜索频道", "Search channels")
                        )
                    }
                    IconButton(onClick = onOpenCreateChannel) {
                        Icon(Icons.Outlined.Add, contentDescription = bi("新建频道", "New channel"))
                    }
                    IconButton(onClick = { viewModel.refreshChannels() }) {
                        Icon(Icons.Outlined.Refresh, contentDescription = bi("刷新", "Refresh"))
                    }
                    IconButton(onClick = onSwitchToWeb) {
                        Icon(Icons.Outlined.Public, contentDescription = bi("网页版", "Web version"))
                    }
                }
                if (showSearch) {
                    OutlinedTextField(
                        value = state.searchQuery,
                        onValueChange = viewModel::updateSearchQuery,
                        placeholder = { Text(bi("搜索频道或联系人...", "Search channels or contacts…")) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
                        shape = RoundedCornerShape(24.dp)
                    )
                }
            }
        }

        ChatStatusBanner(state.errorMessage, state.infoMessage)

        when {
            state.isLoadingChannels && state.channels.isEmpty() -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
            filteredChannels.isEmpty() -> {
                Box(
                    modifier = Modifier.fillMaxSize().padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        if (state.searchQuery.isNotBlank()) bi("没有匹配的频道", "No matching channels") else bi("暂无频道或对话，点右上角 + 创建一个吧", "No channels or conversations yet. Tap + to start one."),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            else -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(vertical = 4.dp)
                ) {
                    items(filteredChannels, key = { it.channelId }) { channel ->
                        val title = viewModel.displayChannelName(channel)
                        val avatarColor = AVATAR_PALETTE[(channel.channelId % AVATAR_PALETTE.size).toInt().coerceAtLeast(0)]
                        val subtitle = when {
                            channel.type == "synobot" -> bi("机器人通知与系统消息", "Bot notifications and system messages")
                            channel.purpose.isNotBlank() -> channel.purpose
                            channel.type == "private" -> bi("私人频道 · ${channel.totalMemberCount} 人", "Private channel · ${channel.totalMemberCount} members")
                            channel.isDirectMessage -> bi("私聊", "Direct message")
                            channel.type == "anonymous" -> bi("群聊 · ${channel.totalMemberCount} 人", "Group chat · ${channel.totalMemberCount} members")
                            else -> bi("公开频道 · ${channel.totalMemberCount} 位成员", "Public channel · ${channel.totalMemberCount} members")
                        }
                        var showRowMenu by remember(channel.channelId) { mutableStateOf(false) }
                        Box {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .combinedClickable(
                                        onClick = { onOpenChannel(channel) },
                                        onLongClick = { showRowMenu = true }
                                    )
                                    .padding(horizontal = 16.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                val dmUser = if (channel.isDirectMessage) {
                                    channel.memberIds
                                        .firstOrNull { it != state.currentUser?.userId }
                                        ?.let { state.usersById[it] }
                                } else null
                                val dmAvatarUrl = dmUser?.let { viewModel.avatarUrl(it, baseUrl) }
                                if (dmUser != null && dmAvatarUrl != null) {
                                    SenderAvatar(
                                        name = title,
                                        color = avatarColor,
                                        url = dmAvatarUrl,
                                        imageLoader = imageLoader,
                                        sizeDp = 50
                                    )
                                } else {
                                    ChannelAvatar(
                                        title = title,
                                        isBot = channel.type == "synobot",
                                        color = avatarColor,
                                        sizeDp = 50
                                    )
                                }
                                Spacer(Modifier.width(14.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            title,
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        if (channel.lastPostAt > 0L) {
                                            Text(
                                                formatListTime(channel.lastPostAt),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (channel.unread > 0) MaterialTheme.colorScheme.primary
                                                else MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                    Spacer(Modifier.height(3.dp))
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            subtitle,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        if (channel.unread > 0) {
                                            Spacer(Modifier.width(8.dp))
                                            Surface(
                                                shape = RoundedCornerShape(999.dp),
                                                color = MaterialTheme.colorScheme.primary
                                            ) {
                                                Text(
                                                    channel.unread.toString(),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onPrimary,
                                                    fontWeight = FontWeight.Bold,
                                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            DropdownMenu(expanded = showRowMenu, onDismissRequest = { showRowMenu = false }) {
                                if (channel.supportsHide) DropdownMenuItem(
                                    text = { Text(bi("隐藏对话", "Hide conversation")) },
                                    onClick = {
                                        showRowMenu = false
                                        onHideChannel(channel)
                                    }
                                )
                                if (channel.supportsLeave) DropdownMenuItem(
                                    text = { Text(bi("退出频道", "Leave channel")) },
                                    onClick = {
                                        showRowMenu = false
                                        onLeaveChannel(channel)
                                    }
                                )
                                if (channel.supportsClose) DropdownMenuItem(
                                    text = { Text(bi("关闭频道", "Close channel"), color = MaterialTheme.colorScheme.error) },
                                    onClick = {
                                        showRowMenu = false
                                        onRequestDeleteChannel(channel)
                                    }
                                )
                            }
                        }
                        HorizontalDivider(
                            modifier = Modifier.padding(start = 80.dp, end = 16.dp),
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TelegramChatRoom(
    baseUrl: String,
    resolvePhotoShare: (String) -> String?,
    channel: ChatChannel,
    channelTitle: String,
    state: ChatUiState,
    imageLoader: ImageLoader,
    viewModel: ChatViewModel,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onSendText: (String) -> Unit,
    onDownloadFile: (ChatPost) -> Unit,
    onCopyText: (String) -> Unit,
    onDeletePost: (ChatPost) -> Unit,
    onHideChannel: () -> Unit,
    onLeaveChannel: () -> Unit,
    onRequestDeleteChannel: () -> Unit,
    onOpenMyAvatar: () -> Unit,
    modifier: Modifier = Modifier
) {
    var draft by remember(channel.channelId) { mutableStateOf("") }
    var showRoomMenu by remember { mutableStateOf(false) }
    var showMembers by remember(channel.channelId) { mutableStateOf(false) }
    var previewId by rememberSaveable(channel.channelId) { mutableStateOf<Long?>(null) }
    val avatarColor = AVATAR_PALETTE[(channel.channelId % AVATAR_PALETTE.size).toInt().coerceAtLeast(0)]
    val reversedPosts = remember(state.posts) { state.posts.asReversed() }
    val myUserId = state.currentUser?.userId

    previewId?.let { id -> state.posts.firstOrNull { it.postId == id } }?.let { photo ->
        ChatImagePreview(photo, viewModel.fileThumbUrl(photo.postId, baseUrl, expanded = true), imageLoader,
            onDownload = { onDownloadFile(photo) }, onClose = { previewId = null })
    }

    if (showMembers) {
        ChannelMembersDialog(
            channel = channel,
            baseUrl = baseUrl,
            users = state.usersById,
            myUserId = myUserId,
            imageLoader = imageLoader,
            viewModel = viewModel,
            onOpenMyAvatar = {
                showMembers = false
                onOpenMyAvatar()
            },
            onDismiss = { showMembers = false }
        )
    }
    Column(
        modifier = modifier
            .fillMaxSize()
            .imePadding()
            .background(MaterialTheme.colorScheme.surfaceContainerLowest)
    ) {
        Surface(tonalElevation = 2.dp) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = bi("返回频道列表", "Back to channels"))
                }
                ChannelAvatar(
                    title = channelTitle,
                    isBot = channel.type == "synobot",
                    color = avatarColor,
                    sizeDp = 38
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f).clickable { showMembers = true }) {
                    Text(
                        channelTitle,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        when {
                            channel.type == "synobot" -> bi("Synology Chat 助手", "Synology Chat Assistant")
                            channel.totalMemberCount > 0 -> bi("${channel.totalMemberCount} 位成员", "${channel.totalMemberCount} members")
                            else -> bi("实时同步", "Live sync")
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = onRefresh) {
                    Icon(Icons.Outlined.Refresh, contentDescription = bi("刷新消息", "Refresh messages"))
                }
                Box {
                    IconButton(onClick = { showRoomMenu = true }) {
                        Icon(Icons.Outlined.MoreVert, contentDescription = bi("频道操作", "Channel actions"))
                    }
                    DropdownMenu(expanded = showRoomMenu, onDismissRequest = { showRoomMenu = false }) {
                        DropdownMenuItem(
                            text = { Text(bi("查看成员", "View members")) },
                            onClick = { showRoomMenu = false; showMembers = true }
                        )
                        if (channel.supportsHide) DropdownMenuItem(
                            text = { Text(bi("隐藏对话", "Hide conversation")) },
                            onClick = {
                                showRoomMenu = false
                                onHideChannel()
                            }
                        )
                        if (channel.supportsLeave) DropdownMenuItem(
                            text = { Text(bi("退出频道", "Leave channel")) },
                            onClick = {
                                showRoomMenu = false
                                onLeaveChannel()
                            }
                        )
                        if (channel.supportsClose) DropdownMenuItem(
                            text = { Text(bi("关闭频道", "Close channel"), color = MaterialTheme.colorScheme.error) },
                            onClick = {
                                showRoomMenu = false
                                onRequestDeleteChannel()
                            }
                        )
                    }
                }
            }
        }

        ChatStatusBanner(state.errorMessage, state.infoMessage)

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when {
                state.isLoadingPosts && reversedPosts.isEmpty() -> {
                    CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                }
                reversedPosts.isEmpty() -> {
                    Text(
                        bi("暂无消息，发送第一条消息开始聊天吧", "No messages yet. Send the first one."),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.align(Alignment.Center)
                    )
                }
                else -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        reverseLayout = true,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(reversedPosts, key = { it.postId }) { post ->
                            if (post.isSystem) {
                                Box(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = MaterialTheme.colorScheme.surfaceContainerHigh
                                    ) {
                                        Text(
                                            viewModel.formatSystemMessage(post),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                                        )
                                    }
                                }
                            } else {
                                val isMine = myUserId != null && post.creatorId == myUserId
                                val sender = state.usersById[post.creatorId]
                                val senderName = sender?.displayName ?: bi("成员 #${post.creatorId}", "Member #${post.creatorId}")
                                val senderColor = sender?.avatarColorHex?.takeIf { it.startsWith("#") && it.length == 7 }
                                    ?.drop(1)?.toLongOrNull(16)?.let { Color(0xFF000000L or it) }
                                    ?: AVATAR_PALETTE[(post.creatorId % AVATAR_PALETTE.size).toInt().coerceAtLeast(0)]
                                MessageBubbleRow(
                                    post = post,
                                    resolvePhotoShare = resolvePhotoShare,
                                    isMine = isMine,
                                    senderName = senderName,
                                    senderColor = senderColor,
                                    avatarUrl = sender?.let { viewModel.avatarUrl(it, baseUrl) },
                                    imageLoader = imageLoader,
                                    thumbUrl = if (post.isImage) viewModel.fileThumbUrl(post.postId, baseUrl) else null,
                                    onPreviewImage = { previewId = post.postId },
                                    onDownloadFile = { onDownloadFile(post) },
                                    onCopyText = {
                                        val txt = post.message.ifBlank { post.fileName }
                                        if (txt.isNotBlank()) onCopyText(txt)
                                    },
                                    onDelete = if (isMine) ({ onDeletePost(post) }) else null,
                                    onAvatarClick = if (isMine) onOpenMyAvatar else null
                                )
                            }
                        }
                    }
                }
            }
        }

        Surface(tonalElevation = 3.dp) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.Bottom
            ) {
                val context = LocalContext.current
                key(channel.channelId) {
                    ChatAttachmentPicker(enabled = !state.isSending, imageLoader = imageLoader) { uri, asPhoto ->
                        viewModel.sendAttachment(context, channel.channelId, uri, asPhoto)
                    }
                }
                Spacer(Modifier.width(4.dp))
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        if (draft.isEmpty()) {
                            Text(
                                bi("输入消息...", "Message…"),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        BasicTextField(
                            value = draft,
                            onValueChange = { draft = it },
                            textStyle = MaterialTheme.typography.bodyMedium.copy(
                                color = MaterialTheme.colorScheme.onSurface
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            maxLines = 4,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                val canSend = draft.isNotBlank() && !state.isSending
                Surface(
                    shape = CircleShape,
                    color = if (canSend) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.surfaceContainerHighest,
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .clickable(enabled = canSend) {
                            val toSend = draft
                            draft = ""
                            onSendText(toSend)
                        }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (state.isSending) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp
                            )
                        } else {
                            Icon(
                                Icons.AutoMirrored.Rounded.Send,
                                contentDescription = bi("发送", "Send"),
                                tint = if (canSend) MaterialTheme.colorScheme.onPrimary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatAttachmentPicker(enabled: Boolean, imageLoader: ImageLoader, onSend: (Uri, Boolean) -> Unit) {
    var showMenu by remember { mutableStateOf(false) }
    var preview by rememberSaveable { mutableStateOf<Uri?>(null) }
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { preview = it }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onSend(uri, false)
    }
    Box {
        IconButton(onClick = { showMenu = true }, enabled = enabled, modifier = Modifier.size(42.dp)) {
            Icon(Icons.Outlined.AttachFile, contentDescription = bi("添加附件", "Add attachment"))
        }
        DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
            DropdownMenuItem(
                text = { Text(bi("照片", "Photos")) },
                leadingIcon = { Icon(Icons.Outlined.Photo, contentDescription = null) },
                onClick = {
                    showMenu = false
                    photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }
            )
            DropdownMenuItem(
                text = { Text(bi("文件", "Files")) },
                leadingIcon = { Icon(Icons.AutoMirrored.Outlined.InsertDriveFile, contentDescription = null) },
                onClick = {
                    showMenu = false
                    filePicker.launch(arrayOf("*/*"))
                }
            )
        }
    }
    preview?.let { uri ->
        AlertDialog(
            onDismissRequest = { preview = null },
            title = { Text(bi("发送照片", "Send photo")) },
            text = {
                AsyncImage(
                    model = uri, imageLoader = imageLoader, contentDescription = bi("待发送照片", "Photo to send"),
                    contentScale = ContentScale.Fit, modifier = Modifier.fillMaxWidth().height(240.dp)
                )
            },
            confirmButton = {
                TextButton(enabled = enabled, onClick = { preview = null; onSend(uri, true) }) { Text(bi("发送", "Send")) }
            },
            dismissButton = { TextButton(onClick = { preview = null }) { Text(bi("取消", "Cancel")) } }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChannelMembersDialog(
    channel: ChatChannel,
    baseUrl: String,
    users: Map<Long, ChatUser>,
    myUserId: Long?,
    imageLoader: ImageLoader,
    viewModel: ChatViewModel,
    onOpenMyAvatar: () -> Unit,
    onDismiss: () -> Unit
) {
    var ids by remember(channel.channelId) { mutableStateOf<List<Long>?>(null) }
    var error by remember(channel.channelId) { mutableStateOf<String?>(null) }
    LaunchedEffect(channel.channelId, viewModel) {
        try {
            ids = viewModel.channelMemberIds(channel.channelId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = bi("读取频道成员失败：", "Could not load channel members: ") + (e.message ?: bi("请求失败", "Request failed"))
        }
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    bi("频道成员", "Channel members"),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                val count = ids?.size ?: channel.totalMemberCount
                if (count > 0) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.primaryContainer
                    ) {
                        Text(
                            bi("$count 位成员", "$count members"),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
            val members = ids
            when {
                error != null -> Text(error.orEmpty(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                members == null -> Box(Modifier.fillMaxWidth().padding(vertical = 24.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(modifier = Modifier.size(28.dp))
                }
                members.isEmpty() -> Text(bi("此频道暂无可见成员", "No members are visible in this channel"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                else -> LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(members, key = { it }) { id ->
                        val user = users[id]
                        val displayName = user?.displayName ?: bi("成员 #$id", "Member #$id")
                        val colorHex = user?.avatarColorHex
                        val avatarColor = colorHex?.takeIf { it.startsWith("#") && it.length == 7 }
                            ?.drop(1)?.toLongOrNull(16)?.let { Color(0xFF000000L or it) }
                            ?: AVATAR_PALETTE[(id % AVATAR_PALETTE.size).toInt().coerceAtLeast(0)]
                        val isMe = myUserId != null && id == myUserId
                        val isBot = user?.type == "bot"
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .then(if (isMe) Modifier.clickable(onClick = onOpenMyAvatar) else Modifier)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                SenderAvatar(
                                    name = displayName,
                                    color = avatarColor,
                                    url = user?.let { viewModel.avatarUrl(it, baseUrl) },
                                    imageLoader = imageLoader,
                                    sizeDp = 38
                                )
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        displayName,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    val sub = user?.username?.takeIf { it.isNotBlank() && it != displayName }
                                    if (sub != null) {
                                        Text(
                                            "@$sub",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                if (isMe) {
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = MaterialTheme.colorScheme.primaryContainer
                                    ) {
                                        Text(
                                            bi("我自己 · 换头像", "Me · Change avatar"),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                        )
                                    }
                                } else if (isBot) {
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = MaterialTheme.colorScheme.secondaryContainer
                                    ) {
                                        Text(
                                            bi("机器人", "Bot"),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChatImagePreview(post: ChatPost, url: String, imageLoader: ImageLoader, onDownload: () -> Unit, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(Color.Black)) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.65f))
                    .statusBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onClose) { Icon(Icons.Outlined.Close, bi("关闭预览", "Close preview"), tint = Color.White) }
                Text(post.fileName.ifBlank { bi("图片", "Image") }, modifier = Modifier.weight(1f).padding(horizontal = 6.dp), color = Color.White,
                    fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                IconButton(onClick = onDownload) { Icon(Icons.Outlined.Download, bi("下载图片", "Download image"), tint = Color.White) }
            }
            var zoom by remember(post.postId) { mutableStateOf(1f) }
            var pan by remember(post.postId) { mutableStateOf(Offset.Zero) }
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().clipToBounds(), contentAlignment = Alignment.Center) {
                val viewportWidth = constraints.maxWidth.toFloat()
                val viewportHeight = constraints.maxHeight.toFloat()
                SubcomposeAsyncImage(model = url, imageLoader = imageLoader,
                    contentDescription = post.fileName, contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()) {
                    when (painter.state) {
                        is AsyncImagePainter.State.Success -> {
                            val intrinsic = painter.intrinsicSize
                            val ratio = intrinsic.width / intrinsic.height
                            val fittedWidth = minOf(viewportWidth, viewportHeight * ratio)
                            val fittedHeight = minOf(viewportHeight, viewportWidth / ratio)
                            val gesture = rememberTransformableState { change, drag, _ ->
                                zoom = (zoom * change).coerceIn(1f, 8f)
                                val x = ((fittedWidth * zoom - viewportWidth) / 2).coerceAtLeast(0f)
                                val y = ((fittedHeight * zoom - viewportHeight) / 2).coerceAtLeast(0f)
                                pan = Offset((pan.x + drag.x).coerceIn(-x, x), (pan.y + drag.y).coerceIn(-y, y))
                            }
                            SubcomposeAsyncImageContent(modifier = Modifier.fillMaxSize().transformable(gesture)
                                .graphicsLayer { scaleX = zoom; scaleY = zoom; translationX = pan.x; translationY = pan.y })
                        }
                        is AsyncImagePainter.State.Error -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(bi("图片预览加载失败", "Could not load image preview"), color = Color.White)
                        }
                        else -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageBubbleRow(
    post: ChatPost,
    resolvePhotoShare: (String) -> String?,
    isMine: Boolean,
    senderName: String,
    senderColor: Color,
    avatarUrl: String?,
    imageLoader: ImageLoader,
    thumbUrl: String?,
    onPreviewImage: () -> Unit,
    onDownloadFile: () -> Unit,
    onCopyText: () -> Unit,
    onDelete: (() -> Unit)?,
    onAvatarClick: (() -> Unit)? = null
) {
    var showMenu by remember { mutableStateOf(false) }

    val bubbleShape = if (isMine) {
        RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 4.dp)
    } else {
        RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 4.dp, bottomEnd = 18.dp)
    }
    val bubbleColor = if (isMine) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isMine) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Bottom
    ) {
        if (!isMine) {
            SenderAvatar(senderName, senderColor, avatarUrl, imageLoader)
            Spacer(Modifier.width(8.dp))
        }

        Box(Modifier.weight(1f, fill = false)) {
            Surface(
                shape = bubbleShape,
                color = bubbleColor,
                tonalElevation = if (isMine) 0.dp else 1.dp,
                modifier = Modifier
                    .widthIn(min = 64.dp, max = 286.dp)
                    .clip(bubbleShape)
                    .combinedClickable(
                        onClick = { post.openAttachment(onPreviewImage, onDownloadFile) },
                        onLongClick = { showMenu = true }
                    )
            ) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                    if (!isMine) {
                        Text(
                            senderName,
                            style = MaterialTheme.typography.labelMedium,
                            color = senderColor,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.height(2.dp))
                    }

                    if (post.isImage && thumbUrl != null) {
                        BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            val height = post.imageAspectRatio?.let { (maxWidth / it).coerceIn(1.dp, 300.dp) } ?: 180.dp
                            AsyncImage(
                                model = thumbUrl,
                                imageLoader = imageLoader,
                                contentDescription = bi("查看图片：${post.fileName}", "View image: ${post.fileName}"),
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(height)
                                    .clip(RoundedCornerShape(12.dp))
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                    }

                    if (post.isFile && (!post.isImage || thumbUrl == null)) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.5f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp)
                            ) {
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            Icons.AutoMirrored.Outlined.InsertDriveFile,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                                Spacer(Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        post.fileName.ifBlank { bi("附件文件", "Attachment") },
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (post.fileSize > 0L) {
                                        Text(
                                            DsmFormatters.formatBytes(post.fileSize),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                IconButton(onClick = onDownloadFile, modifier = Modifier.size(30.dp)) {
                                    Icon(Icons.Outlined.Download, contentDescription = bi("下载", "Download"), modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }

                    if (post.message.isNotBlank()) {
                        Text(
                            buildAnnotatedString {
                                append(post.message)
                                for (match in photoLinkPattern.findAll(post.message)) {
                                    val target = resolvePhotoShare(match.value) ?: continue
                                    addLink(LinkAnnotation.Url(target), match.range.first, match.range.last + 1)
                                }
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                        horizontalArrangement = Arrangement.End
                    ) {
                        Text(
                            formatBubbleTime(post.createAt),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                        )
                    }
                }
            }

            DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                DropdownMenuItem(
                    text = { Text(bi("复制内容", "Copy text")) },
                    onClick = {
                        showMenu = false
                        onCopyText()
                    }
                )
                if (post.isFile) {
                    DropdownMenuItem(
                        text = { Text(bi("下载文件", "Download file")) },
                        onClick = {
                            showMenu = false
                            onDownloadFile()
                        }
                    )
                }
                if (onDelete != null) {
                    DropdownMenuItem(
                        text = { Text(bi("撤回消息", "Unsend message"), color = MaterialTheme.colorScheme.error) },
                        onClick = {
                            showMenu = false
                            onDelete()
                        }
                    )
                }
            }
        }
        if (isMine) {
            Spacer(Modifier.width(8.dp))
            SenderAvatar(senderName, senderColor, avatarUrl, imageLoader, onClick = onAvatarClick)
        }
    }
}

/**
 * Renders a user's monochrome or uploaded circular Chat avatar.
 */
@Composable
fun ChatUserAvatar(
    user: ChatUser,
    avatarUrl: String?,
    imageLoader: ImageLoader,
    sizeDp: Int = 36,
    onClick: (() -> Unit)? = null
) {
    val avatarColor = user.avatarColorHex.takeIf { it.startsWith("#") && it.length == 7 }
        ?.drop(1)?.toLongOrNull(16)?.let { Color(0xFF000000L or it) }
        ?: AVATAR_PALETTE[(user.userId % AVATAR_PALETTE.size).toInt().coerceAtLeast(0)]
    SenderAvatar(
        name = user.displayName,
        color = avatarColor,
        url = avatarUrl,
        imageLoader = imageLoader,
        sizeDp = sizeDp,
        onClick = onClick
    )
}

/**
 * Monochrome modal bottom sheet for previewing, uploading, or resetting the logged-in user's Chat avatar.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatAvatarSheet(
    user: ChatUser,
    avatarUrl: String?,
    imageLoader: ImageLoader,
    isUpdating: Boolean,
    errorMessage: String?,
    onUploadAvatar: (Uri) -> Unit,
    onRemoveAvatar: () -> Unit,
    onDismiss: () -> Unit
) {
    var pendingUri by remember { mutableStateOf<Uri?>(null) }
    var wasUpdating by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) pendingUri = uri
    }

    LaunchedEffect(isUpdating, errorMessage) {
        if (wasUpdating && !isUpdating && errorMessage.isNullOrBlank()) {
            pendingUri = null
            onDismiss()
        }
        wasUpdating = isUpdating
    }

    ModalBottomSheet(
        onDismissRequest = { if (!isUpdating) onDismiss() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp)
                .padding(bottom = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                bi("更换头像", "Change Avatar"),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )

            Box(
                modifier = Modifier
                    .size(96.dp)
                    .clip(CircleShape)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                val previewUri = pendingUri
                if (previewUri != null) {
                    AsyncImage(
                        model = previewUri,
                        imageLoader = imageLoader,
                        contentDescription = bi("新头像预览", "New avatar preview"),
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize().clip(CircleShape)
                    )
                } else {
                    ChatUserAvatar(
                        user = user,
                        avatarUrl = avatarUrl,
                        imageLoader = imageLoader,
                        sizeDp = 96
                    )
                }
            }

            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    user.displayName,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                if (user.username.isNotBlank()) {
                    Text(
                        "@${user.username}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (!errorMessage.isNullOrBlank()) {
                Text(
                    errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center
                )
            }

            val selected = pendingUri
            if (selected != null) {
                Button(
                    onClick = { onUploadAvatar(selected) },
                    enabled = !isUpdating,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (isUpdating) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(bi("正在上传...", "Uploading..."))
                    } else {
                        Text(bi("确认使用此头像", "Use This Avatar"))
                    }
                }
                OutlinedButton(
                    onClick = {
                        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    },
                    enabled = !isUpdating,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(bi("重新选择", "Choose Another"))
                }
            } else {
                Button(
                    onClick = {
                        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    },
                    enabled = !isUpdating,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (isUpdating) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(bi("正在更新...", "Updating..."))
                    } else {
                        Text(bi("从相册选择照片", "Choose from Gallery"))
                    }
                }
                if (user.avatarVersion > 0L) {
                    OutlinedButton(
                        onClick = onRemoveAvatar,
                        enabled = !isUpdating,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(bi("恢复默认头像", "Reset to Default"))
                    }
                }
            }
        }
    }
}

@Composable
private fun SenderAvatar(
    name: String,
    color: Color,
    url: String?,
    imageLoader: ImageLoader,
    sizeDp: Int = 32,
    onClick: (() -> Unit)? = null
) {
    val clickModifier = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier
    if (url != null) {
        val painter = rememberAsyncImagePainter(model = url, imageLoader = imageLoader)
        if (painter.state is AsyncImagePainter.State.Success) {
            Image(
                painter = painter,
                contentDescription = bi("$name 的头像", "Avatar for $name"),
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(sizeDp.dp)
                    .clip(CircleShape)
                    .then(clickModifier)
            )
            return
        }
    }
    Box(modifier = Modifier.clip(CircleShape).then(clickModifier)) {
        ChannelAvatar(title = name, isBot = false, color = color, sizeDp = sizeDp)
    }
}

@Composable
private fun ChannelAvatar(
    title: String,
    isBot: Boolean,
    color: Color,
    sizeDp: Int
) {
    Surface(
        shape = CircleShape,
        color = color,
        modifier = Modifier.size(sizeDp.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            if (isBot) {
                Icon(
                    Icons.Outlined.SmartToy,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size((sizeDp * 0.55f).dp)
                )
            } else {
                val initial = title.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "#"
                Text(
                    initial,
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    style = if (sizeDp >= 44) MaterialTheme.typography.titleMedium
                    else MaterialTheme.typography.labelLarge
                )
            }
        }
    }
}

@Composable
private fun ChatStatusBanner(errorMessage: String?, infoMessage: String?) {
    when {
        !errorMessage.isNullOrBlank() -> {
            Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
                Text(
                    errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                )
            }
        }
        !infoMessage.isNullOrBlank() -> {
            Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
                Text(
                    infoMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                )
            }
        }
    }
}

private val TIME_FORMATTER = DateTimeFormatter.ofPattern("HH:mm")
private val DATE_FORMATTER = DateTimeFormatter.ofPattern("MM-dd")

private val photoLinkPattern = Regex("""https?://[^\s<>]+""", RegexOption.IGNORE_CASE)

private fun formatBubbleTime(epochMs: Long): String {
    if (epochMs <= 0L) return ""
    return Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()).format(TIME_FORMATTER)
}

private fun formatListTime(epochMs: Long): String {
    if (epochMs <= 0L) return ""
    val zoned = Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault())
    val today = LocalDate.now(ZoneId.systemDefault())
    return if (zoned.toLocalDate() == today) {
        zoned.format(TIME_FORMATTER)
    } else {
        zoned.format(DATE_FORMATTER)
    }
}
