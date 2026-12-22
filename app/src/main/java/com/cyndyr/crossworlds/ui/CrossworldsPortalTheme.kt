package com.cyndyr.crossworlds.ui

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.cyndyr.crossworlds.data.GameEngine
import com.cyndyr.crossworlds.data.GameProfile
import com.cyndyr.crossworlds.data.GameValidationInfo
import com.cyndyr.crossworlds.data.ProfileRuntimeMode
import com.cyndyr.crossworlds.data.ValidationStatus
import com.cyndyr.crossworlds.runtime.ButterscotchRuntimeStatus

internal enum class PortalSection(val label: String, val iconGlyph: String) {
    HOME("Home", "⌂"),
    LIBRARY("Library", "◫"),
    COLLECTIONS("Collections", "◈"),
    BACKENDS("Backends", "⚙"),
    PERFORMANCE("System", "◎"),
    SETTINGS("Settings", "☰")
}

internal enum class PortalFilter(val label: String) {
    ALL("All"),
    GAMEMAKER("GameMaker"),
    UNITY("Unity"),
    FAVORITES("Favorites")
}

internal enum class PortalSort(val label: String) {
    RECENT_PLAYED("Recent"),
    TITLE("A → Z"),
    MOST_PLAYED("Most Played"),
    ENGINE("Engine"),
    RECENT_ADDED("Newest")
}

internal enum class GameLaunchActionKind {
    PLAY,
    INSPECT_UNITY,
    INSPECT_ONLY,
    NEEDS_VERIFICATION,
    BACKEND_UNAVAILABLE
}

/**
 * Unified Crossworlds Portal aesthetic tokens and reusable focus-driven console primitives.
 * Combines deep obsidian/charcoal surfaces, silver structural accents, and restrained celestial gold.
 */
internal object PortalPalette {
    val bgDeep = Color.rgb(6, 7, 10)
    val bgCharcoal = Color.rgb(14, 17, 23)
    val surfaceCard = Color.rgb(20, 24, 34)
    val surfaceTranslucent = Color.argb(216, 15, 19, 28)
    val surfaceOverlay = Color.argb(238, 11, 14, 21)
    val surfaceFocus = Color.rgb(31, 36, 50)
    val borderSubtle = Color.rgb(44, 52, 69)
    val silverAccent = Color.rgb(168, 179, 199)
    val silverDim = Color.rgb(30, 36, 48)
    val gold = Color.rgb(230, 184, 77)
    val goldSoft = Color.rgb(245, 213, 124)
    val goldDim = Color.rgb(44, 36, 17)
    val inkWhite = Color.rgb(244, 246, 250)
    val inkSilver = Color.rgb(184, 193, 210)
    val inkMuted = Color.rgb(120, 130, 150)
    val okEmerald = Color.rgb(52, 211, 153)
    val warnAmber = Color.rgb(234, 179, 8)
    val errRed = Color.rgb(248, 113, 113)
}

internal object PortalUi {

    fun resolveLaunchAction(
        context: Context,
        game: GameEntry,
        validation: GameValidationInfo?,
        profile: GameProfile,
        hasDeltaruneChapters: Boolean
    ): GameLaunchActionKind {
        val detectedEngine = validation?.engine?.takeIf { it != GameEngine.UNKNOWN } ?: game.engine
        val engine = profile.resolveEngine(detectedEngine)
        if (engine == GameEngine.UNITY) return GameLaunchActionKind.INSPECT_UNITY
        if (profile.runtimeMode == ProfileRuntimeMode.INSPECTOR_ONLY) return GameLaunchActionKind.INSPECT_ONLY
        val canVerify = validation?.status == ValidationStatus.VALID_GAMEMAKER ||
            hasDeltaruneChapters ||
            profile.engineOverrideKey == "gamemaker"
        if (!canVerify) return GameLaunchActionKind.NEEDS_VERIFICATION
        val nativePackaged = ButterscotchRuntimeStatus.snapshot(context, attemptLoad = false).libraryInstalled
        return if (nativePackaged) GameLaunchActionKind.PLAY else GameLaunchActionKind.BACKEND_UNAVAILABLE
    }

