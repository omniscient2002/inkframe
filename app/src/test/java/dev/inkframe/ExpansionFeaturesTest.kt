package dev.inkframe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExpansionFeaturesTest {
    @Test
    fun chunksLongBookTextCleanlyForReadAloudTts() {
        val text = (1..200).joinToString(" ") { "Sentence number $it is crisp and clear." }
        val chunks = BookReadAloud.chunkText(text, 1000)
        assertTrue("Expected multiple chunks", chunks.size >= 4)
        assertTrue(chunks.all { it.length <= 1000 })
    }

    @Test
    fun extractsReadableTitleFromWebArticleHtml() {
        val html = "<html><head><title>The Future of E-Ink Readers — Blog</title></head><body><p>Hello</p></body></html>"
        assertEquals("The Future of E-Ink Readers — Blog", WebArticleImporter.extractTitle(html, "https://example.com/eink"))
    }

    @Test
    fun parsesStremioStyleAddonManifest() {
        val manifest = """{"id":"org.kavita.opds","name":"My Kavita Server","category":"Comics","description":"Home manga server"}"""
        val addon = InkFrameAddons.parseManifestJson(manifest, "https://home.example.com/manifest.json")
        assertEquals("org.kavita.opds", addon.id)
        assertEquals("My Kavita Server", addon.name)
        assertTrue(addon.enabled)
    }

    @Test
    fun formatsRawVideoFilenamesIntoNetflixTitles() {
        assertEquals("Dune Part Two (2024)", VideoCinemaTools.prettyMediaTitle("Dune.Part.Two.2024.1080p.BluRay.x265.mkv"))
        assertEquals("Attack on Titan · S01E03", VideoCinemaTools.prettyMediaTitle("Attack.on.Titan.S01E03.WEB-DL.mp4"))
        assertEquals("InkFrame Demo Clip", VideoCinemaTools.prettyMediaTitle("InkFrame_Demo_Clip.mp4"))
    }
}
