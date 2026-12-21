package com.example.core.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private val Context.vaultDataStore: DataStore<Preferences> by preferencesDataStore(name = "secure_vault_prefs")

class KeystoreVault(
    private val context: Context,
    private val allowInsecureTestFallback: Boolean = false
) {

    companion object {
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val KEY_ALIAS = "ai_app_builder_pro_master_key"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
        private const val IV_SEPARATOR = ":"
    }

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val keyGenerator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            KEYSTORE_PROVIDER
        )
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    fun encrypt(plainText: String): String {
        if (plainText.isEmpty()) return ""
        return runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
            val iv = cipher.iv
            val encrypted = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
            val ivB64 = Base64.encodeToString(iv, Base64.NO_WRAP)
            val dataB64 = Base64.encodeToString(encrypted, Base64.NO_WRAP)
            "$ivB64$IV_SEPARATOR$dataB64"
        }.getOrElse { err ->
            if (allowInsecureTestFallback) {
                "RAW:${Base64.encodeToString(plainText.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)}"
            } else {
                throw IllegalStateException("Android Keystore encryption failed; refusing to store plaintext secret.", err)
            }
        }
    }

    fun decrypt(cipherText: String): String {
        if (cipherText.isEmpty()) return ""
        if (cipherText.startsWith("RAW:")) {
            if (!allowInsecureTestFallback) return ""
            return String(
                Base64.decode(cipherText.removePrefix("RAW:"), Base64.NO_WRAP),
                Charsets.UTF_8
            )
        }
        return runCatching {
            val parts = cipherText.split(IV_SEPARATOR, limit = 2)
            if (parts.size != 2) return ""
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val encrypted = Base64.decode(parts[1], Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            val spec = GCMParameterSpec(GCM_TAG_BITS, iv)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), spec)
            String(cipher.doFinal(encrypted), Charsets.UTF_8)
        }.getOrDefault("")
    }

    suspend fun saveProviderKey(providerId: String, apiKey: String) {
        val prefKey = stringPreferencesKey("provider_key_$providerId")
        context.vaultDataStore.edit { prefs ->
            if (apiKey.isBlank()) {
                prefs.remove(prefKey)
            } else {
                prefs[prefKey] = encrypt(apiKey.trim())
            }
        }
    }

    suspend fun getProviderKey(providerId: String): String {
        val prefKey = stringPreferencesKey("provider_key_$providerId")
        val stored = context.vaultDataStore.data.first()[prefKey].orEmpty()
        return decrypt(stored)
    }

    fun observeConfiguredProviders(): Flow<Set<String>> =
        context.vaultDataStore.data.map { prefs ->
            prefs.asMap().keys
                .mapNotNull { key ->
                    val name = key.name
                    val raw = prefs[key]?.toString()
                    if (name.startsWith("provider_key_") && !raw.isNullOrBlank()) {
                        name.removePrefix("provider_key_")
                    } else null
                }
                .toSet()
        }

    suspend fun saveSecret(name: String, value: String) {
        val prefKey = stringPreferencesKey("secret_$name")
        context.vaultDataStore.edit { prefs ->
            if (value.isBlank()) prefs.remove(prefKey) else prefs[prefKey] = encrypt(value)
        }
    }

    suspend fun getSecret(name: String): String {
        val prefKey = stringPreferencesKey("secret_$name")
        val stored = context.vaultDataStore.data.first()[prefKey].orEmpty()
        return decrypt(stored)
    }

    fun maskSecret(secret: String): String {
        if (secret.isBlank()) return ""
        if (secret.length <= 8) return "••••••••"
        return "${secret.take(4)}••••${secret.takeLast(4)}"
    }
}
