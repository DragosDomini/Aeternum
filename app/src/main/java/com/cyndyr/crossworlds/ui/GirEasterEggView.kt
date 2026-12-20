package com.cyndyr.crossworlds.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View

/**
 * Playful mini dog-suit G.I.R. easter egg for the Settings footer.
 * Tapping bounces him and toggles between goofy green dog-suit mode and red Duty Mode.
 */
internal class GirEasterEggView(context: Context) : View(context) {

    var dutyMode: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    private val suitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(184, 224, 148)
        style = Paint.Style.FILL
    }
    private val suitShadePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(138, 194, 102)
        style = Paint.Style.FILL
    }
    private val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(18, 20, 22)
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val blackFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(18, 20, 22)
        style = Paint.Style.FILL
    }
    private val seamPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(18, 20, 22)
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val whitePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }
    private val redGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(95, 255, 48, 64)
        style = Paint.Style.FILL
    }
    private val redEyePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(255, 52, 68)
        style = Paint.Style.FILL
    }
    private val tonguePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(244, 128, 140)
        style = Paint.Style.FILL
    }
    private val zipperPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(218, 222, 228)
        style = Paint.Style.FILL
    }
    private val zipperShadePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(120, 126, 134)
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.SQUARE
    }

    private val headPath = Path()
    private val shadePath = Path()
    private val bodyPath = Path()
    private val tonguePath = Path()
    private val nosePath = Path()
    private val seamPath = Path()
    private val zipPath = Path()
    private val rect = RectF()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val s = minOf(w, h)
        val ox = (w - s) * 0.5f
        val oy = (h - s) * 0.5f
        canvas.save()
        canvas.translate(ox, oy)

        val stroke = (s * 0.036f).coerceAtLeast(1.4f)
        outlinePaint.strokeWidth = stroke
        seamPaint.strokeWidth = stroke * 0.85f
        seamPaint.pathEffect = DashPathEffect(floatArrayOf(s * 0.055f, s * 0.042f), 0f)
        zipperShadePaint.strokeWidth = (s * 0.018f).coerceAtLeast(1f)

        // Small black dog-suit back foot/ear hint on right lower body
        val bodyTop = s * 0.61f
        val bodyBot = s * 0.93f

        // Little tapered green body
        bodyPath.reset()
        bodyPath.moveTo(s * 0.49f, bodyTop)
        bodyPath.lineTo(s * 0.78f, s * 0.54f)
        bodyPath.lineTo(s * 0.76f, bodyBot)
        bodyPath.quadTo(s * 0.63f, s * 0.96f, s * 0.51f, s * 0.90f)
        bodyPath.lineTo(s * 0.52f, s * 0.68f)
        bodyPath.close()
        canvas.drawPath(bodyPath, suitPaint)
        canvas.drawPath(bodyPath, outlinePaint)

        // Dark green/black little arm/patch on the right side of the torso
        rect.set(s * 0.69f, s * 0.68f, s * 0.78f, s * 0.87f)
        canvas.drawRoundRect(rect, s * 0.045f, s * 0.045f, blackFillPaint)

        // Silver zipper opening down the front of the dog suit
        zipPath.reset()
        zipPath.moveTo(s * 0.60f, s * 0.69f)
        zipPath.lineTo(s * 0.69f, s * 0.67f)
        zipPath.lineTo(s * 0.63f, s * 0.88f)
        zipPath.lineTo(s * 0.54f, s * 0.86f)
        zipPath.close()
        canvas.drawPath(zipPath, zipperPaint)
        canvas.drawPath(zipPath, outlinePaint)

        // Zipper teeth
        for (i in 0..4) {
            val t = 0.16f + i * 0.16f
            val lx = s * (0.60f - 0.05f * t)
            val ly = s * (0.71f + 0.14f * t)
            val rx = s * (0.66f - 0.05f * t)
            val ry = s * (0.70f + 0.15f * t)
            canvas.drawLine(lx, ly, rx, ry, zipperShadePaint)
        }

        // Little zipper pull tab angled near top of zipper
        rect.set(s * 0.54f, s * 0.63f, s * 0.63f, s * 0.71f)
        canvas.save()
        canvas.rotate(24f, s * 0.585f, s * 0.67f)
        canvas.drawRoundRect(rect, s * 0.02f, s * 0.02f, zipperPaint)
        canvas.drawRoundRect(rect, s * 0.02f, s * 0.02f, outlinePaint)
        canvas.restore()

        // Cute pink tongue sticking out from under the muzzle (normal mode)
        if (!dutyMode) {
            tonguePath.reset()
            tonguePath.moveTo(s * 0.34f, s * 0.64f)
            tonguePath.lineTo(s * 0.43f, s * 0.64f)
            tonguePath.lineTo(s * 0.415f, s * 0.77f)
            tonguePath.lineTo(s * 0.33f, s * 0.76f)
            tonguePath.close()
            canvas.drawPath(tonguePath, tonguePaint)
            canvas.drawPath(tonguePath, outlinePaint)
            canvas.drawLine(s * 0.382f, s * 0.645f, s * 0.376f, s * 0.71f, outlinePaint)
        }

        // Boxy green dog-suit head (wider at top, slightly tilted perspective)
        headPath.reset()
        headPath.moveTo(s * 0.31f, s * 0.14f)
        headPath.quadTo(s * 0.56f, s * 0.09f, s * 0.79f, s * 0.12f)
        headPath.quadTo(s * 0.87f, s * 0.35f, s * 0.78f, s * 0.60f)
        headPath.quadTo(s * 0.50f, s * 0.69f, s * 0.21f, s * 0.62f)
        headPath.quadTo(s * 0.15f, s * 0.39f, s * 0.31f, s * 0.14f)
        headPath.close()
        canvas.drawPath(headPath, suitPaint)

        // Darker green side shading strip on right edge of head
        shadePath.reset()
        shadePath.moveTo(s * 0.66f, s * 0.115f)
        shadePath.quadTo(s * 0.74f, s * 0.11f, s * 0.79f, s * 0.12f)
        shadePath.quadTo(s * 0.87f, s * 0.35f, s * 0.78f, s * 0.60f)
        shadePath.lineTo(s * 0.68f, s * 0.62f)
        shadePath.quadTo(s * 0.76f, s * 0.37f, s * 0.66f, s * 0.115f)
        shadePath.close()
        canvas.drawPath(shadePath, suitShadePaint)

        // Crisp head outline
        canvas.drawPath(headPath, outlinePaint)

        // Dashed vertical stitch seam down the center of the forehead
        seamPath.reset()
        seamPath.moveTo(s * 0.485f, s * 0.11f)
        seamPath.quadTo(s * 0.42f, s * 0.33f, s * 0.385f, s * 0.54f)
        canvas.drawPath(seamPath, seamPaint)

        // Cute small black triangular nose + vertical lip line
        nosePath.reset()
        nosePath.moveTo(s * 0.335f, s * 0.545f)
        nosePath.lineTo(s * 0.425f, s * 0.54f)
        nosePath.lineTo(s * 0.38f, s * 0.582f)
        nosePath.close()
        canvas.drawPath(nosePath, blackFillPaint)
        canvas.drawLine(s * 0.38f, s * 0.578f, s * 0.38f, s * 0.635f, outlinePaint)

        // Oversized bulging round eyes
        val leftCx = s * 0.18f
        val leftCy = s * 0.43f
        val leftR = s * 0.155f
        val rightCx = s * 0.585f
        val rightCy = s * 0.435f
        val rightR = s * 0.18f

        if (dutyMode) {
            canvas.drawCircle(leftCx, leftCy, leftR * 1.15f, redGlowPaint)
            canvas.drawCircle(rightCx, rightCy, rightR * 1.15f, redGlowPaint)
            canvas.drawCircle(leftCx, leftCy, leftR, redEyePaint)
            canvas.drawCircle(rightCx, rightCy, rightR, redEyePaint)
            canvas.drawCircle(leftCx, leftCy, leftR, outlinePaint)
            canvas.drawCircle(rightCx, rightCy, rightR, outlinePaint)
            // Tiny glowing white pinpoints in Duty Mode
            canvas.drawCircle(leftCx + s * 0.01f, leftCy + s * 0.01f, s * 0.022f, whitePaint)
            canvas.drawCircle(rightCx - s * 0.01f, rightCy + s * 0.01f, s * 0.024f, whitePaint)
        } else {
            canvas.drawCircle(leftCx, leftCy, leftR, whitePaint)
            canvas.drawCircle(rightCx, rightCy, rightR, whitePaint)
            canvas.drawCircle(leftCx, leftCy, leftR, outlinePaint)
            canvas.drawCircle(rightCx, rightCy, rightR, outlinePaint)
            // Iconic tiny goofy dot pupils
            canvas.drawCircle(leftCx + s * 0.01f, leftCy + s * 0.01f, s * 0.016f, blackFillPaint)
            canvas.drawCircle(rightCx + s * 0.02f, rightCy + s * 0.02f, s * 0.018f, blackFillPaint)
        }

        canvas.restore()
    }
}
