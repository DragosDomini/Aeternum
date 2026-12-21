
package com.cyndyr.crossworlds.data

import android.content.Context
import android.util.AtomicFile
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
 * Platform-level playtime and launch history tracker.
 *
 * Data remains in:
 * filesDir/stats/library_stats.json
 *
 * Existing statistics are preserved.
 *
 * Session checkpoints use a stable session ID and cumulative duration.
 * Repeated writes for the same session add only the newly elapsed time.
 */
internal object GameStatsStore {

    private const val MAX_RECENT_SESSIONS = 25
    private val lock = Any()

    private fun statsFile(context: Context): File {
        val dir = File(context.filesDir, "stats").apply {
            mkdirs()
        }
        return File(dir, "library_stats.json")
    }

    private fun atomicStatsFile(context: Context): AtomicFile {
        return AtomicFile(statsFile(context))
    }

    private fun safeHash(uri: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(uri.toByteArray())
            .take(8)
            .joinToString("") { "%02x".format(it) }

    /**
     * Records or updates a gameplay session.
     *
     * durationMs must be the cumulative duration for this session,
     * not the duration since the previous checkpoint.
     *
     * Pass the same sessionId for every checkpoint belonging to
     * one continuous gameplay session.
     *
     * Existing callers remain compatible because sessionId has
     * a default value.
     */
    fun recordSession(
        context: Context,
        gameUri: String,
        gameTitle: String,
        startedAtMs: Long,
        durationMs: Long,
        sessionId: String = "$gameUri:$startedAtMs"
    ) {
        if (
            gameUri.isBlank() ||
            sessionId.isBlank() ||
            durationMs < 0L
        ) {
            return
        }

        val safeDuration = durationMs.coerceAtLeast(0L)

        synchronized(lock) {
            val root = loadRaw(context)

            val gamesObject = root.optJSONObject("games")
                ?: JSONObject().also {
                    root.put("games", it)
                }

            val history = root.optJSONArray("history")
                ?: JSONArray()

            var previousDuration = 0L
            var alreadyRecorded = false

            // Find an existing checkpoint for this session.
            for (index in 0 until history.length()) {
                val item = history.optJSONObject(index) ?: continue

                if (item.optString("sessionId") == sessionId) {
                    alreadyRecorded = true
                    previousDuration = item.optLong("durationMs", 0L)
                    break
                }
            }

            // Only add time that has not already been recorded.
            val additionalDuration =
                (safeDuration - previousDuration).coerceAtLeast(0L)

            val gameKey = safeHash(gameUri)
            val existing = gamesObject.optJSONObject(gameKey)
                ?: JSONObject()

            existing.put("uri", gameUri)
            existing.put("title", gameTitle)

            existing.put(
                "totalPlaytimeMs",
                existing.optLong("totalPlaytimeMs", 0L) +
                    additionalDuration
            )

            // A checkpoint must not count as another launch.
            if (!alreadyRecorded) {
                existing.put(
                    "launchCount",
                    existing.optInt("launchCount", 0) + 1
                )
            }

            existing.put(
                "lastPlayedMs",
                maxOf(
                    existing.optLong("lastPlayedMs", 0L),
                    startedAtMs
                )
            )

            existing.put(
                "lastSessionMs",
                maxOf(previousDuration, safeDuration)
            )

            gamesObject.put(gameKey, existing)

            // Put the updated session at the front of history.
            val updatedHistory = JSONArray()

            updatedHistory.put(
                JSONObject().apply {
                    put("sessionId", sessionId)
                    put("uri", gameUri)
                    put("title", gameTitle)
                    put("startedAtMs", startedAtMs)
                    put(
                        "durationMs",
                        maxOf(previousDuration, safeDuration)
                    )
                }
            )

            // Retain all other recent sessions without duplicating
            // the session currently being updated.
            for (index in 0 until history.length()) {
                val item = history.optJSONObject(index) ?: continue

                if (item.optString("sessionId") == sessionId) {
                    continue
                }

                if (updatedHistory.length() >= MAX_RECENT_SESSIONS) {
                    break
                }

                updatedHistory.put(item)
            }

            root.put("history", updatedHistory)

            saveRaw(context, root)
        }
    }

    fun getGameStats(
        context: Context,
        gameUri: String
    ): GameStats {
        synchronized(lock) {
            val root = loadRaw(context)

            val obj = root.optJSONObject("games")
                ?.optJSONObject(safeHash(gameUri))
                ?: return GameStats(
                    gameUri = gameUri,
                    gameTitle = ""
                )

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

            val gamesObject = root.optJSONObject("games")
                ?: JSONObject()

            val perGame = mutableListOf<GameStats>()

            var totalMs = 0L
            var totalLaunches = 0

            val keys = gamesObject.keys()

            while (keys.hasNext()) {
                val key = keys.next()
                val obj = gamesObject.optJSONObject(key) ?: continue

                val stats = GameStats(
                    gameUri = obj.optString("uri"),
                    gameTitle = obj.optString("title", "Game"),
                    totalPlaytimeMs = obj.optLong("totalPlaytimeMs", 0L),
                    launchCount = obj.optInt("launchCount", 0),
                    lastPlayedMs = obj.optLong("lastPlayedMs", 0L),
                    lastSessionMs = obj.optLong("lastSessionMs", 0L)
                )

                totalMs += stats.totalPlaytimeMs
                totalLaunches += stats.launchCount
                perGame.add(stats)
            }

            perGame.sortByDescending {
                it.totalPlaytimeMs
            }

            val recent = mutableListOf<SessionRecord>()
            val history = root.optJSONArray("history") ?: JSONArray()

            for (index in 0 until history.length()) {
                val obj = history.optJSONObject(index) ?: continue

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
        val totalSeconds = (ms / 1000L).coerceAtLeast(0L)

        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L

        return when {
            hours > 0L -> "${hours}h ${minutes}m"
            minutes > 0L -> "${minutes}m ${seconds}s"
            else -> "${seconds}s"
        }
    }

    fun formatTimestamp(ms: Long): String {
        if (ms <= 0L) return "Never"

        return SimpleDateFormat(
            "MMM d, yyyy · h:mm a",
            Locale.US
        ).format(Date(ms))
    }

    private fun loadRaw(context: Context): JSONObject {
        val atomicFile = atomicStatsFile(context)
        val backupFile = File("${atomicFile.baseFile.path}.bak")

        if (!atomicFile.baseFile.exists() && !backupFile.exists()) {
            return JSONObject()
        }

        return try {
            val raw = atomicFile.readFully().toString(Charsets.UTF_8)
            JSONObject(raw)
        } catch (_: Exception) {
            JSONObject()
        }
    }

    /**
     * AtomicFile protects the previous valid statistics file if
     * writing the replacement is interrupted.
     */
    private fun saveRaw(
        context: Context,
        obj: JSONObject
    ) {
        val atomicFile = atomicStatsFile(context)
        var output: java.io.FileOutputStream? = null

        try {
            output = atomicFile.startWrite()

            output.write(
                obj.toString(2).toByteArray(Charsets.UTF_8)
            )

            atomicFile.finishWrite(output)
            output = null
        } catch (exception: Exception) {
            if (output != null) {
                atomicFile.failWrite(output)
            }
            android.util.Log.e("GameStatsStore", "Failed to save library statistics", exception)
        }
    }
}
