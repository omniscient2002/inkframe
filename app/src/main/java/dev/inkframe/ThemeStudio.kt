package dev.inkframe

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.text.Editable
import android.text.InputFilter
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import dev.inkframe.ReaderStyle.dp
import dev.inkframe.ReaderStyle.pressable
import dev.inkframe.ReaderStyle.surface
import dev.inkframe.ReaderStyle.text
import java.util.Locale

internal data class DesignerSwatch(val name: String, val rgb: Int)

/**
 * Custom Theme Studio allowing users to customize Inkframe's accent color (via designer swatches
 * or custom `#RRGGBB` hex), heading typography personality, and True OLED Black dark surfaces.
 */
internal object ThemeStudio {
    const val PREF_OLED_BLACK = "oled-black"
    const val PREF_CUSTOM_ACCENT = "custom-accent"
    const val PREF_HEADING_FACE = "custom-heading-face"

    val swatches = listOf(
        DesignerSwatch("Terracotta", 0xC25438),
        DesignerSwatch("Aurora Teal", 0x14B8A6),
        DesignerSwatch("Royal Cobalt", 0x2563EB),
        DesignerSwatch("Matcha Pine", 0x3D6B4B),
        DesignerSwatch("Saffron Gold", 0xD97706),
        DesignerSwatch("Violet Ink", 0x7C3AED),
        DesignerSwatch("Rose Crimson", 0xE11D48),
        DesignerSwatch("Slate Cyan", 0x0891B2),
    )

    val headingFaces = listOf(
        "" to "Preset default",
        "serif" to "Editorial Serif",
        "sans-serif-medium" to "Clean Sans",
        "sans-serif-black" to "Bold Display",
        "monospace" to "Typewriter Mono",
    )

    fun parseHexRgb(raw: String?): Int? {
        if (raw.isNullOrBlank()) return null
        val cleaned = raw.trim().removePrefix("#").removePrefix("0x").removePrefix("0X")
        val expanded = when (cleaned.length) {
            3 -> cleaned.map { "$it$it" }.joinToString("")
            6 -> cleaned
            else -> return null
        }
        return expanded.toIntOrNull(16)?.and(0xFFFFFF)
    }

    fun formatHexRgb(rgb: Int): String =
        String.format(Locale.ROOT, "#%06X", rgb and 0xFFFFFF)

    fun isValidHeadingFace(face: String?): Boolean =
        face != null && headingFaces.any { it.first == face }

    fun showDialog(activity: Activity, onApplied: () -> Unit) {
        val prefs = activity.getSharedPreferences("reader", Context.MODE_PRIVATE)
        var selectedAccent: Int? = prefs.getString(PREF_CUSTOM_ACCENT, null)?.let(::parseHexRgb)
        var selectedFace: String = prefs.getString(PREF_HEADING_FACE, "").orEmpty()
        var oled = prefs.getBoolean(PREF_OLED_BLACK, false)

        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(activity.dp(20), activity.dp(8), activity.dp(20), activity.dp(8))
        }

