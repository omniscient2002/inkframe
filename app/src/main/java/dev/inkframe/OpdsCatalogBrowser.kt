package dev.inkframe

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.text.TextUtils
import android.util.Base64
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import dev.inkframe.ReaderStyle.dp
import dev.inkframe.ReaderStyle.pressable
import dev.inkframe.ReaderStyle.surface
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.UUID

internal data class OpdsAcquisition(
    val url: String,
    val mimeType: String,
    val extension: String,
    val label: String,
)

internal data class OpdsEntry(
    val id: String,
    val title: String,
    val author: String = "",
    val summary: String = "",
    val navigationUrl: String? = null,
    val acquisitions: List<OpdsAcquisition> = emptyList(),
)

internal data class OpdsFeed(
    val title: String,
    val feedUrl: String,
    val entries: List<OpdsEntry>,
    val nextUrl: String? = null,
)

internal data class OpdsPreset(
    val name: String,
    val subtitle: String,
    val url: String,
)

/**
 * Pure-Kotlin OPDS 1.2 (Atom XML) & OPDS 2.0 (JSON) catalog parser and in-app
 * downloader/importer for Calibre Content Server, Kavita, Komga, Standard Ebooks,
 * and Project Gutenberg OPDS catalogs.
 */
internal object OpdsCatalogBrowser {
    private const val MAX_FEED_BYTES = 5 * 1024 * 1024
    private const val MAX_DOWNLOAD_BYTES = 250L * 1024 * 1024

    val publicPresets = listOf(
        OpdsPreset("Standard Ebooks", "Curated public-domain literature (EPUB)", "https://standardebooks.org/feeds/opds"),
        OpdsPreset("Project Gutenberg", "70,000+ free ebooks via OPDS", "https://m.gutenberg.org/ebooks.opds/"),
    )

    fun extensionForMime(mimeType: String, href: String): String? {
        val m = mimeType.substringBefore(';').trim().lowercase(Locale.ROOT)
        return when {
            m == "application/epub+zip" -> "epub"
            m == "application/pdf" -> "pdf"
            m in setOf("application/vnd.comicbook+zip", "application/x-cbz", "application/cbz") -> "cbz"
            m in setOf("application/vnd.comicbook-rar", "application/x-cbr", "application/cbr") -> "cbr"
            m == "application/x-cb7" -> "cb7"
            m == "application/x-fictionbook+xml" -> "fb2"
            m == "text/plain" -> "txt"
            m == "text/markdown" -> "md"
            else -> {
                val ext = href.substringBefore('?').substringBefore('#').substringAfterLast('.', "").lowercase(Locale.ROOT)
                if (isBookExtension(ext) || isComicExtension(ext)) ext else null
            }
        }
    }

    fun resolveUrl(baseUrl: String, href: String): String? {
        val clean = BookFormatConverter.decodeEntities(href).trim()
        if (clean.isEmpty()) return null
        val resolved = runCatching { URI(baseUrl).resolve(clean) }.getOrNull() ?: return null
        return if (resolved.scheme.equals("https", true) || resolved.scheme.equals("http", true)) {
            resolved.toASCIIString()
        } else null
    }

    fun parseFeed(body: String, feedUrl: String): OpdsFeed {
        val trimmed = body.trimStart()
        return if (trimmed.startsWith("{")) parseOpds2Json(trimmed, feedUrl)
        else parseOpds1Atom(trimmed, feedUrl)
    }

