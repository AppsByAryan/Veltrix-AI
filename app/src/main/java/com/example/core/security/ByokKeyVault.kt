package com.example.core.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.core.diagnostics.VeltrixDiagnostics
import com.example.domain.model.AiProvider
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.byokEncryptedKeyStore: DataStore<Preferences> by preferencesDataStore(
    name = "veltrix_byok_encrypted_vault"
)

/**
 * Encryption engine abstraction for BYOK API keys.
 *
 * Production uses [AndroidKeystoreAesGcmCipher] backed by hardware/OS-protected Android Keystore
 * (`AES/GCM/NoPadding`, 256-bit key, random 12-byte IV, 128-bit authentication tag).
 * Unit/Robolectric tests can inject [JvmAesGcmCipher] (still genuine AES-256-GCM — never plaintext!).
 */
interface ByokKeyCipher {
    fun encrypt(plaintext: String): String
    fun decrypt(encodedCiphertext: String): String
}

class AndroidKeystoreAesGcmCipher(
    private val keyAlias: String = DEFAULT_KEY_ALIAS
) : ByokKeyCipher {

    override fun encrypt(plaintext: String): String {
        val secretKey = getOrCreateKeystoreSecretKey()
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plaintext.toByteArray(StandardCharsets.UTF_8))
        return "$ENVELOPE_PREFIX${encodeBase64Url(iv)}:${encodeBase64Url(ciphertext)}"
    }

    override fun decrypt(encodedCiphertext: String): String {
        require(encodedCiphertext.startsWith(ENVELOPE_PREFIX)) {
            "Encrypted key payload has an invalid format."
        }
        val body = encodedCiphertext.removePrefix(ENVELOPE_PREFIX)
        val parts = body.split(':')
        require(parts.size == 2) { "Encrypted key envelope is malformed." }
        val iv = decodeBase64Url(parts[0])
        val ciphertext = decodeBase64Url(parts[1])
        val secretKey = getOrCreateKeystoreSecretKey()
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
        val plaintextBytes = cipher.doFinal(ciphertext)
        return String(plaintextBytes, StandardCharsets.UTF_8)
    }

    private fun getOrCreateKeystoreSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE_PROVIDER).apply { load(null) }
        val existing = keyStore.getKey(keyAlias, null) as? SecretKey
        if (existing != null) return existing

        val keyGenerator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            ANDROID_KEYSTORE_PROVIDER
        )
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(AES_KEY_BITS)
            .setRandomizedEncryptionRequired(true)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    companion object {
        const val DEFAULT_KEY_ALIAS = "veltrix_byok_aes_gcm_master_v1"
        private const val ANDROID_KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
        private const val AES_KEY_BITS = 256
        private const val GCM_TAG_BITS = 128
        internal const val ENVELOPE_PREFIX = "v1:"
    }
}

/**
 * Pure JVM AES-256-GCM cipher used strictly when AndroidKeyStore is unavailable in JVM/Robolectric
 * test runners. Still performs authentic AES-256-GCM encryption with random 12-byte IVs.
 */
class JvmAesGcmCipher(
    private val secretKey: SecretKey = generateEphemeralAesKey()
) : ByokKeyCipher {
    private val secureRandom = SecureRandom()

    override fun encrypt(plaintext: String): String {
        val iv = ByteArray(12).also { secureRandom.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey, GCMParameterSpec(128, iv))
        val ciphertext = cipher.doFinal(plaintext.toByteArray(StandardCharsets.UTF_8))
        return "${AndroidKeystoreAesGcmCipher.ENVELOPE_PREFIX}${encodeBase64Url(iv)}:${encodeBase64Url(ciphertext)}"
    }

    override fun decrypt(encodedCiphertext: String): String {
        require(encodedCiphertext.startsWith(AndroidKeystoreAesGcmCipher.ENVELOPE_PREFIX)) {
            "Encrypted key payload has an invalid format."
        }
        val parts = encodedCiphertext.removePrefix(AndroidKeystoreAesGcmCipher.ENVELOPE_PREFIX).split(':')
        require(parts.size == 2) { "Encrypted key envelope is malformed." }
        val iv = decodeBase64Url(parts[0])
        val ciphertext = decodeBase64Url(parts[1])
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(128, iv))
        return String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8)
    }

    companion object {
        fun generateEphemeralAesKey(): SecretKey =
            KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    }
}

