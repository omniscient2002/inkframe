package dev.inkframe

import android.content.Context
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale

internal data class FeedArticle(
    val id: String,
    val feedUrl: String,
    val feedTitle: String,
    val title: String,
    val link: String,
    val author: String = "",
    val pubDate: String = "",
    val excerpt: String = "",
    val contentHtml: String = "",
    val readMinutes: Int = 1,
    val pubEpochMs: Long = 0L,
    val thumbnailUrl: String = "",
    val pillar: String = "",
    val isFullText: Boolean = false,
    val wordCount: Int = 0,
    val cachedOffline: Boolean = false,
)

internal data class FeedSource(
    val feedUrl: String,
    val title: String,
    val siteUrl: String = "",
    val description: String = "",
    val lastRefreshedMs: Long = 0L,
    val articles: List<FeedArticle> = emptyList(),
    val pillar: String = "",
    val contentPolicy: String = "",
    val licenseNote: String = "",
    val etag: String = "",
    val lastModified: String = "",
    val lastError: String = "",
    val isPreloaded: Boolean = false,
)

internal data class FeedFetchResult(
    val notModified: Boolean,
    val source: FeedSource? = null,
)

internal data class CuratedFeed(
    val title: String,
    val category: String,
    val feedUrl: String,
)

/**
 * Pure-Kotlin RSS 2.0 / Atom / RDF parser with HTTP 307/308 redirect & conditional GET
 * (`ETag` / `Last-Modified` / `304 Not Modified`), multi-format thumbnail extraction,
 * authentic publisher summary cleaning (zero fabrication), deduplicating merger, and
 * OPML 2.0 export powering Inkframe's Essential Daily Reading & Feeds section.
 */
internal object FeedReaderEngine {
    private const val MAX_FEED_BYTES = 5 * 1024 * 1024
    private const val MAX_ARTICLES_PER_FEED = 80
    private const val FULL_TEXT_WORD_THRESHOLD = 320

    val curatedDirectory: List<CuratedFeed> = DailyReadingEngine.allKnownPresets.map { p ->
        CuratedFeed(p.title, "${p.pillar.label} · ${p.contentPolicy.badgeLabel}", p.feedUrl)
    }

    fun normalizeUrl(raw: String): String {
        val t = raw.trim().let {
            when {
                it.startsWith("feed://", true) -> "https://" + it.substring(7)
                !it.contains("://") && '.' in it -> "https://$it"
                else -> it
            }
        }
        val uri = runCatching { URI(t) }.getOrNull()
        require(uri != null && (uri.scheme.equals("https", true) || uri.scheme.equals("http", true)) && !uri.host.isNullOrBlank()) {
            "Enter a valid HTTP or HTTPS RSS/Atom feed URL."
        }
        return t
    }

