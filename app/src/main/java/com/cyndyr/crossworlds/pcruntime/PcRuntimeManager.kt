package com.cyndyr.crossworlds.pcruntime

import android.content.Context
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.ArrayDeque
import java.util.Locale
import java.util.concurrent.locks.ReentrantLock

internal enum class PcRuntimeState(val label: String) {
    UNINITIALIZED("Uninitialized"),
    BLOCKED_INCOMPATIBLE("Blocked — Incompatible Device"),
    BLOCKED_UNABLE_TO_VERIFY("Blocked — Unable to Verify Device"),
    NOT_READY_MISSING_COMPONENTS("Not Ready — Missing Runtime Components"),
    READY("Ready"),
    ERROR("Error")
}

internal enum class PcProcessLifecycle(val label: String) {
    IDLE("Idle"),
    STARTING("Starting"),
    RUNNING("Running"),
    STOPPING("Stopping"),
    STOPPED("Stopped"),
    ERROR("Error")
}

internal data class PcProcessStatus(
    val containerId: String,
    val lifecycle: PcProcessLifecycle,
    val message: String,
    val updatedAtMs: Long = System.currentTimeMillis()
)

internal data class PcRuntimeStatusSnapshot(
    val state: PcRuntimeState,
    val assessment: DeviceCompatibilityAssessment,
    val installedComponents: List<InstalledPcComponent>,
    val missingBaselineComponents: List<PcComponentType>,
    val containerCount: Int,
    val runtimeRootPath: String,
    val trustedSigningKeysConfigured: Boolean,
    val windowsExecutionVerifiedOnHardware: Boolean,
    val statusMessage: String,
    val recentLogs: List<String>,
    val generatedAtMs: Long = System.currentTimeMillis()
)

internal data class PcRuntimeValidationReport(
    val isValid: Boolean,
    val assessment: DeviceCompatibilityAssessment,
    val directoryLayoutOk: Boolean,
    val verifiedComponents: List<PcComponentType>,
    val invalidOrMissingComponents: List<String>,
    val missingBaselineComponents: List<PcComponentType>,
    val issues: List<String>
)

internal data class PcGameValidationResult(
    val isValid: Boolean,
    val containerId: String,
    val executablePath: String?,
    val executableSizeBytes: Long?,
    val issues: List<String>
)

internal sealed class PcRuntimeOperationResult<out T> {
    data class Success<T>(val value: T, val message: String) : PcRuntimeOperationResult<T>()
    data class Blocked(
        val status: DeviceCompatibilityStatus?,
        val reasons: List<String>
    ) : PcRuntimeOperationResult<Nothing>()
    data class Unavailable(val reason: String) : PcRuntimeOperationResult<Nothing>()
    data class Error(val reason: String) : PcRuntimeOperationResult<Nothing>()
}

/**
 * Thread-safe, background-safe Milestone 1 PC Gaming Runtime Manager.
 *
 * Lock ordering (strict, never reversed):
 *   operationLock -> stateLock (and logLock is independent leaf lock)
 *
 * Enforces mandatory device compatibility checks before any runtime initialization,
 * component installation, or container launch request. Never fabricates components,
 * bypasses signing checks, or simulates Windows game execution.
 */
internal object PcRuntimeManager {
    private const val MAX_LOG_LINES = 160
    private const val MAX_LOG_FILE_BYTES = 256L * 1024L
    private const val LOG_FILE_NAME = "pc_runtime.log"
    private const val REDACTED_RUNTIME_ROOT = "<app_no_backup>/pc_runtime"

    private val operationLock = ReentrantLock()
    private val stateLock = Any()
    private val logLock = Any()
    private val logBuffer = ArrayDeque<String>(MAX_LOG_LINES)
    private var currentState: PcRuntimeState = PcRuntimeState.UNINITIALIZED
    private var lastStatusMessage: String = "Runtime not yet initialized."
    private var lastAssessment: DeviceCompatibilityAssessment? = null
    private val timestampFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS'Z'", Locale.US).withZone(ZoneOffset.UTC)

