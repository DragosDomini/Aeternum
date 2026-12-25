package net.perfectdreams.butterscotch.android

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.util.Log
import android.view.Surface

/**
 * Owns the EGL display, ES3 context, and Android window surface.
 *
 * Every method must be called from the same thread.
 * The context is preserved when the window surface is detached.
 */
internal class ButterscotchEGL {

    companion object {
        private const val TAG = "AeternumEGL"
        private const val EGL_OPENGL_ES3_BIT = 0x0040
    }

    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var config: EGLConfig? = null
    private var context: EGLContext = EGL14.EGL_NO_CONTEXT
    private var surface: EGLSurface = EGL14.EGL_NO_SURFACE

    var width: Int = 1
        private set

    var height: Int = 1
        private set

    val hasSurface: Boolean
        get() = surface != EGL14.EGL_NO_SURFACE

    val hasContext: Boolean
        get() = context != EGL14.EGL_NO_CONTEXT

    private fun initOnce(): Boolean {
        if (hasContext) return true

        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)

        if (display == EGL14.EGL_NO_DISPLAY) {
            Log.e(TAG, "eglGetDisplay failed")
            return false
        }

        val version = IntArray(2)

        if (!EGL14.eglInitialize(display, version, 0, version, 1)) {
            Log.e(TAG, "eglInitialize failed: ${errorString()}")
            display = EGL14.EGL_NO_DISPLAY
            return false
        }

        val configAttributes = intArrayOf(
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
            EGL14.EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT,
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_DEPTH_SIZE, 0,
            EGL14.EGL_STENCIL_SIZE, 0,
            EGL14.EGL_NONE
        )

        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)

        if (!EGL14.eglChooseConfig(
                display,
                configAttributes,
                0,
                configs,
                0,
                1,
                count,
                0
            ) || count[0] < 1
        ) {
            Log.e(TAG, "eglChooseConfig failed: ${errorString()}")
            teardown()
            return false
        }

        config = configs[0]

        val contextAttributes = intArrayOf(
            EGL14.EGL_CONTEXT_CLIENT_VERSION, 3,
            EGL14.EGL_NONE
        )

        context = EGL14.eglCreateContext(
            display,
            config,
            EGL14.EGL_NO_CONTEXT,
            contextAttributes,
            0
        )

        if (!hasContext) {
            Log.e(TAG, "eglCreateContext failed: ${errorString()}")
            teardown()
            return false
        }

        Log.i(TAG, "Created EGL ES3 context")
        return true
    }

    /**
     * Creates and binds a window surface.
     * Call this on the render thread.
     */
    fun bindWindow(androidSurface: Surface): Boolean {
        if (!androidSurface.isValid) {
            Log.e(TAG, "Cannot bind an invalid Android surface")
            return false
        }

        if (!initOnce()) return false

        if (hasSurface) {
            Log.e(TAG, "A window surface is already bound")
            return false
        }

        val attributes = intArrayOf(EGL14.EGL_NONE)

        surface = EGL14.eglCreateWindowSurface(
            display,
            config,
            androidSurface,
            attributes,
            0
        )

        if (!hasSurface) {
            Log.e(TAG, "eglCreateWindowSurface failed: ${errorString()}")
            surface = EGL14.EGL_NO_SURFACE
            return false
        }

        if (!EGL14.eglMakeCurrent(display, surface, surface, context)) {
            Log.e(TAG, "eglMakeCurrent failed: ${errorString()}")
            EGL14.eglDestroySurface(display, surface)
            surface = EGL14.EGL_NO_SURFACE
            return false
        }

        val dimensions = IntArray(1)
        val heights = IntArray(1)

        EGL14.eglQuerySurface(
            display, surface, EGL14.EGL_WIDTH, dimensions, 0
        )
        EGL14.eglQuerySurface(
            display, surface, EGL14.EGL_HEIGHT, heights, 0
        )

        width = dimensions[0].coerceAtLeast(1)
        height = heights[0].coerceAtLeast(1)

        Log.i(TAG, "Bound EGL surface: ${width}x${height}")
        return true
    }

    /**
     * Updates cached surface dimensions when Android resizes the existing SurfaceView
     * (e.g., orientation change or split-screen resize).
     * Authoritative new dimensions take precedence over stale EGL query attributes.
     */
    fun updateSize(newWidth: Int, newHeight: Int) {
        if (newWidth > 0 && newHeight > 0) {
            width = newWidth
            height = newHeight
            return
        }
        if (hasSurface && display != EGL14.EGL_NO_DISPLAY) {
            val w = IntArray(1)
            val h = IntArray(1)
            val okW = EGL14.eglQuerySurface(display, surface, EGL14.EGL_WIDTH, w, 0)
            val okH = EGL14.eglQuerySurface(display, surface, EGL14.EGL_HEIGHT, h, 0)
            if (okW && okH && w[0] > 0 && h[0] > 0) {
                width = w[0]
                height = h[0]
            }
        }
    }

    /**
     * Rebinds the EGL window surface on orientation or dimension change, ensuring the
     * underlying native ANativeWindow buffer matches the current screen geometry
     * without resetting the EGL context, shaders, or textures.
     */
    fun rebindWindow(androidSurface: Surface, newWidth: Int, newHeight: Int): Boolean {
        if (!androidSurface.isValid) {
            updateSize(newWidth, newHeight)
            return false
        }
        unbindWindow()
        val ok = bindWindow(androidSurface)
        if (newWidth > 0 && newHeight > 0) {
            width = newWidth
            height = newHeight
        }
        return ok
    }

    /**
     * Detaches and destroys the window surface.
     * The EGL context remains available for the next surface.
     */
    fun unbindWindow() {
        if (!hasSurface) return

        EGL14.eglMakeCurrent(
            display,
            EGL14.EGL_NO_SURFACE,
            EGL14.EGL_NO_SURFACE,
            EGL14.EGL_NO_CONTEXT
        )

        EGL14.eglDestroySurface(display, surface)
        surface = EGL14.EGL_NO_SURFACE

        Log.i(TAG, "Window surface detached")
    }

    /**
     * Presents the rendered frame.
     */
    fun swapBuffers(): Boolean {
        if (!hasSurface) return false

        if (EGL14.eglSwapBuffers(display, surface)) {
            return true
        }

        val error = EGL14.eglGetError()

        if (error == EGL14.EGL_BAD_SURFACE ||
            error == EGL14.EGL_BAD_NATIVE_WINDOW
        ) {
            Log.w(TAG, "Window surface is no longer valid")
        } else {
            Log.e(TAG, "eglSwapBuffers failed: 0x${error.toString(16)}")
        }

        return false
    }

    /**
     * Destroys the EGL surface, context, and display.
     */
    fun teardown() {
        if (display != EGL14.EGL_NO_DISPLAY) {
            if (hasSurface) {
                unbindWindow()
            }

            if (hasContext) {
                EGL14.eglDestroyContext(display, context)
                context = EGL14.EGL_NO_CONTEXT
            }

            EGL14.eglTerminate(display)
            display = EGL14.EGL_NO_DISPLAY
        }

        config = null
        width = 1
        height = 1

        Log.i(TAG, "EGL teardown complete")
    }

    private fun errorString(): String {
        return "0x${EGL14.eglGetError().toString(16)}"
    }
}
