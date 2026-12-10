package com.synohub.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.RemoveCircleOutline
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.synohub.core.dsm.bi

internal val PINNABLE_TABS: List<MainTab> = MainTab.entries.filter { it != MainTab.TRANSFERS && it != MainTab.RECYCLE }

internal class DockLayout private constructor(val tabs: List<MainTab>) {
    fun encode() = tabs.joinToString(",") { it.name }
    fun pin(tab: MainTab, replacing: MainTab? = null): DockLayout {
        if (tab !in PINNABLE_TABS || tab in tabs) return this
        if (replacing in tabs) return DockLayout(tabs.map { if (it == replacing) tab else it })
        return if (tabs.size < MAX_TABS) DockLayout(tabs + tab) else this
    }
    fun remove(tab: MainTab) = if (tabs.size > 1) DockLayout(tabs - tab) else this
    fun move(tab: MainTab, by: Int): DockLayout {
        val from = tabs.indexOf(tab)
        val to = from + by
        if (from < 0 || to !in tabs.indices) return this
        return DockLayout(tabs.toMutableList().apply { add(to, removeAt(from)) })
    }
    companion object {
        const val MAX_TABS = 5
        val DEFAULT = DockLayout(listOf(MainTab.DASHBOARD, MainTab.FILES, MainTab.PHOTOS))
        fun decode(raw: String?): DockLayout {
            val names = raw.orEmpty().split(',')
            val tabs = names.mapNotNull { name ->
                if (name == "PHOTO_BACKUP" && MainTab.PHOTOS.name !in names) MainTab.PHOTOS
                else PINNABLE_TABS.find { it.name == name }
            }.distinct().take(MAX_TABS)
            return if (tabs.isEmpty()) DEFAULT else DockLayout(tabs)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WorkspaceShortcuts(pinnedTabs: List<MainTab>, onRequestLogout: () -> Unit, open: (MainTab) -> Unit) {
    val unpinned = remember(pinnedTabs) { PINNABLE_TABS.filter { it !in pinnedTabs } }
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(bi("更多应用功能", "More app tools"), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            TextButton(onClick = onRequestLogout) {
                Text(bi("退出登录", "Sign Out"), color = MaterialTheme.colorScheme.error)
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            unpinned.forEach { tab ->
                AssistChip(onClick = { open(tab) }, label = { Text(tab.displayLabel()) }, leadingIcon = {
                    Icon(tab.unselectedIcon, null, Modifier.size(16.dp))
                })
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DockSettingsDialog(initial: DockLayout, onDismiss: () -> Unit, onSave: (DockLayout) -> Unit) {
    var draft by remember(initial) { mutableStateOf(initial) }
    var replacing by remember { mutableStateOf<MainTab?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(bi("编辑底部 Dock", "Edit bottom Dock")) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                Text(
                    bi("默认保留 3 项，最多可固定 5 项。用箭头排序，点已固定项后可选择替换。", "Keep 1–5 tabs (3 by default). Reorder with arrows or tap a pinned tab to replace it."),
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(Modifier.height(8.dp))
                draft.tabs.forEachIndexed { i, tab ->
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = if (tab == replacing) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface
                    ) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Row(
                                Modifier.weight(1f).clickable { replacing = if (replacing == tab) null else tab }
                                    .padding(start = 6.dp, top = 12.dp, bottom = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(tab.unselectedIcon, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(tab.displayLabel(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            IconButton(
                                onClick = { draft = draft.move(tab, -1) },
                                enabled = i > 0,
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(Icons.Outlined.ArrowUpward, bi("上移", "Move up") + " " + tab.displayLabel(), modifier = Modifier.size(18.dp))
                            }
                            IconButton(
                                onClick = { draft = draft.move(tab, 1) },
                                enabled = i < draft.tabs.lastIndex,
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(Icons.Outlined.ArrowDownward, bi("下移", "Move down") + " " + tab.displayLabel(), modifier = Modifier.size(18.dp))
                            }
                            IconButton(
                                onClick = {
                                    draft = draft.remove(tab)
                                    if (replacing == tab) replacing = null
                                },
                                enabled = draft.tabs.size > 1,
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(Icons.Outlined.RemoveCircleOutline, bi("移除", "Remove") + " " + tab.displayLabel(), modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
                HorizontalDivider()
                Spacer(Modifier.height(8.dp))
                Text(replacing?.let { bi("替换", "Replace") + " " + it.displayLabel() } ?: bi("添加到 Dock", "Add to Dock"),
                    style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PINNABLE_TABS.filterNot { it in draft.tabs }.forEach { tab ->
                        AssistChip(onClick = {
                            draft = draft.pin(tab, replacing)
                            replacing = null
                        }, enabled = draft.tabs.size < DockLayout.MAX_TABS || replacing != null,
                            label = { Text(tab.displayLabel()) })
                    }
                }
                TextButton(onClick = { draft = DockLayout.DEFAULT; replacing = null }) {
                    Text(bi("恢复默认", "Restore defaults"))
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(bi("取消", "Cancel")) } },
        confirmButton = { Button(onClick = { onSave(draft) }) { Text(bi("保存", "Save")) } }
    )
}
