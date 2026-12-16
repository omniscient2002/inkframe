package dev.inkframe

import android.content.Context
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal enum class VaultSourceKind(val label: String) {
    BOOK("Books"),
    FEED("Feeds"),
    AUDIOBOOK("Audiobooks"),
    PODCAST("Podcasts"),
    VIDEO("Cinema"),
    QUICK_NOTE("Quick Notes"),
}

internal data class VaultItem(
    val id: String,
    val kind: VaultSourceKind,
    val sourceId: String,
    val sourceTitle: String,
    val locationLabel: String,
    val quote: String,
    val note: String = "",
    val color: String = HighlightTone.AMBER.id,
    val tags: List<String> = emptyList(),
    val createdAt: Long = 0L,
    val lastReviewedDay: Long = 0L,
    val favorite: Boolean = false,
)

/**
 * Pure-Kotlin cross-library knowledge aggregator, `#tag` extractor, Readwise-style
 * Daily Review spaced-repetition selector, and Obsidian Markdown vault exporter.
 */
internal object KnowledgeVault {
    private val tagRegex = Regex("""(?<!\w)#([A-Za-z][A-Za-z0-9_-]{1,30})""")
    private val dateFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")

    fun extractTags(text: String): List<String> =
        tagRegex.findAll(text).map { it.groupValues[1].lowercase(Locale.ROOT) }.distinct().toList()

    /**
     * Selects up to [count] highlights/notes for today's Daily Review.
     * Excludes items already reviewed today, prioritizes never-reviewed or oldest-reviewed
     * items and favorites, with deterministic daily rotation.
     */
    fun selectDailyReview(
        items: List<VaultItem>,
        todayEpochDay: Long = LocalDate.now().toEpochDay(),
        count: Int = 5,
    ): List<VaultItem> {
        if (items.isEmpty() || count <= 0) return emptyList()
        val eligible = items.filter { it.lastReviewedDay < todayEpochDay }
        if (eligible.isEmpty()) return emptyList()
        return eligible.sortedWith(
            compareBy<VaultItem> { it.lastReviewedDay }
                .thenByDescending { it.favorite }
                .thenBy { ((it.id.hashCode().toLong() xor (todayEpochDay * 2654435761L)) and 0x7fffffffL) },
        ).take(count)
    }

    fun searchAndFilter(
        items: List<VaultItem>,
        query: String,
        kindFilter: VaultSourceKind? = null,
        tagFilter: String? = null,
        favoritesOnly: Boolean = false,
    ): List<VaultItem> {
        val q = query.trim().lowercase(Locale.ROOT)
        val tag = tagFilter?.trim()?.lowercase(Locale.ROOT)?.removePrefix("#")
        return items.filter { item ->
            (kindFilter == null || item.kind == kindFilter) &&
                (!favoritesOnly || item.favorite) &&
                (tag.isNullOrBlank() || tag in item.tags) &&
                (q.isEmpty() ||
                    item.quote.lowercase(Locale.ROOT).contains(q) ||
                    item.note.lowercase(Locale.ROOT).contains(q) ||
                    item.sourceTitle.lowercase(Locale.ROOT).contains(q) ||
                    item.locationLabel.lowercase(Locale.ROOT).contains(q) ||
                    item.tags.any { it.contains(q) })
        }
    }

    fun allTags(items: List<VaultItem>): List<Pair<String, Int>> =
        items.flatMap(VaultItem::tags)
            .groupingBy { it }
            .eachCount()
            .entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .map { it.key to it.value }

    fun exportVaultMarkdown(items: List<VaultItem>): String = buildString {
        appendLine("# Inkframe Knowledge Vault")
        appendLine()
        appendLine("_${items.size} highlights, bookmarks, and notes exported from Inkframe_")
        appendLine()
        if (items.isEmpty()) {
            appendLine("No notes or highlights yet.")
            return@buildString
        }
        val grouped = items.groupBy { "${it.sourceTitle} (${it.kind.label})" }
        for ((groupTitle, list) in grouped) {
            appendLine("## $groupTitle")
            appendLine()
            for (item in list) {
                val cleanQuote = item.quote.trim().replace("\r\n", "\n").lines().joinToString("\n> ") { it.trim() }
                if (cleanQuote.isNotEmpty()) appendLine("> $cleanQuote")
                if (item.note.isNotBlank()) appendLine("\n**Note:** ${item.note.trim()}")
                val metaParts = buildList {
                    if (item.locationLabel.isNotBlank()) add(item.locationLabel)
                    if (item.tags.isNotEmpty()) add(item.tags.joinToString(" ") { "#$it" })
                    if (item.createdAt > 0L) {
                        runCatching {
                            dateFormatter.format(Instant.ofEpochMilli(item.createdAt).atZone(ZoneId.systemDefault()))
                        }.getOrNull()?.let(::add)
                    }
                }
                if (metaParts.isNotEmpty()) appendLine("\n_${metaParts.joinToString(" · ")}_")
                appendLine("\n---")
                appendLine()
            }
        }
    }

