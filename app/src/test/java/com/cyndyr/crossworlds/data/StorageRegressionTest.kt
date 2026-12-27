package com.cyndyr.crossworlds.data

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StorageRegressionTest {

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
}
