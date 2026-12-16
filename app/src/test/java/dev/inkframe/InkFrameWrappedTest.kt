package dev.inkframe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class InkFrameWrappedTest {
    @Test
    fun computesCrossMediaStatsAndPersona() {
        val year = 2026
        val midYear = LocalDate.of(year, 6, 15).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val library = listOf(
            ShelfEntry("media-1.cbz", "Akira Vol 1", 10, 100),
            ShelfEntry("media-2.epub", "Dune", 4, 20),
            ShelfEntry("media-3.wav", "Project Hail Mary", 0, 0),
        )
        val history = listOf(
            JournalEntry("media-1.cbz", "comic", midYear, 10, false),
            JournalEntry("media-2.epub", "book", midYear, 8, false),
        )
        val week = listOf(
            ActivityDay(LocalDate.of(year, 12, 14), readingMs = 1_800_000L, listeningMs = 600_000L, watchingMs = 0L),
        )

        val stats = WrappedStats.compute(library, history, week, goal = 4, year = year)
        assertEquals(3, stats.totalLibrary)
        assertEquals(1, stats.comicsCount)
        assertEquals(1, stats.booksCount)
        assertEquals(1, stats.audioCount)
        assertEquals(2, stats.completedThisYear)
        assertEquals(50, stats.goalPercent)
        assertEquals(40, stats.activeMinutesThisWeek)
        assertEquals("Omni-Media Archivist", stats.personaTitle)
        assertTrue(stats.shareSummary().contains("InkFrame Wrapped"))
    }
}
