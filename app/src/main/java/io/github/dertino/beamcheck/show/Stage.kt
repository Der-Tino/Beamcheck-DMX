package io.github.dertino.beamcheck.show

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.min

/** What a fixture shows for given DMX values – port of the plugin's preview.rs. */
object Preview {
    class Result(val rgb: Int, val emits: Boolean, val lit: Boolean, val strobing: Boolean)

    private fun blinkOn(hz: Float, random: Boolean, t: Double): Boolean {
        if (hz <= 0f) return true
        val x = t * hz
        val idx = floor(x).toLong()
        val phase = x - floor(x)
        if (!random) return phase < 0.5
        val h = idx * 6364136223846793005L + 1442695040888963407L
        return (h ushr 33) % 3 == 0L && phase < 0.5
    }

    fun compute(f: PatchedFixture, frame: ByteArray?, t: Double): Result {
        val add = FloatArray(3); var hasAdd = false
        val cmy = FloatArray(3); var hasCmy = false
        var wheel: FloatArray? = null
        var dim = 1f; var hasDim = false
        var closed = false; var blinkHz = 0f; var blinkRandom = false
        for ((i, ch) in f.channels.withIndex()) {
            val v = frame?.getOrNull(f.address - 1 + i)?.toInt()?.and(0xFF) ?: 0
            val x = v.toFloat()
            fun a(r: Float, g: Float, b: Float) { add[0] += r * x; add[1] += g * x; add[2] += b * x; hasAdd = true }
            when (ch.kind) {
                ChanKind.RED -> a(1f, 0f, 0f)
                ChanKind.GREEN -> a(0f, 1f, 0f)
                ChanKind.BLUE -> a(0f, 0f, 1f)
                ChanKind.WHITE -> a(1f, 1f, 1f)
                ChanKind.AMBER -> a(1f, 0.75f, 0f)
                ChanKind.UV -> a(0.35f, 0f, 0.9f)
                ChanKind.LIME -> a(0.6f, 1f, 0f)
                ChanKind.INDIGO -> a(0.3f, 0f, 0.6f)
                ChanKind.CYAN -> { cmy[0] = x; hasCmy = true }
                ChanKind.MAGENTA -> { cmy[1] = x; hasCmy = true }
                ChanKind.YELLOW -> { cmy[2] = x; hasCmy = true }
                ChanKind.COLOR_WHEEL, ChanKind.COLOR_MACRO -> (ch.capAt(v)?.effect as? Effect.Color)?.let { e ->
                    val c = floatArrayOf(ShowEngine.r(e.c).toFloat(), ShowEngine.g(e.c).toFloat(), ShowEngine.bl(e.c).toFloat())
                    e.c2?.let { c2 -> c[0] = (c[0] + ShowEngine.r(c2)) / 2f; c[1] = (c[1] + ShowEngine.g(c2)) / 2f; c[2] = (c[2] + ShowEngine.bl(c2)) / 2f }
                    wheel = c
                }
                ChanKind.DIMMER -> { dim *= x / 255f; hasDim = true }
                ChanKind.SHUTTER -> when (val e = ch.capAt(v)?.effect) {
                    Effect.Closed -> closed = true
                    is Effect.Strobe -> { val hz = ch.capAt(v)?.strobeHz(v) ?: 0f; if (hz >= blinkHz) { blinkHz = hz; blinkRandom = e.random } }
                    else -> {}
                }
                else -> {}
            }
        }
        val emits = hasAdd || hasCmy || wheel != null || hasDim
        val addDark = add.all { it <= 0f }
        val base = when {
            hasAdd && !(addDark && wheel != null) -> add
            hasCmy -> floatArrayOf(255f - cmy[0], 255f - cmy[1], 255f - cmy[2])
            else -> floatArrayOf(255f, 255f, 255f)
        }
        wheel?.let { w -> for (k in 0..2) base[k] = base[k] * w[k] / 255f }
        val rgb = IntArray(3) { (base[it] * dim).coerceIn(0f, 255f).toInt() }
        val strobing = !closed && blinkHz > 0f
        val open = !closed && (!strobing || blinkOn(blinkHz, blinkRandom, t))
        val lit = emits && open && rgb.any { it > 0 }
        return Result(Color.rgb(rgb[0], rgb[1], rgb[2]), emits, lit, strobing)
    }
}

/**
 * Stage: every fixture as a glowing dot, showing what it outputs right now. Tap = select it
 * for the colour/dimmer/move pages; in arrange mode drag fixtures to where they hang.
 */
class StageView(ctx: Context) : View(ctx) {
    var fixtures: List<PatchedFixture> = emptyList()
    var frames: () -> Map<Int, ByteArray> = { emptyMap() }
    /** name → position 0..1 */
    val pos = HashMap<String, Pair<Float, Float>>()
    var selected: Set<String> = emptySet()
    var arranging = false
    var onTap: ((String) -> Unit)? = null
    var onMoved: (() -> Unit)? = null

