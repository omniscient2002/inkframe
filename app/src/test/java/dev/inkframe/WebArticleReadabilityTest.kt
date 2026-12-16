package dev.inkframe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipFile

class WebArticleReadabilityTest {
    @Test
    fun extractsFirstValidUrlFromShareSheetText() {
        assertEquals(
            "https://paulgraham.com/superlinear.html",
            WebArticleImporter.extractFirstUrl("Check out this essay! https://paulgraham.com/superlinear.html."),
        )
        assertNull(WebArticleImporter.extractFirstUrl("Just plain text without any link"))
    }

    @Test
    fun isolatesArticleProseStripsBoilerplateAndPreservesStructure() {
        val html = """
            <html>
              <head>
                <title>Designing Calm Readers — Editorial Weekly</title>
                <meta property="og:site_name" content="Editorial Weekly"/>
                <meta name="author" content="Clara Vance"/>
                <meta property="article:published_time" content="2026-12-01T10:00:00Z"/>
              </head>
              <body>
                <nav><p>Home About Subscribe Sign In</p></nav>
                <div class="cookie-banner"><p>Accept all cookies now!</p></div>
                <article>
                  <h1>Designing Calm Readers</h1>
                  <p>Great reading apps stay out of the way &mdash; letting <em>prose</em> breathe with <strong>crisp</strong> typography.</p>
                  <h2>Offline First</h2>
                  <blockquote>A saved essay should still open on a flight.</blockquote>
                  <ul><li>Zero trackers</li><li>Portable EPUB3&#8217;s</li></ul>
                </article>
                <aside><p>Sponsored sidebar promotion</p></aside>
                <footer><p>Copyright 2026</p></footer>
              </body>
            </html>
        """.trimIndent()

        val article = WebArticleImporter.extractReadableArticle(
            html = html,
            sourceUrl = "https://editorial.example/calm-readers",
            capturedDate = "2026-12-15",
        )
        assertEquals("Designing Calm Readers", article.title)
        assertEquals("Clara Vance", article.author)
        assertEquals("Editorial Weekly", article.siteName)
        assertEquals("2026-12-01", article.publishedDate)
        assertTrue(article.bodyXhtml.contains("Editorial Weekly · By Clara Vance · Published 2026-12-01 · Saved 2026-12-15"))
        assertTrue(article.bodyXhtml.contains("<h2>Offline First</h2>"))
        assertTrue(article.bodyXhtml.contains("<blockquote><p>A saved essay should still open on a flight.</p></blockquote>"))
        assertTrue(article.bodyXhtml.contains("<em>prose</em>"))
        assertTrue(article.bodyXhtml.contains("<strong>crisp</strong>"))
        assertTrue(article.bodyXhtml.contains("EPUB3’s"))
        assertFalse(article.bodyXhtml.contains("Accept all cookies"))
        assertFalse(article.bodyXhtml.contains("Sponsored sidebar"))
    }

    @Test
    fun generatesMultiChapterEpubWithNavTocFromMarkdown() {
        val md = """
            # Field Manual
            
            ## Part One
            
            Welcome to **Inkframe**.
            
            - First item
            - Second item
            
            ## Part Two
            
            > A memorable quote.
        """.trimIndent()

        val src = File.createTempFile("multi-md-", ".md")
        val dst = File.createTempFile("multi-out-", ".epub")
        try {
            src.writeText(md)
            BookFormatConverter.toEpub(src, "md", "manual.md", dst)
            ZipFile(dst).use { zip ->
                assertTrue(zip.getEntry("OEBPS/nav.xhtml") != null)
                assertTrue(zip.getEntry("OEBPS/chapter1.xhtml") != null)
                assertTrue(zip.getEntry("OEBPS/chapter2.xhtml") != null)
                val nav = zip.getInputStream(zip.getEntry("OEBPS/nav.xhtml")).bufferedReader().readText()
                assertTrue(nav.contains("Part One"))
                assertTrue(nav.contains("Part Two"))
            }
        } finally {
            src.delete()
            dst.delete()
        }
    }
}
