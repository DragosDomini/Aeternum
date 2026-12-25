package com.cyndyr.crossworlds.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.view.View
import kotlin.math.sin
import kotlin.random.Random

/**
 * Procedural panoramic cosmic window backdrop for the Aeternum Portal command lounge.
 * Renders layered obsidian/charcoal depth, subtle starfield, horizon luminescence,
 * brushed-silver architectural window mullions, and restrained celestial-gold rim light.
 * Zero bundled bitmap overhead and crisp at any phone, foldable, or tablet aspect ratio.
 */
internal class PortalCosmicBackdropView(
    context: Context,
    private val backgroundEffectsEnabled: Boolean,
    private val animLevel: PortalAnimationLevel
) : View(context) {

    private data class Star(
        val nx: Float,
        val ny: Float,
        val radiusPx: Float,
        val baseAlpha: Int,
        val phase: Float,
        val warm: Boolean
    )

    private val stars: List<Star> = run {
        val rng = Random(4099L)
        val density = resources.displayMetrics.density
        List(72) {
            val isBright = rng.nextFloat() > 0.84f
            Star(
                nx = rng.nextFloat(),
                ny = rng.nextFloat() * 0.72f,
                radiusPx = (if (isBright) 1.35f + rng.nextFloat() * 0.9f else 0.55f + rng.nextFloat() * 0.7f) * density,
                baseAlpha = if (isBright) rng.nextInt(95, 165) else rng.nextInt(32, 85),
                phase = rng.nextFloat() * (Math.PI.toFloat() * 2f),
                warm = rng.nextFloat() > 0.72f
            )
        }
    }

    private val basePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val horizonGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val topArcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val mullionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val mullionHighlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val starPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val vignettePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val archPath = Path()

    private var cachedW = 0
    private var cachedH = 0
    private var animTimeSec = 0f

    fun setAuraPhase(phase: Float) {
        if (!backgroundEffectsEnabled || animLevel != PortalAnimationLevel.FULL) return
        animTimeSec = phase
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        cachedW = w
        cachedH = h

        // Layered obsidian-to-deep-charcoal sky gradient
        basePaint.shader = LinearGradient(
            0f, 0f, 0f, h.toFloat(),
            intArrayOf(
                Color.rgb(5, 6, 9),
                Color.rgb(10, 13, 20),
                Color.rgb(16, 20, 29),
                Color.rgb(8, 10, 15)
            ),
            floatArrayOf(0f, 0.38f, 0.68f, 1f),
            Shader.TileMode.CLAMP
        )

        // Subtle panoramic horizon celestial-gold + silver-slate radiance
        horizonGlowPaint.shader = RadialGradient(
            w * 0.5f,
            h * 0.58f,
            w * 0.56f,
            intArrayOf(
                Color.argb(42, 230, 184, 77),
                Color.argb(26, 132, 148, 178),
                Color.argb(10, 28, 36, 52),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.32f, 0.64f, 1f),
            Shader.TileMode.CLAMP
        )

        // Edge vignette for deep command-lounge framing
        vignettePaint.shader = RadialGradient(
            w * 0.5f,
            h * 0.48f,
            maxOf(w, h) * 0.72f,
            intArrayOf(
                Color.TRANSPARENT,
                Color.argb(58, 4, 5, 8),
                Color.argb(165, 3, 4, 7)
            ),
            floatArrayOf(0.45f, 0.78f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        if (!backgroundEffectsEnabled) {
            canvas.drawColor(PortalPalette.bgDeep)
            return
        }

        val density = resources.displayMetrics.density

        // 1. Obsidian-charcoal sky gradient
        canvas.drawRect(0f, 0f, w, h, basePaint)

        // 2. Deterministic starfield visible through the panoramic viewport
        val animateTwinkle = animLevel == PortalAnimationLevel.FULL
        stars.forEach { star ->
            val twinkle = if (animateTwinkle) {
                0.72f + 0.28f * sin(animTimeSec * 6.283185f + star.phase)
            } else {
                1f
            }
            val a = (star.baseAlpha * twinkle).toInt().coerceIn(0, 255)
            starPaint.color = if (star.warm) {
                Color.argb(a, 245, 219, 152)
            } else {
                Color.argb(a, 206, 216, 234)
            }
            canvas.drawCircle(star.nx * w, star.ny * h, star.radiusPx, starPaint)
        }

        // 3. Soft horizon glow centered behind the main stage
        val glowAlphaScale = if (animateTwinkle) 0.78f + 0.22f * sin(animTimeSec * 6.283185f) else 0.9f
        horizonGlowPaint.alpha = (255 * glowAlphaScale).toInt().coerceIn(0, 255)
        canvas.drawRect(0f, 0f, w, h, horizonGlowPaint)

        // 4. Subtle planetary / celestial horizon arc
        val horizonY = h * 0.62f
        val arcHeight = h * 0.16f
        archPath.reset()
        archPath.moveTo(w * -0.06f, horizonY + arcHeight)
        archPath.quadTo(w * 0.5f, horizonY - arcHeight * 0.85f, w * 1.06f, horizonY + arcHeight)

        topArcPaint.strokeWidth = 1.4f * density
        topArcPaint.color = Color.argb(66, 230, 184, 77)
        canvas.drawPath(archPath, topArcPaint)

        topArcPaint.strokeWidth = 5f * density
        topArcPaint.color = Color.argb(18, 230, 184, 77)
        canvas.drawPath(archPath, topArcPaint)

        // 5. Symmetrical panoramic cosmic window mullions (architectural silver framing)
        val wide = (w / density) >= 640f
        mullionPaint.strokeWidth = 1.25f * density
        mullionPaint.color = Color.argb(46, 168, 179, 199)
        mullionHighlightPaint.strokeWidth = 1f * density
        mullionHighlightPaint.color = Color.argb(26, 230, 184, 77)

        if (wide) {
            // Left and right angled observatory ribs converging subtly near top center
            val leftTopX = w * 0.22f
            val rightTopX = w * 0.78f
            val leftBotX = w * 0.16f
            val rightBotX = w * 0.84f

            canvas.drawLine(leftTopX, 0f, leftBotX, h, mullionPaint)
            canvas.drawLine(rightTopX, 0f, rightBotX, h, mullionPaint)

            // Subtle celestial-gold upper bevel lines along central viewport
            canvas.drawLine(leftTopX + 2f * density, 0f, leftBotX + 2f * density, h * 0.45f, mullionHighlightPaint)
            canvas.drawLine(rightTopX - 2f * density, 0f, rightBotX - 2f * density, h * 0.45f, mullionHighlightPaint)

            // Upper panoramic header transom curve
            archPath.reset()
            archPath.moveTo(0f, h * 0.12f)
            archPath.quadTo(w * 0.5f, h * 0.02f, w, h * 0.12f)
            canvas.drawPath(archPath, mullionPaint)

            // Lower viewport deck sill line
            val deckY = h * 0.88f
            canvas.drawLine(w * 0.16f, deckY, w * 0.84f, deckY, mullionPaint)
        } else {
            // Compact portrait cosmic archway framing the central hero showcase
            archPath.reset()
            archPath.moveTo(0f, h * 0.10f)
            archPath.quadTo(w * 0.5f, h * 0.015f, w, h * 0.10f)
            canvas.drawPath(archPath, mullionPaint)

            canvas.drawLine(w * 0.08f, 0f, w * 0.05f, h, mullionPaint)
            canvas.drawLine(w * 0.92f, 0f, w * 0.95f, h, mullionPaint)
        }

        // 6. Edge vignette for theatrical lounge depth
        canvas.drawRect(0f, 0f, w, h, vignettePaint)
    }
}
