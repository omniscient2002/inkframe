package dev.inkframe

import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import kotlin.math.abs
import org.json.JSONArray
import org.json.JSONObject

internal object MusicLyricsLookup {
    data class Match(val album: String?, val durationSeconds: Double, val text: String, val synced: Boolean) {
        val label: String
            get() {
                val duration = durationSeconds.toInt().coerceAtLeast(0)
                val length = if (duration > 0) "${duration / 60}:${(duration % 60).toString().padStart(2, '0')}" else null
                return listOfNotNull(album, length, if (synced) "Synced" else "Plain text").joinToString(" · ")
            }
    }

    fun search(details: MusicDetails, durationMs: Long): List<Match> {
        fun encode(value: String) = URLEncoder.encode(value.take(250), "UTF-8")
        val query = "track_name=${encode(details.title)}&artist_name=${encode(details.artist.orEmpty())}"
        val connection = URI("https://lrclib.net/api/search?$query").toURL().openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 8_000
            connection.readTimeout = 8_000
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("User-Agent", "Inkframe for Android")
            connection.setRequestProperty("Accept", "application/json")
            require(connection.responseCode == HttpURLConnection.HTTP_OK) { "Lyrics lookup is unavailable." }
            val response = connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                val body = StringBuilder()
                val buffer = CharArray(8192)
                while (true) {
                    val read = reader.read(buffer)
                    if (read == -1) break
                    require(body.length + read <= 1_000_000) { "Lyrics response is too large." }
                    body.append(buffer, 0, read)
                }
                body.toString()
            }
            return matches(JSONArray(response), details, durationMs)
        } finally {
            connection.disconnect()
        }
    }

    internal fun matches(result: JSONArray, details: MusicDetails, durationMs: Long): List<Match> {
        fun same(first: String?, second: String?) =
            !first.isNullOrBlank() && first.trim().equals(second?.trim(), ignoreCase = true)
        fun difference(seconds: Double) = if (durationMs > 0 && seconds > 0) abs(durationMs / 1000.0 - seconds)
            else Double.POSITIVE_INFINITY
        return (0 until minOf(result.length(), 100)).mapNotNull { index ->
            val item = result.optJSONObject(index) ?: return@mapNotNull null
            if (item.optBoolean("instrumental") || !same(details.title, item.text("trackName")) ||
                !same(details.artist, item.text("artistName"))) return@mapNotNull null
            val duration = item.optDouble("duration", 0.0)
            val synced = if (difference(duration) <= 2.0) item.text("syncedLyrics") else null
            val content = synced ?: item.text("plainLyrics") ?: return@mapNotNull null
            if (content.toByteArray().size > MAX_LYRICS_BYTES) return@mapNotNull null
            val parsed = parseMusicLyrics(content)
            if (parsed.plainText.isBlank() && parsed.lines.none { it.text.isNotBlank() }) return@mapNotNull null
            Match(item.text("albumName"), duration, content, parsed.lines.isNotEmpty())
        }.sortedWith(compareByDescending<Match> { it.synced }
            .thenByDescending { same(details.album, it.album) }
            .thenBy { difference(it.durationSeconds) })
            .distinctBy(Match::text)
            .take(8)
    }

    private fun JSONObject.text(key: String): String? =
        (opt(key) as? String)?.trim()?.takeIf(String::isNotEmpty)
}
