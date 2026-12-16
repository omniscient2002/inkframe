package dev.inkframe

import org.junit.Assert.assertEquals
import org.junit.Test

class MusicTrackSortTest {
    private fun track(id: String, disc: Int = 0, number: Int = 0, addedAt: Long = 0) =
        MusicTrack(id, id, "Artist", "Album", "Artist", disc, number, addedAt)

    @Test fun albumSortUsesDiscThenTrackNumberAndKeepsUntaggedTracksLastOnTheirDisc() {
        val tracks = listOf(track("A", 2, 1), track("B"), track("C", 1, 10), track("D", 1, 2))
        assertEquals(listOf("D", "C", "B", "A"), tracks.sortedWith(MusicTrackSort.ALBUM.order).map(MusicTrack::uri))
    }

    @Test fun recentlyAddedPutsOlderUntimestampedTracksAfterNewImports() {
        val tracks = listOf(track("A"), track("B", addedAt = 20), track("C", addedAt = 10))
        assertEquals(listOf("B", "C", "A"), tracks.sortedWith(MusicTrackSort.NEWEST.order).map(MusicTrack::uri))
    }
}
