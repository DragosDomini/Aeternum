package com.cyndyr.crossworlds.ui

import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.cyndyr.crossworlds.R
import com.cyndyr.crossworlds.data.GameEngine
import com.cyndyr.crossworlds.data.GameProfile
import com.cyndyr.crossworlds.data.GameProfileStore
import com.cyndyr.crossworlds.data.GameValidationInfo
import com.cyndyr.crossworlds.data.ProfileOrientation
import com.cyndyr.crossworlds.data.ProfileOsSpoof
import com.cyndyr.crossworlds.data.ProfileRuntimeMode
import com.cyndyr.crossworlds.data.ProfileWidescreen
import com.cyndyr.crossworlds.libretro.LibretroCoreManager
import com.cyndyr.crossworlds.runtime.ControllerStore

/**
 * Per-game independent configuration profile editor (custom name, notes, manual engine override,
 * runtime selection, input layout, graphics, audio, display orientation, backups & compatibility).
 */
internal class GameProfileDialog(
    private val context: Context,
    private val fonts: CwFonts,
    private val game: GameEntry,
    private val validation: GameValidationInfo?,
    private val accentColor: Int,
    private val onProfileSaved: (GameProfile) -> Unit
) {
    fun show() {
        val dlg = Dialog(context).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        }

        val surface = ContextCompat.getColor(context, R.color.cw_surface)
        val surfaceRaised = ContextCompat.getColor(context, R.color.cw_surface_raised)
        val border = ContextCompat.getColor(context, R.color.cw_border)
        val pressed = ContextCompat.getColor(context, R.color.cw_surface_pressed)
        val ink = ContextCompat.getColor(context, R.color.cw_ink)
        val inkSecondary = ContextCompat.getColor(context, R.color.cw_ink_secondary)
        val inkMuted = ContextCompat.getColor(context, R.color.cw_ink_muted)

        var draft: GameProfile = GameProfileStore.load(context, game.uri)
        val ctrlStore = ControllerStore(context)
        val ctrlProfiles = listOf("" to "Use Global") + ctrlStore.getAllProfiles().map { it.id to it.name }

        val outer = FrameLayout(context).apply {
            setPadding(16.dp(context), 22.dp(context), 16.dp(context), 22.dp(context))
        }
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = SurfaceStyle.rounded(context, surface, border, 1f, radiusDp = 18f)
            setPadding(18.dp(context), 16.dp(context), 18.dp(context), 14.dp(context))
        }

        card.addView(TextView(context).apply {
            text = "Game Profile"
            typeface = fonts.bodyBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setTextColor(ink)
        })
        card.addView(TextView(context).apply {
            val conf = validation?.confidence?.label ?: "Uncertain"
            text = "${game.title} · Detection: $conf"
            typeface = fonts.bodyRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(inkSecondary)
            setPadding(0, 2.dp(context), 0, 10.dp(context))
        })

        val body = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

        fun label(txt: String): TextView = TextView(context).apply {
            text = txt
            typeface = fonts.bodyMedium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(accentColor)
            setPadding(2.dp(context), 10.dp(context), 2.dp(context), 4.dp(context))
        }

        fun input(hintText: String, initial: String, multiLine: Boolean = false): EditText = EditText(context).apply {
            hint = hintText
            setText(initial)
            setTextColor(ink)
            setHintTextColor(inkMuted)
            isSingleLine = !multiLine
            if (multiLine) minLines = 2
            background = SurfaceStyle.rounded(context, surfaceRaised, border, 1f, radiusDp = 10f)
            setPadding(12.dp(context), 10.dp(context), 12.dp(context), 10.dp(context))
        }

        fun <T> cycleChip(
            prefix: String,
            options: List<Pair<T, String>>,
            current: () -> T,
            onSelect: (T) -> Unit
        ): TextView = TextView(context).apply {
            fun refresh() {
                val cur = current()
                val lbl = options.firstOrNull { it.first == cur }?.second ?: options.first().second
                text = "$prefix: $lbl"
            }
            typeface = fonts.bodyMedium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(ink)
            gravity = Gravity.CENTER_VERTICAL
            minHeight = 48.dp(context)
            setPadding(12.dp(context), 0, 12.dp(context), 0)
            isClickable = true
            isFocusable = true
            background = SurfaceStyle.ripple(context, surfaceRaised, pressed, border, radiusDp = 10f)
            refresh()
            setOnClickListener {
                val idx = options.indexOfFirst { it.first == current() }.coerceAtLeast(0)
                val next = options[(idx + 1) % options.size].first
                onSelect(next)
                refresh()
            }
        }

        // Identity
        body.addView(label("Name & Description"))
        val nameInput = input("Custom display name (optional)", draft.customName)
        val descInput = input("Personal notes or description", draft.description, multiLine = true)
        body.addView(nameInput)
        body.addView(descInput, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = 6.dp(context) })

        // Engine & Runtime
        body.addView(label("Engine & Runtime"))
        val installedCores = LibretroCoreManager(context).listInstalledCores()
        val coreOptions = buildList {
            add("" to "Auto-match / Global default")
            installedCores.forEach { core ->
                add(core.id to "${core.displayName} (${core.abi})")
            }
            if (draft.libretroCoreId.isNotBlank() && installedCores.none { it.id == draft.libretroCoreId }) {
                add(draft.libretroCoreId to "${draft.libretroCoreId} (Missing on device)")
            }
        }
        val engineChip = cycleChip(
            "Engine override",
            listOf(
                "auto" to "Auto (${validation?.engine?.displayName ?: game.engine.displayName})",
                "gamemaker" to "GameMaker",
                "unity" to "Unity",
                "libretro" to "Retro (Libretro)"
            ),
            { draft.engineOverrideKey },
            { draft = draft.copy(engineOverrideKey = it) }
        )
        val coreChip = cycleChip(
            "Libretro core",
            coreOptions,
            { draft.libretroCoreId },
            { draft = draft.copy(libretroCoreId = it) }
        )
        val platformInput = input("Platform name (e.g. GBA, SNES, PS1)", draft.platformName)
        val runtimeChip = cycleChip(
            "Runtime",
            ProfileRuntimeMode.entries.map { it to it.label },
            { draft.runtimeMode },
            { draft = draft.copy(runtimeMode = it) }
        )
        val osChip = cycleChip(
            "Reported OS",
            ProfileOsSpoof.entries.map { it to it.label },
            { draft.reportedOsMode },
            { draft = draft.copy(reportedOsMode = it) }
        )
        body.addView(engineChip)
        body.addView(coreChip, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 48.dp(context)).apply { topMargin = 6.dp(context) })
        body.addView(platformInput, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = 6.dp(context) })
        body.addView(runtimeChip, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 48.dp(context)).apply { topMargin = 6.dp(context) })
        body.addView(osChip, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 48.dp(context)).apply { topMargin = 6.dp(context) })

        // Library Visibility & Favorite
        body.addView(label("Library Visibility & Pinning"))
        val favoriteChip = cycleChip(
            "Favorite",
            listOf(false to "Off", true to "Pinned ★"),
            { draft.isFavorite },
            { draft = draft.copy(isFavorite = it) }
        )
        val showHomeChip = cycleChip(
            "Show on Home Screen",
            listOf(true to "Visible", false to "Hidden"),
            { draft.showOnHomeScreen },
            { draft = draft.copy(showOnHomeScreen = it) }
        )
        val showAppChip = cycleChip(
            "Show on Portal App Screen",
            listOf(true to "Visible", false to "Hidden"),
            { draft.showOnAppScreen },
            { draft = draft.copy(showOnAppScreen = it) }
        )
        body.addView(favoriteChip)
        body.addView(showHomeChip, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 48.dp(context)).apply { topMargin = 6.dp(context) })
        body.addView(showAppChip, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 48.dp(context)).apply { topMargin = 6.dp(context) })

        // Input & Controller
        body.addView(label("Input & Controller"))
        val ctrlChip = cycleChip(
            "Controller layout",
            ctrlProfiles,
            { draft.controllerProfileId },
            { draft = draft.copy(controllerProfileId = it) }
        )
        val touchChip = cycleChip(
            "Touch controls on launch",
            listOf(true to "Visible", false to "Hidden"),
            { draft.touchControlsVisible },
            { draft = draft.copy(touchControlsVisible = it) }
        )
        body.addView(ctrlChip)
        body.addView(touchChip, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 48.dp(context)).apply { topMargin = 6.dp(context) })

        // Graphics & Display
        body.addView(label("Graphics & Display"))
        val wsChip = cycleChip(
            "Widescreen",
            ProfileWidescreen.entries.map { it to it.label },
            { draft.widescreenOverride },
            { draft = draft.copy(widescreenOverride = it) }
        )
        val orientChip = cycleChip(
            "Orientation",
            ProfileOrientation.entries.map { it to it.label },
            { draft.orientation },
            { draft = draft.copy(orientation = it) }
        )
        val hudChip = cycleChip(
            "FPS HUD",
            listOf(-1 to "Use Global", 1 to "On", 0 to "Off"),
            { draft.fpsHudOverride },
            { draft = draft.copy(fpsHudOverride = it) }
        )
        body.addView(wsChip)
        body.addView(orientChip, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 48.dp(context)).apply { topMargin = 6.dp(context) })
        body.addView(hudChip, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 48.dp(context)).apply { topMargin = 6.dp(context) })

        // Audio
        body.addView(label("Audio"))
        val volLabel = TextView(context).apply {
            text = "Launch volume: ${draft.audioVolumePercent}%"
            typeface = fonts.bodyRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(inkSecondary)
        }
        val volSeek = SeekBar(context).apply {
            max = 100
            progress = draft.audioVolumePercent
            progressTintList = ColorStateList.valueOf(accentColor)
            thumbTintList = ColorStateList.valueOf(accentColor)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    draft = draft.copy(audioVolumePercent = progress)
                    volLabel.text = "Launch volume: $progress%"
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        val muteChip = cycleChip(
            "Mute on launch",
            listOf(false to "Off", true to "Muted"),
            { draft.muteOnLaunch },
            { draft = draft.copy(muteOnLaunch = it) }
        )
        body.addView(volLabel)
        body.addView(volSeek)
        body.addView(muteChip, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 48.dp(context)).apply { topMargin = 4.dp(context) })

        // Saves & Compatibility
        body.addView(label("Saves, Backups & Compatibility"))
        val autoBkpChip = cycleChip(
            "Auto-backup on launch",
            listOf(true to "Enabled", false to "Disabled"),
            { draft.autoBackupBeforeLaunch },
            { draft = draft.copy(autoBackupBeforeLaunch = it) }
        )
        val compatInput = input("Compatibility flags or notes (optional)", draft.compatibilityNotes, multiLine = true)
        body.addView(autoBkpChip)
        body.addView(compatInput, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = 6.dp(context) })

        val maxH = (context.resources.displayMetrics.heightPixels * 0.62f).toInt()
        val scroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            addView(body)
        }
        card.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, maxH))

        val actions = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, 12.dp(context), 0, 0)
        }
        actions.addView(TextView(context).apply {
            text = "Cancel"
            typeface = fonts.bodyMedium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(inkSecondary)
            gravity = Gravity.CENTER
            minHeight = 48.dp(context)
            setPadding(16.dp(context), 0, 16.dp(context), 0)
            isClickable = true
            isFocusable = true
            background = SurfaceStyle.ripple(context, Color.TRANSPARENT, pressed, Color.TRANSPARENT, radiusDp = 10f)
            setOnClickListener { dlg.dismiss() }
        })
        actions.addView(TextView(context).apply {
            text = "Save Profile"
            typeface = fonts.bodyBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(CrossworldsComponents.contrastTextOn(accentColor))
            gravity = Gravity.CENTER
            minHeight = 48.dp(context)
            setPadding(20.dp(context), 0, 20.dp(context), 0)
            isClickable = true
            isFocusable = true
            background = SurfaceStyle.ripple(context, accentColor, pressed, Color.TRANSPARENT, radiusDp = 10f)
            setOnClickListener {
                val finalProfile = draft.copy(
                    customName = nameInput.text.toString().trim(),
                    description = descInput.text.toString().trim(),
                    platformName = platformInput.text.toString().trim(),
                    compatibilityNotes = compatInput.text.toString().trim()
                )
                GameProfileStore.save(context, game.uri, finalProfile)
                Toast.makeText(context, "Game profile saved.", Toast.LENGTH_SHORT).show()
                onProfileSaved(finalProfile)
                dlg.dismiss()
            }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 48.dp(context)).apply { marginStart = 8.dp(context) })
        card.addView(actions)

        outer.addView(card, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        dlg.setContentView(outer)
        dlg.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        dlg.show()
    }
}