    fun redactedRuntimeRoot(): String = REDACTED_RUNTIME_ROOT

    fun detectDeviceCapabilities(context: Context): DeviceCapabilities {
        val caps = DeviceCapabilities.probe(context)
        appendLog(
            context,
            "Probed device: ${caps.deviceManufacturer} ${caps.deviceModel}, API ${caps.apiLevel}, " +
                "ABIs=${caps.supportedAbis.joinToString(",")}, RAM=${caps.totalRamMb ?: "?"}MB, " +
                "Vulkan=${caps.hasVulkan ?: "?"}, Page=${caps.pageSizeBytes ?: "?"}B"
        )
        return caps
    }

    fun assessDeviceCompatibility(
        context: Context,
        capabilitiesOverride: DeviceCapabilities? = null
    ): DeviceCompatibilityAssessment {
        val caps = capabilitiesOverride ?: detectDeviceCapabilities(context)
        val assessment = CompatibilityGate.assess(caps)
        synchronized(stateLock) {
            lastAssessment = assessment
        }
        appendLog(context, "Compatibility gate result: ${assessment.status.label} — ${assessment.summary}")
        return assessment
    }

    fun initializeRuntime(
        context: Context,
        capabilitiesOverride: DeviceCapabilities? = null
    ): PcRuntimeOperationResult<PcRuntimeStatusSnapshot> {
        operationLock.lock()
        try {
            val assessment = assessDeviceCompatibility(context, capabilitiesOverride)
            return when (val decision = CompatibilityGate.enforce(assessment)) {
                is GateDecision.Blocked -> {
                    val blockedState = if (decision.status == DeviceCompatibilityStatus.INCOMPATIBLE) {
                        PcRuntimeState.BLOCKED_INCOMPATIBLE
                    } else {
                        PcRuntimeState.BLOCKED_UNABLE_TO_VERIFY
                    }
                    val message = "Initialization blocked: ${decision.status.label}."
                    synchronized(stateLock) {
                        currentState = blockedState
                        lastStatusMessage = message
                    }
                    appendLog(context, "$message Reasons=${decision.reasons.joinToString(" | ")}")
                    PcRuntimeOperationResult.Blocked(decision.status, decision.reasons)
                }

                is GateDecision.Allowed -> {
                    val layoutOk = PcRuntimeDirectories.ensureLayout(context)
                    if (!layoutOk) {
                        val reason = "Unable to create isolated runtime directories under $REDACTED_RUNTIME_ROOT."
                        synchronized(stateLock) {
                            currentState = PcRuntimeState.ERROR
                            lastStatusMessage = reason
                        }
                        appendLog(context, "ERROR: $reason")
                        return PcRuntimeOperationResult.Error(reason)
                    }

                    val installed = getInstalledComponents(context)
                    val installedTypes = installed.map { it.componentType }.toSet()
                    val missingBaseline = PcComponentType.entries.filter {
                        it.requiredForBaseline && it !in installedTypes
                    }

                    val (newState, message) = if (missingBaseline.isNotEmpty()) {
                        PcRuntimeState.NOT_READY_MISSING_COMPONENTS to
                            "Runtime directories initialized. Missing baseline components: " +
                            missingBaseline.joinToString(", ") { it.displayName } + "."
                    } else {
                        PcRuntimeState.READY to
                            "Runtime directories and baseline components are present. Windows execution still requires Milestone 2 launcher integration and hardware verification."
                    }
                    synchronized(stateLock) {
                        currentState = newState
                        lastStatusMessage = message
                    }
                    appendLog(context, message)
                    val snapshot = buildSnapshot(context, assessment, installed, missingBaseline)
                    PcRuntimeOperationResult.Success(snapshot, message)
                }
            }
        } finally {
            operationLock.unlock()
        }
    }

