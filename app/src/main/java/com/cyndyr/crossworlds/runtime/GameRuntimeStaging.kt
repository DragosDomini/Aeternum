package com.cyndyr.crossworlds.runtime

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.cyndyr.crossworlds.data.CrossworldsStorage
import com.cyndyr.crossworlds.data.GameEngine
import com.cyndyr.crossworlds.data.SafeFileOps
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest

internal enum class DeltaruneChapterState(val isReady: Boolean, val statusLabel: String) {
    READY(true, "Ready"),
    MISSING(false, "Not found"),
    EMPTY(false, "Empty folder"),
    MISSING_DATA_FILE(false, "Missing data.win"),
    INVALID_DATA_FILE(false, "Invalid data.win"),
    INACCESSIBLE(false, "Inaccessible")
}

internal data class DiscoveredDeltaruneChapter(
    val number: Int,
    val folderName: String,
    val state: DeltaruneChapterState,
    val dataFileName: String? = null,
    val treeUriString: String? = null,
    val documentId: String? = null,
    val detailMessage: String = state.statusLabel
) {
    val isReady: Boolean get() = state.isReady
}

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
 * chapter*_windows/, mus/, lang/) into app-private cache storage for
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
    private val DELTARUNE_CHAPTER_DIR_REGEX = Regex("""^chapter([1-9][0-9]*)_windows$""", RegexOption.IGNORE_CASE)
    private val STAGED_CHAPTER_SUBDIR_REGEX = Regex("""^chapter_([1-9][0-9]*)(?:_[0-9a-f]+)?$""", RegexOption.IGNORE_CASE)
    private val GM_DATA_NAMES = setOf("data.win", "game.unx", "game.droid", "game.ios")

    private data class SafChildEntry(
        val id: String,
        val name: String,
        val lower: String,
        val isDir: Boolean,
        val size: Long
    )

    fun saveDirForGame(context: Context, treeUriString: String): File {
        val gameHash = safeKey(treeUriString)
        return File(context.filesDir, "saves/game_$gameHash").apply { mkdirs() }
    }

    fun stagedDirForGame(context: Context, treeUriString: String): File {
        val stagingRoot = File(context.cacheDir, "runtime_staging").apply { mkdirs() }
        val gameHash = safeKey(treeUriString)
        return File(stagingRoot, "game_$gameHash")
    }

    fun isDeltaruneTitle(title: String): Boolean =
        title.contains("deltarune", ignoreCase = true)

    /**
     * Parses canonical Deltarune chapter folders named `chapter<N>_windows` (case-insensitive)
     * where `<N>` is any positive integer without leading zeros. Ignores malformed names
     * (`chapter0_windows`, `chapter01_windows`, `chapter1`, `ch1_windows`, `chapter1_old`, etc.).
     */
    fun parseDeltaruneChapterNumber(dirName: String): Int? {
        val match = DELTARUNE_CHAPTER_DIR_REGEX.matchEntire(dirName.trim()) ?: return null
        val num = match.groupValues.getOrNull(1)?.toIntOrNull() ?: return null
        return num.takeIf { it > 0 }
    }

    private fun isChapterFolderOrIsolatedStageDir(dir: File): Boolean {
        return parseDeltaruneChapterNumber(dir.name) != null ||
            STAGED_CHAPTER_SUBDIR_REGEX.matches(dir.name)
    }

    internal fun isValidGameMakerDataStream(stream: InputStream): Boolean {
        val header = ByteArray(8)
        var offset = 0
        while (offset < header.size) {
            val read = stream.read(header, offset, header.size - offset)
            if (read <= 0) break
            offset += read
        }
        if (offset < 8) return false
        return header[0] == 'F'.code.toByte() &&
            header[1] == 'O'.code.toByte() &&
            header[2] == 'R'.code.toByte() &&
            header[3] == 'M'.code.toByte()
    }

    internal fun isValidGameMakerDataFile(file: File): Boolean {
        if (!file.exists() || !file.isFile || file.length() < 8L) return false
        return try {
            FileInputStream(file).use { isValidGameMakerDataStream(it) }
        } catch (_: Exception) {
            false
        }
    }

    private fun isValidSafGameMakerDataFile(resolver: ContentResolver, docUri: Uri): Boolean? {
        return try {
            resolver.openInputStream(docUri)?.use { stream ->
                isValidGameMakerDataStream(stream)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun querySafChildrenOrNull(
        resolver: ContentResolver,
        treeUri: Uri,
        parentDocId: String
    ): List<SafChildEntry>? {
        return try {
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE
            )
            val cursor = resolver.query(childrenUri, projection, null, null, null) ?: return null
            cursor.use { c ->
                val idCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val sizeCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                val out = mutableListOf<SafChildEntry>()
                while (c.moveToNext()) {
                    if (idCol < 0 || nameCol < 0) continue
                    val id = c.getString(idCol) ?: continue
                    val name = c.getString(nameCol) ?: continue
                    val mime = if (mimeCol >= 0) c.getString(mimeCol) else null
                    val size = if (sizeCol >= 0 && !c.isNull(sizeCol)) c.getLong(sizeCol) else -1L
                    out.add(
                        SafChildEntry(
                            id = id,
                            name = name,
                            lower = name.lowercase(),
                            isDir = mime == DocumentsContract.Document.MIME_TYPE_DIR,
                            size = size
                        )
                    )
                }
                out
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun inspectChapterFolderInSaf(
        resolver: ContentResolver,
        treeUri: Uri,
        chapterDirId: String,
        folderName: String,
        chapterNumber: Int
    ): DiscoveredDeltaruneChapter {
        val children = querySafChildrenOrNull(resolver, treeUri, chapterDirId)
            ?: return DiscoveredDeltaruneChapter(
                number = chapterNumber,
                folderName = folderName,
                state = DeltaruneChapterState.INACCESSIBLE,
                treeUriString = treeUri.toString(),
                documentId = chapterDirId,
                detailMessage = "Chapter $chapterNumber folder \"$folderName\" is inaccessible."
            )

        if (children.isEmpty()) {
            return DiscoveredDeltaruneChapter(
                number = chapterNumber,
                folderName = folderName,
                state = DeltaruneChapterState.EMPTY,
                treeUriString = treeUri.toString(),
                documentId = chapterDirId,
                detailMessage = "Chapter $chapterNumber folder \"$folderName\" is empty."
            )
        }

        val dataCandidates = children.filter { !it.isDir && it.lower in GM_DATA_NAMES }
            .sortedBy { if (it.lower == "data.win") 0 else 1 }

        if (dataCandidates.isEmpty()) {
            return DiscoveredDeltaruneChapter(
                number = chapterNumber,
                folderName = folderName,
                state = DeltaruneChapterState.MISSING_DATA_FILE,
                treeUriString = treeUri.toString(),
                documentId = chapterDirId,
                detailMessage = "Chapter $chapterNumber folder \"$folderName\" does not contain data.win."
            )
        }

        var hadUnreadable = false
        var invalidFileName: String? = null
        for (candidate in dataCandidates) {
            val dataUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, candidate.id)
            when (isValidSafGameMakerDataFile(resolver, dataUri)) {
                true -> return DiscoveredDeltaruneChapter(
                    number = chapterNumber,
                    folderName = folderName,
                    state = DeltaruneChapterState.READY,
                    dataFileName = candidate.name,
                    treeUriString = treeUri.toString(),
                    documentId = chapterDirId,
                    detailMessage = "Ready (${candidate.name})"
                )
                false -> if (invalidFileName == null) invalidFileName = candidate.name
                null -> hadUnreadable = true
            }
        }

        return if (hadUnreadable && invalidFileName == null) {
            DiscoveredDeltaruneChapter(
                number = chapterNumber,
                folderName = folderName,
                state = DeltaruneChapterState.INACCESSIBLE,
                dataFileName = dataCandidates.first().name,
                treeUriString = treeUri.toString(),
                documentId = chapterDirId,
                detailMessage = "Could not read ${dataCandidates.first().name} in \"$folderName\"."
            )
        } else {
            val badName = invalidFileName ?: dataCandidates.first().name
            DiscoveredDeltaruneChapter(
                number = chapterNumber,
                folderName = folderName,
                state = DeltaruneChapterState.INVALID_DATA_FILE,
                dataFileName = badName,
                treeUriString = treeUri.toString(),
                documentId = chapterDirId,
                detailMessage = "$badName in \"$folderName\" is empty or not a valid GameMaker FORM file."
            )
        }
    }

    private fun inspectCustomChapterTree(
        context: Context,
        chapterNumber: Int,
        treeUriString: String
    ): DiscoveredDeltaruneChapter {
        val folderName = folderDisplayName(treeUriString)
        val treeUri = try {
            Uri.parse(treeUriString)
        } catch (_: Exception) {
            return DiscoveredDeltaruneChapter(
                number = chapterNumber,
                folderName = folderName,
                state = DeltaruneChapterState.INACCESSIBLE,
                treeUriString = treeUriString,
                detailMessage = "Selected Chapter $chapterNumber folder URI is invalid."
            )
        }
        val rootDocId = try {
            DocumentsContract.getTreeDocumentId(treeUri)
        } catch (_: Exception) {
            return DiscoveredDeltaruneChapter(
                number = chapterNumber,
                folderName = folderName,
                state = DeltaruneChapterState.INACCESSIBLE,
                treeUriString = treeUriString,
                detailMessage = "Selected Chapter $chapterNumber folder is inaccessible."
            )
        }
        val resolver = context.contentResolver
        val rootChildren = querySafChildrenOrNull(resolver, treeUri, rootDocId)
            ?: return DiscoveredDeltaruneChapter(
                number = chapterNumber,
                folderName = folderName,
                state = DeltaruneChapterState.INACCESSIBLE,
                treeUriString = treeUriString,
                documentId = rootDocId,
                detailMessage = "Selected Chapter $chapterNumber folder \"$folderName\" is inaccessible."
            )
        if (rootChildren.isEmpty()) {
            return DiscoveredDeltaruneChapter(
                number = chapterNumber,
                folderName = folderName,
                state = DeltaruneChapterState.EMPTY,
                treeUriString = treeUriString,
                documentId = rootDocId,
                detailMessage = "Selected Chapter $chapterNumber folder \"$folderName\" is empty."
            )
        }
        val validName = findGameMakerDataFileInTree(context, treeUri, rootDocId, depth = 0)
        if (validName != null) {
            return DiscoveredDeltaruneChapter(
                number = chapterNumber,
                folderName = folderName,
                state = DeltaruneChapterState.READY,
                dataFileName = validName,
                treeUriString = treeUriString,
                documentId = rootDocId,
                detailMessage = "Ready ($validName)"
            )
        }
        val anyDataFile = findAnyGameMakerDataNameInTree(context, treeUri, rootDocId, depth = 0)
        return if (anyDataFile != null) {
            DiscoveredDeltaruneChapter(
                number = chapterNumber,
                folderName = folderName,
                state = DeltaruneChapterState.INVALID_DATA_FILE,
                dataFileName = anyDataFile,
                treeUriString = treeUriString,
                documentId = rootDocId,
                detailMessage = "$anyDataFile in \"$folderName\" is empty or invalid."
            )
        } else {
            DiscoveredDeltaruneChapter(
                number = chapterNumber,
                folderName = folderName,
                state = DeltaruneChapterState.MISSING_DATA_FILE,
                treeUriString = treeUriString,
                documentId = rootDocId,
                detailMessage = "No GameMaker data.win found in \"$folderName\"."
            )
        }
    }

    /**
     * Dynamically discovers all Deltarune chapters (`chapter<N>_windows`) inside the imported
     * game folder, optional canonical `Main Storage/Aeternum/Games/DELTARUNE/` fallback, and
     * user-linked per-chapter folders, sorted numerically (`1, 2, ..., 9, 10, 11, ...`).
     * Validates `data.win` readability and FORM header before marking any chapter READY.
     */
    fun discoverDeltaruneChapters(
        context: Context,
        gameUriString: String,
        customChapterUris: Map<Int, String> = emptyMap(),
        includeStorageFallback: Boolean = true
    ): List<DiscoveredDeltaruneChapter> {
        val byChapter = mutableMapOf<Int, DiscoveredDeltaruneChapter>()
        val resolver = context.contentResolver

        // 1. Scan primary gameUri folder
        if (gameUriString.isNotBlank()) {
            try {
                val treeUri = Uri.parse(gameUriString)
                if (DocumentsContract.isTreeUri(treeUri)) {
                    val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
                    val children = querySafChildrenOrNull(resolver, treeUri, rootDocId).orEmpty()
                    for (entry in children) {
                        if (!entry.isDir) continue
                        val chNum = parseDeltaruneChapterNumber(entry.name) ?: continue
                        val inspected = inspectChapterFolderInSaf(
                            resolver = resolver,
                            treeUri = treeUri,
                            chapterDirId = entry.id,
                            folderName = entry.name,
                            chapterNumber = chNum
                        )
                        val existing = byChapter[chNum]
                        if (existing == null || (!existing.isReady && inspected.isReady)) {
                            byChapter[chNum] = inspected
                        }
                    }
                }
            } catch (_: Exception) {
            }
        }

        // 2. Canonical storage fallback (Main Storage/Aeternum/Games/DELTARUNE/) for chapters absent from gameUri
        if (includeStorageFallback) {
            try {
                val storageTreeUri = CrossworldsStorage.getAuthorizedTreeUri(context)
                if (storageTreeUri != null) {
                    val subfolders = CrossworldsStorage.listDeltaruneSubfolders(context)
                    for ((name, docUri) in subfolders) {
                        val chNum = parseDeltaruneChapterNumber(name) ?: continue
                        if (chNum in byChapter) continue
                        val docId = try {
                            DocumentsContract.getDocumentId(docUri)
                        } catch (_: Exception) {
                            continue
                        }
                        val inspected = inspectChapterFolderInSaf(
                            resolver = resolver,
                            treeUri = storageTreeUri,
                            chapterDirId = docId,
                            folderName = name,
                            chapterNumber = chNum
                        )
                        byChapter[chNum] = inspected
                    }
                }
            } catch (_: Exception) {
            }
        }

        // 3. Explicit user-linked per-chapter folder overrides
        for ((chNum, customUri) in customChapterUris) {
            if (chNum <= 0 || customUri.isBlank()) continue
            byChapter[chNum] = inspectCustomChapterTree(context, chNum, customUri)
        }

        return byChapter.values.sortedBy { it.number }
    }

    fun discoverDeltaruneChapter(
        context: Context,
        gameUriString: String,
        chapterNumber: Int,
        customChapterUriString: String? = null,
        includeStorageFallback: Boolean = true
    ): DiscoveredDeltaruneChapter? {
        if (chapterNumber <= 0) return null
        val customMap = if (!customChapterUriString.isNullOrBlank()) {
            mapOf(chapterNumber to customChapterUriString)
        } else {
            emptyMap()
        }
        return discoverDeltaruneChapters(
            context = context,
            gameUriString = gameUriString,
            customChapterUris = customMap,
            includeStorageFallback = includeStorageFallback
        ).firstOrNull { it.number == chapterNumber }
    }

    fun detectAvailableDeltaruneChaptersFromCache(context: Context, treeUriString: String): Set<Int> {
        val found = sortedSetOf<Int>()
        val stagedDir = stagedDirForGame(context, treeUriString)
        if (stagedDir.exists() && stagedDir.isDirectory) {
            stagedDir.listFiles()?.forEach { child ->
                if (!child.isDirectory) return@forEach
                val chNum = parseDeltaruneChapterNumber(child.name)
                    ?: STAGED_CHAPTER_SUBDIR_REGEX.matchEntire(child.name)?.groupValues?.getOrNull(1)?.toIntOrNull()
                    ?: return@forEach
                if (chNum <= 0) return@forEach
                val hasValidData = child.listFiles()?.any { f ->
                    f.isFile && f.name.lowercase() in GM_DATA_NAMES && isValidGameMakerDataFile(f)
                } == true
                if (hasValidData) found.add(chNum)
            }
        }
        return found
    }

    fun detectAvailableDeltaruneChapters(context: Context, treeUriString: String): Set<Int> {
        return discoverDeltaruneChapters(
            context = context,
            gameUriString = treeUriString,
            customChapterUris = emptyMap(),
            includeStorageFallback = false
        ).filter { it.isReady }.mapTo(sortedSetOf()) { it.number }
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

    private fun findAnyGameMakerDataNameInTree(
        context: Context,
        treeUri: Uri,
        parentDocId: String,
        depth: Int
    ): String? {
        if (depth > 2) return null
        val children = querySafChildrenOrNull(context.contentResolver, treeUri, parentDocId) ?: return null
        children.firstOrNull { !it.isDir && it.lower in GM_DATA_NAMES }?.let { return it.name }
        if (depth < 2) {
            for (sub in children.filter { it.isDir && it.lower !in GM_SKIP_DIRS }) {
                val match = findAnyGameMakerDataNameInTree(context, treeUri, sub.id, depth + 1)
                if (match != null) return match
            }
        }
        return null
    }

    /**
     * Searches an individual user-picked chapter SAF folder (root or up to depth 2)
     * for a readable, valid GameMaker FORM data file and returns its filename, or null if absent/invalid.
     */
    fun findGameMakerDataFileInTree(
        context: Context,
        treeUri: Uri,
        parentDocId: String = DocumentsContract.getTreeDocumentId(treeUri),
        depth: Int = 0
    ): String? {
        if (depth > 2) return null
        val resolver = context.contentResolver
        val children = querySafChildrenOrNull(resolver, treeUri, parentDocId) ?: return null
        val candidates = children.filter { !it.isDir && it.lower in GM_DATA_NAMES }
            .sortedBy { if (it.lower == "data.win") 0 else 1 }
        for (candidate in candidates) {
            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, candidate.id)
            if (isValidSafGameMakerDataFile(resolver, docUri) == true) {
                return candidate.name
            }
        }
        if (depth < 2) {
            for (sub in children.filter { it.isDir && it.lower !in GM_SKIP_DIRS }) {
                val match = findGameMakerDataFileInTree(context, treeUri, sub.id, depth + 1)
                if (match != null) return match
            }
        }
        return null
    }

    private fun pruneStaleDataFiles(dir: File, liveNamesLower: Set<String>) {
        if (!dir.exists() || !dir.isDirectory) return
        dir.listFiles()?.forEach { file ->
            if (file.isFile && file.name.lowercase() in GM_DATA_NAMES && file.name.lowercase() !in liveNamesLower) {
                file.delete()
            }
        }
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
            val resolver = context.contentResolver

            // Case 1: Explicit SAF treeUri / chapterDocId (custom-linked chapter OR canonical storage fallback)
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
                val liveRootNames = querySafChildrenOrNull(resolver, chapterUri, chapterRootId)
                    ?.filter { !it.isDir }
                    ?.mapTo(mutableSetOf()) { it.lower }
                    ?: run {
                        ButterscotchRuntimeStatus.recordError(
                            "Chapter ${targetChapterNumber ?: ""} folder is inaccessible.".trim()
                        )
                        return null
                    }
                pruneStaleDataFiles(chapterStageDir, liveRootNames)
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
                val primaryFile = SafeFileOps.collectRegularFiles(chapterStageDir, maxDepth = 3) { f ->
                    f.name.lowercase() in GM_DATA_NAMES && isValidGameMakerDataFile(f)
                }
                    .sortedWith(
                        compareBy<File>(
                            { it.relativeTo(chapterStageDir).path.count { c -> c == File.separatorChar } },
                            { if (it.name.lowercase() == "data.win") 0 else 1 },
                            { it.absolutePath.lowercase() }
                        )
                    )
                    .firstOrNull()
                if (primaryFile == null) {
                    ButterscotchRuntimeStatus.recordError(
                        "No valid GameMaker data file (data.win/game.unx/game.droid/game.ios) found in the selected chapter folder."
                    )
                    return null
                }
                ButterscotchRuntimeStatus.log(
                    "Staged chapter folder: copied=$copied, cached=$skipped, primary=${primaryFile.name}"
                )
                return StagedGameResult(
                    stagedDir = chapterStageDir,
                    primaryDataPath = primaryFile.absolutePath,
                    durableSaveDir = durableSaveDir,
                    engine = engine,
                    filesCopied = copied,
                    filesSkipped = skipped
                )
            }

            val treeUri = Uri.parse(treeUriString)
            val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
            val stagedDir = stagedDirForGame(context, treeUriString).apply { mkdirs() }
            val rootChildren = querySafChildrenOrNull(resolver, treeUri, rootDocId) ?: run {
                ButterscotchRuntimeStatus.recordError("Game folder is inaccessible.")
                return null
            }

            // Case 2: Launching a specific Deltarune chapter from gameUri (never fall back to root data.win)
            if (targetChapterNumber != null) {
                val chapterEntry = rootChildren.firstOrNull { entry ->
                    entry.isDir && parseDeltaruneChapterNumber(entry.name) == targetChapterNumber
                }
                if (chapterEntry == null) {
                    ButterscotchRuntimeStatus.recordError(
                        "Chapter $targetChapterNumber was not found in the imported folder."
                    )
                    return null
                }
                val inspected = inspectChapterFolderInSaf(
                    resolver = resolver,
                    treeUri = treeUri,
                    chapterDirId = chapterEntry.id,
                    folderName = chapterEntry.name,
                    chapterNumber = targetChapterNumber
                )
                if (!inspected.isReady) {
                    ButterscotchRuntimeStatus.recordError(inspected.detailMessage)
                    return null
                }

                val chapterStageDir = File(stagedDir, chapterEntry.name).apply { mkdirs() }
                val liveChapterRootNames = querySafChildrenOrNull(resolver, treeUri, chapterEntry.id)
                    ?.filter { !it.isDir }
                    ?.mapTo(mutableSetOf()) { it.lower }
                    ?: emptySet()
                pruneStaleDataFiles(chapterStageDir, liveChapterRootNames)

                val (copied, skipped) = stageSubtree(
                    context = context,
                    treeUri = treeUri,
                    parentDocId = chapterEntry.id,
                    targetDir = chapterStageDir,
                    engine = engine,
                    relPrefix = chapterEntry.name,
                    onProgress = onProgress
                )
                val chapterPrimaryFile = chapterStageDir.listFiles()
                    ?.filter { f -> f.isFile && f.name.lowercase() in GM_DATA_NAMES && isValidGameMakerDataFile(f) }
                    ?.sortedWith(compareBy<File>({ if (it.name.lowercase() == "data.win") 0 else 1 }, { it.name.lowercase() }))
                    ?.firstOrNull()
                if (chapterPrimaryFile == null) {
                    ButterscotchRuntimeStatus.recordError(
                        "Chapter $targetChapterNumber data file could not be validated after staging."
                    )
                    return null
                }
                ButterscotchRuntimeStatus.log(
                    "Staged Deltarune Chapter $targetChapterNumber: copied=$copied, cached=$skipped, primary=${chapterPrimaryFile.name}"
                )
                return StagedGameResult(
                    stagedDir = chapterStageDir,
                    primaryDataPath = chapterPrimaryFile.absolutePath,
                    durableSaveDir = durableSaveDir,
                    engine = engine,
                    filesCopied = copied,
                    filesSkipped = skipped
                )
            }

            // Case 3: Launching main root game (never substitute chapter<N>_windows/data.win when root data.win is missing)
            val liveRootDataNames = rootChildren.filter { !it.isDir }.mapTo(mutableSetOf()) { it.lower }
            pruneStaleDataFiles(stagedDir, liveRootDataNames)

            var primaryPath: String? = null
            var copiedCount = 0
            var skippedCount = 0

            for (entry in rootChildren) {
                val lower = entry.lower
                if (entry.isDir) {
                    // Stage chapter*_windows folders alongside the root launcher so Butterscotch can
                    // handle Deltarune's built-in chapter selector and native game_change transitions in-app.
                    if (lower !in GM_SKIP_DIRS) {
                        val subDir = File(stagedDir, entry.name).apply { mkdirs() }
                        val (c, s) = stageSubtree(context, treeUri, entry.id, subDir, engine, entry.name, onProgress)
                        copiedCount += c
                        skippedCount += s
                    }
                    continue
                }

                if (!shouldStageRootFile(lower, engine)) continue

                val outFile = File(stagedDir, entry.name)
                if (isAlreadyStaged(outFile, entry.size)) {
                    skippedCount++
                    onProgress?.invoke(entry.name, copiedCount, skippedCount)
                } else {
                    val childUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, entry.id)
                    if (copySafFileAtomic(resolver, childUri, outFile)) {
                        copiedCount++
                        onProgress?.invoke(entry.name, copiedCount, skippedCount)
                    }
                }

                if (lower in GM_DATA_NAMES || lower == "globalgamemanagers" || lower == "maindata") {
                    if (lower in GM_DATA_NAMES && !isValidGameMakerDataFile(outFile)) {
                        outFile.delete()
                    } else if (primaryPath == null || lower == "data.win" || lower == "game.unx") {
                        primaryPath = outFile.absolutePath
                    }
                }
            }

            if (primaryPath == null) {
                // Fallback only inside non-chapter subdirectories (e.g. assets/data.win), never chapter*_windows/
                val dataCandidates = setOf("data.win", "game.unx", "game.droid", "game.ios", "globalgamemanagers", "maindata")
                primaryPath = SafeFileOps.collectRegularFiles(stagedDir, maxDepth = 3) { f ->
                    val nameLower = f.name.lowercase()
                    if (nameLower !in dataCandidates) return@collectRegularFiles false
                    var parent = f.parentFile
                    while (parent != null && parent != stagedDir) {
                        if (isChapterFolderOrIsolatedStageDir(parent)) return@collectRegularFiles false
                        parent = parent.parentFile
                    }
                    nameLower !in GM_DATA_NAMES || isValidGameMakerDataFile(f)
                }
                    .sortedWith(
                        compareBy<File>(
                            { it.relativeTo(stagedDir).path.count { c -> c == File.separatorChar } },
                            { it.absolutePath.lowercase() }
                        )
                    )
                    .firstOrNull()?.absolutePath
            }

            if (primaryPath == null) {
                ButterscotchRuntimeStatus.recordError("No launchable game data file found after staging.")
                return null
            }

            ButterscotchRuntimeStatus.log("Staged game files: copied=$copiedCount, cached=$skippedCount, primary=${File(primaryPath).name}")
            StagedGameResult(
                stagedDir = stagedDir,
                primaryDataPath = primaryPath,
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

    private fun shouldStageRootFile(lower: String, engine: GameEngine): Boolean = when (engine) {
        GameEngine.GAMEMAKER -> {
            val ext = lower.substringAfterLast('.', "")
            lower in GM_DATA_FILES ||
                lower.startsWith("audiogroup") ||
                lower.endsWith(".ogg") ||
                (ext.isNotEmpty() && ext !in GM_SKIP_EXTENSIONS && ext in GM_INCLUDE_EXTENSIONS)
        }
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
        if (expectedSize == 0L) return false
        return outFile.exists() && outFile.isFile &&
            outFile.length() > 0L &&
            (expectedSize < 0L || outFile.length() == expectedSize)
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
