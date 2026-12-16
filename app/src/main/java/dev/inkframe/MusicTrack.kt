package dev.inkframe

import android.content.SharedPreferences
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import org.json.JSONObject

internal const val MUSIC_DETAILS_PREFIX = "details:"

internal data class MusicDetails(
    val title: String, val artist: String?, val album: String?, val albumArtist: String?,
) {
    fun encode(): String = JSONObject()
        .put("title", title).put("artist", artist).put("album", album).put("albumArtist", albumArtist)
        .toString()
}

internal fun musicDetails(prefs: SharedPreferences, id: String): MusicDetails {
    val saved = prefs.getString("$MUSIC_DETAILS_PREFIX$id", null)?.let {
        runCatching {
            val data = JSONObject(it)
            MusicDetails(data.getString("title"), data.optString("artist").ifBlank { null },
                data.optString("album").ifBlank { null }, data.optString("albumArtist").ifBlank { null })
        }.getOrNull()
    }
    return saved ?: MusicDetails(prefs.getString("title:$id", null) ?: "Track",
        prefs.getString("artist:$id", null), prefs.getString("album:$id", null),
        prefs.getString("album-artist:$id", null))
}

internal data class MusicTrack(
    val uri: String,
    val title: String,
    val artist: String,
    val album: String,
    val albumArtist: String,
    val disc: Int,
    val number: Int,
    val addedAt: Long,
) {
    val searchText get() = "$title $artist $album $albumArtist"
}

private val titleOrder = compareBy<MusicTrack, String>(Comic.pageOrder, MusicTrack::title)
    .thenBy(MusicTrack::uri)

internal enum class MusicTrackSort(val label: String, val order: Comparator<MusicTrack>) {
    TITLE("Title", titleOrder),
    ARTIST("Artist", compareBy<MusicTrack, String>(Comic.pageOrder, MusicTrack::artist).then(titleOrder)),
    ALBUM("Album order", compareBy<MusicTrack, String>(Comic.pageOrder, MusicTrack::album)
        .thenBy(Comic.pageOrder, MusicTrack::albumArtist)
        .thenBy { it.disc.coerceAtLeast(1) }
        .thenBy { it.number.takeIf { number -> number > 0 } ?: Int.MAX_VALUE }
        .then(titleOrder)),
    NEWEST("Recently added", compareByDescending(MusicTrack::addedAt).then(titleOrder)),
}

internal fun decodeMusicArtwork(context: Context, source: Uri, maxDimension: Int): Bitmap? = runCatching {
    val retriever = MediaMetadataRetriever()
    try {
        retriever.setDataSource(context, source)
        val bytes = retriever.embeddedPicture ?: return@runCatching null
        if (bytes.size > 8 * 1024 * 1024) return@runCatching null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val dimensions = maxOf(bounds.outWidth, bounds.outHeight)
        var sample = 1
        while (dimensions / sample > maxDimension) sample *= 2
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    } finally {
        retriever.release()
    }
}.getOrNull()
