package com.synohub.core.player

import androidx.media3.common.MimeTypes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.Charset

class SubtitleHelperTest {
    @Test
    fun subtitleMimeTypeMapsSupportedFormatsAndRejectsNonSubtitles() {
        assertEquals(MimeTypes.APPLICATION_SUBRIP, subtitleMimeType("movie.srt"))
        assertEquals(MimeTypes.TEXT_VTT, subtitleMimeType("movie.VTT"))
        assertEquals(MimeTypes.TEXT_SSA, subtitleMimeType("anime.ass"))
        assertEquals(MimeTypes.TEXT_SSA, subtitleMimeType("anime.ssa"))
        assertEquals(MimeTypes.APPLICATION_TTML, subtitleMimeType("stream.ttml"))
        assertNull(subtitleMimeType("movie.mp4"))
    }

    @Test
    fun decodeSubtitleTextHandlesUtfBomsAndGb18030Fallback() {
        val utf8Bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "你好世界".toByteArray(Charsets.UTF_8)
        assertEquals("你好世界", decodeSubtitleText(utf8Bom))

        val utf16LeBom = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + "双语字幕".toByteArray(Charsets.UTF_16LE)
        assertEquals("双语字幕", decodeSubtitleText(utf16LeBom))

        val gbBytes = "中文字幕测试".toByteArray(Charset.forName("GB18030"))
        assertEquals("中文字幕测试", decodeSubtitleText(gbBytes))
    }

    @Test
    fun shiftSubtitleTimestampsHandlesSrtVttAndAssWithZeroClamp() {
        val srt = "1\n00:00:01,000 --> 00:00:03,500\nLine 1\n"
        val shiftedSrt = shiftSubtitleTimestamps(srt, "srt", 1500L)
        assertTrue(shiftedSrt.contains("00:00:02,500 --> 00:00:05,000"))

        val clampedSrt = shiftSubtitleTimestamps(srt, "srt", -2000L)
        assertTrue(clampedSrt.contains("00:00:00,000 --> 00:00:01,500"))

        val vtt = "WEBVTT\n\n00:01.000 --> 00:02.500\nHello\n"
        val shiftedVtt = shiftSubtitleTimestamps(vtt, "vtt", 500L)
        assertTrue(shiftedVtt.contains("00:00:01.500 --> 00:00:03.000"))

        val ass = "Dialogue: 0,0:00:02.50,0:00:04.00,Default,,0,0,0,,Line"
        val shiftedAss = shiftSubtitleTimestamps(ass, "ass", 500L)
        assertEquals("Dialogue: 0,0:00:03.00,0:00:04.50,Default,,0,0,0,,Line", shiftedAss)
    }

    @Test
    fun findMatchingSubtitlePrefersExactMatchThenChinesePrefixed() {
        val subs = listOf(
            NasSubtitleEntry("other.srt", "/v/other.srt"),
            NasSubtitleEntry("movie.en.srt", "/v/movie.en.srt"),
            NasSubtitleEntry("movie.chs.ass", "/v/movie.chs.ass"),
            NasSubtitleEntry("sub", "/v/sub", isDir = true)
        )
        assertEquals("/v/movie.chs.ass", findMatchingSubtitle("movie.mkv", subs)?.path)

        val withExact = subs + NasSubtitleEntry("movie.srt", "/v/movie.srt")
        assertEquals("/v/movie.srt", findMatchingSubtitle("movie.mkv", withExact)?.path)

        val singleOther = listOf(NasSubtitleEntry("episode1_zh.srt", "/v/episode1_zh.srt"))
        assertEquals("/v/episode1_zh.srt", findMatchingSubtitle("unrelated_name.mp4", singleOther)?.path)
    }
}
