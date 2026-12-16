package dev.inkframe

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AudioChaptersTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun readsNeroChapterNamesAndConvertsTimeUnits() {
        val chunks = bytes {
            writeInt(0x01000000)
            writeInt(0)
            writeByte(2)
            writeLong(0)
            writeByte(5)
            writeBytes("Intro")
            writeLong(55_000_000)
            writeByte(4)
            writeBytes("Next")
        }
        val file = folder.newFile("chapters.m4b")
        file.writeBytes(box("moov", box("udta", box("chpl", chunks))))
        assertEquals(listOf(AudioChapter(0, "Intro"), AudioChapter(5500, "Next")), AudioChapters.read(file))
    }

    @Test
    fun readsId3ChapterTitleAndMillisecondStart() {
        val title = frame("TIT2", byteArrayOf(3) + "Chapter one".toByteArray())
        val chapter = frame("CHAP", bytes {
            writeBytes("ch1")
            writeByte(0)
            writeInt(2100)
            writeInt(3500)
            writeInt(-1)
            writeInt(-1)
            write(title)
        })
        require(chapter.size < 128)
        val file = folder.newFile("chapters.mp3")
        file.writeBytes("ID3".toByteArray() + byteArrayOf(3, 0, 0, 0, 0, 0, chapter.size.toByte()) + chapter)
        assertEquals(listOf(AudioChapter(2100, "Chapter one")), AudioChapters.read(file))
    }

    @Test
    fun rejectsTruncatedOrOutOfRangeChapters() {
        val file = folder.newFile("bad.m4b")
        file.writeBytes(box("moov", box("udta", box("chpl", byteArrayOf(0, 0, 0, 0, 1, 1)))))
        assertTrue(AudioChapters.read(file).isEmpty())
        val valid = AudioChapters.inRange(listOf(AudioChapter(400, "Intro"), AudioChapter(2000, "Invalid")), 2000)
        assertEquals(listOf(AudioChapter(0, "Beginning"), AudioChapter(400, "Intro")), valid)
        assertEquals(0, AudioChapters.currentIndex(valid, 399))
        assertEquals(1, AudioChapters.currentIndex(valid, 400))
    }

    @Test
    fun endOfChapterUsesNextChapterOrEndOfBook() {
        val chapters = listOf(AudioChapter(0, "Opening"), AudioChapter(5000, "Second"))
        assertEquals(5000, AudioChapters.endOfCurrent(chapters, 4999, 10000))
        assertEquals(10000, AudioChapters.endOfCurrent(chapters, 5000, 10000))
        assertNull(AudioChapters.endOfCurrent(chapters, 10000, 10000))
        assertNull(AudioChapters.endOfCurrent(emptyList(), 0, 10000))
    }

    private fun box(type: String, content: ByteArray) = bytes {
        writeInt(content.size + 8)
        writeBytes(type)
        write(content)
    }

    private fun frame(id: String, content: ByteArray) = bytes {
        writeBytes(id)
        writeInt(content.size)
        writeShort(0)
        write(content)
    }

    private fun bytes(write: DataOutputStream.() -> Unit): ByteArray =
        ByteArrayOutputStream().also { target -> DataOutputStream(target).use(write) }.toByteArray()
}
