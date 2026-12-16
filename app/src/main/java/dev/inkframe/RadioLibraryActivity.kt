package dev.inkframe

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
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
import androidx.core.graphics.ColorUtils
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import dev.inkframe.ReaderStyle.dp
import dev.inkframe.ReaderStyle.pressable
import dev.inkframe.ReaderStyle.rippleForeground
import dev.inkframe.ReaderStyle.surface
import dev.inkframe.ReaderStyle.text
import java.util.Locale
import kotlin.math.abs

/**
 * Spotify-style Live Radio experience keeping Inkframe's exact AudioStyle palette:
 * - Featured mood & India Live horizontal artwork carousels
 * - Rich station cards with cover artwork, custom radio-wave fallback art, vibe taglines,
 *   country/quality info, live ON AIR indicators, and saved favorites
 * - Global live search across 30,000+ free stations, live track titles, and sleep timer
 */
internal class RadioLibraryActivity : Activity() {
    companion object {
        const val EXTRA_STATION_ID = "radio_station_id"
    }

    private enum class Tab(val label: String) {
        DISCOVER("Discover"),
        FAVORITES("Saved"),
        SEARCH("Search"),
    }

    private val store by lazy { RadioStore(this) }
    private val activityClock by lazy { PlaybackActivityClock(this, ActivityJournal.MUSIC) }
    private val main = Handler(Looper.getMainLooper())
    private var player: ExoPlayer? = null

    private var activeTab = Tab.DISCOVER
    private var selectedGenre = "All"
    private var searchResults: List<RadioStation> = emptyList()
    private var lastSearchQuery = ""
    private var searching = false

    private var currentStation: RadioStation? = null
    private var liveTrackTitle: String = ""
    private var sleepDeadlineMs = 0L

    private lateinit var tabBar: LinearLayout
    private lateinit var contentList: LinearLayout
    private lateinit var dock: LinearLayout
    private lateinit var dockArt: ImageView
    private lateinit var dockTitle: TextView
    private lateinit var dockSub: TextView
    private lateinit var dockPlayBtn: TextView
    private lateinit var dockStarBtn: TextView
    private lateinit var dockSleepBtn: TextView

    private val sleepCheck = object : Runnable {
        override fun run() {
            val deadline = sleepDeadlineMs
            if (deadline > 0L && System.currentTimeMillis() >= deadline) {
                sleepDeadlineMs = 0L
                player?.pause()
                syncDock()
                inkNotice("Sleep timer paused radio", DialogPalette.Audio)
                return
            }
            if (deadline > 0L) {
                syncDock()
                main.postDelayed(this, 10_000L)
            }
        }
    }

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
            addView(ReaderIcon(this@RadioLibraryActivity, ReaderIcon.Glyph.LIBRARY, "Back") { finish() }.apply {
                tintOverride = AudioStyle.foreground
                background = pressable(AudioStyle.surface, 12)
            }, LinearLayout.LayoutParams(dp(44), dp(44)))

            addView(text("Live Radio", 24f, AudioStyle.foreground, "serif").apply {
                setPadding(dp(12), 0, dp(8), 0)
                isAccessibilityHeading = true
            }, LinearLayout.LayoutParams(0, -2, 1f))

