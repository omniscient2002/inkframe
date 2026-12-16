package dev.inkframe

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Transfer a copy of the imported reading library, using the same item IDs on restore. */
internal object LibraryBackup {
    private const val MANIFEST = "inkframe-library.json"
    private const val MAX_MANIFEST = 8 * 1024 * 1024
    private const val MAX_ITEMS = 10_000
    private const val DISK_RESERVE = 32L * 1024 * 1024
    private val fileId = Regex("[A-Za-z0-9][A-Za-z0-9_-]{0,100}[.][A-Za-z0-9]{2,12}")
    private val readingExtensions = setOf("cbz", "zip", "cbr", "cb7", "rar", "7z", "pdf", "jpg", "jpeg", "png", "webp", "epub")
    private val partName = Regex("[0-9]{4}[.][a-z0-9]{2,5}")
    private val ints = setOf("page", "panel", "audio", "book-offset", "scroll-page", "epub-spacing", "epub-margin", "comic-dim", "audio-boost")
    private val longs = setOf("added", "opened")
    private val floats = setOf("scroll-offset", "epub-font")
    private val flags = setOf("rtl", "epub-scroll", "epub-sans", "comic-autocrop", "comic-split-wide")
    private val strings = setOf("custom-title", "epub-annotations", "comic-filter", "audio-cast")
    private val sets = setOf("bookmarks", "audio-bookmarks", "epub-bookmarks")
    private val allowed = ints + longs + floats + flags + strings + sets

    private data class Item(val id: String, val title: String, val fields: JSONObject, val files: List<String>)
    data class Restored(val imported: Int, val existing: Int)

    fun write(output: OutputStream, root: File, entries: List<ShelfEntry>, prefs: SharedPreferences): Int {
        val values = prefs.all
        val panelEditsById = mutableMapOf<String, JSONObject>()
        for ((key, value) in values) {
            if (!key.startsWith("panels:") || value !is String) continue
            val anchor = key.removePrefix("panels:")
            panelEditsById.getOrPut(anchor.substringBefore(':')) { JSONObject() }
                .put(anchor.substringAfter(':'), value)
        }
        val items = entries.mapNotNull { entry ->
            require(isReadingId(entry.id)) { "An imported title has an invalid file name." }
            val source = File(root, entry.id)
            if (!source.exists()) return@mapNotNull null
            val files = if (source.isDirectory) {
                require(source.extension == AudioAlbum.EXTENSION)
                AudioAlbum.read(source).parts.map { "${entry.id}/${it.file.name}" }.distinct() +
                    "${entry.id}/tracks.json"
            } else listOf(entry.id)
            val fields = JSONObject()
            for (key in allowed) {
                when (val value = values["$key:${entry.id}"]) {
                    is Set<*> -> fields.put(key, JSONArray(value.toList()))
                    null -> Unit
                    else -> fields.put(key, value)
                }
            }
            panelEditsById[entry.id]?.let { fields.put("panels", it) }
            Item(entry.id, entry.title, fields, files)
        }
        require(items.size in 1..MAX_ITEMS) { "Choose a library with 1 to $MAX_ITEMS imported titles." }
        val document = JSONObject().put("version", 1).put("items", JSONArray().apply {
            items.forEach { item ->
                put(JSONObject().put("id", item.id).put("title", item.title).put("fields", item.fields)
                    .put("files", JSONArray(item.files)))
            }
        }).toString().encodeToByteArray()
        require(document.size <= MAX_MANIFEST) { "Library metadata exceeds the backup limit." }
        ZipOutputStream(output).use { zip ->
            zip.setLevel(0)
            zip.putNextEntry(ZipEntry(MANIFEST))
            zip.write(document)
            zip.closeEntry()
            for (item in items) for (path in item.files) {
                checkInterrupted()
                zip.putNextEntry(ZipEntry("media/$path"))
                File(root, path).inputStream().use { input -> copy(input, zip, Long.MAX_VALUE) }
                zip.closeEntry()
            }
        }
        return items.size
    }

