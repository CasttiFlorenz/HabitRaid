package com.habitraid.app.data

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

data class StoredSession(val session: AuthSession, val pendingRefreshId: String? = null)

interface SessionStore {
    fun read(): StoredSession?
    fun write(value: StoredSession)
    fun clear()
}

object EmptySessionStore : SessionStore {
    override fun read(): StoredSession? = null
    override fun write(value: StoredSession) = Unit
    override fun clear() = Unit
}

class KeystoreSessionStore(context: Context) : SessionStore {
    private val preferences = context.getSharedPreferences("device_session", Context.MODE_PRIVATE)
    private val alias = "habitraid.device_session.v1"

    override fun read(): StoredSession? {
        val encoded = preferences.getString("ciphertext", null) ?: return null
        return try {
            val bytes = Base64.decode(encoded, Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
            val json = JSONObject(String(cipher.doFinal(bytes, 12, bytes.size - 12), Charsets.UTF_8))
            val session = AuthSession(
                json.getString("email"), json.getString("accessToken"), json.getString("refreshToken"),
                json.getLong("accessExpiresAtMillis"), json.getLong("sessionExpiresAtMillis")
            )
            StoredSession(session, json.optString("pendingRefreshId").takeIf { it.isNotEmpty() })
        } catch (_: Exception) {
            clear()
            null
        }
    }

    override fun write(value: StoredSession) {
        val session = value.session
        val json = JSONObject()
            .put("email", session.email)
            .put("accessToken", session.accessToken)
            .put("refreshToken", session.refreshToken)
            .put("accessExpiresAtMillis", session.accessExpiresAtMillis)
            .put("sessionExpiresAtMillis", session.sessionExpiresAtMillis)
            .put("pendingRefreshId", value.pendingRefreshId ?: "")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val ciphertext = cipher.doFinal(json.toString().toByteArray(Charsets.UTF_8))
        val bytes = cipher.iv + ciphertext
        check(preferences.edit().putString("ciphertext", Base64.encodeToString(bytes, Base64.NO_WRAP)).commit())
    }

    override fun clear() {
        val removed = runCatching { preferences.edit().remove("ciphertext").commit() }
        if (removed.getOrNull() != true) {
            // A failed disk write can leave old ciphertext after process restart.
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            store.deleteEntry(alias)
            check(!store.containsAlias(alias))
            error("Session storage cleanup failed")
        }
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build())
        return generator.generateKey()
    }
}
