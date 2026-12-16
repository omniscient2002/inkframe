package dev.inkframe

import androidx.media3.common.MimeTypes
import java.util.Locale

internal data class ParsedEpisodeInfo(
    val seriesName: String,
    val season: Int,
    val episode: Int,
    val code: String,
)

internal data class VideoBookmark(
    val positionMs: Long,
    val note: String,
)

/**
 * Pure-Kotlin helpers for InkFrame's Cinema Engine:
 * universal video/subtitle format detection, millisecond SRT/VTT subtitle
 * timestamp shifting, series/episode grouping and ordering, scene bookmarks,
 * and remaining-time formatting.
 */
internal object VideoCinemaTools {
    val videoExtensions = setOf(
        "mp4", "mkv", "webm", "avi", "mov", "m4v", "ts", "m2ts",
        "flv", "3gp", "ogv", "wmv", "mpeg", "mpg", "vob",
    )

    val subtitleExtensions = setOf("srt", "vtt", "ass", "ssa", "ttml", "xml")

    fun isSupportedVideo(filename: String): Boolean =
        filename.substringAfterLast('.', "").lowercase(Locale.ROOT) in videoExtensions

    fun isSupportedSubtitle(filename: String): Boolean =
        filename.substringAfterLast('.', "").lowercase(Locale.ROOT) in subtitleExtensions

    fun subtitleMimeType(extension: String): String = when (extension.lowercase(Locale.ROOT)) {
        "vtt" -> MimeTypes.TEXT_VTT
        "ass", "ssa" -> MimeTypes.TEXT_SSA
        "ttml", "xml" -> MimeTypes.APPLICATION_TTML
        else -> MimeTypes.APPLICATION_SUBRIP
    }

    private val srtTimeRegex = Regex("(\\d{2}):(\\d{2}):(\\d{2})([,.])(\\d{3})")

    /**
     * Shifts every SRT or WebVTT timestamp by [offsetMs] milliseconds (clamped >= 0).
     */
    fun shiftSubtitles(content: String, offsetMs: Long): String {
        if (offsetMs == 0L) return content
        return srtTimeRegex.replace(content) { m ->
            val h = m.groupValues[1].toLong()
            val min = m.groupValues[2].toLong()
            val sec = m.groupValues[3].toLong()
            val sep = m.groupValues[4]
            val ms = m.groupValues[5].toLong()
            val total = ((h * 3600L + min * 60L + sec) * 1000L + ms + offsetMs).coerceAtLeast(0L)
            val nh = total / 3_600_000L
            val nmin = (total % 3_600_000L) / 60_000L
            val nsec = (total % 60_000L) / 1000L
            val nms = total % 1000L
            String.format(Locale.US, "%02d:%02d:%02d%s%03d", nh, nmin, nsec, sep, nms)
        }
    }

    fun formatRemaining(positionMs: Long, durationMs: Long): String {
        if (durationMs <= 0L) return ""
        val remaining = (durationMs - positionMs).coerceAtLeast(0L)
        if (remaining < 1000L) return "Watched"
        val mins = (remaining / 60_000L).toInt()
        return if (mins >= 60) "${mins / 60}h ${mins % 60}m left"
        else if (mins >= 1) "${mins}m left"
        else "${(remaining / 1000L).toInt()}s left"
    }

    private val episodeRegex = Regex("\\bS(\\d{1,2})E(\\d{1,2})\\b", RegexOption.IGNORE_CASE)
    private val altEpisodeRegex = Regex("\\b(\\d{1,2})x(\\d{2})\\b", RegexOption.IGNORE_CASE)
    private val yearRegex = Regex("\\b(19\\d{2}|20\\d{2})\\b")
    private val noiseRegex = Regex("\\b(2160p|1080p|720p|480p|4k|uhd|hdr|bluray|bdrip|web-dl|webrip|dvdrip|hdtv|x264|x265|hevc|h264|h265|aac|ac3|dts|10bit|remux)\\b.*", RegexOption.IGNORE_CASE)

