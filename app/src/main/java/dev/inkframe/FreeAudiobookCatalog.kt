package dev.inkframe

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

internal data class FreeAudiobook(
    val id: String,
    val title: String,
    val author: String,
    val durationLabel: String,
    val durationSeconds: Int,
    val sectionsCount: Int,
    val rssUrl: String,
    val genre: String,
    val description: String = "",
) {
    val shelfTitle: String
        get() = if (author.isNotBlank() && !title.contains(author, ignoreCase = true)) {
            "$title — $author"
        } else {
            title
        }.take(200)
}

internal data class FreeAudiobookChapter(
    val title: String,
    val audioUrl: String,
    val durationMs: Int,
)

/**
 * Pure-Kotlin LibriVox public-domain (CC0) audiobook catalog, search API client,
 * RSS chapter extractor, and native Inkframe `.audioalbum` offline downloader.
 *
 * All recordings are volunteer-read public-domain works from LibriVox / Internet Archive (CC0).
 */
internal object FreeAudiobookCatalog {
    private const val USER_AGENT = "InkframeAudiobooks/1.0 (+https://inkframe.dev)"
    private const val MAX_CHAPTER_BYTES = 160L * 1024L * 1024L
    private const val MAX_ALBUM_BYTES = 900L * 1024L * 1024L

    val genres = listOf("Featured", "India & Spirit", "Fiction", "Mystery", "Sci-Fi", "Philosophy", "Adventure", "Short (< 5h)")

