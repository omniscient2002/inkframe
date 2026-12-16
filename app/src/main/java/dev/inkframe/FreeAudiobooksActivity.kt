package dev.inkframe

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.res.ColorStateList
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
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import dev.inkframe.ReaderStyle.dp
import dev.inkframe.ReaderStyle.pressable
import dev.inkframe.ReaderStyle.surface
import dev.inkframe.ReaderStyle.text
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Native public-domain (CC0) LibriVox Audiobook Browser & Offline Downloader.
 * Downloads chapter-aware `.audioalbum` bundles directly onto Inkframe's Audiobooks shelf.
 */
internal class FreeAudiobooksActivity : Activity() {
    companion object {
        const val EXTRA_DOWNLOADED_ID = "downloaded_audiobook_id"
    }

    private val uiHandler = Handler(Looper.getMainLooper())
    private val searchWorker = Executors.newSingleThreadExecutor { r ->
        Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            r.run()
        }, "InkframeFreeAudioSearch").apply { isDaemon = true }
    }
    private val downloadWorker = Executors.newSingleThreadExecutor { r ->
        Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            r.run()
        }, "InkframeFreeAudioDl").apply { isDaemon = true }
    }

    private var selectedGenre = FreeAudiobookCatalog.genres.first()
    private var activeQuery = ""
    private var books: List<FreeAudiobook> = FreeAudiobookCatalog.featured
    private var searching = false
    private var searchGen = 0
    private var downloadedBookTitles = emptySet<String>()

    private var activeDownload: FreeAudiobook? = null
    private var downloadCancel = AtomicBoolean(false)

    private lateinit var searchInput: EditText
    private lateinit var genreBar: LinearLayout
    private lateinit var statusLine: TextView
    private lateinit var dlBanner: LinearLayout
    private lateinit var dlTitle: TextView
    private lateinit var dlDetail: TextView
    private lateinit var dlProgress: ProgressBar
    private lateinit var listBox: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        loadAppAppearance()
        super.onCreate(savedInstanceState)
        MediaCategoryMotion.configureClose(this)
        applyAppSystemBars()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(AudioStyle.background)
            if (Build.VERSION.SDK_INT >= 30) {
                setOnApplyWindowInsetsListener { v, insets ->
                    val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                    v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                    insets
                }
            }
        }

        val header = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(6))
            addView(ReaderIcon(this@FreeAudiobooksActivity, ReaderIcon.Glyph.LIBRARY, "Back to Audiobooks") {
                finish()
            }.apply {
                tintOverride = AudioStyle.foreground
                background = pressable(AudioStyle.surface, 12)
            }, LinearLayout.LayoutParams(dp(44), dp(44)))

            addView(text("Free Classics", 24f, AudioStyle.foreground, "serif").apply {
                setPadding(dp(12), 0, dp(8), 0)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                isAccessibilityHeading = true
            }, LinearLayout.LayoutParams(0, -2, 1f))

            addView(text("Free Audio", 11f, AudioStyle.accent, "sans-serif-medium").apply {
                setPadding(dp(10), dp(5), dp(10), dp(5))
                background = surface(AudioStyle.surface, 12)
            })
        }
        root.addView(header)

        // Search row
        val searchRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(6))
        }
        searchInput = EditText(this).apply {
            hint = "Search 20,000+ free audiobooks…"
            setSingleLine()
            setTextColor(AudioStyle.foreground)
            setHintTextColor(AudioStyle.secondary)
            textSize = 15f
            setPadding(dp(14), 0, dp(14), 0)
            background = surface(AudioStyle.surface, 12)
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                    runSearch(text.toString())
                    true
                } else false
            }
        }
        searchRow.addView(searchInput, LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(8) })
        searchRow.addView(text("Search", 13f, AudioStyle.onAccent, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            setPadding(dp(14), 0, dp(14), 0)
            background = pressable(AudioStyle.accent, 12)
            setOnClickListener { runSearch(searchInput.text.toString()) }
        }, LinearLayout.LayoutParams(-2, dp(44)))
        root.addView(searchRow)

        // Genre chips
        genreBar = LinearLayout(this).apply { setPadding(dp(16), dp(2), dp(16), dp(6)) }
        root.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(genreBar)
        }, LinearLayout.LayoutParams(-1, -2))

        // Active download banner (hidden unless downloading)
        dlBanner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            background = surface(AudioStyle.surface, 14)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            val top = LinearLayout(this@FreeAudiobooksActivity).apply { gravity = Gravity.CENTER_VERTICAL }
            dlTitle = text("", 14f, AudioStyle.foreground, "sans-serif-medium").apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            top.addView(dlTitle, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
            top.addView(text("Cancel", 12f, AudioStyle.accent, "sans-serif-medium").apply {
                setPadding(dp(10), dp(4), dp(10), dp(4))
                background = pressable(AudioStyle.background, 8)
                setOnClickListener {
                    downloadCancel.set(true)
                    dlDetail.text = "Cancelling…"
                }
            })
            addView(top)
            dlDetail = text("", 12f, AudioStyle.secondary).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            addView(dlDetail, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) })
            dlProgress = ProgressBar(this@FreeAudiobooksActivity, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100
                progressTintList = ColorStateList.valueOf(AudioStyle.accent)
            }
            addView(dlProgress, LinearLayout.LayoutParams(-1, dp(6)).apply { topMargin = dp(6) })
        }
        root.addView(dlBanner, LinearLayout.LayoutParams(-1, -2).apply {
            setMargins(dp(16), dp(4), dp(16), dp(6))
        })

        statusLine = text("", 12f, AudioStyle.secondary).apply {
            setPadding(dp(18), dp(2), dp(18), dp(6))
            visibility = View.GONE
        }
        root.addView(statusLine)

        listBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(28))
        }
        root.addView(ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(listBox)
        }, LinearLayout.LayoutParams(-1, 0, 1f))

        setContentView(root)
        refreshShelfPresence()
        renderGenres()
        renderList()
    }

    private fun refreshShelfPresence() {
        val shelf = LocalShelf(getSharedPreferences("reader", MODE_PRIVATE))
        downloadedBookTitles = shelf.entries()
            .filter(ShelfEntry::audiobook)
            .mapTo(HashSet()) { it.title.lowercase() }
    }

    private fun isOnShelf(book: FreeAudiobook): Boolean {
        val t = book.title.lowercase()
        val st = book.shelfTitle.lowercase()
        return downloadedBookTitles.any { it == st || it == t || it.startsWith("$t ") || it.startsWith("$t —") }
    }

    private fun renderGenres() {
        genreBar.removeAllViews()
        FreeAudiobookCatalog.genres.forEachIndexed { idx, genre ->
            val selected = activeQuery.isBlank() && genre == selectedGenre
            genreBar.addView(text(genre, 12f, if (selected) AudioStyle.onAccent else AudioStyle.foreground, "sans-serif-medium").apply {
                gravity = Gravity.CENTER
                setPadding(dp(13), 0, dp(13), 0)
                background = pressable(if (selected) AudioStyle.accent else AudioStyle.surface, 16)
                setOnClickListener {
                    activeQuery = ""
                    searchInput.setText("")
                    selectedGenre = genre
                    searching = false
                    books = FreeAudiobookCatalog.filterFeatured(genre)
                    statusLine.visibility = View.GONE
                    renderGenres()
                    renderList()
                }
            }, LinearLayout.LayoutParams(-2, dp(34)).apply { if (idx > 0) marginStart = dp(6) })
        }
    }

    private fun runSearch(raw: String) {
        val q = raw.trim()
        activeQuery = q
        renderGenres()
        if (q.length < 2) {
            searching = false
            books = FreeAudiobookCatalog.filterFeatured(selectedGenre)
            statusLine.visibility = View.GONE
            renderList()
            return
        }
        val gen = ++searchGen
        searching = true
        statusLine.text = "Searching LibriVox for “$q”…"
        statusLine.visibility = View.VISIBLE
        searchWorker.execute {
            val found = runCatching { FreeAudiobookCatalog.searchLibriVox(q, limit = 24) }.getOrDefault(emptyList())
            uiHandler.post {
                if (isDestroyed || gen != searchGen) return@post
                searching = false
                books = found
                statusLine.text = if (found.isEmpty()) {
                    "No LibriVox matches for “$q”. Try a shorter title or author last name."
                } else {
                    "${found.size} free public-domain audiobooks for “$q”"
                }
                statusLine.visibility = View.VISIBLE
                renderList()
            }
        }
    }

    private fun renderList() {
        listBox.removeAllViews()
        if (books.isEmpty() && !searching) {
            listBox.addView(text(
                "No audiobooks found. Try searching for Austen, Holmes, Twain, Kafka, or Dickens.",
                14f, AudioStyle.secondary,
            ), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
            return
        }
        books.forEach { book ->
            val onShelf = isOnShelf(book)
            val isDownloadingThis = activeDownload?.id == book.id
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12))
                background = pressable(AudioStyle.surface, 14)
                setOnClickListener { openBookDetail(book) }
            }
            val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            val titleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            titleCol.addView(text(book.title, 17f, AudioStyle.foreground, "serif").apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            })
            if (book.author.isNotBlank()) {
                titleCol.addView(text(book.author, 13f, AudioStyle.accent, "sans-serif-medium").apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
            }
            head.addView(titleCol, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(10) })

            val badgeText = when {
                isDownloadingThis -> "Saving…"
                onShelf -> "On shelf ✓"
                else -> "Download"
            }
            val badgeFg = if (onShelf || isDownloadingThis) AudioStyle.accent else AudioStyle.onAccent
            val badgeBg = if (onShelf || isDownloadingThis) AudioStyle.background else AudioStyle.accent
            head.addView(text(badgeText, 12f, badgeFg, "sans-serif-medium").apply {
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(6), dp(12), dp(6))
                background = pressable(badgeBg, 10)
                setOnClickListener {
                    if (onShelf) {
                        inkNotice("${book.title} is already on your Audiobooks shelf.", DialogPalette.Audio)
                    } else {
                        confirmAndDownload(book)
                    }
                }
            })
            card.addView(head)

            val metaParts = buildList {
                add(book.durationLabel)
                if (book.sectionsCount > 0) add("${book.sectionsCount} chapters")
                add(book.genre)
                add("Free")
            }.joinToString(" · ")
            card.addView(text(metaParts, 11f, AudioStyle.secondary, "sans-serif-medium"),
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5) })

            if (book.description.isNotBlank()) {
                card.addView(text(book.description, 13f, AudioStyle.secondary).apply {
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5) })
            }
            listBox.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        }
    }

    private fun openBookDetail(book: FreeAudiobook) {
        val chaptersLine = if (book.sectionsCount > 0) "${book.sectionsCount} chapters · " else ""
        val message = buildString {
            if (book.author.isNotBlank()) appendLine("By ${book.author}")
            appendLine("${chaptersLine}${book.durationLabel}")
            appendLine("Free classic audiobook · Read by volunteers")
            if (book.description.isNotBlank()) {
                appendLine()
                append(book.description)
            }
        }.trim()
        val builder = AlertDialog.Builder(this)
            .setTitle(book.title)
            .setMessage(message)
            .setNegativeButton("Close", null)
        if (!isOnShelf(book)) {
            builder.setPositiveButton("Download to Audiobooks") { _, _ -> startDownload(book) }
        }
        builder.inkShow(DialogPalette.Audio)
    }

    private fun confirmAndDownload(book: FreeAudiobook) {
        if (activeDownload != null) {
            inkNotice("Finish or cancel the current download first.", DialogPalette.Audio)
            return
        }
        startDownload(book)
    }

    private fun startDownload(book: FreeAudiobook) {
        if (activeDownload != null) {
            inkNotice("Another audiobook is currently downloading.", DialogPalette.Audio)
            return
        }
        activeDownload = book
        downloadCancel = AtomicBoolean(false)
        val cancelToken = downloadCancel
        dlTitle.text = "Downloading ${book.title}"
        dlDetail.text = "Fetching chapter list from LibriVox…"
        dlProgress.isIndeterminate = true
        dlBanner.visibility = View.VISIBLE
        renderList()

        downloadWorker.execute {
            val result = runCatching {
                FreeAudiobookCatalog.downloadToShelf(
                    context = applicationContext,
                    book = book,
                    onProgress = { idx, total, title ->
                        uiHandler.post {
                            if (isDestroyed) return@post
                            dlProgress.isIndeterminate = false
                            dlProgress.max = total.coerceAtLeast(1)
                            dlProgress.progress = (idx - 1).coerceAtLeast(0)
                            dlDetail.text = "Chapter $idx of $total · $title"
                        }
                    },
                    cancelled = cancelToken,
                )
            }
            uiHandler.post {
                if (isDestroyed) return@post
                activeDownload = null
                dlBanner.visibility = View.GONE
                result.fold(
                    onSuccess = { entry ->
                        refreshShelfPresence()
                        renderList()
                        setResult(RESULT_OK, Intent().putExtra(EXTRA_DOWNLOADED_ID, entry.id))
                        AlertDialog.Builder(this)
                            .setTitle("Audiobook ready offline")
                            .setMessage("${book.title} has been added to your Audiobooks shelf with full chapter navigation.")
                            .setNegativeButton("Keep browsing", null)
                            .setPositiveButton("Listen now") { _, _ -> finish() }
                            .inkShow(DialogPalette.Audio)
                    },
                    onFailure = { err ->
                        renderList()
                        val msg = if (cancelToken.get() || err is InterruptedException) {
                            "Download cancelled"
                        } else {
                            err.message ?: "Couldn’t download audiobook."
                        }
                        inkNotice(msg, DialogPalette.Audio, long = true)
                    },
                )
            }
        }
    }

    override fun onDestroy() {
        downloadCancel.set(true)
        searchWorker.shutdownNow()
        downloadWorker.shutdownNow()
        super.onDestroy()
    }

    override fun finish() {
        super.finish()
        MediaCategoryMotion.finishLegacy(this)
    }
}
