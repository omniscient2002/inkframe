package dev.inkframe

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipFile
import kotlin.math.ceil

internal class Comic(private val file: File, val title: String) {
    private val kind = file.extension.lowercase()
    private val index = if (kind in setOf("cbz", "zip")) ZipFile(file).use { archive ->
        require(archive.size() <= 30_000) { "This archive contains too many entries." }
        val pages = archive.entries().asSequence()
            .filter { !it.isDirectory && acceptsPage(it.name) }
            .map { it.name }
            .toList()
            .also { names ->
                require(names.isNotEmpty()) { "No supported images were found." }
                require(names.size == names.toSet().size) { "This archive has duplicate page names." }
            }
            .sortedWith(pageOrder)
        pages to comicContents(archive, pages)
    } else emptyList<String>() to emptyList<ComicSection>()
    private val entries get() = index.first
    val contents get() = index.second

    val storageId get() = file.name
    val pageCount = when (kind) {
        "cbz", "zip" -> entries.size
        "pdf" -> withPdf { it.pageCount }.also { require(it > 0) { "This PDF has no pages." } }
        in formats -> 1
        else -> throw IOException("This comic format is unsupported.")
    }

    private fun <T> withPdf(block: (PdfRenderer) -> T): T {
        val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        val renderer = try {
            PdfRenderer(descriptor)
        } catch (failure: Exception) {
            descriptor.close()
            if (failure is SecurityException) throw IOException("This PDF requires a password or is protected.", failure)
            throw failure
        }
        return renderer.use(block)
    }

    fun <T> withWidePages(block: ((Int) -> Boolean) -> T): T {
        if (kind == "pdf") return withPdf { renderer ->
            block { page ->
                checkInterrupted()
                renderer.openPage(page).use { it.width > it.height }
            }
        }
        if (kind in formats) return block {
            checkInterrupted()
            file.inputStream().use(::wideImage)
        }
        return ZipFile(file).use { archive ->
            block { page ->
                checkInterrupted()
                val entry = archive.getEntry(entries[page]) ?: throw IOException("Page is missing.")
                require(entry.size in 1..MAX_PAGE_BYTES) { "This page exceeds the encoded image limit." }
                archive.getInputStream(entry).use(::wideImage)
            }
        }
    }

    private fun wideImage(stream: InputStream): Boolean {
        val dimensions = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeStream(stream, null, dimensions)
        return dimensions.outHeight > 0 && dimensions.outWidth > dimensions.outHeight
    }

    fun decode(page: Int, maxEdge: Int, software: Boolean = false): Bitmap =
        withPageDecoder(page) { decode -> decode(maxEdge, software) }

    /** Shares the encoded source (or open PDF page) between two output resolutions. */
    fun <T> decodeWithAnalysis(
        page: Int, displayEdge: Int, analysisEdge: Int, analyze: (Bitmap) -> T,
    ): Pair<Bitmap, T> = withPageDecoder(page) { decode ->
        val raster = decode(analysisEdge, true)
        val result = try {
            analyze(raster)
        } finally {
            raster.recycle()
        }
        decode(displayEdge, false) to result
    }

    private fun <T> withPageDecoder(page: Int, block: ((Int, Boolean) -> Bitmap) -> T): T {
        checkInterrupted()
        if (kind == "pdf") return withPdf { renderer ->
            renderer.openPage(page).use { source ->
                block { maxEdge, _ ->
                    checkInterrupted()
                    val scale = maxEdge.toFloat() / maxOf(source.width, source.height)
                    Bitmap.createBitmap((source.width * scale).toInt().coerceAtLeast(1),
                        (source.height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888).also { target ->
                        target.eraseColor(Color.WHITE)
                        val matrix = android.graphics.Matrix().apply { setScale(scale, scale) }
                        source.render(target, null, matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    }
                }
            }
        }
        val source = imageSource(page)
        return block { maxEdge, software ->
            checkInterrupted()
            decodeImage(source, maxEdge, software)
        }
    }

    private fun imageSource(page: Int): ImageDecoder.Source {
        if (kind in formats) {
            require(file.length() in 1..MAX_PAGE_BYTES) { "This image exceeds the encoded image limit." }
            return ImageDecoder.createSource(file)
        }
        val bytes = ZipFile(file).use { archive ->
            val entry = archive.getEntry(entries[page]) ?: throw IOException("Page is missing.")
            require(entry.size in 1..MAX_PAGE_BYTES) { "This page exceeds the encoded image limit." }
            archive.getInputStream(entry).use { stream ->
                val data = ByteArray(entry.size.toInt())
                var offset = 0
                while (offset < data.size) {
                    checkInterrupted()
                    val count = stream.read(data, offset, data.size - offset)
                    if (count < 0) throw IOException("Page is truncated.")
                    offset += count
                }
                if (stream.read() != -1) throw IOException("Page size does not match its archive entry.")
                data
            }
        }
        return ImageDecoder.createSource(java.nio.ByteBuffer.wrap(bytes))
    }

    private fun decodeImage(source: ImageDecoder.Source, maxEdge: Int, software: Boolean): Bitmap =
        ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            val width = info.size.width
            val height = info.size.height
            require(width > 0 && height > 0 && width.toLong() * height <= 160_000_000L) {
                "This page exceeds the image dimensions limit."
            }
            decoder.setAllocator(if (software) ImageDecoder.ALLOCATOR_SOFTWARE else ImageDecoder.ALLOCATOR_HARDWARE)
            decoder.setTargetSampleSize(ceil(maxOf(width, height).toDouble() / maxEdge).toInt().coerceAtLeast(1))
        }

    companion object {
        internal const val MAX_PAGE_BYTES = 32L * 1024 * 1024
        internal const val MAX_COMIC_BYTES = 1024L * 1024 * 1024
        private val formats = setOf("jpeg", "jpg", "png", "webp")
        fun acceptsPage(path: String): Boolean =
            path.substringAfterLast('.', "").lowercase() in formats &&
                path.split('/').none { it.startsWith('.') || it == "__MACOSX" }

        private val chunks = Regex("[0-9]+|[^0-9]+")
        internal val pageOrder = Comparator<String> { left, right ->
            val lhs = chunks.findAll(left.lowercase()).map { it.value }.toList()
            val rhs = chunks.findAll(right.lowercase()).map { it.value }.toList()
            for ((a, b) in lhs.zip(rhs)) {
                val comparison = if (a.first() in '0'..'9' && b.first() in '0'..'9') {
                    val x = a.trimStart('0')
                    val y = b.trimStart('0')
                    x.length.compareTo(y.length).takeIf { it != 0 } ?: x.compareTo(y)
                } else a.compareTo(b)
                if (comparison != 0) return@Comparator comparison
            }
            lhs.size.compareTo(rhs.size).takeIf { it != 0 } ?: left.compareTo(right)
        }

        fun stage(input: InputStream, destination: File) {
            destination.outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    checkInterrupted()
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= MAX_COMIC_BYTES) { "This file exceeds the 1 GiB import limit." }
                    output.write(buffer, 0, count)
                }
            }
        }

        private fun checkInterrupted() {
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
        }
    }
}
