package dev.inkframe

import android.content.Context
import android.os.Handler
import android.os.SystemClock
import androidx.media3.common.AudioAttributes
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer

internal const val MUSIC_CROSSFADE = "crossfade-seconds"
internal val musicCrossfadeOptions = listOf(0, 2, 4, 6, 8, 12)

internal fun musicCrossfadeFraction(startMs: Long, positionMs: Long, endMs: Long): Float =
    if (endMs <= startMs) 0f
    else ((positionMs - startMs).toDouble() / (endMs - startMs)).coerceIn(0.0, 1.0).toFloat()

internal class MusicCrossfade(
    private val context: Context,
    private val player: ExoPlayer,
    private val handler: Handler,
    private val fadeDurationMs: () -> Long,
) : Player.Listener {
    private data class Overlap(
        val player: ExoPlayer,
        val item: MediaItem,
        val fromIndex: Int,
        val nextIndex: Int,
        var startedAt: Long? = null,
        var volume: Float? = null,
        var handoffAt: Long? = null,
        var handoffPosition: Long? = null,
    )

    private var overlap: Overlap? = null
    private var released = false
    private val tick = Runnable { update() }

    fun configure() {
        cancelOverlap()
        schedule()
    }

    override fun onEvents(player: Player, events: Player.Events) {
        if (events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_IS_PLAYING_CHANGED,
                Player.EVENT_TIMELINE_CHANGED, Player.EVENT_REPEAT_MODE_CHANGED, Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED,
                Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_PLAYBACK_STATE_CHANGED, Player.EVENT_PLAYER_ERROR)) {
            val transition = overlap
            if (transition != null && (!player.playWhenReady || player.playerError != null ||
                    player.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE ||
                    (transition.handoffAt == null && !player.isPlaying))) cancelOverlap()
            // Coalesce related changes, including the automatic transition and the handoff seek.
            schedule(delayMs = 0)
        }
    }

    override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
        if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) return
        val handoff = overlap?.handoffPosition
        if (reason == Player.DISCONTINUITY_REASON_SEEK && handoff != null && new.positionMs == handoff &&
            new.mediaItemIndex == overlap?.nextIndex) return
        cancelOverlap()
        schedule(delayMs = 0)
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        val transition = overlap ?: return
        if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_AUTO || !transition.player.isPlaying ||
            transition.startedAt == null || player.currentMediaItemIndex != transition.nextIndex ||
            mediaItem != transition.item || !player.playWhenReady) {
            cancelOverlap()
            return
        }
        val next = transition.player
        val position = next.currentPosition.coerceAtLeast(0)
        transition.handoffAt = SystemClock.elapsedRealtime()
        transition.handoffPosition = position
        next.volume = transition.volume ?: 1f
        player.volume = 0f
        player.seekTo(transition.nextIndex, position)
        schedule(delayMs = 0)
    }

    private fun update() {
        if (released) return
        val transition = overlap
        val handoff = transition?.handoffAt
        if (handoff != null) {
            if (player.isPlaying || !transition.player.isPlaying || SystemClock.elapsedRealtime() - handoff >= 1000 ||
                player.currentMediaItem != transition.item) cancelOverlap()
            schedule(delayMs = 40)
            return
        }
        val duration = fadeDurationMs()
        val currentIndex = player.currentMediaItemIndex
        val nextIndex = player.nextMediaItemIndex
        val current = player.currentMediaItem
        val next = if (nextIndex in 0 until player.mediaItemCount) player.getMediaItemAt(nextIndex) else null
        val eligible = duration > 0 && player.isPlaying && player.repeatMode != Player.REPEAT_MODE_ONE &&
            currentIndex != nextIndex && player.duration > duration && player.isCurrentMediaItemSeekable &&
            current?.localConfiguration?.uri?.scheme in localSchemes && next?.localConfiguration?.uri?.scheme in localSchemes
        if (!eligible || next == null) {
            cancelOverlap()
            schedule()
            return
        }
        if (transition != null && (transition.item != next || transition.fromIndex != currentIndex ||
                transition.nextIndex != nextIndex || transition.player.playerError != null ||
                transition.player.playbackState == Player.STATE_ENDED)) {
            cancelOverlap()
            schedule()
            return
        }
        val remaining = (player.duration - player.currentPosition).coerceAtLeast(0)
        if (remaining > duration + 1800) {
            cancelOverlap()
            schedule(delayMs = (remaining - duration - 1800).coerceAtMost(1000))
            return
        }
        val active = transition ?: if (remaining >= 350) preload(next, currentIndex, nextIndex) else null
        if (active != null && remaining <= duration && active.player.playbackState == Player.STATE_READY) {
            val start = active.startedAt ?: if (remaining >= 250 && active.player.duration > remaining + 150) {
                active.volume = player.volume
                active.startedAt = player.currentPosition
                active.player.play()
                player.currentPosition
            } else null
            if (start != null && active.player.isPlaying) {
                val progress = musicCrossfadeFraction(start, player.currentPosition, player.duration)
                val volume = active.volume ?: 1f
                player.volume = volume * (1f - progress)
                active.player.volume = volume * progress
            }
        }
        schedule(delayMs = 40)
    }

    private fun preload(item: MediaItem, from: Int, next: Int): Overlap? {
        val preview = runCatching { ExoPlayer.Builder(context).build() }.getOrNull() ?: return null
        return runCatching {
            preview.setAudioAttributes(AudioAttributes.DEFAULT, false)
            if (player.audioSessionId > 0) preview.audioSessionId = player.audioSessionId
            preview.volume = 0f
            preview.setMediaItem(item)
            preview.prepare()
            Overlap(preview, item, from, next).also { overlap = it }
        }.getOrElse {
            preview.release()
            null
        }
    }

    private fun schedule(delayMs: Long = 500) {
        handler.removeCallbacks(tick)
        if (!released && fadeDurationMs() > 0 && (player.isPlaying || overlap?.handoffAt != null)) {
            handler.postDelayed(tick, delayMs)
        }
    }

    private fun cancelOverlap() {
        val active = overlap ?: return
        overlap = null
        active.player.release()
        active.volume?.let { player.volume = it }
    }

    fun release() {
        released = true
        handler.removeCallbacks(tick)
        cancelOverlap()
    }

    private companion object {
        val localSchemes = setOf("content", "file")
    }
}
