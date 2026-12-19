package io.github.dertino.beamcheck.show

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import kotlin.math.min

/** N×N scene pads, Wolfmix style: big, coloured, the running scene lit. */
class SceneGridView(ctx: Context) : View(ctx) {
    class Item(val label: String, val color: Int, val used: Boolean)

    var cols = 4
    var rows = 4
    var items: List<Item> = emptyList()
    var active = -1
    var recording = false
    var editing = false
    var onTap: ((Int) -> Unit)? = null

    private val d = resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD }

    private fun cell(i: Int, r: RectF): RectF {
        val gap = 5f * d
        val cw = (width - gap * (cols + 1)) / cols
        val ch = (height - gap * (rows + 1)) / rows
        val c = i % cols; val rr = i / cols
        r.set(gap + c * (cw + gap), gap + rr * (ch + gap), gap + c * (cw + gap) + cw, gap + rr * (ch + gap) + ch)
        return r
    }

    override fun onDraw(c: Canvas) {
        val r = RectF()
        val rad = 8f * d
        for (i in 0 until cols * rows) {
            cell(i, r)
            val it = items.getOrNull(i)
            val on = i == active
            if (it == null || !it.used) {
                fill.color = 0xFF1A1A1A.toInt()
                c.drawRoundRect(r, rad, rad, fill)
                stroke.strokeWidth = 1f * d
                stroke.color = if (recording) 0xFFB03030.toInt() else 0xFF303030.toInt()
                c.drawRoundRect(r, rad, rad, stroke)
                if (recording || editing) {
                    text.textSize = min(22f * d, r.height() * 0.35f); text.color = 0xFF666666.toInt()
                    c.drawText(if (recording) "●" else "+", r.centerX(), r.centerY() + text.textSize * 0.35f, text)
                }
                continue
            }
            val col = ShowEngine.display(it.color)
            fill.color = if (on) col else blend(col, 0xFF141414.toInt(), 0.72f)
            c.drawRoundRect(r, rad, rad, fill)
            stroke.strokeWidth = (if (on) 3f else 1.5f) * d
            stroke.color = when {
                recording -> 0xFFE04040.toInt()
                on -> Color.WHITE
                else -> blend(col, 0xFF141414.toInt(), 0.4f)
            }
            c.drawRoundRect(r, rad, rad, stroke)
            text.textSize = min(14f * d, r.height() * 0.2f)
            text.color = if (on && lum(col) > 0.55f) Color.BLACK else Color.WHITE
            c.drawText(ellipsize(it.label, r.width() - 8f * d), r.centerX(), r.centerY() + text.textSize * 0.35f, text)
        }
    }

    private fun ellipsize(s: String, w: Float): String {
        if (text.measureText(s) <= w) return s
        var t = s
        while (t.length > 1 && text.measureText("$t…") > w) t = t.dropLast(1)
        return "$t…"
    }

    private fun lum(c: Int) = (0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)) / 255f
    private fun blend(a: Int, b: Int, t: Float) = Color.rgb(
        (Color.red(a) * (1 - t) + Color.red(b) * t).toInt(), (Color.green(a) * (1 - t) + Color.green(b) * t).toInt(),
        (Color.blue(a) * (1 - t) + Color.blue(b) * t).toInt())

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN || e.actionMasked == MotionEvent.ACTION_POINTER_DOWN) {
            val r = RectF()
            val x = e.getX(e.actionIndex); val y = e.getY(e.actionIndex)
            for (i in 0 until cols * rows) if (cell(i, r).contains(x, y)) {
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                onTap?.invoke(i)
                break
            }
        }
        return true
    }
}

/** Position pad for pan/tilt. */
class XYPadView(ctx: Context) : View(ctx) {
    var px = 0.5f
    var py = 0.5f
    var onChange: ((Float, Float) -> Unit)? = null
    private val d = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(c: Canvas) {
        p.style = Paint.Style.FILL; p.color = 0xFF1A1A1A.toInt()
        c.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), 8f * d, 8f * d, p)
        p.color = 0xFF333333.toInt(); p.strokeWidth = 1f * d
        c.drawLine(width / 2f, 0f, width / 2f, height.toFloat(), p)
        c.drawLine(0f, height / 2f, width.toFloat(), height / 2f, p)
        p.color = 0xFFFFB300.toInt()
        c.drawCircle(px * width, (1f - py) * height, 9f * d, p)
        p.textSize = 11f * d; p.color = 0xFF777777.toInt()
        c.drawText("PAN ↔  TILT ↕", 8f * d, height - 8f * d, p)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        parent?.requestDisallowInterceptTouchEvent(true)
        px = (e.x / width).coerceIn(0f, 1f)
        py = 1f - (e.y / height).coerceIn(0f, 1f)
        invalidate()
        onChange?.invoke(px, py)
        return true
    }
}