    fun stableArticleId(feedUrl: String, guid: String?, link: String, title: String): String {
        val key = when {
            !guid.isNullOrBlank() -> "$feedUrl|g|${guid.trim()}"
            link.isNotBlank() -> "$feedUrl|l|${link.substringBefore('#').trim()}"
            else -> "$feedUrl|t|${title.trim().lowercase(Locale.ROOT)}"
        }
        val d = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(StandardCharsets.UTF_8))
        return "art-" + d.take(12).joinToString("") { "%02x".format(it) }
    }

    fun fetchFeed(feedUrl: String): FeedSource =
        fetchFeedConditional(feedUrl).source ?: error("Feed server returned empty response.")

    /**
     * Fetches an RSS/Atom feed politely with explicit 301/302/303/307/308 redirect support
     * and HTTP conditional GET (`If-None-Match` / `If-Modified-Since`) to minimize bandwidth
     * and respect publisher servers.
     */
    fun fetchFeedConditional(
        feedUrl: String,
        etag: String = "",
        lastModified: String = "",
    ): FeedFetchResult {
        val normalized = normalizeUrl(feedUrl)
        var currentUrl = normalized
        var hops = 0
        while (hops < 5) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 15_000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "InkFrameFeeds/1.0 (+https://inkframe.dev)")
                setRequestProperty("Accept", "application/rss+xml, application/atom+xml, application/xml, text/xml, */*")
                if (etag.isNotBlank()) setRequestProperty("If-None-Match", etag)
                if (lastModified.isNotBlank()) setRequestProperty("If-Modified-Since", lastModified)
            }
            try {
                val code = conn.responseCode
                if (code in setOf(301, 302, 303, 307, 308)) {
                    val loc = conn.getHeaderField("Location").orEmpty().trim()
                    require(loc.isNotBlank()) { "Feed redirect missing Location header." }
                    currentUrl = URL(URL(currentUrl), loc).toString()
                    hops++
                    continue
                }
                if (code == HttpURLConnection.HTTP_NOT_MODIFIED) {
                    return FeedFetchResult(notModified = true, source = null)
                }
                if (code == 403 || code == 401) {
                    error("Publisher restricts automated RSS access (HTTP $code). Open directly on publisher site.")
                }
                require(code in 200..299) { "Feed server returned HTTP $code." }
                val respEtag = conn.getHeaderField("ETag").orEmpty().trim()
                val respLastMod = conn.getHeaderField("Last-Modified").orEmpty().trim()
                val xml = conn.inputStream.use { input ->
                    val out = ByteArrayOutputStream(48 * 1024)
                    val buf = ByteArray(16 * 1024)
                    var total = 0
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        total += n
                        require(total <= MAX_FEED_BYTES) { "Feed exceeds 5 MB XML limit." }
                        out.write(buf, 0, n)
                    }
                    String(out.toByteArray(), StandardCharsets.UTF_8)
                }
                val parsed = parseFeedXml(xml, normalized).copy(
                    etag = respEtag.ifBlank { etag },
                    lastModified = respLastMod.ifBlank { lastModified },
                    lastError = "",
                )
                return FeedFetchResult(notModified = false, source = parsed)
            } finally {
                conn.disconnect()
            }
        }
        error("Too many redirects while fetching feed.")
    }

    fun parseFeedXml(xml: String, feedUrl: String, refreshedAtMs: Long = System.currentTimeMillis()): FeedSource {
        val itemPattern = Regex("<(item|entry)\\b[^>]*>([\\s\\S]*?)</\\1\\s*>", RegexOption.IGNORE_CASE)
        val matches = itemPattern.findAll(xml).toList()
        val header = if (matches.isNotEmpty()) xml.substring(0, matches.first().range.first) else xml

        val preset = DailyReadingEngine.presetForUrl(feedUrl)
        val parsedTitle = tagText(header, "title")?.takeIf { it.isNotBlank() }
        val title = preset?.title ?: parsedTitle
            ?: runCatching { URI(feedUrl).host.orEmpty().removePrefix("www.") }.getOrDefault("Feed")
        val siteUrl = (atomAlternateLink(header) ?: tagText(header, "link")).orEmpty().trim()
            .ifBlank { preset?.siteUrl.orEmpty() }
        val desc = (tagText(header, "description") ?: tagText(header, "subtitle")).orEmpty()
            .let(::stripHtmlToPlain).take(320)
        val pillar = (preset?.pillar ?: DailyReadingEngine.inferPillar(feedUrl, title)).id
        val policy = (preset?.contentPolicy ?: DailyReadingEngine.policyForUrl(feedUrl)).id
        val licenseNote = preset?.licenseNote ?: DailyReadingEngine.licenseNoteFor(feedUrl, siteUrl)

        val seen = HashSet<String>()
        val articles = mutableListOf<FeedArticle>()

        for (m in matches) {
            if (articles.size >= MAX_ARTICLES_PER_FEED) break
            val block = m.groupValues[2]
            val artTitle = tagText(block, "title")?.takeIf { it.isNotBlank() } ?: continue
            val link = (atomAlternateLink(block) ?: tagText(block, "link")).orEmpty().trim()
            val guid = tagText(block, "guid") ?: tagText(block, "id")
            val id = stableArticleId(feedUrl, guid, link, artTitle)
            if (!seen.add(id)) continue

            val author = (
                tagText(block, "dc:creator")
                    ?: Regex("<author\\b[^>]*>[\\s\\S]*?<name[^>]*>(.*?)</name>", RegexOption.IGNORE_CASE)
                        .find(block)?.groupValues?.get(1)?.let(::unwrapCdata)?.let(BookFormatConverter::decodeEntities)
                    ?: tagText(block, "author")
                ).orEmpty().replace(Regex("<[^>]+>"), "").trim().take(80)

            val rawPub = (tagText(block, "pubDate") ?: tagText(block, "published") ?: tagText(block, "updated")).orEmpty()
            val pubDate = shortenDate(rawPub)
            val pubEpochMs = PodcastEngine.parsePubEpochMs(rawPub)

            val rawContent = rawTagContent(block, "content:encoded") ?: rawTagContent(block, "content")
            val rawDesc = rawTagContent(block, "description") ?: rawTagContent(block, "summary")
            val rawBody = rawContent ?: rawDesc.orEmpty()

            val thumbnail = extractThumbnailUrl(block, rawContent.orEmpty() + " " + rawDesc.orEmpty())

            val rawBodyText = stripHtmlToPlain(rawBody)
            val looksTruncatedTeaser = rawBodyText.contains("appeared first on", ignoreCase = true) ||
                rawBodyText.endsWith("[…]") ||
                rawBodyText.endsWith("[...]") ||
                rawBodyText.endsWith("Read on Aeon", ignoreCase = true)
            val plainDesc = cleanFeedBoilerplate(stripHtmlToPlain(rawDesc.orEmpty()))
            val plainBody = cleanFeedBoilerplate(rawBodyText)
            val summarySource = if (plainDesc.length >= 40) plainDesc else plainBody
            val excerpt = summarySource.take(260).trim()

            val words = countWords(plainBody)
            val hasFeedFullText = words >= FULL_TEXT_WORD_THRESHOLD && (!looksTruncatedTeaser || words >= 600)
            val sanitizedHtml = sanitizeArticleHtml(rawBody, plainBody).take(64_000)
            val readMin = if (hasFeedFullText) {
                BookAnnotations.estimateMinutesLeft(plainBody).coerceAtLeast(1)
            } else {
                preset?.typicalReadMinutes?.coerceAtLeast(1)
                    ?: BookAnnotations.estimateMinutesLeft(plainBody).coerceAtLeast(1)
            }

            articles += FeedArticle(
                id = id,
                feedUrl = feedUrl,
                feedTitle = title.take(120),
                title = artTitle.take(200),
                link = link,
                author = author,
                pubDate = pubDate,
                excerpt = excerpt,
                contentHtml = sanitizedHtml,
                readMinutes = readMin,
                pubEpochMs = pubEpochMs,
                thumbnailUrl = thumbnail,
                pillar = pillar,
                isFullText = hasFeedFullText,
                wordCount = words,
                cachedOffline = hasFeedFullText,
            )
        }
        return FeedSource(
            feedUrl = feedUrl,
            title = title.take(120),
            siteUrl = siteUrl,
            description = desc,
            lastRefreshedMs = refreshedAtMs,
            articles = articles,
            pillar = pillar,
            contentPolicy = policy,
            licenseNote = licenseNote,
            isPreloaded = preset?.preloadedByDefault == true,
        )
    }

    /**
     * Extracts an authentic article thumbnail URL from RSS/Atom media elements or embedded
     * publisher `<img>` tags without inventing images.
     */
    internal fun extractThumbnailUrl(itemBlock: String, htmlFields: String): String {
        // 1. <media:thumbnail url="..."/>
        for (m in Regex("<media:thumbnail\\b([^>]*)/?>", RegexOption.IGNORE_CASE).findAll(itemBlock)) {
            val url = extractAttrFromAttrs(m.groupValues[1], "url")
            if (isValidImageUrl(url)) return cleanImageUrl(url)
        }
        // 2. <media:content url="..." .../> (skipping empty tags like WIRED's <media:content/>)
        for (m in Regex("<media:content\\b([^>]*)/?>", RegexOption.IGNORE_CASE).findAll(itemBlock)) {
            val attrs = m.groupValues[1]
            val url = extractAttrFromAttrs(attrs, "url")
            val medium = extractAttrFromAttrs(attrs, "medium")
            val type = extractAttrFromAttrs(attrs, "type")
            val looksImage = medium.equals("image", true) || type.startsWith("image/", true) ||
                url.substringBefore('?').lowercase(Locale.ROOT).let {
                    it.endsWith(".jpg") || it.endsWith(".jpeg") || it.endsWith(".png") || it.endsWith(".webp")
                }
            if (looksImage && isValidImageUrl(url)) return cleanImageUrl(url)
        }
        // 3. <enclosure type="image/..." url="..."/>
        for (m in Regex("<enclosure\\b([^>]*)/?>", RegexOption.IGNORE_CASE).findAll(itemBlock)) {
            val attrs = m.groupValues[1]
            val type = extractAttrFromAttrs(attrs, "type")
            val url = extractAttrFromAttrs(attrs, "url")
            if (type.startsWith("image/", true) && isValidImageUrl(url)) return cleanImageUrl(url)
        }
        // 4. First valid <img src="..."> in description/content (handles double-escaped Atom HTML)
        val decodedHtml = BookFormatConverter.decodeEntities(unwrapCdata(htmlFields))
        for (m in Regex("<img\\b([^>]*)/?>", RegexOption.IGNORE_CASE).findAll(decodedHtml)) {
            val url = extractAttrFromAttrs(m.groupValues[1], "src")
            if (isValidImageUrl(url) && !url.contains("1x1") && !url.contains("pixel") && !url.contains("tracker")) {
                return cleanImageUrl(url)
            }
        }
        return ""
    }

    private fun extractAttrFromAttrs(attrs: String, name: String): String {
        val raw = Regex("""\b${Regex.escape(name)}\s*=\s*(["'])(.*?)\1""", RegexOption.IGNORE_CASE)
            .find(attrs)?.groupValues?.get(2).orEmpty()
        // Decode up to twice to handle Atom HTML-escaped `&amp;amp;` query strings cleanly
        return BookFormatConverter.decodeEntities(BookFormatConverter.decodeEntities(raw)).trim()
    }

    private fun isValidImageUrl(url: String): Boolean =
        (url.startsWith("https://", true) || url.startsWith("http://", true)) &&
            !url.endsWith(".svg", true) &&
            !url.contains("gravatar.com/avatar", true)

    private fun cleanImageUrl(url: String): String = url.replace("&amp;", "&").trim()

    private fun cleanFeedBoilerplate(plain: String): String = plain
        .replace(Regex("The post\\s+.+?\\s+appeared first on\\s+[^.]+\\.?", RegexOption.IGNORE_CASE), "")
        .replace(Regex("\\s*-\\s*by\\s+[^\\n]{2,60}\\s*Read on Aeon\\s*$", RegexOption.IGNORE_CASE), "")
        .replace(Regex("\\s*Read on Aeon\\s*$", RegexOption.IGNORE_CASE), "")
        .replace(Regex("\\s*Continue reading\\.\\.\\.\\s*$", RegexOption.IGNORE_CASE), "")
        .replace(Regex("[ \\t]+"), " ")
        .replace(Regex("\n{3,}"), "\n\n")
        .trim()

    private fun countWords(text: String): Int {
        if (text.isBlank()) return 0
        var count = 0
        var inWord = false
        for (ch in text) {
            if (ch.isLetterOrDigit()) {
                if (!inWord) { count++; inWord = true }
            } else {
                inWord = false
            }
        }
        return count
    }

    fun mergeFeedRefresh(existing: FeedSource?, refreshed: FeedSource): FeedSource {
        if (existing == null) return refreshed
        val incomingIds = refreshed.articles.mapTo(HashSet()) { it.id }
        val retained = existing.articles.filterNot { it.id in incomingIds }
        return refreshed.copy(
            title = refreshed.title.ifBlank { existing.title },
            siteUrl = refreshed.siteUrl.ifBlank { existing.siteUrl },
            description = refreshed.description.ifBlank { existing.description },
            pillar = refreshed.pillar.ifBlank { existing.pillar },
            contentPolicy = refreshed.contentPolicy.ifBlank { existing.contentPolicy },
            licenseNote = refreshed.licenseNote.ifBlank { existing.licenseNote },
            isPreloaded = existing.isPreloaded || refreshed.isPreloaded,
            articles = (refreshed.articles + retained).take(MAX_ARTICLES_PER_FEED),
        )
    }

    fun exportOpml(sources: List<FeedSource>): String = buildString {
        appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
        appendLine("""<opml version="2.0">""")
        appendLine("""  <head><title>Inkframe Essential Daily Reading &amp; Feeds</title></head>""")
        appendLine("""  <body>""")
        for (src in sources) {
            val t = BookFormatConverter.escapeXml(src.title)
            val u = BookFormatConverter.escapeXml(src.feedUrl)
            val cat = BookFormatConverter.escapeXml(FeedPillar.fromId(src.pillar).label)
            appendLine("""    <outline type="rss" text="$t" title="$t" category="$cat" xmlUrl="$u"/>""")
        }
        appendLine("""  </body>""")
        append("""</opml>""")
    }

    private fun sanitizeArticleHtml(rawHtml: String, plainFallback: String): String {
        val unwrapped = BookFormatConverter.decodeEntities(unwrapCdata(rawHtml))
        val stripped = unwrapped
            .replace(Regex("<!--[\\s\\S]*?-->"), "")
            .replace(Regex("<(script|style|iframe|object|form|noscript|svg)\\b[^>]*>[\\s\\S]*?</\\1\\s*>", RegexOption.IGNORE_CASE), "")
        val blocks = BookFormatConverter.renderStructuredHtmlBlocks(stripped)
        return blocks.ifBlank { BookFormatConverter.parsePlainText(plainFallback) }
    }

    private fun stripHtmlToPlain(raw: String): String =
        BookFormatConverter.decodeEntities(
            unwrapCdata(raw)
                .replace(Regex("<(script|style)\\b[^>]*>[\\s\\S]*?</\\1\\s*>", RegexOption.IGNORE_CASE), " ")
                .replace(Regex("<(p|br|div|li|h[1-6])\\b[^>]*>", RegexOption.IGNORE_CASE), "\n")
                .replace(Regex("<[^>]+>"), " "),
        ).replace(Regex("[ \\t]+"), " ").replace(Regex("\n{2,}"), "\n\n").trim()

    private fun rawTagContent(xml: String, tag: String): String? =
        Regex("<${Regex.escape(tag)}(?:\\s[^>]*)?>([\\s\\S]*?)</${Regex.escape(tag)}\\s*>", RegexOption.IGNORE_CASE)
            .find(xml)?.groupValues?.get(1)

    private fun tagText(xml: String, tag: String): String? =
        rawTagContent(xml, tag)?.let(::unwrapCdata)?.let(BookFormatConverter::decodeEntities)
            ?.replace(Regex("<[^>]+>"), " ")?.replace(Regex("\\s+"), " ")?.trim()

    private fun atomAlternateLink(xml: String): String? {
        val linkRegex = Regex("<link\\b([^>]*)/?>", RegexOption.IGNORE_CASE)
        var fallback: String? = null
        for (m in linkRegex.findAll(xml)) {
            val attrs = m.groupValues[1]
            val href = Regex("""\bhref\s*=\s*(["'])(.*?)\1""", RegexOption.IGNORE_CASE)
                .find(attrs)?.groupValues?.get(2)?.let(BookFormatConverter::decodeEntities)?.trim()
                ?: continue
            if (!href.startsWith("http://", true) && !href.startsWith("https://", true)) continue
            val rel = Regex("""\brel\s*=\s*(["'])(.*?)\1""", RegexOption.IGNORE_CASE)
                .find(attrs)?.groupValues?.get(2).orEmpty()
            if (rel.equals("alternate", true) || rel.isEmpty()) return href
            if (fallback == null) fallback = href
        }
        return fallback
    }

    private fun unwrapCdata(s: String): String =
        s.trim().replace(Regex("^<!\\[CDATA\\[([\\s\\S]*?)]]>\\s*$"), "$1")

    private fun shortenDate(raw: String): String {
        val clean = raw.replace(Regex("\\s+"), " ").trim()
        if (clean.isEmpty()) return ""
        val rfc = Regex("\\b(\\d{1,2}\\s+[A-Za-z]{3}\\s+\\d{4})\\b").find(clean)?.groupValues?.get(1)
        if (rfc != null) return rfc
        if (clean.length >= 10 && clean[4] == '-' && clean[7] == '-') return clean.substring(0, 10)
        return clean.take(16)
    }
}

