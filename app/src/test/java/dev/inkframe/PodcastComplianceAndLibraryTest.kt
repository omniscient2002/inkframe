package dev.inkframe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PodcastComplianceAndLibraryTest {
    @Test
    fun publisherDownloadPermissionRespectsStreamOnlyFormatsAndCacheControl() {
        // Standard publisher MP3/M4A enclosures allow offline caching
        assertTrue(PodcastEngine.isDownloadPermittedByPublisher("https://cdn.example.com/ep1.mp3", "audio/mpeg"))
        assertTrue(PodcastEngine.isDownloadPermittedByPublisher("https://cdn.example.com/ep2.m4a?token=123", "audio/mp4"))

        // HLS / DASH adaptive streams must be streamed only, never offline-downloaded
        assertFalse(PodcastEngine.isDownloadPermittedByPublisher("https://cdn.example.com/live/ep.m3u8", "audio/mpeg"))
        assertFalse(PodcastEngine.isDownloadPermittedByPublisher("https://cdn.example.com/ep.mpd", ""))
        assertFalse(PodcastEngine.isDownloadPermittedByPublisher("https://cdn.example.com/stream", "application/vnd.apple.mpegurl"))
        assertFalse(PodcastEngine.isDownloadPermittedByPublisher("https://cdn.example.com/stream", "application/dash+xml"))

        // Explicit HTTP Cache-Control: no-store must block offline download
        assertFalse(PodcastEngine.isDownloadPermittedByPublisher("https://cdn.example.com/ep.mp3", "audio/mpeg", cacheControlHeader = "private, no-store"))

        // Explicit publisher copyright restriction must block offline download
        assertFalse(PodcastEngine.isDownloadPermittedByPublisher("https://cdn.example.com/ep.mp3", "audio/mpeg", copyrightNotice = "© 2026 Publisher - Streaming Only"))
        assertFalse(PodcastEngine.isDownloadPermittedByPublisher("https://cdn.example.com/ep.mp3", "audio/mpeg", copyrightNotice = "Licensed for online playback, no offline download permitted."))
    }

    @Test
    fun rssParserExtractsCopyrightWebsiteCategoryEpisodeArtworkAndPubEpoch() {
        val rss = """
            <?xml version="1.0" encoding="UTF-8"?>
            <rss version="2.0" xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd">
              <channel>
                <title>Quantum Frontiers</title>
                <link>https://quantumfrontiers.example.org</link>
                <language>en-us</language>
                <copyright>© 2026 Quantum Frontiers Media</copyright>
                <itunes:category text="Science &amp; Medicine"/>
                <itunes:author>Dr. Maya Rao</itunes:author>
                <itunes:image href="https://cdn.example.org/show-art.jpg"/>
                <item>
                  <title>Ep 10: Entanglement</title>
                  <guid>qf-10</guid>
                  <pubDate>Tue, 10 Dec 2026 08:00:00 +0000</pubDate>
                  <itunes:image href="https://cdn.example.org/ep10-art.jpg"/>
                  <enclosure url="https://audio.example.org/ep10.mp3" type="audio/mpeg" length="41943040"/>
                </item>
                <item>
                  <title>Ep 11: Live Stream Special</title>
                  <guid>qf-11</guid>
                  <pubDate>2026-12-12T10:30:00Z</pubDate>
                  <enclosure url="https://audio.example.org/ep11.m3u8" type="application/vnd.apple.mpegurl" length="0"/>
                </item>
              </channel>
            </rss>
        """.trimIndent()

        val show = PodcastEngine.parseFeedXml(rss, "https://quantumfrontiers.example.org/rss.xml")
        assertEquals("https://quantumfrontiers.example.org", show.websiteUrl)
        assertEquals("en-us", show.language)
        assertEquals("© 2026 Quantum Frontiers Media", show.copyright)
        assertEquals("Science & Medicine", show.category)
        assertTrue(show.downloadsPermitted)
        assertEquals(2, show.episodes.size)

        val ep10 = show.episodes[0]
        assertEquals("https://cdn.example.org/ep10-art.jpg", ep10.imageUrl)
        assertEquals("audio/mpeg", ep10.audioMimeType)
        assertEquals(41943040L, ep10.audioSizeBytes)
        assertTrue("Expected positive epoch timestamp for RFC-1123 pubDate", ep10.pubEpochMs > 1_700_000_000_000L)
        assertTrue(ep10.downloadPermitted)

        val ep11 = show.episodes[1]
        assertEquals("https://cdn.example.org/show-art.jpg", ep11.imageUrl)
        assertTrue("Expected positive epoch timestamp for ISO-8601 pubDate", ep11.pubEpochMs > ep10.pubEpochMs)
        assertFalse("HLS episode must be marked stream-only", ep11.downloadPermitted)
    }

    @Test
    fun cacheTtlStalenessPlaylistReorderAndDiscoveryRoundTrip() {
        assertTrue(PodcastLibraryLogic.isCacheValid(cachedAtMs = 1_000_000L, ttlMs = 60_000L, nowMs = 1_030_000L))
        assertFalse(PodcastLibraryLogic.isCacheValid(cachedAtMs = 1_000_000L, ttlMs = 60_000L, nowMs = 1_061_000L))
        assertFalse(PodcastLibraryLogic.isCacheValid(cachedAtMs = 0L, ttlMs = 60_000L, nowMs = 1_000L))

        assertTrue(PodcastLibraryLogic.isFeedStale(lastRefreshedMs = 0L, nowMs = 10_000L))
        assertFalse(PodcastLibraryLogic.isFeedStale(lastRefreshedMs = 1_000_000L, staleIntervalMs = 1_800_000L, nowMs = 1_500_000L))
        assertTrue(PodcastLibraryLogic.isFeedStale(lastRefreshedMs = 1_000_000L, staleIntervalMs = 1_800_000L, nowMs = 2_900_000L))

        val reordered = PodcastLibraryLogic.reorderPlaylist(listOf("ep-1", "ep-2", "ep-3", "ep-4"), fromIndex = 3, toIndex = 1)
        assertEquals(listOf("ep-1", "ep-4", "ep-2", "ep-3"), reordered)

        val original = listOf(
            DiscoveredPodcast(
                feedUrl = "https://feeds.megaphone.fm/IVM6832953402",
                title = "The Seen and the Unseen",
                author = "Amit Varma",
                description = "Ideas, \"policy\" & culture.",
                imageUrl = "https://img.example.com/seen.jpg",
                category = "Indian Podcasts",
                language = "en",
                podcastIndexId = 4242L,
                websiteUrl = "https://seenunseen.in",
                source = "podcastindex",
            ),
        )
        val encoded = PodcastLibraryLogic.encodeDiscoveryList(original)
        val decoded = PodcastLibraryLogic.decodeDiscoveryList(encoded)
        assertEquals(original, decoded)
    }
}
