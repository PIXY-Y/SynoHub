package com.synohub.core.dsm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TransferSpeedLabelTest {
    private val task = TransferTask("id", "file", TransferDirection.OPERATION, 0, 0, null,
        TransferStatus.RUNNING, "", source = OperationSource.CLOUD_GATEWAY, bytesKnown = false)

    @Test fun unknownZeroAndMeasuredRatesRemainDistinctEvenWithoutSizeOrDirection() {
        assertEquals(bi("传输速度 —", "Transfer speed —"), task.liveSpeedLabel())
        assertEquals(bi("传输速度 0 B/s", "Transfer speed 0 B/s"), task.copy(rateBytesPerSec = 0).liveSpeedLabel())
        assertEquals(bi("传输速度 2.0 MB/s", "Transfer speed 2.0 MB/s"), task.copy(rateBytesPerSec = 2097152).liveSpeedLabel())
    }

    @Test fun nasAndCloudUseMeasuredOrReportedDirectionBtShowsBoth() {
        val upload = bi("上传 1.0 KB/s", "Upload 1.0 KB/s")
        val download = bi("下载 1.0 KB/s", "Download 1.0 KB/s")
        assertEquals(upload, task.copy(source = OperationSource.FILES, direction = TransferDirection.UPLOAD, rateBytesPerSec = 1024).liveSpeedLabel())
        assertEquals(download, task.copy(source = OperationSource.FILES, direction = TransferDirection.DOWNLOAD, rateBytesPerSec = 1024).liveSpeedLabel())
        assertEquals(upload, task.copy(uploadBytesPerSec = 1024).liveSpeedLabel())
        assertEquals(download, task.copy(downloadBytesPerSec = 1024).liveSpeedLabel())
        assertEquals(upload, task.copy(source = OperationSource.CLOUD_UPLOAD, rateBytesPerSec = 1024).liveSpeedLabel())
        assertEquals(download, task.copy(source = OperationSource.CLOUD_DOWNLOAD, rateBytesPerSec = 1024).liveSpeedLabel())
        assertEquals(bi("下载 —   上传 0 B/s", "Download —   Upload 0 B/s"),
            task.copy(source = OperationSource.BT, uploadBytesPerSec = 0).liveSpeedLabel())
    }

    @Test fun finishedPausedQueuedAndLocalOperationsDoNotClaimLiveNetworkRates() {
        TransferStatus.entries.filterNot { it == TransferStatus.RUNNING }.forEach { state ->
            assertNull(task.copy(status = state, rateBytesPerSec = 2032).liveSpeedLabel())
        }
        assertNull(task.copy(source = OperationSource.ARCHIVE).liveSpeedLabel())
    }

    @Test fun preUploadHashingAndCachingUseLocalDiskLabelsInsteadOfUpload() {
        val rate = 118L * 1024L * 1024L
        assertEquals(
            bi("本地读盘 118.0 MB/s", "Reading 118.0 MB/s"),
            task.copy(direction = TransferDirection.UPLOAD, stage = "夸克网盘 · 本地校验中（上传前准备）", rateBytesPerSec = rate).liveSpeedLabel()
        )
        assertEquals(
            bi("本地缓存 118.0 MB/s", "Caching 118.0 MB/s"),
            task.copy(direction = TransferDirection.UPLOAD, stage = "夸克网盘 · 本地缓存中（上传前准备）", rateBytesPerSec = rate).liveSpeedLabel()
        )
        assertEquals(
            bi("上传 118.0 MB/s", "Upload 118.0 MB/s"),
            task.copy(direction = TransferDirection.UPLOAD, stage = "夸克网盘 · 正在上传", rateBytesPerSec = rate).liveSpeedLabel()
        )
    }
}
