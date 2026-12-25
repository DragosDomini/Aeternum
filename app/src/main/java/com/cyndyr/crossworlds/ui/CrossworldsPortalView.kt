package com.cyndyr.crossworlds.ui

import android.animation.ValueAnimator
import android.app.AlertDialog
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SoundEffectConstants
import android.view.View
import android.view.WindowInsets
import android.view.animation.DecelerateInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.cyndyr.crossworlds.data.GameEngine
import com.cyndyr.crossworlds.data.GameProfileStore
import com.cyndyr.crossworlds.data.GameStatsStore
import com.cyndyr.crossworlds.data.GameValidationInfo
import com.cyndyr.crossworlds.runtime.CrossworldsBackendManager
import com.cyndyr.crossworlds.runtime.GameRuntimeInput
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
/**
 * AETERNUM PORTAL — symmetrical three-wing console command lounge combining
 * a panoramic cosmic window backdrop, integrated navigation + library wing,
 * stationary cinematic center showcase, live command deck wing, and full
 * controller navigation.
 *
 * Operates exclusively on Aeternum's authoritative library, profiles, stats, saves,
 * storage, input listeners, and backend manager (zero duplicated data stores).
 */
internal class CrossworldsPortalController(
    private val context: Context,
    private val fonts: CwFonts,
    private val iconStore: IconStore,
    private val portalStore: PortalPreferencesStore,
    private val gamesProvider: () -> List<GameEntry>,
    private val validationProvider: (String) -> GameValidationInfo?,
    private val chapterOptionsProvider: (GameEntry) -> List<DeltaruneChapterOption>? = { null },
    private val onLaunchGame: (GameEntry, Int?) -> String?,
    private val onOpenStandardDetails: (GameEntry) -> Unit,
    private val onOpenProfile: (GameEntry) -> Unit,
    private val onOpenSaves: (GameEntry) -> Unit = {},
    private val onOpenAchievements: (GameEntry) -> Unit = {},
    private val onOpenArtwork: (GameEntry) -> Unit = {},
    private val onRescanGame: (GameEntry) -> Unit = {},
    private val onSelectChapterFolder: (GameEntry, Int) -> Unit = { _, _ -> },
    private val onClearChapterFolder: (GameEntry, Int) -> Unit = { _, _ -> },
    private val onImportGameRequested: (GameEngine) -> Unit = {},
    private val onImportManifestRequested: () -> Unit,
    private val onOpenStandardSettings: () -> Unit,
    private val onExitPortal: () -> Unit,
    private val onPortalSettingsChanged: (() -> Unit)? = null
) {

    var currentSection: PortalSection = PortalSection.HOME
        private set

    private var filter: PortalFilter = PortalFilter.ALL
    private var sort: PortalSort = PortalSort.RECENT_PLAYED
    private var searchQuery: String = ""
    private var selectedCollectionName: String? = null
    private var detailGame: GameEntry? = null
    private var selectedGameUri: String = portalStore.loadSettings().lastSelectedGameUri
    private var connectedGamepadName: String? = GameRuntimeInput.connectedPhysicalGamepads().firstOrNull()?.name
    private var lastStickMoveMs = 0L

    private var rootFrame: FrameLayout? = null
    private var chromeContainer: FrameLayout? = null
    private var contentHost: FrameLayout? = null
    private var detailHost: FrameLayout? = null
    private var leftWingShelfHost: FrameLayout? = null
    private var rightWingHost: FrameLayout? = null
    private var focusContextLabel: TextView? = null
    private var controllerBadge: TextView? = null
    private var backdropAnimator: ValueAnimator? = null
    private val sectionNavButtons = mutableMapOf<PortalSection, View>()
    private var currentWideLayout: Boolean = false
    private var compactLibraryExpanded: Boolean = false
    private var compactCollectionsExpanded: Boolean = false
    private var compactStatusExpanded: Boolean = false

    private val controlCenter = PortalControlCenter(
        context = context,
        fonts = fonts,
        portalStore = portalStore,
        selectedGameProvider = { detailGame ?: findSelectedGame() },
        connectedGamepadProvider = { connectedGamepadName },
        onPlaySound = { playNavSound() },
        onNavigateSection = { target -> navigateToSection(target) },
        onPortalPrefsApplied = { rebuildChrome ->
            onPortalSettingsChanged?.invoke()
            if (rebuildChrome) rebuildPortalChrome() else renderActiveContent(animate = false)
        },
        onExitPortal = { onExitPortal() },
        onClosed = { /* focus restored cleanly inside ControlCenter */ }
    )

    val isControlCenterOpen: Boolean
        get() = controlCenter.isOpen

    val isGameHubOpen: Boolean
        get() = detailGame != null

    fun buildRootView(): View {
        val root = FrameLayout(context).apply {
            setBackgroundColor(PortalPalette.bgDeep)
            isFocusableInTouchMode = true
        }
        rootFrame = root
        rebuildPortalChrome()
        return root
    }

    private fun isWideDisplay(): Boolean {
        val dm = context.resources.displayMetrics
        val widthDp = dm.widthPixels / dm.density
        return widthDp >= 640f
    }

    private fun rebuildPortalChrome() {
        val root = rootFrame ?: return
        backdropAnimator?.cancel()
        backdropAnimator = null
        root.removeAllViews()
        sectionNavButtons.clear()
        leftWingShelfHost = null
        rightWingHost = null
        focusContextLabel = null

        val settings = portalStore.loadSettings()
        currentWideLayout = isWideDisplay()

        val (backdrop, anim) = PortalUi.createAtmosphericBackdrop(context, settings)
        backdropAnimator = anim
        root.addView(backdrop, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        val shell = FrameLayout(context)
        chromeContainer = shell

        val outerLayout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }

        val centerStack = FrameLayout(context)
        val mainHost = FrameLayout(context)
        val hubHost = FrameLayout(context).apply { visibility = View.GONE }
        contentHost = mainHost
        detailHost = hubHost
        centerStack.addView(mainHost, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        centerStack.addView(hubHost, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        if (currentWideLayout) {
            val wingDp = PortalCommandWings.wingWidthDp(context)
            val loungeRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            loungeRow.addView(
                buildLeftNavigationRail(settings, wingDp),
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.MATCH_PARENT)
            )
            loungeRow.addView(
                centerStack,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
            )
            val rHost = FrameLayout(context)
            rightWingHost = rHost
            loungeRow.addView(
                rHost,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.MATCH_PARENT)
            )
            outerLayout.addView(loungeRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
            outerLayout.addView(
                View(context).apply { setBackgroundColor(PortalPalette.silverHairline) },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
            )
            outerLayout.addView(buildControllerHintBar(settings.showControllerHints))
        } else {
            outerLayout.addView(buildCompactTopBar(settings))
            outerLayout.addView(centerStack, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
            outerLayout.addView(buildCompactBottomBar(settings))
        }

        applySystemInsets(outerLayout)
        shell.addView(outerLayout, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        root.addView(shell, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        renderActiveContent(animate = settings.animationLevel != PortalAnimationLevel.OFF)
        if (detailGame != null) {
            renderGameHubOverlay(animate = false)
        }
    }

    fun navigateToSection(target: PortalSection) {
        if (controlCenter.isOpen) controlCenter.close()
        detailGame = null
        detailHost?.apply {
            removeAllViews()
            visibility = View.GONE
        }
        if (currentSection != target) {
            currentSection = target
        }
        renderActiveContent(animate = true)
    }

    fun openGameHub(game: GameEntry) {
        if (controlCenter.isOpen) controlCenter.close()
        selectedGameUri = game.uri
        portalStore.saveSettings(portalStore.loadSettings().copy(lastSelectedGameUri = game.uri))
        detailGame = game
        renderGameHubOverlay(animate = true)
    }

    fun closeGameHub(): Boolean {
        if (detailGame == null) return false
        detailGame = null
        detailHost?.apply {
            removeAllViews()
            visibility = View.GONE
        }
        renderActiveContent(animate = false)
        return true
    }

    fun openControlCenter() {
        val root = rootFrame ?: return
        if (!controlCenter.isOpen) {
            controlCenter.show(root, currentWideLayout)
        }
    }

    fun closeControlCenter(): Boolean {
        if (!controlCenter.isOpen) return false
        controlCenter.close()
        return true
    }

    fun updateControllerState(connected: Boolean, names: List<String>) {
        connectedGamepadName = if (connected) names.firstOrNull() ?: "Controller" else null
        controllerBadge?.apply {
            text = if (connected) "● $connectedGamepadName" else "○ Touch / Keys"
            setTextColor(if (connected) PortalPalette.okEmerald else PortalPalette.inkSilver)
        }
    }

    fun refresh() {
        val currentOpen = detailGame
        if (currentOpen != null) {
            detailGame = gamesProvider().firstOrNull { it.uri == currentOpen.uri }
            if (detailGame == null) {
                detailHost?.apply {
                    removeAllViews()
                    visibility = View.GONE
                }
            }
        }
        val wideNow = isWideDisplay()
        if (wideNow != currentWideLayout) {
            rebuildPortalChrome()
            return
        }
        if (detailGame != null) {
            renderGameHubOverlay(animate = false)
        }
        renderActiveContent(animate = false)
    }

    fun handleKeyEvent(event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN) return false
        return when (event.keyCode) {
            KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_MENU -> {
                playNavSound()
                if (controlCenter.isOpen) controlCenter.close() else openControlCenter()
                true
            }
            KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_ESCAPE -> handleBackPressed()
            KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_PAGE_UP -> {
                if (controlCenter.isOpen || detailGame != null) return false
                shiftSection(-1)
                true
            }
            KeyEvent.KEYCODE_BUTTON_R1, KeyEvent.KEYCODE_PAGE_DOWN -> {
                if (controlCenter.isOpen || detailGame != null) return false
                shiftSection(+1)
                true
            }
            KeyEvent.KEYCODE_BUTTON_X -> {
                if (controlCenter.isOpen) return false
                val game = detailGame ?: findSelectedGame()
                if (game != null) {
                    val added = portalStore.toggleFavorite(game.uri)
                    playNavSound()
                    Toast.makeText(context, if (added) "Added to Favorites" else "Removed from Favorites", Toast.LENGTH_SHORT).show()
                    refresh()
                    true
                } else false
            }
            KeyEvent.KEYCODE_BUTTON_Y -> {
                if (controlCenter.isOpen) return false
                val game = detailGame ?: findSelectedGame()
                if (game != null) {
                    playNavSound()
                    showGameQuickActions(game)
                    true
                } else false
            }
            else -> false
        }
    }

    fun handleBackPressed(): Boolean {
        if (closeControlCenter()) {
            playNavSound()
            return true
        }
        if (closeGameHub()) {
            playNavSound()
            return true
        }
        if (currentSection != PortalSection.HOME) {
            currentSection = PortalSection.HOME
            playNavSound()
            renderActiveContent(animate = true)
            return true
        }
        playNavSound()
        onExitPortal()
        return true
    }

    fun handleGenericMotionEvent(event: MotionEvent): Boolean {
        if ((event.source and android.view.InputDevice.SOURCE_CLASS_JOYSTICK) == 0) return false
        val now = System.currentTimeMillis()
        if (now - lastStickMoveMs < 180L) return false
        val x = event.getAxisValue(MotionEvent.AXIS_X)
        val y = event.getAxisValue(MotionEvent.AXIS_Y)
        val hatX = event.getAxisValue(MotionEvent.AXIS_HAT_X)
        val hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y)
        val dir = when {
            y < -0.6f || hatY < -0.6f -> View.FOCUS_UP
            y > 0.6f || hatY > 0.6f -> View.FOCUS_DOWN
            x < -0.6f || hatX < -0.6f -> View.FOCUS_LEFT
            x > 0.6f || hatX > 0.6f -> View.FOCUS_RIGHT
            else -> return false
        }
        val current = rootFrame?.findFocus()
        val next = current?.focusSearch(dir)
        if (next != null) {
            next.requestFocus()
            playNavSound()
            lastStickMoveMs = now
            return true
        }
        return false
    }

    private fun shiftSection(delta: Int) {
        val all = PortalSection.entries
        val idx = (all.indexOf(currentSection) + delta + all.size) % all.size
        navigateToSection(all[idx])
        playNavSound()
    }

    private fun playNavSound() {
        if (portalStore.loadSettings().navSoundsEnabled) {
            rootFrame?.playSoundEffect(SoundEffectConstants.CLICK)
        }
    }

    private fun buildLeftNavigationRail(settings: PortalSettings, wingWidthDp: Int): View {
        val anim = settings.animationLevel
        val rail = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(PortalPalette.wingGlass)
            setPadding(12.dp(context), 14.dp(context), 12.dp(context), 12.dp(context))
        }

        // Emblem matching right wing symmetry
        rail.addView(TextView(context).apply {
            text = "AETERNUM"
            typeface = fonts.orbitronBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(PortalPalette.inkWhite)
            letterSpacing = 0.12f
        })
        rail.addView(TextView(context).apply {
            text = "PORTAL"
            typeface = fonts.orbitronBlack
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
            setTextColor(PortalPalette.gold)
            letterSpacing = 0.22f
            setPadding(0, 1.dp(context), 0, 8.dp(context))
        })
        rail.addView(
            View(context).apply { setBackgroundColor(PortalPalette.goldHairline) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply { bottomMargin = 8.dp(context) }
        )

        // Primary 6 navigation sections (compact stacked deck)
        val navCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        PortalSection.entries.forEach { sec ->
            val btn = buildRailNavItem(sec, anim)
            sectionNavButtons[sec] = btn
            navCol.addView(btn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 48.dp(context)).apply {
                bottomMargin = 2.dp(context)
            })
        }
        rail.addView(navCol, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        // Silver divider between navigation and integrated library shelf
        rail.addView(
            View(context).apply { setBackgroundColor(PortalPalette.silverHairline) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply {
                topMargin = 6.dp(context)
                bottomMargin = 8.dp(context)
            }
        )

        // Integrated quick-jump Library Shelf
        rail.addView(TextView(context).apply {
            text = "LIBRARY SHELF"
            typeface = fonts.orbitronBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
            setTextColor(PortalPalette.gold)
            letterSpacing = 0.14f
            setPadding(4.dp(context), 0, 4.dp(context), 6.dp(context))
        })
        val shelfHost = FrameLayout(context)
        leftWingShelfHost = shelfHost
        rail.addView(shelfHost, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        // Controller status anchored at foot of left wing
        rail.addView(
            View(context).apply { setBackgroundColor(PortalPalette.silverHairline) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply {
                topMargin = 6.dp(context)
                bottomMargin = 6.dp(context)
            }
        )
        val badge = TextView(context).apply {
            val name = connectedGamepadName
            text = if (name != null) "● $name" else "○ Touch / Keys"
            typeface = fonts.monoRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            setTextColor(if (name != null) PortalPalette.okEmerald else PortalPalette.inkSilver)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(6.dp(context), 8.dp(context), 6.dp(context), 4.dp(context))
        }
        controllerBadge = badge
        rail.addView(badge)

        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(rail, LinearLayout.LayoutParams(wingWidthDp.dp(context), LinearLayout.LayoutParams.MATCH_PARENT))
            addView(View(context).apply { setBackgroundColor(PortalPalette.silverHairline) }, LinearLayout.LayoutParams(1, LinearLayout.LayoutParams.MATCH_PARENT))
        }
    }

    private fun buildRailNavItem(sec: PortalSection, anim: PortalAnimationLevel): View {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = 48.dp(context)
            setPadding(12.dp(context), 0, 12.dp(context), 0)
            isClickable = true
            isFocusable = true
            contentDescription = sec.label
            setOnClickListener {
                playNavSound()
                navigateToSection(sec)
            }
            setOnFocusChangeListener { v, hasFocus ->
                styleNavItem(v, sec, hasFocus, compact = false)
                PortalUi.applyFocusScale(v, hasFocus, anim)
            }
        }
        row.addView(TextView(context).apply {
            text = sec.iconGlyph
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(0, 0, 10.dp(context), 0)
        })
        row.addView(TextView(context).apply {
            text = sec.label
            typeface = fonts.bodyBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        styleNavItem(row, sec, focused = false, compact = false)
        return row
    }

    private fun buildCompactTopBar(settings: PortalSettings): View {
        val anim = settings.animationLevel
        val bar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.argb(236, 8, 10, 16))
            setPadding(14.dp(context), 8.dp(context), 14.dp(context), 8.dp(context))
        }
        val brandCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        brandCol.addView(TextView(context).apply {
            text = "AETERNUM"
            typeface = fonts.orbitronBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(PortalPalette.inkWhite)
            letterSpacing = 0.08f
        })
        brandCol.addView(TextView(context).apply {
            text = "PORTAL"
            typeface = fonts.orbitronBlack
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
            setTextColor(PortalPalette.gold)
            letterSpacing = 0.2f
        })
        bar.addView(brandCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        val clockView = TextView(context).apply {
            val timeFmt = SimpleDateFormat("h:mm a", Locale.getDefault())
            text = timeFmt.format(Date())
            typeface = fonts.monoRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(PortalPalette.inkSilver)
            setPadding(0, 0, 10.dp(context), 0)
        }
        bar.addView(clockView)

        val badge = TextView(context).apply {
            val name = connectedGamepadName
            text = if (name != null) "🎮 $name" else "📱 Touch"
            typeface = fonts.monoRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setTextColor(if (name != null) PortalPalette.okEmerald else PortalPalette.inkSilver)
            setPadding(0, 0, 8.dp(context), 0)
        }
        controllerBadge = badge
        bar.addView(badge)

        bar.addView(PortalUi.silverPillButton(context, fonts, "◈ Control Center", anim) {
            playNavSound()
            openControlCenter()
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 48.dp(context)).apply {
            marginEnd = 6.dp(context)
        })
        bar.addView(PortalUi.goldOutlineButton(context, fonts, "EXIT", anim) {
            playNavSound()
            onExitPortal()
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 48.dp(context)))
        return bar
    }

    private fun buildCompactBottomBar(settings: PortalSettings): View {
        val anim = settings.animationLevel
        val barWrap = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.argb(242, 9, 11, 17))
        }
        barWrap.addView(View(context).apply { setBackgroundColor(PortalPalette.borderSubtle) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1))
        val hScroll = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(10.dp(context), 6.dp(context), 10.dp(context), 6.dp(context))
        }
        PortalSection.entries.forEachIndexed { idx, sec ->
            val item = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                minimumWidth = 64.dp(context)
                minimumHeight = 48.dp(context)
                setPadding(10.dp(context), 4.dp(context), 10.dp(context), 4.dp(context))
                isClickable = true
                isFocusable = true
                contentDescription = sec.label
                setOnClickListener {
                    playNavSound()
                    navigateToSection(sec)
                }
                setOnFocusChangeListener { v, hasFocus ->
                    styleNavItem(v, sec, hasFocus, compact = true)
                    PortalUi.applyFocusScale(v, hasFocus, anim)
                }
                addView(TextView(context).apply {
                    text = sec.iconGlyph
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    gravity = Gravity.CENTER
                })
                addView(TextView(context).apply {
                    text = sec.label
                    typeface = fonts.bodyBold
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                    gravity = Gravity.CENTER
                })
            }
            styleNavItem(item, sec, focused = false, compact = true)
            sectionNavButtons[sec] = item
            row.addView(item, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 48.dp(context)).apply {
                if (idx > 0) marginStart = 4.dp(context)
            })
        }
        hScroll.addView(row)
        barWrap.addView(hScroll)
        return barWrap
    }

    private fun styleNavItem(v: View, sec: PortalSection, focused: Boolean, compact: Boolean) {
        val active = currentSection == sec
        v.background = SurfaceStyle.rounded(
            context,
            fillColor = when {
                active -> PortalPalette.goldDim
                focused -> PortalPalette.surfaceFocus
                else -> Color.TRANSPARENT
            },
            strokeColor = when {
                focused -> PortalPalette.goldSoft
                active -> PortalPalette.gold
                else -> Color.TRANSPARENT
            },
            strokeWidthDp = if (focused) 2f else if (active) 1f else 0f,
            radiusDp = if (compact) 10f else 12f
        )
        val col = if (active || focused) PortalPalette.goldSoft else PortalPalette.inkSilver
        if (v is LinearLayout) {
            for (i in 0 until v.childCount) {
                (v.getChildAt(i) as? TextView)?.setTextColor(col)
            }
        }
    }

    private fun buildControllerHintBar(showHints: Boolean): View {
        val bar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.argb(232, 7, 9, 14))
            setPadding(16.dp(context), 7.dp(context), 16.dp(context), 7.dp(context))
        }
        val focusBadge = TextView(context).apply {
            text = currentFocusContextText()
            typeface = fonts.monoBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            setTextColor(PortalPalette.goldSoft)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, 0, 14.dp(context), 0)
        }
        focusContextLabel = focusBadge
        bar.addView(focusBadge, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        if (showHints) {
            val hints = listOf(
                "D-PAD / STICK" to "Navigate",
                "A" to "Open",
                "B" to "Back",
                "X" to "Favorite",
                "Y" to "Actions",
                "L1 / R1" to "Sections",
                "START" to "Control Center"
            )
            val scroll = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
            val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            hints.forEach { (key, desc) ->
                val chip = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, 0, 12.dp(context), 0)
                }
                chip.addView(TextView(context).apply {
                    text = key
                    typeface = fonts.monoBold
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
                    setTextColor(PortalPalette.gold)
                    background = SurfaceStyle.rounded(context, PortalPalette.goldDim, PortalPalette.goldHairline, 0.9f, radiusDp = 5f)
                    setPadding(5.dp(context), 2.dp(context), 5.dp(context), 2.dp(context))
                })
                chip.addView(TextView(context).apply {
                    text = " $desc"
                    typeface = fonts.bodyMedium
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                    setTextColor(PortalPalette.inkSilver)
                })
                row.addView(chip)
            }
            scroll.addView(row)
            bar.addView(scroll, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        return bar
    }

    private fun currentFocusContextText(): String {
        val openGame = detailGame
        if (openGame != null) {
            val title = GameProfileStore.load(context, openGame.uri).customName.ifBlank { openGame.title }
            return "HUB · ${title.uppercase(Locale.US)}"
        }
        if (currentSection == PortalSection.HOME) {
            val sel = findSelectedGame()
            if (sel != null) {
                val title = GameProfileStore.load(context, sel.uri).customName.ifBlank { sel.title }
                return "FOCUS · ${title.uppercase(Locale.US)}"
            }
        }
        return "DECK · ${currentSection.label.uppercase(Locale.US)}"
    }

    private fun updateFocusContext(labelOverride: String? = null) {
        focusContextLabel?.text = labelOverride ?: currentFocusContextText()
    }

    private fun renderActiveContent(animate: Boolean) {
        sectionNavButtons.forEach { (sec, view) -> styleNavItem(view, sec, view.hasFocus(), !currentWideLayout) }
        val host = contentHost ?: return
        host.removeAllViews()

        val settings = portalStore.loadSettings()
        val anim = settings.animationLevel
        val games = gamesProvider()

        val view = when (currentSection) {
            PortalSection.HOME -> buildHomeView(games, settings)
            PortalSection.LIBRARY -> buildLibraryView(games, settings)
            PortalSection.COLLECTIONS -> PortalCollectionsAndSystem.buildCollectionsView(
                context = context,
                fonts = fonts,
                iconStore = iconStore,
                portalStore = portalStore,
                games = games,
                selectedCollectionName = selectedCollectionName,
                isWide = currentWideLayout,
                anim = anim,
                onPlaySound = { playNavSound() },
                onSelectCollection = { name ->
                    selectedCollectionName = name
                    renderActiveContent(animate = false)
                },
                onOpenGameHub = { g -> openGameHub(g) },
                onLaunchGame = { g -> onLaunchGame(g, null) },
                onRefresh = { renderActiveContent(animate = false) }
            )
            PortalSection.BACKENDS -> PortalCollectionsAndSystem.buildBackendsView(
                context = context,
                fonts = fonts,
                isWide = currentWideLayout,
                anim = anim,
                onPlaySound = { playNavSound() },
                onImportManifestRequested = { onImportManifestRequested() },
                onRefresh = { renderActiveContent(animate = false) }
            )
            PortalSection.PERFORMANCE -> PortalCollectionsAndSystem.buildPerformanceView(
                context = context,
                fonts = fonts,
                games = games,
                isWide = currentWideLayout
            )
            PortalSection.SETTINGS -> PortalCollectionsAndSystem.buildSettingsView(
                context = context,
                fonts = fonts,
                portalStore = portalStore,
                isWide = currentWideLayout,
                onPlaySound = { playNavSound() },
                onPortalSettingsChanged = { rebuildChrome ->
                    onPortalSettingsChanged?.invoke()
                    if (rebuildChrome) rebuildPortalChrome() else renderActiveContent(animate = false)
                },
                onOpenStandardSettings = { onOpenStandardSettings() },
                onExitPortal = { onExitPortal() },
                onRefresh = { renderActiveContent(animate = false) }
            )
        }
        host.addView(view, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        if (currentWideLayout) {
            refreshSideWings(games, settings)
        }
        updateFocusContext()

        if (animate && anim != PortalAnimationLevel.OFF) {
            view.alpha = 0f
            view.translationY = if (anim == PortalAnimationLevel.FULL) 10f.dpF(context) else 4f.dpF(context)
            view.animate().alpha(1f).translationY(0f)
                .setDuration(if (anim == PortalAnimationLevel.FULL) 200L else 95L)
                .setInterpolator(DecelerateInterpolator())
                .start()
        }
    }

    private fun refreshSideWings(games: List<GameEntry>, settings: PortalSettings) {
        val anim = settings.animationLevel
        val favorites = portalStore.getFavorites()
        val statsMap = games.associate { it.uri to GameStatsStore.getGameStats(context, it.uri) }

        leftWingShelfHost?.let { host ->
            host.removeAllViews()
            if (games.isEmpty()) {
                host.addView(TextView(context).apply {
                    text = "No games imported yet."
                    typeface = fonts.bodyRegular
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setTextColor(PortalPalette.inkMuted)
                    setPadding(4.dp(context), 6.dp(context), 4.dp(context), 6.dp(context))
                })
            } else {
                val sorted = games.sortedWith(
                    compareByDescending<GameEntry> { statsMap[it.uri]?.lastPlayedMs ?: 0L }
                        .thenBy { it.title.lowercase(Locale.US) }
                )
                val scroll = ScrollView(context).apply { isVerticalScrollBarEnabled = false }
                val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                val activeUri = (findSelectedGame()?.uri ?: selectedGameUri)
                sorted.forEach { g ->
                    col.addView(
                        PortalCommandWings.buildWingGameRow(
                            context = context,
                            fonts = fonts,
                            iconStore = iconStore,
                            game = g,
                            validation = validationProvider(g.uri),
                            isSelected = g.uri == activeUri,
                            isFav = g.uri in favorites,
                            playtimeMs = statsMap[g.uri]?.totalPlaytimeMs ?: 0L,
                            anim = anim,
                            onFocusGame = { focused ->
                                selectedGameUri = focused.uri
                                portalStore.saveSettings(portalStore.loadSettings().copy(lastSelectedGameUri = focused.uri))
                                val t = GameProfileStore.load(context, focused.uri).customName.ifBlank { focused.title }
                                updateFocusContext("FOCUS · ${t.uppercase(Locale.US)}")
                            },
                            onClickGame = { clicked ->
                                playNavSound()
                                if (currentSection == PortalSection.HOME && detailGame == null && clicked.uri == selectedGameUri) {
                                    openGameHub(clicked)
                                } else {
                                    selectedGameUri = clicked.uri
                                    portalStore.saveSettings(portalStore.loadSettings().copy(lastSelectedGameUri = clicked.uri))
                                    if (currentSection != PortalSection.HOME || detailGame != null) {
                                        openGameHub(clicked)
                                    } else {
                                        renderActiveContent(animate = false)
                                    }
                                }
                            },
                            onLongClickGame = { gLong ->
                                playNavSound()
                                showGameQuickActions(gLong)
                            }
                        ),
                        LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = 5.dp(context)
                        }
                    )
                }
                scroll.addView(col)
                host.addView(scroll, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            }
        }

        rightWingHost?.let { host ->
            host.removeAllViews()
            val wingDp = PortalCommandWings.wingWidthDp(context)
            host.addView(
                PortalCommandWings.buildRightCommandWing(
                    context = context,
                    fonts = fonts,
                    portalStore = portalStore,
                    games = games,
                    anim = anim,
                    widthDp = wingDp,
                    onPlaySound = { playNavSound() },
                    onOpenControlCenter = { openControlCenter() },
                    onNavigateSection = { sec -> navigateToSection(sec) },
                    onOpenCollection = { name ->
                        selectedCollectionName = name
                        navigateToSection(PortalSection.COLLECTIONS)
                    },
                    onCreateCollection = {
                        PortalCollectionsAndSystem.promptCreateCollection(context, portalStore) { created ->
                            selectedCollectionName = created
                            navigateToSection(PortalSection.COLLECTIONS)
                        }
                    },
                    onImportGame = { promptImportGameType() },
                    onExitPortal = { onExitPortal() }
                ),
                FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.MATCH_PARENT)
            )
        }
    }

    private fun renderGameHubOverlay(animate: Boolean) {
        val game = detailGame ?: return
        val host = detailHost ?: return
        val settings = portalStore.loadSettings()
        host.removeAllViews()
        host.visibility = View.VISIBLE
        val hubView = PortalGameDetailView.build(
            context = context,
            fonts = fonts,
            iconStore = iconStore,
            portalStore = portalStore,
            game = game,
            validation = validationProvider(game.uri),
            chapterOptions = chapterOptionsProvider(game),
            isWide = currentWideLayout,
            onPlaySound = { playNavSound() },
            onLaunchGame = { g, ch -> onLaunchGame(g, ch) },
            onOpenStandardDetails = { g -> onOpenStandardDetails(g) },
            onOpenProfile = { g -> onOpenProfile(g) },
            onOpenSaves = { g -> onOpenSaves(g) },
            onOpenAchievements = { g -> onOpenAchievements(g) },
            onOpenArtwork = { g -> onOpenArtwork(g) },
            onRescanGame = { g -> onRescanGame(g) },
            onSelectChapterFolder = { g, ch -> onSelectChapterFolder(g, ch) },
            onClearChapterFolder = { g, ch -> onClearChapterFolder(g, ch) },
            onBack = { closeGameHub() },
            onStateMutated = { renderGameHubOverlay(animate = false) }
        )
        host.addView(hubView, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        updateFocusContext()
        if (animate && settings.animationLevel != PortalAnimationLevel.OFF) {
            hubView.alpha = 0f
            hubView.translationX = 18f.dpF(context)
            hubView.animate().alpha(1f).translationX(0f)
                .setDuration(180L)
                .setInterpolator(DecelerateInterpolator())
                .start()
        }
    }

    private fun findSelectedGame(): GameEntry? {
        val games = gamesProvider()
        if (games.isEmpty()) return null
        return games.firstOrNull { it.uri == selectedGameUri } ?: games.first()
    }

    // =====================================================================
    // 1. HOME — Stationary Cinematic Command Stage + Quick-Switch Carousel
    // =====================================================================

    private fun buildHomeView(games: List<GameEntry>, settings: PortalSettings): View {
        return if (currentWideLayout) {
            buildWideCommandStage(games, settings)
        } else {
            buildCompactCommandHome(games, settings)
        }
    }

    /**
     * Wide/Landscape Center Stage:
     * Stationary dominant cinematic showcase framed beneath the cosmic window arch,
     * with a pinned quick-switch game carousel directly underneath.
     */
    private fun buildWideCommandStage(games: List<GameEntry>, settings: PortalSettings): View {
        val anim = settings.animationLevel
        val statsMap = games.associate { it.uri to GameStatsStore.getGameStats(context, it.uri) }
        val favorites = portalStore.getFavorites()

        val stage = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(18.dp(context), 14.dp(context), 18.dp(context), 12.dp(context))
        }

        if (games.isEmpty()) {
            val emptyWrap = FrameLayout(context)
            emptyWrap.addView(
                buildEmptyLibraryHero(anim),
                FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER)
            )
            stage.addView(emptyWrap, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
            return stage
        }

        val featured = findSelectedGame() ?: games.first()
        selectedGameUri = featured.uri

        // Dominant stationary showcase hero
        stage.addView(
            buildFeaturedHero(
                game = featured,
                playtimeMs = statsMap[featured.uri]?.totalPlaytimeMs ?: 0L,
                launchCount = statsMap[featured.uri]?.launchCount ?: 0,
                isFav = featured.uri in favorites,
                settings = settings,
                fillStageHeight = true
            ),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply {
                bottomMargin = 12.dp(context)
            }
        )

        // Pinned Quick-Switch Carousel beneath the showcase
        val sortedCarousel = games.sortedWith(
            compareByDescending<GameEntry> { statsMap[it.uri]?.lastPlayedMs ?: 0L }
                .thenBy { it.title.lowercase(Locale.US) }
        )
        val carouselHeader = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(2.dp(context), 0, 2.dp(context), 6.dp(context))
        }
        carouselHeader.addView(TextView(context).apply {
            text = "QUICK SWITCH · ${sortedCarousel.size} TITLES"
            typeface = fonts.orbitronBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.8f)
            setTextColor(PortalPalette.inkSilver)
            letterSpacing = 0.14f
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        carouselHeader.addView(TextView(context).apply {
            text = "Browse All →"
            typeface = fonts.bodyBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(PortalPalette.goldSoft)
            gravity = Gravity.CENTER
            minHeight = 48.dp(context)
            setPadding(10.dp(context), 0, 6.dp(context), 0)
            isClickable = true
            isFocusable = true
            setOnClickListener {
                playNavSound()
                navigateToSection(PortalSection.LIBRARY)
            }
        })
        stage.addView(carouselHeader)

        val hScroll = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        sortedCarousel.forEach { g ->
            row.addView(
                buildQuickSwitchTile(g, isSelected = g.uri == featured.uri, isFav = g.uri in favorites, anim = anim),
                LinearLayout.LayoutParams(156.dp(context), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = 10.dp(context)
                }
            )
        }
        hScroll.addView(row)
        stage.addView(hScroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        return stage
    }

    /**
     * Compact / Portrait Home:
     * Keeps the cinematic showcase and quick-switch carousel prominent at the top,
     * followed by collapsible command drawers for Library, Collections, and Backends/Telemetry.
     */
    private fun buildCompactCommandHome(games: List<GameEntry>, settings: PortalSettings): View {
        val anim = settings.animationLevel
        val statsMap = games.associate { it.uri to GameStatsStore.getGameStats(context, it.uri) }
        val favorites = portalStore.getFavorites()
        val collections = portalStore.getCollections()

        val scroll = ScrollView(context).apply { isVerticalScrollBarEnabled = false }
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(14.dp(context), 12.dp(context), 14.dp(context), 22.dp(context))
        }

        if (games.isEmpty()) {
            col.addView(buildEmptyLibraryHero(anim))
            col.addView(PortalUi.spacer(context, 14))
        } else {
            val featured = findSelectedGame() ?: games.first()
            selectedGameUri = featured.uri
            col.addView(
                buildFeaturedHero(
                    game = featured,
                    playtimeMs = statsMap[featured.uri]?.totalPlaytimeMs ?: 0L,
                    launchCount = statsMap[featured.uri]?.launchCount ?: 0,
                    isFav = featured.uri in favorites,
                    settings = settings,
                    fillStageHeight = false
                )
            )
            col.addView(PortalUi.spacer(context, 12))

            // Quick-switch carousel directly beneath hero on portrait
            val hScroll = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
            val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            games.forEach { g ->
                row.addView(
                    buildQuickSwitchTile(g, isSelected = g.uri == featured.uri, isFav = g.uri in favorites, anim = anim),
                    LinearLayout.LayoutParams(144.dp(context), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        marginEnd = 10.dp(context)
                    }
                )
            }
            hScroll.addView(row)
            col.addView(hScroll)
            col.addView(PortalUi.spacer(context, 14))
        }

        // Collapsible Drawer 1: Library Shelf
        val libBody = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        if (games.isEmpty()) {
            libBody.addView(TextView(context).apply {
                text = "Import a GameMaker folder to populate your library shelf."
                typeface = fonts.bodyRegular
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(PortalPalette.inkMuted)
                setPadding(4.dp(context), 4.dp(context), 4.dp(context), 4.dp(context))
            })
        } else {
            val activeUri = findSelectedGame()?.uri ?: selectedGameUri
            games.sortedWith(
                compareByDescending<GameEntry> { statsMap[it.uri]?.lastPlayedMs ?: 0L }
                    .thenBy { it.title.lowercase(Locale.US) }
            ).forEach { g ->
                libBody.addView(
                    PortalCommandWings.buildWingGameRow(
                        context = context,
                        fonts = fonts,
                        iconStore = iconStore,
                        game = g,
                        validation = validationProvider(g.uri),
                        isSelected = g.uri == activeUri,
                        isFav = g.uri in favorites,
                        playtimeMs = statsMap[g.uri]?.totalPlaytimeMs ?: 0L,
                        anim = anim,
                        onFocusGame = { focused -> selectedGameUri = focused.uri },
                        onClickGame = { clicked ->
                            playNavSound()
                            selectedGameUri = clicked.uri
                            portalStore.saveSettings(portalStore.loadSettings().copy(lastSelectedGameUri = clicked.uri))
                            openGameHub(clicked)
                        },
                        onLongClickGame = { gLong ->
                            playNavSound()
                            showGameQuickActions(gLong)
                        }
                    ),
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = 5.dp(context)
                    }
                )
            }
        }
        col.addView(
            PortalCommandWings.buildCompactCollapsibleDrawer(
                context = context,
                fonts = fonts,
                title = "LIBRARY SHELF",
                badge = "${games.size}",
                initiallyExpanded = compactLibraryExpanded,
                anim = anim,
                onPlaySound = { playNavSound() },
                onToggle = { compactLibraryExpanded = it },
                bodyContent = libBody
            ),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = 10.dp(context)
            }
        )

        // Collapsible Drawer 2: Collections & Favorites
        val colBody = PortalCommandWings.buildCollectionsModule(
            context = context,
            fonts = fonts,
            portalStore = portalStore,
            games = games,
            anim = anim,
            onPlaySound = { playNavSound() },
            onOpenCollectionsSection = { navigateToSection(PortalSection.COLLECTIONS) },
            onOpenCollection = { name ->
                selectedCollectionName = name
                navigateToSection(PortalSection.COLLECTIONS)
            },
            onCreateCollection = {
                PortalCollectionsAndSystem.promptCreateCollection(context, portalStore) { created ->
                    selectedCollectionName = created
                    navigateToSection(PortalSection.COLLECTIONS)
                }
            }
        )
        col.addView(
            PortalCommandWings.buildCompactCollapsibleDrawer(
                context = context,
                fonts = fonts,
                title = "COLLECTIONS & FAVORITES",
                badge = "${collections.size}",
                initiallyExpanded = compactCollectionsExpanded,
                anim = anim,
                onPlaySound = { playNavSound() },
                onToggle = { compactCollectionsExpanded = it },
                bodyContent = colBody
            ),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = 10.dp(context)
            }
        )

        // Collapsible Drawer 3: Backends & Telemetry
        val statusBody = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        statusBody.addView(
            PortalCommandWings.buildBackendsModule(
                context = context,
                fonts = fonts,
                anim = anim,
                onPlaySound = { playNavSound() },
                onOpenBackends = { navigateToSection(PortalSection.BACKENDS) }
            ),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = 8.dp(context)
            }
        )
        statusBody.addView(
            PortalCommandWings.buildTelemetryModule(
                context = context,
                fonts = fonts,
                anim = anim,
                onPlaySound = { playNavSound() },
                onOpenPerformance = { navigateToSection(PortalSection.PERFORMANCE) }
            )
        )
        col.addView(
            PortalCommandWings.buildCompactCollapsibleDrawer(
                context = context,
                fonts = fonts,
                title = "BACKENDS & TELEMETRY",
                badge = "LIVE",
                initiallyExpanded = compactStatusExpanded,
                anim = anim,
                onPlaySound = { playNavSound() },
                onToggle = { compactStatusExpanded = it },
                bodyContent = statusBody
            )
        )

        scroll.addView(col)
        return scroll
    }

    private fun buildQuickSwitchTile(
        game: GameEntry,
        isSelected: Boolean,
        isFav: Boolean,
        anim: PortalAnimationLevel
    ): View {
        val profile = GameProfileStore.load(context, game.uri)
        val displayTitle = profile.customName.ifBlank { game.title }
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            isFocusable = true
            clipToOutline = true
            background = SurfaceStyle.rounded(
                context,
                if (isSelected) PortalPalette.goldDim else PortalPalette.surfaceCard,
                if (isSelected) PortalPalette.gold else PortalPalette.silverHairline,
                if (isSelected) 1.6f else 0.9f,
                radiusDp = 12f
            )
            setOnFocusChangeListener { v, hasFocus ->
                v.background = SurfaceStyle.rounded(
                    context,
                    if (isSelected) PortalPalette.goldDim else if (hasFocus) PortalPalette.surfaceFocus else PortalPalette.surfaceCard,
                    if (hasFocus) PortalPalette.goldSoft else if (isSelected) PortalPalette.gold else PortalPalette.silverHairline,
                    if (hasFocus || isSelected) 1.8f else 0.9f,
                    radiusDp = 12f
                )
                PortalUi.applyFocusScale(v, hasFocus, anim)
                if (hasFocus) {
                    selectedGameUri = game.uri
                    portalStore.saveSettings(portalStore.loadSettings().copy(lastSelectedGameUri = game.uri))
                    updateFocusContext("FOCUS · ${displayTitle.uppercase(Locale.US)}")
                }
            }
            setOnClickListener {
                playNavSound()
                if (isSelected) {
                    openGameHub(game)
                } else {
                    selectedGameUri = game.uri
                    portalStore.saveSettings(portalStore.loadSettings().copy(lastSelectedGameUri = game.uri))
                    renderActiveContent(animate = false)
                }
            }
            setOnLongClickListener {
                playNavSound()
                showGameQuickActions(game)
                true
            }
        }

        val art = FrameLayout(context).apply { setBackgroundColor(PortalPalette.bgCharcoal) }
        val cover = iconStore.getGameGrid(game.uri)?.takeIf { File(it).exists() }
            ?: iconStore.getGameHeroBanner(game.uri)?.takeIf { File(it).exists() }
        val bmp = cover?.let { BitmapFactory.decodeFile(it) }
        if (bmp != null) {
            art.addView(ImageView(context).apply {
                setImageBitmap(bmp)
                scaleType = ImageView.ScaleType.CENTER_CROP
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        } else {
            val iv = ImageView(context).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
            iconStore.getGameIcon(game.uri, displayTitle).applyTo(iv, padPx = 10.dp(context), accentColor = PortalPalette.gold)
            art.addView(iv, FrameLayout.LayoutParams(44.dp(context), 44.dp(context), Gravity.CENTER))
        }
        if (isFav) {
            art.addView(TextView(context).apply {
                text = "★"
                setTextColor(PortalPalette.gold)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(5.dp(context), 2.dp(context), 5.dp(context), 2.dp(context))
                background = SurfaceStyle.rounded(context, 0xCC06070A.toInt(), PortalPalette.goldHairline, 0.8f, radiusDp = 6f)
            }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END).apply {
                topMargin = 5.dp(context)
                marginEnd = 5.dp(context)
            })
        }
        card.addView(art, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 68.dp(context)))
        card.addView(TextView(context).apply {
            text = displayTitle
            typeface = fonts.bodyBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f)
            setTextColor(if (isSelected) PortalPalette.goldSoft else PortalPalette.inkWhite)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(9.dp(context), 7.dp(context), 9.dp(context), 7.dp(context))
        })
        return card
    }

    private fun buildEmptyLibraryHero(anim: PortalAnimationLevel): View {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = SurfaceStyle.rounded(context, PortalPalette.surfaceTranslucent, PortalPalette.gold, 1.2f, radiusDp = 22f)
            setPadding(28.dp(context), 40.dp(context), 28.dp(context), 40.dp(context))
        }
        card.addView(TextView(context).apply {
            text = "WELCOME TO AETERNUM PORTAL"
            typeface = fonts.orbitronBlack
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (currentWideLayout) 22f else 17f)
            setTextColor(PortalPalette.goldSoft)
            letterSpacing = 0.12f
            gravity = Gravity.CENTER
        })
        card.addView(TextView(context).apply {
            text = "Your library is ready for its first title.\nImport a GameMaker folder from Main Storage/Aeternum/Games/ to unlock featured artwork, shelves, and Game Hubs."
            typeface = fonts.bodyRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTextColor(PortalPalette.inkSilver)
            gravity = Gravity.CENTER
            setLineSpacing(3f.dpF(context), 1.2f)
            setPadding(0, 12.dp(context), 0, 22.dp(context))
        })
        val btnRow = LinearLayout(context).apply {
            orientation = if (currentWideLayout) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        btnRow.addView(PortalUi.goldPrimaryButton(context, fonts, "+ Import GameMaker Folder", anim) {
            playNavSound()
            onImportGameRequested(GameEngine.GAMEMAKER)
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 48.dp(context)).apply {
            if (currentWideLayout) marginEnd = 10.dp(context) else bottomMargin = 8.dp(context)
        })
        btnRow.addView(PortalUi.silverPillButton(context, fonts, "Return to Standard Mode", anim) {
            playNavSound()
            onExitPortal()
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 48.dp(context)))
        card.addView(btnRow)
        return card
    }

    private fun buildFeaturedHero(
        game: GameEntry,
        playtimeMs: Long,
        launchCount: Int,
        isFav: Boolean,
        settings: PortalSettings,
        fillStageHeight: Boolean = false
    ): View {
        val anim = settings.animationLevel
        val profile = GameProfileStore.load(context, game.uri)
        val displayTitle = profile.customName.ifBlank { game.title }
        val validation = validationProvider(game.uri)
        val engine = profile.resolveEngine(validation?.engine?.takeIf { it != GameEngine.UNKNOWN } ?: game.engine)
        val backend = CrossworldsBackendManager.forEngine(engine)
        val backendSnap = backend.availability(context)
        val hasChapters = chapterOptionsProvider(game)?.any { it.available } == true
        val launchKind = PortalUi.resolveLaunchAction(context, game, validation, profile, hasChapters)

        val hero = FrameLayout(context).apply {
            background = SurfaceStyle.rounded(context, PortalPalette.stageGlass, PortalPalette.silverHairline, 1.2f, radiusDp = 22f)
            clipToOutline = true
        }
        val artworkPath = if (settings.showArtworkBackdrops) {
            iconStore.getGameHeroBanner(game.uri)?.takeIf { File(it).exists() }
                ?: iconStore.getGameGrid(game.uri)?.takeIf { File(it).exists() }
        } else null
        val bmp = artworkPath?.let { BitmapFactory.decodeFile(it) }
        if (bmp != null) {
            hero.addView(ImageView(context).apply {
                setImageBitmap(bmp)
                scaleType = ImageView.ScaleType.CENTER_CROP
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }
        // Cinematic obsidian-charcoal directional veil + bottom grounding gradient
        hero.addView(View(context).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0x3806070A.toInt(), 0xAA080B10.toInt(), 0xF506070A.toInt())
            )
        }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        hero.addView(View(context).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(0xD806070A.toInt(), 0x720E1117.toInt(), 0x2206070A.toInt())
            )
        }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        // Subtle celestial-gold hairline across top bezel
        hero.addView(
            View(context).apply { setBackgroundColor(PortalPalette.goldHairline) },
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, 2.dp(context), Gravity.TOP)
        )

        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = if (fillStageHeight) Gravity.BOTTOM else Gravity.TOP
            val pad = if (currentWideLayout) 26.dp(context) else 20.dp(context)
            setPadding(pad, pad, pad, if (currentWideLayout) 24.dp(context) else 20.dp(context))
        }
        body.addView(TextView(context).apply {
            text = "FEATURED · ${backend.id.shortName.uppercase(Locale.US)}${backendSnap.version?.let { " $it" }.orEmpty()}"
            typeface = fonts.orbitronBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setTextColor(PortalPalette.gold)
            letterSpacing = 0.14f
        })
        body.addView(TextView(context).apply {
            text = displayTitle
            typeface = fonts.orbitronBlack
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (currentWideLayout) 28f else 22f)
            setTextColor(PortalPalette.inkWhite)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, 6.dp(context), 0, 6.dp(context))
        })
        val metaText = buildString {
            append(validation?.summary ?: engine.displayName)
            if (playtimeMs > 0L) append(" · Played ${GameStatsStore.formatDuration(playtimeMs)}")
            if (profile.description.isNotBlank()) append(" — ${profile.description}")
        }
        body.addView(TextView(context).apply {
            text = metaText
            typeface = fonts.bodyRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(PortalPalette.inkSilver)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, 0, 0, 18.dp(context))
        })

        val btnScroll = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
        val btnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        when (launchKind) {
            GameLaunchActionKind.PLAY -> {
                val playLabel = if (launchCount > 0) "▶  CONTINUE" else "▶  PLAY"
                btnRow.addView(PortalUi.goldPrimaryButton(context, fonts, playLabel, anim) {
                    playNavSound()
                    onLaunchGame(game, null)
                }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 48.dp(context)).apply { marginEnd = 10.dp(context) })
            }
            GameLaunchActionKind.INSPECT_ONLY -> {
                btnRow.addView(PortalUi.goldOutlineButton(context, fonts, "INSPECT BUILD", anim) {
                    playNavSound()
                    onLaunchGame(game, null)
                }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 48.dp(context)).apply { marginEnd = 10.dp(context) })
            }
            GameLaunchActionKind.NEEDS_VERIFICATION -> {
                btnRow.addView(PortalUi.goldOutlineButton(context, fonts, "VERIFY FOLDER", anim) {
                    playNavSound()
                    onRescanGame(game)
                }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 48.dp(context)).apply { marginEnd = 10.dp(context) })
            }
            GameLaunchActionKind.BACKEND_UNAVAILABLE -> {
                btnRow.addView(PortalUi.silverPillButton(context, fonts, "Backend Unavailable", anim) {
                    playNavSound()
                    navigateToSection(PortalSection.BACKENDS)
                }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 48.dp(context)).apply { marginEnd = 10.dp(context) })
            }
        }
        btnRow.addView(PortalUi.silverPillButton(context, fonts, "Game Hub", anim) {
            playNavSound()
            openGameHub(game)
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 48.dp(context)).apply { marginEnd = 10.dp(context) })
        btnRow.addView(PortalUi.silverPillButton(context, fonts, if (isFav) "★ Favorited" else "☆ Favorite", anim) {
            playNavSound()
            portalStore.toggleFavorite(game.uri)
            renderActiveContent(animate = false)
        })
        btnScroll.addView(btnRow)
        body.addView(btnScroll)

        hero.addView(
            body,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                if (fillStageHeight) FrameLayout.LayoutParams.MATCH_PARENT else FrameLayout.LayoutParams.WRAP_CONTENT
            )
        )
        return hero
    }

    // =====================================================================
    // 2. LIBRARY — Steam Big Picture Collection Browser
    // =====================================================================

    private fun buildLibraryView(games: List<GameEntry>, settings: PortalSettings): View {
        val anim = settings.animationLevel
        val hPad = if (currentWideLayout) 28.dp(context) else 18.dp(context)
        val scroll = ScrollView(context).apply { isVerticalScrollBarEnabled = false }
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(hPad, 14.dp(context), hPad, 28.dp(context))
        }

        col.addView(
            PortalUi.sectionHeader(
                context,
                fonts,
                title = "LIBRARY (${games.size})",
                subtitle = "Filter, sort, browse, and open full Game Hubs",
                actionLabel = "+ Add Game",
                animLevel = anim
            ) {
                playNavSound()
                promptImportGameType()
            }
        )

        val searchBox = EditText(context).apply {
            hint = "Search titles…"
            setText(searchQuery)
            setTextColor(PortalPalette.inkWhite)
            setHintTextColor(PortalPalette.inkMuted)
            typeface = fonts.bodyRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            isSingleLine = true
            background = SurfaceStyle.rounded(context, PortalPalette.bgCharcoal, PortalPalette.borderSubtle, 1f, radiusDp = 12f)
            setPadding(16.dp(context), 12.dp(context), 16.dp(context), 12.dp(context))
        }
        val gridContainer = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

        fun rebuildGrid() {
            gridContainer.removeAllViews()
            val allGames = gamesProvider()
            val favs = portalStore.getFavorites()
            val filtered = allGames.filter { g ->
                val profile = GameProfileStore.load(context, g.uri)
                val title = profile.customName.ifBlank { g.title }
                val valInfo = validationProvider(g.uri)
                val eng = profile.resolveEngine(valInfo?.engine?.takeIf { it != GameEngine.UNKNOWN } ?: g.engine)
                val matchesSearch = searchQuery.isBlank() || title.contains(searchQuery, ignoreCase = true)
                val matchesFilter = when (filter) {
                    PortalFilter.ALL -> true
                    PortalFilter.GAMEMAKER -> eng == GameEngine.GAMEMAKER
                    PortalFilter.FAVORITES -> g.uri in favs
                }
                matchesSearch && matchesFilter
            }
            val stats = filtered.associate { it.uri to GameStatsStore.getGameStats(context, it.uri) }
            val sorted = when (sort) {
                PortalSort.TITLE -> filtered.sortedBy { it.title.lowercase(Locale.US) }
                PortalSort.RECENT_PLAYED -> filtered.sortedByDescending { stats[it.uri]?.lastPlayedMs ?: 0L }
                PortalSort.MOST_PLAYED -> filtered.sortedByDescending { stats[it.uri]?.totalPlaytimeMs ?: 0L }
                PortalSort.ENGINE -> filtered.sortedBy { it.engine.displayName }
                PortalSort.RECENT_ADDED -> filtered.reversed()
            }

            if (sorted.isEmpty()) {
                gridContainer.addView(TextView(context).apply {
                    text = if (allGames.isEmpty()) {
                        "No games imported yet. Tap + Add Game above to pick a folder."
                    } else {
                        "No titles match your current search or filter."
                    }
                    typeface = fonts.bodyRegular
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                    setTextColor(PortalPalette.inkMuted)
                    gravity = Gravity.CENTER
                    setPadding(0, 36.dp(context), 0, 36.dp(context))
                })
                return
            }

            when (portalStore.loadSettings().defaultLayout) {
                PortalLibraryLayout.SHELF -> {
                    val hScroll = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
                    val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
                    sorted.forEach { g ->
                        row.addView(
                            buildPortalArtworkCard(g, g.uri in favs, widthDp = 224, anim = anim),
                            LinearLayout.LayoutParams(224.dp(context), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                                marginEnd = 14.dp(context)
                            }
                        )
                    }
                    hScroll.addView(row)
                    gridContainer.addView(hScroll)
                }
                PortalLibraryLayout.COMPACT -> {
                    sorted.forEach { g ->
                        gridContainer.addView(
                            buildCompactListRow(g, g.uri in favs, stats[g.uri]?.totalPlaytimeMs ?: 0L, anim),
                            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                                bottomMargin = 8.dp(context)
                            }
                        )
                    }
                }
                PortalLibraryLayout.GRID -> {
                    val dm = context.resources.displayMetrics
                    val widthDp = dm.widthPixels / dm.density
                    val cols = when {
                        widthDp >= 1020f -> 4
                        widthDp >= 680f -> 3
                        else -> 2
                    }
                    sorted.chunked(cols).forEach { chunk ->
                        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
                        chunk.forEachIndexed { idx, g ->
                            row.addView(
                                buildPortalArtworkCard(g, g.uri in favs, widthDp = 0, anim = anim),
                                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                                    if (idx > 0) marginStart = 12.dp(context)
                                }
                            )
                        }
                        repeat(cols - chunk.size) {
                            row.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f).apply {
                                marginStart = 12.dp(context)
                            })
                        }
                        gridContainer.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = 12.dp(context)
                        })
                    }
                }
            }
        }

        searchBox.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                searchQuery = s?.toString().orEmpty()
                rebuildGrid()
            }
            override fun afterTextChanged(s: Editable?) {}
        })
        col.addView(searchBox, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 48.dp(context)))
        col.addView(PortalUi.spacer(context, 10))

        val chipScroll = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
        val chipRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        PortalFilter.entries.forEach { f ->
            chipRow.addView(PortalUi.focusableChip(context, fonts, f.label, active = filter == f, animLevel = anim) {
                filter = f
                playNavSound()
                renderActiveContent(animate = false)
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 48.dp(context)).apply {
                marginEnd = 8.dp(context)
            })
        }
        chipRow.addView(PortalUi.focusableChip(context, fonts, "Sort: ${sort.label}", active = false, animLevel = anim) {
            val all = PortalSort.entries
            sort = all[(all.indexOf(sort) + 1) % all.size]
            playNavSound()
            renderActiveContent(animate = false)
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 48.dp(context)).apply {
            marginEnd = 8.dp(context)
        })
        val currentLayout = portalStore.loadSettings().defaultLayout
        chipRow.addView(PortalUi.focusableChip(context, fonts, "View: ${currentLayout.label}", active = false, animLevel = anim) {
            val all = PortalLibraryLayout.entries
            val next = all[(all.indexOf(currentLayout) + 1) % all.size]
            portalStore.saveSettings(portalStore.loadSettings().copy(defaultLayout = next))
            playNavSound()
            renderActiveContent(animate = false)
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 48.dp(context)))
        chipScroll.addView(chipRow)
        col.addView(chipScroll)
        col.addView(PortalUi.spacer(context, 16))
        rebuildGrid()
        col.addView(gridContainer)
        scroll.addView(col)
        return scroll
    }

    private fun buildPortalArtworkCard(
        game: GameEntry,
        isFav: Boolean,
        widthDp: Int,
        anim: PortalAnimationLevel
    ): View {
        val profile = GameProfileStore.load(context, game.uri)
        val displayTitle = profile.customName.ifBlank { game.title }
        val validation = validationProvider(game.uri)
        val eng = profile.resolveEngine(validation?.engine?.takeIf { it != GameEngine.UNKNOWN } ?: game.engine)
        val stats = GameStatsStore.getGameStats(context, game.uri)
        val hasChapters = chapterOptionsProvider(game)?.any { it.available } == true
        val launchKind = PortalUi.resolveLaunchAction(context, game, validation, profile, hasChapters)

        val isCardSelected = isSelected || game.uri == selectedGameUri
        val card = PortalUi.focusableCard(
            context = context,
            anim = anim,
            radiusDp = 16f,
            onFocusChanged = { hasFocus ->
                if (hasFocus && selectedGameUri != game.uri) {
                    selectedGameUri = game.uri
                    portalStore.saveSettings(portalStore.loadSettings().copy(lastSelectedGameUri = game.uri))
                    playNavSound()
                    renderActiveContent(animate = false)
                }
            }
        ) {
            if (selectedGameUri != game.uri) {
                selectedGameUri = game.uri
                portalStore.saveSettings(portalStore.loadSettings().copy(lastSelectedGameUri = game.uri))
                playNavSound()
                renderActiveContent(animate = false)
            } else {
                playNavSound()
                openGameHub(game)
            }
        }.apply {
            clipToOutline = true
            if (isCardSelected) {
                background = SurfaceStyle.rounded(context, PortalPalette.surfaceCard, PortalPalette.gold, 2f, radiusDp = 16f)
                elevation = 6f.dpF(context)
            }
            setOnLongClickListener {
                playNavSound()
                showGameQuickActions(game)
                true
            }
        }

        val artBox = FrameLayout(context).apply { setBackgroundColor(PortalPalette.bgCharcoal) }
        val cover = iconStore.getGameGrid(game.uri)?.takeIf { File(it).exists() }
            ?: iconStore.getGameHeroBanner(game.uri)?.takeIf { File(it).exists() }
        val bmp = cover?.let { BitmapFactory.decodeFile(it) }
        if (bmp != null) {
            artBox.addView(ImageView(context).apply {
                setImageBitmap(bmp)
                scaleType = ImageView.ScaleType.CENTER_CROP
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        } else {
            val iconView = ImageView(context).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
            iconStore.getGameIcon(game.uri, displayTitle).applyTo(iconView, padPx = 18.dp(context), accentColor = PortalPalette.gold)
            artBox.addView(iconView, FrameLayout.LayoutParams(72.dp(context), 72.dp(context), Gravity.CENTER))
        }
        if (isFav) {
            artBox.addView(TextView(context).apply {
                text = "★"
                setTextColor(PortalPalette.gold)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                setPadding(8.dp(context), 4.dp(context), 8.dp(context), 4.dp(context))
                background = SurfaceStyle.rounded(context, 0xCC06070A.toInt(), PortalPalette.gold, 1f, radiusDp = 8f)
            }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END).apply {
                topMargin = 8.dp(context)
                marginEnd = 8.dp(context)
            })
        }
        val artHeight = if (widthDp == 0) 144.dp(context) else 128.dp(context)
        card.addView(artBox, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, artHeight))

        val info = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(12.dp(context), 10.dp(context), 12.dp(context), 12.dp(context))
        }
        info.addView(TextView(context).apply {
            text = displayTitle
            typeface = fonts.bodyBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(PortalPalette.inkWhite)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        val sub = buildString {
            append(eng.displayName)
            if (stats.totalPlaytimeMs > 0L) append(" · ${GameStatsStore.formatDuration(stats.totalPlaytimeMs)}")
        }
        info.addView(TextView(context).apply {
            text = sub
            typeface = fonts.monoRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setTextColor(PortalPalette.gold)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, 2.dp(context), 0, 10.dp(context))
        })

        when (launchKind) {
            GameLaunchActionKind.PLAY -> {
                info.addView(PortalUi.goldPrimaryButton(context, fonts, "▶  PLAY", anim) {
                    playNavSound()
                    onLaunchGame(game, null)
                }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 48.dp(context)))
            }
            GameLaunchActionKind.INSPECT_ONLY -> {
                info.addView(PortalUi.silverPillButton(context, fonts, "INSPECT", anim) {
                    playNavSound()
                    onLaunchGame(game, null)
                }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 48.dp(context)))
            }
            GameLaunchActionKind.NEEDS_VERIFICATION -> {
                info.addView(PortalUi.silverPillButton(context, fonts, "VERIFY", anim) {
                    playNavSound()
                    onRescanGame(game)
                }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 48.dp(context)))
            }
            GameLaunchActionKind.BACKEND_UNAVAILABLE -> {
                info.addView(PortalUi.silverPillButton(context, fonts, "DETAILS", anim) {
                    playNavSound()
                    openGameHub(game)
                }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 48.dp(context)))
            }
        }
        card.addView(info)
        return card
    }

    private fun buildCompactListRow(
        game: GameEntry,
        isFav: Boolean,
        playtimeMs: Long,
        anim: PortalAnimationLevel
    ): View {
        val profile = GameProfileStore.load(context, game.uri)
        val displayTitle = profile.customName.ifBlank { game.title }
        val validation = validationProvider(game.uri)
        val eng = profile.resolveEngine(validation?.engine?.takeIf { it != GameEngine.UNKNOWN } ?: game.engine)
        val hasChapters = chapterOptionsProvider(game)?.any { it.available } == true
        val launchKind = PortalUi.resolveLaunchAction(context, game, validation, profile, hasChapters)

        val row = PortalUi.focusableCard(context, anim, radiusDp = 12f, onFocusChanged = { hasFocus ->
            if (hasFocus) {
                selectedGameUri = game.uri
                portalStore.saveSettings(portalStore.loadSettings().copy(lastSelectedGameUri = game.uri))
            }
        }) {
            playNavSound()
            openGameHub(game)
        }.apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(12.dp(context), 10.dp(context), 12.dp(context), 10.dp(context))
        }

        val thumb = FrameLayout(context).apply {
            background = SurfaceStyle.rounded(context, PortalPalette.bgCharcoal, PortalPalette.borderSubtle, 1f, radiusDp = 10f)
            clipToOutline = true
        }
        val cover = iconStore.getGameGrid(game.uri)?.takeIf { File(it).exists() }
        val bmp = cover?.let { BitmapFactory.decodeFile(it) }
        if (bmp != null) {
            thumb.addView(ImageView(context).apply {
                setImageBitmap(bmp)
                scaleType = ImageView.ScaleType.CENTER_CROP
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        } else {
            val iv = ImageView(context).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
            iconStore.getGameIcon(game.uri, displayTitle).applyTo(iv, padPx = 8.dp(context), accentColor = PortalPalette.gold)
            thumb.addView(iv, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }
        row.addView(thumb, LinearLayout.LayoutParams(48.dp(context), 48.dp(context)).apply { marginEnd = 12.dp(context) })

        val info = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        info.addView(TextView(context).apply {
            text = if (isFav) "★ $displayTitle" else displayTitle
            typeface = fonts.bodyBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(PortalPalette.inkWhite)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        info.addView(TextView(context).apply {
            val pt = if (playtimeMs > 0L) " · ${GameStatsStore.formatDuration(playtimeMs)}" else ""
            text = "${eng.displayName}$pt"
            typeface = fonts.monoRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(PortalPalette.gold)
        })
        row.addView(info, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = 8.dp(context) })

        val btn = when (launchKind) {
            GameLaunchActionKind.PLAY -> PortalUi.goldPrimaryButton(context, fonts, "▶ Play", anim) {
                playNavSound()
                onLaunchGame(game, null)
            }
            GameLaunchActionKind.INSPECT_ONLY ->
                PortalUi.silverPillButton(context, fonts, "Inspect", anim) {
                    playNavSound()
                    onLaunchGame(game, null)
                }
            GameLaunchActionKind.NEEDS_VERIFICATION ->
                PortalUi.silverPillButton(context, fonts, "Verify", anim) {
                    playNavSound()
                    onRescanGame(game)
                }
            GameLaunchActionKind.BACKEND_UNAVAILABLE ->
                PortalUi.silverPillButton(context, fonts, "Hub", anim) {
                    playNavSound()
                    openGameHub(game)
                }
        }
        row.addView(btn)
        return row
    }

    private fun promptImportGameType() {
        onImportGameRequested(GameEngine.GAMEMAKER)
    }

    private fun showGameQuickActions(game: GameEntry) {
        val isFav = game.uri in portalStore.getFavorites()
        val collections = portalStore.getCollections()
        val items = mutableListOf(
            "Open Game Hub",
            "Launch / Inspect",
            "Game Profile (Controls / Display)",
            "Save Manager",
            if (isFav) "Remove from Favorites" else "Add to Favorites"
        )
        collections.keys.forEach { name ->
            val inCol = game.uri in (collections[name] ?: emptySet())
            items.add(if (inCol) "Remove from \"$name\"" else "Add to \"$name\"")
        }
        AlertDialog.Builder(context)
            .setTitle(game.title)
            .setItems(items.toTypedArray()) { _, which ->
                when (which) {
                    0 -> openGameHub(game)
                    1 -> onLaunchGame(game, null)
                    2 -> onOpenProfile(game)
                    3 -> onOpenSaves(game)
                    4 -> { portalStore.toggleFavorite(game.uri); refresh() }
                    else -> {
                        val name = collections.keys.toList()[which - 5]
                        portalStore.toggleGameInCollection(name, game.uri)
                        refresh()
                    }
                }
            }
            .show()
    }

    @Suppress("DEPRECATION")
    private fun applySystemInsets(target: View) {
        target.setOnApplyWindowInsetsListener { view, insets ->
            val top: Int
            val bottom: Int
            val left: Int
            val right: Int
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val sys = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                top = sys.top; bottom = sys.bottom; left = sys.left; right = sys.right
            } else {
                top = insets.systemWindowInsetTop
                bottom = insets.systemWindowInsetBottom
                left = insets.systemWindowInsetLeft
                right = insets.systemWindowInsetRight
            }
            view.setPadding(left, top, right, bottom)
            insets
        }
        target.requestApplyInsets()
    }
}
