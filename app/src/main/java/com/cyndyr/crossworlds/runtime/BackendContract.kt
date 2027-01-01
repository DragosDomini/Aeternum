package com.cyndyr.crossworlds.runtime

import android.content.Context
import android.os.Build
import com.cyndyr.crossworlds.data.GameEngine
import com.cyndyr.crossworlds.data.GameValidationInfo
import java.io.File

/**
 * Backend families supported by Crossworlds.
 * BUTTERSCOTCH is the primary mandatory native backend for GameMaker titles.
 * LIBRETRO remains an optional downloadable backend package.
 * Windows (.exe) / Wine + Box64 compatibility has been removed.
 */
internal enum class BackendId(
    val storageKey: String,
    val displayName: String,
    val shortName: String,
    val isMandatory: Boolean
) {
    BUTTERSCOTCH("butterscotch", "Butterscotch (GameMaker)", "Butterscotch", true),
    LIBRETRO("libretro", "RetroArch / Libretro", "Libretro", false);

    companion object {
        fun forEngine(engine: GameEngine): BackendId = when (engine) {
            GameEngine.LIBRETRO -> LIBRETRO
            GameEngine.GAMEMAKER, GameEngine.UNITY, GameEngine.UNKNOWN -> BUTTERSCOTCH
        }
    }
}

internal enum class BackendAvailability(val label: String) {
    READY("Ready"),
    PACKAGE_MISSING("Package missing"),
    UNSUPPORTED_ABI("Unsupported ABI"),
    UNVERIFIED("Unverified package"),
    OPTIONAL_NOT_INSTALLED("Optional — not installed"),
    ERROR("Error")
}

internal enum class BackendRuntimeState(val label: String) {
    IDLE("Idle"),
    INITIALIZING("Initializing"),
    RUNNING("Running"),
    PAUSED("Paused"),
    STOPPING("Stopping"),
    ERROR("Error")
}

internal data class BackendCapabilities(
    val supportsExecution: Boolean,
    val supportsPauseResume: Boolean,
    val supportsInput: Boolean,
    val supportsAudio: Boolean,
    val supportsGraphics: Boolean,
    val supportsSaves: Boolean,
    val supportsOverlayMenu: Boolean,
    val supportsPerformanceMetrics: Boolean
)

internal data class BackendStatusSnapshot(
    val id: BackendId,
    val displayName: String,
    val isMandatory: Boolean,
    val availability: BackendAvailability,
    val runtimeState: BackendRuntimeState,
    val version: String?,
    val statusDetail: String,
    val missingComponents: List<String> = emptyList(),
    val lastError: String? = null
)

internal data class BackendCompatibilityResult(
    val compatible: Boolean,
    val canLaunchNow: Boolean,
    val summary: String,
    val requiredComponents: List<String> = emptyList(),
    val warnings: List<String> = emptyList()
)

internal data class BackendLaunchRequest(
    val gameUri: String,
    val gameTitle: String,
    val engine: GameEngine,
    val primaryPath: String? = null,
    val workingDir: File? = null,
    val arguments: List<String> = emptyList(),
    val environment: Map<String, String> = emptyMap(),
    val chapterNumber: Int? = null
)

internal sealed class BackendLaunchOutcome {
    data class Launched(val pid: Long? = null, val detail: String) : BackendLaunchOutcome()
    data class Unavailable(val availability: BackendAvailability, val reason: String) : BackendLaunchOutcome()
    data class Failed(val error: String) : BackendLaunchOutcome()
}

/**
 * Shared contract implemented by every Crossworlds execution backend.
 */
internal interface CrossworldsBackend {
    val id: BackendId
    val capabilities: BackendCapabilities

    fun initialize(context: Context): BackendStatusSnapshot
    fun availability(context: Context): BackendStatusSnapshot
    fun reportVersion(context: Context): String?
    fun checkCompatibility(context: Context, info: GameValidationInfo?): BackendCompatibilityResult
    fun launch(context: Context, request: BackendLaunchRequest): BackendLaunchOutcome
    fun runtimeStatus(context: Context): BackendRuntimeState
    fun pause(): Boolean
    fun resume(): Boolean
    fun shutdown(gracefulTimeoutMs: Long = 3_000L): Boolean
    fun lastError(): String?
    fun cleanupResources()
}

/**
 * Adapter exposing the preserved native Butterscotch GameMaker runtime through
 * the shared CrossworldsBackend interface without altering existing native code.
 */
internal object ButterscotchBackendAdapter : CrossworldsBackend {
    override val id = BackendId.BUTTERSCOTCH
    override val capabilities = BackendCapabilities(
        supportsExecution = true,
        supportsPauseResume = true,
        supportsInput = true,
        supportsAudio = true,
        supportsGraphics = true,
        supportsSaves = true,
        supportsOverlayMenu = true,
        supportsPerformanceMetrics = true
    )

    @Volatile
    private var state: BackendRuntimeState = BackendRuntimeState.IDLE

