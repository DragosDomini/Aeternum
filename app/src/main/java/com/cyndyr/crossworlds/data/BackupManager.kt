package com.cyndyr.crossworlds.data

import android.content.Context
import android.net.Uri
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
    val assetCount: Int
)

internal data class BackupRestoreResult(
    val gameCount: Int,
    val restoredMedia: Boolean,
    val restoredApiKey: Boolean = false,
    val restoredGames: List<GameEntry>
)

internal sealed class BackupOutcome<out T> {
    data class Success<T>(val data: T) : BackupOutcome<T>()
    data class Failure(val reason: String) : BackupOutcome<Nothing>()
}

/**
 * Exports and restores Crossworlds appearance settings, imported game list,
 * custom icons, hero banners, and background image/GIF as a portable ZIP archive.
 *
 * Security notes:
 * - Includes the user's SteamGridDB API key when present so backups can be restored
 *   without re-entering the key (keep backup .zip files private).
 * - Restore validates entry names (Zip Slip protection), enforces strict entry count
 *   and size limits (Zip Bomb protection), and stages extracted files in cacheDir
 *   before committing them to app-private storage.
 */
internal object BackupManager {

    private const val BACKUP_FORMAT = "crossworlds-backup"
    private const val BACKUP_VERSION = 2

    private const val ENTRY_MANIFEST = "manifest.json"
    private const val ENTRY_SETTINGS = "settings.json"
    private const val ENTRY_LIBRARY = "library.json"

    private const val MAX_ENTRIES = 250
    private const val MAX_SINGLE_ENTRY_BYTES = 20L * 1024L * 1024L
    private const val MAX_TOTAL_BYTES = 64L * 1024L * 1024L

    private val allowedExtensions = setOf("png", "jpg", "jpeg", "gif", "webp")
    private val allowedPrefixes = listOf("media/", "icons/", "heroes/", "grids/")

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
            val outStream = context.contentResolver.openOutputStream(destinationUri)
                ?: return BackupOutcome.Failure("Could not open backup destination.")

