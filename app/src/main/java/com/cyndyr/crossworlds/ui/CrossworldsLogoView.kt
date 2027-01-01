package com.cyndyr.crossworlds.ui

import android.content.Context
import android.graphics.Bitmap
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
import com.cyndyr.crossworlds.audio.PhoneMediaRemoteController
import com.cyndyr.crossworlds.audio.PhoneMediaTrackInfo
import java.io.File

internal class MiniMediaButtonHandle(
    val container: FrameLayout,
    val artImage: ImageView,
    val badgeDot: View
) {
    private var lastArtKey: String? = null
    private var lastBitmap: Bitmap? = null

    fun update(context: Context, accentColor: Int, info: PhoneMediaTrackInfo) {
        val statusColor = when {
            info.isPlaying -> ContextCompat.getColor(context, R.color.cw_emerald)
            !info.sourcePackage.isNullOrBlank() -> ContextCompat.getColor(context, R.color.cw_amber)
            else -> ContextCompat.getColor(context, R.color.cw_ink_muted)
        }
        (badgeDot.background as? GradientDrawable)?.setColor(statusColor)

        val playerName = info.sourceLabel ?: info.lastPlayerLabel ?: "audio player"
        container.contentDescription = if (info.isPlaying) {
            "Audio player: ${info.title} (${info.artist}). Tap to open."
        } else {
            "Open audio player ($playerName)"
        }

        val keyChanged = info.artworkKey != lastArtKey
        lastArtKey = info.artworkKey

        val bmp = info.albumArt
        if (bmp != null) {
            if (keyChanged || lastBitmap !== bmp) {
                applyArt(bmp)
            }
            return
        }

        val uri = info.albumArtUri
        if (!uri.isNullOrBlank()) {
            val cached = PhoneMediaRemoteController.getCachedAlbumArt(uri)
            if (cached != null) {
                if (keyChanged || lastBitmap !== cached) {
                    applyArt(cached)
                }
                return
            }
            if (keyChanged) showPlaceholder(context, accentColor)
            val expectedKey = info.artworkKey
            PhoneMediaRemoteController.loadAlbumArtAsync(context, uri) { loaded ->
                if (loaded != null && lastArtKey == expectedKey && container.isAttachedToWindow) {
                    applyArt(loaded)
                }
            }
            return
        }

        if (keyChanged || lastBitmap != null) {
            showPlaceholder(context, accentColor)
        }
    }

    private fun applyArt(bitmap: Bitmap) {
        lastBitmap = bitmap
        artImage.clearColorFilter()
        artImage.setPadding(0, 0, 0, 0)
        artImage.scaleType = ImageView.ScaleType.CENTER_CROP
        artImage.setImageBitmap(bitmap)
    }

    private fun showPlaceholder(context: Context, accentColor: Int) {
        lastBitmap = null
        val pad = 7.dp(context)
        artImage.setPadding(pad, pad, pad, pad)
        artImage.scaleType = ImageView.ScaleType.CENTER_INSIDE
        artImage.setImageResource(R.drawable.ic_music_note)
        artImage.setColorFilter(accentColor, PorterDuff.Mode.SRC_IN)
    }
}

