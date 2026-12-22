package com.cyndyr.crossworlds.data

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SafeFileOpsTest {

    private lateinit var sandboxRoot: File
    private lateinit var allowedRoot: File
    private lateinit var externalTargetDir: File
    private lateinit var externalSecretFile: File

    @Before
    fun setUp() {
        sandboxRoot = Files.createTempDirectory("cw_safefileops_test_").toFile()
        allowedRoot = File(sandboxRoot, "allowed_root").apply { mkdirs() }
        externalTargetDir = File(sandboxRoot, "external_target").apply { mkdirs() }
        externalSecretFile = File(externalTargetDir, "keep_me.txt").apply {
            writeText("important user data")
        }
    }

    @After
    fun tearDown() {
        // Test fixture cleanup limited strictly to the isolated temp directory
        SafeFileOps.deleteRecursively(allowedRoot, sandboxRoot)
        SafeFileOps.deleteRecursively(externalTargetDir, sandboxRoot)
        sandboxRoot.delete()
    }

    @Test
    fun deletesOrdinaryFileInsideAllowedRoot() {
        val targetFile = File(allowedRoot, "temp_file.dat").apply { writeText("abc") }
        assertTrue(SafeFileOps.deleteRecursively(targetFile, allowedRoot))
        assertFalse(targetFile.exists())
        assertTrue(allowedRoot.exists())
    }

    @Test
    fun deletesNestedDirectoriesInsideAllowedRoot() {
        val targetDir = File(allowedRoot, "stage_run")
        val nested = File(targetDir, "a/b/c").apply { mkdirs() }
        val file1 = File(targetDir, "root.txt").apply { writeText("1") }
        val file2 = File(nested, "deep.bin").apply { writeText("2") }

        assertTrue(file1.exists() && file2.exists())
        assertTrue(SafeFileOps.deleteRecursively(targetDir, allowedRoot))
        assertFalse(targetDir.exists())
        assertTrue(allowedRoot.exists())
    }

    @Test
    fun unlinksDirectorySymlinkWithoutDeletingExternalTargetContents() {
        val stageDir = File(allowedRoot, "stage_with_symlink").apply { mkdirs() }
        File(stageDir, "local.txt").writeText("local")
        val symlinkToExternal = File(stageDir, "z_link").toPath()
        Files.createSymbolicLink(symlinkToExternal, externalTargetDir.toPath())

        assertTrue(Files.isSymbolicLink(symlinkToExternal))
        assertTrue(SafeFileOps.deleteRecursively(stageDir, allowedRoot))

        // Stage directory and symlink must be gone, while external target & file remain intact
        assertFalse(stageDir.exists())
        assertFalse(Files.isSymbolicLink(symlinkToExternal))
        assertTrue(externalTargetDir.exists())
        assertTrue(externalSecretFile.exists())
        assertEquals("important user data", externalSecretFile.readText())
    }

    @Test
    fun unlinksDirectSymlinkTargetWithoutTouchingExternalTarget() {
        val directSymlink = File(allowedRoot, "direct_link")
        Files.createSymbolicLink(directSymlink.toPath(), externalTargetDir.toPath())

        assertTrue(SafeFileOps.deleteRecursively(directSymlink, allowedRoot))
        assertFalse(Files.isSymbolicLink(directSymlink.toPath()))
        assertTrue(externalTargetDir.exists())
        assertTrue(externalSecretFile.exists())
    }

    @Test
    fun collectRegularFilesAndDirectoriesNeverFollowsSymlinks() {
        val scanDir = File(allowedRoot, "scan_dir").apply { mkdirs() }
        val realSub = File(scanDir, "real_sub").apply { mkdirs() }
        val realFile = File(realSub, "data.win").apply { writeText("FORM") }
        Files.createSymbolicLink(File(scanDir, "link_to_ext").toPath(), externalTargetDir.toPath())

        val files = SafeFileOps.collectRegularFiles(scanDir)
        assertEquals(listOf(realFile.canonicalPath), files.map { it.canonicalPath })

        val dirs = SafeFileOps.collectDirectories(scanDir, maxDepth = 2)
        assertEquals(listOf(realSub.canonicalPath), dirs.map { it.canonicalPath })
    }

    @Test
    fun rejectsFilesystemRootAndParentEscapes() {
        val rootFile = File("/")
        assertFalse(SafeFileOps.isValidDeletionTarget(rootFile, allowedRoot))
        assertFalse(SafeFileOps.deleteRecursively(rootFile, allowedRoot))

        assertFalse(SafeFileOps.isValidDeletionTarget(allowedRoot, allowedRoot))
        assertFalse(SafeFileOps.deleteRecursively(allowedRoot, allowedRoot))

        assertFalse(SafeFileOps.isValidDeletionTarget(externalTargetDir, allowedRoot))
        assertFalse(SafeFileOps.deleteRecursively(externalTargetDir, allowedRoot))
        assertTrue(externalSecretFile.exists())

        val traversalTarget = File(allowedRoot, "../external_target")
        assertFalse(SafeFileOps.isValidDeletionTarget(traversalTarget, allowedRoot))
        assertFalse(SafeFileOps.deleteRecursively(traversalTarget, allowedRoot))
        assertTrue(externalSecretFile.exists())

        // Symlinked parent directory escaping allowedRoot must also be rejected
        val escapingParent = File(allowedRoot, "escape_parent")
        Files.createSymbolicLink(escapingParent.toPath(), externalTargetDir.toPath())
        val viaSymlinkParent = File(escapingParent, "keep_me.txt")
        assertFalse(SafeFileOps.isValidDeletionTarget(viaSymlinkParent, allowedRoot))
        assertFalse(SafeFileOps.deleteRecursively(viaSymlinkParent, allowedRoot))
        assertTrue(externalSecretFile.exists())
    }
}
