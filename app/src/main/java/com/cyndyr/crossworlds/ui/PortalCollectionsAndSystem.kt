package com.cyndyr.crossworlds.ui

import android.app.AlertDialog
import android.content.Context
import android.graphics.BitmapFactory
import android.os.Build
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.cyndyr.crossworlds.data.CrossworldsStorage
import com.cyndyr.crossworlds.data.GameProfileStore
import com.cyndyr.crossworlds.data.GameStatsStore
import com.cyndyr.crossworlds.data.GameValidationInfo
import com.cyndyr.crossworlds.runtime.BackendAvailability
import com.cyndyr.crossworlds.runtime.BackendPackageManager
import com.cyndyr.crossworlds.runtime.ButterscotchRuntimeStatus
import com.cyndyr.crossworlds.runtime.CheatsStore
import com.cyndyr.crossworlds.runtime.ControllerStore
import com.cyndyr.crossworlds.runtime.CrossworldsBackendManager
import com.cyndyr.crossworlds.runtime.DeviceGraphicsCapabilities
import com.cyndyr.crossworlds.runtime.PackageInstallResult
import com.cyndyr.crossworlds.runtime.WidescreenMode
import java.io.File

/**
 * Secondary Portal sections: Collections, Discover / Backends, Performance / System, and Settings.
 * Connected directly to real Crossworlds stores with zero fabricated data.
 */
internal object PortalCollectionsAndSystem {

    fun buildCollectionsView(
        context: Context,
        fonts: CwFonts,
        iconStore: IconStore,
        portalStore: PortalPreferencesStore,
        games: List<GameEntry>,
        selectedCollectionName: String?,
        isWide: Boolean,
        anim: PortalAnimationLevel,
        onPlaySound: () -> Unit,
        onSelectCollection: (String?) -> Unit,
        onOpenGameHub: (GameEntry) -> Unit,
        onLaunchGame: (GameEntry) -> Unit,
        onRefresh: () -> Unit
    ): View {
        val scroll = ScrollView(context).apply { isVerticalScrollBarEnabled = false }
        val hPad = if (isWide) 28.dp(context) else 18.dp(context)
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(hPad, 14.dp(context), hPad, 28.dp(context))
        }

        val collections = portalStore.getCollections()
        val favorites = portalStore.getFavorites()

        col.addView(
            PortalUi.sectionHeader(
                context,
                fonts,
                title = "COLLECTIONS",
                subtitle = "Organize titles into custom shelves without duplicating files",
                actionLabel = "+ New Collection",
                animLevel = anim
            ) {
                onPlaySound()
                promptCreateCollection(context, portalStore) { createdName ->
                    onSelectCollection(createdName)
                    onRefresh()
                }
            }
        )