    override fun initialize(context: Context): BackendStatusSnapshot {
        val snap = ButterscotchRuntimeStatus.snapshot(context, attemptLoad = true)
        state = if (snap.runtimeLaunched) BackendRuntimeState.RUNNING else BackendRuntimeState.IDLE
        return toStatus(snap)
    }

    override fun availability(context: Context): BackendStatusSnapshot {
        val snap = ButterscotchRuntimeStatus.snapshot(context, attemptLoad = false)
        return toStatus(snap)
    }

    override fun reportVersion(context: Context): String? {
        val pkg = BackendPackageManager.installedPackage(context, BackendPackageType.BUTTERSCOTCH)
        if (pkg != null) return pkg.version
        return "native-bundled (upstream 34367cf)"
    }

    override fun checkCompatibility(
        context: Context,
        info: GameValidationInfo?
    ): BackendCompatibilityResult {
        val snap = ButterscotchRuntimeStatus.snapshot(context, attemptLoad = false)
        if (!snap.libraryInstalled) {
            return BackendCompatibilityResult(
                compatible = true,
                canLaunchNow = false,
                summary = "libbutterscotch.so is not packaged for this ABI (${Build.SUPPORTED_ABIS.joinToString()})",
                requiredComponents = listOf("libbutterscotch.so")
            )
        }
        val bc = info?.bytecodeVersion
        val warnings = buildList {
            if (bc != null && bc > 17) {
                add("Bytecode v$bc detected; runtime compatibility depends on on-device testing.")
            }
            if (info?.hasCode == false) add("Missing CODE chunk in GameMaker data file.")
            if (info?.hasTextures == false) add("Missing TXTR chunk in GameMaker data file.")
        }
        return BackendCompatibilityResult(
            compatible = info?.engine == GameEngine.GAMEMAKER || info == null,
            canLaunchNow = snap.libraryInstalled,
            summary = if (info?.status?.isVerified == true) {
                "Verified GameMaker archive · Launch via Butterscotch"
            } else {
                info?.summary ?: "Ready for GameMaker validation"
            },
            warnings = warnings
        )
    }

    override fun launch(context: Context, request: BackendLaunchRequest): BackendLaunchOutcome {
        val snap = ButterscotchRuntimeStatus.snapshot(context, attemptLoad = true)
        if (!snap.libraryInstalled || !snap.libraryLoaded) {
            return BackendLaunchOutcome.Unavailable(
                BackendAvailability.ERROR,
                snap.lastError ?: "Butterscotch native library (libbutterscotch.so) could not be loaded."
            )
        }
        state = BackendRuntimeState.RUNNING
        return BackendLaunchOutcome.Launched(
            pid = null,
            detail = "Butterscotch native activity manages EGL rendering, miniaudio, and input."
        )
    }

    override fun runtimeStatus(context: Context): BackendRuntimeState {
        val snap = ButterscotchRuntimeStatus.snapshot(context, attemptLoad = false)
        return when {
            snap.runtimeLaunched -> BackendRuntimeState.RUNNING
            !snap.lastError.isNullOrBlank() -> BackendRuntimeState.ERROR
            else -> state
        }
    }

    override fun pause(): Boolean {
        state = BackendRuntimeState.PAUSED
        return true
    }

    override fun resume(): Boolean {
        state = BackendRuntimeState.RUNNING
        return true
    }

    override fun shutdown(gracefulTimeoutMs: Long): Boolean {
        state = BackendRuntimeState.IDLE
        return true
    }

    override fun lastError(): String? = ButterscotchRuntimeStatus.lastError

    override fun cleanupResources() {
        state = BackendRuntimeState.IDLE
    }

    private fun toStatus(snap: RuntimeDiagnosticsSnapshot): BackendStatusSnapshot {
        val avail = when {
            snap.libraryLoaded && snap.runtimeInitialized -> BackendAvailability.READY
            snap.libraryInstalled && snap.lastError == null -> BackendAvailability.READY
            !snap.libraryInstalled -> BackendAvailability.PACKAGE_MISSING
            else -> BackendAvailability.ERROR
        }
        val runState = when {
            snap.runtimeLaunched -> BackendRuntimeState.RUNNING
            !snap.lastError.isNullOrBlank() -> BackendRuntimeState.ERROR
            else -> BackendRuntimeState.IDLE
        }
        val detail = when {
            snap.runtimeLaunched -> "Running (frame ${snap.frameCount})"
            snap.libraryLoaded && snap.runtimeInitialized -> "Native library loaded & initialized"
            snap.libraryInstalled -> "Packaged · Ready to initialize on launch"
            else -> "libbutterscotch.so not found for device ABIs"
        }
        return BackendStatusSnapshot(
            id = BackendId.BUTTERSCOTCH,
            displayName = BackendId.BUTTERSCOTCH.displayName,
            isMandatory = true,
            availability = avail,
            runtimeState = runState,
            version = "native-bundled (34367cf)",
            statusDetail = detail,
            missingComponents = if (snap.libraryInstalled) emptyList() else listOf("libbutterscotch.so"),
            lastError = snap.lastError
        )
    }
}

/**
 * Metadata record for an individually installed Libretro core (zero cores are bundled).
 */
