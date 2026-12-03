package com.synohub.feature.photos

import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.Collections
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.PauseCircleOutline
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.synohub.core.dsm.bi
import com.synohub.feature.files.CloudNasPicker
import com.synohub.feature.files.FileStationRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private fun BackupOptions.destinationPreview(): String? =
    runCatching { destinationRoot() }.getOrNull()?.let { root ->
        if (byMonth) "$root/" + bi("年/月", "YYYY/MM") else root
    }

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PhotoBackupScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val host = context.applicationContext as? PhotoBackupHost
    val owner = host?.photoBackupAccount()
    var duplicates by remember { mutableStateOf(false) }
    val isExpanded = LocalConfiguration.current.screenWidthDp >= 640

    val secondaryToolsCard: @Composable () -> Unit = {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    bi("画质与维护工具", "Quality & maintenance"),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        bi("照片预览质量", "Photo preview quality"),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        bi("仅影响查看照片时的流量消耗；只读分享保持原授权清晰度。", "Applies when viewing photos. Received shares keep their authorized preview."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    var quality by remember { mutableStateOf(currentPhotoQuality(context)) }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        PhotoPreviewQuality.entries.forEach { q ->
                            FilterChip(
                                selected = quality == q,
                                onClick = { quality = q; savePhotoQuality(context, q) },
                                label = {
                                    Text(
                                        when (q) {
                                            PhotoPreviewQuality.DATA_SAVER -> bi("省流量", "Saver")
                                            PhotoPreviewQuality.HIGH -> bi("高清", "High")
                                            PhotoPreviewQuality.ORIGINAL -> bi("原图", "Original")
                                        }
                                    )
                                }
                            )
                        }
                    }
                }

                if (owner != null) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                    SecondaryToolRow(
                        icon = Icons.Outlined.Collections,
                        title = bi("查找 NAS 中的重复照片", "Find duplicate photos on NAS"),
                        subtitle = bi("按文件大小初筛并比对原图 SHA-256", "Compare candidate originals by SHA-256"),
                        onClick = { duplicates = true }
                    )
                    ReleasePhoneSpaceButton(host, owner) { openReleaseDialog ->
                        SecondaryToolRow(
                            icon = Icons.Outlined.CleaningServices,
                            title = bi("释放手机空间", "Free up phone space"),
                            subtitle = bi("仅移除经 SHA-256 核验已存好在 NAS 的本机文件", "Remove only local files verified on NAS"),
                            onClick = openReleaseDialog
                        )
                    }
                }
            }
        }
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = if (isExpanded) 920.dp else 680.dp)
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 28.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (owner != null) key(owner) {
                val store = remember { BackupPrefs(context, owner) }
                var saved by remember { mutableStateOf(store.options()) }
                var autoScheduled by remember { mutableStateOf(periodicBackupScheduled(context, owner)) }
                var draft by remember { mutableStateOf(saved) }
                var status by remember { mutableStateOf(store.status()) }
                var error by remember { mutableStateOf<String?>(null) }
                val scope = rememberCoroutineScope()
                var saving by remember { mutableStateOf(false) }
                var chooseAutoSource by rememberSaveable { mutableStateOf(false) }
                var connectingPicker by remember { mutableStateOf(false) }
                var folderRepo by remember(owner) { mutableStateOf<FileStationRepository?>(null) }
                folderRepo?.let { repo ->
                    CloudNasPicker(repo=repo, foldersOnly=true, initial="",
                        onPick={ path,_ -> draft=draft.copy(nasDirectory=path);folderRepo=null },
                        onClose={folderRepo=null}, writableFolders=true, allowCreate=true,
                        titleText=bi("选择 NAS 备份目录","Select NAS backup folder"))
                }

                LaunchedEffect(owner) {
                    try {
                        restoreBackupSchedule(context,owner)
                        autoScheduled=periodicBackupScheduled(context,owner)
                    } catch(e: CancellationException){throw e}
                      catch(e: Exception){error=e.localizedMessage}
                }
                DisposableEffect(store) {
                    val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
                        when (key) {
                            "status" -> status = store.status()
                            "options" -> saved = store.options()
                        }
                    }
                    store.prefs.registerOnSharedPreferenceChangeListener(listener)
                    onDispose { store.prefs.unregisterOnSharedPreferenceChangeListener(listener) }
                }

                val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
                    if (uri != null) try {
                        context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        draft = draft.copy(trees = draft.trees + uri.toString())
                        error = null
                    } catch (e: SecurityException) {
                        error = e.localizedMessage
                    }
                }

                fun submit(now: Boolean, auto: Boolean? = null, firstSources: Set<String> = emptySet()) {
                    if (saving) return
                    val requested = if (auto == null) draft.copy(auto = saved.auto && autoScheduled)
                        else saved.copy(auto = auto, trees = saved.trees + firstSources)
                    saving = true
                    error = null
                    scope.launch {
                        try {
                            val updated = applyBackupRules(context, owner, requested, now)
                            saved = updated
                            draft = if (auto == null) updated else draft.copy(auto = updated.auto,
                                trees = draft.trees + firstSources, since = updated.since, baselines = updated.baselines)
                            status = store.status()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            error = e.localizedMessage
                        } finally {
                            autoScheduled = periodicBackupScheduled(context, owner)
                            saving = false
                        }
                    }
                }

                val firstFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
                    if (uri != null) try {
                        context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        submit(false, auto = true, firstSources = setOf(uri.toString()))
                    } catch (e: SecurityException) { error = e.localizedMessage }
                }

                val destPreview = draft.destinationPreview()
                val savedSpaceName = if (saved.nasDirectory!=null) bi("NAS 目录","NAS folder")
                    else if (saved.shared) bi("共享空间", "Shared Space") else bi("个人空间", "Personal Space")

                BackupOverviewCard(
                    autoEnabled = saved.auto && autoScheduled,
                    toggleEnabled = !saving,
                    hasSource = saved.trees.isNotEmpty(),
                    onToggleAuto = { on ->
                        if (on && saved.trees.isEmpty()) chooseAutoSource = true
                        else submit(false, auto = on)
                    },
                    hasUnsavedChanges = draft != saved,
                    wifiOnly = saved.wifi,
                    status = status,
                    destinationLabel = saved.destinationPreview()?.let { "$savedSpaceName · $it" }
                        ?: bi("目标子目录格式无效", "Invalid destination path"),
                    errorText = error
                )
                if(saved.auto && autoScheduled) BackupBackgroundSettings()
                if (chooseAutoSource) AlertDialog(onDismissRequest = { chooseAutoSource = false },
                    title = { Text(bi("选择自动备份的来源", "Choose a backup source")) },
                    text = { Text(if (draft.trees.isEmpty())
                        bi("请选择一个手机文件夹。授权后即开启自动备份；取消则保持关闭。", "Pick a device folder. Automatic backup starts after you grant access; cancelling leaves it off.")
                        else bi("使用已选的 ${draft.trees.size} 个来源文件夹开启自动备份？其他未保存的设置保持不变。", "Enable automatic backup for the ${draft.trees.size} selected folders? Other unsaved edits are not applied.")) },
                    confirmButton = { TextButton(onClick = {
                        chooseAutoSource = false
                        if (draft.trees.isEmpty()) firstFolder.launch(DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:DCIM"))
                        else submit(false, auto = true, firstSources = draft.trees)
                    }) { Text(if (draft.trees.isEmpty()) bi("选择文件夹", "Choose folder") else bi("使用这些目录并开启", "Use these folders and enable")) } },
                    dismissButton = { TextButton(onClick = { chooseAutoSource = false }) { Text(bi("取消", "Cancel")) } })

                val sourceAndDestCard: @Composable () -> Unit = {
                    BackupSectionCard {
                        Text(
                            bi("来源文件夹", "Source folders"),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        bi("只读取并备份你手动选中的手机目录，不会扫描整机文件。", "Only reads and backs up folders you pick on this device."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OutlinedButton(onClick = {
                            picker.launch(DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:DCIM"))
                        }) {
                            Text(bi("相机 / DCIM", "Camera / DCIM"))
                        }
                        OutlinedButton(onClick = { picker.launch(null) }) {
                            Text(bi("添加目录", "Add folder"))
                        }
                    }
                    if (draft.trees.isEmpty()) {
                        Text(
                            bi("尚未添加来源文件夹", "No source folder selected yet"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            draft.trees.forEach { raw ->
                                val label = runCatching { DocumentsContract.getTreeDocumentId(Uri.parse(raw)) }.getOrDefault(raw)
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerLow
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            Icons.Outlined.FolderOpen,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            label,
                                            style = MaterialTheme.typography.bodySmall,
                                            modifier = Modifier.weight(1f)
                                        )
                                        IconButton(
                                            onClick = { draft = draft.copy(trees = draft.trees - raw) },
                                            modifier = Modifier.size(32.dp)
                                        ) {
                                            Icon(
                                                Icons.Outlined.DeleteOutline,
                                                contentDescription = bi("移除", "Remove"),
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

                    Text(
                        bi("保存到 NAS", "Destination on NAS"),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        FilterChip(
                            selected = draft.nasDirectory==null && !draft.shared,
                            onClick = { draft = draft.copy(shared = false, nasDirectory=null) },
                            label = { Text(bi("个人空间", "Personal")) }
                        )
                        FilterChip(
                            selected = draft.nasDirectory==null && draft.shared,
                            onClick = { draft = draft.copy(shared = true, nasDirectory=null) },
                            label = { Text(bi("共享空间", "Shared")) }
                        )
                    }
                    OutlinedButton(enabled=!connectingPicker,onClick={
                        connectingPicker=true
                        scope.launch {
                            try { folderRepo=FileStationRepository(host.photoBackupClient()) }
                            catch(e:CancellationException){throw e}
                            catch(e:Exception){error=e.localizedMessage}
                            finally{connectingPicker=false}
                        }
                    },modifier=Modifier.fillMaxWidth().testTag("backup-nas-directory")){
                        Icon(Icons.Outlined.FolderOpen,null);Spacer(Modifier.width(8.dp))
                        Text(if(connectingPicker) bi("正在连接 NAS…","Connecting to NAS…") else bi("选择 NAS 文件夹","Choose a NAS folder"))
                    }
                    Text(destPreview.orEmpty(), style=MaterialTheme.typography.bodyMedium)
                    if (draft.nasDirectory?.let(::isNamedHomePhotos)==true)
                        Text(bi("该目录属于对应账号的个人照片空间，不是共享空间。","This folder belongs to that account’s Personal Space, not Shared Space."),
                            style=MaterialTheme.typography.bodySmall)
                    else if (draft.nasDirectory?.let { !inPhotosSpace(it) }==true)
                        Text(bi("这里会保存原文件。群晖 Photos 只索引 /home/Photos 和 /photo；在其他目录备份的文件可在「文件」中查看。",
                            "Originals are saved here. Synology Photos indexes /home/Photos and /photo only; use Files to view backups elsewhere."),
                            style=MaterialTheme.typography.bodySmall)
                    BackupSwitchRow(
                        title = bi("按年/月整理到目标目录", "Organize by year / month"),
                        subtitle = if (draft.byMonth) bi(
                            "按文件修改时间建 YYYY/MM 子目录；已有备份不会移动。",
                            "Uses file date in your time zone; existing backups stay put."
                        ) else null,
                        checked = draft.byMonth,
                        onCheckedChange = { draft = draft.copy(byMonth = it) }
                    )
                    }
                }

                val rulesAndActionCard: @Composable () -> Unit = {
                    BackupSectionCard {
                        Text(
                            bi("网络与备份规则", "Network & schedule rules"),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    BackupSwitchRow(
                        title = bi("仅 Wi-Fi 备份", "Wi-Fi only"),
                        subtitle = if (draft.wifi) {
                            bi("仅在 Wi-Fi 下上传，不消耗移动流量", "Upload over Wi-Fi only; no cellular data")
                        } else {
                            bi("允许使用移动网络或 Wi-Fi 备份", "Allow mobile data and Wi-Fi")
                        },
                        checked = draft.wifi,
                        switchTag = "backup-wifi-only",
                        onCheckedChange = { draft = draft.copy(wifi = it) }
                    )
                    BackupSwitchRow(
                        title = bi("仅充电时备份", "Back up only while charging"),
                        checked = draft.charging,
                        onCheckedChange = { draft = draft.copy(charging = it) }
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

                    Text(
                        bi("备份范围", "Backup scope"),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        FilterChip(
                            selected = !draft.newOnly,
                            onClick = { draft = draft.copy(newOnly = false) },
                            label = { Text(bi("已有及新增", "All & new")) }
                        )
                        FilterChip(
                            selected = draft.newOnly,
                            onClick = { draft = draft.copy(newOnly = true) },
                            label = { Text(bi("仅之后新增", "New only")) }
                        )
                        FilterChip(
                            selected = !draft.photosOnly,
                            onClick = { draft = draft.copy(photosOnly = false) },
                            label = { Text(bi("照片和视频", "Photos & videos")) }
                        )
                        FilterChip(
                            selected = draft.photosOnly,
                            onClick = { draft = draft.copy(photosOnly = true) },
                            label = { Text(bi("仅照片", "Photos only")) }
                        )
                    }
                    if (draft.newOnly) {
                        val baselineNote = buildString {
                            append(bi(
                                "首次保存时记录当前目录已有项目；之后出现的新项目才会备份。",
                                "Existing items are recorded when saved; only new items appearing later will upload."
                            ))
                            if (draft.since > 0) {
                                append("\n")
                                append(bi("规则启用时间：", "Rule enabled: "))
                                append(java.text.DateFormat.getDateTimeInstance().format(java.util.Date(draft.since)))
                            }
                        }
                        Text(baselineNote, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(
                        bi(
                            "按 SHA-256 跳过已备份的相同文件；不会删除手机原件。",
                            "Skips matching SHA-256 files already backed up; never deletes phone originals."
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { submit(true) },
                            enabled = !saving
                        ) {
                            Text(if (status.state in setOf("error", "retry")) bi("立即重试备份", "Retry backup") else bi("立即备份", "Back up now"))
                        }
                        OutlinedButton(
                            onClick = { submit(false) },
                            enabled = !saving
                        ) {
                            Text(bi("保存设置", "Save settings"))
                        }
                    }
                    }
                }

                if (isExpanded) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            sourceAndDestCard()
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            rulesAndActionCard()
                            secondaryToolsCard()
                        }
                    }
                } else {
                    sourceAndDestCard()
                    rulesAndActionCard()
                    HorizontalDivider(
                        modifier = Modifier.padding(top = 4.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                    )
                    secondaryToolsCard()
                }

                if (saving) {
                    AlertDialog(
                        onDismissRequest = {},
                        text = { Text(bi("正在保存规则和目录基线…", "Saving rules and folder baseline…")) },
                        confirmButton = {}
                    )
                }
            } else {
                BackupSectionCard {
                    Text(
                        bi("请先登录群晖，再配置备份。", "Sign in to your NAS to configure backup."),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
                HorizontalDivider(
                    modifier = Modifier.padding(top = 4.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                )
                secondaryToolsCard()
            }
        }
    }

    if (duplicates && host != null) DuplicatePhotoDialog(host) { duplicates = false }
}

@Composable
private fun BackupOverviewCard(
    autoEnabled: Boolean,
    toggleEnabled: Boolean,
    hasSource: Boolean,
    onToggleAuto: (Boolean) -> Unit,
    hasUnsavedChanges: Boolean,
    wifiOnly: Boolean,
    status: BackupStatus,
    destinationLabel: String,
    errorText: String?
) {
    val isActive = status.state in setOf("queued", "scanning", "running")
    val (stateIcon, stateHeadline) = when (status.state) {
        "queued" -> Icons.Outlined.Schedule to bi("等待传输 · 已排队满足条件后开始", "Transfer queued · waiting for conditions")
        "scanning" -> Icons.Outlined.CloudSync to bi("正在传输 · 扫描目录中", "Backing up · scanning folders")
        "running" -> Icons.Outlined.CloudSync to buildString {
            append(bi("正在传输", "Backing up now"))
            if (status.filename.isNotBlank()) append(" · ${status.filename}")
        }
        "done" -> Icons.Outlined.CloudDone to bi("当前未在传输 · 上次备份已完成", "Not transferring · last run completed")
        "retry" -> Icons.Outlined.Schedule to bi("当前未在传输 · 等待稍后重试", "Not transferring · waiting to retry")
        "paused" -> Icons.Outlined.PauseCircleOutline to bi("当前已暂停 · 条件满足后继续", "Paused · will resume automatically")
        "error" -> Icons.Outlined.ErrorOutline to bi("当前未在传输 · 上次备份失败", "Not transferring · last run failed")
        else -> Icons.Outlined.CloudOff to bi("当前未在传输 · 尚未开始", "Not transferring · idle")
    }

    Surface(
        modifier = Modifier.fillMaxWidth().testTag("backup-current-overview"),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                Modifier.fillMaxWidth().testTag("backup-auto-switch")
                    .toggleable(value = autoEnabled, enabled = toggleEnabled, role = Role.Switch, onValueChange = onToggleAuto),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(Modifier.weight(1f)) {
                    Text(bi("自动备份", "Automatic backup"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(if (!hasSource) bi("首次开启时选择手机文件夹", "Choose a device folder on first use")
                        else bi("开启后即排队，之后由安卓按网络和充电条件定期检查。", "Queues on enable; Android rechecks according to your network and charging rules."),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = autoEnabled, onCheckedChange = null, enabled = toggleEnabled)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    stateIcon,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = if (status.state == "error") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                )
                Text(
                    stateHeadline,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }

            if (isActive) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(999.dp))
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    Icons.Outlined.FolderOpen,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    bi("存至 ", "Saves to ") + destinationLabel,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                BackupMetricTile(bi("已上传", "Uploaded"), status.done.toString(), Modifier.weight(1f))
                BackupMetricTile(bi("相同跳过", "Skipped"), status.skipped.toString(), Modifier.weight(1f))
                BackupMetricTile(
                    bi("网络", "Network"),
                    if (wifiOnly) bi("仅 Wi-Fi", "Wi-Fi only") else bi("不限", "Any net"),
                    Modifier.weight(1f)
                )
            }

            if (hasUnsavedChanges) Text(
                bi("有未保存的修改；上方显示已生效的规则。", "Unsaved changes. The overview still shows your applied rules."),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            val detail = listOfNotNull(
                status.filtered.takeIf { it > 0 }?.let { bi("范围外已过滤 $it 项", "$it items outside selected scope") },
                status.reason.takeIf { it.isNotBlank() },
                errorText?.takeIf { it.isNotBlank() }
            ).joinToString("\n")
            if (detail.isNotBlank()) {
                Text(
                    detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (!errorText.isNullOrBlank() || status.state == "error") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun BackupMetricTile(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)) {
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false
            )
            Text(
                value,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun BackupSectionCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content
        )
    }
}

@Composable
private fun BackupSwitchRow(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    switchTag: String? = null,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange,
            modifier = if (switchTag == null) Modifier else Modifier.testTag(switchTag))
    }
}

@Composable
private fun SecondaryToolRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(Icons.Outlined.ChevronRight, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
