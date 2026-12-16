package dev.inkframe

import androidx.media3.common.MimeTypes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoCinemaToolsTest {
    @Test
    fun recognizesUniversalVideoAndSubtitleFormats() {
        for (f in listOf("movie.mkv", "clip.mp4", "anime.webm", "classic.avi", "cam.mov", "stream.ts")) {
            assertTrue("Expected video: $f", VideoCinemaTools.isSupportedVideo(f))
        }
        assertEquals(MimeTypes.APPLICATION_SUBRIP, VideoCinemaTools.subtitleMimeType("srt"))
        assertEquals(MimeTypes.TEXT_VTT, VideoCinemaTools.subtitleMimeType("vtt"))
        assertEquals(MimeTypes.TEXT_SSA, VideoCinemaTools.subtitleMimeType("ass"))
        assertEquals(MimeTypes.TEXT_SSA, VideoCinemaTools.subtitleMimeType("ssa"))
        assertEquals(MimeTypes.APPLICATION_TTML, VideoCinemaTools.subtitleMimeType("ttml"))
    }

    @Test
    fun shiftsSrtAndVttTimestampsAccurately() {
        val srt = "1\n00:00:01,500 --> 00:00:03,250\nWelcome to InkFrame!\n"
        val plus = VideoCinemaTools.shiftSubtitles(srt, 750L)
        assertTrue(plus.contains("00:00:02,250 --> 00:00:04,000"))

        val clamped = VideoCinemaTools.shiftSubtitles(srt, -5000L)
        assertTrue(clamped.contains("00:00:00,000 --> 00:00:00,000"))
    }

    @Test
    fun formatsRemainingWatchTime() {
        assertEquals("45m left", VideoCinemaTools.formatRemaining(15 * 60_000L, 60 * 60_000L))
        assertEquals("1h 30m left", VideoCinemaTools.formatRemaining(0L, 90 * 60_000L))
        assertEquals("Watched", VideoCinemaTools.formatRemaining(59_500L, 60_000L))
    }
}
