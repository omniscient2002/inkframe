package dev.inkframe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PanelGeometryTest {
    @Test fun detectedRectanglesCanBeEditedAndSplitInEitherDirection() {
        val detected = Panel(0f, 0f, 1f, 1f)
        assertEquals(4, detected.vertices().size)
        assertTrue(detected.containsPoint(PanelPoint(.3f, .7f)))
        val leftFirst = detected.splitAtMidpoint(vertical = true, rtl = false)!!
        val rightFirst = detected.splitAtMidpoint(vertical = true, rtl = true)!!
        assertEquals(.5f, leftFirst.first().right)
        assertEquals(.5f, rightFirst.first().left)
        assertEquals(leftFirst.reversed(), rightFirst)
    }

    @Test fun diagonalClippingKeepsArtworkOutOfTheOriginalGutter() {
        val skewed = editableOutline(listOf(
            PanelPoint(.1f, .1f), PanelPoint(.9f, .2f), PanelPoint(.8f, .8f), PanelPoint(.1f, .7f),
        ))!!
        val parts = skewed.splitAtMidpoint(vertical = false, rtl = false)!!
        assertEquals(parts.first().bottom, parts.last().top)
        assertFalse(parts.first().containsPoint(PanelPoint(.1f, .75f)))
        assertNotNull(parts.first().mergeOutline(parts.last()))
    }

    @Test fun crossedAndConcaveOutlinesAreHandledPredictably() {
        assertNull(editableOutline(listOf(
            PanelPoint(.1f, .1f), PanelPoint(.9f, .9f), PanelPoint(.1f, .9f), PanelPoint(.8f, .1f),
        )))
        val concave = editableOutline(listOf(
            PanelPoint(.1f, .1f), PanelPoint(.9f, .1f), PanelPoint(.5f, .4f),
            PanelPoint(.9f, .9f), PanelPoint(.1f, .9f),
        ))!!
        assertNull(concave.splitAtMidpoint(vertical = true, rtl = false))
    }
}