    internal fun parseOpds1Atom(xml: String, feedUrl: String): OpdsFeed {
        val entryPattern = Regex("<entry\\b[^>]*>([\\s\\S]*?)</entry\\s*>", RegexOption.IGNORE_CASE)
        val entryMatches = entryPattern.findAll(xml).toList()
        val header = if (entryMatches.isNotEmpty()) xml.substring(0, entryMatches.first().range.first) else xml
        val feedTitle = tagText(header, "title")?.takeIf { it.isNotBlank() } ?: "OPDS Catalog"
        val nextUrl = findLinkHref(header) { rel, _ -> rel.equals("next", true) }?.let { resolveUrl(feedUrl, it) }

        val entries = entryMatches.mapNotNull { m ->
            val block = m.groupValues[1]
            val title = tagText(block, "title")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val id = tagText(block, "id")?.takeIf { it.isNotBlank() } ?: title
            val author = Regex("<author\\b[^>]*>[\\s\\S]*?<name[^>]*>(.*?)</name>", RegexOption.IGNORE_CASE)
                .find(block)?.groupValues?.get(1)?.let(::cleanText).orEmpty()
            val summary = (tagText(block, "summary") ?: tagText(block, "content")).orEmpty()
                .replace(Regex("<[^>]+>"), " ").replace(Regex("\\s+"), " ").trim().take(400)

            var navUrl: String? = null
            val acquisitions = mutableListOf<OpdsAcquisition>()
            val linkRegex = Regex("<link\\b([^>]*)/?>", RegexOption.IGNORE_CASE)
            for (lm in linkRegex.findAll(block)) {
                val attrs = lm.groupValues[1]
                val href = attr(attrs, "href") ?: continue
                val rel = attr(attrs, "rel").orEmpty()
                val type = attr(attrs, "type").orEmpty()
                val linkTitle = attr(attrs, "title")?.let(BookFormatConverter::decodeEntities).orEmpty()
                val resolved = resolveUrl(feedUrl, href) ?: continue

                val isAcq = rel.contains("acquisition", ignoreCase = true)
                val isNav = "opds-catalog" in type.lowercase(Locale.ROOT) ||
                    rel.equals("subsection", true) ||
                    rel.contains("opds-spec.org/sort", true) ||
                    rel.contains("opds-spec.org/facet", true)

                if (isAcq) {
                    val ext = extensionForMime(type, resolved)
                    if (ext != null) {
                        val fmtLabel = linkTitle.ifBlank { ext.uppercase(Locale.ROOT) }
                        acquisitions += OpdsAcquisition(resolved, type, ext, fmtLabel)
                    }
                } else if (isNav && navUrl == null) {
                    navUrl = resolved
                }
            }
            if (acquisitions.isEmpty() && navUrl == null) return@mapNotNull null
            OpdsEntry(
                id = id,
                title = title.take(180),
                author = author.take(120),
                summary = summary,
                navigationUrl = navUrl,
                acquisitions = acquisitions.distinctBy { it.url },
            )
        }
        return OpdsFeed(feedTitle.take(120), feedUrl, entries, nextUrl)
    }

