package dev.inkframe

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import java.io.File
import java.net.HttpURLConnection
import java.net.URI

internal const val MUSIC_DOWNLOAD_PREFIX = "download:"

internal object MusicDownloads {
    private const val maxBytes = 100L * 1024 * 1024
    private val filename = Regex("[a-zA-Z0-9_-]+\\.audio")

    fun file(context: Context, prefs: SharedPreferences, id: String): File? {
        val name = prefs.getString(MUSIC_DOWNLOAD_PREFIX + id, null) ?: return null
        if (!filename.matches(name)) return null
        return File(directory(context), name).takeIf(File::isFile)
    }

    fun directory(context: Context): File = File(context.filesDir, "offline-music")

    fun fetch(source: String, target: File) {
        var uri = URI(source)
        repeat(6) {
            val connection = uri.toURL().openConnection() as HttpURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = 12_000
                connection.readTimeout = 15_000
                val status = connection.responseCode
                if (status in setOf(301, 302, 303, 307, 308)) {
                    val location = connection.getHeaderField("Location") ?: error("The stream redirect is incomplete.")
                    val redirect = parseMusicStreamUrl(uri.resolve(location).toString())
                        ?: error("The stream redirect must use HTTPS.")
                    uri = URI(redirect)
                    return@repeat
                }
                require(status == HttpURLConnection.HTTP_OK) { "The server couldn’t download this track (HTTP $status)." }
                val size = connection.getHeaderField("Content-Length")?.toLongOrNull() ?: -1
                require(size <= maxBytes) { "This track exceeds the 100 MB download limit." }
                val downloaded = connection.inputStream.use { input ->
                    target.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var total = 0L
                        while (true) {
                            val count = input.read(buffer)
                            if (count == -1) break
                            total += count
                            require(total <= maxBytes) { "This track exceeds the 100 MB download limit." }
                            output.write(buffer, 0, count)
                        }
                        total
                    }
                }
                require(downloaded > 0 && (size < 0 || downloaded == size)) { "The track download was incomplete." }
                return
            } finally {
                connection.disconnect()
            }
        }
        error("The stream redirected too many times.")
    }
}

internal fun musicPlaybackSource(context: Context, prefs: SharedPreferences, id: String): Uri =
    MusicDownloads.file(context, prefs, id)?.let(Uri::fromFile) ?: musicSource(prefs, id)
