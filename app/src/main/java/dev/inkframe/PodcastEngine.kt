package dev.inkframe

import android.content.Context
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.GZIPInputStream

internal data class PodcastChapterMarker(
    val startMs: Long,
    val title: String,
)

internal data class PodcastTranscriptCue(
    val startMs: Long,
    val text: String,
)

internal data class PodcastSnip(
    val id: String,
    val episodeId: String,
    val title: String,
    val positionMs: Long,
    val note: String,
    val createdAt: Long = System.currentTimeMillis(),
)

internal data class PodcastEpisode(
    val id: String,
    val feedUrl: String,
    val showTitle: String,
    val title: String,
    val audioUrl: String,
    val pubDate: String = "",
    val durationSeconds: Int = 0,
    val summary: String = "",
    val transcriptUrl: String = "",
    val chapters: List<PodcastChapterMarker> = emptyList(),
    val imageUrl: String = "",
    val audioMimeType: String = "",
    val audioSizeBytes: Long = 0L,
    val pubEpochMs: Long = 0L,
    val downloadPermitted: Boolean = true,
)

internal data class PodcastShow(
    val feedUrl: String,
    val title: String,
    val author: String = "",
    val description: String = "",
    val imageUrl: String = "",
    val lastRefreshedMs: Long = 0L,
    val episodes: List<PodcastEpisode> = emptyList(),
    val websiteUrl: String = "",
    val copyright: String = "",
    val language: String = "",
    val category: String = "",
    val etag: String = "",
    val lastModified: String = "",
    val downloadsPermitted: Boolean = true,
)

internal data class PodcastFeedFetchResult(
    val notModified: Boolean,
    val show: PodcastShow? = null,
)

internal data class CuratedPodcastFeed(
    val title: String,
    val author: String,
    val category: String,
    val feedUrl: String,
)

/**
 * Pure-Kotlin RSS 2.0 / Atom / iTunes / Podcasting 2.0 feed parser, OPML 2.0 importer/exporter,
 * duplicate-free refresh merger, and show-note chapter parser.
 */
internal object PodcastEngine {
    private const val MAX_FEED_BYTES = 24 * 1024 * 1024
    private const val SOFT_FEED_STOP_BYTES = 5 * 1024 * 1024
    private const val MAX_EPISODES_PER_SHOW = 120

    val curatedDirectory = listOf(
        CuratedPodcastFeed("99% Invisible", "Roman Mars", "Design & Architecture", "https://feeds.simplecast.com/BqbsxVfO"),
        CuratedPodcastFeed("Philosophize This!", "Stephen West", "Philosophy & History", "https://philosophizethis.libsyn.com/rss"),
        CuratedPodcastFeed("LibriVox Short Story Collection", "LibriVox Volunteers", "Public Domain Literature", "https://librivox.org/rss/1797"),
        CuratedPodcastFeed("The Changelog", "Changelog Media", "Software & Open Source", "https://changelog.com/podcast/feed"),
        CuratedPodcastFeed("In Our Time", "BBC Radio 4", "History, Science & Ideas", "https://podcasts.files.bbci.co.uk/b006qykl.rss"),
    )

    fun normalizeFeedUrl(input: String): String {
        val trimmed = input.trim()
        val withScheme = when {
            trimmed.startsWith("feed://", ignoreCase = true) -> "https://" + trimmed.substring(7)
            trimmed.startsWith("pcast://", ignoreCase = true) -> "https://" + trimmed.substring(8)
            else -> trimmed
        }
        val uri = runCatching { URI(withScheme) }.getOrNull()
        require(
            uri != null &&
                (uri.scheme.equals("https", true) || uri.scheme.equals("http", true)) &&
                !uri.host.isNullOrBlank(),
        ) { "Enter a valid HTTP or HTTPS podcast RSS feed URL." }
        return withScheme
    }

