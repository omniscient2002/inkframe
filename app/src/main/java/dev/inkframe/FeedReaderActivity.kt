package dev.inkframe

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.text.Html
import android.text.InputType
import android.text.Spannable
import android.text.SpannableString
import android.text.TextUtils
import android.text.style.BackgroundColorSpan
import android.view.ActionMode
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import dev.inkframe.ReaderStyle.dp
import dev.inkframe.ReaderStyle.pressable
import dev.inkframe.ReaderStyle.surface
import dev.inkframe.ReaderStyle.text
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Inkframe's Essential Daily Reading & RSS/Atom Reader:
 * - Dedicated **Essential Daily Reading** page curating the best 10–15 deduplicated,
 *   diverse articles daily across **Science**, **Ideas**, **Technology**, and **World**
 * - Preloaded 10 essential sources + 4 open editorial complements, all optional to unsubscribe
 * - Automatic background RSS/Atom refresh using conditional GET (`ETag`/`Last-Modified`/`304`)
 * - Bookmarks, chronological Reading History, offline caching, highlights into Notes Vault,
 *   neural read-aloud, Bionic reading, and 1-tap EPUB export
 * - Strict publisher copyright & licensing respect: prioritizes legally available full text
 *   and opens the original publisher article for summary-only / subscription publishers
 */
internal class FeedReaderActivity : Activity() {
    private enum class Tab(val label: String) {
        DAILY("Daily"),
        ALL("All Feeds"),
        BOOKMARKS("Bookmarks"),
        HISTORY("History"),
        SOURCES("Sources"),
    }

