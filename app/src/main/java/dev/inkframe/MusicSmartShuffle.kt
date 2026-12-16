package dev.inkframe

import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.session.SessionCommand

internal const val MUSIC_SMART_SHUFFLE = "inkframe.music.smart-shuffle"
internal const val MUSIC_RECOMMENDED = "inkframe.music.recommended"
internal val changeMusicShuffle by lazy { SessionCommand("inkframe.music.change-shuffle", Bundle.EMPTY) }

internal enum class MusicShuffleMode(val label: String) {
    OFF("Off"), SHUFFLE("Shuffle"), SMART("Smart Shuffle")
}

internal fun MediaItem.isMusicRecommendation(): Boolean = mediaMetadata.extras?.getBoolean(MUSIC_RECOMMENDED) == true

internal fun interleaveMusicRecommendations(upcoming: List<Int>, recommendations: List<Int>): List<Int> = buildList {
    var nextRecommendation = 0
    upcoming.forEachIndexed { index, track ->
        add(track)
        if ((index + 1) % 3 == 0 && nextRecommendation < recommendations.size) {
            add(recommendations[nextRecommendation++])
        }
    }
    addAll(recommendations.drop(nextRecommendation))
}
