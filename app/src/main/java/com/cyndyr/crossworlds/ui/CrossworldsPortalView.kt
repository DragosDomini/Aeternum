package com.cyndyr.crossworlds.ui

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
import com.cyndyr.crossworlds.runtime.BackendId
import com.cyndyr.crossworlds.runtime.BackendPackageManager
import com.cyndyr.crossworlds.runtime.CrossworldsBackendManager
import com.cyndyr.crossworlds.runtime.DeviceGraphicsCapabilities
import com.cyndyr.crossworlds.runtime.GameRuntimeInput
import java.io.File
import java.util.Locale

internal enum class PortalSection(val label: String) {
    HOME("HOME"),
    LIBRARY("LIBRARY"),
    BACKENDS("BACKENDS"),
    SETTINGS("SETTINGS")
}

private enum class PortalFilter(val label: String) {
    ALL("All"),
    GAMEMAKER("GameMaker"),
    UNITY("Unity"),
    FAVORITES("Favorites")
}

private enum class PortalSort(val label: String) {
    TITLE("A → Z"),
    RECENT_PLAYED("Recent"),
    MOST_PLAYED("Most Played"),
    ENGINE("Engine"),
    RECENT_ADDED("Newest")
}

/**
 * CROSSWORLDS PORTAL — official fullscreen, controller-first gaming presentation mode.
 *
 * Palette: deep black & charcoal, silver & white typography, celestial gold accents.
 * Reuses Crossworlds' single authoritative game library, profiles, stats, storage,
 * input listeners, IconStore, and CrossworldsBackendManager (zero duplication).
 */
