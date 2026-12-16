package dev.inkframe

import android.content.ContentResolver
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

internal data class AudioPart(
    val file: File,
    val title: String,
    val duration: Int,
)

internal class AudioAlbum(val parts: List<AudioPart>) {
    val timeline = AudioTimeline(parts.map(AudioPart::duration))

    fun readChapters(): List<AudioChapter> = buildList {
        val embeddedPerTrack = 10_000 / parts.size - 1
        for ((index, part) in parts.withIndex()) {
            if (Thread.currentThread().isInterrupted) return emptyList()
            val start = timeline.startOf(index)
            val embedded = AudioChapters.read(part.file).asSequence()
                .filter { it.startMs < part.duration }.take(embeddedPerTrack).toList()
            if (embedded.firstOrNull()?.startMs != 0) add(AudioChapter(start, part.title))
            embedded.forEach { add(AudioChapter(start + it.startMs, it.title)) }
        }
    }

    companion object {
        const val EXTENSION = "audioalbum"
        const val MAX_TRACKS = 1000
        private const val MAX_ALBUM_BYTES = 4L * 1024 * 1024 * 1024
        private const val MAX_PART_BYTES = 1024L * 1024 * 1024
        private const val MANIFEST = "tracks.json"
        private val validStoredName = Regex("[0-9]{4}\\.[a-z0-9]{2,5}")

        fun read(directory: File): AudioAlbum {
            val manifest = File(directory, MANIFEST)
            require(manifest.length() in 1..1024 * 1024L) { "Audiobook track list is missing or invalid." }
            val document = JSONObject(manifest.readText())
            require(document.getInt("version") == 1)
            val tracks = document.getJSONArray("tracks")
            require(tracks.length() in 1..MAX_TRACKS)
            return AudioAlbum(List(tracks.length()) { i ->
                val record = tracks.getJSONObject(i)
                val name = record.getString("file")
                val file = File(directory, name)
                require(validStoredName.matches(name) && AudioFormats.accepts(file.extension) && file.isFile) {
                    "An audiobook part is missing. Import the group again."
                }
                AudioPart(file, record.getString("title"), record.getInt("duration"))
            })
        }

        fun coverTrack(directory: File): File? = runCatching { read(directory).parts.first().file }.getOrNull()

        fun import(resolver: ContentResolver, directory: File, selected: List<MediaDocument>, folderName: String?): String {
            require(selected.size in 1..MAX_TRACKS) { "Choose between 1 and $MAX_TRACKS audio files." }
            check(directory.mkdir()) { "Could not create the audiobook folder." }
            val byPath = selected.sortedWith { a, b -> Comic.pageOrder.compare(a.name, b.name) }
            var remaining = MAX_ALBUM_BYTES
            val written = byPath.mapIndexed { index, entry ->
                val extension = entry.name.substringAfterLast('.').lowercase(Locale.ROOT)
                require(AudioFormats.accepts(extension)) { "Choose supported audio files for this audiobook." }
                val normalized = "%04d.%s".format(Locale.ROOT, index + 1, extension)
                val file = File(directory, normalized)
                resolver.openInputStream(entry.uri)?.use { input ->
                    val limit = minOf(remaining, MAX_PART_BYTES)
                    var count = 0L
                    file.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            if (Thread.currentThread().isInterrupted) throw InterruptedException()
                            val length = input.read(buffer)
                            if (length < 0) break
                            count += length
                            require(count <= limit) { "The audiobook or one of its audio files exceeds the import size limit." }
                            output.write(buffer, 0, length)
                        }
                    }
                    remaining -= count
                } ?: error("An audiobook part could not be opened.")
                val tags = AudioFormats.trackInfo(file)
                val fallback = comicDisplayTitle(entry.name.substringAfterLast('/'))
                val title = tags.title?.trim()?.take(200)?.takeIf(String::isNotEmpty) ?: fallback
                Pair(AudioPart(file, title, tags.duration), tags)
            }
            val byTags = written.map { (_, tags) -> tags.disc to tags.track }
            val ordered = if (byTags.all { (_, track) -> track > 0 } && byTags.distinct().size == written.size) {
                written.sortedWith(compareBy({ it.second.disc }, { it.second.track }))
            } else written
            val album = AudioAlbum(ordered.map { it.first })
            val tracks = JSONArray()
            for (track in album.parts) tracks.put(JSONObject()
                .put("file", track.file.name).put("title", track.title).put("duration", track.duration))
            File(directory, MANIFEST).writeText(JSONObject().put("version", 1).put("tracks", tracks).toString())
            val taggedAlbum = written.map { it.second.album.orEmpty().trim() }.distinct()
                .singleOrNull()?.takeIf(String::isNotEmpty)
            return taggedAlbum?.take(200) ?: folderName?.take(200)?.takeIf(String::isNotBlank)
                ?: inferTitle(byPath.map { it.name.substringAfterLast('/').substringBeforeLast('.') })
        }

        private fun inferTitle(names: List<String>): String {
            val prefix = names.reduce { left, right -> left.commonPrefixWith(right, ignoreCase = true) }
                .trimEnd { it.isWhitespace() || it in "-–_.,([#" || it.isDigit() }
            return if (names.size == 1) names.first().take(200) else prefix.take(200).ifBlank { "Imported audiobook" }
        }

        fun discover(resolver: ContentResolver, tree: Uri): Pair<String?, List<MediaDocument>> =
            discoverDocuments(resolver, tree, MAX_TRACKS) { name ->
                AudioFormats.accepts(name.substringAfterLast('.', ""))
            }.also { require(it.second.isNotEmpty()) { "No supported audio files were found in this folder." } }
    }
}