/**
 * Clean, human-crafted Crossworlds header: crisp rounded emblem, Orbitron
 * wordmark, short honest tagline, top-right mini audio + hamburger menu buttons,
 * and optional SteamGridDB hero artwork backdrop.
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
        onOpenMediaPlayer: () -> Unit,
        onOpenMenu: () -> Unit,
        onMiniMediaBound: ((MiniMediaButtonHandle) -> Unit)? = null
    ): View {
        val bg = ContextCompat.getColor(context, R.color.cw_bg)
        val surface = ContextCompat.getColor(context, R.color.cw_surface)
        val border = ContextCompat.getColor(context, R.color.cw_border)
        val pressed = ContextCompat.getColor(context, R.color.cw_surface_pressed)
        val ink = ContextCompat.getColor(context, R.color.cw_ink)
        val inkSecondary = ContextCompat.getColor(context, R.color.cw_ink_secondary)

        val wrapper = FrameLayout(context)

        val heroBitmap = heroBannerPath?.takeIf { File(it).exists() }?.let {
            SurfaceStyle.decodeSampledBitmap(it, maxDimPx = 1280)
        }
        if (heroBitmap != null) {
            wrapper.addView(
                BackdropImageView(context).apply {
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

        val isPortrait = context.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val topPad = if (heroBitmap != null) 36.dp(context) else 20.dp(context)
            val startPad = if (isPortrait) 16.dp(context) else 20.dp(context)
            val endPad = if (isPortrait) 14.dp(context) else 20.dp(context)
            setPadding(startPad, topPad, endPad, 18.dp(context))
        }

        // Top Console Status Telemetry Bar (Portal Parity)
        val statusBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(2.dp(context), 0, 2.dp(context), 12.dp(context))
        }
        val statusPill = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = SurfaceStyle.pill(context, Color.argb(32, 212, 175, 55), strokeColor = Color.argb(80, 212, 175, 55))
            setPadding(10.dp(context), 3.dp(context), 10.dp(context), 3.dp(context))
            addView(TextView(context).apply {
                text = "◈ "
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            })
            addView(TextView(context).apply {
                text = "AETERNUM OS // CONSOLE"
                typeface = fonts.orbitronBold
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                setTextColor(ink)
                letterSpacing = 0.12f
            })
        }
        statusBar.addView(statusPill, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        statusBar.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))

        // Top-right corner: Minimized Audio Player + Hamburger Menu (48dp touch targets)
        val miniArtImage = ImageView(context).apply {
            setImageResource(R.drawable.ic_music_note)
            setColorFilter(accentColor, PorterDuff.Mode.SRC_IN)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            val pad = 7.dp(context)
            setPadding(pad, pad, pad, pad)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val miniArtCard = FrameLayout(context).apply {
            background = SurfaceStyle.rounded(context, Color.argb(180, 22, 22, 34), Color.argb(90, 212, 175, 55), 1f, radiusDp = 10f)
            clipToOutline = true
            addView(
                miniArtImage,
                FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
            )
        }
        val miniStatusDot = View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(ContextCompat.getColor(context, R.color.cw_ink_muted))
                setStroke(1.5f.dpF(context).toInt(), Color.rgb(14, 16, 21))
            }
        }
        val miniAudioBtn = FrameLayout(context).apply {
            isClickable = true
            isFocusable = true
            contentDescription = "Open audio player"
            background = SurfaceStyle.circleRipple(context, pressed, Color.TRANSPARENT)
            setOnClickListener { onOpenMediaPlayer() }
            addView(miniArtCard, FrameLayout.LayoutParams(34.dp(context), 34.dp(context), Gravity.CENTER))
            addView(
                miniStatusDot,
                FrameLayout.LayoutParams(10.dp(context), 10.dp(context), Gravity.BOTTOM or Gravity.END).apply {
                    bottomMargin = 5.dp(context)
                    marginEnd = 5.dp(context)
                }
            )
        }
        val miniHandle = MiniMediaButtonHandle(miniAudioBtn, miniArtImage, miniStatusDot)
        miniHandle.update(context, accentColor, PhoneMediaRemoteController.getActiveTrackInfo(context))
        onMiniMediaBound?.invoke(miniHandle)

        val menuBtn = FrameLayout(context).apply {
            isClickable = true
            isFocusable = true
            contentDescription = "Open Aeternum menu"
            background = SurfaceStyle.circleRipple(context, pressed, Color.argb(90, 26, 26, 36))
            setOnClickListener { onOpenMenu() }
            addView(
                ImageView(context).apply {
                    setImageResource(R.drawable.ic_menu)
                    setColorFilter(accentColor, PorterDuff.Mode.SRC_IN)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                },
                FrameLayout.LayoutParams(22.dp(context), 22.dp(context), Gravity.CENTER)
            )
        }

        statusBar.addView(miniAudioBtn, LinearLayout.LayoutParams(48.dp(context), 48.dp(context)))
        statusBar.addView(menuBtn, LinearLayout.LayoutParams(48.dp(context), 48.dp(context)).apply {
            marginStart = 4.dp(context)
        })

        content.addView(statusBar)

        // Main Console Hero Card with Celestial Border
        val heroCard = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = SurfaceStyle.gradientCard(
                context = context,
                startColor = Color.argb(220, 17, 17, 26),
                endColor = Color.argb(240, 10, 10, 16),
                strokeColor = Color.argb(55, 212, 175, 55),
                radiusDp = 18f
            )
            val cardPadH = if (isPortrait) 14.dp(context) else 18.dp(context)
            setPadding(cardPadH, 14.dp(context), cardPadH, 14.dp(context))
        }

        val emblemTile = FrameLayout(context).apply {
            isClickable = true
            isFocusable = true
            contentDescription = context.getString(R.string.cd_customize_hero_icon)
            background = SurfaceStyle.ripple(
                context = context,
                fillColor = Color.rgb(22, 22, 34),
                rippleColor = pressed,
                strokeColor = accentColor,
                radiusDp = 16f
            )
            clipToOutline = true
            setOnClickListener { onCustomizeHeroIcon() }

            val img = ImageView(context).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            heroIconSpec.applyTo(img, padPx = if (isPortrait) 9.dp(context) else 10.dp(context), accentColor = accentColor)
            addView(img, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }
        val emblemSize = if (isPortrait) 52.dp(context) else 56.dp(context)
        heroCard.addView(emblemTile, LinearLayout.LayoutParams(emblemSize, emblemSize))

        val titleCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val titleStartPad = if (isPortrait) 12.dp(context) else 16.dp(context)
            setPadding(titleStartPad, 0, 6.dp(context), 0)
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
            AutoFitWordmarkTextView(context, maxSp = 22f, minSp = 10f).apply {
                text = lockup
                typeface = fonts.orbitronBold
                letterSpacing = 0.04f
                maxLines = 1
                includeFontPadding = true
                ellipsize = null
            },
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        titleCol.addView(TextView(context).apply {
            text = "Your Games. Your Worlds. Next-Gen Gaming."
            typeface = fonts.bodyRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (isPortrait) 11.5f else 12.5f)
            setTextColor(inkSecondary)
            maxLines = 1
            setPadding(0, 2.dp(context), 0, 0)
        })

        heroCard.addView(titleCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        content.addView(heroCard)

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

/**
 * Custom TextView that measures the rendered width of Orbitron display text (including
 * letterSpacing) and scales textSize smoothly down so the full wordmark never clips
 * in portrait, split-screen, or narrow foldable widths.
 */
