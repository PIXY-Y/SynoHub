package com.synohub.core.dsm

import com.synohub.core.network.EasyTierConfig
import com.synohub.core.network.PortForwardRule
import com.synohub.core.network.RoutePreference
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class ProfileImportParserTest {
    @Test fun `direct uplink is a local opt-in not part of shared configuration`() {
        val plain = """{"easyTier":{"networkName":"home","networkSecret":"fixture","nasVirtualIp":"10.48.0.1"}}"""
        val profile = ProfileImportParser.parseAndMerge(plain, ServerProfile()).profile
        assertFalse(profile.easyTier.directUplink)
        val optedIn = profile.copy(easyTier = profile.easyTier.copy(directUplink = true))
        assertTrue(Json.decodeFromString<ServerProfile>(Json.encodeToString(optedIn)).easyTier.directUplink)
        assertFalse(ProfileImportParser.exportJson(optedIn).contains("directUplink"))

        val invite = ProfileImportParser.exportFamilyInvite(optedIn)
        val payload = Base64.getUrlDecoder().decode(invite.removePrefix(ProfileImportParser.INVITE_PREFIX))
        assertFalse(payload.toString(Charsets.UTF_8).contains("directUplink"))
        val incoming = plain.replace("\"easyTier\":{", "\"easyTier\":{\"directUplink\":true,")
        assertFalse(ProfileImportParser.parseAndMerge(incoming, ServerProfile()).profile.easyTier.directUplink)
        val forged = ProfileImportParser.INVITE_PREFIX + Base64.getUrlEncoder().withoutPadding()
            .encodeToString(incoming.toByteArray(Charsets.UTF_8))
        assertFalse(ProfileImportParser.parseAndMerge(forged, ServerProfile()).profile.easyTier.directUplink)
        assertTrue(ProfileImportParser.parseAndMerge(plain, optedIn).profile.easyTier.directUplink)
    }

    @Test fun `login and partial imports keep the paired DSM port independent from LAN`() {
        val fresh = ServerProfile()
        assertEquals(8443, fresh.tunnelNasPortForLogin(8443))
        val input = """{"lanPort":8443,"easyTier":{"enabled":true,"networkName":"home","nasVirtualIp":"10.48.0.1","nasPort":5443}}"""
        val paired = ProfileImportParser.parseAndMerge(input, fresh).profile
        assertEquals(8443, paired.lanPort)
        assertEquals(5443, paired.tunnelNasPortForLogin(5001))
        val partial = ProfileImportParser.parseAndMerge("""{"lanPort":5444,"easyTier":{"enabled":false}}""", paired).profile
        assertEquals(5443, partial.tunnelNasPortForLogin(5444))

        // Existing family codes legitimately omit nasPort=5000, even when their LAN uses 8443.
        val oldJson = """{"lanPort":8443,"easyTier":{"enabled":true,"networkName":"home","nasVirtualIp":"10.48.0.1"}}"""
        val code = ProfileImportParser.INVITE_PREFIX + Base64.getUrlEncoder().withoutPadding()
            .encodeToString(oldJson.toByteArray(Charsets.UTF_8))
        val imported = ProfileImportParser.parseAndMerge(code, fresh).profile
        assertEquals(5000, imported.tunnelNasPortForLogin(imported.lanPort))
    }

    @Test fun `old compact family code restores connection defaults but identical plain JSON stays a patch`() {
        val stale = ServerProfile(
            lanHost = "192.0.2.99", lanPort = 6443, useHttps = true, trustSelfSigned = false,
            username = "recipient", password = "local-pw", deviceId = "local-id", pinnedCertSha256 = "local-pin",
            routePreference = RoutePreference.LAN_ONLY, easyTier = EasyTierConfig(enabled = true,
                networkName = "old", peers = listOf("tcp://public.easytier.top:11010"), nasPort = 5443,
                ipv4 = "10.42.0.99", localForwardPort = 18990)
        )
        val raw = """{"easyTier":{"enabled":true,"networkName":"family","networkSecret":"fixture","nasVirtualIp":"10.42.0.11"}}"""
        fun importCode(json: String) = ProfileImportParser.parseAndMerge(ProfileImportParser.INVITE_PREFIX +
            Base64.getUrlEncoder().withoutPadding().encodeToString(json.toByteArray(Charsets.UTF_8)), stale).profile
        val merged = importCode(raw)
        assertEquals(EasyTierConfig(enabled = true, networkName = "family", networkSecret = "fixture",
            nasVirtualIp = "10.42.0.11"), merged.easyTier)
        assertEquals(RoutePreference.AUTO, merged.routePreference)
        assertEquals("", merged.lanHost)
        assertEquals(5000, merged.lanPort)
        assertFalse(merged.useHttps)
        val tagged = importCode(raw.replaceFirst("{", """{"username":"sender","password":"sender-pw","deviceId":"sender-id","trustSelfSigned":true,"pinnedCertSha256":"sender-pin","""))
        assertEquals(stale.username, tagged.username)
        assertEquals(stale.password, tagged.password)
        assertEquals(stale.deviceId, tagged.deviceId)
        assertEquals(stale.pinnedCertSha256, tagged.pinnedCertSha256)
        assertFalse(tagged.trustSelfSigned)
        val patch = ProfileImportParser.parseAndMerge(raw, stale).profile
        assertEquals(stale.easyTier.peers, patch.easyTier.peers)
        assertEquals(stale.easyTier.ipv4, patch.easyTier.ipv4)
        assertEquals(stale.easyTier.nasPort, patch.easyTier.nasPort)
        assertEquals(stale.routePreference, patch.routePreference)
        assertEquals(stale.lanHost, patch.lanHost)
        assertEquals(stale.lanPort, patch.lanPort)
    }

    @Test fun `family invite replaces stale phone routing while preserving local account and pin`() {
        val sender = ServerProfile(
            lanHost = "192.0.2.10", username = "sender", password = "sender-pw", deviceId = "sender-id",
            pinnedCertSha256 = "sender-pin", routePreference = RoutePreference.EASYTIER_ONLY,
            easyTier = EasyTierConfig(enabled = true, networkName = "family", networkSecret = "fixture-key",
                nasVirtualIp = "10.42.0.11", ipv4 = "10.42.0.21")
        )
        val receiver = ServerProfile(
            lanHost = sender.lanHost, lanPort = 5443, useHttps = true, trustSelfSigned = false,
            username = "recipient", password = "recipient-pw", deviceId = "recipient-id",
            pinnedCertSha256 = "recipient-pin", routePreference = RoutePreference.LAN_ONLY,
            easyTier = EasyTierConfig(enabled = true, networkName = "family",
                peers = listOf("tcp://public.easytier.top:11010"), nasVirtualIp = "10.42.0.77",
                nasPort = 6443, ipv4 = "10.42.0.99")
        )
        val code = ProfileImportParser.exportFamilyInvite(sender)
        val merged = ProfileImportParser.parseAndMerge(code, receiver).profile
        assertEquals(sender.easyTier.peers, merged.easyTier.peers)
        assertEquals(sender.easyTier.copy(ipv4 = ""), merged.easyTier)
        assertEquals(RoutePreference.AUTO, merged.routePreference)
        assertEquals(sender.lanPort, merged.lanPort)
        assertEquals(sender.useHttps, merged.useHttps)
        assertEquals(receiver.trustSelfSigned, merged.trustSelfSigned)
        assertEquals(receiver.username, merged.username)
        assertEquals(receiver.password, merged.password)
        assertEquals(receiver.deviceId, merged.deviceId)
        assertEquals(receiver.pinnedCertSha256, merged.pinnedCertSha256)
        val payload = Base64.getUrlDecoder().decode(code.removePrefix(ProfileImportParser.INVITE_PREFIX))
        val fields = Json.parseToJsonElement(payload.toString(Charsets.UTF_8)).jsonObject
        assertTrue(fields.keys.intersect(setOf("username", "password", "deviceId", "pinnedCertSha256")).isEmpty())
    }


    @Test
    fun `round trips full SynoHub json config`() {
        val original = ServerProfile(
            name = "家里群晖 DS920+",
            useHttps = true,
            trustSelfSigned = true,
            lanHost = "192.0.2.10",
            lanPort = 5001,
            username = "admin",
            password = "pass123",
            routePreference = RoutePreference.AUTO,
            easyTier = EasyTierConfig(
                enabled = true,
                networkName = "home-et",
                networkSecret = "secret-key",
                peers = listOf("tcp://public.easytier.top:11010"),
                nasVirtualIp = "10.126.126.2",
                nasPort = 5001,
                localForwardPort = 15000,
                ipv4 = "",
                extraForwards = listOf(PortForwardRule("Jellyfin", 18096, "10.126.126.2", 8096))
            )
        )

        val exported = ProfileImportParser.exportJson(original)
        val imported = ProfileImportParser.parseAndMerge(exported, ServerProfile()).profile

        assertEquals(original, imported)
    }

    @Test
    fun `partial json import preserves existing base fields`() {
        val base = ServerProfile(
            lanHost = "192.168.1.50",
            lanPort = 5000,
            username = "alice",
            password = "pw"
        )
        val partialJson = """
            {
              "easyTier": {
                "networkName": "my-net",
                "networkSecret": "sec",
                "nasVirtualIp": "10.144.144.2"
              }
            }
        """.trimIndent()

        val result = ProfileImportParser.parseAndMerge(partialJson, base).profile

        assertEquals("192.168.1.50", result.lanHost)
        assertEquals("alice", result.username)
        assertTrue(result.easyTier.enabled)
        assertEquals("my-net", result.easyTier.networkName)
        assertEquals("sec", result.easyTier.networkSecret)
        assertEquals("10.144.144.2", result.easyTier.nasVirtualIp)
    }

    @Test
    fun `parses EasyTier TOML and keeps phone ipv4 empty for DHCP`() {
        val toml = """
            # NAS EasyTier config
            ipv4 = "10.126.126.2/24"

            [network_identity]
            network_name = "syno-mesh"
            network_secret = "p2p-secret"

            [[peer]]
            uri = "tcp://public.easytier.top:11010"

            [[peer]]
            uri = "udp://relay.example.com:11010"
        """.trimIndent()

        val base = ServerProfile(
            lanHost = "192.0.2.8",
            easyTier = EasyTierConfig(ipv4 = "10.126.126.99")
        )
        val parsed = ProfileImportParser.parseAndMerge(toml, base).profile

        assertTrue(parsed.easyTier.enabled)
        assertEquals("syno-mesh", parsed.easyTier.networkName)
        assertEquals("p2p-secret", parsed.easyTier.networkSecret)
        assertEquals("10.126.126.2", parsed.easyTier.nasVirtualIp)
        assertEquals("", parsed.easyTier.ipv4)
        assertEquals(
            listOf("tcp://public.easytier.top:11010", "udp://relay.example.com:11010"),
            parsed.easyTier.peers
        )
    }

    @Test
    fun `parses EasyTier CLI command cleanly`() {
        val cli = """
            easytier-core -i 10.126.126.5/24 --network-name "my nas net" --network-secret 's3cr3t' -p tcp://public.easytier.top:11010,udp://2.2.2.2:11010
        """.trimIndent()

        val parsed = ProfileImportParser.parseAndMerge(cli, ServerProfile()).profile

        assertTrue(parsed.easyTier.enabled)
        assertEquals("my nas net", parsed.easyTier.networkName)
        assertEquals("s3cr3t", parsed.easyTier.networkSecret)
        assertEquals("10.126.126.5", parsed.easyTier.nasVirtualIp)
        assertEquals("", parsed.easyTier.ipv4)
        assertFalse(parsed.easyTier.peers.isEmpty())
        assertEquals(
            listOf("tcp://public.easytier.top:11010", "udp://2.2.2.2:11010"),
            parsed.easyTier.peers
        )
    }

    @Test
    fun `family invite strips credentials and parses from surrounding chat message`() {
        val husbandProfile = ServerProfile(
            name = "我们家群晖",
            lanHost = "192.0.2.10",
            lanPort = 5000,
            username = "husband",
            password = "secret-password",
            deviceId = "DID_123",
            easyTier = EasyTierConfig(
                enabled = true,
                networkName = "home-et",
                networkSecret = "et-sec",
                nasVirtualIp = "10.126.126.2",
                ipv4 = "10.126.126.99"
            )
        )

        val inviteToken = ProfileImportParser.exportFamilyInvite(husbandProfile)
        assertTrue(inviteToken.startsWith(ProfileImportParser.INVITE_PREFIX))

        val wechatMsg = "老婆你复制这条，打开 SynoHub 点粘贴家人邀请口令就行：\n$inviteToken\n然后输你自己的账号密码登录！"
        val wifeBase = ServerProfile(username = "wife", password = "wife-pw")
        val merged = ProfileImportParser.parseAndMerge(wechatMsg, wifeBase).profile

        assertEquals("我们家群晖", merged.name)
        assertEquals("wife", merged.username)
        assertEquals("wife-pw", merged.password)
        assertEquals("", merged.deviceId)
        assertTrue(merged.easyTier.enabled)
        assertEquals("home-et", merged.easyTier.networkName)
        assertEquals("et-sec", merged.easyTier.networkSecret)
        assertEquals("10.126.126.2", merged.easyTier.nasVirtualIp)
        assertEquals("", merged.easyTier.ipv4)
    }

    @Test
    fun `parses client provisioning TOML with dhcp and routes array`() {
        val clientToml = """
            # SynoHub provision client profile
            dhcp = true
            routes = ["10.42.0.11/32"]
            nas_port = 5000

            [[peer]]
            uri = "wss://relay.example.invalid/"

            [network_identity]
            network_name = "fixture-home-a1b2"
            network_secret = "secret-token-value"
        """.trimIndent()

        val parsed = ProfileImportParser.parseAndMerge(clientToml, ServerProfile()).profile

        assertTrue(parsed.easyTier.enabled)
        assertEquals("fixture-home-a1b2", parsed.easyTier.networkName)
        assertEquals("secret-token-value", parsed.easyTier.networkSecret)
        assertEquals("10.42.0.11", parsed.easyTier.nasVirtualIp)
        assertEquals(5000, parsed.easyTier.nasPort)
        assertEquals("", parsed.easyTier.ipv4)
        assertEquals(listOf("wss://relay.example.invalid/"), parsed.easyTier.peers)
    }

    @Test
    fun `prefers routes NAS target over client ipv4 in mobile EasyTier TOML`() {
        val phoneToml = """
            # Phone client TOML where ipv4 is the phone's own overlay IP (.21) and routes points to the NAS (.11)
            instance_name = "android-phone"
            ipv4 = "10.42.0.21/24"
            dhcp = false
            routes = ["10.42.0.11/32"]

            [[peer]]
            uri = "wss://relay.example.invalid/"

            [network_identity]
            network_name = "fixture-home-a1b2"
            network_secret = "sec-abc"
        """.trimIndent()

        val parsed = ProfileImportParser.parseAndMerge(phoneToml, ServerProfile()).profile

        assertEquals("10.42.0.11", parsed.easyTier.nasVirtualIp)
        assertEquals("", parsed.easyTier.ipv4)
    }
}
