package com.everydayta.app

import android.content.Context
import android.util.Base64
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties

/** Credentials are encrypted independently from the application database. */
data class ProviderCredentials(
    val provider: SyncProvider,
    /** ODK App User URL is intentionally retained as one secret value. */
    val appUserUrl: String? = null,
    val username: String? = null,
    val password: String? = null
) {
    fun validate() {
        require(appUserUrl != null || (username != null && password != null)) {
            "Provider credentials are incomplete"
        }
        require((appUserUrl?.length ?: 0) <= 4096) { "Credential value is too large" }
        require((username?.length ?: 0) <= 512 && (password?.length ?: 0) <= 4096) {
            "Credential value is too large"
        }
    }
}

class CredentialVaultUnavailable(message: String, cause: Throwable? = null) : IllegalStateException(message, cause)

/**
 * Small Android Keystore-backed envelope store. SharedPreferences contains
 * only ciphertext; the database never receives credentials. The key is not
 * biometric-bound so background sync can work after device unlock.
 */
class SecureCredentialVault(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    fun put(connectionUuid: String, credentials: ProviderCredentials) {
        require(isUuid(connectionUuid)) { "Connection UUID is invalid" }
        credentials.validate()
        val plaintext = JSONObject().apply {
            put("provider", credentials.provider.name)
            putNullable("appUserUrl", credentials.appUserUrl)
            putNullable("username", credentials.username)
            putNullable("password", credentials.password)
        }.toString().toByteArray(StandardCharsets.UTF_8)
        val envelope = encrypt(plaintext)
        check(preferences.edit().putString(preferenceKey(connectionUuid), envelope).commit()) {
            "Credential envelope could not be persisted"
        }
    }

    fun get(connectionUuid: String): ProviderCredentials? {
        require(isUuid(connectionUuid)) { "Connection UUID is invalid" }
        val envelope = preferences.getString(preferenceKey(connectionUuid), null) ?: return null
        val parts = envelope.split(':', limit = 3)
        val (alias, noncePart, ciphertextPart) = when {
            // v1 envelopes were written without a version prefix. Keep them
            // readable so upgrading does not strand already-enrolled users.
            parts.size == 2 -> Triple(KEY_ALIAS_V1, parts[0], parts[1])
            parts.size == 3 && parts[0] == ENVELOPE_V2 -> {
                Triple(KEY_ALIAS_V2, parts[1], parts[2])
            }
            else -> {
                require(false) {
                    "Stored credential envelope is invalid"
                }
                error("Unreachable")
            }
        }
        val nonce = Base64.decode(noncePart, Base64.DEFAULT)
        val ciphertext = Base64.decode(ciphertextPart, Base64.DEFAULT)
        require(nonce.size == NONCE_BYTES && ciphertext.isNotEmpty()) { "Stored credential envelope is invalid" }
        val plaintext = try {
            cipher(Cipher.DECRYPT_MODE, nonce, alias).doFinal(ciphertext)
        } catch (error: CredentialVaultUnavailable) {
            throw error
        } catch (error: Exception) {
            throw CredentialVaultUnavailable(
                "Stored credentials could not be decrypted (${error.javaClass.simpleName})",
                error
            )
        }
        val json = JSONObject(String(plaintext, StandardCharsets.UTF_8))
        val credentials = ProviderCredentials(
            provider = SyncProvider.valueOf(json.getString("provider")),
            appUserUrl = json.optNullableString("appUserUrl"),
            username = json.optNullableString("username"),
            password = json.optNullableString("password")
        )
        credentials.validate()
        return credentials
    }

    fun remove(connectionUuid: String) {
        require(isUuid(connectionUuid)) { "Connection UUID is invalid" }
        check(preferences.edit().remove(preferenceKey(connectionUuid)).commit()) {
            "Credential envelope could not be removed"
        }
    }

    private fun encrypt(plaintext: ByteArray): String {
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            // Let Android Keystore generate the IV. This is more portable than
            // supplying an IV to the Keystore-backed cipher during encryption.
            cipher.init(Cipher.ENCRYPT_MODE, secretKey(KEY_ALIAS_V2))
            val nonce = cipher.iv
            require(nonce.size == NONCE_BYTES) { "Android Keystore returned an invalid nonce" }
            val encrypted = cipher.doFinal(plaintext)
            "$ENVELOPE_V2:${Base64.encodeToString(nonce, Base64.NO_WRAP)}:" +
                Base64.encodeToString(encrypted, Base64.NO_WRAP)
        } catch (error: CredentialVaultUnavailable) {
            throw error
        } catch (error: Exception) {
            throw CredentialVaultUnavailable(
                "Android Keystore encryption failed (${error.javaClass.simpleName})",
                error
            )
        }
    }

    private fun cipher(mode: Int, nonce: ByteArray, alias: String): Cipher {
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(mode, secretKey(alias), GCMParameterSpec(TAG_BITS, nonce))
            cipher
        } catch (error: CredentialVaultUnavailable) {
            throw error
        } catch (error: Exception) {
            throw CredentialVaultUnavailable(
                "Android Keystore decryption failed (${error.javaClass.simpleName})",
                error
            )
        }
    }

    private fun secretKey(alias: String): SecretKey {
        try {
            val store = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            val existing = store.getKey(alias, null)
            if (existing is SecretKey) return existing
            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            generator.init(KeyGenParameterSpec.Builder(
                alias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .setUserAuthenticationRequired(false)
                .build())
            return generator.generateKey()
        } catch (error: Exception) {
            throw CredentialVaultUnavailable(
                "Android Keystore key setup failed (${error.javaClass.simpleName})",
                error
            )
        }
    }

    private fun preferenceKey(connectionUuid: String): String = "connection_$connectionUuid"

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS_V1 = "com.everydayta.app.openrosa.credentials.v1"
        const val KEY_ALIAS_V2 = "com.everydayta.app.openrosa.credentials.v2"
        const val ENVELOPE_V2 = "v2"
        const val PREFERENCES = "openrosa_credentials_v1"
        const val NONCE_BYTES = 12
        const val TAG_BITS = 128
        fun isUuid(value: String): Boolean = runCatching { java.util.UUID.fromString(value) }.isSuccess
    }
}

private fun JSONObject.putNullable(name: String, value: String?) {
    if (value == null) put(name, JSONObject.NULL) else put(name, value)
}

private fun JSONObject.optNullableString(name: String): String? = if (isNull(name)) null else optString(name).takeIf { it.isNotEmpty() }
