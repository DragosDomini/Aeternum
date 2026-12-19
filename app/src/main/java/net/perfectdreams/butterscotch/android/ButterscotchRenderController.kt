
package net.perfectdreams.butterscotch.android

import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import android.view.Surface
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Owns the Butterscotch render thread, EGL context and native runner.
 *
 * All EGL and rendering JNI calls are performed on one dedicated thread.
 */
internal class ButterscotchRenderController(
    private val dataWinPath: String,
    private val savesPath: String,
    private val onRuntimeError: (String) -> Unit = {}
) {

    companion object {
        private const val TAG = "CrossworldsRuntime"
        private const val OS_ANDROID = 4
        private const val DEFAULT_FPS = 60
        private const val MAX_DELTA_SECONDS = 0.1f
    }

    private val renderThread = HandlerThread("Crossworlds-Render")
    private val mainHandler = Handler(Looper.getMainLooper())
    private val inputQueue = ConcurrentLinkedQueue<() -> Unit>()

    private lateinit var handler: Handler
    private var egl: ButterscotchEGL? = null

    @Volatile
    private var closed = false

    @Volatile
    private var paused = false

    // These fields are owned exclusively by the render thread.
    private var runnerStarted = false
    private var rendering = false
    private var lastFrameNanos = 0L

    private val frameTask = object : Runnable {
        override fun run() {
            renderFrame()
        }
    }

    init {
        renderThread.start()
        handler = Handler(renderThread.looper)
    }

    /**
     * Called when Android creates a usable SurfaceView surface.
     */
    fun surfaceAvailable(surface: Surface) {
        if (closed) return

        handler.post {
            if (closed) return@post

            val currentEgl = egl ?: ButterscotchEGL().also {
                egl = it
            }

            if (currentEgl.hasSurface) {
                Log.w(TAG, "Surface already attached")
                return@post
            }

            if (!currentEgl.bindWindow(surface)) {
                reportError("Could not create the Android EGL rendering surface.")
                return@post
            }

            if (!runnerStarted) {
                val started = try {
                    ButterscotchNative.startRunner(
                        dataWinPath,
                        savesPath,
                        OS_ANDROID,
                        0
                    )
                } catch (error: Exception) {
                    Log.e(TAG, "Native runner startup failed", error)
                    false
                }

                if (!started) {
                    currentEgl.unbindWindow()
                    reportError(
                        "Butterscotch could not start this game. Check the game files and native runtime logs."
                    )
                    return@post
                }

                runnerStarted = true
                Log.i(TAG, "Native game runner started")
            }

            lastFrameNanos = 0L
            rendering = true

            if (!paused) {
                scheduleFrame(0L)
            }
        }
    }

    /**
     * Called when Android destroys its rendering surface.
     *
     * The native renderer is destroyed before EGL loses its current context.
     */
    fun surfaceDestroyed() {
        runSynchronously {
            rendering = false
            handler.removeCallbacks(frameTask)

            if (runnerStarted) {
                stopNativeRunner()
            }

            egl?.unbindWindow()
            lastFrameNanos = 0L
        }
    }

    /**
     * Surface size changes are handled by EGL when a new window surface
     * is attached. This callback is intentionally lightweight.
     */
    fun surfaceSizeChanged(width: Int, height: Int) {
        Log.d(TAG, "Surface size changed: ${width}x${height}")
    }

    fun pause() {
        if (closed) return

        handler.post {
            if (closed || paused) return@post

            paused = true
            rendering = false
            handler.removeCallbacks(frameTask)

            if (runnerStarted) {
                try {
                    ButterscotchNative.suspendAudio()
                } catch (error: Exception) {
                    Log.e(TAG, "Could not suspend native audio", error)
                }
            }

            Log.i(TAG, "Runtime paused")
        }
    }

    fun resume() {
        if (closed) return

        handler.post {
            if (closed || !paused) return@post

            paused = false

            if (runnerStarted) {
                try {
                    ButterscotchNative.resumeAudio()
                } catch (error: Exception) {
                    Log.e(TAG, "Could not resume native audio", error)
                }
            }

            if (egl?.hasSurface == true && runnerStarted) {
                rendering = true
                lastFrameNanos = 0L
                scheduleFrame(0L)
            }

            Log.i(TAG, "Runtime resumed")
        }
    }

    /**
     * Queue keyboard input for processing between beginFrame and stepAndDraw.
     */
    fun keyDown(keyCode: Int) {
        queueInput {
            ButterscotchNative.onKeyDown(keyCode)
        }
    }

    fun keyUp(keyCode: Int) {
        queueInput {
            ButterscotchNative.onKeyUp(keyCode)
        }
    }

    fun character(codePoint: Int) {
        queueInput {
            ButterscotchNative.onCharacter(codePoint)
        }
    }

    /**
     * Queue normalized mouse/touch position.
     * Coordinates must be in the range 0.0 to 1.0.
     */
    fun cursorPosition(x: Float, y: Float) {
        queueInput {
            ButterscotchNative.setNormalizedCursorPosition(
                x.coerceIn(0f, 1f),
                y.coerceIn(0f, 1f)
            )
        }
    }

    fun mouseButton(button: Int, down: Boolean) {
        queueInput {
            ButterscotchNative.setMouseButtonState(button, down)
        }
    }

    /**
     * Native gamepad slots are 0 through 15.
     */
    fun gamepadConnected(slot: Int, name: String?) {
        queueInput {
            ButterscotchNative.gamepadConnected(slot, name)
        }
    }

    fun gamepadDisconnected(slot: Int) {
        queueInput {
            ButterscotchNative.gamepadDisconnected(slot)
        }
    }

    fun gamepadButton(slot: Int, button: Int, down: Boolean) {
        queueInput {
            ButterscotchNative.gamepadButton(slot, button, down)
        }
    }

    /**
     * Native gamepad axes are 0 through 3.
     */
    fun gamepadAxis(slot: Int, axis: Int, value: Float) {
        queueInput {
            ButterscotchNative.gamepadAxis(
                slot,
                axis,
                value.coerceIn(-1f, 1f)
            )
        }
    }

    private fun queueInput(action: () -> Unit) {
        if (closed) return
        inputQueue.add(action)
    }

    private fun renderFrame() {
        if (closed || paused || !rendering || !runnerStarted) {
            return
        }

        val currentEgl = egl

        if (currentEgl == null || !currentEgl.hasSurface) {
            rendering = false
            return
        }

        val now = System.nanoTime()

        val deltaSeconds = if (lastFrameNanos == 0L) {
            1f / DEFAULT_FPS
        } else {
            ((now - lastFrameNanos) / 1_000_000_000.0)
                .toFloat()
                .coerceIn(0f, MAX_DELTA_SECONDS)
        }

        lastFrameNanos = now

        try {
            // Clear one-frame input flags first.
            ButterscotchNative.beginFrame()

            // Apply queued input after beginFrame so presses aren't erased.
            while (true) {
                val input = inputQueue.poll() ?: break
                input.invoke()
            }

            val result = ButterscotchNative.stepAndDraw(
                currentEgl.width,
                currentEgl.height,
                deltaSeconds
            )

            when (result) {
                ButterscotchNative.CONTINUE -> {
                    if (!currentEgl.swapBuffers()) {
                        rendering = false
                        stopNativeRunner()
                        currentEgl.unbindWindow()
                        reportError("The Android rendering surface stopped presenting frames.")
                        return
                    }
                }

                ButterscotchNative.CONTINUE_NO_SWAP -> {
                    // Native room transition: deliberately do not swap.
                }

                ButterscotchNative.SHOULD_EXIT -> {
                    rendering = false
                    stopNativeRunner()
                    reportError("The game has exited.")
                    return
                }

                else -> {
                    Log.w(TAG, "Unknown native frame result: $result")
                }
            }

            scheduleNextFrame(now)

        } catch (error: Exception) {
            Log.e(TAG, "Native rendering failed", error)

            rendering = false
            stopNativeRunner()
            currentEgl.unbindWindow()

            reportError(
                "The game encountered a rendering error: ${error.message ?: "Unknown error"}"
            )
        }
    }

    private fun scheduleNextFrame(frameStartNanos: Long) {
        if (closed || paused || !rendering) return

        val targetHz = try {
            ButterscotchNative.getTargetFrameHz()
                .takeIf { it > 0 }
                ?.coerceIn(1, 240)
                ?: DEFAULT_FPS
        } catch (error: Exception) {
            DEFAULT_FPS
        }

        val frameDurationNanos = 1_000_000_000L / targetHz
        val elapsedNanos = System.nanoTime() - frameStartNanos
        val remainingNanos = (frameDurationNanos - elapsedNanos).coerceAtLeast(0L)
        val delayMillis = remainingNanos / 1_000_000L

        scheduleFrame(delayMillis)
    }

    private fun scheduleFrame(delayMillis: Long) {
        if (!closed && !paused && rendering) {
            handler.postDelayed(frameTask, delayMillis)
        }
    }

    private fun stopNativeRunner() {
        if (!runnerStarted) return

        try {
            ButterscotchNative.stopRunner()
            Log.i(TAG, "Native runner stopped")
        } catch (error: Exception) {
            Log.e(TAG, "Native runner shutdown failed", error)
        }

        runnerStarted = false
        inputQueue.clear()
    }

    private fun reportError(message: String) {
        mainHandler.post {
            if (!closed) {
                onRuntimeError(message)
            }
        }
    }

    /**
     * Runs a lifecycle operation on the EGL-owning thread and waits for it.
     */
    private fun runSynchronously(action: () -> Unit) {
        if (closed) return

        if (Thread.currentThread() === renderThread) {
            action()
            return
        }

        val latch = CountDownLatch(1)

        handler.post {
            try {
                action()
            } catch (error: Exception) {
                Log.e(TAG, "Render-thread lifecycle operation failed", error)
            } finally {
                latch.countDown()
            }
        }

        if (!latch.await(5, TimeUnit.SECONDS)) {
            Log.e(TAG, "Timed out waiting for render thread")
        }
    }

    /**
     * Final shutdown. Native renderer cleanup happens before EGL teardown.
     */
    fun shutdown() {
        if (closed) return

        val latch = CountDownLatch(1)

        handler.post {
            try {
                rendering = false
                handler.removeCallbacks(frameTask)

                if (runnerStarted) {
                    stopNativeRunner()
                }

                egl?.teardown()
                egl = null

                inputQueue.clear()
                Log.i(TAG, "Runtime controller shut down")

            } catch (error: Exception) {
                Log.e(TAG, "Runtime shutdown failed", error)
            } finally {
                closed = true
                latch.countDown()
            }
        }

        if (!latch.await(5, TimeUnit.SECONDS)) {
            Log.e(TAG, "Timed out during runtime shutdown")
        }

        renderThread.quitSafely()
    }
}