    internal fun parseOpds2Json(json: String, feedUrl: String): OpdsFeed {
        val feedTitle = Regex(""""metadata"\s*:\s*\{[^{}]*"title"\s*:\s*"((?:\\.|[^"\\])*)"""")
            .find(json)?.groupValues?.get(1)?.replace("\\\"", "\"")?.takeIf { it.isNotBlank() } ?: "OPDS Catalog"
        val entries = mutableListOf<OpdsEntry>()

        // Parse top-level navigation array if present
        extractJsonArraySection(json, "navigation")?.let { navArr ->
            for (obj in MiniJson.parseObjectsArray(navArr)) {
                val href = obj["href"] ?: continue
                val title = obj["title"]?.takeIf { it.isNotBlank() } ?: continue
                val url = resolveUrl(feedUrl, href) ?: continue
                entries += OpdsEntry(id = url, title = title, navigationUrl = url)
            }
        }

        // Parse publications array (supports nested metadata + links)
        extractJsonArraySection(json, "publications")?.let { pubArr ->
            val pubRegex = Regex("""\{\s*"metadata"\s*:\s*\{([\s\S]*?)\}\s*,\s*"links"\s*:\s*(\[[\s\S]*?\])""")
            for (pm in pubRegex.findAll(pubArr)) {
                val meta = pm.groupValues[1]
                val linksArr = pm.groupValues[2]
                val title = Regex(""""title"\s*:\s*"((?:\\.|[^"\\])*)"""")
                    .find(meta)?.groupValues?.get(1)?.replace("\\\"", "\"")?.takeIf { it.isNotBlank() } ?: continue
                val author = Regex(""""author"\s*:\s*(?:"((?:\\.|[^"\\])*)"|\{\s*"name"\s*:\s*"((?:\\.|[^"\\])*)")""")
                    .find(meta)?.let { it.groupValues[1].ifBlank { it.groupValues[2] } }.orEmpty()
                val acquisitions = MiniJson.parseObjectsArray(linksArr).mapNotNull { link ->
                    val href = link["href"] ?: return@mapNotNull null
                    val type = link["type"].orEmpty()
                    val rel = link["rel"].orEmpty()
                    val resolved = resolveUrl(feedUrl, href) ?: return@mapNotNull null
                    val ext = extensionForMime(type, resolved) ?: return@mapNotNull null
                    if (rel.isNotEmpty() && !rel.contains("acquisition", true) && !rel.contains("open-access", true)) {
                        return@mapNotNull null
                    }
                    OpdsAcquisition(resolved, type, ext, ext.uppercase(Locale.ROOT))
                }
                if (acquisitions.isNotEmpty()) {
                    entries += OpdsEntry(
                        id = title + ":" + acquisitions.first().url,
                        title = title,
                        author = author,
                        acquisitions = acquisitions.distinctBy { it.url },
                    )
                }
            }
        }

        val nextUrl = extractJsonArraySection(json, "links")?.let { links ->
            MiniJson.parseObjectsArray(links)
                .firstOrNull { it["rel"].equals("next", true) }
                ?.get("href")?.let { resolveUrl(feedUrl, it) }
        }
        return OpdsFeed(feedTitle, feedUrl, entries, nextUrl)
    }

    private fun extractJsonArraySection(json: String, fieldName: String): String? {
        var i = 0
        val n = json.length
        var braceDepth = 0
        var bracketDepth = 0
        while (i < n) {
            val c = json[i]
            if (c == '"') {
                val startStr = i + 1
                i++
                var esc = false
                while (i < n) {
                    val ch = json[i]
                    if (esc) esc = false
                    else if (ch == '\\') esc = true
                    else if (ch == '"') break
                    i++
                }
                val token = json.substring(startStr, i.coerceAtMost(n))
                i++ // skip closing '"'
                if (braceDepth == 1 && bracketDepth == 0 && token == fieldName) {
                    var j = i
                    while (j < n && json[j].isWhitespace()) j++
                    if (j < n && json[j] == ':') {
                        j++
                        while (j < n && json[j].isWhitespace()) j++
                        if (j < n && json[j] == '[') {
                            val arrStart = j
                            var arrDepth = 0
                            var inStr = false
                            var arrEsc = false
                            for (k in arrStart until n) {
                                val ac = json[k]
                                if (inStr) {
                                    if (arrEsc) arrEsc = false
                                    else if (ac == '\\') arrEsc = true
                                    else if (ac == '"') inStr = false
                                    continue
                                }
                                when (ac) {
                                    '"' -> inStr = true
                                    '[' -> arrDepth++
                                    ']' -> {
                                        arrDepth--
                                        if (arrDepth == 0) return json.substring(arrStart, k + 1)
                                    }
                                }
                            }
                        }
                    }
                }
                continue
            }
            when (c) {
                '{' -> braceDepth++
                '}' -> braceDepth--
                '[' -> bracketDepth++
                ']' -> bracketDepth--
            }
            i++
        }
        return null
    }

    fun fetchFeed(urlString: String, basicAuth: String? = null): OpdsFeed {
        val conn = openSafeConnection(urlString, basicAuth)
        val body = try {
            require(conn.responseCode in 200..299) { "OPDS server returned HTTP ${conn.responseCode}." }
            conn.inputStream.use { input ->
                val out = ByteArrayOutputStream(32 * 1024)
                val buf = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    require(total <= MAX_FEED_BYTES) { "OPDS feed exceeds 5 MB limit." }
                    out.write(buf, 0, n)
                }
                String(out.toByteArray(), StandardCharsets.UTF_8)
            }
        } finally {
            conn.disconnect()
        }
        return parseFeed(body, urlString)
    }

    fun downloadAndImport(
        context: Context,
        entry: OpdsEntry,
        acquisition: OpdsAcquisition,
        basicAuth: String? = null,
    ): ShelfEntry {
        val ext = acquisition.extension.lowercase(Locale.ROOT)
        val ebook = isBookExtension(ext)
        val comic = isComicExtension(ext)
        require(ebook || comic) { "Unsupported OPDS format: .$ext" }

        val storedExt = when {
            ext in ComicArchive.extensions -> "cbz"
            ext in BookFormatConverter.extensions -> "epub"
            else -> ext
        }
        val destName = "media-${UUID.randomUUID()}.$storedExt"
        val destFile = File(context.filesDir, destName)
        val stagedFile = File.createTempFile("opds-dl-", ".$ext", context.cacheDir)
        var saved = false
        try {
            val conn = openSafeConnection(acquisition.url, basicAuth)
            try {
                require(conn.responseCode in 200..299) { "Download returned HTTP ${conn.responseCode}." }
                conn.inputStream.use { input ->
                    FileOutputStream(stagedFile).use { out ->
                        val buf = ByteArray(32 * 1024)
                        var total = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            total += n
                            require(total <= MAX_DOWNLOAD_BYTES) { "File exceeds 250 MB OPDS download limit." }
                            out.write(buf, 0, n)
                        }
                    }
                }
            } finally {
                conn.disconnect()
            }

            when {
                ext in BookFormatConverter.extensions -> BookFormatConverter.toEpub(stagedFile, ext, entry.title, destFile)
                ext in ComicArchive.extensions -> ComicArchive.normalize(stagedFile, ext, destFile)
                else -> stagedFile.copyTo(destFile, overwrite = true)
            }

            val finalTitle = if (ebook) {
                EpubBook(destFile).title?.takeIf { it.isNotBlank() } ?: entry.title
            } else {
                Comic(destFile, entry.title).decode(0, 256, software = true).recycle()
                entry.title
            }
            val shelf = LocalShelf(context.getSharedPreferences("reader", Context.MODE_PRIVATE))
            saved = shelf.add(destName, finalTitle)
            check(saved) { "Could not save downloaded title to shelf." }
            return ShelfEntry(destName, finalTitle, 0, -1)
        } finally {
            stagedFile.delete()
            if (!saved) destFile.delete()
        }
    }

