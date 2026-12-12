package com.synohub.feature.photos

import com.synohub.core.player.videoCoverPlaceholder

import android.app.DatePickerDialog
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.AddLink
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.ImageLoader
import coil.compose.AsyncImage
import com.synohub.core.dsm.*
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

private const val PAGE = 60
private const val ALBUM = "SYNO.Foto.Browse.Album"
private const val SHARE = "SYNO.Foto.Sharing.Passphrase"
private const val MISC = "SYNO.Foto.Sharing.Misc"
private const val REQUEST = "SYNO.Foto.PhotoRequest"
private fun quoted(value: String) = JsonPrimitive(value).toString()
private val PRIVATE_SHARE_HINT get() = bi("局域网链接供同网浏览器使用；外网需接入同一 EasyTier。只用 SynoHub 的家人可在聊天中点收到的链接。", "LAN links work on the same network. For remote access, join the same EasyTier network. Family members using SynoHub can open the link in Chat.")
internal enum class ShareTab(private val zh: String, private val en: String) { RECEIVED("与我共享", "Shared with me"), SENT("我分享的", "Shared by me"), REQUESTS("照片请求", "Photo requests");

    val title: String get() = bi(zh, en)
}
internal data class Invitee(val id: Long, val type: String, val name: String, val role: String)
internal data class SharedAlbumInfo(
    val id: Long, val name: String, val type: String, val shared: Boolean, val privacy: String,
    val token: String, val link: String, val owner: String, val members: List<Invitee>
)
private fun member(obj: JsonObject) = Invitee(obj.longVal("id"), obj.str("type"), obj.str("name"), obj.str("role"))
private fun sharedAlbum(obj: JsonObject): SharedAlbumInfo {
    val info = obj.obj("additional")?.obj("sharing_info") ?: JsonObject(emptyMap())
    return SharedAlbumInfo(obj.longVal("id"), obj.str("name"), obj.str("type"), obj.boolVal("shared"), info.str("privacy_type"),
        info.str("passphrase").ifBlank { obj.str("passphrase") }, info.str("sharing_link"), info.obj("owner")?.str("name").orEmpty(),
        info.arr("permission").orEmpty().map { member(it.jsonObject) })
}
internal suspend fun PhotosRepository.sharedAlbums(tab: ShareTab, offset: Int, chooseAlbum: Boolean): List<SharedAlbumInfo> {
    val received = tab == ShareTab.RECEIVED
    val params = buildMap {
        put("offset", offset.toString()); put("limit", PAGE.toString())
        put("sort_by", quoted("album_name")); put("sort_direction", quoted("asc"))
        put("additional", if (received) """["sharing_info","thumbnail","access_permission"]""" else """["sharing_info","thumbnail"]""")
        if (!received) put("category", quoted(if (chooseAlbum) "normal" else "shared"))
    }
    val result = client.get(if (received) MISC else ALBUM, if (received) 2 else 4,
        if (received) "list_shared_with_me_album" else "list", params)
    return result.arr("list")!!.map { sharedAlbum(it.jsonObject) }
}
internal suspend fun PhotosRepository.shareInfo(id: Long): SharedAlbumInfo {
    val result = client.get(ALBUM, 4, "get", mapOf("id" to "[$id]", "additional" to """["sharing_info"]"""))
    return sharedAlbum(result.arr("list")?.singleOrNull()?.jsonObject ?: error(bi("相册已移走或不可见", "This album has been moved or is no longer visible")))
}
internal suspend fun PhotosRepository.shareDirectory(teamSpaceOnly: Boolean = false): List<Invitee> =
    client.get(MISC, 1, "list_user_group", mapOf("team_space_sharable_list" to teamSpaceOnly.toString())).arr("list")!!.map { member(it.jsonObject) }

internal suspend fun PhotosRepository.mayDownloadSharedAlbum(album: SharedAlbumInfo): Boolean =
    album.token.isNotBlank() && client.get(SHARE, 1, "get_permission", mapOf(
        "passphrase" to quoted(album.token), "exclude_public" to "false")).obj("permission")?.boolVal("download") == true

internal suspend fun PhotosRepository.setAlbumShared(album: SharedAlbumInfo, enabled: Boolean): JsonObject =
    client.post(SHARE, 1, "set_shared", mapOf("policy" to quoted("album"), "album_id" to album.id.toString(),
        "enabled" to enabled.toString()))

