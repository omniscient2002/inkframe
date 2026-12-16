package dev.inkframe

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.media.MediaMetadataRetriever
import java.io.File

internal object AudioFormats {
    private val extensions = setOf("mp3", "m4a", "m4b", "aac", "flac", "ogg", "opus", "wav", "mka", "webm", "3gp", "amr", "mid", "midi")

    fun accepts(extension: String) = extension.lowercase() in extensions

    fun isBookFile(name: String): Boolean {
        val extension = name.substringAfterLast('.', "").lowercase()
        return extension == AudioAlbum.EXTENSION || accepts(extension)
    }

    fun validate(file: File) { trackInfo(file) }

    data class TrackInfo(val duration: Int, val title: String?, val album: String?, val disc: Int, val track: Int)

    fun trackInfo(file: File): TrackInfo = useMetadata(file) { metadata ->
        val hasAudio = metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes"
        val hasVideo = metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes"
        val duration = metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        require(hasAudio && !hasVideo && duration in 1..Int.MAX_VALUE.toLong()) {
            "This file does not contain a supported audiobook track."
        }
        fun number(key: Int) = metadata.extractMetadata(key)?.substringBefore('/')?.trim()?.toIntOrNull()
        TrackInfo(duration.toInt(), metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE),
            metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM),
            number(MediaMetadataRetriever.METADATA_KEY_DISC_NUMBER)?.coerceAtLeast(1) ?: 1,
            number(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER) ?: 0)
    }

    fun shelfCover(file: File, maxEdge: Int = 320): Bitmap? {
        val track = if (file.extension == AudioAlbum.EXTENSION) AudioAlbum.coverTrack(file) else file
        return track?.let { cover(it, maxEdge) }
    }

    fun cover(file: File, maxEdge: Int = 320): Bitmap? = runCatching {
        useMetadata(file) { metadata ->
            val art = metadata.embeddedPicture ?: return@useMetadata null
            if (art.size > 4 * 1024 * 1024) return@useMetadata null
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(art, 0, art.size, options)
            val edge = maxOf(options.outWidth, options.outHeight)
            if (edge !in 1..16_384) return@useMetadata null
            options.inSampleSize = (edge / maxEdge).coerceAtLeast(1)
            options.inJustDecodeBounds = false
            BitmapFactory.decodeByteArray(art, 0, art.size, options)
        }
    }.getOrNull()

    fun placeholder(): Bitmap {
        val bitmap = Bitmap.createBitmap(240, 320, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(AudioStyle.surface)
        val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = AudioStyle.accent
            strokeWidth = 7f
            strokeCap = Paint.Cap.ROUND
        }
        listOf(30, 65, 105, 150, 105, 65, 30).forEachIndexed { i, height ->
            val x = 66f + i * 18f
            canvas.drawLine(x, 160f - height / 2, x, 160f + height / 2, pen)
        }
        return bitmap
    }

    fun timestamp(input: String): Int? {
        val fields = input.trim().split(':')
        if (fields.size !in 1..3 || fields.any { it.isEmpty() || it.any { digit -> digit !in '0'..'9' } }) return null
        val values = fields.map { it.toIntOrNull() ?: return null }
        if (values.drop(1).any { it >= 60 }) return null
        val seconds = values.fold(0L) { total, part -> total * 60 + part }
        return (seconds * 1000).takeIf { it <= Int.MAX_VALUE }?.toInt()
    }

    fun clock(ms: Int): String {
        val seconds = ms.coerceAtLeast(0) / 1000
        val minutes = seconds / 60
        return if (minutes >= 60) "%d:%02d:%02d".format(minutes / 60, minutes % 60, seconds % 60)
            else "%d:%02d".format(minutes, seconds % 60)
    }

    private fun <T> useMetadata(file: File, block: (MediaMetadataRetriever) -> T): T {
        val retriever = MediaMetadataRetriever()
        return try {
            file.inputStream().use { retriever.setDataSource(it.fd) }
            block(retriever)
        } finally {
            retriever.release()
        }
    }
}
