package com.synohub.core.dsm

import com.synohub.core.network.EasyTierLinkStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DisplayLanguageCoverageTest {
    @Test fun switchingLanguageUpdatesStatusLabelsAndFormatsWithoutChangingProtocolIds() {
        val saved = AppLocale.language.value
        val savedEnglish = AppLocale.isEnglish
        try {
            AppLocale.update(AppLanguage.EN)
            assertEquals("Queued", TransferStatus.QUEUED.label)
            assertEquals("Relay (tcp6)", EasyTierLinkStatus.Relay("tcp6").shortLabel())
            assertEquals("1d 1h 3m", DsmFormatters.formatUptime("25:03:00"))
            val api = "SYNO.FileStation.Upload"
            val failure = DsmException.fromCode(401, api, listOf(1805))
            assertEquals(401, failure.code)
            assertTrue(failure.message.orEmpty().contains(api))
            assertTrue(failure.message.orEmpty().contains("Destination exists"))
            AppLocale.update(AppLanguage.ZH)
            assertEquals("排队中", TransferStatus.QUEUED.label)
            assertEquals("中转 (tcp6)", EasyTierLinkStatus.Relay("tcp6").shortLabel())
        } finally {
            // SYSTEM may not yet have been resolved in a plain JVM test process.
            AppLocale.update(saved, if (savedEnglish) "en" else "zh")
        }
    }
}
