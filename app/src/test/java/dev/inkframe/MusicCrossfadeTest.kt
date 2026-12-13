package dev.inkframe

import org.junit.Assert.assertEquals
import org.junit.Test

class MusicCrossfadeTest {
    @Test fun aLateStartStillReachesFullGainAtTheTrackBoundary() {
        assertEquals(0f, musicCrossfadeFraction(58_000, 57_900, 60_000), 0f)
        assertEquals(.5f, musicCrossfadeFraction(58_000, 59_000, 60_000), 0f)
        assertEquals(1f, musicCrossfadeFraction(58_000, 60_250, 60_000), 0f)
        assertEquals(0f, musicCrossfadeFraction(60_000, 60_000, 60_000), 0f)
    }
}
