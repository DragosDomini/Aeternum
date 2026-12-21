package com.cyndyr.crossworlds.data

import android.content.Context
import android.net.Uri
import com.cyndyr.crossworlds.runtime.GameRuntimeStaging
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantLock
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

internal data class GameSaveFileInfo(
    val relativePath: String,
    val sizeBytes: Long,
    val lastModifiedMs: Long,
    val sha256Short: String
)

internal data class SaveBackupRecord(
    val id: String,
    val gameKey: String,
    val gameTitle: String,
    val createdAtMs: Long,
    val reason: String,
    val isManual: Boolean,
    val fileCount: Int,
    val totalBytes: Long,
    val treeChecksum: String,
    val archivePath: String,
    val customName: String? = null
)

internal sealed class SaveResult<out T> {
    data class Ok<T>(val value: T) : SaveResult<T>()
    data class Err(val message: String) : SaveResult<Nothing>()
}

/**
 * Per-game save manager with atomic writes, SHA-256 integrity verification,
 * single/per-game/full-collection import & export, and automatic rolling backups
 * (default enabled, default 10 auto backups retained; never deletes manual/sole backup).
 */
internal object SaveManager {

    private const val PREFS_NAME = "crossworlds_save_settings"
    private const val KEY_AUTO_BACKUP = "auto_backup_enabled"
    private const val KEY_RETENTION = "auto_backup_retention"
    private const val DEFAULT_RETENTION = 10
    private const val MAX_ENTRY_BYTES = 32L * 1024L * 1024L
    private const val MAX_TOTAL_BYTES = 128L * 1024L * 1024L
    private const val MAX_ENTRIES = 500

    private val gameLocks = ConcurrentHashMap<String, ReentrantLock>()
    private fun lockGame(gameUri: String): ReentrantLock {
        return gameLocks.computeIfAbsent(gameKey(gameUri)) { ReentrantLock() }
    }

