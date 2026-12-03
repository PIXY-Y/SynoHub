package com.synohub.feature.downloads

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.synohub.core.dsm.*
import org.junit.Rule
import org.junit.Test

class TransferSpeedUiTest {
    @get:Rule val ui = createComposeRule()

    @Test fun runningRowsShowMeasuredRatesWithoutRequiringFileSizeAndDropStaleSpeeds() {
        val cloud = TransferTask("sample", "Example", TransferDirection.OPERATION, 0, 0, null,
            TransferStatus.RUNNING, "", source = OperationSource.CLOUD_GATEWAY, bytesKnown = false)
        val row = mutableStateOf(cloud)
        ui.setContent { MaterialTheme { TransferTaskCard(row.value, {}, {}, {}) } }
        ui.onNodeWithText(bi("传输速度 —", "Transfer speed —")).assertIsDisplayed()
        ui.runOnIdle { row.value = cloud.copy(rateBytesPerSec = 131072) }
        ui.onNodeWithText(bi("传输速度 128.0 KB/s", "Transfer speed 128.0 KB/s")).assertIsDisplayed()
        ui.runOnIdle { row.value = cloud.copy(source = OperationSource.BT, downloadBytesPerSec = 1048576, uploadBytesPerSec = 0) }
        ui.onNodeWithText(bi("下载 1.0 MB/s   上传 0 B/s", "Download 1.0 MB/s   Upload 0 B/s")).assertIsDisplayed()
        ui.runOnIdle { row.value = row.value.copy(status = TransferStatus.PAUSED) }
        ui.onNodeWithText("MB/s", substring = true).assertDoesNotExist()
    }
}
