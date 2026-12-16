package dev.inkframe

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets

internal data class AudioChapter(val startMs: Int, val title: String)

internal object AudioChapters {
    private const val MAX_CHAPTERS = 3000
    private const val MAX_BOXES = 20_000
    private const val MAX_TAG_BYTES = 8 * 1024 * 1024

    fun read(file: File): List<AudioChapter> = runCatching {
        RandomAccessFile(file, "r").use { input ->
            when (file.extension.lowercase()) {
                "m4a", "m4b" -> mp4(input)
                "mp3", "aac" -> id3(input)
                else -> emptyList()
            }
        }
    }.getOrDefault(emptyList())
        .sortedBy(AudioChapter::startMs).distinctBy(AudioChapter::startMs)
        .mapIndexed { index, chapter ->
            if (chapter.title.isBlank()) chapter.copy(title = "Chapter ${index + 1}") else chapter
        }

    fun inRange(chapters: List<AudioChapter>, duration: Int): List<AudioChapter> {
        if (duration <= 0) return emptyList()
        val valid = chapters.filter { it.startMs in 0 until duration }
        return if (valid.isNotEmpty() && valid.first().startMs > 0) listOf(AudioChapter(0, "Beginning")) + valid else valid
    }

    fun currentIndex(chapters: List<AudioChapter>, position: Int): Int {
        val index = chapters.binarySearchBy(position, selector = AudioChapter::startMs)
        return if (index >= 0) index else -index - 2
    }

    fun endOfCurrent(chapters: List<AudioChapter>, position: Int, duration: Int): Int? {
        val chapter = currentIndex(chapters, position)
        if (chapter !in chapters.indices || position >= duration) return null
        return chapters.getOrNull(chapter + 1)?.startMs?.coerceAtMost(duration) ?: duration
    }

    private data class Box(val type: String, val start: Long, val end: Long)
    private data class Track(val id: Long, val references: List<Long>, val media: Box?)

    private fun mp4(input: RandomAccessFile): List<AudioChapter> {
        val root = Box("root", 0, input.length())
        val moov = input.children(root).firstOrNull { it.type == "moov" } ?: return emptyList()
        val parts = input.children(moov)
        val tracks = parts.asSequence().filter { it.type == "trak" }.take(128).mapNotNull { input.track(it) }.toList()
        val chapterTrack = tracks.flatMap(Track::references).firstNotNullOfOrNull { id ->
            tracks.firstOrNull { it.id == id }
        }
        val quickTime = chapterTrack?.media?.let { runCatching { input.trackChapters(it) }.getOrNull() }.orEmpty()
        if (quickTime.isNotEmpty()) return quickTime
        val item = parts.filter { it.type == "udta" }.flatMap { input.children(it) }
            .firstOrNull { it.type == "chpl" } ?: return emptyList()
        return input.neroChapters(item)
    }

    private fun RandomAccessFile.children(parent: Box): List<Box> {
        val boxes = mutableListOf<Box>()
        var offset = parent.start
        while (parent.end - offset >= 8 && boxes.size < MAX_BOXES) {
            if (Thread.currentThread().isInterrupted) return emptyList()
            seek(offset)
            val basicSize = uint()
            val type = fourcc()
            val header = if (basicSize == 1L) 16L else 8L
            if (header > parent.end - offset) break
            val size = when (basicSize) {
                0L -> parent.end - offset
                1L -> readLong()
                else -> basicSize
            }
            if (size < header || size > parent.end - offset) break
            boxes += Box(type, offset + header, offset + size)
            offset += size
        }
        return boxes
    }

    private fun RandomAccessFile.track(box: Box): Track? {
        val parts = children(box)
        val header = parts.firstOrNull { it.type == "tkhd" } ?: return null
        val id = creationHeaderField(header) ?: return null
        val references = parts.filter { it.type == "tref" }.flatMap { children(it) }
            .filter { it.type == "chap" }.flatMap { refs ->
                seek(refs.start)
                List(((refs.end - refs.start) / 4).coerceAtMost(64L).toInt()) { uint() }
            }
        return Track(id, references, parts.firstOrNull { it.type == "mdia" })
    }

    private fun RandomAccessFile.creationHeaderField(box: Box): Long? {
        if (box.end <= box.start) return null
        seek(box.start)
        val fieldOffset = when (readUnsignedByte()) {
            0 -> 12L
            1 -> 20L
            else -> return null
        }
        if (box.end - box.start < fieldOffset + 4) return null
        seek(box.start + fieldOffset)
        return uint()
    }

