package dev.inkframe

import java.io.File
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import java.util.zip.Deflater

internal object ComicPackage {
    const val MAX_PAGES = 20_000

    fun pack(destination: File, names: List<String>, open: (Int) -> InputStream) {
        pack(destination, names.asSequence().mapIndexed { index, name -> name to { open(index) } })
    }

    fun pack(destination: File, pages: Sequence<Pair<String, () -> InputStream>>) {
        var pageCount = 0
        var totalBytes = 0L
        val buffer = ByteArray(64 * 1024)
        ZipOutputStream(destination.outputStream().buffered()).use { archive ->
            // The images are already compressed. Keep the original bytes and avoid re-compression.
            archive.setLevel(Deflater.NO_COMPRESSION)
            for ((name, open) in pages) {
                require(++pageCount <= MAX_PAGES) { "A comic can contain up to $MAX_PAGES pages." }
                require(Comic.acceptsPage(name)) { "This comic contains an unsupported page." }
                archive.putNextEntry(ZipEntry(name))
                var pageBytes = 0L
                open().use { source ->
                    while (true) {
                        if (Thread.currentThread().isInterrupted) throw InterruptedException()
                        val count = source.read(buffer)
                        if (count < 0) break
                        totalBytes += count
                        pageBytes += count
                        require(pageBytes <= Comic.MAX_PAGE_BYTES && totalBytes <= Comic.MAX_COMIC_BYTES) {
                            "A page or the comic exceeds the import size limit."
                        }
                        archive.write(buffer, 0, count)
                    }
                }
                require(pageBytes > 0) { "A comic page is empty." }
                archive.closeEntry()
            }
            require(pageCount > 0) { "No supported comic images were found." }
        }
    }
}
