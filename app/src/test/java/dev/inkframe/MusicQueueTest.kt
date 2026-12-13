package dev.inkframe

import org.junit.Assert.assertEquals
import org.junit.Test

class MusicQueueTest {
    @Test fun regularQueueSeparatesEarlierTracksFromUpcomingTracks() {
        val sections = musicQueueSections(listOf(2, 0, 1), 0, repeatAll = false, repeatOne = false)
        assertEquals(listOf("Now playing", "Up next", "Earlier in queue"), sections.map { it.label })
        assertEquals(listOf(listOf(0), listOf(1), listOf(2)), sections.map { it.indices })
    }

    @Test fun repeatAllWrapsTheUpcomingSectionInPlaybackOrder() {
        val sections = musicQueueSections(listOf(2, 0, 1), 1, repeatAll = true, repeatOne = false)
        assertEquals(listOf("Now playing", "Up next"), sections.map { it.label })
        assertEquals(listOf(listOf(1), listOf(2, 0)), sections.map { it.indices })
    }
}
