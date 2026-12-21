package com.cyndyr.crossworlds.ui

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Stores the user's personal SteamGridDB API key locally on-device,
 * encrypted with an AES-256-GCM key held in the Android Keystore.
 */
internal class ApiKeyStore(context: Context) {

    private val prefs = context.getSharedPreferences("crossworlds_settings", Context.MODE_PRIVATE)

    companion object {
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val KEY_ALIAS = "crossworlds_sgdb_aes"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val PREF_CIPHERTEXT = "sgdb_key_ct"
        private const val PREF_IV = "sgdb_key_iv"
        private const val PREF_STEAM_CT = "steam_key_ct"
        private const val PREF_STEAM_IV = "steam_key_iv"
        private const val PREF_STEAM_ID = "steam_id_64"
        private const val PREF_GITHUB_CT = "github_token_ct"
        private const val PREF_GITHUB_IV = "github_token_iv"
        private const val PREF_EXT_ACH_URL = "ext_achievements_url"
        private const val PREF_EXT_ACH_KEY_CT = "ext_achievements_key_ct"
        private const val PREF_EXT_ACH_KEY_IV = "ext_achievements_key_iv"
        private const val GCM_TAG_BITS = 128
    }

    fun hasSteamGridDbKey(): Boolean = getSteamGridDbKey().isNotBlank()

    fun getSteamGridDbKey(): String {
        val ctBase64 = prefs.getString(PREF_CIPHERTEXT, null) ?: return ""
        val ivBase64 = prefs.getString(PREF_IV, null) ?: return ""
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            val iv = Base64.decode(ivBase64, Base64.NO_WRAP)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            val plaintext = cipher.doFinal(Base64.decode(ctBase64, Base64.NO_WRAP))
            String(plaintext, Charsets.UTF_8).trim()
        } catch (_: Exception) {
            ""
        }
    }

    fun saveSteamGridDbKey(rawKey: String): Boolean {
        val trimmed = rawKey.trim()
        if (trimmed.isEmpty()) {
            clearSteamGridDbKey()
            return false
        }
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
            val encrypted = cipher.doFinal(trimmed.toByteArray(Charsets.UTF_8))
            val ctBase64 = Base64.encodeToString(encrypted, Base64.NO_WRAP)
            val ivBase64 = Base64.encodeToString(cipher.iv, Base64.NO_WRAP)
            prefs.edit()
                .putString(PREF_CIPHERTEXT, ctBase64)
                .putString(PREF_IV, ivBase64)
                .apply()
            true
        } catch (_: Exception) {
            false
        }
    }

    fun clearSteamGridDbKey() {
        prefs.edit()
            .remove(PREF_CIPHERTEXT)
            .remove(PREF_IV)
            .apply()
    }

    fun hasSteamApiKey(): Boolean = getSteamApiKey().isNotBlank()

    fun getSteamApiKey(): String = decryptPref(PREF_STEAM_CT, PREF_STEAM_IV)

    fun saveSteamApiKey(rawKey: String): Boolean =
        encryptPref(rawKey, PREF_STEAM_CT, PREF_STEAM_IV)

    fun clearSteamApiKey() {
        prefs.edit()
            .remove(PREF_STEAM_CT)
            .remove(PREF_STEAM_IV)
            .apply()
    }

    fun getSteamId64(): String = prefs.getString(PREF_STEAM_ID, "").orEmpty().trim()

    fun saveSteamId64(rawId: String) {
        prefs.edit().putString(PREF_STEAM_ID, rawId.trim()).apply()
    }

    fun hasGitHubToken(): Boolean = getGitHubToken().isNotBlank()

    fun getGitHubToken(): String = decryptPref(PREF_GITHUB_CT, PREF_GITHUB_IV)

    fun saveGitHubToken(rawToken: String): Boolean =
        encryptPref(rawToken, PREF_GITHUB_CT, PREF_GITHUB_IV)

    fun clearGitHubToken() {
        prefs.edit()
            .remove(PREF_GITHUB_CT)
            .remove(PREF_GITHUB_IV)
            .apply()
    }

    fun getExternalAchievementsUrl(): String =
        prefs.getString(PREF_EXT_ACH_URL, "").orEmpty().trim()

    fun saveExternalAchievementsUrl(rawUrl: String) {
        prefs.edit().putString(PREF_EXT_ACH_URL, rawUrl.trim()).apply()
    }

    fun hasExternalAchievementsApiKey(): Boolean = getExternalAchievementsApiKey().isNotBlank()

    fun getExternalAchievementsApiKey(): String = decryptPref(PREF_EXT_ACH_KEY_CT, PREF_EXT_ACH_KEY_IV)

    fun saveExternalAchievementsApiKey(rawKey: String): Boolean =
        encryptPref(rawKey, PREF_EXT_ACH_KEY_CT, PREF_EXT_ACH_KEY_IV)

    fun clearExternalAchievementsConfig() {
        prefs.edit()
            .remove(PREF_EXT_ACH_URL)
            .remove(PREF_EXT_ACH_KEY_CT)
            .remove(PREF_EXT_ACH_KEY_IV)
            .apply()
    }

    private fun decryptPref(ctKey: String, ivKey: String): String {
        val ctBase64 = prefs.getString(ctKey, null) ?: return ""
        val ivBase64 = prefs.getString(ivKey, null) ?: return ""
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            val iv = Base64.decode(ivBase64, Base64.NO_WRAP)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            val plaintext = cipher.doFinal(Base64.decode(ctBase64, Base64.NO_WRAP))
            String(plaintext, Charsets.UTF_8).trim()
        } catch (_: Exception) {
            ""
        }
    }

    private fun encryptPref(raw: String, ctKey: String, ivKey: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) {
            prefs.edit().remove(ctKey).remove(ivKey).apply()
            return false
        }
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
            val encrypted = cipher.doFinal(trimmed.toByteArray(Charsets.UTF_8))
            prefs.edit()
                .putString(ctKey, Base64.encodeToString(encrypted, Base64.NO_WRAP))
                .putString(ivKey, Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
                .apply()
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }
}
