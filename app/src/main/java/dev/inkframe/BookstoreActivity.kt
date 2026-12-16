package dev.inkframe

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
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
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.graphics.ColorUtils.blendARGB
import dev.inkframe.ReaderStyle.dp
import dev.inkframe.ReaderStyle.pressable
import dev.inkframe.ReaderStyle.surface
import dev.inkframe.ReaderStyle.text
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Inkframe Paid Bookstore Marketplace.
 * Connects readers to millions of latest commercial Books, Modern Comics & Manga, and Audiobooks
 * with configurable middleman affiliate commission links (Bookshop.org 10%, Libro.fm 10–30%,
 * Google Play Books ~7%, Amazon US/India 4.5%, Rakuten Kobo 5%), Wishlist, and click analytics.
 */
internal class BookstoreActivity : Activity() {
    companion object {
        const val EXTRA_INITIAL_TAB = "bookstore_tab" // "books" | "comics" | "audiobooks" | "wishlist"
    }

    private enum class Tab(val id: String, val label: String, val format: StoreFormat?) {
        BOOKS("books", "Books", StoreFormat.BOOK),
        COMICS("comics", "Comics & Manga", StoreFormat.COMIC),
        AUDIOBOOKS("audiobooks", "Audiobooks", StoreFormat.AUDIOBOOK),
        WISHLIST("wishlist", "Wishlist", null),
    }

