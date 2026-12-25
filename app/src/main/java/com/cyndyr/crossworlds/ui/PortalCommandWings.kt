package com.cyndyr.crossworlds.ui

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Color
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.cyndyr.crossworlds.data.GameEngine
import com.cyndyr.crossworlds.data.GameProfileStore
import com.cyndyr.crossworlds.data.GameStatsStore
import com.cyndyr.crossworlds.data.GameValidationInfo
import com.cyndyr.crossworlds.runtime.BackendAvailability
import com.cyndyr.crossworlds.runtime.CrossworldsBackendManager
import com.cyndyr.crossworlds.runtime.DeviceGraphicsCapabilities
import java.io.File

/**
 * Modular wing components for the symmetrical three-wing Aeternum Portal command lounge
 * and adaptive collapsible drawers for compact/portrait displays.
 */
internal object PortalCommandWings {

    fun wingWidthDp(context: Context): Int {
        val dm = context.resources.displayMetrics
        val widthDp = dm.widthPixels / dm.density
        return when {
            widthDp >= 1080f -> 244
            widthDp >= 860f -> 220
            else -> 194
        }
    }

    /**
     * Compact 48dp+ quick-jump game row for the Left Wing library shelf
     * and the collapsible portrait Library drawer.
     */
    fun buildWingGameRow(
        context: Context,
        fonts: CwFonts,
        iconStore: IconStore,
        game: GameEntry,
        validation: GameValidationInfo?,
        isSelected: Boolean,
        isFav: Boolean,
        playtimeMs: Long,
        anim: PortalAnimationLevel,
        onFocusGame: (GameEntry) -> Unit,
        onClickGame: (GameEntry) -> Unit,
        onLongClickGame: (GameEntry) -> Unit
    ): View {
        val profile = GameProfileStore.load(context, game.uri)
        val displayTitle = profile.customName.ifBlank { game.title }
        val eng = profile.resolveEngine(validation?.engine?.takeIf { it != GameEngine.UNKNOWN } ?: game.engine)

        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = 48.dp(context)
            setPadding(8.dp(context), 6.dp(context), 8.dp(context), 6.dp(context))
            isClickable = true
            isFocusable = true
            contentDescription = displayTitle
            background = wingRowBackground(context, active = isSelected, focused = false)
            setOnFocusChangeListener { v, hasFocus ->
                v.background = wingRowBackground(context, active = isSelected, focused = hasFocus)
                PortalUi.applyFocusScale(v, hasFocus, anim)
                if (hasFocus) onFocusGame(game)
            }
            setOnClickListener { onClickGame(game) }
            setOnLongClickListener {
                onLongClickGame(game)
                true
            }
        }

        // Subtle celestial-gold active bar on the left edge
        row.addView(
            View(context).apply {
                background = SurfaceStyle.rounded(
                    context,
                    if (isSelected) PortalPalette.gold else Color.TRANSPARENT,
                    Color.TRANSPARENT,
                    0f,
                    radiusDp = 2f
                )
            },
            LinearLayout.LayoutParams(3.dp(context), 28.dp(context)).apply { marginEnd = 8.dp(context) }
        )

