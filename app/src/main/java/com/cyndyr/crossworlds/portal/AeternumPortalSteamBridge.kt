package com.cyndyr.crossworlds.portal

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.LruCache
import com.cyndyr.crossworlds.data.AchievementsStore
import com.cyndyr.crossworlds.data.GameEngine
import com.cyndyr.crossworlds.data.GameProfileStore
import com.cyndyr.crossworlds.data.GameStatsStore
import com.cyndyr.crossworlds.runtime.GameRuntimeActivity
import com.cyndyr.crossworlds.ui.ApiKeyStore
import com.cyndyr.crossworlds.ui.GameEntry
import com.example.aeternumportal.data.SteamGame
import com.example.aeternumportal.data.SteamProfile
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Bridges Aeternum's existing Steam settings (ApiKeyStore), matched local library
 * games (AchievementsStore + GameStatsStore), and Steam Web API player endpoints
 * into Aeternum Portal models.
 *
 * Strictly avoids Steam Store API calls, duplicate logins/keys, and mock games.
 */
internal object AeternumPortalSteamBridge {

    private const val TIMEOUT_MS = 10_000
    const val STEAM_BIG_PICTURE_URI = "steam://open/bigpicture"
    private val headerBitmapCache = LruCache<String, Bitmap>(48)

    fun hasSteamCredentials(context: Context): Boolean {
        val store = ApiKeyStore(context)
        return store.hasSteamApiKey() && store.getSteamId64().isNotBlank()
    }

    /**
     * Non-reversible fingerprint of whether/which Steam credentials are configured,
     * used only to detect changes in Settings without exposing raw keys.
     */
    fun credentialsFingerprint(context: Context): String {
        val store = ApiKeyStore(context)
        return "${store.getSteamId64()}:${store.getSteamApiKey().hashCode()}"
    }

