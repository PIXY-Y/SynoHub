package com.synohub.core.dsm

import com.synohub.core.network.WakeOnLan
import kotlinx.serialization.json.JsonObject

/** SYNO.DSM.Network/list v2: match the configured LAN IPv4 to one physical NIC, not the first MAC. */
internal fun wiredMacForHost(data: JsonObject, lanHost: String): String? {
    val matches = data.arr("interfaces").orEmpty().filterIsInstance<JsonObject>().filter { nic ->
        nic.str("type") == "lan" && nic.str("id").matches(Regex("eth[0-9]+")) &&
            nic.arr("ip").orEmpty().filterIsInstance<JsonObject>().any { it.str("address") == lanHost }
    }
    return matches.singleOrNull()?.str("mac")?.let(WakeOnLan::canonicalMac)
}

suspend fun DsmClient.readWiredWakeMac(lanHost: String): String? {
    val octets = lanHost.split('.')
    if (octets.size != 4 || octets.any { it.toIntOrNull() !in 0..255 } || !isApiAvailable("SYNO.DSM.Network")) return null
    return wiredMacForHost(get("SYNO.DSM.Network", 2, "list"), lanHost)
}
