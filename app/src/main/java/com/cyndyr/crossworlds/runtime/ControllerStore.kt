package com.cyndyr.crossworlds.runtime

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/**
 * Persists global and per-game Butterscotch virtual controller layouts, Turbo settings,
 * and physical-controller auto-hide preferences, with JSON import/export support.
 */
internal class ControllerStore(context: Context) {

    private val prefs = context.getSharedPreferences("crossworlds_controllers", Context.MODE_PRIVATE)

    companion object {
        private const val KEY_ACTIVE_ID = "active_layout_id"
        private const val KEY_CUSTOM_PROFILES = "custom_profiles_v1"
        private const val KEY_AUTO_HIDE = "auto_hide_physical"
        private const val KEY_FORCE_HIDE_TOUCH = "force_hide_touch"
        private const val KEY_TURBO_HZ = "global_turbo_hz"
        private const val KEY_GAME_ASSIGN_PREFIX = "game_layout_"
    }

    fun getAllProfiles(): List<ControllerLayoutProfile> {
        val list = mutableListOf<ControllerLayoutProfile>()
        list.addAll(ControllerPresets.all)
        list.addAll(loadCustomProfiles())
        return list
    }

    fun getActiveProfile(gameUri: String? = null): ControllerLayoutProfile {
        val profiles = getAllProfiles()
        val assignedId = if (!gameUri.isNullOrBlank()) {
            prefs.getString("$KEY_GAME_ASSIGN_PREFIX${safeKey(gameUri)}", null)
        } else {
            null
        }
        val effectiveId = assignedId ?: prefs.getString(KEY_ACTIVE_ID, ControllerPresets.ID_DEFAULT)
        return profiles.firstOrNull { it.id == effectiveId } ?: ControllerPresets.defaultButterscotch()
    }

    fun setActiveGlobalProfile(profileId: String) {
        prefs.edit().putString(KEY_ACTIVE_ID, profileId).apply()
    }

    fun assignProfileToGame(gameUri: String, profileId: String?) {
        val key = "$KEY_GAME_ASSIGN_PREFIX${safeKey(gameUri)}"
        if (profileId.isNullOrBlank()) {
            prefs.edit().remove(key).apply()
        } else {
            prefs.edit().putString(key, profileId).apply()
        }
    }

    fun saveCustomProfile(profile: ControllerLayoutProfile) {
        val custom = loadCustomProfiles().toMutableList()
        val idx = custom.indexOfFirst { it.id == profile.id }
        if (idx >= 0) {
            custom[idx] = profile
        } else {
            custom.add(profile)
        }
        val arr = JSONArray()
        custom.forEach { arr.put(it.toJson()) }
        prefs.edit().putString(KEY_CUSTOM_PROFILES, arr.toString()).apply()
    }

    fun deleteCustomProfile(profileId: String) {
        val custom = loadCustomProfiles().filterNot { it.id == profileId }
        val arr = JSONArray()
        custom.forEach { arr.put(it.toJson()) }
        prefs.edit().putString(KEY_CUSTOM_PROFILES, arr.toString()).apply()
        if (prefs.getString(KEY_ACTIVE_ID, null) == profileId) {
            setActiveGlobalProfile(ControllerPresets.ID_DEFAULT)
        }
    }

    fun isAutoHideOnPhysical(): Boolean = prefs.getBoolean(KEY_AUTO_HIDE, true)

    fun setAutoHideOnPhysical(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_HIDE, enabled).apply()
    }

    fun isForceHideTouch(): Boolean = prefs.getBoolean(KEY_FORCE_HIDE_TOUCH, false)

    fun setForceHideTouch(hidden: Boolean) {
        prefs.edit().putBoolean(KEY_FORCE_HIDE_TOUCH, hidden).apply()
    }

    fun getGlobalTurboRateHz(): Int = prefs.getInt(KEY_TURBO_HZ, 12).coerceIn(4, 30)

    fun setGlobalTurboRateHz(hz: Int) {
        prefs.edit().putInt(KEY_TURBO_HZ, hz.coerceIn(4, 30)).apply()
    }

    fun exportProfileJson(profile: ControllerLayoutProfile): String {
        val root = JSONObject().apply {
            put("format", "crossworlds-controller-layout")
            put("version", 1)
            put("profile", profile.toJson())
        }
        return root.toString(2)
    }

    fun importProfileJson(raw: String): ControllerLayoutProfile? {
        return try {
            val root = JSONObject(raw)
            val profileObj = if (root.has("profile")) root.getJSONObject("profile") else root
            val parsed = ControllerLayoutProfile.fromJson(profileObj) ?: return null
            val unique = parsed.copy(id = "imported_${System.currentTimeMillis()}")
            saveCustomProfile(unique)
            unique
        } catch (_: Exception) {
            null
        }
    }

    private fun loadCustomProfiles(): List<ControllerLayoutProfile> {
        val raw = prefs.getString(KEY_CUSTOM_PROFILES, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            val out = mutableListOf<ControllerLayoutProfile>()
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { ControllerLayoutProfile.fromJson(it) }?.let { out.add(it) }
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun safeKey(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray())
        return digest.take(8).joinToString("") { "%02x".format(it) }
    }
}
