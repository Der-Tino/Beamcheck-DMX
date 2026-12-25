package io.github.dertino.beamcheck

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import kotlin.math.roundToInt

/**
 * A bank of short vertical faders like on a DMX desk: channel number on top, what the patch has on
 * that channel below it, the fader with a desk cap, the value underneath. Several fingers at once.
 */
class FaderBankView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {
    /** First channel shown (1-based). */
    var start = 1
        set(v) { field = v.coerceIn(1, 512); invalidate() }
    var count = 8
        set(v) { field = v.coerceIn(1, 32); invalidate() }
    /** All 512 values; the view shows [start] … [start] + [count] − 1. */
    var values = IntArray(512)
    /** Patch info per channel (1-based index into a 513 array): "PAR left 1\nRed" … */
    var labels: Array<String?> = arrayOfNulls(513)
    var onChange: ((channel: Int, value: Int) -> Unit)? = null
    /** Flash keys held down (channels, 1-based): the channel goes to full while held. */
    private val flashed = HashSet<Int>()
    var onFlash: (() -> Unit)? = null
    fun flashing(ch: Int) = ch in flashed

    private val d = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val strip = RectF()

    private val top get() = 46f * d     // number + label
    private val bottom get() = 84f * d  // value + flash key
    private val flashH get() = 50f * d
    private val capH get() = 26f * d

    private fun stripRect(i: Int, r: RectF): RectF {
        val w = width.toFloat() / count
        r.set(i * w + 2f * d, 0f, (i + 1) * w - 2f * d, height.toFloat())
        return r
    }

    private fun trackTop() = top + capH / 2
    private fun trackBottom() = height - bottom - capH / 2

    override fun onDraw(c: Canvas) {
        for (i in 0 until count) {
            val ch = start + i
            stripRect(i, strip)
            if (ch > 512) continue
            val v = values[ch - 1]
            // strip panel
            p.shader = null
            p.color = 0xFF17191D.toInt()
            c.drawRoundRect(strip, 6f * d, 6f * d, p)
            p.style = Paint.Style.STROKE; p.strokeWidth = 1f * d; p.color = 0xFF3A414B.toInt()
            c.drawRoundRect(strip, 6f * d, 6f * d, p)
            p.style = Paint.Style.FILL
            // channel number and patch label
            t.typeface = Typeface.DEFAULT_BOLD; t.textSize = 16f * d; t.color = Color.WHITE
            c.drawText(ch.toString(), strip.centerX(), 19f * d, t)
            val lab = labels.getOrNull(ch)
            t.typeface = Typeface.DEFAULT; t.textSize = 10.5f * d; t.color = if (lab != null) 0xFFF0B53A.toInt() else 0xFF5C626B.toInt()
            val lines = (lab ?: "–").split('\n')
            for ((k, ln) in lines.take(2).withIndex()) c.drawText(fit(ln, strip.width() - 4f * d), strip.centerX(), 31f * d + k * 11f * d, t)
            // groove with level fill
            val tt = trackTop(); val tb = trackBottom()
            val cx = strip.centerX()
            p.color = 0xFF000000.toInt()
            c.drawRoundRect(cx - 3.5f * d, tt, cx + 3.5f * d, tb, 3.5f * d, 3.5f * d, p)
            p.style = Paint.Style.STROKE; p.strokeWidth = 1f * d; p.color = 0xFF4A515B.toInt()
            c.drawRoundRect(cx - 3.5f * d, tt, cx + 3.5f * d, tb, 3.5f * d, 3.5f * d, p)
            p.style = Paint.Style.FILL
            val y = tb - (tb - tt) * v / 255f
            if (v > 0) {
                p.color = 0xFFF0B53A.toInt()
                c.drawRoundRect(cx - 2f * d, y, cx + 2f * d, tb, 2f * d, 2f * d, p)
            }
            // scale marks
            p.color = 0xFF6A727D.toInt()
            for (m in 0..10) {
                val my = tb - (tb - tt) * m / 10f
                val len = if (m % 5 == 0) 9f * d else 5f * d
                c.drawRect(cx - 9f * d - len, my - 0.5f * d, cx - 9f * d, my + 0.5f * d, p)
            }
            // desk cap: light grey, ridged, a black line across – stands out from the dark strip
            val cw = minOf(strip.width() * 0.7f, 46f * d)
            val cap = RectF(cx - cw / 2, y - capH / 2, cx + cw / 2, y + capH / 2)
            p.color = 0xCC000000.toInt()
            c.drawRoundRect(RectF(cap.left - 1f * d, cap.top + 1f * d, cap.right + 1f * d, cap.bottom + 3.5f * d), 4f * d, 4f * d, p)
            p.shader = LinearGradient(0f, cap.top, 0f, cap.bottom,
                intArrayOf(0xFFF2F4F6.toInt(), 0xFFC4C9CF.toInt(), 0xFF9CA3AB.toInt(), 0xFFD9DDE1.toInt()), floatArrayOf(0f, 0.45f, 0.55f, 1f), Shader.TileMode.CLAMP)
            c.drawRoundRect(cap, 4f * d, 4f * d, p)
            p.shader = null
            p.color = 0x33000000
            for (g in listOf(-0.32f, -0.2f, 0.2f, 0.32f)) c.drawRect(cap.left + 3f * d, y + capH * g - 0.5f * d, cap.right - 3f * d, y + capH * g + 0.5f * d, p)
            p.color = 0xFF111111.toInt()
            c.drawRect(cap.left + 2f * d, y - 1.2f * d, cap.right - 2f * d, y + 1.2f * d, p)
            // value
            val fl = ch in flashed
            t.typeface = Typeface.DEFAULT_BOLD; t.textSize = 18f * d
            t.color = if (fl) 0xFFF0B53A.toInt() else if (v > 0) Color.WHITE else 0xFF6A727D.toInt()
            c.drawText(if (fl) "255" else v.toString(), cx, height - flashH - 10f * d, t)
            // flash key: hold = full
            val fk = RectF(strip.left, height - flashH - 2f * d, strip.right, height.toFloat() - 2f * d)
            io.github.dertino.beamcheck.show.Keys.paint(c, fk, d, if (fl) 0xFFF0B53A.toInt() else null, chosen = fl, radiusDp = 6f, inset = 4f, glow = 3f)
            t.textSize = 13f * d; t.color = if (fl) 0xFF141414.toInt() else 0xFFE6E8EB.toInt()
            c.drawText("FLASH", cx, fk.centerY() + 4.5f * d, t)
        }
    }

