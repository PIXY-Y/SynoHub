package com.synohub.feature.downloads

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class DownloadsUiState(
    val isAvailable: Boolean = true,
    val isLoading: Boolean = true,
    val tasks: List<DownloadTaskItem> = emptyList(),
    val stats: DownloadStats = DownloadStats(0L, 0L),
    val error: String? = null
)

class DownloadsViewModel(
    private val repository: DownloadStationRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(DownloadsUiState())
    val uiState: StateFlow<DownloadsUiState> = _uiState.asStateFlow()

    init {
        refresh()
        startPolling()
    }

    fun refresh() {
        if (!repository.isAvailable()) {
            _uiState.value = DownloadsUiState(isAvailable = false, isLoading = false)
            return
        }
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(
                isAvailable = true,
                isLoading = _uiState.value.tasks.isEmpty(),
                error = null
            )
            try {
                val tasks = repository.listTasks()
                val stats = repository.getStats()
                _uiState.value = DownloadsUiState(
                    isAvailable = true,
                    isLoading = false,
                    tasks = tasks,
                    stats = stats
                )
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    error = e.message ?: "加载下载任务失败"
                )
            }
        }
    }

    fun addTask(uri: String) {
        if (uri.isBlank()) return
        viewModelScope.launch {
            try {
                repository.createTask(uri)
                refresh()
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(error = e.message ?: "添加任务失败")
            }
        }
    }

    fun togglePause(task: DownloadTaskItem) {
        viewModelScope.launch {
            try {
                if (task.status == DownloadStatus.PAUSED) {
                    repository.resumeTask(task.id)
                } else {
                    repository.pauseTask(task.id)
                }
                refresh()
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(error = e.message ?: "操作失败")
            }
        }
    }

    fun deleteTask(task: DownloadTaskItem) {
        viewModelScope.launch {
            try {
                repository.deleteTask(task.id)
                refresh()
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(error = e.message ?: "删除失败")
            }
        }
    }

    private fun startPolling() {
        viewModelScope.launch {
            while (isActive) {
                delay(4_000L)
                if (!repository.isAvailable()) continue
                runCatching {
                    val tasks = repository.listTasks()
                    val stats = repository.getStats()
                    tasks to stats
                }.onSuccess { (tasks, stats) ->
                    _uiState.value = _uiState.value.copy(
                        isAvailable = true,
                        isLoading = false,
                        tasks = tasks,
                        stats = stats
                    )
                }
            }
        }
    }
}
