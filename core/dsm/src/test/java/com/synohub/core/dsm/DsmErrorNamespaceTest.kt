package com.synohub.core.dsm

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DsmErrorNamespaceTest {
    @Test fun accountDisabledAndOtpApplyOnlyToAuthentication() {
        assertTrue(DsmException.fromCode(401, "SYNO.API.Auth").message.contains("停用"))
        assertTrue(DsmException.fromCode(403, "SYNO.API.Auth").requiresTwoFactor)
        for (api in listOf("SYNO.FileStation.Upload", "SYNO.Foto.Upload.Item", "SYNO.API.Info", "")) {
            val error = DsmException.fromCode(401, api)
            assertFalse(error.message.contains("停用"))
            assertTrue(error.message.contains("401"))
            assertFalse(DsmException.fromCode(403, api).requiresTwoFactor)
        }
    }

    @Test fun fileUploadExplainsOnlyTheNumericFileErrors() {
        val api = "SYNO.FileStation.Upload"
        val error = DsmException.fromCode(401, api, listOf(407, 408, 411, 1800, 9999, 407))
        for (needle in listOf(api, "文件操作失败", "407 无权", "408 目标文件或目录不存在", "411 目标文件系统只读", "1800 上传缺少 Content-Length", "9999")) {
            assertTrue("missing $needle in ${error.message}", error.message.contains(needle))
        }
        assertTrue(error.message.indexOf("407") == error.message.lastIndexOf("407"))
        assertFalse(DsmException.fromCode(401, "SYNO.Chat.Post", listOf(1800)).message.contains("1800"))
        assertFalse(DsmException.fromCode(401, "SYNO.Foto.Upload.Item", listOf(1800)).message.contains("1800"))
        assertFalse(DsmException.fromCode(1800, "SYNO.FileStation.List").message.contains("Content-Length"))
    }

    @Test fun noRetryForPermissionDenialOrUnspecifiedFileOperationError() {
        for (code in listOf(105, 401, 407)) {
            assertFalse(DsmException.fromCode(code, "SYNO.FileStation.Upload").isSessionInvalid)
        }
        for (code in listOf(106, 107, 119)) {
            assertTrue(DsmException.fromCode(code, "SYNO.FileStation.Upload").isSessionInvalid)
        }
    }

    @Test fun registryFailuresAreNotMisidentifiedAsLoginFailures() {
        val error = runCatching {
            DsmApiRegistry().loadFromJson("""{"success":false,"error":{"code":401}}""")
        }.exceptionOrNull() as DsmException
        assertTrue(error.message.contains("SYNO.API.Info"))
        assertFalse(error.message.contains("停用"))
    }
}
