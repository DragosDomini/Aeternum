package com.cyndyr.crossworlds.data

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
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
    val manualCount: Int get() = items.count { !it.isSteamOfficial }
    val steamCount: Int get() = items.count { it.isSteamOfficial }
}

internal data class AchievementImportResult(
    val items: List<AchievementItem>,
    val skippedCount: Int,
    val errorMessage: String? = null
)

internal data class AchievementMergeResult(
    val items: List<AchievementItem>,
    val addedCount: Int,
    val updatedCount: Int
)

/**
 * Persists per-game Steam achievements cache AND custom/manual local achievements
 * (for games not on Steam, or offline backup copies of Steam achievements),
 * with thread-safe AtomicFile writes and non-destructive JSON export/import.
 */
internal object AchievementsStore {

    private const val PREFS_NAME = "crossworlds_achievements_prefs"
    private const val KEY_TOASTS_ENABLED = "achievement_toasts_enabled"
    private const val KEY_AUTOSAVE_ENABLED = "achievement_autosave_enabled"
    private const val MAX_BACKUPS_PER_GAME = 10
    private val lock = Any()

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

    fun load(context: Context, gameUri: String): GameAchievementRecord = synchronized(lock) {
        val atomicFile = AtomicFile(recordFile(context, gameUri))
        val backupFile = File("${atomicFile.baseFile.path}.bak")
        if (!atomicFile.baseFile.exists() && !backupFile.exists()) {
            return GameAchievementRecord(null, null, AchievementSource.UNCHECKED, 0L, emptyList())
        }
        return try {
            val raw = atomicFile.readFully().toString(Charsets.UTF_8)
            val obj = JSONObject(raw)
            val arr = obj.optJSONArray("items") ?: obj.optJSONArray("achievements") ?: JSONArray()
            val items = mutableListOf<AchievementItem>()
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { AchievementItem.fromJson(it) }?.let { items.add(it) }
            }
            GameAchievementRecord(
                steamAppId = if (obj.has("steamAppId") && !obj.isNull("steamAppId")) {
                    obj.optInt("steamAppId").takeIf { it > 0 }
                } else null,
                steamMatchedName = obj.optString("steamMatchedName").takeIf { it.isNotBlank() },
                source = AchievementSource.fromKey(obj.optString("source")),
                lastSyncedMs = obj.optLong("lastSyncedMs", 0L).coerceAtLeast(0L),
                items = items
            )
        } catch (_: Exception) {
            runCatching {
                val src = atomicFile.baseFile
                if (src.exists() && src.length() > 0L) {
                    val corruptCopy = File("${src.path}.corrupt")
                    if (!corruptCopy.exists()) {
                        src.copyTo(corruptCopy, overwrite = false)
                    }
                }
            }
            GameAchievementRecord(null, null, AchievementSource.UNCHECKED, 0L, emptyList())
        }
    }

    fun save(
        context: Context,
        gameUri: String,
        record: GameAchievementRecord,
        gameTitleForAutosave: String? = null
    ) {
        synchronized(lock) {
            val obj = JSONObject().apply {
                if (record.steamAppId != null && record.steamAppId > 0) {
                    put("steamAppId", record.steamAppId)
                } else {
                    put("steamAppId", JSONObject.NULL)
                }
                put("steamMatchedName", record.steamMatchedName.orEmpty())
                put("source", record.source.key)
                put("lastSyncedMs", record.lastSyncedMs.coerceAtLeast(0L))
                val arr = JSONArray()
                record.items.forEach { arr.put(it.toJson()) }
                put("items", arr)
            }
            writeAtomic(recordFile(context, gameUri), obj.toString(2))
        }

        if (!gameTitleForAutosave.isNullOrBlank() && isAutosaveEnabled(context) && record.items.isNotEmpty()) {
            createBackupSnapshot(context, gameUri, gameTitleForAutosave)
        }
    }

    fun createBackupSnapshot(context: Context, gameUri: String, gameTitle: String): File? = synchronized(lock) {
        val current = load(context, gameUri)
        if (current.items.isEmpty()) return null
        return try {
            val dir = backupDir(context, gameUri)
            val out = File(dir, "backup_${System.currentTimeMillis()}.json")
            writeAtomic(out, exportJson(gameTitle, current))
            // Keep latest 10 achievement snapshots per game
            dir.listFiles()
                ?.filter { it.isFile && it.name.endsWith(".json") }
                ?.sortedByDescending { it.lastModified() }
                ?.drop(MAX_BACKUPS_PER_GAME)
                ?.forEach { it.delete() }
            out
        } catch (_: Exception) {
            null
        }
    }

    fun listBackupCount(context: Context, gameUri: String): Int = synchronized(lock) {
        backupDir(context, gameUri).listFiles()?.count { it.isFile && it.name.endsWith(".json") } ?: 0
    }

    fun exportJson(gameTitle: String, record: GameAchievementRecord): String = JSONObject().apply {
        put("format", "crossworlds-achievements")
        put("version", 1)
        put("gameTitle", gameTitle)
        put("source", record.source.key)
        if (record.steamAppId != null && record.steamAppId > 0) {
            put("steamAppId", record.steamAppId)
        }
        put("exportedAtMs", System.currentTimeMillis())
        put("manualCount", record.manualCount)
        put("steamCount", record.steamCount)
        val arr = JSONArray()
        record.items.forEach { arr.put(it.toJson()) }
        put("items", arr)
    }.toString(2)

    /**
     * Backward-compatible JSON parser accepting:
     * - Current Crossworlds object format ({ "items": [...] })
     * - Older object format ({ "achievements": [...] })
     * - Bare JSON array ([...])
     */
    fun importJsonDetailed(raw: String): AchievementImportResult {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) {
            return AchievementImportResult(emptyList(), 0, "JSON backup is empty.")
        }
        return try {
            val arr: JSONArray? = when {
                trimmed.startsWith("[") -> JSONArray(trimmed)
                trimmed.startsWith("{") -> {
                    val root = JSONObject(trimmed)
                    root.optJSONArray("items") ?: root.optJSONArray("achievements")
                }
                else -> null
            }
            if (arr == null) {
                return AchievementImportResult(emptyList(), 0, "Missing 'items' array in achievements JSON.")
            }
            val out = mutableListOf<AchievementItem>()
            var skipped = 0
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i)
                if (obj == null) {
                    skipped++
                    continue
                }
                val item = AchievementItem.fromJson(obj)
                if (item != null) {
                    out.add(item)
                } else {
                    skipped++
                }
            }
            if (out.isEmpty()) {
                AchievementImportResult(emptyList(), skipped, "No valid achievement entries found in JSON.")
            } else {
                AchievementImportResult(out, skipped, null)
            }
        } catch (e: Exception) {
            AchievementImportResult(emptyList(), 0, "Invalid JSON syntax: ${e.message ?: "parse error"}")
        }
    }

    fun importJson(raw: String): List<AchievementItem>? {
        val res = importJsonDetailed(raw)
        return res.items.takeIf { it.isNotEmpty() && res.errorMessage == null }
    }

    /**
     * Non-destructively merges imported achievements into existing records by ID:
     * - Existing entries absent from the backup are preserved untouched.
     * - Matching IDs are updated with imported info while preserving unlock timestamp
     *   if an imported unlocked entry has timestamp 0.
     * - Manual entries keep their manual flag unless explicitly matching an official entry.
     */
    fun mergeImportedItems(
        existing: List<AchievementItem>,
        imported: List<AchievementItem>
    ): AchievementMergeResult {
        val byId = LinkedHashMap<String, AchievementItem>()
        existing.forEach { byId[it.id] = it }

        var added = 0
        var updated = 0
        for (imp in imported) {
            val prev = byId[imp.id]
            if (prev == null) {
                byId[imp.id] = imp.copy(
                    unlockTimeSec = if (imp.unlocked) imp.unlockTimeSec.coerceAtLeast(0L) else 0L
                )
                added++
            } else {
                val resolvedUnlocked = imp.unlocked
                val resolvedTime = when {
                    !resolvedUnlocked -> 0L
                    imp.unlockTimeSec > 0L -> imp.unlockTimeSec
                    prev.unlockTimeSec > 0L -> prev.unlockTimeSec
                    else -> 0L
                }
                val resolvedOfficial = prev.isSteamOfficial || imp.isSteamOfficial
                byId[imp.id] = prev.copy(
                    title = imp.title.ifBlank { prev.title },
                    description = imp.description,
                    unlocked = resolvedUnlocked,
                    unlockTimeSec = resolvedTime,
                    isSteamOfficial = resolvedOfficial
                )
                updated++
            }
        }
        return AchievementMergeResult(
            items = byId.values.toList(),
            addedCount = added,
            updatedCount = updated
        )
    }

    /**
     * Merges a Steam achievement schema/progress response into existing local records:
     * - ALL manually created achievements (!isSteamOfficial) are preserved untouched.
     * - Official achievements update title/description from Steam.
     * - Official unlocked state & timestamp update ONLY when Steam progress was
     *   successfully retrieved for that achievement ID; otherwise local progress is preserved.
     * - Previously cached official achievements with unlocked state are preserved if absent
     *   from an incomplete response.
     */
    fun mergeSteamSync(
        existing: List<AchievementItem>,
        fetchedSteam: List<AchievementItem>,
        progressAvailable: Boolean,
        fetchedProgressIds: Set<String>
    ): List<AchievementItem> {
        val existingOfficial = existing.filter { it.isSteamOfficial }.associateBy { it.id }
        val manualItems = existing.filterNot { it.isSteamOfficial }
        val manualIds = manualItems.map { it.id }.toSet()

        val mergedOfficial = LinkedHashMap<String, AchievementItem>()
        for (steamItem in fetchedSteam) {
            // Never overwrite a manually created achievement that happens to share an ID.
            if (steamItem.id in manualIds) continue
            val prev = existingOfficial[steamItem.id]
            val hasFreshProgress = progressAvailable && steamItem.id in fetchedProgressIds
            val unlocked = if (hasFreshProgress) {
                steamItem.unlocked
            } else {
                prev?.unlocked ?: false
            }
            val unlockTime = if (hasFreshProgress) {
                if (steamItem.unlocked) {
                    steamItem.unlockTimeSec.takeIf { it > 0L } ?: prev?.unlockTimeSec ?: 0L
                } else {
                    0L
                }
            } else {
                if (unlocked) prev?.unlockTimeSec ?: 0L else 0L
            }
            mergedOfficial[steamItem.id] = AchievementItem(
                id = steamItem.id,
                title = steamItem.title.ifBlank { prev?.title ?: steamItem.id },
                description = steamItem.description.ifBlank { prev?.description.orEmpty() },
                unlocked = unlocked,
                unlockTimeSec = unlockTime,
                isSteamOfficial = true
            )
        }

        // Keep any previously cached official achievements missing from an incomplete API response.
        for ((id, prev) in existingOfficial) {
            if (id !in mergedOfficial) {
                mergedOfficial[id] = prev
            }
        }

        return mergedOfficial.values.toList() + manualItems
    }

    private fun writeAtomic(target: File, content: String) {
        target.parentFile?.mkdirs()
        val atomicFile = AtomicFile(target)
        var output: FileOutputStream? = null
        try {
            output = atomicFile.startWrite()
            output.write(content.toByteArray(Charsets.UTF_8))
            atomicFile.finishWrite(output)
            output = null
        } catch (e: Exception) {
            if (output != null) {
                atomicFile.failWrite(output)
            }
            throw e
        }
    }
}

