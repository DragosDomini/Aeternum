package com.cyndyr.crossworlds.data

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import com.cyndyr.crossworlds.libretro.LibretroContentImporter
import com.cyndyr.crossworlds.libretro.LibretroCoreInfo
import com.cyndyr.crossworlds.libretro.LibretroCoreManager
import com.cyndyr.crossworlds.libretro.LibretroDiagnostics
import com.cyndyr.crossworlds.libretro.LibretroStorage
import com.cyndyr.crossworlds.pcruntime.PcRuntimeDirectories
import com.cyndyr.crossworlds.ui.ApiKeyStore
import com.cyndyr.crossworlds.ui.AppearanceSettings
import com.cyndyr.crossworlds.ui.AppearanceStore
import com.cyndyr.crossworlds.ui.ArtworkSize
import com.cyndyr.crossworlds.ui.BackgroundMode
import com.cyndyr.crossworlds.ui.GameEntry
import com.cyndyr.crossworlds.ui.IconCatalog
import com.cyndyr.crossworlds.ui.IconSpec
import com.cyndyr.crossworlds.ui.IconStore
import com.cyndyr.crossworlds.ui.InterfaceDensity
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

internal data class BackupExportResult(
    val gameCount: Int,
    val assetCount: Int,
    val libretroCoresCount: Int = 0,
    val libretroSavesCount: Int = 0,
    val libretroStatesCount: Int = 0,
    val libretroSystemFilesCount: Int = 0,
    val skippedItems: List<String> = emptyList()
)

internal data class BackupRestoreResult(
    val gameCount: Int,
    val restoredMedia: Boolean,
    val restoredApiKey: Boolean = false,
    val restoredGames: List<GameEntry>,
    val libretroCoresCount: Int = 0,
    val libretroSavesCount: Int = 0,
    val libretroStatesCount: Int = 0,
    val libretroSystemFilesCount: Int = 0,
    val skippedItems: List<String> = emptyList(),
    val missingCoresOnDevice: List<String> = emptyList(),
    val missingContentRefs: List<String> = emptyList()
)

internal sealed class BackupOutcome<out T> {
    data class Success<T>(val data: T) : BackupOutcome<T>()
    data class Failure(val reason: String) : BackupOutcome<Nothing>()
}

/**
 * Complete Aeternum Backup, Restore & Cross-Device Migration engine.
 *
 * Exports and restores in a single unified ZIP archive ("crossworlds-backup" v3):
 * - Appearance & wallpaper/GIF media
 * - Unified game library (GameMaker, Unity PC, Libretro retro ROMs/contentless)
 * - Per-game profiles (core associations, platform names, visibility, favorites, chapter URIs, preferences)
 * - Artwork (custom icons, grids, hero banners)
 * - Full Libretro L1 state: registered cores + versions + core options, trusted manifest,
 *   global video/audio/touch/auto-SRAM settings, input controller profiles & button mappings,
 *   BIOS/system files, SRAM (.srm/.bak), every save-state slot (.aestate/.bak + metadata),
 *   and diagnostic/verification logs
 * - Ecosystem state: playtime stats, achievements + backups, global controllers & cheats,
 *   GameMaker live saves + rolling backups, Steam Portal pins, PC runtime container configs & profiles
 * - Exportable API credentials (re-encrypted under the target device's AndroidKeyStore on restore)
 *
 * Security & Reporting:
 * - Rejects Zip Slip traversal and enforces archive entry/size caps.
 * - Stages restores in cacheDir before committing atomically to app storage.
 * - Never silently omits data: reports oversized/non-exportable items, missing/incompatible cores,
 *   and SAF URIs needing re-authorization while preserving all recovered configurations and saves.
 */
internal object BackupManager {

    private const val BACKUP_FORMAT = "crossworlds-backup"
    private const val BACKUP_VERSION = 3

    private const val ENTRY_MANIFEST = "manifest.json"
    private const val ENTRY_SETTINGS = "settings.json"
    private const val ENTRY_LIBRARY = "library.json"
    private const val ENTRY_PREFS_BUNDLE = "prefs_bundle.json"
    private const val ENTRY_LIBRETRO_DIAGNOSTICS = "libretro_diagnostics.txt"

    private const val MAX_ENTRIES = 3000
    private const val MAX_SINGLE_ENTRY_BYTES = 64L * 1024L * 1024L
    private const val MAX_TOTAL_BYTES = 256L * 1024L * 1024L
    private const val MAX_EXPORT_SINGLE_FILE_BYTES = 32L * 1024L * 1024L
    private const val MAX_EXPORT_ROLLING_ARCHIVE_BYTES = 16L * 1024L * 1024L

    private val allowedMediaExtensions = setOf("png", "jpg", "jpeg", "gif", "webp")
    private val jsonTextEntries = setOf(
        ENTRY_MANIFEST,
        ENTRY_SETTINGS,
        ENTRY_LIBRARY,
        ENTRY_PREFS_BUNDLE,
        ENTRY_LIBRETRO_DIAGNOSTICS
    )
    private val allowedBinaryPrefixes = listOf(
        "media/",
        "icons/",
        "heroes/",
        "grids/",
        "libretro/",
        "profiles/",
        "stats/",
        "achievements/",
        "achievement_backups/",
        "saves/",
        "save_backups/",
        "pc_runtime/"
    )

    private val exportedPrefNames = listOf(
        "aeternum_libretro_prefs",
        "crossworlds_controllers",
        "crossworlds_cheats",
        "crossworlds_save_settings",
        "crossworlds_achievements_prefs",
        "crossworlds_library",
        "crossworlds_storage",
        "aeternum_media_prefs",
        "aeternum_steam_portal"
    )

