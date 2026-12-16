package dev.inkframe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PodcastEngineTest {
    @Test
    fun parsesRssWithPodcasting2ChaptersTranscriptAndDuration() {
        val rss = """
            <?xml version="1.0" encoding="UTF-8"?>
            <rss version="2.0" xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd"
                 xmlns:psc="http://podlove.org/simple-chapters"
                 xmlns:podcast="https://podcastindex.org/namespace/1.0">
              <channel>
                <title><![CDATA[Design &amp; Systems]]></title>
                <itunes:author>Jane Doe</itunes:author>
                <description>Stories about everyday architecture.</description>
                <itunes:image href="https://cdn.example.com/cover.jpg"/>
                <item>
                  <title>Ep 1: Typography in Motion</title>
                  <guid isPermaLink="false">ep-guid-001</guid>
                  <pubDate>Tue, 10 Dec 2026 08:00:00 +0000</pubDate>
                  <itunes:duration>01:05:30</itunes:duration>
                  <enclosure url="https://audio.example.com/ep1.mp3?token=abc" type="audio/mpeg" length="52428800"/>
                  <description>&lt;p&gt;Exploring &amp;ldquo;editorial&amp;rdquo; grids.&lt;/p&gt;</description>
                  <podcast:transcript url="https://audio.example.com/ep1.vtt" type="text/vtt"/>
                  <psc:chapters version="1.2">
                    <psc:chapter start="00:00:00.000" title="Intro"/>
                    <psc:chapter start="00:12:30.500" title="Swiss Grids"/>
                  </psc:chapters>
                </item>
              </channel>
            </rss>
        """.trimIndent()

        val show = PodcastEngine.parseFeedXml(rss, "https://example.com/feed.xml", refreshedAtMs = 1000L)
        assertEquals("Design & Systems", show.title)
        assertEquals("Jane Doe", show.author)
        assertEquals("https://cdn.example.com/cover.jpg", show.imageUrl)
        assertEquals(1, show.episodes.size)

        val ep = show.episodes.single()
        assertEquals("Ep 1: Typography in Motion", ep.title)
        assertEquals(3930, ep.durationSeconds)
        assertEquals("10 Dec 2026", ep.pubDate)
        assertEquals("https://audio.example.com/ep1.vtt", ep.transcriptUrl)
        assertEquals(2, ep.chapters.size)
        assertEquals(750_500L, ep.chapters[1].startMs)
        assertEquals("Swiss Grids", ep.chapters[1].title)
    }

    @Test
    fun keepsStableEpisodeIdWhenAdEnclosureQueryChangesAndDeduplicatesRefresh() {
        val id1 = PodcastEngine.stableEpisodeId("https://ex.com/rss", "guid-42", "https://cdn.ex/a.mp3?ad=1", "Ep 42")
        val id2 = PodcastEngine.stableEpisodeId("https://ex.com/rss", "guid-42", "https://cdn.ex/a.mp3?ad=999", "Ep 42")
        assertEquals(id1, id2)

        val noGuid1 = PodcastEngine.stableEpisodeId("https://ex.com/rss", null, "https://cdn.ex/a.mp3?token=1", "Ep 42")
        val noGuid2 = PodcastEngine.stableEpisodeId("https://ex.com/rss", null, "https://cdn.ex/a.mp3?token=2", "Ep 42")
        assertEquals(noGuid1, noGuid2)

        val older = PodcastEpisode("ep-old", "https://ex.com/rss", "Show", "Old Ep", "https://cdn.ex/old.mp3")
        val sharedOld = PodcastEpisode("ep-1", "https://ex.com/rss", "Show", "Ep 1", "https://cdn.ex/1.mp3?v=1")
        val sharedNew = PodcastEpisode("ep-1", "https://ex.com/rss", "Show", "Ep 1", "https://cdn.ex/1.mp3?v=2")
        val newest = PodcastEpisode("ep-2", "https://ex.com/rss", "Show", "Ep 2", "https://cdn.ex/2.mp3")

        val merged = PodcastEngine.mergeShowRefresh(
            PodcastShow("https://ex.com/rss", "Show", episodes = listOf(sharedOld, older)),
            PodcastShow("https://ex.com/rss", "Show", episodes = listOf(newest, sharedNew)),
        )
        assertEquals(listOf("ep-2", "ep-1", "ep-old"), merged.episodes.map(PodcastEpisode::id))
        assertEquals("https://cdn.ex/1.mp3?v=2", merged.episodes[1].audioUrl)
    }

    @Test
    fun roundTripsOpmlImportAndExport() {
        val shows = listOf(
            PodcastShow("https://feeds.simplecast.com/BqbsxVfO", "99% Invisible"),
            PodcastShow("https://changelog.com/podcast/feed", "The Changelog & Friends"),
        )
        val opml = PodcastEngine.exportOpml(shows)
        val parsed = PodcastEngine.parseOpml(opml)
        assertEquals(2, parsed.size)
        assertEquals("99% Invisible" to "https://feeds.simplecast.com/BqbsxVfO", parsed[0])
        assertEquals("The Changelog & Friends" to "https://changelog.com/podcast/feed", parsed[1])
    }

    @Test
    fun extractsShowNoteChapterTimestamps() {
        val notes = """
            Episode outline:
            00:00 Welcome and news
            04:15 - Building offline readers
            1:02:10 Q&A with listeners
        """.trimIndent()
        val chapters = PodcastEngine.parseShowNoteTimestamps(notes)
        assertEquals(3, chapters.size)
        assertEquals(0L, chapters[0].startMs)
        assertEquals(255_000L, chapters[1].startMs)
        assertTrue(chapters[1].title.contains("Building offline readers"))
        assertEquals(3_730_000L, chapters[2].startMs)
    }
}