    fun getRuntimeStatus(
        context: Context,
        capabilitiesOverride: DeviceCapabilities? = null
    ): PcRuntimeStatusSnapshot {
        val assessment = if (capabilitiesOverride != null) {
            CompatibilityGate.assess(capabilitiesOverride)
        } else {
            synchronized(stateLock) { lastAssessment } ?: assessDeviceCompatibility(context)
        }
        val installed = getInstalledComponents(context)
        val installedTypes = installed.map { it.componentType }.toSet()
        val missingBaseline = PcComponentType.entries.filter {
            it.requiredForBaseline && it !in installedTypes
        }
        return buildSnapshot(context, assessment, installed, missingBaseline)
    }

    fun installRuntimeComponent(
        context: Context,
        manifest: PcComponentManifest,
        capabilitiesOverride: DeviceCapabilities? = null
    ): PcRuntimeOperationResult<InstalledPcComponent> {
        operationLock.lock()
        try {
            val assessment = assessDeviceCompatibility(context, capabilitiesOverride)
            when (val decision = CompatibilityGate.enforce(assessment)) {
                is GateDecision.Blocked -> {
                    appendLog(
                        context,
                        "Blocked install of ${manifest.componentType.displayName} v${manifest.version}: ${decision.status.label}"
                    )
                    return PcRuntimeOperationResult.Blocked(decision.status, decision.reasons)
                }
                is GateDecision.Allowed -> Unit
            }

            val manifestError = PcComponentRegistry.validateManifest(manifest, assessment.capabilities)
            if (manifestError != null) {
                appendLog(context, "Rejected manifest for ${manifest.componentType.displayName}: $manifestError")
                return PcRuntimeOperationResult.Blocked(null, listOf(manifestError))
            }

            if (!PcComponentRegistry.hasTrustedSigningKeys()) {
                val reason = "No trusted signing keys are configured for Aeternum PC runtime packages yet. " +
                    "Refusing to download or install unverified ${manifest.componentType.displayName} binaries (fail-closed)."
                appendLog(context, "Blocked install (fail-closed): $reason")
                return PcRuntimeOperationResult.Unavailable(reason)
            }

            return PcRuntimeOperationResult.Unavailable(
                "Component download and extraction pipeline will be enabled once official signed packages are published."
            )
        } finally {
            operationLock.unlock()
        }
    }

    fun updateRuntimeComponent(
        context: Context,
        manifest: PcComponentManifest,
        capabilitiesOverride: DeviceCapabilities? = null
    ): PcRuntimeOperationResult<InstalledPcComponent> =
        installRuntimeComponent(context, manifest, capabilitiesOverride)

    fun getInstalledComponents(context: Context): List<InstalledPcComponent> {
        return PcComponentRegistry.listInstalled(context).filter { component ->
            val dir = File(component.installPath)
            dir.exists() && !Files.isSymbolicLink(dir.toPath())
        }
    }

