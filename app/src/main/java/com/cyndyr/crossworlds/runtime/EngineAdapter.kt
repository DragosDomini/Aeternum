package com.cyndyr.crossworlds.runtime

import android.content.Context
import com.cyndyr.crossworlds.data.GameDataInspector
import com.cyndyr.crossworlds.data.GameEngine
import com.cyndyr.crossworlds.data.GameValidationInfo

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
 * Consistent interface for plugging additional game engines into Crossworlds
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

internal object UnityBuildAdapter : EngineAdapter {
    override val engine = GameEngine.UNITY
    override val displayName = "Unity Build Inspector"
    override val capabilities = EngineCapabilities(
        supportsExecution = false,
        supportsInput = false,
        supportsAudio = false,
        supportsGraphics = false,
        supportsSaves = true,
        supportsCheats = false
    )

    override fun identify(context: Context, uriString: String): GameValidationInfo =
        GameDataInspector.inspectEntry(context, uriString, GameEngine.UNITY)

    override fun validate(context: Context, uriString: String): GameValidationInfo =
        GameDataInspector.inspectEntry(context, uriString, GameEngine.UNITY)

    override fun compatibilityReport(info: GameValidationInfo): EngineCompatibilityReport =
        EngineCompatibilityReport(
            engine = engine,
            executionSupported = false,
            statusSummary = "Verified for inspection only — execution runtime not bundled",
            recommendedConfig = "Track metadata, saves & achievements now; Windows execution requires Wine/x86_64+Direct3D",
            missingItems = info.missingDependencies
        )

    override fun diagnosticsSummary(context: Context): String =
        "Inspector active · Execution backend not bundled"
}

internal object WindowsPeAdapter : EngineAdapter {
    override val engine = GameEngine.WINDOWS_EXE
    override val displayName = "Windows PE (.exe) Inspector"
    override val capabilities = EngineCapabilities(
        supportsExecution = false,
        supportsInput = false,
        supportsAudio = false,
        supportsGraphics = false,
        supportsSaves = true,
        supportsCheats = false
    )

    override fun identify(context: Context, uriString: String): GameValidationInfo =
        GameDataInspector.inspectEntry(context, uriString, GameEngine.WINDOWS_EXE)

    override fun validate(context: Context, uriString: String): GameValidationInfo =
        GameDataInspector.inspectEntry(context, uriString, GameEngine.WINDOWS_EXE)

    override fun compatibilityReport(info: GameValidationInfo): EngineCompatibilityReport =
        EngineCompatibilityReport(
            engine = engine,
            executionSupported = false,
            statusSummary = "PE header parsed — Windows execution backend not bundled",
            recommendedConfig = "Future R&D target (Wine + Box64 + DXVK/VKD3D-Proton on ARM64)",
            missingItems = info.missingDependencies
        )

    override fun diagnosticsSummary(context: Context): String =
        "PE32/PE32+ inspector active · Wine/Box64 not bundled"
}

internal object EngineRegistry {
    val adapters: List<EngineAdapter> = listOf(
        ButterscotchGameMakerAdapter,
        UnityBuildAdapter,
        WindowsPeAdapter
    )

    fun forEngine(engine: GameEngine): EngineAdapter = when (engine) {
        GameEngine.GAMEMAKER -> ButterscotchGameMakerAdapter
        GameEngine.UNITY -> UnityBuildAdapter
        GameEngine.WINDOWS_EXE -> WindowsPeAdapter
        GameEngine.UNKNOWN -> ButterscotchGameMakerAdapter
    }
}
