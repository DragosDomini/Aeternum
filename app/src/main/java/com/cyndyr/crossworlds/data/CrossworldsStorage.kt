package com.cyndyr.crossworlds.data

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import java.io.File
import java.util.concurrent.locks.ReentrantLock

/**
 * Authoritative logical folders under primary shared internal storage.
 * Exact capitalization, spelling, and spacing must never be altered.
 */
enum class StorageFolderRole(val displayName: String, val relativePath: String) {
    ROOT(CrossworldsStorage.ROOT_DIR_NAME, CrossworldsStorage.ROOT_DIR_NAME),
    GAMES(
        CrossworldsStorage.GAMES_DIR_NAME,
        "${CrossworldsStorage.ROOT_DIR_NAME}/${CrossworldsStorage.GAMES_DIR_NAME}"
    ),
    BACKUPS_ROOT(
        CrossworldsStorage.BACKUPS_ROOT_NAME,
        "${CrossworldsStorage.ROOT_DIR_NAME}/${CrossworldsStorage.BACKUPS_ROOT_NAME}"
    ),
    GAME_ARCHIVES(
        CrossworldsStorage.GAME_ARCHIVES_DIR_NAME,
        "${CrossworldsStorage.ROOT_DIR_NAME}/${CrossworldsStorage.BACKUPS_ROOT_NAME}/${CrossworldsStorage.GAME_ARCHIVES_DIR_NAME}"
    ),
    APP_BACKUPS(
        CrossworldsStorage.APP_BACKUPS_DIR_NAME,
        "${CrossworldsStorage.ROOT_DIR_NAME}/${CrossworldsStorage.BACKUPS_ROOT_NAME}/${CrossworldsStorage.APP_BACKUPS_DIR_NAME}"
    )
}

enum class StorageAccessMode(val label: String) {
    SAF("System folder access (SAF)"),
    DIRECT("Direct filesystem"),
    NONE("Not authorized")
}

enum class StorageAccessState(val label: String) {
    READY("Ready"),
    PARTIAL("Partially initialized"),
    NEEDS_AUTHORIZATION("Authorization required"),
    UNAVAILABLE("Unavailable")
}

data class ResolvedDirectoryStatus(
    val role: StorageFolderRole,
    val displayPath: String,
    val exists: Boolean,
    val accessible: Boolean,
    val itemCount: Int,
    val fileCount: Int,
    val folderCount: Int,
    val createdNow: Boolean,
    val resolvedUri: Uri? = null,
    val resolvedFile: File? = null,
    val error: String? = null
)

data class LegacyLocationInfo(
    val label: String,
    val path: String,
    val fileCount: Int,
    val totalBytes: Long
)

data class StorageEntryInfo(
    val name: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val uriString: String
)

data class CrossworldsStorageStatus(
    val state: StorageAccessState,
    val accessMode: StorageAccessMode,
    val primaryVolumeLabel: String,
    val primaryRootDisplay: String,
    val authorizedTreeUri: String?,
    val rootDir: ResolvedDirectoryStatus,
    val gamesDir: ResolvedDirectoryStatus,
    val backupsRootDir: ResolvedDirectoryStatus,
    val gameArchivesDir: ResolvedDirectoryStatus,
    val appBackupsDir: ResolvedDirectoryStatus,
    val createdCount: Int,
    val missingRoles: List<StorageFolderRole>,
    val legacyLocations: List<LegacyLocationInfo>,
    val message: String,
    val checkedAtMs: Long
) {
    val isReady: Boolean get() = state == StorageAccessState.READY
}

/**
 * Centralized storage-path resolver and non-destructive directory initializer
 * for Aeternum's authoritative primary shared storage layout:
 *
 *   Main Storage/Aeternum/
 *   Main Storage/Aeternum/Games/
 *   Main Storage/Aeternum/Aeternum Backups/
 *   Main Storage/Aeternum/Aeternum Backups/Game Archives/
 *   Main Storage/Aeternum/Aeternum Backups/Backups/
 *
 * Respects Android scoped storage (no MANAGE_EXTERNAL_STORAGE, no hardcoded
 * device paths, no destructive migration of existing/legacy files).
 */
object CrossworldsStorage {

    const val ROOT_DIR_NAME = "Aeternum"
    const val LEGACY_ROOT_DIR_NAME = "Crossworlds"
    const val GAMES_DIR_NAME = "Games"
    const val DELTARUNE_DIR_NAME = "DELTARUNE"
    const val BACKUPS_ROOT_NAME = "Aeternum Backups"
    const val GAME_ARCHIVES_DIR_NAME = "Game Archives"
    const val APP_BACKUPS_DIR_NAME = "Backups"

    private const val PREFS_NAME = "crossworlds_storage"
    private const val KEY_TREE_URI = "authorized_tree_uri"
    private const val KEY_LAST_INIT_MS = "last_verified_ms"
    private const val KEY_BANNER_DISMISSED = "auth_banner_dismissed_session"

    private val initLock = ReentrantLock()

    @Volatile
    private var cachedStatus: CrossworldsStorageStatus? = null

    fun lastKnownStatus(): CrossworldsStorageStatus? = cachedStatus

