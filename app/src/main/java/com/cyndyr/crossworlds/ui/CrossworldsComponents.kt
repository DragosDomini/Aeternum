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

internal data class DeltaruneChapterOption(
    val number: Int,
    val label: String,
    val available: Boolean,
    val customFolderUri: String? = null,
    val customFolderName: String? = null,
    val statusLabel: String? = null,
    val detailMessage: String? = null
)

internal object CrossworldsComponents {

    fun contrastTextOn(color: Int): Int {
        val lum = (0.299 * Color.red(color) + 0.587 * Color.green(color) + 0.114 * Color.blue(color)) / 255.0
        return if (lum > 0.56) Color.rgb(14, 16, 21) else Color.WHITE
    }

    fun accentTint(color: Int, alpha: Int = 46): Int =
        Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

    fun sectionHeader(
        context: Context,
        fonts: CwFonts,
        index: String,
        title: String,
        trailingBadge: String? = null,
        trailingView: View? = null
    ): View {
        val ink = ContextCompat.getColor(context, R.color.cw_ink)
        val accent = ContextCompat.getColor(context, R.color.cw_accent)

        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(2.dp(context), 8.dp(context), 2.dp(context), 10.dp(context))

            // Index tag // 01 in tracked Orbitron Bold
            addView(
                TextView(context).apply {
                    text = "// $index  "
                    typeface = fonts.orbitronBold
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setTextColor(accent)
                    letterSpacing = 0.12f
                }
            )

            addView(
                TextView(context).apply {
                    text = title.uppercase(java.util.Locale.US)
                    typeface = fonts.orbitronBold
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                    setTextColor(ink)
                    letterSpacing = 0.08f
                },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            )

            if (trailingBadge != null) {
                addView(
                    TextView(context).apply {
                        text = trailingBadge.trimStart('0').ifEmpty { "0" }
                        typeface = fonts.monoRegular
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        setTextColor(accent)
                        background = SurfaceStyle.pill(
                            context,
                            Color.argb(40, 26, 26, 36),
                            strokeColor = Color.argb(80, 212, 175, 55)
                        )
                        setPadding(10.dp(context), 3.dp(context), 10.dp(context), 3.dp(context))
                    },
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        if (trailingView != null) marginEnd = 8.dp(context)
                    }
                )
            }
            if (trailingView != null) {
                addView(trailingView)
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
            background = SurfaceStyle.luminousRipple(
                context = context,
                startColor = Color.argb(220, 22, 22, 34),
                endColor = Color.argb(240, 14, 14, 22),
                rippleColor = pressed,
                strokeColor = Color.argb(55, 212, 175, 55),
                radiusDp = 16f
            )
            setPadding(14.dp(context), 12.dp(context), 14.dp(context), 12.dp(context))
            setOnClickListener { onClick() }

            val iconBox = FrameLayout(context).apply {
                background = SurfaceStyle.rounded(context, Color.argb(50, 26, 26, 40), strokeColor = accentColor, strokeWidthDp = 1f, radiusDp = 12f)
                addView(
                    ImageView(context).apply {
                        setImageResource(target.iconRes)
                        setColorFilter(accentColor, PorterDuff.Mode.SRC_IN)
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
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(inkSecondary)
                setPadding(0, 2.dp(context), 0, 0)
            })
            addView(textCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

            addView(TextView(context).apply {
                text = "+ Add"
                typeface = fonts.bodyBold
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(contrastTextOn(accentColor))
                gravity = Gravity.CENTER
                minHeight = 48.dp(context)
                minWidth = 72.dp(context)
                setPadding(14.dp(context), 0, 14.dp(context), 0)
                background = SurfaceStyle.ripple(context, accentColor, pressed, Color.TRANSPARENT, radiusDp = 10f)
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

    /**
     * List-mode library card with dedicated always-visible Play button independent of artwork.
     */
    fun gameEntryCard(
        context: Context,
        fonts: CwFonts,
        index: Int,
        game: GameEntry,
        iconSpec: IconSpec,
        accentColor: Int,
        heroBannerPath: String? = null,
        gridCoverPath: String? = null,
        validationSummary: String? = null,
        validationOk: Boolean = false,
        detectedEngine: GameEngine = game.engine,
        chapterOptions: List<DeltaruneChapterOption>? = null,
        onLaunchChapter: ((Int) -> Unit)? = null,
        onSelectChapterFolder: ((Int) -> Unit)? = null,
        onClearChapterFolder: ((Int) -> Unit)? = null,
        onPlay: () -> Unit,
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
            background = SurfaceStyle.luminousRipple(
                context = context,
                startColor = Color.argb(220, 22, 22, 34),
                endColor = Color.argb(240, 14, 14, 22),
                rippleColor = pressed,
                strokeColor = Color.argb(55, 212, 175, 55),
                radiusDp = 16f
            )
            clipToOutline = true
            setOnClickListener { onOpenDetails() }
        }

        val backdropPath = heroBannerPath?.takeIf { File(it).exists() }
            ?: gridCoverPath?.takeIf { File(it).exists() }
        val heroBitmap = backdropPath?.let {
            SurfaceStyle.decodeSampledBitmap(it, maxDimPx = 960)
        }
        if (heroBitmap != null) {
            cardFrame.addView(
                BackdropImageView(context).apply {
                    setImageBitmap(heroBitmap)
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    alpha = 0.45f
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
                        intArrayOf(0xEC11111A.toInt(), 0xCC11111A.toInt(), 0xEA11111A.toInt())
                    )
                },
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            )
        }

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(12.dp(context), 12.dp(context), 10.dp(context), 10.dp(context))
        }

        val topRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL

            // Tappable 48dp custom icon tile
            val iconTile = FrameLayout(context).apply {
                isClickable = true
                isFocusable = true
                contentDescription = context.getString(R.string.cd_customize_game_icon, game.title)
                background = SurfaceStyle.ripple(context, surfaceRaised, pressed, accentColor, radiusDp = 12f)
                clipToOutline = true
                setOnClickListener { onCustomizeIcon() }

                val iconView = ImageView(context).apply {
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                iconSpec.applyTo(iconView, padPx = 11.dp(context), accentColor = accentColor)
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
                    marginEnd = 12.dp(context)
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
                validationOk && detectedEngine == GameEngine.UNITY ->
                    context.getString(R.string.status_verified_unity)
                validationOk && detectedEngine == GameEngine.LIBRETRO ->
                    context.getString(R.string.status_verified_libretro)
                validationOk -> context.getString(R.string.status_verified_gm)
                validationSummary != null -> context.getString(R.string.status_needs_check)
                else -> context.getString(R.string.status_imported_pending)
            }
            infoCol.addView(TextView(context).apply {
                text = statusLabel
                typeface = fonts.bodyMedium
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTextColor(if (validationOk) emerald else accentColor)
                setPadding(0, 2.dp(context), 0, 0)
            })
            addView(infoCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

            // Dedicated always-visible Play / Inspect button
            addView(
                buildPlayButton(context, fonts, game.title, accentColor, pressed, validationOk, detectedEngine, onPlay),
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    48.dp(context)
                ).apply {
                    marginStart = 8.dp(context)
                }
            )
        }
        container.addView(topRow)

        // Subtle secondary row for Artwork / Details / Remove (all 48dp touch targets)
        val utilRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 2.dp(context), 0, 0)
        }
        utilRow.addView(
            TextView(context).apply {
                text = context.getString(R.string.library_info_label)
                typeface = fonts.bodyMedium
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(inkSecondary)
                gravity = Gravity.CENTER_VERTICAL
                minHeight = 48.dp(context)
                setPadding(4.dp(context), 0, 12.dp(context), 0)
                isClickable = true
                isFocusable = true
                background = SurfaceStyle.ripple(context, Color.TRANSPARENT, pressed, Color.TRANSPARENT, radiusDp = 8f)
                setOnClickListener { onOpenDetails() }
            }
        )
        utilRow.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
        utilRow.addView(
            ImageButton(context).apply {
                setImageResource(R.drawable.ic_photo)
                setColorFilter(accentColor, PorterDuff.Mode.SRC_IN)
                background = SurfaceStyle.circleRipple(context, pressed)
                contentDescription = context.getString(R.string.cd_fetch_sgdb)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setOnClickListener { onFetchArtwork() }
            },
            LinearLayout.LayoutParams(48.dp(context), 48.dp(context))
        )
        utilRow.addView(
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
        container.addView(utilRow)

        if (!chapterOptions.isNullOrEmpty() && onLaunchChapter != null) {
            container.addView(
                buildChapterDropdown(
                    context = context,
                    fonts = fonts,
                    chapters = chapterOptions,
                    accentColor = accentColor,
                    pressedColor = pressed,
                    onLaunchChapter = onLaunchChapter,
                    onSelectChapterFolder = onSelectChapterFolder,
                    onClearChapterFolder = onClearChapterFolder
                ),
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = 4.dp(context)
                }
            )
        }

        cardFrame.addView(
            container,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        )
        return cardFrame
    }

