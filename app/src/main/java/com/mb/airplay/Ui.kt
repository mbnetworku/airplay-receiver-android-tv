package com.mb.airplay

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View

/** Looks shared by all screens, matching the Apple TV launcher. */
object Ui {
    fun dp(c: Context, v: Int) = (v * c.resources.displayMetrics.density).toInt()

    /** Frosted-glass panel: a soft diagonal white gradient with a thin bright edge. */
    fun glass(c: Context, radiusDp: Int, alpha: Int = 0x26): GradientDrawable =
        GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(((alpha + 0x1C) shl 24) or 0xFFFFFF, (alpha shl 24) or 0xFFFFFF)).apply {
            cornerRadius = dp(c, radiusDp).toFloat()
            setStroke(dp(c, 1), 0x40FFFFFF)
        }

    /** Dark background with a soft blue glow, like the launcher at night. */
    fun nightBackground(): GradientDrawable =
        GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xFF1B2334.toInt(), 0xFF080B12.toInt(), 0xFF020305.toInt()))

    /** Pale tvOS-style background used by Settings. */
    fun pastelBackground(): GradientDrawable =
        GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xFFDCE8F8.toInt(), 0xFFEEF4FC.toInt()))

    fun roundRect(c: Context, radiusDp: Int, color: Int) = GradientDrawable().apply { cornerRadius = dp(c, radiusDp).toFloat(); setColor(color) }

    fun fade(v: View, show: Boolean) { v.animate().alpha(if (show) 1f else 0f).setDuration(250).start() }
}
