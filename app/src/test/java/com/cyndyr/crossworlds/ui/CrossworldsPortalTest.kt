package com.cyndyr.crossworlds.ui

import android.content.Context
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.cyndyr.crossworlds.MainActivity
import com.cyndyr.crossworlds.data.DetectionConfidence
import com.cyndyr.crossworlds.data.GameEngine
import com.cyndyr.crossworlds.data.GameProfile
import com.cyndyr.crossworlds.data.GameValidationInfo
import com.cyndyr.crossworlds.data.ProfileRuntimeMode
import com.cyndyr.crossworlds.data.ValidationStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CrossworldsPortalTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("crossworlds_portal", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("crossworlds_library", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun portalPreferencesAndCollectionsPersistAcrossInstances() {
        val store = PortalPreferencesStore(context)
        store.saveSettings(
            PortalSettings(
                portalModeActive = true,
                startInPortalMode = true,
                fullscreen = false,
                uiScalePercent = 115,
                showArtworkBackdrops = false,
                backgroundEffectsEnabled = false,
                animationLevel = PortalAnimationLevel.REDUCED,
                navSoundsEnabled = false,
                defaultLayout = PortalLibraryLayout.COMPACT,
                showControllerHints = false,
                landscapePreferred = false,
                lastSelectedGameUri = "content://games/undertale"
            )
        )

        assertTrue(store.createCollection("Favorites Plus"))
        assertFalse(store.createCollection("favorites plus"))
        store.setGameInCollection("Favorites Plus", "content://games/undertale", true)
        store.setGameInCollection("Favorites Plus", "content://games/deltarune", true)
        assertTrue(store.renameCollection("Favorites Plus", "Indie RPGs"))
        assertEquals(listOf("Indie RPGs"), store.getCollectionsForGame("content://games/undertale"))

        store.toggleFavorite("content://games/undertale")
        store.setGameInCollection("Indie RPGs", "content://games/deltarune", false)

        val reloaded = PortalPreferencesStore(context)
        val settings = reloaded.loadSettings()
        assertTrue(settings.portalModeActive)
        assertTrue(settings.startInPortalMode)
        assertFalse(settings.fullscreen)
        assertEquals(115, settings.uiScalePercent)
        assertFalse(settings.showArtworkBackdrops)
        assertFalse(settings.backgroundEffectsEnabled)
        assertEquals(PortalAnimationLevel.REDUCED, settings.animationLevel)
        assertFalse(settings.navSoundsEnabled)
        assertEquals(PortalLibraryLayout.COMPACT, settings.defaultLayout)
        assertFalse(settings.showControllerHints)
        assertFalse(settings.landscapePreferred)
        assertEquals("content://games/undertale", settings.lastSelectedGameUri)

        assertEquals(setOf("content://games/undertale"), reloaded.getCollections()["Indie RPGs"])
        reloaded.deleteCollection("Indie RPGs")
        assertTrue(reloaded.getCollections().isEmpty())
        assertTrue("content://games/undertale" in reloaded.getFavorites())
    }

    @Test
    fun launchActionResolutionIsHonestToEngineAndProfile() {
        val gmGame = GameEntry("Undertale", "content://games/ut", GameEngine.GAMEMAKER)
        assertEquals(
            GameLaunchActionKind.NEEDS_VERIFICATION,
            PortalUi.resolveLaunchAction(context, gmGame, null, GameProfile(), hasDeltaruneChapters = false)
        )

        assertEquals(
            GameLaunchActionKind.INSPECT_ONLY,
            PortalUi.resolveLaunchAction(
                context,
                gmGame,
                null,
                GameProfile(runtimeMode = ProfileRuntimeMode.INSPECTOR_ONLY),
                hasDeltaruneChapters = false
            )
        )

        val validGmInfo = GameValidationInfo(
            status = ValidationStatus.VALID_GAMEMAKER,
            engine = GameEngine.GAMEMAKER,
            confidence = DetectionConfidence.HIGH,
            dataFileName = "data.win",
            summary = "Valid GameMaker container"
        )
        // Robolectric JVM has no native arm64 libbutterscotch.so packaged, so launch must not fake PLAY
        assertEquals(
            GameLaunchActionKind.BACKEND_UNAVAILABLE,
            PortalUi.resolveLaunchAction(context, gmGame, validGmInfo, GameProfile(), hasDeltaruneChapters = false)
        )
    }

    @Test
    fun portalControllerNavigatesAllSixSectionsAndHandlesOverlaysHierarchically() {
        val games = listOf(
            GameEntry("Undertale", "content://games/ut", GameEngine.GAMEMAKER),
            GameEntry("Deltarune", "content://games/dr", GameEngine.GAMEMAKER)
        )
        val validations = mapOf(
            "content://games/ut" to GameValidationInfo(
                status = ValidationStatus.VALID_GAMEMAKER,
                engine = GameEngine.GAMEMAKER,
                confidence = DetectionConfidence.HIGH,
                dataFileName = "data.win",
                summary = "GameMaker container verified"
            )
        )
        var exitCount = 0
        val controller = CrossworldsPortalController(
            context = context,
            fonts = CwFonts(context),
            iconStore = IconStore(context),
            portalStore = PortalPreferencesStore(context),
            gamesProvider = { games },
            validationProvider = { uri -> validations[uri] },
            onLaunchGame = { _, _ -> null },
            onOpenStandardDetails = {},
            onOpenProfile = {},
            onImportManifestRequested = {},
            onOpenStandardSettings = {},
            onExitPortal = { exitCount++ }
        )

        val root = controller.buildRootView()
        assertEquals(PortalSection.HOME, controller.currentSection)
        assertTrue(collectAllText(root).any { it.contains("Undertale") })

        // Cycle all 6 primary sections via R1 button
        val expectedOrder = listOf(
            PortalSection.LIBRARY,
            PortalSection.COLLECTIONS,
            PortalSection.BACKENDS,
            PortalSection.PERFORMANCE,
            PortalSection.SETTINGS,
            PortalSection.HOME
        )
        expectedOrder.forEach { expected ->
            assertTrue(controller.handleKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BUTTON_R1)))
            assertEquals(expected, controller.currentSection)
        }

        // Verify Backends and Performance sections render real components without crashing
        controller.navigateToSection(PortalSection.BACKENDS)
        val backendTexts = collectAllText(root)
        assertTrue(backendTexts.any { it.contains("Butterscotch", ignoreCase = true) })
        assertTrue(backendTexts.any { it.contains("Libretro", ignoreCase = true) })

        controller.navigateToSection(PortalSection.PERFORMANCE)
        val perfTexts = collectAllText(root)
        assertTrue(perfTexts.any { it.contains("OpenGL ES", ignoreCase = true) })

        // Open Control Center with START, verify B closes Control Center without leaving PERFORMANCE
        assertTrue(controller.handleKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BUTTON_START)))
        assertTrue(controller.isControlCenterOpen)
        assertTrue(controller.handleKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BUTTON_B)))
        assertFalse(controller.isControlCenterOpen)
        assertEquals(PortalSection.PERFORMANCE, controller.currentSection)

        // Open Game Hub, verify B closes Hub without exiting Portal
        controller.openGameHub(games.first())
        assertTrue(controller.isGameHubOpen)
        assertEquals(0, exitCount)
        assertTrue(controller.handleKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BUTTON_B)))
        assertFalse(controller.isGameHubOpen)
        assertEquals(0, exitCount)

        // B on PERFORMANCE returns to HOME; B on HOME exits Portal
        assertTrue(controller.handleKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BUTTON_B)))
        assertEquals(PortalSection.HOME, controller.currentSection)
        assertEquals(0, exitCount)

        assertTrue(controller.handleKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BUTTON_B)))
        assertEquals(1, exitCount)
    }

    @Test
    fun mainActivityTogglesPortalAndHonorsStartInPortalPreference() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val initialDecor = activity.window.decorView
        val portalBanner = findViewWithText(initialDecor, "AETERNUM PORTAL")
        assertTrue(portalBanner != null)

        // Enter Portal via the standard mode banner
        var parent: View? = portalBanner
        while (parent != null && !parent.isClickable) {
            parent = parent.parent as? View
        }
        assertTrue(parent != null && parent.performClick())
        assertTrue(PortalPreferencesStore(activity).loadSettings().portalModeActive)
        assertTrue(collectAllText(activity.window.decorView).any { it.contains("PORTAL") })

        // Back exits Portal back to Standard mode
        activity.onBackPressedDispatcher.onBackPressed()
        assertFalse(PortalPreferencesStore(activity).loadSettings().portalModeActive)
        assertTrue(findViewWithText(activity.window.decorView, "AETERNUM PORTAL") != null)
        activity.finish()

        // Enabling startInPortalMode boots cold start directly into Portal
        val store = PortalPreferencesStore(context)
        store.saveSettings(store.loadSettings().copy(portalModeActive = false, startInPortalMode = true))
        val portalBootActivity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val portalTexts = collectAllText(portalBootActivity.window.decorView)
        assertTrue(portalTexts.any { it == "PORTAL" })
        assertTrue(portalTexts.any { it == "EXIT" || it == "EXIT PORTAL" })
        portalBootActivity.finish()
    }

    @Test
    @Config(sdk = [36], qualifiers = "w900dp-h540dp-land")
    fun portalControllerRendersWideNavigationRailOnLandscapeOrTablet() {
        val games = listOf(
            GameEntry("Undertale", "content://games/ut", GameEngine.GAMEMAKER),
            GameEntry("DELTARUNE", "content://games/dr", GameEngine.GAMEMAKER)
        )
        val controller = CrossworldsPortalController(
            context = context,
            fonts = CwFonts(context),
            iconStore = IconStore(context),
            portalStore = PortalPreferencesStore(context),
            gamesProvider = { games },
            validationProvider = { null },
            onLaunchGame = { _, _ -> null },
            onOpenStandardDetails = {},
            onOpenProfile = {},
            onImportManifestRequested = {},
            onOpenStandardSettings = {},
            onExitPortal = {}
        )
        val root = controller.buildRootView()
        val texts = collectAllText(root)
        assertTrue(texts.any { it == "EXIT PORTAL" })
        assertTrue(texts.any { it.contains("Control Center") })
        assertTrue(texts.any { it == "LIBRARY SHELF" })
        assertTrue(texts.any { it == "COMMAND DECK" })
        assertTrue(texts.any { it == "BACKENDS" })
        assertTrue(texts.any { it == "SYSTEM TELEMETRY" })
        assertTrue(texts.any { it.startsWith("QUICK SWITCH") })
        assertTrue(texts.any { it.startsWith("FOCUS ·") })

        controller.openGameHub(games.first())
        val hubTexts = collectAllText(root)
        assertTrue(hubTexts.any { it.startsWith("HUB ·") })
    }

    @Test
    fun portalControllerRendersCompactDrawersAndCanonicalConstants() {
        val games = listOf(
            GameEntry("Undertale", "content://games/ut", GameEngine.GAMEMAKER),
            GameEntry("DELTARUNE", "content://games/dr", GameEngine.GAMEMAKER)
        )
        val controller = CrossworldsPortalController(
            context = context,
            fonts = CwFonts(context),
            iconStore = IconStore(context),
            portalStore = PortalPreferencesStore(context),
            gamesProvider = { games },
            validationProvider = { null },
            onLaunchGame = { _, _ -> null },
            onOpenStandardDetails = {},
            onOpenProfile = {},
            onImportManifestRequested = {},
            onOpenStandardSettings = {},
            onExitPortal = {}
        )
        val root = controller.buildRootView()
        val texts = collectAllText(root)
        assertTrue(texts.any { it == "LIBRARY SHELF" })
        assertTrue(texts.any { it == "COLLECTIONS & FAVORITES" })
        assertTrue(texts.any { it == "BACKENDS & TELEMETRY" })
        assertEquals("Crossworlds", com.cyndyr.crossworlds.data.CrossworldsStorage.LEGACY_ROOT_DIR_NAME)
        assertEquals(
            "extra_skip_initial_backup",
            com.cyndyr.crossworlds.runtime.GameRuntimeActivity.EXTRA_SKIP_INITIAL_BACKUP
        )
    }

    @Test
    fun deltaruneBaseTitleStripsActiveChapterSuffix() {
        assertEquals(
            "DELTARUNE",
            com.cyndyr.crossworlds.runtime.GameRuntimeActivity.stripChapterSuffix("DELTARUNE — Chapter 2")
        )
        assertEquals(
            "DELTARUNE",
            com.cyndyr.crossworlds.runtime.GameRuntimeActivity.stripChapterSuffix("DELTARUNE - chapter 4")
        )
        assertEquals(
            "Undertale",
            com.cyndyr.crossworlds.runtime.GameRuntimeActivity.stripChapterSuffix("Undertale")
        )
    }

    private fun collectAllText(view: View): List<String> {
        val out = mutableListOf<String>()
        if (view is TextView) {
            out.add(view.text?.toString().orEmpty())
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                out.addAll(collectAllText(view.getChildAt(i)))
            }
        }
        return out
    }

    private fun findViewWithText(view: View, needle: String): View? {
        if (view is TextView && view.text?.toString() == needle) {
            return view
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                findViewWithText(view.getChildAt(i), needle)?.let { return it }
            }
        }
        return null
    }
}
