package com.synohub.feature.files

import com.synohub.core.dsm.AppLanguage
import com.synohub.core.dsm.AppLocale
import org.junit.Assert.assertEquals
import org.junit.Test

class FileLabelsLanguageTest {
    @Test fun liveLabelsChangeButFolderAndProviderIdsStayStable() {
        val previous = AppLocale.language.value
        val wasEnglish = AppLocale.isEnglish
        try {
            AppLocale.update(AppLanguage.ZH)
            assertEquals("复制",PickerMode.COPY.label)
            assertEquals("夸克网盘",driverDisplayName("Quark"))
            val folder=driveDownloadFolder("Quark")
            AppLocale.update(AppLanguage.EN)
            assertEquals("Copy",PickerMode.COPY.label)
            assertEquals("Quark Drive",driverDisplayName("Quark"))
            assertEquals(folder,driveDownloadFolder("Quark"))
            assertEquals("SynoHub Recycle Bin",NasInstallPackage.RECYCLE.title)
            AppLocale.update(AppLanguage.ZH)
            assertEquals("SynoHub 回收站",NasInstallPackage.RECYCLE.title)
        } finally { AppLocale.update(previous, if (wasEnglish) "en" else "zh") }
    }
}
