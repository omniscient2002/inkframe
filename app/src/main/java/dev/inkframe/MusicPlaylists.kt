package dev.inkframe

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

internal data class MusicPlaylist(
    val id: String,
    val name: String,
    val tracks: List<String>,
    val description: String? = null,
    val coverFile: String? = null,
) {
    val searchText get() = listOfNotNull(name, description).joinToString(" ")
}

internal class MusicPlaylists(private val prefs: SharedPreferences) {
    fun all(): List<MusicPlaylist> {
        val data = runCatching { JSONArray(prefs.getString("playlists", "[]")) }.getOrNull() ?: return emptyList()
        return (0 until data.length()).mapNotNull { index ->
            val entry = data.optJSONObject(index) ?: return@mapNotNull null
            val id = entry.optString("id").takeIf(String::isNotBlank) ?: return@mapNotNull null
            val name = entry.optString("name").takeIf(String::isNotBlank) ?: return@mapNotNull null
            val tracks = entry.optJSONArray("tracks") ?: return@mapNotNull null
            MusicPlaylist(id, name, (0 until tracks.length()).map { tracks.optString(it) }.filter(String::isNotBlank),
                (entry.opt("description") as? String)?.takeIf(String::isNotBlank),
                (entry.opt("coverFile") as? String)?.takeIf(String::isNotBlank))
        }
    }

    fun put(playlist: MusicPlaylist) {
        val existing = all()
        val updated = if (existing.any { it.id == playlist.id }) {
            existing.map { if (it.id == playlist.id) playlist else it }
        } else existing + playlist
        save(updated)
    }

    fun remove(id: String) = save(all().filterNot { it.id == id })

    fun removeTrack(editor: SharedPreferences.Editor, trackId: String) {
        val playlists = all()
        val updated = playlists.map { playlist -> playlist.copy(tracks = playlist.tracks.filterNot { it == trackId }) }
        if (playlists != updated) write(editor, updated)
    }

    private fun save(playlists: List<MusicPlaylist>) {
        val editor = prefs.edit()
        write(editor, playlists)
        editor.apply()
    }

    private fun write(editor: SharedPreferences.Editor, playlists: List<MusicPlaylist>) {
        val data = JSONArray()
        playlists.forEach { playlist ->
            data.put(JSONObject().put("id", playlist.id).put("name", playlist.name)
                .put("tracks", JSONArray(playlist.tracks))
                .put("description", playlist.description)
                .put("coverFile", playlist.coverFile))
        }
        editor.putString("playlists", data.toString())
    }
}
