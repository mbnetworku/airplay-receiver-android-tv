package com.mb.airplay

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/** An on/off switch drawn like the ones on Apple devices. */
private class SwitchView(c: Context) : View(c) {
    var on = false
        set(v) { field = v; invalidate() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(cv: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        p.color = if (on) 0xFF34C759.toInt() else 0xFFC4CAD8.toInt()
        cv.drawRoundRect(RectF(0f, 0f, w, h), h / 2, h / 2, p)
        p.color = Color.WHITE
        val r = h / 2 - 4f
        cv.drawCircle(if (on) w - h / 2 else h / 2, h / 2, r, p)
    }
}

/** AirPlay options use the launcher-selected palette, with the focused setting previewed at left. */
class SettingsActivity : Activity() {

    private lateinit var list: LinearLayout
    private lateinit var iconBox: FrameLayout
    private lateinit var leftTitle: TextView
    private lateinit var leftSub: TextView
    private var focusIndex = 0

    // Cache the launcher appearance for this render; the launcher owns the theme choice.
    private var dark = false
    private val bgRow get() = if (dark) 0x33FFFFFF else 0x99FFFFFF.toInt()
    private val rowTitle get() = if (dark) Color.WHITE else 0xFF1D2430.toInt()
    private val rowSub get() = if (dark) 0xFFA0A4B0.toInt() else 0xFF6B7585.toInt()
    private val arrow get() = if (dark) 0xFF8A90A0.toInt() else 0xFF8A93A6.toInt()

    private fun dp(v: Int) = Ui.dp(this, v)

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        dark = LauncherAppearance.sync(this)
        val root = FrameLayout(this).apply { background = Ui.themeBackground(this@SettingsActivity) }

        root.addView(TextView(this).apply {
            text = "Settings"; setTextColor(if (dark) 0xFFC8CCD8.toInt() else 0xFF7C889E.toInt()); textSize = 30f; gravity = Gravity.CENTER
        }, FrameLayout.LayoutParams(-1, -2, Gravity.TOP).apply { topMargin = dp(28) })

