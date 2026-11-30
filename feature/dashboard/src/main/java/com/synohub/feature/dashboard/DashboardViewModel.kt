package com.synohub.feature.dashboard

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class DashboardUiState(
    val isLoading: Boolean = true,
    val data: DashboardData? = null,
    val error: String? = null
)

class DashboardViewModel(
    private val repository: DashboardRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(DashboardUiState())
    val uiState: StateFlow<DashboardUiState> = _uiState.asStateFlow()

    init {
        refresh()
        startPolling()
    }

    fun refresh() {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(
                isLoading = _uiState.value.data == null,
                error = null
            )
            try {
                val data = repository.fetchDashboard()
                _uiState.value = DashboardUiState(isLoading = false, data = data, error = null)
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    error = e.message ?: "获取系统状态失败"
                )
            }
        }
    }

    private fun startPolling() {
        viewModelScope.launch {
            while (isActive) {
                delay(5_000L)
                val currentData = _uiState.value.data ?: continue
                runCatching { repository.fetchUtilizationOnly() }
                    .onSuccess { util ->
                        _uiState.value = _uiState.value.copy(
                            data = currentData.copy(utilization = util),
                            error = null
                        )
                    }
            }
        }
    }
}
