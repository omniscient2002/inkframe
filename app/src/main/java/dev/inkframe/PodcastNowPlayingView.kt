package dev.inkframe

import android.content.Context
import android.content.res.ColorStateList
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import dev.inkframe.ReaderStyle.dp
import dev.inkframe.ReaderStyle.pressable
import dev.inkframe.ReaderStyle.surface
import dev.inkframe.ReaderStyle.text

/**
 * Full-screen modern Podcast Now Playing view synced live to [PodcastPlaybackService].
 * Diff-renders every field and caches saved/offline flags so 1-second playback ticks perform
 * zero database/disk queries and zero layout thrashing.
 */
internal class PodcastNowPlayingView(
    context: Context,
    private val onCollapse: () -> Unit,
    private val onOpenShow: (String) -> Unit,
    private val onCycleSpeed: () -> Unit,
    private val onToggleSilence: () -> Unit,
    private val onSleepTimer: () -> Unit,
    private val onChapters: (PodcastEpisode) -> Unit,
    private val onTranscript: (PodcastEpisode) -> Unit,
    private val onSaveSnip: (PodcastEpisode) -> Unit,
    private val onToggleSaved: (PodcastEpisode) -> Unit,
    private val onAddToPlaylist: (PodcastEpisode) -> Unit,
    private val onDownloadOrDelete: (PodcastEpisode) -> Unit,
    private val isSavedLookup: (String) -> Boolean,
    private val isDownloadedLookup: (String) -> Boolean,
) : LinearLayout(context) {

    private var currentEpisode: PodcastEpisode? = null
    private var scrubbing = false

    // Diff caches to prevent layout passes during 1s playback ticks
    private var cachedSaved = false
    private var cachedDownloaded = false
    private var flagsDirty = true
    private var lastElapsedSec = -1
    private var lastDurationSec = -1
    private var lastPlayGlyph = ""
    private var lastSpeedLabel = ""
    private var lastTrimEnabled: Boolean? = null
    private var lastSleepLabel = ""
    private var lastSleepActive: Boolean? = null
    private var lastErrorText: String? = null

    private val artworkView: ImageView
    private val titleView: TextView
    private val showView: TextView
    private val sourceBadge: TextView
    private val errorView: TextView
    private val seekBar: SeekBar
    private val elapsedView: TextView
    private val remainingView: TextView
    private val playPauseBtn: TextView
    private val speedBtn: TextView
    private val silenceBtn: TextView
    private val sleepBtn: TextView
    private val saveBtn: TextView
    private val chaptersBtn: TextView
    private val transcriptBtn: TextView
    private val downloadBtn: TextView
    private val notesBody: TextView
    private val notesCard: LinearLayout

    init {
        orientation = VERTICAL
        setBackgroundColor(AudioStyle.background)

        // Top bar
        val topBar = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(context.dp(14), context.dp(10), context.dp(14), context.dp(6))
        }
        topBar.addView(context.text("▾", 20f, AudioStyle.foreground, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            includeFontPadding = false
            contentDescription = "Minimize player"
            background = context.pressable(AudioStyle.surface, 12)
            setOnClickListener { onCollapse() }
        }, LayoutParams(context.dp(44), context.dp(44)))

        topBar.addView(context.text("Now Playing", 18f, AudioStyle.foreground, "serif").apply {
            gravity = Gravity.CENTER
            isAccessibilityHeading = true
        }, LayoutParams(0, -2, 1f))

        downloadBtn = context.text("⬇", 16f, AudioStyle.accent, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            includeFontPadding = false
            contentDescription = "Download or remove offline copy"
            background = context.pressable(AudioStyle.surface, 12)
            setOnClickListener { currentEpisode?.let(onDownloadOrDelete) }
        }
        topBar.addView(downloadBtn, LayoutParams(context.dp(44), context.dp(44)))
        addView(topBar)

        val body = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(context.dp(22), context.dp(8), context.dp(22), context.dp(28))
        }

        val artSize = minOf(context.resources.configuration.screenWidthDp - 88, 280).coerceAtLeast(180)
        artworkView = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = context.surface(AudioStyle.surface, 20)
            clipToOutline = true
        }
        body.addView(artworkView, LayoutParams(context.dp(artSize), context.dp(artSize)).apply {
            topMargin = context.dp(8)
            bottomMargin = context.dp(18)
        })

        titleView = context.text("", 21f, AudioStyle.foreground, "serif").apply {
            gravity = Gravity.CENTER
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        body.addView(titleView, LayoutParams(-1, -2))

        showView = context.text("", 14f, AudioStyle.accent, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(context.dp(8), context.dp(6), context.dp(8), context.dp(4))
            setOnClickListener {
                currentEpisode?.feedUrl?.takeIf { it.isNotBlank() }?.let { url ->
                    onCollapse()
                    onOpenShow(url)
                }
            }
        }
        body.addView(showView, LayoutParams(-2, -2))

        sourceBadge = context.text("", 11f, AudioStyle.secondary).apply {
            gravity = Gravity.CENTER
        }
        body.addView(sourceBadge, LayoutParams(-1, -2).apply { bottomMargin = context.dp(6) })

        errorView = context.text("", 12f, AudioStyle.accent, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            visibility = View.GONE
            setPadding(context.dp(10), context.dp(6), context.dp(10), context.dp(6))
            background = context.surface(AudioStyle.surface, 10)
        }
        body.addView(errorView, LayoutParams(-1, -2).apply { bottomMargin = context.dp(8) })

        seekBar = SeekBar(context).apply {
            progressTintList = ColorStateList.valueOf(AudioStyle.accent)
            thumbTintList = ColorStateList.valueOf(AudioStyle.accent)
            progressBackgroundTintList = ColorStateList.valueOf(AudioStyle.surface)
            splitTrack = false
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(sb: SeekBar?) { scrubbing = true }
                override fun onStopTrackingTouch(sb: SeekBar?) {
                    scrubbing = false
                    sb?.let { PodcastPlaybackService.seekTo(it.progress.toLong()) }
                }
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser && scrubbing) {
                        val dur = (sb?.max ?: 0).coerceAtLeast(1)
                        elapsedView.text = AudioFormats.clock(progress)
                        remainingView.text = "-${AudioFormats.clock((dur - progress).coerceAtLeast(0))}"
                    }
                }
            })
        }
        body.addView(seekBar, LayoutParams(-1, context.dp(40)).apply { topMargin = context.dp(6) })

        val timeRow = LinearLayout(context)
        elapsedView = context.text("0:00", 12f, AudioStyle.secondary, "sans-serif-medium")
        remainingView = context.text("-0:00", 12f, AudioStyle.secondary, "sans-serif-medium")
        timeRow.addView(elapsedView, LayoutParams(0, -2, 1f))
        timeRow.addView(remainingView, LayoutParams(-2, -2))
        body.addView(timeRow, LayoutParams(-1, -2).apply { bottomMargin = context.dp(16) })

        // Main transport row: -15s  ( Play/Pause )  +30s
        val transport = LinearLayout(context).apply { gravity = Gravity.CENTER }
        transport.addView(context.text("−15s", 15f, AudioStyle.foreground, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            background = context.pressable(AudioStyle.surface, 24)
            setOnClickListener { PodcastPlaybackService.skipBy(-15_000L) }
        }, LayoutParams(context.dp(74), context.dp(50)))

        playPauseBtn = context.text("▶", 26f, AudioStyle.onAccent, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            background = context.pressable(AudioStyle.accent, 36)
            setOnClickListener { PodcastPlaybackService.togglePlayPause(context, currentEpisode) }
        }
        transport.addView(playPauseBtn, LayoutParams(context.dp(72), context.dp(72)).apply {
            marginStart = context.dp(20)
            marginEnd = context.dp(20)
        })

        transport.addView(context.text("+30s", 15f, AudioStyle.foreground, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
            background = context.pressable(AudioStyle.surface, 24)
            setOnClickListener { PodcastPlaybackService.skipBy(30_000L) }
        }, LayoutParams(context.dp(74), context.dp(50)))
        body.addView(transport, LayoutParams(-1, -2).apply { bottomMargin = context.dp(22) })

        fun pill(label: String, click: () -> Unit): TextView =
            context.text(label, 12f, AudioStyle.foreground, "sans-serif-medium").apply {
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(context.dp(6), context.dp(10), context.dp(6), context.dp(10))
                background = context.pressable(AudioStyle.surface, 12)
                setOnClickListener { click() }
            }

        // Row 1 controls
        val row1 = LinearLayout(context)
        speedBtn = pill("1.0×", onCycleSpeed)
        silenceBtn = pill("Trim", onToggleSilence)
        sleepBtn = pill("Sleep", onSleepTimer)
        saveBtn = pill("☆ Save") { currentEpisode?.let(onToggleSaved) }
        listOf(speedBtn, silenceBtn, sleepBtn, saveBtn).forEachIndexed { idx, v ->
            row1.addView(v, LayoutParams(0, context.dp(42), 1f).apply { if (idx > 0) marginStart = context.dp(6) })
        }
        body.addView(row1, LayoutParams(-1, -2).apply { bottomMargin = context.dp(8) })

        // Row 2 controls
        val row2 = LinearLayout(context)
        chaptersBtn = pill("Chapters") { currentEpisode?.let(onChapters) }
        transcriptBtn = pill("Transcript") { currentEpisode?.let(onTranscript) }
        val snipBtn = pill("✦ Snip") { currentEpisode?.let(onSaveSnip) }
        val playlistBtn = pill("+ Playlist") { currentEpisode?.let(onAddToPlaylist) }
        listOf(chaptersBtn, transcriptBtn, snipBtn, playlistBtn).forEachIndexed { idx, v ->
            row2.addView(v, LayoutParams(0, context.dp(42), 1f).apply { if (idx > 0) marginStart = context.dp(6) })
        }
        body.addView(row2, LayoutParams(-1, -2).apply { bottomMargin = context.dp(16) })

        // Show notes card
        notesCard = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(context.dp(16), context.dp(14), context.dp(16), context.dp(14))
            background = context.surface(AudioStyle.surface, 14)
            addView(context.text("EPISODE NOTES", 11f, AudioStyle.accent, "sans-serif-medium"),
                LayoutParams(-1, -2).apply { bottomMargin = context.dp(6) })
        }
        notesBody = context.text("", 14f, AudioStyle.foreground).apply {
            setLineSpacing(context.dp(3).toFloat(), 1.15f)
            setTextIsSelectable(true)
        }
        notesCard.addView(notesBody)
        body.addView(notesCard, LayoutParams(-1, -2))

        addView(ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            addView(body)
        }, LayoutParams(-1, 0, 1f))
    }

    fun invalidateFlags() {
        flagsDirty = true
    }

    fun render(snap: PodcastPlaybackSnapshot) {
        val ep = snap.episode ?: return
        val changedEp = currentEpisode?.id != ep.id
        currentEpisode = ep

        if (changedEp) {
            flagsDirty = true
            lastElapsedSec = -1
            lastDurationSec = -1
            PodcastArtworkCache.bind(context, ep.imageUrl, artworkView)
            titleView.text = ep.title
            showView.text = "${ep.showTitle} ›"
            notesCard.visibility = if (ep.summary.isNotBlank()) View.VISIBLE else View.GONE
            notesBody.text = ep.summary
            chaptersBtn.alpha = if (ep.chapters.isNotEmpty()) 1f else 0.38f
            chaptersBtn.isEnabled = ep.chapters.isNotEmpty()
            transcriptBtn.alpha = if (ep.transcriptUrl.isNotBlank()) 1f else 0.38f
            transcriptBtn.isEnabled = ep.transcriptUrl.isNotBlank()
        }

        if (flagsDirty) {
            flagsDirty = false
            cachedDownloaded = isDownloadedLookup(ep.id)
            cachedSaved = isSavedLookup(ep.id)
            sourceBadge.text = when {
                cachedDownloaded -> "Offline cached copy · Original publisher RSS"
                !ep.downloadPermitted -> "Streaming directly from publisher (stream-only)"
                else -> "Streaming directly from publisher RSS"
            }
            downloadBtn.text = if (cachedDownloaded) "✓" else if (ep.downloadPermitted) "⬇" else "—"
            downloadBtn.alpha = if (ep.downloadPermitted || cachedDownloaded) 1f else 0.4f
            saveBtn.text = if (cachedSaved) "★ Saved" else "☆ Save"
            saveBtn.setTextColor(if (cachedSaved) AudioStyle.accent else AudioStyle.foreground)
        }

        val err = snap.errorMessage.orEmpty()
        if (err != lastErrorText) {
            lastErrorText = err
            errorView.visibility = if (err.isBlank()) View.GONE else View.VISIBLE
            errorView.text = err
        }

        val dur = snap.durationMs.coerceAtLeast(1L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val pos = snap.positionMs.coerceIn(0L, dur.toLong()).toInt()
        if (!scrubbing) {
            val durSec = dur / 1000
            val posSec = pos / 1000
            if (durSec != lastDurationSec) {
                lastDurationSec = durSec
                seekBar.max = dur
            }
            seekBar.progress = pos
            if (posSec != lastElapsedSec || changedEp) {
                lastElapsedSec = posSec
                elapsedView.text = AudioFormats.clock(pos)
                remainingView.text = "-${AudioFormats.clock((dur - pos).coerceAtLeast(0))}"
            }
        }

        val playGlyph = when {
            snap.isBuffering -> "…"
            snap.isPlaying -> "❚❚"
            else -> "▶"
        }
        if (playGlyph != lastPlayGlyph) {
            lastPlayGlyph = playGlyph
            playPauseBtn.text = playGlyph
        }

        val speedLabel = "${snap.speed}×"
        if (speedLabel != lastSpeedLabel) {
            lastSpeedLabel = speedLabel
            speedBtn.text = speedLabel
        }

        if (lastTrimEnabled != snap.skipSilence) {
            lastTrimEnabled = snap.skipSilence
            silenceBtn.text = if (snap.skipSilence) "Trim ✓" else "Trim"
            silenceBtn.setTextColor(if (snap.skipSilence) AudioStyle.accent else AudioStyle.foreground)
        }

        val now = System.currentTimeMillis()
        val sleepActive = snap.sleepAtEpisodeEnd || snap.sleepEndAtMs > now
        val sleepLabel = when {
            snap.sleepAtEpisodeEnd -> "End ep"
            snap.sleepEndAtMs > now -> "${(((snap.sleepEndAtMs - now) / 60_000L).toInt()).coerceAtLeast(1)}m"
            else -> "Sleep"
        }
        if (sleepLabel != lastSleepLabel || sleepActive != lastSleepActive) {
            lastSleepLabel = sleepLabel
            lastSleepActive = sleepActive
            sleepBtn.text = sleepLabel
            sleepBtn.setTextColor(if (sleepActive) AudioStyle.accent else AudioStyle.foreground)
        }
    }
}
