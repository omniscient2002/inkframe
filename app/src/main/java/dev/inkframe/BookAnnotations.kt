package dev.inkframe

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.roundToInt

internal enum class HighlightTone(
    val id: String,
    val label: String,
    val lightArgb: Int,
    val darkArgb: Int,
) {
    AMBER("amber", "Amber", 0x52F59E0B, 0x5AD97706),
    MINT("mint", "Mint", 0x4A10B981, 0x58059669),
    ROSE("rose", "Rose", 0x4AF43F5E, 0x58E11D48),
    OCEAN("ocean", "Ocean", 0x4A3B82F6, 0x582563EB);

    fun spanColor(darkPage: Boolean): Int = if (darkPage) darkArgb else lightArgb

    companion object {
        fun fromId(id: String?): HighlightTone =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: AMBER
    }
}

internal data class BookAnnotation(
    val id: String,
    val chapter: Int,
    val chapterTitle: String,
    val start: Int,
    val end: Int,
    val quote: String,
    val note: String = "",
    val color: String = HighlightTone.AMBER.id,
    val createdAt: Long = System.currentTimeMillis(),
)

/**
 * Pure-Kotlin persistence, quote-anchored relinking, reading-time estimation,
 * and Obsidian/Readwise-compatible Markdown export for EPUB highlights and notes.
 * Uses a self-contained JSON codec so JVM unit tests run without Android framework stubs.
 */
internal object BookAnnotations {
    private val dateFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")

    /**
     * Resolves an annotation's character range against [chapterText].
     * Uses exact range when unchanged, and falls back to nearest quote search when
     * typography or edition whitespace shifts character offsets.
     */
    fun resolveRange(chapterText: String, annotation: BookAnnotation): IntRange? {
        if (chapterText.isEmpty() || annotation.quote.isBlank()) return null
        val s = annotation.start.coerceIn(0, chapterText.length)
        val e = annotation.end.coerceIn(s, chapterText.length)
        if (e > s && chapterText.substring(s, e) == annotation.quote) {
            return s until e
        }
        val target = annotation.quote
        var bestStart = -1
        var bestDist = Int.MAX_VALUE
        var idx = chapterText.indexOf(target)
        while (idx >= 0) {
            val dist = abs(idx - annotation.start)
            if (dist < bestDist) {
                bestDist = dist
                bestStart = idx
            }
            idx = chapterText.indexOf(target, idx + 1)
        }
        if (bestStart >= 0) {
            return bestStart until (bestStart + target.length).coerceAtMost(chapterText.length)
        }
        // Fallback: case-insensitive search on first 48 chars of quote
        val prefix = target.trim().take(48)
        if (prefix.length >= 8) {
            val ci = chapterText.indexOf(prefix, ignoreCase = true)
            if (ci >= 0) {
                val endGuess = (ci + target.trim().length).coerceAtMost(chapterText.length)
                return ci until endGuess
            }
        }
        return null
    }

    fun estimateMinutesLeft(remainingText: String, wordsPerMinute: Int = 235): Int {
        val wpm = wordsPerMinute.coerceAtLeast(80)
        val words = remainingText.trim().split(Regex("\\s+")).count { it.isNotBlank() }
        if (words <= 0) return 0
        return ((words.toFloat() / wpm).roundToInt()).coerceAtLeast(1)
    }

    fun overallBookPercent(chapter: Int, chapterCount: Int, chapterFraction: Float): Int {
        if (chapterCount <= 0) return 0
        val clampedChapter = chapter.coerceIn(0, chapterCount - 1)
        val frac = chapterFraction.coerceIn(0f, 1f)
        return (((clampedChapter + frac) / chapterCount.toFloat()) * 100f).roundToInt().coerceIn(0, 100)
    }