            outStream.use { rawOut ->
                ZipOutputStream(rawOut).use { zip ->
                    // 1. Manifest
                    val manifest = JSONObject().apply {
                        put("format", BACKUP_FORMAT)
                        put("version", BACKUP_VERSION)
                        put("createdAtMs", System.currentTimeMillis())
                    }
                    writeJsonEntry(zip, ENTRY_MANIFEST, manifest)

                    // 2. Appearance settings + optional background image/GIF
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
                        apiKeyStore?.getSteamGridDbKey()?.trim()?.takeIf { it.isNotEmpty() }?.let { key ->
                            put("steamGridDbApiKey", key)
                        }
                    }
                    val bgPath = appearance.bgMediaPath
                    if (!bgPath.isNullOrBlank()) {
                        val bgFile = File(bgPath)
                        if (bgFile.exists() && bgFile.isFile) {
                            val ext = sanitizeExtension(bgFile.extension, appearance.bgMediaIsGif)
                            val entryName = "media/bg.$ext"
                            if (writeFileEntry(zip, entryName, bgFile)) {
                                settingsJson.put("bgMediaEntry", entryName)
                                assetCount++
                            }
                        }
                    }
                    writeJsonEntry(zip, ENTRY_SETTINGS, settingsJson)

                    // 3. Library games + hero icon + banners
                    val libraryJson = JSONObject()

                    val heroSpec = iconStore.getHeroIcon()
                    val heroIconJson = JSONObject().apply {
                        put("preset", heroSpec.presetId)
                        put("tint", heroSpec.tintHex)
                    }
                    heroSpec.customImagePath?.let { path ->
                        val f = File(path)
                        if (f.exists() && f.isFile) {
                            val entryName = "icons/hero.${sanitizeExtension(f.extension, false)}"
                            if (writeFileEntry(zip, entryName, f)) {
                                heroIconJson.put("imageEntry", entryName)
                                assetCount++
                            }
                        }
                    }
                    libraryJson.put("heroIcon", heroIconJson)

                    iconStore.getAppHeroBanner()?.let { path ->
                        val f = File(path)
                        if (f.exists() && f.isFile) {
                            val entryName = "heroes/app_hero.${sanitizeExtension(f.extension, false)}"
                            if (writeFileEntry(zip, entryName, f)) {
                                libraryJson.put("appHeroBannerEntry", entryName)
                                assetCount++
                            }
                        }
                    }

                    val gamesArray = JSONArray()
                    games.forEachIndexed { idx, game ->
                        val gameJson = JSONObject().apply {
                            put("title", game.title)
                            put("uri", game.uri)
                            put("engine", game.engine.storageKey)
                        }

                        val gIcon = iconStore.getGameIcon(game.uri, game.title)
                        val gIconJson = JSONObject().apply {
                            put("preset", gIcon.presetId)
                            put("tint", gIcon.tintHex)
                        }
                        gIcon.customImagePath?.let { path ->
                            val f = File(path)
                            if (f.exists() && f.isFile) {
                                val entryName = "icons/game_$idx.${sanitizeExtension(f.extension, false)}"
                                if (writeFileEntry(zip, entryName, f)) {
                                    gIconJson.put("imageEntry", entryName)
                                    assetCount++
                                }
                            }
                        }
                        gameJson.put("icon", gIconJson)

                        iconStore.getGameHeroBanner(game.uri)?.let { path ->
                            val f = File(path)
                            if (f.exists() && f.isFile) {
                                val entryName = "heroes/game_$idx.${sanitizeExtension(f.extension, false)}"
                                if (writeFileEntry(zip, entryName, f)) {
                                    gameJson.put("heroBannerEntry", entryName)
                                    assetCount++
                                }
                            }
                        }

                        iconStore.getGameGrid(game.uri)?.let { path ->
                            val f = File(path)
                            if (f.exists() && f.isFile) {
                                val entryName = "grids/game_$idx.${sanitizeExtension(f.extension, false)}"
                                if (writeFileEntry(zip, entryName, f)) {
                                    gameJson.put("gridCoverEntry", entryName)
                                    assetCount++
                                }
                            }
                        }

                        gamesArray.put(gameJson)
                    }
                    libraryJson.put("games", gamesArray)
                    writeJsonEntry(zip, ENTRY_LIBRARY, libraryJson)
                }
            }

            BackupOutcome.Success(BackupExportResult(gameCount = games.size, assetCount = assetCount))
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
                            return BackupOutcome.Failure("Backup contains an invalid file path.")
                        }

                        if (name == ENTRY_MANIFEST || name == ENTRY_SETTINGS || name == ENTRY_LIBRARY) {
                            val out = ByteArrayOutputStream()
                            var entryBytes = 0L
                            while (true) {
                                val read = zip.read(buf)
                                if (read == -1) break
                                entryBytes += read
                                totalBytes += read
                                if (entryBytes > 2L * 1024L * 1024L || totalBytes > MAX_TOTAL_BYTES) {
                                    return BackupOutcome.Failure("Backup exceeds allowed size.")
                                }
                                out.write(buf, 0, read)
                            }
                            jsonPayloads[name] = out.toString(Charsets.UTF_8.name())
                        } else if (allowedPrefixes.any { name.startsWith(it) }) {
                            val ext = name.substringAfterLast('.', "").lowercase()
                            if (ext !in allowedExtensions) {
                                zip.closeEntry()
                                continue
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
                        }
                        zip.closeEntry()
                    }
                }
            }

            // Validate manifest
            val manifestRaw = jsonPayloads[ENTRY_MANIFEST]
                ?: return BackupOutcome.Failure("Not a valid Crossworlds backup file.")
            val manifest = JSONObject(manifestRaw)
            if (manifest.optString("format") != BACKUP_FORMAT) {
                return BackupOutcome.Failure("Unrecognized backup format.")
            }
            val version = manifest.optInt("version", -1)
            if (version != 1 && version != BACKUP_VERSION) {
                return BackupOutcome.Failure("Unsupported backup version ($version).")
            }

            // Restore settings & SteamGridDB API key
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

                val savedSgdbKey = s.optString("steamGridDbApiKey", "").trim()
                if (savedSgdbKey.isNotEmpty() && apiKeyStore != null) {
                    restoredApiKey = apiKeyStore.saveSteamGridDbKey(savedSgdbKey)
                }
            }

            // Restore library & artwork
            val restoredGames = mutableListOf<GameEntry>()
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
            }

            BackupOutcome.Success(
                BackupRestoreResult(
                    gameCount = restoredGames.size,
                    restoredMedia = restoredMedia,
                    restoredApiKey = restoredApiKey,
                    restoredGames = restoredGames
                )
            )
        } catch (e: Exception) {
            BackupOutcome.Failure(e.message ?: "Restore failed.")
        } finally {
            SafeFileOps.deleteRecursively(stageDir, allowedRoot = context.cacheDir)
        }
    }

    private fun isSafeEntryName(name: String): Boolean {
        if (name.isBlank() || name.startsWith("/") || name.contains("\\") || name.contains("..")) {
            return false
        }
        return name == ENTRY_MANIFEST ||
            name == ENTRY_SETTINGS ||
            name == ENTRY_LIBRARY ||
            allowedPrefixes.any { name.startsWith(it) }
    }

    private fun sanitizeExtension(ext: String, isGif: Boolean): String {
        val clean = ext.lowercase()
        return when {
            clean in allowedExtensions -> clean
            isGif -> "gif"
            else -> "png"
        }
    }

    private fun writeJsonEntry(zip: ZipOutputStream, name: String, json: JSONObject) {
        val bytes = json.toString(2).toByteArray(Charsets.UTF_8)
        zip.putNextEntry(ZipEntry(name))
        zip.write(bytes)
        zip.closeEntry()
    }

    private fun writeFileEntry(zip: ZipOutputStream, name: String, file: File): Boolean {
        return try {
            zip.putNextEntry(ZipEntry(name))
            file.inputStream().use { it.copyTo(zip) }
            zip.closeEntry()
            true
        } catch (_: Exception) {
            try {
                zip.closeEntry()
            } catch (_: Exception) {
            }
            false
        }
    }
}
