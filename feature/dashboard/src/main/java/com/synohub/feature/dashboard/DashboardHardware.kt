package com.synohub.feature.dashboard

import com.synohub.core.dsm.DsmClient
import com.synohub.core.dsm.DsmException
import com.synohub.core.dsm.bi
import kotlinx.serialization.json.*

internal const val FAN_API = "SYNO.Core.Hardware.FanSpeed"
internal const val LED_API = "SYNO.Core.Hardware.Led.Brightness"

internal data class FanSetting(val current: String, val modes: List<String>, val hardwareRestricted: Boolean)
internal data class LedSetting(val current: Int, val levels: IntRange, val schedule: String)

internal fun JsonObject.fanSetting(): FanSetting {
    val current = getValue("dual_fan_speed").jsonPrimitive.content
    val kind = getValue("cool_fan").jsonPrimitive.content
    val bits = get("fan_type")?.jsonPrimitive?.intOrNull ?: 0
    val modes = if (kind == "no") listOf("highfan", "lowfan") else buildList {
        if (bits and 8 != 0) add("fullfan")
        if (kind != "single" && bits and 1 != 0) add("coolfan")
        if (bits and 2 != 0) add("quietfan")
        if (kind != "single" && bits and 4 != 0) add("quietstopfan")
    }
    // In these cases DSM also checks model-specific config before enabling any lower mode.
    val restricted = listOf("all_disk_temp_fail", "fan_support_adjust_by_ext_nic").any { get(it)?.jsonPrimitive?.content == "yes" }
    return FanSetting(current, modes, restricted)
}

internal fun fanLabel(mode: String) = when (mode) {
    "fullfan" -> bi("全速模式", "Full speed")
    "coolfan" -> bi("冷却模式", "Cool")
    "quietfan" -> bi("静音模式", "Quiet")
    "quietstopfan" -> bi("低功耗模式", "Low power")
    "highfan" -> bi("高速", "High")
    "lowfan" -> bi("低速", "Low")
    else -> mode
}

internal class DashboardHardware(private val client: DsmClient) {
    suspend fun fan(): FanSetting = client.get(FAN_API, 1, "get").fanSetting()
    suspend fun led(): LedSetting {
        val bounds = client.get(LED_API, 1, "get_static_data")
        val levels = bounds.getValue("min").jsonPrimitive.int .. bounds.getValue("max").jsonPrimitive.int
        val state = client.get(LED_API, 1, "get")
        val current = state.getValue("led_brightness").jsonPrimitive.int
        check(levels.first < levels.last && current in levels) { bi("DSM 未返回有效的灯光档位", "DSM returned no valid brightness scale") }
        return LedSetting(current, levels, state.getValue("schedule").jsonPrimitive.content)
    }
    private suspend fun set(api: String, fields: JsonObject) {
        // DSM's native hardware form uses typed compound fields. In particular the 168-digit timer is a string, never a JSON number.
        val command = buildJsonObject {
            put("api", api); put("method", "set"); put("version", 1)
            fields.forEach { (key, value) -> put(key, value) }
        }
        val data = client.post("SYNO.Entry.Request", 1, "request", mapOf("compound" to JsonArray(listOf(command)).toString()))
        val reply = (data["result"] as? JsonArray)?.singleOrNull() as? JsonObject
        check(reply != null && reply["api"]?.jsonPrimitive?.content == api && reply["method"]?.jsonPrimitive?.content == "set") {
            bi("DSM 未确认硬件设置", "DSM did not acknowledge the hardware change")
        }
        if (reply["success"]?.jsonPrimitive?.booleanOrNull != true) throw DsmException.fromCode(
            (reply["error"] as? JsonObject)?.get("code")?.jsonPrimitive?.intOrNull ?: 100, api)
    }
    suspend fun saveFan(mode: String): FanSetting {
        val before = fan()
        check(!before.hardwareRestricted && mode in before.modes) { bi("此机型当前未开放这个档位", "This mode is not available on this NAS") }
        if (mode == before.current) return before
        set(FAN_API, buildJsonObject { put("dual_fan_speed", mode) })
        return fan().also { check(it.current == mode) { bi("DSM 尚未确认风扇模式，请刷新", "DSM did not confirm the fan mode; refresh to check") } }
    }
    suspend fun saveLed(level: Int): LedSetting {
        val before = led()
        require(level in before.levels)
        if (level == before.current) return before
        // Same two fields as the DSM form; keep the schedule that exists at the time of saving.
        set(LED_API, buildJsonObject { put("led_brightness", level); put("schedule", before.schedule) })
        return led().also { check(it.current == level) { bi("DSM 尚未确认亮度，请刷新", "DSM did not confirm the brightness; refresh to check") } }
    }
}