/**
 * WAL SQLite-backed store (`feeds.db`) for Essential Daily Reading & RSS subscriptions,
 * bookmarks, chronological reading history, highlights, and offline full-text caching.
 * Preserves full API compatibility with KnowledgeVault, LibrarySearchView, and WorkspaceSnapshot.
 */
internal class FeedStore(private val context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val db = FeedDatabase.get(context)

    init {
        migrateLegacyAndSeedDefaults()
    }

    private fun migrateLegacyAndSeedDefaults() {
        if (!prefs.getBoolean("migrated_sqlite_v1", false)) {
            val raw = prefs.getString("sources_json", null)
            if (!raw.isNullOrBlank()) {
                val legacy = MiniJson.parseObjectsArray(raw).mapNotNull { m ->
                    val url = m["feedUrl"]?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                    val title = m["title"]?.takeIf { it.isNotBlank() } ?: url
                    val artRaw = prefs.getString("articles:" + feedKey(url), "[]") ?: "[]"
                    val articles = MiniJson.parseObjectsArray(artRaw).mapNotNull { am ->
                        val id = am["id"]?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                        val at = am["title"]?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                        val body = prefs.getString("body:$id", null) ?: am["contentHtml"].orEmpty()
                        if (prefs.getBoolean("star:$id", false)) db.setBookmarked(id, true)
                        FeedArticle(
                            id = id,
                            feedUrl = url,
                            feedTitle = title,
                            title = at,
                            link = am["link"].orEmpty(),
                            author = am["author"].orEmpty(),
                            pubDate = am["pubDate"].orEmpty(),
                            excerpt = am["excerpt"].orEmpty(),
                            contentHtml = body,
                            readMinutes = am["readMinutes"]?.toIntOrNull()?.coerceAtLeast(1) ?: 1,
                            pillar = DailyReadingEngine.inferPillar(url, title).id,
                            isFullText = body.length >= 1200,
                            cachedOffline = body.isNotBlank(),
                        )
                    }
                    FeedSource(
                        feedUrl = url,
                        title = title,
                        siteUrl = m["siteUrl"].orEmpty(),
                        description = m["description"].orEmpty(),
                        lastRefreshedMs = m["lastRefreshedMs"]?.toLongOrNull() ?: 0L,
                        articles = articles,
                    )
                }
                for (src in legacy) db.upsertSource(src, subscribed = true)
            }
            prefs.edit().putBoolean("migrated_sqlite_v1", true).apply()
        }
        // Seed Essential Daily Reading preloaded sources ONCE (never re-adds sources user unsubscribed from)
        if (!prefs.getBoolean("seeded_essential_v1", false)) {
            db.seedPreloadedSourcesIfMissing()
            prefs.edit().putBoolean("seeded_essential_v1", true).apply()
        }
        // Purge bulky pre-SQLite JSON blobs once migrated so SharedPreferences stays tiny & fast
        if (prefs.getBoolean("migrated_sqlite_v1", false) && !prefs.getBoolean("cleaned_legacy_v1", false)) {
            val ed = prefs.edit().remove("sources_json").putBoolean("cleaned_legacy_v1", true)
            for (k in prefs.all.keys) {
                if (k.startsWith("articles:") || k.startsWith("body:")) ed.remove(k)
            }
            ed.apply()
        }
    }

    fun loadSources(): List<FeedSource> = db.loadSources(subscribedOnly = true)

    fun loadSourcesLightweight(maxArticlesPerFeed: Int = 25): List<FeedSource> =
        db.loadSourcesLightweight(subscribedOnly = true, maxArticlesPerFeed = maxArticlesPerFeed)

    fun loadSource(feedUrl: String): FeedSource? = db.loadSource(feedUrl)

    fun saveSource(source: FeedSource) {
        val existing = db.loadSource(source.feedUrl)
        val merged = FeedReaderEngine.mergeFeedRefresh(existing, source)
        db.upsertSource(merged, subscribed = true)
    }

    fun markSourceRefreshStatus(feedUrl: String, refreshedMs: Long = System.currentTimeMillis(), errorMessage: String = "") {
        db.markSourceRefreshStatus(feedUrl, refreshedMs, errorMessage)
    }

    fun unsubscribe(feedUrl: String) {
        db.setSubscribed(feedUrl, subscribed = false)
    }

    fun resubscribePreloaded(preset: EssentialFeedPreset) {
        db.upsertSource(
            FeedSource(
                feedUrl = preset.feedUrl,
                title = preset.title,
                siteUrl = preset.siteUrl,
                description = preset.licenseNote,
                pillar = preset.pillar.id,
                contentPolicy = preset.contentPolicy.id,
                licenseNote = preset.licenseNote,
                isPreloaded = preset.preloadedByDefault,
            ),
            subscribed = true,
            isPreloaded = preset.preloadedByDefault,
        )
    }

    fun unsubscribedPreloadedSources(): List<EssentialFeedPreset> = db.unsubscribedPreloadedSources()

    fun staleSources(staleMs: Long = DailyReadingEngine.AUTO_REFRESH_STALE_MS): List<FeedSource> =
        loadSourcesLightweight(maxArticlesPerFeed = 1).filter { DailyReadingEngine.isFeedStale(it.lastRefreshedMs, staleMs) }

    fun saveFullArticleBody(articleId: String, xhtml: String, readMinutes: Int = 1, wordCount: Int = 0) {
        val plain = xhtml.replace(Regex("<[^>]+>"), " ")
        val computedMin = if (readMinutes > 1) readMinutes else BookAnnotations.estimateMinutesLeft(plain).coerceAtLeast(1)
        val computedWords = if (wordCount > 0) wordCount else plain.trim().split(Regex("\\s+")).count { it.isNotBlank() }
        db.saveFullArticleBody(articleId, xhtml, computedMin, computedWords)
    }

    fun findArticleById(articleId: String): FeedArticle? = db.findArticleById(articleId)

    fun isRead(articleId: String): Boolean = prefs.getBoolean("read:$articleId", false)
    fun setRead(articleId: String, read: Boolean) {
        prefs.edit().putBoolean("read:$articleId", read).apply()
    }

    fun readArticleIds(articles: List<FeedArticle>): Set<String> =
        articles.mapNotNullTo(HashSet()) { if (isRead(it.id)) it.id else null }

    fun bookmarkedIds(): Set<String> {
        bookmarkedCache?.let { return it }
        val loaded = db.bookmarkedIds()
        bookmarkedCache = loaded
        return loaded
    }

    fun isStarred(articleId: String): Boolean = articleId in bookmarkedIds()

    fun setStarred(articleId: String, starred: Boolean) {
        db.setBookmarked(articleId, starred)
        bookmarkedCache = bookmarkedCache?.let { cur -> if (starred) cur + articleId else cur - articleId }
    }

    fun bookmarkedArticles(): List<FeedArticle> = db.bookmarkedArticles()

    fun recordHistory(article: FeedArticle) {
        db.recordHistory(article)
    }

    fun readingHistory(limit: Int = 80): List<FeedHistoryEntry> = db.readingHistory(limit)
    fun clearHistory() = db.clearHistory()

    fun markAllRead(feedUrl: String? = null) {
        val ed = prefs.edit()
        for (src in loadSources()) {
            if (feedUrl != null && !src.feedUrl.equals(feedUrl, true)) continue
            src.articles.forEach { ed.putBoolean("read:${it.id}", true) }
        }
        ed.apply()
    }

    fun allArticles(): List<FeedArticle> = loadSources().flatMap(FeedSource::articles)
    fun unreadCount(): Int = db.allSubscribedArticleIds().count { !isRead(it) }

    var autoRefreshEnabled: Boolean
        get() = prefs.getBoolean("auto_refresh", true)
        set(v) { prefs.edit().putBoolean("auto_refresh", v).apply() }

    fun loadHighlights(articleId: String): List<BookAnnotation> =
        BookAnnotations.decodeJson(prefs.getString("hl:$articleId", null))

    fun saveHighlights(articleId: String, items: List<BookAnnotation>) {
        prefs.edit().putString("hl:$articleId", BookAnnotations.encodeJson(items)).apply()
    }

    fun allArticleHighlights(): List<Pair<FeedArticle, BookAnnotation>> {
        val result = mutableListOf<Pair<FeedArticle, BookAnnotation>>()
        for ((key, value) in prefs.all) {
            if (!key.startsWith("hl:")) continue
            val raw = value as? String ?: continue
            if (raw.isBlank() || raw == "[]") continue
            val highlights = BookAnnotations.decodeJson(raw)
            if (highlights.isEmpty()) continue
            val articleId = key.removePrefix("hl:")
            val article = db.findArticleById(articleId) ?: continue
            for (hl in highlights) {
                result += article to hl
            }
        }
        return result
    }

    private fun feedKey(url: String): String {
        val d = MessageDigest.getInstance("SHA-256").digest(url.trim().lowercase(Locale.ROOT).toByteArray())
        return d.take(10).joinToString("") { "%02x".format(it) }
    }

    companion object {
        const val PREFS_NAME = "inkframe-feeds"
        @Volatile private var bookmarkedCache: Set<String>? = null
    }
}
