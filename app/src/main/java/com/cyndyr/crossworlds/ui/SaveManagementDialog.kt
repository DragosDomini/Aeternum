package com.cyndyr.crossworlds.ui

import android.app.AlertDialog
import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.cyndyr.crossworlds.R
import com.cyndyr.crossworlds.data.SaveManager
import com.cyndyr.crossworlds.data.SaveResult
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Per-game Save Management dialog showing live save files (with export/delete),
 * backup history (with custom naming, renaming, restore, delete),
 * manual Back Up Now, Export, and Import.
 */
internal class SaveManagementDialog(
    private val context: Context,
    private val fonts: CwFonts,
    private val game: GameEntry,
    private val accentColor: Int,
    private val onExportSaves: () -> Unit,
    private val onImportSaves: () -> Unit,
    private val onExportSingleSave: (String) -> Unit
) {
    private var dialog: Dialog? = null
    private lateinit var contentList: LinearLayout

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

        val outer = FrameLayout(context).apply {
            setPadding(16.dp(context), 24.dp(context), 16.dp(context), 24.dp(context))
        }
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = SurfaceStyle.rounded(context, surface, border, 1f, radiusDp = 18f)
            setPadding(18.dp(context), 18.dp(context), 18.dp(context), 14.dp(context))
        }

        card.addView(TextView(context).apply {
            text = "Save Management"
            typeface = fonts.bodyBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setTextColor(ink)
        })
        card.addView(TextView(context).apply {
            text = game.title
            typeface = fonts.bodyRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(inkSecondary)
            setPadding(0, 2.dp(context), 0, 12.dp(context))
        })

        // Primary action row
        val btnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, 10.dp(context))
        }
        btnRow.addView(
            pillButton("Back Up Now", accentColor, CrossworldsComponents.contrastTextOn(accentColor), pressed, Color.TRANSPARENT) {
                val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
                val input = EditText(context).apply {
                    hint = "Backup name"
                    setText("Manual Backup - $stamp")
                    setPadding(16.dp(context), 12.dp(context), 16.dp(context), 12.dp(context))
                    setTextColor(ink)
                }
                AlertDialog.Builder(context)
                    .setTitle("Create Manual Backup")
                    .setView(input)
                    .setPositiveButton("Create") { _, _ ->
                        val customName = input.text.toString().trim()
                        when (val res = SaveManager.createBackup(context, game.uri, game.title, reason = "manual", isManual = true, customName = customName)) {
                            is SaveResult.Ok -> {
                                Toast.makeText(context, "Backup saved.", Toast.LENGTH_SHORT).show()
                                refreshLists()
                            }
                            is SaveResult.Err -> Toast.makeText(context, res.message, Toast.LENGTH_LONG).show()
                        }
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            },
            LinearLayout.LayoutParams(0, 48.dp(context), 1f)
        )
        btnRow.addView(
            pillButton("Export", surfaceRaised, ink, pressed, border) { onExportSaves() },
            LinearLayout.LayoutParams(0, 48.dp(context), 1f).apply { marginStart = 6.dp(context) }
        )
        btnRow.addView(
            pillButton("Import", surfaceRaised, ink, pressed, border) {
                dlg.dismiss()
                onImportSaves()
            },
            LinearLayout.LayoutParams(0, 48.dp(context), 1f).apply { marginStart = 6.dp(context) }
        )
        card.addView(btnRow)

        val scroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
        }
        contentList = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        scroll.addView(contentList)

        val maxH = (context.resources.displayMetrics.heightPixels * 0.50f).toInt()
        card.addView(
            scroll,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, maxH)
        )

        val closeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, 8.dp(context), 0, 0)
        }
        closeRow.addView(
            TextView(context).apply {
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
            }
        )
        card.addView(closeRow)

        outer.addView(card, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        dlg.setContentView(outer)
        dlg.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        refreshLists()
        dlg.show()
    }

    private fun refreshLists() {
        contentList.removeAllViews()
        val bg = ContextCompat.getColor(context, R.color.cw_bg)
        val border = ContextCompat.getColor(context, R.color.cw_border)
        val pressed = ContextCompat.getColor(context, R.color.cw_surface_pressed)
        val surfaceRaised = ContextCompat.getColor(context, R.color.cw_surface_raised)
        val ink = ContextCompat.getColor(context, R.color.cw_ink)
        val inkSecondary = ContextCompat.getColor(context, R.color.cw_ink_secondary)
        val inkMuted = ContextCompat.getColor(context, R.color.cw_ink_muted)
        val danger = ContextCompat.getColor(context, R.color.cw_danger)

        val liveSaves = SaveManager.listLiveSaves(context, game.uri)
        val backups = SaveManager.listBackups(context, game.uri)

        contentList.addView(sectionLabel("Live Save Files (${liveSaves.size})", ink))
        if (liveSaves.isEmpty()) {
            contentList.addView(emptyLine("No save files yet. Launch the game and save in-game.", inkMuted))
        } else {
            val box = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = SurfaceStyle.rounded(context, bg, border, 1f, radiusDp = 12f)
                setPadding(12.dp(context), 8.dp(context), 12.dp(context), 8.dp(context))
            }
            liveSaves.forEach { sf ->
                val fileRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, 4.dp(context), 0, 4.dp(context))
                }
                val infoText = TextView(context).apply {
                    text = "${sf.relativePath}\n${SaveManager.formatBytes(sf.sizeBytes)} · ${SaveManager.formatTime(sf.lastModifiedMs)}"
                    typeface = fonts.monoRegular
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                    setTextColor(inkSecondary)
                }
                fileRow.addView(infoText, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

                val exportBtn = TextView(context).apply {
                    text = "Export"
                    typeface = fonts.bodyBold
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    setTextColor(accentColor)
                    gravity = Gravity.CENTER
                    minHeight = 40.dp(context)
                    setPadding(10.dp(context), 0, 10.dp(context), 0)
                    isClickable = true
                    setOnClickListener { onExportSingleSave(sf.relativePath) }
                }
                fileRow.addView(exportBtn)

                val deleteBtn = TextView(context).apply {
                    text = "Delete"
                    typeface = fonts.bodyBold
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    setTextColor(danger)
                    gravity = Gravity.CENTER
                    minHeight = 40.dp(context)
                    setPadding(10.dp(context), 0, 10.dp(context), 0)
                    isClickable = true
                    setOnClickListener {
                        AlertDialog.Builder(context)
                            .setTitle("Delete live save?")
                            .setMessage("Delete save file '${sf.relativePath}'? A safety backup will be created first.")
                            .setPositiveButton("Delete") { _, _ ->
                                when (val res = SaveManager.deleteLiveSave(context, game.uri, game.title, sf.relativePath)) {
                                    is SaveResult.Ok -> {
                                        Toast.makeText(context, "Deleted ${sf.relativePath}", Toast.LENGTH_SHORT).show()
                                        refreshLists()
                                    }
                                    is SaveResult.Err -> Toast.makeText(context, res.message, Toast.LENGTH_LONG).show()
                                }
                            }
                            .setNegativeButton("Cancel", null)
                            .show()
                    }
                }
                fileRow.addView(deleteBtn)

                box.addView(fileRow)
            }
            contentList.addView(box)
        }

        val autoStatus = if (SaveManager.isAutoBackupEnabled(context)) {
            "Auto-backup ON · keeping ${SaveManager.getRetentionCount(context)}"
        } else {
            "Auto-backup OFF"
        }
        contentList.addView(sectionLabel("Backups (${backups.size}) · $autoStatus", ink).apply {
            setPadding(0, 14.dp(context), 0, 6.dp(context))
        })

        if (backups.isEmpty()) {
            contentList.addView(emptyLine("No backups saved yet.", inkMuted))
        } else {
            backups.forEach { bkp ->
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    background = SurfaceStyle.rounded(context, bg, border, 1f, radiusDp = 12f)
                    setPadding(12.dp(context), 10.dp(context), 12.dp(context), 8.dp(context))
                }
                row.addView(TextView(context).apply {
                    val tag = if (bkp.isManual) "Manual" else "Auto (${bkp.reason})"
                    val titleStr = if (!bkp.customName.isNullOrBlank()) "${bkp.customName} ($tag)" else tag
                    text = "$titleStr  ·  ${SaveManager.formatTime(bkp.createdAtMs)}"
                    typeface = fonts.bodyBold
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setTextColor(if (bkp.isManual) accentColor else ink)
                })
                row.addView(TextView(context).apply {
                    text = "${bkp.fileCount} files · ${SaveManager.formatBytes(bkp.totalBytes)} · sha:${bkp.treeChecksum.take(8)}"
                    typeface = fonts.monoRegular
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                    setTextColor(inkMuted)
                    setPadding(0, 2.dp(context), 0, 6.dp(context))
                })
                val actRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
                actRow.addView(
                    pillButton("Restore", accentColor, CrossworldsComponents.contrastTextOn(accentColor), pressed, Color.TRANSPARENT) {
                        AlertDialog.Builder(context)
                            .setTitle("Restore backup?")
                            .setMessage("This will replace the current live saves for ${game.title}. A safety backup of your current saves will be created first.")
                            .setPositiveButton("Restore") { _, _ ->
                                when (val res = SaveManager.restoreBackup(context, game.uri, game.title, bkp)) {
                                    is SaveResult.Ok -> {
                                        Toast.makeText(context, "Restored ${res.value} save files.", Toast.LENGTH_SHORT).show()
                                        refreshLists()
                                    }
                                    is SaveResult.Err -> Toast.makeText(context, res.message, Toast.LENGTH_LONG).show()
                                }
                            }
                            .setNegativeButton("Cancel", null)
                            .show()
                    },
                    LinearLayout.LayoutParams(0, 48.dp(context), 1f)
                )
                if (bkp.isManual) {
                    actRow.addView(
                        pillButton("Rename", surfaceRaised, ink, pressed, border) {
                            val input = EditText(context).apply {
                                hint = "New backup name"
                                setText(bkp.customName ?: "Manual Backup")
                                setPadding(16.dp(context), 12.dp(context), 16.dp(context), 12.dp(context))
                                setTextColor(ink)
                            }
                            AlertDialog.Builder(context)
                                .setTitle("Rename Backup")
                                .setView(input)
                                .setPositiveButton("Save") { _, _ ->
                                    val newName = input.text.toString().trim()
                                    when (val res = SaveManager.renameBackup(context, game.uri, bkp.id, newName)) {
                                        is SaveResult.Ok -> {
                                            Toast.makeText(context, "Renamed backup.", Toast.LENGTH_SHORT).show()
                                            refreshLists()
                                        }
                                        is SaveResult.Err -> Toast.makeText(context, res.message, Toast.LENGTH_LONG).show()
                                    }
                                }
                                .setNegativeButton("Cancel", null)
                                .show()
                        },
                        LinearLayout.LayoutParams(0, 48.dp(context), 1f).apply { marginStart = 6.dp(context) }
                    )
                }
                actRow.addView(
                    pillButton("Delete", Color.TRANSPARENT, danger, pressed, border) {
                        AlertDialog.Builder(context)
                            .setTitle("Delete backup?")
                            .setMessage("Delete this backup archive from ${SaveManager.formatTime(bkp.createdAtMs)}?")
                            .setPositiveButton("Delete") { _, _ ->
                                SaveManager.deleteBackup(context, game.uri, bkp.id)
                                refreshLists()
                            }
                            .setNegativeButton("Cancel", null)
                            .show()
                    },
                    LinearLayout.LayoutParams(0, 48.dp(context), 1f).apply { marginStart = 6.dp(context) }
                )
                row.addView(actRow)
                contentList.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = 8.dp(context)
                })
            }
        }
    }

    private fun sectionLabel(text: String, color: Int): TextView = TextView(context).apply {
        this.text = text
        typeface = fonts.bodyBold
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        setTextColor(color)
        setPadding(0, 2.dp(context), 0, 6.dp(context))
    }

    private fun emptyLine(text: String, color: Int): TextView = TextView(context).apply {
        this.text = text
        typeface = fonts.bodyRegular
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        setTextColor(color)
        setPadding(2.dp(context), 2.dp(context), 2.dp(context), 6.dp(context))
    }

    private fun pillButton(
        label: String,
        fill: Int,
        textColor: Int,
        ripple: Int,
        stroke: Int,
        onClick: () -> Unit
    ): TextView = TextView(context).apply {
        text = label
        typeface = fonts.bodyBold
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        setTextColor(textColor)
        gravity = Gravity.CENTER
        minHeight = 48.dp(context)
        isClickable = true
        isFocusable = true
        background = SurfaceStyle.ripple(context, fill, ripple, stroke, radiusDp = 10f)
        setOnClickListener { onClick() }
    }
}
