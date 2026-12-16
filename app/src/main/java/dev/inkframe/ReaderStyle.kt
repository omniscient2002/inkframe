package dev.inkframe

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.View
import android.widget.TextView
import android.widget.SeekBar
import kotlin.math.roundToInt

internal object ReaderStyle {
    var light = false
    var preset = ColorPreset.MONOCHROME
    var reduceMotion = false
    var oledBlack = false
    var customAccentRgb: Int? = null
    var customHeadingFace: String? = null
    val activeHeadingFace get() = customHeadingFace ?: preset.headingFace
    val motionAllowed get() = !reduceMotion && android.animation.ValueAnimator.areAnimatorsEnabled()
    val PAPER get() = PaletteArea.COMICS.background
    val SURFACE get() = PaletteArea.COMICS.surface
    val INK get() = PaletteArea.COMICS.ink
    val MUTED get() = PaletteArea.COMICS.muted
    val ACCENT get() = PaletteArea.COMICS.accent
    val DARK get() = PaletteArea.COMICS.onAccent
    val RULE get() = PaletteArea.COMICS.rule
    val CHROME get() = androidx.core.graphics.ColorUtils.setAlphaComponent(PAPER, 240)

    fun Context.dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

    fun Context.surface(color: Int, radius: Int, border: Int? = null) =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radius).toFloat()
            if (border != null) setStroke(dp(1), border)
        }

    fun Context.pressable(color: Int, radius: Int) =
        RippleDrawable(
            ColorStateList.valueOf(if (light) 0x1f4e3819 else 0x33ffffff),
            surface(color, radius),
            surface(0xffffffff.toInt(), radius),
        )

    fun Context.rippleForeground(radius: Int) =
        RippleDrawable(
            ColorStateList.valueOf(if (light) 0x224e3819 else 0x33ffffff),
            null,
            surface(0xffffffff.toInt(), radius),
        )

    fun SeekBar.inkTrack() {
        val accent = ColorStateList.valueOf(ACCENT)
        progressTintList = accent
        thumbTintList = accent
        progressBackgroundTintList = ColorStateList.valueOf(RULE)
        splitTrack = false
    }

    fun Context.readerBack(label: String, color: Int, fill: Int, action: () -> Unit) =
        text("‹  Back", 15f, color, "sans-serif-medium").apply {
            contentDescription = label
            gravity = android.view.Gravity.CENTER
            minWidth = dp(76)
            minimumHeight = dp(48)
            setPadding(dp(10), 0, dp(10), 0)
            background = pressable(fill, 10)
            isFocusable = true
            setOnClickListener { action() }
        }

    fun Context.text(value: String, size: Float, color: Int = INK, face: String = "sans-serif") =
        TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            typeface = Typeface.create(if (face == "serif") activeHeadingFace else face, Typeface.NORMAL)
        }
}

internal object HomeStyle {
    val background get() = PaletteArea.HOME.background
    val surface get() = PaletteArea.HOME.surface
    val ink get() = PaletteArea.HOME.ink
    val muted get() = PaletteArea.HOME.muted
    val accent get() = PaletteArea.HOME.accent
    val rule get() = PaletteArea.HOME.rule
    val onAccent get() = PaletteArea.HOME.onAccent
}

internal fun Context.homeText(value: String, size: Float, color: Int = HomeStyle.ink, face: String = "sans-serif") =
    with(ReaderStyle) { text(value, size, color, face) }

internal object AudioStyle {
    val background get() = PaletteArea.AUDIO.background
    val surface get() = PaletteArea.AUDIO.surface
    val foreground get() = PaletteArea.AUDIO.ink
    val secondary get() = PaletteArea.AUDIO.muted
    val accent get() = PaletteArea.AUDIO.accent
    val onAccent get() = PaletteArea.AUDIO.onAccent
}

