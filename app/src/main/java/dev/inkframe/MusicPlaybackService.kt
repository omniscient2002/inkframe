package dev.inkframe

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.media.audiofx.AudioEffect
import android.media.audiofx.Equalizer
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ShuffleOrder
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import org.json.JSONArray

internal class MusicPlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private lateinit var engine: ExoPlayer
    private lateinit var crossfade: MusicCrossfade
    private var equalizer: Equalizer? = null
    private var equalizerSessionId = 0
    private val library by lazy { getSharedPreferences("music-library", MODE_PRIVATE) }
    private val activityClock by lazy { PlaybackActivityClock(this, ActivityJournal.MUSIC) }
    private val main = Handler(Looper.getMainLooper())
    private val sleepAlarm = Runnable { syncSleepTimer() }
    private val libraryChanged = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        when {
            key == MUSIC_SLEEP_TIMER -> {
                crossfade.configure()
                syncSleepTimer()
            }
            key == MUSIC_CROSSFADE -> crossfade.configure()
            key == MUSIC_EQUALIZER -> updateEqualizer(engine.audioSessionId)
            key == "tracks" -> prunePlaybackQueue()
            key?.startsWith(MUSIC_SOURCE_PREFIX) == true -> refreshTrackSource(key.removePrefix(MUSIC_SOURCE_PREFIX))
            key?.startsWith(MUSIC_DOWNLOAD_PREFIX) == true -> refreshTrackSource(key.removePrefix(MUSIC_DOWNLOAD_PREFIX))
            key?.startsWith(MUSIC_DETAILS_PREFIX) == true -> updateQueueItems(key.removePrefix(MUSIC_DETAILS_PREFIX))
        }
    }

    override fun onCreate() {
        super.onCreate()
        engine = ExoPlayer.Builder(this).build()
        engine.setAudioAttributes(AudioAttributes.DEFAULT, true)
        engine.setHandleAudioBecomingNoisy(true)
        engine.setWakeMode(C.WAKE_MODE_LOCAL)
        crossfade = MusicCrossfade(this, engine, main) {
            val sleep = library.getLong(MUSIC_SLEEP_TIMER, 0)
            if (sleep == MUSIC_SLEEP_AT_TRACK_END || (sleep > 0 && sleep <= System.currentTimeMillis())) 0L
            else library.getInt(MUSIC_CROSSFADE, 0).takeIf { it in musicCrossfadeOptions }?.times(1000L) ?: 0L
        }
        engine.addListener(crossfade)
        val known = library.getStringSet("tracks", emptySet()).orEmpty()
        val recommendationIndices = savedIndices("queue-recommendations").toSet()
        val queue = runCatching {
            val saved = JSONArray(library.getString("queue", "[]"))
            (0 until saved.length()).mapNotNull { index ->
                saved.getString(index).takeIf { it in known }
                    ?.let { index to musicItem(this, it, recommended = index in recommendationIndices) }
            }
        }.getOrDefault(emptyList())
        if (queue.isNotEmpty()) {
            val savedIndex = library.getInt("queue-index", 0)
            val index = queue.indexOfFirst { it.first >= savedIndex }.takeIf { it >= 0 } ?: queue.lastIndex
            val position = if (queue[index].first == savedIndex) library.getLong("queue-position", 0L).coerceAtLeast(0) else 0L
            engine.setMediaItems(queue.map { it.second }, index, position)
            engine.shuffleModeEnabled = library.getBoolean("shuffle", false)
            if (engine.shuffleModeEnabled && recommendationIndices.isNotEmpty()) {
                val restoredIndices = queue.mapIndexed { newIndex, (oldIndex, _) -> oldIndex to newIndex }.toMap()
                val order = savedIndices("queue-smart-order").mapNotNull(restoredIndices::get).distinct()
                if (order.size == queue.size) useShuffleOrder(order)
            }
            engine.repeatMode = library.getInt("repeat", Player.REPEAT_MODE_OFF)
                .coerceIn(Player.REPEAT_MODE_OFF, Player.REPEAT_MODE_ALL)
            engine.prepare()
        }
        engine.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                activityClock.setPlaying(isPlaying)
            }

            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                updateEqualizer(audioSessionId)
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) finishSleepTimer()
                else if (playWhenReady) syncSleepTimer()
            }

            override fun onEvents(player: Player, events: Player.Events) {
                if (player.playbackState == Player.STATE_ENDED &&
                    library.getLong(MUSIC_SLEEP_TIMER, 0) == MUSIC_SLEEP_AT_TRACK_END) finishSleepTimer()
                if (player.isPlaying && events.containsAny(Player.EVENT_IS_PLAYING_CHANGED,
                        Player.EVENT_MEDIA_ITEM_TRANSITION)) {
                    player.currentMediaItem?.mediaId?.let(::recordRecentTrack)
                }
                if (events.containsAny(Player.EVENT_TIMELINE_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION,
                        Player.EVENT_POSITION_DISCONTINUITY, Player.EVENT_PLAY_WHEN_READY_CHANGED,
                        Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED, Player.EVENT_REPEAT_MODE_CHANGED)) {
                    save()
                    publishSmartShuffle()
                }
                if (events.contains(Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED) && !player.shuffleModeEnabled &&
                    hasMusicRecommendations()) {
                    main.post { if (session != null && !engine.shuffleModeEnabled) removeMusicRecommendations() }
                }
                if (events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED) && player.playbackState == Player.STATE_ENDED) {
                    continuePlayback()
                }
            }
        })
        library.registerOnSharedPreferenceChangeListener(libraryChanged)
        syncSleepTimer()
        val activity = PendingIntent.getActivity(this, 0, Intent(this, MusicLibraryActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        session = MediaSession.Builder(this, engine).setSessionActivity(activity)
            .setCallback(object : MediaSession.Callback {
                override fun onConnect(mediaSession: MediaSession, controller: MediaSession.ControllerInfo):
                    MediaSession.ConnectionResult {
                    if (controller.packageName != packageName) return super.onConnect(mediaSession, controller)
                    val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
                        .add(changeMusicShuffle).build()
                    return MediaSession.ConnectionResult.AcceptedResultBuilder(mediaSession, controller)
                        .setAvailableSessionCommands(commands).build()
                }

                override fun onCustomCommand(
                    mediaSession: MediaSession,
                    controller: MediaSession.ControllerInfo,
                    customCommand: SessionCommand,
                    args: Bundle,
                ): com.google.common.util.concurrent.ListenableFuture<SessionResult> {
                    if (customCommand != changeMusicShuffle || controller.packageName != packageName) {
                        return super.onCustomCommand(mediaSession, controller, customCommand, args)
                    }
                    val mode = MusicShuffleMode.entries.firstOrNull { it.name == args.getString("mode") }
                    val result = if (mode == null) SessionResult.RESULT_ERROR_BAD_VALUE else changeShuffle(mode)
                    return Futures.immediateFuture(SessionResult(result))
                }

                override fun onAddMediaItems(
                    mediaSession: MediaSession,
                    controller: MediaSession.ControllerInfo,
                    mediaItems: List<MediaItem>,
                ): com.google.common.util.concurrent.ListenableFuture<List<MediaItem>> {
                    val tracks = library.getStringSet("tracks", emptySet()).orEmpty()
                    if (mediaItems.any { it.mediaId !in tracks }) {
                        return Futures.immediateFailedFuture(IllegalArgumentException("Track is outside the music library."))
                    }
                    return Futures.immediateFuture(mediaItems.map { musicItem(this@MusicPlaybackService, it.mediaId) })
                }
            }).build()
        updateEqualizer(engine.audioSessionId)
        publishSmartShuffle()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    private fun savedIndices(key: String): List<Int> = runCatching {
        val list = JSONArray(library.getString(key, "[]"))
        List(list.length()) { list.getInt(it) }
    }.getOrDefault(emptyList())

    private fun shuffleIndices(): List<Int> {
        val order = engine.shuffleOrder
        val indices = generateSequence(order.firstIndex.takeIf { it >= 0 }) { index ->
            order.getNextIndex(index).takeIf { it >= 0 }
        }.take(order.length).toList()
        return indices
    }

    private fun useShuffleOrder(indices: List<Int>) {
        engine.setShuffleOrder(ShuffleOrder.DefaultShuffleOrder(indices.toIntArray(), System.nanoTime()))
    }

    private fun hasMusicRecommendations(): Boolean =
        (0 until engine.mediaItemCount).any { engine.getMediaItemAt(it).isMusicRecommendation() }

    private fun publishSmartShuffle() {
        val active = session ?: return
        val extras = active.sessionExtras
        val smart = engine.shuffleModeEnabled && hasMusicRecommendations()
        if (extras.getBoolean(MUSIC_SMART_SHUFFLE) != smart) {
            active.sessionExtras = Bundle(extras).apply { putBoolean(MUSIC_SMART_SHUFFLE, smart) }
        }
    }

    private fun changeShuffle(mode: MusicShuffleMode): Int {
        if (mode == MusicShuffleMode.SMART) {
            if (engine.shuffleModeEnabled && hasMusicRecommendations()) return SessionResult.RESULT_SUCCESS
            val current = engine.currentMediaItemIndex
            val seed = engine.currentMediaItem?.mediaId ?: return SessionResult.RESULT_ERROR_INVALID_STATE
            val existing = (0 until engine.mediaItemCount).map { engine.getMediaItemAt(it).mediaId }
            val order = if (engine.shuffleModeEnabled) shuffleIndices() else existing.indices.toList()
            val pivot = order.indexOf(current)
            if (pivot < 0) return SessionResult.RESULT_ERROR_INVALID_STATE
            val upcoming = order.drop(pivot + 1).shuffled()
            val amount = ((upcoming.size + 2) / 3).coerceIn(1, 12)
            val recommendations = libraryRecommendations(library, seed, existing.toSet()).take(amount)
            if (recommendations.isEmpty()) return SessionResult.RESULT_INFO_SKIPPED
            engine.addMediaItems(recommendations.map { musicItem(this, it, recommended = true) })
            val newIndices = recommendations.indices.map { existing.size + it }
            useShuffleOrder(order.take(pivot + 1) + interleaveMusicRecommendations(upcoming, newIndices))
            engine.shuffleModeEnabled = true
        } else {
            removeMusicRecommendations()
            engine.shuffleModeEnabled = mode == MusicShuffleMode.SHUFFLE
            if (engine.shuffleModeEnabled) {
                val indices = (0 until engine.mediaItemCount).toList()
                // Let the current track finish before advancing into the newly shuffled queue.
                val current = engine.currentMediaItemIndex
                if (current in indices) useShuffleOrder(listOf(current) + indices.filterNot { it == current }.shuffled())
            }
        }
        save()
        publishSmartShuffle()
        return SessionResult.RESULT_SUCCESS
    }

    private fun removeMusicRecommendations() {
        if (!hasMusicRecommendations()) return
        val current = engine.currentMediaItemIndex
        val currentSuggestion = engine.currentMediaItem?.takeIf(MediaItem::isMusicRecommendation)
        val order = if (engine.shuffleModeEnabled) shuffleIndices() else (0 until engine.mediaItemCount).toList()
        val previous = order.takeWhile { it != current }.lastOrNull { !engine.getMediaItemAt(it).isMusicRecommendation() }
        val precedingItem = previous?.let { engine.getMediaItemAt(it) }
        val moveAfter = previous?.let { previousIndex ->
            (0 until previousIndex).count { !engine.getMediaItemAt(it).isMusicRecommendation() }
        }
        for (index in engine.mediaItemCount - 1 downTo 0) {
            if (index != current && engine.getMediaItemAt(index).isMusicRecommendation()) engine.removeMediaItem(index)
        }
        if (currentSuggestion != null) {
            if (moveAfter != null && moveAfter in 0 until engine.currentMediaItemIndex &&
                engine.getMediaItemAt(moveAfter) == precedingItem) {
                engine.moveMediaItem(engine.currentMediaItemIndex, moveAfter + 1)
            }
            engine.replaceMediaItem(engine.currentMediaItemIndex, musicItem(this, currentSuggestion.mediaId))
        }
    }

    private fun updateEqualizer(sessionId: Int) {
        val preset = musicEqualizer(library)
        if (preset == MusicEqualizer.OFF || sessionId <= 0 || sessionId != equalizerSessionId) releaseEqualizer()
        if (preset == MusicEqualizer.OFF || sessionId <= 0) {
            publishEqualizerStatus(unavailable = false)
            return
        }
        val applied = runCatching {
            val effect = equalizer ?: Equalizer(0, sessionId).also {
                equalizer = it
                equalizerSessionId = sessionId
            }
            check(effect.hasControl())
            val range = effect.bandLevelRange
            val bands = effect.numberOfBands.toInt()
            check(bands > 0)
            for (index in 0 until bands) {
                val band = index.toShort()
                val centerHz = effect.getCenterFreq(band) / 1000
                val gain = preset.gainMillibels(centerHz).coerceIn(range[0].toInt(), range[1].toInt())
                effect.setBandLevel(band, gain.toShort())
            }
            check(effect.setEnabled(true) == AudioEffect.SUCCESS)
        }.isSuccess
        if (!applied) releaseEqualizer()
        publishEqualizerStatus(unavailable = !applied)
    }

    private fun publishEqualizerStatus(unavailable: Boolean) {
        val active = session ?: return
        val extras = active.sessionExtras
        if (extras.getBoolean(MUSIC_EQUALIZER_UNAVAILABLE) == unavailable) return
        active.sessionExtras = Bundle(extras).apply { putBoolean(MUSIC_EQUALIZER_UNAVAILABLE, unavailable) }
    }

    private fun releaseEqualizer() {
        equalizer?.release()
        equalizer = null
        equalizerSessionId = 0
    }

    private fun continuePlayback() {
        if (!library.getBoolean(MUSIC_AUTOPLAY, false) || !engine.playWhenReady ||
            engine.repeatMode != Player.REPEAT_MODE_OFF) return
        val timer = library.getLong(MUSIC_SLEEP_TIMER, 0)
        if (timer == MUSIC_SLEEP_AT_TRACK_END || (timer > 0 && timer <= System.currentTimeMillis())) return
        val id = engine.currentMediaItem?.mediaId ?: return
        val existing = (0 until engine.mediaItemCount).mapTo(mutableSetOf()) { engine.getMediaItemAt(it).mediaId }
        val next = libraryRecommendations(library, id, existing).firstOrNull() ?: return
        val index = engine.mediaItemCount
        engine.addMediaItem(musicItem(this, next))
        engine.seekToDefaultPosition(index)
    }

    private fun syncSleepTimer() {
        val timer = library.getLong(MUSIC_SLEEP_TIMER, 0)
        main.removeCallbacks(sleepAlarm)
        engine.setPauseAtEndOfMediaItems(timer == MUSIC_SLEEP_AT_TRACK_END)
        if (timer <= 0) return
        val remaining = timer - System.currentTimeMillis()
        if (remaining > 0) main.postDelayed(sleepAlarm, remaining) else finishSleepTimer()
    }

    private fun finishSleepTimer() {
        library.edit().remove(MUSIC_SLEEP_TIMER).apply()
        engine.pause()
    }

    private fun refreshTrackSource(id: String) {
        if (id !in library.getStringSet("tracks", emptySet()).orEmpty()) return
        val current = engine.currentMediaItemIndex
        val isCurrent = engine.currentMediaItem?.mediaId == id
        val position = engine.currentPosition
        val failed = engine.playerError != null
        updateQueueItems(id)
        if (isCurrent) {
            engine.seekTo(current, position.coerceAtLeast(0))
            if (failed || engine.playbackState == Player.STATE_IDLE) engine.prepare()
        }
    }

    private fun updateQueueItems(id: String) {
        if (id !in library.getStringSet("tracks", emptySet()).orEmpty()) return
        for (index in 0 until engine.mediaItemCount) {
            val item = engine.getMediaItemAt(index)
            if (item.mediaId == id) engine.replaceMediaItem(index, musicItem(this, id, item.isMusicRecommendation()))
        }
    }

    private fun prunePlaybackQueue() {
        val known = library.getStringSet("tracks", emptySet()).orEmpty()
        val previousCount = engine.mediaItemCount
        for (index in previousCount - 1 downTo 0) {
            if (engine.getMediaItemAt(index).mediaId !in known) engine.removeMediaItem(index)
        }
        if (previousCount > 0 && engine.mediaItemCount == 0) finishSleepTimer()
    }

    private fun recordRecentTrack(id: String) {
        if (id !in library.getStringSet("tracks", emptySet()).orEmpty()) return
        val history = recentMusicTracks(library)
        val edit = library.edit().putLong("played:$id", System.currentTimeMillis())
        if (history.firstOrNull() != id) {
            val updated = (listOf(id) + history.filterNot { it == id }).take(100)
            edit.putString(RECENT_MUSIC_TRACKS, JSONArray(updated).toString())
            edit.putInt("play-count:$id", library.getInt("play-count:$id", 0) + 1)
        }
        edit.apply()
    }

    private fun save() {
        val queue = JSONArray()
        val recommendations = JSONArray()
        for (index in 0 until engine.mediaItemCount) {
            val item = engine.getMediaItemAt(index)
            queue.put(item.mediaId)
            if (item.isMusicRecommendation()) recommendations.put(index)
        }
        val smartOrder = if (recommendations.length() > 0 && engine.shuffleModeEnabled) shuffleIndices() else emptyList()
        library.edit().putString("queue", queue.toString())
            .putString("queue-recommendations", recommendations.toString())
            .putString("queue-smart-order", JSONArray(smartOrder).toString())
            .putInt("queue-index", engine.currentMediaItemIndex)
            .putLong("queue-position", engine.currentPosition)
            .putLong("queue-duration", engine.duration.coerceAtLeast(0L))
            .putBoolean("shuffle", engine.shuffleModeEnabled)
            .putInt("repeat", engine.repeatMode)
            .apply()
    }

    override fun onDestroy() {
        activityClock.close()
        library.unregisterOnSharedPreferenceChangeListener(libraryChanged)
        main.removeCallbacks(sleepAlarm)
        save()
        releaseEqualizer()
        engine.removeListener(crossfade)
        crossfade.release()
        session?.release()
        session = null
        engine.release()
        super.onDestroy()
    }
}

internal const val RECENT_MUSIC_TRACKS = "recent-tracks"
internal const val MUSIC_SOURCE_PREFIX = "source:"
internal const val MUSIC_SLEEP_TIMER = "sleep-timer"
internal const val MUSIC_SLEEP_AT_TRACK_END = -1L

internal fun musicSource(prefs: SharedPreferences, id: String): Uri =
    Uri.parse(prefs.getString("$MUSIC_SOURCE_PREFIX$id", null) ?: id)

internal fun recentMusicTracks(prefs: android.content.SharedPreferences): List<String> {
    val history = runCatching { JSONArray(prefs.getString(RECENT_MUSIC_TRACKS, "[]")) }.getOrNull() ?: return emptyList()
    return (0 until minOf(history.length(), 100)).mapNotNull { history.optString(it).takeIf(String::isNotBlank) }
}

internal fun libraryRecommendations(prefs: SharedPreferences, seedId: String, excluded: Set<String>): List<String> {
    val tracks = prefs.getStringSet("tracks", emptySet()).orEmpty()
    val candidates = tracks.asSequence().filterNot { it in excluded }.associateWith { musicDetails(prefs, it) }
    return relatedMusic(musicDetails(prefs, seedId), candidates, excluded, recentMusicTracks(prefs),
        prefs.getStringSet("favorites", emptySet()).orEmpty())
}

internal fun musicItem(context: Context, key: String, recommended: Boolean = false): MediaItem {
    val prefs = context.getSharedPreferences("music-library", Context.MODE_PRIVATE)
    val details = musicDetails(prefs, key)
    return MediaItem.Builder().setMediaId(key).setUri(musicPlaybackSource(context, prefs, key))
        .setMediaMetadata(MediaMetadata.Builder().setTitle(details.title)
            .setArtist(details.artist).setAlbumTitle(details.album)
            .setAlbumArtist(details.albumArtist)
            .setExtras(if (recommended) Bundle().apply { putBoolean(MUSIC_RECOMMENDED, true) } else null).build())
        .build()
}
