package dev.inkframe

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ComicPageToolsTest {
    @Test fun detectsWhitePaperMarginsAroundDarkContentBox() {
        val w = 100
        val h = 140
        val white = 0xFFFFFFFF.toInt()
        val ink = 0xFF181818.toInt()
        val pixels = IntArray(w * h) { white }
        // Draw content box in [20..80) x [28..112)
        for (y in 28 until 112) {
            for (x in 20 until 80) {
                pixels[y * w + x] = ink
            }
        }
        val crop = ComicPageTools.detectContentBounds(pixels, w, h)
        assertNotNull(crop)
        assertTrue("Expected left near 0.18, got ${crop!!.left}", crop.left in 0.14f..0.22f)
        assertTrue("Expected top near 0.18, got ${crop.top}", crop.top in 0.14f..0.22f)
        assertTrue("Expected right near 0.82, got ${crop.right}", crop.right in 0.78f..0.86f)
        assertTrue("Expected bottom near 0.82, got ${crop.bottom}", crop.bottom in 0.78f..0.86f)
    }

    @Test fun ignoresFullBleedAndColorfulArtworkWithoutUniformPaperMargins() {
        val w = 80
        val h = 100
        // Mid-tone colorful image from edge to edge
        val pixels = IntArray(w * h) { idx ->
            val r = (idx * 3) % 140 + 50
            val g = (idx * 5) % 120 + 60
            val b = 110
            (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        assertNull(ComicPageTools.detectContentBounds(pixels, w, h))
    }

    @Test fun returnsNullForBlankPageOrTinyMargins() {
        val w = 100
        val h = 100
        val white = 0xFFFFFFFF.toInt()
        val blank = IntArray(w * h) { white }
        assertNull(ComicPageTools.detectContentBounds(blank, w, h))

        // Nearly full-bleed content (only 1px white margin) -> should NOT crop
        val full = IntArray(w * h) { white }
        for (y in 1 until 99) for (x in 1 until 99) full[y * w + x] = 0xFF111111.toInt()
        assertNull(ComicPageTools.detectContentBounds(full, w, h))
    }
}
