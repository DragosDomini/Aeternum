package com.cyndyr.crossworlds.pcruntime

/**
 * Mandatory device compatibility classification defined by the Aeternum PC Gaming spec.
 */
internal enum class DeviceCompatibilityStatus(val label: String, val blocksRuntime: Boolean) {
    COMPATIBLE("Compatible", false),
    PARTIALLY_COMPATIBLE("Partially Compatible", false),
    EXPERIMENTAL("Experimental", false),
    INCOMPATIBLE("Incompatible", true),
    UNABLE_TO_VERIFY("Unable to Verify", true)
}

internal enum class CheckOutcome(val label: String) {
    PASS("PASS"),
    WARN("WARN"),
    FAIL("FAIL"),
    UNKNOWN("UNKNOWN")
}

internal data class CompatibilityCheck(
    val id: String,
    val title: String,
    val mandatory: Boolean,
    val outcome: CheckOutcome,
    val measuredValue: String,
    val requirement: String,
    val explanation: String
)

internal data class DeviceCompatibilityAssessment(
    val status: DeviceCompatibilityStatus,
    val capabilities: DeviceCapabilities,
    val checks: List<CompatibilityCheck>,
    val blockingReasons: List<String>,
    val warnings: List<String>,
    val summary: String,
    val assessedAtMs: Long = System.currentTimeMillis()
) {
    val allowsRuntimeOperations: Boolean get() = !status.blocksRuntime
}

internal sealed class GateDecision {
    data class Allowed(val assessment: DeviceCompatibilityAssessment) : GateDecision()
    data class Blocked(
        val status: DeviceCompatibilityStatus,
        val reasons: List<String>,
        val assessment: DeviceCompatibilityAssessment
    ) : GateDecision()
}

/**
 * Separate per-game compatibility classification.
 * Never marks a game VERIFIED without recorded on-device execution evidence.
 */
internal enum class GameCompatibilityStatus(val label: String) {
    UNTESTED("Untested"),
    UNSUPPORTED("Unsupported"),
    EXPERIMENTAL("Experimental"),
    PLAYABLE("Playable"),
    VERIFIED("Verified")
}

internal data class VerifiedExecutionEvidence(
    val gameIdOrExe: String,
    val deviceModel: String,
    val androidApi: Int,
    val deviceAbi: String,
    val pageSizeBytes: Long,
    val componentVersions: Map<PcComponentType, String>,
    val testedAtMs: Long,
    val launchedLocally: Boolean,
    val renderedGraphics: Boolean,
    val cleanShutdown: Boolean,
    val notes: String
) {
    fun isCompleteFor(
        gameId: String?,
        caps: DeviceCapabilities,
        installedComponents: Map<PcComponentType, String>
    ): Boolean {
        if (gameIdOrExe.isBlank() || deviceModel.isBlank() || deviceAbi.isBlank() || notes.isBlank()) return false
        if (!gameId.isNullOrBlank() && !gameIdOrExe.equals(gameId, ignoreCase = true)) return false
        if (androidApi < CompatibilityGate.MIN_ANDROID_API || testedAtMs <= 0L || pageSizeBytes <= 0L) return false
        if (!launchedLocally || !renderedGraphics || !cleanShutdown) return false
        if (caps.supportedAbis.isNotEmpty() && deviceAbi !in caps.supportedAbis) return false
        if (caps.pageSizeBytes != null && caps.pageSizeBytes != pageSizeBytes) return false
        val requiredBaseline = PcComponentType.entries.filter { it.requiredForBaseline }
        return requiredBaseline.all { type ->
            val recorded = componentVersions[type]?.takeIf { it.isNotBlank() } ?: return@all false
            val installed = installedComponents[type]?.takeIf { it.isNotBlank() } ?: return@all false
            recorded == installed
        }
    }
}

internal data class GameCompatibilityRequirements(
    val gameId: String? = null,
    val requires64BitWindows: Boolean = true,
    val minRamMb: Long = 2048L,
    val requiresDirectX11Or12: Boolean = false,
    val requiresVulkan: Boolean = false,
    val hasAntiCheat: Boolean = false,
    val hasUnsupportedDrm: Boolean = false,
    val requiresSteamClientServices: Boolean = false,
    val verifiedEvidence: VerifiedExecutionEvidence? = null
)