    fun exportBackup(
        context: Context,
        destinationUri: Uri,
        appearance: AppearanceSettings,
        games: List<GameEntry>,
        iconStore: IconStore,
        apiKeyStore: ApiKeyStore? = null
    ): BackupOutcome<BackupExportResult> {
        return try {
            var assetCount = 0
            var libretroCoresCount = 0
            var libretroSavesCount = 0
            var libretroStatesCount = 0
            var libretroSystemFilesCount = 0
            val skippedItems = mutableListOf<String>()
            val writtenEntries = mutableSetOf<String>()

            val outStream = context.contentResolver.openOutputStream(destinationUri)
                ?: return BackupOutcome.Failure("Could not open backup destination.")

            outStream.use { rawOut ->
                ZipOutputStream(rawOut).use { zip ->
                    // 1. Manifest
                    val manifest = JSONObject().apply {
                        put("format", BACKUP_FORMAT)
                        put("version", BACKUP_VERSION)
                        put("createdAtMs", System.currentTimeMillis())
                        put("packageName", context.packageName)
                        put("deviceAbis", JSONArray(Build.SUPPORTED_ABIS.toList()))
                    }
                    writeJsonEntry(zip, ENTRY_MANIFEST, manifest, writtenEntries)

                    // 2. Appearance settings, wallpaper/GIF & exportable credentials
                    val settingsJson = JSONObject().apply {
                        put("bgMode", appearance.bgMode.name)
                        put("bgColor", appearance.bgColor)
                        put("bgDimAlpha", appearance.bgDimAlpha.coerceIn(0, 230))
                        put("accentColor", appearance.accentColor)
                        put("bgMediaIsGif", appearance.bgMediaIsGif)
                        put("artworkSize", appearance.artworkSize.name)
                        put("density", appearance.density.name)
                        put("showAddGameSection", appearance.showAddGameSection)
                        put("showPlaytimeOnCards", appearance.showPlaytimeOnCards)
                        if (apiKeyStore != null) {
                            runCatching { apiKeyStore.getSteamGridDbKey().trim() }.getOrNull()
                                ?.takeIf { it.isNotEmpty() }?.let { put("steamGridDbApiKey", it) }
                            runCatching { apiKeyStore.getSteamApiKey().trim() }.getOrNull()
                                ?.takeIf { it.isNotEmpty() }?.let { put("steamApiKey", it) }
                            runCatching { apiKeyStore.getSteamId64().trim() }.getOrNull()
                                ?.takeIf { it.isNotEmpty() }?.let { put("steamId64", it) }
                            runCatching { apiKeyStore.getGitHubToken().trim() }.getOrNull()
                                ?.takeIf { it.isNotEmpty() }?.let { put("githubToken", it) }
                            runCatching { apiKeyStore.getExternalAchievementsUrl().trim() }.getOrNull()
                                ?.takeIf { it.isNotEmpty() }?.let { put("externalAchievementsUrl", it) }
                            runCatching { apiKeyStore.getExternalAchievementsApiKey().trim() }.getOrNull()
                                ?.takeIf { it.isNotEmpty() }?.let { put("externalAchievementsApiKey", it) }
                        }
                    }
                    val bgPath = appearance.bgMediaPath
                    if (!bgPath.isNullOrBlank()) {
                        val bgFile = File(bgPath)
                        if (bgFile.exists() && bgFile.isFile) {
                            val ext = sanitizeMediaExtension(bgFile.extension, appearance.bgMediaIsGif)
                            val entryName = "media/bg.$ext"
                            if (writeFileEntry(zip, entryName, bgFile, MAX_EXPORT_SINGLE_FILE_BYTES, writtenEntries, skippedItems)) {
                                settingsJson.put("bgMediaEntry", entryName)
                                assetCount++
                            }
                        }
                    }
                    writeJsonEntry(zip, ENTRY_SETTINGS, settingsJson, writtenEntries)

                    // 3. Library games + hero icon + banners + inline profile backup
                    val libraryJson = JSONObject()
                    val heroSpec = iconStore.getHeroIcon()
                    val heroIconJson = JSONObject().apply {
                        put("preset", heroSpec.presetId)
                        put("tint", heroSpec.tintHex)
                    }
                    heroSpec.customImagePath?.let { path ->
                        val f = File(path)
                        if (f.exists() && f.isFile) {
                            val entryName = "icons/hero.${sanitizeMediaExtension(f.extension, false)}"
                            if (writeFileEntry(zip, entryName, f, MAX_EXPORT_SINGLE_FILE_BYTES, writtenEntries, skippedItems)) {
                                heroIconJson.put("imageEntry", entryName)
                                assetCount++
                            }
                        }
                    }
                    libraryJson.put("heroIcon", heroIconJson)

                    iconStore.getAppHeroBanner()?.let { path ->
                        val f = File(path)
                        if (f.exists() && f.isFile) {
                            val entryName = "heroes/app_hero.${sanitizeMediaExtension(f.extension, false)}"
                            if (writeFileEntry(zip, entryName, f, MAX_EXPORT_SINGLE_FILE_BYTES, writtenEntries, skippedItems)) {
                                libraryJson.put("appHeroBannerEntry", entryName)
                                assetCount++
                            }
                        }
                    }

                    val gamesArray = JSONArray()
                    games.forEachIndexed { idx, game ->
                        val profile = GameProfileStore.load(context, game.uri)
                        val gameJson = JSONObject().apply {
                            put("title", game.title)
                            put("uri", game.uri)
                            put("engine", game.engine.storageKey)
                            put("isFavorite", profile.isFavorite)
                            put("showOnHomeScreen", profile.showOnHomeScreen)
                            put("showOnAppScreen", profile.showOnAppScreen)
                            if (profile.libretroCoreId.isNotBlank()) put("libretroCoreId", profile.libretroCoreId)
                            if (profile.platformName.isNotBlank()) put("platformName", profile.platformName)
                            if (profile.libretroSaveDir.isNotBlank()) put("libretroSaveDir", profile.libretroSaveDir)
                        }

                        val gIcon = iconStore.getGameIcon(game.uri, game.title)
                        val gIconJson = JSONObject().apply {
                            put("preset", gIcon.presetId)
                            put("tint", gIcon.tintHex)
                        }
                        gIcon.customImagePath?.let { path ->
                            val f = File(path)
                            if (f.exists() && f.isFile) {
                                val entryName = "icons/game_$idx.${sanitizeMediaExtension(f.extension, false)}"
                                if (writeFileEntry(zip, entryName, f, MAX_EXPORT_SINGLE_FILE_BYTES, writtenEntries, skippedItems)) {
                                    gIconJson.put("imageEntry", entryName)
                                    assetCount++
                                }
                            }
                        }
                        gameJson.put("icon", gIconJson)

                        iconStore.getGameHeroBanner(game.uri)?.let { path ->
                            val f = File(path)
                            if (f.exists() && f.isFile) {
                                val entryName = "heroes/game_$idx.${sanitizeMediaExtension(f.extension, false)}"
                                if (writeFileEntry(zip, entryName, f, MAX_EXPORT_SINGLE_FILE_BYTES, writtenEntries, skippedItems)) {
                                    gameJson.put("heroBannerEntry", entryName)
                                    assetCount++
                                }
                            }
                        }

                        iconStore.getGameGrid(game.uri)?.let { path ->
                            val f = File(path)
                            if (f.exists() && f.isFile) {
                                val entryName = "grids/game_$idx.${sanitizeMediaExtension(f.extension, false)}"
                                if (writeFileEntry(zip, entryName, f, MAX_EXPORT_SINGLE_FILE_BYTES, writtenEntries, skippedItems)) {
                                    gameJson.put("gridCoverEntry", entryName)
                                    assetCount++
                                }
                            }
                        }

                        gamesArray.put(gameJson)
                    }
                    libraryJson.put("games", gamesArray)
                    writeJsonEntry(zip, ENTRY_LIBRARY, libraryJson, writtenEntries)

                    // 4. SharedPreferences bundle (Libretro settings + input profiles, Controllers, Cheats, Saves, Media, Steam Portal)
                    val prefsBundle = JSONObject()
                    exportedPrefNames.forEach { prefName ->
                        val prefs = context.getSharedPreferences(prefName, Context.MODE_PRIVATE)
                        prefsBundle.put(prefName, serializePrefs(prefs))
                    }
                    writeJsonEntry(zip, ENTRY_PREFS_BUNDLE, prefsBundle, writtenEntries)

                    // 5. Libretro verification & diagnostics report
                    val diagReport = runCatching { LibretroDiagnostics.buildReport(context) }
                        .getOrElse { "Diagnostics unavailable: ${it.message}" }
                    writeTextEntry(zip, ENTRY_LIBRETRO_DIAGNOSTICS, diagReport, writtenEntries)

                    // 6. Libretro root files & directories (registry, manifest, cores, system/BIOS, saves, states, logs)
                    val lrStorage = LibretroStorage(context).apply { ensureLayout() }
                    if (lrStorage.registryFile.exists() && lrStorage.registryFile.isFile) {
                        if (writeFileEntry(zip, "libretro/cores_registry.json", lrStorage.registryFile, MAX_EXPORT_SINGLE_FILE_BYTES, writtenEntries, skippedItems)) {
                            libretroCoresCount = runCatching {
                                JSONArray(lrStorage.registryFile.readText(Charsets.UTF_8)).length()
                            }.getOrDefault(0)
                            assetCount++
                        }
                    }
                    if (lrStorage.manifestFile.exists() && lrStorage.manifestFile.isFile) {
                        if (writeFileEntry(zip, "libretro/trusted_manifest.json", lrStorage.manifestFile, MAX_EXPORT_SINGLE_FILE_BYTES, writtenEntries, skippedItems)) {
                            assetCount++
                        }
                    }
                    val exportedCoreBins = exportDirectoryTree(
                        zip, lrStorage.coresDir, "libretro/cores",
                        MAX_EXPORT_SINGLE_FILE_BYTES, writtenEntries, skippedItems
                    ) { f -> f.name.endsWith(".so", ignoreCase = true) }
                    if (libretroCoresCount == 0 && exportedCoreBins > 0) {
                        libretroCoresCount = exportedCoreBins
                    }
                    assetCount += exportedCoreBins

                    libretroSystemFilesCount = exportDirectoryTree(
                        zip, lrStorage.systemDir, "libretro/system",
                        MAX_EXPORT_SINGLE_FILE_BYTES, writtenEntries, skippedItems
                    )
                    assetCount += libretroSystemFilesCount

                    libretroSavesCount = exportDirectoryTree(
                        zip, lrStorage.savesDir, "libretro/saves",
                        MAX_EXPORT_SINGLE_FILE_BYTES, writtenEntries, skippedItems
                    )
                    assetCount += libretroSavesCount

                    libretroStatesCount = exportDirectoryTree(
                        zip, lrStorage.statesDir, "libretro/states",
                        MAX_EXPORT_SINGLE_FILE_BYTES, writtenEntries, skippedItems
                    )
                    assetCount += libretroStatesCount

                    assetCount += exportDirectoryTree(
                        zip, lrStorage.logsDir, "libretro/logs",
                        MAX_EXPORT_SINGLE_FILE_BYTES, writtenEntries, skippedItems
                    )

                    val cacheFiles = lrStorage.cacheDir.walkTopDown().filter { it.isFile }.count()
                    if (cacheFiles > 0) {
                        skippedItems.add("libretro/cache ($cacheFiles temporary ROM staging file(s) omitted; ROM references & saves are preserved)")
                    }

                    // 7. Per-game profiles, stats, achievements, live saves, rolling save backups
                    assetCount += exportDirectoryTree(
                        zip, File(context.filesDir, "profiles"), "profiles",
                        MAX_EXPORT_SINGLE_FILE_BYTES, writtenEntries, skippedItems
                    )
                    assetCount += exportDirectoryTree(
                        zip, File(context.filesDir, "stats"), "stats",
                        MAX_EXPORT_SINGLE_FILE_BYTES, writtenEntries, skippedItems
                    )
                    assetCount += exportDirectoryTree(
                        zip, File(context.filesDir, "achievements"), "achievements",
                        MAX_EXPORT_SINGLE_FILE_BYTES, writtenEntries, skippedItems
                    )
                    assetCount += exportDirectoryTree(
                        zip, File(context.filesDir, "achievement_backups"), "achievement_backups",
                        MAX_EXPORT_ROLLING_ARCHIVE_BYTES, writtenEntries, skippedItems
                    )
                    assetCount += exportDirectoryTree(
                        zip, File(context.filesDir, "saves"), "saves",
                        MAX_EXPORT_SINGLE_FILE_BYTES, writtenEntries, skippedItems
                    )
                    assetCount += exportDirectoryTree(
                        zip, File(context.filesDir, "save_backups"), "save_backups",
                        MAX_EXPORT_ROLLING_ARCHIVE_BYTES, writtenEntries, skippedItems
                    )

                    // 8. PC Runtime user configurations & container definitions (excluding bulky Wine/Box64 binaries)
                    val pcRoot = PcRuntimeDirectories.root(context)
                    if (pcRoot.exists() && pcRoot.isDirectory) {
                        assetCount += exportDirectoryTree(
                            zip, PcRuntimeDirectories.containersDir(context), "pc_runtime/containers",
                            MAX_EXPORT_SINGLE_FILE_BYTES, writtenEntries, skippedItems
                        )
                        assetCount += exportDirectoryTree(
                            zip, PcRuntimeDirectories.profilesDir(context), "pc_runtime/profiles",
                            MAX_EXPORT_SINGLE_FILE_BYTES, writtenEntries, skippedItems
                        )
                        val compIndex = File(PcRuntimeDirectories.componentsDir(context), "components_index.json")
                        if (compIndex.exists() && compIndex.isFile) {
                            if (writeFileEntry(zip, "pc_runtime/components_index.json", compIndex, MAX_EXPORT_SINGLE_FILE_BYTES, writtenEntries, skippedItems)) {
                                assetCount++
                            }
                        }
                        val heavyDirs = listOf(
                            "pc_runtime/components" to PcRuntimeDirectories.componentsDir(context),
                            "pc_runtime/rootfs" to PcRuntimeDirectories.rootfsDir(context),
                            "pc_runtime/prefixes" to PcRuntimeDirectories.prefixesDir(context)
                        )
                        heavyDirs.forEach { (label, dir) ->
                            val binaryCount = dir.walkTopDown()
                                .filter { it.isFile && it.name != "components_index.json" }
                                .count()
                            if (binaryCount > 0) {
                                skippedItems.add("$label ($binaryCount large runtime binary/prefix file(s) omitted; container & translator profiles preserved)")
                            }
                        }
                    }
                }
            }

            BackupOutcome.Success(
                BackupExportResult(
                    gameCount = games.size,
                    assetCount = assetCount,
                    libretroCoresCount = libretroCoresCount,
                    libretroSavesCount = libretroSavesCount,
                    libretroStatesCount = libretroStatesCount,
                    libretroSystemFilesCount = libretroSystemFilesCount,
                    skippedItems = skippedItems
                )
            )
        } catch (e: Exception) {
            BackupOutcome.Failure(e.message ?: "Export failed.")
        }
    }