internal data class LibretroCoreInfo(
    val coreId: String,
    val displayName: String,
    val version: String,
    val systemName: String,
    val supportedExtensions: List<String>,
    val licenseId: String,
    val coreFilePath: String
)

/**
 * Optional downloadable RetroArch / Libretro backend integration.
 * Remains strictly optional — never becomes a mandatory dependency or bundles unlicensed cores.
 */
internal object LibretroOptionalBackend : CrossworldsBackend {
    override val id = BackendId.LIBRETRO
    override val capabilities = BackendCapabilities(
        supportsExecution = false,
        supportsPauseResume = false,
        supportsInput = false,
        supportsAudio = false,
        supportsGraphics = false,
        supportsSaves = true,
        supportsOverlayMenu = false,
        supportsPerformanceMetrics = false
    )

    @Volatile
    private var lastErr: String? = null

    fun coresDir(context: Context): File =
        File(context.noBackupFilesDir, "backend_packages/libretro_cores").apply { mkdirs() }

    fun discoverInstalledCores(context: Context): List<LibretroCoreInfo> {
        val packages = BackendPackageManager.listInstalled(context)
            .filter { it.packageType == BackendPackageType.LIBRETRO_CORE }
        return packages.mapNotNull { pkg ->
            val dir = File(pkg.installPath)
            val so = dir.listFiles()?.firstOrNull { it.isFile && it.name.endsWith("_libretro_android.so") }
                ?: return@mapNotNull null
            LibretroCoreInfo(
                coreId = pkg.packageId,
                displayName = pkg.packageId.removePrefix("libretro.core."),
                version = pkg.version,
                systemName = pkg.releaseNotes.ifBlank { "Libretro core" },
                supportedExtensions = emptyList(),
                licenseId = pkg.licenseId,
                coreFilePath = so.absolutePath
            )
        }
    }

    override fun initialize(context: Context): BackendStatusSnapshot = availability(context)

    override fun availability(context: Context): BackendStatusSnapshot {
        val frontend = BackendPackageManager.installedPackage(context, BackendPackageType.LIBRETRO_FRONTEND)
        val cores = discoverInstalledCores(context)
        val missing = buildList {
            if (frontend == null) add("Libretro frontend package")
            if (cores.isEmpty()) add("At least one Libretro core package")
        }
        return BackendStatusSnapshot(
            id = BackendId.LIBRETRO,
            displayName = BackendId.LIBRETRO.displayName,
            isMandatory = false,
            availability = if (frontend == null) BackendAvailability.OPTIONAL_NOT_INSTALLED else BackendAvailability.READY,
            runtimeState = BackendRuntimeState.IDLE,
            version = frontend?.version,
            statusDetail = when {
                frontend == null -> "Optional backend not installed (no cores bundled)"
                cores.isEmpty() -> "Frontend v${frontend.version} installed · 0 cores installed"
                else -> "Frontend v${frontend.version} · ${cores.size} core(s) discovered"
            },
            missingComponents = missing,
            lastError = lastErr
        )
    }

    override fun reportVersion(context: Context): String? =
        BackendPackageManager.installedPackage(context, BackendPackageType.LIBRETRO_FRONTEND)?.version

    override fun checkCompatibility(
        context: Context,
        info: GameValidationInfo?
    ): BackendCompatibilityResult = BackendCompatibilityResult(
        compatible = false,
        canLaunchNow = false,
        summary = "Optional RetroArch / Libretro backend requires an installed frontend and matching licensed core.",
        requiredComponents = listOf("Libretro frontend package", "Licensed system core package")
    )

    override fun launch(context: Context, request: BackendLaunchRequest): BackendLaunchOutcome {
        lastErr = "Libretro runtime is an optional backend and is not installed."
        return BackendLaunchOutcome.Unavailable(
            BackendAvailability.OPTIONAL_NOT_INSTALLED,
            lastErr!!
        )
    }

    override fun runtimeStatus(context: Context): BackendRuntimeState = BackendRuntimeState.IDLE
    override fun pause(): Boolean = false
    override fun resume(): Boolean = false
    override fun shutdown(gracefulTimeoutMs: Long): Boolean = true
    override fun lastError(): String? = lastErr
    override fun cleanupResources() {
        lastErr = null
    }
}

/**
 * Single authoritative manager unifying Crossworlds' mandatory Butterscotch backend
 * and optional Libretro backend.
 */
internal object CrossworldsBackendManager {

    val allBackends: List<CrossworldsBackend> = listOf(
        ButterscotchBackendAdapter,
        LibretroOptionalBackend
    )

    fun get(id: BackendId): CrossworldsBackend = when (id) {
        BackendId.BUTTERSCOTCH -> ButterscotchBackendAdapter
        BackendId.LIBRETRO -> LibretroOptionalBackend
    }

    fun forEngine(engine: GameEngine): CrossworldsBackend = get(BackendId.forEngine(engine))

    fun snapshotAll(context: Context): List<BackendStatusSnapshot> =
        allBackends.map { it.availability(context) }

    fun initializeAll(context: Context): List<BackendStatusSnapshot> =
        allBackends.map { it.initialize(context) }
}
