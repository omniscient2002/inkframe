package dev.inkframe

import org.junit.Assert.assertEquals
import org.junit.Test

class MusicSeekTest {
    @Test fun progressClampsToTheTrackAndHandlesUnknownDuration() {
        assertEquals(0, musicProgress(15_000, -1, 10_000))
        assertEquals(0, musicProgress(-1, 30_000, 10_000))
        assertEquals(10_000, musicProgress(45_000, 30_000, 10_000))
        assertEquals(5_000, musicProgress(15_000, 30_000, 10_000))
    }

    @Test fun seekScalingDoesNotOverflowLongDurations() {
        val duration = 9_000_000_000_000_000L
        assertEquals(duration / 2, scaleMusicSeek(5_000, 10_000, duration))
        assertEquals(duration, scaleMusicSeek(10_001, 10_000, duration))
        assertEquals(0L, scaleMusicSeek(50, 0, duration))
    }
}
