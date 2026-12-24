package dev.inkframe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspaceSnapshotTest {
    @Test fun encodesAndDecodesFullWorkspaceSnapshotRoundTrip() {
        val original = WorkspaceSnapshotData(
            version = 1,
            exportedAtMs = 1_750_000_000_000L,
            preferences = SnapshotPreferences(
                colorPreset = ColorPreset.KYOTO_KINTSUGI.name,
                themeMode = "dark",
                oledBlack = true,
                customAccent = "#14B8A6",
                customHeadingFace = "serif",
                volumePageKeys = true,
                epubBionic = true,
                epubRuler = true,
                journalGoal = 24,
            ),
            feeds = listOf(SnapshotFeedEntry("Quanta Magazine", "https://api.quantamagazine.org/feed/")),
            podcasts = listOf(SnapshotPodcastEntry("99% Invisible", "https://feeds.simplecast.com/BqbsxVfO", 35, 20)),
            podcastSnips = listOf(PodcastSnip("sn1", "ep1", "Show Ep 1", 42_000L, "Great point #design", 1234L)),
            quickNotes = listOf(VaultItem("qn1", VaultSourceKind.QUICK_NOTE, "qn1", "Idea", "Personal Note", "Read deeply #focus", "Keep calm", createdAt = 555L)),
            flashcards = listOf(FlashcardSchedule("qn1", repetitions = 2, intervalDays = 6, easeFactor = 2.5, dueEpochDay = 20012L, totalReviews = 2)),
            collections = listOf(SnapshotCollectionEntry("Sci-Fi Pack", listOf(CrossMediaRef("dune.epub", LibrarySearchKind.BOOK, "Dune", "Book 1")))),
            radioFavorites = listOf(RadioStation("rad-1", "SomaFM Groove Salad", "https://ice2.somafm.com/groovesalad-128-mp3", "Ambient", "USA", 128)),
        )

        val json = WorkspaceSnapshot.encode(original)
        val decoded = WorkspaceSnapshot.decode(json)

        assertEquals(ColorPreset.KYOTO_KINTSUGI.name, decoded.preferences.colorPreset)
        assertTrue(decoded.preferences.oledBlack)
        assertEquals("#14B8A6", decoded.preferences.customAccent)
        assertTrue(decoded.preferences.volumePageKeys)
        assertEquals(24, decoded.preferences.journalGoal)
        assertEquals(1, decoded.feeds.size)
        assertEquals("Quanta Magazine", decoded.feeds.first().title)
        assertEquals(35, decoded.podcasts.first().introSkipSec)
        assertEquals(20, decoded.podcasts.first().outroSkipSec)
        assertEquals("Great point #design", decoded.podcastSnips.first().note)
        assertEquals("Read deeply #focus", decoded.quickNotes.first().quote)
        assertEquals(6, decoded.flashcards.first().intervalDays)
        assertEquals("Sci-Fi Pack", decoded.collections.first().name)
        assertEquals("Dune", decoded.collections.first().items.first().title)
        assertEquals(1, decoded.radioFavorites.size)
        assertEquals("SomaFM Groove Salad", decoded.radioFavorites.first().name)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsArbitraryNonSnapshotJson() {
        WorkspaceSnapshot.decode("""{"hello":"world","version":1}""")
    }
}
