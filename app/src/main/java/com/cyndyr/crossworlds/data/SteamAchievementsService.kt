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
            val id = obj.optString("id")
                .ifBlank { obj.optString("apiname") }
                .takeIf { it.isNotBlank() } ?: return null
            val title = obj.optString("title")
                .ifBlank { obj.optString("displayName") }
                .ifBlank { id }
                .takeIf { it.isNotBlank() } ?: return null
            val unlocked = when {
                obj.has("unlocked") -> obj.optBoolean("unlocked", false)
                obj.has("achieved") -> {
                    val raw = obj.opt("achieved")
                    raw == true || (raw is Number && raw.toInt() == 1) || raw?.toString() == "1"
                }
                else -> false
            }
            val unlockTimeSec = when {
                obj.has("unlockTimeSec") -> obj.optLong("unlockTimeSec", 0L)
                obj.has("unlocktime") -> obj.optLong("unlocktime", 0L)
                else -> 0L
            }.coerceAtLeast(0L)
            return AchievementItem(
                id = id,
                title = title,
                description = obj.optString("description", ""),
                unlocked = unlocked,
                unlockTimeSec = if (unlocked) unlockTimeSec else 0L,
                isSteamOfficial = obj.optBoolean("isSteamOfficial", false)
            )
        }
    }
}

internal sealed class SteamApiResult<out T> {
    data class Ok<T>(val value: T) : SteamApiResult<T>()
    data class Err(val message: String) : SteamApiResult<Nothing>()
}

internal data class SteamFetchDetails(
    val items: List<AchievementItem>,
    val progressAvailable: Boolean,
    val fetchedProgressIds: Set<String>,
    val progressError: String? = null
)

internal enum class IntegrationStatus(val label: String) {
    CONNECTED("Connected"),
    AVAILABLE("Available"),
    NOT_CONFIGURED("Not configured"),
    AUTH_FAILED("Authentication failed"),
    INIT_FAILED("Initialization failed"),
    UNAVAILABLE("Unavailable")
}

internal data class SteamHealthCheckResult(
    val status: IntegrationStatus,
    val elapsedMs: Long,
    val summary: String,
    val details: String
)

/**
 * Real Steam Store & Steam Web API client for looking up Steam AppIDs, syncing
 * official Steam achievements, and checking real Steam integration health.
 * Never uses hardcoded keys or fabricated achievement lists.
 */
internal object SteamAchievementsService {

    private const val TIMEOUT_MS = 10_000
    // Public Valve app used solely to verify Web API key validity when no game is selected.
    private const val STEAM_HEALTH_APP_ID = 440

