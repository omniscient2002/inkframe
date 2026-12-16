package dev.inkframe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PodcastProTest {
    @Test fun parsesWebVttAndSrtTranscriptsWithSeekTimestamps() {
        val vtt = """
            WEBVTT

            00:01.250 --> 00:04.500
            <v Host>Welcome back to <i>Inkframe Radio</i>.</v>

            01:02:03.400 --> 01:02:08.000
            Today we talk about typography &amp; design.
        """.trimIndent()
        val cues = PodcastEngine.parseTranscriptCues(vtt)
        assertEquals(2, cues.size)
        assertEquals(1_250L, cues[0].startMs)
        assertEquals("Welcome back to Inkframe Radio.", cues[0].text)
        assertEquals(3_723_400L, cues[1].startMs)
        assertEquals("Today we talk about typography & design.", cues[1].text)

        val srt = """
            1
            00:00:10,500 --> 00:00:14,000
            First line
            second line
        """.trimIndent()
        val srtCues = PodcastEngine.parseTranscriptCues(srt)
        assertEquals(1, srtCues.size)
        assertEquals(10_500L, srtCues[0].startMs)
        assertEquals("First line second line", srtCues[0].text)
    }

    @Test fun fallsBackToParagraphsForPlainTranscripts() {
        val plain = "Opening paragraph.\n\nSecond paragraph with detail."
        val cues = PodcastEngine.parseTranscriptCues(plain)
        assertEquals(2, cues.size)
        assertEquals(0L, cues[0].startMs)
        assertTrue(cues[1].text.contains("Second paragraph"))
    }

    @Test fun encodesAndDecodesPodcastSnipsRoundTrip() {
        val original = listOf(
            PodcastSnip("s1", "ep-1", "Episode One", 95_000L, "Great quote about \"architecture\" #design", 1700000L),
            PodcastSnip("s2", "ep-2", "Episode Two", 12_345L, "Follow up idea", 1700500L),
        )
        val decoded = PodcastEngine.decodeSnips(PodcastEngine.encodeSnips(original))
        assertEquals(original, decoded)
    }
}
