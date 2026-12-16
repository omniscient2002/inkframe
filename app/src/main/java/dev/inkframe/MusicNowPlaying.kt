package dev.inkframe

import android.content.Context
import android.content.res.Configuration
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.media3.common.Player
import dev.inkframe.ReaderStyle.dp
import dev.inkframe.ReaderStyle.pressable
import dev.inkframe.ReaderStyle.text

internal object MusicColors {
    val background get() = PaletteArea.MUSIC.background
    val surface get() = PaletteArea.MUSIC.surface
    val ink get() = PaletteArea.MUSIC.ink
    val muted get() = PaletteArea.MUSIC.muted
    val accent get() = PaletteArea.MUSIC.accent
    val onAccent get() = PaletteArea.MUSIC.onAccent
}

internal fun Context.musicButton(label: String, run: () -> Unit): TextView =
    text(label, 15f, MusicColors.ink, "sans-serif-medium").apply {
        minHeight = dp(48)
        minWidth = dp(48)
        gravity = Gravity.CENTER
        setPadding(dp(8), dp(4), dp(8), dp(4))
        background = pressable(MusicColors.surface, 14)
        setOnClickListener { run() }
    }

internal fun Context.musicTransportButton(icon: Int, label: String, primary: Boolean = false, run: () -> Unit): ImageButton =
    ImageButton(this).apply {
        val padding = dp(if (primary) 17 else 12)
        setPadding(padding, padding, padding, padding)
        minimumHeight = dp(48)
        minimumWidth = dp(48)
        scaleType = ImageView.ScaleType.FIT_CENTER
        imageTintList = ColorStateList.valueOf(if (primary) MusicColors.onAccent else MusicColors.ink)
        background = pressable(if (primary) MusicColors.accent else MusicColors.surface, if (primary) 22 else 16)
        setImageResource(icon)
        contentDescription = label
        tooltipText = label
        setOnClickListener { run() }
    }

internal fun ImageButton.renderPlayAction(player: Player?) {
    val playing = player?.playWhenReady == true && player.playbackState != Player.STATE_ENDED
    val label = when {
        player?.playerError != null -> "Retry playback"
        playing -> "Pause"
        else -> "Play"
    }
    val icon = when (label) {
        "Retry playback" -> android.R.drawable.ic_popup_sync
        "Pause" -> android.R.drawable.ic_media_pause
        else -> android.R.drawable.ic_media_play
    }
    if (contentDescription != label) {
        contentDescription = label
        tooltipText = label
        setImageResource(icon)
    }
}

internal fun toggleMusicPlayback(player: Player) {
    if (player.playerError != null) {
        player.prepare()
        player.play()
        return
    }
    if (player.playWhenReady && player.playbackState != Player.STATE_ENDED) {
        player.pause()
        return
    }
    if (player.playbackState == Player.STATE_IDLE) player.prepare()
    if (player.playbackState == Player.STATE_ENDED) player.seekToDefaultPosition()
    player.play()
}

