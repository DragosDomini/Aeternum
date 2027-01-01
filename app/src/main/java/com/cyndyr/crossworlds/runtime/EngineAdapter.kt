package com.cyndyr.crossworlds.runtime

import android.content.Context
import com.cyndyr.crossworlds.data.GameDataInspector
import com.cyndyr.crossworlds.data.GameEngine
import com.cyndyr.crossworlds.data.GameValidationInfo
import com.cyndyr.crossworlds.pcruntime.PcRuntimeManager
import com.cyndyr.crossworlds.pcruntime.PcRuntimeState

internal data class EngineCapabilities(
    val supportsExecution: Boolean,
    val supportsInput: Boolean,
    val supportsAudio: Boolean,
    val supportsGraphics: Boolean,
    val supportsSaves: Boolean,
    val supportsCheats: Boolean
)

internal data class EngineCompatibilityReport(
    val engine: GameEngine,
    val executionSupported: Boolean,
    val statusSummary: String,
    val recommendedConfig: String,
    val missingItems: List<String>
)

/**
 * Consistent interface for plugging game engines into Aeternum
 * without rewriting the library, profiles, statistics, or UI shell.
 */
internal interface EngineAdapter {
    val engine: GameEngine
    val displayName: String
    val capabilities: EngineCapabilities

    fun identify(context: Context, uriString: String): GameValidationInfo
    fun validate(context: Context, uriString: String): GameValidationInfo
    fun compatibilityReport(info: GameValidationInfo): EngineCompatibilityReport
    fun diagnosticsSummary(context: Context): String
}

internal object ButterscotchGameMakerAdapter : EngineAdapter {
    override val engine = GameEngine.GAMEMAKER
    override val displayName = "Butterscotch (GameMaker)"
    override val capabilities = EngineCapabilities(
        supportsExecution = true,
        supportsInput = true,
        supportsAudio = true,
        supportsGraphics = true,
        supportsSaves = true,
        supportsCheats = true
    )

    override fun identify(context: Context, uriString: String): GameValidationInfo =
        GameDataInspector.inspectEntry(context, uriString, GameEngine.GAMEMAKER)

    override fun validate(context: Context, uriString: String): GameValidationInfo =
        GameDataInspector.inspectEntry(context, uriString, GameEngine.GAMEMAKER)

    override fun compatibilityReport(info: GameValidationInfo): EngineCompatibilityReport {
        val bc = info.bytecodeVersion?.let { "Bytecode v$it" } ?: "Unknown bytecode"
        val rec = if (info.bytecodeVersion != null && info.bytecodeVersion >= 17) {
            "Butterscotch GLES3 · miniaudio streaming · Recommended for modern GMS2 titles ($bc)"
        } else {
            "Butterscotch GLES3 · miniaudio · Native resolution recommended ($bc)"
        }
        return EngineCompatibilityReport(
            engine = engine,
            executionSupported = true,
            statusSummary = if (info.status.isVerified) "Ready to launch via Butterscotch" else info.summary,
            recommendedConfig = rec,
            missingItems = info.missingDependencies
        )
    }

    override fun diagnosticsSummary(context: Context): String {
        val s = ButterscotchRuntimeStatus.snapshot(context, attemptLoad = true)
        return when {
            s.runtimeLaunched -> "Running (frame ${s.frameCount})"
            s.libraryLoaded && s.runtimeInitialized -> "Online & Loaded (libbutterscotch.so)"
            s.libraryLoaded -> "Loaded"
            !s.libraryInstalled -> "Library missing"
            else -> "Load error: ${s.lastError ?: "unknown"}"
        }
    }
}

internal object UnityPcRuntimeAdapter : EngineAdapter {
    override val engine = GameEngine.UNITY
    override val displayName = "PC Runtime (Unity · Wine/Box64/DXVK)"
    override val capabilities = EngineCapabilities(
        supportsExecution = false, // Milestone 2 signed Wine/Box64/rootfs components required
        supportsInput = true,
        supportsAudio = true,
        supportsGraphics = true,
        supportsSaves = true,
        supportsCheats = false
    )

    override fun identify(context: Context, uriString: String): GameValidationInfo =
        GameDataInspector.inspectEntry(context, uriString, GameEngine.UNITY)

    override fun validate(context: Context, uriString: String): GameValidationInfo =
        GameDataInspector.inspectEntry(context, uriString, GameEngine.UNITY)