    /**
     * Produces a stable episode identity that survives dynamic-ad query-string rotation
     * on enclosure URLs whenever a publisher `<guid>` is present, and falls back to
     * path-normalized enclosure URL or feed+title hash for malformed feeds.
     */
    fun stableEpisodeId(feedUrl: String, guid: String?, audioUrl: String, title: String): String {
        val cleanGuid = guid?.trim().orEmpty()
        val rawKey = when {
            cleanGuid.isNotEmpty() -> "$feedUrl|guid|$cleanGuid"
            audioUrl.isNotBlank() -> {
                val withoutQuery = audioUrl.substringBefore('?').substringBefore('#').trim()
                "$feedUrl|enc|${withoutQuery.ifBlank { audioUrl.trim() }}"
            }
            else -> "$feedUrl|title|${title.trim().lowercase(Locale.ROOT)}"
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(rawKey.toByteArray(StandardCharsets.UTF_8))
        return "ep-" + digest.take(12).joinToString("") { "%02x".format(it) }
    }

    fun fetchFeed(feedUrl: String): PodcastShow =
        fetchFeedConditional(feedUrl).show ?: error("Podcast feed returned empty response.")

    /**
     * Fetches a publisher's RSS feed politely with HTTP conditional GET (`ETag` / `Last-Modified`).
     * Returns `notModified = true` on HTTP 304 so automatic refreshes conserve bandwidth and server load.
     */
    fun fetchFeedConditional(
        feedUrl: String,
        etag: String = "",
        lastModified: String = "",
    ): PodcastFeedFetchResult {
        val normalized = normalizeFeedUrl(feedUrl)
        val conn = (URL(normalized).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 18_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "InkFramePodcasts/1.0 (+https://inkframe.dev)")
            setRequestProperty("Accept", "application/rss+xml, application/atom+xml, application/xml, text/xml, */*")
            setRequestProperty("Accept-Encoding", "gzip")
            if (etag.isNotBlank()) setRequestProperty("If-None-Match", etag)
            if (lastModified.isNotBlank()) setRequestProperty("If-Modified-Since", lastModified)
        }
        try {
            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_NOT_MODIFIED) {
                return PodcastFeedFetchResult(notModified = true, show = null)
            }
            require(code in 200..299) { "Feed server returned HTTP $code." }
            val respEtag = conn.getHeaderField("ETag").orEmpty().trim()
            val respLastMod = conn.getHeaderField("Last-Modified").orEmpty().trim()
            val rawStream = if (conn.contentEncoding.orEmpty().contains("gzip", ignoreCase = true)) {
                GZIPInputStream(conn.inputStream)
            } else {
                conn.inputStream
            }
            val xml = readFeedStreamPrefix(rawStream)
            val parsed = parseFeedXml(xml, normalized).copy(
                etag = respEtag.ifBlank { etag },
                lastModified = respLastMod.ifBlank { lastModified },
            )
            return PodcastFeedFetchResult(notModified = false, show = parsed)
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Reads a podcast RSS/Atom stream safely even for massive 15–30 MB publisher feeds
     * (like 2,000+ episode daily shows). Stops early once [maxItems] complete `<item>` or
     * `<entry>` blocks have been captured (or past [softStopBytes] once at least 15 items
     * are buffered), cleanly closing the XML so `parseFeedXml` works without ever throwing
     * a size error or causing OOM/GC stutters.
     */
    internal fun readFeedStreamPrefix(
        stream: InputStream,
        maxItems: Int = MAX_EPISODES_PER_SHOW + 8,
        softStopBytes: Int = SOFT_FEED_STOP_BYTES,
        hardMaxBytes: Int = MAX_FEED_BYTES,
    ): String {
        val sb = StringBuilder(64 * 1024)
        var totalBytes = 0
        var itemsClosed = 0
        var truncated = false
        var tailCarry = ""
        val buf = ByteArray(16 * 1024)
        stream.use { input ->
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                totalBytes += n
                val chunk = String(buf, 0, n, StandardCharsets.UTF_8)
                sb.append(chunk)
                val scanWindow = tailCarry + chunk
                itemsClosed += countOccurrences(scanWindow, "</item>") + countOccurrences(scanWindow, "</entry>")
                tailCarry = if (chunk.length >= 12) chunk.substring(chunk.length - 12) else scanWindow.takeLast(12)
                if (itemsClosed >= maxItems || (totalBytes >= softStopBytes && itemsClosed >= 15) || totalBytes >= hardMaxBytes) {
                    truncated = true
                    break
                }
            }
        }
        if (!truncated) return sb.toString()
        val raw = sb.toString()
        val lastItemEnd = maxOf(
            raw.lastIndexOf("</item>", ignoreCase = true).let { if (it >= 0) it + 7 else -1 },
            raw.lastIndexOf("</entry>", ignoreCase = true).let { if (it >= 0) it + 8 else -1 },
        )
        return if (lastItemEnd > 0) {
            val isAtom = raw.lastIndexOf("</entry>", ignoreCase = true) > raw.lastIndexOf("</item>", ignoreCase = true)
            raw.substring(0, lastItemEnd) + if (isAtom) "</feed>" else "</channel></rss>"
        } else {
            raw
        }
    }

    private fun countOccurrences(haystack: String, needle: String): Int {
        var count = 0
        var idx = haystack.indexOf(needle, 0, ignoreCase = true)
        while (idx >= 0) {
            count++
            idx = haystack.indexOf(needle, idx + needle.length, ignoreCase = true)
        }
        return count
    }

    /**
     * Checks whether an episode enclosure permits local offline caching based on
     * publisher stream type (HLS/DASH manifests are stream-only) and HTTP cache directives.
     */
    fun isDownloadPermittedByPublisher(
        audioUrl: String,
        mimeType: String = "",
        cacheControlHeader: String = "",
        copyrightNotice: String = "",
    ): Boolean {
        val cleanPath = audioUrl.substringBefore('?').substringBefore('#').lowercase(Locale.ROOT)
        val mime = mimeType.lowercase(Locale.ROOT)
        if (cleanPath.endsWith(".m3u8") || cleanPath.endsWith(".mpd") ||
            mime.contains("mpegurl") || mime.contains("dash+xml")
        ) return false
        val cc = cacheControlHeader.lowercase(Locale.ROOT)
        if (cc.contains("no-store")) return false
        val copyLower = copyrightNotice.lowercase(Locale.ROOT)
        if (copyLower.contains("streaming only") || copyLower.contains("no offline download")) return false
        return true
    }

    fun parsePubEpochMs(raw: String): Long {
        val clean = raw.trim()
        if (clean.isEmpty()) return 0L
        runCatching {
            return java.time.ZonedDateTime.parse(clean, java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME)
                .toInstant().toEpochMilli()
        }
        // Tolerate real-world RSS feeds with mismatched day-of-week (e.g. "Tue, 10 Dec 2026 ...") or named zones
        val withoutDow = clean.replace(Regex("^[A-Za-z]{3,9},\\s*"), "")
        val fallbackPatterns = listOf(
            "d MMM yyyy HH:mm:ss Z",
            "d MMM yyyy HH:mm:ss z",
            "d MMM yyyy HH:mm Z",
            "d MMM yyyy HH:mm z",
            "d MMM yyyy HH:mm:ss",
        )
        for (pattern in fallbackPatterns) {
            runCatching {
                val fmt = java.time.format.DateTimeFormatter.ofPattern(pattern, Locale.US)
                return if (pattern.endsWith("Z") || pattern.endsWith("z")) {
                    java.time.ZonedDateTime.parse(withoutDow, fmt).toInstant().toEpochMilli()
                } else {
                    java.time.LocalDateTime.parse(withoutDow, fmt).toInstant(java.time.ZoneOffset.UTC).toEpochMilli()
                }
            }
        }
        runCatching {
            return java.time.Instant.parse(clean).toEpochMilli()
        }
        runCatching {
            return java.time.OffsetDateTime.parse(clean).toInstant().toEpochMilli()
        }
        runCatching {
            if (clean.length >= 10 && clean[4] == '-' && clean[7] == '-') {
                return java.time.LocalDate.parse(clean.substring(0, 10))
                    .atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli()
            }
        }
        return 0L
    }

