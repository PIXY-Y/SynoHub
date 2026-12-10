package com.synohub.feature.files

import com.synohub.core.dsm.TransferDirection
import com.synohub.core.dsm.TransferStatus
import org.junit.Assert.*
import org.junit.Test

class GatewayTransferSpeedTest {
    @Test fun legacyUploadDoesNotReportLocalBufferSpeedOrHundredPercentBeforeProviderReply() {
        val upload = TransferDirection.UPLOAD
        assertEquals(Triple(null, null, null), cloudTransferReading(upload, TransferStatus.RUNNING, 94.0, 940L, 103_000_000L, false, ""))
        assertEquals(Triple(null, null, null), cloudTransferReading(upload, TransferStatus.RUNNING, 100.0, 1000L, 0L, false, ""))
        assertEquals(Triple(100.0, 1000L, null), cloudTransferReading(upload, TransferStatus.COMPLETED, 100.0, 1000L, 0L, true, ""))
    }

    @Test fun downloadSpeedComesFromWorkerAndDoesNotShowZeroWhileWriting() {
        val download = TransferDirection.DOWNLOAD
        assertEquals(Triple(25.0, 250L, 100L), cloudTransferReading(download, TransferStatus.RUNNING, 25.0, 250L, 100L, true, ""))
        assertEquals(Triple(null, null, null), cloudTransferReading(download, TransferStatus.RUNNING, 100.0, 1000L, 0L, true, "writing_dsm"))
    }
    @Test fun bothDirectionsUseSourceMountNotFileName() {
        assertEquals(TransferDirection.DOWNLOAD, gatewayDirection("copy [/SynoHub/42/Baidu](/NAS/a) to [/NAS](/dir)"))
        assertEquals(TransferDirection.UPLOAD, gatewayDirection("copy [/NAS/video](/SynoHub/a) to [/SynoHub/42/Quark](/dir)"))
        assertEquals(TransferDirection.OPERATION, gatewayDirection("copy"))
    }

}
