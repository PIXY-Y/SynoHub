package com.synohub.core.dsm

import com.synohub.core.network.CONNECT_BOOTSTRAP_PEERS
import com.synohub.core.network.EasyTierConfig
import com.synohub.core.network.PortForwardRule
import com.synohub.core.network.RoutePreference
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class StoredBootstrapUpgradeTest {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val retired = "tcp://public.easytier.top:11010"
    private val retiredV4 = listOf("tcp://dreamlife.indevs.in:11010", "wss://easytier-us.slarker.me:11011")
    private val tunnel = EasyTierConfig(
        enabled = true, networkName = "test-network", networkSecret = "test-secret", peers = listOf(retired),
        nasVirtualIp = "10.99.0.8", nasPort = 5043, localForwardPort = 15443, ipv4 = "10.99.0.9/24",
        extraForwards = listOf(PortForwardRule("chat", 18081, "10.99.0.8", 8081))
    )
    private val phone = ServerProfile(name = "fixture", useHttps = true, trustSelfSigned = false,
        pinnedCertSha256 = "fixture-pin", lanPort = 5001, username = "first", password = "saved-password",
        deviceId = "trusted-device", routePreference = RoutePreference.EASYTIER_ONLY, easyTier = tunnel)
    private fun updated(p: ServerProfile) = p.copy(easyTier = p.easyTier.copy(peers = CONNECT_BOOTSTRAP_PEERS))

    @Test fun coldRestoreMigratesActiveAndEverySavedPairAndWritesOnlyOnce() {
        val second = phone.copy(lanHost = "second.test", username = "other", password = "other-password",
            easyTier = tunnel.copy(enabled = false, networkName = "another", networkSecret = "another-secret"))
        val thirdV4 = phone.copy(lanHost = "third.test", username = "v4user", password = "pw",
            easyTier = tunnel.copy(peers = retiredV4))
        val custom = phone.copy(easyTier = tunnel.copy(peers = listOf("tcp://self.example:4000")))
        var activeRaw = json.encodeToString(phone)
        var savedRaw = json.encodeToString(listOf(second, thirdV4, custom, phone))
        var writes = 0
        val restored = restoreStoredProfiles(json, activeRaw, savedRaw) { changed, saved ->
            writes++; activeRaw = requireNotNull(changed); savedRaw = requireNotNull(saved)
        }
        assertEquals(updated(phone), restored.first)
        assertEquals(listOf(updated(second), updated(thirdV4), custom, updated(phone)), restored.second)
        assertEquals(1, writes)
        val secondBoot = restoreStoredProfiles(json, activeRaw, savedRaw) { _, _ -> fail("wrote again") }
        assertEquals(restored, secondBoot)
    }

    @Test fun mixedCustomIncompleteAndSerializationDefaultAreUntouched() {
        val untouched = listOf(tunnel.copy(peers = listOf(retired, "tcp://self.example:4000")),
            tunnel.copy(peers = listOf("$retired/")), tunnel.copy(peers = emptyList()),
            tunnel.copy(networkName = ""), tunnel.copy(networkSecret = ""), tunnel.copy(nasVirtualIp = ""))
            .map { phone.copy(easyTier = it) }
        val missingPeers = """{"easyTier":{"enabled":true,"networkName":"n","networkSecret":"s","nasVirtualIp":"10.99.0.8"}}"""
        val restored = restoreStoredProfiles(json, missingPeers, json.encodeToString(untouched)) { _, _ -> fail("unexpected write") }
        assertEquals(CONNECT_BOOTSTRAP_PEERS, restored.first!!.easyTier.peers)
        assertEquals(untouched, restored.second)
    }

    @Test fun loggedOutStillUpdatesSavedAccountsAndOldActiveOnlyStoreStillSeedsPicker() {
        val (current, saved) = restoreStoredProfiles(json, null, json.encodeToString(listOf(phone))) { changed, accounts ->
            assertNull(changed); assertEquals(listOf(updated(phone)), json.decodeFromString<List<ServerProfile>>(accounts!!))
        }
        assertNull(current); assertEquals(listOf(updated(phone)), saved)
        val legacy = restoreStoredProfiles(json, json.encodeToString(phone), null) { changed, accounts ->
            assertNotNull(changed); assertNotNull(accounts)
        }
        assertEquals(listOf(updated(phone)), legacy.second)
    }
}
