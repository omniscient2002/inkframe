package dev.inkframe

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import androidx.core.graphics.ColorUtils
import java.time.LocalDate

internal data class HeatmapCell(
    val date: LocalDate,
    val durationMs: Long,
    val level: Int, // 0..4
    val future: Boolean = false,
)

/**
 * Pure-Kotlin 16-week (112-day) GitHub-style activity heatmap quantizer aligned to Monday–Sunday weeks.
 */
internal object ActivityHeatmap {
    fun intensityLevel(durationMs: Long): Int {
        if (durationMs <= 0L) return 0
        val minutes = durationMs / 60_000.0
        return when {
            minutes < 15.0 -> 1
            minutes < 35.0 -> 2
            minutes < 75.0 -> 3
            else -> 4
        }
    }

    fun buildGrid(
        dailyTotals: Map<LocalDate, Long>,
        today: LocalDate = LocalDate.now(),
        weeks: Int = 16,
    ): List<HeatmapCell> {
        val safeWeeks = weeks.coerceIn(4, 52)
        val currentMonday = today.minusDays((today.dayOfWeek.value - 1).toLong())
        val startMonday = currentMonday.minusWeeks((safeWeeks - 1).toLong())
        val totalDays = safeWeeks * 7
        return List(totalDays) { offset ->
            val day = startMonday.plusDays(offset.toLong())
            val future = day.isAfter(today)
            val ms = if (future) 0L else (dailyTotals[day] ?: 0L).coerceAtLeast(0L)
            HeatmapCell(day, ms, if (future) 0 else intensityLevel(ms), future)
        }
    }
}

/**
 * Anti-aliased Canvas contribution grid (7 rows × N weeks) harmonized to the active theme palette.
 */
internal class ActivityHeatmapView(
    context: Context,
    private val cells: List<HeatmapCell>,
    private val weeks: Int = 16,
) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val cellRect = RectF()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val colCount = weeks.coerceAtLeast(1)
        val gap = (w * 0.008f).coerceIn(3f, 8f)
        val cellSize = ((w - gap * (colCount - 1)) / colCount).coerceAtLeast(6f)
        val desiredHeight = (cellSize * 7 + gap * 6 + 4f).toInt()
        setMeasuredDimension(w, desiredHeight)
    }

    override fun onDraw(canvas: Canvas) {
        if (cells.isEmpty() || width <= 0) return
        val colCount = weeks.coerceAtLeast(1)
        val gap = (width * 0.008f).coerceIn(3f, 8f)
        val cellSize = ((width - gap * (colCount - 1)) / colCount).coerceAtLeast(4f)
        val radius = (cellSize * 0.24f).coerceIn(2f, 6f)

        val base = JournalColors.background
        val accent = JournalColors.accent
        val palette = intArrayOf(
            ColorUtils.blendARGB(base, JournalColors.muted, 0.14f),
            ColorUtils.blendARGB(base, accent, 0.30f),
            ColorUtils.blendARGB(base, accent, 0.54f),
            ColorUtils.blendARGB(base, accent, 0.78f),
            accent,
        )

        cells.forEachIndexed { idx, cell ->
            val col = idx / 7
            val row = idx % 7
            if (col >= colCount) return@forEachIndexed
            val left = col * (cellSize + gap)
            val top = row * (cellSize + gap)
            cellRect.set(left, top, left + cellSize, top + cellSize)
            paint.color = if (cell.future) ColorUtils.setAlphaComponent(palette[0], 70) else palette[cell.level.coerceIn(0, 4)]
            canvas.drawRoundRect(cellRect, radius, radius, paint)
        }
    }
}
