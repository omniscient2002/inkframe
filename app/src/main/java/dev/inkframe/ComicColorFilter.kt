package dev.inkframe

import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter

internal enum class ComicFilterPreset(val label: String, val subtitle: String) {
    ORIGINAL("Original", "Unmodified artwork and colors"),
    WARM_PAPER("Warm paper", "Soft amber tint that cuts harsh blue light"),
    MIDNIGHT_INVERT("Midnight invert", "Dark background for white PDFs and manga"),
    GRAYSCALE("True grayscale", "Crisp monochrome ink"),
    HIGH_CONTRAST("E-Ink crisp", "Boosted blacks and clean highlights"),
}

/**
 * Mihon-inspired real-time hardware ColorMatrix filter engine for Comics, Manga, and PDFs,
 * including an ultra-low night dim multiplier (`0..70%`) that goes below Android's system brightness floor.
 */
internal object ComicColorFilter {
    fun buildMatrixValues(preset: ComicFilterPreset, dimPercent: Int = 0): FloatArray {
        val dim = 1f - (dimPercent.coerceIn(0, 70) / 100f)
        val base = when (preset) {
            ComicFilterPreset.ORIGINAL -> floatArrayOf(
                1f, 0f, 0f, 0f, 0f,
                0f, 1f, 0f, 0f, 0f,
                0f, 0f, 1f, 0f, 0f,
                0f, 0f, 0f, 1f, 0f,
            )
            ComicFilterPreset.WARM_PAPER -> floatArrayOf(
                1.00f, 0f, 0f, 0f, 4f,
                0f, 0.93f, 0f, 0f, 0f,
                0f, 0f, 0.80f, 0f, 0f,
                0f, 0f, 0f, 1f, 0f,
            )
            ComicFilterPreset.MIDNIGHT_INVERT -> floatArrayOf(
                -0.92f, 0f, 0f, 0f, 236f,
                0f, -0.92f, 0f, 0f, 234f,
                0f, 0f, -0.92f, 0f, 228f,
                0f, 0f, 0f, 1f, 0f,
            )
            ComicFilterPreset.GRAYSCALE -> floatArrayOf(
                0.299f, 0.587f, 0.114f, 0f, 0f,
                0.299f, 0.587f, 0.114f, 0f, 0f,
                0.299f, 0.587f, 0.114f, 0f, 0f,
                0f, 0f, 0f, 1f, 0f,
            )
            ComicFilterPreset.HIGH_CONTRAST -> {
                val c = 1.28f
                val t = (-0.5f * c + 0.5f) * 255f
                floatArrayOf(
                    c, 0f, 0f, 0f, t,
                    0f, c, 0f, 0f, t,
                    0f, 0f, c, 0f, t,
                    0f, 0f, 0f, 1f, 0f,
                )
            }
        }
        if (dim >= 0.999f) return base
        // Scale RGB rows and RGB offsets uniformly by dim factor (leaving alpha row untouched)
        return FloatArray(20) { idx ->
            if (idx < 15) base[idx] * dim else base[idx]
        }
    }

    fun toColorFilter(preset: ComicFilterPreset, dimPercent: Int = 0): ColorMatrixColorFilter? {
        if (preset == ComicFilterPreset.ORIGINAL && dimPercent.coerceIn(0, 70) == 0) return null
        return ColorMatrixColorFilter(ColorMatrix(buildMatrixValues(preset, dimPercent)))
    }
}
