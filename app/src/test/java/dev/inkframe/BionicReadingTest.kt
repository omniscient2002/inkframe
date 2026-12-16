package dev.inkframe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BionicReadingTest {
    @Test fun fixationLengthScalesProportionallyWithWordLength() {
        assertEquals(0, BionicReading.fixationLength(0))
        assertEquals(1, BionicReading.fixationLength(1))
        assertEquals(1, BionicReading.fixationLength(3))
        assertEquals(2, BionicReading.fixationLength(4))
        assertEquals(2, BionicReading.fixationLength(5))
        assertEquals(3, BionicReading.fixationLength(7))
        assertEquals(4, BionicReading.fixationLength(10))
        assertTrue(BionicReading.fixationLength(15) >= 6)
    }

    @Test fun computesAccurateWordFixationRangesAcrossPunctuation() {
        val sample = "It's 2026: extraordinary reading!"
        val ranges = BionicReading.computeFixationRanges(sample)
        val highlightedPrefixes = ranges.map { sample.substring(it) }
        assertEquals(listOf("It", "extrao", "rea"), highlightedPrefixes)
    }
}
