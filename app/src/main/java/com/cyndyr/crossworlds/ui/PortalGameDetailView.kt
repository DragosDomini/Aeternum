package com.cyndyr.crossworlds.ui

import android.app.AlertDialog
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.cyndyr.crossworlds.data.GameEngine
import com.cyndyr.crossworlds.data.GameProfileStore
import com.cyndyr.crossworlds.data.GameStatsStore
import com.cyndyr.crossworlds.data.GameValidationInfo
import com.cyndyr.crossworlds.data.SaveManager
import com.cyndyr.crossworlds.data.ValidationStatus
import com.cyndyr.crossworlds.runtime.CrossworldsBackendManager
import java.io.File
import java.util.Locale

/**
 * Dedicated PS5-inspired cinematic Game Hub rendered inside Crossworlds Portal.
 * Combines full-bleed hero artwork, atmospheric translucent layers, live save/profile/backend
 * integration, and Deltarune chapter launching without leaving Portal mode.
 */
internal object PortalGameDetailView {

    fun build(
        context: Context,
        fonts: CwFonts,
        iconStore: IconStore,
        portalStore: PortalPreferencesStore,
        game: GameEntry,
        validation: GameValidationInfo?,
        chapterOptions: List<DeltaruneChapterOption>?,
        isWide: Boolean,
        onPlaySound: () -> Unit,
        onLaunchGame: (GameEntry, Int?) -> String?,
        onOpenStandardDetails: (GameEntry) -> Unit,
        onOpenProfile: (GameEntry) -> Unit,
        onOpenSaves: (GameEntry) -> Unit,
        onOpenAchievements: (GameEntry) -> Unit,
        onOpenArtwork: (GameEntry) -> Unit,
        onRescanGame: (GameEntry) -> Unit,
        onSelectChapterFolder: (GameEntry, Int) -> Unit,
        onClearChapterFolder: (GameEntry, Int) -> Unit,
        onBack: () -> Unit,
        onStateMutated: () -> Unit
    ): View {
        val settings = portalStore.loadSettings()
        val anim = settings.animationLevel
        val profile = GameProfileStore.load(context, game.uri)
        val displayTitle = profile.customName.ifBlank { game.title }
        val resolvedEngine = profile.resolveEngine(
            validation?.engine?.takeIf { it != GameEngine.UNKNOWN } ?: game.engine
        )
        val backend = CrossworldsBackendManager.forEngine(resolvedEngine)
        val backendSnap = backend.availability(context)
        val stats = GameStatsStore.getGameStats(context, game.uri)
        val liveSaves = SaveManager.listLiveSaves(context, game.uri)
        val backups = SaveManager.listBackups(context, game.uri)
        val isFav = game.uri in portalStore.getFavorites()
        val collections = portalStore.getCollections()
        val memberCollections = collections.entries.filter { game.uri in it.value }.map { it.key }
        val hasChapters = chapterOptions?.any { it.available } == true
        val launchKind = PortalUi.resolveLaunchAction(context, game, validation, profile, hasChapters)

        val root = FrameLayout(context).apply {
            setBackgroundColor(PortalPalette.bgDeep)
        }

        // Full-bleed atmospheric artwork backdrop
        val backdropPath = if (settings.showArtworkBackdrops) {
            iconStore.getGameHeroBanner(game.uri)?.takeIf { File(it).exists() }
                ?: iconStore.getGameGrid(game.uri)?.takeIf { File(it).exists() }
        } else null
        val backdropBmp = backdropPath?.let { BitmapFactory.decodeFile(it) }
        if (backdropBmp != null) {
            root.addView(
                ImageView(context).apply {
                    setImageBitmap(backdropBmp)
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    alpha = 0.42f
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                },
                FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
            )
        }
        root.addView(
            View(context).apply {
                background = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(
                        Color.argb(145, 6, 7, 10),
                        Color.argb(226, 10, 12, 18),
                        Color.argb(252, 6, 7, 10)
                    )
                )
            },
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        )