        val thumb = FrameLayout(context).apply {
            background = SurfaceStyle.rounded(context, PortalPalette.bgCharcoal, PortalPalette.silverHairline, 0.8f, radiusDp = 8f)
            clipToOutline = true
        }
        val cover = iconStore.getGameGrid(game.uri)?.takeIf { File(it).exists() }
            ?: iconStore.getGameHeroBanner(game.uri)?.takeIf { File(it).exists() }
        val bmp = cover?.let { BitmapFactory.decodeFile(it) }
        if (bmp != null) {
            thumb.addView(
                ImageView(context).apply {
                    setImageBitmap(bmp)
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                },
                FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
            )
        } else {
            val iv = ImageView(context).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
            iconStore.getGameIcon(game.uri, displayTitle).applyTo(iv, padPx = 5.dp(context), accentColor = PortalPalette.gold)
            thumb.addView(iv, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }
        row.addView(thumb, LinearLayout.LayoutParams(34.dp(context), 34.dp(context)).apply { marginEnd = 9.dp(context) })

        val meta = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        meta.addView(TextView(context).apply {
            text = if (isFav) "★ $displayTitle" else displayTitle
            typeface = fonts.bodyBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
            setTextColor(if (isSelected) PortalPalette.goldSoft else PortalPalette.inkWhite)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        meta.addView(TextView(context).apply {
            val pt = if (playtimeMs > 0L) " · ${GameStatsStore.formatDuration(playtimeMs)}" else ""
            text = "${eng.displayName}$pt"
            typeface = fonts.monoRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.8f)
            setTextColor(PortalPalette.inkMuted)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        row.addView(meta, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        return row
    }

    private fun wingRowBackground(context: Context, active: Boolean, focused: Boolean) = SurfaceStyle.rounded(
        context,
        fillColor = when {
            focused -> PortalPalette.surfaceFocus
            active -> PortalPalette.goldDim
            else -> Color.argb(90, 20, 24, 34)
        },
        strokeColor = when {
            focused -> PortalPalette.goldSoft
            active -> PortalPalette.goldHairline
            else -> Color.TRANSPARENT
        },
        strokeWidthDp = if (focused) 1.6f else if (active) 1f else 0f,
        radiusDp = 10f
    )

    /**
     * Right Wing of the wide symmetrical command lounge:
     * Control Center trigger, Collections/Favorites, Backend Readiness,
     * System Telemetry, Add Game, and Exit Portal.
     */
    fun buildRightCommandWing(
        context: Context,
        fonts: CwFonts,
        portalStore: PortalPreferencesStore,
        games: List<GameEntry>,
        anim: PortalAnimationLevel,
        widthDp: Int,
        onPlaySound: () -> Unit,
        onOpenControlCenter: () -> Unit,
        onNavigateSection: (PortalSection) -> Unit,
        onOpenCollection: (String) -> Unit,
        onCreateCollection: () -> Unit,
        onImportGame: () -> Unit,
        onExitPortal: () -> Unit
    ): View {
        val wing = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(PortalPalette.wingGlass)
            setPadding(12.dp(context), 14.dp(context), 12.dp(context), 12.dp(context))
        }

        // Header emblem matching left wing symmetry
        wing.addView(TextView(context).apply {
            text = "COMMAND DECK"
            typeface = fonts.orbitronBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(PortalPalette.inkWhite)
            letterSpacing = 0.12f
        })
        wing.addView(TextView(context).apply {
            text = "DISCOVERY · STATUS"
            typeface = fonts.orbitronBlack
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
            setTextColor(PortalPalette.gold)
            letterSpacing = 0.18f
            setPadding(0, 1.dp(context), 0, 8.dp(context))
        })
        wing.addView(
            View(context).apply { setBackgroundColor(PortalPalette.goldHairline) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply { bottomMargin = 10.dp(context) }
        )

        // Control Center quick launch
        wing.addView(
            PortalUi.silverPillButton(context, fonts, "◈ Control Center", anim) {
                onPlaySound()
                onOpenControlCenter()
            },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 48.dp(context)).apply {
                bottomMargin = 10.dp(context)
            }
        )

        val scroll = ScrollView(context).apply { isVerticalScrollBarEnabled = false }
        val stack = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

        // 1. Collections & Favorites module
        stack.addView(
            buildCollectionsModule(
                context = context,
                fonts = fonts,
                portalStore = portalStore,
                games = games,
                anim = anim,
                onPlaySound = onPlaySound,
                onOpenCollectionsSection = { onNavigateSection(PortalSection.COLLECTIONS) },
                onOpenCollection = onOpenCollection,
                onCreateCollection = onCreateCollection
            ),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = 10.dp(context)
            }
        )

        // 2. Backend Readiness module
        stack.addView(
            buildBackendsModule(
                context = context,
                fonts = fonts,
                anim = anim,
                onPlaySound = onPlaySound,
                onOpenBackends = { onNavigateSection(PortalSection.BACKENDS) }
            ),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = 10.dp(context)
            }
        )

        // 3. System Telemetry module
        stack.addView(
            buildTelemetryModule(
                context = context,
                fonts = fonts,
                anim = anim,
                onPlaySound = onPlaySound,
                onOpenPerformance = { onNavigateSection(PortalSection.PERFORMANCE) }
            ),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = 8.dp(context)
            }
        )

        scroll.addView(stack)
        wing.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        // Bottom actions symmetrical to left wing bottom controls
        wing.addView(
            View(context).apply { setBackgroundColor(PortalPalette.silverHairline) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply {
                topMargin = 6.dp(context)
                bottomMargin = 8.dp(context)
            }
        )
        wing.addView(
            PortalUi.silverPillButton(context, fonts, "+ Add Game", anim) {
                onPlaySound()
                onImportGame()
            },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 48.dp(context)).apply {
                bottomMargin = 8.dp(context)
            }
        )
        wing.addView(
            PortalUi.goldOutlineButton(context, fonts, "EXIT PORTAL", anim) {
                onPlaySound()
                onExitPortal()
            },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 48.dp(context))
        )

        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(View(context).apply { setBackgroundColor(PortalPalette.silverHairline) }, LinearLayout.LayoutParams(1, LinearLayout.LayoutParams.MATCH_PARENT))
            addView(wing, LinearLayout.LayoutParams(widthDp.dp(context), LinearLayout.LayoutParams.MATCH_PARENT))
        }
    }

    fun buildCollectionsModule(
        context: Context,
        fonts: CwFonts,
        portalStore: PortalPreferencesStore,
        games: List<GameEntry>,
        anim: PortalAnimationLevel,
        onPlaySound: () -> Unit,
        onOpenCollectionsSection: () -> Unit,
        onOpenCollection: (String) -> Unit,
        onCreateCollection: () -> Unit
    ): View {
        val favorites = portalStore.getFavorites()
        val favCount = games.count { it.uri in favorites }
        val collections = portalStore.getCollections()

        val card = moduleShell(context)
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, 6.dp(context))
        }
        header.addView(TextView(context).apply {
            text = "COLLECTIONS"
            typeface = fonts.orbitronBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.8f)
            setTextColor(PortalPalette.gold)
            letterSpacing = 0.14f
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(TextView(context).apply {
            text = "+ New"
            typeface = fonts.bodyBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(PortalPalette.inkSilver)
            gravity = Gravity.CENTER
            minWidth = 48.dp(context)
            minHeight = 48.dp(context)
            isClickable = true
            isFocusable = true
            contentDescription = "Create collection"
            background = SurfaceStyle.rounded(context, Color.TRANSPARENT, PortalPalette.silverHairline, 0.8f, radiusDp = 8f)
            setOnClickListener {
                onPlaySound()
                onCreateCollection()
            }
        })
        card.addView(header)

        // Favorites row
        card.addView(
            PortalUi.focusableCard(context, anim, radiusDp = 9f) {
                onPlaySound()
                onOpenCollectionsSection()
            }.apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = 48.dp(context)
                setPadding(10.dp(context), 6.dp(context), 10.dp(context), 6.dp(context))
                addView(TextView(context).apply {
                    text = "★ Favorites"
                    typeface = fonts.bodyBold
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setTextColor(PortalPalette.inkWhite)
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                addView(TextView(context).apply {
                    text = favCount.toString()
                    typeface = fonts.monoBold
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    setTextColor(PortalPalette.goldSoft)
                })
            },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = 5.dp(context)
            }
        )

        if (collections.isEmpty()) {
            card.addView(TextView(context).apply {
                text = "Tap + New to organize custom shelves."
                typeface = fonts.bodyRegular
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTextColor(PortalPalette.inkMuted)
                setPadding(4.dp(context), 2.dp(context), 4.dp(context), 2.dp(context))
            })
        } else {
            collections.entries.take(4).forEach { (name, uris) ->
                val count = games.count { it.uri in uris }
                card.addView(
                    PortalUi.focusableCard(context, anim, radiusDp = 9f) {
                        onPlaySound()
                        onOpenCollection(name)
                    }.apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        minimumHeight = 48.dp(context)
                        setPadding(10.dp(context), 6.dp(context), 10.dp(context), 6.dp(context))
                        addView(TextView(context).apply {
                            text = name
                            typeface = fonts.bodyMedium
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f)
                            setTextColor(PortalPalette.inkSilver)
                            maxLines = 1
                            ellipsize = TextUtils.TruncateAt.END
                        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                        addView(TextView(context).apply {
                            text = count.toString()
                            typeface = fonts.monoRegular
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.8f)
                            setTextColor(PortalPalette.gold)
                        })
                    },
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = 5.dp(context)
                    }
                )
            }
        }
        return card
    }

    fun buildBackendsModule(
        context: Context,
        fonts: CwFonts,
        anim: PortalAnimationLevel,
        onPlaySound: () -> Unit,
        onOpenBackends: () -> Unit
    ): View {
        val snaps = CrossworldsBackendManager.snapshotAll(context)
        val card = PortalUi.focusableCard(context, anim, radiusDp = 12f) {
            onPlaySound()
            onOpenBackends()
        }.apply {
            setPadding(12.dp(context), 10.dp(context), 12.dp(context), 10.dp(context))
            background = SurfaceStyle.rounded(context, Color.argb(145, 18, 22, 32), PortalPalette.silverHairline, 0.9f, radiusDp = 12f)
        }

        card.addView(TextView(context).apply {
            text = "BACKENDS"
            typeface = fonts.orbitronBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.8f)
            setTextColor(PortalPalette.gold)
            letterSpacing = 0.14f
            setPadding(0, 0, 0, 6.dp(context))
        })

        snaps.forEach { snap ->
            val dotColor = when (snap.availability) {
                BackendAvailability.READY -> PortalPalette.okEmerald
                BackendAvailability.OPTIONAL_NOT_INSTALLED -> PortalPalette.inkMuted
                BackendAvailability.PACKAGE_MISSING -> PortalPalette.warnAmber
                else -> PortalPalette.errRed
            }
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 3.dp(context), 0, 3.dp(context))
            }
            row.addView(TextView(context).apply {
                text = "● "
                setTextColor(dotColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
            })
            row.addView(TextView(context).apply {
                text = snap.id.shortName
                typeface = fonts.bodyBold
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTextColor(PortalPalette.inkWhite)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(TextView(context).apply {
                text = snap.availability.label
                typeface = fonts.monoRegular
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                setTextColor(dotColor)
                maxLines = 1
            })
            card.addView(row)
        }
        return card
    }

    fun buildTelemetryModule(
        context: Context,
        fonts: CwFonts,
        anim: PortalAnimationLevel,
        onPlaySound: () -> Unit,
        onOpenPerformance: () -> Unit
    ): View {
        val caps = DeviceGraphicsCapabilities.probe(context)
        val total = caps.totalRamMb.coerceAtLeast(1L)
        val usedFraction = ((total - caps.availableRamMb).coerceAtLeast(0L).toFloat() / total.toFloat()).coerceIn(0f, 1f)

        val card = PortalUi.focusableCard(context, anim, radiusDp = 12f) {
            onPlaySound()
            onOpenPerformance()
        }.apply {
            setPadding(12.dp(context), 10.dp(context), 12.dp(context), 10.dp(context))
            background = SurfaceStyle.rounded(context, Color.argb(145, 18, 22, 32), PortalPalette.silverHairline, 0.9f, radiusDp = 12f)
        }

        card.addView(TextView(context).apply {
            text = "SYSTEM TELEMETRY"
            typeface = fonts.orbitronBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.8f)
            setTextColor(PortalPalette.gold)
            letterSpacing = 0.14f
            setPadding(0, 0, 0, 4.dp(context))
        })

        card.addView(
            PortalUi.capabilityMeter(
                context = context,
                fonts = fonts,
                label = "Memory",
                valueText = "${caps.availableRamMb} MB free",
                fraction = usedFraction,
                accentColor = if (usedFraction > 0.85f) PortalPalette.warnAmber else PortalPalette.silverAccent
            )
        )

        card.addView(TextView(context).apply {
            text = "${caps.glesLabel} · ${caps.cpuCores} cores"
            typeface = fonts.monoRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            setTextColor(PortalPalette.inkSilver)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, 4.dp(context), 0, 0)
        })
        card.addView(TextView(context).apply {
            text = caps.vulkanLabel
            typeface = fonts.monoRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.8f)
            setTextColor(PortalPalette.inkMuted)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, 2.dp(context), 0, 0)
        })
        return card
    }

    /**
     * Collapsible command drawer used on compact/portrait screens so users can expand
     * Library, Collections, and Backends/Telemetry beneath the central showcase.
     */
    fun buildCompactCollapsibleDrawer(
        context: Context,
        fonts: CwFonts,
        title: String,
        badge: String,
        initiallyExpanded: Boolean,
        anim: PortalAnimationLevel,
        onPlaySound: () -> Unit,
        onToggle: (Boolean) -> Unit,
        bodyContent: View
    ): View {
        var expanded = initiallyExpanded
        val wrap = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = SurfaceStyle.rounded(context, PortalPalette.wingGlass, PortalPalette.silverHairline, 0.9f, radiusDp = 14f)
            clipToOutline = true
        }
        val chevron = TextView(context).apply {
            text = if (expanded) "▾" else "▸"
            setTextColor(PortalPalette.gold)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(0, 0, 8.dp(context), 0)
        }
        val bodyHolder = FrameLayout(context).apply {
            visibility = if (expanded) View.VISIBLE else View.GONE
            setPadding(12.dp(context), 0, 12.dp(context), 12.dp(context))
            addView(bodyContent, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        }
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = 48.dp(context)
            setPadding(14.dp(context), 0, 14.dp(context), 0)
            isClickable = true
            isFocusable = true
            contentDescription = title
            setOnFocusChangeListener { v, hasFocus ->
                v.setBackgroundColor(if (hasFocus) PortalPalette.surfaceFocus else Color.TRANSPARENT)
                PortalUi.applyFocusScale(v, hasFocus, anim)
            }
            setOnClickListener {
                expanded = !expanded
                chevron.text = if (expanded) "▾" else "▸"
                bodyHolder.visibility = if (expanded) View.VISIBLE else View.GONE
                onPlaySound()
                onToggle(expanded)
            }
        }
        header.addView(chevron)
        header.addView(TextView(context).apply {
            text = title
            typeface = fonts.orbitronBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setTextColor(PortalPalette.inkWhite)
            letterSpacing = 0.12f
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        if (badge.isNotBlank()) {
            header.addView(TextView(context).apply {
                text = badge
                typeface = fonts.monoRegular
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                setTextColor(PortalPalette.goldSoft)
            })
        }
        wrap.addView(header, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 48.dp(context)))
        wrap.addView(bodyHolder, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        return wrap
    }

    private fun moduleShell(context: Context): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = SurfaceStyle.rounded(context, Color.argb(145, 18, 22, 32), PortalPalette.silverHairline, 0.9f, radiusDp = 12f)
        setPadding(12.dp(context), 6.dp(context), 12.dp(context), 10.dp(context))
    }
}
