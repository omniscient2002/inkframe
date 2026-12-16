package dev.inkframe

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ShelfRestoreTest {
    @get:Rule val directory = TemporaryFolder()

    @Test fun failedValidationLeavesTheShelfFileMissing() {
        val destination = File(directory.root, "media-test.epub")
        assertThrows(IllegalArgumentException::class.java) {
            restoreMissingShelfCopy(destination) {
                it.writeText("invalid")
                throw IllegalArgumentException("Invalid EPUB")
            }
        }
        assertFalse(destination.exists())
        assertEquals(emptyList<String>(), directory.root.list().orEmpty().toList())
    }

    @Test fun restoredCopyKeepsTheShelfIdAndCannotBeOverwritten() {
        val destination = File(directory.root, "media-test.audioalbum")
        restoreMissingShelfCopy(destination) { staged ->
            assertEquals(destination.name, staged.name)
            staged.mkdir()
            File(staged, "tracks.json").writeText("restored")
        }
        assertThrows(IllegalStateException::class.java) {
            restoreMissingShelfCopy(destination) { error("Existing file must never be staged over") }
        }
        assertEquals("restored", File(destination, "tracks.json").readText())
        assertEquals(listOf(destination.name), directory.root.list().orEmpty().toList())
    }
}
