package dev.inkframe

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.view.View

internal enum class CinemaGlyph {
    BACK,
    PIP,
    PLAY,
    PAUSE,
    REWIND_10,
    FORWARD_10,
    LOCK,
    UNLOCK,
    SUBTITLES,
    BOOST,
    FIT,
    ROTATE,
    MORE,
}

/**
 * Crisp custom vector icons for InkFrame Cinema (Netflix-style OLED video player).
 * Pure Canvas geometry — zero platform emojis, razor-sharp at any DPI.
 */
internal class CinemaIconView(
    context: Context,
    glyph: CinemaGlyph,
    description: String,
    private val tint: Int = Color.WHITE,
    private val strokeDp: Float = 2.0f,
    onClick: () -> Unit,
) : View(context) {
    var glyph: CinemaGlyph = glyph
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    private val density = context.resources.displayMetrics.density
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = tint
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = strokeDp * density
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = tint
        style = Paint.Style.FILL
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = tint
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    }
    private val rect = RectF()
    private val path = Path()

    init {
        contentDescription = description
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val s = minOf(w, h) * 0.48f
        val cx = w / 2f
        val cy = h / 2f
        val r = s / 2f

        when (glyph) {
            CinemaGlyph.BACK -> {
                path.reset()
                path.moveTo(cx + r * 0.25f, cy - r * 0.65f)
                path.lineTo(cx - r * 0.35f, cy)
                path.lineTo(cx + r * 0.25f, cy + r * 0.65f)
                canvas.drawPath(path, strokePaint)
            }

            CinemaGlyph.PIP -> {
                // Outer monitor rounded frame
                rect.set(cx - r * 0.95f, cy - r * 0.72f, cx + r * 0.95f, cy + r * 0.72f)
                canvas.drawRoundRect(rect, r * 0.22f, r * 0.22f, strokePaint)
                // Inner floating PiP window (bottom-right)
                rect.set(cx + r * 0.05f, cy + r * 0.02f, cx + r * 0.72f, cy + r * 0.50f)
                canvas.drawRoundRect(rect, r * 0.12f, r * 0.12f, fillPaint)
            }

            CinemaGlyph.PLAY -> {
                // Optically centered play triangle
                path.reset()
                path.moveTo(cx - r * 0.42f, cy - r * 0.70f)
                path.lineTo(cx + r * 0.68f, cy)
                path.lineTo(cx - r * 0.42f, cy + r * 0.70f)
                path.close()
                canvas.drawPath(path, fillPaint)
            }

            CinemaGlyph.PAUSE -> {
                val barW = r * 0.32f
                val gap = r * 0.24f
                val hh = r * 0.68f
                rect.set(cx - gap - barW, cy - hh, cx - gap, cy + hh)
                canvas.drawRoundRect(rect, barW * 0.35f, barW * 0.35f, fillPaint)
                rect.set(cx + gap, cy - hh, cx + gap + barW, cy + hh)
                canvas.drawRoundRect(rect, barW * 0.35f, barW * 0.35f, fillPaint)
            }

            CinemaGlyph.REWIND_10 -> drawSkip10(canvas, cx, cy, r, forward = false)
            CinemaGlyph.FORWARD_10 -> drawSkip10(canvas, cx, cy, r, forward = true)

            CinemaGlyph.LOCK -> {
                // Closed shackle
                rect.set(cx - r * 0.42f, cy - r * 0.82f, cx + r * 0.42f, cy + r * 0.02f)
                canvas.drawArc(rect, 180f, 180f, false, strokePaint)
                canvas.drawLine(cx - r * 0.42f, cy - r * 0.40f, cx - r * 0.42f, cy - r * 0.10f, strokePaint)
                canvas.drawLine(cx + r * 0.42f, cy - r * 0.40f, cx + r * 0.42f, cy - r * 0.10f, strokePaint)
                // Body
                rect.set(cx - r * 0.66f, cy - r * 0.12f, cx + r * 0.66f, cy + r * 0.78f)
                canvas.drawRoundRect(rect, r * 0.22f, r * 0.22f, strokePaint)
                canvas.drawCircle(cx, cy + r * 0.33f, r * 0.12f, fillPaint)
            }

            CinemaGlyph.UNLOCK -> {
                // Open shackle lifted on right
                rect.set(cx - r * 0.42f, cy - r * 0.90f, cx + r * 0.42f, cy - r * 0.06f)
                canvas.drawArc(rect, 180f, 155f, false, strokePaint)
                canvas.drawLine(cx - r * 0.42f, cy - r * 0.48f, cx - r * 0.42f, cy - r * 0.12f, strokePaint)
                rect.set(cx - r * 0.66f, cy - r * 0.12f, cx + r * 0.66f, cy + r * 0.78f)
                canvas.drawRoundRect(rect, r * 0.22f, r * 0.22f, strokePaint)
                canvas.drawCircle(cx, cy + r * 0.33f, r * 0.12f, fillPaint)
            }

            CinemaGlyph.SUBTITLES -> {
                rect.set(cx - r * 0.92f, cy - r * 0.66f, cx + r * 0.92f, cy + r * 0.66f)
                canvas.drawRoundRect(rect, r * 0.22f, r * 0.22f, strokePaint)
                // Two crisp caption lines
                canvas.drawLine(cx - r * 0.56f, cy + r * 0.06f, cx - r * 0.08f, cy + r * 0.06f, strokePaint)
                canvas.drawLine(cx + r * 0.14f, cy + r * 0.06f, cx + r * 0.56f, cy + r * 0.06f, strokePaint)
                canvas.drawLine(cx - r * 0.56f, cy + r * 0.34f, cx + r * 0.22f, cy + r * 0.34f, strokePaint)
                canvas.drawLine(cx + r * 0.42f, cy + r * 0.34f, cx + r * 0.56f, cy + r * 0.34f, strokePaint)
            }

            CinemaGlyph.BOOST -> {
                // Speaker cone
                path.reset()
                path.moveTo(cx - r * 0.75f, cy - r * 0.26f)
                path.lineTo(cx - r * 0.42f, cy - r * 0.26f)
                path.lineTo(cx - r * 0.04f, cy - r * 0.62f)
                path.lineTo(cx - r * 0.04f, cy + r * 0.62f)
                path.lineTo(cx - r * 0.42f, cy + r * 0.26f)
                path.lineTo(cx - r * 0.75f, cy + r * 0.26f)
                path.close()
                canvas.drawPath(path, strokePaint)
                // Inner wave
                rect.set(cx - r * 0.05f, cy - r * 0.34f, cx + r * 0.42f, cy + r * 0.34f)
                canvas.drawArc(rect, -52f, 104f, false, strokePaint)
                // Outer wave
                rect.set(cx + r * 0.02f, cy - r * 0.62f, cx + r * 0.76f, cy + r * 0.62f)
                canvas.drawArc(rect, -52f, 104f, false, strokePaint)
            }

            CinemaGlyph.FIT -> {
                val c = r * 0.72f
                val arm = r * 0.36f
                // Top-left
                canvas.drawLine(cx - c, cy - c + arm, cx - c, cy - c, strokePaint)
                canvas.drawLine(cx - c, cy - c, cx - c + arm, cy - c, strokePaint)
                // Top-right
                canvas.drawLine(cx + c - arm, cy - c, cx + c, cy - c, strokePaint)
                canvas.drawLine(cx + c, cy - c, cx + c, cy - c + arm, strokePaint)
                // Bottom-left
                canvas.drawLine(cx - c, cy + c - arm, cx - c, cy + c, strokePaint)
                canvas.drawLine(cx - c, cy + c, cx - c + arm, cy + c, strokePaint)
                // Bottom-right
                canvas.drawLine(cx + c - arm, cy + c, cx + c, cy + c, strokePaint)
                canvas.drawLine(cx + c, cy + c, cx + c, cy + c - arm, strokePaint)
            }

            CinemaGlyph.ROTATE -> {
                // Sleek phone rectangle tilted 45° + curved rotation arrow
                canvas.save()
                canvas.rotate(-35f, cx, cy)
                rect.set(cx - r * 0.36f, cy - r * 0.62f, cx + r * 0.36f, cy + r * 0.62f)
                canvas.drawRoundRect(rect, r * 0.16f, r * 0.16f, strokePaint)
                canvas.restore()
                // Curved arrow top-right
                rect.set(cx - r * 0.85f, cy - r * 0.85f, cx + r * 0.85f, cy + r * 0.85f)
                canvas.drawArc(rect, -70f, 65f, false, strokePaint)
                val ax = cx + r * 0.85f
                val ay = cy - r * 0.08f
                canvas.drawLine(ax, ay, ax - r * 0.22f, ay - r * 0.18f, strokePaint)
                canvas.drawLine(ax, ay, ax + r * 0.14f, ay - r * 0.24f, strokePaint)
            }

            CinemaGlyph.MORE -> {
                val dotR = r * 0.14f
                val step = r * 0.48f
                canvas.drawCircle(cx, cy - step, dotR, fillPaint)
                canvas.drawCircle(cx, cy, dotR, fillPaint)
                canvas.drawCircle(cx, cy + step, dotR, fillPaint)
            }
        }
    }

    private fun drawSkip10(canvas: Canvas, cx: Float, cy: Float, r: Float, forward: Boolean) {
        val arcR = r * 0.86f
        rect.set(cx - arcR, cy - arcR, cx + arcR, cy + arcR)
        if (forward) {
            // Clockwise 280° arc ending near top-right
            canvas.drawArc(rect, -60f, 285f, false, strokePaint)
            // Arrowhead pointing right/down at top (-60 deg -> top)
            val tx = cx + arcR * 0.48f
            val ty = cy - arcR * 0.86f
            canvas.drawLine(tx, ty, tx - r * 0.26f, ty - r * 0.10f, strokePaint)
            canvas.drawLine(tx, ty, tx - r * 0.06f, ty + r * 0.26f, strokePaint)
        } else {
            // Counter-clockwise arc from top-left around bottom
            canvas.drawArc(rect, -120f, -285f, false, strokePaint)
            val tx = cx - arcR * 0.48f
            val ty = cy - arcR * 0.86f
            canvas.drawLine(tx, ty, tx + r * 0.26f, ty - r * 0.10f, strokePaint)
            canvas.drawLine(tx, ty, tx + r * 0.06f, ty + r * 0.26f, strokePaint)
        }
        labelPaint.textSize = r * 0.72f
        val baseline = cy - (labelPaint.descent() + labelPaint.ascent()) / 2f + r * 0.06f
        canvas.drawText("10", cx, baseline, labelPaint)
    }
}