internal class ReaderIcon(
    context: Context,
    private val glyph: Glyph,
    label: String?,
    action: (() -> Unit)? = null,
) : View(context) {
    enum class Glyph { LIBRARY, PREVIOUS, NEXT, IMPORT, SETTINGS, ACTIVITY, PANELS }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        style = Paint.Style.STROKE
    }
    private val panel = RectF()
    var tintOverride: Int? = null
        set(value) { field = value; invalidate() }

    init {
        contentDescription = label
        if (action != null) {
            with(ReaderStyle) { background = context.pressable(SURFACE, 16) }
            isFocusable = true
            setOnClickListener { action() }
        } else {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
    }

    override fun onDraw(canvas: Canvas) {
        val size = if (glyph == Glyph.PANELS) minOf(width, height) * .86f else with(ReaderStyle) { context.dp(24).toFloat() }
        canvas.save()
        canvas.translate((width - size) / 2f, (height - size) / 2f)
        canvas.scale(size / 24f, size / 24f)
        paint.color = tintOverride ?: if (isEnabled) ReaderStyle.INK else ReaderStyle.MUTED
        paint.alpha = if (isEnabled) 255 else 85
        paint.strokeWidth = 1.55f
        when (glyph) {
            Glyph.LIBRARY -> {
                canvas.drawLine(4f, 12f, 20f, 12f, paint)
                canvas.drawLine(4f, 12f, 10f, 6f, paint)
                canvas.drawLine(4f, 12f, 10f, 18f, paint)
            }
            Glyph.PREVIOUS, Glyph.NEXT -> {
                val direction = if (glyph == Glyph.PREVIOUS) -1 else 1
                canvas.drawLine(12f - direction * 3, 6f, 12f + direction * 3, 12f, paint)
                canvas.drawLine(12f + direction * 3, 12f, 12f - direction * 3, 18f, paint)
            }
            Glyph.IMPORT -> {
                canvas.drawLine(12f, 4f, 12f, 14f, paint)
                canvas.drawLine(8f, 10f, 12f, 14f, paint)
                canvas.drawLine(12f, 14f, 16f, 10f, paint)
                canvas.drawLine(4f, 14f, 4f, 19f, paint)
                canvas.drawLine(4f, 19f, 20f, 19f, paint)
                canvas.drawLine(20f, 19f, 20f, 14f, paint)
            }
            Glyph.ACTIVITY -> {
                canvas.drawLine(5f, 19f, 5f, 13f, paint)
                canvas.drawLine(12f, 19f, 12f, 5f, paint)
                canvas.drawLine(19f, 19f, 19f, 9f, paint)
            }
            Glyph.SETTINGS -> {
                canvas.drawLine(4f, 7f, 20f, 7f, paint)
                canvas.drawLine(4f, 17f, 20f, 17f, paint)
                paint.style = Paint.Style.FILL
                canvas.drawCircle(9f, 7f, 2.7f, paint)
                canvas.drawCircle(15f, 17f, 2.7f, paint)
                paint.style = Paint.Style.STROKE
            }
            Glyph.PANELS -> {
                paint.strokeWidth = .27f
                paint.color = ReaderStyle.ACCENT
                canvas.save()
                canvas.rotate(-10f, 12f, 12f)
                panel.set(3f, 3f, 19f, 22f)
                canvas.drawRoundRect(panel, .7f, .7f, paint)
                canvas.restore()
                canvas.save()
                canvas.rotate(8f, 12f, 12f)
                panel.set(6f, 2f, 21f, 21f)
                paint.style = Paint.Style.FILL
                paint.color = ReaderStyle.PAPER
                canvas.drawRoundRect(panel, .7f, .7f, paint)
                paint.style = Paint.Style.STROKE
                paint.color = ReaderStyle.ACCENT
                canvas.drawRoundRect(panel, .7f, .7f, paint)
                canvas.drawLine(7.8f, 9f, 19.2f, 9f, paint)
                canvas.drawLine(7.8f, 14.4f, 19.2f, 14.4f, paint)
                canvas.drawLine(13.2f, 9f, 13.2f, 14.4f, paint)
                canvas.restore()
            }
        }
        canvas.restore()
    }
}
