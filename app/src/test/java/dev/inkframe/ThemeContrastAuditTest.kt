package dev.inkframe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

class ThemeContrastAuditTest {
    private fun relLuminance(rgb: Int): Double {
        fun channel(v: Int): Double {
            val s = (v and 0xFF) / 255.0
            return if (s <= 0.03928) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
        }
        val r = channel(rgb ushr 16)
        val g = channel(rgb ushr 8)
        val b = channel(rgb)
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    private fun contrast(rgb1: Int, rgb2: Int): Double {
        val l1 = relLuminance(rgb1)
        val l2 = relLuminance(rgb2)
        val hi = maxOf(l1, l2)
        val lo = minOf(l1, l2)
        return (hi + 0.05) / (lo + 0.05)
    }

    @Test fun allThemesHaveAccurateDarkShellClassificationAndStrongAccentContrast() {
        assertEquals(23, ColorPreset.entries.size)
        assertEquals(23, ColorPreset.entries.map { it.label }.toSet().size)

        for (preset in ColorPreset.entries) {
            val shellLum = relLuminance(preset.shell)
            if (preset.darkShell) {
                assertTrue("${preset.name} is marked darkShell=true but shell luminance is $shellLum", shellLum < 0.15)
            } else {
                assertTrue("${preset.name} is marked darkShell=false but shell luminance is $shellLum", shellLum > 0.65)
            }

            val shellAccentContrast = contrast(preset.shellAccent, preset.shell)
            assertTrue(
                "${preset.name} shellAccent contrast against shell too low: $shellAccentContrast",
                shellAccentContrast >= if (preset.hasDesignedTiles) 4.5 else 3.5,
            )

            val playerAccentContrast = contrast(preset.playerAccent, preset.player)
            assertTrue(
                "${preset.name} playerAccent contrast against player too low: $playerAccentContrast",
                playerAccentContrast >= if (preset.hasDesignedTiles) 4.5 else 4.0,
            )

            assertEquals("${preset.name} must have 7 category colors", 7, preset.categoryColors.size)
            for (c in preset.categoryColors) {
                assertTrue("${preset.name} color out of 24-bit RGB bounds: $c", c in 0..0xFFFFFF)
            }
        }
    }
}
