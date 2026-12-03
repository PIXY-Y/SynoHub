package com.synohub.core.network

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

interface TunnelEngine {
    val isRunning: StateFlow<Boolean>
    val logs: StateFlow<List<String>>
    val linkStatus: StateFlow<EasyTierLinkStatus>
    suspend fun start(config: EasyTierConfig)
    suspend fun stop()
}

/**
 * Manages the embedded `libeasytier_core.so` userspace process lifecycle.
 */
class EasyTierEngine(
    private val context: Context
) : TunnelEngine {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()

    @Volatile private var process: Process? = null
    private var logJob: Job? = null
    private var activeConfig: EasyTierConfig? = null
    private var linkTracker = EasyTierLogTracker()

    private val _isRunning = MutableStateFlow(false)
    override val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val _logs = MutableStateFlow<List<String>>(emptyList())
    override val logs: StateFlow<List<String>> = _logs.asStateFlow()

    private val _linkStatus = MutableStateFlow<EasyTierLinkStatus>(EasyTierLinkStatus.Idle)
    override val linkStatus: StateFlow<EasyTierLinkStatus> = _linkStatus.asStateFlow()

    override suspend fun start(config: EasyTierConfig): Unit = withContext(Dispatchers.IO) {
        mutex.withLock {
            val current = process
            if (current != null && current.isAlive && activeConfig == config) {
                return@withLock
            }
            stopLocked()

            val binary = File(context.applicationInfo.nativeLibraryDir, BINARY_NAME)
            check(binary.exists()) { "EasyTier binary missing at ${binary.absolutePath}" }
            if (!binary.canExecute()) {
                binary.setExecutable(true)
            }

            val configFile = runtimeConfigFile().apply {
                parentFile?.mkdirs()
                writeText(EasyTierCommandBuilder.buildRuntimeToml(config), Charsets.UTF_8)
                setReadable(false, false)
                setReadable(true, true)
                setWritable(false, false)
                setWritable(true, true)
            }

            val args = EasyTierCommandBuilder.buildConfigFileArgs(binary.absolutePath, configFile.absolutePath)
            appendLog(
                "启动 EasyTier (--no-tun, network=${config.networkName}, " +
                    "target=${config.nasVirtualIp}:${config.nasPort} -> 127.0.0.1:${config.localForwardPort})"
            )

            try {
                EasyTierForegroundService.start(context)
            } catch (e: IllegalStateException) {
                configFile.delete()
                throw IOException(networkText("Android 未允许在后台启动隧道，请在前台连接", "Android blocked a background tunnel start. Open the app to connect."), e)
            }
            val spawned = try {
                ProcessBuilder(args).redirectErrorStream(true).start()
            } catch (e: IOException) {
                EasyTierForegroundService.stop(context)
                configFile.delete()
                throw e
            }
            process = spawned
            activeConfig = config
            linkTracker = EasyTierLogTracker(config.peers)
            _linkStatus.value = EasyTierLinkStatus.Connecting
            _isRunning.value = true

            val secret = config.networkSecret
            val tracker = linkTracker
            logJob = scope.launch {
                try {
                    spawned.inputStream.bufferedReader().useLines { lines ->
                        lines.forEach { line ->
                            mutex.withLock {
                                if (process !== spawned) return@launch
                                _linkStatus.value = tracker.onLogLine(line)
                                appendLog(EasyTierCommandBuilder.sanitizeLogLine(line, secret))
                            }
                        }
                    }
                } catch (e: IOException) {
                    // destroy() closes stdout while the previous reader can still be blocked on it.
                    if (!isActive || process !== spawned) return@launch
                    appendLog("EasyTier 日志读取结束：${e.message}")
                }
                val code = spawned.waitFor()
                mutex.withLock {
                    if (process !== spawned) return@launch
                    process = null
                    activeConfig = null
                    appendLog("EasyTier 进程退出 (code=$code)")
                    runtimeConfigFile().delete()
                    _isRunning.value = false
                    _linkStatus.value = EasyTierLinkStatus.Idle
                    EasyTierForegroundService.stop(context)
                }
            }
        }
    }

    override suspend fun stop(): Unit = withContext(Dispatchers.IO) {
        mutex.withLock {
            stopLocked()
        }
    }

    private fun stopLocked() {
        logJob?.cancel()
        logJob = null
        val current = process
        process = null
        activeConfig = null
        linkTracker.reset()
        if (current != null) {
            current.destroy()
            if (!current.waitFor(800, TimeUnit.MILLISECONDS)) {
                current.destroyForcibly()
            }
            appendLog("EasyTier 已停止")
        }
        runtimeConfigFile().delete()
        _isRunning.value = false
        _linkStatus.value = EasyTierLinkStatus.Idle
        EasyTierForegroundService.stop(context)
    }

    private fun runtimeConfigFile(): File =
        File(File(context.filesDir, "easytier"), "runtime.toml")

    private fun appendLog(line: String) {
        val current = _logs.value
        val next = if (current.size >= MAX_LOG_LINES) {
            current.drop(current.size - MAX_LOG_LINES + 1) + line
        } else {
            current + line
        }
        _logs.value = next
    }

    companion object {
        private const val BINARY_NAME = "libeasytier_core.so"
        private const val MAX_LOG_LINES = 200
    }
}
