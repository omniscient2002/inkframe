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
    val categoryColors: List<Int>,
) {
    MONOCHROME("Monochrome", "Porcelain, black and artwork", "sans-serif-black",
        0xf8f6f1, 0xf0ede6, 0x111111, 0x121212, 0x242424, 0xf8f5ec,
        listOf(0xc04d46, 0x36699b, 0xae6c20, 0x257d79, 0x805790)),
    EDITORIAL("Editorial Paper", "Ivory, cobalt and oxblood", "serif",
        0xfaf1e2, 0xf4e5ce, 0x123edb, 0x54191b, 0x6d2428, 0xffad99,
        listOf(0xa74432, 0x396480, 0x746091, 0x9e542f, 0x326475)),
    COLOR_BLOCK("Color Block", "Bright tiles and a cobalt navigation bar", "sans-serif-black",
        0xffffff, 0xf0f2ff, 0x1433ec, 0x34062f, 0x4c1345, 0xff706b,
        listOf(0xff5457, 0xffcc20, 0x14d9c3, 0xff2b91, 0x36b3f2)),
    MIDNIGHT("Midnight", "Navy, cyan and warm copper", "sans-serif-condensed-medium",
        0x0c1623, 0x142235, 0x5bf6ff, 0x301213, 0x492024, 0xffb879,
        listOf(0xff9685, 0x91c4ff, 0xffcc82, 0xfca385, 0x69d6ee)),
    COLLECTORS("Collector’s Shelf", "Pale mint, forest green and amber", "serif",
        0xebf1df, 0xf8f3e5, 0x254727, 0x653005, 0x793c0a, 0xffbb65,
        listOf(0x4d602e, 0x984728, 0x474d66, 0x9e540a, 0x34565d));

    val darkShell get() = this == MIDNIGHT

    companion object {
        const val preference = "color-preset"

        fun from(value: String?) = when (value) {
            "BRIGHT" -> COLOR_BLOCK
            else -> entries.firstOrNull { it.name == value } ?: MONOCHROME
        }
    }
}

internal enum class PaletteArea(private val categoryIndex: Int) {
    HOME(-1), COMICS(0), MANGA(0), BOOKS(1), AUDIO(2), MUSIC(3), VIDEO(4);

    private val preset get() = ReaderStyle.preset
    private val dark get() = !ReaderStyle.light

    fun markerFor(preset: ColorPreset) = opaque(preset.categoryColors[categoryIndex])
    val marker get() = markerFor(preset)

    fun accentFor(preset: ColorPreset): Int {
        if (this == HOME) {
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
        this == MUSIC && dark -> opaque(preset.player)
        ReaderStyle.light != preset.darkShell -> opaque(preset.shell)
        ReaderStyle.light -> opaque(0xf7f6f0)
        else -> opaque(0x151719)
    }.let { base ->
        if (this == HOME || (this == MUSIC && dark) || (preset == MONOCHROME && this != MUSIC)) base
        else ColorUtils.blendARGB(base, marker, if (preset == COLOR_BLOCK) .12f else .065f)
    }
    val surface: Int get() = when {
        this == MUSIC && dark -> opaque(preset.playerSurface)
        ReaderStyle.light != preset.darkShell -> opaque(preset.shellSurface)
        ReaderStyle.light -> opaque(0xeeece5)
        else -> opaque(0x232629)
    }.let { base ->
        if (this == HOME || (this == MUSIC && dark) || (preset == MONOCHROME && this != MUSIC)) base
        else ColorUtils.blendARGB(base, marker, .10f)
    }
    val ink get() = opaque(if (dark) 0xf8f4eb else 0x121212)
    val muted get() = opaque(if (dark) 0xccc4bc else 0x4d4c48)
    val rule get() = ColorUtils.blendARGB(background, muted, .30f)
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
    setTheme(if (ReaderStyle.light) R.style.InkframeLight else R.style.InkframeDark)
}

internal fun Activity.applyAppSystemBars(light: Boolean = ReaderStyle.light) {
    WindowCompat.getInsetsController(window, window.decorView).apply {
        isAppearanceLightStatusBars = light
        isAppearanceLightNavigationBars = light
    }
}