    fun parseFeedXml(xml: String, feedUrl: String, refreshedAtMs: Long = System.currentTimeMillis()): PodcastShow {
        val itemPattern = Regex("<(item|entry)\\b[^>]*>([\\s\\S]*?)</\\1\\s*>", RegexOption.IGNORE_CASE)
        val itemMatches = itemPattern.findAll(xml).toList()
        val channelHeader = if (itemMatches.isNotEmpty()) xml.substring(0, itemMatches.first().range.first) else xml

        val showTitle = extractTagText(channelHeader, "title")?.takeIf { it.isNotBlank() }
            ?: runCatching { URI(feedUrl).host.orEmpty().removePrefix("www.") }.getOrDefault("Podcast")
        val showAuthor = (
            extractTagText(channelHeader, "itunes:author")
                ?: extractTagText(channelHeader, "author")
                ?: extractTagText(channelHeader, "managingEditor")
            ).orEmpty().replace(Regex("<[^>]+>"), "").trim().take(120)
        val showDesc = (
            extractTagText(channelHeader, "itunes:summary")
                ?: extractTagText(channelHeader, "description")
                ?: extractTagText(channelHeader, "subtitle")
            ).orEmpty().let(::cleanShowNotes).take(600)
        val imageUrl = (
            extractAttr(channelHeader, "itunes:image", "href")
                ?: Regex("<image\\b[^>]*>[\\s\\S]*?<url[^>]*>(.*?)</url>", RegexOption.IGNORE_CASE)
                    .find(channelHeader)?.groupValues?.get(1)?.let(::unwrapCdata)?.trim()
            ).orEmpty()
        val websiteUrl = (extractTagText(channelHeader, "link") ?: "").takeIf { it.startsWith("http", true) }.orEmpty()
        val copyright = (extractTagText(channelHeader, "copyright") ?: "").take(220)
        val language = (extractTagText(channelHeader, "language") ?: "").take(16)
        val category = (extractAttr(channelHeader, "itunes:category", "text")?.let(BookFormatConverter::decodeEntities)?.trim() ?: "").take(60)
        val showDownloadsOk = isDownloadPermittedByPublisher("https://example.com/a.mp3", copyrightNotice = copyright)

        val seenIds = HashSet<String>()
        val episodes = mutableListOf<PodcastEpisode>()

        for (match in itemMatches) {
            if (episodes.size >= MAX_EPISODES_PER_SHOW) break
            val block = match.groupValues[2]
            val enclosureUrl = (
                extractAttr(block, "enclosure", "url")
                    ?: findAtomEnclosure(block)
                    ?: extractAttr(block, "media:content", "url")
                )?.let(BookFormatConverter::decodeEntities)?.trim().orEmpty()
            if (enclosureUrl.isBlank() || (!enclosureUrl.startsWith("https://", true) && !enclosureUrl.startsWith("http://", true))) {
                continue
            }
            val audioMime = (extractAttr(block, "enclosure", "type") ?: extractAttr(block, "media:content", "type")).orEmpty().trim()
            val audioBytes = (extractAttr(block, "enclosure", "length") ?: "").toLongOrNull()?.coerceAtLeast(0L) ?: 0L
            val epImage = extractAttr(block, "itunes:image", "href")?.let(BookFormatConverter::decodeEntities)?.trim().orEmpty()
            val epTitle = extractTagText(block, "title")?.takeIf { it.isNotBlank() } ?: "Untitled Episode"
            val guid = extractTagText(block, "guid") ?: extractTagText(block, "id")
            val epId = stableEpisodeId(feedUrl, guid, enclosureUrl, epTitle)
            if (!seenIds.add(epId)) continue

            val rawPubDate = (
                extractTagText(block, "pubDate")
                    ?: extractTagText(block, "published")
                    ?: extractTagText(block, "updated")
                ).orEmpty()
            val pubDate = shortenPubDate(rawPubDate)
            val pubEpochMs = parsePubEpochMs(rawPubDate)
            val durationRaw = extractTagText(block, "itunes:duration").orEmpty()
            val durationSec = parseDurationSeconds(durationRaw)
            val rawNotes = (
                extractTagText(block, "content:encoded")
                    ?: extractTagText(block, "itunes:summary")
                    ?: extractTagText(block, "description")
                    ?: extractTagText(block, "summary")
                ).orEmpty()
            val summary = cleanShowNotes(rawNotes).take(1500)
            val transcriptUrl = extractAttr(block, "podcast:transcript", "url")
                ?.let(BookFormatConverter::decodeEntities)?.trim().orEmpty()

            val pscChapters = parsePscChapters(block)
            val chapters = pscChapters.ifEmpty { parseShowNoteTimestamps(summary) }
            val epDownloadOk = showDownloadsOk && isDownloadPermittedByPublisher(enclosureUrl, audioMime, copyrightNotice = copyright)

            episodes += PodcastEpisode(
                id = epId,
                feedUrl = feedUrl,
                showTitle = showTitle,
                title = epTitle.take(200),
                audioUrl = enclosureUrl,
                pubDate = pubDate,
                durationSeconds = durationSec,
                summary = summary,
                transcriptUrl = transcriptUrl,
                chapters = chapters,
                imageUrl = epImage.ifBlank { imageUrl },
                audioMimeType = audioMime,
                audioSizeBytes = audioBytes,
                pubEpochMs = pubEpochMs,
                downloadPermitted = epDownloadOk,
            )
        }

        return PodcastShow(
            feedUrl = feedUrl,
            title = showTitle.take(160),
            author = showAuthor,
            description = showDesc,
            imageUrl = imageUrl,
            lastRefreshedMs = refreshedAtMs,
            episodes = episodes,
            websiteUrl = websiteUrl,
            copyright = copyright,
            language = language,
            category = category,
            downloadsPermitted = showDownloadsOk,
        )
    }

