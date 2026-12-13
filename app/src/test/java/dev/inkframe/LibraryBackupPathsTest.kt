package dev.inkframe

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryBackupPathsTest {
    @Test fun onlyAllowsTheExactNamedReadingFile() {
        assertTrue(LibraryBackup.isMediaPath("media-abc.cbz", "media-abc.cbz"))
        assertTrue(LibraryBackup.isMediaPath("media-abc.m4b", "media-abc.m4b"))
        assertFalse(LibraryBackup.isMediaPath("media-abc.cbz", "../media-abc.cbz"))
        assertFalse(LibraryBackup.isMediaPath("media-abc.cbz", "other.cbz"))
        assertFalse(LibraryBackup.isMediaPath("private.db", "private.db"))
    }

    @Test fun albumAllowsOnlyTheManifestAndNumberedAudioParts() {
        val album = "media-abc.audioalbum"
        assertTrue(LibraryBackup.isMediaPath(album, "$album/tracks.json"))
        assertTrue(LibraryBackup.isMediaPath(album, "$album/0001.opus"))
        assertFalse(LibraryBackup.isMediaPath(album, "$album/../tracks.json"))
        assertFalse(LibraryBackup.isMediaPath(album, "$album/nested/0001.opus"))
        assertFalse(LibraryBackup.isMediaPath(album, "$album/0001.html"))
    }
}
