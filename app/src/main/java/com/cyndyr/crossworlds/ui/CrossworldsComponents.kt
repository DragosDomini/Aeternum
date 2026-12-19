package com.cyndyr.crossworlds.ui

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.cyndyr.crossworlds.R
import com.cyndyr.crossworlds.data.GameEngine
import java.io.File

internal data class ImportTarget(
    val titleRes: Int,
    val metaRes: Int,
    val iconRes: Int,
    val storageTitle: String,
    val engine: GameEngine = GameEngine.GAMEMAKER,
    val autoName: Boolean = false,
    val accentLeft: Boolean
)

internal data class GameEntry(
    val title: String,
    val uri: String,
    val engine: GameEngine = GameEngine.GAMEMAKER
)

internal object CrossworldsComponents {

    fun sectionHeader(
        context: Context,
        fonts: CwFonts,
        index: String,
        title: String,
        trailingBadge: String? = null
    ): View {
        val ink = ContextCompat.getColor(context, R.color.cw_ink)
        val inkMuted = ContextCompat.getColor(context, R.color.cw_ink_muted)

        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(2.dp(context), 4.dp(context), 2.dp(context), 10.dp(context))

            addView(
                TextView(context).apply {
                    text = title
                    typeface = fonts.bodyBold
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                    setTextColor(ink)
                },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            )

            if (trailingBadge != null) {
                addView(TextView(context).apply {
                    text = trailingBadge.trimStart('0').ifEmpty { "0" }
                    typeface = fonts.bodyMedium
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setTextColor(inkMuted)
                })
            }
        }
    }

    fun importTargetCard(
        context: Context,
        fonts: CwFonts,
        target: ImportTarget,
        accentColor: Int,
        onClick: () -> Unit
    ): View {
        val surface = ContextCompat.getColor(context, R.color.cw_surface)
        val surfaceRaised = ContextCompat.getColor(context, R.color.cw_surface_raised)
        val border = ContextCompat.getColor(context, R.color.cw_border)
        val pressed = ContextCompat.getColor(context, R.color.cw_surface_pressed)
        val ink = ContextCompat.getColor(context, R.color.cw_ink)
        val inkSecondary = ContextCompat.getColor(context, R.color.cw_ink_secondary)

        val titleText = context.getString(target.titleRes)

        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            minimumHeight = 64.dp(context)
            contentDescription = context.getString(R.string.cd_import_game, titleText)
            background = SurfaceStyle.ripple(context, surface, pressed, border, radiusDp = 14f)
            setPadding(14.dp(context), 12.dp(context), 16.dp(context), 12.dp(context))
            setOnClickListener { onClick() }

            val iconBox = FrameLayout(context).apply {
                background = SurfaceStyle.rounded(context, surfaceRaised, Color.TRANSPARENT, 0f, radiusDp = 10f)
                addView(
                    ImageView(context).apply {
                        setImageResource(target.iconRes)
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    },
                    FrameLayout.LayoutParams(22.dp(context), 22.dp(context), Gravity.CENTER)
                )
            }
            addView(iconBox, LinearLayout.LayoutParams(42.dp(context), 42.dp(context)))

            val textCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(14.dp(context), 0, 12.dp(context), 0)
            }
            textCol.addView(TextView(context).apply {
                text = titleText
                typeface = fonts.bodyBold
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                setTextColor(ink)
            })
            textCol.addView(TextView(context).apply {
                text = context.getString(target.metaRes)
                typeface = fonts.bodyRegular
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(inkSecondary)
                setPadding(0, 1.dp(context), 0, 0)
            })
            addView(textCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

            addView(TextView(context).apply {
                text = context.getString(R.string.import_action_label)
                typeface = fonts.bodyMedium
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTextColor(if (target.accentLeft) accentColor else inkSecondary)
            })
        }
    }

    fun emptyLibrarySlot(context: Context, fonts: CwFonts): View {
        val surface = ContextCompat.getColor(context, R.color.cw_surface)
        val border = ContextCompat.getColor(context, R.color.cw_border)
        val ink = ContextCompat.getColor(context, R.color.cw_ink)
        val inkSecondary = ContextCompat.getColor(context, R.color.cw_ink_secondary)

        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(24.dp(context), 32.dp(context), 24.dp(context), 32.dp(context))
            background = SurfaceStyle.rounded(context, surface, border, 1f, radiusDp = 14f)

            addView(TextView(context).apply {
                text = context.getString(R.string.empty_library_title)
                typeface = fonts.bodyBold
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                setTextColor(ink)
                gravity = Gravity.CENTER
            })
            addView(TextView(context).apply {
                text = context.getString(R.string.empty_library_subtitle)
                typeface = fonts.bodyRegular
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTextColor(inkSecondary)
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
        accentColor: Int,
        heroBannerPath: String? = null,
        validationSummary: String? = null,
        validationOk: Boolean = false,
        detectedEngine: GameEngine = game.engine,
        onOpenDetails: () -> Unit,
        onCustomizeIcon: () -> Unit,
        onFetchArtwork: () -> Unit,
        onRemove: () -> Unit
    ): View {
        val surface = ContextCompat.getColor(context, R.color.cw_surface)
        val surfaceRaised = ContextCompat.getColor(context, R.color.cw_surface_raised)
        val border = ContextCompat.getColor(context, R.color.cw_border)
        val pressed = ContextCompat.getColor(context, R.color.cw_surface_pressed)
        val emerald = ContextCompat.getColor(context, R.color.cw_emerald)
        val ink = ContextCompat.getColor(context, R.color.cw_ink)
        val inkSecondary = ContextCompat.getColor(context, R.color.cw_ink_secondary)
        val inkMuted = ContextCompat.getColor(context, R.color.cw_ink_muted)

        val folderLabel = Uri.parse(game.uri).lastPathSegment
            ?: context.getString(R.string.status_imported_folder_fallback)

        val cardFrame = FrameLayout(context).apply {
            isClickable = true
            isFocusable = true
            contentDescription = context.getString(R.string.cd_open_game_details, game.title)
            background = SurfaceStyle.ripple(context, surface, pressed, border, radiusDp = 14f)
            clipToOutline = true
            setOnClickListener { onOpenDetails() }
        }

        val heroBitmap = heroBannerPath?.takeIf { File(it).exists() }?.let {
            BitmapFactory.decodeFile(it)
        }
        if (heroBitmap != null) {
            cardFrame.addView(
                ImageView(context).apply {
                    setImageBitmap(heroBitmap)
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    alpha = 0.55f
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                },
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            )
            cardFrame.addView(
                View(context).apply {
                    background = GradientDrawable(
                        GradientDrawable.Orientation.LEFT_RIGHT,
                        intArrayOf(0xEB161921.toInt(), 0xB8161921.toInt(), 0xD9161921.toInt())
                    )
                },
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            )
        }

        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(12.dp(context), 12.dp(context), 4.dp(context), 12.dp(context))

            // Tappable 48dp custom icon tile
            val iconTile = FrameLayout(context).apply {
                isClickable = true
                isFocusable = true
                contentDescription = context.getString(R.string.cd_customize_game_icon, game.title)
                background = SurfaceStyle.ripple(context, surfaceRaised, pressed, border, radiusDp = 12f)
                clipToOutline = true
                setOnClickListener { onCustomizeIcon() }

                val iconView = ImageView(context).apply {
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                iconSpec.applyTo(iconView, padPx = 11.dp(context))
                addView(
                    iconView,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    )
                )
            }
            addView(
                iconTile,
                LinearLayout.LayoutParams(48.dp(context), 48.dp(context)).apply {
                    marginEnd = 14.dp(context)
                }
            )

            val infoCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
            }
            infoCol.addView(TextView(context).apply {
                text = game.title
                typeface = fonts.bodyBold
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                setTextColor(ink)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            infoCol.addView(TextView(context).apply {
                text = validationSummary ?: folderLabel
                typeface = fonts.bodyRegular
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(if (validationOk) inkSecondary else inkMuted)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.MIDDLE
                setPadding(0, 1.dp(context), 0, 0)
            })
            val statusLabel = when {
                validationOk && detectedEngine == GameEngine.UNITY -> context.getString(R.string.status_verified_unity)
                validationOk && detectedEngine == GameEngine.GAMEMAKER -> context.getString(R.string.status_verified_gm)
                validationSummary != null -> context.getString(R.string.status_needs_check)
                else -> context.getString(R.string.status_imported_pending)
            }
            infoCol.addView(TextView(context).apply {
                text = statusLabel
                typeface = fonts.bodyMedium
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTextColor(if (validationOk) emerald else accentColor)
                setPadding(0, 3.dp(context), 0, 0)
            })
            addView(infoCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

            // 48dp SteamGridDB artwork button
            addView(
                ImageButton(context).apply {
                    setImageResource(R.drawable.ic_photo)
                    setColorFilter(inkSecondary, PorterDuff.Mode.SRC_IN)
                    background = SurfaceStyle.circleRipple(context, pressed)
                    contentDescription = context.getString(R.string.cd_fetch_sgdb)
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                    setOnClickListener { onFetchArtwork() }
                },
                LinearLayout.LayoutParams(48.dp(context), 48.dp(context))
            )

            // 48dp Remove button
            addView(
                ImageButton(context).apply {
                    setImageResource(R.drawable.ic_close)
                    setColorFilter(inkMuted, PorterDuff.Mode.SRC_IN)
                    background = SurfaceStyle.circleRipple(context, pressed)
                    contentDescription = context.getString(R.string.cd_remove_game, game.title)
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                    setOnClickListener { onRemove() }
                },
                LinearLayout.LayoutParams(48.dp(context), 48.dp(context))
            )
        }

        cardFrame.addView(
            row,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        )
        return cardFrame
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
        val stateColor = ContextCompat.getColor(
            context,
            if (bridgeOnline) R.color.cw_emerald else R.color.cw_ink_secondary
        )

        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = SurfaceStyle.rounded(context, surface, border, 1f, radiusDp = 14f)
            setPadding(16.dp(context), 14.dp(context), 16.dp(context), 14.dp(context))

            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            row.addView(
                TextView(context).apply {
                    text = context.getString(R.string.runtime_label_bridge)
                    typeface = fonts.bodyMedium
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    setTextColor(ink)
                },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            )
            row.addView(TextView(context).apply {
                text = context.getString(
                    if (bridgeOnline) R.string.runtime_status_online else R.string.runtime_status_standby
                )
                typeface = fonts.bodyMedium
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTextColor(stateColor)
            })
            addView(row)

            addView(TextView(context).apply {
                text = runtimeText
                typeface = fonts.bodyRegular
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(inkSecondary)
                setPadding(0, 4.dp(context), 0, 0)
            })
        }
    }

    fun footer(context: Context, fonts: CwFonts): View {
        val inkMuted = ContextCompat.getColor(context, R.color.cw_ink_muted)
        val inkSecondary = ContextCompat.getColor(context, R.color.cw_ink_secondary)

        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(2.dp(context), 24.dp(context), 2.dp(context), 8.dp(context))

            addView(TextView(context).apply {
                text = context.getString(R.string.footer_title)
                typeface = fonts.orbitronRegular
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTextColor(inkSecondary)
                letterSpacing = 0.04f
            })
            addView(TextView(context).apply {
                text = context.getString(R.string.footer_subtitle)
                typeface = fonts.bodyRegular
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(inkMuted)
                setPadding(0, 2.dp(context), 0, 0)
            })
        }
    }
}
