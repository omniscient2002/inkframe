package dev.inkframe

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.LruCache
import android.widget.ImageView
import java.io.Closeable
import java.io.File
import java.util.concurrent.Executors

internal class ShelfCovers(private val comics: File, private val cacheDir: File) : Closeable {
    private val worker = Executors.newFixedThreadPool(2) { r ->
        Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            r.run()
        }, "InkframeCovers").apply { isDaemon = true }
    }
    private val main = Handler(Looper.getMainLooper())
    private val thumbnails = object : LruCache<String, Bitmap>(14 * 1024 * 1024) {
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
        if (file.isFile && file.length() > 64) {
            BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.RGB_565
            })?.let { return it }
        }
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
        val w = 260
        val h = 368
        val image = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(image)
        canvas.drawColor(BookStyle.surface)

        val borderPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = androidx.core.graphics.ColorUtils.setAlphaComponent(BookStyle.accent, 90)
            style = android.graphics.Paint.Style.STROKE
            strokeWidth = 2.5f
        }
        canvas.drawRoundRect(16f, 16f, w - 16f, h - 16f, 8f, 8f, borderPaint)

        val rulePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = BookStyle.accent
            strokeWidth = 3f
        }
        canvas.drawLine(w * 0.34f, 64f, w * 0.66f, 64f, rulePaint)

        val clean = comicDisplayTitle(title)
        val pen = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = BookStyle.ink
            textSize = 24f
            typeface = android.graphics.Typeface.create(ReaderStyle.preset.headingFace, android.graphics.Typeface.BOLD)
            textAlign = android.graphics.Paint.Align.CENTER
        }
        val words = clean.split(' ').filter(String::isNotBlank)
        val lines = mutableListOf<String>()
        var cur = ""
        val maxTextW = w - 56f
        for (word in words) {
            val candidate = if (cur.isEmpty()) word else "$cur $word"
            if (pen.measureText(candidate) <= maxTextW || cur.isEmpty()) {
                cur = if (pen.measureText(candidate) > maxTextW) candidate.take(15) + "…" else candidate
            } else {
                lines += cur
                cur = word
                if (lines.size == 4) break
            }
        }
        if (cur.isNotEmpty() && lines.size < 4) lines += cur
        val lineH = 31f
        val startY = 160f - ((lines.size - 1) * lineH) / 2f
        lines.forEachIndexed { i, line ->
            canvas.drawText(line, w / 2f, startY + i * lineH, pen)
        }

        val badgePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = BookStyle.accent
            textSize = 13f
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD)
            textAlign = android.graphics.Paint.Align.CENTER
            letterSpacing = 0.14f
        }
        canvas.drawText("INKFRAME EDITION", w / 2f, h - 38f, badgePaint)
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

/**
 * Memory-safe downsampled bitmap file decoder (prevents 12MP user photos from causing
 * UI-thread GC stalls or OOMs on profile avatars and playlist covers).
 */
internal fun decodeSampledBitmapFile(
    path: String,
    maxEdgePx: Int,
    config: Bitmap.Config = Bitmap.Config.RGB_565,
): Bitmap? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    val w = bounds.outWidth
    val h = bounds.outHeight
    if (w <= 0 || h <= 0) return@runCatching null
    var sample = 1
    while (maxOf(w / sample, h / sample) > maxEdgePx) sample *= 2
    BitmapFactory.decodeFile(path, BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = config
    })
}.getOrNull()

private val archiveExtension = Regex("""\.(cbz|cbr|cb7|zip|rar|7z|pdf|jpe?g|png|webp|epub|txt|md|markdown|html?|fb2|rtf|mp3|m4a|m4b|aac|flac|ogg|opus|wav)$""", RegexOption.IGNORE_CASE)
private val archiveCatalogSuffix = Regex("""[.\s]+(?:cbz|cbr|cb7|zip|rar|7z|pdf|jpe?g|png|webp|epub|txt|md|markdown|html?|fb2|rtf|mp3|m4a|m4b|aac|flac|ogg|opus|wav)\s+--\s+.*$""", RegexOption.IGNORE_CASE)
private val volumeCount = Regex("""\s+\(of \d+\)(?=\s|$)""", RegexOption.IGNORE_CASE)
private val yearAndTags = Regex("""\s+\((?:19|20)\d{2}\)(?:\s*(?:\([^()]*\)|\[[^\[\]]*\]))*$""")
private val whitespace = Regex("""\s+""")

internal fun comicDisplayTitle(fileName: String): String {
    val normalized = fileName.replace('_', ' ').replace(whitespace, " ").trim()
    val name = normalized.replace(archiveCatalogSuffix, "").replace(archiveExtension, "")
        .replace(volumeCount, "").replace(yearAndTags, "").trim()
    return name.ifEmpty { "Untitled comic" }
}
