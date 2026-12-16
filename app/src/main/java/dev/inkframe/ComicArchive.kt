package dev.inkframe

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import me.zhanghai.android.libarchive.Archive
import me.zhanghai.android.libarchive.ArchiveEntry
import me.zhanghai.android.libarchive.ArchiveException

internal object ComicArchive {
    val extensions = setOf("cbr", "rar", "cb7", "7z", "cbt", "tar")

    fun normalize(source: File, extension: String, destination: File) {
        val archive = Archive.readNew()
        try {
            when (extension) {
                "cbr", "rar" -> {
                    Archive.readSupportFormatRar(archive)
                    Archive.readSupportFormatRar5(archive)
                }
                "cbt", "tar" -> Archive.readSupportFormatTar(archive)
                else -> Archive.readSupportFormat7zip(archive)
            }
            Archive.readOpenFileName(archive, source.absolutePath.encodeToByteArray(), 64L * 1024)
            ComicPackage.pack(destination, pages(archive))
        } catch (failure: ArchiveException) {
            throw IOException("This archive is damaged, protected, or uses an unsupported compression method.", failure)
        } finally {
            runCatching { Archive.readFree(archive) }
        }
    }

    private fun pages(archive: Long): Sequence<Pair<String, () -> InputStream>> = sequence {
        var count = 0
        while (true) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            val entry = Archive.readNextHeader(archive)
            if (entry == 0L) break
            require(++count <= 30_000) { "This archive contains too many entries." }
            if (ArchiveEntry.filetype(entry) != ArchiveEntry.AE_IFREG) continue
            val name = (ArchiveEntry.pathnameUtf8(entry)
                ?: ArchiveEntry.pathname(entry)?.decodeToString()
                ?: continue)
            val path = pagePath(name) ?: continue
            require(!ArchiveEntry.isEncrypted(entry)) { "This comic has password-protected pages." }
            if (ArchiveEntry.sizeIsSet(entry)) {
                require(ArchiveEntry.size(entry) in 1..Comic.MAX_PAGE_BYTES) { "This page exceeds the encoded image limit or is empty." }
            }
            yield(path to { EntryStream(archive) })
        }
    }

    internal fun pagePath(name: String): String? {
        val path = name.replace('\\', '/').removePrefix("./")
        return path.takeIf {
            it.length in 1..4096 && ':' !in it && '\u0000' !in it &&
                it.split('/').none(String::isEmpty) && Comic.acceptsPage(it)
        }
    }

    // ComicPackage consumes each page before the next header is read.
    private class EntryStream(private val archive: Long) : InputStream() {
        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) == -1) -1 else one[0].toInt() and 0xff
        }

        override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
            if (length == 0) return 0
            val buffer = ByteBuffer.wrap(bytes, offset, length)
            Archive.readData(archive, buffer)
            return (buffer.position() - offset).takeIf { it > 0 } ?: -1
        }
    }
}


internal fun isComicExtension(extension: String): Boolean =
    extension in ComicArchive.extensions || extension in setOf("cbz", "zip", "pdf", "jpg", "jpeg", "png", "webp", "gif", "bmp")