internal class AutoFitWordmarkTextView(
    context: Context,
    private val maxSp: Float = 21f,
    private val minSp: Float = 9f
) : TextView(context) {

    init {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, maxSp)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val availWidth = MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight - (4f * resources.displayMetrics.density).toInt()
        if (availWidth > 0 && MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED) {
            fitToWidth(availWidth)
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w != oldw && w > 0) {
            val availWidth = w - paddingLeft - paddingRight - (4f * resources.displayMetrics.density).toInt()
            if (availWidth > 0) {
                fitToWidth(availWidth)
            }
        }
    }

    private fun fitToWidth(targetWidthPx: Int) {
        val raw = text?.toString().orEmpty()
        if (raw.isEmpty()) return
        val scaledDensity = resources.displayMetrics.scaledDensity
        val maxPx = maxSp * scaledDensity
        val minPx = minSp * scaledDensity

        var low = minPx
        var high = maxPx
        val testPaint = paint
        val savedSize = testPaint.textSize

        testPaint.textSize = high
        var best = if (testPaint.measureText(raw) <= targetWidthPx) {
            high
        } else {
            var candidate = minPx
            repeat(12) {
                val mid = (low + high) * 0.5f
                testPaint.textSize = mid
                if (testPaint.measureText(raw) <= targetWidthPx) {
                    candidate = mid
                    low = mid
                } else {
                    high = mid
                }
            }
            candidate
        }
        testPaint.textSize = savedSize
        if (kotlin.math.abs(textSize - best) > 0.5f) {
            setTextSize(TypedValue.COMPLEX_UNIT_PX, best)
        }
    }
}

