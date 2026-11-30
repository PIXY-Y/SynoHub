package com.synohub.feature.dashboard

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.synohub.core.dsm.bi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.IOException

data class DashboardUiState(
    val isLoading: Boolean = true,
    val data: DashboardData? = null,
    val error: String? = null,
    val isPowerBusy: Boolean = false,
    val powerNotice: String? = null,
    val isOffline: Boolean = false,
    val shutdownRequested: Boolean = false
)

class DashboardViewModel(
    private val repository: DashboardRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(DashboardUiState())
    val uiState: StateFlow<DashboardUiState> = _uiState.asStateFlow()

    private var route: String? = null
    private var monitoring: Job? = null
    private var dismissNotice: Job? = null

    fun onRouteChanged(baseUrl: String?) {
        monitoring?.cancel()
        route = baseUrl
        if (baseUrl == null) {
            _uiState.value = _uiState.value.copy(isLoading = false, data = null, isOffline = true,
                error = bi("当前没有可用连接，暂无实时数据", "No connection. Live readings are unavailable."))
        } else {
            _uiState.value = _uiState.value.copy(data = null)
            refresh()
        }
    }

    fun refresh() {
        if (route == null) return
        monitoring?.cancel()
        monitoring = viewModelScope.launch {
            var full = true
            while (isActive) {
                try {
                    val previous = _uiState.value.data
                    val data = if (full || previous == null) repository.fetchDashboard()
                    else previous.copy(utilization = repository.fetchUtilizationOnly())
                    val state = _uiState.value
                    // A reply during a graceful shutdown only proves DSM is still answering.
                    if (!state.shutdownRequested || state.isOffline) {
                        _uiState.value = state.copy(isLoading = false, data = data, error = null,
                            isOffline = false, shutdownRequested = false)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val unavailable = e is IOException
                    _uiState.value = _uiState.value.copy(isLoading = false, data = null,
                        isOffline = unavailable, error = if (unavailable)
                            bi("NAS 未响应，暂无实时数据", "NAS is not responding. Live readings are unavailable.")
                        else e.message ?: bi("暂无实时数据", "Live readings are unavailable."))
                }
                full = false
                delay(5_000L)
            }
        }
    }

    fun rebootNas() {
        runPowerAction(
            successNotice = bi(
                "已向群晖发送重启指令，请等待约 2-3 分钟后重连",
                "Reboot command sent to NAS. Reconnect in 2-3 minutes."
            ),
            errorPrefix = bi("重启指令发送失败：", "Reboot failed: ")
        ) { repository.rebootNas() }
    }

    fun shutdownNas() {
        runPowerAction(
            successNotice = bi("已向群晖发送关机指令", "Shutdown command sent to NAS."),
            shutdown = true,
            errorPrefix = bi("关机指令发送失败：", "Shutdown failed: ")
        ) { repository.shutdownNas() }
    }

    fun consumePowerNotice() {
        dismissNotice?.cancel()
        _uiState.value = _uiState.value.copy(powerNotice = null)
    }

    private fun runPowerAction(
        successNotice: String,
        errorPrefix: String,
        shutdown: Boolean = false,
        block: suspend () -> Unit
    ) {
        if (_uiState.value.isPowerBusy) return
        dismissNotice?.cancel()
        _uiState.value = _uiState.value.copy(isPowerBusy = true, powerNotice = null)
        viewModelScope.launch {
            try {
                block()
                val state = _uiState.value
                _uiState.value = state.copy(isPowerBusy = false, powerNotice = successNotice,
                    shutdownRequested = shutdown || state.shutdownRequested, data = if (shutdown) null else state.data)
                dismissNotice = viewModelScope.launch {
                    delay(4_000L)
                    _uiState.value = _uiState.value.copy(powerNotice = null)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isPowerBusy = false,
                    powerNotice = errorPrefix + (e.message ?: bi("请求失败", "Request failed"))
                )
            }
        }
    }

}
