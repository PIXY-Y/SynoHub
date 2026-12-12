package com.synohub.core.dsm

private fun speedText(rate: Long?): String = rate?.let(DsmFormatters::formatSpeed) ?: "—"

fun btTransferSpeedLabel(down: Long?, up: Long?): String =
    bi("下载", "Download") + " " + speedText(down) + "   " + bi("上传", "Upload") + " " + speedText(up)

/** Labels reflect reported directions; a missing measurement is different from a measured zero. */
fun TransferTask.liveSpeedLabel(): String? {
    if (status != TransferStatus.RUNNING) return null
    if (source == OperationSource.BT || (downloadBytesPerSec != null && uploadBytesPerSec != null)) {
        return btTransferSpeedLabel(downloadBytesPerSec, uploadBytesPerSec)
    }
    return when {
        stage.contains("校验") || stage.contains("Verifying", ignoreCase = true) ->
            bi("本地读盘", "Reading") + " " + speedText(rateBytesPerSec)
        stage.contains("缓存") || stage.contains("Preparing cache", ignoreCase = true) ->
            bi("本地缓存", "Caching") + " " + speedText(rateBytesPerSec)
        downloadBytesPerSec != null || direction == TransferDirection.DOWNLOAD || source == OperationSource.CLOUD_DOWNLOAD ->
            bi("下载", "Download") + " " + speedText(downloadBytesPerSec ?: rateBytesPerSec)
        uploadBytesPerSec != null || direction == TransferDirection.UPLOAD || source == OperationSource.CLOUD_UPLOAD ->
            bi("上传", "Upload") + " " + speedText(uploadBytesPerSec ?: rateBytesPerSec)
        source == OperationSource.CLOUD_GATEWAY -> bi("传输速度", "Transfer speed") + " " + speedText(rateBytesPerSec)
        else -> null
    }
}