    fun validateRuntime(
        context: Context,
        capabilitiesOverride: DeviceCapabilities? = null
    ): PcRuntimeValidationReport {
        operationLock.lock()
        try {
            val assessment = assessDeviceCompatibility(context, capabilitiesOverride)
            val issues = mutableListOf<String>()
            val layoutOk = listOf(
                PcRuntimeDirectories.root(context),
                PcRuntimeDirectories.componentsDir(context),
                PcRuntimeDirectories.rootfsDir(context),
                PcRuntimeDirectories.containersDir(context),
                PcRuntimeDirectories.prefixesDir(context),
                PcRuntimeDirectories.logsDir(context)
            ).all { dir ->
                dir.exists() && dir.isDirectory && dir.canWrite() && !Files.isSymbolicLink(dir.toPath())
            }
            if (!layoutOk) {
                issues += "Isolated runtime directory layout is missing, not writable, or contains symbolic links."
            }

            val registered = PcComponentRegistry.listInstalled(context)
            if (PcComponentRegistry.isIndexCorrupted()) {
                issues += "Component registry index is corrupted or unreadable."
            }

            val componentsRoot = PcRuntimeDirectories.componentsDir(context)
            val rootfsRoot = PcRuntimeDirectories.rootfsDir(context)
            val verified = mutableListOf<PcComponentType>()
            val invalid = mutableListOf<String>()
            registered.forEach { comp ->
                val target = File(comp.installPath)
                val targetConfined = PcComponentRegistry.isPathConfinedTo(target, componentsRoot) ||
                    PcComponentRegistry.isPathConfinedTo(target, rootfsRoot)
                val entryRel = comp.entryBinaryRelPath
                val entryFile = if (entryRel != null && PcComponentRegistry.isSafeRelativeEntryPath(entryRel)) {
                    File(target, entryRel)
                } else if (entryRel != null) {
                    null
                } else {
                    target
                }
                when {
                    !targetConfined || Files.isSymbolicLink(target.toPath()) -> {
                        invalid += "${comp.componentType.displayName} v${comp.version}: path escapes runtime root or is a symlink"
                    }
                    !target.exists() -> {
                        invalid += "${comp.componentType.displayName} v${comp.version}: missing on disk"
                    }
                    !comp.signatureVerified -> {
                        invalid += "${comp.componentType.displayName} v${comp.version}: signature not verified"
                    }
                    entryFile == null ||
                        (entryRel != null && !PcComponentRegistry.isPathConfinedTo(entryFile, target)) ||
                        Files.isSymbolicLink(entryFile.toPath()) -> {
                        invalid += "${comp.componentType.displayName} v${comp.version}: entry binary escapes component directory or is a symlink"
                    }
                    entryFile.isFile && !PcComponentRegistry.verifyFileIntegrity(entryFile, comp.sha256, requireElf = false) -> {
                        invalid += "${comp.componentType.displayName} v${comp.version}: SHA-256 integrity check failed"
                    }
                    else -> verified += comp.componentType
                }
            }
            val missingBaseline = PcComponentType.entries.filter {
                it.requiredForBaseline && it !in verified
            }
            if (missingBaseline.isNotEmpty()) {
                issues += "Missing baseline components: ${missingBaseline.joinToString(", ") { it.displayName }}."
            }
            if (!assessment.allowsRuntimeOperations) {
                issues += assessment.blockingReasons
            }
            issues += invalid

            val isValid = assessment.allowsRuntimeOperations &&
                layoutOk &&
                !PcComponentRegistry.isIndexCorrupted() &&
                invalid.isEmpty() &&
                missingBaseline.isEmpty()
            appendLog(context, "Runtime validation: valid=$isValid, issues=${issues.size}")
            return PcRuntimeValidationReport(
                isValid = isValid,
                assessment = assessment,
                directoryLayoutOk = layoutOk,
                verifiedComponents = verified,
                invalidOrMissingComponents = invalid,
                missingBaselineComponents = missingBaseline,
                issues = issues
            )
        } finally {
            operationLock.unlock()
        }
    }

    fun getRuntimeLogs(context: Context): List<String> = synchronized(logLock) {
        if (logBuffer.isEmpty()) {
            loadPersistedLogsLocked(context)
        }
        logBuffer.toList()
    }

    fun createGameContainer(
        context: Context,
        containerKey: String,
        gameTitle: String,
        source: PcGameSource,
        steamAppId: Long? = null,
        executablePath: String? = null,
        profile: PcRuntimeProfile = PcRuntimeProfile()
    ): PcRuntimeOperationResult<GameContainerRecord> {
        if (containerKey.isBlank() || gameTitle.isBlank()) {
            return PcRuntimeOperationResult.Error("Container key and game title must not be blank.")
        }
        operationLock.lock()
        try {
            if (!PcRuntimeDirectories.ensureLayout(context)) {
                return PcRuntimeOperationResult.Error("Unable to create runtime container directories.")
            }
            val id = PcGameContainerStore.containerIdFor(containerKey.trim())
            val record = runCatching {
                PcGameContainerStore.createOrUpdate(
                    context = context,
                    containerId = id,
                    gameTitle = gameTitle,
                    source = source,
                    steamAppId = steamAppId,
                    executablePath = executablePath,
                    profile = profile
                )
            }.getOrElse { e ->
                appendLog(context, "ERROR: Failed to create container $id: ${e.message ?: "unknown error"}")
                return PcRuntimeOperationResult.Error(e.message ?: "Failed to create container.")
            }
            appendLog(context, "Created/updated container ${record.containerId} for '${record.gameTitle}' (${record.source.label}).")
            return PcRuntimeOperationResult.Success(record, "Container ready for ${record.gameTitle}.")
        } finally {
            operationLock.unlock()
        }
    }