internal data class GameCompatibilityAssessment(
    val status: GameCompatibilityStatus,
    val summary: String,
    val blockers: List<String>,
    val warnings: List<String>
)

/**
 * Mandatory Android hardware and system compatibility gate.
 * Enforces hard stops for incompatible devices and unknown mandatory checks.
 */
internal object CompatibilityGate {

    const val MIN_ANDROID_API = 26
    const val MIN_RAM_MB = 3072L
    const val RECOMMENDED_RAM_MB = 4096L
    const val MIN_STORAGE_MB = 1536L
    const val RECOMMENDED_STORAGE_MB = 4096L

    fun assess(caps: DeviceCapabilities): DeviceCompatibilityAssessment {
        val checks = mutableListOf<CompatibilityCheck>()

        // 1. Android API level (mandatory)
        checks += CompatibilityCheck(
            id = "android_api",
            title = "Android API Level",
            mandatory = true,
            outcome = if (caps.apiLevel >= MIN_ANDROID_API) CheckOutcome.PASS else CheckOutcome.FAIL,
            measuredValue = "API ${caps.apiLevel} (Android ${caps.androidRelease})",
            requirement = "API $MIN_ANDROID_API+ (Android 8.0+)",
            explanation = if (caps.apiLevel >= MIN_ANDROID_API) {
                "Android version meets baseline scoped storage and Vulkan requirements."
            } else {
                "Android API ${caps.apiLevel} is below the minimum supported API $MIN_ANDROID_API."
            }
        )

        // 2. ARM64 / Native ABI (mandatory)
        val abiOutcome = when {
            caps.supportedAbis.isEmpty() -> CheckOutcome.UNKNOWN
            caps.isArm64 -> CheckOutcome.PASS
            else -> CheckOutcome.FAIL
        }
        checks += CompatibilityCheck(
            id = "cpu_abi_arm64",
            title = "ARM64 ABI Support",
            mandatory = true,
            outcome = abiOutcome,
            measuredValue = if (caps.supportedAbis.isEmpty()) "Unknown" else caps.supportedAbis.joinToString(", "),
            requirement = "arm64-v8a",
            explanation = when (abiOutcome) {
                CheckOutcome.PASS -> "Device supports arm64-v8a required for Box64 and modern Wine userspace."
                CheckOutcome.FAIL -> "Device does not report arm64-v8a ABI support. ARM64 Wine/Box64 cannot run."
                else -> "Supported ABIs could not be determined."
            }
        )

        // 3. RAM capacity (mandatory)
        val ramOutcome = when {
            caps.totalRamMb == null -> CheckOutcome.UNKNOWN
            caps.totalRamMb < MIN_RAM_MB -> CheckOutcome.FAIL
            caps.totalRamMb < RECOMMENDED_RAM_MB -> CheckOutcome.WARN
            else -> CheckOutcome.PASS
        }
        checks += CompatibilityCheck(
            id = "ram_capacity",
            title = "System Memory (RAM)",
            mandatory = true,
            outcome = ramOutcome,
            measuredValue = caps.totalRamMb?.let { "$it MB total (${caps.availableRamMb ?: "?"} MB free)" } ?: "Unknown",
            requirement = "Minimum $MIN_RAM_MB MB · Recommended $RECOMMENDED_RAM_MB MB+",
            explanation = when (ramOutcome) {
                CheckOutcome.PASS -> "Total memory meets recommended headroom for Linux userspace + Wine + DXVK."
                CheckOutcome.WARN -> "Memory meets minimum threshold but may experience OOM kills on demanding games."
                CheckOutcome.FAIL -> "Total RAM is below $MIN_RAM_MB MB minimum for PC game execution."
                else -> "Total RAM could not be read; cannot verify minimum memory requirement."
            }
        )

        // 4. Writable internal storage (mandatory)
        val storageOutcome = when {
            caps.availableInternalStorageMb == null || caps.isInternalStorageWritable == null -> CheckOutcome.UNKNOWN
            !caps.isInternalStorageWritable -> CheckOutcome.FAIL
            caps.availableInternalStorageMb < MIN_STORAGE_MB -> CheckOutcome.FAIL
            caps.availableInternalStorageMb < RECOMMENDED_STORAGE_MB -> CheckOutcome.WARN
            else -> CheckOutcome.PASS
        }
        checks += CompatibilityCheck(
            id = "internal_storage",
            title = "Writable Internal Storage",
            mandatory = true,
            outcome = storageOutcome,
            measuredValue = when {
                caps.availableInternalStorageMb == null -> "Unknown"
                caps.isInternalStorageWritable == false -> "${caps.availableInternalStorageMb} MB (not writable)"
                else -> "${caps.availableInternalStorageMb} MB free"
            },
            requirement = "Minimum $MIN_STORAGE_MB MB writable · Recommended $RECOMMENDED_STORAGE_MB MB+",
            explanation = when (storageOutcome) {
                CheckOutcome.PASS -> "Sufficient writable space for runtime userspace, Wine prefix, and caches."
                CheckOutcome.WARN -> "Enough space for baseline runtime, but limited space for game installations."
                CheckOutcome.FAIL -> "Storage is either unwritable or below the $MIN_STORAGE_MB MB minimum."
                else -> "Writable storage capacity could not be determined."
            }
        )

        // 5. Vulkan graphics support (mandatory for DXVK / VKD3D-Proton)
        val vulkanOutcome = when {
            caps.hasVulkan == null -> CheckOutcome.UNKNOWN
            !caps.hasVulkan -> CheckOutcome.FAIL
            caps.vulkanHardwareLevel == null -> CheckOutcome.WARN
            caps.vulkanHardwareLevel >= 0 -> CheckOutcome.PASS
            else -> CheckOutcome.WARN
        }
        checks += CompatibilityCheck(
            id = "vulkan_support",
            title = "Vulkan Graphics Support",
            mandatory = true,
            outcome = vulkanOutcome,
            measuredValue = caps.vulkanVersionLabel,
            requirement = "Vulkan hardware support (level 0+)",
            explanation = when (vulkanOutcome) {
                CheckOutcome.PASS -> "Hardware Vulkan feature is available for DXVK / VKD3D-Proton translation."
                CheckOutcome.FAIL -> "Device does not advertise Vulkan hardware support."
                CheckOutcome.WARN -> "Vulkan feature reported, but hardware level could not be verified."
                else -> "Vulkan support could not be verified."
            }
        )

        // 6. Memory page size (mandatory check — 16 KB requires experimental builds)
        val pageOutcome = when (caps.pageSizeBytes) {
            null -> CheckOutcome.UNKNOWN
            4096L -> CheckOutcome.PASS
            16384L -> CheckOutcome.WARN
            else -> CheckOutcome.WARN
        }
        checks += CompatibilityCheck(
            id = "memory_page_size",
            title = "Memory Page Size",
            mandatory = true,
            outcome = pageOutcome,
            measuredValue = caps.pageSizeLabel,
            requirement = "4 KB standard (16 KB requires experimental patched binaries)",
            explanation = when (pageOutcome) {
                CheckOutcome.PASS -> "Standard 4 KB memory pages match upstream Wine/Box64/Turnip expectations."
                CheckOutcome.WARN -> "Non-4 KB page size (${caps.pageSizeLabel}) requires page-aligned native builds; marked Experimental."
                else -> "System memory page size could not be read from the OS."
            }
        )

        // 7. Adreno / Turnip driver hint (informational)
        val isAdreno = caps.gpuRenderer?.contains("Adreno", ignoreCase = true) == true
        checks += CompatibilityCheck(
            id = "gpu_driver",
            title = "GPU & Driver Profile",
            mandatory = false,
            outcome = when {
                caps.gpuRenderer == null -> CheckOutcome.UNKNOWN
                isAdreno -> CheckOutcome.PASS
                else -> CheckOutcome.WARN
            },
            measuredValue = caps.gpuRenderer ?: "Unknown (EGL probe unavailable)",
            requirement = "Adreno optimal for Turnip; other GPUs rely on system Vulkan driver",
            explanation = when {
                isAdreno -> "Adreno GPU detected — eligible for Turnip evaluation when compatible driver package is installed."
                caps.gpuRenderer == null -> "GPU renderer string was unavailable outside an active GL context."
                else -> "Non-Adreno GPU (${caps.gpuRenderer}) must use the device's system Vulkan driver."
            }
        )

        // 8. Android sandbox / W^X / SELinux (informational)
        val selinuxStatus = caps.selinuxEnforcing ?: "Unknown"
        checks += CompatibilityCheck(
            id = "sandbox_wx",
            title = "SELinux & W^X Restrictions",
            mandatory = false,
            outcome = CheckOutcome.WARN,
            measuredValue = "SELinux: $selinuxStatus · No-root app sandbox",
            requirement = "Non-root compliant runtime (no exec from untrusted external storage)",
            explanation = "Android enforces W^X and SELinux isolation; runtime binaries must live inside allowed app execution domains without root."
        )

        val mandatoryFailed = checks.filter { it.mandatory && it.outcome == CheckOutcome.FAIL }
        val mandatoryUnknown = checks.filter { it.mandatory && it.outcome == CheckOutcome.UNKNOWN }
        val mandatoryWarn = checks.filter { it.mandatory && it.outcome == CheckOutcome.WARN }

        val status = when {
            mandatoryFailed.isNotEmpty() -> DeviceCompatibilityStatus.INCOMPATIBLE
            mandatoryUnknown.isNotEmpty() -> DeviceCompatibilityStatus.UNABLE_TO_VERIFY
            mandatoryWarn.any { it.id == "memory_page_size" } -> DeviceCompatibilityStatus.EXPERIMENTAL
            mandatoryWarn.isNotEmpty() -> DeviceCompatibilityStatus.PARTIALLY_COMPATIBLE
            else -> DeviceCompatibilityStatus.COMPATIBLE
        }

        val blockers = buildList {
            mandatoryFailed.forEach { add("${it.title}: ${it.explanation}") }
            mandatoryUnknown.forEach { add("${it.title} (Unknown): ${it.explanation}") }
        }
        val warnings = checks
            .filter { it.outcome == CheckOutcome.WARN || (!it.mandatory && it.outcome == CheckOutcome.UNKNOWN) }
            .map { "${it.title}: ${it.explanation}" }

        val summary = when (status) {
            DeviceCompatibilityStatus.COMPATIBLE ->
                "Device passes all mandatory checks. PC runtime components are still required before Windows game execution."
            DeviceCompatibilityStatus.PARTIALLY_COMPATIBLE ->
                "Device passes mandatory minimums with warnings (${mandatoryWarn.joinToString { it.title }})."
            DeviceCompatibilityStatus.EXPERIMENTAL ->
                "Device requires experimental runtime builds (${caps.pageSizeLabel} pages)."
            DeviceCompatibilityStatus.INCOMPATIBLE ->
                "Blocked: ${mandatoryFailed.joinToString("; ") { it.title }}."
            DeviceCompatibilityStatus.UNABLE_TO_VERIFY ->
                "Blocked: unable to verify mandatory checks (${mandatoryUnknown.joinToString { it.title }})."
        }

        return DeviceCompatibilityAssessment(
            status = status,
            capabilities = caps,
            checks = checks,
            blockingReasons = blockers,
            warnings = warnings,
            summary = summary
        )
    }

