package com.cyndyr.crossworlds.ui

import android.app.AlertDialog
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.cyndyr.crossworlds.R
import com.cyndyr.crossworlds.data.AchievementItem
import com.cyndyr.crossworlds.data.AchievementSource
import com.cyndyr.crossworlds.data.AchievementsStore
import com.cyndyr.crossworlds.data.GameAchievementRecord
import com.cyndyr.crossworlds.data.SteamAchievementsService
import com.cyndyr.crossworlds.data.SteamApiResult
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutorService

/**
 * Per-game Achievements dialog:
 * - Automatically checks Steam Store (no key required) to detect if the game is on Steam.
 * - If on Steam: syncs official Steam achievements using the user's optional encrypted Steam Web API key & SteamID64,
 *   plus offline caching and backup snapshot support.
 * - If NOT on Steam (or user prefers offline): provides full Backup/Local Achievements tracking
 *   (add, toggle unlocked, delete, snapshot backup, copy JSON backup, import JSON).
 */
internal class AchievementsDialog(
    private val context: Context,
    private val fonts: CwFonts,
    private val game: GameEntry,
    private val accentColor: Int,
    private val apiKeyStore: ApiKeyStore,
    private val executor: ExecutorService
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var dialog: Dialog? = null
    private var record: GameAchievementRecord = AchievementsStore.load(context, game.uri)

    private lateinit var sourceBadge: TextView
    private lateinit var statusLine: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var listContainer: LinearLayout
    private lateinit var backupCountLabel: TextView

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
        val ink = ContextCompat.getColor(context, R.color.cw_ink)
        val inkSecondary = ContextCompat.getColor(context, R.color.cw_ink_secondary)
        val inkMuted = ContextCompat.getColor(context, R.color.cw_ink_muted)

        val outer = FrameLayout(context).apply {
            setPadding(16.dp(context), 24.dp(context), 16.dp(context), 24.dp(context))
        }
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = SurfaceStyle.rounded(context, surface, border, 1f, radiusDp = 18f)
            setPadding(18.dp(context), 18.dp(context), 18.dp(context), 14.dp(context))
        }

        // Header row
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        titleCol.addView(TextView(context).apply {
            text = "Achievements"
            typeface = fonts.bodyBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setTextColor(ink)
        })
        titleCol.addView(TextView(context).apply {
            text = game.title
            typeface = fonts.bodyRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(inkSecondary)
        })
        header.addView(titleCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        sourceBadge = TextView(context).apply {
            typeface = fonts.bodyBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding(10.dp(context), 5.dp(context), 10.dp(context), 5.dp(context))
            background = SurfaceStyle.rounded(context, surfaceRaised, accentColor, 1f, radiusDp = 8f)
            setTextColor(accentColor)
        }
        header.addView(sourceBadge)
        card.addView(header)

        statusLine = TextView(context).apply {
            typeface = fonts.bodyRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(inkMuted)
            setPadding(0, 8.dp(context), 0, 8.dp(context))
        }
        card.addView(statusLine)

        progressBar = ProgressBar(context).apply { visibility = View.GONE }
        card.addView(progressBar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = 8.dp(context)
        })

        // Primary actions: Sync Steam / + Add Backup
        val topBtns = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, 8.dp(context))
        }
        topBtns.addView(
            pillBtn("Check Steam", accentColor, CrossworldsComponents.contrastTextOn(accentColor), pressed, Color.TRANSPARENT) {
                checkSteamAndSync()
            },
            LinearLayout.LayoutParams(0, 48.dp(context), 1f)
        )
        topBtns.addView(
            pillBtn("+ Add Backup", surfaceRaised, ink, pressed, border) {
                promptAddLocalAchievement()
            },
            LinearLayout.LayoutParams(0, 48.dp(context), 1f).apply { marginStart = 8.dp(context) }
        )
        card.addView(topBtns)

        // Backup/export actions row
        val bkpBtns = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, 6.dp(context))
        }
        bkpBtns.addView(
            pillBtn("Backup Snapshot", surfaceRaised, accentColor, pressed, border) {
                val snap = AchievementsStore.createBackupSnapshot(context, game.uri, game.title)
                if (snap != null) {
                    Toast.makeText(context, "Achievement backup snapshot saved.", Toast.LENGTH_SHORT).show()
                    refreshUi()
                } else {
                    Toast.makeText(context, "Add or sync achievements first.", Toast.LENGTH_SHORT).show()
                }
            },
            LinearLayout.LayoutParams(0, 48.dp(context), 1f)
        )
        bkpBtns.addView(
            pillBtn("Copy JSON", surfaceRaised, inkSecondary, pressed, border) {
                val json = AchievementsStore.exportJson(game.title, record)
                val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cb.setPrimaryClip(ClipData.newPlainText("${game.title} Achievements", json))
                Toast.makeText(context, "Achievements JSON copied.", Toast.LENGTH_SHORT).show()
            },
            LinearLayout.LayoutParams(0, 48.dp(context), 1f).apply { marginStart = 6.dp(context) }
        )
        bkpBtns.addView(
            pillBtn("Import JSON", surfaceRaised, inkSecondary, pressed, border) {
                promptImportJson()
            },
            LinearLayout.LayoutParams(0, 48.dp(context), 1f).apply { marginStart = 6.dp(context) }
        )
        card.addView(bkpBtns)

        backupCountLabel = TextView(context).apply {
            typeface = fonts.monoRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setTextColor(inkMuted)
            setPadding(2.dp(context), 0, 2.dp(context), 8.dp(context))
        }
        card.addView(backupCountLabel)

        val scroll = ScrollView(context).apply { isVerticalScrollBarEnabled = false }
        listContainer = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(listContainer)
        val maxH = (context.resources.displayMetrics.heightPixels * 0.42f).toInt()
        card.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, maxH))

        val closeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, 8.dp(context), 0, 0)
        }
        closeRow.addView(TextView(context).apply {
            text = context.getString(R.string.detail_btn_close)
            typeface = fonts.bodyMedium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(inkSecondary)
            gravity = Gravity.CENTER
            minHeight = 48.dp(context)
            setPadding(16.dp(context), 0, 16.dp(context), 0)
            isClickable = true
            isFocusable = true
            background = SurfaceStyle.ripple(context, Color.TRANSPARENT, pressed, Color.TRANSPARENT, radiusDp = 10f)
            setOnClickListener { dlg.dismiss() }
        })
        card.addView(closeRow)

        outer.addView(card, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        dlg.setContentView(outer)
        dlg.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        refreshUi()
        dlg.show()

        // Automatically check Steam Store once if never checked before
        if (record.source == AchievementSource.UNCHECKED && record.items.isEmpty()) {
            checkSteamAndSync()
        }
    }

    private fun checkSteamAndSync() {
        progressBar.visibility = View.VISIBLE
        statusLine.text = "Checking Steam Store for ${game.title}…"
        val steamKey = apiKeyStore.getSteamApiKey()
        val steamId = apiKeyStore.getSteamId64()

        executor.execute {
            when (val searchRes = SteamAchievementsService.searchSteamStore(game.title)) {
                is SteamApiResult.Err -> {
                    mainHandler.post {
                        if (dialog?.isShowing != true) return@post
                        progressBar.visibility = View.GONE
                        statusLine.text = "${searchRes.message} — Backup Achievements remain available."
                    }
                }
                is SteamApiResult.Ok -> {
                    val exact = searchRes.value.firstOrNull { it.name.equals(game.title, ignoreCase = true) }
                        ?: searchRes.value.firstOrNull()
                    if (exact == null) {
                        // Game not on Steam -> switch cleanly to Backup mode
                        record = record.copy(
                            steamAppId = null,
                            steamMatchedName = null,
                            source = AchievementSource.BACKUP,
                            lastSyncedMs = System.currentTimeMillis()
                        )
                        AchievementsStore.save(context, game.uri, record)
                        mainHandler.post {
                            if (dialog?.isShowing != true) return@post
                            progressBar.visibility = View.GONE
                            refreshUi()
                            statusLine.text = "Not found on Steam — Backup Achievements mode active. Add custom achievements or import a JSON backup."
                        }
                        return@execute
                    }

                    // Matched on Steam! Fetch official achievements if user supplied Steam Web API key
                    if (steamKey.isBlank()) {
                        record = record.copy(
                            steamAppId = exact.appId,
                            steamMatchedName = exact.name,
                            source = AchievementSource.STEAM,
                            lastSyncedMs = System.currentTimeMillis()
                        )
                        AchievementsStore.save(context, game.uri, record)
                        mainHandler.post {
                            if (dialog?.isShowing != true) return@post
                            progressBar.visibility = View.GONE
                            refreshUi()
                            statusLine.text = "Found on Steam: ${exact.name} (AppID ${exact.appId}). Add your Steam Web API key in Settings → Steam & Achievements to pull official achievements, or use Backup below."
                        }
                        return@execute
                    }

                    when (val achRes = SteamAchievementsService.fetchSteamAchievements(exact.appId, steamKey, steamId)) {
                        is SteamApiResult.Err -> {
                            record = record.copy(
                                steamAppId = exact.appId,
                                steamMatchedName = exact.name,
                                source = AchievementSource.STEAM,
                                lastSyncedMs = System.currentTimeMillis()
                            )
                            AchievementsStore.save(context, game.uri, record)
                            mainHandler.post {
                                if (dialog?.isShowing != true) return@post
                                progressBar.visibility = View.GONE
                                refreshUi()
                                statusLine.text = achRes.message
                            }
                        }
                        is SteamApiResult.Ok -> {
                            if (achRes.value.isEmpty()) {
                                // Game is on Steam but has no Steam achievements -> enable Backup fallback!
                                record = record.copy(
                                    steamAppId = exact.appId,
                                    steamMatchedName = exact.name,
                                    source = AchievementSource.BACKUP,
                                    lastSyncedMs = System.currentTimeMillis()
                                )
                                AchievementsStore.save(context, game.uri, record)
                                mainHandler.post {
                                    if (dialog?.isShowing != true) return@post
                                    progressBar.visibility = View.GONE
                                    refreshUi()
                                    statusLine.text = "${exact.name} (AppID ${exact.appId}) has no Steam achievements — Backup Achievements mode active."
                                }
                            } else {
                                val prevUnlockedIds = record.items.filter { it.unlocked }.map { it.id }.toSet()
                                val newlyUnlocked = achRes.value.filter { it.unlocked && it.id !in prevUnlockedIds }
                                record = GameAchievementRecord(
                                    steamAppId = exact.appId,
                                    steamMatchedName = exact.name,
                                    source = AchievementSource.STEAM,
                                    lastSyncedMs = System.currentTimeMillis(),
                                    items = achRes.value
                                )
                                AchievementsStore.save(context, game.uri, record, gameTitleForAutosave = game.title)
                                mainHandler.post {
                                    if (dialog?.isShowing != true) return@post
                                    progressBar.visibility = View.GONE
                                    refreshUi()
                                    val autoTag = if (AchievementsStore.isAutosaveEnabled(context)) " (autosaved)" else ""
                                    statusLine.text = "Synced ${achRes.value.size} Steam achievements for ${exact.name}$autoTag."
                                    if (AchievementsStore.isToastsEnabled(context) && newlyUnlocked.isNotEmpty()) {
                                        val first = newlyUnlocked.first()
                                        val sub = if (newlyUnlocked.size == 1) first.title else "${first.title} (+${newlyUnlocked.size - 1} more)"
                                        AchievementToast.show(context, "Achievement Unlocked!", sub, accentColor)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun refreshUi() {
        val bg = ContextCompat.getColor(context, R.color.cw_bg)
        val border = ContextCompat.getColor(context, R.color.cw_border)
        val emerald = ContextCompat.getColor(context, R.color.cw_emerald)
        val ink = ContextCompat.getColor(context, R.color.cw_ink)
        val inkSecondary = ContextCompat.getColor(context, R.color.cw_ink_secondary)
        val inkMuted = ContextCompat.getColor(context, R.color.cw_ink_muted)
        val danger = ContextCompat.getColor(context, R.color.cw_danger)

        sourceBadge.text = when (record.source) {
            AchievementSource.STEAM -> "STEAM ${record.steamAppId ?: ""}".trim()
            AchievementSource.BACKUP -> "BACKUP"
            AchievementSource.UNCHECKED -> "CHECKING"
        }

        val count = record.items.size
        val unlocked = record.unlockedCount
        statusLine.text = when {
            count > 0 -> "$unlocked / $count unlocked (${(unlocked * 100) / count}%) · Source: ${record.source.label}"
            record.source == AchievementSource.BACKUP -> "Backup mode ready. Tap '+ Add Backup' or 'Import JSON' to track achievements."
            record.steamAppId != null -> "Matched Steam AppID ${record.steamAppId} (${record.steamMatchedName ?: game.title})."
            else -> "No achievements loaded yet."
        }

        val snapshots = AchievementsStore.listBackupCount(context, game.uri)
        backupCountLabel.text = "Saved offline backup snapshots: $snapshots (keeps latest 10)"

        listContainer.removeAllViews()
        if (record.items.isEmpty()) {
            listContainer.addView(TextView(context).apply {
                text = "No achievements recorded yet."
                typeface = fonts.bodyRegular
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(inkMuted)
                setPadding(4.dp(context), 12.dp(context), 4.dp(context), 12.dp(context))
            })
            return
        }

        val fmt = SimpleDateFormat("MMM d, yyyy", Locale.US)
        record.items.forEach { item ->
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = SurfaceStyle.rounded(context, bg, if (item.unlocked) emerald else border, 1f, radiusDp = 12f)
                setPadding(12.dp(context), 10.dp(context), 10.dp(context), 10.dp(context))
                isClickable = true
                isFocusable = true
                minimumHeight = 48.dp(context)
                setOnClickListener {
                    // Toggle unlocked status (local/backup achievements, or local override if desired)
                    val unlockingNow = !item.unlocked
                    val updated = record.items.map {
                        if (it.id == item.id) {
                            it.copy(
                                unlocked = unlockingNow,
                                unlockTimeSec = if (unlockingNow) System.currentTimeMillis() / 1000L else 0L
                            )
                        } else it
                    }
                    record = record.copy(items = updated)
                    AchievementsStore.save(context, game.uri, record, gameTitleForAutosave = game.title)
                    refreshUi()
                    if (unlockingNow && AchievementsStore.isToastsEnabled(context)) {
                        AchievementToast.show(context, "Achievement Unlocked!", item.title, accentColor)
                    }
                }
            }
            val marker = TextView(context).apply {
                text = if (item.unlocked) "✓" else "○"
                typeface = fonts.bodyBold
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                setTextColor(if (item.unlocked) emerald else inkMuted)
                gravity = Gravity.CENTER
            }
            row.addView(marker, LinearLayout.LayoutParams(28.dp(context), LinearLayout.LayoutParams.WRAP_CONTENT))

            val col = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(8.dp(context), 0, 6.dp(context), 0)
            }
            col.addView(TextView(context).apply {
                text = item.title
                typeface = fonts.bodyBold
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTextColor(if (item.unlocked) ink else inkSecondary)
            })
            if (item.description.isNotBlank()) {
                col.addView(TextView(context).apply {
                    text = item.description
                    typeface = fonts.bodyRegular
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setTextColor(inkMuted)
                })
            }
            if (item.unlocked && item.unlockTimeSec > 0L) {
                col.addView(TextView(context).apply {
                    text = "Unlocked ${fmt.format(Date(item.unlockTimeSec * 1000L))}"
                    typeface = fonts.monoRegular
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                    setTextColor(emerald)
                })
            }
            row.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

            if (!item.isSteamOfficial) {
                row.addView(TextView(context).apply {
                    text = "✕"
                    typeface = fonts.bodyBold
                    setTextColor(danger)
                    gravity = Gravity.CENTER
                    minWidth = 48.dp(context)
                    minHeight = 48.dp(context)
                    setOnClickListener {
                        record = record.copy(items = record.items.filterNot { it.id == item.id })
                        AchievementsStore.save(context, game.uri, record, gameTitleForAutosave = game.title)
                        refreshUi()
                    }
                })
            }

            listContainer.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = 8.dp(context)
            })
        }
    }

    private fun promptAddLocalAchievement() {
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(18.dp(context), 12.dp(context), 18.dp(context), 6.dp(context))
        }
        val titleInput = EditText(context).apply { hint = "Achievement title" }
        val descInput = EditText(context).apply { hint = "Description (optional)" }
        box.addView(titleInput)
        box.addView(descInput)

        AlertDialog.Builder(context)
            .setTitle("Add Backup Achievement")
            .setView(box)
            .setPositiveButton("Add") { _, _ ->
                val title = titleInput.text.toString().trim()
                if (title.isNotEmpty()) {
                    val newItem = AchievementItem(
                        id = "local_${System.currentTimeMillis()}",
                        title = title,
                        description = descInput.text.toString().trim(),
                        unlocked = false,
                        isSteamOfficial = false
                    )
                    val nextSource = if (record.source == AchievementSource.STEAM && record.items.any { it.isSteamOfficial }) {
                        AchievementSource.STEAM
                    } else {
                        AchievementSource.BACKUP
                    }
                    record = record.copy(source = nextSource, items = record.items + newItem)
                    AchievementsStore.save(context, game.uri, record, gameTitleForAutosave = game.title)
                    refreshUi()
                    if (AchievementsStore.isToastsEnabled(context)) {
                        val savedNote = if (AchievementsStore.isAutosaveEnabled(context)) " · Autosaved" else ""
                        AchievementToast.show(context, "Achievement Added", "${newItem.title}$savedNote", accentColor)
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun promptImportJson() {
        val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = cb.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
        val input = EditText(context).apply {
            hint = "Paste Crossworlds achievements JSON…"
            setText(clip)
            minLines = 4
            maxLines = 8
        }
        AlertDialog.Builder(context)
            .setTitle("Import Achievements Backup")
            .setView(input)
            .setPositiveButton("Import") { _, _ ->
                val parsed = AchievementsStore.importJson(input.text.toString())
                if (parsed != null) {
                    record = record.copy(
                        source = AchievementSource.BACKUP,
                        lastSyncedMs = System.currentTimeMillis(),
                        items = parsed
                    )
                    AchievementsStore.save(context, game.uri, record, gameTitleForAutosave = game.title)
                    refreshUi()
                    if (AchievementsStore.isToastsEnabled(context)) {
                        AchievementToast.show(context, "Achievements Imported", "${parsed.size} loaded & autosaved", accentColor)
                    } else {
                        Toast.makeText(context, "Imported ${parsed.size} achievements.", Toast.LENGTH_SHORT).show()
                    }
                } else {
                    Toast.makeText(context, "Invalid achievements backup JSON.", Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun pillBtn(
        label: String,
        fill: Int,
        textColor: Int,
        ripple: Int,
        stroke: Int,
        onClick: () -> Unit
    ): TextView = TextView(context).apply {
        text = label
        typeface = fonts.bodyBold
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        setTextColor(textColor)
        gravity = Gravity.CENTER
        minHeight = 48.dp(context)
        isClickable = true
        isFocusable = true
        background = SurfaceStyle.ripple(context, fill, ripple, stroke, radiusDp = 10f)
        setOnClickListener { onClick() }
    }
}