    /**
     * Merges a refreshed feed with an existing show without creating duplicate episodes,
     * updating enclosure URLs in place while keeping stable episode IDs (so playback
     * progress and played states survive enclosure CDN changes).
     */
    fun mergeShowRefresh(existing: PodcastShow?, refreshed: PodcastShow): PodcastShow {
        if (existing == null) return refreshed
        val incomingIds = refreshed.episodes.mapTo(HashSet()) { it.id }
        val retainedArchive = existing.episodes.filterNot { it.id in incomingIds }
        val merged = (refreshed.episodes + retainedArchive).take(MAX_EPISODES_PER_SHOW)
        return refreshed.copy(
            title = refreshed.title.ifBlank { existing.title },
            author = refreshed.author.ifBlank { existing.author },
            description = refreshed.description.ifBlank { existing.description },
            imageUrl = refreshed.imageUrl.ifBlank { existing.imageUrl },
            websiteUrl = refreshed.websiteUrl.ifBlank { existing.websiteUrl },
            copyright = refreshed.copyright.ifBlank { existing.copyright },
            language = refreshed.language.ifBlank { existing.language },
            category = refreshed.category.ifBlank { existing.category },
            etag = refreshed.etag.ifBlank { existing.etag },
            lastModified = refreshed.lastModified.ifBlank { existing.lastModified },
            episodes = merged,
        )
    }

    /**
     * Parses OPML 1.0 / 2.0 subscription files into `(title, feedUrl)` pairs.
     */
    fun parseOpml(opmlXml: String): List<Pair<String, String>> {
        val results = LinkedHashMap<String, String>()
        val outlineRegex = Regex("<outline\\b([^>]*)/?>", RegexOption.IGNORE_CASE)
        for (m in outlineRegex.findAll(opmlXml)) {
            val attrs = m.groupValues[1]
            val url = attrValue(attrs, "xmlUrl") ?: attrValue(attrs, "url") ?: continue
            val normalized = runCatching { normalizeFeedUrl(BookFormatConverter.decodeEntities(url)) }.getOrNull() ?: continue
            val title = (attrValue(attrs, "title") ?: attrValue(attrs, "text")).orEmpty()
                .let(BookFormatConverter::decodeEntities).trim()
                .ifBlank { normalized }
            results.putIfAbsent(normalized, title)
        }
        return results.entries.map { (url, title) -> title to url }
    }

    fun exportOpml(shows: List<PodcastShow>): String = buildString {
        appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
        appendLine("""<opml version="2.0">""")
        appendLine("""  <head>""")
        appendLine("""    <title>Inkframe Podcast Subscriptions</title>""")
        appendLine("""  </head>""")
        appendLine("""  <body>""")
        for (show in shows) {
            val t = BookFormatConverter.escapeXml(show.title)
            val u = BookFormatConverter.escapeXml(show.feedUrl)
            appendLine("""    <outline type="rss" text="$t" title="$t" xmlUrl="$u"/>""")
        }
        appendLine("""  </body>""")
        append("""</opml>""")
    }

    fun parseDurationSeconds(raw: String): Int {
        val clean = raw.trim()
        if (clean.isEmpty()) return 0
        if (':' !in clean) return clean.toDoubleOrNull()?.toInt()?.coerceAtLeast(0) ?: 0
        val parts = clean.split(':').mapNotNull { it.trim().toDoubleOrNull()?.toInt() }
        return when (parts.size) {
            3 -> (parts[0] * 3600 + parts[1] * 60 + parts[2]).coerceAtLeast(0)
            2 -> (parts[0] * 60 + parts[1]).coerceAtLeast(0)
            else -> 0
        }
    }

    fun formatDuration(seconds: Int): String {
        if (seconds <= 0) return ""
        val mins = seconds / 60
        return if (mins >= 60) "${mins / 60}h ${mins % 60}m" else "${mins.coerceAtLeast(1)} min"
    }