    private val store by lazy { FeedStore(this) }
    private val uiHandler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            r.run()
        }, "InkframeFeedWork").apply { isDaemon = true }
    }
    private val refreshPool = Executors.newFixedThreadPool(3) { r ->
        Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            r.run()
        }, "InkframeFeedSync").apply { isDaemon = true }
    }
    private val readingClock by lazy { ActivityJournal(applicationContext) }
    private val editionDateFmt = SimpleDateFormat("EEEE, d MMMM", Locale.getDefault())
    private val historyDateFmt = SimpleDateFormat("d MMM · HH:mm", Locale.getDefault())

    private var readingStartMs = 0L
    private var sources: List<FeedSource> = emptyList()
    private var cachedDailyEdition: List<FeedArticle> = emptyList()
    private var cachedReadIds: Set<String> = emptySet()
    private var cachedBookmarkedIds: Set<String> = emptySet()
    private var initialLoading = true
    private var activeTab = Tab.DAILY
    private var dailyPillarFilter: FeedPillar? = null
    private var allPillarFilter: FeedPillar? = null
    private var activeSourceFilter: String? = null
    private var unreadOnlyInAll = false
    private var allSearchQuery = ""
    private var allPageLimit = PAGE_SIZE

    private var openArticle: FeedArticle? = null
    private var readAloud: BookReadAloud? = null
    private var articleFontSize = 18f
    private var refreshingInBackground = false
    private var predictiveBackCallback: OnBackInvokedCallback? = null

    private lateinit var root: LinearLayout
    private lateinit var headerTitle: TextView
    private lateinit var statusText: TextView
    private lateinit var tabScroll: HorizontalScrollView
    private lateinit var tabBar: LinearLayout
    private lateinit var contentScroll: ScrollView
    private lateinit var contentBox: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        loadAppAppearance()
        super.onCreate(savedInstanceState)
        MediaCategoryMotion.configureClose(this)
        applyAppSystemBars()

        articleFontSize = getSharedPreferences(FeedStore.PREFS_NAME, MODE_PRIVATE).getFloat("font_size", 18f)

        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(FeedsStyle.background)
            if (Build.VERSION.SDK_INT >= 30) {
                setOnApplyWindowInsetsListener { v, insets ->
                    val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                    v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                    insets
                }
            }
        }

        val topBar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(6))
            addView(ReaderIcon(this@FeedReaderActivity, ReaderIcon.Glyph.LIBRARY, "Back") {
                handleBack()
            }.apply {
                tintOverride = FeedsStyle.ink
                background = pressable(FeedsStyle.surface, 12)
            }, LinearLayout.LayoutParams(dp(44), dp(44)))

            headerTitle = text("Daily Reading", 22f, FeedsStyle.ink, "serif").apply {
                setPadding(dp(12), 0, dp(8), 0)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                isAccessibilityHeading = true
            }
            addView(headerTitle, LinearLayout.LayoutParams(0, -2, 1f))

            addView(text("+ Add", 13f, FeedsStyle.onAccent, "sans-serif-medium").apply {
                gravity = Gravity.CENTER
                setPadding(dp(14), 0, dp(14), 0)
                background = pressable(FeedsStyle.accent, 20)
                setOnClickListener { openAddMenu() }
            }, LinearLayout.LayoutParams(-2, dp(38)))
        }
        root.addView(topBar)

        statusText = text("", 12f, FeedsStyle.muted).apply {
            setPadding(dp(16), dp(2), dp(16), dp(6))
            visibility = View.GONE
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        root.addView(statusText)

        tabBar = LinearLayout(this).apply { setPadding(dp(14), dp(2), dp(14), dp(6)) }
        tabScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(tabBar)
        }
        root.addView(tabScroll, LinearLayout.LayoutParams(-1, -2))

        contentBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(6), dp(16), dp(28))
        }
        contentScroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(contentBox)
        }
        root.addView(contentScroll, LinearLayout.LayoutParams(-1, 0, 1f))

        val host = android.widget.FrameLayout(this).apply {
            addView(root, android.widget.FrameLayout.LayoutParams(-1, -1))
        }
        StickyNotesAssistant.attachTo(
            activity = this,
            host = host,
            contextProvider = { openArticle?.let { "${it.feedTitle} · ${it.title}" } ?: "Daily Reading" },
            bottomOffsetDp = 24,
        )
        setContentView(host)

        if (Build.VERSION.SDK_INT >= 33) {
            val cb = OnBackInvokedCallback { handleBack() }
            predictiveBackCallback = cb
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb)
        }

        val requestedId = intent.getStringExtra(OPEN_ARTICLE_ID)
        render()
        reloadSnapshotAsync(requestedArticleId = requestedId, scheduleAutoRefresh = true)
    }

    private data class FeedUiSnapshot(
        val sources: List<FeedSource>,
        val readIds: Set<String>,
        val dailyEdition: List<FeedArticle>,
        val bookmarkedIds: Set<String>,
    )

    private fun buildSnapshot(): FeedUiSnapshot {
        val loaded = store.loadSourcesLightweight(maxArticlesPerFeed = 35)
        val all = loaded.flatMap(FeedSource::articles)
        val readIds = store.readArticleIds(all)
        val daily = DailyReadingEngine.curateDailyReading(
            articles = all,
            readIds = readIds,
            targetCount = DailyReadingEngine.DEFAULT_DAILY_TARGET,
        )
        val bookmarked = store.bookmarkedIds()
        return FeedUiSnapshot(loaded, readIds, daily, bookmarked)
    }

    private fun applySnapshot(snap: FeedUiSnapshot) {
        initialLoading = false
        sources = snap.sources
        cachedReadIds = snap.readIds
        cachedDailyEdition = snap.dailyEdition
        cachedBookmarkedIds = snap.bookmarkedIds
    }

    private fun reloadSnapshotAsync(
        requestedArticleId: String? = null,
        scheduleAutoRefresh: Boolean = false,
        onDone: (() -> Unit)? = null,
    ) {
        worker.execute {
            val snap = buildSnapshot()
            val requestedArt = requestedArticleId?.takeIf { it.isNotBlank() }?.let { id ->
                store.findArticleById(id) ?: snap.sources.flatMap(FeedSource::articles).firstOrNull { it.id == id }
            }
            uiHandler.post {
                if (isDestroyed) return@post
                applySnapshot(snap)
                if (requestedArt != null) openArticle = requestedArt
                if (openArticle == null || requestedArt != null) render()
                onDone?.invoke()
                if (scheduleAutoRefresh && store.autoRefreshEnabled) {
                    val hasArticles = snap.sources.any { it.articles.isNotEmpty() }
                    uiHandler.postDelayed({
                        if (!isDestroyed) refreshStaleFeedsInBackground(forceInitial = !hasArticles)
                    }, if (hasArticles) 900L else 120L)
                }
            }
        }
    }

    private fun render() {
        val reading = openArticle
        if (reading != null) {
            tabScroll.visibility = View.GONE
            headerTitle.text = reading.feedTitle
            renderArticleReader(reading)
            return
        }
        flushReadingTime()
        stopNarrator()
        tabScroll.visibility = View.VISIBLE
        headerTitle.text = when {
            activeTab == Tab.DAILY -> "Daily Reading"
            activeSourceFilter != null -> sources.firstOrNull { it.feedUrl == activeSourceFilter }?.title ?: "Feeds"
            else -> "Feeds"
        }
        renderTabs()
        contentBox.removeAllViews()
        contentScroll.scrollTo(0, 0)
        when (activeTab) {
            Tab.DAILY -> renderEssentialDailyReadingTab()
            Tab.ALL -> renderAllFeedsTab()
            Tab.BOOKMARKS -> renderBookmarksTab()
            Tab.HISTORY -> renderHistoryTab()
            Tab.SOURCES -> renderSourcesTab()
        }
    }

    private fun renderTabs() {
        tabBar.removeAllViews()
        val bookmarkedCount = if (initialLoading) cachedBookmarkedIds.size else store.bookmarkedIds().size
        Tab.entries.forEachIndexed { idx, tab ->
            val selected = tab == activeTab
            val label = when (tab) {
                Tab.BOOKMARKS -> if (bookmarkedCount > 0) "Bookmarks ($bookmarkedCount)" else "Bookmarks"
                Tab.SOURCES -> "Sources (${sources.size})"
                else -> tab.label
            }
            tabBar.addView(text(label, 12f, if (selected) FeedsStyle.onAccent else FeedsStyle.ink, "sans-serif-medium").apply {
                gravity = Gravity.CENTER
                setPadding(dp(13), 0, dp(13), 0)
                background = pressable(if (selected) FeedsStyle.accent else FeedsStyle.surface, 10)
                setOnClickListener {
                    if (activeTab != tab) {
                        activeTab = tab
                        if (tab != Tab.ALL) activeSourceFilter = null
                        allPageLimit = PAGE_SIZE
                        render()
                    }
                }
            }, LinearLayout.LayoutParams(-2, dp(38)).apply { if (idx > 0) marginStart = dp(6) })
        }
    }

    // ==================== ESSENTIAL DAILY READING PAGE ====================

    private fun renderEssentialDailyReadingTab() {
        if (initialLoading) {
            val masthead = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(16), dp(16), dp(16))
                background = surface(FeedsStyle.surface, 16)
                addView(text(editionDateFmt.format(Date()).uppercase(Locale.getDefault()), 11f, FeedsStyle.accent, "sans-serif-medium"))
                addView(text("Essential Daily Reading", 23f, FeedsStyle.ink, "serif"),
                    LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
                addView(text("Preparing today’s curated edition…", 13f, FeedsStyle.muted),
                    LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
            }
            contentBox.addView(masthead, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
            return
        }
        val allArticles = sources.flatMap(FeedSource::articles)
        val readIds = cachedReadIds
        val bookmarkedIds = store.bookmarkedIds()
        val fullEdition = cachedDailyEdition
        val visibleEdition = if (dailyPillarFilter == null) {
            fullEdition
        } else {
            val fromEdition = fullEdition.filter { FeedPillar.fromId(it.pillar) == dailyPillarFilter }
            if (fromEdition.size >= 4) fromEdition
            else DailyReadingEngine.deduplicateArticles(
                allArticles.filter { FeedPillar.fromId(it.pillar) == dailyPillarFilter },
            ).take(12)
        }

        // Dated Masthead Card
        val masthead = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(14))
            background = surface(FeedsStyle.surface, 16)
        }
        val dateRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        dateRow.addView(text(editionDateFmt.format(Date()).uppercase(Locale.getDefault()), 11f, FeedsStyle.accent, "sans-serif-medium"),
            LinearLayout.LayoutParams(0, -2, 1f))
        val editionPill = if (fullEdition.isNotEmpty()) "${fullEdition.size} curated reads" else if (refreshingInBackground) "Refreshing…" else "${sources.size} sources"
        dateRow.addView(text(editionPill, 11f, FeedsStyle.muted, "sans-serif-medium"))
        masthead.addView(dateRow)

        masthead.addView(text("Essential Daily Reading", 23f, FeedsStyle.ink, "serif"),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })

        val pillarsCovered = fullEdition.map { FeedPillar.fromId(it.pillar).label }.distinct().joinToString(" · ")
        val subtitle = if (pillarsCovered.isNotBlank()) {
            "Today's top stories across $pillarsCovered."
        } else {
            "Today's top reads across Science, Ideas, Technology & World."
        }
        masthead.addView(text(subtitle, 12f, FeedsStyle.muted),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })

        val mastActions = LinearLayout(this).apply { setPadding(0, dp(12), 0, 0) }
        mastActions.addView(text(if (refreshingInBackground) "Updating…" else "Refresh", 12f, FeedsStyle.onAccent, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            background = pressable(FeedsStyle.accent, 10)
            setOnClickListener { refreshAllFeeds(force = true) }
        }, LinearLayout.LayoutParams(0, dp(36), 1.15f).apply { marginEnd = dp(6) })
        mastActions.addView(text("Save offline", 12f, FeedsStyle.ink, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            background = pressable(FeedsStyle.background, 10)
            setOnClickListener { cacheArticlesOffline(fullEdition) }
        }, LinearLayout.LayoutParams(0, dp(36), 1f).apply { marginEnd = dp(6) })
        mastActions.addView(text("Sources", 12f, FeedsStyle.accent, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            background = pressable(FeedsStyle.background, 10)
            setOnClickListener {
                activeTab = Tab.SOURCES
                render()
            }
        }, LinearLayout.LayoutParams(0, dp(36), 0.75f))
        masthead.addView(mastActions)
        contentBox.addView(masthead, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

        // Pillar Filter Chips (All, Science, Ideas, Technology, World)
        val pillarRow = LinearLayout(this)
        val filterChoices: List<Pair<FeedPillar?, String>> = listOf(null to "All Pillars") +
            FeedPillar.corePillars.map { it to it.label }
        filterChoices.forEach { (pillar, label) ->
            val on = dailyPillarFilter == pillar
            pillarRow.addView(text(label, 12f, if (on) FeedsStyle.onAccent else FeedsStyle.ink, "sans-serif-medium").apply {
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(6), dp(12), dp(6))
                background = pressable(if (on) FeedsStyle.accent else FeedsStyle.surface, 16)
                setOnClickListener {
                    dailyPillarFilter = pillar
                    render()
                }
            }, LinearLayout.LayoutParams(-2, dp(34)).apply { marginEnd = dp(6) })
        }
        contentBox.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(pillarRow)
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

        if (sources.isEmpty()) {
            renderNoSourcesCard()
            return
        }

        if (visibleEdition.isEmpty()) {
            val emptyMsg = if (refreshingInBackground) {
                "Importing real articles from your ${sources.size} subscribed publications…"
            } else if (dailyPillarFilter != null) {
                "No articles fetched yet for ${dailyPillarFilter?.label}. Tap Refresh edition above."
            } else {
                "Tap Refresh edition above to import today’s real articles from your RSS sources."
            }
            contentBox.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(18), dp(16), dp(18))
                background = surface(FeedsStyle.surface, 14)
                addView(text(emptyMsg, 14f, FeedsStyle.muted))
            }, LinearLayout.LayoutParams(-1, -2))
            return
        }

        // #1 Lead Editorial Feature Card (hero thumbnail)
        renderEditorialCard(
            article = visibleEdition.first(),
            isHero = true,
            isBookmarked = visibleEdition.first().id in bookmarkedIds,
            isRead = visibleEdition.first().id in readIds,
        )

        // Remaining curated reads (#2..#15)
        for (i in 1 until visibleEdition.size) {
            val art = visibleEdition[i]
            renderEditorialCard(
                article = art,
                isHero = false,
                isBookmarked = art.id in bookmarkedIds,
                isRead = art.id in readIds,
            )
        }

        // Editorial footer note
        contentBox.addView(text(
            "Every headline, summary, and thumbnail comes directly from its publisher’s official RSS/Atom feed. Full-text reading is enabled only where legally provided; other articles open directly on the publisher’s site.",
            11f, FeedsStyle.muted,
        ), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
    }

    private fun renderEditorialCard(
        article: FeedArticle,
        isHero: Boolean,
        isBookmarked: Boolean,
        isRead: Boolean,
    ) {
        val pillarLabel = FeedPillar.fromId(article.pillar).label
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = pressable(FeedsStyle.surface, 14)
            setOnClickListener { openArticleItem(article) }
        }

        if (isHero && article.thumbnailUrl.isNotBlank()) {
            val heroImg = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = surface(FeedsStyle.background, 12)
                clipToOutline = true
            }
            FeedThumbnailCache.bind(this, article.thumbnailUrl, heroImg, hideOnFailure = true)
            card.addView(heroImg, LinearLayout.LayoutParams(-1, dp(185)).apply { bottomMargin = dp(10) })
        }

        val bodyRow = LinearLayout(this).apply { gravity = Gravity.TOP }
        val textCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        // Eyebrow: Publication · Pillar · Date · Reading Time
        val eyebrow = listOfNotNull(
            article.feedTitle,
            pillarLabel.takeIf { it != "Custom" },
            article.pubDate.takeIf { it.isNotBlank() },
            formatReadTimeBadge(article),
        ).joinToString(" · ")
        textCol.addView(text(eyebrow, 11f, FeedsStyle.accent, "sans-serif-medium").apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })

        textCol.addView(text(article.title, if (isHero) 20f else 16f, if (isRead) FeedsStyle.muted else FeedsStyle.ink, "serif").apply {
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })

        if (article.excerpt.isNotBlank()) {
            textCol.addView(text(article.excerpt, 13f, FeedsStyle.muted).apply {
                maxLines = if (isHero) 3 else 2
                ellipsize = TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5) })
        }
        bodyRow.addView(textCol, LinearLayout.LayoutParams(0, -2, 1f))

        if (!isHero && article.thumbnailUrl.isNotBlank()) {
            val thumb = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = surface(FeedsStyle.background, 10)
                clipToOutline = true
            }
            FeedThumbnailCache.bind(this, article.thumbnailUrl, thumb, hideOnFailure = true)
            bodyRow.addView(thumb, LinearLayout.LayoutParams(dp(86), dp(86)).apply {
                marginStart = dp(12)
                topMargin = dp(2)
            })
        }
        card.addView(bodyRow)

        // Bottom badge & 1-tap bookmark strip
        val foot = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, 0)
        }
        val modeTag = when {
            article.isFullText -> "Full text · Offline ready"
            DailyReadingEngine.policyForUrl(article.feedUrl) == FeedContentPolicy.OPEN_FULL_TEXT -> "Open essay · Reader available"
            else -> "Summary · Opens on publisher ↗"
        }
        foot.addView(text(modeTag, 11f, FeedsStyle.muted), LinearLayout.LayoutParams(0, -2, 1f))

        if (isRead) {
            foot.addView(text("Read", 11f, FeedsStyle.muted).apply { setPadding(0, 0, dp(8), 0) })
        }

        val bmBtn = text(if (isBookmarked) "★ Saved" else "☆ Save", 11f, if (isBookmarked) FeedsStyle.accent else FeedsStyle.ink, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = pressable(FeedsStyle.background, 10)
            setOnClickListener {
                val nowSaved = !store.isStarred(article.id)
                store.setStarred(article.id, nowSaved)
                inkNotice(if (nowSaved) "Saved to Bookmarks" else "Removed from Bookmarks", DialogPalette.Feeds)
                render()
            }
        }
        foot.addView(bmBtn)
        card.addView(foot)

        contentBox.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
    }

    private fun formatReadTimeBadge(article: FeedArticle): String =
        if (article.isFullText) "${article.readMinutes} min read" else "~${article.readMinutes} min"

    // ==================== ALL FEEDS TAB ====================

    private fun renderAllFeedsTab() {
        if (sources.isEmpty()) {
            renderNoSourcesCard()
            return
        }

        // Search box
        val searchRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val searchInput = EditText(this).apply {
            hint = "Search articles, topics, publications…"
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setText(allSearchQuery)
            setSelection(length())
            setTextColor(FeedsStyle.ink)
            setHintTextColor(FeedsStyle.muted)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = surface(FeedsStyle.surface, 12)
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                    allSearchQuery = text?.toString()?.trim().orEmpty()
                    allPageLimit = PAGE_SIZE
                    render()
                    true
                } else false
            }
        }
        searchRow.addView(searchInput, LinearLayout.LayoutParams(0, dp(42), 1f))
        searchRow.addView(text(if (allSearchQuery.isBlank()) "Filter" else "Clear", 12f, FeedsStyle.onAccent, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            setPadding(dp(12), 0, dp(12), 0)
            background = pressable(FeedsStyle.accent, 12)
            setOnClickListener {
                allSearchQuery = if (allSearchQuery.isNotBlank()) "" else searchInput.text?.toString()?.trim().orEmpty()
                allPageLimit = PAGE_SIZE
                render()
            }
        }, LinearLayout.LayoutParams(-2, dp(42)).apply { marginStart = dp(6) })
        contentBox.addView(searchRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })

        // Action bar
        val actionBar = LinearLayout(this).apply { setPadding(0, 0, 0, dp(8)) }
        actionBar.addView(text("Refresh", 12f, FeedsStyle.accent, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            background = pressable(FeedsStyle.surface, 10)
            setOnClickListener { refreshAllFeeds(force = true) }
        }, LinearLayout.LayoutParams(0, dp(36), 1f).apply { marginEnd = dp(6) })
        actionBar.addView(text(if (unreadOnlyInAll) "Unread only ✓" else "All articles", 12f, if (unreadOnlyInAll) FeedsStyle.onAccent else FeedsStyle.ink, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            background = pressable(if (unreadOnlyInAll) FeedsStyle.accent else FeedsStyle.surface, 10)
            setOnClickListener {
                unreadOnlyInAll = !unreadOnlyInAll
                allPageLimit = PAGE_SIZE
                render()
            }
        }, LinearLayout.LayoutParams(0, dp(36), 1.1f).apply { marginEnd = dp(6) })
        actionBar.addView(text("Mark read", 12f, FeedsStyle.ink, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            background = pressable(FeedsStyle.surface, 10)
            setOnClickListener {
                store.markAllRead(activeSourceFilter)
                render()
                inkNotice("Marked articles as read", DialogPalette.Feeds)
            }
        }, LinearLayout.LayoutParams(0, dp(36), 0.9f))
        contentBox.addView(actionBar)

        // Source / Pillar chip strip
        val chipRow = LinearLayout(this)
        val filterPills = mutableListOf<Triple<String?, FeedPillar?, String>>(Triple(null, null, "All"))
        FeedPillar.corePillars.forEach { p -> filterPills += Triple(null, p, p.label) }
        sources.forEach { s -> filterPills += Triple(s.feedUrl, null, s.title) }
        filterPills.forEach { (url, pillar, label) ->
            val on = (url != null && activeSourceFilter == url) ||
                (url == null && pillar != null && activeSourceFilter == null && allPillarFilter == pillar) ||
                (url == null && pillar == null && activeSourceFilter == null && allPillarFilter == null)
            chipRow.addView(text(label, 12f, if (on) FeedsStyle.onAccent else FeedsStyle.ink, "sans-serif-medium").apply {
                gravity = Gravity.CENTER
                maxLines = 1
                setPadding(dp(11), dp(5), dp(11), dp(5))
                background = pressable(if (on) FeedsStyle.accent else FeedsStyle.surface, 14)
                setOnClickListener {
                    activeSourceFilter = url
                    allPillarFilter = pillar
                    allPageLimit = PAGE_SIZE
                    render()
                }
            }, LinearLayout.LayoutParams(-2, dp(32)).apply { marginEnd = dp(6) })
        }
        contentBox.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(chipRow)
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

        val q = allSearchQuery.lowercase(Locale.ROOT)
        val raw = sources
            .filter { activeSourceFilter == null || it.feedUrl.equals(activeSourceFilter, true) }
            .filter { allPillarFilter == null || FeedPillar.fromId(it.pillar) == allPillarFilter }
            .flatMap(FeedSource::articles)
            .let(DailyReadingEngine::deduplicateArticles)
            .filter { !unreadOnlyInAll || !store.isRead(it.id) }
            .filter {
                q.isBlank() ||
                    it.title.lowercase(Locale.ROOT).contains(q) ||
                    it.feedTitle.lowercase(Locale.ROOT).contains(q) ||
                    it.excerpt.lowercase(Locale.ROOT).contains(q)
            }
            .sortedByDescending { it.pubEpochMs }

        if (raw.isEmpty()) {
            contentBox.addView(text(
                if (q.isNotBlank()) "No articles matched “$allSearchQuery”."
                else "No articles here yet. Tap Refresh to pull the latest publisher feeds.",
                14f, FeedsStyle.muted,
            ), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
            return
        }

        val bookmarkedIds = store.bookmarkedIds()
        val visibleCount = allPageLimit.coerceAtMost(raw.size)
        for (i in 0 until visibleCount) {
            val art = raw[i]
            renderEditorialCard(art, isHero = false, isBookmarked = art.id in bookmarkedIds, isRead = store.isRead(art.id))
        }
        val remaining = raw.size - visibleCount
        if (remaining > 0) {
            contentBox.addView(text("Load more articles ($remaining remaining)", 13f, FeedsStyle.accent, "sans-serif-medium").apply {
                gravity = Gravity.CENTER
                background = pressable(FeedsStyle.surface, 12)
                setOnClickListener {
                    allPageLimit += PAGE_SIZE
                    val y = contentScroll.scrollY
                    render()
                    contentScroll.post { contentScroll.scrollTo(0, y) }
                }
            }, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(4) })
        }
    }

    // ==================== BOOKMARKS TAB ====================

    private fun renderBookmarksTab() {
        val saved = store.bookmarkedArticles()
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(text("Bookmarked Articles (${saved.size})", 20f, FeedsStyle.ink, "serif"),
            LinearLayout.LayoutParams(0, -2, 1f))
        if (saved.isNotEmpty()) {
            head.addView(text("Save offline", 12f, FeedsStyle.accent, "sans-serif-medium").apply {
                setPadding(dp(10), dp(6), dp(4), dp(6))
                setOnClickListener { cacheArticlesOffline(saved) }
            })
        }
        contentBox.addView(head, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

        if (saved.isEmpty()) {
            contentBox.addView(text(
                "Tap ☆ Save on any article to bookmark it here. Bookmarks stay saved even if you unsubscribe from a source.",
                14f, FeedsStyle.muted,
            ), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
            return
        }
        saved.forEach { art ->
            renderEditorialCard(art, isHero = false, isBookmarked = true, isRead = store.isRead(art.id))
        }
    }

    // ==================== READING HISTORY TAB ====================

    private fun renderHistoryTab() {
        val history = store.readingHistory(80)
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(text("Reading History", 20f, FeedsStyle.ink, "serif"),
            LinearLayout.LayoutParams(0, -2, 1f))
        if (history.isNotEmpty()) {
            head.addView(text("Clear", 12f, FeedsStyle.accent, "sans-serif-medium").apply {
                setPadding(dp(10), dp(6), dp(4), dp(6))
                setOnClickListener {
                    AlertDialog.Builder(this@FeedReaderActivity)
                        .setTitle("Clear reading history?")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Clear") { _, _ ->
                            store.clearHistory()
                            render()
                        }.inkShow(DialogPalette.Feeds)
                }
            })
        }
        contentBox.addView(head, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

        if (history.isEmpty()) {
            contentBox.addView(text(
                "Articles you open from Essential Daily Reading or any RSS feed will appear here chronologically.",
                14f, FeedsStyle.muted,
            ), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
            return
        }

        history.forEach { entry ->
            val card = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(10), dp(12), dp(10))
                background = pressable(FeedsStyle.surface, 12)
                setOnClickListener {
                    val found = store.findArticleById(entry.articleId)
                    if (found != null) {
                        openArticleItem(found)
                    } else if (entry.link.startsWith("http", true)) {
                        openExternalUrl(entry.link)
                    }
                }
            }
            if (entry.thumbnailUrl.isNotBlank()) {
                val img = ImageView(this).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    background = surface(FeedsStyle.background, 8)
                    clipToOutline = true
                }
                FeedThumbnailCache.bind(this, entry.thumbnailUrl, img, hideOnFailure = true)
                card.addView(img, LinearLayout.LayoutParams(dp(56), dp(56)).apply { marginEnd = dp(10) })
            }
            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val pillar = FeedPillar.fromId(entry.pillar).label
            col.addView(text("${entry.feedTitle} · $pillar", 11f, FeedsStyle.accent, "sans-serif-medium"))
            col.addView(text(entry.title, 15f, FeedsStyle.ink, "serif").apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
            col.addView(text("${historyDateFmt.format(Date(entry.readAtMs))} · ~${entry.readMinutes} min", 11f, FeedsStyle.muted),
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
            card.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
            contentBox.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }
    }

    // ==================== SOURCES MANAGER TAB ====================

    private fun renderSourcesTab() {
        val bar = LinearLayout(this).apply { setPadding(0, 0, 0, dp(10)) }
        bar.addView(text("Refresh all", 12f, FeedsStyle.onAccent, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            background = pressable(FeedsStyle.accent, 10)
            setOnClickListener { refreshAllFeeds(force = true) }
        }, LinearLayout.LayoutParams(0, dp(38), 1f).apply { marginEnd = dp(6) })
        bar.addView(text(if (store.autoRefreshEnabled) "Auto-update" else "Paused", 12f, FeedsStyle.ink, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            background = pressable(FeedsStyle.surface, 10)
            setOnClickListener {
                store.autoRefreshEnabled = !store.autoRefreshEnabled
                inkNotice(if (store.autoRefreshEnabled) "Automatic updates on" else "Automatic updates paused", DialogPalette.Feeds)
                render()
            }
        }, LinearLayout.LayoutParams(0, dp(38), 1f).apply { marginEnd = dp(6) })
        bar.addView(text("Backup", 12f, FeedsStyle.accent, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            background = pressable(FeedsStyle.surface, 10)
            setOnClickListener {
                AlertDialog.Builder(this@FeedReaderActivity).setTitle("Feed List Backup")
                    .setItems(arrayOf("Import feed list", "Export feed list")) { _, i ->
                        if (i == 0) pickOpmlImport() else pickOpmlExport()
                    }.setNegativeButton("Close", null).inkShow(DialogPalette.Feeds)
            }
        }, LinearLayout.LayoutParams(0, dp(38), 0.7f))
        contentBox.addView(bar)

        val grouped = linkedMapOf<FeedPillar, MutableList<FeedSource>>()
        for (p in listOf(FeedPillar.SCIENCE, FeedPillar.IDEAS, FeedPillar.TECHNOLOGY, FeedPillar.WORLD, FeedPillar.CUSTOM)) {
            grouped[p] = mutableListOf()
        }
        for (src in sources) {
            val p = FeedPillar.fromId(src.pillar)
            grouped[p]?.add(src)
        }

        for ((pillar, list) in grouped) {
            if (list.isEmpty()) continue
            contentBox.addView(text("${pillar.label.uppercase(Locale.ROOT)} (${list.size})", 11f, FeedsStyle.accent, "sans-serif-medium"),
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8); bottomMargin = dp(6) })
            list.forEach { src -> renderSourceCard(src) }
        }

        // Removed preloaded Essential Sources (1-tap re-subscribe anytime!)
        val removed = store.unsubscribedPreloadedSources()
        if (removed.isNotEmpty()) {
            contentBox.addView(text("REMOVED ESSENTIAL SOURCES (TAP TO RESTORE)", 11f, FeedsStyle.accent, "sans-serif-medium"),
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14); bottomMargin = dp(6) })
            removed.forEach { preset ->
                val row = LinearLayout(this).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    background = pressable(FeedsStyle.surface, 12)
                    setOnClickListener {
                        worker.execute {
                            store.resubscribePreloaded(preset)
                            val snap = buildSnapshot()
                            uiHandler.post {
                                if (isDestroyed) return@post
                                applySnapshot(snap)
                                render()
                                subscribeFeed(preset.feedUrl)
                            }
                        }
                    }
                }
                row.addView(LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(text(preset.title, 15f, FeedsStyle.ink, "serif"))
                    addView(text("${preset.pillar.label} · ${preset.contentPolicy.badgeLabel}", 11f, FeedsStyle.muted))
                }, LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(text("+ Restore", 12f, FeedsStyle.accent, "sans-serif-medium"))
                contentBox.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
            }
        }

        // Additional Curated High-Signal Sources
        val subscribedCanon = sources.mapTo(HashSet()) { DailyReadingEngine.canonicalUrl(it.feedUrl) }
        val extras = DailyReadingEngine.optionalDirectory.filterNot { DailyReadingEngine.canonicalUrl(it.feedUrl) in subscribedCanon }
        if (extras.isNotEmpty()) {
            contentBox.addView(text("MORE CURATED EDITORIAL SOURCES", 11f, FeedsStyle.accent, "sans-serif-medium"),
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14); bottomMargin = dp(6) })
            extras.forEach { preset ->
                val row = LinearLayout(this).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    background = pressable(FeedsStyle.surface, 12)
                    setOnClickListener { subscribeFeed(preset.feedUrl) }
                }
                row.addView(LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(text(preset.title, 15f, FeedsStyle.ink, "serif"))
                    addView(text("${preset.pillar.label} · ${preset.licenseNote}", 11f, FeedsStyle.muted).apply {
                        maxLines = 2
                        ellipsize = TextUtils.TruncateAt.END
                    })
                }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
                row.addView(text("+ Add", 12f, FeedsStyle.onAccent, "sans-serif-medium").apply {
                    setPadding(dp(10), dp(5), dp(10), dp(5))
                    background = pressable(FeedsStyle.accent, 10)
                })
                contentBox.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
            }
        }
    }

    private fun renderSourceCard(src: FeedSource) {
        val unread = src.articles.count { !store.isRead(it.id) }
        val policy = FeedContentPolicy.fromId(src.contentPolicy)
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = pressable(FeedsStyle.surface, 12)
            setOnClickListener {
                activeSourceFilter = src.feedUrl
                allPillarFilter = null
                activeTab = Tab.ALL
                render()
            }
        }
        val topRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        topRow.addView(text(src.title, 16f, FeedsStyle.ink, "serif"), LinearLayout.LayoutParams(0, -2, 1f))
        topRow.addView(text("Unsubscribe", 11f, FeedsStyle.muted, "sans-serif-medium").apply {
            setPadding(dp(8), dp(4), dp(8), dp(4))
            background = pressable(FeedsStyle.background, 8)
            setOnClickListener {
                AlertDialog.Builder(this@FeedReaderActivity)
                    .setTitle("Unsubscribe from ${src.title}?")
                    .setMessage("Your bookmarked articles stay saved. You can restore this source anytime from Sources.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Unsubscribe") { _, _ ->
                        worker.execute {
                            store.unsubscribe(src.feedUrl)
                            val snap = buildSnapshot()
                            uiHandler.post {
                                if (isDestroyed) return@post
                                applySnapshot(snap)
                                inkNotice("Unsubscribed from ${src.title}", DialogPalette.Feeds)
                                render()
                            }
                        }
                    }.inkShow(DialogPalette.Feeds)
            }
        })
        card.addView(topRow)

        val stats = "${src.articles.size} articles · $unread unread · ${policy.badgeLabel}"
        card.addView(text(stats, 12f, FeedsStyle.accent, "sans-serif-medium"),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) })

        if (src.licenseNote.isNotBlank()) {
            card.addView(text(src.licenseNote, 11f, FeedsStyle.muted),
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) })
        }

        if (src.lastError.isNotBlank()) {
            val errRow = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(6), 0, 0)
            }
            errRow.addView(text(src.lastError, 11f, FeedsStyle.muted), LinearLayout.LayoutParams(0, -2, 1f))
            if (src.siteUrl.startsWith("http", true)) {
                errRow.addView(text("Visit site ↗", 11f, FeedsStyle.accent, "sans-serif-medium").apply {
                    setPadding(dp(8), dp(4), dp(4), dp(4))
                    setOnClickListener { openExternalUrl(src.siteUrl) }
                })
            }
            card.addView(errRow)
        }
        contentBox.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
    }

    private fun renderNoSourcesCard() {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(18))
            background = surface(FeedsStyle.surface, 14)
            addView(text("No active RSS subscriptions", 19f, FeedsStyle.ink, "serif"))
            addView(text("Restore the Essential Daily Reading collection in Sources or paste any custom RSS/Atom feed URL.",
                13f, FeedsStyle.muted), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
            val row = LinearLayout(this@FeedReaderActivity).apply {
                setPadding(0, dp(12), 0, 0)
                addView(text("Manage Sources", 13f, FeedsStyle.onAccent, "sans-serif-medium").apply {
                    gravity = Gravity.CENTER
                    background = pressable(FeedsStyle.accent, 10)
                    setOnClickListener {
                        activeTab = Tab.SOURCES
                        render()
                    }
                }, LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginEnd = dp(8) })
                addView(text("Add feed link", 13f, FeedsStyle.ink, "sans-serif-medium").apply {
                    gravity = Gravity.CENTER
                    background = pressable(FeedsStyle.background, 10)
                    setOnClickListener { promptFeedUrl() }
                }, LinearLayout.LayoutParams(0, dp(40), 1f))
            }
            addView(row)
        }
        contentBox.addView(card)
    }

    // ==================== ARTICLE READER (COPYRIGHT-RESPECTING) ====================

    private fun openArticleItem(article: FeedArticle) {
        store.setRead(article.id, true)
        InkRewardsEngine.recordEvent(this, "feed_read", 15)
        cachedReadIds = cachedReadIds + article.id
        readingStartMs = System.currentTimeMillis()
        if (article.contentHtml.isNotBlank()) {
            worker.execute { runCatching { store.recordHistory(article) } }
            openArticle = article
            render()
            return
        }
        worker.execute {
            runCatching { store.recordHistory(article) }
            val full = store.findArticleById(article.id) ?: article
            uiHandler.post {
                if (isDestroyed) return@post
                openArticle = full
                render()
            }
        }
    }

    private fun renderArticleReader(article: FeedArticle) {
        contentBox.removeAllViews()
        contentScroll.scrollTo(0, 0)
        val starred = store.isStarred(article.id)
        val src = sources.firstOrNull { it.feedUrl.equals(article.feedUrl, true) }
        val policy = FeedContentPolicy.fromId(src?.contentPolicy ?: DailyReadingEngine.policyForUrl(article.feedUrl).id)
        val licenseText = src?.licenseNote?.takeIf { it.isNotBlank() }
            ?: DailyReadingEngine.licenseNoteFor(article.feedUrl, article.link)
        val canFetchOpenReader = !article.isFullText &&
            article.link.startsWith("http", true) &&
            DailyReadingEngine.isFullTextFetchPermitted(article.link, policy)

        // Action pills strip
        val actionStrip = LinearLayout(this).apply { setPadding(0, 0, 0, dp(12)) }
        fun pill(label: String, highlight: Boolean = false, click: () -> Unit): TextView =
            text(label, 12f, if (highlight) FeedsStyle.onAccent else FeedsStyle.ink, "sans-serif-medium").apply {
                gravity = Gravity.CENTER
                setPadding(dp(11), dp(7), dp(11), dp(7))
                background = pressable(if (highlight) FeedsStyle.accent else FeedsStyle.surface, 10)
                setOnClickListener { click() }
            }

        actionStrip.addView(pill(if (starred) "★ Saved" else "☆ Bookmark", starred) {
            store.setStarred(article.id, !starred)
            render()
        }, LinearLayout.LayoutParams(-2, dp(36)).apply { marginEnd = dp(6) })

        if (canFetchOpenReader) {
            actionStrip.addView(pill("Full open text") { fetchLegalFullArticle(article, policy) },
                LinearLayout.LayoutParams(-2, dp(36)).apply { marginEnd = dp(6) })
        }

        if (article.link.startsWith("http", true)) {
            actionStrip.addView(pill("Original ↗", highlight = !article.isFullText) { openExternalUrl(article.link) },
                LinearLayout.LayoutParams(-2, dp(36)).apply { marginEnd = dp(6) })
        }

        if (article.isFullText) {
            val speaking = readAloud?.isSpeakingOrPaused == true
            actionStrip.addView(pill(if (speaking) "■ Stop" else "🔊 Listen", speaking) {
                toggleArticleAudio(article)
            }, LinearLayout.LayoutParams(-2, dp(36)).apply { marginEnd = dp(6) })

            actionStrip.addView(pill("→ EPUB") { saveArticleToBooksShelf(article) },
                LinearLayout.LayoutParams(-2, dp(36)).apply { marginEnd = dp(6) })

            val readerPrefs = getSharedPreferences("reader", MODE_PRIVATE)
            val bionicOn = readerPrefs.getBoolean("epub-bionic", false)
            actionStrip.addView(pill(if (bionicOn) "Bionic ✓" else "Bionic", bionicOn) {
                readerPrefs.edit().putBoolean("epub-bionic", !bionicOn).apply()
                render()
            }, LinearLayout.LayoutParams(-2, dp(36)).apply { marginEnd = dp(6) })
        }

        actionStrip.addView(pill("A±") {
            articleFontSize = when {
                articleFontSize < 18f -> 18f
                articleFontSize < 21f -> 21f
                articleFontSize < 24f -> 24f
                else -> 16f
            }
            getSharedPreferences(FeedStore.PREFS_NAME, MODE_PRIVATE).edit().putFloat("font_size", articleFontSize).apply()
            render()
        }, LinearLayout.LayoutParams(-2, dp(36)))

        contentBox.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(actionStrip)
        })

        // Hero Thumbnail
        if (article.thumbnailUrl.isNotBlank()) {
            val hero = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = surface(FeedsStyle.surface, 14)
                clipToOutline = true
            }
            FeedThumbnailCache.bind(this, article.thumbnailUrl, hero, hideOnFailure = true)
            contentBox.addView(hero, LinearLayout.LayoutParams(-1, dp(200)).apply { bottomMargin = dp(14) })
        }

        val pillar = FeedPillar.fromId(article.pillar).label
        contentBox.addView(text("${article.feedTitle} · $pillar", 12f, FeedsStyle.accent, "sans-serif-medium"))
        contentBox.addView(text(article.title, 25f, FeedsStyle.ink, "serif"),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })

        val byline = listOfNotNull(
            article.author.takeIf { it.isNotBlank() }?.let { "By $it" },
            article.pubDate.takeIf { it.isNotBlank() },
            formatReadTimeBadge(article),
        ).joinToString(" · ")
        if (byline.isNotBlank()) {
            contentBox.addView(text(byline, 13f, FeedsStyle.muted, "sans-serif-medium"),
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        }

        // Publisher copyright & license attribution card
        contentBox.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(9), dp(12), dp(9))
            background = surface(FeedsStyle.surface, 10)
            addView(text(licenseText, 11f, FeedsStyle.muted))
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10); bottomMargin = dp(14) })

        val readerPrefs = getSharedPreferences("reader", MODE_PRIVATE)
        val bionicOn = article.isFullText && readerPrefs.getBoolean("epub-bionic", false)

        val html = if (article.isFullText) {
            article.contentHtml.ifBlank { BookFormatConverter.parsePlainText(article.excerpt) }
        } else {
            BookFormatConverter.parsePlainText(article.excerpt.ifBlank { "Open the publisher’s page below to read this article in full." })
        }
        val spanned = SpannableString(Html.fromHtml(html, Html.FROM_HTML_MODE_COMPACT))
        if (bionicOn) BionicReading.apply(spanned, enabled = true)
        val plain = spanned.toString()
        val dark = !ReaderStyle.light
        for (hl in store.loadHighlights(article.id)) {
            val range = BookAnnotations.resolveRange(plain, hl) ?: continue
            val s = range.first.coerceIn(0, spanned.length)
            val e = (range.last + 1).coerceIn(s, spanned.length)
            if (e > s) {
                spanned.setSpan(
                    BackgroundColorSpan(HighlightTone.fromId(hl.color).spanColor(dark)),
                    s, e, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
            }
        }

        val bodyView = text("", articleFontSize, FeedsStyle.ink, "serif").apply {
            setText(spanned, TextView.BufferType.SPANNABLE)
            setLineSpacing(dp(5).toFloat(), 1.2f)
            setTextIsSelectable(true)
            customSelectionActionModeCallback = object : ActionMode.Callback {
                override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
                    menu.add(0, MENU_HIGHLIGHT, 0, "Highlight")
                    menu.add(0, MENU_NOTE, 1, "Add note")
                    menu.add(0, MENU_DEFINE, 2, "Define")
                    menu.add(0, MENU_TRANSLATE, 3, "Translate")
                    return true
                }
                override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean = false
                override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
                    val s = minOf(selectionStart, selectionEnd).coerceAtLeast(0)
                    val e = maxOf(selectionStart, selectionEnd).coerceAtLeast(s)
                    val full = text?.toString().orEmpty()
                    if (e <= s || e > full.length) return false
                    val quote = full.substring(s, e).trim()
                    if (quote.isEmpty()) return false
                    mode.finish()
                    when (item.itemId) {
                        MENU_HIGHLIGHT -> { saveFeedHighlight(article, s, e, quote, ""); return true }
                        MENU_NOTE -> { promptFeedNote(article, s, e, quote); return true }
                        MENU_DEFINE -> { DictionaryLookup.showDialog(this@FeedReaderActivity, quote, article.title); return true }
                        MENU_TRANSLATE -> { TranslationHelper.showDialog(this@FeedReaderActivity, quote, article.title); return true }
                    }
                    return false
                }
                override fun onDestroyActionMode(mode: ActionMode) = Unit
            }
        }
        contentBox.addView(bodyView, LinearLayout.LayoutParams(-1, -2))

        // Primary CTA for excerpt-only / publisher-hosted articles (or footer original link for full-text articles)
        if (article.link.startsWith("http", true)) {
            if (!article.isFullText) {
                val ctaBox = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(16), dp(14), dp(16), dp(14))
                    background = surface(FeedsStyle.surface, 14)
                    addView(text(
                        if (canFetchOpenReader) "Publisher RSS provides an excerpt. Read the open full article in Inkframe or visit ${article.feedTitle} directly."
                        else "${article.feedTitle} distributes RSS summaries only. Inkframe respects publisher copyright and opens the original article directly.",
                        12f, FeedsStyle.muted,
                    ))
                    addView(text("Read Full Article on ${article.feedTitle} ↗", 14f, FeedsStyle.onAccent, "sans-serif-medium").apply {
                        gravity = Gravity.CENTER
                        background = pressable(FeedsStyle.accent, 12)
                        setOnClickListener { openExternalUrl(article.link) }
                    }, LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(12) })
                    if (canFetchOpenReader) {
                        addView(text("Load Open Reader View (Offline Cache)", 13f, FeedsStyle.accent, "sans-serif-medium").apply {
                            gravity = Gravity.CENTER
                            background = pressable(FeedsStyle.background, 12)
                            setOnClickListener { fetchLegalFullArticle(article, policy) }
                        }, LinearLayout.LayoutParams(-1, dp(42)).apply { topMargin = dp(8) })
                    }
                }
                contentBox.addView(ctaBox, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18) })
            } else {
                contentBox.addView(text("Open original article on ${article.feedTitle} ↗", 14f, FeedsStyle.accent, "sans-serif-medium").apply {
                    setPadding(0, dp(22), 0, dp(10))
                    setOnClickListener { openExternalUrl(article.link) }
                })
            }
        }
    }

    private fun openExternalUrl(url: String) {
        val ok = runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }.isSuccess
        if (!ok) inkNotice("Couldn’t open browser for publisher link.", DialogPalette.Feeds)
    }

    private fun fetchLegalFullArticle(article: FeedArticle, policy: FeedContentPolicy) {
        if (!DailyReadingEngine.isFullTextFetchPermitted(article.link, policy)) {
            inkNotice("Opening original article on ${article.feedTitle}…", DialogPalette.Feeds)
            openExternalUrl(article.link)
            return
        }
        setStatus("Loading open-access article from ${article.feedTitle}…")
        worker.submit {
            val res = runCatching {
                val conn = (java.net.URL(article.link).openConnection() as java.net.HttpURLConnection).apply {
                    connectTimeout = 10_000
                    readTimeout = 15_000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "InkFrameFeeds/1.0 (+https://inkframe.dev)")
                }
                val (cc, html) = try {
                    require(conn.responseCode in 200..299) { "Publisher returned HTTP ${conn.responseCode}" }
                    val cacheControl = conn.getHeaderField("Cache-Control").orEmpty()
                    val body = conn.inputStream.bufferedReader().use { it.readText() }
                    cacheControl to body
                } finally {
                    conn.disconnect()
                }
                require(DailyReadingEngine.isFullTextFetchPermitted(article.link, policy, cc, html.take(16_000))) {
                    "RESTRICTED_BY_PUBLISHER"
                }
                WebArticleImporter.extractReadableArticle(html, article.link)
            }
            uiHandler.post {
                if (isDestroyed) return@post
                setStatus(null)
                res.fold(
                    onSuccess = { extracted ->
                        val estMin = BookAnnotations.estimateMinutesLeft(
                            extracted.bodyXhtml.replace(Regex("<[^>]+>"), " "),
                        ).coerceAtLeast(1)
                        worker.execute {
                            store.saveFullArticleBody(article.id, extracted.bodyXhtml, estMin, extracted.wordCount)
                            val snap = buildSnapshot()
                            uiHandler.post {
                                if (isDestroyed) return@post
                                applySnapshot(snap)
                                openArticle = article.copy(
                                    contentHtml = extracted.bodyXhtml,
                                    readMinutes = estMin,
                                    wordCount = extracted.wordCount,
                                    isFullText = true,
                                    cachedOffline = true,
                                )
                                InkRewardsEngine.recordEvent(this@FeedReaderActivity, "open_full_text", 25)
                                inkNotice("Cached open full article (${extracted.wordCount} words)", DialogPalette.Feeds)
                                render()
                            }
                        }
                    },
                    onFailure = { e ->
                        if (e.message == "RESTRICTED_BY_PUBLISHER") {
                            inkNotice("Publisher restricts reader caching — opening original article.", DialogPalette.Feeds, long = true)
                            openExternalUrl(article.link)
                        } else {
                            inkNotice(e.message ?: "Opening original article on publisher site.", DialogPalette.Feeds, long = true)
                            openExternalUrl(article.link)
                        }
                    },
                )
            }
        }
    }

    private fun cacheArticlesOffline(candidates: List<FeedArticle>) {
        val openToFetch = candidates.filter { art ->
            !art.isFullText &&
                art.link.startsWith("http", true) &&
                DailyReadingEngine.isFullTextFetchPermitted(art.link, DailyReadingEngine.policyForUrl(art.feedUrl))
        }.take(10)
        val alreadyFull = candidates.count { it.isFullText }
        if (openToFetch.isEmpty()) {
            inkNotice(
                if (alreadyFull > 0) "$alreadyFull full-text articles and all summaries are already cached offline."
                else "RSS summaries are cached offline; subscriber articles open directly on their publisher’s site.",
                DialogPalette.Feeds,
                long = true,
            )
            return
        }
        setStatus("Caching ${openToFetch.size} open-access articles for offline reading…")
        worker.submit {
            var cached = 0
            for (art in openToFetch) {
                if (Thread.currentThread().isInterrupted) break
                val policy = DailyReadingEngine.policyForUrl(art.feedUrl)
                val fetched = runCatching {
                    val conn = (java.net.URL(art.link).openConnection() as java.net.HttpURLConnection).apply {
                        connectTimeout = 8_000
                        readTimeout = 10_000
                        instanceFollowRedirects = true
                        setRequestProperty("User-Agent", "InkFrameFeeds/1.0 (+https://inkframe.dev)")
                    }
                    try {
                        if (conn.responseCode !in 200..299) null
                        else conn.getHeaderField("Cache-Control").orEmpty() to conn.inputStream.bufferedReader().use { it.readText() }
                    } finally {
                        conn.disconnect()
                    }
                }.getOrNull() ?: continue
                if (!DailyReadingEngine.isFullTextFetchPermitted(art.link, policy, fetched.first, fetched.second.take(16_000))) continue
                val extracted = runCatching { WebArticleImporter.extractReadableArticle(fetched.second, art.link) }.getOrNull() ?: continue
                if (extracted.wordCount >= 180) {
                    val min = BookAnnotations.estimateMinutesLeft(extracted.bodyXhtml.replace(Regex("<[^>]+>"), " ")).coerceAtLeast(1)
                    store.saveFullArticleBody(art.id, extracted.bodyXhtml, min, extracted.wordCount)
                    cached++
                }
            }
            val snap = buildSnapshot()
            uiHandler.post {
                if (isDestroyed) return@post
                setStatus(null)
                applySnapshot(snap)
                render()
                inkNotice("Cached $cached open-access articles offline (+ $alreadyFull already cached)", DialogPalette.Feeds, long = true)
            }
        }
    }

    // ==================== AUTO-REFRESH & SUBSCRIPTIONS ====================

    private fun refreshStaleFeedsInBackground(forceInitial: Boolean) {
        if (refreshingInBackground) return
        val targets = if (forceInitial) sources else sources.filter { DailyReadingEngine.isFeedStale(it.lastRefreshedMs) }
        if (targets.isEmpty()) return
        refreshingInBackground = true
        if (forceInitial) setStatus("Loading today’s Essential Daily Reading from ${targets.size} sources…")
        val done = AtomicInteger(0)
        val total = targets.size
        val changed = AtomicInteger(0)

        for (src in targets) {
            refreshPool.execute {
                try {
                    val res = runCatching {
                        FeedReaderEngine.fetchFeedConditional(
                            src.feedUrl,
                            etag = if (forceInitial) "" else src.etag,
                            lastModified = if (forceInitial) "" else src.lastModified,
                        )
                    }
                    res.fold(
                        onSuccess = { fetched ->
                            if (fetched.notModified) {
                                store.markSourceRefreshStatus(src.feedUrl, System.currentTimeMillis(), "")
                            } else if (fetched.source != null) {
                                store.saveSource(fetched.source)
                                changed.incrementAndGet()
                            }
                        },
                        onFailure = { err ->
                            store.markSourceRefreshStatus(
                                src.feedUrl,
                                System.currentTimeMillis(),
                                err.message?.take(140) ?: "Couldn’t refresh RSS feed",
                            )
                        },
                    )
                } finally {
                    val finished = done.incrementAndGet()
                    // Progressive UI update every 3 sources so Essential Daily Reading fills in fast
                    if (finished == total || finished % 3 == 0) {
                        val snap = buildSnapshot()
                        uiHandler.post {
                            if (isDestroyed) return@post
                            applySnapshot(snap)
                            if (finished >= total) {
                                refreshingInBackground = false
                                setStatus(null)
                            } else {
                                setStatus("Loaded $finished of $total sources…")
                            }
                            if (openArticle == null) render()
                        }
                    }
                }
            }
        }
    }

    private fun refreshAllFeeds(force: Boolean) {
        if (sources.isEmpty()) return
        refreshingInBackground = true
        setStatus("Refreshing ${sources.size} RSS feeds…")
        val targets = sources.toList()
        val done = AtomicInteger(0)
        val ok = AtomicInteger(0)
        val total = targets.size
        for (src in targets) {
            refreshPool.execute {
                try {
                    val res = runCatching {
                        FeedReaderEngine.fetchFeedConditional(
                            src.feedUrl,
                            etag = if (force) "" else src.etag,
                            lastModified = if (force) "" else src.lastModified,
                        )
                    }
                    res.fold(
                        onSuccess = { fetched ->
                            if (fetched.notModified) store.markSourceRefreshStatus(src.feedUrl, System.currentTimeMillis(), "")
                            else if (fetched.source != null) store.saveSource(fetched.source)
                            ok.incrementAndGet()
                        },
                        onFailure = { err ->
                            store.markSourceRefreshStatus(src.feedUrl, System.currentTimeMillis(), err.message?.take(140) ?: "Refresh failed")
                        },
                    )
                } finally {
                    if (done.incrementAndGet() >= total) {
                        val snap = buildSnapshot()
                        uiHandler.post {
                            if (isDestroyed) return@post
                            refreshingInBackground = false
                            setStatus(null)
                            applySnapshot(snap)
                            if (openArticle == null) render()
                            inkNotice("Refreshed ${ok.get()} of $total sources", DialogPalette.Feeds)
                        }
                    }
                }
            }
        }
    }

    private fun openAddMenu() {
        val items = arrayOf("Add feed link", "Browse sources", "Import feed list", "Export feed list")
        AlertDialog.Builder(this).setTitle("Manage Feeds")
            .setItems(items) { _, idx ->
                when (idx) {
                    0 -> promptFeedUrl()
                    1 -> openCuratedDialog()
                    2 -> pickOpmlImport()
                    3 -> pickOpmlExport()
                }
            }.setNegativeButton("Close", null).inkShow(DialogPalette.Feeds)
    }

    private fun promptFeedUrl() {
        val input = EditText(this).apply {
            hint = "https://example.com/feed.xml"
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        val box = LinearLayout(this).apply {
            setPadding(dp(20), dp(8), dp(20), dp(4))
            addView(input, LinearLayout.LayoutParams(-1, dp(50)))
        }
        AlertDialog.Builder(this).setTitle("Subscribe to RSS / Atom feed").setView(box)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Subscribe") { _, _ ->
                val url = input.text.toString().trim()
                if (url.isNotEmpty()) subscribeFeed(url)
            }.inkShow(DialogPalette.Feeds)
    }

    private fun openCuratedDialog() {
        val all = DailyReadingEngine.allKnownPresets
        val labels = all.map { "${it.title}\n${it.pillar.label} · ${it.contentPolicy.badgeLabel}" }.toTypedArray()
        AlertDialog.Builder(this).setTitle("Curated editorial sources")
            .setItems(labels) { _, which -> subscribeFeed(all[which].feedUrl) }
            .setNegativeButton("Close", null).inkShow(DialogPalette.Feeds)
    }

    private fun subscribeFeed(feedUrl: String) {
        setStatus("Fetching RSS/Atom feed…")
        worker.submit {
            val res = runCatching {
                val src = FeedReaderEngine.fetchFeed(feedUrl)
                store.saveSource(src)
                src to buildSnapshot()
            }
            uiHandler.post {
                if (isDestroyed) return@post
                setStatus(null)
                res.fold(
                    onSuccess = { (src, snap) ->
                        applySnapshot(snap)
                        inkNotice("Subscribed to ${src.title} (${src.articles.size} articles)", DialogPalette.Feeds)
                        render()
                    },
                    onFailure = { e -> inkNotice(e.message ?: "Couldn’t load feed.", DialogPalette.Feeds, long = true) },
                )
            }
        }
    }

    // ==================== HIGHLIGHTS, TTS, EPUB, OPML ====================

    private fun saveFeedHighlight(article: FeedArticle, start: Int, end: Int, quote: String, note: String) {
        val ann = BookAnnotation(
            id = UUID.randomUUID().toString(),
            chapter = 0,
            chapterTitle = article.title,
            start = start,
            end = end,
            quote = quote.take(1200),
            note = note.take(1500),
            color = HighlightTone.MINT.id,
        )
        store.saveHighlights(article.id, store.loadHighlights(article.id) + ann)
        inkNotice("Saved highlight to Notes Vault", DialogPalette.Feeds)
        render()
    }

    private fun promptFeedNote(article: FeedArticle, start: Int, end: Int, quote: String) {
        val input = EditText(this).apply { hint = "Write a note…"; minLines = 2 }
        val box = LinearLayout(this).apply {
            setPadding(dp(20), dp(8), dp(20), dp(4))
            addView(input, LinearLayout.LayoutParams(-1, -2))
        }
        AlertDialog.Builder(this).setTitle("Highlight & note").setView(box)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ -> saveFeedHighlight(article, start, end, quote, input.text.toString().trim()) }
            .inkShow(DialogPalette.Feeds)
    }

    private fun toggleArticleAudio(article: FeedArticle) {
        val current = readAloud
        if (current != null && current.isSpeakingOrPaused) {
            stopNarrator()
            render()
            return
        }
        val plain = Html.fromHtml(article.contentHtml.ifBlank { article.excerpt }, Html.FROM_HTML_MODE_COMPACT).toString()
        if (plain.isBlank()) return
        val engine = BookReadAloud(
            context = this,
            onStateChanged = { runOnUiThread { if (!isDestroyed) render() } },
            onSegmentChanged = { _, _, _ -> },
            onChapterFinished = { runOnUiThread { if (!isDestroyed) { stopNarrator(); render() } } },
        )
        readAloud = engine
        engine.startFrom("${article.title}.\n\n$plain", 0)
        inkNotice("Narrating article (${engine.engine.label})", DialogPalette.Feeds)
    }

    private fun stopNarrator() {
        readAloud?.shutdown()
        readAloud = null
    }

    private fun saveArticleToBooksShelf(article: FeedArticle) {
        if (!article.isFullText) {
            inkNotice("EPUB export is available only for full-text open articles.", DialogPalette.Feeds)
            return
        }
        val name = "media-${UUID.randomUUID()}.epub"
        val out = File(filesDir, name)
        val ok = runCatching {
            BookFormatConverter.writeEpub(
                destination = out,
                title = article.title,
                bodyXhtml = article.contentHtml.ifBlank { BookFormatConverter.parsePlainText(article.excerpt) },
                author = article.author.ifBlank { article.feedTitle },
                sourceUrl = article.link.ifBlank { null },
            )
            LocalShelf(getSharedPreferences("reader", MODE_PRIVATE)).add(name, article.title)
        }.getOrDefault(false)
        if (ok) {
            EreaderSync.autoDeliverLocalBook(applicationContext, out, article.title, article.author.ifBlank { article.feedTitle })
            inkNotice("Saved '${article.title}' to Books shelf & eReaders!", DialogPalette.Feeds, long = true)
        }
        else {
            out.delete()
            inkNotice("Couldn’t convert article to EPUB.", DialogPalette.Feeds)
        }
    }

    @Suppress("DEPRECATION")
    private fun pickOpmlImport() {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }, REQ_IMPORT_OPML)
    }

    @Suppress("DEPRECATION")
    private fun pickOpmlExport() {
        if (sources.isEmpty()) {
            inkNotice("Subscribe to a feed before exporting your feed list.", DialogPalette.Feeds)
            return
        }
        startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "text/x-opml"
            putExtra(Intent.EXTRA_TITLE, "inkframe-daily-reading.opml")
        }, REQ_EXPORT_OPML)
    }

    @Deprecated("Uses document picker")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        if (requestCode == REQ_EXPORT_OPML) {
            val ok = runCatching {
                contentResolver.openOutputStream(uri, "wt")?.use { it.write(FeedReaderEngine.exportOpml(sources).toByteArray()) }
            }.isSuccess
            inkNotice(if (ok) "Exported ${sources.size} feeds to your feed list!" else "Couldn’t export feed list.", DialogPalette.Feeds)
        } else if (requestCode == REQ_IMPORT_OPML) {
            setStatus("Importing feed list…")
            worker.submit {
                val res = runCatching {
                    val xml = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
                    val list = PodcastEngine.parseOpml(xml)
                    require(list.isNotEmpty()) { "No feeds found in that file." }
                    var count = 0
                    for ((title, url) in list.take(30)) {
                        val loaded = runCatching { FeedReaderEngine.fetchFeed(url) }.getOrElse { FeedSource(url, title) }
                        store.saveSource(loaded)
                        count++
                    }
                    count to buildSnapshot()
                }
                uiHandler.post {
                    if (isDestroyed) return@post
                    setStatus(null)
                    res.fold(
                        onSuccess = { (n, snap) ->
                            applySnapshot(snap)
                            render()
                            inkNotice("Imported $n feeds from feed list!", DialogPalette.Feeds, long = true)
                        },
                        onFailure = { e -> inkNotice(e.message ?: "Feed list import failed", DialogPalette.Feeds, long = true) },
                    )
                }
            }
        }
    }

    private fun flushReadingTime() {
        val started = readingStartMs
        if (started > 0L) {
            val now = System.currentTimeMillis()
            val elapsedMs = now - started
            readingStartMs = 0L
            if (elapsedMs >= 5_000L) {
                worker.execute { runCatching { readingClock.addTime(ActivityJournal.BOOK, now, elapsedMs) } }
            }
        }
    }

    private fun setStatus(msg: String?) {
        statusText.text = msg.orEmpty()
        statusText.visibility = if (msg.isNullOrBlank()) View.GONE else View.VISIBLE
    }

    private fun handleBack() {
        when {
            openArticle != null -> {
                openArticle = null
                render()
            }
            activeSourceFilter != null -> {
                activeSourceFilter = null
                render()
            }
            activeTab != Tab.DAILY -> {
                activeTab = Tab.DAILY
                render()
            }
            else -> finish()
        }
    }

    @Deprecated("Legacy back handler")
    override fun onBackPressed() = handleBack()

    override fun onPause() {
        flushReadingTime()
        super.onPause()
    }

    override fun onDestroy() {
        if (Build.VERSION.SDK_INT >= 33) {
            predictiveBackCallback?.let { runCatching { onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it) } }
        }
        flushReadingTime()
        stopNarrator()
        worker.shutdownNow()
        refreshPool.shutdownNow()
        super.onDestroy()
    }

    override fun finish() {
        super.finish()
        MediaCategoryMotion.finishLegacy(this)
    }

    companion object {
        const val OPEN_ARTICLE_ID = "dev.inkframe.extra.FEED_ARTICLE_ID"
        private const val REQ_IMPORT_OPML = 401
        private const val REQ_EXPORT_OPML = 402
        private const val MENU_HIGHLIGHT = 1
        private const val MENU_NOTE = 2
        private const val MENU_DEFINE = 3
        private const val MENU_TRANSLATE = 4
        private const val PAGE_SIZE = 25
    }
}