    fun restore(input: InputStream, root: File, prefs: SharedPreferences): Restored {
        val stage = Files.createTempDirectory(root.toPath(), ".inkframe-restore-").toFile()
        val moved = mutableListOf<File>()
        var committed = false
        try {
            val libraryIds = prefs.getStringSet("books", emptySet()).orEmpty().toSet()
            val items = ZipInputStream(input).use { zip ->
                require(zip.nextEntry?.name == MANIFEST) { "Choose an Inkframe reading library backup." }
                val manifest = java.io.ByteArrayOutputStream()
                copy(zip, manifest, MAX_MANIFEST.toLong())
                val parsed = readManifest(JSONObject(manifest.toString("UTF-8")))
                val expected = parsed.values.flatMapTo(mutableSetOf()) { it.files }
                var remaining = (root.usableSpace - DISK_RESERVE).coerceAtLeast(0)
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val path = entry.name.removePrefix("media/")
                    require(!entry.isDirectory && entry.name == "media/$path" && expected.remove(path)) {
                        "The backup contains an unexpected file."
                    }
                    if (path.substringBefore('/') in libraryIds) {
                        // Bound inspection of skipped files without creating an extra copy.
                        copy(zip, null, 8L * 1024 * 1024 * 1024)
                    } else {
                        val file = File(stage, path)
                        file.parentFile?.mkdirs()
                        remaining -= file.outputStream().use { copy(zip, it, remaining) }
                    }
                    zip.closeEntry()
                }
                require(expected.isEmpty()) { "The backup is missing files." }
                parsed.values
            }
            val newItems = items.filterNot { it.id in libraryIds }
            val change = prefs.edit()
            newItems.forEach { item ->
                val source = File(stage, item.id)
                require(source.exists()) { "The backup is missing an imported title." }
                if (source.isDirectory) AudioAlbum.read(source)
                applyMetadata(change, item)
            }
            newItems.forEach { item ->
                checkInterrupted()
                val destination = File(root, item.id)
                require(!destination.exists()) { "A file with this library ID already exists." }
                Files.move(File(stage, item.id).toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE)
                moved += destination
            }
            check(change.putStringSet("books", libraryIds + newItems.map(Item::id)).commit()) {
                "Couldn’t save the restored library."
            }
            committed = true
            return Restored(newItems.size, items.size - newItems.size)
        } finally {
            if (!committed) moved.forEach(File::deleteRecursively)
            stage.deleteRecursively()
        }
    }

    private fun readManifest(document: JSONObject): Map<String, Item> {
        require(document.getInt("version") == 1) { "This backup version is unsupported." }
        val array = document.getJSONArray("items")
        require(array.length() in 1..MAX_ITEMS)
        return buildMap {
            for (index in 0 until array.length()) {
                val record = array.getJSONObject(index)
                val id = record.getString("id")
                val title = record.getString("title")
                require(isReadingId(id) && id !in this && title.length in 1..4096)
                val entries = record.getJSONArray("files")
                val album = id.endsWith(".${AudioAlbum.EXTENSION}")
                require(entries.length() in 1..(if (album) AudioAlbum.MAX_TRACKS + 1 else 1))
                val files = List(entries.length()) { i -> entries.getString(i) }
                require(files.distinct().size == files.size)
                require(files.all { isMediaPath(id, it) } && if (album) "$id/tracks.json" in files else files.size == 1)
                put(id, Item(id, title, record.getJSONObject("fields"), files))
            }
        }
    }

    private fun isReadingId(id: String): Boolean {
        if (!fileId.matches(id)) return false
        val extension = id.substringAfterLast('.')
        return extension.lowercase(java.util.Locale.ROOT) in readingExtensions ||
            extension == AudioAlbum.EXTENSION || AudioFormats.accepts(extension)
    }

    internal fun isMediaPath(id: String, path: String): Boolean {
        if (!isReadingId(id)) return false
        if (!id.endsWith(".${AudioAlbum.EXTENSION}")) return path == id
        if (!path.startsWith("$id/")) return false
        val name = path.removePrefix("$id/")
        return name == "tracks.json" || partName.matches(name) && AudioFormats.accepts(name.substringAfterLast('.'))
    }

    private fun applyMetadata(editor: SharedPreferences.Editor, item: Item) {
        editor.putString("title:${item.id}", item.title)
        for (key in item.fields.keys()) {
            val value = item.fields.get(key)
            val target = "$key:${item.id}"
            when (key) {
                in ints -> if (value is Number) editor.putInt(target, value.toInt().coerceAtLeast(if (key == "panel") -1 else 0))
                in longs -> if (value is Number) editor.putLong(target, value.toLong().coerceAtLeast(0))
                in floats -> if (value is Number && value.toFloat().isFinite()) editor.putFloat(target, value.toFloat())
                in flags -> if (value is Boolean) editor.putBoolean(target, value)
                in strings -> {
                    val maxLen = if (key == "epub-annotations") 262_144 else 4096
                    if (value is String && value.length <= maxLen) editor.putString(target, value)
                }
                in sets -> if (value is JSONArray && value.length() <= 10_000) {
                    editor.putStringSet(target, (0 until value.length()).mapNotNull {
                        (value.get(it) as? String)?.takeIf { text -> text.length <= 4096 }
                    }.toSet())
                }
                "panels" -> if (value is JSONObject) for (index in value.keys()) {
                    val encoded = value.optString(index)
                    if (index.toIntOrNull()?.let { it >= 0 } == true && encoded.length <= 65_536 &&
                        PanelEdits.decode(encoded) != null) editor.putString("panels:${item.id}:$index", encoded)
                }
            }
        }
    }

    private fun checkInterrupted() {
        if (Thread.currentThread().isInterrupted) throw InterruptedException()
    }

    private fun copy(input: InputStream, output: OutputStream?, limit: Long): Long {
        val buffer = ByteArray(64 * 1024)
        var count = 0L
        while (true) {
            checkInterrupted()
            val length = input.read(buffer)
            if (length < 0) return count
            count += length
            require(count <= limit) { "The backup is too large for the available storage." }
            output?.write(buffer, 0, length)
        }
    }
}
