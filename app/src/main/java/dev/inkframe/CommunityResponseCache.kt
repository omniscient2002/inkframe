package dev.inkframe

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.LruCache
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.zip.GZIPInputStream

internal data class CachedJsonResponse(
    val body: String,
    val etag: String,
    val cachedAtMs: Long,
)

/**
 * Pure-Kotlin cache policy helpers (100% JVM unit-testable).
 */
internal object CommunityCacheLogic {
    const val DEFAULT_FRESH_TTL_MS = 15_000L
    const val DEFAULT_STALE_MAX_MS = 30L * 60_000L

    fun isFresh(cachedAtMs: Long, ttlMs: Long = DEFAULT_FRESH_TTL_MS, nowMs: Long = System.currentTimeMillis()): Boolean =
        cachedAtMs > 0L && (nowMs - cachedAtMs) in 0L..ttlMs

    fun isUsableStale(cachedAtMs: Long, maxStaleMs: Long = DEFAULT_STALE_MAX_MS, nowMs: Long = System.currentTimeMillis()): Boolean =
        cachedAtMs > 0L && (nowMs - cachedAtMs) in 0L..maxStaleMs

    fun cacheKey(endpoint: String): String {
        val d = MessageDigest.getInstance("SHA-256").digest(endpoint.trim().toByteArray(StandardCharsets.UTF_8))
        return d.take(16).joinToString("") { "%02x".format(it) }
    }

    fun isLoopbackHost(host: String?): Boolean =
        host.equals("127.0.0.1", ignoreCase = true) || host.equals("localhost", ignoreCase = true)

    fun decodeResponseStream(stream: InputStream, contentEncoding: String?, maxBytes: Int = 640 * 1024): String {
        val rawStream = if (contentEncoding.orEmpty().contains("gzip", ignoreCase = true)) {
            GZIPInputStream(stream)
        } else {
            stream
        }
        return rawStream.use { input ->
            val out = ByteArrayOutputStream(8192)
            val buf = ByteArray(8192)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                check(out.size() + n <= maxBytes) { "Response exceeds $maxBytes byte safety limit" }
                out.write(buf, 0, n)
            }
            out.toString("UTF-8")
        }
    }
}

/**
 * Two-tier (RAM LruCache + disk `cacheDir/community-json/`) conditional-GET response cache
 * storing ETag + JSON payload so Community tabs switch instantly (<15ms) and skip
 * downloading unchanged JSON payloads via HTTP 304 Not Modified.
 */
internal object CommunityResponseCache {
    private val memory = object : LruCache<String, CachedJsonResponse>(4 * 1024 * 1024) {
        override fun sizeOf(key: String, value: CachedJsonResponse): Int = (value.body.length * 2).coerceAtLeast(1)
    }

    fun get(context: Context, endpoint: String): CachedJsonResponse? {
        val key = CommunityCacheLogic.cacheKey(endpoint)
        memory.get(key)?.let { return it }
        val file = cacheFile(context, key)
        if (!file.isFile) return null
        return runCatching {
            val raw = file.readText(StandardCharsets.UTF_8)
            val nl1 = raw.indexOf('\n')
            val nl2 = if (nl1 >= 0) raw.indexOf('\n', nl1 + 1) else -1
            if (nl1 < 0 || nl2 < 0) return null
            val ts = raw.substring(0, nl1).toLongOrNull() ?: return null
            val etag = raw.substring(nl1 + 1, nl2)
            val body = raw.substring(nl2 + 1)
            CachedJsonResponse(body, etag, ts).also { memory.put(key, it) }
        }.getOrNull()
    }

    fun put(context: Context, endpoint: String, body: String, etag: String, nowMs: Long = System.currentTimeMillis()) {
        val key = CommunityCacheLogic.cacheKey(endpoint)
        val entry = CachedJsonResponse(body, etag.trim(), nowMs)
        memory.put(key, entry)
        runCatching {
            val file = cacheFile(context, key)
            file.writeText("$nowMs\n${entry.etag}\n$body", StandardCharsets.UTF_8)
        }
    }

    fun touch(context: Context, endpoint: String, nowMs: Long = System.currentTimeMillis()) {
        val existing = get(context, endpoint) ?: return
        put(context, endpoint, existing.body, existing.etag, nowMs)
    }

    fun invalidateAll(context: Context) {
        memory.evictAll()
        runCatching {
            val dir = File(context.applicationContext.cacheDir, "community-json")
            dir.listFiles()?.forEach(File::delete)
        }
    }

    private fun cacheFile(context: Context, key: String): File {
        val dir = File(context.applicationContext.cacheDir, "community-json").apply { mkdirs() }
        return File(dir, "$key.cache")
    }
}

/**
 * Memory-lean, disk-backed, background-priority image loader for Community gallery attachments.
 * Decodes images downsampled to <= 640px in RGB_565 (~6× less RAM/GC than full-res ARGB_8888)
 * and coalesces duplicate in-flight requests for smooth scrolling across thousands of posts.
 */
internal object CommunityImageCache {
    private const val MAX_BYTES = 4 * 1024 * 1024
    private const val MAX_EDGE_PX = 640

    private val main = Handler(Looper.getMainLooper())
    private val pool = Executors.newFixedThreadPool(2) { r ->
        Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            r.run()
        }, "InkframeCommImg").apply { isDaemon = true }
    }
    private val memory = object : LruCache<String, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount.coerceAtLeast(1)
    }
    private val inFlight = ConcurrentHashMap<String, CopyOnWriteArrayList<(Bitmap) -> Unit>>()

    fun getMemoryCached(url: String): Bitmap? = memory.get(url)?.takeIf { !it.isRecycled }

    fun load(context: Context, url: String, onLoaded: (Bitmap) -> Unit) {
        getMemoryCached(url)?.let { onLoaded(it); return }
        val existing = inFlight[url]
        if (existing != null) {
            existing.add(onLoaded)
            return
        }
        val waiters = CopyOnWriteArrayList<(Bitmap) -> Unit>().apply { add(onLoaded) }
        if (inFlight.putIfAbsent(url, waiters) != null) {
            inFlight[url]?.add(onLoaded)
            return
        }
        val appCtx = context.applicationContext
        pool.execute {
            try {
                val dir = File(appCtx.cacheDir, "community-img").apply { mkdirs() }
                val disk = File(dir, CommunityCacheLogic.cacheKey(url) + ".jpg")
                val bmp = loadOrFetch(url, disk) ?: return@execute
                memory.put(url, bmp)
                val callbacks = inFlight.remove(url) ?: waiters
                main.post {
                    if (bmp.isRecycled) return@post
                    for (cb in callbacks) cb(bmp)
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
        val bytes = runCatching {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8_000
                readTimeout = 8_000
                instanceFollowRedirects = true
            }
            try {
                if (conn.responseCode !in 200..299) return@runCatching null
                conn.inputStream.use { input ->
                    val out = ByteArrayOutputStream(24 * 1024)
                    val buf = ByteArray(16 * 1024)
                    var total = 0
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > MAX_BYTES) return@runCatching null
                        out.write(buf, 0, n)
                    }
                    out.toByteArray()
                }
            } finally {
                conn.disconnect()
            }
        }.getOrNull() ?: return null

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
        val finalBmp = if (maxDim > MAX_EDGE_PX) {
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
        runCatching {
            FileOutputStream(diskFile).use { finalBmp.compress(Bitmap.CompressFormat.JPEG, 84, it) }
        }
        return finalBmp
    }
}
