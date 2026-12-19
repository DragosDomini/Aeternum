package com.cyndyr.crossworlds.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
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

/**
 * Tappable framed emblem tile with drafting corner brackets and a subtle edit badge.
 */
internal class FramedEmblemView(
    context: Context,
    iconSpec: IconSpec,
    onClick: () -> Unit
) : FrameLayout(context) {

    private val bracketColor = IconCatalog.parseColorSafe(iconSpec.tintHex)
    private val bracketPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = bracketColor
        strokeWidth = 1.6f.dpF(context)
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.SQUARE
    }
    private val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.cw_border)
        strokeWidth = 1f.dpF(context)
        style = Paint.Style.STROKE
    }

    init {
        setWillNotDraw(false)
        isClickable = true
        isFocusable = true
        contentDescription = context.getString(R.string.cd_customize_hero_icon)
        foreground = ChamferedDrawable.ripple(
            context = context,
            fillColor = 0,
            strokeColor = 0,
            rippleColor = 0x33FFFFFF,
            cutPx = 0f
        )
        setBackgroundColor(ContextCompat.getColor(context, R.color.cw_bg))
        setOnClickListener { onClick() }

        val image = ImageView(context).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        iconSpec.applyTo(image, padPx = 12.dp(context))
        val pad = 6.dp(context)
        addView(
            image,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT).apply {
                setMargins(pad, pad, pad, pad)
            }
        )

        // Subtle corner edit indicator badge
        val badge = FrameLayout(context).apply {
            background = ChamferedDrawable(
                fillColor = ContextCompat.getColor(context, R.color.cw_surface_raised),
                strokeColor = bracketColor,
                strokeWidthPx = 1f.dpF(context),
                cutTopLeftPx = 4f.dpF(context)
            )
            addView(
                ImageView(context).apply {
                    setImageResource(R.drawable.ic_edit_corner)
                    setColorFilter(bracketColor, PorterDuff.Mode.SRC_IN)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                },
                LayoutParams(10.dp(context), 10.dp(context), Gravity.CENTER)
            )
        }
        addView(
            badge,
            LayoutParams(18.dp(context), 18.dp(context), Gravity.BOTTOM or Gravity.END).apply {
                rightMargin = 2.dp(context)
                bottomMargin = 2.dp(context)
            }
        )
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        val inset = 0.8f.dpF(context)
        val r = width - inset
        val b = height - inset
        val tick = 10f.dpF(context)

        canvas.drawRect(inset, inset, r, b, framePaint)

        canvas.drawLine(inset, inset, inset + tick, inset, bracketPaint)
        canvas.drawLine(inset, inset, inset, inset + tick, bracketPaint)

        canvas.drawLine(r - tick, inset, r, inset, bracketPaint)
        canvas.drawLine(r, inset, r, inset + tick, bracketPaint)

        canvas.drawLine(inset, b - tick, inset, b, bracketPaint)
        canvas.drawLine(inset, b, inset + tick, b, bracketPaint)

        canvas.drawLine(r - tick, b, r, b, bracketPaint)
        canvas.drawLine(r, b - tick, r, b, bracketPaint)
    }
}

/**
 * Hero logo lockup pairing the customizable framed emblem with a crisp
 * Orbitron wordmark, monospaced kicker, and precision spec strip.
 */
internal object CrossworldsHeroBuilder {

    fun build(
        context: Context,
        fonts: CwFonts,
        heroIconSpec: IconSpec,
        onCustomizeHeroIcon: () -> Unit
    ): View {
        val ink = ContextCompat.getColor(context, R.color.cw_ink)
        val inkSecondary = ContextCompat.getColor(context, R.color.cw_ink_secondary)
        val inkMuted = ContextCompat.getColor(context, R.color.cw_ink_muted)
        val accent = ContextCompat.getColor(context, R.color.cw_accent)
        val accentDim = ContextCompat.getColor(context, R.color.cw_accent_dim)
        val border = ContextCompat.getColor(context, R.color.cw_border)
        val surface = ContextCompat.getColor(context, R.color.cw_surface)

        val wrapper = FrameLayout(context)

        wrapper.addView(
            HeroDraftingBackdrop(context),
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20.dp(context), 20.dp(context), 20.dp(context), 18.dp(context))
        }

        // Top micro telemetry bar
        val topRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val unitTag = TextView(context).apply {
            text = context.getString(R.string.logo_kicker)
            typeface = fonts.monoMedium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
            setTextColor(accent)
            letterSpacing = 0.12f
        }
        topRow.addView(
            unitTag,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )

