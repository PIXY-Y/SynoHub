package com.synohub.core.dsm

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class DsmWakeAddressTest {
    private val target = "192.0.2.46"
    private fun nic(id: String, type: String, address: String, mac: String) =
        """{"id":"$id","type":"$type","ip":[{"address":"$address","netmask":"255.255.255.0"}],"mac":"$mac"}"""
    private fun match(vararg rows: String) =
        wiredMacForHost(Json.parseToJsonElement("""{"interfaces":[${rows.joinToString(",")}]}""").jsonObject, target)

    @Test fun choosesOnlyThePhysicalLanPortThatOwnsTheConfiguredAddress() {
        val inactive = nic("eth0", "lan", "169.254.2.1", "02-00-00-00-00-10")
        val wired = nic("eth1", "lan", target, "02-00-00-00-00-11")
        val ovs = nic("ovs_eth1", "lan", target, "02-00-00-00-00-19")
        val ppp = nic("ppp0", "pppoe", target, "02-00-00-00-00-02")
        assertEquals("02:00:00:00:00:11", match(inactive, ovs, ppp, wired))
        assertNull(match(inactive, ovs, ppp))
        assertNull(match(wired, nic("eth2", "lan", target, "02-00-00-00-00-12")))
        assertNull(match(nic("eth0", "lan", target, "ff:ff:ff:ff:ff:ff")))
    }
}
