package dev.inkframe

import java.io.File
import java.nio.charset.StandardCharsets
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal data class EpubChapterSpec(
    val title: String,
    val bodyXhtml: String,
)

/**
 * Normalizes plain-text, Markdown, HTML, FictionBook2 (.fb2), and RTF documents
 * into clean EPUB3 packages with real Table of Contents navigation (`nav.xhtml`)
 * so all InkFrame Book reader features (Contents, typography, themes, highlights,
 * bookmarks, neural read-aloud, search, and backup) work seamlessly.
 */
internal object BookFormatConverter {
    val extensions = setOf("txt", "md", "markdown", "html", "htm", "fb2", "rtf")

    fun toEpub(source: File, extension: String, fallbackTitle: String, destination: File) {
        val raw = source.readText(StandardCharsets.UTF_8)
        require(raw.isNotBlank()) { "This book file is empty." }
        val baseTitle = fallbackTitle.substringBeforeLast('.').ifBlank { "Untitled Book" }
        when (extension.lowercase()) {
            "fb2" -> {
                val (title, author, chapters) = parseFb2Chapters(raw, baseTitle)
                writeEpubChapters(destination, title, chapters, author = author)
            }
            "html", "htm" -> {
                val (title, bodyXhtml) = parseHtml(raw, baseTitle)
                writeEpub(destination, title, bodyXhtml)
            }
            "md", "markdown" -> {
                val (docTitle, chapters) = parseMarkdownChapters(raw, baseTitle)
                writeEpubChapters(destination, docTitle, chapters)
            }
            "rtf" -> {
                val chapters = splitPlainTextChapters(stripRtf(raw), baseTitle)
                writeEpubChapters(destination, baseTitle, chapters)
            }
            else -> {
                val chapters = splitPlainTextChapters(raw, baseTitle)
                writeEpubChapters(destination, baseTitle, chapters)
            }
        }
    }

