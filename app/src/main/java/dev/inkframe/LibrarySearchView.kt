package dev.inkframe

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputFilter
import android.text.TextWatcher
import android.text.TextUtils
import android.view.Gravity
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import dev.inkframe.ReaderStyle.dp
import dev.inkframe.ReaderStyle.pressable
import dev.inkframe.ReaderStyle.surface
import dev.inkframe.ReaderStyle.text
import java.util.concurrent.Executors
import java.util.concurrent.Future

internal enum class LibrarySearchKind(val label: String, val icon: InkIcon) {
    ALL("All", InkIcon.BOOK),
    COMIC("Comics", InkIcon.PAGES),
    BOOK("Books", InkIcon.BOOK),
    AUDIOBOOK("Audiobooks", InkIcon.HEADPHONES),
    MUSIC("Music", InkIcon.NOTE),
    VIDEO("Videos", InkIcon.VIDEO),
}

internal data class LibrarySearchHit(
    val id: String,
    val title: String,
    val kind: LibrarySearchKind,
    val subtitle: String = "",
    val terms: String = "",
    val readingEntry: ShelfEntry? = null,
    val lastOpened: Long = 0,
    val inProgress: Boolean = false,
    val artworkSource: android.net.Uri? = null,
    val progressPercent: Int? = null,
)

internal fun matchLibrary(
    library: List<LibrarySearchHit>, query: String, kind: LibrarySearchKind, limit: Int,
): List<LibrarySearchHit> {
    val matches = ShelfSearch.query(query)
    val matchesTitle = ShelfSearch.query(query, matchPrefix = true)
    val direct = ArrayList<LibrarySearchHit>()
    val related = ArrayList<LibrarySearchHit>()
    val exact = ArrayList<LibrarySearchHit>()
    val raw = query.trim()
    if (raw.isEmpty()) return library.asSequence().filter { kind == LibrarySearchKind.ALL || it.kind == kind }.take(limit).toList()
    for (item in library) {
        if (Thread.currentThread().isInterrupted) return emptyList()
        if (kind != LibrarySearchKind.ALL && item.kind != kind) continue
        when {
            item.title.equals(raw, ignoreCase = true) -> if (exact.size < limit) exact += item
            matchesTitle(item.title) -> if (direct.size < limit) direct += item
            matches("${item.title} ${item.terms}") -> if (related.size < limit) related += item
        }
    }
    return (exact.asSequence() + direct.asSequence() + related.asSequence()).take(limit).toList()
}

internal fun loadSearchLibrary(
    context: Context, shelf: LocalShelf, prefs: SharedPreferences,
): List<LibrarySearchHit> = buildList {
    val active = shelf.active()?.id
    for (entry in shelf.entries()) {
        val kind = when {
            entry.ebook -> LibrarySearchKind.BOOK
            entry.audiobook -> LibrarySearchKind.AUDIOBOOK
            else -> LibrarySearchKind.COMIC
        }
        val subtitle = when (kind) {
            LibrarySearchKind.BOOK -> "Chapter ${entry.page + 1}"
            LibrarySearchKind.AUDIOBOOK -> if (entry.audioPosition > 0) AudioFormats.clock(entry.audioPosition) else "Not started"
            else -> "Page ${entry.page + 1}"
        }
        val total = prefs.getInt("extent:${entry.id}", 0)
        val position = if (entry.audiobook) entry.audioPosition else entry.page + 1
        add(LibrarySearchHit(entry.id, entry.displayTitle, kind, subtitle,
            if (prefs.getBoolean("rtl:${entry.id}", false)) "${entry.title} Manga" else entry.title, entry,
            lastOpened = prefs.getLong("opened:${entry.id}", 0),
            inProgress = entry.id == active || entry.page > 0 || entry.panel > 0 ||
                entry.bookOffset > 0 || entry.audioPosition > 0,
            progressPercent = total.takeIf { it > 0 }?.let { musicProgress(position.toLong(), it.toLong(), 100) }))
    }
    val music = context.getSharedPreferences("music-library", Context.MODE_PRIVATE)
    val queued = runCatching {
        org.json.JSONArray(music.getString("queue", "[]")).optString(music.getInt("queue-index", -1))
    }.getOrDefault("")
    for (id in music.getStringSet("tracks", emptySet()).orEmpty().sortedByDescending {
        music.getLong("added:$it", 0)
    }) {
        val source = musicPlaybackSource(context, music, id)
        if (source.scheme !in setOf("content", "file")) continue
        val details = musicDetails(music, id)
        val subtitle = listOfNotNull(details.artist, details.album).distinct().joinToString(" · ")
        add(LibrarySearchHit(id, details.title, LibrarySearchKind.MUSIC, subtitle,
            listOfNotNull(details.artist, details.album, details.albumArtist).joinToString(" "),
            lastOpened = music.getLong("played:$id", music.getLong("added:$id", 0)), inProgress = id == queued,
            artworkSource = source,
            progressPercent = if (id == queued) music.getLong("queue-duration", 0).takeIf { it > 0 }?.let {
                musicProgress(music.getLong("queue-position", 0), it, 100)
            } else null))
    }
    val video = context.getSharedPreferences("video-library", Context.MODE_PRIVATE)
    for (id in video.getStringSet("files", emptySet()).orEmpty().sortedByDescending { video.getLong("opened:$it", 0) }) {
        val name = video.getString("title:$id", "").orEmpty()
        val position = video.getLong("position:$id", 0L)
        add(LibrarySearchHit(id, name.ifBlank { "Video" }, LibrarySearchKind.VIDEO,
            subtitle = if (position > 0) AudioFormats.clock(position.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()) else "",
            lastOpened = video.getLong("opened:$id", 0), inProgress = position > 0,
            artworkSource = android.net.Uri.parse(id),
            progressPercent = video.getLong("duration:$id", 0).takeIf { it > 0 }?.let {
                musicProgress(position, it, 100)
            }))
    }
}

