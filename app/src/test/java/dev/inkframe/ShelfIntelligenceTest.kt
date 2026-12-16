package dev.inkframe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShelfIntelligenceTest {
    @Test fun parsesDiverseSeriesTitlePatternsAndPreservesYears() {
        val vol = ShelfIntelligence.parseSeriesTitle("Berserk Vol. 12")
        assertEquals("Berserk", vol.seriesName)
        assertEquals(12, vol.volumeNumber)

        val hash = ShelfIntelligence.parseSeriesTitle("One Piece #104")
        assertEquals("One Piece", hash.seriesName)
        assertEquals(104, hash.volumeNumber)

        val book = ShelfIntelligence.parseSeriesTitle("Dune (Book 2)")
        assertEquals("Dune", book.seriesName)
        assertEquals(2, book.volumeNumber)

        val bare = ShelfIntelligence.parseSeriesTitle("Saga 03")
        assertEquals("Saga", bare.seriesName)
        assertEquals(3, bare.volumeNumber)

        val yearBook = ShelfIntelligence.parseSeriesTitle("Orwell 1984")
        assertNull(yearBook.volumeNumber)
    }

    @Test fun groupsMultiVolumeSeriesInNumericOrderAndSeparatesStandalone() {
        val entries = listOf(
            ShelfEntry("a.cbz", "Saga 10", 0, -1, 0, 0),
            ShelfEntry("b.cbz", "Watchmen", 0, -1, 0, 0),
            ShelfEntry("c.cbz", "Saga 2", 0, -1, 0, 0),
            ShelfEntry("d.cbz", "Saga 1", 0, -1, 0, 0),
            ShelfEntry("e.epub", "Dune Book 2", 0, -1),
            ShelfEntry("f.epub", "Dune Book 1", 0, -1),
        )
        val groups = ShelfIntelligence.groupIntoSeries(entries)
        assertEquals(3, groups.size)
        assertEquals("Dune", groups[0].title)
        assertTrue(groups[0].isSeries)
        assertEquals(listOf("Dune Book 1", "Dune Book 2"), groups[0].entries.map { it.title })

        assertEquals("Saga", groups[1].title)
        assertEquals(listOf("Saga 1", "Saga 2", "Saga 10"), groups[1].entries.map { it.title })

        assertEquals("Standalone", groups[2].title)
        assertEquals(listOf("Watchmen"), groups[2].entries.map { it.title })
    }

    @Test fun computesProgressPercentForBooksAndAudiobooks() {
        val epub = ShelfEntry("b.epub", "Book", page = 4, panel = -1)
        assertEquals(50, ShelfIntelligence.progressPercent(epub, extent = 10))
        val audio = ShelfEntry("a.mp3", "Audio", page = 0, panel = -1, audioPosition = 45_000)
        assertEquals(25, ShelfIntelligence.progressPercent(audio, extent = 180_000))
    }
}