    private fun parseFb2Chapters(xml: String, fallbackTitle: String): Triple<String, String?, List<EpubChapterSpec>> {
        val titleMatch = Regex("<book-title[^>]*>(.*?)</book-title>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)).find(xml)
        val title = titleMatch?.groupValues?.get(1)?.replace(Regex("<[^>]+>"), "")?.let(::decodeEntities)?.trim()
            ?.ifBlank { fallbackTitle } ?: fallbackTitle
        val firstName = Regex("<first-name[^>]*>(.*?)</first-name>", RegexOption.IGNORE_CASE).find(xml)?.groupValues?.get(1)?.trim().orEmpty()
        val lastName = Regex("<last-name[^>]*>(.*?)</last-name>", RegexOption.IGNORE_CASE).find(xml)?.groupValues?.get(1)?.trim().orEmpty()
        val author = "$firstName $lastName".trim().ifBlank { null }

        val bodyMatch = Regex("<body[^>]*>(.*?)</body>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)).find(xml)
        val bodySource = bodyMatch?.groupValues?.get(1) ?: xml
        val sectionRegex = Regex("<section[^>]*>(.*?)</section>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        val sections = sectionRegex.findAll(bodySource).toList()
        if (sections.size > 1) {
            val chapters = sections.mapIndexedNotNull { idx, sec ->
                val secXml = sec.groupValues[1]
                val secTitle = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
                    .find(secXml)?.groupValues?.get(1)
                    ?.replace(Regex("<[^>]+>"), " ")?.let(::decodeEntities)?.replace(Regex("\\s+"), " ")?.trim()
                    ?.ifBlank { "Chapter ${idx + 1}" } ?: "Chapter ${idx + 1}"
                val contentWithoutTitle = secXml.replaceFirst(
                    Regex("<title[^>]*>.*?</title>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)),
                    "",
                )
                val xhtml = renderFb2Blocks(contentWithoutTitle)
                if (xhtml.isBlank()) null else EpubChapterSpec(secTitle, xhtml)
            }
            if (chapters.isNotEmpty()) return Triple(title, author, chapters)
        }
        val singleBody = renderFb2Blocks(bodySource).ifBlank {
            parsePlainText(decodeEntities(bodySource.replace(Regex("<[^>]+>"), "\n")))
        }
        return Triple(title, author, listOf(EpubChapterSpec(title, singleBody)))
    }

    private fun renderFb2Blocks(xmlFragment: String): String {
        val sb = StringBuilder()
        val blockRegex = Regex("<(title|subtitle|p|epigraph|cite)[^>]*>(.*?)</\\1>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        for (m in blockRegex.findAll(xmlFragment)) {
            val tag = m.groupValues[1].lowercase()
            val text = decodeEntities(m.groupValues[2].replace(Regex("<[^>]+>"), " "))
                .replace(Regex("\\s+"), " ").trim()
            if (text.isEmpty()) continue
            when (tag) {
                "title" -> sb.append("<h2>").append(escapeXml(text)).append("</h2>\n")
                "subtitle" -> sb.append("<h3>").append(escapeXml(text)).append("</h3>\n")
                "epigraph", "cite" -> sb.append("<blockquote><p>").append(escapeXml(text)).append("</p></blockquote>\n")
                else -> sb.append("<p>").append(escapeXml(text)).append("</p>\n")
            }
        }
        return sb.toString()
    }

    internal fun parseHtml(html: String, fallbackTitle: String): Pair<String, String> {
        val titleMatch = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)).find(html)
        val title = titleMatch?.groupValues?.get(1)?.replace(Regex("<[^>]+>"), "")?.let(::decodeEntities)?.trim()
            ?.ifBlank { fallbackTitle } ?: fallbackTitle
        val stripped = html
            .replace(Regex("<!--[\\s\\S]*?-->"), "")
            .replace(Regex("<(script|style|head|noscript|svg|iframe)[^>]*>.*?</\\1>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)), "")
        val rich = renderStructuredHtmlBlocks(stripped)
        if (rich.isNotBlank()) return title to rich
        val cleaned = stripped
            .replace(Regex("<(h[1-6]|p|div|li|br)[^>]*>", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("<[^>]+>"), "")
        return title to parsePlainText(decodeEntities(cleaned))
    }

    internal fun renderStructuredHtmlBlocks(htmlFragment: String): String {
        val sb = StringBuilder()
        val blockPattern = Regex(
            "<(h[1-6]|p|blockquote|li|pre)\\b[^>]*>(.*?)</\\1\\s*>",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
        )
        var inList = false
        for (match in blockPattern.findAll(htmlFragment)) {
            val tag = match.groupValues[1].lowercase()
            val inner = match.groupValues[2]
            if (tag != "li" && inList) {
                sb.append("</ul>\n")
                inList = false
            }
            if (tag == "pre") {
                val code = decodeEntities(inner.replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n").replace(Regex("<[^>]+>"), "")).trimEnd()
                if (code.isNotBlank()) {
                    sb.append("<pre><code>").append(escapeXml(code)).append("</code></pre>\n")
                }
                continue
            }
            val formatted = sanitizeInlineHtml(inner)
            if (formatted.isBlank()) continue
            when (tag) {
                "h1", "h2" -> sb.append("<h2>").append(formatted).append("</h2>\n")
                "h3" -> sb.append("<h3>").append(formatted).append("</h3>\n")
                "h4", "h5", "h6" -> sb.append("<h4>").append(formatted).append("</h4>\n")
                "blockquote" -> sb.append("<blockquote><p>").append(formatted).append("</p></blockquote>\n")
                "li" -> {
                    if (!inList) {
                        sb.append("<ul>\n")
                        inList = true
                    }
                    sb.append("<li>").append(formatted).append("</li>\n")
                }
                else -> sb.append("<p>").append(formatted).append("</p>\n")
            }
        }
        if (inList) sb.append("</ul>\n")
        return sb.toString()
    }

    internal fun sanitizeInlineHtml(rawInner: String): String {
        val tokenized = rawInner
            .replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("<(strong|b)\\b[^>]*>(.*?)</\\1\\s*>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)), "\u0001B_OPEN\u0002$2\u0001B_CLOSE\u0002")
            .replace(Regex("<(em|i)\\b[^>]*>(.*?)</\\1\\s*>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)), "\u0001I_OPEN\u0002$2\u0001I_CLOSE\u0002")
            .replace(Regex("<code\\b[^>]*>(.*?)</code\\s*>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)), "\u0001C_OPEN\u0002$1\u0001C_CLOSE\u0002")
            .replace(Regex("<[^>]+>"), " ")
        val decoded = decodeEntities(tokenized).replace(Regex("[ \\t\\x0B\\f\\r]+"), " ").trim()
        if (decoded.replace(Regex("\u0001[A-Z_]+\u0002"), "").isBlank()) return ""
        return escapeXml(decoded)
            .replace("\n", "<br/>")
            .replace("\u0001B_OPEN\u0002", "<strong>").replace("\u0001B_CLOSE\u0002", "</strong>")
            .replace("\u0001I_OPEN\u0002", "<em>").replace("\u0001I_CLOSE\u0002", "</em>")
            .replace("\u0001C_OPEN\u0002", "<code>").replace("\u0001C_CLOSE\u0002", "</code>")
    }

    private fun parseMarkdownChapters(md: String, fallbackTitle: String): Pair<String, List<EpubChapterSpec>> {
        val lines = md.replace("\r\n", "\n").split('\n')
        var docTitle = fallbackTitle
        val firstH1 = lines.firstOrNull { it.trim().startsWith("# ") }
        if (firstH1 != null) {
            docTitle = firstH1.trim().removePrefix("# ").trim().ifBlank { fallbackTitle }
        }
        val sections = mutableListOf<Pair<String, MutableList<String>>>()
        var currentTitle = docTitle
        var currentLines = mutableListOf<String>()
        var inFence = false

        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.startsWith("```")) inFence = !inFence
            if (!inFence && trimmed.startsWith("## ")) {
                if (currentLines.any { it.isNotBlank() }) {
                    sections += currentTitle to currentLines
                }
                currentTitle = trimmed.removePrefix("## ").trim().ifBlank { "Section ${sections.size + 1}" }
                currentLines = mutableListOf()
            } else if (!inFence && trimmed.startsWith("# ") && trimmed.removePrefix("# ").trim() == docTitle && sections.isEmpty() && currentLines.all { it.isBlank() }) {
                // Skip duplicating top-level H1 since chapter header renders it
            } else {
                currentLines += line
            }
        }
        if (currentLines.any { it.isNotBlank() } || sections.isEmpty()) {
            sections += currentTitle to currentLines
        }
        val chapters = sections.map { (secTitle, secLines) ->
            EpubChapterSpec(secTitle, parseMarkdown(secLines.joinToString("\n")))
        }
        return docTitle to chapters
    }

    internal fun parseMarkdown(md: String): String {
        val sb = StringBuilder()
        var inCode = false
        val codeBuf = StringBuilder()
        var inUl = false
        var inOl = false

        fun closeLists() {
            if (inUl) { sb.append("</ul>\n"); inUl = false }
            if (inOl) { sb.append("</ol>\n"); inOl = false }
        }

        for (rawLine in md.replace("\r\n", "\n").split('\n')) {
            val trimmed = rawLine.trim()
            if (trimmed.startsWith("```")) {
                closeLists()
                if (inCode) {
                    sb.append("<pre><code>").append(escapeXml(codeBuf.toString().trimEnd())).append("</code></pre>\n")
                    codeBuf.clear()
                    inCode = false
                } else {
                    inCode = true
                }
                continue
            }
            if (inCode) {
                codeBuf.append(rawLine).append('\n')
                continue
            }
            if (trimmed.isEmpty()) {
                closeLists()
                continue
            }
            val olMatch = Regex("^(\\d+)\\.\\s+(.+)$").find(trimmed)
            when {
                trimmed == "---" || trimmed == "***" || trimmed == "___" -> {
                    closeLists()
                    sb.append("<hr/>\n")
                }
                trimmed.startsWith("#### ") -> {
                    closeLists()
                    sb.append("<h4>").append(formatInlineMarkdown(trimmed.removePrefix("#### "))).append("</h4>\n")
                }
                trimmed.startsWith("### ") -> {
                    closeLists()
                    sb.append("<h3>").append(formatInlineMarkdown(trimmed.removePrefix("### "))).append("</h3>\n")
                }
                trimmed.startsWith("## ") -> {
                    closeLists()
                    sb.append("<h2>").append(formatInlineMarkdown(trimmed.removePrefix("## "))).append("</h2>\n")
                }
                trimmed.startsWith("# ") -> {
                    closeLists()
                    sb.append("<h1>").append(formatInlineMarkdown(trimmed.removePrefix("# "))).append("</h1>\n")
                }
                trimmed.startsWith("> ") || trimmed == ">" -> {
                    closeLists()
                    val quote = trimmed.removePrefix(">").trim()
                    if (quote.isNotEmpty()) sb.append("<blockquote><p>").append(formatInlineMarkdown(quote)).append("</p></blockquote>\n")
                }
                trimmed.startsWith("- ") || trimmed.startsWith("* ") -> {
                    if (inOl) { sb.append("</ol>\n"); inOl = false }
                    if (!inUl) { sb.append("<ul>\n"); inUl = true }
                    sb.append("<li>").append(formatInlineMarkdown(trimmed.substring(2).trim())).append("</li>\n")
                }
                olMatch != null -> {
                    if (inUl) { sb.append("</ul>\n"); inUl = false }
                    if (!inOl) { sb.append("<ol>\n"); inOl = true }
                    sb.append("<li>").append(formatInlineMarkdown(olMatch.groupValues[2].trim())).append("</li>\n")
                }
                else -> {
                    closeLists()
                    sb.append("<p>").append(formatInlineMarkdown(trimmed)).append("</p>\n")
                }
            }
        }
        closeLists()
        if (inCode && codeBuf.isNotEmpty()) {
            sb.append("<pre><code>").append(escapeXml(codeBuf.toString().trimEnd())).append("</code></pre>\n")
        }
        return sb.toString().ifBlank { "<p>(Empty document)</p>" }
    }

    private fun formatInlineMarkdown(text: String): String {
        var escaped = escapeXml(text)
        escaped = Regex("`([^`]+)`").replace(escaped) { "<code>${it.groupValues[1]}</code>" }
        escaped = Regex("\\*\\*(.+?)\\*\\*").replace(escaped) { "<strong>${it.groupValues[1]}</strong>" }
        escaped = Regex("(?<!\\*)\\*([^*]+)\\*(?!\\*)").replace(escaped) { "<em>${it.groupValues[1]}</em>" }
        return escaped
    }

    private fun splitPlainTextChapters(text: String, fallbackTitle: String): List<EpubChapterSpec> {
        val normalized = text.replace("\r\n", "\n")
        val headingPattern = Regex("(?m)^\\s*((?:CHAPTER|Chapter|BOOK|Book|PART|Part)\\s+(?:[IVXLCDM]+|\\d+|[A-Za-z-]+)(?:[:.\\s—–-].*)?)\\s*$")
        val matches = headingPattern.findAll(normalized).toList()
        if (matches.size >= 2) {
            val chapters = mutableListOf<EpubChapterSpec>()
            val prelude = normalized.substring(0, matches.first().range.first).trim()
            if (prelude.length >= 200) {
                chapters += EpubChapterSpec("Prologue", parsePlainText(prelude))
            }
            for (i in matches.indices) {
                val heading = matches[i].groupValues[1].replace(Regex("\\s+"), " ").trim().take(100)
                val bodyStart = matches[i].range.last + 1
                val bodyEnd = if (i + 1 < matches.size) matches[i + 1].range.first else normalized.length
                val body = normalized.substring(bodyStart, bodyEnd).trim()
                if (body.isNotEmpty()) {
                    chapters += EpubChapterSpec(heading, parsePlainText(body))
                }
            }
            if (chapters.isNotEmpty()) return chapters
        }
        return listOf(EpubChapterSpec(fallbackTitle, parsePlainText(normalized)))
    }

    internal fun parsePlainText(text: String): String {
        val sb = StringBuilder()
        val paragraphs = text.replace("\r\n", "\n").split(Regex("\n\\s*\n+"))
        for (para in paragraphs) {
            val clean = para.trim().replace(Regex("\\s+"), " ")
            if (clean.isNotEmpty()) sb.append("<p>").append(escapeXml(clean)).append("</p>\n")
        }
        return sb.toString().ifBlank { "<p>(Empty document)</p>" }
    }

    private fun stripRtf(rtf: String): String = rtf
        .replace(Regex("\\\\par\\b"), "\n\n")
        .replace(Regex("\\\\'([0-9a-fA-F]{2})")) {
            runCatching { it.groupValues[1].toInt(16).toChar().toString() }.getOrDefault("")
        }
        .replace(Regex("\\\\[a-zA-Z]+-?\\d* ?"), "")
        .replace("{", "").replace("}", "")

    internal fun decodeEntities(s: String): String {
        if ('&' !in s) return s
        val named = mapOf(
            "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'",
            "nbsp" to " ", "mdash" to "—", "ndash" to "–", "hellip" to "…",
            "ldquo" to "“", "rdquo" to "”", "lsquo" to "‘", "rsquo" to "’",
            "bull" to "•", "middot" to "·", "copy" to "©", "reg" to "®", "trade" to "™",
            "laquo" to "«", "raquo" to "»", "deg" to "°", "euro" to "€", "pound" to "£",
        )
        return Regex("&(#x[0-9a-fA-F]+|#[0-9]+|[a-zA-Z]+);").replace(s) { m ->
            val token = m.groupValues[1]
            when {
                token.startsWith("#x", ignoreCase = true) -> {
                    val cp = token.substring(2).toIntOrNull(16)
                    if (cp != null && Character.isValidCodePoint(cp)) String(Character.toChars(cp)) else m.value
                }
                token.startsWith("#") -> {
                    val cp = token.substring(1).toIntOrNull()
                    if (cp != null && Character.isValidCodePoint(cp)) String(Character.toChars(cp)) else m.value
                }
                else -> named[token.lowercase()] ?: m.value
            }
        }
    }

    internal fun escapeXml(s: String): String = s
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        .replace("\"", "&quot;").replace("'", "&apos;")

    internal fun writeEpub(
        destination: File,
        title: String,
        bodyXhtml: String,
        author: String? = null,
        sourceUrl: String? = null,
    ) {
        writeEpubChapters(destination, title, listOf(EpubChapterSpec(title, bodyXhtml)), author, sourceUrl)
    }

    internal fun writeEpubChapters(
        destination: File,
        bookTitle: String,
        chapters: List<EpubChapterSpec>,
        author: String? = null,
        sourceUrl: String? = null,
    ) {
        val nonEmpty = chapters.ifEmpty { listOf(EpubChapterSpec(bookTitle, "<p>(Empty document)</p>")) }
        val uid = "urn:uuid:${UUID.randomUUID()}"
        val safeBookTitle = escapeXml(bookTitle)
        val containerXml = """<?xml version="1.0" encoding="UTF-8"?>
<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
  <rootfiles>
    <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
  </rootfiles>
</container>"""

        val manifestItems = buildString {
            appendLine("""    <item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>""")
            nonEmpty.indices.forEach { idx ->
                val n = idx + 1
                appendLine("""    <item id="ch$n" href="chapter$n.xhtml" media-type="application/xhtml+xml"/>""")
            }
        }.trimEnd()

        val spineItems = nonEmpty.indices.joinToString("\n") { idx ->
            """    <itemref idref="ch${idx + 1}"/>"""
        }

        val optionalMeta = buildString {
            if (!author.isNullOrBlank()) appendLine("    <dc:creator>${escapeXml(author)}</dc:creator>")
            if (!sourceUrl.isNullOrBlank()) appendLine("    <dc:source>${escapeXml(sourceUrl)}</dc:source>")
        }.trimEnd()

        val opfXml = """<?xml version="1.0" encoding="UTF-8"?>
<package xmlns="http://www.idpf.org/2007/opf" unique-identifier="BookId" version="3.0">
  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
    <dc:title>$safeBookTitle</dc:title>
    <dc:language>en</dc:language>
    <dc:identifier id="BookId">$uid</dc:identifier>
${if (optionalMeta.isNotEmpty()) "$optionalMeta\n" else ""}  </metadata>
  <manifest>
$manifestItems
  </manifest>
  <spine>
$spineItems
  </spine>
</package>"""

        val navLinks = nonEmpty.mapIndexed { idx, ch ->
            """        <li><a href="chapter${idx + 1}.xhtml">${escapeXml(ch.title)}</a></li>"""
        }.joinToString("\n")

        val navXhtml = """<?xml version="1.0" encoding="UTF-8"?>
<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops">
<head><title>Contents</title></head>
<body>
  <nav epub:type="toc" id="toc">
    <h1>Contents</h1>
    <ol>
$navLinks
    </ol>
  </nav>
</body>
</html>"""

        ZipOutputStream(destination.outputStream()).use { zip ->
            val mimeBytes = "application/epub+zip".toByteArray(StandardCharsets.US_ASCII)
            val mimeEntry = ZipEntry("mimetype").apply {
                method = ZipEntry.STORED
                size = mimeBytes.size.toLong()
                compressedSize = mimeBytes.size.toLong()
                crc = CRC32().apply { update(mimeBytes) }.value
            }
            zip.putNextEntry(mimeEntry)
            zip.write(mimeBytes)
            zip.closeEntry()

            for ((path, content) in listOf(
                "META-INF/container.xml" to containerXml,
                "OEBPS/content.opf" to opfXml,
                "OEBPS/nav.xhtml" to navXhtml,
            )) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(content.toByteArray(StandardCharsets.UTF_8))
                zip.closeEntry()
            }

            nonEmpty.forEachIndexed { idx, ch ->
                val safeChTitle = escapeXml(ch.title)
                val chapterXhtml = """<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE html PUBLIC "-//W3C//DTD XHTML 1.1//EN" "http://www.w3.org/TR/xhtml11/DTD/xhtml11.dtd">
<html xmlns="http://www.w3.org/1999/xhtml">
<head><title>$safeChTitle</title></head>
<body>
<h1>$safeChTitle</h1>
${ch.bodyXhtml}
</body>
</html>"""
                zip.putNextEntry(ZipEntry("OEBPS/chapter${idx + 1}.xhtml"))
                zip.write(chapterXhtml.toByteArray(StandardCharsets.UTF_8))
                zip.closeEntry()
            }
        }
    }
}

internal fun isBookExtension(extension: String): Boolean =
    extension == "epub" || extension in BookFormatConverter.extensions
