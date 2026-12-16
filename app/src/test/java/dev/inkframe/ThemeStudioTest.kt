package dev.inkframe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeStudioTest {
    @Test fun parsesShortAndFullHexColorsAndRejectsInvalidInput() {
        assertEquals(0xC25438, ThemeStudio.parseHexRgb("#C25438"))
        assertEquals(0x14B8A6, ThemeStudio.parseHexRgb("14b8a6"))
        assertEquals(0xAABBCC, ThemeStudio.parseHexRgb("#abc"))
        assertEquals(0x00FF00, ThemeStudio.parseHexRgb("0x00FF00"))
        assertNull(ThemeStudio.parseHexRgb(""))
        assertNull(ThemeStudio.parseHexRgb("#GGGGGG"))
        assertNull(ThemeStudio.parseHexRgb("#12345"))
    }

    @Test fun formatsHexRgbUppercaseWithLeadingHash() {
        assertEquals("#000000", ThemeStudio.formatHexRgb(0))
        assertEquals("#C25438", ThemeStudio.formatHexRgb(0xC25438))
        assertEquals("#0F1A2B", ThemeStudio.formatHexRgb(0xFF0F1A2B.toInt()))
    }

    @Test fun validatesHeadingFacesAndNewPresets() {
        assertTrue(ThemeStudio.isValidHeadingFace("serif"))
        assertTrue(ThemeStudio.isValidHeadingFace("monospace"))
        assertFalse(ThemeStudio.isValidHeadingFace("comic-sans-invalid"))
        assertTrue(ColorPreset.OLED_OBSIDIAN.darkShell)
        assertEquals(0x000000, ColorPreset.OLED_OBSIDIAN.shell)
        assertFalse(ColorPreset.KYOTO_MATCHA.darkShell)
    }
}
