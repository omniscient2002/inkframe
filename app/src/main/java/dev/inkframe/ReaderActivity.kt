package dev.inkframe

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.view.MotionEvent
import java.time.LocalDate
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.text.TextUtils
import android.text.TextWatcher
import android.text.Editable
import android.widget.EditText
import android.view.animation.DecelerateInterpolator
import dev.inkframe.ReaderStyle.dp
import dev.inkframe.ReaderStyle.inkTrack
import dev.inkframe.ReaderStyle.pressable
import dev.inkframe.ReaderStyle.rippleForeground
import dev.inkframe.ReaderStyle.surface
import dev.inkframe.ReaderStyle.text
import android.widget.TextView
import java.io.File
import java.net.URI
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.Future

class ReaderActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            r.run()
        }, "InkframeReaderBg").apply { isDaemon = true }
    }
    private val prefs by lazy { getSharedPreferences("reader", MODE_PRIVATE) }
    private val shelf by lazy { LocalShelf(prefs) }
    private val journal by lazy { ActivityJournal(applicationContext) }
    private lateinit var activityView: JournalView
    private enum class Destination(val label: String, val icon: InkIcon) {
        Library("Library", InkIcon.BOOK),
        Community("Community", InkIcon.COMMUNITY),
        Activity("Activity", InkIcon.JOURNAL),
        Profile("Profile", InkIcon.PROFILE),
    }

    private var destination = Destination.Library
    private val journalVisible get() = destination == Destination.Activity
    private val profileVisible get() = destination == Destination.Profile
    private var communityView: CommunityView? = null
    private val communityAttachments = CommunityAttachmentSaver(this)
    private lateinit var profileView: ProfileView
    private var authGateView: AuthGateView? = null
    private var welcome: ScrollView? = null
    private var librarySearch: LibrarySearchView? = null
    private lateinit var destinationDivider: View
    private lateinit var destinationBar: LinearLayout
    private val readingClock = ReadingClock()
    private val journalHandler = Handler(Looper.getMainLooper())
    private var readingMillis = 0L
    private val readingTick = object : Runnable {
        override fun run() {
            if (!reading && epubReader == null) return
            readingMillis += readingClock.tick(SystemClock.elapsedRealtime())
            flushReading()
            journalHandler.postDelayed(this, 30_000)
        }
    }
    private val launcher by lazy { ComicLauncher(this) }
    private val iconWorker = Executors.newSingleThreadExecutor { r ->
        Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            r.run()
        }, "InkframeIconBg").apply { isDaemon = true }
    }
    private var iconBook: Comic? = null
    private var iconJob: Future<*>? = null
    private val shelfCovers by lazy { ShelfCovers(filesDir, cacheDir) }
    private var currentPageImage: Bitmap? = null
    private var activePreview: ShelfEntry? = null
    private var audioPlayer: LocalAudioPlayer? = null
    private lateinit var resumeCaption: TextView
    private lateinit var collection: LinearLayout
    private lateinit var shelfRows: LinearLayout
    private lateinit var search: EditText
    private lateinit var collectionTitle: TextView
    private lateinit var sortAction: TextView
    private lateinit var collectionsAction: TextView

    private enum class ShelfStatus(val label: String) {
        ALL("All statuses"), TO_FINISH("To finish"), FINISHED("Finished"), ABANDONED("Did not finish");

        fun includes(entry: JournalEntry?): Boolean = when (this) {
            ALL -> true
            TO_FINISH -> (entry?.finishedAt ?: 0L) == 0L && entry?.abandoned != true
            FINISHED -> (entry?.finishedAt ?: 0L) > 0L
            ABANDONED -> entry?.abandoned == true
        }
    }

    private var shelfJournal: Map<String, JournalEntry>? = null

    private enum class ShelfSort(val label: String) {
        RECENT("Recently opened"),
        ADDED("Recently added"),
        PROGRESS("Most progress"),
        SERIES("Grouped by series"),
        A_TO_Z("Title A–Z"),
        Z_TO_A("Title Z–A"),
    }

    private lateinit var root: FrameLayout
    private var stickyNotesFab: View? = null
    private lateinit var libraryWordmark: TextView
    private lateinit var libraryBrandMark: ImageView
    private lateinit var categoryBack: View
    private lateinit var librarySearchAction: View
    private lateinit var librarySearchIcon: ImageView
    private lateinit var librarySearchLabel: TextView
    private lateinit var libraryHome: LibraryHomeView
    private var homeLoad: java.util.concurrent.Future<*>? = null
    private var homeGeneration = 0
    private var journalGeneration = 0
    private lateinit var emptyTitle: TextView
    private lateinit var emptyDetail: TextView
    private lateinit var emptyImport: TextView
    private lateinit var importAction: View
    private lateinit var importActionIcon: ImageView
    private lateinit var importActionLabel: TextView
    private var librarySection = "home"
    private val audioShelf get() = librarySection == "audio"
    private val bookShelf get() = librarySection == "books"
    private var epubReader: EpubReaderView? = null
    private lateinit var artwork: PageView
    private lateinit var library: ScrollView
    private lateinit var libraryHost: LinearLayout
    private lateinit var miniPlayer: ShelfMiniPlayer
    private var started = false
    private lateinit var settings: ScrollView
    private lateinit var settingsContent: LinearLayout
    private var settingsVisible = false
    private var storageVisible = false
    private var privacyVisible = false
    private lateinit var emptyState: LinearLayout
    private lateinit var resumeCard: LinearLayout
    private lateinit var cover: ImageView
    private lateinit var resumeTitle: TextView
    private lateinit var resumeProgress: TextView
    private lateinit var audioShelfHeader: LinearLayout
    private lateinit var audioResumePlay: android.widget.ImageButton
    private lateinit var audioResumeProgress: android.widget.ProgressBar
    private val audiobookLengths = android.util.LruCache<String, Int>(64)
    private val audiobookLengthRequests = mutableSetOf<String>()
    private lateinit var topControls: LinearLayout
    private lateinit var bottomControls: LinearLayout
    private lateinit var pageNumber: TextView
    private lateinit var progress: SeekBar
    private var scrubbing = false
    private var reading = false
    private var guided = false
    private var rtl = false
    private lateinit var directionAction: TextView
    private var panels = emptyList<Panel>()
    private var panelIndex = -1
    private lateinit var mode: TextView
    private lateinit var previewAction: TextView
    private lateinit var editAction: TextView
    private var boundaryStarted = 0L
    private var boundaryCached = false
    private var previewing = false
    private var controlsVisible = false
    private lateinit var status: TextView
    private lateinit var label: TextView
    private lateinit var previous: View
    private lateinit var next: View
    private var comic: Comic? = null
    private var scrollReader: ComicScrollReader? = null
    private var spreadReader: ComicSpreadReader? = null
    private var displayed = 0
    private var requested = 0
    private var splitHalf = 0
    private var currentPageAutoCrop: PageCropRect? = null
    private val guidedTurns = ArrayDeque<Int>()
    private var guidedTurnScheduled = false
    private var generation = 0L
    private var active: Future<*>? = null
    private var pendingRestoreId: String? = null
    private var prefetch: Future<*>? = null
    private var prefetchGeneration = 0L
    private val recentPages = object : android.util.LruCache<Int, PreparedPage>(32 * 1024 * 1024) {
        override fun sizeOf(key: Int, value: PreparedPage) = value.image.allocationByteCount
    }

    private data class PreparedPage(
        val book: Comic, val guided: Boolean, val rtl: Boolean,
        val image: Bitmap, val panels: List<Panel>,
        val autoCrop: Boolean = false, val cropRect: PageCropRect? = null,
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        loadAppAppearance()
        super.onCreate(savedInstanceState)
        pendingRestoreId = savedInstanceState?.getString("pending_restore_id")
        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        librarySection = prefs.getString("library-section",
            if (prefs.getBoolean("audio_shelf", false)) "audio" else "home") ?: "home"
        artwork = PageView(this).apply {
            contentDescription = "Comic page. Activate to show reader controls."
            isFocusable = true
            isClickable = true
            navigate = { turn(if (rtl) -it else it) }
            toggleControls = { setControls(!controlsVisible) }
            visibility = View.GONE
        }
        root.addView(artwork, FrameLayout.LayoutParams(-1, -1))
        guided = prefs.getBoolean("guided", false)
        buildLibrary(root)
        buildReaderControls(root)
        buildSettings(root)
        activityView = JournalView(this, { count ->
            prefs.edit().putInt("journal-goal", count).apply()
            refreshJournal()
        }, ::openReadingLog).apply { visibility = View.GONE }
        libraryHost.addView(activityView, 0, LinearLayout.LayoutParams(-1, 0, 1f))
        profileView = ProfileView(this, prefs, shelfCovers, ::pickProfilePhoto, ::playProfileTrack, ::loadProfileTrackCover) { entry ->
            closeProfile()
            openShelfEntry(entry)
        }.apply {
            visibility = View.GONE
            restoreDraft(savedInstanceState)
        }
        libraryHost.addView(profileView, 0, LinearLayout.LayoutParams(-1, 0, 1f))
        communityAttachments.restore(savedInstanceState)
        if (AppEdition.showCommunity) {
            communityView = CommunityView(this, communityAttachments::chooseDestination).apply { visibility = View.GONE }
            libraryHost.addView(communityView, 0, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        refreshDestinationBar()
        status = text("", 15f).apply {
            gravity = Gravity.CENTER
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            background = surface(ReaderStyle.SURFACE, 14, ReaderStyle.RULE)
            setPadding(dp(22), dp(14), dp(22), dp(14))
        }
        root.addView(status, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER).apply {
            marginStart = dp(24)
            marginEnd = dp(24)
        })
        stickyNotesFab = StickyNotesAssistant.attachTo(
            activity = this,
            host = root,
            contextProvider = {
                when {
                    activePreview != null && librarySection != "home" -> activePreview!!.displayTitle
                    destination == Destination.Community -> "Community"
                    destination == Destination.Activity -> "Reading Activity"
                    else -> "Library"
                }
            },
            bottomOffsetDp = 104,
        )
        setContentView(root)
        if (Build.VERSION.SDK_INT >= 29) root.isForceDarkAllowed = false
        root.post { updateSystemAppearance() }
        updateButtons()
        showStatus(null)
        shelf.migrate()
        refreshShelf()
        if (AppEdition.showAuthGate && AuthSessionStore(this).load() == null) showAuthGate()
        if (AppEdition.showCloudSync) EreaderSync.syncAllOfflineShelfBooks(applicationContext)
        if (intent.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            handleSharedArticleIntent(intent)
        } else if (intent.action == AudioPlaybackService.OPEN_AUDIO) {
            openNotificationAudiobook(intent)
        } else if (savedInstanceState?.containsKey("library_query") == true) {
            openLibrarySearch(savedInstanceState.getString("library_query").orEmpty(), savedInstanceState.getString("library_search_filter"), focus = false)
        } else if (savedInstanceState?.getBoolean("community_visible") == true && AppEdition.showCommunity) {
            openDestination(Destination.Community)
        } else if (savedInstanceState?.getBoolean("journal_visible") == true) {
            openJournal()
        } else if (savedInstanceState?.getBoolean("profile_visible") == true) {
            openProfile()
        } else if (savedInstanceState?.getBoolean("settings_visible") == true) {
            openSettings()
            if (savedInstanceState.getBoolean("storage_visible")) openStorage()
            if (savedInstanceState.getBoolean("privacy_visible")) openPrivacy()
        } else if (!AppEdition.isPlayStore && intent.action != ComicLauncher.RESUME &&
            !prefs.getBoolean("welcome-seen", false) && shelf.entries().isEmpty()
        ) {
            showWelcome()
        } else if (intent.action == ComicLauncher.RESUME ||
            librarySection != "home" && savedInstanceState?.getBoolean("shelf_visible") != true
        ) {
            shelf.active()?.takeUnless { it.audiobook && intent.action != ComicLauncher.RESUME }?.let(::openShelfEntry)
            if (intent.action == ComicLauncher.RESUME) intent.action = null
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            handleSharedArticleIntent(intent)
            return
        }
        if (intent.action == AudioPlaybackService.OPEN_AUDIO) {
            openNotificationAudiobook(intent)
            return
        }
        if (intent.action == ComicLauncher.RESUME) {
            intent.action = null
            if (welcome != null) closeWelcome()
            if (librarySearch != null) closeLibrarySearch()
            if (settingsVisible) closeSettings()
            if (destination != Destination.Library) showShelfDestination()
            if (!reading) shelf.active()?.let(::openShelfEntry)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("shelf_visible", !reading && epubReader == null)
        librarySearch?.let { overlay ->
            outState.putString("library_query", overlay.query)
            outState.putString("library_search_filter", overlay.filter)
        }
        outState.putBoolean("settings_visible", settingsVisible)
        outState.putBoolean("storage_visible", storageVisible)
        outState.putBoolean("privacy_visible", privacyVisible)
        profileView.writeDraft(outState)
        outState.putBoolean("journal_visible", journalVisible)
        communityAttachments.save(outState)
        outState.putBoolean("community_visible", destination == Destination.Community)
        outState.putBoolean("profile_visible", profileVisible)
        outState.putString("pending_restore_id", pendingRestoreId)
        super.onSaveInstanceState(outState)
    }

    private fun buildLibrary(root: FrameLayout) {
        library = ScrollView(this).apply {
            setBackgroundColor(HomeStyle.background)
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            setOnScrollChangeListener { _, _, _, _, _ -> shelfCovers.loadVisible() }
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(24))
        }
        library.addView(column)
        libraryHost = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(HomeStyle.background)
        }
        libraryHost.addView(library, LinearLayout.LayoutParams(-1, 0, 1f))
        miniPlayer = ShelfMiniPlayer(this, shelfCovers,
            findEntry = { id -> shelf.entries().firstOrNull { it.id == id && it.audiobook } },
            openPlayer = ::openShelfEntry)
        libraryHost.addView(miniPlayer.view, LinearLayout.LayoutParams(-1, -2).apply {
            marginStart = dp(14)
            marginEnd = dp(14)
            bottomMargin = dp(8)
        })
        destinationDivider = View(this).apply { setBackgroundColor(Color.TRANSPARENT); visibility = View.GONE }
        libraryHost.addView(destinationDivider, LinearLayout.LayoutParams(-1, 0))
        destinationBar = LinearLayout(this).apply {
            setBaselineAligned(false)
            setPadding(dp(6), dp(5), dp(6), dp(5))
            elevation = dp(10).toFloat()
            clipToOutline = true
        }
        libraryHost.addView(destinationBar, LinearLayout.LayoutParams(-1, dp(60)).apply {
            marginStart = dp(20)
            marginEnd = dp(20)
            bottomMargin = dp(12)
            topMargin = dp(4)
        })
        root.addView(libraryHost, FrameLayout.LayoutParams(-1, -1))
        applyInsets(libraryHost, top = true, bottom = true)

        val header = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
        }
        categoryBack = ReaderIcon(this, ReaderIcon.Glyph.LIBRARY, "Back to library") { switchLibrary("home", animate = true) }
        header.addView(categoryBack, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(8) })
        libraryBrandMark = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            background = surface(HomeStyle.ink, 8)
            setImageDrawable(InkIconDrawable(InkIcon.BOOK, HomeStyle.background, dp(14)))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        header.addView(libraryBrandMark, LinearLayout.LayoutParams(dp(26), dp(26)).apply { marginEnd = dp(8) })
        libraryWordmark = text("Inkframe", 21f, HomeStyle.ink, face = ReaderStyle.activeHeadingFace).apply {
            letterSpacing = -.03f
        }
        header.addView(libraryWordmark, LinearLayout.LayoutParams(0, -2, 1f))
        librarySearchIcon = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(InkIconDrawable(InkIcon.SEARCH, HomeStyle.muted, dp(15)))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        librarySearchLabel = text("Search", 13f, HomeStyle.muted, "sans-serif-medium")
        librarySearchAction = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), 0, dp(14), 0)
            background = surface(HomeStyle.surface, 19, HomeStyle.rule)
            foreground = rippleForeground(19)
            clipToOutline = true
            isFocusable = true
            contentDescription = "Search library"
            addView(librarySearchIcon, LinearLayout.LayoutParams(dp(15), dp(15)))
            addView(librarySearchLabel, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6) })
            setOnClickListener { openLibrarySearch() }
        }
        header.addView(librarySearchAction, LinearLayout.LayoutParams(-2, dp(38)).apply { marginEnd = dp(8) })
        importActionIcon = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(InkIconDrawable(InkIcon.ADD, HomeStyle.onAccent, dp(14)))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        importActionLabel = text("Add", 13f, HomeStyle.onAccent, "sans-serif-medium")
        importAction = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), 0, dp(14), 0)
            background = pressable(HomeStyle.accent, 19)
            isFocusable = true
            contentDescription = "Import files"
            addView(importActionIcon, LinearLayout.LayoutParams(dp(14), dp(14)))
            addView(importActionLabel, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(5) })
            setOnClickListener { if (librarySection == "home") chooseImport() else pickComic() }
        }
        header.addView(importAction, LinearLayout.LayoutParams(-2, dp(38)))
        column.addView(header, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })

        libraryHome = LibraryHomeView(this, shelfCovers, ::openLibraryHit, ::openLibrarySection,
            ::loadHomeArtwork, ::chooseImport, ::openCrossMediaCollections, ::openSharedLibrary, ::openSettings,
            openAmbience = { AmbientSoundscapeEngine.showDialog(this, DialogPalette.Home) { refreshLibraryHome() } },
            openFocusStudio = { startActivity(Intent(this, FocusStudioActivity::class.java)) },
            openJournal = { openDestination(Destination.Activity) },
            openFlashcards = { startActivity(Intent(this, NotesHubActivity::class.java).putExtra(NotesHubActivity.EXTRA_TAB, "CARDS")) },
            openFreeLibrary = { openFreeLibrary("books") },
            openBookstore = { MediaCategoryMotion.open(this, Intent(this, BookstoreActivity::class.java)) },
            openSupport = { MediaCategoryMotion.open(this, Intent(this, SupportActivity::class.java)) },
        ).apply { visibility = View.GONE }
        column.addView(libraryHome, LinearLayout.LayoutParams(-1, -2, 1f))

        emptyState = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        column.addView(emptyState, LinearLayout.LayoutParams(-1, 0, 1f).apply {
            topMargin = dp(18)
            bottomMargin = dp(24)
        })
        emptyState.addView(ReaderIcon(this, ReaderIcon.Glyph.PANELS, null),
            LinearLayout.LayoutParams(dp(160), dp(160)))
        emptyTitle = text("Your comic shelf", 30f, face = "serif").apply {
            gravity = Gravity.CENTER
            isAccessibilityHeading = true
        }
        emptyState.addView(emptyTitle, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        emptyDetail = text("Import a comic or PDF.", 15f, ReaderStyle.MUTED).apply { gravity = Gravity.CENTER }
        emptyState.addView(emptyDetail, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        emptyImport = primaryAction("Import comic", ::pickComic)
        emptyState.addView(emptyImport, LinearLayout.LayoutParams(-2, dp(52)).apply { topMargin = dp(26) })

        audioShelfHeader = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        column.addView(audioShelfHeader)
        resumeCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(10), dp(12), dp(10))
            background = pressable(ReaderStyle.SURFACE, 7)
            isFocusable = true
            setOnClickListener { activePreview?.let(::openShelfEntry) }
            setOnLongClickListener { activePreview?.let(::shelfItemOptions) != null }
        }
        column.addView(resumeCard, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18) })
        cover = shelfCover()
        resumeCard.addView(cover, LinearLayout.LayoutParams(dp(60), dp(86)))
        val details = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        resumeCard.addView(details, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(14) })
        resumeCaption = text("Continue reading", 13f, ReaderStyle.ACCENT, "sans-serif-medium")
        details.addView(resumeCaption)
        resumeTitle = text("", 20f, face = "serif").apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        resumeProgress = text("", 13f, ReaderStyle.MUTED)
        details.addView(resumeTitle, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        details.addView(resumeProgress, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        audioResumeProgress = android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            visibility = View.GONE
        }
        details.addView(audioResumeProgress, LinearLayout.LayoutParams(-1, dp(4)).apply { topMargin = dp(8) })
        audioResumePlay = android.widget.ImageButton(this).apply {
            visibility = View.GONE
            contentDescription = "Continue audiobook"
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setImageResource(android.R.drawable.ic_media_play)
            setPadding(dp(11), dp(11), dp(11), dp(11))
            setOnClickListener { activePreview?.let(::openShelfEntry) }
        }
        resumeCard.addView(audioResumePlay, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginStart = dp(10) })
        collection = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(collection, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(20) })
        collectionTitle = text("Library", 26f, face = "serif").apply {
            isAccessibilityHeading = true
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val collectionHeader = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        collectionHeader.addView(collectionTitle, LinearLayout.LayoutParams(0, -2, 1f))
        sortAction = text("Sort", 14f, face = "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            setPadding(dp(12), 0, dp(12), 0)
            minWidth = dp(64)
            setOnClickListener { chooseShelfSort() }
        }
        collectionsAction = text("Collections", 14f, face = "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            setPadding(dp(10), 0, dp(10), 0)
            setOnClickListener { chooseCollection() }
        }
        collectionHeader.addView(collectionsAction, LinearLayout.LayoutParams(-2, dp(48)).apply { marginEnd = dp(6) })
        collectionHeader.addView(sortAction, LinearLayout.LayoutParams(-2, dp(48)))
        collection.addView(collectionHeader)
        search = EditText(this).apply {
            hint = "Search titles"
            contentDescription = "Search comic titles"
            setSingleLine()
            setTextColor(ReaderStyle.INK)
            setHintTextColor(ReaderStyle.MUTED)
            setTextSize(15f)
            setPadding(dp(14), 0, dp(14), 0)
            background = surface(ReaderStyle.SURFACE, 10, ReaderStyle.RULE)
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(value: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(value: CharSequence?, start: Int, before: Int, count: Int) {
                    refreshShelf()
                }
                override fun afterTextChanged(value: Editable?) = Unit
            })
        }
        collection.addView(search, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(12) })
        shelfRows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        collection.addView(shelfRows, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        library.isFocusableInTouchMode = true
        library.requestFocus()
    }

    internal fun showAuthGate() {
        val origin = runCatching { URI(getString(R.string.inkframe_community_origin)) }.getOrNull() ?: return
        authGateView?.let { root.removeView(it) }
        val gate = AuthGateView(this, origin) { session ->
            prefs.edit()
                .putString("profile-name", session.name)
                .putString("profile-handle", session.handle)
                .putString("profile-bio", session.bio)
                .apply()
            authGateView?.let { root.removeView(it) }
            authGateView = null
            if (profileVisible) profileView.render(shelf.entries())
        }
        authGateView = gate
        root.addView(gate, FrameLayout.LayoutParams(-1, -1))
    }

    private fun openLibrarySearch(query: String = "", filter: String? = null, focus: Boolean = true) {
        if (importing || librarySearch != null) return
        val overlay = LibrarySearchView(this, {
            loadSearchLibrary(applicationContext, shelf, prefs)
        }, shelfCovers, ::openSearchHit, ::closeLibrarySearch, shelfSearchKind(), ::runQuickCommand)
        librarySearch = overlay
        showLibrary(false)
        root.addView(overlay, FrameLayout.LayoutParams(-1, -1))
        applyInsets(overlay, top = true, bottom = true)
        overlay.start(query, filter, focus)
    }

    private fun runQuickCommand(cmd: QuickCommandId) {
        closeLibrarySearch()
        when (cmd) {
            QuickCommandId.FOCUS_STUDIO -> startActivity(Intent(this, FocusStudioActivity::class.java))
            QuickCommandId.DAILY_REVIEW -> startActivity(Intent(this, NotesHubActivity::class.java).putExtra(NotesHubActivity.EXTRA_TAB, "REVIEW"))
            QuickCommandId.FLASHCARDS -> startActivity(Intent(this, NotesHubActivity::class.java).putExtra(NotesHubActivity.EXTRA_TAB, "CARDS"))
            QuickCommandId.THEME_STUDIO -> ThemeStudio.showDialog(this) { recreate() }
            QuickCommandId.AMBIENCE -> AmbientSoundscapeEngine.showDialog(this, DialogPalette.Home) { refreshLibraryHome() }
            QuickCommandId.OPDS_CATALOG -> {
                val savedOpds = InkFrameAddons.load(this).firstOrNull { it.id == "kavita" }
                val url = savedOpds?.endpoint?.takeIf { it.startsWith("http", true) }
                    ?: "https://standardebooks.org/feeds/opds"
                val label = if (savedOpds?.endpoint?.isNotBlank() == true) savedOpds.name else "Standard Ebooks OPDS"
                OpdsCatalogBrowser.openDialog(this, url, label, InkFrameAddons.savedAuth(this, "kavita")) {
                    refreshAfterExternalImport()
                }
            }
            QuickCommandId.LIVE_RADIO -> startActivity(Intent(this, RadioLibraryActivity::class.java))
            QuickCommandId.WORKSPACE_BACKUP -> WorkspaceSnapshot.showExportDialog(this)
        }
    }

    private fun closeLibrarySearch() {
        val overlay = librarySearch ?: return
        dismissImportKeyboard()
        overlay.close()
        root.removeView(overlay)
        librarySearch = null
        showLibrary(true)
        refreshShelf()
    }

    private fun openSearchHit(hit: LibrarySearchHit) = openLibraryHit(hit, resume = false)

    private fun openLibraryHit(hit: LibrarySearchHit, resume: Boolean) {
        dismissImportKeyboard()
        when (hit.kind) {
            LibrarySearchKind.MUSIC -> {
                @Suppress("DEPRECATION")
                startActivityForResult(Intent(this, MusicLibraryActivity::class.java)
                    .putExtra(SEARCH_TRACK, hit.id).putExtra(RESUME_SEARCH_TRACK, resume), OPEN_SEARCH_TRACK)
            }
            LibrarySearchKind.VIDEO -> startActivity(Intent(this, VideoLibraryActivity::class.java)
                .putExtra(VideoLibraryActivity.SEARCH_VIDEO, hit.id))
            LibrarySearchKind.PODCAST -> startActivity(Intent(this, PodcastLibraryActivity::class.java)
                .putExtra(PodcastLibraryActivity.OPEN_EPISODE_ID, hit.id)
                .putExtra(PodcastLibraryActivity.RESUME_EPISODE, resume))
            LibrarySearchKind.RADIO -> startActivity(Intent(this, RadioLibraryActivity::class.java)
                .putExtra(RadioLibraryActivity.EXTRA_STATION_ID, hit.id))
            LibrarySearchKind.FEED -> startActivity(Intent(this, FeedReaderActivity::class.java)
                .putExtra(FeedReaderActivity.OPEN_ARTICLE_ID, hit.id))
            LibrarySearchKind.NOTES -> startActivity(Intent(this, NotesHubActivity::class.java))
            else -> {
                closeLibrarySearch()
                shelf.entries().firstOrNull { it.id == hit.id }?.let(::openShelfEntry)
                    ?: inkNotice("This title is no longer in your library.", DialogPalette.Ink)
            }
        }
    }

    private fun openSharedLibrary() = openSharedLibrary(downloads = false)

    private fun openCrossMediaCollections() {
        CrossMediaCollections.showDialog(
            activity = this,
            loadLibrary = { loadSearchLibrary(applicationContext, shelf, prefs) },
            openHit = { hit -> openLibraryHit(hit, resume = true) },
        )
    }

    internal fun refreshAfterExternalImport() {
        refreshShelf()
        if (journalVisible) refreshJournal()
    }

    private fun openSharedLibrary(downloads: Boolean) {
        @Suppress("DEPRECATION")
        startActivityForResult(Intent(this, SharedLibraryActivity::class.java)
            .putExtra(SharedLibraryActivity.OPEN_AUDIOBOOK_DOWNLOADS, downloads), OPEN_SHARED_LIBRARY)
    }

    private fun openFreeAudiobooks() {
        openFreeLibrary("audiobooks")
    }

    private fun openFreeLibrary(initialTab: String = "books") {
        @Suppress("DEPRECATION")
        startActivityForResult(
            Intent(this, FreeLibraryActivity::class.java)
                .putExtra(FreeLibraryActivity.EXTRA_INITIAL_TAB, initialTab),
            OPEN_FREE_LIBRARY,
        )
    }

    private fun openLibrarySection(kind: LibrarySearchKind) {
        when (kind) {
            LibrarySearchKind.COMIC -> switchLibrary("comics", animate = true)
            LibrarySearchKind.BOOK -> switchLibrary("books", animate = true)
            LibrarySearchKind.AUDIOBOOK -> switchLibrary("audio", animate = true)
            LibrarySearchKind.MUSIC -> MediaCategoryMotion.open(this, Intent(this, MusicLibraryActivity::class.java))
            LibrarySearchKind.VIDEO -> MediaCategoryMotion.open(this, Intent(this, VideoLibraryActivity::class.java))
            LibrarySearchKind.PODCAST -> MediaCategoryMotion.open(this, Intent(this, PodcastLibraryActivity::class.java))
            LibrarySearchKind.RADIO -> MediaCategoryMotion.open(this, Intent(this, RadioLibraryActivity::class.java))
            LibrarySearchKind.FEED -> MediaCategoryMotion.open(this, Intent(this, FeedReaderActivity::class.java))
            LibrarySearchKind.NOTES -> MediaCategoryMotion.open(this, Intent(this, NotesHubActivity::class.java))
            LibrarySearchKind.ALL -> switchLibrary("home", animate = true)
        }
    }

    private fun loadHomeArtwork(item: LibrarySearchHit, target: ImageView) {
        val source = item.artworkSource ?: return
        if (item.kind == LibrarySearchKind.PODCAST) {
            PodcastArtworkCache.bind(applicationContext, source.toString(), target)
            return
        }
        if (item.kind == LibrarySearchKind.MUSIC) {
            loadProfileTrackCover(source, target)
            return
        }
        if (item.kind != LibrarySearchKind.VIDEO) return
        iconWorker.submit {
            val image = decodeVideoThumbnail(applicationContext, source) ?: return@submit
            runOnUiThread {
                if (!isDestroyed && target.isAttachedToWindow) target.setImageBitmap(image)
                else image.recycle()
            }
        }
    }

    private fun refreshLibraryHome() {
        val generation = ++homeGeneration
        homeLoad?.cancel(true)
        homeLoad = worker.submit {
            val vaultItems = runCatching { KnowledgeVault.loadAll(applicationContext) }.getOrDefault(emptyList())
            val libraryItems = loadSearchLibrary(applicationContext, shelf, prefs, preloadedVault = vaultItems)
            val excluded = journal.entries().asSequence().filter { it.finishedAt > 0 || it.abandoned }.map { it.id }.toSet()
            val first = continueShelf(libraryItems, excluded).firstOrNull()
            val entry = first?.readingEntry
            val measured = if (entry != null && first.progressPercent == null && !Thread.currentThread().isInterrupted) {
                val file = File(filesDir, entry.id)
                runCatching {
                    when {
                        entry.audiobook -> if (file.extension == AudioAlbum.EXTENSION) AudioAlbum.read(file).timeline.duration
                            else AudioFormats.trackInfo(file).duration
                        entry.ebook -> EpubBook(file).chapterCount
                        else -> Comic(file, entry.title).pageCount
                    }
                }.getOrDefault(0)
            } else 0
            val items = if (measured > 0 && entry != null) {
                prefs.edit().putInt("extent:${entry.id}", measured).apply()
                val position = if (entry.audiobook) entry.audioPosition else entry.page + 1
                libraryItems.map {
                    if (it === first) it.copy(progressPercent = musicProgress(position.toLong(), measured.toLong(), 100))
                    else it
                }
            } else libraryItems
            val focusStore = FocusStatsStore(applicationContext)
            val persistedFocus = runCatching { focusStore.loadSession() }.getOrNull()
            val nowMs = System.currentTimeMillis()
            val reconciledFocus = persistedFocus?.let { FocusTimerEngine.reconcile(it.state, it.endAtMs, nowMs).first }
            val activeFocusLabel = if (reconciledFocus?.running == true && reconciledFocus.remainingMs > 0L) {
                reconciledFocus.phase.label
            } else ""
            val activeFocusEnd = if (activeFocusLabel.isNotBlank()) persistedFocus?.endAtMs ?: 0L else 0L
            val ribbon = HomeStatusRibbon(
                streakDays = runCatching { ActivityJournal.computeStreak(journal.activeDates(), LocalDate.now()).currentDays }.getOrDefault(0),
                dueCards = runCatching { FlashcardEngine.dueCards(vaultItems, FlashcardStore(applicationContext).loadAll()).size }.getOrDefault(0),
                unreadFeeds = runCatching { FeedStore(applicationContext).unreadCount() }.getOrDefault(0),
                todayFocusMinutes = runCatching { focusStore.load().todayMinutes }.getOrDefault(0),
                activeFocusPhaseLabel = activeFocusLabel,
                activeFocusEndAtMs = activeFocusEnd,
            )
            runOnUiThread {
                if (!isDestroyed && generation == homeGeneration && librarySection == "home") {
                    libraryHome.render(items, excluded, ribbon)
                }
            }
        }
    }

    private fun showWelcome() {
        val intro = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            setBackgroundColor(ReaderStyle.PAPER)
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(28), dp(24), dp(24))
        }
        intro.addView(content)
        content.addView(text("Inkframe", 48f, face = "serif").apply { isAccessibilityHeading = true })
        content.addView(View(this).apply { setBackgroundColor(ReaderStyle.ACCENT) },
            LinearLayout.LayoutParams(dp(72), dp(3)).apply { topMargin = dp(10) })
        content.addView(text("Your comics, books,\nand media library.", 30f, face = "serif"),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })
        content.addView(ImageView(this).apply {
            setImageResource(R.drawable.welcome_covers)
            scaleType = ImageView.ScaleType.FIT_CENTER
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(-1, dp(190), 1f).apply {
            topMargin = dp(16)
            bottomMargin = dp(16)
        })
        content.addView(View(this).apply { setBackgroundColor(ReaderStyle.RULE) },
            LinearLayout.LayoutParams(-1, dp(1)))
        content.addView(text("Start offline", 21f, ReaderStyle.DARK, "serif").apply {
            gravity = Gravity.CENTER
            background = pressable(ReaderStyle.ACCENT, 9)
            isFocusable = true
            setOnClickListener { closeWelcome() }
        }, LinearLayout.LayoutParams(-1, dp(54)).apply { topMargin = dp(16) })
        if (AppEdition.showCommunity) {
            content.addView(text("Join Community", 16f, ReaderStyle.ACCENT, "sans-serif-medium").apply {
                gravity = Gravity.CENTER
                background = surface(ReaderStyle.PAPER, 9, ReaderStyle.RULE)
                isFocusable = true
                setOnClickListener {
                    closeWelcome()
                    openDestination(Destination.Community)
                }
            }, LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(8) })
        }
        welcome = intro
        showLibrary(false)
        root.addView(intro, FrameLayout.LayoutParams(-1, -1))
        applyInsets(intro, top = true, bottom = true)
    }

    private fun closeWelcome() {
        welcome?.let(root::removeView)
        welcome = null
        prefs.edit().putBoolean("welcome-seen", true).apply()
        showLibrary(true)
        refreshShelf()
    }

    private fun showLibrary(show: Boolean) {
        libraryHost.visibility = if (show) View.VISIBLE else View.GONE
        stickyNotesFab?.visibility = if (show && !settingsVisible && welcome == null && librarySearch == null) View.VISIBLE else View.GONE
        if (show && started) miniPlayer.attach() else miniPlayer.detach()
    }

    private fun refreshDestinationBar() {
        destinationBar.removeAllViews()
        val dockBase = androidx.core.graphics.ColorUtils.blendARGB(
            HomeStyle.surface, HomeStyle.background, if (ReaderStyle.light) 0.12f else 0.18f,
        )
        val dockBg = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.RECTANGLE
            cornerRadius = dp(30).toFloat()
            setColor(androidx.core.graphics.ColorUtils.setAlphaComponent(dockBase, 245))
            setStroke(dp(1), HomeStyle.rule)
        }
        destinationBar.background = dockBg
        destinationDivider.visibility = View.GONE
        for (target in Destination.entries.filter { it != Destination.Community || AppEdition.showCommunity }) {
            val active = target == destination
            val color = if (active) HomeStyle.accent else HomeStyle.muted
            val activeFill = androidx.core.graphics.ColorUtils.blendARGB(
                HomeStyle.surface, HomeStyle.accent, if (ReaderStyle.light) 0.12f else 0.22f,
            )
            val control = text(target.label, 11f, color, "sans-serif-medium").apply {
                gravity = Gravity.CENTER
                compoundDrawablePadding = dp(3)
                setPadding(0, dp(5), 0, dp(4))
                val glyph = InkIconDrawable(target.icon, color, dp(19)).apply {
                    setBounds(0, 0, dp(19), dp(19))
                }
                setCompoundDrawables(null, glyph, null, null)
                background = if (active) pressable(activeFill, 24) else pressable(Color.TRANSPARENT, 24)
                isFocusable = true
                isSelected = active
                setOnClickListener {
                    if (target == Destination.Library && active && librarySection != "home") switchLibrary("home", animate = true)
                    else if (!active) openDestination(target)
                }
            }
            destinationBar.addView(control, LinearLayout.LayoutParams(0, -1, 1f).apply {
                marginStart = dp(3)
                marginEnd = dp(3)
            })
        }
    }

    private fun openDestination(target: Destination) {
        val resolved = if (target == Destination.Community && !AppEdition.showCommunity) Destination.Library else target
        if (resolved != Destination.Library) dismissImportKeyboard()
        destination = resolved
        destinationBar.visibility = if (resolved == Destination.Library && librarySection != "home") View.GONE else View.VISIBLE
        library.visibility = if (resolved == Destination.Library) View.VISIBLE else View.GONE
        communityView?.visibility = if (resolved == Destination.Community) View.VISIBLE else View.GONE
        if (resolved != Destination.Community) communityView?.suspendContent()
        activityView.visibility = if (resolved == Destination.Activity) View.VISIBLE else View.GONE
        profileView.visibility = if (resolved == Destination.Profile) View.VISIBLE else View.GONE
        libraryHost.setBackgroundColor(HomeStyle.background)
        refreshDestinationBar()
        when (resolved) {
            Destination.Library -> refreshShelf()
            Destination.Community -> communityView?.render()
            Destination.Activity -> refreshJournal()
            Destination.Profile -> profileView.render(shelf.entries())
        }
    }

    private fun showShelfDestination() = openDestination(Destination.Library)
    private fun openJournal() = openDestination(Destination.Activity)
    private fun openProfile() = openDestination(Destination.Profile)
    private fun closeProfile() = showShelfDestination()

    private fun refreshJournal() {
        val gen = ++journalGeneration
        val goal = prefs.getInt("journal-goal", 0)
        worker.submit {
            val today = LocalDate.now()
            val monday = today.minusDays((today.dayOfWeek.value - 1).toLong())
            val entries = shelf.entries()
            val history = journal.entries()
            val streak = ActivityJournal.computeStreak(journal.activeDates(), today)
            val recap = journal.monthlyRecap(today, history)
            val heatmapTotals = journal.dailyTotals(today.minusWeeks(16), today)
            val week = journal.week(monday)
            runOnUiThread {
                if (!isDestroyed && gen == journalGeneration && journalVisible) {
                    activityView.render(entries, history, week, goal, streak, recap, heatmapTotals)
                }
            }
        }
    }

    private fun openReadingLog(item: ShelfEntry) {
        val kind = ActivityJournal.kind(item.id, prefs.getBoolean("rtl:${item.id}", false))
        val entry = journal.entry(item.id, kind)
        showReadingLog(item, entry, onStatus = { status ->
            val prevFinishedAt = entry.finishedAt
            val prevAbandoned = entry.abandoned
            val date = if (status == 1) entry.finishedAt.takeIf { it > 0 } ?: System.currentTimeMillis() else 0
            journal.setProgressStatus(item.id, entry.kind, date, status == 2)
            shelfJournal = null
            if (journalVisible) refreshJournal()
            else if (libraryHost.visibility == View.VISIBLE) refreshShelf()
            if (status == 1 && prevFinishedAt == 0L) {
                AlertDialog.Builder(this)
                    .setTitle("Marked finished")
                    .setMessage("${item.displayTitle} was added to your completed titles.")
                    .setPositiveButton("Done", null)
                    .setNegativeButton("Undo") { _, _ ->
                        journal.setProgressStatus(item.id, entry.kind, prevFinishedAt, prevAbandoned)
                        shelfJournal = null
                        if (journalVisible) refreshJournal()
                        else if (libraryHost.visibility == View.VISIBLE) refreshShelf()
                        inkNotice("Completion undone", DialogPalette.Journal)
                    }
                    .inkShow(DialogPalette.Journal)
            }
        }, onRating = { rating ->
            journal.setRating(item.id, entry.kind, rating)
            if (journalVisible) refreshJournal()
        }, onKind = { selected ->
            journal.setKind(item.id, selected)
            if (journalVisible) refreshJournal()
        })
    }

    private fun beginReadingClock() {
        readingClock.interact(SystemClock.elapsedRealtime())
        journalHandler.removeCallbacks(readingTick)
        journalHandler.postDelayed(readingTick, 30_000)
    }

    private fun endReadingClock() {
        journalHandler.removeCallbacks(readingTick)
        readingMillis += readingClock.stop(SystemClock.elapsedRealtime())
        flushReading()
    }

    private fun flushReading() {
        val kind = if (epubReader != null) ActivityJournal.BOOK
            else comic?.let { ActivityJournal.kind(it.storageId, rtl) } ?: return
        val elapsed = readingMillis
        if (elapsed > 0) {
            readingMillis = 0L
            journal.addTime(kind, System.currentTimeMillis(), elapsed)
        }
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if ((reading || epubReader != null) && event.actionMasked == MotionEvent.ACTION_DOWN) {
            readingMillis += readingClock.interact(SystemClock.elapsedRealtime())
        }
        return super.dispatchTouchEvent(event)
    }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        val code = event.keyCode
        if ((code == android.view.KeyEvent.KEYCODE_VOLUME_DOWN || code == android.view.KeyEvent.KEYCODE_VOLUME_UP) &&
            prefs.getBoolean("volume-page-keys", false) && audioPlayer == null &&
            scrollReader == null && spreadReader == null && !settingsVisible && destination == Destination.Library
        ) {
            val dir = if (code == android.view.KeyEvent.KEYCODE_VOLUME_DOWN) 1 else -1
            val epub = epubReader
            if (epub != null) {
                if (event.action == android.view.KeyEvent.ACTION_DOWN) {
                    readingMillis += readingClock.interact(SystemClock.elapsedRealtime())
                    epub.handleVolumeKey(dir)
                }
                return true
            }
            if (reading && comic != null) {
                if (event.action == android.view.KeyEvent.ACTION_DOWN) {
                    readingMillis += readingClock.interact(SystemClock.elapsedRealtime())
                    turn(dir)
                }
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun buildSettings(root: FrameLayout) {
        settings = ScrollView(this).apply {
            visibility = View.GONE
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            setBackgroundColor(ReaderStyle.PAPER)
        }
        applyInsets(settings, top = true, bottom = true)
        settingsContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(28), dp(24), dp(28))
        }
        settings.addView(settingsContent)
        root.addView(settings, FrameLayout.LayoutParams(-1, -1))
    }

    private fun openSettings() {
        settingsVisible = true
        showLibrary(false)
        settings.visibility = View.VISIBLE
        populateSettings()
        updateSystemAppearance()
    }

    private fun closeSettings() {
        storageVisible = false
        privacyVisible = false
        settingsVisible = false
        settings.visibility = View.GONE
        showLibrary(true)
        refreshShelf()
    }

    private fun populateSettings() {
        settingsContent.removeAllViews()
        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(ReaderIcon(this, ReaderIcon.Glyph.LIBRARY, "Back to library", ::closeSettings),
            LinearLayout.LayoutParams(dp(48), dp(48)))
        header.addView(text("Settings", 37f, face = "serif").apply {
            isAccessibilityHeading = true
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(16) })
        settingsContent.addView(header)
        settingsContent.addView(View(this).apply { setBackgroundColor(ReaderStyle.RULE) },
            LinearLayout.LayoutParams(-1, dp(1)).apply { topMargin = dp(18) })

        settingsSection("Appearance")
        val currentTheme = prefs.getString("theme", "system")
        settingsRow("Theme default", "Use the light or dark canvas from the theme", currentTheme == "system") {
            changeTheme("system")
        }
        settingsRow("Light", "Use light surfaces", currentTheme == "light") { changeTheme("light") }
        settingsRow("Dark", "Use dark surfaces", currentTheme == "dark") { changeTheme("dark") }
        val oledOn = prefs.getBoolean(ThemeStudio.PREF_OLED_BLACK, false)
        settingsRow("True OLED Black", if (oledOn) "On · Pure #000000 canvas in dark mode" else "Off · Use theme dark canvas", oledOn) {
            prefs.edit().putBoolean(ThemeStudio.PREF_OLED_BLACK, !oledOn).apply()
            recreate()
        }
        val customSummary = buildList {
            ReaderStyle.customAccentRgb?.let { add("Accent ${ThemeStudio.formatHexRgb(it)}") }
            ReaderStyle.customHeadingFace?.let { face ->
                ThemeStudio.headingFaces.firstOrNull { it.first == face }?.second?.let(::add)
            }
            if (oledOn) add("OLED Black")
        }.joinToString(" · ").ifBlank { "Customize accent color, heading typography & OLED black" }
        settingsRow("Custom Theme Studio", customSummary, ReaderStyle.customAccentRgb != null || ReaderStyle.customHeadingFace != null) {
            ThemeStudio.showDialog(this) { recreate() }
        }

        settingsSection("Inkframe theme")
        for (preset in ColorPreset.entries) {
            settingsRow(preset.label, preset.description, ReaderStyle.preset == preset) {
                if (ReaderStyle.preset != preset) {
                    prefs.edit().putString(ColorPreset.preference, preset.name).putString("theme", "system").apply {
                        if (preset.hasDesignedTiles) {
                            remove(ThemeStudio.PREF_CUSTOM_ACCENT)
                            remove(ThemeStudio.PREF_HEADING_FACE)
                            if (preset.darkShell) putBoolean(ThemeStudio.PREF_OLED_BLACK, false)
                        }
                    }.apply()
                    recreate()
                }
            }.addView(presetSwatches(preset), 1)
        }

        settingsSection("Motion & ergonomics")
        val reduceMotion = ReaderStyle.reduceMotion
        settingsRow("Reduce motion", if (reduceMotion) "On · Instant reader transitions" else "Off · Follow Android animation settings", reduceMotion) {
            ReaderStyle.reduceMotion = !reduceMotion
            prefs.edit().putBoolean("reduce-motion", !reduceMotion).apply()
            populateSettings()
        }
        val volumeKeys = prefs.getBoolean("volume-page-keys", false)
        settingsRow("Volume keys turn pages",
            if (volumeKeys) "On · Volume Down = Next, Volume Up = Previous in Books & Comics"
            else "Off · Volume buttons adjust media volume",
            volumeKeys) {
            prefs.edit().putBoolean("volume-page-keys", !volumeKeys).apply()
            populateSettings()
        }

        settingsSection("Soundtrack & focus")
        val soundtrack = application as InkframeApplication
        settingsRow("App soundtrack", soundtrack.soundtrackName ?: "Choose music to play while Inkframe is open",
            soundtrack.soundtrackEnabled.takeIf { soundtrack.soundtrackName != null }, ::openSoundtrackSettings)
        val activeAmbience = AmbientSoundscapeEngine.activePresetLabel()
        settingsRow("Focus Studio (Pomodoro)", "Distraction-free reading timer, AMOLED Zen & ambient mixer", null) {
            startActivity(Intent(this, FocusStudioActivity::class.java))
        }
        settingsRow("Offline focus ambience", activeAmbience?.let { "Playing: $it · Tap to adjust" }
            ?: "Synthesized Soft Rain, Brown Noise, Fireplace & Ocean Waves",
            activeAmbience != null) {
            AmbientSoundscapeEngine.showDialog(this, DialogPalette.Home) { populateSettings() }
        }

        settingsSection("Library")
        settingsRow("Free Library", "Download free classic & modern books, comics, and audiobooks", null) {
            closeSettings()
            openFreeLibrary("books")
        }
        if (AppEdition.showBookstore) {
            settingsRow("Digital Bookstore", "Browse latest eBooks, comics & audiobooks", null) {
                closeSettings()
                MediaCategoryMotion.open(this, Intent(this, BookstoreActivity::class.java))
            }
        }
        settingsRow("Storage & backup", "Manage reading files, backups, and cached covers", null, ::openStorage)
        settingsRow("Privacy & safety", "View or clear your on-device profile", null, ::openPrivacy)
        if (AppEdition.showSupportPage) {
            settingsSection("Maintenance & support")
            settingsRow("Maintenance & support", "Help keep Inkframe offline, updated, and free for everyone", null) {
                closeSettings()
                MediaCategoryMotion.open(this, Intent(this, SupportActivity::class.java))
            }
        }

        settingsSection("Home screen")
        val dynamicIcon = prefs.getBoolean("comic_icon", true)
        settingsRow("Match current cover", "Change the Inkframe icon with your current book", dynamicIcon) {
            changeComicIcon(true)
        }
        settingsRow("Classic Inkframe", "Keep the original icon", !dynamicIcon) { changeComicIcon(false) }
        settingsRow("Pin current book", "Add its cover as a shortcut", null) {
            val pinned = runCatching { launcher.pin() }.getOrDefault(false)
            if (!pinned) inkNotice("Open a book first, or check whether your launcher supports pinned shortcuts.", shelfPalette(), long = true)
        }
    }

    private fun openSoundtrackSettings() {
        val soundtrack = application as InkframeApplication
        val track = soundtrack.soundtrackName
        val options = if (track == null) listOf("Choose track")
            else listOf(if (soundtrack.soundtrackEnabled) "Turn off" else "Turn on", "Choose another track", "Remove track")
        AlertDialog.Builder(this).setTitle("App soundtrack")
            .setItems(options.toTypedArray()) { _, selected ->
                when {
                    track == null || selected == 1 -> startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                        type = "audio/*"
                    }, PICK_SOUNDTRACK)
                    selected == 0 -> soundtrack.setSoundtrackEnabled(!soundtrack.soundtrackEnabled)
                    else -> soundtrack.removeSoundtrack()
                }
                populateSettings()
            }
            .setNegativeButton("Cancel", null)
            .inkShow(shelfPalette())
    }

    private fun openPrivacy() {
        privacyVisible = true
        settingsContent.removeAllViews()
        settings.scrollTo(0, 0)
        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(ReaderIcon(this, ReaderIcon.Glyph.LIBRARY, "Back to settings", ::closePrivacy),
            LinearLayout.LayoutParams(dp(48), dp(48)))
        header.addView(text("Privacy & safety", 31f, face = "serif").apply {
            isAccessibilityHeading = true
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(10) })
        settingsContent.addView(header)
        settingsSection("Your profile")
        settingsContent.addView(text("Private · On this device", 18f, ReaderStyle.ACCENT, "serif"))
        settingsContent.addView(text("Your photo, bio, and pinned titles are stored in Inkframe on this device.", 15f, ReaderStyle.MUTED),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6); bottomMargin = dp(10) })
        settingsRow(
            "View My Library",
            if (AppEdition.showCommunity) "Edit your name, handle, photo, and favorite titles"
            else "Edit your name, bio, photo, and favorite titles",
            null,
        ) {
            closeSettings()
            openProfile()
        }
        settingsRow("Clear local profile", "Remove your profile details, photo, and pinned favorites", null) {
            if (importing) return@settingsRow
            AlertDialog.Builder(this).setTitle("Clear local profile?")
                .setMessage("Your imported files, bookmarks, and reading progress stay in your library.")
                .setNegativeButton("Cancel", null).setPositiveButton("Clear profile") { _, _ ->
                    runCatching { profileView.clearLocalProfile() }.fold(
                        onSuccess = { inkNotice("Local profile cleared.", DialogPalette.Ink) },
                        onFailure = { inkNotice("Couldn’t clear the profile.", DialogPalette.Ink) },
                    )
                }.inkShow()
        }
        settingsRow("Privacy policy", "Read how Inkframe keeps all data private and on-device", null) {
            val url = AppEdition.privacyPolicyUrl
            if (url.startsWith("https://")) {
                val opened = runCatching {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    })
                }.isSuccess
                if (!opened) inkNotice("Couldn’t open a browser for the privacy policy.", DialogPalette.Ink)
            }
        }
        if (AppEdition.showCommunity) {
            settingsSection("Community")
            settingsRow("Open Community", "Manage your community account with its host", null) {
                closeSettings()
                openDestination(Destination.Community)
            }
        }
    }

    private fun closePrivacy() {
        privacyVisible = false
        populateSettings()
        settings.scrollTo(0, 0)
    }

    private fun playProfileTrack(id: String) {
        @Suppress("DEPRECATION")
        startActivityForResult(Intent(this, MusicLibraryActivity::class.java).putExtra(SEARCH_TRACK, id), OPEN_SEARCH_TRACK)
    }

    private fun loadProfileTrackCover(source: Uri, view: ImageView) {
        iconWorker.submit {
            val artwork = decodeMusicArtwork(applicationContext, source, 320) ?: return@submit
            runOnUiThread {
                if (!isDestroyed && view.isAttachedToWindow) view.setImageBitmap(artwork)
                else artwork.recycle()
            }
        }
    }

    private fun pickProfilePhoto() {
        if (importing) return
        @Suppress("DEPRECATION")
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
        }, PICK_PROFILE_PHOTO)
    }

    private fun updateProfilePhoto(uri: Uri) {
        importing = true
        showStatus("Preparing photo…")
        submit {
            ProfilePhoto.save(applicationContext, uri)
            publish {
                showStatus(null)
                if (profileVisible) profileView.render(shelf.entries())
            }
        }
    }

    private fun openStorage() {
        storageVisible = true
        settingsContent.removeAllViews()
        settings.scrollTo(0, 0)
        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(ReaderIcon(this, ReaderIcon.Glyph.LIBRARY, "Back to settings", ::closeStorage),
            LinearLayout.LayoutParams(dp(48), dp(48)))
        header.addView(text("Storage & backup", 31f, face = "serif").apply {
            isAccessibilityHeading = true
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(10) })
        settingsContent.addView(header)
        val sizes = text("Calculating library size…", 15f, ReaderStyle.MUTED)
        settingsContent.addView(sizes, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })
        val usage = android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progressTintList = android.content.res.ColorStateList.valueOf(ReaderStyle.ACCENT)
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(ReaderStyle.RULE)
            visibility = View.GONE
        }
        settingsContent.addView(usage, LinearLayout.LayoutParams(-1, dp(8)).apply { topMargin = dp(10) })
        settingsSection("Reading library")
        settingsRow("Export backup", "Comics, books, audiobooks, and their reading progress and bookmarks", null) {
            if (importing) return@settingsRow
            if (shelf.entries().none { File(filesDir, it.id).exists() }) {
                inkNotice("Import a reading title before making a backup.", DialogPalette.Ink)
                return@settingsRow
            }
            pickBackup(export = true)
        }
        settingsRow("Restore backup", "Add titles from an Inkframe backup", null) {
            if (importing) return@settingsRow
            AlertDialog.Builder(this).setTitle("Restore reading library")
                .setMessage("Imported titles with the same library ID keep their current files and progress.")
                .setNegativeButton("Cancel", null).setPositiveButton("Choose backup") { _, _ -> pickBackup(export = false) }
                .inkShow()
        }
        settingsSection("Workspace Brain Snapshot")
        settingsRow("Export Workspace Snapshot (.json)", "Feeds, podcasts, snips, quick notes, flashcards, collections & Theme Studio", null) {
            WorkspaceSnapshot.showExportDialog(this)
        }
        settingsRow("Restore Workspace Snapshot", "Merge an exported Inkframe snapshot without overwriting media files", null) {
            WorkspaceSnapshot.showRestoreDialog(this) { summary ->
                if (summary.themeChanged) recreate() else refreshAfterExternalImport()
            }
        }
        settingsSection("Cache")
        settingsRow("Clear cached covers", "Free cached cover storage. Covers load again as you browse.", null) {
            if (importing) return@settingsRow
            shelfCovers.clearDiskCache {
                if (storageVisible) openStorage()
                inkNotice("Cover cache cleared.", DialogPalette.Ink)
            }
        }
        val entries = shelf.entries()
        worker.submit {
            val media = entries.sumOf { entry -> File(filesDir, entry.id).walkTopDown()
                .maxDepth(1).filter(File::isFile).sumOf(File::length) }
            val cache = cacheDir.listFiles()?.filter { it.isFile && it.name.startsWith("cover-") && it.extension == "jpg" }
                ?.sumOf(File::length) ?: 0L
            val capacity = filesDir.totalSpace
            val available = filesDir.usableSpace
            runOnUiThread {
                if (!storageVisible || !sizes.isAttachedToWindow) return@runOnUiThread
                fun format(bytes: Long) = android.text.format.Formatter.formatShortFileSize(this, bytes)
                sizes.text = "Reading files: ${format(media)}\nCached covers: ${format(cache)}\nAvailable on device: ${format(available)}"
                if (capacity > 0) {
                    usage.progress = (((capacity - available).coerceAtLeast(0) * 100.0) / capacity)
                        .toInt().coerceIn(0, 100)
                    usage.contentDescription = "Device storage used: ${usage.progress}%"
                    usage.visibility = View.VISIBLE
                }
            }
        }
    }

    private fun closeStorage() {
        storageVisible = false
        populateSettings()
        settings.scrollTo(0, 0)
    }

    private fun pickBackup(export: Boolean) {
        val intent = Intent(if (export) Intent.ACTION_CREATE_DOCUMENT else Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = if (export) "application/zip" else "*/*"
            if (export) putExtra(Intent.EXTRA_TITLE, "Inkframe-library-${LocalDate.now()}.zip")
        }
        @Suppress("DEPRECATION")
        startActivityForResult(intent, if (export) SAVE_LIBRARY_BACKUP else LOAD_LIBRARY_BACKUP)
    }

    private fun transferBackup(uri: Uri, export: Boolean) {
        importing = true
        showStatus(if (export) "Exporting library…" else "Restoring library…")
        val entries = if (export) shelf.entries() else emptyList()
        submit {
            val message = if (export) {
                val count = try {
                    val output = contentResolver.openOutputStream(uri, "wt") ?: error("Could not open the backup destination.")
                    output.use { LibraryBackup.write(it, filesDir, entries, prefs) }
                } catch (failure: Exception) {
                    runCatching { android.provider.DocumentsContract.deleteDocument(contentResolver, uri) }
                    throw failure
                }
                "Backed up $count titles."
            } else {
                val input = contentResolver.openInputStream(uri) ?: error("Could not open this backup.")
                val restored = input.use { LibraryBackup.restore(it, filesDir, prefs) }
                "Restored ${restored.imported} titles · ${restored.existing} already in the library."
            }
            publish {
                showStatus(null)
                if (storageVisible) openStorage() else refreshShelf()
                inkNotice(message, DialogPalette.Ink, long = true)
            }
        }
    }

    private fun settingsSection(title: String) {
        settingsContent.addView(text(title, 25f, face = "serif").apply { isAccessibilityHeading = true },
            LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = dp(22)
                bottomMargin = dp(9)
            })
    }

    private fun settingsRow(title: String, detail: String, selected: Boolean?, click: () -> Unit): LinearLayout {
        val row = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(64)
            setPadding(dp(15), dp(8), dp(14), dp(8))
            background = pressable(if (selected == true) ReaderStyle.SURFACE else Color.TRANSPARENT, 10)
            isFocusable = true
            contentDescription = "$title. $detail" + if (selected == true) ". Selected" else ""
            setOnClickListener { click() }
        }
        val copy = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        copy.addView(text(title, 16f, face = "sans-serif-medium"))
        copy.addView(text(detail, 13f, ReaderStyle.MUTED))
        row.addView(copy, LinearLayout.LayoutParams(0, -2, 1f))
        if (selected != null) row.addView(text(if (selected) "✓" else "", 19f, ReaderStyle.ACCENT).apply {
            gravity = Gravity.CENTER
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(28), dp(32)))
        settingsContent.addView(row, LinearLayout.LayoutParams(-1, -2))
        return row
    }

    private fun presetSwatches(preset: ColorPreset) = LinearLayout(this).apply {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(7), dp(6), dp(7), dp(6))
        background = surface(preset.shell or (0xff shl 24), 12, ReaderStyle.RULE)
        val colors = buildList {
            add(preset.shellAccent or (0xff shl 24))
            preset.categoryColors.take(5).forEach { add(it or (0xff shl 24)) }
        }
        colors.forEachIndexed { idx, color ->
            val size = dp(if (idx == 0) 9 else 7)
            addView(View(this@ReaderActivity).apply {
                background = surface(color, 5)
            }, LinearLayout.LayoutParams(size, size).apply { if (idx > 0) marginStart = dp(3) })
        }
    }

    private fun changeTheme(value: String) {
        if (prefs.getString("theme", "system") == value) return
        prefs.edit().putString("theme", value).apply()
        recreate()
    }

    private fun chooseAppearance() {
        val values = arrayOf("system", "light", "dark")
        val options = arrayOf("Theme default", "Light", "Dark")
        val current = values.indexOf(prefs.getString("theme", "system")).coerceAtLeast(0)
        AlertDialog.Builder(this).setTitle("Appearance").setSingleChoiceItems(options, current) { dialog, index ->
            dialog.dismiss()
            changeTheme(values[index])
        }.setNegativeButton("Cancel", null).inkShow()
    }

    private fun changeComicIcon(enabled: Boolean) {
        if (prefs.getBoolean("comic_icon", true) == enabled) return
        prefs.edit().putBoolean("comic_icon", enabled).apply()
        populateSettings()
        iconBook = null
        iconJob?.cancel(true)
        if (!enabled) {
            runCatching { launcher.reset() }
            return
        }
        val entry = shelf.active() ?: return
        if (entry.audiobook) {
            updateAudioIcon(entry)
            return
        }
        val existing = comic?.takeIf { it.storageId == entry.id }
        if (existing != null) {
            updateComicIcon(existing)
        } else {
            iconJob = iconWorker.submit {
                val book = runCatching { Comic(File(filesDir, entry.id), entry.title) }.getOrNull()
                runOnUiThread {
                    if (!isDestroyed && book != null && shelf.active()?.id == entry.id &&
                        prefs.getBoolean("comic_icon", true)) updateComicIcon(book)
                }
            }
        }
    }

    private fun updateComicIcon(book: Comic) {
        if (!prefs.getBoolean("comic_icon", true) || iconBook === book) return
        iconBook = book
        iconJob?.cancel(true)
        iconJob = iconWorker.submit {
            val cover = runCatching { book.decode(0, 128, software = true) }.getOrNull() ?: return@submit
            runOnUiThread {
                if (!isDestroyed && iconBook === book && prefs.getBoolean("comic_icon", true)) {
                    runCatching { launcher.update(cover, book.title) }.onFailure {
                        Log.w("InkframeLauncher", "Could not update the launcher artwork", it)
                    }
                }
                cover.recycle()
            }
        }
    }

    private fun openPageNavigator() {
        val book = comic ?: return
        val current = displayed + 1
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), 0)
        }
        body.addView(text("Page $current of ${book.pageCount}", 15f))
        val input = EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_GO
            isSingleLine = true
            hint = "Page number"
            contentDescription = "Page number"
            setText(current.toString())
            selectAll()
        }
        body.addView(input, LinearLayout.LayoutParams(-1, dp(56)))
        val shortcuts = LinearLayout(this)
        body.addView(shortcuts)
        val dialog = AlertDialog.Builder(this).setTitle("Go to page").setView(body)
            .setNegativeButton("Cancel", null)
            .setNeutralButton("Options") { _, _ -> readerOptions() }
            .setPositiveButton("Go", null).inkShow()
        fun go(page: Int) {
            dialog.dismiss()
            if (comic === book) jumpToPage(page)
        }
        fun shortcut(title: String, action: () -> Unit) {
            val button = android.widget.Button(this).apply {
                text = title
                isAllCaps = false
                setTextColor(ReaderStyle.ACCENT)
                background = pressable(ReaderStyle.SURFACE, 8)
                setOnClickListener { action() }
            }
            shortcuts.addView(button, LinearLayout.LayoutParams(0, dp(48), 1f))
        }
        shortcut("First") { go(0) }
        shortcut("Grid") {
            dialog.dismiss()
            openPageThumbnailGrid(book)
        }
        if (book.contents.isNotEmpty()) shortcut("Contents") {
            dialog.dismiss()
            val sections = book.contents
            val labels = sections.map { "${it.title}  ·  Page ${it.page + 1}" }.toTypedArray()
            AlertDialog.Builder(this).setTitle("Contents").setItems(labels) { _, index ->
                if (comic === book) jumpToPage(sections[index].page)
            }.setNegativeButton("Back") { _, _ -> openPageNavigator() }.inkShow()
        }
        shortcut("Last") { go(book.pageCount - 1) }
        fun submitPage() {
            val page = input.text.toString().toIntOrNull()
            if (page == null || page !in 1..book.pageCount) {
                input.error = "Enter a page from 1 to ${book.pageCount}"
                return
            }
            go(page - 1)
        }
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { submitPage() }
        input.setOnEditorActionListener { _, action, _ ->
            if (action != android.view.inputmethod.EditorInfo.IME_ACTION_GO) return@setOnEditorActionListener false
            submitPage()
            true
        }
    }

    private fun readerOptions() {
        val book = comic ?: return
        val key = "bookmarks:${book.storageId}"
        val anchors = prefs.getStringSet(key, emptySet()).orEmpty()
        val current = "$displayed:$panelIndex"
        val ambienceLabel = AmbientSoundscapeEngine.activePresetLabel()?.let { "Focus ambience · $it" } ?: "Focus ambience"
        val autoCropOn = prefs.getBoolean("comic-autocrop:${book.storageId}", false)
        val splitWideOn = prefs.getBoolean("comic-split-wide:${book.storageId}", false)
        val options = arrayOf(
            if (current in anchors) "Remove bookmark" else "Bookmark this spot",
            "Bookmarks",
            "Page thumbnail grid",
            if (autoCropOn) "Auto-crop white margins · On" else "Auto-crop white margins · Off",
            if (splitWideOn) "Split wide spreads · On" else "Split wide spreads · Off",
            "Color & ink filter",
            ambienceLabel,
            "Screen brightness",
            "Appearance",
            "Reading log",
            "Vertical scrolling",
            "Two-page view",
        )
        AlertDialog.Builder(this).setTitle("Reading options").setItems(options) { _, index ->
            when (index) {
                0 -> {
                    val marked = current !in anchors
                    prefs.edit().putStringSet(key, if (marked) anchors + current else anchors - current).apply()
                    inkNotice(if (marked) "Bookmark saved" else "Bookmark removed", shelfPalette())
                }
                1 -> openBookmarks(book) { page, panel ->
                    guidedTurns.clear()
                    val useGuided = guided
                    submit { openDecoded(book, page, useGuided, initialPanel = panel) }
                }
                2 -> openPageThumbnailGrid(book)
                3 -> {
                    val next = !autoCropOn
                    prefs.edit().putBoolean("comic-autocrop:${book.storageId}", next).apply()
                    dropPrefetch()
                    val useGuided = guided
                    val page = displayed
                    val panel = panelIndex.coerceAtLeast(0)
                    submit { openDecoded(book, page, useGuided, initialPanel = panel) }
                    inkNotice(if (next) "Auto-crop white margins enabled" else "Auto-crop white margins off", DialogPalette.Ink)
                }
                4 -> {
                    val next = !splitWideOn
                    prefs.edit().putBoolean("comic-split-wide:${book.storageId}", next).apply()
                    splitHalf = 0
                    currentPageImage?.let { img ->
                        artwork.setAutoCrop(resolvePageViewport(book, img, currentPageAutoCrop))
                    }
                    inkNotice(if (next) "Auto-split wide spreads enabled (${if (rtl) "RTL" else "LTR"})" else "Auto-split wide spreads off", DialogPalette.Ink)
                }
                5 -> openComicFilterDialog(book)
                6 -> AmbientSoundscapeEngine.showDialog(this, DialogPalette.Ink)
                7 -> brightnessDialog()
                8 -> chooseAppearance()
                9 -> shelf.entries().firstOrNull { it.id == book.storageId }?.let(::openReadingLog)
                10 -> openScrollReader(book)
                11 -> openSpreadReader(book)
            }
        }.inkShow()
    }

    private fun resolvePageViewport(book: Comic, image: Bitmap, autoCropRect: PageCropRect?): PageCropRect? {
        val splitActive = !guided && prefs.getBoolean("comic-split-wide:${book.storageId}", false) &&
            ComicPageTools.isWideSpread(image.width, image.height)
        return if (splitActive) ComicPageTools.splitWideSpreadRect(splitHalf == 1, rtl) else autoCropRect
    }

    private fun openPageThumbnailGrid(book: Comic) {
        val anchors = prefs.getStringSet("bookmarks:${book.storageId}", emptySet()).orEmpty()
        val bookmarkedPages = anchors.mapNotNull { it.substringBefore(':').toIntOrNull() }.toSet()
        ComicPageTools.showThumbnailGrid(this, book, displayed, bookmarkedPages) { targetPage ->
            if (comic === book) jumpToPage(targetPage)
        }
    }

    private fun savedComicFilter(storageId: String): Pair<ComicFilterPreset, Int> {
        val presetName = prefs.getString("comic-filter:$storageId", null)
        val preset = ComicFilterPreset.entries.firstOrNull { it.name == presetName } ?: ComicFilterPreset.ORIGINAL
        val dim = prefs.getInt("comic-dim:$storageId", 0).coerceIn(0, 70)
        return preset to dim
    }

    private fun applySavedComicFilter(storageId: String) {
        val (preset, dim) = savedComicFilter(storageId)
        artwork.applyColorFilter(preset, dim)
    }

    private fun openComicFilterDialog(book: Comic) {
        val (initialPreset, initialDim) = savedComicFilter(book.storageId)
        var chosen = initialPreset
        var dim = initialDim
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(6))
        }
        val presetButtons = mutableMapOf<ComicFilterPreset, TextView>()
        fun refreshButtons() {
            presetButtons.forEach { (preset, btn) ->
                val active = preset == chosen
                btn.text = if (active) "✓ ${preset.label} — ${preset.subtitle}" else "${preset.label} — ${preset.subtitle}"
                btn.setTextColor(if (active) ReaderStyle.ACCENT else ReaderStyle.INK)
                btn.background = pressable(if (active) ReaderStyle.SURFACE else Color.TRANSPARENT, 10)
            }
        }
        ComicFilterPreset.entries.forEach { preset ->
            val btn = text("", 14f, ReaderStyle.INK, "sans-serif-medium").apply {
                setPadding(dp(12), dp(10), dp(12), dp(10))
                setOnClickListener {
                    chosen = preset
                    artwork.applyColorFilter(chosen, dim)
                    refreshButtons()
                }
            }
            presetButtons[preset] = btn
            body.addView(btn, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(4) })
        }
        refreshButtons()
        val dimLabel = text("Night dim: $dim%", 13f, ReaderStyle.MUTED)
        val dimBar = SeekBar(this).apply {
            inkTrack()
            max = 70
            progress = dim
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, value: Int, fromUser: Boolean) {
                    if (fromUser) {
                        dim = value
                        dimLabel.text = "Night dim: $dim%"
                        artwork.applyColorFilter(chosen, dim)
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) = Unit
                override fun onStopTrackingTouch(sb: SeekBar?) = Unit
            })
        }
        body.addView(dimLabel, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        body.addView(dimBar, LinearLayout.LayoutParams(-1, dp(44)))

        AlertDialog.Builder(this).setTitle("Color & ink filter").setView(body)
            .setNeutralButton("Reset") { _, _ ->
                prefs.edit().remove("comic-filter:${book.storageId}").remove("comic-dim:${book.storageId}").apply()
                artwork.applyColorFilter(ComicFilterPreset.ORIGINAL, 0)
            }
            .setNegativeButton("Cancel") { _, _ -> artwork.applyColorFilter(initialPreset, initialDim) }
            .setPositiveButton("Save") { _, _ ->
                prefs.edit()
                    .putString("comic-filter:${book.storageId}", chosen.name)
                    .putInt("comic-dim:${book.storageId}", dim)
                    .apply()
                artwork.applyColorFilter(chosen, dim)
                inkNotice("${chosen.label} filter applied", DialogPalette.Ink)
            }
            .setOnCancelListener { artwork.applyColorFilter(initialPreset, initialDim) }
            .inkShow()
    }

    private fun openBookmarks(book: Comic, currentPage: Int? = null, jump: (Int, Int) -> Unit) {
        val key = "bookmarks:${book.storageId}"
        val anchors = prefs.getStringSet(key, emptySet()).orEmpty()
        val valid = anchors.mapNotNull { anchor ->
            val page = anchor.substringBefore(':').toIntOrNull() ?: return@mapNotNull null
            val panel = anchor.substringAfter(':').toIntOrNull() ?: return@mapNotNull null
            if (page !in 0 until book.pageCount) null else Triple(anchor, page, panel)
        }.sortedWith(compareBy({ it.second }, { it.third }))
        val dialog = AlertDialog.Builder(this).setTitle("Bookmarks").setNegativeButton("Close", null)
        if (currentPage != null) {
            val anchor = "$currentPage:-1"
            if (anchor !in anchors) {
                dialog.setPositiveButton("Bookmark page ${currentPage + 1}") { _, _ ->
                    val current = prefs.getStringSet(key, emptySet()).orEmpty()
                    prefs.edit().putStringSet(key, current + anchor).apply()
                    openBookmarks(book, currentPage, jump)
                }
            }
        }
        if (valid.isEmpty()) {
            dialog.setMessage("No bookmarks in this comic yet.")
        } else {
            val labels = valid.map { (_, page, panel) ->
                "Page ${page + 1}" + if (panel >= 0) " · Panel ${panel + 1}" else ""
            }.toTypedArray()
            dialog.setItems(labels) { _, index ->
                val (anchor, page, panel) = valid[index]
                AlertDialog.Builder(this).setTitle(labels[index])
                    .setPositiveButton(if (currentPage != null) "Jump to page" else "Jump here") { _, _ ->
                        jump(page, panel)
                    }
                    .setNegativeButton("Back") { _, _ -> openBookmarks(book, currentPage, jump) }
                    .setNeutralButton("Remove") { _, _ ->
                        val current = prefs.getStringSet(key, emptySet()).orEmpty()
                        prefs.edit().putStringSet(key, current - anchor).apply()
                        openBookmarks(book, currentPage, jump)
                    }
                    .inkShow()
            }
        }
        dialog.inkShow()
    }

    private fun brightnessDialog() {
        val previous = prefs.getInt("brightness", -1)
        val slider = SeekBar(this).apply {
            inkTrack()
            setPadding(dp(24), dp(14), dp(24), dp(14))
            max = 95
            progress = (if (previous < 0) 55 else previous - 5).coerceIn(0, 95)
            contentDescription = "Reader brightness"
        }
        slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(view: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) applyBrightness(progress + 5)
            }
            override fun onStartTrackingTouch(view: SeekBar?) = Unit
            override fun onStopTrackingTouch(view: SeekBar?) = Unit
        })
        AlertDialog.Builder(this).setTitle("Screen brightness").setView(slider)
            .setNeutralButton("Use system") { _, _ ->
                prefs.edit().remove("brightness").apply()
                applyBrightness(-1)
            }.setPositiveButton("Save") { _, _ ->
                val value = slider.progress + 5
                prefs.edit().putInt("brightness", value).apply()
                applyBrightness(value)
            }.setNegativeButton("Cancel") { _, _ -> applyBrightness(previous) }
            .setOnCancelListener { applyBrightness(previous) }.inkShow()
    }

    private fun applyBrightness(percent: Int) {
        window.attributes = window.attributes.apply {
            screenBrightness = if (percent < 0) -1f else percent / 100f
        }
    }

    private fun updateSystemAppearance() {
        val light = ReaderStyle.light && (!reading || controlsVisible)
        if (Build.VERSION.SDK_INT >= 30) {
            val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(if (light) mask else 0, mask)
        } else if (!reading || controlsVisible) {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = if (light) View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or
                View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else 0
        }
    }

    private fun shelfCover() = ImageView(this).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
        background = surface(ReaderStyle.PAPER, 6)
        clipToOutline = true
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private fun shelfSearchKind(): LibrarySearchKind? = when (librarySection) {
        "comics" -> LibrarySearchKind.COMIC
        "books" -> LibrarySearchKind.BOOK
        "audio" -> LibrarySearchKind.AUDIOBOOK
        else -> null
    }

    private fun switchLibrary(section: String, animate: Boolean = false) {
        if (librarySection == section) return
        librarySection = section
        prefs.edit().putString("library-section", section).apply()
        search.text?.clear()
        search.clearFocus()
        refreshShelf()
        library.scrollTo(0, 0)
        if (animate) MediaCategoryMotion.show(library)
    }

    private fun shelfProgress(entry: ShelfEntry): String = when {
        entry.audiobook -> if (entry.audioPosition == 0) "Not started" else AudioFormats.clock(entry.audioPosition)
        entry.ebook -> "Chapter ${entry.page + 1}"
        else -> "Page ${entry.page + 1}"
    }

    private fun listShelfRows(entries: List<ShelfEntry>, fill: Int, ink: Int, muted: Int, accent: Int) {
        entries.forEach { entry ->
            val row = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), dp(8), dp(12), dp(8))
                background = pressable(fill, 10)
                isFocusable = true
                setOnClickListener { openShelfEntry(entry) }
                setOnLongClickListener { shelfItemOptions(entry); true }
            }
            val art = shelfCover()
            val artWidth = if (entry.audiobook) 57 else 42
            row.addView(art, LinearLayout.LayoutParams(dp(artWidth), dp(57)))
            shelfCovers.bind(entry, art)
            val copy = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            copy.addView(text(entry.displayTitle, 16f, ink, if (entry.ebook) "serif" else "sans-serif-medium").apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            })
            copy.addView(text(shelfProgress(entry), 13f, muted))
            row.addView(copy, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(13) })
            row.addView(text("›", 24f, accent).apply {
                gravity = Gravity.CENTER
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(30), -2))
            shelfRows.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }
    }

    private fun shelfPalette(): DialogPalette =
        if (audioShelf) DialogPalette.Audio else if (bookShelf) DialogPalette.Book else DialogPalette.Ink

    private fun activeCollection(): String? = prefs.getString("collection-filter:$librarySection", null)

    private fun chooseCollection() {
        val section = librarySection
        val names = shelf.collections(section)
        val active = activeCollection()
        val options = listOf("All titles") + names
        val dialog = AlertDialog.Builder(this).setTitle("Collections")
            .setSingleChoiceItems(options.toTypedArray(), names.indexOf(active) + 1) { picker, choice ->
                prefs.edit().putString("collection-filter:$section", names.getOrNull(choice - 1)).apply()
                picker.dismiss()
                refreshShelf()
            }.setPositiveButton("New collection") { _, _ -> nameCollection(section) }
            .setNegativeButton("Close", null)
        if (active != null) dialog.setNeutralButton("Manage") { _, _ -> manageCollection(section, active) }
        dialog.inkShow(shelfPalette())
    }

    private fun manageCollection(section: String, name: String) {
        AlertDialog.Builder(this).setTitle(name)
            .setItems(arrayOf("Choose titles", "Rename collection", "Delete collection")) { _, index ->
                when (index) {
                    0 -> chooseCollectionTitles(section, name)
                    1 -> nameCollection(section, previousName = name)
                    2 -> AlertDialog.Builder(this).setTitle("Delete $name?")
                        .setMessage("Its titles stay in your library.")
                        .setPositiveButton("Delete") { _, _ ->
                            shelf.deleteCollection(section, name)
                            refreshShelf()
                        }.setNegativeButton("Cancel", null).inkShow(shelfPalette())
                }
            }.setNegativeButton("Close", null).inkShow(shelfPalette())
    }

    private fun chooseCollectionTitles(section: String, name: String) {
        val titles = shelf.entries()
            .filter { it.audiobook == (section == "audio") && it.ebook == (section == "books") }
            .map { it.id to it.displayTitle }
            .sortedWith { a, b -> Comic.pageOrder.compare(a.second, b.second) }
        var results = titles
        val selected = shelf.collectionMembers(section, name).toMutableSet()
        val chosenTitle = text("", 13f)
        fun updateCount() { chosenTitle.text = "${selected.size} selected" }
        updateCount()
        val rows = object : android.widget.BaseAdapter() {
            override fun getCount() = results.size
            override fun getItem(position: Int) = results[position]
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(position: Int, recycled: View?, parent: android.view.ViewGroup): View {
                val (id, label) = getItem(position)
                return ((recycled as? android.widget.CheckedTextView)
                    ?: layoutInflater.inflate(android.R.layout.simple_list_item_multiple_choice, parent, false)
                        as android.widget.CheckedTextView).apply {
                    val ink = if (audioShelf) AudioStyle.foreground else if (bookShelf) BookStyle.ink else ReaderStyle.INK
                    text = label
                    setTextColor(ink)
                    checkMarkTintList = android.content.res.ColorStateList.valueOf(ink)
                    isChecked = id in selected
                }
            }
        }
        val list = android.widget.ListView(this).apply {
            adapter = rows
            setOnItemClickListener { _, _, position, _ ->
                val id = results[position].first
                if (!selected.add(id)) selected.remove(id)
                updateCount()
                rows.notifyDataSetChanged()
            }
        }
        val query = EditText(this).apply {
            hint = "Search titles"
            contentDescription = "Search collection titles"
            isSingleLine = true
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(value: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun afterTextChanged(value: Editable?) = Unit
                override fun onTextChanged(value: CharSequence?, start: Int, before: Int, count: Int) {
                    val matchesTitle = ShelfSearch.query(value?.toString().orEmpty())
                    results = titles.filter { matchesTitle(it.second) }
                    rows.notifyDataSetChanged()
                }
            })
        }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(6), dp(20), 0)
            addView(query, LinearLayout.LayoutParams(-1, dp(48)))
            addView(chosenTitle, LinearLayout.LayoutParams(-1, -2))
            addView(list, LinearLayout.LayoutParams(-1, dp(minOf(360, resources.configuration.screenHeightDp / 3))))
        }
        AlertDialog.Builder(this).setTitle("Choose titles").setView(body)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                shelf.saveCollectionMembers(section, name, selected)
                refreshShelf()
            }.inkShow(shelfPalette())
    }

    private fun shelfItemOptions(entry: ShelfEntry) {
        val annotations = if (entry.ebook) BookAnnotations.decodeJson(prefs.getString("epub-annotations:${entry.id}", null)) else emptyList()
        val actions = mutableListOf<Pair<String, () -> Unit>>(
            "Edit collections" to { editCollectionMembership(entry) },
            "Reading log" to { openReadingLog(entry) },
        )
        if (AppEdition.showCloudSync && !entry.audiobook) {
            actions.add(0, "Send to Kobo & eReaders" to { EreaderSync.sendSingleShelfBook(this, entry) })
        }
        if (annotations.isNotEmpty()) {
            actions += "Export highlights (${annotations.size})" to {
                val md = BookAnnotations.toMarkdown(entry.displayTitle, annotations)
                val share = Intent(Intent.ACTION_SEND).apply {
                    type = "text/markdown"
                    putExtra(Intent.EXTRA_SUBJECT, "${entry.displayTitle} — Reading Notes")
                    putExtra(Intent.EXTRA_TEXT, md)
                }
                startActivity(Intent.createChooser(share, "Export highlights"))
            }
        }
        actions += "Rename title" to { renameShelfTitle(entry) }
        actions += "Remove from library" to { confirmDeleteShelfItem(entry) }
        AlertDialog.Builder(this).setTitle(entry.displayTitle)
            .setItems(actions.map { it.first }.toTypedArray()) { _, choice -> actions[choice].second() }
            .setNegativeButton("Close", null).inkShow(shelfPalette())
    }

    private fun confirmDeleteShelfItem(entry: ShelfEntry) {
        AlertDialog.Builder(this)
            .setTitle("Remove ${entry.displayTitle}?")
            .setMessage("Removes this title, its imported copy inside Inkframe, and its saved bookmarks from your shelf.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Remove") { _, _ ->
                if (entry.audiobook) {
                    runCatching {
                        startService(Intent(this, AudioPlaybackService::class.java).setAction(AudioPlaybackService.STOP))
                    }
                }
                if (comic?.storageId == entry.id) {
                    if (reading) leaveReader()
                    dropPrefetch()
                    comic = null
                }
                val file = File(filesDir, entry.id)
                if (file.exists()) file.deleteRecursively()
                shelf.remove(entry.id)
                CrossMediaCollections.removeItemFromAll(this, entry.id)
                shelfCovers.retry(entry.id)
                shelfJournal = null
                refreshShelf()
                inkNotice("Removed ${entry.displayTitle}", shelfPalette())
            }
            .inkShow(shelfPalette())
    }

    private fun renameShelfTitle(entry: ShelfEntry) {
        val field = EditText(this).apply {
            hint = "Title"
            contentDescription = "Shelf title"
            setSingleLine()
            filters = arrayOf(android.text.InputFilter.LengthFilter(200))
            setText(entry.displayTitle)
            selectAll()
        }
        val body = LinearLayout(this).apply {
            setPadding(dp(24), dp(4), dp(24), dp(8))
            addView(field, LinearLayout.LayoutParams(-1, dp(56)))
        }
        val builder = AlertDialog.Builder(this).setTitle("Rename title").setView(body)
            .setNegativeButton("Cancel", null).setPositiveButton("Save", null)
        if (entry.customTitle != null) builder.setNeutralButton("Use original") { _, _ ->
            shelf.setCustomTitle(entry.id, null)
            refreshShelf()
        }
        val dialog = builder.inkShow(shelfPalette())
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val title = field.text.toString().trim()
            if (title.isEmpty()) field.error = "Enter a title"
            else {
                shelf.setCustomTitle(entry.id, title)
                dialog.dismiss()
                refreshShelf()
            }
        }
    }

    private fun editCollectionMembership(entry: ShelfEntry) {
        val section = librarySection
        val names = shelf.collections(section)
        val membership = names.filter { entry.id in shelf.collectionMembers(section, it) }.toMutableSet()
        val dialog = AlertDialog.Builder(this).setTitle("Edit collections")
            .setNegativeButton("Cancel", null)
        if (names.isEmpty()) {
            dialog.setMessage("Create a collection to organize this title.")
                .setPositiveButton("New collection") { _, _ -> nameCollection(section, entry) }
        } else {
            dialog.setMultiChoiceItems(names.toTypedArray(), names.map { it in membership }.toBooleanArray()) { _, index, checked ->
                if (checked) membership.add(names[index]) else membership.remove(names[index])
            }.setNeutralButton("New collection") { _, _ -> nameCollection(section, entry) }
                .setPositiveButton("Save") { _, _ ->
                    shelf.setCollectionMembership(section, entry.id, membership)
                    refreshShelf()
                }
        }
        dialog.inkShow(shelfPalette())
    }

    private fun nameCollection(section: String, entry: ShelfEntry? = null, previousName: String? = null) {
        val input = EditText(this).apply {
            isSingleLine = true
            hint = "Collection name"
            contentDescription = "Collection name"
            filters = arrayOf(android.text.InputFilter.LengthFilter(60))
            setText(previousName.orEmpty())
            selectAll()
        }
        val body = LinearLayout(this).apply {
            setPadding(dp(24), dp(4), dp(24), dp(8))
            addView(input, LinearLayout.LayoutParams(-1, dp(56)))
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(if (previousName == null) "New collection" else "Rename collection").setView(body)
            .setNegativeButton("Cancel", null)
            .setPositiveButton(if (previousName == null) "Create" else "Save", null).inkShow(shelfPalette())
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val name = input.text.toString().trim()
            if (name.isBlank() || name.equals("All titles", true) || shelf.collections(section).any { it != previousName && it.equals(name, true) }) {
                input.error = "Choose a unique collection name"
                return@setOnClickListener
            }
            if (previousName == null) shelf.addCollection(section, name, entry?.id)
            else shelf.renameCollection(section, previousName, name)
            dialog.dismiss()
            refreshShelf()
        }
    }

    private fun shelfSort(): ShelfSort {
        val stored = prefs.getString("shelf-sort:$librarySection", null)
        return ShelfSort.entries.firstOrNull { it.name == stored } ?: ShelfSort.RECENT
    }

    private fun shelfUsesList(): Boolean = prefs.getBoolean("shelf-list:$librarySection", false)

    private fun shelfStatus(): ShelfStatus {
        val name = prefs.getString("shelf-status:$librarySection", null)
        return ShelfStatus.entries.firstOrNull { it.name == name } ?: ShelfStatus.ALL
    }

    private fun chooseShelfStatus() {
        val section = librarySection
        AlertDialog.Builder(this).setTitle("Filter by status")
            .setSingleChoiceItems(ShelfStatus.entries.map(ShelfStatus::label).toTypedArray(), shelfStatus().ordinal) { dialog, selected ->
                prefs.edit().putString("shelf-status:$section", ShelfStatus.entries[selected].name).apply()
                dialog.dismiss()
                refreshShelf()
            }.setNegativeButton("Close", null).inkShow(shelfPalette())
    }

    private fun chooseShelfSort() {
        val section = librarySection
        val usingList = shelfUsesList()
        val dialog = AlertDialog.Builder(this).setTitle("Sort this shelf")
            .setSingleChoiceItems(ShelfSort.entries.map(ShelfSort::label).toTypedArray(), shelfSort().ordinal) { picker, selected ->
                prefs.edit().putString("shelf-sort:$section", ShelfSort.entries[selected].name).apply()
                picker.dismiss()
                refreshShelf()
            }.setNegativeButton("Close", null)
            .setPositiveButton("Status") { _, _ -> chooseShelfStatus() }
        dialog.setNeutralButton(if (usingList) "Cover grid" else "Compact list") { _, _ ->
            prefs.edit().putBoolean("shelf-list:$section", !usingList).apply()
            refreshShelf()
        }
        dialog.inkShow(shelfPalette())
    }

    private fun renderShelfModeHeader(title: String, freeTab: String, accent: Int, fg: Int) {
        audioShelfHeader.removeAllViews()
        audioShelfHeader.addView(text(title, 34f, fg, "serif").apply {
            isAccessibilityHeading = true
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        audioShelfHeader.addView(LinearLayout(this).apply {
            val library = text("My Library", 16f, accent, "serif").apply {
                gravity = Gravity.CENTER
                isSelected = true
                background = android.graphics.drawable.LayerDrawable(arrayOf(
                    android.graphics.drawable.ColorDrawable(Color.TRANSPARENT),
                    android.graphics.drawable.ColorDrawable(accent),
                )).apply {
                    setLayerHeight(1, dp(2))
                    setLayerGravity(1, Gravity.BOTTOM or Gravity.FILL_HORIZONTAL)
                }
            }
            addView(library, LinearLayout.LayoutParams(0, dp(48), 1f))
            addView(text("Free Library", 16f, fg, "serif").apply {
                gravity = Gravity.CENTER
                isFocusable = true
                background = pressable(Color.TRANSPARENT, 0)
                setOnClickListener { openFreeLibrary(freeTab) }
            }, LinearLayout.LayoutParams(0, dp(48), 1f))
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
    }

    private fun audiobookResumeStatus(entry: ShelfEntry): String {
        val duration = audiobookLengths.get(entry.id) ?: 0
        if (duration <= 0) return if (entry.audioPosition > 0) AudioFormats.clock(entry.audioPosition) else "Not started"
        val progress = (entry.audioPosition.toLong() * 100 / duration).coerceIn(0, 100)
        return "${AudioFormats.clock(entry.audioPosition)} of ${AudioFormats.clock(duration)} · $progress%"
    }

    private fun updateAudiobookResume(entry: ShelfEntry) {
        val duration = audiobookLengths.get(entry.id)
        if (duration != null) {
            audioResumeProgress.visibility = if (duration > 0) View.VISIBLE else View.GONE
            audioResumeProgress.progress = if (duration > 0) musicProgress(entry.audioPosition.toLong(),
                duration.toLong(), audioResumeProgress.max) else 0
            return
        }
        if (!audiobookLengthRequests.add(entry.id)) return
        worker.submit {
            val file = File(filesDir, entry.id)
            val length = runCatching {
                if (file.extension == AudioAlbum.EXTENSION) AudioAlbum.read(file).timeline.duration
                else AudioFormats.trackInfo(file).duration
            }.getOrDefault(0)
            runOnUiThread {
                audiobookLengthRequests.remove(entry.id)
                audiobookLengths.put(entry.id, length)
                if (length > 0) prefs.edit().putInt("extent:${entry.id}", length).apply()
                val current = activePreview
                if (!isDestroyed && audioShelf && current?.id == entry.id) {
                    resumeProgress.text = audiobookResumeStatus(current)
                    updateAudiobookResume(current)
                }
            }
        }
    }

    private fun refreshShelf() {
        val home = librarySection == "home"
        categoryBack.visibility = if (home) View.GONE else View.VISIBLE
        libraryBrandMark.visibility = if (home) View.VISIBLE else View.GONE
        destinationBar.visibility = if (!home && destination == Destination.Library) View.GONE else View.VISIBLE
        librarySearchAction.contentDescription = shelfSearchKind()?.let { "Search ${it.label.lowercase()}" } ?: "Search library"
        libraryWordmark.text = if (home) "Inkframe" else if (audioShelf) "Audiobooks" else if (bookShelf) "Books" else "Comics"
        libraryWordmark.textSize = if (home) 21f else 22f
        val entries = if (home) emptyList() else shelf.entries().filter { it.audiobook == audioShelf && it.ebook == bookShelf }
        activePreview = entries.firstOrNull()
        val shelfBackground = when (librarySection) { "home" -> HomeStyle.background; "audio" -> AudioStyle.background; "books" -> BookStyle.background; else -> ReaderStyle.PAPER }
        val surfaceColor = when (librarySection) { "home" -> HomeStyle.surface; "audio" -> AudioStyle.surface; "books" -> BookStyle.surface; else -> ReaderStyle.SURFACE }
        val accent = when (librarySection) { "audio" -> AudioStyle.accent; "books" -> BookStyle.accent; else -> ReaderStyle.ACCENT }
        val onAccent = if (audioShelf) AudioStyle.onAccent else if (bookShelf) PaletteArea.BOOKS.onAccent else ReaderStyle.DARK
        val ink = when (librarySection) { "home" -> HomeStyle.ink; "audio" -> AudioStyle.foreground; "books" -> BookStyle.ink; else -> ReaderStyle.INK }
        val muted = when (librarySection) { "home" -> HomeStyle.muted; "audio" -> AudioStyle.secondary; "books" -> BookStyle.muted; else -> ReaderStyle.MUTED }
        libraryHost.setBackgroundColor(shelfBackground)
        library.setBackgroundColor(shelfBackground)
        libraryBrandMark.background = surface(ink, 8)
        libraryBrandMark.setImageDrawable(InkIconDrawable(InkIcon.BOOK, shelfBackground, dp(14)))
        libraryWordmark.setTextColor(ink)
        librarySearchAction.background = surface(surfaceColor, 19, if (home) HomeStyle.rule else ReaderStyle.RULE)
        librarySearchAction.foreground = rippleForeground(19)
        librarySearchIcon.setImageDrawable(InkIconDrawable(InkIcon.SEARCH, muted, dp(15)))
        librarySearchLabel.setTextColor(muted)
        (categoryBack as ReaderIcon).tintOverride = ink
        categoryBack.background = pressable(surfaceColor, 14)
        val addBg = if (home) HomeStyle.accent else accent
        val addFg = if (home) HomeStyle.onAccent else onAccent
        importAction.background = pressable(addBg, 19)
        importActionIcon.setImageDrawable(InkIconDrawable(InkIcon.ADD, addFg, dp(14)))
        importActionLabel.setTextColor(addFg)
        refreshDestinationBar()
        libraryHome.visibility = if (home) View.VISIBLE else View.GONE
        audioShelfHeader.visibility = if (!home) View.VISIBLE else View.GONE
        if (!home) {
            val headerTitle = if (audioShelf) "Audiobooks" else if (bookShelf) "Books" else "Comics"
            val freeTab = if (audioShelf) "audiobooks" else if (bookShelf) "books" else "comics"
            renderShelfModeHeader(headerTitle, freeTab, accent, ink)
        }
        if (home) {
            importAction.contentDescription = "Import files"
            emptyState.visibility = View.GONE
            collection.visibility = View.GONE
            resumeCard.visibility = View.GONE
            refreshLibraryHome()
            return
        }
        homeGeneration++
        homeLoad?.cancel(true)
        val importLabel = when (librarySection) {
            "audio" -> "Import audiobook"
            "books" -> "Import books"
            else -> "Import comic"
        }
        importAction.contentDescription = importLabel
        emptyImport.text = importLabel
        emptyImport.background = pressable(accent, 12)
        emptyImport.setTextColor(onAccent)
        emptyTitle.text = if (audioShelf) "Your audiobooks" else if (bookShelf) "Your books" else "Your comic shelf"
        emptyTitle.setTextColor(ink)
        emptyDetail.text = if (audioShelf) "Import audio to start listening."
            else if (bookShelf) "Import a book (EPUB, TXT, MD, HTML, FB2, RTF) to start reading." else "Import a comic or PDF."
        emptyDetail.setTextColor(muted)
        val selectedCollection = activeCollection()
        collectionTitle.text = selectedCollection ?: if (audioShelf) "Your audiobooks" else if (bookShelf) "Books" else "Comics"
        collectionsAction.setTextColor(accent)
        collectionsAction.background = pressable(surfaceColor, 10)
        collectionsAction.contentDescription = if (selectedCollection == null) "Collections" else "Collections. $selectedCollection"
        collectionTitle.setTextColor(ink)
        val sort = shelfSort()
        val statusFilter = shelfStatus()
        sortAction.setTextColor(accent)
        sortAction.background = pressable(surfaceColor, 10)
        sortAction.text = if (statusFilter == ShelfStatus.ALL) "Sort" else "Filtered"
        sortAction.contentDescription = "Sort library. ${sort.label}" +
            if (statusFilter == ShelfStatus.ALL) "" else ". ${statusFilter.label}"
        sortAction.visibility = if (entries.isNotEmpty()) View.VISIBLE else View.GONE
        search.hint = if (audioShelf) "Search audiobooks" else "Search titles"
        search.contentDescription = search.hint
        search.background = surface(surfaceColor, 10)
        search.setTextColor(ink)
        search.setHintTextColor(muted)
        resumeCard.background = pressable(surfaceColor, 7)
        resumeCaption.setTextColor(accent)
        resumeTitle.setTextColor(ink)
        resumeProgress.setTextColor(muted)
        audioResumePlay.visibility = if (audioShelf) View.VISIBLE else View.GONE
        val audioButtonAccent = AudioStyle.accent
        audioResumePlay.background = pressable(audioButtonAccent, 24)
        audioResumePlay.imageTintList = android.content.res.ColorStateList.valueOf(AudioStyle.onAccent)
        audioResumeProgress.progressTintList = android.content.res.ColorStateList.valueOf(audioButtonAccent)
        audioResumeProgress.visibility = View.GONE
        emptyState.visibility = if (entries.isEmpty()) View.VISIBLE else View.GONE
        collection.visibility = if (entries.isEmpty()) View.GONE else View.VISIBLE
        search.visibility = if (entries.size > 2) View.VISIBLE else View.GONE
        val query = search.text.toString().trim()
        val featured = activePreview
        resumeCard.visibility = if (featured != null && query.isEmpty() && selectedCollection == null && statusFilter == ShelfStatus.ALL) View.VISIBLE else View.GONE
        shelfCovers.resetTargets()
        if (featured != null) {
            resumeTitle.text = featured.displayTitle
            resumeCaption.text = if (featured.audiobook) "Continue listening" else "Continue reading"
            val total = comic?.takeIf { it.storageId == featured.id }?.pageCount
            resumeProgress.text = when {
                featured.audiobook -> audiobookResumeStatus(featured)
                featured.ebook -> "Chapter ${featured.page + 1}"
                total == null -> "Page ${featured.page + 1}"
                else -> "Page ${featured.page + 1} of $total"
            }
            cover.setImageDrawable(null)
            shelfCovers.bind(featured, cover)
            if (featured.audiobook) {
                if (featured.audioPosition == 0) {
                    resumeCaption.text = "Start listening"
                    audioResumePlay.contentDescription = "Start audiobook"
                } else audioResumePlay.contentDescription = "Continue audiobook"
                updateAudiobookResume(featured)
            }
        }
        val members = selectedCollection?.let { shelf.collectionMembers(librarySection, it) }
        val matchesTitle = ShelfSearch.query(query)
        val records = if (statusFilter == ShelfStatus.ALL) emptyMap() else {
            shelfJournal ?: journal.entries().associateBy(JournalEntry::id).also { shelfJournal = it }
        }
        val filtered = entries.filter {
            (members == null || it.id in members) && statusFilter.includes(records[it.id]) && matchesTitle(it.displayTitle)
        }
        val matches = when (sort) {
            ShelfSort.RECENT -> filtered
            ShelfSort.ADDED -> filtered.map { entry ->
                entry to (entry.added.takeIf { it > 0 } ?: File(filesDir, entry.id).lastModified())
            }.sortedByDescending { it.second }.map { it.first }
            ShelfSort.PROGRESS -> filtered.sortedByDescending { entry ->
                ShelfIntelligence.progressPercent(entry, prefs.getInt("extent:${entry.id}", 0))
            }
            ShelfSort.SERIES -> filtered
            ShelfSort.A_TO_Z, ShelfSort.Z_TO_A -> {
                val sorted = filtered.map { it to it.displayTitle }
                    .sortedWith { a, b -> Comic.pageOrder.compare(a.second, b.second) }
                    .map { it.first }
                if (sort == ShelfSort.A_TO_Z) sorted else sorted.asReversed()
            }
        }
        shelfRows.removeAllViews()
        if (entries.size >= 3) {
            val strip = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            fun chip(label: String, active: Boolean, click: () -> Unit) {
                strip.addView(text(label, 12f, if (active) onAccent else ink, "sans-serif-medium").apply {
                    gravity = Gravity.CENTER
                    setPadding(dp(11), dp(6), dp(11), dp(6))
                    background = pressable(if (active) accent else surfaceColor, 14)
                    isFocusable = true
                    setOnClickListener { click() }
                }, LinearLayout.LayoutParams(-2, dp(34)).apply { marginEnd = dp(6) })
            }
            chip("All", statusFilter == ShelfStatus.ALL && sort != ShelfSort.SERIES) {
                prefs.edit().putString("shelf-status:$librarySection", ShelfStatus.ALL.name).apply()
                if (sort == ShelfSort.SERIES) prefs.edit().putString("shelf-sort:$librarySection", ShelfSort.RECENT.name).apply()
                refreshShelf()
            }
            chip("To finish", statusFilter == ShelfStatus.TO_FINISH) {
                prefs.edit().putString("shelf-status:$librarySection", ShelfStatus.TO_FINISH.name).apply()
                refreshShelf()
            }
            chip("Finished", statusFilter == ShelfStatus.FINISHED) {
                prefs.edit().putString("shelf-status:$librarySection", ShelfStatus.FINISHED.name).apply()
                refreshShelf()
            }
            chip("Series", sort == ShelfSort.SERIES) {
                val nextSort = if (sort == ShelfSort.SERIES) ShelfSort.RECENT else ShelfSort.SERIES
                prefs.edit().putString("shelf-sort:$librarySection", nextSort.name).apply()
                refreshShelf()
            }
            shelfRows.addView(android.widget.HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                addView(strip)
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        }
        if ((query.isNotEmpty() || selectedCollection != null || statusFilter != ShelfStatus.ALL) && matches.isEmpty()) {
            val message = if (query.isEmpty() && statusFilter == ShelfStatus.ALL) "Long-press a title in All titles to add it here."
                else "No matching titles."
            shelfRows.addView(text(message, 15f, muted))
        }
        if (shelfUsesList()) {
            listShelfRows(matches, surfaceColor, ink, muted, accent)
            library.post { shelfCovers.loadVisible() }
            return
        }
        val width = resources.configuration.screenWidthDp
        val columns = when {
            width >= 720 -> 5
            width >= 520 || (audioShelf && width >= 380) -> 4
            width >= 350 -> 3
            else -> 2
        }
        val coverRatio = 1.46f
        val coverHeight = (((width - 40 - (columns - 1) * 10) / columns) * coverRatio)
            .toInt().coerceIn(86, 260)

        fun renderCoverGrid(list: List<ShelfEntry>) {
            for (chunk in list.chunked(columns)) {
                val row = LinearLayout(this)
                shelfRows.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(16) })
                repeat(columns) { index ->
                    val entry = chunk.getOrNull(index)
                    val cell = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        if (entry != null) {
                            background = pressable(Color.TRANSPARENT, 8)
                            isFocusable = true
                            setOnClickListener { openShelfEntry(entry) }
                            setOnLongClickListener { shelfItemOptions(entry); true }
                        }
                    }
                    row.addView(cell, LinearLayout.LayoutParams(0, -2, 1f).apply {
                        if (index > 0) marginStart = dp(10)
                    })
                    if (entry != null) {
                        val image = shelfCover().apply { background = surface(surfaceColor, 4) }
                        cell.addView(image, LinearLayout.LayoutParams(-1, dp(coverHeight)))
                        shelfCovers.bind(entry, image)
                        cell.addView(text(entry.displayTitle, 15f, ink, if (bookShelf || audioShelf) "serif" else "sans-serif-medium").apply {
                            maxLines = 2
                            ellipsize = TextUtils.TruncateAt.END
                        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(7) })
                        cell.addView(text(shelfProgress(entry), 12f, muted))
                    }
                }
            }
        }

        if (sort == ShelfSort.SERIES && matches.isNotEmpty()) {
            val groups = ShelfIntelligence.groupIntoSeries(matches)
            for (group in groups) {
                val suffix = if (group.isSeries) " · ${group.entries.size} volumes" else " · ${group.entries.size}"
                shelfRows.addView(text("${group.title}$suffix", 16f, accent, "serif").apply {
                    isAccessibilityHeading = true
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4); bottomMargin = dp(8) })
                renderCoverGrid(group.entries)
            }
        } else {
            renderCoverGrid(matches)
        }
        library.post { shelfCovers.loadVisible() }
    }

    private fun openShelfEntry(entry: ShelfEntry) {
        if (importing) return
        if (!File(filesDir, entry.id).exists()) {
            AlertDialog.Builder(this).setTitle("File missing")
                .setMessage("Choose another copy of ${entry.displayTitle} to restore this shelf item.")
                .setPositiveButton("Choose copy") { _, _ -> pickShelfRestore(entry) }
                .setNegativeButton("Cancel", null).inkShow(shelfPalette())
            return
        }
        if (entry.audiobook) {
            openAudiobook(entry)
            return
        }
        if (entry.ebook) {
            importing = true
            showStatus("Opening book…")
            submit {
                val book = EpubBook(File(filesDir, entry.id))
                publish { openEpub(entry, book) }
            }
            return
        }
        if (comic?.storageId == entry.id) {
            shelf.remember(entry.id, displayed, panelIndex)
            updateComicIcon(comic ?: return)
            enterReader()
            return
        }
        importing = true
        showStatus("Opening comic…")
        submit {
            val book = Comic(File(filesDir, entry.id), entry.title)
            prefs.edit().putInt("extent:${entry.id}", book.pageCount).apply()
            openDecoded(book, entry.page.coerceIn(0, book.pageCount - 1), initialPanel = entry.panel)
        }
    }


    private fun dismissImportKeyboard() {
        search.clearFocus()
        root.requestFocus()
        if (Build.VERSION.SDK_INT >= 30) {
            window.insetsController?.hide(WindowInsets.Type.ime())
        }
        getSystemService(android.view.inputmethod.InputMethodManager::class.java)
            ?.hideSoftInputFromWindow(root.windowToken, 0)
    }

    private fun openEpub(entry: ShelfEntry, book: EpubBook) {
        dismissImportKeyboard()
        if (reading) leaveReader()
        audioPlayer?.dismiss()
        epubReader?.dismiss()
        switchLibrary("books")
        prefs.edit().putInt("extent:${entry.id}", book.chapterCount).apply()
        shelf.rememberBook(entry.id, entry.page, entry.bookOffset)
        iconBook = null
        iconJob?.cancel(true)
        if (prefs.getBoolean("comic_icon", true)) iconJob = iconWorker.submit {
            val cover = runCatching { book.cover() }.getOrNull() ?: return@submit
            runOnUiThread {
                if (!isDestroyed && shelf.active()?.id == entry.id && prefs.getBoolean("comic_icon", true)) {
                    runCatching { launcher.update(cover, entry.title) }
                }
                cover.recycle()
            }
        }
        showStatus(null)
        val bookmarkKey = "epub-bookmarks:${entry.id}"
        val annotationsKey = "epub-annotations:${entry.id}"
        val fontKey = "epub-font:${entry.id}"
        val reader = EpubReaderView(this, book, entry.displayTitle, entry.page, entry.bookOffset,
            startingFont = prefs.getFloat(fontKey, 20f),
            startScrolling = prefs.getBoolean("epub-scroll:${entry.id}", false),
            startSans = prefs.getBoolean("epub-sans:${entry.id}", false),
            startLineSpacing = prefs.getInt("epub-spacing:${entry.id}", 4),
            startMargin = prefs.getInt("epub-margin:${entry.id}", 22),
            startPaper = BookPaper.entries.firstOrNull { it.name == prefs.getString("epub-paper", null) } ?: BookPaper.FOLLOW_APP,
            savePaper = { prefs.edit().putString("epub-paper", it.name).apply() },
            saveTypography = { spacing, margin ->
                prefs.edit().putInt("epub-spacing:${entry.id}", spacing)
                    .putInt("epub-margin:${entry.id}", margin).apply()
            },
            saveScrolling = { prefs.edit().putBoolean("epub-scroll:${entry.id}", it).apply() },
            saveSans = { prefs.edit().putBoolean("epub-sans:${entry.id}", it).apply() },
            loadBookmarks = { prefs.getStringSet(bookmarkKey, emptySet()).orEmpty() },
            saveBookmarks = { prefs.edit().putStringSet(bookmarkKey, it).apply() },
            saveFont = { prefs.edit().putFloat(fontKey, it).apply() },
            save = { chapter, offset -> shelf.rememberBook(entry.id, chapter, offset) },
            readingLog = { openReadingLog(entry) },
            closed = {
                endReadingClock()
                epubReader?.view?.let(root::removeView)
                epubReader = null
                showLibrary(true)
                refreshShelf()
            },
            loadAnnotations = { BookAnnotations.decodeJson(prefs.getString(annotationsKey, null)) },
            saveAnnotations = { list -> prefs.edit().putString(annotationsKey, BookAnnotations.encodeJson(list)).apply() },
            saveChapterToAudiobooks = { audioFile, chapterTitle ->
                val ext = audioFile.extension.lowercase(java.util.Locale.ROOT).ifBlank { "wav" }
                val destName = "media-${UUID.randomUUID()}.$ext"
                val destFile = File(filesDir, destName)
                val ok = runCatching {
                    audioFile.copyTo(destFile, overwrite = true)
                    shelf.add(destName, chapterTitle)
                }.getOrDefault(false)
                if (ok) inkNotice("Saved '$chapterTitle' to Audiobooks!", DialogPalette.Book, long = true)
                else {
                    destFile.delete()
                    inkNotice("Couldn’t save chapter audio to library.", DialogPalette.Book)
                }
            })
        epubReader = reader
        showLibrary(false)
        root.addView(reader.view, FrameLayout.LayoutParams(-1, -1))
        applyInsets(reader.view, top = true, bottom = true)
        beginReadingClock()
    }

    private fun openNotificationAudiobook(intent: Intent) {
        val id = intent.getStringExtra(AudioPlaybackService.ITEM_ID) ?: return
        intent.action = null
        val entry = shelf.entries().firstOrNull { it.audiobook && it.id == id } ?: return
        if (settingsVisible) closeSettings()
        if (destination != Destination.Library) showShelfDestination()
        if (welcome != null) closeWelcome()
        if (librarySearch != null) closeLibrarySearch()
        openAudiobook(entry)
    }

    private fun openAudiobook(entry: ShelfEntry) {
        dismissImportKeyboard()
        if (reading) leaveReader()
        audioPlayer?.dismiss()
        if (librarySection != "home") switchLibrary("audio")
        showStatus(null)
        shelf.rememberAudio(entry.id, entry.audioPosition)
        updateAudioIcon(entry)
        val player = LocalAudioPlayer(this, File(filesDir, entry.id), entry, shelf,
            readingLog = { openReadingLog(entry) },
            closed = {
                audioPlayer = null
                showLibrary(true)
                refreshShelf()
                updateSystemAppearance()
            })
        audioPlayer = player
        showLibrary(false)
        root.addView(player.view, FrameLayout.LayoutParams(-1, -1))
        applyInsets(player.view, top = true, bottom = true)
        updateSystemAppearance()
    }

    private fun updateAudioIcon(entry: ShelfEntry) {
        iconBook = null
        iconJob?.cancel(true)
        if (!prefs.getBoolean("comic_icon", true)) return
        iconJob = iconWorker.submit {
            val image = AudioFormats.shelfCover(File(filesDir, entry.id)) ?: AudioFormats.placeholder()
            runOnUiThread {
                if (!isDestroyed && shelf.active()?.id == entry.id && prefs.getBoolean("comic_icon", true)) {
                    runCatching { launcher.update(image, entry.title) }
                }
                image.recycle()
            }
        }
    }

    private fun primaryAction(title: String, action: () -> Unit) =
        text(title, 15f, ReaderStyle.DARK, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            setPadding(dp(26), 0, dp(26), 0)
            background = pressable(ReaderStyle.ACCENT, 12)
            isFocusable = true
            setOnClickListener { action() }
        }

    private fun buildReaderControls(root: FrameLayout) {
        topControls = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(10))
            setBackgroundColor(ReaderStyle.CHROME)
            visibility = View.GONE
            isClickable = true
        }
        topControls.addView(ReaderIcon(this, ReaderIcon.Glyph.LIBRARY, "Back to shelf", ::leaveReader),
            LinearLayout.LayoutParams(dp(48), dp(48)))
        label = text("", 20f, face = "serif").apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        topControls.addView(label, LinearLayout.LayoutParams(0, -2, 1f).apply {
            marginStart = dp(14)
            marginEnd = dp(12)
        })
        editAction = text("Edit panels", 14f, ReaderStyle.ACCENT, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            setPadding(dp(8), 0, dp(8), 0)
            background = pressable(ReaderStyle.SURFACE, 10)
            setOnClickListener { openPanelEditor() }
        }
        topControls.addView(editAction, LinearLayout.LayoutParams(-2, dp(48)))
        directionAction = text("", 14f, ReaderStyle.ACCENT, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            background = pressable(ReaderStyle.SURFACE, 10)
            setOnClickListener { toggleDirection() }
        }
        topControls.addView(directionAction, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginStart = dp(6) })
        root.addView(topControls, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
        applyInsets(topControls, top = true)

        bottomControls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(12))
            setBackgroundColor(ReaderStyle.CHROME)
            visibility = View.GONE
            isClickable = true
        }
        progress = SeekBar(this).apply {
            inkTrack()
            contentDescription = "Go to page"
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(bar: SeekBar?) {
                    scrubbing = true
                }

                override fun onProgressChanged(bar: SeekBar?, value: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    val book = comic ?: return
                    val page = if (rtl) book.pageCount - 1 - value else value
                    if (scrubbing) pageNumber.text = "Page ${page + 1} of ${book.pageCount}"
                    else jumpToPage(page)
                }

                override fun onStopTrackingTouch(bar: SeekBar?) {
                    scrubbing = false
                    val book = comic ?: return
                    val value = bar?.progress ?: return
                    val page = if (rtl) book.pageCount - 1 - value else value
                    jumpToPage(page)
                }
            })
        }
        mode = text("", 14f, ReaderStyle.ACCENT, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            background = pressable(ReaderStyle.SURFACE, 10)
            setOnClickListener { chooseReadingMode() }
            isFocusable = true
        }
        val modes = LinearLayout(this)
        previewAction = text("Show full page", 14f, face = "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            background = pressable(ReaderStyle.SURFACE, 10)
            isFocusable = true
            setOnClickListener {
                val panel = panels.getOrNull(panelIndex) ?: return@setOnClickListener
                previewing = !previewing
                artwork.frame(if (previewing) null else panel)
                updateButtons()
            }
        }
        modes.addView(mode, LinearLayout.LayoutParams(0, dp(48), 1f))
        modes.addView(previewAction, LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginStart = dp(8) })
        bottomControls.addView(modes, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        bottomControls.addView(progress, LinearLayout.LayoutParams(-1, dp(48)))
        val navigation = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        previous = ReaderIcon(this, ReaderIcon.Glyph.PREVIOUS, "Previous page") { turn(if (rtl) 1 else -1) }
        next = ReaderIcon(this, ReaderIcon.Glyph.NEXT, "Next page") { turn(if (rtl) -1 else 1) }
        pageNumber = text("", 14f).apply {
            gravity = Gravity.CENTER
            minHeight = dp(48)
            background = pressable(Color.TRANSPARENT, 8)
            isFocusable = true
            setOnClickListener { openPageNavigator() }
        }
        navigation.addView(previous, LinearLayout.LayoutParams(dp(48), dp(48)))
        navigation.addView(pageNumber, LinearLayout.LayoutParams(0, -2, 1f))
        navigation.addView(next, LinearLayout.LayoutParams(dp(48), dp(48)))
        bottomControls.addView(navigation, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        root.addView(bottomControls, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        applyInsets(bottomControls, bottom = true)
    }

    private fun applyInsets(view: View, top: Boolean = false, bottom: Boolean = false) {
        val horizontal = view.paddingLeft
        val above = view.paddingTop
        val below = view.paddingBottom
        view.setOnApplyWindowInsetsListener { target, insets ->
            @Suppress("DEPRECATION")
            val topInset = if (Build.VERSION.SDK_INT >= 30) insets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
            ).top else insets.systemWindowInsetTop
            @Suppress("DEPRECATION")
            val bottomInset = if (Build.VERSION.SDK_INT >= 30) insets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
            ).bottom else insets.systemWindowInsetBottom
            target.setPadding(horizontal, above + if (top) topInset else 0,
                horizontal, below + if (bottom) bottomInset else 0)
            insets
        }
        if (view.isAttachedToWindow) view.requestApplyInsets()
        else view.post { view.requestApplyInsets() }
    }

    private fun enterReader() {
        if (comic == null) return
        dismissImportKeyboard()
        reading = true
        beginReadingClock()
        applyBrightness(prefs.getInt("brightness", -1))
        showLibrary(false)
        artwork.visibility = View.VISIBLE
        setControls(false)
        comic?.let { book ->
            when {
                prefs.getBoolean("scroll-reader:${book.storageId}", false) -> openScrollReader(book, resume = true)
                prefs.getBoolean("spread-reader:${book.storageId}", false) -> openSpreadReader(book)
                else -> prefetchNext(book)
            }
        }
    }

    private fun openScrollReader(book: Comic, resume: Boolean = false) {
        if (importing || scrollReader != null) return
        val image = currentPageImage ?: return
        generation++
        active?.cancel(true)
        dropPrefetch()
        guidedTurns.clear()
        setControls(false)
        artwork.visibility = View.GONE
        val key = "scroll-reader:${book.storageId}"
        prefs.edit().putBoolean(key, true).remove("spread-reader:${book.storageId}").apply()
        val offset = if (resume) shelf.scrollOffset(book.storageId, displayed) else 0f
        val (filterPreset, dim) = savedComicFilter(book.storageId)
        val reader = ComicScrollReader(this, book, displayed, image, offset,
            savePage = { page, fraction -> shelf.rememberScroll(book.storageId, page, fraction) },
            showBookmarks = { page -> openBookmarks(book, page) { target, _ -> scrollReader?.jumpToPage(target) } },
            showPages = { page ->
                prefs.edit().remove(key).apply()
                closeScrollReader()
                artwork.visibility = View.VISIBLE
                if (page != displayed) requestPage(book, page, backwards = page < displayed, initialPanel = 0)
                else {
                    saveAnchor()
                    prefetchNext(book)
                }
                setControls(true)
            },
            leaveReader = ::leaveReader,
            filterPreset = filterPreset,
            dimPercent = dim)
        scrollReader = reader
        root.addView(reader.view, FrameLayout.LayoutParams(-1, -1))
        applyInsets(reader.view, top = true, bottom = true)
    }

    private fun openSpreadReader(book: Comic) {
        if (importing || spreadReader != null || book.pageCount < 1) return
        generation++
        active?.cancel(true)
        dropPrefetch()
        guidedTurns.clear()
        setControls(false)
        artwork.visibility = View.GONE
        val key = "spread-reader:${book.storageId}"
        prefs.edit().putBoolean(key, true).remove("scroll-reader:${book.storageId}").apply()
        val (filterPreset, dim) = savedComicFilter(book.storageId)
        val reader = ComicSpreadReader(this, book, rtl, displayed, currentPageImage,
            savePage = { page -> shelf.remember(book.storageId, page, -1) },
            showBookmarks = { page -> openBookmarks(book, page) { target, _ -> spreadReader?.jumpToPage(target) } },
            showPages = { page ->
                prefs.edit().remove(key).apply()
                closeSpreadReader()
                artwork.visibility = View.VISIBLE
                if (page != displayed) requestPage(book, page, backwards = page < displayed, initialPanel = 0)
                else {
                    saveAnchor()
                    prefetchNext(book)
                }
                setControls(true)
            },
            leave = ::leaveReader,
            filterPreset = filterPreset,
            dimPercent = dim)
        spreadReader = reader
        root.addView(reader.view, FrameLayout.LayoutParams(-1, -1))
        applyInsets(reader.view, top = true, bottom = true)
    }

    private fun closeSpreadReader() {
        spreadReader?.let { reader ->
            reader.release()
            root.removeView(reader.view)
        }
        spreadReader = null
    }

    private fun closeScrollReader() {
        scrollReader?.let { reader ->
            reader.release()
            root.removeView(reader.view)
        }
        scrollReader = null
    }

    private fun leaveReader() {
        endReadingClock()
        reading = false
        closeScrollReader()
        closeSpreadReader()
        guidedTurns.clear()
        applyBrightness(-1)
        dropPrefetch()
        setControls(false)
        artwork.visibility = View.GONE
        showLibrary(true)
        search.clearFocus()
        refreshShelf()
        showStatus(null)
    }

    @Deprecated("Handles a return from the reader on Android versions with legacy back dispatch")
    override fun onBackPressed() {
        when {
            audioPlayer != null -> audioPlayer?.dismiss()
            welcome != null -> closeWelcome()
            librarySearch != null -> closeLibrarySearch()
            epubReader != null -> epubReader?.dismiss()
            storageVisible -> closeStorage()
            privacyVisible -> closePrivacy()
            settingsVisible -> closeSettings()
            profileVisible && profileView.isEditing -> profileView.closeEditor()
            destination == Destination.Community && communityView?.backWithinCommunity() == true -> Unit
            destination != Destination.Library -> showShelfDestination()
            reading -> leaveReader()
            librarySection != "home" -> switchLibrary("home", animate = true)
            else -> super.onBackPressed()
        }
    }

    private fun chooseImport() {
        if (importing) return
        val recent = shelf.entries().filter { it.added > 0L }.sortedByDescending(ShelfEntry::added).take(3)
        showLibraryImportSheet(recent, shelfCovers, chooseFiles = { chooseImportKind(folder = false) },
            chooseFolder = { chooseImportKind(folder = true) },
            openRecent = ::openShelfEntry)
    }

    private fun chooseImportKind(folder: Boolean) {
        val labels = if (folder) arrayOf("Comic images", "Audiobooks", "Music")
            else arrayOf("Comics & PDFs", "Books", "Web article", "Free book catalogs", "Audiobooks", "Music", "Videos")
        AlertDialog.Builder(this).setTitle(if (folder) "Choose a folder type" else "Add to library")
            .setItems(labels) { _, choice ->
                when (labels[choice]) {
                    "Comics & PDFs" -> openFiles(PICK_COMIC)
                    "Books" -> openFiles(PICK_EPUB_FILES)
                    "Web article" -> promptWebArticleImport()
                    "Free book catalogs" -> InkFrameAddons.openOpdsPicker(this) { refreshShelf() }
                    "Comic images" -> openImportFolder(PICK_COMIC_FOLDER)
                    "Audiobooks" -> if (folder) openImportFolder(PICK_AUDIO_FOLDER) else openFiles(PICK_AUDIO_FILES)
                    "Music" -> {
                        @Suppress("DEPRECATION")
                        startActivityForResult(Intent(this, MusicLibraryActivity::class.java)
                            .putExtra(IMPORT_MUSIC, true).putExtra(IMPORT_MUSIC_FOLDER, folder), OPEN_SEARCH_TRACK)
                    }
                    "Videos" -> startActivity(Intent(this, VideoLibraryActivity::class.java)
                        .putExtra(VideoLibraryActivity.IMPORT_VIDEO, true))
                }
            }.setNegativeButton("Back") { _, _ -> chooseImport() }.inkShow(DialogPalette.Home)
    }

    @Suppress("DEPRECATION")
    private fun openImportFolder(request: Int) {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), request)
    }

    private fun pickComic() {
        if (importing) return
        if (librarySection == "home") {
            chooseImport()
            return
        }
        if (bookShelf) {
            AlertDialog.Builder(this).setTitle("Add books")
                .setItems(arrayOf(
                    "Choose book file(s)",
                    "Save web article",
                    "Browse free book catalogs",
                )) { _, idx ->
                    when (idx) {
                        0 -> openFiles(PICK_EPUB_FILES)
                        1 -> promptWebArticleImport()
                        2 -> InkFrameAddons.openOpdsPicker(this) { refreshShelf() }
                    }
                }.setNegativeButton("Cancel", null).inkShow(DialogPalette.Book)
            return
        }
        val audio = audioShelf
        AlertDialog.Builder(this).setTitle(if (audio) "Add audiobook" else "Import comic")
            .setItems(if (audio) arrayOf(
                "Browse Free Classics",
                "Choose audio file(s)",
                "Choose audiobook folder",
                "Shared downloads",
            ) else arrayOf("Choose comic file(s)", "Choose image folder")) { _, index ->
                if (audio) when (index) {
                    0 -> openFreeAudiobooks()
                    1 -> openFiles(PICK_AUDIO_FILES)
                    2 -> openImportFolder(PICK_AUDIO_FOLDER)
                    3 -> openSharedLibrary(downloads = true)
                } else {
                    if (index == 0) openFiles(PICK_COMIC) else openImportFolder(PICK_COMIC_FOLDER)
                }
            }.setNegativeButton("Cancel", null).inkShow(if (audio) DialogPalette.Audio else DialogPalette.Ink)
    }

    private fun handleSharedArticleIntent(intent: Intent) {
        val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
        intent.action = null
        val url = WebArticleImporter.extractFirstUrl(sharedText)
        if (url == null) {
            inkNotice("Share an HTTP or HTTPS article link to save it in Inkframe.", DialogPalette.Book, long = true)
            return
        }
        if (welcome != null) closeWelcome()
        importWebArticleUrl(url, openWhenReady = true)
    }

    private fun promptWebArticleImport() {
        val input = EditText(this).apply {
            hint = "https://example.com/article"
            contentDescription = "Article URL"
            isSingleLine = true
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
        }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(8), dp(22), dp(6))
            addView(text("Save a clean offline copy for distraction-free reading anytime.", 14f, BookStyle.muted))
            addView(input, LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(10) })
        }
        AlertDialog.Builder(this).setTitle("Save web article")
            .setView(body)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save offline") { _, _ ->
                val url = input.text.toString().trim()
                if (url.isNotEmpty()) importWebArticleUrl(url, openWhenReady = true)
            }.inkShow(DialogPalette.Book)
    }

    internal fun importWebArticleUrl(urlString: String, openWhenReady: Boolean = false) {
        if (importing) return
        importing = true
        showStatus("Saving web article…")
        submit {
            val name = "media-${UUID.randomUUID()}.epub"
            val file = File(filesDir, name)
            var saved = false
            try {
                val title = WebArticleImporter.fetchAndConvertToEpub(urlString, cacheDir, file)
                val book = EpubBook(file)
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                saved = shelf.add(name, title)
                check(saved) { "The saved article could not be added to your library." }
                publish {
                    showStatus(null)
                    if (openWhenReady) {
                        if (settingsVisible) closeSettings()
                        if (destination != Destination.Library) showShelfDestination()
                        openEpub(ShelfEntry(name, title, 0, -1), book)
                    } else {
                        refreshShelf()
                        if (journalVisible) refreshJournal()
                        inkNotice("Saved '$title' to Books!", DialogPalette.Book, long = true)
                    }
                }
            } finally {
                if (!saved) file.delete()
            }
        }
    }

    private fun openFiles(request: Int) {
        @Suppress("DEPRECATION")
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }, request)
    }

    private fun pickShelfRestore(entry: ShelfEntry) {
        if (importing || pendingRestoreId != null) return
        pendingRestoreId = entry.id
        val intent = if (entry.id.endsWith(".${AudioAlbum.EXTENSION}", ignoreCase = true)) {
            Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
        } else {
            Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
            }
        }
        @Suppress("DEPRECATION")
        startActivityForResult(intent, PICK_SHELF_RESTORE)
    }

    @Deprecated("Uses the platform document picker result API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == CommunityAttachmentSaver.REQUEST_CODE) {
            communityAttachments.onResult(resultCode, data)
            return
        }
        if (requestCode == PICK_SOUNDTRACK) {
            if (resultCode == RESULT_OK) data?.data?.let { uri ->
                runCatching { (application as InkframeApplication).selectSoundtrack(uri, displayName(uri)) }
                    .onFailure { inkNotice("Couldn’t keep access to this track. Choose another file.", shelfPalette()) }
                if (settingsVisible) populateSettings()
            }
            return
        }
        if (requestCode == PICK_PROFILE_PHOTO) {
            if (resultCode == RESULT_OK && !importing) data?.data?.let(::updateProfilePhoto)
            return
        }
        if (requestCode == OPEN_FREE_LIBRARY) {
            refreshShelf()
            if (resultCode == RESULT_OK) {
                val downloadedId = data?.getStringExtra(FreeLibraryActivity.EXTRA_DOWNLOADED_ID)
                if (!downloadedId.isNullOrBlank()) {
                    shelf.entries().firstOrNull { it.id == downloadedId }?.let(::openShelfEntry)
                }
            }
            return
        }
        if (requestCode == OPEN_FREE_AUDIOBOOKS) {
            refreshShelf()
            if (resultCode == RESULT_OK) {
                val downloadedId = data?.getStringExtra(FreeAudiobooksActivity.EXTRA_DOWNLOADED_ID)
                if (!downloadedId.isNullOrBlank()) {
                    shelf.entries().firstOrNull { it.id == downloadedId }?.let(::openAudiobook)
                }
            }
            return
        }
        if (requestCode == OPEN_SHARED_LIBRARY) {
            if (resultCode == RESULT_OK && !importing) {
                val uri = data?.data?.takeIf { it.authority == "$packageName.shared-downloads" } ?: return
                val name = displayName(uri)
                val extension = name.substringAfterLast('.', "").lowercase(java.util.Locale.ROOT)
                when {
                    isBookExtension(extension) -> importShelfBatch(listOf(uri), books = true)
                    isComicExtension(extension) -> importShelfBatch(listOf(uri), books = false)
                    AudioFormats.accepts(extension) -> importAlbum { null to listOf(MediaDocument(name, uri)) }
                }
            }
            return
        }
        if (requestCode == SAVE_LIBRARY_BACKUP || requestCode == LOAD_LIBRARY_BACKUP) {
            if (resultCode == RESULT_OK && !importing) data?.data?.let { transferBackup(it, requestCode == SAVE_LIBRARY_BACKUP) }
            return
        }
        if (requestCode == PICK_SHELF_RESTORE) {
            val id = pendingRestoreId
            pendingRestoreId = null
            val uri = data?.data
            if (resultCode == RESULT_OK && !importing && id != null && uri != null) {
                shelf.entries().firstOrNull { it.id == id }?.let { restoreShelfFile(it, uri) }
            }
            return
        }
        if (resultCode != RESULT_OK || importing || data == null) return
        if (requestCode == PICK_COMIC_FOLDER) {
            val tree = data.data ?: return
            importComicFolder(tree)
            return
        }
        if (requestCode == PICK_AUDIO_FOLDER) {
            val tree = data.data ?: return
            importAlbum {
                AudioAlbum.discover(contentResolver, tree)
            }
            return
        }
        if (requestCode != PICK_COMIC && requestCode != PICK_EPUB_FILES && requestCode != PICK_AUDIO_FILES) return
        val selected = data.clipData?.let { clips ->
            List(clips.itemCount) { clips.getItemAt(it).uri }.filterNotNull().distinct()
        }.orEmpty()
        if (requestCode == PICK_AUDIO_FILES && selected.size > 1) {
            importAlbum { null to selected.map { uri -> MediaDocument(displayName(uri), uri) } }
            return
        }
        if (selected.size > 1) {
            importShelfBatch(selected, books = requestCode == PICK_EPUB_FILES)
            return
        }
        val uri = data.data ?: selected.singleOrNull() ?: return
        val useGuided = guided
        importing = true
        showStatus("Importing file…")
        submit {
            val title = displayName(uri)
            val extension = title.substringAfterLast('.', "").lowercase(java.util.Locale.ROOT)
            val needsNormalization = extension in ComicArchive.extensions
            val visual = isComicExtension(extension)
            val ebook = isBookExtension(extension)
            if (requestCode == PICK_EPUB_FILES) require(ebook) { "Choose an EPUB, TXT, MD, HTML, FB2, or RTF book." }
            require(visual || ebook || AudioFormats.accepts(extension)) {
                "Choose a comic archive, PDF, book (EPUB/TXT/MD/HTML/FB2/RTF), image, or supported audio file."
            }
            val storedExtension = when {
                needsNormalization -> "cbz"
                extension in BookFormatConverter.extensions -> "epub"
                else -> extension
            }
            val name = "media-${UUID.randomUUID()}.$storedExtension"
            val file = File(filesDir, name)
            var saved = false
            try {
                stageComicOrMedia(uri, file, extension, title)
                if (ebook) {
                    val book = EpubBook(file)
                    val displayedTitle = book.title ?: title
                    if (Thread.currentThread().isInterrupted) throw InterruptedException()
                    saved = shelf.add(name, displayedTitle)
                    check(saved) { "The book could not be saved." }
                    EreaderSync.autoDeliverLocalBook(applicationContext, file, displayedTitle)
                    publish { openEpub(ShelfEntry(name, displayedTitle, 0, -1), book) }
                    return@submit
                }
                if (!visual) {
                    AudioFormats.validate(file)
                    if (Thread.currentThread().isInterrupted) throw InterruptedException()
                    saved = shelf.add(name, title)
                    check(saved) { "The audiobook could not be saved." }
                    publish { openAudiobook(ShelfEntry(name, title, 0, -1)) }
                    return@submit
                }
                saveImportedComic(file, title, useGuided)
                saved = true
            } finally {
                if (!saved) file.delete()
            }
        }
    }

    private fun restoreShelfFile(entry: ShelfEntry, uri: Uri) {
        importing = true
        showStatus("Restoring file…")
        submit {
            val destination = File(filesDir, entry.id)
            restoreMissingShelfCopy(destination) { replacement ->
                if (destination.extension.equals(AudioAlbum.EXTENSION, ignoreCase = true)) {
                    val (folder, documents) = AudioAlbum.discover(contentResolver, uri)
                    AudioAlbum.import(contentResolver, replacement, documents, folder)
                } else {
                    val extension = displayName(uri).substringAfterLast('.', "").lowercase(java.util.Locale.ROOT)
                    val stored = destination.extension.lowercase(java.util.Locale.ROOT)
                    val incoming = if (extension in ComicArchive.extensions) "cbz" else extension
                    val equivalent = incoming == stored ||
                        (incoming in setOf("zip", "cbz") && stored in setOf("zip", "cbz")) ||
                        (incoming in setOf("jpg", "jpeg") && stored in setOf("jpg", "jpeg"))
                    require(equivalent) { "Choose another .$stored copy of this item." }
                    stageComicOrMedia(uri, replacement, extension)
                    when {
                        entry.ebook -> EpubBook(replacement)
                        entry.audiobook -> AudioFormats.validate(replacement)
                        else -> Comic(replacement, entry.title).decode(0, 384, software = true).recycle()
                    }
                }
            }
            publish {
                if (comic?.storageId == entry.id) {
                    dropPrefetch()
                    comic = null
                }
                shelfCovers.retry(entry.id)
                showStatus(null)
                refreshShelf()
                openShelfEntry(entry)
            }
        }
    }

    private fun stageComicOrMedia(uri: Uri, file: File, extension: String, displayTitle: String = "Book") {
        if (extension in BookFormatConverter.extensions) {
            val staged = File.createTempFile("book-import-", ".$extension", cacheDir)
            try {
                stageDocument(uri, staged)
                BookFormatConverter.toEpub(staged, extension, displayTitle, file)
            } finally {
                staged.delete()
            }
            return
        }
        if (extension !in ComicArchive.extensions) {
            stageDocument(uri, file)
            return
        }
        val staged = File.createTempFile("comic-import-", ".archive", cacheDir)
        try {
            stageDocument(uri, staged)
            ComicArchive.normalize(staged, extension, file)
        } finally {
            staged.delete()
        }
    }

    private fun importShelfBatch(uris: List<Uri>, books: Boolean) {
        val media = if (books) "books" else "comics"
        importing = true
        showStatus("Importing ${uris.size} $media…")
        submit {
            val imported = mutableListOf<Pair<String, String>>()
            val failures = mutableListOf<String>()
            var committed = false
            try {
                for (uri in uris) {
                    if (Thread.currentThread().isInterrupted) throw InterruptedException()
                    var title = "Selected file"
                    var file: File? = null
                    try {
                        title = displayName(uri)
                        val extension = title.substringAfterLast('.', "").lowercase(java.util.Locale.ROOT)
                        require(if (books) isBookExtension(extension) else isComicExtension(extension)) {
                            if (books) "Choose an EPUB, TXT, MD, HTML, FB2, or RTF book." else "Unsupported comic format"
                        }
                        val storedExtension = when {
                            extension in ComicArchive.extensions -> "cbz"
                            extension in BookFormatConverter.extensions -> "epub"
                            else -> extension
                        }
                        val name = "media-${UUID.randomUUID()}.$storedExtension"
                        file = File(filesDir, name)
                        stageComicOrMedia(uri, file, extension, title)
                        val shelfTitle = if (books) {
                            EpubBook(file).title ?: title
                        } else {
                            Comic(file, title).decode(0, 384, software = true).recycle()
                            title
                        }
                        imported += name to shelfTitle
                        file = null
                    } catch (interrupted: InterruptedException) {
                        throw interrupted
                    } catch (failure: Exception) {
                        failures += "${comicDisplayTitle(title).take(80)} · ${failure.message?.take(120) ?: "Couldn’t open file"}"
                    } finally {
                        file?.delete()
                    }
                }
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                committed = imported.isEmpty() || shelf.addBatch(imported)
                check(committed) { "The $media could not be saved." }
                imported.take(10).forEach { (id, shelfTitle) ->
                    EreaderSync.autoDeliverLocalBook(applicationContext, File(filesDir, id), shelfTitle)
                }
                publish {
                    switchLibrary(media)
                    search.setText("")
                    refreshShelf()
                    if (failures.isEmpty()) showStatus("Imported ${imported.size} $media.")
                    else {
                        showStatus(null)
                        val detail = failures.take(8).joinToString("\n")
                        val extra = if (failures.size > 8) "\nAnd ${failures.size - 8} more." else ""
                        AlertDialog.Builder(this).setTitle("Imported ${imported.size} of ${uris.size} files")
                            .setMessage(detail + extra)
                            .setPositiveButton("Done", null).inkShow(shelfPalette())
                    }
                }
            } finally {
                if (!committed) imported.forEach { (id, _) -> File(filesDir, id).delete() }
            }
        }
    }

    private fun stageDocument(uri: Uri, file: File) {
        contentResolver.openInputStream(uri)?.use { Comic.stage(it, file) }
            ?: error("The selected file could not be opened.")
    }

    private fun importComicFolder(tree: Uri) {
        val useGuided = guided
        importing = true
        showStatus("Importing comic pages…")
        submit {
            val (folderName, pages) = discoverDocuments(contentResolver, tree, ComicPackage.MAX_PAGES, Comic::acceptsPage)
            val file = File(filesDir, "media-${UUID.randomUUID()}.cbz")
            var saved = false
            try {
                ComicPackage.pack(file, pages.map { it.name }) { index ->
                    contentResolver.openInputStream(pages[index].uri) ?: error("A comic page could not be opened.")
                }
                saveImportedComic(file, folderName?.takeIf(String::isNotBlank) ?: "Imported comic", useGuided)
                saved = true
            } finally {
                if (!saved) file.delete()
            }
        }
    }

    private fun saveImportedComic(file: File, title: String, useGuided: Boolean) {
        val book = Comic(file, title)
        val loaded = readPage(book, 0, useGuided)
        if (Thread.currentThread().isInterrupted) throw InterruptedException()
        check(shelf.add(file.name, title)) { "The imported comic could not be saved." }
        EreaderSync.autoDeliverLocalBook(applicationContext, file, title)
        publish { display(book, 0, loaded.image, loaded.panels, cropRect = loaded.cropRect) }
    }

    private fun importAlbum(discover: () -> Pair<String?, List<MediaDocument>>) {
        importing = true
        showStatus("Importing audiobook parts…")
        submit {
            val (folder, documents) = discover()
            val id = "media-${UUID.randomUUID()}.${AudioAlbum.EXTENSION}"
            val directory = File(filesDir, id)
            var saved = false
            try {
                val title = AudioAlbum.import(contentResolver, directory, documents, folder)
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                saved = shelf.add(id, title)
                check(saved) { "The audiobook could not be saved." }
                publish { openAudiobook(ShelfEntry(id, title, 0, -1)) }
            } finally {
                if (!saved) directory.deleteRecursively()
            }
        }
    }

    private fun displayName(uri: Uri): String =
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: "Comic"

    private fun directionKey(book: Comic) = "rtl:${book.storageId}"

    private fun toggleDirection() {
        val book = comic ?: return
        if (importing) return
        rtl = !rtl
        guidedTurns.clear()
        prefs.edit().putBoolean(directionKey(book), rtl).apply()
        dropPrefetch()
        updateButtons()
        if (!guided || savedPanels(book, displayed) != null) {
            prefetchNext(book)
            return
        }
        val page = displayed
        requested = page
        submit {
            val detected = analyze(book, page)
            publish { applyPanels(book, detected) }
        }
    }

    private fun editKey(book: Comic, page: Int) = "panels:${book.storageId}:$page"

    private fun savedPanels(book: Comic, page: Int): List<Panel>? =
        prefs.getString(editKey(book, page), null)?.let(PanelEdits::decode)

    private fun openPanelEditor() {
        val book = comic ?: return
        val image = currentPageImage ?: return
        val page = displayed
        if (requested != page || importing) return
        editPanels(image, panels, rtl) { corrected ->
            if (comic !== book || displayed != page) return@editPanels
            val key = editKey(book, page)
            val change = prefs.edit()
            if (corrected.isEmpty()) change.remove(key) else change.putString(key, PanelEdits.encode(corrected))
            change.apply()
            dropPrefetch()
            previewing = false
            if (corrected.isNotEmpty()) {
                applyPanels(book, corrected)
            } else {
                submit {
                    val detected = analyze(book, page)
                    publish {
                        if (comic === book && displayed == page && requested == page && guided) applyPanels(book, detected)
                    }
                }
            }
        }
    }

    private fun applyPanels(book: Comic, detected: List<Panel>) {
        panels = detected
        panelIndex = if (panels.isEmpty()) -1 else 0
        artwork.frame(panels.getOrNull(panelIndex))
        saveAnchor()
        updateButtons()
        prefetchNext(book)
    }

    private fun analyze(book: Comic, page: Int, useRtl: Boolean = prefs.getBoolean(directionKey(book), false)): List<Panel> {
        savedPanels(book, page)?.let { return it }
        val raster = book.decode(page, ANALYSIS_EDGE, software = true)
        return try {
            detectPanels(raster, useRtl)
        } finally {
            raster.recycle()
        }
    }

    private fun detectPanels(raster: Bitmap, useRtl: Boolean): List<Panel> {
        val pixels = IntArray(raster.width * raster.height)
        raster.getPixels(pixels, 0, raster.width, 0, 0, raster.width, raster.height)
        return PanelDetector.detect(pixels, raster.width, raster.height, useRtl)
    }

    private fun readPage(book: Comic, page: Int, useGuided: Boolean): PreparedPage {
        val useRtl = prefs.getBoolean(directionKey(book), false)
        val useCrop = prefs.getBoolean("comic-autocrop:${book.storageId}", false)
        val edge = previewEdge()
        val corrected = if (useGuided) savedPanels(book, page) else null
        val needPanels = useGuided && corrected == null
        val (image, analysis) = if (needPanels || useCrop) {
            val analysisEdge = if (needPanels) ANALYSIS_EDGE else 360
            book.decodeWithAnalysis(page, edge, analysisEdge) { raster ->
                val pixels = IntArray(raster.width * raster.height)
                raster.getPixels(pixels, 0, raster.width, 0, 0, raster.width, raster.height)
                val detected = if (needPanels) PanelDetector.detect(pixels, raster.width, raster.height, useRtl) else corrected.orEmpty()
                val crop = if (useCrop) ComicPageTools.detectContentBounds(pixels, raster.width, raster.height) else null
                detected to crop
            }
        } else {
            book.decode(page, edge) to (corrected.orEmpty() to null)
        }
        return PreparedPage(book, useGuided, useRtl, image, analysis.first, useCrop, analysis.second)
    }

    private fun openDecoded(
        book: Comic, page: Int, useGuided: Boolean = prefs.getBoolean("guided", false),
        backwards: Boolean = false, initialPanel: Int = 0,
    ) {
        val loaded = readPage(book, page, useGuided)
        publish { display(book, page, loaded.image, loaded.panels, backwards, initialPanel, loaded.cropRect) }
    }

    private fun cancelPrefetch() {
        prefetchGeneration++
        prefetch?.cancel(true)
        prefetch = null
    }

    private fun dropPrefetch() {
        cancelPrefetch()
        recentPages.evictAll()
    }

    private fun cachedPage(book: Comic, page: Int): PreparedPage? = recentPages.get(page)?.takeIf {
        it.book === book && it.guided == guided && it.rtl == rtl &&
            it.autoCrop == prefs.getBoolean("comic-autocrop:${book.storageId}", false)
    }

    private fun prefetchNext(book: Comic, direction: Int = 1) {
        cancelPrefetch()
        val target = displayed + direction
        if (!reading || target !in 0 until book.pageCount || cachedPage(book, target) != null) return
        val token = prefetchGeneration
        val useGuided = guided
        prefetch = worker.submit {
            val loaded = try {
                readPage(book, target, useGuided)
            } catch (_: Exception) {
                return@submit
            }
            runOnUiThread {
                if (!isDestroyed && reading && comic === book && prefetchGeneration == token && guided == useGuided && rtl == loaded.rtl) {
                    recentPages.put(target, loaded)
                }
            }
        }
    }

    private fun saveAnchor() {
        comic?.let { shelf.remember(it.storageId, displayed, panelIndex) }
    }

    private fun chooseReadingMode() {
        val book = comic ?: return
        if (importing) return
        AlertDialog.Builder(this).setTitle("Reading mode")
            .setSingleChoiceItems(arrayOf("Guided view", "Full page", "Two-page view", "Vertical scrolling"),
                if (guided) 0 else 1) { dialog, selected ->
                dialog.dismiss()
                when (selected) {
                    0 -> if (!guided) toggleGuided()
                    1 -> if (guided) toggleGuided()
                    2 -> openSpreadReader(book)
                    3 -> openScrollReader(book)
                }
            }
            .setNegativeButton("Close", null)
            .setNeutralButton(if (rtl) "Use LTR" else "Use RTL") { _, _ -> toggleDirection() }
            .inkShow()
    }

    private fun toggleGuided() {
        val book = comic ?: return
        dropPrefetch()
        guided = !guided
        guidedTurns.clear()
        previewing = false
        prefs.edit().putBoolean("guided", guided).apply()
        panels = emptyList()
        panelIndex = -1
        artwork.frame(null)
        updateButtons()
        if (guided) {
            val page = displayed
            requested = page
            submit {
                val detected = analyze(book, page)
                publish {
                    applyPanels(book, detected)
                }
            }
        } else {
            generation++
            active?.cancel(true)
            requested = displayed
            saveAnchor()
            updateButtons()
            prefetchNext(book)
        }
    }

    private fun display(
        book: Comic, page: Int, image: Bitmap, detected: List<Panel>,
        backwards: Boolean = false, initialPanel: Int = 0, cropRect: PageCropRect? = null,
    ) {
        val first = comic !== book
        if (first) {
            if (reading) endReadingClock()
            dropPrefetch()
        }
        comic = book
        applySavedComicFilter(book.storageId)
        val useCrop = prefs.getBoolean("comic-autocrop:${book.storageId}", false)
        currentPageAutoCrop = if (useCrop) cropRect else null
        rtl = prefs.getBoolean(directionKey(book), false)
        val isSplitWide = !guided && prefs.getBoolean("comic-split-wide:${book.storageId}", false) &&
            ComicPageTools.isWideSpread(image.width, image.height)
        splitHalf = if (backwards && isSplitWide) 1 else 0
        artwork.setAutoCrop(resolvePageViewport(book, image, currentPageAutoCrop))
        val direction = if (first || !reading || guided) 0 else page.compareTo(displayed) * if (rtl) -1 else 1
        displayed = page
        requested = page
        panels = detected
        previewing = false
        panelIndex = if (panels.isEmpty()) -1 else if (backwards) panels.lastIndex else initialPanel.coerceIn(panels.indices)
        artwork.show(image, direction)
        if (guided) artwork.frame(panels.getOrNull(panelIndex))
        if (boundaryStarted != 0L) {
            val started = boundaryStarted
            val cached = boundaryCached
            boundaryStarted = 0L
            if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) {
                artwork.onNextArtworkDraw = {
                    Log.d("InkframePerf", "page boundary input-to-draw ms=${SystemClock.uptimeMillis() - started} prefetched=$cached")
                }
            }
        }
        label.text = shelf.displayTitle(book.storageId, book.title)
        emptyState.visibility = View.GONE
        resumeCard.visibility = View.VISIBLE
        currentPageImage = image
        recentPages.put(page, PreparedPage(book, guided, rtl, image, detected, useCrop, cropRect))
        saveAnchor()
        updateButtons()
        showStatus(null)
        if (first) {
            switchLibrary("comics")
            updateComicIcon(book)
            enterReader()
        } else if (guidedTurns.isEmpty()) {
            prefetchNext(book, if (backwards) -1 else 1)
        }
        scheduleGuidedTurn()
    }

    private fun jumpToPage(target: Int) {
        val book = comic ?: return
        if (importing || target !in 0 until book.pageCount || target == requested) {
            updateButtons()
            return
        }
        guidedTurns.clear()
        val delta = target.compareTo(displayed)
        requestPage(book, target, backwards = delta < 0, initialPanel = 0)
    }

    private fun turn(delta: Int) {
        if (importing || comic == null) return
        if (guided && (requested != displayed || guidedTurns.isNotEmpty())) {
            if (guidedTurns.size < 8) guidedTurns.addLast(delta)
            scheduleGuidedTurn()
            return
        }
        turnNow(delta)
    }

    private fun scheduleGuidedTurn() {
        if (guidedTurnScheduled || guidedTurns.isEmpty() || requested != displayed) return
        guidedTurnScheduled = true
        artwork.postOnAnimation {
            guidedTurnScheduled = false
            if (!reading || !guided || importing || requested != displayed) return@postOnAnimation
            val nextTurn = guidedTurns.removeFirstOrNull() ?: return@postOnAnimation
            turnNow(nextTurn)
            if (guidedTurns.isEmpty() && requested == displayed) {
                comic?.let { prefetchNext(it, nextTurn) }
            }
            scheduleGuidedTurn()
        }
    }

    private fun turnNow(delta: Int) {
        val book = comic ?: return
        if (guided && requested == displayed && panelIndex >= 0 && panelIndex + delta in panels.indices) {
            panelIndex += delta
            previewing = false
            artwork.frame(panels[panelIndex])
            saveAnchor()
            updateButtons()
            return
        }
        val img = currentPageImage
        if (!guided && requested == displayed && img != null &&
            prefs.getBoolean("comic-split-wide:${book.storageId}", false) &&
            ComicPageTools.isWideSpread(img.width, img.height)
        ) {
            if (delta > 0 && splitHalf == 0) {
                splitHalf = 1
                artwork.setAutoCrop(ComicPageTools.splitWideSpreadRect(secondHalf = true, rtl = rtl))
                return
            }
            if (delta < 0 && splitHalf == 1) {
                splitHalf = 0
                artwork.setAutoCrop(ComicPageTools.splitWideSpreadRect(secondHalf = false, rtl = rtl))
                return
            }
        }
        val target = (requested + delta).coerceIn(0, book.pageCount - 1)
        if (target == requested) return
        requestPage(book, target, backwards = delta < 0)
    }

    private fun requestPage(book: Comic, target: Int, backwards: Boolean, initialPanel: Int? = null) {
        requested = target
        val useGuided = guided
        val ready = cachedPage(book, target)
        boundaryStarted = SystemClock.uptimeMillis()
        boundaryCached = ready != null
        if (ready != null) {
            generation++
            active?.cancel(true)
            cancelPrefetch()
            display(book, target, ready.image, ready.panels, backwards = backwards && initialPanel == null,
                initialPanel = initialPanel ?: 0, cropRect = ready.cropRect)
            return
        }
        submit(keepRequestedPageOnFailure = initialPanel == null) {
            openDecoded(book, target, useGuided, backwards = backwards && initialPanel == null,
                initialPanel = initialPanel ?: 0)
        }
    }

    private val jobGeneration = ThreadLocal<Long>()
    private var importing = false

    private fun submit(keepRequestedPageOnFailure: Boolean = false, action: () -> Unit) {
        val token = ++generation
        cancelPrefetch()
        active?.cancel(true)
        active = worker.submit {
            jobGeneration.set(token)
            try {
                action()
            } catch (failure: Exception) {
                publish {
                    boundaryStarted = 0L
                    if (guided || !keepRequestedPageOnFailure) {
                        requested = displayed
                        guidedTurns.clear()
                    }
                    updateButtons()
                    setControls(true)
                    showStatus(failure.message ?: "This comic could not be read.")
                }
            } finally {
                jobGeneration.remove()
            }
        }
    }

    private fun publish(action: () -> Unit) {
        val token = jobGeneration.get()
        runOnUiThread {
            if (!isDestroyed && token == generation) {
                importing = false
                action()
            }
        }
    }

    private fun previewEdge() = resources.displayMetrics.run { maxOf(widthPixels, heightPixels) }.coerceIn(1024, 2880)

    private fun updateButtons() {
        val canGoBack = panelIndex > 0 || requested > 0
        val canGoForward = (panelIndex >= 0 && panelIndex < panels.lastIndex) || requested + 1 < (comic?.pageCount ?: 0)
        previous.isEnabled = if (rtl) canGoForward else canGoBack
        next.isEnabled = if (rtl) canGoBack else canGoForward
        previous.contentDescription = if (rtl) "Next" else "Previous"
        next.contentDescription = if (rtl) "Previous" else "Next"
        directionAction.text = if (rtl) "RTL" else "LTR"
        directionAction.contentDescription = if (rtl) "Right to left. Switch to left to right." else
            "Left to right. Switch to right to left."
        val hasPanel = guided && panelIndex >= 0
        editAction.visibility = if (guided) View.VISIBLE else View.GONE
        previewAction.visibility = if (hasPanel) View.VISIBLE else View.GONE
        previewAction.text = if (previewing) "Back to panel" else "Show full page"
        mode.text = if (guided) "Guided view  ⌄" else "Full page  ⌄"
        mode.contentDescription = "Reading mode. ${if (guided) "Guided view" else "Full page"}"
        val active = comic
        progress.isEnabled = (active?.pageCount ?: 0) > 1
        active?.let {
            if (!scrubbing) {
                progress.max = it.pageCount - 1
                progress.progress = if (rtl) it.pageCount - 1 - displayed else displayed
            }
            val page = "Page ${displayed + 1} of ${it.pageCount}"
            val detail = when {
                previewing -> " · Preview"
                panelIndex >= 0 -> " · Panel ${panelIndex + 1} of ${panels.size}"
                guided -> " · Full page"
                else -> ""
            }
            pageNumber.text = page + detail
            pageNumber.contentDescription = "$page$detail. Open page navigator."
            artwork.contentDescription = "${pageNumber.text}. Activate to show reader controls."
        }
    }

    private fun showStatus(message: String?) {
        status.text = message
        status.visibility = if (message == null) View.GONE else View.VISIBLE
    }

    private fun setControls(visible: Boolean) {
        val show = visible && reading
        controlsVisible = show
        animateChrome(topControls, show, -dp(10).toFloat())
        animateChrome(bottomControls, show, dp(10).toFloat())
        val showSystemBars = !reading || show
        if (Build.VERSION.SDK_INT >= 30) {
            window.insetsController?.apply {
                if (showSystemBars) show(WindowInsets.Type.systemBars())
                else {
                    systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    hide(WindowInsets.Type.systemBars())
                }
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = if (showSystemBars) 0 else 5894
        }
        updateSystemAppearance()
    }

    private fun animateChrome(view: View, show: Boolean, distance: Float) {
        view.animate().cancel()
        if (!ReaderStyle.motionAllowed || !reading) {
            view.alpha = 1f
            view.translationY = 0f
            view.visibility = if (show) View.VISIBLE else View.GONE
            return
        }
        if (show) {
            if (view.visibility != View.VISIBLE) {
                view.alpha = 0f
                view.translationY = distance
                view.visibility = View.VISIBLE
            }
            view.animate().alpha(1f).translationY(0f).setDuration(190)
                .setInterpolator(DecelerateInterpolator()).start()
        } else if (view.visibility == View.VISIBLE) {
            view.animate().alpha(0f).translationY(distance).setDuration(130)
                .withEndAction { if (!controlsVisible) view.visibility = View.GONE }.start()
        }
    }

    override fun onStart() {
        super.onStart()
        started = true
        if (destination == Destination.Community) communityView?.render()
        if (libraryHost.visibility == View.VISIBLE) {
            miniPlayer.attach()
            if (destination == Destination.Library && librarySection == "home") refreshLibraryHome()
        }
        if (reading || epubReader != null) beginReadingClock()
    }

    override fun onStop() {
        started = false
        communityView?.suspendContent()
        miniPlayer.detach()
        if (reading || epubReader != null) endReadingClock()
        epubReader?.checkpoint()
        scrollReader?.checkpoint()
        InkframeWidgetProvider.requestRefresh(this)
        super.onStop()
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            dropPrefetch()
            scrollReader?.trimCache()
        }
    }

    override fun onDestroy() {
        communityView?.closeNative()
        communityAttachments.close()
        homeLoad?.cancel(true)
        librarySearch?.close()
        audioPlayer?.dismiss()
        miniPlayer.detach()
        epubReader?.release()
        closeScrollReader()
        closeSpreadReader()
        shelfCovers.close()
        iconJob?.cancel(true)
        iconWorker.shutdownNow()
        dropPrefetch()
        active?.cancel(true)
        worker.shutdownNow()
        journal.close()
        super.onDestroy()
    }

    companion object {
        private const val ANALYSIS_EDGE = 560
        private const val PICK_COMIC = 1
        private const val PICK_AUDIO_FILES = 2
        private const val PICK_AUDIO_FOLDER = 3
        private const val PICK_COMIC_FOLDER = 4
        private const val PICK_EPUB_FILES = 5
        private const val PICK_SHELF_RESTORE = 6
        private const val SAVE_LIBRARY_BACKUP = 7
        private const val LOAD_LIBRARY_BACKUP = 8
        private const val OPEN_SEARCH_TRACK = 9
        private const val OPEN_SHARED_LIBRARY = 10
        private const val PICK_PROFILE_PHOTO = 11
        private const val PICK_SOUNDTRACK = 12
        private const val OPEN_FREE_AUDIOBOOKS = 13
        private const val OPEN_FREE_LIBRARY = 14
    }
}
