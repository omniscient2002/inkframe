package dev.inkframe

import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/**
 * Pure-Kotlin folder path resolver (SAF content URIs, file URIs, and streams)
 * plus Most Played track ranking for Inkframe Music.
 */
internal object MusicFolderTools {
    fun extractFolderDisplay(rawUri: String): Pair<String, String> {
        val trimmed = rawUri.trim()
        if (trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)) {
            return "Online Streams" to "Streamed audio"
        }
        val decoded = runCatching { URLDecoder.decode(trimmed, StandardCharsets.UTF_8.name()) }.getOrDefault(trimmed)
        // Extract path portion after SAF /document/<volume>: or file://
        val path = when {
            decoded.contains("/document/") -> decoded.substringAfterLast("/document/").substringAfter(':', decoded.substringAfterLast("/document/"))
            decoded.contains("/tree/") -> decoded.substringAfterLast("/tree/").substringAfter(':', decoded.substringAfterLast("/tree/"))
            decoded.startsWith("file://", true) -> decoded.removePrefix("file://")
            else -> decoded.substringAfterLast(':')
        }.replace('\\', '/').trim('/')

        val segments = path.split('/').filter(String::isNotBlank)
        if (segments.size <= 1) return "Root Folder" to "Device storage"
        val dirSegments = segments.dropLast(1)
        val folderName = dirSegments.last()
        val parentTrail = if (dirSegments.size >= 2) dirSegments.dropLast(1).takeLast(2).joinToString("/") else "Device storage"
        return folderName to parentTrail
    }

    fun rankTopTracks(
        tracks: List<MusicTrack>,
        playCounts: Map<String, Int>,
    ): List<Pair<MusicTrack, Int>> = tracks.mapNotNull { track ->
        val count = playCounts[track.uri] ?: 0
        if (count > 0) track to count else null
    }.sortedWith(
        compareByDescending<Pair<MusicTrack, Int>> { it.second }
            .thenComparator { a, b -> Comic.pageOrder.compare(a.first.title, b.first.title) },
    )
}
