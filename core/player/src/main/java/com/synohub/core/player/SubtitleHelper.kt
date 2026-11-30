package com.synohub.core.player

import androidx.media3.common.MimeTypes
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.Locale

data class NasSubtitleEntry(
    val name: String,
    val path: String,
    val isDir: Boolean = false
)

val SUBTITLE_EXTENSIONS = setOf("srt", "vtt", "ass", "ssa", "ttml", "xml")

private val CHINESE_SUB_TAGS = setOf(
    "zh", "zho", "chi", "chs", "cht", "cn", "sc", "tc",
    "zh-cn", "zh-tw", "zh-hk", "zh_hans", "zh_hant", "中文", "简体", "繁体", "中英", "双语"
)

fun isSubtitleFileName(name: String): Boolean =
    name.substringAfterLast('.', "").lowercase(Locale.ROOT) in SUBTITLE_EXTENSIONS

fun subtitleMimeType(fileName: String): String? =
    when (fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
        "srt" -> MimeTypes.APPLICATION_SUBRIP
        "vtt" -> MimeTypes.TEXT_VTT
        "ass", "ssa" -> MimeTypes.TEXT_SSA
        "ttml", "xml" -> MimeTypes.APPLICATION_TTML
        else -> null
    }

/**
 * Decodes subtitle bytes cleanly, handling UTF BOMs and falling back from strict UTF-8 to GB18030.
 */
fun decodeSubtitleText(rawBytes: ByteArray): String {
    if (rawBytes.isEmpty()) return ""
    val decoded = when {
        rawBytes.size >= 3 &&
            rawBytes[0] == 0xEF.toByte() &&
            rawBytes[1] == 0xBB.toByte() &&
            rawBytes[2] == 0xBF.toByte() ->
            String(rawBytes, 3, rawBytes.size - 3, Charsets.UTF_8)

        rawBytes.size >= 2 &&
            rawBytes[0] == 0xFF.toByte() &&
            rawBytes[1] == 0xFE.toByte() ->
            String(rawBytes, 2, rawBytes.size - 2, Charsets.UTF_16LE)

        rawBytes.size >= 2 &&
            rawBytes[0] == 0xFE.toByte() &&
            rawBytes[1] == 0xFF.toByte() ->
            String(rawBytes, 2, rawBytes.size - 2, Charsets.UTF_16BE)

        else -> runCatching {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(rawBytes))
                .toString()
        }.getOrElse {
            val gb = runCatching { Charset.forName("GB18030") }.getOrElse { Charsets.ISO_8859_1 }
            String(rawBytes, gb)
        }
    }
    return decoded.removePrefix("\uFEFF")
}

private val SRT_RANGE_REGEX =
    Regex("""(\d{1,2}):(\d{2}):(\d{2})[,.](\d{1,3})(\s*-->\s*)(\d{1,2}):(\d{2}):(\d{2})[,.](\d{1,3})""")

private val VTT_RANGE_REGEX =
    Regex("""(?:(\d{1,2}):)?(\d{2}):(\d{2})\.(\d{1,3})(\s*-->\s*)(?:(\d{1,2}):)?(\d{2}):(\d{2})\.(\d{1,3})""")

private val ASS_LINE_REGEX =
    Regex("""^(Dialogue:\s*[^,]*,\s*)(\d+):(\d{2}):(\d{2})\.(\d{2})(\s*,\s*)(\d+):(\d{2}):(\d{2})\.(\d{2})(.*)$""")

/**
 * Shifts SRT, VTT, or ASS/SSA subtitle timestamps by [offsetMs], clamping at 0ms.
 */
fun shiftSubtitleTimestamps(content: String, extension: String, offsetMs: Long): String {
    if (offsetMs == 0L || content.isEmpty()) return content
    return when (extension.lowercase(Locale.ROOT)) {
        "srt" -> SRT_RANGE_REGEX.replace(content) { m ->
            val start = parseMs(m.groupValues[1], m.groupValues[2], m.groupValues[3], m.groupValues[4].padEnd(3, '0'))
            val end = parseMs(m.groupValues[6], m.groupValues[7], m.groupValues[8], m.groupValues[9].padEnd(3, '0'))
            "${formatSrtMs((start + offsetMs).coerceAtLeast(0L))}${m.groupValues[5]}${formatSrtMs((end + offsetMs).coerceAtLeast(0L))}"
        }

        "vtt" -> VTT_RANGE_REGEX.replace(content) { m ->
            val h1 = m.groupValues[1].ifBlank { "0" }
            val h2 = m.groupValues[6].ifBlank { "0" }
            val start = parseMs(h1, m.groupValues[2], m.groupValues[3], m.groupValues[4].padEnd(3, '0'))
            val end = parseMs(h2, m.groupValues[7], m.groupValues[8], m.groupValues[9].padEnd(3, '0'))
            "${formatVttMs((start + offsetMs).coerceAtLeast(0L))}${m.groupValues[5]}${formatVttMs((end + offsetMs).coerceAtLeast(0L))}"
        }

        "ass", "ssa" -> content.lines().joinToString("\n") { line ->
            val m = ASS_LINE_REGEX.matchEntire(line) ?: return@joinToString line
            val start = parseMs(m.groupValues[2], m.groupValues[3], m.groupValues[4], "${m.groupValues[5]}0")
            val end = parseMs(m.groupValues[7], m.groupValues[8], m.groupValues[9], "${m.groupValues[10]}0")
            "${m.groupValues[1]}${formatAssMs((start + offsetMs).coerceAtLeast(0L))}${m.groupValues[6]}${formatAssMs((end + offsetMs).coerceAtLeast(0L))}${m.groupValues[11]}"
        }

        else -> content
    }
}

