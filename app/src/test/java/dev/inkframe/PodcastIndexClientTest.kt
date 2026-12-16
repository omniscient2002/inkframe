package dev.inkframe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

class PodcastIndexClientTest {
    @Test
    fun buildsOfficialPodcastIndexSha1AuthHeaders() {
        val headers = PodcastIndexClient.buildAuthHeaders(
            apiKey = "TESTKEY123",
            apiSecret = "SECRET456",
            epochSeconds = 1700000000L,
        )
        val expectedSha1 = MessageDigest.getInstance("SHA-1")
            .digest("TESTKEY123SECRET4561700000000".toByteArray(StandardCharsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

        assertEquals("TESTKEY123", headers["X-Auth-Key"])
        assertEquals("1700000000", headers["X-Auth-Date"])
        assertEquals(expectedSha1, headers["Authorization"])
        assertEquals(40, headers["Authorization"]?.length)
        assertTrue(headers["User-Agent"].orEmpty().contains("InkFramePodcasts"))
        assertEquals("application/json", headers["Accept"])

        // Different epoch must produce a distinct SHA-1 signature
        val nextSec = PodcastIndexClient.buildAuthHeaders("TESTKEY123", "SECRET456", 1700000001L)
        assertNotEquals(headers["Authorization"], nextSec["Authorization"])
    }

    @Test
    fun rateLimiterEnforcesMinIntervalAndPerMinuteCap() {
        var now = 100_000L
        val limiter = ApiRateLimiter(minIntervalMs = 500L, maxPerMinute = 3, clock = { now })

        // First call proceeds immediately
        assertEquals(0L, limiter.acquireWaitMs())

        // Second call 100ms later must wait 400ms
        now += 100L
        assertEquals(400L, limiter.acquireWaitMs())

        // Third call after minInterval passes immediately
        now += 1_000L
        assertEquals(0L, limiter.acquireWaitMs())

        // Fourth call within the 60s window hits maxPerMinute=3 cap and must wait until oldest expires
        now += 1_000L
        val waitForWindow = limiter.acquireWaitMs()
        assertTrue("Expected rate-limit window wait > 50s, got $waitForWindow", waitForWindow > 50_000L)

        // After advancing past 60s from all prior calls, requests proceed immediately again
        now += 120_000L
        assertEquals(0L, limiter.acquireWaitMs())
    }

    @Test
    fun parsesPodcastIndexFeedsWithNestedCategoriesAndDeduplication() {
        val sampleJson = """
            {
              "status": "true",
              "feeds": [
                {
                  "id": 920666,
                  "title": "Practical AI &amp; ML",
                  "url": "https://changelog.com/practicalai/feed",
                  "link": "https://practicalai.fm",
                  "description": "<p>Making <b>AI</b> practical for engineers.</p>",
                  "author": "Changelog Media",
                  "artwork": "https://cdn.changelog.com/practicalai.jpg",
                  "image": "https://cdn.changelog.com/fallback.jpg",
                  "language": "en",
                  "categories": {"102": "Technology", "105": "Science"}
                },
                {
                  "id": 920667,
                  "title": "Duplicate Feed Should Be Dropped",
                  "url": "https://changelog.com/practicalai/feed",
                  "author": "Dup"
                },
                {
                  "id": 920668,
                  "title": "The Seen and the Unseen",
                  "url": "https://feeds.megaphone.fm/IVM6832953402",
                  "ownerName": "Amit Varma",
                  "image": "https://images.megaphone.fm/seenunseen.png",
                  "language": "en",
                  "categories": {"77": "Society"}
                }
              ],
              "count": 3
            }
        """.trimIndent()

        val parsed = PodcastIndexClient.parsePodcastIndexFeeds(sampleJson)
        assertEquals(2, parsed.size)

        val first = parsed[0]
        assertEquals(920666L, first.podcastIndexId)
        assertEquals("Practical AI & ML", first.title)
        assertEquals("https://changelog.com/practicalai/feed", first.feedUrl)
        assertEquals("https://cdn.changelog.com/practicalai.jpg", first.imageUrl)
        assertEquals("Making AI practical for engineers.", first.description)
        assertEquals("Technology", first.category)
        assertEquals("https://practicalai.fm", first.websiteUrl)
        assertEquals("podcastindex", first.source)

        val second = parsed[1]
        assertEquals("Amit Varma", second.author)
        assertEquals("https://images.megaphone.fm/seenunseen.png", second.imageUrl)
        assertEquals("Society", second.category)
    }

    @Test
    fun parsesPublicItunesSearchJsonForZeroAuthFallback() {
        val sampleJson = """
            {
              "resultCount": 2,
              "results": [
                {
                  "collectionName": "Echoes of India: A History Podcast",
                  "artistName": "Anirudh Kanisetti",
                  "feedUrl": "https://feeds.megaphone.fm/IVM8454642190",
                  "artworkUrl100": "https://is1.mzstatic.com/100x100.jpg",
                  "artworkUrl600": "https://is1.mzstatic.com/600x600.jpg",
                  "primaryGenreName": "History",
                  "collectionViewUrl": "https://podcasts.apple.com/podcast/id1476444606",
                  "genres": ["History", "Podcasts"]
                },
                {
                  "collectionName": "No Feed Url Should Skip",
                  "artistName": "Nobody"
                }
              ]
            }
        """.trimIndent()

        val parsed = PodcastIndexClient.parseItunesSearchJson(sampleJson)
        assertEquals(1, parsed.size)
        val item = parsed.single()
        assertEquals("Echoes of India: A History Podcast", item.title)
        assertEquals("Anirudh Kanisetti", item.author)
        assertEquals("https://feeds.megaphone.fm/IVM8454642190", item.feedUrl)
        assertEquals("https://is1.mzstatic.com/600x600.jpg", item.imageUrl)
        assertEquals("History", item.category)
        assertEquals("itunes-rss", item.source)
    }

    @Test
    fun curatedCatalogCoversAllRequestedCategoriesIncludingIndianPodcasts() {
        val labels = PodcastIndexClient.categories.map { it.label }.toSet()
        for (required in listOf("Trending", "Technology", "AI", "Science", "History", "News", "Business", "Stories", "Education", "Indian Podcasts")) {
            assertTrue("Missing category: $required", required in labels)
        }
        for (cat in listOf("Technology", "AI", "Science", "History", "News", "Business", "Stories", "Education", "Indian Podcasts")) {
            val matches = PodcastIndexClient.curatedCatalog.filter { it.category == cat }
            assertTrue("Expected at least 3 curated feeds in $cat, found ${matches.size}", matches.size >= 3)
        }
        val indianCount = PodcastIndexClient.curatedCatalog.count { it.category == "Indian Podcasts" }
        assertTrue("Expected rich Indian Podcasts lineup, found $indianCount", indianCount >= 5)
        for (item in PodcastIndexClient.curatedCatalog) {
            assertTrue("Non-HTTPS feed URL in curated catalog: ${item.feedUrl}", item.feedUrl.startsWith("https://"))
            assertTrue(item.title.isNotBlank())
        }
    }

    @Test
    fun recommendationsExcludeFollowedShowsAndRankTopicMatchesFirst() {
        val followed = listOf(
            PodcastShow(
                feedUrl = "https://changelog.com/practicalai/feed",
                title = "Practical AI",
                author = "Changelog Media",
                description = "Artificial intelligence, machine learning, deep learning and AI engineers.",
                category = "AI",
            ),
        )
        val recs = PodcastIndexClient.recommendForUser(followed, PodcastIndexClient.curatedCatalog, limit = 6)
        assertEquals(6, recs.size)
        assertFalse(recs.any { it.feedUrl == "https://changelog.com/practicalai/feed" })
        // Top recommendations should prioritize AI shows matching category & tokens
        assertEquals("AI", recs.first().category)
    }
}
