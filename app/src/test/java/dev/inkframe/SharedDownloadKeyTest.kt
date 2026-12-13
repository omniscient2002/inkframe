package dev.inkframe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedDownloadKeyTest {
    @Test fun scopesOfflineCopiesByServerAndFileVersion() {
        val item = SharedLibraryClient.Item("id", "sample.cbz", 100, "ab".repeat(32))
        val key = SharedDownloads.key("https://bookclub.example", item)
        assertTrue(key.matches(Regex("[a-f0-9]{64}")))
        assertEquals(key, SharedDownloads.key("https://bookclub.example", item.copy(name = "renamed.cbz")))
        assertNotEquals(key, SharedDownloads.key("https://other.example", item))
        assertNotEquals(key, SharedDownloads.key("https://bookclub.example", item.copy(digest = "12".repeat(32))))
    }
}