internal suspend fun PhotosRepository.changeInvitee(album: SharedAlbumInfo, who: Invitee, role: String?) {
    // Provision a *disabled* link for a previously unshared album, on explicit confirmation only.
    val token = album.token.ifBlank {
        check(!album.shared) { bi("共享中的相册没有返回链接标识", "The shared album did not return a link ID") }
        setAlbumShared(album, false).str("passphrase").also { check(it.isNotBlank()) { bi("群晖未返回链接标识", "The NAS did not return a link ID") } }
    }
    val edits = buildJsonArray {
        if (!album.shared) add(buildJsonObject {
            put("action", "delete"); putJsonObject("member") { put("type", "public") }
        })
        add(buildJsonObject {
            put("action", if (role == null) "delete" else "update")
            if (role != null) put("role", role)
            putJsonObject("member") { put("type", who.type); put("id", who.id) }
        })
    }
    client.post(SHARE, 1, "update", mapOf("passphrase" to quoted(token), "permission" to edits.toString()))
    if (!album.shared && role != null) setAlbumShared(album, true)
}

internal suspend fun PhotosRepository.setAlbumPublicSharing(album: SharedAlbumInfo, publicRole: String?) {
    require(publicRole == null || publicRole in setOf("view", "download"))
    if (publicRole != null) {
        val token = album.token.ifBlank {
            setAlbumShared(album, true).str("passphrase").also { check(it.isNotBlank()) { bi("群晖未返回链接标识", "The NAS did not return a link ID") } }
        }
        val edits = buildJsonArray {
            add(buildJsonObject {
                put("action", "update")
                put("role", publicRole)
                putJsonObject("member") { put("type", "public") }
            })
        }
        client.post(SHARE, 1, "update", mapOf("passphrase" to quoted(token), "permission" to edits.toString()))
        if (!album.shared && album.token.isNotBlank()) {
            setAlbumShared(album, true)
        }
    } else if (album.token.isNotBlank()) {
        val edits = buildJsonArray {
            add(buildJsonObject {
                put("action", "delete")
                putJsonObject("member") { put("type", "public") }
            })
        }
        client.post(SHARE, 1, "update", mapOf("passphrase" to quoted(album.token), "permission" to edits.toString()))
    }
}

internal data class PhotoRequestInfo(val name: String, val token: String, val link: String, val space: String, val path: String, val description: String, val expiration: Long, val fileSizeLimit: Long)
private fun requestInfo(obj: JsonObject) = PhotoRequestInfo(obj.str("subject"), obj.str("passphrase"), obj.str("sharing_link"),
    obj.str("library"), obj.str("folder_home_path"), obj.str("description"), obj.longVal("expiration"), obj.longVal("filesize_limit"))
internal suspend fun PhotosRepository.requestList(offset: Int): List<PhotoRequestInfo> =
    client.get(REQUEST, 1, "list", mapOf("offset" to offset.toString(), "limit" to PAGE.toString())).arr("list")!!.map { requestInfo(it.jsonObject) }

internal suspend fun PhotosRepository.createPhotoRequest(space: PhotoSpace, title: String, path: String, expiration: Long): PhotoRequestInfo =
    requestInfo(client.post(REQUEST, 1, "create", mapOf("subject" to quoted(title), "description" to quoted(""),
        "library" to quoted(if (space == PhotoSpace.SHARED) "shared_space" else "personal_space"),
        "folder_home_path" to quoted(path), "passphrase" to quoted(""), "filesize_limit" to (25 * 1024 * 1024).toString(),
        "expiration" to expiration.toString())))

internal suspend fun PhotosRepository.closePhotoRequest(request: PhotoRequestInfo) {
    client.post(REQUEST, 1, "delete", mapOf("passphrase" to buildJsonArray { add(request.token) }.toString()))
}

internal suspend fun PhotosRepository.updatePhotoRequest(request: PhotoRequestInfo, description: String, expiration: Long, fileSizeLimit: Long): PhotoRequestInfo {
    val changes = buildMap {
        if (description != request.description) put("description", quoted(description))
        if (expiration != request.expiration) put("expiration", expiration.toString())
        if (fileSizeLimit != request.fileSizeLimit) put("filesize_limit", fileSizeLimit.toString())
    }
    if (changes.isNotEmpty()) client.post(REQUEST, 1, "update", changes + ("passphrase" to quoted(request.token)))
    return request.copy(description = description, expiration = expiration, fileSizeLimit = fileSizeLimit)
}
private fun roleLabel(role: String) = when (role) {
    "view" -> bi("查看", "View"); "download" -> bi("下载", "Download"); "upload" -> bi("贡献", "Contribute"); else -> role
}
private fun visibleTo(privacy: String) = when (privacy) {
    "private" -> bi("仅指定账号", "Specified accounts only"); "public-view" -> bi("持链接者可查看", "Anyone with the link can view"); "public-download" -> bi("持链接者可下载", "Anyone with the link can download")
    "" -> bi("未提供可见范围", "Visibility not specified"); else -> privacy
}

