package dev.inkframe

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShelfSearchTest {
    @Test
    fun matchesWordsAcrossPunctuationAndLatinAccents() {
        val query = ShelfSearch.query("cafe  echecs")
        assertTrue(query("Café – Échecs"))
        assertFalse(query("Café du matin"))
        assertTrue(ShelfSearch.query("strasse")("Straße"))
    }

    @Test
    fun matchesZeroPaddedIssueNumbersWithoutMatchingAnotherIssue() {
        val query = ShelfSearch.query("daytripper 3")
        assertTrue(query("Daytripper #03"))
        assertFalse(query("Daytripper #13"))
    }

    @Test
    fun preservesMarksInOtherWritingSystems() {
        assertTrue(ShelfSearch.query("漫画")("漫画・第一巻"))
        assertFalse(ShelfSearch.query("दिन")("दान"))
    }
}
