package com.synohub.feature.photos

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.synohub.core.dsm.*
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*

private const val FOLDER_PERMISSIONS = "SYNO.FotoTeam.Sharing.FolderPermission"
private val folderRoles get() = mapOf("view" to bi("查看", "View"), "download" to bi("下载", "Download"), "upload" to bi("上传", "Upload"), "manage" to bi("管理", "Manage"))
internal data class TeamFolderPolicy(
    val folderId: Long, val name: String, val manage: Boolean, val privacy: String, val members: List<Invitee>
)

internal suspend fun PhotosRepository.canManageTeamFolders(): Boolean {
    val me = client.get("SYNO.Foto.UserInfo", 1, "me", mapOf("profile" to "false"))
    return me.boolVal("is_admin") || client.get("SYNO.Foto.Setting.User", 1, "get").str("team_space_permission") == "management"
}

internal suspend fun PhotosRepository.teamFolderPolicy(folderId: Long, manageAll: Boolean): TeamFolderPolicy {
    val result = client.get("SYNO.FotoTeam.Browse.Folder", 2, "get",
        mapOf("id" to folderId.toString(), "additional" to """["access_permission","sharing_info"]"""))
    val folder = result.obj("folder") ?: error(bi("文件夹已移走或不可见", "This folder has been moved or is no longer visible"))
    val extra = folder.obj("additional")
    val sharing = extra?.obj("sharing_info")
    val members = sharing?.arr("permission").orEmpty().map { it.jsonObject }.filter { it.str("type") in setOf("user","group") }.map {
        Invitee(it.longVal("id"), it.str("type"), it.str("name"), it.str("role"))
    }
    return TeamFolderPolicy(folder.longVal("id"), folder.str("name"), manageAll || extra?.obj("access_permission")?.boolVal("manage") == true,
        sharing?.str("privacy_type").orEmpty(), members)
}

internal suspend fun PhotosRepository.setTeamFolderMember(policy: TeamFolderPolicy, who: Invitee, role: String?) {
    check(policy.manage) { bi("当前账号没有这个文件夹的管理权限", "You do not have permission to manage this folder") }
    require(who.type in setOf("user","group") && (role == null || role in folderRoles))
    val previous = policy.members.find { it.id == who.id && it.type == who.type }
    val effectiveRole = role ?: requireNotNull(previous).role
    val delta = buildJsonArray {
        add(buildJsonObject {
            put("id", who.id); put("type", who.type); put("role", effectiveRole)
            put("action", if (role == null) "delete" else "update")
        })
    }
    client.post(FOLDER_PERMISSIONS, 1, "update", mapOf("folder_id" to policy.folderId.toString(),
        "privacy_type" to JsonPrimitive("private").toString(), "set_to_subfolder" to "false", "permission" to delta.toString()))
}

@Composable
internal fun rememberTeamFolderPermission(
    repo: PhotosRepository,
    folder: LibraryFolder
): TeamFolderPermissionState {
    var policy by remember(folder.id) { mutableStateOf<TeamFolderPolicy?>(null) }
    var revision by remember(folder.id) { mutableIntStateOf(0) }
    var show by remember(folder.id) { mutableStateOf(false) }
    var error by remember(folder.id) { mutableStateOf<String?>(null) }
    LaunchedEffect(folder.id, revision) {
        if (!repo.client.isApiAvailable(FOLDER_PERMISSIONS)) return@LaunchedEffect
        photoRequest({ error = it }) {
            policy = repo.teamFolderPolicy(folder.id, repo.canManageTeamFolders())
            error = null
        }
    }
    val info = policy
    if (info?.manage == true && show) {
        TeamFolderPermissionDialog(repo, info, { show = false }, { show = false; revision++ })
    }
    return TeamFolderPermissionState(
        canManage = info?.manage == true,
        error = error,
        open = { show = true }
    )
}

internal data class TeamFolderPermissionState(
    val canManage: Boolean,
    val error: String?,
    val open: () -> Unit
)

