package com.cyndyr.crossworlds.ui

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.drawable.GradientDrawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.cyndyr.crossworlds.R
import java.io.File

/**
 * Clean, human-crafted Crossworlds header: crisp rounded emblem, Orbitron
 * wordmark, short honest tagline, and optional SteamGridDB hero artwork backdrop.
 */
internal object CrossworldsHeroBuilder {

    fun build(
        context: Context,
        fonts: CwFonts,
        heroIconSpec: IconSpec,
        accentColor: Int,
        heroBannerPath: String? = null,
        hasAppBackgroundMedia: Boolean = false,
        onCustomizeHeroIcon: () -> Unit,
        onFetchHeroArtwork: () -> Unit,
        onOpenSettings: () -> Unit
    ): View {
        val bg = ContextCompat.getColor(context, R.color.cw_bg)
        val surface = ContextCompat.getColor(context, R.color.cw_surface)
        val border = ContextCompat.getColor(context, R.color.cw_border)
        val pressed = ContextCompat.getColor(context, R.color.cw_surface_pressed)
        val ink = ContextCompat.getColor(context, R.color.cw_ink)
        val inkSecondary = ContextCompat.getColor(context, R.color.cw_ink_secondary)

        val wrapper = FrameLayout(context)

        val heroBitmap = heroBannerPath?.takeIf { File(it).exists() }?.let {
            BitmapFactory.decodeFile(it)
        }
        if (heroBitmap != null) {
            wrapper.addView(
                ImageView(context).apply {
                    setImageBitmap(heroBitmap)
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    alpha = 0.65f
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                },
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            )
            wrapper.addView(
                View(context).apply {
                    background = GradientDrawable(
                        GradientDrawable.Orientation.TOP_BOTTOM,
                        intArrayOf(
                            0x550E1015.toInt(),
                            0xB80E1015.toInt(),
                            if (hasAppBackgroundMedia) Color.TRANSPARENT else bg
                        )
                    )
                },
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            )
        }

        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val topPad = if (heroBitmap != null) 44.dp(context) else 28.dp(context)
            setPadding(20.dp(context), topPad, 12.dp(context), 20.dp(context))
        }

        // Row: Emblem + Orbitron wordmark + quiet artwork & settings buttons
        val topRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val emblemTile = FrameLayout(context).apply {
            isClickable = true
            isFocusable = true
            contentDescription = context.getString(R.string.cd_customize_hero_icon)
            background = SurfaceStyle.ripple(
                context = context,
                fillColor = surface,
                rippleColor = pressed,
                strokeColor = accentColor,
                radiusDp = 14f
            )
            clipToOutline = true
            setOnClickListener { onCustomizeHeroIcon() }

            val img = ImageView(context).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            heroIconSpec.applyTo(img, padPx = 10.dp(context), accentColor = accentColor)
            addView(img, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }
        topRow.addView(emblemTile, LinearLayout.LayoutParams(52.dp(context), 52.dp(context)))

        val titleCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(14.dp(context), 0, 4.dp(context), 0)
        }

        val p1 = context.getString(R.string.logo_word_primary)
        val p2 = context.getString(R.string.logo_word_secondary)
        val lockup = SpannableStringBuilder().apply {
            append(p1)
            setSpan(ForegroundColorSpan(ink), 0, p1.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            val s = length
            append(p2)
            setSpan(ForegroundColorSpan(accentColor), s, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }

        titleCol.addView(
            TextView(context).apply {
                text = lockup
                typeface = fonts.orbitronBold
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                letterSpacing = 0.03f
                maxLines = 1
                includeFontPadding = false
                setAutoSizeTextTypeUniformWithConfiguration(
                    11,
                    22,
                    1,
                    TypedValue.COMPLEX_UNIT_SP
                )
            },
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        titleCol.addView(TextView(context).apply {
            text = context.getString(R.string.logo_tagline)
            typeface = fonts.bodyRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(inkSecondary)
            setPadding(0, 3.dp(context), 0, 0)
        })

        topRow.addView(titleCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        // Quiet 48dp artwork button for SteamGridDB hero/icon browsing
        topRow.addView(
            FrameLayout(context).apply {
                isClickable = true
                isFocusable = true
                contentDescription = context.getString(R.string.cd_fetch_sgdb)
                background = SurfaceStyle.circleRipple(context, pressed, Color.TRANSPARENT)
                setOnClickListener { onFetchHeroArtwork() }
                addView(
                    ImageView(context).apply {
                        setImageResource(R.drawable.ic_photo)
                        setColorFilter(accentColor, PorterDuff.Mode.SRC_IN)
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    },
                    FrameLayout.LayoutParams(20.dp(context), 20.dp(context), Gravity.CENTER)
                )
            },
            LinearLayout.LayoutParams(48.dp(context), 48.dp(context))
        )

        // Quiet 48dp settings button
        topRow.addView(
            FrameLayout(context).apply {
                isClickable = true
                isFocusable = true
                contentDescription = context.getString(R.string.cd_open_settings)
                background = SurfaceStyle.circleRipple(context, pressed, Color.TRANSPARENT)
                setOnClickListener { onOpenSettings() }
                addView(
                    ImageView(context).apply {
                        setImageResource(R.drawable.ic_settings)
                        setColorFilter(accentColor, PorterDuff.Mode.SRC_IN)
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    },
                    FrameLayout.LayoutParams(20.dp(context), 20.dp(context), Gravity.CENTER)
                )
            },
            LinearLayout.LayoutParams(48.dp(context), 48.dp(context))
        )

        content.addView(topRow)

        wrapper.addView(
            content,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        )
        return wrapper
    }
}
