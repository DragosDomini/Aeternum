package com.cyndyr.crossworlds.ui

import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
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
import androidx.core.content.ContextCompat
import com.cyndyr.crossworlds.R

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

    private class DropdownSection(
        val card: LinearLayout,
        val body: LinearLayout,
        val divider: View,
        val chevron: ImageView,
        var expanded: Boolean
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
        val accent = ContextCompat.getColor(context, R.color.cw_accent)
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
        mediaBtnRow.addView(
            TextView(context).apply {
                text = context.getString(R.string.settings_pick_media)
                typeface = fonts.bodyBold
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTextColor(bg)
                gravity = Gravity.CENTER
                minHeight = 48.dp(context)
                setPadding(14.dp(context), 0, 14.dp(context), 0)
                isClickable = true
                isFocusable = true
                background = SurfaceStyle.ripple(context, accent, ContextCompat.getColor(context, R.color.cw_accent_bright), Color.TRANSPARENT, radiusDp = 10f)
                setOnClickListener { onPickBackgroundMedia() }
            },
            LinearLayout.LayoutParams(0, 48.dp(context), 1f)
        )
        mediaBtnRow.addView(
            TextView(context).apply {
                text = context.getString(R.string.settings_clear_media)
                typeface = fonts.bodyMedium
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(inkSecondary)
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
            },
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

        bgMediaPanel.addView(SeekBar(context).apply {
            max = 230
            progress = draft.bgDimAlpha
            progressTintList = ColorStateList.valueOf(accent)
            thumbTintList = ColorStateList.valueOf(ink)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    draft = draft.copy(bgDimAlpha = progress)
                    dimValueLabel.text = "${(progress * 100) / 230}%"
                    mediaPreviewScrim.setBackgroundColor(Color.argb(progress, 14, 16, 21))
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        })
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

        accentPreviewText = TextView(context).apply {
            typeface = fonts.orbitronBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            letterSpacing = 0.06f
            gravity = Gravity.CENTER
            setPadding(0, 2.dp(context), 0, 10.dp(context))
        }
        accentBody.addView(accentPreviewText)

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

        // --- Dropdown 3: SteamGridDB ---
        val apiSummary = TextView(context).apply {
            text = context.getString(
                if (hasApiKey) R.string.settings_summary_key_saved else R.string.settings_summary_key_missing
            )
            typeface = fonts.bodyRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(
                ContextCompat.getColor(
                    context,
                    if (hasApiKey) R.color.cw_emerald else R.color.cw_ink_secondary
                )
            )
            setPadding(0, 2.dp(context), 0, 0)
        }
        val apiBody = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(14.dp(context), 10.dp(context), 10.dp(context), 10.dp(context))
        }
        apiBody.addView(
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
        apiBody.addView(TextView(context).apply {
            text = context.getString(R.string.settings_api_manage)
            typeface = fonts.bodyMedium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(ink)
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
        backupBtnRow.addView(
            TextView(context).apply {
                text = context.getString(R.string.settings_backup_export)
                typeface = fonts.bodyBold
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTextColor(bg)
                gravity = Gravity.CENTER
                minHeight = 48.dp(context)
                setPadding(14.dp(context), 0, 14.dp(context), 0)
                isClickable = true
                isFocusable = true
                background = SurfaceStyle.ripple(
                    context,
                    accent,
                    ContextCompat.getColor(context, R.color.cw_accent_bright),
                    Color.TRANSPARENT,
                    radiusDp = 10f
                )
                setOnClickListener {
                    val snapshot = draft
                    onExportBackup(snapshot)
                }
            },
            LinearLayout.LayoutParams(0, 48.dp(context), 1f)
        )
        backupBtnRow.addView(
            TextView(context).apply {
                text = context.getString(R.string.settings_backup_restore)
                typeface = fonts.bodyMedium
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTextColor(ink)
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
            },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 48.dp(context)).apply {
                marginStart = 8.dp(context)
            }
        )
        backupBody.addView(backupBtnRow)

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
        actions.addView(
            TextView(context).apply {
                text = context.getString(R.string.settings_save)
                typeface = fonts.bodyBold
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTextColor(bg)
                gravity = Gravity.CENTER
                minHeight = 48.dp(context)
                setPadding(20.dp(context), 0, 20.dp(context), 0)
                isClickable = true
                isFocusable = true
                background = SurfaceStyle.ripple(
                    context,
                    accent,
                    ContextCompat.getColor(context, R.color.cw_accent_bright),
                    Color.TRANSPARENT,
                    radiusDp = 10f
                )
                setOnClickListener {
                    savedOrReset = true
                    onSave(draft)
                    dlg.dismiss()
                }
            },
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
        initiallyExpanded: Boolean
    ): DropdownSection {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = SurfaceStyle.rounded(context, bgColor, borderColor, 1f, radiusDp = 12f)
            clipToOutline = true
        }

        val chevron = ImageView(context).apply {
            setImageResource(R.drawable.ic_chevron_down)
            setColorFilter(chevronColor)
            rotation = if (initiallyExpanded) 180f else 0f
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }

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

        section = DropdownSection(card, bodyContent, divider, chevron, initiallyExpanded)
        return section
    }

    private fun setSectionExpanded(section: DropdownSection, expand: Boolean) {
        if (section.expanded == expand) return
        section.expanded = expand
        val transition = AutoTransition().apply { duration = 180L }
        TransitionManager.beginDelayedTransition(scrollContent, transition)
        section.divider.visibility = if (expand) View.VISIBLE else View.GONE
        section.body.visibility = if (expand) View.VISIBLE else View.GONE
        section.chevron.animate()
            .rotation(if (expand) 180f else 0f)
            .setDuration(180L)
            .start()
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
        val accent = ContextCompat.getColor(context, R.color.cw_accent)
        val accentDim = ContextCompat.getColor(context, R.color.cw_accent_dim)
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

    private fun updateAccentPreview() {
        val ink = ContextCompat.getColor(context, R.color.cw_ink)
        val p1 = context.getString(R.string.logo_word_primary)
        val p2 = context.getString(R.string.logo_word_secondary)
        accentPreviewText.text = SpannableStringBuilder().apply {
            append(p1)
            setSpan(ForegroundColorSpan(ink), 0, p1.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            val s = length
            append(p2)
            setSpan(ForegroundColorSpan(draft.accentColor), s, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private class RgbaControls(val root: LinearLayout)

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

        return RgbaControls(root)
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