    /**
     * Parses WebVTT, SRT, or plain-text podcast transcripts into timestamped cues
     * so tapping any transcript line seeks playback directly to that moment.
     */
    fun parseTranscriptCues(raw: String): List<PodcastTranscriptCue> {
        val text = raw.replace("\r\n", "\n").trim()
        if (text.isEmpty()) return emptyList()
        val cueTimeRegex = Regex("""(?:(\d{1,2}):)?(\d{2}):(\d{2})[.,](\d{3})\s*-->""")
        val lines = text.split('\n')
        val cues = mutableListOf<PodcastTranscriptCue>()
        var i = 0
        while (i < lines.size) {
            val m = cueTimeRegex.find(lines[i])
            if (m != null) {
                val h = m.groupValues[1].toLongOrNull() ?: 0L
                val min = m.groupValues[2].toLongOrNull() ?: 0L
                val sec = m.groupValues[3].toLongOrNull() ?: 0L
                val ms = m.groupValues[4].toLongOrNull() ?: 0L
                val startMs = ((h * 3600L + min * 60L + sec) * 1000L) + ms
                val body = StringBuilder()
                i++
                while (i < lines.size && lines[i].isNotBlank() && cueTimeRegex.find(lines[i]) == null) {
                    val cleaned = BookFormatConverter.decodeEntities(lines[i].replace(Regex("<[^>]+>"), "")).trim()
                    if (cleaned.isNotEmpty()) {
                        if (body.isNotEmpty()) body.append(' ')
                        body.append(cleaned)
                    }
                    i++
                }
                if (body.isNotEmpty()) cues += PodcastTranscriptCue(startMs, body.toString())
            } else {
                i++
            }
        }
        if (cues.isNotEmpty()) return cues
        // Fallback for non-timestamped transcripts
        return text.split(Regex("\n\\s*\n+")).mapNotNull { para ->
            val clean = para.replace(Regex("<[^>]+>"), "").replace(Regex("\\s+"), " ").trim()
            if (clean.isNotEmpty()) PodcastTranscriptCue(0L, clean) else null
        }
    }

    fun encodeSnips(snips: List<PodcastSnip>): String = buildString {
        append('[')
        snips.forEachIndexed { idx, s ->
            if (idx > 0) append(',')
            append('{')
            append("\"id\":\"").append(MiniJson.escape(s.id)).append("\",")
            append("\"episodeId\":\"").append(MiniJson.escape(s.episodeId)).append("\",")
            append("\"title\":\"").append(MiniJson.escape(s.title)).append("\",")
            append("\"posMs\":").append(s.positionMs).append(',')
            append("\"note\":\"").append(MiniJson.escape(s.note)).append("\",")
            append("\"createdAt\":").append(s.createdAt)
            append('}')
        }
        append(']')
    }

    fun decodeSnips(raw: String?): List<PodcastSnip> {
        if (raw.isNullOrBlank()) return emptyList()
        return MiniJson.parseObjectsArray(raw).mapNotNull { m ->
            val id = m["id"]?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val epId = m["episodeId"].orEmpty()
            val pos = m["posMs"]?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
            PodcastSnip(
                id = id,
                episodeId = epId,
                title = m["title"].orEmpty(),
                positionMs = pos,
                note = m["note"].orEmpty(),
                createdAt = m["createdAt"]?.toLongOrNull() ?: 0L,
            )
        }
    }

    internal fun parseShowNoteTimestamps(notes: String): List<PodcastChapterMarker> {
        val regex = Regex("(?m)^\\s*(?:[-•*]\\s*)?(?:(\\d{1,2}):)?(\\d{1,2}):(\\d{2})\\s+[-–—:]?\\s*(.{2,90})$")
        val markers = mutableListOf<PodcastChapterMarker>()
        for (m in regex.findAll(notes)) {
            val h = m.groupValues[1].toLongOrNull() ?: 0L
            val min = m.groupValues[2].toLongOrNull() ?: continue
            val sec = m.groupValues[3].toLongOrNull() ?: continue
            val label = m.groupValues[4].trim()
            if (label.isNotEmpty()) {
                markers += PodcastChapterMarker((h * 3600L + min * 60L + sec) * 1000L, label)
            }
        }
        return markers.sortedBy { it.startMs }.distinctBy { it.startMs }
    }

    private fun parsePscChapters(itemXml: String): List<PodcastChapterMarker> {
        val regex = Regex("<psc:chapter\\b([^>]*)/?>", RegexOption.IGNORE_CASE)
        val markers = mutableListOf<PodcastChapterMarker>()
        for (m in regex.findAll(itemXml)) {
            val attrs = m.groupValues[1]
            val startRaw = attrValue(attrs, "start") ?: continue
            val title = attrValue(attrs, "title")?.let(BookFormatConverter::decodeEntities)?.trim().orEmpty()
            if (title.isEmpty()) continue
            val sec = parseDurationSeconds(startRaw.substringBefore('.'))
            val msFrac = startRaw.substringAfter('.', "").take(3).padEnd(3, '0').toLongOrNull() ?: 0L
            markers += PodcastChapterMarker(sec * 1000L + msFrac, title)
        }
        return markers.sortedBy { it.startMs }
    }

    private fun findAtomEnclosure(entryXml: String): String? {
        val linkRegex = Regex("<link\\b([^>]*)/?>", RegexOption.IGNORE_CASE)
        for (m in linkRegex.findAll(entryXml)) {
            val attrs = m.groupValues[1]
            val rel = attrValue(attrs, "rel").orEmpty()
            val type = attrValue(attrs, "type").orEmpty()
            if (rel.equals("enclosure", true) || type.startsWith("audio/", true)) {
                attrValue(attrs, "href")?.let { return it }
            }
        }
        return null
    }

    private fun extractTagText(xml: String, tagName: String): String? {
        val escaped = Regex.escape(tagName)
        val match = Regex("<$escaped(?:\\s[^>]*)?>([\\s\\S]*?)</$escaped\\s*>", RegexOption.IGNORE_CASE).find(xml)
            ?: return null
        val unwrapped = unwrapCdata(match.groupValues[1])
        return BookFormatConverter.decodeEntities(unwrapped).trim()
    }

    private fun extractAttr(xml: String, tagName: String, attrName: String): String? {
        val escaped = Regex.escape(tagName)
        val tagMatch = Regex("<$escaped\\b([^>]*)/?>", RegexOption.IGNORE_CASE).find(xml) ?: return null
        return attrValue(tagMatch.groupValues[1], attrName)
    }