    /**
     * Extracts a local anchor fragment ID from an EPUB link (e.g. `#fn1`, `ch03.xhtml#note-4`)
     * while ignoring external HTTP/HTTPS/mailto links.
     */
    fun extractFootnoteFragment(href: String?): String? {
        if (href.isNullOrBlank()) return null
        val trimmed = href.trim()
        if (trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true) ||
            trimmed.startsWith("mailto:", true) || trimmed.startsWith("inkframe-anchor:", true)
        ) return null
        val hashIdx = trimmed.indexOf('#')
        if (hashIdx < 0 || hashIdx >= trimmed.lastIndex) return null
        val frag = trimmed.substring(hashIdx + 1).trim()
        return frag.takeIf { it.isNotEmpty() && it.length <= 120 }
    }

    /**
     * Extracts the complete footnote paragraph around [anchorOffset] inside a chapter's plain text
     * for inline popup previews so readers never lose their page position.
     */
    fun extractFootnoteSnippet(chapterText: CharSequence, anchorOffset: Int, maxChars: Int = 520): String {
        if (chapterText.isEmpty()) return ""
        val pos = anchorOffset.coerceIn(0, chapterText.lastIndex)
        var start = pos
        while (start > 0 && chapterText[start - 1] != '\n') start--
        var end = pos
        while (end < chapterText.length && chapterText[end] != '\n') end++
        var para = chapterText.subSequence(start, end).toString().trim()
        // If anchor sits right before a blank line or label line, pull the following paragraph too
        if (para.length < 18 && end + 1 < chapterText.length) {
            var nextStart = end + 1
            while (nextStart < chapterText.length && chapterText[nextStart].isWhitespace()) nextStart++
            var nextEnd = nextStart
            while (nextEnd < chapterText.length && chapterText[nextEnd] != '\n') nextEnd++
            if (nextEnd > nextStart) {
                val extra = chapterText.subSequence(nextStart, nextEnd).toString().trim()
                para = if (para.isBlank()) extra else "$para — $extra"
            }
        }
        return para.replace(Regex("[↩↑⌃]+\\s*$"), "").trim().take(maxChars)
    }

    fun toMarkdown(bookTitle: String, annotations: List<BookAnnotation>): String {
        val sorted = annotations.sortedWith(compareBy<BookAnnotation> { it.chapter }.thenBy { it.start })
        return buildString {
            append("# ").append(bookTitle.trim().ifBlank { "Book Notes" }).append("\n\n")
            append("_Exported from Inkframe · ").append(sorted.size)
                .append(if (sorted.size == 1) " highlight_\n" else " highlights_\n")
            if (sorted.isEmpty()) {
                append("\nNo highlights or notes saved yet.\n")
                return@buildString
            }
            var currentChapter = -1
            for (item in sorted) {
                if (item.chapter != currentChapter) {
                    currentChapter = item.chapter
                    val heading = item.chapterTitle.ifBlank { "Chapter ${item.chapter + 1}" }
                    append("\n## ").append(heading).append("\n\n")
                }
                val cleanQuote = item.quote.trim().replace("\r\n", "\n").lines()
                    .joinToString("\n> ") { it.trim() }
                append("> ").append(cleanQuote).append("\n")
                if (item.note.isNotBlank()) {
                    append("\n**Note:** ").append(item.note.trim()).append("\n")
                }
                val tone = HighlightTone.fromId(item.color).label
                val date = runCatching {
                    dateFormatter.format(Instant.ofEpochMilli(item.createdAt).atZone(ZoneId.systemDefault()))
                }.getOrDefault("")
                val meta = listOfNotNull(tone, date.takeIf { it.isNotBlank() }).joinToString(" · ")
                append("\n_").append(meta).append("_\n\n---\n")
            }
        }
    }

    fun encodeJson(items: List<BookAnnotation>): String = buildString {
        append('[')
        items.forEachIndexed { index, a ->
            if (index > 0) append(',')
            append('{')
            append("\"id\":\"").append(MiniJson.escape(a.id)).append("\",")
            append("\"chapter\":").append(a.chapter).append(',')
            append("\"chapterTitle\":\"").append(MiniJson.escape(a.chapterTitle)).append("\",")
            append("\"start\":").append(a.start).append(',')
            append("\"end\":").append(a.end).append(',')
            append("\"quote\":\"").append(MiniJson.escape(a.quote)).append("\",")
            append("\"note\":\"").append(MiniJson.escape(a.note)).append("\",")
            append("\"color\":\"").append(MiniJson.escape(a.color)).append("\",")
            append("\"createdAt\":").append(a.createdAt)
            append('}')
        }
        append(']')
    }

    fun decodeJson(raw: String?): List<BookAnnotation> {
        if (raw.isNullOrBlank()) return emptyList()
        return MiniJson.parseObjectsArray(raw).mapNotNull { map ->
            val id = map["id"]?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val chapter = map["chapter"]?.toIntOrNull() ?: return@mapNotNull null
            val start = map["start"]?.toIntOrNull() ?: 0
            val end = map["end"]?.toIntOrNull() ?: start
            val quote = map["quote"]?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            BookAnnotation(
                id = id,
                chapter = chapter,
                chapterTitle = map["chapterTitle"].orEmpty(),
                start = start,
                end = end,
                quote = quote,
                note = map["note"].orEmpty(),
                color = HighlightTone.fromId(map["color"]).id,
                createdAt = map["createdAt"]?.toLongOrNull() ?: 0L,
            )
        }
    }
}

/**
 * Dependency-free serializer/parser for flat JSON object arrays (`[{"k":"v","n":1}, ...]`),
 * safe across Android runtime and pure JVM unit tests.
 */
internal object MiniJson {
    fun escape(value: String): String = buildString(value.length + 8) {
        for (ch in value) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                else -> if (ch.code < 0x20) append("\\u%04x".format(ch.code)) else append(ch)
            }
        }
    }

    fun parseObjectsArray(json: String): List<Map<String, String>> {
        val out = mutableListOf<Map<String, String>>()
        var i = 0
        val n = json.length
        fun skipWs() { while (i < n && json[i].isWhitespace()) i++ }
        fun readString(): String {
            if (i >= n || json[i] != '"') return ""
            i++ // skip '"'
            val sb = StringBuilder()
            while (i < n) {
                val c = json[i++]
                if (c == '"') break
                if (c == '\\' && i < n) {
                    when (val esc = json[i++]) {
                        '"', '\\', '/' -> sb.append(esc)
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'u' -> if (i + 4 <= n) {
                            val cp = json.substring(i, i + 4).toIntOrNull(16)
                            if (cp != null) sb.append(cp.toChar())
                            i += 4
                        }
                        else -> sb.append(esc)
                    }
                } else {
                    sb.append(c)
                }
            }
            return sb.toString()
        }
        fun readPrimitive(): String {
            val start = i
            while (i < n && json[i] !in charArrayOf(',', '}', ']')) i++
            return json.substring(start, i).trim()
        }

        skipWs()
        if (i >= n || json[i] != '[') return emptyList()
        i++
        while (i < n) {
            skipWs()
            if (i >= n || json[i] == ']') break
            if (json[i] == ',') { i++; continue }
            if (json[i] != '{') break
            i++
            val obj = linkedMapOf<String, String>()
            while (i < n) {
                skipWs()
                if (i >= n) break
                if (json[i] == '}') { i++; break }
                if (json[i] == ',') { i++; continue }
                val key = readString()
                skipWs()
                if (i < n && json[i] == ':') i++
                skipWs()
                val value = if (i < n && json[i] == '"') readString() else readPrimitive()
                obj[key] = value
            }
            out += obj
        }
        return out
    }
}