    fun enforce(assessment: DeviceCompatibilityAssessment): GateDecision =
        if (assessment.allowsRuntimeOperations) {
            GateDecision.Allowed(assessment)
        } else {
            GateDecision.Blocked(
                status = assessment.status,
                reasons = assessment.blockingReasons,
                assessment = assessment
            )
        }

    /**
     * Evaluates an individual Windows PC game separately from the device gate.
     */
    fun assessGame(
        deviceAssessment: DeviceCompatibilityAssessment,
        requirements: GameCompatibilityRequirements,
        installedComponents: Set<PcComponentType>,
        installedVersions: Map<PcComponentType, String> = installedComponents.associateWith { "" }
    ): GameCompatibilityAssessment {
        val blockers = mutableListOf<String>()
        val warnings = mutableListOf<String>()

        if (!deviceAssessment.allowsRuntimeOperations) {
            blockers += "Device compatibility gate blocked (${deviceAssessment.status.label})."
        }
        if (requirements.hasAntiCheat) {
            blockers += "Mandatory anti-cheat is not supported under Android userspace translation."
        }
        if (requirements.hasUnsupportedDrm) {
            blockers += "Unsupported DRM prevents local execution without vendor client services."
        }
        if (requirements.requiresSteamClientServices) {
            blockers += "Game requires native Steamworks/Steam client services unavailable on Android."
        }
        val deviceRam = deviceAssessment.capabilities.totalRamMb
        if (deviceRam != null && deviceRam < requirements.minRamMb) {
            blockers += "Game requires at least ${requirements.minRamMb} MB RAM (device has $deviceRam MB)."
        }
        if (requirements.requiresVulkan) {
            when (deviceAssessment.capabilities.hasVulkan) {
                false -> blockers += "Game requires Vulkan hardware support."
                null -> blockers += "Unable to verify Vulkan hardware support required by this game."
                true -> Unit
            }
        }
        if (requirements.requiresDirectX11Or12 && deviceAssessment.capabilities.hasVulkan != true) {
            blockers += "DirectX 11/12 translation requires verified Vulkan hardware support."
        }

        val missingComponents = buildList {
            if (PcComponentType.LINUX_USERSPACE !in installedComponents) add(PcComponentType.LINUX_USERSPACE.displayName)
            if (PcComponentType.WINE !in installedComponents) add(PcComponentType.WINE.displayName)
            if (requirements.requires64BitWindows && PcComponentType.BOX64 !in installedComponents) {
                add(PcComponentType.BOX64.displayName)
            }
            if (!requirements.requires64BitWindows && PcComponentType.BOX86 !in installedComponents) {
                warnings += "32-bit x86 game may require Box86 or WoW64 Wine support."
            }
            if (requirements.requiresDirectX11Or12 &&
                PcComponentType.DXVK !in installedComponents &&
                PcComponentType.VKD3D_PROTON !in installedComponents
            ) {
                add("DXVK / VKD3D-Proton")
            }
        }
        if (missingComponents.isNotEmpty()) {
            warnings += "Missing runtime components: ${missingComponents.joinToString(", ")}."
        }

        val evidence = requirements.verifiedEvidence
        val evidenceValid = evidence?.isCompleteFor(
            gameId = requirements.gameId,
            caps = deviceAssessment.capabilities,
            installedComponents = installedVersions
        ) == true
        if (evidence != null && !evidenceValid) {
            warnings += "Recorded execution evidence does not match this game, device ABI/page size, or installed runtime versions."
        }

        val status = when {
            blockers.isNotEmpty() -> GameCompatibilityStatus.UNSUPPORTED
            missingComponents.isNotEmpty() -> GameCompatibilityStatus.UNTESTED
            evidenceValid -> GameCompatibilityStatus.VERIFIED
            deviceAssessment.status == DeviceCompatibilityStatus.EXPERIMENTAL -> GameCompatibilityStatus.EXPERIMENTAL
            else -> GameCompatibilityStatus.UNTESTED
        }

        val summary = when (status) {
            GameCompatibilityStatus.UNSUPPORTED -> blockers.first()
            GameCompatibilityStatus.VERIFIED ->
                "Verified on ${evidence!!.deviceModel} (API ${evidence.androidApi}, ${evidence.deviceAbi}): ${evidence.notes}"
            GameCompatibilityStatus.EXPERIMENTAL -> "Experimental compatibility; on-device testing required."
            GameCompatibilityStatus.PLAYABLE -> "Playable with documented workarounds."
            GameCompatibilityStatus.UNTESTED ->
                if (missingComponents.isNotEmpty()) "Untested — install ${missingComponents.joinToString(", ")} first."
                else "Untested — not yet verified on this device."
        }

        return GameCompatibilityAssessment(
            status = status,
            summary = summary,
            blockers = blockers,
            warnings = warnings
        )
    }
}