    private fun attrValue(attrs: String, name: String): String? {
        val escaped = Regex.escape(name)
        return Regex("""\b$escaped\s*=\s*(["'])(.*?)\1""", RegexOption.IGNORE_CASE)
            .find(attrs)?.groupValues?.get(2)
    }

    private fun unwrapCdata(s: String): String =
        s.trim().replace(Regex("^<!\\[CDATA\\[([\\s\\S]*?)]]>\\s*$"), "$1")

    private fun cleanShowNotes(rawHtml: String): String =
        BookFormatConverter.decodeEntities(
            unwrapCdata(rawHtml)
                .replace(Regex("<(br|p|div|li)\\b[^>]*>", RegexOption.IGNORE_CASE), "\n")
                .replace(Regex("<[^>]+>"), " "),
        ).lines().joinToString("\n") { it.replace(Regex("[ \\t]+"), " ").trim() }
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()

    private fun shortenPubDate(raw: String): String {
        val clean = raw.replace(Regex("\\s+"), " ").trim()
        if (clean.isEmpty()) return ""
        // RFC-2822 e.g. "Tue, 10 Dec 2026 08:00:00 +0000" -> "10 Dec 2026"
        val rfc = Regex("\\b(\\d{1,2}\\s+[A-Za-z]{3}\\s+\\d{4})\\b").find(clean)?.groupValues?.get(1)
        if (rfc != null) return rfc
        // ISO-8601 e.g. "2026-12-10T..."
        if (clean.length >= 10 && clean[4] == '-' && clean[7] == '-') return clean.substring(0, 10)
        return clean.take(16)
    }
}

/**
 * Local storage for subscribed podcast shows, episode queue, playback positions,
 * played states, and bounded offline episode audio files (`filesDir/podcasts`).
 */
