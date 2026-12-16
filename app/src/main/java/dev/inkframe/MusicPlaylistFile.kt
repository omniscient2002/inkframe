package dev.inkframe

internal const val MAX_PLAYLIST_BYTES = 96 * 1024
internal const val MAX_PLAYLIST_ENTRIES = 500

internal data class PlaylistFileEntry(val reference: String, val label: String?) {
    val streamUrl: String? get() = parseMusicStreamUrl(reference)
    val fileName: String?
        get() {
            val path = reference.replace('\\', '/')
            if ("://" in path && !path.startsWith("file://", ignoreCase = true)) return null
            return path.substringAfterLast('/').takeIf { it.isNotBlank() && it != "." && it != ".." }
        }
}

internal data class MusicPlaylistFile(val name: String?, val entries: List<PlaylistFileEntry>) {
    fun encode(): String = buildString {
        appendLine("#EXTM3U")
        name?.let { appendLine("#PLAYLIST:${singleLine(it)}") }
        for (entry in entries) {
            entry.label?.let { appendLine("#EXTINF:-1,${singleLine(it)}") }
            appendLine(entry.reference)
        }
    }

    companion object {
        fun decode(input: String): MusicPlaylistFile {
            var name: String? = null
            var label: String? = null
            val entries = mutableListOf<PlaylistFileEntry>()
            for (raw in input.removePrefix("\uFEFF").lineSequence()) {
                val line = raw.trim()
                when {
                    line.isEmpty() -> Unit
                    line.startsWith("#EXT-X-", ignoreCase = true) -> error("This is an HLS stream manifest.")
                    line.startsWith("#PLAYLIST:", ignoreCase = true) -> {
                        name = line.substringAfter(':').trim().take(80).takeIf(String::isNotEmpty)
                    }
                    line.startsWith("#EXTINF:", ignoreCase = true) -> {
                        label = line.substringAfter(',', "").trim().take(250).takeIf(String::isNotEmpty)
                    }
                    line.startsWith('#') -> Unit
                    else -> {
                        require(line.length <= 8192 && entries.size < MAX_PLAYLIST_ENTRIES)
                        entries.add(PlaylistFileEntry(line, label))
                        label = null
                    }
                }
            }
            require(entries.isNotEmpty())
            return MusicPlaylistFile(name, entries)
        }

        private fun singleLine(value: String) = value.replace('\r', ' ').replace('\n', ' ')
    }
}
