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
    private val darkTheme get() = Prefs.dark(act)

    private fun dp(v: Int) = Ui.dp(act, v)

    init {
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dlg.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        panel.orientation = LinearLayout.VERTICAL
        // Keep editing dialogs compact enough to feel like pop-ups on a 16:9 TV.
        panel.setPadding(dp(26), dp(22), dp(26), dp(20))
        panel.background = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            if (darkTheme) intArrayOf(0xF2343841.toInt(), 0xF21C1E24.toInt())
            else intArrayOf(0xF2F8FAFD.toInt(), 0xF2E4EAF3.toInt())
        ).apply {
            cornerRadius = dp(24).toFloat()
            setStroke(dp(1), if (darkTheme) 0x44FFFFFF else 0x667185A0)
        }
        val head = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        if (icon >= 0) {
            val chip = FrameLayout(act).apply { background = Ui.glass(act, 18, 0x30) }
            chip.addView(Glyph(act, icon), FrameLayout.LayoutParams(dp(42), dp(42), Gravity.CENTER))
            head.addView(chip, LinearLayout.LayoutParams(dp(56), dp(56)).apply { rightMargin = dp(16) })
        }
        head.addView(TextView(act).apply {
            text = title
            setTextColor(if (darkTheme) Color.WHITE else 0xFF1D2736.toInt())
            textSize = 23f
            maxLines = 2
        })
        panel.addView(head)
        if (message != null) panel.addView(TextView(act).apply {
            text = message
            setTextColor(if (darkTheme) 0xFFB8BCC8.toInt() else 0xFF5C687A.toInt())
            textSize = 16f
            setPadding(0, dp(10), 0, 0)
        })
        buttons.orientation = LinearLayout.HORIZONTAL
        buttons.gravity = Gravity.END
    }

    /** A text box. */
    fun withInput(initial: String, hint: String, password: Boolean = false): TvDialog {
        val e = EditText(act).apply {
            setText(initial); setHint(hint); setSingleLine(true)
            setTextColor(if (darkTheme) Color.WHITE else 0xFF1D2736.toInt())
            setHintTextColor(if (darkTheme) 0xFF888C98.toInt() else 0xFF758196.toInt())
            textSize = 19f
            inputType = if (password) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD else InputType.TYPE_CLASS_TEXT
            setSelection(text.length)
            setPadding(dp(16), dp(10), dp(16), dp(10))
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(if (darkTheme) 0xFF15161B.toInt() else 0xFFE8EDF5.toInt())
                setStroke(dp(2), if (darkTheme) 0xFF5A5E6B.toInt() else 0xFF9AA8BB.toInt())
            }
        }
        input = e
        panel.addView(e, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
        return this
    }

    fun text(): String = input?.text?.toString() ?: ""

    /** Adds a button. The action runs, then the dialog closes. */
    fun button(label: String, primary: Boolean = false, action: () -> Unit = {}): TvDialog {
        val b = TextView(act).apply {
            text = label; textSize = 17f; gravity = Gravity.CENTER
            setPadding(dp(22), dp(11), dp(22), dp(11))
            isFocusable = true; isClickable = true; isFocusableInTouchMode = true
            fun paint(has: Boolean) {
                background = GradientDrawable().apply {
                    cornerRadius = dp(14).toFloat()
                    setColor(if (has) Color.WHITE else if (primary) 0xFF0A84FF.toInt() else if (darkTheme) 0x33FFFFFF else 0x228191A5)
                }
                setTextColor(if (has) 0xFF111111.toInt() else if (primary || darkTheme) Color.WHITE else 0xFF354257.toInt())
                animate().scaleX(if (has) 1.06f else 1f).scaleY(if (has) 1.06f else 1f).setDuration(120).start()
            }
            paint(false)
            setOnFocusChangeListener { _, has -> paint(has) }
            setOnClickListener { action(); dlg.dismiss() }   // action first: closing also fires the dismiss listener
        }
        buttons.addView(b, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(10) })
        first.add(b)
        return this
    }

    fun onDismiss(r: () -> Unit): TvDialog { dlg.setOnDismissListener { r() }; return this }
    fun dismiss() { if (dlg.isShowing) dlg.dismiss() }

    fun show(): TvDialog {
        panel.addView(buttons, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18) })
        dlg.setContentView(panel)
        dlg.window?.apply {
            // Cap width and leave a clear margin so this reads as a dialog, not another full screen.
            setLayout(minOf(dp(520), act.resources.displayMetrics.widthPixels - dp(96)), WindowManager.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.CENTER)
            setDimAmount(0.75f)
            if (input != null) setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        }
        dlg.show()
        (input ?: first.firstOrNull())?.requestFocus()
        return this
    }
}
