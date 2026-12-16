package dev.inkframe

import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import java.time.LocalDate

internal data class ExtractedWebArticle(
    val title: String,
    val author: String?,
    val siteName: String,
    val publishedDate: String?,
    val sourceUrl: String,
    val capturedDate: String,
    val bodyXhtml: String,
    val wordCount: Int,
)

/**
 * Fetches any HTTP/HTTPS web article, isolates the primary readable prose using
 * Readability-style container scoring and boilerplate removal, preserves clean
 * semantic structure (headings, blockquotes, lists, code, emphasis) plus original
 * link and capture metadata, and packages it as a standards-compliant EPUB3.
 */
internal object WebArticleImporter {
    private const val MAX_HTML_BYTES = 5 * 1024 * 1024

    private val urlInTextRegex = Regex("""https?://[^\s<>"'()\[\]]+""", RegexOption.IGNORE_CASE)

    /**
     * Extracts the first valid HTTP/HTTPS URL from shared plain text
     * (e.g. from Chrome, Firefox, Hacker News, or Android Share Sheet).
     */
    fun extractFirstUrl(sharedText: String?): String? {
        if (sharedText.isNullOrBlank()) return null
        val match = urlInTextRegex.find(sharedText)?.value?.trimEnd('.', ',', ';', ':', ')', ']', '!', '?')
            ?: return null
        val parsed = runCatching { URI(match) }.getOrNull() ?: return null
        return if (parsed.scheme.equals("https", true) || parsed.scheme.equals("http", true)) {
            if (!parsed.host.isNullOrBlank()) match else null
        } else null
    }

    fun fetchAndConvertToEpub(urlString: String, @Suppress("UNUSED_PARAMETER") cacheDir: File, destination: File): String {
        val trimmed = extractFirstUrl(urlString) ?: urlString.trim()
        require(trimmed.startsWith("https://", ignoreCase = true) || trimmed.startsWith("http://", ignoreCase = true)) {
            "Enter a valid http:// or https:// article URL."
        }
        val conn = (URL(trimmed).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 15_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 15) InkFrameReader/1.0")
            setRequestProperty("Accept", "text/html,application/xhtml+xml,text/plain;q=0.9,*/*;q=0.5")
        }
        val html = try {
            require(conn.responseCode in 200..299) { "Article server returned HTTP ${conn.responseCode}." }
            val contentType = conn.contentType.orEmpty().lowercase()
            require(
                contentType.isBlank() ||
                    "html" in contentType ||
                    "xml" in contentType ||
                    "text/" in contentType ||
                    "json" in contentType,
            ) { "That link points to a binary file ($contentType) rather than a readable article." }
            val charset = parseCharset(conn.contentType)
            readBoundedText(conn, MAX_HTML_BYTES, charset)
        } finally {
            conn.disconnect()
        }

