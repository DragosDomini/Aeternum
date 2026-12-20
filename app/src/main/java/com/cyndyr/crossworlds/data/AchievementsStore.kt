package com.cyndyr.crossworlds.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

internal enum class AchievementSource(val key: String, val label: String) {
    UNCHECKED("unchecked", "Not checked"),
    STEAM("steam", "Steam"),
    BACKUP("backup", "Local Backup");

    companion object {
        fun fromKey(key: String?): AchievementSource =
            entries.firstOrNull { it.key == key } ?: UNCHECKED
    }
}

internal data class GameAchievementRecord(
    val steamAppId: Int?,
    val steamMatchedName: String?,
    val source: AchievementSource,
    val lastSyncedMs: Long,
    val items: List<AchievementItem>
) {
    val unlockedCount: Int get() = items.count { it.unlocked }
}

/**
 * Persists per-game Steam achievements cache AND custom/backup local achievements
 * (for games not on Steam, or offline backup copies of Steam achievements),
 * with atomic writes and JSON export/import.
 */
internal object AchievementsStore {

    private const val PREFS_NAME = "crossworlds_achievements_prefs"
    private const val KEY_TOASTS_ENABLED = "achievement_toasts_enabled"
    private const val KEY_AUTOSAVE_ENABLED = "achievement_autosave_enabled"

    fun isToastsEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_TOASTS_ENABLED, true)

    fun setToastsEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_TOASTS_ENABLED, enabled).apply()
    }

    fun isAutosaveEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_AUTOSAVE_ENABLED, true)

    fun setAutosaveEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_AUTOSAVE_ENABLED, enabled).apply()
    }

    private fun gameKey(gameUri: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(gameUri.toByteArray())
            .take(8)
            .joinToString("") { "%02x".format(it) }

    private fun dir(context: Context): File =
        File(context.filesDir, "achievements").apply { mkdirs() }

    private fun recordFile(context: Context, gameUri: String): File =
        File(dir(context), "game_${gameKey(gameUri)}.json")

    private fun backupDir(context: Context, gameUri: String): File =
        File(context.filesDir, "achievement_backups/game_${gameKey(gameUri)}").apply { mkdirs() }

    fun load(context: Context, gameUri: String): GameAchievementRecord {
        val file = recordFile(context, gameUri)
        if (!file.exists()) {
            return GameAchievementRecord(null, null, AchievementSource.UNCHECKED, 0L, emptyList())
        }
        return try {
            val obj = JSONObject(file.readText(Charsets.UTF_8))
            val arr = obj.optJSONArray("items") ?: JSONArray()
            val items = mutableListOf<AchievementItem>()
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { AchievementItem.fromJson(it) }?.let { items.add(it) }
            }
            GameAchievementRecord(
                steamAppId = if (obj.has("steamAppId") && !obj.isNull("steamAppId")) obj.optInt("steamAppId") else null,
                steamMatchedName = obj.optString("steamMatchedName").takeIf { it.isNotBlank() },
                source = AchievementSource.fromKey(obj.optString("source")),
                lastSyncedMs = obj.optLong("lastSyncedMs", 0L),
                items = items
            )
        } catch (_: Exception) {
            GameAchievementRecord(null, null, AchievementSource.UNCHECKED, 0L, emptyList())
        }
    }

    fun save(
        context: Context,
        gameUri: String,
        record: GameAchievementRecord,
        gameTitleForAutosave: String? = null
    ) {
        val obj = JSONObject().apply {
            if (record.steamAppId != null) put("steamAppId", record.steamAppId) else put("steamAppId", JSONObject.NULL)
            put("steamMatchedName", record.steamMatchedName.orEmpty())
            put("source", record.source.key)
            put("lastSyncedMs", record.lastSyncedMs)
            val arr = JSONArray()
            record.items.forEach { arr.put(it.toJson()) }
            put("items", arr)
        }
        val target = recordFile(context, gameUri)
        val tmp = File(target.parentFile, "${target.name}.cw_tmp")
        tmp.writeText(obj.toString(2), Charsets.UTF_8)
        if (target.exists()) target.delete()
        tmp.renameTo(target)

        if (!gameTitleForAutosave.isNullOrBlank() && isAutosaveEnabled(context) && record.items.isNotEmpty()) {
            createBackupSnapshot(context, gameUri, gameTitleForAutosave)
        }
    }

    fun createBackupSnapshot(context: Context, gameUri: String, gameTitle: String): File? {
        val current = load(context, gameUri)
        if (current.items.isEmpty()) return null
        return try {
            val out = File(backupDir(context, gameUri), "backup_${System.currentTimeMillis()}.json")
            out.writeText(exportJson(gameTitle, current), Charsets.UTF_8)
            // Keep latest 10 achievement snapshots per game
            backupDir(context, gameUri).listFiles()
                ?.filter { it.isFile && it.name.endsWith(".json") }
                ?.sortedByDescending { it.lastModified() }
                ?.drop(10)
                ?.forEach { it.delete() }
            out
        } catch (_: Exception) {
            null
        }
    }

    fun listBackupCount(context: Context, gameUri: String): Int =
        backupDir(context, gameUri).listFiles()?.count { it.isFile && it.name.endsWith(".json") } ?: 0

    fun exportJson(gameTitle: String, record: GameAchievementRecord): String = JSONObject().apply {
        put("format", "crossworlds-achievements")
        put("version", 1)
        put("gameTitle", gameTitle)
        put("source", record.source.key)
        if (record.steamAppId != null) put("steamAppId", record.steamAppId)
        put("exportedAtMs", System.currentTimeMillis())
        val arr = JSONArray()
        record.items.forEach { arr.put(it.toJson()) }
        put("items", arr)
    }.toString(2)

    fun importJson(raw: String): List<AchievementItem>? {
        return try {
            val root = JSONObject(raw)
            val arr = root.optJSONArray("items") ?: return null
            val out = mutableListOf<AchievementItem>()
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { AchievementItem.fromJson(it) }?.let { out.add(it) }
            }
            if (out.isEmpty()) null else out
        } catch (_: Exception) {
            null
        }
    }
}
