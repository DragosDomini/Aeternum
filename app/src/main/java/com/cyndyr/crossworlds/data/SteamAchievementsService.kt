package com.cyndyr.crossworlds.data

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

internal data class SteamStoreGameMatch(
    val appId: Int,
    val name: String
)

internal data class AchievementItem(
    val id: String,
    val title: String,
    val description: String,
    val unlocked: Boolean,
    val unlockTimeSec: Long = 0L,
    val isSteamOfficial: Boolean = false
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("title", title)
        put("description", description)
        put("unlocked", unlocked)
        put("unlockTimeSec", unlockTimeSec)
        put("isSteamOfficial", isSteamOfficial)
    }

    companion object {
        fun fromJson(obj: JSONObject): AchievementItem? {
            val id = obj.optString("id").takeIf { it.isNotBlank() } ?: return null
            val title = obj.optString("title", id).takeIf { it.isNotBlank() } ?: return null
            return AchievementItem(
                id = id,
                title = title,
                description = obj.optString("description", ""),
                unlocked = obj.optBoolean("unlocked", false),
                unlockTimeSec = obj.optLong("unlockTimeSec", 0L),
                isSteamOfficial = obj.optBoolean("isSteamOfficial", false)
            )
        }
    }
}

internal sealed class SteamApiResult<out T> {
    data class Ok<T>(val value: T) : SteamApiResult<T>()
    data class Err(val message: String) : SteamApiResult<Nothing>()
}

/**
 * Real Steam Store & Steam Web API client for looking up Steam AppIDs and syncing
 * official Steam achievements. Never uses hardcoded keys or fabricated achievement lists.
 */
internal object SteamAchievementsService {

    private const val TIMEOUT_MS = 10_000

    /**
     * Searches the public Steam Store API (no API key required) to determine whether
     * a game is available on Steam and retrieve its AppID.
     */
    fun searchSteamStore(gameTitle: String): SteamApiResult<List<SteamStoreGameMatch>> {
        val clean = gameTitle.trim()
        if (clean.isEmpty()) return SteamApiResult.Ok(emptyList())
        return try {
            val q = URLEncoder.encode(clean, "UTF-8")
            val body = httpGet("https://store.steampowered.com/api/storesearch/?term=$q&l=english&cc=US")
            val json = JSONObject(body)
            val items = json.optJSONArray("items") ?: JSONArray()
            val out = mutableListOf<SteamStoreGameMatch>()
            for (i in 0 until items.length()) {
                val obj = items.optJSONObject(i) ?: continue
                val type = obj.optString("type", "app")
                if (type != "app" && type.isNotEmpty()) continue
                val appId = obj.optInt("id", 0)
                val name = obj.optString("name", "").trim()
                if (appId > 0 && name.isNotEmpty()) {
                    out.add(SteamStoreGameMatch(appId, name))
                }
            }
            SteamApiResult.Ok(out)
        } catch (e: Exception) {
            SteamApiResult.Err("Steam Store lookup failed: ${e.message ?: "network error"}")
        }
    }

    /**
     * Fetches official Steam achievement schema + optional player unlock progress.
     * Requires the user's own Steam Web API key (stored encrypted locally).
     */
    fun fetchSteamAchievements(
        appId: Int,
        steamApiKey: String,
        steamId64: String
    ): SteamApiResult<List<AchievementItem>> {
        if (appId <= 0) return SteamApiResult.Err("Invalid Steam AppID.")
        if (steamApiKey.isBlank()) {
            return SteamApiResult.Err("Add your personal Steam Web API key in Settings → Steam & Achievements to fetch official Steam achievements.")
        }
        return try {
            val schemaBody = httpGet(
                "https://api.steampowered.com/ISteamUserStats/GetSchemaForGame/v2/" +
                    "?key=${URLEncoder.encode(steamApiKey, "UTF-8")}&appid=$appId&l=english"
            )
            val schemaRoot = JSONObject(schemaBody)
            val gameObj = schemaRoot.optJSONObject("game")
                ?: return SteamApiResult.Ok(emptyList())
            val available = gameObj.optJSONObject("availableGameStats")
                ?: return SteamApiResult.Ok(emptyList())
            val schemaArr = available.optJSONArray("achievements") ?: JSONArray()
            if (schemaArr.length() == 0) {
                return SteamApiResult.Ok(emptyList())
            }

            // Optional player progress lookup when SteamID64 is provided
            val progressMap = mutableMapOf<String, Pair<Boolean, Long>>()
            if (steamId64.isNotBlank()) {
                runCatching {
                    val progBody = httpGet(
                        "https://api.steampowered.com/ISteamUserStats/GetPlayerAchievements/v1/" +
                            "?key=${URLEncoder.encode(steamApiKey, "UTF-8")}" +
                            "&steamid=${URLEncoder.encode(steamId64, "UTF-8")}&appid=$appId&l=english"
                    )
                    val playerStats = JSONObject(progBody).optJSONObject("playerstats")
                    val achArr = playerStats?.optJSONArray("achievements") ?: JSONArray()
                    for (i in 0 until achArr.length()) {
                        val a = achArr.optJSONObject(i) ?: continue
                        val apiName = a.optString("apiname")
                        if (apiName.isNotBlank()) {
                            progressMap[apiName] = (a.optInt("achieved", 0) == 1) to a.optLong("unlocktime", 0L)
                        }
                    }
                }
            }

            val result = mutableListOf<AchievementItem>()
            for (i in 0 until schemaArr.length()) {
                val obj = schemaArr.optJSONObject(i) ?: continue
                val apiName = obj.optString("name").takeIf { it.isNotBlank() } ?: continue
                val displayName = obj.optString("displayName", apiName)
                val desc = obj.optString("description", "")
                val prog = progressMap[apiName]
                result.add(
                    AchievementItem(
                        id = apiName,
                        title = displayName,
                        description = if (desc.isNotBlank()) desc else if (obj.optInt("hidden", 0) == 1) "Hidden achievement" else "",
                        unlocked = prog?.first ?: false,
                        unlockTimeSec = prog?.second ?: 0L,
                        isSteamOfficial = true
                    )
                )
            }
            SteamApiResult.Ok(result)
        } catch (e: Exception) {
            SteamApiResult.Err("Steam achievements fetch failed: ${e.message ?: "network error"}")
        }
    }

    private fun httpGet(urlStr: String): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "Crossworlds-Android")
        }
        return try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.let { s ->
                BufferedReader(InputStreamReader(s, Charsets.UTF_8)).use { it.readText() }
            }.orEmpty()
            if (code !in 200..299) {
                throw IllegalStateException("HTTP $code")
            }
            text
        } finally {
            conn.disconnect()
        }
    }
}
