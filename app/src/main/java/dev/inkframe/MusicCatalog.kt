package dev.inkframe

import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import org.json.JSONObject

internal object MusicCatalog {
    data class Release(val id: String, val title: String, val artist: String?) {
        val label: String get() = listOfNotNull(title, artist).joinToString("\n")
    }

    data class Track(val url: String, val details: MusicDetails)

    private const val host = "archive.org"
    private val releaseId = Regex("[A-Za-z0-9_][A-Za-z0-9_.-]{0,127}")

    fun search(query: String): List<Release> {
        val phrase = query.trim().take(120).replace("\\", "\\\\").replace("\"", "\\\"")
        val filter = "collection:netlabels AND mediatype:audio AND (title:\"$phrase\" OR creator:\"$phrase\")"
        val encoded = URLEncoder.encode(filter, "UTF-8")
        val result = request("/advancedsearch.php?q=$encoded&fl%5B%5D=identifier&fl%5B%5D=title" +
            "&fl%5B%5D=creator&rows=30&output=json")
        return releases(result)
    }

    internal fun releases(result: JSONObject): List<Release> {
        val docs = result.getJSONObject("response").getJSONArray("docs")
        return (0 until minOf(docs.length(), 30)).mapNotNull { index ->
            val item = docs.optJSONObject(index) ?: return@mapNotNull null
            val id = item.optString("identifier")
            if (!releaseId.matches(id)) return@mapNotNull null
            Release(id, item.firstText("title") ?: id, item.firstText("creator"))
        }.distinctBy(Release::id)
    }

    fun tracks(release: Release): List<Track> {
        require(releaseId.matches(release.id))
        return tracks(release, request("/metadata/${release.id}"))
    }

    internal fun tracks(release: Release, result: JSONObject): List<Track> {
        val metadata = result.optJSONObject("metadata") ?: return emptyList()
        if (metadata.optString("access-restricted-item") == "true" || result.optBoolean("is_dark")) return emptyList()
        val files = result.optJSONArray("files") ?: return emptyList()
        val entries = (0 until files.length()).asSequence().mapNotNull(files::optJSONObject).filter { file ->
            val name = file.optString("name")
            file.optString("private") != "true" && name.endsWith(".mp3", ignoreCase = true) &&
                name.split('/').none { it.isEmpty() || it == "." || it == ".." }
        }.distinctBy { it.optString("name") }.take(100).toList()
        return entries.sortedWith(compareBy({ file ->
            file.optString("track").substringBefore('/').toIntOrNull() ?: Int.MAX_VALUE
        }, { it.optString("name") })).map { file ->
            val name = file.getString("name")
            val url = URI("https", host, "/download/${release.id}/$name", null).toASCIIString()
            val artist = file.firstText("artist") ?: file.firstText("creator") ?: release.artist
            Track(url, MusicDetails(
                title = file.firstText("title") ?: name.substringAfterLast('/').dropLast(4),
                artist = artist,
                album = release.title,
                albumArtist = release.artist,
            ))
        }
    }

    private fun JSONObject.firstText(key: String): String? {
        val field = opt(key)
        val value = when (field) {
            is String -> field
            is org.json.JSONArray -> field.opt(0) as? String
            else -> null
        }
        return value?.trim()?.take(250)?.takeIf(String::isNotEmpty)
    }

    private fun request(path: String): JSONObject {
        val connection = URI("https://$host$path").toURL().openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 8_000
            connection.readTimeout = 8_000
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Accept", "application/json")
            require(connection.responseCode == HttpURLConnection.HTTP_OK) { "Internet Archive is unavailable." }
            val text = connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                val text = StringBuilder()
                val buffer = CharArray(8192)
                while (true) {
                    val read = reader.read(buffer)
                    if (read == -1) break
                    require(text.length + read <= 2_000_000) { "Catalog response is too large." }
                    text.append(buffer, 0, read)
                }
                text.toString()
            }
            return JSONObject(text)
        } finally {
            connection.disconnect()
        }
    }
}
