package com.synohub.core.dsm

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DsmChatErrorTest {
    @Test fun channelError407IsNotAnAuthenticationBan() {
        val chat = DsmException.fromCode(407, "SYNO.Chat.Channel")
        assertFalse(chat.message.contains("IP"))
        assertTrue(chat.message.contains("407"))
        assertTrue(DsmException.fromCode(407, "SYNO.API.Auth").message.contains("IP"))
    }

    @Test fun chatErrorsDoNotTriggerLoginOtp() {
        assertFalse(DsmException.fromCode(403, "SYNO.Chat.Channel").requiresTwoFactor)
        assertTrue(DsmException.fromCode(403, "SYNO.API.Auth").requiresTwoFactor)
    }
}
