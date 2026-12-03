package com.synohub.feature.files

import com.synohub.core.dsm.TransferDirection
import com.synohub.core.dsm.TransferStatus

// The pinned OpenList copy worker names both storage mounts. Inspect only the first mount,
// not a filename (which can contain the same spelling as a mount).
internal fun gatewayDirection(taskName: String): TransferDirection {
    val head = taskName.substringBefore("](", "").substringAfter(" [", "")
    return when {
        head == "/NAS" || head.startsWith("/NAS/") -> TransferDirection.UPLOAD
        head.startsWith("/SynoHub/") -> TransferDirection.DOWNLOAD
        else -> TransferDirection.OPERATION
    }
}

internal fun gatewayDriveName(
    taskName: String,
    driveMounts: List<Pair<String, String>> = emptyList()
): String {
    val mounts = listOf(
        taskName.substringBefore("](", "").substringAfter(" [", ""),
        taskName.substringAfter("to [", "").substringBefore("]", "")
    ).filter { it.isNotBlank() && it != "/NAS" && !it.startsWith("/NAS/") }

    for (m in mounts) {
        driveMounts.firstOrNull { (path, _) ->
            m == path || m.startsWith("$path/")
        }?.second?.takeIf { it.isNotBlank() }?.let { return it }

        if (m.startsWith("/SynoHub/")) {
            val seg = m.removePrefix("/SynoHub/").substringBefore('/').trim()
            if (seg.isNotBlank()) return seg
        }
    }
    return ""
}

/** OpenList supplies a byte length and a percentage, not a link-speed measurement. */
internal class GatewayTransferSpeed(private val clock: () -> Long = System::nanoTime) {
    private data class Sample(val time: Long, val total: Long, val percent: Double, val rate: Long?)
    private val samples = mutableMapOf<String, Sample>()

    fun sample(id: String, state: TransferStatus, total: Long?, percent: Double?): Long? {
        if (state != TransferStatus.RUNNING || total == null || total <= 0 || percent == null || percent !in 0.0..100.0) {
            samples.remove(id)
            return null
        }
        val now = clock()
        val prev = samples[id]
        val elapsed = prev?.let { now - it.time } ?: 0L
        val consistent = prev != null && prev.total == total && percent >= prev.percent
        if (consistent && elapsed in 0L..<250_000_000L) return prev?.rate
        val rate = if (consistent && elapsed in 250_000_000L..15_000_000_000L)
            (total * ((percent - prev!!.percent) / 100.0) * 1e9 / elapsed).toLong() else null
        samples[id] = Sample(now, total, percent, rate)
        return rate
    }

    fun retain(ids: Set<String>) { samples.keys.retainAll(ids) }
}
