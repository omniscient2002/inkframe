package dev.inkframe

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipFile

class BookFormatConverterTest {
    @Test
    fun convertsAllSupportedBookFormatsToValidEpub() {
        val samples = mapOf(
            "txt" to "Chapter One\n\nIt was a bright cold day in April.",
            "md" to "# InkFrame Guide\n\n## Reading\n\nEnjoy crisp typography.",
            "html" to "<html><head><title>Web Story</title></head><body><h1>Hello</h1><p>World!</p></body></html>",
            "fb2" to "<FictionBook><description><title-info><book-title>Starship Log</book-title></title-info></description><body><section><title><p>Entry 1</p></title><p>All systems nominal.</p></section></body></FictionBook>",
            "rtf" to "{\\rtf1\\ansi Hello InkFrame!\\par Second paragraph.}",
        )
        for ((ext, content) in samples) {
            val src = File.createTempFile("book-test-", ".$ext")
            val dst = File.createTempFile("book-out-", ".epub")
            try {
                src.writeText(content)
                BookFormatConverter.toEpub(src, ext, "Sample.$ext", dst)
                ZipFile(dst).use { zip ->
                    assertTrue("$ext missing mimetype", zip.getEntry("mimetype") != null)
                    assertTrue("$ext missing container.xml", zip.getEntry("META-INF/container.xml") != null)
                    assertTrue("$ext missing content.opf", zip.getEntry("OEBPS/content.opf") != null)
                    assertTrue("$ext missing chapter1.xhtml", zip.getEntry("OEBPS/chapter1.xhtml") != null)
                }
            } finally {
                src.delete()
                dst.delete()
            }
        }
    }
}
