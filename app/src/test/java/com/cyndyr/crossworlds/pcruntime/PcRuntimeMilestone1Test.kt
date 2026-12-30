package com.cyndyr.crossworlds.pcruntime

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PcRuntimeMilestone1Test {

    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    private fun baseCompatibleCaps(
        apiLevel: Int = 34,
        supportedAbis: List<String> = listOf("arm64-v8a"),
        totalRamMb: Long? = 8192L,
        availableRamMb: Long? = 4096L,
        availableStorageMb: Long? = 16384L,
        storageWritable: Boolean? = true,
        glesMajor: Int? = 3,
        glesMinor: Int? = 2,
        hasVulkan: Boolean? = true,
        vulkanHardwareLevel: Int? = 1,
        pageSizeBytes: Long? = 4096L,
        gpuRenderer: String? = "Adreno (TM) 740"
    ): DeviceCapabilities = DeviceCapabilities(
        deviceManufacturer = "TestOEM",
        deviceModel = "TestDevice",
        androidRelease = "14",
        apiLevel = apiLevel,
        targetSdkVersion = 36,
        osArchProperty = "aarch64",
        kernelVersion = "6.1.0",
        supportedAbis = supportedAbis,
        isArm64 = supportedAbis.contains("arm64-v8a"),
        isX86_64 = supportedAbis.contains("x86_64"),
        cpuCores = 8,
        totalRamMb = totalRamMb,
        availableRamMb = availableRamMb,
        isLowMemory = false,
        totalInternalStorageMb = 128000L,
        availableInternalStorageMb = availableStorageMb,
        isInternalStorageWritable = storageWritable,
        gpuVendor = "Qualcomm",
        gpuRenderer = gpuRenderer,
        glesMajor = glesMajor,
        glesMinor = glesMinor,
        hasVulkan = hasVulkan,
        vulkanHardwareLevel = vulkanHardwareLevel,
        vulkanVersionRaw = (1 shl 22) or (3 shl 12),
        vulkanDeqpLevel = null,
        pageSizeBytes = pageSizeBytes,
        selinuxEnforcing = "Enforcing",
        thermalStatus = 0,
        nativeLibraryDir = "/data/app/lib/arm64"
    )

    private fun baselineVersions(): Map<PcComponentType, String> = mapOf(
        PcComponentType.LINUX_USERSPACE to "12.0",
        PcComponentType.WINE to "9.0",
        PcComponentType.BOX64 to "0.3.2"
    )

    private fun validEvidence(
        gameId: String = "steam:12345",
        versions: Map<PcComponentType, String> = baselineVersions(),
        abi: String = "arm64-v8a",
        pageSizeBytes: Long = 4096L,
        launchedLocally: Boolean = true,
        renderedGraphics: Boolean = true,
        cleanShutdown: Boolean = true
    ) = VerifiedExecutionEvidence(
        gameIdOrExe = gameId,
        deviceModel = "TestDevice",
        androidApi = 34,
        deviceAbi = abi,
        pageSizeBytes = pageSizeBytes,
        componentVersions = versions,
        testedAtMs = 1_700_000_000_000L,
        launchedLocally = launchedLocally,
        renderedGraphics = renderedGraphics,
        cleanShutdown = cleanShutdown,
        notes = "Verified locally on physical device"
    )

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    @Test
    fun deviceProbeReturnsNonCrashingSnapshot() {
        val caps = DeviceCapabilities.probe(context)
        assertTrue(caps.apiLevel > 0)
        assertTrue(caps.cpuCores >= 1)
        assertNotNull(caps.formatSummary())
    }

    @Test
    fun compatibleDevicePassesAllMandatoryChecks() {
        val assessment = CompatibilityGate.assess(baseCompatibleCaps())
        assertEquals(DeviceCompatibilityStatus.COMPATIBLE, assessment.status)
        assertTrue(assessment.allowsRuntimeOperations)
        assertTrue(assessment.blockingReasons.isEmpty())
    }

    @Test
    fun nonArm64IsIncompatibleAndBlocked() {
        val assessment = CompatibilityGate.assess(
            baseCompatibleCaps(supportedAbis = listOf("armeabi-v7a"))
        )
        assertEquals(DeviceCompatibilityStatus.INCOMPATIBLE, assessment.status)
        assertFalse(assessment.allowsRuntimeOperations)
        assertTrue(CompatibilityGate.enforce(assessment) is GateDecision.Blocked)
    }

    @Test
    fun lowApiLevelIsIncompatible() {
        val assessment = CompatibilityGate.assess(baseCompatibleCaps(apiLevel = 24))
        assertEquals(DeviceCompatibilityStatus.INCOMPATIBLE, assessment.status)
        assertFalse(assessment.allowsRuntimeOperations)
    }

    @Test
    fun ramThresholdsEnforcedAccurately() {
        val tooLow = CompatibilityGate.assess(baseCompatibleCaps(totalRamMb = 2048L))
        assertEquals(DeviceCompatibilityStatus.INCOMPATIBLE, tooLow.status)
        assertFalse(tooLow.allowsRuntimeOperations)

        val partial = CompatibilityGate.assess(baseCompatibleCaps(totalRamMb = 3584L))
        assertEquals(DeviceCompatibilityStatus.PARTIALLY_COMPATIBLE, partial.status)
        assertTrue(partial.allowsRuntimeOperations)
    }

    @Test
    fun unknownVulkanHardwareLevelAndGlesStayHonest() {
        val unknownVkLevel = baseCompatibleCaps(hasVulkan = true, vulkanHardwareLevel = null)
        assertTrue(unknownVkLevel.vulkanVersionLabel.contains("unknown", ignoreCase = true))
        val assessment = CompatibilityGate.assess(unknownVkLevel)
        val vkCheck = assessment.checks.first { it.id == "vulkan_support" }
        assertEquals(CheckOutcome.WARN, vkCheck.outcome)
        assertEquals(DeviceCompatibilityStatus.PARTIALLY_COMPATIBLE, assessment.status)

        val unknownGles = baseCompatibleCaps(glesMajor = null, glesMinor = null)
        assertEquals("Unknown", unknownGles.glesLabel)
    }

    @Test
    fun missingVulkanAndUnwritableOrLowStorageBlockRuntime() {
        val noVk = CompatibilityGate.assess(baseCompatibleCaps(hasVulkan = false, vulkanHardwareLevel = null))
        assertEquals(DeviceCompatibilityStatus.INCOMPATIBLE, noVk.status)

        val readOnly = CompatibilityGate.assess(baseCompatibleCaps(storageWritable = false))
        assertEquals(DeviceCompatibilityStatus.INCOMPATIBLE, readOnly.status)

        val lowStorage = CompatibilityGate.assess(baseCompatibleCaps(availableStorageMb = 512L))
        assertEquals(DeviceCompatibilityStatus.INCOMPATIBLE, lowStorage.status)
    }

    @Test
    fun sixteenKbPageSizeIsMarkedExperimental() {
        val assessment = CompatibilityGate.assess(baseCompatibleCaps(pageSizeBytes = 16384L))
        assertEquals(DeviceCompatibilityStatus.EXPERIMENTAL, assessment.status)
        assertTrue(assessment.allowsRuntimeOperations)
    }

    @Test
    fun unknownMandatoryFieldsReturnUnableToVerifyAndBlock() {
        val unknownRam = CompatibilityGate.assess(baseCompatibleCaps(totalRamMb = null))
        assertEquals(DeviceCompatibilityStatus.UNABLE_TO_VERIFY, unknownRam.status)
        assertFalse(unknownRam.allowsRuntimeOperations)

        val unknownPage = CompatibilityGate.assess(baseCompatibleCaps(pageSizeBytes = null))
        assertEquals(DeviceCompatibilityStatus.UNABLE_TO_VERIFY, unknownPage.status)
        assertFalse(unknownPage.allowsRuntimeOperations)

        val unknownStorage = CompatibilityGate.assess(baseCompatibleCaps(availableStorageMb = null))
        assertEquals(DeviceCompatibilityStatus.UNABLE_TO_VERIFY, unknownStorage.status)
        assertFalse(unknownStorage.allowsRuntimeOperations)

        val unknownVulkan = CompatibilityGate.assess(baseCompatibleCaps(hasVulkan = null))
        assertEquals(DeviceCompatibilityStatus.UNABLE_TO_VERIFY, unknownVulkan.status)
        assertFalse(unknownVulkan.allowsRuntimeOperations)
    }

    @Test
    fun gameCompatibilityRequiresStructuredMatchingEvidence() {
        val device = CompatibilityGate.assess(baseCompatibleCaps())
        val installed = baselineVersions()

        val antiCheat = CompatibilityGate.assessGame(
            device,
            GameCompatibilityRequirements(hasAntiCheat = true),
            installed.keys,
            installed
        )
        assertEquals(GameCompatibilityStatus.UNSUPPORTED, antiCheat.status)

        val drm = CompatibilityGate.assessGame(
            device,
            GameCompatibilityRequirements(hasUnsupportedDrm = true),
            installed.keys,
            installed
        )
        assertEquals(GameCompatibilityStatus.UNSUPPORTED, drm.status)

        val steamClient = CompatibilityGate.assessGame(
            device,
            GameCompatibilityRequirements(requiresSteamClientServices = true),
            installed.keys,
            installed
        )
        assertEquals(GameCompatibilityStatus.UNSUPPORTED, steamClient.status)

        // Missing components blocks Verified even with valid evidence
        val missingComponents = CompatibilityGate.assessGame(
            device,
            GameCompatibilityRequirements(gameId = "steam:12345", verifiedEvidence = validEvidence()),
            emptySet(),
            emptyMap()
        )
        assertEquals(GameCompatibilityStatus.UNTESTED, missingComponents.status)

        // Mismatched game ID cannot reuse another game's verification
        val wrongGame = CompatibilityGate.assessGame(
            device,
            GameCompatibilityRequirements(gameId = "steam:99999", verifiedEvidence = validEvidence(gameId = "steam:12345")),
            installed.keys,
            installed
        )
        assertEquals(GameCompatibilityStatus.UNTESTED, wrongGame.status)

        // Mismatched Wine version invalidates verification
        val wrongVersion = CompatibilityGate.assessGame(
            device,
            GameCompatibilityRequirements(
                gameId = "steam:12345",
                verifiedEvidence = validEvidence(versions = installed + (PcComponentType.WINE to "8.0"))
            ),
            installed.keys,
            installed
        )
        assertEquals(GameCompatibilityStatus.UNTESTED, wrongVersion.status)

        // Incomplete execution checklist cannot mark Verified
        val incomplete = CompatibilityGate.assessGame(
            device,
            GameCompatibilityRequirements(
                gameId = "steam:12345",
                verifiedEvidence = validEvidence(renderedGraphics = false)
            ),
            installed.keys,
            installed
        )
        assertEquals(GameCompatibilityStatus.UNTESTED, incomplete.status)

        // Wrong ABI or page size invalidates verification
        val wrongPage = CompatibilityGate.assessGame(
            device,
            GameCompatibilityRequirements(
                gameId = "steam:12345",
                verifiedEvidence = validEvidence(pageSizeBytes = 16384L)
            ),
            installed.keys,
            installed
        )
        assertEquals(GameCompatibilityStatus.UNTESTED, wrongPage.status)

        // Matching ABI, page size, game ID, versions, and complete checklist yields Verified
        val verified = CompatibilityGate.assessGame(
            device,
            GameCompatibilityRequirements(gameId = "steam:12345", verifiedEvidence = validEvidence()),
            installed.keys,
            installed
        )
        assertEquals(GameCompatibilityStatus.VERIFIED, verified.status)
    }

    @Test
    fun runtimeManagerBlocksIncompatibleAndRecoversCleanly() {
        PcRuntimeManager.resetStateForRecoveryTest()

        val blocked = PcRuntimeManager.initializeRuntime(
            context,
            capabilitiesOverride = baseCompatibleCaps(supportedAbis = listOf("armeabi-v7a"))
        )
        assertTrue(blocked is PcRuntimeOperationResult.Blocked)
        assertEquals(DeviceCompatibilityStatus.INCOMPATIBLE, (blocked as PcRuntimeOperationResult.Blocked).status)
        assertEquals(
            PcRuntimeState.BLOCKED_INCOMPATIBLE,
            PcRuntimeManager.getRuntimeStatus(context, baseCompatibleCaps(supportedAbis = listOf("armeabi-v7a"))).state
        )

        val unknownBlocked = PcRuntimeManager.initializeRuntime(
            context,
            capabilitiesOverride = baseCompatibleCaps(pageSizeBytes = null)
        )
        assertTrue(unknownBlocked is PcRuntimeOperationResult.Blocked)
        assertEquals(
            DeviceCompatibilityStatus.UNABLE_TO_VERIFY,
            (unknownBlocked as PcRuntimeOperationResult.Blocked).status
        )

        // Recovery on compatible device transitions cleanly back to NOT_READY_MISSING_COMPONENTS
        val initOk = PcRuntimeManager.initializeRuntime(context, capabilitiesOverride = baseCompatibleCaps())
        assertTrue(initOk is PcRuntimeOperationResult.Success)
        val snapshot = (initOk as PcRuntimeOperationResult.Success).value
        assertEquals(PcRuntimeState.NOT_READY_MISSING_COMPONENTS, snapshot.state)
        assertFalse(snapshot.windowsExecutionVerifiedOnHardware)
        assertFalse(snapshot.trustedSigningKeysConfigured)
        assertTrue(snapshot.missingBaselineComponents.contains(PcComponentType.WINE))
        assertTrue(snapshot.missingBaselineComponents.contains(PcComponentType.BOX64))
        assertTrue(snapshot.missingBaselineComponents.contains(PcComponentType.LINUX_USERSPACE))
    }

    @Test
    fun componentInstallRejectsInsecureVersionsUrlsRedirectsAndUnsignedManifests() {
        val compatible = baseCompatibleCaps()
        val validSha = "a".repeat(64)
        val validSig = Base64.getEncoder().encodeToString("sig".toByteArray())

        // Version traversal tags
        assertFalse(PcComponentRegistry.isValidVersionTag(".."))
        assertFalse(PcComponentRegistry.isValidVersionTag("."))
        assertFalse(PcComponentRegistry.isValidVersionTag(".hidden"))
        assertFalse(PcComponentRegistry.isValidVersionTag("1.0..2"))
        assertTrue(PcComponentRegistry.isValidVersionTag("0.3.2-rc1"))

        // HTTPS and redirect downgrade protection
        assertTrue(PcComponentRegistry.isRedirectUrlAllowed("https://releases.example.org/box64.zip"))
        assertFalse(PcComponentRegistry.isRedirectUrlAllowed("http://releases.example.org/box64.zip"))
        assertFalse(PcComponentRegistry.isRedirectUrlAllowed("https://user:pass@releases.example.org/box64.zip"))
        assertFalse(PcComponentRegistry.isRedirectUrlAllowed("https://releases.example.org/box64.zip#frag"))
        assertFalse(PcComponentRegistry.isRedirectUrlAllowed("https://"))
        assertFalse(PcComponentRegistry.isRedirectUrlAllowed(""))

        val httpManifest = PcComponentManifest(
            componentType = PcComponentType.BOX64,
            version = "0.3.2",
            downloadUrl = "http://example.invalid/box64.zip",
            sha256 = validSha,
            signatureBase64 = validSig,
            supportedAbis = listOf("arm64-v8a")
        )
        assertTrue(PcRuntimeManager.installRuntimeComponent(context, httpManifest, compatible) is PcRuntimeOperationResult.Blocked)

        val badBase64Sig = httpManifest.copy(
            downloadUrl = "https://example.invalid/box64.zip",
            signatureBase64 = "%%%NOT_BASE64%%%"
        )
        assertTrue(PcRuntimeManager.installRuntimeComponent(context, badBase64Sig, compatible) is PcRuntimeOperationResult.Blocked)

        val badVersion = httpManifest.copy(
            downloadUrl = "https://example.invalid/box64.zip",
            version = ".."
        )
        assertTrue(PcRuntimeManager.installRuntimeComponent(context, badVersion, compatible) is PcRuntimeOperationResult.Blocked)

        val badShaManifest = httpManifest.copy(
            downloadUrl = "https://example.invalid/box64.zip",
            sha256 = "not-a-sha"
        )
        assertTrue(PcRuntimeManager.installRuntimeComponent(context, badShaManifest, compatible) is PcRuntimeOperationResult.Blocked)

        val no16KbManifest = httpManifest.copy(
            downloadUrl = "https://example.invalid/box64.zip",
            supports16KbPages = false
        )
        assertTrue(
            PcRuntimeManager.installRuntimeComponent(
                context,
                no16KbManifest,
                baseCompatibleCaps(pageSizeBytes = 16384L)
            ) is PcRuntimeOperationResult.Blocked
        )

        val validManifest = httpManifest.copy(
            downloadUrl = "https://example.invalid/box64.zip",
            supports16KbPages = true
        )
        assertTrue(
            PcRuntimeManager.installRuntimeComponent(context, validManifest, compatible)
                is PcRuntimeOperationResult.Unavailable
        )
    }

    @Test
    fun ecdsaSignatureAndFailClosedPackageVerificationWork() {
        val kpg = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }
        val keyPair = kpg.generateKeyPair()
        val pubB64 = Base64.getEncoder().encodeToString(keyPair.public.encoded)

        val payload = "verified-runtime-payload".toByteArray()
        val pkgFile = File(context.cacheDir, "ecdsa_test_pkg.bin").apply { writeBytes(payload) }
        val signer = Signature.getInstance("SHA256withECDSA").apply {
            initSign(keyPair.private)
            update(payload)
        }
        val sigB64 = Base64.getEncoder().encodeToString(signer.sign())

        assertTrue(PcComponentRegistry.verifyEcdsaSignature(pkgFile, sigB64, pubB64))
        assertFalse(PcComponentRegistry.verifyEcdsaSignature(pkgFile, Base64.getEncoder().encodeToString(byteArrayOf(1, 2, 3)), pubB64))

        // Tamper file -> signature fails
        pkgFile.writeBytes("tampered-runtime-payload".toByteArray())
        assertFalse(PcComponentRegistry.verifyEcdsaSignature(pkgFile, sigB64, pubB64))

        // Empty trusted keys -> always fails closed
        val verifyErr = PcComponentRegistry.verifyPackageForInstall(pkgFile, sha256Hex(payload), sigB64, "official")
        assertNotNull(verifyErr)
        pkgFile.delete()
    }

    @Test
    fun archiveExtractionBlocksZipSlipAbsoluteBackslashSizeAndEntryLimits() {
        val root = File(context.noBackupFilesDir, "pc_runtime/tmp/archive_tests").apply {
            deleteRecursively()
            mkdirs()
        }

        fun makeZip(name: String, entries: List<Pair<String, ByteArray>>): File {
            val f = File(root, name)
            ZipOutputStream(FileOutputStream(f)).use { zos ->
                entries.forEach { (entryName, data) ->
                    zos.putNextEntry(ZipEntry(entryName))
                    zos.write(data)
                    zos.closeEntry()
                }
            }
            return f
        }

        val zipSlip = makeZip("slip.zip", listOf("../escape.txt" to "bad".toByteArray()))
        val stageSlip = File(root, "stage_slip")
        assertTrue(PcComponentRegistry.extractArchiveSafely(zipSlip, stageSlip, root) is ArchiveExtractionResult.Rejected)
        assertFalse(stageSlip.exists())
        assertFalse(File(root, "escape.txt").exists())

        val absZip = makeZip("abs.zip", listOf("/etc/passwd" to "bad".toByteArray()))
        assertTrue(PcComponentRegistry.extractArchiveSafely(absZip, File(root, "stage_abs"), root) is ArchiveExtractionResult.Rejected)

        val winZip = makeZip("win.zip", listOf("bin\\evil.exe" to "bad".toByteArray()))
        assertTrue(PcComponentRegistry.extractArchiveSafely(winZip, File(root, "stage_win"), root) is ArchiveExtractionResult.Rejected)

        val driveZip = makeZip("drive.zip", listOf("C:evil.dll" to "bad".toByteArray()))
        assertTrue(PcComponentRegistry.extractArchiveSafely(driveZip, File(root, "stage_drive"), root) is ArchiveExtractionResult.Rejected)

        val bombZip = makeZip("bomb.zip", listOf("big.bin" to ByteArray(2048)))
        assertTrue(
            PcComponentRegistry.extractArchiveSafely(bombZip, File(root, "stage_bomb"), root, maxTotalBytes = 1024L)
                is ArchiveExtractionResult.Rejected
        )

        val manyZip = makeZip("many.zip", listOf("a.txt" to "1".toByteArray(), "b.txt" to "2".toByteArray()))
        assertTrue(
            PcComponentRegistry.extractArchiveSafely(manyZip, File(root, "stage_many"), root, maxEntries = 1)
                is ArchiveExtractionResult.Rejected
        )

        val safeZip = makeZip("safe.zip", listOf("bin/tool" to "ok".toByteArray()))
        val stageSafe = File(root, "stage_safe")
        val okRes = PcComponentRegistry.extractArchiveSafely(safeZip, stageSafe, root)
        assertTrue(okRes is ArchiveExtractionResult.Extracted)
        assertEquals("ok", File(stageSafe, "bin/tool").readText())
        root.deleteRecursively()
    }

    @Test
    fun fileIntegrityChecksSha256AndElfMagicHeader() {
        val tmp = File(context.cacheDir, "test_elf_check.bin")
        val bytes = byteArrayOf(0x7F, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte(), 2, 1, 1, 0)
        tmp.writeBytes(bytes)
        val sha = sha256Hex(bytes)
        assertTrue(PcComponentRegistry.verifyFileIntegrity(tmp, sha, requireElf = true))
        assertFalse(PcComponentRegistry.verifyFileIntegrity(tmp, "0".repeat(64), requireElf = true))

        val nonElf = File(context.cacheDir, "test_non_elf.bin")
        val nonElfBytes = "not-an-elf".toByteArray()
        nonElf.writeBytes(nonElfBytes)
        val nonElfSha = sha256Hex(nonElfBytes)
        assertTrue(PcComponentRegistry.verifyFileIntegrity(nonElf, nonElfSha, requireElf = false))
        assertFalse(PcComponentRegistry.verifyFileIntegrity(nonElf, nonElfSha, requireElf = true))
        tmp.delete()
        nonElf.delete()
    }

    @Test
    fun corruptedComponentIndexIsDetectedByValidateRuntime() {
        PcRuntimeDirectories.ensureLayout(context)
        val idx = File(PcRuntimeDirectories.componentsDir(context), "components_index.json")
        idx.writeText("{corrupted-json!!!")
        val report = PcRuntimeManager.validateRuntime(context, baseCompatibleCaps())
        assertFalse(report.isValid)
        assertTrue(PcComponentRegistry.isIndexCorrupted())
        assertTrue(report.issues.any { it.contains("corrupted", ignoreCase = true) })
        idx.delete()
    }

    @Test
    fun containerTraversalCorruptionAndIsolationAreEnforced() {
        PcRuntimeDirectories.ensureLayout(context)

        // Path traversal container IDs must be rejected
        assertNull(PcGameContainerStore.load(context, "../../saves/escape"))
        assertFalse(PcGameContainerStore.deleteContainer(context, "../../saves/escape"))
        assertTrue(PcRuntimeManager.launchGame(context, "../../saves/escape", baseCompatibleCaps()) is PcRuntimeOperationResult.Blocked)

        val savesDir = File(context.filesDir, "saves").apply { mkdirs() }
        val sentinelSave = File(savesDir, "existing_save.txt").apply { writeText("keep-me") }

        val createRes = PcRuntimeManager.createGameContainer(
            context = context,
            containerKey = "steam:413150",
            gameTitle = "Example PC Test Entry",
            source = PcGameSource.STEAM_CONNECTED,
            steamAppId = 413150L
        )
        assertTrue(createRes is PcRuntimeOperationResult.Success)
        val record = (createRes as PcRuntimeOperationResult.Success).value
        assertTrue(record.containerPath.contains("pc_runtime"))
        assertTrue(record.winePrefixPath.contains("pc_runtime"))

        // Tamper JSON so winePrefixPath points outside expected isolated prefix -> load rejects it
        val recFile = File(PcRuntimeDirectories.containersDir(context), "${record.containerId}.json")
        val tamperedObj = org.json.JSONObject(recFile.readText()).apply {
            put("winePrefixPath", savesDir.absolutePath)
        }
        recFile.writeText(tamperedObj.toString(2))
        assertNull(PcGameContainerStore.load(context, record.containerId))

        // Corrupted JSON -> load returns null cleanly without crashing
        recFile.writeText("{not-json")
        assertNull(PcGameContainerStore.load(context, record.containerId))

        // Recreate cleanly and verify fake .exe without MZ header fails validation
        val fakeExe = File(context.cacheDir, "fake_game.exe").apply { writeText("not a PE binary") }
        val recreated = PcRuntimeManager.createGameContainer(
            context = context,
            containerKey = "steam:413150",
            gameTitle = "Example PC Test Entry",
            source = PcGameSource.STEAM_CONNECTED,
            steamAppId = 413150L,
            executablePath = fakeExe.absolutePath
        ) as PcRuntimeOperationResult.Success
        val exeVal = PcRuntimeManager.validateGameInstallation(context, recreated.value.containerId)
        assertFalse(exeVal.isValid)
        assertTrue(exeVal.issues.any { it.contains("MZ/PE", ignoreCase = true) })
        fakeExe.delete()

        // Launch remains blocked/unavailable
        val launchRes = PcRuntimeManager.launchGame(context, recreated.value.containerId, baseCompatibleCaps())
        assertTrue(launchRes is PcRuntimeOperationResult.Unavailable)

        // Gate bypass attempt on incompatible device must be blocked before anything else
        val gateBlocked = PcRuntimeManager.launchGame(
            context,
            recreated.value.containerId,
            baseCompatibleCaps(supportedAbis = listOf("armeabi-v7a"))
        )
        assertTrue(gateBlocked is PcRuntimeOperationResult.Blocked)

        // Safe delete leaves existing saves untouched
        assertTrue(PcGameContainerStore.deleteContainer(context, recreated.value.containerId))
        assertNull(PcGameContainerStore.load(context, recreated.value.containerId))
        assertTrue(sentinelSave.exists())
        assertEquals("keep-me", sentinelSave.readText())
    }

    @Test
    fun concurrentInitializationAndContainerOperationsRemainConsistent() {
        val pool = Executors.newFixedThreadPool(6)
        val latch = CountDownLatch(1)
        val failures = AtomicInteger(0)
        val compatible = baseCompatibleCaps()

        val futures = (0 until 12).map { i ->
            pool.submit {
                try {
                    latch.await(5, TimeUnit.SECONDS)
                    if (i % 2 == 0) {
                        val res = PcRuntimeManager.initializeRuntime(context, compatible)
                        if (res !is PcRuntimeOperationResult.Success) failures.incrementAndGet()
                    } else {
                        val res = PcRuntimeManager.createGameContainer(
                            context = context,
                            containerKey = "concurrent:$i",
                            gameTitle = "Concurrent Game $i",
                            source = PcGameSource.IMPORTED_PC
                        )
                        if (res !is PcRuntimeOperationResult.Success) failures.incrementAndGet()
                    }
                    PcRuntimeManager.getRuntimeStatus(context, compatible)
                } catch (_: Throwable) {
                    failures.incrementAndGet()
                }
            }
        }
        latch.countDown()
        futures.forEach { it.get(10, TimeUnit.SECONDS) }
        pool.shutdownNow()

        assertEquals(0, failures.get())
        val all = PcRuntimeManager.listGameContainers(context)
        assertTrue(all.size >= 6)

        // Diagnostics report must redact internal filesystem roots
        val report = PcRuntimeManager.formatDiagnosticsReport(context, compatible)
        assertTrue(report.contains("Milestone 1"))
        assertTrue(report.contains("LGPL-2.1-or-later"))
        assertTrue(report.contains("Windows Execution Verified on Hardware: No"))
        assertTrue(report.contains(PcRuntimeManager.redactedRuntimeRoot()))
        assertFalse(report.contains(context.noBackupFilesDir.absolutePath))
    }
}
