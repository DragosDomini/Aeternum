package com.cyndyr.crossworlds.pcruntime

import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.view.Window
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.cyndyr.crossworlds.R
import com.cyndyr.crossworlds.ui.CrossworldsComponents
import com.cyndyr.crossworlds.ui.CwFonts
import com.cyndyr.crossworlds.ui.SurfaceStyle
import com.cyndyr.crossworlds.ui.dp
import com.cyndyr.crossworlds.ui.dpF

/**
 * Displays live Milestone 1 Android compatibility checks, hardware capabilities,
 * PC runtime component availability + licenses, container count, and recent logs.
 */
internal class PcRuntimeDiagnosticsDialog(
    private val context: Context,
    private val fonts: CwFonts,
    private val accentColor: Int,
    private val onStatusChanged: ((PcRuntimeStatusSnapshot) -> Unit)? = null
) {
    private val surface = ContextCompat.getColor(context, R.color.cw_surface)
    private val surfaceRaised = ContextCompat.getColor(context, R.color.cw_surface_raised)
    private val pressed = ContextCompat.getColor(context, R.color.cw_surface_pressed)
    private val border = ContextCompat.getColor(context, R.color.cw_border)
    private val ink = ContextCompat.getColor(context, R.color.cw_ink)
    private val inkSecondary = ContextCompat.getColor(context, R.color.cw_ink_secondary)
    private val inkMuted = ContextCompat.getColor(context, R.color.cw_ink_muted)
    private val amber = ContextCompat.getColor(context, R.color.cw_amber)
    private val emerald = ContextCompat.getColor(context, R.color.cw_emerald)
    private val danger = ContextCompat.getColor(context, R.color.cw_danger)

    fun show() {
        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = SurfaceStyle.rounded(context, surface, border, 1f, radiusDp = 18f)
            setPadding(16.dp(context), 16.dp(context), 16.dp(context), 14.dp(context))
        }

        root.addView(TextView(context).apply {
            text = "PC Gaming Runtime Diagnostics"
            typeface = fonts.bodyBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            setTextColor(ink)
        })
        root.addView(TextView(context).apply {
            text = "Milestone 1 · Hardware Compatibility & Runtime Foundation"
            typeface = fonts.monoRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(inkMuted)
            setPadding(0, 2.dp(context), 0, 10.dp(context))
        })

        val scrollContent = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        val scroll = ScrollView(context).apply {
            addView(scrollContent)
        }
        val maxScrollHeight = (context.resources.displayMetrics.heightPixels * 0.62f).toInt().coerceAtLeast(240.dp(context))
        root.addView(
            scroll,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, maxScrollHeight)
        )

        fun renderSnapshot(snapshot: PcRuntimeStatusSnapshot) {
            scrollContent.removeAllViews()
            val assessment = snapshot.assessment
            val gateColor = when (assessment.status) {
                DeviceCompatibilityStatus.COMPATIBLE -> emerald
                DeviceCompatibilityStatus.PARTIALLY_COMPATIBLE,
                DeviceCompatibilityStatus.EXPERIMENTAL -> amber
                DeviceCompatibilityStatus.INCOMPATIBLE,
                DeviceCompatibilityStatus.UNABLE_TO_VERIFY -> danger
            }

            // Gate status header card
            val statusCard = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = SurfaceStyle.rounded(context, surfaceRaised, gateColor, 1f, radiusDp = 12f)
                setPadding(12.dp(context), 10.dp(context), 12.dp(context), 10.dp(context))
            }
            statusCard.addView(TextView(context).apply {
                text = "GATE: ${assessment.status.label.uppercase()}"
                typeface = fonts.bodyBold
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTextColor(gateColor)
            })
            statusCard.addView(TextView(context).apply {
                text = "Runtime state: ${snapshot.state.label}\n${assessment.summary}"
                typeface = fonts.bodyRegular
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTextColor(inkSecondary)
                setPadding(0, 4.dp(context), 0, 0)
                setLineSpacing(2f.dpF(context), 1.15f)
            })
            statusCard.addView(TextView(context).apply {
                text = "Windows .exe execution is not verified on hardware yet. " +
                    "Unsigned or unverified runtime binaries are blocked (fail-closed)."
                typeface = fonts.bodyRegular
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                setTextColor(amber)
                setPadding(0, 6.dp(context), 0, 0)
            })
            scrollContent.addView(statusCard)

            // Compatibility checks
            scrollContent.addView(sectionHeader("Mandatory & Advisory Checks"))
            assessment.checks.forEach { check ->
                val color = when (check.outcome) {
                    CheckOutcome.PASS -> emerald
                    CheckOutcome.WARN -> amber
                    CheckOutcome.FAIL -> danger
                    CheckOutcome.UNKNOWN -> inkMuted
                }
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    background = SurfaceStyle.rounded(context, surfaceRaised, border, 1f, radiusDp = 10f)
                    setPadding(10.dp(context), 8.dp(context), 10.dp(context), 8.dp(context))
                }
                row.addView(TextView(context).apply {
                    text = "[${check.outcome.label}] ${check.title}${if (check.mandatory) " · Mandatory" else ""}"
                    typeface = fonts.bodyBold
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setTextColor(color)
                })
                row.addView(TextView(context).apply {
                    text = "Measured: ${check.measuredValue}\nRequired: ${check.requirement}\n${check.explanation}"
                    typeface = fonts.bodyRegular
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                    setTextColor(inkMuted)
                    setPadding(0, 2.dp(context), 0, 0)
                    setLineSpacing(1.5f.dpF(context), 1.12f)
                })
                scrollContent.addView(
                    row,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = 6.dp(context) }
                )
            }

            // Runtime components & licensing
            scrollContent.addView(sectionHeader("Runtime Components & Upstream Licenses"))
            val installedMap = snapshot.installedComponents.associateBy { it.componentType }
            PcComponentType.entries.forEach { type ->
                val installed = installedMap[type]
                val label = if (installed != null) "INSTALLED v${installed.version}" else "NOT INSTALLED"
                val color = when {
                    installed != null && installed.signatureVerified -> emerald
                    type.requiredForBaseline -> amber
                    else -> inkMuted
                }
                val compCard = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    background = SurfaceStyle.rounded(context, surfaceRaised, border, 1f, radiusDp = 10f)
                    setPadding(10.dp(context), 8.dp(context), 10.dp(context), 8.dp(context))
                }
                compCard.addView(TextView(context).apply {
                    text = "${type.displayName} — $label"
                    typeface = fonts.bodyBold
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setTextColor(color)
                })
                compCard.addView(TextView(context).apply {
                    text = "License: ${type.licenseId} · ${if (type.requiredForBaseline) "Required for baseline" else "Optional"}\n${type.redistributionNotes}"
                    typeface = fonts.bodyRegular
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                    setTextColor(inkMuted)
                    setPadding(0, 2.dp(context), 0, 0)
                })
                scrollContent.addView(
                    compCard,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = 6.dp(context) }
                )
            }

            // Storage isolation & containers
            scrollContent.addView(sectionHeader("Storage Isolation & Containers"))
            scrollContent.addView(TextView(context).apply {
                text = "Isolated root: ${snapshot.runtimeRootPath}\n" +
                    "Containers: ${snapshot.containerCount}\n" +
                    "Trusted signing keys configured: ${if (snapshot.trustedSigningKeysConfigured) "Yes" else "No (fail-closed)"}"
                typeface = fonts.monoRegular
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                setTextColor(inkSecondary)
                background = SurfaceStyle.rounded(context, surfaceRaised, border, 1f, radiusDp = 10f)
                setPadding(10.dp(context), 8.dp(context), 10.dp(context), 8.dp(context))
            })

            // Recent logs
            scrollContent.addView(sectionHeader("Recent Runtime Logs"))
            scrollContent.addView(TextView(context).apply {
                text = if (snapshot.recentLogs.isEmpty()) "(no logs yet)"
                else snapshot.recentLogs.takeLast(18).joinToString("\n")
                typeface = fonts.monoRegular
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                setTextColor(inkMuted)
                background = SurfaceStyle.rounded(context, surfaceRaised, border, 1f, radiusDp = 10f)
                setPadding(10.dp(context), 8.dp(context), 10.dp(context), 8.dp(context))
            })
        }

        renderSnapshot(PcRuntimeManager.getRuntimeStatus(context))

        val rowTop = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 12.dp(context), 0, 0)
        }
        val reassessBtn = actionButton("Re-assess", accentColor, surfaceRaised, border) {
            PcRuntimeManager.assessDeviceCompatibility(context)
            val updated = PcRuntimeManager.getRuntimeStatus(context)
            if (dialog.isShowing) renderSnapshot(updated)
            onStatusChanged?.invoke(updated)
        }
        val initBtn = actionButton("Initialize Runtime", CrossworldsComponents.contrastTextOn(accentColor), accentColor, Color.TRANSPARENT) {
            when (val res = PcRuntimeManager.initializeRuntime(context)) {
                is PcRuntimeOperationResult.Success -> {
                    if (dialog.isShowing) renderSnapshot(res.value)
                    onStatusChanged?.invoke(res.value)
                    Toast.makeText(context, res.message, Toast.LENGTH_SHORT).show()
                }
                is PcRuntimeOperationResult.Blocked -> {
                    val updated = PcRuntimeManager.getRuntimeStatus(context)
                    if (dialog.isShowing) renderSnapshot(updated)
                    onStatusChanged?.invoke(updated)
                    Toast.makeText(context, "Blocked: ${res.status?.label ?: res.reasons.firstOrNull()}", Toast.LENGTH_LONG).show()
                }
                is PcRuntimeOperationResult.Unavailable -> {
                    val updated = PcRuntimeManager.getRuntimeStatus(context)
                    if (dialog.isShowing) renderSnapshot(updated)
                    onStatusChanged?.invoke(updated)
                    Toast.makeText(context, res.reason, Toast.LENGTH_LONG).show()
                }
                is PcRuntimeOperationResult.Error -> {
                    val updated = PcRuntimeManager.getRuntimeStatus(context)
                    if (dialog.isShowing) renderSnapshot(updated)
                    onStatusChanged?.invoke(updated)
                    Toast.makeText(context, res.reason, Toast.LENGTH_LONG).show()
                }
            }
        }
        rowTop.addView(reassessBtn, LinearLayout.LayoutParams(0, 48.dp(context), 1f))
        rowTop.addView(initBtn, LinearLayout.LayoutParams(0, 48.dp(context), 1f).apply { marginStart = 8.dp(context) })
        root.addView(rowTop)

        val rowBottom = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 8.dp(context), 0, 0)
        }
        val copyBtn = actionButton("Copy Report", inkSecondary, surfaceRaised, border) {
            val report = PcRuntimeManager.formatDiagnosticsReport(context)
            val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cb?.setPrimaryClip(ClipData.newPlainText("Aeternum PC Runtime Diagnostics", report))
            Toast.makeText(context, "PC Runtime diagnostics copied.", Toast.LENGTH_SHORT).show()
        }
        val closeBtn = actionButton("Close", ink, surfaceRaised, border) { dialog.dismiss() }
        rowBottom.addView(copyBtn, LinearLayout.LayoutParams(0, 48.dp(context), 1f))
        rowBottom.addView(closeBtn, LinearLayout.LayoutParams(0, 48.dp(context), 1f).apply { marginStart = 8.dp(context) })
        root.addView(rowBottom)

        dialog.setContentView(root)
        dialog.window?.setLayout(
            (context.resources.displayMetrics.widthPixels * 0.92f).toInt().coerceAtMost(600.dp(context)),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        dialog.show()
    }

    private fun sectionHeader(title: String): TextView = TextView(context).apply {
        text = title
        typeface = fonts.bodyBold
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        setTextColor(ink)
        setPadding(0, 12.dp(context), 0, 4.dp(context))
    }

    private fun actionButton(
        label: String,
        textColor: Int,
        bgColor: Int,
        strokeColor: Int,
        onClick: () -> Unit
    ): TextView = TextView(context).apply {
        text = label
        contentDescription = label
        typeface = fonts.bodyBold
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        setTextColor(textColor)
        gravity = Gravity.CENTER
        minHeight = 48.dp(context)
        isClickable = true
        isFocusable = true
        background = SurfaceStyle.ripple(context, bgColor, pressed, strokeColor, radiusDp = 10f)
        setOnClickListener { onClick() }
    }
}