/**
 * Contract for secure, per-UID encrypted storage of user BYOK API keys.
 *
 * Security invariants:
 * - Keys are NEVER stored in plaintext on disk or in Supabase.
 * - Keys are scoped by `(userUid, provider.id)` so account switching never leaks keys.
 * - UI only ever receives masked hints (`sk-••••1234`), never full keys in state summaries.
 */
interface ByokKeyVault {
    fun observeConfiguredKeys(uid: String): Flow<Map<AiProvider, String>>
    suspend fun saveApiKey(uid: String, provider: AiProvider, rawApiKey: String)
    suspend fun getApiKey(uid: String, provider: AiProvider): String?
    suspend fun hasApiKey(uid: String, provider: AiProvider): Boolean
    suspend fun getMaskedHint(uid: String, provider: AiProvider): String?
    suspend fun deleteApiKey(uid: String, provider: AiProvider)
    suspend fun deleteAllKeysForUser(uid: String)

    companion object {
        fun maskKeyForDisplay(rawKey: String): String {
            val trimmed = rawKey.trim()
            if (trimmed.length <= 8) return "••••••••"
            val prefix = trimmed.take(4)
            val suffix = trimmed.takeLast(4)
            return "$prefix••••$suffix"
        }
    }
}

class EncryptedByokKeyVault(
    private val context: Context,
    private val cipher: ByokKeyCipher = AndroidKeystoreAesGcmCipher()
) : ByokKeyVault {

    override fun observeConfiguredKeys(uid: String): Flow<Map<AiProvider, String>> =
        context.byokEncryptedKeyStore.data.map { prefs ->
            buildMap {
                for (provider in AiProvider.entries) {
                    val hint = prefs[hintKey(uid, provider)]
                    val hasCiphertext = !prefs[ciphertextKey(uid, provider)].isNullOrBlank()
                    if (hasCiphertext && !hint.isNullOrBlank()) {
                        put(provider, hint)
                    }
                }
            }
        }

    override suspend fun saveApiKey(uid: String, provider: AiProvider, rawApiKey: String) {
        val cleaned = rawApiKey.trim()
        require(uid.isNotBlank()) { "Authenticated user ID is required to store an API key." }
        require(cleaned.length >= 10) { "API key format appears too short." }
        require(!cleaned.any { it.isWhitespace() }) { "API key cannot contain whitespace." }

        val encrypted = cipher.encrypt(cleaned)
        val maskedHint = ByokKeyVault.maskKeyForDisplay(cleaned)

        context.byokEncryptedKeyStore.edit { prefs ->
            prefs[ciphertextKey(uid, provider)] = encrypted
            prefs[hintKey(uid, provider)] = maskedHint
        }
        VeltrixDiagnostics.logAuth(
            event = "byok_key_saved_encrypted",
            uid = uid,
            details = "provider=${provider.id}"
        )
    }

    override suspend fun getApiKey(uid: String, provider: AiProvider): String? {
        if (uid.isBlank()) return null
        val prefs = context.byokEncryptedKeyStore.data.first()
        val encrypted = prefs[ciphertextKey(uid, provider)] ?: return null
        return runCatching { cipher.decrypt(encrypted) }
            .onFailure { err ->
                VeltrixDiagnostics.logAuth(
                    event = "byok_key_decrypt_failed",
                    uid = uid,
                    details = "provider=${provider.id} type=${err.javaClass.simpleName}",
                    isError = true
                )
            }
            .getOrNull()
    }

    override suspend fun hasApiKey(uid: String, provider: AiProvider): Boolean {
        if (uid.isBlank()) return false
        val prefs = context.byokEncryptedKeyStore.data.first()
        return !prefs[ciphertextKey(uid, provider)].isNullOrBlank()
    }

    override suspend fun getMaskedHint(uid: String, provider: AiProvider): String? {
        if (uid.isBlank()) return null
        val prefs = context.byokEncryptedKeyStore.data.first()
        return prefs[hintKey(uid, provider)]
    }

    override suspend fun deleteApiKey(uid: String, provider: AiProvider) {
        if (uid.isBlank()) return
        context.byokEncryptedKeyStore.edit { prefs ->
            prefs.remove(ciphertextKey(uid, provider))
            prefs.remove(hintKey(uid, provider))
        }
        VeltrixDiagnostics.logAuth(
            event = "byok_key_deleted",
            uid = uid,
            details = "provider=${provider.id}"
        )
    }

    override suspend fun deleteAllKeysForUser(uid: String) {
        if (uid.isBlank()) return
        context.byokEncryptedKeyStore.edit { prefs ->
            for (provider in AiProvider.entries) {
                prefs.remove(ciphertextKey(uid, provider))
                prefs.remove(hintKey(uid, provider))
            }
        }
        VeltrixDiagnostics.logAuth(
            event = "byok_all_keys_deleted",
            uid = uid
        )
    }

    internal suspend fun readRawStoredCiphertextForTest(uid: String, provider: AiProvider): String? {
        val prefs = context.byokEncryptedKeyStore.data.first()
        return prefs[ciphertextKey(uid, provider)]
    }

    private fun ciphertextKey(uid: String, provider: AiProvider) =
        stringPreferencesKey("enc_key_${uid}_${provider.id}")

    private fun hintKey(uid: String, provider: AiProvider) =
        stringPreferencesKey("hint_${uid}_${provider.id}")
}