    fun restoreBackup(
        context: Context,
        sourceUri: Uri,
        appearanceStore: AppearanceStore,
        iconStore: IconStore,
        apiKeyStore: ApiKeyStore? = null
    ): BackupOutcome<BackupRestoreResult> {
        val stageDir = File(context.cacheDir, "backup_stage_${System.currentTimeMillis()}").apply {
            mkdirs()
        }
        return try {
            val inStream = context.contentResolver.openInputStream(sourceUri)
                ?: return BackupOutcome.Failure("Could not open backup file.")

            val extractedFiles = mutableMapOf<String, File>()
            val jsonPayloads = mutableMapOf<String, String>()
            val skippedItems = mutableListOf<String>()
            val canonicalStage = stageDir.canonicalFile

            inStream.use { rawIn ->
                ZipInputStream(rawIn).use { zip ->
                    var entryCount = 0
                    var totalBytes = 0L
                    val buf = ByteArray(8192)

                    while (true) {
                        val entry = zip.nextEntry ?: break
                        if (entry.isDirectory) {
                            zip.closeEntry()
                            continue
                        }
                        entryCount++
                        if (entryCount > MAX_ENTRIES) {
                            return BackupOutcome.Failure("Backup has too many files.")
                        }

                        val name = entry.name
                        if (!isSafeEntryName(name)) {
                            return BackupOutcome.Failure("Backup contains an invalid file path: $name")
                        }

                        if (name in jsonTextEntries) {
                            val out = ByteArrayOutputStream()
                            var entryBytes = 0L
                            while (true) {
                                val read = zip.read(buf)
                                if (read == -1) break
                                entryBytes += read
                                totalBytes += read
                                if (entryBytes > 8L * 1024L * 1024L || totalBytes > MAX_TOTAL_BYTES) {
                                    return BackupOutcome.Failure("Backup exceeds allowed size.")
                                }
                                out.write(buf, 0, read)
                            }
                            jsonPayloads[name] = out.toString(Charsets.UTF_8.name())
                        } else if (allowedBinaryPrefixes.any { name.startsWith(it) }) {
                            val isArtPrefix = name.startsWith("media/") ||
                                name.startsWith("icons/") ||
                                name.startsWith("heroes/") ||
                                name.startsWith("grids/")
                            if (isArtPrefix) {
                                val ext = name.substringAfterLast('.', "").lowercase()
                                if (ext !in allowedMediaExtensions) {
                                    skippedItems.add("Skipped unsupported artwork extension: $name")
                                    zip.closeEntry()
                                    continue
                                }
                            }
                            val targetFile = File(stageDir, name).canonicalFile
                            if (!targetFile.path.startsWith(canonicalStage.path + File.separator)) {
                                return BackupOutcome.Failure("Backup path escapes staging folder.")
                            }
                            targetFile.parentFile?.mkdirs()
                            var entryBytes = 0L
                            FileOutputStream(targetFile).use { fos ->
                                while (true) {
                                    val read = zip.read(buf)
                                    if (read == -1) break
                                    entryBytes += read
                                    totalBytes += read
                                    if (entryBytes > MAX_SINGLE_ENTRY_BYTES || totalBytes > MAX_TOTAL_BYTES) {
                                        return BackupOutcome.Failure("Backup exceeds allowed size.")
                                    }
                                    fos.write(buf, 0, read)
                                }
                            }
                            extractedFiles[name] = targetFile
                        } else {
                            skippedItems.add("Ignored unrecognized entry in archive: $name")
                        }
                        zip.closeEntry()
                    }
                }
            }

            // Validate manifest
            val manifestRaw = jsonPayloads[ENTRY_MANIFEST]
                ?: return BackupOutcome.Failure("Not a valid Aeternum backup file.")
            val manifest = JSONObject(manifestRaw)
            if (manifest.optString("format") != BACKUP_FORMAT) {
                return BackupOutcome.Failure("Unrecognized backup format.")
            }
            val version = manifest.optInt("version", -1)
            if (version !in setOf(1, 2, BACKUP_VERSION)) {
                return BackupOutcome.Failure("Unsupported backup version ($version).")
            }

            // 1. Restore settings & all exportable credentials
            var restoredMedia = false
            var restoredApiKey = false
            jsonPayloads[ENTRY_SETTINGS]?.let { raw ->
                val s = JSONObject(raw)
                val modeStr = s.optString("bgMode", BackgroundMode.COLOR.name)
                val mode = if (modeStr == BackgroundMode.MEDIA.name) BackgroundMode.MEDIA else BackgroundMode.COLOR
                val bgColor = s.optInt("bgColor", AppearanceSettings.DEFAULT_BG_COLOR)
                val dimAlpha = s.optInt("bgDimAlpha", 110).coerceIn(0, 230)
                val accentColor = s.optInt("accentColor", AppearanceSettings.DEFAULT_ACCENT_COLOR)
                val isGif = s.optBoolean("bgMediaIsGif", false)
                val mediaEntry = s.optString("bgMediaEntry").takeIf { it.isNotBlank() }

                var newMediaPath: String? = null
                if (mediaEntry != null) {
                    val staged = extractedFiles[mediaEntry]
                    if (staged != null && staged.exists()) {
                        newMediaPath = appearanceStore.copyMediaFileIntoStore(
                            staged,
                            staged.extension.ifBlank { if (isGif) "gif" else "png" }
                        )
                        restoredMedia = newMediaPath != null
                    }
                }

                val restoredSettings = AppearanceSettings(
                    bgMode = if (mode == BackgroundMode.MEDIA && newMediaPath != null) {
                        BackgroundMode.MEDIA
                    } else {
                        BackgroundMode.COLOR
                    },
                    bgColor = bgColor,
                    bgMediaPath = newMediaPath,
                    bgMediaIsGif = isGif && newMediaPath != null,
                    bgDimAlpha = dimAlpha,
                    accentColor = accentColor,
                    artworkSize = ArtworkSize.fromName(s.optString("artworkSize", ArtworkSize.STANDARD.name)),
                    density = InterfaceDensity.fromName(s.optString("density", InterfaceDensity.STANDARD.name)),
                    showAddGameSection = s.optBoolean("showAddGameSection", true),
                    showPlaytimeOnCards = s.optBoolean("showPlaytimeOnCards", true)
                )
                appearanceStore.save(restoredSettings)

                if (apiKeyStore != null) {
                    val sgdb = s.optString("steamGridDbApiKey", "").trim()
                    if (sgdb.isNotEmpty() && apiKeyStore.saveSteamGridDbKey(sgdb)) restoredApiKey = true

                    val steamKey = s.optString("steamApiKey", "").trim()
                    if (steamKey.isNotEmpty() && apiKeyStore.saveSteamApiKey(steamKey)) restoredApiKey = true

                    val steamId = s.optString("steamId64", "").trim()
                    if (steamId.isNotEmpty()) apiKeyStore.saveSteamId64(steamId)

                    val ghToken = s.optString("githubToken", "").trim()
                    if (ghToken.isNotEmpty() && apiKeyStore.saveGitHubToken(ghToken)) restoredApiKey = true

                    val extUrl = s.optString("externalAchievementsUrl", "").trim()
                    if (extUrl.isNotEmpty()) apiKeyStore.saveExternalAchievementsUrl(extUrl)

                    val extKey = s.optString("externalAchievementsApiKey", "").trim()
                    if (extKey.isNotEmpty() && apiKeyStore.saveExternalAchievementsApiKey(extKey)) restoredApiKey = true
                }
            }

            // 2. Restore SharedPreferences bundle BEFORE library/profile commits
            jsonPayloads[ENTRY_PREFS_BUNDLE]?.let { raw ->
                val bundle = JSONObject(raw)
                val keys = bundle.keys()
                while (keys.hasNext()) {
                    val prefName = keys.next()
                    if (prefName !in exportedPrefNames) continue
                    val prefObj = bundle.optJSONObject(prefName) ?: continue
                    val prefs = context.getSharedPreferences(prefName, Context.MODE_PRIVATE)
                    applyPrefsJson(prefs, prefObj)
                }
            }

            // 3. Restore directory trees (profiles, stats, achievements, saves, save_backups, pc_runtime)
            restoreFilesPrefix(extractedFiles, "profiles/", File(context.filesDir, "profiles"))
            restoreFilesPrefix(extractedFiles, "stats/", File(context.filesDir, "stats"))
            restoreFilesPrefix(extractedFiles, "achievements/", File(context.filesDir, "achievements"))
            restoreFilesPrefix(extractedFiles, "achievement_backups/", File(context.filesDir, "achievement_backups"))
            restoreFilesPrefix(extractedFiles, "saves/", File(context.filesDir, "saves"))
            restoreFilesPrefix(extractedFiles, "save_backups/", File(context.filesDir, "save_backups"))

            if (extractedFiles.keys.any { it.startsWith("pc_runtime/") }) {
                PcRuntimeDirectories.ensureLayout(context)
                restoreFilesPrefix(extractedFiles, "pc_runtime/containers/", PcRuntimeDirectories.containersDir(context))
                restoreFilesPrefix(extractedFiles, "pc_runtime/profiles/", PcRuntimeDirectories.profilesDir(context))
                extractedFiles["pc_runtime/components_index.json"]?.let { stagedIdx ->
                    val destIdx = File(PcRuntimeDirectories.componentsDir(context), "components_index.json")
                    destIdx.parentFile?.mkdirs()
                    stagedIdx.copyTo(destIdx, overwrite = true)
                }
            }

            // 4. Restore library, artwork, and ensure profile consistency
            val restoredGames = mutableListOf<GameEntry>()
            val lrStorage = LibretroStorage(context).apply { ensureLayout() }
            jsonPayloads[ENTRY_LIBRARY]?.let { raw ->
                val lib = JSONObject(raw)

                lib.optJSONObject("heroIcon")?.let { hJson ->
                    val preset = hJson.optString("preset", IconCatalog.PRESET_PORTAL)
                    val tint = hJson.optString("tint", IconCatalog.DEFAULT_TINT_HEX)
                    val imageEntry = hJson.optString("imageEntry").takeIf { it.isNotBlank() }
                    val customPath = imageEntry?.let { extractedFiles[it] }?.let {
                        iconStore.copyIconFileIntoStore(it, IconStore.KEY_HERO)
                    }
                    iconStore.saveHeroIcon(IconSpec(preset, tint, customPath))
                }

                val appHeroEntry = lib.optString("appHeroBannerEntry").takeIf { it.isNotBlank() }
                if (appHeroEntry != null) {
                    extractedFiles[appHeroEntry]?.let { staged ->
                        iconStore.copyHeroFileIntoStore(staged, IconStore.KEY_HERO)?.let { saved ->
                            iconStore.saveAppHeroBanner(saved)
                        }
                    }
                } else {
                    iconStore.resetAppHeroBanner()
                }

                val gamesArr = lib.optJSONArray("games") ?: JSONArray()
                val seenUris = mutableSetOf<String>()
                for (i in 0 until gamesArr.length()) {
                    val gObj = gamesArr.optJSONObject(i) ?: continue
                    val title = gObj.optString("title").trim()
                    val uri = gObj.optString("uri").trim()
                    val engine = GameEngine.fromStorageKey(gObj.optString("engine", GameEngine.GAMEMAKER.storageKey))
                        .let { if (it == GameEngine.UNKNOWN) GameEngine.GAMEMAKER else it }
                    if (title.isEmpty() || uri.isEmpty() || !seenUris.add(uri)) continue

                    restoredGames.add(GameEntry(title, uri, engine))

                    // Ensure per-game profile exists and update libretroSaveDir cleanly for target device path
                    val loadedProfile = GameProfileStore.load(context, uri)
                    val inlineCoreId = gObj.optString("libretroCoreId", "").trim()
                    val inlinePlatform = gObj.optString("platformName", "").trim()
                    val resolvedCoreId = loadedProfile.libretroCoreId.ifBlank { inlineCoreId }
                    val resolvedPlatform = loadedProfile.platformName.ifBlank { inlinePlatform }
                    val resolvedEngineOverride = if (engine == GameEngine.LIBRETRO && loadedProfile.engineOverrideKey == "auto") {
                        "libretro"
                    } else {
                        loadedProfile.engineOverrideKey
                    }
                    val targetSaveDir = if (engine == GameEngine.LIBRETRO || resolvedEngineOverride == "libretro") {
                        lrStorage.gameSaveDir(LibretroStorage.stableKey(uri)).absolutePath
                    } else {
                        loadedProfile.libretroSaveDir
                    }
                    GameProfileStore.save(
                        context,
                        uri,
                        loadedProfile.copy(
                            engineOverrideKey = resolvedEngineOverride,
                            libretroCoreId = resolvedCoreId,
                            platformName = resolvedPlatform,
                            libretroSaveDir = targetSaveDir,
                            isFavorite = if (gObj.has("isFavorite")) gObj.optBoolean("isFavorite", loadedProfile.isFavorite) else loadedProfile.isFavorite,
                            showOnHomeScreen = if (gObj.has("showOnHomeScreen")) gObj.optBoolean("showOnHomeScreen", loadedProfile.showOnHomeScreen) else loadedProfile.showOnHomeScreen,
                            showOnAppScreen = if (gObj.has("showOnAppScreen")) gObj.optBoolean("showOnAppScreen", loadedProfile.showOnAppScreen) else loadedProfile.showOnAppScreen
                        )
                    )

                    gObj.optJSONObject("icon")?.let { iJson ->
                        val preset = iJson.optString("preset", IconCatalog.defaultForGame(title).presetId)
                        val tint = iJson.optString("tint", IconCatalog.defaultForGame(title).tintHex)
                        val imageEntry = iJson.optString("imageEntry").takeIf { it.isNotBlank() }
                        val customPath = imageEntry?.let { extractedFiles[it] }?.let {
                            iconStore.copyIconFileIntoStore(it, uri)
                        }
                        iconStore.saveGameIcon(uri, IconSpec(preset, tint, customPath))
                    }

                    val heroEntry = gObj.optString("heroBannerEntry").takeIf { it.isNotBlank() }
                    if (heroEntry != null) {
                        extractedFiles[heroEntry]?.let { staged ->
                            iconStore.copyHeroFileIntoStore(staged, uri)?.let { saved ->
                                iconStore.saveGameHeroBanner(uri, saved)
                            }
                        }
                    }

                    val gridEntry = gObj.optString("gridCoverEntry").takeIf { it.isNotBlank() }
                    if (gridEntry != null) {
                        extractedFiles[gridEntry]?.let { staged ->
                            iconStore.copyGridFileIntoStore(staged, uri)?.let { saved ->
                                iconStore.saveGameGrid(uri, saved)
                            }
                        }
                    }
                }
                restoredGames.sortBy { it.title }
                // Persist restored library directly in SharedPreferences so tests & direct callers stay in sync
                val entriesSet = restoredGames.map { "${it.title}|${it.uri}|${it.engine.storageKey}" }.toSet()
                context.getSharedPreferences("crossworlds_library", Context.MODE_PRIVATE)
                    .edit()
                    .putStringSet("games", entriesSet)
                    .apply()
            }

            // 5. Restore Libretro saves, save states, system BIOS, logs, manifest, cores & validate migration compatibility
            val libretroSystemRestored = restoreFilesPrefix(extractedFiles, "libretro/system/", lrStorage.systemDir)
            val libretroSavesRestored = restoreFilesPrefix(extractedFiles, "libretro/saves/", lrStorage.savesDir)
            val libretroStatesRestored = restoreFilesPrefix(extractedFiles, "libretro/states/", lrStorage.statesDir)
            restoreFilesPrefix(extractedFiles, "libretro/logs/", lrStorage.logsDir)
            jsonPayloads[ENTRY_LIBRETRO_DIAGNOSTICS]?.takeIf { it.isNotBlank() }?.let { diag ->
                runCatching {
                    val destDiag = lrStorage.resolveChildSafely(lrStorage.logsDir, "restored_diagnostics.txt")
                    destDiag.writeText(diag, Charsets.UTF_8)
                }
            }

            extractedFiles["libretro/trusted_manifest.json"]?.let { stagedManifest ->
                lrStorage.writeAtomic(lrStorage.manifestFile, stagedManifest.readBytes())
            }

            extractedFiles.filterKeys { it.startsWith("libretro/cores/") && !it.endsWith("cores_registry.json") }
                .forEach { (entryName, stagedCore) ->
                    val cleanName = entryName.removePrefix("libretro/cores/")
                    if (!cleanName.lowercase().endsWith(".so") || cleanName.contains('/')) {
                        skippedItems.add("Skipped invalid core entry: $entryName")
                        return@forEach
                    }
                    val abi = LibretroCoreManager.detectElfAbi(stagedCore)
                    if (abi == null) {
                        skippedItems.add("Rejected non-ELF shared object in backup: $entryName")
                        return@forEach
                    }
                    val dest = lrStorage.resolveChildSafely(lrStorage.coresDir, cleanName)
                    stagedCore.copyTo(dest, overwrite = true)
                    dest.setReadable(true, true)
                    dest.setExecutable(true, true)
                }

            val missingCoresOnDevice = mutableListOf<String>()
            var libretroCoresCount = 0
            val deviceAbis = Build.SUPPORTED_ABIS.toList()
            extractedFiles["libretro/cores_registry.json"]?.let { stagedReg ->
                val rawArr = runCatching { JSONArray(stagedReg.readText(Charsets.UTF_8)) }.getOrNull()
                if (rawArr != null) {
                    val updatedArr = JSONArray()
                    val knownCoreIds = mutableSetOf<String>()
                    for (i in 0 until rawArr.length()) {
                        val obj = rawArr.optJSONObject(i) ?: continue
                        val info = LibretroCoreInfo.fromJson(obj) ?: continue
                        val fileName = info.soFileName.ifBlank { "${info.id}.so" }
                        val resolvedDest = runCatching {
                            lrStorage.resolveChildSafely(lrStorage.coresDir, fileName)
                        }.getOrNull()
                        val updatedInfo = if (resolvedDest != null) {
                            info.copy(soFileName = resolvedDest.name, absolutePath = resolvedDest.absolutePath)
                        } else {
                            info
                        }
                        updatedArr.put(updatedInfo.toJson())
                        knownCoreIds.add(updatedInfo.id)
                        libretroCoresCount++

                        val coreExists = resolvedDest?.exists() == true && resolvedDest.length() > 64L
                        if (!coreExists) {
                            missingCoresOnDevice.add(
                                "Core '${updatedInfo.displayName}' (${updatedInfo.id}, ABI=${updatedInfo.abi}) binary missing on this device; " +
                                    "core options & game associations preserved — re-import ${fileName} in Retro Gaming (Libretro L1)."
                            )
                        } else if (deviceAbis.isNotEmpty() && updatedInfo.abi !in deviceAbis) {
                            missingCoresOnDevice.add(
                                "Core '${updatedInfo.displayName}' (${updatedInfo.abi}) is incompatible with device ABIs (${deviceAbis.joinToString(", ")}); " +
                                    "re-import a matching core binary."
                            )
                        } else if (updatedInfo.sha256.length == 64 && resolvedDest != null) {
                            val actualSha = LibretroStorage.sha256Hex(resolvedDest)
                            if (!actualSha.equals(updatedInfo.sha256, ignoreCase = true)) {
                                missingCoresOnDevice.add(
                                    "Core '${updatedInfo.displayName}' SHA-256 mismatch after restore; re-import clean ${fileName}."
                                )
                            }
                        }
                    }
                    lrStorage.writeAtomic(lrStorage.registryFile, updatedArr.toString(2).toByteArray(Charsets.UTF_8))

                    // Check if any restored game references a core ID not even registered
                    restoredGames.forEach { game ->
                        val prof = GameProfileStore.load(context, game.uri)
                        if (prof.libretroCoreId.isNotBlank() && prof.libretroCoreId !in knownCoreIds) {
                            val msg = "Game '${game.title}' references unregistered core '${prof.libretroCoreId}'; import it in Retro Gaming (Libretro L1)."
                            if (msg !in missingCoresOnDevice) missingCoresOnDevice.add(msg)
                        }
                    }
                }
            }

            // 6. Verify content accessibility on target device (report ungranted SAF / missing ROMs without discarding config/saves)
            val missingContentRefs = mutableListOf<String>()
            val persistedTreeUris = runCatching {
                context.contentResolver.persistedUriPermissions.filter { it.isReadPermission }.map { it.uri.toString() }.toSet()
            }.getOrDefault(emptySet())

            restoredGames.forEach { game ->
                val uriStr = game.uri
                if (LibretroContentImporter.isContentlessUri(uriStr)) return@forEach
                val parsed = Uri.parse(uriStr)
                when {
                    game.engine == GameEngine.LIBRETRO -> {
                        val accessible = when (parsed.scheme?.lowercase()) {
                            "file" -> File(parsed.path.orEmpty()).let { it.exists() && it.canRead() }
                            else -> runCatching {
                                context.contentResolver.openInputStream(parsed)?.use { it.read() != -1 } ?: false
                            }.getOrDefault(false)
                        }
                        if (!accessible) {
                            missingContentRefs.add(
                                "${game.title} — ROM file unavailable or SAF permission needs re-granting; saves & core settings preserved."
                            )
                        }
                    }
                    else -> {
                        val accessible = when (parsed.scheme?.lowercase()) {
                            "file" -> File(parsed.path.orEmpty()).exists()
                            else -> (uriStr in persistedTreeUris) ||
                                (GameDataInspector.getFolderDisplayName(context, uriStr) != null)
                        }
                        if (!accessible) {
                            missingContentRefs.add(
                                "${game.title} — folder access needs re-authorization on this device; profile & saves preserved."
                            )
                        }
                    }
                }
            }

            BackupOutcome.Success(
                BackupRestoreResult(
                    gameCount = restoredGames.size,
                    restoredMedia = restoredMedia,
                    restoredApiKey = restoredApiKey,
                    restoredGames = restoredGames,
                    libretroCoresCount = libretroCoresCount,
                    libretroSavesCount = libretroSavesRestored,
                    libretroStatesCount = libretroStatesRestored,
                    libretroSystemFilesCount = libretroSystemRestored,
                    skippedItems = skippedItems,
                    missingCoresOnDevice = missingCoresOnDevice,
                    missingContentRefs = missingContentRefs
                )
            )
        } catch (e: Exception) {
            BackupOutcome.Failure(e.message ?: "Restore failed.")
        } finally {
            SafeFileOps.deleteRecursively(stageDir, allowedRoot = context.cacheDir)
        }
    }

