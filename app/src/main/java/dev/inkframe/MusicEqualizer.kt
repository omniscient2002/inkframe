package dev.inkframe

import android.content.SharedPreferences

internal const val MUSIC_EQUALIZER = "equalizer"
internal const val MUSIC_EQUALIZER_UNAVAILABLE = "inkframe.music.equalizer.unavailable"

internal enum class MusicEqualizer(val label: String) {
    OFF("Off"),
    BASS("Bass emphasis"),
    VOCALS("Vocal clarity"),
    TREBLE("Treble emphasis");

    // Cut the bands outside the target range to keep headroom.
    fun gainMillibels(centerHz: Int): Int = when (this) {
        OFF -> 0
        BASS -> when {
            centerHz <= 160 -> 0
            centerHz <= 480 -> -200
            else -> -400
        }
        VOCALS -> when (centerHz) {
            in 400..4000 -> 0
            in 200..8000 -> -200
            else -> -400
        }
        TREBLE -> when {
            centerHz >= 4000 -> 0
            centerHz >= 1600 -> -200
            else -> -400
        }
    }
}

internal fun musicEqualizer(prefs: SharedPreferences): MusicEqualizer =
    MusicEqualizer.entries.firstOrNull { it.name == prefs.getString(MUSIC_EQUALIZER, null) } ?: MusicEqualizer.OFF
