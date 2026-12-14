package com.mb.airplay

import android.content.Context

/** The options the user can change in Settings (kept on the box). */
object Prefs {
    private fun sp(c: Context) = c.getSharedPreferences("airplay", Context.MODE_PRIVATE)

    // The name iPhones and Macs show in their AirPlay list.
    fun name(c: Context): String = sp(c).getString("name", "AirPlay TV")?.takeIf { it.isNotBlank() } ?: "AirPlay TV"
    fun setName(c: Context, v: String) { sp(c).edit().putString("name", v.trim()).putBoolean("dirty", true).apply() }

    // Empty = no password.
    fun password(c: Context): String = sp(c).getString("password", "") ?: ""
    fun setPassword(c: Context, v: String) { sp(c).edit().putString("password", v).putBoolean("dirty", true).apply() }

    // Settings look: false = light (pale blue, like the launcher), true = dark.
    fun dark(c: Context): Boolean = sp(c).getBoolean("dark", false)
    fun setDark(c: Context, v: Boolean) { sp(c).edit().putBoolean("dark", v).apply() }

    // Ask on the TV before a device may mirror.
    fun approval(c: Context): Boolean = sp(c).getBoolean("approval", true)
    fun setApproval(c: Context, v: Boolean) { sp(c).edit().putBoolean("approval", v).apply() }

    // Devices the owner chose "Always allow" for (by their device id).
    fun approved(c: Context): Set<String> = sp(c).getStringSet("approved", emptySet()) ?: emptySet()
    fun addApproved(c: Context, id: String) { if (id.isNotEmpty()) sp(c).edit().putStringSet("approved", HashSet(approved(c)) + id).apply() }
    fun clearApproved(c: Context) { sp(c).edit().remove("approved").apply() }

    // Settings sets this when the name or password changed, so the receiver restarts with the new values.
    fun takeDirty(c: Context): Boolean {
        val d = sp(c).getBoolean("dirty", false)
        if (d) sp(c).edit().putBoolean("dirty", false).apply()
        return d
    }
}
