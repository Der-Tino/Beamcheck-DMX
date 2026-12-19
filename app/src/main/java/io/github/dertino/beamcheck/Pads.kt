package io.github.dertino.beamcheck

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.min

/**
 * One pad of the 4×4 sampler grid: a colour + dimmer for a choice of lamps.
 *
 * Modes: TOGGLE (tap on, tap off; mixes with other pads), FLASH (on while held),
 * EXCLUSIVE (like a scene: switches the other exclusive pads off; toggle pads stay on top).
 */
data class Pad(
    var used: Boolean = false,
    var name: String = "",
    var mode: Int = MODE_TOGGLE,
    var color: IntArray = intArrayOf(255, 255, 255, 0, 0, 0),
    var dimmer: Int = 255,
    var lamps: MutableSet<Int> = mutableSetOf(),   // lamp DMX addresses
) {
    fun deepCopy() = copy(color = color.copyOf(), lamps = lamps.toMutableSet())

    fun swatch(): Int = Lamp("", 1, "RGB").also { it.setColor(color); it.dimmer = dimmer }.swatch()

    fun toJson() = JSONObject().apply {
        put("used", used); put("name", name); put("mode", mode); put("dimmer", dimmer)
        put("color", JSONArray().apply { color.forEach { put(it) } })
        put("lamps", JSONArray().apply { lamps.forEach { put(it) } })
    }

    companion object {
        const val MODE_TOGGLE = 0
        const val MODE_FLASH = 1
        const val MODE_EXCLUSIVE = 2
        const val COUNT = 16

        fun fromJson(o: JSONObject) = Pad(
            used = o.optBoolean("used"),
            name = o.optString("name"),
            mode = o.optInt("mode").coerceIn(0, 2),
            color = IntArray(6) { o.optJSONArray("color")?.optInt(it) ?: 0 },
            dimmer = o.optInt("dimmer", 255).coerceIn(0, 255),
            lamps = o.optJSONArray("lamps")?.let { a -> (0 until a.length()).map { a.optInt(it) }.toMutableSet() } ?: mutableSetOf(),
        )

        fun listToJson(l: List<Pad>) = JSONArray().apply { l.forEach { put(it.toJson()) } }

        fun listFromJson(s: String?): MutableList<Pad> {
            val out = mutableListOf<Pad>()
            try {
                val a = JSONArray(s ?: "[]")
                for (i in 0 until a.length()) out.add(fromJson(a.getJSONObject(i)))
            } catch (_: Exception) {}
            while (out.size < COUNT) out.add(Pad())
            return out.take(COUNT).toMutableList()
        }
    }
}

/** 4×4 pad grid with multi-touch: several pads can be pressed and held at once. */
class PadGridView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {

    var pads: List<Pad> = emptyList()
    var active: BooleanArray = BooleanArray(Pad.COUNT)
    /** Program mode: empty pads show a "+" (outside it they are just dark). */
    var editMode = false

    /** A finger went down on a pad. */
    var onPress: ((Int) -> Unit)? = null
    /** That finger was lifted (or the touch was cancelled). */
    var onRelease: ((Int) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD }
    private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val r = RectF()

    private val pointerPad = HashMap<Int, Int>()

    private fun cell(i: Int): RectF {
        val gap = 6f * density
        val cw = (width - gap * 5) / 4f
        val ch = (height - gap * 5) / 4f
        val col = i % 4; val row = i / 4
        r.set(gap + col * (cw + gap), gap + row * (ch + gap), gap + col * (cw + gap) + cw, gap + row * (ch + gap) + ch)
        return r
    }

    private fun padAt(x: Float, y: Float): Int {
        for (i in 0 until Pad.COUNT) if (cell(i).contains(x, y)) return i
        return -1
    }

    override fun onDraw(c: Canvas) {
        val rad = 10f * density
        for (i in 0 until Pad.COUNT) {
            val pad = pads.getOrNull(i) ?: Pad()
            val on = active.getOrElse(i) { false }
            val cr = RectF(cell(i))
            val col = pad.swatch()
            if (!pad.used) {
                fill.color = 0xFF1C1C1C.toInt()
                c.drawRoundRect(cr, rad, rad, fill)
                stroke.strokeWidth = 1f * density; stroke.color = 0xFF333333.toInt()
                c.drawRoundRect(cr, rad, rad, stroke)
                if (editMode) {
                    small.textSize = 22f * density; small.color = 0xFF777777.toInt()
                    c.drawText("+", cr.centerX(), cr.centerY() + 8f * density, small)
                }
                continue
            }
            // unlit: a dark tint of the pad colour; lit: the colour itself with a bright rim
            fill.color = if (on) col else blend(col, 0xFF161616.toInt(), 0.78f)
            c.drawRoundRect(cr, rad, rad, fill)
            stroke.strokeWidth = (if (on) 3f else 1.5f) * density
            stroke.color = if (on) Color.WHITE else blend(col, 0xFF161616.toInt(), 0.45f)
            c.drawRoundRect(cr, rad, rad, stroke)
            val light = on && luminance(col) > 0.55f
            text.textSize = min(15f * density, cr.height() * 0.22f)
            text.color = if (light) Color.BLACK else Color.WHITE
            val label = pad.name.ifEmpty { "${i + 1}" }
            c.drawText(ellipsize(label, cr.width() - 10f * density), cr.centerX(), cr.centerY() + text.textSize * 0.35f, text)
            small.textSize = min(10f * density, cr.height() * 0.16f)
            small.color = if (light) 0x99000000.toInt() else 0x99FFFFFF.toInt()
            val tag = when (pad.mode) { Pad.MODE_FLASH -> "FLASH"; Pad.MODE_EXCLUSIVE -> "SCENE"; else -> "TOGGLE" }
            c.drawText(tag, cr.centerX(), cr.bottom - 6f * density, small)
        }
    }

    private fun ellipsize(s: String, w: Float): String {
        if (text.measureText(s) <= w) return s
        var t = s
        while (t.length > 1 && text.measureText("$t…") > w) t = t.dropLast(1)
        return "$t…"
    }

    private fun luminance(c: Int) = (0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)) / 255f

    private fun blend(a: Int, b: Int, t: Float) = Color.rgb(
        (Color.red(a) * (1 - t) + Color.red(b) * t).toInt(),
        (Color.green(a) * (1 - t) + Color.green(b) * t).toInt(),
        (Color.blue(a) * (1 - t) + Color.blue(b) * t).toInt(),
    )

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val idx = e.actionIndex
                val p = padAt(e.getX(idx), e.getY(idx))
                if (p >= 0) {
                    pointerPad[e.getPointerId(idx)] = p
                    if (editMode || pads.getOrNull(p)?.used == true) performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    onPress?.invoke(p)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP ->
                pointerPad.remove(e.getPointerId(e.actionIndex))?.let { onRelease?.invoke(it) }
            MotionEvent.ACTION_CANCEL -> {
                pointerPad.values.toList().forEach { onRelease?.invoke(it) }
                pointerPad.clear()
            }
        }
        return true
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(getDefaultSize(suggestedMinimumWidth, widthMeasureSpec), getDefaultSize(suggestedMinimumHeight, heightMeasureSpec))
    }
}
