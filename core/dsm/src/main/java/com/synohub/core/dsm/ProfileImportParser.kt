package com.synohub.core.dsm

import com.synohub.core.network.EasyTierConfig
import com.synohub.core.network.PortForwardRule
import com.synohub.core.network.RoutePreference
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.util.Base64

data class ProfileImportResult(
    val profile: ServerProfile,
    val summary: String
)

object ProfileImportParser {

    const val INVITE_PREFIX = "synohub://join/"
    private val INVITE_REGEX = Regex("""synohub://join/([A-Za-z0-9_-]+)""")

    private val prettyJson = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    // A device must opt in locally; importing a connection must never opt it out of its VPN.
    private fun portableEasyTier(config: EasyTierConfig): JsonObject =
        JsonObject(prettyJson.encodeToJsonElement(config).jsonObject - "directUplink")

    fun exportJson(profile: ServerProfile): String {
        val root = prettyJson.encodeToJsonElement(profile).jsonObject
        return prettyJson.encodeToString(JsonObject(root + ("easyTier" to portableEasyTier(profile.easyTier))))
    }

    fun exportFamilyInvite(profile: ServerProfile): String {
        // Existing clients merge onto the recipient's profile. An omitted default leaves a
        // stale peer, static phone IP, route or port in place. Send the connection explicitly.
        val rawJson = buildJsonObject {
            put("name", profile.name)
            put("lanHost", profile.lanHost)
            put("lanPort", profile.lanPort)
            put("useHttps", profile.useHttps)
            // Retain a recipient's stricter TLS policy and never export a device's pin or login.
            if (!profile.trustSelfSigned) put("trustSelfSigned", false)
            put("routePreference", RoutePreference.AUTO.name)
            put("easyTier", portableEasyTier(profile.easyTier.copy(ipv4 = "")))
        }.toString()
        val token = Base64.getUrlEncoder()
            .withoutPadding()
            .encodeToString(rawJson.toByteArray(Charsets.UTF_8))
        return "$INVITE_PREFIX$token"
    }

    fun parseAndMerge(rawText: String, base: ServerProfile): ProfileImportResult {
        val text = rawText.trim()
        require(text.isNotEmpty()) { bi("配置内容为空", "Configuration is empty") }

        INVITE_REGEX.find(text)?.let { match ->
            val decoded = Base64.getUrlDecoder()
                .decode(match.groupValues[1])
                .toString(Charsets.UTF_8)
            val parsed = parseJson(decoded, base, familyInvite = true)
            return parsed.copy(
                summary = bi("已导入家人共享配置（${parsed.profile.name}），直接输入你的群晖账号密码登录即可",
                    "Imported the shared configuration for ${parsed.profile.name}. Sign in with your own DSM account.")
            )
        }

        return when {
            text.startsWith("{") -> parseJson(text, base)
            looksLikeCli(text) -> parseCli(text, base)
            looksLikeEnvOrCompose(text) -> parseEnvOrCompose(text, base)
            looksLikeToml(text) -> parseToml(text, base)
            else -> throw IllegalArgumentException(
                bi("未识别的配置格式，请导入 SynoHub JSON、EasyTier TOML、Compose YAML 或 easytier-core 启动命令",
                    "Unknown configuration format. Import SynoHub JSON, EasyTier TOML, Compose YAML or an easytier-core command.")
            )
        }
    }

    private fun looksLikeCli(text: String): Boolean =
        text.contains("--network-name") || text.contains("easytier-core")

    private fun looksLikeEnvOrCompose(text: String): Boolean =
        text.contains("ET_NETWORK_NAME") || (text.contains("easytier") && text.contains("services:"))

    private fun looksLikeToml(text: String): Boolean =
        text.contains("network_name") || text.contains("[[peer]]") || text.contains("[network_identity]")

