package dev.inkframe

import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest

/**
 * Computes KOReader-compatible partial MD5 document fingerprints so sideloaded
 * EPUB/PDF/CBZ files on Kobo, Kindle, PocketBook, Boox, and InkFrame map to the
 * exact same document ID without ever uploading book files.
 */
internal object DocumentFingerprint {
    private const val STEP = 1024L
    private const val SIZE = 1024

    fun partialMd5(file: File): String {
        val digest = MessageDigest.getInstance("MD5")
        val buffer = ByteArray(SIZE)
        RandomAccessFile(file, "r").use { raf ->
            val len = raf.length()
            for (i in -1..10) {
                val offset = if (i < 0) 0L else STEP shl (2 * i)
                if (offset >= len) break
                raf.seek(offset)
                val read = raf.read(buffer, 0, SIZE)
                if (read > 0) digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
