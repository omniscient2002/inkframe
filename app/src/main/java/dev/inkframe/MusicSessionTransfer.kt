package dev.inkframe

import org.json.JSONArray
import org.json.JSONObject

internal const val MAX_TRANSFER_TRACKS = 200
internal const val MAX_TRANSFER_BYTES = 96 * 1024

internal data class TransferTrack(val source: String, val details: MusicDetails)

internal data class MusicSessionTransfer(
    val tracks: List<TransferTrack>,
    val index: Int,
    val positionMs: Long,
    val repeatMode: Int,
) {
    fun encode(): String = JSONObject()
        .put("format", "inkframe-music-session")
        .put("version", 1)
        .put("tracks", JSONArray(tracks.map { track ->
            JSONObject(track.details.encode()).put("source", track.source)
        }))
        .put("index", index)
        .put("positionMs", positionMs)
        .put("repeatMode", repeatMode)
        .toString()

    companion object {
        fun decode(text: String): MusicSessionTransfer {
            val document = JSONObject(text)
            require(document.getString("format") == "inkframe-music-session" && document.getInt("version") == 1)
            val entries = document.getJSONArray("tracks")
            require(entries.length() in 1..MAX_TRANSFER_TRACKS)
            val tracks = (0 until entries.length()).map { i ->
                val entry = entries.getJSONObject(i)
                val source = requireNotNull(parseMusicStreamUrl(entry.getString("source").takeIf { it.length <= 8192 }.orEmpty()))
                fun field(key: String) = (entry.opt(key) as? String)?.trim()?.take(250)?.takeIf(String::isNotEmpty)
                TransferTrack(source, MusicDetails(requireNotNull(field("title")), field("artist"),
                    field("album"), field("albumArtist")))
            }
            val index = document.getInt("index")
            val position = document.getLong("positionMs")
            val repeatMode = document.optInt("repeatMode", 0)
            require(index in tracks.indices && position in 0..Long.MAX_VALUE / 1000 && repeatMode in 0..2)
            return MusicSessionTransfer(tracks, index, position, repeatMode)
        }
    }
}
