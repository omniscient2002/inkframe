package dev.inkframe

import org.junit.Assert.assertEquals
import org.junit.Test

class LibrarySearchTest {
    private val fixtures = listOf(
        LibrarySearchHit("song", "Evening", LibrarySearchKind.MUSIC, terms = "Nuit Étoilée"),
        LibrarySearchHit("comic", "Nuit Étoilée 02", LibrarySearchKind.COMIC),
        LibrarySearchHit("book", "Nuit", LibrarySearchKind.BOOK),
        LibrarySearchHit("video", "Night train", LibrarySearchKind.VIDEO),
    )

    @Test fun titleMatchesRankAheadOfMetadataAndRespectTheFilter() {
        assertEquals(listOf("book", "comic", "song"), matchLibrary(fixtures, "nuit", LibrarySearchKind.ALL, 10).map { it.id })
        assertEquals(listOf("song"), matchLibrary(fixtures, "etoilee", LibrarySearchKind.MUSIC, 10).map { it.id })
    }

    @Test fun keepsIssueNumbersExactAndHonorsTheResultLimit() {
        assertEquals(listOf("comic"), matchLibrary(fixtures, "etoilee 2", LibrarySearchKind.ALL, 10).map { it.id })
        assertEquals(emptyList<String>(), matchLibrary(fixtures, "etoilee 20", LibrarySearchKind.ALL, 10).map { it.id })
        assertEquals(listOf("book"), matchLibrary(fixtures, "nuit", LibrarySearchKind.ALL, 1).map { it.id })
    }
}
