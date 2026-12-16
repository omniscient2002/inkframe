package dev.inkframe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickCommandsTest {
    @Test fun matchesCommandsByKeywordsAndTitle() {
        assertTrue(QuickCommands.match("oled").any { it.id == QuickCommandId.THEME_STUDIO })
        assertTrue(QuickCommands.match("anki").any { it.id == QuickCommandId.FLASHCARDS })
        assertTrue(QuickCommands.match("rain").any { it.id == QuickCommandId.AMBIENCE })
        assertTrue(QuickCommands.match("pomodoro zen").any { it.id == QuickCommandId.FOCUS_STUDIO })
        assertEquals(QuickCommands.all.size, QuickCommands.match("   ").size)
    }

    @Test fun recordsRecentsDeduplicatingCaseInsensitivelyAndCappingLimit() {
        var list = emptyList<String>()
        list = QuickCommands.recordRecent(list, "Dune", maxSize = 3)
        list = QuickCommands.recordRecent(list, "Akira", maxSize = 3)
        list = QuickCommands.recordRecent(list, "dune", maxSize = 3)
        assertEquals(listOf("dune", "Akira"), list)

        list = QuickCommands.recordRecent(list, "Gutenberg", maxSize = 3)
        list = QuickCommands.recordRecent(list, "Watchmen", maxSize = 3)
        assertEquals(listOf("Watchmen", "Gutenberg", "dune"), list)
        // Too-short 1-char query ignored
        assertEquals(list, QuickCommands.recordRecent(list, "a", maxSize = 3))
    }
}
