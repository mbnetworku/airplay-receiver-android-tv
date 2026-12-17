package com.mb.airplay

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.SurfaceView
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory

/** Full-screen player for videos cast from an iPhone, iPad or Mac (Safari, Photos...). */
class VideoActivity : Activity() {

    private var player: ExoPlayer? = null
    private lateinit var surface: SurfaceView
    private lateinit var bar: LinearLayout
    private lateinit var timeText: TextView
    private lateinit var progress: ProgressBar
    private lateinit var stateText: TextView
    private val ui = Handler(Looper.getMainLooper())
    private var pendingStart = 0.0
    private var stoppedSent = false

    private fun dp(v: Int) = Ui.dp(this, v)

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        // Cache the launcher-selected palette before styling playback controls.
        val darkTheme = LauncherAppearance.sync(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        surface = SurfaceView(this)
        root.addView(surface, FrameLayout.LayoutParams(-1, -1))

        // "Loading" / "Paused" label in the middle
        stateText = TextView(this).apply {
            setTextColor(if (darkTheme) Color.WHITE else 0xFF1D2736.toInt()); textSize = 22f; gravity = Gravity.CENTER
            setPadding(dp(28), dp(14), dp(28), dp(14)); background = Ui.glass(this@VideoActivity, 30, 0x55); visibility = View.GONE
        }
        root.addView(stateText, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))

        // Time and progress along the bottom (shown while paused or when you press a key)
        timeText = TextView(this).apply {
            setTextColor(if (darkTheme) Color.WHITE else 0xFF1D2736.toInt())
            textSize = 18f
            setPadding(0, 0, 0, dp(8))
        }
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 1000 }
        bar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(36), dp(18), dp(36), dp(24)); background = Ui.glass(this@VideoActivity, 28, 0x55); visibility = View.GONE
            addView(timeText); addView(progress, LinearLayout.LayoutParams(-1, dp(8)))
        }
        root.addView(bar, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { setMargins(dp(60), 0, dp(60), dp(40)) })
        setContentView(root)

        VideoSession.activity = this
        startPlayer()
        load(VideoSession.url, VideoSession.startPosition, VideoSession.startInSeconds)
        ui.post(ticker)
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        load(VideoSession.url, VideoSession.startPosition, VideoSession.startInSeconds)
    }

    private fun startPlayer() {
        // Say we are an Apple device: some video servers only talk to those
        val http = DefaultHttpDataSource.Factory()
            .setUserAgent("AppleCoreMedia/1.0.0.20G75 (Apple TV; U; CPU OS 16_6 like Mac OS X; en_us)")
            .setAllowCrossProtocolRedirects(true)
        val p = ExoPlayer.Builder(this).setMediaSourceFactory(DefaultMediaSourceFactory(androidx.media3.datasource.DataSource.Factory { AirPlayDataSource(http) })).build()
        p.setVideoSurfaceView(surface)
        p.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                when (state) {
                    Player.STATE_BUFFERING -> { show("Loading..."); VideoSession.event("loading") }
                    Player.STATE_READY -> {
                        hideState()
                        if (pendingStart > 0.0 && p.duration > 0) { p.seekTo((p.duration * pendingStart).toLong()); pendingStart = 0.0 }
                        VideoSession.event(if (p.playWhenReady) "playing" else "paused")
                    }
                    Player.STATE_ENDED -> finish()
                }
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (p.playbackState == Player.STATE_READY) {
                    VideoSession.event(if (isPlaying) "playing" else "paused")
                    if (!isPlaying) { show("Paused"); showBar() } else hideState()
                }
            }
            override fun onPlayerError(e: PlaybackException) {
                Toast.makeText(this@VideoActivity, "This video cannot be played on the TV", Toast.LENGTH_LONG).show()
                finish()
            }
        })
        player = p
    }

    /** Starts (or switches to) a video. `start` is how far in to begin, from 0 to 1. */
    fun load(url: String, start: Double, inSeconds: Boolean) {
        val p = player ?: return
        pendingStart = if (inSeconds) 0.0 else start.coerceIn(0.0, 1.0)
        VideoSession.resetState()
        show("Loading...")
        val item = MediaItem.Builder().setUri(url).apply {
            if (AirPlayDataSource.isPlaylist(android.net.Uri.parse(url))) setMimeType(androidx.media3.common.MimeTypes.APPLICATION_M3U8)
        }.build()
        if (inSeconds && start.isFinite() && start > 0) p.setMediaItem(item, (start * 1000).toLong())
        else p.setMediaItem(item)
        p.prepare()
        p.playWhenReady = true
    }

    fun setPlaying(play: Boolean) { player?.playWhenReady = play }
    fun seekToSeconds(sec: Double) { player?.seekTo((sec * 1000).toLong()) }

    // ---- what the phone sees: duration, position and state, refreshed twice a second ----
    private val ticker = object : Runnable {
        override fun run() {
            val p = player
            if (p != null) {
                val d = if (p.duration > 0) p.duration / 1000.0 else 0.0
                val pos = p.currentPosition / 1000.0
                VideoSession.duration = d; VideoSession.position = pos
                VideoSession.rate = if (p.isPlaying) 1.0 else 0.0
                VideoSession.ready = p.playbackState == Player.STATE_READY
                timeText.text = "${fmt(pos)} / ${fmt(d)}"
                progress.progress = if (d > 0) (1000 * pos / d).toInt() else 0
            }
            ui.postDelayed(this, 500)
        }
    }

    private fun fmt(sec: Double): String { val s = sec.toInt(); return "%d:%02d".format(s / 60, s % 60) }
    private fun show(text: String) { stateText.text = text; stateText.visibility = View.VISIBLE }
    private fun hideState() { stateText.visibility = View.GONE }
    private val hideBar = Runnable { if (player?.isPlaying == true) bar.visibility = View.GONE }
    private fun showBar() { bar.visibility = View.VISIBLE; ui.removeCallbacks(hideBar); ui.postDelayed(hideBar, 3500) }

    // The TV remote: OK = pause or play, left / right = back / forward 10 seconds, Back = stop
    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val p = player
        if (e.action == KeyEvent.ACTION_DOWN && p != null) {
            when (e.keyCode) {
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> { p.playWhenReady = !p.playWhenReady; showBar(); return true }
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> { p.seekTo(maxOf(0, p.currentPosition - 10_000)); showBar(); return true }
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { p.seekTo(p.currentPosition + 10_000); showBar(); return true }
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> { showBar(); return true }
            }
        }
        return super.dispatchKeyEvent(e)
    }

    override fun onDestroy() {
        ui.removeCallbacksAndMessages(null)
        player?.release(); player = null
        if (VideoSession.activity === this) VideoSession.activity = null
        // Tell the phone the video has ended, so it closes its AirPlay controls
        if (!stoppedSent) { stoppedSent = true; Thread { VideoSession.event("stopped") }.start() }
        VideoSession.resetState()
        super.onDestroy()
    }
}
