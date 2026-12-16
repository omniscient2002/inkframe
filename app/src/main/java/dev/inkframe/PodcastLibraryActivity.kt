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
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import android.text.InputType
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
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Complete Podcast Library & Background Player:
 * - Podcast Index API v1.0 discovery (+ public iTunes RSS fallback & curated global/Indian catalog)
 * - Live search, trending, personalized recommendations & 11 categories
 * - Real publisher RSS parsing with artwork, descriptions, copyright, ETag conditional refresh
 * - Background Media3 [PodcastPlaybackService] with full-screen Now Playing view
 * - Follow shows, Save episodes, Custom Playlists, Up Next Queue, Listening History & Offline Downloads
 */
internal class PodcastLibraryActivity : Activity() {
    private enum class Tab(val label: String) {
        DISCOVER("Discover"),
        FOLLOWING("Following"),
        LIBRARY("Playlists"),
        HISTORY("History"),
        OFFLINE("Offline"),
    }

    private enum class EpisodeFilter(val label: String) {
        ALL("All"),
        UNPLAYED("Unplayed"),
        SAVED("Saved"),
        OFFLINE("Offline"),
    }

    private val store by lazy { PodcastStore(this) }
    private fun bgExecutor(name: String) = Executors.newSingleThreadExecutor { r ->
        Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            r.run()
        }, name).apply { isDaemon = true }
    }
    private val worker = bgExecutor("InkframePodWork")
    private val refreshWorker = bgExecutor("InkframePodRefresh")
    private val downloadWorker = bgExecutor("InkframePodDl")
    private val uiHandler = Handler(Looper.getMainLooper())
    private val historyDateFmt = SimpleDateFormat("d MMM · HH:mm", Locale.getDefault())

    private var shows: List<PodcastShow> = emptyList()
    private var activeTab = Tab.DISCOVER
    private var selectedCategory: PodcastCategory = PodcastIndexClient.categories.first()
    private var discoverItems: List<DiscoveredPodcast> = emptyList()
    private var discoverLoading = false
    private var searchQuery = ""
    private var searchResults: List<DiscoveredPodcast> = emptyList()
    private var localEpisodeHits: List<PodcastEpisode> = emptyList()
    private var searchingRemote = false

    private var openedShow: PodcastShow? = null
    private var openedPlaylistId: String? = null
    private var episodeFilter = EpisodeFilter.ALL
    private var shownEpisodesLimit = EPISODES_PAGE_SIZE
    private var nowPlayingExpanded = false

    private var downloadingId: String? = null
    private var downloadStatusText: String = ""
    private var activeDownloadBtn: TextView? = null
    private var lastDownloadUiPostMs = 0L
    private var downloadCancel = AtomicBoolean(false)

    private var lastSnapshot: PodcastPlaybackSnapshot = PodcastPlaybackSnapshot()
    private var lastNotifiedError: String? = null
    private var lastMiniTitle = ""
    private var lastMiniSub = ""
    private var lastMiniGlyph = ""
    private var lastMiniPct = -1
    private var predictiveBackCallback: OnBackInvokedCallback? = null

    private lateinit var rootFrame: FrameLayout
    private lateinit var mainColumn: LinearLayout
    private lateinit var titleText: TextView
    private lateinit var subtitleStatus: TextView
    private lateinit var tabBar: LinearLayout
    private lateinit var contentScroll: ScrollView
    private lateinit var contentList: LinearLayout
    private lateinit var miniDock: LinearLayout
    private lateinit var miniArt: ImageView
    private lateinit var miniTitle: TextView
    private lateinit var miniSub: TextView
    private lateinit var miniPlayBtn: TextView
    private lateinit var miniProgress: ProgressBar
    private lateinit var nowPlayingView: PodcastNowPlayingView

    private val serviceListener: (PodcastPlaybackSnapshot) -> Unit = { snap ->
        uiHandler.post {
            if (isDestroyed) return@post
            lastSnapshot = snap
            renderMiniDock(snap)
            if (nowPlayingExpanded) nowPlayingView.render(snap)
            val err = snap.errorMessage
            if (!err.isNullOrBlank() && err != lastNotifiedError) {
                lastNotifiedError = err
                inkNotice(err, DialogPalette.Audio, long = true)
            } else if (err.isNullOrBlank()) {
                lastNotifiedError = null
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        loadAppAppearance()
        super.onCreate(savedInstanceState)
        MediaCategoryMotion.configureClose(this)
        applyAppSystemBars()

        rootFrame = FrameLayout(this).apply {
            setBackgroundColor(AudioStyle.background)
            if (Build.VERSION.SDK_INT >= 30) {
                setOnApplyWindowInsetsListener { view, insets ->
                    val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                    view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                    insets
                }
            }
        }

        mainColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        // Header
        val header = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(6))
            addView(ReaderIcon(this@PodcastLibraryActivity, ReaderIcon.Glyph.LIBRARY, "Back") {
                handleBackAction()
            }.apply {
                tintOverride = AudioStyle.foreground
                background = pressable(AudioStyle.surface, 12)
            }, LinearLayout.LayoutParams(dp(44), dp(44)))

            titleText = text("Podcasts", 24f, AudioStyle.foreground, "serif").apply {
                setPadding(dp(12), 0, dp(8), 0)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                isAccessibilityHeading = true
            }
            addView(titleText, LinearLayout.LayoutParams(0, -2, 1f))

            addView(text("+ Add", 13f, AudioStyle.onAccent, "sans-serif-medium").apply {
                gravity = Gravity.CENTER
                setPadding(dp(14), 0, dp(14), 0)
                background = pressable(AudioStyle.accent, 20)
                setOnClickListener { openToolsMenu() }
            }, LinearLayout.LayoutParams(-2, dp(38)))
        }
        mainColumn.addView(header)

        subtitleStatus = text("", 12f, AudioStyle.accent, "sans-serif-medium").apply {
            setPadding(dp(16), dp(2), dp(16), dp(6))
            visibility = View.GONE
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        mainColumn.addView(subtitleStatus)

        tabBar = LinearLayout(this).apply {
            setPadding(dp(14), dp(2), dp(14), dp(6))
        }
        mainColumn.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            isFillViewport = true
            addView(tabBar)
        }, LinearLayout.LayoutParams(-1, -2))

        contentList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(6), dp(16), dp(24))
        }
        contentScroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(contentList)
        }
        mainColumn.addView(contentScroll, LinearLayout.LayoutParams(-1, 0, 1f))

        miniDock = buildMiniDock()
        mainColumn.addView(miniDock, LinearLayout.LayoutParams(-1, -2))

        rootFrame.addView(mainColumn, FrameLayout.LayoutParams(-1, -1))

        nowPlayingView = PodcastNowPlayingView(
            context = this,
            onCollapse = { setNowPlayingVisible(false) },
            onOpenShow = { url -> openOrFetchShow(url) },
            onCycleSpeed = ::cycleSpeed,
            onToggleSilence = ::toggleSkipSilence,
            onSleepTimer = ::chooseSleepTimer,
            onChapters = ::openChaptersDialog,
            onTranscript = ::openInteractiveTranscript,
            onSaveSnip = ::promptSaveSnip,
            onToggleSaved = { ep ->
                val saved = store.toggleSaved(ep)
                inkNotice(if (saved) "Saved episode to Library" else "Removed from Saved", DialogPalette.Audio)
                nowPlayingView.invalidateFlags()
                nowPlayingView.render(lastSnapshot)
                if (!nowPlayingExpanded) render()
            },
            onAddToPlaylist = ::promptAddToPlaylist,
            onDownloadOrDelete = { ep ->
                if (store.downloadedFile(ep.id) != null) confirmDeleteDownload(ep) else startDownload(ep)
            },
            isSavedLookup = { id -> store.isSaved(id) },
            isDownloadedLookup = { id -> store.downloadedFile(id) != null },
        ).apply { visibility = View.GONE }
        StickyNotesAssistant.attachTo(
            activity = this,
            host = rootFrame,
            contextProvider = {
                lastSnapshot.episode?.let { "${it.showTitle} · ${it.title}" }
                    ?: openedShow?.title
                    ?: "Podcasts"
            },
            bottomOffsetDp = 82,
        )
        rootFrame.addView(nowPlayingView, FrameLayout.LayoutParams(-1, -1))

        setContentView(rootFrame)

        PodcastPlaybackService.addListener(serviceListener)

        val requestedShowUrl = savedInstanceState?.getString("selected_show")
        val requestedEpId = intent.getStringExtra(OPEN_EPISODE_ID)
        val autoResume = intent.getBooleanExtra(RESUME_EPISODE, false)
        val addUrl = intent.getStringExtra(ADD_FEED_URL)
        render()
        worker.execute {
            val loadedShows = store.loadShows()
            val restoredShow = requestedShowUrl?.let(store::loadShow)
            val requestedEp = requestedEpId?.let(store::findEpisodeById)
            val idleSnapshot = if (requestedEp == null && lastSnapshot.episode == null) {
                store.activeEpisodeId()?.let(store::findEpisodeById)?.let { ep ->
                    PodcastPlaybackSnapshot(
                        episode = ep,
                        positionMs = store.positionMs(ep.id),
                        durationMs = store.durationMs(ep.id, ep.durationSeconds),
                        speed = store.speed,
                        skipSilence = store.skipSilence,
                        isOfflineFile = store.downloadedFile(ep.id) != null,
                    )
                }
            } else null
            uiHandler.post {
                if (isDestroyed) return@post
                shows = loadedShows
                if (loadedShows.isNotEmpty() && activeTab == Tab.DISCOVER && searchQuery.isBlank()) {
                    activeTab = Tab.FOLLOWING
                }
                if (restoredShow != null) openedShow = restoredShow
                if (requestedEp != null) {
                    PodcastPlaybackService.playEpisode(this, requestedEp, playImmediately = autoResume)
                    if (autoResume) setNowPlayingVisible(true)
                } else if (idleSnapshot != null && lastSnapshot.episode == null) {
                    renderMiniDock(idleSnapshot)
                }
                render()
            }
        }
        loadDiscoverCategory(selectedCategory)
        uiHandler.postDelayed({ if (!isDestroyed) autoRefreshStaleFeedsInBackground() }, 3_500L)
        if (!addUrl.isNullOrBlank()) followFeedUrl(addUrl)
        if (Build.VERSION.SDK_INT >= 33) {
            val cb = OnBackInvokedCallback { handleBackAction() }
            predictiveBackCallback = cb
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb)
        }
    }

    private fun buildMiniDock(): LinearLayout {
        val dock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            background = surface(AudioStyle.surface, 16, AudioStyle.accent)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setOnClickListener { setNowPlayingVisible(true) }
        }
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        miniArt = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = surface(AudioStyle.background, 10)
            clipToOutline = true
        }
        row.addView(miniArt, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(10) })

        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        miniTitle = text("", 14f, AudioStyle.foreground, "sans-serif-medium").apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        miniSub = text("", 12f, AudioStyle.secondary).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        col.addView(miniTitle)
        col.addView(miniSub)
        row.addView(col, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })

        miniPlayBtn = text("▶", 18f, AudioStyle.onAccent, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            background = pressable(AudioStyle.accent, 20)
            setOnClickListener {
                val fallback = lastSnapshot.episode ?: store.activeEpisodeId()?.let(store::findEpisodeById)
                PodcastPlaybackService.togglePlayPause(this@PodcastLibraryActivity, fallback)
            }
        }
        row.addView(miniPlayBtn, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(6) })

        row.addView(text("+30", 12f, AudioStyle.foreground, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            background = pressable(AudioStyle.background, 12)
            setOnClickListener { PodcastPlaybackService.skipBy(30_000L) }
        }, LinearLayout.LayoutParams(dp(38), dp(40)))
        dock.addView(row)

        miniProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            progressTintList = android.content.res.ColorStateList.valueOf(AudioStyle.accent)
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(AudioStyle.background)
        }
        dock.addView(miniProgress, LinearLayout.LayoutParams(-1, dp(3)).apply { topMargin = dp(6) })
        return dock
    }

    private fun renderMiniDock(snap: PodcastPlaybackSnapshot) {
        val ep = snap.episode
        if (ep == null) {
            if (miniDock.visibility != View.GONE) miniDock.visibility = View.GONE
            return
        }
        if (miniDock.visibility != View.VISIBLE) miniDock.visibility = View.VISIBLE
        if (miniArt.tag != ep.imageUrl) PodcastArtworkCache.bind(this, ep.imageUrl, miniArt)
        if (ep.title != lastMiniTitle) {
            lastMiniTitle = ep.title
            miniTitle.text = ep.title
        }
        val stateLabel = when {
            snap.isBuffering -> "Buffering…"
            snap.isPlaying -> "${AudioFormats.clock(snap.positionMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())} · ${snap.speed}×"
            else -> "Paused · Tap for player"
        }
        val nextSub = "${ep.showTitle} · $stateLabel"
        if (nextSub != lastMiniSub) {
            lastMiniSub = nextSub
            miniSub.text = nextSub
        }
        val glyph = if (snap.isBuffering) "…" else if (snap.isPlaying) "❚❚" else "▶"
        if (glyph != lastMiniGlyph) {
            lastMiniGlyph = glyph
            miniPlayBtn.text = glyph
        }
        val pct = if (snap.durationMs > 0L) ((snap.positionMs * 1000L) / snap.durationMs).toInt().coerceIn(0, 1000) else 0
        if (pct != lastMiniPct) {
            lastMiniPct = pct
            miniProgress.progress = pct
        }
    }

    private fun setNowPlayingVisible(visible: Boolean) {
        if (visible && lastSnapshot.episode == null) {
            store.activeEpisodeId()?.let(store::findEpisodeById)?.let { ep ->
                lastSnapshot = PodcastPlaybackSnapshot(
                    episode = ep,
                    positionMs = store.positionMs(ep.id),
                    durationMs = store.durationMs(ep.id, ep.durationSeconds),
                    speed = store.speed,
                    skipSilence = store.skipSilence,
                    isOfflineFile = store.downloadedFile(ep.id) != null,
                )
            }
        }
        if (visible && lastSnapshot.episode == null) return
        nowPlayingExpanded = visible
        nowPlayingView.visibility = if (visible) View.VISIBLE else View.GONE
        mainColumn.visibility = if (visible) View.GONE else View.VISIBLE
        if (visible) {
            nowPlayingView.invalidateFlags()
            nowPlayingView.render(lastSnapshot)
        } else {
            render()
        }
    }

    private fun render() {
        val detailShow = openedShow
        val detailPlaylist = openedPlaylistId?.let { id -> store.playlists().firstOrNull { it.id == id } }
        val inSubView = detailShow != null || detailPlaylist != null

        titleText.text = when {
            detailShow != null -> detailShow.title
            detailPlaylist != null -> detailPlaylist.name
            else -> "Podcasts"
        }
        (tabBar.parent as View).visibility = if (inSubView) View.GONE else View.VISIBLE
        if (!inSubView) renderTabs()
        activeDownloadBtn = null
        contentList.removeAllViews()
        contentScroll.scrollTo(0, 0)

        when {
            detailShow != null -> renderShowDetail(detailShow)
            detailPlaylist != null -> renderPlaylistDetail(detailPlaylist)
            activeTab == Tab.DISCOVER -> renderDiscoverTab()
            activeTab == Tab.FOLLOWING -> renderFollowingTab()
            activeTab == Tab.LIBRARY -> renderPlaylistsAndQueueTab()
            activeTab == Tab.HISTORY -> renderHistoryTab()
            activeTab == Tab.OFFLINE -> renderOfflineTab()
        }
    }

    private fun renderTabs() {
        tabBar.removeAllViews()
        val followCount = shows.size
        val queueCount = store.queueIds().size
        val offlineCount = store.allDownloadedFiles().size
        Tab.entries.forEachIndexed { idx, tab ->
            val selected = tab == activeTab
            val label = when (tab) {
                Tab.FOLLOWING -> if (followCount > 0) "Following ($followCount)" else "Following"
                Tab.LIBRARY -> if (queueCount > 0) "Playlists ($queueCount)" else "Playlists"
                Tab.OFFLINE -> if (offlineCount > 0) "Offline ($offlineCount)" else "Offline"
                else -> tab.label
            }
            tabBar.addView(text(label, 12f, if (selected) AudioStyle.onAccent else AudioStyle.foreground, "sans-serif-medium").apply {
                gravity = Gravity.CENTER
                setPadding(dp(12), 0, dp(12), 0)
                background = pressable(if (selected) AudioStyle.accent else AudioStyle.surface, 10)
                setOnClickListener {
                    if (activeTab != tab) {
                        activeTab = tab
                        render()
                    }
                }
            }, LinearLayout.LayoutParams(-2, dp(38)).apply { if (idx > 0) marginStart = dp(6) })
        }
    }

    // ==================== DISCOVER TAB ====================

    private fun renderDiscoverTab() {
        val searchRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val searchField = EditText(this).apply {
            hint = "Search podcasts, topics, hosts, Indian shows…"
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setText(searchQuery)
            setSelection(length())
            setTextColor(AudioStyle.foreground)
            setHintTextColor(AudioStyle.secondary)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = surface(AudioStyle.surface, 12)
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                    runPodcastSearch(text?.toString().orEmpty())
                    true
                } else false
            }
        }
        val goBtn = text(if (searchingRemote) "…" else "Search", 13f, AudioStyle.onAccent, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            setPadding(dp(14), 0, dp(14), 0)
            background = pressable(AudioStyle.accent, 12)
            setOnClickListener { runPodcastSearch(searchField.text?.toString().orEmpty()) }
        }
        searchRow.addView(searchField, LinearLayout.LayoutParams(0, dp(44), 1f))
        searchRow.addView(goBtn, LinearLayout.LayoutParams(-2, dp(44)).apply { marginStart = dp(8) })
        contentList.addView(searchRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

        if (searchQuery.isNotBlank()) {
            val clearRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            clearRow.addView(text("Results for “$searchQuery”", 16f, AudioStyle.foreground, "serif"),
                LinearLayout.LayoutParams(0, -2, 1f))
            clearRow.addView(text("Clear", 13f, AudioStyle.accent, "sans-serif-medium").apply {
                setPadding(dp(10), dp(4), dp(4), dp(4))
                setOnClickListener {
                    searchQuery = ""
                    searchResults = emptyList()
                    localEpisodeHits = emptyList()
                    render()
                }
            })
            contentList.addView(clearRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })

            if (searchingRemote) {
                contentList.addView(text("Searching free-to-listen podcasts…", 13f, AudioStyle.secondary),
                    LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
            }
            if (searchResults.isNotEmpty()) {
                contentList.addView(text("PODCASTS (${searchResults.size})", 11f, AudioStyle.accent, "sans-serif-medium"),
                    LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
                val followedSet = shows.mapTo(HashSet()) { it.feedUrl.lowercase(Locale.ROOT) }
                searchResults.forEach { addDiscoveredShowCard(it, followedSet) }
            }
            if (localEpisodeHits.isNotEmpty()) {
                contentList.addView(text("EPISODES IN YOUR LIBRARY (${localEpisodeHits.size})", 11f, AudioStyle.accent, "sans-serif-medium"),
                    LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10); bottomMargin = dp(6) })
                localEpisodeHits.take(15).forEach { renderEpisodeCard(it, showNamePrefix = true) }
            }
            if (!searchingRemote && searchResults.isEmpty() && localEpisodeHits.isEmpty()) {
                contentList.addView(text("No podcasts found for “$searchQuery”. You can also add a show link from + Add.",
                    14f, AudioStyle.secondary), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            }
            return
        }

        // Categories chip strip
        val catRow = LinearLayout(this)
        PodcastIndexClient.categories.forEach { cat ->
            val on = selectedCategory.id == cat.id
            catRow.addView(text(cat.label, 12f, if (on) AudioStyle.onAccent else AudioStyle.foreground, "sans-serif-medium").apply {
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(7), dp(12), dp(7))
                background = pressable(if (on) AudioStyle.accent else AudioStyle.surface, 16)
                setOnClickListener {
                    if (selectedCategory.id != cat.id) {
                        selectedCategory = cat
                        loadDiscoverCategory(cat)
                    }
                }
            }, LinearLayout.LayoutParams(-2, dp(34)).apply { marginEnd = dp(6) })
        }
        contentList.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(catRow)
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })

        // Category / Trending heading
        val headingTitle = if (selectedCategory.id == "trending") "Trending Podcasts" else selectedCategory.label
        contentList.addView(text(headingTitle, 20f, AudioStyle.foreground, "serif"),
            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })

        val followedSet = shows.mapTo(HashSet()) { it.feedUrl.lowercase(Locale.ROOT) }
        if (discoverLoading && discoverItems.isEmpty()) {
            contentList.addView(text("Loading ${headingTitle.lowercase()}…", 13f, AudioStyle.secondary),
                LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        } else {
            discoverItems.forEach { addDiscoveredShowCard(it, followedSet) }
        }

        // Personalized Recommendations section
        val recs = PodcastIndexClient.recommendForUser(shows, limit = 6)
        if (recs.isNotEmpty()) {
            contentList.addView(text(
                if (shows.isEmpty()) "Editor’s Picks & Free Classics" else "Recommended For You",
                20f, AudioStyle.foreground, "serif",
            ), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14); bottomMargin = dp(8) })
            recs.forEach { addDiscoveredShowCard(it, followedSet) }
        }
    }

    private fun addDiscoveredShowCard(item: DiscoveredPodcast, followedUrls: Set<String>) {
        val following = item.feedUrl.lowercase(Locale.ROOT) in followedUrls
        val row = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = pressable(AudioStyle.surface, 14)
            setOnClickListener { openOrFetchShow(item.feedUrl, fallbackTitle = item.title, followImmediately = false) }
        }
        val art = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = surface(AudioStyle.background, 10)
            clipToOutline = true
        }
        PodcastArtworkCache.bind(this, item.imageUrl, art)
        row.addView(art, LinearLayout.LayoutParams(dp(58), dp(58)).apply { marginEnd = dp(12) })

        val copy = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        copy.addView(text(item.title, 15f, AudioStyle.foreground, "serif").apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })
        val meta = listOfNotNull(
            item.author.takeIf { it.isNotBlank() },
            item.category.takeIf { it.isNotBlank() },
        ).joinToString(" · ")
        if (meta.isNotBlank()) {
            copy.addView(text(meta, 12f, AudioStyle.accent, "sans-serif-medium").apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
        }
        if (item.description.isNotBlank()) {
            copy.addView(text(item.description, 12f, AudioStyle.secondary).apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
        }
        row.addView(copy, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })

        val followBtn = text(if (following) "✓" else "+ Follow", 12f,
            if (following) AudioStyle.accent else AudioStyle.onAccent, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(7), dp(10), dp(7))
            background = pressable(if (following) AudioStyle.background else AudioStyle.accent, 14)
            setOnClickListener {
                if (following) openOrFetchShow(item.feedUrl, fallbackTitle = item.title, followImmediately = false)
                else followFeedUrl(item.feedUrl)
            }
        }
        row.addView(followBtn, LinearLayout.LayoutParams(-2, dp(34)))
        contentList.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
    }

    private fun loadDiscoverCategory(cat: PodcastCategory) {
        val cacheKey = "cat:${cat.id}"
        val cached = store.getCachedDiscovery(cacheKey)
        if (!cached.isNullOrEmpty()) {
            discoverItems = cached
            discoverLoading = false
            render()
            return
        }
        // Instant curated items while network enriches
        val localSeed = if (cat.id == "trending") PodcastIndexClient.curatedCatalog.take(12)
        else PodcastIndexClient.curatedCatalog.filter { it.category.equals(cat.label, ignoreCase = true) }
        discoverItems = localSeed
        discoverLoading = true
        render()
        worker.submit {
            val fetched = runCatching { PodcastIndexClient.fetchTrending(applicationContext, cat, max = 20) }
                .getOrDefault(localSeed)
            if (fetched.isNotEmpty()) store.putCachedDiscovery(cacheKey, fetched)
            uiHandler.post {
                if (isDestroyed || selectedCategory.id != cat.id) return@post
                discoverItems = fetched.ifEmpty { localSeed }
                discoverLoading = false
                if (!nowPlayingExpanded && activeTab == Tab.DISCOVER && openedShow == null && openedPlaylistId == null && searchQuery.isBlank()) {
                    render()
                }
            }
        }
    }

    private fun runPodcastSearch(raw: String) {
        val q = raw.trim()
        searchQuery = q
        if (q.isEmpty()) {
            searchResults = emptyList()
            localEpisodeHits = emptyList()
            render()
            return
        }
        localEpisodeHits = store.searchLocalEpisodes(q, limit = 25)
        val cacheKey = "search:${q.lowercase(Locale.ROOT)}"
        val cached = store.getCachedDiscovery(cacheKey)
        if (cached != null) {
            searchResults = cached
            searchingRemote = false
            render()
            return
        }
        searchingRemote = true
        render()
        worker.submit {
            val remote = runCatching { PodcastIndexClient.searchPodcasts(applicationContext, q, max = 25) }
                .getOrDefault(emptyList())
            if (remote.isNotEmpty()) store.putCachedDiscovery(cacheKey, remote)
            uiHandler.post {
                if (isDestroyed || searchQuery != q) return@post
                searchResults = remote
                searchingRemote = false
                render()
            }
        }
    }

    // ==================== FOLLOWING TAB ====================

    private fun renderFollowingTab() {
        if (shows.isEmpty()) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(18), dp(18), dp(18), dp(18))
                background = surface(AudioStyle.surface, 14)
                addView(text("Follow your favorite shows", 20f, AudioStyle.foreground, "serif"))
                addView(text("Explore free-to-listen podcasts in Discover (Technology, AI, Science, History, News, Indian Podcasts & more), paste any RSS feed URL, or import an OPML file.",
                    14f, AudioStyle.secondary), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
                addView(text("Explore Discover ›", 14f, AudioStyle.onAccent, "sans-serif-medium").apply {
                    gravity = Gravity.CENTER
                    background = pressable(AudioStyle.accent, 12)
                    setOnClickListener {
                        activeTab = Tab.DISCOVER
                        render()
                    }
                }, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(14) })
            }
            contentList.addView(card)
            return
        }

        val actionStrip = LinearLayout(this).apply { setPadding(0, 0, 0, dp(10)) }
        actionStrip.addView(text("Refresh all", 13f, AudioStyle.accent, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            background = pressable(AudioStyle.surface, 10)
            setOnClickListener { refreshAllFollowedShows(force = true) }
        }, LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginEnd = dp(6) })
        actionStrip.addView(text("OPML backup", 13f, AudioStyle.foreground, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            background = pressable(AudioStyle.surface, 10)
            setOnClickListener { openOpmlDialog() }
        }, LinearLayout.LayoutParams(0, dp(40), 1f))
        contentList.addView(actionStrip)

        shows.forEach { show ->
            val unplayed = show.episodes.count { !store.isPlayed(it.id) }
            val offline = show.episodes.count { store.downloadedFile(it.id) != null }
            val card = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(12), dp(12), dp(12))
                background = pressable(AudioStyle.surface, 14)
                setOnClickListener {
                    openedShow = show
                    episodeFilter = EpisodeFilter.ALL
                    render()
                }
                setOnLongClickListener { showContextMenu(show); true }
            }
            val art = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = surface(AudioStyle.background, 10)
                clipToOutline = true
            }
            PodcastArtworkCache.bind(this, show.imageUrl, art)
            card.addView(art, LinearLayout.LayoutParams(dp(60), dp(60)).apply { marginEnd = dp(12) })

            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            col.addView(text(show.title, 16f, AudioStyle.foreground, "serif").apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            })
            val meta = listOfNotNull(
                show.author.takeIf { it.isNotBlank() },
                "$unplayed unplayed",
                if (offline > 0) "$offline offline" else null,
            ).joinToString(" · ")
            col.addView(text(meta, 12f, AudioStyle.accent, "sans-serif-medium"),
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
            if (show.description.isNotBlank()) {
                col.addView(text(show.description, 12f, AudioStyle.secondary).apply {
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) })
            }
            card.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
            contentList.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }
    }

    // ==================== SHOW DETAIL VIEW ====================

    private fun renderShowDetail(show: PodcastShow) {
        val isFollowed = store.isFollowing(show.feedUrl)
        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = surface(AudioStyle.surface, 16)
        }
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val art = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = surface(AudioStyle.background, 12)
            clipToOutline = true
        }
        PodcastArtworkCache.bind(this, show.imageUrl, art)
        top.addView(art, LinearLayout.LayoutParams(dp(78), dp(78)).apply { marginEnd = dp(14) })

        val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        info.addView(text(show.title, 18f, AudioStyle.foreground, "serif").apply { maxLines = 2 })
        if (show.author.isNotBlank()) {
            info.addView(text(show.author, 13f, AudioStyle.accent, "sans-serif-medium"))
        }
        val subMeta = listOfNotNull(
            show.category.takeIf { it.isNotBlank() },
            "${show.episodes.size} episodes",
            if (!show.downloadsPermitted) "Stream-only" else null,
        ).joinToString(" · ")
        info.addView(text(subMeta, 12f, AudioStyle.secondary))
        top.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
        hero.addView(top)

        if (show.description.isNotBlank()) {
            hero.addView(text(show.description, 13f, AudioStyle.foreground).apply {
                maxLines = 4
                ellipsize = TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        }
        if (show.copyright.isNotBlank()) {
            hero.addView(text("© ${show.copyright}", 11f, AudioStyle.secondary).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END },
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        }

        val btnRow = LinearLayout(this).apply { setPadding(0, dp(12), 0, 0) }
        btnRow.addView(text(if (isFollowed) "✓ Following" else "+ Follow Show", 13f,
            if (isFollowed) AudioStyle.accent else AudioStyle.onAccent, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            background = pressable(if (isFollowed) AudioStyle.background else AudioStyle.accent, 10)
            setOnClickListener {
                if (isFollowed) {
                    store.unsubscribe(show.feedUrl)
                    inkNotice("Unfollowed ${show.title}", DialogPalette.Audio)
                } else {
                    store.saveShow(show)
                    inkNotice("Following ${show.title}!", DialogPalette.Audio)
                }
                shows = store.loadShows()
                render()
            }
        }, LinearLayout.LayoutParams(0, dp(40), 1.2f).apply { marginEnd = dp(6) })

        btnRow.addView(text("Refresh", 13f, AudioStyle.foreground, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            background = pressable(AudioStyle.background, 10)
            setOnClickListener { openOrFetchShow(show.feedUrl, fallbackTitle = show.title, followImmediately = isFollowed, forceFetch = true) }
        }, LinearLayout.LayoutParams(0, dp(40), 0.9f).apply { marginEnd = dp(6) })

        btnRow.addView(text("Options", 13f, AudioStyle.foreground, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            background = pressable(AudioStyle.background, 10)
            setOnClickListener { showContextMenu(show) }
        }, LinearLayout.LayoutParams(0, dp(40), 0.9f))
        hero.addView(btnRow)
        contentList.addView(hero, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

        // Episode filter chips
        val filterRow = LinearLayout(this).apply { setPadding(0, 0, 0, dp(10)) }
        EpisodeFilter.entries.forEachIndexed { idx, f ->
            val on = episodeFilter == f
            filterRow.addView(text(f.label, 12f, if (on) AudioStyle.onAccent else AudioStyle.foreground, "sans-serif-medium").apply {
                gravity = Gravity.CENTER
                background = pressable(if (on) AudioStyle.accent else AudioStyle.surface, 10)
                setOnClickListener {
                    episodeFilter = f
                    render()
                }
            }, LinearLayout.LayoutParams(0, dp(34), 1f).apply { if (idx > 0) marginStart = dp(6) })
        }
        contentList.addView(filterRow)

        val savedIds = store.savedEpisodeIds()
        val downloadedIds = store.downloadedEpisodeIds()
        val filtered = show.episodes.filter { ep ->
            when (episodeFilter) {
                EpisodeFilter.ALL -> true
                EpisodeFilter.UNPLAYED -> !store.isPlayed(ep.id)
                EpisodeFilter.SAVED -> ep.id in savedIds
                EpisodeFilter.OFFLINE -> ep.id in downloadedIds
            }
        }
        if (filtered.isEmpty()) {
            contentList.addView(text("No episodes match this filter.", 14f, AudioStyle.secondary),
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            return
        }
        val visibleCount = shownEpisodesLimit.coerceAtMost(filtered.size)
        for (i in 0 until visibleCount) {
            renderEpisodeCard(filtered[i], showNamePrefix = false, savedIds = savedIds, downloadedIds = downloadedIds)
        }
        val remaining = filtered.size - visibleCount
        if (remaining > 0) {
            contentList.addView(text("Load more episodes ($remaining remaining)", 13f, AudioStyle.accent, "sans-serif-medium").apply {
                gravity = Gravity.CENTER
                background = pressable(AudioStyle.surface, 12)
                setOnClickListener {
                    shownEpisodesLimit += EPISODES_PAGE_SIZE
                    val prevY = contentScroll.scrollY
                    render()
                    contentScroll.post { contentScroll.scrollTo(0, prevY) }
                }
            }, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(4); bottomMargin = dp(10) })
        }
    }

    // ==================== PLAYLISTS, SAVED & QUEUE TAB ====================

    private fun renderPlaylistsAndQueueTab() {
        // 1. Custom Playlists
        val plHead = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        plHead.addView(text("Custom Playlists", 19f, AudioStyle.foreground, "serif"),
            LinearLayout.LayoutParams(0, -2, 1f))
        plHead.addView(text("+ New", 12f, AudioStyle.onAccent, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = pressable(AudioStyle.accent, 14)
            setOnClickListener { promptCreatePlaylist() }
        })
        contentList.addView(plHead, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })

        val playlists = store.playlists()
        if (playlists.isEmpty()) {
            contentList.addView(text("Create themed playlists like “Morning Commute”, “AI Deep Dives”, or “Indian History”.",
                13f, AudioStyle.secondary), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })
        } else {
            playlists.forEach { pl ->
                val row = LinearLayout(this).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(14), dp(12), dp(12), dp(12))
                    background = pressable(AudioStyle.surface, 12)
                    setOnClickListener {
                        openedPlaylistId = pl.id
                        render()
                    }
                    setOnLongClickListener {
                        playlistOptionsMenu(pl)
                        true
                    }
                }
                row.addView(LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(text(pl.name, 16f, AudioStyle.foreground, "serif"))
                    addView(text("${pl.episodeIds.size} episode${if (pl.episodeIds.size == 1) "" else "s"}", 12f, AudioStyle.accent))
                }, LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(text("Open ›", 13f, AudioStyle.accent, "sans-serif-medium"))
                contentList.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
            }
        }

        // 2. Saved Episodes
        val saved = store.savedEpisodes()
        contentList.addView(text("Saved Episodes (${saved.size})", 19f, AudioStyle.foreground, "serif"),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10); bottomMargin = dp(8) })
        if (saved.isEmpty()) {
            contentList.addView(text("Tap ☆ Save on any episode to bookmark it here for later.",
                13f, AudioStyle.secondary), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })
        } else {
            saved.take(20).forEach { renderEpisodeCard(it, showNamePrefix = true) }
        }

        // 3. Up Next Queue
        val queued = store.queueIds().mapNotNull(store::findEpisodeById)
        val qHead = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        qHead.addView(text("Up Next Queue (${queued.size})", 19f, AudioStyle.foreground, "serif"),
            LinearLayout.LayoutParams(0, -2, 1f))
        if (queued.isNotEmpty()) {
            qHead.addView(text("Clear", 12f, AudioStyle.accent, "sans-serif-medium").apply {
                setPadding(dp(10), dp(6), dp(4), dp(6))
                setOnClickListener {
                    store.setQueueIds(emptyList())
                    render()
                }
            })
        }
        contentList.addView(qHead, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10); bottomMargin = dp(8) })

        if (shows.isNotEmpty()) {
            contentList.addView(text("+ Auto-queue latest unplayed", 13f, AudioStyle.accent, "sans-serif-medium").apply {
                gravity = Gravity.CENTER
                background = pressable(AudioStyle.surface, 10)
                setOnClickListener {
                    val existing = store.queueIds().toSet()
                    val picked = shows.mapNotNull { sh -> sh.episodes.firstOrNull { !store.isPlayed(it.id) && it.id !in existing } }.take(5)
                    if (picked.isEmpty()) inkNotice("No new unplayed episodes to queue", DialogPalette.Audio)
                    else {
                        store.setQueueIds(store.queueIds() + picked.map { it.id })
                        inkNotice("Queued ${picked.size} unplayed episodes", DialogPalette.Audio)
                        render()
                    }
                }
            }, LinearLayout.LayoutParams(-1, dp(40)).apply { bottomMargin = dp(8) })
        }
        if (queued.isEmpty()) {
            contentList.addView(text("Your Up Next queue is empty.", 13f, AudioStyle.secondary))
        } else {
            queued.forEach { renderEpisodeCard(it, showNamePrefix = true, inQueueView = true) }
        }
    }

    private fun renderPlaylistDetail(playlist: PodcastPlaylist) {
        val episodes = store.playlistEpisodes(playlist.id)
        val bar = LinearLayout(this).apply { setPadding(0, 0, 0, dp(10)) }
        bar.addView(text("▶ Play Playlist", 13f, AudioStyle.onAccent, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            background = pressable(AudioStyle.accent, 10)
            setOnClickListener {
                if (episodes.isEmpty()) return@setOnClickListener
                store.setQueueIds(episodes.drop(1).map { it.id })
                playAndOpen(episodes.first())
            }
        }, LinearLayout.LayoutParams(0, dp(42), 1.3f).apply { marginEnd = dp(6) })
        bar.addView(text("Manage", 13f, AudioStyle.foreground, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            background = pressable(AudioStyle.surface, 10)
            setOnClickListener { playlistOptionsMenu(playlist) }
        }, LinearLayout.LayoutParams(0, dp(42), 0.9f))
        contentList.addView(bar)

        if (episodes.isEmpty()) {
            contentList.addView(text("No episodes in “${playlist.name}” yet. Tap any episode and choose “Add to playlist”.",
                14f, AudioStyle.secondary), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
            return
        }
        episodes.forEach { ep -> renderEpisodeCard(ep, showNamePrefix = true, playlistContextId = playlist.id) }
    }

    // ==================== LISTENING HISTORY TAB ====================

    private fun renderHistoryTab() {
        val history = store.listeningHistory(80)
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(text("Listening History", 19f, AudioStyle.foreground, "serif"),
            LinearLayout.LayoutParams(0, -2, 1f))
        if (history.isNotEmpty()) {
            head.addView(text("Clear", 12f, AudioStyle.accent, "sans-serif-medium").apply {
                setPadding(dp(10), dp(6), dp(4), dp(6))
                setOnClickListener {
                    AlertDialog.Builder(this@PodcastLibraryActivity)
                        .setTitle("Clear listening history?")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Clear") { _, _ ->
                            store.clearHistory()
                            render()
                        }.inkShow(DialogPalette.Audio)
                }
            })
        }
        contentList.addView(head, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

        if (history.isEmpty()) {
            contentList.addView(text("Episodes you listen to will appear here chronologically so you can jump back in anytime.",
                14f, AudioStyle.secondary), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            return
        }
        history.forEach { entry ->
            val card = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(10), dp(12), dp(10))
                background = pressable(AudioStyle.surface, 12)
                setOnClickListener {
                    store.findEpisodeById(entry.episodeId)?.let(::playAndOpen)
                        ?: openOrFetchShow(entry.feedUrl, fallbackTitle = entry.showTitle, followImmediately = false)
                }
            }
            val art = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = surface(AudioStyle.background, 8)
                clipToOutline = true
            }
            PodcastArtworkCache.bind(this, entry.imageUrl, art)
            card.addView(art, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginEnd = dp(10) })

            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            col.addView(text(entry.showTitle, 11f, AudioStyle.accent, "sans-serif-medium"))
            col.addView(text(entry.episodeTitle, 14f, AudioStyle.foreground, "sans-serif-medium").apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            })
            val whenStr = historyDateFmt.format(Date(entry.playedAtMs))
            val posStr = AudioFormats.clock(entry.positionMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            col.addView(text("$whenStr · At $posStr", 11f, AudioStyle.secondary))
            card.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
            card.addView(text("▶", 16f, AudioStyle.accent).apply { setPadding(dp(8), dp(4), dp(4), dp(4)) })
            contentList.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }
    }

    // ==================== OFFLINE TAB ====================

    private fun renderOfflineTab() {
        val files = store.allDownloadedFiles()
        val totalBytes = files.sumOf(File::length)
        val formatted = android.text.format.Formatter.formatShortFileSize(this, totalBytes)
        val summaryCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = surface(AudioStyle.surface, 12)
            addView(text("${files.size} downloaded · $formatted · Max ${store.downloadRetentionLimit} episodes",
                13f, AudioStyle.foreground, "sans-serif-medium"))
            addView(text("Offline caching is enabled only where publishers permit downloadable RSS enclosures.",
                11f, AudioStyle.secondary), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) })
            val btns = LinearLayout(this@PodcastLibraryActivity).apply {
                setPadding(0, dp(8), 0, 0)
                addView(text("Clear played", 12f, AudioStyle.accent, "sans-serif-medium").apply {
                    gravity = Gravity.CENTER
                    background = pressable(AudioStyle.background, 10)
                    setOnClickListener {
                        val n = store.clearPlayedDownloads()
                        inkNotice("Removed $n played downloads", DialogPalette.Audio)
                        render()
                    }
                }, LinearLayout.LayoutParams(0, dp(36), 1f).apply { marginEnd = dp(6) })
                addView(text("Storage limit", 12f, AudioStyle.foreground, "sans-serif-medium").apply {
                    gravity = Gravity.CENTER
                    background = pressable(AudioStyle.background, 10)
                    setOnClickListener { chooseRetentionLimit() }
                }, LinearLayout.LayoutParams(0, dp(36), 1f))
            }
            addView(btns)
        }
        contentList.addView(summaryCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

        val downloadedEps = files.mapNotNull { store.findEpisodeById(it.nameWithoutExtension) }
        if (downloadedEps.isEmpty()) {
            contentList.addView(text("No offline episodes yet. Tap Download on any episode for airplane-mode listening.",
                14f, AudioStyle.secondary))
            return
        }
        downloadedEps.forEach { renderEpisodeCard(it, showNamePrefix = true) }
    }

    // ==================== EPISODE CARD & ACTIONS ====================

    private fun renderEpisodeCard(
        ep: PodcastEpisode,
        showNamePrefix: Boolean,
        inQueueView: Boolean = false,
        playlistContextId: String? = null,
        savedIds: Set<String> = store.savedEpisodeIds(),
        downloadedIds: Set<String> = store.downloadedEpisodeIds(),
    ) {
        val played = store.isPlayed(ep.id)
        val saved = ep.id in savedIds
        val downloaded = ep.id in downloadedIds
        val isDownloading = downloadingId == ep.id
        val posMs = store.positionMs(ep.id)
        val durMs = store.durationMs(ep.id, ep.durationSeconds)
        val isActive = lastSnapshot.episode?.id == ep.id

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = pressable(AudioStyle.surface, 12)
            setOnClickListener { episodeActionSheet(ep, inQueueView, playlistContextId) }
        }
        if (showNamePrefix) {
            card.addView(text(ep.showTitle, 11f, AudioStyle.accent, "sans-serif-medium"))
        }
        card.addView(text(ep.title, 15f, if (played) AudioStyle.secondary else AudioStyle.foreground, "sans-serif-medium").apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = if (showNamePrefix) dp(2) else 0 })

        val meta = listOfNotNull(
            ep.pubDate.takeIf { it.isNotBlank() },
            PodcastEngine.formatDuration(ep.durationSeconds).takeIf { it.isNotBlank() },
            if (saved) "★ Saved" else null,
            if (downloaded) "Offline" else if (!ep.downloadPermitted) "Stream only" else null,
            if (played) "Played" else null,
            if (isActive && lastSnapshot.isPlaying) "● Playing" else null,
        ).joinToString(" · ")
        if (meta.isNotBlank()) {
            card.addView(text(meta, 12f, AudioStyle.secondary), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) })
        }

        if (posMs > 3000L && durMs > 0L && !played) {
            card.addView(ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100
                progress = ((posMs * 100L) / durMs).toInt().coerceIn(1, 100)
                progressTintList = android.content.res.ColorStateList.valueOf(AudioStyle.accent)
                progressBackgroundTintList = android.content.res.ColorStateList.valueOf(AudioStyle.background)
            }, LinearLayout.LayoutParams(-1, dp(4)).apply { topMargin = dp(6) })
        }

        val quickRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, 0)
        }
        quickRow.addView(text(if (isActive && lastSnapshot.isPlaying) "Open Player" else if (posMs > 3000L && !played) "Resume" else "Play",
            12f, AudioStyle.onAccent, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = pressable(AudioStyle.accent, 8)
            setOnClickListener {
                if (isActive && lastSnapshot.isPlaying) setNowPlayingVisible(true)
                else playAndOpen(ep)
            }
        }, LinearLayout.LayoutParams(-2, dp(34)).apply { marginEnd = dp(6) })

        if (ep.downloadPermitted || downloaded) {
            val dlLabel = when {
                isDownloading -> downloadStatusText.ifBlank { "Downloading…" }
                downloaded -> "Offline ✓"
                else -> "Download"
            }
            val dlBtn = text(dlLabel, 12f, AudioStyle.foreground, "sans-serif-medium").apply {
                gravity = Gravity.CENTER
                setPadding(dp(10), dp(6), dp(10), dp(6))
                background = pressable(AudioStyle.background, 8)
                setOnClickListener {
                    if (isDownloading) {
                        downloadCancel.set(true)
                        inkNotice("Cancelling download…", DialogPalette.Audio)
                    } else if (downloaded) confirmDeleteDownload(ep) else startDownload(ep)
                }
            }
            if (isDownloading) activeDownloadBtn = dlBtn
            quickRow.addView(dlBtn, LinearLayout.LayoutParams(-2, dp(34)).apply { marginEnd = dp(6) })
        }

        quickRow.addView(text(if (saved) "★" else "☆", 14f, AudioStyle.accent, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = pressable(AudioStyle.background, 8)
            setOnClickListener {
                val nowSaved = store.toggleSaved(ep)
                inkNotice(if (nowSaved) "Saved episode" else "Removed from Saved", DialogPalette.Audio)
                render()
            }
        }, LinearLayout.LayoutParams(-2, dp(34)).apply { marginEnd = dp(6) })

        val qBtnLabel = when {
            playlistContextId != null -> "Remove"
            inQueueView -> "Dequeue"
            else -> "+ Queue"
        }
        quickRow.addView(text(qBtnLabel, 12f, AudioStyle.accent, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = pressable(AudioStyle.background, 8)
            setOnClickListener {
                when {
                    playlistContextId != null -> {
                        store.removeEpisodeFromPlaylist(playlistContextId, ep.id)
                        render()
                    }
                    inQueueView -> {
                        store.removeFromQueue(ep.id)
                        render()
                    }
                    else -> {
                        store.enqueue(ep.id, playNext = false)
                        inkNotice("Added to Up Next Queue", DialogPalette.Audio)
                        renderTabs()
                    }
                }
            }
        }, LinearLayout.LayoutParams(-2, dp(34)))
        card.addView(quickRow)
        contentList.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
    }

    private fun episodeActionSheet(ep: PodcastEpisode, inQueueView: Boolean, playlistContextId: String? = null) {
        val downloaded = store.downloadedFile(ep.id)
        val played = store.isPlayed(ep.id)
        val saved = store.isSaved(ep.id)
        val actions = mutableListOf<Pair<String, () -> Unit>>(
            "Play / Open Now Playing" to { playAndOpen(ep) },
            "Play next in queue" to {
                store.enqueue(ep.id, playNext = true)
                inkNotice("Moved to front of queue", DialogPalette.Audio)
                render()
            },
            (if (inQueueView) "Remove from queue" else "Add to Up Next queue") to {
                if (inQueueView) store.removeFromQueue(ep.id) else store.enqueue(ep.id)
                render()
            },
            (if (saved) "Remove from Saved episodes" else "★ Save episode for later") to {
                store.toggleSaved(ep)
                render()
            },
            "Add to custom playlist…" to { promptAddToPlaylist(ep) },
            (if (played) "Mark as unplayed" else "Mark as played") to {
                store.setPlayed(ep.id, !played)
                render()
            },
        )
        if (playlistContextId != null) {
            actions += "Remove from this playlist" to {
                store.removeEpisodeFromPlaylist(playlistContextId, ep.id)
                render()
            }
        }
        if (downloaded != null) {
            actions += "Delete offline download" to { confirmDeleteDownload(ep) }
        } else if (ep.downloadPermitted) {
            actions += "Download for airplane mode" to { startDownload(ep) }
        }
        if (ep.summary.isNotBlank()) actions += "Show notes" to { showEpisodeNotes(ep) }
        if (ep.chapters.isNotEmpty()) actions += "Chapters (${ep.chapters.size})" to { openChaptersDialog(ep) }
        if (ep.transcriptUrl.isNotBlank()) actions += "Interactive transcript" to { openInteractiveTranscript(ep) }
        val snips = store.loadSnips(ep.id)
        if (snips.isNotEmpty()) actions += "Saved snips (${snips.size})" to { openEpisodeSnips(ep, snips) }

        AlertDialog.Builder(this).setTitle(ep.title)
            .setItems(actions.map { it.first }.toTypedArray()) { _, which -> actions[which].second() }
            .setNegativeButton("Close", null).inkShow(DialogPalette.Audio)
    }

    // ==================== PLAYBACK & PLAYER ACTIONS ====================

    private fun playAndOpen(ep: PodcastEpisode) {
        PodcastPlaybackService.playEpisode(this, ep, playImmediately = true)
        lastSnapshot = lastSnapshot.copy(episode = ep)
        setNowPlayingVisible(true)
    }

    private fun cycleSpeed() {
        val speeds = listOf(0.75f, 1.0f, 1.2f, 1.35f, 1.5f, 1.75f, 2.0f, 2.25f, 2.5f)
        val idx = speeds.indexOfFirst { kotlin.math.abs(it - store.speed) < 0.04f }
        val next = speeds[(idx + 1) % speeds.size]
        store.speed = next
        PodcastPlaybackService.setSpeed(next)
        lastSnapshot = lastSnapshot.copy(speed = next)
        if (nowPlayingExpanded) nowPlayingView.render(lastSnapshot)
        inkNotice("Playback speed ${next}×", DialogPalette.Audio)
    }

    private fun toggleSkipSilence() {
        val next = !store.skipSilence
        store.skipSilence = next
        PodcastPlaybackService.setSkipSilence(next)
        lastSnapshot = lastSnapshot.copy(skipSilence = next)
        if (nowPlayingExpanded) nowPlayingView.render(lastSnapshot)
        inkNotice(if (next) "Trim silence enabled" else "Trim silence off", DialogPalette.Audio)
    }

    private fun chooseSleepTimer() {
        val choices = listOf("Off" to 0L, "15 minutes" to 15L, "30 minutes" to 30L, "45 minutes" to 45L, "60 minutes" to 60L, "End of episode" to -1L)
        AlertDialog.Builder(this).setTitle("Sleep timer (smooth fade-out)")
            .setItems(choices.map { it.first }.toTypedArray()) { _, which ->
                val mins = choices[which].second
                PodcastPlaybackService.setSleepTimer(mins.coerceAtLeast(0L), atEpisodeEnd = mins == -1L)
                inkNotice("Sleep timer: ${choices[which].first}", DialogPalette.Audio)
            }.setNegativeButton("Close", null).inkShow(DialogPalette.Audio)
    }

    private fun openChaptersDialog(ep: PodcastEpisode) {
        if (ep.chapters.isEmpty()) return
        val labels = ep.chapters.map { "${AudioFormats.clock(it.startMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())} · ${it.title}" }.toTypedArray()
        AlertDialog.Builder(this).setTitle("Chapters")
            .setItems(labels) { _, which ->
                val target = ep.chapters[which].startMs
                if (lastSnapshot.episode?.id != ep.id) PodcastPlaybackService.playEpisode(this, ep, playImmediately = true)
                PodcastPlaybackService.seekTo(target)
            }.setNegativeButton("Close", null).inkShow(DialogPalette.Audio)
    }

    private fun promptSaveSnip(ep: PodcastEpisode) {
        val pos = if (lastSnapshot.episode?.id == ep.id) lastSnapshot.positionMs else store.positionMs(ep.id)
        val input = EditText(this).apply { hint = "Write a takeaway or quote (use #tags)…"; minLines = 2 }
        val box = LinearLayout(this).apply {
            setPadding(dp(20), dp(8), dp(20), dp(4))
            addView(input, LinearLayout.LayoutParams(-1, -2))
        }
        AlertDialog.Builder(this)
            .setTitle("Snip at ${AudioFormats.clock(pos.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())}")
            .setView(box)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save Snip") { _, _ ->
                val note = input.text.toString().trim().take(500)
                store.addSnip(PodcastSnip(UUID.randomUUID().toString(), ep.id, "${ep.showTitle} — ${ep.title}", pos, note))
                inkNotice("Saved note from episode", DialogPalette.Audio)
            }.inkShow(DialogPalette.Audio)
    }

    private fun openEpisodeSnips(ep: PodcastEpisode, snips: List<PodcastSnip>) {
        val labels = snips.map {
            val tc = AudioFormats.clock(it.positionMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            if (it.note.isBlank()) tc else "$tc · ${it.note}"
        }.toTypedArray()
        AlertDialog.Builder(this).setTitle("Episode Snips")
            .setItems(labels) { _, which ->
                if (lastSnapshot.episode?.id != ep.id) PodcastPlaybackService.playEpisode(this, ep, playImmediately = true)
                PodcastPlaybackService.seekTo(snips[which].positionMs)
            }.setNegativeButton("Close", null).inkShow(DialogPalette.Audio)
    }

    private fun openInteractiveTranscript(ep: PodcastEpisode) {
        if (ep.transcriptUrl.isBlank()) return
        setStatus("Loading interactive transcript…")
        worker.submit {
            val res = runCatching {
                val conn = (java.net.URL(ep.transcriptUrl).openConnection() as java.net.HttpURLConnection).apply {
                    connectTimeout = 10_000
                    readTimeout = 12_000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "InkFramePodcasts/1.0")
                }
                val raw = try {
                    require(conn.responseCode in 200..299) { "Transcript HTTP ${conn.responseCode}" }
                    conn.inputStream.bufferedReader().use { it.readText() }
                } finally {
                    conn.disconnect()
                }
                PodcastEngine.parseTranscriptCues(raw)
            }
            uiHandler.post {
                if (isDestroyed) return@post
                setStatus(null)
                res.fold(
                    onSuccess = { cues ->
                        if (cues.isEmpty()) {
                            inkNotice("Transcript had no readable text.", DialogPalette.Audio)
                            return@fold
                        }
                        val labels = cues.take(400).map { c ->
                            if (c.startMs > 0L) "${AudioFormats.clock(c.startMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())} · ${c.text}" else c.text
                        }.toTypedArray()
                        AlertDialog.Builder(this).setTitle("Interactive Transcript (tap to seek)")
                            .setItems(labels) { _, idx ->
                                val target = cues[idx].startMs
                                if (lastSnapshot.episode?.id != ep.id) PodcastPlaybackService.playEpisode(this, ep, playImmediately = true)
                                if (target > 0L) PodcastPlaybackService.seekTo(target)
                            }.setNegativeButton("Close", null).inkShow(DialogPalette.Audio)
                    },
                    onFailure = { err -> inkNotice(err.message ?: "Couldn’t load transcript.", DialogPalette.Audio, long = true) },
                )
            }
        }
    }

    // ==================== PLAYLISTS DIALOGS ====================

    private fun promptCreatePlaylist(thenAddEpisode: PodcastEpisode? = null) {
        val input = EditText(this).apply { hint = "Playlist name (e.g. Morning Commute)"; isSingleLine = true }
        val box = LinearLayout(this).apply {
            setPadding(dp(20), dp(8), dp(20), dp(4))
            addView(input, LinearLayout.LayoutParams(-1, dp(50)))
        }
        AlertDialog.Builder(this).setTitle("New Podcast Playlist").setView(box)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Create") { _, _ ->
                val name = input.text?.toString()?.trim().orEmpty()
                if (name.isNotEmpty()) {
                    val created = store.createPlaylist(name)
                    if (thenAddEpisode != null) {
                        store.addEpisodeToPlaylist(created.id, thenAddEpisode.id)
                        inkNotice("Added to '${created.name}'", DialogPalette.Audio)
                    } else {
                        inkNotice("Created playlist '${created.name}'", DialogPalette.Audio)
                    }
                    render()
                }
            }.inkShow(DialogPalette.Audio)
    }

    private fun promptAddToPlaylist(ep: PodcastEpisode) {
        val playlists = store.playlists()
        if (playlists.isEmpty()) {
            promptCreatePlaylist(thenAddEpisode = ep)
            return
        }
        val names = (playlists.map { "${it.name} (${it.episodeIds.size})" } + "+ Create new playlist…").toTypedArray()
        AlertDialog.Builder(this).setTitle("Add to Playlist")
            .setItems(names) { _, idx ->
                if (idx == playlists.size) promptCreatePlaylist(thenAddEpisode = ep)
                else {
                    store.addEpisodeToPlaylist(playlists[idx].id, ep.id)
                    inkNotice("Added to '${playlists[idx].name}'", DialogPalette.Audio)
                    render()
                }
            }.setNegativeButton("Cancel", null).inkShow(DialogPalette.Audio)
    }

    private fun playlistOptionsMenu(pl: PodcastPlaylist) {
        AlertDialog.Builder(this).setTitle(pl.name)
            .setItems(arrayOf("Rename playlist", "Delete playlist")) { _, idx ->
                if (idx == 0) {
                    val input = EditText(this).apply { setText(pl.name); setSelection(length()); isSingleLine = true }
                    val box = LinearLayout(this).apply {
                        setPadding(dp(20), dp(8), dp(20), dp(4))
                        addView(input, LinearLayout.LayoutParams(-1, dp(50)))
                    }
                    AlertDialog.Builder(this).setTitle("Rename Playlist").setView(box)
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Save") { _, _ ->
                            store.renamePlaylist(pl.id, input.text?.toString().orEmpty())
                            render()
                        }.inkShow(DialogPalette.Audio)
                } else {
                    store.deletePlaylist(pl.id)
                    if (openedPlaylistId == pl.id) openedPlaylistId = null
                    inkNotice("Deleted playlist '${pl.name}'", DialogPalette.Audio)
                    render()
                }
            }.setNegativeButton("Close", null).inkShow(DialogPalette.Audio)
    }

    // ==================== FEED FETCHING, AUTO-REFRESH & SETTINGS ====================

    private fun openOrFetchShow(
        feedUrl: String,
        fallbackTitle: String = "",
        followImmediately: Boolean = false,
        forceFetch: Boolean = false,
    ) {
        val cached = store.loadShow(feedUrl)
        if (cached != null && cached.episodes.isNotEmpty() && !forceFetch) {
            openedShow = cached
            episodeFilter = EpisodeFilter.ALL
            shownEpisodesLimit = EPISODES_PAGE_SIZE
            render()
            if (PodcastLibraryLogic.isFeedStale(cached.lastRefreshedMs)) {
                fetchAndShowFeed(feedUrl, cached.etag, cached.lastModified, followImmediately = store.isFollowing(feedUrl), silent = true)
            }
            return
        }
        fetchAndShowFeed(feedUrl, cached?.etag.orEmpty(), cached?.lastModified.orEmpty(), followImmediately, silent = false, fallbackTitle = fallbackTitle)
    }

    private fun followFeedUrl(feedUrl: String) {
        fetchAndShowFeed(feedUrl, "", "", followImmediately = true, silent = false)
    }

    private fun fetchAndShowFeed(
        feedUrl: String,
        etag: String,
        lastModified: String,
        followImmediately: Boolean,
        silent: Boolean,
        fallbackTitle: String = "",
    ) {
        if (!silent) setStatus("Loading ${fallbackTitle.ifBlank { "podcast RSS feed" }}…")
        worker.submit {
            val res = runCatching {
                val fetched = PodcastEngine.fetchFeedConditional(feedUrl, etag, lastModified)
                if (fetched.notModified) {
                    store.touchShowRefreshed(feedUrl)
                    Triple(true, null as PodcastShow?, emptyList<PodcastShow>())
                } else {
                    val parsed = fetched.show ?: error("Empty podcast feed.")
                    if (followImmediately) store.saveShow(parsed) else store.cachePreviewShow(parsed)
                    val allFollowed = store.loadShows()
                    val updated = store.loadShow(parsed.feedUrl) ?: parsed
                    Triple(false, updated, allFollowed)
                }
            }
            uiHandler.post {
                if (isDestroyed) return@post
                if (!silent) setStatus(null)
                res.fold(
                    onSuccess = { (notModified, updated, allFollowed) ->
                        if (notModified) {
                            if (!silent) inkNotice("Feed is already up to date", DialogPalette.Audio)
                            return@fold
                        }
                        val show = updated ?: return@fold
                        shows = allFollowed
                        if (!silent || openedShow?.feedUrl.equals(show.feedUrl, true)) {
                            openedShow = show
                            episodeFilter = EpisodeFilter.ALL
                            shownEpisodesLimit = EPISODES_PAGE_SIZE
                        }
                        if (!silent) {
                            val verb = if (followImmediately) "Following" else "Loaded"
                            inkNotice("$verb ${show.title} (${show.episodes.size} episodes)", DialogPalette.Audio)
                        }
                        if (!nowPlayingExpanded) render()
                    },
                    onFailure = { err ->
                        if (!silent) inkNotice(err.message ?: "Couldn’t load podcast RSS feed.", DialogPalette.Audio, long = true)
                    },
                )
            }
        }
    }

    private fun autoRefreshStaleFeedsInBackground() {
        refreshWorker.submit {
            val stale = store.staleFollowedShows()
            if (stale.isEmpty()) return@submit
            var updatedAny = false
            for (show in stale.take(8)) {
                if (Thread.currentThread().isInterrupted) break
                // Yield gently while ExoPlayer is buffering on tight cellular bandwidth
                while (PodcastPlaybackService.isBufferingAudio() && !Thread.currentThread().isInterrupted) {
                    runCatching { Thread.sleep(500L) }
                }
                runCatching {
                    val res = PodcastEngine.fetchFeedConditional(show.feedUrl, show.etag, show.lastModified)
                    if (res.notModified) {
                        store.touchShowRefreshed(show.feedUrl)
                    } else if (res.show != null) {
                        store.saveShow(res.show)
                        updatedAny = true
                    }
                }
                runCatching { Thread.sleep(350L) }
            }
            if (updatedAny) {
                val refreshed = store.loadShows()
                val curOpen = openedShow?.feedUrl?.let { store.loadShow(it) }
                uiHandler.post {
                    if (isDestroyed) return@post
                    shows = refreshed
                    if (curOpen != null && openedShow?.feedUrl.equals(curOpen.feedUrl, true)) {
                        openedShow = curOpen
                    }
                    if (!nowPlayingExpanded) render()
                }
            }
        }
    }

    private fun refreshAllFollowedShows(force: Boolean) {
        if (shows.isEmpty()) return
        val targets = shows.toList()
        setStatus("Refreshing ${targets.size} followed feeds…")
        refreshWorker.submit {
            var updated = 0
            var unchanged = 0
            for (show in targets) {
                if (Thread.currentThread().isInterrupted) break
                runCatching {
                    val res = PodcastEngine.fetchFeedConditional(
                        show.feedUrl,
                        etag = if (force) "" else show.etag,
                        lastModified = if (force) "" else show.lastModified,
                    )
                    if (res.notModified) {
                        store.touchShowRefreshed(show.feedUrl)
                        unchanged++
                    } else if (res.show != null) {
                        store.saveShow(res.show)
                        updated++
                    }
                }
                runCatching { Thread.sleep(200L) }
            }
            val latest = store.loadShows()
            uiHandler.post {
                if (isDestroyed) return@post
                setStatus(null)
                shows = latest
                render()
                inkNotice("Updated $updated feeds (${unchanged} unchanged)", DialogPalette.Audio)
            }
        }
    }

    private fun openToolsMenu() {
        val creds = PodcastIndexClient.loadCredentials(this)
        val piLabel = if (creds.configured) "Podcast Directory Key · Connected" else "Podcast Directory Key"
        val items = arrayOf(
            "Add podcast link",
            "Import podcast list",
            "Backup podcast list",
            "Offline limit (${store.downloadRetentionLimit} episodes)",
            piLabel,
        )
        AlertDialog.Builder(this).setTitle("Podcast Options")
            .setItems(items) { _, idx ->
                when (idx) {
                    0 -> promptRssUrl()
                    1 -> pickOpmlImport()
                    2 -> pickOpmlExport()
                    3 -> chooseRetentionLimit()
                    4 -> promptPodcastIndexCredentials()
                }
            }.setNegativeButton("Close", null).inkShow(DialogPalette.Audio)
    }

    private fun promptPodcastIndexCredentials() {
        val cur = PodcastIndexClient.loadCredentials(this)
        val keyInput = EditText(this).apply {
            hint = "Directory key"
            isSingleLine = true
            setText(cur.apiKey)
        }
        val secretInput = EditText(this).apply {
            hint = "Directory secret"
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setText(cur.apiSecret)
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
            addView(text("Optional: enter your Podcast Index key for expanded search. Works automatically without one.",
                12f, AudioStyle.secondary), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
            addView(keyInput, LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(8) })
            addView(secretInput, LinearLayout.LayoutParams(-1, dp(48)))
        }
        AlertDialog.Builder(this)
            .setTitle("Podcast Directory Key")
            .setView(box)
            .setNegativeButton("Cancel", null)
            .setNeutralButton("Clear") { _, _ ->
                PodcastIndexClient.saveCredentials(this, "", "")
                inkNotice("Using default podcast directory", DialogPalette.Audio)
                render()
            }
            .setPositiveButton("Save") { _, _ ->
                PodcastIndexClient.saveCredentials(this, keyInput.text.toString(), secretInput.text.toString())
                inkNotice("Saved Podcast Index API credentials!", DialogPalette.Audio)
                loadDiscoverCategory(selectedCategory)
                render()
            }.inkShow(DialogPalette.Audio)
    }

    private fun promptRssUrl() {
        val input = EditText(this).apply {
            hint = "https://feeds.example.com/podcast.xml"
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        val box = LinearLayout(this).apply {
            setPadding(dp(20), dp(8), dp(20), dp(4))
            addView(input, LinearLayout.LayoutParams(-1, dp(52)))
        }
        AlertDialog.Builder(this).setTitle("Follow via RSS URL").setView(box)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Follow") { _, _ ->
                val url = input.text.toString().trim()
                if (url.isNotEmpty()) followFeedUrl(url)
            }.inkShow(DialogPalette.Audio)
    }

    private fun startDownload(ep: PodcastEpisode) {
        if (!ep.downloadPermitted) {
            inkNotice("Publisher restricts offline caching for this episode (stream directly instead).", DialogPalette.Audio, long = true)
            return
        }
        if (downloadingId != null) {
            inkNotice("Wait for the current episode download to finish.", DialogPalette.Audio)
            return
        }
        downloadingId = ep.id
        downloadStatusText = "0%"
        activeDownloadBtn = null
        lastDownloadUiPostMs = 0L
        downloadCancel = AtomicBoolean(false)
        if (!nowPlayingExpanded) render()
        downloadWorker.submit {
            val res = runCatching {
                store.downloadEpisode(ep, downloadCancel) { done, total ->
                    val now = System.currentTimeMillis()
                    if (now - lastDownloadUiPostMs < 300L) return@downloadEpisode
                    val label = if (total > 0L) "${(done * 100L / total).toInt()}%" else "${done / (1024 * 1024)} MB"
                    if (label != downloadStatusText) {
                        downloadStatusText = label
                        lastDownloadUiPostMs = now
                        uiHandler.post {
                            if (!isDestroyed) activeDownloadBtn?.text = label
                        }
                    }
                }
            }
            uiHandler.post {
                if (isDestroyed) return@post
                downloadingId = null
                downloadStatusText = ""
                activeDownloadBtn = null
                res.fold(
                    onSuccess = {
                        inkNotice("Downloaded '${ep.title}' for offline listening", DialogPalette.Audio)
                        nowPlayingView.invalidateFlags()
                        if (nowPlayingExpanded) nowPlayingView.render(lastSnapshot) else render()
                    },
                    onFailure = { err ->
                        if (!downloadCancel.get()) inkNotice(err.message ?: "Download failed", DialogPalette.Audio, long = true)
                        if (!nowPlayingExpanded) render()
                    },
                )
            }
        }
    }

    private fun confirmDeleteDownload(ep: PodcastEpisode) {
        AlertDialog.Builder(this).setTitle("Remove offline copy?")
            .setMessage("Your playback progress stays saved. You can re-download later.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete file") { _, _ ->
                store.deleteDownload(ep.id)
                nowPlayingView.invalidateFlags()
                if (nowPlayingExpanded) nowPlayingView.render(lastSnapshot) else render()
            }.inkShow(DialogPalette.Audio)
    }

    private fun showEpisodeNotes(ep: PodcastEpisode) {
        val scroll = ScrollView(this).apply {
            setPadding(dp(20), dp(10), dp(20), dp(10))
            addView(text(ep.summary, 14f, AudioStyle.foreground).apply { setTextIsSelectable(true) })
        }
        AlertDialog.Builder(this).setTitle(ep.title).setView(scroll)
            .setNegativeButton("Close", null).inkShow(DialogPalette.Audio)
    }

    private fun showContextMenu(show: PodcastShow) {
        val intro = store.introSkipSeconds(show.feedUrl)
        val outro = store.outroSkipSeconds(show.feedUrl)
        val opts = buildList<Pair<String, () -> Unit>> {
            add("Refresh feed" to { openOrFetchShow(show.feedUrl, show.title, store.isFollowing(show.feedUrl), forceFetch = true) })
            add("Auto-skip intro · ${intro}s" to { chooseSkipSeconds(show, isIntro = true) })
            add("Auto-skip outro · ${outro}s" to { chooseSkipSeconds(show, isIntro = false) })
            if (show.websiteUrl.startsWith("http", true)) {
                add("Open publisher website" to {
                    runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(show.websiteUrl))) }
                })
            }
            if (store.isFollowing(show.feedUrl)) {
                add("Unfollow show" to {
                    store.unsubscribe(show.feedUrl)
                    shows = store.loadShows()
                    if (openedShow?.feedUrl == show.feedUrl) openedShow = null
                    render()
                })
            }
        }
        AlertDialog.Builder(this).setTitle(show.title)
            .setItems(opts.map { it.first }.toTypedArray()) { _, idx -> opts[idx].second() }
            .setNegativeButton("Close", null).inkShow(DialogPalette.Audio)
    }

    private fun chooseSkipSeconds(show: PodcastShow, isIntro: Boolean) {
        val choices = listOf(0, 15, 30, 45, 60, 90, 120, 180)
        val cur = if (isIntro) store.introSkipSeconds(show.feedUrl) else store.outroSkipSeconds(show.feedUrl)
        AlertDialog.Builder(this).setTitle(if (isIntro) "Auto-skip intro (${show.title})" else "Auto-skip outro (${show.title})")
            .setSingleChoiceItems(choices.map { if (it == 0) "Off" else "$it seconds" }.toTypedArray(), choices.indexOf(cur).coerceAtLeast(0)) { d, which ->
                if (isIntro) store.setIntroSkipSeconds(show.feedUrl, choices[which])
                else store.setOutroSkipSeconds(show.feedUrl, choices[which])
                d.dismiss()
                inkNotice("Saved per-show auto-skip", DialogPalette.Audio)
            }.setNegativeButton("Close", null).inkShow(DialogPalette.Audio)
    }

    private fun openOpmlDialog() {
        AlertDialog.Builder(this).setTitle("OPML subscriptions")
            .setItems(arrayOf("Import OPML file", "Export OPML file")) { _, idx ->
                if (idx == 0) pickOpmlImport() else pickOpmlExport()
            }.setNegativeButton("Close", null).inkShow(DialogPalette.Audio)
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
        if (shows.isEmpty()) {
            inkNotice("Follow at least one podcast before exporting OPML.", DialogPalette.Audio)
            return
        }
        startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "text/x-opml"
            putExtra(Intent.EXTRA_TITLE, "inkframe-podcasts.opml")
        }, REQ_EXPORT_OPML)
    }

    private fun chooseRetentionLimit() {
        val options = listOf(5, 10, 20, 35, 50)
        val cur = options.indexOf(store.downloadRetentionLimit).coerceAtLeast(2)
        AlertDialog.Builder(this).setTitle("Max downloaded episodes")
            .setSingleChoiceItems(options.map { "$it episodes" }.toTypedArray(), cur) { d, idx ->
                store.downloadRetentionLimit = options[idx]
                d.dismiss()
                render()
            }.setNegativeButton("Close", null).inkShow(DialogPalette.Audio)
    }

    @Deprecated("Uses platform document picker")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        if (requestCode == REQ_EXPORT_OPML) {
            val ok = runCatching {
                contentResolver.openOutputStream(uri, "wt")?.use { out ->
                    out.write(PodcastEngine.exportOpml(shows).toByteArray(Charsets.UTF_8))
                }
            }.isSuccess
            inkNotice(if (ok) "Exported ${shows.size} shows to OPML!" else "Couldn’t write OPML file.", DialogPalette.Audio)
        } else if (requestCode == REQ_IMPORT_OPML) {
            setStatus("Importing OPML subscriptions…")
            worker.submit {
                val res = runCatching {
                    val xml = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
                    val feeds = PodcastEngine.parseOpml(xml)
                    require(feeds.isNotEmpty()) { "No podcast RSS feeds found in that OPML file." }
                    var imported = 0
                    for ((fallbackTitle, url) in feeds.take(30)) {
                        val loaded = runCatching { PodcastEngine.fetchFeed(url) }.getOrElse {
                            PodcastShow(feedUrl = url, title = fallbackTitle)
                        }
                        store.saveShow(loaded)
                        imported++
                    }
                    imported
                }
                val updated = store.loadShows()
                uiHandler.post {
                    if (isDestroyed) return@post
                    setStatus(null)
                    shows = updated
                    render()
                    res.fold(
                        onSuccess = { n -> inkNotice("Imported $n podcast feeds from OPML!", DialogPalette.Audio, long = true) },
                        onFailure = { e -> inkNotice(e.message ?: "OPML import failed", DialogPalette.Audio, long = true) },
                    )
                }
            }
        }
    }

    private fun setStatus(msg: String?) {
        subtitleStatus.text = msg.orEmpty()
        subtitleStatus.visibility = if (msg.isNullOrBlank()) View.GONE else View.VISIBLE
    }

    private fun handleBackAction() {
        when {
            nowPlayingExpanded -> setNowPlayingVisible(false)
            openedShow != null -> { openedShow = null; render() }
            openedPlaylistId != null -> { openedPlaylistId = null; render() }
            else -> finish()
        }
    }

    @Deprecated("Legacy back handler")
    override fun onBackPressed() = handleBackAction()

    override fun onSaveInstanceState(outState: Bundle) {
        openedShow?.feedUrl?.let { outState.putString("selected_show", it) }
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        if (Build.VERSION.SDK_INT >= 33) {
            predictiveBackCallback?.let { runCatching { onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it) } }
        }
        PodcastPlaybackService.removeListener(serviceListener)
        downloadCancel.set(true)
        worker.shutdownNow()
        refreshWorker.shutdownNow()
        downloadWorker.shutdownNow()
        super.onDestroy()
    }

    override fun finish() {
        super.finish()
        MediaCategoryMotion.finishLegacy(this)
    }

    companion object {
        const val OPEN_EPISODE_ID = "dev.inkframe.extra.PODCAST_EPISODE_ID"
        const val RESUME_EPISODE = "dev.inkframe.extra.PODCAST_RESUME"
        const val ADD_FEED_URL = "dev.inkframe.extra.PODCAST_ADD_FEED"
        private const val REQ_IMPORT_OPML = 301
        private const val REQ_EXPORT_OPML = 302
        private const val EPISODES_PAGE_SIZE = 25
    }
}
