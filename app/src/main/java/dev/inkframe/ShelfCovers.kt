package dev.inkframe

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import java.io.Closeable
import java.io.File
import java.util.concurrent.Executors

internal class ShelfCovers(private val comics: File, private val cacheDir: File) : Closeable {
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val thumbnails = object : LruCache<String, Bitmap>(6 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }
    private val requested = mutableSetOf<String>()
    private val unavailable = mutableSetOf<String>()
    private data class Target(val entry: ShelfEntry, val view: ImageView, val keepOnRefresh: Boolean)
    private val targets = mutableListOf<Target>()
    private var closed = false

    fun resetTargets() {
        targets.removeAll { !it.keepOnRefresh }
    }

    fun retry(id: String) {
        worker.submit {
            File(cacheDir, "cover-$id.jpg").delete()
            File(cacheDir, "cover-v2-$id.jpg").delete()
            main.post {
                if (closed) return@post
                thumbnails.remove(id)
                unavailable.remove(id)
                loadVisible()
            }
        }
    }

    fun unbind(view: ImageView) {
        targets.removeAll { it.view === view }
    }

    fun bind(entry: ShelfEntry, view: ImageView, keepOnRefresh: Boolean = false) {
        unbind(view)
        targets.add(Target(entry, view, keepOnRefresh))
        thumbnails.get(entry.id)?.let(view::setImageBitmap)
    }

    fun loadVisible() {
        if (closed) return
        val visible = Rect()
        for ((entry, view) in targets) {
            if (!view.isShown || !view.getGlobalVisibleRect(visible)) continue
            val hit = thumbnails.get(entry.id)
            if (hit != null) {
                view.setImageBitmap(hit)
                continue
            }
            if (entry.id in unavailable || !requested.add(entry.id)) continue
            worker.submit {
                val bitmap = runCatching { load(entry) }.getOrNull()
                main.post {
                    requested.remove(entry.id)
                    if (closed) return@post
                    if (bitmap == null) {
                        unavailable.add(entry.id)
                    } else {
                        thumbnails.put(entry.id, bitmap)
                        targets.filter { it.entry.id == entry.id }.forEach { it.view.setImageBitmap(bitmap) }
                    }
                }
            }
        }
    }

    private fun load(entry: ShelfEntry): Bitmap {
        val cacheKey = if (entry.audiobook || entry.ebook) "v2-${entry.id}" else entry.id
        val file = File(cacheDir, "cover-$cacheKey.jpg")
        BitmapFactory.decodeFile(file.path)?.let { return it }
        val source = File(comics, entry.id)
        val thumbnail = when {
            entry.audiobook -> AudioFormats.shelfCover(source) ?: return AudioFormats.placeholder()
            entry.ebook -> EpubBook(source).cover() ?: return bookCover(entry.title)
            else -> Comic(source, entry.title).decode(0, 400, software = true)
        }
        runCatching {
            file.outputStream().use { thumbnail.compress(Bitmap.CompressFormat.JPEG, 88, it) }
        }
        return thumbnail
    }

    private fun bookCover(title: String): Bitmap {
        val image = Bitmap.createBitmap(240, 340, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(image)
        canvas.drawColor(BookStyle.surface)
        val pen = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = BookStyle.accent
            textSize = 30f
            typeface = android.graphics.Typeface.SERIF
            textAlign = android.graphics.Paint.Align.CENTER
        }
        canvas.drawText(comicDisplayTitle(title).take(12), 120f, 175f, pen)
        return image
    }

    fun clearDiskCache(done: () -> Unit) {
        worker.submit {
            cacheDir.listFiles()?.filter { it.isFile && it.name.startsWith("cover-") && it.extension == "jpg" }
                ?.forEach(File::delete)
            main.post {
                if (closed) return@post
                thumbnails.evictAll()
                unavailable.clear()
                done()
            }
        }
    }

    override fun close() {
        closed = true
        worker.shutdownNow()
        targets.clear()
        thumbnails.evictAll()
    }
}

private val archiveExtension = Regex("""\.(cbz|cbr|cb7|zip|rar|7z|pdf|jpe?g|png|webp|epub|mp3|m4a|m4b|aac|flac|ogg|opus|wav)$""", RegexOption.IGNORE_CASE)
private val archiveCatalogSuffix = Regex("""[.\s]+(?:cbz|cbr|cb7|zip|rar|7z|pdf|jpe?g|png|webp|epub|mp3|m4a|m4b|aac|flac|ogg|opus|wav)\s+--\s+.*$""", RegexOption.IGNORE_CASE)
private val volumeCount = Regex("""\s+\(of \d+\)(?=\s|$)""", RegexOption.IGNORE_CASE)
private val yearAndTags = Regex("""\s+\((?:19|20)\d{2}\)(?:\s*(?:\([^()]*\)|\[[^\[\]]*\]))*$""")
private val whitespace = Regex("""\s+""")

internal fun comicDisplayTitle(fileName: String): String {
    val normalized = fileName.replace('_', ' ').replace(whitespace, " ").trim()
    val name = normalized.replace(archiveCatalogSuffix, "").replace(archiveExtension, "")
        .replace(volumeCount, "").replace(yearAndTags, "").trim()
    return name.ifEmpty { "Untitled comic" }
}