    private fun parseJson(text: String, recipient: ServerProfile, familyInvite: Boolean = false): ProfileImportResult {
        val root = prettyJson.parseToJsonElement(text).jsonObject
        val etObj = root["easyTier"] as? JsonObject
        // Old family codes described a whole NAS connection but omitted its default values.
        // A plain JSON import (or an invite without a network/target) remains a partial edit.
        val fullInvite = familyInvite && !etObj?.optString("networkName").isNullOrBlank() &&
            !etObj?.optString("nasVirtualIp").isNullOrBlank()
        val base = if (fullInvite) ServerProfile() else recipient

        val lanPort = root.optInt("lanPort") ?: base.lanPort
        val mergedEt = if (etObj != null) {
            val networkName = etObj.optString("networkName") ?: base.easyTier.networkName
            val nasVirtualIp = etObj.optString("nasVirtualIp") ?: base.easyTier.nasVirtualIp
            val explicitEnabled = etObj.optBool("enabled")
            val enabled = explicitEnabled ?: (networkName.isNotBlank() && nasVirtualIp.isNotBlank())

            val peers = etObj["peers"]?.jsonArray
                ?.mapNotNull { it.jsonPrimitive.content.trim().takeIf(String::isNotEmpty) }
                ?: base.easyTier.peers

            val extraForwards = etObj["extraForwards"]?.jsonArray?.mapNotNull { el ->
                val obj = el.jsonObject
                val remoteHost = obj.optString("remoteHost") ?: return@mapNotNull null
                val remotePort = obj.optInt("remotePort") ?: return@mapNotNull null
                val localPort = obj.optInt("localPort") ?: return@mapNotNull null
                PortForwardRule(
                    name = obj.optString("name").orEmpty().ifBlank { "服务:$remotePort" },
                    localPort = localPort,
                    remoteHost = remoteHost,
                    remotePort = remotePort
                )
            } ?: base.easyTier.extraForwards

            base.easyTier.copy(
                enabled = enabled,
                networkName = networkName,
                networkSecret = etObj.optString("networkSecret") ?: base.easyTier.networkSecret,
                peers = peers.ifEmpty { EasyTierConfig().peers },
                nasVirtualIp = nasVirtualIp,
                nasPort = etObj.optInt("nasPort") ?: if (familyInvite) EasyTierConfig().nasPort else base.tunnelNasPortForLogin(lanPort),
                localForwardPort = etObj.optInt("localForwardPort") ?: base.easyTier.localForwardPort,
                ipv4 = etObj.optString("ipv4") ?: base.easyTier.ipv4,
                extraForwards = extraForwards
            )
        } else {
            base.easyTier
        }

        val routePref = root.optString("routePreference")?.let { raw ->
            RoutePreference.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }
        } ?: base.routePreference

        val merged = recipient.copy(
            name = root.optString("name") ?: base.name,
            useHttps = root.optBool("useHttps") ?: base.useHttps,
            trustSelfSigned = if (familyInvite) recipient.trustSelfSigned && root.optBool("trustSelfSigned") != false
                else root.optBool("trustSelfSigned") ?: base.trustSelfSigned,
            lanHost = root.optString("lanHost") ?: base.lanHost,
            lanPort = lanPort,
            username = if (familyInvite) recipient.username else root.optString("username")?.takeIf { it.isNotEmpty() } ?: base.username,
            password = if (familyInvite) recipient.password else root.optString("password")?.takeIf { it.isNotEmpty() } ?: base.password,
            deviceId = if (familyInvite) recipient.deviceId else root.optString("deviceId")?.takeIf { it.isNotEmpty() } ?: base.deviceId,
            routePreference = routePref,
            easyTier = mergedEt
        )

