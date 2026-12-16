package dev.inkframe

import org.junit.Assert.assertEquals
import org.junit.Test

class LibraryHomeTest {
    @Test fun continueShelfUsesRecentPlaybackAndExcludesFinishedReading() {
        val book = ShelfEntry("recent.epub", "Recent book", 9, -1)
        val titles = listOf(
            LibrarySearchHit("finished.epub", "Finished", LibrarySearchKind.BOOK,
                readingEntry = book.copy(id = "finished.epub"), lastOpened = 500, inProgress = true),
            LibrarySearchHit("music", "Playing", LibrarySearchKind.MUSIC, lastOpened = 200, inProgress = true),
            LibrarySearchHit("video", "Already stopped", LibrarySearchKind.VIDEO, lastOpened = 300),
            LibrarySearchHit(book.id, book.title, LibrarySearchKind.BOOK, readingEntry = book, lastOpened = 100, inProgress = true),
            LibrarySearchHit("video2", "Started video", LibrarySearchKind.VIDEO, lastOpened = 400, inProgress = true),
        )
        assertEquals(listOf("video2", "music", book.id), continueShelf(titles, setOf("finished.epub")).map { it.id })
    }
}
