package com.cyndyr.crossworlds.ui

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.cyndyr.crossworlds.R

internal data class ImportTarget(
    val titleRes: Int,
    val metaRes: Int,
    val iconRes: Int,
    val storageTitle: String,
    val accentLeft: Boolean
)

internal data class GameEntry(
    val title: String,
    val uri: String
)

internal object CrossworldsComponents {

    fun sectionHeader(
        context: Context,
        fonts: CwFonts,
        index: String,
        title: String,
        trailingBadge: String? = null
    ): View {
        val accent = ContextCompat.getColor(context, R.color.cw_accent)
        val ink = ContextCompat.getColor(context, R.color.cw_ink)
        val border = ContextCompat.getColor(context, R.color.cw_border)
        val surface = ContextCompat.getColor(context, R.color.cw_surface_raised)

        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 4.dp(context), 0, 10.dp(context))

            addView(TextView(context).apply {
                text = index
                typeface = fonts.orbitronBold
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTextColor(accent)
                letterSpacing = 0.08f
            })

            addView(TextView(context).apply {
                text = title
                typeface = fonts.orbitronBold
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(ink)
                letterSpacing = 0.12f
                setPadding(8.dp(context), 0, 12.dp(context), 0)
            })

            addView(
                View(context).apply { setBackgroundColor(border) },
                LinearLayout.LayoutParams(0, 1.dp(context), 1f)
            )

