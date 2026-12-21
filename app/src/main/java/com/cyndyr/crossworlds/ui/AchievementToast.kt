package com.cyndyr.crossworlds.ui

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/**
 * Displays a styled, non-blocking achievement unlock banner overlay when an Activity
 * window is available (with standard Toast fallback if disabled or unavailable).
 */
internal object AchievementToast {

    private val mainHandler = Handler(Looper.getMainLooper())

    fun show(
        context: Context,
        title: String,
        subtitle: String,
        accentColor: Int,
        durationMs: Long = 3200L
    ) {
        val showBlock = {
            val activity = context as? Activity
            val decor = activity?.takeIf { !it.isFinishing && !it.isDestroyed }?.window?.decorView as? ViewGroup
            if (decor == null) {
                Toast.makeText(context, "🏆 $title — $subtitle", Toast.LENGTH_SHORT).show()
            } else {
                val density = context.resources.displayMetrics.density
                fun dp(v: Int) = (v * density).toInt()

                val banner = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    elevation = 12f * density
                    setPadding(dp(14), dp(10), dp(16), dp(10))
                    background = GradientDrawable().apply {
                        cornerRadius = dp(14).toFloat()
                        setColor(Color.argb(242, 20, 24, 34))
                        setStroke(dp(2), accentColor)
                    }
                    alpha = 0f
                    translationY = -dp(24).toFloat()
                }

                banner.addView(TextView(context).apply {
                    text = "★"
                    setTextColor(accentColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                    typeface = Typeface.DEFAULT_BOLD
                    setPadding(0, 0, dp(10), 0)
                })

                val textCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                textCol.addView(TextView(context).apply {
                    text = title
                    setTextColor(Color.WHITE)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                    typeface = Typeface.DEFAULT_BOLD
                    maxLines = 1
                })
                if (subtitle.isNotBlank()) {
                    textCol.addView(TextView(context).apply {
                        text = subtitle
                        setTextColor(Color.rgb(186, 194, 212))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        maxLines = 2
                    })
                }
                banner.addView(textCol)

                val lp = android.widget.FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP or Gravity.CENTER_HORIZONTAL
                ).apply {
                    topMargin = dp(40)
                    leftMargin = dp(16)
                    rightMargin = dp(16)
                }
                decor.addView(banner, lp)

                banner.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(220L)
                    .withEndAction {
                        mainHandler.postDelayed({
                            if (activity.isFinishing || activity.isDestroyed) {
                                if (banner.parent === decor) decor.removeView(banner)
                                return@postDelayed
                            }
                            banner.animate()
                                .alpha(0f)
                                .translationY(-dp(20).toFloat())
                                .setDuration(200L)
                                .withEndAction {
                                    if (banner.parent === decor) decor.removeView(banner)
                                }
                                .start()
                        }, durationMs)
                    }
                    .start()
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) showBlock() else mainHandler.post(showBlock)
    }
}
