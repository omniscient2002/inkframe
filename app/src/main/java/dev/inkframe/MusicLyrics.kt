package dev.inkframe

internal const val MUSIC_LYRICS_PREFIX = "lyrics:"
internal const val MAX_LYRICS_BYTES = 32 * 1024

internal data class MusicLyricLine(val startMs: Long, val text: String)

internal class MusicLyrics(val plainText: String, val lines: List<MusicLyricLine>) {
    fun activeLine(positionMs: Long): Int {
        val found = lines.binarySearchBy(positionMs, selector = MusicLyricLine::startMs)
        return if (found >= 0) found else -found - 2
    }
}

private val lyricTimestamp = Regex("""\[(\d{1,6}):([0-5]\d)(?:[.:](\d{1,3}))?\]""")
private val lyricMetadata = Regex("""\[([a-zA-Z]+):(.*)\]""")

internal fun parseMusicLyrics(source: String): MusicLyrics {
    val text = source.removePrefix("\uFEFF").trim()
    val timed = mutableListOf<MusicLyricLine>()
    val plain = mutableListOf<String>()
    var offset = 0L
    for (raw in text.lineSequence()) {
        val line = raw.trim()
        val metadata = lyricMetadata.matchEntire(line)
        if (metadata != null) {
            if (metadata.groupValues[1].equals("offset", ignoreCase = true)) {
                offset = metadata.groupValues[2].trim().toIntOrNull()?.toLong() ?: offset
            }
            continue
        }
        var end = 0
        val times = mutableListOf<Long>()
        while (end < line.length) {
            val stamp = lyricTimestamp.matchAt(line, end) ?: break
            val (_, minute, second, fraction) = stamp.groupValues
            times.add(minute.toLong() * 60_000 + second.toLong() * 1000 + fraction.padEnd(3, '0').toLong())
            end = stamp.range.last + 1
        }
        if (times.isEmpty()) plain.add(line)
        else for (time in times) timed.add(MusicLyricLine(time, line.substring(end).trim()))
    }
    val lines = timed.map { it.copy(startMs = it.startMs - offset) }
        .groupBy(MusicLyricLine::startMs)
        .map { (start, entries) -> MusicLyricLine(start, entries.joinToString("\n", transform = MusicLyricLine::text)) }
        .sortedBy(MusicLyricLine::startMs)
    return MusicLyrics(plain.joinToString("\n").trim(), lines)
}