    /**
     * 27 live-verified public-domain English audiobooks from LibriVox (CC0),
     * including Indian & global literary classics.
     */
    val featured: List<FreeAudiobook> = listOf(
        FreeAudiobook(
            id = "314",
            title = "Adventures of Sherlock Holmes",
            author = "Sir Arthur Conan Doyle",
            durationLabel = "10h 18m",
            durationSeconds = 37_079,
            sectionsCount = 12,
            rssUrl = "https://librivox.org/rss/314",
            genre = "Mystery",
            description = "Twelve classic Baker Street mysteries including A Scandal in Bohemia and The Speckled Band.",
        ),
        FreeAudiobook(
            id = "253",
            title = "Pride and Prejudice",
            author = "Jane Austen",
            durationLabel = "13h 07m",
            durationSeconds = 47_204,
            sectionsCount = 37,
            rssUrl = "https://librivox.org/rss/253",
            genre = "Fiction",
            description = "Elizabeth Bennet and Mr. Darcy navigate wit, family, and society in Regency England.",
        ),
        FreeAudiobook(
            id = "3745",
            title = "Gitanjali",
            author = "Rabindranath Tagore",
            durationLabel = "1h 40m",
            durationSeconds = 6_033,
            sectionsCount = 11,
            rssUrl = "https://librivox.org/rss/3745",
            genre = "India & Spirit",
            description = "Rabindranath Tagore's Nobel Prize-winning song offerings of devotion, nature, and wonder.",
        ),
        FreeAudiobook(
            id = "1497",
            title = "The Bhagavad Gita",
            author = "Sir Edwin Arnold (trans.)",
            durationLabel = "2h 55m",
            durationSeconds = 10_493,
            sectionsCount = 19,
            rssUrl = "https://librivox.org/rss/1497",
            genre = "India & Spirit",
            description = "The timeless dialogue on duty, inner clarity, and wisdom from the Mahabharata.",
        ),
        FreeAudiobook(
            id = "2027",
            title = "Siddhartha",
            author = "Hermann Hesse",
            durationLabel = "5h 06m",
            durationSeconds = 18_376,
            sectionsCount = 12,
            rssUrl = "https://librivox.org/rss/2027",
            genre = "India & Spirit",
            description = "A poetic journey of self-discovery along the rivers and forests of ancient India.",
        ),
        FreeAudiobook(
            id = "662",
            title = "The Jungle Book",
            author = "Rudyard Kipling",
            durationLabel = "5h 02m",
            durationSeconds = 18_149,
            sectionsCount = 11,
            rssUrl = "https://librivox.org/rss/662",
            genre = "India & Spirit",
            description = "Beloved tales of Mowgli, Baloo, Bagheera, and Rikki-Tikki-Tavi in the Indian jungle.",
        ),
        FreeAudiobook(
            id = "381",
            title = "Frankenstein, or The Modern Prometheus",
            author = "Mary Wollstonecraft Shelley",
            durationLabel = "8h 17m",
            durationSeconds = 29_808,
            sectionsCount = 22,
            rssUrl = "https://librivox.org/rss/381",
            genre = "Sci-Fi",
            description = "Victor Frankenstein's creation sparks the foundational work of Gothic science fiction.",
        ),
        FreeAudiobook(
            id = "1095",
            title = "Meditations",
            author = "Marcus Aurelius",
            durationLabel = "6h 59m",
            durationSeconds = 25_160,
            sectionsCount = 15,
            rssUrl = "https://librivox.org/rss/1095",
            genre = "Philosophy",
            description = "Private Stoic reflections on clarity, resilience, and duty written by the Roman emperor.",
        ),
        FreeAudiobook(
            id = "119",
            title = "The Art of War",
            author = "Sun Tzu",
            durationLabel = "1h 12m",
            durationSeconds = 4_334,
            sectionsCount = 7,
            rssUrl = "https://librivox.org/rss/119",
            genre = "Philosophy",
            description = "The timeless treatise on strategy, preparation, and winning without needless conflict.",
        ),
        FreeAudiobook(
            id = "817",
            title = "The Time Machine",
            author = "H. G. Wells",
            durationLabel = "4h 09m",
            durationSeconds = 14_969,
            sectionsCount = 13,
            rssUrl = "https://librivox.org/rss/817",
            genre = "Sci-Fi",
            description = "A Victorian inventor travels to the year 802,701 AD and witnesses humanity's distant future.",
        ),
        FreeAudiobook(
            id = "436",
            title = "The War of the Worlds",
            author = "H. G. Wells",
            durationLabel = "6h 43m",
            durationSeconds = 24_200,
            sectionsCount = 27,
            rssUrl = "https://librivox.org/rss/436",
            genre = "Sci-Fi",
            description = "Mysterious cylinders fall on Surrey as humanity faces a sudden Martian invasion.",
        ),
        FreeAudiobook(
            id = "665",
            title = "Twenty Thousand Leagues Under the Sea",
            author = "Jules Verne",
            durationLabel = "16h 30m",
            durationSeconds = 59_409,
            sectionsCount = 47,
            rssUrl = "https://librivox.org/rss/665",
            genre = "Sci-Fi",
            description = "Join Captain Nemo aboard the Nautilus on an unforgettable deep-sea expedition.",
        ),
        FreeAudiobook(
            id = "200",
            title = "Alice's Adventures in Wonderland",
            author = "Lewis Carroll",
            durationLabel = "2h 59m",
            durationSeconds = 10_731,
            sectionsCount = 12,
            rssUrl = "https://librivox.org/rss/200",
            genre = "Fiction",
            description = "Follow the White Rabbit into Wonderland's unforgettable world of riddles and whimsy.",
        ),
        FreeAudiobook(
            id = "527",
            title = "The Metamorphosis",
            author = "Franz Kafka",
            durationLabel = "2h 34m",
            durationSeconds = 9_265,
            sectionsCount = 3,
            rssUrl = "https://librivox.org/rss/527",
            genre = "Fiction",
            description = "Gregor Samsa wakes one morning transformed, unraveling family duty and alienation.",
        ),
        FreeAudiobook(
            id = "16103",
            title = "The Great Gatsby",
            author = "F. Scott Fitzgerald",
            durationLabel = "5h 45m",
            durationSeconds = 20_732,
            sectionsCount = 10,
            rssUrl = "https://librivox.org/rss/16103",
            genre = "Fiction",
            description = "Dramatic full-cast public-domain reading of Jazz Age ambition on Long Island.",
        ),
        FreeAudiobook(
            id = "365",
            title = "The Picture of Dorian Gray",
            author = "Oscar Wilde",
            durationLabel = "6h 12m",
            durationSeconds = 22_292,
            sectionsCount = 13,
            rssUrl = "https://librivox.org/rss/365",
            genre = "Mystery",
            description = "A young man stays forever youthful while his hidden portrait bears the cost of every choice.",
        ),
        FreeAudiobook(
            id = "271",
            title = "Dracula",
            author = "Bram Stoker",
            durationLabel = "16h 31m",
            durationSeconds = 59_469,
            sectionsCount = 27,
            rssUrl = "https://librivox.org/rss/271",
            genre = "Mystery",
            description = "Jonathan Harker's journey to Transylvania begins literature's defining Gothic thriller.",
        ),
        FreeAudiobook(
            id = "755",
            title = "Crime and Punishment",
            author = "Fyodor Dostoevsky",
            durationLabel = "23h 26m",
            durationSeconds = 84_367,
            sectionsCount = 40,
            rssUrl = "https://librivox.org/rss/755",
            genre = "Fiction",
            description = "Raskolnikov's gripping psychological descent and search for redemption in St. Petersburg.",
        ),
        FreeAudiobook(
            id = "47",
            title = "The Count of Monte Cristo",
            author = "Alexandre Dumas",
            durationLabel = "49h 43m",
            durationSeconds = 178_995,
            sectionsCount = 128,
            rssUrl = "https://librivox.org/rss/47",
            genre = "Adventure",
            description = "Edmond Dantès escapes wrongful imprisonment to carry out literature's grandest reckoning.",
        ),
        FreeAudiobook(
            id = "449",
            title = "Treasure Island",
            author = "Robert Louis Stevenson",
            durationLabel = "7h 30m",
            durationSeconds = 27_008,
            sectionsCount = 26,
            rssUrl = "https://librivox.org/rss/449",
            genre = "Adventure",
            description = "Jim Hawkins, a buried map, and the unforgettable pirate Long John Silver.",
        ),
        FreeAudiobook(
            id = "65",
            title = "The Odyssey",
            author = "Homer",
            durationLabel = "11h 18m",
            durationSeconds = 40_705,
            sectionsCount = 24,
            rssUrl = "https://librivox.org/rss/65",
            genre = "Adventure",
            description = "Odysseus braves monsters, storms, and gods on his ten-year voyage home to Ithaca.",
        ),
        FreeAudiobook(
            id = "133",
            title = "Jane Eyre",
            author = "Charlotte Brontë",
            durationLabel = "20h 36m",
            durationSeconds = 74_196,
            sectionsCount = 39,
            rssUrl = "https://librivox.org/rss/133",
            genre = "Fiction",
            description = "An independent governess uncovers love and secrets inside Thornfield Hall.",
        ),
        FreeAudiobook(
            id = "911",
            title = "Wuthering Heights",
            author = "Emily Brontë",
            durationLabel = "11h 33m",
            durationSeconds = 41_590,
            sectionsCount = 34,
            rssUrl = "https://librivox.org/rss/911",
            genre = "Fiction",
            description = "Fierce devotion and generational rivalry across the windswept Yorkshire moors.",
        ),
        FreeAudiobook(
            id = "2591",
            title = "Great Expectations",
            author = "Charles Dickens",
            durationLabel = "20h 26m",
            durationSeconds = 73_563,
            sectionsCount = 59,
            rssUrl = "https://librivox.org/rss/2591",
            genre = "Fiction",
            description = "Pip's journey from humble forge apprentice to London gentleman.",
        ),
        FreeAudiobook(
            id = "549",
            title = "Walden",
            author = "Henry David Thoreau",
            durationLabel = "14h 17m",
            durationSeconds = 51_472,
            sectionsCount = 23,
            rssUrl = "https://librivox.org/rss/549",
            genre = "Philosophy",
            description = "Reflections on simplicity, solitude, and deliberate living by Walden Pond.",
        ),
        FreeAudiobook(
            id = "2707",
            title = "The Republic",
            author = "Plato",
            durationLabel = "13h 13m",
            durationSeconds = 47_624,
            sectionsCount = 41,
            rssUrl = "https://librivox.org/rss/2707",
            genre = "Philosophy",
            description = "Socrates' foundational inquiry into justice, truth, and the ideal society.",
        ),
        FreeAudiobook(
            id = "753",
            title = "Moby-Dick, or The Whale",
            author = "Herman Melville",
            durationLabel = "24h 38m",
            durationSeconds = 88_670,
            sectionsCount = 44,
            rssUrl = "https://librivox.org/rss/753",
            genre = "Adventure",
            description = "Ishmael sails aboard the Pequod on Captain Ahab's obsessive voyage across the oceans.",
        ),
    )

