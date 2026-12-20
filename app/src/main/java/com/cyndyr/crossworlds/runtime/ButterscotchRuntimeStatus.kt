package com.cyndyr.crossworlds.runtime

import android.content.Context
import android.os.Build
import net.perfectdreams.butterscotch.android.ButterscotchNative
import java.io.File
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale
import java.util.zip.ZipFile

internal data class RuntimeDiagnosticsSnapshot(
    val libraryInstalled: Boolean,
    val libraryLoaded: Boolean,
    val runtimeInitialized: Boolean,
    val gameValidated: Boolean,
    val lastValidatedGame: String?,
    val runtimeLaunched: Boolean,
    val graphicsInitialized: Boolean,
    val audioInitialized: Boolean,
    val audioInitError: Int,
    val responding: Boolean,
    val lastError: String?,
    val lastLaunchTitle: String?,
    val frameCount: Long,
    val logs: List<String>,
    val nativeLogs: List<String> = emptyList()
)

/**
 * Live, honest status and log ring-buffer for the real Butterscotch native runtime.
 * Never fabricates healthy states; probes actual native library state and runtime callbacks.
 */
internal object ButterscotchRuntimeStatus {

    private const val MAX_LOG_LINES = 60
    private val lock = Any()
    private val logBuffer = ArrayDeque<String>(MAX_LOG_LINES)
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    @Volatile var lastValidatedGame: String? = null
    @Volatile var gameValidated: Boolean = false
    @Volatile var runtimeLaunched: Boolean = false
    @Volatile var graphicsInitialized: Boolean = false
    @Volatile var audioInitialized: Boolean = false
    @Volatile var audioInitError: Int = 0
    @Volatile var responding: Boolean = false
    @Volatile var lastError: String? = null
    @Volatile var lastLaunchTitle: String? = null
    @Volatile var lastFrameCount: Long = 0L
    @Volatile private var loggedLoadOutcome: Boolean = false

    fun log(message: String) {
        val stamp = synchronized(lock) { timeFmt.format(Date()) }
        val entry = "[$stamp] $message"
        synchronized(lock) {
            if (logBuffer.size >= MAX_LOG_LINES) {
                logBuffer.removeFirst()
            }
            logBuffer.addLast(entry)
        }
    }

    fun recordValidation(title: String, valid: Boolean, summary: String) {
        lastValidatedGame = "$title ($summary)"
        gameValidated = valid
        log("Validate: $title -> ${if (valid) "OK" else "INVALID"} ($summary)")
    }

    fun recordLaunchStart(title: String) {
        lastLaunchTitle = title
        runtimeLaunched = false
        graphicsInitialized = false
        audioInitialized = false
        audioInitError = 0
        responding = false
        lastError = null
        lastFrameCount = 0L
        log("Launch requested: $title")
    }

    fun recordRunnerStarted(title: String, graphicsOk: Boolean, audioOk: Boolean, audioInitErr: Int = 0) {
        lastLaunchTitle = title
        runtimeLaunched = true
        graphicsInitialized = graphicsOk
        audioInitialized = audioOk
        audioInitError = audioInitErr
        responding = true
        log("Runner started: $title (gfx=$graphicsOk, audio=$audioOk, audioErr=$audioInitErr)")
    }

    fun recordFrame(frameCount: Long) {
        lastFrameCount = frameCount
        if (frameCount > 0L) {
            responding = true
        }
    }

    fun recordStopped(reason: String? = null) {
        runtimeLaunched = false
        responding = false
        if (!reason.isNullOrBlank()) {
            log("Runner stopped: $reason")
        } else {
            log("Runner stopped cleanly")
        }
    }

    fun recordError(message: String) {
        lastError = message
        responding = false
        log("ERROR: $message")
    }

    /**
     * Checks whether libbutterscotch.so is loaded or packaged inside either nativeLibraryDir
     * or uncompressed inside base/split APKs (extractNativeLibs=false on modern Android).
     */
    fun isLibraryPackaged(context: Context): Boolean {
        if (runCatching { ButterscotchNative.isLibraryLoaded }.getOrDefault(false)) {
            return true
        }
        val nativeDir = context.applicationInfo.nativeLibraryDir
        if (!nativeDir.isNullOrBlank() && File(nativeDir, "libbutterscotch.so").exists()) {
            return true
        }
        val apkPaths = buildList {
            context.applicationInfo.sourceDir?.let { add(it) }
            context.applicationInfo.splitSourceDirs?.forEach { add(it) }
        }
        for (apkPath in apkPaths) {
            val found = runCatching {
                ZipFile(apkPath).use { zip ->
                    Build.SUPPORTED_ABIS.any { abi ->
                        zip.getEntry("lib/$abi/libbutterscotch.so") != null
                    }
                }
            }.getOrDefault(false)
            if (found) return true
        }
        return false
    }

