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
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.cyndyr.crossworlds.R
import com.cyndyr.crossworlds.audio.PhoneMediaRemoteController

/**
 * Unified Aeternum Hamburger Menu (Portal-parity Celestial Gold / Obsidian design).
 * Consolidates the universal Aeternum Media Player (all Android players), Background Image/GIF &
 * Hero Art changer, Retro Gaming (Libretro L1), and Settings in one clean menu.
 */
internal class AeternumHamburgerMenuDialog(
    private val context: Context,
    private val fonts: CwFonts,
    private val accentColor: Int,
    private val onOpenMediaPlayer: () -> Unit,
    private val onChangeBackground: () -> Unit,
    private val onOpenLibretro: () -> Unit,
    private val onOpenSettings: () -> Unit
) {
    private val handler = Handler(Looper.getMainLooper())

    fun show() {
        val dlg = Dialog(context).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        }

        val surfaceRaised = ContextCompat.getColor(context, R.color.cw_surface_raised)
        val pressed = ContextCompat.getColor(context, R.color.cw_surface_pressed)
        val border = ContextCompat.getColor(context, R.color.cw_border)
        val ink = ContextCompat.getColor(context, R.color.cw_ink)
        val inkMuted = ContextCompat.getColor(context, R.color.cw_ink_muted)

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = SurfaceStyle.gradientCard(
                context = context,
                startColor = Color.argb(248, 17, 17, 26),
                endColor = Color.argb(254, 8, 8, 13),
                strokeColor = Color.argb(100, 212, 175, 55),
                radiusDp = 18f
            )
            setPadding(16.dp(context), 16.dp(context), 16.dp(context), 14.dp(context))
        }

        root.addView(TextView(context).apply {
            text = "◈ AETERNUM MENU"
            typeface = fonts.orbitronBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTextColor(accentColor)
            letterSpacing = 0.08f
        })
        root.addView(TextView(context).apply {
            text = "Media controls, background artwork, retro cores & settings"
            typeface = fonts.bodyRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(inkMuted)
            setPadding(0, 2.dp(context), 0, 12.dp(context))
        })

        val scrollContent = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            addView(scrollContent)
        }
        val maxH = (context.resources.displayMetrics.heightPixels * 0.68f).toInt().coerceAtLeast(240.dp(context))
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, maxH))

        // Live Universal Media Player Card inside menu
        val mediaCard = AeternumMediaPlayerCard(context, fonts, accentColor)
        mediaCard.update(PhoneMediaRemoteController.getActiveTrackInfo(context))
        scrollContent.addView(mediaCard)

        val pollRunnable = object : Runnable {
            override fun run() {
                if (!dlg.isShowing) return
                mediaCard.update(PhoneMediaRemoteController.getActiveTrackInfo(context))
                handler.postDelayed(this, 1000L)
            }
        }
        handler.post(pollRunnable)

        fun addMenuItem(title: String, subtitle: String, iconBadge: String, action: () -> Unit) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = 60.dp(context)
                isClickable = true
                isFocusable = true
                contentDescription = title
                background = SurfaceStyle.ripple(context, surfaceRaised, pressed, border, radiusDp = 12f)
                setPadding(14.dp(context), 10.dp(context), 14.dp(context), 10.dp(context))
                setOnClickListener {
                    dlg.dismiss()
                    action()
                }
            }
            row.addView(TextView(context).apply {
                text = iconBadge
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
                gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(34.dp(context), 34.dp(context)))

            val col = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(10.dp(context), 0, 0, 0)
            }
            col.addView(TextView(context).apply {
                text = title
                typeface = fonts.bodyBold
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                setTextColor(ink)
            })
            col.addView(TextView(context).apply {
                text = subtitle
                typeface = fonts.bodyRegular
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTextColor(inkMuted)
            })
            row.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            scrollContent.addView(
                row,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = 10.dp(context)
                }
            )
        }

        addMenuItem(
            title = "Full Audio Player",
            subtitle = "Expanded track view, album art & volume controls",
            iconBadge = "🎵",
            action = onOpenMediaPlayer
        )
        addMenuItem(
            title = "Background Image & Hero Art",
            subtitle = "Change app wallpaper, animated GIF, or hero banner",
            iconBadge = "🖼",
            action = onChangeBackground
        )
        addMenuItem(
            title = "Retro Gaming (Libretro L1)",
            subtitle = "ARM64 cores, ROM import, video/audio & controller profiles",
            iconBadge = "🕹",
            action = onOpenLibretro
        )
        addMenuItem(
            title = "Settings",
            subtitle = "Appearance, API keys, backups & runtime configuration",
            iconBadge = "⚙",
            action = onOpenSettings
        )

        val closeBtn = TextView(context).apply {
            text = "Close"
            typeface = fonts.bodyBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(ink)
            gravity = Gravity.CENTER
            minHeight = 48.dp(context)
            isClickable = true
            isFocusable = true
            background = SurfaceStyle.ripple(context, surfaceRaised, pressed, border, radiusDp = 12f)
            setOnClickListener { dlg.dismiss() }
        }
        root.addView(closeBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 48.dp(context)).apply {
            topMargin = 10.dp(context)
        })

        dlg.setOnDismissListener { handler.removeCallbacksAndMessages(null) }
        dlg.setContentView(root)
        dlg.window?.setLayout(
            (context.resources.displayMetrics.widthPixels * 0.92f).toInt().coerceAtMost(520.dp(context)),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        dlg.show()
    }
}