        val body = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(70), dp(110), dp(70), dp(30)) }

        // Left: big icon + name of the focused row
        val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL or Gravity.CENTER_VERTICAL }
        iconBox = FrameLayout(this).apply { background = if (dark) Ui.glass(this@SettingsActivity, 44, 0x30) else Ui.roundRect(this@SettingsActivity, 44, 0xFF8B9BB5.toInt()) }
        left.addView(iconBox, LinearLayout.LayoutParams(dp(190), dp(190)))
        leftTitle = TextView(this).apply { setTextColor(rowTitle); textSize = 30f; gravity = Gravity.CENTER; setPadding(0, dp(24), 0, 0) }
        leftSub = TextView(this).apply { setTextColor(rowSub); textSize = 19f; gravity = Gravity.CENTER; setPadding(dp(20), dp(8), dp(20), 0) }
        left.addView(leftTitle); left.addView(leftSub)
        body.addView(left, LinearLayout.LayoutParams(0, -1, 0.38f))

        // Right: the rows
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; clipChildren = false; clipToPadding = false; setPadding(dp(8), dp(24), dp(8), dp(40)) }
        body.addView(ScrollView(this).apply { addView(list); clipChildren = false; clipToPadding = false }, LinearLayout.LayoutParams(0, -1, 0.62f))

        root.addView(body, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        build()
    }

    private fun setLeft(title: String, sub: String, glyph: Int) {
        leftTitle.text = title; leftSub.text = sub
        iconBox.removeAllViews()
        iconBox.addView(Glyph(this, glyph), FrameLayout.LayoutParams(dp(128), dp(128), Gravity.CENTER))
    }

    /** One row. `switch` = null for a normal row with an arrow, otherwise an on/off switch. */
    private fun row(title: String, sub: String, glyph: Int, switch: Boolean? = null, onClick: () -> Unit): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(28), dp(16), dp(26), dp(16))
            background = Ui.roundRect(this@SettingsActivity, 20, bgRow)
            isFocusable = true; isClickable = true; isFocusableInTouchMode = true
        }
        val t = TextView(this).apply { text = title; setTextColor(rowTitle); textSize = 22f; maxLines = 1 }
        val s = TextView(this).apply { text = sub; setTextColor(rowSub); textSize = 15f; maxLines = 2 }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; addView(t); addView(s) }
        box.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
        if (switch != null) box.addView(SwitchView(this).also { it.on = switch }, LinearLayout.LayoutParams(dp(62), dp(36)))
        else box.addView(TextView(this).apply { text = "\u203A"; setTextColor(arrow); textSize = 30f })
        box.setOnFocusChangeListener { v, has ->
            (v.background as GradientDrawable).setColor(if (has) Color.WHITE else bgRow)
            t.setTextColor(if (has) 0xFF111111.toInt() else rowTitle)
            s.setTextColor(if (has) 0xFF555555.toInt() else rowSub)
            v.animate().scaleX(if (has) 1.02f else 1f).scaleY(if (has) 1.02f else 1f).setDuration(130).start()
            v.elevation = if (has) dp(8).toFloat() else 0f
            if (has) setLeft(title, sub, glyph)
        }
        box.setOnClickListener { focusIndex = list.indexOfChild(it); onClick() }
        list.addView(box, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })
        return box
    }

    private fun build() {
        list.removeAllViews()

        row("Name", "\"${Prefs.name(this)}\" is how this TV appears on your iPhone or Mac", Glyph.TV) {
            TvDialog(this, "Name of this TV", "Shown in the AirPlay list on your iPhone, iPad or Mac.", Glyph.TV)
                .withInput(Prefs.name(this), "For example Living Room TV")
                .also { d ->
                    d.button("Save", primary = true) {
                        val v = d.text().trim()
                        if (v.isEmpty()) Toast.makeText(this, "The name cannot be empty", Toast.LENGTH_SHORT).show()
                        else { Prefs.setName(this, v.take(40)); build() }
                    }
                    d.button("Cancel")
                }.show()
        }

        val pw = Prefs.password(this)
        row("Password", if (pw.isEmpty()) "Off. Anyone on your Wi-Fi can ask to mirror." else "On. Devices must enter the password.", Glyph.LOCK, pw.isNotEmpty()) {
            TvDialog(this, "AirPlay password", "Your iPhone will ask for this password when it connects. At least 4 characters.", Glyph.LOCK)
                .withInput(pw, "Password")
                .also { d ->
                    d.button("Save", primary = true) {
                        val v = d.text().trim()
                        if (v.length < 4) Toast.makeText(this, "Use at least 4 characters", Toast.LENGTH_SHORT).show()
                        else { Prefs.setPassword(this, v); build() }
                    }
                    if (pw.isNotEmpty()) d.button("Turn off") { Prefs.setPassword(this, ""); build() }
                    d.button("Cancel")
                }.show()
        }

        val ap = Prefs.approval(this)
        row("Ask before connecting", if (ap) "On. The TV asks Allow or Deny when a new device connects." else "Off. Devices connect straight away.", Glyph.SHIELD, ap) {
            Prefs.setApproval(this, !ap); build()
        }

        val n = Prefs.approved(this).size
        row("Always-allowed devices", if (n == 0) "None yet. Choose \"Always allow\" when a device asks." else "$n device${if (n == 1) "" else "s"}. Press OK to forget them.", Glyph.DEVICES) {
            if (n > 0) TvDialog(this, "Forget always-allowed devices?", "They will have to ask again next time.", Glyph.DEVICES)
                .also { d ->
                    d.button("Forget", primary = true) { Prefs.clearApproved(this); build() }
                    d.button("Cancel")
                }.show()
        }

        list.post { list.getChildAt(focusIndex.coerceIn(0, list.childCount - 1))?.requestFocus() }
    }

    override fun onResume() {
        super.onResume()
        // Follow changes made in Apple TV Home when the user returns to AirPlay Settings.
        val currentTheme = LauncherAppearance.sync(this)
        if (currentTheme != dark) {
            dark = currentTheme
            recreate()
        }
    }
}
