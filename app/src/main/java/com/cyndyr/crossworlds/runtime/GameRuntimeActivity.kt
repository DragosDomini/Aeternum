package com.cyndyr.crossworlds.runtime

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.TextView
import android.widget.Toast
import com.cyndyr.crossworlds.data.GameEngine
import net.perfectdreams.butterscotch.android.ButterscotchRenderController

class GameRuntimeActivity : Activity() {

    companion object {
        const val EXTRA_GAME_URI = "extra_game_uri"
        const val EXTRA_GAME_TITLE = "extra_game_title"
        const val EXTRA_GAME_ENGINE = "extra_game_engine"
    }

    private var renderController: ButterscotchRenderController? = null
    private var stagedResult: StagedGameResult? = null

    private val pressedVirtualKeys = mutableSetOf<Int>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemUI()

        val gameUri = intent.getStringExtra(EXTRA_GAME_URI)
        val gameTitle = intent.getStringExtra(EXTRA_GAME_TITLE) ?: "Game"
        val engineKey = intent.getStringExtra(EXTRA_GAME_ENGINE)
            ?: GameEngine.GAMEMAKER.storageKey

        val engine = GameEngine.fromStorageKey(engineKey)

        if (gameUri.isNullOrBlank()) {
            finish()
            return
        }

        // Keep the existing staging implementation unchanged.
        stagedResult = GameRuntimeStaging.stageGameFiles(
            this,
            gameUri,
            engine
        )

        val staged = stagedResult

        if (staged == null) {
            showRuntimeMessage("Failed to stage game files for $gameTitle.")
            return
        }

        renderController = ButterscotchRenderController(
            dataWinPath = staged.primaryDataPath,
            savesPath = staged.durableSaveDir.absolutePath,
            onRuntimeError = { message ->
                if (!isFinishing && !isDestroyed) {
                    Toast.makeText(
                        this,
                        message,
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        )

        GameRuntimeInput.attach(renderController!!)

        val surfaceView = GameRuntimeSurfaceView(
            context = this,
            onSurfaceReady = { surface ->
                renderController?.surfaceAvailable(surface)
            },
            onSurfaceChanged = { surface, width, height ->
                renderController?.surfaceSizeChanged(width, height)
            },
            onSurfaceDestroyed = {
                renderController?.surfaceDestroyed()
            }
        )

        // The game surface is the bottom layer.
        val root = FrameLayout(this)

        root.addView(
            surfaceView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        // Virtual controls are independent views above the game surface.
        addVirtualControls(root)

        setContentView(root)
    }

    private fun addVirtualControls(root: FrameLayout) {
        val dpad = GridLayout(this).apply {
            columnCount = 3
            rowCount = 3
            alignmentMode = GridLayout.ALIGN_BOUNDS
        }

        addControlButton(dpad, "↑", 38, 0, 1)
        addControlButton(dpad, "←", 37, 1, 0)
        addControlButton(dpad, "→", 39, 1, 2)
        addControlButton(dpad, "↓", 40, 2, 1)

        val dpadParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.START
        ).apply {
            setMargins(dp(18), 0, 0, dp(22))
        }

        root.addView(dpad, dpadParams)

        val actions = GridLayout(this).apply {
            columnCount = 2
            rowCount = 2
            alignmentMode = GridLayout.ALIGN_BOUNDS
        }

        addControlButton(actions, "Z", 90, 0, 0)
        addControlButton(actions, "X", 88, 0, 1)
        addControlButton(actions, "C", 67, 1, 0)
        addControlButton(actions, "↵", 13, 1, 1)

        val actionParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.END
        ).apply {
            setMargins(0, 0, dp(22), dp(22))
        }

        root.addView(actions, actionParams)
    }

    private fun addControlButton(
        grid: GridLayout,
        label: String,
        keyCode: Int,
        row: Int,
        column: Int
    ) {
        val button = TextView(this).apply {
            text = label
            textSize = if (label.length > 1) 21f else 24f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            alpha = 0.78f
            isClickable = true
            isFocusable = false
            contentDescription = when (label) {
                "↑" -> "Move up"
                "↓" -> "Move down"
                "←" -> "Move left"
                "→" -> "Move right"
                "Z" -> "Confirm"
                "X" -> "Cancel"
                "C" -> "Menu"
                else -> "Enter"
            }

            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.argb(175, 24, 29, 43))
                setStroke(dp(2), Color.argb(190, 220, 225, 240))
            }

            setOnTouchListener { view, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        view.alpha = 1f
                        pressVirtualKey(keyCode)
                        true
                    }

                    MotionEvent.ACTION_UP,
                    MotionEvent.ACTION_CANCEL -> {
                        view.alpha = 0.78f
                        releaseVirtualKey(keyCode)
                        true
                    }

                    else -> true
                }
            }
        }

        val params = GridLayout.LayoutParams(
            GridLayout.spec(row),
            GridLayout.spec(column)
        ).apply {
            width = dp(58)
            height = dp(58)
            setMargins(dp(3), dp(3), dp(3), dp(3))
        }

        grid.addView(button, params)
    }

    private fun pressVirtualKey(keyCode: Int) {
        if (pressedVirtualKeys.add(keyCode)) {
            renderController?.keyDown(keyCode)
        }
    }

    private fun releaseVirtualKey(keyCode: Int) {
        if (pressedVirtualKeys.remove(keyCode)) {
            renderController?.keyUp(keyCode)
        }
    }

    private fun releaseAllVirtualKeys() {
        pressedVirtualKeys.toList().forEach { keyCode ->
            renderController?.keyUp(keyCode)
        }
        pressedVirtualKeys.clear()
    }

    private fun dp(value: Int): Int {
        return (value * resources.displayMetrics.density).toInt()
    }

    override fun onResume() {
        super.onResume()
        hideSystemUI()
        renderController?.resume()
    }

    override fun onPause() {
        releaseAllVirtualKeys()
        renderController?.pause()
        super.onPause()
    }

    override fun onDestroy() {
        releaseAllVirtualKeys()
        GameRuntimeInput.detach()

        renderController?.shutdown()
        renderController = null

        stagedResult?.stagedDir?.deleteRecursively()
        stagedResult = null

        super.onDestroy()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        return GameRuntimeInput.handleTouchEvent(event) ||
            super.onTouchEvent(event)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            finish()
            return true
        }

        return GameRuntimeInput.handleKeyEvent(event) ||
            super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        return GameRuntimeInput.handleKeyEvent(event) ||
            super.onKeyUp(keyCode, event)
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        return GameRuntimeInput.handleGenericMotionEvent(event) ||
            super.onGenericMotionEvent(event)
    }

    private fun showRuntimeMessage(message: String) {
        setContentView(
            FrameLayout(this).apply {
                addView(
                    TextView(this@GameRuntimeActivity).apply {
                        text = message
                        setTextColor(Color.WHITE)
                        textSize = 16f
                        gravity = Gravity.CENTER
                        setPadding(32, 32, 32, 32)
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