    private val d = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; textSize = 10f * d; color = 0xFFAAAAAA.toInt() }
    private var dragging: String? = null
    private var downX = 0f; private var downY = 0f; private var moved = false
    /** Lamps moved together (all chosen ones when you drag a chosen lamp), with where they started. */
    private var dragSet: Map<String, Pair<Float, Float>> = emptyMap()

    private val ticker = object : Runnable {
        override fun run() { invalidate(); if (isAttachedToWindow && visibility == VISIBLE) postDelayed(this, 40) }
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); post(ticker) }
    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE) { removeCallbacks(ticker); post(ticker) }
    }

    /** Patch lines as rows, devices of a line side by side. */
    fun defaultLayout() {
        val lines = fixtures.map { it.entry }.distinct()
        for (f in fixtures) {
            if (pos.containsKey(f.name)) continue
            val row = lines.indexOf(f.entry)
            val same = fixtures.filter { it.entry == f.entry }
            val col = same.indexOf(f)
            pos[f.name] = ((col + 1f) / (same.size + 1f)) to ((row + 1f) / (lines.size + 1f))
        }
    }

    private fun radius(): Float {
        val n = fixtures.size.coerceAtLeast(1)
        return min(28f * d, min(width, height) / (kotlin.math.sqrt(n.toFloat()) * 3.2f)).coerceAtLeast(9f * d)
    }

    override fun onDraw(c: Canvas) {
        p.shader = null; p.style = Paint.Style.FILL; p.color = 0xFF121212.toInt()
        c.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), 8f * d, 8f * d, p)
        // stage edge at the bottom: the audience side
        p.color = 0xFF2A2A2A.toInt()
        c.drawRect(0f, height - 4f * d, width.toFloat(), height.toFloat(), p)
        val fr = frames()
        val t = SystemClock.elapsedRealtime() / 1000.0
        val r = radius()
        for (f in fixtures) {
            val (px, py) = pos[f.name] ?: continue
            val x = px * width; val y = py * height
            val pv = Preview.compute(f, fr[f.universe], t)
            if (pv.lit) {
                p.shader = RadialGradient(x, y, r * 2.2f, intArrayOf((pv.rgb and 0xFFFFFF) or 0x90000000.toInt(), 0), null, Shader.TileMode.CLAMP)
                c.drawCircle(x, y, r * 2.2f, p)
                p.shader = null
            }
            p.style = Paint.Style.FILL
            p.color = if (pv.lit) pv.rgb else 0xFF2C2C2C.toInt()
            c.drawCircle(x, y, r, p)
            p.style = Paint.Style.STROKE
            p.strokeWidth = (if (f.name in selected) 3f else 1f) * d
            p.color = when {
                f.name in selected -> 0xFFFFB300.toInt()
                arranging -> 0xFF4090FF.toInt()
                else -> 0xFF505050.toInt()
            }
            c.drawCircle(x, y, r, p)
            if (f.canMove) { p.strokeWidth = 1f * d; c.drawCircle(x, y, r * 0.55f, p) }
            p.style = Paint.Style.FILL
            text.typeface = if (f.name in selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            c.drawText(f.name, x, y + r + 12f * d, text)
        }
        if (fixtures.isEmpty()) {
            text.textSize = 13f * d
            c.drawText(tr("Noch keine Geräte gepatcht", "No fixtures patched yet"), width / 2f, height / 2f, text)
            text.textSize = 10f * d
        }
    }

    private fun hit(x: Float, y: Float): String? {
        val r = radius() * 1.3f
        return fixtures.map { it.name }.filter { pos.containsKey(it) }.minByOrNull { n ->
            val (px, py) = pos[n]!!; hypot(px * width - x, py * height - y)
        }?.takeIf { n -> val (px, py) = pos[n]!!; hypot(px * width - x, py * height - y) <= r }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                dragging = hit(e.x, e.y); downX = e.x; downY = e.y; moved = false
                val n = dragging
                dragSet = if (n == null) emptyMap() else (if (n in selected) selected else setOf(n)).mapNotNull { k -> pos[k]?.let { k to it } }.toMap()
            }
            MotionEvent.ACTION_MOVE -> {
                val n = dragging ?: return true
                if (!arranging) return true
                if (hypot(e.x - downX, e.y - downY) > 8f * d) moved = true
                if (moved) {
                    val dx = (e.x - downX) / width; val dy = (e.y - downY) / height
                    for ((k, p0) in dragSet) pos[k] = (p0.first + dx).coerceIn(0.03f, 0.97f) to (p0.second + dy).coerceIn(0.05f, 0.9f)
                    if (n !in dragSet) pos[n] = (e.x / width).coerceIn(0.03f, 0.97f) to (e.y / height).coerceIn(0.05f, 0.9f)
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP -> {
                val n = dragging
                if (n != null && !moved) { performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY); onTap?.invoke(n) }
                if (n != null && moved) onMoved?.invoke()
                dragging = null
            }
            MotionEvent.ACTION_CANCEL -> dragging = null
        }
        return true
    }
}