        val versionPill = TextView(context).apply {
            text = "v0.1.0"
            typeface = fonts.monoBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
            setTextColor(ink)
            letterSpacing = 0.08f
            setPadding(8.dp(context), 3.dp(context), 8.dp(context), 3.dp(context))
            background = ChamferedDrawable(
                fillColor = accentDim,
                strokeColor = accent,
                strokeWidthPx = 1f.dpF(context),
                cutTopRightPx = 5f.dpF(context)
            )
        }
        topRow.addView(versionPill)
        content.addView(topRow)

        // Emblem + Orbitron lockup
        val lockupRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 22.dp(context), 0, 10.dp(context))
        }

        val emblemSize = 72.dp(context)
        lockupRow.addView(
            FramedEmblemView(context, heroIconSpec, onCustomizeHeroIcon),
            LinearLayout.LayoutParams(emblemSize, emblemSize)
        )

        val wordmarkCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16.dp(context), 0, 0, 0)
        }

        val primary = context.getString(R.string.logo_word_primary)
        val secondary = context.getString(R.string.logo_word_secondary)
        val wordText = SpannableStringBuilder().apply {
            append(primary)
            setSpan(ForegroundColorSpan(ink), 0, primary.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            append("\n")
            val start = length
            append(secondary)
            setSpan(
                ForegroundColorSpan(IconCatalog.parseColorSafe(heroIconSpec.tintHex)),
                start,
                length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }

        val wordmark = TextView(context).apply {
            text = wordText
            typeface = fonts.orbitronBlack
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 25f)
            letterSpacing = 0.09f
            setLineSpacing(2f.dpF(context), 0.96f)
            includeFontPadding = false
        }
        wordmarkCol.addView(wordmark)

        val barRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 8.dp(context), 0, 0)
        }
        barRow.addView(
            View(context).apply { setBackgroundColor(IconCatalog.parseColorSafe(heroIconSpec.tintHex)) },
            LinearLayout.LayoutParams(28.dp(context), 2.dp(context))
        )
        barRow.addView(
            View(context).apply { setBackgroundColor(border) },
            LinearLayout.LayoutParams(0, 1.dp(context), 1f).apply {
                gravity = Gravity.CENTER_VERTICAL
                marginStart = 4.dp(context)
            }
        )
        wordmarkCol.addView(barRow)

        lockupRow.addView(
            wordmarkCol,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        content.addView(lockupRow)

        // Subtle hint row under lockup
        content.addView(TextView(context).apply {
            text = context.getString(R.string.icon_editor_hint_tap)
            typeface = fonts.monoRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f)
            setTextColor(inkMuted)
            letterSpacing = 0.14f
            setPadding(0, 0, 0, 8.dp(context))
        })

        // Tagline in crisp mono
        content.addView(TextView(context).apply {
            text = context.getString(R.string.logo_tagline)
            typeface = fonts.monoRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            setTextColor(inkSecondary)
            letterSpacing = 0.12f
        })

        // Clean 3-cell hardware spec strip
        val specStrip = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            background = ChamferedDrawable(
                fillColor = surface,
                strokeColor = border,
                strokeWidthPx = 1f.dpF(context),
                cutTopRightPx = 8f.dpF(context),
                cutBottomLeftPx = 8f.dpF(context)
            )
            setPadding(0, 10.dp(context), 0, 10.dp(context))
        }

        val specs = listOf(
            R.string.spec_engine_label to R.string.spec_engine,
            R.string.spec_target_label to R.string.spec_target,
            R.string.spec_access_label to R.string.spec_access
        )
        specs.forEachIndexed { idx, (labelRes, valueRes) ->
            val cell = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(12.dp(context), 0, 10.dp(context), 0)
            }
            cell.addView(TextView(context).apply {
                text = context.getString(labelRes)
                typeface = fonts.monoRegular
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f)
                setTextColor(inkMuted)
                letterSpacing = 0.14f
            })
            cell.addView(TextView(context).apply {
                text = context.getString(valueRes)
                typeface = fonts.orbitronSemi
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                setTextColor(ink)
                letterSpacing = 0.05f
                setPadding(0, 2.dp(context), 0, 0)
            })
            specStrip.addView(
                cell,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            )
            if (idx < specs.lastIndex) {
                specStrip.addView(
                    View(context).apply { setBackgroundColor(border) },
                    LinearLayout.LayoutParams(1.dp(context), 24.dp(context)).apply {
                        gravity = Gravity.CENTER_VERTICAL
                    }
                )
            }
        }

        content.addView(
            specStrip,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = 18.dp(context)
            }
        )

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