    private fun fit(s: String, w: Float): String {
        if (t.measureText(s) <= w) return s
        var x = s
        while (x.length > 1 && t.measureText("$x…") > w) x = x.dropLast(1)
        return "$x…"
    }

    private val grab = HashMap<Int, Int>()    // pointer → strip (fader)
    private val flashBy = HashMap<Int, Int>() // pointer → channel (flash key)

    override fun onTouchEvent(e: MotionEvent): Boolean {
        parent?.requestDisallowInterceptTouchEvent(true)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val id = e.getPointerId(e.actionIndex)
                val i = (e.getX(e.actionIndex) / (width.toFloat() / count)).toInt().coerceIn(0, count - 1)
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                if (e.getY(e.actionIndex) >= height - flashH - 4f * d) {
                    val ch = start + i
                    if (ch <= 512) { flashBy[id] = ch; flashed.add(ch); onFlash?.invoke(); invalidate() }
                } else {
                    grab[id] = i
                    set(i, e.getY(e.actionIndex))
                }
            }
            MotionEvent.ACTION_MOVE -> for (k in 0 until e.pointerCount) grab[e.getPointerId(k)]?.let { set(it, e.getY(k)) }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                grab.clear()
                if (flashBy.isNotEmpty() || flashed.isNotEmpty()) { flashBy.clear(); flashed.clear(); onFlash?.invoke(); invalidate() }
            }
            MotionEvent.ACTION_POINTER_UP -> {
                val id = e.getPointerId(e.actionIndex)
                grab.remove(id)
                flashBy.remove(id)?.let { ch -> if (ch !in flashBy.values) flashed.remove(ch); onFlash?.invoke(); invalidate() }
            }
        }
        return true
    }

    private fun set(i: Int, y: Float) {
        val ch = start + i
        if (ch > 512) return
        val tt = trackTop(); val tb = trackBottom()
        val v = ((tb - y) / (tb - tt) * 255f).roundToInt().coerceIn(0, 255)
        if (values[ch - 1] != v) {
            values[ch - 1] = v
            onChange?.invoke(ch, v)
            invalidate()
        }
    }
}