    fun loadAll(context: Context): List<VaultItem> {
        val metaPrefs = context.getSharedPreferences(META_PREFS, Context.MODE_PRIVATE)
        fun reviewedDay(id: String) = metaPrefs.getLong("rev:$id", 0L)
        fun isFav(id: String) = metaPrefs.getBoolean("fav:$id", false)

        val out = mutableListOf<VaultItem>()

        // 1. Standalone Quick Notes & Vocabulary entries
        for (note in QuickNotesStore(context).loadAll()) {
            val combinedTags = extractTags("${note.quote} ${note.note}")
            out += note.copy(
                tags = combinedTags,
                lastReviewedDay = reviewedDay(note.id),
                favorite = isFav(note.id),
            )
        }

        // 2. EPUB Book Highlights & Notes
        val readerPrefs = context.getSharedPreferences("reader", Context.MODE_PRIVATE)
        val shelf = LocalShelf(readerPrefs)
        for (entry in shelf.entries()) {
            if (entry.ebook) {
                val anns = BookAnnotations.decodeJson(readerPrefs.getString("epub-annotations:${entry.id}", null))
                for (ann in anns) {
                    val vid = "book:${entry.id}:${ann.id}"
                    out += VaultItem(
                        id = vid,
                        kind = VaultSourceKind.BOOK,
                        sourceId = entry.id,
                        sourceTitle = entry.displayTitle,
                        locationLabel = ann.chapterTitle.ifBlank { "Chapter ${ann.chapter + 1}" },
                        quote = ann.quote,
                        note = ann.note,
                        color = ann.color,
                        tags = extractTags(ann.note),
                        createdAt = ann.createdAt,
                        lastReviewedDay = reviewedDay(vid),
                        favorite = isFav(vid),
                    )
                }
            } else if (entry.audiobook) {
                for (bm in shelf.audioBookmarks(entry.id)) {
                    val vid = "audio:${entry.id}:${bm.position}"
                    out += VaultItem(
                        id = vid,
                        kind = VaultSourceKind.AUDIOBOOK,
                        sourceId = entry.id,
                        sourceTitle = entry.displayTitle,
                        locationLabel = AudioFormats.clock(bm.position),
                        quote = bm.note.ifBlank { "Listening bookmark at ${AudioFormats.clock(bm.position)}" },
                        note = "",
                        color = HighlightTone.OCEAN.id,
                        tags = extractTags(bm.note),
                        createdAt = entry.added,
                        lastReviewedDay = reviewedDay(vid),
                        favorite = isFav(vid),
                    )
                }
            }
        }

        // 3. RSS Feed Article Highlights
        for ((article, hl) in FeedStore(context).allArticleHighlights()) {
            val vid = "feed:${article.id}:${hl.id}"
            out += VaultItem(
                id = vid,
                kind = VaultSourceKind.FEED,
                sourceId = article.id,
                sourceTitle = article.title,
                locationLabel = article.feedTitle,
                quote = hl.quote,
                note = hl.note,
                color = hl.color,
                tags = extractTags(hl.note),
                createdAt = hl.createdAt,
                lastReviewedDay = reviewedDay(vid),
                favorite = isFav(vid),
            )
        }

        // 4. Podcast Snips (stored in inkframe-podcasts)
        val podPrefs = context.getSharedPreferences(PodcastStore.PREFS_NAME, Context.MODE_PRIVATE)
        val snipsRaw = podPrefs.getString("podcast_snips_json", null)
        for (m in MiniJson.parseObjectsArray(snipsRaw ?: "[]")) {
            val snipId = m["id"]?.takeIf { it.isNotBlank() } ?: continue
            val epId = m["episodeId"].orEmpty()
            val title = m["title"].orEmpty().ifBlank { "Podcast Episode" }
            val posMs = m["posMs"]?.toLongOrNull() ?: 0L
            val noteText = m["note"].orEmpty()
            val vid = "pod:$snipId"
            out += VaultItem(
                id = vid,
                kind = VaultSourceKind.PODCAST,
                sourceId = epId,
                sourceTitle = title,
                locationLabel = AudioFormats.clock(posMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()),
                quote = noteText.ifBlank { "Podcast snip at ${AudioFormats.clock(posMs.toInt())}" },
                note = "",
                color = HighlightTone.AMBER.id,
                tags = extractTags(noteText),
                createdAt = m["createdAt"]?.toLongOrNull() ?: 0L,
                lastReviewedDay = reviewedDay(vid),
                favorite = isFav(vid),
            )
        }

        // 5. Cinema Scene Bookmarks
        val videoPrefs = context.getSharedPreferences("video-library", Context.MODE_PRIVATE)
        for (key in videoPrefs.getStringSet("files", emptySet()).orEmpty()) {
            val marks = VideoCinemaTools.decodeBookmarks(videoPrefs.getString("bookmarks:$key", null))
            val rawName = videoPrefs.getString("custom-title:$key", null)
                ?: VideoCinemaTools.prettyMediaTitle(videoPrefs.getString("title:$key", "Video") ?: "Video")
            for (bm in marks) {
                val vid = "vid:${key.hashCode()}:${bm.positionMs}"
                out += VaultItem(
                    id = vid,
                    kind = VaultSourceKind.VIDEO,
                    sourceId = key,
                    sourceTitle = rawName,
                    locationLabel = AudioFormats.clock(bm.positionMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()),
                    quote = bm.note.ifBlank { "Scene bookmark at ${AudioFormats.clock(bm.positionMs.toInt())}" },
                    note = "",
                    color = HighlightTone.ROSE.id,
                    tags = extractTags(bm.note),
                    createdAt = videoPrefs.getLong("opened:$key", 0L),
                    lastReviewedDay = reviewedDay(vid),
                    favorite = isFav(vid),
                )
            }
        }

        return out.sortedByDescending(VaultItem::createdAt)
    }

