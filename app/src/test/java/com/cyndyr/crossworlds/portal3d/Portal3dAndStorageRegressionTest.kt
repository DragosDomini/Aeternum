package com.cyndyr.crossworlds.portal3d

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.cyndyr.crossworlds.data.CrossworldsStorage
import com.cyndyr.crossworlds.data.StorageAccessState
import com.cyndyr.crossworlds.data.StorageFolderRole
import com.cyndyr.crossworlds.ui.PortalSection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Portal3dAndStorageRegressionTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("crossworlds_storage", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun canonicalStorageHierarchyMatchesDocumentedPaths() {
        assertEquals("Aeternum", CrossworldsStorage.ROOT_DIR_NAME)
        assertEquals("Crossworlds", CrossworldsStorage.LEGACY_ROOT_DIR_NAME)
        assertEquals("Aeternum/Games", StorageFolderRole.GAMES.relativePath)
        assertEquals("Aeternum/Aeternum Backups", StorageFolderRole.BACKUPS_ROOT.relativePath)
        assertEquals("Aeternum/Aeternum Backups/Game Archives", StorageFolderRole.GAME_ARCHIVES.relativePath)
        assertEquals("Aeternum/Aeternum Backups/Backups", StorageFolderRole.APP_BACKUPS.relativePath)
    }

    @Test
    fun unauthorizedOrNonTreeSelectionReturnsNeedsAuthorizationSafely() {
        val status = CrossworldsStorage.saveAuthorizedTreeAndInitialize(
            context,
            Uri.parse("content://example.provider/document/not-a-tree")
        )
        assertEquals(StorageAccessState.NEEDS_AUTHORIZATION, status.state)
        assertNull(CrossworldsStorage.getAuthorizedTreeUri(context))
    }

    @Test
    fun portal3dBridgeParsesOnlyAllowListedCommandsAndRejectsUnsafeInputs() {
        val select = Portal3dBridge.parseCommand("""{"type":"SELECT_SECTION","section":"BACKENDS"}""")
        assertNotNull(select)
        assertEquals(Portal3dActionType.SELECT_SECTION, select?.type)
        assertEquals(PortalSection.BACKENDS, select?.section)

        val focus = Portal3dBridge.parseCommand("""{"type":"FOCUS_GAME","gameId":"demo_1"}""")
        assertNotNull(focus)
        assertEquals("demo_1", focus?.gameId)

        val exit = Portal3dBridge.parseCommand("""{"type":"EXIT_PORTAL"}""")
        assertEquals(Portal3dActionType.EXIT_PORTAL, exit?.type)

        // Reject unknown action, invalid section, path traversal / injected ID, and oversized payload
        assertNull(Portal3dBridge.parseCommand("""{"type":"DELETE_ALL_DATA"}"""))
        assertNull(Portal3dBridge.parseCommand("""{"type":"SELECT_SECTION","section":"UNKNOWN"}"""))
        assertNull(Portal3dBridge.parseCommand("""{"type":"LAUNCH_GAME","gameId":"../../etc/passwd"}"""))
        assertNull(Portal3dBridge.parseCommand("""{"type":"EXIT_PORTAL","pad":"${"x".repeat(5000)}"}"""))
    }

    @Test
    fun portal3dDemoSnapshotUsesIsolatedDemoDataWithoutSensitivePaths() {
        val snap = Portal3dBridge.buildDemoSnapshot(context)
        assertTrue(snap.isDemoData)
        assertTrue(snap.games.isNotEmpty())
        val encoded = Portal3dBridge.encodeState(snap)
        assertTrue(encoded.contains("\"isDemoData\":true"))
        assertTrue(encoded.contains("\"DELTARUNE\""))
        assertTrue(!encoded.contains("content://"))
        assertTrue(!encoded.contains("/data/user/"))
    }

    @Test
    fun portal3dPrototypeActivityCreatesAndDestroysCleanly() {
        val controller = Robolectric.buildActivity(Portal3dPrototypeActivity::class.java).setup()
        val activity = controller.get()
        assertNotNull(activity.window.decorView)
        controller.pause().resume().destroy()
    }
}