    override fun compatibilityReport(info: GameValidationInfo): EngineCompatibilityReport {
        val arch = info.architecture ?: "x86_64"
        val translator = if (arch == "x86") "Box86/WoW64" else "Box64"
        val backend = info.scriptingBackend?.let { " · $it" }.orEmpty()
        val version = info.engineVersion?.let { " · Unity $it" }.orEmpty()
        return EngineCompatibilityReport(
            engine = engine,
            executionSupported = false,
            statusSummary = if (info.status.isVerified) {
                "Unity PC folder verified ($arch$backend$version). Requires PC Runtime components (Wine + $translator + DXVK) to run."
            } else {
                info.summary
            },
            recommendedConfig = info.recommendedConfig
                ?: "PC Runtime · Wine + $translator + DXVK$backend",
            missingItems = info.missingDependencies
        )
    }

    override fun diagnosticsSummary(context: Context): String {
        val snap = PcRuntimeManager.getRuntimeStatus(context)
        return when (snap.state) {
            PcRuntimeState.READY ->
                "Gate ${snap.assessment.status.label} · Baseline components present (Milestone 2 pending)"
            PcRuntimeState.NOT_READY_MISSING_COMPONENTS ->
                "Gate ${snap.assessment.status.label} · Missing ${snap.missingBaselineComponents.size} baseline component(s)"
            PcRuntimeState.BLOCKED_INCOMPATIBLE,
            PcRuntimeState.BLOCKED_UNABLE_TO_VERIFY ->
                snap.assessment.status.label
            else -> snap.state.label
        }
    }
}

internal object LibretroEngineAdapter : EngineAdapter {
    override val engine: GameEngine = GameEngine.LIBRETRO
    override val displayName: String = "Libretro L1 (Native ARM64)"
    override val capabilities: EngineCapabilities = EngineCapabilities(
        supportsExecution = true,
        supportsInput = true,
        supportsAudio = true,
        supportsGraphics = true,
        supportsSaves = true,
        supportsCheats = false
    )

    override fun identify(context: Context, uriString: String): GameValidationInfo {
        val coreId = com.cyndyr.crossworlds.data.GameProfileStore.load(context, uriString).libretroCoreId
        return GameValidationInfo(
            status = com.cyndyr.crossworlds.data.ValidationStatus.VALID_LIBRETRO,
            engine = GameEngine.LIBRETRO,
            confidence = if (coreId.isNotBlank()) com.cyndyr.crossworlds.data.DetectionConfidence.HIGH else com.cyndyr.crossworlds.data.DetectionConfidence.MEDIUM,
            recommendedConfig = "Native ARM64 Libretro v1 · ${coreId.ifBlank { "Assign core" }}",
            summary = if (coreId.isNotBlank()) "Libretro · $coreId" else "Libretro · Core unassigned",
            architecture = "arm64-v8a"
        )
    }

    override fun validate(context: Context, uriString: String): GameValidationInfo = identify(context, uriString)

    override fun compatibilityReport(info: GameValidationInfo): EngineCompatibilityReport =
        EngineCompatibilityReport(
            engine = GameEngine.LIBRETRO,
            executionSupported = true,
            statusSummary = info.summary,
            recommendedConfig = info.recommendedConfig ?: "Native ARM64 Libretro v1 · GLES2 + AudioTrack",
            missingItems = info.missingDependencies
        )

    override fun diagnosticsSummary(context: Context): String {
        val nativeReady = com.cyndyr.crossworlds.libretro.LibretroNativeBridge.isNativeAvailable
        val cores = runCatching { com.cyndyr.crossworlds.libretro.LibretroCoreManager(context).listInstalledCores().size }.getOrDefault(0)
        return "Native: ${if (nativeReady) "Loaded" else "Standby"} · $cores core(s) installed"
    }
}

internal object EngineRegistry {
    val adapters: List<EngineAdapter> = listOf(
        ButterscotchGameMakerAdapter,
        UnityPcRuntimeAdapter,
        LibretroEngineAdapter
    )

    fun forEngine(engine: GameEngine): EngineAdapter = when (engine) {
        GameEngine.UNITY -> UnityPcRuntimeAdapter
        GameEngine.LIBRETRO -> LibretroEngineAdapter
        GameEngine.GAMEMAKER, GameEngine.UNKNOWN -> ButterscotchGameMakerAdapter
    }
}
