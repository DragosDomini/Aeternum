package com.cyndyr.crossworlds.pcruntime

import android.content.Context
import com.cyndyr.crossworlds.data.GameValidationInfo
import com.cyndyr.crossworlds.data.ValidationStatus

internal data class UnityPcRuntimeAssessment(
    val container: GameContainerRecord?,
    val profile: PcRuntimeProfile,
    val requirements: GameCompatibilityRequirements,
    val gameCompatibility: GameCompatibilityAssessment,
    val runtimeStatus: PcRuntimeStatusSnapshot
)

internal sealed class UnityLaunchOutcome {
    data class ReadyToRun(val containerId: String, val message: String) : UnityLaunchOutcome()
    data class NeedsPcRuntime(val containerId: String?, val reason: String) : UnityLaunchOutcome()
    data class Blocked(val containerId: String?, val reason: String) : UnityLaunchOutcome()
}

/**
 * Connects Unity PC game entries detected by [com.cyndyr.crossworlds.data.GameDataInspector]
 * to Aeternum's isolated [PcRuntimeManager] containers and [CompatibilityGate].
 *
 * Strictly enforces Milestone 1 rules: never routes Unity .exe titles to Butterscotch
 * (`GameRuntimeActivity`) and never fabricates Wine/Box64 binaries or execution.
 */
internal object UnityPcRuntimeBridge {

    fun containerKeyForGame(gameUri: String, steamAppId: Long? = null): String =
        if (steamAppId != null && steamAppId > 0L) "unity:steam:$steamAppId" else "unity:saf:$gameUri"

    fun defaultProfileForUnity(validation: GameValidationInfo?): PcRuntimeProfile {
        val is32Bit = validation?.architecture.equals("x86", ignoreCase = true)
        val env = buildMap {
            put("AETERNUM_ENGINE", "unity")
            validation?.architecture?.let { put("UNITY_ARCH", it) }
            validation?.scriptingBackend?.let { put("UNITY_SCRIPTING_BACKEND", it) }
            validation?.engineVersion?.let { put("UNITY_VERSION", it) }
        }
        return PcRuntimeProfile(
            cpuTranslator = if (is32Bit) PcCpuTranslator.BOX86 else PcCpuTranslator.BOX64,
            graphicsTranslator = PcGraphicsTranslator.DXVK,
            preferTurnipOnAdreno = true,
            envOverrides = env
        )
    }

    fun requirementsForUnity(
        gameUri: String,
        validation: GameValidationInfo?,
        steamAppId: Long? = null
    ): GameCompatibilityRequirements {
        val containerId = PcGameContainerStore.containerIdFor(containerKeyForGame(gameUri, steamAppId))
        val is64Bit = !validation?.architecture.equals("x86", ignoreCase = true)
        return GameCompatibilityRequirements(
            gameId = steamAppId?.takeIf { it > 0L }?.let { "steam:$it" } ?: containerId,
            requires64BitWindows = is64Bit,
            minRamMb = CompatibilityGate.MIN_RAM_MB,
            requiresDirectX11Or12 = true,
            requiresVulkan = true
        )
    }

    fun ensureContainer(
        context: Context,
        gameUri: String,
        gameTitle: String,
        validation: GameValidationInfo?,
        steamAppId: Long? = null
    ): PcRuntimeOperationResult<GameContainerRecord> {
        val key = containerKeyForGame(gameUri, steamAppId)
        val source = if (steamAppId != null && steamAppId > 0L) {
            PcGameSource.STEAM_CONNECTED
        } else {
            PcGameSource.IMPORTED_PC
        }
        val profile = defaultProfileForUnity(validation)
        return PcRuntimeManager.createGameContainer(
            context = context,
            containerKey = key,
            gameTitle = gameTitle,
            source = source,
            steamAppId = steamAppId,
            profile = profile
        )
    }