    private fun RandomAccessFile.neroChapters(box: Box): List<AudioChapter> {
        if (box.end - box.start < 5) return emptyList()
        seek(box.start)
        val version = readUnsignedByte()
        if (version !in 0..1) return emptyList()
        val countOffset = if (version == 0) 4L else 8L
        if (box.end - box.start <= countOffset) return emptyList()
        seek(box.start + countOffset)
        val count = readUnsignedByte()
        val chapters = mutableListOf<AudioChapter>()
        repeat(count) {
            if (box.end - filePointer < 9) return emptyList()
            val start = readLong() / 10_000L
            val length = readUnsignedByte()
            if (length > box.end - filePointer || start !in 0..Int.MAX_VALUE.toLong()) return emptyList()
            val title = ByteArray(length).also(::readFully).toString(StandardCharsets.UTF_8).trim()
            chapters += AudioChapter(start.toInt(), title)
        }
        return chapters
    }

    private fun RandomAccessFile.trackChapters(media: Box): List<AudioChapter> {
        val mediaParts = children(media)
        val timescale = mediaParts.firstOrNull { it.type == "mdhd" }?.let { creationHeaderField(it) }
            ?.takeIf { it > 0 } ?: return emptyList()
        val info = mediaParts.firstOrNull { it.type == "minf" } ?: return emptyList()
        val table = children(info).firstOrNull { it.type == "stbl" } ?: return emptyList()
        val entries = children(table).associateBy { it.type }
        val desc = entries["stsd"] ?: return emptyList()
        if (desc.end - desc.start < 16) return emptyList()
        seek(desc.start + 12)
        if (fourcc() !in setOf("text", "tx3g")) return emptyList()
        val time = tableEntries(entries["stts"], 8) { uint() to uint() }
        val chunks = tableEntries(entries["stsc"], 12) {
            val chunk = uint()
            val samples = uint()
            uint()
            chunk to samples
        }
        if (chunks.firstOrNull()?.first != 1L || chunks.zipWithNext().any { (a, b) -> b.first <= a.first }) return emptyList()
        val offsetBox = entries["co64"] ?: entries["stco"] ?: return emptyList()
        val offsets = tableEntries(offsetBox, if (offsetBox.type == "co64") 8 else 4) {
            if (offsetBox.type == "co64") readLong() else uint()
        }
        val sizesBox = entries["stsz"] ?: return emptyList()
        if (sizesBox.end - sizesBox.start < 12) return emptyList()
        seek(sizesBox.start + 4)
        val fixedSize = uint()
        val sampleCount = uint()
        if (sampleCount !in 1L..MAX_CHAPTERS.toLong()) return emptyList()
        if (fixedSize == 0L && sampleCount * 4 > sizesBox.end - filePointer) return emptyList()
        val sizes = List(sampleCount.toInt()) { if (fixedSize > 0) fixedSize else uint() }
        val starts = mutableListOf<Int>()
        var ticks = 0L
        for ((count, delta) in time) {
            if (count > sampleCount - starts.size) return emptyList()
            repeat(count.toInt()) {
                val ms = ticks * 1000 / timescale
                if (ms > Int.MAX_VALUE) return emptyList()
                starts += ms.toInt()
                ticks += delta
            }
        }
        if (starts.size != sizes.size) return emptyList()
        var mapping = 0
        var sample = 0
        val chapters = mutableListOf<AudioChapter>()
        for ((index, chunkOffset) in offsets.withIndex()) {
            while (mapping + 1 < chunks.size && chunks[mapping + 1].first <= index + 1L) mapping++
            var offset = chunkOffset
            val count = chunks[mapping].second
            if (count > sizes.size - sample || count == 0L) return emptyList()
            repeat(count.toInt()) {
                val size = sizes[sample]
                if (size < 2 || offset < 0 || offset > length() || size > length() - offset) return emptyList()
                seek(offset)
                val n = readUnsignedShort()
                if (n > size - 2 || n > 4096) return emptyList()
                val title = ByteArray(n).also(::readFully).toString(StandardCharsets.UTF_8).trim()
                chapters += AudioChapter(starts[sample], title)
                offset += size
                sample++
            }
            if (sample == sizes.size) break
        }
        return chapters.takeIf { it.size == sizes.size }.orEmpty()
    }

