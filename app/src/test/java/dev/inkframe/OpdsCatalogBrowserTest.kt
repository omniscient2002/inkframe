package dev.inkframe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpdsCatalogBrowserTest {
    @Test
    fun parsesOpds1AtomCatalogWithSubsectionsAndAcquisitions() {
        val atom = """
            <?xml version="1.0" encoding="UTF-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom">
              <title>Calibre Home Library</title>
              <link rel="next" href="/opds?page=2" type="application/atom+xml;profile=opds-catalog"/>
              <entry>
                <id>nav-scifi</id>
                <title>Science Fiction</title>
                <link rel="subsection" href="/opds/scifi" type="application/atom+xml;profile=opds-catalog;kind=acquisition"/>
              </entry>
              <entry>
                <id>book-1</id>
                <title>Frankenstein</title>
                <author><name>Mary Shelley</name></author>
                <summary>The classic gothic science fiction novel.</summary>
                <link rel="http://opds-spec.org/acquisition" href="/download/1.epub" type="application/epub+zip"/>
                <link rel="http://opds-spec.org/acquisition" href="/download/1.pdf" type="application/pdf"/>
              </entry>
            </feed>
        """.trimIndent()

        val feed = OpdsCatalogBrowser.parseFeed(atom, "https://books.home.local/opds")
        assertEquals("Calibre Home Library", feed.title)
        assertEquals("https://books.home.local/opds?page=2", feed.nextUrl)
        assertEquals(2, feed.entries.size)

        val nav = feed.entries[0]
        assertEquals("https://books.home.local/opds/scifi", nav.navigationUrl)

        val book = feed.entries[1]
        assertEquals("Frankenstein", book.title)
        assertEquals("Mary Shelley", book.author)
        assertEquals(2, book.acquisitions.size)
        assertEquals("epub", book.acquisitions[0].extension)
        assertEquals("https://books.home.local/download/1.epub", book.acquisitions[0].url)
        assertEquals("pdf", book.acquisitions[1].extension)
    }

    @Test
    fun parsesOpds2JsonNavigationAndPublications() {
        val json = """
            {
              "metadata": { "title": "Komga OPDS v2" },
              "navigation": [
                { "title": "All Series", "href": "/opds/v2/series", "type": "application/opds+json" }
              ],
              "publications": [
                {
                  "metadata": { "title": "Akira Vol 1", "author": "Katsuhiro Otomo" },
                  "links": [
                    { "rel": "http://opds-spec.org/acquisition", "href": "/files/akira1.cbz", "type": "application/vnd.comicbook+zip" }
                  ]
                }
              ],
              "links": [
                { "rel": "next", "href": "/opds/v2?page=2", "type": "application/opds+json" }
              ]
            }
        """.trimIndent()

        val feed = OpdsCatalogBrowser.parseFeed(json, "https://komga.local/opds/v2")
        assertEquals("Komga OPDS v2", feed.title)
        assertEquals("https://komga.local/opds/v2?page=2", feed.nextUrl)
        assertEquals(2, feed.entries.size)
        assertEquals("https://komga.local/opds/v2/series", feed.entries[0].navigationUrl)
        val pub = feed.entries[1]
        assertEquals("Akira Vol 1", pub.title)
        assertEquals("Katsuhiro Otomo", pub.author)
        assertNotNull(pub.acquisitions.firstOrNull())
        assertTrue(pub.acquisitions.first().extension == "cbz")
    }
}
