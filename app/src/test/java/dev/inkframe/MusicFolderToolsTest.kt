package dev.inkframe

import org.junit.Assert.assertEquals
import org.junit.Test

class MusicFolderToolsTest {
    @Test fun extractsCleanFolderNamesFromSafFileAndStreamUris() {
        val saf = "content://com.android.externalstorage.documents/tree/primary%3AMusic%2FLoFi/document/primary%3AMusic%2FLoFi%2FMidnight%20Rain.flac"
        assertEquals("LoFi" to "Music", MusicFolderTools.extractFolderDisplay(saf))

        val file = "file:///storage/emulated/0/Music/Soundtracks/Dune/Track01.mp3"
        assertEquals("Dune" to "Music/Soundtracks", MusicFolderTools.extractFolderDisplay(file))

        val stream = "https://archive.org/download/jazz/blue.mp3"
        assertEquals("Online Streams" to "Streamed audio", MusicFolderTools.extractFolderDisplay(stream))
    }

    @Test fun ranksTopTracksDescendingByPlayCountExcludingZero() {
        val t1 = MusicTrack("u1", "Alpha", "Artist A", "Album", "Artist A", disc = 1, number = 1, addedAt = 0L)
        val t2 = MusicTrack("u2", "Beta", "Artist B", "Album", "Artist B", disc = 1, number = 2, addedAt = 0L)
        val t3 = MusicTrack("u3", "Gamma", "Artist C", "Album", "Artist C", disc = 1, number = 3, addedAt = 0L)
        val ranked = MusicFolderTools.rankTopTracks(listOf(t1, t2, t3), mapOf("u1" to 2, "u2" to 9, "u3" to 0))
        assertEquals(listOf("u2" to 9, "u1" to 2), ranked.map { it.first.uri to it.second })
    }
}
