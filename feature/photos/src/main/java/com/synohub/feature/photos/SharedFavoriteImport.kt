package com.synohub.feature.photos

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import com.synohub.core.dsm.bi
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// The original DSM hearts were private choices. Never publish them on read or sign-in.
internal data class FavoriteImportResult(val marked: Int, val rejected: Int, val error: String?)

internal suspend fun importLegacyFavorites(
    readPage: suspend (Int, Int) -> List<PhotoItem>,
    mark: suspend (PhotoItem) -> Unit,
    limit: Int = 60
): FavoriteImportResult {
    var marked = 0
    var rejected = 0
    var error: String? = null
    var offset = 0
    photoRequest({ error = it }) {
        do {
            val page = readPage(offset, limit)
            for (item in page) {
                photoRequest({ rejected++; if (error == null) error = it }) { mark(item); marked++ }
            }
            offset += page.size
        } while (page.size == limit)
    }
    return FavoriteImportResult(marked, rejected, error)
}

@Composable
internal fun SharedFavoriteImportButton(viewModel: PhotosViewModel) {
    var confirm by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<FavoriteImportResult?>(null) }
    val scope = rememberCoroutineScope()
    TextButton(onClick = { confirm = true }, enabled = !busy) {
        Text(if (busy) bi("导入中…", "Importing…") else bi("导入旧收藏", "Import old favorites"))
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text(bi("把我的旧收藏加入共同收藏？", "Add my old favorites to shared favorites?")) },
        text = { Text(bi("只导入你之前在共享空间收藏的照片。已有照片访问权限的人将看到这些收藏；不改变相册权限、个人空间或原来的爱心。",
            "Only your existing favorites in Shared Space will be marked. People who can already see each photo will see its shared heart. Photo permissions, Personal Space and the original hearts stay unchanged.")) },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text(bi("取消", "Cancel")) } },
        confirmButton = { TextButton(onClick = {
            confirm = false
            busy = true
            scope.launch {
                try {
                    val repo = viewModel.repository
                    val summary = importLegacyFavorites(
                        { offset, limit -> repo.nativeFavoritePage(PhotoSpace.SHARED, offset, limit) },
                        { item -> repo.setFavorite(item, true) }
                    )
                    if (summary.marked > 0) viewModel.favoriteRevision.update { it + 1 }
                    result = summary
                } finally { busy = false }
            }
        }) { Text(bi("加入共同收藏", "Add to shared favorites")) } }
    )
    result?.let { r ->
        val summary = when {
            r.error != null -> bi("已确认 ${r.marked} 项，未保存 ${r.rejected} 项。", "${r.marked} confirmed; ${r.rejected} not saved.") + "\n" + r.error
            r.marked == 0 -> bi("这个账号在共享空间没有旧收藏。", "This account has no old favorites in Shared Space.")
            else -> bi("${r.marked} 项已在共同收藏中。", "${r.marked} items are now in shared favorites.")
        }
        AlertDialog(onDismissRequest = { result = null },
            title = { Text(bi("导入结果", "Import result")) }, text = { Text(summary) },
            confirmButton = { TextButton(onClick = { result = null }) { Text(bi("完成", "Done")) } })
    }
}
