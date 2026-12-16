package dev.inkframe

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.Process
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors

internal data class PodcastPlaybackSnapshot(
    val episode: PodcastEpisode? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val speed: Float = 1.0f,
    val skipSilence: Boolean = false,
    val sleepEndAtMs: Long = 0L,
    val sleepAtEpisodeEnd: Boolean = false,
    val isOfflineFile: Boolean = false,
    val errorMessage: String? = null,
)

/**
 * Process-wide live Media3 background podcast player service with lock-screen & notification
 * controls, generous cellular/Wi-Fi streaming buffers, cross-protocol HTTP redirects,
 * audio focus, becoming-noisy pause, playback speed (0.75×–2.5×), silence trim,
 * intro/outro skip, smooth 12s sleep fade-out, automatic queue progression, and
 * off-main-thread progress/history persistence so playback and UI stay jitter-free.
 *
 * Always streams directly from the publisher's original audio URL (or user's local offline cache).
 */
@OptIn(UnstableApi::class)
class PodcastPlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private lateinit var player: ExoPlayer
    private lateinit var store: PodcastStore
    private val activityClock by lazy { PlaybackActivityClock(this, ActivityJournal.AUDIOBOOK) }
    private val main = Handler(Looper.getMainLooper())
    private val ioExecutor = Executors.newSingleThreadExecutor { r ->
        Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            r.run()
        }, "InkframePodIO").apply { isDaemon = true }
    }

    private var currentEpisode: PodcastEpisode? = null
    private var playingOffline = false
    private var sleepEndAtMs = 0L
    private var sleepAtEpisodeEnd = false
    private var lastError: String? = null
    private var lastProgressPersistMs = 0L
    private var lastHistoryWriteMs = 0L
    private var cachedSpeed = 1.0f
    private var cachedSkipSilence = false
    private var cachedOutroSkipMs = 0L
    private var tickerRunning = false

    private val ticker = object : Runnable {
        override fun run() {
            val ep = currentEpisode
            if (ep == null || !this@PodcastPlaybackService::player.isInitialized) {
                tickerRunning = false
                return
            }
            val playing = player.isPlaying
            val buffering = player.playbackState == Player.STATE_BUFFERING
            if (!playing && !buffering) {
                tickerRunning = false
                publishSnapshot()
                return
            }

            val dur = player.duration.coerceAtLeast(ep.durationSeconds * 1000L).coerceAtLeast(0L)
            val pos = player.currentPosition.coerceAtLeast(0L)
            var nextDelayMs = 1000L

            if (playing) {
                val now = System.currentTimeMillis()
                // Persist progress asynchronously every 5s (zero Main Thread disk/SQLite stalls!)
                if (now - lastProgressPersistMs >= 5_000L) {
                    lastProgressPersistMs = now
                    persistProgressAsync(ep.id, pos, dur)
                }
                if (now - lastHistoryWriteMs >= 15_000L) {
                    lastHistoryWriteMs = now
                    persistHistoryAsync(ep, pos, dur)
                }
                if (cachedOutroSkipMs > 0L && dur > cachedOutroSkipMs + 10_000L && (dur - pos) <= cachedOutroSkipMs) {
                    player.seekTo(dur)
                }
                if (sleepEndAtMs > 0L) {
                    val rem = sleepEndAtMs - now
                    if (rem <= 0L) {
                        sleepEndAtMs = 0L
                        player.pause()
                        player.volume = 1f
                    } else {
                        player.volume = AudiobookProTools.sleepFadeVolume(rem)
                        if (rem <= 15_000L) nextDelayMs = 250L
                    }
                } else if (player.volume < 0.99f) {
                    player.volume = 1f
                }
            }
            publishSnapshot()
            main.postDelayed(this, nextDelayMs)
        }
    }

    private fun startTickerIfNeeded() {
        if (!tickerRunning) {
            tickerRunning = true
            main.removeCallbacks(ticker)
            main.postDelayed(ticker, 300L)
        }
    }

    private fun stopTicker() {
        tickerRunning = false
        main.removeCallbacks(ticker)
    }

    private fun persistProgressAsync(epId: String, posMs: Long, durMs: Long) {
        ioExecutor.execute { runCatching { store.saveProgress(epId, posMs, durMs) } }
    }

    private fun persistHistoryAsync(ep: PodcastEpisode, posMs: Long, durMs: Long) {
        ioExecutor.execute { runCatching { store.recordHistory(ep, posMs, durMs) } }
    }

    override fun onCreate() {
        super.onCreate()
        store = PodcastStore(this)
        cachedSpeed = store.speed
        cachedSkipSilence = store.skipSilence

        val httpFactory = DefaultHttpDataSource.Factory()
            .setUserAgent("InkFramePodcasts/1.0 (+https://inkframe.dev)")
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(20_000)
        val dataSourceFactory = DefaultDataSource.Factory(this, httpFactory)

        // Generous streaming buffers + 15s back-buffer eliminate LTE/Wi-Fi micro-stutters and make -15s rewinds instant
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ 30_000,
                /* maxBufferMs = */ 90_000,
                /* bufferForPlaybackMs = */ 2_000,
                /* bufferForPlaybackAfterRebufferMs = */ 4_000,
            )
            .setBackBuffer(/* backBufferDurationMs = */ 15_000, /* retainBackBufferFromKeyframe = */ true)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        val renderersFactory = DefaultRenderersFactory(this)

        val attrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
            .build()

        player = ExoPlayer.Builder(this, renderersFactory)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .setLoadControl(loadControl)
            .setSeekBackIncrementMs(15_000L)
            .setSeekForwardIncrementMs(30_000L)
            .build().apply {
                setAudioAttributes(attrs, true)
                setHandleAudioBecomingNoisy(true)
                setWakeMode(C.WAKE_MODE_NETWORK)
                setPlaybackSpeed(cachedSpeed)
                skipSilenceEnabled = cachedSkipSilence
            }

        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                activityClock.setPlaying(isPlaying)
                val ep = currentEpisode
                if (isPlaying) {
                    lastError = null
                    if (ep != null) {
                        val dur = player.duration.coerceAtLeast(ep.durationSeconds * 1000L)
                        val pos = player.currentPosition.coerceAtLeast(0L)
                        persistHistoryAsync(ep, pos, dur)
                        lastHistoryWriteMs = System.currentTimeMillis()
                    }
                    startTickerIfNeeded()
                } else {
                    if (ep != null && player.playbackState != Player.STATE_ENDED) {
                        val dur = player.duration.coerceAtLeast(ep.durationSeconds * 1000L)
                        persistProgressAsync(ep.id, player.currentPosition.coerceAtLeast(0L), dur)
                    }
                    if (player.playbackState != Player.STATE_BUFFERING) stopTicker()
                }
                publishSnapshot()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_BUFFERING) {
                    startTickerIfNeeded()
                } else if (playbackState == Player.STATE_ENDED) {
                    stopTicker()
                    val finished = currentEpisode
                    if (finished != null) {
                        val dur = finished.durationSeconds * 1000L
                        ioExecutor.execute {
                            runCatching {
                                store.setPlayed(finished.id, true)
                                store.removeFromQueue(finished.id)
                                store.recordHistory(finished, dur, dur)
                            }
                        }
                    }
                    if (sleepAtEpisodeEnd) {
                        sleepAtEpisodeEnd = false
                        publishSnapshot()
                        return
                    }
                    ioExecutor.execute {
                        val nextEp = store.queueIds().firstOrNull()?.let(store::findEpisodeById)
                        if (nextEp != null) {
                            main.post { playEpisodeInternal(nextEp, playImmediately = true) }
                        }
                    }
                }
                publishSnapshot()
            }

            override fun onPlayerError(error: PlaybackException) {
                stopTicker()
                lastError = if (playingOffline) {
                    "Couldn’t play downloaded episode file."
                } else {
                    "Stream unavailable from publisher host (${error.errorCodeName})."
                }
                publishSnapshot()
            }
        })

        val openActivity = PendingIntent.getActivity(
            this,
            5101,
            Intent(this, PodcastLibraryActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val created = MediaSession.Builder(this, player)
            .setId("inkframe-podcast-session")
            .setSessionActivity(openActivity)
            .build()
        session = created
        addSession(created)

        activeService = this
        pendingCommand?.let { cmd ->
            pendingCommand = null
            cmd(this)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        val pending = pendingCommand
        if (pending != null) {
            pendingCommand = null
            pending(this)
        } else {
            intent?.getStringExtra(EXTRA_PLAY_EPISODE_ID)?.let { epId ->
                if (currentEpisode?.id != epId) {
                    val autoPlay = intent.getBooleanExtra(EXTRA_PLAY_IMMEDIATELY, true)
                    ioExecutor.execute {
                        val ep = store.findEpisodeById(epId)
                        if (ep != null) main.post { playEpisodeInternal(ep, playImmediately = autoPlay) }
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!this::player.isInitialized || !player.playWhenReady || player.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    internal fun playEpisodeInternal(episode: PodcastEpisode, playImmediately: Boolean) {
        currentEpisode?.let { prev ->
            if (prev.id != episode.id && player.playbackState != Player.STATE_ENDED) {
                persistProgressAsync(prev.id, player.currentPosition.coerceAtLeast(0L), player.duration.coerceAtLeast(prev.durationSeconds * 1000L))
            }
        }
        currentEpisode = episode
        lastError = null
        cachedOutroSkipMs = store.outroSkipSeconds(episode.feedUrl) * 1000L
        val local = store.downloadedFile(episode.id)
        playingOffline = local != null
        val sourceUri = if (local != null) Uri.fromFile(local) else Uri.parse(episode.audioUrl)
        val metaBuilder = MediaMetadata.Builder()
            .setTitle(episode.title)
            .setArtist(episode.showTitle)
            .setAlbumTitle(episode.showTitle)
        if (episode.imageUrl.startsWith("http", true)) {
            metaBuilder.setArtworkUri(Uri.parse(episode.imageUrl))
        }
        val mediaItem = MediaItem.Builder()
            .setMediaId(episode.id)
            .setUri(sourceUri)
            .setMediaMetadata(metaBuilder.build())
            .build()

        val savedPos = store.positionMs(episode.id)
        val introSkipMs = store.introSkipSeconds(episode.feedUrl) * 1000L
        val startPos = if (savedPos <= 1000L && introSkipMs > 0L) introSkipMs else savedPos
        player.setPlaybackSpeed(cachedSpeed)
        player.skipSilenceEnabled = cachedSkipSilence
        player.volume = 1f
        player.setMediaItem(mediaItem, startPos)
        player.prepare()
        player.playWhenReady = playImmediately
        val estDur = store.durationMs(episode.id, episode.durationSeconds)
        persistHistoryAsync(episode, startPos, estDur)
        lastHistoryWriteMs = System.currentTimeMillis()
        lastProgressPersistMs = lastHistoryWriteMs
        if (playImmediately) startTickerIfNeeded()
        publishSnapshot()
    }

    internal fun togglePlayPause() {
        val ep = currentEpisode ?: return
        if (player.playerError != null) {
            playEpisodeInternal(ep, playImmediately = true)
            return
        }
        if (player.isPlaying) {
            player.pause()
        } else {
            if (player.playbackState == Player.STATE_IDLE) player.prepare()
            if (player.playbackState == Player.STATE_ENDED) player.seekTo(0L)
            player.volume = 1f
            player.play()
        }
        publishSnapshot()
    }

    internal fun skipBy(deltaMs: Long) {
        val target = (player.currentPosition + deltaMs).coerceAtLeast(0L)
        val dur = player.duration
        val finalPos = if (dur > 0L) target.coerceAtMost(dur) else target
        player.seekTo(finalPos)
        currentEpisode?.let { ep ->
            persistProgressAsync(ep.id, finalPos, dur.coerceAtLeast(ep.durationSeconds * 1000L))
        }
        publishSnapshot()
    }

    internal fun seekTo(posMs: Long) {
        val safePos = posMs.coerceAtLeast(0L)
        player.seekTo(safePos)
        currentEpisode?.let { ep ->
            persistProgressAsync(ep.id, safePos, player.duration.coerceAtLeast(ep.durationSeconds * 1000L))
        }
        publishSnapshot()
    }

    internal fun setSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.75f, 2.5f)
        cachedSpeed = clamped
        store.speed = clamped
        player.setPlaybackSpeed(clamped)
        publishSnapshot()
    }

    internal fun setSkipSilence(enabled: Boolean) {
        cachedSkipSilence = enabled
        store.skipSilence = enabled
        player.skipSilenceEnabled = enabled
        publishSnapshot()
    }

    internal fun setSleepTimer(minutes: Long, atEpisodeEnd: Boolean) {
        sleepAtEpisodeEnd = atEpisodeEnd
        sleepEndAtMs = if (!atEpisodeEnd && minutes > 0L) System.currentTimeMillis() + minutes * 60_000L else 0L
        player.volume = 1f
        publishSnapshot()
    }

    private fun publishSnapshot() {
        val ep = currentEpisode
        val dur = if (ep != null) player.duration.coerceAtLeast(ep.durationSeconds * 1000L).coerceAtLeast(0L) else 0L
        val pos = if (ep != null) player.currentPosition.coerceAtLeast(0L) else 0L
        val snap = PodcastPlaybackSnapshot(
            episode = ep,
            isPlaying = player.isPlaying,
            isBuffering = player.playbackState == Player.STATE_BUFFERING,
            positionMs = pos,
            durationMs = dur,
            speed = cachedSpeed,
            skipSilence = cachedSkipSilence,
            sleepEndAtMs = sleepEndAtMs,
            sleepAtEpisodeEnd = sleepAtEpisodeEnd,
            isOfflineFile = playingOffline,
            errorMessage = lastError,
        )
        latestSnapshot = snap
        for (l in listeners) l(snap)
    }

    override fun onDestroy() {
        stopTicker()
        activityClock.setPlaying(false)
        currentEpisode?.let { ep ->
            if (player.playbackState != Player.STATE_ENDED) {
                val pos = player.currentPosition.coerceAtLeast(0L)
                val dur = player.duration.coerceAtLeast(ep.durationSeconds * 1000L)
                runCatching { store.saveProgress(ep.id, pos, dur) }
            }
        }
        ioExecutor.shutdown()
        if (activeService === this) activeService = null
        session?.release()
        session = null
        player.release()
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_PLAY_EPISODE_ID = "play_episode_id"
        private const val EXTRA_PLAY_IMMEDIATELY = "play_immediately"

        @Volatile private var activeService: PodcastPlaybackService? = null
        @Volatile private var pendingCommand: ((PodcastPlaybackService) -> Unit)? = null
        @Volatile internal var latestSnapshot: PodcastPlaybackSnapshot = PodcastPlaybackSnapshot()
            private set
        private val listeners = CopyOnWriteArraySet<(PodcastPlaybackSnapshot) -> Unit>()

        internal fun isBufferingAudio(): Boolean = latestSnapshot.isBuffering

        internal fun addListener(listener: (PodcastPlaybackSnapshot) -> Unit) {
            listeners.add(listener)
            listener(latestSnapshot)
        }

        internal fun removeListener(listener: (PodcastPlaybackSnapshot) -> Unit) {
            listeners.remove(listener)
        }

        internal fun playEpisode(context: Context, episode: PodcastEpisode, playImmediately: Boolean = true) {
            val svc = activeService
            if (svc != null) {
                svc.playEpisodeInternal(episode, playImmediately)
                return
            }
            pendingCommand = { s -> s.playEpisodeInternal(episode, playImmediately) }
            val intent = Intent(context.applicationContext, PodcastPlaybackService::class.java)
                .putExtra(EXTRA_PLAY_EPISODE_ID, episode.id)
                .putExtra(EXTRA_PLAY_IMMEDIATELY, playImmediately)
            runCatching { context.applicationContext.startService(intent) }
        }

        internal fun togglePlayPause(context: Context, fallbackEpisode: PodcastEpisode? = null) {
            val svc = activeService
            if (svc != null) {
                if (svc.currentEpisode == null && fallbackEpisode != null) {
                    svc.playEpisodeInternal(fallbackEpisode, playImmediately = true)
                } else {
                    svc.togglePlayPause()
                }
            } else if (fallbackEpisode != null) {
                playEpisode(context, fallbackEpisode, playImmediately = true)
            }
        }

        internal fun skipBy(deltaMs: Long) { activeService?.skipBy(deltaMs) }
        internal fun seekTo(posMs: Long) { activeService?.seekTo(posMs) }
        internal fun setSpeed(speed: Float) { activeService?.setSpeed(speed) }
        internal fun setSkipSilence(enabled: Boolean) { activeService?.setSkipSilence(enabled) }
        internal fun setSleepTimer(minutes: Long, atEpisodeEnd: Boolean) { activeService?.setSleepTimer(minutes, atEpisodeEnd) }
    }
}