    fun assess(
        context: Context,
        gameUri: String,
        gameTitle: String,
        validation: GameValidationInfo?,
        steamAppId: Long? = null,
        ensureContainerCreated: Boolean = false,
        capabilitiesOverride: DeviceCapabilities? = null
    ): UnityPcRuntimeAssessment {
        val key = containerKeyForGame(gameUri, steamAppId)
        val expectedId = PcGameContainerStore.containerIdFor(key)
        val existingOrCreated = if (ensureContainerCreated) {
            (ensureContainer(context, gameUri, gameTitle, validation, steamAppId) as? PcRuntimeOperationResult.Success)?.value
        } else {
            PcGameContainerStore.load(context, expectedId)
        }
        val profile = existingOrCreated?.runtimeProfile ?: defaultProfileForUnity(validation)
        val reqs = requirementsForUnity(gameUri, validation, steamAppId)
        val compat = PcRuntimeManager.getGameCompatibility(context, reqs, capabilitiesOverride)
        val snapshot = PcRuntimeManager.getRuntimeStatus(context, capabilitiesOverride)
        return UnityPcRuntimeAssessment(
            container = existingOrCreated,
            profile = profile,
            requirements = reqs,
            gameCompatibility = compat,
            runtimeStatus = snapshot
        )
    }

    fun prepareAndAttemptLaunch(
        context: Context,
        gameUri: String,
        gameTitle: String,
        validation: GameValidationInfo?,
        steamAppId: Long? = null,
        capabilitiesOverride: DeviceCapabilities? = null
    ): UnityLaunchOutcome {
        if (validation != null &&
            validation.status != ValidationStatus.VALID_UNITY &&
            validation.status != ValidationStatus.UNREADABLE
        ) {
            return UnityLaunchOutcome.Blocked(
                containerId = null,
                reason = "Unity folder validation failed: ${validation.summary}"
            )
        }

        val containerRes = ensureContainer(context, gameUri, gameTitle, validation, steamAppId)
        val record = when (containerRes) {
            is PcRuntimeOperationResult.Success -> containerRes.value
            is PcRuntimeOperationResult.Blocked -> {
                return UnityLaunchOutcome.Blocked(null, containerRes.reasons.joinToString(" "))
            }
            is PcRuntimeOperationResult.Unavailable -> {
                return UnityLaunchOutcome.NeedsPcRuntime(null, containerRes.reason)
            }
            is PcRuntimeOperationResult.Error -> {
                return UnityLaunchOutcome.Blocked(null, containerRes.reason)
            }
        }

        val reqs = requirementsForUnity(gameUri, validation, steamAppId)
        val gameCompat = PcRuntimeManager.getGameCompatibility(context, reqs, capabilitiesOverride)
        if (gameCompat.status == GameCompatibilityStatus.UNSUPPORTED) {
            return UnityLaunchOutcome.Blocked(
                containerId = record.containerId,
                reason = gameCompat.blockers.joinToString(" ")
            )
        }

        return when (val launchRes = PcRuntimeManager.launchGame(context, record.containerId, capabilitiesOverride)) {
            is PcRuntimeOperationResult.Success ->
                UnityLaunchOutcome.ReadyToRun(record.containerId, launchRes.message)
            is PcRuntimeOperationResult.Blocked ->
                UnityLaunchOutcome.Blocked(
                    record.containerId,
                    "PC Runtime blocked (${launchRes.status?.label ?: "Check"}): ${launchRes.reasons.joinToString(" ")}"
                )
            is PcRuntimeOperationResult.Unavailable -> {
                val exeLabel = validation?.dataFileName?.let { " ($it)" }.orEmpty()
                val profileLabel = "${record.runtimeProfile.cpuTranslator.label} + ${record.runtimeProfile.graphicsTranslator.label}"
                UnityLaunchOutcome.NeedsPcRuntime(
                    record.containerId,
                    "Container ready for '$gameTitle'$exeLabel [$profileLabel]. ${launchRes.reason} " +
                        "Open Settings → API Runtimes → PC Gaming Runtime Diagnostics to review compatibility and component requirements."
                )
            }
            is PcRuntimeOperationResult.Error ->
                UnityLaunchOutcome.Blocked(record.containerId, launchRes.reason)
        }
    }
}
