package com.cyndyr.crossworlds.runtime

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.cyndyr.crossworlds.data.GameEngine
import com.cyndyr.crossworlds.data.SafeFileOps
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

internal data class StagedGameResult(
    val stagedDir: File,
    val primaryDataPath: String,
    val durableSaveDir: File,
    val engine: GameEngine,
    val filesCopied: Int = 0,
    val filesSkipped: Int = 0
)

/**
 * Safely stages user-imported game files (GameMaker data.win/unx/audiogroups, Deltarune
 * chapter*_windows/, mus/, lang/, or Unity *_Data) into app-private cache storage for
 * read-only runtime access, while allocating a durable persistent directory in
 * filesDir/saves/game_<hash>/ for game saves and user configuration.
 */
internal object GameRuntimeStaging {

    private val GM_DATA_FILES = setOf("data.win", "game.unx", "game.droid", "game.ios", "options.ini")

    private val GM_INCLUDE_EXTENSIONS = setOf(
        "win", "unx", "droid", "ios", "ini", "dat",
        "ogg", "wav", "mp3", "flac",
        "json", "txt", "cfg", "xml", "csv", "bin",
        "font", "ttf", "otf", "png", "jpg", "jpeg", "bmp", "gif",
        "shader", "glsl", "lang", "str", "loc"
    )

    private val GM_SKIP_EXTENSIONS = setOf("exe", "dll", "pdb", "so", "dylib", "app", "msi", "bat", "sh")
    private val GM_SKIP_DIRS = setOf("__macosx", ".git", "directx", "redist", "_commonredist")

    fun saveDirForGame(context: Context, treeUriString: String): File {
        val gameHash = safeKey(treeUriString)
        return File(context.filesDir, "saves/game_$gameHash").apply { mkdirs() }
    }

    fun stagedDirForGame(context: Context, treeUriString: String): File {
        val stagingRoot = File(context.cacheDir, "runtime_staging").apply { mkdirs() }
        val gameHash = safeKey(treeUriString)
        return File(stagingRoot, "game_$gameHash")
    }

    private val DELTARUNE_CHAPTER_DIR_REGEX = Regex("""^(?:chapter|ch)[\s_-]?([1-9])\b""", RegexOption.IGNORE_CASE)
    private val GM_DATA_NAMES = setOf("data.win", "game.unx", "game.droid", "game.ios")

    fun isDeltaruneTitle(title: String): Boolean =
        title.contains("deltarune", ignoreCase = true)

    fun detectAvailableDeltaruneChaptersFromCache(context: Context, treeUriString: String): Set<Int> {
        val found = mutableSetOf<Int>()
        val stagedDir = stagedDirForGame(context, treeUriString)
        if (stagedDir.exists() && stagedDir.isDirectory) {
            stagedDir.listFiles()?.forEach { child ->
                if (!child.isDirectory) return@forEach
                val chNum = DELTARUNE_CHAPTER_DIR_REGEX.find(child.name)?.groupValues?.getOrNull(1)?.toIntOrNull()
                    ?: return@forEach
                val hasData = child.listFiles()?.any { f -> f.isFile && f.name.lowercase() in GM_DATA_NAMES } == true
                if (hasData) found.add(chNum)
            }
        }
        return found
    }

