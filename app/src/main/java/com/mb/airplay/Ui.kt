package com.mb.airplay

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View

/** Looks shared by all screens, matching the Apple TV launcher. */
object Ui {
    fun dp(c: Context, v: Int) = (v * c.resources.displayMetrics.density).toInt()

    /** Frosted glass follows the launcher palette while preserving a visible edge on either surface. */
    fun glass(c: Context, radiusDp: Int, alpha: Int = 0x26): GradientDrawable =
        GradientDrawable(GradientDrawable.Orientation.TL_BR, if (Prefs.dark(c)) {
            intArrayOf(((alpha + 0x1C).coerceAtMost(0xFF) shl 24) or 0xFFFFFF, (alpha shl 24) or 0xFFFFFF)
        } else {
            intArrayOf(0xBFEFF4FA.toInt(), 0xA9D9E4F1.toInt())
        }).apply {
            cornerRadius = dp(c, radiusDp).toFloat()
            setStroke(dp(c, 1), if (Prefs.dark(c)) 0x40FFFFFF else 0x667185A0)
        }

    /** Dark background with a soft blue glow, like the launcher at night. */
    fun nightBackground(): GradientDrawable =
        GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xFF1B2334.toInt(), 0xFF080B12.toInt(), 0xFF020305.toInt()))

    /** Pale tvOS-style background used by Settings. */
    fun pastelBackground(): GradientDrawable =
        GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xFFDCE8F8.toInt(), 0xFFEEF4FC.toInt()))

    /** Choose the AirPlay home and settings backdrop from the launcher's shared Light/Dark preference. */
    fun themeBackground(c: Context): GradientDrawable = if (Prefs.dark(c)) nightBackground() else pastelBackground()

    /** Build the AirPlay dashboard card with a matching light or dark neutral glass surface. */
    fun dashboardPanel(c: Context): GradientDrawable = GradientDrawable(
        GradientDrawable.Orientation.TL_BR,
        if (Prefs.dark(c)) intArrayOf(0xE6232D40.toInt(), 0xE6111723.toInt())
        else intArrayOf(0xE8F9FBFE.toInt(), 0xE2E4ECF5.toInt())
    ).apply {
        cornerRadius = dp(c, 28).toFloat()
        setStroke(dp(c, 1), if (Prefs.dark(c)) 0x44FFFFFF else 0x557B8EA8)
    }

    fun roundRect(c: Context, radiusDp: Int, color: Int) = GradientDrawable().apply { cornerRadius = dp(c, radiusDp).toFloat(); setColor(color) }

    fun fade(v: View, show: Boolean) { v.animate().alpha(if (show) 1f else 0f).setDuration(250).start() }
}
