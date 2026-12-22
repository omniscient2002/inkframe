package dev.inkframe

import android.app.Activity
import android.content.Context
import android.graphics.Color
import androidx.core.graphics.ColorUtils
import androidx.core.view.WindowCompat

internal enum class ColorPreset(
    val label: String,
    val description: String,
    val headingFace: String,
    val shell: Int,
    val shellSurface: Int,
    val shellAccent: Int,
    val player: Int,
    val playerSurface: Int,
    val playerAccent: Int,
    /** 7 category signature colors: Comics, Books, Audio/Podcasts, Music, Video, Feeds, Notes */
    val categoryColors: List<Int>,
    val tileRadius: Int = 13,
    val solidHomeTiles: Boolean = false,
) {
    MONOCHROME("Obsidian Ink", "Alabaster paper, architectural black & crisp bold sans", "sans-serif-black",
        0xf8f6f1, 0xefece5, 0x111111, 0x111214, 0x1e2024, 0xf8f5ec,
        listOf(0xc04d46, 0x36699b, 0xae6c20, 0x257d79, 0x805790, 0x4b7a47, 0xb8860b), tileRadius = 13, solidHomeTiles = false),
    PAPER_ORCHARD("Paper Orchard", "Warm blush-linen paper, deep mulberry ink & editorial serif curves", "serif",
        0xfaf4ec, 0xf0e4da, 0x8a2e47, 0x26161d, 0x38222c, 0xf6b3a8,
        listOf(0xa14361, 0x7f5a4b, 0xa46439, 0x4d736b, 0x7b526e, 0x4c7055, 0xa6653b), tileRadius = 18, solidHomeTiles = false),
    BOTANICAL_SAGE("Botanical Sage", "Oat parchment, calm forest pine & biophilic serif serenity", "serif",
        0xf3f1e9, 0xe5e6dc, 0x2d5a43, 0x15211b, 0x213229, 0xa7dfb9,
        listOf(0x2d5a43, 0xb85d42, 0xb07a22, 0x3a6b78, 0x6d557a, 0x3e7347, 0x966434), tileRadius = 15, solidHomeTiles = false),
    KYOTO_KINTSUGI("Kyoto Kintsugi", "Sumi charcoal dark canvas, 24k liquid gold & jade celadon", "serif",
        0x11100f, 0x1c1a18, 0xe0b84c, 0x171513, 0x25211d, 0xf0cf74,
        listOf(0xe0b84c, 0x6eb5a3, 0xd48462, 0x8eb0cf, 0xbc93bd, 0x82b37f, 0xe6a667), tileRadius = 12, solidHomeTiles = false),
    MIDNIGHT_INDIGO("Midnight Atlas", "Abyssal sapphire dark mode, luminous glacier ice & crisp sans", "sans-serif-medium",
        0x0b1220, 0x141f33, 0x7dd3fc, 0x0f172a, 0x1c2942, 0xa5b4fc,
        listOf(0xf472b6, 0x7dd3fc, 0xfbbf24, 0x34d399, 0xa5b4fc, 0x4ade80, 0xfb923c), tileRadius = 10, solidHomeTiles = false);

    val hasDesignedTiles get() = tileRadius != 13

    val darkShell get() = this == KYOTO_KINTSUGI || this == MIDNIGHT_INDIGO

    companion object {
        const val preference = "color-preset"

        fun from(value: String?) = when (value) {
            "EDITORIAL", "STUDIO_LINEN", "SUNROOM", "RISOGRAPH_PRINT" -> PAPER_ORCHARD
            "BOTANICAL_CAFE", "KYOTO_MATCHA", "COLLECTORS", "SIGNAL_GRID", "HARBOR_ATLAS" -> BOTANICAL_SAGE
            "OLED_OBSIDIAN", "TERRACOTTA_DUSK", "VELVET_NOCTURNE" -> KYOTO_KINTSUGI
            "MIDNIGHT", "AURORA_INK", "SOLARIZED_DUSK", "DEEP_REEF", "CONCERT_INK" -> MIDNIGHT_INDIGO
            "BRIGHT", "COLOR_BLOCK", "NORDIC_FROST", "E_INK" -> MONOCHROME
            else -> entries.firstOrNull { it.name == value } ?: MONOCHROME
        }
    }
}

internal enum class PaletteArea(private val categoryIndex: Int) {
    HOME(-1), COMICS(0), MANGA(0), BOOKS(1), AUDIO(2), MUSIC(3), VIDEO(4), FEEDS(5), NOTES(6);

    private val preset get() = ReaderStyle.preset
    private val dark get() = !ReaderStyle.light

    fun markerFor(preset: ColorPreset) = opaque(preset.categoryColors[categoryIndex % preset.categoryColors.size])
    val marker get() = markerFor(preset)

