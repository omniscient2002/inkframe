package dev.inkframe

import org.junit.Assert.assertEquals
import org.junit.Test

class ColorPresetTest {
    @Test fun freshAndLegacyDefaultsUseMonochrome() {
        for (stored in listOf(null, "DEFAULT", "MINIMAL", "unknown")) {
            assertEquals(ColorPreset.MONOCHROME, ColorPreset.from(stored))
        }
        assertEquals(ColorPreset.COLOR_BLOCK, ColorPreset.from("BRIGHT"))
    }

    @Test fun everyThemeRoundTripsByItsPreferenceValue() {
        assertEquals(18, ColorPreset.entries.size)
        for (preset in ColorPreset.entries) {
            assertEquals(preset, ColorPreset.from(preset.name))
            assertEquals("Preset ${preset.name} must define 7 category signature colors", 7, preset.categoryColors.size)
            assert(preset.label.isNotBlank())
            assert(preset.description.isNotBlank())
        }
    }
}
