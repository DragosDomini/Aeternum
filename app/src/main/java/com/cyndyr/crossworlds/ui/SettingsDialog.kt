package com.cyndyr.crossworlds.ui

import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.FrameLayout
import android.widget.ImageView
import android.transition.AutoTransition
import android.transition.TransitionManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.cyndyr.crossworlds.R
import com.cyndyr.crossworlds.data.AchievementsStore
import com.cyndyr.crossworlds.data.CrossworldsStorage
import com.cyndyr.crossworlds.data.CrossworldsStorageStatus
import com.cyndyr.crossworlds.data.ExternalAchievementsService
import com.cyndyr.crossworlds.data.GameStatsStore
import com.cyndyr.crossworlds.data.IntegrationStatus
import com.cyndyr.crossworlds.data.SaveManager
import com.cyndyr.crossworlds.data.SteamAchievementsService
import com.cyndyr.crossworlds.data.StorageAccessState
import com.cyndyr.crossworlds.pcruntime.DeviceCompatibilityStatus
import com.cyndyr.crossworlds.pcruntime.PcRuntimeDiagnosticsDialog
import com.cyndyr.crossworlds.pcruntime.PcRuntimeManager
import com.cyndyr.crossworlds.runtime.ButterscotchRuntimeStatus
import com.cyndyr.crossworlds.runtime.CheatsStore
import com.cyndyr.crossworlds.runtime.ControllerStore
import com.cyndyr.crossworlds.runtime.EngineRegistry
import com.cyndyr.crossworlds.runtime.GameRuntimeStaging
import com.cyndyr.crossworlds.runtime.WidescreenMode

private class MaxHeightScrollView(
    context: Context,
    private val maxHeightPx: Int
) : ScrollView(context) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val cappedSpec = MeasureSpec.makeMeasureSpec(maxHeightPx, MeasureSpec.AT_MOST)
        super.onMeasure(widthMeasureSpec, cappedSpec)
    }
}

/**
 * Clean checkerboard view so users can clearly see alpha transparency in RGBA swatches.
 */
private class CheckerSwatchView(context: Context) : View(context) {
    private val lightPaint = Paint().apply { color = 0xFF3A3F4B.toInt() }
    private val darkPaint = Paint().apply { color = 0xFF1E222B.toInt() }
    private val overlayPaint = Paint()
    private var cell = 6f.dpF(context)

    var swatchColor: Int = Color.TRANSPARENT
        set(value) {
            field = value
            invalidate()
        }

    override fun onDraw(canvas: Canvas) {
        var y = 0f
        var row = 0
        while (y < height) {
            var x = 0f
            var col = 0
            while (x < width) {
                canvas.drawRect(
                    x,
                    y,
                    x + cell,
                    y + cell,
                    if ((row + col) % 2 == 0) lightPaint else darkPaint
                )
                x += cell
                col++
            }
            y += cell
            row++
        }
        overlayPaint.color = swatchColor
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), overlayPaint)
    }
}

/**
 * Settings dialog with neat collapsible dropdown sections allowing users to customize:
 * - App background (RGBA solid color OR static image / animated GIF with overlay dim)
 * - Accent text color ("WORLDS" wordmark & menu highlights) using RGBA sliders or presets
 * - Quick shortcut to manage their personal SteamGridDB API key
 */
