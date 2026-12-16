package dev.inkframe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import java.io.File

class DocumentFingerprintTest {
    @Test
    fun partialMd5IsDeterministicAndMatchesSameContentAcrossFilenames() {
        val a = File.createTempFile("kobo-book-", ".epub")
        val b = File.createTempFile("pixel-book-", ".epub")
        val c = File.createTempFile("other-book-", ".epub")
        try {
            val payload = ByteArray(25_000) { ((it * 31) % 251).toByte() }
            a.writeBytes(payload)
            b.writeBytes(payload)
            val modified = payload.copyOf().also { it[4096] = (it[4096].toInt() xor 0x55).toByte() }
            c.writeBytes(modified)

            val hashA = DocumentFingerprint.partialMd5(a)
            val hashB = DocumentFingerprint.partialMd5(b)
            val hashC = DocumentFingerprint.partialMd5(c)

            assertEquals(32, hashA.length)
            assertEquals(hashA, hashB)
            assertNotEquals(hashA, hashC)
        } finally {
            a.delete()
            b.delete()
            c.delete()
        }
    }
}
