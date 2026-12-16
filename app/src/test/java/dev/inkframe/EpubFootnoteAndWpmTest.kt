package dev.inkframe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EpubFootnoteAndWpmTest {
    @Test fun extractsInternalFootnoteFragmentsAndIgnoresExternalUrls() {
        assertEquals("fn1", BookAnnotations.extractFootnoteFragment("#fn1"))
        assertEquals("note-42", BookAnnotations.extractFootnoteFragment("notes.xhtml#note-42"))
        assertNull(BookAnnotations.extractFootnoteFragment("https://example.org/page#top"))
        assertNull(BookAnnotations.extractFootnoteFragment("inkframe-anchor:fn1"))
        assertNull(BookAnnotations.extractFootnoteFragment("chapter2.xhtml"))
    }

    @Test fun extractsCleanFootnoteParagraphSnippetAtAnchorOffset() {
        val text = "Main body sentence.\n\n1. Originally published in 1894 in Vienna. ↩\n\n2. Second note."
        val idx = text.indexOf("1. Originally")
        val snippet = BookAnnotations.extractFootnoteSnippet(text, idx)
        assertEquals("1. Originally published in 1894 in Vienna.", snippet)
    }

    @Test fun readingTimeScalesWithCustomWpmCalibration() {
        val words300 = List(300) { "word" }.joinToString(" ")
        val slow = BookAnnotations.estimateMinutesLeft(words300, wordsPerMinute = 150)
        val fast = BookAnnotations.estimateMinutesLeft(words300, wordsPerMinute = 300)
        assertEquals(2, slow)
        assertEquals(1, fast)
        assertTrue(slow > fast)
    }
}
