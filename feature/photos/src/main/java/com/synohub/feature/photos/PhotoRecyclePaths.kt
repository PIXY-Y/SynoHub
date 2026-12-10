package com.synohub.feature.photos

import com.synohub.core.dsm.arr
import com.synohub.core.dsm.bi
import com.synohub.core.dsm.longVal
import com.synohub.core.dsm.obj
import com.synohub.core.dsm.str
import kotlinx.serialization.json.jsonObject

/** Recycle by the original File Station path, never by a flat displayed filename or an album path. */
internal suspend fun PhotosRepository.photoRecyclePath(item: PhotoItem): String {
    require(item.canManageOriginal())
    fun validPath(folder: String?, name: String): String? {
        if (folder == null || !folder.startsWith('/') || !validLibraryName(name)) return null
        val parent = folder.trimEnd('/')
        if (parent.isNotEmpty() && parent.removePrefix("/").split('/').any { !validLibraryName(it) }) return null
        return item.space.uploadFolder + parent + "/" + name
    }
    validPath(item.folder, item.filename)?.let { return it }
    val source = item.space.apiPrefix
    val row = client.get("$source.Browse.Item", 7, "get",
        mapOf("id" to "[${item.id}]", "additional" to """["folder"]"""))
        .arr("list")?.map { it.jsonObject }?.firstOrNull { it.longVal("id") == item.id }
    if (row != null) {
        val name = row.str("filename").ifBlank { item.filename }
        validPath(row.obj("additional")?.str("folder"), name)?.let { return it }
        val folderId = row.longVal("folder_id", -1)
        if (folderId >= 0) {
            val folder = client.get("$source.Browse.Folder", 2, "get", mapOf("id" to folderId.toString())).obj("folder")
            if (folder?.longVal("id", -1) == folderId) validPath(folder.str("name"), name)?.let { return it }
        }
    }
    error(bi("找不到「${item.filename}」的原始目录，照片没有删除。", "Original folder not found for ${item.filename}; the photo was kept."))
}
