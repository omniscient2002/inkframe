package dev.inkframe

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.widget.ImageButton
import android.widget.ImageView
import dev.inkframe.ReaderStyle.dp
import dev.inkframe.ReaderStyle.pressable

internal enum class InkIcon {
    BACK, COLLAPSE, ADD, MORE, SORT, QUEUE, SHUFFLE, SMART_SHUFFLE, REPEAT, REPEAT_ONE, NOTE, PAGES, BOOK, HEADPHONES, JOURNAL, VIDEO,
    COMMUNITY, PROFILE, SEARCH, SAVE, SAVED, HEART, HEART_FILLED, LYRICS, OUTPUT, EQ, TIMER, AUTOPLAY, CROSSFADE, INBOX, REFRESH, EXTERNAL, FOLDER, UPVOTE, DOWNVOTE, REPLIES, SHARE, PODCAST, FEED, NOTES, AMBIENCE, SPARKLE, RADIO,
}

internal fun Context.musicIconButton(icon: InkIcon, label: String, run: () -> Unit): ImageButton =
    ImageButton(this).apply {
        scaleType = ImageView.ScaleType.CENTER
        minimumHeight = dp(48)
        minimumWidth = dp(48)
        background = pressable(MusicColors.surface, 14)
        setOnClickListener { run() }
        renderMusicIcon(icon, label)
    }

internal fun ImageButton.renderMusicIcon(icon: InkIcon, label: String, active: Boolean = false) {
    val color = if (active) MusicColors.accent else MusicColors.ink
    val previous = drawable as? InkIconDrawable
    if (previous?.icon != icon || previous.color != color) {
        setImageDrawable(InkIconDrawable(icon, color, context.dp(22)))
    }
    contentDescription = label
    tooltipText = label
    isSelected = active
}

