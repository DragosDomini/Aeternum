package net.perfectdreams.butterscotch.android

/**
 * Crossworlds JNI bridge for the Butterscotch Android runtime.
 *
 * Render-side methods must only be called from the thread
 * that owns the EGL context.
 */
object ButterscotchNative {

    const val CONTINUE = 0
    const val SHOULD_EXIT = 1
    const val CONTINUE_NO_SWAP = 2

    @Volatile
    var isLibraryLoaded: Boolean = false
        private set

    @Volatile
    var isNativeInitialized: Boolean = false
        private set

    @Volatile
    var loadError: String? = null
        private set

    init {
        ensureLoaded()
    }

    @Synchronized
    fun ensureLoaded(): Boolean {
        if (!isLibraryLoaded) {
            try {
                System.loadLibrary("butterscotch")
                isLibraryLoaded = true
                loadError = null
            } catch (t: Throwable) {
                loadError = t.message ?: t::class.java.simpleName
                return false
            }
        }
        if (!isNativeInitialized) {
            try {
                init()
                isNativeInitialized = true
                loadError = null
            } catch (t: Throwable) {
                loadError = t.message ?: t::class.java.simpleName
                return false
            }
        }
        return true
    }

    // Native initialization
    external fun init()

    // Diagnostics (non-breaking additions)
    external fun getLastError(): String?
    external fun isAudioInitialized(): Boolean
    external fun getAudioInitError(): Int
    external fun getNativeDiagnosticLogs(): String?
    external fun isGraphicsInitialized(): Boolean

    // DataWin inspection
    external fun dataWinParseLight(wadPath: String): Long
    external fun dataWinFree(handle: Long)
    external fun dataWinName(handle: Long): String?
    external fun dataWinDisplayName(handle: Long): String?
    external fun dataWinWadVersion(handle: Long): Int
    external fun dataWinGmsVersion(handle: Long): String
    external fun dataWinDetectedGmsVersion(handle: Long): String

    // Runner lifecycle
    external fun startRunner(
        dataWinPath: String,
        savesPath: String,
        osType: Int,
        hostFramebuffer: Int
    ): Boolean

    external fun stopRunner()
    external fun suspendAudio()
    external fun resumeAudio()
    external fun setAudioMuted(muted: Boolean)
    external fun setAudioVolume(volume: Float)

    // Rendering
    external fun beginFrame()

    external fun stepAndDraw(
        winW: Int,
        winH: Int,
        deltaTimeSeconds: Float
    ): Int

    external fun getViewport(out: IntArray)
    external fun getTargetFrameHz(): Int

    // Keyboard
    external fun onKeyDown(keyCode: Int)
    external fun onKeyUp(keyCode: Int)
    external fun onCharacter(codePoint: Int)

    // Gamepad
    external fun gamepadConnected(device: Int, name: String?)
    external fun gamepadDisconnected(device: Int)
    external fun gamepadButton(
        device: Int,
        button: Int,
        isDown: Boolean
    )
    external fun gamepadAxis(
        device: Int,
        axis: Int,
        value: Float
    )

    // Game controls
    external fun setNormalizedCursorPosition(x: Float, y: Float)
    external fun setMouseButtonState(button: Int, down: Boolean)
    external fun setWidescreenHackAspectRatio(aspectRatio: Float)
    external fun setFreeCamera(panX: Float, panY: Float, zoom: Float)

    // Rooms
    external fun getRoomCount(): Int
    external fun getRoomName(roomIndex: Int): String
    external fun gotoRoom(roomIndex: Int)

    // Runtime information
    external fun getRunningDataWinHandle(): Long
    external fun getRunnerFrameCount(): Long

    // Profiler
    external fun isProfilerEnabled(): Boolean
    external fun setProfilerEnabled(enabled: Boolean)
    external fun getProfilerStartedAtFrame(): Long
    external fun getProfilerEntriesCount(): Long
    external fun getProfilerEntryKey(index: Long): String
    external fun getProfilerEntryNanos(index: Long): Long
    external fun getProfilerEntryOps(index: Long): Long

    // Native-to-Kotlin callbacks.
    // These names and signatures must match the C JNI implementation.

    @JvmStatic
    fun onTitleChanged(title: String) {
        currentTitle = title
    }

    @JvmStatic
    fun onGameSizeChanged(width: Int, height: Int) {
        currentGameWidth = width
        currentGameHeight = height
    }

    @Volatile
    var currentTitle: String? = null
        private set

    @Volatile
    var currentGameWidth: Int = 0
        private set

    @Volatile
    var currentGameHeight: Int = 0
        private set
}
