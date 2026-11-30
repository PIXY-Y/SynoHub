package com.synohub.feature.dsmweb

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatMemberListTest {
    @Test fun onlyNamedChannelsOtherThanGeneralOfferDisjoin() {
        val channel = ChatChannel(20L, "fixture", "public", "", 0, 0L, 1, false, emptyList())
        assertTrue(channel.supportsLeave)
        assertTrue(channel.copy(type = "private").supportsLeave)
        assertTrue(channel.copy(channelId = 2L).supportsLeave)
        assertFalse(channel.copy(channelId = 1L).supportsLeave)
        for (type in listOf("direct", "anonymous", "chatbot", "synobot")) {
            assertFalse(channel.copy(type = type).supportsLeave)
        }
    }

    @Test fun builtInChannelsAndBotConversationsDoNotOfferClose() {
        val channel = ChatChannel(10L, "test", "public", "", 0, 0L, 1, false, emptyList())
        assertTrue(channel.supportsClose)
        assertFalse(channel.copy(channelId = 1L).supportsClose)
        assertFalse(channel.copy(channelId = 2L).supportsClose)
        assertFalse(channel.copy(type = "synobot").supportsClose)
        assertFalse(channel.copy(type = "chatbot").supportsClose)
    }

    @Test fun channelMemberGetUsesUserIdsNotTheGlobalDirectory() {
        val data = Json.parseToJsonElement("""{"user_ids":[6,9,6],"users":[{"user_id":99}]}""").jsonObject
        assertEquals(listOf(6L, 9L), parseChannelMemberIds(data))
    }

    @Test fun distinguishesAnEmptyChannelFromAnUnexpectedResponse() {
        assertEquals(emptyList<Long>(), parseChannelMemberIds(Json.parseToJsonElement("""{"user_ids":[]}""").jsonObject))
        assertThrows(IllegalStateException::class.java) {
            parseChannelMemberIds(Json.parseToJsonElement("""{}""").jsonObject)
        }
    }
}
