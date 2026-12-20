package com.cyndyr.crossworlds.runtime

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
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
import com.cyndyr.crossworlds.data.GameEngine
import com.cyndyr.crossworlds.data.SaveManager
import com.cyndyr.crossworlds.ui.AppearanceStore
import net.perfectdreams.butterscotch.android.ButterscotchRenderController
import java.util.concurrent.Executors

class GameRuntimeActivity : Activity() {

    companion object {
        const val EXTRA_GAME_URI = "extra_game_uri"
        const val EXTRA_GAME_TITLE = "extra_game_title"
        const val EXTRA_GAME_ENGINE = "extra_game_engine"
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
    private var accentColor: Int = Color.parseColor("#A78BFA")
    private var hasPhysicalGamepad = false
    private var isPausedByMenu = false
    private val stagingExecutor = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemUI()

        gameUri = intent.getStringExtra(EXTRA_GAME_URI).orEmpty()
        gameTitle = intent.getStringExtra(EXTRA_GAME_TITLE) ?: "Game"
        val engineKey = intent.getStringExtra(EXTRA_GAME_ENGINE) ?: GameEngine.GAMEMAKER.storageKey
        val engine = GameEngine.fromStorageKey(engineKey)

        if (gameUri.isBlank()) {
            finish()
            return
        }

        controllerStore = ControllerStore(this)
        cheatsStore = CheatsStore(this)
        accentColor = AppearanceStore(this).load().accentColor

        showStagingProgressView("Preparing $gameTitle…")
        ButterscotchRuntimeStatus.recordLaunchStart(gameTitle)

        // Stage files off the main UI thread so large Deltarune chapters + mus/ never cause ANRs.
        stagingExecutor.execute {
            // Automatic pre-launch backup if durable saves already exist
            SaveManager.createBackup(applicationContext, gameUri, gameTitle, reason = "pre-launch", isManual = false)

            var lastUpdateMs = 0L
            val staged = GameRuntimeStaging.stageGameFiles(
                context = applicationContext,
                treeUriString = gameUri,
                engine = engine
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
                    ButterscotchRuntimeStatus.recordError("Failed to stage game files for $gameTitle.")
                    showRuntimeMessage("Failed to stage game files for $gameTitle.\nCheck that the folder contains valid GameMaker data files.")
                    return@runOnUiThread
                }
                stagedResult = staged
                startGameView(staged)
            }
        }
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

