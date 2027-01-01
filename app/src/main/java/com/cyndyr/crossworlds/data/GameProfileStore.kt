package com.cyndyr.crossworlds.data

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

internal enum class ProfileOrientation(val key: String, val label: String) {
    AUTO("auto", "Auto"),
    LANDSCAPE("landscape", "Landscape"),
    PORTRAIT("portrait", "Portrait");

    companion object {
        fun fromKey(key: String?): ProfileOrientation =
            entries.firstOrNull { it.key == key } ?: AUTO
    }
}

internal enum class ProfileWidescreen(val key: String, val label: String) {
    GLOBAL("global", "Use Global"),
    OFF("off", "Native (Off)"),
    RATIO_16_9("16_9", "16:9"),
    MATCH_SCREEN("full", "Full Screen");

    companion object {
        fun fromKey(key: String?): ProfileWidescreen =
            entries.firstOrNull { it.key == key } ?: GLOBAL
    }
}

internal enum class ProfileRuntimeMode(val key: String, val label: String) {
    AUTO("auto", "Auto (Recommended)"),
    BUTTERSCOTCH("butterscotch", "Butterscotch (GLES3)"),
    PC_RUNTIME("pc_runtime", "PC Runtime (Wine + Box64)"),
    INSPECTOR_ONLY("inspector", "Inspector Only");

    companion object {
        fun fromKey(key: String?): ProfileRuntimeMode =
            entries.firstOrNull { it.key == key } ?: AUTO
    }
}

internal enum class ProfileOsSpoof(val key: String, val label: String) {
    AUTO("auto", "Auto (Match Game Data)"),
    WINDOWS("windows", "Windows PC (os_type = 0)"),
    ANDROID("android", "Android (os_type = 4)"),
    LINUX("linux", "Linux (os_type = 6)");

    companion object {
        fun fromKey(key: String?): ProfileOsSpoof =
            entries.firstOrNull { it.key == key } ?: AUTO
    }
}

/**
 * Independent, persistent per-game configuration profile stored atomically under
 * filesDir/profiles/game_<hash>.json.
 */
internal data class GameProfile(
    val customName: String = "",
    val description: String = "",
    val engineOverrideKey: String = "auto", // "auto", "gamemaker", "unity", "libretro"
    val runtimeMode: ProfileRuntimeMode = ProfileRuntimeMode.AUTO,
    val reportedOsMode: ProfileOsSpoof = ProfileOsSpoof.AUTO,
    val controllerProfileId: String = "",   // "" = global active profile
    val touchControlsVisible: Boolean = true,
    val widescreenOverride: ProfileWidescreen = ProfileWidescreen.GLOBAL,
    val fpsHudOverride: Int = -1,           // -1 global, 0 off, 1 on
    val audioVolumePercent: Int = 100,      // 0..100
    val muteOnLaunch: Boolean = false,
    val orientation: ProfileOrientation = ProfileOrientation.AUTO,
    val autoBackupBeforeLaunch: Boolean = true,
    val maxBackupRetention: Int = 0,        // 0 = global retention
    val compatibilityNotes: String = "",
    val chapterFolderUris: Map<Int, String> = emptyMap(),
    val libretroCoreId: String = "",
    val platformName: String = "",
    val libretroSaveDir: String = "",
    val isFavorite: Boolean = false,
    val showOnHomeScreen: Boolean = true,
    val showOnAppScreen: Boolean = true
) {
    fun resolveEngine(detected: GameEngine): GameEngine = when (engineOverrideKey) {
        "gamemaker" -> GameEngine.GAMEMAKER
        "unity" -> GameEngine.UNITY
        "libretro" -> GameEngine.LIBRETRO
        else -> detected
    }
}

internal object GameProfileStore {