        return ProfileImportResult(
            profile = merged,
            summary = if (merged.easyTier.enabled) bi("已导入 SynoHub JSON 配置（含 EasyTier）", "Imported SynoHub JSON with EasyTier")
                else bi("已导入 SynoHub JSON 配置", "Imported SynoHub JSON")
        )
    }

    private fun parseCli(text: String, base: ServerProfile): ProfileImportResult {
        val tokens = tokenizeCli(text.replace("\\\r\n", " ").replace("\\\n", " "))
        var networkName = base.easyTier.networkName
        var networkSecret = base.easyTier.networkSecret
        var nasVirtualIp = base.easyTier.nasVirtualIp
        val parsedPeers = mutableListOf<String>()

        var i = 0
        while (i < tokens.size) {
            val tok = tokens[i]
            val (flag, inlineValue) = if (tok.startsWith("--") && tok.contains('=')) {
                tok.substringBefore('=') to tok.substringAfter('=')
            } else {
                tok to null
            }

            fun takeValue(): String? {
                if (inlineValue != null) return inlineValue
                if (i + 1 < tokens.size && !tokens[i + 1].startsWith("-")) {
                    i++
                    return tokens[i]
                }
                return null
            }

            when (flag) {
                "--network-name" -> takeValue()?.let { networkName = it }
                "--network-secret" -> takeValue()?.let { networkSecret = it }
                "-p", "--peers" -> {
                    takeValue()?.split(',')
                        ?.map { it.trim() }
                        ?.filter { it.isNotEmpty() }
                        ?.let { parsedPeers.addAll(it) }
                }
                "-i", "--ipv4" -> {
                    takeValue()?.let { nasVirtualIp = stripCidr(it) }
                }
            }
            i++
        }

        val merged = base.copy(
            easyTier = base.easyTier.copy(
                enabled = true,
                networkName = networkName,
                networkSecret = networkSecret,
                nasVirtualIp = nasVirtualIp,
                peers = parsedPeers.ifEmpty { base.easyTier.peers },
                ipv4 = ""
            )
        )
        return ProfileImportResult(
            profile = merged,
            summary = bi("已从 EasyTier 命令导入（群晖虚拟 IP: ${nasVirtualIp.ifBlank { "未指定" }}，本机走 DHCP）",
                "Imported EasyTier command (NAS overlay IP: ${nasVirtualIp.ifBlank { "unspecified" }}; this device uses DHCP)")
        )
    }

    private fun parseEnvOrCompose(text: String, base: ServerProfile): ProfileImportResult {
        var networkName = base.easyTier.networkName
        var networkSecret = base.easyTier.networkSecret
        var nasVirtualIp = base.easyTier.nasVirtualIp
        val parsedPeers = mutableListOf<String>()

        val envRegex = Regex("""(?:^|[\s-])(ET_NETWORK_NAME|ET_NETWORK_SECRET|ET_IPV4|ET_PEERS)\s*[:=]\s*["']?([^"'\r\n]+?)["']?\s*$""")
        for (rawLine in text.lines()) {
            val line = rawLine.trim().substringBefore(" #")
            val match = envRegex.find(line) ?: continue
            val value = match.groupValues[2].trim().trimEnd(',', '"', '\'')
            when (match.groupValues[1]) {
                "ET_NETWORK_NAME" -> networkName = value
                "ET_NETWORK_SECRET" -> networkSecret = value
                "ET_IPV4" -> nasVirtualIp = stripCidr(value)
                "ET_PEERS" -> value.split(',').map { it.trim() }.filter { it.isNotEmpty() }.forEach { parsedPeers += it }
            }
        }

        val merged = base.copy(
            easyTier = base.easyTier.copy(
                enabled = true,
                networkName = networkName,
                networkSecret = networkSecret,
                nasVirtualIp = nasVirtualIp,
                peers = parsedPeers.distinct().ifEmpty { base.easyTier.peers },
                ipv4 = ""
            )
        )
        return ProfileImportResult(
            profile = merged,
            summary = bi("已从 Compose / 环境变量导入（网络: ${networkName.ifBlank { "未命名" }}，本机走 DHCP）",
                "Imported Compose / environment settings (network: ${networkName.ifBlank { "unnamed" }}; this device uses DHCP)")
        )
    }

    private fun parseToml(text: String, base: ServerProfile): ProfileImportResult {
        val activeLines = text.lines()
            .map { line ->
                val hashIdx = indexOfUnquotedHash(line)
                if (hashIdx >= 0) line.substring(0, hashIdx) else line
            }
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        val cleanToml = activeLines.joinToString("\n")
        var networkName = base.easyTier.networkName
        var networkSecret = base.easyTier.networkSecret
        var explicitNasIp = ""
        var routeHostIp = ""
        var tomlIpv4 = ""
        var nasPort = base.easyTier.nasPort
        val parsedPeers = mutableListOf<String>()

        for (line in activeLines) {
            extractQuotedValue(line, "network_name")?.let { networkName = it }
            extractQuotedValue(line, "network_secret")?.let { networkSecret = it }
            extractQuotedValue(line, "ipv4")?.let { tomlIpv4 = stripCidr(it) }
            extractQuotedValue(line, "nas_virtual_ip")?.let { explicitNasIp = stripCidr(it) }
            extractIntValue(line, "nas_port")?.let { if (it in 1..65535) nasPort = it }
            extractQuotedValue(line, "uri")?.let { if (it.isNotBlank()) parsedPeers += it }
        }

        val itemRegex = Regex("""["']([^"']+)["']""")
        val peersArrayRegex = Regex("""(?s)\bpeers\s*=\s*\[(.*?)]""")
        peersArrayRegex.find(cleanToml)?.groupValues?.get(1)?.let { inside ->
            itemRegex.findAll(inside)
                .map { it.groupValues[1].trim() }
                .filter { it.isNotEmpty() }
                .forEach { parsedPeers += it }
        }

        val routesArrayRegex = Regex("""(?s)\broutes\s*=\s*\[(.*?)]""")
        routesArrayRegex.find(cleanToml)?.groupValues?.get(1)?.let { inside ->
            val entries = itemRegex.findAll(inside).map { it.groupValues[1].trim() }.toList()
            val ipv4Regex = Regex("""^\d{1,3}(?:\.\d{1,3}){3}$""")
            routeHostIp = entries
                .firstOrNull { it.endsWith("/32") && ipv4Regex.matches(stripCidr(it)) }
                ?.let(::stripCidr)
                ?: entries
                    .map(::stripCidr)
                    .firstOrNull { ipv4Regex.matches(it) }
                    .orEmpty()
        }

        // Priority: explicit nas_virtual_ip > routes target (/32 NAS IP) > ipv4 (only when no routes target) > base
        val nasVirtualIp = explicitNasIp
            .ifBlank { routeHostIp }
            .ifBlank { tomlIpv4 }
            .ifBlank { base.easyTier.nasVirtualIp }

        val distinctPeers = parsedPeers.distinct()
        val merged = base.copy(
            easyTier = base.easyTier.copy(
                enabled = true,
                networkName = networkName,
                networkSecret = networkSecret,
                nasVirtualIp = nasVirtualIp,
                nasPort = nasPort,
                peers = distinctPeers.ifEmpty { base.easyTier.peers },
                ipv4 = ""
            )
        )
        return ProfileImportResult(
            profile = merged,
            summary = bi("已从 EasyTier TOML 导入（网络: ${networkName.ifBlank { "未命名" }}，本机走 DHCP）",
                "Imported EasyTier TOML (network: ${networkName.ifBlank { "unnamed" }}; this device uses DHCP)")
        )
    }

    private fun extractIntValue(line: String, key: String): Int? {
        val match = Regex("""^$key\s*=\s*(\d+)$""").matchEntire(line) ?: return null
        return match.groupValues[1].toIntOrNull()
    }

    private fun extractQuotedValue(line: String, key: String): String? {
        val regex = Regex("""^$key\s*=\s*(?:"([^"]*)"|'([^']*)')$""")
        val match = regex.matchEntire(line) ?: return null
        return match.groupValues[1].ifEmpty { match.groupValues[2] }
    }

    private fun indexOfUnquotedHash(line: String): Int {
        var inSingle = false
        var inDouble = false
        for (idx in line.indices) {
            when (val ch = line[idx]) {
                '\'' -> if (!inDouble) inSingle = !inSingle
                '"' -> if (!inSingle) inDouble = !inDouble
                '#' -> if (!inSingle && !inDouble) return idx
            }
        }
        return -1
    }

    private fun stripCidr(ip: String): String = ip.trim().substringBefore('/')

    private fun tokenizeCli(cmd: String): List<String> {
        val result = mutableListOf<String>()
        val current = StringBuilder()
        var inSingle = false
        var inDouble = false

        for (ch in cmd) {
            when {
                ch == '\'' && !inDouble -> inSingle = !inSingle
                ch == '"' && !inSingle -> inDouble = !inDouble
                ch.isWhitespace() && !inSingle && !inDouble -> {
                    if (current.isNotEmpty()) {
                        result += current.toString()
                        current.clear()
                    }
                }
                else -> current.append(ch)
            }
        }
        if (current.isNotEmpty()) {
            result += current.toString()
        }
        return result
    }

    private fun JsonObject.optString(key: String): String? =
        this[key]?.jsonPrimitive?.takeIf { it.isString }?.content

    private fun JsonObject.optInt(key: String): Int? =
        this[key]?.jsonPrimitive?.intOrNull

    private fun JsonObject.optBool(key: String): Boolean? =
        this[key]?.jsonPrimitive?.booleanOrNull
}