internal class MusicNowPlaying(
    context: Context,
    close: () -> Unit,
    openQueue: () -> Unit,
    toggleFavorite: () -> Unit,
    locateTrack: () -> Unit,
    openSleepTimer: () -> Unit,
    openLyrics: () -> Unit,
    openOutput: () -> Unit,
    openArtist: () -> Unit,
    openAlbum: () -> Unit,
    toggleAutoplay: () -> Unit,
    openEqualizer: () -> Unit,
    openCrossfade: () -> Unit,
    openShuffle: () -> Unit,
) {
    var player: Player? = null
    private var scrubbing = false
    private var scrubTrack: String? = null
    private val title = context.text("", 32f, MusicColors.ink, ReaderStyle.preset.headingFace).apply {
        isAccessibilityHeading = true
    }
    private val artist = context.text("", 16f, MusicColors.muted).apply {
        minHeight = context.dp(44)
        gravity = Gravity.CENTER_VERTICAL
        setOnClickListener { openArtist() }
    }
    private var album: CharSequence? = null
    private var equalizerLabel = "Equalizer"
    private var autoplayLabel = "Turn autoplay on"
    private var crossfadeLabel = "Crossfade off"
    private var timerActive = false
    private val elapsed = context.text("0:00", 13f, MusicColors.muted)
    private val duration = context.text("0:00", 13f, MusicColors.muted)
    private val seek = SeekBar(context).apply {
        max = 10_000
        contentDescription = "Playback position"
        progressTintList = ColorStateList.valueOf(MusicColors.accent)
        secondaryProgressTintList = ColorStateList.valueOf(MusicColors.muted)
        thumbTintList = ColorStateList.valueOf(MusicColors.accent)
    }
    private val artwork = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val play = context.musicTransportButton(android.R.drawable.ic_media_play, "Play", primary = true) {
        player?.let(::toggleMusicPlayback)
    }.apply { background = context.pressable(MusicColors.accent, 40) }
    private val previous = context.musicTransportButton(android.R.drawable.ic_media_previous, "Previous track") {
        player?.seekToPrevious()
    }.apply { background = context.pressable(
        if (ReaderStyle.preset == ColorPreset.COLLECTORS) MusicColors.surface else Color.TRANSPARENT, 28) }
    private val next = context.musicTransportButton(android.R.drawable.ic_media_next, "Next track") {
        player?.seekToNextMediaItem()
    }.apply { background = context.pressable(
        if (ReaderStyle.preset == ColorPreset.COLLECTORS) MusicColors.surface else Color.TRANSPARENT, 28) }
    private val locate = context.musicButton("Locate file", locateTrack).apply { visibility = View.GONE }
    private val favorite = context.musicIconButton(InkIcon.HEART, "Save to favorites", toggleFavorite).apply {
        background = context.pressable(Color.TRANSPARENT, 12)
    }
    private val shuffle = context.musicIconButton(InkIcon.SHUFFLE, "Shuffle off", openShuffle)
    private val recommendation = context.text("Recommended", 13f, MusicColors.accent).apply {
        visibility = View.GONE
    }
    private val repeat = context.musicIconButton(InkIcon.REPEAT, "Repeat off") {
        player?.let {
            it.repeatMode = when (it.repeatMode) {
                Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                else -> Player.REPEAT_MODE_OFF
            }
        }
    }
    private val cover = object : FrameLayout(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val config = context.resources.configuration
            val heightLimit = if (config.orientation == Configuration.ORIENTATION_PORTRAIT) {
                (config.screenHeightDp - 330).coerceIn(150, 392)
            } else 392
            val size = minOf(View.MeasureSpec.getSize(widthMeasureSpec), context.dp(heightLimit))
            val square = View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY)
            super.onMeasure(square, square)
        }
    }.apply {
        background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
            intArrayOf(MusicColors.surface, MusicColors.background)).apply { cornerRadius = context.dp(10).toFloat() }
        clipToOutline = true
        addView(context.text("♪", 82f, MusicColors.accent).apply {
            gravity = Gravity.CENTER
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, FrameLayout.LayoutParams(-1, -1))
        addView(artwork, FrameLayout.LayoutParams(-1, -1))
    }
    private val lyricsShortcut = context.playerShortcut("Lyrics", InkIcon.LYRICS, openLyrics).apply {
        isEnabled = false
    }
    private val controls = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(title, LinearLayout.LayoutParams(0, -2, 1f))
            addView(favorite, LinearLayout.LayoutParams(context.dp(48), context.dp(48)).apply { marginStart = context.dp(8) })
        })
        addView(recommendation)
        addView(artist)
        addView(locate, LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(10) })
        addView(seek, LinearLayout.LayoutParams(-1, context.dp(44)))
        addView(LinearLayout(context).apply {
            addView(elapsed, LinearLayout.LayoutParams(0, -2, 1f))
            addView(duration)
        })
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER
            setPadding(0, context.dp(12), 0, context.dp(4))
            val size = context.dp(48)
            for (control in listOf(shuffle, repeat)) control.background = context.pressable(Color.TRANSPARENT, 12)
            addView(shuffle, LinearLayout.LayoutParams(0, size, 1f))
            addView(previous, LinearLayout.LayoutParams(0, size, 1f))
            addView(play, LinearLayout.LayoutParams(context.dp(66), context.dp(66)).apply {
                marginStart = context.dp(8)
                marginEnd = context.dp(8)
            })
            addView(next, LinearLayout.LayoutParams(0, size, 1f))
            addView(repeat, LinearLayout.LayoutParams(0, size, 1f))
        })
        addView(View(context).apply { setBackgroundColor(PaletteArea.MUSIC.rule) },
            LinearLayout.LayoutParams(-1, context.dp(1)).apply { topMargin = context.dp(16) })
        addView(buttonRow(context, context.playerShortcut("Output", InkIcon.OUTPUT, openOutput, "Audio output"),
            context.playerShortcut("Queue", InkIcon.QUEUE, openQueue, "Open playback queue"),
            lyricsShortcut))
    }
    val view = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(context.musicIconButton(InkIcon.BACK, "Back to music library", close).apply {
                background = context.pressable(Color.TRANSPARENT, 12)
            }, LinearLayout.LayoutParams(context.dp(48), context.dp(48)))
            addView(context.text("Now playing", 22f, MusicColors.ink, ReaderStyle.preset.headingFace).apply {
                gravity = Gravity.CENTER
                isAccessibilityHeading = true
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(context.musicIconButton(InkIcon.MORE, "Playback options") {
                val options = buildList<Pair<String, () -> Unit>> {
                    album?.takeIf { it.isNotBlank() }?.let { add("Go to album" to openAlbum) }
                    add(equalizerLabel to openEqualizer)
                    if (player?.currentMediaItem != null || timerActive) {
                        add((if (timerActive) "Sleep timer on" else "Sleep timer") to openSleepTimer)
                    }
                    add(autoplayLabel to toggleAutoplay)
                    add(crossfadeLabel to openCrossfade)
                }
                android.app.AlertDialog.Builder(context).setTitle("Playback options")
                    .setItems(options.map { it.first }.toTypedArray()) { _, index -> options[index].second() }
                    .setNegativeButton("Close", null).musicShow()
            }.apply {
                background = context.pressable(Color.TRANSPARENT, 12)
            }, LinearLayout.LayoutParams(context.dp(48), context.dp(48)))
        })
        addView(ScrollView(context).apply {
            isFillViewport = true
            val wide = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE &&
                context.resources.configuration.screenWidthDp >= 560
            addView(LinearLayout(context).apply {
                orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, context.dp(16), 0, context.dp(16))
                if (wide) {
                    val coverWidth = minOf(360, context.resources.configuration.screenWidthDp / 3)
                    addView(cover, LinearLayout.LayoutParams(context.dp(coverWidth), -2).apply { marginEnd = context.dp(24) })
                    addView(controls, LinearLayout.LayoutParams(0, -2, 1f))
                } else {
                    addView(cover, LinearLayout.LayoutParams(-1, -2).apply {
                        gravity = Gravity.CENTER_HORIZONTAL
                        bottomMargin = context.dp(20)
                    })
                    addView(controls, LinearLayout.LayoutParams(-1, -2))
                }
            })
        }, LinearLayout.LayoutParams(-1, 0, 1f))
    }

    init {
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(bar: SeekBar) {
                scrubbing = true
                scrubTrack = player?.currentMediaItem?.mediaId
            }

            override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                if (!fromUser) return
                val current = player ?: return
                val length = current.duration.takeIf { it > 0 } ?: return
                val position = scaleMusicSeek(value, bar.max, length)
                elapsed.text = musicClock(position)
                if (!scrubbing && current.isCurrentMediaItemSeekable) current.seekTo(position)
            }

            override fun onStopTrackingTouch(bar: SeekBar) {
                val current = player
                if (current != null && current.currentMediaItem?.mediaId == scrubTrack &&
                    current.isCurrentMediaItemSeekable && current.duration > 0) {
                    current.seekTo(scaleMusicSeek(bar.progress, bar.max, current.duration))
                }
                scrubbing = false
                scrubTrack = null
                updatePosition()
            }
        })
    }

    fun renderTrack(name: CharSequence, performer: CharSequence?, collection: CharSequence?, recommended: Boolean) {
        title.text = name
        recommendation.visibility = if (recommended) View.VISIBLE else View.GONE
        artist.text = performer ?: ""
        artist.contentDescription = performer?.let { "Go to artist: $it" }
        artist.visibility = if (performer.isNullOrBlank()) View.GONE else View.VISIBLE
        album = collection
    }

    fun renderArt(bitmap: Bitmap?) {
        artwork.setImageBitmap(bitmap)
        artwork.visibility = if (bitmap == null) View.INVISIBLE else View.VISIBLE
    }

    fun renderFavorite(available: Boolean, saved: Boolean) {
        val newlySaved = available && saved && favorite.isEnabled && !favorite.isSelected &&
            favorite.isShown
        favorite.isEnabled = available
        favorite.renderMusicIcon(if (saved) InkIcon.HEART_FILLED else InkIcon.HEART,
            if (saved) "Remove from favorites" else "Save to favorites", saved)
        favorite.alpha = if (available) 1f else .4f
        if (newlySaved) favorite.inkPop()
    }

    fun showSourceRepair(show: Boolean, streaming: Boolean) {
        locate.text = if (streaming) "Edit stream link" else "Locate file"
        locate.visibility = if (show) View.VISIBLE else View.GONE
    }

    fun renderSleepTimer(active: Boolean) {
        timerActive = active
    }

    fun renderAutoplay(active: Boolean) {
        autoplayLabel = if (active) "Turn autoplay off" else "Turn autoplay on"
    }

    fun renderCrossfade(seconds: Int) {
        crossfadeLabel = if (seconds > 0) "Crossfade, $seconds seconds" else "Crossfade off"
    }

    fun renderShuffle(mode: MusicShuffleMode) {
        val label = when (mode) {
            MusicShuffleMode.OFF -> "Shuffle off"
            MusicShuffleMode.SHUFFLE -> "Shuffle on"
            MusicShuffleMode.SMART -> "Smart Shuffle"
        }
        shuffle.renderMusicIcon(if (mode == MusicShuffleMode.SMART) InkIcon.SMART_SHUFFLE else InkIcon.SHUFFLE,
            label, mode != MusicShuffleMode.OFF)
    }

    fun renderEqualizer(preset: MusicEqualizer, unavailable: Boolean) {
        equalizerLabel = when {
            unavailable -> "Equalizer unavailable on this output"
            preset == MusicEqualizer.OFF -> "Equalizer off"
            else -> "Equalizer, ${preset.label}"
        }
    }

    fun updateControls() {
        val current = player
        val hasTrack = current?.currentMediaItem != null
        play.isEnabled = hasTrack
        previous.isEnabled = hasTrack && current?.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS) == true
        next.isEnabled = current?.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM) == true && current.hasNextMediaItem()
        previous.alpha = if (previous.isEnabled) 1f else .4f
        next.alpha = if (next.isEnabled) 1f else .4f
        play.alpha = if (play.isEnabled) 1f else .4f
        lyricsShortcut.isEnabled = hasTrack
        shuffle.isEnabled = hasTrack
        repeat.isEnabled = hasTrack
        play.renderPlayAction(current)
        val mode = current?.repeatMode ?: Player.REPEAT_MODE_OFF
        val label = when (mode) {
            Player.REPEAT_MODE_ALL -> "Repeat all"
            Player.REPEAT_MODE_ONE -> "Repeat one"
            else -> "Repeat off"
        }
        repeat.renderMusicIcon(if (mode == Player.REPEAT_MODE_ONE) InkIcon.REPEAT_ONE else InkIcon.REPEAT,
            label, mode != Player.REPEAT_MODE_OFF)
        updatePosition()
    }

    fun updatePosition() {
        val current = player
        val length = current?.duration?.coerceAtLeast(0) ?: 0
        val totalTime = musicClock(length)
        if (duration.text != totalTime) duration.text = totalTime
        seek.isEnabled = length > 0 && current?.isCurrentMediaItemSeekable == true
        if (scrubbing) return
        val position = current?.currentPosition?.coerceAtLeast(0) ?: 0
        val elapsedTime = musicClock(position)
        if (elapsed.text != elapsedTime) elapsed.text = elapsedTime
        seek.secondaryProgress = musicProgress(current?.bufferedPosition ?: 0, length, seek.max)
        seek.progress = musicProgress(position, length, seek.max)
    }

    private fun buttonRow(context: Context, vararg buttons: View) = LinearLayout(context).apply {
        gravity = Gravity.CENTER
        setPadding(0, context.dp(10), 0, 0)
        for (button in buttons) addView(button, LinearLayout.LayoutParams(0, context.dp(48), 1f).apply {
            marginStart = context.dp(4)
            marginEnd = context.dp(4)
        })
    }
}

private fun Context.playerShortcut(label: String, icon: InkIcon, action: () -> Unit, spokenLabel: String = label) =
    text(label, 13f, MusicColors.ink, "sans-serif-medium").apply {
        gravity = Gravity.CENTER
        val glyph = InkIconDrawable(icon, MusicColors.ink, dp(22)).apply { setBounds(0, 0, dp(22), dp(22)) }
        setCompoundDrawables(null, glyph, null, null)
        compoundDrawablePadding = dp(3)
        background = pressable(Color.TRANSPARENT, 10)
        contentDescription = spokenLabel
        setOnClickListener { action() }
    }

internal fun scaleMusicSeek(progress: Int, max: Int, durationMs: Long): Long =
    if (max > 0 && durationMs > 0) (progress.coerceIn(0, max).toDouble() / max * durationMs).toLong()
    else 0

internal fun musicProgress(positionMs: Long, durationMs: Long, max: Int): Int =
    if (durationMs > 0 && max > 0) (positionMs.coerceIn(0, durationMs).toDouble() / durationMs * max).toInt()
    else 0

private fun musicClock(milliseconds: Long): String {
    val seconds = milliseconds / 1000
    return "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
}
