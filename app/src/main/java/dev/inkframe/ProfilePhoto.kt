package dev.inkframe

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

internal object ProfilePhoto {
    fun file(context: Context) = File(context.filesDir, "profile-photo.jpg")

    fun save(context: Context, uri: Uri) {
        val source = ImageDecoder.createSource(context.contentResolver, uri)
        val decoded = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            val width = info.size.width
            val height = info.size.height
            require(width > 0 && height > 0 && width.toLong() * height <= 80_000_000L) {
                "Choose a smaller profile photo."
            }
            val scale = minOf(1.0, 480.0 / maxOf(width, height))
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetSize((width * scale).toInt().coerceAtLeast(1), (height * scale).toInt().coerceAtLeast(1))
        }
        val size = minOf(decoded.width, decoded.height)
        val crop = Bitmap.createBitmap(decoded, (decoded.width - size) / 2, (decoded.height - size) / 2, size, size)
        try {
            val temporary = File.createTempFile("inkframe-avatar-", ".jpg", context.filesDir)
            try {
                temporary.outputStream().use { check(crop.compress(Bitmap.CompressFormat.JPEG, 88, it)) }
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                Files.move(temporary.toPath(), file(context).toPath(),
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } finally {
                temporary.delete()
            }
        } finally {
            if (crop !== decoded) crop.recycle()
            decoded.recycle()
        }
    }
}