    /**
     * Dynamically resolves the primary shared internal storage label and directory
     * using Android's StorageManager (API 30+) or Environment fallback (API 26-29).
     * Never hardcodes /storage/emulated/0.
     */
    fun resolvePrimaryVolume(context: Context): Pair<String, File?> {
        val label: String
        val dir: File?
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val sm = context.getSystemService(Context.STORAGE_SERVICE) as? StorageManager
            val primary = runCatching { sm?.primaryStorageVolume }.getOrNull()
            label = primary?.getDescription(context)?.takeIf { it.isNotBlank() } ?: "Main Storage"
            dir = primary?.directory
        } else {
            label = "Main Storage"
            @Suppress("DEPRECATION")
            dir = if (Environment.getExternalStorageState() == Environment.MEDIA_MOUNTED) {
                Environment.getExternalStorageDirectory()
            } else {
                null
            }
        }
        return label to dir
    }

    /**
     * Returns the persisted SAF tree URI if the app still holds valid read/write grants.
     */
    fun getAuthorizedTreeUri(context: Context): Uri? {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_TREE_URI, null)?.takeIf { it.isNotBlank() } ?: return null
        val uri = try {
            Uri.parse(raw)
        } catch (_: Exception) {
            return null
        }
        val hasPerm = try {
            context.contentResolver.persistedUriPermissions.any {
                it.uri == uri && it.isReadPermission && it.isWritePermission
            }
        } catch (_: Exception) {
            false
        }
        return if (hasPerm) uri else null
    }

    /**
     * Persists a user-selected SAF tree URI after verifying it targets either the
     * primary storage root or the Aeternum directory itself, then creates only
     * missing authoritative directories.
     */
    fun saveAuthorizedTreeAndInitialize(context: Context, treeUri: Uri): CrossworldsStorageStatus {
        initLock.lock()
        try {
            val appCtx = context.applicationContext
            val resolver = appCtx.contentResolver
            val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val previousRaw = prefs.getString(KEY_TREE_URI, null)
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            val alreadyPersisted = try {
                resolver.persistedUriPermissions.any {
                    it.uri == treeUri && it.isReadPermission && it.isWritePermission
                }
            } catch (_: Exception) {
                false
            }
            try {
                resolver.takePersistableUriPermission(treeUri, flags)
            } catch (e: SecurityException) {
                return buildFailureStatus(
                    appCtx,
                    StorageAccessState.NEEDS_AUTHORIZATION,
                    "Read/write folder permission was not granted: ${e.message ?: "permission denied"}."
                ).also { cachedStatus = it }
            }

            fun releaseIfNewlyTaken() {
                if (!alreadyPersisted && treeUri.toString() != previousRaw) {
                    runCatching { resolver.releasePersistableUriPermission(treeUri, flags) }
                }
            }

            if (!DocumentsContract.isTreeUri(treeUri)) {
                releaseIfNewlyTaken()
                return buildFailureStatus(
                    appCtx,
                    StorageAccessState.NEEDS_AUTHORIZATION,
                    "Selected location is not a folder tree. Select Main Storage or the Aeternum folder."
                ).also { cachedStatus = it }
            }

            val rootDocId = try {
                DocumentsContract.getTreeDocumentId(treeUri)
            } catch (e: Exception) {
                releaseIfNewlyTaken()
                return buildFailureStatus(
                    appCtx,
                    StorageAccessState.UNAVAILABLE,
                    "Could not inspect selected folder: ${e.message ?: "invalid document tree"}."
                ).also { cachedStatus = it }
            }

            val treeMode = classifyTreeRoot(resolver, treeUri, rootDocId)
            if (treeMode == TreeRootKind.LEGACY_ROOT) {
                val (volumeLabel, _) = resolvePrimaryVolume(appCtx)
                val legacyChildren = queryChildDocs(resolver, treeUri, rootDocId)
                releaseIfNewlyTaken()
                val safLegacy = listOf(
                    LegacyLocationInfo(
                        label = "Legacy $LEGACY_ROOT_DIR_NAME folder (preserved untouched — safe to rename to $ROOT_DIR_NAME or re-import)",
                        path = "$volumeLabel/$LEGACY_ROOT_DIR_NAME/",
                        fileCount = legacyChildren.size,
                        totalBytes = 0L
                    )
                )
                return buildFailureStatus(
                    appCtx,
                    StorageAccessState.NEEDS_AUTHORIZATION,
                    "You selected the legacy \"$LEGACY_ROOT_DIR_NAME\" folder. No files were moved or modified. Select Main Storage (or rename that folder to \"$ROOT_DIR_NAME\" in your file manager, then re-select it) to use the Aeternum directory layout.",
                    extraLegacyLocations = safLegacy
                ).also { cachedStatus = it }
            }
            if (treeMode == TreeRootKind.INVALID) {
                releaseIfNewlyTaken()
                return buildFailureStatus(
                    appCtx,
                    StorageAccessState.NEEDS_AUTHORIZATION,
                    "Please select Main Storage (or an existing \"$ROOT_DIR_NAME\" folder) so Aeternum keeps its exact directory layout."
                ).also { cachedStatus = it }
            }

            appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_TREE_URI, treeUri.toString())
                .apply()

            return initialize(appCtx)
        } finally {
            initLock.unlock()
        }
    }

    /**
     * Always performs a live check of all five authoritative directories (never trusts
     * a saved "initialized" flag alone), recognizes existing folders and contents, and
     * creates ONLY missing directories when permitted.
     */
    fun initialize(context: Context): CrossworldsStorageStatus {
        initLock.lock()
        try {
            val appCtx = context.applicationContext
            val (volumeLabel, primaryDir) = resolvePrimaryVolume(appCtx)
            val legacy = detectLegacyLocations(appCtx)

            // 1. Prefer persisted SAF tree grant (Play-compliant zero-permission path)
            val safUri = getAuthorizedTreeUri(appCtx)
            if (safUri != null) {
                val status = resolveAndEnsureViaSaf(appCtx, safUri, volumeLabel, legacy)
                persistVerifiedTimestamp(appCtx, status)
                cachedStatus = status
                return status
            }

            // 2. Fallback to direct filesystem ONLY when Android actually permits writing there
            if (canUseDirectWrite(primaryDir)) {
                val status = resolveAndEnsureViaDirectFile(primaryDir!!, volumeLabel, legacy)
                persistVerifiedTimestamp(appCtx, status)
                cachedStatus = status
                return status
            }

            // 3. Honest report when scoped storage blocks direct creation and no SAF grant exists
            val state = if (primaryDir == null) {
                StorageAccessState.UNAVAILABLE
            } else {
                StorageAccessState.NEEDS_AUTHORIZATION
            }
            val msg = if (state == StorageAccessState.UNAVAILABLE) {
                "$volumeLabel is currently unavailable or not mounted."
            } else {
                "Android scoped storage requires one-time folder access to create or verify $volumeLabel/$ROOT_DIR_NAME/."
            }
            val emptyRoot = unresolvedStatus(StorageFolderRole.ROOT, volumeLabel, msg)
            val emptyGames = unresolvedStatus(StorageFolderRole.GAMES, volumeLabel, msg)
            val emptyBackupsRoot = unresolvedStatus(StorageFolderRole.BACKUPS_ROOT, volumeLabel, msg)
            val emptyArchives = unresolvedStatus(StorageFolderRole.GAME_ARCHIVES, volumeLabel, msg)
            val emptyBackups = unresolvedStatus(StorageFolderRole.APP_BACKUPS, volumeLabel, msg)
            return CrossworldsStorageStatus(
                state = state,
                accessMode = StorageAccessMode.NONE,
                primaryVolumeLabel = volumeLabel,
                primaryRootDisplay = volumeLabel,
                authorizedTreeUri = null,
                rootDir = emptyRoot,
                gamesDir = emptyGames,
                backupsRootDir = emptyBackupsRoot,
                gameArchivesDir = emptyArchives,
                appBackupsDir = emptyBackups,
                createdCount = 0,
                missingRoles = StorageFolderRole.entries.toList(),
                legacyLocations = legacy,
                message = msg,
                checkedAtMs = System.currentTimeMillis()
            ).also { cachedStatus = it }
        } finally {
            initLock.unlock()
        }
    }

    /**
     * Convenience helper returning an initial folder URI suitable for
     * DocumentsContract.EXTRA_INITIAL_URI in Android SAF pickers.
     */
    fun buildInitialUriForPicker(context: Context, role: StorageFolderRole): Uri? {
        val status = initialize(context)
        return when (role) {
            StorageFolderRole.ROOT -> status.rootDir.resolvedUri
            StorageFolderRole.GAMES -> status.gamesDir.resolvedUri
            StorageFolderRole.BACKUPS_ROOT -> status.backupsRootDir.resolvedUri
            StorageFolderRole.GAME_ARCHIVES -> status.gameArchivesDir.resolvedUri
            StorageFolderRole.APP_BACKUPS -> status.appBackupsDir.resolvedUri
        }
    }

    /**
     * Resolves a subfolder inside Main Storage/Aeternum/Games/ (for example, "DELTARUNE")
     * using the authorized SAF tree. Matches exact capitalization first, then falls back
     * to a case-insensitive match. Returns a document URI suitable for EXTRA_INITIAL_URI,
     * or null if the folder does not exist or storage is not authorized.
     */
    fun resolveGameSubdirUri(context: Context, subfolderName: String): Uri? {
        val status = initialize(context)
        val gamesDir = status.gamesDir
        if (!gamesDir.exists || !gamesDir.accessible) return null
        val treeUri = getAuthorizedTreeUri(context) ?: return null
        val gamesSafUri = gamesDir.resolvedUri ?: return null
        val gamesDocId = try {
            DocumentsContract.getDocumentId(gamesSafUri)
        } catch (_: Exception) {
            return null
        }
        val children = queryChildDocs(context.contentResolver, treeUri, gamesDocId)
        val match = children.firstOrNull { it.isDirectory && it.name == subfolderName }
            ?: children.firstOrNull { it.isDirectory && it.name.equals(subfolderName, ignoreCase = true) }
            ?: return null
        return DocumentsContract.buildDocumentUriUsingTree(treeUri, match.id)
    }

    /**
     * Returns an initial SAF picker URI targeting Main Storage/Aeternum/Games/DELTARUNE/
     * when present, otherwise falling back to Main Storage/Aeternum/Games/.
     */
    fun buildDeltarunePickerHint(context: Context): Uri? {
        return resolveGameSubdirUri(context, DELTARUNE_DIR_NAME)
            ?: lastKnownStatus()?.gamesDir?.resolvedUri
            ?: buildInitialUriForPicker(context, StorageFolderRole.GAMES)
    }

    /**
     * Scans immediate child folders of Main Storage/Aeternum/Games/DELTARUNE/ (via the
     * authorized SAF tree) and returns their display names. Returns empty list if not
     * authorized or if the folder is absent.
     */
    fun listDeltaruneSubfolders(context: Context): List<Pair<String, Uri>> {
        val deltaruneUri = resolveGameSubdirUri(context, DELTARUNE_DIR_NAME) ?: return emptyList()
        val treeUri = getAuthorizedTreeUri(context) ?: return emptyList()
        val docId = try {
            DocumentsContract.getDocumentId(deltaruneUri)
        } catch (_: Exception) {
            return emptyList()
        }
        return queryChildDocs(context.contentResolver, treeUri, docId)
            .filter { it.isDirectory }
            .map { it.name to DocumentsContract.buildDocumentUriUsingTree(treeUri, it.id) }
    }

    /**
     * Resolves (authorizedTreeUri, chapterFolderDocId) for a Deltarune chapter folder
     * inside Main Storage/Aeternum/Games/DELTARUNE/ (e.g. chapter1_windows/).
     */
    fun resolveDeltaruneChapterTreeAndDocId(context: Context, chapterNumber: Int): Pair<Uri, String>? {
        if (chapterNumber <= 0) return null
        val deltaruneUri = resolveGameSubdirUri(context, DELTARUNE_DIR_NAME) ?: return null
        val treeUri = getAuthorizedTreeUri(context) ?: return null
        val deltaruneDocId = try {
            DocumentsContract.getDocumentId(deltaruneUri)
        } catch (_: Exception) {
            return null
        }
        val matches = queryChildDocs(context.contentResolver, treeUri, deltaruneDocId)
            .filter { entry ->
                entry.isDirectory &&
                    com.cyndyr.crossworlds.runtime.GameRuntimeStaging.parseDeltaruneChapterNumber(entry.name) == chapterNumber
            }
        val readyMatch = matches.firstOrNull { entry ->
            com.cyndyr.crossworlds.runtime.GameRuntimeStaging.findGameMakerDataFileInTree(
                context = context,
                treeUri = treeUri,
                parentDocId = entry.id,
                depth = 1
            ) != null
        } ?: return null
        return treeUri to readyMatch.id
    }

    /**
     * Returns an initial URI hint pointing at the primary storage root so the user
     * lands in the right place when granting SAF tree access.
     */
    fun buildPrimaryRootPickerHint(context: Context): Uri? {
        return try {
            val sm = context.getSystemService(Context.STORAGE_SERVICE) as? StorageManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val intent = sm?.primaryStorageVolume?.createOpenDocumentTreeIntent()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent?.getParcelableExtra(DocumentsContract.EXTRA_INITIAL_URI, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent?.getParcelableExtra(DocumentsContract.EXTRA_INITIAL_URI)
                }
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Lists immediate entries inside one authoritative directory role without
     * ever mixing Games/, Game Archives/, and Backups/.
     */
    fun listEntries(context: Context, role: StorageFolderRole): List<StorageEntryInfo> {
        val status = initialize(context)
        val dir = when (role) {
            StorageFolderRole.ROOT -> status.rootDir
            StorageFolderRole.GAMES -> status.gamesDir
            StorageFolderRole.BACKUPS_ROOT -> status.backupsRootDir
            StorageFolderRole.GAME_ARCHIVES -> status.gameArchivesDir
            StorageFolderRole.APP_BACKUPS -> status.appBackupsDir
        }
        if (!dir.exists || !dir.accessible) return emptyList()

        val safUri = dir.resolvedUri
        if (status.accessMode == StorageAccessMode.SAF && safUri != null) {
            val treeUri = getAuthorizedTreeUri(context) ?: return emptyList()
            val docId = try {
                DocumentsContract.getDocumentId(safUri)
            } catch (_: Exception) {
                return emptyList()
            }
            return queryChildDocs(context.contentResolver, treeUri, docId).map {
                StorageEntryInfo(
                    name = it.name,
                    isDirectory = it.isDirectory,
                    sizeBytes = it.sizeBytes,
                    uriString = DocumentsContract.buildDocumentUriUsingTree(treeUri, it.id).toString()
                )
            }.sortedWith(compareByDescending<StorageEntryInfo> { it.isDirectory }.thenBy { it.name.lowercase() })
        }

        val fileDir = dir.resolvedFile ?: return emptyList()
        return fileDir.listFiles()?.map { f ->
            StorageEntryInfo(
                name = f.name,
                isDirectory = f.isDirectory,
                sizeBytes = if (f.isFile) f.length() else 0L,
                uriString = Uri.fromFile(f).toString()
            )
        }?.sortedWith(compareByDescending<StorageEntryInfo> { it.isDirectory }.thenBy { it.name.lowercase() })
            .orEmpty()
    }

    /**
     * Non-destructively detects existing app-private durable storage directories
     * used by earlier Aeternum releases. Never moves, renames, or deletes them.
     */
    fun detectLegacyLocations(context: Context): List<LegacyLocationInfo> {
        val candidates = listOf(
            "Live game saves" to File(context.filesDir, "saves"),
            "Per-game save backups" to File(context.filesDir, "save_backups"),
            "Achievements" to File(context.filesDir, "achievements"),
            "Achievement snapshots" to File(context.filesDir, "achievement_backups"),
            "Play statistics" to File(context.filesDir, "stats"),
            "Game profiles" to File(context.filesDir, "profiles")
        )
        val results = candidates.mapNotNull { (label, dir) ->
            if (!dir.exists() || !dir.isDirectory) return@mapNotNull null
            val files = SafeFileOps.collectRegularFiles(dir)
            if (files.isEmpty()) return@mapNotNull null
            val bytes = files.sumOf { it.length() }
            LegacyLocationInfo(label, dir.absolutePath, files.size, bytes)
        }.toMutableList()

        // Non-destructively detect a legacy Main Storage/Crossworlds/ directory if readable
        val (volumeLabel, primaryDir) = resolvePrimaryVolume(context)
        if (primaryDir != null) {
            runCatching {
                val legacyRoot = File(primaryDir, LEGACY_ROOT_DIR_NAME)
                if (legacyRoot.exists() && legacyRoot.isDirectory && legacyRoot.canRead()) {
                    val children = legacyRoot.listFiles().orEmpty()
                    results.add(
                        LegacyLocationInfo(
                            label = "Legacy $LEGACY_ROOT_DIR_NAME folder (preserved untouched — safe to rename to $ROOT_DIR_NAME or re-import)",
                            path = "$volumeLabel/$LEGACY_ROOT_DIR_NAME/",
                            fileCount = children.size,
                            totalBytes = 0L
                        )
                    )
                }
            }
        }
        return results
    }

    fun getLastVerifiedTimestampMs(context: Context): Long =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getLong(KEY_LAST_INIT_MS, 0L)

    fun clearAuthorization(context: Context) {
        initLock.lock()
        try {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val raw = prefs.getString(KEY_TREE_URI, null)
            if (!raw.isNullOrBlank()) {
                runCatching {
                    val uri = Uri.parse(raw)
                    context.contentResolver.releasePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    )
                }
            }
            prefs.edit().remove(KEY_TREE_URI).apply()
            cachedStatus = null
        } finally {
            initLock.unlock()
        }
    }

    private enum class TreeRootKind {
        STORAGE_ROOT,
        AETERNUM_ROOT,
        LEGACY_ROOT,
        INVALID
    }

    private fun classifyTreeRoot(
        resolver: ContentResolver,
        treeUri: Uri,
        rootDocId: String
    ): TreeRootKind {
        val displayName = queryDocDisplayName(resolver, treeUri, rootDocId)
        if (displayName == ROOT_DIR_NAME) {
            return TreeRootKind.AETERNUM_ROOT
        }
        if (displayName == LEGACY_ROOT_DIR_NAME) {
            return TreeRootKind.LEGACY_ROOT
        }
        // Standard Android DocumentsUI primary storage root IDs end with ":" (e.g. "primary:")
        if (rootDocId.endsWith(":")) {
            return TreeRootKind.STORAGE_ROOT
        }
        return TreeRootKind.INVALID
    }

    private fun resolveAndEnsureViaSaf(
        context: Context,
        treeUri: Uri,
        volumeLabel: String,
        legacy: List<LegacyLocationInfo>
    ): CrossworldsStorageStatus {
        val resolver = context.contentResolver
        val treeRootId = try {
            DocumentsContract.getTreeDocumentId(treeUri)
        } catch (e: Exception) {
            return buildFailureStatus(
                context,
                StorageAccessState.UNAVAILABLE,
                "Saved storage folder is no longer accessible: ${e.message ?: "unknown error"}."
            )
        }

        val kind = classifyTreeRoot(resolver, treeUri, treeRootId)
        if (kind == TreeRootKind.LEGACY_ROOT) {
            val legacyChildren = queryChildDocs(resolver, treeUri, treeRootId)
            val safLegacy = listOf(
                LegacyLocationInfo(
                    label = "Legacy $LEGACY_ROOT_DIR_NAME folder (preserved untouched — safe to rename to $ROOT_DIR_NAME or re-import)",
                    path = "$volumeLabel/$LEGACY_ROOT_DIR_NAME/",
                    fileCount = legacyChildren.size,
                    totalBytes = 0L
                )
            )
            return buildFailureStatus(
                context,
                StorageAccessState.NEEDS_AUTHORIZATION,
                "Stored folder grant still points to legacy $volumeLabel/$LEGACY_ROOT_DIR_NAME/. Existing files are untouched. Re-authorize $volumeLabel (or rename to $ROOT_DIR_NAME/ first) to initialize the Aeternum layout.",
                extraLegacyLocations = safLegacy
            )
        }
        if (kind == TreeRootKind.INVALID) {
            return buildFailureStatus(
                context,
                StorageAccessState.NEEDS_AUTHORIZATION,
                "Saved storage grant does not point to $volumeLabel or $ROOT_DIR_NAME/. Re-authorize storage."
            )
        }

        // Detect a sibling legacy Crossworlds/ folder when authorized at primary storage root
        val mergedLegacy = legacy.toMutableList()
        if (kind == TreeRootKind.STORAGE_ROOT &&
            mergedLegacy.none { it.path == "$volumeLabel/$LEGACY_ROOT_DIR_NAME/" }
        ) {
            runCatching {
                val rootChildren = queryChildDocs(resolver, treeUri, treeRootId)
                val legacyDoc = rootChildren.firstOrNull { it.isDirectory && it.name == LEGACY_ROOT_DIR_NAME }
                if (legacyDoc != null) {
                    val legacyChildren = queryChildDocs(resolver, treeUri, legacyDoc.id)
                    mergedLegacy.add(
                        LegacyLocationInfo(
                            label = "Legacy $LEGACY_ROOT_DIR_NAME folder (preserved untouched — safe to rename to $ROOT_DIR_NAME or re-import)",
                            path = "$volumeLabel/$LEGACY_ROOT_DIR_NAME/",
                            fileCount = legacyChildren.size,
                            totalBytes = 0L
                        )
                    )
                }
            }
        }

        var createdCount = 0

        val rootRes = if (kind == TreeRootKind.AETERNUM_ROOT) {
            inspectSafDir(resolver, treeUri, treeRootId, StorageFolderRole.ROOT, volumeLabel, createdNow = false)
        } else {
            ensureSafChildDir(resolver, treeUri, treeRootId, StorageFolderRole.ROOT, volumeLabel)
                .also { if (it.createdNow) createdCount++ }
        }

        val rootDocId = rootRes.resolvedUri?.let { runCatching { DocumentsContract.getDocumentId(it) }.getOrNull() }
        val gamesRes = if (rootRes.accessible && rootDocId != null) {
            ensureSafChildDir(resolver, treeUri, rootDocId, StorageFolderRole.GAMES, volumeLabel)
                .also { if (it.createdNow) createdCount++ }
        } else {
            unresolvedStatus(StorageFolderRole.GAMES, volumeLabel, rootRes.error ?: "Parent folder inaccessible.")
        }

        val backupsRootRes = if (rootRes.accessible && rootDocId != null) {
            ensureSafChildDir(resolver, treeUri, rootDocId, StorageFolderRole.BACKUPS_ROOT, volumeLabel)
                .also { if (it.createdNow) createdCount++ }
        } else {
            unresolvedStatus(StorageFolderRole.BACKUPS_ROOT, volumeLabel, rootRes.error ?: "Parent folder inaccessible.")
        }

        val backupsRootDocId = backupsRootRes.resolvedUri?.let {
            runCatching { DocumentsContract.getDocumentId(it) }.getOrNull()
        }
        val archivesRes = if (backupsRootRes.accessible && backupsRootDocId != null) {
            ensureSafChildDir(resolver, treeUri, backupsRootDocId, StorageFolderRole.GAME_ARCHIVES, volumeLabel)
                .also { if (it.createdNow) createdCount++ }
        } else {
            unresolvedStatus(StorageFolderRole.GAME_ARCHIVES, volumeLabel, backupsRootRes.error ?: "Parent folder inaccessible.")
        }
        val appBackupsRes = if (backupsRootRes.accessible && backupsRootDocId != null) {
            ensureSafChildDir(resolver, treeUri, backupsRootDocId, StorageFolderRole.APP_BACKUPS, volumeLabel)
                .also { if (it.createdNow) createdCount++ }
        } else {
            unresolvedStatus(StorageFolderRole.APP_BACKUPS, volumeLabel, backupsRootRes.error ?: "Parent folder inaccessible.")
        }

        val all = listOf(rootRes, gamesRes, backupsRootRes, archivesRes, appBackupsRes)
        val missing = all.filter { !it.exists || !it.accessible }.map { it.role }
        val state = when {
            missing.isEmpty() -> StorageAccessState.READY
            all.any { it.exists && it.accessible } -> StorageAccessState.PARTIAL
            else -> StorageAccessState.UNAVAILABLE
        }
        val message = when {
            state == StorageAccessState.READY && createdCount > 0 ->
                "Storage ready · Created $createdCount missing folder(s) under $volumeLabel/$ROOT_DIR_NAME/."
            state == StorageAccessState.READY ->
                "Storage verified · All Aeternum folders are ready."
            state == StorageAccessState.PARTIAL ->
                "Partially ready · Missing or inaccessible: ${missing.joinToString { it.displayName }}."
            else ->
                "Storage folder is inaccessible. Re-authorize $volumeLabel or $ROOT_DIR_NAME/."
        }

        return CrossworldsStorageStatus(
            state = state,
            accessMode = StorageAccessMode.SAF,
            primaryVolumeLabel = volumeLabel,
            primaryRootDisplay = "$volumeLabel/$ROOT_DIR_NAME/",
            authorizedTreeUri = treeUri.toString(),
            rootDir = rootRes,
            gamesDir = gamesRes,
            backupsRootDir = backupsRootRes,
            gameArchivesDir = archivesRes,
            appBackupsDir = appBackupsRes,
            createdCount = createdCount,
            missingRoles = missing,
            legacyLocations = mergedLegacy,
            message = message,
            checkedAtMs = System.currentTimeMillis()
        )
    }

    private fun ensureSafChildDir(
        resolver: ContentResolver,
        treeUri: Uri,
        parentDocId: String,
        role: StorageFolderRole,
        volumeLabel: String
    ): ResolvedDirectoryStatus {
        val children = queryChildDocs(resolver, treeUri, parentDocId)
        val existing = children.firstOrNull { it.isDirectory && it.name == role.displayName }
        if (existing != null) {
            return inspectSafDir(resolver, treeUri, existing.id, role, volumeLabel, createdNow = false)
        }
        val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentDocId)
        val createdUri = try {
            DocumentsContract.createDocument(
                resolver,
                parentDocUri,
                DocumentsContract.Document.MIME_TYPE_DIR,
                role.displayName
            )
        } catch (e: Exception) {
            return unresolvedStatus(
                role,
                volumeLabel,
                "Failed to create \"${role.displayName}\": ${e.message ?: "write denied"}."
            )
        }
        if (createdUri == null) {
            return unresolvedStatus(
                role,
                volumeLabel,
                "Android did not create \"${role.displayName}\"."
            )
        }
        val createdDocId = try {
            DocumentsContract.getDocumentId(createdUri)
        } catch (e: Exception) {
            return unresolvedStatus(
                role,
                volumeLabel,
                "Created \"${role.displayName}\" but failed to verify URI: ${e.message ?: "invalid URI"}."
            )
        }
        // Re-verify accessibility after creation (never assume success blindly)
        return inspectSafDir(resolver, treeUri, createdDocId, role, volumeLabel, createdNow = true)
    }

    private fun inspectSafDir(
        resolver: ContentResolver,
        treeUri: Uri,
        docId: String,
        role: StorageFolderRole,
        volumeLabel: String,
        createdNow: Boolean
    ): ResolvedDirectoryStatus {
        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
        val displayPath = "$volumeLabel/${role.relativePath}/"
        return try {
            val children = queryChildDocsStrict(resolver, treeUri, docId)
            val fileCount = children.count { !it.isDirectory }
            val folderCount = children.count { it.isDirectory }
            ResolvedDirectoryStatus(
                role = role,
                displayPath = displayPath,
                exists = true,
                accessible = true,
                itemCount = children.size,
                fileCount = fileCount,
                folderCount = folderCount,
                createdNow = createdNow,
                resolvedUri = docUri
            )
        } catch (e: Exception) {
            ResolvedDirectoryStatus(
                role = role,
                displayPath = displayPath,
                exists = true,
                accessible = false,
                itemCount = 0,
                fileCount = 0,
                folderCount = 0,
                createdNow = createdNow,
                resolvedUri = docUri,
                error = "Inaccessible: ${e.message ?: "read failed"}."
            )
        }
    }

    private fun canUseDirectWrite(primaryDir: File?): Boolean {
        if (primaryDir == null) return false
        return try {
            val legacyPermitted = Build.VERSION.SDK_INT < Build.VERSION_CODES.R ||
                Environment.isExternalStorageManager()
            legacyPermitted && primaryDir.exists() && primaryDir.canRead() && primaryDir.canWrite()
        } catch (_: Exception) {
            false
        }
    }

    private fun resolveAndEnsureViaDirectFile(
        primaryDir: File,
        volumeLabel: String,
        legacy: List<LegacyLocationInfo>
    ): CrossworldsStorageStatus {
        var createdCount = 0
        fun ensureDir(file: File, role: StorageFolderRole): ResolvedDirectoryStatus {
            val displayPath = "$volumeLabel/${role.relativePath}/"
            var createdNow = false
            if (!file.exists()) {
                createdNow = runCatching { file.mkdirs() }.getOrDefault(false)
                if (createdNow) createdCount++
            }
            if (!file.exists() || !file.isDirectory) {
                return unresolvedStatus(role, volumeLabel, "Could not create or verify directory.")
            }
            return try {
                val entries = file.listFiles() ?: return ResolvedDirectoryStatus(
                    role = role,
                    displayPath = displayPath,
                    exists = true,
                    accessible = false,
                    itemCount = 0,
                    fileCount = 0,
                    folderCount = 0,
                    createdNow = createdNow,
                    resolvedFile = file,
                    error = "Directory cannot be read."
                )
                ResolvedDirectoryStatus(
                    role = role,
                    displayPath = displayPath,
                    exists = true,
                    accessible = true,
                    itemCount = entries.size,
                    fileCount = entries.count { it.isFile },
                    folderCount = entries.count { it.isDirectory },
                    createdNow = createdNow,
                    resolvedFile = file
                )
            } catch (e: Exception) {
                unresolvedStatus(role, volumeLabel, e.message ?: "Read failed.")
            }
        }

        val rootFile = File(primaryDir, ROOT_DIR_NAME)
        val rootRes = ensureDir(rootFile, StorageFolderRole.ROOT)
        val gamesRes = ensureDir(File(rootFile, GAMES_DIR_NAME), StorageFolderRole.GAMES)
        val backupsRootFile = File(rootFile, BACKUPS_ROOT_NAME)
        val backupsRootRes = ensureDir(backupsRootFile, StorageFolderRole.BACKUPS_ROOT)
        val archivesRes = ensureDir(File(backupsRootFile, GAME_ARCHIVES_DIR_NAME), StorageFolderRole.GAME_ARCHIVES)
        val appBackupsRes = ensureDir(File(backupsRootFile, APP_BACKUPS_DIR_NAME), StorageFolderRole.APP_BACKUPS)

        val all = listOf(rootRes, gamesRes, backupsRootRes, archivesRes, appBackupsRes)
        val missing = all.filter { !it.exists || !it.accessible }.map { it.role }
        val state = when {
            missing.isEmpty() -> StorageAccessState.READY
            all.any { it.exists && it.accessible } -> StorageAccessState.PARTIAL
            else -> StorageAccessState.UNAVAILABLE
        }
        val message = when {
            state == StorageAccessState.READY && createdCount > 0 ->
                "Storage ready · Created $createdCount missing folder(s) under $volumeLabel/$ROOT_DIR_NAME/."
            state == StorageAccessState.READY ->
                "Storage verified · All Aeternum folders are ready."
            else ->
                "Missing or inaccessible: ${missing.joinToString { it.displayName }}."
        }

        return CrossworldsStorageStatus(
            state = state,
            accessMode = StorageAccessMode.DIRECT,
            primaryVolumeLabel = volumeLabel,
            primaryRootDisplay = "$volumeLabel/$ROOT_DIR_NAME/",
            authorizedTreeUri = null,
            rootDir = rootRes,
            gamesDir = gamesRes,
            backupsRootDir = backupsRootRes,
            gameArchivesDir = archivesRes,
            appBackupsDir = appBackupsRes,
            createdCount = createdCount,
            missingRoles = missing,
            legacyLocations = legacy,
            message = message,
            checkedAtMs = System.currentTimeMillis()
        )
    }

    private fun buildFailureStatus(
        context: Context,
        state: StorageAccessState,
        message: String,
        extraLegacyLocations: List<LegacyLocationInfo> = emptyList()
    ): CrossworldsStorageStatus {
        val (volumeLabel, _) = resolvePrimaryVolume(context)
        val mergedLegacy = detectLegacyLocations(context).toMutableList()
        extraLegacyLocations.forEach { extra ->
            if (mergedLegacy.none { it.path == extra.path }) {
                mergedLegacy.add(extra)
            }
        }
        return CrossworldsStorageStatus(
            state = state,
            accessMode = StorageAccessMode.NONE,
            primaryVolumeLabel = volumeLabel,
            primaryRootDisplay = volumeLabel,
            authorizedTreeUri = null,
            rootDir = unresolvedStatus(StorageFolderRole.ROOT, volumeLabel, message),
            gamesDir = unresolvedStatus(StorageFolderRole.GAMES, volumeLabel, message),
            backupsRootDir = unresolvedStatus(StorageFolderRole.BACKUPS_ROOT, volumeLabel, message),
            gameArchivesDir = unresolvedStatus(StorageFolderRole.GAME_ARCHIVES, volumeLabel, message),
            appBackupsDir = unresolvedStatus(StorageFolderRole.APP_BACKUPS, volumeLabel, message),
            createdCount = 0,
            missingRoles = StorageFolderRole.entries.toList(),
            legacyLocations = mergedLegacy,
            message = message,
            checkedAtMs = System.currentTimeMillis()
        )
    }

    private fun unresolvedStatus(
        role: StorageFolderRole,
        volumeLabel: String,
        error: String
    ) = ResolvedDirectoryStatus(
        role = role,
        displayPath = "$volumeLabel/${role.relativePath}/",
        exists = false,
        accessible = false,
        itemCount = 0,
        fileCount = 0,
        folderCount = 0,
        createdNow = false,
        error = error
    )

    private fun persistVerifiedTimestamp(context: Context, status: CrossworldsStorageStatus) {
        if (status.isReady) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putLong(KEY_LAST_INIT_MS, status.checkedAtMs)
                .apply()
        }
    }

    private data class DocEntry(
        val id: String,
        val name: String,
        val isDirectory: Boolean,
        val sizeBytes: Long
    )

    private fun queryDocDisplayName(
        resolver: ContentResolver,
        treeUri: Uri,
        docId: String
    ): String? {
        return try {
            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
            resolver.query(
                docUri,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null,
                null,
                null
            )?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun queryChildDocs(
        resolver: ContentResolver,
        treeUri: Uri,
        parentDocId: String
    ): List<DocEntry> = runCatching { queryChildDocsStrict(resolver, treeUri, parentDocId) }.getOrDefault(emptyList())

    private fun queryChildDocsStrict(
        resolver: ContentResolver,
        treeUri: Uri,
        parentDocId: String
    ): List<DocEntry> {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val result = mutableListOf<DocEntry>()
        resolver.query(
            childrenUri,
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE
            ),
            null,
            null,
            null
        )?.use { c ->
            val idIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
            val sizeIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
            while (c.moveToNext()) {
                val id = if (idIdx >= 0) c.getString(idIdx).orEmpty() else continue
                val name = if (nameIdx >= 0) c.getString(nameIdx).orEmpty() else continue
                val mime = if (mimeIdx >= 0) c.getString(mimeIdx).orEmpty() else ""
                val size = if (sizeIdx >= 0 && !c.isNull(sizeIdx)) c.getLong(sizeIdx) else 0L
                result.add(
                    DocEntry(
                        id = id,
                        name = name,
                        isDirectory = mime == DocumentsContract.Document.MIME_TYPE_DIR,
                        sizeBytes = size
                    )
                )
            }
        } ?: throw IllegalStateException("Storage provider returned null cursor.")
        return result
    }
}
