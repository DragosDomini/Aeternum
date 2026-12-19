package com.cyndyr.crossworlds.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.graphics.drawable.RippleDrawable

/**
 * Sharp industrial panel with 45-degree chamfered corners and hairline stroke.
 * Designed to evoke precision console hardware rather than glossy glass cards.
 */
internal class ChamferedDrawable(
    private val fillColor: Int,
    private val strokeColor: Int,
    private val strokeWidthPx: Float,
    private val cutTopRightPx: Float = 0f,
    private val cutBottomLeftPx: Float = 0f,
    private val cutTopLeftPx: Float = 0f,
    private val cutBottomRightPx: Float = 0f,
    private val leftAccentColor: Int = 0,
    private val leftAccentWidthPx: Float = 0f,
    private val dashedStroke: Boolean = false
) : Drawable() {

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = fillColor
    }

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = strokeColor
        strokeWidth = strokeWidthPx
        if (dashedStroke) {
            pathEffect = DashPathEffect(floatArrayOf(12f, 10f), 0f)
        }
    }

    private val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = leftAccentColor
    }

    private val panelPath = Path()
    private val rect = RectF()

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        val inset = strokeWidthPx * 0.5f
        rect.set(
            bounds.left + inset,
            bounds.top + inset,
            bounds.right - inset,
            bounds.bottom - inset
        )
        buildChamferPath(rect, panelPath)
    }

    private fun buildChamferPath(r: RectF, out: Path) {
        out.reset()
        val tl = cutTopLeftPx.coerceAtMost(r.height() * 0.4f)
        val tr = cutTopRightPx.coerceAtMost(r.height() * 0.4f)
        val br = cutBottomRightPx.coerceAtMost(r.height() * 0.4f)
        val bl = cutBottomLeftPx.coerceAtMost(r.height() * 0.4f)

        out.moveTo(r.left + tl, r.top)
        out.lineTo(r.right - tr, r.top)
        if (tr > 0f) out.lineTo(r.right, r.top + tr)
        out.lineTo(r.right, r.bottom - br)
        if (br > 0f) out.lineTo(r.right - br, r.bottom)
        out.lineTo(r.left + bl, r.bottom)
        if (bl > 0f) out.lineTo(r.left, r.bottom - bl)
        out.lineTo(r.left, r.top + tl)
        out.close()
    }

    override fun draw(canvas: Canvas) {
        canvas.drawPath(panelPath, fillPaint)
        if (leftAccentColor != 0 && leftAccentWidthPx > 0f) {
            canvas.save()
            canvas.clipPath(panelPath)
            canvas.drawRect(
                rect.left,
                rect.top,
                rect.left + leftAccentWidthPx,
                rect.bottom,
                accentPaint
            )
            canvas.restore()
        }
        if (strokeWidthPx > 0f && strokeColor != 0) {
            canvas.drawPath(panelPath, strokePaint)
        }
    }

    override fun setAlpha(alpha: Int) {
        fillPaint.alpha = alpha
        strokePaint.alpha = alpha
        accentPaint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        fillPaint.colorFilter = colorFilter
        strokePaint.colorFilter = colorFilter
        accentPaint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

    companion object {
        fun ripple(
            context: Context,
            fillColor: Int,
            strokeColor: Int,
            rippleColor: Int,
            cutPx: Float = 10f.dpF(context),
            leftAccentColor: Int = 0
        ): RippleDrawable {
            val content = ChamferedDrawable(
                fillColor = fillColor,
                strokeColor = strokeColor,
                strokeWidthPx = 1f.dpF(context),
                cutTopRightPx = cutPx,
                cutBottomLeftPx = cutPx * 0.65f,
                leftAccentColor = leftAccentColor,
                leftAccentWidthPx = if (leftAccentColor != 0) 2.5f.dpF(context) else 0f
            )
            val mask = ChamferedDrawable(
                fillColor = 0xFFFFFFFF.toInt(),
                strokeColor = 0,
                strokeWidthPx = 0f,
                cutTopRightPx = cutPx,
                cutBottomLeftPx = cutPx * 0.65f
            )
            return RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask)
        }
    }
}
