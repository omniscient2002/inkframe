package dev.inkframe

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal data class ShareConnection(val origin: String, val token: String)

internal class ShareConnectionStore(context: Context) {
    private val prefs = context.getSharedPreferences("shared-library", Context.MODE_PRIVATE)

    private fun key(create: Boolean): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY, null) as? SecretKey)?.let { return it }
        check(create) { "Reconnect to your shared library." }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(KEY, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build())
            generateKey()
        }
    }

    fun load(): ShareConnection? {
        val packed = prefs.getString("connection", null) ?: return null
        val bytes = Base64.decode(packed, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(create = false), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
        val data = JSONObject(cipher.doFinal(bytes.copyOfRange(12, bytes.size)).decodeToString())
        return ShareConnection(data.getString("origin"), data.getString("token"))
    }

    fun save(connection: ShareConnection) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(create = true))
        val data = JSONObject().put("origin", connection.origin).put("token", connection.token)
        val payload = cipher.iv + cipher.doFinal(data.toString().encodeToByteArray())
        check(prefs.edit().putString("connection", Base64.encodeToString(payload, Base64.NO_WRAP)).commit()) {
            "Couldn’t save the connection."
        }
    }

    fun clear() {
        check(prefs.edit().remove("connection").commit()) { "Couldn’t disconnect the library." }
    }

    private companion object { const val KEY = "inkframe-shared-library-v1" }
}

internal class SharedLibraryClient(address: String, private val token: String? = null) {
    val origin = validateOrigin(address)

    data class Item(val id: String, val name: String, val size: Long, val digest: String)
    data class Listing(val name: String, val role: String, val items: List<Item>, val next: String?)
    data class Member(val id: String, val alias: String, val role: String)

    data class PublicTitle(val id: String, val title: String, val creator: String, val description: String,
                           val license: String, val format: String, val size: Long)
    data class PublicPage(val titles: List<PublicTitle>, val next: String?)

    fun discover(query: String, before: String? = null): PublicPage {
        val result = request("GET", "/v1/public/discover?q=${encode(query)}" +
            (before?.let { "&before=${encode(it)}" } ?: ""))
        val entries = result.getJSONArray("publications")
        return PublicPage(List(entries.length()) { index ->
            val value = entries.getJSONObject(index)
            PublicTitle(value.getString("id"), value.getString("title"), value.getString("creator"),
                value.getString("description"), value.getString("license"), value.getString("format"),
                value.getLong("bytes"))
        }, result.optString("next").takeUnless { it.isBlank() || it == "null" })
    }

    fun publicDownloadAddress(id: String): URI {
        require(ITEM_ID.matches(id))
        return URI.create("$origin/v1/public/files/$id")
    }

    fun redeem(invite: String): String {
        require(TOKEN.matches(invite)) { "Enter the complete invitation code." }
        return request("POST", "/v1/redeem", JSONObject().put("invite", invite)).getString("token")
    }

    fun list(after: String? = null): Listing {
        val library = request("GET", "/v1/library")
        val files = request("GET", "/v1/files" + (after?.let { "?after=${encode(it)}" } ?: ""))
        val array = files.getJSONArray("files")
        return Listing(library.getString("name"), library.getString("role"), List(array.length()) { index ->
            val entry = array.getJSONObject(index)
            Item(entry.getString("id"), entry.getString("name"), entry.getLong("bytes"), entry.getString("sha256"))
        }, files.optString("next").takeUnless { it.isBlank() || it == "null" })
    }

    fun invite(alias: String, role: String): String =
        request("POST", "/v1/invitations", JSONObject().put("alias", alias).put("role", role)).getString("invite")

    fun members(): List<Member> {
        val array = request("GET", "/v1/members").getJSONArray("members")
        return List(array.length()) { index ->
            val member = array.getJSONObject(index)
            Member(member.getString("id"), member.getString("alias"), member.getString("role"))
        }
    }

    fun revoke(id: String) {
        request("POST", "/v1/revoke", JSONObject().put("id", id))
    }

    fun upload(name: String, source: File) {
        require(source.length() in 1..MAX_BYTES) { "Choose a file up to 512 MiB." }
        useConnection("POST", "/v1/files?name=${encode(name)}") { connection ->
            connection.doOutput = true
            connection.setFixedLengthStreamingMode(source.length())
            connection.setRequestProperty("Content-Type", "application/octet-stream")
            connection.outputStream.use { out -> source.inputStream().use { it.copyTo(out) } }
            checkResponse(connection)
        }
    }

