package com.cyndyr.crossworlds.runtime

import android.app.Activity
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import com.cyndyr.crossworlds.data.GameEngine
import java.io.File

/**
 * Immersive runtime activity hosting the game execution surface, staging game files,
 * managing native initialization, surface lifecycle, and input/audio subsystems.
 */
class GameRuntimeActivity : Activity() {

    companion object {
        const val EXTRA_GAME_URI = "extra_game_uri"
        const val EXTRA_GAME_TITLE = "extra_game_title"
        const val EXTRA_GAME_ENGINE = "extra_game_engine"
    }

    private external fun nativeInitRuntime(dataPath: String, savePath: String, engineType: Int): Boolean
    private external fun nativeSetSurface(surface: android.view.Surface)
    private external fun nativeOnPause()
    private external fun nativeOnResume()
    private external fun nativeShutdown()

    private var runtimeInitialized = false
    private var stagedResult: StagedGameResult? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemUI()

        val gameUri = intent.getStringExtra(EXTRA_GAME_URI)
        val gameTitle = intent.getStringExtra(EXTRA_GAME_TITLE) ?: "Game"
        val engineKey = intent.getStringExtra(EXTRA_GAME_ENGINE) ?: GameEngine.GAMEMAKER.storageKey
        val engine = GameEngine.fromStorageKey(engineKey)

        if (gameUri.isNullOrBlank()) {
            finish()
            return
        }

        // 1. Stage game files asynchronously or inline
        stagedResult = GameRuntimeStaging.stageGameFiles(this, gameUri, engine)
        val staged = stagedResult
        if (staged == null) {
            setContentView(FrameLayout(this).apply {
                addView(TextView(this@GameRuntimeActivity).apply {
                    text = "Failed to stage game files for $gameTitle."
                    setTextColor(android.graphics.Color.WHITE)
                    textSize = 16f
                    gravity = android.view.Gravity.CENTER
                })
            })
            return
        }

        // 2. Initialize native runtime with primary data and durable save path
        val engineInt = if (staged.engine == GameEngine.UNITY) 1 else 0
        runtimeInitialized = nativeInitRuntime(staged.primaryDataPath, staged.durableSaveDir.absolutePath, engineInt)

        // 3. Create rendering surface view
        val surfaceView = GameRuntimeSurfaceView(
            context = this,
            onSurfaceReady = { surface ->
                if (runtimeInitialized) {
                    nativeSetSurface(surface)
                }
            },
            onSurfaceChanged = { surface, _, _ ->
                if (runtimeInitialized) {
                    nativeSetSurface(surface)
                }
            },
            onSurfaceDestroyed = {
                // Surface destroyed
            }
        )

        setContentView(surfaceView)
    }

    override fun onResume() {
        super.onResume()
        hideSystemUI()
        if (runtimeInitialized) {
            nativeOnResume()
        }
    }

    override fun onPause() {
        super.onPause()
        if (runtimeInitialized) {
            nativeOnPause()
        }
    }

    override fun onDestroy() {
        if (runtimeInitialized) {
            nativeShutdown()
            runtimeInitialized = false
        }
        stagedResult?.stagedDir?.deleteRecursively()
        super.onDestroy()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        return GameRuntimeInput.handleTouchEvent(event) || super.onTouchEvent(event)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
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
