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
import com.cyndyr.crossworlds.data.GameDataInspector
import com.cyndyr.crossworlds.data.GameValidationInfo
import com.cyndyr.crossworlds.data.ValidationStatus
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.widget.ImageView
import com.cyndyr.crossworlds.ui.ApiKeyStore
import com.cyndyr.crossworlds.ui.AppearanceMedia
import com.cyndyr.crossworlds.ui.AppearanceStore
import com.cyndyr.crossworlds.ui.BackgroundMode
import com.cyndyr.crossworlds.ui.CrossworldsComponents
import com.cyndyr.crossworlds.ui.CrossworldsHeroBuilder
import com.cyndyr.crossworlds.ui.CwFonts
import com.cyndyr.crossworlds.ui.GameEntry
import com.cyndyr.crossworlds.ui.IconEditorDialog
import com.cyndyr.crossworlds.ui.IconStore
import com.cyndyr.crossworlds.ui.ImportTarget
import com.cyndyr.crossworlds.ui.SettingsDialog
import com.cyndyr.crossworlds.ui.SgdbAssetType
import com.cyndyr.crossworlds.ui.SteamGridDbDialog
import com.cyndyr.crossworlds.ui.dp
import com.cyndyr.crossworlds.ui.dpF
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {

    private val importedGames = mutableListOf<GameEntry>()
    private val validationCache = mutableMapOf<String, GameValidationInfo>()
    private var nativeBridgeLoaded = false
    private var pendingGameTitle = "GameMaker Game"
    private lateinit var fonts: CwFonts
    private lateinit var iconStore: IconStore
    private lateinit var apiKeyStore: ApiKeyStore
    private lateinit var appearanceStore: AppearanceStore
    private lateinit var rootContent: LinearLayout

    private val ioExecutor = Executors.newFixedThreadPool(3)
    private var activeIconEditor: IconEditorDialog? = null
    private var activeSettingsDialog: SettingsDialog? = null
    private var pendingPhotoTargetTag: String = IconStore.KEY_HERO

    private val preferences by lazy {
        getSharedPreferences("crossworlds_library", MODE_PRIVATE)
    }

    private val importTargets = listOf(
        ImportTarget(
            titleRes = R.string.import_undertale_title,
            metaRes = R.string.import_undertale_meta,
            iconRes = R.drawable.ic_game_diamond,
            storageTitle = "Undertale",
            accentLeft = true
        ),
        ImportTarget(
            titleRes = R.string.import_deltarune_title,
            metaRes = R.string.import_deltarune_meta,
            iconRes = R.drawable.ic_game_spade,
            storageTitle = "Deltarune",
            accentLeft = false
        ),
        ImportTarget(
            titleRes = R.string.import_custom_title,
            metaRes = R.string.import_custom_meta,
            iconRes = R.drawable.ic_game_cube,
            storageTitle = "GameMaker Game",
            accentLeft = false
        )
    )

    private val folderPicker =
        registerForActivityResult(
            ActivityResultContracts.OpenDocumentTree()
        ) { uri ->
            uri?.let { selected ->
                importGameFolder(selected, pendingGameTitle)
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

    private external fun nativeRuntimeVersion(): String

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        configureEdgeToEdge()
        fonts = CwFonts(this)
        iconStore = IconStore(this)
        apiKeyStore = ApiKeyStore(this)
        appearanceStore = AppearanceStore(this)

        nativeBridgeLoaded = try {
            System.loadLibrary("crossworlds")
            true
        } catch (_: UnsatisfiedLinkError) {
            false
        }

        loadLibrary()
        buildInterface(animateIn = savedInstanceState == null)
        inspectAllGames()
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
                val parts = entry.split("|", limit = 2)
                if (parts.size == 2) {
                    importedGames.add(GameEntry(parts[0], parts[1]))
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

    private fun inspectGameAsync(game: GameEntry) {
        ioExecutor.execute {
            val info = GameDataInspector.inspectFolder(applicationContext, game.uri)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                validationCache[game.uri] = info
                if (importedGames.any { it.uri == game.uri }) {
                    buildInterface(animateIn = false)
                }
            }
        }
    }

    private fun saveLibrary() {
        val entries = importedGames.map { "${it.title}|${it.uri}" }.toSet()
        preferences.edit().putStringSet("games", entries).apply()
    }

    private fun importGameFolder(uri: Uri, title: String) {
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

            val entry = GameEntry(title, uri.toString())
            importedGames.add(entry)
            saveLibrary()
            buildInterface(animateIn = false)
            inspectGameAsync(entry)

            Toast.makeText(
                this,
                getString(R.string.toast_folder_imported, title),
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

    private fun chooseGame(title: String) {
        pendingGameTitle = title
        folderPicker.launch(null)
    }

    private fun openHeroIconEditor() {
        val editor = IconEditorDialog(
            context = this,
            fonts = fonts,
            subjectTitle = getString(R.string.icon_editor_hero_subtitle),
            initialSpec = iconStore.getHeroIcon(),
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
        val editor = IconEditorDialog(
            context = this,
            fonts = fonts,
            subjectTitle = game.title,
            initialSpec = iconStore.getGameIcon(game.uri, game.title),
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
            onPickBackgroundMedia = {
                bgMediaPicker.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            },
            onManageApiKey = {
                openSteamGridDbForHero(SgdbAssetType.HERO)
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
                    onClick = { chooseGame(target.storageTitle) }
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

        // Section 02: Imported Library
        body.addView(
            CrossworldsComponents.sectionHeader(
                context = this,
                fonts = fonts,
                index = "02",
                title = getString(R.string.section_library_title),
                trailingBadge = importedGames.size.toString().padStart(2, '0')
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
                        validationOk = validation?.status == ValidationStatus.VALID_GAMEMAKER,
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

        addVerticalSpace(body, 26)

        // Section 03: Runtime Bridge Telemetry
        body.addView(
            CrossworldsComponents.sectionHeader(
                context = this,
                fonts = fonts,
                index = "03",
                title = getString(R.string.section_runtime_title)
            )
        )

        val runtimeText = if (nativeBridgeLoaded) {
            try {
                nativeRuntimeVersion()
            } catch (_: UnsatisfiedLinkError) {
                nativeBridgeLoaded = false
                getString(R.string.runtime_bridge_unavailable)
            }
        } else {
            getString(R.string.runtime_bridge_unavailable)
        }

        body.addView(
            CrossworldsComponents.runtimeTelemetryCard(
                context = this,
                fonts = fonts,
                bridgeOnline = nativeBridgeLoaded,
                runtimeText = runtimeText
            )
        )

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
