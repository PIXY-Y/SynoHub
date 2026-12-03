package com.synohub.core.network

/** Android must receive startForeground() before we may tear down a requested foreground start. */
internal class TunnelForegroundGate {
    private enum class State { IDLE, STARTING, CANCELLED, ACTIVE }
    private var state = State.IDLE

    @Synchronized fun start(launch: () -> Unit) {
        when (state) {
            State.IDLE -> {
                launch()
                state = State.STARTING
            }
            State.CANCELLED -> state = State.STARTING // Reuse the pending Android start.
            else -> Unit
        }
    }

    @Synchronized fun stop(stopActive: () -> Unit) {
        when (state) {
            State.STARTING -> state = State.CANCELLED
            State.ACTIVE -> { state = State.IDLE; stopActive() }
            else -> Unit
        }
    }

    @Synchronized fun promoted(stopCancelled: () -> Unit) {
        when (state) {
            State.STARTING -> state = State.ACTIVE
            State.CANCELLED, State.IDLE -> { state = State.IDLE; stopCancelled() }
            State.ACTIVE -> Unit
        }
    }
}
