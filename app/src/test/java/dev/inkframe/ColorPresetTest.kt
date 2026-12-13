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
        for (preset in ColorPreset.entries) {
            assertEquals(preset, ColorPreset.from(preset.name))
        }
    }
}
