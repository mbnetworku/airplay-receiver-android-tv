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
    private var appliedDarkTheme = false

    private fun dp(v: Int) = Ui.dp(this, v)

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        // Read the launcher's theme before creating any companion UI surfaces or icons.
        appliedDarkTheme = LauncherAppearance.sync(this)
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
    // Build one compact status chip so protection details don't dominate the home screen.
    private fun chip(glyph: Int): Pair<LinearLayout, TextView> {
        val chipInk = if (Prefs.dark(this)) 0xFFD6DAE6.toInt() else 0xFF4F5D70.toInt()
        val t = TextView(this).apply { setTextColor(chipInk); textSize = 14f; maxLines = 1 }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(7), dp(14), dp(7)); background = Ui.glass(this@MainActivity, 22, 0x1E)
            addView(Glyph(this@MainActivity, glyph), LinearLayout.LayoutParams(dp(20), dp(20)).apply { rightMargin = dp(8) })
            addView(t)
        }
        return box to t
    }

    // Use small numbered rows for the three remote-control steps.
    private fun step(n: Int, textView: TextView): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        addView(TextView(this@MainActivity).apply {
            text = n.toString(); setTextColor(Color.WHITE); textSize = 13f; gravity = Gravity.CENTER
            background = Ui.roundRect(this@MainActivity, 14, 0x553D7DCC)
        }, LinearLayout.LayoutParams(dp(26), dp(26)).apply { rightMargin = dp(11) })
        addView(textView, LinearLayout.LayoutParams(0, -2, 1f))
    }

    // Keep instructional text readable at TV distance while allowing longer translated names to wrap.
    private fun stepText(s: String) = TextView(this).apply {
        text = s
        setTextColor(if (Prefs.dark(this@MainActivity)) 0xFFD0D5E0.toInt() else 0xFF586679.toInt())
        textSize = 15f
        maxLines = 2
    }

    private fun buildHome(): FrameLayout {
        val dark = Prefs.dark(this)
        val primaryInk = if (dark) Color.WHITE else 0xFF1D2736.toInt()
        val mutedInk = if (dark) 0xFF9FAABD.toInt() else 0xFF66758A.toInt()
        val secondaryInk = if (dark) 0xFFADB6C7.toInt() else 0xFF526176.toInt()
        val f = FrameLayout(this).apply { background = Ui.themeBackground(this@MainActivity) }
        // A single restrained dashboard replaces the oversized logo and loose full-screen rows.
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(20), dp(22), dp(18))
            background = Ui.dashboardPanel(this@MainActivity)
        }

        // Compact brand header with a clear app title and a short supporting label.
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val tile = FrameLayout(this).apply { background = Ui.glass(this@MainActivity, 18, 0x30) }
        tile.addView(Glyph(this, Glyph.AIRPLAY), FrameLayout.LayoutParams(dp(36), dp(36), Gravity.CENTER))
        header.addView(tile, LinearLayout.LayoutParams(dp(52), dp(52)).apply { rightMargin = dp(14) })
        val brand = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL }
        brand.addView(TextView(this).apply {
            text = "AirPlay"; setTextColor(primaryInk); textSize = 23f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        })
        brand.addView(TextView(this).apply {
            text = "Stream video or mirror your screen"; setTextColor(mutedInk); textSize = 13f
        }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(3) })
        header.addView(brand)
        panel.addView(header)

        // Separate the device identity from the quick instructions for easier scanning.
        panel.addView(View(this).apply { setBackgroundColor(if (dark) 0x22FFFFFF else 0x337185A0) }, LinearLayout.LayoutParams(-1, dp(1)).apply {
            topMargin = dp(14); bottomMargin = dp(14)
        })
        val content = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val destination = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(13), dp(14), dp(13)); background = Ui.glass(this@MainActivity, 18, 0x16)
        }
        destination.addView(TextView(this).apply {
            text = "AIRPLAY DESTINATION"; setTextColor(mutedInk); textSize = 11f; letterSpacing = 0.08f
        })
        val nameLine = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        nameLine.addView(Glyph(this, Glyph.TV), LinearLayout.LayoutParams(dp(25), dp(25)).apply { rightMargin = dp(9) })
        nameText = TextView(this).apply { setTextColor(primaryInk); textSize = 20f; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
        nameLine.addView(nameText, LinearLayout.LayoutParams(0, -2, 1f))
        destination.addView(nameLine, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(9) })
        destination.addView(TextView(this).apply {
            text = "Choose this TV on your Apple device."; setTextColor(secondaryInk); textSize = 13f; maxLines = 2
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        content.addView(destination, LinearLayout.LayoutParams(0, -2, 0.9f))

        val instructions = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(22), dp(4), 0, dp(4))
        }
        instructions.addView(TextView(this).apply {
            text = "Connect in seconds"; setTextColor(primaryInk); textSize = 17f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        })
        step3 = stepText("")
        val steps = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        steps.addView(step(1, stepText("Open Control Center or start a video")))
        steps.addView(step(2, stepText("Choose Screen Mirroring or AirPlay")), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        steps.addView(step(3, step3), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        instructions.addView(steps, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        content.addView(instructions, LinearLayout.LayoutParams(0, -2, 1.1f))
        panel.addView(content)

        // Keep security state visible, but small enough to leave the device name as the focus.
        val (pBox, pText) = chip(Glyph.LOCK); passwordChip = pText
        val (aBox, aText) = chip(Glyph.SHIELD); approvalChip = aText
        val footer = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        footer.addView(pBox)
        footer.addView(aBox, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(10) })
        panel.addView(footer, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })

        // Network diagnostics remain available but use a quiet, wrapped line at the panel edge.
        statusText = TextView(this).apply {
            setTextColor(0xFFFFC36B.toInt()); textSize = 11f; gravity = Gravity.CENTER
            maxLines = 2; setPadding(0, dp(7), 0, 0)
        }
        panel.addView(statusText, LinearLayout.LayoutParams(-1, -2))
        val panelWidth = minOf(dp(640), resources.displayMetrics.widthPixels - dp(88))
        f.addView(panel, FrameLayout.LayoutParams(panelWidth, -2, Gravity.CENTER))

        // Settings stays at the top right and keeps a large enough focus target for a remote.
        settingsPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(9), dp(20), dp(9)); isFocusable = true; isClickable = true; isFocusableInTouchMode = true
        }
        val gear = Glyph(this, Glyph.GEAR)
        val label = TextView(this).apply { text = "Settings"; textSize = 17f }
        settingsPill.addView(gear, LinearLayout.LayoutParams(dp(28), dp(28)).apply { rightMargin = dp(9) })
        settingsPill.addView(label)
        fun paint(has: Boolean) {
            settingsPill.background = if (has) Ui.roundRect(this, 36, Color.WHITE) else Ui.glass(this, 36, 0x30)
            label.setTextColor(if (has) 0xFF111111.toInt() else if (dark) 0xD9FFFFFF.toInt() else 0xFF33445A.toInt())
            gear.ink = if (has) 0xFF111111.toInt() else if (dark) 0xD9FFFFFF.toInt() else 0xFF33445A.toInt()
            settingsPill.animate().scaleX(if (has) 1.04f else 1f).scaleY(if (has) 1.04f else 1f).setDuration(120).start()
        }
        paint(false)
        settingsPill.setOnFocusChangeListener { _, has -> paint(has) }
        settingsPill.setOnClickListener { openSettings() }
        f.addView(settingsPill, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { topMargin = dp(24); rightMargin = dp(28) })
        val windowsButton = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(15), dp(9), dp(17), dp(9)); isFocusable = true; isClickable = true; isFocusableInTouchMode = true
            val icon = Glyph(this@MainActivity, Glyph.DEVICES)
            val text = TextView(this@MainActivity).apply { this.text = "Windows sharing"; textSize = 15f }
            addView(icon, LinearLayout.LayoutParams(dp(24), dp(24)).apply { rightMargin = dp(8) })
            addView(text)
            fun paint(has: Boolean) {
                background = if (has) Ui.roundRect(this@MainActivity, 24, Color.WHITE) else Ui.glass(this@MainActivity, 24, 0x30)
                text.setTextColor(if (has) 0xFF111111.toInt() else if (dark) 0xD9FFFFFF.toInt() else 0xFF33445A.toInt())
                icon.ink = if (has) 0xFF111111.toInt() else if (dark) 0xD9FFFFFF.toInt() else 0xFF33445A.toInt()
                animate().scaleX(if (has) 1.04f else 1f).scaleY(if (has) 1.04f else 1f).setDuration(120).start()
            }
            paint(false)
            setOnFocusChangeListener { _, has -> paint(has) }
            setOnClickListener { startActivity(Intent(this@MainActivity, WindowsSharingActivity::class.java)) }
        }
        f.addView(windowsButton, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply {
            topMargin = dp(24)
            leftMargin = dp(28)
        })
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
        // Repaint the dashboard when returning after the launcher appearance was changed.
        val currentDarkTheme = LauncherAppearance.sync(this)
        if (currentDarkTheme != appliedDarkTheme) {
            appliedDarkTheme = currentDarkTheme
            val homeIndex = root.indexOfChild(home).coerceAtLeast(1)
            root.removeView(home)
            home = buildHome()
            root.addView(home, homeIndex.coerceAtMost(root.childCount), FrameLayout.LayoutParams(-1, -1))
        }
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