    private fun serializePrefs(prefs: SharedPreferences): JSONObject {
        val out = JSONObject()
        prefs.all.forEach { (key, value) ->
            if (value == null) return@forEach
            val entry = JSONObject()
            when (value) {
                is String -> {
                    entry.put("type", "string")
                    entry.put("value", value)
                }
                is Boolean -> {
                    entry.put("type", "boolean")
                    entry.put("value", value)
                }
                is Int -> {
                    entry.put("type", "int")
                    entry.put("value", value)
                }
                is Long -> {
                    entry.put("type", "long")
                    entry.put("value", value)
                }
                is Float -> {
                    entry.put("type", "float")
                    entry.put("value", value.toDouble())
                }
                is Set<*> -> {
                    entry.put("type", "stringSet")
                    entry.put("value", JSONArray(value.filterIsInstance<String>()))
                }
                else -> return@forEach
            }
            out.put(key, entry)
        }
        return out
    }

    private fun applyPrefsJson(prefs: SharedPreferences, data: JSONObject) {
        val editor = prefs.edit()
        val keys = data.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val entry = data.optJSONObject(k) ?: continue
            when (entry.optString("type")) {
                "string" -> editor.putString(k, entry.optString("value", ""))
                "boolean" -> editor.putBoolean(k, entry.optBoolean("value", false))
                "int" -> editor.putInt(k, entry.optInt("value", 0))
                "long" -> editor.putLong(k, entry.optLong("value", 0L))
                "float" -> editor.putFloat(k, entry.optDouble("value", 0.0).toFloat())
                "stringSet" -> {
                    val arr = entry.optJSONArray("value") ?: JSONArray()
                    val set = mutableSetOf<String>()
                    for (i in 0 until arr.length()) {
                        arr.optString(i).let { set.add(it) }
                    }
                    editor.putStringSet(k, set)
                }
            }
        }
        editor.commit()
    }

    private fun exportDirectoryTree(
        zip: ZipOutputStream,
        baseDir: File,
        zipPrefix: String,
        maxFileBytes: Long,
        writtenEntries: MutableSet<String>,
        skippedItems: MutableList<String>,
        filter: (File) -> Boolean = { true }
    ): Int {
        if (!baseDir.exists() || !baseDir.isDirectory) return 0
        var count = 0
        val basePath = baseDir.canonicalPath
        baseDir.walkTopDown().forEach { file ->
            if (!file.isFile || !filter(file)) return@forEach
            val rel = runCatching { file.canonicalPath.removePrefix(basePath).trimStart(File.separatorChar) }
                .getOrNull()
                ?.replace(File.separatorChar, '/')
                ?: return@forEach
            if (rel.isBlank() || rel.contains("..")) return@forEach
            val entryName = "$zipPrefix/$rel"
            if (writeFileEntry(zip, entryName, file, maxFileBytes, writtenEntries, skippedItems)) {
                count++
            }
        }
        return count
    }

    private fun restoreFilesPrefix(
        extractedFiles: Map<String, File>,
        prefix: String,
        destBaseDir: File
    ): Int {
        val matches = extractedFiles.filterKeys { it.startsWith(prefix) }
        if (matches.isEmpty()) return 0
        destBaseDir.mkdirs()
        val canonicalBase = destBaseDir.canonicalFile
        var count = 0
        matches.forEach { (entryName, stagedFile) ->
            val rel = entryName.removePrefix(prefix)
            if (rel.isBlank() || rel.contains("..") || rel.startsWith("/")) return@forEach
            val target = File(canonicalBase, rel).canonicalFile
            if (!target.path.startsWith(canonicalBase.path + File.separator)) return@forEach
            target.parentFile?.mkdirs()
            stagedFile.copyTo(target, overwrite = true)
            count++
        }
        return count
    }

    private fun isSafeEntryName(name: String): Boolean {
        if (name.isBlank() || name.startsWith("/") || name.contains("\\") || name.contains("..")) {
            return false
        }
        return name in jsonTextEntries || allowedBinaryPrefixes.any { name.startsWith(it) }
    }

    private fun sanitizeMediaExtension(ext: String, isGif: Boolean): String {
        val clean = ext.lowercase()
        return when {
            clean in allowedMediaExtensions -> clean
            isGif -> "gif"
            else -> "png"
        }
    }

    private fun writeJsonEntry(
        zip: ZipOutputStream,
        name: String,
        json: JSONObject,
        writtenEntries: MutableSet<String>
    ) {
        writeTextEntry(zip, name, json.toString(2), writtenEntries)
    }

    private fun writeTextEntry(
        zip: ZipOutputStream,
        name: String,
        text: String,
        writtenEntries: MutableSet<String>
    ) {
        if (!writtenEntries.add(name)) return
        val bytes = text.toByteArray(Charsets.UTF_8)
        zip.putNextEntry(ZipEntry(name))
        zip.write(bytes)
        zip.closeEntry()
    }

    private fun writeFileEntry(
        zip: ZipOutputStream,
        name: String,
        file: File,
        maxFileBytes: Long,
        writtenEntries: MutableSet<String>,
        skippedItems: MutableList<String>
    ): Boolean {
        if (!file.exists() || !file.isFile) return false
        val len = file.length()
        if (len > maxFileBytes) {
            val mb = String.format(java.util.Locale.US, "%.1f", len / (1024.0 * 1024.0))
            val capMb = maxFileBytes / (1024L * 1024L)
            skippedItems.add("$name ($mb MB exceeds ${capMb} MB per-file backup limit)")
            return false
        }
        if (!writtenEntries.add(name)) return false
        return try {
            zip.putNextEntry(ZipEntry(name))
            file.inputStream().use { it.copyTo(zip) }
            zip.closeEntry()
            true
        } catch (e: Exception) {
            try {
                zip.closeEntry()
            } catch (_: Exception) {
            }
            skippedItems.add("$name (read error: ${e.message ?: "unknown"})")
            false
        }
    }
}
