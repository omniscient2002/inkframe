package dev.inkframe

/**
 * Maps between InkFrame's chapter/scroll/page state and KOReader's exact
 * crengine DOM XPaths (/body/DocFragment[N]/body/.../p[K].0) for EPUBs
 * and exact 1-based page numbers for fixed-layout PDF/CBZ files.
 */
internal object EpubXPathMapper {
    data class ParsedPosition(
        val chapterOrPage: Int, // 0-based chapter index (EPUB) or 0-based page index (PDF/CBZ)
        val paragraphIndex: Int? = null, // 1-based paragraph index inside chapter, if present
        val chapterFraction: Float = 0f, // 0f..1f estimated vertical fraction inside chapter
    )

    private val tagRegex = Regex("<(/?)([a-zA-Z0-9:_-]+)([^>]*)>")
    private val docFragmentRegex = Regex("DocFragment\\[(\\d+)\\]")
    private val paragraphRegex = Regex("/p\\[(\\d+)\\]")

    /**
     * Walks the chapter's XHTML body and returns exact crengine-compatible XPaths
     * for every <p> element, e.g. `/body/DocFragment[7]/body/section[1]/p[4].0`.
     */
    fun extractParagraphXPaths(chapterIndex: Int, bodyHtml: String): List<String> {
        val docNum = chapterIndex + 1
        val prefix = "/body/DocFragment[$docNum]/body"
        val paths = mutableListOf<String>()
        val tagStack = ArrayDeque<String>()
        val siblingCountsStack = ArrayDeque<MutableMap<String, Int>>()
        siblingCountsStack.addLast(mutableMapOf())

        for (match in tagRegex.findAll(bodyHtml)) {
            val isClose = match.groupValues[1] == "/"
            val rawName = match.groupValues[2].lowercase()
            val attrs = match.groupValues[3]
            val selfClosing = attrs.trimEnd().endsWith("/") || rawName in setOf("br", "img", "hr", "meta", "link", "input")

            if (isClose) {
                if (tagStack.isNotEmpty() && tagStack.last() == rawName) {
                    tagStack.removeLast()
                    if (siblingCountsStack.size > 1) siblingCountsStack.removeLast()
                }
                continue
            }

            val currentCounts = siblingCountsStack.last()
            val idx = (currentCounts[rawName] ?: 0) + 1
            currentCounts[rawName] = idx

            if (rawName == "p") {
                val segs = buildString {
                    append(prefix)
                    val tagsList = tagStack.toList()
                    val countsList = siblingCountsStack.toList()
                    for (i in tagsList.indices) {
                        val t = tagsList[i]
                        val c = countsList[i][t] ?: 1
                        append('/').append(t)
                        if (c > 1 || t == "div" || t == "section") append('[').append(c).append(']')
                    }
                    append("/p[").append(idx).append("].0")
                }
                paths += segs
            }

            if (!selfClosing) {
                tagStack.addLast(rawName)
                siblingCountsStack.addLast(mutableMapOf())
            }
        }
        return paths
    }

    /**
     * Builds the exact KOReader paragraph XPath for an EPUB chapter and vertical fraction (0..1).
     */
    fun toKoReaderXPath(chapterIndex: Int, chapterFraction: Float, bodyHtml: String): String {
        val paths = extractParagraphXPaths(chapterIndex, bodyHtml)
        if (paths.isEmpty()) return "/body/DocFragment[${chapterIndex + 1}]/body"
        val idx = (chapterFraction.coerceIn(0f, 0.999f) * paths.size).toInt().coerceIn(0, paths.lastIndex)
        return paths[idx]
    }

    /**
     * Parses a KOReader locator (EPUB XPath or numeric PDF/CBZ page) into exact InkFrame position.
     */
    fun parseLocator(
        locator: String,
        percentage: Double,
        isEpub: Boolean,
        totalChaptersOrPages: Int,
        chapterParagraphCount: ((Int) -> Int)? = null,
    ): ParsedPosition {
        val trimmed = locator.trim()
        val safeTotal = totalChaptersOrPages.coerceAtLeast(1)

        if (!isEpub) {
            val pageNum = trimmed.toIntOrNull()
                ?: Regex("(\\d+)").find(trimmed)?.groupValues?.get(1)?.toIntOrNull()
            val zeroBased = if (pageNum != null && pageNum >= 1) {
                (pageNum - 1).coerceIn(0, safeTotal - 1)
            } else {
                (percentage * safeTotal).toInt().coerceIn(0, safeTotal - 1)
            }
            return ParsedPosition(chapterOrPage = zeroBased, paragraphIndex = null, chapterFraction = 0f)
        }

        val docMatch = docFragmentRegex.find(trimmed)
        val chapter = if (docMatch != null) {
            (docMatch.groupValues[1].toInt() - 1).coerceIn(0, safeTotal - 1)
        } else {
            (percentage * safeTotal).toInt().coerceIn(0, safeTotal - 1)
        }

        val paraMatch = paragraphRegex.find(trimmed)
        val paraNum = paraMatch?.groupValues?.get(1)?.toIntOrNull()
        val fraction = if (paraNum != null && paraNum >= 1) {
            val totalParas = chapterParagraphCount?.invoke(chapter)?.coerceAtLeast(1) ?: 20
            ((paraNum - 1).toFloat() / totalParas.toFloat()).coerceIn(0f, 0.95f)
        } else {
            val chapterSpan = 1.0 / safeTotal.toDouble()
            val within = ((percentage - chapter * chapterSpan) / chapterSpan).toFloat()
            within.coerceIn(0f, 0.95f)
        }

        return ParsedPosition(chapterOrPage = chapter, paragraphIndex = paraNum, chapterFraction = fraction)
    }
}
