package dev.inkframe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate

class ActivityHeatmapTest {
    @Test fun quantizesDailyActivityIntoFiveTiers() {
        assertEquals(0, ActivityHeatmap.intensityLevel(0L))
        assertEquals(1, ActivityHeatmap.intensityLevel(10 * 60_000L))
        assertEquals(2, ActivityHeatmap.intensityLevel(25 * 60_000L))
        assertEquals(3, ActivityHeatmap.intensityLevel(50 * 60_000L))
        assertEquals(4, ActivityHeatmap.intensityLevel(95 * 60_000L))
    }

    @Test fun buildsMondayAligned16WeekGridMarkingFutureDays() {
        val wednesday = LocalDate.of(2026, 3, 18) // Wednesday
        val totals = mapOf(
            wednesday to 45 * 60_000L,
            wednesday.minusDays(2) to 10 * 60_000L,
            wednesday.plusDays(1) to 90 * 60_000L, // future date ignored
        )
        val grid = ActivityHeatmap.buildGrid(totals, today = wednesday, weeks = 16)
        assertEquals(16 * 7, grid.size)
        assertEquals(DayOfWeek.MONDAY, grid.first().date.dayOfWeek)
        assertEquals(DayOfWeek.SUNDAY, grid.last().date.dayOfWeek)

        val todayCell = grid.first { it.date == wednesday }
        assertFalse(todayCell.future)
        assertEquals(3, todayCell.level)

        val tomorrowCell = grid.first { it.date == wednesday.plusDays(1) }
        assertTrue(tomorrowCell.future)
        assertEquals(0, tomorrowCell.level)
    }
}