        // Live preview card
        val previewCard = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(activity.dp(16), activity.dp(14), activity.dp(16), activity.dp(14))
        }
        val previewHeading = activity.text("Inkframe Studio", 22f, HomeStyle.ink, "serif")
        val previewSub = activity.text("Live preview of your custom palette & typography", 13f, HomeStyle.muted)
        val previewChip = activity.text("Sample Action Button", 13f, Color.WHITE, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            setPadding(activity.dp(14), activity.dp(8), activity.dp(14), activity.dp(8))
        }
        previewCard.addView(previewHeading)
        previewCard.addView(previewSub, LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(3) })
        previewCard.addView(previewChip, LinearLayout.LayoutParams(-2, -2).apply { topMargin = activity.dp(10) })
        content.addView(previewCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = activity.dp(14) })

        val hexInput = EditText(activity).apply {
            hint = "#RRGGBB custom accent (leave blank for preset)"
            setSingleLine()
            filters = arrayOf(InputFilter.LengthFilter(9))
            setText(selectedAccent?.let(::formatHexRgb).orEmpty())
            setTextColor(HomeStyle.ink)
            setHintTextColor(HomeStyle.muted)
            background = activity.surface(HomeStyle.background, 8, HomeStyle.rule)
            setPadding(activity.dp(12), activity.dp(10), activity.dp(12), activity.dp(10))
        }

        fun updatePreview() {
            val bg = if (!ReaderStyle.light && oled) Color.BLACK else HomeStyle.background
            val ink = if (!ReaderStyle.light && oled) Color.WHITE else HomeStyle.ink
            val muted = if (!ReaderStyle.light && oled) 0xFFB5BAC6.toInt() else HomeStyle.muted
            val accent = selectedAccent?.let { it or (0xFF shl 24) } ?: HomeStyle.accent
            previewCard.background = activity.surface(bg, 12, accent)
            previewHeading.setTextColor(ink)
            previewHeading.typeface = Typeface.create(
                selectedFace.ifBlank { ReaderStyle.preset.headingFace },
                Typeface.NORMAL,
            )
            previewSub.setTextColor(muted)
            previewChip.background = activity.surface(accent, 10)
            previewChip.setTextColor(readableOn(accent))
        }

        content.addView(activity.text("Accent color override", 13f, HomeStyle.accent, "sans-serif-medium"),
            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = activity.dp(6) })

        // 2 rows of 4 swatches
        swatches.chunked(4).forEach { rowSwatches ->
            val row = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
            rowSwatches.forEachIndexed { idx, sw ->
                val fill = sw.rgb or (0xFF shl 24)
                val pill = activity.text(sw.name.substringBefore(' '), 11f, readableOn(fill), "sans-serif-medium").apply {
                    gravity = Gravity.CENTER
                    setPadding(activity.dp(4), activity.dp(9), activity.dp(4), activity.dp(9))
                    background = activity.pressable(fill, 9)
                    setOnClickListener {
                        selectedAccent = sw.rgb
                        hexInput.setText(formatHexRgb(sw.rgb))
                        updatePreview()
                    }
                }
                row.addView(pill, LinearLayout.LayoutParams(0, -2, 1f).apply {
                    if (idx > 0) marginStart = activity.dp(6)
                })
            }
            content.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = activity.dp(6) })
        }

        hexInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val raw = s?.toString().orEmpty().trim()
                selectedAccent = if (raw.isEmpty()) null else parseHexRgb(raw) ?: selectedAccent
                updatePreview()
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })
        content.addView(hexInput, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = activity.dp(4)
            bottomMargin = activity.dp(12)
        })

        content.addView(activity.text("Heading typography", 13f, HomeStyle.accent, "sans-serif-medium"),
            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = activity.dp(6) })

        val faceButtons = mutableListOf<Pair<String, TextView>>()
        fun syncFaceButtons() {
            faceButtons.forEach { (face, btn) ->
                val on = selectedFace == face
                btn.background = activity.pressable(if (on) HomeStyle.accent else HomeStyle.background, 8)
                btn.setTextColor(if (on) HomeStyle.onAccent else HomeStyle.ink)
            }
        }
        headingFaces.chunked(2).forEach { pair ->
            val row = LinearLayout(activity)
            pair.forEachIndexed { idx, (face, label) ->
                val btn = activity.text(label, 12f, HomeStyle.ink, face.ifBlank { "sans-serif-medium" }).apply {
                    gravity = Gravity.CENTER
                    setPadding(activity.dp(8), activity.dp(9), activity.dp(8), activity.dp(9))
                    setOnClickListener {
                        selectedFace = face
                        syncFaceButtons()
                        updatePreview()
                    }
                }
                faceButtons += face to btn
                row.addView(btn, LinearLayout.LayoutParams(0, -2, 1f).apply {
                    if (idx > 0) marginStart = activity.dp(6)
                })
            }
            content.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = activity.dp(6) })
        }
        syncFaceButtons()

        val oledSwitch = Switch(activity).apply {
            text = "True OLED Black (pitch black dark mode)"
            isChecked = oled
            setPadding(0, activity.dp(8), 0, activity.dp(4))
            setOnCheckedChangeListener { _, checked ->
                oled = checked
                updatePreview()
            }
        }
        content.addView(oledSwitch, LinearLayout.LayoutParams(-1, -2))
        updatePreview()

        AlertDialog.Builder(activity)
            .setTitle("Custom Theme Studio")
            .setView(ScrollView(activity).apply { addView(content) })
            .setNeutralButton("Reset Preset") { _, _ ->
                prefs.edit()
                    .remove(PREF_CUSTOM_ACCENT)
                    .remove(PREF_HEADING_FACE)
                    .putBoolean(PREF_OLED_BLACK, false)
                    .apply()
                onApplied()
            }
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Apply") { _, _ ->
                val rawHex = hexInput.text?.toString().orEmpty().trim()
                val parsed = if (rawHex.isEmpty()) null else parseHexRgb(rawHex)
                val edit = prefs.edit()
                    .putBoolean(PREF_OLED_BLACK, oled)
                if (parsed != null) edit.putString(PREF_CUSTOM_ACCENT, formatHexRgb(parsed))
                else edit.remove(PREF_CUSTOM_ACCENT)
                if (selectedFace.isNotBlank()) edit.putString(PREF_HEADING_FACE, selectedFace)
                else edit.remove(PREF_HEADING_FACE)
                edit.apply()
                onApplied()
            }
            .inkShow(DialogPalette.Home)
    }
}
