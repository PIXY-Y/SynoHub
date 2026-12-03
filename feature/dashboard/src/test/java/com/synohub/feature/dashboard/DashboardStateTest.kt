package com.synohub.feature.dashboard

import androidx.lifecycle.viewModelScope
import com.synohub.core.dsm.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class DashboardStateTest {
    private val main = StandardTestDispatcher()
    private val utilReads = AtomicInteger()
    @Volatile private var cpu = 24
    @Volatile private var failure = false
    @Volatile private var rejectPower = false
    @Volatile private var missingMetrics = false
    private lateinit var vm: DashboardViewModel

    @Before fun create() {
        Dispatchers.setMain(main)
        val store = object : ProfileRepository {
            override val profileFlow = MutableStateFlow<ServerProfile?>(ServerProfile())
            override fun load() = profileFlow.value
            override fun save(profile: ServerProfile) { profileFlow.value = profile }
            override fun clear() { profileFlow.value = null }
        }
        val registry = DsmApiRegistry().apply {
            loadFromJson("""{"success":true,"data":{"SYNO.Core.System":{"path":"entry.cgi","minVersion":1,"maxVersion":3},"SYNO.Core.System.Utilization":{"path":"entry.cgi","minVersion":1,"maxVersion":1}}}""")
        }
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            if (failure) throw IOException("fixture disconnected")
            val data = when {
                req.url.queryParameter("method") == "info" -> """{"model":"fixture"}"""
                req.url.queryParameter("method") == "get" -> {
                    utilReads.incrementAndGet()
                    if (missingMetrics) "{}" else """{"cpu":{"user_load":$cpu},"memory":{"real_usage":47}}"""
                }
                else -> """{"sid":"fixture"}"""
            }
            val denied = req.method == "POST" && rejectPower
            val response = if (denied) """{"success":false,"error":{"code":105}}""" else """{"success":true,"data":$data}"""
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(response.toResponseBody()).build()
        }.build()
        val base = { "https://nas.invalid" }
        val client = DsmClient(registry, DsmSessionManager(store, registry, base, { http }), base, { http })
        vm = DashboardViewModel(DashboardRepository(client))
        vm.onRouteChanged(base())
        await { it.data?.utilization?.cpuPercent == 24 }
    }

    @After fun close() {
        vm.viewModelScope.cancel()
        main.scheduler.runCurrent()
        Dispatchers.resetMain()
    }

    // HTTP runs on Dispatchers.IO; only virtual time controls notice expiry and the polling interval.
    private fun await(advancePoll: Boolean = false, condition: (DashboardUiState) -> Boolean) {
        val deadline = System.nanoTime() + 3_000_000_000L
        do {
            main.scheduler.runCurrent()
            if (condition(vm.uiState.value)) return
            if (advancePoll) main.scheduler.advanceTimeBy(5_000)
            Thread.sleep(5)
        } while (System.nanoTime() < deadline)
        fail("Unexpected dashboard state: ${vm.uiState.value}")
    }

    private fun advance(millis: Long) {
        main.scheduler.advanceTimeBy(millis)
        main.scheduler.runCurrent()
    }

    @Test fun acceptedShutdownHidesMetricsUntilLossAndFreshRecovery() {
        vm.shutdownNas()
        await { it.shutdownRequested }
        assertNull(vm.uiState.value.data)
        assertFalse(vm.uiState.value.isOffline)
        advance(3_999)
        assertNotNull(vm.uiState.value.powerNotice)
        advance(1)
        assertNull(vm.uiState.value.powerNotice)
        advance(1_000)
        await { utilReads.get() >= 2 }
        assertTrue(vm.uiState.value.shutdownRequested)
        assertNull(vm.uiState.value.data)

        failure = true
        // utilReads is incremented on IO, before the current poll resumes on Main. Keep
        // the same monitor and advance to its next poll instead of racing it with refresh().
        await(advancePoll = true) { it.isOffline && it.shutdownRequested && it.data == null }
        failure = false
        cpu = 8
        advance(5_000)
        await { !it.isOffline && !it.shutdownRequested && it.data?.utilization?.cpuPercent == 8 }
    }

    @Test fun failedReadAndLostRouteDiscardOldValuesAndRetryWithFreshData() {
        failure = true
        advance(5_000)
        await { it.isOffline && it.data == null }
        failure = false
        cpu = 0
        advance(5_000)
        await { !it.isOffline && it.data?.utilization?.cpuPercent == 0 }
        vm.onRouteChanged(null)
        assertNull(vm.uiState.value.data)
        assertTrue(vm.uiState.value.isOffline)
        cpu = 67
        vm.onRouteChanged("https://new-route.invalid")
        await { !it.isOffline && it.data?.utilization?.cpuPercent == 67 }

        missingMetrics = true
        advance(5_000)
        await { it.data == null && !it.isOffline && it.error != null }
    }

    @Test fun rebootNoticeExpiresOffRouteAndCanAlsoBeDismissedManually() {
        vm.rebootNas()
        await { it.powerNotice != null }
        assertFalse(vm.uiState.value.shutdownRequested)
        vm.consumePowerNotice()
        assertNull(vm.uiState.value.powerNotice)
        vm.rebootNas()
        await { it.powerNotice != null }
        vm.onRouteChanged(null)
        advance(4_000)
        assertNull(vm.uiState.value.powerNotice)
        assertTrue(vm.uiState.value.isOffline)
    }

    @Test fun rejectedShutdownDoesNotHideLiveMetricsOrEnterShutdownState() {
        rejectPower = true
        vm.shutdownNas()
        await { it.powerNotice?.contains("105") == true }
        assertFalse(vm.uiState.value.shutdownRequested)
        assertEquals(24, vm.uiState.value.data?.utilization?.cpuPercent)
        advance(4_000)
        assertNotNull(vm.uiState.value.powerNotice)
        vm.consumePowerNotice()
        assertNull(vm.uiState.value.powerNotice)
    }
}
