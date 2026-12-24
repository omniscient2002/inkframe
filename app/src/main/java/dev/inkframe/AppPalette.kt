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
    MONOCHROME("Alabaster Ink", "Gallery alabaster paper, obsidian ink & crisp sans", "sans-serif-black",
        0xfbf9f5, 0xf1eee8, 0x121214, 0x111214, 0x1d1f23, 0xf8f5ec,
        listOf(0xb84a43, 0x2e5e8e, 0xa8671e, 0x1f736f, 0x785088, 0x3f7040, 0xad7e12), tileRadius = 16, solidHomeTiles = false),
    PAPER_ORCHARD("Rosewood Atelier", "Blush-linen paper, deep rosewood & editorial serif", "serif",
        0xfbf5f0, 0xf1e6dd, 0x7a1f38, 0x24141b, 0x361f29, 0xf7b8ad,
        listOf(0x9b3b58, 0x785243, 0x9e5e34, 0x426b63, 0x734b67, 0x43694c, 0x9e5f35), tileRadius = 20, solidHomeTiles = false),
    BOTANICAL_SAGE("Kyoto Moss", "Warm parchment, forest pine & biophilic serif", "serif",
        0xf4f2ea, 0xe6e7dc, 0x1d4d3a, 0x13201a, 0x1e3027, 0xa8e0bb,
        listOf(0x24543e, 0xb2573d, 0xa6731e, 0x336470, 0x674f74, 0x376c42, 0x8e5e30), tileRadius = 18, solidHomeTiles = false),
    KYOTO_KINTSUGI("Sumi Gold", "Sumi charcoal canvas, brushed gold & jade accents", "serif",
        0x0d0c0b, 0x181614, 0xe6c15c, 0x151311, 0x231f1b, 0xf2d37a,
        listOf(0xe6c15c, 0x6eb8a5, 0xd98664, 0x8eb2d2, 0xc197c2, 0x84b781, 0xeba96a), tileRadius = 16, solidHomeTiles = false),
    MIDNIGHT_INDIGO("Nocturne Atlas", "Abyssal sapphire night, glacier ice & crisp sans", "sans-serif-medium",
        0x080e1b, 0x111b30, 0x82d4fa, 0x0d1526, 0x182540, 0xa9b9ff,
        listOf(0xf472b6, 0x82d4fa, 0xfbbf24, 0x34d399, 0xa9b9ff, 0x4ade80, 0xfb923c), tileRadius = 16, solidHomeTiles = false);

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
    if (ColorUtils.calculateContrast(Color.BLACK, opaque(color)) >= 4.5) Color.BLACK else Color.WHITE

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
