package com.mb.airplay

import android.content.Context
import android.net.Uri
import android.util.Log

/** Reads the launcher-owned appearance so this companion screen follows the user's one theme choice. */
object LauncherAppearance {
    private val themeUri = Uri.parse("content://com.mb.appletvlauncher.appearance/theme")

    /** Mirror the launcher theme into this app's private cache, falling back safely if unavailable. */
    fun sync(context: Context): Boolean {
        val launcherChoice = try {
            context.contentResolver.query(themeUri, arrayOf("dark_mode"), null, null, null)?.use { cursor ->
                val themeColumn = cursor.getColumnIndex("dark_mode")
                if (themeColumn >= 0 && cursor.moveToFirst()) cursor.getInt(themeColumn) != 0 else null
            }
        } catch (failure: Exception) {
            Log.w("AirPlayTheme", "Could not read the launcher appearance", failure)
            null
        }
        Log.i("AirPlayTheme", "Launcher appearance is ${launcherChoice?.let { if (it) "dark" else "light" } ?: "unavailable"}")
        if (launcherChoice != null) Prefs.setDark(context, launcherChoice)
        return Prefs.dark(context)
    }
}
