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
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Rect
import android.graphics.drawable.Icon
import android.os.Build
import android.util.Rational
import android.view.View
import androidx.core.content.ContextCompat
import androidx.media3.common.VideoSize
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
    private val thumbnailWorker = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val thumbnails = object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }
    private var thumbnailGeneration = 0

    private val library by lazy { getSharedPreferences("video-library", MODE_PRIVATE) }
    private var selected: Uri? = null
    private var player: ExoPlayer? = null
    private var display: PlayerView? = null
    private lateinit var root: LinearLayout
    private lateinit var status: TextView
    private var playerHeader: View? = null
    private var pipButton: TextView? = null
    private var hidingForPip = false
    private var subtitlePickerOpen = false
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
        if (savedInstanceState == null && intent.getBooleanExtra(IMPORT_VIDEO, false)) pick(VIDEO, "video/*")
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

    private fun showLibrary() {
        releasePlayer()
        selected = null
        updatePipParams()
        playerHeader = null
        pipButton = null
        display = null
        root.removeAllViews()
        root.addView(header("Videos", ::finish).apply {
            addView(action("Add video") { pick(VIDEO, "video/*") }, LinearLayout.LayoutParams(dp(96), dp(48)))
        })
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(16))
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
        if (files.isEmpty()) list.addView(text("Add a video from your device.", 16f, VideoColors.ink))
        files.forEach { key ->
            val uri = Uri.parse(key)
            val title = title(uri)
            val position = library.getLong("position:$key", 0L)
            val row = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(76)
                setPadding(dp(8), dp(7), dp(10), dp(7))
                background = pressable(VideoColors.surface, 7)
                isFocusable = true
                setOnClickListener {
                    selected = uri
                    showPlayer()
                }
            }
            val preview = ImageView(this).apply {
                background = surface(VideoColors.background, 4)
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
            row.addView(preview, LinearLayout.LayoutParams(dp(104), dp(58)))
            val copy = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(text(title, 17f, VideoColors.ink, "serif").apply {
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                })
                if (position > 0) addView(text(
                    "Resume at ${AudioFormats.clock(position.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())}",
                    13f, VideoColors.muted,
                ))
            }
            row.addView(copy, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12) })
            list.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(9) })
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
        root.removeAllViews()
        playerHeader = header(title(uri), ::showLibrary).apply {
            addView(action("Subtitles") { pick(SUBTITLE, "*/*") }, LinearLayout.LayoutParams(dp(92), dp(48)))
            if (supportsPip) {
                val control = action("PiP", ::enterVideoPip).apply {
                    contentDescription = "Enter picture-in-picture"
                    isEnabled = false
                    alpha = .48f
                }
                pipButton = control
                addView(control, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginStart = dp(4) })
            }
        }
        root.addView(playerHeader)
        status = text("", 14f, VideoColors.ink).apply { setPadding(dp(16), 0, dp(16), 0) }
        root.addView(status)
        display = PlayerView(this).apply {
            setShowSubtitleButton(true)
            setShowNextButton(false)
            setShowPreviousButton(false)
            setControllerAutoShow(true)
            setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
            resizeMode = savedFit().mode
            addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
                if (left != oldLeft || top != oldTop || right != oldRight || bottom != oldBottom) updatePipParams()
            }
            findViewById<android.view.View>(androidx.media3.ui.R.id.exo_settings)?.setOnClickListener {
                playbackOptions()
            }
            findViewById<android.view.View>(androidx.media3.ui.R.id.exo_subtitle)?.setOnClickListener {
                chooseTracks(C.TRACK_TYPE_TEXT)
            }
        }
        root.addView(display, LinearLayout.LayoutParams(-1, 0, 1f))
        openPlayback(play)
        setPipChromeHidden(isInPictureInPictureMode)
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
        playerHeader?.visibility = if (hidden) View.GONE else View.VISIBLE
        if (::status.isInitialized) status.visibility = if (hidden) View.GONE else View.VISIBLE
        display?.let { view ->
            if (hidden) view.hideController()
            view.useController = !hidden
            view.resizeMode = if (hidden) AspectRatioFrameLayout.RESIZE_MODE_FIT else savedFit().mode
        }
        root.requestApplyInsets()
    }

    private fun playbackOptions() {
        val engine = player ?: return
        val options = arrayOf("Playback speed · ${engine.playbackParameters.speed}×",
            "Video fit · ${savedFit().label}", "Audio track", "Subtitle track")
        AlertDialog.Builder(this).setTitle("Playback options").setItems(options) { _, index ->
            when (index) {
                0 -> chooseSpeed()
                1 -> chooseVideoFit()
                2 -> chooseTracks(C.TRACK_TYPE_AUDIO)
                3 -> chooseTracks(C.TRACK_TYPE_TEXT)
            }
        }.setNegativeButton("Close", null).inkShow(DialogPalette.Video)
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
                if (!isInPictureInPictureMode) display?.resizeMode = choice.mode
                dialog.dismiss()
            }.setNegativeButton("Close", null).inkShow(DialogPalette.Video)
    }

    private fun chooseSpeed() {
        val engine = player ?: return
        val speeds = listOf(.5f, .75f, 1f, 1.25f, 1.5f, 1.75f, 2f)
        AlertDialog.Builder(this).setTitle("Playback speed")
            .setSingleChoiceItems(speeds.map { "${it}×" }.toTypedArray(), speeds.indexOf(engine.playbackParameters.speed)) { dialog, index ->
                if (player === engine) engine.setPlaybackSpeed(speeds[index])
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
        if (captions) dialog.setNeutralButton("Add subtitle file") { _, _ -> pick(SUBTITLE, "*/*") }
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
            val subtitle = Uri.parse(stored)
            val mime = if (library.getBoolean("subtitle-vtt:$uri", false)) MimeTypes.TEXT_VTT else MimeTypes.APPLICATION_SUBRIP
            item.setSubtitleConfigurations(listOf(MediaItem.SubtitleConfiguration.Builder(subtitle)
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
                if (playbackState == Player.STATE_ENDED) library.edit().remove("position:$uri").apply()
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
        activityClock.setPlaying(false)
        checkpoint()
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

    private fun title(uri: Uri) = library.getString("title:$uri", "Video") ?: "Video"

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
        if (requestCode == SUBTITLE && (video == null || extension !in setOf("srt", "vtt"))) {
            status.text = "Choose an SRT or WebVTT subtitle file."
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
            library.edit().putString("subtitle:$video", uri.toString()).putBoolean("subtitle-vtt:$video", extension == "vtt").apply()
            showPlayer()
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
