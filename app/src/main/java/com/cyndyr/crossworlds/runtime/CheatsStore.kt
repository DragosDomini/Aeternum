package com.cyndyr.crossworlds.runtime

import android.content.Context

/**
 * Widescreen hack mode passed directly to Butterscotch's native renderer.
 */
enum class WidescreenMode(val key: String, val label: String) {
    OFF("off", "Off (Native)"),
    RATIO_16_9("16_9", "16:9"),
    MATCH_SCREEN("match_screen", "Match Screen");

    companion object {
        fun fromKey(key: String?): WidescreenMode =
            entries.firstOrNull { it.key == key } ?: OFF
    }
}

/**
 * Persistent settings store for real, runtime-backed Crossworlds cheats/enhancements
 * (speed control, widescreen hack, free camera zoom, room warp access, and FPS HUD).
 */
class CheatsStore(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isCheatsEnabled(): Boolean = prefs.getBoolean(KEY_ENABLED, true)
    fun setCheatsEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    fun isAutoBackupBeforeCheat(): Boolean = prefs.getBoolean(KEY_AUTO_BACKUP, true)
    fun setAutoBackupBeforeCheat(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_BACKUP, enabled).apply()
    }

    fun getGameSpeed(): Float =
        prefs.getFloat(KEY_SPEED, 1.0f).coerceIn(MIN_SPEED, MAX_SPEED)

    fun setGameSpeed(speed: Float) {
        prefs.edit().putFloat(KEY_SPEED, speed.coerceIn(MIN_SPEED, MAX_SPEED)).apply()
    }

    fun getWidescreenMode(): WidescreenMode =
        WidescreenMode.fromKey(prefs.getString(KEY_WIDESCREEN, WidescreenMode.OFF.key))

    fun setWidescreenMode(mode: WidescreenMode) {
        prefs.edit().putString(KEY_WIDESCREEN, mode.key).apply()
    }

    fun getCameraZoom(): Float =
        prefs.getFloat(KEY_ZOOM, 1.0f).coerceIn(MIN_ZOOM, MAX_ZOOM)

    fun setCameraZoom(zoom: Float) {
        prefs.edit().putFloat(KEY_ZOOM, zoom.coerceIn(MIN_ZOOM, MAX_ZOOM)).apply()
    }

    fun isShowHud(): Boolean = prefs.getBoolean(KEY_SHOW_HUD, false)
    fun setShowHud(show: Boolean) {
        prefs.edit().putBoolean(KEY_SHOW_HUD, show).apply()
    }

    fun isRealWorldClockEnabled(): Boolean = prefs.getBoolean(KEY_CLOCK_ENABLED, true)
    fun setRealWorldClockEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_CLOCK_ENABLED, enabled).apply()
    }

    fun isClock24Hour(): Boolean = prefs.getBoolean(KEY_CLOCK_24H, false)
    fun setClock24Hour(is24h: Boolean) {
        prefs.edit().putBoolean(KEY_CLOCK_24H, is24h).apply()
    }

    fun isHudShowPlaytime(): Boolean = prefs.getBoolean(KEY_HUD_PLAYTIME, true)
    fun setHudShowPlaytime(show: Boolean) {
        prefs.edit().putBoolean(KEY_HUD_PLAYTIME, show).apply()
    }

    fun isHudShowClock(): Boolean = prefs.getBoolean(KEY_HUD_CLOCK, true)
    fun setHudShowClock(show: Boolean) {
        prefs.edit().putBoolean(KEY_HUD_CLOCK, show).apply()
    }

    fun isHudShowFps(): Boolean = prefs.getBoolean(KEY_HUD_FPS, true)
    fun setHudShowFps(show: Boolean) {
        prefs.edit().putBoolean(KEY_HUD_FPS, show).apply()
    }

    fun isHudShowFrameCount(): Boolean = prefs.getBoolean(KEY_HUD_FRAME_COUNT, true)
    fun setHudShowFrameCount(show: Boolean) {
        prefs.edit().putBoolean(KEY_HUD_FRAME_COUNT, show).apply()
    }

    fun isHudShowSpeed(): Boolean = prefs.getBoolean(KEY_HUD_SPEED, true)
    fun setHudShowSpeed(show: Boolean) {
        prefs.edit().putBoolean(KEY_HUD_SPEED, show).apply()
    }

    fun resetGameplayModifiers() {
        prefs.edit()
            .putFloat(KEY_SPEED, 1.0f)
            .putString(KEY_WIDESCREEN, WidescreenMode.OFF.key)
            .putFloat(KEY_ZOOM, 1.0f)
            .apply()
    }

    companion object {
        private const val PREFS_NAME = "crossworlds_cheats"
        private const val KEY_ENABLED = "cheats_enabled"
        private const val KEY_AUTO_BACKUP = "cheats_auto_backup"
        private const val KEY_SPEED = "cheats_game_speed"
        private const val KEY_WIDESCREEN = "cheats_widescreen_mode"
        private const val KEY_ZOOM = "cheats_camera_zoom"
        private const val KEY_SHOW_HUD = "cheats_show_hud"
        private const val KEY_CLOCK_ENABLED = "cheats_clock_enabled"
        private const val KEY_CLOCK_24H = "cheats_clock_24h"
        private const val KEY_HUD_PLAYTIME = "cheats_hud_playtime"
        private const val KEY_HUD_CLOCK = "cheats_hud_clock"
        private const val KEY_HUD_FPS = "cheats_hud_fps"
        private const val KEY_HUD_FRAME_COUNT = "cheats_hud_frame_count"
        private const val KEY_HUD_SPEED = "cheats_hud_speed"

        const val MIN_SPEED = 0.25f
        const val MAX_SPEED = 4.0f
        const val MIN_ZOOM = 0.5f
        const val MAX_ZOOM = 2.0f

        fun formatSpeed(speed: Float): String = String.format(java.util.Locale.US, "%.2f×", speed)
        fun formatZoom(zoom: Float): String = String.format(java.util.Locale.US, "%.2f×", zoom)

        fun resolveAspectRatio(mode: WidescreenMode, surfaceWidth: Int, surfaceHeight: Int): Float =
            when (mode) {
                WidescreenMode.OFF -> 0f
                WidescreenMode.RATIO_16_9 -> 16f / 9f
                WidescreenMode.MATCH_SCREEN -> {
                    if (surfaceWidth > 0 && surfaceHeight > 0) {
                        if (surfaceWidth >= surfaceHeight) {
                            surfaceWidth.toFloat() / surfaceHeight.toFloat()
                        } else {
                            0f
                        }
                    } else {
                        16f / 9f
                    }
                }
            }
    }
}
