package io.github.dertino.beamcheck.show

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.LinearGradient
import android.graphics.RectF
import android.graphics.Shader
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
        // the playing pad last, so its glow lies over the neighbours' wells
        val order = (0 until cols * rows).filter { it != active } + listOf(active).filter { it in 0 until cols * rows }
        for (i in order) {
            cell(i, r)
            val it = items.getOrNull(i)
            val on = i == active
            if (it == null || !it.used) {
                // empty slot: unlit rubber pad
                Keys.paint(c, r, d, null, radiusDp = 10f, inset = 3f, glow = 0f)
                if (recording || editing) {
                    text.textSize = min(24f * d, r.height() * 0.35f); text.color = if (recording) 0xFFD04848.toInt() else 0xFF6A7079.toInt()
                    c.drawText(if (recording) "●" else "+", r.centerX(), r.centerY() + text.textSize * 0.35f, text)
                }
                continue
            }
            val col = ShowEngine.display(it.color)
            // stored: its colour at base brightness; playing: bright, light rim, glowing
            Keys.paint(c, r, d, if ((col and 0xFFFFFF) == 0) null else col, chosen = on, radiusDp = 10f, inset = 3f, glow = 9f)
            if (recording) {
                stroke.strokeWidth = 2f * d; stroke.color = 0xFFE04040.toInt()
                c.drawRoundRect(r, 12f * d, 12f * d, stroke)
            }
            val inner = RectF(r.left + 4f * d, r.top + 4f * d, r.right - 4f * d, r.bottom - 4f * d)
            drawLabel(c, it.label, inner, if (on) Keys.DARK_INK else Color.WHITE)
        }
    }

    /** Biggest size at which [s] fits [box] in at most three lines, centred. */
    private fun drawLabel(c: Canvas, s: String, box: RectF, ink: Int) {
        val pad = 6f * d
        val w = box.width() - 2 * pad
        val h = box.height() - 2 * pad
        var size = min(30f * d, h * 0.42f)
        var lines = listOf(s)
        while (size > 9f * d) {
            text.textSize = size
            lines = wrap(s, w)
            if (lines.size <= 3 && lines.size * size * 1.12f <= h && lines.all { text.measureText(it) <= w }) break
            size -= 1f * d
        }
        text.textSize = size
        if (lines.size > 3) lines = lines.take(3)
        text.color = ink
        val lh = size * 1.12f
        var y = box.centerY() - lh * (lines.size - 1) / 2f + size * 0.35f
        if (ink == Color.WHITE) text.setShadowLayer(2f * d, 0f, 1f * d, 0x99000000.toInt()) else text.clearShadowLayer()
        for (ln in lines) { c.drawText(ellipsize(ln, w), box.centerX(), y, text); y += lh }
        text.clearShadowLayer()
    }

    private fun wrap(s: String, w: Float): List<String> {
        val out = ArrayList<String>()
        var cur = ""
        for (word in s.split(' ').filter { it.isNotEmpty() }) {
            val t = if (cur.isEmpty()) word else "$cur $word"
            if (text.measureText(t) <= w || cur.isEmpty()) cur = t else { out.add(cur); cur = word }
        }
        if (cur.isNotEmpty()) out.add(cur)
        return out.ifEmpty { listOf(s) }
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

    var onLongTap: ((Int) -> Unit)? = null
    private var downCell = -1
    private var longFired = false
    private val longPress = Runnable {
        if (downCell >= 0) { longFired = true; performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); onLongTap?.invoke(downCell) }
    }

    private fun cellAt(x: Float, y: Float): Int {
        val r = RectF()
        for (i in 0 until cols * rows) if (cell(i, r).contains(x, y)) return i
        return -1
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!editing) {
            // live: fire on touch down, no waiting
            if (e.actionMasked == MotionEvent.ACTION_DOWN || e.actionMasked == MotionEvent.ACTION_POINTER_DOWN) {
                val i = cellAt(e.getX(e.actionIndex), e.getY(e.actionIndex))
                if (i >= 0) { performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY); onTap?.invoke(i) }
            }
            return true
        }
        // edit: tap on release, hold = menu
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downCell = cellAt(e.x, e.y); longFired = false
                if (downCell >= 0) postDelayed(longPress, 500)
            }
            MotionEvent.ACTION_MOVE -> if (downCell >= 0 && cellAt(e.x, e.y) != downCell) { removeCallbacks(longPress); downCell = -1 }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPress)
                if (downCell >= 0 && !longFired) { performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY); onTap?.invoke(downCell) }
                downCell = -1
            }
            MotionEvent.ACTION_CANCEL -> { removeCallbacks(longPress); downCell = -1 }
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