    /**
     * Probes and optionally loads ButterscotchNative directly via Android's linker
     * (never gated on nativeLibraryDir file existence).
     */
    fun snapshot(context: Context, attemptLoad: Boolean = false): RuntimeDiagnosticsSnapshot {
        if (attemptLoad) {
            runCatching { ButterscotchNative.ensureLoaded() }
        }
        val loaded = try {
            ButterscotchNative.isLibraryLoaded
        } catch (_: Throwable) {
            false
        }
        val initialized = loaded && runCatching { ButterscotchNative.isNativeInitialized }.getOrDefault(false)
        val packaged = loaded || isLibraryPackaged(context)
        if (attemptLoad && !loggedLoadOutcome) {
            loggedLoadOutcome = true
            when {
                loaded && initialized -> log("Butterscotch native API loaded & initialized (ready)")
                loaded -> log("Butterscotch library loaded, init() reported error: ${ButterscotchNative.loadError ?: "unknown"}")
                !packaged -> log("libbutterscotch.so not found in nativeLibraryDir or APK archives")
                else -> log("Failed to load libbutterscotch.so: ${ButterscotchNative.loadError ?: "unknown"}")
            }
        }
        val nativeErr = if (loaded) runCatching { ButterscotchNative.getLastError() }.getOrNull() else ButterscotchNative.loadError
        val effectiveError = lastError ?: nativeErr
        val liveGfx = if (runtimeLaunched && loaded) {
            runCatching { ButterscotchNative.isGraphicsInitialized() }.getOrDefault(graphicsInitialized)
        } else {
            graphicsInitialized
        }
        val liveAudio = if (runtimeLaunched && loaded) {
            runCatching { ButterscotchNative.isAudioInitialized() }.getOrDefault(audioInitialized)
        } else {
            audioInitialized
        }
        val liveAudioErr = if (runtimeLaunched && loaded) {
            runCatching { ButterscotchNative.getAudioInitError() }.getOrDefault(audioInitError)
        } else {
            audioInitError
        }
        val nativeDiagLines = if (loaded) {
            runCatching { ButterscotchNative.getNativeDiagnosticLogs() }
                .getOrNull()
                ?.lines()
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                .orEmpty()
        } else {
            emptyList()
        }
        val logsCopy = synchronized(lock) { logBuffer.toList() }
        return RuntimeDiagnosticsSnapshot(
            libraryInstalled = packaged,
            libraryLoaded = loaded,
            runtimeInitialized = initialized,
            gameValidated = gameValidated,
            lastValidatedGame = lastValidatedGame,
            runtimeLaunched = runtimeLaunched,
            graphicsInitialized = liveGfx,
            audioInitialized = liveAudio,
            audioInitError = liveAudioErr,
            responding = responding,
            lastError = effectiveError,
            lastLaunchTitle = lastLaunchTitle,
            frameCount = lastFrameCount,
            logs = logsCopy,
            nativeLogs = nativeDiagLines
        )
    }

    fun formatDiagnosticsText(context: Context): String {
        val s = snapshot(context, attemptLoad = false)
        return buildString {
            appendLine("Crossworlds — Butterscotch Runtime Diagnostics")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, API ${Build.VERSION.SDK_INT})")
            appendLine("Supported ABIs: ${Build.SUPPORTED_ABIS.joinToString(", ")}")
            appendLine("Library packaged (libbutterscotch.so): ${if (s.libraryInstalled) "Yes" else "No"}")
            appendLine("Library loaded: ${if (s.libraryLoaded) "Yes" else "No"}")
            appendLine("Runtime initialized: ${if (s.runtimeInitialized) "Yes" else "No"}")
            appendLine("Game validated: ${if (s.gameValidated) "Yes" else "No"}${s.lastValidatedGame?.let { " — $it" } ?: ""}")
            appendLine("Runtime launched: ${if (s.runtimeLaunched) "Yes" else "No"}${s.lastLaunchTitle?.let { " ($it)" } ?: ""}")
            appendLine("Graphics initialized: ${if (s.graphicsInitialized) "Yes" else "No"}")
            appendLine("Audio initialized: ${if (s.audioInitialized) "Yes" else "No (err=${s.audioInitError})"}")
            appendLine("Runtime responding: ${if (s.responding) "Yes (frame ${s.frameCount})" else "No"}")
            if (!s.lastError.isNullOrBlank()) {
                appendLine("Last error: ${s.lastError}")
            }
            if (s.logs.isNotEmpty()) {
                appendLine()
                appendLine("Recent logs:")
                s.logs.takeLast(25).forEach { appendLine(it) }
            }
            if (s.nativeLogs.isNotEmpty()) {
                appendLine()
                appendLine("Native runtime diagnostics:")
                s.nativeLogs.takeLast(30).forEach { appendLine(it) }
            }
        }
    }
}