private val B64_ALPHABET =
    "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_".toCharArray()
private val B64_REVERSE = IntArray(128) { -1 }.apply {
    B64_ALPHABET.forEachIndexed { idx, ch -> this[ch.code] = idx }
}

private fun encodeBase64Url(bytes: ByteArray): String {
    if (bytes.isEmpty()) return ""
    val out = StringBuilder((bytes.size * 4 + 2) / 3)
    var i = 0
    while (i < bytes.size) {
        val b0 = bytes[i].toInt() and 0xFF
        val hasB1 = i + 1 < bytes.size
        val hasB2 = i + 2 < bytes.size
        val b1 = if (hasB1) bytes[i + 1].toInt() and 0xFF else 0
        val b2 = if (hasB2) bytes[i + 2].toInt() and 0xFF else 0
        val triple = (b0 shl 16) or (b1 shl 8) or b2
        out.append(B64_ALPHABET[(triple ushr 18) and 0x3F])
        out.append(B64_ALPHABET[(triple ushr 12) and 0x3F])
        if (hasB1) out.append(B64_ALPHABET[(triple ushr 6) and 0x3F])
        if (hasB2) out.append(B64_ALPHABET[triple and 0x3F])
        i += 3
    }
    return out.toString()
}

private fun decodeBase64Url(input: String): ByteArray {
    val clean = input.trim().trimEnd('=')
    if (clean.isEmpty()) return ByteArray(0)
    val out = ByteArray((clean.length * 3) / 4)
    var outIdx = 0
    var i = 0
    while (i < clean.length) {
        val c0 = decodeChar(clean[i])
        val c1 = if (i + 1 < clean.length) decodeChar(clean[i + 1]) else 0
        val hasC2 = i + 2 < clean.length
        val hasC3 = i + 3 < clean.length
        val c2 = if (hasC2) decodeChar(clean[i + 2]) else 0
        val c3 = if (hasC3) decodeChar(clean[i + 3]) else 0

        val triple = (c0 shl 18) or (c1 shl 12) or (c2 shl 6) or c3
        if (outIdx < out.size) out[outIdx++] = ((triple ushr 16) and 0xFF).toByte()
        if (hasC2 && outIdx < out.size) out[outIdx++] = ((triple ushr 8) and 0xFF).toByte()
        if (hasC3 && outIdx < out.size) out[outIdx++] = (triple and 0xFF).toByte()
        i += 4
    }
    return out.copyOf(outIdx)
}

private fun decodeChar(ch: Char): Int {
    val code = ch.code
    require(code in 0..127 && B64_REVERSE[code] >= 0) { "Invalid Base64URL character." }
    return B64_REVERSE[code]
}