    fun configureGameContainer(
        context: Context,
        containerId: String,
        profile: PcRuntimeProfile,
        executablePath: String? = null
    ): PcRuntimeOperationResult<GameContainerRecord> {
        if (!PcGameContainerStore.isValidContainerId(containerId)) {
            return PcRuntimeOperationResult.Error("Invalid container identifier.")
        }
        operationLock.lock()
        try {
            val existing = PcGameContainerStore.load(context, containerId)
                ?: return PcRuntimeOperationResult.Error("Container $containerId does not exist or failed validation.")
            val updated = runCatching {
                PcGameContainerStore.createOrUpdate(
                    context = context,
                    containerId = existing.containerId,
                    gameTitle = existing.gameTitle,
                    source = existing.source,
                    steamAppId = existing.steamAppId,
                    executablePath = executablePath ?: existing.executablePath,
                    profile = profile,
                    compatibilityStatus = existing.compatibilityStatus
                )
            }.getOrElse { e ->
                appendLog(context, "ERROR: Failed to update container $containerId: ${e.message ?: "unknown error"}")
                return PcRuntimeOperationResult.Error(e.message ?: "Failed to update container.")
            }
            appendLog(context, "Updated container ${updated.containerId} profile (${profile.cpuTranslator.label} / ${profile.graphicsTranslator.label}).")
            return PcRuntimeOperationResult.Success(updated, "Container configuration saved.")
        } finally {
            operationLock.unlock()
        }
    }

    fun listGameContainers(context: Context): List<GameContainerRecord> =
        PcGameContainerStore.listAll(context)

    fun validateGameInstallation(
        context: Context,
        containerId: String
    ): PcGameValidationResult {
        if (!PcGameContainerStore.isValidContainerId(containerId)) {
            return PcGameValidationResult(
                isValid = false,
                containerId = containerId,
                executablePath = null,
                executableSizeBytes = null,
                issues = listOf("Invalid container identifier.")
            )
        }
        val record = PcGameContainerStore.load(context, containerId)
            ?: return PcGameValidationResult(
                isValid = false,
                containerId = containerId,
                executablePath = null,
                executableSizeBytes = null,
                issues = listOf("Container $containerId was not found or failed integrity checks.")
            )
        val issues = mutableListOf<String>()
        val exePath = record.executablePath
        var exeSize: Long? = null
        if (exePath.isNullOrBlank()) {
            issues += "No Windows executable path configured for '${record.gameTitle}'."
        } else {
            val exeFile = File(exePath)
            val exeJavaPath = runCatching { exeFile.toPath() }.getOrNull()
            when {
                exeJavaPath == null -> issues += "Invalid executable path."
                Files.isSymbolicLink(exeJavaPath) -> issues += "Executable path must not be a symbolic link."
                !Files.exists(exeJavaPath, LinkOption.NOFOLLOW_LINKS) -> issues += "Executable does not exist."
                !Files.isRegularFile(exeJavaPath, LinkOption.NOFOLLOW_LINKS) -> issues += "Executable path is not a regular file."
                !exeFile.name.endsWith(".exe", ignoreCase = true) ->
                    issues += "Configured file is not a Windows .exe binary: ${exeFile.name}"
                !exeFile.canRead() -> issues += "Executable file is not readable."
                else -> {
                    val len = exeFile.length()
                    exeSize = len
                    if (len < 2L || !hasPeMzHeader(exeFile)) {
                        issues += "Configured .exe does not contain a valid Windows MZ/PE header."
                    }
                }
            }
        }
        val prefixDir = File(record.winePrefixPath)
        if (!prefixDir.exists() || !prefixDir.isDirectory || Files.isSymbolicLink(prefixDir.toPath())) {
            issues += "Container Wine prefix directory is missing or unsafe."
        }
        return PcGameValidationResult(
            isValid = issues.isEmpty(),
            containerId = containerId,
            executablePath = exePath?.let { File(it).name },
            executableSizeBytes = exeSize,
            issues = issues
        )
    }