    fun markReviewedToday(context: Context, itemId: String, todayEpochDay: Long = LocalDate.now().toEpochDay()) {
        context.getSharedPreferences(META_PREFS, Context.MODE_PRIVATE)
            .edit().putLong("rev:$itemId", todayEpochDay).apply()
    }

    fun toggleFavorite(context: Context, itemId: String): Boolean {
        val prefs = context.getSharedPreferences(META_PREFS, Context.MODE_PRIVATE)
        val next = !prefs.getBoolean("fav:$itemId", false)
        prefs.edit().putBoolean("fav:$itemId", next).apply()
        return next
    }

    private const val META_PREFS = "inkframe-vault-meta"
}

internal class QuickNotesStore(private val context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun loadAll(): List<VaultItem> {
        val raw = prefs.getString("notes_json", null) ?: return emptyList()
        return MiniJson.parseObjectsArray(raw).mapNotNull { m ->
            val id = m["id"]?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val quote = m["quote"]?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            VaultItem(
                id = id,
                kind = VaultSourceKind.QUICK_NOTE,
                sourceId = id,
                sourceTitle = m["title"].orEmpty().ifBlank { "Quick Note" },
                locationLabel = m["location"].orEmpty().ifBlank { "Personal Note" },
                quote = quote,
                note = m["note"].orEmpty(),
                color = HighlightTone.fromId(m["color"]).id,
                tags = KnowledgeVault.extractTags("$quote ${m["note"].orEmpty()}"),
                createdAt = m["createdAt"]?.toLongOrNull() ?: 0L,
            )
        }
    }

    fun saveNote(title: String, body: String, note: String = "", color: String = HighlightTone.AMBER.id, location: String = "Personal Note") {
        val list = loadAll().toMutableList()
        list.add(
            0,
            VaultItem(
                id = "qn-" + java.util.UUID.randomUUID().toString(),
                kind = VaultSourceKind.QUICK_NOTE,
                sourceId = "",
                sourceTitle = title.trim().ifBlank { "Quick Note" }.take(120),
                locationLabel = location.take(80),
                quote = body.trim().take(2000),
                note = note.trim().take(1500),
                color = HighlightTone.fromId(color).id,
                createdAt = System.currentTimeMillis(),
            ),
        )
        persist(list)
    }

    fun deleteNote(id: String) {
        persist(loadAll().filterNot { it.id == id })
    }

    fun updateNote(id: String, title: String, body: String, note: String = "") {
        val updated = loadAll().map { item ->
            if (item.id == id) {
                item.copy(
                    sourceTitle = title.trim().ifBlank { "Quick Note" }.take(120),
                    quote = body.trim().take(12_000),
                    note = note.trim().take(1500),
                )
            } else item
        }
        persist(updated)
    }

    fun mergeNotes(incoming: List<VaultItem>): Int {
        if (incoming.isEmpty()) return 0
        val current = loadAll().toMutableList()
        val existingIds = current.mapTo(HashSet()) { it.id }
        var added = 0
        for (item in incoming) {
            if (item.id.isNotBlank() && item.quote.isNotBlank() && existingIds.add(item.id)) {
                current += item.copy(kind = VaultSourceKind.QUICK_NOTE)
                added++
            }
        }
        if (added > 0) persist(current)
        return added
    }

    private fun persist(items: List<VaultItem>) {
        val json = buildString {
            append('[')
            items.forEachIndexed { idx, item ->
                if (idx > 0) append(',')
                append('{')
                append("\"id\":\"").append(MiniJson.escape(item.id)).append("\",")
                append("\"title\":\"").append(MiniJson.escape(item.sourceTitle)).append("\",")
                append("\"location\":\"").append(MiniJson.escape(item.locationLabel)).append("\",")
                append("\"quote\":\"").append(MiniJson.escape(item.quote)).append("\",")
                append("\"note\":\"").append(MiniJson.escape(item.note)).append("\",")
                append("\"color\":\"").append(MiniJson.escape(item.color)).append("\",")
                append("\"createdAt\":").append(item.createdAt)
                append('}')
            }
            append(']')
        }
        prefs.edit().putString("notes_json", json).apply()
    }

    companion object {
        const val PREFS_NAME = "inkframe-quick-notes"
    }
}
