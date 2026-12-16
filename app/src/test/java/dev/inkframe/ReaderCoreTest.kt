package dev.inkframe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReaderCoreTest {
    @Test
    fun comicSpreadsKeepWideArtworkSoloAndReverseTheSamePairs() {
        val index = ComicSpreadIndex(8)
        val wide = setOf(2, 6)
        val reads = mutableListOf<Int>()
        fun spread(page: Int) = index.containing(page) { image ->
            reads += image
            image in wide
        }
        assertEquals(ComicSpread(7, 1, 6), spread(7))
        assertEquals(ComicSpread(6, 1, 5), spread(6))
        assertEquals(ComicSpread(3, 2, 2), spread(4))
        assertEquals(ComicSpread(2, 1, 1), spread(2))
        assertEquals(ComicSpread(1, 1, 0), spread(1))
        assertEquals(ComicSpread(0, 1, null), spread(0))
        assertEquals(reads.distinct(), reads)
    }

    @Test
    fun reflowStopsCoverBeginningAndEnd() {
        val pages = ReflowPages(contentHeight = 4100, viewportHeight = 800, lineHeight = 32)
        assertEquals(6, pages.count)
        assertEquals(0, pages.offsetOf(0))
        assertEquals(3300, pages.offsetOf(pages.count - 1))
        for (page in 0 until pages.count) assertEquals(page, pages.pageAt(pages.offsetOf(page)))
    }

    @Test
    fun reflowAlignsToTextAndCanContinueThroughOversizedArtwork() {
        val lineStarts = listOf(0, 30, 60, 90, 210, 240)
        val pages = ReflowPages(contentHeight = 310, viewportHeight = 100, lineHeight = 30) { limit ->
            lineStarts.last { it <= limit }
        }
        assertEquals(listOf(0, 90, 160, 210), (0 until pages.count).map(pages::offsetOf))
        assertEquals(1, pages.pageAt(159))
        assertEquals(2, pages.pageAt(160))
        assertEquals(3, pages.pageAt(900))
    }

    @Test
    fun shortChapterHasOnePage() {
        val pages = ReflowPages(contentHeight = 200, viewportHeight = 800, lineHeight = 32)
        assertEquals(1, pages.count)
        assertEquals(0, pages.offsetOf(1))
    }

    @Test
    fun readingClockStopsCreditingIdleTime() {
        val clock = ReadingClock(idleMs = 120_000L)
        assertEquals(0L, clock.interact(1000L))
        assertEquals(30_000L, clock.tick(31_000L))
        assertEquals(90_000L, clock.stop(241_000L))
        assertEquals(0L, clock.tick(250_000L))
        assertEquals(0L, clock.interact(250_000L))
        assertEquals(1000L, clock.stop(251_000L))
    }

    @Test
    fun epubResourceResolutionStaysInThePublication() {
        assertEquals("OEBPS/images/cover jpg.jpg", EpubBook.resolve("OEBPS/Text/chapter.xhtml", "../images/cover%20jpg.jpg#art"))
        assertNull(EpubBook.resolve("OEBPS/Text/chapter.xhtml", "../../../outside.txt"))
        assertNull(EpubBook.resolve("OEBPS/chapter.xhtml", "https://example.invalid/external.png"))
        assertNull(EpubBook.resolve("chapter.xhtml", "%2fabsolute.png"))
    }

    @Test
    fun comicArchiveOrdersNumbersNaturally() {
        val names = listOf("page10.jpg", "page2.jpg", "page1.jpg", "page100.jpg")
        assertEquals(listOf("page1.jpg", "page2.jpg", "page10.jpg", "page100.jpg"), names.sortedWith(Comic.pageOrder))
    }
}