            addView(text("+ Add", 13f, AudioStyle.onAccent, "sans-serif-medium").apply {
                gravity = Gravity.CENTER
                setPadding(dp(14), 0, dp(14), 0)
                background = pressable(AudioStyle.accent, 20)
                setOnClickListener { showAddStreamDialog() }
            }, LinearLayout.LayoutParams(-2, dp(38)))
        }
        root.addView(header)

        tabBar = LinearLayout(this).apply { setPadding(dp(14), dp(2), dp(14), dp(6)) }
        root.addView(tabBar)

        contentList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(6), dp(16), dp(24))
        }
        root.addView(ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(contentList)
        }, LinearLayout.LayoutParams(-1, 0, 1f))

        dock = buildDock()
        root.addView(dock, LinearLayout.LayoutParams(-1, -2))

        val host = FrameLayout(this).apply {
            addView(root, FrameLayout.LayoutParams(-1, -1))
        }
        StickyNotesAssistant.attachTo(
            activity = this,
            host = host,
            contextProvider = { currentStation?.let { "Radio · ${it.name}" } ?: "Live Radio" },
            bottomOffsetDp = 76,
        )
        setContentView(host)
        render()

        intent.getStringExtra(EXTRA_STATION_ID)?.let { requestedId ->
            val target = (store.loadFavorites() + RadioEngine.curatedStations).firstOrNull { it.id == requestedId }
            if (target != null) playStation(target)
        }
    }

    private fun ensurePlayer(): ExoPlayer {
        player?.let { return it }
        val attrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()
        return ExoPlayer.Builder(this).build().apply {
            setAudioAttributes(attrs, true)
            setHandleAudioBecomingNoisy(true)
            setWakeMode(C.WAKE_MODE_NETWORK)
            addListener(object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    activityClock.setPlaying(isPlaying)
                    syncDock()
                    render()
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    syncDock()
                }

                override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
                    val live = mediaMetadata.title?.toString()?.trim().orEmpty()
                    if (live.isNotBlank() && live != liveTrackTitle) {
                        liveTrackTitle = live
                        syncDock()
                    }
                }

                override fun onPlayerError(error: PlaybackException) {
                    inkNotice("Station temporarily unavailable — try another station", DialogPalette.Audio, long = true)
                    syncDock()
                }
            })
        }.also { player = it }
    }

    private fun buildDock(): LinearLayout {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(AudioStyle.surface)
            setPadding(dp(14), dp(10), dp(14), dp(12))
            visibility = View.GONE
        }
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        dockArt = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            clipToOutline = true
            background = surface(AudioStyle.background, 10)
        }
        row.addView(dockArt, LinearLayout.LayoutParams(dp(46), dp(46)).apply { marginEnd = dp(10) })

        val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        dockTitle = text("", 15f, AudioStyle.foreground, "sans-serif-medium").apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        dockSub = text("Live", 12f, AudioStyle.accent).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        info.addView(dockTitle)
        info.addView(dockSub, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
        row.addView(info, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })

        dockStarBtn = text("☆", 18f, AudioStyle.foreground).apply {
            gravity = Gravity.CENTER
            background = pressable(AudioStyle.background, 10)
            setOnClickListener {
                currentStation?.let { st ->
                    val saved = store.toggleFavorite(st)
                    inkNotice(if (saved) "Saved ${st.name}" else "Removed from Saved", DialogPalette.Audio)
                    syncDock()
                    render()
                }
            }
        }
        dockSleepBtn = text("⏱", 14f, AudioStyle.foreground, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            setPadding(dp(8), 0, dp(8), 0)
            background = pressable(AudioStyle.background, 10)
            setOnClickListener { cycleSleepTimer() }
        }
        dockPlayBtn = text("▶", 18f, AudioStyle.onAccent, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            background = pressable(AudioStyle.accent, 22)
            setOnClickListener {
                val p = player ?: return@setOnClickListener
                if (p.isPlaying) p.pause() else {
                    if (p.playbackState == Player.STATE_IDLE) p.prepare()
                    p.play()
                }
                syncDock()
            }
        }
        row.addView(dockStarBtn, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(6) })
        row.addView(dockSleepBtn, LinearLayout.LayoutParams(-2, dp(40)).apply { marginEnd = dp(6) })
        row.addView(dockPlayBtn, LinearLayout.LayoutParams(dp(44), dp(44)))
        panel.addView(row)
        return panel
    }

    private fun cycleSleepTimer() {
        val now = System.currentTimeMillis()
        val mins = when {
            sleepDeadlineMs <= now -> 15
            sleepDeadlineMs - now <= 20 * 60_000L -> 30
            sleepDeadlineMs - now <= 45 * 60_000L -> 60
            else -> 0
        }
        sleepDeadlineMs = if (mins > 0) now + mins * 60_000L else 0L
        main.removeCallbacks(sleepCheck)
        if (mins > 0) {
            main.postDelayed(sleepCheck, 10_000L)
            inkNotice("Sleep timer set for ${mins}m", DialogPalette.Audio)
        } else {
            inkNotice("Sleep timer off", DialogPalette.Audio)
        }
        syncDock()
    }

    private fun playStation(station: RadioStation) {
        if (currentStation?.id == station.id && player != null) {
            val p = player!!
            if (p.isPlaying) p.pause() else p.play()
            syncDock()
            render()
            return
        }
        currentStation = station
        liveTrackTitle = ""
        store.rememberLastPlayed(station)
        ensurePlayer().apply {
            setMediaItem(MediaItem.fromUri(station.streamUrl))
            prepare()
            play()
        }
        syncDock()
        render()
    }

    private fun syncDock() {
        val st = currentStation
        if (st == null) {
            dock.visibility = View.GONE
            return
        }
        dock.visibility = View.VISIBLE
        val p = player
        val playing = p?.isPlaying == true
        val buffering = p?.playbackState == Player.STATE_BUFFERING
        bindStationArtwork(st, dockArt, playing = playing, cornerDp = 10)
        dockTitle.text = st.name
        dockSub.text = when {
            buffering -> "● Connecting…"
            playing && liveTrackTitle.isNotBlank() -> "● LIVE · $liveTrackTitle"
            playing -> "● LIVE · ${st.tagline.ifBlank { st.genre }}"
            else -> "Paused · ${st.genre}"
        }
        dockPlayBtn.text = if (playing) "❚❚" else "▶"
        dockStarBtn.text = if (store.isFavorite(st.id)) "★" else "☆"
        val remMin = ((sleepDeadlineMs - System.currentTimeMillis()) / 60_000L).toInt()
        dockSleepBtn.text = if (sleepDeadlineMs > System.currentTimeMillis()) "${remMin.coerceAtLeast(1)}m" else "⏱"
    }

    private fun render() {
        renderTabs()
        contentList.removeAllViews()
        when (activeTab) {
            Tab.DISCOVER -> renderDiscover()
            Tab.FAVORITES -> renderFavorites()
            Tab.SEARCH -> renderWorldSearch()
        }
    }

    private fun renderTabs() {
        tabBar.removeAllViews()
        val favCount = store.loadFavorites().size
        Tab.entries.forEachIndexed { idx, tab ->
            val on = tab == activeTab
            val label = if (tab == Tab.FAVORITES && favCount > 0) "Saved ($favCount)" else tab.label
            tabBar.addView(text(label, 12f, if (on) AudioStyle.onAccent else AudioStyle.foreground, "sans-serif-medium").apply {
                gravity = Gravity.CENTER
                background = pressable(if (on) AudioStyle.accent else AudioStyle.surface, 10)
                setOnClickListener {
                    activeTab = tab
                    render()
                }
            }, LinearLayout.LayoutParams(0, dp(38), 1f).apply { if (idx > 0) marginStart = dp(6) })
        }
    }

    private fun renderDiscover() {
        // Mood & Genre Filter Strip
        val genres = listOf("All") + RadioEngine.curatedStations.map(RadioStation::genre).distinct()
        val chipRow = LinearLayout(this)
        genres.forEach { g ->
            val on = selectedGenre == g
            chipRow.addView(text(g, 12f, if (on) AudioStyle.onAccent else AudioStyle.foreground, "sans-serif-medium").apply {
                gravity = Gravity.CENTER
                setPadding(dp(13), dp(6), dp(13), dp(6))
                background = pressable(if (on) AudioStyle.accent else AudioStyle.surface, 16)
                setOnClickListener {
                    selectedGenre = g
                    render()
                }
            }, LinearLayout.LayoutParams(-2, dp(34)).apply { marginEnd = dp(6) })
        }
        contentList.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(chipRow)
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })

        if (selectedGenre == "All") {
            // Carousel 1: Spotify-style "Stations for your vibe"
            val picks = listOfNotNull(
                RadioEngine.curatedStations.firstOrNull { it.id == "cur-groove" },
                RadioEngine.curatedStations.firstOrNull { it.id == "in-malayali" },
                RadioEngine.curatedStations.firstOrNull { it.id == "cur-rp-main" },
                RadioEngine.curatedStations.firstOrNull { it.id == "cur-swiss-jazz" },
                RadioEngine.curatedStations.firstOrNull { it.id == "cur-nightride" },
                RadioEngine.curatedStations.firstOrNull { it.id == "cur-swiss-cls" },
                RadioEngine.curatedStations.firstOrNull { it.id == "cur-bbc-ws" },
            )
            addSpotlightCarousel("Stations for your vibe", "Handpicked ad-free live mixes", picks)

            // Carousel 2: Live from India
            val indiaStations = RadioEngine.curatedStations.filter { it.genre == "India" }
            if (indiaStations.isNotEmpty()) {
                addSpotlightCarousel("Live from India", "Hindi classics, Tamil, Malayalam & Desi beats", indiaStations)
            }

            contentList.addView(text("All Stations (${RadioEngine.curatedStations.size})", 19f, AudioStyle.foreground, "serif"),
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6); bottomMargin = dp(8) })
            RadioEngine.curatedStations.forEach { addStationCard(it) }
        } else {
            val filtered = RadioEngine.curatedStations.filter { it.genre == selectedGenre }
            contentList.addView(text("$selectedGenre (${filtered.size})", 20f, AudioStyle.foreground, "serif"),
                LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
            filtered.forEach { addStationCard(it) }
        }
    }

    private fun addSpotlightCarousel(title: String, subtitle: String, stations: List<RadioStation>) {
        contentList.addView(text(title, 19f, AudioStyle.foreground, "serif"))
        contentList.addView(text(subtitle, 12f, AudioStyle.secondary),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2); bottomMargin = dp(10) })

        val row = LinearLayout(this)
        stations.forEachIndexed { idx, st ->
            val isCurrent = currentStation?.id == st.id
            val isPlaying = isCurrent && player?.isPlaying == true
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = surface(AudioStyle.surface, 14)
                foreground = rippleForeground(14)
                clipToOutline = true
                setPadding(dp(10), dp(10), dp(10), dp(10))
                setOnClickListener { playStation(st) }
            }

            // 136x136 square artwork with LIVE pill & bottom-right Play circle (Spotify Radio vibe!)
            val artFrame = FrameLayout(this).apply {
                clipToOutline = true
                background = surface(AudioStyle.background, 10)
            }
            val img = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
            bindStationArtwork(st, img, playing = isPlaying, cornerDp = 10)
            artFrame.addView(img, FrameLayout.LayoutParams(-1, -1))

            // Top-left live/country pill
            val pillLabel = if (isPlaying) "● ON AIR" else st.country.ifBlank { st.genre }
            artFrame.addView(text(pillLabel, 10f, AudioStyle.onAccent, "sans-serif-medium").apply {
                setPadding(dp(7), dp(3), dp(7), dp(3))
                background = surface(
                    ColorUtils.setAlphaComponent(if (isPlaying) AudioStyle.accent else Color.BLACK, 200),
                    8,
                )
            }, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply {
                setMargins(dp(7), dp(7), 0, 0)
            })

            // Bottom-right circular play/pause badge
            artFrame.addView(text(if (isPlaying) "❚❚" else "▶", 13f, AudioStyle.onAccent, "sans-serif-medium").apply {
                gravity = Gravity.CENTER
                background = surface(AudioStyle.accent, 18)
            }, FrameLayout.LayoutParams(dp(34), dp(34), Gravity.BOTTOM or Gravity.END).apply {
                setMargins(0, 0, dp(7), dp(7))
            })

            card.addView(artFrame, LinearLayout.LayoutParams(dp(134), dp(134)))
            card.addView(text(st.name, 13f, if (isCurrent) AudioStyle.accent else AudioStyle.foreground, "sans-serif-medium").apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(dp(134), -2).apply { topMargin = dp(8) })
            card.addView(text(st.tagline.ifBlank { st.genre }, 11f, AudioStyle.secondary).apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(dp(134), -2).apply { topMargin = dp(2) })

            row.addView(card, LinearLayout.LayoutParams(-2, -2).apply { if (idx > 0) marginStart = dp(10) })
        }

        contentList.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(16) })
    }

    private fun renderFavorites() {
        val favs = store.loadFavorites()
        if (favs.isNotEmpty()) {
            val actions = LinearLayout(this).apply { gravity = Gravity.END }
            actions.addView(text("Share list", 12f, AudioStyle.accent, "sans-serif-medium").apply {
                setPadding(dp(12), dp(6), dp(12), dp(6))
                background = pressable(AudioStyle.surface, 10)
                setOnClickListener {
                    val share = Intent(Intent.ACTION_SEND).apply {
                        type = "audio/x-mpegurl"
                        putExtra(Intent.EXTRA_SUBJECT, "inkframe-radio.m3u")
                        putExtra(Intent.EXTRA_TEXT, RadioEngine.exportM3u(favs))
                    }
                    startActivity(Intent.createChooser(share, "Share Saved Stations"))
                }
            })
            contentList.addView(actions, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
            favs.forEach { addStationCard(it) }
        } else {
            contentList.addView(text("No saved stations yet. Tap ☆ on any station to pin it here.",
                14f, AudioStyle.secondary), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        }
    }

    private fun renderWorldSearch() {
        val bar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val input = EditText(this).apply {
            hint = "Search stations worldwide (India, jazz, lo-fi…)"
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setText(lastSearchQuery)
            setSelection(length())
            setTextColor(AudioStyle.foreground)
            setHintTextColor(AudioStyle.secondary)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = surface(AudioStyle.surface, 10)
        }
        fun runSearch() {
            val q = input.text?.toString().orEmpty().trim()
            if (q.isEmpty()) return
            lastSearchQuery = q
            searching = true
            render()
            Thread({
                Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
                val res = runCatching { RadioEngine.searchDirectory(q) }
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    searching = false
                    res.fold(
                        onSuccess = {
                            searchResults = it
                            if (it.isEmpty()) inkNotice("No live stations found for “$q”", DialogPalette.Audio)
                            render()
                        },
                        onFailure = { e ->
                            inkNotice(e.message ?: "Radio search failed", DialogPalette.Audio, long = true)
                            render()
                        },
                    )
                }
            }, "InkframeRadioSearch").apply { isDaemon = true }.start()
        }
        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) { runSearch(); true } else false
        }
        val goBtn = text(if (searching) "…" else "Search", 13f, AudioStyle.onAccent, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            setPadding(dp(14), 0, dp(14), 0)
            background = pressable(AudioStyle.accent, 10)
            setOnClickListener { runSearch() }
        }
        bar.addView(input, LinearLayout.LayoutParams(0, dp(44), 1f))
        bar.addView(goBtn, LinearLayout.LayoutParams(-2, dp(44)).apply { marginStart = dp(8) })
        contentList.addView(bar, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })

        // Quick search chips
        val quickTerms = listOf("India", "Bollywood", "Classical", "Lo-Fi", "Jazz", "News")
        val qRow = LinearLayout(this)
        quickTerms.forEach { term ->
            qRow.addView(text(term, 12f, AudioStyle.foreground, "sans-serif-medium").apply {
                setPadding(dp(11), dp(5), dp(11), dp(5))
                background = pressable(AudioStyle.surface, 14)
                setOnClickListener {
                    input.setText(term)
                    runSearch()
                }
            }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
        }
        contentList.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(qRow)
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

        searchResults.forEach { addStationCard(it) }
    }

    private fun addStationCard(station: RadioStation) {
        val active = currentStation?.id == station.id
        val isPlaying = active && player?.isPlaying == true
        val isFav = store.isFavorite(station.id)
        val row = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(10), dp(10), dp(10))
            background = surface(if (active) AudioStyle.accent else AudioStyle.surface, 14)
            foreground = rippleForeground(14)
            clipToOutline = true
            setOnClickListener { playStation(station) }
        }
        val fg = if (active) AudioStyle.onAccent else AudioStyle.foreground
        val subFg = if (active) AudioStyle.onAccent else AudioStyle.secondary

        val artFrame = FrameLayout(this).apply {
            clipToOutline = true
            background = surface(AudioStyle.background, 10)
        }
        val art = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        bindStationArtwork(station, art, playing = isPlaying, cornerDp = 10)
        artFrame.addView(art, FrameLayout.LayoutParams(-1, -1))
        if (active) {
            artFrame.addView(text(if (isPlaying) "❚❚" else "▶", 16f, Color.WHITE, "sans-serif-medium").apply {
                gravity = Gravity.CENTER
                setBackgroundColor(0x88000000.toInt())
            }, FrameLayout.LayoutParams(-1, -1))
        }
        row.addView(artFrame, LinearLayout.LayoutParams(dp(60), dp(60)).apply { marginEnd = dp(12) })

        val copy = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val titleRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        titleRow.addView(text(station.name, 15f, fg, "sans-serif-medium").apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, -2, 1f))
        if (isPlaying) {
            titleRow.addView(text("ON AIR", 9f, AudioStyle.accent, "sans-serif-medium").apply {
                setPadding(dp(6), dp(2), dp(6), dp(2))
                background = surface(AudioStyle.onAccent, 6)
            }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6) })
        }
        copy.addView(titleRow)

        if (station.tagline.isNotBlank()) {
            copy.addView(text(station.tagline, 12f, subFg).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
        }

        val quality = when {
            station.bitrateKbps >= 192 -> "HD"
            station.bitrateKbps >= 96 -> "Clear"
            station.bitrateKbps > 0 -> "Data Saver"
            else -> null
        }
        val meta = listOfNotNull(
            station.genre.takeIf { it.isNotBlank() },
            station.country.takeIf { it.isNotBlank() },
            quality,
        ).joinToString(" · ")
        copy.addView(text(meta, 11f, subFg).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            alpha = if (active) 0.9f else 0.8f
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) })
        row.addView(copy, LinearLayout.LayoutParams(0, -2, 1f))

        row.addView(text(if (isFav) "★" else "☆", 18f, fg).apply {
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(8), dp(8), dp(8))
            setOnClickListener {
                store.toggleFavorite(station)
                syncDock()
                render()
            }
        })
        contentList.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(9) })
    }

    private fun bindStationArtwork(station: RadioStation, target: ImageView, playing: Boolean, cornerDp: Int) {
        val fallback = RadioStationArtDrawable(
            station = station,
            baseBg = AudioStyle.surface,
            accent = AudioStyle.accent,
            ink = AudioStyle.foreground,
            playing = playing,
            cornerRadiusPx = dp(cornerDp).toFloat(),
        )
        target.background = fallback
        val url = station.imageUrl.trim()
        if (url.startsWith("https://", true) || url.startsWith("http://", true)) {
            PodcastArtworkCache.bind(this, url, target, placeholder = fallback)
        } else {
            target.tag = null
            target.setImageDrawable(fallback)
        }
    }

    private fun showAddStreamDialog() {
        val nameInput = EditText(this).apply {
            hint = "Station name (optional)"
            isSingleLine = true
        }
        val input = EditText(this).apply {
            hint = "Paste live radio link"
            minLines = 2
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
            addView(nameInput, LinearLayout.LayoutParams(-1, dp(46)).apply { bottomMargin = dp(8) })
            addView(input, LinearLayout.LayoutParams(-1, -2))
        }
        AlertDialog.Builder(this)
            .setTitle("Add Radio Station")
            .setView(box)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Add & Play") { _, _ ->
                val raw = input.text?.toString().orEmpty().trim()
                if (raw.isEmpty()) return@setPositiveButton
                val parsed = when {
                    raw.contains("[playlist]", ignoreCase = true) || raw.contains("File1=", ignoreCase = true) -> RadioEngine.parsePls(raw)
                    raw.contains("#EXTINF", ignoreCase = true) || raw.lines().size > 1 -> RadioEngine.parseM3u(raw)
                    else -> {
                        val url = runCatching { RadioEngine.normalizeStreamUrl(raw) }.getOrNull()
                        if (url == null) emptyList()
                        else listOf(RadioStation(RadioEngine.stableId(url), nameInput.text?.toString()?.trim()?.ifBlank { "My Station" } ?: "My Station", url, "Custom"))
                    }
                }
                if (parsed.isEmpty()) {
                    inkNotice("Enter a valid live radio link.", DialogPalette.Audio, long = true)
                    return@setPositiveButton
                }
                val added = store.addFavorites(parsed)
                inkNotice("Saved $added station(s)", DialogPalette.Audio)
                playStation(parsed.first())
            }
            .inkShow(DialogPalette.Audio)
    }

    override fun onDestroy() {
        main.removeCallbacks(sleepCheck)
        activityClock.setPlaying(false)
        player?.release()
        player = null
        super.onDestroy()
    }

    override fun finish() {
        super.finish()
        MediaCategoryMotion.finishLegacy(this)
    }
}