    private fun startGameView(staged: StagedGameResult) {
        val controller = ButterscotchRenderController(
            dataWinPath = staged.primaryDataPath,
            savesPath = staged.durableSaveDir.absolutePath,
            gameTitle = gameTitle,
            onRuntimeError = { message ->
                if (!isFinishing && !isDestroyed) {
                    Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                }
            }
        )
        renderController = controller
        GameRuntimeInput.attach(controller)

        // Apply saved Cheats/runtime modifiers immediately
        controller.gameSpeedMultiplier = cheatsStore.getGameSpeed()
        controller.applyFreeCamera(0f, 0f, cheatsStore.getCameraZoom())
        val dm = resources.displayMetrics
        controller.applyWidescreen(
            CheatsStore.resolveAspectRatio(cheatsStore.getWidescreenMode(), dm.widthPixels, dm.heightPixels)
        )

        val surfaceView = GameRuntimeSurfaceView(
            context = this,
            onSurfaceReady = { surface -> controller.surfaceAvailable(surface) },
            onSurfaceChanged = { _, width, height ->
                controller.surfaceSizeChanged(width, height)
                controller.applyWidescreen(
                    CheatsStore.resolveAspectRatio(cheatsStore.getWidescreenMode(), width, height)
                )
            },
            onSurfaceDestroyed = { controller.surfaceDestroyed() }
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

        val activeProfile = controllerStore.getActiveProfile(gameUri)
        val gamepadView = VirtualGamepadView(
            context = this,
            accentColor = accentColor,
            onKeyDown = { code -> renderController?.keyDown(code) },
            onKeyUp = { code -> renderController?.keyUp(code) },
            onLayoutEdited = { updated ->
                controllerStore.saveCustomProfile(
                    updated.copy(id = "custom_${gameUri.hashCode()}", name = "$gameTitle Custom")
                )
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

        // Compact floating menu pill in top-right (48dp touch target)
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

        // Optional live FPS / Frame HUD pill (top-left)
        val hud = TextView(this).apply {
            text = "FPS --"
            typeface = Typeface.MONOSPACE
            textSize = 11f
            setTextColor(Color.WHITE)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(Color.argb(175, 14, 16, 21))
                setStroke(dp(1), accentColor)
            }
            visibility = if (cheatsStore.isShowHud()) View.VISIBLE else View.GONE
        }
        hudBadge = hud
        root.addView(
            hud,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.START
            ).apply { setMargins(dp(14), dp(14), 0, 0) }
        )
        controller.onHudUpdate = { fps, fc ->
            if (!isFinishing && !isDestroyed && cheatsStore.isShowHud()) {
                val spd = CheatsStore.formatSpeed(cheatsStore.getGameSpeed())
                hudBadge?.text = "$fps FPS · #$fc · $spd"
            }
        }

        // Edit mode bottom toolbar (hidden until Edit Layout selected)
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

        // Real physical Bluetooth/USB gamepad detection with auto-hide/restore
        GameRuntimeInput.registerDeviceListener(this) { connected, _ ->
            runOnUiThread {
                hasPhysicalGamepad = connected
                applyGamepadVisibility()
            }
        }
        applyGamepadVisibility()
    }

    private fun applyGamepadVisibility() {
        val forceHidden = controllerStore.isForceHideTouch()
        val autoHide = controllerStore.isAutoHideOnPhysical()
        val shouldHide = forceHidden || (autoHide && hasPhysicalGamepad && virtualGamepad?.editMode != true)
        virtualGamepad?.visibility = if (shouldHide) View.GONE else View.VISIBLE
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
                    controllerStore.saveCustomProfile(vg.profile.copy(id = savedId, name = "$gameTitle Custom"))
                    controllerStore.assignProfileToGame(gameUri, savedId)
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
            text = "Size: ${String.format(java.util.Locale.US, "%.2f×", element.scale)}"
            textSize = 14f
        }
        val scaleSeek = SeekBar(this).apply {
            max = 130 // 0.55..1.85
            progress = ((element.scale - 0.55f) * 100f).toInt().coerceIn(0, 130)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    scaleLabel.text = "Size: ${String.format(java.util.Locale.US, "%.2f×", 0.55f + progress / 100f)}"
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
            max = 85 // 15..100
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
                    keyCode = chosenKeyCode,
                    label = chosenLabel,
                    turboEligible = turboEligible
                )
                val updatedList = vg.profile.elements.map { if (it.id == element.id) updatedEl else it }
                vg.profile = vg.profile.copy(elements = updatedList)
                val savedId = "custom_${gameUri.hashCode()}"
                controllerStore.saveCustomProfile(vg.profile.copy(id = savedId, name = "$gameTitle Custom"))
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
        actions.add(
            "Edit Button Layout (Drag)" to {
                vg.visibility = View.VISIBLE
                vg.editMode = true
                editBanner?.visibility = View.VISIBLE
            }
        )
        actions.add("Choose Controller Preset" to { showPresetPicker() })
        actions.add("Turbo Speed (${vg.turboRateHz} Hz)" to { showTurboSpeedDialog() })
        actions.add(
            (if (controllerStore.isForceHideTouch()) "Show Touch Controls" else "Hide Touch Controls") to {
                controllerStore.setForceHideTouch(!controllerStore.isForceHideTouch())
                applyGamepadVisibility()
            }
        )
        actions.add(
            (if (controllerStore.isAutoHideOnPhysical()) "Auto-hide on Gamepad: ON" else "Auto-hide on Gamepad: OFF") to {
                controllerStore.setAutoHideOnPhysical(!controllerStore.isAutoHideOnPhysical())
                applyGamepadVisibility()
            }
        )
        actions.add(
            "Back Up Saves Now" to {
                stagingExecutor.execute {
                    val res = SaveManager.createBackup(applicationContext, gameUri, gameTitle, reason = "manual", isManual = true)
                    runOnUiThread {
                        val msg = when (res) {
                            is com.cyndyr.crossworlds.data.SaveResult.Ok -> "Save backup created."
                            is com.cyndyr.crossworlds.data.SaveResult.Err -> res.message
                        }
                        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        )
        actions.add("Exit Game" to { finish() })

        AlertDialog.Builder(this)
            .setTitle(gameTitle)
            .setItems(actions.map { it.first }.toTypedArray()) { _, which ->
                actions[which].second.invoke()
            }
            .show()
    }

    private fun showCheatsMenu() {
        val ws = cheatsStore.getWidescreenMode()
        val spd = CheatsStore.formatSpeed(cheatsStore.getGameSpeed())
        val zoom = CheatsStore.formatZoom(cheatsStore.getCameraZoom())
        val hudLabel = if (cheatsStore.isShowHud()) "ON" else "OFF"
        val items = arrayOf(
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
                    0 -> showRoomWarpDialog()
                    1 -> showGameSpeedDialog()
                    2 -> showWidescreenDialog()
                    3 -> showCameraZoomDialog()
                    4 -> {
                        val next = !cheatsStore.isShowHud()
                        cheatsStore.setShowHud(next)
                        hudBadge?.visibility = if (next) View.VISIBLE else View.GONE
                    }
                    5 -> {
                        cheatsStore.resetGameplayModifiers()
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

    private fun showRoomWarpDialog() {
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
                addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(320)))
            }
            val dialog = AlertDialog.Builder(this)
                .setTitle("Room Warp (${rooms.size} rooms)")
                .setView(dialogView)
                .setNegativeButton("Cancel", null)
                .create()

            fun renderList(query: String) {
                listContainer.removeAllViews()
                val q = query.trim().lowercase()
                val matches = if (q.isEmpty()) rooms.take(120) else rooms.filter { it.second.lowercase().contains(q) }.take(120)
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
                            if (cheatsStore.isAutoBackupBeforeCheat()) {
                                stagingExecutor.execute {
                                    SaveManager.createBackup(applicationContext, gameUri, gameTitle, reason = "pre-warp", isManual = false)
                                }
                            }
                            renderController?.warpToRoom(idx)
                            Toast.makeText(this@GameRuntimeActivity, "Warped to $name", Toast.LENGTH_SHORT).show()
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
                val spd = 0.25f + bar.progress * 0.25f
                cheatsStore.setGameSpeed(spd)
                renderController?.gameSpeedMultiplier = spd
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
        val currentIdx = modes.indexOf(cheatsStore.getWidescreenMode()).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle("Widescreen Hack")
            .setSingleChoiceItems(labels, currentIdx) { dialog, idx ->
                val chosen = modes[idx]
                cheatsStore.setWidescreenMode(chosen)
                val dm = resources.displayMetrics
                renderController?.applyWidescreen(
                    CheatsStore.resolveAspectRatio(chosen, dm.widthPixels, dm.heightPixels)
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
            text = CheatsStore.formatZoom(current)
            textSize = 16f
            setPadding(0, 0, 0, dp(8))
        }
        val bar = SeekBar(this).apply {
            max = 15
            progress = ((current - 0.5f) / 0.1f).toInt().coerceIn(0, 15)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    label.text = CheatsStore.formatZoom(0.5f + progress * 0.1f)
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        container.addView(label)
        container.addView(bar)
        AlertDialog.Builder(this)
            .setTitle("Free Camera Zoom")
            .setView(container)
            .setPositiveButton("Apply") { _, _ ->
                val zm = 0.5f + bar.progress * 0.1f
                cheatsStore.setCameraZoom(zm)
                renderController?.applyFreeCamera(0f, 0f, zm)
            }
            .setNeutralButton("Reset 1.00×") { _, _ ->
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
                controllerStore.assignProfileToGame(gameUri, chosen.id)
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
            max = 26 // 4..30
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

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onResume() {
        super.onResume()
        hideSystemUI()
        if (!isPausedByMenu) {
            renderController?.resume()
        }
    }

    override fun onPause() {
        virtualGamepad?.releaseAllInputs()
        renderController?.pause()
        super.onPause()
    }

    override fun onDestroy() {
        virtualGamepad?.releaseAllInputs()
        GameRuntimeInput.detach()

        renderController?.shutdown()
        renderController = null

        // Automatic post-clean-exit save & achievement backup (runs quietly off UI thread)
        val uriSnapshot = gameUri
        val titleSnapshot = gameTitle
        if (uriSnapshot.isNotBlank()) {
            stagingExecutor.execute {
                SaveManager.createBackup(applicationContext, uriSnapshot, titleSnapshot, reason = "post-exit", isManual = false)
                if (com.cyndyr.crossworlds.data.AchievementsStore.isAutosaveEnabled(applicationContext)) {
                    com.cyndyr.crossworlds.data.AchievementsStore.createBackupSnapshot(applicationContext, uriSnapshot, titleSnapshot)
                }
            }
        }
        stagingExecutor.shutdown()

        // Keep stagedResult.stagedDir cached for instant re-launches (never deletes durableSaveDir!).
        stagedResult = null

        super.onDestroy()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        return GameRuntimeInput.handleTouchEvent(event) || super.onTouchEvent(event)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            if (virtualGamepad?.editMode == true) {
                virtualGamepad?.editMode = false
                editBanner?.visibility = View.GONE
                applyGamepadVisibility()
                return true
            }
            finish()
            return true
        }
        return GameRuntimeInput.handleKeyEvent(event) || super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        return GameRuntimeInput.handleKeyEvent(event) || super.onKeyUp(keyCode, event)
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        return GameRuntimeInput.handleGenericMotionEvent(event) || super.onGenericMotionEvent(event)
    }

    private fun showRuntimeMessage(message: String) {
        setContentView(
            FrameLayout(this).apply {
                setBackgroundColor(Color.rgb(14, 16, 21))
                addView(
                    TextView(this@GameRuntimeActivity).apply {
                        text = message
                        setTextColor(Color.WHITE)
                        textSize = 15f
                        gravity = Gravity.CENTER
                        setPadding(dp(28), dp(28), dp(28), dp(28))
                    }
                )
            }
        )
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
