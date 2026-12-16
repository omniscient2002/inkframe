package dev.inkframe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KnowledgeVaultTest {
    @Test fun extractsNormalizedUniqueTags() {
        val tags = KnowledgeVault.extractTags("Great point on #Design and #typography-101 plus #design again, not foo#bar or #123")
        assertEquals(listOf("design", "typography-101"), tags)
    }

    @Test fun dailyReviewExcludesItemsReviewedTodayAndPrioritizesOldestAndFavorites() {
        val today = 20_000L
        val items = listOf(
            VaultItem("reviewed-today", VaultSourceKind.BOOK, "b1", "Book 1", "Ch 1", "Already seen", lastReviewedDay = today),
            VaultItem("old-regular", VaultSourceKind.BOOK, "b1", "Book 1", "Ch 2", "Old regular", lastReviewedDay = 19_990L, favorite = false),
            VaultItem("never-regular", VaultSourceKind.FEED, "f1", "Feed 1", "Blog", "Never regular", lastReviewedDay = 0L, favorite = false),
            VaultItem("never-fav", VaultSourceKind.QUICK_NOTE, "q1", "Note", "Vault", "Never favorite", lastReviewedDay = 0L, favorite = true),
        )
        val picked = KnowledgeVault.selectDailyReview(items, todayEpochDay = today, count = 3)
        assertEquals(3, picked.size)
        assertFalse(picked.any { it.id == "reviewed-today" })
        assertEquals("never-fav", picked[0].id)
        assertEquals("never-regular", picked[1].id)
        assertEquals("old-regular", picked[2].id)
    }

    @Test fun searchesAndFiltersByKindTagAndFavorite() {
        val items = listOf(
            VaultItem("1", VaultSourceKind.BOOK, "b1", "Dune", "Ch 1", "Fear is the mind-killer", tags = listOf("philosophy"), favorite = true),
            VaultItem("2", VaultSourceKind.PODCAST, "p1", "99% Invisible", "12:04", "Urban design cues", tags = listOf("design")),
            VaultItem("3", VaultSourceKind.VIDEO, "v1", "Blade Runner", "44:10", "Tears in rain", tags = listOf("cinema", "philosophy")),
        )
        assertEquals(listOf("1", "3"), KnowledgeVault.searchAndFilter(items, query = "", tagFilter = "#philosophy").map { it.id })
        assertEquals(listOf("1"), KnowledgeVault.searchAndFilter(items, query = "fear", favoritesOnly = true).map { it.id })
        assertEquals(listOf("2"), KnowledgeVault.searchAndFilter(items, query = "urban", kindFilter = VaultSourceKind.PODCAST).map { it.id })
        assertEquals("philosophy" to 2, KnowledgeVault.allTags(items).first())
    }

    @Test fun exportsObsidianCompatibleMarkdown() {
        val items = listOf(
            VaultItem(
                id = "1",
                kind = VaultSourceKind.BOOK,
                sourceId = "b1",
                sourceTitle = "Meditations",
                locationLabel = "Book IV",
                quote = "The impediment to action advances action.",
                note = "Core stoic principle #stoicism",
                tags = listOf("stoicism"),
            ),
        )
        val md = KnowledgeVault.exportVaultMarkdown(items)
        assertTrue(md.contains("# Inkframe Knowledge Vault"))
        assertTrue(md.contains("## Meditations (Books)"))
        assertTrue(md.contains("> The impediment to action advances action."))
        assertTrue(md.contains("**Note:** Core stoic principle #stoicism"))
        assertTrue(md.contains("#stoicism"))
    }
}