private fun parseMs(h: String, m: String, s: String, ms: String): Long =
    h.toLong() * 3_600_000L + m.toLong() * 60_000L + s.toLong() * 1_000L + ms.take(3).toLong()

private fun formatSrtMs(totalMs: Long): String {
    val safe = totalMs.coerceAtLeast(0L)
    val h = safe / 3_600_000L
    val m = (safe % 3_600_000L) / 60_000L
    val s = (safe % 60_000L) / 1_000L
    val ms = safe % 1_000L
    return String.format(Locale.US, "%02d:%02d:%02d,%03d", h, m, s, ms)
}

private fun formatVttMs(totalMs: Long): String {
    val safe = totalMs.coerceAtLeast(0L)
    val h = safe / 3_600_000L
    val m = (safe % 3_600_000L) / 60_000L
    val s = (safe % 60_000L) / 1_000L
    val ms = safe % 1_000L
    return String.format(Locale.US, "%02d:%02d:%02d.%03d", h, m, s, ms)
}

private fun formatAssMs(totalMs: Long): String {
    val safe = totalMs.coerceAtLeast(0L)
    val h = safe / 3_600_000L
    val m = (safe % 3_600_000L) / 60_000L
    val s = (safe % 60_000L) / 1_000L
    val cs = (safe % 1_000L) / 10L
    return String.format(Locale.US, "%d:%02d:%02d.%02d", h, m, s, cs)
}

/**
 * Picks the best matching subtitle from sibling files in the same folder:
 * exact stem > stem prefix with Chinese tag > stem prefix > single subtitle in folder.
 */
fun findMatchingSubtitle(videoName: String, siblings: List<NasSubtitleEntry>): NasSubtitleEntry? {
    val subs = siblings.filter { !it.isDir && isSubtitleFileName(it.name) }
    if (subs.isEmpty()) return null
    val videoStem = videoName.substringBeforeLast('.', videoName).lowercase(Locale.ROOT)
    if (videoStem.isBlank()) return subs.singleOrNull()

    subs.firstOrNull { sub ->
        sub.name.substringBeforeLast('.', sub.name).lowercase(Locale.ROOT) == videoStem
    }?.let { return it }

    val prefixed = subs.filter { sub ->
        val subStem = sub.name.substringBeforeLast('.', sub.name).lowercase(Locale.ROOT)
        subStem.startsWith("$videoStem.") || subStem.startsWith("$videoStem-") || subStem.startsWith("${videoStem}_")
    }
    if (prefixed.isNotEmpty()) {
        prefixed.firstOrNull { sub ->
            val suffix = sub.name.substringBeforeLast('.').drop(videoStem.length).lowercase(Locale.ROOT)
            CHINESE_SUB_TAGS.any { tag -> suffix.contains(tag) }
        }?.let { return it }
        return prefixed.first()
    }

    return subs.singleOrNull()
}

/**
 * Materializes a UTF-8 subtitle file in app cache (pruning older cached subtitle files).
 */
fun writeSubtitleCacheFile(
    cacheDir: File,
    fileName: String,
    utf8Text: String,
    offsetMs: Long
): File {
    val ext = fileName.substringAfterLast('.', "srt").lowercase(Locale.ROOT)
        .takeIf { it in SUBTITLE_EXTENSIONS } ?: "srt"
    val subDir = File(cacheDir, "synohub_subs").apply { mkdirs() }
    subDir.listFiles()
        ?.sortedByDescending { it.lastModified() }
        ?.drop(15)
        ?.forEach { runCatching { it.delete() } }

    val safeName = fileName.substringBeforeLast('.').replace(Regex("""[^\w.-]"""), "_").take(36)
    val shifted = shiftSubtitleTimestamps(utf8Text, ext, offsetMs)
    val target = File(subDir, "${safeName}_${System.nanoTime()}.$ext")
    target.writeText(shifted, Charsets.UTF_8)
    return target
}
