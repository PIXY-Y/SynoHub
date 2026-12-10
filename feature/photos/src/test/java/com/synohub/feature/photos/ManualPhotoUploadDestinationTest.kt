package com.synohub.feature.photos

import java.time.YearMonth
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ManualPhotoUploadDestinationTest {
    @Test fun implicitDestinationUsesTheCaptureMonthOtherwiseTheUploadMonth() {
        val now = YearMonth.of(2026, 12)
        val taken = exifCaptureMonth("2023:02:28 23:59:09")
        assertEquals("/home/Photos/PhotoLibrary/2023/02", manualUploadDestination(PhotoSpace.PERSONAL, null, taken, now))
        assertEquals("/photo/PhotoLibrary/2026/12", manualUploadDestination(PhotoSpace.SHARED, null, null, now))
        assertEquals("/photo/PhotoLibrary", manualUploadDestination(PhotoSpace.SHARED, "/photo/PhotoLibrary", taken, now))
        assertEquals("/home/Photos", manualUploadDestination(PhotoSpace.PERSONAL, "/home/Photos", taken, now))
        assertNull(exifCaptureMonth("0000:00:00 00:00:00"))
    }

    @Test fun compactVideoTimestampUsesThePhoneCalendarMonthAcrossMidnight() {
        val zone = ZoneId.of("Asia/Hong_Kong")
        assertEquals(YearMonth.of(2026, 12), videoCaptureMonth("20261130T230000.000Z", zone))
        assertNull(videoCaptureMonth("unknown", zone))
    }

    @Test fun zoomChangesColumnsAndClampsToUsableRange() {
        assertEquals(2, photoPreviewColumnCount(3, 10f))
        assertEquals(3, photoPreviewColumnCount(3, 1f))
        assertEquals(10, photoPreviewColumnCount(5, .1f))
    }
}
