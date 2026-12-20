package com.cyndyr.crossworlds

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.cyndyr.crossworlds.data.BackupManager
import com.cyndyr.crossworlds.data.BackupOutcome
import com.cyndyr.crossworlds.data.GameDataInspector
import com.cyndyr.crossworlds.data.GameEngine
import com.cyndyr.crossworlds.data.GameValidationInfo
import com.cyndyr.crossworlds.data.ValidationStatus
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.widget.ImageView
import com.cyndyr.crossworlds.ui.ApiKeyStore
import com.cyndyr.crossworlds.ui.AppearanceMedia
import com.cyndyr.crossworlds.ui.AppearanceSettings
import com.cyndyr.crossworlds.ui.AppearanceStore
import com.cyndyr.crossworlds.ui.BackgroundMode
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import android.provider.OpenableColumns
import com.cyndyr.crossworlds.data.SaveManager
import com.cyndyr.crossworlds.data.SaveResult
import com.cyndyr.crossworlds.runtime.ButterscotchRuntimeStatus
import com.cyndyr.crossworlds.runtime.GameRuntimeActivity
import com.cyndyr.crossworlds.ui.AchievementsDialog
import com.cyndyr.crossworlds.ui.CrossworldsComponents
import com.cyndyr.crossworlds.ui.CrossworldsHeroBuilder
import com.cyndyr.crossworlds.ui.CwFonts
import com.cyndyr.crossworlds.ui.GameDetailDialog
import com.cyndyr.crossworlds.ui.GameEntry
import com.cyndyr.crossworlds.ui.IconEditorDialog
import com.cyndyr.crossworlds.ui.IconStore
import com.cyndyr.crossworlds.ui.ImportTarget
import com.cyndyr.crossworlds.ui.SaveManagementDialog
import com.cyndyr.crossworlds.ui.SettingsDialog
import com.cyndyr.crossworlds.ui.SgdbAssetType
import com.cyndyr.crossworlds.ui.SteamGridDbDialog
import com.cyndyr.crossworlds.ui.SurfaceStyle
import com.cyndyr.crossworlds.ui.dp
import com.cyndyr.crossworlds.ui.dpF
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {

    private val importedGames = mutableListOf<GameEntry>()
    private val validationCache = mutableMapOf<String, GameValidationInfo>()
    private var pendingGameTitle = "GameMaker Game"
    private var pendingGameEngine = GameEngine.GAMEMAKER
    private var pendingAutoName = false
    private lateinit var fonts: CwFonts
    private lateinit var iconStore: IconStore
    private lateinit var apiKeyStore: ApiKeyStore
    private lateinit var appearanceStore: AppearanceStore
    private lateinit var rootContent: LinearLayout

    private val ioExecutor = Executors.newFixedThreadPool(3)
    private var activeIconEditor: IconEditorDialog? = null
    private var activeSettingsDialog: SettingsDialog? = null
    private var pendingPhotoTargetTag: String = IconStore.KEY_HERO
    private var pendingExportAppearance: AppearanceSettings? = null
    private var pendingSaveGame: GameEntry? = null
    private var lastLaunchMs: Long = 0L
    private var isGridMode: Boolean = false

    private val preferences by lazy {
        getSharedPreferences("crossworlds_library", MODE_PRIVATE)
    }

    private val importTargets = listOf(
        ImportTarget(
            titleRes = R.string.import_undertale_title,
            metaRes = R.string.import_undertale_meta,
            iconRes = R.drawable.ic_game_diamond,
            storageTitle = "Undertale",
            engine = GameEngine.GAMEMAKER,
            autoName = false,
            accentLeft = true
        ),
        ImportTarget(
            titleRes = R.string.import_deltarune_title,
            metaRes = R.string.import_deltarune_meta,
            iconRes = R.drawable.ic_game_spade,
            storageTitle = "Deltarune",
            engine = GameEngine.GAMEMAKER,
            autoName = false,
            accentLeft = false
        ),
        ImportTarget(
            titleRes = R.string.import_custom_title,
            metaRes = R.string.import_custom_meta,
            iconRes = R.drawable.ic_game_cube,
            storageTitle = "GameMaker Game",
            engine = GameEngine.GAMEMAKER,
            autoName = true,
            accentLeft = false
        ),
        ImportTarget(
            titleRes = R.string.import_unity_title,
            metaRes = R.string.import_unity_meta,
            iconRes = R.drawable.ic_game_unity,
            storageTitle = "Unity Game",
            engine = GameEngine.UNITY,
            autoName = true,
            accentLeft = false
        )
    )

    private val folderPicker =
        registerForActivityResult(
            ActivityResultContracts.OpenDocumentTree()
        ) { uri ->
            uri?.let { selected ->
                importGameFolder(selected, pendingGameTitle, pendingGameEngine, pendingAutoName)
            }
        }

    // Zero-permission Android Photo Picker for custom icon artwork
    private val photoPicker =
        registerForActivityResult(
            ActivityResultContracts.PickVisualMedia()
        ) { uri ->
            uri?.let { selected ->
                handleCustomPhotoPicked(selected)
            }
        }

    // Zero-permission Android Photo Picker for background images and animated GIFs
    private val bgMediaPicker =
        registerForActivityResult(
            ActivityResultContracts.PickVisualMedia()
        ) { uri ->
            uri?.let { selected ->
                handleBackgroundMediaPicked(selected)
            }
        }

    // SAF document creator for exporting backup archives
    private val backupExportLauncher =
        registerForActivityResult(
            ActivityResultContracts.CreateDocument("application/zip")
        ) { uri ->
            val snapshot = pendingExportAppearance ?: appearanceStore.load()
            pendingExportAppearance = null
            uri?.let { dest ->
                performBackupExport(dest, snapshot)
            }
        }

    // SAF document picker for restoring backup archives
    private val backupImportLauncher =
        registerForActivityResult(
            ActivityResultContracts.OpenDocument()
        ) { uri ->
            uri?.let { source ->
                performBackupRestore(source)
            }
        }

    // SAF document creator for exporting a single game's saves
    private val saveExportLauncher =
        registerForActivityResult(
            ActivityResultContracts.CreateDocument("application/zip")
        ) { uri ->
            val game = pendingSaveGame
            pendingSaveGame = null
            if (uri != null && game != null) {
                ioExecutor.execute {
                    val res = SaveManager.exportSingleGameSaves(applicationContext, game.uri, game.title, uri)
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        when (res) {
                            is SaveResult.Ok -> Toast.makeText(this, "Exported ${res.value} save files for ${game.title}.", Toast.LENGTH_LONG).show()
                            is SaveResult.Err -> Toast.makeText(this, res.message, Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
        }

    // SAF document picker for importing a single save file or save ZIP archive
    private val saveImportLauncher =
        registerForActivityResult(
            ActivityResultContracts.OpenDocument()
        ) { uri ->
            val game = pendingSaveGame
            pendingSaveGame = null
            if (uri != null && game != null) {
                ioExecutor.execute {
                    val displayName = resolveDocumentDisplayName(uri) ?: "imported_save.zip"
                    val res = SaveManager.importSaveUri(applicationContext, game.uri, game.title, uri, displayName)
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        when (res) {
                            is SaveResult.Ok -> {
                                Toast.makeText(this, "Imported ${res.value} save file(s) for ${game.title}.", Toast.LENGTH_LONG).show()
                                openSaveManager(game)
                            }
                            is SaveResult.Err -> Toast.makeText(this, res.message, Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
        }

    // SAF document creator for exporting saves across all games in the library
    private val collectionSaveExportLauncher =
        registerForActivityResult(
            ActivityResultContracts.CreateDocument("application/zip")
        ) { uri ->
            if (uri != null) {
                val gamePairs = importedGames.map { it.title to it.uri }
                ioExecutor.execute {
                    val res = SaveManager.exportCollectionSaves(applicationContext, gamePairs, uri)
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        when (res) {
                            is SaveResult.Ok -> Toast.makeText(this, "Exported ${res.value.second} save file(s) from ${res.value.first} game(s).", Toast.LENGTH_LONG).show()
                            is SaveResult.Err -> Toast.makeText(this, res.message, Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        configureEdgeToEdge()
        fonts = CwFonts(this)
        iconStore = IconStore(this)
        apiKeyStore = ApiKeyStore(this)
        appearanceStore = AppearanceStore(this)
        isGridMode = preferences.getBoolean("library_grid_mode", false)

        loadLibrary()
        buildInterface(animateIn = savedInstanceState == null)
        inspectAllGames()
        // Pre-load the real Butterscotch native library off the main thread so API Runtimes shows live status immediately.
        ioExecutor.execute {
            ButterscotchRuntimeStatus.snapshot(applicationContext, attemptLoad = true)
        }
    }

    override fun onDestroy() {
        ioExecutor.shutdownNow()
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    private fun configureEdgeToEdge() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false)
        } else {
            window.decorView.systemUiVisibility =
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        }
    }

    private fun loadLibrary() {
        importedGames.clear()
        preferences.getStringSet("games", emptySet())
            ?.forEach { entry ->
                val parts = entry.split("|", limit = 3)
                if (parts.size >= 2) {
                    val engine = if (parts.size == 3) {
                        GameEngine.fromStorageKey(parts[2]).let {
                            if (it == GameEngine.UNKNOWN) GameEngine.GAMEMAKER else it
                        }
                    } else {
                        GameEngine.GAMEMAKER
                    }
                    importedGames.add(GameEntry(parts[0], parts[1], engine))
                }
            }
        importedGames.sortBy { it.title }
    }

    private fun inspectAllGames() {
        importedGames.forEach { game ->
            if (!validationCache.containsKey(game.uri)) {
                inspectGameAsync(game)
            }
        }
    }

    private fun inspectGameAsync(game: GameEntry, showRescanToast: Boolean = false) {
        ioExecutor.execute {
            val info = GameDataInspector.inspectFolder(applicationContext, game.uri)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                validationCache[game.uri] = info
                ButterscotchRuntimeStatus.recordValidation(game.title, info.status.isVerified, info.summary)
                val idx = importedGames.indexOfFirst { it.uri == game.uri }
                if (idx >= 0) {
                    val existing = importedGames[idx]
                    val newEngine = if (info.engine != GameEngine.UNKNOWN) info.engine else existing.engine
                    val isGenericName = existing.title == "GameMaker Game" || existing.title == "Unity Game"
                    val newTitle = if (isGenericName && !info.detectedTitle.isNullOrBlank()) {
                        info.detectedTitle
                    } else {
                        existing.title
                    }
                    if (newEngine != existing.engine || newTitle != existing.title) {
                        importedGames[idx] = existing.copy(title = newTitle, engine = newEngine)
                        importedGames.sortBy { it.title }
                        saveLibrary()
                    }
                    buildInterface(animateIn = false)
                }
                if (showRescanToast) {
                    Toast.makeText(this, getString(R.string.toast_rescan_done), Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun saveLibrary() {
        val entries = importedGames.map { "${it.title}|${it.uri}|${it.engine.storageKey}" }.toSet()
        preferences.edit().putStringSet("games", entries).apply()
    }

    private fun importGameFolder(uri: Uri, defaultTitle: String, defaultEngine: GameEngine, autoName: Boolean) {
        try {
            contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )

            if (importedGames.any { it.uri == uri.toString() }) {
                Toast.makeText(
                    this,
                    getString(R.string.toast_already_imported),
                    Toast.LENGTH_SHORT
                ).show()
                return
            }

            val resolvedTitle = if (autoName) {
                GameDataInspector.getFolderDisplayName(this, uri.toString())
                    ?.takeIf { it.isNotBlank() }
                    ?: defaultTitle
            } else {
                defaultTitle
            }

            val entry = GameEntry(resolvedTitle, uri.toString(), defaultEngine)
            importedGames.add(entry)
            importedGames.sortBy { it.title }
            saveLibrary()
            buildInterface(animateIn = false)
            inspectGameAsync(entry)

            Toast.makeText(
                this,
                getString(R.string.toast_folder_imported, resolvedTitle),
                Toast.LENGTH_SHORT
            ).show()
        } catch (error: Exception) {
            Toast.makeText(
                this,
                getString(R.string.toast_import_failed, error.message ?: "unknown error"),
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun removeGame(game: GameEntry) {
        importedGames.remove(game)
        validationCache.remove(game.uri)
        iconStore.removeGameIcon(game.uri)
        saveLibrary()
        buildInterface(animateIn = false)
        Toast.makeText(
            this,
            getString(R.string.toast_folder_removed, game.title),
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun chooseGame(target: ImportTarget) {
        pendingGameTitle = target.storageTitle
        pendingGameEngine = target.engine
        pendingAutoName = target.autoName
        folderPicker.launch(null)
    }

    private fun launchGame(game: GameEntry): String? {
        val now = System.currentTimeMillis()
        if (now - lastLaunchMs < 800L) return null
        val validation = validationCache[game.uri]
        val engine = validation?.engine?.takeIf { it != GameEngine.UNKNOWN } ?: game.engine
        if (validation?.status?.isVerified != true) {
            return getString(R.string.detail_launch_invalid)
        }
        lastLaunchMs = now
        val intent = Intent(this, GameRuntimeActivity::class.java).apply {
            putExtra(GameRuntimeActivity.EXTRA_GAME_URI, game.uri)
            putExtra(GameRuntimeActivity.EXTRA_GAME_TITLE, game.title)
            putExtra(GameRuntimeActivity.EXTRA_GAME_ENGINE, engine.storageKey)
        }
        startActivity(intent)
        return null
    }

    private fun resolveDocumentDisplayName(uri: Uri): String? {
        return try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun openSaveManager(game: GameEntry) {
        val appearance = appearanceStore.load()
        SaveManagementDialog(
            context = this,
            fonts = fonts,
            game = game,
            accentColor = appearance.accentColor,
            onExportSaves = {
                pendingSaveGame = game
                val safeTitle = game.title.lowercase(Locale.US).replace(Regex("[^a-z0-9]+"), "-").trim('-').ifEmpty { "game" }
                val stamp = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
                saveExportLauncher.launch("$safeTitle-saves-$stamp.zip")
            },
            onImportSaves = {
                pendingSaveGame = game
                saveImportLauncher.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
            }
        ).show()
    }

    private fun openAchievementsDialog(game: GameEntry) {
        val appearance = appearanceStore.load()
        AchievementsDialog(
            context = this,
            fonts = fonts,
            game = game,
            accentColor = appearance.accentColor,
            apiKeyStore = apiKeyStore,
            executor = ioExecutor
        ).show()
    }

    private fun openGameDetails(game: GameEntry) {
        val validation = validationCache[game.uri]
        val appearance = appearanceStore.load()
        GameDetailDialog(
            context = this,
            fonts = fonts,
            game = game,
            iconSpec = iconStore.getGameIcon(game.uri, game.title),
            heroBannerPath = iconStore.getGameHeroBanner(game.uri),
            validation = validation,
            accentColor = appearance.accentColor,
            onLaunch = { launchGame(game) },
            onRescan = { inspectGameAsync(game, showRescanToast = true) },
            onEditIcon = { openGameIconEditor(game) },
            onFetchArtwork = { openSteamGridDbForGame(game, SgdbAssetType.HERO) },
            onManageSaves = { openSaveManager(game) },
            onOpenAchievements = { openAchievementsDialog(game) },
            onRemove = { removeGame(game) }
        ).show()
    }

    private fun openHeroIconEditor() {
        val appearance = appearanceStore.load()
        val editor = IconEditorDialog(
            context = this,
            fonts = fonts,
            subjectTitle = getString(R.string.icon_editor_hero_subtitle),
            initialSpec = iconStore.getHeroIcon(),
            accentColor = appearance.accentColor,
            onPickPhoto = {
                pendingPhotoTargetTag = IconStore.KEY_HERO
                photoPicker.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            },
            onFetchSteamGridDb = {
                openSteamGridDbForHero(SgdbAssetType.ICON)
            },
            onApply = { updated ->
                iconStore.saveHeroIcon(updated)
                buildInterface(animateIn = false)
                Toast.makeText(this, getString(R.string.toast_icon_updated), Toast.LENGTH_SHORT).show()
            },
            onReset = {
                iconStore.resetHeroIcon()
                buildInterface(animateIn = false)
                Toast.makeText(this, getString(R.string.toast_icon_reset), Toast.LENGTH_SHORT).show()
            }
        )
        activeIconEditor = editor
        editor.show()
    }

    private fun openGameIconEditor(game: GameEntry) {
        val appearance = appearanceStore.load()
        val editor = IconEditorDialog(
            context = this,
            fonts = fonts,
            subjectTitle = game.title,
            initialSpec = iconStore.getGameIcon(game.uri, game.title),
            accentColor = appearance.accentColor,
            onPickPhoto = {
                pendingPhotoTargetTag = game.uri
                photoPicker.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            },
            onFetchSteamGridDb = {
                openSteamGridDbForGame(game, SgdbAssetType.ICON)
            },
            onApply = { updated ->
                iconStore.saveGameIcon(game.uri, updated)
                buildInterface(animateIn = false)
                Toast.makeText(this, getString(R.string.toast_icon_updated), Toast.LENGTH_SHORT).show()
            },
            onReset = {
                iconStore.resetGameIcon(game.uri)
                buildInterface(animateIn = false)
                Toast.makeText(this, getString(R.string.toast_icon_reset), Toast.LENGTH_SHORT).show()
            }
        )
        activeIconEditor = editor
        editor.show()
    }

    private fun openSteamGridDbForHero(initialTab: SgdbAssetType) {
        SteamGridDbDialog(
            activity = this,
            fonts = fonts,
            iconStore = iconStore,
            apiKeyStore = apiKeyStore,
            executor = ioExecutor,
            targetTag = IconStore.KEY_HERO,
            initialQuery = importedGames.firstOrNull()?.title ?: "Undertale",
            initialTab = initialTab,
            hasExistingHero = iconStore.getAppHeroBanner() != null,
            accentColor = appearanceStore.load().accentColor,
            onIconSelected = { savedPath ->
                val updated = iconStore.getHeroIcon().copy(customImagePath = savedPath)
                iconStore.saveHeroIcon(updated)
                buildInterface(animateIn = false)
                Toast.makeText(this, getString(R.string.toast_icon_updated), Toast.LENGTH_SHORT).show()
            },
            onHeroSelected = { savedPath ->
                iconStore.saveAppHeroBanner(savedPath)
                buildInterface(animateIn = false)
                Toast.makeText(this, getString(R.string.toast_hero_updated), Toast.LENGTH_SHORT).show()
            },
            onClearHero = {
                iconStore.resetAppHeroBanner()
                buildInterface(animateIn = false)
                Toast.makeText(this, getString(R.string.toast_hero_cleared), Toast.LENGTH_SHORT).show()
            }
        ).show()
    }

    private fun openSteamGridDbForGame(game: GameEntry, initialTab: SgdbAssetType) {
        SteamGridDbDialog(
            activity = this,
            fonts = fonts,
            iconStore = iconStore,
            apiKeyStore = apiKeyStore,
            executor = ioExecutor,
            targetTag = game.uri,
            initialQuery = game.title,
            initialTab = initialTab,
            hasExistingHero = iconStore.getGameHeroBanner(game.uri) != null,
            accentColor = appearanceStore.load().accentColor,
            onIconSelected = { savedPath ->
                val updated = iconStore.getGameIcon(game.uri, game.title).copy(customImagePath = savedPath)
                iconStore.saveGameIcon(game.uri, updated)
                buildInterface(animateIn = false)
                Toast.makeText(this, getString(R.string.toast_icon_updated), Toast.LENGTH_SHORT).show()
            },
            onHeroSelected = { savedPath ->
                iconStore.saveGameHeroBanner(game.uri, savedPath)
                buildInterface(animateIn = false)
                Toast.makeText(this, getString(R.string.toast_hero_updated), Toast.LENGTH_SHORT).show()
            },
            onClearHero = {
                iconStore.resetGameHeroBanner(game.uri)
                buildInterface(animateIn = false)
                Toast.makeText(this, getString(R.string.toast_hero_cleared), Toast.LENGTH_SHORT).show()
            }
        ).show()
    }

    private fun handleCustomPhotoPicked(uri: Uri) {
        val targetTag = pendingPhotoTargetTag
        ioExecutor.execute {
            val savedPath = iconStore.importCustomImage(uri, targetTag)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (savedPath == null) {
                    Toast.makeText(
                        this,
                        getString(R.string.toast_icon_load_failed),
                        Toast.LENGTH_SHORT
                    ).show()
                } else if (activeIconEditor?.isShowing() == true) {
                    activeIconEditor?.updateDraftCustomImage(savedPath)
                }
            }
        }
    }

    private fun openSettingsDialog() {
        val dlg = SettingsDialog(
            context = this,
            fonts = fonts,
            initialSettings = appearanceStore.load(),
            hasApiKey = apiKeyStore.hasSteamGridDbKey(),
            gameCount = importedGames.size,
            onPickBackgroundMedia = {
                bgMediaPicker.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            },
            onManageApiKey = {
                openSteamGridDbForHero(SgdbAssetType.HERO)
            },
            onExportBackup = { snapshot ->
                pendingExportAppearance = snapshot
                val stamp = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
                backupExportLauncher.launch("crossworlds-backup-$stamp.zip")
            },
            onRestoreBackup = {
                backupImportLauncher.launch(arrayOf("application/zip", "application/octet-stream"))
            },
            onExportAllSaves = {
                val stamp = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
                collectionSaveExportLauncher.launch("crossworlds-saves-$stamp.zip")
            },
            onSave = { updated ->
                appearanceStore.save(updated)
                buildInterface(animateIn = false)
                Toast.makeText(this, getString(R.string.toast_settings_saved), Toast.LENGTH_SHORT).show()
            },
            onReset = {
                appearanceStore.reset()
                buildInterface(animateIn = false)
                Toast.makeText(this, getString(R.string.toast_settings_reset), Toast.LENGTH_SHORT).show()
            },
            onDismissUnapplied = { draftPath ->
                appearanceStore.deleteUnusedTemp(draftPath, appearanceStore.load())
            }
        )
        activeSettingsDialog = dlg
        dlg.show()
    }

    private fun performBackupExport(destinationUri: Uri, snapshot: AppearanceSettings) {
        val gamesCopy = importedGames.toList()
        ioExecutor.execute {
            val outcome = BackupManager.exportBackup(
                context = applicationContext,
                destinationUri = destinationUri,
                appearance = snapshot,
                games = gamesCopy,
                iconStore = iconStore
            )
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                when (outcome) {
                    is BackupOutcome.Success -> Toast.makeText(
                        this,
                        getString(R.string.toast_backup_export_ok, outcome.data.gameCount, outcome.data.assetCount),
                        Toast.LENGTH_LONG
                    ).show()
                    is BackupOutcome.Failure -> Toast.makeText(
                        this,
                        getString(R.string.toast_backup_export_failed, outcome.reason),
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    private fun performBackupRestore(sourceUri: Uri) {
        ioExecutor.execute {
            val outcome = BackupManager.restoreBackup(
                context = applicationContext,
                sourceUri = sourceUri,
                appearanceStore = appearanceStore,
                iconStore = iconStore
            )
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                when (outcome) {
                    is BackupOutcome.Success -> {
                        importedGames.clear()
                        importedGames.addAll(outcome.data.restoredGames)
                        validationCache.clear()
                        saveLibrary()
                        buildInterface(animateIn = false)
                        inspectAllGames()
                        Toast.makeText(
                            this,
                            getString(R.string.toast_backup_restore_ok, outcome.data.gameCount),
                            Toast.LENGTH_LONG
                        ).show()
                    }
                    is BackupOutcome.Failure -> Toast.makeText(
                        this,
                        getString(R.string.toast_backup_restore_failed, outcome.reason),
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    private fun handleBackgroundMediaPicked(uri: Uri) {
        ioExecutor.execute {
            val result = appearanceStore.importBackgroundMedia(uri)
            runOnUiThread {
                if (isFinishing || isDestroyed) {
                    if (result != null) {
                        appearanceStore.deleteUnusedTemp(result.first, appearanceStore.load())
                    }
                    return@runOnUiThread
                }
                if (result == null) {
                    Toast.makeText(
                        this,
                        getString(R.string.toast_bg_load_failed),
                        Toast.LENGTH_SHORT
                    ).show()
                } else if (activeSettingsDialog?.isShowing() == true) {
                    activeSettingsDialog?.updateDraftMedia(result.first, result.second)
                } else {
                    appearanceStore.deleteUnusedTemp(result.first, appearanceStore.load())
                }
            }
        }
    }

    private fun buildInterface(animateIn: Boolean) {
        val baseBgColor = ContextCompat.getColor(this, R.color.cw_bg)
        val inkMuted = ContextCompat.getColor(this, R.color.cw_ink_muted)
        val appearance = appearanceStore.load()

        window.setBackgroundDrawable(ColorDrawable(baseBgColor))

        val rootFrame = FrameLayout(this).apply {
            setBackgroundColor(baseBgColor)
        }

        val mediaPath = appearance.bgMediaPath
        var renderedMediaBg = false
        if (appearance.bgMode == BackgroundMode.MEDIA && !mediaPath.isNullOrBlank()) {
            val bgImage = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            if (AppearanceMedia.renderBackgroundMedia(bgImage, mediaPath, appearance.bgMediaIsGif)) {
                renderedMediaBg = true
                rootFrame.addView(
                    bgImage,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    )
                )
                rootFrame.addView(
                    View(this).apply {
                        setBackgroundColor(Color.argb(appearance.bgDimAlpha, 14, 16, 21))
                    },
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    )
                )
            }
        }
        if (!renderedMediaBg) {
            rootFrame.addView(
                View(this).apply {
                    setBackgroundColor(appearance.bgColor)
                },
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            )
        }

        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            clipToPadding = false
        }

        val centerFrame = FrameLayout(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
        }

        rootContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        val heroIconSpec = iconStore.getHeroIcon()
        rootContent.addView(
            CrossworldsHeroBuilder.build(
                context = this,
                fonts = fonts,
                heroIconSpec = heroIconSpec,
                accentColor = appearance.accentColor,
                heroBannerPath = iconStore.getAppHeroBanner(),
                hasAppBackgroundMedia = renderedMediaBg,
                onCustomizeHeroIcon = { openHeroIconEditor() },
                onFetchHeroArtwork = { openSteamGridDbForHero(SgdbAssetType.HERO) },
                onOpenSettings = { openSettingsDialog() }
            ),
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(
                20.dp(this@MainActivity),
                6.dp(this@MainActivity),
                20.dp(this@MainActivity),
                24.dp(this@MainActivity)
            )
        }

        // Section 01: Import Targets
        body.addView(
            CrossworldsComponents.sectionHeader(
                context = this,
                fonts = fonts,
                index = "01",
                title = getString(R.string.section_import_title)
            )
        )
        body.addView(TextView(this).apply {
            text = getString(R.string.section_import_subtitle)
            typeface = fonts.bodyRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(inkMuted)
            setLineSpacing(2f.dpF(this@MainActivity), 1.15f)
            setPadding(0, 0, 0, 12.dp(this@MainActivity))
        })

        importTargets.forEachIndexed { idx, target ->
            body.addView(
                CrossworldsComponents.importTargetCard(
                    context = this,
                    fonts = fonts,
                    target = target,
                    accentColor = appearance.accentColor,
                    onClick = { chooseGame(target) }
                ),
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (idx > 0) topMargin = 10.dp(this@MainActivity)
                }
            )
        }

        addVerticalSpace(body, 26)

        // Section 02: Imported Library (with Grid / List toggle)
        val pressedColor = ContextCompat.getColor(this, R.color.cw_surface_pressed)
        val borderColor = ContextCompat.getColor(this, R.color.cw_border)
        val viewToggle = TextView(this).apply {
            text = if (isGridMode) "List" else "Grid"
            typeface = fonts.bodyMedium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(appearance.accentColor)
            gravity = Gravity.CENTER
            minHeight = 48.dp(this@MainActivity)
            minWidth = 48.dp(this@MainActivity)
            setPadding(12.dp(this@MainActivity), 0, 12.dp(this@MainActivity), 0)
            isClickable = true
            isFocusable = true
            contentDescription = getString(R.string.cd_toggle_view_mode)
            background = SurfaceStyle.ripple(this@MainActivity, Color.TRANSPARENT, pressedColor, borderColor, radiusDp = 10f)
            setOnClickListener {
                isGridMode = !isGridMode
                preferences.edit().putBoolean("library_grid_mode", isGridMode).apply()
                buildInterface(animateIn = false)
            }
        }

        body.addView(
            CrossworldsComponents.sectionHeader(
                context = this,
                fonts = fonts,
                index = "02",
                title = getString(R.string.section_library_title),
                trailingBadge = importedGames.size.toString().padStart(2, '0'),
                trailingView = if (importedGames.isNotEmpty()) viewToggle else null
            )
        )

        if (importedGames.isEmpty()) {
            body.addView(
                CrossworldsComponents.emptyLibrarySlot(this, fonts),
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
        } else if (isGridMode) {
            importedGames.chunked(2).forEachIndexed { rowIdx, pair ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                }
                pair.forEachIndexed { colIdx, game ->
                    val validation = validationCache[game.uri]
                    row.addView(
                        CrossworldsComponents.gameGridCard(
                            context = this,
                            fonts = fonts,
                            game = game,
                            iconSpec = iconStore.getGameIcon(game.uri, game.title),
                            accentColor = appearance.accentColor,
                            heroBannerPath = iconStore.getGameHeroBanner(game.uri),
                            validationOk = validation?.status?.isVerified == true,
                            detectedEngine = validation?.engine?.takeIf { it != GameEngine.UNKNOWN } ?: game.engine,
                            onPlay = {
                                launchGame(game)?.let { err ->
                                    Toast.makeText(this, err, Toast.LENGTH_LONG).show()
                                }
                            },
                            onOpenDetails = { openGameDetails(game) },
                            onCustomizeIcon = { openGameIconEditor(game) }
                        ),
                        LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                            if (colIdx > 0) marginStart = 10.dp(this@MainActivity)
                        }
                    )
                }
                if (pair.size == 1) {
                    row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f).apply {
                        marginStart = 10.dp(this@MainActivity)
                    })
                }
                body.addView(
                    row,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        if (rowIdx > 0) topMargin = 10.dp(this@MainActivity)
                    }
                )
            }
        } else {
            importedGames.forEachIndexed { idx, game ->
                val validation = validationCache[game.uri]
                body.addView(
                    CrossworldsComponents.gameEntryCard(
                        context = this,
                        fonts = fonts,
                        index = idx,
                        game = game,
                        iconSpec = iconStore.getGameIcon(game.uri, game.title),
                        accentColor = appearance.accentColor,
                        heroBannerPath = iconStore.getGameHeroBanner(game.uri),
                        validationSummary = validation?.summary,
                        validationOk = validation?.status?.isVerified == true,
                        detectedEngine = validation?.engine?.takeIf { it != GameEngine.UNKNOWN } ?: game.engine,
                        onPlay = {
                            launchGame(game)?.let { err ->
                                Toast.makeText(this, err, Toast.LENGTH_LONG).show()
                            }
                        },
                        onOpenDetails = { openGameDetails(game) },
                        onCustomizeIcon = { openGameIconEditor(game) },
                        onFetchArtwork = { openSteamGridDbForGame(game, SgdbAssetType.HERO) },
                        onRemove = { removeGame(game) }
                    ),
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        if (idx > 0) topMargin = 10.dp(this@MainActivity)
                    }
                )
            }
        }

        body.addView(CrossworldsComponents.footer(this, fonts))

        rootContent.addView(
            body,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        centerFrame.addView(
            rootContent,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER_HORIZONTAL
            )
        )

        scroll.addView(centerFrame)
        applySystemBarInsets(scroll)
        rootFrame.addView(
            scroll,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        setContentView(rootFrame)

        if (animateIn) {
            rootContent.alpha = 0f
            rootContent.translationY = 12f.dpF(this)
            rootContent.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(240L)
                .setInterpolator(DecelerateInterpolator())
                .start()
        }
    }

    @Suppress("DEPRECATION")
    private fun applySystemBarInsets(target: View) {
        target.setOnApplyWindowInsetsListener { view, insets ->
            val top: Int
            val bottom: Int
            val left: Int
            val right: Int
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val sys = insets.getInsets(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
                )
                top = sys.top
                bottom = sys.bottom
                left = sys.left
                right = sys.right
            } else {
                top = insets.systemWindowInsetTop
                bottom = insets.systemWindowInsetBottom
                left = insets.systemWindowInsetLeft
                right = insets.systemWindowInsetRight
            }
            view.setPadding(left, top, right, bottom)
            insets
        }
        target.requestApplyInsets()
    }

    private fun addVerticalSpace(parent: LinearLayout, heightDp: Int) {
        parent.addView(
            View(this),
            LinearLayout.LayoutParams(1, heightDp.dp(this))
        )
    }
}