        val scroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            setBackgroundColor(Color.TRANSPARENT)
        }
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val hPad = if (isWide) 30.dp(context) else 18.dp(context)
            setPadding(hPad, 14.dp(context), hPad, 28.dp(context))
        }

        // Top back + collection badges bar
        val topRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        topRow.addView(PortalUi.silverPillButton(context, fonts, "←  Back", anim) {
            onPlaySound()
            onBack()
        })
        topRow.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
        topRow.addView(PortalUi.silverPillButton(context, fonts, if (isFav) "★ Favorited" else "☆ Favorite", anim) {
            onPlaySound()
            val added = portalStore.toggleFavorite(game.uri)
            Toast.makeText(context, if (added) "Added to Favorites" else "Removed from Favorites", Toast.LENGTH_SHORT).show()
            onStateMutated()
        })
        content.addView(topRow)
        content.addView(PortalUi.spacer(context, 18))

        // Cinematic Hero Header (icon + title + badges)
        val heroPanel = LinearLayout(context).apply {
            orientation = if (isWide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            gravity = if (isWide) Gravity.BOTTOM else Gravity.START
            background = SurfaceStyle.rounded(context, PortalPalette.surfaceTranslucent, PortalPalette.borderSubtle, 1f, radiusDp = 20f)
            setPadding(22.dp(context), 22.dp(context), 22.dp(context), 22.dp(context))
        }

        val artFrame = FrameLayout(context).apply {
            background = SurfaceStyle.rounded(context, PortalPalette.bgCharcoal, PortalPalette.gold, 1.5f, radiusDp = 16f)
            clipToOutline = true
        }
        val coverPath = iconStore.getGameGrid(game.uri)?.takeIf { File(it).exists() }
        val coverBmp = coverPath?.let { BitmapFactory.decodeFile(it) }
        if (coverBmp != null) {
            artFrame.addView(ImageView(context).apply {
                setImageBitmap(coverBmp)
                scaleType = ImageView.ScaleType.CENTER_CROP
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        } else {
            val iconView = ImageView(context).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            iconStore.getGameIcon(game.uri, displayTitle).applyTo(iconView, padPx = 18.dp(context), accentColor = PortalPalette.gold)
            artFrame.addView(iconView, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }
        val artSizeDp = if (isWide) 128 else 88
        heroPanel.addView(artFrame, LinearLayout.LayoutParams(artSizeDp.dp(context), artSizeDp.dp(context)).apply {
            if (isWide) marginEnd = 22.dp(context) else bottomMargin = 14.dp(context)
        })

        val heroMeta = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val badgeText = buildString {
            append(resolvedEngine.displayName.uppercase(Locale.US))
            validation?.developer?.takeIf { it.isNotBlank() }?.let { append(" · $it") }
            if (resolvedEngine == GameEngine.GAMEMAKER) {
                append(" · ${backend.id.shortName.uppercase(Locale.US)}")
            }
        }
        heroMeta.addView(TextView(context).apply {
            text = badgeText
            typeface = fonts.orbitronBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setTextColor(PortalPalette.gold)
            letterSpacing = 0.14f
        })
        heroMeta.addView(TextView(context).apply {
            text = displayTitle
            typeface = fonts.orbitronBlack
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (isWide) 28f else 22f)
            setTextColor(PortalPalette.inkWhite)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, 6.dp(context), 0, 6.dp(context))
        })
        val summaryLine = buildString {
            append(validation?.summary ?: "Imported folder")
            if (stats.totalPlaytimeMs > 0L) {
                append(" · Played ${GameStatsStore.formatDuration(stats.totalPlaytimeMs)}")
            }
            if (stats.launchCount > 0) {
                append(" (${stats.launchCount} launch${if (stats.launchCount == 1) "" else "es"})")
            }
        }
        heroMeta.addView(TextView(context).apply {
            text = summaryLine
            typeface = fonts.bodyRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(PortalPalette.inkSilver)
            setLineSpacing(2.dp(context).toFloat(), 1.15f)
        })
        if (profile.description.isNotBlank()) {
            heroMeta.addView(TextView(context).apply {
                text = profile.description
                typeface = fonts.bodyRegular
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(PortalPalette.inkMuted)
                setPadding(0, 8.dp(context), 0, 0)
            })
        }

        // Primary Action Row (honest launchability gating)
        val primaryActions = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
        val actionRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 16.dp(context), 0, 0)
        }
        when (launchKind) {
            GameLaunchActionKind.PLAY -> {
                val playLabel = if (stats.launchCount > 0) "▶  CONTINUE" else "▶  PLAY NOW"
                actionRow.addView(PortalUi.goldPrimaryButton(context, fonts, playLabel, anim) {
                    onPlaySound()
                    val err = onLaunchGame(game, null)
                    if (err != null) {
                        Toast.makeText(context, err, Toast.LENGTH_LONG).show()
                    }
                }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 48.dp(context)).apply {
                    marginEnd = 10.dp(context)
                })
            }
            GameLaunchActionKind.INSPECT_ONLY -> {
                actionRow.addView(PortalUi.goldOutlineButton(context, fonts, "OPEN INSPECTOR", anim) {
                    onPlaySound()
                    val err = onLaunchGame(game, null)
                    if (err != null) {
                        Toast.makeText(context, err, Toast.LENGTH_LONG).show()
                    }
                }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 48.dp(context)).apply {
                    marginEnd = 10.dp(context)
                })
            }
            GameLaunchActionKind.NEEDS_VERIFICATION -> {
                actionRow.addView(PortalUi.goldOutlineButton(context, fonts, "VERIFY FOLDER", anim) {
                    onPlaySound()
                    onRescanGame(game)
                }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 48.dp(context)).apply {
                    marginEnd = 10.dp(context)
                })
            }
            GameLaunchActionKind.BACKEND_UNAVAILABLE -> {
                actionRow.addView(TextView(context).apply {
                    text = "Butterscotch native library unavailable for device ABI"
                    typeface = fonts.monoRegular
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setTextColor(PortalPalette.warnAmber)
                    gravity = Gravity.CENTER_VERTICAL
                    minHeight = 48.dp(context)
                    setPadding(0, 0, 12.dp(context), 0)
                })
            }
        }
        actionRow.addView(PortalUi.silverPillButton(context, fonts, "Game Profile", anim) {
            onPlaySound()
            onOpenProfile(game)
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 48.dp(context)).apply {
            marginEnd = 8.dp(context)
        })
        actionRow.addView(PortalUi.silverPillButton(context, fonts, "Saves (${liveSaves.size})", anim) {
            onPlaySound()
            onOpenSaves(game)
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 48.dp(context)).apply {
            marginEnd = 8.dp(context)
        })
        actionRow.addView(PortalUi.silverPillButton(context, fonts, "Collections (${memberCollections.size})", anim) {
            onPlaySound()
            showCollectionMembershipDialog(context, portalStore, game, onStateMutated)
        })
        primaryActions.addView(actionRow)
        heroMeta.addView(primaryActions)

        heroPanel.addView(heroMeta, LinearLayout.LayoutParams(
            if (isWide) 0 else LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
            if (isWide) 1f else 0f
        ))
        content.addView(heroPanel)
        content.addView(PortalUi.spacer(context, 16))

        // Honest availability note when non-playable
        if (launchKind != GameLaunchActionKind.PLAY) {
            val noticeMsg = when (launchKind) {
                GameLaunchActionKind.INSPECT_ONLY ->
                    "This game profile is configured for Inspector Only mode. Change Runtime Mode in Game Profile to enable Butterscotch launch."
                GameLaunchActionKind.NEEDS_VERIFICATION ->
                    "This folder has not verified a supported GameMaker data file yet. Use Verify Folder to re-scan."
                GameLaunchActionKind.BACKEND_UNAVAILABLE ->
                    "libbutterscotch.so is not packaged for this device ABI, so execution is disabled."
                GameLaunchActionKind.PLAY -> ""
            }
            content.addView(TextView(context).apply {
                text = noticeMsg
                typeface = fonts.bodyRegular
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(PortalPalette.inkSilver)
                background = SurfaceStyle.rounded(context, PortalPalette.surfaceTranslucent, PortalPalette.warnAmber, 1f, radiusDp = 12f)
                setPadding(16.dp(context), 12.dp(context), 16.dp(context), 12.dp(context))
            })
            content.addView(PortalUi.spacer(context, 16))
        }

        // Deltarune Chapters hub section if applicable
        if (!chapterOptions.isNullOrEmpty()) {
            content.addView(PortalUi.sectionHeader(context, fonts, "CHAPTERS", "Direct launch or link per-chapter folders"))
            val chapScroll = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
            val chapRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            chapterOptions.forEach { ch ->
                val card = PortalUi.focusableCard(context, anim, radiusDp = 14f) {
                    onPlaySound()
                    if (ch.available) {
                        val err = onLaunchGame(game, ch.number)
                        if (err != null) {
                            Toast.makeText(context, err, Toast.LENGTH_LONG).show()
                        }
                    } else {
                        onSelectChapterFolder(game, ch.number)
                    }
                }.apply {
                    setPadding(16.dp(context), 14.dp(context), 16.dp(context), 14.dp(context))
                    addView(TextView(context).apply {
                        text = ch.label
                        typeface = fonts.orbitronBold
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                        setTextColor(if (ch.available) PortalPalette.goldSoft else PortalPalette.inkSilver)
                    })
                    addView(TextView(context).apply {
                        text = when {
                            !ch.customFolderName.isNullOrBlank() && ch.available -> ch.customFolderName
                            !ch.customFolderName.isNullOrBlank() -> "${ch.customFolderName} · ${ch.statusLabel ?: "Unavailable"}"
                            ch.available -> "Ready to play"
                            !ch.statusLabel.isNullOrBlank() && ch.statusLabel != "Not found" -> ch.statusLabel
                            else -> "Select folder"
                        }
                        typeface = fonts.bodyRegular
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        setTextColor(if (ch.available) PortalPalette.okEmerald else PortalPalette.inkMuted)
                        setPadding(0, 4.dp(context), 0, 8.dp(context))
                    })
                    if (ch.customFolderUri != null) {
                        addView(PortalUi.silverPillButton(context, fonts, "Reset Folder", anim) {
                            onPlaySound()
                            onClearChapterFolder(game, ch.number)
                        })
                    }
                }
                chapRow.addView(card, LinearLayout.LayoutParams(178.dp(context), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = 10.dp(context)
                })
            }
            chapScroll.addView(chapRow)
            content.addView(chapScroll)
            content.addView(PortalUi.spacer(context, 18))
        }

        // Layered Metadata & Runtime Specifications Grid
        val panelsRow = LinearLayout(context).apply {
            orientation = if (isWide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        }

        val specPanel = buildTranslucentPanel(context, fonts, "GAME & ENGINE SPECIFICATIONS")
        addSpecLine(specPanel, fonts, "Engine", resolvedEngine.displayName)
        addSpecLine(
            specPanel,
            fonts,
            "Status",
            when (validation?.status) {
                ValidationStatus.VALID_GAMEMAKER -> "Verified"
                ValidationStatus.MISSING_DATA_FILE -> "Missing data files"
                ValidationStatus.INVALID_CONTAINER -> "Invalid container"
                ValidationStatus.UNREADABLE, null -> "Pending / Unreadable"
            }
        )
        validation?.dataFileName?.let { addSpecLine(specPanel, fonts, "Data File", it) }
        validation?.bytecodeVersion?.let { addSpecLine(specPanel, fonts, "Bytecode", "v$it") }
        validation?.engineVersion?.let { addSpecLine(specPanel, fonts, "Engine Version", it) }
        validation?.scriptingBackend?.let { addSpecLine(specPanel, fonts, "Scripting", it) }
        validation?.windowSize?.let { addSpecLine(specPanel, fonts, "Resolution", it) }
        addSpecLine(specPanel, fonts, "Backend", "${backend.id.displayName} (${backendSnap.availability.label})")
        addSpecLine(specPanel, fonts, "OS Spoofing", profile.reportedOsMode.label)

        val historyPanel = buildTranslucentPanel(context, fonts, "PROFILE, SAVES & ACTIVITY")
        addSpecLine(historyPanel, fonts, "Playtime", if (stats.totalPlaytimeMs > 0L) GameStatsStore.formatDuration(stats.totalPlaytimeMs) else "No recorded sessions")
        addSpecLine(historyPanel, fonts, "Launches", "${stats.launchCount}")
        addSpecLine(historyPanel, fonts, "Last Played", GameStatsStore.formatTimestamp(stats.lastPlayedMs))
        addSpecLine(historyPanel, fonts, "Live Save Files", "${liveSaves.size}")
        addSpecLine(historyPanel, fonts, "Save Backups", "${backups.size}")
        addSpecLine(historyPanel, fonts, "Auto-Backup", if (profile.autoBackupBeforeLaunch) "Enabled" else "Disabled")
        addSpecLine(historyPanel, fonts, "Collections", if (memberCollections.isEmpty()) "None" else memberCollections.joinToString(", "))

        if (isWide) {
            panelsRow.addView(specPanel, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = 14.dp(context)
            })
            panelsRow.addView(historyPanel, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        } else {
            panelsRow.addView(specPanel, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = 12.dp(context)
            })
            panelsRow.addView(historyPanel, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        content.addView(panelsRow)
        content.addView(PortalUi.spacer(context, 16))

        // Contextual management strip
        content.addView(PortalUi.sectionHeader(context, fonts, "MANAGEMENT & ARTWORK"))
        val utilScroll = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
        val utilRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        listOf(
            "Artwork (SteamGridDB)" to { onOpenArtwork(game) },
            "Achievements" to { onOpenAchievements(game) },
            "Re-scan Folder" to { onRescanGame(game) },
            "Full Details Dialog" to { onOpenStandardDetails(game) }
        ).forEachIndexed { idx, (label, action) ->
            utilRow.addView(PortalUi.silverPillButton(context, fonts, label, anim) {
                onPlaySound()
                action()
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 48.dp(context)).apply {
                if (idx > 0) marginStart = 8.dp(context)
            })
        }
        utilScroll.addView(utilRow)
        content.addView(utilScroll)

        scroll.addView(content)
        root.addView(scroll, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        return root
    }

    private fun buildTranslucentPanel(context: Context, fonts: CwFonts, title: String): LinearLayout {
        val panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = SurfaceStyle.rounded(context, PortalPalette.surfaceTranslucent, PortalPalette.borderSubtle, 1f, radiusDp = 16f)
            setPadding(18.dp(context), 16.dp(context), 18.dp(context), 16.dp(context))
        }
        panel.addView(TextView(context).apply {
            text = title
            typeface = fonts.orbitronBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setTextColor(PortalPalette.gold)
            letterSpacing = 0.14f
            setPadding(0, 0, 0, 10.dp(context))
        })
        return panel
    }

    private fun addSpecLine(parent: LinearLayout, fonts: CwFonts, key: String, value: String) {
        val row = LinearLayout(parent.context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 5.dp(parent.context), 0, 5.dp(parent.context))
        }
        row.addView(TextView(parent.context).apply {
            text = key
            typeface = fonts.bodyMedium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(PortalPalette.inkMuted)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.42f))
        row.addView(TextView(parent.context).apply {
            text = value
            typeface = fonts.bodyBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(PortalPalette.inkWhite)
            gravity = Gravity.END
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.58f))
        parent.addView(row)
    }

    fun showCollectionMembershipDialog(
        context: Context,
        portalStore: PortalPreferencesStore,
        game: GameEntry,
        onDone: () -> Unit
    ) {
        val collections = portalStore.getCollections()
        if (collections.isEmpty()) {
            Toast.makeText(context, "Create a collection first in the Collections tab.", Toast.LENGTH_SHORT).show()
            return
        }
        val names = collections.keys.toTypedArray()
        val checked = BooleanArray(names.size) { idx -> game.uri in (collections[names[idx]] ?: emptySet()) }
        AlertDialog.Builder(context)
            .setTitle("Collections for ${game.title}")
            .setMultiChoiceItems(names, checked) { _, which, isChecked ->
                checked[which] = isChecked
                portalStore.setGameInCollection(names[which], game.uri, isChecked)
            }
            .setPositiveButton("Done") { _, _ -> onDone() }
            .show()
    }
}
