package com.synohub.feature.downloads

import com.synohub.core.dsm.DsmClient
import com.synohub.core.dsm.arr
import com.synohub.core.dsm.longVal
import com.synohub.core.dsm.obj
import com.synohub.core.dsm.str
import kotlinx.serialization.json.jsonObject

enum class DownloadStatus(val raw: String, val label: String) {
    WAITING("waiting", "等待中"),
    DOWNLOADING("downloading", "下载中"),
    PAUSED("paused", "已暂停"),
    FINISHING("finishing", "整理中"),
    FINISHED("finished", "已完成"),
    HASH_CHECKING("hash_checking", "校验中"),
    SEEDING("seeding", "做种中"),
    FILEHOSTING_WAITING("filehosting_waiting", "排队中"),
    EXTRACTING("extracting", "解压中"),
    ERROR("error", "错误");

    companion object {
        fun fromRaw(raw: String): DownloadStatus =
            entries.firstOrNull { it.raw.equals(raw, ignoreCase = true) } ?: WAITING
    }
}

data class DownloadTaskItem(
    val id: String,
    val title: String,
    val totalSize: Long,
    val downloadedSize: Long,
    val downloadSpeed: Long,
    val uploadSpeed: Long,
    val status: DownloadStatus
) {
    val progress: Float
        get() = if (totalSize > 0L) (downloadedSize.toDouble() / totalSize).toFloat().coerceIn(0f, 1f) else 0f
}

data class DownloadStats(
    val globalDownSpeed: Long,
    val globalUpSpeed: Long
)

class DownloadStationRepository(
    private val client: DsmClient
) {
    fun isAvailable(): Boolean = client.isApiAvailable("SYNO.DownloadStation.Task")

    suspend fun listTasks(): List<DownloadTaskItem> {
        val data = client.get(
            api = "SYNO.DownloadStation.Task",
            preferredVersion = 1,
            method = "list",
            params = mapOf(
                "additional" to "detail,transfer",
                "offset" to "0",
                "limit" to "-1"
            )
        )
        return data.arr("tasks")?.map { el ->
            val obj = el.jsonObject
            val transfer = obj.obj("additional")?.obj("transfer")
            DownloadTaskItem(
                id = obj.str("id"),
                title = obj.str("title"),
                totalSize = obj.str("size").toLongOrNull() ?: obj.longVal("size", 0L),
                downloadedSize = transfer?.str("size_downloaded")?.toLongOrNull()
                    ?: transfer?.longVal("size_downloaded", 0L) ?: 0L,
                downloadSpeed = transfer?.longVal("speed_download", 0L) ?: 0L,
                uploadSpeed = transfer?.longVal("speed_upload", 0L) ?: 0L,
                status = DownloadStatus.fromRaw(obj.str("status"))
            )
        }.orEmpty()
    }

    suspend fun getStats(): DownloadStats {
        if (!client.isApiAvailable("SYNO.DownloadStation.Statistic")) {
            return DownloadStats(0L, 0L)
        }
        val data = client.get(
            api = "SYNO.DownloadStation.Statistic",
            preferredVersion = 1,
            method = "getinfo"
        )
        return DownloadStats(
            globalDownSpeed = data.longVal("speed_download", 0L),
            globalUpSpeed = data.longVal("speed_upload", 0L)
        )
    }

    suspend fun createTask(uri: String) {
        client.post(
            api = "SYNO.DownloadStation.Task",
            preferredVersion = 3,
            method = "create",
            params = mapOf("uri" to uri.trim())
        )
    }

    suspend fun pauseTask(id: String) {
        client.post("SYNO.DownloadStation.Task", preferredVersion = 1, method = "pause", params = mapOf("id" to id))
    }

    suspend fun resumeTask(id: String) {
        client.post("SYNO.DownloadStation.Task", preferredVersion = 1, method = "resume", params = mapOf("id" to id))
    }

    suspend fun deleteTask(id: String) {
        client.post(
            "SYNO.DownloadStation.Task",
            preferredVersion = 1,
            method = "delete",
            params = mapOf("id" to id, "force_complete" to "false")
        )
    }
}