    fun filterFeatured(genre: String): List<FreeAudiobook> = when (genre) {
        "Featured" -> featured
        "Short (< 5h)" -> featured.filter { it.durationSeconds in 1..(5 * 3600) }
        else -> featured.filter { it.genre.equals(genre, ignoreCase = true) }
    }

    /**
     * LibriVox title prefix search strips leading English articles ("The ", "A ", "An ").
     */
    fun normalizeSearchQuery(raw: String): String =
        raw.trim().replace(Regex("^(?:the|a|an)\\s+", RegexOption.IGNORE_CASE), "").trim()

    fun formatDurationLabel(totalSeconds: Int, fallbackClock: String = ""): String {
        if (totalSeconds > 0) {
            val hours = totalSeconds / 3600
            val mins = (totalSeconds % 3600) / 60
            return when {
                hours > 0 && mins > 0 -> "${hours}h ${mins}m"
                hours > 0 -> "${hours}h"
                else -> "${mins.coerceAtLeast(1)}m"
            }
        }
        return fallbackClock.trim().ifBlank { "Public domain" }
    }

    fun parseDurationClockToMs(raw: String): Int {
        val clean = raw.trim()
        if (clean.isEmpty()) return 0
        val parts = clean.split(':').mapNotNull { it.trim().toLongOrNull() }
        val seconds = when (parts.size) {
            3 -> parts[0] * 3600L + parts[1] * 60L + parts[2]
            2 -> parts[0] * 60L + parts[1]
            1 -> parts[0]
            else -> 0L
        }
        return (seconds * 1000L).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
    }