internal class LibrarySearchView(
    context: Context,
    private val loadLibrary: () -> List<LibrarySearchHit>,
    private val covers: ShelfCovers,
    private val open: (LibrarySearchHit) -> Unit,
    close: () -> Unit,
    private val scope: LibrarySearchKind? = null,
) : LinearLayout(context), AutoCloseable {
    private val handler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private var active: Future<*>? = null
    private var generation = 0
    private var catalog: List<LibrarySearchHit>? = null
    private var limit = 48
    private var selected = LibrarySearchKind.ALL
    private val tabs = LinearLayout(context)
    private val boundCovers = mutableListOf<ImageView>()
    private val results = LinearLayout(context).apply { orientation = VERTICAL }
    private val resultScroll = ScrollView(context).apply {
        isVerticalScrollBarEnabled = false
        addView(results)
        setOnScrollChangeListener { _, _, _, _, _ -> covers.loadVisible() }
    }
    private val input = EditText(context).apply {
        hint = scope?.let { "Search ${it.label.lowercase()}" } ?: "Search your library"
        contentDescription = hint
        setSingleLine()
        filters = arrayOf(InputFilter.LengthFilter(200))
        setTextColor(ReaderStyle.INK)
        setHintTextColor(ReaderStyle.MUTED)
        setPadding(context.dp(13), 0, context.dp(13), 0)
        background = context.surface(ReaderStyle.SURFACE, 8, ReaderStyle.RULE)
        imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
    }

    val query get() = input.text.toString()
    val filter get() = selected.name

    init {
        orientation = VERTICAL
        setPadding(context.dp(20), context.dp(14), context.dp(20), context.dp(10))
        setBackgroundColor(ReaderStyle.PAPER)
        val header = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(ReaderIcon(context, ReaderIcon.Glyph.LIBRARY, "Back to library", close),
            LayoutParams(context.dp(48), context.dp(48)))
        header.addView(context.text("Search", 35f, face = "serif").apply { isAccessibilityHeading = true },
            LayoutParams(0, -2, 1f).apply { marginStart = context.dp(12) })
        addView(header)
        addView(input, LayoutParams(-1, context.dp(52)).apply { topMargin = context.dp(14) })
        if (scope == null) addView(HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            isFillViewport = true
            addView(tabs)
        }, LayoutParams(-1, -2).apply { topMargin = context.dp(8) })
        addView(resultScroll, LayoutParams(-1, 0, 1f))
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(value: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun afterTextChanged(value: Editable?) = Unit
            override fun onTextChanged(value: CharSequence?, start: Int, before: Int, count: Int) = resetResults()
        })
    }

    fun start(savedQuery: String, savedFilter: String?, focus: Boolean) {
        selected = scope ?: LibrarySearchKind.entries.firstOrNull { it.name == savedFilter } ?: LibrarySearchKind.ALL
        renderTabs()
        input.setText(savedQuery)
        input.setSelection(input.length())
        if (focus) {
            input.requestFocus()
            input.post { if (isAttachedToWindow) context.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                ?.showSoftInput(input, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT) }
        }
        resetResults()
    }

    private fun renderTabs() {
        tabs.removeAllViews()
        if (scope != null) return
        LibrarySearchKind.entries.forEach { kind ->
            val active = kind == selected
            tabs.addView(context.text(kind.label, 14f, if (active) ReaderStyle.ACCENT else ReaderStyle.INK,
                "sans-serif-medium").apply {
                gravity = Gravity.CENTER
                setPadding(context.dp(12), 0, context.dp(12), 0)
                minWidth = context.dp(48)
                background = context.pressable(if (active) ReaderStyle.SURFACE else ReaderStyle.PAPER, 5)
                isSelected = active
                isFocusable = true
                setOnClickListener {
                    if (!active) {
                        selected = kind
                        renderTabs()
                        resetResults()
                    }
                }
            }, LayoutParams(-2, context.dp(48), 1f))
        }
    }

    private fun resetResults() {
        limit = 48
        resultScroll.scrollTo(0, 0)
        schedule()
    }

    private fun schedule() {
        val token = ++generation
        active?.cancel(true)
        handler.removeCallbacksAndMessages(null)
        val snapshot = catalog
        val query = query
        val filter = selected
        val page = limit
        handler.postDelayed({
            active = worker.submit {
                val data = snapshot ?: loadLibrary()
                val hits = matchLibrary(data, query, filter, page + 1)
                handler.post {
                    if (generation != token || !isAttachedToWindow) return@post
                    catalog = data
                    render(hits.take(page), hits.size > page)
                }
            }
        }, 105)
    }

    private fun render(hits: List<LibrarySearchHit>, more: Boolean) {
        boundCovers.forEach(covers::unbind)
        boundCovers.clear()
        results.removeAllViews()
        if (hits.isEmpty()) {
            results.addView(context.text(
                if (query.isBlank()) "No titles in this section yet." else "No titles match your search.",
                15f, ReaderStyle.MUTED,
            ), LayoutParams(-1, -2).apply { topMargin = context.dp(18) })
        }
        hits.forEach { hit ->
            val row = LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = context.dp(61)
                setPadding(context.dp(9), context.dp(7), context.dp(8), context.dp(7))
                background = context.pressable(ReaderStyle.PAPER, 6)
                isFocusable = true
                setOnClickListener { open(hit) }
            }
            val thumbnail = ImageView(context).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                background = context.surface(ReaderStyle.SURFACE, 5)
                clipToOutline = true
                setImageDrawable(InkIconDrawable(hit.kind.icon, ReaderStyle.ACCENT, context.dp(22)))
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            row.addView(thumbnail, LayoutParams(context.dp(43), context.dp(49)))
            hit.readingEntry?.let {
                covers.bind(it, thumbnail, keepOnRefresh = true)
                boundCovers += thumbnail
            }
            val copy = LinearLayout(context).apply {
                orientation = VERTICAL
                addView(context.text(hit.title, 18f, face = "serif").apply {
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                })
                addView(context.text(listOf(hit.kind.label, hit.subtitle).filter(String::isNotBlank).joinToString(" · "),
                    13f, ReaderStyle.MUTED).apply {
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                })
            }
            row.addView(copy, LayoutParams(0, -2, 1f).apply { marginStart = context.dp(12) })
            results.addView(row)
        }
        if (more) results.addView(context.text("Show more", 15f, ReaderStyle.ACCENT).apply {
            gravity = Gravity.CENTER
            isFocusable = true
            background = context.pressable(ReaderStyle.SURFACE, 6)
            setOnClickListener { limit += 48; schedule() }
        }, LayoutParams(-1, context.dp(50)))
        post { if (isAttachedToWindow) covers.loadVisible() }
    }

    override fun close() {
        boundCovers.forEach(covers::unbind)
        boundCovers.clear()
        generation++
        handler.removeCallbacksAndMessages(null)
        active?.cancel(true)
        worker.shutdownNow()
    }
}
