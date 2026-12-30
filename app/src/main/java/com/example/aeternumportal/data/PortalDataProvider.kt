package com.example.aeternumportal.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date
import java.util.Locale

data class SteamGame(
    val appId: Long,
    val title: String,
    val headerImageUrl: String = defaultHeaderUrl(appId),
    val fallbackImageUrl: String = legacyHeaderUrl(appId),
    val category: String = "Steam Library",
    val playtimeMinutes: Int = 0,
    val isOwned: Boolean = true,
    val isRecentlyPlayed: Boolean = false,
    val isPinned: Boolean = false,
    val lastLaunchedMillis: Long = 0L,
    val shortDescription: String = "",
    val developers: String = "",
    val releaseDate: String = "",
    val metacriticScore: Int? = null,
    val accentColorHex: Long = 0xFFD4AF37L
) {
    val steamRunUri: String get() = "steam://rungameid/$appId"
    val steamDetailsUri: String get() = "steam://nav/games/details/$appId"

    val playtimeLabel: String
        get() = when {
            playtimeMinutes >= 60 -> String.format(Locale.getDefault(), "%.1f hrs played", playtimeMinutes / 60f)
            playtimeMinutes > 0 -> "$playtimeMinutes min played"
            else -> ""
        }

    val lastLaunchedLabel: String
        get() = if (lastLaunchedMillis > 0L) {
            val diff = (System.currentTimeMillis() - lastLaunchedMillis).coerceAtLeast(0L)
            when {
                diff < 60_000L -> "Just now"
                diff < 3_600_000L -> "${diff / 60_000L}m ago"
                diff < 86_400_000L -> "${diff / 3_600_000L}h ago"
                else -> DateFormat.getDateInstance(DateFormat.SHORT, Locale.getDefault()).format(Date(lastLaunchedMillis))
            }
        } else {
            ""
        }

    companion object {
        fun defaultHeaderUrl(appId: Long): String =
            "https://shared.cloudflare.steamstatic.com/store_item_assets/steam/apps/$appId/header.jpg"

        fun legacyHeaderUrl(appId: Long): String =
            "https://cdn.cloudflare.steamstatic.com/steam/apps/$appId/header.jpg"
    }
}

data class SteamProfile(
    val steamId64: String,
    val personaName: String,
    val avatarUrl: String = ""
)

data class SteamCollection(
    val id: String,
    val title: String,
    val subtitle: String,
    val appIds: List<Long>
)

interface PortalDataProvider {
    fun getPinnedAppIds(): Set<Long>
    fun togglePinned(game: SteamGame): Boolean
    fun getSavedPinnedGames(): List<SteamGame>
    fun recordLaunch(appId: Long): Long
    fun getLastLaunchedMillis(appId: Long): Long
    fun isEnhancedVisuals(): Boolean
    fun setEnhancedVisuals(enabled: Boolean)
    fun isMotionReduction(): Boolean
    fun setMotionReduction(enabled: Boolean)
    fun getCustomKeyMappings(): Map<String, Int>
    fun setCustomKeyMapping(actionId: String, keyCode: Int)
    fun resetKeyMappings()
    fun buildCollections(
        ownedGames: List<SteamGame>,
        pinnedGames: List<SteamGame>
    ): List<SteamCollection>
}