    fun getGameCompatibility(
        context: Context,
        requirements: GameCompatibilityRequirements,
        capabilitiesOverride: DeviceCapabilities? = null
    ): GameCompatibilityAssessment {
        val deviceAssessment = if (capabilitiesOverride != null) {
            CompatibilityGate.assess(capabilitiesOverride)
        } else {
            synchronized(stateLock) { lastAssessment } ?: assessDeviceCompatibility(context)
        }
        val installed = getInstalledComponents(context)
        val installedTypes = installed.map { it.componentType }.toSet()
        val installedVersions = installed.associate { it.componentType to it.version }
        return CompatibilityGate.assessGame(deviceAssessment, requirements, installedTypes, installedVersions)
    }

    fun getGameProcessStatus(containerId: String): PcProcessStatus =
        PcProcessStatus(
            containerId = containerId,
            lifecycle = PcProcessLifecycle.IDLE,
            message = "No active Windows runtime process (Milestone 2 execution backend not yet installed)."
        )

    fun launchGame(
        context: Context,
        containerId: String,
        capabilitiesOverride: DeviceCapabilities? = null
    ): PcRuntimeOperationResult<PcProcessStatus> {
        operationLock.lock()
        try {
            val assessment = assessDeviceCompatibility(context, capabilitiesOverride)
            when (val decision = CompatibilityGate.enforce(assessment)) {
                is GateDecision.Blocked -> {
                    appendLog(context, "Blocked launchGame($containerId): ${decision.status.label}")
                    return PcRuntimeOperationResult.Blocked(decision.status, decision.reasons)
                }
                is GateDecision.Allowed -> Unit
            }

            if (!PcGameContainerStore.isValidContainerId(containerId)) {
                appendLog(context, "Blocked launchGame: invalid containerId.")
                return PcRuntimeOperationResult.Blocked(null, listOf("Invalid container identifier."))
            }

            val record = PcGameContainerStore.load(context, containerId)
                ?: return PcRuntimeOperationResult.Error("Container $containerId does not exist or failed validation.")

            if (record.compatibilityStatus == GameCompatibilityStatus.UNSUPPORTED) {
                val reason = "'${record.gameTitle}' is classified as Unsupported."
                appendLog(context, "Blocked launchGame($containerId): $reason")
                return PcRuntimeOperationResult.Blocked(null, listOf(reason))
            }

            val installedTypes = getInstalledComponents(context).map { it.componentType }.toSet()
            val missingBaseline = PcComponentType.entries.filter {
                it.requiredForBaseline && it !in installedTypes
            }
            if (missingBaseline.isNotEmpty()) {
                val reason = "Cannot launch '${record.gameTitle}' locally: missing baseline runtime components (" +
                    missingBaseline.joinToString(", ") { it.displayName } + ")."
                appendLog(context, "Blocked launchGame($containerId): $reason")
                return PcRuntimeOperationResult.Unavailable(reason)
            }

            val validation = validateGameInstallation(context, containerId)
            if (!validation.isValid) {
                val reason = validation.issues.joinToString(" ")
                appendLog(context, "Blocked launchGame($containerId): $reason")
                return PcRuntimeOperationResult.Blocked(null, validation.issues)
            }

            val reason = "Local Windows executable launcher (Milestone 2) is not yet implemented or verified on physical hardware."
            appendLog(context, "Unavailable launchGame($containerId): $reason")
            return PcRuntimeOperationResult.Unavailable(reason)
        } finally {
            operationLock.unlock()
        }
    }

    fun stopGame(
        context: Context,
        containerId: String
    ): PcRuntimeOperationResult<PcProcessStatus> {
        operationLock.lock()
        try {
            appendLog(context, "stopGame($containerId): no active PC runtime process.")
            return PcRuntimeOperationResult.Success(
                getGameProcessStatus(containerId),
                "No active process to stop."
            )
        } finally {
            operationLock.unlock()
        }
    }

