package dev.inkframe

import org.junit.Assert.assertEquals
import org.junit.Test

class ShelfShareCardTest {
    @Test fun buildsUpToFourMultiMediaShelfieSlots() {
        val library = listOf(
            ShelfEntry("dune.epub", "Dune", page = 3, panel = -1),
            ShelfEntry("akira.cbz", "Akira Vol. 1", page = 12, panel = -1),
            ShelfEntry("hobbit.mp3", "The Hobbit", page = 0, panel = -1, audioPosition = 60_000),
            ShelfEntry("extra.epub", "Foundation", page = 1, panel = -1),
        )
        val shows = listOf(
            PodcastShow("https://ex.org/pod", "99% Invisible", episodes = listOf(PodcastEpisode("e1", "https://ex.org/pod", "99% Invisible", "Curb Cuts", "https://ex.org/1.mp3"))),
        )
        val radio = listOf(
            RadioStation("r1", "SomaFM Groove Salad", "https://ice2.somafm.com/groovesalad-128-mp3", "Ambient"),
        )
        val slots = ShelfShareCard.buildSlots(library, shows, radio)
        assertEquals(4, slots.size)
        assertEquals(listOf("BOOK", "COMIC / MANGA", "AUDIOBOOK", "PODCAST"), slots.map { it.category })
        assertEquals("Dune", slots[0].title)
        assertEquals("99% Invisible", slots[3].title)
    }
}