    fun applyFocusScale(view: View, hasFocus: Boolean, animLevel: PortalAnimationLevel) {
        view.elevation = if (hasFocus) 10f.dpF(view.context) else 0f
        when (animLevel) {
            PortalAnimationLevel.FULL -> {
                view.animate()
                    .scaleX(if (hasFocus) 1.028f else 1f)
                    .scaleY(if (hasFocus) 1.028f else 1f)
                    .setDuration(140L)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
            }
            PortalAnimationLevel.REDUCED -> {
                view.animate()
                    .scaleX(if (hasFocus) 1.012f else 1f)
                    .scaleY(if (hasFocus) 1.012f else 1f)
                    .setDuration(75L)
                    .start()
            }
            PortalAnimationLevel.OFF -> {
                view.animate().cancel()
                view.scaleX = 1f
                view.scaleY = 1f
            }
        }
    }

    /**
     * PS5-inspired layered atmospheric backdrop with optional subtle ambient glow drift.
     * Returns any running ObjectAnimator so callers can cancel cleanly on teardown.
     */
    fun createAtmosphericBackdrop(
        context: Context,
        settings: PortalSettings
    ): Pair<FrameLayout, ObjectAnimator?> {
        val frame = FrameLayout(context).apply {
            setBackgroundColor(PortalPalette.bgDeep)
        }
        if (!settings.backgroundEffectsEnabled) {
            return frame to null
        }

        // Upper-right subtle celestial-gold atmospheric aura
        val goldAura = View(context).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TR_BL,
                intArrayOf(
                    Color.argb(40, 230, 184, 77),
                    Color.argb(14, 168, 179, 199),
                    Color.TRANSPARENT
                )
            )
            alpha = 0.78f
        }
        frame.addView(
            goldAura,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        )

        // Bottom-left silver-charcoal ambient depth gradient
        frame.addView(
            View(context).apply {
                background = GradientDrawable(
                    GradientDrawable.Orientation.BL_TR,
                    intArrayOf(
                        Color.argb(54, 30, 38, 56),
                        Color.argb(12, 20, 24, 34),
                        Color.TRANSPARENT
                    )
                )
            },
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        )

        val animator = if (settings.animationLevel == PortalAnimationLevel.FULL) {
            ObjectAnimator.ofFloat(goldAura, View.ALPHA, 0.52f, 0.92f).apply {
                duration = 4600L
                repeatMode = ValueAnimator.REVERSE
                repeatCount = ValueAnimator.INFINITE
                interpolator = AccelerateDecelerateInterpolator()
                start()
            }
        } else {
            null
        }
        return frame to animator
    }

    fun sectionHeader(
        context: Context,
        fonts: CwFonts,
        title: String,
        subtitle: String? = null,
        actionLabel: String? = null,
        animLevel: PortalAnimationLevel = PortalAnimationLevel.FULL,
        onAction: (() -> Unit)? = null
    ): View {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(2.dp(context), 0, 2.dp(context), 10.dp(context))
        }
        val titleCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        titleCol.addView(TextView(context).apply {
            text = title
            typeface = fonts.orbitronBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(PortalPalette.inkWhite)
            letterSpacing = 0.14f
        })
        if (!subtitle.isNullOrBlank()) {
            titleCol.addView(TextView(context).apply {
                text = subtitle
                typeface = fonts.bodyRegular
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTextColor(PortalPalette.inkMuted)
                setPadding(0, 2.dp(context), 0, 0)
            })
        }
        row.addView(titleCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        if (!actionLabel.isNullOrBlank() && onAction != null) {
            row.addView(silverPillButton(context, fonts, actionLabel, animLevel, onAction))
        }
        return row
    }

    fun goldPrimaryButton(
        context: Context,
        fonts: CwFonts,
        label: String,
        animLevel: PortalAnimationLevel,
        onClick: () -> Unit
    ): TextView = TextView(context).apply {
        text = label
        typeface = fonts.orbitronBold
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        setTextColor(PortalPalette.bgDeep)
        letterSpacing = 0.08f
        gravity = Gravity.CENTER
        minHeight = 48.dp(context)
        minWidth = 48.dp(context)
        setPadding(20.dp(context), 0, 20.dp(context), 0)
        isClickable = true
        isFocusable = true
        background = SurfaceStyle.rounded(context, PortalPalette.gold, PortalPalette.goldSoft, 1f, radiusDp = 12f)
        setOnFocusChangeListener { v, hasFocus ->
            v.background = SurfaceStyle.rounded(
                context,
                if (hasFocus) PortalPalette.goldSoft else PortalPalette.gold,
                PortalPalette.inkWhite,
                if (hasFocus) 2f else 0f,
                radiusDp = 12f
            )
            applyFocusScale(v, hasFocus, animLevel)
        }
        setOnClickListener { onClick() }
    }

    fun silverPillButton(
        context: Context,
        fonts: CwFonts,
        label: String,
        animLevel: PortalAnimationLevel,
        onClick: () -> Unit
    ): TextView = TextView(context).apply {
        text = label
        typeface = fonts.bodyBold
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        setTextColor(PortalPalette.inkWhite)
        gravity = Gravity.CENTER
        minHeight = 48.dp(context)
        minWidth = 48.dp(context)
        setPadding(16.dp(context), 0, 16.dp(context), 0)
        isClickable = true
        isFocusable = true
        background = SurfaceStyle.rounded(context, PortalPalette.surfaceCard, PortalPalette.borderSubtle, 1f, radiusDp = 12f)
        setOnFocusChangeListener { v, hasFocus ->
            v.background = SurfaceStyle.rounded(
                context,
                if (hasFocus) PortalPalette.surfaceFocus else PortalPalette.surfaceCard,
                if (hasFocus) PortalPalette.gold else PortalPalette.borderSubtle,
                if (hasFocus) 2f else 1f,
                radiusDp = 12f
            )
            applyFocusScale(v, hasFocus, animLevel)
        }
        setOnClickListener { onClick() }
    }

    fun goldOutlineButton(
        context: Context,
        fonts: CwFonts,
        label: String,
        animLevel: PortalAnimationLevel,
        onClick: () -> Unit
    ): TextView = TextView(context).apply {
        text = label
        typeface = fonts.orbitronBold
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        setTextColor(PortalPalette.goldSoft)
        letterSpacing = 0.06f
        gravity = Gravity.CENTER
        minHeight = 48.dp(context)
        minWidth = 48.dp(context)
        setPadding(16.dp(context), 0, 16.dp(context), 0)
        isClickable = true
        isFocusable = true
        background = SurfaceStyle.rounded(context, PortalPalette.bgCharcoal, PortalPalette.gold, 1f, radiusDp = 12f)
        setOnFocusChangeListener { v, hasFocus ->
            v.background = SurfaceStyle.rounded(
                context,
                if (hasFocus) PortalPalette.goldDim else PortalPalette.bgCharcoal,
                if (hasFocus) PortalPalette.goldSoft else PortalPalette.gold,
                if (hasFocus) 2f else 1f,
                radiusDp = 12f
            )
            applyFocusScale(v, hasFocus, animLevel)
        }
        setOnClickListener { onClick() }
    }

    fun focusableChip(
        context: Context,
        fonts: CwFonts,
        label: String,
        active: Boolean,
        animLevel: PortalAnimationLevel,
        onClick: () -> Unit
    ): TextView = TextView(context).apply {
        text = label
        typeface = fonts.bodyBold
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        setTextColor(if (active) PortalPalette.bgDeep else PortalPalette.inkSilver)
        gravity = Gravity.CENTER
        minHeight = 48.dp(context)
        minWidth = 48.dp(context)
        setPadding(14.dp(context), 0, 14.dp(context), 0)
        isClickable = true
        isFocusable = true
        background = SurfaceStyle.rounded(
            context,
            if (active) PortalPalette.gold else PortalPalette.bgCharcoal,
            if (active) PortalPalette.goldSoft else PortalPalette.borderSubtle,
            1f,
            radiusDp = 10f
        )
        setOnFocusChangeListener { v, hasFocus ->
            v.background = SurfaceStyle.rounded(
                context,
                if (active) PortalPalette.gold else if (hasFocus) PortalPalette.surfaceFocus else PortalPalette.bgCharcoal,
                if (hasFocus) PortalPalette.goldSoft else if (active) PortalPalette.gold else PortalPalette.borderSubtle,
                if (hasFocus) 2f else 1f,
                radiusDp = 10f
            )
            applyFocusScale(v, hasFocus, animLevel)
        }
        setOnClickListener { onClick() }
    }

    fun focusableCard(
        context: Context,
        animLevel: PortalAnimationLevel,
        radiusDp: Float = 14f,
        onFocusChanged: ((Boolean) -> Unit)? = null,
        onClick: () -> Unit
    ): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        isClickable = true
        isFocusable = true
        background = SurfaceStyle.rounded(context, PortalPalette.surfaceCard, PortalPalette.borderSubtle, 1f, radiusDp = radiusDp)
        setOnFocusChangeListener { v, hasFocus ->
            v.background = SurfaceStyle.rounded(
                context,
                if (hasFocus) PortalPalette.surfaceFocus else PortalPalette.surfaceCard,
                if (hasFocus) PortalPalette.gold else PortalPalette.borderSubtle,
                if (hasFocus) 2f else 1f,
                radiusDp = radiusDp
            )
            applyFocusScale(v, hasFocus, animLevel)
            onFocusChanged?.invoke(hasFocus)
        }
        setOnClickListener { onClick() }
    }

    fun capabilityMeter(
        context: Context,
        fonts: CwFonts,
        label: String,
        valueText: String,
        fraction: Float,
        accentColor: Int = PortalPalette.gold
    ): View {
        val wrap = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 6.dp(context), 0, 6.dp(context))
        }
        val topRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        topRow.addView(TextView(context).apply {
            text = label
            typeface = fonts.bodyMedium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(PortalPalette.inkSilver)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        topRow.addView(TextView(context).apply {
            text = valueText
            typeface = fonts.monoBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(PortalPalette.inkWhite)
        })
        wrap.addView(topRow)

        val track = FrameLayout(context).apply {
            background = SurfaceStyle.rounded(context, PortalPalette.bgDeep, PortalPalette.borderSubtle, 1f, radiusDp = 4f)
        }
        val clamped = fraction.coerceIn(0f, 1f)
        val fillRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        if (clamped > 0f) {
            fillRow.addView(
                View(context).apply {
                    background = SurfaceStyle.rounded(context, accentColor, Color.TRANSPARENT, 0f, radiusDp = 4f)
                },
                LinearLayout.LayoutParams(0, 6.dp(context), clamped)
            )
        }
        if (clamped < 1f) {
            fillRow.addView(View(context), LinearLayout.LayoutParams(0, 6.dp(context), 1f - clamped))
        }
        track.addView(fillRow, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, 6.dp(context)))
        wrap.addView(track, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 6.dp(context)).apply {
            topMargin = 5.dp(context)
        })
        return wrap
    }

    fun spacer(context: Context, heightDp: Int): View = View(context).apply {
        layoutParams = LinearLayout.LayoutParams(1, heightDp.dp(context))
    }
}