@Composable
internal fun TeamFolderPermissionAction(repo: PhotosRepository, folder: LibraryFolder) {
    val state = rememberTeamFolderPermission(repo, folder)
    if (state.canManage) {
        OutlinedButton(
            onClick = state.open,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            modifier = Modifier.height(34.dp)
        ) {
            Icon(Icons.Outlined.Lock, null, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(4.dp))
            Text(bi("文件夹权限", "Folder permissions"), style = MaterialTheme.typography.labelMedium)
        }
    }
    state.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TeamFolderPermissionDialog(repo: PhotosRepository, policy: TeamFolderPolicy, close: () -> Unit, saved: () -> Unit) {
    val scope = rememberCoroutineScope()
    var directory by remember { mutableStateOf(emptyList<Invitee>()) }
    var who by remember { mutableStateOf<Invitee?>(null) }
    var query by remember { mutableStateOf("") }
    var role by remember { mutableStateOf("view") }
    var remove by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    fun select(entry: Invitee) {
        who = entry
        role = policy.members.find { it.type == entry.type && it.id == entry.id }?.role ?: "view"
        remove = false
    }
    LaunchedEffect(policy.folderId) { photoRequest({error = it}) { directory = repo.shareDirectory(teamSpaceOnly = true) } }
    AlertDialog(onDismissRequest = { if (!busy) close() }, title = { Text(bi("${policy.name.substringAfterLast('/')} · 文件夹权限", "${policy.name.substringAfterLast('/')} · Folder permissions")) },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(bi("只修改此文件夹的选定账号或组；不向子文件夹批量应用。", "Changes apply only to selected accounts or groups in this folder, not to subfolders."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (policy.privacy.startsWith("public")) Text(bi("此文件夹当前允许链接访问。保存下列更改会同时关闭匿名访问。", "Link access is currently enabled. Saving also disables anonymous access."), style = MaterialTheme.typography.bodySmall)
            Text(if (policy.members.isEmpty()) bi("没有列出的单独授权", "No individual grants listed") else bi("已有授权", "Existing permissions"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            policy.members.forEach { entry ->
                val name = entry.name.ifBlank { directory.find { it.type == entry.type && it.id == entry.id }?.name ?: entry.id.toString() }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { select(entry.copy(name = name)) }
                ) {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(name, fontWeight = FontWeight.Medium)
                        Text(folderRoles[entry.role] ?: entry.role, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
            OutlinedTextField(query, { query = it; who = null }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text(bi("搜索 NAS 账号或组", "Search NAS accounts or groups")) })
            if (who == null && query.isNotBlank()) {
                val matches = directory.filter { it.type in setOf("user","group") && it.name.contains(query, ignoreCase = true) }
                if (matches.isEmpty()) Text(bi("没有匹配的账号或组", "No matching accounts or groups"), style = MaterialTheme.typography.bodySmall)
                matches.take(25).forEach { entry ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { select(entry) }
                    ) {
                        Text(bi("${entry.name}（${if (entry.type == "group") "组" else "账号"}）", "${entry.name} (${if (entry.type == "group") "group" else "account"})"), modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp))
                    }
                }
            }
            val selected = who
            if (selected != null) {
                Text(bi("共享对象：${selected.name}", "Share with: ${selected.name}"), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { folderRoles.forEach { (value, label) ->
                    FilterChip(role == value && !remove, { role = value; remove = false }, { Text(label) })
                } }
                if (policy.members.any { it.id == selected.id && it.type == selected.type })
                    TextButton(onClick = { remove = !remove }) { Text(if (remove) bi("保留这个对象", "Keep this member") else bi("移除这个对象", "Remove this member"), color = MaterialTheme.colorScheme.error) }
                Text(if (remove) bi("将撤销该对象在此文件夹的直接授权；组或上级赋予的权限可能仍然有效。", "This member’s direct access to the folder will be revoked. Inherited or group permissions may still apply.")
                    else bi("将仅允许登录账号或组访问，并赋予 ${selected.name}「${folderRoles[role]}」权限。", "Only signed-in accounts or groups will have access. ${selected.name} will receive the “${folderRoles[role]}” permission."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        } }, confirmButton = { Button(enabled = !busy && who != null, onClick = {
            val selected = who ?: return@Button
            busy = true
            scope.launch { photoRequest({error = it}) { repo.setTeamFolderMember(policy, selected, if (remove) null else role); saved() }; busy = false }
        }) { Text(bi("确认保存权限", "Save permissions")) } }, dismissButton = { TextButton(enabled = !busy, onClick = close) { Text(bi("取消", "Cancel")) } })
}
