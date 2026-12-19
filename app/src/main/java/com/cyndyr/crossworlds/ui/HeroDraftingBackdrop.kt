package com.cyndyr.crossworlds.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.view.View
import androidx.core.content.ContextCompat
import com.cyndyr.crossworlds.R

/**
 * Subtle technical drafting dot-grid and faint precision orbital guide lines
 * rendered strictly behind the header hero lockup.
 */
internal class HeroDraftingBackdrop(context: Context) : View(context) {

    private val bgColor = ContextCompat.getColor(context, R.color.cw_bg)
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x1A9AA4B8
        style = Paint.Style.FILL
    }
    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x189D8AFF
        style = Paint.Style.STROKE
        strokeWidth = 1f.dpF(context)
    }
    private val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x143B445C
        style = Paint.Style.STROKE
        strokeWidth = 0.8f.dpF(context)
    }
    private val fadePaint = Paint()

    private val step = 20f.dpF(context)
    private val dotRadius = 0.9f.dpF(context)

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        fadePaint.shader = LinearGradient(
            0f,
            h * 0.48f,
            0f,
            h.toFloat(),
            0x000C0D12,
            bgColor,
            Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        // Fine drafting dot grid
        var y = step * 0.6f
        while (y < h) {
            var x = step * 0.6f
            while (x < w) {
                canvas.drawCircle(x, y, dotRadius, dotPaint)
                x += step
            }
            y += step
        }

        // Single restrained orbital drafting arc anchored off the top-right edge
        val cx = w * 0.92f
        val cy = h * 0.22f
        canvas.drawCircle(cx, cy, w * 0.44f, arcPaint)
        canvas.drawCircle(cx, cy, w * 0.62f, guidePaint)

        // Subtle vertical axis guide aligned with emblem center
        val axisX = 24f.dpF(context) + 38f.dpF(context)
        canvas.drawLine(axisX, 0f, axisX, h * 0.88f, guidePaint)

        // Smooth fade into obsidian canvas
        canvas.drawRect(0f, h * 0.48f, w, h, fadePaint)
    }
}
