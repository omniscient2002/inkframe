package dev.inkframe

import android.app.Activity
import android.app.AlertDialog
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.PictureInPictureUiState
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Rect
import android.graphics.drawable.Icon
import android.media.AudioManager
import android.media.audiofx.LoudnessEnhancer
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Rational
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.SeekBar
import android.graphics.drawable.GradientDrawable
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.content.ContextCompat
import androidx.media3.common.VideoSize
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.SubtitleView
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.WindowInsets
import android.util.LruCache
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import dev.inkframe.ReaderStyle.dp
import dev.inkframe.ReaderStyle.pressable
import dev.inkframe.ReaderStyle.surface
import dev.inkframe.ReaderStyle.text

internal object VideoColors {
    val background get() = PaletteArea.VIDEO.background
    val surface get() = PaletteArea.VIDEO.surface
    val ink get() = PaletteArea.VIDEO.ink
    val muted get() = PaletteArea.VIDEO.muted
    val accent get() = PaletteArea.VIDEO.accent
}

/** Video sources remain in the selected document provider. Playback progress stays on-device. */
@OptIn(UnstableApi::class)
internal class VideoLibraryActivity : Activity() {
    private val activityClock by lazy { PlaybackActivityClock(this, ActivityJournal.VIDEO) }
    private val thumbnailWorker = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread({ android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND); r.run() }, "InkframeVidThumb").apply { isDaemon = true }
    }
    private val thumbnails = object : LruCache<String, Bitmap>(14 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }
    private var thumbnailGeneration = 0

    private val library by lazy { getSharedPreferences("video-library", MODE_PRIVATE) }
    private var selected: Uri? = null
    private var libraryQuery = ""
    private var libraryFilter = "ALL" // ALL, WATCHING, SERIES, WATCHED
    private var player: ExoPlayer? = null
    private var display: PlayerView? = null
    private lateinit var root: LinearLayout
    private lateinit var status: TextView
    private var playerHeader: View? = null
    private var pipButton: View? = null
    private var hidingForPip = false
    private var subtitlePickerOpen = false
    private var screenLocked = false
    private var holdingSpeed = false
    private var savedSpeedBeforeHold = 1f
    private var loudnessEnhancer: LoudnessEnhancer? = null
    private var boostGainMb = 0
    private var loopPointA: Long? = null
    private var loopPointB: Long? = null
    private var sleepEndAt: Long = 0L
    private var sleepAtVideoEnd = false
    private var osdPill: TextView? = null
    private var unlockPill: View? = null
    private var netflixOverlay: View? = null
    private var playPauseBtn: CinemaIconView? = null
    private var seekBar: SeekBar? = null
    private var timeCurrent: TextView? = null
    private var timeRemaining: TextView? = null
    private var speedChip: TextView? = null
    private var fitChip: CinemaIconView? = null
    private var scrubbingSeekBar = false
    private val uiHandler = Handler(Looper.getMainLooper())
    private val hideOsd = Runnable { osdPill?.visibility = View.GONE }
    private val autoHideControls = Runnable {
        if (player?.isPlaying == true && !scrubbingSeekBar) {
            netflixOverlay?.visibility = View.GONE
        }
    }
    private val cinemaTicker = object : Runnable {
        override fun run() {
            val engine = player
            if (engine != null) {
                val dur = engine.duration.coerceAtLeast(0L)
                val pos = engine.currentPosition.coerceAtLeast(0L)
                if (!scrubbingSeekBar && dur > 0L) {
                    seekBar?.max = dur.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                    seekBar?.progress = pos.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                    timeCurrent?.text = AudioFormats.clock(pos.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
                    timeRemaining?.text = "-${AudioFormats.clock((dur - pos).coerceAtLeast(0L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())}"
                }
                playPauseBtn?.glyph = if (engine.isPlaying) CinemaGlyph.PAUSE else CinemaGlyph.PLAY
                if (engine.isPlaying) {
                    val a = loopPointA
                    val b = loopPointB
                    if (a != null && b != null && b > a && pos >= b) engine.seekTo(a)
                    if (sleepEndAt > 0L && System.currentTimeMillis() >= sleepEndAt) {
                        sleepEndAt = 0L
                        engine.pause()
                        showOsd("🌙 Sleep timer paused playback")
                    }
                }
            }
            uiHandler.postDelayed(this, 350L)
        }
    }
    private val supportsPip by lazy { packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE) }
    private val pipReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == PIP_TOGGLE && isInPictureInPictureMode) {
                player?.let { if (it.playWhenReady) it.pause() else it.play() }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        loadAppAppearance()
        super.onCreate(savedInstanceState)
        MediaCategoryMotion.configureClose(this)
        applyAppSystemBars()
        val requested = if (savedInstanceState == null) intent.getStringExtra(SEARCH_VIDEO)
            ?.takeIf { it in library.getStringSet("files", emptySet()).orEmpty() } else null
        selected = (savedInstanceState?.getString("video") ?: requested)?.let(Uri::parse)
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(VideoColors.background)
            if (android.os.Build.VERSION.SDK_INT >= 30) setOnApplyWindowInsetsListener { view, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                if (hidingForPip) view.setPadding(0, 0, 0, 0)
                else view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                insets
            }
        }
        setContentView(root)
        if (supportsPip) ContextCompat.registerReceiver(this, pipReceiver, IntentFilter(PIP_TOGGLE),
            ContextCompat.RECEIVER_NOT_EXPORTED)
        if (selected == null) showLibrary() else showPlayer(play = requested != null)
        if (savedInstanceState == null && intent.getBooleanExtra(IMPORT_VIDEO, false)) pick(VIDEO, "*/*")
    }

    private fun header(title: String, back: () -> Unit) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(12), dp(6), dp(12), dp(6))
        addView(action("Back", back), LinearLayout.LayoutParams(dp(60), dp(48)))
        addView(text(title, 23f, VideoColors.ink, "serif").apply {
            setSingleLine()
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(12), 0, dp(8), 0)
            isAccessibilityHeading = true
        }, LinearLayout.LayoutParams(0, -2, 1f))
    }

    private fun setCinemaFullscreen(fullscreen: Boolean) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (fullscreen) {
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    private fun onAccentColor(accent: Int): Int {
        val luma = 0.299 * Color.red(accent) + 0.587 * Color.green(accent) + 0.114 * Color.blue(accent)
        return if (luma > 155) 0xFF141414.toInt() else Color.WHITE
    }

    private fun showLibrary() {
        releasePlayer()
        setCinemaFullscreen(false)
        applyAppSystemBars()
        selected = null
        updatePipParams()
        playerHeader = null
        pipButton = null
        display = null
        netflixOverlay = null
        val accent = VideoColors.accent
        val onAccent = onAccentColor(accent)
        root.setBackgroundColor(VideoColors.background)
        root.removeAllViews()
        val topBar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(8))
            addView(CinemaIconView(this@VideoLibraryActivity, CinemaGlyph.BACK, "Back to library", tint = VideoColors.ink) {
                finish()
            }.apply {
                background = pressable(VideoColors.surface, 12)
            }, LinearLayout.LayoutParams(dp(44), dp(44)))
            addView(text("InkFrame Cinema", 22f, VideoColors.ink, "serif").apply {
                setPadding(dp(12), 0, dp(8), 0)
                isAccessibilityHeading = true
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(text("+ Add Video", 14f, onAccent, "sans-serif-medium").apply {
                gravity = Gravity.CENTER
                setPadding(dp(14), 0, dp(14), 0)
                background = pressable(accent, 20)
                setOnClickListener { pick(VIDEO, "*/*") }
            }, LinearLayout.LayoutParams(-2, dp(40)))
        }
        root.addView(topBar)
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(24))
        }
        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(list)
        }
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val generation = ++thumbnailGeneration
        val pending = mutableListOf<Pair<String, ImageView>>()
        val files = library.getStringSet("files", emptySet()).orEmpty()
            .sortedByDescending { library.getLong("opened:$it", 0) }
        if (files.isEmpty()) {
            list.addView(text("Your Cinema library is empty. Tap + Add Video to watch any MP4, MKV, WEBM, or AVI with cinema subtitles.",
                15f, VideoColors.muted), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(24) })
        } else {
            // Theme-matched Featured "Continue Watching" Hero Banner
            val heroKey = files.firstOrNull { !library.getBoolean("watched:$it", false) } ?: files.first()
            val heroUri = Uri.parse(heroKey)
            val heroTitle = title(heroUri)
            val heroPos = library.getLong("position:$heroKey", 0L)
            val heroDur = library.getLong("duration:$heroKey", 0L)
            val heroCard = FrameLayout(this).apply {
                background = surface(VideoColors.surface, 16)
                clipToOutline = true
                setOnClickListener {
                    selected = heroUri
                    showPlayer(play = true)
                }
                setOnLongClickListener {
                    videoItemOptions(heroKey)
                    true
                }
            }
            val heroImg = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                val cached = thumbnails.get(heroKey)
                if (cached != null) setImageBitmap(cached) else pending += heroKey to this
            }
            heroCard.addView(heroImg, FrameLayout.LayoutParams(-1, -1))
            val scrim = View(this).apply {
                background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(0x18000000, 0xBB000000.toInt(), 0xEE000000.toInt()))
            }
            heroCard.addView(scrim, FrameLayout.LayoutParams(-1, -1))
            val heroInfo = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(16), dp(16), dp(14))
                val heroBadgeColor = if (0.299 * Color.red(accent) + 0.587 * Color.green(accent) + 0.114 * Color.blue(accent) < 70) 0xFFE5E5E5.toInt() else accent
                addView(text("CONTINUE WATCHING", 11f, heroBadgeColor, "sans-serif-black"))
                addView(text(heroTitle, 21f, Color.WHITE, "serif").apply {
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
                val rem = VideoCinemaTools.formatRemaining(heroPos, heroDur)
                if (rem.isNotBlank()) addView(text(rem, 13f, 0xFFD8D8D8.toInt()),
                    LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
                addView(text(if (heroPos > 0) "▶\uFE0E  Resume" else "▶\uFE0E  Play Now", 14f, onAccent, "sans-serif-medium").apply {
                    gravity = Gravity.CENTER
                    setPadding(dp(20), dp(8), dp(20), dp(8))
                    background = pressable(accent, 10)
                }, LinearLayout.LayoutParams(-2, dp(40)).apply { topMargin = dp(10) })
            }
            heroCard.addView(heroInfo, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
            if (heroDur > 0L && heroPos > 0L) {
                val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                    max = 100
                    progress = ((heroPos * 100L) / heroDur).toInt().coerceIn(2, 100)
                    progressTintList = android.content.res.ColorStateList.valueOf(accent)
                }
                heroCard.addView(bar, FrameLayout.LayoutParams(-1, dp(4), Gravity.BOTTOM))
            }
            if (libraryQuery.isBlank() && libraryFilter == "ALL") {
                list.addView(heroCard, LinearLayout.LayoutParams(-1, dp(220)).apply { bottomMargin = dp(16) })
            }

            // Search bar & filter chips
            if (files.size > 1 || libraryQuery.isNotBlank()) {
                val searchInput = android.widget.EditText(this).apply {
                    hint = "Search movies & series"
                    contentDescription = "Search Cinema library"
                    isSingleLine = true
                    setText(libraryQuery)
                    setSelection(length())
                    setTextColor(VideoColors.ink)
                    setHintTextColor(VideoColors.muted)
                    setPadding(dp(14), dp(8), dp(14), dp(8))
                    background = surface(VideoColors.surface, 10)
                    imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
                    setOnEditorActionListener { v, _, _ ->
                        libraryQuery = v.text.toString().trim()
                        showLibrary()
                        true
                    }
                }
                val searchRow = LinearLayout(this).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(searchInput, LinearLayout.LayoutParams(0, dp(44), 1f))
                    addView(text(if (libraryQuery.isBlank()) "Search" else "Clear", 13f, accent, "sans-serif-medium").apply {
                        gravity = Gravity.CENTER
                        setPadding(dp(12), 0, dp(12), 0)
                        background = pressable(VideoColors.surface, 10)
                        setOnClickListener {
                            libraryQuery = if (libraryQuery.isBlank()) searchInput.text.toString().trim() else ""
                            showLibrary()
                        }
                    }, LinearLayout.LayoutParams(-2, dp(44)).apply { marginStart = dp(6) })
                }
                list.addView(searchRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
            }

            val filters = listOf("ALL" to "All", "WATCHING" to "Watching", "SERIES" to "Series", "WATCHED" to "Watched")
            val filterRow = LinearLayout(this)
            filters.forEachIndexed { idx, (code, label) ->
                val active = libraryFilter == code
                filterRow.addView(text(label, 12f, if (active) onAccent else VideoColors.ink, "sans-serif-medium").apply {
                    gravity = Gravity.CENTER
                    background = pressable(if (active) accent else VideoColors.surface, 10)
                    setOnClickListener {
                        libraryFilter = code
                        showLibrary()
                    }
                }, LinearLayout.LayoutParams(0, dp(36), 1f).apply { if (idx > 0) marginStart = dp(6) })
            }
            list.addView(filterRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })

            // Grouped Series Shelf when 2+ episodes belong to the same show
            val seriesGroups = files.mapNotNull { key ->
                val raw = library.getString("title:$key", "").orEmpty()
                val ep = VideoCinemaTools.parseSeriesEpisode(raw) ?: return@mapNotNull null
                Triple(key, raw, ep)
            }.groupBy { it.third.seriesName.lowercase(java.util.Locale.ROOT) }
                .values.filter { it.size >= 2 }

            if (seriesGroups.isNotEmpty() && libraryQuery.isBlank() && libraryFilter in setOf("ALL", "SERIES")) {
                list.addView(text("Series", 19f, VideoColors.ink, "serif"),
                    LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
                seriesGroups.forEach { group ->
                    val sortedEps = group.sortedWith(compareBy<Triple<String, String, ParsedEpisodeInfo>> { it.third.season }.thenBy { it.third.episode })
                    val showName = sortedEps.first().third.seriesName
                    val nextEp = sortedEps.firstOrNull { !library.getBoolean("watched:${it.first}", false) } ?: sortedEps.first()
                    val watchedCount = sortedEps.count { library.getBoolean("watched:${it.first}", false) }
                    val seriesCard = LinearLayout(this).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(14), dp(12), dp(14), dp(12))
                        background = pressable(VideoColors.surface, 12)
                        setOnClickListener { openSeriesEpisodes(showName, sortedEps) }
                        addView(LinearLayout(this@VideoLibraryActivity).apply {
                            orientation = LinearLayout.VERTICAL
                            addView(text(showName, 16f, VideoColors.ink, "serif"))
                            addView(text("${sortedEps.size} episodes · $watchedCount watched · Next: ${nextEp.third.code}",
                                12f, accent, "sans-serif-medium"), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
                        }, LinearLayout.LayoutParams(0, -2, 1f))
                        addView(text("Episodes ›", 13f, VideoColors.muted, "sans-serif-medium"))
                    }
                    list.addView(seriesCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
                }
            }

            list.addView(text(if (libraryFilter == "ALL") "My Videos" else filters.first { it.first == libraryFilter }.second,
                19f, VideoColors.ink, "serif"), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6); bottomMargin = dp(10) })
        }

        val matchesQuery = ShelfSearch.query(libraryQuery)
        val filteredFiles = files.filter { key ->
            val raw = library.getString("title:$key", "Video").orEmpty()
            val display = title(Uri.parse(key))
            val watched = library.getBoolean("watched:$key", false)
            val pos = library.getLong("position:$key", 0L)
            val isEp = VideoCinemaTools.parseSeriesEpisode(raw) != null
            val passesFilter = when (libraryFilter) {
                "WATCHING" -> pos > 0L && !watched
                "SERIES" -> isEp
                "WATCHED" -> watched
                else -> true
            }
            passesFilter && (libraryQuery.isBlank() || matchesQuery("$display $raw"))
        }
        if (files.isNotEmpty() && filteredFiles.isEmpty()) {
            list.addView(text("No videos match this filter.", 14f, VideoColors.muted),
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }
        filteredFiles.forEach { key ->
            val uri = Uri.parse(key)
            val title = title(uri)
            val raw = library.getString("title:$key", "").orEmpty()
            val position = library.getLong("position:$key", 0L)
            val duration = library.getLong("duration:$key", 0L)
            val watched = library.getBoolean("watched:$key", false)
            val extBadge = raw.substringAfterLast('.', "").takeIf { it.length in 2..5 }?.uppercase(java.util.Locale.ROOT) ?: "VIDEO"
            val row = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(82)
                setPadding(dp(10), dp(8), dp(12), dp(8))
                background = pressable(VideoColors.surface, 12)
                isFocusable = true
                setOnClickListener {
                    selected = uri
                    showPlayer(play = true)
                }
                setOnLongClickListener {
                    videoItemOptions(key)
                    true
                }
            }
            val thumbFrame = FrameLayout(this)
            val preview = ImageView(this).apply {
                background = surface(VideoColors.background, 8)
                clipToOutline = true
                scaleType = ImageView.ScaleType.CENTER_CROP
                importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
                val cached = thumbnails.get(key)
                if (cached == null) {
                    scaleType = ImageView.ScaleType.CENTER
                    setImageDrawable(InkIconDrawable(InkIcon.VIDEO, VideoColors.muted, dp(24)))
                    pending += key to this
                } else setImageBitmap(cached)
            }
            thumbFrame.addView(preview, FrameLayout.LayoutParams(-1, -1))
            if (duration > 0L && position > 0L) {
                val pct = ((position * 100L) / duration).toInt().coerceIn(2, 100)
                val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                    max = 100
                    progress = pct
                    progressTintList = android.content.res.ColorStateList.valueOf(accent)
                }
                thumbFrame.addView(bar, FrameLayout.LayoutParams(-1, dp(4), Gravity.BOTTOM))
            }
            row.addView(thumbFrame, LinearLayout.LayoutParams(dp(122), dp(68)))
            val copy = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(text(title, 15f, VideoColors.ink, "sans-serif-medium").apply {
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                })
                val rem = if (watched) "✓ Watched" else VideoCinemaTools.formatRemaining(position, duration)
                val bmCount = VideoCinemaTools.decodeBookmarks(library.getString("bookmarks:$key", null)).size
                val meta = listOfNotNull(
                    extBadge,
                    if (position >= 1000L && !watched) "Resume ${AudioFormats.clock(position.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())}" else null,
                    rem.takeIf { it.isNotBlank() },
                    if (bmCount > 0) "$bmCount ${if (bmCount == 1) "scene" else "scenes"}" else null,
                ).joinToString(" · ")
                addView(text(meta, 12f, VideoColors.muted), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
            }
            row.addView(copy, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12) })
            list.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        }
        var decoding = false
        fun loadVisible() {
            if (decoding || generation != thumbnailGeneration) return
            val visible = android.graphics.Rect()
            val index = pending.indexOfFirst { (_, view) -> view.getGlobalVisibleRect(visible) }
            if (index < 0) return
            val (key, preview) = pending.removeAt(index)
            decoding = true
            thumbnailWorker.execute {
                val image = decodeVideoThumbnail(this, Uri.parse(key))
                runOnUiThread {
                    if (generation != thumbnailGeneration) return@runOnUiThread
                    if (image != null) {
                        thumbnails.put(key, image)
                        preview.scaleType = ImageView.ScaleType.CENTER_CROP
                        preview.setImageBitmap(image)
                    }
                    decoding = false
                    loadVisible()
                }
            }
        }
        scroll.setOnScrollChangeListener { _, _, _, _, _ -> loadVisible() }
        scroll.post { loadVisible() }
    }

    private fun showPlayer(play: Boolean = false) {
        val uri = selected ?: return
        thumbnailGeneration++
        releasePlayer()
        screenLocked = false
        loopPointA = null
        loopPointB = null
        setCinemaFullscreen(true)
        root.setBackgroundColor(Color.BLACK)
        root.removeAllViews()
        playerHeader = null
        status = text("", 13f, Color.WHITE).apply { setPadding(dp(16), 0, dp(16), 0); visibility = View.GONE }

        val stage = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        display = PlayerView(this).apply {
            useController = false // Replaced by custom Netflix Cinema Overlay!
            resizeMode = savedFit().mode
            addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
                if (left != oldLeft || top != oldTop || right != oldRight || bottom != oldBottom) updatePipParams()
            }
        }
        applySubtitleStyle()
        stage.addView(display, FrameLayout.LayoutParams(-1, -1))

        // === CUSTOM THEME-MATCHED CINEMA OVERLAY ===
        val playerAccent = VideoColors.accent.let { acc ->
            // Ensure theme accent remains visible on dark video canvas (e.g. Monochrome black -> crisp white)
            val luma = 0.299 * Color.red(acc) + 0.587 * Color.green(acc) + 0.114 * Color.blue(acc)
            if (luma < 65) Color.WHITE else acc
        }
        val onPlayerAccent = onAccentColor(playerAccent)
        val overlay = FrameLayout(this).apply {
            setBackgroundColor(0x66000000)
        }
        netflixOverlay = overlay

        // Top Bar (Vector Back + Title + Vector PiP)
        val topGradient = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(20), dp(16), dp(16))
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xCC000000.toInt(), Color.TRANSPARENT))
            addView(CinemaIconView(this@VideoLibraryActivity, CinemaGlyph.BACK, "Back to library") {
                showLibrary()
            }.apply {
                background = pressable(0x28FFFFFF, 22)
            }, LinearLayout.LayoutParams(dp(44), dp(44)))
            addView(text(title(uri), 17f, Color.WHITE, "sans-serif-medium").apply {
                setSingleLine()
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(dp(12), 0, dp(10), 0)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            if (supportsPip) {
                val control = CinemaIconView(this@VideoLibraryActivity, CinemaGlyph.PIP, "Picture in picture") {
                    enterVideoPip()
                }.apply {
                    background = pressable(0x38FFFFFF, 22)
                }
                pipButton = control
                addView(control, LinearLayout.LayoutParams(dp(44), dp(44)))
            }
        }
        overlay.addView(topGradient, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))

        // Center Vector Transport Controls (↺10 · ▶/❚❚ · 10↻)
        val centerRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            val rew = CinemaIconView(this@VideoLibraryActivity, CinemaGlyph.REWIND_10, "Rewind 10 seconds", strokeDp = 2.2f) {
                player?.let { p -> p.seekTo((p.currentPosition - 10_000L).coerceAtLeast(0L)) }
                showOsd("-10s")
                scheduleAutoHide()
            }.apply { background = pressable(0x30FFFFFF, 30) }

            val pp = CinemaIconView(this@VideoLibraryActivity, CinemaGlyph.PAUSE, "Play or pause", tint = onPlayerAccent, strokeDp = 2.4f) {
                player?.let { p -> if (p.isPlaying) p.pause() else p.play() }
                scheduleAutoHide()
            }.apply { background = pressable(playerAccent, 38) }
            playPauseBtn = pp

            val fwd = CinemaIconView(this@VideoLibraryActivity, CinemaGlyph.FORWARD_10, "Forward 10 seconds", strokeDp = 2.2f) {
                player?.let { p -> p.seekTo((p.currentPosition + 10_000L).coerceAtMost(p.duration.coerceAtLeast(0L))) }
                showOsd("+10s")
                scheduleAutoHide()
            }.apply { background = pressable(0x30FFFFFF, 30) }

            addView(rew, LinearLayout.LayoutParams(dp(60), dp(60)).apply { marginEnd = dp(28) })
            addView(pp, LinearLayout.LayoutParams(dp(76), dp(76)))
            addView(fwd, LinearLayout.LayoutParams(dp(60), dp(60)).apply { marginStart = dp(28) })
        }
        overlay.addView(centerRow, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))

        // Bottom Deck (Theme-Accented Seekbar + Crisp Vector Icon Bar)
        val bottomDeck = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(20), dp(16), dp(22))
            background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(0xDD000000.toInt(), Color.TRANSPARENT))

            val seekRow = LinearLayout(this@VideoLibraryActivity).apply {
                gravity = Gravity.CENTER_VERTICAL
                val cur = text("0:00", 12f, Color.WHITE, "sans-serif-medium")
                val rem = text("-0:00", 12f, 0xFFCCCCCC.toInt(), "sans-serif-medium")
                timeCurrent = cur
                timeRemaining = rem
                val sb = SeekBar(this@VideoLibraryActivity).apply {
                    progressTintList = android.content.res.ColorStateList.valueOf(playerAccent)
                    thumbTintList = android.content.res.ColorStateList.valueOf(playerAccent)
                    progressBackgroundTintList = android.content.res.ColorStateList.valueOf(0x55FFFFFF)
                    setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                        override fun onStartTrackingTouch(s: SeekBar) {
                            scrubbingSeekBar = true
                            uiHandler.removeCallbacks(autoHideControls)
                        }
                        override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                            if (fromUser) cur.text = AudioFormats.clock(p)
                        }
                        override fun onStopTrackingTouch(s: SeekBar) {
                            scrubbingSeekBar = false
                            player?.seekTo(s.progress.toLong())
                            scheduleAutoHide()
                        }
                    })
                }
                seekBar = sb
                addView(cur, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) })
                addView(sb, LinearLayout.LayoutParams(0, -2, 1f))
                addView(rem, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
            }
            addView(seekRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

            val actionsRow = LinearLayout(this@VideoLibraryActivity).apply {
                gravity = Gravity.CENTER
                fun iconBtn(glyph: CinemaGlyph, desc: String, run: () -> Unit) =
                    CinemaIconView(this@VideoLibraryActivity, glyph, desc) {
                        run()
                        scheduleAutoHide()
                    }.apply {
                        background = pressable(0x28FFFFFF, 22)
                    }
                val sp = text("1.0×", 13f, Color.WHITE, "sans-serif-medium").apply {
                    gravity = Gravity.CENTER
                    contentDescription = "Playback speed"
                    setPadding(dp(12), 0, dp(12), 0)
                    background = pressable(0x28FFFFFF, 22)
                    setOnClickListener { chooseSpeed(); scheduleAutoHide() }
                }
                speedChip = sp
                val ft = iconBtn(CinemaGlyph.FIT, "Video fit (${savedFit().label})") { chooseVideoFit() }
                fitChip = ft
                val gap = dp(8)
                val sz = dp(44)
                addView(sp, LinearLayout.LayoutParams(-2, sz).apply { marginEnd = gap })
                addView(iconBtn(CinemaGlyph.LOCK, "Lock screen") { toggleScreenLock(true) }, LinearLayout.LayoutParams(sz, sz).apply { marginEnd = gap })
                addView(iconBtn(CinemaGlyph.SUBTITLES, "Subtitles") { chooseTracks(C.TRACK_TYPE_TEXT) }, LinearLayout.LayoutParams(sz, sz).apply { marginEnd = gap })
                addView(iconBtn(CinemaGlyph.BOOST, "Audio boost") { chooseAudioBoost() }, LinearLayout.LayoutParams(sz, sz).apply { marginEnd = gap })
                addView(ft, LinearLayout.LayoutParams(sz, sz).apply { marginEnd = gap })
                addView(iconBtn(CinemaGlyph.ROTATE, "Rotate screen") { toggleOrientation() }, LinearLayout.LayoutParams(sz, sz).apply { marginEnd = gap })
                addView(iconBtn(CinemaGlyph.MORE, "More options") { playbackOptions() }, LinearLayout.LayoutParams(sz, sz))
            }
            addView(actionsRow, LinearLayout.LayoutParams(-1, -2))
        }
        overlay.addView(bottomDeck, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        stage.addView(overlay, FrameLayout.LayoutParams(-1, -1))

        val pill = text("", 15f, Color.WHITE, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(8), dp(16), dp(8))
            background = surface(0xCC111418.toInt(), 20, playerAccent)
            visibility = View.GONE
        }
        osdPill = pill
        stage.addView(pill, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
            topMargin = dp(24)
        })

        val unlock = CinemaIconView(this, CinemaGlyph.UNLOCK, "Unlock screen", tint = onPlayerAccent) {
            toggleScreenLock(false)
        }.apply {
            background = pressable(playerAccent, 26)
            visibility = View.GONE
        }
        unlockPill = unlock
        stage.addView(unlock, FrameLayout.LayoutParams(dp(52), dp(52), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = dp(28)
        })

        attachCinemaGestures(stage)
        root.addView(stage, LinearLayout.LayoutParams(-1, -1))
        openPlayback(play)
        scheduleAutoHide()
        uiHandler.removeCallbacks(cinemaTicker)
        uiHandler.postDelayed(cinemaTicker, 350L)
        setPipChromeHidden(isInPictureInPictureMode)
    }

    private fun scheduleAutoHide() {
        uiHandler.removeCallbacks(autoHideControls)
        if (!screenLocked && !hidingForPip) {
            netflixOverlay?.visibility = View.VISIBLE
            uiHandler.postDelayed(autoHideControls, 3500L)
        }
    }

    private fun showOsd(message: String, autoHideMs: Long = 1200L) {
        osdPill?.apply {
            text = message
            visibility = View.VISIBLE
        }
        uiHandler.removeCallbacks(hideOsd)
        if (autoHideMs > 0L) uiHandler.postDelayed(hideOsd, autoHideMs)
    }

    private fun toggleScreenLock(locked: Boolean) {
        screenLocked = locked
        if (locked) {
            uiHandler.removeCallbacks(autoHideControls)
            netflixOverlay?.visibility = View.GONE
        } else {
            scheduleAutoHide()
        }
        unlockPill?.visibility = if (locked) View.VISIBLE else View.GONE
        showOsd(if (locked) "🔒 Screen locked" else "🔓 Screen unlocked")
    }

    private fun toggleOrientation() {
        val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        requestedOrientation = if (landscape) ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    }

    private fun attachCinemaGestures(stage: FrameLayout) {
        val audioManager = getSystemService(AUDIO_SERVICE) as AudioManager
        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        var mode = 0 // 0=none, 1=brightness, 2=volume, 3=seek
        var startX = 0f
        var startY = 0f
        var startBright = 0.5f
        var startVol = 0
        var startPos = 0L

        val detector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true

            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (screenLocked) return true
                val visible = netflixOverlay?.visibility == View.VISIBLE
                if (visible) {
                    uiHandler.removeCallbacks(autoHideControls)
                    netflixOverlay?.visibility = View.GONE
                } else {
                    scheduleAutoHide()
                }
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (screenLocked) return true
                val engine = player ?: return false
                val rightHalf = e.x > stage.width / 2f
                val delta = if (rightHalf) 10_000L else -10_000L
                val target = (engine.currentPosition + delta).coerceIn(0L, engine.duration.coerceAtLeast(0L))
                engine.seekTo(target)
                showOsd(if (rightHalf) "⏩ +10s" else "⏪ -10s")
                return true
            }

            override fun onLongPress(e: MotionEvent) {
                if (screenLocked || mode != 0) return
                val engine = player ?: return
                if (!engine.isPlaying) return
                holdingSpeed = true
                savedSpeedBeforeHold = engine.playbackParameters.speed
                engine.setPlaybackSpeed(2.0f)
                showOsd("2.0× Speed (hold)", autoHideMs = 0L)
            }
        })

        stage.setOnTouchListener { _, event ->
            if (screenLocked) {
                if (event.action == MotionEvent.ACTION_UP) {
                    unlockPill?.visibility = View.VISIBLE
                }
                return@setOnTouchListener true
            }
            detector.onTouchEvent(event)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    mode = 0
                    startX = event.x
                    startY = event.y
                    startBright = window.attributes.screenBrightness.let { if (it < 0f) 0.5f else it }
                    startVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                    startPos = player?.currentPosition ?: 0L
                }
                MotionEvent.ACTION_MOVE -> {
                    if (holdingSpeed) return@setOnTouchListener true
                    val dx = event.x - startX
                    val dy = startY - event.y
                    val slop = dp(24).toFloat()
                    if (mode == 0) {
                        if (kotlin.math.abs(dy) > slop && kotlin.math.abs(dy) > kotlin.math.abs(dx)) {
                            mode = if (startX < stage.width * 0.4f) 1 else if (startX > stage.width * 0.6f) 2 else 0
                        } else if (kotlin.math.abs(dx) > slop && kotlin.math.abs(dx) > kotlin.math.abs(dy)) {
                            mode = 3
                        }
                    }
                    when (mode) {
                        1 -> {
                            val h = stage.height.coerceAtLeast(1).toFloat()
                            val nextB = (startBright + (dy / (h * 0.7f))).coerceIn(0.05f, 1.0f)
                            window.attributes = window.attributes.apply { screenBrightness = nextB }
                            showOsd("☀️ ${(nextB * 100).toInt()}%")
                            return@setOnTouchListener true
                        }
                        2 -> {
                            val h = stage.height.coerceAtLeast(1).toFloat()
                            val nextV = (startVol + ((dy / (h * 0.6f)) * maxVol).toInt()).coerceIn(0, maxVol)
                            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, nextV, 0)
                            showOsd("🔊 ${(nextV * 100) / maxVol}%")
                            return@setOnTouchListener true
                        }
                        3 -> {
                            val engine = player ?: return@setOnTouchListener true
                            val deltaMs = ((dx / stage.width.coerceAtLeast(1)) * 90_000f).toLong()
                            val target = (startPos + deltaMs).coerceIn(0L, engine.duration.coerceAtLeast(0L))
                            engine.seekTo(target)
                            val sign = if (deltaMs >= 0) "+" else "-"
                            showOsd("${AudioFormats.clock(target.toInt())} ($sign${kotlin.math.abs(deltaMs / 1000)}s)")
                            return@setOnTouchListener true
                        }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (holdingSpeed) {
                        holdingSpeed = false
                        player?.setPlaybackSpeed(savedSpeedBeforeHold)
                        showOsd("Speed ${savedSpeedBeforeHold}×", autoHideMs = 700L)
                        return@setOnTouchListener true
                    }
                }
            }
            true
        }
    }

    private fun canEnterPip(): Boolean =
        supportsPip && !subtitlePickerOpen && player?.let { it.currentTracks.containsType(C.TRACK_TYPE_VIDEO) &&
            it.playbackState != Player.STATE_ENDED && it.playerError == null } == true

    private fun pipParams(): PictureInPictureParams {
        val engine = player
        val size = engine?.videoSize ?: VideoSize.UNKNOWN
        val params = PictureInPictureParams.Builder().setAspectRatio(Rational(pipRatioNumerator(
            size.width, size.height, size.pixelWidthHeightRatio,
        ), 10000))
        val source = display?.videoSurfaceView ?: display
        val bounds = Rect()
        if (source?.getGlobalVisibleRect(bounds) == true && !bounds.isEmpty) params.setSourceRectHint(bounds)
        if (engine != null) {
            val playing = engine.playWhenReady
            val label = if (playing) "Pause" else "Play"
            val icon = Icon.createWithResource(this,
                if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play)
            val intent = PendingIntent.getBroadcast(this, 0, Intent(PIP_TOGGLE).setPackage(packageName),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            params.setActions(listOf(RemoteAction(icon, label, label, intent)))
        }
        if (Build.VERSION.SDK_INT >= 31) {
            params.setAutoEnterEnabled(canEnterPip() && engine?.isPlaying == true)
        }
        return params.build()
    }

    private fun updatePipParams() {
        if (!supportsPip || isFinishing) return
        val allowed = canEnterPip()
        pipButton?.isEnabled = allowed
        pipButton?.alpha = if (allowed) 1f else .48f
        runCatching { setPictureInPictureParams(pipParams()) }
    }

    private fun enterVideoPip() {
        if (!canEnterPip()) return
        val entered = runCatching { enterPictureInPictureMode(pipParams()) }.getOrDefault(false)
        if (!entered) inkNotice("Picture-in-picture is unavailable. Check Android’s app settings.", DialogPalette.Video)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT < 31 && canEnterPip() && player?.isPlaying == true) {
            runCatching { enterPictureInPictureMode(pipParams()) }
        }
    }

    override fun onPictureInPictureUiStateChanged(pipState: PictureInPictureUiState) {
        super.onPictureInPictureUiStateChanged(pipState)
        if (Build.VERSION.SDK_INT >= 35 && pipState.isTransitioningToPip) setPipChromeHidden(true)
    }

    override fun onPictureInPictureModeChanged(inPip: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(inPip, newConfig)
        setPipChromeHidden(inPip)
        root.requestApplyInsets()
        updatePipParams()
    }

    private fun setPipChromeHidden(hidden: Boolean) {
        hidingForPip = hidden
        if (hidden) {
            uiHandler.removeCallbacks(autoHideControls)
            netflixOverlay?.visibility = View.GONE
        } else if (!screenLocked) {
            scheduleAutoHide()
        }
        display?.let { view ->
            view.useController = false
            view.resizeMode = if (hidden) AspectRatioFrameLayout.RESIZE_MODE_FIT else savedFit().mode
        }
        root.requestApplyInsets()
    }

    private fun playbackOptions() {
        val engine = player ?: return
        val boostLabel = if (boostGainMb == 0) "Off" else "+${boostGainMb / 100} dB"
        val loopLabel = when {
            loopPointA != null && loopPointB != null -> "Active (Clear)"
            loopPointA != null -> "Set Point B"
            else -> "Set Point A"
        }
        val sleepLabel = when {
            sleepAtVideoEnd -> "End of video"
            sleepEndAt > System.currentTimeMillis() -> "${((sleepEndAt - System.currentTimeMillis()) / 60_000L) + 1}m left"
            else -> "Off"
        }
        val subOffset = selected?.let { library.getLong("subtitle-offset:$it", 0L) } ?: 0L
        val bmCount = selected?.let { VideoCinemaTools.decodeBookmarks(library.getString("bookmarks:$it", null)).size } ?: 0
        val repeatOn = engine.repeatMode == Player.REPEAT_MODE_ONE
        val options = arrayOf(
            "Playback speed · ${engine.playbackParameters.speed}×",
            "Video fit · ${savedFit().label}",
            "Dialogue / Audio boost · $boostLabel",
            "Audio track",
            "Subtitle track & files",
            "Subtitle appearance (Netflix style)",
            "Subtitle sync offset · ${if (subOffset >= 0) "+$subOffset" else "$subOffset"}ms",
            if (bmCount > 0) "Scene bookmarks ($bmCount)" else "Scene bookmarks",
            "Skip intro (+85s)",
            if (repeatOn) "Repeat video · On" else "Repeat video · Off",
            "Capture scene frame (PNG)",
            "Sleep timer · $sleepLabel",
            "A–B scene loop · $loopLabel",
        )
        AlertDialog.Builder(this).setTitle("Cinema options").setItems(options) { _, index ->
            when (index) {
                0 -> chooseSpeed()
                1 -> chooseVideoFit()
                2 -> chooseAudioBoost()
                3 -> chooseTracks(C.TRACK_TYPE_AUDIO)
                4 -> chooseTracks(C.TRACK_TYPE_TEXT)
                5 -> chooseSubtitleAppearance()
                6 -> chooseSubtitleOffset()
                7 -> openSceneBookmarks()
                8 -> {
                    val dur = engine.duration
                    val target = (engine.currentPosition + 85_000L).let { if (dur > 0L) it.coerceAtMost(dur - 500L) else it }
                    engine.seekTo(target.coerceAtLeast(0L))
                    showOsd("⏩ Skipped intro (+85s)")
                }
                9 -> {
                    val next = !repeatOn
                    engine.repeatMode = if (next) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
                    showOsd(if (next) "🔁 Repeat video on" else "Repeat video off")
                }
                10 -> captureSceneFrame()
                11 -> chooseSleepTimer()
                12 -> handleAbLoop()
            }
        }.setNegativeButton("Close", null).inkShow(DialogPalette.Video)
    }

    private fun captureSceneFrame() {
        val videoUri = selected ?: return
        val posMs = player?.currentPosition?.coerceAtLeast(0L) ?: return
        val videoTitle = VideoCinemaTools.prettyMediaTitle(library.getString("title:$videoUri", "Scene") ?: "Scene")
        showOsd("📸 Capturing frame…")
        Thread {
            val saved = runCatching {
                val retriever = android.media.MediaMetadataRetriever()
                try {
                    retriever.setDataSource(this, videoUri)
                    val bmp = retriever.getFrameAtTime(posMs * 1000L, android.media.MediaMetadataRetriever.OPTION_CLOSEST)
                        ?: retriever.getFrameAtTime(posMs * 1000L, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                        ?: error("Could not decode frame at this timestamp.")
                    try {
                        val safeName = videoTitle.replace(Regex("[^A-Za-z0-9_-]"), "_").take(40).ifBlank { "inkframe_scene" }
                        val filename = "${safeName}_${posMs / 1000}s.png"
                        val values = android.content.ContentValues().apply {
                            put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, filename)
                            put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/png")
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Inkframe")
                            }
                        }
                        val outUri = contentResolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                            ?: error("Couldn’t create gallery image.")
                        contentResolver.openOutputStream(outUri)?.use { out ->
                            bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
                        } ?: error("Couldn’t write frame PNG.")
                        filename
                    } finally {
                        bmp.recycle()
                    }
                } finally {
                    runCatching { retriever.release() }
                }
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                saved.fold(
                    onSuccess = { name -> showOsd("📸 Saved $name to Pictures/Inkframe") },
                    onFailure = { e -> inkNotice(e.message ?: "Frame capture unavailable for this video", DialogPalette.Video) },
                )
            }
        }.start()
    }

    private fun openSceneBookmarks() {
        val uri = selected ?: return
        val engine = player ?: return
        val key = "bookmarks:$uri"
        val current = VideoCinemaTools.decodeBookmarks(library.getString(key, null))
        val dialog = AlertDialog.Builder(this).setTitle("Scene bookmarks")
            .setNegativeButton("Close", null)
            .setPositiveButton("Bookmark ${AudioFormats.clock(engine.currentPosition.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())}") { _, _ ->
                val pos = engine.currentPosition
                val noteField = android.widget.EditText(this).apply {
                    hint = "Optional scene note"
                    isSingleLine = true
                }
                val box = LinearLayout(this).apply {
                    setPadding(dp(20), dp(8), dp(20), dp(4))
                    addView(noteField, LinearLayout.LayoutParams(-1, dp(52)))
                }
                AlertDialog.Builder(this).setTitle("Save scene bookmark").setView(box)
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Save") { _, _ ->
                        val updated = current + VideoBookmark(pos, noteField.text.toString().trim().take(120))
                        library.edit().putString(key, VideoCinemaTools.encodeBookmarks(updated)).apply()
                        showOsd("🔖 Scene bookmarked")
                    }.inkShow(DialogPalette.Video)
            }
        if (current.isEmpty()) {
            dialog.setMessage("Save timestamps for favorite scenes, chapters, or lecture moments.")
        } else {
            val labels = current.map { bm ->
                val tc = AudioFormats.clock(bm.positionMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
                if (bm.note.isBlank()) tc else "$tc · ${bm.note}"
            }.toTypedArray()
            dialog.setItems(labels) { _, which ->
                val chosen = current[which]
                AlertDialog.Builder(this).setTitle(labels[which])
                    .setPositiveButton("Jump here") { _, _ ->
                        engine.seekTo(chosen.positionMs)
                        showOsd("Jumped to ${AudioFormats.clock(chosen.positionMs.toInt())}")
                    }
                    .setNeutralButton("Remove") { _, _ ->
                        library.edit().putString(key, VideoCinemaTools.encodeBookmarks(current - chosen)).apply()
                        openSceneBookmarks()
                    }
                    .setNegativeButton("Back") { _, _ -> openSceneBookmarks() }
                    .inkShow(DialogPalette.Video)
            }
        }
        dialog.inkShow(DialogPalette.Video)
    }

    private fun openSeriesEpisodes(showName: String, episodes: List<Triple<String, String, ParsedEpisodeInfo>>) {
        val labels = episodes.map { (key, _, info) ->
            val watched = library.getBoolean("watched:$key", false)
            val pos = library.getLong("position:$key", 0L)
            val tag = when {
                watched -> "✓ Watched"
                pos > 0L -> "Resume ${AudioFormats.clock(pos.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())}"
                else -> "Unwatched"
            }
            "${info.code} · $tag"
        }.toTypedArray()
        AlertDialog.Builder(this).setTitle(showName)
            .setItems(labels) { _, which ->
                selected = Uri.parse(episodes[which].first)
                showPlayer(play = true)
            }.setNegativeButton("Close", null).inkShow(DialogPalette.Video)
    }

    private fun videoItemOptions(key: String) {
        val uri = Uri.parse(key)
        val watched = library.getBoolean("watched:$key", false)
        val items = arrayOf(
            "Play from beginning",
            if (watched) "Mark as unwatched" else "Mark as watched",
            "Rename title",
            "Remove from Cinema library",
        )
        AlertDialog.Builder(this).setTitle(title(uri)).setItems(items) { _, which ->
            when (which) {
                0 -> {
                    library.edit().remove("position:$key").putBoolean("watched:$key", false).apply()
                    selected = uri
                    showPlayer(play = true)
                }
                1 -> {
                    library.edit().putBoolean("watched:$key", !watched).apply()
                    if (!watched) library.edit().remove("position:$key").apply()
                    showLibrary()
                }
                2 -> {
                    val field = android.widget.EditText(this).apply {
                        isSingleLine = true
                        setText(title(uri))
                        selectAll()
                    }
                    val box = LinearLayout(this).apply {
                        setPadding(dp(20), dp(8), dp(20), dp(4))
                        addView(field, LinearLayout.LayoutParams(-1, dp(52)))
                    }
                    AlertDialog.Builder(this).setTitle("Rename video").setView(box)
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Save") { _, _ ->
                            val clean = field.text.toString().trim()
                            if (clean.isNotEmpty()) {
                                library.edit().putString("custom-title:$key", clean).apply()
                                showLibrary()
                            }
                        }.inkShow(DialogPalette.Video)
                }
                3 -> {
                    AlertDialog.Builder(this).setTitle("Remove from Cinema?")
                        .setMessage("Removes this video entry and saved progress from Inkframe. Your original file on device storage is not deleted.")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Remove") { _, _ ->
                            val remaining = library.getStringSet("files", emptySet()).orEmpty() - key
                            library.edit()
                                .putStringSet("files", remaining)
                                .remove("position:$key").remove("duration:$key")
                                .remove("opened:$key").remove("watched:$key")
                                .remove("custom-title:$key").remove("bookmarks:$key")
                                .apply()
                            thumbnails.remove(key)
                            showLibrary()
                        }.inkShow(DialogPalette.Video)
                }
            }
        }.setNegativeButton("Close", null).inkShow(DialogPalette.Video)
    }

    private fun chooseAudioBoost() {
        val levels = listOf("Off" to 0, "+50% (+4 dB)" to 400, "+100% (+8 dB)" to 800, "+150% (+12 dB)" to 1200, "+200% (+15 dB)" to 1500)
        val current = levels.indexOfFirst { it.second == boostGainMb }.coerceAtLeast(0)
        AlertDialog.Builder(this).setTitle("Dialogue & audio boost")
            .setSingleChoiceItems(levels.map { it.first }.toTypedArray(), current) { d, idx ->
                boostGainMb = levels[idx].second
                applyAudioBoost()
                showOsd("🔊 Audio boost: ${levels[idx].first}")
                d.dismiss()
            }.setNegativeButton("Close", null).inkShow(DialogPalette.Video)
    }

    private fun applyAudioBoost() {
        val engine = player ?: return
        runCatching {
            loudnessEnhancer?.release()
            loudnessEnhancer = null
            if (boostGainMb > 0 && engine.audioSessionId != C.AUDIO_SESSION_ID_UNSET) {
                loudnessEnhancer = LoudnessEnhancer(engine.audioSessionId).apply {
                    setTargetGain(boostGainMb)
                    enabled = true
                }
            }
        }
    }

    private fun chooseSubtitleAppearance() {
        val styles = listOf(
            "Netflix Clean (White · Drop Shadow · Large)",
            "Cinema Box (White · Dark Pill · Normal)",
            "Classic Yellow (Yellow · Drop Shadow · Large)",
            "Cinema XL (White · High Contrast · XL)",
        )
        val current = library.getInt("subtitle-style", 0).coerceIn(0, styles.lastIndex)
        AlertDialog.Builder(this).setTitle("Subtitle appearance")
            .setSingleChoiceItems(styles.toTypedArray(), current) { d, idx ->
                library.edit().putInt("subtitle-style", idx).apply()
                applySubtitleStyle()
                showOsd("CC Style updated")
                d.dismiss()
            }.setNegativeButton("Close", null).inkShow(DialogPalette.Video)
    }

    private fun applySubtitleStyle() {
        val sub = display?.subtitleView ?: return
        val styleIdx = library.getInt("subtitle-style", 0)
        val (fg, bg, edgeType, size) = when (styleIdx) {
            1 -> listOf(Color.WHITE, 0xB3000000.toInt(), CaptionStyleCompat.EDGE_TYPE_NONE, SubtitleView.DEFAULT_TEXT_SIZE_FRACTION)
            2 -> listOf(0xFFFFE066.toInt(), Color.TRANSPARENT, CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW, SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * 1.2f)
            3 -> listOf(Color.WHITE, 0xE6000000.toInt(), CaptionStyleCompat.EDGE_TYPE_OUTLINE, SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * 1.45f)
            else -> listOf(Color.WHITE, Color.TRANSPARENT, CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW, SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * 1.2f)
        }
        sub.setStyle(CaptionStyleCompat(fg as Int, bg as Int, Color.TRANSPARENT, edgeType as Int, Color.BLACK, null))
        sub.setFractionalTextSize(size as Float)
    }

    private fun chooseSubtitleOffset() {
        val uri = selected ?: return
        val offsets = listOf(-1000L, -500L, -200L, 0L, 200L, 500L, 1000L)
        val cur = library.getLong("subtitle-offset:$uri", 0L)
        AlertDialog.Builder(this).setTitle("Subtitle sync offset")
            .setSingleChoiceItems(offsets.map { if (it >= 0) "+${it}ms" else "${it}ms" }.toTypedArray(), offsets.indexOf(cur).coerceAtLeast(3)) { d, idx ->
                library.edit().putLong("subtitle-offset:$uri", offsets[idx]).apply()
                checkpoint()
                openPlayback(play = player?.isPlaying == true)
                showOsd("CC Offset ${offsets[idx]}ms")
                d.dismiss()
            }.setNegativeButton("Close", null).inkShow(DialogPalette.Video)
    }

    private fun chooseSleepTimer() {
        val choices = listOf("Off" to 0L, "15 minutes" to 15L, "30 minutes" to 30L, "45 minutes" to 45L, "60 minutes" to 60L, "End of video" to -1L)
        AlertDialog.Builder(this).setTitle("Sleep timer")
            .setItems(choices.map { it.first }.toTypedArray()) { _, idx ->
                val mins = choices[idx].second
                sleepAtVideoEnd = mins == -1L
                sleepEndAt = if (mins > 0L) System.currentTimeMillis() + mins * 60_000L else 0L
                showOsd("🌙 Sleep timer: ${choices[idx].first}")
            }.setNegativeButton("Close", null).inkShow(DialogPalette.Video)
    }

    private fun handleAbLoop() {
        val engine = player ?: return
        when {
            loopPointA == null -> {
                loopPointA = engine.currentPosition
                showOsd("🔁 Loop Point A set (${AudioFormats.clock(engine.currentPosition.toInt())})")
            }
            loopPointB == null -> {
                val b = engine.currentPosition
                if (b > (loopPointA ?: 0L)) {
                    loopPointB = b
                    engine.seekTo(loopPointA!!)
                    showOsd("🔁 Looping A–B scene")
                } else {
                    showOsd("Point B must be after Point A")
                }
            }
            else -> {
                loopPointA = null
                loopPointB = null
                showOsd("🔁 A–B loop cleared")
            }
        }
    }

    private enum class VideoFit(val label: String, val mode: Int) {
        FIT("Fit", AspectRatioFrameLayout.RESIZE_MODE_FIT),
        CROP("Crop to fill", AspectRatioFrameLayout.RESIZE_MODE_ZOOM),
        STRETCH("Stretch", AspectRatioFrameLayout.RESIZE_MODE_FILL),
    }

    private fun savedFit() = VideoFit.entries.firstOrNull { it.name == library.getString("video-fit", null) }
        ?: VideoFit.FIT

    private fun chooseVideoFit() {
        val modes = VideoFit.entries
        AlertDialog.Builder(this).setTitle("Video fit")
            .setSingleChoiceItems(modes.map(VideoFit::label).toTypedArray(), modes.indexOf(savedFit())) { dialog, index ->
                val choice = modes[index]
                library.edit().putString("video-fit", choice.name).apply()
                fitChip?.contentDescription = "Video fit (${choice.label})"
                showOsd("Fit: ${choice.label}")
                if (!isInPictureInPictureMode) display?.resizeMode = choice.mode
                dialog.dismiss()
            }.setNegativeButton("Close", null).inkShow(DialogPalette.Video)
    }

    private fun chooseSpeed() {
        val engine = player ?: return
        val speeds = listOf(.5f, .75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f)
        AlertDialog.Builder(this).setTitle("Playback speed")
            .setSingleChoiceItems(speeds.map { "${it}×" }.toTypedArray(), speeds.indexOf(engine.playbackParameters.speed)) { dialog, index ->
                if (player === engine) {
                    engine.setPlaybackSpeed(speeds[index])
                    speedChip?.text = "${speeds[index]}×"
                }
                dialog.dismiss()
            }.setNegativeButton("Close", null).inkShow(DialogPalette.Video)
    }

    private fun chooseTracks(type: Int) {
        val engine = player ?: return
        val captions = type == C.TRACK_TYPE_TEXT
        val tracks = engine.currentTracks.groups.filter { it.type == type }.flatMap { group ->
            (0 until group.length).filter { group.isTrackSupported(it) }.map { group to it }
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(if (captions) "Subtitle track" else "Audio track")
            .setNegativeButton("Close", null)
        if (captions) {
            dialog.setNeutralButton("Add subtitle file") { _, _ -> pick(SUBTITLE, "*/*") }
            dialog.setPositiveButton("Search online") { _, _ ->
                val q = java.net.URLEncoder.encode(VideoCinemaTools.prettyMediaTitle(title(selected ?: return@setPositiveButton)), "UTF-8")
                runCatching {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.opensubtitles.org/en/search2/sublanguageid-eng/moviename-$q")))
                }
            }
        }
        if (tracks.isEmpty()) {
            dialog.setMessage(if (captions) "No compatible subtitles are loaded." else "No selectable audio tracks.")
        } else {
            val labels = listOf(if (captions) "Off" else "Automatic") + tracks.mapIndexed { index, (group, track) ->
                val format = group.getTrackFormat(track)
                format.label ?: format.language?.takeUnless { it == "und" }
                    ?.let { java.util.Locale.forLanguageTag(it).displayLanguage.takeIf(String::isNotBlank) }
                    ?: "Track ${index + 1}"
            }
            val selected = tracks.indexOfFirst { (group, track) -> group.isTrackSelected(track) } + 1
            dialog.setSingleChoiceItems(labels.toTypedArray(), selected) { picker, index ->
                if (player === engine) {
                    val parameters = engine.trackSelectionParameters.buildUpon()
                        .clearOverridesOfType(type).setTrackTypeDisabled(type, captions && index == 0)
                    tracks.getOrNull(index - 1)?.let { (group, track) ->
                        parameters.setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, track))
                    }
                    engine.trackSelectionParameters = parameters.build()
                }
                picker.dismiss()
            }
        }
        dialog.inkShow(DialogPalette.Video)
    }

    private fun openPlayback(play: Boolean) {
        val uri = selected ?: return
        val item = MediaItem.Builder().setUri(uri)
        library.getString("subtitle:$uri", null)?.let { stored ->
            val rawUri = Uri.parse(stored)
            val ext = library.getString("subtitle-ext:$uri", null)
                ?: if (library.getBoolean("subtitle-vtt:$uri", false)) "vtt" else "srt"
            val offsetMs = library.getLong("subtitle-offset:$uri", 0L)
            val finalSubUri = if (offsetMs != 0L && ext in setOf("srt", "vtt")) {
                runCatching {
                    val shifted = contentResolver.openInputStream(rawUri)?.bufferedReader()?.use { it.readText() }
                        ?.let { VideoCinemaTools.shiftSubtitles(it, offsetMs) }
                    if (shifted != null) {
                        val tmp = java.io.File(cacheDir, "shifted_sub.$ext")
                        tmp.writeText(shifted)
                        Uri.fromFile(tmp)
                    } else rawUri
                }.getOrDefault(rawUri)
            } else rawUri
            val mime = VideoCinemaTools.subtitleMimeType(ext)
            item.setSubtitleConfigurations(listOf(MediaItem.SubtitleConfiguration.Builder(finalSubUri)
                .setMimeType(mime).setSelectionFlags(androidx.media3.common.C.SELECTION_FLAG_DEFAULT).build()))
        }
        val engine = ExoPlayer.Builder(this).build()
        player = engine
        display?.player = engine
        engine.setAudioAttributes(AudioAttributes.DEFAULT, true)
        engine.setHandleAudioBecomingNoisy(true)
        engine.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                activityClock.setPlaying(isPlaying)
            }

            override fun onEvents(player: Player, events: Player.Events) {
                if (events.containsAny(Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_TRACKS_CHANGED,
                        Player.EVENT_VIDEO_SIZE_CHANGED, Player.EVENT_PLAY_WHEN_READY_CHANGED,
                        Player.EVENT_PLAYBACK_STATE_CHANGED, Player.EVENT_PLAYER_ERROR)) updatePipParams()
            }

            override fun onPlayerError(error: PlaybackException) {
                status.text = "Couldn’t play this video. Check file access and format support."
            }
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) applyAudioBoost()
                if (playbackState == Player.STATE_ENDED) {
                    library.edit().remove("position:$uri").putBoolean("watched:$uri", true).apply()
                    if (sleepAtVideoEnd) {
                        sleepAtVideoEnd = false
                        showOsd("🌙 Stopped at end of video")
                        return
                    }
                    val allEntries = library.getStringSet("files", emptySet()).orEmpty()
                        .sortedByDescending { library.getLong("opened:$it", 0) }
                        .map { key -> key to (library.getString("title:$key", "").orEmpty()) }
                    val nextKey = VideoCinemaTools.nextEpisodeInOrder(uri.toString(), allEntries)
                    if (nextKey != null) {
                        showOsd("▶ Playing next: ${title(Uri.parse(nextKey))}")
                        selected = Uri.parse(nextKey)
                        showPlayer(play = true)
                    }
                }
            }
        })
        engine.setMediaItem(item.build(), library.getLong("position:$uri", 0L))
        engine.prepare()
        engine.playWhenReady = play
        updatePipParams()
        library.edit().putLong("opened:$uri", System.currentTimeMillis()).apply()
    }

    private fun checkpoint() {
        val uri = selected ?: return
        val engine = player ?: return
        if (engine.playbackState == Player.STATE_ENDED) library.edit().remove("position:$uri").apply()
        else if (engine.playerError == null && engine.duration > 0L) {
            library.edit().putLong("position:$uri", engine.currentPosition).putLong("duration:$uri", engine.duration).apply()
        }
    }

    private fun releasePlayer() {
        uiHandler.removeCallbacks(cinemaTicker)
        activityClock.setPlaying(false)
        checkpoint()
        runCatching { loudnessEnhancer?.release() }
        loudnessEnhancer = null
        display?.player = null
        player?.release()
        player = null
        updatePipParams()
    }

    private fun action(label: String, run: () -> Unit) = text(label, 15f, VideoColors.ink, "sans-serif-medium").apply {
        minHeight = dp(48)
        gravity = Gravity.CENTER
        setPadding(dp(8), dp(6), dp(8), dp(6))
        background = pressable(VideoColors.surface, 8)
        setOnClickListener { run() }
    }

    private fun title(uri: Uri): String =
        library.getString("custom-title:$uri", null)?.takeIf { it.isNotBlank() }
            ?: VideoCinemaTools.prettyMediaTitle(library.getString("title:$uri", "Video") ?: "Video")

    @Suppress("DEPRECATION")
    private fun pick(request: Int, mime: String) {
        if (request == SUBTITLE) {
            subtitlePickerOpen = true
            updatePipParams()
        }
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = mime
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }, request)
    }

    @Deprecated("Uses the platform file picker")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == SUBTITLE) {
            subtitlePickerOpen = false
            updatePipParams()
        }
        if (resultCode != RESULT_OK || requestCode !in setOf(VIDEO, SUBTITLE)) return
        val uri = data?.data ?: return
        val name = runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        }.getOrNull() ?: "Video"
        val video = selected
        val extension = name.substringAfterLast('.', "").lowercase(java.util.Locale.ROOT)
        if (requestCode == SUBTITLE && (video == null || !VideoCinemaTools.isSupportedSubtitle(name))) {
            status.text = "Choose an SRT, VTT, ASS, SSA, or TTML subtitle file."
            return
        }
        try {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) {
            inkNotice("This provider couldn’t grant lasting file access.", DialogPalette.Video, long = true)
            return
        }
        if (requestCode == VIDEO) {
            val files = library.getStringSet("files", emptySet()).orEmpty() + uri.toString()
            library.edit().putStringSet("files", files).putString("title:$uri", name).apply()
            selected = uri
            showPlayer(play = true)
        } else if (video != null) {
            library.edit()
                .putString("subtitle:$video", uri.toString())
                .putString("subtitle-ext:$video", extension)
                .putBoolean("subtitle-vtt:$video", extension == "vtt")
                .apply()
            showPlayer(play = true)
        }
    }

    override fun onStart() {
        super.onStart()
        if (selected != null && player == null) openPlayback(play = false)
    }

    override fun onDestroy() {
        if (supportsPip) unregisterReceiver(pipReceiver)
        releasePlayer()
        activityClock.close()
        thumbnailGeneration++
        thumbnailWorker.shutdownNow()
        super.onDestroy()
    }

    override fun onStop() {
        releasePlayer()
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        checkpoint()
        outState.putString("video", selected?.toString())
        super.onSaveInstanceState(outState)
    }

    override fun finish() {
        super.finish()
        MediaCategoryMotion.finishLegacy(this)
    }

    @Deprecated("Supports the legacy back callback")
    override fun onBackPressed() {
        if (selected != null) showLibrary() else super.onBackPressed()
    }

    companion object {
        private const val PIP_TOGGLE = "dev.inkframe.action.TOGGLE_VIDEO_PIP"
        const val IMPORT_VIDEO = "dev.inkframe.extra.IMPORT_VIDEO"
        const val SEARCH_VIDEO = "dev.inkframe.extra.SEARCH_VIDEO"
        private const val VIDEO = 1
        private const val SUBTITLE = 2
    }
}


internal fun pipRatioNumerator(width: Int, height: Int, pixelRatio: Float): Int {
    if (width <= 0 || height <= 0 || !pixelRatio.isFinite() || pixelRatio <= 0) return 17778
    val ratio = width.toDouble() / height * pixelRatio
    return kotlin.math.round(ratio * 10000).toInt().coerceIn(4185, 23900)
}


internal fun decodeVideoThumbnail(context: Context, source: Uri): Bitmap? = runCatching {
    val retriever = MediaMetadataRetriever()
    try {
        retriever.setDataSource(context, source)
        retriever.getScaledFrameAtTime(-1, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 320, 180)
    } finally {
        retriever.release()
    }
}.getOrNull()
