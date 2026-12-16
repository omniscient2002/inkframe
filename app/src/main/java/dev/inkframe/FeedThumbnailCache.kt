package dev.inkframe

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.LruCache
import android.view.View
import android.widget.ImageView
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.lang.ref.WeakReference
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/**
 * Low-priority two-tier (10 MB RAM + pre-scaled JPEG disk `cacheDir/feed-thumbs/`)
 * thumbnail cache for Essential Daily Reading & Feeds cards.
 *
 * Gracefully hides the thumbnail view when an article has no image or a host is offline,
 * keeping editorial typography uncluttered.
 */
internal object FeedThumbnailCache {
    private const val MAX_BYTES = 4 * 1024 * 1024
    private const val MAX_EDGE_PX = 420

    private val main = Handler(Looper.getMainLooper())
    private val pool = Executors.newFixedThreadPool(2) { r ->
        Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            r.run()
        }, "InkframeFeedThumb").apply { isDaemon = true }
    }
    private val memory = object : LruCache<String, Bitmap>(10 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount.coerceAtLeast(1)
    }
    private val failed = ConcurrentHashMap.newKeySet<String>()
    private val inFlight = ConcurrentHashMap<String, CopyOnWriteArrayList<WeakReference<ImageView>>>()

    fun bind(context: Context, imageUrl: String, target: ImageView, hideOnFailure: Boolean = true) {
        val url = imageUrl.trim()
        if (!url.startsWith("http://", true) && !url.startsWith("https://", true) || url in failed) {
            if (hideOnFailure) target.visibility = View.GONE
            return
        }
        target.visibility = View.VISIBLE
        if (target.tag == url && target.drawable != null) return
        target.tag = url

        memory.get(url)?.takeIf { !it.isRecycled }?.let { cached ->
            target.setImageBitmap(cached)
            return
        }
        target.setImageDrawable(null)

        val existing = inFlight[url]
        if (existing != null) {
            existing.add(WeakReference(target))
            return
        }
        val waiters = CopyOnWriteArrayList<WeakReference<ImageView>>().apply { add(WeakReference(target)) }
        if (inFlight.putIfAbsent(url, waiters) != null) {
            inFlight[url]?.add(WeakReference(target))
            return
        }

        val appCtx = context.applicationContext
        pool.execute {
            try {
                val dir = File(appCtx.cacheDir, "feed-thumbs").apply { mkdirs() }
                val disk = File(dir, hashKey(url) + ".jpg")
                val bmp = loadOrFetch(url, disk)
                val targets = inFlight.remove(url) ?: waiters
                if (bmp == null) {
                    failed.add(url)
                    if (hideOnFailure) {
                        main.post {
                            for (ref in targets) {
                                val iv = ref.get() ?: continue
                                if (iv.tag == url) iv.visibility = View.GONE
                            }
                        }
                    }
                    return@execute
                }
                memory.put(url, bmp)
                main.post {
                    if (bmp.isRecycled) return@post
                    for (ref in targets) {
                        val iv = ref.get() ?: continue
                        if (iv.tag == url) {
                            iv.visibility = View.VISIBLE
                            iv.setImageBitmap(bmp)
                        }
                    }
                }
            } finally {
                inFlight.remove(url)
            }
        }
    }

    private fun loadOrFetch(url: String, diskFile: File): Bitmap? {
        if (diskFile.isFile && diskFile.length() > 64) {
            runCatching {
                BitmapFactory.decodeFile(diskFile.absolutePath, BitmapFactory.Options().apply {
                    inPreferredConfig = Bitmap.Config.RGB_565
                })
            }.getOrNull()?.let { return it }
            runCatching { diskFile.delete() }
        }
        val bytes = fetchBytes(url) ?: return null
        val decoded = decodeSampled(bytes) ?: return null
        runCatching {
            FileOutputStream(diskFile).use { out ->
                decoded.compress(Bitmap.CompressFormat.JPEG, 82, out)
            }
        }
        return decoded
    }

    private fun fetchBytes(url: String): ByteArray? = runCatching {
        var current = url
        var redirects = 0
        while (redirects < 4) {
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                connectTimeout = 7_000
                readTimeout = 9_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "InkFrameFeeds/1.0 (+https://inkframe.dev)")
            }
            try {
                val code = conn.responseCode
                if (code in setOf(301, 302, 303, 307, 308)) {
                    val loc = conn.getHeaderField("Location").orEmpty().trim()
                    if (loc.isBlank()) return null
                    current = URL(URL(current), loc).toString()
                    redirects++
                    continue
                }
                if (code !in 200..299) return null
                return conn.inputStream.use { input ->
                    val out = ByteArrayOutputStream(24 * 1024)
                    val buf = ByteArray(16 * 1024)
                    var total = 0
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > MAX_BYTES) return null
                        out.write(buf, 0, n)
                    }
                    out.toByteArray()
                }
            } finally {
                conn.disconnect()
            }
        }
        null
    }.getOrNull()

    private fun decodeSampled(bytes: ByteArray): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val w = bounds.outWidth
        val h = bounds.outHeight
        if (w <= 0 || h <= 0) return null
        var sample = 1
        while (maxOf(w / sample, h / sample) > MAX_EDGE_PX) sample *= 2
        val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.RGB_565
        }) ?: return null
        val maxDim = maxOf(raw.width, raw.height)
        if (maxDim > MAX_EDGE_PX) {
            val scale = MAX_EDGE_PX.toFloat() / maxDim.toFloat()
            val scaled = Bitmap.createScaledBitmap(
                raw,
                (raw.width * scale).toInt().coerceAtLeast(1),
                (raw.height * scale).toInt().coerceAtLeast(1),
                true,
            )
            if (scaled !== raw) raw.recycle()
            scaled
        } else {
            raw
        }
    }.getOrNull()

    private fun hashKey(url: String): String {
        val d = MessageDigest.getInstance("SHA-256").digest(url.toByteArray(StandardCharsets.UTF_8))
        return d.take(12).joinToString("") { "%02x".format(it) }
    }
}