    private val uiHandler = Handler(Looper.getMainLooper())
    private val searchWorker = Executors.newSingleThreadExecutor { r ->
        Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            r.run()
        }, "InkframeStoreSearch").apply { isDaemon = true }
    }

    private var activeTab = Tab.BOOKS
    private var selectedCategory = BookstoreCatalog.bookCategories.first()
    private var activeQuery = ""
    private var searching = false
    private var searchGen = 0

    private var visibleTitles: List<StoreTitle> = emptyList()
    private var wishlistIds = emptySet<String>()
    private lateinit var partnerConfig: AffiliatePartnerConfig

    private lateinit var tabBar: LinearLayout
    private lateinit var searchInput: EditText
    private lateinit var categoryBar: LinearLayout
    private lateinit var categoryScroll: HorizontalScrollView
    private lateinit var statusLine: TextView
    private lateinit var listBox: LinearLayout
    private lateinit var listScroll: ScrollView

    override fun onCreate(savedInstanceState: Bundle?) {
        loadAppAppearance()
        super.onCreate(savedInstanceState)
        MediaCategoryMotion.configureClose(this)
        applyAppSystemBars()

        partnerConfig = AffiliatePartnerConfig.load(this)
        wishlistIds = BookstoreCatalog.wishlistIds(this)
        activeTab = when (intent.getStringExtra(EXTRA_INITIAL_TAB)?.lowercase(Locale.ROOT)) {
            "comics" -> Tab.COMICS
            "audiobooks", "audio" -> Tab.AUDIOBOOKS
            "wishlist" -> Tab.WISHLIST
            else -> Tab.BOOKS
        }
        selectedCategory = defaultCategoryFor(activeTab)

        val frame = FrameLayout(this).apply { setBackgroundColor(HomeStyle.background) }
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
            addView(ReaderIcon(this@BookstoreActivity, ReaderIcon.Glyph.LIBRARY, "Back to Library") {
                finish()
            }.apply {
                tintOverride = HomeStyle.ink
                background = pressable(HomeStyle.surface, 12)
            }, LinearLayout.LayoutParams(dp(44), dp(44)))

            val titleCol = LinearLayout(this@BookstoreActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), 0, dp(8), 0)
            }
            titleCol.addView(text("Digital Bookstore", 24f, HomeStyle.ink, ReaderStyle.activeHeadingFace).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                isAccessibilityHeading = true
            })
            titleCol.addView(text("100% Digital · eBooks, Comics & Audio", 12f, HomeStyle.muted))
            addView(titleCol, LinearLayout.LayoutParams(0, -2, 1f))

            addView(text("Partners", 12f, HomeStyle.accent, "sans-serif-medium").apply {
                setPadding(dp(11), dp(6), dp(11), dp(6))
                background = pressable(HomeStyle.surface, 12)
                setOnClickListener { openPartnerSetupDialog() }
            })
        }
        root.addView(header)

        // Tabs
        tabBar = LinearLayout(this).apply { setPadding(dp(16), dp(2), dp(16), dp(6)) }
        root.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(tabBar)
        }, LinearLayout.LayoutParams(-1, -2))

        // Search row
        val searchRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(2), dp(16), dp(6))
        }
        searchInput = EditText(this).apply {
            hint = "Search millions of books, manga & audiobooks…"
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

        // Category chips
        categoryBar = LinearLayout(this).apply { setPadding(dp(16), dp(2), dp(16), dp(6)) }
        categoryScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(categoryBar)
        }
        root.addView(categoryScroll, LinearLayout.LayoutParams(-1, -2))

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
            contextProvider = { "Bookstore · ${activeTab.label}" },
            bottomOffsetDp = 18,
        )
        setContentView(frame)

        reloadDefaultItems()
        renderTabs()
        renderCategories()
        renderList()

        // Silently sync remote digital partner IDs from the configured Inkframe server (if connected)
        val serverUrl = getSharedPreferences("reader", MODE_PRIVATE).getString("community-host", "").orEmpty().trim()
        if (serverUrl.isNotBlank()) {
            searchWorker.execute {
                val synced = BookstoreCatalog.syncRemotePartnerConfig(applicationContext, serverUrl)
                if (synced != partnerConfig) {
                    uiHandler.post {
                        if (!isDestroyed) partnerConfig = synced
                    }
                }
            }
        }
    }

    private fun defaultCategoryFor(tab: Tab): String = when (tab) {
        Tab.BOOKS -> BookstoreCatalog.bookCategories.first()
        Tab.COMICS -> BookstoreCatalog.comicCategories.first()
        Tab.AUDIOBOOKS -> BookstoreCatalog.audiobookCategories.first()
        Tab.WISHLIST -> ""
    }

    private fun reloadDefaultItems() {
        visibleTitles = when (activeTab) {
            Tab.WISHLIST -> BookstoreCatalog.loadWishlist(this)
            else -> BookstoreCatalog.filterCurated(activeTab.format!!, selectedCategory)
        }
    }

    private fun switchTab(tab: Tab) {
        if (activeTab == tab) return
        activeTab = tab
        activeQuery = ""
        searching = false
        searchGen++
        searchInput.setText("")
        statusLine.visibility = View.GONE
        selectedCategory = defaultCategoryFor(tab)
        reloadDefaultItems()
        renderTabs()
        renderCategories()
        renderList()
        listScroll.scrollTo(0, 0)
    }

    private fun renderTabs() {
        tabBar.removeAllViews()
        Tab.entries.forEachIndexed { idx, tab ->
            val selected = tab == activeTab
            val label = if (tab == Tab.WISHLIST && wishlistIds.isNotEmpty()) "${tab.label} (${wishlistIds.size})" else tab.label
            tabBar.addView(text(label, 13f, if (selected) HomeStyle.onAccent else HomeStyle.ink, "sans-serif-medium").apply {
                gravity = Gravity.CENTER
                setPadding(dp(14), 0, dp(14), 0)
                background = pressable(if (selected) HomeStyle.accent else HomeStyle.surface, 14)
                setOnClickListener { switchTab(tab) }
            }, LinearLayout.LayoutParams(-2, dp(36)).apply { if (idx > 0) marginStart = dp(6) })
        }
    }

    private fun renderCategories() {
        categoryBar.removeAllViews()
        val cats = when (activeTab) {
            Tab.BOOKS -> BookstoreCatalog.bookCategories
            Tab.COMICS -> BookstoreCatalog.comicCategories
            Tab.AUDIOBOOKS -> BookstoreCatalog.audiobookCategories
            Tab.WISHLIST -> emptyList()
        }
        categoryScroll.visibility = if (cats.isEmpty()) View.GONE else View.VISIBLE
        cats.forEachIndexed { idx, cat ->
            val selected = activeQuery.isBlank() && cat == selectedCategory
            categoryBar.addView(text(cat, 12f, if (selected) HomeStyle.onAccent else HomeStyle.ink, "sans-serif-medium").apply {
                gravity = Gravity.CENTER
                setPadding(dp(13), 0, dp(13), 0)
                background = pressable(if (selected) HomeStyle.accent else HomeStyle.surface, 16)
                setOnClickListener {
                    activeQuery = ""
                    searchInput.setText("")
                    searching = false
                    statusLine.visibility = View.GONE
                    selectedCategory = cat
                    reloadDefaultItems()
                    renderCategories()
                    renderList()
                }
            }, LinearLayout.LayoutParams(-2, dp(32)).apply { if (idx > 0) marginStart = dp(6) })
        }
    }

    private fun runSearch(raw: String) {
        val q = raw.trim()
        activeQuery = q
        if (activeTab == Tab.WISHLIST) {
            activeTab = Tab.BOOKS
            selectedCategory = defaultCategoryFor(activeTab)
            renderTabs()
        }
        renderCategories()
        if (q.length < 2) {
            searching = false
            statusLine.visibility = View.GONE
            reloadDefaultItems()
            renderList()
            return
        }
        val gen = ++searchGen
        val fmt = activeTab.format ?: StoreFormat.BOOK
        searching = true
        statusLine.text = "Searching global catalog for “$q”…"
        statusLine.visibility = View.VISIBLE
        searchWorker.execute {
            val found = runCatching { BookstoreCatalog.searchLiveCatalog(q, fmt, limit = 24) }.getOrDefault(emptyList())
            uiHandler.post {
                if (isDestroyed || gen != searchGen) return@post
                searching = false
                visibleTitles = found
                statusLine.text = if (found.isEmpty()) {
                    "No results for “$q”. Try another title, author, or ISBN."
                } else {
                    "${found.size} ${fmt.label.lowercase(Locale.ROOT)} found for “$q”"
                }
                renderList()
            }
        }
    }

    private fun renderList() {
        listBox.removeAllViews()

        // Region & partner disclosure ribbon
        val regionLabel = if (partnerConfig.region.equals("IN", true)) "India store" else "Global store"
        val ribbon = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = surface(HomeStyle.surface, 12)
            addView(text("Partner bookstore · $regionLabel · Purchases support Inkframe", 11.5f, HomeStyle.muted).apply {
                maxLines = 2
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
            addView(text(if (partnerConfig.region.equals("IN", true)) "Switch to US" else "Switch to India", 11.5f, HomeStyle.accent, "sans-serif-medium").apply {
                setPadding(dp(9), dp(5), dp(9), dp(5))
                background = pressable(HomeStyle.background, 8)
                setOnClickListener {
                    val next = if (partnerConfig.region.equals("IN", true)) "US" else "IN"
                    partnerConfig = partnerConfig.copy(region = next)
                    AffiliatePartnerConfig.save(this@BookstoreActivity, partnerConfig)
                    renderList()
                }
            })
        }
        listBox.addView(ribbon, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

        if (visibleTitles.isEmpty() && !searching) {
            val msg = if (activeTab == Tab.WISHLIST) {
                "Your wishlist is empty. Tap “Save” on any book, manga, or audiobook to keep it here."
            } else {
                "No titles found. Try searching any latest release, author, or manga series."
            }
            listBox.addView(text(msg, 14f, HomeStyle.muted), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
            return
        }

        visibleTitles.forEach { item ->
            val saved = item.id in wishlistIds
            val accent = when (item.format) {
                StoreFormat.BOOK -> PaletteArea.BOOKS.marker
                StoreFormat.COMIC -> PaletteArea.COMICS.marker
                StoreFormat.AUDIOBOOK -> PaletteArea.AUDIO.marker
            }
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(12), dp(12), dp(12))
                background = pressable(HomeStyle.surface, 14)
                setOnClickListener { openBuySheet(item) }
            }

            // Cover art
            val coverFrame = FrameLayout(this).apply {
                val c1 = blendARGB(HomeStyle.background, accent, 0.35f)
                val c2 = blendARGB(HomeStyle.background, accent, 0.72f)
                background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(c1, c2)).apply {
                    cornerRadius = dp(9).toFloat()
                }
                clipToOutline = true
            }
            val initials = item.title.split(' ').filter(String::isNotBlank).take(2)
                .joinToString("") { it.first().uppercase() }.ifBlank { "BK" }
            coverFrame.addView(text(initials, 18f, Color.WHITE, "serif").apply {
                gravity = Gravity.CENTER
                alpha = 0.85f
            }, FrameLayout.LayoutParams(-1, -1))
            if (item.coverUrl.isNotBlank()) {
                val img = ImageView(this).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                coverFrame.addView(img, FrameLayout.LayoutParams(-1, -1))
                PodcastArtworkCache.bind(this, item.coverUrl, img, ColorDrawable(Color.TRANSPARENT))
            }
            card.addView(coverFrame, LinearLayout.LayoutParams(dp(60), dp(86)).apply { marginEnd = dp(12) })

            val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            body.addView(text(item.title, 16f, HomeStyle.ink, "serif").apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            })
            if (item.author.isNotBlank()) {
                body.addView(text(item.author, 12.5f, HomeStyle.accent, "sans-serif-medium").apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
            }
            val meta = listOf(item.category, item.priceLabel, item.ratingLabel, item.releaseYear)
                .filter(String::isNotBlank).joinToString(" · ")
            if (meta.isNotBlank()) {
                body.addView(text(meta, 11.5f, HomeStyle.muted).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) })
            }
            if (item.description.isNotBlank()) {
                body.addView(text(item.description, 12f, HomeStyle.muted).apply {
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
            }

            val buttons = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            buttons.addView(text("Buy", 12f, HomeStyle.onAccent, "sans-serif-medium").apply {
                setPadding(dp(14), dp(6), dp(14), dp(6))
                background = pressable(HomeStyle.accent, 10)
                setOnClickListener { openBuySheet(item) }
            })
            buttons.addView(text(if (saved) "Saved ★" else "Save", 12f, HomeStyle.ink, "sans-serif-medium").apply {
                setPadding(dp(12), dp(6), dp(12), dp(6))
                background = pressable(HomeStyle.background, 10)
                setOnClickListener {
                    BookstoreCatalog.toggleWishlist(this@BookstoreActivity, item)
                    wishlistIds = BookstoreCatalog.wishlistIds(this@BookstoreActivity)
                    if (activeTab == Tab.WISHLIST) reloadDefaultItems()
                    renderTabs()
                    renderList()
                }
            }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
            body.addView(buttons, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

            card.addView(body, LinearLayout.LayoutParams(0, -2, 1f))
            listBox.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        }

        // Link to Free Library at bottom
        listBox.addView(text("Looking for free classics? Open Free Library ›", 13f, HomeStyle.accent, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(14), dp(12), dp(14))
            background = pressable(HomeStyle.surface, 12)
            setOnClickListener { startActivity(Intent(this@BookstoreActivity, FreeLibraryActivity::class.java)) }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
    }

    private fun openBuySheet(item: StoreTitle) {
        val offers = BookstoreCatalog.buildPurchaseOffers(item, partnerConfig)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(8))
        }
        val subtitle = listOf(item.author, item.publisher, item.releaseYear)
            .filter(String::isNotBlank).joinToString(" · ")
        if (subtitle.isNotBlank()) {
            container.addView(text(subtitle, 13f, HomeStyle.accent, "sans-serif-medium"))
        }
        if (item.description.isNotBlank()) {
            container.addView(text(item.description, 13f, HomeStyle.muted),
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6); bottomMargin = dp(12) })
        }
        container.addView(text("Choose where to buy", 14f, HomeStyle.ink, "sans-serif-medium"),
            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })

        var dialogRef: AlertDialog? = null
        offers.forEach { offer ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(10), dp(12), dp(10))
                background = pressable(HomeStyle.surface, 12)
                setOnClickListener {
                    BookstoreCatalog.recordReferralClick(this@BookstoreActivity, offer.partnerId)
                    dialogRef?.dismiss()
                    runCatching {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(offer.url)))
                    }.onFailure {
                        inkNotice("Couldn’t open store link on this device.", DialogPalette.Home)
                    }
                }
            }
            val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            top.addView(text(offer.partnerName, 14f, HomeStyle.ink, "sans-serif-medium"),
                LinearLayout.LayoutParams(0, -2, 1f))
            top.addView(text("Open ›", 13f, HomeStyle.accent, "sans-serif-medium"))
            row.addView(top)
            row.addView(text(offer.subtitle, 12f, HomeStyle.muted),
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
            container.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }

        if (item.format == StoreFormat.AUDIOBOOK) {
            container.addView(
                text("Tip: DRM-free MP3 audiobooks from Libro.fm can be imported directly into Inkframe’s Audiobooks shelf.", 11.5f, HomeStyle.accent),
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2); bottomMargin = dp(6) },
            )
        }
        container.addView(
            text("Affiliate disclosure: Inkframe may earn a small commission when you purchase through partner bookstore links, at no extra cost to you.", 11f, HomeStyle.muted),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) },
        )

        dialogRef = AlertDialog.Builder(this)
            .setTitle(item.title)
            .setView(ScrollView(this).apply { addView(container) })
            .setNegativeButton("Close", null)
            .inkShow(DialogPalette.Home)
    }

    /**
     * Lets the Inkframe owner configure affiliate partner IDs (Bookshop.org, Amazon US/India,
     * Libro.fm, Google Play Books, Rakuten Kobo) and view referral click stats right inside the app.
     */
    private fun openPartnerSetupDialog() {
        val stats = BookstoreCatalog.loadReferralStats(this)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(8))
        }
        container.addView(text(
            "Earn commissions when readers buy through Inkframe. Enter your affiliate IDs below — every Buy button automatically includes your tags.",
            12.5f, HomeStyle.muted,
        ))
        val statText = if (stats.totalClicks == 0) {
            "Store referrals tracked so far: 0"
        } else {
            val breakdown = stats.clicksByPartner.entries.joinToString(" · ") { "${it.key}: ${it.value}" }
            "Tracked referrals: ${stats.totalClicks} ($breakdown)"
        }
        container.addView(text(statText, 12f, HomeStyle.accent, "sans-serif-medium"),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8); bottomMargin = dp(10) })

        fun field(label: String, hint: String, value: String): EditText {
            container.addView(text(label, 12f, HomeStyle.ink, "sans-serif-medium"),
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
            return EditText(this).apply {
                setText(value)
                this.hint = hint
                setSingleLine()
                setTextColor(HomeStyle.ink)
                setHintTextColor(HomeStyle.muted)
                textSize = 14f
                setPadding(dp(10), dp(8), dp(10), dp(8))
                background = surface(HomeStyle.surface, 10)
            }.also {
                container.addView(it, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) })
            }
        }

        val libroInput = field("Libro.fm Affiliate ID (10%–30% DRM-free audio)", "e.g. inkframe", partnerConfig.libroFmAffiliateId)
        val playInput = field("Google Play Books Partner Token (~7% digital)", "Partnerize campaign token", partnerConfig.playBooksPartnerToken)
        val koboInput = field("Rakuten Kobo Partner Code (5% eBooks)", "Affiliate campaign ID", partnerConfig.koboAffiliateCode)
        val driveThruInput = field("DriveThruComics Affiliate ID (5%–15% digital comics)", "e.g. 123456", partnerConfig.driveThruAffiliateId)
        val amazonInInput = field("Amazon India Tag (Kindle / Audible India)", "e.g. inkframe-21", partnerConfig.amazonInTag)
        val amazonUsInput = field("Amazon US Tag (Kindle / Audible US)", "e.g. inkframe-20", partnerConfig.amazonUsTag)

        AlertDialog.Builder(this)
            .setTitle("Digital Partner Commission Setup")
            .setView(ScrollView(this).apply { addView(container) })
            .setPositiveButton("Save IDs") { _, _ ->
                partnerConfig = partnerConfig.copy(
                    libroFmAffiliateId = libroInput.text.toString().trim(),
                    playBooksPartnerToken = playInput.text.toString().trim(),
                    koboAffiliateCode = koboInput.text.toString().trim(),
                    driveThruAffiliateId = driveThruInput.text.toString().trim(),
                    amazonInTag = amazonInInput.text.toString().trim(),
                    amazonUsTag = amazonUsInput.text.toString().trim(),
                )
                AffiliatePartnerConfig.save(this, partnerConfig)
                inkNotice("Partner IDs saved (${partnerConfig.configuredCount} active).", DialogPalette.Home)
                renderList()
            }
            .setNegativeButton("Cancel", null)
            .inkShow(DialogPalette.Home)
    }

    override fun onDestroy() {
        searchWorker.shutdownNow()
        super.onDestroy()
    }
}
