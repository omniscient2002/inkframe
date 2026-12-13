package dev.inkframe

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.webkit.CookieManager
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.util.concurrent.Executors

internal class CommunityAttachmentSaver(private val activity: Activity) {
    private val attachmentWorker = Executors.newSingleThreadExecutor()
    private var pendingAttachment: Pair<Long, Long>? = null
    private var savingAttachment = false

    fun restore(state: Bundle?) {
        val postId = state?.getLong("attachmentPost") ?: 0L
        val fileId = state?.getLong("attachmentFile") ?: 0L
        if (postId > 0 && fileId > 0) pendingAttachment = postId to fileId
    }

    fun save(outState: Bundle) {
        pendingAttachment?.let { (postId, fileId) ->
            outState.putLong("attachmentPost", postId)
            outState.putLong("attachmentFile", fileId)
        }
    }

    fun close() {
        attachmentWorker.shutdownNow()
    }

    fun chooseDestination(postId: Long, fileId: Long, name: String) {
        if (pendingAttachment != null || savingAttachment) return
        pendingAttachment = postId to fileId
        try {
            @Suppress("DEPRECATION")
            activity.startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "application/octet-stream"
                val safeName = name.map { if (it == '/' || it == '\\' || it.isISOControl()) '_' else it }
                    .joinToString("").take(180)
                putExtra(Intent.EXTRA_TITLE, safeName)
            }, REQUEST_CODE)
        } catch (_: ActivityNotFoundException) {
            pendingAttachment = null
            activity.inkNotice("No app can choose where to save this file.", DialogPalette.Home)
        }
    }

    fun onResult(resultCode: Int, data: Intent?) {
        val (postId, fileId) = pendingAttachment.also { pendingAttachment = null } ?: return
        val destination = data?.data?.takeIf { it.scheme == "content" && resultCode == Activity.RESULT_OK } ?: return
        val origin = activity.connectedCommunity() ?: return
        val endpoint = CommunityLinks.attachment(origin, postId, fileId)
        val cookies = CookieManager.getInstance().getCookie(endpoint.toASCIIString()).orEmpty()
        savingAttachment = true
        attachmentWorker.submit {
            val result = runCatching { downloadAttachment(endpoint, cookies, destination) }
            if (result.isFailure) runCatching { DocumentsContract.deleteDocument(activity.contentResolver, destination) }
            activity.runOnUiThread {
                savingAttachment = false
                if (!activity.isFinishing && !activity.isDestroyed) {
                    val message = if (result.isSuccess) "Attachment saved." else "Couldn’t save this attachment."
                    activity.inkNotice(message, DialogPalette.Home)
                }
            }
        }
    }

    private fun downloadAttachment(endpoint: URI, cookies: String, destination: Uri) {
        require(cookies.isNotBlank())
        val temporary = File.createTempFile("community-attachment-", ".part", activity.cacheDir)
        try {
            val connection = endpoint.toURL().openConnection() as HttpURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.useCaches = false
                connection.connectTimeout = 8_000
                connection.readTimeout = 15_000
                connection.setRequestProperty("Cookie", cookies)
                check(connection.responseCode == 200)
                check(connection.contentType?.substringBefore(';') == "application/octet-stream")
                check(connection.contentLengthLong <= MAX_ATTACHMENT_BYTES)
                connection.inputStream.use { source ->
                    temporary.outputStream().use { target ->
                        val buffer = ByteArray(32 * 1024)
                        var total = 0L
                        while (true) {
                            check(!Thread.currentThread().isInterrupted)
                            val count = source.read(buffer)
                            if (count == -1) break
                            total += count
                            check(total <= MAX_ATTACHMENT_BYTES)
                            target.write(buffer, 0, count)
                        }
                        check(connection.contentLengthLong < 0 || total == connection.contentLengthLong)
                    }
                }
            } finally {
                connection.disconnect()
            }
            check(!Thread.currentThread().isInterrupted)
            temporary.inputStream().use { source ->
                checkNotNull(activity.contentResolver.openOutputStream(destination, "wt")).use { source.copyTo(it) }
            }
        } finally {
            temporary.delete()
        }
    }

    companion object {
        const val REQUEST_CODE = 407
        private const val MAX_ATTACHMENT_BYTES = 100L * 1024 * 1024
    }
}
