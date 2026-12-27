package com.cyndyr.crossworlds.runtime

import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import com.cyndyr.crossworlds.data.GameEngine
import com.cyndyr.crossworlds.data.GameProfile
import com.cyndyr.crossworlds.data.GameProfileStore
import com.cyndyr.crossworlds.data.GameStatsStore
import com.cyndyr.crossworlds.data.ProfileOrientation
import com.cyndyr.crossworlds.data.ProfileOsSpoof
import com.cyndyr.crossworlds.data.ProfileRuntimeMode
import com.cyndyr.crossworlds.data.ProfileWidescreen
import com.cyndyr.crossworlds.data.SaveManager
import com.cyndyr.crossworlds.ui.AppearanceStore
import net.perfectdreams.butterscotch.android.ButterscotchRenderController
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors

class GameRuntimeActivity : ComponentActivity() {

    companion object {
        const val EXTRA_GAME_URI = "extra_game_uri"
        const val EXTRA_GAME_TITLE = "extra_game_title"
        const val EXTRA_GAME_BASE_TITLE = "extra_game_base_title"
        const val EXTRA_GAME_ENGINE = "extra_game_engine"
        const val EXTRA_GAME_CHAPTER_NUM = "extra_game_chapter_num"
        const val EXTRA_GAME_CHAPTER_URI = "extra_game_chapter_uri"
        const val EXTRA_SKIP_INITIAL_BACKUP = "extra_skip_initial_backup"

        private const val STATE_SESSION_STARTED_AT = "crossworlds_session_started_at"
        private const val STATE_SESSION_STARTED_ELAPSED = "crossworlds_session_started_elapsed"
        private const val STATE_SESSION_ID = "crossworlds_session_id"

        private val CHAPTER_SUFFIX_REGEX = Regex("""\s*[—-]\s*Chapter\s+\d+\s*$""", RegexOption.IGNORE_CASE)

        internal fun stripChapterSuffix(title: String): String {
            return title.replace(CHAPTER_SUFFIX_REGEX, "").trim().ifBlank { title }
        }

        internal fun buildSwitcherChapterEntries(
            discovered: List<DiscoveredDeltaruneChapter>,
            activeChapterNumber: Int?
        ): List<DiscoveredDeltaruneChapter> {
            val byNum = discovered.associateBy { it.number }.toMutableMap()
            val allNumbers = ((1..5) + byNum.keys + listOfNotNull(activeChapterNumber))
                .filter { it > 0 }
                .distinct()
                .sorted()
            return allNumbers.map { num ->
                byNum[num] ?: DiscoveredDeltaruneChapter(
                    number = num,
                    folderName = "chapter${num}_windows",
                    state = DeltaruneChapterState.MISSING,
                    detailMessage = "Chapter $num was not found in Main Storage/Aeternum/Games/DELTARUNE/ or linked in game details."
                )
            }
        }
    }

    private var renderController: ButterscotchRenderController? = null
    private var stagedResult: StagedGameResult? = null
    private var virtualGamepad: VirtualGamepadView? = null
    private var menuPill: TextView? = null
    private var hudBadge: TextView? = null
    private var editBanner: LinearLayout? = null
    private var rootFrame: FrameLayout? = null
    private lateinit var controllerStore: ControllerStore
    private lateinit var cheatsStore: CheatsStore
    private var gameUri: String = ""
    private var gameTitle: String = "Game"
    private var baseGameTitle: String = "Game"
    private var activeChapterNumber: Int? = null
    private var isSwitchingChapter: Boolean = false
    private var currentEngine: GameEngine = GameEngine.GAMEMAKER
    private var activeGameProfile: GameProfile = GameProfile()
    private var accentColor: Int = Color.parseColor("#A78BFA")
    private var hasPhysicalGamepad = false
    private var isPausedByMenu = false

    // Wall-clock start is retained for the history display.
    // Duration calculations use elapsedRealtime so clock changes cannot inflate playtime.
    private var sessionStartedAtMs: Long = 0L
    private var sessionStartedElapsedRealtimeMs: Long = 0L
    private var sessionId: String = ""

    private var lastFps: Int = 0
    private var lastFrameCount: Long = 0L
    private var cameraPanX: Float = 0f
    private var cameraPanY: Float = 0f
    private var surfaceWidth: Int = 0
    private var surfaceHeight: Int = 0
    private val stagingExecutor = Executors.newSingleThreadExecutor()

    private val statsHandler = Handler(Looper.getMainLooper())
    private var statsCheckpointActive = false

    private val statsCheckpointRunnable = object : Runnable {
        override fun run() {
            if (!statsCheckpointActive || isFinishing || isDestroyed) return
            checkpointSessionStats()
            if (statsCheckpointActive && !isFinishing && !isDestroyed) {
                statsHandler.postDelayed(this, 60_000L)
            }
        }
    }

    private var clockReceiverRegistered = false

