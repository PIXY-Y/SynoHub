package com.synohub.core.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EasyTierCommandBuilderTest {

    @Test
    fun `builds no-tun dhcp command with peers and port forwards`() {
        val cfg = EasyTierConfig(
            enabled = true,
            networkName = "my-nas-net",
            networkSecret = "s3cr3t",
            peers = listOf("tcp://public.easytier.top:11010", "udp://1.2.3.4:11010"),
            nasVirtualIp = "10.126.126.2",
            nasPort = 5000,
            localForwardPort = 15000,
            ipv4 = "",
            extraForwards = listOf(
                PortForwardRule("Jellyfin", 18096, "10.126.126.2", 8096)
            )
        )

        val args = EasyTierCommandBuilder.buildArgs("/data/app/libeasytier_core.so", cfg)

        assertEquals("/data/app/libeasytier_core.so", args[0])
        assertTrue(args.contains("--no-tun"))
        assertTrue(args.contains("--dhcp"))
        assertFalse(args.contains("--ipv4"))
        assertTrue(args.contains("tcp://public.easytier.top:11010"))
        assertTrue(args.contains("udp://1.2.3.4:11010"))
        assertTrue(args.contains("tcp://127.0.0.1:15000/10.126.126.2:5000"))
        assertTrue(args.contains("tcp://127.0.0.1:18096/10.126.126.2:8096"))
    }

    @Test
    fun `uses static ipv4 instead of dhcp when provided`() {
        val cfg = EasyTierConfig(
            enabled = true,
            networkName = "net",
            networkSecret = "sec",
            peers = listOf("tcp://public.easytier.top:11010"),
            nasVirtualIp = "10.126.126.2",
            nasPort = 5001,
            ipv4 = "10.126.126.99/24"
        )

        val args = EasyTierCommandBuilder.buildArgs("/bin/et", cfg)

        assertFalse(args.contains("--dhcp"))
        val idx = args.indexOf("--ipv4")
        assertTrue(idx >= 0)
        assertEquals("10.126.126.99/24", args[idx + 1])
    }

    @Test
    fun `builds v2_6_4 runtime toml with safe flags and redacts secret logs`() {
        val cfg = EasyTierConfig(
            enabled = true,
            networkName = "fixture-home",
            networkSecret = "super-secret-token",
            peers = listOf("wss://relay.example.invalid/"),
            nasVirtualIp = "10.42.0.11",
            nasPort = 5000,
            localForwardPort = 15000,
            ipv4 = "",
            extraForwards = listOf(PortForwardRule("DSM-TLS", 15001, "10.42.0.11", 5001))
        )

        val toml = EasyTierCommandBuilder.buildRuntimeToml(cfg)
        assertTrue(toml.contains("dhcp = true"))
        assertTrue(toml.contains("""listeners = ["udp://0.0.0.0:0"]"""))
        assertTrue(toml.contains("stun_servers = ["))
        assertTrue(toml.contains(""""stun.douyucdn.cn:18000""""))
        assertTrue(toml.contains(""""stun.hitv.com:3478""""))
        assertTrue(toml.contains(""""stun.chat.bilibili.com:3478""""))
        assertTrue(toml.contains(""""211.159.178.231:8489""""))
        assertTrue(toml.contains(""""txt:stun.easytier.cn""""))
        assertFalse(toml.contains("stun.miwifi.com"))
        assertTrue(toml.contains("[[peer]]"))
        assertTrue(toml.contains("""uri = "wss://relay.example.invalid/""""))
        assertTrue(toml.contains("[[port_forward]]"))
        assertTrue(toml.contains("""bind_addr = "127.0.0.1:15000""""))
        assertTrue(toml.contains("""dst_addr = "10.42.0.11:5000""""))
        assertTrue(toml.contains("""bind_addr = "127.0.0.1:15001""""))
        assertTrue(toml.contains("mtu = 1280"))
        assertTrue(toml.contains("no_tun = true"))
        assertTrue(toml.contains("enable_quic_proxy = true"))
        assertTrue(toml.contains("enable_ipv6 = true"))
        assertFalse(toml.contains("enable_kcp_proxy = true"))
        assertTrue(toml.contains("disable_upnp = true"))
        assertTrue(toml.contains("disable_relay_data = true"))
        assertTrue(toml.contains("""relay_network_whitelist = """""))
        assertTrue(toml.contains("relay_all_peer_rpc = false"))

        val args = EasyTierCommandBuilder.buildConfigFileArgs("/bin/et", "/data/easytier/runtime.toml")
        assertEquals(
            listOf("/bin/et", "--config-file", "/data/easytier/runtime.toml", "--rpc-portal", "127.0.0.1:0"),
            args
        )

        val redacted = EasyTierCommandBuilder.sanitizeLogLine(
            "INFO config network_secret=\"super-secret-token\" peer=wss://relay",
            cfg.networkSecret
        )
        assertFalse(redacted.contains("super-secret-token"))
        assertTrue(redacted.contains("***"))
    }
}
