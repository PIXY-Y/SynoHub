package com.synohub.core.dsm

import com.synohub.core.network.EasyTierConfig
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import java.io.ByteArrayOutputStream

data class AutoDetectResult(
    val config: EasyTierConfig,
    val source: String
)

data class AutoDetectReport(
    val result: AutoDetectResult?,
    val trace: String,
    val debugSummary: String = ""
)

class EasyTierAutoDetector(
    private val client: DsmClient
) {
    suspend fun detect(currentNasPort: Int): AutoDetectResult? =
        detectWithReport(currentNasPort).result

    suspend fun detectWithReport(currentNasPort: Int): AutoDetectReport {
        val traceParts = mutableListOf<String>()
        val debugParts = mutableListOf<String>()

        if (client.isApiAvailable("SYNO.FileStation.Download")) {
            parseConfigFileAtPath(
                "/synohub-provision/client.toml",
                currentNasPort,
                bi("群晖 /synohub-provision/client.toml", "NAS /synohub-provision/client.toml")
            )?.let {
                traceParts += "配网目录(/synohub-provision/client.toml):命中"
                return AutoDetectReport(it, traceParts.joinToString("; "), debugParts.joinToString(" | "))
            }
            detectFromFileStationFolder("/synohub-provision", currentNasPort, bi("群晖 /synohub-provision 目录", "NAS folder /synohub-provision"))?.let {
                traceParts += "配网目录(/synohub-provision):命中"
                return AutoDetectReport(it, traceParts.joinToString("; "), debugParts.joinToString(" | "))
            }
            traceParts += "配网目录(/synohub-provision):未命中"
        }

        detectFromDocker(currentNasPort, traceParts, debugParts)?.let {
            return AutoDetectReport(it, traceParts.joinToString("; "), debugParts.joinToString(" | "))
        }
        detectFromDockerProjects(currentNasPort, traceParts)?.let {
            return AutoDetectReport(it, traceParts.joinToString("; "), debugParts.joinToString(" | "))
        }
        detectFromTaskScheduler(currentNasPort, traceParts)?.let {
            return AutoDetectReport(it, traceParts.joinToString("; "), debugParts.joinToString(" | "))
        }
        for (folder in listOf("/docker/easytier", "/docker")) {
            detectFromFileStationFolder(folder, currentNasPort, bi("群晖 $folder 目录", "NAS folder $folder"))?.let {
                traceParts += "目录($folder):命中"
                return AutoDetectReport(it, traceParts.joinToString("; "), debugParts.joinToString(" | "))
            }
        }
        traceParts += "常用目录:未命中"
        return AutoDetectReport(null, traceParts.joinToString("; "), debugParts.joinToString(" | "))
    }

    private suspend fun detectFromDocker(
        currentNasPort: Int,
        traceParts: MutableList<String>,
        debugParts: MutableList<String>
    ): AutoDetectResult? {
        if (!client.isApiAvailable("SYNO.Docker.Container")) {
            traceParts += "Docker:接口不可用"
            return null
        }

        val listResult = runCatching {
            client.get(
                api = "SYNO.Docker.Container",
                preferredVersion = 1,
                method = "list",
                params = mapOf("type" to "all", "limit" to "-1", "offset" to "0")
            )
        }.recoverCatching {
            client.get(
                api = "SYNO.Docker.Container",
                preferredVersion = 1,
                method = "list",
                params = mapOf("limit" to "-1", "offset" to "0")
            )
        }

        val listData = listResult.getOrElse { err ->
            traceParts += "Docker:${describeError(err)}"
            return null
        }

        val containers = listData.arr("containers")?.mapNotNull { it as? JsonObject }.orEmpty()
        traceParts += "Docker容器:${containers.size}个"

        var hasPrivateAtBind = false
        for (item in containers) {
            val firstArrayName = (item.arr("names")?.firstOrNull() as? JsonPrimitive)?.content.orEmpty()
            val name = item.str("name").ifBlank { item.str("Names") }.ifBlank { firstArrayName }.trimStart('/')
            val image = item.str("image").ifBlank { item.str("Image") }
            if (!name.contains("easytier", ignoreCase = true) &&
                !image.contains("easytier", ignoreCase = true)
            ) {
                continue
            }

            if (hasAtBind(item)) hasPrivateAtBind = true
            parseContainerHierarchy(item, name, currentNasPort, debugParts)?.let { return it }

            val detailResult = fetchDockerDetail(name)
            val detail = detailResult.getOrNull()
            if (detail == null) {
                traceParts += "容器($name)详情:${describeError(detailResult.exceptionOrNull()!!)}"
                continue
            }
            if (hasAtBind(detail)) hasPrivateAtBind = true
            parseContainerHierarchy(detail, name, currentNasPort, debugParts)?.let { return it }
            traceParts += "容器($name)未提取到参数"
        }
        if (hasPrivateAtBind) {
            traceParts += "提示:使用套件配对或现有仅允许获准账号读取的 /synohub-provision"
        }
        return null
    }

    private fun hasAtBind(root: JsonObject): Boolean {
        val nodes = listOfNotNull(
            root,
            root.obj("profile"),
            root.obj("details"),
            root.obj("details")?.obj("HostConfig"),
            root.obj("container"),
            root.obj("data")
        )
        val binds = linkedSetOf<String>()
        val mappings = mutableListOf<Pair<String, String>>()
        nodes.forEach { collectVolumeMappings(it, binds, mappings) }
        return binds.any { path -> toFileStationPath(path)?.startsWith("/@") == true }
    }

    private suspend fun fetchDockerDetail(name: String): Result<JsonObject> {
        var lastError: Throwable? = null
        for (encodedName in listOf("\"$name\"", name)) {
            val res = runCatching {
                client.get(
                    api = "SYNO.Docker.Container",
                    preferredVersion = 1,
                    method = "get",
                    params = mapOf("name" to encodedName)
                )
            }
            if (res.isSuccess) return res
            lastError = res.exceptionOrNull()
        }
        return Result.failure(lastError ?: IllegalStateException("empty"))
    }

    private suspend fun parseContainerHierarchy(
        root: JsonObject,
        containerName: String,
        currentNasPort: Int,
        debugParts: MutableList<String>
    ): AutoDetectResult? {
        val candidates = listOfNotNull(
            root,
            root.obj("profile"),
            root.obj("details"),
            root.obj("details")?.obj("Config"),
            root.obj("details")?.obj("HostConfig"),
            root.obj("container"),
            root.obj("data"),
            root.obj("config")
        )

        val envMap = LinkedHashMap<String, String>()
        val cmdTokens = mutableListOf<String>()
        val hostBindPaths = linkedSetOf<String>()
        val containerToHostMappings = mutableListOf<Pair<String, String>>()

        for (node in candidates) {
            envMap.putAll(parseEnvVariables(node.arr("env_variables") ?: node.arr("env") ?: node.arr("Env")))
            collectCmdTokens(node["Entrypoint"], cmdTokens)
            collectCmdTokens(node["cmd"] ?: node["Cmd"], cmdTokens)
            collectCmdTokens(node["Args"], cmdTokens)
            collectVolumeMappings(node, hostBindPaths, containerToHostMappings)
        }

        debugParts += buildString {
            append("container=").append(containerName)
            append(",rootKeys=").append(root.keys.joinToString(","))
            root.obj("details")?.let { d -> append(",detailsKeys=").append(d.keys.joinToString(",")) }
            root.obj("profile")?.let { p -> append(",profileKeys=").append(p.keys.joinToString(",")) }
            append(",envKeys=").append(envMap.keys.joinToString(","))
            append(",cmdFlags=").append(cmdTokens.filter { it.startsWith("-") }.joinToString(","))
            append(",binds=").append(hostBindPaths.joinToString(","))
        }

        // 1) Try ENV variables
        val envNetName = envMap["ET_NETWORK_NAME"].orEmpty()
        val envSecret = envMap["ET_NETWORK_SECRET"].orEmpty()
        val envNasIp = envMap["ET_IPV4"]?.substringBefore('/')?.trim().orEmpty()
        val envPeers = envMap["ET_PEERS"]
            ?.split(',')
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            .orEmpty()

        if (envNetName.isNotBlank()) {
            return AutoDetectResult(
                config = EasyTierConfig(
                    enabled = envNasIp.isNotBlank(),
                    networkName = envNetName,
                    networkSecret = envSecret,
                    peers = envPeers.ifEmpty { EasyTierConfig().peers },
                    nasVirtualIp = envNasIp,
                    nasPort = currentNasPort,
                    ipv4 = ""
                ),
                source = bi("Docker 容器 ($containerName 环境变量)", "Docker container ($containerName environment)")
            )
        }

        // 2) Try CLI command string or Cmd/Args array
        val cmdString = cmdTokens.joinToString(" ") { tok ->
            if (tok.any(Char::isWhitespace)) "\"$tok\"" else tok
        }
        if (cmdString.contains("--network-name") || cmdString.contains("easytier-core")) {
            val parsed = runCatching {
                ProfileImportParser.parseAndMerge(cmdString, ServerProfile()).profile.easyTier
            }.getOrNull()
            if (parsed != null && parsed.networkName.isNotBlank()) {
                return AutoDetectResult(
                    config = parsed.copy(
                        enabled = parsed.nasVirtualIp.isNotBlank(),
                        nasPort = currentNasPort,
                        ipv4 = ""
                    ),
                    source = bi("Docker 容器 ($containerName 启动命令)", "Docker container ($containerName command)")
                )
            }
        }

        // 3) If -c / ET_CONFIG_FILE points to a container path, map to host volume and read directly
        val configFileInContainer = envMap["ET_CONFIG_FILE"] ?: extractConfigArg(cmdTokens)
        if (!configFileInContainer.isNullOrBlank()) {
            val mappedHostFile = mapContainerPathToHost(configFileInContainer, containerToHostMappings)
            val fsFile = mappedHostFile?.let(::toFileStationPath)
            if (fsFile != null) {
                parseConfigFileAtPath(fsFile, currentNasPort, bi("Docker 配置文件 ($fsFile)", "Docker configuration ($fsFile)"))?.let {
                    return it
                }
            }
        }

        // 4) Inspect direct *.toml file mounts or mounted host folders
        for (hostPath in hostBindPaths) {
            val fsPath = toFileStationPath(hostPath) ?: continue
            if (fsPath.endsWith(".toml", ignoreCase = true)) {
                parseConfigFileAtPath(fsPath, currentNasPort, bi("Docker 挂载文件 ($fsPath)", "Docker-mounted file ($fsPath)"))?.let {
                    return it
                }
            } else {
                detectFromFileStationFolder(fsPath, currentNasPort, bi("Docker 挂载目录 ($fsPath)", "Docker-mounted folder ($fsPath)"))?.let {
                    return it
                }
            }
        }

        return null
    }

    private suspend fun detectFromDockerProjects(
        currentNasPort: Int,
        traceParts: MutableList<String>
    ): AutoDetectResult? {
        if (!client.isApiAvailable("SYNO.Docker.Project")) {
            traceParts += "Compose:接口不可用"
            return null
        }
        val raw = runCatching {
            client.getRaw("SYNO.Docker.Project", preferredVersion = 1, method = "list")
        }.getOrElse { err ->
            traceParts += "Compose:${describeError(err)}"
            return null
        }

        val projects: List<JsonObject> = when (raw) {
            is JsonArray -> raw.mapNotNull { it as? JsonObject }
            is JsonObject -> raw.arr("projects")?.mapNotNull { it as? JsonObject }.orEmpty()
            else -> emptyList()
        }
        traceParts += "Compose项目:${projects.size}个"

        for (proj in projects) {
            val name = proj.str("name")
            val content = proj.str("content")
            val path = proj.str("path")
            if (!name.contains("easytier", ignoreCase = true) &&
                !content.contains("easytier", ignoreCase = true) &&
                !path.contains("easytier", ignoreCase = true)
            ) {
                continue
            }

            if (content.isNotBlank()) {
                parseTextCandidate(content, currentNasPort, bi("Compose 项目 ($name)", "Compose project ($name)"))?.let { return it }
            }
            val fsFolder = toFileStationPath(path)
            if (fsFolder != null) {
                detectFromFileStationFolder(fsFolder, currentNasPort, bi("Compose 目录 ($fsFolder)", "Compose folder ($fsFolder)"))?.let {
                    return it
                }
            }
        }
        return null
    }

    private suspend fun detectFromTaskScheduler(
        currentNasPort: Int,
        traceParts: MutableList<String>
    ): AutoDetectResult? {
        if (!client.isApiAvailable("SYNO.Core.TaskScheduler")) {
            traceParts += "计划任务:接口不可用"
            return null
        }
        val data = runCatching {
            client.get("SYNO.Core.TaskScheduler", preferredVersion = 3, method = "list")
        }.getOrElse { err ->
            traceParts += "计划任务:${describeError(err)}"
            return null
        }

        val tasks = data.arr("tasks")?.mapNotNull { it as? JsonObject }.orEmpty()
        traceParts += "计划任务:${tasks.size}个"

        for (task in tasks) {
            val name = task.str("name")
            val type = task.str("type")
            val inlineScript = task.obj("extra")?.str("script")?.ifBlank { task.str("script") } ?: task.str("script")

            val shouldInspectDetail = name.contains("easytier", ignoreCase = true) ||
                inlineScript.contains("easytier", ignoreCase = true) ||
                (inlineScript.isBlank() && type.equals("script", ignoreCase = true))

            val script = if (inlineScript.isNotBlank()) {
                inlineScript
            } else if (shouldInspectDetail) {
                fetchTaskScript(task) ?: ""
            } else {
                ""
            }

            if (!name.contains("easytier", ignoreCase = true) &&
                !script.contains("easytier", ignoreCase = true)
            ) {
                continue
            }

            parseTextCandidate(script, currentNasPort, bi("计划任务 ($name)", "Scheduled task ($name)"))?.let { return it }

            val configPathMatch = Regex("""(?:-c|--config-file)\s+["']?(/[^\s"']+\.toml)["']?""").find(script)
            val fsPath = configPathMatch?.groupValues?.get(1)?.let(::toFileStationPath)
            if (fsPath != null) {
                parseConfigFileAtPath(fsPath, currentNasPort, bi("计划任务引用配置 ($fsPath)", "Configuration referenced by scheduled task ($fsPath)"))?.let {
                    return it
                }
            }
        }
        return null
    }

    private suspend fun fetchTaskScript(task: JsonObject): String? {
        val taskId = task["id"]?.let { (it as? JsonPrimitive)?.content } ?: return null
        val detail = runCatching {
            client.get(
                api = "SYNO.Core.TaskScheduler",
                preferredVersion = 3,
                method = "get",
                params = mapOf("id" to taskId)
            )
        }.getOrNull() ?: return null
        return detail.obj("extra")?.str("script")?.ifBlank { detail.str("script") }
            ?: detail.str("script")
    }

    private suspend fun detectFromFileStationFolder(
        folderPath: String,
        currentNasPort: Int,
        sourceLabel: String
    ): AutoDetectResult? {
        if (!client.isApiAvailable("SYNO.FileStation.List") ||
            !client.isApiAvailable("SYNO.FileStation.Download")
        ) {
            return null
        }
        val listData = runCatching {
            client.get(
                api = "SYNO.FileStation.List",
                preferredVersion = 2,
                method = "list",
                params = mapOf("folder_path" to folderPath)
            )
        }.getOrNull() ?: return null

        val candidateFiles = listData.arr("files")
            ?.map { it.jsonObject }
            ?.filter { file ->
                val name = file.str("name")
                !name.startsWith(".") && (
                    name.endsWith(".toml", ignoreCase = true) ||
                        name.endsWith(".json", ignoreCase = true) ||
                        name.equals("docker-compose.yml", ignoreCase = true) ||
                        name.equals("docker-compose.yaml", ignoreCase = true) ||
                        name.equals("compose.yml", ignoreCase = true) ||
                        name.equals("compose.yaml", ignoreCase = true)
                    )
            }
            .orEmpty()

        for (file in candidateFiles) {
            val path = file.str("path").ifBlank { "$folderPath/${file.str("name")}" }
            parseConfigFileAtPath(path, currentNasPort, sourceLabel)?.let { return it }
        }
        return null
    }

    private suspend fun parseConfigFileAtPath(
        fileStationPath: String,
        currentNasPort: Int,
        sourceLabel: String
    ): AutoDetectResult? {
        val rawText = downloadFileText("""["$fileStationPath"]""")
            ?.takeUnless { isDsmErrorJson(it) }
            ?: downloadFileText(fileStationPath)?.takeUnless { isDsmErrorJson(it) }
            ?: return null

        if (!rawText.contains("easytier", ignoreCase = true) &&
            !rawText.contains("network_name", ignoreCase = true) &&
            !rawText.contains("networkName", ignoreCase = true) &&
            !rawText.contains("ET_NETWORK_NAME", ignoreCase = true)
        ) {
            return null
        }

        return parseTextCandidate(rawText, currentNasPort, sourceLabel)
    }

    private suspend fun downloadFileText(pathParam: String): String? {
        if (client.sessionManager.sid.value.isNullOrBlank()) {
            runCatching { client.sessionManager.refreshSession() }
        }
        return runCatching {
            val url = client.buildDirectUrl(
                api = "SYNO.FileStation.Download",
                preferredVersion = 2,
                method = "download",
                params = mapOf("path" to pathParam, "mode" to "open")
            )
            val out = ByteArrayOutputStream()
            client.downloadToStream(url) { input, _ ->
                input.copyTo(out)
            }
            out.toString(Charsets.UTF_8.name())
        }.getOrNull()
    }

    private fun isDsmErrorJson(text: String): Boolean {
        val trimmed = text.trimStart()
        return trimmed.startsWith("{") && trimmed.contains("\"success\":false")
    }

    private fun parseTextCandidate(
        rawText: String,
        currentNasPort: Int,
        sourceLabel: String
    ): AutoDetectResult? {
        val parsed = runCatching {
            ProfileImportParser.parseAndMerge(rawText, ServerProfile()).profile.easyTier
        }.getOrNull() ?: return null

        if (parsed.networkName.isBlank()) return null
        return AutoDetectResult(
            config = parsed.copy(
                enabled = parsed.nasVirtualIp.isNotBlank(),
                nasPort = currentNasPort,
                ipv4 = ""
            ),
            source = sourceLabel
        )
    }

    private fun collectCmdTokens(element: JsonElement?, out: MutableList<String>) {
        when (element) {
            is JsonPrimitive -> {
                val content = element.content.trim()
                if (content.isNotEmpty()) out += content
            }
            is JsonArray -> {
                element.mapNotNull { (it as? JsonPrimitive)?.content }
                    .forEach { out += it }
            }
            else -> Unit
        }
    }

    private fun collectVolumeMappings(
        node: JsonObject,
        hostFolders: MutableSet<String>,
        mappings: MutableList<Pair<String, String>>
    ) {
        node.arr("volume_bindings")?.mapNotNull { it as? JsonObject }?.forEach { binding ->
            val host = binding.str("host_volume_file").ifBlank { binding.str("host_path") }
            val container = binding.str("mount_point").ifBlank { binding.str("container_path") }
            if (host.isNotBlank()) {
                hostFolders += host
                if (container.isNotBlank()) mappings += container to host
            }
        }
        node.arr("Binds")?.mapNotNull { (it as? JsonPrimitive)?.content }?.forEach { bind ->
            val parts = bind.split(':')
            if (parts.size >= 2) {
                hostFolders += parts[0]
                mappings += parts[1] to parts[0]
            }
        }
        node.arr("Mounts")?.mapNotNull { it as? JsonObject }?.forEach { mount ->
            val src = mount.str("Source")
            val dst = mount.str("Destination")
            if (src.isNotBlank()) {
                hostFolders += src
                if (dst.isNotBlank()) mappings += dst to src
            }
        }
    }

    private fun extractConfigArg(tokens: List<String>): String? {
        val joined = tokens.joinToString(" ")
        val match = Regex("""(?:-c|--config-file)(?:=|\s+)["']?([^\s"']+)["']?""").find(joined)
        return match?.groupValues?.get(1)
    }

    private fun mapContainerPathToHost(
        containerPath: String,
        mappings: List<Pair<String, String>>
    ): String? {
        for ((containerDir, hostDir) in mappings) {
            val cleanContainerDir = containerDir.trimEnd('/')
            if (containerPath == cleanContainerDir) return hostDir
            if (containerPath.startsWith("$cleanContainerDir/")) {
                val rel = containerPath.removePrefix(cleanContainerDir)
                return hostDir.trimEnd('/') + rel
            }
        }
        return null
    }

    private fun parseEnvVariables(arr: JsonArray?): Map<String, String> {
        if (arr == null) return emptyMap()
        val map = LinkedHashMap<String, String>()
        for (el in arr) {
            when (el) {
                is JsonObject -> {
                    val key = el.str("key").ifBlank { el.str("name") }
                    val value = el.str("value")
                    if (key.isNotBlank()) map[key] = value
                }
                is JsonPrimitive -> {
                    val raw = el.content
                    if (raw.contains('=')) {
                        map[raw.substringBefore('=')] = raw.substringAfter('=')
                    }
                }
                else -> Unit
            }
        }
        return map
    }

    private fun toFileStationPath(rawPath: String): String? {
        val clean = rawPath.trim()
        if (clean.isEmpty()) return null
        val withoutVolume = clean.replace(Regex("^/volume\\d+"), "")
        return if (withoutVolume.startsWith("/")) withoutVolume else "/$withoutVolume"
    }

    private fun describeError(err: Throwable): String = when (err) {
        is DsmException -> "失败(${err.code})"
        else -> "失败(${err.message ?: err::class.simpleName})"
    }
}
