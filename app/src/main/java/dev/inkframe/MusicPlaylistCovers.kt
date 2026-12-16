package dev.inkframe

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import java.io.File
import java.util.UUID

internal object MusicPlaylistCovers {
    private val fileName = Regex("[0-9a-f-]{36}\\.jpg")

    private fun folder(context: Context) = File(context.filesDir, "playlist-covers")

    fun get(context: Context, name: String?): File? =
        name?.takeIf(fileName::matches)?.let { File(folder(context), it) }?.takeIf(File::isFile)

    fun save(context: Context, source: Uri): File {
        val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, source)) { decoder, info, _ ->
            val width = info.size.width
            val height = info.size.height
            require(width > 0 && height > 0 && width.toLong() * height <= 80_000_000)
            val scale = minOf(1.0, 640.0 / maxOf(width, height))
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetSize((width * scale).toInt().coerceAtLeast(1), (height * scale).toInt().coerceAtLeast(1))
        }
        val directory = folder(context)
        check(directory.isDirectory || directory.mkdirs())
        val file = File(directory, "${UUID.randomUUID()}.jpg")
        try {
            file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it)) }
            return file
        } catch (failure: Exception) {
            file.delete()
            throw failure
        } finally {
            bitmap.recycle()
        }
    }
}
