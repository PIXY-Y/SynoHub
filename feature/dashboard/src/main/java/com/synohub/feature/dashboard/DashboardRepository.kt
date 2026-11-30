package com.synohub.feature.dashboard

import com.synohub.core.dsm.DsmClient
import com.synohub.core.dsm.DsmFormatters
import com.synohub.core.dsm.arr
import com.synohub.core.dsm.bi
import com.synohub.core.dsm.intVal
import com.synohub.core.dsm.longVal
import com.synohub.core.dsm.obj
import com.synohub.core.dsm.str
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

data class SystemSummary(
    val model: String,
    val dsmVersion: String,
    val uptime: String,
    val sysTempC: Int,
    val cpuCores: String,
    val ramMb: Long
)

data class UtilizationSnapshot(
    val cpuPercent: Int,
    val ramPercent: Int,
    val rxBytesPerSec: Long,
    val txBytesPerSec: Long
)

data class StorageVolume(
    val id: String,
    val name: String,
    val status: String,
    val usedBytes: Long,
    val totalBytes: Long
) {
    val usageRatio: Float
        get() = if (totalBytes > 0L) (usedBytes.toDouble() / totalBytes).toFloat().coerceIn(0f, 1f) else 0f
}

data class DiskHealth(
    val name: String,
    val model: String,
    val tempC: Int,
    val smartStatus: String
)

data class DashboardData(
    val summary: SystemSummary,
    val utilization: UtilizationSnapshot,
    val volumes: List<StorageVolume>,
    val disks: List<DiskHealth>
)

class DashboardRepository(
    private val client: DsmClient
) {
    suspend fun fetchDashboard(): DashboardData = coroutineScope {
        val sysDef = async {
            client.get("SYNO.Core.System", preferredVersion = 3, method = "info")
        }
        val utilDef = async {
            client.get("SYNO.Core.System.Utilization", preferredVersion = 1, method = "get")
        }
        val storageDef = async {
            if (client.isApiAvailable("SYNO.Storage.CGI.Storage")) {
                client.get("SYNO.Storage.CGI.Storage", preferredVersion = 1, method = "load_info")
            } else {
                null
            }
        }

        DashboardData(
            summary = parseSummary(sysDef.await()),
            utilization = parseUtilization(utilDef.await()),
            volumes = storageDef.await()?.let(::parseVolumes).orEmpty(),
            disks = storageDef.await()?.let(::parseDisks).orEmpty()
        )
    }

    suspend fun fetchUtilizationOnly(): UtilizationSnapshot {
        val data = client.get("SYNO.Core.System.Utilization", preferredVersion = 1, method = "get")
        return parseUtilization(data)
    }

    suspend fun rebootNas() {
        client.post(
            api = "SYNO.Core.System",
            preferredVersion = 2,
            method = "reboot",
            params = mapOf("local" to "true", "force" to "false")
        )
    }

    suspend fun shutdownNas() {
        client.post(
            api = "SYNO.Core.System",
            preferredVersion = 2,
            method = "shutdown",
            params = mapOf("local" to "true", "force" to "false")
        )
    }

    private fun parseSummary(data: JsonObject): SystemSummary = SystemSummary(
        model = data.str("model").ifBlank { "Synology NAS" },
        dsmVersion = data.str("firmware_ver").ifBlank { "DSM" },
        uptime = DsmFormatters.formatUptime(data.str("up_time")),
        sysTempC = data.intVal("sys_temp", 0),
        cpuCores = data.str("cpu_cores").ifBlank { "-" },
        ramMb = data.longVal("ram_size", 0L)
    )

    private fun parseUtilization(data: JsonObject): UtilizationSnapshot {
        val cpu = data.obj("cpu")
        val loads = listOf("user_load", "system_load", "other_load").mapNotNull { cpu?.str(it)?.toIntOrNull() }
        val ram = data.obj("memory")?.str("real_usage")?.toIntOrNull()
        check(loads.isNotEmpty() && ram != null) {
            bi("DSM 未返回 CPU 或内存读数", "DSM did not return CPU or memory readings.")
        }
        val cpuPercent = loads.sum().coerceIn(0, 100)
        val ramPercent = ram.coerceIn(0, 100)

        val nets = data.arr("network")?.map { it.jsonObject }.orEmpty()
        val totalNet = nets.firstOrNull { it.str("device") == "total" } ?: nets.firstOrNull()
        val rx = totalNet?.longVal("rx", 0L) ?: 0L
        val tx = totalNet?.longVal("tx", 0L) ?: 0L

        return UtilizationSnapshot(
            cpuPercent = cpuPercent,
            ramPercent = ramPercent,
            rxBytesPerSec = rx,
            txBytesPerSec = tx
        )
    }

    private fun parseVolumes(data: JsonObject): List<StorageVolume> {
        return data.arr("volumes")?.map { element ->
            val obj = element.jsonObject
            val sizeObj = obj.obj("size")
            StorageVolume(
                id = obj.str("id"),
                name = obj.str("display_name").ifBlank { obj.str("id") },
                status = obj.str("status").ifBlank { "normal" },
                usedBytes = sizeObj?.str("used")?.toLongOrNull() ?: sizeObj?.longVal("used", 0L) ?: 0L,
                totalBytes = sizeObj?.str("total")?.toLongOrNull() ?: sizeObj?.longVal("total", 0L) ?: 0L
            )
        }.orEmpty()
    }

    private fun parseDisks(data: JsonObject): List<DiskHealth> {
        return data.arr("disks")?.map { element ->
            val obj = element.jsonObject
            DiskHealth(
                name = obj.str("name").ifBlank { obj.str("id") },
                model = obj.str("model").trim(),
                tempC = obj.intVal("temp", 0),
                smartStatus = obj.str("smart_status").ifBlank { "normal" }
            )
        }.orEmpty()
    }
}
