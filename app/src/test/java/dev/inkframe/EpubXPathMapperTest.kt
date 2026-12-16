package dev.inkframe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EpubXPathMapperTest {
    @Test
    fun buildsExactParagraphXPathForNestedSectionEpub() {
        val html = """
            <section class="chapter">
              <h1>Chapter VII</h1>
              <p>There was a table set out under a tree.</p>
              <p>The March Hare and the Hatter were having tea at it.</p>
              <p>A Dormouse was sitting between them, fast asleep.</p>
              <p>The table was a large one.</p>
            </section>
        """.trimIndent()

        val paths = EpubXPathMapper.extractParagraphXPaths(6, html)
        assertEquals(4, paths.size)
        assertEquals("/body/DocFragment[7]/body/section[1]/p[1].0", paths[0])
        assertEquals("/body/DocFragment[7]/body/section[1]/p[3].0", paths[2])

        val midPath = EpubXPathMapper.toKoReaderXPath(6, 0.55f, html)
        assertEquals("/body/DocFragment[7]/body/section[1]/p[3].0", midPath)
    }

    @Test
    fun parsesKoReaderXPathAndPdfPageExactly() {
        val parsedEpub = EpubXPathMapper.parseLocator(
            locator = "/body/DocFragment[7]/body/section[1]/p[10].0",
            percentage = 0.48,
            isEpub = true,
            totalChaptersOrPages = 15,
            chapterParagraphCount = { 20 },
        )
        assertEquals(6, parsedEpub.chapterOrPage)
        assertEquals(10, parsedEpub.paragraphIndex)
        assertTrue(parsedEpub.chapterFraction in 0.40f..0.50f)

        val parsedPdf = EpubXPathMapper.parseLocator(
            locator = "42",
            percentage = 0.42,
            isEpub = false,
            totalChaptersOrPages = 100,
        )
        assertEquals(41, parsedPdf.chapterOrPage)
    }
}