internal class PodcastStore(private val context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val db = PodcastDatabase.get(context)
    private val downloadsDir = File(context.filesDir, "podcasts").apply { mkdirs() }

    init {
        migrateLegacyPrefsIfNeeded()
    }

    private fun migrateLegacyPrefsIfNeeded() {
        if (prefs.getBoolean("migrated_sqlite_v1", false)) {
            cleanupLegacyPrefsIfNeeded()
            return
        }
        val showsRaw = prefs.getString("shows_json", null)
        if (!showsRaw.isNullOrBlank()) {
            val legacyShows = MiniJson.parseObjectsArray(showsRaw).mapNotNull { sm ->
                val feedUrl = sm["feedUrl"]?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val title = sm["title"]?.takeIf { it.isNotBlank() } ?: feedUrl
                val epsKey = "episodes:" + feedKey(feedUrl)
                val epsMaps = MiniJson.parseObjectsArray(prefs.getString(epsKey, "[]") ?: "[]")
                val episodes = epsMaps.mapNotNull { em ->
                    val id = em["id"]?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                    val epTitle = em["title"]?.takeIf { it.isNotBlank() } ?: "Episode"
                    val audioUrl = em["audioUrl"].orEmpty()
                    val summary = em["summary"].orEmpty()
                    PodcastEpisode(
                        id = id,
                        feedUrl = feedUrl,
                        showTitle = title,
                        title = epTitle,
                        audioUrl = audioUrl,
                        pubDate = em["pubDate"].orEmpty(),
                        durationSeconds = em["durationSeconds"]?.toIntOrNull() ?: 0,
                        summary = summary,
                        transcriptUrl = em["transcriptUrl"].orEmpty(),
                        chapters = PodcastEngine.parseShowNoteTimestamps(summary),
                        imageUrl = sm["imageUrl"].orEmpty(),
                    )
                }
                PodcastShow(
                    feedUrl = feedUrl,
                    title = title,
                    author = sm["author"].orEmpty(),
                    description = sm["description"].orEmpty(),
                    imageUrl = sm["imageUrl"].orEmpty(),
                    lastRefreshedMs = sm["lastRefreshedMs"]?.toLongOrNull() ?: 0L,
                    episodes = episodes,
                )
            }
            for (show in legacyShows) db.upsertShow(show, followed = true)
        }
        prefs.edit().putBoolean("migrated_sqlite_v1", true).apply()
        cleanupLegacyPrefsIfNeeded()
    }

    private fun cleanupLegacyPrefsIfNeeded() {
        if (!prefs.getBoolean("migrated_sqlite_v1", false) || prefs.getBoolean("cleaned_legacy_v1", false)) return
        val ed = prefs.edit().remove("shows_json").putBoolean("cleaned_legacy_v1", true)
        for (k in prefs.all.keys) {
            if (k.startsWith("episodes:")) ed.remove(k)
        }
        ed.apply()
    }

    fun loadShows(): List<PodcastShow> = db.loadShows(followedOnly = true)

    fun loadShow(feedUrl: String): PodcastShow? = db.loadShow(feedUrl)

    fun isFollowing(feedUrl: String): Boolean = db.isFollowing(feedUrl)

    fun saveShow(show: PodcastShow) {
        val existing = db.loadShow(show.feedUrl)
        val merged = PodcastEngine.mergeShowRefresh(existing, show)
        db.upsertShow(merged, followed = true)
    }

    fun cachePreviewShow(show: PodcastShow) {
        val existing = db.loadShow(show.feedUrl)
        val merged = PodcastEngine.mergeShowRefresh(existing, show)
        db.upsertShow(merged, followed = db.isFollowing(show.feedUrl))
    }

    fun unsubscribe(feedUrl: String) {
        db.setFollowed(feedUrl, followed = false)
    }

    fun touchShowRefreshed(feedUrl: String) {
        db.touchShowRefreshed(feedUrl)
    }

    fun staleFollowedShows(staleMs: Long = PodcastLibraryLogic.DEFAULT_REFRESH_STALE_MS): List<PodcastShow> =
        loadShows().filter { PodcastLibraryLogic.isFeedStale(it.lastRefreshedMs, staleMs) }

    fun findEpisodeById(episodeId: String): PodcastEpisode? = db.findEpisodeById(episodeId)

    fun searchLocalEpisodes(query: String, limit: Int = 40): List<PodcastEpisode> =
        if (query.isBlank()) emptyList() else db.searchEpisodes(query, limit)

    fun savedEpisodeIds(): Set<String> {
        savedIdsCache?.let { return it }
        val loaded = db.savedEpisodeIds()
        savedIdsCache = loaded
        return loaded
    }

    fun isSaved(episodeId: String): Boolean = episodeId in savedEpisodeIds()

    fun toggleSaved(episode: PodcastEpisode): Boolean {
        val next = !isSaved(episode.id)
        db.setSaved(episode.id, next)
        savedIdsCache = savedIdsCache?.let { cur -> if (next) cur + episode.id else cur - episode.id }
        return next
    }

    fun savedEpisodes(): List<PodcastEpisode> = db.savedEpisodes()

    fun playlists(): List<PodcastPlaylist> = db.playlists()
    fun createPlaylist(name: String): PodcastPlaylist = db.createPlaylist(name)
    fun renamePlaylist(playlistId: String, name: String) = db.renamePlaylist(playlistId, name)
    fun deletePlaylist(playlistId: String) = db.deletePlaylist(playlistId)
    fun addEpisodeToPlaylist(playlistId: String, episodeId: String) = db.addEpisodeToPlaylist(playlistId, episodeId)
    fun removeEpisodeFromPlaylist(playlistId: String, episodeId: String) = db.removeEpisodeFromPlaylist(playlistId, episodeId)
    fun playlistEpisodes(playlistId: String): List<PodcastEpisode> = db.playlistEpisodes(playlistId)

    fun recordHistory(episode: PodcastEpisode, posMs: Long, durMs: Long) =
        db.recordHistory(episode, posMs, durMs)

    fun listeningHistory(limit: Int = 60): List<PodcastHistoryEntry> = db.listeningHistory(limit)
    fun clearHistory() = db.clearHistory()

    fun getCachedDiscovery(cacheKey: String): List<DiscoveredPodcast>? = db.getCachedDiscovery(cacheKey)
    fun putCachedDiscovery(cacheKey: String, items: List<DiscoveredPodcast>, ttlMs: Long = PodcastLibraryLogic.DISCOVERY_CACHE_TTL_MS) =
        db.putCachedDiscovery(cacheKey, items, ttlMs)

    fun isPlayed(episodeId: String): Boolean = prefs.getBoolean("played:$episodeId", false)
    fun setPlayed(episodeId: String, played: Boolean) {
        val ed = prefs.edit().putBoolean("played:$episodeId", played)
        if (played) ed.remove("pos:$episodeId")
        ed.apply()
    }

    fun positionMs(episodeId: String): Long = prefs.getLong("pos:$episodeId", 0L)
    fun durationMs(episodeId: String, fallbackSeconds: Int = 0): Long =
        prefs.getLong("dur:$episodeId", fallbackSeconds * 1000L)

    fun saveProgress(episodeId: String, posMs: Long, durMs: Long) {
        prefs.edit()
            .putLong("pos:$episodeId", posMs.coerceAtLeast(0L))
            .apply { if (durMs > 0L) putLong("dur:$episodeId", durMs) }
            .putLong("opened:$episodeId", System.currentTimeMillis())
            .putString("active_episode", episodeId)
            .apply()
    }

    fun lastOpened(episodeId: String): Long = prefs.getLong("opened:$episodeId", 0L)
    fun activeEpisodeId(): String? = prefs.getString("active_episode", null)

    var speed: Float
        get() = prefs.getFloat("speed", 1.0f).coerceIn(0.75f, 2.5f)
        set(v) { prefs.edit().putFloat("speed", v.coerceIn(0.75f, 2.5f)).apply() }

    var skipSilence: Boolean
        get() = prefs.getBoolean("skip_silence", false)
        set(v) { prefs.edit().putBoolean("skip_silence", v).apply() }

    fun introSkipSeconds(feedUrl: String): Int =
        prefs.getInt("intro_skip:" + feedKey(feedUrl), 0).coerceIn(0, 600)

    fun setIntroSkipSeconds(feedUrl: String, seconds: Int) {
        prefs.edit().putInt("intro_skip:" + feedKey(feedUrl), seconds.coerceIn(0, 600)).apply()
    }

    fun outroSkipSeconds(feedUrl: String): Int =
        prefs.getInt("outro_skip:" + feedKey(feedUrl), 0).coerceIn(0, 600)

    fun setOutroSkipSeconds(feedUrl: String, seconds: Int) {
        prefs.edit().putInt("outro_skip:" + feedKey(feedUrl), seconds.coerceIn(0, 600)).apply()
    }

    fun loadSnips(episodeId: String? = null): List<PodcastSnip> {
        val all = PodcastEngine.decodeSnips(prefs.getString("podcast_snips_json", null))
        return if (episodeId == null) all else all.filter { it.episodeId == episodeId }.sortedBy(PodcastSnip::positionMs)
    }

    fun addSnip(snip: PodcastSnip) {
        val all = loadSnips() + snip
        prefs.edit().putString("podcast_snips_json", PodcastEngine.encodeSnips(all)).apply()
    }

    fun removeSnip(snipId: String) {
        val remaining = loadSnips().filterNot { it.id == snipId }
        prefs.edit().putString("podcast_snips_json", PodcastEngine.encodeSnips(remaining)).apply()
    }

    var downloadRetentionLimit: Int
        get() = prefs.getInt("retention_limit", 20).coerceIn(5, 100)
        set(v) { prefs.edit().putInt("retention_limit", v.coerceIn(5, 100)).apply() }

    fun queueIds(): List<String> =
        prefs.getString("queue_ids", "").orEmpty().split(',').filter(String::isNotBlank)

    fun setQueueIds(ids: List<String>) {
        prefs.edit().putString("queue_ids", ids.distinct().joinToString(",")).apply()
    }

    fun enqueue(episodeId: String, playNext: Boolean = false) {
        val cur = queueIds().toMutableList()
        cur.remove(episodeId)
        if (playNext) cur.add(0, episodeId) else cur.add(episodeId)
        setQueueIds(cur)
    }

    fun removeFromQueue(episodeId: String) {
        setQueueIds(queueIds().filterNot { it == episodeId })
    }

    private fun ensureDownloadMap(): Map<String, File> {
        downloadMapCache?.let { return it }
        val map = linkedMapOf<String, File>()
        downloadsDir.listFiles()?.forEach { f ->
            if (f.isFile && !f.name.endsWith(".part") && f.length() > 128) {
                map[f.nameWithoutExtension] = f
            }
        }
        downloadMapCache = map
        return map
    }

    fun downloadedEpisodeIds(): Set<String> = ensureDownloadMap().keys

    fun downloadedFile(episodeId: String): File? =
        ensureDownloadMap()[episodeId]?.takeIf { it.isFile && it.length() > 128 }

    fun allDownloadedFiles(): List<File> =
        ensureDownloadMap().values.filter { it.isFile && it.length() > 128 }

    fun deleteDownload(episodeId: String) {
        downloadsDir.listFiles()?.filter { it.nameWithoutExtension == episodeId }?.forEach(File::delete)
        downloadMapCache = null
    }

    fun clearPlayedDownloads(): Int {
        var removed = 0
        for (file in allDownloadedFiles()) {
            if (isPlayed(file.nameWithoutExtension) && file.delete()) removed++
        }
        if (removed > 0) downloadMapCache = null
        return removed
    }

    fun downloadEpisode(
        episode: PodcastEpisode,
        cancelled: AtomicBoolean,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ): File {
        downloadedFile(episode.id)?.let { return it }
        require(episode.downloadPermitted && PodcastEngine.isDownloadPermittedByPublisher(episode.audioUrl, episode.audioMimeType)) {
            "Offline download is not permitted for this stream-only episode."
        }
        val ext = guessAudioExtension(episode.audioUrl)
        val tmp = File(downloadsDir, "${episode.id}.part")
        val target = File(downloadsDir, "${episode.id}.$ext")
        val conn = (URL(episode.audioUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 12_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "InkFramePodcasts/1.0")
        }
        try {
            require(conn.responseCode in 200..299) { "Audio host returned HTTP ${conn.responseCode}." }
            val cacheControl = conn.getHeaderField("Cache-Control").orEmpty()
            val contentType = conn.contentType.orEmpty()
            require(PodcastEngine.isDownloadPermittedByPublisher(episode.audioUrl, contentType, cacheControl)) {
                "Publisher prohibits offline caching for this episode (stream directly instead)."
            }
            val total = conn.contentLengthLong
            conn.inputStream.use { input ->
                FileOutputStream(tmp).use { out ->
                    val buf = ByteArray(32 * 1024)
                    var copied = 0L
                    while (true) {
                        if (cancelled.get()) throw InterruptedException("Download cancelled")
                        val n = input.read(buf)
                        if (n < 0) break
                        copied += n
                        require(copied <= MAX_EPISODE_BYTES) { "Episode exceeds 400 MB safety limit." }
                        out.write(buf, 0, n)
                        onProgress(copied, total)
                    }
                }
            }
            if (target.exists()) target.delete()
            check(tmp.renameTo(target)) { "Could not finalize downloaded episode." }
            downloadMapCache = null
            enforceRetentionLimit(keepId = episode.id)
            downloadMapCache = null
            return target
        } catch (e: Exception) {
            tmp.delete()
            throw e
        } finally {
            conn.disconnect()
        }
    }

    private fun enforceRetentionLimit(keepId: String) {
        val limit = downloadRetentionLimit
        val files = allDownloadedFiles().sortedBy { it.lastModified() }
        if (files.size <= limit) return
        var excess = files.size - limit
        // Prune played downloads first, oldest first
        for (f in files) {
            if (excess <= 0) break
            val id = f.nameWithoutExtension
            if (id != keepId && isPlayed(id) && f.delete()) excess--
        }
        for (f in files) {
            if (excess <= 0) break
            val id = f.nameWithoutExtension
            if (id != keepId && f.delete()) excess--
        }
    }

    private fun guessAudioExtension(url: String): String {
        val path = url.substringBefore('?').substringBefore('#')
        val ext = path.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return if (ext in setOf("mp3", "m4a", "m4b", "aac", "ogg", "opus", "wav", "flac")) ext else "mp3"
    }

    private fun feedKey(url: String): String {
        val d = MessageDigest.getInstance("SHA-256").digest(url.trim().lowercase(Locale.ROOT).toByteArray())
        return d.take(10).joinToString("") { "%02x".format(it) }
    }

    companion object {
        const val PREFS_NAME = "inkframe-podcasts"
        private const val MAX_EPISODE_BYTES = 400L * 1024 * 1024
        @Volatile private var savedIdsCache: Set<String>? = null
        @Volatile private var downloadMapCache: Map<String, File>? = null
    }
}
