package dev.inkframe

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.MediaPlayer
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.Future

internal data class AudioPlaybackState(
    val itemId: String?,
    val duration: Int,
    val position: Int,
    val playing: Boolean,
    val speed: Float,
    val timerMinutes: Int,
    val error: String?,
    val chapters: List<AudioChapter> = emptyList(),
    val sessionActive: Boolean = false,
    val timerAtChapterEnd: Boolean = false,
    val boostDb: Int = 0,
) {
    val ready get() = duration > 0 && error == null
}

class AudioPlaybackService : Service() {
    internal inner class Connection : Binder() {
        val service get() = this@AudioPlaybackService
    }

    private val binder = Connection()
    private val main = Handler(Looper.getMainLooper())
    private val metadata = Executors.newSingleThreadExecutor()
    private var metadataTask: Future<*>? = null
    private var rawChapters = emptyList<AudioChapter>()
    private var chapters = emptyList<AudioChapter>()
    private var destroyed = false
    private val listeners = mutableSetOf<(AudioPlaybackState) -> Unit>()
    private lateinit var session: MediaSession
    private lateinit var notifications: NotificationManager
    private lateinit var shelf: LocalShelf
    private lateinit var journal: ActivityJournal
    private lateinit var audio: AudioManager
    private val attrs = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private val focus by lazy {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(attrs)
            .setOnAudioFocusChangeListener({ change -> if (change < 0) pause() }, main)
            .build()
    }
    private val disconnect = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            pause()
        }
    }
    private var item: ShelfEntry? = null
    private var player: MediaPlayer? = null
    private var album: AudioAlbum? = null
    private var trackIndex = 0
    private var trackDuration = 0
    private var prepared = false
    private var playingRequested = false
    private val trackOffset get() = album?.timeline?.startOf(trackIndex) ?: 0
    private var duration = 0
    private var pendingSeek: Int? = null
    private var speed = 1f
    private var boostDb = 0
    private var loudnessEnhancer: android.media.audiofx.LoudnessEnhancer? = null
    private var pausedAtMs = 0L
    private var timerMinutes = 0
    private var sleepDeadlineMs = 0L
    private var sleepBoundary: Int? = null
    private var foreground = false
    private var listeningSince: Long? = null
    private var error: String? = null
    private val timer = Runnable { setTimer(0); pause() }
    private val idle = Runnable {
        if (!playingRequested) stopPlayback()
    }
    private val ticker = object : Runnable {
        override fun run() {
            if (!isPlaying()) return
            val end = sleepBoundary
            if (end != null && position() >= end) {
                pause()
                seek(end)
                setTimer(0)
                return
            }
            val deadline = sleepDeadlineMs
            if (deadline > 0L) {
                val rem = deadline - System.currentTimeMillis()
                if (rem <= 0L) {
                    setTimer(0)
                    pause()
                    return
                }
                val fadeVol = AudiobookProTools.sleepFadeVolume(rem)
                runCatching { player?.setVolume(fadeVol, fadeVol) }
            }
            val now = SystemClock.elapsedRealtime()
            if (now - (listeningSince ?: now) >= 15_000L) {
                recordListening(now, continuing = true)
                persist()
            }
            sendState()
            main.postDelayed(this, 400)
        }
    }

    override fun onCreate() {
        super.onCreate()
        val prefs = getSharedPreferences("reader", MODE_PRIVATE)
        shelf = LocalShelf(prefs)
        journal = ActivityJournal(applicationContext)
        audio = getSystemService(AudioManager::class.java)
        notifications = getSystemService(NotificationManager::class.java)
        notifications.createNotificationChannel(NotificationChannel(CHANNEL, "Audiobook playback", NotificationManager.IMPORTANCE_LOW))
        session = MediaSession(this, "Inkframe audiobook").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() = play()
                override fun onPause() = pause()
                override fun onStop() = stopPlayback()
                override fun onSeekTo(pos: Long) = seek(pos.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt())
                override fun onFastForward() = skip(forward = true)
                override fun onRewind() = skip(forward = false)
            }, main)
        }
        val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(disconnect, filter, Context.RECEIVER_NOT_EXPORTED)
        else @Suppress("DEPRECATION") registerReceiver(disconnect, filter)
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            PLAY -> beginPlayback()
            PAUSE -> pause()
            STOP -> stopPlayback()
        }
        return START_NOT_STICKY
    }

    internal fun observe(listener: (AudioPlaybackState) -> Unit) {
        listeners.add(listener)
        listener(snapshot())
    }

    internal fun removeObserver(listener: (AudioPlaybackState) -> Unit) {
        listeners.remove(listener)
    }

    internal fun load(entry: ShelfEntry) {
        if (!entry.audiobook) return
        if (item?.id == entry.id && error == null) {
            sendState()
            return
        }
        stopPlayback()
        item = entry
        error = null
        duration = 0
        val prefs = getSharedPreferences("reader", MODE_PRIVATE)
        speed = prefs.getFloat("audio-speed:${entry.id}", 1f).coerceIn(.75f, 2f)
        boostDb = prefs.getInt("audio-boost:${entry.id}", 0).coerceIn(0, 12)
        pausedAtMs = 0L
        sendState()
        val source = File(filesDir, entry.id)
        if (source.extension == AudioAlbum.EXTENSION) {
            metadataTask = metadata.submit {
                val result = runCatching { AudioAlbum.read(source) }
                main.post {
                    if (destroyed || item !== entry) return@post
                    val book = result.getOrElse {
                        playbackError(it.message ?: "This audiobook group could not be opened.")
                        return@post
                    }
                    album = book
                    duration = book.timeline.duration
                    val target = entry.audioPosition.coerceIn(0, duration)
                    val start = book.timeline.locate(target)
                    prepareTrack(start.track, target)
                }
                result.getOrNull()?.let { book ->
                    val parsed = runCatching(book::readChapters).getOrDefault(emptyList())
                    main.post {
                        if (!destroyed && item === entry && error == null) {
                            rawChapters = parsed
                            chapters = AudioChapters.inRange(parsed, duration)
                            sendState()
                        }
                    }
                }
            }
        } else {
            metadataTask = metadata.submit {
                val parsed = AudioChapters.read(source)
                main.post {
                    if (!destroyed && item === entry && error == null) {
                        rawChapters = parsed
                        chapters = AudioChapters.inRange(parsed, duration)
                        sendState()
                    }
                }
            }
            prepareTrack(0, entry.audioPosition)
        }
    }

    private fun prepareTrack(index: Int, target: Int) {
        val current = item ?: return
        recordListening(SystemClock.elapsedRealtime())
        main.removeCallbacks(ticker)
        player?.release()
        prepared = false
        trackIndex = index
        trackDuration = 0
        pendingSeek = target
        val source = album?.parts?.get(index)?.file ?: File(filesDir, current.id)
        val media = MediaPlayer()
        player = media
        publishSession()
        try {
            media.setAudioAttributes(attrs)
            media.setWakeMode(applicationContext, PowerManager.PARTIAL_WAKE_LOCK)
            media.setOnPreparedListener {
                if (player !== media) return@setOnPreparedListener
                val measured = media.duration
                if (measured <= 0) {
                    playbackError("An audiobook part does not have a usable duration.")
                    return@setOnPreparedListener
                }
                prepared = true
                trackDuration = measured
                if (album == null) duration = trackDuration
                chapters = AudioChapters.inRange(rawChapters, duration)
                val destination = (pendingSeek ?: target).coerceIn(0, duration)
                val local = (destination - trackOffset).coerceIn(0, trackDuration)
                if (local > 0) {
                    pendingSeek = destination
                    media.seekTo(local.toLong(), MediaPlayer.SEEK_CLOSEST)
                } else {
                    pendingSeek = null
                    resumePrepared()
                }
                persist()
                publishSession()
            }
            media.setOnCompletionListener {
                if (player !== media) return@setOnCompletionListener
                val book = album
                val adjacent = trackIndex + 1
                if (book != null && adjacent < book.parts.size) {
                    val start = book.timeline.startOf(adjacent)
                    if (sleepBoundary?.let { start >= it } == true) {
                        setTimer(0)
                        pause()
                    }
                    prepareTrack(adjacent, start)
                } else {
                    pendingSeek = duration
                    setTimer(0)
                    pause()
                }
            }
            media.setOnSeekCompleteListener {
                if (player === media) {
                    pendingSeek = null
                    resumePrepared()
                    publishSession()
                }
            }
            media.setOnErrorListener { _, _, _ ->
                if (player === media) playbackError("This audio encoding could not be played.")
                true
            }
            source.inputStream().use { media.setDataSource(it.fd) }
            media.prepareAsync()
        } catch (_: Exception) {
            playbackError("This audio file could not be opened.")
        }
    }

    internal fun play() {
        if (duration <= 0 || playingRequested) return
        runCatching { startForegroundService(Intent(this, AudioPlaybackService::class.java).setAction(PLAY)) }
            .onFailure { playbackError("Couldn’t start background playback. Try opening the audiobook again.") }
    }

    private fun beginPlayback() {
        if (duration <= 0 || player == null || item == null) {
            stopSelf()
            return
        }
        if (playingRequested) return
        runCatching {
            main.removeCallbacks(idle)
            session.isActive = true
            val notification = buildNotification(assumePlaying = true)
            if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIFICATION, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            else startForeground(NOTIFICATION, notification)
            foreground = true
            if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                pause()
                return
            }
            playingRequested = true
            runCatching { player?.setVolume(1f, 1f) }
            if (position() >= duration) {
                seek(0)
            } else if (pausedAtMs > 0L && getSharedPreferences("reader", MODE_PRIVATE).getBoolean(AudiobookProTools.PREF_AUTO_REWIND, true)) {
                val rewind = AudiobookProTools.computeAutoRewindMs(System.currentTimeMillis() - pausedAtMs)
                pausedAtMs = 0L
                if (rewind > 0) seek((position() - rewind).coerceAtLeast(0))
            }
            applyLoudnessBoost()
            resumePrepared()
            publishSession()
        }.onFailure { playbackError("Playback could not start.") }
    }

    private fun resumePrepared() {
        if (!prepared || !playingRequested || pendingSeek != null || isPlaying()) return
        runCatching {
            player?.let { current ->
                current.playbackParams = current.playbackParams.setSpeed(speed)
                current.start()
            }
            listeningSince = SystemClock.elapsedRealtime()
            main.removeCallbacks(ticker)
            main.post(ticker)
        }.onFailure { playbackError("Playback could not start.") }
    }

    internal fun pause() {
        playingRequested = false
        if (duration > 0) {
            if (isPlaying()) {
                player?.pause()
                pausedAtMs = System.currentTimeMillis()
            }
            recordListening(SystemClock.elapsedRealtime())
            persist()
        }
        audio.abandonAudioFocusRequest(focus)
        main.removeCallbacks(ticker)
        if (foreground) stopForeground(STOP_FOREGROUND_DETACH)
        foreground = false
        if (session.isActive && item != null) {
            notifications.notify(NOTIFICATION, buildNotification())
            main.removeCallbacks(idle)
            main.postDelayed(idle, 5 * 60_000L)
        }
        publishSession()
    }

    internal fun skip(forward: Boolean) {
        val interval = shelf.audioSkipSeconds(forward) * 1000
        seekRelative(if (forward) interval else -interval)
    }

    private fun seekRelative(ms: Int) = seek((position().toLong() + ms).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt())

    internal fun seek(request: Int) {
        if (duration <= 0) return
        val target = request.coerceIn(0, duration)
        val end = sleepBoundary
        if (end != null && target >= end) setTimer(0)
        pendingSeek = target
        val next = album?.timeline?.locate(target)
        if (next != null && next.track != trackIndex) {
            prepareTrack(next.track, target)
        } else if (prepared) {
            val local = (target - trackOffset).coerceIn(0, trackDuration)
            player?.seekTo(local.toLong(), MediaPlayer.SEEK_CLOSEST)
        }
        persist()
        publishSession()
    }

    internal fun setSpeed(value: Float) {
        speed = value.coerceIn(.75f, 2f)
        item?.let {
            getSharedPreferences("reader", MODE_PRIVATE).edit().putFloat("audio-speed:${it.id}", speed).apply()
        }
        if (isPlaying()) runCatching { player?.let { it.playbackParams = it.playbackParams.setSpeed(speed) } }
        publishSession()
    }

    internal fun setBoostDb(db: Int) {
        boostDb = db.coerceIn(0, 12)
        item?.let {
            getSharedPreferences("reader", MODE_PRIVATE).edit().putInt("audio-boost:${it.id}", boostDb).apply()
        }
        applyLoudnessBoost()
        sendState()
    }

    private fun applyLoudnessBoost() {
        runCatching { loudnessEnhancer?.release() }
        loudnessEnhancer = null
        val media = player ?: return
        if (boostDb <= 0) return
        runCatching {
            val sessionId = media.audioSessionId
            if (sessionId > 0) {
                loudnessEnhancer = android.media.audiofx.LoudnessEnhancer(sessionId).apply {
                    setTargetGain(boostDb * 100)
                    enabled = true
                }
            }
        }
    }

    internal fun setTimer(minutes: Int) {
        sleepBoundary = null
        timerMinutes = minutes.coerceIn(0, 120)
        sleepDeadlineMs = if (timerMinutes > 0) System.currentTimeMillis() + timerMinutes * 60_000L else 0L
        runCatching { player?.setVolume(1f, 1f) }
        main.removeCallbacks(timer)
        if (timerMinutes > 0) main.postDelayed(timer, timerMinutes * 60_000L)
        sendState()
    }

    internal fun sleepAtChapterEnd() {
        val boundary = AudioChapters.endOfCurrent(chapters, position(), duration) ?: return
        setTimer(0)
        sleepBoundary = boundary
        sendState()
    }

    private fun stopPlayback() {
        metadataTask?.cancel(true)
        metadataTask = null
        rawChapters = emptyList()
        chapters = emptyList()
        if (duration > 0) persist()
        recordListening(SystemClock.elapsedRealtime())
        audio.abandonAudioFocusRequest(focus)
        main.removeCallbacks(ticker)
        main.removeCallbacks(timer)
        main.removeCallbacks(idle)
        timerMinutes = 0
        sleepDeadlineMs = 0L
        sleepBoundary = null
        pausedAtMs = 0L
        runCatching { loudnessEnhancer?.release() }
        loudnessEnhancer = null
        player?.release()
        player = null
        album = null
        trackIndex = 0
        trackDuration = 0
        prepared = false
        playingRequested = false
        item = null
        duration = 0
        pendingSeek = null
        error = null
        session.isActive = false
        if (foreground) stopForeground(STOP_FOREGROUND_REMOVE)
        foreground = false
        notifications.cancel(NOTIFICATION)
        stopSelf()
        sendState()
    }

    private fun playbackError(message: String) {
        val current = item
        stopPlayback()
        item = current
        error = message
        sendState()
    }

    private fun isPlaying() = prepared && runCatching { player?.isPlaying == true }.getOrDefault(false)

    private fun position() = pendingSeek ?: if (prepared) {
        val limit = album?.timeline?.lengthOf(trackIndex) ?: trackDuration
        val local = runCatching { player?.currentPosition ?: 0 }.getOrDefault(0).coerceIn(0, limit)
        (trackOffset + local).coerceAtMost(duration)
    } else 0

    private fun persist() {
        val current = item ?: return
        if (duration > 0) shelf.saveAudioPosition(current.id, position())
    }

    private fun recordListening(now: Long, continuing: Boolean = false) {
        val start = listeningSince ?: return
        listeningSince = if (continuing) now else null
        if (now > start) journal.addTime(ActivityJournal.AUDIOBOOK, System.currentTimeMillis(), now - start)
    }

    private fun snapshot() = AudioPlaybackState(item?.id, duration, position(), playingRequested, speed, timerMinutes, error,
        chapters, session.isActive, sleepBoundary != null, boostDb)

    private fun sendState() {
        val state = snapshot()
        listeners.toList().forEach { it(state) }
    }

    private fun publishSession() {
        val current = item
        if (current != null) {
            val title = shelf.displayTitle(current.id, current.title)
            session.setMetadata(MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, duration.toLong()).build())
            session.setSessionActivity(openPlayer(current.id))
        }
        val playing = isPlaying()
        val state = when {
            error != null -> PlaybackState.STATE_ERROR
            duration <= 0 || (!prepared && playingRequested) -> PlaybackState.STATE_BUFFERING
            playing -> PlaybackState.STATE_PLAYING
            else -> PlaybackState.STATE_PAUSED
        }
        session.setPlaybackState(PlaybackState.Builder()
            .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE
                or PlaybackState.ACTION_SEEK_TO or PlaybackState.ACTION_STOP or PlaybackState.ACTION_REWIND
                or PlaybackState.ACTION_FAST_FORWARD)
            .setState(state, position().toLong(), if (playing) speed else 0f)
            .build())
        if (foreground && current != null) notifications.notify(NOTIFICATION, buildNotification())
        sendState()
    }

    private fun openPlayer(id: String) = PendingIntent.getActivity(this, 13,
        Intent(this, ReaderActivity::class.java).setAction(OPEN_AUDIO).putExtra(ITEM_ID, id)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private fun buildNotification(assumePlaying: Boolean = false): Notification {
        val playing = assumePlaying || playingRequested
        fun command(action: String, code: Int) = PendingIntent.getService(this, code,
            Intent(this, AudioPlaybackService::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_audio_notification)
            .setContentTitle(item?.let { shelf.displayTitle(it.id, it.title) } ?: "Inkframe")
            .setContentText("Audiobook")
            .setContentIntent(item?.let { openPlayer(it.id) })
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(
                android.graphics.drawable.Icon.createWithResource(this, if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play),
                if (playing) "Pause" else "Play", command(if (playing) PAUSE else PLAY, 14),
            ).build())
            .addAction(Notification.Action.Builder(
                android.graphics.drawable.Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel),
                "Stop", command(STOP, 15),
            ).build())
            .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(0, 1))
            .build()
    }

    override fun onDestroy() {
        destroyed = true
        stopPlayback()
        metadata.shutdownNow()
        unregisterReceiver(disconnect)
        session.release()
        journal.close()
        super.onDestroy()
    }

    companion object {
        const val OPEN_AUDIO = "dev.inkframe.OPEN_AUDIO"
        const val ITEM_ID = "inkframe.audio.id"
        private const val PLAY = "dev.inkframe.audio.PLAY"
        private const val PAUSE = "dev.inkframe.audio.PAUSE"
        internal const val STOP = "dev.inkframe.audio.STOP"
        private const val CHANNEL = "inkframe-audiobook"
        private const val NOTIFICATION = 402
    }
}
