package dev.inkframe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class CrossMediaAndAnalyticsTest {
    @Test
    fun encodesDecodesAndReordersCrossMediaCollections() {
        val items = listOf(
            CrossMediaRef("book-1.epub", LibrarySearchKind.BOOK, "Dune"),
            CrossMediaRef("vid-1", LibrarySearchKind.VIDEO, "Dune Part Two (2024)", "Watch after Book 1"),
            CrossMediaRef("ep-9", LibrarySearchKind.PODCAST, "Deep Dive Podcast"),
        )
        val decoded = CrossMediaCollections.decodeRefs(CrossMediaCollections.encodeRefs(items))
        assertEquals(items, decoded)

        val moved = CrossMediaCollections.reorder(decoded, 2, -1)
        assertEquals(listOf("book-1.epub", "ep-9", "vid-1"), moved.map(CrossMediaRef::id))
    }

    @Test
    fun parsesSeriesEpisodesAndAdvancesInSeasonEpisodeOrder() {
        val ep = VideoCinemaTools.parseSeriesEpisode("Severance.S02E03.2160p.WEB-DL.mkv")
        assertNotNull(ep)
        assertEquals("Severance", ep!!.seriesName)
        assertEquals(2, ep.season)
        assertEquals(3, ep.episode)
        assertEquals("S02E03", ep.code)

        val alt = VideoCinemaTools.parseSeriesEpisode("Dark 1x04.mp4")
        assertEquals("Dark", alt?.seriesName)
        assertEquals("S01E04", alt?.code)

        val entries = listOf(
            "u3" to "Severance.S01E03.mkv",
            "u1" to "Severance.S01E01.mkv",
            "other" to "Dune.2021.mkv",
            "u2" to "Severance.S01E02.mkv",
        )
        assertEquals("u2", VideoCinemaTools.nextEpisodeInOrder("u1", entries))
        assertEquals("u3", VideoCinemaTools.nextEpisodeInOrder("u2", entries))
        assertNull(VideoCinemaTools.nextEpisodeInOrder("u3", entries))
    }

    @Test
    fun roundTripsVideoSceneBookmarks() {
        val marks = listOf(
            VideoBookmark(125_000L, "Sandworm arrival"),
            VideoBookmark(42_000L, "Opening title"),
        )
        val decoded = VideoCinemaTools.decodeBookmarks(VideoCinemaTools.encodeBookmarks(marks))
        assertEquals(2, decoded.size)
        assertEquals(42_000L, decoded[0].positionMs)
        assertEquals("Opening title", decoded[0].note)
        assertEquals(125_000L, decoded[1].positionMs)
    }

    @Test
    fun computesStreaksAndExportsJournalMarkdown() {
        val today = LocalDate.of(2026, 12, 15)
        val days = setOf(
            today.minusDays(10), today.minusDays(9), today.minusDays(8), today.minusDays(7), today.minusDays(6),
            today.minusDays(2), today.minusDays(1), today,
        )
        val streak = ActivityJournal.computeStreak(days, today)
        assertEquals(3, streak.currentDays)
        assertEquals(5, streak.longestDays)
        assertEquals(8, streak.activeDaysLast30)

        // Grace period: active yesterday still preserves current streak
        val graceStreak = ActivityJournal.computeStreak(setOf(today.minusDays(2), today.minusDays(1)), today)
        assertEquals(2, graceStreak.currentDays)

        val md = ActivityJournal.exportJournalMarkdown(
            library = listOf(ShelfEntry("b1.epub", "Neuromancer", 10, -1)),
            history = listOf(JournalEntry("b1.epub", ActivityJournal.BOOK, 1765000000000L, 9, false)),
        )
        assertTrue(md.contains("**Neuromancer**"))
        assertTrue(md.contains("4.5/5"))
    }
}