    fun accentFor(preset: ColorPreset): Int {
        if (this == HOME) {
            val custom = ReaderStyle.customAccentRgb?.takeIf { preset == ReaderStyle.preset }
            if (custom != null) {
                var tint = opaque(custom)
                val toward = if (ReaderStyle.light) Color.BLACK else Color.WHITE
                val base = if (ReaderStyle.light) opaque(0xf4f2ec) else opaque(0x121316)
                var guard = 0
                while (ColorUtils.calculateContrast(tint, base) < 4.5 && guard++ < 8) {
                    tint = ColorUtils.blendARGB(tint, toward, .18f)
                }
                return tint
            }
            return when {
                ReaderStyle.light && preset.darkShell -> opaque(0x006577)
                !ReaderStyle.light && !preset.darkShell -> if (preset == MONOCHROME) Color.WHITE else
                    ColorUtils.blendARGB(Color.WHITE, opaque(preset.shellAccent), .35f)
                else -> opaque(preset.shellAccent)
            }
        }
        if (this == MUSIC && dark) return opaque(preset.playerAccent)
        var tint = markerFor(preset)
        val toward = if (ReaderStyle.light) Color.BLACK else Color.WHITE
        val base = if (ReaderStyle.light) opaque(0xeceae5) else opaque(0x26292e)
        while (ColorUtils.calculateContrast(tint, base) < 5.0) {
            tint = ColorUtils.blendARGB(tint, toward, .16f)
        }
        return tint
    }

    val accent get() = accentFor(preset)
    val background: Int get() = when {
        dark && ReaderStyle.oledBlack -> opaque(0x000000)
        this == MUSIC && dark -> opaque(preset.player)
        ReaderStyle.light != preset.darkShell -> opaque(preset.shell)
        ReaderStyle.light -> opaque(0xf7f6f0)
        else -> opaque(0x151719)
    }.let { base ->
        if (dark && ReaderStyle.oledBlack) base
        else if (this == HOME || (this == MUSIC && dark) || (preset == MONOCHROME && this != MUSIC)) base
        else ColorUtils.blendARGB(base, marker, .065f)
    }
    val surface: Int get() = when {
        dark && ReaderStyle.oledBlack -> opaque(0x101116)
        this == MUSIC && dark -> opaque(preset.playerSurface)
        ReaderStyle.light != preset.darkShell -> opaque(preset.shellSurface)
        ReaderStyle.light -> opaque(0xeeece5)
        else -> opaque(0x232629)
    }.let { base ->
        if (dark && ReaderStyle.oledBlack) {
            if (this == HOME) base else ColorUtils.blendARGB(base, marker, .08f)
        } else if (this == HOME || (this == MUSIC && dark) || (preset == MONOCHROME && this != MUSIC)) base
        else ColorUtils.blendARGB(base, marker, .10f)
    }
    val ink get() = opaque(if (dark) 0xf8f4eb else 0x121212)
    val muted get() = opaque(if (dark) 0xccc4bc else 0x4d4c48)
    val rule get() = ColorUtils.blendARGB(background, muted, .30f)
    val onAccent get() = readableOn(accent)
}

internal object FeedsStyle {
    val background get() = PaletteArea.FEEDS.background
    val surface get() = PaletteArea.FEEDS.surface
    val ink get() = PaletteArea.FEEDS.ink
    val muted get() = PaletteArea.FEEDS.muted
    val accent get() = PaletteArea.FEEDS.accent
    val onAccent get() = PaletteArea.FEEDS.onAccent
    val rule get() = PaletteArea.FEEDS.rule
}

internal object NotesStyle {
    val background get() = PaletteArea.NOTES.background
    val surface get() = PaletteArea.NOTES.surface
    val ink get() = PaletteArea.NOTES.ink
    val muted get() = PaletteArea.NOTES.muted
    val accent get() = PaletteArea.NOTES.accent
    val onAccent get() = PaletteArea.NOTES.onAccent
    val rule get() = PaletteArea.NOTES.rule
}

internal object CommunityStyle {
    private val dark get() = !ReaderStyle.light
    val background get() = PaletteArea.HOME.background
    val surface get() = PaletteArea.HOME.surface
    val surfaceAlt get() = ColorUtils.blendARGB(surface, ink, if (dark) .08f else .06f)
    val accent get() = PaletteArea.HOME.accent
    val secondary get() = opaque(if (dark) 0x60a5fa else 0x2563eb)
    val ink get() = PaletteArea.HOME.ink
    val muted get() = PaletteArea.HOME.muted
    val rule get() = PaletteArea.HOME.rule
    val onAccent get() = readableOn(accent)
}

private val MONOCHROME = ColorPreset.MONOCHROME
private fun opaque(color: Int) = color or (0xff shl 24)

internal fun readableOn(color: Int) =
    if (ColorUtils.calculateContrast(Color.BLACK, color) >= 4.5) Color.BLACK else Color.WHITE

internal fun Activity.loadAppAppearance() {
    val prefs = getSharedPreferences("reader", Context.MODE_PRIVATE)
    val theme = prefs.getString("theme", "system")
    ReaderStyle.preset = ColorPreset.from(prefs.getString(ColorPreset.preference, null))
    ReaderStyle.light = theme == "light" || (theme == "system" && !ReaderStyle.preset.darkShell)
    ReaderStyle.reduceMotion = prefs.getBoolean("reduce-motion", false)
    ReaderStyle.oledBlack = prefs.getBoolean("oled-black", false)
    ReaderStyle.customAccentRgb = prefs.getString("custom-accent", null)?.let(ThemeStudio::parseHexRgb)
    ReaderStyle.customHeadingFace = prefs.getString("custom-heading-face", null)?.takeIf { it.isNotBlank() }
    setTheme(if (ReaderStyle.light) R.style.InkframeLight else R.style.InkframeDark)
}

internal fun Activity.applyAppSystemBars(light: Boolean = ReaderStyle.light) {
    WindowCompat.getInsetsController(window, window.decorView).apply {
        isAppearanceLightStatusBars = light
        isAppearanceLightNavigationBars = light
    }
}
