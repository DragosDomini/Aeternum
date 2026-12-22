package com.cyndyr.crossworlds.ui

import android.content.Context
import android.graphics.Color
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.cyndyr.crossworlds.data.GameProfileStore
import com.cyndyr.crossworlds.runtime.BackendAvailability
import com.cyndyr.crossworlds.runtime.CheatsStore
import com.cyndyr.crossworlds.runtime.ControllerStore
import com.cyndyr.crossworlds.runtime.CrossworldsBackendManager
import com.cyndyr.crossworlds.runtime.DeviceGraphicsCapabilities
import com.cyndyr.crossworlds.runtime.WidescreenMode

internal enum class ControlCenterTab(val label: String) {
    NAV("Navigate"),
    CONTROLLER("Controller"),
    AUDIO("Audio"),
    DISPLAY("Display")
}

/**
 * PlayStation 5-inspired floating Quick Control Center overlay.
 * Opens over any active Portal screen without altering scroll/selection state or interrupting navigation context.
 */
internal class PortalControlCenter(
    private val context: Context,
    private val fonts: CwFonts,
    private val portalStore: PortalPreferencesStore,
    private val selectedGameProvider: () -> GameEntry?,
    private val connectedGamepadProvider: () -> String?,
    private val onPlaySound: () -> Unit,
    private val onNavigateSection: (PortalSection) -> Unit,
    private val onPortalPrefsApplied: (rebuildChrome: Boolean) -> Unit,
    private val onExitPortal: () -> Unit,
    private val onClosed: () -> Unit
) {
    private var activeTab: ControlCenterTab = ControlCenterTab.NAV
    private var overlayRoot: FrameLayout? = null
    private var bodyHost: LinearLayout? = null
    private var tabButtons = mutableMapOf<ControlCenterTab, TextView>()
    private var previousFocus: View? = null

    val isOpen: Boolean
        get() = overlayRoot != null

    fun show(host: FrameLayout, isWide: Boolean) {
        if (overlayRoot != null) {
            close()
            return
        }
        previousFocus = host.findFocus()
        val settings = portalStore.loadSettings()
        val anim = settings.animationLevel

        val scrim = FrameLayout(context).apply {
            setBackgroundColor(Color.argb(165, 4, 5, 8))
            isClickable = true
            isFocusable = false
            setOnClickListener {
                onPlaySound()
                close()
            }
        }

        val dockCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = SurfaceStyle.rounded(context, PortalPalette.surfaceOverlay, PortalPalette.gold, 1.2f, radiusDp = 22f)
            setPadding(18.dp(context), 16.dp(context), 18.dp(context), 16.dp(context))
            isClickable = true // consume taps inside card so scrim doesn't dismiss
            elevation = 18f.dpF(context)
        }

        // Header row
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        titleCol.addView(TextView(context).apply {
            text = "CONTROL CENTER"
            typeface = fonts.orbitronBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(PortalPalette.gold)
            letterSpacing = 0.16f
        })
        val caps = DeviceGraphicsCapabilities.probe(context)
        val backends = CrossworldsBackendManager.snapshotAll(context)
        val bsReady = backends.firstOrNull()?.availability == BackendAvailability.READY
        titleCol.addView(TextView(context).apply {
            text = "${if (bsReady) "Butterscotch Ready" else "Butterscotch Check"} · ${caps.glesLabel} · ${caps.availableRamMb} MB free"
            typeface = fonts.monoRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setTextColor(PortalPalette.inkSilver)
            setPadding(0, 2.dp(context), 0, 0)
        })
        header.addView(titleCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(PortalUi.silverPillButton(context, fonts, "Close", anim) {
            onPlaySound()
            close()
        })
        dockCard.addView(header)
        dockCard.addView(PortalUi.spacer(context, 12))

        // Tab strip
        val tabScroll = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
        val tabRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        tabButtons.clear()
        ControlCenterTab.entries.forEachIndexed { idx, tab ->
            val btn = PortalUi.focusableChip(context, fonts, tab.label, active = tab == activeTab, animLevel = anim) {
                onPlaySound()
                activeTab = tab
                refreshTabsAndBody()
            }
            tabButtons[tab] = btn
            tabRow.addView(btn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 48.dp(context)).apply {
                if (idx > 0) marginStart = 8.dp(context)
            })
        }
        tabScroll.addView(tabRow)
        dockCard.addView(tabScroll)
        dockCard.addView(PortalUi.spacer(context, 12))

        val bodyScroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
        }
        val body = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        bodyHost = body
        bodyScroll.addView(body)
        dockCard.addView(bodyScroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        val cardWidth = if (isWide) 620.dp(context) else ViewGroup.LayoutParams.MATCH_PARENT
        val maxHeight = if (isWide) 440.dp(context) else 480.dp(context)
        val lp = FrameLayout.LayoutParams(cardWidth, maxHeight, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            val side = if (isWide) 24.dp(context) else 12.dp(context)
            setMargins(side, 24.dp(context), side, 16.dp(context))
        }
        scrim.addView(dockCard, lp)
        host.addView(scrim, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        overlayRoot = scrim

        refreshTabsAndBody()
        tabButtons[activeTab]?.post { tabButtons[activeTab]?.requestFocus() }

        if (anim != PortalAnimationLevel.OFF) {
            scrim.alpha = 0f
            dockCard.translationY = if (anim == PortalAnimationLevel.FULL) 24f.dpF(context) else 10f.dpF(context)
            scrim.animate().alpha(1f).setDuration(150L).start()
            dockCard.animate().translationY(0f).setDuration(180L).setInterpolator(DecelerateInterpolator()).start()
        }
    }

    fun close() {
        val root = overlayRoot ?: return
        overlayRoot = null
        bodyHost = null
        tabButtons.clear()
        val parent = root.parent as? ViewGroup
        parent?.removeView(root)
        previousFocus?.takeIf { it.isAttachedToWindow }?.requestFocus()
        previousFocus = null
        onClosed()
    }

    private fun refreshTabsAndBody() {
        val anim = portalStore.loadSettings().animationLevel
        tabButtons.forEach { (t, tv) ->
            val active = t == activeTab
            tv.setTextColor(if (active) PortalPalette.bgDeep else PortalPalette.inkSilver)
            tv.background = SurfaceStyle.rounded(
                context,
                if (active) PortalPalette.gold else PortalPalette.bgCharcoal,
                if (active) PortalPalette.goldSoft else PortalPalette.borderSubtle,
                1f,
                radiusDp = 10f
            )
        }
        val body = bodyHost ?: return
        body.removeAllViews()
        when (activeTab) {
            ControlCenterTab.NAV -> populateNavTab(body, anim)
            ControlCenterTab.CONTROLLER -> populateControllerTab(body, anim)
            ControlCenterTab.AUDIO -> populateAudioTab(body, anim)
            ControlCenterTab.DISPLAY -> populateDisplayTab(body, anim)
        }
    }

    private fun populateNavTab(body: LinearLayout, anim: PortalAnimationLevel) {
        val entries = listOf(
            "Return Home" to { close(); onNavigateSection(PortalSection.HOME) },
            "Library" to { close(); onNavigateSection(PortalSection.LIBRARY) },
            "Collections" to { close(); onNavigateSection(PortalSection.COLLECTIONS) },
            "Backends & Packages" to { close(); onNavigateSection(PortalSection.BACKENDS) },
            "Performance & System" to { close(); onNavigateSection(PortalSection.PERFORMANCE) },
            "Portal Settings" to { close(); onNavigateSection(PortalSection.SETTINGS) }
        )
        entries.chunked(2).forEach { pair ->
            val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            pair.forEachIndexed { idx, (label, action) ->
                row.addView(PortalUi.silverPillButton(context, fonts, label, anim) {
                    onPlaySound()
                    action()
                }, LinearLayout.LayoutParams(0, 48.dp(context), 1f).apply {
                    if (idx > 0) marginStart = 8.dp(context)
                })
            }
            if (pair.size == 1) {
                row.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = 8.dp(context) })
            }
            body.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = 8.dp(context)
            })
        }
        body.addView(PortalUi.spacer(context, 4))
        body.addView(PortalUi.goldOutlineButton(context, fonts, "Exit Portal → Standard Android Mode", anim) {
            onPlaySound()
            close()
            onExitPortal()
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 48.dp(context)))
    }

    private fun populateControllerTab(body: LinearLayout, anim: PortalAnimationLevel) {
        val ctrlStore = ControllerStore(context)
        val settings = portalStore.loadSettings()
        val gamepad = connectedGamepadProvider()

        body.addView(TextView(context).apply {
            text = if (gamepad != null) "Connected controller: $gamepad" else "No external controller detected · Touch & D-pad ready"
            typeface = fonts.monoRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(if (gamepad != null) PortalPalette.okEmerald else PortalPalette.inkSilver)
            setPadding(2.dp(context), 0, 2.dp(context), 10.dp(context))
        })

        val profiles = ctrlStore.getAllProfiles()
        val activeProfile = ctrlStore.getActiveProfile()
        addToggleRow(body, "Active Layout Preset", activeProfile.name, anim) {
            val idx = profiles.indexOfFirst { it.id == activeProfile.id }.coerceAtLeast(0)
            val next = profiles[(idx + 1) % profiles.size]
            ctrlStore.setActiveGlobalProfile(next.id)
            refreshTabsAndBody()
        }
        addToggleRow(body, "Auto-Hide Touch on Gamepad", if (ctrlStore.isAutoHideOnPhysical()) "ON" else "OFF", anim) {
            ctrlStore.setAutoHideOnPhysical(!ctrlStore.isAutoHideOnPhysical())
            refreshTabsAndBody()
        }
        addToggleRow(body, "Global Turbo Rate", "${ctrlStore.getGlobalTurboRateHz()} Hz", anim) {
            val cur = ctrlStore.getGlobalTurboRateHz()
            val next = if (cur >= 30) 4 else (cur + 4).coerceAtMost(30)
            ctrlStore.setGlobalTurboRateHz(next)
            refreshTabsAndBody()
        }
        addToggleRow(body, "Portal Button Hints Bar", if (settings.showControllerHints) "ON" else "OFF", anim) {
            portalStore.saveSettings(settings.copy(showControllerHints = !settings.showControllerHints))
            onPortalPrefsApplied(true)
            refreshTabsAndBody()
        }
    }

    private fun populateAudioTab(body: LinearLayout, anim: PortalAnimationLevel) {
        val settings = portalStore.loadSettings()
        addToggleRow(body, "Portal Navigation Sounds", if (settings.navSoundsEnabled) "ON" else "OFF", anim) {
            portalStore.saveSettings(settings.copy(navSoundsEnabled = !settings.navSoundsEnabled))
            refreshTabsAndBody()
        }

        val game = selectedGameProvider()
        if (game != null) {
            val profile = GameProfileStore.load(context, game.uri)
            val title = profile.customName.ifBlank { game.title }
            body.addView(TextView(context).apply {
                text = "SELECTED GAME AUDIO ($title)"
                typeface = fonts.orbitronBold
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                setTextColor(PortalPalette.gold)
                letterSpacing = 0.12f
                setPadding(2.dp(context), 8.dp(context), 2.dp(context), 8.dp(context))
            })
            addToggleRow(body, "Launch Volume", "${profile.audioVolumePercent}%", anim) {
                val next = when {
                    profile.audioVolumePercent >= 100 -> 25
                    else -> (profile.audioVolumePercent + 25).coerceAtMost(100)
                }
                GameProfileStore.save(context, game.uri, profile.copy(audioVolumePercent = next))
                refreshTabsAndBody()
            }
            addToggleRow(body, "Mute Game on Launch", if (profile.muteOnLaunch) "ON" else "OFF", anim) {
                GameProfileStore.save(context, game.uri, profile.copy(muteOnLaunch = !profile.muteOnLaunch))
                refreshTabsAndBody()
            }
        }
    }

    private fun populateDisplayTab(body: LinearLayout, anim: PortalAnimationLevel) {
        val settings = portalStore.loadSettings()
        val cheats = CheatsStore(context)

        addToggleRow(body, "Portal Fullscreen Mode", if (settings.fullscreen) "ON" else "OFF", anim) {
            portalStore.saveSettings(settings.copy(fullscreen = !settings.fullscreen))
            onPortalPrefsApplied(false)
            refreshTabsAndBody()
        }
        addToggleRow(body, "Prefer Landscape in Portal", if (settings.landscapePreferred) "ON" else "OFF", anim) {
            portalStore.saveSettings(settings.copy(landscapePreferred = !settings.landscapePreferred))
            onPortalPrefsApplied(false)
            refreshTabsAndBody()
        }
        addToggleRow(body, "Portal UI Scale", "${settings.uiScalePercent}%", anim) {
            val next = when (settings.uiScalePercent) {
                85 -> 100
                100 -> 115
                115 -> 125
                else -> 85
            }
            portalStore.saveSettings(settings.copy(uiScalePercent = next))
            onPortalPrefsApplied(true)
            refreshTabsAndBody()
        }
        addToggleRow(body, "Atmospheric Background Effects", if (settings.backgroundEffectsEnabled) "ON" else "OFF", anim) {
            portalStore.saveSettings(settings.copy(backgroundEffectsEnabled = !settings.backgroundEffectsEnabled))
            onPortalPrefsApplied(true)
            refreshTabsAndBody()
        }
        addToggleRow(body, "In-Game Widescreen Mode", cheats.getWidescreenMode().label, anim) {
            val all = WidescreenMode.entries
            val next = all[(all.indexOf(cheats.getWidescreenMode()) + 1) % all.size]
            cheats.setWidescreenMode(next)
            refreshTabsAndBody()
        }
        addToggleRow(body, "In-Game FPS HUD Overlay", if (cheats.isShowHud()) "ON" else "OFF", anim) {
            cheats.setShowHud(!cheats.isShowHud())
            refreshTabsAndBody()
        }
    }

    private fun addToggleRow(
        parent: LinearLayout,
        label: String,
        value: String,
        anim: PortalAnimationLevel,
        onClick: () -> Unit
    ) {
        val row = PortalUi.focusableCard(context, anim, radiusDp = 12f) {
            onPlaySound()
            onClick()
        }.apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(14.dp(context), 10.dp(context), 14.dp(context), 10.dp(context))
            addView(TextView(context).apply {
                text = label
                typeface = fonts.bodyBold
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTextColor(PortalPalette.inkWhite)
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(TextView(context).apply {
                text = value
                typeface = fonts.monoBold
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(PortalPalette.gold)
            })
        }
        parent.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 50.dp(context)).apply {
            bottomMargin = 8.dp(context)
        })
    }
}
