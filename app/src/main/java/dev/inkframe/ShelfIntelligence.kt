package dev.inkframe

import java.util.Locale

internal data class SeriesTitleParts(
    val seriesName: String,
    val volumeNumber: Int?,
)

internal data class ShelfSeriesGroup(
    val title: String,
    val isSeries: Boolean,
    val entries: List<ShelfEntry>,
)

/**
 * Pure-Kotlin bookshelf intelligence (ReadEra / Komga-inspired):
 * parses multi-volume comic, manga, book, and audiobook titles into clean series families
 * and orders volumes numerically.
 */
internal object ShelfIntelligence {
    private val taggedVolumeRegex = Regex(
        """^(.+?)[\s,:\-–—(]*(?:vol(?:ume)?\.?|book|bk\.?|part|pt\.?|tome|ch(?:apter)?\.?|issue|#|v)\s*0*(\d{1,4})(?:\b|\s*\).*$)""",
        RegexOption.IGNORE_CASE,
    )
    private val trailingNumberRegex = Regex("""^(.+?)\s+0*(\d{1,4})(?:\s*\([^)]*\))?$""")

    fun parseSeriesTitle(rawTitle: String): SeriesTitleParts {
        val clean = rawTitle.trim().replace(Regex("\\s+"), " ")
        if (clean.isEmpty()) return SeriesTitleParts("", null)

        taggedVolumeRegex.find(clean)?.let { m ->
            val base = cleanSeriesBase(m.groupValues[1])
            val num = m.groupValues[2].toIntOrNull()
            if (base.length >= 2 && num != null) return SeriesTitleParts(base, num)
        }
        trailingNumberRegex.find(clean)?.let { m ->
            val base = cleanSeriesBase(m.groupValues[1])
            val num = m.groupValues[2].toIntOrNull()
            // Avoid mistaking standalone years like "1984" or "2001: A Space Odyssey"
            if (base.length >= 2 && num != null && num !in 1900..2099) {
                return SeriesTitleParts(base, num)
            }
        }
        return SeriesTitleParts(clean, null)
    }

    private fun cleanSeriesBase(raw: String): String =
        raw.trim().trimEnd('-', '–', '—', ':', ',', '(', '[').trim()

    fun groupIntoSeries(entries: List<ShelfEntry>): List<ShelfSeriesGroup> {
        if (entries.isEmpty()) return emptyList()
        val parsed = entries.map { it to parseSeriesTitle(it.displayTitle) }
        val byNorm = linkedMapOf<String, MutableList<Pair<ShelfEntry, SeriesTitleParts>>>()
        for (pair in parsed) {
            val key = pair.second.seriesName.lowercase(Locale.ROOT)
            byNorm.getOrPut(key) { mutableListOf() } += pair
        }

        val seriesGroups = mutableListOf<ShelfSeriesGroup>()
        val standalone = mutableListOf<ShelfEntry>()

        for (bucket in byNorm.values) {
            if (bucket.size >= 2) {
                val sorted = bucket.sortedWith(
                    compareBy<Pair<ShelfEntry, SeriesTitleParts>> { it.second.volumeNumber ?: Int.MAX_VALUE }
                        .thenComparator { a, b -> Comic.pageOrder.compare(a.first.displayTitle, b.first.displayTitle) },
                ).map { it.first }
                val displaySeries = bucket.first().second.seriesName
                seriesGroups += ShelfSeriesGroup(displaySeries, isSeries = true, entries = sorted)
            } else {
                standalone += bucket.first().first
            }
        }

        seriesGroups.sortWith { a, b -> Comic.pageOrder.compare(a.title, b.title) }
        if (standalone.isNotEmpty()) {
            val orderedStandalone = standalone.sortedWith { a, b ->
                Comic.pageOrder.compare(a.displayTitle, b.displayTitle)
            }
            seriesGroups += ShelfSeriesGroup(
                title = if (seriesGroups.isEmpty()) "All Titles" else "Standalone",
                isSeries = false,
                entries = orderedStandalone,
            )
        }
        return seriesGroups
    }

    fun progressPercent(entry: ShelfEntry, extent: Int): Int {
        if (extent <= 0) {
            return if (entry.page > 0 || entry.audioPosition > 0 || entry.bookOffset > 0) 1 else 0
        }
        val pos = if (entry.audiobook) entry.audioPosition.toLong() else (entry.page + 1).toLong()
        return ((pos * 100L) / extent.toLong()).toInt().coerceIn(0, 100)
    }
}
