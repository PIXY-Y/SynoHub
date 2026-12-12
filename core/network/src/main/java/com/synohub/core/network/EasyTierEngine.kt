package com.synohub.core.network

import android.content.Context
import kotlinx.coroutines.CompletableDeferred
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
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

interface TunnelEngine {
    val isRunning: StateFlow<Boolean>
    val logs: StateFlow<List<String>>
    val linkStatus: StateFlow<EasyTierLinkStatus>
    suspend fun start(config: EasyTierConfig)
    suspend fun start(config: EasyTierConfig, directNetworkHandle: Long?) {
        if (directNetworkHandle != null) throw DirectUplinkDeniedException(null)
        start(config)
    }
    suspend fun stop()
}

internal class DirectUplinkDeniedException(val errno: Int?) : IOException()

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
    private var activeNetworkHandle: Long? = null
    private var bindingResult: CompletableDeferred<BindingResult>? = null
    private sealed interface BindingResult {
        data object Bound : BindingResult
        data object Unconfirmed : BindingResult
        data class Denied(val errno: Int?) : BindingResult
    }
    private var linkTracker = EasyTierLogTracker()

    private val _isRunning = MutableStateFlow(false)
    override val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val _logs = MutableStateFlow<List<String>>(emptyList())
    override val logs: StateFlow<List<String>> = _logs.asStateFlow()

    private val _linkStatus = MutableStateFlow<EasyTierLinkStatus>(EasyTierLinkStatus.Idle)
    override val linkStatus: StateFlow<EasyTierLinkStatus> = _linkStatus.asStateFlow()

    override suspend fun start(config: EasyTierConfig) = start(config, null)

    override suspend fun start(config: EasyTierConfig, directNetworkHandle: Long?) {
        val pending = withContext(Dispatchers.IO) { mutex.withLock {
            val current = process
            if (current != null && current.isAlive && activeConfig == config && activeNetworkHandle == directNetworkHandle) {
                return@withLock bindingResult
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
                ProcessBuilder(args).redirectErrorStream(true).apply {
                    environment()["RUST_LOG"] = EASYTIER_RUST_LOG
                    if (directNetworkHandle == null) environment().remove(DIRECT_NETWORK_ENV)
                    else environment()[DIRECT_NETWORK_ENV] = java.lang.Long.toUnsignedString(directNetworkHandle)
                }.start()
            } catch (e: IOException) {
                EasyTierForegroundService.stop(context)
                configFile.delete()
                throw e
            }
            process = spawned
            activeConfig = config
            activeNetworkHandle = directNetworkHandle
            val bound = directNetworkHandle?.let { CompletableDeferred<BindingResult>() }
            bindingResult = bound
            linkTracker = EasyTierLogTracker(config.peers)
            _linkStatus.value = EasyTierLinkStatus.Connecting
            _isRunning.value = true

            val secret = config.networkSecret
            val tracker = linkTracker
            logJob = scope.launch {
                try {
                    spawned.inputStream.bufferedReader().useLines { lines ->
                        lines.forEach { line ->
                            if (bound != null) {
                                if (line == DIRECT_NETWORK_BOUND) bound.complete(BindingResult.Bound)
                                else if (line.startsWith(DIRECT_NETWORK_DENIED))
                                    bound.complete(BindingResult.Denied(line.substringAfter(':', "").toIntOrNull()))
                            }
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
                bound?.complete(BindingResult.Unconfirmed)
                val code = spawned.waitFor()
                mutex.withLock {
                    if (process !== spawned) return@launch
                    process = null
                    activeConfig = null
                    activeNetworkHandle = null
                    bindingResult = null
                    appendLog("EasyTier 进程退出 (code=$code)")
                    runtimeConfigFile().delete()
                    _isRunning.value = false
                    _linkStatus.value = EasyTierLinkStatus.Idle
                    EasyTierForegroundService.stop(context)
                }
            }
            bound
        } }
        if (pending != null) {
            when (val result = withTimeoutOrNull(4_000L) { pending.await() }) {
                BindingResult.Bound -> Unit
                is BindingResult.Denied -> {
                    stop()
                    throw DirectUplinkDeniedException(result.errno)
                }
                BindingResult.Unconfirmed, null -> {
                    stop()
                    throw DirectUplinkDeniedException(null)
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
        activeNetworkHandle = null
        bindingResult?.complete(BindingResult.Unconfirmed)
        bindingResult = null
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
        private const val DIRECT_NETWORK_ENV = "SYNOHUB_DIRECT_NETWORK_HANDLE"
        private const val DIRECT_NETWORK_BOUND = "SYNOHUB_DIRECT_NETWORK_BOUND"
        private const val DIRECT_NETWORK_DENIED = "SYNOHUB_DIRECT_NETWORK_DENIED"
        private const val EASYTIER_RUST_LOG =
            "CORE=info,easytier::connector::udp_hole_punch=info,easytier::connector::tcp_hole_punch=info,easytier::connector::direct=info,easytier::common::stun=info"
        private const val MAX_LOG_LINES = 200
    }
}