    fun parseLibriVoxJson(rawJson: String): List<FreeAudiobook> {
        val root = parseJsonValue(rawJson) as? Map<*, *> ?: return emptyList()
        val books = root["books"] as? List<*> ?: return emptyList()
        val seen = HashSet<String>()
        return buildList {
            for (item in books) {
                val obj = item as? Map<*, *> ?: continue
                val id = obj["id"]?.toString()?.trim().orEmpty()
                val title = stripHtml(obj["title"]?.toString().orEmpty()).trim()
                val rss = obj["url_rss"]?.toString()?.trim().orEmpty()
                if (id.isEmpty() || title.isEmpty() || !rss.startsWith("https://", true)) continue
                if (!seen.add(id)) continue
                val authors = obj["authors"] as? List<*>
                val author = (authors?.firstOrNull() as? Map<*, *>)?.let { a ->
                    listOf(a["first_name"]?.toString().orEmpty(), a["last_name"]?.toString().orEmpty())
                        .filter(String::isNotBlank).joinToString(" ").trim()
                }.orEmpty()
                val secs = (obj["totaltimesecs"] as? Number)?.toInt()
                    ?: obj["totaltimesecs"]?.toString()?.toIntOrNull() ?: 0
                val totalTime = obj["totaltime"]?.toString()?.trim().orEmpty()
                val sections = (obj["num_sections"] as? Number)?.toInt()
                    ?: obj["num_sections"]?.toString()?.toIntOrNull() ?: 0
                val desc = stripHtml(obj["description"]?.toString().orEmpty()).take(260)
                val lang = obj["language"]?.toString()?.trim().orEmpty()
                add(
                    FreeAudiobook(
                        id = id,
                        title = title,
                        author = author,
                        durationLabel = formatDurationLabel(secs, totalTime),
                        durationSeconds = secs,
                        sectionsCount = sections,
                        rssUrl = rss,
                        genre = lang.ifBlank { "Public Domain" },
                        description = desc,
                    ),
                )
            }
        }
    }

