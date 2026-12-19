package com.cyndyr.crossworlds.ui

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.PorterDuff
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

/**
 * Chamfered dark hardware modal for customizing hero and per-game icons:
 * - 9 built-in geometric vector emblems (plus orbital portal emblem)
 * - 6 restrained hardware accent tint swatches
 * - Custom photo import via zero-permission Android Photo Picker
 */
internal class IconEditorDialog(
    private val context: Context,
    private val fonts: CwFonts,
    private val subjectTitle: String,
    private val initialSpec: IconSpec,
    private val onPickPhoto: (currentDraft: IconSpec) -> Unit,
    private val onApply: (IconSpec) -> Unit,
    private val onReset: () -> Unit
) {
    private var dialog: Dialog? = null
    private var draft: IconSpec = initialSpec
    private var pendingPhotoPreview: ImageView? = null
    private var photoStatusText: TextView? = null
    private val presetTiles = mutableMapOf<String, FrameLayout>()
    private val tintSwatches = mutableMapOf<String, FrameLayout>()
    private var previewBorderView: FrameLayout? = null

    fun show() {
        val dlg = Dialog(context).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        }
        dialog = dlg

        val surface = ContextCompat.getColor(context, R.color.cw_surface)
        val surfaceRaised = ContextCompat.getColor(context, R.color.cw_surface_raised)
        val border = ContextCompat.getColor(context, R.color.cw_border)
        val borderStrong = ContextCompat.getColor(context, R.color.cw_border_strong)
        val pressed = ContextCompat.getColor(context, R.color.cw_surface_pressed)
        val accent = ContextCompat.getColor(context, R.color.cw_accent)
        val ink = ContextCompat.getColor(context, R.color.cw_ink)
        val inkSecondary = ContextCompat.getColor(context, R.color.cw_ink_secondary)
        val inkMuted = ContextCompat.getColor(context, R.color.cw_ink_muted)

        val outer = FrameLayout(context).apply {
            setPadding(18.dp(context), 18.dp(context), 18.dp(context), 18.dp(context))
        }

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = ChamferedDrawable(
                fillColor = surface,
                strokeColor = borderStrong,
                strokeWidthPx = 1.2f.dpF(context),
                cutTopRightPx = 14f.dpF(context),
                cutBottomLeftPx = 12f.dpF(context),
                leftAccentColor = accent,
                leftAccentWidthPx = 3f.dpF(context)
            )
            setPadding(20.dp(context), 18.dp(context), 20.dp(context), 18.dp(context))
        }

        // Header
        card.addView(TextView(context).apply {
            text = context.getString(R.string.icon_editor_title)
            typeface = fonts.orbitronBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTextColor(ink)
            letterSpacing = 0.08f
        })
        card.addView(TextView(context).apply {
            text = subjectTitle.uppercase()
            typeface = fonts.monoRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            setTextColor(accent)
            letterSpacing = 0.12f
            setPadding(0, 2.dp(context), 0, 14.dp(context))
        })

        // Live preview tile row
        val previewRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ChamferedDrawable(
                fillColor = ContextCompat.getColor(context, R.color.cw_bg),
                strokeColor = border,
                strokeWidthPx = 1f.dpF(context),
                cutTopRightPx = 8f.dpF(context),
                cutBottomLeftPx = 6f.dpF(context)
            )
            setPadding(12.dp(context), 12.dp(context), 12.dp(context), 12.dp(context))
        }

        val previewFrame = FrameLayout(context).apply {
            background = ChamferedDrawable(
                fillColor = surfaceRaised,
                strokeColor = accent,
                strokeWidthPx = 1.2f.dpF(context),
                cutTopRightPx = 8f.dpF(context)
            )
        }
        previewBorderView = previewFrame

        val previewImg = ImageView(context)
        pendingPhotoPreview = previewImg
        previewFrame.addView(
            previewImg,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        previewRow.addView(previewFrame, LinearLayout.LayoutParams(64.dp(context), 64.dp(context)))

        val previewMeta = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(14.dp(context), 0, 0, 0)
        }
        val statusView = TextView(context).apply {
            typeface = fonts.orbitronSemi
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(ink)
            letterSpacing = 0.08f
        }
        photoStatusText = statusView
        previewMeta.addView(statusView)

        // Photo Picker button (zero-permission)
        val pickPhotoBtn = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            minimumHeight = 48.dp(context)
            setPadding(10.dp(context), 0, 12.dp(context), 0)
            background = ChamferedDrawable.ripple(
                context = context,
                fillColor = surfaceRaised,
                strokeColor = borderStrong,
                rippleColor = pressed,
                cutPx = 6f.dpF(context)
            )
            setOnClickListener {
                onPickPhoto(draft)
            }
            addView(
                ImageView(context).apply {
                    setImageResource(R.drawable.ic_photo)
                    setColorFilter(accent, PorterDuff.Mode.SRC_IN)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                },
                LinearLayout.LayoutParams(16.dp(context), 16.dp(context))
            )
            addView(TextView(context).apply {
                text = context.getString(R.string.icon_editor_pick_photo)
                typeface = fonts.monoBold
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
                setTextColor(ink)
                letterSpacing = 0.08f
                setPadding(7.dp(context), 0, 0, 0)
            })
        }
        previewMeta.addView(
            pickPhotoBtn,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = 8.dp(context)
            }
        )
        previewRow.addView(previewMeta, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(previewRow)

        // Scrollable controls for compact phones
        val scroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
        }
        val controls = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 14.dp(context), 0, 10.dp(context))
        }

        // Section: Preset Glyphs (3 columns x 3 rows)
        controls.addView(labelView(context.getString(R.string.icon_editor_label_preset), inkMuted))
        IconCatalog.presets.chunked(3).forEachIndexed { rowIdx, chunk ->
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            chunk.forEachIndexed { colIdx, preset ->
                val tile = FrameLayout(context).apply {
                    isClickable = true
                    isFocusable = true
                    minimumHeight = 56.dp(context)
                    contentDescription = preset.label
                    setOnClickListener {
                        draft = draft.copy(presetId = preset.id, customImagePath = null)
                        refreshSelection()
                    }
                    val innerCol = LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER
                        setPadding(4.dp(context), 8.dp(context), 4.dp(context), 8.dp(context))
                    }
                    innerCol.addView(
                        ImageView(context).apply {
                            setImageResource(preset.drawableRes)
                            if (preset.tintable) {
                                setColorFilter(ink, PorterDuff.Mode.SRC_IN)
                            }
                            scaleType = ImageView.ScaleType.FIT_CENTER
                            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                        },
                        LinearLayout.LayoutParams(24.dp(context), 24.dp(context))
                    )
                    innerCol.addView(TextView(context).apply {
                        text = preset.label
                        typeface = fonts.monoMedium
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 8f)
                        setTextColor(inkSecondary)
                        letterSpacing = 0.08f
                        setPadding(0, 4.dp(context), 0, 0)
                    })
                    addView(
                        innerCol,
                        FrameLayout.LayoutParams(
                            FrameLayout.LayoutParams.MATCH_PARENT,
                            FrameLayout.LayoutParams.WRAP_CONTENT,
                            Gravity.CENTER
                        )
                    )
                }
                presetTiles[preset.id] = tile
                row.addView(
                    tile,
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (colIdx > 0) marginStart = 8.dp(context)
                    }
                )
            }
            controls.addView(
                row,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = if (rowIdx == 0) 8.dp(context) else 8.dp(context)
                }
            )
        }

        // Section: Accent Tint Swatches (48dp touch targets!)
        controls.addView(
            labelView(context.getString(R.string.icon_editor_label_tint), inkMuted).apply {
                setPadding(0, 16.dp(context), 0, 6.dp(context))
            }
        )
        val swatchRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        IconCatalog.tints.forEach { tint ->
            val colorInt = IconCatalog.parseColorSafe(tint.hex)
            val swatchHolder = FrameLayout(context).apply {
                isClickable = true
                isFocusable = true
                contentDescription = tint.label
                setOnClickListener {
                    draft = draft.copy(tintHex = tint.hex)
                    refreshSelection()
                }
                val dot = View(context).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(colorInt)
                    }
                }
                addView(
                    dot,
                    FrameLayout.LayoutParams(24.dp(context), 24.dp(context), Gravity.CENTER)
                )
            }
            tintSwatches[tint.hex] = swatchHolder
            swatchRow.addView(
                swatchHolder,
                LinearLayout.LayoutParams(0, 48.dp(context), 1f)
            )
        }
        controls.addView(swatchRow)

        scroll.addView(controls)
        card.addView(
            scroll,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        // Bottom actions row
        val actions = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 10.dp(context), 0, 0)
        }

        val resetBtn = TextView(context).apply {
            text = context.getString(R.string.icon_editor_reset)
            typeface = fonts.monoBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            setTextColor(inkMuted)
            letterSpacing = 0.08f
            gravity = Gravity.CENTER
            minHeight = 48.dp(context)
            setPadding(10.dp(context), 0, 10.dp(context), 0)
            isClickable = true
            isFocusable = true
            background = ChamferedDrawable.ripple(context, 0, 0, pressed, cutPx = 4f.dpF(context))
            setOnClickListener {
                onReset()
                dlg.dismiss()
            }
        }
        actions.addView(resetBtn)

        actions.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))

        val cancelBtn = TextView(context).apply {
            text = context.getString(R.string.icon_editor_cancel)
            typeface = fonts.monoBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            setTextColor(inkSecondary)
            letterSpacing = 0.08f
            gravity = Gravity.CENTER
            minHeight = 48.dp(context)
            setPadding(14.dp(context), 0, 14.dp(context), 0)
            isClickable = true
            isFocusable = true
            background = ChamferedDrawable.ripple(context, 0, 0, pressed, cutPx = 4f.dpF(context))
            setOnClickListener { dlg.dismiss() }
        }
        actions.addView(cancelBtn)

        val applyBtn = TextView(context).apply {
            text = context.getString(R.string.icon_editor_apply)
            typeface = fonts.orbitronBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setTextColor(ContextCompat.getColor(context, R.color.cw_bg))
            letterSpacing = 0.1f
            gravity = Gravity.CENTER
            minHeight = 48.dp(context)
            setPadding(18.dp(context), 0, 18.dp(context), 0)
            isClickable = true
            isFocusable = true
            background = ChamferedDrawable.ripple(
                context = context,
                fillColor = accent,
                strokeColor = accent,
                rippleColor = ContextCompat.getColor(context, R.color.cw_accent_bright),
                cutPx = 7f.dpF(context)
            )
            setOnClickListener {
                onApply(draft)
                dlg.dismiss()
            }
        }
        actions.addView(
            applyBtn,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = 6.dp(context)
            }
        )

        card.addView(actions)
        outer.addView(
            card,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        )

        refreshSelection()

        dlg.setContentView(outer)
        dlg.window?.setLayout(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        dlg.show()
    }

    fun updateDraftCustomImage(imagePath: String) {
        draft = draft.copy(customImagePath = imagePath)
        refreshSelection()
    }

    fun isShowing(): Boolean = dialog?.isShowing == true

    private fun refreshSelection() {
        val surfaceRaised = ContextCompat.getColor(context, R.color.cw_surface_raised)
        val border = ContextCompat.getColor(context, R.color.cw_border)
        val accentDim = ContextCompat.getColor(context, R.color.cw_accent_dim)
        val tintColor = IconCatalog.parseColorSafe(draft.tintHex)

        pendingPhotoPreview?.let { img ->
            draft.applyTo(img, padPx = 14.dp(context))
        }
        previewBorderView?.background = ChamferedDrawable(
            fillColor = surfaceRaised,
            strokeColor = tintColor,
            strokeWidthPx = 1.4f.dpF(context),
            cutTopRightPx = 8f.dpF(context)
        )

        photoStatusText?.text = if (!draft.customImagePath.isNullOrBlank()) {
            context.getString(R.string.icon_editor_custom_active)
        } else {
            IconCatalog.presetById(draft.presetId).label
        }

        val hasCustomImage = !draft.customImagePath.isNullOrBlank()
        presetTiles.forEach { (id, tile) ->
            val selected = !hasCustomImage && draft.presetId == id
            tile.background = ChamferedDrawable(
                fillColor = if (selected) accentDim else surfaceRaised,
                strokeColor = if (selected) tintColor else border,
                strokeWidthPx = if (selected) 1.5f.dpF(context) else 1f.dpF(context),
                cutTopRightPx = 6f.dpF(context)
            )
        }

        tintSwatches.forEach { (hex, holder) ->
            val selected = draft.tintHex.equals(hex, ignoreCase = true)
            holder.background = if (selected) {
                GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.TRANSPARENT)
                    setStroke(2.dp(context), IconCatalog.parseColorSafe(hex))
                }
            } else {
                null
            }
        }
    }

    private fun labelView(text: String, color: Int): TextView = TextView(context).apply {
        this.text = text
        typeface = fonts.monoBold
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
        setTextColor(color)
        letterSpacing = 0.14f
    }
}
