package dev.inkframe

import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicTrackSearchTest {
    @Test fun aQueryCanCombineTrackArtistAndAlbumTerms() {
        val track = MusicTrack("1", "Prélude", "Kimiko Ishizaka", "Goldberg Variations BWV 988",
            "Open Goldberg Project", 1, 1, 0)
        assertTrue(ShelfSearch.query("ishizaka 988 prelude", matchPrefix = true)(track.searchText))
        assertTrue(ShelfSearch.query("project prelude", matchPrefix = true)(track.searchText))
        assertFalse(ShelfSearch.query("ishizaka 989", matchPrefix = true)(track.searchText))
        assertFalse(ShelfSearch.query("aria", matchPrefix = true)(track.searchText))
    }

    @Test fun searchRanksTrackTitlesAndGroupsResultsByType() {
        val titleHit = MusicTrack("1", "Prélude", "Kimiko Ishizaka", "Goldberg Variations",
            "Open Goldberg Project", 1, 1, 0)
        val albumHit = MusicTrack("2", "Aria", "Kimiko Ishizaka", "Prelude Recordings",
            "Open Goldberg Project", 1, 2, 0)
        val playlist = MusicPlaylist("early", "Prelude collection", listOf("2"))
        val results = searchMusicLibrary("prelude", listOf(albumHit, titleHit), listOf(playlist))
        assertEquals(listOf("1", "2"), results.tracks.map(MusicTrack::uri))
        assertEquals(listOf("Prelude Recordings" to "Open Goldberg Project"), results.albums)
        assertEquals(listOf(playlist), results.playlists)
        assertTrue(results.artists.isEmpty())
        assertEquals(listOf("Kimiko Ishizaka"),
            searchMusicLibrary("ishiz", listOf(titleHit, albumHit), emptyList()).artists)
    }
}
