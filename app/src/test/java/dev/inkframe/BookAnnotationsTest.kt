package dev.inkframe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BookAnnotationsTest {
    @Test
    fun roundTripsAnnotationsJsonWithQuotesNewlinesAndUnicode() {
        val original = listOf(
            BookAnnotation(
                id = "ann-1",
                chapter = 2,
                chapterTitle = "Chapter 3: The Dune Sea",
                start = 42,
                end = 89,
                quote = "Fear is the mind-killer.\n\"I must not fear.\"",
                note = "Core Bene Gesserit litany — key motif!",
                color = HighlightTone.MINT.id,
                createdAt = 1765000000000L,
            ),
            BookAnnotation(
                id = "ann-2",
                chapter = 0,
                chapterTitle = "Prologue",
                start = 10,
                end = 25,
                quote = "A beginning is",
                note = "",
                color = HighlightTone.ROSE.id,
                createdAt = 1765000050000L,
            ),
        )
        val encoded = BookAnnotations.encodeJson(original)
        val decoded = BookAnnotations.decodeJson(encoded)
        assertEquals(original, decoded)
    }

    @Test
    fun relinksShiftedHighlightRangeByClosestQuoteMatch() {
        val chapterText = "Intro paragraph added by new edition. The spice must flow. Later again: The spice must flow."
        // Original offsets pointed earlier before intro paragraph was added
        val shifted = BookAnnotation(
            id = "a1",
            chapter = 1,
            chapterTitle = "Ch 2",
            start = 12,
            end = 31,
            quote = "The spice must flow.",
        )
        val resolved = BookAnnotations.resolveRange(chapterText, shifted)
        assertNotNull(resolved)
        assertEquals("The spice must flow.", chapterText.substring(resolved!!))
        // Should pick the first occurrence (closer to offset 12 than the second)
        assertEquals(chapterText.indexOf("The spice must flow."), resolved.first)

        val missing = shifted.copy(quote = "Completely absent passage")
        assertNull(BookAnnotations.resolveRange(chapterText, missing))
    }

    @Test
    fun computesReadingTimeAndOverallBookProgress() {
        val text = (1..470).joinToString(" ") { "word" }
        assertEquals(2, BookAnnotations.estimateMinutesLeft(text, wordsPerMinute = 235))
        assertEquals(0, BookAnnotations.estimateMinutesLeft("   "))
        assertEquals(50, BookAnnotations.overallBookPercent(chapter = 2, chapterCount = 5, chapterFraction = 0.5f))
        assertEquals(100, BookAnnotations.overallBookPercent(chapter = 4, chapterCount = 5, chapterFraction = 1.0f))
    }

    @Test
    fun exportsCleanObsidianCompatibleMarkdownGroupedByChapter() {
        val notes = listOf(
            BookAnnotation("2", 1, "Chapter 2", 5, 20, "Second quote", "Important note", "ocean", 1765000000000L),
            BookAnnotation("1", 0, "Chapter 1", 0, 12, "First quote", "", "amber", 1765000000000L),
        )
        val md = BookAnnotations.toMarkdown("Dune", notes)
        assertTrue(md.startsWith("# Dune"))
        assertTrue(md.indexOf("## Chapter 1") < md.indexOf("## Chapter 2"))
        assertTrue(md.contains("> First quote"))
        assertTrue(md.contains("> Second quote"))
        assertTrue(md.contains("**Note:** Important note"))
    }
}
