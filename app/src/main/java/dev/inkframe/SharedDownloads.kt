package dev.inkframe

import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/** Local copies remain accessible independently of remote membership. */
internal class SharedDownloads(filesDir: File) {
    private val root = File(filesDir, "shared-downloads")
    private val partialRoot = File(filesDir, "shared-partials")

    data class Download(val key: String, val name: String, val size: Long, val file: File)
    data class Partial(val key: String, val origin: String, val item: SharedLibraryClient.Item, val received: Long)

    fun list(): List<Download> = root.listFiles().orEmpty().asSequence()
        .filter { KEY.matches(it.name) }
        .sortedByDescending(File::lastModified)
        .mapNotNull { find(it.name) }
        .toList()

    fun find(key: String): Download? {
        if (!KEY.matches(key)) return null
        val directory = File(root, key)
        return runCatching {
            val metadata = File(directory, "download.json")
            if (metadata.length() !in 1L..8192L) return null
            val data = JSONObject(metadata.readText())
            val name = data.getString("name")
            val size = data.getLong("size")
            val payload = File(directory, "payload")
            if (size !in 1L..SharedLibraryClient.MAX_BYTES || !payload.isFile || payload.length() != size) return null
            Download(key, name, size, payload)
        }.getOrNull()
    }

    fun partials(): List<Partial> = partialRoot.listFiles().orEmpty().asSequence()
        .filter { KEY.matches(it.name) }
        .sortedByDescending(File::lastModified)
        .mapNotNull { directory ->
            runCatching {
                val metadata = File(directory, "download.json")
                if (metadata.length() !in 1L..8192L) return@runCatching null
                val data = JSONObject(metadata.readText())
                val origin = data.getString("origin")
                val item = SharedLibraryClient.Item(data.getString("id"), data.getString("name"),
                    data.getLong("size"), data.getString("digest"))
                val received = File(directory, "payload").length()
                if (item.size !in 1L..SharedLibraryClient.MAX_BYTES ||
                    received !in 0..item.size || key(origin, item) != directory.name ||
                    File(root, directory.name).isDirectory
                ) return@runCatching null
                Partial(directory.name, origin, item, received)
            }.getOrNull()
        }.toList()

    fun download(origin: String, item: SharedLibraryClient.Item, fetch: (File) -> Unit): Download {
        require(item.size in 1L..SharedLibraryClient.MAX_BYTES) { "Invalid file size." }
        val key = key(origin, item)
        synchronized(promotionLock) {
            find(key)?.let { return it }
            check(inFlight.add(key)) { "This file already has an active transfer." }
        }
        try {
            if (!root.isDirectory && !root.mkdirs()) throw IOException("Couldn’t open download storage.")
            val stage = File(partialRoot, key)
            if (!stage.isDirectory && !stage.mkdirs()) throw IOException("Couldn’t open temporary download storage.")
            val payload = File(stage, "payload")
            val remaining = item.size - payload.length().coerceIn(0, item.size)
            if (root.usableSpace < remaining + 16L * 1024 * 1024) throw IOException("There’s not enough space for this download.")
            val metadata = JSONObject().put("name", item.name).put("size", item.size)
                .put("origin", origin).put("id", item.id).put("digest", item.digest)
            val metadataTemp = File(stage, "download.tmp")
            metadataTemp.writeText(metadata.toString())
            Files.move(metadataTemp.toPath(), File(stage, "download.json").toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            fetch(payload)
            check(payload.length() == item.size) { "The download is incomplete." }
            Files.move(stage.toPath(), File(root, key).toPath(), StandardCopyOption.ATOMIC_MOVE)
        } finally {
            synchronized(promotionLock) { inFlight.remove(key) }
        }
        return find(key) ?: throw IOException("Couldn’t open the verified download.")
    }

    fun discardPartial(key: String) {
        require(KEY.matches(key))
        synchronized(promotionLock) {
            check(key !in inFlight) { "Stop the active transfer before removing it." }
            val path = File(partialRoot, key)
            check(!path.exists() || path.deleteRecursively()) { "Couldn’t remove the partial download." }
        }
    }

    fun remove(key: String) {
        require(KEY.matches(key))
        synchronized(promotionLock) {
            check(key !in inFlight) { "Wait for the transfer to finish before removing it." }
            val directory = File(root, key)
            if (!directory.exists()) return
            val removed = Files.createTempDirectory(root.toPath(), ".removed-").toFile()
            Files.move(directory.toPath(), File(removed, "item").toPath(), StandardCopyOption.ATOMIC_MOVE)
            removed.deleteRecursively()
        }
    }

    fun clearAbandoned(now: Long = System.currentTimeMillis()) {
        val threshold = now - 24L * 60 * 60 * 1000
        root.listFiles().orEmpty().filter {
            (it.name.startsWith(".incoming-") || it.name.startsWith(".removed-")) &&
                it.lastModified() in 1L until threshold
        }.forEach(File::deleteRecursively)
    }

    companion object {
        private val KEY = Regex("[a-f0-9]{64}")
        private val promotionLock = Any()
        private val inFlight = mutableSetOf<String>()

        fun key(origin: String, item: SharedLibraryClient.Item): String = MessageDigest.getInstance("SHA-256")
            .digest("$origin\n${item.id}\n${item.digest.lowercase()}".encodeToByteArray())
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }
}
