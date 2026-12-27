package com.cyndyr.crossworlds.ui

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import com.cyndyr.crossworlds.R

/**
 * Manages Discord-style switchable Android launcher icons via `<activity-alias>` entries.
 * Always enables the newly selected alias before disabling the previously active one so
 * the app always retains an active launcher entry.
 */
internal object AppIconManager {

    private const val PREFS_NAME = "aeternum_app_icon"
    private const val KEY_ACTIVE_ICON = "active_launcher_icon"

    data class AppIconOption(
        val id: String,
        val label: String,
        val aliasClassName: String,
        val previewBgRes: Int,
        val previewFgRes: Int,
        val accentHex: Int,
        val isDefault: Boolean = false,
        val isFullBleedImage: Boolean = false
    )

    val options: List<AppIconOption> = listOf(
        AppIconOption(
            id = "default",
            label = "Obsidian Gold",
            aliasClassName = "com.cyndyr.crossworlds.LauncherDefault",
            previewBgRes = R.drawable.ic_launcher_bg_obsidian,
            previewFgRes = R.drawable.ic_launcher_fg_obsidian,
            accentHex = 0xFFE6B84D.toInt(),
            isDefault = true
        ),
        AppIconOption(
            id = "classic",
            label = "Original",
            aliasClassName = "com.cyndyr.crossworlds.LauncherClassic",
            previewBgRes = R.drawable.ic_launcher_background,
            previewFgRes = R.drawable.crossworlds_app_icon_1797690968771,
            accentHex = 0xFFA78BFA.toInt(),
            isFullBleedImage = true
        ),
        AppIconOption(
            id = "crimson",
            label = "Crimson Nova",
            aliasClassName = "com.cyndyr.crossworlds.LauncherCrimson",
            previewBgRes = R.drawable.ic_launcher_bg_crimson,
            previewFgRes = R.drawable.ic_launcher_fg_crimson,
            accentHex = 0xFFFF4D6D.toInt()
        ),
        AppIconOption(
            id = "emerald",
            label = "Emerald Hex",
            aliasClassName = "com.cyndyr.crossworlds.LauncherEmerald",
            previewBgRes = R.drawable.ic_launcher_bg_emerald,
            previewFgRes = R.drawable.ic_launcher_fg_emerald,
            accentHex = 0xFF34D399.toInt()
        ),
        AppIconOption(
            id = "cyan",
            label = "Cyber Bolt",
            aliasClassName = "com.cyndyr.crossworlds.LauncherCyan",
            previewBgRes = R.drawable.ic_launcher_bg_cyan,
            previewFgRes = R.drawable.ic_launcher_fg_cyan,
            accentHex = 0xFF22D3EE.toInt()
        ),
        AppIconOption(
            id = "violet",
            label = "Midnight Cube",
            aliasClassName = "com.cyndyr.crossworlds.LauncherViolet",
            previewBgRes = R.drawable.ic_launcher_bg_violet,
            previewFgRes = R.drawable.ic_launcher_fg_violet,
            accentHex = 0xFFA78BFA.toInt()
        )
    )

    fun getActiveOption(context: Context): AppIconOption {
        val pm = context.packageManager
        val pkg = context.packageName
        for (option in options) {
            val state = pm.getComponentEnabledSetting(ComponentName(pkg, option.aliasClassName))
            if (state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
                return option
            }
        }
        val savedId = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_ACTIVE_ICON, "default")
        return options.firstOrNull { it.id == savedId } ?: options.first()
    }

    fun applyOption(context: Context, selected: AppIconOption): Boolean {
        val pm = context.packageManager
        val pkg = context.packageName
        return try {
            // Enable the target alias first so there is never zero enabled launcher entries.
            pm.setComponentEnabledSetting(
                ComponentName(pkg, selected.aliasClassName),
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP
            )
            for (option in options) {
                if (option.id != selected.id) {
                    pm.setComponentEnabledSetting(
                        ComponentName(pkg, option.aliasClassName),
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        PackageManager.DONT_KILL_APP
                    )
                }
            }
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_ACTIVE_ICON, selected.id)
                .apply()
            true
        } catch (_: Exception) {
            false
        }
    }
}