    fun isAutoBackupEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_AUTO_BACKUP, true)

    fun setAutoBackupEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_AUTO_BACKUP, enabled).apply()
    }

    fun getRetentionCount(context: Context): Int =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_RETENTION, DEFAULT_RETENTION).coerceIn(1, 50)

    fun setRetentionCount(context: Context, count: Int) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putInt(KEY_RETENTION, count.coerceIn(1, 50)).apply()
    }

    private fun gameKey(gameUri: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(gameUri.toByteArray())
            .take(8)
            .joinToString("") { "%02x".format(it) }

    private fun backupRootDir(context: Context, gameUri: String): File =
        File(context.filesDir, "save_backups/game_${gameKey(gameUri)}").apply { mkdirs() }

    private fun indexFile(context: Context, gameUri: String): File =
        File(backupRootDir(context, gameUri), "index.json")

    fun listLiveSaves(context: Context, gameUri: String): List<GameSaveFileInfo> {
        val lock = lockGame(gameUri)
        lock.lock()
        try {
            val dir = GameRuntimeStaging.saveDirForGame(context, gameUri)
            if (!dir.exists()) return emptyList()
            return dir.walkTopDown()
                .filter { it.isFile && !it.name.endsWith(".cw_tmp") }
                .map { file ->
                    val rel = file.relativeTo(dir).invariantSeparatorsPath
                    GameSaveFileInfo(
                        relativePath = rel,
                        sizeBytes = file.length(),
                        lastModifiedMs = file.lastModified(),
                        sha256Short = sha256File(file).take(10)
                    )
                }
                .sortedBy { it.relativePath.lowercase() }
                .toList()
        } finally {
            lock.unlock()
        }
    }

    fun listBackups(context: Context, gameUri: String): List<SaveBackupRecord> {
        val lock = lockGame(gameUri)
        lock.lock()
        try {
            val file = indexFile(context, gameUri)
            if (!file.exists()) return emptyList()
            return try {
                val arr = JSONArray(file.readText(Charsets.UTF_8))
                val out = mutableListOf<SaveBackupRecord>()
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val path = obj.optString("archivePath")
                    if (path.isBlank() || !File(path).exists()) continue
                    out.add(
                        SaveBackupRecord(
                            id = obj.optString("id"),
                            gameKey = obj.optString("gameKey"),
                            gameTitle = obj.optString("gameTitle"),
                            createdAtMs = obj.optLong("createdAtMs"),
                            reason = obj.optString("reason", "backup"),
                            isManual = obj.optBoolean("isManual", false),
                            fileCount = obj.optInt("fileCount", 0),
                            totalBytes = obj.optLong("totalBytes", 0L),
                            treeChecksum = obj.optString("treeChecksum"),
                            archivePath = path,
                            customName = obj.optString("customName").takeIf { it.isNotBlank() }
                        )
                    )
                }
                out.sortedByDescending { it.createdAtMs }
            } catch (_: Exception) {
                emptyList()
            }
        } finally {
            lock.unlock()
        }
    }

    private fun saveBackupIndex(context: Context, gameUri: String, records: List<SaveBackupRecord>) {
        val arr = JSONArray()
        records.forEach { r ->
            arr.put(JSONObject().apply {
                put("id", r.id)
                put("gameKey", r.gameKey)
                put("gameTitle", r.gameTitle)
                put("createdAtMs", r.createdAtMs)
                put("reason", r.reason)
                put("isManual", r.isManual)
                put("fileCount", r.fileCount)
                put("totalBytes", r.totalBytes)
                put("treeChecksum", r.treeChecksum)
                put("archivePath", r.archivePath)
                if (!r.customName.isNullOrBlank()) put("customName", r.customName)
            })
        }
        val target = indexFile(context, gameUri)
        val tmp = File(target.parentFile, "${target.name}.cw_tmp")
        tmp.writeText(arr.toString(2), Charsets.UTF_8)
        if (target.exists()) target.delete()
        tmp.renameTo(target)
    }

    /**
     * Creates a verified ZIP snapshot of a game's durable save directory.
     * For automatic backups, skips creation if identical checksum already matches the newest backup.
     */
    fun createBackup(
        context: Context,
        gameUri: String,
        gameTitle: String,
        reason: String,
        isManual: Boolean,
        customName: String? = null
    ): SaveResult<SaveBackupRecord?> {
        val lock = lockGame(gameUri)
        lock.lock()
        try {
            if (!isManual && !isAutoBackupEnabled(context)) {
                return SaveResult.Ok(null)
            }
            val saveDir = GameRuntimeStaging.saveDirForGame(context, gameUri)
            val files = saveDir.walkTopDown()
                .filter { it.isFile && !it.name.endsWith(".cw_tmp") }
                .sortedBy { it.relativeTo(saveDir).invariantSeparatorsPath }
                .toList()
            if (files.isEmpty()) {
                return if (isManual) SaveResult.Err("No save files found for $gameTitle yet.")
                else SaveResult.Ok(null)
            }

            val checksum = computeTreeChecksum(saveDir, files)
            val existing = listBackups(context, gameUri).toMutableList()
            if (!isManual && existing.isNotEmpty() && existing.first().treeChecksum == checksum) {
                return SaveResult.Ok(null)
            }

            val id = "bkp_${System.currentTimeMillis()}"
            val bkpDir = backupRootDir(context, gameUri)
            val tmpZip = File(bkpDir, "$id.zip.cw_tmp")
            val finalZip = File(bkpDir, "$id.zip")
            return try {
                var totalBytes = 0L
                FileOutputStream(tmpZip).use { fos ->
                    ZipOutputStream(fos).use { zip ->
                        val manifest = JSONObject().apply {
                            put("format", "crossworlds-game-save")
                            put("version", 1)
                            put("gameTitle", gameTitle)
                            put("gameKey", gameKey(gameUri))
                            put("createdAtMs", System.currentTimeMillis())
                            put("checksum", checksum)
                        }
                        writeJsonEntry(zip, ".cw_save_manifest.json", manifest)
                        files.forEach { f ->
                            val rel = f.relativeTo(saveDir).invariantSeparatorsPath
                            zip.putNextEntry(ZipEntry(rel))
                            f.inputStream().use { it.copyTo(zip) }
                            zip.closeEntry()
                            totalBytes += f.length()
                        }
                    }
                }
                if (!verifyZipIntegrity(tmpZip)) {
                    tmpZip.delete()
                    return SaveResult.Err("Backup integrity verification failed.")
                }
                if (!tmpZip.renameTo(finalZip)) {
                    tmpZip.delete()
                    return SaveResult.Err("Could not finalize backup archive.")
                }

                val record = SaveBackupRecord(
                    id = id,
                    gameKey = gameKey(gameUri),
                    gameTitle = gameTitle,
                    createdAtMs = System.currentTimeMillis(),
                    reason = reason,
                    isManual = isManual,
                    fileCount = files.size,
                    totalBytes = totalBytes,
                    treeChecksum = checksum,
                    archivePath = finalZip.absolutePath,
                    customName = customName?.takeIf { it.isNotBlank() }
                )
                existing.add(0, record)
                pruneAutoBackups(existing, getRetentionCount(context))
                saveBackupIndex(context, gameUri, existing)
                SaveResult.Ok(record)
            } catch (e: Exception) {
                tmpZip.delete()
                SaveResult.Err(e.message ?: "Backup failed.")
            }
        } finally {
            lock.unlock()
        }
    }

    private fun pruneAutoBackups(records: MutableList<SaveBackupRecord>, maxAuto: Int) {
        if (records.size <= 1) return
        val autoIndices = records.mapIndexedNotNull { idx, r -> if (!r.isManual) idx else null }
        if (autoIndices.size <= maxAuto) return
        val toDrop = autoIndices.drop(maxAuto).sortedDescending()
        for (idx in toDrop) {
            if (records.size <= 1) break // Never delete sole remaining backup
            val r = records.removeAt(idx)
            File(r.archivePath).delete()
        }
    }

    fun deleteBackup(context: Context, gameUri: String, backupId: String): SaveResult<Unit> {
        val lock = lockGame(gameUri)
        lock.lock()
        try {
            val list = listBackups(context, gameUri).toMutableList()
            val idx = list.indexOfFirst { it.id == backupId }
            if (idx < 0) return SaveResult.Err("Backup not found.")
            val removed = list.removeAt(idx)
            File(removed.archivePath).delete()
            saveBackupIndex(context, gameUri, list)
            return SaveResult.Ok(Unit)
        } finally {
            lock.unlock()
        }
    }

    fun renameBackup(context: Context, gameUri: String, backupId: String, newName: String): SaveResult<Unit> {
        val lock = lockGame(gameUri)
        lock.lock()
        try {
            val list = listBackups(context, gameUri).toMutableList()
            val idx = list.indexOfFirst { it.id == backupId }
            if (idx < 0) return SaveResult.Err("Backup not found.")
            val record = list[idx]
            if (!record.isManual) {
                return SaveResult.Err("Automatic backups cannot be renamed.")
            }
            val cleanName = newName.trim().take(40)
            if (cleanName.isBlank()) {
                return SaveResult.Err("Backup name cannot be blank.")
            }
            list[idx] = record.copy(customName = cleanName)
            saveBackupIndex(context, gameUri, list)
            return SaveResult.Ok(Unit)
        } finally {
            lock.unlock()
        }
    }

    fun exportSingleLiveSave(
        context: Context,
        gameUri: String,
        relativePath: String,
        destinationUri: Uri
    ): SaveResult<Unit> {
        val lock = lockGame(gameUri)
        lock.lock()
        try {
            val saveDir = GameRuntimeStaging.saveDirForGame(context, gameUri)
            val file = File(saveDir, relativePath).canonicalFile
            if (!file.path.startsWith(saveDir.canonicalPath + File.separator) || !file.exists() || !file.isFile) {
                return SaveResult.Err("Save file not found.")
            }
            val out = context.contentResolver.openOutputStream(destinationUri)
                ?: return SaveResult.Err("Could not open destination.")
            out.use { fos ->
                file.inputStream().use { it.copyTo(fos) }
            }
            return SaveResult.Ok(Unit)
        } catch (e: Exception) {
            return SaveResult.Err(e.message ?: "Export failed.")
        } finally {
            lock.unlock()
        }
    }

    fun deleteLiveSave(
        context: Context,
        gameUri: String,
        gameTitle: String,
        relativePath: String
    ): SaveResult<Unit> {
        val lock = lockGame(gameUri)
        lock.lock()
        try {
            createBackup(context, gameUri, gameTitle, reason = "pre-delete-save", isManual = false)
            val saveDir = GameRuntimeStaging.saveDirForGame(context, gameUri)
            val file = File(saveDir, relativePath).canonicalFile
            if (!file.path.startsWith(saveDir.canonicalPath + File.separator) || !file.exists()) {
                return SaveResult.Err("Save file not found.")
            }
            if (file.delete()) {
                return SaveResult.Ok(Unit)
            } else {
                return SaveResult.Err("Could not delete save file.")
            }
        } catch (e: Exception) {
            return SaveResult.Err(e.message ?: "Deletion failed.")
        } finally {
            lock.unlock()
        }
    }

    /**
     * Restores a backup archive atomically after taking an automatic safety backup of current saves.
     */
    fun restoreBackup(
        context: Context,
        gameUri: String,
        gameTitle: String,
        record: SaveBackupRecord
    ): SaveResult<Int> {
        val lock = lockGame(gameUri)
        lock.lock()
        try {
            val archive = File(record.archivePath)
            if (!archive.exists()) return SaveResult.Err("Backup archive is missing.")
            if (!verifyZipIntegrity(archive)) return SaveResult.Err("Backup archive failed integrity check.")

            // Always take a safety snapshot before replacing live saves (reentrant lock on same thread)
            createBackup(context, gameUri, gameTitle, reason = "pre-restore", isManual = false)

            return archive.inputStream().use { stream ->
                extractSavesAtomically(context, gameUri, stream)
            }
        } finally {
            lock.unlock()
        }
    }

    fun exportSingleGameSaves(
        context: Context,
        gameUri: String,
        gameTitle: String,
        destinationUri: Uri
    ): SaveResult<Int> {
        val lock = lockGame(gameUri)
        lock.lock()
        try {
            val saveDir = GameRuntimeStaging.saveDirForGame(context, gameUri)
            val files = saveDir.walkTopDown()
                .filter { it.isFile && !it.name.endsWith(".cw_tmp") }
                .toList()
            if (files.isEmpty()) return SaveResult.Err("No save files to export for $gameTitle.")
            return try {
                val out = context.contentResolver.openOutputStream(destinationUri)
                    ?: return SaveResult.Err("Could not open export destination.")
                out.use { raw ->
                    ZipOutputStream(raw).use { zip ->
                        val manifest = JSONObject().apply {
                            put("format", "crossworlds-game-save")
                            put("version", 1)
                            put("gameTitle", gameTitle)
                            put("gameKey", gameKey(gameUri))
                            put("createdAtMs", System.currentTimeMillis())
                        }
                        writeJsonEntry(zip, ".cw_save_manifest.json", manifest)
                        files.forEach { f ->
                            val rel = f.relativeTo(saveDir).invariantSeparatorsPath
                            zip.putNextEntry(ZipEntry(rel))
                            f.inputStream().use { it.copyTo(zip) }
                            zip.closeEntry()
                        }
                    }
                }
                SaveResult.Ok(files.size)
            } catch (e: Exception) {
                SaveResult.Err(e.message ?: "Export failed.")
            }
        } finally {
            lock.unlock()
        }
    }

    fun exportCollectionSaves(
        context: Context,
        games: List<Pair<String, String>>, // Pair(title, uri)
        destinationUri: Uri
    ): SaveResult<Pair<Int, Int>> {
        return try {
            val out = context.contentResolver.openOutputStream(destinationUri)
                ?: return SaveResult.Err("Could not open export destination.")
            var exportedGames = 0
            var exportedFiles = 0
            out.use { raw ->
                ZipOutputStream(raw).use { zip ->
                    val gamesArr = JSONArray()
                    games.forEach { (title, uri) ->
                        val gameLock = lockGame(uri)
                        gameLock.lock()
                        try {
                            val dir = GameRuntimeStaging.saveDirForGame(context, uri)
                            val files = dir.walkTopDown().filter { it.isFile && !it.name.endsWith(".cw_tmp") }.toList()
                            if (files.isNotEmpty()) {
                                val key = gameKey(uri)
                                gamesArr.put(JSONObject().apply {
                                    put("title", title)
                                    put("gameKey", key)
                                    put("fileCount", files.size)
                                })
                                files.forEach { f ->
                                    val rel = f.relativeTo(dir).invariantSeparatorsPath
                                    zip.putNextEntry(ZipEntry("games/$key/$rel"))
                                    f.inputStream().use { it.copyTo(zip) }
                                    zip.closeEntry()
                                    exportedFiles++
                                }
                                exportedGames++
                            }
                        } finally {
                            gameLock.unlock()
                        }
                    }
                    val manifest = JSONObject().apply {
                        put("format", "crossworlds-save-collection")
                        put("version", 1)
                        put("createdAtMs", System.currentTimeMillis())
                        put("games", gamesArr)
                    }
                    writeJsonEntry(zip, ".cw_collection_manifest.json", manifest)
                }
            }
            if (exportedFiles == 0) {
                SaveResult.Err("No game saves found to export.")
            } else {
                SaveResult.Ok(exportedGames to exportedFiles)
            }
        } catch (e: Exception) {
            SaveResult.Err(e.message ?: "Collection export failed.")
        }
    }

    /**
     * Imports either a ZIP archive of saves OR an individual raw save file (e.g. file0, undertale.ini)
     * preserving the original filename and taking a safety backup before overwriting.
     */
    fun importSaveUri(
        context: Context,
        gameUri: String,
        gameTitle: String,
        sourceUri: Uri,
        fallbackFileName: String
    ): SaveResult<Int> {
        val lock = lockGame(gameUri)
        lock.lock()
        try {
            createBackup(context, gameUri, gameTitle, reason = "pre-import", isManual = false)
            val isZip = fallbackFileName.lowercase().endsWith(".zip") ||
                (context.contentResolver.getType(sourceUri)?.contains("zip") == true)
            return try {
                val stream = context.contentResolver.openInputStream(sourceUri)
                    ?: return SaveResult.Err("Could not read selected file.")
                stream.use { input ->
                    if (isZip) {
                        extractSavesAtomically(context, gameUri, input)
                    } else {
                        val safeName = File(fallbackFileName).name.takeIf { it.isNotBlank() && !it.contains("..") }
                            ?: return SaveResult.Err("Invalid save filename.")
                        val saveDir = GameRuntimeStaging.saveDirForGame(context, gameUri)
                        val tmp = File(saveDir, "$safeName.cw_tmp")
                        val dest = File(saveDir, safeName)
                        FileOutputStream(tmp).use { out ->
                            input.copyTo(out)
                            out.fd.sync()
                        }
                        if (!replaceAtomically(tmp, dest)) {
                            tmp.delete()
                            return SaveResult.Err("Could not write imported save file.")
                        }
                        SaveResult.Ok(1)
                    }
                }
            } catch (e: Exception) {
                SaveResult.Err(e.message ?: "Import failed.")
            }
        } finally {
            lock.unlock()
        }
    }

    private fun extractSavesAtomically(
        context: Context,
        gameUri: String,
        input: java.io.InputStream
    ): SaveResult<Int> {
        val stageDir = File(context.cacheDir, "save_stage_${System.currentTimeMillis()}").apply { mkdirs() }
        return try {
            val canonicalStage = stageDir.canonicalFile
            var count = 0
            var total = 0L
            val buf = ByteArray(8192)
            ZipInputStream(input).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (entry.isDirectory) {
                        zip.closeEntry()
                        continue
                    }
                    val name = entry.name
                    if (name == ".cw_save_manifest.json" || name.startsWith("/") || name.contains("\\") || name.contains("..")) {
                        zip.closeEntry()
                        continue
                    }
                    count++
                    if (count > MAX_ENTRIES) return SaveResult.Err("Save archive has too many files.")
                    val outFile = File(stageDir, name).canonicalFile
                    if (!outFile.path.startsWith(canonicalStage.path + File.separator)) {
                        return SaveResult.Err("Archive contains unsafe path.")
                    }
                    outFile.parentFile?.mkdirs()
                    var entryBytes = 0L
                    FileOutputStream(outFile).use { fos ->
                        while (true) {
                            val r = zip.read(buf)
                            if (r == -1) break
                            entryBytes += r
                            total += r
                            if (entryBytes > MAX_ENTRY_BYTES || total > MAX_TOTAL_BYTES) {
                                return SaveResult.Err("Save archive exceeds size limit.")
                            }
                            fos.write(buf, 0, r)
                        }
                    }
                    zip.closeEntry()
                }
            }
            val extracted = stageDir.walkTopDown().filter { it.isFile }.toList()
            if (extracted.isEmpty()) return SaveResult.Err("No save files found inside archive.")

            val targetDir = GameRuntimeStaging.saveDirForGame(context, gameUri)
            extracted.forEach { src ->
                val rel = src.relativeTo(stageDir).invariantSeparatorsPath
                val dest = File(targetDir, rel)
                dest.parentFile?.mkdirs()
                val tmp = File(dest.parentFile, "${dest.name}.cw_tmp")
                src.inputStream().use { i ->
                    FileOutputStream(tmp).use { o ->
                        i.copyTo(o)
                        o.fd.sync()
                    }
                }
                if (!replaceAtomically(tmp, dest)) {
                    tmp.delete()
                    return SaveResult.Err("Could not replace save file: ${dest.name}")
                }
            }
            SaveResult.Ok(extracted.size)
        } catch (e: Exception) {
            SaveResult.Err(e.message ?: "Failed to extract save archive.")
        } finally {
            stageDir.deleteRecursively()
        }
    }

    private fun replaceAtomically(tmp: File, dest: File): Boolean {
        if (tmp.renameTo(dest)) return true
        val backup = File(dest.parentFile, "${dest.name}.cw_bak")
        val hadDest = dest.exists()
        if (hadDest) {
            if (backup.exists()) backup.delete()
            if (!dest.renameTo(backup)) return false
        }
        return if (tmp.renameTo(dest)) {
            backup.delete()
            true
        } else {
            if (hadDest) backup.renameTo(dest)
            false
        }
    }

    private fun verifyZipIntegrity(file: File): Boolean {
        return try {
            val buf = ByteArray(8192)
            file.inputStream().use { raw ->
                ZipInputStream(raw).use { zip ->
                    var entries = 0
                    while (true) {
                        val e = zip.nextEntry ?: break
                        entries++
                        if (!e.isDirectory) {
                            while (zip.read(buf) != -1) {
                                // Drain to verify CRC & deflate stream integrity
                            }
                        }
                        zip.closeEntry()
                    }
                    entries > 0
                }
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun computeTreeChecksum(root: File, files: List<File>): String {
        val md = MessageDigest.getInstance("SHA-256")
        files.forEach { f ->
            md.update(f.relativeTo(root).invariantSeparatorsPath.toByteArray(Charsets.UTF_8))
            md.update(0.toByte())
            f.inputStream().use { stream ->
                val buf = ByteArray(8192)
                while (true) {
                    val r = stream.read(buf)
                    if (r == -1) break
                    md.update(buf, 0, r)
                }
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun sha256File(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { stream ->
            val buf = ByteArray(8192)
            while (true) {
                val r = stream.read(buf)
                if (r == -1) break
                md.update(buf, 0, r)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun writeJsonEntry(zip: ZipOutputStream, name: String, json: JSONObject) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(json.toString(2).toByteArray(Charsets.UTF_8))
        zip.closeEntry()
    }

    fun formatBytes(bytes: Long): String = when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> "${"%.1f".format(bytes / 1024.0)} KB"
        else -> "${"%.2f".format(bytes / (1024.0 * 1024.0))} MB"
    }

    fun formatTime(ms: Long): String =
        SimpleDateFormat("MMM d, HH:mm", Locale.US).format(Date(ms))
}
