package com.cyndyr.crossworlds.ui

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

internal enum class PortalLibraryLayout(val key: String, val label: String) {
    GRID("grid", "Artwork Grid"),
    SHELF("shelf", "Horizontal Shelf"),
    COMPACT("compact", "Compact List");

    companion object {
        fun fromKey(key: String?): PortalLibraryLayout =
            entries.firstOrNull { it.key == key } ?: GRID
    }
}

internal enum class PortalAnimationLevel(val key: String, val label: String) {
    FULL("full", "Full"),
    REDUCED("reduced", "Reduced"),
    OFF("off", "Off");

    companion object {
        fun fromKey(key: String?): PortalAnimationLevel =
            entries.firstOrNull { it.key == key } ?: FULL
    }
}

internal data class PortalSettings(
    val portalModeActive: Boolean = false,
    val startInPortalMode: Boolean = false,
    val fullscreen: Boolean = true,
    val uiScalePercent: Int = 100,
    val showArtworkBackdrops: Boolean = true,
    val backgroundEffectsEnabled: Boolean = true,
    val animationLevel: PortalAnimationLevel = PortalAnimationLevel.FULL,
    val navSoundsEnabled: Boolean = true,
    val defaultLayout: PortalLibraryLayout = PortalLibraryLayout.GRID,
    val showControllerHints: Boolean = true,
    val landscapePreferred: Boolean = true,
    val lastSelectedGameUri: String = ""
)

/**
 * Persists Crossworlds Portal presentation preferences, favorites, and custom collections.
 * Never duplicates the game library, backend manager, or save database.
 */
internal class PortalPreferencesStore(context: Context) {

    private val prefs = context.getSharedPreferences("crossworlds_portal", Context.MODE_PRIVATE)

    companion object {
        private const val KEY_SETTINGS = "portal_settings_v1"
        private const val KEY_FAVORITES = "portal_favorites_v1"
        private const val KEY_COLLECTIONS = "portal_collections_v1"
    }

    fun loadSettings(): PortalSettings {
        val raw = prefs.getString(KEY_SETTINGS, null) ?: return PortalSettings()
        return try {
            val o = JSONObject(raw)
            PortalSettings(
                portalModeActive = o.optBoolean("portalModeActive", false),
                startInPortalMode = o.optBoolean("startInPortalMode", false),
                fullscreen = o.optBoolean("fullscreen", true),
                uiScalePercent = o.optInt("uiScalePercent", 100).coerceIn(85, 125),
                showArtworkBackdrops = o.optBoolean("showArtworkBackdrops", true),
                backgroundEffectsEnabled = o.optBoolean("backgroundEffectsEnabled", true),
                animationLevel = PortalAnimationLevel.fromKey(o.optString("animationLevel")),
                navSoundsEnabled = o.optBoolean("navSoundsEnabled", true),
                defaultLayout = PortalLibraryLayout.fromKey(o.optString("defaultLayout")),
                showControllerHints = o.optBoolean("showControllerHints", true),
                landscapePreferred = o.optBoolean("landscapePreferred", true),
                lastSelectedGameUri = o.optString("lastSelectedGameUri", "")
            )
        } catch (_: Exception) {
            PortalSettings()
        }
    }

    fun saveSettings(s: PortalSettings) {
        val o = JSONObject().apply {
            put("portalModeActive", s.portalModeActive)
            put("startInPortalMode", s.startInPortalMode)
            put("fullscreen", s.fullscreen)
            put("uiScalePercent", s.uiScalePercent.coerceIn(85, 125))
            put("showArtworkBackdrops", s.showArtworkBackdrops)
            put("backgroundEffectsEnabled", s.backgroundEffectsEnabled)
            put("animationLevel", s.animationLevel.key)
            put("navSoundsEnabled", s.navSoundsEnabled)
            put("defaultLayout", s.defaultLayout.key)
            put("showControllerHints", s.showControllerHints)
            put("landscapePreferred", s.landscapePreferred)
            put("lastSelectedGameUri", s.lastSelectedGameUri)
        }
        prefs.edit().putString(KEY_SETTINGS, o.toString()).apply()
    }

    fun getFavorites(): Set<String> =
        prefs.getStringSet(KEY_FAVORITES, emptySet())?.toSet() ?: emptySet()

    fun toggleFavorite(gameUri: String): Boolean {
        val set = getFavorites().toMutableSet()
        val added = if (set.contains(gameUri)) {
            set.remove(gameUri)
            false
        } else {
            set.add(gameUri)
            true
        }
        prefs.edit().putStringSet(KEY_FAVORITES, set).apply()
        return added
    }

    fun getCollections(): Map<String, Set<String>> {
        val raw = prefs.getString(KEY_COLLECTIONS, null) ?: return emptyMap()
        return try {
            val obj = JSONObject(raw)
            val result = linkedMapOf<String, Set<String>>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val name = keys.next().trim()
                if (name.isEmpty()) continue
                val arr = obj.optJSONArray(name) ?: JSONArray()
                val uris = linkedSetOf<String>()
                for (i in 0 until arr.length()) {
                    arr.optString(i).trim().takeIf { it.isNotEmpty() }?.let { uris.add(it) }
                }
                result[name] = uris
            }
            result
        } catch (_: Exception) {
            emptyMap()
        }
    }

    fun createCollection(name: String): Boolean {
        val clean = name.trim().take(32)
        if (clean.isEmpty()) return false
        val map = getCollections().toMutableMap()
        if (map.keys.any { it.equals(clean, ignoreCase = true) }) return false
        map[clean] = emptySet()
        saveCollections(map)
        return true
    }

    fun renameCollection(oldName: String, newName: String): Boolean {
        val cleanNew = newName.trim().take(32)
        if (cleanNew.isEmpty()) return false
        val map = getCollections()
        if (!map.containsKey(oldName)) return false
        if (!oldName.equals(cleanNew, ignoreCase = true) &&
            map.keys.any { it.equals(cleanNew, ignoreCase = true) }
        ) {
            return false
        }
        val rebuilt = linkedMapOf<String, Set<String>>()
        map.forEach { (k, v) ->
            if (k == oldName) {
                rebuilt[cleanNew] = v
            } else {
                rebuilt[k] = v
            }
        }
        saveCollections(rebuilt)
        return true
    }

    fun deleteCollection(name: String) {
        val map = getCollections().toMutableMap()
        map.remove(name)
        saveCollections(map)
    }

    fun toggleGameInCollection(collectionName: String, gameUri: String): Boolean {
        val map = getCollections().toMutableMap()
        val set = (map[collectionName] ?: emptySet()).toMutableSet()
        val added = if (set.contains(gameUri)) {
            set.remove(gameUri)
            false
        } else {
            set.add(gameUri)
            true
        }
        map[collectionName] = set
        saveCollections(map)
        return added
    }

    fun setGameInCollection(collectionName: String, gameUri: String, included: Boolean) {
        val map = getCollections().toMutableMap()
        if (!map.containsKey(collectionName)) return
        val set = (map[collectionName] ?: emptySet()).toMutableSet()
        if (included) set.add(gameUri) else set.remove(gameUri)
        map[collectionName] = set
        saveCollections(map)
    }

    fun getCollectionsForGame(gameUri: String): List<String> =
        getCollections().entries.filter { gameUri in it.value }.map { it.key }

    private fun saveCollections(map: Map<String, Set<String>>) {
        val obj = JSONObject()
        map.forEach { (name, uris) ->
            obj.put(name, JSONArray(uris.toList()))
        }
        prefs.edit().putString(KEY_COLLECTIONS, obj.toString()).apply()
    }
}
