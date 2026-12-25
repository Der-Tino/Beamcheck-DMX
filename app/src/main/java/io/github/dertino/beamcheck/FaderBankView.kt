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
import io.github.dertino.beamcheck.show.Keys
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

/** A block of faders on the Fader page: one fixture (its channels) or a run of free channels. */
class FaderGroup(var name: String, val channels: MutableList<Int>, val labels: MutableList<String>) {
    fun toJson() = JSONObject().apply {
        put("name", name); put("channels", JSONArray(channels)); put("labels", JSONArray(labels))
    }

    companion object {
        fun fromJson(o: JSONObject): FaderGroup {
            val ch = o.optJSONArray("channels")?.let { a -> MutableList(a.length()) { a.optInt(it) } } ?: ArrayList()
            val lb = o.optJSONArray("labels")?.let { a -> MutableList(a.length()) { a.optString(it) } } ?: ArrayList()
            while (lb.size < ch.size) lb.add("")
            val keep = ch.indices.filter { ch[it] in 1..512 }
            return FaderGroup(o.optString("name"), keep.map { ch[it] }.toMutableList(), keep.map { lb[it] }.toMutableList())
        }

        fun listToJson(l: List<FaderGroup>) = JSONArray().apply { l.forEach { put(it.toJson()) } }
        fun listFromJson(s: String?): MutableList<FaderGroup>? = try {
            if (s == null) null else { val a = JSONArray(s); MutableList(a.length()) { fromJson(a.getJSONObject(it)) } }
        } catch (_: Exception) { null }
    }
}

/**
 * The faders as on a DMX desk: short vertical faders in groups, the group name in a bar over its
 * faders, channel number and function above each fader, the value and a FLASH key below.
 * Wider than the screen: it sits in a horizontal scroll view.
 */
class FaderBankView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {
    private class Strip(val ch: Int, val label: String, val group: Int)

    var groups: List<FaderGroup> = emptyList()
        set(v) { field = v; rebuild() }
    /** All 512 values. */
    var values = IntArray(512)
    /** What the patch has on a channel (index = channel), used where a group has no label of its own. */
    var patchLabels: Array<String?> = arrayOfNulls(513)
        set(v) { field = v; rebuild() }
    var onChange: ((channel: Int, value: Int) -> Unit)? = null
    var onFlash: (() -> Unit)? = null
    /** Tap on a group bar / on a fader's top (number and function). */
    var onGroupTap: ((Int) -> Unit)? = null
    var onStripTap: ((group: Int, channel: Int) -> Unit)? = null

    private val flashed = HashSet<Int>()
    fun flashing(ch: Int) = ch in flashed

    private var strips: List<Strip> = emptyList()
    fun rebuild() {
        strips = groups.flatMapIndexed { gi, g ->
            g.channels.mapIndexed { k, ch ->
                val own = g.labels.getOrNull(k).orEmpty()
                Strip(ch, own.ifBlank { patchLabels.getOrNull(ch)?.substringAfter('\n').orEmpty() }, gi)
            }
        }
        requestLayout(); invalidate()
    }

