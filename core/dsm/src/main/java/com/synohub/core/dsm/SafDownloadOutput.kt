package com.synohub.core.dsm

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.webkit.MimeTypeMap
import java.io.OutputStream
import java.util.Locale
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

internal val safDirLock = Any()

internal fun sanitizeRelativeSubfolder(raw: String): List<String> =
    raw.split('/', '\\')
        .map { it.trim() }
        .filter { it.isNotEmpty() && it != "." && it != ".." }

internal fun sanitizeDownloadFileName(raw: String): String {
    val clean = raw.substringAfterLast('/').substringAfterLast('\\')
        .filter { it.code >= 32 && it != '\u007F' }
        .trim()
    return if (clean.isEmpty() || clean == "." || clean == "..") "download" else clean
}

internal fun formatDownloadDisplayPath(
    targetDisplayRoot: String?,
    subfolder: String,
    fileName: String
): String {
    val cleanName = sanitizeDownloadFileName(fileName)
    val subSegments = sanitizeRelativeSubfolder(subfolder)
    return if (!targetDisplayRoot.isNullOrBlank()) {
        (listOf(targetDisplayRoot.trimEnd('/')) + subSegments + cleanName).joinToString("/")
    } else {
        val effSub = subSegments.ifEmpty { listOf("SynoHub") }
        (listOf("Downloads") + effSub + cleanName).joinToString("/")
    }
}

fun formatTreeUriDisplayName(treeUri: Uri): String {
    val docId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull().orEmpty()
    if (docId.isNotEmpty()) {
        val volume = docId.substringBefore(':', "")
        val rel = docId.substringAfter(':', docId).trim('/')
        return when {
            volume.equals("primary", ignoreCase = true) && rel.isNotEmpty() -> rel
            volume.equals("primary", ignoreCase = true) -> bi("内部存储", "Internal storage")
            rel.isNotEmpty() -> "$volume/$rel"
            else -> volume
        }
    }
    return treeUri.lastPathSegment?.substringAfter(':')?.takeIf { it.isNotBlank() }
        ?: bi("选定目录", "Selected folder")
}

internal fun clampMaxConcurrentDownloads(value: Int): Int = value.coerceIn(1, 8)

internal fun mimeTypeForDownloadName(fileName: String): String {
    val ext = sanitizeDownloadFileName(fileName).substringAfterLast('.', "").lowercase(Locale.ROOT)
    if (ext.isEmpty()) return "application/octet-stream"
    return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
}

/**
 * Ensures the nested [relativeSubfolder] path exists inside [treeUri], reusing existing
 * subdirectories so concurrent downloads never create duplicates.
 */
fun ensureSafFolderPath(context: Context, treeUri: Uri, relativeSubfolder: String): Uri? {
    val resolver = context.contentResolver
    val treeDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: return null
    val segments = sanitizeRelativeSubfolder(relativeSubfolder)
    synchronized(safDirLock) {
        var currentDocId = treeDocId
        var currentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, currentDocId)
        for (segment in segments) {
            val childId = findChildDirectoryId(resolver, treeUri, currentDocId, segment)
            if (childId != null) {
                currentDocId = childId
                currentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId)
            } else {
                val createdUri = DocumentsContract.createDocument(
                    resolver,
                    currentUri,
                    DocumentsContract.Document.MIME_TYPE_DIR,
                    segment
                ) ?: return null
                currentDocId = DocumentsContract.getDocumentId(createdUri)
                currentUri = createdUri
            }
        }
        return currentUri
    }
}

private fun findChildDirectoryId(
    resolver: android.content.ContentResolver,
    treeUri: Uri,
    parentDocId: String,
    targetName: String
): String? {
    val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
    val projection = arrayOf(
        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        DocumentsContract.Document.COLUMN_MIME_TYPE
    )
    runCatching {
        resolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            val idCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
            while (cursor.moveToNext()) {
                val mime = if (mimeCol >= 0) cursor.getString(mimeCol) else null
                val name = if (nameCol >= 0) cursor.getString(nameCol) else null
                if (mime == DocumentsContract.Document.MIME_TYPE_DIR && name == targetName && idCol >= 0) {
                    return cursor.getString(idCol)
                }
            }
        }
    }
    return null
}

internal suspend fun saveDownloadToSafTree(
    context: Context,
    treeUri: Uri,
    displayRoot: String?,
    subfolder: String,
    fileName: String,
    write: suspend (OutputStream) -> Unit
): PhoneDownloadOutput {
    val cleanName = sanitizeDownloadFileName(fileName)
    val parentDocUri = ensureSafFolderPath(context, treeUri, subfolder)
        ?: error(bi("无法在目标目录中创建子文件夹", "Could not create subfolder in selected directory"))
    val resolver = context.contentResolver
    val docUri = DocumentsContract.createDocument(
        resolver,
        parentDocUri,
        mimeTypeForDownloadName(cleanName),
        cleanName
    ) ?: error(bi("无法在选定目录创建文件：$cleanName", "Could not create file in chosen folder: $cleanName"))

    try {
        resolver.openOutputStream(docUri, "w")?.use { out ->
            write(out)
            out.flush()
        } ?: error(bi("无法写入选定目录文件：$cleanName", "Could not open output stream for: $cleanName"))
        coroutineContext.ensureActive()
        val actualName = resolver.query(
            docUri,
            arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null,
            null,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        } ?: cleanName
        return PhoneDownloadOutput(
            locator = docUri.toString(),
            displayPath = formatDownloadDisplayPath(displayRoot, subfolder, actualName)
        )
    } catch (e: Exception) {
        runCatching { DocumentsContract.deleteDocument(resolver, docUri) }
        throw e
    }
}
