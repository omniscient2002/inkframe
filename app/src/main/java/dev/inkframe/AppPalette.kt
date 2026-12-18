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
    MONOCHROME("Monochrome", "Porcelain, black and artwork", "sans-serif-black",
        0xf8f6f1, 0xf0ede6, 0x111111, 0x121212, 0x242424, 0xf8f5ec,
        listOf(0xc04d46, 0x36699b, 0xae6c20, 0x257d79, 0x805790, 0x4b7a47, 0xb8860b)),
    EDITORIAL("Editorial Paper", "Ivory, cobalt and oxblood", "serif",
        0xfaf1e2, 0xf4e5ce, 0x123edb, 0x54191b, 0x6d2428, 0xffad99,
        listOf(0xa74432, 0x396480, 0x746091, 0x9e542f, 0x326475, 0x3c7557, 0xb37422)),
    STUDIO_LINEN("Studio Linen", "Warm alabaster, terracotta and pine ink", "serif",
        0xf7f2ea, 0xefe7db, 0xc25438, 0x1c2520, 0x2a3630, 0xe89b72,
        listOf(0xc25438, 0x2d5e52, 0xb87a28, 0x3d5a80, 0x6c4f7a, 0x4b7843, 0xa8576d)),
    COLOR_BLOCK("Color Block", "Bright tiles and a cobalt navigation bar", "sans-serif-black",
        0xffffff, 0xf0f2ff, 0x1433ec, 0x34062f, 0x4c1345, 0xff706b,
        listOf(0xff5457, 0xffcc20, 0x14d9c3, 0xff2b91, 0x36b3f2, 0x22c55e, 0xa855f7)),
    MIDNIGHT("Midnight", "Navy, cyan and warm copper", "sans-serif-condensed-medium",
        0x0c1623, 0x142235, 0x5bf6ff, 0x301213, 0x492024, 0xffb879,
        listOf(0xff9685, 0x91c4ff, 0xffcc82, 0xfca385, 0x69d6ee, 0x6ee7b7, 0xd8b4fe)),
    AURORA_INK("Aurora Ink", "Obsidian slate, electric aurora teal and violet", "sans-serif-medium",
        0x090d16, 0x131a29, 0x38f2c7, 0x0e1320, 0x1a2236, 0xa78bfa,
        listOf(0xf472b6, 0x60a5fa, 0xfbbf24, 0x38f2c7, 0xa78bfa, 0x34d399, 0xfb7185)),
    SOLARIZED_DUSK("Solarized Dusk", "Low-glare dusk teal, amber gold and coral", "serif",
        0x07262e, 0x0d3640, 0xd9a036, 0x062027, 0x103842, 0x2aa198,
        listOf(0xcb4b16, 0x268bd2, 0xb58900, 0x2aa198, 0x6c71c4, 0x859900, 0xd33682)),
    COLLECTORS("Collector’s Shelf", "Pale mint, forest green and amber", "serif",
        0xebf1df, 0xf8f3e5, 0x254727, 0x653005, 0x793c0a, 0xffbb65,
        listOf(0x4d602e, 0x984728, 0x474d66, 0x9e540a, 0x34565d, 0x3b6e4c, 0x875427)),
    KYOTO_KINTSUGI("Kyoto Kintsugi", "Sumi ink, antique gold and jade celadon", "serif",
        0x121110, 0x1c1a18, 0xd4af37, 0x181614, 0x26221e, 0xe8c96a,
        listOf(0xd4af37, 0x6ba292, 0xc97b5d, 0x8da9c4, 0xb58db6, 0x7ea87b, 0xdf9f64)),
    DEEP_REEF("Deep Reef", "Abyssal teal, sea-glass and mint", "sans-serif-medium",
        0x071418, 0x0f2329, 0x2dd4bf, 0x0a1c22, 0x143038, 0xfb923c,
        listOf(0x2dd4bf, 0x38bdf8, 0xfb923c, 0x818cf8, 0x34d399, 0x4ade80, 0xf472b6)),
    BOTANICAL_CAFE("Botanical Café", "Oat linen, matcha moss and honey ochre", "serif",
        0xf3efe6, 0xffffff, 0x4a6b53, 0x1f1b18, 0x2d2722, 0xd99b26,
        listOf(0x4a6b53, 0xc96f53, 0xd99b26, 0x5c7c8a, 0x8c6d5e, 0x638457, 0xa86f4c)),
    RISOGRAPH_PRINT("Risograph Print", "Newsprint cream, vermilion and ultramarine", "sans-serif-black",
        0xf7f3e9, 0xefe9da, 0xd62839, 0x1a1c2c, 0x292d42, 0xf5b700,
        listOf(0xd62839, 0x2346e8, 0xf5b700, 0x00a878, 0xd63af9, 0x159a6e, 0xe66a2e)),
    VELVET_NOCTURNE("Velvet Nocturne", "Aubergine plum, champagne gold and rose", "serif",
        0x130e1a, 0x1e1729, 0xf2d2a9, 0x1a1224, 0x291d38, 0xe87a90,
        listOf(0xf2d2a9, 0xe87a90, 0xa78bfa, 0x67e8f9, 0xfbbf24, 0x6ee7b7, 0xf9a8d4)),
    OLED_OBSIDIAN("OLED Obsidian", "True pitch black, electric amber and seafoam", "sans-serif-medium",
        0x000000, 0x0e0f14, 0xf59e0b, 0x000000, 0x101218, 0x34d399,
        listOf(0xf59e0b, 0x38bdf8, 0xa78bfa, 0x34d399, 0xfb7185, 0x4ade80, 0xfbbf24)),
    KYOTO_MATCHA("Kyoto Matcha", "Warm washi paper, ceremonial matcha and vermilion", "serif",
        0xf2f0e6, 0xe7e4d6, 0x3d6b4b, 0x17211a, 0x223026, 0xd8a45c,
        listOf(0xc24934, 0x3d6b4b, 0xa8742a, 0x396873, 0x6f5580, 0x4e7a48, 0x9c6b3b)),
    NORDIC_FROST("Nordic Frost", "Glacial snow, fjord cobalt and Nordic pine", "sans-serif-medium",
        0xf3f7fb, 0xe7eef6, 0x1d4ed8, 0x0f1a2a, 0x1a2a42, 0x60a5fa,
        listOf(0xc2410c, 0x1d4ed8, 0x0f766e, 0x2563eb, 0x6d28d9, 0x15803d, 0xb45309)),
    TERRACOTTA_DUSK("Terracotta Dusk", "Desert adobe night, burnt sienna and warm sand", "serif",
        0x1a1210, 0x281c18, 0xea7a4d, 0x1e1411, 0x2f201b, 0xf2c572,
        listOf(0xea7a4d, 0x7dd3fc, 0xf2c572, 0x6ee7b7, 0xd8b4fe, 0x86efac, 0xfda4af)),
    E_INK("E-Ink High Contrast", "Pure white paper and crisp black ink for e-readers", "serif",
        0xffffff, 0xffffff, 0x000000, 0xffffff, 0xf2f2f2, 0x000000,
        listOf(0x000000, 0x111111, 0x222222, 0x111111, 0x000000, 0x1a1a1a, 0x262626)),
    PAPER_ORCHARD("Paper Orchard", "Blush paper, mulberry ink and soft editorial curves", "serif",
        0xfff6f2, 0xf2ded7, 0x772d47, 0x2b1822, 0x3d2530, 0xf7b2ab,
        listOf(0xa14361, 0x846153, 0xa16640, 0x85624a, 0x7e566e, 0x55705d, 0xaa5963), tileRadius = 18, solidHomeTiles = false),
    SIGNAL_GRID("Signal Grid", "Clean paper, electric chartreuse and square color blocks", "sans-serif-condensed-medium",
        0xf7f8f2, 0xe4e8da, 0x384900, 0x222b11, 0x303c1c, 0xd8f64b,
        listOf(0xe6fa63, 0xc7e8fe, 0xffcf96, 0xe1bdf0, 0xbdd7ff, 0xbee4aa, 0xf8bfce), tileRadius = 6, solidHomeTiles = true),
    CONCERT_INK("Concert Ink", "Blue-black, pale lilac and formal serif headings", "serif",
        0x151423, 0x242236, 0xe5d9ff, 0x10101b, 0x211f32, 0xd8c0ff,
        listOf(0xdd9abc, 0xb6a3f4, 0xe5cb91, 0xc5b8ef, 0x9eb7f1, 0xa2c2b6, 0xe1a997), tileRadius = 9, solidHomeTiles = false),
    SUNROOM("Sunroom", "Butter paper, dark plum and generous rounded blocks", "sans-serif-black",
        0xfff9e8, 0xf5e9bf, 0x592a43, 0x2a1c2b, 0x3d2940, 0xffd782,
        listOf(0xf4b9b1, 0xedd99c, 0xf9c87c, 0xd8bbe7, 0xbadbd6, 0xc4d49b, 0xf3d583), tileRadius = 23, solidHomeTiles = true),
    HARBOR_ATLAS("Harbor Atlas", "Salt-blue paper, deep petrol and compact field-guide type", "sans-serif-medium",
        0xeff5f5, 0xdde9eb, 0x145765, 0x142b32, 0x1a3d45, 0xa8dce0,
        listOf(0x9e5b52, 0x2c6d78, 0x92714b, 0x438383, 0x4d6486, 0x4b775f, 0x8b646e), tileRadius = 10, solidHomeTiles = false);

    val hasDesignedTiles get() = tileRadius != 13

    val darkShell get() = this == MIDNIGHT || this == AURORA_INK || this == SOLARIZED_DUSK ||
        this == KYOTO_KINTSUGI || this == DEEP_REEF || this == VELVET_NOCTURNE ||
        this == OLED_OBSIDIAN || this == TERRACOTTA_DUSK || this == CONCERT_INK

    companion object {
        const val preference = "color-preset"

        fun from(value: String?) = when (value) {
            "BRIGHT" -> COLOR_BLOCK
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
        else ColorUtils.blendARGB(base, marker, if (preset == COLOR_BLOCK) .12f else .065f)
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
private val COLOR_BLOCK = ColorPreset.COLOR_BLOCK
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
