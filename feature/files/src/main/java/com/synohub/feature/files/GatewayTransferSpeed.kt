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

internal fun cloudTransferReading(
    direction: TransferDirection,
    state: TransferStatus,
    percent: Double?,
    bytes: Long?,
    reportedRate: Long?,
    confirmedUpload: Boolean,
    phase: String
): Triple<Double?, Long?, Long?> {
    // Older direct workers counted bytes read into OpenList, not bytes committed by the provider.
    if (state != TransferStatus.COMPLETED && direction == TransferDirection.UPLOAD && !confirmedUpload) return Triple(null, null, null)
    if (state != TransferStatus.RUNNING) return Triple(percent, bytes, null)
    if (phase == "writing_dsm" || percent != null && percent >= 100.0) return Triple(null, null, null)
    return Triple(percent, bytes, reportedRate?.takeIf { it > 0L })
}