internal class CrossworldsPortalController(
    private val context: Context,
    private val fonts: CwFonts,
    private val iconStore: IconStore,
    private val portalStore: PortalPreferencesStore,
    private val gamesProvider: () -> List<GameEntry>,
    private val validationProvider: (String) -> GameValidationInfo?,
    private val onLaunchGame: (GameEntry) -> Unit,
    private val onOpenDetails: (GameEntry) -> Unit,
    private val onOpenProfile: (GameEntry) -> Unit,
    private val onImportManifestRequested: () -> Unit,
    private val onOpenStandardSettings: () -> Unit,
    private val onExitPortal: () -> Unit,
    private val onPortalSettingsChanged: (() -> Unit)? = null
) {

    // Portal celestial-gold palette
    private val bgDeep = Color.rgb(6, 7, 10)
    private val bgCharcoal = Color.rgb(14, 17, 23)
    private val surfaceCard = Color.rgb(20, 24, 33)
    private val surfaceFocus = Color.rgb(30, 34, 44)
    private val borderSubtle = Color.rgb(42, 48, 62)
    private val gold = Color.rgb(230, 184, 77)
    private val goldSoft = Color.rgb(245, 213, 124)
    private val goldDim = Color.rgb(46, 38, 18)
    private val inkWhite = Color.rgb(244, 246, 250)
    private val inkSilver = Color.rgb(182, 191, 206)
    private val inkMuted = Color.rgb(124, 133, 152)
    private val okEmerald = Color.rgb(52, 211, 153)
    private val warnAmber = Color.rgb(234, 179, 8)
    private val errRed = Color.rgb(248, 113, 113)

    private var section: PortalSection = PortalSection.HOME
    private var filter: PortalFilter = PortalFilter.ALL
    private var activeCollection: String? = null
    private var sort: PortalSort = PortalSort.RECENT_PLAYED
    private var searchQuery: String = ""
    private var selectedGameUri: String = portalStore.loadSettings().lastSelectedGameUri
    private var connectedGamepadName: String? = GameRuntimeInput.connectedPhysicalGamepads().firstOrNull()?.name
    private var lastStickMoveMs = 0L

    private var rootFrame: FrameLayout? = null
    private var contentHost: FrameLayout? = null
    private var controllerBadge: TextView? = null
    private var sectionButtons = mutableMapOf<PortalSection, TextView>()
    private var backCallback: (() -> Boolean)? = null

    fun buildRootView(): View {
        val settings = portalStore.loadSettings()
        val root = FrameLayout(context).apply {
            setBackgroundColor(bgDeep)
            isFocusableInTouchMode = true
        }
        rootFrame = root

        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.TRANSPARENT)
        }
        layout.addView(buildTopBar(settings))

        val host = FrameLayout(context)
        contentHost = host
        layout.addView(host, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        if (settings.showControllerHints) {
            layout.addView(buildControllerHintBar())
        }

        applySystemInsets(layout)
        root.addView(layout, FrameLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT))

        renderActiveSection(animate = settings.animationLevel != PortalAnimationLevel.OFF)
        return root
    }

    fun updateControllerState(connected: Boolean, names: List<String>) {
        connectedGamepadName = if (connected) names.firstOrNull() ?: "Controller" else null
        controllerBadge?.apply {
            text = if (connected) "● ${connectedGamepadName}" else "○ Touch / Keys"
            setTextColor(if (connected) okEmerald else inkSilver)
        }
    }

    fun refresh() {
        renderActiveSection(animate = false)
    }

    fun handleKeyEvent(event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN) return false
        return when (event.keyCode) {
            KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_PAGE_UP -> {
                shiftSection(-1)
                true
            }
            KeyEvent.KEYCODE_BUTTON_R1, KeyEvent.KEYCODE_PAGE_DOWN -> {
                shiftSection(+1)
                true
            }
            KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_MENU -> {
                showQuickMenu()
                true
            }
            KeyEvent.KEYCODE_BUTTON_X -> {
                val game = findSelectedGame()
                if (game != null) {
                    val added = portalStore.toggleFavorite(game.uri)
                    playNavSound()
                    Toast.makeText(context, if (added) "Added to Favorites" else "Removed from Favorites", Toast.LENGTH_SHORT).show()
                    renderActiveSection(animate = false)
                    true
                } else false
            }
            KeyEvent.KEYCODE_BUTTON_Y -> {
                section = PortalSection.LIBRARY
                renderActiveSection(animate = false)
                true
            }
            KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_ESCAPE -> handleBackPressed()
            else -> false
        }
    }

    fun handleBackPressed(): Boolean {
        return if (backCallback?.invoke() == true) {
            true
        } else if (section != PortalSection.HOME) {
            section = PortalSection.HOME
            playNavSound()
            renderActiveSection(animate = true)
            true
        } else {
            onExitPortal()
            true
        }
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
        val idx = (all.indexOf(section) + delta + all.size) % all.size
        section = all[idx]
        playNavSound()
        renderActiveSection(animate = true)
    }

    private fun playNavSound() {
        if (portalStore.loadSettings().navSoundsEnabled) {
            rootFrame?.playSoundEffect(SoundEffectConstants.CLICK)
        }
    }

    private fun buildTopBar(settings: PortalSettings): View {
        val scale = settings.uiScalePercent / 100f
        val bar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.argb(235, 10, 12, 18))
            setPadding(16.dp(context), 10.dp(context), 16.dp(context), 10.dp(context))
        }

        // Brand mark
        val brandCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        brandCol.addView(TextView(context).apply {
            text = "CROSSWORLDS"
            typeface = fonts.orbitronBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f * scale)
            setTextColor(inkWhite)
            letterSpacing = 0.08f
        })
        brandCol.addView(TextView(context).apply {
            text = "PORTAL"
            typeface = fonts.orbitronBlack
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f * scale)
            setTextColor(gold)
            letterSpacing = 0.22f
        })
        bar.addView(brandCol, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            marginEnd = 16.dp(context)
        })

        // Section tabs (scrollable for compact portrait screens)
        val tabScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
        }
        val tabRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        sectionButtons.clear()
        PortalSection.entries.forEach { sec ->
            val btn = TextView(context).apply {
                text = sec.label
                typeface = fonts.orbitronBold
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f * scale)
                letterSpacing = 0.08f
                gravity = Gravity.CENTER
                minHeight = 48.dp(context)
                setPadding(14.dp(context), 0, 14.dp(context), 0)
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    if (section != sec) {
                        section = sec
                        playNavSound()
                        renderActiveSection(animate = true)
                    }
                }
                setOnFocusChangeListener { v, hasFocus -> styleTab(v as TextView, sec, hasFocus) }
            }
            styleTab(btn, sec, false)
            sectionButtons[sec] = btn
            tabRow.addView(btn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 48.dp(context)).apply {
                marginEnd = 6.dp(context)
            })
        }
        tabScroll.addView(tabRow)
        bar.addView(tabScroll, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        // Controller pill
        val badge = TextView(context).apply {
            val name = connectedGamepadName
            text = if (name != null) "● $name" else "○ Touch / Keys"
            typeface = fonts.monoRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            setTextColor(if (name != null) okEmerald else inkSilver)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(8.dp(context), 0, 10.dp(context), 0)
        }
        controllerBadge = badge
        bar.addView(badge, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        // Exit Portal button (48dp touch target)
        bar.addView(
            focusableGoldOutlineButton("EXIT") {
                playNavSound()
                onExitPortal()
            },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 48.dp(context))
        )
        return bar
    }

    private fun styleTab(tv: TextView, sec: PortalSection, focused: Boolean) {
        val active = section == sec
        tv.setTextColor(if (active || focused) goldSoft else inkSilver)
        tv.background = SurfaceStyle.rounded(
            context,
            fillColor = if (active) goldDim else Color.TRANSPARENT,
            strokeColor = when {
                focused -> gold
                active -> gold
                else -> Color.TRANSPARENT
            },
            strokeWidthDp = if (focused) 2f else 1f,
            radiusDp = 10f
        )
    }

    private fun buildControllerHintBar(): View {
        val bar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.rgb(9, 11, 16))
            setPadding(16.dp(context), 8.dp(context), 16.dp(context), 8.dp(context))
        }
        val hints = listOf(
            "D-PAD / STICK" to "Move",
            "A" to "Select",
            "B" to "Back",
            "X" to "Favorite",
            "L1 / R1" to "Tabs",
            "START" to "Menu"
        )
        val scroll = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        hints.forEach { (key, desc) ->
            val chip = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 0, 14.dp(context), 0)
            }
            chip.addView(TextView(context).apply {
                text = key
                typeface = fonts.monoBold
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                setTextColor(gold)
                background = SurfaceStyle.rounded(context, goldDim, gold, 1f, radiusDp = 6f)
                setPadding(6.dp(context), 2.dp(context), 6.dp(context), 2.dp(context))
            })
            chip.addView(TextView(context).apply {
                text = " $desc"
                typeface = fonts.bodyMedium
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                setTextColor(inkSilver)
            })
            row.addView(chip)
        }
        scroll.addView(row)
        bar.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        return bar
    }

    private fun renderActiveSection(animate: Boolean) {
        sectionButtons.forEach { (sec, tv) -> styleTab(tv, sec, tv.hasFocus()) }
        val host = contentHost ?: return
        host.removeAllViews()
        backCallback = null

        val view = when (section) {
            PortalSection.HOME -> buildHomeView()
            PortalSection.LIBRARY -> buildLibraryView()
            PortalSection.BACKENDS -> buildBackendsView()
            PortalSection.SETTINGS -> buildSettingsView()
        }
        host.addView(view, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        val animLevel = portalStore.loadSettings().animationLevel
        if (animate && animLevel != PortalAnimationLevel.OFF) {
            view.alpha = 0f
            view.translationY = if (animLevel == PortalAnimationLevel.FULL) 10f.dpF(context) else 4f.dpF(context)
            view.animate().alpha(1f).translationY(0f)
                .setDuration(if (animLevel == PortalAnimationLevel.FULL) 200L else 100L)
                .setInterpolator(DecelerateInterpolator())
                .start()
        }
    }

    private fun findSelectedGame(): GameEntry? {
        val games = gamesProvider()
        if (games.isEmpty()) return null
        return games.firstOrNull { it.uri == selectedGameUri } ?: games.first()
    }

    private fun buildHomeView(): View {
        val scroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            setBackgroundColor(bgDeep)
        }
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20.dp(context), 14.dp(context), 20.dp(context), 24.dp(context))
        }

        val games = gamesProvider()
        val statsMap = games.associate { it.uri to GameStatsStore.getGameStats(context, it.uri) }
        val favorites = portalStore.getFavorites()
        val collections = portalStore.getCollections()

        // Backend availability strip (live status from CrossworldsBackendManager)
        col.addView(buildBackendStatusStrip())
        col.addView(spacer(16))

        if (games.isEmpty()) {
            col.addView(buildEmptyLibraryHero())
            scroll.addView(col)
            return scroll
        }

        val featured = findSelectedGame() ?: games.first()
        selectedGameUri = featured.uri
        col.addView(buildFeaturedHero(featured, statsMap[featured.uri]?.totalPlaytimeMs ?: 0L, featured.uri in favorites))
        col.addView(spacer(22))

        val continuePlaying = games
            .filter { (statsMap[it.uri]?.totalPlaytimeMs ?: 0L) > 0L }
            .sortedByDescending { statsMap[it.uri]?.lastPlayedMs ?: 0L }
        if (continuePlaying.isNotEmpty()) {
            col.addView(portalSectionRow("CONTINUE PLAYING", continuePlaying, favorites))
            col.addView(spacer(18))
        }

        val recentPlayed = games
            .filter { (statsMap[it.uri]?.lastPlayedMs ?: 0L) > 0L }
            .sortedByDescending { statsMap[it.uri]?.lastPlayedMs ?: 0L }
        if (recentPlayed.isNotEmpty()) {
            col.addView(portalSectionRow("RECENTLY PLAYED", recentPlayed, favorites))
            col.addView(spacer(18))
        }

        val favGames = games.filter { it.uri in favorites }
        if (favGames.isNotEmpty()) {
            col.addView(portalSectionRow("FAVORITES", favGames, favorites))
            col.addView(spacer(18))
        }

        col.addView(portalSectionRow("RECENTLY ADDED", games.reversed(), favorites))
        col.addView(spacer(18))

        // Collections quick access
        col.addView(sectionHeaderWithAction("COLLECTIONS", "+ New") { promptCreateCollection() })
        if (collections.isEmpty()) {
            col.addView(TextView(context).apply {
                text = "No custom collections yet. Create one to group titles across your library."
                typeface = fonts.bodyRegular
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(inkMuted)
                setPadding(2.dp(context), 4.dp(context), 2.dp(context), 8.dp(context))
            })
        } else {
            val rowScroll = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
            val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            collections.forEach { (name, uris) ->
                val count = games.count { it.uri in uris }
                val card = focusableSurfaceCard {
                    activeCollection = name
                    filter = PortalFilter.ALL
                    section = PortalSection.LIBRARY
                    renderActiveSection(animate = true)
                }.apply {
                    setPadding(16.dp(context), 12.dp(context), 16.dp(context), 12.dp(context))
                    addView(TextView(context).apply {
                        text = name
                        typeface = fonts.bodyBold
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                        setTextColor(inkWhite)
                    })
                    addView(TextView(context).apply {
                        text = "$count game(s)"
                        typeface = fonts.monoRegular
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                        setTextColor(gold)
                    })
                }
                row.addView(card, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = 10.dp(context)
                })
            }
            rowScroll.addView(row)
            col.addView(rowScroll)
        }

        scroll.addView(col)
        return scroll
    }

    private fun buildBackendStatusStrip(): View {
        val snaps = CrossworldsBackendManager.snapshotAll(context)
        val scroll = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        snaps.forEach { snap ->
            val dotColor = when (snap.availability) {
                com.cyndyr.crossworlds.runtime.BackendAvailability.READY -> okEmerald
                com.cyndyr.crossworlds.runtime.BackendAvailability.OPTIONAL_NOT_INSTALLED -> inkMuted
                com.cyndyr.crossworlds.runtime.BackendAvailability.PACKAGE_MISSING -> warnAmber
                else -> errRed
            }
            val pill = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = SurfaceStyle.rounded(context, bgCharcoal, borderSubtle, 1f, radiusDp = 10f)
                setPadding(12.dp(context), 8.dp(context), 12.dp(context), 8.dp(context))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    section = PortalSection.BACKENDS
                    playNavSound()
                    renderActiveSection(animate = true)
                }
            }
            pill.addView(TextView(context).apply {
                text = "●"
                setTextColor(dotColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                setPadding(0, 0, 6.dp(context), 0)
            })
            pill.addView(TextView(context).apply {
                val ver = snap.version?.let { " $it" }.orEmpty()
                text = "${snap.id.shortName}$ver · ${snap.availability.label}"
                typeface = fonts.monoRegular
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                setTextColor(inkSilver)
            })
            row.addView(pill, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 48.dp(context)).apply {
                marginEnd = 8.dp(context)
            })
        }
        scroll.addView(row)
        return scroll
    }

    private fun buildEmptyLibraryHero(): View {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = SurfaceStyle.rounded(context, bgCharcoal, gold, 1f, radiusDp = 20f)
            setPadding(28.dp(context), 44.dp(context), 28.dp(context), 44.dp(context))
        }
        card.addView(TextView(context).apply {
            text = "CROSSWORLDS PORTAL"
            typeface = fonts.orbitronBlack
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            setTextColor(gold)
            letterSpacing = 0.14f
            gravity = Gravity.CENTER
        })
        card.addView(TextView(context).apply {
            text = "Your library is empty.\nExit Portal to import GameMaker or Unity titles from Main Storage/Crossworlds/Games/."
            typeface = fonts.bodyRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTextColor(inkSilver)
            gravity = Gravity.CENTER
            setLineSpacing(3f.dpF(context), 1.15f)
            setPadding(0, 12.dp(context), 0, 22.dp(context))
        })
        card.addView(focusableGoldFillButton("Return to Standard Mode") {
            playNavSound()
            onExitPortal()
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 48.dp(context)))
        return card
    }

    private fun buildFeaturedHero(game: GameEntry, playtimeMs: Long, isFav: Boolean): View {
        val profile = GameProfileStore.load(context, game.uri)
        val displayTitle = profile.customName.ifBlank { game.title }
        val validation = validationProvider(game.uri)
        val engine = profile.resolveEngine(validation?.engine?.takeIf { it != GameEngine.UNKNOWN } ?: game.engine)
        val backend = CrossworldsBackendManager.forEngine(engine)
        val backendSnap = backend.availability(context)
        val settings = portalStore.loadSettings()

        val hero = FrameLayout(context).apply {
            background = SurfaceStyle.rounded(context, bgCharcoal, gold, 1.5f, radiusDp = 18f)
            clipToOutline = true
        }
        val artworkPath = if (settings.showArtworkBackdrops) {
            iconStore.getGameHeroBanner(game.uri)?.takeIf { File(it).exists() }
                ?: iconStore.getGameGrid(game.uri)?.takeIf { File(it).exists() }
        } else null
        if (artworkPath != null) {
            val bmp = BitmapFactory.decodeFile(artworkPath)
            if (bmp != null) {
                hero.addView(ImageView(context).apply {
                    setImageBitmap(bmp)
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            }
        }
        hero.addView(View(context).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(0xF006070A.toInt(), 0xCC0E1117.toInt(), 0x8006070A.toInt())
            )
        }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(22.dp(context), 22.dp(context), 22.dp(context), 20.dp(context))
        }
        body.addView(TextView(context).apply {
            text = if (engine == GameEngine.UNITY) {
                "FEATURED · UNITY INSPECTOR"
            } else {
                "FEATURED · ${backend.id.shortName.uppercase(Locale.US)}${backendSnap.version?.let { " $it" }.orEmpty()}"
            }
            typeface = fonts.orbitronBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setTextColor(gold)
            letterSpacing = 0.14f
        })
        body.addView(TextView(context).apply {
            text = displayTitle
            typeface = fonts.orbitronBlack
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
            setTextColor(inkWhite)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, 6.dp(context), 0, 6.dp(context))
        })
        val metaText = buildString {
            append(validation?.summary ?: engine.displayName)
            if (playtimeMs > 0L) append(" · Played ${GameStatsStore.formatDuration(playtimeMs)}")
            if (engine != GameEngine.UNITY) append(" · ${backendSnap.availability.label}")
        }
        body.addView(TextView(context).apply {
            text = metaText
            typeface = fonts.bodyRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(inkSilver)
            setPadding(0, 0, 0, 16.dp(context))
        })

        val btnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val playLabel = if (engine == GameEngine.UNITY) "INSPECT" else "▶  PLAY"
        btnRow.addView(focusableGoldFillButton(playLabel) {
            playNavSound()
            onLaunchGame(game)
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 48.dp(context)).apply {
            marginEnd = 10.dp(context)
        })
        btnRow.addView(focusableGoldOutlineButton("DETAILS") {
            playNavSound()
            onOpenDetails(game)
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 48.dp(context)).apply {
            marginEnd = 10.dp(context)
        })
        btnRow.addView(focusableGoldOutlineButton(if (isFav) "★ FAV" else "☆ FAV") {
            playNavSound()
            portalStore.toggleFavorite(game.uri)
            renderActiveSection(animate = false)
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 48.dp(context)))
        body.addView(btnRow)

        hero.addView(body, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        return hero
    }

    private fun portalSectionRow(title: String, games: List<GameEntry>, favorites: Set<String>): View {
        val wrap = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        wrap.addView(sectionHeaderWithAction(title, "${games.size}") {
            section = PortalSection.LIBRARY
            renderActiveSection(animate = true)
        })
        val scroll = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        games.forEach { game ->
            row.addView(
                buildPortalArtworkCard(game, isFav = game.uri in favorites, widthDp = 196),
                LinearLayout.LayoutParams(196.dp(context), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = 12.dp(context)
                }
            )
        }
        scroll.addView(row)
        wrap.addView(scroll)
        return wrap
    }

    private fun buildLibraryView(): View {
        val settings = portalStore.loadSettings()
        val scroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            setBackgroundColor(bgDeep)
        }
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20.dp(context), 12.dp(context), 20.dp(context), 24.dp(context))
        }

        // Search input + Filter + Sort controls
        val searchBox = EditText(context).apply {
            hint = "Search library…"
            setText(searchQuery)
            setTextColor(inkWhite)
            setHintTextColor(inkMuted)
            isSingleLine = true
            background = SurfaceStyle.rounded(context, bgCharcoal, borderSubtle, 1f, radiusDp = 12f)
            setPadding(14.dp(context), 10.dp(context), 14.dp(context), 10.dp(context))
        }
        val gridContainer = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

        fun rebuildGrid() {
            gridContainer.removeAllViews()
            val allGames = gamesProvider()
            val favs = portalStore.getFavorites()
            val collections = portalStore.getCollections()
            val activeColUris = activeCollection?.let { collections[it] }
            val filtered = allGames.filter { g ->
                val profile = GameProfileStore.load(context, g.uri)
                val title = profile.customName.ifBlank { g.title }
                val valInfo = validationProvider(g.uri)
                val eng = profile.resolveEngine(valInfo?.engine?.takeIf { it != GameEngine.UNKNOWN } ?: g.engine)
                val matchesSearch = searchQuery.isBlank() || title.contains(searchQuery, ignoreCase = true)
                val matchesFilter = when (filter) {
                    PortalFilter.ALL -> true
                    PortalFilter.GAMEMAKER -> eng == GameEngine.GAMEMAKER
                    PortalFilter.UNITY -> eng == GameEngine.UNITY
                    PortalFilter.FAVORITES -> g.uri in favs
                }
                val matchesCol = activeColUris == null || g.uri in activeColUris
                matchesSearch && matchesFilter && matchesCol
            }
            val stats = filtered.associate { it.uri to GameStatsStore.getGameStats(context, it.uri) }
            val sorted = when (sort) {
                PortalSort.TITLE -> filtered.sortedBy { it.title.lowercase() }
                PortalSort.RECENT_PLAYED -> filtered.sortedByDescending { stats[it.uri]?.lastPlayedMs ?: 0L }
                PortalSort.MOST_PLAYED -> filtered.sortedByDescending { stats[it.uri]?.totalPlaytimeMs ?: 0L }
                PortalSort.ENGINE -> filtered.sortedBy { it.engine.displayName }
                PortalSort.RECENT_ADDED -> filtered.reversed()
            }

            if (sorted.isEmpty()) {
                gridContainer.addView(TextView(context).apply {
                    text = "No matching games in your library."
                    typeface = fonts.bodyRegular
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                    setTextColor(inkMuted)
                    gravity = Gravity.CENTER
                    setPadding(0, 32.dp(context), 0, 32.dp(context))
                })
                return
            }

            if (settings.defaultLayout == PortalLibraryLayout.SHELF) {
                val hScroll = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
                val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
                sorted.forEach { g ->
                    row.addView(
                        buildPortalArtworkCard(g, g.uri in favs, widthDp = 220),
                        LinearLayout.LayoutParams(220.dp(context), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                            marginEnd = 14.dp(context)
                        }
                    )
                }
                hScroll.addView(row)
                gridContainer.addView(hScroll)
            } else {
                val dm = context.resources.displayMetrics
                val widthDp = dm.widthPixels / dm.density
                val cols = if (widthDp >= 780f) 3 else 2
                sorted.chunked(cols).forEach { chunk ->
                    val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
                    chunk.forEachIndexed { idx, g ->
                        row.addView(
                            buildPortalArtworkCard(g, g.uri in favs, widthDp = 0),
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

        searchBox.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                searchQuery = s?.toString().orEmpty()
                rebuildGrid()
            }
            override fun afterTextChanged(s: Editable?) {}
        })
        col.addView(searchBox, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 48.dp(context)))
        col.addView(spacer(10))

        // Filter & sort chips
        val chipScroll = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
        val chipRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        PortalFilter.entries.forEach { f ->
            chipRow.addView(focusableFilterChip(f.label, active = filter == f && activeCollection == null) {
                activeCollection = null
                filter = f
                playNavSound()
                renderActiveSection(animate = false)
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 48.dp(context)).apply {
                marginEnd = 8.dp(context)
            })
        }
        chipRow.addView(focusableFilterChip("Sort: ${sort.label}", active = false) {
            val all = PortalSort.entries
            sort = all[(all.indexOf(sort) + 1) % all.size]
            playNavSound()
            renderActiveSection(animate = false)
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 48.dp(context)).apply {
            marginEnd = 8.dp(context)
        })
        chipRow.addView(focusableFilterChip(if (settings.defaultLayout == PortalLibraryLayout.GRID) "View: Grid" else "View: Shelf", active = false) {
            val next = if (settings.defaultLayout == PortalLibraryLayout.GRID) PortalLibraryLayout.SHELF else PortalLibraryLayout.GRID
            portalStore.saveSettings(settings.copy(defaultLayout = next))
            playNavSound()
            renderActiveSection(animate = false)
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 48.dp(context)))
        chipScroll.addView(chipRow)
        col.addView(chipScroll)
        if (activeCollection != null) {
            col.addView(TextView(context).apply {
                text = "Collection: $activeCollection (tap any filter to clear)"
                typeface = fonts.monoRegular
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTextColor(gold)
                setPadding(2.dp(context), 8.dp(context), 2.dp(context), 0)
            })
        }
        col.addView(spacer(14))
        rebuildGrid()
        col.addView(gridContainer)
        scroll.addView(col)
        return scroll
    }

    private fun buildPortalArtworkCard(game: GameEntry, isFav: Boolean, widthDp: Int): View {
        val profile = GameProfileStore.load(context, game.uri)
        val displayTitle = profile.customName.ifBlank { game.title }
        val validation = validationProvider(game.uri)
        val eng = profile.resolveEngine(validation?.engine?.takeIf { it != GameEngine.UNKNOWN } ?: game.engine)
        val backend = CrossworldsBackendManager.forEngine(eng)
        val ver = backend.reportVersion(context)

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            isFocusable = true
            background = SurfaceStyle.rounded(context, surfaceCard, borderSubtle, 1f, radiusDp = 14f)
            clipToOutline = true
            setOnFocusChangeListener { v, hasFocus ->
                if (hasFocus) {
                    selectedGameUri = game.uri
                    portalStore.saveSettings(portalStore.loadSettings().copy(lastSelectedGameUri = game.uri))
                }
                v.background = SurfaceStyle.rounded(
                    context,
                    if (hasFocus) surfaceFocus else surfaceCard,
                    if (hasFocus) gold else borderSubtle,
                    if (hasFocus) 2f else 1f,
                    radiusDp = 14f
                )
            }
            setOnClickListener {
                selectedGameUri = game.uri
                portalStore.saveSettings(portalStore.loadSettings().copy(lastSelectedGameUri = game.uri))
                playNavSound()
                onOpenDetails(game)
            }
            setOnLongClickListener {
                playNavSound()
                showGameQuickActions(game)
                true
            }
        }

        val artBox = FrameLayout(context).apply {
            setBackgroundColor(bgCharcoal)
        }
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
            val iconView = ImageView(context).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            iconStore.getGameIcon(game.uri, displayTitle).applyTo(iconView, padPx = 18.dp(context), accentColor = gold)
            artBox.addView(iconView, FrameLayout.LayoutParams(72.dp(context), 72.dp(context), Gravity.CENTER))
        }
        if (isFav) {
            artBox.addView(TextView(context).apply {
                text = "★"
                setTextColor(gold)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                setPadding(8.dp(context), 6.dp(context), 8.dp(context), 6.dp(context))
                background = SurfaceStyle.rounded(context, 0xCC06070A.toInt(), gold, 1f, radiusDp = 8f)
            }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END).apply {
                topMargin = 8.dp(context)
                marginEnd = 8.dp(context)
            })
        }
        val artHeight = if (widthDp == 0) 140.dp(context) else 128.dp(context)
        card.addView(artBox, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, artHeight))

        val info = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(12.dp(context), 10.dp(context), 12.dp(context), 12.dp(context))
        }
        info.addView(TextView(context).apply {
            text = displayTitle
            typeface = fonts.bodyBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTextColor(inkWhite)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        info.addView(TextView(context).apply {
            text = if (eng == GameEngine.UNITY) {
                "Unity · Inspector"
            } else {
                "${backend.id.shortName}${ver?.let { " · $it" }.orEmpty()}"
            }
            typeface = fonts.monoRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setTextColor(gold)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, 2.dp(context), 0, 8.dp(context))
        })
        info.addView(focusableGoldFillButton(if (eng == GameEngine.UNITY) "INSPECT" else "PLAY") {
            playNavSound()
            onLaunchGame(game)
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 48.dp(context)))
        card.addView(info)
        return card
    }

    private fun buildBackendsView(): View {
        val scroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            setBackgroundColor(bgDeep)
        }
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20.dp(context), 14.dp(context), 20.dp(context), 28.dp(context))
        }

        val caps = DeviceGraphicsCapabilities.probe(context)
        val deviceCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = SurfaceStyle.rounded(context, bgCharcoal, borderSubtle, 1f, radiusDp = 16f)
            setPadding(16.dp(context), 14.dp(context), 16.dp(context), 14.dp(context))
        }
        deviceCard.addView(TextView(context).apply {
            text = "DEVICE CAPABILITIES"
            typeface = fonts.orbitronBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(gold)
            letterSpacing = 0.12f
        })
        deviceCard.addView(TextView(context).apply {
            text = "${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})\n" +
                "ABIs: ${caps.supportedAbis.joinToString()} (ARM64: ${if (caps.isArm64) "Yes" else "No"})\n" +
                "GPU: ${caps.glesLabel} · ${caps.vulkanLabel}\n" +
                "CPU Cores: ${caps.cpuCores} · RAM: ${caps.availableRamMb} MB free / ${caps.totalRamMb} MB total"
            typeface = fonts.monoRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(inkSilver)
            setLineSpacing(2.5f.dpF(context), 1.15f)
            setPadding(0, 6.dp(context), 0, 0)
        })
        col.addView(deviceCard)
        col.addView(spacer(16))

        col.addView(TextView(context).apply {
            text = "BACKENDS (MANDATORY + OPTIONAL)"
            typeface = fonts.orbitronBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(gold)
            letterSpacing = 0.12f
            setPadding(0, 0, 0, 8.dp(context))
        })

        CrossworldsBackendManager.snapshotAll(context).forEach { snap ->
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = SurfaceStyle.rounded(context, surfaceCard, borderSubtle, 1f, radiusDp = 14f)
                setPadding(16.dp(context), 14.dp(context), 16.dp(context), 14.dp(context))
            }
            val dotColor = when (snap.availability) {
                com.cyndyr.crossworlds.runtime.BackendAvailability.READY -> okEmerald
                com.cyndyr.crossworlds.runtime.BackendAvailability.OPTIONAL_NOT_INSTALLED -> inkMuted
                else -> warnAmber
            }
            card.addView(TextView(context).apply {
                val role = if (snap.isMandatory) "MANDATORY" else "OPTIONAL"
                text = "${snap.displayName}  ·  $role"
                typeface = fonts.bodyBold
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTextColor(inkWhite)
            })
            card.addView(TextView(context).apply {
                text = "${snap.availability.label}${snap.version?.let { " · $it" }.orEmpty()} · ${snap.runtimeState.label}"
                typeface = fonts.monoRegular
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTextColor(dotColor)
                setPadding(0, 3.dp(context), 0, 4.dp(context))
            })
            card.addView(TextView(context).apply {
                text = snap.statusDetail
                typeface = fonts.bodyRegular
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(inkSilver)
            })
            if (snap.missingComponents.isNotEmpty()) {
                card.addView(TextView(context).apply {
                    text = "Missing: ${snap.missingComponents.joinToString(", ")}"
                    typeface = fonts.monoRegular
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                    setTextColor(warnAmber)
                    setPadding(0, 4.dp(context), 0, 0)
                })
            }
            col.addView(card, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = 10.dp(context)
            })
        }

        // Package Manager section
        col.addView(spacer(6))
        col.addView(sectionHeaderWithAction("PACKAGE MANAGER", "Import Manifest") {
            onImportManifestRequested()
        })
        val installed = BackendPackageManager.listInstalled(context)
        val trustedKeyStatus = if (BackendPackageManager.hasTrustedSigningKeys()) {
            "Trusted signing keys pinned"
        } else {
            "Fail-closed: no trusted publisher keys pinned yet (unsigned remote binaries blocked)"
        }
        col.addView(TextView(context).apply {
            text = "Storage: app-private noBackupFilesDir/backend_packages/\nSecurity: HTTPS · SHA-256 · ECDSA · $trustedKeyStatus"
            typeface = fonts.monoRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setTextColor(inkMuted)
            setPadding(0, 0, 0, 8.dp(context))
        })
        if (installed.isEmpty()) {
            col.addView(TextView(context).apply {
                text = "0 downloadable backend packages installed. Bundled Butterscotch native runtime remains active."
                typeface = fonts.bodyRegular
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(inkSilver)
                setPadding(0, 0, 0, 12.dp(context))
            })
        } else {
            installed.forEach { pkg ->
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    background = SurfaceStyle.rounded(context, surfaceCard, borderSubtle, 1f, radiusDp = 12f)
                    setPadding(14.dp(context), 12.dp(context), 14.dp(context), 12.dp(context))
                }
                row.addView(TextView(context).apply {
                    text = "${pkg.packageId} · v${pkg.version} (${pkg.packageType.label})"
                    typeface = fonts.bodyBold
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setTextColor(inkWhite)
                })
                row.addView(TextView(context).apply {
                    text = "License: ${pkg.licenseId} · SHA-256: ${pkg.sha256.take(12)}…"
                    typeface = fonts.monoRegular
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                    setTextColor(inkSilver)
                })
                val actRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
                if (pkg.previousVersion != null) {
                    actRow.addView(focusableGoldOutlineButton("Rollback (${pkg.previousVersion})") {
                        val res = BackendPackageManager.rollbackPackage(context, pkg.packageId)
                        Toast.makeText(context, if (res is com.cyndyr.crossworlds.runtime.PackageInstallResult.Installed) "Rolled back." else (res as com.cyndyr.crossworlds.runtime.PackageInstallResult.Rejected).reason, Toast.LENGTH_LONG).show()
                        renderActiveSection(animate = false)
                    }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 48.dp(context)).apply {
                        topMargin = 8.dp(context)
                        marginEnd = 8.dp(context)
                    })
                }
                actRow.addView(focusableGoldOutlineButton("Remove") {
                    val res = BackendPackageManager.removePackage(context, pkg.packageId)
                    Toast.makeText(context, if (res is com.cyndyr.crossworlds.runtime.PackageInstallResult.Installed) "Package removed." else (res as com.cyndyr.crossworlds.runtime.PackageInstallResult.Rejected).reason, Toast.LENGTH_LONG).show()
                    renderActiveSection(animate = false)
                }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 48.dp(context)).apply {
                    topMargin = 8.dp(context)
                })
                row.addView(actRow)
                col.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = 8.dp(context)
                })
            }
        }

        // Open-source licensing notices
        col.addView(spacer(6))
        col.addView(TextView(context).apply {
            text = "THIRD-PARTY LICENSES & NOTICES"
            typeface = fonts.orbitronBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(gold)
            letterSpacing = 0.12f
            setPadding(0, 0, 0, 6.dp(context))
        })
        BackendPackageManager.licenseNotices.forEach { notice ->
            col.addView(TextView(context).apply {
                text = "• ${notice.componentName} (${notice.licenseId}) — ${notice.redistributionNotes}"
                typeface = fonts.bodyRegular
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTextColor(inkMuted)
                setPadding(0, 0, 0, 5.dp(context))
            })
        }

        scroll.addView(col)
        return scroll
    }

    private fun buildSettingsView(): View {
        var s = portalStore.loadSettings()
        val scroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            setBackgroundColor(bgDeep)
        }
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20.dp(context), 14.dp(context), 20.dp(context), 28.dp(context))
        }
        col.addView(TextView(context).apply {
            text = "PORTAL SETTINGS"
            typeface = fonts.orbitronBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(gold)
            letterSpacing = 0.14f
            setPadding(0, 0, 0, 12.dp(context))
        })

        fun addToggle(label: String, value: String, onClick: () -> Unit) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                background = SurfaceStyle.rounded(context, surfaceCard, borderSubtle, 1f, radiusDp = 12f)
                setPadding(16.dp(context), 12.dp(context), 16.dp(context), 12.dp(context))
                setOnFocusChangeListener { v, hasFocus ->
                    v.background = SurfaceStyle.rounded(
                        context,
                        if (hasFocus) surfaceFocus else surfaceCard,
                        if (hasFocus) gold else borderSubtle,
                        if (hasFocus) 2f else 1f,
                        radiusDp = 12f
                    )
                }
                setOnClickListener {
                    playNavSound()
                    onClick()
                }
            }
            row.addView(TextView(context).apply {
                text = label
                typeface = fonts.bodyBold
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                setTextColor(inkWhite)
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(TextView(context).apply {
                text = value
                typeface = fonts.monoBold
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(gold)
            })
            col.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 52.dp(context)).apply {
                bottomMargin = 8.dp(context)
            })
        }

        addToggle("Fullscreen mode", if (s.fullscreen) "ON" else "OFF") {
            s = s.copy(fullscreen = !s.fullscreen)
            portalStore.saveSettings(s)
            onPortalSettingsChanged?.invoke()
            renderActiveSection(animate = false)
        }
        addToggle("UI scale", "${s.uiScalePercent}%") {
            val next = when (s.uiScalePercent) {
                85 -> 100
                100 -> 115
                115 -> 125
                else -> 85
            }
            s = s.copy(uiScalePercent = next)
            portalStore.saveSettings(s)
            renderActiveSection(animate = false)
        }
        addToggle("Artwork backdrops", if (s.showArtworkBackdrops) "ON" else "OFF") {
            s = s.copy(showArtworkBackdrops = !s.showArtworkBackdrops)
            portalStore.saveSettings(s)
            renderActiveSection(animate = false)
        }
        addToggle("Animation intensity", s.animationLevel.label) {
            val all = PortalAnimationLevel.entries
            s = s.copy(animationLevel = all[(all.indexOf(s.animationLevel) + 1) % all.size])
            portalStore.saveSettings(s)
            renderActiveSection(animate = false)
        }
        addToggle("Navigation sounds", if (s.navSoundsEnabled) "ON" else "OFF") {
            s = s.copy(navSoundsEnabled = !s.navSoundsEnabled)
            portalStore.saveSettings(s)
            renderActiveSection(animate = false)
        }
        addToggle("Default library layout", s.defaultLayout.label) {
            val next = if (s.defaultLayout == PortalLibraryLayout.GRID) PortalLibraryLayout.SHELF else PortalLibraryLayout.GRID
            s = s.copy(defaultLayout = next)
            portalStore.saveSettings(s)
            renderActiveSection(animate = false)
        }
        addToggle("Controller button hints", if (s.showControllerHints) "ON" else "OFF") {
            s = s.copy(showControllerHints = !s.showControllerHints)
            portalStore.saveSettings(s)
            renderActiveSection(animate = false)
        }
        addToggle("Prefer landscape in Portal", if (s.landscapePreferred) "ON" else "OFF") {
            s = s.copy(landscapePreferred = !s.landscapePreferred)
            portalStore.saveSettings(s)
            onPortalSettingsChanged?.invoke()
            renderActiveSection(animate = false)
        }

        col.addView(spacer(10))
        col.addView(focusableGoldOutlineButton("Open Standard Crossworlds Settings (Storage / Keys / Backups)") {
            playNavSound()
            onOpenStandardSettings()
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 48.dp(context)).apply {
            bottomMargin = 10.dp(context)
        })
        col.addView(focusableGoldFillButton("Exit Crossworlds Portal") {
            playNavSound()
            onExitPortal()
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 48.dp(context)))

        scroll.addView(col)
        return scroll
    }

    private fun showQuickMenu() {
        val items = arrayOf("Home", "Library", "Backends & Packages", "Portal Settings", "Standard Settings", "Exit Portal")
        AlertDialog.Builder(context)
            .setTitle("Crossworlds Portal")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> { section = PortalSection.HOME; renderActiveSection(animate = true) }
                    1 -> { section = PortalSection.LIBRARY; renderActiveSection(animate = true) }
                    2 -> { section = PortalSection.BACKENDS; renderActiveSection(animate = true) }
                    3 -> { section = PortalSection.SETTINGS; renderActiveSection(animate = true) }
                    4 -> onOpenStandardSettings()
                    5 -> onExitPortal()
                }
            }
            .show()
    }

    private fun showGameQuickActions(game: GameEntry) {
        val isFav = game.uri in portalStore.getFavorites()
        val collections = portalStore.getCollections()
        val items = mutableListOf(
            "Launch / Inspect",
            "Game Details",
            "Configure Profile (Controls / Display)",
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
                    0 -> onLaunchGame(game)
                    1 -> onOpenDetails(game)
                    2 -> onOpenProfile(game)
                    3 -> { portalStore.toggleFavorite(game.uri); renderActiveSection(animate = false) }
                    else -> {
                        val name = collections.keys.toList()[which - 4]
                        portalStore.toggleGameInCollection(name, game.uri)
                        renderActiveSection(animate = false)
                    }
                }
            }
            .show()
    }

    private fun promptCreateCollection() {
        val input = EditText(context).apply {
            hint = "Collection name (e.g. Indies, Favorites)"
            setPadding(16.dp(context), 12.dp(context), 16.dp(context), 12.dp(context))
        }
        AlertDialog.Builder(context)
            .setTitle("New Collection")
            .setView(input)
            .setPositiveButton("Create") { _, _ ->
                val ok = portalStore.createCollection(input.text?.toString().orEmpty())
                if (ok) renderActiveSection(animate = false)
                else Toast.makeText(context, "Collection name empty or already exists.", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun sectionHeaderWithAction(title: String, actionLabel: String, onAction: () -> Unit): View {
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(2.dp(context), 0, 2.dp(context), 8.dp(context))
            addView(TextView(context).apply {
                text = title
                typeface = fonts.orbitronBold
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTextColor(gold)
                letterSpacing = 0.14f
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(TextView(context).apply {
                text = actionLabel
                typeface = fonts.monoBold
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTextColor(inkSilver)
                minHeight = 48.dp(context)
                gravity = Gravity.CENTER
                setPadding(10.dp(context), 0, 4.dp(context), 0)
                isClickable = true
                isFocusable = true
                setOnClickListener { onAction() }
            })
        }
    }

    private fun focusableSurfaceCard(onClick: () -> Unit): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        isClickable = true
        isFocusable = true
        background = SurfaceStyle.rounded(context, surfaceCard, borderSubtle, 1f, radiusDp = 12f)
        setOnFocusChangeListener { v, hasFocus ->
            v.background = SurfaceStyle.rounded(
                context,
                if (hasFocus) surfaceFocus else surfaceCard,
                if (hasFocus) gold else borderSubtle,
                if (hasFocus) 2f else 1f,
                radiusDp = 12f
            )
        }
        setOnClickListener { onClick() }
    }

    private fun focusableFilterChip(label: String, active: Boolean, onClick: () -> Unit): TextView = TextView(context).apply {
        text = label
        typeface = fonts.bodyBold
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        setTextColor(if (active) bgDeep else inkSilver)
        gravity = Gravity.CENTER
        minHeight = 48.dp(context)
        setPadding(14.dp(context), 0, 14.dp(context), 0)
        isClickable = true
        isFocusable = true
        background = SurfaceStyle.rounded(
            context,
            if (active) gold else bgCharcoal,
            if (active) gold else borderSubtle,
            1f,
            radiusDp = 10f
        )
        setOnFocusChangeListener { v, hasFocus ->
            v.background = SurfaceStyle.rounded(
                context,
                if (active) gold else if (hasFocus) surfaceFocus else bgCharcoal,
                if (hasFocus || active) gold else borderSubtle,
                if (hasFocus) 2f else 1f,
                radiusDp = 10f
            )
        }
        setOnClickListener { onClick() }
    }

    private fun focusableGoldFillButton(label: String, onClick: () -> Unit): TextView = TextView(context).apply {
        text = label
        typeface = fonts.orbitronBold
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        setTextColor(bgDeep)
        letterSpacing = 0.08f
        gravity = Gravity.CENTER
        minHeight = 48.dp(context)
        setPadding(18.dp(context), 0, 18.dp(context), 0)
        isClickable = true
        isFocusable = true
        background = SurfaceStyle.rounded(context, gold, goldSoft, 1f, radiusDp = 10f)
        setOnFocusChangeListener { v, hasFocus ->
            v.background = SurfaceStyle.rounded(
                context,
                if (hasFocus) goldSoft else gold,
                inkWhite,
                if (hasFocus) 2f else 0f,
                radiusDp = 10f
            )
        }
        setOnClickListener { onClick() }
    }

    private fun focusableGoldOutlineButton(label: String, onClick: () -> Unit): TextView = TextView(context).apply {
        text = label
        typeface = fonts.orbitronBold
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
        setTextColor(goldSoft)
        letterSpacing = 0.06f
        gravity = Gravity.CENTER
        minHeight = 48.dp(context)
        setPadding(14.dp(context), 0, 14.dp(context), 0)
        isClickable = true
        isFocusable = true
        background = SurfaceStyle.rounded(context, bgCharcoal, gold, 1f, radiusDp = 10f)
        setOnFocusChangeListener { v, hasFocus ->
            v.background = SurfaceStyle.rounded(
                context,
                if (hasFocus) goldDim else bgCharcoal,
                if (hasFocus) goldSoft else gold,
                if (hasFocus) 2f else 1f,
                radiusDp = 10f
            )
        }
        setOnClickListener { onClick() }
    }

    private fun spacer(heightDp: Int): View = View(context).apply {
        layoutParams = LinearLayout.LayoutParams(1, heightDp.dp(context))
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
