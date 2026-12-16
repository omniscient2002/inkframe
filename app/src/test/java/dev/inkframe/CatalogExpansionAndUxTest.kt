package dev.inkframe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogExpansionAndUxTest {
    @Test fun everyCuratedPodcastHasFastHttpsArtworkAndValidFeed() {
        val shows = PodcastIndexClient.curatedCatalog
        assertTrue("Expected >= 45 curated shows, got ${shows.size}", shows.size >= 45)
        val indianShows = shows.filter { it.category.equals("Indian Podcasts", ignoreCase = true) }
        assertTrue("Expected >= 8 Indian shows, got ${indianShows.size}", indianShows.size >= 8)
        for (show in shows) {
            assertTrue("Missing HTTPS artwork for ${show.title}", show.imageUrl.startsWith("https://"))
            assertTrue("Missing HTTPS feed for ${show.title}", show.feedUrl.startsWith("https://"))
        }
    }

    @Test fun podcastArtworkOptimizerShrinksAppleCdnAndUpgradesHttp() {
        val raw = "http://is1-ssl.mzstatic.com/image/thumb/Podcasts211/v4/aa/bb/cc/mza_123.jpg/600x600bb.jpg"
        assertEquals(
            "https://is1-ssl.mzstatic.com/image/thumb/Podcasts211/v4/aa/bb/cc/mza_123.jpg/300x300bb.jpg",
            optimizePodcastArtworkUrl(raw),
        )
        val huge = "https://is1-ssl.mzstatic.com/image/thumb/mza_999.png/1400x1400bb.png"
        assertEquals(
            "https://is1-ssl.mzstatic.com/image/thumb/mza_999.png/300x300bb.png",
            optimizePodcastArtworkUrl(huge),
        )
    }

    @Test fun curatedRadioCatalogIncludesIndiaAndFiltersUnplayableHls() {
        val stations = RadioEngine.curatedStations
        assertTrue("Expected >= 35 curated stations, got ${stations.size}", stations.size >= 35)
        val india = stations.filter { it.genre == "India" }
        assertTrue("Expected >= 8 Indian stations, got ${india.size}", india.size >= 8)
        for (st in stations) {
            assertTrue("Station ${st.name} must use HTTPS", st.streamUrl.startsWith("https://"))
            assertTrue("Station ${st.name} must not be HLS .m3u8", !st.streamUrl.contains(".m3u8", ignoreCase = true))
            assertTrue("Station ${st.name} should have a tagline", st.tagline.isNotBlank())
        }

        val sampleJson = """
            [
              {"name":"Live India MP3","url_resolved":"https://example.in/stream.mp3","countrycode":"IN","bitrate":"128","tags":"indian,chill","favicon":"http://example.in/logo.png","hls":"0"},
              {"name":"Broken HLS","url_resolved":"https://example.in/live.m3u8","countrycode":"IN","bitrate":"64","tags":"indian","hls":"1"}
            ]
        """.trimIndent()
        val parsed = RadioEngine.parseRadioBrowserJson(sampleJson)
        assertEquals(1, parsed.size)
        assertEquals("Live India MP3", parsed[0].name)
        assertEquals("https://example.in/logo.png", parsed[0].imageUrl)
        assertEquals("indian · chill", parsed[0].tagline)
    }

    @Test fun expandedFeedsCatalogHasOverThirtyFiveUniqueHttpsSources() {
        val presets = DailyReadingEngine.allKnownPresets
        assertTrue("Expected >= 35 verified feed presets, got ${presets.size}", presets.size >= 35)
        val uniqueUrls = presets.map { DailyReadingEngine.canonicalUrl(it.feedUrl) }.toSet()
        assertEquals("Feed presets must not contain duplicate URLs", presets.size, uniqueUrls.size)
        for (pillar in FeedPillar.corePillars) {
            assertTrue("Expected >= 5 feeds in $pillar", presets.count { it.pillar == pillar } >= 5)
        }
    }
}
