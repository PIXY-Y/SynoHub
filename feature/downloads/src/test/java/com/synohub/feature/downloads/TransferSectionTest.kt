package com.synohub.feature.downloads

import com.synohub.core.dsm.OperationSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TransferSectionTest {
    @Test fun everySourceBelongsToExactlyOneSectionIncludingExistingNasJobs() {
        val sections = TransferSection.entries
        OperationSource.entries.forEach { source ->
            assertEquals(listOf(TransferSection.forSource(source)), sections.filter { source in it.sources })
        }
        assertEquals(
            setOf(OperationSource.CLOUD_GATEWAY, OperationSource.CLOUD_UPLOAD, OperationSource.CLOUD_DOWNLOAD),
            TransferSection.CLOUD.sources
        )
        assertEquals(TransferSection.OPERATIONS, TransferSection.forSource(OperationSource.ARCHIVE))
        assertTrue(OperationSource.ARCHIVE !in TransferSection.NAS.sources)
        assertEquals(TransferSection.BT, TransferSection.forSource(OperationSource.BT))
        assertEquals(TransferSection.NAS, TransferSection.forSource(OperationSource.PHOTO_BACKUP))
    }
}
