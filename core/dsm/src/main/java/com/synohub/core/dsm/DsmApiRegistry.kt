package com.synohub.core.dsm

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

@Serializable
data class ApiEndpointInfo(
    val path: String,
    val minVersion: Int,
    val maxVersion: Int
)

data class ResolvedEndpoint(
    val api: String,
    val path: String,
    val version: Int
)

/**
 * Queries `SYNO.API.Info` once and resolves API paths & clamped versions for any DSM package.
 */
class DsmApiRegistry(
    private val json: Json = Json { ignoreUnknownKeys = true }
) {
    @Volatile
    private var endpoints: Map<String, ApiEndpointInfo> = emptyMap()

    fun isPopulated(): Boolean = endpoints.isNotEmpty()

    fun loadFromJson(rawJson: String) {
        val root = json.parseToJsonElement(rawJson).jsonObject
        val success = root["success"]?.jsonPrimitive?.booleanOrNull == true
        if (!success) {
            val code = root["error"]?.jsonObject?.get("code")?.jsonPrimitive?.intOrNull ?: 100
            throw DsmException.fromCode(code, "SYNO.API.Info")
        }
        val data = root["data"]?.jsonObject ?: JsonObject(emptyMap())
        val parsed = HashMap<String, ApiEndpointInfo>(data.size)
        for ((apiName, value) in data) {
            val obj = value.jsonObject
            val path = obj["path"]?.jsonPrimitive?.content ?: continue
            val minVersion = obj["minVersion"]?.jsonPrimitive?.intOrNull ?: 1
            val maxVersion = obj["maxVersion"]?.jsonPrimitive?.intOrNull ?: 1
            parsed[apiName] = ApiEndpointInfo(path, minVersion, maxVersion)
        }
        endpoints = parsed
    }

    fun resolve(api: String, preferredMaxVersion: Int): ResolvedEndpoint? {
        val info = endpoints[api] ?: return null
        val version = preferredMaxVersion.coerceIn(info.minVersion, info.maxVersion)
        return ResolvedEndpoint(api = api, path = info.path, version = version)
    }

    fun hasApiPrefix(prefix: String): Boolean =
        endpoints.keys.any { it.startsWith(prefix, ignoreCase = true) }

    fun require(api: String, preferredMaxVersion: Int): ResolvedEndpoint =
        resolve(api, preferredMaxVersion)
            ?: throw IllegalStateException(bi("群晖未安装或未启用接口: $api", "DSM API is not installed or enabled: $api"))

    fun clear() {
        endpoints = emptyMap()
    }
}
