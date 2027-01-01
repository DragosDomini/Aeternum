package com.cyndyr.crossworlds.libretro

import android.content.Context
import android.net.Uri
import android.os.Build
import android.view.KeyEvent
import androidx.test.core.app.ApplicationProvider
import com.cyndyr.crossworlds.data.BackupExportResult
import com.cyndyr.crossworlds.data.BackupManager
import com.cyndyr.crossworlds.data.BackupOutcome
import com.cyndyr.crossworlds.data.BackupRestoreResult
import com.cyndyr.crossworlds.data.GameEngine
import com.cyndyr.crossworlds.data.GameProfile
import com.cyndyr.crossworlds.data.GameProfileStore
import com.cyndyr.crossworlds.data.GameStatsStore
import com.cyndyr.crossworlds.pcruntime.PcRuntimeDirectories
import com.cyndyr.crossworlds.ui.AppearanceSettings
import com.cyndyr.crossworlds.ui.AppearanceStore
import com.cyndyr.crossworlds.ui.ArtworkSize
import com.cyndyr.crossworlds.ui.BackgroundMode
import com.cyndyr.crossworlds.ui.GameEntry
import com.cyndyr.crossworlds.ui.IconCatalog
import com.cyndyr.crossworlds.ui.IconSpec
import com.cyndyr.crossworlds.ui.IconStore
import com.cyndyr.crossworlds.ui.InterfaceDensity
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
class LibretroBackupIntegrationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun hostElfMachine(): Int {
        return when (Build.SUPPORTED_ABIS.firstOrNull()) {
            "arm64-v8a" -> 0x00B7
            "armeabi-v7a", "armeabi" -> 0x0028
            "x86_64" -> 0x003E
            "x86" -> 0x0003
            else -> 0x0028
        }
    }

    private fun buildValidElfCore(name: String, sizeBytes: Int = 128): File {
        val bytes = ByteArray(sizeBytes)
        bytes[0] = 0x7F
        bytes[1] = 'E'.code.toByte()
        bytes[2] = 'L'.code.toByte()
        bytes[3] = 'F'.code.toByte()
        bytes[4] = if (hostElfMachine() in setOf(0x00B7, 0x003E)) 2 else 1
        bytes[5] = 1
        ByteBuffer.wrap(bytes, 18, 2).order(ByteOrder.LITTLE_ENDIAN).putShort(hostElfMachine().toShort())
        val f = tempFolder.newFile(name)
        f.writeBytes(bytes)
        return f
    }

    private fun wipeAppStateForMigration(context: Context) {
        context.filesDir.listFiles()?.forEach { it.deleteRecursively() }
        context.noBackupFilesDir.listFiles()?.forEach { it.deleteRecursively() }
        listOf(
            "aeternum_libretro_prefs",
            "crossworlds_controllers",
            "crossworlds_cheats",
            "crossworlds_save_settings",
            "crossworlds_achievements_prefs",
            "crossworlds_library",
            "crossworlds_storage",
            "aeternum_media_prefs",
            "aeternum_steam_portal",
            "crossworlds_appearance",
            "crossworlds_icons"
        ).forEach { prefName ->
            context.getSharedPreferences(prefName, Context.MODE_PRIVATE).edit().clear().commit()
        }
    }

    @Test
    fun exportAndRestore_roundTripsCompleteAeternumAndLibretroEnvironment() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        wipeAppStateForMigration(context)

        val lrStorage = LibretroStorage(context).apply { ensureLayout() }
        val coreManager = LibretroCoreManager(context)

        // 1. Trusted manifest + core binary + core options + global A/V settings
        val coreElf = buildValidElfCore("snes9x_libretro_android.so", sizeBytes = 192)
        val coreSha = LibretroStorage.sha256Hex(coreElf)
        val hostAbi = Build.SUPPORTED_ABIS.firstOrNull() ?: "armeabi-v7a"
        val manifestArr = JSONArray().put(
            JSONObject().apply {
                put("id", "snes9x_libretro_android")
                put("displayName", "Snes9x")
                put("sha256", coreSha)
                put("version", "1.62.3")
                put("abi", hostAbi)
                put("supportedExtensions", JSONArray(listOf("sfc", "smc")))
                put("licenseName", "Non-commercial")
            }
        )
        lrStorage.writeAtomic(lrStorage.manifestFile, manifestArr.toString().toByteArray(Charsets.UTF_8))

        val installRes = coreManager.installCoreFromFile(coreElf, fileName = "snes9x_libretro_android.so")
        assertTrue(installRes is LibretroResult.Ok)
        assertTrue(coreManager.setCoreOption("snes9x_libretro_android", "snes9x_region", "NTSC"))
        assertTrue(coreManager.setCoreOption("snes9x_libretro_android", "snes9x_overclock_cycles", "Light"))

        val customConfig = LibretroGlobalConfig(
            defaultCoreId = "snes9x_libretro_android",
            linearFiltering = true,
            preserveAspectRatio = false,
            audioEnabled = true,
            audioVolumePercent = 82,
            audioLatencyMs = 96,
            touchControlsEnabled = false,
            touchControlsOpacity = 0.55f,
            autoHideTouchOnGamepad = false,
            autoSaveRamOnExit = true
        )
        coreManager.saveGlobalConfig(customConfig)

        // 2. Controller profile + custom button binding + deadzone
        val inputManager = LibretroInputManager(context)
        val customProfile = LibretroInputProfile(
            id = "snes_custom",
            name = "SNES Turbo",
            keyMap = LibretroInputManager.defaultKeyMap() + (KeyEvent.KEYCODE_SPACE to RetroPadButton.A),
            deadzone = 0.24f
        )
        inputManager.saveProfile(customProfile)
        inputManager.setActiveProfile("snes_custom")

        // 3. BIOS file + ROM reference + SRAM + multi-slot save states
        val biosFile = lrStorage.resolveChildSafely(lrStorage.systemDir, "dsp1.rom")
        biosFile.writeBytes(byteArrayOf(0x11, 0x22, 0x33, 0x44))

        val romFile = tempFolder.newFile("chrono_trigger_homebrew.sfc")
        romFile.writeBytes(ByteArray(256) { (it % 127).toByte() })
        val romUri = Uri.fromFile(romFile).toString()
        val gameKey = LibretroStorage.stableKey(romUri)

        val saveManager = LibretroSaveManager(lrStorage)
        val sramBytes = byteArrayOf(0x0A, 0x0B, 0x0C, 0x0D, 0x0E)
        assertTrue(saveManager.saveRamBytes(gameKey, sramBytes) is LibretroResult.Ok)

        val state0 = byteArrayOf(0x50, 0x51, 0x52, 0x53)
        val state2 = byteArrayOf(0x60, 0x61, 0x62, 0x63, 0x64)
        assertTrue(saveManager.writeSaveState(gameKey, 0, "snes9x_libretro_android", "1.62.3", state0) is LibretroResult.Ok)
        assertTrue(saveManager.writeSaveState(gameKey, 2, "snes9x_libretro_android", "1.62.3", state2) is LibretroResult.Ok)

        // 4. Unified Library + GameProfile + Stats + Appearance + Icons + PC Runtime + Media/Portal prefs
        val game = GameEntry("Chrono Homebrew", romUri, GameEngine.LIBRETRO)
        GameProfileStore.save(
            context,
            romUri,
            GameProfile(
                customName = "Chrono Custom",
                engineOverrideKey = "libretro",
                libretroCoreId = "snes9x_libretro_android",
                platformName = "Super Nintendo",
                libretroSaveDir = lrStorage.gameSaveDir(gameKey).absolutePath,
                isFavorite = true,
                showOnHomeScreen = false,
                showOnAppScreen = true
            )
        )
        GameStatsStore.recordSession(context, romUri, "Chrono Homebrew", 1_000_000L, 42_000L, "sess_1")

        val appearanceStore = AppearanceStore(context)
        val expectedAppearance = AppearanceSettings(
            bgMode = BackgroundMode.COLOR,
            bgColor = 0xFF101820.toInt(),
            bgDimAlpha = 140,
            accentColor = 0xFF34D399.toInt(),
            artworkSize = ArtworkSize.LARGE,
            density = InterfaceDensity.COMPACT,
            showAddGameSection = false,
            showPlaytimeOnCards = false
        )
        appearanceStore.save(expectedAppearance)

        val iconStore = IconStore(context)
        iconStore.saveHeroIcon(IconSpec(IconCatalog.PRESET_NOVA, "#22D3EE", null))

        PcRuntimeDirectories.ensureLayout(context)
        File(PcRuntimeDirectories.containersDir(context), "pc_container_1.json")
            .writeText("{\"containerId\":\"pc_container_1\",\"arch\":\"win64\"}")
        File(PcRuntimeDirectories.componentsDir(context), "components_index.json")
            .writeText("{\"wine\":\"9.0\"}")
        File(PcRuntimeDirectories.componentsDir(context), "heavy_wine_tarball.bin")
            .writeBytes(ByteArray(1024))
        File(lrStorage.cacheDir, "temp_rom_copy.sfc").writeBytes(ByteArray(64))

        context.getSharedPreferences("aeternum_media_prefs", Context.MODE_PRIVATE)
            .edit().putString("last_media_pkg", "org.foobar2000").commit()
        context.getSharedPreferences("aeternum_steam_portal", Context.MODE_PRIVATE)
            .edit().putString("pinned_ids", "620,400").commit()

        // 5. Export full Aeternum backup
        val zipFile = tempFolder.newFile("aeternum_full_migration.zip")
        val exportOutcome = BackupManager.exportBackup(
            context = context,
            destinationUri = Uri.fromFile(zipFile),
            appearance = expectedAppearance,
            games = listOf(game),
            iconStore = iconStore
        )
        assertTrue(exportOutcome is BackupOutcome.Success)
        val exported = (exportOutcome as BackupOutcome.Success<BackupExportResult>).data
        assertEquals(1, exported.gameCount)
        assertEquals(1, exported.libretroCoresCount)
        assertEquals(1, exported.libretroSavesCount)
        assertEquals(2, exported.libretroStatesCount)
        assertEquals(1, exported.libretroSystemFilesCount)
        assertTrue(exported.skippedItems.any { it.contains("pc_runtime/components") })
        assertTrue(exported.skippedItems.any { it.contains("libretro/cache") })

        // 6. Wipe everything cleanly (simulating clean reinstall / new device)
        wipeAppStateForMigration(context)
        assertTrue(coreManager.listInstalledCores().isEmpty())

        // 7. Restore full backup
        val restoreOutcome = BackupManager.restoreBackup(
            context = context,
            sourceUri = Uri.fromFile(zipFile),
            appearanceStore = appearanceStore,
            iconStore = iconStore
        )
        assertTrue(restoreOutcome is BackupOutcome.Success)
        val restored = (restoreOutcome as BackupOutcome.Success<BackupRestoreResult>).data
        assertEquals(1, restored.gameCount)
        assertEquals(1, restored.libretroCoresCount)
        assertTrue(restored.libretroSavesCount >= 1)
        assertTrue(restored.libretroStatesCount >= 2)
        assertEquals(1, restored.libretroSystemFilesCount)
        assertTrue("Expected no missing cores: ${restored.missingCoresOnDevice}", restored.missingCoresOnDevice.isEmpty())
        assertTrue("Expected accessible ROM: ${restored.missingContentRefs}", restored.missingContentRefs.isEmpty())

        // Verify Appearance & Hero Icon
        val restoredAppearance = appearanceStore.load()
        assertEquals(expectedAppearance.bgColor, restoredAppearance.bgColor)
        assertEquals(expectedAppearance.accentColor, restoredAppearance.accentColor)
        assertEquals(ArtworkSize.LARGE, restoredAppearance.artworkSize)
        assertEquals(InterfaceDensity.COMPACT, restoredAppearance.density)
        assertFalse(restoredAppearance.showAddGameSection)
        assertFalse(restoredAppearance.showPlaytimeOnCards)
        assertEquals(IconCatalog.PRESET_NOVA, iconStore.getHeroIcon().presetId)

        // Verify Libretro core, SHA-256, core options & global config
        val restoredCore = coreManager.getCore("snes9x_libretro_android")
        assertNotNull(restoredCore)
        assertEquals("1.62.3", restoredCore?.version)
        assertEquals(LibretroVerificationStatus.VERIFIED, restoredCore?.verificationStatus)
        assertEquals("NTSC", restoredCore?.coreOptions?.get("snes9x_region"))
        assertEquals("Light", restoredCore?.coreOptions?.get("snes9x_overclock_cycles"))
        assertEquals(customConfig, coreManager.getGlobalConfig())
        assertTrue(lrStorage.manifestFile.exists())

        // Verify Input profile & remapped button
        val restoredInput = LibretroInputManager(context)
        assertEquals("snes_custom", restoredInput.getActiveProfile().id)
        assertEquals(0.24f, restoredInput.getActiveProfile().deadzone, 0.001f)
        assertEquals(RetroPadButton.A, restoredInput.getActiveProfile().keyMap[KeyEvent.KEYCODE_SPACE])

        // Verify BIOS, SRAM & both save-state slots
        assertTrue(lrStorage.resolveChildSafely(lrStorage.systemDir, "dsp1.rom").exists())
        val (restoredSram, sramRecovered) = saveManager.loadRamBytes(gameKey)
        assertFalse(sramRecovered)
        assertArrayEquals(sramBytes, restoredSram)

        val states = saveManager.listSaveStates(gameKey)
        assertEquals(2, states.size)
        val slot0Data = saveManager.readSaveStateForCore(gameKey, 0, "snes9x_libretro_android", "1.62.3")
        val slot2Data = saveManager.readSaveStateForCore(gameKey, 2, "snes9x_libretro_android", "1.62.3")
        assertArrayEquals(state0, (slot0Data as LibretroResult.Ok).value)
        assertArrayEquals(state2, (slot2Data as LibretroResult.Ok).value)

        // Verify GameProfile, Stats, Media/Portal Prefs, and PC Runtime configs
        val restoredProfile = GameProfileStore.load(context, romUri)
        assertEquals("Chrono Custom", restoredProfile.customName)
        assertEquals("libretro", restoredProfile.engineOverrideKey)
        assertEquals("snes9x_libretro_android", restoredProfile.libretroCoreId)
        assertEquals("Super Nintendo", restoredProfile.platformName)
        assertTrue(restoredProfile.isFavorite)
        assertFalse(restoredProfile.showOnHomeScreen)
        assertTrue(restoredProfile.showOnAppScreen)
        assertEquals(lrStorage.gameSaveDir(gameKey).absolutePath, restoredProfile.libretroSaveDir)

        val stats = GameStatsStore.snapshot(context)
        assertEquals(42_000L, stats.totalPlaytimeMs)
        assertEquals(1, stats.totalLaunches)

        assertEquals(
            "org.foobar2000",
            context.getSharedPreferences("aeternum_media_prefs", Context.MODE_PRIVATE).getString("last_media_pkg", null)
        )
        assertEquals(
            "620,400",
            context.getSharedPreferences("aeternum_steam_portal", Context.MODE_PRIVATE).getString("pinned_ids", null)
        )
        assertTrue(File(PcRuntimeDirectories.containersDir(context), "pc_container_1.json").exists())
        assertTrue(File(PcRuntimeDirectories.componentsDir(context), "components_index.json").exists())
    }

    @Test
    fun restoreMigration_missingCoreBinaryAndMissingRom_preservesConfigAndReportsRecoveryPath() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        wipeAppStateForMigration(context)

        val lrStorage = LibretroStorage(context).apply { ensureLayout() }
        val coreManager = LibretroCoreManager(context)
        val coreElf = buildValidElfCore("fceumm_libretro_android.so", sizeBytes = 160)
        coreManager.installCoreFromFile(
            coreElf,
            fileName = "fceumm_libretro_android.so",
            extensionsOverride = listOf("nes")
        )
        coreManager.setCoreOption("fceumm_libretro_android", "fceumm_region", "PAL")

        val tempRom = tempFolder.newFile("missing_after_migrate.nes")
        tempRom.writeBytes(ByteArray(128) { 0x5A })
        val romUri = Uri.fromFile(tempRom).toString()
        val gameKey = LibretroStorage.stableKey(romUri)

        val saveManager = LibretroSaveManager(lrStorage)
        val sram = byteArrayOf(1, 3, 5, 7)
        saveManager.saveRamBytes(gameKey, sram)
        saveManager.writeSaveState(gameKey, 1, "fceumm_libretro_android", "", byteArrayOf(9, 8, 7))

        val game = GameEntry("Missing NES ROM", romUri, GameEngine.LIBRETRO)
        GameProfileStore.save(
            context,
            romUri,
            GameProfile(
                engineOverrideKey = "libretro",
                libretroCoreId = "fceumm_libretro_android",
                platformName = "NES",
                libretroSaveDir = "/old/device/path/saves"
            )
        )

        val fullZip = tempFolder.newFile("full_before_strip.zip")
        assertTrue(
            BackupManager.exportBackup(
                context,
                Uri.fromFile(fullZip),
                AppearanceSettings(),
                listOf(game),
                IconStore(context)
            ) is BackupOutcome.Success
        )

        // Create a migration zip simulating an exported archive without the .so binary
        val strippedZip = tempFolder.newFile("stripped_core.zip")
        ZipInputStream(fullZip.inputStream()).use { zin ->
            ZipOutputStream(FileOutputStream(strippedZip)).use { zout ->
                while (true) {
                    val entry = zin.nextEntry ?: break
                    if (!entry.name.startsWith("libretro/cores/")) {
                        zout.putNextEntry(ZipEntry(entry.name))
                        zin.copyTo(zout)
                        zout.closeEntry()
                    }
                    zin.closeEntry()
                }
            }
        }

        // Delete ROM file & wipe device state
        assertTrue(tempRom.delete())
        wipeAppStateForMigration(context)

        val restoreOutcome = BackupManager.restoreBackup(
            context = context,
            sourceUri = Uri.fromFile(strippedZip),
            appearanceStore = AppearanceStore(context),
            iconStore = IconStore(context)
        )
        assertTrue(restoreOutcome is BackupOutcome.Success)
        val res = (restoreOutcome as BackupOutcome.Success<BackupRestoreResult>).data

        // Must report BOTH the missing core and missing ROM without discarding saved configs or saves
        assertTrue(res.missingCoresOnDevice.any { it.contains("fceumm_libretro_android") })
        assertTrue(res.missingContentRefs.any { it.contains("Missing NES ROM") })

        // Preserved saves & GameProfile on new device path
        val restoredProfile = GameProfileStore.load(context, romUri)
        assertEquals("fceumm_libretro_android", restoredProfile.libretroCoreId)
        assertEquals("NES", restoredProfile.platformName)
        assertEquals(lrStorage.gameSaveDir(gameKey).absolutePath, restoredProfile.libretroSaveDir)
        assertArrayEquals(sram, saveManager.loadRamBytes(gameKey).first)
        assertEquals(1, saveManager.listSaveStates(gameKey).size)

        // Preserved core options survive until user re-imports the .so core!
        val rawBeforeReimport = coreManager.loadAllRegisteredCoresRaw()
        assertEquals(1, rawBeforeReimport.size)
        assertEquals("PAL", rawBeforeReimport.first().coreOptions["fceumm_region"])

        val reimportRes = coreManager.installCoreFromFile(coreElf, fileName = "fceumm_libretro_android.so")
        assertTrue(reimportRes is LibretroResult.Ok)
        val reimportedCore = coreManager.getCore("fceumm_libretro_android")
        assertNotNull(reimportedCore)
        assertEquals("PAL", reimportedCore?.coreOptions?.get("fceumm_region"))
    }
}
