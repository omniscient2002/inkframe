package dev.inkframe

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal data class AuthSession(
    val token: String,
    val csrf: String,
    val userId: Long,
    val name: String,
    val handle: String,
    val email: String,
    val bio: String = "",
    val role: String = "member",
    val totpEnabled: Boolean = false,
    val plan: String = "free",
    val planStatus: String = "active",
    val sessionId: String = "",
)

/**
 * Hardware-backed AndroidKeyStore (AES-256-GCM) encrypted session storage.
 * Keeps bearer tokens & CSRF tokens encrypted at rest — never plaintext SharedPreferences.
 */
internal class AuthSessionStore(context: Context) {
    private val prefs = context.getSharedPreferences("inkframe-auth-secure", Context.MODE_PRIVATE)

    private fun getOrCreateKey(create: Boolean): SecretKey? {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        if (!create) return null
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
            generateKey()
        }
    }

    fun load(): AuthSession? {
        val packed = prefs.getString(PREF_BLOB, null) ?: return null
        return runCatching {
            val key = getOrCreateKey(create = false) ?: return null
            val bytes = Base64.decode(packed, Base64.NO_WRAP)
            if (bytes.size < 13) return null
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
            val json = JSONObject(cipher.doFinal(bytes.copyOfRange(12, bytes.size)).decodeToString())
            val tok = json.optString("token")
            if (tok.isBlank()) return null
            AuthSession(
                token = tok,
                csrf = json.optString("csrf"),
                userId = json.optLong("userId", 0L),
                name = json.optString("name"),
                handle = json.optString("handle"),
                email = json.optString("email"),
                bio = json.optString("bio"),
                role = json.optString("role", "member"),
                totpEnabled = json.optBoolean("totpEnabled", false),
                plan = json.optString("plan", "free"),
                planStatus = json.optString("planStatus", "active"),
                sessionId = json.optString("sessionId"),
            )
        }.getOrNull()
    }

    fun save(session: AuthSession) {
        runCatching {
            val key = getOrCreateKey(create = true) ?: return
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val json = JSONObject()
                .put("token", session.token)
                .put("csrf", session.csrf)
                .put("userId", session.userId)
                .put("name", session.name)
                .put("handle", session.handle)
                .put("email", session.email)
                .put("bio", session.bio)
                .put("role", session.role)
                .put("totpEnabled", session.totpEnabled)
                .put("plan", session.plan)
                .put("planStatus", session.planStatus)
                .put("sessionId", session.sessionId)
            val payload = cipher.iv + cipher.doFinal(json.toString().encodeToByteArray())
            prefs.edit().putString(PREF_BLOB, Base64.encodeToString(payload, Base64.NO_WRAP)).commit()
        }
    }

    fun clear() {
        prefs.edit().remove(PREF_BLOB).commit()
    }

    private companion object {
        const val KEY_ALIAS = "inkframe-auth-session-v1"
        const val PREF_BLOB = "session_gcm_v1"
    }
}
