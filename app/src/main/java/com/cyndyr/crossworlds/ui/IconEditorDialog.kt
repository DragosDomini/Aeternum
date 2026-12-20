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
 * Clean dark modal dialog for customizing hero and per-game icons:
 * presets, color tints, gallery upload, and SteamGridDB artwork browser.
 */
internal class IconEditorDialog(
    private val context: Context,
    private val fonts: CwFonts,
    private val subjectTitle: String,
    private val initialSpec: IconSpec,
    private val accentColor: Int? = null,
    private val onPickPhoto: (currentDraft: IconSpec) -> Unit,
    private val onFetchSteamGridDb: () -> Unit,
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
    private var previewMaskRadiusDp: Float = 14f
    private val maskButtons = mutableMapOf<String, TextView>()

    fun show() {
        val dlg = Dialog(context).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        }
        dialog = dlg

        val surface = ContextCompat.getColor(context, R.color.cw_surface)
        val surfaceRaised = ContextCompat.getColor(context, R.color.cw_surface_raised)
        val border = ContextCompat.getColor(context, R.color.cw_border)
        val pressed = ContextCompat.getColor(context, R.color.cw_surface_pressed)
        val accent = accentColor ?: ContextCompat.getColor(context, R.color.cw_accent)
        val ink = ContextCompat.getColor(context, R.color.cw_ink)
        val inkSecondary = ContextCompat.getColor(context, R.color.cw_ink_secondary)
        val inkMuted = ContextCompat.getColor(context, R.color.cw_ink_muted)

        val outer = FrameLayout(context).apply {
            setPadding(20.dp(context), 20.dp(context), 20.dp(context), 20.dp(context))
        }

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = SurfaceStyle.rounded(context, surface, border, 1f, radiusDp = 18f)
            setPadding(20.dp(context), 20.dp(context), 20.dp(context), 16.dp(context))
        }

        // Header
        card.addView(TextView(context).apply {
            text = context.getString(R.string.icon_editor_title)
            typeface = fonts.bodyBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setTextColor(ink)
        })
        card.addView(TextView(context).apply {
            text = subjectTitle
            typeface = fonts.bodyRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(inkSecondary)
            setPadding(0, 2.dp(context), 0, 16.dp(context))
        })

        // Preview + source buttons
        val previewRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, 16.dp(context))
        }

        val previewFrame = FrameLayout(context).apply {
            background = SurfaceStyle.rounded(context, surfaceRaised, border, 1f, radiusDp = 14f)
            clipToOutline = true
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
        previewRow.addView(previewFrame, LinearLayout.LayoutParams(68.dp(context), 68.dp(context)))

        val previewMeta = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(14.dp(context), 0, 0, 0)
        }
        val statusView = TextView(context).apply {
            typeface = fonts.bodyMedium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(ink)
        }
        photoStatusText = statusView
        previewMeta.addView(statusView)

        val btnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 8.dp(context), 0, 0)
        }

        btnRow.addView(actionChip(
            label = context.getString(R.string.icon_editor_pick_photo),
            fill = surfaceRaised,
            stroke = border,
            textColor = ink,
            ripple = pressed
        ) {
            onPickPhoto(draft)
        })

        btnRow.addView(
            actionChip(
                label = context.getString(R.string.icon_editor_fetch_sgdb),
                fill = CrossworldsComponents.accentTint(accent, 46),
                stroke = accent,
                textColor = accent,
                ripple = pressed
            ) {
                dlg.dismiss()
                onFetchSteamGridDb()
            }.apply {
                contentDescription = context.getString(R.string.cd_fetch_sgdb)
            },
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = 8.dp(context)
            }
        )
        previewMeta.addView(btnRow)
        previewRow.addView(previewMeta, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(previewRow)

        val scroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
        }
        val controls = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, 10.dp(context))
        }

        // Preset glyphs (3x3)
        controls.addView(sectionLabel(context.getString(R.string.icon_editor_label_preset), inkSecondary))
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
                    addView(
                        ImageView(context).apply {
                            setImageResource(preset.drawableRes)
                            if (preset.tintable) {
                                setColorFilter(accent, PorterDuff.Mode.SRC_IN)
                            }
                            scaleType = ImageView.ScaleType.FIT_CENTER
                            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                        },
                        FrameLayout.LayoutParams(26.dp(context), 26.dp(context), Gravity.CENTER)
                    )
                }
                presetTiles[preset.id] = tile
                row.addView(
                    tile,
                    LinearLayout.LayoutParams(0, 56.dp(context), 1f).apply {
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

        // Color swatches
        controls.addView(
            sectionLabel(context.getString(R.string.icon_editor_label_tint), inkSecondary).apply {
                setPadding(0, 16.dp(context), 0, 6.dp(context))
            }
        )
        val swatchRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        IconCatalog.tints.forEach { tint ->
            val colorInt = IconCatalog.parseColorSafe(tint.hex)
            val holder = FrameLayout(context).apply {
                isClickable = true
                isFocusable = true
                contentDescription = tint.label
                setOnClickListener {
                    draft = draft.copy(tintHex = tint.hex)
                    refreshSelection()
                }
                addView(
                    View(context).apply {
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(colorInt)
                        }
                    },
                    FrameLayout.LayoutParams(24.dp(context), 24.dp(context), Gravity.CENTER)
                )
            }
            tintSwatches[tint.hex] = holder
            swatchRow.addView(holder, LinearLayout.LayoutParams(0, 48.dp(context), 1f))
        }
        controls.addView(swatchRow)

        // Adaptive icon mask preview switcher
        controls.addView(
            sectionLabel("Adaptive mask preview", inkSecondary).apply {
                setPadding(0, 12.dp(context), 0, 6.dp(context))
            }
        )
        val maskRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        listOf("Rounded" to 14f, "Squircle" to 22f, "Circle" to 34f).forEachIndexed { idx, (label, rad) ->
            val btn = actionChip(
                label = label,
                fill = surfaceRaised,
                stroke = border,
                textColor = inkSecondary,
                ripple = pressed
            ) {
                previewMaskRadiusDp = rad
                refreshSelection()
            }
            maskButtons[label] = btn
            maskRow.addView(
                btn,
                LinearLayout.LayoutParams(0, 48.dp(context), 1f).apply {
                    if (idx > 0) marginStart = 6.dp(context)
                }
            )
        }
        controls.addView(maskRow)
        controls.addView(TextView(context).apply {
            text = "Preview shows how this icon fits Android launcher shapes. Home-screen icon changes depend on your launcher."
            typeface = fonts.bodyRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(inkMuted)
            setPadding(2.dp(context), 6.dp(context), 2.dp(context), 0)
        })

        scroll.addView(controls)
        card.addView(
            scroll,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        // Footer buttons
        val actions = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 8.dp(context), 0, 0)
        }

        actions.addView(textButton(context.getString(R.string.icon_editor_reset), inkMuted, pressed) {
            onReset()
            dlg.dismiss()
        })

        actions.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))

        actions.addView(textButton(context.getString(R.string.icon_editor_cancel), inkSecondary, pressed) {
            dlg.dismiss()
        })

        val saveBtn = TextView(context).apply {
            text = context.getString(R.string.icon_editor_apply)
            typeface = fonts.bodyBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(CrossworldsComponents.contrastTextOn(accent))
            gravity = Gravity.CENTER
            minHeight = 48.dp(context)
            setPadding(20.dp(context), 0, 20.dp(context), 0)
            isClickable = true
            isFocusable = true
            background = SurfaceStyle.ripple(
                context,
                accent,
                pressed,
                Color.TRANSPARENT,
                radiusDp = 10f
            )
            setOnClickListener {
                onApply(draft)
                dlg.dismiss()
            }
        }
        actions.addView(
            saveBtn,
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
        val effAccent = accentColor ?: ContextCompat.getColor(context, R.color.cw_accent)
        val accentDim = CrossworldsComponents.accentTint(effAccent, 46)
        val tintColor = IconCatalog.parseColorSafe(draft.tintHex)

        pendingPhotoPreview?.let { img ->
            draft.applyTo(img, padPx = 14.dp(context))
        }
        previewBorderView?.background = SurfaceStyle.rounded(context, surfaceRaised, tintColor, 1.5f, radiusDp = previewMaskRadiusDp)
        maskButtons.forEach { (label, btn) ->
            val rad = when (label) {
                "Circle" -> 34f
                "Squircle" -> 22f
                else -> 14f
            }
            val active = rad == previewMaskRadiusDp
            btn.setTextColor(if (active) effAccent else ContextCompat.getColor(context, R.color.cw_ink_secondary))
            btn.background = SurfaceStyle.rounded(context, if (active) accentDim else surfaceRaised, if (active) effAccent else border, if (active) 1.3f else 1f, radiusDp = 10f)
        }

        photoStatusText?.text = if (!draft.customImagePath.isNullOrBlank()) {
            context.getString(R.string.icon_editor_custom_active)
        } else {
            IconCatalog.presetById(draft.presetId).label.lowercase().replaceFirstChar { it.uppercase() }
        }

        val hasCustomImage = !draft.customImagePath.isNullOrBlank()
        presetTiles.forEach { (id, tile) ->
            val selected = !hasCustomImage && draft.presetId == id
            tile.background = SurfaceStyle.rounded(
                context,
                if (selected) accentDim else surfaceRaised,
                if (selected) tintColor else border,
                if (selected) 1.5f else 1f,
                radiusDp = 12f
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

    private fun actionChip(
        label: String,
        fill: Int,
        stroke: Int,
        textColor: Int,
        ripple: Int,
        onClick: () -> Unit
    ): TextView = TextView(context).apply {
        text = label
        typeface = fonts.bodyMedium
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        setTextColor(textColor)
        gravity = Gravity.CENTER
        minHeight = 48.dp(context)
        setPadding(12.dp(context), 0, 12.dp(context), 0)
        isClickable = true
        isFocusable = true
        background = SurfaceStyle.ripple(context, fill, ripple, stroke, radiusDp = 10f)
        setOnClickListener { onClick() }
    }

    private fun textButton(label: String, color: Int, ripple: Int, onClick: () -> Unit): TextView =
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

    private fun sectionLabel(text: String, color: Int): TextView = TextView(context).apply {
        this.text = text
        typeface = fonts.bodyMedium
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        setTextColor(color)
    }
}
