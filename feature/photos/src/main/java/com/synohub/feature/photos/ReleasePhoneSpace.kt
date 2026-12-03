package com.synohub.feature.photos

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Process
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import com.synohub.core.dsm.DsmClient
import com.synohub.core.dsm.bi
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.Request
import java.io.IOException

internal data class PhoneCopy(val uri: String, val local: String, val nas: String, val hash: ContentHash)

internal fun BackupLedger.recordedPath(scope: String, sha: String): String? =
    readableDatabase.rawQuery("SELECT path FROM sent WHERE scope=? AND sha=?", arrayOf(scope, sha))
        .use { if (it.moveToFirst()) it.getString(0) else null }

internal suspend fun verifiedCopy(media: BackupMedia, localHash: ContentHash, root: String, recorded: String?,
    remote: suspend (String) -> ContentHash): PhoneCopy? {
    if (recorded == null) return null
    if (!recorded.startsWith("$root/") || !recorded.removePrefix("$root/").split('/').all(::safeComponent))
        throw IOException(bi("备份记录不属于当前目标", "Backup record does not belong to this destination"))
    if (remote(recorded) != localHash) throw IOException(bi("NAS 副本不匹配", "NAS copy does not match"))
    return PhoneCopy(media.uri, listOf(media.parent, media.name).filter(String::isNotEmpty).joinToString("/"), recorded, localHash)
}

/** Re-read the NAS first, then the local file immediately before removing only that selected local URI. */
internal suspend fun removeVerifiedCopies(selected: List<PhoneCopy>, pathNow: (PhoneCopy) -> String?,
    remote: suspend (String) -> ContentHash, local: (String) -> ContentHash, gate: () -> Unit,
    removeLocal: (String) -> Boolean): Pair<Int, List<String>> {
    var removed = 0
    val errors = mutableListOf<String>()
    for (item in selected.distinctBy { it.uri }) {
        try {
            gate()
            if (pathNow(item) != item.nas || remote(item.nas) != item.hash || local(item.uri) != item.hash)
                throw IOException(bi("副本已改变，已保留手机原件", "Copy changed; phone original kept"))
            gate()
            if (!removeLocal(item.uri)) throw IOException(bi("系统未确认删除", "Android did not confirm deletion"))
            removed++
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { errors.add("${item.local}: ${e.localizedMessage ?: "Error"}") }
    }
    return removed to errors
}

internal suspend fun cleanupNasHash(client: DsmClient, path: String, check: () -> Unit): ContentHash {
    val url = client.buildDirectUrl("SYNO.FileStation.Download", 2, "download",
        mapOf("path" to "[${JsonPrimitive(path)}]", "mode" to "download"))
    client.mediaCallFactory().newCall(Request.Builder().url(url).build()).execute().use { response ->
        val body = response.body ?: throw IOException(bi("NAS 未返回原件", "No original from the NAS"))
        val type = body.contentType()
        if (response.code != 200 || type?.type == "text" || type?.subtype?.contains("json") == true)
            throw IOException(bi("未能读取 NAS 原件", "Could not read the NAS original"))
        return body.byteStream().use { hashMedia(it, check = check) }
    }
}

internal fun requireLocalBackupTree(context: Context, tree: Uri, opt: BackupOptions) {
    check(tree.authority == "com.android.externalstorage.documents" && tree.toString() in opt.trees) {
        bi("请选择已保存为备份来源的同一个手机目录", "Choose the exact phone folder saved as a backup source")
    }
    check(context.checkUriPermission(tree, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        == PackageManager.PERMISSION_GRANTED) { bi("这个目录没有写权限，请在系统选择器中重新授权", "Grant write access to this folder in the system picker") }
}

internal fun requireLocalFile(context: Context, tree: Uri, raw: String): Uri {
    val uri = Uri.parse(raw)
    val rootId = DocumentsContract.getTreeDocumentId(tree)
    val child = DocumentsContract.getDocumentId(uri)
    check(uri.authority == tree.authority && DocumentsContract.getTreeDocumentId(uri) == rootId &&
        child.startsWith(rootId.trimEnd('/') + (if (rootId.endsWith(':')) "" else "/")) &&
        child != rootId && child.substringAfter(':').split('/').all(::safeComponent)) { "Document is outside the selected folder" }
    val ok = context.contentResolver.query(uri, arrayOf(Document.COLUMN_MIME_TYPE, Document.COLUMN_FLAGS), null, null, null)?.use { c ->
        c.moveToFirst() && c.getString(0) != Document.MIME_TYPE_DIR && c.getInt(1) and Document.FLAG_SUPPORTS_DELETE != 0
    } == true
    check(ok) { bi("文件已移走或只读", "File was moved or is read-only") }
    return uri
}
