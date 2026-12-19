package com.cyndyr.crossworlds.ui

import android.content.Context
import android.graphics.Typeface
import android.os.Build
import com.cyndyr.crossworlds.R

internal fun Int.dp(context: Context): Int =
    (this * context.resources.displayMetrics.density).toInt()

internal fun Float.dpF(context: Context): Float =
    this * context.resources.displayMetrics.density

internal class CwFonts(context: Context) {
    private val orbitronBase: Typeface = context.resources.getFont(R.font.orbitron)
    private val spaceBase: Typeface = context.resources.getFont(R.font.space_grotesk)
    private val monoBase: Typeface = context.resources.getFont(R.font.jetbrains_mono)

    val orbitronBlack: Typeface = weighted(orbitronBase, 800, bold = true)
    val orbitronBold: Typeface = weighted(orbitronBase, 700, bold = true)
    val orbitronSemi: Typeface = weighted(orbitronBase, 600, bold = true)
    val orbitronRegular: Typeface = weighted(orbitronBase, 500, bold = false)

    val bodyRegular: Typeface = weighted(spaceBase, 400, bold = false)
    val bodyMedium: Typeface = weighted(spaceBase, 500, bold = false)
    val bodyBold: Typeface = weighted(spaceBase, 600, bold = true)

    val monoRegular: Typeface = weighted(monoBase, 400, bold = false)
    val monoMedium: Typeface = weighted(monoBase, 500, bold = false)
    val monoBold: Typeface = weighted(monoBase, 700, bold = true)

    private fun weighted(base: Typeface, weight: Int, bold: Boolean): Typeface {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            Typeface.create(base, weight, false)
        } else {
            Typeface.create(base, if (bold) Typeface.BOLD else Typeface.NORMAL)
        }
    }
}
