package com.synohub.feature.downloads

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.synohub.core.dsm.OperationSource
import com.synohub.core.dsm.TransferDirection
import com.synohub.core.dsm.TransferStatus
import com.synohub.core.dsm.TransferTask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TransferSortingAndTabsTest {
    private fun task(
        id: String,
        status: TransferStatus,
        direction: TransferDirection = TransferDirection.DOWNLOAD
    ) = TransferTask(
        id = id,
        name = id,
        direction = direction,
        totalBytes = 100L,
        transferredBytes = 50L,
        rateBytesPerSec = null,
        status = status,
        savedLocation = "",
        source = OperationSource.FILES
    )

    @Test
    fun filterAndSortTransferTasksPinsRunningDownloadsAndUploadsAtTopAndSeparatesCompleted() {
        val input = listOf(
            task("done", TransferStatus.COMPLETED),
            task("paused", TransferStatus.PAUSED),
            task("queued", TransferStatus.QUEUED),
            task("failed", TransferStatus.FAILED),
            task("op_running", TransferStatus.RUNNING, TransferDirection.OPERATION),
            task("dl_running", TransferStatus.RUNNING, TransferDirection.DOWNLOAD),
            task("ul_running", TransferStatus.RUNNING, TransferDirection.UPLOAD),
            task("cancelled", TransferStatus.CANCELLED),
            task("unconfirmed", TransferStatus.UNCONFIRMED)
        )

        val inProgress = filterAndSortTransferTasks(input, TransferStatusTab.IN_PROGRESS)
        assertEquals(
            listOf("dl_running", "ul_running", "op_running", "queued", "unconfirmed", "paused"),
            inProgress.map { it.id }
        )

        val completed = filterAndSortTransferTasks(input, TransferStatusTab.COMPLETED)
        assertEquals(
            listOf("done", "failed", "cancelled"),
            completed.map { it.id }
        )
    }

    @Test
    fun dragTransferSegmentTouchesDetectsFastDiagonalSwipesAcrossTiles() {
        val box = Rect(100f, 100f, 300f, 200f)
        assertTrue(dragTransferSegmentTouches(box, Offset(50f, 50f), Offset(350f, 250f)))
        assertTrue(dragTransferSegmentTouches(box, Offset(150f, 150f), Offset(150f, 150f)))
        assertFalse(dragTransferSegmentTouches(box, Offset(0f, 50f), Offset(50f, 250f)))
    }
}