    fun formatDiagnosticsReport(
        context: Context,
        capabilitiesOverride: DeviceCapabilities? = null
    ): String {
        val snapshot = getRuntimeStatus(context, capabilitiesOverride)
        val caps = snapshot.assessment.capabilities
        val containers = listGameContainers(context)
        return buildString {
            appendLine("=== Aeternum PC Gaming Runtime Diagnostics (Milestone 1) ===")
            appendLine("Generated: ${timestampFormatter.format(Instant.ofEpochMilli(snapshot.generatedAtMs))}")
            appendLine("Runtime State: ${snapshot.state.label}")
            appendLine("Gate Status: ${snapshot.assessment.status.label}")
            appendLine("Allows Runtime Ops: ${snapshot.assessment.allowsRuntimeOperations}")
            appendLine("Windows Execution Verified on Hardware: No (Milestone 2 pending)")
            appendLine("Trusted Component Signing Keys Configured: ${snapshot.trustedSigningKeysConfigured}")
            appendLine("Summary: ${snapshot.assessment.summary}")
            appendLine()
            appendLine("--- Device Capabilities ---")
            append(caps.formatSummary())
            appendLine()
            appendLine("--- Compatibility Checks ---")
            snapshot.assessment.checks.forEach { check ->
                val tag = if (check.mandatory) "MANDATORY" else "INFO"
                appendLine("[${check.outcome.label}] [$tag] ${check.title}: ${check.measuredValue}")
                appendLine("  Requirement: ${check.requirement}")
                appendLine("  Note: ${check.explanation}")
            }
            if (snapshot.assessment.blockingReasons.isNotEmpty()) {
                appendLine()
                appendLine("--- Blocking Reasons ---")
                snapshot.assessment.blockingReasons.forEach { appendLine("- $it") }
            }
            appendLine()
            appendLine("--- Runtime Components & Licensing ---")
            val installedByType = snapshot.installedComponents.associateBy { it.componentType }
            PcComponentType.entries.forEach { type ->
                val inst = installedByType[type]
                val status = if (inst != null) "INSTALLED v${inst.version} (verified=${inst.signatureVerified})" else "NOT INSTALLED"
                val req = if (type.requiredForBaseline) "REQUIRED" else "OPTIONAL"
                appendLine("- ${type.displayName} [$req]: $status")
                appendLine("  License: ${type.licenseId} · Upstream: ${type.upstreamRepo}")
                appendLine("  Notes: ${type.redistributionNotes}")
            }
            appendLine()
            appendLine("--- Isolation & Containers ---")
            appendLine("Runtime Root: $REDACTED_RUNTIME_ROOT")
            appendLine("Containers: ${containers.size}")
            containers.take(10).forEach { c ->
                appendLine("- ${c.gameTitle} (${c.containerId}) · ${c.source.label} · ${c.compatibilityStatus.label}")
            }
            appendLine()
            appendLine("--- Recent Runtime Logs ---")
            if (snapshot.recentLogs.isEmpty()) {
                appendLine("(none)")
            } else {
                snapshot.recentLogs.takeLast(25).forEach { appendLine(redactSensitivePaths(context, it)) }
            }
        }
    }

    internal fun resetStateForRecoveryTest() {
        synchronized(stateLock) {
            currentState = PcRuntimeState.UNINITIALIZED
            lastStatusMessage = "Runtime not yet initialized."
            lastAssessment = null
        }
    }

    private fun hasPeMzHeader(file: File): Boolean = runCatching {
        file.inputStream().use { input ->
            val hdr = ByteArray(2)
            val r = input.read(hdr)
            r == 2 && hdr[0] == 0x4D.toByte() && hdr[1] == 0x5A.toByte()
        }
    }.getOrDefault(false)

