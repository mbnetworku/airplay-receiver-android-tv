package com.mb.airplay

import android.content.Context
import android.content.Intent

/**
 * The link between the AirPlay server (which hears the phone's commands) and the video player screen.
 * The phone says "play this address", "pause", "jump to 1:30", "stop"; the player screen does it.
 */
object VideoSession {
    @Volatile var core: AirPlayCore? = null
    @Volatile var activity: VideoActivity? = null

    // What to play when the player screen opens
    @Volatile var url: String = ""
    @Volatile var startPosition: Double = 0.0
    @Volatile var startInSeconds = false

    // What the player is doing right now (updated by the player screen twice a second, read when the phone asks)
    @Volatile var duration = 0.0
    @Volatile var position = 0.0
    @Volatile var rate = 0.0
    @Volatile var ready = false

    fun play(ctx: Context, c: AirPlayCore, address: String, start: Double, inSeconds: Boolean): Boolean {
        val uri = android.net.Uri.parse(address)
        if (uri.scheme == "https" && uri.host == "www.youtube.com" && uri.path == "/watch") {
            val id = uri.getQueryParameter("v") ?: return false
            if (!id.matches(Regex("[A-Za-z0-9_-]{11}"))) return false
            val intent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://www.youtube.com/watch?v=$id"))
                .setPackage("com.google.android.youtube.tv").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return try {
                ctx.startActivity(intent)
                true
            } catch (_: android.content.ActivityNotFoundException) {
                false
            }
        }
        core = c
        url = address
        startPosition = start
        startInSeconds = inSeconds
        resetState()
        val a = activity
        if (a != null) {
            a.runOnUiThread { a.load(address, start, inSeconds) }     // already open: just switch video
        } else {
            ctx.startActivity(Intent(ctx, VideoActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        }
        return true
    }

    fun rate(r: Double) { activity?.let { a -> a.runOnUiThread { a.setPlaying(r > 0.0) } } }
    fun seek(seconds: Double) { activity?.let { a -> a.runOnUiThread { a.seekToSeconds(seconds) } } }
    fun stop() { activity?.let { a -> a.runOnUiThread { a.finish() } } }

    fun info(out: DoubleArray) {
        out[0] = duration; out[1] = position; out[2] = rate; out[3] = if (ready) 1.0 else 0.0
    }

    fun resetState() { duration = 0.0; position = 0.0; rate = 0.0; ready = false }

    fun event(state: String) { core?.sendVideoEvent(state) }
}