@Composable
internal fun PhotoSharingTools(viewModel: PhotosViewModel, space: PhotoSpace, baseUrl: String,
    imageLoader: ImageLoader, onOpenItem: (List<PhotoItem>, Int) -> Unit, onSelectionChange: (Boolean) -> Unit = {}) {
    var tab by remember { mutableStateOf(ShareTab.RECEIVED) }
    var chooseAlbum by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf<SharedAlbumInfo?>(null) }
    var manage by remember { mutableStateOf<SharedAlbumInfo?>(null) }
    var create by remember { mutableStateOf(false) }
    var selectedRequest by remember { mutableStateOf<PhotoRequestInfo?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    val clipboard = LocalClipboardManager.current
    val repo = viewModel.repository
    val scope = rememberCoroutineScope()
    val active = open
    if (active != null) {
        BackHandler { open = null }
        SharedAlbumContents(viewModel, active, tab == ShareTab.RECEIVED, baseUrl, imageLoader, onOpenItem, { open = null },
            { manage = active }, onSelectionChange)
    } else Column(Modifier.fillMaxSize()) {
        SingleChoiceSegmentedButtonRow(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            ShareTab.entries.forEachIndexed { idx, entry ->
                SegmentedButton(
                    selected = tab == entry,
                    onClick = { tab = entry; chooseAlbum = false },
                    shape = SegmentedButtonDefaults.itemShape(idx, ShareTab.entries.size)
                ) {
                    Text(entry.title)
                }
            }
        }
        if (tab == ShareTab.SENT) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
                FilledTonalButton(
                    onClick = { chooseAlbum = !chooseAlbum },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Outlined.PersonAdd, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (chooseAlbum) bi("返回「我分享的」列表", "Back to Shared by me") else bi("选择相册，管理共享与邀请成员", "Select an album to manage sharing and invitations"))
                }
            }
        }
        if (tab == ShareTab.REQUESTS) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
                FilledTonalButton(
                    onClick = { create = true },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Outlined.AddLink, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(bi("新建照片请求 · ${space.label}", "New photo request · ${space.label}"))
                }
            }
        }
        key(tab, chooseAlbum, revision, baseUrl) {
            val albums = remember { mutableStateListOf<SharedAlbumInfo>() }
            val requests = remember { mutableStateListOf<PhotoRequestInfo>() }
            var offset by remember { mutableIntStateOf(0) }
            var more by remember { mutableStateOf(false) }
            var busy by remember { mutableStateOf(true) }
            var error by remember { mutableStateOf<String?>(null) }
            LaunchedEffect(offset) {
                busy = true
                photoRequest({error = it}) {
                    val size = if (tab == ShareTab.REQUESTS) repo.requestList(offset).also { requests.addAll(it) }.size
                               else repo.sharedAlbums(tab, offset, chooseAlbum).also { albums.addAll(it) }.size
                    more = size == PAGE
                }
                busy = false
            }
            val visualStyle by AppVisualState.style.collectAsStateWithLifecycle()
            val listState = rememberLazyListState()
            val totalCount = if (tab == ShareTab.REQUESTS) requests.size else albums.size
            PrefetchPhotoPage(
                count = totalCount,
                hasMore = more,
                loading = busy,
                error = error,
                lastVisible = { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 },
                load = { if (more && !busy && error == null) offset += PAGE }
            )
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(bottom = if (visualStyle.usesFloatingDock) 108.dp else 20.dp)
            ) {
                items(albums, key = { it.id }) { album ->
                    ListItem(headlineContent = { Text(album.name) }, supportingContent = {
                        Text(listOfNotNull(album.owner.takeIf { it.isNotBlank() },
                            if (album.shared) visibleTo(album.privacy) else null).joinToString(" · "))
                    }, modifier = Modifier.clickable { if (chooseAlbum) manage = album else open = album })
                    HorizontalDivider()
                }
                items(requests, key = { it.token }) { r ->
                    ListItem(headlineContent = { Text(r.name) }, supportingContent = { Text(r.path) },
                        modifier = Modifier.clickable { selectedRequest = r })
                    HorizontalDivider()
                }
                item {
                    Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                        when {
                            busy -> CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                            error != null -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(error!!, color = MaterialTheme.colorScheme.error)
                                TextButton(onClick = { error = null; revision++ }) {
                                    Text(bi("重试", "Retry"))
                                }
                            }
                            albums.isEmpty() && requests.isEmpty() -> Text(if (chooseAlbum) bi("没有可管理的相册", "No albums to manage") else bi("这里还没有${tab.title}", "Nothing in ${tab.title} yet"))
                        }
                    }
                }
            }
        }
    }
    manage?.let { album -> AlbumInviteDialog(repo, album.id, baseUrl, { manage = null }, {
        manage = null; open = null; revision++
    }) }
    if (create) NewRequestDialog(repo, space, { create = false }, { result ->
        create = false; revision++; selectedRequest = result
    })
    selectedRequest?.let { r ->
        var editing by remember(r) { mutableStateOf(false) }
        var confirming by remember(r) { mutableStateOf(false) }
        var busy by remember(r) { mutableStateOf(false) }
        var error by remember(r) { mutableStateOf<String?>(null) }
        if (editing) EditRequestDialog(repo, r, { editing = false }, {
            editing = false; selectedRequest = it; revision++
        }) else AlertDialog(onDismissRequest = { if (!busy) selectedRequest = null }, title = { Text(r.name) },
            text = { Column {
                Text(bi("收集位置：${if (r.space == "shared_space") "共享空间" else "个人空间"} ${r.path}", "Collection folder: ${if (r.space == "shared_space") "Shared Space" else "Personal Space"} ${r.path}"))
                if (r.description.isNotBlank()) Text(r.description)
                if (r.expiration > 0) Text(bi("到期：${Instant.ofEpochSecond(r.expiration).atZone(ZoneId.systemDefault()).toLocalDate()}", "Expires: ${Instant.ofEpochSecond(r.expiration).atZone(ZoneId.systemDefault()).toLocalDate()}"))
                Text(if (r.fileSizeLimit > 0) bi("单文件上限：${r.fileSizeLimit / (1024 * 1024)} MB", "Maximum file size: ${r.fileSizeLimit / (1024 * 1024)} MB") else bi("未设单文件大小上限", "No per-file size limit"))
                Text(bi("持有请求链接的人可上传到此位置。$PRIVATE_SHARE_HINT", "Anyone with the request link can upload here. $PRIVATE_SHARE_HINT"))
                if (r.link.isNotBlank()) {
                    val link = repo.shareLink(baseUrl, r.link)
                    TextButton(enabled = link != null, onClick = { link?.let { clipboard.setText(AnnotatedString(it)) } }) {
                        Text(if (link != null) bi("复制请求链接", "Copy request link") else bi("没有可复制的 NAS 链接", "No NAS link available to copy"))
                    }
                }
                if (!confirming) {
                    TextButton(onClick = { editing = true }) { Text(bi("编辑描述与收集限制", "Edit description and limits")) }
                    TextButton(onClick = { confirming = true }) { Text(bi("停止收集", "Stop collecting")) }
                }
                else Text(bi("确定删除此照片请求并撤销链接？", "Delete this photo request and revoke its link?"))
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            } }, confirmButton = { TextButton(enabled = !busy, onClick = {
                if (!confirming) selectedRequest = null else {
                    busy = true
                    scope.launch { photoRequest({error = it}) { repo.closePhotoRequest(r); selectedRequest = null; revision++ }; busy = false }
                }
            }) { Text(if (confirming) bi("撤销请求链接", "Revoke request link") else "完成") } },
            dismissButton = { if (confirming) TextButton(onClick = { confirming = false }) { Text(bi("取消", "Cancel")) } })
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AlbumInviteDialog(repo: PhotosRepository, albumId: Long, baseUrl: String, close: () -> Unit, saved: () -> Unit) {
    var album by remember { mutableStateOf<SharedAlbumInfo?>(null) }
    var directory by remember { mutableStateOf(emptyList<Invitee>()) }
    var selected by remember { mutableStateOf<Invitee?>(null) }
    var query by remember { mutableStateOf("") }
    var role by remember { mutableStateOf("view") }
    var stop by remember { mutableStateOf(false) }
    var remove by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(albumId) {
        photoRequest({error = it}) { album = repo.shareInfo(albumId); directory = repo.shareDirectory() }
    }
    LaunchedEffect(copied) {
        if (copied) {
            kotlinx.coroutines.delay(2000L)
            copied = false
        }
    }
    AlertDialog(onDismissRequest = { if (!busy) close() }, title = { Text(album?.name ?: bi("相册共享与邀请", "Album sharing and invitations")) },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val a = album
            if (a == null && error == null) CircularProgressIndicator()
            if (a != null) {
                Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                    Text(
                        if (a.shared) bi("当前范围：${visibleTo(a.privacy)}。$PRIVATE_SHARE_HINT", "Current visibility: ${visibleTo(a.privacy)}. $PRIVATE_SHARE_HINT") else bi("当前未开启共享。开启下方公开链接或添加受邀账号即可分享。", "Sharing is off. Enable a link below or invite a NAS account to share this album."),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.fillMaxWidth().padding(10.dp)
                    )
                }
                if (a.shared && a.link.isNotBlank()) {
                    val link = repo.shareLink(baseUrl, a.link)
                    FilledTonalButton(
                        onClick = {
                            link?.let { clipboard.setText(AnnotatedString(it)); copied = true }
                        },
                        enabled = link != null,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Outlined.ContentCopy, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (link == null) bi("没有可复制的 NAS 链接", "No NAS link available to copy") else if (copied) bi("已复制分享链接", "Share link copied") else bi("复制相册链接", "Copy album link"))
                    }
                }
                if (!stop) {
                    Text(bi("公开链接访问", "Public link access"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val currentPublicRole = when {
                        !a.shared -> null
                        a.privacy == "public-download" -> "download"
                        a.privacy == "public-view" -> "view"
                        else -> null
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(null to bi("仅受邀账号", "Invited accounts only"), "view" to bi("持链接查看", "View with link"), "download" to bi("持链接下载", "Download with link")).forEach { (pubRole, label) ->
                            FilterChip(
                                selected = if (pubRole == null) a.shared && currentPublicRole == null else currentPublicRole == pubRole,
                                enabled = !busy,
                                onClick = {
                                    busy = true
                                    error = null
                                    scope.launch {
                                        photoRequest({ error = it }) {
                                            repo.setAlbumPublicSharing(a, pubRole)
                                            album = repo.shareInfo(albumId)
                                        }
                                        busy = false
                                    }
                                },
                                label = { Text(label) }
                            )
                        }
                    }
                    val memberEntries = a.members.filter { it.type == "user" || it.type == "group" }
                    if (memberEntries.isNotEmpty()) {
                        Text(bi("已有受邀成员", "Invited members"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    memberEntries.forEach { who ->
                        val name = who.name.ifBlank { directory.find { it.type == who.type && it.id == who.id }?.name ?: who.id.toString() }
                        val isChosen = selected?.id == who.id && selected?.type == who.type
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (isChosen) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable {
                                selected = who.copy(name = name); role = who.role; remove = false
                            }
                        ) {
                            Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(name, fontWeight = FontWeight.Medium)
                                Text(roleLabel(who.role), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                    OutlinedTextField(query, { query = it; selected = null }, singleLine = true,
                        label = { Text(bi("查找 NAS 账号或组", "Find a NAS account or group")) }, modifier = Modifier.fillMaxWidth())
                    if (query.isNotBlank() && selected == null) {
                        val matches = directory.filter { it.name.contains(query, ignoreCase = true) && (it.type == "user" || it.type == "group") }
                        if (matches.isEmpty()) Text(bi("没有匹配的账号或组", "No matching accounts or groups"), style = MaterialTheme.typography.bodySmall)
                        matches.take(25).forEach { who ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable {
                                    selected = who
                                    role = a.members.find { it.id == who.id && it.type == who.type }?.role ?: "view"; remove = false
                                }
                            ) {
                                Text(
                                    bi("${who.name}（${if (who.type == "group") "组" else "账号"}）", "${who.name} (${if (who.type == "group") "group" else "account"})"),
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                                )
                            }
                        }
                    }
                    selected?.let { who ->
                        Text(bi("共享对象：${who.name}", "Share with: ${who.name}"), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            (if (a.type == "normal") listOf("view","download","upload") else listOf("view","download")).forEach { value ->
                                FilterChip(role == value && !remove, { role = value; remove = false }, { Text(roleLabel(value)) })
                            }
                        }
                        if (a.shared && a.members.any { it.id == who.id && it.type == who.type })
                            TextButton(onClick = { remove = !remove }) { Text(if (remove) bi("撤销移除", "Undo removal") else bi("移除这个对象", "Remove this member"), color = MaterialTheme.colorScheme.error) }
                        Text(
                            if (remove) bi("保存后撤销该对象的直接授权，其他授权保持不变。", "Saving revokes this member’s direct access. Other grants are unchanged.")
                            else if (!a.shared) bi("保存后将启用相册共享，不开放匿名访问；保留已有账号授权，并允许 ${who.name} ${roleLabel(role)}。", "Saving enables album sharing without anonymous access, keeps existing grants, and lets ${who.name} perform this action: ${roleLabel(role)}.")
                            else bi("保存后允许 ${who.name} ${roleLabel(role)}。已有链接可见范围保持不变。", "Saving grants ${who.name} this permission: ${roleLabel(role)}. Existing link visibility stays unchanged."),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (a.shared) TextButton(onClick = { stop = true }) { Text(bi("停止整个相册共享…", "Stop sharing this album…"), color = MaterialTheme.colorScheme.error) }
                } else Text(bi("停止共享「${a.name}」？该相册所有接收者的共享访问将停用。", "Stop sharing “${a.name}”? All recipients will lose access to this shared album."))
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        } }, confirmButton = {
            Button(enabled = album != null && (stop || selected != null) && !busy, onClick = {
                val a = album ?: return@Button
                busy = true
                scope.launch {
                    photoRequest({error = it}) {
                        if (stop) repo.setAlbumShared(a, false)
                        else repo.changeInvitee(a, selected!!, if (remove) null else role)
                        saved()
                    }
                    busy = false
                }
            }) { Text(if (stop) bi("确认停止共享", "Confirm stop sharing") else bi("保存共享设置", "Save sharing settings")) }
        }, dismissButton = { TextButton(enabled = !busy, onClick = close) { Text(bi("取消", "Cancel")) } })
}

@Composable
private fun EditRequestDialog(repo: PhotosRepository, request: PhotoRequestInfo, close: () -> Unit, saved: (PhotoRequestInfo) -> Unit) {
    var description by remember(request) { mutableStateOf(request.description) }
    var expiration by remember(request) { mutableLongStateOf(request.expiration) }
    var limited by remember(request) { mutableStateOf(request.fileSizeLimit > 0L) }
    val mib = 1024L * 1024
    var size by remember(request) { mutableStateOf(if (limited) (request.fileSizeLimit / mib).toString() else "25") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val bytes = if (limited) size.toLongOrNull()?.takeIf { it in 1L..3000L }?.times(mib) else 0L
    val changed = description != request.description || expiration != request.expiration || bytes != request.fileSizeLimit
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val zone = ZoneId.systemDefault()
    AlertDialog(onDismissRequest = { if (!busy) close() }, title = { Text(bi("编辑「${request.name}」", "Edit “${request.name}”")) },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(description, { if (it.length <= 100) description = it }, enabled = !busy,
                label = { Text(bi("请求描述（最多 100 字）", "Request description (up to 100 characters)")) })
            Text(if (expiration == 0L) bi("没有到期日", "No expiration") else bi("到期日：${Instant.ofEpochSecond(expiration).atZone(zone).toLocalDate()}", "Expires: ${Instant.ofEpochSecond(expiration).atZone(zone).toLocalDate()}"))
            Row {
                TextButton(enabled = !busy, onClick = {
                    val today = LocalDate.now(zone)
                    val initial = if (expiration == 0L) today.plusDays(7) else maxOf(today, Instant.ofEpochSecond(expiration).atZone(zone).toLocalDate())
                    DatePickerDialog(context, { _, year, month, day ->
                        expiration = LocalDate.of(year, month + 1, day).plusDays(1).atStartOfDay(zone).toEpochSecond() - 1
                    }, initial.year, initial.monthValue - 1, initial.dayOfMonth).apply {
                        datePicker.minDate = today.atStartOfDay(zone).toInstant().toEpochMilli()
                    }.show()
                }) { Text(bi("选择到期日", "Choose expiration date")) }
                if (expiration != 0L) TextButton(enabled = !busy, onClick = { expiration = 0 }) { Text(bi("取消到期限制", "Remove expiration")) }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(bi("限制单个文件大小", "Limit individual file size"), Modifier.weight(1f))
                Switch(checked = limited, onCheckedChange = { limited = it }, enabled = !busy)
            }
            if (limited) OutlinedTextField(size, { size = it }, label = { Text(bi("单个文件 1–3000 MB", "Per-file limit: 1–3000 MB")) },
                singleLine = true, isError = bytes == null, enabled = !busy)
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        } }, confirmButton = { TextButton(enabled = !busy && changed && bytes != null, onClick = {
            val newLimit = bytes ?: return@TextButton
            busy = true
            scope.launch { photoRequest({error = it}) { saved(repo.updatePhotoRequest(request, description, expiration, newLimit)) }; busy = false }
        }) { Text(bi("保存更改", "Save changes")) } }, dismissButton = { TextButton(enabled = !busy, onClick = close) { Text(bi("取消", "Cancel")) } })
}

@Composable
private fun NewRequestDialog(repo: PhotosRepository, space: PhotoSpace, close: () -> Unit, created: (PhotoRequestInfo) -> Unit) {
    var name by remember { mutableStateOf("") }
    var path by remember { mutableStateOf("/PhotoRequest") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    AlertDialog(onDismissRequest = { if (!busy) close() }, title = { Text(bi("创建照片请求", "Create photo request")) },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(name, { if (it.length <= 50) name = it }, label = { Text(bi("请求名称", "Request name")) }, singleLine = true)
            OutlinedTextField(path, { path = it }, label = { Text(bi("收集文件夹（${space.label}内）", "Collection folder (in ${space.label})")) }, singleLine = true)
            Text(bi("持有链接的人可上传。链接有效 7 天，每个文件上限 25 MB；创建后由你自己复制和发送。", "Anyone with the link can upload. The link is valid for 7 days and accepts files up to 25 MB each. Copy and send it after creating the request."))
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        } }, confirmButton = { TextButton(enabled = !busy && name.isNotBlank() && path.startsWith('/') && path.length > 1, onClick = {
            busy = true
            scope.launch {
                photoRequest({error = it}) {
                    val expiry = Instant.now().plusSeconds(7L * 24 * 3600).epochSecond
                    created(repo.createPhotoRequest(space, name.trim(), path.trimEnd('/'), expiry))
                }
                busy = false
            }
        }) { Text(bi("创建上传链接", "Create upload link")) } }, dismissButton = { TextButton(enabled = !busy, onClick = close) { Text(bi("取消", "Cancel")) } })
}

@Composable
private fun SharedAlbumContents(vm: PhotosViewModel, album: SharedAlbumInfo, received: Boolean, baseUrl: String,
    imageLoader: ImageLoader, onOpen: (List<PhotoItem>, Int) -> Unit, back: () -> Unit, manage: () -> Unit,
    onSelectionChange: (Boolean) -> Unit) {
    val pages = remember(album.id, received) { LibraryListing(PhotoItem::viewerIdentity, PAGE) }
    val selection = key(album.id, received) { rememberPhotoResultSelection(onSelectionChange) }
    var allowDownload by remember(album.id) { mutableStateOf(!received) }
    LaunchedEffect(album.id, pages.request) {
        pages.load { offset ->
            if (received && offset == 0) allowDownload = vm.repository.mayDownloadSharedAlbum(album)
            val page = vm.repository.listItems(PhotoSpace.PERSONAL, offset, PAGE, album.id)
            val access = if (received && allowDownload && album.token.isNotBlank()) ReceivedPhotoAccess(album.token) else null
            page.map { it.copy(receivedAlbum = received, allowDownload = allowDownload, receivedAccess = access) }
        }
    }
    Column {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = { if (selection.active) selection.clear() else back() }) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = bi("返回", "Back"))
            }
            Text(
                album.name,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(horizontal = 4.dp)
            )
            if (!received) {
                FilledTonalButton(
                    onClick = manage,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Icon(Icons.Outlined.Share, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(bi("管理共享", "Manage sharing"))
                }
            }
        }
        val visible = pages.rows.filterNot(LocalRemovedPhotoPaths.current::hides)
        val highlightedPhotoId = rememberPhotoReturnHighlight()
        val grid = photoReturnGrid { target -> photoReturnIndex(visible, target) { it } }
        val source = rememberPhotoPageSource(PhotoPageView(visible, pages.more, pages.loading, pages.error), pages::requestMore)
        val openPaged = LocalPagedPhotoViewer.current
        val visualStyle by AppVisualState.style.collectAsStateWithLifecycle()
        val listBottomPadding = if (visualStyle.usesFloatingDock) 108.dp else 24.dp
        PrefetchPhotoPage(visible.size, pages.more, pages.loading, pages.error, lastVisible = {
            grid.layoutInfo.visibleItemsInfo.lastOrNull { it.index < visible.size }?.index ?: -1
        }) { pages.requestMore() }
        Box(Modifier.fillMaxSize()) {
            LazyVerticalGrid(GridCells.Fixed(3), Modifier.fillMaxSize().favoriteDragSelection(
                grid, true, { visible.map(PhotoItem::viewerIdentity) }, selection.ids, select = { selection.ids = it }), state = grid,
                contentPadding = PaddingValues(start = 2.dp, top = 2.dp, end = 2.dp, bottom = if (selection.active) 96.dp else listBottomPadding),
                horizontalArrangement = Arrangement.spacedBy(2.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                itemsIndexed(visible, key = { _, item -> item.viewerIdentity() }) { index, item ->
                    Box(
                        Modifier
                            .aspectRatio(1f)
                            .clip(RoundedCornerShape(3.dp))
                            .photoReturnHighlightRing(item.viewerIdentity() == highlightedPhotoId, cornerRadius = 3.dp)
                            .photoResultClick(selection, item) {
                                if (openPaged != null) openPaged(source, item) else onOpen(visible, index)
                            }
                    ) {
                        AsyncImage(model = vm.thumbnailModel(item, false, baseUrl), error = videoCoverPlaceholder(item.isVideo), fallback = videoCoverPlaceholder(item.isVideo), contentDescription = item.filename,
                            imageLoader = imageLoader, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        PhotoResultSelectionBadge(selection.contains(item), Modifier.align(Alignment.TopEnd))
                    }
                }
                item(span = { GridItemSpan(maxLineSpan) }) { when {
                    pages.loading || pages.error != null -> ListStatus(pages.error, pages.loading, false) { pages.requestMore(retry = true) }
                    visible.isEmpty() && !pages.more -> Text(bi("相册中没有照片", "No photos in this album"))
                } }
            }
            PhotoResultSelectionBar(selection, visible, vm, baseUrl, Modifier.align(Alignment.BottomCenter)) { changed, action ->
                if (action == PhotoBatchAction.DELETE) pages.removeAcknowledged(changed.map(PhotoItem::viewerIdentity).toSet())
                if (action == PhotoBatchAction.MOVE) pages.restart()
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun QuickSharePhotosDialog(
    repo: PhotosRepository,
    items: List<PhotoItem>,
    baseUrl: String,
    onDismiss: () -> Unit,
    onCreated: () -> Unit
) {
    if (items.isEmpty()) return
    var createdAlbumId by remember(items) { mutableStateOf<Long?>(null) }
    val openShareId = createdAlbumId
    if (openShareId != null) {
        AlbumInviteDialog(repo, openShareId, baseUrl, close = onDismiss, saved = onDismiss)
        return
    }
    var albumName by remember(items) {
        val prefix = items.firstOrNull()?.dateGroupLabel()?.takeIf { it != bi("未知日期", "Unknown date") } ?: bi("照片分享", "Photo sharing")
        mutableStateOf(bi("分享 · $prefix (${items.size})", "Share · $prefix (${items.size})"))
    }
    var publicMode by remember { mutableStateOf<String?>("view") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(bi("分享 ${items.size} 项照片/视频", "Share ${items.size} photos and videos")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    bi("群晖 Photos 通过共享相册分发照片或生成链接，确认后可立即复制链接或邀请 NAS 成员。", "Synology Photos uses a shared album for these items. After confirming, copy the link or invite NAS members."),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = albumName,
                    onValueChange = { albumName = it },
                    label = { Text(bi("分享相册名称", "Shared album name")) },
                    singleLine = true,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(bi("访问方式", "Access"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("view" to bi("生成链接可查看", "Anyone with the link can view"), "download" to bi("生成链接可下载", "Anyone with the link can download"), null to bi("仅指定账号", "Specified accounts only")).forEach { (mode, label) ->
                        FilterChip(
                            selected = publicMode == mode,
                            enabled = !busy,
                            onClick = { publicMode = mode },
                            label = { Text(label) }
                        )
                    }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            Button(
                enabled = !busy && albumName.isNotBlank(),
                onClick = {
                    busy = true
                    error = null
                    scope.launch {
                        photoRequest({ error = it }) {
                            val id = repo.createAlbum(albumName.trim(), items) ?: error(bi("创建分享相册失败", "Could not create the shared album"))
                            if (publicMode != null) {
                                val info = repo.shareInfo(id)
                                repo.setAlbumPublicSharing(info, publicMode)
                            }
                            onCreated()
                            createdAlbumId = id
                        }
                        busy = false
                    }
                }
            ) {
                Text(if (busy) bi("正在创建…", "Creating…") else bi("创建并分享", "Create and share"))
            }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = onDismiss) { Text(bi("取消", "Cancel")) }
        }
    )
}
