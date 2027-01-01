package com.cyndyr.crossworlds.ui

import android.app.Dialog
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.cyndyr.crossworlds.R
import com.cyndyr.crossworlds.data.GameEngine
import com.cyndyr.crossworlds.data.GameProfileStore
import com.cyndyr.crossworlds.data.GameStatsStore
import com.cyndyr.crossworlds.data.GameValidationInfo
import com.cyndyr.crossworlds.data.ValidationStatus
import java.io.File

import com.cyndyr.crossworlds.pcruntime.DeviceCompatibilityStatus
import com.cyndyr.crossworlds.pcruntime.GameCompatibilityStatus
import com.cyndyr.crossworlds.pcruntime.UnityPcRuntimeBridge

/**
 * Clean inspection & launch sheet for any imported GameMaker or Unity PC game.
 * Displays real inspected metadata and honest runtime availability status.
 */
internal class GameDetailDialog(
    private val context: Context,
    private val fonts: CwFonts,
    private val game: GameEntry,
    private val iconSpec: IconSpec,
    private val heroBannerPath: String?,
    private val gridCoverPath: String? = null,
    private val validation: GameValidationInfo?,
    private val accentColor: Int,
    private val chapterOptions: List<DeltaruneChapterOption>? = null,
    private val onLaunchChapter: ((Int) -> String?)? = null,
    private val onSelectChapterFolder: ((Int) -> Unit)? = null,
    private val onClearChapterFolder: ((Int) -> Unit)? = null,
    private val steamAppId: Long? = null,
    private val onLaunchSteam: (() -> String?)? = null,
    private val onOpenInSteam: (() -> String?)? = null,
    private val onLaunch: () -> String?,
    private val onOpenProfile: () -> Unit = {},
    private val onOpenPcRuntime: (() -> Unit)? = null,
    private val onManageSaves: () -> Unit = {},
    private val onOpenAchievements: () -> Unit = {},
    private val onRescan: () -> Unit,
    private val onEditIcon: () -> Unit,
    private val onFetchArtwork: () -> Unit,
    private val onRemove: () -> Unit
) {
    fun show() {
        val dlg = Dialog(context).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        }

        val surface = ContextCompat.getColor(context, R.color.cw_surface)
        val surfaceRaised = ContextCompat.getColor(context, R.color.cw_surface_raised)
        val bg = ContextCompat.getColor(context, R.color.cw_bg)
        val border = ContextCompat.getColor(context, R.color.cw_border)
        val pressed = ContextCompat.getColor(context, R.color.cw_surface_pressed)
        val ink = ContextCompat.getColor(context, R.color.cw_ink)
        val inkSecondary = ContextCompat.getColor(context, R.color.cw_ink_secondary)
        val inkMuted = ContextCompat.getColor(context, R.color.cw_ink_muted)
        val emerald = ContextCompat.getColor(context, R.color.cw_emerald)

        val profile = GameProfileStore.load(context, game.uri)
        val stats = GameStatsStore.getGameStats(context, game.uri)
        val resolvedEngine = profile.resolveEngine(
            validation?.engine?.takeIf { it != GameEngine.UNKNOWN } ?: game.engine
        )
        val isVerified = validation?.status?.isVerified == true
        val displayTitle = profile.customName.ifBlank { game.title }

        val outer = FrameLayout(context).apply {
            setPadding(16.dp(context), 24.dp(context), 16.dp(context), 24.dp(context))
        }

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = SurfaceStyle.rounded(context, surface, border, 1f, radiusDp = 18f)
            clipToOutline = true
        }

        // Optional hero banner header
        val headerFrame = FrameLayout(context)
        val headerPath = heroBannerPath?.takeIf { File(it).exists() }
            ?: gridCoverPath?.takeIf { File(it).exists() }
        val heroBitmap = headerPath?.let { SurfaceStyle.decodeSampledBitmap(it, maxDimPx = 960) }
        if (heroBitmap != null) {
            headerFrame.addView(
                BackdropImageView(context).apply {
                    setImageBitmap(heroBitmap)
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    alpha = 0.55f
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                },
                FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
            )
            headerFrame.addView(
                View(context).apply {
                    background = GradientDrawable(
                        GradientDrawable.Orientation.TOP_BOTTOM,
                        intArrayOf(0x8811111A.toInt(), surface)
                    )
                },
                FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
            )
        }

        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(18.dp(context), if (heroBitmap != null) 28.dp(context) else 18.dp(context), 18.dp(context), 14.dp(context))
        }
        val iconTile = FrameLayout(context).apply {
            background = SurfaceStyle.rounded(context, surfaceRaised, accentColor, 1.2f, radiusDp = 12f)
            clipToOutline = true
            val img = ImageView(context).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            iconSpec.applyTo(img, padPx = 11.dp(context), accentColor = accentColor)
            addView(img, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }
        headerRow.addView(iconTile, LinearLayout.LayoutParams(56.dp(context), 56.dp(context)))

        val titleCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(14.dp(context), 0, 0, 0)
        }
        titleCol.addView(TextView(context).apply {
            text = displayTitle
            typeface = fonts.bodyBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            setTextColor(ink)
            maxLines = 2
        })
        val subText = buildList {
            add(
                when (resolvedEngine) {
                    GameEngine.GAMEMAKER -> context.getString(R.string.engine_gamemaker)
                    GameEngine.UNITY -> context.getString(R.string.engine_unity)
                    GameEngine.LIBRETRO -> context.getString(R.string.engine_libretro)
                    GameEngine.UNKNOWN -> context.getString(R.string.engine_unknown)
                }
            )
            validation?.developer?.let { add(it) }
        }.joinToString(" · ")
        titleCol.addView(TextView(context).apply {
            text = subText
            typeface = fonts.bodyMedium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(if (isVerified) emerald else accentColor)
            setPadding(0, 2.dp(context), 0, 0)
        })
        headerRow.addView(titleCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        headerFrame.addView(headerRow, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        card.addView(headerFrame)

        // Body content
        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(18.dp(context), 4.dp(context), 18.dp(context), 16.dp(context))
        }

        // Metadata box
        val metaBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = SurfaceStyle.rounded(context, bg, border, 1f, radiusDp = 12f)
            setPadding(14.dp(context), 10.dp(context), 14.dp(context), 10.dp(context))
        }

        val statusLabel = when (validation?.status) {
            ValidationStatus.VALID_GAMEMAKER,
            ValidationStatus.VALID_UNITY,
            ValidationStatus.VALID_LIBRETRO ->
                context.getString(R.string.detail_status_ready)
            ValidationStatus.MISSING_DATA_FILE -> context.getString(R.string.detail_status_missing)
            ValidationStatus.INVALID_CONTAINER -> context.getString(R.string.detail_status_invalid)
            ValidationStatus.UNREADABLE, null -> context.getString(R.string.detail_status_unreadable)
        }
        addMetaRow(metaBox, context.getString(R.string.detail_label_status), statusLabel, inkMuted, if (isVerified) emerald else ink)
        validation?.dataFileName?.let {
            addMetaRow(metaBox, context.getString(R.string.detail_label_data), it, inkMuted, inkSecondary)
        }
        if (resolvedEngine == GameEngine.GAMEMAKER) {
            validation?.bytecodeVersion?.let {
                addMetaRow(metaBox, context.getString(R.string.detail_label_version), "Bytecode v$it", inkMuted, inkSecondary)
            }
            validation?.windowSize?.let {
                addMetaRow(metaBox, context.getString(R.string.detail_label_display), it, inkMuted, inkSecondary)
            }
            val extras = buildList {
                if (validation?.hasCode == true) add("CODE")
                if (validation?.hasTextures == true) add("TXTR")
                if ((validation?.audioGroupCount ?: 0) > 0) add("${validation?.audioGroupCount} audio grp")
            }
        } else if (resolvedEngine == GameEngine.UNITY) {
            validation?.engineVersion?.let {
                addMetaRow(metaBox, "Unity", it, inkMuted, inkSecondary)
            }
            validation?.scriptingBackend?.let {
                addMetaRow(metaBox, "Scripting", it, inkMuted, inkSecondary)
            }
            validation?.architecture?.let {
                addMetaRow(metaBox, "Arch", it, inkMuted, inkSecondary)
            }
            if (validation?.hasStreamingAssets == true) {
                addMetaRow(metaBox, "Assets", "StreamingAssets present", inkMuted, inkSecondary)
            }
            val pcAssess = UnityPcRuntimeBridge.assess(
                context = context,
                gameUri = game.uri,
                gameTitle = displayTitle,
                validation = validation,
                steamAppId = steamAppId
            )
            val pcColor = when {
                pcAssess.gameCompatibility.status == GameCompatibilityStatus.VERIFIED -> emerald
                pcAssess.gameCompatibility.status == GameCompatibilityStatus.UNSUPPORTED ||
                    !pcAssess.runtimeStatus.assessment.allowsRuntimeOperations ->
                    ContextCompat.getColor(context, R.color.cw_danger)
                else -> ContextCompat.getColor(context, R.color.cw_amber)
            }
            addMetaRow(
                metaBox,
                "PC Runtime",
                "${pcAssess.profile.cpuTranslator.label} + ${pcAssess.profile.graphicsTranslator.label} · ${pcAssess.gameCompatibility.summary}",
                inkMuted,
                pcColor
            )
        }
        validation?.let { info ->
            addMetaRow(metaBox, "Confidence", info.confidence.label, inkMuted, if (info.confidence.name == "HIGH") emerald else accentColor)
            if (info.missingDependencies.isNotEmpty()) {
                addMetaRow(
                    metaBox,
                    "Missing",
                    info.missingDependencies.joinToString("; "),
                    inkMuted,
                    ContextCompat.getColor(context, R.color.cw_amber)
                )
            }
            info.recommendedConfig?.let {
                addMetaRow(metaBox, "Recommended", it, inkMuted, inkSecondary)
            }
        }
        if (profile.engineOverrideKey != "auto") {
            addMetaRow(metaBox, "Override", resolvedEngine.displayName, inkMuted, accentColor)
        }
        if (resolvedEngine == GameEngine.LIBRETRO) {
            if (profile.platformName.isNotBlank()) {
                addMetaRow(metaBox, "Platform", profile.platformName, inkMuted, inkSecondary)
            }
            addMetaRow(
                metaBox,
                "Libretro Core",
                profile.libretroCoreId.ifBlank { "Auto-match by extension / global default" },
                inkMuted,
                inkSecondary
            )
        }
        if (profile.isFavorite) {
            addMetaRow(metaBox, "Favorite", "Pinned ★", inkMuted, accentColor)
        }
        if (!profile.showOnHomeScreen || !profile.showOnAppScreen) {
            val visibilityLabel = buildList {
                if (profile.showOnHomeScreen) add("Home")
                if (profile.showOnAppScreen) add("Portal App Screen")
            }.ifEmpty { listOf("Hidden from launch grids") }.joinToString(" · ")
            addMetaRow(metaBox, "Visibility", visibilityLabel, inkMuted, inkSecondary)
        }
        if (profile.description.isNotBlank()) {
            addMetaRow(metaBox, "Notes", profile.description, inkMuted, inkSecondary)
        }
        if (profile.compatibilityNotes.isNotBlank()) {
            addMetaRow(metaBox, "Compat", profile.compatibilityNotes, inkMuted, inkSecondary)
        }
        if (stats.launchCount > 0) {
            addMetaRow(metaBox, "Playtime", "${GameStatsStore.formatDuration(stats.totalPlaytimeMs)} (${stats.launchCount} launches)", inkMuted, inkSecondary)
            addMetaRow(metaBox, "Last played", GameStatsStore.formatTimestamp(stats.lastPlayedMs), inkMuted, inkSecondary)
        } else {
            addMetaRow(metaBox, "Playtime", "No recorded sessions yet", inkMuted, inkMuted)
        }
        if (steamAppId != null && steamAppId > 0L) {
            addMetaRow(metaBox, "Steam AppID", steamAppId.toString(), inkMuted, accentColor)
        }
        body.addView(metaBox)

        // Launch status message (shown honestly when user presses Launch)
        val launchNotice = TextView(context).apply {
            typeface = fonts.bodyRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(inkSecondary)
            setLineSpacing(2f.dpF(context), 1.15f)
            background = SurfaceStyle.rounded(context, surfaceRaised, border, 1f, radiusDp = 10f)
            setPadding(12.dp(context), 10.dp(context), 12.dp(context), 10.dp(context))
            visibility = View.GONE
        }
        body.addView(
            launchNotice,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = 10.dp(context)
            }
        )

        // Primary Launch button
        body.addView(
            TextView(context).apply {
                text = "▶  ${context.getString(R.string.detail_btn_launch)}"
                typeface = fonts.bodyBold
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTextColor(CrossworldsComponents.contrastTextOn(accentColor))
                gravity = Gravity.CENTER
                minHeight = 48.dp(context)
                isClickable = true
                isFocusable = true
                background = SurfaceStyle.ripple(context, accentColor, ink, Color.TRANSPARENT, radiusDp = 12f)
                setOnClickListener {
                    val message = onLaunch()
                    if (message != null) {
                        launchNotice.text = message
                        launchNotice.visibility = View.VISIBLE
                    } else {
                        dlg.dismiss()
                    }
                }
            },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 48.dp(context)).apply {
                topMargin = 12.dp(context)
            }
        )

        if (resolvedEngine == GameEngine.UNITY && onOpenPcRuntime != null) {
            body.addView(
                secondaryBtn(
                    context.getString(R.string.detail_btn_pc_runtime),
                    surfaceRaised,
                    pressed,
                    accentColor,
                    accentColor
                ) {
                    dlg.dismiss()
                    onOpenPcRuntime.invoke()
                },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 48.dp(context)).apply {
                    topMargin = 8.dp(context)
                }
            )
        }

        if (steamAppId != null && steamAppId > 0L && (onLaunchSteam != null || onOpenInSteam != null)) {
            val steamRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, 8.dp(context), 0, 0)
            }
            if (onLaunchSteam != null) {
                steamRow.addView(
                    secondaryBtn("Launch via Steam", surfaceRaised, pressed, border, accentColor) {
                        val msg = onLaunchSteam.invoke()
                        if (msg != null) {
                            launchNotice.text = msg
                            launchNotice.visibility = View.VISIBLE
                        } else {
                            dlg.dismiss()
                        }
                    },
                    LinearLayout.LayoutParams(0, 48.dp(context), 1f)
                )
            }
            if (onOpenInSteam != null) {
                steamRow.addView(
                    secondaryBtn("Open in Steam", surfaceRaised, pressed, border, inkSecondary) {
                        val msg = onOpenInSteam.invoke()
                        if (msg != null) {
                            launchNotice.text = msg
                            launchNotice.visibility = View.VISIBLE
                        } else {
                            dlg.dismiss()
                        }
                    },
                    LinearLayout.LayoutParams(0, 48.dp(context), 1f).apply {
                        if (onLaunchSteam != null) marginStart = 8.dp(context)
                    }
                )
            }
            body.addView(steamRow)
        }

        if (!chapterOptions.isNullOrEmpty() && onLaunchChapter != null) {
            body.addView(
                CrossworldsComponents.buildChapterDropdown(
                    context = context,
                    fonts = fonts,
                    chapters = chapterOptions,
                    accentColor = accentColor,
                    pressedColor = pressed,
                    onLaunchChapter = { chNum ->
                        val msg = onLaunchChapter.invoke(chNum)
                        if (msg != null) {
                            launchNotice.text = msg
                            launchNotice.visibility = View.VISIBLE
                        } else {
                            dlg.dismiss()
                        }
                    },
                    onSelectChapterFolder = onSelectChapterFolder?.let { cb ->
                        { chNum ->
                            dlg.dismiss()
                            cb(chNum)
                        }
                    },
                    onClearChapterFolder = onClearChapterFolder?.let { cb ->
                        { chNum ->
                            dlg.dismiss()
                            cb(chNum)
                        }
                    }
                ),
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = 8.dp(context)
                }
            )
        }

        // Secondary action row: Saves / Re-scan / Edit icon / Artwork
        val utilRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 8.dp(context), 0, 0)
        }
        utilRow.addView(secondaryBtn("Saves", surfaceRaised, pressed, border, accentColor) {
            dlg.dismiss()
            onManageSaves()
        }, LinearLayout.LayoutParams(0, 48.dp(context), 1f))
        utilRow.addView(secondaryBtn(context.getString(R.string.detail_btn_rescan), surfaceRaised, pressed, border, accentColor) {
            dlg.dismiss()
            onRescan()
        }, LinearLayout.LayoutParams(0, 48.dp(context), 1f).apply { marginStart = 6.dp(context) })
        utilRow.addView(secondaryBtn(context.getString(R.string.detail_btn_icon), surfaceRaised, pressed, border, accentColor) {
            dlg.dismiss()
            onEditIcon()
        }, LinearLayout.LayoutParams(0, 48.dp(context), 1f).apply { marginStart = 6.dp(context) })
        utilRow.addView(secondaryBtn(context.getString(R.string.detail_btn_art), surfaceRaised, pressed, border, accentColor) {
            dlg.dismiss()
            onFetchArtwork()
        }, LinearLayout.LayoutParams(0, 48.dp(context), 1f).apply { marginStart = 6.dp(context) })
        body.addView(utilRow)

        // Profile & Achievements action row
        val profileAchRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 8.dp(context), 0, 0)
        }
        profileAchRow.addView(
            secondaryBtn("Game Profile", surfaceRaised, pressed, accentColor, accentColor) {
                dlg.dismiss()
                onOpenProfile()
            },
            LinearLayout.LayoutParams(0, 48.dp(context), 1f)
        )
        profileAchRow.addView(
            secondaryBtn("Achievements", surfaceRaised, pressed, accentColor, accentColor) {
                dlg.dismiss()
                onOpenAchievements()
            },
            LinearLayout.LayoutParams(0, 48.dp(context), 1f).apply {
                marginStart = 8.dp(context)
            }
        )
        body.addView(profileAchRow)

        // Bottom row: Remove / Close
        val footerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 8.dp(context), 0, 0)
        }
        footerRow.addView(textBtn(context.getString(R.string.detail_btn_remove), Color.rgb(248, 113, 113), pressed) {
            dlg.dismiss()
            onRemove()
        })
        footerRow.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
        footerRow.addView(textBtn(context.getString(R.string.detail_btn_close), inkSecondary, pressed) {
            dlg.dismiss()
        })
        body.addView(footerRow)

        card.addView(ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            addView(body)
        })

        outer.addView(
            card,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER)
        )
        dlg.setContentView(outer)
        dlg.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        dlg.show()
    }

    private fun addMetaRow(parent: LinearLayout, label: String, value: String, labelColor: Int, valueColor: Int) {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 3.dp(context), 0, 3.dp(context))
        }
        row.addView(
            TextView(context).apply {
                text = label
                typeface = fonts.bodyRegular
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(labelColor)
            },
            LinearLayout.LayoutParams(92.dp(context), LinearLayout.LayoutParams.WRAP_CONTENT)
        )
        row.addView(
            TextView(context).apply {
                text = value
                typeface = fonts.bodyMedium
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(valueColor)
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        parent.addView(row)
    }

    private fun secondaryBtn(label: String, fill: Int, ripple: Int, border: Int, ink: Int, onClick: () -> Unit): TextView =
        TextView(context).apply {
            text = label
            typeface = fonts.bodyMedium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(ink)
            gravity = Gravity.CENTER
            minHeight = 48.dp(context)
            isClickable = true
            isFocusable = true
            background = SurfaceStyle.ripple(context, fill, ripple, border, radiusDp = 10f)
            setOnClickListener { onClick() }
        }

    private fun textBtn(label: String, color: Int, ripple: Int, onClick: () -> Unit): TextView =
        TextView(context).apply {
            text = label
            typeface = fonts.bodyMedium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTextColor(color)
            gravity = Gravity.CENTER
            minHeight = 48.dp(context)
            setPadding(14.dp(context), 0, 14.dp(context), 0)
            isClickable = true
            isFocusable = true
            background = SurfaceStyle.ripple(context, Color.TRANSPARENT, ripple, Color.TRANSPARENT, radiusDp = 10f)
            setOnClickListener { onClick() }
        }
}
