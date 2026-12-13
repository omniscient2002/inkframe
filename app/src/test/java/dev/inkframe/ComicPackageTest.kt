package dev.inkframe

import java.io.File
import java.util.zip.ZipFile
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertNull
import org.junit.Test

class ComicPackageTest {
    @Test
    fun acceptsRelativePagesAndExcludesUnsafeOrHiddenPaths() {
        assertEquals("Chapter 2/10.png", ComicArchive.pagePath("./Chapter 2/10.png"))
        assertEquals("Chapter 2/10.png", ComicArchive.pagePath("Chapter 2\\10.png"))
        for (name in listOf("/outside.png", "../outside.png", "C:/outside.png", "./.hidden/page.png", "notes.txt")) {
            assertNull(name, ComicArchive.pagePath(name))
        }
    }

    @Test
    fun retainsOriginalPageBytesAndNaturallyOrdersNestedPages() {
        val target = File.createTempFile("comic-folder", ".cbz")
        try {
            val names = listOf("Chapter 10/01.webp", "Chapter 2/10.png", "Chapter 2/2.JPG")
            val payloads = names.map { it.encodeToByteArray() }
            ComicPackage.pack(target, names) { payloads[it].inputStream() }
            ZipFile(target).use { archive ->
                assertEquals(3, archive.size())
                names.forEachIndexed { index, name ->
                    assertArrayEquals(payloads[index], archive.getInputStream(archive.getEntry(name)).readBytes())
                }
                assertEquals(listOf(names[2], names[1], names[0]), names.sortedWith(Comic.pageOrder))
            }
        } finally {
            target.delete()
        }
    }

    @Test
    fun rejectsEmptyPage() {
        val target = File.createTempFile("comic-folder", ".cbz")
        try {
            assertThrows(IllegalArgumentException::class.java) {
                ComicPackage.pack(target, listOf("01.png")) { byteArrayOf().inputStream() }
            }
        } finally {
            target.delete()
        }
    }
}
