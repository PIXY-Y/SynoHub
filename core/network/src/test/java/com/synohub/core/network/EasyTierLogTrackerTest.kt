package com.synohub.core.network

import org.junit.Assert.assertEquals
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
}
