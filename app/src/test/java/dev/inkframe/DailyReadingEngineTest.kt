package dev.inkframe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DailyReadingEngineTest {
    @Test
    fun preloadedCatalogIncludesAllTenRequiredSourcesOrganizedAcrossFourPillars() {
        val titles = DailyReadingEngine.preloadedSources.map { it.title }.toSet()
        val required = listOf(
            "Quanta Magazine",
            "Nautilus",
            "ScienceDaily",
            "Aeon",
            "The Conversation",
            "MIT Technology Review",
            "Rest of World",
            "WIRED",
            "BBC World News",
            "The Economist",
        )
        for (name in required) {
            assertTrue("Missing required preloaded source: $name", name in titles)
        }
        val pillars = DailyReadingEngine.preloadedSources.map { it.pillar }.toSet()
        assertEquals(setOf(FeedPillar.SCIENCE, FeedPillar.IDEAS, FeedPillar.TECHNOLOGY, FeedPillar.WORLD), pillars)

        for (preset in DailyReadingEngine.allKnownPresets) {
            assertTrue("Non-HTTPS feed URL: ${preset.feedUrl}", preset.feedUrl.startsWith("https://"))
            assertTrue("Missing siteUrl for ${preset.title}", preset.siteUrl.startsWith("https://"))
            assertTrue("Missing license note for ${preset.title}", preset.licenseNote.isNotBlank())
        }
    }

    @Test
    fun deduplicatesCanonicalUrlsExactHeadlinesAndNearDuplicateCrossSourceStories() {
        val now = 1_797_350_000_000L
        val articles = listOf(
            // Exact URL duplicate with tracking query params
            FeedArticle(
                id = "a1",
                feedUrl = "https://feeds.bbci.co.uk/news/world/rss.xml",
                feedTitle = "BBC World News",
                title = "Global climate treaty reaches final draft in Geneva",
                link = "https://www.bbc.co.uk/news/world-123?at_medium=RSS&at_campaign=rss",
                pubEpochMs = now,
                thumbnailUrl = "https://ichef.bbci.co.uk/img.jpg",
                excerpt = "Diplomats finalize carbon target provisions after marathon overnight talks.",
                pillar = FeedPillar.WORLD.id,
            ),
            FeedArticle(
                id = "a2",
                feedUrl = "https://feeds.bbci.co.uk/news/world/rss.xml",
                feedTitle = "BBC World News",
                title = "Global climate treaty reaches final draft in Geneva",
                link = "https://bbc.co.uk/news/world-123/?utm_source=feed#top",
                pubEpochMs = now - 1000L,
                pillar = FeedPillar.WORLD.id,
            ),
            // Near-duplicate breaking story reported by a second publication within 72h
            FeedArticle(
                id = "a3",
                feedUrl = "https://www.theguardian.com/world/rss",
                feedTitle = "The Guardian World",
                title = "Global climate treaty reaches final draft during Geneva talks",
                link = "https://www.theguardian.com/world/2026/dec/15/climate-treaty-geneva",
                pubEpochMs = now - 3_600_000L,
                excerpt = "Negotiators agree on final wording in Geneva.",
                pillar = FeedPillar.WORLD.id,
            ),
            // Distinct story should be kept
            FeedArticle(
                id = "a4",
                feedUrl = "https://www.quantamagazine.org/feed/",
                feedTitle = "Quanta Magazine",
                title = "New mathematical proof illuminates prime number gaps",
                link = "https://www.quantamagazine.org/prime-gaps-2026/",
                pubEpochMs = now - 7_200_000L,
                excerpt = "Analytic number theorists narrow the bound on twin prime intervals.",
                pillar = FeedPillar.SCIENCE.id,
                isFullText = true,
            ),
        )

        val deduped = DailyReadingEngine.deduplicateArticles(articles)
        assertEquals(2, deduped.size)
        assertTrue(deduped.any { it.id == "a4" })
        assertEquals(1, deduped.count { it.pillar == FeedPillar.WORLD.id })
    }

    @Test
    fun curatesBalanced10To15DailyEditionAcrossAllPillarsWithoutFabrication() {
        val now = 1_797_350_000_000L
        val pool = mutableListOf<FeedArticle>()

        // Simulate a high-volume source flooding 40 items
        for (i in 1..40) {
            pool += FeedArticle(
                id = "sd-$i",
                feedUrl = "https://www.sciencedaily.com/rss/top.xml",
                feedTitle = "ScienceDaily",
                title = "Laboratory discovery $i reveals cellular pathway variation $i",
                link = "https://www.sciencedaily.com/releases/2026/12/$i.htm",
                pubEpochMs = now - i * 600_000L,
                excerpt = "Researchers observed novel molecular dynamics in controlled experiments number $i.",
                pillar = FeedPillar.SCIENCE.id,
                readMinutes = 3,
            )
        }
        // Add sponsored filler that should be excluded
        pool += FeedArticle(
            id = "promo-1",
            feedUrl = "https://spectrum.ieee.org/feeds/feed.rss",
            feedTitle = "IEEE Spectrum",
            title = "How SponsorCorp Transforms Factories",
            link = "https://spectrum.ieee.org/sponsored-1",
            pubEpochMs = now,
            excerpt = "This article is brought to you by SponsorCorp.",
            pillar = FeedPillar.TECHNOLOGY.id,
        )
        // Add diverse items across Quanta, Aeon, Conversation, Rest of World, MIT TR, WIRED, BBC, Guardian
        val diverse = listOf(
            Triple("https://www.quantamagazine.org/feed/", "Quanta Magazine", FeedPillar.SCIENCE),
            Triple("https://nautil.us/feed", "Nautilus", FeedPillar.SCIENCE),
            Triple("https://aeon.co/feed.rss", "Aeon", FeedPillar.IDEAS),
            Triple("https://theconversation.com/us/articles.atom", "The Conversation", FeedPillar.IDEAS),
            Triple("https://psyche.co/feed.rss", "Psyche", FeedPillar.IDEAS),
            Triple("https://www.technologyreview.com/feed/", "MIT Technology Review", FeedPillar.TECHNOLOGY),
            Triple("https://restofworld.org/feed/latest", "Rest of World", FeedPillar.TECHNOLOGY),
            Triple("https://www.wired.com/feed/rss", "WIRED", FeedPillar.TECHNOLOGY),
            Triple("https://feeds.bbci.co.uk/news/world/rss.xml", "BBC World News", FeedPillar.WORLD),
            Triple("https://www.theguardian.com/world/rss", "The Guardian World", FeedPillar.WORLD),
        )
        val sampleTopics = listOf(
            "Quantum entanglement experiments challenge locality",
            "Deep ocean hydrothermal vents reshape origin theories",
            "Ancient Mesopotamian trade ledgers decoded with vision models",
            "Why democratic institutions adapt slowly to demographic shifts",
            "Cognitive biases behind everyday financial regret",
            "Solid state batteries enter pilot automotive factories",
            "Emerging markets pioneer solar microgrids across rural towns",
            "Next generation silicon photonics shrinks datacenter power",
            "Pacific summit delegates debate maritime shipping corridors",
            "European central banks weigh digital currency settlement",
        )
        diverse.forEachIndexed { idx, (url, name, pillar) ->
            for (k in 1..2) {
                val baseTitle = if (k == 1) sampleTopics[idx] else "Special report on ${pillar.label} milestones in decade ${2030 + idx}"
                pool += FeedArticle(
                    id = "div-$idx-$k",
                    feedUrl = url,
                    feedTitle = name,
                    title = baseTitle,
                    link = "https://example.org/story/$idx/$k",
                    author = "Staff Writer $idx",
                    pubEpochMs = now - (idx + k) * 3_600_000L,
                    thumbnailUrl = "https://cdn.example.org/img-$idx-$k.jpg",
                    excerpt = "Substantive independent editorial reporting examining long-term developments in ${pillar.label}.",
                    pillar = pillar.id,
                    readMinutes = 7,
                    isFullText = DailyReadingEngine.policyForUrl(url) == FeedContentPolicy.OPEN_FULL_TEXT,
                )
            }
        }

        val daily = DailyReadingEngine.curateDailyReading(pool, targetCount = 14, nowMs = now)
        assertEquals(14, daily.size)
        assertFalse("Sponsored filler must be excluded", daily.any { it.id == "promo-1" })

        val pillarsRepresented = daily.map { FeedPillar.fromId(it.pillar) }.toSet()
        assertEquals(setOf(FeedPillar.SCIENCE, FeedPillar.IDEAS, FeedPillar.TECHNOLOGY, FeedPillar.WORLD), pillarsRepresented)

        val sdCount = daily.count { it.feedTitle == "ScienceDaily" }
        assertTrue("High-volume feed should not dominate daily edition (got $sdCount)", sdCount <= 2)

        // Never fabricate articles when input is empty or tiny
        assertTrue(DailyReadingEngine.curateDailyReading(emptyList()).isEmpty())
    }

    @Test
    fun enforcesPublisherCopyrightAndPaywallBoundariesForFullTextFetching() {
        // Subscription / excerpt-only publishers must NEVER be scraped for full text
        assertFalse(DailyReadingEngine.isFullTextFetchPermitted("https://www.economist.com/leaders/2026/12/15/example", FeedContentPolicy.PUBLISHER_EXCERPT_ONLY))
        assertFalse(DailyReadingEngine.isFullTextFetchPermitted("https://www.wired.com/story/example/", FeedContentPolicy.OPEN_FULL_TEXT))
        assertFalse(DailyReadingEngine.isFullTextFetchPermitted("https://www.technologyreview.com/2026/12/15/example/", FeedContentPolicy.OPEN_FULL_TEXT))
        assertFalse(DailyReadingEngine.isFullTextFetchPermitted("https://www.bbc.co.uk/news/articles/xyz", FeedContentPolicy.OPEN_FULL_TEXT))

        // Open-access / CC publishers allowed when clean, blocked on no-store / noarchive / isAccessibleForFree:false
        assertTrue(DailyReadingEngine.isFullTextFetchPermitted("https://aeon.co/essays/example-essay", FeedContentPolicy.OPEN_FULL_TEXT))
        assertTrue(DailyReadingEngine.isFullTextFetchPermitted("https://knowablemagazine.org/content/article/example", FeedContentPolicy.OPEN_FULL_TEXT))
        assertFalse(DailyReadingEngine.isFullTextFetchPermitted("https://aeon.co/essays/example", FeedContentPolicy.OPEN_FULL_TEXT, httpCacheControl = "private, no-store"))
        assertFalse(DailyReadingEngine.isFullTextFetchPermitted("https://aeon.co/essays/example", FeedContentPolicy.OPEN_FULL_TEXT, htmlSnippet = """<meta name="robots" content="noarchive"/>"""))
        assertFalse(DailyReadingEngine.isFullTextFetchPermitted("https://aeon.co/essays/example", FeedContentPolicy.OPEN_FULL_TEXT, htmlSnippet = """{"isAccessibleForFree": false}"""))
    }

    @Test
    fun parsesThumbnailsFromMediaThumbnailMediaContentAndAtomHtmlAndStripsBoilerplate() {
        val wiredStyleRss = """
            <rss version="2.0" xmlns:media="http://search.yahoo.com/mrss/">
              <channel>
                <title>WIRED</title>
                <link>https://www.wired.com</link>
                <item>
                  <title>Living Brain Implant</title>
                  <link>https://www.wired.com/story/living-brain-implant/</link>
                  <pubDate>Tue, 15 Dec 2026 16:00:00 +0000</pubDate>
                  <media:content/>
                  <description>Short authentic summary. The post Living Brain Implant appeared first on WIRED.</description>
                  <media:thumbnail url="https://media.wired.com/photos/thumb.jpg" width="800" height="800"/>
                </item>
              </channel>
            </rss>
        """.trimIndent()

        val wired = FeedReaderEngine.parseFeedXml(wiredStyleRss, "https://www.wired.com/feed/rss")
        val wArt = wired.articles.single()
        assertEquals("https://media.wired.com/photos/thumb.jpg", wArt.thumbnailUrl)
        assertEquals("Short authentic summary.", wArt.excerpt)
        assertEquals(FeedPillar.TECHNOLOGY.id, wArt.pillar)
        assertFalse("Short RSS excerpt must not be flagged as full text", wArt.isFullText)
        assertTrue(wArt.pubEpochMs > 1_700_000_000_000L)

        val longParagraph = (1..360).joinToString(" ") { "word$it" }
        val conversationAtom = """
            <feed xmlns="http://www.w3.org/2005/Atom">
              <title>The Conversation</title>
              <link rel="alternate" href="https://theconversation.com/us"/>
              <entry>
                <id>tag:theconversation.com,2011:article/297395</id>
                <published>2026-12-15T13:42:34Z</published>
                <link rel="alternate" href="https://theconversation.com/article-297395"/>
                <title>Biochemistry Explained</title>
                <content type="html">&lt;figure&gt;&lt;img src="https://images.theconversation.com/files/img.jpg?w=1050&amp;amp;h=700" /&gt;&lt;/figure&gt;&lt;p&gt;$longParagraph&lt;/p&gt;</content>
              </entry>
            </feed>
        """.trimIndent()

        val conv = FeedReaderEngine.parseFeedXml(conversationAtom, "https://theconversation.com/us/articles.atom")
        val cArt = conv.articles.single()
        assertEquals("https://images.theconversation.com/files/img.jpg?w=1050&h=700", cArt.thumbnailUrl)
        assertTrue("Full-text Atom feed with >=320 words must be marked full text", cArt.isFullText)
        assertEquals(FeedPillar.IDEAS.id, cArt.pillar)
        assertTrue(cArt.wordCount >= 350)
    }
}
