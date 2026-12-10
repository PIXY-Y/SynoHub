package com.synohub.feature.photos

import android.content.ContentResolver
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.MediaStore
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val monthPath = DateTimeFormatter.ofPattern("uuuu/MM", Locale.ROOT)
private val exifMonth = DateTimeFormatter.ofPattern("uuuu:MM", Locale.ROOT)
private val videoTimestamp = DateTimeFormatter.ofPattern("uuuuMMdd'T'HHmmss[.SSS]X", Locale.ROOT)

internal fun manualUploadDestination(space: PhotoSpace, chosen: String?, capture: YearMonth?, now: YearMonth): String =
    chosen ?: "${space.defaultManualUploadFolder}/${(capture ?: now).format(monthPath)}"

internal fun exifCaptureMonth(timestamp: String?): YearMonth? = timestamp?.take(7)?.let {
    runCatching { YearMonth.parse(it, exifMonth) }.getOrNull()?.takeIf { month -> month.year > 0 }
}

internal fun videoCaptureMonth(timestamp: String?, zone: ZoneId): YearMonth? {
    if (timestamp.isNullOrEmpty()) return null
    val time = runCatching { Instant.parse(timestamp) }.recoverCatching {
        Instant.from(videoTimestamp.parse(timestamp))
    }.getOrNull() ?: return null
    return YearMonth.from(time.atZone(zone)).takeIf { it.year > 1904 }
}

/** A photo picker may omit DATE_TAKEN. Read only the capture date from the file in that case. */
internal fun captureMonth(resolver: ContentResolver, uri: Uri, mime: String): YearMonth? {
    val zone = ZoneId.systemDefault()
    val taken = runCatching {
        resolver.query(uri, arrayOf(MediaStore.MediaColumns.DATE_TAKEN), null, null, null)?.use { row ->
            if (row.moveToFirst() && !row.isNull(0)) row.getLong(0).takeIf { it > 0L } else null
        }
    }.getOrNull()
    if (taken != null) return YearMonth.from(Instant.ofEpochMilli(taken).atZone(zone))
    return if (mime.startsWith("video/")) runCatching {
        resolver.openAssetFileDescriptor(uri, "r")?.use { file ->
            val retriever = MediaMetadataRetriever()
            try {
                if (file.length < 0) retriever.setDataSource(file.fileDescriptor)
                else retriever.setDataSource(file.fileDescriptor, file.startOffset, file.length)
                videoCaptureMonth(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE), zone)
            } finally { retriever.release() }
        }
    }.getOrNull() else runCatching {
        resolver.openInputStream(uri)?.use { stream ->
            exifCaptureMonth(ExifInterface(stream).getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
        }
    }.getOrNull()
}
