package com.cyndyr.crossworlds.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable

/**
 * Clean, understated rounded surface helper matching real handheld game launchers.
 */
internal object SurfaceStyle {

    fun rounded(
        context: Context,
        fillColor: Int,
        strokeColor: Int = Color.TRANSPARENT,
        strokeWidthDp: Float = 1f,
        radiusDp: Float = 12f
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = radiusDp.dpF(context)
        setColor(fillColor)
        if (strokeColor != Color.TRANSPARENT && strokeWidthDp > 0f) {
            setStroke(strokeWidthDp.dpF(context).toInt().coerceAtLeast(1), strokeColor)
        }
    }

    fun ripple(
        context: Context,
        fillColor: Int,
        rippleColor: Int,
        strokeColor: Int = Color.TRANSPARENT,
        radiusDp: Float = 12f
    ): RippleDrawable {
        val content = rounded(context, fillColor, strokeColor, 1f, radiusDp)
        val mask = rounded(context, Color.WHITE, Color.TRANSPARENT, 0f, radiusDp)
        return RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask)
    }

    fun circleRipple(
        context: Context,
        rippleColor: Int,
        fillColor: Int = Color.TRANSPARENT
    ): RippleDrawable {
        val content = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(fillColor)
        }
        val mask = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.WHITE)
        }
        return RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask)
    }

    fun gradientCard(
        context: Context,
        startColor: Int,
        endColor: Int,
        strokeColor: Int = Color.TRANSPARENT,
        strokeWidthDp: Float = 1f,
        radiusDp: Float = 14f,
        orientation: GradientDrawable.Orientation = GradientDrawable.Orientation.TOP_BOTTOM
    ): GradientDrawable = GradientDrawable(orientation, intArrayOf(startColor, endColor)).apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = radiusDp.dpF(context)
        if (strokeColor != Color.TRANSPARENT && strokeWidthDp > 0f) {
            setStroke(strokeWidthDp.dpF(context).toInt().coerceAtLeast(1), strokeColor)
        }
    }

    fun luminousRipple(
        context: Context,
        startColor: Int,
        endColor: Int,
        rippleColor: Int,
        strokeColor: Int,
        radiusDp: Float = 14f
    ): RippleDrawable {
        val content = gradientCard(context, startColor, endColor, strokeColor, 1f, radiusDp)
        val mask = rounded(context, Color.WHITE, Color.TRANSPARENT, 0f, radiusDp)
        return RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask)
    }

    fun pill(
        context: Context,
        fillColor: Int,
        strokeColor: Int = Color.TRANSPARENT
    ): GradientDrawable = rounded(context, fillColor, strokeColor, 1f, radiusDp = 99f)
}
