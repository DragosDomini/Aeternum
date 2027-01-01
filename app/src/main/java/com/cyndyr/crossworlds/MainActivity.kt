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
import com.cyndyr.crossworlds.data.GameProfileStore
import com.cyndyr.crossworlds.data.GameStatsStore
import com.cyndyr.crossworlds.data.GameValidationInfo
import com.cyndyr.crossworlds.ui.GameProfileDialog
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
import java.io.File
import android.provider.OpenableColumns
import android.content.Context
import android.provider.DocumentsContract
import androidx.activity.result.contract.ActivityResultContract
import com.cyndyr.crossworlds.data.CrossworldsStorage
import com.cyndyr.crossworlds.data.CrossworldsStorageStatus
import com.cyndyr.crossworlds.data.SaveManager
import com.cyndyr.crossworlds.data.SaveResult
import com.cyndyr.crossworlds.data.StorageAccessState
import com.cyndyr.crossworlds.data.StorageFolderRole
import com.cyndyr.crossworlds.runtime.ButterscotchRuntimeStatus
import com.cyndyr.crossworlds.runtime.DeltaruneChapterState
import com.cyndyr.crossworlds.runtime.DiscoveredDeltaruneChapter
import com.cyndyr.crossworlds.runtime.GameRuntimeActivity
import com.cyndyr.crossworlds.runtime.GameRuntimeStaging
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
import com.cyndyr.crossworlds.data.AchievementsStore
import com.cyndyr.crossworlds.ui.AeternumMusicPlayerDialog
import com.cyndyr.crossworlds.ui.AeternumHamburgerMenuDialog
import com.cyndyr.crossworlds.ui.MiniMediaButtonHandle
import com.cyndyr.crossworlds.audio.PhoneMediaRemoteController
import com.cyndyr.crossworlds.libretro.LibretroContentImporter
import com.cyndyr.crossworlds.libretro.LibretroCoreInfo
import com.cyndyr.crossworlds.libretro.LibretroCoreManager
import com.cyndyr.crossworlds.libretro.LibretroGameActivity
import com.cyndyr.crossworlds.libretro.LibretroResult
import com.cyndyr.crossworlds.libretro.LibretroSettingsDialog
import com.cyndyr.crossworlds.portal.AeternumPortalHostActivity
import com.cyndyr.crossworlds.portal.AeternumPortalSteamBridge
import com.cyndyr.crossworlds.portal.SteamLibrarySectionBuilder
import com.example.aeternumportal.data.SteamGame
import android.app.AlertDialog
import android.os.Handler
import android.os.Looper
import android.widget.EditText
import android.widget.HorizontalScrollView
import com.cyndyr.crossworlds.ui.dp
import com.cyndyr.crossworlds.ui.dpF
import com.cyndyr.crossworlds.runtime.BackendPackageManager
import com.cyndyr.crossworlds.runtime.CrossworldsBackendManager
import com.cyndyr.crossworlds.runtime.LibretroEngineAdapter
import com.cyndyr.crossworlds.runtime.PackageInstallResult
import java.util.concurrent.Executors

private enum class LibrarySort(val key: String, val label: String) {
    NAME_ASC("name_asc", "Name (A → Z)"),
    NAME_DESC("name_desc", "Name (Z → A)"),
    RECENTLY_PLAYED("recent_played", "Recently Played"),
    MOST_PLAYED("most_played", "Most Played"),
    ENGINE("engine", "Engine"),
    RECENTLY_ADDED("recent_added", "Recently Added");

    companion object {
        fun fromKey(key: String?): LibrarySort = entries.firstOrNull { it.key == key } ?: NAME_ASC
    }
}

private enum class EngineFilter(val key: String, val label: String) {
    ALL("all", "All Engines"),
    GAMEMAKER("gamemaker", "GameMaker"),
    UNITY("unity", "Unity"),
    LIBRETRO("libretro", "Retro (Libretro)");

    companion object {
        fun fromKey(key: String?): EngineFilter = entries.firstOrNull { it.key == key } ?: ALL
    }
}

private enum class StatusFilter(val key: String, val label: String) {
    ALL("all", "All Status"),
    READY("ready", "Ready"),
    NEEDS_CHECK("needs_check", "Needs Check");

    companion object {
        fun fromKey(key: String?): StatusFilter = entries.firstOrNull { it.key == key } ?: ALL
    }
}

private data class CreateDocRequest(val fileName: String, val mimeType: String, val initialUri: Uri?)
private data class OpenDocRequest(val mimeTypes: Array<String>, val initialUri: Uri?)

private class CreateDocumentWithInitialUri : ActivityResultContract<CreateDocRequest, Uri?>() {
    override fun createIntent(context: Context, input: CreateDocRequest): Intent =
        Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = input.mimeType
            putExtra(Intent.EXTRA_TITLE, input.fileName)
            input.initialUri?.let { putExtra(DocumentsContract.EXTRA_INITIAL_URI, it) }
        }

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? =
        if (resultCode == android.app.Activity.RESULT_OK) intent?.data else null
}

private class OpenDocumentWithInitialUri : ActivityResultContract<OpenDocRequest, Uri?>() {
    override fun createIntent(context: Context, input: OpenDocRequest): Intent =
        Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, input.mimeTypes)
            input.initialUri?.let { putExtra(DocumentsContract.EXTRA_INITIAL_URI, it) }
        }

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? =
        if (resultCode == android.app.Activity.RESULT_OK) intent?.data else null
}

class MainActivity : ComponentActivity() {