    private val d = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }

    private val groupH get() = 28f * d
    private val top get() = groupH + 48f * d     // group bar, number, function
    private val flashH get() = 50f * d
    private val bottom get() = flashH + 34f * d  // value + flash key
    private val capH get() = 26f * d
    private val prefW get() = 78f * d
    private val maxW get() = 120f * d

    private val stripW: Float get() = if (strips.isEmpty()) prefW else (width.toFloat() / strips.size).coerceIn(prefW, maxW)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val want = (strips.size * prefW).toInt()
        val size = MeasureSpec.getSize(widthMeasureSpec)
        val w = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) maxOf(want, resources.displayMetrics.widthPixels / 2) else maxOf(size, want)
        setMeasuredDimension(w, MeasureSpec.getSize(heightMeasureSpec))
    }

    private fun trackTop() = top + capH / 2
    private fun trackBottom() = height - bottom - capH / 2

    override fun onDraw(c: Canvas) {
        if (strips.isEmpty()) {
            t.typeface = Typeface.DEFAULT; t.textSize = 15f * d; t.color = 0xFF8A919B.toInt()
            c.drawText(context.getString(R.string.fader_empty), width / 2f, height / 2f, t)
            return
        }
        val w = stripW
        // group bars
        var i0 = 0
        while (i0 < strips.size) {
            val g = strips[i0].group
            var i1 = i0
            while (i1 + 1 < strips.size && strips[i1 + 1].group == g) i1++
            val r = RectF(i0 * w + 2f * d, 0f, (i1 + 1) * w - 2f * d, groupH - 4f * d)
            p.shader = null
            p.color = if (g % 2 == 0) 0xFF3A3020.toInt() else 0xFF203038.toInt()
            c.drawRoundRect(r, 5f * d, 5f * d, p)
            p.style = Paint.Style.STROKE; p.strokeWidth = 1f * d; p.color = if (g % 2 == 0) 0xFFF0B53A.toInt() else 0xFF4FC8F0.toInt()
            c.drawRoundRect(r, 5f * d, 5f * d, p); p.style = Paint.Style.FILL
            t.typeface = Typeface.DEFAULT_BOLD; t.textSize = 13f * d; t.color = Color.WHITE
            c.drawText(fit(groups[g].name + "  ✎", r.width() - 8f * d), r.centerX(), r.centerY() + 4.5f * d, t)
            i0 = i1 + 1
        }
        for ((i, s) in strips.withIndex()) {
            val strip = RectF(i * w + 2f * d, groupH, (i + 1) * w - 2f * d, height.toFloat())
            val v = values[s.ch - 1]
            val fl = s.ch in flashed
            p.shader = null
            p.color = 0xFF17191D.toInt()
            c.drawRoundRect(strip, 6f * d, 6f * d, p)
            p.style = Paint.Style.STROKE; p.strokeWidth = 1f * d; p.color = 0xFF3A414B.toInt()
            c.drawRoundRect(strip, 6f * d, 6f * d, p)
            p.style = Paint.Style.FILL
            // channel number and function, the function in its colour (red, green, blue …)
            t.typeface = Typeface.DEFAULT_BOLD; t.textSize = 17f * d; t.color = Color.WHITE
            c.drawText(s.ch.toString(), strip.centerX(), groupH + 21f * d, t)
            t.textSize = 12f * d; t.color = labelColor(s.label)
            c.drawText(fit(s.label.ifBlank { "–" }, strip.width() - 4f * d), strip.centerX(), groupH + 39f * d, t)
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
                p.color = levelColor(s.label)
                c.drawRoundRect(cx - 2f * d, y, cx + 2f * d, tb, 2f * d, 2f * d, p)
            }
            p.color = 0xFF6A727D.toInt()
            for (m in 0..10) {
                val my = tb - (tb - tt) * m / 10f
                val len = if (m % 5 == 0) 9f * d else 5f * d
                c.drawRect(cx - 9f * d - len, my - 0.5f * d, cx - 9f * d, my + 0.5f * d, p)
            }
            // desk cap: light grey, ridged, a black line across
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
            t.typeface = Typeface.DEFAULT_BOLD; t.textSize = 18f * d
            t.color = if (fl) 0xFFF0B53A.toInt() else if (v > 0) Color.WHITE else 0xFF6A727D.toInt()
            c.drawText(if (fl) "255" else v.toString(), cx, height - flashH - 10f * d, t)
            // flash key: hold = full
            val fk = RectF(strip.left, height - flashH - 2f * d, strip.right, height.toFloat() - 2f * d)
            Keys.paint(c, fk, d, if (fl) 0xFFF0B53A.toInt() else null, chosen = fl, radiusDp = 6f, inset = 4f, glow = 3f)
            t.textSize = 13f * d; t.color = if (fl) 0xFF141414.toInt() else 0xFFE6E8EB.toInt()
            c.drawText("FLASH", cx, fk.centerY() + 4.5f * d, t)
        }
    }

    private fun labelColor(l: String): Int = when (l.lowercase().substringBefore(' ')) {
        "red", "rot" -> 0xFFFF6B6B.toInt()
        "green", "grün" -> 0xFF7CE07C.toInt()
        "blue", "blau" -> 0xFF6FA8FF.toInt()
        "white", "weiß", "weiss" -> 0xFFFFFFFF.toInt()
        "amber" -> 0xFFFFB347.toInt()
        "uv" -> 0xFFB58AFF.toInt()
        "" -> 0xFF5C626B.toInt()
        else -> 0xFFF0B53A.toInt()
    }

    private fun levelColor(l: String): Int = when (val c = labelColor(l)) {
        0xFF5C626B.toInt(), 0xFFF0B53A.toInt(), 0xFFFFFFFF.toInt() -> 0xFFF0B53A.toInt()
        else -> c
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
        if (strips.isEmpty()) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val id = e.getPointerId(e.actionIndex)
                val x = e.getX(e.actionIndex); val y = e.getY(e.actionIndex)
                val i = (x / stripW).toInt()
                if (i !in strips.indices) return true
                val s = strips[i]
                when {
                    y < groupH -> { if (e.actionMasked == MotionEvent.ACTION_DOWN) onGroupTap?.invoke(s.group); return true }
                    y < top - 4f * d -> { if (e.actionMasked == MotionEvent.ACTION_DOWN) onStripTap?.invoke(s.group, s.ch); return true }
                    y >= height - flashH - 4f * d -> {
                        parent?.requestDisallowInterceptTouchEvent(true)
                        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        flashBy[id] = s.ch; flashed.add(s.ch); onFlash?.invoke(); invalidate()
                    }
                    else -> {
                        parent?.requestDisallowInterceptTouchEvent(true)
                        grab[id] = i
                        set(i, y)
                    }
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
        val ch = strips.getOrNull(i)?.ch ?: return
        val tt = trackTop(); val tb = trackBottom()
        val v = ((tb - y) / (tb - tt) * 255f).roundToInt().coerceIn(0, 255)
        if (values[ch - 1] != v) {
            values[ch - 1] = v
            onChange?.invoke(ch, v)
            invalidate()
        }
    }
}
