package com.cyndyr.crossworlds.portal

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.cyndyr.crossworlds.R
import com.cyndyr.crossworlds.ui.CrossworldsComponents
import com.cyndyr.crossworlds.ui.CwFonts
import com.cyndyr.crossworlds.ui.SurfaceStyle
import com.cyndyr.crossworlds.ui.dp
import com.cyndyr.crossworlds.ui.dpF
import com.example.aeternumportal.data.SteamGame
import java.util.concurrent.Executor

/**
 * Renders the Steam Library cards and detail sheet inside the main non-portal
 * Aeternum home screen, reusing the same [AeternumPortalSteamBridge] models,
 * CDN cover art loader, and launch behavior as Aeternum Portal.
 */
internal object SteamLibrarySectionBuilder {

    private val mainHandler = Handler(Looper.getMainLooper())

    fun buildSteamGameCard(
        context: Context,
        fonts: CwFonts,
        game: SteamGame,
        isLinkedLocal: Boolean,
        accentColor: Int,
        executor: Executor,
        onPlay: () -> Unit,
        onOpenInSteam: () -> Unit,
        onOpenDetails: () -> Unit
    ): View {
        val surface = ContextCompat.getColor(context, R.color.cw_surface)
        val surfaceRaised = ContextCompat.getColor(context, R.color.cw_surface_raised)
        val pressed = ContextCompat.getColor(context, R.color.cw_surface_pressed)
        val border = ContextCompat.getColor(context, R.color.cw_border)
        val ink = ContextCompat.getColor(context, R.color.cw_ink)
        val inkSecondary = ContextCompat.getColor(context, R.color.cw_ink_secondary)
        val emerald = ContextCompat.getColor(context, R.color.cw_emerald)

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            contentDescription = game.title
            background = SurfaceStyle.luminousRipple(
                context = context,
                startColor = Color.argb(220, 22, 22, 34),
                endColor = Color.argb(240, 14, 14, 22),
                rippleColor = pressed,
                strokeColor = Color.argb(55, 212, 175, 55),
                radiusDp = 16f
            )
            setPadding(12.dp(context), 10.dp(context), 12.dp(context), 10.dp(context))
            setOnClickListener { onOpenDetails() }
        }

        // Steam header art thumbnail (460x215 aspect ratio approximation)
        val thumb = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = SurfaceStyle.rounded(context, surfaceRaised, Color.argb(60, 212, 175, 55), 1f, radiusDp = 10f)
            clipToOutline = true
            tag = game.headerImageUrl
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        loadHeaderInto(thumb, game, executor)
        card.addView(thumb, LinearLayout.LayoutParams(76.dp(context), 44.dp(context)))