    /**
     * Expandable dropdown for launching Deltarune Chapters 1-5 directly.
     */
    fun buildChapterDropdown(
        context: Context,
        fonts: CwFonts,
        chapters: List<DeltaruneChapterOption>,
        accentColor: Int,
        pressedColor: Int,
        onLaunchChapter: (Int) -> Unit,
        onSelectChapterFolder: ((Int) -> Unit)? = null,
        onClearChapterFolder: ((Int) -> Unit)? = null
    ): View {
        val surfaceRaised = ContextCompat.getColor(context, R.color.cw_surface_raised)
        val border = ContextCompat.getColor(context, R.color.cw_border)
        val ink = ContextCompat.getColor(context, R.color.cw_ink)
        val inkMuted = ContextCompat.getColor(context, R.color.cw_ink_muted)
        val emerald = ContextCompat.getColor(context, R.color.cw_emerald)

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = SurfaceStyle.rounded(context, surfaceRaised, border, 1f, radiusDp = 10f)
        }

        var expanded = false
        val readyCount = chapters.count { it.available }
        val chevronView = TextView(context).apply {
            text = "▾"
            typeface = fonts.bodyBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(accentColor)
        }

        val listContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(8.dp(context), 2.dp(context), 8.dp(context), 8.dp(context))
        }

        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = 48.dp(context)
            setPadding(12.dp(context), 0, 12.dp(context), 0)
            isClickable = true
            isFocusable = true
            contentDescription = "Toggle Deltarune chapters dropdown"
            background = SurfaceStyle.ripple(context, Color.TRANSPARENT, pressedColor, Color.TRANSPARENT, radiusDp = 10f)
            setOnClickListener {
                expanded = !expanded
                listContainer.visibility = if (expanded) View.VISIBLE else View.GONE
                chevronView.text = if (expanded) "▴" else "▾"
            }
        }
        headerRow.addView(
            TextView(context).apply {
                text = "Chapters"
                typeface = fonts.bodyBold
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(ink)
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        headerRow.addView(
            TextView(context).apply {
                text = if (readyCount > 0) "$readyCount/${chapters.size} ready" else "Select folders"
                typeface = fonts.bodyRegular
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTextColor(if (readyCount > 0) emerald else inkMuted)
                setPadding(0, 0, 8.dp(context), 0)
            }
        )
        headerRow.addView(chevronView)
        root.addView(headerRow)

        chapters.forEachIndexed { idx, ch ->
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = 48.dp(context)
                setPadding(10.dp(context), 0, if (onSelectChapterFolder != null) 4.dp(context) else 10.dp(context), 0)
                background = SurfaceStyle.rounded(
                    context,
                    if (ch.available) accentTint(accentColor, 26) else Color.TRANSPARENT,
                    border,
                    1f,
                    radiusDp = 8f
                )
            }

            val mainArea = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = 48.dp(context)
                isClickable = true
                isFocusable = true
                contentDescription = if (ch.available) "Launch ${ch.label}" else "Select folder for ${ch.label}"
                background = SurfaceStyle.ripple(context, Color.TRANSPARENT, pressedColor, Color.TRANSPARENT, radiusDp = 8f)
                setOnClickListener {
                    if (ch.available) {
                        onLaunchChapter(ch.number)
                    } else if (onSelectChapterFolder != null) {
                        onSelectChapterFolder(ch.number)
                    } else {
                        onLaunchChapter(ch.number)
                    }
                }
            }

            val textCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
            }
            textCol.addView(
                TextView(context).apply {
                    text = ch.label
                    typeface = fonts.bodyMedium
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setTextColor(if (ch.available) ink else inkMuted)
                }
            )
            if (!ch.customFolderName.isNullOrBlank()) {
                textCol.addView(
                    TextView(context).apply {
                        text = if (ch.available) ch.customFolderName else "${ch.customFolderName} · ${ch.statusLabel ?: "Unavailable"}"
                        typeface = fonts.bodyRegular
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                        setTextColor(if (ch.available) emerald else inkMuted)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.MIDDLE
                    }
                )
            } else if (!ch.available && !ch.statusLabel.isNullOrBlank() && ch.statusLabel != "Not found") {
                textCol.addView(
                    TextView(context).apply {
                        text = ch.statusLabel
                        typeface = fonts.bodyRegular
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                        setTextColor(inkMuted)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    }
                )
            }
            mainArea.addView(textCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            mainArea.addView(
                TextView(context).apply {
                    text = if (ch.available) "▶ Play" else "Select Folder"
                    typeface = fonts.bodyBold
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setTextColor(if (ch.available) accentColor else inkMuted)
                    setPadding(8.dp(context), 0, 8.dp(context), 0)
                }
            )
            row.addView(mainArea, LinearLayout.LayoutParams(0, 48.dp(context), 1f))

            if (onSelectChapterFolder != null) {
                val folderBtn = TextView(context).apply {
                    text = if (ch.customFolderUri != null) "⋯" else "📁"
                    textSize = if (ch.customFolderUri != null) 16f else 14f
                    typeface = fonts.bodyBold
                    setTextColor(if (ch.customFolderUri != null) emerald else inkMuted)
                    gravity = Gravity.CENTER
                    minWidth = 48.dp(context)
                    minHeight = 48.dp(context)
                    isClickable = true
                    isFocusable = true
                    contentDescription = if (ch.customFolderUri != null) {
                        "Change or clear folder for ${ch.label}"
                    } else {
                        "Select folder for ${ch.label}"
                    }
                    background = SurfaceStyle.ripple(context, Color.TRANSPARENT, pressedColor, Color.TRANSPARENT, radiusDp = 8f)
                    setOnClickListener {
                        if (ch.customFolderUri != null && onClearChapterFolder != null) {
                            val opts = arrayOf("Change ${ch.label} Folder", "Reset to Auto-Detect")
                            android.app.AlertDialog.Builder(context)
                                .setTitle(ch.label)
                                .setItems(opts) { _, which ->
                                    if (which == 0) onSelectChapterFolder(ch.number)
                                    else onClearChapterFolder(ch.number)
                                }
                                .setNegativeButton("Cancel", null)
                                .show()
                        } else {
                            onSelectChapterFolder(ch.number)
                        }
                    }
                }
                row.addView(folderBtn, LinearLayout.LayoutParams(48.dp(context), 48.dp(context)))
            }

            listContainer.addView(
                row,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (idx > 0) topMargin = 6.dp(context)
                }
            )
        }
        root.addView(listContainer)
        return root
    }

    /**
     * Grid-mode library card with dedicated Play button independent of artwork.
     */
    fun gameGridCard(
        context: Context,
        fonts: CwFonts,
        game: GameEntry,
        iconSpec: IconSpec,
        accentColor: Int,
        heroBannerPath: String? = null,
        gridCoverPath: String? = null,
        gridHeightDp: Int = 188,
        validationOk: Boolean = false,
        detectedEngine: GameEngine = game.engine,
        onPlay: () -> Unit,
        onOpenDetails: () -> Unit,
        onCustomizeIcon: () -> Unit
    ): View {
        val surface = ContextCompat.getColor(context, R.color.cw_surface)
        val surfaceRaised = ContextCompat.getColor(context, R.color.cw_surface_raised)
        val border = ContextCompat.getColor(context, R.color.cw_border)
        val pressed = ContextCompat.getColor(context, R.color.cw_surface_pressed)
        val emerald = ContextCompat.getColor(context, R.color.cw_emerald)
        val ink = ContextCompat.getColor(context, R.color.cw_ink)
        val inkMuted = ContextCompat.getColor(context, R.color.cw_ink_muted)

        val cardFrame = FrameLayout(context).apply {
            isClickable = true
            isFocusable = true
            contentDescription = context.getString(R.string.cd_open_game_details, game.title)
            background = SurfaceStyle.luminousRipple(
                context = context,
                startColor = Color.argb(220, 22, 22, 34),
                endColor = Color.argb(240, 14, 14, 22),
                rippleColor = pressed,
                strokeColor = Color.argb(55, 212, 175, 55),
                radiusDp = 16f
            )
            clipToOutline = true
            setOnClickListener { onOpenDetails() }
        }

        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }

        // Artwork header area (tapping opens details, never launches accidentally)
        val artBox = FrameLayout(context).apply {
            setBackgroundColor(surfaceRaised)
        }
        val validGridPath = gridCoverPath?.takeIf { File(it).exists() }
        val validHeroPath = heroBannerPath?.takeIf { File(it).exists() }
        val coverBitmap = (validGridPath ?: validHeroPath)?.let {
            SurfaceStyle.decodeSampledBitmap(it, maxDimPx = 720)
        }
        if (coverBitmap != null) {
            artBox.addView(
                ImageView(context).apply {
                    setImageBitmap(coverBitmap)
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                },
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            )
            artBox.addView(
                View(context).apply {
                    background = GradientDrawable(
                        GradientDrawable.Orientation.TOP_BOTTOM,
                        if (validGridPath != null) intArrayOf(0x000E1015, 0x6611111A)
                        else intArrayOf(0x220E1015, 0xEE11111A.toInt())
                    )
                },
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            )
        }
        val iconTile = FrameLayout(context).apply {
            isClickable = true
            isFocusable = true
            contentDescription = context.getString(R.string.cd_customize_game_icon, game.title)
            background = SurfaceStyle.rounded(context, Color.argb(200, 26, 26, 38), accentColor, 1f, radiusDp = 12f)
            clipToOutline = true
            setOnClickListener { onCustomizeIcon() }
            val iv = ImageView(context).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            iconSpec.applyTo(iv, padPx = 10.dp(context), accentColor = accentColor)
            addView(iv, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }
        if (validGridPath != null) {
            // Keep Steam Grid cover art unobstructed; tuck 48dp touch-target icon button neatly in top-end corner
            artBox.addView(
                iconTile,
                FrameLayout.LayoutParams(48.dp(context), 48.dp(context), Gravity.TOP or Gravity.END).apply {
                    topMargin = 6.dp(context)
                    marginEnd = 6.dp(context)
                }
            )
        } else {
            artBox.addView(
                iconTile,
                FrameLayout.LayoutParams(48.dp(context), 48.dp(context), Gravity.CENTER)
            )
        }
        val targetArtHeight = if (validGridPath != null) gridHeightDp else 96
        col.addView(artBox, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, targetArtHeight.dp(context)))

        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(10.dp(context), 8.dp(context), 10.dp(context), 10.dp(context))
        }
        body.addView(TextView(context).apply {
            text = game.title
            typeface = fonts.bodyBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTextColor(ink)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        val metaRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 1.dp(context), 0, 8.dp(context))
        }
        metaRow.addView(TextView(context).apply {
            text = if (validationOk) detectedEngine.displayName else context.getString(R.string.status_needs_check)
            typeface = fonts.bodyMedium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(if (validationOk) emerald else inkMuted)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        metaRow.addView(TextView(context).apply {
            text = context.getString(R.string.library_info_label)
            typeface = fonts.bodyMedium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(accentColor)
            setPadding(6.dp(context), 0, 0, 0)
        })
        body.addView(metaRow)
        body.addView(
            buildPlayButton(context, fonts, game.title, accentColor, pressed, validationOk, detectedEngine, onPlay),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 48.dp(context))
        )
        col.addView(body)

        cardFrame.addView(
            col,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        )
        return cardFrame
    }

    private fun buildPlayButton(
        context: Context,
        fonts: CwFonts,
        gameTitle: String,
        accentColor: Int,
        pressedColor: Int,
        verified: Boolean,
        engine: GameEngine,
        onPlay: () -> Unit
    ): TextView {
        val fill = if (verified) accentColor else Color.argb(65, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))
        val textCol = if (verified) contrastTextOn(accentColor) else ContextCompat.getColor(context, R.color.cw_ink)
        val label = "▶  ${context.getString(R.string.library_play_label)}"
        return TextView(context).apply {
            text = label
            typeface = fonts.bodyBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(textCol)
            gravity = Gravity.CENTER
            minHeight = 48.dp(context)
            setPadding(16.dp(context), 0, 16.dp(context), 0)
            isClickable = true
            isFocusable = true
            contentDescription = context.getString(R.string.cd_play_game, gameTitle)
            background = SurfaceStyle.ripple(context, fill, pressedColor, if (verified) Color.TRANSPARENT else accentColor, radiusDp = 12f)
            setOnClickListener { onPlay() }
        }
    }

    fun footer(context: Context, fonts: CwFonts): View {
        val inkSecondary = ContextCompat.getColor(context, R.color.cw_ink_secondary)
        val accent = ContextCompat.getColor(context, R.color.cw_accent)

        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = SurfaceStyle.gradientCard(
                context = context,
                startColor = Color.argb(190, 20, 20, 32),
                endColor = Color.argb(230, 10, 10, 16),
                strokeColor = Color.argb(45, 212, 175, 55),
                radiusDp = 16f
            )
            setPadding(18.dp(context), 16.dp(context), 18.dp(context), 16.dp(context))

            addView(TextView(context).apply {
                text = "◈ AETERNUM GAMING ECOSYSTEM"
                typeface = fonts.orbitronBold
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(accent)
                letterSpacing = 0.10f
                gravity = Gravity.CENTER
            })
            addView(TextView(context).apply {
                text = "Windows PC & GameMaker Runtime · Box64 & Vulkan Parity · AGPL-3.0"
                typeface = fonts.bodyRegular
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTextColor(inkSecondary)
                gravity = Gravity.CENTER
                setPadding(0, 4.dp(context), 0, 0)
            })
        }
    }
}
