package com.cyndyr.crossworlds.pcruntime

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import androidx.test.core.app.ApplicationProvider
import com.cyndyr.crossworlds.data.GameDataInspector
import com.cyndyr.crossworlds.data.GameEngine
import com.cyndyr.crossworlds.data.GameProfile
import com.cyndyr.crossworlds.data.GameProfileStore
import com.cyndyr.crossworlds.data.ProfileRuntimeMode
import com.cyndyr.crossworlds.data.ValidationStatus
import com.cyndyr.crossworlds.runtime.EngineRegistry
import com.cyndyr.crossworlds.runtime.UnityPcRuntimeAdapter
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UnityGameSupportTest {

    companion object {
        private const val AUTHORITY = "com.cyndyr.crossworlds.test.unity.saf"
    }

    private lateinit var context: Context
    private lateinit var tempRoot: File

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        tempRoot = File(context.cacheDir, "unity_saf_test_${System.nanoTime()}").apply { mkdirs() }
        UnityTestSafProvider.rootDir = tempRoot
        val info = ProviderInfo().apply {
            authority = AUTHORITY
            exported = true
            grantUriPermissions = true
        }
        Robolectric.buildContentProvider(UnityTestSafProvider::class.java).create(info)
        PcRuntimeManager.resetStateForRecoveryTest()
    }

    @After
    fun tearDown() {
        tempRoot.deleteRecursively()
        PcRuntimeManager.resetStateForRecoveryTest()
    }

    private fun buildMinimalPeExecutable(machine: Int): ByteArray {
        val peOffset = 0x80
        val out = ByteArray(peOffset + 16)
        out[0] = 'M'.code.toByte()
        out[1] = 'Z'.code.toByte()
        ByteBuffer.wrap(out, 0x3C, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(peOffset)
        out[peOffset] = 'P'.code.toByte()
        out[peOffset + 1] = 'E'.code.toByte()
        out[peOffset + 2] = 0
        out[peOffset + 3] = 0
        out[peOffset + 4] = (machine and 0xFF).toByte()
        out[peOffset + 5] = ((machine shr 8) and 0xFF).toByte()
        return out
    }

    private fun compatibleCaps(supportedAbis: List<String> = listOf("arm64-v8a")) = DeviceCapabilities(
        deviceManufacturer = "TestOEM",
        deviceModel = "TestPhone",
        androidRelease = "14",
        apiLevel = 34,
        targetSdkVersion = 36,
        osArchProperty = "aarch64",
        kernelVersion = "6.1.0",
        supportedAbis = supportedAbis,
        isArm64 = "arm64-v8a" in supportedAbis,
        isX86_64 = "x86_64" in supportedAbis,
        cpuCores = 8,
        totalRamMb = 8192L,
        availableRamMb = 4096L,
        isLowMemory = false,
        totalInternalStorageMb = 128000L,
        availableInternalStorageMb = 16384L,
        isInternalStorageWritable = true,
        gpuVendor = "Qualcomm",
        gpuRenderer = "Adreno (TM) 740",
        glesMajor = 3,
        glesMinor = 2,
        hasVulkan = true,
        vulkanHardwareLevel = 1,
        vulkanVersionRaw = (1 shl 22) or (3 shl 12),
        vulkanDeqpLevel = null,
        pageSizeBytes = 4096L,
        selinuxEnforcing = "Enforcing",
        thermalStatus = 0,
        nativeLibraryDir = "/data/app/lib/arm64"
    )

    @Test
    fun inspectsIl2Cpp64BitUnityFolderAndIgnoresCrashHandler() {
        val gameDir = File(tempRoot, "HollowTest").apply { mkdirs() }
        File(gameDir, "UnityCrashHandler64.exe").writeBytes(buildMinimalPeExecutable(0x8664))
        File(gameDir, "HollowTest.exe").writeBytes(buildMinimalPeExecutable(0x8664))
        File(gameDir, "UnityPlayer.dll").writeBytes(buildMinimalPeExecutable(0x8664))
        File(gameDir, "GameAssembly.dll").writeBytes(buildMinimalPeExecutable(0x8664))
        val dataDir = File(gameDir, "HollowTest_Data").apply { mkdirs() }
        File(dataDir, "globalgamemanagers").writeBytes("UnityFS\u0000\u00002022.3.45f1\u0000".toByteArray())
        File(dataDir, "StreamingAssets").mkdirs()

        val treeUri = DocumentsContract.buildTreeDocumentUri(AUTHORITY, "HollowTest")
        val info = GameDataInspector.inspectEntry(context, treeUri.toString(), GameEngine.UNITY)

        assertEquals(ValidationStatus.VALID_UNITY, info.status)
        assertTrue(info.status.isVerified)
        assertEquals(GameEngine.UNITY, info.engine)
        assertEquals("HollowTest.exe", info.dataFileName)
        assertEquals("HollowTest", info.detectedTitle)
        assertEquals("IL2CPP", info.scriptingBackend)
        assertEquals("2022.3.45f1", info.engineVersion)
        assertEquals("x86_64", info.architecture)
        assertTrue(info.hasStreamingAssets)
        assertTrue(info.recommendedConfig?.contains("Box64") == true)
    }

    @Test
    fun inspectsMono32BitUnityFolderWithAutoEngineHint() {
        val gameDir = File(tempRoot, "MonoIndie").apply { mkdirs() }
        File(gameDir, "MonoIndie.exe").writeBytes(buildMinimalPeExecutable(0x014C))
        File(gameDir, "UnityPlayer.dll").writeBytes(buildMinimalPeExecutable(0x014C))
        File(gameDir, "MonoBleedingEdge").mkdirs()
        val dataDir = File(gameDir, "MonoIndie_Data").apply { mkdirs() }
        File(dataDir, "data.unity3d").writeBytes("header2021.3.16f1".toByteArray())
        File(dataDir, "Managed").mkdirs()

        val treeUri = DocumentsContract.buildTreeDocumentUri(AUTHORITY, "MonoIndie")
        // Also verifies auto-detection when caller starts with default GameMaker hint
        val info = GameDataInspector.inspectEntry(context, treeUri.toString(), GameEngine.GAMEMAKER)

        assertEquals(ValidationStatus.VALID_UNITY, info.status)
        assertEquals(GameEngine.UNITY, info.engine)
        assertEquals("Mono", info.scriptingBackend)
        assertEquals("x86", info.architecture)
        assertEquals("2021.3.16f1", info.engineVersion)
        assertTrue(info.recommendedConfig?.contains("Box86") == true)
    }

    @Test
    fun rejectsCrashHandlerOnlyNonPeExeAndArbitraryNonUnityFolders() {
        // 1. Unity data + crash handler only -> MISSING_DATA_FILE
        val crashOnlyDir = File(tempRoot, "CrashOnly").apply { mkdirs() }
        File(crashOnlyDir, "UnityCrashHandler64.exe").writeBytes(buildMinimalPeExecutable(0x8664))
        File(crashOnlyDir, "UnityPlayer.dll").writeBytes(buildMinimalPeExecutable(0x8664))
        File(crashOnlyDir, "CrashOnly_Data").apply { mkdirs() }
            .let { File(it, "globalgamemanagers").writeText("2021.3.1f1") }

        val crashUri = DocumentsContract.buildTreeDocumentUri(AUTHORITY, "CrashOnly")
        val crashInfo = GameDataInspector.inspectEntry(context, crashUri.toString(), GameEngine.UNITY)
        assertEquals(ValidationStatus.MISSING_DATA_FILE, crashInfo.status)
        assertEquals(GameEngine.UNITY, crashInfo.engine)
        assertFalse(crashInfo.status.isVerified)

        // 2. Corrupt .exe without MZ header -> INVALID_CONTAINER
        val badExeDir = File(tempRoot, "CorruptUnity").apply { mkdirs() }
        File(badExeDir, "CorruptUnity.exe").writeText("not-a-windows-pe-binary")
        File(badExeDir, "UnityPlayer.dll").writeBytes(buildMinimalPeExecutable(0x8664))
        val badExeUri = DocumentsContract.buildTreeDocumentUri(AUTHORITY, "CorruptUnity")
        val badExeInfo = GameDataInspector.inspectEntry(context, badExeUri.toString(), GameEngine.UNITY)
        assertEquals(ValidationStatus.INVALID_CONTAINER, badExeInfo.status)
        assertFalse(badExeInfo.status.isVerified)

        // 3. Random folder with non-Unity .exe -> not verified as Unity
        val randomDir = File(tempRoot, "RandomTool").apply { mkdirs() }
        File(randomDir, "random.exe").writeBytes(buildMinimalPeExecutable(0x8664))
        val randomUri = DocumentsContract.buildTreeDocumentUri(AUTHORITY, "RandomTool")
        val randomInfo = GameDataInspector.inspectEntry(context, randomUri.toString(), GameEngine.UNITY)
        assertEquals(ValidationStatus.MISSING_DATA_FILE, randomInfo.status)
        assertFalse(randomInfo.status.isVerified)
    }

    @Test
    fun unityAdapterProfileAndPcRuntimeBridgeEnforceGateAndContainerIsolation() {
        assertEquals(UnityPcRuntimeAdapter, EngineRegistry.forEngine(GameEngine.UNITY))

        val gameDir = File(tempRoot, "CelesteSample").apply { mkdirs() }
        File(gameDir, "CelesteSample.exe").writeBytes(buildMinimalPeExecutable(0x8664))
        File(gameDir, "UnityPlayer.dll").writeBytes(buildMinimalPeExecutable(0x8664))
        File(gameDir, "GameAssembly.dll").writeBytes(buildMinimalPeExecutable(0x8664))
        val dataDir = File(gameDir, "CelesteSample_Data").apply { mkdirs() }
        File(dataDir, "level0").writeBytes(ByteArray(32))

        val uri = DocumentsContract.buildTreeDocumentUri(AUTHORITY, "CelesteSample").toString()
        val validation = UnityPcRuntimeAdapter.validate(context, uri)
        assertEquals(ValidationStatus.VALID_UNITY, validation.status)

        val report = UnityPcRuntimeAdapter.compatibilityReport(validation)
        assertFalse(report.executionSupported)
        assertTrue(report.recommendedConfig.contains("DXVK"))

        // Profile round-trip with Unity override & PC Runtime mode
        val profile = GameProfile(
            engineOverrideKey = "unity",
            runtimeMode = ProfileRuntimeMode.PC_RUNTIME
        )
        GameProfileStore.save(context, uri, profile)
        val loadedProfile = GameProfileStore.load(context, uri)
        assertEquals(GameEngine.UNITY, loadedProfile.resolveEngine(GameEngine.UNKNOWN))
        assertEquals(ProfileRuntimeMode.PC_RUNTIME, loadedProfile.runtimeMode)
        GameProfileStore.delete(context, uri)

        // Saves sentinel stays untouched when PC runtime containers are created
        val savesDir = File(context.filesDir, "saves").apply { mkdirs() }
        val sentinel = File(savesDir, "keep_native_save.txt").apply { writeText("intact") }

        // Compatible device -> isolated container created, honest NeedsPcRuntime because signed Wine/Box64 missing
        val compatLaunch = UnityPcRuntimeBridge.prepareAndAttemptLaunch(
            context = context,
            gameUri = uri,
            gameTitle = "CelesteSample",
            validation = validation,
            capabilitiesOverride = compatibleCaps()
        )
        assertTrue(compatLaunch is UnityLaunchOutcome.NeedsPcRuntime)
        val containerId = (compatLaunch as UnityLaunchOutcome.NeedsPcRuntime).containerId
        assertNotNull(containerId)
        val container = PcGameContainerStore.load(context, containerId!!)
        assertNotNull(container)
        assertEquals(PcCpuTranslator.BOX64, container!!.runtimeProfile.cpuTranslator)
        assertEquals(PcGraphicsTranslator.DXVK, container.runtimeProfile.graphicsTranslator)

        // Incompatible device (32-bit only ABI) -> strictly blocked by CompatibilityGate
        val blockedLaunch = UnityPcRuntimeBridge.prepareAndAttemptLaunch(
            context = context,
            gameUri = uri,
            gameTitle = "CelesteSample",
            validation = validation,
            capabilitiesOverride = compatibleCaps(supportedAbis = listOf("armeabi-v7a"))
        )
        assertTrue(blockedLaunch is UnityLaunchOutcome.Blocked)

        // Cleanup container & check saves untouched
        assertTrue(PcGameContainerStore.deleteContainer(context, containerId))
        assertNull(PcGameContainerStore.load(context, containerId))
        assertTrue(sentinel.exists())
        assertEquals("intact", sentinel.readText())
        sentinel.delete()
    }

    class UnityTestSafProvider : ContentProvider() {
        companion object {
            var rootDir: File = File(".")
        }

        private val defaultDocProjection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_FLAGS,
            DocumentsContract.Document.COLUMN_SIZE
        )

        override fun onCreate(): Boolean = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?
        ): Cursor? {
            val segments = uri.pathSegments
            val docId = DocumentsContract.getDocumentId(uri)
            val cursor = MatrixCursor(projection ?: defaultDocProjection)
            val target = resolveFile(docId)
            if (segments.lastOrNull() == "children") {
                target.listFiles()?.sortedBy { it.name }?.forEach { child ->
                    appendRow(cursor, child)
                }
            } else if (target.exists()) {
                appendRow(cursor, target)
            }
            return cursor
        }

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
            val docId = DocumentsContract.getDocumentId(uri)
            return ParcelFileDescriptor.open(resolveFile(docId), ParcelFileDescriptor.MODE_READ_ONLY)
        }

        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

        private fun resolveFile(documentId: String): File {
            if (documentId == ".") return rootDir
            val target = File(rootDir, documentId).canonicalFile
            val base = rootDir.canonicalFile
            require(target == base || target.path.startsWith(base.path + File.separator)) {
                "Path traversal blocked: $documentId"
            }
            return target
        }

        private fun relPath(file: File): String {
            val base = rootDir.canonicalFile
            val target = file.canonicalFile
            return if (target == base) "." else target.relativeTo(base).path.replace(File.separatorChar, '/')
        }

        private fun appendRow(cursor: MatrixCursor, file: File) {
            val docId = relPath(file)
            val mime = if (file.isDirectory) DocumentsContract.Document.MIME_TYPE_DIR else "application/octet-stream"
            val row = cursor.newRow()
            for (col in cursor.columnNames) {
                when (col) {
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID -> row.add(col, docId)
                    DocumentsContract.Document.COLUMN_MIME_TYPE -> row.add(col, mime)
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME -> row.add(col, file.name)
                    DocumentsContract.Document.COLUMN_LAST_MODIFIED -> row.add(col, file.lastModified())
                    DocumentsContract.Document.COLUMN_FLAGS -> row.add(col, 0)
                    DocumentsContract.Document.COLUMN_SIZE -> row.add(col, if (file.isFile) file.length() else 0L)
                    else -> row.add(col, null)
                }
            }
        }
    }
}