    private val importedGames = mutableListOf<GameEntry>()
    private val validationCache = mutableMapOf<String, GameValidationInfo>()
    private val deltaruneChaptersCache = mutableMapOf<String, Map<Int, DiscoveredDeltaruneChapter>>()
    private val deltaruneScansInFlight = mutableSetOf<String>()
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
    private var pendingChapterPickTarget: Pair<GameEntry, Int>? = null
    private var lastLaunchMs: Long = 0L
    private var isGridMode: Boolean = false
    private var librarySort: LibrarySort = LibrarySort.NAME_ASC
    private var engineFilter: EngineFilter = EngineFilter.ALL
    private var statusFilter: StatusFilter = StatusFilter.ALL
    private var searchQuery: String = ""
    private var searchBarExpanded: Boolean = false
    private var currentStorageStatus: CrossworldsStorageStatus? = null
    private var storageNoticeDismissed: Boolean = false
    private var steamBridgeSnapshot: AeternumPortalSteamBridge.BridgeSnapshot =
        AeternumPortalSteamBridge.BridgeSnapshot(profile = null, games = emptyList(), localMatches = emptyMap())
    private var steamLibraryLoading: Boolean = false
    private var lastSteamCredsFingerprint: String = ""
    private var steamVisibleLimit: Int = 20
    private var activeMiniMediaHandle: MiniMediaButtonHandle? = null
    private val mediaPollHandler = Handler(Looper.getMainLooper())
    private val mediaPollRunnable = object : Runnable {
        override fun run() {
            activeMiniMediaHandle?.let { handle ->
                val info = PhoneMediaRemoteController.getActiveTrackInfo(this@MainActivity)
                handle.update(this@MainActivity, appearanceStore.load().accentColor, info)
            }
            mediaPollHandler.postDelayed(this, 1000L)
        }
    }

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
            iconRes = R.drawable.ic_game_cube,
            storageTitle = "Unity Game",
            engine = GameEngine.UNITY,
            autoName = true,
            accentLeft = false
        ),
        ImportTarget(
            titleRes = R.string.import_libretro_title,
            metaRes = R.string.import_libretro_meta,
            iconRes = R.drawable.ic_game_cube,
            storageTitle = "Retro Game",
            engine = GameEngine.LIBRETRO,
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

    private val libretroCorePicker =
        registerForActivityResult(
            ActivityResultContracts.OpenDocument()
        ) { uri ->
            uri?.let { selected ->
                importLibretroCoreUri(selected)
            }
        }

    private val libretroRomPicker =
        registerForActivityResult(
            ActivityResultContracts.OpenDocument()
        ) { uri ->
            uri?.let { selected ->
                importLibretroRomUri(selected)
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

    // SAF folder picker for one-time authoritative Crossworlds storage authorization
    private val storageTreeLauncher =
        registerForActivityResult(
            ActivityResultContracts.OpenDocumentTree()
        ) { uri ->
            if (uri != null) {
                ioExecutor.execute {
                    val status = CrossworldsStorage.saveAuthorizedTreeAndInitialize(applicationContext, uri)
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        currentStorageStatus = status
                        storageNoticeDismissed = status.isReady
                        activeSettingsDialog?.updateStorageStatus(status)
                        buildInterface(animateIn = false)
                        Toast.makeText(this, status.message, Toast.LENGTH_LONG).show()
                    }
                }
            }
        }

    // SAF folder picker for assigning an individual Deltarune chapter folder
    private val chapterFolderPicker =
        registerForActivityResult(
            ActivityResultContracts.OpenDocumentTree()
        ) { uri ->
            val target = pendingChapterPickTarget
            pendingChapterPickTarget = null
            if (uri != null && target != null) {
                assignDeltaruneChapterFolder(target.first, target.second, uri)
            }
        }

    // SAF JSON picker for importing a user-directed backend package manifest
    private val manifestImportLauncher =
        registerForActivityResult(
            ActivityResultContracts.OpenDocument()
        ) { uri ->
            if (uri != null) {
                ioExecutor.execute {
                    val raw = runCatching {
                        contentResolver.openInputStream(uri)?.use { it.bufferedReader().readText() }
                    }.getOrNull()
                    val msg = if (raw.isNullOrBlank()) {
                        "Could not read manifest JSON file."
                    } else {
                        when (val res = BackendPackageManager.importUserManifestJson(applicationContext, raw)) {
                            is PackageInstallResult.Installed -> "Manifest imported: ${res.record.packageId}"
                            is PackageInstallResult.Rejected -> res.reason
                        }
                    }
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                    }
                }
            }
        }

    // SAF document creator for exporting backup archives
    private val backupExportLauncher =
        registerForActivityResult(
            CreateDocumentWithInitialUri()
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
            OpenDocumentWithInitialUri()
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


    private var pendingSingleSavePath: String? = null

    private val singleSaveExportLauncher =
        registerForActivityResult(
            ActivityResultContracts.CreateDocument("application/octet-stream")
        ) { uri ->
            val game = pendingSaveGame
            val relPath = pendingSingleSavePath
            pendingSaveGame = null
            pendingSingleSavePath = null
            if (uri != null && game != null && relPath != null) {
                ioExecutor.execute {
                    val res = SaveManager.exportSingleLiveSave(applicationContext, game.uri, relPath, uri)
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        when (res) {
                            is SaveResult.Ok -> Toast.makeText(this, "Exported $relPath successfully.", Toast.LENGTH_SHORT).show()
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
        librarySort = LibrarySort.fromKey(preferences.getString("library_sort", null))
        engineFilter = EngineFilter.fromKey(preferences.getString("library_engine_filter", null))
        statusFilter = StatusFilter.fromKey(preferences.getString("library_status_filter", null))

        loadLibrary()
        steamBridgeSnapshot = AeternumPortalSteamBridge.loadLocalSnapshot(applicationContext)
        lastSteamCredsFingerprint = AeternumPortalSteamBridge.credentialsFingerprint(applicationContext)
        buildInterface(animateIn = savedInstanceState == null)
        inspectAllGames()
        refreshSteamLibraryAsync(showToast = false)
        ioExecutor.execute {
            CrossworldsBackendManager.initializeAll(applicationContext)
        }
        // Pre-load Butterscotch status and run non-destructive authoritative storage verification off the main thread.
        ioExecutor.execute {
            ButterscotchRuntimeStatus.snapshot(applicationContext, attemptLoad = true)
            val status = CrossworldsStorage.initialize(applicationContext)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                currentStorageStatus = status
                activeSettingsDialog?.updateStorageStatus(status)
                if (!status.isReady && !storageNoticeDismissed) {
                    buildInterface(animateIn = false)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshDeltaruneChaptersOnResume()
        val fp = AeternumPortalSteamBridge.credentialsFingerprint(applicationContext)
        if (fp != lastSteamCredsFingerprint) {
            refreshSteamLibraryAsync(showToast = false)
        }
        mediaPollHandler.removeCallbacks(mediaPollRunnable)
        mediaPollHandler.post(mediaPollRunnable)
    }

    override fun onPause() {
        mediaPollHandler.removeCallbacks(mediaPollRunnable)
        super.onPause()
    }

    private fun refreshSteamLibraryAsync(showToast: Boolean) {
        if (steamLibraryLoading) return
        steamLibraryLoading = true
        lastSteamCredsFingerprint = AeternumPortalSteamBridge.credentialsFingerprint(applicationContext)
        if (showToast) buildInterface(animateIn = false)
        ioExecutor.execute {
            val snapshot = AeternumPortalSteamBridge.loadEnrichedSnapshot(applicationContext)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                steamLibraryLoading = false
                steamBridgeSnapshot = snapshot
                buildInterface(animateIn = false)
                if (showToast) {
                    val msg = snapshot.note
                        ?: if (snapshot.games.isNotEmpty()) "Synced ${snapshot.games.size} Steam game(s)."
                        else "No Steam games found. Add your Steam Web API key and SteamID64 in Settings."
                    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun openSteamGameDetails(game: SteamGame) {
        val appearance = appearanceStore.load()
        val localMatch = steamBridgeSnapshot.localMatches[game.appId]
        SteamLibrarySectionBuilder.showSteamGameDetailDialog(
            context = this,
            fonts = fonts,
            game = game,
            isLinkedLocal = localMatch != null,
            accentColor = appearance.accentColor,
            executor = ioExecutor,
            onLaunch = {
                AeternumPortalSteamBridge.launchSteamGame(this, game, localMatch)
            },
            onOpenInSteam = {
                AeternumPortalSteamBridge.openSteamUri(this, game.steamDetailsUri)
            },
            onOpenBigPicture = {
                AeternumPortalSteamBridge.openSteamUri(this, AeternumPortalSteamBridge.STEAM_BIG_PICTURE_URI)
            }
        )
    }

    private fun refreshDeltaruneChaptersOnResume() {
        val snapshot = importedGames.toList()
        if (snapshot.isEmpty()) return
        snapshot.forEach { game ->
            val profile = GameProfileStore.load(this, game.uri)
            val displayTitle = profile.customName.ifBlank { game.title }
            val shouldScan = GameRuntimeStaging.isDeltaruneTitle(displayTitle) ||
                GameRuntimeStaging.isDeltaruneTitle(game.title) ||
                deltaruneChaptersCache[game.uri]?.isNotEmpty() == true ||
                profile.chapterFolderUris.isNotEmpty()
            if (!shouldScan) return@forEach
            ioExecutor.execute {
                val discovered = GameRuntimeStaging.discoverDeltaruneChapters(
                    context = applicationContext,
                    gameUriString = game.uri,
                    customChapterUris = profile.chapterFolderUris,
                    includeStorageFallback = true
                ).associateBy { it.number }
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    val prev = deltaruneChaptersCache.put(game.uri, discovered)
                    if (prev != discovered) {
                        buildInterface(animateIn = false)
                    }
                }
            }
        }
    }


    override fun onDestroy() {
        mediaPollHandler.removeCallbacksAndMessages(null)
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
            val existingProfile = GameProfileStore.load(applicationContext, game.uri)
            val resolvedHint = existingProfile.resolveEngine(game.engine)
            val info = if (resolvedHint == GameEngine.LIBRETRO) {
                LibretroEngineAdapter.identify(applicationContext, game.uri)
            } else {
                GameDataInspector.inspectEntry(applicationContext, game.uri, resolvedHint)
            }
            val customChapters = existingProfile.chapterFolderUris
            val chapters = if (
                info.engine == GameEngine.GAMEMAKER &&
                (GameRuntimeStaging.isDeltaruneTitle(game.title) ||
                    GameRuntimeStaging.isDeltaruneTitle(info.detectedTitle.orEmpty()) ||
                    customChapters.isNotEmpty())
            ) {
                GameRuntimeStaging.discoverDeltaruneChapters(
                    context = applicationContext,
                    gameUriString = game.uri,
                    customChapterUris = customChapters,
                    includeStorageFallback = true
                ).associateBy { it.number }
            } else {
                emptyMap()
            }
            if (info.engine == GameEngine.UNITY && info.status.isVerified) {
                val steamAppId = AchievementsStore.load(applicationContext, game.uri).steamAppId?.takeIf { it > 0 }?.toLong()
                val titleForContainer = existingProfile.customName.ifBlank { info.detectedTitle ?: game.title }
                com.cyndyr.crossworlds.pcruntime.UnityPcRuntimeBridge.ensureContainer(
                    context = applicationContext,
                    gameUri = game.uri,
                    gameTitle = titleForContainer,
                    validation = info,
                    steamAppId = steamAppId
                )
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                validationCache[game.uri] = info
                deltaruneChaptersCache[game.uri] = chapters
                if (info.engine == GameEngine.GAMEMAKER) {
                    ButterscotchRuntimeStatus.recordValidation(game.title, info.status.isVerified, info.summary)
                }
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
        deltaruneChaptersCache.remove(game.uri)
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
        if (target.engine == GameEngine.LIBRETRO) {
            libretroRomPicker.launch(arrayOf("*/*"))
            return
        }
        pendingGameTitle = target.storageTitle
        pendingGameEngine = target.engine
        pendingAutoName = target.autoName
        if (target.storageTitle.equals("Deltarune", ignoreCase = true)) {
            ioExecutor.execute {
                val deltaruneHint = CrossworldsStorage.buildDeltarunePickerHint(applicationContext)
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    folderPicker.launch(deltaruneHint)
                }
            }
        } else {
            val gamesHint = CrossworldsStorage.lastKnownStatus()?.gamesDir?.resolvedUri
            folderPicker.launch(gamesHint)
        }
    }

    private fun importLibretroCoreUri(uri: Uri) {
        ioExecutor.execute {
            val fileName = resolveDocumentDisplayName(uri) ?: "core.so"
            val result = LibretroCoreManager(applicationContext).installCoreFromUri(uri, fileNameHint = fileName)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                when (result) {
                    is LibretroResult.Ok -> {
                        val c = result.value
                        Toast.makeText(
                            this,
                            "Core registered: ${c.displayName} (${c.abi} · ${c.verificationStatus.label})",
                            Toast.LENGTH_LONG
                        ).show()
                        openLibretroSettings()
                    }
                    is LibretroResult.Error -> {
                        AlertDialog.Builder(this)
                            .setTitle("Libretro Core Import Failed")
                            .setMessage(result.message)
                            .setPositiveButton("OK", null)
                            .show()
                    }
                }
            }
        }
    }

    private fun importLibretroRomUri(uri: Uri) {
        ioExecutor.execute {
            val importer = LibretroContentImporter(applicationContext)
            val result = importer.importFromSafUri(uri)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (!result.success) {
                    AlertDialog.Builder(this)
                        .setTitle("Retro Content Import")
                        .setMessage(result.errorMessage ?: "Could not import selected ROM.")
                        .setPositiveButton("OK", null)
                        .show()
                    return@runOnUiThread
                }
                val uriStr = result.contentUri ?: uri.toString()
                if (importedGames.any { it.uri == uriStr }) {
                    Toast.makeText(this, getString(R.string.toast_already_imported), Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }
                val title = result.displayTitle?.takeIf { it.isNotBlank() } ?: "Retro Game"
                val entry = GameEntry(title, uriStr, GameEngine.LIBRETRO)
                importedGames.add(entry)
                importedGames.sortBy { it.title }
                saveLibrary()

                val existingProfile = GameProfileStore.load(this, uriStr)
                GameProfileStore.save(
                    this,
                    uriStr,
                    existingProfile.copy(
                        engineOverrideKey = "libretro",
                        libretroCoreId = result.matchedCoreId.orEmpty(),
                        platformName = result.platformName
                    )
                )
                buildInterface(animateIn = false)
                inspectGameAsync(entry)

                val notes = buildList {
                    if (result.matchedCoreId == null) {
                        add("No compatible Libretro core (.so) installed yet for .${result.extension.orEmpty()} files. Import a core in Retro Gaming (Libretro L1).")
                    } else {
                        add("Matched core: ${result.matchedCoreId}")
                    }
                    if (result.missingBiosFiles.isNotEmpty()) {
                        add("Missing BIOS/system file(s) in libretro/system/: ${result.missingBiosFiles.joinToString(", ")}")
                    }
                }
                if (notes.isNotEmpty() && (result.matchedCoreId == null || result.missingBiosFiles.isNotEmpty())) {
                    AlertDialog.Builder(this)
                        .setTitle("Added \"$title\"")
                        .setMessage(notes.joinToString("\n\n"))
                        .setPositiveButton("OK", null)
                        .setNeutralButton("Open Retro Settings") { _, _ -> openLibretroSettings() }
                        .show()
                } else {
                    Toast.makeText(this, getString(R.string.toast_folder_imported, title), Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun launchContentlessCore(core: LibretroCoreInfo) {
        val intent = Intent(this, LibretroGameActivity::class.java).apply {
            putExtra(LibretroGameActivity.EXTRA_GAME_URI, LibretroContentImporter.contentlessUri(core.id))
            putExtra(LibretroGameActivity.EXTRA_GAME_TITLE, core.displayName)
            putExtra(LibretroGameActivity.EXTRA_CORE_ID, core.id)
            putExtra(LibretroGameActivity.EXTRA_CONTENTLESS, true)
        }
        startActivity(intent)
    }

    private fun pickDeltaruneChapterFolder(game: GameEntry, chapterNumber: Int) {
        pendingChapterPickTarget = game to chapterNumber
        ioExecutor.execute {
            val gameDocHint = runCatching {
                val tree = Uri.parse(game.uri)
                if (android.provider.DocumentsContract.isTreeUri(tree)) {
                    android.provider.DocumentsContract.buildDocumentUriUsingTree(
                        tree,
                        android.provider.DocumentsContract.getTreeDocumentId(tree)
                    )
                } else {
                    tree
                }
            }.getOrNull()
            val hintUri = CrossworldsStorage.resolveGameSubdirUri(
                applicationContext,
                CrossworldsStorage.DELTARUNE_DIR_NAME
            ) ?: gameDocHint ?: CrossworldsStorage.lastKnownStatus()?.gamesDir?.resolvedUri
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                Toast.makeText(
                    this,
                    "Select Chapter $chapterNumber folder in Main Storage/Aeternum/Games/DELTARUNE/",
                    Toast.LENGTH_SHORT
                ).show()
                chapterFolderPicker.launch(hintUri)
            }
        }
    }

    private fun assignDeltaruneChapterFolder(game: GameEntry, chapterNumber: Int, uri: Uri) {
        try {
            contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        } catch (error: Exception) {
            Toast.makeText(
                this,
                "Could not access folder permission: ${error.message ?: "unknown error"}",
                Toast.LENGTH_LONG
            ).show()
            return
        }

        val folderName = com.cyndyr.crossworlds.runtime.GameRuntimeStaging.folderDisplayName(uri.toString())
        ioExecutor.execute {
            val foundData = com.cyndyr.crossworlds.runtime.GameRuntimeStaging.findGameMakerDataFileInTree(
                applicationContext,
                uri
            )
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (foundData == null) {
                    Toast.makeText(
                        this,
                        "No GameMaker data file (data.win / game.unx / game.droid / game.ios) found in \"$folderName\".",
                        Toast.LENGTH_LONG
                    ).show()
                    return@runOnUiThread
                }
                val profile = GameProfileStore.load(this, game.uri)
                val updatedMap = profile.chapterFolderUris.toMutableMap().apply {
                    put(chapterNumber, uri.toString())
                }
                GameProfileStore.save(this, game.uri, profile.copy(chapterFolderUris = updatedMap))
                deltaruneChaptersCache.remove(game.uri)
                buildInterface(animateIn = false)
                Toast.makeText(
                    this,
                    "Chapter $chapterNumber linked to \"$folderName\" ($foundData).",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun clearDeltaruneChapterFolder(game: GameEntry, chapterNumber: Int) {
        val profile = GameProfileStore.load(this, game.uri)
        if (!profile.chapterFolderUris.containsKey(chapterNumber)) return
        val updatedMap = profile.chapterFolderUris.toMutableMap().apply {
            remove(chapterNumber)
        }
        GameProfileStore.save(this, game.uri, profile.copy(chapterFolderUris = updatedMap))
        deltaruneChaptersCache.remove(game.uri)
        buildInterface(animateIn = false)
        Toast.makeText(this, "Chapter $chapterNumber reset to auto-detect.", Toast.LENGTH_SHORT).show()
    }

    private fun buildDeltaruneChapterOptions(game: GameEntry, displayTitle: String): List<com.cyndyr.crossworlds.ui.DeltaruneChapterOption>? {
        val profile = GameProfileStore.load(this, game.uri)
        val customFolders = profile.chapterFolderUris
        val cached = deltaruneChaptersCache[game.uri]
        val initialReadyFromCache = if (cached == null) {
            GameRuntimeStaging.detectAvailableDeltaruneChaptersFromCache(this, game.uri)
        } else {
            emptySet()
        }
        val discoveredMap: Map<Int, DiscoveredDeltaruneChapter> = cached ?: buildMap {
            initialReadyFromCache.forEach { ch ->
                put(
                    ch,
                    DiscoveredDeltaruneChapter(
                        number = ch,
                        folderName = "chapter${ch}_windows",
                        state = DeltaruneChapterState.READY
                    )
                )
            }
        }
        val isDeltarune = GameRuntimeStaging.isDeltaruneTitle(displayTitle) ||
            GameRuntimeStaging.isDeltaruneTitle(game.title) ||
            discoveredMap.isNotEmpty() ||
            customFolders.isNotEmpty()
        if (!isDeltarune) return null
        if (cached == null && deltaruneScansInFlight.add(game.uri)) {
            ioExecutor.execute {
                val detectedMap = GameRuntimeStaging.discoverDeltaruneChapters(
                    context = applicationContext,
                    gameUriString = game.uri,
                    customChapterUris = customFolders,
                    includeStorageFallback = true
                ).associateBy { it.number }
                runOnUiThread {
                    deltaruneScansInFlight.remove(game.uri)
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    val prev = deltaruneChaptersCache.put(game.uri, detectedMap)
                    if (prev != detectedMap && (prev != null || detectedMap.isNotEmpty())) {
                        buildInterface(animateIn = false)
                    }
                }
            }
        }
        val chapterNumbers = ((1..5) + discoveredMap.keys + customFolders.keys)
            .filter { it > 0 }
            .distinct()
            .sorted()
        return chapterNumbers.map { ch ->
            val discovered = discoveredMap[ch]
            val customUri = customFolders[ch]?.takeIf { it.isNotBlank() }
            val ready = discovered?.isReady ?: (ch in initialReadyFromCache)
            com.cyndyr.crossworlds.ui.DeltaruneChapterOption(
                number = ch,
                label = "Chapter $ch",
                available = ready,
                customFolderUri = customUri,
                customFolderName = customUri?.let { GameRuntimeStaging.folderDisplayName(it) },
                statusLabel = discovered?.state?.statusLabel,
                detailMessage = discovered?.detailMessage
            )
        }
    }

    private fun launchGame(game: GameEntry, chapterNumber: Int? = null): String? {
        val now = System.currentTimeMillis()
        if (now - lastLaunchMs < 800L) return null
        val validation = validationCache[game.uri]
        val profile = GameProfileStore.load(this, game.uri)
        val customChapterUri = chapterNumber?.let { profile.chapterFolderUris[it] }?.takeIf { it.isNotBlank() }
        val detectedEngine = validation?.engine?.takeIf { it != GameEngine.UNKNOWN } ?: game.engine
        val engine = profile.resolveEngine(detectedEngine)
        val baseTitle = profile.customName.ifBlank { game.title }
        if (engine == GameEngine.LIBRETRO && chapterNumber == null) {
            val coreManager = LibretroCoreManager(this)
            val resolvedCoreId = profile.libretroCoreId.takeIf { it.isNotBlank() }
                ?: coreManager.getGlobalConfig().defaultCoreId
                ?: coreManager.listInstalledCores().firstOrNull()?.id
            if (resolvedCoreId.isNullOrBlank()) {
                return "No Libretro core installed or assigned. Open Retro Gaming (Libretro L1) from the menu to import an ARM64 core (.so)."
            }
            if (coreManager.getCore(resolvedCoreId) == null) {
                return "Assigned Libretro core '$resolvedCoreId' is missing on this device. Re-import it in Retro Gaming (Libretro L1)."
            }
            lastLaunchMs = now
            val isContentless = LibretroContentImporter.isContentlessUri(game.uri)
            val intent = Intent(this, LibretroGameActivity::class.java).apply {
                putExtra(LibretroGameActivity.EXTRA_GAME_URI, game.uri)
                putExtra(LibretroGameActivity.EXTRA_GAME_TITLE, baseTitle)
                putExtra(LibretroGameActivity.EXTRA_CORE_ID, resolvedCoreId)
                putExtra(LibretroGameActivity.EXTRA_CONTENTLESS, isContentless)
            }
            startActivity(intent)
            return null
        }
        if (chapterNumber != null) {
            if (chapterNumber <= 0) {
                return "Invalid chapter number: $chapterNumber."
            }
            val discovered = deltaruneChaptersCache[game.uri]?.get(chapterNumber)
                ?: GameRuntimeStaging.discoverDeltaruneChapter(
                    context = this,
                    gameUriString = game.uri,
                    chapterNumber = chapterNumber,
                    customChapterUriString = customChapterUri,
                    includeStorageFallback = true
                )
            if (discovered?.isReady != true) {
                return discovered?.detailMessage
                    ?: "Chapter $chapterNumber was not found in Main Storage/Aeternum/Games/DELTARUNE/ or the imported folder."
            }
        } else if (validation?.status?.isVerified != true && profile.engineOverrideKey == "auto") {
            val matchedSteamId = AchievementsStore.load(this, game.uri).steamAppId
            if (matchedSteamId != null && matchedSteamId > 0) {
                return AeternumPortalSteamBridge.openSteamUri(this, "steam://rungameid/$matchedSteamId")
            }
            return getString(R.string.detail_launch_invalid)
        }
        if (engine == GameEngine.UNITY && chapterNumber == null) {
            lastLaunchMs = now
            val matchedSteamId = AchievementsStore.load(this, game.uri).steamAppId?.takeIf { it > 0 }?.toLong()
            return when (
                val outcome = com.cyndyr.crossworlds.pcruntime.UnityPcRuntimeBridge.prepareAndAttemptLaunch(
                    context = this,
                    gameUri = game.uri,
                    gameTitle = baseTitle,
                    validation = validation,
                    steamAppId = matchedSteamId
                )
            ) {
                is com.cyndyr.crossworlds.pcruntime.UnityLaunchOutcome.ReadyToRun -> null
                is com.cyndyr.crossworlds.pcruntime.UnityLaunchOutcome.NeedsPcRuntime -> outcome.reason
                is com.cyndyr.crossworlds.pcruntime.UnityLaunchOutcome.Blocked -> outcome.reason
            }
        }
        lastLaunchMs = now
        val launchTitle = if (chapterNumber != null) "$baseTitle — Chapter $chapterNumber" else baseTitle
        val intent = Intent(this, GameRuntimeActivity::class.java).apply {
            putExtra(GameRuntimeActivity.EXTRA_GAME_URI, game.uri)
            putExtra(GameRuntimeActivity.EXTRA_GAME_TITLE, launchTitle)
            putExtra(GameRuntimeActivity.EXTRA_GAME_BASE_TITLE, baseTitle)
            putExtra(GameRuntimeActivity.EXTRA_GAME_ENGINE, engine.storageKey)
            if (chapterNumber != null) {
                putExtra(GameRuntimeActivity.EXTRA_GAME_CHAPTER_NUM, chapterNumber)
            }
            if (customChapterUri != null) {
                putExtra(GameRuntimeActivity.EXTRA_GAME_CHAPTER_URI, customChapterUri)
            }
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
            },
            onExportSingleSave = { relPath ->
                pendingSaveGame = game
                pendingSingleSavePath = relPath
                val baseName = File(relPath).name
                singleSaveExportLauncher.launch(baseName)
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

    private fun openGameProfile(game: GameEntry) {
        val appearance = appearanceStore.load()
        GameProfileDialog(
            context = this,
            fonts = fonts,
            game = game,
            validation = validationCache[game.uri],
            accentColor = appearance.accentColor,
            onProfileSaved = {
                buildInterface(animateIn = false)
            }
        ).show()
    }

    private fun openGameDetails(game: GameEntry) {
        val validation = validationCache[game.uri]
        val appearance = appearanceStore.load()
        val matchedSteamAppId = AchievementsStore.load(this, game.uri).steamAppId?.takeIf { it > 0 }?.toLong()
        GameDetailDialog(
            context = this,
            fonts = fonts,
            game = game,
            iconSpec = iconStore.getGameIcon(game.uri, game.title),
            heroBannerPath = iconStore.getGameHeroBanner(game.uri),
            gridCoverPath = iconStore.getGameGrid(game.uri),
            validation = validation,
            accentColor = appearance.accentColor,
            chapterOptions = null,
            onLaunchChapter = null,
            onSelectChapterFolder = null,
            onClearChapterFolder = null,
            steamAppId = matchedSteamAppId,
            onLaunchSteam = matchedSteamAppId?.let { appId ->
                { AeternumPortalSteamBridge.openSteamUri(this, "steam://rungameid/$appId") }
            },
            onOpenInSteam = matchedSteamAppId?.let { appId ->
                { AeternumPortalSteamBridge.openSteamUri(this, "steam://nav/games/details/$appId") }
            },
            onLaunch = { launchGame(game) },
            onOpenProfile = { openGameProfile(game) },
            onOpenPcRuntime = {
                com.cyndyr.crossworlds.pcruntime.PcRuntimeDiagnosticsDialog(
                    context = this,
                    fonts = fonts,
                    accentColor = appearance.accentColor
                ).show()
            },
            onRescan = { inspectGameAsync(game, showRescanToast = true) },
            onEditIcon = { openGameIconEditor(game) },
            onFetchArtwork = { openSteamGridDbForGame(game, if (isGridMode) SgdbAssetType.GRID else SgdbAssetType.HERO) },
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
            allowGrids = false,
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
            hasExistingGrid = iconStore.getGameGrid(game.uri) != null,
            allowGrids = true,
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
            onGridSelected = { savedPath ->
                iconStore.saveGameGrid(game.uri, savedPath)
                buildInterface(animateIn = false)
                Toast.makeText(this, getString(R.string.toast_grid_updated), Toast.LENGTH_SHORT).show()
            },
            onClearHero = {
                iconStore.resetGameHeroBanner(game.uri)
                buildInterface(animateIn = false)
                Toast.makeText(this, getString(R.string.toast_hero_cleared), Toast.LENGTH_SHORT).show()
            },
            onClearGrid = {
                iconStore.resetGameGrid(game.uri)
                buildInterface(animateIn = false)
                Toast.makeText(this, getString(R.string.toast_grid_cleared), Toast.LENGTH_SHORT).show()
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

    private fun openMusicPlayerDialog() {
        AeternumMusicPlayerDialog(
            context = this,
            fonts = fonts,
            accentColor = appearanceStore.load().accentColor
        ).show()
    }

    private fun openLibretroSettings() {
        LibretroSettingsDialog(
            context = this,
            fonts = fonts,
            accentColor = appearanceStore.load().accentColor,
            onImportCore = { libretroCorePicker.launch(arrayOf("*/*")) },
            onImportRom = { libretroRomPicker.launch(arrayOf("*/*")) },
            onLaunchContentless = { core -> launchContentlessCore(core) }
        ).show()
    }

    private fun openHamburgerMenu() {
        AeternumHamburgerMenuDialog(
            context = this,
            fonts = fonts,
            accentColor = appearanceStore.load().accentColor,
            onOpenMediaPlayer = { openMusicPlayerDialog() },
            onChangeBackground = { openSteamGridDbForHero(SgdbAssetType.HERO) },
            onOpenLibretro = { openLibretroSettings() },
            onOpenSettings = { openSettingsDialog() }
        ).show()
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
                val backupsHint = CrossworldsStorage.lastKnownStatus()?.appBackupsDir?.resolvedUri
                backupExportLauncher.launch(
                    CreateDocRequest("aeternum-backup-$stamp.zip", "application/zip", backupsHint)
                )
            },
            onRestoreBackup = {
                val backupsHint = CrossworldsStorage.lastKnownStatus()?.appBackupsDir?.resolvedUri
                backupImportLauncher.launch(
                    OpenDocRequest(arrayOf("application/zip", "application/octet-stream"), backupsHint)
                )
            },
            onExportAllSaves = {
                val stamp = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
                collectionSaveExportLauncher.launch("aeternum-saves-$stamp.zip")
            },
            initialStorageStatus = currentStorageStatus,
            onAuthorizeStorage = { promptStorageAuthorization() },
            onRecheckStorage = { recheckStorageAsync(showToast = true) },
            onOpenLibretro = { openLibretroSettings() },
            onSave = { updated ->
                appearanceStore.save(updated)
                if (AeternumPortalSteamBridge.credentialsFingerprint(applicationContext) != lastSteamCredsFingerprint) {
                    refreshSteamLibraryAsync(showToast = false)
                } else {
                    buildInterface(animateIn = false)
                }
                Toast.makeText(this, getString(R.string.toast_settings_saved), Toast.LENGTH_SHORT).show()
            },
            onReset = {
                appearanceStore.reset()
                buildInterface(animateIn = false)
                Toast.makeText(this, getString(R.string.toast_settings_reset), Toast.LENGTH_SHORT).show()
            },
            onDismissUnapplied = { draftPath ->
                appearanceStore.deleteUnusedTemp(draftPath, appearanceStore.load())
                if (AeternumPortalSteamBridge.credentialsFingerprint(applicationContext) != lastSteamCredsFingerprint) {
                    refreshSteamLibraryAsync(showToast = false)
                }
            }
        )
        activeSettingsDialog = dlg
        dlg.show()
    }

    private fun promptStorageAuthorization() {
        val hint = CrossworldsStorage.buildPrimaryRootPickerHint(this)
        Toast.makeText(
            this,
            "Select Main Storage or your Aeternum folder to grant directory access.",
            Toast.LENGTH_LONG
        ).show()
        storageTreeLauncher.launch(hint)
    }

    private fun recheckStorageAsync(showToast: Boolean) {
        ioExecutor.execute {
            val status = CrossworldsStorage.initialize(applicationContext)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                currentStorageStatus = status
                if (status.isReady) storageNoticeDismissed = true
                activeSettingsDialog?.updateStorageStatus(status)
                buildInterface(animateIn = false)
                if (showToast) {
                    Toast.makeText(this, status.message, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun performBackupExport(destinationUri: Uri, snapshot: AppearanceSettings) {
        val gamesCopy = importedGames.toList()
        ioExecutor.execute {
            val outcome = BackupManager.exportBackup(
                context = applicationContext,
                destinationUri = destinationUri,
                appearance = snapshot,
                games = gamesCopy,
                iconStore = iconStore,
                apiKeyStore = apiKeyStore
            )
            val refreshedStorage = CrossworldsStorage.initialize(applicationContext)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                currentStorageStatus = refreshedStorage
                activeSettingsDialog?.updateStorageStatus(refreshedStorage)
                when (outcome) {
                    is BackupOutcome.Success -> {
                        val d = outcome.data
                        val toastMsg = getString(R.string.toast_backup_export_ok, d.gameCount, d.assetCount)
                        Toast.makeText(this, toastMsg, Toast.LENGTH_LONG).show()
                        if (d.skippedItems.isNotEmpty() || d.libretroCoresCount > 0 || d.libretroSavesCount > 0 || d.libretroStatesCount > 0) {
                            val summary = buildString {
                                appendLine("Exported ${d.gameCount} game(s), ${d.assetCount} asset/save files.")
                                appendLine("Libretro: ${d.libretroCoresCount} core(s), ${d.libretroSavesCount} SRAM file(s), ${d.libretroStatesCount} save state(s), ${d.libretroSystemFilesCount} BIOS/system file(s).")
                                if (d.skippedItems.isNotEmpty()) {
                                    appendLine("\nNot exported (reported):")
                                    d.skippedItems.take(12).forEach { appendLine("• $it") }
                                    if (d.skippedItems.size > 12) appendLine("• …and ${d.skippedItems.size - 12} more")
                                }
                            }
                            AlertDialog.Builder(this)
                                .setTitle("Aeternum Backup Exported")
                                .setMessage(summary.trim())
                                .setPositiveButton("OK", null)
                                .show()
                        }
                    }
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
                iconStore = iconStore,
                apiKeyStore = apiKeyStore
            )
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                when (outcome) {
                    is BackupOutcome.Success -> {
                        val d = outcome.data
                        importedGames.clear()
                        importedGames.addAll(d.restoredGames)
                        validationCache.clear()
                        deltaruneChaptersCache.clear()
                        saveLibrary()
                        buildInterface(animateIn = false)
                        inspectAllGames()
                        val msg = if (d.restoredApiKey) {
                            "${getString(R.string.toast_backup_restore_ok, d.gameCount)} Credentials restored."
                        } else {
                            getString(R.string.toast_backup_restore_ok, d.gameCount)
                        }
                        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                        if (d.missingCoresOnDevice.isNotEmpty() || d.missingContentRefs.isNotEmpty() || d.skippedItems.isNotEmpty() || d.libretroCoresCount > 0 || d.libretroStatesCount > 0) {
                            val report = buildString {
                                appendLine("Restored ${d.gameCount} game(s), profiles, preferences, and artwork.")
                                appendLine("Libretro restored: ${d.libretroCoresCount} core record(s), ${d.libretroSavesCount} SRAM file(s), ${d.libretroStatesCount} save state(s), ${d.libretroSystemFilesCount} BIOS/system file(s).")
                                if (d.missingCoresOnDevice.isNotEmpty()) {
                                    appendLine("\nMissing / Incompatible Cores (configuration & saves preserved):")
                                    d.missingCoresOnDevice.forEach { appendLine("• $it") }
                                }
                                if (d.missingContentRefs.isNotEmpty()) {
                                    appendLine("\nGame Files Needing Re-Authorization (SAF permissions don't cross devices; saves & settings preserved):")
                                    d.missingContentRefs.forEach { appendLine("• $it") }
                                }
                                if (d.skippedItems.isNotEmpty()) {
                                    appendLine("\nSkipped Entries:")
                                    d.skippedItems.take(10).forEach { appendLine("• $it") }
                                }
                            }
                            AlertDialog.Builder(this)
                                .setTitle("Aeternum Restore Report")
                                .setMessage(report.trim())
                                .setPositiveButton("OK", null)
                                .show()
                        }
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
                onOpenMediaPlayer = { openMusicPlayerDialog() },
                onOpenMenu = { openHamburgerMenu() },
                onMiniMediaBound = { handle -> activeMiniMediaHandle = handle }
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

        val cardGap = appearance.density.cardGapDp
        val sectionGap = appearance.density.sectionGapDp

        // Aeternum Portal entry point wired directly to embedded Compose host activity
        val portalAccent = appearance.accentColor
        val portalBorder = Color.argb(70, 212, 175, 55)
        val portalPressed = ContextCompat.getColor(this, R.color.cw_surface_pressed)
        val portalBtnText = CrossworldsComponents.contrastTextOn(portalAccent)
        val portalBanner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            background = SurfaceStyle.gradientCard(
                context = this@MainActivity,
                startColor = Color.argb(220, 22, 22, 34),
                endColor = Color.argb(240, 14, 14, 22),
                strokeColor = portalBorder,
                radiusDp = 18f
            )
            setPadding(16.dp(this@MainActivity), 14.dp(this@MainActivity), 16.dp(this@MainActivity), 14.dp(this@MainActivity))
            contentDescription = getString(R.string.portal_banner_title)
            val launchPortalAction = {
                startActivity(Intent(this@MainActivity, AeternumPortalHostActivity::class.java))
            }
            setOnClickListener { launchPortalAction() }

            val portalIconBox = FrameLayout(this@MainActivity).apply {
                background = SurfaceStyle.rounded(this@MainActivity, Color.argb(50, 212, 175, 55), strokeColor = portalAccent, strokeWidthDp = 1f, radiusDp = 12f)
                val icon = TextView(this@MainActivity).apply {
                    text = "🚀"
                    gravity = Gravity.CENTER
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                }
                addView(icon, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            }
            addView(portalIconBox, LinearLayout.LayoutParams(44.dp(this@MainActivity), 44.dp(this@MainActivity)))

            val portalTextCol = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(14.dp(this@MainActivity), 0, 8.dp(this@MainActivity), 0)
            }
            portalTextCol.addView(TextView(this@MainActivity).apply {
                text = "AETERNUM PORTAL"
                typeface = fonts.orbitronBold
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.cw_ink))
                letterSpacing = 0.10f
            })
            portalTextCol.addView(TextView(this@MainActivity).apply {
                text = "Console & Big Picture Mode · Full Gamepad Experience"
                typeface = fonts.bodyRegular
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.cw_ink_secondary))
                setPadding(0, 2.dp(this@MainActivity), 0, 0)
            })
            addView(portalTextCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

            addView(TextView(this@MainActivity).apply {
                text = "Launch"
                typeface = fonts.bodyBold
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(portalBtnText)
                gravity = Gravity.CENTER
                minHeight = 48.dp(this@MainActivity)
                minWidth = 84.dp(this@MainActivity)
                setPadding(16.dp(this@MainActivity), 0, 16.dp(this@MainActivity), 0)
                background = SurfaceStyle.ripple(this@MainActivity, portalAccent, portalPressed, Color.TRANSPARENT, radiusDp = 12f)
                isClickable = true
                isFocusable = true
                contentDescription = getString(R.string.portal_banner_launch)
                setOnClickListener { launchPortalAction() }
            })
        }
        body.addView(portalBanner, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = cardGap.dp(this@MainActivity) })

        // Non-blocking storage setup notice when Android scoped storage requires folder access
        val stStatus = currentStorageStatus
        if (stStatus != null && !stStatus.isReady && !storageNoticeDismissed) {
            val stSurface = ContextCompat.getColor(this, R.color.cw_surface)
            val stRaised = ContextCompat.getColor(this, R.color.cw_surface_raised)
            val stPressed = ContextCompat.getColor(this, R.color.cw_surface_pressed)
            val stBorder = ContextCompat.getColor(this, R.color.cw_border)
            val stInk = ContextCompat.getColor(this, R.color.cw_ink)
            val stSec = ContextCompat.getColor(this, R.color.cw_ink_secondary)
            val stWarn = ContextCompat.getColor(
                this,
                if (stStatus.state == StorageAccessState.UNAVAILABLE) R.color.cw_danger else R.color.cw_amber
            )
            val noticeCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = SurfaceStyle.rounded(this@MainActivity, stSurface, stWarn, 1f, radiusDp = 14f)
                setPadding(14.dp(this@MainActivity), 12.dp(this@MainActivity), 14.dp(this@MainActivity), 10.dp(this@MainActivity))
                addView(TextView(this@MainActivity).apply {
                    text = "Shared Storage Setup · ${stStatus.state.label}"
                    typeface = fonts.bodyBold
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setTextColor(stInk)
                })
                addView(TextView(this@MainActivity).apply {
                    text = "${stStatus.message}\nLayout: Aeternum/Games/ · Aeternum/Aeternum Backups/Game Archives/ · Aeternum/Aeternum Backups/Backups/"
                    typeface = fonts.bodyRegular
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setTextColor(stSec)
                    setLineSpacing(2f.dpF(this@MainActivity), 1.15f)
                    setPadding(0, 4.dp(this@MainActivity), 0, 10.dp(this@MainActivity))
                })
                val btnRow = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL }
                btnRow.addView(TextView(this@MainActivity).apply {
                    text = "Grant Folder Access"
                    typeface = fonts.bodyBold
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setTextColor(CrossworldsComponents.contrastTextOn(appearance.accentColor))
                    gravity = Gravity.CENTER
                    minHeight = 48.dp(this@MainActivity)
                    setPadding(12.dp(this@MainActivity), 0, 12.dp(this@MainActivity), 0)
                    isClickable = true
                    isFocusable = true
                    background = SurfaceStyle.ripple(this@MainActivity, appearance.accentColor, stPressed, Color.TRANSPARENT, radiusDp = 10f)
                    setOnClickListener { promptStorageAuthorization() }
                }, LinearLayout.LayoutParams(0, 48.dp(this@MainActivity), 1f))
                btnRow.addView(TextView(this@MainActivity).apply {
                    text = "Later"
                    typeface = fonts.bodyMedium
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setTextColor(stSec)
                    gravity = Gravity.CENTER
                    minHeight = 48.dp(this@MainActivity)
                    setPadding(14.dp(this@MainActivity), 0, 14.dp(this@MainActivity), 0)
                    isClickable = true
                    isFocusable = true
                    background = SurfaceStyle.ripple(this@MainActivity, stRaised, stPressed, stBorder, radiusDp = 10f)
                    setOnClickListener {
                        storageNoticeDismissed = true
                        buildInterface(animateIn = false)
                    }
                }, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    48.dp(this@MainActivity)
                ).apply { marginStart = 8.dp(this@MainActivity) })
                addView(btnRow)
            }
            body.addView(noticeCard, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = cardGap.dp(this@MainActivity) })
        }

        // Section 01: Import Targets (user-togglable in Appearance settings)
        if (appearance.showAddGameSection) {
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
                        if (idx > 0) topMargin = cardGap.dp(this@MainActivity)
                    }
                )
            }

            addVerticalSpace(body, sectionGap)
        }

        // Section 02: Imported Library (with Sort, Filter, Search & Grid/List toggle)
        val pressedColor = ContextCompat.getColor(this, R.color.cw_surface_pressed)
        val borderColor = ContextCompat.getColor(this, R.color.cw_border)
        val surfaceColor = ContextCompat.getColor(this, R.color.cw_surface)
        val surfaceRaisedColor = ContextCompat.getColor(this, R.color.cw_surface_raised)
        val inkColor = ContextCompat.getColor(this, R.color.cw_ink)
        val inkSecondaryColor = ContextCompat.getColor(this, R.color.cw_ink_secondary)

        val statsByUri = importedGames.associate { it.uri to GameStatsStore.getGameStats(this, it.uri) }
        val profileByUri = importedGames.associate { it.uri to GameProfileStore.load(this, it.uri) }
        val savedOrder = preferences.getStringSet("games", emptySet())?.toList().orEmpty()
            .mapIndexedNotNull { idx, raw -> raw.split("|", limit = 3).getOrNull(1)?.let { it to idx } }
            .toMap()

        val filteredGames = importedGames.filter { game ->
            val profile = profileByUri[game.uri]
            val validation = validationCache[game.uri]
            val displayName = profile?.customName?.ifBlank { game.title } ?: game.title
            val resolvedEng = profile?.resolveEngine(
                validation?.engine?.takeIf { it != GameEngine.UNKNOWN } ?: game.engine
            ) ?: game.engine
            val isReady = validation?.status?.isVerified == true

            val matchesEngine = when (engineFilter) {
                EngineFilter.ALL -> true
                EngineFilter.GAMEMAKER -> resolvedEng == GameEngine.GAMEMAKER
                EngineFilter.UNITY -> resolvedEng == GameEngine.UNITY
                EngineFilter.LIBRETRO -> resolvedEng == GameEngine.LIBRETRO
            }
            val matchesStatus = when (statusFilter) {
                StatusFilter.ALL -> true
                StatusFilter.READY -> isReady
                StatusFilter.NEEDS_CHECK -> !isReady
            }
            val q = searchQuery.trim()
            val matchesVisibility = (profile?.showOnHomeScreen != false) || q.isNotEmpty()
            val matchesQuery = q.isEmpty() ||
                displayName.contains(q, ignoreCase = true) ||
                game.title.contains(q, ignoreCase = true) ||
                resolvedEng.displayName.contains(q, ignoreCase = true) ||
                (profile?.platformName?.contains(q, ignoreCase = true) == true)
            matchesEngine && matchesStatus && matchesVisibility && matchesQuery
        }.let { list ->
            when (librarySort) {
                LibrarySort.NAME_ASC -> list.sortedBy {
                    (profileByUri[it.uri]?.customName?.ifBlank { it.title } ?: it.title).lowercase(Locale.US)
                }
                LibrarySort.NAME_DESC -> list.sortedByDescending {
                    (profileByUri[it.uri]?.customName?.ifBlank { it.title } ?: it.title).lowercase(Locale.US)
                }
                LibrarySort.RECENTLY_PLAYED -> list.sortedByDescending { statsByUri[it.uri]?.lastPlayedMs ?: 0L }
                LibrarySort.MOST_PLAYED -> list.sortedByDescending { statsByUri[it.uri]?.totalPlaytimeMs ?: 0L }
                LibrarySort.ENGINE -> list.sortedWith(
                    compareBy(
                        {
                            val p = profileByUri[it.uri]
                            val v = validationCache[it.uri]
                            (p?.resolveEngine(v?.engine?.takeIf { e -> e != GameEngine.UNKNOWN } ?: it.engine) ?: it.engine).displayName
                        },
                        { (profileByUri[it.uri]?.customName?.ifBlank { it.title } ?: it.title).lowercase(Locale.US) }
                    )
                )
                LibrarySort.RECENTLY_ADDED -> list.sortedByDescending { savedOrder[it.uri] ?: -1 }
            }
        }

        val controlsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val sortBtn = TextView(this).apply {
            text = "Sort"
            typeface = fonts.bodyMedium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(appearance.accentColor)
            gravity = Gravity.CENTER
            minHeight = 48.dp(this@MainActivity)
            minWidth = 48.dp(this@MainActivity)
            setPadding(12.dp(this@MainActivity), 0, 12.dp(this@MainActivity), 0)
            isClickable = true
            isFocusable = true
            contentDescription = "Sort library games"
            background = SurfaceStyle.ripple(this@MainActivity, Color.TRANSPARENT, pressedColor, borderColor, radiusDp = 10f)
            setOnClickListener {
                val options = LibrarySort.entries
                val currentIdx = options.indexOf(librarySort).coerceAtLeast(0)
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Sort Library")
                    .setSingleChoiceItems(options.map { it.label }.toTypedArray(), currentIdx) { dlg, which ->
                        librarySort = options[which]
                        preferences.edit().putString("library_sort", librarySort.key).apply()
                        dlg.dismiss()
                        buildInterface(animateIn = false)
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
        }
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
        controlsRow.addView(sortBtn)
        controlsRow.addView(viewToggle, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { marginStart = 6.dp(this@MainActivity) })

        val isFiltered = engineFilter != EngineFilter.ALL || statusFilter != StatusFilter.ALL || searchQuery.isNotBlank()
        val badgeText = if (isFiltered) {
            "${filteredGames.size}/${importedGames.size}"
        } else {
            importedGames.size.toString().padStart(2, '0')
        }

        body.addView(
            CrossworldsComponents.sectionHeader(
                context = this,
                fonts = fonts,
                index = "02",
                title = getString(R.string.section_library_title),
                trailingBadge = badgeText,
                trailingView = if (importedGames.isNotEmpty()) controlsRow else null
            )
        )

        if (importedGames.isNotEmpty()) {
            // Compact horizontally scrollable filter chips + Search toggle
            val chipRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            fun addFilterChip(label: String, selected: Boolean, onClick: () -> Unit) {
                val chip = TextView(this).apply {
                    text = label
                    typeface = fonts.bodyMedium
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setTextColor(if (selected) appearance.accentColor else inkSecondaryColor)
                    gravity = Gravity.CENTER
                    minHeight = 48.dp(this@MainActivity)
                    setPadding(12.dp(this@MainActivity), 0, 12.dp(this@MainActivity), 0)
                    isClickable = true
                    isFocusable = true
                    background = SurfaceStyle.ripple(
                        this@MainActivity,
                        if (selected) CrossworldsComponents.accentTint(appearance.accentColor, 42) else surfaceRaisedColor,
                        pressedColor,
                        if (selected) appearance.accentColor else borderColor,
                        radiusDp = 10f
                    )
                    setOnClickListener { onClick() }
                }
                chipRow.addView(chip, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    48.dp(this@MainActivity)
                ).apply {
                    if (chipRow.childCount > 0) marginStart = 6.dp(this@MainActivity)
                })
            }

            addFilterChip("Search", searchBarExpanded || searchQuery.isNotBlank()) {
                searchBarExpanded = !searchBarExpanded
                if (!searchBarExpanded && searchQuery.isNotBlank()) searchQuery = ""
                buildInterface(animateIn = false)
            }
            EngineFilter.entries.forEach { ef ->
                addFilterChip(if (ef == EngineFilter.ALL) "All" else ef.label, engineFilter == ef) {
                    engineFilter = ef
                    preferences.edit().putString("library_engine_filter", ef.key).apply()
                    buildInterface(animateIn = false)
                }
            }
            addFilterChip("Ready", statusFilter == StatusFilter.READY) {
                statusFilter = if (statusFilter == StatusFilter.READY) StatusFilter.ALL else StatusFilter.READY
                preferences.edit().putString("library_status_filter", statusFilter.key).apply()
                buildInterface(animateIn = false)
            }
            addFilterChip("Needs Check", statusFilter == StatusFilter.NEEDS_CHECK) {
                statusFilter = if (statusFilter == StatusFilter.NEEDS_CHECK) StatusFilter.ALL else StatusFilter.NEEDS_CHECK
                preferences.edit().putString("library_status_filter", statusFilter.key).apply()
                buildInterface(animateIn = false)
            }

            body.addView(
                HorizontalScrollView(this).apply {
                    isHorizontalScrollBarEnabled = false
                    addView(chipRow)
                },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = 8.dp(this@MainActivity)
                }
            )

            // Active sort readout
            body.addView(TextView(this).apply {
                text = "Sorted by: ${librarySort.label}"
                typeface = fonts.bodyRegular
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTextColor(inkMuted)
                setPadding(2.dp(this@MainActivity), 0, 2.dp(this@MainActivity), 8.dp(this@MainActivity))
            })

            if (searchBarExpanded || searchQuery.isNotBlank()) {
                val searchRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val searchInput = EditText(this).apply {
                    setText(searchQuery)
                    setSelection(searchQuery.length)
                    hint = "Filter games by title or engine…"
                    setHintTextColor(inkMuted)
                    setTextColor(inkColor)
                    typeface = fonts.bodyRegular
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                    isSingleLine = true
                    imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
                    minimumHeight = 48.dp(this@MainActivity)
                    setPadding(12.dp(this@MainActivity), 0, 12.dp(this@MainActivity), 0)
                    background = SurfaceStyle.rounded(this@MainActivity, surfaceColor, appearance.accentColor, 1f, radiusDp = 12f)
                    setOnEditorActionListener { v, _, _ ->
                        searchQuery = v.text.toString()
                        buildInterface(animateIn = false)
                        true
                    }
                }
                searchRow.addView(searchInput, LinearLayout.LayoutParams(0, 48.dp(this@MainActivity), 1f))
                val applySearchBtn = TextView(this).apply {
                    text = "Apply"
                    typeface = fonts.bodyBold
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setTextColor(CrossworldsComponents.contrastTextOn(appearance.accentColor))
                    gravity = Gravity.CENTER
                    minHeight = 48.dp(this@MainActivity)
                    setPadding(14.dp(this@MainActivity), 0, 14.dp(this@MainActivity), 0)
                    isClickable = true
                    isFocusable = true
                    background = SurfaceStyle.ripple(this@MainActivity, appearance.accentColor, pressedColor, Color.TRANSPARENT, radiusDp = 10f)
                    setOnClickListener {
                        searchQuery = searchInput.text.toString()
                        buildInterface(animateIn = false)
                    }
                }
                searchRow.addView(applySearchBtn, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    48.dp(this@MainActivity)
                ).apply { marginStart = 8.dp(this@MainActivity) })
                body.addView(searchRow, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = 10.dp(this@MainActivity) })
            }
        }

        val gridHeightDp = when (appearance.artworkSize) {
            com.cyndyr.crossworlds.ui.ArtworkSize.COMPACT -> 152
            com.cyndyr.crossworlds.ui.ArtworkSize.STANDARD -> 190
            com.cyndyr.crossworlds.ui.ArtworkSize.LARGE -> 232
        }

        if (importedGames.isEmpty()) {
            body.addView(
                CrossworldsComponents.emptyLibrarySlot(this, fonts),
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
        } else if (filteredGames.isEmpty()) {
            val emptyFilter = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(20.dp(this@MainActivity), 24.dp(this@MainActivity), 20.dp(this@MainActivity), 24.dp(this@MainActivity))
                background = SurfaceStyle.rounded(this@MainActivity, surfaceColor, borderColor, 1f, radiusDp = 14f)
                addView(TextView(this@MainActivity).apply {
                    text = "No games match your current filter."
                    typeface = fonts.bodyBold
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    setTextColor(inkColor)
                    gravity = Gravity.CENTER
                })
                addView(TextView(this@MainActivity).apply {
                    text = "Clear Filters"
                    typeface = fonts.bodyBold
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setTextColor(CrossworldsComponents.contrastTextOn(appearance.accentColor))
                    gravity = Gravity.CENTER
                    minHeight = 48.dp(this@MainActivity)
                    setPadding(18.dp(this@MainActivity), 0, 18.dp(this@MainActivity), 0)
                    isClickable = true
                    isFocusable = true
                    background = SurfaceStyle.ripple(this@MainActivity, appearance.accentColor, pressedColor, Color.TRANSPARENT, radiusDp = 10f)
                    setOnClickListener {
                        engineFilter = EngineFilter.ALL
                        statusFilter = StatusFilter.ALL
                        searchQuery = ""
                        searchBarExpanded = false
                        preferences.edit()
                            .putString("library_engine_filter", EngineFilter.ALL.key)
                            .putString("library_status_filter", StatusFilter.ALL.key)
                            .apply()
                        buildInterface(animateIn = false)
                    }
                }, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    48.dp(this@MainActivity)
                ).apply { topMargin = 12.dp(this@MainActivity) })
            }
            body.addView(emptyFilter, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))
        } else if (isGridMode) {
            filteredGames.chunked(2).forEachIndexed { rowIdx, pair ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                }
                pair.forEachIndexed { colIdx, game ->
                    val validation = validationCache[game.uri]
                    val profile = profileByUri[game.uri]
                    val displayGame = if (!profile?.customName.isNullOrBlank()) game.copy(title = profile!!.customName) else game
                    val resolvedEng = profile?.resolveEngine(validation?.engine?.takeIf { it != GameEngine.UNKNOWN } ?: game.engine) ?: game.engine
                    row.addView(
                        CrossworldsComponents.gameGridCard(
                            context = this,
                            fonts = fonts,
                            game = displayGame,
                            iconSpec = iconStore.getGameIcon(game.uri, displayGame.title),
                            accentColor = appearance.accentColor,
                            heroBannerPath = iconStore.getGameHeroBanner(game.uri),
                            gridCoverPath = iconStore.getGameGrid(game.uri),
                            gridHeightDp = gridHeightDp,
                            validationOk = validation?.status?.isVerified == true,
                            detectedEngine = resolvedEng,
                            onPlay = {
                                launchGame(game)?.let { err ->
                                    Toast.makeText(this, err, Toast.LENGTH_LONG).show()
                                }
                            },
                            onOpenDetails = { openGameDetails(game) },
                            onCustomizeIcon = { openGameIconEditor(game) }
                        ),
                        LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                            if (colIdx > 0) marginStart = cardGap.dp(this@MainActivity)
                        }
                    )
                }
                if (pair.size == 1) {
                    row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f).apply {
                        marginStart = cardGap.dp(this@MainActivity)
                    })
                }
                body.addView(
                    row,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        if (rowIdx > 0) topMargin = cardGap.dp(this@MainActivity)
                    }
                )
            }
        } else {
            filteredGames.forEachIndexed { idx, game ->
                val validation = validationCache[game.uri]
                val profile = profileByUri[game.uri]
                val displayGame = if (!profile?.customName.isNullOrBlank()) game.copy(title = profile!!.customName) else game
                val resolvedEng = profile?.resolveEngine(validation?.engine?.takeIf { it != GameEngine.UNKNOWN } ?: game.engine) ?: game.engine
                val stats = if (appearance.showPlaytimeOnCards) statsByUri[game.uri] else null
                val summaryWithStats = buildString {
                    append(validation?.summary ?: "")
                    if (stats != null && stats.launchCount > 0) {
                        if (isNotEmpty()) append(" · ")
                        append(GameStatsStore.formatDuration(stats.totalPlaytimeMs))
                    }
                }.ifBlank { null }
                val chapterOpts = null
                body.addView(
                    CrossworldsComponents.gameEntryCard(
                        context = this,
                        fonts = fonts,
                        index = idx,
                        game = displayGame,
                        iconSpec = iconStore.getGameIcon(game.uri, displayGame.title),
                        accentColor = appearance.accentColor,
                        heroBannerPath = iconStore.getGameHeroBanner(game.uri),
                        gridCoverPath = iconStore.getGameGrid(game.uri),
                        validationSummary = summaryWithStats,
                        validationOk = validation?.status?.isVerified == true,
                        detectedEngine = resolvedEng,
                        chapterOptions = null,
                        onLaunchChapter = null,
                        onSelectChapterFolder = null,
                        onClearChapterFolder = null,
                        onPlay = {
                            launchGame(game)?.let { err ->
                                Toast.makeText(this, err, Toast.LENGTH_LONG).show()
                            }
                        },
                        onOpenDetails = { openGameDetails(game) },
                        onCustomizeIcon = { openGameIconEditor(game) },
                        onFetchArtwork = { openSteamGridDbForGame(game, SgdbAssetType.GRID) },
                        onRemove = { removeGame(game) }
                    ),
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        if (idx > 0) topMargin = cardGap.dp(this@MainActivity)
                    }
                )
            }
        }

        // Section 03: Steam Library (reuses AeternumPortalSteamBridge — no mock games or Store API)
        val hasSteamCreds = AeternumPortalSteamBridge.hasSteamCredentials(this)
        val steamAllGames = steamBridgeSnapshot.games
        if (hasSteamCreds || steamAllGames.isNotEmpty()) {
            addVerticalSpace(body, sectionGap)
            val steamQuery = searchQuery.trim()
            val sortedSteam = steamAllGames
                .filter { g ->
                    steamQuery.isEmpty() ||
                        g.title.contains(steamQuery, ignoreCase = true) ||
                        g.appId.toString().contains(steamQuery)
                }
                .sortedWith(
                    compareByDescending<SteamGame> { steamBridgeSnapshot.localMatches.containsKey(it.appId) }
                        .thenByDescending { it.lastLaunchedMillis }
                        .thenByDescending { it.isRecentlyPlayed }
                        .thenByDescending { it.playtimeMinutes }
                        .thenBy { it.title.lowercase(Locale.US) }
                )

            val refreshSteamBtn = TextView(this).apply {
                text = if (steamLibraryLoading) "Syncing…" else "Refresh"
                typeface = fonts.bodyMedium
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(appearance.accentColor)
                gravity = Gravity.CENTER
                minHeight = 48.dp(this@MainActivity)
                minWidth = 48.dp(this@MainActivity)
                setPadding(12.dp(this@MainActivity), 0, 12.dp(this@MainActivity), 0)
                isClickable = !steamLibraryLoading
                isFocusable = !steamLibraryLoading
                contentDescription = "Refresh Steam library"
                background = SurfaceStyle.ripple(this@MainActivity, Color.TRANSPARENT, pressedColor, borderColor, radiusDp = 10f)
                setOnClickListener { refreshSteamLibraryAsync(showToast = true) }
            }

            val steamBadge = if (steamQuery.isNotEmpty()) {
                "${sortedSteam.size}/${steamAllGames.size}"
            } else {
                steamAllGames.size.toString().padStart(2, '0')
            }

            body.addView(
                CrossworldsComponents.sectionHeader(
                    context = this,
                    fonts = fonts,
                    index = "03",
                    title = getString(R.string.section_steam_library_title),
                    trailingBadge = steamBadge,
                    trailingView = refreshSteamBtn
                )
            )

            if (sortedSteam.isEmpty()) {
                val emptySteamMsg = when {
                    steamLibraryLoading -> "Syncing your Steam library…"
                    steamQuery.isNotEmpty() -> "No Steam games match \"$steamQuery\"."
                    !steamBridgeSnapshot.note.isNullOrBlank() -> steamBridgeSnapshot.note!!
                    else -> "No owned Steam games returned yet. Check your Steam Web API key, SteamID64, and Game Details privacy."
                }
                body.addView(TextView(this).apply {
                    text = emptySteamMsg
                    typeface = fonts.bodyRegular
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setTextColor(inkMuted)
                    background = SurfaceStyle.rounded(this@MainActivity, surfaceColor, borderColor, 1f, radiusDp = 14f)
                    setPadding(14.dp(this@MainActivity), 14.dp(this@MainActivity), 14.dp(this@MainActivity), 14.dp(this@MainActivity))
                })
            } else {
                val visibleSteam = sortedSteam.take(steamVisibleLimit)
                visibleSteam.forEachIndexed { idx, sGame ->
                    val localMatch = steamBridgeSnapshot.localMatches[sGame.appId]
                    body.addView(
                        SteamLibrarySectionBuilder.buildSteamGameCard(
                            context = this,
                            fonts = fonts,
                            game = sGame,
                            isLinkedLocal = localMatch != null,
                            accentColor = appearance.accentColor,
                            executor = ioExecutor,
                            onPlay = {
                                AeternumPortalSteamBridge.launchSteamGame(this, sGame, localMatch)?.let { err ->
                                    Toast.makeText(this, err, Toast.LENGTH_LONG).show()
                                }
                            },
                            onOpenInSteam = {
                                AeternumPortalSteamBridge.openSteamUri(this, sGame.steamDetailsUri)?.let { err ->
                                    Toast.makeText(this, err, Toast.LENGTH_LONG).show()
                                }
                            },
                            onOpenDetails = { openSteamGameDetails(sGame) }
                        ),
                        LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply {
                            if (idx > 0) topMargin = cardGap.dp(this@MainActivity)
                        }
                    )
                }

                if (sortedSteam.size > steamVisibleLimit) {
                    val remaining = sortedSteam.size - steamVisibleLimit
                    body.addView(
                        TextView(this).apply {
                            text = "Show more ($remaining remaining)"
                            typeface = fonts.bodyMedium
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                            setTextColor(appearance.accentColor)
                            gravity = Gravity.CENTER
                            minHeight = 48.dp(this@MainActivity)
                            isClickable = true
                            isFocusable = true
                            background = SurfaceStyle.ripple(this@MainActivity, surfaceRaisedColor, pressedColor, borderColor, radiusDp = 10f)
                            setOnClickListener {
                                steamVisibleLimit += 25
                                buildInterface(animateIn = false)
                            }
                        },
                        LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            48.dp(this@MainActivity)
                        ).apply { topMargin = cardGap.dp(this@MainActivity) }
                    )
                }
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
