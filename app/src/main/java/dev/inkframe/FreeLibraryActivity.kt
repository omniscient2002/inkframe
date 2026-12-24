package dev.inkframe

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.graphics.ColorUtils.blendARGB
import dev.inkframe.ReaderStyle.dp
import dev.inkframe.ReaderStyle.pressable
import dev.inkframe.ReaderStyle.surface
import dev.inkframe.ReaderStyle.text
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Unified Free Library across Books, Comics, and Audiobooks.
 * Every title is legally free (Public Domain or Creative Commons) and downloads directly
 * onto Inkframe's native Books, Comics, or Audiobooks shelf for offline reading & listening.
 */
internal class FreeLibraryActivity : Activity() {
    companion object {
        const val EXTRA_INITIAL_TAB = "free_library_tab" // "books" | "comics" | "audiobooks"
        const val EXTRA_DOWNLOADED_ID = "free_library_downloaded_id"
    }

    private enum class Section(val id: String, val label: String, val searchHint: String) {
        BOOKS("books", "Books", "Search 70,000+ free books…"),
        COMICS("comics", "Comics", "Search free & classic comics…"),
        AUDIOBOOKS("audiobooks", "Audiobooks", "Search 20,000+ free audiobooks…"),
    }

    private val uiHandler = Handler(Looper.getMainLooper())
    private val searchWorker = Executors.newSingleThreadExecutor { r ->
        Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            r.run()
        }, "InkframeFreeLibSearch").apply { isDaemon = true }
    }
    private val downloadWorker = Executors.newSingleThreadExecutor { r ->
        Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            r.run()
        }, "InkframeFreeLibDl").apply { isDaemon = true }
    }

    private var activeSection = Section.BOOKS
    private var selectedBookGenre = FreeLibraryCatalog.bookGenres.first()
    private var selectedComicGenre = FreeLibraryCatalog.comicGenres.first()
    private var selectedAudioGenre = FreeAudiobookCatalog.genres.first()

    private var activeQuery = ""
    private var searching = false
    private var searchGen = 0

    private var visibleBooks: List<FreeBookItem> = FreeLibraryCatalog.featuredBooks
    private var visibleComics: List<FreeComicItem> = FreeLibraryCatalog.featuredComics
    private var visibleAudiobooks: List<FreeAudiobook> = FreeAudiobookCatalog.featured

    private var shelfBookTitles = emptySet<String>()
    private var shelfComicTitles = emptySet<String>()
    private var shelfAudioTitles = emptySet<String>()

    private var activeDownloadId: String? = null
    private var downloadCancel = AtomicBoolean(false)

    private lateinit var tabBar: LinearLayout
    private lateinit var searchInput: EditText
    private lateinit var genreBar: LinearLayout
    private lateinit var statusLine: TextView
    private lateinit var dlBanner: LinearLayout
    private lateinit var dlTitle: TextView
    private lateinit var dlDetail: TextView
    private lateinit var dlProgress: ProgressBar
    private lateinit var listBox: LinearLayout
    private lateinit var listScroll: ScrollView

    override fun onCreate(savedInstanceState: Bundle?) {
        loadAppAppearance()
        super.onCreate(savedInstanceState)
        MediaCategoryMotion.configureClose(this)
        applyAppSystemBars()

        activeSection = when (intent.getStringExtra(EXTRA_INITIAL_TAB)?.lowercase(Locale.ROOT)) {
            "comics" -> Section.COMICS
            "audiobooks", "audio" -> Section.AUDIOBOOKS
            else -> Section.BOOKS
        }

        val frame = FrameLayout(this).apply {
            setBackgroundColor(HomeStyle.background)
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            if (Build.VERSION.SDK_INT >= 30) {
                setOnApplyWindowInsetsListener { v, insets ->
                    val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                    v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                    insets
                }
            }
        }

        // Header
        val header = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(6))
            addView(ReaderIcon(this@FreeLibraryActivity, ReaderIcon.Glyph.LIBRARY, "Back to Library") {
                finish()
            }.apply {
                tintOverride = HomeStyle.ink
                background = pressable(HomeStyle.surface, 12)
            }, LinearLayout.LayoutParams(dp(44), dp(44)))

            val titleCol = LinearLayout(this@FreeLibraryActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), 0, dp(8), 0)
            }
            titleCol.addView(text("Free Library", 24f, HomeStyle.ink, ReaderStyle.activeHeadingFace).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                isAccessibilityHeading = true
            })
            titleCol.addView(text("Books · Comics · Audiobooks", 12f, HomeStyle.muted))
            addView(titleCol, LinearLayout.LayoutParams(0, -2, 1f))

            if (AppEdition.showBookstore) {
                addView(text("Store ›", 12f, HomeStyle.accent, "sans-serif-medium").apply {
                    setPadding(dp(11), dp(6), dp(11), dp(6))
                    background = pressable(HomeStyle.surface, 12)
                    setOnClickListener {
                        startActivity(Intent(this@FreeLibraryActivity, BookstoreActivity::class.java))
                    }
                })
            }
        }
        root.addView(header)

        // 3-section segmented tab bar
        tabBar = LinearLayout(this).apply {
            setPadding(dp(16), dp(2), dp(16), dp(6))
        }
        root.addView(tabBar)

        // Search row
        val searchRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(2), dp(16), dp(6))
        }
        searchInput = EditText(this).apply {
            hint = activeSection.searchHint
            setSingleLine()
            setTextColor(HomeStyle.ink)
            setHintTextColor(HomeStyle.muted)
            textSize = 15f
            setPadding(dp(14), 0, dp(14), 0)
            background = surface(HomeStyle.surface, 12)
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                    runSearch(text.toString())
                    true
                } else false
            }
        }
        searchRow.addView(searchInput, LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginEnd = dp(8) })
        searchRow.addView(text("Search", 13f, HomeStyle.onAccent, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            setPadding(dp(14), 0, dp(14), 0)
            background = pressable(HomeStyle.accent, 12)
            setOnClickListener { runSearch(searchInput.text.toString()) }
        }, LinearLayout.LayoutParams(-2, dp(42)))
        root.addView(searchRow)

        // Genre chips
        genreBar = LinearLayout(this).apply { setPadding(dp(16), dp(2), dp(16), dp(6)) }
        root.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(genreBar)
        }, LinearLayout.LayoutParams(-1, -2))

        // Download progress banner
        dlBanner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            background = surface(HomeStyle.surface, 14)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            val top = LinearLayout(this@FreeLibraryActivity).apply { gravity = Gravity.CENTER_VERTICAL }
            dlTitle = text("", 14f, HomeStyle.ink, "sans-serif-medium").apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            top.addView(dlTitle, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
            top.addView(text("Cancel", 12f, HomeStyle.accent, "sans-serif-medium").apply {
                setPadding(dp(10), dp(4), dp(10), dp(4))
                background = pressable(HomeStyle.background, 8)
                setOnClickListener {
                    downloadCancel.set(true)
                    dlDetail.text = "Cancelling…"
                }
            })
            addView(top)
            dlDetail = text("", 12f, HomeStyle.muted).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            addView(dlDetail, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) })
            dlProgress = ProgressBar(this@FreeLibraryActivity, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100
                progressTintList = ColorStateList.valueOf(HomeStyle.accent)
            }
            addView(dlProgress, LinearLayout.LayoutParams(-1, dp(6)).apply { topMargin = dp(6) })
        }
        root.addView(dlBanner, LinearLayout.LayoutParams(-1, -2).apply {
            setMargins(dp(16), dp(4), dp(16), dp(6))
        })

        statusLine = text("", 12f, HomeStyle.muted).apply {
            setPadding(dp(18), dp(2), dp(18), dp(6))
            visibility = View.GONE
        }
        root.addView(statusLine)

        listBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(80))
        }
        listScroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(listBox)
        }
        root.addView(listScroll, LinearLayout.LayoutParams(-1, 0, 1f))

        frame.addView(root, FrameLayout.LayoutParams(-1, -1))
        StickyNotesAssistant.attachTo(
            activity = this,
            host = frame,
            contextProvider = { "Free Library · ${activeSection.label}" },
            bottomOffsetDp = 18,
        )
        setContentView(frame)

        refreshShelfPresence()
        renderTabs()
        renderGenres()
        renderList()
    }

    private fun refreshShelfPresence() {
        val entries = LocalShelf(getSharedPreferences("reader", MODE_PRIVATE)).entries()
        shelfBookTitles = entries.filter(ShelfEntry::ebook).mapTo(HashSet()) { it.title.lowercase(Locale.ROOT) }
        shelfComicTitles = entries.filter { !it.ebook && !it.audiobook }.mapTo(HashSet()) { it.title.lowercase(Locale.ROOT) }
        shelfAudioTitles = entries.filter(ShelfEntry::audiobook).mapTo(HashSet()) { it.title.lowercase(Locale.ROOT) }
    }

    private fun isOnShelf(titles: Set<String>, title: String, shelfTitle: String): Boolean {
        val t = title.lowercase(Locale.ROOT)
        val st = shelfTitle.lowercase(Locale.ROOT)
        return titles.any { it == st || it == t || it.startsWith("$t ") || it.startsWith("$t —") }
    }

    private fun switchSection(section: Section) {
        if (activeSection == section) return
        activeSection = section
        activeQuery = ""
        searching = false
        searchGen++
        searchInput.setText("")
        searchInput.hint = section.searchHint
        statusLine.visibility = View.GONE
        visibleBooks = FreeLibraryCatalog.filterBooks(selectedBookGenre)
        visibleComics = FreeLibraryCatalog.filterComics(selectedComicGenre)
        visibleAudiobooks = FreeAudiobookCatalog.filterFeatured(selectedAudioGenre)
        renderTabs()
        renderGenres()
        renderList()
        listScroll.scrollTo(0, 0)
    }

    private fun renderTabs() {
        tabBar.removeAllViews()
        Section.entries.forEachIndexed { idx, section ->
            val selected = section == activeSection
            val count = when (section) {
                Section.BOOKS -> FreeLibraryCatalog.featuredBooks.size
                Section.COMICS -> FreeLibraryCatalog.featuredComics.size
                Section.AUDIOBOOKS -> FreeAudiobookCatalog.featured.size
            }
            tabBar.addView(text("${section.label} ($count)", 13f, if (selected) HomeStyle.onAccent else HomeStyle.ink, "sans-serif-medium").apply {
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                background = pressable(if (selected) HomeStyle.accent else HomeStyle.surface, 14)
                setOnClickListener { switchSection(section) }
            }, LinearLayout.LayoutParams(0, dp(38), 1f).apply {
                if (idx > 0) marginStart = dp(6)
            })
        }
    }

    private fun renderGenres() {
        genreBar.removeAllViews()
        val genres = when (activeSection) {
            Section.BOOKS -> FreeLibraryCatalog.bookGenres
            Section.COMICS -> FreeLibraryCatalog.comicGenres
            Section.AUDIOBOOKS -> FreeAudiobookCatalog.genres
        }
        val current = when (activeSection) {
            Section.BOOKS -> selectedBookGenre
            Section.COMICS -> selectedComicGenre
            Section.AUDIOBOOKS -> selectedAudioGenre
        }
        genres.forEachIndexed { idx, genre ->
            val selected = activeQuery.isBlank() && genre == current
            genreBar.addView(text(genre, 12f, if (selected) HomeStyle.onAccent else HomeStyle.ink, "sans-serif-medium").apply {
                gravity = Gravity.CENTER
                setPadding(dp(13), 0, dp(13), 0)
                background = pressable(if (selected) HomeStyle.accent else HomeStyle.surface, 16)
                setOnClickListener {
                    activeQuery = ""
                    searchInput.setText("")
                    searching = false
                    statusLine.visibility = View.GONE
                    when (activeSection) {
                        Section.BOOKS -> {
                            selectedBookGenre = genre
                            visibleBooks = FreeLibraryCatalog.filterBooks(genre)
                        }
                        Section.COMICS -> {
                            selectedComicGenre = genre
                            visibleComics = FreeLibraryCatalog.filterComics(genre)
                        }
                        Section.AUDIOBOOKS -> {
                            selectedAudioGenre = genre
                            visibleAudiobooks = FreeAudiobookCatalog.filterFeatured(genre)
                        }
                    }
                    renderGenres()
                    renderList()
                }
            }, LinearLayout.LayoutParams(-2, dp(32)).apply { if (idx > 0) marginStart = dp(6) })
        }
    }

    private fun runSearch(raw: String) {
        val q = raw.trim()
        activeQuery = q
        renderGenres()
        if (q.length < 2) {
            searching = false
            statusLine.visibility = View.GONE
            visibleBooks = FreeLibraryCatalog.filterBooks(selectedBookGenre)
            visibleComics = FreeLibraryCatalog.filterComics(selectedComicGenre)
            visibleAudiobooks = FreeAudiobookCatalog.filterFeatured(selectedAudioGenre)
            renderList()
            return
        }
        val gen = ++searchGen
        val section = activeSection
        searching = true
        statusLine.text = "Searching ${section.label.lowercase(Locale.ROOT)} for “$q”…"
        statusLine.visibility = View.VISIBLE
        searchWorker.execute {
            when (section) {
                Section.BOOKS -> {
                    val found = runCatching { FreeLibraryCatalog.searchBooks(q) }.getOrDefault(emptyList())
                    uiHandler.post {
                        if (isDestroyed || gen != searchGen) return@post
                        searching = false
                        visibleBooks = found
                        statusLine.text = if (found.isEmpty()) "No free books found for “$q”." else "${found.size} free books for “$q”"
                        renderList()
                    }
                }
                Section.COMICS -> {
                    val found = FreeLibraryCatalog.searchComics(q)
                    uiHandler.post {
                        if (isDestroyed || gen != searchGen) return@post
                        searching = false
                        visibleComics = found
                        statusLine.text = if (found.isEmpty()) "No free comics matched “$q”." else "${found.size} free comics for “$q”"
                        renderList()
                    }
                }
                Section.AUDIOBOOKS -> {
                    val found = runCatching { FreeAudiobookCatalog.searchLibriVox(q, limit = 24) }.getOrDefault(emptyList())
                    uiHandler.post {
                        if (isDestroyed || gen != searchGen) return@post
                        searching = false
                        visibleAudiobooks = found
                        statusLine.text = if (found.isEmpty()) "No free audiobooks found for “$q”." else "${found.size} free audiobooks for “$q”"
                        renderList()
                    }
                }
            }
        }
    }

    private fun renderList() {
        listBox.removeAllViews()
        when (activeSection) {
            Section.BOOKS -> renderBooks()
            Section.COMICS -> renderComics()
            Section.AUDIOBOOKS -> renderAudiobooks()
        }
    }

    private fun renderBooks() {
        if (visibleBooks.isEmpty() && !searching) {
            listBox.addView(text("No books found. Try searching for Austen, Tagore, Kafka, or Verne.", 14f, HomeStyle.muted),
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
            return
        }
        visibleBooks.forEach { book ->
            val onShelf = isOnShelf(shelfBookTitles, book.title, book.shelfTitle)
            val isDl = activeDownloadId == book.id
            listBox.addView(buildMediaCard(
                title = book.title,
                creator = book.author,
                meta = "${book.genre} · ${book.sizeLabel} · ${book.licenseLabel}",
                description = book.description,
                coverUrl = book.coverUrl,
                accentColor = PaletteArea.BOOKS.marker,
                actionLabel = when {
                    isDl -> "Downloading…"
                    onShelf -> "On shelf ✓"
                    else -> "Get Book"
                },
                actionFilled = !onShelf && !isDl,
                onCardClick = { showBookDetail(book, onShelf) },
                onActionClick = {
                    if (onShelf) openBookshelfItem(book.title, book.shelfTitle, isBook = true)
                    else startBookDownload(book)
                },
            ), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        }
    }

    private fun renderComics() {
        if (visibleComics.isEmpty() && !searching) {
            listBox.addView(text("No comics found. Try Pepper & Carrot, Little Nemo, or Black Terror.", 14f, HomeStyle.muted),
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
            return
        }
        visibleComics.forEach { comic ->
            val onShelf = isOnShelf(shelfComicTitles, comic.title, comic.shelfTitle)
            val isDl = activeDownloadId == comic.id
            val yr = if (comic.year.isNotBlank()) " · ${comic.year}" else ""
            listBox.addView(buildMediaCard(
                title = comic.title,
                creator = comic.creator,
                meta = "${comic.genre}$yr · ${comic.sizeLabel} · ${comic.licenseLabel}",
                description = comic.description,
                coverUrl = comic.coverUrl,
                accentColor = PaletteArea.COMICS.marker,
                actionLabel = when {
                    isDl -> "Downloading…"
                    onShelf -> "On shelf ✓"
                    else -> "Get Comic"
                },
                actionFilled = !onShelf && !isDl,
                onCardClick = { showComicDetail(comic, onShelf) },
                onActionClick = {
                    if (onShelf) openBookshelfItem(comic.title, comic.shelfTitle, isBook = false)
                    else startComicDownload(comic)
                },
            ), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        }
    }

    private fun renderAudiobooks() {
        if (visibleAudiobooks.isEmpty() && !searching) {
            listBox.addView(text("No audiobooks found. Try Sherlock, Tagore, Austen, or Wells.", 14f, HomeStyle.muted),
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
            return
        }
        visibleAudiobooks.forEach { book ->
            val onShelf = isOnShelf(shelfAudioTitles, book.title, book.shelfTitle)
            val isDl = activeDownloadId == "audio-${book.id}"
            val chapters = if (book.sectionsCount > 0) " · ${book.sectionsCount} chapters" else ""
            listBox.addView(buildMediaCard(
                title = book.title,
                creator = book.author,
                meta = "${book.genre} · ${book.durationLabel}$chapters · Free Audio",
                description = book.description,
                coverUrl = "",
                accentColor = PaletteArea.AUDIO.marker,
                actionLabel = when {
                    isDl -> "Downloading…"
                    onShelf -> "On shelf ✓"
                    else -> "Download"
                },
                actionFilled = !onShelf && !isDl,
                onCardClick = { showAudiobookDetail(book, onShelf) },
                onActionClick = {
                    if (onShelf) finishWithTitle(book.title, book.shelfTitle)
                    else startAudiobookDownload(book)
                },
            ), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        }
    }

    private fun buildMediaCard(
        title: String,
        creator: String,
        meta: String,
        description: String,
        coverUrl: String,
        accentColor: Int,
        actionLabel: String,
        actionFilled: Boolean,
        onCardClick: () -> Unit,
        onActionClick: () -> Unit,
    ): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = pressable(HomeStyle.surface, 14)
            setOnClickListener { onCardClick() }
        }

        // Cover thumbnail with stylized fallback badge
        val coverFrame = FrameLayout(this).apply {
            val base = blendARGB(HomeStyle.background, accentColor, 0.35f)
            val dark = blendARGB(HomeStyle.background, accentColor, 0.72f)
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(base, dark)).apply {
                cornerRadius = dp(9).toFloat()
            }
            clipToOutline = true
        }
        val initials = title.split(' ').filter(String::isNotBlank).take(2).joinToString("") { it.first().uppercase() }.ifBlank { "IF" }
        coverFrame.addView(text(initials, 19f, Color.WHITE, "serif").apply {
            gravity = Gravity.CENTER
            alpha = 0.85f
        }, FrameLayout.LayoutParams(-1, -1))
        if (coverUrl.isNotBlank()) {
            val img = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            coverFrame.addView(img, FrameLayout.LayoutParams(-1, -1))
            PodcastArtworkCache.bind(this, coverUrl, img, android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        }
        card.addView(coverFrame, LinearLayout.LayoutParams(dp(58), dp(82)).apply { marginEnd = dp(12) })

        // Details column
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body.addView(text(title, 16f, HomeStyle.ink, "serif").apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })
        if (creator.isNotBlank()) {
            body.addView(text(creator, 12.5f, HomeStyle.accent, "sans-serif-medium").apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
        }
        body.addView(text(meta, 11.5f, HomeStyle.muted).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) })
        if (description.isNotBlank()) {
            body.addView(text(description, 12f, HomeStyle.muted).apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        }

        val actionRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(text(actionLabel, 12f, if (actionFilled) HomeStyle.onAccent else HomeStyle.accent, "sans-serif-medium").apply {
                setPadding(dp(12), dp(6), dp(12), dp(6))
                background = pressable(if (actionFilled) HomeStyle.accent else HomeStyle.background, 10)
                setOnClickListener { onActionClick() }
            })
        }
        body.addView(actionRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        card.addView(body, LinearLayout.LayoutParams(0, -2, 1f))
        return card
    }

    private fun showBookDetail(book: FreeBookItem, onShelf: Boolean) {
        AlertDialog.Builder(this)
            .setTitle(book.title)
            .setMessage(buildString {
                append(book.author)
                append("\n${book.genre} · ${book.sizeLabel} · ${book.licenseLabel}")
                append("\n\n${book.description}")
                append("\n\nDownloads directly to your Inkframe Books shelf for distraction-free offline reading.")
            })
            .setPositiveButton(if (onShelf) "Open on shelf" else "Download to Books") { _, _ ->
                if (onShelf) openBookshelfItem(book.title, book.shelfTitle, isBook = true)
                else startBookDownload(book)
            }
            .setNegativeButton("Close", null)
            .inkShow(DialogPalette.Home)
    }

    private fun showComicDetail(comic: FreeComicItem, onShelf: Boolean) {
        AlertDialog.Builder(this)
            .setTitle(comic.title)
            .setMessage(buildString {
                append(comic.creator)
                if (comic.year.isNotBlank()) append(" (${comic.year})")
                append("\n${comic.genre} · ${comic.sizeLabel} · ${comic.licenseLabel}")
                append("\n\n${comic.description}")
                append("\n\nDownloads directly to your Inkframe Comics shelf with guided panel reading.")
            })
            .setPositiveButton(if (onShelf) "Open on shelf" else "Download to Comics") { _, _ ->
                if (onShelf) openBookshelfItem(comic.title, comic.shelfTitle, isBook = false)
                else startComicDownload(comic)
            }
            .setNegativeButton("Close", null)
            .inkShow(DialogPalette.Home)
    }

    private fun showAudiobookDetail(book: FreeAudiobook, onShelf: Boolean) {
        AlertDialog.Builder(this)
            .setTitle(book.title)
            .setMessage(buildString {
                if (book.author.isNotBlank()) append("By ${book.author}\n")
                append("${book.durationLabel}")
                if (book.sectionsCount > 0) append(" · ${book.sectionsCount} chapters")
                append("\n\n${book.description}")
                append("\n\nVolunteer-read public-domain recording. Downloads offline to your Audiobooks shelf.")
            })
            .setPositiveButton(if (onShelf) "Open on shelf" else "Download Offline") { _, _ ->
                if (onShelf) finishWithTitle(book.title, book.shelfTitle)
                else startAudiobookDownload(book)
            }
            .setNegativeButton("Close", null)
            .inkShow(DialogPalette.Home)
    }

    private fun openBookshelfItem(title: String, shelfTitle: String, isBook: Boolean) {
        val entries = LocalShelf(getSharedPreferences("reader", MODE_PRIVATE)).entries()
            .filter { if (isBook) it.ebook else (!it.ebook && !it.audiobook) }
        val t = title.lowercase(Locale.ROOT)
        val st = shelfTitle.lowercase(Locale.ROOT)
        val match = entries.firstOrNull {
            val l = it.title.lowercase(Locale.ROOT)
            l == st || l == t || l.startsWith("$t ") || l.startsWith("$t —")
        }
        if (match != null) {
            setResult(RESULT_OK, Intent().putExtra(EXTRA_DOWNLOADED_ID, match.id))
            finish()
        } else {
            inkNotice("Already on your shelf.", DialogPalette.Home)
        }
    }

    private fun finishWithTitle(title: String, shelfTitle: String) {
        val entries = LocalShelf(getSharedPreferences("reader", MODE_PRIVATE)).entries().filter(ShelfEntry::audiobook)
        val t = title.lowercase(Locale.ROOT)
        val st = shelfTitle.lowercase(Locale.ROOT)
        val match = entries.firstOrNull {
            val l = it.title.lowercase(Locale.ROOT)
            l == st || l == t || l.startsWith("$t ") || l.startsWith("$t —")
        }
        if (match != null) {
            setResult(RESULT_OK, Intent().putExtra(EXTRA_DOWNLOADED_ID, match.id))
            finish()
        } else {
            inkNotice("Already on your Audiobooks shelf.", DialogPalette.Home)
        }
    }

    private fun startBookDownload(book: FreeBookItem) {
        if (activeDownloadId != null) {
            inkNotice("Wait for the current download to finish or tap Cancel.", DialogPalette.Home)
            return
        }
        beginBanner(book.id, "Downloading ${book.title}…", "Connecting to library…")
        downloadWorker.execute {
            runCatching {
                FreeLibraryCatalog.downloadBookToShelf(
                    context = applicationContext,
                    book = book,
                    onProgress = { pct, detail ->
                        uiHandler.post {
                            if (isDestroyed) return@post
                            dlProgress.progress = pct
                            dlDetail.text = detail
                        }
                    },
                    cancelled = downloadCancel,
                )
            }.onSuccess { entry ->
                EreaderSync.autoDeliverRemoteBook(
                    context = applicationContext,
                    title = book.title,
                    author = book.author,
                    sourceUrl = book.epubUrl,
                    coverUrl = book.coverUrl,
                    format = "epub",
                    description = book.description,
                    genre = book.genre,
                    externalId = book.id,
                    sizeBytes = book.sizeBytes,
                )
                val syncedNote = if (EreaderSync.isAutoSendEnabled(applicationContext)) {
                    "Saved to your Books shelf & queued for your eReaders (Kobo Clara BW · OPDS · Inbox)."
                } else {
                    "Saved to your Books shelf for offline reading."
                }
                finishDownloadSuccess(entry, book.title, "Read now", syncedNote)
            }.onFailure(::finishDownloadFailure)
        }
    }

    private fun startComicDownload(comic: FreeComicItem) {
        if (activeDownloadId != null) {
            inkNotice("Wait for the current download to finish or tap Cancel.", DialogPalette.Home)
            return
        }
        beginBanner(comic.id, "Downloading ${comic.title}…", "Connecting to archive…")
        downloadWorker.execute {
            runCatching {
                FreeLibraryCatalog.downloadComicToShelf(
                    context = applicationContext,
                    comic = comic,
                    onProgress = { pct, detail ->
                        uiHandler.post {
                            if (isDestroyed) return@post
                            dlProgress.progress = pct
                            dlDetail.text = detail
                        }
                    },
                    cancelled = downloadCancel,
                )
            }.onSuccess { entry ->
                EreaderSync.autoDeliverLocalBook(applicationContext, java.io.File(filesDir, entry.id), comic.title, comic.creator)
                val syncedNote = if (EreaderSync.isAutoSendEnabled(applicationContext)) {
                    "Saved to your Comics shelf & queued for your eReaders."
                } else {
                    "Saved to your Comics shelf for offline reading."
                }
                finishDownloadSuccess(entry, comic.title, "Read now", syncedNote)
            }.onFailure(::finishDownloadFailure)
        }
    }

    private fun startAudiobookDownload(book: FreeAudiobook) {
        if (activeDownloadId != null) {
            inkNotice("Wait for the current download to finish or tap Cancel.", DialogPalette.Home)
            return
        }
        beginBanner("audio-${book.id}", "Downloading ${book.title}…", "Fetching chapters…")
        downloadWorker.execute {
            runCatching {
                FreeAudiobookCatalog.downloadToShelf(
                    context = applicationContext,
                    book = book,
                    onProgress = { chIdx, total, chTitle ->
                        uiHandler.post {
                            if (isDestroyed) return@post
                            dlProgress.progress = if (total > 0) ((chIdx * 100) / total).coerceIn(4, 99) else 50
                            dlDetail.text = "Chapter $chIdx of $total · $chTitle"
                        }
                    },
                    cancelled = downloadCancel,
                )
            }.onSuccess { entry ->
                finishDownloadSuccess(entry, book.title, "Listen now", "Saved to your Audiobooks shelf for offline listening.")
            }.onFailure(::finishDownloadFailure)
        }
    }

    private fun beginBanner(id: String, title: String, detail: String) {
        activeDownloadId = id
        downloadCancel = AtomicBoolean(false)
        dlBanner.visibility = View.VISIBLE
        dlTitle.text = title
        dlDetail.text = detail
        dlProgress.progress = 4
        renderList()
    }

    private fun finishDownloadSuccess(entry: ShelfEntry, title: String, cta: String, msg: String) {
        uiHandler.post {
            if (isDestroyed) return@post
            activeDownloadId = null
            dlBanner.visibility = View.GONE
            refreshShelfPresence()
            renderList()
            AlertDialog.Builder(this)
                .setTitle("Added to your library")
                .setMessage("“$title”\n\n$msg")
                .setPositiveButton(cta) { _, _ ->
                    setResult(RESULT_OK, Intent().putExtra(EXTRA_DOWNLOADED_ID, entry.id))
                    finish()
                }
                .setNegativeButton("Keep browsing", null)
                .inkShow(DialogPalette.Home)
        }
    }

    private fun finishDownloadFailure(err: Throwable) {
        uiHandler.post {
            if (isDestroyed) return@post
            activeDownloadId = null
            dlBanner.visibility = View.GONE
            renderList()
            if (err is InterruptedException || downloadCancel.get()) {
                inkNotice("Download cancelled.", DialogPalette.Home)
            } else {
                inkNotice(err.message ?: "Couldn’t complete download right now.", DialogPalette.Home, long = true)
            }
        }
    }

    override fun onDestroy() {
        downloadCancel.set(true)
        searchWorker.shutdownNow()
        downloadWorker.shutdownNow()
        super.onDestroy()
    }
}