    private fun parseJsonValue(json: String): Any? {
        var i = 0
        val n = json.length
        fun skipWs() { while (i < n && json[i].isWhitespace()) i++ }
        fun readString(): String {
            if (i >= n || json[i] != '"') return ""
            i++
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
                            json.substring(i, i + 4).toIntOrNull(16)?.let { sb.append(it.toChar()) }
                            i += 4
                        }
                        else -> sb.append(esc)
                    }
                } else sb.append(c)
            }
            return sb.toString()
        }
        fun readAny(): Any? {
            skipWs()
            if (i >= n) return null
            return when (json[i]) {
                '"' -> readString()
                '{' -> {
                    i++
                    val map = linkedMapOf<String, Any?>()
                    while (i < n) {
                        skipWs()
                        if (i >= n || json[i] == '}') { if (i < n) i++; break }
                        if (json[i] == ',') { i++; continue }
                        val k = readString()
                        skipWs()
                        if (i < n && json[i] == ':') i++
                        map[k] = readAny()
                    }
                    map
                }
                '[' -> {
                    i++
                    val list = mutableListOf<Any?>()
                    while (i < n) {
                        skipWs()
                        if (i >= n || json[i] == ']') { if (i < n) i++; break }
                        if (json[i] == ',') { i++; continue }
                        list += readAny()
                    }
                    list
                }
                else -> {
                    val start = i
                    while (i < n && json[i] !in charArrayOf(',', '}', ']', ' ', '\t', '\n', '\r')) i++
                    val tok = json.substring(start, i)
                    when (tok) {
                        "null" -> null
                        "true" -> true
                        "false" -> false
                        else -> tok.toLongOrNull() ?: tok.toDoubleOrNull() ?: tok
                    }
                }
            }
        }
        return runCatching { readAny() }.getOrNull()
    }

    fun parseChaptersRss(xml: String): List<FreeAudiobookChapter> {
        val itemRegex = Regex("<item\\b[^>]*>([\\s\\S]*?)</item>", RegexOption.IGNORE_CASE)
        val encRegex = Regex("""<enclosure\b[^>]*\burl\s*=\s*(["'])(.*?)\1""", RegexOption.IGNORE_CASE)
        val mediaRegex = Regex("""<media:content\b[^>]*\burl\s*=\s*(["'])(.*?)\1""", RegexOption.IGNORE_CASE)
        val titleRegex = Regex("<title\\b[^>]*>([\\s\\S]*?)</title>", RegexOption.IGNORE_CASE)
        val durRegex = Regex("<itunes:duration\\b[^>]*>([\\s\\S]*?)</itunes:duration>", RegexOption.IGNORE_CASE)

        return buildList {
            for ((idx, m) in itemRegex.findAll(xml).withIndex()) {
                val block = m.groupValues[1]
                val rawUrl = (encRegex.find(block)?.groupValues?.get(2)
                    ?: mediaRegex.find(block)?.groupValues?.get(2)).orEmpty()
                    .replace("&amp;", "&").trim()
                if (rawUrl.isEmpty()) continue
                val secureUrl = if (rawUrl.startsWith("http://", true)) {
                    "https://" + rawUrl.substring(7)
                } else {
                    rawUrl
                }
                if (!secureUrl.startsWith("https://", true)) continue
                val rawTitle = titleRegex.find(block)?.groupValues?.get(1).orEmpty()
                val cleanTitle = unwrapCdata(rawTitle).let(::stripHtml).ifBlank { "Chapter ${idx + 1}" }
                val rawDur = durRegex.find(block)?.groupValues?.get(1).orEmpty()
                val durMs = parseDurationClockToMs(unwrapCdata(rawDur))
                add(FreeAudiobookChapter(cleanTitle.take(200), secureUrl, durMs))
            }
        }
    }

    /**
     * Queries LibriVox's official public JSON API by title prefix, falling back to author surname.
     * Note: LibriVox returns HTTP 404 when a query matches zero titles.
     */
    fun searchLibriVox(query: String, limit: Int = 20): List<FreeAudiobook> {
        val cleaned = normalizeSearchQuery(query)
        if (cleaned.length < 2) return featured
        val encoded = URLEncoder.encode(cleaned, "UTF-8")
        val byTitle = fetchJsonOrEmpty("https://librivox.org/api/feed/audiobooks/?title=^$encoded&format=json&limit=$limit")
            .let(::parseLibriVoxJson)
        if (byTitle.size >= 4) return byTitle
        val byAuthor = fetchJsonOrEmpty("https://librivox.org/api/feed/audiobooks/?author=^$encoded&format=json&limit=$limit")
            .let(::parseLibriVoxJson)
        val localMatches = featured.filter {
            it.title.contains(query.trim(), ignoreCase = true) ||
                it.author.contains(query.trim(), ignoreCase = true)
        }
        return (localMatches + byTitle + byAuthor).distinctBy(FreeAudiobook::id).take(limit)
    }

    fun fetchChapters(book: FreeAudiobook): List<FreeAudiobookChapter> {
        val xml = fetchText(book.rssUrl, maxBytes = 2 * 1024 * 1024)
        val chapters = parseChaptersRss(xml)
        require(chapters.isNotEmpty()) { "No playable audio chapters found in this LibriVox feed." }
        return chapters
    }

    /**
     * Downloads every chapter of [book] into Inkframe's native `.audioalbum` format
     * and adds it directly to [LocalShelf] so it plays offline with full chapter controls.
     */
    fun downloadToShelf(
        context: Context,
        book: FreeAudiobook,
        onProgress: (chapterIndex: Int, totalChapters: Int, chapterTitle: String) -> Unit,
        cancelled: AtomicBoolean,
    ): ShelfEntry {
        val chapters = fetchChapters(book)
        val storageId = "media-${UUID.randomUUID()}.${AudioAlbum.EXTENSION}"
        val dir = File(context.filesDir, storageId)
        check(dir.mkdirs()) { "Couldn’t create audiobook storage folder." }
        var saved = false
        try {
            val tracksJson = JSONArray()
            var totalBytes = 0L
            chapters.forEachIndexed { idx, ch ->
                if (cancelled.get() || Thread.currentThread().isInterrupted) throw InterruptedException("Download cancelled")
                onProgress(idx + 1, chapters.size, ch.title)
                val filename = "%04d.mp3".format(Locale.ROOT, idx + 1)
                val outFile = File(dir, filename)
                val written = downloadChapterFile(ch.audioUrl, outFile, cancelled)
                totalBytes += written
                require(totalBytes <= MAX_ALBUM_BYTES) { "Audiobook exceeds offline download size limit." }
                val measuredDuration = runCatching { AudioFormats.trackInfo(outFile).duration }.getOrDefault(0)
                val finalDuration = if (measuredDuration > 0) measuredDuration else ch.durationMs.coerceAtLeast(1_000)
                tracksJson.put(
                    JSONObject()
                        .put("file", filename)
                        .put("title", ch.title)
                        .put("duration", finalDuration),
                )
            }
            if (cancelled.get() || Thread.currentThread().isInterrupted) throw InterruptedException("Download cancelled")
            File(dir, "tracks.json").writeText(
                JSONObject().put("version", 1).put("tracks", tracksJson).toString(),
            )
            val prefs = context.getSharedPreferences("reader", Context.MODE_PRIVATE)
            val shelf = LocalShelf(prefs)
            saved = shelf.add(storageId, book.shelfTitle)
            check(saved) { "Couldn’t register audiobook on your shelf." }
            return ShelfEntry(storageId, book.shelfTitle, 0, -1)
        } finally {
            if (!saved) dir.deleteRecursively()
        }
    }

    private fun downloadChapterFile(url: String, outFile: File, cancelled: AtomicBoolean): Long {
        var current = url
        var redirects = 0
        while (redirects++ < 5) {
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", USER_AGENT)
            }
            try {
                val code = conn.responseCode
                if (code in setOf(301, 302, 303, 307, 308)) {
                    val loc = conn.getHeaderField("Location")?.trim().orEmpty()
                    require(loc.isNotEmpty()) { "Invalid redirect while downloading audio." }
                    current = URL(URL(current), loc).toString()
                    if (current.startsWith("http://", true)) current = "https://" + current.substring(7)
                    continue
                }
                require(code in 200..299) { "Audio server returned HTTP $code" }
                var count = 0L
                conn.inputStream.use { input ->
                    outFile.outputStream().use { output ->
                        val buf = ByteArray(32 * 1024)
                        while (true) {
                            if (cancelled.get() || Thread.currentThread().isInterrupted) throw InterruptedException("Download cancelled")
                            val n = input.read(buf)
                            if (n < 0) break
                            count += n
                            require(count <= MAX_CHAPTER_BYTES) { "Chapter audio file exceeds size limit." }
                            output.write(buf, 0, n)
                        }
                    }
                }
                require(count > 1024L) { "Downloaded chapter audio was empty." }
                return count
            } finally {
                conn.disconnect()
            }
        }
        error("Too many redirects while downloading audiobook chapter.")
    }

    private fun fetchJsonOrEmpty(url: String): String = runCatching {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 12_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "application/json")
        }
        try {
            if (conn.responseCode !in 200..299) return@runCatching ""
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }.getOrDefault("")

    private fun fetchText(url: String, maxBytes: Int): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 12_000
            readTimeout = 15_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", USER_AGENT)
        }
        try {
            require(conn.responseCode in 200..299) { "LibriVox returned HTTP ${conn.responseCode}" }
            return conn.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream(16 * 1024)
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    require(out.size() + n <= maxBytes) { "LibriVox RSS feed too large." }
                    out.write(buf, 0, n)
                }
                out.toString("UTF-8")
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun unwrapCdata(raw: String): String =
        raw.trim().replace(Regex("^<!\\[CDATA\\[([\\s\\S]*?)]]>\\s*$"), "$1").trim()

    private fun stripHtml(raw: String): String =
        BookFormatConverter.decodeEntities(raw.replace(Regex("<[^>]+>"), " "))
            .replace(Regex("\\s+"), " ").trim()
}
