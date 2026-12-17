package com.mb.airplay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View

/** Small line icons drawn in code (no image files), in the same style as the launcher's icons. */
class Glyph(c: Context, private val kind: Int) : View(c) {
    // Use a deep neutral symbol on frosted Light surfaces and a softened white symbol in Dark mode.
    var ink: Int = if (Prefs.dark(c)) 0xD9FFFFFF.toInt() else 0xFF33445A.toInt()
        set(v) { field = v; invalidate() }

    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; strokeJoin = Paint.Join.ROUND }

    override fun onDraw(cv: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val cx = w / 2; val cy = h / 2
        val s = minOf(w, h) * 0.36f
        val sw = minOf(w, h) * 0.085f
        line.color = ink; line.strokeWidth = sw
        fill.color = ink; fill.strokeWidth = sw * 0.6f
        val r = RectF()
        when (kind) {
            AIRPLAY -> {
                r.set(cx - s, cy - 0.9f * s, cx + s, cy + 0.4f * s)
                cv.drawRoundRect(r, 0.16f * s, 0.16f * s, line)
                val p = Path()
                p.moveTo(cx, cy + 0.1f * s); p.lineTo(cx + 0.62f * s, cy + 0.95f * s); p.lineTo(cx - 0.62f * s, cy + 0.95f * s); p.close()
                cv.drawPath(p, fill)
            }
            GEAR -> {
                val teeth = Paint(line).apply { strokeWidth = sw * 1.8f; strokeCap = Paint.Cap.ROUND }
                for (i in 0 until 8) {
                    cv.save(); cv.rotate(i * 45f, cx, cy)
                    cv.drawLine(cx, cy - 0.78f * s, cx, cy - 1.0f * s, teeth)
                    cv.restore()
                }
                cv.drawCircle(cx, cy, 0.6f * s, line)
                cv.drawCircle(cx, cy, 0.2f * s, line)
            }
            LOCK -> {
                r.set(cx - 0.75f * s, cy - 0.05f * s, cx + 0.75f * s, cy + 0.9f * s)
                cv.drawRoundRect(r, 0.2f * s, 0.2f * s, line)
                r.set(cx - 0.45f * s, cy - 0.95f * s, cx + 0.45f * s, cy - 0.05f * s)
                cv.drawArc(r, 180f, 180f, false, line)
                cv.drawLine(cx - 0.45f * s, cy - 0.5f * s, cx - 0.45f * s, cy - 0.05f * s, line)
                cv.drawLine(cx + 0.45f * s, cy - 0.5f * s, cx + 0.45f * s, cy - 0.05f * s, line)
                cv.drawCircle(cx, cy + 0.42f * s, 0.11f * s, fill)
            }
            SHIELD -> {
                val p = Path()
                p.moveTo(cx, cy - s)
                p.lineTo(cx + 0.85f * s, cy - 0.6f * s); p.lineTo(cx + 0.85f * s, cy + 0.1f * s)
                p.cubicTo(cx + 0.85f * s, cy + 0.6f * s, cx + 0.4f * s, cy + 0.85f * s, cx, cy + s)
                p.cubicTo(cx - 0.4f * s, cy + 0.85f * s, cx - 0.85f * s, cy + 0.6f * s, cx - 0.85f * s, cy + 0.1f * s)
                p.lineTo(cx - 0.85f * s, cy - 0.6f * s); p.close()
                cv.drawPath(p, line)
                val t = Path()
                t.moveTo(cx - 0.4f * s, cy + 0.05f * s); t.lineTo(cx - 0.1f * s, cy + 0.38f * s); t.lineTo(cx + 0.46f * s, cy - 0.3f * s)
                cv.drawPath(t, line)
            }
            PHONE -> {
                r.set(cx - 0.52f * s, cy - s, cx + 0.52f * s, cy + s)
                cv.drawRoundRect(r, 0.2f * s, 0.2f * s, line)
                cv.drawLine(cx - 0.16f * s, cy + 0.7f * s, cx + 0.16f * s, cy + 0.7f * s, line)
            }
            TV -> {
                r.set(cx - s, cy - 0.78f * s, cx + s, cy + 0.45f * s)
                cv.drawRoundRect(r, 0.16f * s, 0.16f * s, line)
                cv.drawLine(cx - 0.45f * s, cy + 0.88f * s, cx + 0.45f * s, cy + 0.88f * s, line)
                cv.drawLine(cx, cy + 0.45f * s, cx, cy + 0.88f * s, line)
            }
            MOON -> {
                val outer = Path().apply { addCircle(cx, cy, s, Path.Direction.CW) }
                val cut = Path().apply { addCircle(cx + 0.5f * s, cy - 0.35f * s, 0.8f * s, Path.Direction.CW) }
                outer.op(cut, Path.Op.DIFFERENCE)
                cv.drawPath(outer, line)
            }
            DEVICES -> {
                r.set(cx - 1.0f * s, cy - 0.7f * s, cx + 0.45f * s, cy + 0.45f * s)
                cv.drawRoundRect(r, 0.14f * s, 0.14f * s, line)
                r.set(cx + 0.5f * s, cy - 0.15f * s, cx + 1.0f * s, cy + 0.8f * s)
                cv.drawRoundRect(r, 0.12f * s, 0.12f * s, line)
                cv.drawLine(cx - 0.6f * s, cy + 0.85f * s, cx - 0.1f * s, cy + 0.85f * s, line)
            }
        }
    }

    companion object {
        const val AIRPLAY = 0; const val GEAR = 1; const val LOCK = 2; const val SHIELD = 3
        const val PHONE = 4; const val TV = 5; const val DEVICES = 6; const val MOON = 7
    }
}
