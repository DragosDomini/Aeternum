package com.cyndyr.crossworlds.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.cyndyr.crossworlds.runtime.EngineRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.security.MessageDigest

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ProfileAndInspectorRegressionTest {

    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    private val testUri = "content://com.example.provider/tree/primary%3AGames%2FTestTitle"

    @After
    fun tearDown() {
        GameProfileStore.delete(context, testUri)
    }

    @Test
    fun gameEnginesAndRegistrySupportGameMakerUnityAndLibretroWhileExcludingGenericExe() {
        assertEquals(
            listOf(GameEngine.GAMEMAKER, GameEngine.UNITY, GameEngine.LIBRETRO, GameEngine.UNKNOWN),
            GameEngine.entries
        )
        assertEquals(GameEngine.GAMEMAKER, GameEngine.fromStorageKey("gamemaker"))
        assertEquals(GameEngine.UNITY, GameEngine.fromStorageKey("unity"))
        assertEquals(GameEngine.LIBRETRO, GameEngine.fromStorageKey("libretro"))
        assertEquals(GameEngine.UNKNOWN, GameEngine.fromStorageKey("exe"))
        assertEquals(GameEngine.UNKNOWN, GameEngine.fromStorageKey("windows_exe"))

        val engines = EngineRegistry.adapters.map { it.engine }
        assertEquals(listOf(GameEngine.GAMEMAKER, GameEngine.UNITY, GameEngine.LIBRETRO), engines)
    }

    @Test
    fun profileOsSpoofWindowsPreservedAndRoundTrips() {
        val original = GameProfile(
            customName = "Custom GameMaker Build",
            engineOverrideKey = "gamemaker",
            reportedOsMode = ProfileOsSpoof.WINDOWS,
            audioVolumePercent = 85
        )
        GameProfileStore.save(context, testUri, original)
        val loaded = GameProfileStore.load(context, testUri)

        assertEquals("Custom GameMaker Build", loaded.customName)
        assertEquals("gamemaker", loaded.engineOverrideKey)
        assertEquals(ProfileOsSpoof.WINDOWS, loaded.reportedOsMode)
        assertEquals(85, loaded.audioVolumePercent)
        assertEquals(GameEngine.GAMEMAKER, loaded.resolveEngine(GameEngine.UNKNOWN))
    }

    @Test
    fun legacyProfileWithRemovedWineAndExeFieldsLoadsSafely() {
        val hash = MessageDigest.getInstance("SHA-256")
            .digest(testUri.toByteArray())
            .take(8)
            .joinToString("") { "%02x".format(it) }
        val profileFile = File(File(context.filesDir, "profiles").apply { mkdirs() }, "game_$hash.json")
        profileFile.writeText(
            """
            {
              "customName": "Legacy Entry",
              "engineOverrideKey": "exe",
              "reportedOsMode": "windows",
              "windowsExeRelPath": "game.exe",
              "wineGraphicsKey": "dxvk",
              "wineResolution": "1280x720"
            }
            """.trimIndent(),
            Charsets.UTF_8
        )

        val loaded = GameProfileStore.load(context, testUri)
        assertEquals("Legacy Entry", loaded.customName)
        assertEquals(ProfileOsSpoof.WINDOWS, loaded.reportedOsMode)
        assertEquals(GameEngine.GAMEMAKER, loaded.resolveEngine(GameEngine.GAMEMAKER))
        assertEquals(GameEngine.UNKNOWN, loaded.resolveEngine(GameEngine.UNKNOWN))

        val info = GameDataInspector.inspectEntry(context, testUri)
        assertFalse(info.status.isVerified)
        assertTrue(info.summary.isNotBlank())
    }
}