            if (trailingBadge != null) {
                addView(
                    TextView(context).apply {
                        text = trailingBadge
                        typeface = fonts.monoBold
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                        setTextColor(accent)
                        letterSpacing = 0.08f
                        setPadding(8.dp(context), 3.dp(context), 8.dp(context), 3.dp(context))
                        background = ChamferedDrawable(
                            fillColor = surface,
                            strokeColor = border,
                            strokeWidthPx = 1f.dpF(context),
                            cutTopRightPx = 4f.dpF(context)
                        )
                    },
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        marginStart = 10.dp(context)
                    }
                )
            }
        }
    }

    fun importTargetCard(
        context: Context,
        fonts: CwFonts,
        target: ImportTarget,
        onClick: () -> Unit
    ): View {
        val surface = ContextCompat.getColor(context, R.color.cw_surface)
        val surfaceRaised = ContextCompat.getColor(context, R.color.cw_surface_raised)
        val border = ContextCompat.getColor(context, R.color.cw_border)
        val pressed = ContextCompat.getColor(context, R.color.cw_surface_pressed)
        val accent = ContextCompat.getColor(context, R.color.cw_accent)
        val ink = ContextCompat.getColor(context, R.color.cw_ink)
        val inkMuted = ContextCompat.getColor(context, R.color.cw_ink_muted)

        val titleText = context.getString(target.titleRes)

        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            minimumHeight = 68.dp(context)
            contentDescription = context.getString(R.string.cd_import_game, titleText)
            background = ChamferedDrawable.ripple(
                context = context,
                fillColor = surface,
                strokeColor = border,
                rippleColor = pressed,
                cutPx = 10f.dpF(context),
                leftAccentColor = if (target.accentLeft) accent else 0
            )
            setPadding(14.dp(context), 12.dp(context), 14.dp(context), 12.dp(context))
            setOnClickListener { onClick() }

            // Icon housing tile
            val iconBox = LinearLayout(context).apply {
                gravity = Gravity.CENTER
                background = ChamferedDrawable(
                    fillColor = surfaceRaised,
                    strokeColor = border,
                    strokeWidthPx = 1f.dpF(context),
                    cutTopRightPx = 6f.dpF(context)
                )
                addView(ImageView(context).apply {
                    setImageResource(target.iconRes)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, LinearLayout.LayoutParams(22.dp(context), 22.dp(context)))
            }
            addView(iconBox, LinearLayout.LayoutParams(42.dp(context), 42.dp(context)))

            // Title + technical subtitle
            val textCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(14.dp(context), 0, 8.dp(context), 0)
            }
            textCol.addView(TextView(context).apply {
                text = titleText
                typeface = fonts.orbitronSemi
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(ink)
                letterSpacing = 0.06f
            })
            textCol.addView(TextView(context).apply {
                text = context.getString(target.metaRes)
                typeface = fonts.monoRegular
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                setTextColor(inkMuted)
                letterSpacing = 0.08f
                setPadding(0, 3.dp(context), 0, 0)
            })
            addView(
                textCol,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            )

            // Right action cluster
            val actionRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            actionRow.addView(TextView(context).apply {
                text = context.getString(R.string.import_action_label)
                typeface = fonts.monoBold
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                setTextColor(accent)
                letterSpacing = 0.1f
            })
            actionRow.addView(
                ImageView(context).apply {
                    setImageResource(R.drawable.ic_arrow_diag)
                    setColorFilter(accent)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                },
                LinearLayout.LayoutParams(16.dp(context), 16.dp(context)).apply {
                    marginStart = 4.dp(context)
                }
            )
            addView(actionRow)
        }
    }

    fun emptyLibrarySlot(context: Context, fonts: CwFonts): View {
        val surface = ContextCompat.getColor(context, R.color.cw_surface)
        val borderStrong = ContextCompat.getColor(context, R.color.cw_border_strong)
        val inkSecondary = ContextCompat.getColor(context, R.color.cw_ink_secondary)
        val inkMuted = ContextCompat.getColor(context, R.color.cw_ink_muted)

        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(20.dp(context), 26.dp(context), 20.dp(context), 26.dp(context))
            background = ChamferedDrawable(
                fillColor = surface,
                strokeColor = borderStrong,
                strokeWidthPx = 1f.dpF(context),
                cutTopRightPx = 10f.dpF(context),
                cutBottomLeftPx = 10f.dpF(context),
                dashedStroke = true
            )

            addView(
                ImageView(context).apply {
                    setImageResource(R.drawable.ic_empty_reticle)
                    contentDescription = context.getString(R.string.cd_empty_library)
                },
                LinearLayout.LayoutParams(32.dp(context), 32.dp(context))
            )

            addView(TextView(context).apply {
                text = context.getString(R.string.empty_library_title)
                typeface = fonts.orbitronSemi
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTextColor(inkSecondary)
                letterSpacing = 0.1f
                gravity = Gravity.CENTER
                setPadding(0, 12.dp(context), 0, 0)
            })

            addView(TextView(context).apply {
                text = context.getString(R.string.empty_library_subtitle)
                typeface = fonts.bodyRegular
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(inkMuted)
                gravity = Gravity.CENTER
                setPadding(0, 4.dp(context), 0, 0)
            })
        }
    }

    fun gameEntryCard(
        context: Context,
        fonts: CwFonts,
        index: Int,
        game: GameEntry,
        iconSpec: IconSpec,
        onCustomizeIcon: () -> Unit,
        onRemove: () -> Unit
    ): View {
        val surface = ContextCompat.getColor(context, R.color.cw_surface)
        val surfaceRaised = ContextCompat.getColor(context, R.color.cw_surface_raised)
        val border = ContextCompat.getColor(context, R.color.cw_border)
        val pressed = ContextCompat.getColor(context, R.color.cw_surface_pressed)
        val tintColor = IconCatalog.parseColorSafe(iconSpec.tintHex)
        val amber = ContextCompat.getColor(context, R.color.cw_amber)
        val amberDim = ContextCompat.getColor(context, R.color.cw_amber_dim)
        val ink = ContextCompat.getColor(context, R.color.cw_ink)
        val inkSecondary = ContextCompat.getColor(context, R.color.cw_ink_secondary)
        val inkMuted = ContextCompat.getColor(context, R.color.cw_ink_muted)

        val folderLabel = Uri.parse(game.uri).lastPathSegment
            ?: context.getString(R.string.status_imported_folder_fallback)

        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ChamferedDrawable(
                fillColor = surface,
                strokeColor = border,
                strokeWidthPx = 1f.dpF(context),
                cutTopRightPx = 10f.dpF(context),
                cutBottomLeftPx = 6f.dpF(context),
                leftAccentColor = tintColor,
                leftAccentWidthPx = 2.5f.dpF(context)
            )
            setPadding(12.dp(context), 12.dp(context), 4.dp(context), 12.dp(context))

            // Tappable 48dp custom icon tile with edit badge
            val iconTile = android.widget.FrameLayout(context).apply {
                isClickable = true
                isFocusable = true
                contentDescription = context.getString(R.string.cd_customize_game_icon, game.title)
                background = ChamferedDrawable.ripple(
                    context = context,
                    fillColor = surfaceRaised,
                    strokeColor = tintColor,
                    rippleColor = pressed,
                    cutPx = 6f.dpF(context)
                )
                setOnClickListener { onCustomizeIcon() }

                val iconView = ImageView(context).apply {
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                iconSpec.applyTo(iconView, padPx = 11.dp(context))
                addView(
                    iconView,
                    android.widget.FrameLayout.LayoutParams(
                        android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                        android.widget.FrameLayout.LayoutParams.MATCH_PARENT
                    )
                )

                val badge = android.widget.FrameLayout(context).apply {
                    background = ChamferedDrawable(
                        fillColor = surface,
                        strokeColor = tintColor,
                        strokeWidthPx = 0.8f.dpF(context),
                        cutTopLeftPx = 3f.dpF(context)
                    )
                    addView(
                        ImageView(context).apply {
                            setImageResource(R.drawable.ic_edit_corner)
                            setColorFilter(tintColor, android.graphics.PorterDuff.Mode.SRC_IN)
                            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                        },
                        android.widget.FrameLayout.LayoutParams(
                            9.dp(context),
                            9.dp(context),
                            Gravity.CENTER
                        )
                    )
                }
                addView(
                    badge,
                    android.widget.FrameLayout.LayoutParams(
                        15.dp(context),
                        15.dp(context),
                        Gravity.BOTTOM or Gravity.END
                    )
                )
            }
            addView(
                iconTile,
                LinearLayout.LayoutParams(48.dp(context), 48.dp(context)).apply {
                    marginEnd = 12.dp(context)
                }
            )

            val infoCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
            }

            val titleRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            titleRow.addView(TextView(context).apply {
                text = "#${(index + 1).toString().padStart(2, '0')}"
                typeface = fonts.monoBold
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                setTextColor(tintColor)
                setPadding(0, 0, 8.dp(context), 0)
            })
            titleRow.addView(TextView(context).apply {
                text = game.title.uppercase()
                typeface = fonts.orbitronSemi
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(ink)
                letterSpacing = 0.05f
            })
            infoCol.addView(titleRow)

            infoCol.addView(TextView(context).apply {
                text = folderLabel
                typeface = fonts.monoRegular
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                setTextColor(inkSecondary)
                setPadding(0, 4.dp(context), 0, 8.dp(context))
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
            })

            // Compact status pill
            val pill = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(8.dp(context), 3.dp(context), 8.dp(context), 3.dp(context))
                background = ChamferedDrawable(
                    fillColor = amberDim,
                    strokeColor = amber,
                    strokeWidthPx = 0.8f.dpF(context),
                    cutTopRightPx = 4f.dpF(context)
                )
                addView(statusDot(context, amber, 6))
                addView(TextView(context).apply {
                    text = context.getString(R.string.status_imported_pending)
                    typeface = fonts.monoBold
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f)
                    setTextColor(amber)
                    letterSpacing = 0.09f
                    setPadding(6.dp(context), 0, 0, 0)
                })
            }
            infoCol.addView(
                pill,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )

            addView(
                infoCol,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            )

            // Accessible 48dp touch target remove button
            addView(
                ImageButton(context).apply {
                    setImageResource(R.drawable.ic_close)
                    setColorFilter(inkMuted)
                    background = ChamferedDrawable.ripple(
                        context = context,
                        fillColor = 0,
                        strokeColor = 0,
                        rippleColor = pressed,
                        cutPx = 0f
                    )
                    contentDescription = context.getString(R.string.cd_remove_game, game.title)
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                    setOnClickListener { onRemove() }
                },
                LinearLayout.LayoutParams(48.dp(context), 48.dp(context))
            )
        }
    }

    fun runtimeTelemetryCard(
        context: Context,
        fonts: CwFonts,
        bridgeOnline: Boolean,
        runtimeText: String
    ): View {
        val surface = ContextCompat.getColor(context, R.color.cw_surface)
        val border = ContextCompat.getColor(context, R.color.cw_border)
        val ink = ContextCompat.getColor(context, R.color.cw_ink)
        val inkSecondary = ContextCompat.getColor(context, R.color.cw_ink_secondary)
        val inkMuted = ContextCompat.getColor(context, R.color.cw_ink_muted)
        val stateColor = ContextCompat.getColor(
            context,
            if (bridgeOnline) R.color.cw_emerald else R.color.cw_amber
        )
        val stateBg = ContextCompat.getColor(
            context,
            if (bridgeOnline) R.color.cw_emerald_dim else R.color.cw_amber_dim
        )
        val stateLabel = context.getString(
            if (bridgeOnline) R.string.runtime_status_online else R.string.runtime_status_standby
        )

        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = ChamferedDrawable(
                fillColor = surface,
                strokeColor = border,
                strokeWidthPx = 1f.dpF(context),
                cutTopRightPx = 10f.dpF(context),
                cutBottomLeftPx = 10f.dpF(context)
            )
            setPadding(16.dp(context), 14.dp(context), 16.dp(context), 14.dp(context))

            val header = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            header.addView(TextView(context).apply {
                text = context.getString(R.string.runtime_label_bridge)
                typeface = fonts.monoRegular
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                setTextColor(inkMuted)
                letterSpacing = 0.14f
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

            header.addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(8.dp(context), 3.dp(context), 8.dp(context), 3.dp(context))
                background = ChamferedDrawable(
                    fillColor = stateBg,
                    strokeColor = stateColor,
                    strokeWidthPx = 0.8f.dpF(context),
                    cutTopRightPx = 4f.dpF(context)
                )
                addView(statusDot(context, stateColor, 6))
                addView(TextView(context).apply {
                    text = stateLabel
                    typeface = fonts.monoBold
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
                    setTextColor(stateColor)
                    letterSpacing = 0.1f
                    setPadding(6.dp(context), 0, 0, 0)
                })
            })
            addView(header)

            addView(TextView(context).apply {
                text = runtimeText
                typeface = fonts.monoMedium
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(inkSecondary)
                setPadding(0, 8.dp(context), 0, 12.dp(context))
            })

            addView(
                View(context).apply { setBackgroundColor(border) },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1.dp(context))
            )

            val metaRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, 10.dp(context), 0, 0)
            }
            metaRow.addView(
                metaCell(
                    context,
                    fonts,
                    context.getString(R.string.runtime_label_storage),
                    context.getString(R.string.runtime_storage_value),
                    inkMuted,
                    ink
                ),
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            )
            metaRow.addView(
                metaCell(
                    context,
                    fonts,
                    context.getString(R.string.runtime_label_version),
                    context.getString(R.string.runtime_version_value),
                    inkMuted,
                    ink
                ),
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            )
            addView(metaRow)
        }
    }

    fun footer(context: Context, fonts: CwFonts): View {
        val border = ContextCompat.getColor(context, R.color.cw_border)
        val inkMuted = ContextCompat.getColor(context, R.color.cw_ink_muted)
        val inkSecondary = ContextCompat.getColor(context, R.color.cw_ink_secondary)

        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 26.dp(context), 0, 8.dp(context))

            addView(
                View(context).apply { setBackgroundColor(border) },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1.dp(context))
            )

            val brandRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 14.dp(context), 0, 4.dp(context))
            }
            brandRow.addView(
                ImageView(context).apply {
                    setImageResource(R.drawable.crossworlds_app_icon_1797690968771)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                },
                LinearLayout.LayoutParams(18.dp(context), 18.dp(context))
            )
            brandRow.addView(TextView(context).apply {
                text = context.getString(R.string.footer_title)
                typeface = fonts.orbitronSemi
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                setTextColor(inkSecondary)
                letterSpacing = 0.1f
                setPadding(8.dp(context), 0, 0, 0)
            })
            addView(brandRow)

            addView(TextView(context).apply {
                text = context.getString(R.string.footer_subtitle)
                typeface = fonts.bodyRegular
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTextColor(inkMuted)
            })
        }
    }

    private fun metaCell(
        context: Context,
        fonts: CwFonts,
        label: String,
        value: String,
        labelColor: Int,
        valueColor: Int
    ): View = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        addView(TextView(context).apply {
            text = label
            typeface = fonts.monoRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f)
            setTextColor(labelColor)
            letterSpacing = 0.14f
        })
        addView(TextView(context).apply {
            text = value
            typeface = fonts.monoBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(valueColor)
            letterSpacing = 0.06f
            setPadding(0, 2.dp(context), 0, 0)
        })
    }

    private fun statusDot(context: Context, color: Int, sizeDp: Int): View = View(context).apply {
        layoutParams = LinearLayout.LayoutParams(sizeDp.dp(context), sizeDp.dp(context))
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
        }
    }
}
