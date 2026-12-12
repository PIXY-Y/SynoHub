package com.synohub.core.network

/**
 * Builds CLI arguments for `easytier-core` in `--no-tun` userspace mode so Android's
 * system VPN slot remains untouched for Clash/v2ray/etc.
 */
object EasyTierCommandBuilder {

    fun buildArgs(binaryPath: String, config: EasyTierConfig): List<String> {
        require(config.networkName.isNotBlank()) { "EasyTier networkName must not be blank" }
        require(config.nasVirtualIp.isNotBlank()) { "EasyTier nasVirtualIp must not be blank" }

        val args = mutableListOf(
            binaryPath,
            "--no-tun",
            "--network-name", config.networkName.trim(),
            "--network-secret", config.networkSecret,
            "--rpc-portal", "127.0.0.1:0"
        )

        if (config.ipv4.isBlank()) {
            args += "--dhcp"
        } else {
            args += listOf("--ipv4", config.ipv4.trim())
        }

        config.peers
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .forEach { peer ->
                args += listOf("--peers", peer)
            }

        args += listOf(
            "--port-forward",
            "tcp://127.0.0.1:${config.localForwardPort}/${config.nasVirtualIp.trim()}:${config.nasPort}"
        )

        config.extraForwards.forEach { rule ->
            args += listOf(
                "--port-forward",
                "tcp://127.0.0.1:${rule.localPort}/${rule.remoteHost.trim()}:${rule.remotePort}"
            )
        }

        return args
    }

    // v2.6.4 reads the RPC bind address from the CLI, not the instance TOML.
    fun buildConfigFileArgs(binaryPath: String, configFilePath: String): List<String> =
        listOf(binaryPath, "--config-file", configFilePath, "--rpc-portal", "127.0.0.1:0")

    /**
     * Generates a v2.6.4 TOML config so flags like `disable_relay_data`, dynamic IPv4+IPv6 UDP
     * listeners and loopback `[[port_forward]]` apply accurately
     * while keeping credentials out of `/proc/<pid>/cmdline`.
     */
    fun buildRuntimeToml(config: EasyTierConfig): String {
        require(config.networkName.isNotBlank()) { "EasyTier networkName must not be blank" }
        require(config.nasVirtualIp.isNotBlank()) { "EasyTier nasVirtualIp must not be blank" }

        val sb = StringBuilder()
        sb.appendLine("""instance_name = "synohub"""")
        if (config.ipv4.isBlank()) {
            sb.appendLine("dhcp = true")
        } else {
            sb.appendLine("dhcp = false")
            sb.appendLine("""ipv4 = "${escapeToml(config.ipv4.trim())}"""")
        }
        sb.appendLine("""listeners = ["udp://0.0.0.0:0"]""")
        sb.appendLine("stun_servers = [")
        sb.appendLine("""    "stun.douyucdn.cn:18000",""")
        sb.appendLine("""    "stun.hitv.com:3478",""")
        sb.appendLine("""    "stun.chat.bilibili.com:3478",""")
        sb.appendLine("""    "211.159.178.231:8489",""")
        sb.appendLine("""    "txt:stun.easytier.cn",""")
        sb.appendLine("]")
        sb.appendLine()

        config.peers
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .forEach { peer ->
                sb.appendLine("[[peer]]")
                sb.appendLine("""uri = "${escapeToml(peer)}"""")
                sb.appendLine()
            }

        sb.appendLine("[[port_forward]]")
        sb.appendLine("""proto = "tcp"""")
        sb.appendLine("""bind_addr = "127.0.0.1:${config.localForwardPort}"""")
        sb.appendLine("""dst_addr = "${escapeToml(config.nasVirtualIp.trim())}:${config.nasPort}"""")
        sb.appendLine()

        config.extraForwards.forEach { rule ->
            sb.appendLine("[[port_forward]]")
            sb.appendLine("""proto = "tcp"""")
            sb.appendLine("""bind_addr = "127.0.0.1:${rule.localPort}"""")
            sb.appendLine("""dst_addr = "${escapeToml(rule.remoteHost.trim())}:${rule.remotePort}"""")
            sb.appendLine()
        }

        sb.appendLine("[network_identity]")
        sb.appendLine("""network_name = "${escapeToml(config.networkName.trim())}"""")
        sb.appendLine("""network_secret = "${escapeToml(config.networkSecret)}"""")
        sb.appendLine()

        sb.appendLine("[flags]")
        sb.appendLine("mtu = 1280")
        sb.appendLine("no_tun = true")
        sb.appendLine("enable_quic_proxy = true")
        sb.appendLine("enable_ipv6 = true")
        sb.appendLine("disable_p2p = false")
        sb.appendLine("p2p_only = false")
        sb.appendLine("disable_upnp = true")
        sb.appendLine("disable_relay_data = true")
        sb.appendLine("""relay_network_whitelist = """"")
        sb.appendLine("relay_all_peer_rpc = false")

        return sb.toString()
    }

    fun sanitizeLogLine(line: String, secret: String): String {
        var sanitized = line
        if (secret.isNotBlank()) {
            sanitized = sanitized.replace(secret, "***")
        }
        return sanitized.replace(
            Regex("""(network_secret\s*[:=]\s*["']?)[^\s,"'}]+(["']?)""", RegexOption.IGNORE_CASE),
            "$1***$2"
        )
    }

    private fun escapeToml(value: String): String =
        value.replace("\\", "\\\\").replace("\"", "\\\"")
}
