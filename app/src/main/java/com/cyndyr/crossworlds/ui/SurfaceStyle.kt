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

    fun decodeSampledBitmap(path: String, maxDimPx: Int = 960): android.graphics.Bitmap? {
        return try {
            val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sampleSize = 1
            while (maxOf(bounds.outWidth / sampleSize, bounds.outHeight / sampleSize) > maxDimPx * 2) {
                sampleSize *= 2
            }
            val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = sampleSize }
            android.graphics.BitmapFactory.decodeFile(path, opts)
        } catch (_: Exception) {
            null
        } catch (_: OutOfMemoryError) {
            null
        }
    }
}

/**
 * ImageView used exclusively as a full-bleed backdrop inside a FrameLayout.
 * Returns (0, 0) unless measured with EXACTLY specs so large cover/hero bitmaps
 * never inflate a WRAP_CONTENT card or detail header to the photo's raw height.
 */
internal class BackdropImageView(context: Context) : android.widget.ImageView(context) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.EXACTLY) {
            MeasureSpec.getSize(widthMeasureSpec)
        } else {
            0
        }
        val h = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY) {
            MeasureSpec.getSize(heightMeasureSpec)
        } else {
            0
        }
        setMeasuredDimension(w, h)
    }
}