    fun detectAvailableDeltaruneChapters(context: Context, treeUriString: String): Set<Int> {
        val found = detectAvailableDeltaruneChaptersFromCache(context, treeUriString).toMutableSet()
        if (found.isNotEmpty()) return found

        // Fallback: inspect top-level folder names via SAF tree cursor
        try {
            val treeUri = Uri.parse(treeUriString)
            if (!DocumentsContract.isTreeUri(treeUri)) return found
            val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, rootDocId)
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE
            )
            context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val nameCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                while (cursor.moveToNext()) {
                    if (nameCol < 0 || mimeCol < 0) continue
                    val mime = cursor.getString(mimeCol) ?: continue
                    if (mime != DocumentsContract.Document.MIME_TYPE_DIR) continue
                    val name = cursor.getString(nameCol) ?: continue
                    DELTARUNE_CHAPTER_DIR_REGEX.find(name)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let {
                        found.add(it)
                    }
                }
            }
        } catch (_: Exception) {
        }
        return found
    }

    fun folderDisplayName(treeUriString: String): String {
        return try {
            val treeUri = Uri.parse(treeUriString)
            val docId = DocumentsContract.getTreeDocumentId(treeUri)
            docId.substringAfterLast('/').substringAfterLast(':').ifBlank { "Selected folder" }
        } catch (_: Exception) {
            "Selected folder"
        }
    }

    /**
     * Searches an individual user-picked chapter SAF folder (root or up to depth 2)
     * for a launchable GameMaker data file and returns its filename, or null if absent.
     */
    fun findGameMakerDataFileInTree(
        context: Context,
        treeUri: Uri,
        parentDocId: String = DocumentsContract.getTreeDocumentId(treeUri),
        depth: Int = 0
    ): String? {
        if (depth > 2) return null
        val subDirs = mutableListOf<String>()
        try {
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE
            )
            context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                while (cursor.moveToNext()) {
                    if (idCol < 0 || nameCol < 0) continue
                    val childId = cursor.getString(idCol) ?: continue
                    val name = cursor.getString(nameCol) ?: continue
                    val mime = if (mimeCol >= 0) cursor.getString(mimeCol) else null
                    val lower = name.lowercase()
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        if (depth < 2 && lower !in GM_SKIP_DIRS) subDirs.add(childId)
                    } else if (lower in GM_DATA_NAMES) {
                        return name
                    }
                }
            }
        } catch (_: Exception) {
            return null
        }
        for (subId in subDirs) {
            val match = findGameMakerDataFileInTree(context, treeUri, subId, depth + 1)
            if (match != null) return match
        }
        return null
    }

    fun stageGameFiles(
        context: Context,
        treeUriString: String,
        engine: GameEngine,
        targetChapterNumber: Int? = null,
        chapterTreeUriString: String? = null,
        chapterDocId: String? = null,
        onProgress: ((label: String, copied: Int, skipped: Int) -> Unit)? = null
    ): StagedGameResult? {
        return try {
            val durableSaveDir = saveDirForGame(context, treeUriString)
            if (!chapterTreeUriString.isNullOrBlank()) {
                val chapterUri = Uri.parse(chapterTreeUriString)
                val chapterRootId = chapterDocId?.takeIf { it.isNotBlank() }
                    ?: DocumentsContract.getTreeDocumentId(chapterUri)
                val chLabel = targetChapterNumber?.let { "chapter_$it" } ?: "chapter"
                val keySource = if (!chapterDocId.isNullOrBlank()) "$chapterTreeUriString#$chapterDocId" else chapterTreeUriString
                val chapterStageDir = File(
                    stagedDirForGame(context, treeUriString),
                    "${chLabel}_${safeKey(keySource)}"
                ).apply { mkdirs() }
                val (copied, skipped) = stageSubtree(
                    context = context,
                    treeUri = chapterUri,
                    parentDocId = chapterRootId,
                    targetDir = chapterStageDir,
                    engine = engine,
                    relPrefix = if (!chapterDocId.isNullOrBlank()) {
                        chapterDocId.substringAfterLast('/').substringAfterLast(':').ifBlank { "chapter" }
                    } else {
                        folderDisplayName(chapterTreeUriString)
                    },
                    onProgress = onProgress
                )
                val primaryPath = SafeFileOps.collectRegularFiles(chapterStageDir, maxDepth = 3) { f ->
                    f.name.lowercase() in GM_DATA_NAMES
                }
                    .sortedWith(
                        compareBy<File>(
                            { it.relativeTo(chapterStageDir).path.count { c -> c == File.separatorChar } },
                            { it.absolutePath.lowercase() }
                        )
                    )
                    .firstOrNull()?.absolutePath
                if (primaryPath == null) {
                    ButterscotchRuntimeStatus.recordError(
                        "No launchable GameMaker data file (data.win/game.unx/game.droid/game.ios) found in the selected chapter folder."
                    )
                    return null
                }
                ButterscotchRuntimeStatus.log(
                    "Staged custom chapter folder: copied=$copied, cached=$skipped, primary=${File(primaryPath).name}"
                )
                return StagedGameResult(
                    stagedDir = chapterStageDir,
                    primaryDataPath = primaryPath,
                    durableSaveDir = durableSaveDir,
                    engine = engine,
                    filesCopied = copied,
                    filesSkipped = skipped
                )
            }

            val treeUri = Uri.parse(treeUriString)
            val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
            val stagedDir = stagedDirForGame(context, treeUriString).apply { mkdirs() }

            val resolver = context.contentResolver
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, rootDocId)
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE
            )

            var primaryPath: String? = null
            var copiedCount = 0
            var skippedCount = 0

            resolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val sizeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)

                while (cursor.moveToNext()) {
                    if (idCol < 0 || nameCol < 0) continue
                    val childId = cursor.getString(idCol) ?: continue
                    val name = cursor.getString(nameCol) ?: continue
                    val mime = if (mimeCol >= 0) cursor.getString(mimeCol) else null
                    val size = if (sizeCol >= 0 && !cursor.isNull(sizeCol)) cursor.getLong(sizeCol) else -1L
                    val lower = name.lowercase()

                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        val shouldRecurse = when (engine) {
                            GameEngine.UNITY -> true
                            GameEngine.GAMEMAKER -> lower !in GM_SKIP_DIRS
                            else -> lower !in GM_SKIP_DIRS
                        }
                        if (shouldRecurse) {
                            val subDir = File(stagedDir, name).apply { mkdirs() }
                            val (c, s) = stageSubtree(context, treeUri, childId, subDir, engine, name, onProgress)
                            copiedCount += c
                            skippedCount += s
                        }
                        continue
                    }

                    val shouldStage = shouldStageRootFile(lower, engine)
                    if (!shouldStage) continue

                    val outFile = File(stagedDir, name)
                    if (isAlreadyStaged(outFile, size)) {
                        skippedCount++
                        onProgress?.invoke(name, copiedCount, skippedCount)
                    } else {
                        val childUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId)
                        if (copySafFileAtomic(resolver, childUri, outFile)) {
                            copiedCount++
                            onProgress?.invoke(name, copiedCount, skippedCount)
                        }
                    }

                    if (lower == "data.win" || lower == "game.unx" || lower == "game.droid" || lower == "game.ios" ||
                        lower == "globalgamemanagers" || lower == "maindata"
                    ) {
                        // Prefer root-level data.win / game.unx over any other root match
                        if (primaryPath == null || lower == "data.win" || lower == "game.unx") {
                            primaryPath = outFile.absolutePath
                        }
                    }
                }
            }

            if (primaryPath == null) {
                // Fallback: look for data.win/game.unx inside subdirectories (e.g. assets/data.win or standalone chapter*_windows/data.win)
                val dataCandidates = setOf("data.win", "game.unx", "game.droid", "game.ios", "globalgamemanagers", "maindata")
                primaryPath = SafeFileOps.collectRegularFiles(stagedDir, maxDepth = 3) { f ->
                    f.name.lowercase() in dataCandidates
                }
                    .sortedWith(
                        compareBy<File>(
                            { if (it.parentFile?.name?.lowercase()?.startsWith("chapter") == true) 1 else 0 },
                            { it.relativeTo(stagedDir).path.count { c -> c == File.separatorChar } },
                            { it.absolutePath.lowercase() }
                        )
                    )
                    .firstOrNull()?.absolutePath
            }

            if (targetChapterNumber != null) {
                val chapterDataPath = findStagedChapterDataPath(stagedDir, targetChapterNumber)
                if (chapterDataPath == null) {
                    ButterscotchRuntimeStatus.recordError(
                        "Chapter $targetChapterNumber was not found in the imported folder."
                    )
                    return null
                }
                primaryPath = chapterDataPath
            }

            if (primaryPath == null) {
                ButterscotchRuntimeStatus.recordError("No launchable game data file found after staging.")
                return null
            }

            ButterscotchRuntimeStatus.log("Staged game files: copied=$copiedCount, cached=$skippedCount, primary=${File(primaryPath!!).name}")
            StagedGameResult(
                stagedDir = stagedDir,
                primaryDataPath = primaryPath!!,
                durableSaveDir = durableSaveDir,
                engine = engine,
                filesCopied = copiedCount,
                filesSkipped = skippedCount
            )
        } catch (e: Exception) {
            ButterscotchRuntimeStatus.recordError("Staging failed: ${e.message ?: "unknown error"}")
            null
        }
    }

    private fun findStagedChapterDataPath(stagedDir: File, chapterNumber: Int): String? {
        val matchingDirs = SafeFileOps.collectDirectories(stagedDir, maxDepth = 2) { dir ->
            val match = DELTARUNE_CHAPTER_DIR_REGEX.find(dir.name) ?: return@collectDirectories false
            match.groupValues.getOrNull(1)?.toIntOrNull() == chapterNumber
        }.sortedBy { it.absolutePath.lowercase() }

        for (dir in matchingDirs) {
            val dataFile = SafeFileOps.collectRegularFiles(dir, maxDepth = 2) { f ->
                f.name.lowercase() in GM_DATA_NAMES
            }.sortedBy { it.absolutePath.lowercase() }.firstOrNull()
            if (dataFile != null) return dataFile.absolutePath
        }
        return null
    }

    private fun shouldStageRootFile(lower: String, engine: GameEngine): Boolean = when (engine) {
        GameEngine.GAMEMAKER -> {
            val ext = lower.substringAfterLast('.', "")
            lower in GM_DATA_FILES ||
                lower.startsWith("audiogroup") ||
                lower.endsWith(".ogg") ||
                (ext.isNotEmpty() && ext !in GM_SKIP_EXTENSIONS && ext in GM_INCLUDE_EXTENSIONS)
        }
        GameEngine.UNITY ->
            lower.endsWith(".assets") ||
                lower.endsWith(".resource") ||
                lower == "globalgamemanagers" ||
                lower == "maindata" ||
                lower == "data.unity3d"
        else -> true
    }

    private fun shouldStageSubtreeFile(lower: String, engine: GameEngine): Boolean = when (engine) {
        GameEngine.GAMEMAKER -> {
            val ext = lower.substringAfterLast('.', "")
            lower in GM_DATA_FILES ||
                lower.startsWith("audiogroup") ||
                lower.endsWith(".ogg") ||
                ext !in GM_SKIP_EXTENSIONS
        }
        else -> true
    }

    private fun stageSubtree(
        context: Context,
        treeUri: Uri,
        parentDocId: String,
        targetDir: File,
        engine: GameEngine,
        relPrefix: String,
        onProgress: ((label: String, copied: Int, skipped: Int) -> Unit)?
    ): Pair<Int, Int> {
        var copied = 0
        var skipped = 0
        try {
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE
            )
            val resolver = context.contentResolver
            resolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val sizeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)

                while (cursor.moveToNext()) {
                    if (idCol < 0 || nameCol < 0) continue
                    val childId = cursor.getString(idCol) ?: continue
                    val name = cursor.getString(nameCol) ?: continue
                    val mime = if (mimeCol >= 0) cursor.getString(mimeCol) else null
                    val size = if (sizeCol >= 0 && !cursor.isNull(sizeCol)) cursor.getLong(sizeCol) else -1L
                    val lower = name.lowercase()
                    val outFile = File(targetDir, name)
                    val relPath = "$relPrefix/$name"

                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        if (engine == GameEngine.GAMEMAKER && lower in GM_SKIP_DIRS) continue
                        outFile.mkdirs()
                        val (c, s) = stageSubtree(context, treeUri, childId, outFile, engine, relPath, onProgress)
                        copied += c
                        skipped += s
                    } else if (shouldStageSubtreeFile(lower, engine)) {
                        if (isAlreadyStaged(outFile, size)) {
                            skipped++
                            onProgress?.invoke(relPath, copied, skipped)
                        } else {
                            val childUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId)
                            if (copySafFileAtomic(resolver, childUri, outFile)) {
                                copied++
                                onProgress?.invoke(relPath, copied, skipped)
                            }
                        }
                    }
                }
            }
        } catch (_: Exception) {
        }
        return copied to skipped
    }

    private fun isAlreadyStaged(outFile: File, expectedSize: Long): Boolean {
        return outFile.exists() && outFile.isFile &&
            outFile.length() > 0L &&
            (expectedSize <= 0L || outFile.length() == expectedSize)
    }

    private fun copySafFileAtomic(
        resolver: android.content.ContentResolver,
        sourceUri: Uri,
        destFile: File
    ): Boolean {
        val tempFile = File(destFile.parentFile, "${destFile.name}.tmp")
        return try {
            val stream = resolver.openInputStream(sourceUri) ?: return false
            stream.use { input ->
                FileOutputStream(tempFile).use { output ->
                    input.copyTo(output, bufferSize = 32 * 1024)
                    output.flush()
                    output.fd.sync()
                }
            }
            if (tempFile.renameTo(destFile)) {
                true
            } else {
                // Fallback for filesystems that refuse overwrite-by-rename
                val backupFile = File(destFile.parentFile, "${destFile.name}.bak")
                if (backupFile.exists()) backupFile.delete()
                val hadDest = destFile.exists()
                if (hadDest && !destFile.renameTo(backupFile)) {
                    tempFile.delete()
                    return false
                }
                val moved = tempFile.renameTo(destFile)
                if (moved) {
                    backupFile.delete()
                } else {
                    if (hadDest) backupFile.renameTo(destFile)
                    tempFile.delete()
                }
                moved
            }
        } catch (_: Exception) {
            tempFile.delete()
            false
        }
    }

    fun clearStagedCache(context: Context) {
        SafeFileOps.deleteRecursively(File(context.cacheDir, "runtime_staging"), allowedRoot = context.cacheDir)
    }

    private fun safeKey(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray())
        return digest.take(8).joinToString("") { "%02x".format(it) }
    }
}
