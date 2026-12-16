package dev.inkframe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MangaSplitSpreadTest {
    @Test fun detectsWideDoublePageSpreadsByAspectRatio() {
        assertTrue(ComicPageTools.isWideSpread(2400, 1600))
        assertFalse(ComicPageTools.isWideSpread(1200, 1800))
        assertFalse(ComicPageTools.isWideSpread(1000, 1000))
    }

    @Test fun computesAccurateRtlAndLtrHalfPageViewports() {
        // Manga RTL: first half = right [0.5..1.0], second half = left [0.0..0.5]
        val rtlFirst = ComicPageTools.splitWideSpreadRect(secondHalf = false, rtl = true)
        assertEquals(0.5f, rtlFirst.left, 0.0001f)
        assertEquals(1.0f, rtlFirst.right, 0.0001f)

        val rtlSecond = ComicPageTools.splitWideSpreadRect(secondHalf = true, rtl = true)
        assertEquals(0.0f, rtlSecond.left, 0.0001f)
        assertEquals(0.5f, rtlSecond.right, 0.0001f)

        // Western LTR: first half = left [0.0..0.5], second half = right [0.5..1.0]
        val ltrFirst = ComicPageTools.splitWideSpreadRect(secondHalf = false, rtl = false)
        assertEquals(0.0f, ltrFirst.left, 0.0001f)
        assertEquals(0.5f, ltrFirst.right, 0.0001f)

        val ltrSecond = ComicPageTools.splitWideSpreadRect(secondHalf = true, rtl = false)
        assertEquals(0.5f, ltrSecond.left, 0.0001f)
        assertEquals(1.0f, ltrSecond.right, 0.0001f)
    }
}