    private fun openSafeConnection(urlString: String, basicAuth: String?): HttpURLConnection {
        val startUri = URI(urlString.trim())
        require(startUri.scheme.equals("https", true) || startUri.scheme.equals("http", true)) {
            "OPDS address must start with https:// or http://"
        }
        var current = urlString.trim()
        repeat(5) {
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 20_000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "InkFrameOPDS/1.0")
                if (!basicAuth.isNullOrBlank()) {
                    val curUri = runCatching { URI(current) }.getOrNull()
                    if (curUri != null && curUri.host.equals(startUri.host, true) && curUri.port == startUri.port) {
                        val encoded = Base64.encodeToString(basicAuth.toByteArray(StandardCharsets.UTF_8), Base64.NO_WRAP)
                        setRequestProperty("Authorization", "Basic $encoded")
                    }
                }
            }
            val code = conn.responseCode
            if (code in setOf(301, 302, 303, 307, 308)) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                val next = loc?.let { resolveUrl(current, it) } ?: error("Invalid redirect from OPDS server.")
                current = next
            } else {
                return conn
            }
        }
        error("Too many redirects from OPDS server.")
    }

    fun openDialog(
        activity: Activity,
        initialUrl: String,
        catalogName: String = "OPDS Catalog",
        basicAuth: String? = null,
        onImported: ((ShelfEntry) -> Unit)? = null,
    ) {
        val history = ArrayDeque<String>()
        var currentUrl = initialUrl
        val statusLabel = activity.homeText("Loading catalog…", 13f, CommunityStyle.muted)
        val listBox = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val backBtn = activity.homeText("‹ Back", 13f, CommunityStyle.accent, "sans-serif-medium").apply {
            setPadding(activity.dp(10), activity.dp(6), activity.dp(10), activity.dp(6))
            background = activity.pressable(CommunityStyle.surfaceAlt, 8)
            visibility = android.view.View.GONE
        }

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(activity.dp(16), activity.dp(8), activity.dp(16), activity.dp(8))
            val topBar = LinearLayout(activity).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(backBtn, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = activity.dp(8) })
                addView(statusLabel, LinearLayout.LayoutParams(0, -2, 1f))
            }
            addView(topBar, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = activity.dp(8) })
            addView(ScrollView(activity).apply {
                addView(listBox)
            }, LinearLayout.LayoutParams(-1, activity.dp(340)))
        }

        lateinit var loadUrl: (String, Boolean) -> Unit

        fun renderFeed(feed: OpdsFeed) {
            listBox.removeAllViews()
            backBtn.visibility = if (history.isEmpty()) android.view.View.GONE else android.view.View.VISIBLE
            statusLabel.text = "${feed.title} · ${feed.entries.size} items"
            if (feed.entries.isEmpty()) {
                listBox.addView(activity.homeText("No readable books or subsections found in this feed.", 14f, CommunityStyle.muted))
                return
            }
            for (entry in feed.entries) {
                val card = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(activity.dp(12), activity.dp(10), activity.dp(12), activity.dp(10))
                    background = activity.pressable(CommunityStyle.surfaceAlt, 10)
                    addView(activity.homeText(entry.title, 15f, CommunityStyle.ink, "sans-serif-medium").apply {
                        maxLines = 2
                        ellipsize = TextUtils.TruncateAt.END
                    })
                    val badge = if (entry.acquisitions.isNotEmpty()) {
                        entry.acquisitions.joinToString(" · ") { it.label }
                    } else "Browse ›"
                    val sub = listOfNotNull(entry.author.takeIf { it.isNotBlank() }, badge).joinToString(" · ")
                    addView(activity.homeText(sub, 12f, CommunityStyle.accent),
                        LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(2) })
                    if (entry.summary.isNotBlank()) {
                        addView(activity.homeText(entry.summary, 12f, CommunityStyle.muted).apply {
                            maxLines = 2
                            ellipsize = TextUtils.TruncateAt.END
                        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(3) })
                    }
                    setOnClickListener {
                        if (entry.acquisitions.isNotEmpty()) {
                            promptDownload(activity, entry, basicAuth, onImported)
                        } else if (entry.navigationUrl != null) {
                            loadUrl(entry.navigationUrl, true)
                        }
                    }
                }
                listBox.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = activity.dp(8) })
            }
            feed.nextUrl?.let { next ->
                val more = activity.homeText("Load next page ›", 14f, CommunityStyle.accent, "sans-serif-medium").apply {
                    gravity = Gravity.CENTER
                    setPadding(activity.dp(12), activity.dp(10), activity.dp(12), activity.dp(10))
                    background = activity.pressable(CommunityStyle.surfaceAlt, 10)
                    setOnClickListener { loadUrl(next, true) }
                }
                listBox.addView(more, LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(4) })
            }
        }

        loadUrl = { url, pushHistory ->
            if (pushHistory) history.addLast(currentUrl)
            currentUrl = url
            statusLabel.text = "Loading catalog…"
            listBox.removeAllViews()
            Thread {
                val res = runCatching { fetchFeed(url, basicAuth) }
                activity.runOnUiThread {
                    if (activity.isDestroyed || activity.isFinishing) return@runOnUiThread
                    res.fold(
                        onSuccess = ::renderFeed,
                        onFailure = { err ->
                            backBtn.visibility = if (history.isEmpty()) android.view.View.GONE else android.view.View.VISIBLE
                            statusLabel.text = err.message ?: "Couldn’t load OPDS feed."
                        },
                    )
                }
            }.start()
        }

        backBtn.setOnClickListener {
            val prev = history.removeLastOrNull() ?: return@setOnClickListener
            loadUrl(prev, false)
        }

        AlertDialog.Builder(activity)
            .setTitle(catalogName)
            .setView(root)
            .setNegativeButton("Close", null)
            .inkShow(DialogPalette.Home)

        loadUrl(initialUrl, false)
    }

    private fun promptDownload(
        activity: Activity,
        entry: OpdsEntry,
        basicAuth: String?,
        onImported: ((ShelfEntry) -> Unit)?,
    ) {
        val labels = entry.acquisitions.map { "Download ${it.label} (.${it.extension})" }.toTypedArray()
        AlertDialog.Builder(activity)
            .setTitle(entry.title)
            .setItems(labels) { _, which ->
                val acq = entry.acquisitions[which]
                activity.inkNotice("Downloading ${entry.title}…", DialogPalette.Book)
                Thread {
                    val res = runCatching { downloadAndImport(activity.applicationContext, entry, acq, basicAuth) }
                    activity.runOnUiThread {
                        if (activity.isDestroyed || activity.isFinishing) return@runOnUiThread
                        res.fold(
                            onSuccess = { imported ->
                                activity.inkNotice("Saved '${imported.displayTitle}' to your library!", DialogPalette.Book, long = true)
                                onImported?.invoke(imported)
                            },
                            onFailure = { err ->
                                activity.inkNotice(err.message ?: "Download failed.", DialogPalette.Book, long = true)
                            },
                        )
                    }
                }.start()
            }
            .setNegativeButton("Cancel", null)
            .inkShow(DialogPalette.Book)
    }

    private fun tagText(xml: String, tag: String): String? =
        Regex("<$tag(?:\\s[^>]*)?>([\\s\\S]*?)</$tag\\s*>", RegexOption.IGNORE_CASE)
            .find(xml)?.groupValues?.get(1)?.let(::cleanText)

    private fun cleanText(raw: String): String =
        BookFormatConverter.decodeEntities(
            raw.trim().replace(Regex("^<!\\[CDATA\\[([\\s\\S]*?)]]>\\s*$"), "$1"),
        ).replace(Regex("\\s+"), " ").trim()

    private fun attr(attrs: String, name: String): String? =
        Regex("""\b${Regex.escape(name)}\s*=\s*(["'])(.*?)\1""", RegexOption.IGNORE_CASE)
            .find(attrs)?.groupValues?.get(2)

    private fun findLinkHref(xml: String, predicate: (rel: String, type: String) -> Boolean): String? {
        val linkRegex = Regex("<link\\b([^>]*)/?>", RegexOption.IGNORE_CASE)
        for (m in linkRegex.findAll(xml)) {
            val attrs = m.groupValues[1]
            val rel = attr(attrs, "rel").orEmpty()
            val type = attr(attrs, "type").orEmpty()
            if (predicate(rel, type)) return attr(attrs, "href")
        }
        return null
    }
}
