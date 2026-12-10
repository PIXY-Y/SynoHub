package com.synohub

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Process
import android.provider.OpenableColumns
import com.synohub.core.dsm.bi

data class IncomingFile(val uri: Uri, val name: String, val mime: String, val size: Long, val persistableRead: Boolean = false)
data class IncomingFiles(val items: List<IncomingFile>, val isTorrent: Boolean)

internal fun IncomingFiles.uploadToNas(context: Context, transfers: com.synohub.core.dsm.TransferManager, folder: String) {
    val resolver = context.applicationContext.contentResolver
    items.forEach { f ->
        if (f.persistableRead) try {
            resolver.takePersistableUriPermission(f.uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) {
            // A sender may grant only a temporary read despite allowing persistent grants for other items.
        }
        transfers.enqueueUpload(folder, f.name, f.mime, f.size,
            sourceUri = f.uri,
            openStream = { resolver.openInputStream(f.uri) ?: error(bi("读取分享文件失败","Could not open shared file")) })
    }
}

internal fun fileIntent(action: String?) = action == Intent.ACTION_SEND || action == Intent.ACTION_SEND_MULTIPLE || action == Intent.ACTION_VIEW

@Suppress("DEPRECATION")
internal fun readIncomingFiles(context: Context, intent: Intent): IncomingFiles {
    val action = intent.action
    require(fileIntent(action))
    val uris = linkedSetOf<Uri>()
    when (action) {
        Intent.ACTION_VIEW -> intent.data?.let(uris::add)
        Intent.ACTION_SEND -> intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)?.let(uris::add)
        Intent.ACTION_SEND_MULTIPLE -> intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.let(uris::addAll)
    }
    if (action != Intent.ACTION_VIEW) intent.clipData?.let { clip -> repeat(clip.itemCount) { clip.getItemAt(it).uri?.let(uris::add) } }
    require(uris.isNotEmpty()) { bi("未收到文件", "No files received") }
    val resolver = context.contentResolver
    val read = Intent.FLAG_GRANT_READ_URI_PERMISSION
    val items = uris.mapIndexed { i, uri ->
        val authority = uri.authority.orEmpty().substringAfterLast('@')
        require(uri.scheme == "content" && authority.isNotEmpty() && authority != context.packageName + ".installspk" &&
            authority != context.packageName &&
            context.packageManager.resolveContentProvider(authority,0)?.applicationInfo?.uid != Process.myUid() &&
            intent.flags and read != 0 && context.checkUriPermission(uri,Process.myPid(),Process.myUid(),read) == PackageManager.PERMISSION_GRANTED) {
            bi("发送方未授予文件读取权限，请从系统文件选择器重新选择", "The sender did not grant read access; share the file again from Files")
        }
        var name: String? = null
        var size = -1L
        resolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),null,null,null)?.use { c ->
            if(c.moveToFirst()) {
                c.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it>=0 && !c.isNull(it) }?.let { name=c.getString(it) }
                c.getColumnIndex(OpenableColumns.SIZE).takeIf { it>=0 && !c.isNull(it) }?.let { size=c.getLong(it) }
            }
        }
        val filename = name?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "file-${i+1}"
        require(filename!="." && filename!=".." && filename.none { it=='/' || it=='\\' || it.isISOControl() }) {
            bi("文件名无效", "Invalid file name")
        }
        val mime = resolver.getType(uri) ?: intent.type ?: "application/octet-stream"
        val seed = action == Intent.ACTION_VIEW
        val torrentMime = listOf(mime,intent.type).any { it.equals("application/x-bittorrent",true) || it.equals("application/bittorrent",true) }
        if(seed) require((filename.endsWith(".torrent",true) || torrentMime) && size <= 4L*1024*1024) {
            bi("请选择不超过 4 MiB 的 .torrent 种子", "Choose a .torrent file up to 4 MiB")
        }
        IncomingFile(uri,if(seed && !filename.endsWith(".torrent",true)) "$filename.torrent" else filename,mime,size,
            persistableRead = !seed && intent.flags and Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION != 0)
    }
    return IncomingFiles(items,action==Intent.ACTION_VIEW)
}
