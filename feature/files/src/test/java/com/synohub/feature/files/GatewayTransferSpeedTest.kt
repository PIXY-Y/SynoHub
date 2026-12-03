package com.synohub.feature.files

import com.synohub.core.dsm.TransferDirection
import com.synohub.core.dsm.TransferStatus
import org.junit.Assert.*
import org.junit.Test

class GatewayTransferSpeedTest {
    @Test fun bothDirectionsUseSourceMountNotFileName() {
        assertEquals(TransferDirection.DOWNLOAD, gatewayDirection("copy [/SynoHub/42/Baidu](/NAS/a) to [/NAS](/dir)"))
        assertEquals(TransferDirection.UPLOAD, gatewayDirection("copy [/NAS/video](/SynoHub/a) to [/SynoHub/42/Quark](/dir)"))
        assertEquals(TransferDirection.OPERATION, gatewayDirection("copy"))
    }

    @Test fun measuresPerTaskFromNasProgressWithoutMistakingGapsOrRetriesForSpeed() {
        var now = 1_000_000_000L
        val rates = GatewayTransferSpeed { now }
        val run = TransferStatus.RUNNING
        assertNull(rates.sample("a", run, 80_000_000, 0.0))
        now += 4_000_000_000
        assertEquals(2_000_000L, rates.sample("a", run, 80_000_000, 10.0))
        assertNull(rates.sample("b", run, 80_000_000, 40.0))
        now += 3_500_000_000
        assertEquals(0L, rates.sample("a", run, 80_000_000, 10.0))
        assertNull(rates.sample("b", run, 80_000_000, 0.0))
        now += 30_000_000_000
        assertNull(rates.sample("a", run, 80_000_000, 80.0))
        rates.retain(emptySet())
        now += 3_500_000_000
        assertNull(rates.sample("a", run, 80_000_000, 90.0))
        assertNull(rates.sample("a", run, null, 90.0))
        assertNull(rates.sample("a", TransferStatus.COMPLETED, 80_000_000, 100.0))
    }
}