        val textCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(12.dp(context), 0, 8.dp(context), 0)
        }
        textCol.addView(TextView(context).apply {
            text = game.title
            typeface = fonts.bodyBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(ink)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        val meta = buildString {
            append(if (isLinkedLocal) "Linked · Steam" else "Steam")
            append(" · AppID ${game.appId}")
            if (game.playtimeLabel.isNotBlank()) {
                append(" · ${game.playtimeLabel}")
            }
        }
        textCol.addView(TextView(context).apply {
            text = meta
            typeface = fonts.bodyRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(if (isLinkedLocal) emerald else inkSecondary)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, 2.dp(context), 0, 0)
        })
        card.addView(textCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        // Compact Play button (48dp touch target)
        val playBtn = TextView(context).apply {
            text = context.getString(R.string.library_play_label)
            typeface = fonts.bodyBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(CrossworldsComponents.contrastTextOn(accentColor))
            gravity = Gravity.CENTER
            minHeight = 48.dp(context)
            minWidth = 56.dp(context)
            setPadding(12.dp(context), 0, 12.dp(context), 0)
            isClickable = true
            isFocusable = true
            contentDescription = context.getString(R.string.cd_play_game, game.title)
            background = SurfaceStyle.ripple(context, accentColor, pressed, Color.TRANSPARENT, radiusDp = 10f)
            setOnClickListener { onPlay() }
        }
        card.addView(playBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            48.dp(context)
        ))

        return card
    }

    fun showSteamGameDetailDialog(
        context: Context,
        fonts: CwFonts,
        game: SteamGame,
        isLinkedLocal: Boolean,
        accentColor: Int,
        executor: Executor,
        onLaunch: () -> String?,
        onOpenInSteam: () -> String?,
        onOpenBigPicture: () -> String?
    ) {
        val dlg = Dialog(context).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        }

        val surface = ContextCompat.getColor(context, R.color.cw_surface)
        val surfaceRaised = ContextCompat.getColor(context, R.color.cw_surface_raised)
        val bg = ContextCompat.getColor(context, R.color.cw_bg)
        val border = ContextCompat.getColor(context, R.color.cw_border)
        val pressed = ContextCompat.getColor(context, R.color.cw_surface_pressed)
        val ink = ContextCompat.getColor(context, R.color.cw_ink)
        val inkSecondary = ContextCompat.getColor(context, R.color.cw_ink_secondary)
        val inkMuted = ContextCompat.getColor(context, R.color.cw_ink_muted)
        val emerald = ContextCompat.getColor(context, R.color.cw_emerald)

        val outer = FrameLayout(context).apply {
            setPadding(16.dp(context), 24.dp(context), 16.dp(context), 24.dp(context))
        }
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = SurfaceStyle.rounded(context, surface, border, 1f, radiusDp = 18f)
            clipToOutline = true
        }

        val banner = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(surfaceRaised)
            tag = game.headerImageUrl
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        loadHeaderInto(banner, game, executor)
        card.addView(banner, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            150.dp(context)
        ))

        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(18.dp(context), 14.dp(context), 18.dp(context), 14.dp(context))
        }
        body.addView(TextView(context).apply {
            text = game.title
            typeface = fonts.bodyBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            setTextColor(ink)
            maxLines = 2
        })
        body.addView(TextView(context).apply {
            text = if (isLinkedLocal) "Linked to Aeternum local folder" else "Steam Library"
            typeface = fonts.bodyMedium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(if (isLinkedLocal) emerald else accentColor)
            setPadding(0, 2.dp(context), 0, 12.dp(context))
        })

        val metaBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = SurfaceStyle.rounded(context, bg, border, 1f, radiusDp = 12f)
            setPadding(14.dp(context), 10.dp(context), 14.dp(context), 10.dp(context))
        }
        fun addRow(label: String, value: String, valueColor: Int = inkSecondary) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, 3.dp(context), 0, 3.dp(context))
            }
            row.addView(TextView(context).apply {
                text = label
                typeface = fonts.bodyRegular
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(inkMuted)
            }, LinearLayout.LayoutParams(96.dp(context), LinearLayout.LayoutParams.WRAP_CONTENT))
            row.addView(TextView(context).apply {
                text = value
                typeface = fonts.bodyMedium
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(valueColor)
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            metaBox.addView(row)
        }
        addRow("Steam AppID", game.appId.toString(), accentColor)
        addRow("Playtime", game.playtimeLabel.ifBlank { "No recorded playtime" })
        if (game.lastLaunchedLabel.isNotBlank()) {
            addRow("Last played", game.lastLaunchedLabel)
        }
        addRow("Launch URI", game.steamRunUri, inkMuted)
        body.addView(metaBox)

        val notice = TextView(context).apply {
            typeface = fonts.bodyRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(inkSecondary)
            setLineSpacing(2f.dpF(context), 1.15f)
            background = SurfaceStyle.rounded(context, surfaceRaised, border, 1f, radiusDp = 10f)
            setPadding(12.dp(context), 10.dp(context), 12.dp(context), 10.dp(context))
            visibility = View.GONE
        }
        body.addView(notice, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = 10.dp(context) })

        fun handleAction(action: () -> String?) {
            val err = action()
            if (err != null) {
                notice.text = err
                notice.visibility = View.VISIBLE
            } else {
                dlg.dismiss()
            }
        }

        body.addView(TextView(context).apply {
            text = "▶  ${if (isLinkedLocal) "Play" else "Launch via Steam"}"
            typeface = fonts.bodyBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(CrossworldsComponents.contrastTextOn(accentColor))
            gravity = Gravity.CENTER
            minHeight = 48.dp(context)
            isClickable = true
            isFocusable = true
            background = SurfaceStyle.ripple(context, accentColor, ink, Color.TRANSPARENT, radiusDp = 12f)
            setOnClickListener { handleAction(onLaunch) }
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            48.dp(context)
        ).apply { topMargin = 12.dp(context) })

        val secondaryRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 8.dp(context), 0, 0)
        }
        secondaryRow.addView(TextView(context).apply {
            text = "Open in Steam"
            typeface = fonts.bodyMedium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(accentColor)
            gravity = Gravity.CENTER
            minHeight = 48.dp(context)
            isClickable = true
            isFocusable = true
            background = SurfaceStyle.ripple(context, surfaceRaised, pressed, border, radiusDp = 10f)
            setOnClickListener { handleAction(onOpenInSteam) }
        }, LinearLayout.LayoutParams(0, 48.dp(context), 1f))
        secondaryRow.addView(TextView(context).apply {
            text = "Big Picture"
            typeface = fonts.bodyMedium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(inkSecondary)
            gravity = Gravity.CENTER
            minHeight = 48.dp(context)
            isClickable = true
            isFocusable = true
            background = SurfaceStyle.ripple(context, surfaceRaised, pressed, border, radiusDp = 10f)
            setOnClickListener { handleAction(onOpenBigPicture) }
        }, LinearLayout.LayoutParams(0, 48.dp(context), 1f).apply { marginStart = 8.dp(context) })
        body.addView(secondaryRow)

        val footerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, 8.dp(context), 0, 0)
        }
        footerRow.addView(TextView(context).apply {
            text = context.getString(R.string.detail_btn_close)
            typeface = fonts.bodyMedium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTextColor(inkSecondary)
            gravity = Gravity.CENTER
            minHeight = 48.dp(context)
            setPadding(14.dp(context), 0, 14.dp(context), 0)
            isClickable = true
            isFocusable = true
            background = SurfaceStyle.ripple(context, Color.TRANSPARENT, pressed, Color.TRANSPARENT, radiusDp = 10f)
            setOnClickListener { dlg.dismiss() }
        })
        body.addView(footerRow)

        card.addView(ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            addView(body)
        })
        outer.addView(card, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER
        ))
        dlg.setContentView(outer)
        dlg.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        dlg.show()
    }

    private fun loadHeaderInto(imageView: ImageView, game: SteamGame, executor: Executor) {
        val url = game.headerImageUrl
        val cached = AeternumPortalSteamBridge.getCachedHeaderBitmap(url)
        if (cached != null) {
            imageView.setImageBitmap(cached)
            return
        }
        executor.execute {
            val bmp = AeternumPortalSteamBridge.fetchHeaderBitmap(url, game.fallbackImageUrl)
                ?: return@execute
            mainHandler.post {
                if (imageView.tag == url) {
                    imageView.setImageBitmap(bmp)
                }
            }
        }
    }
}