    fun gameKey(gameUri: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(gameUri.toByteArray())
            .take(8)
            .joinToString("") { "%02x".format(it) }

    private fun fileFor(context: Context, gameUri: String): File {
        val dir = File(context.filesDir, "profiles").apply { mkdirs() }
        return File(dir, "game_${gameKey(gameUri)}.json")
    }

    fun load(context: Context, gameUri: String): GameProfile {
        val f = fileFor(context, gameUri)
        if (!f.exists()) return GameProfile()
        return try {
            val obj = JSONObject(f.readText(Charsets.UTF_8))
            val chaptersMap = mutableMapOf<Int, String>()
            obj.optJSONObject("chapterFolderUris")?.let { chObj ->
                val keys = chObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val num = k.toIntOrNull()
                    val uri = chObj.optString(k, "").trim()
                    if (num != null && num > 0 && uri.isNotEmpty()) {
                        chaptersMap[num] = uri
                    }
                }
            }
            GameProfile(
                customName = obj.optString("customName", ""),
                description = obj.optString("description", ""),
                engineOverrideKey = obj.optString("engineOverrideKey", "auto"),
                runtimeMode = ProfileRuntimeMode.fromKey(obj.optString("runtimeMode")),
                reportedOsMode = ProfileOsSpoof.fromKey(obj.optString("reportedOsMode")),
                controllerProfileId = obj.optString("controllerProfileId", ""),
                touchControlsVisible = obj.optBoolean("touchControlsVisible", true),
                widescreenOverride = ProfileWidescreen.fromKey(obj.optString("widescreenOverride")),
                fpsHudOverride = obj.optInt("fpsHudOverride", -1).coerceIn(-1, 1),
                audioVolumePercent = obj.optInt("audioVolumePercent", 100).coerceIn(0, 100),
                muteOnLaunch = obj.optBoolean("muteOnLaunch", false),
                orientation = ProfileOrientation.fromKey(obj.optString("orientation")),
                autoBackupBeforeLaunch = obj.optBoolean("autoBackupBeforeLaunch", true),
                maxBackupRetention = obj.optInt("maxBackupRetention", 0).coerceIn(0, 30),
                compatibilityNotes = obj.optString("compatibilityNotes", ""),
                chapterFolderUris = chaptersMap,
                libretroCoreId = obj.optString("libretroCoreId", ""),
                platformName = obj.optString("platformName", ""),
                libretroSaveDir = obj.optString("libretroSaveDir", ""),
                isFavorite = obj.optBoolean("isFavorite", false),
                showOnHomeScreen = obj.optBoolean("showOnHomeScreen", true),
                showOnAppScreen = obj.optBoolean("showOnAppScreen", true)
            )
        } catch (_: Exception) {
            GameProfile()
        }
    }

    fun save(context: Context, gameUri: String, profile: GameProfile) {
        val obj = JSONObject().apply {
            put("gameUri", gameUri)
            put("customName", profile.customName.trim())
            put("description", profile.description.trim())
            put("engineOverrideKey", profile.engineOverrideKey)
            put("runtimeMode", profile.runtimeMode.key)
            put("reportedOsMode", profile.reportedOsMode.key)
            put("controllerProfileId", profile.controllerProfileId)
            put("touchControlsVisible", profile.touchControlsVisible)
            put("widescreenOverride", profile.widescreenOverride.key)
            put("fpsHudOverride", profile.fpsHudOverride.coerceIn(-1, 1))
            put("audioVolumePercent", profile.audioVolumePercent.coerceIn(0, 100))
            put("muteOnLaunch", profile.muteOnLaunch)
            put("orientation", profile.orientation.key)
            put("autoBackupBeforeLaunch", profile.autoBackupBeforeLaunch)
            put("maxBackupRetention", profile.maxBackupRetention.coerceIn(0, 30))
            put("compatibilityNotes", profile.compatibilityNotes.trim())
            put("libretroCoreId", profile.libretroCoreId.trim())
            put("platformName", profile.platformName.trim())
            put("libretroSaveDir", profile.libretroSaveDir.trim())
            put("isFavorite", profile.isFavorite)
            put("showOnHomeScreen", profile.showOnHomeScreen)
            put("showOnAppScreen", profile.showOnAppScreen)
            if (profile.chapterFolderUris.isNotEmpty()) {
                val chObj = JSONObject()
                profile.chapterFolderUris.toSortedMap().forEach { (num, uri) ->
                    if (num > 0 && uri.isNotBlank()) {
                        chObj.put(num.toString(), uri.trim())
                    }
                }
                put("chapterFolderUris", chObj)
            }
        }
        val target = fileFor(context, gameUri)
        val tmp = File(target.parentFile, "${target.name}.cw_tmp")
        tmp.writeText(obj.toString(2), Charsets.UTF_8)
        if (target.exists()) target.delete()
        tmp.renameTo(target)
    }

    fun delete(context: Context, gameUri: String) {
        fileFor(context, gameUri).delete()
    }
}