    fun download(item: Item, destination: File, progress: (Long) -> Unit = {}) {
        require(ITEM_ID.matches(item.id) && item.size in 1..MAX_BYTES && HASH.matches(item.digest)) {
            "Invalid file information."
        }
        val existing = destination.length()
        val offset = existing.takeIf { it in 1 until item.size } ?: 0L
        val expectedTag = '"' + item.digest.lowercase(java.util.Locale.ROOT) + '"'
        if (existing != item.size) useConnection("GET", "/v1/files/${item.id}") { connection ->
            connection.setRequestProperty("Accept-Encoding", "identity")
            if (offset > 0) {
                connection.setRequestProperty("Range", "bytes=$offset-")
                connection.setRequestProperty("If-Range", expectedTag)
            }
            checkResponse(connection)
            val start = resumeOffset(connection.responseCode, connection.getHeaderField("Content-Range"),
                connection.getHeaderField("ETag"), expectedTag, offset, item.size)
            connection.inputStream.use { input ->
                java.io.FileOutputStream(destination, start > 0).use { output ->
                    var remaining = item.size - start
                    progress(start)
                    val buffer = ByteArray(64 * 1024)
                    while (remaining > 0) {
                        val read = input.read(buffer, 0, minOf(remaining, buffer.size.toLong()).toInt())
                        if (read < 0) throw IOException("The download ended early.")
                        output.write(buffer, 0, read)
                        remaining -= read
                        progress(item.size - remaining)
                    }
                    if (input.read() != -1) {
                        destination.delete()
                        throw IOException("The download has an unexpected size.")
                    }
                }
            }
        }
        val digest = MessageDigest.getInstance("SHA-256")
        destination.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            var read = input.read(buffer)
            while (read >= 0) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                digest.update(buffer, 0, read)
                read = input.read(buffer)
            }
        }
        val result = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
        if (!result.equals(item.digest, ignoreCase = true)) {
            destination.delete()
            throw IOException("The file failed its integrity check. Start the download again.")
        }
    }

    private fun request(method: String, path: String, body: JSONObject? = null): JSONObject =
        useConnection(method, path) { connection ->
            if (body != null) {
                val bytes = body.toString().encodeToByteArray()
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.setFixedLengthStreamingMode(bytes.size)
                connection.outputStream.use { it.write(bytes) }
            }
            checkResponse(connection)
            connection.inputStream.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var count = input.read(buffer)
                while (count != -1) {
                    if (output.size() + count > 1_048_576) throw IOException("The server response is too large.")
                    output.write(buffer, 0, count)
                    count = input.read(buffer)
                }
                JSONObject(output.toString("UTF-8"))
            }
        }

    private fun <T> useConnection(method: String, path: String, work: (HttpURLConnection) -> T): T {
        val conn = URI.create(origin + path).toURL().openConnection() as HttpURLConnection
        try {
            conn.requestMethod = method
            conn.instanceFollowRedirects = false
            conn.connectTimeout = 10_000
            conn.readTimeout = 20_000
            conn.useCaches = false
            if (token != null) {
                require(TOKEN.matches(token)) { "Enter the complete access code." }
                conn.setRequestProperty("Authorization", "Bearer $token")
            }
            return work(conn)
        } finally {
            conn.disconnect()
        }
    }

    private fun checkResponse(connection: HttpURLConnection) {
        val status = connection.responseCode
        if (status !in 200..299) throw IOException(when (status) {
            401, 403 -> "This code does not grant access."
            404 -> "This file or invitation is unavailable."
            413 -> "This file exceeds the shared library’s size limit."
            else -> "The shared library returned HTTP $status."
        })
    }

    companion object {
        const val MAX_BYTES = 512L * 1024 * 1024
        private val TOKEN = Regex("[A-Za-z0-9_-]{43}")
        private val ITEM_ID = Regex("[a-f0-9]{32}")
        private val HASH = Regex("[a-fA-F0-9]{64}")

        internal fun resumeOffset(status: Int, contentRange: String?, etag: String?, expectedTag: String,
                                  offset: Long, size: Long): Long {
            if (status == HttpURLConnection.HTTP_OK) return 0L
            if (status != HttpURLConnection.HTTP_PARTIAL || offset <= 0 || etag != expectedTag ||
                contentRange != "bytes $offset-${size - 1}/$size"
            ) throw IOException("The server returned an unexpected download range.")
            return offset
        }

        fun validateOrigin(address: String): String {
            val uri = runCatching { URI(address.trim()) }.getOrNull()
            require(uri != null && uri.scheme.equals("https", ignoreCase = true) && uri.host != null &&
                uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null &&
                uri.rawPath in listOf("", "/") && (uri.port == -1 || uri.port in 1..65535)) {
                "Enter an HTTPS server address without a folder path."
            }
            return URI("https", null, uri.host, uri.port, null, null, null).toASCIIString()
        }

        private fun encode(value: String) = URLEncoder.encode(value, "UTF-8")
    }
}