        // Collection selector cards row (Favorites + User collections)
        val rowScroll = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }

        val favCard = buildCollectionPillCard(
            context,
            fonts,
            name = "★ Favorites",
            count = games.count { it.uri in favorites },
            active = selectedCollectionName == COLLECTION_FAVORITES,
            anim = anim
        ) {
            onPlaySound()
            onSelectCollection(COLLECTION_FAVORITES)
        }
        row.addView(favCard, LinearLayout.LayoutParams(170.dp(context), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            marginEnd = 10.dp(context)
        })

        collections.forEach { (name, uris) ->
            val card = buildCollectionPillCard(
                context,
                fonts,
                name = name,
                count = games.count { it.uri in uris },
                active = selectedCollectionName == name,
                anim = anim
            ) {
                onPlaySound()
                onSelectCollection(name)
            }
            row.addView(card, LinearLayout.LayoutParams(170.dp(context), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = 10.dp(context)
            })
        }
        rowScroll.addView(row)
        col.addView(rowScroll)
        col.addView(PortalUi.spacer(context, 18))

        val activeName = when {
            selectedCollectionName == COLLECTION_FAVORITES -> COLLECTION_FAVORITES
            selectedCollectionName != null && collections.containsKey(selectedCollectionName) -> selectedCollectionName
            collections.isNotEmpty() -> collections.keys.first()
            else -> COLLECTION_FAVORITES
        }

        if (activeName == COLLECTION_FAVORITES) {
            val favGames = games.filter { it.uri in favorites }
            col.addView(PortalUi.sectionHeader(context, fonts, "FAVORITES (${favGames.size})", "Quick-access starred titles"))
            renderCollectionGames(context, fonts, iconStore, portalStore, favGames, null, isWide, anim, onPlaySound, onOpenGameHub, onLaunchGame, onRefresh, col)
        } else {
            val memberUris = collections[activeName] ?: emptySet()
            val memberGames = games.filter { it.uri in memberUris }

            col.addView(PortalUi.sectionHeader(context, fonts, "${activeName.uppercase()} (${memberGames.size})", "Custom collection"))
            val actionsScroll = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
            val actionsRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            actionsRow.addView(PortalUi.goldOutlineButton(context, fonts, "Manage Games", anim) {
                onPlaySound()
                promptEditCollectionMembers(context, portalStore, activeName, games, onRefresh)
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 48.dp(context)).apply {
                marginEnd = 8.dp(context)
            })
            actionsRow.addView(PortalUi.silverPillButton(context, fonts, "Rename", anim) {
                onPlaySound()
                promptRenameCollection(context, portalStore, activeName) { newName ->
                    onSelectCollection(newName)
                    onRefresh()
                }
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 48.dp(context)).apply {
                marginEnd = 8.dp(context)
            })
            actionsRow.addView(PortalUi.silverPillButton(context, fonts, "Delete Collection", anim) {
                onPlaySound()
                AlertDialog.Builder(context)
                    .setTitle("Delete \"$activeName\"?")
                    .setMessage("This removes the collection list only. Your imported games and saves stay untouched.")
                    .setPositiveButton("Delete") { _, _ ->
                        portalStore.deleteCollection(activeName)
                        onSelectCollection(null)
                        onRefresh()
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            })
            actionsScroll.addView(actionsRow)
            col.addView(actionsScroll)
            col.addView(PortalUi.spacer(context, 14))

            renderCollectionGames(context, fonts, iconStore, portalStore, memberGames, activeName, isWide, anim, onPlaySound, onOpenGameHub, onLaunchGame, onRefresh, col)
        }

        scroll.addView(col)
        return scroll
    }

    private fun renderCollectionGames(
        context: Context,
        fonts: CwFonts,
        iconStore: IconStore,
        portalStore: PortalPreferencesStore,
        games: List<GameEntry>,
        collectionName: String?,
        isWide: Boolean,
        anim: PortalAnimationLevel,
        onPlaySound: () -> Unit,
        onOpenGameHub: (GameEntry) -> Unit,
        onLaunchGame: (GameEntry) -> Unit,
        onRefresh: () -> Unit,
        targetCol: LinearLayout
    ) {
        if (games.isEmpty()) {
            val emptyBox = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = SurfaceStyle.rounded(context, PortalPalette.surfaceCard, PortalPalette.borderSubtle, 1f, radiusDp = 16f)
                setPadding(20.dp(context), 22.dp(context), 20.dp(context), 22.dp(context))
            }
            emptyBox.addView(TextView(context).apply {
                text = if (collectionName == null) {
                    "No games starred yet. Press X on any game card or tap Favorite inside a Game Hub."
                } else {
                    "This collection is empty. Use Manage Games above to add titles from your library."
                }
                typeface = fonts.bodyRegular
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTextColor(PortalPalette.inkSilver)
            })
            targetCol.addView(emptyBox)
            return
        }

        val cols = if (isWide) 3 else 1
        games.chunked(cols).forEach { chunk ->
            val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            chunk.forEachIndexed { idx, g ->
                val profile = GameProfileStore.load(context, g.uri)
                val title = profile.customName.ifBlank { g.title }
                val card = PortalUi.focusableCard(context, anim, radiusDp = 14f) {
                    onPlaySound()
                    onOpenGameHub(g)
                }.apply {
                    setPadding(12.dp(context), 12.dp(context), 12.dp(context), 12.dp(context))
                    val inner = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                    }
                    val thumb = FrameLayout(context).apply {
                        background = SurfaceStyle.rounded(context, PortalPalette.bgCharcoal, PortalPalette.borderSubtle, 1f, radiusDp = 10f)
                        clipToOutline = true
                    }
                    val cover = iconStore.getGameGrid(g.uri)?.takeIf { File(it).exists() }
                    val bmp = cover?.let { BitmapFactory.decodeFile(it) }
                    if (bmp != null) {
                        thumb.addView(ImageView(context).apply {
                            setImageBitmap(bmp)
                            scaleType = ImageView.ScaleType.CENTER_CROP
                            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                        }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
                    } else {
                        val iv = ImageView(context).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
                        iconStore.getGameIcon(g.uri, title).applyTo(iv, padPx = 8.dp(context), accentColor = PortalPalette.gold)
                        thumb.addView(iv, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
                    }
                    inner.addView(thumb, LinearLayout.LayoutParams(52.dp(context), 52.dp(context)).apply { marginEnd = 12.dp(context) })

                    val txtCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                    txtCol.addView(TextView(context).apply {
                        text = title
                        typeface = fonts.bodyBold
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                        setTextColor(PortalPalette.inkWhite)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    })
                    txtCol.addView(TextView(context).apply {
                        text = g.engine.displayName
                        typeface = fonts.monoRegular
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        setTextColor(PortalPalette.gold)
                    })
                    inner.addView(txtCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

                    if (collectionName != null) {
                        inner.addView(PortalUi.silverPillButton(context, fonts, "Remove", anim) {
                            onPlaySound()
                            portalStore.setGameInCollection(collectionName, g.uri, false)
                            onRefresh()
                        })
                    } else {
                        inner.addView(PortalUi.silverPillButton(context, fonts, "Open", anim) {
                            onPlaySound()
                            onLaunchGame(g)
                        })
                    }
                    addView(inner)
                }
                row.addView(card, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx > 0) marginStart = 10.dp(context)
                })
            }
            repeat(cols - chunk.size) {
                row.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = 10.dp(context) })
            }
            targetCol.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = 10.dp(context)
            })
        }
    }

    fun buildBackendsView(
        context: Context,
        fonts: CwFonts,
        isWide: Boolean,
        anim: PortalAnimationLevel,
        onPlaySound: () -> Unit,
        onImportManifestRequested: () -> Unit,
        onRefresh: () -> Unit
    ): View {
        val scroll = ScrollView(context).apply { isVerticalScrollBarEnabled = false }
        val hPad = if (isWide) 28.dp(context) else 18.dp(context)
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(hPad, 14.dp(context), hPad, 28.dp(context))
        }

        col.addView(
            PortalUi.sectionHeader(
                context,
                fonts,
                title = "DISCOVER & BACKENDS",
                subtitle = "Butterscotch native runtime (primary) and optional Libretro integration"
            )
        )

        val backends = CrossworldsBackendManager.allBackends
        backends.forEach { backend ->
            val snap = backend.availability(context)
            val caps = backend.capabilities
            val statusColor = when (snap.availability) {
                BackendAvailability.READY -> PortalPalette.okEmerald
                BackendAvailability.OPTIONAL_NOT_INSTALLED -> PortalPalette.inkSilver
                BackendAvailability.PACKAGE_MISSING -> PortalPalette.warnAmber
                else -> PortalPalette.errRed
            }

            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = SurfaceStyle.rounded(context, PortalPalette.surfaceCard, PortalPalette.borderSubtle, 1f, radiusDp = 16f)
                setPadding(18.dp(context), 16.dp(context), 18.dp(context), 16.dp(context))
            }
            val topRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            topRow.addView(TextView(context).apply {
                text = snap.displayName
                typeface = fonts.bodyBold
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
                setTextColor(PortalPalette.inkWhite)
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            topRow.addView(TextView(context).apply {
                text = if (snap.isMandatory) "PRIMARY · MANDATORY" else "OPTIONAL"
                typeface = fonts.orbitronBold
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                setTextColor(if (snap.isMandatory) PortalPalette.gold else PortalPalette.inkSilver)
                background = SurfaceStyle.rounded(
                    context,
                    if (snap.isMandatory) PortalPalette.goldDim else PortalPalette.silverDim,
                    if (snap.isMandatory) PortalPalette.gold else PortalPalette.borderSubtle,
                    1f,
                    radiusDp = 8f
                )
                setPadding(10.dp(context), 4.dp(context), 10.dp(context), 4.dp(context))
            })
            card.addView(topRow)

            card.addView(TextView(context).apply {
                text = "${snap.availability.label}${snap.version?.let { " · $it" }.orEmpty()} · ${snap.runtimeState.label}"
                typeface = fonts.monoBold
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTextColor(statusColor)
                setPadding(0, 6.dp(context), 0, 4.dp(context))
            })
            card.addView(TextView(context).apply {
                text = snap.statusDetail
                typeface = fonts.bodyRegular
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(PortalPalette.inkSilver)
            })
            val capFlags = buildList {
                if (caps.supportsExecution) add("Execution")
                if (caps.supportsGraphics) add("GLES3")
                if (caps.supportsAudio) add("Audio")
                if (caps.supportsInput) add("Controller")
                if (caps.supportsSaves) add("Saves")
                if (caps.supportsPauseResume) add("Pause/Resume")
                if (caps.supportsPerformanceMetrics) add("Metrics")
            }
            if (capFlags.isNotEmpty()) {
                card.addView(TextView(context).apply {
                    text = "Capabilities: ${capFlags.joinToString(" · ")}"
                    typeface = fonts.monoRegular
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                    setTextColor(PortalPalette.inkMuted)
                    setPadding(0, 8.dp(context), 0, 0)
                })
            }
            if (snap.missingComponents.isNotEmpty()) {
                card.addView(TextView(context).apply {
                    text = "Missing / Required: ${snap.missingComponents.joinToString(", ")}"
                    typeface = fonts.monoRegular
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                    setTextColor(PortalPalette.warnAmber)
                    setPadding(0, 4.dp(context), 0, 0)
                })
            }
            col.addView(card, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = 12.dp(context)
            })
        }

        // Package Manager section
        col.addView(PortalUi.spacer(context, 6))
        col.addView(
            PortalUi.sectionHeader(
                context,
                fonts,
                title = "PACKAGE MANAGER",
                subtitle = if (BackendPackageManager.hasTrustedSigningKeys()) {
                    "Signed HTTPS packages verified via pinned ECDSA keys"
                } else {
                    "Fail-closed: no trusted publisher keys pinned (unverified remote binaries blocked)"
                },
                actionLabel = "Import Manifest JSON",
                animLevel = anim
            ) {
                onPlaySound()
                onImportManifestRequested()
            }
        )

        val installed = BackendPackageManager.listInstalled(context)
        if (installed.isEmpty()) {
            col.addView(TextView(context).apply {
                text = "No optional downloadable packages are installed. Bundled Butterscotch native runtime remains ready."
                typeface = fonts.bodyRegular
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(PortalPalette.inkSilver)
                background = SurfaceStyle.rounded(context, PortalPalette.surfaceCard, PortalPalette.borderSubtle, 1f, radiusDp = 12f)
                setPadding(16.dp(context), 14.dp(context), 16.dp(context), 14.dp(context))
            })
        } else {
            installed.forEach { pkg ->
                val pkgCard = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    background = SurfaceStyle.rounded(context, PortalPalette.surfaceCard, PortalPalette.borderSubtle, 1f, radiusDp = 12f)
                    setPadding(16.dp(context), 12.dp(context), 16.dp(context), 12.dp(context))
                }
                pkgCard.addView(TextView(context).apply {
                    text = "${pkg.packageId} · v${pkg.version} (${pkg.packageType.label})"
                    typeface = fonts.bodyBold
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                    setTextColor(PortalPalette.inkWhite)
                })
                pkgCard.addView(TextView(context).apply {
                    text = "License: ${pkg.licenseId} · SHA-256: ${pkg.sha256.take(12)}…"
                    typeface = fonts.monoRegular
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    setTextColor(PortalPalette.inkSilver)
                    setPadding(0, 3.dp(context), 0, 8.dp(context))
                })
                val actRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
                if (pkg.previousVersion != null) {
                    actRow.addView(PortalUi.silverPillButton(context, fonts, "Rollback (${pkg.previousVersion})", anim) {
                        onPlaySound()
                        val res = BackendPackageManager.rollbackPackage(context, pkg.packageId)
                        val msg = if (res is PackageInstallResult.Installed) "Rolled back." else (res as PackageInstallResult.Rejected).reason
                        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                        onRefresh()
                    }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 48.dp(context)).apply {
                        marginEnd = 8.dp(context)
                    })
                }
                actRow.addView(PortalUi.goldOutlineButton(context, fonts, "Remove", anim) {
                    onPlaySound()
                    val res = BackendPackageManager.removePackage(context, pkg.packageId)
                    val msg = if (res is PackageInstallResult.Installed) "Removed." else (res as PackageInstallResult.Rejected).reason
                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                    onRefresh()
                })
                pkgCard.addView(actRow)
                col.addView(pkgCard, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = 10.dp(context)
                })
            }
        }

        col.addView(PortalUi.spacer(context, 14))
        col.addView(PortalUi.sectionHeader(context, fonts, "OPEN-SOURCE LICENSES"))
        BackendPackageManager.licenseNotices.forEach { notice ->
            col.addView(TextView(context).apply {
                text = "• ${notice.componentName} (${notice.licenseId}) — ${notice.redistributionNotes}"
                typeface = fonts.bodyRegular
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(PortalPalette.inkMuted)
                setPadding(2.dp(context), 0, 2.dp(context), 6.dp(context))
            })
        }

        scroll.addView(col)
        return scroll
    }

    fun buildPerformanceView(
        context: Context,
        fonts: CwFonts,
        games: List<GameEntry>,
        isWide: Boolean
    ): View {
        val scroll = ScrollView(context).apply { isVerticalScrollBarEnabled = false }
        val hPad = if (isWide) 28.dp(context) else 18.dp(context)
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(hPad, 14.dp(context), hPad, 28.dp(context))
        }

        val caps = DeviceGraphicsCapabilities.probe(context)
        val runtimeSnap = ButterscotchRuntimeStatus.snapshot(context, attemptLoad = false)
        val statsSnap = GameStatsStore.snapshot(context)
        val storageStatus = CrossworldsStorage.lastKnownStatus()

        col.addView(
            PortalUi.sectionHeader(
                context,
                fonts,
                title = "SYSTEM & PERFORMANCE",
                subtitle = "Probed device capabilities, backend state, and recorded playtime"
            )
        )

        // Honest telemetry disclaimer
        col.addView(TextView(context).apply {
            text = "Hardware values below reflect probed device capabilities and memory snapshot. Live FPS/frame metrics are recorded only during active Butterscotch gameplay sessions."
            typeface = fonts.bodyRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(PortalPalette.inkSilver)
            background = SurfaceStyle.rounded(context, PortalPalette.surfaceTranslucent, PortalPalette.borderSubtle, 1f, radiusDp = 12f)
            setPadding(14.dp(context), 10.dp(context), 14.dp(context), 10.dp(context))
        })
        col.addView(PortalUi.spacer(context, 14))

        val grid = LinearLayout(context).apply {
            orientation = if (isWide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        }

        // Hardware Capabilities Panel
        val hwPanel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = SurfaceStyle.rounded(context, PortalPalette.surfaceCard, PortalPalette.borderSubtle, 1f, radiusDp = 16f)
            setPadding(18.dp(context), 16.dp(context), 18.dp(context), 16.dp(context))
        }
        hwPanel.addView(TextView(context).apply {
            text = "STATIC HARDWARE CAPABILITIES"
            typeface = fonts.orbitronBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setTextColor(PortalPalette.gold)
            letterSpacing = 0.14f
            setPadding(0, 0, 0, 8.dp(context))
        })
        val usedRamMb = (caps.totalRamMb - caps.availableRamMb).coerceAtLeast(0L)
        val ramFraction = if (caps.totalRamMb > 0L) usedRamMb.toFloat() / caps.totalRamMb.toFloat() else 0f
        hwPanel.addView(
            PortalUi.capabilityMeter(
                context,
                fonts,
                label = "System Memory In Use",
                valueText = "$usedRamMb / ${caps.totalRamMb} MB (${caps.availableRamMb} MB free)",
                fraction = ramFraction,
                accentColor = PortalPalette.gold
            )
        )
        hwPanel.addView(
            PortalUi.capabilityMeter(
                context,
                fonts,
                label = "CPU Logical Cores",
                valueText = "${caps.cpuCores} cores",
                fraction = (caps.cpuCores / 12f).coerceIn(0.15f, 1f),
                accentColor = PortalPalette.silverAccent
            )
        )
        addInfoRow(hwPanel, fonts, "Device", "${Build.MANUFACTURER} ${Build.MODEL}")
        addInfoRow(hwPanel, fonts, "Android", "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        addInfoRow(hwPanel, fonts, "ABIs", "${caps.supportedAbis.joinToString()} (ARM64: ${if (caps.isArm64) "Yes" else "No"})")
        addInfoRow(hwPanel, fonts, "OpenGL ES", caps.glesLabel)
        addInfoRow(hwPanel, fonts, "Vulkan", caps.vulkanLabel)

        // Runtime & Library Panel
        val rtPanel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = SurfaceStyle.rounded(context, PortalPalette.surfaceCard, PortalPalette.borderSubtle, 1f, radiusDp = 16f)
            setPadding(18.dp(context), 16.dp(context), 18.dp(context), 16.dp(context))
        }
        rtPanel.addView(TextView(context).apply {
            text = "RUNTIME & RECORDED ACTIVITY"
            typeface = fonts.orbitronBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setTextColor(PortalPalette.gold)
            letterSpacing = 0.14f
            setPadding(0, 0, 0, 8.dp(context))
        })
        addInfoRow(
            rtPanel,
            fonts,
            "Butterscotch Native",
            when {
                runtimeSnap.libraryLoaded && runtimeSnap.runtimeInitialized -> "Loaded & Initialized"
                runtimeSnap.libraryInstalled -> "Packaged · Ready on Launch"
                else -> "Unavailable for ABI"
            }
        )
        addInfoRow(rtPanel, fonts, "Session Telemetry", if (runtimeSnap.runtimeLaunched) "Active (Frame ${runtimeSnap.frameCount})" else "Idle (No live session)")
        addInfoRow(rtPanel, fonts, "Imported Library", "${games.size} title(s)")
        addInfoRow(rtPanel, fonts, "Recorded Playtime", if (statsSnap.totalPlaytimeMs > 0L) GameStatsStore.formatDuration(statsSnap.totalPlaytimeMs) else "0s")
        addInfoRow(rtPanel, fonts, "Total Launches", "${statsSnap.totalLaunches}")
        addInfoRow(rtPanel, fonts, "Storage Layout", storageStatus?.state?.label ?: "Checking…")

        if (isWide) {
            grid.addView(hwPanel, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = 12.dp(context) })
            grid.addView(rtPanel, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        } else {
            grid.addView(hwPanel, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 12.dp(context) })
            grid.addView(rtPanel, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        col.addView(grid)

        scroll.addView(col)
        return scroll
    }

    fun buildSettingsView(
        context: Context,
        fonts: CwFonts,
        portalStore: PortalPreferencesStore,
        isWide: Boolean,
        onPlaySound: () -> Unit,
        onPortalSettingsChanged: (rebuildChrome: Boolean) -> Unit,
        onOpenStandardSettings: () -> Unit,
        onExitPortal: () -> Unit,
        onRefresh: () -> Unit
    ): View {
        var s = portalStore.loadSettings()
        val anim = s.animationLevel
        val ctrlStore = ControllerStore(context)
        val cheatsStore = CheatsStore(context)

        val scroll = ScrollView(context).apply { isVerticalScrollBarEnabled = false }
        val hPad = if (isWide) 28.dp(context) else 18.dp(context)
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(hPad, 14.dp(context), hPad, 28.dp(context))
        }

        col.addView(
            PortalUi.sectionHeader(
                context,
                fonts,
                title = "PORTAL SETTINGS",
                subtitle = "Appearance, motion, controller navigation, display, and startup preferences"
            )
        )

        fun addSettingRow(label: String, value: String, onClick: () -> Unit) {
            val row = PortalUi.focusableCard(context, anim, radiusDp = 12f) {
                onPlaySound()
                onClick()
            }.apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(16.dp(context), 12.dp(context), 16.dp(context), 12.dp(context))
                addView(TextView(context).apply {
                    text = label
                    typeface = fonts.bodyBold
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                    setTextColor(PortalPalette.inkWhite)
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                addView(TextView(context).apply {
                    text = value
                    typeface = fonts.monoBold
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setTextColor(PortalPalette.gold)
                })
            }
            col.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 52.dp(context)).apply {
                bottomMargin = 8.dp(context)
            })
        }

        addSettingRow("Start Crossworlds in Portal Mode", if (s.startInPortalMode) "ON" else "OFF") {
            s = s.copy(startInPortalMode = !s.startInPortalMode)
            portalStore.saveSettings(s)
            onRefresh()
        }
        addSettingRow("Fullscreen Experience", if (s.fullscreen) "ON" else "OFF") {
            s = s.copy(fullscreen = !s.fullscreen)
            portalStore.saveSettings(s)
            onPortalSettingsChanged(false)
            onRefresh()
        }
        addSettingRow("Prefer Landscape Orientation in Portal", if (s.landscapePreferred) "ON" else "OFF") {
            s = s.copy(landscapePreferred = !s.landscapePreferred)
            portalStore.saveSettings(s)
            onPortalSettingsChanged(false)
            onRefresh()
        }
        addSettingRow("Portal UI Scale", "${s.uiScalePercent}%") {
            val next = when (s.uiScalePercent) {
                85 -> 100
                100 -> 115
                115 -> 125
                else -> 85
            }
            s = s.copy(uiScalePercent = next)
            portalStore.saveSettings(s)
            onPortalSettingsChanged(true)
        }
        addSettingRow("Game Artwork Backdrops", if (s.showArtworkBackdrops) "ON" else "OFF") {
            s = s.copy(showArtworkBackdrops = !s.showArtworkBackdrops)
            portalStore.saveSettings(s)
            onRefresh()
        }
        addSettingRow("Atmospheric Background Effects", if (s.backgroundEffectsEnabled) "ON" else "OFF") {
            s = s.copy(backgroundEffectsEnabled = !s.backgroundEffectsEnabled)
            portalStore.saveSettings(s)
            onPortalSettingsChanged(true)
        }
        addSettingRow("Animation Intensity", s.animationLevel.label) {
            val all = PortalAnimationLevel.entries
            s = s.copy(animationLevel = all[(all.indexOf(s.animationLevel) + 1) % all.size])
            portalStore.saveSettings(s)
            onPortalSettingsChanged(true)
        }
        addSettingRow("Navigation Sound Effects", if (s.navSoundsEnabled) "ON" else "OFF") {
            s = s.copy(navSoundsEnabled = !s.navSoundsEnabled)
            portalStore.saveSettings(s)
            onRefresh()
        }
        addSettingRow("Default Library Layout", s.defaultLayout.label) {
            val all = PortalLibraryLayout.entries
            s = s.copy(defaultLayout = all[(all.indexOf(s.defaultLayout) + 1) % all.size])
            portalStore.saveSettings(s)
            onRefresh()
        }
        addSettingRow("Controller Button Hints", if (s.showControllerHints) "ON" else "OFF") {
            s = s.copy(showControllerHints = !s.showControllerHints)
            portalStore.saveSettings(s)
            onPortalSettingsChanged(true)
        }
        addSettingRow("Auto-Hide Touch Controls on Gamepad", if (ctrlStore.isAutoHideOnPhysical()) "ON" else "OFF") {
            ctrlStore.setAutoHideOnPhysical(!ctrlStore.isAutoHideOnPhysical())
            onRefresh()
        }
        addSettingRow("In-Game Widescreen Mode", cheatsStore.getWidescreenMode().label) {
            val all = WidescreenMode.entries
            cheatsStore.setWidescreenMode(all[(all.indexOf(cheatsStore.getWidescreenMode()) + 1) % all.size])
            onRefresh()
        }

        col.addView(PortalUi.spacer(context, 12))
        col.addView(PortalUi.silverPillButton(context, fonts, "Open Standard Crossworlds Settings (Storage / Keys / Backups)", anim) {
            onPlaySound()
            onOpenStandardSettings()
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 48.dp(context)).apply {
            bottomMargin = 10.dp(context)
        })
        col.addView(PortalUi.goldPrimaryButton(context, fonts, "Exit Crossworlds Portal", anim) {
            onPlaySound()
            onExitPortal()
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 48.dp(context)))

        scroll.addView(col)
        return scroll
    }

    private fun buildCollectionPillCard(
        context: Context,
        fonts: CwFonts,
        name: String,
        count: Int,
        active: Boolean,
        anim: PortalAnimationLevel,
        onClick: () -> Unit
    ): View = PortalUi.focusableCard(context, anim, radiusDp = 14f) {
        onClick()
    }.apply {
        background = SurfaceStyle.rounded(
            context,
            if (active) PortalPalette.goldDim else PortalPalette.surfaceCard,
            if (active) PortalPalette.gold else PortalPalette.borderSubtle,
            if (active) 2f else 1f,
            radiusDp = 14f
        )
        setPadding(16.dp(context), 12.dp(context), 16.dp(context), 12.dp(context))
        addView(TextView(context).apply {
            text = name
            typeface = fonts.bodyBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTextColor(if (active) PortalPalette.goldSoft else PortalPalette.inkWhite)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        addView(TextView(context).apply {
            text = "$count title(s)"
            typeface = fonts.monoRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(PortalPalette.gold)
            setPadding(0, 3.dp(context), 0, 0)
        })
    }

    private fun addInfoRow(parent: LinearLayout, fonts: CwFonts, key: String, value: String) {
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
            typeface = fonts.monoRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(PortalPalette.inkWhite)
            gravity = Gravity.END
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.58f))
        parent.addView(row)
    }

    fun promptCreateCollection(
        context: Context,
        portalStore: PortalPreferencesStore,
        onCreated: (String) -> Unit
    ) {
        val input = EditText(context).apply {
            hint = "Collection name (e.g. Indies, RPGs)"
            setPadding(16.dp(context), 12.dp(context), 16.dp(context), 12.dp(context))
        }
        AlertDialog.Builder(context)
            .setTitle("New Collection")
            .setView(input)
            .setPositiveButton("Create") { _, _ ->
                val raw = input.text?.toString()?.trim().orEmpty()
                if (portalStore.createCollection(raw)) {
                    onCreated(raw)
                } else {
                    Toast.makeText(context, "Collection name is empty or already exists.", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun promptRenameCollection(
        context: Context,
        portalStore: PortalPreferencesStore,
        oldName: String,
        onRenamed: (String) -> Unit
    ) {
        val input = EditText(context).apply {
            setText(oldName)
            setSelection(oldName.length)
            setPadding(16.dp(context), 12.dp(context), 16.dp(context), 12.dp(context))
        }
        AlertDialog.Builder(context)
            .setTitle("Rename \"$oldName\"")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                val raw = input.text?.toString()?.trim().orEmpty()
                if (portalStore.renameCollection(oldName, raw)) {
                    onRenamed(raw)
                } else {
                    Toast.makeText(context, "Name is invalid or already exists.", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun promptEditCollectionMembers(
        context: Context,
        portalStore: PortalPreferencesStore,
        collectionName: String,
        games: List<GameEntry>,
        onDone: () -> Unit
    ) {
        if (games.isEmpty()) {
            Toast.makeText(context, "Import games into your library first.", Toast.LENGTH_SHORT).show()
            return
        }
        val current = portalStore.getCollections()[collectionName] ?: emptySet()
        val titles = games.map { it.title }.toTypedArray()
        val checked = BooleanArray(games.size) { idx -> games[idx].uri in current }
        AlertDialog.Builder(context)
            .setTitle("Games in \"$collectionName\"")
            .setMultiChoiceItems(titles, checked) { _, which, isChecked ->
                checked[which] = isChecked
                portalStore.setGameInCollection(collectionName, games[which].uri, isChecked)
            }
            .setPositiveButton("Done") { _, _ -> onDone() }
            .show()
    }

    private const val COLLECTION_FAVORITES = "__crossworlds_favorites__"
}
