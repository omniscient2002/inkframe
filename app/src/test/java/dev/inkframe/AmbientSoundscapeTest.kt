package dev.inkframe

import java.io.File
import java.nio.charset.StandardCharsets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AmbientSoundscapeTest {
    @Test fun twelveUniquePresetsEachBackedByValidAndroidPlayableRecording() {
        assertEquals(12, SoundscapePreset.entries.size)
        assertEquals(12, SoundscapePreset.entries.map { it.asset }.toSet().size)
        val dir = File("src/main/assets/ambience")
        val credits = File(dir, "CREDITS.txt").readText()
        for (p in SoundscapePreset.entries) {
            val f = File(dir, p.asset)
            assertTrue("Missing asset ${p.asset}", f.isFile && f.length() > 100_000L)
            assertTrue("Missing credit for ${p.asset}", credits.contains(p.asset))
            val head = f.inputStream().use { ins -> ByteArray(128).also { ins.read(it) } }
            if (p.asset.endsWith(".ogg")) {
                val ascii = String(head, StandardCharsets.US_ASCII)
                assertTrue("${p.asset} must be standard Ogg Vorbis", ascii.startsWith("OggS") && ascii.contains("vorbis"))
                assertFalse("${p.asset} must NOT be Ogg Skeleton (fishead) which Android cannot decode", ascii.contains("fishead"))
            } else if (p.asset.endsWith(".mp3")) {
                val isId3 = head[0] == 'I'.code.toByte() && head[1] == 'D'.code.toByte() && head[2] == '3'.code.toByte()
                val isMpegSync = head[0] == 0xFF.toByte() && (head[1].toInt() and 0xE0) == 0xE0
                assertTrue("${p.asset} must be a valid MP3", isId3 || isMpegSync)
            }
        }
    }

    @Test fun creditsOnlyListOpenLicenses() {
        val lines = File("src/main/assets/ambience/CREDITS.txt").readLines()
            .filter { it.contains(".ogg") || it.contains(".mp3") }
        assertEquals(12, lines.size)
        for (l in lines) assertTrue(l, l.contains("CC0") || l.contains("Public Domain"))
    }
}
