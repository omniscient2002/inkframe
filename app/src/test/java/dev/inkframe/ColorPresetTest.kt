package dev.inkframe

import org.junit.Assert.assertEquals
import org.junit.Test

class ColorPresetTest {
    @Test fun freshAndLegacyDefaultsMapCleanlyToFiveCuratedThemes() {
        for (stored in listOf(null, "DEFAULT", "MINIMAL", "unknown", "BRIGHT", "COLOR_BLOCK")) {
            assertEquals(ColorPreset.MONOCHROME, ColorPreset.from(stored))
        }
        assertEquals(ColorPreset.PAPER_ORCHARD, ColorPreset.from("EDITORIAL"))
        assertEquals(ColorPreset.BOTANICAL_SAGE, ColorPreset.from("BOTANICAL_CAFE"))
        assertEquals(ColorPreset.KYOTO_KINTSUGI, ColorPreset.from("OLED_OBSIDIAN"))
        assertEquals(ColorPreset.MIDNIGHT_INDIGO, ColorPreset.from("MIDNIGHT"))
    }

    @Test fun everyThemeRoundTripsByItsPreferenceValue() {
        assertEquals(5, ColorPreset.entries.size)
        for (preset in ColorPreset.entries) {
            assertEquals(preset, ColorPreset.from(preset.name))
            assertEquals("Preset ${preset.name} must define 7 category signature colors", 7, preset.categoryColors.size)
            assert(preset.label.isNotBlank())
            assert(preset.description.isNotBlank())
        }
    }
}
