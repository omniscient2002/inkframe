package dev.inkframe

import android.net.Uri
import androidx.core.content.FileProvider

internal const val MUSIC_SESSION_MIME = "application/vnd.inkframe.music-session+json"

class MusicSessionShareProvider : FileProvider() {
    override fun getType(uri: Uri): String? = if (super.getType(uri) != null) MUSIC_SESSION_MIME else null
}
