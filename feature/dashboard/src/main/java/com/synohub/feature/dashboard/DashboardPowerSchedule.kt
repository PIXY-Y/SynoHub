package com.synohub.feature.dashboard

import com.synohub.core.dsm.bi
import com.synohub.core.dsm.DsmClient
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

enum class PowerScheduleAction(internal val wireKey: String) {
    STARTUP("poweron_tasks"), SHUTDOWN("poweroff_tasks")
}

/** Times are in the NAS time zone, and DSM counts weekdays from Sunday (0). */
data class PowerScheduleEntry(
    val action: PowerScheduleAction,
    val hour: Int,
    val minute: Int,
    val weekdays: Set<Int>,
    val enabled: Boolean = true
) {
    init {
        require(hour in 0..23 && minute in 0..59) { bi("请选择有效的时间", "Choose a valid time") }
        require(weekdays.isNotEmpty() && weekdays.all { it in 0..6 }) { bi("请至少选择一个有效的星期", "Choose at least one day of the week") }
    }
}

data class PowerScheduleRule internal constructor(
    val entry: PowerScheduleEntry,
    internal val index: Int,
    internal val originalRow: JsonObject
)

/** DSM's hardware schedule is replaced as two complete arrays, not edited by task ID.
 * Wire reference: https://github.com/N4S4/synology-api/blob/b90aec0325a4ef0db545a1e41acb0d7a08abfe29/synology_api/event_scheduler.py#L351-L454
 */
class DashboardPowerSchedule(private val client: DsmClient) {
    private val api = "SYNO.Core.Hardware.PowerSchedule"

    private suspend fun readTables(): Map<PowerScheduleAction, MutableList<JsonObject>> {
        val data = client.get(api, Int.MAX_VALUE, "load")
        return PowerScheduleAction.entries.associateWith { action ->
            val rows = data[action.wireKey] as? JsonArray ?: error(bi("DSM 未返回完整的开关机计划", "DSM did not return the complete power schedule"))
            rows.map { it.jsonObject }.toMutableList()
        }
    }

    suspend fun load(): List<PowerScheduleRule> = readTables().flatMap { (action, rows) ->
        rows.mapIndexed { i, row ->
            val entry = PowerScheduleEntry(action, row.getValue("hour").jsonPrimitive.int,
                row.getValue("min").jsonPrimitive.int,
                row.getValue("weekdays").jsonPrimitive.content.split(',').map { it.trim().toInt() }.toSet(),
                row.getValue("enabled").jsonPrimitive.boolean)
            PowerScheduleRule(entry, i, row)
        }
    }

    suspend fun save(original: PowerScheduleRule?, entry: PowerScheduleEntry) = edit(original, entry)

    suspend fun remove(original: PowerScheduleRule) = edit(original, null)

    private suspend fun edit(original: PowerScheduleRule?, entry: PowerScheduleEntry?) {
        val tables = readTables() // Retain rules added or changed by DSM since the editor opened.
        val oldRows = original?.let { tables.getValue(it.entry.action) }
        val oldIndex = if (original != null && oldRows != null) {
            if (oldRows.getOrNull(original.index) == original.originalRow) original.index
            else oldRows.indices.singleOrNull { oldRows[it] == original.originalRow }
                ?: error(bi("这条计划已在 DSM 中更改，请刷新后再编辑", "This schedule changed in DSM. Refresh before editing."))
        } else null
        if (entry == null) {
            requireNotNull(oldRows).removeAt(requireNotNull(oldIndex))
        } else {
            val row = buildJsonObject {
                original?.originalRow?.forEach { (k, v) -> put(k, v) } // Includes any DSM-assigned ID.
                put("hour", entry.hour); put("min", entry.minute)
                put("weekdays", entry.weekdays.sorted().joinToString(",")); put("enabled", entry.enabled)
            }
            val target = tables.getValue(entry.action)
            if (target === oldRows && oldIndex != null) target[oldIndex] = row
            else {
                if (oldIndex != null) oldRows?.removeAt(oldIndex)
                target.add(row)
            }
        }
        client.post(api, Int.MAX_VALUE, "save", tables.entries.associate { (action, rows) ->
            action.wireKey to JsonArray(rows).toString()
        })
    }
}