    /**
     * Parses series name, season number, and episode number from common naming conventions
     * (`Show.Name.S01E03.mkv`, `Show Name 1x03.mp4`).
     */
    fun parseSeriesEpisode(filename: String): ParsedEpisodeInfo? {
        val noExt = filename.substringBeforeLast('.')
        val cleaned = noExt.replace('.', ' ').replace('_', ' ').replace(Regex("\\s+"), " ").trim()
        val m = episodeRegex.find(cleaned) ?: altEpisodeRegex.find(cleaned) ?: return null
        val season = m.groupValues[1].toIntOrNull() ?: return null
        val episode = m.groupValues[2].toIntOrNull() ?: return null
        val series = cleaned.substring(0, m.range.first).trim(' ', '-', '·', '[', '(')
        if (series.isEmpty()) return null
        val code = String.format(Locale.US, "S%02dE%02d", season, episode)
        return ParsedEpisodeInfo(series, season, episode, code)
    }

    /**
     * Determines the best next video ID when [currentId] finishes playback:
     * for series episodes, advances in natural `(season, episode)` order within the same series;
     * otherwise returns the next item in [entries].
     */
    fun nextEpisodeInOrder(currentId: String, entries: List<Pair<String, String>>): String? {
        val currentRaw = entries.firstOrNull { it.first == currentId }?.second ?: return null
        val currentEp = parseSeriesEpisode(currentRaw)
        if (currentEp != null) {
            val sameSeries = entries.mapNotNull { (id, title) ->
                val info = parseSeriesEpisode(title)
                if (info != null && info.seriesName.equals(currentEp.seriesName, ignoreCase = true)) {
                    Triple(id, info.season, info.episode)
                } else null
            }.sortedWith(compareBy<Triple<String, Int, Int>> { it.second }.thenBy { it.third })
            val idx = sameSeries.indexOfFirst { it.first == currentId }
            if (idx >= 0 && idx + 1 < sameSeries.size) {
                return sameSeries[idx + 1].first
            }
            return null
        }
        val idx = entries.indexOfFirst { it.first == currentId }
        return if (idx >= 0 && idx + 1 < entries.size) entries[idx + 1].first else null
    }

    /**
     * Converts raw downloaded filenames (e.g. `Dune.Part.Two.2024.1080p.BluRay.mkv`)
     * into clean Netflix-style titles (`Dune Part Two (2024)`).
     */
    fun prettyMediaTitle(filename: String): String {
        val noExt = filename.substringBeforeLast('.')
        var cleaned = noExt.replace('.', ' ').replace('_', ' ').replace(Regex("\\s+"), " ").trim()
        val parsed = parseSeriesEpisode(filename)
        if (parsed != null) {
            return "${parsed.seriesName} · ${parsed.code}"
        }
        val yearMatch = yearRegex.find(cleaned)
        if (yearMatch != null) {
            val base = cleaned.substring(0, yearMatch.range.first).trim(' ', '(', '[', '-')
            if (base.isNotEmpty()) return "$base (${yearMatch.value})"
        }
        cleaned = noiseRegex.replace(cleaned, "").trim(' ', '-', '[', '(')
        return cleaned.ifBlank { noExt }
    }

    fun encodeBookmarks(bookmarks: List<VideoBookmark>): String = buildString {
        append('[')
        bookmarks.sortedBy(VideoBookmark::positionMs).forEachIndexed { idx, bm ->
            if (idx > 0) append(',')
            append("{\"pos\":").append(bm.positionMs)
            append(",\"note\":\"").append(MiniJson.escape(bm.note)).append("\"}")
        }
        append(']')
    }

    fun decodeBookmarks(raw: String?): List<VideoBookmark> {
        if (raw.isNullOrBlank()) return emptyList()
        return MiniJson.parseObjectsArray(raw).mapNotNull { m ->
            val pos = m["pos"]?.toLongOrNull()?.takeIf { it >= 0L } ?: return@mapNotNull null
            VideoBookmark(pos, m["note"].orEmpty())
        }.sortedBy(VideoBookmark::positionMs)
    }
}
