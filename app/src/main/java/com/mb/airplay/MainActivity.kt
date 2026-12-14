package com.mb.airplay

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Home screen of the receiver: how to connect, the TV's name, and a Settings button.
 * While a phone is mirroring, the picture fills the screen.
 */
class MainActivity : Activity(), AirPlayCore.Listener {

    private lateinit var core: AirPlayCore
    private lateinit var root: FrameLayout
    private lateinit var surfaceView: SurfaceView
    private lateinit var home: FrameLayout
    private lateinit var nameText: TextView
    private lateinit var step3: TextView
    private lateinit var passwordChip: TextView
    private lateinit var approvalChip: TextView
    private lateinit var statusText: TextView
    private lateinit var settingsPill: LinearLayout
    private lateinit var banner: LinearLayout
    private lateinit var bannerText: TextView
    private val ui = Handler(Looper.getMainLooper())
    private var approvalDialog: TvDialog? = null
    private var mirroring = false

    private fun dp(v: Int) = Ui.dp(this, v)

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }

        // The picture (hidden until a phone starts mirroring)
        surfaceView = SurfaceView(this).apply { visibility = View.INVISIBLE }
        surfaceView.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(h: SurfaceHolder) { core.setSurface(h.surface) }
            override fun surfaceChanged(h: SurfaceHolder, f: Int, w: Int, hh: Int) {}
            override fun surfaceDestroyed(h: SurfaceHolder) { core.setSurface(null) }
        })
        root.addView(surfaceView, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))

        home = buildHome()
        root.addView(home, FrameLayout.LayoutParams(-1, -1))

        // A short "Mirroring from ..." banner that fades away after a few seconds
        bannerText = TextView(this).apply { setTextColor(Color.WHITE); textSize = 20f }
        banner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(22), dp(12), dp(28), dp(12)); background = Ui.glass(this@MainActivity, 40, 0x55)
            alpha = 0f; visibility = View.GONE
            addView(Glyph(this@MainActivity, Glyph.PHONE), LinearLayout.LayoutParams(dp(34), dp(34)).apply { rightMargin = dp(12) })
            addView(bannerText)
        }
        root.addView(banner, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(40) })

        setContentView(root)
        core = AirPlayCore(this, this)
        core.start()
        refreshAll()
        settingsPill.requestFocus()
    }

    // ---- the home screen ----
    private fun chip(glyph: Int): Pair<LinearLayout, TextView> {
        val t = TextView(this).apply { setTextColor(0xFFD6DAE6.toInt()); textSize = 15f }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(7), dp(18), dp(7)); background = Ui.glass(this@MainActivity, 24, 0x1E)
            addView(Glyph(this@MainActivity, glyph), LinearLayout.LayoutParams(dp(24), dp(24)).apply { rightMargin = dp(8) })
            addView(t)
        }
        return box to t
    }

    private fun step(n: Int, textView: TextView): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        addView(TextView(this@MainActivity).apply {
            text = n.toString(); setTextColor(Color.WHITE); textSize = 15f; gravity = Gravity.CENTER; background = Ui.glass(this@MainActivity, 14, 0x30)
        }, LinearLayout.LayoutParams(dp(28), dp(28)).apply { rightMargin = dp(14) })
        addView(textView)
    }

    private fun stepText(s: String) = TextView(this).apply { text = s; setTextColor(0xFFB8BCC8.toInt()); textSize = 17f; setSingleLine(true) }

    private fun buildHome(): FrameLayout {
        val f = FrameLayout(this).apply { background = Ui.nightBackground() }

        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }

        // App icon tile
        val tile = FrameLayout(this).apply { background = Ui.glass(this@MainActivity, 30, 0x30); elevation = dp(10).toFloat() }
        tile.addView(Glyph(this, Glyph.AIRPLAY), FrameLayout.LayoutParams(dp(78), dp(78), Gravity.CENTER))
        col.addView(tile, LinearLayout.LayoutParams(dp(112), dp(112)))

        col.addView(TextView(this).apply {
            text = "AirPlay"; setTextColor(Color.WHITE); textSize = 38f; gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(10) })

        // TV name pill
        val namePill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(7), dp(24), dp(7)); background = Ui.glass(this@MainActivity, 28, 0x2A)
        }
        namePill.addView(Glyph(this, Glyph.TV), LinearLayout.LayoutParams(dp(28), dp(28)).apply { rightMargin = dp(10) })
        nameText = TextView(this).apply { setTextColor(Color.WHITE); textSize = 20f }
        namePill.addView(nameText)
        col.addView(namePill, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(10) })

        // How to connect
        step3 = stepText("")
        val steps = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        steps.addView(step(1, stepText("Open Control Center")))
        steps.addView(step(2, stepText("Tap Screen Mirroring")), LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(8) })
        steps.addView(step(3, step3), LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(8) })
        col.addView(steps, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(20) })

        // Password / approval chips
        val (pBox, pText) = chip(Glyph.LOCK); passwordChip = pText
        val (aBox, aText) = chip(Glyph.SHIELD); approvalChip = aText
        val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        chips.addView(pBox); chips.addView(aBox, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(16) })
        col.addView(chips, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(22) })

        statusText = TextView(this).apply { setTextColor(0xFFFFB454.toInt()); textSize = 15f; gravity = Gravity.CENTER; setPadding(0, dp(10), 0, 0) }
        col.addView(statusText)

        f.addView(col, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))

        // Settings: a glass pill at the top right, like the launcher's
        settingsPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(22), dp(10), dp(26), dp(10)); isFocusable = true; isClickable = true; isFocusableInTouchMode = true
        }
        val gear = Glyph(this, Glyph.GEAR)
        val label = TextView(this).apply { text = "Settings"; textSize = 21f }
        settingsPill.addView(gear, LinearLayout.LayoutParams(dp(38), dp(38)).apply { rightMargin = dp(12) })
        settingsPill.addView(label)
        fun paint(has: Boolean) {
            settingsPill.background = if (has) Ui.roundRect(this, 36, Color.WHITE) else Ui.glass(this, 36, 0x30)
            label.setTextColor(if (has) 0xFF111111.toInt() else Color.WHITE)
            gear.ink = if (has) 0xFF111111.toInt() else Color.WHITE
            settingsPill.animate().scaleX(if (has) 1.06f else 1f).scaleY(if (has) 1.06f else 1f).setDuration(120).start()
        }
        paint(false)
        settingsPill.setOnFocusChangeListener { _, has -> paint(has) }
        settingsPill.setOnClickListener { openSettings() }
        f.addView(settingsPill, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { topMargin = dp(40); rightMargin = dp(60) })
        return f
    }

    private fun openSettings() { startActivity(Intent(this, SettingsActivity::class.java)) }

    private fun refreshAll() {
        nameText.text = core.tvName
        step3.text = "Choose \"${core.tvName}\""
        passwordChip.text = if (Prefs.password(this).isEmpty()) "Password off" else "Password on"
        approvalChip.text = if (Prefs.approval(this)) "Asks before connecting" else "Connects without asking"
    }

    override fun onResume() {
        super.onResume()
        refreshAll()
        // Name or password changed in Settings: restart the receiver so the new values are used.
        if (Prefs.takeDirty(this)) {
            statusText.text = "Applying your changes..."
            core.restart { }
        }
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (e.action == KeyEvent.ACTION_DOWN && e.keyCode == KeyEvent.KEYCODE_MENU && !mirroring) { openSettings(); return true }
        return super.dispatchKeyEvent(e)
    }

    // ---- from the receiver ----
    override fun onStatus(text: String) {
        ui.post {
            // "Ready..." just means everything is fine: the steps on screen already say it.
            if (text.startsWith("Ready")) { statusText.text = ""; refreshAll() } else statusText.text = text
        }
    }

    override fun onSession(active: Boolean) {
        ui.post {
            mirroring = active
            if (active) {
                home.visibility = View.GONE
                surfaceView.visibility = View.VISIBLE
                bannerText.text = "Mirroring from " + core.lastDeviceName.ifEmpty { "a device" }
                banner.visibility = View.VISIBLE; Ui.fade(banner, true)
                ui.postDelayed({ if (mirroring) Ui.fade(banner, false) }, 4000)
            } else {
                surfaceView.visibility = View.INVISIBLE
                banner.visibility = View.GONE
                home.visibility = View.VISIBLE
                settingsPill.requestFocus()
            }
        }
    }

    // Keep the picture's shape: fit it inside the screen with black bars.
    override fun onVideoSize(w: Int, h: Int) {
        ui.post {
            val sw = root.width; val sh = root.height
            if (w <= 0 || h <= 0 || sw <= 0 || sh <= 0) return@post
            val scale = minOf(sw.toFloat() / w, sh.toFloat() / h)
            surfaceView.layoutParams = FrameLayout.LayoutParams((w * scale).toInt(), (h * scale).toInt(), Gravity.CENTER)
        }
    }

    /**
     * A device wants to mirror. Shows Allow / Always allow / Deny on the TV and waits (up to 30 seconds)
     * for the answer. Runs on the AirPlay thread, so it blocks until the user chooses.
     */
    override fun askApproval(name: String, model: String, id: String): Boolean {
        val answer = AtomicInteger(0)           // 0 = no answer yet (counts as Deny), 1 = allow
        val latch = CountDownLatch(1)
        val who = if (name.isNotEmpty()) name else "A device"
        val isVideo = model == "video"
        val what = if (model.isNotEmpty() && !isVideo) "  ($model)" else ""
        ui.post {
            val d = TvDialog(this, if (isVideo) "Allow video?" else "Allow screen mirroring?",
                if (isVideo) "$who wants to play a video on this TV." else "$who$what wants to show its screen on this TV.", Glyph.PHONE)
            d.button("Allow", primary = true) { answer.set(1); latch.countDown() }
            d.button("Always allow") { answer.set(1); Prefs.addApproved(this, id); latch.countDown() }
            d.button("Deny") { latch.countDown() }
            d.onDismiss { latch.countDown() }
            approvalDialog = d
            d.show()
        }
        val answered = latch.await(30, TimeUnit.SECONDS)
        ui.post { approvalDialog?.dismiss(); approvalDialog = null }
        return answered && answer.get() == 1
    }

    override fun onDestroy() {
        approvalDialog?.dismiss()
        core.stop()
        super.onDestroy()
    }
}
