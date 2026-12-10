package com.synohub.feature.photos

import androidx.compose.runtime.staticCompositionLocalOf
import com.synohub.core.dsm.arr
import com.synohub.core.dsm.str
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*

internal val LocalRemovedPhotoPaths = staticCompositionLocalOf { PhotoPathChanges() }

internal fun photoLibraryPath(path: String, username: String): String? {
    val home = "/homes/$username"
    val value = if (username.isNotBlank() && path.startsWith("$home/")) "/home" + path.removePrefix(home) else path
    return value.trimEnd('/').takeIf { p ->
        PhotoSpace.entries.any { p == it.uploadFolder || p.startsWith(it.uploadFolder + "/") }
    }
}

internal fun PhotoItem.ownFilePath(): String? =
    if (receivedAlbum || folder == null) null else space.uploadFolder + folder.trimEnd('/') + "/" + filename

// Longest matching rule wins: re-uploading one child of a deleted folder does not restore its siblings.
data class PhotoPathChanges(val rules: Map<String, Boolean> = emptyMap()) {
    fun isEmpty() = rules.isEmpty()
    internal fun hides(photo: PhotoItem) = photo.ownFilePath()?.let(::hidden) == true
    private fun hidden(path: String) = rules.filterKeys { path == it || path.startsWith("$it/") }
        .maxByOrNull { it.key.length }?.value == true
    internal fun changed(paths: Set<String>, restored: Boolean): PhotoPathChanges {
        val next = rules.toMutableMap()
        for (path in paths.sortedBy { it.length }) {
            next.keys.removeAll { it == path || it.startsWith("$path/") }
            if (PhotoPathChanges(next).hidden(path) == restored) next[path] = !restored
        }
        return PhotoPathChanges(next)
    }
}

internal fun PhotosUiState.withFileChanges(): PhotosUiState {
    if (removedFilePaths.isEmpty()) return this
    val visible = items.filterNot(removedFilePaths::hides)
    return copy(items = visible, selectedKeys = selectedKeys.intersect(visible.map(PhotoItem::viewerIdentity).toSet()))
}

/** A delayed Photos index is not an existence check. Only a positive File Station file row lifts the mask. */
internal suspend fun PhotosRepository.existingIndexedFiles(paths: Set<String>): Set<String> {
    if (paths.isEmpty() || !client.isApiAvailable("SYNO.FileStation.List")) return emptySet()
    val found = mutableSetOf<String>()
    for (part in paths.chunked(50)) {
        val rows = try {
            client.get("SYNO.FileStation.List", 2, "getinfo", mapOf("path" to JsonArray(part.map(::JsonPrimitive)).toString())).arr("files")
        } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
        rows?.forEach { row ->
            val f=row as? JsonObject ?: return@forEach
            val path=f.str("path")
            if (path in part && f["isdir"]?.jsonPrimitive?.booleanOrNull == false && f["code"] == null && f["error"] == null) found.add(path)
        }
    }
    return found
}