    private fun <T> RandomAccessFile.tableEntries(box: Box?, bytes: Int, readEntry: RandomAccessFile.() -> T): List<T> {
        if (box == null || box.end - box.start < 8) return emptyList()
        seek(box.start + 4)
        val count = uint()
        if (count > MAX_CHAPTERS || count > (box.end - filePointer) / bytes) return emptyList()
        return List(count.toInt()) { readEntry(this) }
    }

    private fun id3(input: RandomAccessFile): List<AudioChapter> {
        if (input.length() < 10) return emptyList()
        val header = ByteArray(10).also(input::readFully)
        if (String(header, 0, 3, StandardCharsets.US_ASCII) != "ID3") return emptyList()
        val version = header[3].toInt()
        val flags = header[5].toInt() and 255
        if (version !in 3..4 || flags and 0x80 != 0) return emptyList()
        val tagSize = syncSafe(header, 6)
        if (tagSize !in 1..MAX_TAG_BYTES || tagSize > input.length() - 10) return emptyList()
        val bytes = ByteArray(tagSize).also(input::readFully)
        val limit = if (version == 4 && flags and 0x10 != 0) tagSize - 10 else tagSize
        var offset = if (flags and 0x40 == 0) 0 else {
            if (bytes.size < 4) return emptyList()
            if (version == 4) syncSafe(bytes, 0) else int(bytes, 0).let { if (it in 0..tagSize - 4) it + 4 else -1 }
        }
        if (offset !in 0..limit) return emptyList()
        val chapters = mutableListOf<AudioChapter>()
        var frames = 0
        while (limit - offset >= 10 && chapters.size < MAX_CHAPTERS &&
            bytes[offset] != 0.toByte() && frames++ < 32_768
        ) {
            if (Thread.currentThread().isInterrupted) return emptyList()
            val frame = frame(bytes, offset, limit, version) ?: break
            if (frame.first == "CHAP" && frame.second.first < frame.second.last) {
                val body = frame.second
                val endId = (body.first..body.last).firstOrNull { bytes[it] == 0.toByte() }
                if (endId != null && body.last - endId >= 16) {
                    val time = int(bytes, endId + 1)
                    if (time >= 0) chapters += AudioChapter(time, chapterTitle(bytes, endId + 17, body.last + 1, version))
                }
            }
            offset = frame.second.last + 1
        }
        return chapters
    }

    private fun chapterTitle(bytes: ByteArray, start: Int, limit: Int, version: Int): String {
        var offset = start
        while (limit - offset >= 10) {
            val (id, data) = frame(bytes, offset, limit, version) ?: break
            if (id == "TIT2" && data.last > data.first) {
                val charset = when (bytes[data.first].toInt()) {
                    0 -> StandardCharsets.ISO_8859_1
                    1 -> StandardCharsets.UTF_16
                    2 -> StandardCharsets.UTF_16BE
                    3 -> StandardCharsets.UTF_8
                    else -> return ""
                }
                return String(bytes, data.first + 1, (data.last - data.first).coerceAtMost(4096), charset)
                    .trim('\u0000', ' ', '\uFEFF')
            }
            offset = data.last + 1
        }
        return ""
    }

    private fun frame(bytes: ByteArray, at: Int, limit: Int, version: Int): Pair<String, IntRange>? {
        val size = if (version == 4) syncSafe(bytes, at + 4) else int(bytes, at + 4)
        if (size < 0 || size > limit - at - 10) return null
        val flags = bytes[at + 9].toInt()
        val id = if (flags == 0) String(bytes, at, 4, StandardCharsets.US_ASCII) else ""
        return id to (at + 10 until at + 10 + size)
    }

    private fun syncSafe(bytes: ByteArray, at: Int): Int {
        var result = 0
        for (i in at until at + 4) {
            val byte = bytes[i].toInt()
            if (byte < 0) return -1
            result = (result shl 7) or byte
        }
        return result
    }

    private fun int(bytes: ByteArray, at: Int): Int = ByteBuffer.wrap(bytes, at, 4).int
    private fun RandomAccessFile.uint() = readInt().toLong() and 0xffff_ffffL
    private fun RandomAccessFile.fourcc() = ByteArray(4).also(::readFully).toString(StandardCharsets.US_ASCII)
}
