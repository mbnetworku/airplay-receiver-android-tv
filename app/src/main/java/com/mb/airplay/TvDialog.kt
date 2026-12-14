package com.mb.airplay

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * A dialog made for a remote control: an icon, big text and buttons that light up when selected.
 * (The system dialog buttons do not show on this TV.)
 */
class TvDialog(private val act: Activity, title: String, message: String? = null, icon: Int = -1) {
    private val dlg = Dialog(act)
    private val panel = LinearLayout(act)
    private val buttons = LinearLayout(act)
    private var input: EditText? = null
    private val first = ArrayList<View>()

    private fun dp(v: Int) = Ui.dp(act, v)

    init {
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dlg.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        panel.orientation = LinearLayout.VERTICAL
        panel.setPadding(dp(36), dp(30), dp(36), dp(26))
        panel.background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xF2343841.toInt(), 0xF21C1E24.toInt())).apply {
            cornerRadius = dp(30).toFloat(); setStroke(dp(1), 0x44FFFFFF)
        }
        val head = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        if (icon >= 0) {
            val chip = FrameLayout(act).apply { background = Ui.glass(act, 22, 0x30) }
            chip.addView(Glyph(act, icon), FrameLayout.LayoutParams(dp(60), dp(60), Gravity.CENTER))
            head.addView(chip, LinearLayout.LayoutParams(dp(76), dp(76)).apply { rightMargin = dp(22) })
        }
        head.addView(TextView(act).apply { text = title; setTextColor(Color.WHITE); textSize = 28f })
        panel.addView(head)
        if (message != null) panel.addView(TextView(act).apply {
            text = message; setTextColor(0xFFB8BCC8.toInt()); textSize = 19f; setPadding(0, dp(16), 0, 0)
        })
        buttons.orientation = LinearLayout.HORIZONTAL
        buttons.gravity = Gravity.END
    }

    /** A text box. */
    fun withInput(initial: String, hint: String, password: Boolean = false): TvDialog {
        val e = EditText(act).apply {
            setText(initial); setHint(hint); setSingleLine(true)
            setTextColor(Color.WHITE); setHintTextColor(0xFF888C98.toInt()); textSize = 24f
            inputType = if (password) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD else InputType.TYPE_CLASS_TEXT
            setSelection(text.length)
            setPadding(dp(20), dp(14), dp(20), dp(14))
            background = GradientDrawable().apply { cornerRadius = dp(16).toFloat(); setColor(0xFF15161B.toInt()); setStroke(dp(2), 0xFF5A5E6B.toInt()) }
        }
        input = e
        panel.addView(e, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(20) })
        return this
    }

    fun text(): String = input?.text?.toString() ?: ""

    /** Adds a button. The action runs, then the dialog closes. */
    fun button(label: String, primary: Boolean = false, action: () -> Unit = {}): TvDialog {
        val b = TextView(act).apply {
            text = label; textSize = 21f; gravity = Gravity.CENTER
            setPadding(dp(30), dp(15), dp(30), dp(15))
            isFocusable = true; isClickable = true; isFocusableInTouchMode = true
            fun paint(has: Boolean) {
                background = GradientDrawable().apply {
                    cornerRadius = dp(18).toFloat()
                    setColor(if (has) Color.WHITE else if (primary) 0xFF0A84FF.toInt() else 0x33FFFFFF)
                }
                setTextColor(if (has) 0xFF111111.toInt() else Color.WHITE)
                animate().scaleX(if (has) 1.06f else 1f).scaleY(if (has) 1.06f else 1f).setDuration(120).start()
            }
            paint(false)
            setOnFocusChangeListener { _, has -> paint(has) }
            setOnClickListener { action(); dlg.dismiss() }   // action first: closing also fires the dismiss listener
        }
        buttons.addView(b, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(14) })
        first.add(b)
        return this
    }

    fun onDismiss(r: () -> Unit): TvDialog { dlg.setOnDismissListener { r() }; return this }
    fun dismiss() { if (dlg.isShowing) dlg.dismiss() }

    fun show(): TvDialog {
        panel.addView(buttons, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(28) })
        dlg.setContentView(panel)
        dlg.window?.apply {
            setLayout(minOf(dp(800), act.resources.displayMetrics.widthPixels - dp(80)), WindowManager.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.CENTER)
            setDimAmount(0.75f)
            if (input != null) setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        }
        dlg.show()
        (input ?: first.firstOrNull())?.requestFocus()
        return this
    }
}
