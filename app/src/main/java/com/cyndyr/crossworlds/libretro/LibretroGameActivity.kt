package com.cyndyr.crossworlds.libretro

import android.app.AlertDialog
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.opengl.GLSurfaceView
import android.os.Build
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.core.content.ContextCompat
import com.cyndyr.crossworlds.R
import com.cyndyr.crossworlds.data.GameProfileStore
import com.cyndyr.crossworlds.data.GameStatsStore
import com.cyndyr.crossworlds.ui.AppearanceStore
import com.cyndyr.crossworlds.ui.CrossworldsComponents
import com.cyndyr.crossworlds.ui.CwFonts
import com.cyndyr.crossworlds.ui.SurfaceStyle
import com.cyndyr.crossworlds.ui.dp
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Dedicated full-screen native Libretro runtime host activity.
 * Coordinates GLES2 rendering, AudioTrack PCM streaming, hardware/touch input,
 * save states, SRAM auto-persistence, live core options, and playtime tracking.
 */
class LibretroGameActivity : ComponentActivity() {

    private lateinit var fonts: CwFonts
    private lateinit var storage: LibretroStorage
    private lateinit var coreManager: LibretroCoreManager
    private lateinit var saveManager: LibretroSaveManager
    private lateinit var contentImporter: LibretroContentImporter
    private lateinit var audioOutput: LibretroAudioOutput
    private lateinit var inputManager: LibretroInputManager
    private lateinit var renderer: LibretroVideoRenderer
    private lateinit var executionEngine: LibretroExecutionEngine

    private lateinit var glSurfaceView: GLSurfaceView
    private lateinit var touchControlsView: LibretroTouchControlsView
    private lateinit var statusPill: TextView

    private val stagingExecutor = Executors.newSingleThreadExecutor()
    private var accentColor: Int = Color.rgb(212, 175, 55)
    private var gameUri: String = ""
    private var gameTitle: String = "Retro Game"
    private var gameKey: String = ""
    private var coreId: String = ""
    private var isContentless: Boolean = false
    private var sessionStartedAtMs: Long = 0L
    private var sessionRecorded: Boolean = false
    private var touchOverlayVisible: Boolean = true
    private var pauseDialog: Dialog? = null
    private var awaitingRebindButton: RetroPadButton? = null
    private var rebindPromptDialog: Dialog? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        fonts = CwFonts(this)
        accentColor = AppearanceStore(this).load().accentColor
        storage = LibretroStorage(this).apply { ensureLayout() }
        coreManager = LibretroCoreManager(this, storage)
        saveManager = LibretroSaveManager(storage)
        contentImporter = LibretroContentImporter(this, storage, coreManager)
        audioOutput = LibretroAudioOutput(this)
        inputManager = LibretroInputManager(this)
        renderer = LibretroVideoRenderer()

        gameUri = intent.getStringExtra(EXTRA_GAME_URI).orEmpty()
        gameTitle = intent.getStringExtra(EXTRA_GAME_TITLE).orEmpty().ifBlank { "Retro Game" }
        coreId = intent.getStringExtra(EXTRA_CORE_ID).orEmpty()
        isContentless = intent.getBooleanExtra(EXTRA_CONTENTLESS, false) ||
            LibretroContentImporter.isContentlessUri(gameUri)
        gameKey = LibretroStorage.stableKey(gameUri.ifBlank { coreId.ifBlank { gameTitle } })

        val profile = if (gameUri.isNotBlank()) GameProfileStore.load(this, gameUri) else null
        if (profile != null && profile.libretroCoreId.isNotBlank() && coreId.isBlank()) {
            coreId = profile.libretroCoreId
        }
        val config = coreManager.getGlobalConfig()
        touchOverlayVisible = (profile?.touchControlsVisible ?: config.touchControlsEnabled)

