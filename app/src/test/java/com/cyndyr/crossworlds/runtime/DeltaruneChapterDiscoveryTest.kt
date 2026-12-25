package com.cyndyr.crossworlds.runtime

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import androidx.test.core.app.ApplicationProvider
import com.cyndyr.crossworlds.data.AchievementItem
import com.cyndyr.crossworlds.data.AchievementSource
import com.cyndyr.crossworlds.data.AchievementsStore
import com.cyndyr.crossworlds.data.CrossworldsStorage
import com.cyndyr.crossworlds.data.GameAchievementRecord
import com.cyndyr.crossworlds.data.GameDataInspector
import com.cyndyr.crossworlds.data.GameEngine
import com.cyndyr.crossworlds.data.GameProfile
import com.cyndyr.crossworlds.data.GameProfileStore
import com.cyndyr.crossworlds.data.SaveManager
import com.cyndyr.crossworlds.data.SaveResult
import com.cyndyr.crossworlds.data.ValidationStatus
import org.junit.After
import org.junit.Assert.assertArrayEquals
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
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DeltaruneChapterDiscoveryTest {

    companion object {
        private const val AUTHORITY = "com.cyndyr.crossworlds.test.saf"
        private const val ROOT_ID = "primary_root"
    }

    private lateinit var context: Context
    private lateinit var tempRoot: File
    private lateinit var deltaruneDir: File
    private lateinit var deltaruneTreeUri: Uri
    private lateinit var storageRootTreeUri: Uri

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        tempRoot = File(context.cacheDir, "test_saf_storage_${System.nanoTime()}").apply { mkdirs() }
        deltaruneDir = File(tempRoot, "Aeternum/Games/DELTARUNE").apply { mkdirs() }

        TestSafDocumentsProvider.rootDir = tempRoot
        TestSafDocumentsProvider.inaccessibleRelativePaths.clear()

        val info = ProviderInfo().apply {
            authority = AUTHORITY
            exported = true
            grantUriPermissions = true
        }
        Robolectric.buildContentProvider(TestSafDocumentsProvider::class.java).create(info)

        deltaruneTreeUri = DocumentsContract.buildTreeDocumentUri(AUTHORITY, "Aeternum/Games/DELTARUNE")
        storageRootTreeUri = DocumentsContract.buildTreeDocumentUri(AUTHORITY, "Aeternum")
    }

    @After
    fun tearDown() {
        GameRuntimeStaging.clearStagedCache(context)
        context.getSharedPreferences("crossworlds_storage", Context.MODE_PRIVATE).edit().clear().apply()
        tempRoot.deleteRecursively()
        TestSafDocumentsProvider.inaccessibleRelativePaths.clear()
    }

    private fun buildValidFormData(markerTag: String): ByteArray {
        val tagBytes = markerTag.toByteArray(Charsets.US_ASCII)
        val gen8BodySize = 68
        val noteHeaderAndBody = 8 + tagBytes.size
        val formPayloadSize = (8 + gen8BodySize) + noteHeaderAndBody
        val out = ByteArrayOutputStream()
        out.write("FORM".toByteArray(Charsets.US_ASCII))
        out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(formPayloadSize).array())
        out.write("GEN8".toByteArray(Charsets.US_ASCII))
        out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(gen8BodySize).array())
        out.write(ByteArray(gen8BodySize))
        out.write("NOTE".toByteArray(Charsets.US_ASCII))
        out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(tagBytes.size).array())
        out.write(tagBytes)
        return out.toByteArray()
    }

    private fun writeValidDataWin(dir: File, markerTag: String): File {
        dir.mkdirs()
        return File(dir, "data.win").apply {
            writeBytes(buildValidFormData(markerTag))
        }
    }

    @Test
    fun strictParserHandlesFutureAndMultiDigitChaptersAndIgnoresMalformedNames() {
        assertEquals(1, GameRuntimeStaging.parseDeltaruneChapterNumber("chapter1_windows"))
        assertEquals(5, GameRuntimeStaging.parseDeltaruneChapterNumber("chapter5_windows"))
        assertEquals(6, GameRuntimeStaging.parseDeltaruneChapterNumber("chapter6_windows"))
        assertEquals(10, GameRuntimeStaging.parseDeltaruneChapterNumber("chapter10_windows"))
        assertEquals(12, GameRuntimeStaging.parseDeltaruneChapterNumber("Chapter12_Windows"))

        assertNull(GameRuntimeStaging.parseDeltaruneChapterNumber("chapter0_windows"))
        assertNull(GameRuntimeStaging.parseDeltaruneChapterNumber("chapter01_windows"))
        assertNull(GameRuntimeStaging.parseDeltaruneChapterNumber("chapter1"))
        assertNull(GameRuntimeStaging.parseDeltaruneChapterNumber("ch1_windows"))
        assertNull(GameRuntimeStaging.parseDeltaruneChapterNumber("chapter_1_windows"))
        assertNull(GameRuntimeStaging.parseDeltaruneChapterNumber("chapter1_windows_old"))
        assertNull(GameRuntimeStaging.parseDeltaruneChapterNumber("chapter999999999999_windows"))
        assertNull(GameRuntimeStaging.parseDeltaruneChapterNumber("mus"))
        assertNull(GameRuntimeStaging.parseDeltaruneChapterNumber("data.win"))
    }

    @Test
    fun mainGameRecognitionRequiresRootDataWinAndDoesNotSubstituteChapterDataWin() {
        // Only chapter1_windows/data.win exists, root DELTARUNE/data.win is missing
        writeValidDataWin(File(deltaruneDir, "chapter1_windows"), "CH1")

        val missingRootInfo = GameDataInspector.inspectEntry(context, deltaruneTreeUri.toString())
        assertEquals(ValidationStatus.MISSING_DATA_FILE, missingRootInfo.status)
        assertFalse(missingRootInfo.status.isVerified)

        // Staging main game (targetChapterNumber = null) must fail rather than launching chapter1_windows/data.win
        val stagedMissingRoot = GameRuntimeStaging.stageGameFiles(
            context = context,
            treeUriString = deltaruneTreeUri.toString(),
            engine = GameEngine.GAMEMAKER,
            targetChapterNumber = null
        )
        assertNull(stagedMissingRoot)

        // Add valid root data.win -> now main game verifies and stages root payload specifically
        val rootBytes = buildValidFormData("MAIN_LAUNCHER")
        File(deltaruneDir, "data.win").writeBytes(rootBytes)

        val validRootInfo = GameDataInspector.inspectEntry(context, deltaruneTreeUri.toString())
        assertEquals(ValidationStatus.VALID_GAMEMAKER, validRootInfo.status)
        assertTrue(validRootInfo.status.isVerified)

        val stagedRoot = GameRuntimeStaging.stageGameFiles(
            context = context,
            treeUriString = deltaruneTreeUri.toString(),
            engine = GameEngine.GAMEMAKER,
            targetChapterNumber = null
        )
        assertNotNull(stagedRoot)
        assertEquals(GameRuntimeStaging.stagedDirForGame(context, deltaruneTreeUri.toString()), File(stagedRoot!!.primaryDataPath).parentFile)
        assertArrayEquals(rootBytes, File(stagedRoot.primaryDataPath).readBytes())

        // Removing root data.win afterward must invalidate stale cached root data.win rather than reusing it
        File(deltaruneDir, "data.win").delete()
        val reStagedAfterDelete = GameRuntimeStaging.stageGameFiles(
            context = context,
            treeUriString = deltaruneTreeUri.toString(),
            engine = GameEngine.GAMEMAKER,
            targetChapterNumber = null
        )
        assertNull(reStagedAfterDelete)
    }

    @Test
    fun chapterDiscoveryHandlesSingleSubsetAllStatesAndDynamicAdditions() {
        // Case A: Only Chapter 1 installed
        writeValidDataWin(File(deltaruneDir, "chapter1_windows"), "CH1")
        var discovered = GameRuntimeStaging.discoverDeltaruneChapters(
            context, deltaruneTreeUri.toString(), includeStorageFallback = false
        )
        assertEquals(listOf(1), discovered.map { it.number })
        assertTrue(discovered.single().isReady)

        // Case B: Chapters 1-5 installed
        for (ch in 2..5) {
            writeValidDataWin(File(deltaruneDir, "chapter${ch}_windows"), "CH$ch")
        }
        discovered = GameRuntimeStaging.discoverDeltaruneChapters(
            context, deltaruneTreeUri.toString(), includeStorageFallback = false
        )
        assertEquals(listOf(1, 2, 3, 4, 5), discovered.map { it.number })
        assertTrue(discovered.all { it.isReady })

        // Case C: Subset with broken states, unrelated files, malformed folders, and inaccessible folder
        File(deltaruneDir, "chapter2_windows").deleteRecursively()
        File(deltaruneDir, "chapter2_windows").mkdirs() // EMPTY

        File(deltaruneDir, "chapter3_windows").deleteRecursively()
        val ch3 = File(deltaruneDir, "chapter3_windows").apply { mkdirs() }
        File(ch3, "readme.txt").writeText("unrelated")
        File(ch3, "mus").apply { mkdirs() }.let { File(it, "song.ogg").writeText("audio") } // MISSING_DATA_FILE

        File(deltaruneDir, "chapter4_windows").deleteRecursively()
        File(deltaruneDir, "chapter4_windows").mkdirs()
        File(deltaruneDir, "chapter4_windows/data.win").writeText("NOT_FORM_HEADER") // INVALID_DATA_FILE

        File(deltaruneDir, "chapter5_windows").deleteRecursively() // missing intermediate chapter

        // Inaccessible Chapter 6
        writeValidDataWin(File(deltaruneDir, "chapter6_windows"), "CH6")
        TestSafDocumentsProvider.inaccessibleRelativePaths.add("Aeternum/Games/DELTARUNE/chapter6_windows")

        // Malformed folders that must be ignored completely
        writeValidDataWin(File(deltaruneDir, "chapter0_windows"), "BAD0")
        writeValidDataWin(File(deltaruneDir, "chapter01_windows"), "BAD01")
        writeValidDataWin(File(deltaruneDir, "chapter7"), "BAD7")
        writeValidDataWin(File(deltaruneDir, "ch8_windows"), "BAD8")
        writeValidDataWin(File(deltaruneDir, "chapter9_windows_backup"), "BAD9")

        discovered = GameRuntimeStaging.discoverDeltaruneChapters(
            context, deltaruneTreeUri.toString(), includeStorageFallback = false
        )
        val byNum = discovered.associateBy { it.number }
        assertEquals(setOf(1, 2, 3, 4, 6), byNum.keys)
        assertEquals(DeltaruneChapterState.READY, byNum[1]?.state)
        assertEquals(DeltaruneChapterState.EMPTY, byNum[2]?.state)
        assertEquals(DeltaruneChapterState.MISSING_DATA_FILE, byNum[3]?.state)
        assertEquals(DeltaruneChapterState.INVALID_DATA_FILE, byNum[4]?.state)
        assertEquals(DeltaruneChapterState.INACCESSIBLE, byNum[6]?.state)
        assertEquals(setOf(1), GameRuntimeStaging.detectAvailableDeltaruneChapters(context, deltaruneTreeUri.toString()))

        // Newly added future chapter 7 becomes ready dynamically without code changes
        writeValidDataWin(File(deltaruneDir, "chapter7_windows"), "CH7_FUTURE")
        val updated = GameRuntimeStaging.discoverDeltaruneChapters(
            context, deltaruneTreeUri.toString(), includeStorageFallback = false
        )
        assertEquals(DeltaruneChapterState.READY, updated.firstOrNull { it.number == 7 }?.state)
        assertEquals(sortedSetOf(1, 7), GameRuntimeStaging.detectAvailableDeltaruneChapters(context, deltaruneTreeUri.toString()))
    }

    @Test
    fun multiDigitChaptersSortNumericallyAndPersistInGameProfile() {
        writeValidDataWin(File(deltaruneDir, "chapter10_windows"), "CH10")
        writeValidDataWin(File(deltaruneDir, "chapter2_windows"), "CH2")
        writeValidDataWin(File(deltaruneDir, "chapter11_windows"), "CH11")
        writeValidDataWin(File(deltaruneDir, "chapter1_windows"), "CH1")

        val discovered = GameRuntimeStaging.discoverDeltaruneChapters(
            context, deltaruneTreeUri.toString(), includeStorageFallback = false
        )
        assertEquals(listOf(1, 2, 10, 11), discovered.map { it.number })

        val switcherEntries = GameRuntimeActivity.buildSwitcherChapterEntries(discovered, activeChapterNumber = 10)
        assertEquals(listOf(1, 2, 3, 4, 5, 10, 11), switcherEntries.map { it.number })
        assertEquals(DeltaruneChapterState.MISSING, switcherEntries.first { it.number == 3 }.state)

        // Zero-byte data.win must be invalid
        File(deltaruneDir, "chapter12_windows").mkdirs()
        File(deltaruneDir, "chapter12_windows/data.win").writeBytes(ByteArray(0))
        val ch12 = GameRuntimeStaging.discoverDeltaruneChapter(
            context, deltaruneTreeUri.toString(), chapterNumber = 12, includeStorageFallback = false
        )
        assertEquals(DeltaruneChapterState.INVALID_DATA_FILE, ch12?.state)

        // Profile store preserves Chapter 10+ URIs
        val customCh10Uri = "content://$AUTHORITY/tree/custom_ch10"
        GameProfileStore.save(
            context,
            deltaruneTreeUri.toString(),
            GameProfile(chapterFolderUris = mapOf(2 to "content://ch2", 10 to customCh10Uri, 15 to "content://ch15"))
        )
        val loaded = GameProfileStore.load(context, deltaruneTreeUri.toString())
        assertEquals(customCh10Uri, loaded.chapterFolderUris[10])
        assertEquals("content://ch15", loaded.chapterFolderUris[15])
        GameProfileStore.delete(context, deltaruneTreeUri.toString())
    }

    @Test
    fun chapterStagingIsolatesChapterPayloadAndNeverSubstitutesRootDataWin() {
        val rootPayload = buildValidFormData("ROOT_PAYLOAD")
        val ch2Payload = buildValidFormData("CHAPTER_2_PAYLOAD")
        val ch10Payload = buildValidFormData("CHAPTER_10_PAYLOAD")

        File(deltaruneDir, "data.win").writeBytes(rootPayload)
        File(deltaruneDir, "chapter2_windows").apply { mkdirs() }
            .let { File(it, "data.win").writeBytes(ch2Payload) }
        File(deltaruneDir, "chapter10_windows").apply { mkdirs() }
            .let { File(it, "data.win").writeBytes(ch10Payload) }
        // Chapter 3 exists as empty folder
        File(deltaruneDir, "chapter3_windows").mkdirs()

        // Launch Chapter 2 -> gets CH2 payload, never root payload
        val stagedCh2 = GameRuntimeStaging.stageGameFiles(
            context = context,
            treeUriString = deltaruneTreeUri.toString(),
            engine = GameEngine.GAMEMAKER,
            targetChapterNumber = 2
        )
        assertNotNull(stagedCh2)
        assertArrayEquals(ch2Payload, File(stagedCh2!!.primaryDataPath).readBytes())
        assertTrue(stagedCh2.primaryDataPath.contains("chapter2_windows"))

        // Launch Chapter 10 -> gets CH10 payload
        val stagedCh10 = GameRuntimeStaging.stageGameFiles(
            context = context,
            treeUriString = deltaruneTreeUri.toString(),
            engine = GameEngine.GAMEMAKER,
            targetChapterNumber = 10
        )
        assertNotNull(stagedCh10)
        assertArrayEquals(ch10Payload, File(stagedCh10!!.primaryDataPath).readBytes())
        assertTrue(stagedCh10.primaryDataPath.contains("chapter10_windows"))

        // Attempting Chapter 3 (empty) or Chapter 99 (missing) must return null even though root data.win exists
        assertNull(
            GameRuntimeStaging.stageGameFiles(
                context = context,
                treeUriString = deltaruneTreeUri.toString(),
                engine = GameEngine.GAMEMAKER,
                targetChapterNumber = 3
            )
        )
        assertNull(
            GameRuntimeStaging.stageGameFiles(
                context = context,
                treeUriString = deltaruneTreeUri.toString(),
                engine = GameEngine.GAMEMAKER,
                targetChapterNumber = 99
            )
        )

        // Removing root data.win must NOT prevent Chapter 2 from staging/launching
        File(deltaruneDir, "data.win").delete()
        val stagedCh2WithoutRoot = GameRuntimeStaging.stageGameFiles(
            context = context,
            treeUriString = deltaruneTreeUri.toString(),
            engine = GameEngine.GAMEMAKER,
            targetChapterNumber = 2
        )
        assertNotNull(stagedCh2WithoutRoot)
        assertArrayEquals(ch2Payload, File(stagedCh2WithoutRoot!!.primaryDataPath).readBytes())

        // Removing Chapter 2 data.win must invalidate cached chapter2_windows/data.win
        File(deltaruneDir, "chapter2_windows/data.win").delete()
        assertNull(
            GameRuntimeStaging.stageGameFiles(
                context = context,
                treeUriString = deltaruneTreeUri.toString(),
                engine = GameEngine.GAMEMAKER,
                targetChapterNumber = 2
            )
        )
    }

    @Test
    fun canonicalStorageFallbackResolvesChapter10OnlyWhenValidAndPreservesSharedSavesAndBackups() {
        File(tempRoot, "Aeternum/Aeternum Backups/Game Archives").mkdirs()
        File(tempRoot, "Aeternum/Aeternum Backups/Backups").mkdirs()
        writeValidDataWin(File(deltaruneDir, "chapter10_windows"), "CH10_CANONICAL")
        File(deltaruneDir, "chapter11_windows").mkdirs() // empty, must NOT resolve

        context.contentResolver.takePersistableUriPermission(
            storageRootTreeUri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        )
        CrossworldsStorage.saveAuthorizedTreeAndInitialize(context, storageRootTreeUri)

        val resolved10 = CrossworldsStorage.resolveDeltaruneChapterTreeAndDocId(context, 10)
        assertNotNull(resolved10)
        assertEquals("Aeternum/Games/DELTARUNE/chapter10_windows", resolved10!!.second)

        val resolved11 = CrossworldsStorage.resolveDeltaruneChapterTreeAndDocId(context, 11)
        assertNull(resolved11)

        // Shared save directory across chapters + non-destructive pre-chapter-switch backup + achievement snapshot
        val saveDir = GameRuntimeStaging.saveDirForGame(context, deltaruneTreeUri.toString())
        File(saveDir, "filech1_0").writeText("save_data_ch1")

        val stagedFallback10 = GameRuntimeStaging.stageGameFiles(
            context = context,
            treeUriString = deltaruneTreeUri.toString(),
            engine = GameEngine.GAMEMAKER,
            targetChapterNumber = 10,
            chapterTreeUriString = resolved10.first.toString(),
            chapterDocId = resolved10.second
        )
        assertNotNull(stagedFallback10)
        assertEquals(saveDir, stagedFallback10!!.durableSaveDir)
        assertEquals("save_data_ch1", File(stagedFallback10.durableSaveDir, "filech1_0").readText())

        val backupRes = SaveManager.createBackup(
            context,
            deltaruneTreeUri.toString(),
            "DELTARUNE — Chapter 1",
            reason = "pre-chapter-switch",
            isManual = false
        )
        assertTrue(backupRes is SaveResult.Ok)

        AchievementsStore.save(
            context,
            deltaruneTreeUri.toString(),
            GameAchievementRecord(
                steamAppId = 1671210,
                steamMatchedName = "DELTARUNE",
                source = AchievementSource.STEAM,
                lastSyncedMs = System.currentTimeMillis(),
                items = listOf(AchievementItem("ch1_boss", "The Chase", "Escaped", unlocked = true))
            )
        )
        val snapshotFile = AchievementsStore.createBackupSnapshot(
            context,
            deltaruneTreeUri.toString(),
            "DELTARUNE — Chapter 1"
        )
        assertNotNull(snapshotFile)
        assertTrue(snapshotFile!!.exists())

        // Verify multi-digit title suffix stripping and launch intent contract
        assertEquals("DELTARUNE", GameRuntimeActivity.stripChapterSuffix("DELTARUNE — Chapter 10"))
        val switchIntent = Intent(context, GameRuntimeActivity::class.java).apply {
            putExtra(GameRuntimeActivity.EXTRA_GAME_URI, deltaruneTreeUri.toString())
            putExtra(GameRuntimeActivity.EXTRA_GAME_CHAPTER_NUM, 10)
            putExtra(GameRuntimeActivity.EXTRA_SKIP_INITIAL_BACKUP, true)
        }
        assertEquals(10, switchIntent.getIntExtra(GameRuntimeActivity.EXTRA_GAME_CHAPTER_NUM, -1))
        assertTrue(switchIntent.getBooleanExtra(GameRuntimeActivity.EXTRA_SKIP_INITIAL_BACKUP, false))
    }

    class TestSafDocumentsProvider : ContentProvider() {
        companion object {
            var rootDir: File = File(".")
            val inaccessibleRelativePaths = mutableSetOf<String>()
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
            if (docId in inaccessibleRelativePaths) {
                throw SecurityException("Simulated inaccessible path: $docId")
            }
            if (DocumentsContract.isTreeUri(uri)) {
                val treeDocId = DocumentsContract.getTreeDocumentId(uri)
                if (!isChildDocument(treeDocId, docId)) {
                    throw SecurityException("Outside tree scope: $docId not under $treeDocId")
                }
            }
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
            if (docId in inaccessibleRelativePaths) {
                throw SecurityException("Simulated inaccessible file: $docId")
            }
            val file = resolveFile(docId)
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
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

        private fun isChildDocument(parentDocumentId: String, documentId: String): Boolean {
            val parent = resolveFile(parentDocumentId)
            val child = resolveFile(documentId)
            return child == parent || child.path.startsWith(parent.path + File.separator)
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