internal class SettingsDialog(
    private val context: Context,
    private val fonts: CwFonts,
    initialSettings: AppearanceSettings,
    private val hasApiKey: Boolean,
    private val gameCount: Int,
    private val onPickBackgroundMedia: () -> Unit,
    private val onManageApiKey: () -> Unit,
    private val onExportBackup: (draftSettings: AppearanceSettings) -> Unit,
    private val onRestoreBackup: () -> Unit,
    private val onExportAllSaves: () -> Unit = {},
    private val initialStorageStatus: CrossworldsStorageStatus? = null,
    private val onAuthorizeStorage: () -> Unit = {},
    private val onRecheckStorage: () -> Unit = {},
    private val onOpenLibretro: () -> Unit = {},
    private val onSave: (AppearanceSettings) -> Unit,
    private val onReset: () -> Unit,
    private val onDismissUnapplied: (draftMediaPath: String?) -> Unit
) {
    private var dialog: Dialog? = null
    private var draft: AppearanceSettings = initialSettings
    private var savedOrReset = false

    private lateinit var scrollContent: LinearLayout
    private lateinit var bgModeColorBtn: TextView
    private lateinit var bgModeMediaBtn: TextView
    private lateinit var bgColorPanel: LinearLayout
    private lateinit var bgMediaPanel: LinearLayout
    private lateinit var mediaPreviewImage: ImageView
    private lateinit var mediaPreviewScrim: View
    private lateinit var mediaStatusLabel: TextView
    private lateinit var accentPreviewText: TextView
    private var saveActionBtn: TextView? = null
    private var exportBackupBtn: TextView? = null
    private var pickMediaBtn: TextView? = null
    private val accentFillButtons = mutableListOf<TextView>()
    private val accentOutlineButtons = mutableListOf<TextView>()
    private val themedSeekBars = mutableListOf<SeekBar>()
    private val dropdownChevrons = mutableListOf<ImageView>()
    private val accentRefreshers = mutableListOf<() -> Unit>()
    private lateinit var bgRgbaControls: RgbaControls
    private lateinit var accentRgbaControls: RgbaControls
    private lateinit var dimValueLabel: TextView

    private lateinit var bgSummaryLabel: TextView
    private lateinit var bgSwatchDot: View
    private lateinit var accentSummaryLabel: TextView
    private lateinit var accentSwatchDot: View
    private lateinit var bgSectionController: DropdownSection
    private lateinit var accentSectionController: DropdownSection
    private lateinit var apiSectionController: DropdownSection
    private val topLevelSections = mutableListOf<DropdownSection>()
    private val runtimeNestedSections = mutableListOf<DropdownSection>()
    private var storagePanelRefresher: ((CrossworldsStorageStatus) -> Unit)? = null

    private class DropdownSection(
        val card: LinearLayout,
        val body: LinearLayout,
        val divider: View,
        val chevron: ImageView,
        var expanded: Boolean,
        val group: MutableList<DropdownSection>
    )

    fun show() {
        val dlg = Dialog(context).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setOnDismissListener {
                if (!savedOrReset) {
                    onDismissUnapplied(draft.bgMediaPath)
                }
            }
        }
        dialog = dlg

        val surface = ContextCompat.getColor(context, R.color.cw_surface)
        val surfaceRaised = ContextCompat.getColor(context, R.color.cw_surface_raised)
        val bg = ContextCompat.getColor(context, R.color.cw_bg)
        val border = ContextCompat.getColor(context, R.color.cw_border)
        val pressed = ContextCompat.getColor(context, R.color.cw_surface_pressed)
        val ink = ContextCompat.getColor(context, R.color.cw_ink)
        val inkSecondary = ContextCompat.getColor(context, R.color.cw_ink_secondary)
        val inkMuted = ContextCompat.getColor(context, R.color.cw_ink_muted)

        val outer = FrameLayout(context).apply {
            setPadding(16.dp(context), 24.dp(context), 16.dp(context), 24.dp(context))
        }

        val maxScrollHeight = (context.resources.displayMetrics.heightPixels * 0.66f).toInt()
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = SurfaceStyle.rounded(context, surface, border, 1f, radiusDp = 18f)
            setPadding(18.dp(context), 18.dp(context), 18.dp(context), 14.dp(context))
        }

        card.addView(TextView(context).apply {
            text = context.getString(R.string.settings_title)
            typeface = fonts.bodyBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setTextColor(ink)
        })
        card.addView(TextView(context).apply {
            text = context.getString(R.string.settings_subtitle)
            typeface = fonts.bodyRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(inkSecondary)
            setPadding(0, 2.dp(context), 0, 14.dp(context))
        })

        scrollContent = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, 4.dp(context))
        }

        // --- Dropdown 1: Background ---
        bgSummaryLabel = TextView(context).apply {
            typeface = fonts.monoRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(inkSecondary)
            setPadding(0, 2.dp(context), 0, 0)
        }
        bgSwatchDot = createSwatchDot(draft.bgColor, border)
        val bgBody = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(12.dp(context), 10.dp(context), 12.dp(context), 12.dp(context))
        }

        val modeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, 10.dp(context))
        }
        bgModeColorBtn = modeTabButton(context.getString(R.string.settings_bg_color)) {
            draft = draft.copy(bgMode = BackgroundMode.COLOR)
            updateBackgroundModeUi()
            updateHeaderSummaries()
        }
        bgModeMediaBtn = modeTabButton(context.getString(R.string.settings_bg_media)) {
            draft = draft.copy(bgMode = BackgroundMode.MEDIA)
            updateBackgroundModeUi()
            updateHeaderSummaries()
        }
        modeRow.addView(bgModeColorBtn, LinearLayout.LayoutParams(0, 48.dp(context), 1f))
        modeRow.addView(
            bgModeMediaBtn,
            LinearLayout.LayoutParams(0, 48.dp(context), 1f).apply { marginStart = 8.dp(context) }
        )
        bgBody.addView(modeRow)

        // Background color panel (RGBA)
        bgColorPanel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        bgRgbaControls = buildRgbaControls(
            initialColor = draft.bgColor,
            presets = listOf(
                Color.argb(255, 14, 16, 21),
                Color.argb(255, 22, 26, 36),
                Color.argb(255, 10, 20, 32),
                Color.argb(255, 26, 16, 36),
                Color.argb(255, 12, 24, 22)
            )
        ) { newColor ->
            draft = draft.copy(bgColor = newColor)
            updateHeaderSummaries()
        }
        bgColorPanel.addView(bgRgbaControls.root)
        bgBody.addView(bgColorPanel)

        // Background media panel (Image / GIF)
        bgMediaPanel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }

        val mediaPreviewBox = FrameLayout(context).apply {
            background = SurfaceStyle.rounded(context, surfaceRaised, border, 1f, radiusDp = 10f)
            clipToOutline = true
        }
        mediaPreviewImage = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        mediaPreviewScrim = View(context)
        mediaStatusLabel = TextView(context).apply {
            typeface = fonts.bodyMedium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(inkSecondary)
            gravity = Gravity.CENTER
            setPadding(10.dp(context), 0, 10.dp(context), 0)
        }
        mediaPreviewBox.addView(mediaPreviewImage, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        mediaPreviewBox.addView(mediaPreviewScrim, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        mediaPreviewBox.addView(mediaStatusLabel, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        bgMediaPanel.addView(
            mediaPreviewBox,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 110.dp(context))
        )

        val mediaBtnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 10.dp(context), 0, 4.dp(context))
        }
        val pickBtn = TextView(context).apply {
            text = context.getString(R.string.settings_pick_media)
            typeface = fonts.bodyBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(CrossworldsComponents.contrastTextOn(draft.accentColor))
            gravity = Gravity.CENTER
            minHeight = 48.dp(context)
            setPadding(14.dp(context), 0, 14.dp(context), 0)
            isClickable = true
            isFocusable = true
            background = SurfaceStyle.ripple(context, draft.accentColor, pressed, Color.TRANSPARENT, radiusDp = 10f)
            setOnClickListener { onPickBackgroundMedia() }
        }
        pickMediaBtn = pickBtn
        accentFillButtons.add(pickBtn)
        mediaBtnRow.addView(pickBtn, LinearLayout.LayoutParams(0, 48.dp(context), 1f))
        val clearMediaBtn = TextView(context).apply {
            text = context.getString(R.string.settings_clear_media)
            typeface = fonts.bodyMedium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(draft.accentColor)
            gravity = Gravity.CENTER
            minHeight = 48.dp(context)
            setPadding(12.dp(context), 0, 12.dp(context), 0)
            isClickable = true
            isFocusable = true
            background = SurfaceStyle.ripple(context, surfaceRaised, pressed, border, radiusDp = 10f)
            setOnClickListener {
                draft = draft.copy(bgMediaPath = null, bgMediaIsGif = false)
                updateMediaPreview()
                updateHeaderSummaries()
            }
        }
        accentOutlineButtons.add(clearMediaBtn)
        mediaBtnRow.addView(
            clearMediaBtn,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 48.dp(context)).apply {
                marginStart = 8.dp(context)
            }
        )
        bgMediaPanel.addView(mediaBtnRow)

        val dimHeader = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(2.dp(context), 6.dp(context), 2.dp(context), 0)
        }
        dimHeader.addView(
            TextView(context).apply {
                text = context.getString(R.string.settings_dim_label)
                typeface = fonts.bodyRegular
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(inkSecondary)
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        dimValueLabel = TextView(context).apply {
            text = "${(draft.bgDimAlpha * 100) / 230}%"
            typeface = fonts.bodyMedium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(inkMuted)
        }
        dimHeader.addView(dimValueLabel)
        bgMediaPanel.addView(dimHeader)

        val dimSeekBar = SeekBar(context).apply {
            max = 230
            progress = draft.bgDimAlpha
            progressTintList = ColorStateList.valueOf(draft.accentColor)
            thumbTintList = ColorStateList.valueOf(draft.accentColor)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    draft = draft.copy(bgDimAlpha = progress)
                    dimValueLabel.text = "${(progress * 100) / 230}%"
                    mediaPreviewScrim.setBackgroundColor(Color.argb(progress, 14, 16, 21))
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        themedSeekBars.add(dimSeekBar)
        bgMediaPanel.addView(dimSeekBar)
        bgBody.addView(bgMediaPanel)

        bgSectionController = createDropdownSection(
            title = context.getString(R.string.settings_section_background),
            summaryView = bgSummaryLabel,
            trailingSwatch = bgSwatchDot,
            bodyContent = bgBody,
            bgColor = bg,
            borderColor = border,
            rippleColor = pressed,
            inkColor = ink,
            chevronColor = inkSecondary,
            initiallyExpanded = false
        )
        scrollContent.addView(
            bgSectionController.card,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        )

        // --- Dropdown 2: Accent text color ---
        accentSummaryLabel = TextView(context).apply {
            typeface = fonts.monoRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(inkSecondary)
            setPadding(0, 2.dp(context), 0, 0)
        }
        accentSwatchDot = createSwatchDot(draft.accentColor, border)
        val accentBody = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(12.dp(context), 10.dp(context), 12.dp(context), 12.dp(context))
        }
        accentBody.addView(TextView(context).apply {
            text = context.getString(R.string.settings_accent_help)
            typeface = fonts.bodyRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(inkSecondary)
            setPadding(0, 0, 0, 6.dp(context))
        })

        accentPreviewText = AutoFitWordmarkTextView(context, maxSp = 18f, minSp = 10f).apply {
            typeface = fonts.orbitronBold
            letterSpacing = 0.06f
            gravity = Gravity.CENTER
            maxLines = 1
            includeFontPadding = true
            setPadding(4.dp(context), 2.dp(context), 4.dp(context), 10.dp(context))
        }
        accentBody.addView(accentPreviewText, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        accentRgbaControls = buildRgbaControls(
            initialColor = draft.accentColor,
            presets = listOf(
                Color.argb(255, 167, 139, 250), // Violet
                Color.argb(255, 242, 244, 248), // Ice
                Color.argb(255, 34, 211, 238),  // Cyan
                Color.argb(255, 52, 211, 153),  // Emerald
                Color.argb(255, 245, 158, 11),  // Amber
                Color.argb(255, 251, 113, 133)  // Rose
            )
        ) { newColor ->
            draft = draft.copy(accentColor = newColor)
            updateAccentPreview()
            updateHeaderSummaries()
        }
        accentBody.addView(accentRgbaControls.root)

        // Theme presets (sets matching background + accent)
        accentBody.addView(TextView(context).apply {
            text = "Theme presets"
            typeface = fonts.bodyMedium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(inkSecondary)
            setPadding(2.dp(context), 12.dp(context), 2.dp(context), 6.dp(context))
        })
        val themePresetRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        ThemePresets.all.forEachIndexed { idx, preset ->
            val chip = TextView(context).apply {
                text = preset.label
                typeface = fonts.bodyMedium
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTextColor(preset.accentColor)
                gravity = Gravity.CENTER
                minHeight = 48.dp(context)
                isClickable = true
                isFocusable = true
                background = SurfaceStyle.ripple(context, preset.bgColor, pressed, preset.accentColor, radiusDp = 10f)
                setOnClickListener {
                    draft = draft.copy(
                        bgMode = BackgroundMode.COLOR,
                        bgColor = preset.bgColor,
                        accentColor = preset.accentColor
                    )
                    bgRgbaControls.setColor(preset.bgColor)
                    accentRgbaControls.setColor(preset.accentColor)
                    updateBackgroundModeUi()
                    updateAccentPreview()
                    updateHeaderSummaries()
                }
            }
            themePresetRow.addView(
                chip,
                LinearLayout.LayoutParams(0, 48.dp(context), 1f).apply {
                    if (idx > 0) marginStart = 4.dp(context)
                }
            )
        }
        accentBody.addView(themePresetRow)

        // Artwork size & interface density selectors
        val layoutRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 10.dp(context), 0, 0)
        }
        val artworkSizeBtn = TextView(context).apply {
            typeface = fonts.bodyMedium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(draft.accentColor)
            gravity = Gravity.CENTER
            minHeight = 48.dp(context)
            isClickable = true
            isFocusable = true
            background = SurfaceStyle.ripple(context, surfaceRaised, pressed, border, radiusDp = 10f)
        }
        fun refreshArtworkBtn() {
            artworkSizeBtn.text = "Artwork: ${draft.artworkSize.label}"
        }
        refreshArtworkBtn()
        artworkSizeBtn.setOnClickListener {
            val all = ArtworkSize.entries
            val next = all[(all.indexOf(draft.artworkSize) + 1) % all.size]
            draft = draft.copy(artworkSize = next)
            refreshArtworkBtn()
        }
        accentOutlineButtons.add(artworkSizeBtn)
        layoutRow.addView(artworkSizeBtn, LinearLayout.LayoutParams(0, 48.dp(context), 1f))

        val densityBtn = TextView(context).apply {
            typeface = fonts.bodyMedium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(draft.accentColor)
            gravity = Gravity.CENTER
            minHeight = 48.dp(context)
            isClickable = true
            isFocusable = true
            background = SurfaceStyle.ripple(context, surfaceRaised, pressed, border, radiusDp = 10f)
        }
        fun refreshDensityBtn() {
            densityBtn.text = "Density: ${draft.density.label}"
        }
        refreshDensityBtn()
        densityBtn.setOnClickListener {
            val all = InterfaceDensity.entries
            val next = all[(all.indexOf(draft.density) + 1) % all.size]
            draft = draft.copy(density = next)
            refreshDensityBtn()
        }
        accentOutlineButtons.add(densityBtn)
        layoutRow.addView(
            densityBtn,
            LinearLayout.LayoutParams(0, 48.dp(context), 1f).apply { marginStart = 8.dp(context) }
        )
        accentBody.addView(layoutRow)

        // Section visibility toggles
        val showAddBtn = TextView(context).apply {
            typeface = fonts.bodyMedium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            gravity = Gravity.CENTER
            minHeight = 48.dp(context)
            isClickable = true
            isFocusable = true
        }
        fun refreshShowAdd() {
            showAddBtn.text = if (draft.showAddGameSection) "Show \"Add a game\" section: ON" else "Show \"Add a game\" section: OFF"
            styleToggle(showAddBtn, draft.showAddGameSection)
        }
        refreshShowAdd()
        accentRefreshers.add(::refreshShowAdd)
        showAddBtn.setOnClickListener {
            draft = draft.copy(showAddGameSection = !draft.showAddGameSection)
            refreshShowAdd()
        }
        accentBody.addView(
            showAddBtn,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 48.dp(context)).apply {
                topMargin = 8.dp(context)
            }
        )

        val showPlaytimeBtn = TextView(context).apply {
            typeface = fonts.bodyMedium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            gravity = Gravity.CENTER
            minHeight = 48.dp(context)
            isClickable = true
            isFocusable = true
        }
        fun refreshShowPlaytime() {
            showPlaytimeBtn.text = if (draft.showPlaytimeOnCards) "Show playtime on cards: ON" else "Show playtime on cards: OFF"
            styleToggle(showPlaytimeBtn, draft.showPlaytimeOnCards)
        }
        refreshShowPlaytime()
        accentRefreshers.add(::refreshShowPlaytime)
        showPlaytimeBtn.setOnClickListener {
            draft = draft.copy(showPlaytimeOnCards = !draft.showPlaytimeOnCards)
            refreshShowPlaytime()
        }
        accentBody.addView(
            showPlaytimeBtn,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 48.dp(context)).apply {
                topMargin = 8.dp(context)
            }
        )

        accentSectionController = createDropdownSection(
            title = context.getString(R.string.settings_section_accent),
            summaryView = accentSummaryLabel,
            trailingSwatch = accentSwatchDot,
            bodyContent = accentBody,
            bgColor = bg,
            borderColor = border,
            rippleColor = pressed,
            inkColor = ink,
            chevronColor = inkSecondary,
            initiallyExpanded = false
        )
        scrollContent.addView(
            accentSectionController.card,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = 10.dp(context)
            }
        )

        // --- Dropdown 2b: App Icon (Discord-style switchable launcher icon) ---
        var activeAppIcon = AppIconManager.getActiveOption(context)
        val appIconSummary = TextView(context).apply {
            text = activeAppIcon.label
            typeface = fonts.bodyRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(inkSecondary)
            setPadding(0, 2.dp(context), 0, 0)
        }
        val appIconTrailingPreview = FrameLayout(context).apply {
            clipToOutline = true
            background = SurfaceStyle.rounded(context, surfaceRaised, border, 1f, radiusDp = 7f)
        }
        fun renderIconPreviewLayers(host: FrameLayout, option: AppIconManager.AppIconOption) {
            host.removeAllViews()
            host.addView(ImageView(context).apply {
                setImageResource(option.previewBgRes)
                scaleType = ImageView.ScaleType.CENTER_CROP
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            host.addView(ImageView(context).apply {
                setImageResource(option.previewFgRes)
                scaleType = if (option.isFullBleedImage) ImageView.ScaleType.CENTER_CROP else ImageView.ScaleType.FIT_CENTER
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }
        renderIconPreviewLayers(appIconTrailingPreview, activeAppIcon)

        val appIconBody = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(12.dp(context), 10.dp(context), 12.dp(context), 12.dp(context))
        }
        appIconBody.addView(TextView(context).apply {
            text = context.getString(R.string.settings_app_icon_help)
            typeface = fonts.bodyRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(inkSecondary)
            setPadding(0, 0, 0, 10.dp(context))
        })

        val tileHosts = mutableListOf<Pair<AppIconManager.AppIconOption, LinearLayout>>()
        val tileLabels = mutableListOf<Pair<AppIconManager.AppIconOption, TextView>>()
        fun refreshAppIconTiles() {
            appIconSummary.text = activeAppIcon.label
            renderIconPreviewLayers(appIconTrailingPreview, activeAppIcon)
            tileHosts.forEach { (opt, tile) ->
                val isSelected = opt.id == activeAppIcon.id
                tile.background = SurfaceStyle.ripple(
                    context,
                    if (isSelected) surfaceRaised else bg,
                    pressed,
                    if (isSelected) opt.accentHex else border,
                    radiusDp = 12f
                )
            }
            tileLabels.forEach { (opt, lbl) ->
                val isSelected = opt.id == activeAppIcon.id
                lbl.text = if (isSelected) "✓ ${opt.label}" else opt.label
                lbl.setTextColor(if (isSelected) opt.accentHex else inkSecondary)
            }
        }

        AppIconManager.options.chunked(3).forEachIndexed { rowIdx, rowOptions ->
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            rowOptions.forEachIndexed { colIdx, option ->
                val iconBox = FrameLayout(context).apply {
                    clipToOutline = true
                    background = SurfaceStyle.rounded(context, surfaceRaised, border, 1f, radiusDp = 14f)
                }
                renderIconPreviewLayers(iconBox, option)

                val labelView = TextView(context).apply {
                    typeface = fonts.bodyMedium
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    gravity = Gravity.CENTER
                    maxLines = 1
                    setPadding(2.dp(context), 6.dp(context), 2.dp(context), 0)
                }
                val tile = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    isClickable = true
                    isFocusable = true
                    minimumHeight = 48.dp(context)
                    setPadding(6.dp(context), 8.dp(context), 6.dp(context), 8.dp(context))
                    contentDescription = "${option.label} app icon"
                    addView(iconBox, LinearLayout.LayoutParams(48.dp(context), 48.dp(context)))
                    addView(labelView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
                    setOnClickListener {
                        if (option.id == activeAppIcon.id) return@setOnClickListener
                        if (AppIconManager.applyOption(context, option)) {
                            activeAppIcon = option
                            refreshAppIconTiles()
                            Toast.makeText(
                                context,
                                context.getString(R.string.toast_app_icon_changed, option.label),
                                Toast.LENGTH_SHORT
                            ).show()
                        } else {
                            Toast.makeText(
                                context,
                                context.getString(R.string.toast_app_icon_failed),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }
                tileHosts.add(option to tile)
                tileLabels.add(option to labelView)
                row.addView(
                    tile,
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (colIdx > 0) marginStart = 6.dp(context)
                    }
                )
            }
            appIconBody.addView(
                row,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    if (rowIdx > 0) topMargin = 6.dp(context)
                }
            )
        }
        refreshAppIconTiles()

        val appIconSectionController = createDropdownSection(
            title = context.getString(R.string.settings_section_app_icon),
            summaryView = appIconSummary,
            trailingSwatch = appIconTrailingPreview,
            bodyContent = appIconBody,
            bgColor = bg,
            borderColor = border,
            rippleColor = pressed,
            inkColor = ink,
            chevronColor = inkSecondary,
            initiallyExpanded = false
        )
        scrollContent.addView(
            appIconSectionController.card,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = 10.dp(context)
            }
        )

        // --- Dropdown 3: SteamGridDB & GitHub Repository Check ---
        val ghStore = ApiKeyStore(context)
        val apiSummary = TextView(context).apply {
            typeface = fonts.bodyRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(0, 2.dp(context), 0, 0)
        }
        val apiCheckStates = linkedMapOf<String, Pair<String, Int>>()
        fun refreshDefaultApiSummary() {
            val sgdbText = apiCheckStates["SGDB"]?.first ?: if (hasApiKey) "SGDB key" else "SGDB no key"
            val ghText = apiCheckStates["GitHub"]?.first ?: "GH repo"
            val extra = listOfNotNull(apiCheckStates["Steam"]?.first, apiCheckStates["Ext"]?.first)
            val allParts = buildList {
                add(sgdbText)
                add(ghText)
                addAll(extra)
            }
            apiSummary.text = allParts.joinToString(" · ")
            val anyErr = apiCheckStates.values.any { it.second == R.color.cw_danger }
            val anyOk = apiCheckStates.values.any { it.second == R.color.cw_emerald } || hasApiKey
            val colRes = when {
                anyErr -> R.color.cw_danger
                anyOk -> R.color.cw_emerald
                else -> R.color.cw_ink_secondary
            }
            apiSummary.setTextColor(ContextCompat.getColor(context, colRes))
        }
        fun updateApiSummaryEntry(key: String, label: String, colorRes: Int) {
            apiCheckStates[key] = label to colorRes
            refreshDefaultApiSummary()
        }
        refreshDefaultApiSummary()
        val apiBody = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(12.dp(context), 10.dp(context), 12.dp(context), 12.dp(context))
        }
        val apiTopRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        apiTopRow.addView(
            TextView(context).apply {
                text = context.getString(
                    if (hasApiKey) R.string.settings_api_saved else R.string.settings_api_missing
                )
                typeface = fonts.bodyMedium
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTextColor(
                    ContextCompat.getColor(
                        context,
                        if (hasApiKey) R.color.cw_emerald else R.color.cw_ink_secondary
                    )
                )
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        val manageApiBtn = TextView(context).apply {
            text = context.getString(R.string.settings_api_manage)
            typeface = fonts.bodyMedium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(draft.accentColor)
            gravity = Gravity.CENTER
            minHeight = 48.dp(context)
            setPadding(14.dp(context), 0, 14.dp(context), 0)
            isClickable = true
            isFocusable = true
            background = SurfaceStyle.ripple(context, surfaceRaised, pressed, border, radiusDp = 10f)
            setOnClickListener {
                savedOrReset = true
                dlg.dismiss()
                onManageApiKey()
            }
        }
        accentOutlineButtons.add(manageApiBtn)
        apiTopRow.addView(manageApiBtn)
        apiBody.addView(apiTopRow)

        val apiCheckStatus = TextView(context).apply {
            text = if (hasApiKey) "Ready to verify key & connectivity." else "Add an API key first, then run a live check."
            typeface = fonts.monoRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(inkMuted)
            background = SurfaceStyle.rounded(context, surface, border, 1f, radiusDp = 8f)
            setPadding(10.dp(context), 8.dp(context), 10.dp(context), 8.dp(context))
        }
        val checkApiBtn = TextView(context).apply {
            text = "Test SteamGridDB API"
            typeface = fonts.bodyBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(CrossworldsComponents.contrastTextOn(draft.accentColor))
            gravity = Gravity.CENTER
            minHeight = 48.dp(context)
            isClickable = true
            isFocusable = true
            background = SurfaceStyle.ripple(context, draft.accentColor, pressed, Color.TRANSPARENT, radiusDp = 10f)
        }
        checkApiBtn.setOnClickListener {
            val savedKey = ApiKeyStore(context).getSteamGridDbKey()
            if (savedKey.isBlank()) {
                apiCheckStatus.text = "Not configured · Add your SteamGridDB key under Manage."
                apiCheckStatus.setTextColor(ContextCompat.getColor(context, R.color.cw_amber))
                updateApiSummaryEntry("SGDB", "SGDB unset", R.color.cw_amber)
                return@setOnClickListener
            }
            checkApiBtn.isEnabled = false
            checkApiBtn.text = "Checking SteamGridDB…"
            apiCheckStatus.text = "Contacting www.steamgriddb.com/api/v2…"
            apiCheckStatus.setTextColor(inkSecondary)
            val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
            Thread {
                val startMs = System.currentTimeMillis()
                val res = SteamGridDbClient.searchGames(savedKey, "Undertale")
                val elapsedMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
                mainHandler.post {
                    if (dialog?.isShowing != true) return@post
                    checkApiBtn.isEnabled = true
                    checkApiBtn.text = "Test SteamGridDB API"
                    when (res) {
                        is SgdbResult.Success -> {
                            val count = res.data.size
                            apiCheckStatus.text = "${IntegrationStatus.CONNECTED.label} · HTTP 200 (${elapsedMs} ms) · Key accepted · $count matches"
                            apiCheckStatus.setTextColor(ContextCompat.getColor(context, R.color.cw_emerald))
                            updateApiSummaryEntry("SGDB", "SGDB OK", R.color.cw_emerald)
                        }
                        is SgdbResult.MissingApiKey -> {
                            apiCheckStatus.text = "${IntegrationStatus.NOT_CONFIGURED.label} · Add a SteamGridDB API key."
                            apiCheckStatus.setTextColor(ContextCompat.getColor(context, R.color.cw_amber))
                            updateApiSummaryEntry("SGDB", "SGDB unset", R.color.cw_amber)
                        }
                        is SgdbResult.HttpError -> {
                            val status = if (res.code == 401 || res.code == 403) {
                                IntegrationStatus.AUTH_FAILED
                            } else {
                                IntegrationStatus.UNAVAILABLE
                            }
                            val hint = when (res.code) {
                                401 -> "Invalid or revoked API key"
                                403 -> "Access forbidden (check key permissions)"
                                429 -> "Rate limit reached — retry shortly"
                                in 500..599 -> "SteamGridDB server issue"
                                else -> "Unexpected HTTP response"
                            }
                            apiCheckStatus.text = "${status.label} · HTTP ${res.code} (${elapsedMs} ms) · $hint"
                            apiCheckStatus.setTextColor(ContextCompat.getColor(context, R.color.cw_danger))
                            updateApiSummaryEntry("SGDB", "SGDB ${res.code}", R.color.cw_danger)
                        }
                        is SgdbResult.NetworkError -> {
                            apiCheckStatus.text = "${IntegrationStatus.UNAVAILABLE.label} (${elapsedMs} ms) · ${res.message}"
                            apiCheckStatus.setTextColor(ContextCompat.getColor(context, R.color.cw_danger))
                            updateApiSummaryEntry("SGDB", "SGDB err", R.color.cw_danger)
                        }
                    }
                }
            }.start()
        }
        accentFillButtons.add(checkApiBtn)
        apiBody.addView(
            checkApiBtn,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 48.dp(context)).apply {
                topMargin = 10.dp(context)
            }
        )
        apiBody.addView(
            apiCheckStatus,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = 8.dp(context)
            }
        )

        // Divider + GitHub Repository Check (public, read-only)
        apiBody.addView(
            View(context).apply { setBackgroundColor(border) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1.dp(context)).apply {
                topMargin = 14.dp(context)
                bottomMargin = 12.dp(context)
            }
        )
        apiBody.addView(
            TextView(context).apply {
                text = "GitHub Repository Check (DragosDomini/Aeternum)"
                typeface = fonts.bodyBold
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTextColor(ink)
            }
        )
        apiBody.addView(
            TextView(context).apply {
                text = "Read-only reachability check for the public Aeternum repository on GitHub (no token required)."
                typeface = fonts.bodyRegular
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTextColor(inkSecondary)
                setPadding(0, 2.dp(context), 0, 2.dp(context))
            }
        )

        val ghCheckStatus = TextView(context).apply {
            text = "Ready to check DragosDomini/Aeternum on api.github.com."
            typeface = fonts.monoRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(inkMuted)
            background = SurfaceStyle.rounded(context, surface, border, 1f, radiusDp = 8f)
            setPadding(10.dp(context), 8.dp(context), 10.dp(context), 8.dp(context))
        }
        val checkGhBtn = TextView(context).apply {
            text = "Check Aeternum Repository"
            typeface = fonts.bodyBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(CrossworldsComponents.contrastTextOn(draft.accentColor))
            gravity = Gravity.CENTER
            minHeight = 48.dp(context)
            isClickable = true
            isFocusable = true
            background = SurfaceStyle.ripple(context, draft.accentColor, pressed, Color.TRANSPARENT, radiusDp = 10f)
        }
        accentFillButtons.add(checkGhBtn)

        checkGhBtn.setOnClickListener {
            checkGhBtn.isEnabled = false
            checkGhBtn.text = "Checking Repository…"
            ghCheckStatus.text = "Checking public repository DragosDomini/Aeternum…"
            ghCheckStatus.setTextColor(inkSecondary)
            val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
            Thread {
                val res = GitHubApiClient.checkProjectsApi()
                mainHandler.post {
                    if (dialog?.isShowing != true) return@post
                    checkGhBtn.isEnabled = true
                    checkGhBtn.text = "Check Aeternum Repository"
                    when (res) {
                        is GitHubCheckResult.Success -> {
                            val status = if (res.repoReachable) {
                                IntegrationStatus.AVAILABLE
                            } else {
                                IntegrationStatus.UNAVAILABLE
                            }
                            val lines = buildList {
                                add("${status.label} · HTTP ${res.httpCode} (${res.elapsedMs} ms)")
                                if (res.rateLimit > 0) {
                                    add("Rate limit: ${res.rateRemaining}/${res.rateLimit} core")
                                }
                                if (res.repoReachable) {
                                    val branch = res.defaultBranch ?: "unknown"
                                    val issues = res.openIssuesCount?.let { "$it open issues" } ?: "readable"
                                    add("Repo ${res.repoFullName} ($branch · $issues)")
                                } else {
                                    add("Repo ${res.repoFullName}: unavailable")
                                }
                            }
                            ghCheckStatus.text = lines.joinToString("\n")
                            val statusColorRes = when (status) {
                                IntegrationStatus.AVAILABLE -> R.color.cw_emerald
                                else -> R.color.cw_danger
                            }
                            ghCheckStatus.setTextColor(ContextCompat.getColor(context, statusColorRes))
                            updateApiSummaryEntry(
                                "GitHub",
                                "GH ${if (status == IntegrationStatus.AVAILABLE) "OK" else "err"}",
                                statusColorRes
                            )
                        }
                        is GitHubCheckResult.HttpError -> {
                            val status = if (res.code == 401 || res.code == 403) {
                                IntegrationStatus.AUTH_FAILED
                            } else {
                                IntegrationStatus.UNAVAILABLE
                            }
                            ghCheckStatus.text = "${status.label} · HTTP ${res.code} (${res.elapsedMs} ms) · ${res.message}"
                            ghCheckStatus.setTextColor(ContextCompat.getColor(context, R.color.cw_danger))
                            updateApiSummaryEntry("GitHub", "GH ${res.code}", R.color.cw_danger)
                        }
                        is GitHubCheckResult.NetworkError -> {
                            ghCheckStatus.text = "${IntegrationStatus.UNAVAILABLE.label} (${res.elapsedMs} ms) · ${res.message}"
                            ghCheckStatus.setTextColor(ContextCompat.getColor(context, R.color.cw_danger))
                            updateApiSummaryEntry("GitHub", "GH err", R.color.cw_danger)
                        }
                    }
                }
            }.start()
        }
        apiBody.addView(
            checkGhBtn,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 48.dp(context)).apply {
                topMargin = 10.dp(context)
            }
        )
        apiBody.addView(
            ghCheckStatus,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = 8.dp(context)
            }
        )

        // Divider + Steam API Check
        apiBody.addView(
            View(context).apply { setBackgroundColor(border) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1.dp(context)).apply {
                topMargin = 14.dp(context)
                bottomMargin = 12.dp(context)
            }
        )
        apiBody.addView(TextView(context).apply {
            text = "Steam API"
            typeface = fonts.bodyBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(ink)
        })
        apiBody.addView(TextView(context).apply {
            text = "Tests public Steam Store search (no key required) and your optional Steam Web API key / SteamID64 from Steam & Achievements."
            typeface = fonts.bodyRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(inkSecondary)
            setPadding(0, 2.dp(context), 0, 8.dp(context))
        })
        val steamApiCheckStatus = TextView(context).apply {
            text = if (ghStore.hasSteamApiKey()) "Key saved · Tap Test to verify connection." else "Web API key not configured (Store lookup works without a key)."
            typeface = fonts.monoRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(inkMuted)
            background = SurfaceStyle.rounded(context, surface, border, 1f, radiusDp = 8f)
            setPadding(10.dp(context), 8.dp(context), 10.dp(context), 8.dp(context))
        }
        val checkSteamApiBtn = TextView(context).apply {
            text = "Test Steam API"
            typeface = fonts.bodyBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(CrossworldsComponents.contrastTextOn(draft.accentColor))
            gravity = Gravity.CENTER
            minHeight = 48.dp(context)
            isClickable = true
            isFocusable = true
            background = SurfaceStyle.ripple(context, draft.accentColor, pressed, Color.TRANSPARENT, radiusDp = 10f)
            setOnClickListener {
                val key = ghStore.getSteamApiKey()
                val sid = ghStore.getSteamId64()
                isEnabled = false
                text = "Checking Steam…"
                steamApiCheckStatus.text = "Contacting store.steampowered.com / api.steampowered.com…"
                steamApiCheckStatus.setTextColor(inkSecondary)
                val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
                Thread {
                    val res = SteamAchievementsService.checkSteamApi(key, sid)
                    mainHandler.post {
                        if (dialog?.isShowing != true) return@post
                        isEnabled = true
                        text = "Test Steam API"
                        steamApiCheckStatus.text = "${res.status.label} (${res.elapsedMs} ms)\n${res.details}"
                        val col = when (res.status) {
                            IntegrationStatus.CONNECTED, IntegrationStatus.AVAILABLE -> R.color.cw_emerald
                            IntegrationStatus.NOT_CONFIGURED -> R.color.cw_amber
                            else -> R.color.cw_danger
                        }
                        steamApiCheckStatus.setTextColor(ContextCompat.getColor(context, col))
                        updateApiSummaryEntry("Steam", "Steam ${res.status.label}", col)
                    }
                }.start()
            }
        }
        accentFillButtons.add(checkSteamApiBtn)
        apiBody.addView(checkSteamApiBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 48.dp(context)))
        apiBody.addView(
            steamApiCheckStatus,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = 8.dp(context)
            }
        )

        // Divider + External Achievements Service API Check
        apiBody.addView(
            View(context).apply { setBackgroundColor(border) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1.dp(context)).apply {
                topMargin = 14.dp(context)
                bottomMargin = 12.dp(context)
            }
        )
        apiBody.addView(TextView(context).apply {
            text = "External Achievements Service API"
            typeface = fonts.bodyBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(ink)
        })
        apiBody.addView(TextView(context).apply {
            text = "Optional HTTPS endpoint for an external achievements backend. Not linked to Google's GitHub importer. Offline manual achievements work with no external service."
            typeface = fonts.bodyRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(inkSecondary)
            setPadding(0, 2.dp(context), 0, 6.dp(context))
        })
        val extAchUrlInput = android.widget.EditText(context).apply {
            hint = "https://your-achievements-service.example/health"
            setText(ghStore.getExternalAchievementsUrl())
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
            typeface = fonts.monoRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(ink)
            setHintTextColor(inkMuted)
            isSingleLine = true
            minHeight = 48.dp(context)
            setPadding(12.dp(context), 10.dp(context), 12.dp(context), 10.dp(context))
            background = SurfaceStyle.rounded(context, surface, border, 1f, radiusDp = 10f)
        }
        val extAchKeyInput = android.widget.EditText(context).apply {
            hint = "Optional API key (encrypted)"
            setText(ghStore.getExternalAchievementsApiKey())
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            typeface = fonts.monoRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(ink)
            setHintTextColor(inkMuted)
            isSingleLine = true
            minHeight = 48.dp(context)
            setPadding(12.dp(context), 10.dp(context), 12.dp(context), 10.dp(context))
            background = SurfaceStyle.rounded(context, surface, border, 1f, radiusDp = 10f)
        }
        apiBody.addView(extAchUrlInput, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        apiBody.addView(
            extAchKeyInput,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = 6.dp(context)
            }
        )
        val extAchStatus = TextView(context).apply {
            val existingUrl = ghStore.getExternalAchievementsUrl()
            text = if (existingUrl.isBlank()) {
                "${IntegrationStatus.NOT_CONFIGURED.label} · Offline manual achievements remain active."
            } else {
                "Configured ($existingUrl) · Tap Test to verify connectivity."
            }
            typeface = fonts.monoRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(if (existingUrl.isBlank()) ContextCompat.getColor(context, R.color.cw_amber) else inkMuted)
            background = SurfaceStyle.rounded(context, surface, border, 1f, radiusDp = 8f)
            setPadding(10.dp(context), 8.dp(context), 10.dp(context), 8.dp(context))
        }
        val extAchBtnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val extAchSaveBtn = TextView(context).apply {
            text = "Save Endpoint"
            typeface = fonts.bodyMedium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(draft.accentColor)
            gravity = Gravity.CENTER
            minHeight = 48.dp(context)
            isClickable = true
            isFocusable = true
            background = SurfaceStyle.ripple(context, surfaceRaised, pressed, border, radiusDp = 10f)
            setOnClickListener {
                ghStore.saveExternalAchievementsUrl(extAchUrlInput.text?.toString().orEmpty())
                ghStore.saveExternalAchievementsApiKey(extAchKeyInput.text?.toString().orEmpty())
                val u = ghStore.getExternalAchievementsUrl()
                extAchStatus.text = if (u.isBlank()) {
                    "${IntegrationStatus.NOT_CONFIGURED.label} · Offline manual achievements remain active."
                } else {
                    "Saved endpoint · Tap Test to check actual reachability."
                }
                extAchStatus.setTextColor(ContextCompat.getColor(context, if (u.isBlank()) R.color.cw_amber else R.color.cw_ink_secondary))
                if (u.isBlank()) {
                    apiCheckStates.remove("Ext")
                } else {
                    apiCheckStates["Ext"] = "Ext saved" to R.color.cw_ink_secondary
                }
                refreshDefaultApiSummary()
            }
        }
        accentOutlineButtons.add(extAchSaveBtn)
        val extAchClearBtn = TextView(context).apply {
            text = "Clear"
            typeface = fonts.bodyMedium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(inkSecondary)
            gravity = Gravity.CENTER
            minHeight = 48.dp(context)
            isClickable = true
            isFocusable = true
            background = SurfaceStyle.ripple(context, surfaceRaised, pressed, border, radiusDp = 10f)
            setOnClickListener {
                ghStore.clearExternalAchievementsConfig()
                extAchUrlInput.setText("")
                extAchKeyInput.setText("")
                extAchStatus.text = "${IntegrationStatus.NOT_CONFIGURED.label} · Offline manual achievements remain active."
                extAchStatus.setTextColor(ContextCompat.getColor(context, R.color.cw_amber))
                apiCheckStates.remove("Ext")
                refreshDefaultApiSummary()
            }
        }
        extAchBtnRow.addView(extAchSaveBtn, LinearLayout.LayoutParams(0, 48.dp(context), 1f))
        extAchBtnRow.addView(
            extAchClearBtn,
            LinearLayout.LayoutParams(88.dp(context), 48.dp(context)).apply { marginStart = 8.dp(context) }
        )
        apiBody.addView(
            extAchBtnRow,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = 8.dp(context)
            }
        )
        val checkExtAchBtn = TextView(context).apply {
            text = "Test External Achievements API"
            typeface = fonts.bodyBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(CrossworldsComponents.contrastTextOn(draft.accentColor))
            gravity = Gravity.CENTER
            minHeight = 48.dp(context)
            isClickable = true
            isFocusable = true
            background = SurfaceStyle.ripple(context, draft.accentColor, pressed, Color.TRANSPARENT, radiusDp = 10f)
            setOnClickListener {
                val url = extAchUrlInput.text?.toString().orEmpty().trim()
                val key = extAchKeyInput.text?.toString().orEmpty().trim()
                isEnabled = false
                text = "Checking External Service…"
                extAchStatus.text = "Testing configured endpoint…"
                extAchStatus.setTextColor(inkSecondary)
                val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
                Thread {
                    val res = ExternalAchievementsService.checkConnectivity(url, key)
                    mainHandler.post {
                        if (dialog?.isShowing != true) return@post
                        isEnabled = true
                        text = "Test External Achievements API"
                        extAchStatus.text = "${res.status.label} · ${res.details}"
                        val col = when (res.status) {
                            IntegrationStatus.CONNECTED, IntegrationStatus.AVAILABLE -> R.color.cw_emerald
                            IntegrationStatus.NOT_CONFIGURED -> R.color.cw_amber
                            else -> R.color.cw_danger
                        }
                        extAchStatus.setTextColor(ContextCompat.getColor(context, col))
                        updateApiSummaryEntry("Ext", "Ext ${res.status.label}", col)
                    }
                }.start()
            }
        }
        accentFillButtons.add(checkExtAchBtn)
        apiBody.addView(
            checkExtAchBtn,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 48.dp(context)).apply {
                topMargin = 8.dp(context)
            }
        )
        apiBody.addView(
            extAchStatus,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = 8.dp(context)
            }
        )

        // Divider + Local Butterscotch Runtime summary pointer
        apiBody.addView(
            View(context).apply { setBackgroundColor(border) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1.dp(context)).apply {
                topMargin = 14.dp(context)
                bottomMargin = 12.dp(context)
            }
        )
        apiBody.addView(TextView(context).apply {
            text = "Butterscotch Native Runtime (Local)"
            typeface = fonts.bodyBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(ink)
        })
        val bsQuickSnap = ButterscotchRuntimeStatus.snapshot(context, attemptLoad = false)
        val bsQuickState = when {
            bsQuickSnap.runtimeLaunched -> IntegrationStatus.CONNECTED.label
            bsQuickSnap.libraryLoaded && bsQuickSnap.runtimeInitialized -> IntegrationStatus.AVAILABLE.label
            bsQuickSnap.libraryLoaded && !bsQuickSnap.runtimeInitialized -> IntegrationStatus.INIT_FAILED.label
            !bsQuickSnap.libraryInstalled -> IntegrationStatus.UNAVAILABLE.label
            else -> IntegrationStatus.AVAILABLE.label + " (not loaded yet)"
        }
        apiBody.addView(TextView(context).apply {
            text = "Local runtime status: $bsQuickState. Full Butterscotch controls and diagnostics are in the API Runtimes dropdown below."
            typeface = fonts.bodyRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(inkSecondary)
            setPadding(0, 2.dp(context), 0, 0)
        })

        apiSectionController = createDropdownSection(
            title = context.getString(R.string.settings_section_api),
            summaryView = apiSummary,
            trailingSwatch = null,
            bodyContent = apiBody,
            bgColor = bg,
            borderColor = border,
            rippleColor = pressed,
            inkColor = ink,
            chevronColor = inkSecondary,
            initiallyExpanded = false
        )
        scrollContent.addView(
            apiSectionController.card,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = 10.dp(context)
            }
        )

        // --- Dropdown 4: Backup & restore ---
        val backupSummary = TextView(context).apply {
            text = context.getString(R.string.settings_backup_summary, gameCount)
            typeface = fonts.bodyRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(inkSecondary)
            setPadding(0, 2.dp(context), 0, 0)
        }
        val backupBody = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(12.dp(context), 10.dp(context), 12.dp(context), 12.dp(context))
        }
        backupBody.addView(TextView(context).apply {
            text = context.getString(R.string.settings_backup_help)
            typeface = fonts.bodyRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(inkSecondary)
            setLineSpacing(2f.dpF(context), 1.15f)
            setPadding(2.dp(context), 0, 2.dp(context), 10.dp(context))
        })
        val backupBtnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val expBtn = TextView(context).apply {
            text = context.getString(R.string.settings_backup_export)
            typeface = fonts.bodyBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(CrossworldsComponents.contrastTextOn(draft.accentColor))
            gravity = Gravity.CENTER
            minHeight = 48.dp(context)
            setPadding(14.dp(context), 0, 14.dp(context), 0)
            isClickable = true
            isFocusable = true
            background = SurfaceStyle.ripple(context, draft.accentColor, pressed, Color.TRANSPARENT, radiusDp = 10f)
            setOnClickListener {
                val snapshot = draft
                onExportBackup(snapshot)
            }
        }
        exportBackupBtn = expBtn
        accentFillButtons.add(expBtn)
        backupBtnRow.addView(expBtn, LinearLayout.LayoutParams(0, 48.dp(context), 1f))
        val restoreBackupBtn = TextView(context).apply {
            text = context.getString(R.string.settings_backup_restore)
            typeface = fonts.bodyMedium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(draft.accentColor)
            gravity = Gravity.CENTER
            minHeight = 48.dp(context)
            setPadding(16.dp(context), 0, 16.dp(context), 0)
            isClickable = true
            isFocusable = true
            background = SurfaceStyle.ripple(context, surfaceRaised, pressed, border, radiusDp = 10f)
            setOnClickListener {
                savedOrReset = true
                dlg.dismiss()
                onRestoreBackup()
            }
        }
        accentOutlineButtons.add(restoreBackupBtn)
        backupBtnRow.addView(
            restoreBackupBtn,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 48.dp(context)).apply {
                marginStart = 8.dp(context)
            }
        )
        backupBody.addView(backupBtnRow)

        // Auto-backup toggle + Collection Saves Export
        val autoRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 10.dp(context), 0, 0)
        }
        val autoBtn = TextView(context).apply {
            typeface = fonts.bodyMedium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            gravity = Gravity.CENTER
            minHeight = 48.dp(context)
            isClickable = true
            isFocusable = true
        }
        fun refreshAuto() {
            val on = SaveManager.isAutoBackupEnabled(context)
            val keep = SaveManager.getRetentionCount(context)
            autoBtn.text = if (on) "Auto-backup saves: ON (keep $keep)" else "Auto-backup saves: OFF"
            styleToggle(autoBtn, on)
        }
        refreshAuto()
        accentRefreshers.add(::refreshAuto)
        autoBtn.setOnClickListener {
            SaveManager.setAutoBackupEnabled(context, !SaveManager.isAutoBackupEnabled(context))
            refreshAuto()
        }
        autoRow.addView(autoBtn, LinearLayout.LayoutParams(0, 48.dp(context), 1f))
        val exportSavesBtn = TextView(context).apply {
            text = "Export Saves"
            typeface = fonts.bodyMedium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(draft.accentColor)
            gravity = Gravity.CENTER
            minHeight = 48.dp(context)
            setPadding(12.dp(context), 0, 12.dp(context), 0)
            isClickable = true
            isFocusable = true
            background = SurfaceStyle.ripple(context, surfaceRaised, pressed, border, radiusDp = 10f)
            setOnClickListener { onExportAllSaves() }
        }
        accentOutlineButtons.add(exportSavesBtn)
        autoRow.addView(
            exportSavesBtn,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 48.dp(context)).apply {
                marginStart = 8.dp(context)
            }
        )
        backupBody.addView(autoRow)

        val retentionLabel = TextView(context).apply {
            text = "Auto-backups kept per game: ${SaveManager.getRetentionCount(context)}"
            typeface = fonts.bodyRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(inkSecondary)
            setPadding(2.dp(context), 10.dp(context), 2.dp(context), 0)
        }
        backupBody.addView(retentionLabel)
        val retentionSeekBar = SeekBar(context).apply {
            max = 27 // 3..30
            progress = (SaveManager.getRetentionCount(context) - 3).coerceIn(0, 27)
            progressTintList = ColorStateList.valueOf(draft.accentColor)
            thumbTintList = ColorStateList.valueOf(draft.accentColor)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    val count = progress + 3
                    SaveManager.setRetentionCount(context, count)
                    retentionLabel.text = "Auto-backups kept per game: $count"
                    refreshAuto()
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        themedSeekBars.add(retentionSeekBar)
        backupBody.addView(retentionSeekBar)

        val backupSection = createDropdownSection(
            title = context.getString(R.string.settings_section_backup),
            summaryView = backupSummary,
            trailingSwatch = null,
            bodyContent = backupBody,
            bgColor = bg,
            borderColor = border,
            rippleColor = pressed,
            inkColor = ink,
            chevronColor = inkSecondary,
            initiallyExpanded = false
        )
        scrollContent.addView(
            backupSection.card,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = 10.dp(context)
            }
        )

        // --- Dropdown 4b: Storage & Directories ---
        val storageSummary = TextView(context).apply {
            typeface = fonts.bodyRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(0, 2.dp(context), 0, 0)
        }
        val storageBody = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(12.dp(context), 10.dp(context), 12.dp(context), 12.dp(context))
        }
        val storageDetailsContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        fun renderStoragePanel(status: CrossworldsStorageStatus?) {
            val okColor = ContextCompat.getColor(context, R.color.cw_emerald)
            val warnColor = ContextCompat.getColor(context, R.color.cw_amber)
            val errColor = ContextCompat.getColor(context, R.color.cw_danger)
            storageDetailsContainer.removeAllViews()
            if (status == null) {
                storageSummary.text = "Checking primary shared storage…"
                storageSummary.setTextColor(inkSecondary)
                storageDetailsContainer.addView(TextView(context).apply {
                    text = "Storage verification has not completed yet. Tap Verify & Create Missing to check now."
                    typeface = fonts.bodyRegular
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setTextColor(inkSecondary)
                })
                return
            }
            val stateColor = when (status.state) {
                StorageAccessState.READY -> okColor
                StorageAccessState.PARTIAL, StorageAccessState.NEEDS_AUTHORIZATION -> warnColor
                StorageAccessState.UNAVAILABLE -> errColor
            }
            storageSummary.text = "${status.state.label} · ${status.accessMode.label}"
            storageSummary.setTextColor(stateColor)

            storageDetailsContainer.addView(TextView(context).apply {
                text = status.message
                typeface = fonts.bodyRegular
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTextColor(stateColor)
                setLineSpacing(2f.dpF(context), 1.15f)
                setPadding(0, 0, 0, 8.dp(context))
            })

            fun addFolderRow(label: String, dir: com.cyndyr.crossworlds.data.ResolvedDirectoryStatus) {
                val box = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    background = SurfaceStyle.rounded(context, surface, border, 1f, radiusDp = 8f)
                    setPadding(10.dp(context), 7.dp(context), 10.dp(context), 7.dp(context))
                }
                val top = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                top.addView(TextView(context).apply {
                    text = label
                    typeface = fonts.bodyBold
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setTextColor(ink)
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                val badgeText = when {
                    dir.exists && dir.accessible -> "${dir.itemCount} item(s)" + if (dir.createdNow) " · new" else ""
                    dir.exists -> "Inaccessible"
                    else -> "Missing"
                }
                top.addView(TextView(context).apply {
                    text = badgeText
                    typeface = fonts.monoBold
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                    setTextColor(if (dir.exists && dir.accessible) okColor else warnColor)
                })
                box.addView(top)
                box.addView(TextView(context).apply {
                    text = dir.displayPath
                    typeface = fonts.monoRegular
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                    setTextColor(inkMuted)
                    setPadding(0, 2.dp(context), 0, 0)
                })
                storageDetailsContainer.addView(box, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = 6.dp(context) })
            }

            addFolderRow("Games", status.gamesDir)
            addFolderRow("Game Archives", status.gameArchivesDir)
            addFolderRow("Backups", status.appBackupsDir)

            storageDetailsContainer.addView(TextView(context).apply {
                text = "Game Archives/ and Backups/ are always kept separate. App backups route to Aeternum/Aeternum Backups/Backups/."
                typeface = fonts.bodyRegular
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTextColor(inkMuted)
                setPadding(2.dp(context), 8.dp(context), 2.dp(context), 0)
            })

            if (status.legacyLocations.isNotEmpty()) {
                val legacyLines = status.legacyLocations.joinToString("\n") {
                    val sizeText = if (it.totalBytes > 0L) " (${SaveManager.formatBytes(it.totalBytes)})" else ""
                    "• ${it.label}: ${it.fileCount} item(s)$sizeText"
                }
                storageDetailsContainer.addView(TextView(context).apply {
                    text = "Existing / legacy data (preserved untouched):\n$legacyLines"
                    typeface = fonts.monoRegular
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                    setTextColor(inkSecondary)
                    background = SurfaceStyle.rounded(context, surfaceRaised, border, 1f, radiusDp = 8f)
                    setPadding(10.dp(context), 8.dp(context), 10.dp(context), 8.dp(context))
                }, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = 8.dp(context) })
            }
        }
        storagePanelRefresher = { updated -> renderStoragePanel(updated) }
        renderStoragePanel(initialStorageStatus ?: CrossworldsStorage.lastKnownStatus())
        storageBody.addView(storageDetailsContainer)

        val storageBtnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 10.dp(context), 0, 0)
        }
        val authStorageBtn = TextView(context).apply {
            text = "Authorize / Select"
            typeface = fonts.bodyBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(CrossworldsComponents.contrastTextOn(draft.accentColor))
            gravity = Gravity.CENTER
            minHeight = 48.dp(context)
            setPadding(12.dp(context), 0, 12.dp(context), 0)
            isClickable = true
            isFocusable = true
            background = SurfaceStyle.ripple(context, draft.accentColor, pressed, Color.TRANSPARENT, radiusDp = 10f)
            setOnClickListener { onAuthorizeStorage() }
        }
        accentFillButtons.add(authStorageBtn)
        val recheckStorageBtn = TextView(context).apply {
            text = "Verify & Create"
            typeface = fonts.bodyMedium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(draft.accentColor)
            gravity = Gravity.CENTER
            minHeight = 48.dp(context)
            setPadding(12.dp(context), 0, 12.dp(context), 0)
            isClickable = true
            isFocusable = true
            background = SurfaceStyle.ripple(context, surfaceRaised, pressed, border, radiusDp = 10f)
            setOnClickListener { onRecheckStorage() }
        }
        accentOutlineButtons.add(recheckStorageBtn)
        storageBtnRow.addView(authStorageBtn, LinearLayout.LayoutParams(0, 48.dp(context), 1f))
        storageBtnRow.addView(
            recheckStorageBtn,
            LinearLayout.LayoutParams(0, 48.dp(context), 1f).apply { marginStart = 8.dp(context) }
        )
        storageBody.addView(storageBtnRow)

        val storageSection = createDropdownSection(
            title = "Storage & Directories",
            summaryView = storageSummary,
            trailingSwatch = null,
            bodyContent = storageBody,
            bgColor = bg,
            borderColor = border,
            rippleColor = pressed,
            inkColor = ink,
            chevronColor = inkSecondary,
            initiallyExpanded = false
        )
        scrollContent.addView(
            storageSection.card,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = 10.dp(context)
            }
        )

        // --- Dropdown 5: Controllers & Turbo ---
        val ctrlStore = ControllerStore(context)
        val ctrlSummary = TextView(context).apply {
            text = "${ctrlStore.getActiveProfile().name} · Turbo ${ctrlStore.getGlobalTurboRateHz()} Hz"
            typeface = fonts.bodyRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(inkSecondary)
            setPadding(0, 2.dp(context), 0, 0)
        }
        val ctrlBody = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(12.dp(context), 10.dp(context), 12.dp(context), 12.dp(context))
        }
        val autoHideBtn = TextView(context).apply {
            typeface = fonts.bodyMedium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            gravity = Gravity.CENTER
            minHeight = 48.dp(context)
            setPadding(10.dp(context), 0, 10.dp(context), 0)
            isClickable = true
            isFocusable = true
        }
        fun refreshAutoHide() {
            val on = ctrlStore.isAutoHideOnPhysical()
            autoHideBtn.text = if (on) "Auto-hide touch controls on physical gamepad: ON" else "Auto-hide touch controls on physical gamepad: OFF"
            styleToggle(autoHideBtn, on)
        }
        refreshAutoHide()
        accentRefreshers.add(::refreshAutoHide)
        autoHideBtn.setOnClickListener {
            ctrlStore.setAutoHideOnPhysical(!ctrlStore.isAutoHideOnPhysical())
            refreshAutoHide()
        }
        ctrlBody.addView(autoHideBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 48.dp(context)))

        val turboLabel = TextView(context).apply {
            text = "Global Turbo speed: ${ctrlStore.getGlobalTurboRateHz()} presses / sec"
            typeface = fonts.bodyRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(inkSecondary)
            setPadding(2.dp(context), 10.dp(context), 2.dp(context), 0)
        }
        ctrlBody.addView(turboLabel)
        val turboSeekBar = SeekBar(context).apply {
            max = 26
            progress = (ctrlStore.getGlobalTurboRateHz() - 4).coerceIn(0, 26)
            progressTintList = ColorStateList.valueOf(draft.accentColor)
            thumbTintList = ColorStateList.valueOf(draft.accentColor)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    val hz = progress + 4
                    ctrlStore.setGlobalTurboRateHz(hz)
                    turboLabel.text = "Global Turbo speed: $hz presses / sec"
                    ctrlSummary.text = "${ctrlStore.getActiveProfile().name} · Turbo $hz Hz"
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        themedSeekBars.add(turboSeekBar)
        ctrlBody.addView(turboSeekBar)
        val ctrlJsonRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 8.dp(context), 0, 0)
        }
        val copyLayoutBtn = TextView(context).apply {
            text = "Copy Layout JSON"
            typeface = fonts.bodyMedium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(draft.accentColor)
            gravity = Gravity.CENTER
            minHeight = 48.dp(context)
            isClickable = true
            isFocusable = true
            background = SurfaceStyle.ripple(context, surfaceRaised, pressed, border, radiusDp = 10f)
            setOnClickListener {
                val json = ctrlStore.exportProfileJson(ctrlStore.getActiveProfile())
                val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cb.setPrimaryClip(ClipData.newPlainText("Aeternum Controller Layout", json))
                Toast.makeText(context, "Controller layout JSON copied.", Toast.LENGTH_SHORT).show()
            }
        }
        accentOutlineButtons.add(copyLayoutBtn)
        ctrlJsonRow.addView(copyLayoutBtn, LinearLayout.LayoutParams(0, 48.dp(context), 1f))
        val importLayoutBtn = TextView(context).apply {
            text = "Import JSON"
            typeface = fonts.bodyMedium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(draft.accentColor)
            gravity = Gravity.CENTER
            minHeight = 48.dp(context)
            isClickable = true
            isFocusable = true
            background = SurfaceStyle.ripple(context, surfaceRaised, pressed, border, radiusDp = 10f)
            setOnClickListener {
                val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val clip = cb.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                val input = android.widget.EditText(context).apply {
                    hint = "Paste Aeternum controller JSON…"
                    setText(clip)
                    minLines = 4
                    maxLines = 8
                }
                android.app.AlertDialog.Builder(context)
                    .setTitle("Import Controller Layout")
                    .setView(input)
                    .setPositiveButton("Import") { _, _ ->
                        val imported = ctrlStore.importProfileJson(input.text.toString())
                        if (imported != null) {
                            ctrlStore.setActiveGlobalProfile(imported.id)
                            ctrlSummary.text = "${imported.name} · Turbo ${ctrlStore.getGlobalTurboRateHz()} Hz"
                            Toast.makeText(context, "Imported layout: ${imported.name}", Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(context, "Invalid controller layout JSON.", Toast.LENGTH_LONG).show()
                        }
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
        }
        accentOutlineButtons.add(importLayoutBtn)
        ctrlJsonRow.addView(
            importLayoutBtn,
            LinearLayout.LayoutParams(0, 48.dp(context), 1f).apply { marginStart = 8.dp(context) }
        )
        ctrlBody.addView(ctrlJsonRow)

        ctrlBody.addView(TextView(context).apply {
            text = "Customize button positions, scale, opacity, remapping, presets, and per-game layouts inside the in-game ≡ menu while playing."
            typeface = fonts.bodyRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(inkMuted)
            setPadding(2.dp(context), 6.dp(context), 2.dp(context), 0)
        })

        val ctrlSection = createDropdownSection(
            title = "Controllers & Turbo",
            summaryView = ctrlSummary,
            trailingSwatch = null,
            bodyContent = ctrlBody,
            bgColor = bg,
            borderColor = border,
            rippleColor = pressed,
            inkColor = ink,
            chevronColor = inkSecondary,
            initiallyExpanded = false
        )
        scrollContent.addView(
            ctrlSection.card,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = 10.dp(context)
            }
        )

        // --- Dropdown 6: Cheats ---
        val cheatsStore = CheatsStore(context)
        val cheatsSummary = TextView(context).apply {
            typeface = fonts.bodyRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(0, 2.dp(context), 0, 0)
        }
        fun refreshCheatsSummary() {
            val enabled = cheatsStore.isCheatsEnabled()
            cheatsSummary.text = if (enabled) {
                "Enabled · ${CheatsStore.formatSpeed(cheatsStore.getGameSpeed())} · ${cheatsStore.getWidescreenMode().label}"
            } else {
                "Disabled"
            }
            cheatsSummary.setTextColor(
                if (enabled) ContextCompat.getColor(context, R.color.cw_emerald) else inkSecondary
            )
        }
        refreshCheatsSummary()

        val cheatsBody = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(12.dp(context), 10.dp(context), 12.dp(context), 12.dp(context))
        }

        // Master toggle: Enable Cheats menu in-game
        val cheatsToggleBtn = TextView(context).apply {
            typeface = fonts.bodyMedium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            gravity = Gravity.CENTER
            minHeight = 48.dp(context)
            setPadding(10.dp(context), 0, 10.dp(context), 0)
            isClickable = true
            isFocusable = true
        }
        fun refreshCheatsToggle() {
            val on = cheatsStore.isCheatsEnabled()
            cheatsToggleBtn.text = if (on) "In-game Cheats menu: ON" else "In-game Cheats menu: OFF"
            styleToggle(cheatsToggleBtn, on)
        }
        refreshCheatsToggle()
        accentRefreshers.add(::refreshCheatsToggle)
        cheatsToggleBtn.setOnClickListener {
            cheatsStore.setCheatsEnabled(!cheatsStore.isCheatsEnabled())
            refreshCheatsToggle()
            refreshCheatsSummary()
        }
        cheatsBody.addView(cheatsToggleBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 48.dp(context)))

        // Safety backup toggle
        val cheatBackupBtn = TextView(context).apply {
            typeface = fonts.bodyMedium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            gravity = Gravity.CENTER
            minHeight = 48.dp(context)
            setPadding(10.dp(context), 0, 10.dp(context), 0)
            isClickable = true
            isFocusable = true
        }
        fun refreshCheatBackup() {
            val on = cheatsStore.isAutoBackupBeforeCheat()
            cheatBackupBtn.text = if (on) "Auto-backup before room warp: ON" else "Auto-backup before room warp: OFF"
            styleToggle(cheatBackupBtn, on)
        }
        refreshCheatBackup()
        accentRefreshers.add(::refreshCheatBackup)
        cheatBackupBtn.setOnClickListener {
            cheatsStore.setAutoBackupBeforeCheat(!cheatsStore.isAutoBackupBeforeCheat())
            refreshCheatBackup()
        }
        cheatsBody.addView(
            cheatBackupBtn,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 48.dp(context)).apply {
                topMargin = 8.dp(context)
            }
        )

        // Show HUD toggle
        val cheatHudBtn = TextView(context).apply {
            typeface = fonts.bodyMedium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            gravity = Gravity.CENTER
            minHeight = 48.dp(context)
            setPadding(10.dp(context), 0, 10.dp(context), 0)
            isClickable = true
            isFocusable = true
        }
        fun refreshCheatHud() {
            val on = cheatsStore.isShowHud()
            cheatHudBtn.text = if (on) "In-Game HUD Overlay: ON" else "In-Game HUD Overlay: OFF"
            styleToggle(cheatHudBtn, on)
        }
        refreshCheatHud()
        accentRefreshers.add(::refreshCheatHud)
        cheatHudBtn.setOnClickListener {
            cheatsStore.setShowHud(!cheatsStore.isShowHud())
            refreshCheatHud()
        }
        cheatsBody.addView(
            cheatHudBtn,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 48.dp(context)).apply {
                topMargin = 8.dp(context)
            }
        )

        // HUD element toggles + Real-World Clock
        fun addHudToggleBtn(labelProvider: () -> String, isOn: () -> Boolean, onToggle: () -> Unit) {
            val btn = TextView(context).apply {
                typeface = fonts.bodyMedium
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                gravity = Gravity.CENTER
                minHeight = 48.dp(context)
                setPadding(10.dp(context), 0, 10.dp(context), 0)
                isClickable = true
                isFocusable = true
            }
            fun refresh() {
                btn.text = labelProvider()
                styleToggle(btn, isOn())
            }
            refresh()
            accentRefreshers.add(::refresh)
            btn.setOnClickListener {
                onToggle()
                refresh()
            }
            cheatsBody.addView(
                btn,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 48.dp(context)).apply {
                    topMargin = 6.dp(context)
                }
            )
        }
        addHudToggleBtn(
            labelProvider = { if (cheatsStore.isHudShowFps()) "HUD: FPS: ON" else "HUD: FPS: OFF" },
            isOn = { cheatsStore.isHudShowFps() },
            onToggle = { cheatsStore.setHudShowFps(!cheatsStore.isHudShowFps()) }
        )
        addHudToggleBtn(
            labelProvider = { if (cheatsStore.isHudShowFrameCount()) "HUD: Frame Count: ON" else "HUD: Frame Count: OFF" },
            isOn = { cheatsStore.isHudShowFrameCount() },
            onToggle = { cheatsStore.setHudShowFrameCount(!cheatsStore.isHudShowFrameCount()) }
        )
        addHudToggleBtn(
            labelProvider = { if (cheatsStore.isHudShowPlaytime()) "HUD: Session Playtime: ON" else "HUD: Session Playtime: OFF" },
            isOn = { cheatsStore.isHudShowPlaytime() },
            onToggle = { cheatsStore.setHudShowPlaytime(!cheatsStore.isHudShowPlaytime()) }
        )
        addHudToggleBtn(
            labelProvider = { if (cheatsStore.isRealWorldClockEnabled() && cheatsStore.isHudShowClock()) "HUD: Real-World Clock: ON" else "HUD: Real-World Clock: OFF" },
            isOn = { cheatsStore.isRealWorldClockEnabled() && cheatsStore.isHudShowClock() },
            onToggle = {
                val next = !(cheatsStore.isRealWorldClockEnabled() && cheatsStore.isHudShowClock())
                cheatsStore.setRealWorldClockEnabled(next)
                cheatsStore.setHudShowClock(next)
            }
        )
        addHudToggleBtn(
            labelProvider = { if (cheatsStore.isClock24Hour()) "Clock Format: 24-Hour (14:30)" else "Clock Format: 12-Hour (2:30 PM)" },
            isOn = { cheatsStore.isClock24Hour() },
            onToggle = { cheatsStore.setClock24Hour(!cheatsStore.isClock24Hour()) }
        )
        addHudToggleBtn(
            labelProvider = { if (cheatsStore.isHudShowSpeed()) "HUD: Game Speed: ON" else "HUD: Game Speed: OFF" },
            isOn = { cheatsStore.isHudShowSpeed() },
            onToggle = { cheatsStore.setHudShowSpeed(!cheatsStore.isHudShowSpeed()) }
        )

        // Game Speed slider (0.25x .. 4.00x in 0.25 steps -> progress 0..15)
        val speedLabel = TextView(context).apply {
            text = "Game speed: ${CheatsStore.formatSpeed(cheatsStore.getGameSpeed())}"
            typeface = fonts.bodyRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(inkSecondary)
            setPadding(2.dp(context), 12.dp(context), 2.dp(context), 0)
        }
        cheatsBody.addView(speedLabel)
        val speedSeek = SeekBar(context).apply {
            max = 15
            progress = ((cheatsStore.getGameSpeed() - 0.25f) / 0.25f).toInt().coerceIn(0, 15)
            progressTintList = ColorStateList.valueOf(draft.accentColor)
            thumbTintList = ColorStateList.valueOf(draft.accentColor)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    val spd = 0.25f + progress * 0.25f
                    cheatsStore.setGameSpeed(spd)
                    speedLabel.text = "Game speed: ${CheatsStore.formatSpeed(spd)}"
                    refreshCheatsSummary()
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        themedSeekBars.add(speedSeek)
        cheatsBody.addView(speedSeek)

        // Camera Zoom slider (0.50x .. 2.00x in 0.10 steps -> progress 0..15)
        val zoomLabel = TextView(context).apply {
            text = "Free camera zoom: ${CheatsStore.formatZoom(cheatsStore.getCameraZoom())}"
            typeface = fonts.bodyRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(inkSecondary)
            setPadding(2.dp(context), 8.dp(context), 2.dp(context), 0)
        }
        cheatsBody.addView(zoomLabel)
        val zoomSeek = SeekBar(context).apply {
            max = 15
            progress = ((cheatsStore.getCameraZoom() - 0.5f) / 0.1f).toInt().coerceIn(0, 15)
            progressTintList = ColorStateList.valueOf(draft.accentColor)
            thumbTintList = ColorStateList.valueOf(draft.accentColor)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    val zm = 0.5f + progress * 0.1f
                    cheatsStore.setCameraZoom(zm)
                    zoomLabel.text = "Free camera zoom: ${CheatsStore.formatZoom(zm)}"
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        themedSeekBars.add(zoomSeek)
        cheatsBody.addView(zoomSeek)

        // Widescreen Hack mode chips
        cheatsBody.addView(TextView(context).apply {
            text = "Widescreen hack"
            typeface = fonts.bodyRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(inkSecondary)
            setPadding(2.dp(context), 8.dp(context), 2.dp(context), 6.dp(context))
        })
        val wsRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val wsButtons = mutableMapOf<WidescreenMode, TextView>()
        fun refreshWsButtons() {
            val active = cheatsStore.getWidescreenMode()
            wsButtons.forEach { (mode, btn) ->
                val selected = mode == active
                btn.setTextColor(if (selected) CrossworldsComponents.contrastTextOn(draft.accentColor) else inkSecondary)
                btn.background = SurfaceStyle.ripple(
                    context,
                    if (selected) draft.accentColor else surfaceRaised,
                    pressed,
                    if (selected) Color.TRANSPARENT else border,
                    radiusDp = 10f
                )
            }
        }
        WidescreenMode.entries.forEachIndexed { idx, mode ->
            val btn = TextView(context).apply {
                text = when (mode) {
                    WidescreenMode.OFF -> "Off"
                    WidescreenMode.RATIO_16_9 -> "16:9"
                    WidescreenMode.MATCH_SCREEN -> "Full"
                }
                typeface = fonts.bodyBold
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                gravity = Gravity.CENTER
                minHeight = 48.dp(context)
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    cheatsStore.setWidescreenMode(mode)
                    refreshWsButtons()
                    refreshCheatsSummary()
                }
            }
            wsButtons[mode] = btn
            wsRow.addView(
                btn,
                LinearLayout.LayoutParams(0, 48.dp(context), 1f).apply {
                    if (idx > 0) marginStart = 6.dp(context)
                }
            )
        }
        refreshWsButtons()
        accentRefreshers.add(::refreshWsButtons)
        cheatsBody.addView(wsRow)

        // Reset defaults button
        val resetCheatsBtn = TextView(context).apply {
            text = "Reset Speed, Zoom & Widescreen"
            typeface = fonts.bodyMedium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(draft.accentColor)
            gravity = Gravity.CENTER
            minHeight = 48.dp(context)
            isClickable = true
            isFocusable = true
            background = SurfaceStyle.ripple(context, surfaceRaised, pressed, border, radiusDp = 10f)
            setOnClickListener {
                cheatsStore.resetGameplayModifiers()
                speedSeek.progress = 3 // 1.00x
                zoomSeek.progress = 5  // 1.00x
                refreshWsButtons()
                refreshCheatsSummary()
                Toast.makeText(context, "Cheats reset to native defaults.", Toast.LENGTH_SHORT).show()
            }
        }
        accentOutlineButtons.add(resetCheatsBtn)
        cheatsBody.addView(
            resetCheatsBtn,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 48.dp(context)).apply {
                topMargin = 10.dp(context)
            }
        )

        cheatsBody.addView(TextView(context).apply {
            text = "Widescreen and Free Camera connect directly to Butterscotch's native renderer. Game Speed scales frame pacing frequency (1–240 Hz) in the Android render controller rather than delta-time simulation scaling. Room Warp is inside the in-game ≡ → Cheats menu."
            typeface = fonts.bodyRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(inkMuted)
            setPadding(2.dp(context), 8.dp(context), 2.dp(context), 0)
        })

        val cheatsSection = createDropdownSection(
            title = "Cheats",
            summaryView = cheatsSummary,
            trailingSwatch = null,
            bodyContent = cheatsBody,
            bgColor = bg,
            borderColor = border,
            rippleColor = pressed,
            inkColor = ink,
            chevronColor = inkSecondary,
            initiallyExpanded = false
        )
        scrollContent.addView(
            cheatsSection.card,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = 10.dp(context)
            }
        )

        // --- Dropdown 7: Steam & Achievements ---
        val settingsApiStore = ApiKeyStore(context)
        val steamSummary = TextView(context).apply {
            typeface = fonts.bodyRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(0, 2.dp(context), 0, 0)
        }
        fun refreshSteamSummary() {
            val hasKey = settingsApiStore.hasSteamApiKey()
            val hasId = settingsApiStore.getSteamId64().isNotBlank()
            steamSummary.text = when {
                hasKey && hasId -> "Steam Web API key & ID saved"
                hasKey -> "API key saved · Add SteamID64 for progress"
                else -> "Store lookup active · Backup ready"
            }
            steamSummary.setTextColor(
                if (hasKey) ContextCompat.getColor(context, R.color.cw_emerald) else inkSecondary
            )
        }
        refreshSteamSummary()

        val steamBody = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(12.dp(context), 10.dp(context), 12.dp(context), 12.dp(context))
        }
        steamBody.addView(TextView(context).apply {
            text = "Steam Store checks work automatically with no key. Add your personal Steam Web API key (encrypted on-device) and SteamID64 to sync official achievements. Non-Steam games automatically use Backup Achievements."
            typeface = fonts.bodyRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(inkSecondary)
            setPadding(2.dp(context), 0, 2.dp(context), 8.dp(context))
        })
        val steamKeyInput = android.widget.EditText(context).apply {
            hint = "Steam Web API key (optional)"
            setText(settingsApiStore.getSteamApiKey())
            setTextColor(ink)
            setHintTextColor(inkMuted)
            isSingleLine = true
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val steamIdInput = android.widget.EditText(context).apply {
            hint = "SteamID64 (optional, 17 digits)"
            setText(settingsApiStore.getSteamId64())
            setTextColor(ink)
            setHintTextColor(inkMuted)
            isSingleLine = true
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
        }
        steamBody.addView(steamKeyInput)
        steamBody.addView(steamIdInput)
        val steamBtnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 8.dp(context), 0, 0)
        }
        val steamSaveBtn = TextView(context).apply {
            text = "Save Steam Settings"
            typeface = fonts.bodyBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(CrossworldsComponents.contrastTextOn(draft.accentColor))
            gravity = Gravity.CENTER
            minHeight = 48.dp(context)
            isClickable = true
            isFocusable = true
            background = SurfaceStyle.ripple(context, draft.accentColor, pressed, Color.TRANSPARENT, radiusDp = 10f)
            setOnClickListener {
                settingsApiStore.saveSteamApiKey(steamKeyInput.text.toString())
                settingsApiStore.saveSteamId64(steamIdInput.text.toString())
                refreshSteamSummary()
                Toast.makeText(context, "Steam settings saved securely.", Toast.LENGTH_SHORT).show()
            }
        }
        accentFillButtons.add(steamSaveBtn)
        steamBtnRow.addView(steamSaveBtn, LinearLayout.LayoutParams(0, 48.dp(context), 1f))
        val clearSteamBtn = TextView(context).apply {
            text = "Clear"
            typeface = fonts.bodyMedium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(draft.accentColor)
            gravity = Gravity.CENTER
            minHeight = 48.dp(context)
            setPadding(14.dp(context), 0, 14.dp(context), 0)
            isClickable = true
            isFocusable = true
            background = SurfaceStyle.ripple(context, surfaceRaised, pressed, border, radiusDp = 10f)
            setOnClickListener {
                settingsApiStore.clearSteamApiKey()
                settingsApiStore.saveSteamId64("")
                steamKeyInput.setText("")
                steamIdInput.setText("")
                refreshSteamSummary()
                Toast.makeText(context, "Steam credentials cleared.", Toast.LENGTH_SHORT).show()
            }
        }
        accentOutlineButtons.add(clearSteamBtn)
        steamBtnRow.addView(
            clearSteamBtn,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 48.dp(context)).apply {
                marginStart = 8.dp(context)
            }
        )
        steamBody.addView(steamBtnRow)

        val achToastsBtn = TextView(context).apply {
            typeface = fonts.bodyMedium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            gravity = Gravity.CENTER
            minHeight = 48.dp(context)
            isClickable = true
            isFocusable = true
        }
        fun refreshAchToasts() {
            val on = AchievementsStore.isToastsEnabled(context)
            achToastsBtn.text = if (on) "Achievement toast banners: ON" else "Achievement toast banners: OFF"
            styleToggle(achToastsBtn, on)
        }
        refreshAchToasts()
        accentRefreshers.add(::refreshAchToasts)
        achToastsBtn.setOnClickListener {
            AchievementsStore.setToastsEnabled(context, !AchievementsStore.isToastsEnabled(context))
            refreshAchToasts()
        }
        steamBody.addView(
            achToastsBtn,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 48.dp(context)).apply {
                topMargin = 10.dp(context)
            }
        )

        val achAutosaveBtn = TextView(context).apply {
            typeface = fonts.bodyMedium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            gravity = Gravity.CENTER
            minHeight = 48.dp(context)
            isClickable = true
            isFocusable = true
        }
        fun refreshAchAutosave() {
            val on = AchievementsStore.isAutosaveEnabled(context)
            achAutosaveBtn.text = if (on) "Achievement autosave snapshots: ON" else "Achievement autosave snapshots: OFF"
            styleToggle(achAutosaveBtn, on)
        }
        refreshAchAutosave()
        accentRefreshers.add(::refreshAchAutosave)
        achAutosaveBtn.setOnClickListener {
            AchievementsStore.setAutosaveEnabled(context, !AchievementsStore.isAutosaveEnabled(context))
            refreshAchAutosave()
        }
        steamBody.addView(
            achAutosaveBtn,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 48.dp(context)).apply {
                topMargin = 8.dp(context)
            }
        )

        val steamSection = createDropdownSection(
            title = "Steam & Achievements",
            summaryView = steamSummary,
            trailingSwatch = null,
            bodyContent = steamBody,
            bgColor = bg,
            borderColor = border,
            rippleColor = pressed,
            inkColor = ink,
            chevronColor = inkSecondary,
            initiallyExpanded = false
        )
        scrollContent.addView(
            steamSection.card,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = 10.dp(context)
            }
        )

        // --- Dropdown 8: API Runtimes -> Butterscotch Runtime ---
        val runtimeSummary = TextView(context).apply {
            val snap = ButterscotchRuntimeStatus.snapshot(context, attemptLoad = false)
            text = when {
                !snap.libraryInstalled -> "Butterscotch library missing"
                snap.runtimeLaunched -> "Butterscotch · Running"
                snap.libraryLoaded -> "Butterscotch · Loaded"
                else -> "Butterscotch · Ready to load"
            }
            typeface = fonts.bodyRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(
                ContextCompat.getColor(
                    context,
                    if (snap.libraryInstalled) R.color.cw_emerald else R.color.cw_danger
                )
            )
            setPadding(0, 2.dp(context), 0, 0)
        }
        val apiRuntimesBody = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(10.dp(context), 10.dp(context), 10.dp(context), 12.dp(context))
        }

        val bsStatusList = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        val bsLogsView = TextView(context).apply {
            typeface = fonts.monoRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setTextColor(inkMuted)
            background = SurfaceStyle.rounded(context, surface, border, 1f, radiusDp = 8f)
            setPadding(10.dp(context), 8.dp(context), 10.dp(context), 8.dp(context))
        }

        fun refreshButterscotchPanel(attemptLoad: Boolean) {
            val s = ButterscotchRuntimeStatus.snapshot(context, attemptLoad = attemptLoad)
            val okColor = ContextCompat.getColor(context, R.color.cw_emerald)
            val warnColor = ContextCompat.getColor(context, R.color.cw_amber)
            val errColor = ContextCompat.getColor(context, R.color.cw_danger)

            bsStatusList.removeAllViews()
            fun addStatusRow(label: String, value: String, color: Int) {
                val r = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, 2.dp(context), 0, 2.dp(context))
                }
                r.addView(TextView(context).apply {
                    text = label
                    typeface = fonts.bodyRegular
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setTextColor(inkSecondary)
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                r.addView(TextView(context).apply {
                    text = value
                    typeface = fonts.monoBold
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    setTextColor(color)
                })
                bsStatusList.addView(r)
            }

            addStatusRow("Library packaged", if (s.libraryInstalled) "libbutterscotch.so" else "Missing", if (s.libraryInstalled) okColor else errColor)
            addStatusRow("Library loaded", if (s.libraryLoaded) "Yes" else "Not yet", if (s.libraryLoaded) okColor else warnColor)
            addStatusRow("Runtime initialized", if (s.runtimeInitialized) "Yes" else "No", if (s.runtimeInitialized) okColor else warnColor)
            addStatusRow("Game validated", if (s.gameValidated) "Yes" else "None", if (s.gameValidated) okColor else inkMuted)
            addStatusRow("Runtime launched", if (s.runtimeLaunched) "Running" else "Idle", if (s.runtimeLaunched) okColor else inkMuted)
            addStatusRow("Graphics initialized", if (s.graphicsInitialized) "Yes" else "No", if (s.graphicsInitialized) okColor else inkMuted)
            addStatusRow("Audio initialized", if (s.audioInitialized) "Yes" else "No", if (s.audioInitialized) okColor else inkMuted)
            addStatusRow("Responding", if (s.responding) "Frame ${s.frameCount}" else "No", if (s.responding) okColor else inkMuted)
            if (!s.lastError.isNullOrBlank()) {
                addStatusRow("Last error", "See log", errColor)
                bsStatusList.addView(TextView(context).apply {
                    text = s.lastError
                    typeface = fonts.monoRegular
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                    setTextColor(errColor)
                    setPadding(0, 4.dp(context), 0, 2.dp(context))
                })
            }

            runtimeSummary.text = when {
                s.runtimeLaunched -> "Butterscotch · ${IntegrationStatus.CONNECTED.label} (Running)"
                s.libraryLoaded && s.runtimeInitialized -> "Butterscotch · ${IntegrationStatus.AVAILABLE.label} (Initialized)"
                s.libraryLoaded && !s.runtimeInitialized -> "Butterscotch · ${IntegrationStatus.INIT_FAILED.label}"
                !s.libraryInstalled -> "Butterscotch · ${IntegrationStatus.UNAVAILABLE.label} (library missing)"
                else -> "Butterscotch · ${IntegrationStatus.INIT_FAILED.label}"
            }
            runtimeSummary.setTextColor(
                when {
                    s.libraryLoaded && s.runtimeInitialized -> okColor
                    s.libraryLoaded -> warnColor
                    else -> errColor
                }
            )

            bsLogsView.text = if (s.logs.isEmpty()) {
                "No runtime log events recorded yet in this session."
            } else {
                s.logs.takeLast(12).joinToString("\n")
            }
        }

        val bsInnerBody = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(12.dp(context), 8.dp(context), 12.dp(context), 10.dp(context))
        }
        bsInnerBody.addView(bsStatusList)
        bsInnerBody.addView(TextView(context).apply {
            text = "Recent Runtime Logs"
            typeface = fonts.bodyBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(ink)
            setPadding(0, 10.dp(context), 0, 4.dp(context))
        })
        bsInnerBody.addView(bsLogsView)

        val bsActionRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 10.dp(context), 0, 0)
        }
        val probeRuntimeBtn = TextView(context).apply {
            text = "Probe Runtime"
            typeface = fonts.bodyBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(draft.accentColor)
            gravity = Gravity.CENTER
            minHeight = 48.dp(context)
            isClickable = true
            isFocusable = true
            background = SurfaceStyle.ripple(context, surfaceRaised, pressed, border, radiusDp = 10f)
            setOnClickListener { refreshButterscotchPanel(attemptLoad = true) }
        }
        accentOutlineButtons.add(probeRuntimeBtn)
        bsActionRow.addView(probeRuntimeBtn, LinearLayout.LayoutParams(0, 48.dp(context), 1f))
        val copyDiagnosticsBtn = TextView(context).apply {
            text = "Copy Diagnostics"
            typeface = fonts.bodyBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(CrossworldsComponents.contrastTextOn(draft.accentColor))
            gravity = Gravity.CENTER
            minHeight = 48.dp(context)
            isClickable = true
            isFocusable = true
            background = SurfaceStyle.ripple(context, draft.accentColor, pressed, Color.TRANSPARENT, radiusDp = 10f)
            setOnClickListener {
                val report = ButterscotchRuntimeStatus.formatDiagnosticsText(context)
                val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cb?.setPrimaryClip(ClipData.newPlainText("Aeternum Diagnostics", report))
                Toast.makeText(context, "Diagnostics copied.", Toast.LENGTH_SHORT).show()
            }
        }
        accentFillButtons.add(copyDiagnosticsBtn)
        bsActionRow.addView(
            copyDiagnosticsBtn,
            LinearLayout.LayoutParams(0, 48.dp(context), 1f).apply { marginStart = 8.dp(context) }
        )
        bsInnerBody.addView(bsActionRow)

        val clearCacheBtn = TextView(context).apply {
            text = "Clear Cached Game Files (Keeps Saves)"
            typeface = fonts.bodyMedium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(draft.accentColor)
            gravity = Gravity.CENTER
            minHeight = 48.dp(context)
            isClickable = true
            isFocusable = true
            background = SurfaceStyle.ripple(context, surfaceRaised, pressed, border, radiusDp = 10f)
            setOnClickListener {
                GameRuntimeStaging.clearStagedCache(context)
                Toast.makeText(context, "Staged game cache cleared. Saves untouched.", Toast.LENGTH_SHORT).show()
            }
        }
        accentOutlineButtons.add(clearCacheBtn)
        bsInnerBody.addView(
            clearCacheBtn,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 48.dp(context)).apply {
                topMargin = 8.dp(context)
            }
        )

        val bsSummarySub = TextView(context).apply {
            text = "GameMaker WAD 8–17 · miniaudio + GLES3"
            typeface = fonts.bodyRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(inkMuted)
            setPadding(0, 2.dp(context), 0, 0)
        }
        val bsNested = createDropdownSection(
            title = "Butterscotch Runtime",
            summaryView = bsSummarySub,
            trailingSwatch = null,
            bodyContent = bsInnerBody,
            bgColor = surface,
            borderColor = border,
            rippleColor = pressed,
            inkColor = ink,
            chevronColor = inkSecondary,
            initiallyExpanded = true,
            exclusiveGroup = runtimeNestedSections
        )
        apiRuntimesBody.addView(bsNested.card)
        refreshButterscotchPanel(attemptLoad = true)

        val pcStatusView = TextView(context).apply {
            typeface = fonts.monoRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding(0, 2.dp(context), 0, 4.dp(context))
        }
        fun renderPcCardSummary(snapshot: com.cyndyr.crossworlds.pcruntime.PcRuntimeStatusSnapshot) {
            val gateColor = when (snapshot.assessment.status) {
                DeviceCompatibilityStatus.COMPATIBLE -> ContextCompat.getColor(context, R.color.cw_emerald)
                DeviceCompatibilityStatus.PARTIALLY_COMPATIBLE,
                DeviceCompatibilityStatus.EXPERIMENTAL -> ContextCompat.getColor(context, R.color.cw_amber)
                DeviceCompatibilityStatus.INCOMPATIBLE,
                DeviceCompatibilityStatus.UNABLE_TO_VERIFY -> ContextCompat.getColor(context, R.color.cw_danger)
            }
            pcStatusView.text = "Gate: ${snapshot.assessment.status.label} · Missing baseline: ${snapshot.missingBaselineComponents.size}"
            pcStatusView.setTextColor(gateColor)
        }
        val pcCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = SurfaceStyle.rounded(context, surface, border, 1f, radiusDp = 12f)
            setPadding(12.dp(context), 10.dp(context), 12.dp(context), 10.dp(context))
        }
        pcCard.addView(TextView(context).apply {
            text = "PC Gaming Runtime (Milestone 1)"
            typeface = fonts.bodyBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTextColor(ink)
        })
        pcCard.addView(pcStatusView)
        renderPcCardSummary(PcRuntimeManager.getRuntimeStatus(context))
        pcCard.addView(TextView(context).apply {
            text = "Hardware detection, mandatory compatibility gate, and isolated container storage are active. " +
                "Supports Unity (Mono/IL2CPP) folder inspection and container profiles; Windows .exe execution requires signed Wine/Box64/rootfs packages (Milestone 2)."
            typeface = fonts.bodyRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(inkMuted)
            setLineSpacing(2f.dpF(context), 1.15f)
        })
        val openPcDiagBtn = TextView(context).apply {
            text = "Open PC Runtime Diagnostics"
            contentDescription = "Open PC Runtime Diagnostics"
            typeface = fonts.bodyBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(draft.accentColor)
            gravity = Gravity.CENTER
            minHeight = 48.dp(context)
            isClickable = true
            isFocusable = true
            background = SurfaceStyle.ripple(context, surfaceRaised, pressed, border, radiusDp = 10f)
            setOnClickListener {
                PcRuntimeDiagnosticsDialog(
                    context = context,
                    fonts = fonts,
                    accentColor = draft.accentColor,
                    onStatusChanged = { updated -> renderPcCardSummary(updated) }
                ).show()
            }
        }
        accentOutlineButtons.add(openPcDiagBtn)
        pcCard.addView(
            openPcDiagBtn,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 48.dp(context)).apply {
                topMargin = 10.dp(context)
            }
        )
        apiRuntimesBody.addView(
            pcCard,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = 8.dp(context)
            }
        )

        val lrCoreMgr = com.cyndyr.crossworlds.libretro.LibretroCoreManager(context)
        val lrCoresCount = lrCoreMgr.listInstalledCores().size
        val lrCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = SurfaceStyle.rounded(context, surface, border, 1f, radiusDp = 12f)
            setPadding(12.dp(context), 10.dp(context), 12.dp(context), 10.dp(context))
        }
        lrCard.addView(TextView(context).apply {
            text = "Retro Gaming Runtime (Libretro L1)"
            typeface = fonts.bodyBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTextColor(ink)
        })
        lrCard.addView(TextView(context).apply {
            val bridgeOk = com.cyndyr.crossworlds.libretro.LibretroNativeBridge.isNativeAvailable
            text = if (bridgeOk) {
                "Native bridge ready · $lrCoresCount ARM64/compatible core(s) installed"
            } else {
                "Native bridge not loaded · $lrCoresCount core(s) registered"
            }
            typeface = fonts.monoRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(
                if (bridgeOk) ContextCompat.getColor(context, R.color.cw_emerald)
                else ContextCompat.getColor(context, R.color.cw_amber)
            )
            setPadding(0, 2.dp(context), 0, 4.dp(context))
        })
        lrCard.addView(TextView(context).apply {
            text = "Import user-supplied Libretro cores (.so), ROM files, BIOS/system files, video/audio options, and hardware/touch controller profiles."
            typeface = fonts.bodyRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(inkMuted)
            setLineSpacing(2f.dpF(context), 1.15f)
        })
        val openLrBtn = TextView(context).apply {
            text = "Open Retro Gaming (Libretro L1)"
            contentDescription = "Open Retro Gaming (Libretro L1)"
            typeface = fonts.bodyBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(draft.accentColor)
            gravity = Gravity.CENTER
            minHeight = 48.dp(context)
            isClickable = true
            isFocusable = true
            background = SurfaceStyle.ripple(context, surfaceRaised, pressed, border, radiusDp = 10f)
            setOnClickListener {
                dlg.dismiss()
                onOpenLibretro()
            }
        }
        accentOutlineButtons.add(openLrBtn)
        lrCard.addView(
            openLrBtn,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 48.dp(context)).apply {
                topMargin = 10.dp(context)
            }
        )
        apiRuntimesBody.addView(
            lrCard,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = 8.dp(context)
            }
        )

        fun addPlannedRuntimeCard(title: String, summary: String, detail: String) {
            val cardBox = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = SurfaceStyle.rounded(context, surface, border, 1f, radiusDp = 12f)
                setPadding(12.dp(context), 10.dp(context), 12.dp(context), 10.dp(context))
            }
            cardBox.addView(TextView(context).apply {
                text = title
                typeface = fonts.bodyBold
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                setTextColor(ink)
            })
            cardBox.addView(TextView(context).apply {
                text = summary
                typeface = fonts.monoRegular
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTextColor(ContextCompat.getColor(context, R.color.cw_amber))
                setPadding(0, 2.dp(context), 0, 4.dp(context))
            })
            cardBox.addView(TextView(context).apply {
                text = detail
                typeface = fonts.bodyRegular
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTextColor(inkMuted)
                setLineSpacing(2f.dpF(context), 1.15f)
            })
            apiRuntimesBody.addView(
                cardBox,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = 8.dp(context)
                }
            )
        }


        apiRuntimesBody.addView(TextView(context).apply {
            text = "Registered engine adapters: ${EngineRegistry.adapters.joinToString(" · ") { it.displayName }}"
            typeface = fonts.monoRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setTextColor(inkMuted)
            setPadding(2.dp(context), 10.dp(context), 2.dp(context), 0)
        })

        val apiRuntimesSection = createDropdownSection(
            title = "API Runtimes",
            summaryView = runtimeSummary,
            trailingSwatch = null,
            bodyContent = apiRuntimesBody,
            bgColor = bg,
            borderColor = border,
            rippleColor = pressed,
            inkColor = ink,
            chevronColor = inkSecondary,
            initiallyExpanded = false
        )
        scrollContent.addView(
            apiRuntimesSection.card,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = 10.dp(context)
            }
        )

        // --- Dropdown 9: Statistics & Activity ---
        val statsSnap = GameStatsStore.snapshot(context)
        val statsSummary = TextView(context).apply {
            text = if (statsSnap.totalLaunches == 0) {
                "No play sessions recorded yet"
            } else {
                "${GameStatsStore.formatDuration(statsSnap.totalPlaytimeMs)} total · ${statsSnap.totalLaunches} launches"
            }
            typeface = fonts.bodyRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(if (statsSnap.totalLaunches > 0) ContextCompat.getColor(context, R.color.cw_emerald) else inkSecondary)
            setPadding(0, 2.dp(context), 0, 0)
        }
        val statsBody = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(12.dp(context), 10.dp(context), 12.dp(context), 12.dp(context))
        }
        if (statsSnap.totalLaunches == 0) {
            statsBody.addView(TextView(context).apply {
                text = "Launch a compatible GameMaker game to track real playtime, last played date, and session history. No simulated or placeholder stats are stored."
                typeface = fonts.bodyRegular
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(inkMuted)
                setLineSpacing(2f.dpF(context), 1.15f)
            })
        } else {
            statsBody.addView(TextView(context).apply {
                text = "Total playtime: ${GameStatsStore.formatDuration(statsSnap.totalPlaytimeMs)} across ${statsSnap.totalLaunches} sessions"
                typeface = fonts.bodyBold
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(ink)
                setPadding(0, 0, 0, 8.dp(context))
            })
            statsSnap.perGame.take(6).forEach { gs ->
                statsBody.addView(TextView(context).apply {
                    text = "${gs.gameTitle} · ${GameStatsStore.formatDuration(gs.totalPlaytimeMs)} (${gs.launchCount}×) · Last: ${GameStatsStore.formatTimestamp(gs.lastPlayedMs)}"
                    typeface = fonts.bodyRegular
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setTextColor(inkSecondary)
                    setPadding(0, 2.dp(context), 0, 2.dp(context))
                })
            }
            if (statsSnap.recentSessions.isNotEmpty()) {
                statsBody.addView(TextView(context).apply {
                    text = "Recent Sessions"
                    typeface = fonts.bodyBold
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setTextColor(ink)
                    setPadding(0, 10.dp(context), 0, 4.dp(context))
                })
                statsSnap.recentSessions.take(5).forEach { rec ->
                    statsBody.addView(TextView(context).apply {
                        text = "${rec.gameTitle} — ${GameStatsStore.formatDuration(rec.durationMs)} (${GameStatsStore.formatTimestamp(rec.startedAtMs)})"
                        typeface = fonts.monoRegular
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                        setTextColor(inkMuted)
                        setPadding(0, 2.dp(context), 0, 2.dp(context))
                    })
                }
            }
        }
        val statsSection = createDropdownSection(
            title = "Statistics & Activity",
            summaryView = statsSummary,
            trailingSwatch = null,
            bodyContent = statsBody,
            bgColor = bg,
            borderColor = border,
            rippleColor = pressed,
            inkColor = ink,
            chevronColor = inkSecondary,
            initiallyExpanded = false
        )
        scrollContent.addView(
            statsSection.card,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = 10.dp(context)
            }
        )

        // Signature text shifting strictly through Pansexual flag colors (#FF218C, #FFD800, #21B1FF)
        // Hard-edged color stops prevent linear interpolation from creating orange or green hues.
        val panPink = Color.parseColor("#FF218C")
        val panYellow = Color.parseColor("#FFD800")
        val panBlue = Color.parseColor("#21B1FF")
        val signatureColors = intArrayOf(
            panPink, panPink,
            panYellow, panYellow,
            panBlue, panBlue
        )
        val signaturePositions = floatArrayOf(
            0f, 0.333f,
            0.3334f, 0.666f,
            0.6664f, 1f
        )
        val signatureText = TextView(context).apply {
            text = "CyndyrAeternum was here."
            typeface = fonts.bodyBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            gravity = Gravity.CENTER
            minHeight = 48.dp(context)
            setPadding(16.dp(context), 12.dp(context), 16.dp(context), 12.dp(context))
            isClickable = true
            isFocusable = true
            background = SurfaceStyle.ripple(context, Color.TRANSPARENT, pressed, Color.TRANSPARENT, radiusDp = 10f)
            contentDescription = "CyndyrAeternum was here. Tap to open socials."
            setOnClickListener {
                try {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://guns.lol/Cyndyraeternum"))
                    context.startActivity(intent)
                } catch (_: Exception) {
                    Toast.makeText(context, "https://guns.lol/Cyndyraeternum", Toast.LENGTH_SHORT).show()
                }
            }
        }
        val gradientMatrix = android.graphics.Matrix()
        var signatureAnimator: android.animation.ValueAnimator? = null
        var signatureShader: android.graphics.LinearGradient? = null
        var shaderSpan = 0f

        fun ensureSignatureShader() {
            val w = signatureText.width.toFloat()
            if (w <= 0f) return
            if (signatureShader == null || shaderSpan != w) {
                shaderSpan = w
                signatureShader = android.graphics.LinearGradient(
                    0f, 0f, shaderSpan, 0f,
                    signatureColors,
                    signaturePositions,
                    android.graphics.Shader.TileMode.REPEAT
                )
                signatureText.paint.shader = signatureShader
            }
        }

        signatureText.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            ensureSignatureShader()
            signatureText.invalidate()
        }
        signatureText.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                signatureAnimator?.cancel()
                signatureAnimator = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 4200L
                    repeatCount = android.animation.ValueAnimator.INFINITE
                    repeatMode = android.animation.ValueAnimator.RESTART
                    interpolator = android.view.animation.LinearInterpolator()
                    addUpdateListener { anim ->
                        ensureSignatureShader()
                        val shader = signatureShader ?: return@addUpdateListener
                        val frac = anim.animatedValue as Float
                        gradientMatrix.setTranslate(frac * shaderSpan, 0f)
                        shader.setLocalMatrix(gradientMatrix)
                        signatureText.invalidate()
                    }
                    start()
                }
            }

            override fun onViewDetachedFromWindow(v: View) {
                signatureAnimator?.cancel()
                signatureAnimator = null
            }
        })
        scrollContent.addView(
            signatureText,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = 10.dp(context)
                bottomMargin = 4.dp(context)
            }
        )

        card.addView(
            MaxHeightScrollView(context, maxScrollHeight).apply {
                isVerticalScrollBarEnabled = false
                addView(scrollContent)
            },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        )

        // Bottom actions
        val actions = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 14.dp(context), 0, 0)
        }
        actions.addView(textBtn(context.getString(R.string.settings_reset), inkMuted, pressed) {
            savedOrReset = true
            onReset()
            dlg.dismiss()
        })
        actions.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
        actions.addView(textBtn(context.getString(R.string.settings_cancel), inkSecondary, pressed) {
            dlg.dismiss()
        })
        val saveBtn = TextView(context).apply {
            text = context.getString(R.string.settings_save)
            typeface = fonts.bodyBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(CrossworldsComponents.contrastTextOn(draft.accentColor))
            gravity = Gravity.CENTER
            minHeight = 48.dp(context)
            setPadding(20.dp(context), 0, 20.dp(context), 0)
            isClickable = true
            isFocusable = true
            background = SurfaceStyle.ripple(context, draft.accentColor, pressed, Color.TRANSPARENT, radiusDp = 10f)
            setOnClickListener {
                savedOrReset = true
                onSave(draft)
                dlg.dismiss()
            }
        }
        saveActionBtn = saveBtn
        accentFillButtons.add(saveBtn)
        actions.addView(
            saveBtn,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 48.dp(context)).apply {
                marginStart = 6.dp(context)
            }
        )
        card.addView(actions)

        outer.addView(
            card,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER)
        )

        updateBackgroundModeUi()
        updateMediaPreview()
        updateAccentPreview()
        updateHeaderSummaries()

        dlg.setContentView(outer)
        dlg.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        dlg.show()
    }

    fun updateDraftMedia(path: String, isGif: Boolean) {
        draft = draft.copy(
            bgMode = BackgroundMode.MEDIA,
            bgMediaPath = path,
            bgMediaIsGif = isGif
        )
        updateBackgroundModeUi()
        updateMediaPreview()
        updateHeaderSummaries()
        setSectionExpanded(bgSectionController, true)
    }

    fun isShowing(): Boolean = dialog?.isShowing == true

    fun updateStorageStatus(status: CrossworldsStorageStatus) {
        storagePanelRefresher?.invoke(status)
    }

    private fun createDropdownSection(
        title: String,
        summaryView: TextView,
        trailingSwatch: View?,
        bodyContent: LinearLayout,
        bgColor: Int,
        borderColor: Int,
        rippleColor: Int,
        inkColor: Int,
        chevronColor: Int,
        initiallyExpanded: Boolean,
        exclusiveGroup: MutableList<DropdownSection> = topLevelSections
    ): DropdownSection {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = SurfaceStyle.rounded(context, bgColor, borderColor, 1f, radiusDp = 12f)
            clipToOutline = true
        }

        val chevron = ImageView(context).apply {
            setImageResource(R.drawable.ic_chevron_down)
            setColorFilter(draft.accentColor)
            rotation = if (initiallyExpanded) 180f else 0f
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        dropdownChevrons.add(chevron)

        val divider = View(context).apply {
            setBackgroundColor(borderColor)
            visibility = if (initiallyExpanded) View.VISIBLE else View.GONE
        }

        bodyContent.visibility = if (initiallyExpanded) View.VISIBLE else View.GONE

        lateinit var section: DropdownSection

        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = 56.dp(context)
            isClickable = true
            isFocusable = true
            contentDescription = context.getString(R.string.cd_toggle_section, title)
            background = SurfaceStyle.ripple(context, Color.TRANSPARENT, rippleColor, Color.TRANSPARENT, radiusDp = 12f)
            setPadding(14.dp(context), 10.dp(context), 12.dp(context), 10.dp(context))
            setOnClickListener {
                setSectionExpanded(section, !section.expanded)
            }

            val textCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
            }
            textCol.addView(TextView(context).apply {
                text = title
                typeface = fonts.bodyBold
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                setTextColor(inkColor)
            })
            textCol.addView(summaryView)
            addView(textCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

            if (trailingSwatch != null) {
                addView(
                    trailingSwatch,
                    LinearLayout.LayoutParams(16.dp(context), 16.dp(context)).apply {
                        marginEnd = 10.dp(context)
                    }
                )
            }

            addView(chevron, LinearLayout.LayoutParams(20.dp(context), 20.dp(context)))
        }

        card.addView(header, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        card.addView(divider, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1.dp(context)))
        card.addView(bodyContent, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        section = DropdownSection(card, bodyContent, divider, chevron, initiallyExpanded, exclusiveGroup)
        exclusiveGroup.add(section)
        return section
    }

    private fun setSectionExpanded(section: DropdownSection, expand: Boolean) {
        val othersToCollapse = if (expand) {
            section.group.filter { it !== section && it.expanded }
        } else {
            emptyList()
        }
        if (section.expanded == expand && othersToCollapse.isEmpty()) return

        val transition = AutoTransition().apply { duration = 180L }
        TransitionManager.beginDelayedTransition(scrollContent, transition)

        othersToCollapse.forEach { other ->
            other.expanded = false
            other.divider.visibility = View.GONE
            other.body.visibility = View.GONE
            other.chevron.animate()
                .rotation(0f)
                .setDuration(180L)
                .start()
        }

        if (section.expanded != expand) {
            section.expanded = expand
            section.divider.visibility = if (expand) View.VISIBLE else View.GONE
            section.body.visibility = if (expand) View.VISIBLE else View.GONE
            section.chevron.animate()
                .rotation(if (expand) 180f else 0f)
                .setDuration(180L)
                .start()
        }
    }

    private fun createSwatchDot(color: Int, borderColor: Int): View = View(context).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
            setStroke(1.dp(context), borderColor)
        }
    }

    private fun updateSwatchDot(dot: View, color: Int) {
        (dot.background as? GradientDrawable)?.setColor(color)
    }

    private fun updateHeaderSummaries() {
        val isColor = draft.bgMode == BackgroundMode.COLOR
        if (isColor) {
            bgSummaryLabel.text = AppearanceMedia.formatHexRgba(draft.bgColor)
            bgSwatchDot.visibility = View.VISIBLE
            updateSwatchDot(bgSwatchDot, draft.bgColor)
        } else {
            bgSwatchDot.visibility = View.GONE
            bgSummaryLabel.text = context.getString(
                when {
                    draft.bgMediaPath.isNullOrBlank() -> R.string.settings_summary_no_media
                    draft.bgMediaIsGif -> R.string.settings_summary_gif
                    else -> R.string.settings_summary_image
                }
            )
        }
        accentSummaryLabel.text = AppearanceMedia.formatHexRgba(draft.accentColor)
        updateSwatchDot(accentSwatchDot, draft.accentColor)
    }

    private fun updateBackgroundModeUi() {
        val accent = draft.accentColor
        val accentDim = CrossworldsComponents.accentTint(accent, 46)
        val surfaceRaised = ContextCompat.getColor(context, R.color.cw_surface_raised)
        val border = ContextCompat.getColor(context, R.color.cw_border)
        val ink = ContextCompat.getColor(context, R.color.cw_ink)
        val inkSecondary = ContextCompat.getColor(context, R.color.cw_ink_secondary)

        val isColor = draft.bgMode == BackgroundMode.COLOR
        bgModeColorBtn.setTextColor(if (isColor) ink else inkSecondary)
        bgModeColorBtn.background = SurfaceStyle.rounded(
            context,
            if (isColor) accentDim else surfaceRaised,
            if (isColor) accent else border,
            if (isColor) 1.3f else 1f,
            radiusDp = 10f
        )
        bgModeMediaBtn.setTextColor(if (!isColor) ink else inkSecondary)
        bgModeMediaBtn.background = SurfaceStyle.rounded(
            context,
            if (!isColor) accentDim else surfaceRaised,
            if (!isColor) accent else border,
            if (!isColor) 1.3f else 1f,
            radiusDp = 10f
        )
        bgColorPanel.visibility = if (isColor) View.VISIBLE else View.GONE
        bgMediaPanel.visibility = if (!isColor) View.VISIBLE else View.GONE
    }

    private fun updateMediaPreview() {
        val path = draft.bgMediaPath
        if (!path.isNullOrBlank() && AppearanceMedia.renderBackgroundMedia(mediaPreviewImage, path, draft.bgMediaIsGif)) {
            mediaPreviewScrim.setBackgroundColor(Color.argb(draft.bgDimAlpha, 14, 16, 21))
            mediaStatusLabel.text = context.getString(
                if (draft.bgMediaIsGif) R.string.settings_media_gif else R.string.settings_media_image
            )
            mediaStatusLabel.background = SurfaceStyle.rounded(context, 0xAA0E1015.toInt(), Color.TRANSPARENT, 0f, radiusDp = 8f)
            mediaStatusLabel.setPadding(10.dp(context), 4.dp(context), 10.dp(context), 4.dp(context))
        } else {
            mediaPreviewImage.setImageDrawable(null)
            mediaPreviewScrim.setBackgroundColor(Color.TRANSPARENT)
            mediaStatusLabel.text = context.getString(R.string.settings_media_none)
            mediaStatusLabel.background = null
        }
    }

    private fun styleToggle(btn: TextView, active: Boolean) {
        val accent = draft.accentColor
        val surfaceRaised = ContextCompat.getColor(context, R.color.cw_surface_raised)
        val pressed = ContextCompat.getColor(context, R.color.cw_surface_pressed)
        val border = ContextCompat.getColor(context, R.color.cw_border)
        val inkSecondary = ContextCompat.getColor(context, R.color.cw_ink_secondary)
        btn.setTextColor(if (active) accent else inkSecondary)
        btn.background = SurfaceStyle.ripple(
            context,
            if (active) CrossworldsComponents.accentTint(accent, 42) else surfaceRaised,
            pressed,
            if (active) accent else border,
            radiusDp = 10f
        )
    }

    private fun updateAccentPreview() {
        val ink = ContextCompat.getColor(context, R.color.cw_ink)
        val pressed = ContextCompat.getColor(context, R.color.cw_surface_pressed)
        val surfaceRaised = ContextCompat.getColor(context, R.color.cw_surface_raised)
        val border = ContextCompat.getColor(context, R.color.cw_border)
        val p1 = context.getString(R.string.logo_word_primary)
        val p2 = context.getString(R.string.logo_word_secondary)
        accentPreviewText.text = SpannableStringBuilder().apply {
            append(p1)
            setSpan(ForegroundColorSpan(ink), 0, p1.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            val s = length
            append(p2)
            setSpan(ForegroundColorSpan(draft.accentColor), s, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        val accent = draft.accentColor
        val onAccent = CrossworldsComponents.contrastTextOn(accent)
        val subtleAccentBorder = CrossworldsComponents.accentTint(accent, 115)
        accentFillButtons.forEach { btn ->
            btn.setTextColor(onAccent)
            btn.background = SurfaceStyle.ripple(context, accent, pressed, Color.TRANSPARENT, radiusDp = 10f)
        }
        accentOutlineButtons.forEach { btn ->
            btn.setTextColor(accent)
            btn.background = SurfaceStyle.ripple(context, surfaceRaised, pressed, subtleAccentBorder.takeIf { Color.alpha(accent) > 0 } ?: border, radiusDp = 10f)
        }
        themedSeekBars.forEach { bar ->
            bar.progressTintList = ColorStateList.valueOf(accent)
            bar.thumbTintList = ColorStateList.valueOf(accent)
        }
        dropdownChevrons.forEach { icon ->
            icon.setColorFilter(accent)
        }
        accentRefreshers.forEach { it() }
        updateBackgroundModeUi()
    }

    private class RgbaControls(
        val root: LinearLayout,
        val setColor: (Int) -> Unit
    )

    private fun buildRgbaControls(
        initialColor: Int,
        presets: List<Int>,
        onChanged: (Int) -> Unit
    ): RgbaControls {
        val border = ContextCompat.getColor(context, R.color.cw_border)
        val ink = ContextCompat.getColor(context, R.color.cw_ink)
        val inkSecondary = ContextCompat.getColor(context, R.color.cw_ink_secondary)
        val inkMuted = ContextCompat.getColor(context, R.color.cw_ink_muted)

        var r = Color.red(initialColor)
        var g = Color.green(initialColor)
        var b = Color.blue(initialColor)
        var a = Color.alpha(initialColor)
        var suppressCallback = false

        val root = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

        // Swatch + RGBA readout row
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, 8.dp(context))
        }
        val swatchFrame = FrameLayout(context).apply {
            background = SurfaceStyle.rounded(context, Color.TRANSPARENT, border, 1f, radiusDp = 8f)
            clipToOutline = true
        }
        val checker = CheckerSwatchView(context).apply { swatchColor = initialColor }
        swatchFrame.addView(checker, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        header.addView(swatchFrame, LinearLayout.LayoutParams(44.dp(context), 34.dp(context)))

        val readoutCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(12.dp(context), 0, 0, 0)
        }
        val rgbaText = TextView(context).apply {
            text = AppearanceMedia.formatRgba(initialColor)
            typeface = fonts.bodyMedium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(ink)
        }
        val hexText = TextView(context).apply {
            text = AppearanceMedia.formatHexRgba(initialColor)
            typeface = fonts.monoRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setTextColor(inkMuted)
        }
        readoutCol.addView(rgbaText)
        readoutCol.addView(hexText)
        header.addView(readoutCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(header)

        val bars = mutableListOf<SeekBar>()
        val valLabels = mutableListOf<TextView>()

        fun notifyColor() {
            val c = Color.argb(a, r, g, b)
            checker.swatchColor = c
            rgbaText.text = AppearanceMedia.formatRgba(c)
            hexText.text = AppearanceMedia.formatHexRgba(c)
            if (!suppressCallback) onChanged(c)
        }

        val channels = listOf(
            Triple("R", r, Color.rgb(239, 108, 108)),
            Triple("G", g, Color.rgb(86, 211, 146)),
            Triple("B", b, Color.rgb(96, 165, 250)),
            Triple("A", a, inkSecondary)
        )
        channels.forEachIndexed { idx, (label, value, tint) ->
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            row.addView(
                TextView(context).apply {
                    text = label
                    typeface = fonts.monoBold
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    setTextColor(tint)
                    gravity = Gravity.CENTER
                },
                LinearLayout.LayoutParams(20.dp(context), LinearLayout.LayoutParams.WRAP_CONTENT)
            )
            val valLabel = TextView(context).apply {
                text = value.toString()
                typeface = fonts.monoRegular
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTextColor(inkSecondary)
                gravity = Gravity.END
            }
            valLabels.add(valLabel)

            val bar = SeekBar(context).apply {
                max = 255
                progress = value
                progressTintList = ColorStateList.valueOf(tint)
                thumbTintList = ColorStateList.valueOf(ink)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                        when (idx) {
                            0 -> r = progress
                            1 -> g = progress
                            2 -> b = progress
                            3 -> a = progress
                        }
                        valLabel.text = progress.toString()
                        notifyColor()
                    }
                    override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                    override fun onStopTrackingTouch(seekBar: SeekBar?) {}
                })
            }
            bars.add(bar)
            row.addView(bar, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(valLabel, LinearLayout.LayoutParams(34.dp(context), LinearLayout.LayoutParams.WRAP_CONTENT))
            root.addView(row)
        }

        // Preset color dots (48dp touch targets)
        val presetRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 4.dp(context), 0, 0)
        }
        presets.forEach { presetColor ->
            presetRow.addView(
                FrameLayout(context).apply {
                    isClickable = true
                    isFocusable = true
                    contentDescription = AppearanceMedia.formatHexRgba(presetColor)
                    setOnClickListener {
                        suppressCallback = true
                        r = Color.red(presetColor)
                        g = Color.green(presetColor)
                        b = Color.blue(presetColor)
                        a = Color.alpha(presetColor)
                        bars[0].progress = r
                        bars[1].progress = g
                        bars[2].progress = b
                        bars[3].progress = a
                        valLabels[0].text = r.toString()
                        valLabels[1].text = g.toString()
                        valLabels[2].text = b.toString()
                        valLabels[3].text = a.toString()
                        suppressCallback = false
                        notifyColor()
                    }
                    addView(
                        View(context).apply {
                            background = GradientDrawable().apply {
                                shape = GradientDrawable.OVAL
                                setColor(presetColor)
                                setStroke(1.dp(context), border)
                            }
                        },
                        FrameLayout.LayoutParams(24.dp(context), 24.dp(context), Gravity.CENTER)
                    )
                },
                LinearLayout.LayoutParams(0, 48.dp(context), 1f)
            )
        }
        root.addView(presetRow)

        val applyColor: (Int) -> Unit = { presetColor ->
            suppressCallback = true
            r = Color.red(presetColor)
            g = Color.green(presetColor)
            b = Color.blue(presetColor)
            a = Color.alpha(presetColor)
            bars[0].progress = r
            bars[1].progress = g
            bars[2].progress = b
            bars[3].progress = a
            valLabels[0].text = r.toString()
            valLabels[1].text = g.toString()
            valLabels[2].text = b.toString()
            valLabels[3].text = a.toString()
            suppressCallback = false
            notifyColor()
        }
        return RgbaControls(root, applyColor)
    }

    private fun modeTabButton(label: String, onClick: () -> Unit): TextView = TextView(context).apply {
        text = label
        typeface = fonts.bodyBold
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        gravity = Gravity.CENTER
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
    }

    private fun textBtn(label: String, color: Int, ripple: Int, onClick: () -> Unit): TextView =
        TextView(context).apply {
            text = label
            typeface = fonts.bodyMedium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(color)
            gravity = Gravity.CENTER
            minHeight = 48.dp(context)
            setPadding(12.dp(context), 0, 12.dp(context), 0)
            isClickable = true
            isFocusable = true
            background = SurfaceStyle.ripple(context, Color.TRANSPARENT, ripple, Color.TRANSPARENT, radiusDp = 10f)
            setOnClickListener { onClick() }
        }
}