    private fun redactSensitivePaths(context: Context, line: String): String {
        val noBackup = runCatching { context.noBackupFilesDir.absolutePath }.getOrNull()
        val files = runCatching { context.filesDir.absolutePath }.getOrNull()
        var out = line
        if (!noBackup.isNullOrBlank()) out = out.replace(noBackup, "<app_no_backup>")
        if (!files.isNullOrBlank()) out = out.replace(files, "<app_files>")
        return out
    }

    private fun buildSnapshot(
        context: Context,
        assessment: DeviceCompatibilityAssessment,
        installed: List<InstalledPcComponent>,
        missingBaseline: List<PcComponentType>
    ): PcRuntimeStatusSnapshot {
        val state: PcRuntimeState
        val msg: String
        synchronized(stateLock) {
            state = when {
                !assessment.allowsRuntimeOperations && assessment.status == DeviceCompatibilityStatus.INCOMPATIBLE ->
                    PcRuntimeState.BLOCKED_INCOMPATIBLE
                !assessment.allowsRuntimeOperations ->
                    PcRuntimeState.BLOCKED_UNABLE_TO_VERIFY
                currentState == PcRuntimeState.ERROR -> PcRuntimeState.ERROR
                missingBaseline.isNotEmpty() -> PcRuntimeState.NOT_READY_MISSING_COMPONENTS
                currentState == PcRuntimeState.READY -> PcRuntimeState.READY
                else -> PcRuntimeState.UNINITIALIZED
            }
            msg = when (state) {
                PcRuntimeState.BLOCKED_INCOMPATIBLE ->
                    "Blocked: ${assessment.blockingReasons.firstOrNull() ?: "Incompatible device."}"
                PcRuntimeState.BLOCKED_UNABLE_TO_VERIFY ->
                    "Blocked: ${assessment.blockingReasons.firstOrNull() ?: "Unable to verify mandatory device capabilities."}"
                PcRuntimeState.NOT_READY_MISSING_COMPONENTS ->
                    "Missing baseline components: ${missingBaseline.joinToString(", ") { it.displayName }}."
                else -> lastStatusMessage
            }
        }
        return PcRuntimeStatusSnapshot(
            state = state,
            assessment = assessment,
            installedComponents = installed,
            missingBaselineComponents = missingBaseline,
            containerCount = PcGameContainerStore.listAll(context).size,
            runtimeRootPath = REDACTED_RUNTIME_ROOT,
            trustedSigningKeysConfigured = PcComponentRegistry.hasTrustedSigningKeys(),
            windowsExecutionVerifiedOnHardware = false,
            statusMessage = msg,
            recentLogs = getRuntimeLogs(context).map { redactSensitivePaths(context, it) }
        )
    }

    private fun appendLog(context: Context, message: String) {
        val sanitized = redactSensitivePaths(context, message)
        val line = "[${timestampFormatter.format(Instant.now())}] $sanitized"
        synchronized(logLock) {
            if (logBuffer.size >= MAX_LOG_LINES) {
                logBuffer.removeFirst()
            }
            logBuffer.addLast(line)
            runCatching {
                val dir = PcRuntimeDirectories.logsDir(context)
                if ((dir.exists() || dir.mkdirs()) && !Files.isSymbolicLink(dir.toPath())) {
                    val file = File(dir, LOG_FILE_NAME)
                    if (Files.isSymbolicLink(file.toPath())) return@runCatching
                    if (file.exists() && file.length() > MAX_LOG_FILE_BYTES) {
                        val kept = file.readLines(Charsets.UTF_8).takeLast(MAX_LOG_LINES / 2)
                        PcComponentRegistry.writeAtomic(file, kept.joinToString("\n", postfix = "\n"))
                    }
                    file.appendText(line + "\n", Charsets.UTF_8)
                }
            }
        }
    }

    private fun loadPersistedLogsLocked(context: Context) {
        runCatching {
            val file = File(PcRuntimeDirectories.logsDir(context), LOG_FILE_NAME)
            if (!file.exists() || Files.isSymbolicLink(file.toPath())) return
            file.readLines(Charsets.UTF_8)
                .takeLast(MAX_LOG_LINES)
                .forEach { logBuffer.addLast(it) }
        }
    }
}