    private class HttpStatusException(val code: Int, message: String) : IllegalStateException(message)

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
        } catch (e: HttpStatusException) {
            SteamApiResult.Err("Steam Store lookup failed (HTTP ${e.code}): ${httpHint(e.code)}")
        } catch (e: Exception) {
            SteamApiResult.Err("Steam Store lookup failed: ${e.message ?: "network error"}")
        }
    }

    /**
     * Fetches official Steam achievement schema + optional player unlock progress.
     * Preserves accurate reporting of whether player progress was actually retrieved
     * so callers never reset existing local unlocked states on network/API errors.
     */
    fun fetchSteamAchievementsDetailed(
        appId: Int,
        steamApiKey: String,
        steamId64: String
    ): SteamApiResult<SteamFetchDetails> {
        if (appId <= 0) return SteamApiResult.Err("Invalid Steam AppID.")
        val cleanKey = steamApiKey.trim()
        val cleanId = steamId64.trim()
        if (cleanKey.isEmpty()) {
            return SteamApiResult.Err("Steam Web API key not configured. Add it in Settings → Steam & Achievements.")
        }
        return try {
            val schemaBody = httpGet(
                "https://api.steampowered.com/ISteamUserStats/GetSchemaForGame/v2/" +
                    "?key=${URLEncoder.encode(cleanKey, "UTF-8")}&appid=$appId&l=english"
            )
            val schemaRoot = JSONObject(schemaBody)
            val gameObj = schemaRoot.optJSONObject("game")
                ?: return SteamApiResult.Ok(SteamFetchDetails(emptyList(), false, emptySet()))
            val available = gameObj.optJSONObject("availableGameStats")
                ?: return SteamApiResult.Ok(SteamFetchDetails(emptyList(), false, emptySet()))
            val schemaArr = available.optJSONArray("achievements") ?: JSONArray()
            if (schemaArr.length() == 0) {
                return SteamApiResult.Ok(SteamFetchDetails(emptyList(), false, emptySet()))
            }

            // Optional player progress lookup when SteamID64 is provided.
            val progressMap = mutableMapOf<String, Pair<Boolean, Long>>()
            var progressAvailable = false
            var progressError: String? = null
            if (cleanId.isNotEmpty()) {
                try {
                    val progBody = httpGet(
                        "https://api.steampowered.com/ISteamUserStats/GetPlayerAchievements/v1/" +
                            "?key=${URLEncoder.encode(cleanKey, "UTF-8")}" +
                            "&steamid=${URLEncoder.encode(cleanId, "UTF-8")}&appid=$appId&l=english"
                    )
                    val playerStats = JSONObject(progBody).optJSONObject("playerstats")
                    val success = playerStats?.optBoolean("success", true) ?: false
                    if (!success) {
                        progressError = playerStats?.optString("error")
                            ?.takeIf { it.isNotBlank() }
                            ?: "Steam did not return player achievement progress."
                    } else {
                        val achArr = playerStats?.optJSONArray("achievements")
                        if (achArr != null) {
                            for (i in 0 until achArr.length()) {
                                val a = achArr.optJSONObject(i) ?: continue
                                val apiName = a.optString("apiname")
                                if (apiName.isNotBlank()) {
                                    progressMap[apiName] = (a.optInt("achieved", 0) == 1) to a.optLong("unlocktime", 0L).coerceAtLeast(0L)
                                }
                            }
                            progressAvailable = true
                        }
                    }
                } catch (e: HttpStatusException) {
                    progressError = when (e.code) {
                        401, 403 -> "Player progress denied (check Steam privacy settings or API key)."
                        else -> "Player progress unavailable (HTTP ${e.code})."
                    }
                } catch (e: Exception) {
                    progressError = "Player progress could not be retrieved (${e.message ?: "network error"})."
                }
            } else {
                progressError = "No SteamID64 set — showing schema while preserving local progress."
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
            SteamApiResult.Ok(
                SteamFetchDetails(
                    items = result,
                    progressAvailable = progressAvailable,
                    fetchedProgressIds = progressMap.keys.toSet(),
                    progressError = progressError
                )
            )
        } catch (e: HttpStatusException) {
            SteamApiResult.Err("Steam achievements fetch failed (HTTP ${e.code}): ${httpHint(e.code)}")
        } catch (e: Exception) {
            SteamApiResult.Err("Steam achievements fetch failed: ${e.message ?: "network error"}")
        }
    }

    fun fetchSteamAchievements(
        appId: Int,
        steamApiKey: String,
        steamId64: String
    ): SteamApiResult<List<AchievementItem>> =
        when (val res = fetchSteamAchievementsDetailed(appId, steamApiKey, steamId64)) {
            is SteamApiResult.Ok -> SteamApiResult.Ok(res.value.items)
            is SteamApiResult.Err -> res
        }

    /**
     * Real Steam integration health check:
     * 1. Verifies public Steam Store API reachability (no key required).
     * 2. When a Steam Web API key is saved, validates it directly against api.steampowered.com.
     * 3. When SteamID64 is also set, verifies GetPlayerSummaries access for that ID.
     */
    fun checkSteamApi(steamApiKey: String, steamId64: String): SteamHealthCheckResult {
        val startMs = System.currentTimeMillis()
        val cleanKey = steamApiKey.trim()
        val cleanId = steamId64.trim()
        val lines = mutableListOf<String>()

        var storeOk = false
        try {
            val body = httpGet("https://store.steampowered.com/api/storesearch/?term=Undertale&l=english&cc=US")
            val json = JSONObject(body)
            storeOk = json.has("items")
            lines.add(if (storeOk) "Store search: Available (no key required)" else "Store search: Unexpected response")
        } catch (e: HttpStatusException) {
            lines.add("Store search: Unavailable (HTTP ${e.code})")
        } catch (e: Exception) {
            lines.add("Store search: Unavailable (${e.message ?: "network error"})")
        }

        if (cleanKey.isEmpty()) {
            val elapsed = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
            lines.add("Web API key: Not configured")
            val status = if (storeOk) IntegrationStatus.AVAILABLE else IntegrationStatus.UNAVAILABLE
            return SteamHealthCheckResult(
                status = status,
                elapsedMs = elapsed,
                summary = if (storeOk) "Available (Store only)" else "Unavailable",
                details = lines.joinToString("\n")
            )
        }

        return try {
            val schemaBody = httpGet(
                "https://api.steampowered.com/ISteamUserStats/GetSchemaForGame/v2/" +
                    "?key=${URLEncoder.encode(cleanKey, "UTF-8")}&appid=$STEAM_HEALTH_APP_ID&l=english"
            )
            val validSchema = JSONObject(schemaBody).has("game")
            if (!validSchema) {
                val elapsed = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
                lines.add("Web API: Unexpected schema response")
                return SteamHealthCheckResult(
                    status = IntegrationStatus.UNAVAILABLE,
                    elapsedMs = elapsed,
                    summary = "Unavailable",
                    details = lines.joinToString("\n")
                )
            }
            lines.add("Web API key: Connected")

            var idNote: String? = null
            if (cleanId.isNotEmpty()) {
                try {
                    val sumBody = httpGet(
                        "https://api.steampowered.com/ISteamUser/GetPlayerSummaries/v2/" +
                            "?key=${URLEncoder.encode(cleanKey, "UTF-8")}&steamids=${URLEncoder.encode(cleanId, "UTF-8")}"
                    )
                    val players = JSONObject(sumBody).optJSONObject("response")?.optJSONArray("players")
                    val player = players?.optJSONObject(0)
                    if (player != null) {
                        val name = player.optString("personaname", cleanId)
                        lines.add("SteamID64: Found ($name)")
                    } else {
                        idNote = "SteamID64 not matched"
                        lines.add("SteamID64: No player profile matched")
                    }
                } catch (e: HttpStatusException) {
                    idNote = "SteamID64 HTTP ${e.code}"
                    lines.add("SteamID64 check: HTTP ${e.code} (${httpHint(e.code)})")
                } catch (e: Exception) {
                    idNote = "SteamID64 check failed"
                    lines.add("SteamID64 check: Failed (${e.message ?: "network error"})")
                }
            } else {
                lines.add("SteamID64: Not configured (progress sync disabled)")
            }

            val elapsed = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
            val summaryText = if (idNote != null) {
                "Connected ($idNote · ${elapsed} ms)"
            } else {
                "Connected (${elapsed} ms)"
            }
            SteamHealthCheckResult(
                status = IntegrationStatus.CONNECTED,
                elapsedMs = elapsed,
                summary = summaryText,
                details = lines.joinToString("\n")
            )
        } catch (e: HttpStatusException) {
            val elapsed = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
            val status = if (e.code == 401 || e.code == 403) {
                IntegrationStatus.AUTH_FAILED
            } else {
                IntegrationStatus.UNAVAILABLE
            }
            lines.add("Web API: ${status.label} (HTTP ${e.code} · ${httpHint(e.code)})")
            SteamHealthCheckResult(
                status = status,
                elapsedMs = elapsed,
                summary = "${status.label} (HTTP ${e.code})",
                details = lines.joinToString("\n")
            )
        } catch (e: Exception) {
            val elapsed = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
            lines.add("Web API: Unavailable (${e.message ?: "network error"})")
            SteamHealthCheckResult(
                status = IntegrationStatus.UNAVAILABLE,
                elapsedMs = elapsed,
                summary = "Unavailable",
                details = lines.joinToString("\n")
            )
        }
    }

    private fun httpHint(code: Int): String = when (code) {
        401 -> "Invalid or revoked Steam Web API key"
        403 -> "Forbidden (invalid API key or private profile)"
        404 -> "Endpoint not found"
        429 -> "Rate limit exceeded — retry shortly"
        in 500..599 -> "Steam server error"
        else -> "Unexpected HTTP response"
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
                throw HttpStatusException(code, "HTTP $code")
            }
            text
        } finally {
            conn.disconnect()
        }
    }
}