        val extracted = extractReadableArticle(html, trimmed, LocalDate.now().toString())
        BookFormatConverter.writeEpub(
            destination = destination,
            title = extracted.title,
            bodyXhtml = extracted.bodyXhtml,
            author = extracted.author ?: extracted.siteName,
            sourceUrl = extracted.sourceUrl,
        )
        return extracted.title
    }

    fun extractTitle(html: String, fallbackUrl: String): String {
        val m = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)).find(html)
        val raw = m?.groupValues?.get(1)
            ?.replace(Regex("<[^>]+>"), "")
            ?.let(BookFormatConverter::decodeEntities)
            ?.replace(Regex("\\s+"), " ")
            ?.trim()
        return raw?.takeIf { it.isNotBlank() }?.take(140)
            ?: metaContent(html, "og:title")?.take(140)
            ?: hostLabel(fallbackUrl).ifBlank { "Web Article" }
    }

    fun extractReadableArticle(
        html: String,
        sourceUrl: String,
        capturedDate: String = LocalDate.now().toString(),
    ): ExtractedWebArticle {
        val siteName = metaContent(html, "og:site_name")
            ?.takeIf { it.isNotBlank() }
            ?: hostLabel(sourceUrl).ifBlank { "Web" }

        val rawTitle = metaContent(html, "og:title")?.takeIf { it.isNotBlank() }
            ?: metaContent(html, "twitter:title")?.takeIf { it.isNotBlank() }
            ?: extractFirstHeading(html)?.takeIf { it.isNotBlank() }
            ?: extractTitle(html, sourceUrl)
        val title = cleanSiteSuffix(rawTitle, siteName).take(140).ifBlank { "Saved Article" }

        val author = (
            metaContent(html, "author")
                ?: metaContent(html, "article:author")
                ?: metaContent(html, "byl")
                ?: extractBylineAuthor(html)
            )?.takeIf { it.isNotBlank() && !it.startsWith("http", true) }?.take(80)

        val publishedDate = (
            metaContent(html, "article:published_time")
                ?: metaContent(html, "date")
                ?: Regex("""<time\b[^>]*datetime\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
                    .find(html)?.groupValues?.get(1)
            )?.take(10)?.takeIf { it.matches(Regex("\\d{4}-\\d{2}-\\d{2}")) }

        val cleanedDom = stripNoiseContainers(html)
        val primaryRegion = pickBestContentRegion(cleanedDom)
        val bodyBlocks = BookFormatConverter.renderStructuredHtmlBlocks(primaryRegion).ifBlank {
            val plainFallback = BookFormatConverter.decodeEntities(
                primaryRegion
                    .replace(Regex("<(p|div|br|li|h[1-6])[^>]*>", RegexOption.IGNORE_CASE), "\n\n")
                    .replace(Regex("<[^>]+>"), ""),
            )
            BookFormatConverter.parsePlainText(plainFallback)
        }

        val plainWords = bodyBlocks.replace(Regex("<[^>]+>"), " ").trim()
            .split(Regex("\\s+")).count { it.isNotBlank() }

        val metaParts = buildList {
            add(siteName)
            if (!author.isNullOrBlank()) add("By $author")
            if (!publishedDate.isNullOrBlank()) add("Published $publishedDate")
            add("Saved $capturedDate")
        }.joinToString(" · ")

        val safeMeta = BookFormatConverter.escapeXml(metaParts)
        val safeUrl = BookFormatConverter.escapeXml(sourceUrl)
        val fullXhtml = buildString {
            append("<p><em>").append(safeMeta).append("</em></p>\n")
            append("<hr/>\n")
            append(bodyBlocks)
            append("<hr/>\n")
            append("<p><em>Original source: ").append(safeUrl).append("</em></p>\n")
        }

        return ExtractedWebArticle(
            title = title,
            author = author,
            siteName = siteName,
            publishedDate = publishedDate,
            sourceUrl = sourceUrl,
            capturedDate = capturedDate,
            bodyXhtml = fullXhtml,
            wordCount = plainWords,
        )
    }

    private fun stripNoiseContainers(html: String): String {
        var working = html
            .replace(Regex("<!--[\\s\\S]*?-->"), "")
            .replace(
                Regex(
                    "<(script|style|head|noscript|svg|canvas|iframe|form|nav|footer|aside|dialog|button|select)\\b[^>]*>[\\s\\S]*?</\\1\\s*>",
                    RegexOption.IGNORE_CASE,
                ),
                " ",
            )
        // Strip common noisy boilerplate divs/sections (cookie banners, share bars, sidebars, comments)
        working = Regex(
            """<(div|section|ul)\b[^>]*(?:id|class)\s*=\s*["'][^"']*\b(cookie|consent|newsletter|subscribe|sidebar|share-bar|social-share|related-posts|comment-list|comments-area|ad-slot|advert|popup|breadcrumb)\b[^"']*["'][^>]*>[\s\S]*?</\1\s*>""",
            RegexOption.IGNORE_CASE,
        ).replace(working, " ")
        return working
    }

    private fun pickBestContentRegion(cleanedHtml: String): String {
        val candidates = mutableListOf<String>()
        Regex("<article\\b[^>]*>([\\s\\S]*?)</article\\s*>", RegexOption.IGNORE_CASE)
            .findAll(cleanedHtml).forEach { candidates += it.groupValues[1] }
        Regex("<main\\b[^>]*>([\\s\\S]*?)</main\\s*>", RegexOption.IGNORE_CASE)
            .findAll(cleanedHtml).forEach { candidates += it.groupValues[1] }

        if (candidates.isNotEmpty()) {
            val best = candidates.maxByOrNull(::scoreProseDensity)
            if (best != null && scoreProseDensity(best) >= 120) return best
        }
        return Regex("<body\\b[^>]*>([\\s\\S]*?)</body\\s*>", RegexOption.IGNORE_CASE)
            .find(cleanedHtml)?.groupValues?.get(1) ?: cleanedHtml
    }

    private fun scoreProseDensity(fragment: String): Int {
        val paragraphs = Regex("<p\\b[^>]*>([\\s\\S]*?)</p\\s*>", RegexOption.IGNORE_CASE)
            .findAll(fragment)
            .sumOf { p ->
                p.groupValues[1].replace(Regex("<[^>]+>"), " ").replace(Regex("\\s+"), " ").trim().length
            }
        val plainLen = fragment.replace(Regex("<[^>]+>"), " ").replace(Regex("\\s+"), " ").trim().length
        return paragraphs * 2 + plainLen
    }

    private fun metaContent(html: String, key: String): String? {
        val escaped = Regex.escape(key)
        val p1 = Regex(
            """<meta\b[^>]+(?:property|name)\s*=\s*["']$escaped["'][^>]+content\s*=\s*["']([^"']+)["']""",
            RegexOption.IGNORE_CASE,
        ).find(html)?.groupValues?.get(1)
        val p2 = p1 ?: Regex(
            """<meta\b[^>]+content\s*=\s*["']([^"']+)["'][^>]+(?:property|name)\s*=\s*["']$escaped["']""",
            RegexOption.IGNORE_CASE,
        ).find(html)?.groupValues?.get(1)
        return p2?.let(BookFormatConverter::decodeEntities)?.replace(Regex("\\s+"), " ")?.trim()
    }

    private fun extractFirstHeading(html: String): String? =
        Regex("<h1\\b[^>]*>(.*?)</h1\\s*>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
            .find(html)?.groupValues?.get(1)
            ?.replace(Regex("<[^>]+>"), " ")
            ?.let(BookFormatConverter::decodeEntities)
            ?.replace(Regex("\\s+"), " ")
            ?.trim()

    private fun extractBylineAuthor(html: String): String? =
        Regex("""<a\b[^>]*rel\s*=\s*["']author["'][^>]*>(.*?)</a\s*>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
            .find(html)?.groupValues?.get(1)
            ?.replace(Regex("<[^>]+>"), "")
            ?.let(BookFormatConverter::decodeEntities)
            ?.trim()

    private fun cleanSiteSuffix(rawTitle: String, siteName: String): String {
        if (siteName.isBlank()) return rawTitle
        for (sep in listOf(" | ", " — ", " – ", " - ")) {
            if (rawTitle.endsWith("$sep$siteName", ignoreCase = true)) {
                val stripped = rawTitle.substring(0, rawTitle.length - sep.length - siteName.length).trim()
                if (stripped.length >= 6) return stripped
            }
        }
        return rawTitle
    }

    private fun hostLabel(url: String): String =
        runCatching { URI(url.trim()).host.orEmpty().removePrefix("www.") }.getOrDefault("")
            .ifBlank {
                url.removePrefix("https://").removePrefix("http://").substringBefore('/').removePrefix("www.")
            }

    private fun parseCharset(contentType: String?): Charset {
        val name = contentType?.let {
            Regex("charset=([A-Za-z0-9._-]+)", RegexOption.IGNORE_CASE).find(it)?.groupValues?.get(1)
        }
        return runCatching { if (name != null) Charset.forName(name) else StandardCharsets.UTF_8 }
            .getOrDefault(StandardCharsets.UTF_8)
    }

    private fun readBoundedText(conn: HttpURLConnection, maxBytes: Int, charset: Charset): String {
        conn.inputStream.use { input ->
            val out = ByteArrayOutputStream(32 * 1024)
            val buf = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                total += n
                require(total <= maxBytes) { "Web page exceeds the 5 MB article size limit." }
                out.write(buf, 0, n)
            }
            return String(out.toByteArray(), charset)
        }
    }
}