internal class InkIconDrawable(val icon: InkIcon, val color: Int, private val size: Int) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = this@InkIconDrawable.color
        strokeWidth = 1.8f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        style = Paint.Style.STROKE
    }

    override fun getIntrinsicWidth() = size
    override fun getIntrinsicHeight() = size
    override fun setAlpha(alpha: Int) { paint.alpha = alpha; invalidateSelf() }
    override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter; invalidateSelf() }

    @Deprecated("Drawable opacity is handled by the framework")
    override fun getOpacity() = PixelFormat.TRANSLUCENT

    override fun draw(canvas: Canvas) {
        val saved = canvas.save()
        canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
        canvas.scale(bounds.width() / 24f, bounds.height() / 24f)

        fun line(x1: Int, y1: Int, x2: Int, y2: Int) =
            canvas.drawLine(x1.toFloat(), y1.toFloat(), x2.toFloat(), y2.toFloat(), paint)
        fun route(vararg xy: Int) {
            val path = Path().apply {
                moveTo(xy[0].toFloat(), xy[1].toFloat())
                for (i in 2 until xy.size step 2) lineTo(xy[i].toFloat(), xy[i + 1].toFloat())
            }
            canvas.drawPath(path, paint)
        }

        when (icon) {
            InkIcon.BACK -> { route(11, 5, 4, 12, 11, 19); line(4, 12, 21, 12) }
            InkIcon.COLLAPSE -> route(5, 9, 12, 16, 19, 9)
            InkIcon.ADD -> { line(5, 12, 19, 12); line(12, 5, 12, 19) }
            InkIcon.MORE -> {
                for (y in listOf(5f, 12f, 19f)) canvas.drawCircle(12f, y, .9f, paint)
            }
            InkIcon.INBOX -> {
                route(4, 13, 6, 5, 18, 5, 20, 13, 20, 20, 4, 20, 4, 13, 9, 13, 10, 16, 14, 16, 15, 13, 20, 13)
            }
            InkIcon.REFRESH -> {
                canvas.drawArc(5f, 5f, 19f, 19f, -10f, 305f, false, paint)
                route(17, 4, 19, 9, 14, 9)
            }
            InkIcon.EXTERNAL -> {
                route(11, 5, 5, 5, 5, 19, 19, 19, 19, 13)
                route(14, 5, 19, 5, 19, 10)
                line(19, 5, 11, 13)
            }
            InkIcon.FOLDER -> route(3, 18, 3, 6, 10, 6, 12, 8, 21, 8, 21, 18, 3, 18)
            InkIcon.UPVOTE -> { route(5, 11, 12, 4, 19, 11); line(12, 4, 12, 20) }
            InkIcon.DOWNVOTE -> { route(5, 13, 12, 20, 19, 13); line(12, 4, 12, 20) }
            InkIcon.REPLIES -> route(4, 4, 20, 4, 20, 16, 10, 16, 4, 21, 4, 4)
            InkIcon.SHARE -> { route(8, 8, 12, 4, 16, 8); line(12, 4, 12, 15); route(5, 11, 5, 20, 19, 20, 19, 11) }
            InkIcon.SORT -> { line(4, 6, 19, 6); line(4, 12, 15, 12); line(4, 18, 11, 18) }
            InkIcon.QUEUE -> { line(3, 6, 21, 6); line(3, 12, 21, 12); line(3, 18, 13, 18); route(17, 15, 21, 18, 17, 21) }
            InkIcon.SHUFFLE, InkIcon.SMART_SHUFFLE -> {
                route(3, 6, 7, 6, 16, 18, 21, 18)
                route(18, 15, 21, 18, 18, 21)
                route(3, 18, 7, 18, 16, 6, 21, 6)
                route(18, 3, 21, 6, 18, 9)
                if (icon == InkIcon.SMART_SHUFFLE) {
                    line(4, 10, 4, 14)
                    line(2, 12, 6, 12)
                }
            }
            InkIcon.REPEAT, InkIcon.REPEAT_ONE -> {
                route(4, 11, 4, 6, 20, 6); route(17, 3, 20, 6, 17, 9)
                route(20, 13, 20, 18, 4, 18); route(7, 15, 4, 18, 7, 21)
                if (icon == InkIcon.REPEAT_ONE) route(10, 11, 12, 9, 12, 15)
            }
            InkIcon.SAVE, InkIcon.SAVED -> {
                canvas.drawCircle(12f, 12f, 9f, paint)
                if (icon == InkIcon.SAVE) {
                    line(8, 12, 16, 12)
                    line(12, 8, 12, 16)
                } else route(8, 12, 11, 15, 16, 9)
            }
            InkIcon.HEART, InkIcon.HEART_FILLED -> {
                val heart = Path().apply {
                    moveTo(12f, 20f)
                    cubicTo(8f, 17f, 3f, 13f, 3f, 8.5f)
                    cubicTo(3f, 4f, 8.5f, 2f, 12f, 6.5f)
                    cubicTo(15.5f, 2f, 21f, 4f, 21f, 8.5f)
                    cubicTo(21f, 13f, 16f, 17f, 12f, 20f)
                    close()
                }
                if (icon == InkIcon.HEART_FILLED) paint.style = Paint.Style.FILL
                canvas.drawPath(heart, paint)
                paint.style = Paint.Style.STROKE
            }
            InkIcon.LYRICS -> {
                route(20, 5, 4, 5, 4, 17, 8, 17, 8, 21, 13, 17, 20, 17, 20, 5)
                line(7, 9, 17, 9); line(7, 13, 14, 13)
            }
            InkIcon.OUTPUT -> {
                route(14, 14, 3, 14, 3, 4, 17, 4, 17, 9)
                line(9, 14, 9, 18); line(5, 18, 13, 18)
                canvas.drawRoundRect(16f, 10f, 22f, 21f, 1f, 1f, paint)
                line(18, 17, 20, 17)
            }
            InkIcon.EQ -> {
                route(4, 5, 4, 10); line(4, 14, 4, 20); line(2, 12, 6, 12)
                line(12, 5, 12, 8); line(12, 12, 12, 20); line(10, 10, 14, 10)
                line(20, 5, 20, 14); line(20, 18, 20, 20); line(18, 16, 22, 16)
            }
            InkIcon.TIMER -> {
                canvas.drawCircle(12f, 13f, 8f, paint)
                line(9, 2, 15, 2); line(12, 2, 12, 5); route(12, 8, 12, 13, 15, 15)
            }
            InkIcon.AUTOPLAY -> canvas.drawPath(Path().apply {
                moveTo(12f, 12f)
                cubicTo(9f, 7f, 3f, 5f, 3f, 12f)
                cubicTo(3f, 19f, 9f, 17f, 12f, 12f)
                cubicTo(15f, 7f, 21f, 5f, 21f, 12f)
                cubicTo(21f, 19f, 15f, 17f, 12f, 12f)
            }, paint)
            InkIcon.CROSSFADE -> { route(3, 6, 8, 6, 16, 18, 21, 18); route(3, 18, 8, 18, 16, 6, 21, 6) }
            InkIcon.VIDEO -> {
                canvas.drawRoundRect(3f, 5f, 21f, 19f, 3f, 3f, paint)
                route(10, 9, 15, 12, 10, 15, 10, 9)
            }
            InkIcon.PAGES -> {
                canvas.drawRoundRect(6f, 4f, 20f, 20f, 2f, 2f, paint)
                route(3, 7, 3, 22, 17, 22)
                route(9, 8, 17, 8, 17, 13, 9, 13, 9, 8)
                line(9, 16, 15, 16)
            }
            InkIcon.BOOK -> {
                route(12, 7, 7, 5, 3, 5, 3, 18, 7, 18, 12, 20, 17, 18, 21, 18, 21, 5, 17, 5, 12, 7)
                line(12, 7, 12, 20)
            }
            InkIcon.HEADPHONES -> {
                canvas.drawArc(4f, 4f, 20f, 20f, 180f, 180f, false, paint)
                canvas.drawRoundRect(4f, 12f, 8f, 20f, 1f, 1f, paint)
                canvas.drawRoundRect(16f, 12f, 20f, 20f, 1f, 1f, paint)
            }
            InkIcon.COMMUNITY -> {
                canvas.drawCircle(9f, 8f, 3f, paint)
                canvas.drawArc(3f, 13f, 15f, 25f, 180f, 180f, false, paint)
                canvas.drawArc(11f, 5f, 18f, 11f, -95f, 190f, false, paint)
                canvas.drawArc(10f, 13f, 21f, 25f, -87f, 87f, false, paint)
            }
            InkIcon.SEARCH -> {
                canvas.drawCircle(10f, 10f, 5.7f, paint)
                line(14, 14, 20, 20)
            }
            InkIcon.PROFILE -> {
                canvas.drawCircle(12f, 8f, 3.3f, paint)
                canvas.drawArc(5f, 13f, 19f, 27f, 180f, 180f, false, paint)
            }
            InkIcon.JOURNAL -> {
                canvas.drawRoundRect(5f, 4f, 20f, 21f, 2f, 2f, paint)
                line(8, 4, 8, 21)
                line(11, 9, 17, 9)
                line(11, 13, 16, 13)
            }
            InkIcon.NOTE -> {
                canvas.drawOval(5f, 14f, 11f, 19f, paint)
                route(11, 16, 11, 5, 18, 7, 18, 10, 11, 8)
            }
            InkIcon.PODCAST -> {
                canvas.drawRoundRect(9.5f, 5f, 14.5f, 13f, 2.5f, 2.5f, paint)
                canvas.drawArc(6.5f, 7f, 17.5f, 16.5f, 0f, 180f, false, paint)
                line(12, 17, 12, 20)
                line(9, 20, 15, 20)
                canvas.drawArc(3.5f, 4f, 20.5f, 19f, 195f, 45f, false, paint)
                canvas.drawArc(3.5f, 4f, 20.5f, 19f, -60f, 45f, false, paint)
            }
            InkIcon.FEED -> {
                paint.style = Paint.Style.FILL
                canvas.drawCircle(6.5f, 17.5f, 1.8f, paint)
                paint.style = Paint.Style.STROKE
                canvas.drawArc(-1f, 10f, 14f, 25f, -90f, 90f, false, paint)
                canvas.drawArc(-7f, 4f, 20f, 31f, -90f, 90f, false, paint)
            }
            InkIcon.NOTES -> {
                canvas.drawRoundRect(4f, 4f, 20f, 20f, 2.5f, 2.5f, paint)
                line(8, 9, 16, 9)
                line(8, 13, 16, 13)
                line(8, 17, 13, 17)
            }
            InkIcon.AMBIENCE -> {
                canvas.drawArc(4f, 6f, 20f, 18f, 190f, 160f, false, paint)
                line(8, 15, 7, 19)
                line(12, 15, 11, 20)
                line(16, 15, 15, 19)
            }
            InkIcon.SPARKLE -> {
                val star = Path().apply {
                    moveTo(12f, 3f); lineTo(14.2f, 9.8f); lineTo(21f, 12f)
                    lineTo(14.2f, 14.2f); lineTo(12f, 21f); lineTo(9.8f, 14.2f)
                    lineTo(3f, 12f); lineTo(9.8f, 9.8f); close()
                }
                canvas.drawPath(star, paint)
            }
            InkIcon.RADIO -> {
                canvas.drawCircle(12f, 10f, 1.8f, paint)
                line(12, 12, 9, 20)
                line(12, 12, 15, 20)
                line(10, 17, 14, 17)
                canvas.drawArc(7f, 5f, 17f, 15f, 145f, 70f, false, paint)
                canvas.drawArc(7f, 5f, 17f, 15f, -35f, 70f, false, paint)
                canvas.drawArc(3.5f, 2f, 20.5f, 18f, 150f, 60f, false, paint)
                canvas.drawArc(3.5f, 2f, 20.5f, 18f, -30f, 60f, false, paint)
            }
        }
        canvas.restoreToCount(saved)
    }
}
