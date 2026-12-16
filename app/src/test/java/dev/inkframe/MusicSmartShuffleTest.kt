package dev.inkframe

import org.junit.Assert.assertEquals
import org.junit.Test

class MusicSmartShuffleTest {
    @Test fun suggestionsAreInterleavedWithoutDroppingExistingQueueEntries() {
        assertEquals(listOf(1, 2, 3, 8, 4, 5, 6, 9, 7, 10),
            interleaveMusicRecommendations((1..7).toList(), listOf(8, 9, 10)))
    }

    @Test fun suggestionsCanFollowAShortQueue() {
        assertEquals(listOf(1, 2), interleaveMusicRecommendations(listOf(1), listOf(2)))
        assertEquals(listOf(2), interleaveMusicRecommendations(emptyList(), listOf(2)))
        assertEquals(listOf(1), interleaveMusicRecommendations(listOf(1), emptyList()))
    }
}
