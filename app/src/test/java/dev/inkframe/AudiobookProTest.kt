package dev.inkframe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudiobookProTest {
    @Test fun smartAutoRewindScalesWithPauseDuration() {
        assertEquals(0, AudiobookProTools.computeAutoRewindMs(3_000L))
        assertEquals(2_000, AudiobookProTools.computeAutoRewindMs(30_000L))
        assertEquals(5_000, AudiobookProTools.computeAutoRewindMs(5 * 60_000L))
        assertEquals(10_000, AudiobookProTools.computeAutoRewindMs(30 * 60_000L))
        assertEquals(15_000, AudiobookProTools.computeAutoRewindMs(3 * 3_600_000L))
    }

    @Test fun sleepFadeVolumeRampsSmoothlyToSilence() {
        assertEquals(1f, AudiobookProTools.sleepFadeVolume(30_000L), 0.0001f)
        assertEquals(1f, AudiobookProTools.sleepFadeVolume(12_000L), 0.0001f)
        val mid = AudiobookProTools.sleepFadeVolume(6_000L)
        val low = AudiobookProTools.sleepFadeVolume(2_000L)
        assertTrue(mid in 0.25f..0.6f)
        assertTrue(low in 0.02f..mid)
        assertEquals(0f, AudiobookProTools.sleepFadeVolume(0L), 0.0001f)
    }

    @Test fun characterGlossaryRoundTripsJson() {
        val cast = listOf(
            CharacterEntry("Paul Atreides", "Son of Duke Leto & Lady Jessica"),
            CharacterEntry("Stilgar", "Fremen Naib of Sietch Tabr"),
        )
        val decoded = AudiobookProTools.decodeGlossary(AudiobookProTools.encodeGlossary(cast))
        assertEquals(cast, decoded)
    }
}