    private val clockChangeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action in CLOCK_CHANGE_ACTIONS) {
                updateHudText()
            }
        }
    }

    private val CLOCK_CHANGE_ACTIONS = setOf(
        Intent.ACTION_TIME_TICK,
        Intent.ACTION_TIME_CHANGED,
        Intent.ACTION_TIMEZONE_CHANGED,
        Intent.ACTION_DATE_CHANGED
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        sessionStartedAtMs = savedInstanceState?.getLong(STATE_SESSION_STARTED_AT) ?: 0L
        sessionStartedElapsedRealtimeMs =
            savedInstanceState?.getLong(STATE_SESSION_STARTED_ELAPSED) ?: 0L
        sessionId = savedInstanceState?.getString(STATE_SESSION_ID).orEmpty()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (isSwitchingChapter) {
                    Toast.makeText(
                        this@GameRuntimeActivity,
                        "Saving and switching chapters…",
                        Toast.LENGTH_SHORT
                    ).show()
                } else if (virtualGamepad?.editMode == true) {
                    virtualGamepad?.editMode = false
                    editBanner?.visibility = View.GONE
                    applyGamepadVisibility()
                } else {
                    finish()
                }
            }
        })

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemUI()

        gameUri = intent.getStringExtra(EXTRA_GAME_URI).orEmpty()
        gameTitle = intent.getStringExtra(EXTRA_GAME_TITLE) ?: "Game"
        baseGameTitle = intent.getStringExtra(EXTRA_GAME_BASE_TITLE)?.takeIf { it.isNotBlank() }
            ?: stripChapterSuffix(gameTitle)
        val engineKey = intent.getStringExtra(EXTRA_GAME_ENGINE) ?: GameEngine.GAMEMAKER.storageKey
        val engine = GameEngine.fromStorageKey(engineKey)
        val targetChapter = intent.getIntExtra(EXTRA_GAME_CHAPTER_NUM, -1).takeIf {
    it > 0 && (
        GameRuntimeStaging.isDeltaruneTitle(baseGameTitle) ||
        GameRuntimeStaging.isDeltaruneTitle(gameTitle)
    )
        }
        activeChapterNumber = targetChapter
        val customChapterUri = intent.getStringExtra(EXTRA_GAME_CHAPTER_URI)?.takeIf { it.isNotBlank() }
        currentEngine = engine

        if (gameUri.isBlank()) {
            finish()
            return
        }

        controllerStore = ControllerStore(this)
        cheatsStore = CheatsStore(this)
        accentColor = AppearanceStore(this).load().accentColor
        activeGameProfile = GameProfileStore.load(this, gameUri)
        applyOrientation(activeGameProfile.orientation)

        showStagingProgressView("Preparing $gameTitle…")

        if (activeGameProfile.runtimeMode == ProfileRuntimeMode.INSPECTOR_ONLY
        ) {
            stagingExecutor.execute {
                val adapter = EngineRegistry.forEngine(engine)
                val info = adapter.validate(applicationContext, gameUri)
                val report = adapter.compatibilityReport(info)
                val diagnostics = adapter.diagnosticsSummary(applicationContext)
                val saveDir = GameRuntimeStaging.saveDirForGame(applicationContext, gameUri)
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    showUnsupportedRuntimeInspector(engine, info, report, diagnostics, saveDir.absolutePath)
                }
            }
            return
        }

        ButterscotchRuntimeStatus.recordLaunchStart(gameTitle)

        val skipInitialBackup = intent.getBooleanExtra(EXTRA_SKIP_INITIAL_BACKUP, false)

        // Stage files off the main UI thread so large game folders never block the UI.
        stagingExecutor.execute {
            if (activeGameProfile.autoBackupBeforeLaunch && !skipInitialBackup) {
                SaveManager.createBackup(
                    applicationContext,
                    gameUri,
                    gameTitle,
                    reason = "pre-launch",
                    isManual = false
                )
            }

            var lastUpdateMs = 0L
            var effectiveChapterUri = customChapterUri
            var effectiveChapterDocId: String? = null
            if (effectiveChapterUri == null && targetChapter != null) {
                val inGameRoot = GameRuntimeStaging.discoverDeltaruneChapter(
                    context = applicationContext,
                    gameUriString = gameUri,
                    chapterNumber = targetChapter,
                    includeStorageFallback = false
                )
                if (inGameRoot == null || inGameRoot.state == DeltaruneChapterState.MISSING) {
                    val resolved = com.cyndyr.crossworlds.data.CrossworldsStorage
                        .resolveDeltaruneChapterTreeAndDocId(applicationContext, targetChapter)
                    if (resolved != null) {
                        effectiveChapterUri = resolved.first.toString()
                        effectiveChapterDocId = resolved.second
                    }
                }
            }

            val staged = GameRuntimeStaging.stageGameFiles(
                context = applicationContext,
                treeUriString = gameUri,
                engine = engine,
                targetChapterNumber = targetChapter,
                chapterTreeUriString = effectiveChapterUri,
                chapterDocId = effectiveChapterDocId
            ) { label, copied, skipped ->
                val now = System.currentTimeMillis()
                if (now - lastUpdateMs > 120L) {
                    lastUpdateMs = now
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) {
                            updateStagingStatus("Staging: $label ($copied copied, $skipped cached)")
                        }
                    }
                }
            }

            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (staged == null) {
                    val errMsg = when {
                        targetChapter != null && effectiveChapterUri != null ->
                            "No valid GameMaker data file was found in the selected folder for Chapter $targetChapter.\nTap the folder button next to Chapter $targetChapter to pick a different folder."
                        targetChapter != null ->
                            "Chapter $targetChapter was not found in Main Storage/Aeternum/Games/DELTARUNE/ or the imported folder.\nUse Select Folder on Chapter $targetChapter to choose its folder directly."
                        else ->
                            "Failed to stage game files for $gameTitle.\nCheck that the folder contains valid GameMaker data files."
                    }
                    ButterscotchRuntimeStatus.recordError(errMsg)
                    showRuntimeMessage(errMsg)
                    return@runOnUiThread
                }
                stagedResult = staged
                startGameView(staged)
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putLong(STATE_SESSION_STARTED_AT, sessionStartedAtMs)
        outState.putLong(STATE_SESSION_STARTED_ELAPSED, sessionStartedElapsedRealtimeMs)
        outState.putString(STATE_SESSION_ID, sessionId)
        super.onSaveInstanceState(outState)
    }

    private var stagingStatusText: TextView? = null

    private fun showStagingProgressView(initialLabel: String) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.rgb(14, 16, 21))
            setPadding(dp(28), dp(28), dp(28), dp(28))
        }
        box.addView(ProgressBar(this))
        val status = TextView(this).apply {
            text = initialLabel
            setTextColor(Color.rgb(242, 244, 248))
            textSize = 15f
            gravity = Gravity.CENTER
            setPadding(0, dp(16), 0, 0)
        }
        stagingStatusText = status
        box.addView(status)
        setContentView(box)
    }

    private fun updateStagingStatus(text: String) {
        stagingStatusText?.text = text
    }

    private fun showUnsupportedRuntimeInspector(
        engine: GameEngine,
        info: com.cyndyr.crossworlds.data.GameValidationInfo,
        report: EngineCompatibilityReport,
        diagnostics: String,
        saveDirPath: String
    ) {
        val scroll = android.widget.ScrollView(this).apply {
            setBackgroundColor(Color.rgb(14, 16, 21))
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(36), dp(24), dp(28))
        }

        val badge = TextView(this).apply {
            text = "GAMEMAKER BUILD INSPECTOR"
            setTextColor(accentColor)
            textSize = 11f
            letterSpacing = 0.08f
            setPadding(0, 0, 0, dp(6))
        }
        box.addView(badge)

        box.addView(TextView(this).apply {
            text = info.detectedTitle ?: gameTitle
            setTextColor(Color.rgb(242, 244, 248))
            textSize = 22f
            setPadding(0, 0, 0, dp(6))
        })

        box.addView(TextView(this).apply {
            text = info.summary
            setTextColor(Color.rgb(176, 184, 200))
            textSize = 13.5f
            setPadding(0, 0, 0, dp(16))
        })

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.rgb(22, 25, 33))
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), Color.rgb(44, 50, 64))
            }
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        fun addRow(label: String, value: String) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(4), 0, dp(4))
            }
            row.addView(TextView(this).apply {
                text = label
                setTextColor(Color.rgb(138, 146, 164))
                textSize = 12.5f
            }, LinearLayout.LayoutParams(dp(116), LinearLayout.LayoutParams.WRAP_CONTENT))
            row.addView(TextView(this).apply {
                text = value
                setTextColor(Color.rgb(232, 236, 244))
                textSize = 12.5f
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            card.addView(row)
        }

        addRow("Status", info.status.name.replace('_', ' '))
        info.developer?.let { addRow("Developer", it) }
        info.dataFileName?.let { addRow("Primary file", it) }
        info.engineVersion?.let { addRow("Engine version", it) }
        info.scriptingBackend?.let { addRow("Scripting", it) }
        if (info.hasStreamingAssets) addRow("StreamingAssets", "Present")
        addRow("Confidence", info.confidence.label)
        addRow("Diagnostics", diagnostics)
        if (report.missingItems.isNotEmpty()) {
            addRow("Missing", report.missingItems.joinToString("\n• ", prefix = "• "))
        }
        addRow("Recommended", report.recommendedConfig)
        addRow("Durable saves", saveDirPath)
        box.addView(card)

        val notice = TextView(this).apply {
            text = getString(com.cyndyr.crossworlds.R.string.detail_launch_gm_unavailable)
            setTextColor(Color.rgb(206, 212, 224))
            textSize = 13f
            setLineSpacing(dp(3).toFloat(), 1.15f)
            background = GradientDrawable().apply {
                setColor(Color.argb(38, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)))
                cornerRadius = dp(12).toFloat()
                setStroke(dp(1), accentColor)
            }
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        box.addView(notice, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(16)
        })

        val backupBtn = TextView(this).apply {
            text = "Back Up Saves Now"
            setTextColor(accentColor)
            textSize = 13.5f
            gravity = Gravity.CENTER
            minHeight = dp(48)
            isClickable = true
            isFocusable = true
            background = GradientDrawable().apply {
                setColor(Color.rgb(22, 25, 33))
                cornerRadius = dp(12).toFloat()
                setStroke(dp(1), accentColor)
            }
            setOnClickListener {
                stagingExecutor.execute {
                    val res = SaveManager.createBackup(
                        applicationContext,
                        gameUri,
                        gameTitle,
                        reason = "inspector",
                        isManual = true
                    )
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        val msg = when (res) {
                            is com.cyndyr.crossworlds.data.SaveResult.Ok -> "Save backup created."
                            is com.cyndyr.crossworlds.data.SaveResult.Err -> res.message
                        }
                        Toast.makeText(this@GameRuntimeActivity, msg, Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
        box.addView(backupBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(48)
        ).apply {
            topMargin = dp(14)
        })

        val backBtn = TextView(this).apply {
            text = "Back to Library"
            setTextColor(com.cyndyr.crossworlds.ui.CrossworldsComponents.contrastTextOn(accentColor))
            textSize = 14f
            gravity = Gravity.CENTER
            minHeight = dp(48)
            isClickable = true
            isFocusable = true
            background = GradientDrawable().apply {
                setColor(accentColor)
                cornerRadius = dp(12).toFloat()
            }
            setOnClickListener { finish() }
        }
        box.addView(backBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(48)
        ).apply {
            topMargin = dp(10)
        })

        scroll.addView(box)
        setContentView(scroll)
    }

    private fun resolveTargetOsType(dataPath: String, mode: ProfileOsSpoof): Int = when (mode) {
        ProfileOsSpoof.WINDOWS -> ButterscotchRenderController.OS_WINDOWS
        ProfileOsSpoof.ANDROID -> ButterscotchRenderController.OS_ANDROID
        ProfileOsSpoof.LINUX -> ButterscotchRenderController.OS_LINUX
        ProfileOsSpoof.AUTO -> {
            val lower = dataPath.lowercase()
            when {
                lower.endsWith(".droid") -> ButterscotchRenderController.OS_ANDROID
                lower.endsWith(".unx") -> ButterscotchRenderController.OS_LINUX
                else -> ButterscotchRenderController.OS_WINDOWS
            }
        }
    }

    private fun startGameView(staged: StagedGameResult) {
        val targetOs = resolveTargetOsType(staged.primaryDataPath, activeGameProfile.reportedOsMode)
        val initialVol = activeGameProfile.audioVolumePercent.coerceIn(0, 100) / 100f
        val controller = ButterscotchRenderController(
            dataWinPath = staged.primaryDataPath,
            savesPath = staged.durableSaveDir.absolutePath,
            gameTitle = gameTitle,
            osType = targetOs,
            initialVolume = initialVol,
            initialMuted = activeGameProfile.muteOnLaunch,
            onRuntimeError = { message ->
                if (!isFinishing && !isDestroyed) {
                    handleFatalRuntimeError(message)
                }
            }
        )
        renderController = controller
        GameRuntimeInput.attach(controller)

        // Reuse the same session identity after Activity recreation.
        if (sessionStartedAtMs <= 0L || sessionStartedElapsedRealtimeMs <= 0L || sessionId.isBlank()) {
            sessionStartedAtMs = System.currentTimeMillis()
            sessionStartedElapsedRealtimeMs = SystemClock.elapsedRealtime()
            sessionId = UUID.randomUUID().toString()
        }
        startStatsCheckpoints()

        controller.gameSpeedMultiplier = cheatsStore.getGameSpeed()
        controller.applyFreeCamera(0f, 0f, cheatsStore.getCameraZoom())
        val (initW, initH) = currentSurfaceDimensions()
        controller.applyWidescreen(
            CheatsStore.resolveAspectRatio(effectiveWidescreenMode(), initW, initH)
        )

        val surfaceView = GameRuntimeSurfaceView(
            context = this,
            onSurfaceReady = { surface -> controller.surfaceAvailable(surface) },
            onSurfaceChanged = { surface, width, height ->
                surfaceWidth = width
                surfaceHeight = height
                controller.surfaceSizeChanged(surface, width, height)
                controller.applyWidescreen(
                    CheatsStore.resolveAspectRatio(effectiveWidescreenMode(), width, height)
                )
            },
            onSurfaceDestroyed = {
                if (!isSwitchingChapter && renderController === controller) {
                    controller.surfaceDestroyed()
                }
            }
        )

        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        rootFrame = root

        root.addView(
            surfaceView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        val activeProfile = activeGameProfile.controllerProfileId
            .takeIf { it.isNotBlank() }
            ?.let { id -> controllerStore.getAllProfiles().firstOrNull { it.id == id } }
            ?: controllerStore.getActiveProfile(gameUri)
        val gamepadView = VirtualGamepadView(
            context = this,
            accentColor = accentColor,
            onKeyDown = { code -> renderController?.keyDown(code) },
            onKeyUp = { code -> renderController?.keyUp(code) },
            onLayoutEdited = { updated ->
                val savedId = "custom_${gameUri.hashCode()}"
                controllerStore.saveCustomProfile(
                    updated.copy(id = savedId, name = "$gameTitle Custom")
                )
                persistActiveControllerProfileId(savedId)
            }
        ).apply {
            profile = activeProfile
            turboRateHz = controllerStore.getGlobalTurboRateHz()
        }
        virtualGamepad = gamepadView
        root.addView(
            gamepadView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        val pill = TextView(this).apply {
            text = "≡"
            textSize = 20f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(accentColor)
            gravity = Gravity.CENTER
            alpha = 0.80f
            contentDescription = "Open game controls menu"
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.argb(180, 18, 22, 32))
                setStroke(dp(1), accentColor)
            }
            setOnClickListener { showRuntimeQuickMenu() }
        }
        menuPill = pill
        root.addView(
            pill,
            FrameLayout.LayoutParams(dp(48), dp(48), Gravity.TOP or Gravity.END).apply {
                setMargins(0, dp(14), dp(14), 0)
            }
        )

        // Keep the HUD as a separate, non-interactive overlay above the native surface.
        val hud = TextView(this).apply {
            text = ""
            typeface = Typeface.MONOSPACE
            textSize = 11f
            setTextColor(Color.WHITE)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(Color.argb(175, 14, 16, 21))
                setStroke(dp(1), accentColor)
            }
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            visibility = if (effectiveShowHud()) View.VISIBLE else View.GONE
        }
        hudBadge = hud
        root.addView(
            hud,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.START
            ).apply {
                setMargins(dp(14), dp(14), 0, 0)
            }
        )

        controller.onHudUpdate = { fps, fc ->
            lastFps = fps
            lastFrameCount = fc
        }

        val banner = buildEditBanner()
        editBanner = banner
        banner.visibility = View.GONE
        root.addView(
            banner,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL
            ).apply { topMargin = dp(14) }
        )

        setContentView(root)
        updateHudText()

        GameRuntimeInput.registerDeviceListener(this) { connected, _ ->
            runOnUiThread {
                hasPhysicalGamepad = connected
                applyGamepadVisibility()
            }
        }
        applyGamepadVisibility()
    }

    private fun applyGamepadVisibility() {
        val forceHidden = controllerStore.isForceHideTouch() || !activeGameProfile.touchControlsVisible
        val autoHide = controllerStore.isAutoHideOnPhysical()
        val shouldHide = forceHidden || (autoHide && hasPhysicalGamepad && virtualGamepad?.editMode != true)
        virtualGamepad?.visibility = if (shouldHide) View.GONE else View.VISIBLE
    }

    private fun applyOrientation(orientation: ProfileOrientation) {
        requestedOrientation = when (orientation) {
            ProfileOrientation.AUTO -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            ProfileOrientation.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            ProfileOrientation.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val dm = resources.displayMetrics
        val newW = dm.widthPixels
        val newH = dm.heightPixels
        surfaceWidth = newW
        surfaceHeight = newH
        renderController?.let { ctrl ->
            ctrl.surfaceSizeChanged(null, newW, newH)
            ctrl.applyWidescreen(
                CheatsStore.resolveAspectRatio(effectiveWidescreenMode(), newW, newH)
            )
        }
        virtualGamepad?.postInvalidate()
    }

    private fun currentSurfaceDimensions(): Pair<Int, Int> {
        if (surfaceWidth > 0 && surfaceHeight > 0) return surfaceWidth to surfaceHeight
        val dm = resources.displayMetrics
        return dm.widthPixels to dm.heightPixels
    }

    private fun WidescreenMode.toProfileOverride(): ProfileWidescreen = when (this) {
        WidescreenMode.OFF -> ProfileWidescreen.OFF
        WidescreenMode.RATIO_16_9 -> ProfileWidescreen.RATIO_16_9
        WidescreenMode.MATCH_SCREEN -> ProfileWidescreen.MATCH_SCREEN
    }

    private fun persistActiveControllerProfileId(profileId: String) {
        controllerStore.assignProfileToGame(gameUri, profileId)
        if (activeGameProfile.controllerProfileId != profileId) {
            activeGameProfile = activeGameProfile.copy(controllerProfileId = profileId)
            GameProfileStore.save(this, gameUri, activeGameProfile)
        }
    }

    private fun effectiveWidescreenMode(): WidescreenMode = when (activeGameProfile.widescreenOverride) {
        ProfileWidescreen.GLOBAL -> cheatsStore.getWidescreenMode()
        ProfileWidescreen.OFF -> WidescreenMode.OFF
        ProfileWidescreen.RATIO_16_9 -> WidescreenMode.RATIO_16_9
        ProfileWidescreen.MATCH_SCREEN -> WidescreenMode.MATCH_SCREEN
    }

    private fun effectiveShowHud(): Boolean = when (activeGameProfile.fpsHudOverride) {
        1 -> true
        0 -> false
        else -> cheatsStore.isShowHud()
    }

    private fun buildEditBanner(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = GradientDrawable().apply {
            cornerRadius = dp(20).toFloat()
            setColor(Color.argb(225, 22, 25, 33))
            setStroke(dp(1), accentColor)
        }
        setPadding(dp(14), dp(4), dp(8), dp(4))
        addView(TextView(this@GameRuntimeActivity).apply {
            text = "Drag or tap button"
            setTextColor(Color.WHITE)
            textSize = 12f
            setPadding(0, 0, dp(8), 0)
        })
        addView(TextView(this@GameRuntimeActivity).apply {
            text = "Tune"
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            textSize = 13f
            minHeight = dp(48)
            gravity = Gravity.CENTER
            setPadding(dp(10), 0, dp(10), 0)
            setOnClickListener { showElementTuneDialog() }
        })
        addView(TextView(this@GameRuntimeActivity).apply {
            text = "Done"
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(accentColor)
            textSize = 13f
            minHeight = dp(48)
            gravity = Gravity.CENTER
            setPadding(dp(12), 0, dp(12), 0)
            setOnClickListener {
                virtualGamepad?.let { vg ->
                    vg.editMode = false
                    val savedId = "custom_${gameUri.hashCode()}"
                    controllerStore.saveCustomProfile(
                        vg.profile.copy(id = savedId, name = "$gameTitle Custom")
                    )
                    persistActiveControllerProfileId(savedId)
                }
                editBanner?.visibility = View.GONE
                applyGamepadVisibility()
                Toast.makeText(this@GameRuntimeActivity, "Layout saved.", Toast.LENGTH_SHORT).show()
            }
        })
    }

    private fun showElementTuneDialog() {
        val vg = virtualGamepad ?: return
        val selectedId = vg.selectedElementId
        val element = vg.profile.elements.firstOrNull { it.id == selectedId }
        if (element == null) {
            Toast.makeText(this, "Tap a button first to select it.", Toast.LENGTH_SHORT).show()
            return
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(6))
        }

        val scaleLabel = TextView(this).apply {
            text = "Size: ${String.format(Locale.US, "%.2f×", element.scale)}"
            textSize = 14f
        }
        val scaleSeek = SeekBar(this).apply {
            max = 130
            progress = ((element.scale - 0.55f) * 100f).toInt().coerceIn(0, 130)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    scaleLabel.text = "Size: ${String.format(Locale.US, "%.2f×", 0.55f + progress / 100f)}"
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        container.addView(scaleLabel)
        container.addView(scaleSeek)

        val opacityLabel = TextView(this).apply {
            text = "Opacity: ${(element.opacity * 100).toInt()}%"
            textSize = 14f
            setPadding(0, dp(10), 0, 0)
        }
        val opacitySeek = SeekBar(this).apply {
            max = 85
            progress = ((element.opacity * 100).toInt() - 15).coerceIn(0, 85)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    opacityLabel.text = "Opacity: ${progress + 15}%"
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        container.addView(opacityLabel)
        container.addView(opacitySeek)

        val rotLabel = TextView(this).apply {
            text = "Rotation: ${element.rotationDeg.toInt()}°"
            textSize = 14f
            setPadding(0, dp(10), 0, 0)
        }
        val rotSeek = SeekBar(this).apply {
            max = 360
            progress = element.rotationDeg.toInt().coerceIn(0, 360)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    rotLabel.text = "Rotation: $progress°"
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        container.addView(rotLabel)
        container.addView(rotSeek)
                val colorOptions = listOf(
            "Default (Theme/Global Accent)" to null,
            "Cyan (#00E5FF)" to "#00E5FF",
            "Green (#00E676)" to "#00E676",
            "Pink (#FF4081)" to "#FF4081",
            "Amber (#FFAB00)" to "#FFAB00",
            "Purple (#7C4DFF)" to "#7C4DFF",
            "Red (#FF5252)" to "#FF5252"
        )
        var chosenColorHex = element.colorHex
        val colorBtn = TextView(this).apply {
            val currName = colorOptions.firstOrNull { it.second == chosenColorHex }?.first ?: "Custom"
            text = "Color: $currName (tap to change)"
            textSize = 14f
            minHeight = dp(48)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, 0)
            setOnClickListener {
                AlertDialog.Builder(this@GameRuntimeActivity)
                    .setTitle("Select Element Color")
                    .setItems(colorOptions.map { it.first }.toTypedArray()) { _, idx ->
                        chosenColorHex = colorOptions[idx].second
                        text = "Color: ${colorOptions[idx].first} (tap to change)"
                    }
                    .show()
            }
        }
        container.addView(colorBtn)

        var chosenKeyCode = element.keyCode
        var chosenLabel = element.label
        var turboEligible = element.turboEligible

        if (element.kind == VirtualControlKind.BUTTON) {
            val remapBtn = TextView(this).apply {
                val keyName = ControllerPresets.remappableKeys.firstOrNull { it.second == chosenKeyCode }?.first
                    ?: "Key $chosenKeyCode"
                text = "Key mapping: $keyName (tap to change)"
                textSize = 14f
                minHeight = dp(48)
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(8), 0, 0)
                setOnClickListener {
                    val options = ControllerPresets.remappableKeys
                    AlertDialog.Builder(this@GameRuntimeActivity)
                        .setTitle("Remap Button")
                        .setItems(options.map { it.first }.toTypedArray()) { _, idx ->
                            val (label, code) = options[idx]
                            chosenKeyCode = code
                            chosenLabel = label.substringBefore(" ").take(4).uppercase()
                            text = "Key mapping: $label (tap to change)"
                        }
                        .show()
                }
            }
            container.addView(remapBtn)

            val turboToggle = TextView(this).apply {
                text = if (turboEligible) "Turbo eligible: ON (tap to toggle)" else "Turbo eligible: OFF (tap to toggle)"
                textSize = 14f
                minHeight = dp(48)
                gravity = Gravity.CENTER_VERTICAL
                setOnClickListener {
                    turboEligible = !turboEligible
                    text = if (turboEligible) "Turbo eligible: ON (tap to toggle)" else "Turbo eligible: OFF (tap to toggle)"
                }
            }
            container.addView(turboToggle)
        }

        AlertDialog.Builder(this)
            .setTitle("Tune: ${element.label}")
            .setView(container)
            .setPositiveButton("Apply") { _, _ ->
                val updatedEl = element.copy(
                    scale = (0.55f + scaleSeek.progress / 100f).coerceIn(0.55f, 1.85f),
                    opacity = ((opacitySeek.progress + 15) / 100f).coerceIn(0.15f, 1.0f),
                    rotationDeg = rotSeek.progress.toFloat().coerceIn(0f, 360f),
                    colorHex = chosenColorHex,
                    keyCode = chosenKeyCode,
                    label = chosenLabel,
                    turboEligible = turboEligible
                )
                val updatedList = vg.profile.elements.map { if (it.id == element.id) updatedEl else it }
                vg.profile = vg.profile.copy(elements = updatedList)
                val savedId = "custom_${gameUri.hashCode()}"
                controllerStore.saveCustomProfile(vg.profile.copy(id = savedId, name = "$gameTitle Custom"))
                persistActiveControllerProfileId(savedId)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showRuntimeQuickMenu() {
        val vg = virtualGamepad ?: return
        val actions = mutableListOf<Pair<String, () -> Unit>>()
        actions.add(
            (if (isPausedByMenu) "Resume Game" else "Pause Game") to {
                isPausedByMenu = !isPausedByMenu
                if (isPausedByMenu) renderController?.pause() else renderController?.resume()
            }
        )
        if (cheatsStore.isCheatsEnabled()) {
            actions.add("Cheats…" to { showCheatsMenu() })
        }
        actions.add("Edit Button Layout (Drag)" to {
            vg.visibility = View.VISIBLE
            vg.editMode = true
            editBanner?.visibility = View.VISIBLE
        })
        actions.add("Choose Controller Preset" to { showPresetPicker() })
        actions.add("Turbo Speed (${vg.turboRateHz} Hz)" to { showTurboSpeedDialog() })

        val touchHidden = controllerStore.isForceHideTouch() || !activeGameProfile.touchControlsVisible
        actions.add(
            (if (touchHidden) "Show Touch Controls" else "Hide Touch Controls") to {
                if (touchHidden) {
                    if (!activeGameProfile.touchControlsVisible) {
                        activeGameProfile = activeGameProfile.copy(touchControlsVisible = true)
                        GameProfileStore.save(this, gameUri, activeGameProfile)
                    }
                    controllerStore.setForceHideTouch(false)
                } else {
                    controllerStore.setForceHideTouch(true)
                }
                applyGamepadVisibility()
            }
        )
        actions.add(
            (if (controllerStore.isAutoHideOnPhysical()) "Auto-hide on Gamepad: ON" else "Auto-hide on Gamepad: OFF") to {
                controllerStore.setAutoHideOnPhysical(!controllerStore.isAutoHideOnPhysical())
                applyGamepadVisibility()
            }
        )

        val muted = renderController?.isAudioMuted() == true
        actions.add(
            (if (muted) "Audio: Muted (Tap to Unmute)" else "Audio: Active (Tap to Mute)") to {
                renderController?.setAudioMuted(!muted)
                Toast.makeText(this, if (!muted) "Audio muted." else "Audio resumed.", Toast.LENGTH_SHORT).show()
            }
        )
        actions.add("Game Volume (${activeGameProfile.audioVolumePercent}%)" to { showVolumeDialog() })
        actions.add("Display Settings (Aspect / Orientation / HUD)" to { showQuickDisplayDialog() })
        actions.add("Runtime & Performance Info" to { showRuntimeInfoDialog() })
        actions.add("Back Up Saves Now" to {
            stagingExecutor.execute {
                val res = SaveManager.createBackup(
                    applicationContext,
                    gameUri,
                    gameTitle,
                    reason = "manual",
                    isManual = true
                )
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    val msg = when (res) {
                        is com.cyndyr.crossworlds.data.SaveResult.Ok -> "Save backup created."
                        is com.cyndyr.crossworlds.data.SaveResult.Err -> res.message
                    }
                    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                }
            }
        })
        actions.add("Save Backup & Return to Library" to {
            Toast.makeText(this, "Backing up saves and exiting…", Toast.LENGTH_SHORT).show()
            finish()
        })

        AlertDialog.Builder(this)
            .setTitle(gameTitle)
            .setItems(actions.map { it.first }.toTypedArray()) { _, which ->
                actions[which].second.invoke()
            }
            .show()
    }

    private fun isDeltaruneGame(): Boolean {
    return GameRuntimeStaging.isDeltaruneTitle(baseGameTitle) ||
        GameRuntimeStaging.isDeltaruneTitle(gameTitle)
    }

    private fun showChapterSwitcherDialog() {
        if (isSwitchingChapter || isFinishing || isDestroyed) return
        Toast.makeText(this, "Scanning Deltarune chapters…", Toast.LENGTH_SHORT).show()
        val uriSnapshot = gameUri
        val customChapterUris = activeGameProfile.chapterFolderUris
        stagingExecutor.execute {
            val discovered = GameRuntimeStaging.discoverDeltaruneChapters(
                context = applicationContext,
                gameUriString = uriSnapshot,
                customChapterUris = customChapterUris,
                includeStorageFallback = true
            )
            val entries = buildSwitcherChapterEntries(discovered, activeChapterNumber)
            runOnUiThread {
                if (isSwitchingChapter || isFinishing || isDestroyed) return@runOnUiThread
                val labels = mutableListOf<String>()
                val actions = mutableListOf<() -> Unit>()

                val mainGameStatus = if (activeChapterNumber == null) "Current" else "Ready"
                labels.add("Main Game / Root (data.win) — $mainGameStatus")
                actions.add {
                    if (activeChapterNumber == null) {
                        Toast.makeText(this, "Already playing Main Game (data.win).", Toast.LENGTH_SHORT).show()
                    } else {
                        switchToChapter(null)
                    }
                }

                entries.forEach { ch ->
                    val status = when {
                        ch.number == activeChapterNumber -> "Current"
                        else -> ch.state.statusLabel
                    }
                    labels.add("Chapter ${ch.number} — $status")
                    actions.add {
                        when {
                            ch.number == activeChapterNumber -> {
                                Toast.makeText(this, "Already playing Chapter ${ch.number}.", Toast.LENGTH_SHORT).show()
                            }
                            !ch.isReady -> {
                                Toast.makeText(
                                    this,
                                    ch.detailMessage,
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                            else -> switchToChapter(ch.number)
                        }
                    }
                }

                AlertDialog.Builder(this)
                    .setTitle("Switch Deltarune Chapter")
                    .setItems(labels.toTypedArray()) { _, which ->
                        actions[which].invoke()
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
        }
    }

    private fun switchToChapter(targetChapter: Int?) {
        if (isSwitchingChapter || isFinishing || isDestroyed) return
        isSwitchingChapter = true
        isPausedByMenu = false

        hudUpdatesActive = false
        hudHandler.removeCallbacks(hudRunnable)
        unregisterClockReceiver()
        stopStatsCheckpoints()
        checkpointSessionStats()

        virtualGamepad?.releaseAllInputs()
        GameRuntimeInput.detach()
        val controllerToShutdown = renderController
        renderController = null

        val loadingLabel = if (targetChapter != null) "Saving and switching to Chapter $targetChapter…" else "Saving and switching to Main Game (data.win)…"
        showStagingProgressView(loadingLabel)
        controllerToShutdown?.shutdown()

        val uriSnapshot = gameUri
        val titleSnapshot = gameTitle
        val baseTitleSnapshot = baseGameTitle
        val engineKeySnapshot = currentEngine.storageKey
        val customChapterUri = targetChapter?.let { activeGameProfile.chapterFolderUris[it]?.takeIf { uri -> uri.isNotBlank() } }

        stagingExecutor.execute {
            var backupError: String? = null
            if (uriSnapshot.isNotBlank()) {
                val backupRes = SaveManager.createBackup(
                    applicationContext,
                    uriSnapshot,
                    titleSnapshot,
                    reason = "pre-chapter-switch",
                    isManual = false
                )
                if (backupRes is com.cyndyr.crossworlds.data.SaveResult.Err) {
                    backupError = backupRes.message
                }
                if (com.cyndyr.crossworlds.data.AchievementsStore.isAutosaveEnabled(applicationContext)) {
                    com.cyndyr.crossworlds.data.AchievementsStore.createBackupSnapshot(
                        applicationContext,
                        uriSnapshot,
                        titleSnapshot
                    )
                }
            }
            runOnUiThread {
                if (isDestroyed || isFinishing) return@runOnUiThread
                if (backupError != null) {
                    Toast.makeText(
                        this@GameRuntimeActivity,
                        "Chapter backup warning: $backupError",
                        Toast.LENGTH_LONG
                    ).show()
                }
                val nextTitle = if (targetChapter != null) "$baseTitleSnapshot — Chapter $targetChapter" else baseTitleSnapshot
                val nextIntent = Intent(this@GameRuntimeActivity, GameRuntimeActivity::class.java).apply {
                    putExtra(EXTRA_GAME_URI, uriSnapshot)
                    putExtra(EXTRA_GAME_TITLE, nextTitle)
                    putExtra(EXTRA_GAME_BASE_TITLE, baseTitleSnapshot)
                    putExtra(EXTRA_GAME_ENGINE, engineKeySnapshot)
                    if (targetChapter != null) {
                        putExtra(EXTRA_GAME_CHAPTER_NUM, targetChapter)
                    }
                    putExtra(EXTRA_SKIP_INITIAL_BACKUP, true)
                    if (customChapterUri != null) {
                        putExtra(EXTRA_GAME_CHAPTER_URI, customChapterUri)
                    }
                }
                startActivity(nextIntent)
                finish()
            }
        }
    }

    private fun showQuickDisplayDialog() {
        val items = arrayOf(
            "Widescreen (${effectiveWidescreenMode().label})",
            "Orientation (${activeGameProfile.orientation.label})",
            "Performance HUD (${if (effectiveShowHud()) "ON" else "OFF"})"
        )
        AlertDialog.Builder(this)
            .setTitle("Display Settings")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> showWidescreenDialog()
                    1 -> {
                        val all = ProfileOrientation.entries
                        val next = all[(all.indexOf(activeGameProfile.orientation) + 1) % all.size]
                        activeGameProfile = activeGameProfile.copy(orientation = next)
                        GameProfileStore.save(this, gameUri, activeGameProfile)
                        applyOrientation(next)
                        Toast.makeText(this, "Orientation: ${next.label}", Toast.LENGTH_SHORT).show()
                    }
                    2 -> showHudConfigDialog()
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showHudConfigDialog() {
        val labels = arrayOf(
            "Show HUD overlay: ${if (effectiveShowHud()) "ON" else "OFF"}",
            "Show FPS: ${if (cheatsStore.isHudShowFps()) "ON" else "OFF"}",
            "Show frame count: ${if (cheatsStore.isHudShowFrameCount()) "ON" else "OFF"}",
            "Show session playtime: ${if (cheatsStore.isHudShowPlaytime()) "ON" else "OFF"}",
            "Show real-world clock: ${if (cheatsStore.isHudShowClock() && cheatsStore.isRealWorldClockEnabled()) "ON" else "OFF"}",
            "Clock format: ${if (cheatsStore.isClock24Hour()) "24-Hour" else "12-Hour"}",
            "Show game speed: ${if (cheatsStore.isHudShowSpeed()) "ON" else "OFF"}"
        )
        AlertDialog.Builder(this)
            .setTitle("In-Game HUD & Clock")
            .setItems(labels) { _, which ->
                when (which) {
                    0 -> {
                        val nextOn = !effectiveShowHud()
                        activeGameProfile = activeGameProfile.copy(fpsHudOverride = if (nextOn) 1 else 0)
                        GameProfileStore.save(this, gameUri, activeGameProfile)
                        hudBadge?.visibility = if (nextOn) View.VISIBLE else View.GONE
                    }
                    1 -> cheatsStore.setHudShowFps(!cheatsStore.isHudShowFps())
                    2 -> cheatsStore.setHudShowFrameCount(!cheatsStore.isHudShowFrameCount())
                    3 -> cheatsStore.setHudShowPlaytime(!cheatsStore.isHudShowPlaytime())
                    4 -> {
                        val nextClock = !(cheatsStore.isHudShowClock() && cheatsStore.isRealWorldClockEnabled())
                        cheatsStore.setRealWorldClockEnabled(nextClock)
                        cheatsStore.setHudShowClock(nextClock)
                    }
                    5 -> cheatsStore.setClock24Hour(!cheatsStore.isClock24Hour())
                    6 -> cheatsStore.setHudShowSpeed(!cheatsStore.isHudShowSpeed())
                }
                updateHudText()
                showHudConfigDialog()
            }
            .setNegativeButton("Done", null)
            .show()
    }

    private fun showVolumeDialog() {
        val originalPercent = activeGameProfile.audioVolumePercent.coerceIn(0, 100)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(8))
        }
        val label = TextView(this).apply {
            text = "Volume: $originalPercent%"
            textSize = 16f
            setPadding(0, 0, 0, dp(8))
        }
        val bar = SeekBar(this).apply {
            max = 100
            progress = originalPercent
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    label.text = "Volume: $progress%"
                    if (fromUser) renderController?.setAudioVolume(progress / 100f)
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        container.addView(label)
        container.addView(bar)
        AlertDialog.Builder(this)
            .setTitle("Game Volume — $gameTitle")
            .setView(container)
            .setPositiveButton("Save") { _, _ ->
                val chosen = bar.progress.coerceIn(0, 100)
                activeGameProfile = activeGameProfile.copy(audioVolumePercent = chosen)
                GameProfileStore.save(this, gameUri, activeGameProfile)
                renderController?.setAudioVolume(chosen / 100f)
            }
            .setNegativeButton("Cancel") { _, _ ->
                renderController?.setAudioVolume(originalPercent / 100f)
            }
            .setOnCancelListener {
                renderController?.setAudioVolume(originalPercent / 100f)
            }
            .show()
    }

    private fun showRuntimeInfoDialog() {
        val adapter = EngineRegistry.forEngine(currentEngine)
        val elapsedMs = currentSessionDurationMs()
        val snap = ButterscotchRuntimeStatus.snapshot(this, attemptLoad = false)
        val audioStatus = when {
            !snap.audioInitialized -> "Failed / Unavailable (err=${snap.audioInitError})"
            renderController?.isAudioMuted() == true -> "Muted (${activeGameProfile.audioVolumePercent}%)"
            else -> "Active · ${activeGameProfile.audioVolumePercent}% (miniaudio)"
        }
        val osDesc = stagedResult?.primaryDataPath?.let { path ->
            when (resolveTargetOsType(path, activeGameProfile.reportedOsMode)) {
                ButterscotchRenderController.OS_ANDROID -> "Android (os_type = 4)"
                ButterscotchRenderController.OS_LINUX -> "Linux (os_type = 6)"
                else -> "Windows PC (os_type = 0)"
            }
        } ?: activeGameProfile.reportedOsMode.label
        val backend = CrossworldsBackendManager.forEngine(currentEngine)
        val backendVer = backend.reportVersion(this) ?: "Unavailable"
        val rtState = backend.runtimeStatus(this).label
        val caps = DeviceGraphicsCapabilities.probe(this)
        val frameTimeLabel = if (lastFps > 0) String.format(Locale.US, "%.1f ms", 1000.0 / lastFps) else "Unavailable"
        val info = buildString {
            append("Backend: ${backend.id.displayName}\n")
            append("Backend version: $backendVer\n")
            append("Runtime status: $rtState\n")
            append("Diagnostics: ${adapter.diagnosticsSummary(this@GameRuntimeActivity)}\n")
            append("Reported OS: $osDesc\n")
            append("FPS: ${if (lastFps > 0) "$lastFps FPS" else "Unavailable"}\n")
            append("Frame time: $frameTimeLabel\n")
            append("Frame count: ${if (lastFrameCount > 0L) lastFrameCount.toString() else "Unavailable"}\n")
            append("Memory: ${caps.availableRamMb} MB free / ${caps.totalRamMb} MB total\n")
            append("CPU / ABI: ${caps.cpuCores} cores · ${caps.supportedAbis.joinToString()}\n")
            append("GPU: ${caps.glesLabel} · ${caps.vulkanLabel}\n")
            append("Session duration: ${GameStatsStore.formatDuration(elapsedMs)}\n")
            append("Audio: $audioStatus\n")
            append("Game speed: ${CheatsStore.formatSpeed(cheatsStore.getGameSpeed())}\n")
            append("Aspect: ${effectiveWidescreenMode().label}")
        }
        AlertDialog.Builder(this)
            .setTitle("Runtime & Performance")
            .setMessage(info)
            .setPositiveButton("OK", null)
            .show()
    }

    private fun showCheatsMenu() {
        val ws = effectiveWidescreenMode()
        val spd = CheatsStore.formatSpeed(cheatsStore.getGameSpeed())
        val zoom = CheatsStore.formatZoom(cheatsStore.getCameraZoom())
        val hudLabel = if (effectiveShowHud()) "ON" else "OFF"
        val items = arrayOf(
            "Stat & Save Editor…",
            "Room Warp…",
            "Game Speed ($spd)",
            "Widescreen Hack (${ws.label})",
            "Free Camera Zoom ($zoom)",
            "Performance HUD ($hudLabel)",
            "Reset Speed, Zoom & Widescreen"
        )
        AlertDialog.Builder(this)
            .setTitle("Cheats — $gameTitle")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> showStatEditorDialog()
                    1 -> showRoomWarpDialog()
                    2 -> showGameSpeedDialog()
                    3 -> showWidescreenDialog()
                    4 -> showCameraZoomDialog()
                    5 -> showHudConfigDialog()
                    6 -> {
                        cheatsStore.resetGameplayModifiers()
                        if (activeGameProfile.widescreenOverride != ProfileWidescreen.GLOBAL) {
                            activeGameProfile = activeGameProfile.copy(widescreenOverride = ProfileWidescreen.GLOBAL)
                            GameProfileStore.save(this, gameUri, activeGameProfile)
                        }
                        cameraPanX = 0f
                        cameraPanY = 0f
                        renderController?.gameSpeedMultiplier = 1.0f
                        renderController?.applyFreeCamera(0f, 0f, 1.0f)
                        renderController?.applyWidescreen(0f)
                        Toast.makeText(this, "Cheats reset to native defaults.", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showStatEditorDialog() {
        val saveDir = GameRuntimeStaging.saveDirForGame(applicationContext, gameUri)
        val saveFiles = GameStatEditor.findSaveFiles(saveDir)
        if (saveFiles.isEmpty()) {
            AlertDialog.Builder(this)
                .setTitle("Stat Editor — No Saves Yet")
                .setMessage("No live save files (e.g. file0, filech1_0, *.ini) have been created in this session yet.\n\nPlay to a save point in-game or save once to generate save data, then return to edit stats.")
                .setPositiveButton("OK", null)
                .show()
            return
        }

        var activeFile = saveFiles.firstOrNull { GameStatEditor.readCharacterStats(it) != null } ?: saveFiles.first()
        var currentStats = GameStatEditor.readCharacterStats(activeFile)

        val rootScroll = android.widget.ScrollView(this).apply {
            isVerticalScrollBarEnabled = true
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(16))
        }
        rootScroll.addView(content)

        val dialog = AlertDialog.Builder(this)
            .setTitle("Stat & Save Editor — $gameTitle")
            .setView(rootScroll)
            .setNegativeButton("Close", null)
            .create()

        fun rebuildEditor() {
            content.removeAllViews()

            if (saveFiles.size > 1) {
                content.addView(TextView(this).apply {
                    text = "SELECT SAVE SLOT / FILE:"
                    textSize = 11f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.parseColor("#A78BFA"))
                    setPadding(0, 0, 0, dp(6))
                })
                val slotScroll = android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
                val slotRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                saveFiles.forEach { f ->
                    val isSelected = f.absolutePath == activeFile.absolutePath
                    val btn = TextView(this).apply {
                        text = f.name
                        textSize = 12f
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(if (isSelected) Color.BLACK else Color.WHITE)
                        background = GradientDrawable().apply {
                            cornerRadius = dp(8).toFloat()
                            setColor(if (isSelected) Color.parseColor("#E6B84D") else Color.parseColor("#252A36"))
                            setStroke(dp(1), if (isSelected) Color.WHITE else Color.parseColor("#3B4354"))
                        }
                        setPadding(dp(12), dp(8), dp(12), dp(8))
                        minHeight = dp(48)
                        gravity = Gravity.CENTER
                        isClickable = true
                        isFocusable = true
                        setOnClickListener {
                            activeFile = f
                            currentStats = GameStatEditor.readCharacterStats(f)
                            rebuildEditor()
                        }
                    }
                    slotRow.addView(btn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        marginEnd = dp(8)
                    })
                }
                slotScroll.addView(slotRow)
                content.addView(slotScroll)
                content.addView(View(this).apply {
                    setBackgroundColor(Color.parseColor("#3B4354"))
                }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)).apply {
                    topMargin = dp(12)
                    bottomMargin = dp(12)
                })
            }

            val stats = currentStats
            if (stats != null) {
                val summary = TextView(this).apply {
                    val gameLabel = if (stats.isDeltarune) "DELTARUNE" else if (stats.isUndertale) "UNDERTALE" else "STAT DATA"
                    text = "$gameLabel · ${stats.name} (LV ${stats.lv})\nHP ${stats.currentHp}/${stats.maxHp} · AT ${stats.attack} · DF ${stats.defense} · Gold: ${stats.gold}"
                    textSize = 13f
                    typeface = Typeface.MONOSPACE
                    setTextColor(Color.WHITE)
                    background = GradientDrawable().apply {
                        cornerRadius = dp(8).toFloat()
                        setColor(Color.argb(160, 24, 28, 38))
                        setStroke(dp(1), Color.parseColor("#E6B84D"))
                    }
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                }
                content.addView(summary)

                content.addView(TextView(this).apply {
                    text = "QUICK CHEAT PRESETS:"
                    textSize = 11f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.parseColor("#E6B84D"))
                    setPadding(0, dp(12), 0, dp(6))
                })

                val presetScroll = android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
                val presetRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }

                fun addPresetChip(label: String, action: () -> Unit) {
                    val chip = TextView(this).apply {
                        text = label
                        textSize = 12f
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(Color.WHITE)
                        background = GradientDrawable().apply {
                            cornerRadius = dp(16).toFloat()
                            setColor(Color.parseColor("#2A3142"))
                            setStroke(dp(1), Color.parseColor("#E6B84D"))
                        }
                        setPadding(dp(12), dp(8), dp(12), dp(8))
                        minHeight = dp(48)
                        gravity = Gravity.CENTER
                        isClickable = true
                        isFocusable = true
                        setOnClickListener {
                            action()
                            rebuildEditor()
                        }
                    }
                    presetRow.addView(chip, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        marginEnd = dp(8)
                    })
                }

                addPresetChip("✨ Max Gold (99999)") { stats.applyMaxGold(99999) }
                addPresetChip("🛡️ God Mode (999 HP)") { stats.applyGodMode(999, 99) }
                addPresetChip("⚡ Max LV (20)") { stats.applyMaxLevel(20) }
                addPresetChip("💚 Full Heal") { stats.applyFullHeal() }
                if (stats.isUndertale) {
                    addPresetChip("🕊️ Pacifist Reset") { stats.applyPacifistReset() }
                }
                presetScroll.addView(presetRow)
                content.addView(presetScroll)

                content.addView(View(this).apply {
                    setBackgroundColor(Color.parseColor("#3B4354"))
                }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)).apply {
                    topMargin = dp(12)
                    bottomMargin = dp(10)
                })

                val nameRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(4), 0, dp(4))
                }
                nameRow.addView(TextView(this).apply {
                    text = "Player Name:"
                    textSize = 13f
                    setTextColor(Color.parseColor("#D1D5DB"))
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                val nameInput = EditText(this).apply {
                    setText(stats.name)
                    textSize = 13f
                    setTextColor(Color.WHITE)
                    setPadding(dp(8), dp(6), dp(8), dp(6))
                    background = GradientDrawable().apply {
                        cornerRadius = dp(6).toFloat()
                        setColor(Color.parseColor("#1F2430"))
                        setStroke(dp(1), Color.parseColor("#4B5563"))
                    }
                    addTextChangedListener(object : android.text.TextWatcher {
                        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                            val trimmed = s?.toString()?.trim().orEmpty()
                            if (trimmed.isNotEmpty()) {
                                stats.name = trimmed
                            }
                        }
                        override fun afterTextChanged(s: android.text.Editable?) {}
                    })
                }
                nameRow.addView(nameInput, LinearLayout.LayoutParams(dp(140), LinearLayout.LayoutParams.WRAP_CONTENT))
                content.addView(nameRow)

                fun addStepper(label: String, curVal: Int, deltaSmall: Int, onUpdate: (Int) -> Unit) {
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(0, dp(4), 0, dp(4))
                    }
                    row.addView(TextView(this).apply {
                        text = label
                        textSize = 13f
                        setTextColor(Color.parseColor("#D1D5DB"))
                    }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

                    val minusBtn = TextView(this).apply {
                        text = "–$deltaSmall"
                        textSize = 12f
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(Color.WHITE)
                        gravity = Gravity.CENTER
                        minWidth = dp(48)
                        minHeight = dp(48)
                        isClickable = true
                        isFocusable = true
                        background = GradientDrawable().apply {
                            cornerRadius = dp(6).toFloat()
                            setColor(Color.parseColor("#2A3142"))
                            setStroke(dp(1), Color.parseColor("#4B5563"))
                        }
                        setOnClickListener {
                            val next = (curVal - deltaSmall).coerceAtLeast(0)
                            onUpdate(next)
                            rebuildEditor()
                        }
                    }
                    row.addView(minusBtn)

                    val valDisplay = EditText(this).apply {
                        setText(curVal.toString())
                        inputType = android.text.InputType.TYPE_CLASS_NUMBER
                        textSize = 13f
                        setTextColor(Color.WHITE)
                        gravity = Gravity.CENTER
                        setPadding(dp(6), dp(6), dp(6), dp(6))
                        background = GradientDrawable().apply {
                            cornerRadius = dp(6).toFloat()
                            setColor(Color.parseColor("#1F2430"))
                            setStroke(dp(1), Color.parseColor("#4B5563"))
                        }
                        addTextChangedListener(object : android.text.TextWatcher {
                            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                                s?.toString()?.toIntOrNull()?.let { onUpdate(it) }
                            }
                            override fun afterTextChanged(s: android.text.Editable?) {}
                        })
                    }
                    row.addView(valDisplay, LinearLayout.LayoutParams(dp(70), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        marginStart = dp(6)
                        marginEnd = dp(6)
                    })

                    val plusBtn = TextView(this).apply {
                        text = "+$deltaSmall"
                        textSize = 12f
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(Color.WHITE)
                        gravity = Gravity.CENTER
                        minWidth = dp(48)
                        minHeight = dp(48)
                        isClickable = true
                        isFocusable = true
                        background = GradientDrawable().apply {
                            cornerRadius = dp(6).toFloat()
                            setColor(Color.parseColor("#2A3142"))
                            setStroke(dp(1), Color.parseColor("#4B5563"))
                        }
                        setOnClickListener {
                            val next = curVal + deltaSmall
                            onUpdate(next)
                            rebuildEditor()
                        }
                    }
                    row.addView(plusBtn)
                    content.addView(row)
                }

                addStepper("Level (LV):", stats.lv, 1) { stats.lv = it }
                addStepper("Current HP:", stats.currentHp, 10) { stats.currentHp = it }
                addStepper("Max HP:", stats.maxHp, 10) { stats.maxHp = it }
                addStepper("Attack (AT):", stats.attack, 5) { stats.attack = it }
                addStepper("Defense (DF):", stats.defense, 5) { stats.defense = it }
                addStepper(if (stats.isDeltarune) "Dark Dollars (D$):" else "Gold (G):", stats.gold, 100) { stats.gold = it }
                if (stats.isUndertale) {
                    addStepper("EXP:", stats.exp, 100) { stats.exp = it }
                    stats.kills?.let { k ->
                        addStepper("Kill Count:", k, 1) { stats.kills = it }
                    }
                }
                if (stats.isDeltarune) {
                    stats.magic?.let { m ->
                        addStepper("Magic (Mag):", m, 5) { stats.magic = it }
                    }
                }

                val saveBtn = TextView(this).apply {
                    text = "💾  SAVE & APPLY STATS"
                    textSize = 13.5f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.BLACK)
                    gravity = Gravity.CENTER
                    minHeight = dp(48)
                    background = GradientDrawable().apply {
                        cornerRadius = dp(10).toFloat()
                        setColor(Color.parseColor("#E6B84D"))
                    }
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        stats.name = nameInput.text.toString().trim().ifBlank { stats.name }
                        stagingExecutor.execute {
                            SaveManager.createBackup(
                                applicationContext,
                                gameUri,
                                gameTitle,
                                reason = "pre-stat-edit",
                                isManual = false
                            )
                            val ok = GameStatEditor.writeCharacterStats(activeFile, stats)
                            runOnUiThread {
                                if (isFinishing || isDestroyed) return@runOnUiThread
                                dialog.dismiss()
                                if (ok) {
                                    Toast.makeText(
                                        this@GameRuntimeActivity,
                                        "Stats saved to ${activeFile.name}! (Safety backup created).\nReload save or touch a checkpoint to update in-game.",
                                        Toast.LENGTH_LONG
                                    ).show()
                                } else {
                                    Toast.makeText(
                                        this@GameRuntimeActivity,
                                        "Failed to write stats to ${activeFile.name}.",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        }
                    }
                }
                content.addView(saveBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(16)
                })
            } else {
                val ini = GameStatEditor.readIni(activeFile)
                if (ini.isNotEmpty()) {
                    content.addView(TextView(this).apply {
                        text = "INI CONFIGURATION: ${activeFile.name}"
                        textSize = 12f
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(Color.parseColor("#E6B84D"))
                        setPadding(0, 0, 0, dp(8))
                    })
                    ini.forEach { (sec, entries) ->
                        content.addView(TextView(this).apply {
                            text = "[$sec]"
                            textSize = 12f
                            typeface = Typeface.MONOSPACE
                            setTextColor(Color.parseColor("#A78BFA"))
                            setPadding(0, dp(6), 0, dp(2))
                        })
                        entries.forEach { (k, v) ->
                            val kvRow = LinearLayout(this).apply {
                                orientation = LinearLayout.HORIZONTAL
                                gravity = Gravity.CENTER_VERTICAL
                                setPadding(0, dp(2), 0, dp(2))
                            }
                            kvRow.addView(TextView(this).apply {
                                text = "$k="
                                textSize = 11.5f
                                typeface = Typeface.MONOSPACE
                                setTextColor(Color.parseColor("#D1D5DB"))
                            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                            val ed = EditText(this).apply {
                                setText(v)
                                textSize = 11.5f
                                typeface = Typeface.MONOSPACE
                                setTextColor(Color.WHITE)
                                setPadding(dp(6), dp(4), dp(6), dp(4))
                                background = GradientDrawable().apply {
                                    cornerRadius = dp(4).toFloat()
                                    setColor(Color.parseColor("#1F2430"))
                                    setStroke(dp(1), Color.parseColor("#4B5563"))
                                }
                                addTextChangedListener(object : android.text.TextWatcher {
                                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                                        s?.toString()?.let { entries[k] = it }
                                    }
                                    override fun afterTextChanged(s: android.text.Editable?) {}
                                })
                            }
                            kvRow.addView(ed, LinearLayout.LayoutParams(dp(110), LinearLayout.LayoutParams.WRAP_CONTENT))
                            content.addView(kvRow)
                        }
                    }
                    val saveIniBtn = TextView(this).apply {
                        text = "💾  SAVE INI CHANGES"
                        textSize = 13f
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(Color.BLACK)
                        gravity = Gravity.CENTER
                        minHeight = dp(48)
                        background = GradientDrawable().apply {
                            cornerRadius = dp(8).toFloat()
                            setColor(Color.parseColor("#E6B84D"))
                        }
                        isClickable = true
                        isFocusable = true
                        setOnClickListener {
                            stagingExecutor.execute {
                                SaveManager.createBackup(
                                    applicationContext,
                                    gameUri,
                                    gameTitle,
                                    reason = "pre-ini-edit",
                                    isManual = false
                                )
                                val ok = GameStatEditor.writeIni(activeFile, ini)
                                runOnUiThread {
                                    if (isFinishing || isDestroyed) return@runOnUiThread
                                    dialog.dismiss()
                                    Toast.makeText(
                                        this@GameRuntimeActivity,
                                        if (ok) "INI changes saved to ${activeFile.name}!" else "Failed to write INI.",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        }
                    }
                    content.addView(saveIniBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = dp(14)
                    })
                } else {
                    content.addView(TextView(this).apply {
                        text = "Selected file ${activeFile.name} is binary or unformatted."
                        textSize = 12f
                        setTextColor(Color.parseColor("#9CA3AF"))
                    })
                }
            }
        }

        rebuildEditor()
        dialog.show()
    }

    private fun showRoomWarpDialog() {
        if (currentEngine != GameEngine.GAMEMAKER) {
            AlertDialog.Builder(this)
                .setTitle("Room Warp Unavailable")
                .setMessage("Live Room Warp is only supported for running GameMaker games on the Butterscotch runtime.")
                .setPositiveButton("OK", null)
                .show()
            return
        }
        val controller = renderController ?: return
        controller.getRoomsAsync { rooms ->
            if (isFinishing || isDestroyed) return@getRoomsAsync
            if (rooms.isEmpty()) {
                Toast.makeText(this, "No rooms reported by the running game yet.", Toast.LENGTH_SHORT).show()
                return@getRoomsAsync
            }
            val filterInput = EditText(this).apply {
                hint = "Filter room name…"
                setPadding(dp(16), dp(10), dp(16), dp(10))
            }
            val listContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val scroll = android.widget.ScrollView(this).apply { addView(listContainer) }
            val dialogView = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(filterInput)
                addView(scroll, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(320)
                ))
            }
            val dialog = AlertDialog.Builder(this)
                .setTitle("Room Warp (${rooms.size} rooms)")
                .setView(dialogView)
                .setNegativeButton("Cancel", null)
                .create()

            fun renderList(query: String) {
                listContainer.removeAllViews()
                val q = query.trim().lowercase()
                val matches = if (q.isEmpty()) rooms.take(120)
                    else rooms.filter { it.second.lowercase().contains(q) }.take(120)

                if (matches.isEmpty()) {
                    listContainer.addView(TextView(this).apply {
                        text = "No rooms match \"$query\""
                        setPadding(dp(16), dp(16), dp(16), dp(16))
                    })
                    return
                }

                matches.forEach { (idx, name) ->
                    listContainer.addView(TextView(this).apply {
                        text = "[$idx] $name"
                        textSize = 14f
                        minHeight = dp(48)
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(16), dp(8), dp(16), dp(8))
                        setOnClickListener {
                            dialog.dismiss()
                            val warp = {
                                renderController?.warpToRoom(idx)
                                Toast.makeText(
                                    this@GameRuntimeActivity,
                                    "Warp request queued for $name.",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }

                            if (cheatsStore.isAutoBackupBeforeCheat()) {
                                Toast.makeText(
                                    this@GameRuntimeActivity,
                                    "Creating safety backup before warp…",
                                    Toast.LENGTH_SHORT
                                ).show()
                                stagingExecutor.execute {
                                    val backup = SaveManager.createBackup(
                                        applicationContext,
                                        gameUri,
                                        gameTitle,
                                        reason = "pre-warp",
                                        isManual = false
                                    )
                                    runOnUiThread {
                                        if (isFinishing || isDestroyed) return@runOnUiThread
                                        when (backup) {
                                            is com.cyndyr.crossworlds.data.SaveResult.Ok -> warp()
                                            is com.cyndyr.crossworlds.data.SaveResult.Err -> {
                                                Toast.makeText(
                                                    this@GameRuntimeActivity,
                                                    "Warp cancelled: backup failed. ${backup.message}",
                                                    Toast.LENGTH_LONG
                                                ).show()
                                            }
                                        }
                                    }
                                }
                            } else {
                                warp()
                            }
                        }
                    })
                }
            }

            filterInput.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    renderList(s?.toString().orEmpty())
                }
                override fun afterTextChanged(s: android.text.Editable?) {}
            })
            renderList("")
            dialog.show()
        }
    }
        private fun showGameSpeedDialog() {
        val current = cheatsStore.getGameSpeed()
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(8))
        }
        val label = TextView(this).apply {
            text = CheatsStore.formatSpeed(current)
            textSize = 16f
            setPadding(0, 0, 0, dp(8))
        }
        val bar = SeekBar(this).apply {
            max = 15
            progress = ((current - 0.25f) / 0.25f).toInt().coerceIn(0, 15)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    label.text = CheatsStore.formatSpeed(0.25f + progress * 0.25f)
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        container.addView(label)
        container.addView(bar)
        AlertDialog.Builder(this)
            .setTitle("Game Speed")
            .setView(container)
            .setPositiveButton("Apply") { _, _ ->
                val speed = 0.25f + bar.progress * 0.25f
                cheatsStore.setGameSpeed(speed)
                renderController?.gameSpeedMultiplier = speed
            }
            .setNeutralButton("Reset 1.00×") { _, _ ->
                cheatsStore.setGameSpeed(1.0f)
                renderController?.gameSpeedMultiplier = 1.0f
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showWidescreenDialog() {
        val modes = WidescreenMode.entries
        val labels = modes.map { it.label }.toTypedArray()
        val currentIdx = modes.indexOf(effectiveWidescreenMode()).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle("Widescreen Hack")
            .setSingleChoiceItems(labels, currentIdx) { dialog, idx ->
                val chosen = modes[idx]
                if (activeGameProfile.widescreenOverride != ProfileWidescreen.GLOBAL) {
                    activeGameProfile = activeGameProfile.copy(
                        widescreenOverride = chosen.toProfileOverride()
                    )
                    GameProfileStore.save(this, gameUri, activeGameProfile)
                } else {
                    cheatsStore.setWidescreenMode(chosen)
                }
                val (width, height) = currentSurfaceDimensions()
                renderController?.applyWidescreen(
                    CheatsStore.resolveAspectRatio(chosen, width, height)
                )
                dialog.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showCameraZoomDialog() {
        val current = cheatsStore.getCameraZoom()
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(8))
        }
        val label = TextView(this).apply {
            text = "Zoom: ${CheatsStore.formatZoom(current)}"
            textSize = 15f
            setPadding(0, 0, 0, dp(6))
        }
        val bar = SeekBar(this).apply {
            max = 15
            progress = ((current - 0.5f) / 0.1f).toInt().coerceIn(0, 15)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    label.text = "Zoom: ${CheatsStore.formatZoom(0.5f + progress * 0.1f)}"
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        container.addView(label)
        container.addView(bar)

        val panXLabel = TextView(this).apply {
            text = String.format(Locale.US, "Pan X: %.2f", cameraPanX)
            textSize = 14f
            setPadding(0, dp(10), 0, dp(4))
        }
        val panXBar = SeekBar(this).apply {
            max = 200
            progress = ((cameraPanX + 1.0f) * 100f).toInt().coerceIn(0, 200)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    panXLabel.text = String.format(Locale.US, "Pan X: %.2f", (progress - 100) / 100f)
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        container.addView(panXLabel)
        container.addView(panXBar)

        val panYLabel = TextView(this).apply {
            text = String.format(Locale.US, "Pan Y: %.2f", cameraPanY)
            textSize = 14f
            setPadding(0, dp(10), 0, dp(4))
        }
        val panYBar = SeekBar(this).apply {
            max = 200
            progress = ((cameraPanY + 1.0f) * 100f).toInt().coerceIn(0, 200)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    panYLabel.text = String.format(Locale.US, "Pan Y: %.2f", (progress - 100) / 100f)
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        container.addView(panYLabel)
        container.addView(panYBar)

        AlertDialog.Builder(this)
            .setTitle("Free Camera Pan & Zoom")
            .setView(container)
            .setPositiveButton("Apply") { _, _ ->
                val zoom = 0.5f + bar.progress * 0.1f
                cameraPanX = ((panXBar.progress - 100) / 100f).coerceIn(-1f, 1f)
                cameraPanY = ((panYBar.progress - 100) / 100f).coerceIn(-1f, 1f)
                cheatsStore.setCameraZoom(zoom)
                renderController?.applyFreeCamera(cameraPanX, cameraPanY, zoom)
            }
            .setNeutralButton("Reset") { _, _ ->
                cameraPanX = 0f
                cameraPanY = 0f
                cheatsStore.setCameraZoom(1.0f)
                renderController?.applyFreeCamera(0f, 0f, 1.0f)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showPresetPicker() {
        val profiles = controllerStore.getAllProfiles()
        val names = profiles.map { it.name }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Controller Layout Preset")
            .setItems(names) { _, idx ->
                val chosen = profiles[idx]
                persistActiveControllerProfileId(chosen.id)
                virtualGamepad?.profile = chosen
                Toast.makeText(this, "Applied: ${chosen.name}", Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun showTurboSpeedDialog() {
        val current = controllerStore.getGlobalTurboRateHz()
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(8))
        }
        val label = TextView(this).apply {
            text = "$current presses / sec"
            textSize = 15f
            setPadding(0, 0, 0, dp(8))
        }
        val bar = SeekBar(this).apply {
            max = 26
            progress = (current - 4).coerceIn(0, 26)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    label.text = "${progress + 4} presses / sec"
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        container.addView(label)
        container.addView(bar)
        AlertDialog.Builder(this)
            .setTitle("Turbo Repeat Speed")
            .setView(container)
            .setPositiveButton("Save") { _, _ ->
                val hz = bar.progress + 4
                controllerStore.setGlobalTurboRateHz(hz)
                virtualGamepad?.turboRateHz = hz
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun currentSessionDurationMs(): Long {
        if (sessionStartedElapsedRealtimeMs <= 0L) return 0L
        val elapsed = SystemClock.elapsedRealtime() - sessionStartedElapsedRealtimeMs
        return elapsed.coerceAtLeast(0L)
    }

    private fun startStatsCheckpoints() {
        statsCheckpointActive = true
        statsHandler.removeCallbacks(statsCheckpointRunnable)
        statsHandler.postDelayed(statsCheckpointRunnable, 60_000L)
    }

    private fun stopStatsCheckpoints() {
        statsCheckpointActive = false
        statsHandler.removeCallbacks(statsCheckpointRunnable)
    }

    /**
     * Writes cumulative session duration using the same session ID each time.
     * GameStatsStore can then add only the new duration since the last checkpoint.
     */
    private fun checkpointSessionStats() {
        if (currentEngine != GameEngine.GAMEMAKER) return
        if (gameUri.isBlank() || sessionStartedAtMs <= 0L || sessionId.isBlank()) return

        val uriSnapshot = gameUri
        val titleSnapshot = gameTitle
        val startedSnapshot = sessionStartedAtMs
        val durationSnapshot = currentSessionDurationMs()
        val idSnapshot = sessionId

        if (durationSnapshot <= 0L) return

        stagingExecutor.execute {
            GameStatsStore.recordSession(
                context = applicationContext,
                gameUri = uriSnapshot,
                gameTitle = titleSnapshot,
                startedAtMs = startedSnapshot,
                durationMs = durationSnapshot,
                sessionId = idSnapshot
            )
        }
    }

    private fun registerClockReceiver() {
        if (clockReceiverRegistered) return

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_DATE_CHANGED)
        }

        if (android.os.Build.VERSION.SDK_INT >= 33) {
            registerReceiver(clockChangeReceiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(clockChangeReceiver, filter)
        }
        clockReceiverRegistered = true
    }

    private fun unregisterClockReceiver() {
        if (!clockReceiverRegistered) return
        try {
            unregisterReceiver(clockChangeReceiver)
        } catch (_: IllegalArgumentException) {
            // Receiver was already unregistered by the platform.
        }
        clockReceiverRegistered = false
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    private val hudHandler = Handler(Looper.getMainLooper())
    private var hudUpdatesActive = false

    private val hudRunnable = object : Runnable {
        override fun run() {
            if (!hudUpdatesActive || isFinishing || isDestroyed) return

            if (effectiveShowHud()) {
                updateHudText()
            }

            if (hudUpdatesActive && !isFinishing && !isDestroyed) {
                hudHandler.postDelayed(this, 1000L)
            }
        }
    }

    private fun updateHudText() {
        val badge = hudBadge ?: return

        if (!effectiveShowHud()) {
            badge.visibility = View.GONE
            return
        }

        val parts = mutableListOf<String>()

        if (cheatsStore.isHudShowFps()) {
            parts.add("$lastFps FPS")
        }

        if (cheatsStore.isHudShowFrameCount() && lastFrameCount > 0L) {
            parts.add("#$lastFrameCount")
        }

        if (cheatsStore.isHudShowPlaytime() && sessionStartedAtMs > 0L) {
            parts.add(GameStatsStore.formatDuration(currentSessionDurationMs()))
        }

        if (cheatsStore.isHudShowClock() && cheatsStore.isRealWorldClockEnabled()) {
            val pattern = if (cheatsStore.isClock24Hour()) "HH:mm" else "h:mm a"
            val formatter = SimpleDateFormat(pattern, Locale.getDefault())
            parts.add(formatter.format(Date()))
        }

        if (cheatsStore.isHudShowSpeed()) {
            parts.add(CheatsStore.formatSpeed(cheatsStore.getGameSpeed()))
        }

        badge.text = parts.joinToString("  ·  ")
        badge.visibility = if (parts.isNotEmpty()) View.VISIBLE else View.GONE
    }

    override fun onResume() {
        super.onResume()
        if (isSwitchingChapter) return
        hideSystemUI()

        registerClockReceiver()

        hudUpdatesActive = true
        hudHandler.removeCallbacks(hudRunnable)
        hudHandler.post(hudRunnable)

        if (!isPausedByMenu) {
            renderController?.resume()
        }
    }

    override fun onPause() {
        hudUpdatesActive = false
        hudHandler.removeCallbacks(hudRunnable)
        unregisterClockReceiver()

        // Checkpoint before the Activity becomes inactive.
        if (!isSwitchingChapter) {
            checkpointSessionStats()
        }

        virtualGamepad?.releaseAllInputs()
        renderController?.pause()
        super.onPause()
    }

    override fun onDestroy() {
        hudUpdatesActive = false
        hudHandler.removeCallbacks(hudRunnable)
        unregisterClockReceiver()

        stopStatsCheckpoints()
        if (!isSwitchingChapter) {
            checkpointSessionStats()
        }

        virtualGamepad?.releaseAllInputs()
        GameRuntimeInput.detach()

        renderController?.shutdown()
        renderController = null

        val uriSnapshot = gameUri
        val titleSnapshot = gameTitle

        if (uriSnapshot.isNotBlank() && !isChangingConfigurations && !isSwitchingChapter) {
            stagingExecutor.execute {
                SaveManager.createBackup(
                    applicationContext,
                    uriSnapshot,
                    titleSnapshot,
                    reason = "post-exit",
                    isManual = false
                )

                if (com.cyndyr.crossworlds.data.AchievementsStore.isAutosaveEnabled(applicationContext)) {
                    com.cyndyr.crossworlds.data.AchievementsStore.createBackupSnapshot(
                        applicationContext,
                        uriSnapshot,
                        titleSnapshot
                    )
                }
            }
        }

        stagingExecutor.shutdown()

        stagedResult = null
        super.onDestroy()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        return GameRuntimeInput.handleTouchEvent(event) || super.onTouchEvent(event)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        return GameRuntimeInput.handleKeyEvent(event) || super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        return GameRuntimeInput.handleKeyEvent(event) || super.onKeyUp(keyCode, event)
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        return GameRuntimeInput.handleGenericMotionEvent(event) || super.onGenericMotionEvent(event)
    }

    private fun handleFatalRuntimeError(message: String) {
        hudUpdatesActive = false
        hudHandler.removeCallbacks(hudRunnable)
        unregisterClockReceiver()
        stopStatsCheckpoints()
        checkpointSessionStats()
        virtualGamepad?.releaseAllInputs()
        GameRuntimeInput.detach()
        renderController?.shutdown()
        renderController = null
        showRuntimeMessage(message)
    }

    private fun showRuntimeMessage(message: String) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.rgb(14, 16, 21))
            setPadding(dp(28), dp(28), dp(28), dp(28))
        }
        box.addView(
            TextView(this).apply {
                text = "Runtime Unavailable"
                setTextColor(accentColor)
                textSize = 18f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(0, 0, 0, dp(10))
            }
        )
        box.addView(
            TextView(this).apply {
                text = message
                setTextColor(Color.WHITE)
                textSize = 14.5f
                gravity = Gravity.CENTER
                setLineSpacing(dp(3).toFloat(), 1.15f)
                setPadding(0, 0, 0, dp(22))
            }
        )
        box.addView(
            TextView(this).apply {
                text = "Back to Library"
                setTextColor(com.cyndyr.crossworlds.ui.CrossworldsComponents.contrastTextOn(accentColor))
                textSize = 14f
                gravity = Gravity.CENTER
                minHeight = dp(48)
                isClickable = true
                isFocusable = true
                background = GradientDrawable().apply {
                    setColor(accentColor)
                    cornerRadius = dp(12).toFloat()
                }
                setOnClickListener { finish() }
            },
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(48)
            )
        )
        setContentView(box)
    }

    private fun hideSystemUI() {
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_FULLSCREEN
        )
    }
}
