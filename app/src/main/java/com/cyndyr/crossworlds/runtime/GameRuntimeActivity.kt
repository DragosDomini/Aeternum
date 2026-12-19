
package com.cyndyr.crossworlds.runtime

import android.app.Activity
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import com.cyndyr.crossworlds.data.GameEngine
import net.perfectdreams.butterscotch.android.ButterscotchRenderController

/**
 * Hosts the Butterscotch Android runtime.
 *
 * Game files are staged by the existing GameRuntimeStaging implementation.
 * EGL and native runner lifecycle are owned by ButterscotchRenderController.
 */
class GameRuntimeActivity : Activity() {

    companion object {
        const val EXTRA_GAME_URI = "extra_game_uri"
        const val EXTRA_GAME_TITLE = "extra_game_title"
        const val EXTRA_GAME_ENGINE = "extra_game_engine"
    }

    private var renderController: ButterscotchRenderController? = null
    private var stagedResult: StagedGameResult? = null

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

        // Preserve the existing game staging implementation and behavior.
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

        // Create the native runtime controller.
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

        // Connect input handling to the new native controller.
        GameRuntimeInput.attach(renderController!!)

        // Create the Android rendering surface.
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

        setContentView(surfaceView)
    }

    override fun onResume() {
        super.onResume()
        hideSystemUI()
        renderController?.resume()
    }

    override fun onPause() {
        renderController?.pause()
        super.onPause()
    }

    override fun onDestroy() {
        GameRuntimeInput.detach()

        renderController?.shutdown()
        renderController = null

        stagedResult?.stagedDir?.deleteRecursively()
        stagedResult = null

        super.onDestroy()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        return GameRuntimeInput.handleTouchEvent(event)
            || super.onTouchEvent(event)
    }

    override fun onKeyDown(
        keyCode: Int,
        event: KeyEvent
    ): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            finish()
            return true
        }

        return GameRuntimeInput.handleKeyEvent(event)
            || super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(
        keyCode: Int,
        event: KeyEvent
    ): Boolean {
        return GameRuntimeInput.handleKeyEvent(event)
            || super.onKeyUp(keyCode, event)
    }

    override fun onGenericMotionEvent(
        event: MotionEvent
    ): Boolean {
        return GameRuntimeInput.handleGenericMotionEvent(event)
            || super.onGenericMotionEvent(event)
    }

    private fun showRuntimeMessage(message: String) {
        setContentView(
            FrameLayout(this).apply {
                addView(
                    TextView(this@GameRuntimeActivity).apply {
                        text = message
                        setTextColor(android.graphics.Color.WHITE)
                        textSize = 16f
                        gravity = android.view.Gravity.CENTER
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