    /**
     * Attempts to launch a [SteamGame] the same way in both Portal and main Aeternum:
     * 1. If a local Aeternum folder is matched to [SteamGame.appId], opens GameRuntimeActivity.
     * 2. Otherwise opens `steam://rungameid/<appId>` via Intent.ACTION_VIEW.
     * Returns null on success or a user-facing error message when no handler is available.
     */
    fun launchSteamGame(
        context: Context,
        game: SteamGame,
        localMatch: LocalGameMatch? = null
    ): String? {
        if (localMatch != null && localMatch.engine == GameEngine.GAMEMAKER) {
            val intent = Intent(context, GameRuntimeActivity::class.java).apply {
                putExtra(GameRuntimeActivity.EXTRA_GAME_URI, localMatch.entry.uri)
                putExtra(GameRuntimeActivity.EXTRA_GAME_TITLE, localMatch.displayTitle)
                putExtra(GameRuntimeActivity.EXTRA_GAME_BASE_TITLE, localMatch.displayTitle)
                putExtra(GameRuntimeActivity.EXTRA_GAME_ENGINE, localMatch.engine.storageKey)
            }
            if (runCatching { context.startActivity(intent) }.isSuccess) {
                return null
            }
        }
        val steamUriIntent = Intent(Intent.ACTION_VIEW, Uri.parse(game.steamRunUri)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (steamUriIntent.resolveActivity(context.packageManager) != null &&
            runCatching { context.startActivity(steamUriIntent) }.isSuccess
        ) {
            return null
        }
        if (localMatch != null && localMatch.engine == GameEngine.UNITY) {
            return when (
                val outcome = com.cyndyr.crossworlds.pcruntime.UnityPcRuntimeBridge.prepareAndAttemptLaunch(
                    context = context,
                    gameUri = localMatch.entry.uri,
                    gameTitle = localMatch.displayTitle,
                    validation = null,
                    steamAppId = game.appId
                )
            ) {
                is com.cyndyr.crossworlds.pcruntime.UnityLaunchOutcome.ReadyToRun -> null
                is com.cyndyr.crossworlds.pcruntime.UnityLaunchOutcome.NeedsPcRuntime -> outcome.reason
                is com.cyndyr.crossworlds.pcruntime.UnityLaunchOutcome.Blocked -> outcome.reason
            }
        }
        return openSteamUri(context, game.steamRunUri)
    }

    /**
     * Opens a `steam://` URI via ACTION_VIEW. Returns null on success or an error message.
     */
    fun openSteamUri(context: Context, steamUri: String): String? {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(steamUri)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (intent.resolveActivity(context.packageManager) != null) {
            if (runCatching { context.startActivity(intent) }.isSuccess) {
                return null
            }
        }
        return "Steam handler unavailable for $steamUri. Install a compatible Steam launcher or add this game's folder to Aeternum."
    }

    fun getCachedHeaderBitmap(url: String): Bitmap? = headerBitmapCache.get(url)

    fun fetchHeaderBitmap(url: String, fallbackUrl: String? = null): Bitmap? {
        if (url.isBlank()) return null
        headerBitmapCache.get(url)?.let { return it }
        val bmp = downloadBitmap(url) ?: fallbackUrl?.let { downloadBitmap(it) }
        if (bmp != null) {
            headerBitmapCache.put(url, bmp)
        }
        return bmp
    }

    private fun downloadBitmap(rawUrl: String): Bitmap? {
        if (!rawUrl.startsWith("https://")) return null
        return runCatching {
            val conn = (URL(rawUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 7_000
                readTimeout = 7_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Aeternum-Android")
            }
            try {
                if (conn.responseCode !in 200..299) return@runCatching null
                conn.inputStream.use { stream -> BitmapFactory.decodeStream(stream) }
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }

    data class LocalGameMatch(
        val entry: GameEntry,
        val displayTitle: String,
        val engine: GameEngine
    )

    data class BridgeSnapshot(
        val profile: SteamProfile?,
        val games: List<SteamGame>,
        val localMatches: Map<Long, LocalGameMatch>,
        val note: String? = null
    )

    /**
     * Reads cached/local Steam profile + local Aeternum games that already have a
     * matched Steam AppID in AchievementsStore. Performs no network I/O.
     */
    fun loadLocalSnapshot(context: Context): BridgeSnapshot {
        val apiKeyStore = ApiKeyStore(context)
        val steamId64 = apiKeyStore.getSteamId64()
        val initialProfile = if (steamId64.isNotBlank()) {
            SteamProfile(
                steamId64 = steamId64,
                personaName = steamId64
            )
        } else {
            null
        }

        val localEntries = readSavedLibrary(context)
        val gamesByAppId = LinkedHashMap<Long, SteamGame>()
        val localMatches = LinkedHashMap<Long, LocalGameMatch>()

        for (entry in localEntries) {
            val ach = AchievementsStore.load(context, entry.uri)
            val appId = ach.steamAppId?.takeIf { it > 0 }?.toLong() ?: continue
            val profile = GameProfileStore.load(context, entry.uri)
            val stats = GameStatsStore.getGameStats(context, entry.uri)
            val displayTitle = profile.customName.ifBlank {
                ach.steamMatchedName?.takeIf { it.isNotBlank() } ?: entry.title
            }
            val resolvedEngine = profile.resolveEngine(entry.engine)
            localMatches[appId] = LocalGameMatch(
                entry = entry,
                displayTitle = displayTitle,
                engine = resolvedEngine
            )
            gamesByAppId[appId] = SteamGame(
                appId = appId,
                title = displayTitle,
                category = "Aeternum Library",
                playtimeMinutes = (stats.totalPlaytimeMs / 60_000L).toInt().coerceAtLeast(0),
                isOwned = true,
                isRecentlyPlayed = stats.lastPlayedMs > 0L,
                lastLaunchedMillis = stats.lastPlayedMs
            )
        }

        return BridgeSnapshot(
            profile = initialProfile,
            games = gamesByAppId.values.toList(),
            localMatches = localMatches
        )
    }

    /**
     * Enriches [loadLocalSnapshot] using Aeternum's existing Steam Web API key and
     * SteamID64 via `api.steampowered.com` player endpoints only (never Store API).
     * Returns unchanged local snapshot when credentials are missing or unreachable.
     */
    fun loadEnrichedSnapshot(context: Context): BridgeSnapshot {
        val local = loadLocalSnapshot(context)
        val apiKeyStore = ApiKeyStore(context)
        val apiKey = apiKeyStore.getSteamApiKey()
        val steamId64 = apiKeyStore.getSteamId64()
        if (apiKey.isBlank() || steamId64.isBlank()) {
            return local
        }

        var profile = local.profile
        val gamesByAppId = LinkedHashMap<Long, SteamGame>()
        local.games.forEach { gamesByAppId[it.appId] = it }
        val notes = mutableListOf<String>()

        // 1. Fetch player persona name & avatar via ISteamUser/GetPlayerSummaries/v2/
        runCatching {
            val encodedKey = URLEncoder.encode(apiKey, "UTF-8")
            val encodedId = URLEncoder.encode(steamId64, "UTF-8")
            val body = httpGet(
                "https://api.steampowered.com/ISteamUser/GetPlayerSummaries/v2/" +
                    "?key=$encodedKey&steamids=$encodedId"
            )
            val player = JSONObject(body)
                .optJSONObject("response")
                ?.optJSONArray("players")
                ?.optJSONObject(0)
            if (player != null) {
                profile = SteamProfile(
                    steamId64 = steamId64,
                    personaName = player.optString("personaname").ifBlank { steamId64 },
                    avatarUrl = player.optString("avatarfull")
                        .ifBlank { player.optString("avatarmedium") }
                )
            }
        }.onFailure {
            notes.add("Steam profile unavailable")
        }

        // 2. Fetch owned Steam library via IPlayerService/GetOwnedGames/v1/
        runCatching {
            val encodedKey = URLEncoder.encode(apiKey, "UTF-8")
            val encodedId = URLEncoder.encode(steamId64, "UTF-8")
            val body = httpGet(
                "https://api.steampowered.com/IPlayerService/GetOwnedGames/v1/" +
                    "?key=$encodedKey&steamid=$encodedId&include_appinfo=1&include_played_free_games=1"
            )
            val gamesArr = JSONObject(body)
                .optJSONObject("response")
                ?.optJSONArray("games")
            if (gamesArr != null) {
                for (i in 0 until gamesArr.length()) {
                    val obj = gamesArr.optJSONObject(i) ?: continue
                    val appId = obj.optLong("appid", 0L)
                    val name = obj.optString("name", "").trim()
                    if (appId <= 0L || name.isEmpty()) continue
                    val playtimeForever = obj.optInt("playtime_forever", 0).coerceAtLeast(0)
                    val playtime2Weeks = obj.optInt("playtime_2weeks", 0).coerceAtLeast(0)
                    val rtimeLastPlayedSec = obj.optLong("rtime_last_played", 0L).coerceAtLeast(0L)
                    val lastPlayedMs = rtimeLastPlayedSec * 1000L

                    val existing = gamesByAppId[appId]
                    if (existing != null) {
                        gamesByAppId[appId] = existing.copy(
                            playtimeMinutes = maxOf(existing.playtimeMinutes, playtimeForever),
                            isRecentlyPlayed = existing.isRecentlyPlayed || playtime2Weeks > 0,
                            lastLaunchedMillis = maxOf(existing.lastLaunchedMillis, lastPlayedMs)
                        )
                    } else {
                        gamesByAppId[appId] = SteamGame(
                            appId = appId,
                            title = name,
                            category = "Steam Library",
                            playtimeMinutes = playtimeForever,
                            isOwned = true,
                            isRecentlyPlayed = playtime2Weeks > 0,
                            lastLaunchedMillis = lastPlayedMs
                        )
                    }
                }
            }
        }.onFailure {
            notes.add("Owned Steam games unavailable (check API key and Game Details privacy)")
        }

        return BridgeSnapshot(
            profile = profile,
            games = gamesByAppId.values.toList(),
            localMatches = local.localMatches,
            note = notes.takeIf { it.isNotEmpty() }?.joinToString(" · ")
        )
    }

    private fun readSavedLibrary(context: Context): List<GameEntry> {
        val prefs = context.getSharedPreferences("crossworlds_library", Context.MODE_PRIVATE)
        val out = mutableListOf<GameEntry>()
        prefs.getStringSet("games", emptySet())?.forEach { raw ->
            val parts = raw.split("|", limit = 3)
            if (parts.size >= 2) {
                val engine = if (parts.size == 3) {
                    GameEngine.fromStorageKey(parts[2]).let {
                        if (it == GameEngine.UNKNOWN) GameEngine.GAMEMAKER else it
                    }
                } else {
                    GameEngine.GAMEMAKER
                }
                out.add(GameEntry(parts[0], parts[1], engine))
            }
        }
        return out.sortedBy { it.title }
    }

    private fun httpGet(urlStr: String): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "Aeternum-Android")
        }
        return try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.let { s ->
                BufferedReader(InputStreamReader(s, Charsets.UTF_8)).use { it.readText() }
            }.orEmpty()
            if (code !in 200..299) {
                throw IllegalStateException("HTTP $code")
            }
            body
        } finally {
            conn.disconnect()
        }
    }
}