class SteamPortalRepository(
    context: Context
) : PortalDataProvider {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("aeternum_steam_portal", Context.MODE_PRIVATE)

    override fun getPinnedAppIds(): Set<Long> {
        val raw = prefs.getStringSet(KEY_PINNED_IDS, emptySet()) ?: emptySet()
        return raw.mapNotNull { it.toLongOrNull() }.toSet()
    }

    override fun togglePinned(game: SteamGame): Boolean {
        val currentIds = (prefs.getStringSet(KEY_PINNED_IDS, emptySet()) ?: emptySet()).toMutableSet()
        val idKey = game.appId.toString()
        val nowPinned = if (currentIds.contains(idKey)) {
            currentIds.remove(idKey)
            removePinnedSnapshot(game.appId)
            false
        } else {
            currentIds.add(idKey)
            savePinnedSnapshot(game.copy(isPinned = true))
            true
        }
        prefs.edit { putStringSet(KEY_PINNED_IDS, currentIds) }
        return nowPinned
    }

    override fun getSavedPinnedGames(): List<SteamGame> {
        val rawJson = prefs.getString(KEY_PINNED_SNAPSHOTS, null) ?: return emptyList()
        val pinnedIds = getPinnedAppIds()
        return runCatching {
            val array = JSONArray(rawJson)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    val appId = obj.optLong("appId", 0L)
                    if (appId > 0L && pinnedIds.contains(appId)) {
                        add(
                            SteamGame(
                                appId = appId,
                                title = obj.optString("title", "App $appId"),
                                headerImageUrl = obj.optString("headerImageUrl", SteamGame.defaultHeaderUrl(appId)),
                                category = obj.optString("category", "Pinned"),
                                playtimeMinutes = obj.optInt("playtimeMinutes", 0),
                                isOwned = obj.optBoolean("isOwned", true),
                                isPinned = true,
                                lastLaunchedMillis = getLastLaunchedMillis(appId),
                                shortDescription = obj.optString("shortDescription", ""),
                                developers = obj.optString("developers", "")
                            )
                        )
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun savePinnedSnapshot(game: SteamGame) {
        val existing = getSavedPinnedGames().filterNot { it.appId == game.appId }.toMutableList()
        existing.add(0, game)
        writePinnedSnapshots(existing)
    }

    private fun removePinnedSnapshot(appId: Long) {
        val existing = getSavedPinnedGames().filterNot { it.appId == appId }
        writePinnedSnapshots(existing)
    }

    private fun writePinnedSnapshots(list: List<SteamGame>) {
        val array = JSONArray()
        list.forEach { game ->
            array.put(
                JSONObject().apply {
                    put("appId", game.appId)
                    put("title", game.title)
                    put("headerImageUrl", game.headerImageUrl)
                    put("category", game.category)
                    put("playtimeMinutes", game.playtimeMinutes)
                    put("isOwned", game.isOwned)
                    put("shortDescription", game.shortDescription)
                    put("developers", game.developers)
                }
            )
        }
        prefs.edit { putString(KEY_PINNED_SNAPSHOTS, array.toString()) }
    }

    override fun recordLaunch(appId: Long): Long {
        val now = System.currentTimeMillis()
        prefs.edit { putLong(KEY_LAUNCH_PREFIX + appId, now) }
        return now
    }

    override fun getLastLaunchedMillis(appId: Long): Long =
        prefs.getLong(KEY_LAUNCH_PREFIX + appId, 0L)

    override fun isEnhancedVisuals(): Boolean = prefs.getBoolean(KEY_ENHANCED_VISUALS, true)
    override fun setEnhancedVisuals(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_ENHANCED_VISUALS, enabled) }
    }

    override fun isMotionReduction(): Boolean = prefs.getBoolean(KEY_MOTION_REDUCTION, false)
    override fun setMotionReduction(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_MOTION_REDUCTION, enabled) }
    }

    override fun getCustomKeyMappings(): Map<String, Int> {
        val rawJson = prefs.getString(KEY_CUSTOM_KEY_MAP, null) ?: return emptyMap()
        return runCatching {
            val obj = JSONObject(rawJson)
            buildMap {
                obj.keys().forEach { key ->
                    val code = obj.optInt(key, -1)
                    if (code > 0) put(key, code)
                }
            }
        }.getOrDefault(emptyMap())
    }

    override fun setCustomKeyMapping(actionId: String, keyCode: Int) {
        val current = getCustomKeyMappings().toMutableMap()
        current[actionId] = keyCode
        val obj = JSONObject().apply {
            current.forEach { (k, v) -> put(k, v) }
        }
        prefs.edit { putString(KEY_CUSTOM_KEY_MAP, obj.toString()) }
    }

    override fun resetKeyMappings() {
        prefs.edit { remove(KEY_CUSTOM_KEY_MAP) }
    }

    override fun buildCollections(
        ownedGames: List<SteamGame>,
        pinnedGames: List<SteamGame>
    ): List<SteamCollection> {
        val result = mutableListOf<SteamCollection>()

        if (pinnedGames.isNotEmpty()) {
            result += SteamCollection(
                id = "col_pinned",
                title = "Pinned Portals",
                subtitle = "Anchored to your Portal Hub",
                appIds = pinnedGames.map { it.appId }
            )
        }

        val recent = ownedGames.filter { it.isRecentlyPlayed || it.lastLaunchedMillis > 0L }
        if (recent.isNotEmpty()) {
            result += SteamCollection(
                id = "col_recent",
                title = "Recently Played",
                subtitle = "Jump straight back into active Steam titles",
                appIds = recent.map { it.appId }
            )
        }

        val mostPlayed = ownedGames.filter { it.playtimeMinutes > 0 }
            .sortedByDescending { it.playtimeMinutes }
            .take(20)
        if (mostPlayed.isNotEmpty()) {
            result += SteamCollection(
                id = "col_most_played",
                title = "Most Played",
                subtitle = "Highest total hours in your library",
                appIds = mostPlayed.map { it.appId }
            )
        }

        if (ownedGames.isNotEmpty()) {
            result += SteamCollection(
                id = "col_all_library",
                title = "Full Steam Library",
                subtitle = "All titles bridged from Aeternum",
                appIds = ownedGames.map { it.appId }
            )
        }

        return result
    }

    companion object {
        private const val KEY_PINNED_IDS = "pinned_steam_app_ids"
        private const val KEY_PINNED_SNAPSHOTS = "pinned_steam_snapshots"
        private const val KEY_LAUNCH_PREFIX = "last_launch_app_"
        private const val KEY_ENHANCED_VISUALS = "enhanced_visuals"
        private const val KEY_MOTION_REDUCTION = "motion_reduction"
        private const val KEY_CUSTOM_KEY_MAP = "custom_key_mappings"

        fun parseHostGamesJson(rawJson: String?): List<SteamGame> {
            if (rawJson.isNullOrBlank()) return emptyList()
            return runCatching {
                val arr = JSONArray(rawJson)
                buildList {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val appId = obj.optLong("appId", obj.optLong("appid", 0L))
                        val title = obj.optString("title", obj.optString("name", "")).trim()
                        if (appId <= 0L || title.isEmpty()) continue
                        add(
                            SteamGame(
                                appId = appId,
                                title = title,
                                headerImageUrl = obj.optString("headerImageUrl", SteamGame.defaultHeaderUrl(appId))
                                    .ifBlank { SteamGame.defaultHeaderUrl(appId) },
                                category = obj.optString("category", "Steam Library"),
                                playtimeMinutes = obj.optInt("playtimeMinutes", obj.optInt("playtime_forever", 0)),
                                isOwned = obj.optBoolean("isOwned", true),
                                isRecentlyPlayed = obj.optBoolean("isRecentlyPlayed", false),
                                shortDescription = obj.optString("shortDescription", ""),
                                developers = obj.optString("developers", ""),
                                releaseDate = obj.optString("releaseDate", "")
                            )
                        )
                    }
                }
            }.getOrDefault(emptyList())
        }
    }
}
