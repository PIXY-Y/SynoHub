package com.synohub.core.network

import org.junit.Assert.assertEquals
import org.junit.Test

class TunnelForegroundGateTest {
    @Test fun immediateNativeExitStopsOnlyAfterAndroidPromotion() {
        val gate = TunnelForegroundGate()
        val events = mutableListOf<String>()
        gate.start { events += "startForegroundService" }
        gate.stop { events += "stopService" }
        gate.stop { events += "stopService" }
        assertEquals(listOf("startForegroundService"),events)
        events += "startForeground"
        gate.promoted { events += "stopSelfResult" }
        gate.stop { events += "stopService" }
        assertEquals(listOf("startForegroundService","startForeground","stopSelfResult"),events)
    }

    @Test fun rapidOffOnKeepsPendingStartAndAllowsNormalStopAndRestart() {
        val gate = TunnelForegroundGate()
        val events = mutableListOf<String>()
        fun start() = gate.start { events += "start" }
        fun stop() = gate.stop { events += "stop" }
        start(); stop(); start(); gate.promoted { events += "stopSelfResult" }
        start(); stop(); stop(); start()
        assertEquals(listOf("start","stop","start"),events)
    }

    @Test fun launchRejectedInBackgroundDoesNotLeaveAnOutstandingRequest() {
        val gate = TunnelForegroundGate()
        runCatching { gate.start { error("background start denied") } }
        val events = mutableListOf<String>()
        gate.stop { events += "stop" }
        gate.start { events += "start" }
        gate.promoted { events += "stopSelfResult" }
        gate.stop { events += "stop" }
        assertEquals(listOf("start","stop"),events)
    }
}
