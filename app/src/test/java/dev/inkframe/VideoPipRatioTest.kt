package dev.inkframe

import org.junit.Assert.assertEquals
import org.junit.Test

class VideoPipRatioTest {
    @Test fun keepsPortraitAndAnamorphicRatios() {
        assertEquals(5625, pipRatioNumerator(1080, 1920, 1f))
        assertEquals(20000, pipRatioNumerator(720, 480, 4f / 3f))
    }

    @Test fun clampsExtremeRatiosAndHandlesMissingMetadata() {
        assertEquals(4185, pipRatioNumerator(1, 100, 1f))
        assertEquals(23900, pipRatioNumerator(100, 1, 1f))
        assertEquals(17778, pipRatioNumerator(1920, 0, 1f))
        assertEquals(17778, pipRatioNumerator(1920, 1080, Float.NaN))
    }
}
