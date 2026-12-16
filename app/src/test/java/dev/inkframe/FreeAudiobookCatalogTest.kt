package dev.inkframe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FreeAudiobookCatalogTest {
    @Test fun featuredCatalogHasTwelveUniqueHttpsLibrivoxClassics() {
        val books = FreeAudiobookCatalog.featured
        assertTrue("Expected at least 25 curated LibriVox classics", books.size >= 25)
        assertEquals(books.size, books.map(FreeAudiobook::id).distinct().size)
        for (book in books) {
            assertTrue("Expected HTTPS RSS URL for ${book.title}", book.rssUrl.startsWith("https://librivox.org/rss/"))
            assertTrue(book.title.isNotBlank())
            assertTrue(book.author.isNotBlank())
            assertTrue(book.durationSeconds > 0)
            assertTrue(book.sectionsCount > 0)
        }
        assertTrue(FreeAudiobookCatalog.filterFeatured("Short (< 5h)").all { it.durationSeconds <= 5 * 3600 })
        assertTrue(FreeAudiobookCatalog.filterFeatured("Mystery").isNotEmpty())
        assertTrue(FreeAudiobookCatalog.filterFeatured("Philosophy").isNotEmpty())
    }

    @Test fun normalizesLeadingEnglishArticlesForLibrivoxSearch() {
        assertEquals("Great Gatsby", FreeAudiobookCatalog.normalizeSearchQuery("The Great Gatsby"))
        assertEquals("Time Machine", FreeAudiobookCatalog.normalizeSearchQuery("  the  Time Machine "))
        assertEquals("Tale of Two Cities", FreeAudiobookCatalog.normalizeSearchQuery("A Tale of Two Cities"))
        assertEquals("Odyssey", FreeAudiobookCatalog.normalizeSearchQuery("An Odyssey"))
        assertEquals("Sherlock Holmes", FreeAudiobookCatalog.normalizeSearchQuery("Sherlock Holmes"))
    }

    @Test fun parsesDurationClocksAndFormatsLabels() {
        assertEquals(1_132_000, FreeAudiobookCatalog.parseDurationClockToMs("00:18:52"))
        assertEquals(3_661_000, FreeAudiobookCatalog.parseDurationClockToMs("01:01:01"))
        assertEquals(185_000, FreeAudiobookCatalog.parseDurationClockToMs("03:05"))
        assertEquals(0, FreeAudiobookCatalog.parseDurationClockToMs(""))
        assertEquals("10h 18m", FreeAudiobookCatalog.formatDurationLabel(37_080))
        assertEquals("45m", FreeAudiobookCatalog.formatDurationLabel(2_700))
    }

    @Test fun parsesLibrivoxApiJsonAndFiltersInsecureEntries() {
        val sample = """
            {
              "books": [
                {
                  "id": "253",
                  "title": "Pride and Prejudice",
                  "description": "<p>A <em>classic</em> novel by Jane Austen.</p>",
                  "language": "English",
                  "url_rss": "https://librivox.org/rss/253",
                  "num_sections": "37",
                  "totaltime": "13:06:44",
                  "totaltimesecs": 47204,
                  "authors": [{"first_name": "Jane", "last_name": "Austen"}]
                },
                {
                  "id": "999",
                  "title": "Insecure Feed",
                  "url_rss": "http://example.com/rss/999"
                }
              ]
            }
        """.trimIndent()
        val parsed = FreeAudiobookCatalog.parseLibriVoxJson(sample)
        assertEquals(1, parsed.size)
        val book = parsed.first()
        assertEquals("253", book.id)
        assertEquals("Pride and Prejudice", book.title)
        assertEquals("Jane Austen", book.author)
        assertEquals("13h 6m", book.durationLabel)
        assertEquals(37, book.sectionsCount)
        assertEquals("A classic novel by Jane Austen.", book.description)
        assertEquals("Pride and Prejudice — Jane Austen", book.shelfTitle)
    }

    @Test fun parsesLibrivoxRssChaptersWithCdataAndHttpsUpgrade() {
        val rss = """
            <rss version="2.0" xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd">
              <channel>
                <item>
                  <title><![CDATA[Chapters 1-3]]></title>
                  <enclosure url="http://www.archive.org/download/pride/ch01.mp3" type="audio/mpeg" />
                  <itunes:duration><![CDATA[00:18:52]]></itunes:duration>
                </item>
                <item>
                  <title><![CDATA[Chapters 4-5]]></title>
                  <media:content url="https://www.archive.org/download/pride/ch02.mp3" type="audio/mpeg" />
                  <itunes:duration>00:14:10</itunes:duration>
                </item>
              </channel>
            </rss>
        """.trimIndent()
        val chapters = FreeAudiobookCatalog.parseChaptersRss(rss)
        assertEquals(2, chapters.size)
        assertEquals("Chapters 1-3", chapters[0].title)
        assertEquals("https://www.archive.org/download/pride/ch01.mp3", chapters[0].audioUrl)
        assertEquals(1_132_000, chapters[0].durationMs)
        assertEquals("Chapters 4-5", chapters[1].title)
        assertEquals("https://www.archive.org/download/pride/ch02.mp3", chapters[1].audioUrl)
        assertEquals(850_000, chapters[1].durationMs)
    }
}
