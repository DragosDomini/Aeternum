package com.cyndyr.crossworlds.ui

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.view.Window
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.cyndyr.crossworlds.R
import com.cyndyr.crossworlds.audio.PhoneMediaRemoteController
import com.cyndyr.crossworlds.audio.PhoneMediaTrackInfo

/**
 * In-app media player showing artist, song name, album, current time, duration,
 * and live controls connected directly to the user's phone audio player.
 */
internal class AeternumMusicPlayerDialog(
    private val context: Context,
    private val fonts: CwFonts,
    private val accentColor: Int
) {
    private val handler = Handler(Looper.getMainLooper())

    fun show() {
        val dlg = Dialog(context).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        }

        val surface = ContextCompat.getColor(context, R.color.cw_surface)
        val surfaceRaised = ContextCompat.getColor(context, R.color.cw_surface_raised)
        val border = ContextCompat.getColor(context, R.color.cw_border)
        val pressed = ContextCompat.getColor(context, R.color.cw_surface_pressed)
        val ink = ContextCompat.getColor(context, R.color.cw_ink)
        val inkSecondary = ContextCompat.getColor(context, R.color.cw_ink_secondary)
        val inkMuted = ContextCompat.getColor(context, R.color.cw_ink_muted)
        val emerald = ContextCompat.getColor(context, R.color.cw_emerald)

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = SurfaceStyle.rounded(context, surface, border, 1f, radiusDp = 18f)
            setPadding(18.dp(context), 18.dp(context), 18.dp(context), 16.dp(context))
        }

        root.addView(TextView(context).apply {
            text = "Aeternum Media Player"
            typeface = fonts.bodyBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            setTextColor(ink)
        })
        root.addView(TextView(context).apply {
            text = "Connected to phone audio. Hit skip to advance tracks on the source player."
            typeface = fonts.bodyRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(inkMuted)
            setPadding(0, 2.dp(context), 0, 14.dp(context))
            setLineSpacing(2f.dpF(context), 1.15f)
        })

        // Track Info Card
        val infoBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = SurfaceStyle.rounded(context, surfaceRaised, accentColor, 1f, radiusDp = 12f)
            setPadding(14.dp(context), 14.dp(context), 14.dp(context), 14.dp(context))
        }

        val songTitleView = TextView(context).apply {
            text = "Loading track…"
            typeface = fonts.bodyBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTextColor(ink)
            maxLines = 1
        }
        val artistView = TextView(context).apply {
            text = "Artist & Album"
            typeface = fonts.bodyMedium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(accentColor)
            maxLines = 1
            setPadding(0, 2.dp(context), 0, 8.dp(context))
        }

        // Time Progress Bar & Time labels
        val progressBar = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            progress = 0
            progressTintList = android.content.res.ColorStateList.valueOf(accentColor)
        }

        val timeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 4.dp(context), 0, 0)
        }
        val currentTimeView = TextView(context).apply {
            text = "0:00"
            typeface = fonts.monoRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(inkMuted)
        }
        val durationView = TextView(context).apply {
            text = "3:00"
            typeface = fonts.monoRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(inkMuted)
            gravity = Gravity.END
        }
        timeRow.addView(currentTimeView, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        timeRow.addView(durationView, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        infoBox.addView(songTitleView)
        infoBox.addView(artistView)
        infoBox.addView(progressBar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = 4.dp(context) })
        infoBox.addView(timeRow)
        root.addView(infoBox)

        fun formatTime(ms: Long): String {
            val totalSec = (ms / 1000L).coerceAtLeast(0L)
            val min = totalSec / 60L
            val sec = totalSec % 60L
            return "%d:%02d".format(min, sec)
        }

        fun updateUi(info: PhoneMediaTrackInfo) {
            songTitleView.text = info.title
            artistView.text = "${info.artist} · ${info.album}"
            currentTimeView.text = formatTime(info.positionMs)
            durationView.text = formatTime(info.durationMs)
            val prog = if (info.durationMs > 0L) {
                ((info.positionMs.toDouble() / info.durationMs.toDouble()) * 1000.0).toInt().coerceIn(0, 1000)
            } else {
                0
            }
            progressBar.progress = prog
        }

        val pollRunnable = object : Runnable {
            override fun run() {
                if (!dlg.isShowing) return
                val info = PhoneMediaRemoteController.getActiveTrackInfo(context)
                updateUi(info)
                handler.postDelayed(this, 1000L)
            }
        }
        handler.post(pollRunnable)

        // Notification permission banner if not granted
        val permNotice = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = SurfaceStyle.rounded(context, surfaceRaised, ContextCompat.getColor(context, R.color.cw_amber), 1f, radiusDp = 10f)
            setPadding(12.dp(context), 10.dp(context), 12.dp(context), 10.dp(context))
        }
        permNotice.addView(TextView(context).apply {
            text = "Enable Notification Access to view live song titles and artists from Spotify / YouTube Music."
            typeface = fonts.bodyRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(ink)
            setLineSpacing(1.5f.dpF(context), 1.15f)
        })
        val enablePermBtn = TextView(context).apply {
            text = "Open Notification Settings"
            typeface = fonts.bodyBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(CrossworldsComponents.contrastTextOn(accentColor))
            gravity = Gravity.CENTER
            minHeight = 48.dp(context)
            setPadding(14.dp(context), 0, 14.dp(context), 0)
            isClickable = true
            isFocusable = true
            background = SurfaceStyle.ripple(context, accentColor, pressed, Color.TRANSPARENT, radiusDp = 10f)
            setOnClickListener {
                PhoneMediaRemoteController.openNotificationListenerSettings(context)
            }
        }
        permNotice.addView(enablePermBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 48.dp(context)).apply { topMargin = 8.dp(context) })

        val hasPerm = PhoneMediaRemoteController.hasNotificationListenerPermission(context)
        if (!hasPerm) {
            root.addView(
                permNotice,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = 10.dp(context) }
            )
        }

        // Controls Row: Prev, Play/Pause, Next
        val controlsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, 16.dp(context), 0, 12.dp(context))
        }

        fun btn(label: String, isPrimary: Boolean, onClick: () -> Unit): TextView = TextView(context).apply {
            text = label
            contentDescription = label
            typeface = fonts.bodyBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTextColor(if (isPrimary) CrossworldsComponents.contrastTextOn(accentColor) else ink)
            gravity = Gravity.CENTER
            minHeight = 48.dp(context)
            minWidth = 48.dp(context)
            setPadding(16.dp(context), 0, 16.dp(context), 0)
            isClickable = true
            isFocusable = true
            background = SurfaceStyle.ripple(
                context,
                if (isPrimary) accentColor else surfaceRaised,
                pressed,
                if (isPrimary) Color.TRANSPARENT else border,
                radiusDp = 12f
            )
            setOnClickListener { onClick() }
        }

        controlsRow.addView(
            btn("⏮ Prev", false) {
                PhoneMediaRemoteController.skipPrevious(context)
                updateUi(PhoneMediaRemoteController.getActiveTrackInfo(context))
            },
            LinearLayout.LayoutParams(0, 48.dp(context), 1f)
        )
        controlsRow.addView(
            btn("⏯ Play / Pause", true) {
                PhoneMediaRemoteController.playPause(context)
                updateUi(PhoneMediaRemoteController.getActiveTrackInfo(context))
            },
            LinearLayout.LayoutParams(0, 48.dp(context), 1.3f).apply { marginStart = 8.dp(context); marginEnd = 8.dp(context) }
        )
        controlsRow.addView(
            btn("⏭ Skip", false) {
                PhoneMediaRemoteController.skipNext(context)
                updateUi(PhoneMediaRemoteController.getActiveTrackInfo(context))
            },
            LinearLayout.LayoutParams(0, 48.dp(context), 1f)
        )
        root.addView(controlsRow)

        // Volume Row
        val volRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 4.dp(context), 0, 8.dp(context))
        }
        volRow.addView(TextView(context).apply {
            text = "Volume"
            typeface = fonts.bodyMedium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(inkSecondary)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        volRow.addView(btn("🔉 -", false) { PhoneMediaRemoteController.volumeDown(context) }, LinearLayout.LayoutParams(64.dp(context), 48.dp(context)))
        volRow.addView(btn("🔊 +", false) { PhoneMediaRemoteController.volumeUp(context) }, LinearLayout.LayoutParams(64.dp(context), 48.dp(context)).apply { marginStart = 8.dp(context) })
        root.addView(volRow)

        // Close button
        root.addView(
            btn("Close", false) { dlg.dismiss() },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 48.dp(context)).apply { topMargin = 8.dp(context) }
        )

        dlg.setOnDismissListener {
            handler.removeCallbacksAndMessages(null)
        }

        dlg.setContentView(root)
        dlg.window?.setLayout(
            (context.resources.displayMetrics.widthPixels * 0.92f).toInt().coerceAtMost(520.dp(context)),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        dlg.show()
    }
}