/**
 * Editorial Spotify-Radio-style procedural station cover using strictly the active AudioStyle palette.
 * Renders concentric radio-wave rings, subtle tonal gradient, station initials, and a genre label
 * so every radio card looks rich and distinctive immediately — even before remote logos finish loading.
 */
internal class RadioStationArtDrawable(
    private val station: RadioStation,
    private val baseBg: Int,
    private val accent: Int,
    private val ink: Int,
    private val playing: Boolean,
    private val cornerRadiusPx: Float,
) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("serif", Typeface.BOLD)
    }
    private val tagPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    }
    private val rect = RectF()

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.width() <= 0 || b.height() <= 0) return
        rect.set(b)

        val hash = abs(station.id.hashCode())
        val mixA = 0.14f + (hash % 4) * 0.06f
        val mixB = 0.34f + ((hash / 7) % 4) * 0.08f
        val topColor = ColorUtils.blendARGB(baseBg, accent, mixA)
        val botColor = ColorUtils.blendARGB(baseBg, accent, mixB)
        paint.shader = LinearGradient(0f, 0f, b.width().toFloat(), b.height().toFloat(), topColor, botColor, Shader.TileMode.CLAMP)
        canvas.drawRoundRect(rect, cornerRadiusPx, cornerRadiusPx, paint)
        paint.shader = null

        // Concentric radio signal rings anchored near top-right
        val cx = b.width() * (0.76f - (hash % 3) * 0.08f)
        val cy = b.height() * 0.28f
        ringPaint.color = ColorUtils.setAlphaComponent(ink, 24)
        ringPaint.strokeWidth = (b.width() * 0.025f).coerceAtLeast(2f)
        for (r in 1..3) {
            canvas.drawCircle(cx, cy, b.width() * (0.20f * r), ringPaint)
        }

        // Crisp station monogram centered
        val words = station.name
            .replace("·", " ")
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() && it.first().isLetterOrDigit() }
        val monogram = when {
            words.size >= 2 -> "${words[0].first()}${words[1].first()}".uppercase(Locale.ROOT)
            words.size == 1 -> words[0].take(2).uppercase(Locale.ROOT)
            else -> "FM"
        }
        val fg = readableOn(ColorUtils.blendARGB(topColor, botColor, 0.5f))
        textPaint.color = fg
        textPaint.textSize = b.height() * 0.34f
        val yCenter = b.height() * 0.54f - (textPaint.descent() + textPaint.ascent()) / 2f
        canvas.drawText(monogram, b.width() * 0.5f, yCenter, textPaint)

        // Subtle bottom vibe/frequency line on larger tiles
        if (b.height() >= 140) {
            tagPaint.color = ColorUtils.setAlphaComponent(fg, 195)
            tagPaint.textSize = b.height() * 0.095f
            val foot = if (playing) "● STREAMING LIVE" else station.genre.uppercase(Locale.ROOT).take(16)
            canvas.drawText(foot, b.width() * 0.5f, b.height() * 0.88f, tagPaint)
        }
    }

    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