        renderer.linearFiltering = config.linearFiltering
        renderer.preserveAspectRatio = config.preserveAspectRatio

        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
        }

        glSurfaceView = GLSurfaceView(this).apply {
            setEGLContextClientVersion(2)
            preserveEGLContextOnPause = true
            setRenderer(renderer)
            renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        }
        root.addView(
            glSurfaceView,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        )

        touchControlsView = LibretroTouchControlsView(this, accentColor) { btn, pressed ->
            inputManager.setTouchButton(btn, pressed)
        }.apply {
            applyOpacity(config.touchControlsOpacity)
            visibility = if (touchOverlayVisible) View.VISIBLE else View.GONE
        }
        root.addView(
            touchControlsView,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        )

        // Top HUD: game title / state + Pause menu button (48dp target)
        val topHud = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(12.dp(this@LibretroGameActivity), 10.dp(this@LibretroGameActivity), 12.dp(this@LibretroGameActivity), 0)
        }
        statusPill = TextView(this).apply {
            text = "$gameTitle · Initializing…"
            typeface = fonts.monoRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(Color.WHITE)
            background = SurfaceStyle.pill(this@LibretroGameActivity, Color.argb(170, 14, 16, 22), Color.argb(90, 212, 175, 55))
            setPadding(12.dp(this@LibretroGameActivity), 6.dp(this@LibretroGameActivity), 12.dp(this@LibretroGameActivity), 6.dp(this@LibretroGameActivity))
        }
        topHud.addView(statusPill, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        topHud.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))

        val menuBtn = TextView(this).apply {
            text = "☰"
            contentDescription = "Open Libretro pause menu"
            typeface = fonts.bodyBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setTextColor(accentColor)
            gravity = Gravity.CENTER
            minWidth = 48.dp(this@LibretroGameActivity)
            minHeight = 48.dp(this@LibretroGameActivity)
            isClickable = true
            isFocusable = true
            background = SurfaceStyle.ripple(
                this@LibretroGameActivity,
                Color.argb(180, 17, 17, 26),
                Color.argb(220, 42, 42, 58),
                Color.argb(110, 212, 175, 55),
                radiusDp = 12f
            )
            setOnClickListener { openPauseMenu() }
        }
        topHud.addView(menuBtn, LinearLayout.LayoutParams(48.dp(this@LibretroGameActivity), 48.dp(this@LibretroGameActivity)))
        root.addView(
            topHud,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP)
        )

        setContentView(root)
        enterImmersiveMode()

        executionEngine = LibretroExecutionEngine(
            context = applicationContext,
            storage = storage,
            coreManager = coreManager,
            saveManager = saveManager,
            audioOutput = audioOutput,
            onStateChanged = { state, msg ->
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    statusPill.text = if (msg != null) "$gameTitle · $msg" else "$gameTitle · ${state.label}"
                    if (state == LibretroRuntimeState.RUNNING && sessionStartedAtMs == 0L) {
                        sessionStartedAtMs = System.currentTimeMillis()
                    }
                    if (state == LibretroRuntimeState.ERROR && !msg.isNullOrBlank()) {
                        showFatalErrorDialog(msg)
                    }
                }
            },
            onAvInfoChanged = { av ->
                renderer.targetAspectRatio = av.resolvedAspectRatio
            }
        )

        inputManager.registerListener { devices ->
            runOnUiThread {
                val cfg = coreManager.getGlobalConfig()
                if (cfg.autoHideTouchOnGamepad && devices.isNotEmpty() && touchOverlayVisible) {
                    touchOverlayVisible = false
                    touchControlsView.visibility = View.GONE
                }
            }
        }

        if (config.autoHideTouchOnGamepad && inputManager.listConnectedGamepads().isNotEmpty()) {
            touchOverlayVisible = false
            touchControlsView.visibility = View.GONE
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (pauseDialog?.isShowing == true) {
                    resumeFromPause()
                } else {
                    openPauseMenu()
                }
            }
        })

        prepareAndLaunch(config)
    }

    private fun prepareAndLaunch(config: LibretroGlobalConfig) {
        val core = resolveTargetCore(config)
        if (core == null) {
            showFatalErrorDialog(
                "No compatible ARM64 Libretro core found for '$gameTitle'.\n\n" +
                    "Install or assign a core in Retro Gaming (Libretro L1) settings."
            )
            return
        }

        val missingBios = storage.findMissingSystemFiles(core.requiredBiosFiles)
        if (missingBios.isNotEmpty()) {
            LibretroDiagnostics.log("WARN", "Missing BIOS for ${core.id}: ${missingBios.joinToString()}", storage)
            Toast.makeText(
                this,
                "Missing BIOS/system files in libretro/system/: ${missingBios.joinToString(", ")}",
                Toast.LENGTH_LONG
            ).show()
        }

        if (isContentless) {
            if (!core.supportsNoGame) {
                showFatalErrorDialog("Core '${core.displayName}' does not support launching without a game ROM.")
                return
            }
            executionEngine.start(core, gameKey, contentFile = null, isContentless = true, config = config)
            return
        }

        stagingExecutor.execute {
            val staged = contentImporter.stageContentForExecution(gameUri, gameKey)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                when (staged) {
                    is LibretroResult.Ok -> executionEngine.start(
                        core = core,
                        gameKey = gameKey,
                        contentFile = staged.value,
                        isContentless = false,
                        config = config
                    )
                    is LibretroResult.Error -> showFatalErrorDialog(staged.message)
                }
            }
        }
    }

    private fun resolveTargetCore(config: LibretroGlobalConfig): LibretroCoreInfo? {
        if (coreId.isNotBlank()) {
            coreManager.getCore(coreId)?.let { return it }
        }
        val ext = gameUri.substringAfterLast('.', "").substringBefore('?').lowercase()
        if (ext.isNotBlank()) {
            coreManager.findCompatibleCoresForExtension(ext).firstOrNull()?.let { return it }
        }
        config.defaultCoreId?.let { def -> coreManager.getCore(def) }?.let { return it }
        return coreManager.listInstalledCores().firstOrNull()
    }

    private fun openPauseMenu() {
        executionEngine.pause()
        inputManager.clearAll()
        pauseDialog?.dismiss()

        val dlg = Dialog(this).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        }
        pauseDialog = dlg

        val surfaceRaised = ContextCompat.getColor(this, R.color.cw_surface_raised)
        val pressed = ContextCompat.getColor(this, R.color.cw_surface_pressed)
        val border = ContextCompat.getColor(this, R.color.cw_border)
        val ink = ContextCompat.getColor(this, R.color.cw_ink)
        val inkMuted = ContextCompat.getColor(this, R.color.cw_ink_muted)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = SurfaceStyle.gradientCard(
                this@LibretroGameActivity,
                Color.argb(248, 17, 17, 26),
                Color.argb(254, 8, 8, 13),
                Color.argb(110, 212, 175, 55),
                18f
            )
            setPadding(16.dp(this@LibretroGameActivity), 16.dp(this@LibretroGameActivity), 16.dp(this@LibretroGameActivity), 14.dp(this@LibretroGameActivity))
        }

        root.addView(TextView(this).apply {
            text = "◈ LIBRETRO QUICK MENU"
            typeface = fonts.orbitronBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTextColor(accentColor)
            letterSpacing = 0.08f
        })
        root.addView(TextView(this).apply {
            val coreName = executionEngine.activeCoreInfo()?.displayName ?: coreId.ifBlank { "Core" }
            text = "$gameTitle · $coreName"
            typeface = fonts.bodyRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(inkMuted)
            setPadding(0, 2.dp(this@LibretroGameActivity), 0, 10.dp(this@LibretroGameActivity))
        })

        val scrollContent = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply { addView(scrollContent) }
        val maxH = (resources.displayMetrics.heightPixels * 0.65f).toInt().coerceAtLeast(220.dp(this))
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, maxH))

        fun menuBtn(label: String, primary: Boolean = false, onClick: () -> Unit): TextView = TextView(this).apply {
            text = label
            typeface = fonts.bodyBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(if (primary) CrossworldsComponents.contrastTextOn(accentColor) else ink)
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            minHeight = 48.dp(this@LibretroGameActivity)
            setPadding(14.dp(this@LibretroGameActivity), 0, 14.dp(this@LibretroGameActivity), 0)
            isClickable = true
            isFocusable = true
            background = SurfaceStyle.ripple(
                this@LibretroGameActivity,
                if (primary) accentColor else surfaceRaised,
                pressed,
                if (primary) Color.TRANSPARENT else border,
                radiusDp = 12f
            )
            setOnClickListener { onClick() }
        }

        fun addMenuBtn(label: String, primary: Boolean = false, onClick: () -> Unit) {
            scrollContent.addView(
                menuBtn(label, primary, onClick),
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 48.dp(this)).apply {
                    if (scrollContent.childCount > 0) topMargin = 8.dp(this@LibretroGameActivity)
                }
            )
        }

        addMenuBtn("▶  Resume Game", primary = true) { resumeFromPause() }

        // Save / Load States (Slots 0–2)
        val existingStates = saveManager.listSaveStates(gameKey).associateBy { it.slot }
        val timeFmt = SimpleDateFormat("MMM d · HH:mm", Locale.US)
        for (slot in 0..2) {
            val info = existingStates[slot]
            val slotDetail = info?.let { " (${timeFmt.format(Date(it.savedAtMs))})" } ?: " (Empty)"
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(
                menuBtn("Save Slot ${slot + 1}$slotDetail") {
                    when (val res = executionEngine.saveState(slot)) {
                        is LibretroResult.Ok -> {
                            Toast.makeText(this, "Saved state to Slot ${slot + 1}.", Toast.LENGTH_SHORT).show()
                            dlg.dismiss()
                            openPauseMenu()
                        }
                        is LibretroResult.Error -> Toast.makeText(this, res.message, Toast.LENGTH_LONG).show()
                    }
                },
                LinearLayout.LayoutParams(0, 48.dp(this), 1f)
            )
            row.addView(
                menuBtn("Load ${slot + 1}") {
                    when (val res = executionEngine.loadState(slot)) {
                        is LibretroResult.Ok -> {
                            Toast.makeText(this, "Loaded state from Slot ${slot + 1}.", Toast.LENGTH_SHORT).show()
                            resumeFromPause()
                        }
                        is LibretroResult.Error -> Toast.makeText(this, res.message, Toast.LENGTH_LONG).show()
                    }
                },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 48.dp(this)).apply {
                    marginStart = 6.dp(this@LibretroGameActivity)
                }
            )
            scrollContent.addView(
                row,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = 8.dp(this@LibretroGameActivity)
                }
            )
        }

        addMenuBtn("💾  Flush Battery Save (SRAM)") {
            val ok = executionEngine.flushSaveRam(gameKey)
            Toast.makeText(
                this,
                if (ok) "Battery save flushed to libretro/saves/." else "No active SRAM data reported by core.",
                Toast.LENGTH_SHORT
            ).show()
        }

        addMenuBtn("🎮  Controller Mapping (${inputManager.getActiveProfile().name})") {
            openControllerMappingDialog()
        }

        addMenuBtn("⚙  Core Options") {
            openCoreOptionsDialog()
        }

        addMenuBtn(if (touchOverlayVisible) "🕹  Hide Touch Controls" else "🕹  Show Touch Controls") {
            touchOverlayVisible = !touchOverlayVisible
            touchControlsView.visibility = if (touchOverlayVisible) View.VISIBLE else View.GONE
            resumeFromPause()
        }

        addMenuBtn(if (renderer.linearFiltering) "🖼  Pixel Filter: Linear → Nearest" else "🖼  Pixel Filter: Nearest → Linear") {
            val next = !renderer.linearFiltering
            renderer.linearFiltering = next
            coreManager.saveGlobalConfig(coreManager.getGlobalConfig().copy(linearFiltering = next))
            Toast.makeText(this, if (next) "Linear filtering enabled" else "Nearest-neighbor pixel scaling", Toast.LENGTH_SHORT).show()
            resumeFromPause()
        }

        addMenuBtn("↺  Reset Core") {
            executionEngine.reset()
            resumeFromPause()
        }

        addMenuBtn("✕  Quit & Save SRAM") {
            dlg.dismiss()
            shutdownAndFinish()
        }

        dlg.setOnCancelListener { resumeFromPause() }
        dlg.setContentView(root)
        dlg.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.90f).toInt().coerceAtMost(500.dp(this)),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        dlg.show()
    }

    private fun openCoreOptionsDialog() {
        val opts = executionEngine.listLiveCoreOptions()
        if (opts.isEmpty()) {
            Toast.makeText(this, "Active core did not expose any runtime core options.", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = opts.map { "${it.description}: ${it.currentValue}" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Core Options")
            .setItems(labels) { _, idx ->
                val opt = opts[idx]
                if (opt.allowedValues.isEmpty()) return@setItems
                val currentIdx = opt.allowedValues.indexOf(opt.currentValue).coerceAtLeast(0)
                AlertDialog.Builder(this)
                    .setTitle(opt.description)
                    .setSingleChoiceItems(opt.allowedValues.toTypedArray(), currentIdx) { choiceDlg, valIdx ->
                        executionEngine.setCoreOption(opt.key, opt.allowedValues[valIdx])
                        choiceDlg.dismiss()
                        Toast.makeText(this, "${opt.description} → ${opt.allowedValues[valIdx]}", Toast.LENGTH_SHORT).show()
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun openControllerMappingDialog() {
        val profile = inputManager.getActiveProfile()
        val connected = inputManager.listConnectedGamepads()
        val buttons = RetroPadButton.entries
        val reverseMap = profile.keyMap.entries.groupBy({ it.value }, { it.key })

        val labels = buildList {
            add("Connected gamepads: ${if (connected.isEmpty()) "None" else connected.joinToString { it.name }}")
            buttons.forEach { btn ->
                val keys = reverseMap[btn].orEmpty().joinToString(", ") { KeyEvent.keyCodeToString(it).removePrefix("KEYCODE_") }
                add("Remap ${btn.label} (${btn.name}) → ${keys.ifBlank { "Unmapped" }}")
            }
            add("Reset Mapping to Default")
        }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle("Controller Profile: ${profile.name}")
            .setItems(labels) { _, index ->
                if (index == 0) return@setItems
                if (index == labels.lastIndex) {
                    inputManager.resetActiveProfileToDefaults()
                    Toast.makeText(this, "Controller mapping reset to defaults.", Toast.LENGTH_SHORT).show()
                } else {
                    val targetBtn = buttons[index - 1]
                    promptKeyCapture(profile.id, targetBtn)
                }
            }
            .setNegativeButton("Done", null)
            .show()
    }

    private fun promptKeyCapture(profileId: String, button: RetroPadButton) {
        awaitingRebindButton = button
        val captureDlg = Dialog(this).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = SurfaceStyle.rounded(
                this@LibretroGameActivity,
                ContextCompat.getColor(this@LibretroGameActivity, R.color.cw_surface),
                accentColor,
                1.5f,
                16f
            )
            setPadding(20.dp(this@LibretroGameActivity), 20.dp(this@LibretroGameActivity), 20.dp(this@LibretroGameActivity), 16.dp(this@LibretroGameActivity))
        }
        box.addView(TextView(this).apply {
            text = "Press any controller or keyboard button to assign to ${button.name} (${button.label})…"
            typeface = fonts.bodyBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(ContextCompat.getColor(this@LibretroGameActivity, R.color.cw_ink))
        })
        captureDlg.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN && keyCode != KeyEvent.KEYCODE_BACK) {
                inputManager.bindKeyToButton(profileId, keyCode, button)
                awaitingRebindButton = null
                captureDlg.dismiss()
                Toast.makeText(
                    this,
                    "Bound ${KeyEvent.keyCodeToString(keyCode).removePrefix("KEYCODE_")} → ${button.name}",
                    Toast.LENGTH_SHORT
                ).show()
                true
            } else {
                false
            }
        }
        captureDlg.setOnDismissListener { awaitingRebindButton = null }
        captureDlg.setContentView(box)
        rebindPromptDialog = captureDlg
        captureDlg.show()
    }

    private fun resumeFromPause() {
        pauseDialog?.dismiss()
        pauseDialog = null
        executionEngine.resume()
        enterImmersiveMode()
    }

    private fun showFatalErrorDialog(message: String) {
        if (isFinishing || isDestroyed) return
        AlertDialog.Builder(this)
            .setTitle("Libretro Runtime")
            .setMessage(message)
            .setPositiveButton("Close") { _, _ -> shutdownAndFinish() }
            .setCancelable(false)
            .show()
    }

    private fun recordPlaytimeOnce() {
        if (sessionRecorded || sessionStartedAtMs <= 0L || gameUri.isBlank()) return
        sessionRecorded = true
        val elapsed = executionEngine.sessionDurationMs()
        if (elapsed > 0L) {
            GameStatsStore.recordSession(
                context = applicationContext,
                gameUri = gameUri,
                gameTitle = gameTitle,
                startedAtMs = sessionStartedAtMs,
                durationMs = elapsed
            )
        }
    }

    private fun shutdownAndFinish() {
        recordPlaytimeOnce()
        executionEngine.stopAndJoin()
        finish()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (awaitingRebindButton != null) {
            return super.dispatchKeyEvent(event)
        }
        if (event.keyCode == KeyEvent.KEYCODE_BUTTON_MODE || event.keyCode == KeyEvent.KEYCODE_MENU) {
            if (event.action == KeyEvent.ACTION_DOWN) openPauseMenu()
            return true
        }
        if (pauseDialog?.isShowing != true && inputManager.handleKeyEvent(event)) {
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean {
        if (pauseDialog?.isShowing != true && inputManager.handleMotionEvent(ev)) {
            return true
        }
        return super.dispatchGenericMotionEvent(ev)
    }

    override fun onResume() {
        super.onResume()
        glSurfaceView.onResume()
        if (pauseDialog?.isShowing != true) {
            executionEngine.resume()
        }
        enterImmersiveMode()
    }

    override fun onPause() {
        if (this::executionEngine.isInitialized) {
            executionEngine.pause()
        }
        if (this::glSurfaceView.isInitialized) {
            glSurfaceView.onPause()
        }
        super.onPause()
    }

    override fun onDestroy() {
        pauseDialog?.dismiss()
        rebindPromptDialog?.dismiss()
        recordPlaytimeOnce()
        if (this::inputManager.isInitialized) inputManager.unregisterListener()
        if (this::executionEngine.isInitialized) executionEngine.stopAndJoin()
        stagingExecutor.shutdownNow()
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    private fun enterImmersiveMode() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.insetsController?.let { ctl ->
                ctl.hide(WindowInsets.Type.systemBars())
                ctl.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            window.decorView.systemUiVisibility =
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_FULLSCREEN
        }
    }

    companion object {
        const val EXTRA_GAME_URI = "extra_libretro_game_uri"
        const val EXTRA_GAME_TITLE = "extra_libretro_game_title"
        const val EXTRA_CORE_ID = "extra_libretro_core_id"
        const val EXTRA_CONTENTLESS = "extra_libretro_contentless"
    }
}
