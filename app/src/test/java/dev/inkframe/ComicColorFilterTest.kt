package dev.inkframe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ComicColorFilterTest {
    @Test fun everyPresetProducesValid20ElementMatrixWithUnitAlpha() {
        for (preset in ComicFilterPreset.entries) {
            val m = ComicColorFilter.buildMatrixValues(preset, dimPercent = 0)
            assertEquals(20, m.size)
            assertTrue(m.all { it.isFinite() })
            // Alpha row must preserve full opacity
            assertEquals(0f, m[15], 0.0001f)
            assertEquals(0f, m[16], 0.0001f)
            assertEquals(0f, m[17], 0.0001f)
            assertEquals(1f, m[18], 0.0001f)
            assertEquals(0f, m[19], 0.0001f)
        }
    }

    @Test fun nightDimScalesRgbAndClampsAtSeventyPercent() {
        val dim40 = ComicColorFilter.buildMatrixValues(ComicFilterPreset.ORIGINAL, dimPercent = 40)
        assertEquals(0.6f, dim40[0], 0.001f)
        assertEquals(0.6f, dim40[6], 0.001f)
        assertEquals(0.6f, dim40[12], 0.001f)
        assertEquals(1f, dim40[18], 0.0001f)

        val dimOver = ComicColorFilter.buildMatrixValues(ComicFilterPreset.ORIGINAL, dimPercent = 99)
        assertEquals(0.3f, dimOver[0], 0.001f)
        assertEquals(1f, dimOver[18], 0.0001f)
    }

    @Test fun midnightInvertNegatesRgbChannels() {
        val inv = ComicColorFilter.buildMatrixValues(ComicFilterPreset.MIDNIGHT_INVERT, dimPercent = 0)
        assertTrue(inv[0] < 0f && inv[6] < 0f && inv[12] < 0f)
        assertTrue(inv[4] > 200f)
    }
}
