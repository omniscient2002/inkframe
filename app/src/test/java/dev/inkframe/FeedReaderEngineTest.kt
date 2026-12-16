package dev.inkframe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FeedReaderEngineTest {
    @Test fun parsesRss2FeedWithCdataAndEntities() {
        val rss = """
            <?xml version="1.0" encoding="UTF-8"?>
            <rss version="2.0" xmlns:content="http://purl.org/rss/1.0/modules/content/" xmlns:dc="http://purl.org/dc/elements/1.1/">
              <channel>
                <title>Inkframe Essays &amp; Dispatch</title>
                <link>https://example.org/</link>
                <description>Independent essays on reading &amp; design.</description>
                <item>
                  <title><![CDATA[Why Paper Still Inspires Software]]></title>
                  <link>https://example.org/essays/paper-software</link>
                  <guid>essay-001</guid>
                  <dc:creator>Ada Lovelace</dc:creator>
                  <pubDate>Tue, 14 Oct 2025 09:00:00 GMT</pubDate>
                  <content:encoded><![CDATA[<h2>Typography Matters</h2><p>Good margins calm the mind &mdash; every reader feels it.</p><script>evil()</script>]]></content:encoded>
                </item>
                <item>
                  <title>Duplicate GUID Ignored</title>
                  <link>https://example.org/essays/dup</link>
                  <guid>essay-001</guid>
                  <description>Should be deduplicated.</description>
                </item>
              </channel>
            </rss>
        """.trimIndent()

        val source = FeedReaderEngine.parseFeedXml(rss, "https://example.org/feed.xml", refreshedAtMs = 1234L)
        assertEquals("Inkframe Essays & Dispatch", source.title)
        assertEquals("https://example.org/", source.siteUrl)
        assertEquals(1, source.articles.size)
        val art = source.articles.first()
        assertEquals("Why Paper Still Inspires Software", art.title)
        assertEquals("Ada Lovelace", art.author)
        assertTrue(art.contentHtml.contains("Typography Matters"))
        assertTrue(art.contentHtml.contains("—"))
        assertFalse(art.contentHtml.contains("evil()"))
        assertTrue(art.readMinutes >= 1)
    }

    @Test fun parsesAtomFeedWithAlternateLinks() {
        val atom = """
            <?xml version="1.0" encoding="utf-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom">
              <title>Atoms &amp; Ink</title>
              <link rel="self" href="https://atoms.example/feed.atom"/>
              <link rel="alternate" href="https://atoms.example/"/>
              <entry>
                <title>Offline First Design</title>
                <id>urn:uuid:offline-1</id>
                <link rel="alternate" href="https://atoms.example/offline"/>
                <author><name>Grace Hopper</name></author>
                <published>2025-11-02T12:00:00Z</published>
                <summary>Keep user libraries local and private.</summary>
              </entry>
            </feed>
        """.trimIndent()

        val source = FeedReaderEngine.parseFeedXml(atom, "https://atoms.example/feed.atom")
        assertEquals("Atoms & Ink", source.title)
        assertEquals("https://atoms.example/", source.siteUrl)
        assertEquals(1, source.articles.size)
        assertEquals("https://atoms.example/offline", source.articles.first().link)
        assertEquals("Grace Hopper", source.articles.first().author)
    }

    @Test fun mergesFeedRefreshAndRoundTripsOpml() {
        val oldArt = FeedArticle("art-old", "https://ex.org/rss", "Ex", "Old Post", "https://ex.org/old")
        val sharedOld = FeedArticle("art-shared", "https://ex.org/rss", "Ex", "Original Title", "https://ex.org/shared")
        val sharedNew = FeedArticle("art-shared", "https://ex.org/rss", "Ex", "Updated Title", "https://ex.org/shared")
        val brandNew = FeedArticle("art-new", "https://ex.org/rss", "Ex", "Brand New", "https://ex.org/new")

        val existing = FeedSource("https://ex.org/rss", "Ex", articles = listOf(sharedOld, oldArt))
        val refreshed = FeedSource("https://ex.org/rss", "Ex", articles = listOf(brandNew, sharedNew))
        val merged = FeedReaderEngine.mergeFeedRefresh(existing, refreshed)

        assertEquals(listOf("art-new", "art-shared", "art-old"), merged.articles.map { it.id })
        assertEquals("Updated Title", merged.articles[1].title)

        val opml = FeedReaderEngine.exportOpml(listOf(merged))
        val imported = PodcastEngine.parseOpml(opml)
        assertEquals(listOf("Ex" to "https://ex.org/rss"), imported)
    }

    @Test fun normalizesFeedSchemeAndHost() {
        assertEquals("https://example.org/rss.xml", FeedReaderEngine.normalizeUrl("feed://example.org/rss.xml"))
        assertEquals("https://blog.example.org/feed", FeedReaderEngine.normalizeUrl("blog.example.org/feed"))
    }
}
