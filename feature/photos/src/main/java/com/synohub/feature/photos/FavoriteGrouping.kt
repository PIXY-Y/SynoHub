package com.synohub.feature.photos

import com.synohub.core.dsm.bi

internal enum class FavoriteGrouping {
    DATE, FOLDER;

    val label: String get() = when (this) {
        DATE -> bi("按日期", "By date")
        FOLDER -> bi("按文件夹", "By folder")
    }
}

internal sealed interface FavoriteGridRow {
    data class Heading(val key: String, val label: String, val parent: String? = null) : FavoriteGridRow
    data class Tile(val photo: PhotoItem, val index: Int) : FavoriteGridRow
}

internal fun groupedFavoriteRows(items: List<PhotoItem>, grouping: FavoriteGrouping): List<FavoriteGridRow> {
    val sorted = items.sortedByDescending(PhotoItem::timeEpochSec)
    val groups = when (grouping) {
        FavoriteGrouping.DATE -> sorted.groupBy { it.dateGroupLabel() }
        FavoriteGrouping.FOLDER -> sorted.groupBy { it.folder?.trimEnd('/') }
            .entries.sortedWith(compareBy(nullsLast(String.CASE_INSENSITIVE_ORDER)) { it.key })
            .associate { it.toPair() }
    }
    fun folderName(path: String?): String = when {
        path == null -> bi("未知文件夹", "Unknown folder")
        path.isEmpty() -> bi("根目录", "Root folder")
        else -> path.substringAfterLast('/')
    }
    val repeatedNames = if (grouping == FavoriteGrouping.FOLDER)
        groups.keys.groupingBy(::folderName).eachCount() else emptyMap()
    var index = 0
    return buildList {
        for ((group, photos) in groups) {
            val label = if (grouping == FavoriteGrouping.FOLDER) folderName(group) else requireNotNull(group)
            val parent = if ((repeatedNames[label] ?: 0) > 1 && !group.isNullOrEmpty())
                group.substringBeforeLast('/').ifEmpty { "/" } else null
            add(FavoriteGridRow.Heading("favorite-${grouping.name}-${group ?: "unknown"}", label, parent))
            photos.forEach { add(FavoriteGridRow.Tile(it, index++)) }
        }
    }
}
