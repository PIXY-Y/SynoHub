package com.synohub.core.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EasyTierLogTrackerTest {

    @Test
    fun `distinguishes relay wss vs direct udp6 P2P connections from sample logs`() {
        val tracker = EasyTierLogTracker(listOf("wss://relay.example.invalid/"))
        assertEquals(EasyTierLinkStatus.Connecting, tracker.currentStatus())

        val relayLine = """2024-01-01T00:00:30Z INFO CORE::INSTANCE::CONNECTION: [id] new peer connection added conn_info=PeerConnInfo { my_peer_id: 1, dst_peer_id: 99, tunnel_info: Some(TunnelInfo { tunnel_type: "wss", local_addr: None, remote_addr: Some(Url { url: "wss://relay.example.invalid/" }), resolved_remote_addr: None }) }"""
        assertEquals(EasyTierLinkStatus.Relay("wss"), tracker.onLogLine(relayLine))

        val udp6Line = """2024-01-01T00:00:45Z INFO CORE::INSTANCE::CONNECTION: [id] new peer connection added conn_info=PeerConnInfo { my_peer_id: 1, dst_peer_id: 456, tunnel_info: Some(TunnelInfo { tunnel_type: "udp", local_addr: Some(Url { url: "udp://[::]:0" }), remote_addr: Some(Url { url: "udp://[2001:db8::42]:41490" }), resolved_remote_addr: None }) }"""
        assertEquals(EasyTierLinkStatus.P2P("udp6"), tracker.onLogLine(udp6Line))

        val removedUdp6 = udp6Line.replace("new peer connection added", "peer connection removed")
        assertEquals(EasyTierLinkStatus.Relay("wss"), tracker.onLogLine(removedUdp6))
    }

    @Test
    fun `extracts diagnostic hint only when relay follows punch or stun failure`() {
        NetworkLanguage.english = true
        try {
            assertNull(
                EasyTierLogTracker.extractDiagnosticHint(
                    listOf("INFO CORE: hole punching failed, no punch tunnel"),
                    EasyTierLinkStatus.P2P("udp")
                )
            )
            val punchHint = EasyTierLogTracker.extractDiagnosticHint(
                listOf(
                    "INFO easytier::connector::udp_hole_punch: found peer to do hole punching peer_id=1314 peer_nat_type=Cone(PortRestricted) my_nat_type=HardSymmetric(Symmetric)",
                    "INFO easytier::connector::udp_hole_punch: hole punching failed, err: timeout"
                ),
                EasyTierLinkStatus.Relay("tcp")
            )
            assertNotNull(punchHint)
            assertTrue(punchHint!!.contains("hole punching failed"))
            assertTrue(punchHint.contains("HardSymmetric"))
            assertTrue(punchHint.contains("PortRestricted"))

            val stunHint = EasyTierLogTracker.extractDiagnosticHint(
                listOf("WARN CORE::STUN: stun bind request failed"),
                EasyTierLinkStatus.Relay("wss")
            )
            assertNotNull(stunHint)
            assertTrue(stunHint!!.contains("STUN"))
        } finally {
            NetworkLanguage.english = false
        }
    }
}
