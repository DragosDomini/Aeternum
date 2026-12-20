package com.cyndyr.crossworlds.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal data class SessionRecord(
    val gameUri: String,
    val gameTitle: String,
    val startedAtMs: Long,
    val durationMs: Long
)

internal data class GameStats(
    val gameUri: String,
    val gameTitle: String,
    val totalPlaytimeMs: Long = 0L,
    val launchCount: Int = 0,
    val lastPlayedMs: Long = 0L,
    val lastSessionMs: Long = 0L
)

internal data class PlatformStatsSnapshot(
    val totalPlaytimeMs: Long,
    val totalLaunches: Int,
    val perGame: List<GameStats>,
    val recentSessions: List<SessionRecord>
)

/**
 * Platform-level real playtime & launch history tracker stored atomically in
 * filesDir/stats/library_stats.json. Records only genuine runtime sessions.
 */
internal object GameStatsStore {

    private const val MAX_RECENT_SESSIONS = 25
    private val lock = Any()

    private fun statsFile(context: Context): File {
        val dir = File(context.filesDir, "stats").apply { mkdirs() }
        return File(dir, "library_stats.json")
    }

    private fun safeHash(uri: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(uri.toByteArray())
            .take(8)
            .joinToString("") { "%02x".format(it) }

    fun recordSession(
        context: Context,
        gameUri: String,
        gameTitle: String,
        startedAtMs: Long,
        durationMs: Long
    ) {
        if (gameUri.isBlank() || durationMs < 0L) return
        val safeDur = durationMs.coerceAtLeast(1000L)
        synchronized(lock) {
            val root = loadRaw(context)
            val gamesObj = root.optJSONObject("games") ?: JSONObject().also { root.put("games", it) }
            val key = safeHash(gameUri)
            val existing = gamesObj.optJSONObject(key) ?: JSONObject()
            existing.put("uri", gameUri)
            existing.put("title", gameTitle)
            existing.put("totalPlaytimeMs", existing.optLong("totalPlaytimeMs", 0L) + safeDur)
            existing.put("launchCount", existing.optInt("launchCount", 0) + 1)
            existing.put("lastPlayedMs", startedAtMs)
            existing.put("lastSessionMs", safeDur)
            gamesObj.put(key, existing)

            val historyArr = root.optJSONArray("history") ?: JSONArray()
            val newArr = JSONArray()
            newArr.put(JSONObject().apply {
                put("uri", gameUri)
                put("title", gameTitle)
                put("startedAtMs", startedAtMs)
                put("durationMs", safeDur)
            })
            for (i in 0 until minOf(historyArr.length(), MAX_RECENT_SESSIONS - 1)) {
                historyArr.optJSONObject(i)?.let { newArr.put(it) }
            }
            root.put("history", newArr)
            saveRaw(context, root)
        }
    }

    fun getGameStats(context: Context, gameUri: String): GameStats {
        synchronized(lock) {
            val root = loadRaw(context)
            val obj = root.optJSONObject("games")?.optJSONObject(safeHash(gameUri))
                ?: return GameStats(gameUri = gameUri, gameTitle = "")
            return GameStats(
                gameUri = obj.optString("uri", gameUri),
                gameTitle = obj.optString("title", ""),
                totalPlaytimeMs = obj.optLong("totalPlaytimeMs", 0L),
                launchCount = obj.optInt("launchCount", 0),
                lastPlayedMs = obj.optLong("lastPlayedMs", 0L),
                lastSessionMs = obj.optLong("lastSessionMs", 0L)
            )
        }
    }

    fun snapshot(context: Context): PlatformStatsSnapshot {
        synchronized(lock) {
            val root = loadRaw(context)
            val gamesObj = root.optJSONObject("games") ?: JSONObject()
            val perGame = mutableListOf<GameStats>()
            var totalMs = 0L
            var totalLaunches = 0
            val keys = gamesObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val obj = gamesObj.optJSONObject(k) ?: continue
                val gs = GameStats(
                    gameUri = obj.optString("uri"),
                    gameTitle = obj.optString("title", "Game"),
                    totalPlaytimeMs = obj.optLong("totalPlaytimeMs", 0L),
                    launchCount = obj.optInt("launchCount", 0),
                    lastPlayedMs = obj.optLong("lastPlayedMs", 0L),
                    lastSessionMs = obj.optLong("lastSessionMs", 0L)
                )
                totalMs += gs.totalPlaytimeMs
                totalLaunches += gs.launchCount
                perGame.add(gs)
            }
            perGame.sortByDescending { it.totalPlaytimeMs }

            val recent = mutableListOf<SessionRecord>()
            val historyArr = root.optJSONArray("history") ?: JSONArray()
            for (i in 0 until historyArr.length()) {
                val obj = historyArr.optJSONObject(i) ?: continue
                recent.add(
                    SessionRecord(
                        gameUri = obj.optString("uri"),
                        gameTitle = obj.optString("title", "Game"),
                        startedAtMs = obj.optLong("startedAtMs", 0L),
                        durationMs = obj.optLong("durationMs", 0L)
                    )
                )
            }
            return PlatformStatsSnapshot(
                totalPlaytimeMs = totalMs,
                totalLaunches = totalLaunches,
                perGame = perGame,
                recentSessions = recent
            )
        }
    }

    fun formatDuration(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val hours = totalSec / 3600L
        val mins = (totalSec % 3600L) / 60L
        val secs = totalSec % 60L
        return when {
            hours > 0L -> "${hours}h ${mins}m"
            mins > 0L -> "${mins}m ${secs}s"
            else -> "${secs}s"
        }
    }

    fun formatTimestamp(ms: Long): String {
        if (ms <= 0L) return "Never"
        return SimpleDateFormat("MMM d, yyyy · h:mm a", Locale.US).format(Date(ms))
    }

    private fun loadRaw(context: Context): JSONObject {
        val f = statsFile(context)
        if (!f.exists()) return JSONObject()
        return try {
            JSONObject(f.readText(Charsets.UTF_8))
        } catch (_: Exception) {
            JSONObject()
        }
    }

    private fun saveRaw(context: Context, obj: JSONObject) {
        val target = statsFile(context)
        val tmp = File(target.parentFile, "${target.name}.cw_tmp")
        tmp.writeText(obj.toString(2), Charsets.UTF_8)
        if (target.exists()) target.delete()
        tmp.renameTo(target)
    }
}
