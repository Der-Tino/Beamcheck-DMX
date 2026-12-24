package io.github.dertino.beamcheck

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import android.util.AttributeSet
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import io.github.dertino.beamcheck.ScopeDraw.Align
import io.github.dertino.beamcheck.ScopeDraw.circle
import io.github.dertino.beamcheck.ScopeDraw.fade
import io.github.dertino.beamcheck.ScopeDraw.gradRounded
import io.github.dertino.beamcheck.ScopeDraw.gray
import io.github.dertino.beamcheck.ScopeDraw.line
import io.github.dertino.beamcheck.ScopeDraw.rgb
import io.github.dertino.beamcheck.ScopeDraw.rgba
import io.github.dertino.beamcheck.ScopeDraw.textAt
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * TINOTRONIX – the phosphor DMX scope from the MIDI ArtNet Bridge plugin, after the
 * Tektronix 475. Drawn in fixed design units (922 × 530) and scaled to the view.
 *
 * Layers: the static front panel and the screen's graticule are cached in bitmaps; per frame
 * only the phosphor (values / TRACE), the turning knobs, buttons, lamps and windows are drawn.
 * A ticker polls the monitor while the view is active and redraws only when something changed
 * or something is still fading.
 */
class TinotronixScopeView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null,
) : View(context, attrs) {

    // ---------------------------------------------------------------- data in

    /** Monitor to read from; [sourceKey] = "ip/universe" of the shown sender. */
    var monitor: ArtNetMonitor? = null
    var sourceKey: String? = null
        set(value) { if (field != value) { field = value; invalidate() } } // afterglow resets on the next tick

    /** SOURCE knob turned: +1 / -1 → the activity picks the sender's next / previous universe. */
    var onSourceStep: ((Int) -> Unit)? = null
    /** The EXIT button: leave the scope. */
    var onExit: (() -> Unit)? = null

    var prefs: SharedPreferences? = null
        set(value) { field = value; loadPrefs() }

    // ---------------------------------------------------------------- state

    private var intensity = 1f      // 0 … 3
    private var focus = 0.5f        // 0 … 1, sharpest in the middle
    private var illum = 0.5f        // 0 … 1
    private var powerOn = true
    private var pwr = 1f            // animated power level
    private var display = 0         // 0 DEC, 1 %, 2 HEX, 3 TRACE
    private var memory = true
    private var zoom = 0            // 0 … 5: 512 … 16 channels across
    private var block = 0
    private var channel = 0         // selected, 0-based
    private var hoverCh = -1        // mouse preview

    private var data = ByteArray(N)
    private var seen = BooleanArray(N)
    private var len = 0
    private var linked = false
    private var srcLabel = "--"
    private var srcIndex = 0

    // TRACE afterglow: the old level stays where it was and fades out
    private val prevVal = IntArray(N)
    private val ghostLv = IntArray(N)
    private val ghostE = FloatArray(N)
    private var traceKey: String? = null

    // ---------------------------------------------------------------- drawing

    private val scopeFont: Typeface = try {
        Typeface.createFromAsset(context.assets, "fonts/ShareTechMono-Regular.ttf")
    } catch (_: Exception) { Typeface.MONOSPACE }

    private var s = 1f; private var ox = 0f; private var oy = 0f
    private var bgBmp: Bitmap? = null
    private var gratBmp: Bitmap? = null
    private var glassBmp: Bitmap? = null
    private var gratFor = -1f

    private val phos = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.MONOSPACE; textAlign = Paint.Align.CENTER }
    private val cap = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val tmp = RectF()

    // ---------------------------------------------------------------- ticker

    private var active = false
    private var lastTick = 0L
    private val tick = object : Runnable {
        override fun run() {
            if (!active) return
            step()
            postDelayed(this, FRAME_MS)
        }
    }

    /** Draw and poll only while the scope tab is visible. */
    fun setActive(on: Boolean) {
        if (on == active) return
        active = on
        removeCallbacks(tick)
        if (on) {
            lastTick = SystemClock.elapsedRealtime()
            post(tick)
        }
    }

    private fun step() {
        val now = SystemClock.elapsedRealtime()
        val dt = ((now - lastTick) / 1000f).coerceIn(0f, 0.1f)
        lastTick = now
        var dirty = false

        // data
        val key = sourceKey
        val src = key?.let { monitor?.sourceData(it) }
        if (src != null) {
            if (!src.data.contentEquals(data) || !src.seen.contentEquals(seen) || src.len != len) dirty = true
            data = src.data; seen = src.seen; len = src.len
            if (src.active != linked) { linked = src.active; dirty = true }
            // several senders on one universe: U1·2 = the second of them
            val keys = monitor?.activeKeys().orEmpty()
            val same = keys.filter { it.substringAfter('/') == src.universe.toString() }
            val label = if (same.size > 1) "U${src.universe}·${same.indexOf(key) + 1}" else "U${src.universe}"
            if (label != srcLabel) { srcLabel = label; dirty = true }
            val idx = keys.indexOf(key).coerceAtLeast(0)
            if (idx != srcIndex) { srcIndex = idx; dirty = true }
        } else {
            if (linked || srcLabel != "--" || data.any { it.toInt() != 0 }) dirty = true
            linked = false; srcLabel = "--"; data = ByteArray(N); seen = BooleanArray(N); len = 0
        }

        // power fade like a real tube
        val target = if (powerOn) 1f else 0f
        if (abs(target - pwr) > 0.002f) {
            pwr += (target - pwr) * (1f - exp(-dt / if (powerOn) 0.6f else 0.18f))
            if (abs(target - pwr) <= 0.002f) pwr = target
            dirty = true
        }

        // afterglow
        if (traceKey != key) resetTrace()
        val decay = exp(-dt / 0.2f)
        var glowing = false
        for (i in 0 until N) {
            val v = value(i)
            ghostE[i] *= decay
            if (v != prevVal[i]) {
                ghostLv[i] = prevVal[i]; ghostE[i] = 1f; prevVal[i] = v
            }
            if (ghostE[i] > 0.01f) glowing = true
        }
        if (glowing && display == 3) dirty = true

        if (dirty) invalidate()
    }

    private fun resetTrace() {
        traceKey = sourceKey
        for (i in 0 until N) { prevVal[i] = value(i); ghostE[i] = 0f }
    }

    private fun value(i: Int) = if (i < len) data[i].toInt() and 0xFF else 0

    // ---------------------------------------------------------------- layout

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        s = min(w / DW, h / DH)
        ox = (w - DW * s) / 2f
        oy = (h - DH * s) / 2f
        bgBmp?.recycle(); gratBmp?.recycle(); glassBmp?.recycle()
        bgBmp = null; gratBmp = null; glassBmp = null
        gratFor = -1f
    }

    override fun onDetachedFromWindow() {
        setActive(false)
        bgBmp?.recycle(); gratBmp?.recycle(); glassBmp?.recycle()
        bgBmp = null; gratBmp = null; glassBmp = null
        super.onDetachedFromWindow()
    }

    private fun screenBitmap(): Bitmap = Bitmap.createBitmap(
        max(1, (SCREEN.width() * s).toInt() + 2), max(1, (SCREEN.height() * s).toInt() + 2), Bitmap.Config.ARGB_8888,
    )

    private fun screenCanvas(b: Bitmap) = Canvas(b).apply { scale(s, s); translate(-SCREEN.left, -SCREEN.top) }

    // ---------------------------------------------------------------- onDraw

    override fun onDraw(canvas: Canvas) {
        if (width == 0 || height == 0) return
        canvas.drawColor(rgb(18, 18, 18))
        val bg = bgBmp ?: Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
            val c = Canvas(it); c.translate(ox, oy); c.scale(s, s); drawStatic(c); bgBmp = it
        }
        canvas.drawBitmap(bg, 0f, 0f, null)

        // graticule: redrawn only when SCALE ILLUM or the power level changes
        val lit = illum * pwr
        val grat = gratBmp ?: screenBitmap().also { gratBmp = it; gratFor = -1f }
        if (abs(gratFor - lit) > 0.001f) {
            grat.eraseColor(Color.TRANSPARENT)
            drawGraticule(screenCanvas(grat), lit)
            gratFor = lit
        }
        val sx = ox + SCREEN.left * s
        val sy = oy + SCREEN.top * s
        canvas.drawBitmap(grat, sx, sy, null)

        canvas.save()
        canvas.translate(ox, oy)
        canvas.scale(s, s)
        canvas.save()
        tmp.set(SCREEN)
        val clip = Path().apply { addRoundRect(tmp, 7f, 7f, Path.Direction.CW) }
        canvas.clipPath(clip)
        drawPhosphor(canvas)
        canvas.restore()
        canvas.restore()

        val glass = glassBmp ?: screenBitmap().also {
            val c = screenCanvas(it)
            c.clipPath(Path().apply { addRoundRect(RectF(SCREEN), 7f, 7f, Path.Direction.CW) })
            ScopeDraw.weathering(c, SCREEN, 0xBB67AE85.toInt(), 44, 220, true, 0.85f)
            ScopeDraw.glassGrime(c, SCREEN, 0x510E527F, 1f)
            glassBmp = it
        }
        canvas.drawBitmap(glass, sx, sy, null)

        canvas.save()
        canvas.translate(ox, oy)
        canvas.scale(s, s)
        drawControls(canvas)
        canvas.restore()
    }

    // ---------------------------------------------------------------- static panel

    private fun drawStatic(c: Canvas) {
        val ink = INK
        // aluminium frame
        // on screens with another aspect ratio the housing grows to the view's edges instead of leaving bars
        val ex = ox / s; val ey = oy / s
        val frame = RectF(-ex + 0.5f, -ey + 0.5f, DW + ex - 0.5f, DH + ey - 0.5f)
        gradRounded(c, frame, 8f, rgb(222, 222, 218), rgb(132, 132, 128))
        ScopeDraw.roundStroke(c, frame, 8f, 1f, rgba(0, 0, 0, 110))
        ScopeDraw.dryBrush(c, RectF(frame.left + 1f, frame.top + 1f, frame.right - 1f, frame.bottom - 1f), 0x1F83D9AB, 1f)
        val panel = RectF(frame.left + 9.5f, frame.top + 9.5f, frame.right - 9.5f, frame.bottom - 9.5f)
        ScopeDraw.roundRect(c, RectF(panel.left - 1.5f, panel.top - 1.5f, panel.right + 1.5f, panel.bottom + 1.5f), 4.5f, rgba(0, 0, 0, 90))
        gradRounded(c, panel, 3f, rgb(199, 194, 182), rgb(166, 161, 148))
        line(c, panel.left + 3f, panel.bottom + 0.5f, panel.right - 3f, panel.bottom + 0.5f, 1f, rgba(255, 255, 255, 70))
        val worn = RectF(panel.left + 4f, panel.top + 4f, panel.right - 4f, panel.bottom - 4f)
        ScopeDraw.weathering(c, worn, 0x1D2FA531, 110, 260, false, 1.15f)
        ScopeDraw.weathering(c, worn, 0x9E3779B9.toInt(), 40, 0, true, 1f)
        ScopeDraw.grime(c, panel, 3f, 0x5BE0CD19, 16f, 1f)
        ScopeDraw.dryBrush(c, panel, 0x428A2F98, 0.9f)
        // dirt where the knobs meet the panel
        for ((i, k) in SMALL_KNOBS.withIndex()) ScopeDraw.knobDirt(c, k.x, k.y, SMALL_R, 0x7137449 + i, 1f)
        ScopeDraw.knobDirt(c, TD.x, TD.y, TD_R, 0x3956C25B, 0.8f)
        ScopeDraw.knobDirt(c, POS.x, POS.y, 17f, 0x59F111F1, 1f)
        ScopeDraw.knobDirt(c, KS.x, KS.y, BIG_R, 0x923F82A4.toInt(), 1f)
        ScopeDraw.knobDirt(c, KC.x, KC.y, BIG_R, 0xAB1C5ED5.toInt(), 1f)
        ScopeDraw.knobDirt(c, PW.x, PW.y, 11f, 0xD807AA98.toInt(), 1f)

        drawEmblem(c, 66f, 35f, 25f)

        // bezel and tube
        for ((g, a) in listOf(4f to 14, 2.5f to 22, 1.2f to 30)) {
            ScopeDraw.roundRect(c, RectF(BEZEL.left - g, BEZEL.top - g + 1.5f, BEZEL.right + g, BEZEL.bottom + g + 1.5f), 5f + g, rgba(0, 0, 0, a))
        }
        gradRounded(c, BEZEL, 5f, rgb(230, 227, 217), rgb(198, 194, 182))
        ScopeDraw.weathering(c, BEZEL, 0x6A09E667, 36, 120, false, 1.1f)
        ScopeDraw.grime(c, BEZEL, 5f, 0x12835B01, 10f, 0.9f)
        ScopeDraw.dryBrush(c, BEZEL, 0x243185BE, 1f)
        gradRounded(c, grow(SCREEN, 7f), 6f, rgb(112, 108, 98), rgb(184, 180, 168))
        gradRounded(c, grow(SCREEN, 3f), 7f, rgb(8, 8, 8), rgb(32, 31, 28))
        ScopeDraw.radialRounded(c, SCREEN, 7f, SCREEN.centerX(), SCREEN.centerY(), rgb(12, 42, 50), rgb(3, 12, 15))
        ScopeDraw.rimFade(c, SCREEN, 7f, rgba(0, 0, 0, 120))

        // screws
        for ((x, y) in listOf(BEZEL.left + 7f to BEZEL.top + 7f, BEZEL.right - 7f to BEZEL.top + 7f,
            BEZEL.left + 7f to BEZEL.bottom - 7f, BEZEL.right - 7f to BEZEL.bottom - 7f)) {
            circle(c, x + 0.4f, y + 0.8f, 4.4f, rgba(0, 0, 0, 50))
            ScopeDraw.shadedDisc(c, x, y, 4f, rgb(214, 212, 204), rgb(128, 126, 118))
            line(c, x - 2.7f, y + 2.4f, x + 2.7f, y - 2.4f, 1f, rgb(64, 62, 56))
        }

        // captions
        for ((k, name) in SMALL_KNOBS.zip(listOf("INTENSITY", "FOCUS", "SCALE ILLUM"))) {
            textAt(c, name, k.x, k.y + SMALL_R + 13f, 8.5f, ink)
        }
        textAt(c, "CH / DIV", TD.x, TD.y + TD_R + 10f, 8.5f, ink)
        textAt(c, "POSITION", POS.x, POS.y + 17f + 12f, 8.5f, ink)
        run { // thin, pointed double arrow
            val y = POS.y + 17f + 22f
            val l = POS.x - 18f; val r = POS.x + 18f
            line(c, l + 4f, y, r - 4f, y, 1f, ink)
            for ((tip, back) in listOf(l to l + 9f, r to r - 9f)) {
                val p = Path().apply { moveTo(tip, y); lineTo(back, y - 2f); lineTo(back, y + 2f); close() }
                ScopeDraw.fill.shader = null; ScopeDraw.fill.color = ink
                c.drawPath(p, ScopeDraw.fill)
            }
        }
        ScopeDraw.window(c, POS_WIN)
        ScopeDraw.window(c, SRC_WIN)
        ScopeDraw.window(c, CH_WIN)
        ScopeDraw.window(c, VAL_WIN)
        textAt(c, "CH", CH_WIN.centerX(), CH_WIN.bottom + 11f, 8.5f, ink)
        textAt(c, "VALUE", VAL_WIN.centerX(), VAL_WIN.bottom + 11f, 8.5f, ink)

        ScopeDraw.pistachioPlate(c, STRIP)
        ScopeDraw.pistachioPlate(c, EXIT_STRIP)
        ScopeDraw.grime(c, EXIT_STRIP, 3f, 0x2F9D1C4B, 6f, 0.7f, warm = true)
        ScopeDraw.dryBrush(c, EXIT_STRIP, 0x66B1A9D3, 0.6f)
        ScopeDraw.pistachioPlate(c, FPLATE)
        textAt(c, "DISPLAY", FPLATE.left - 8f, PLATE_Y0, 8.5f, ink, Align.RIGHT)
        ScopeDraw.grime(c, STRIP, 3f, 0x550C7DC3, 6f, 0.7f, warm = true)
        ScopeDraw.grime(c, FPLATE, 3f, 0x72BE5D74, 6f, 0.7f, warm = true)
        ScopeDraw.dryBrush(c, STRIP, 0x80DEB1FE.toInt(), 0.6f)
        ScopeDraw.dryBrush(c, FPLATE, 0x9BDC06A7.toInt(), 0.6f)

        textAt(c, "SOURCE", KS.x, KS.y + BIG_R + 12f, 8.5f, ink)
        textAt(c, "CHANNEL", KC.x, KC.y + BIG_R + 12f, 8.5f, ink)
        val secX = (KS.x + KC.x) / 2f + 4f
        line(c, secX, BEZEL.bottom + 16f, secX, CY + 44f, 1.6f, ink)
        ScopeDraw.shadowDisc(c, LINK.x + 0.3f, LINK.y + 0.9f, 4.8f, 2.5f, 70)
        circle(c, LINK.x, LINK.y, 4.8f, rgb(166, 162, 152))
        textAt(c, "LINK", LINK.x, LINK.y + 13f, 8f, ink)

        ScopeDraw.shadowDisc(c, LAMP.x + 0.4f, LAMP.y + 1f, 6.5f, 3f, 75)
        circle(c, LAMP.x, LAMP.y, 6.5f, rgb(168, 164, 154))
        textAt(c, "POWER", PW.x, PW.y + 24f, 8.5f, ink)
        textAt(c, "PULL ON", PW.x, PW.y + 34f, 7f, rgb(96, 92, 82))
    }

    private fun grow(r: RectF, g: Float) = RectF(r.left - g, r.top - g, r.right + g, r.bottom + g)

    /** Maker's emblem: disc with a sine trace, a CRT lying across it, slanted block letters. */
    private fun drawEmblem(c: Canvas, ex: Float, ey: Float, er: Float) {
        val ink = INK
        val light = rgb(236, 232, 220)
        val sc = er / 15f
        val len0 = sqrt(1f + 0.72f * 0.72f)
        val dx = 1f / len0; val dy = 0.72f / len0
        val nx = -dy; val ny = dx
        val bx = ex - dx * er * 1.18f; val by = ey - dy * er * 1.18f
        val tx = ex + dx * er * 1.36f; val ty = ey + dy * er * 1.36f
        val br = 7f * sc
        val sw = 2.9f * sc
        val fp = ScopeDraw.fill
        fp.shader = null; fp.color = ink
        // bulb face and cone
        val tube = Path()
        for (k in 0..24) {
            val a = PI / 2 + PI * k / 24.0
            val px = bx + nx * (sin(a).toFloat() * br) + dx * (cos(a).toFloat() * br * 0.55f)
            val py = by + ny * (sin(a).toFloat() * br) + dy * (cos(a).toFloat() * br * 0.55f)
            if (k == 0) tube.moveTo(px, py) else tube.lineTo(px, py)
        }
        tube.lineTo(bx + dx * br * 1.05f - nx * sw, by + dy * br * 1.05f - ny * sw)
        tube.lineTo(bx + dx * br * 1.05f + nx * sw, by + dy * br * 1.05f + ny * sw)
        tube.close()
        c.drawPath(tube, fp)
        val neck = Path().apply {
            moveTo(bx + dx * br - nx * sw, by + dy * br - ny * sw)
            lineTo(tx - nx * sw, ty - ny * sw)
            lineTo(tx + nx * sw, ty + ny * sw)
            lineTo(bx + dx * br + nx * sw, by + dy * br + ny * sw)
            close()
        }
        c.drawPath(neck, fp)
        // highlight along the upper side
        val depth = br * 0.55f
        val coneEnd = br * 1.05f
        val tl = sqrt((tx - bx) * (tx - bx) + (ty - by) * (ty - by))
        fun halfW(x: Float): Float = when {
            x < 0f -> br * sqrt(max(0f, 1f - (x / depth).pow(2)))
            x < coneEnd -> br + (sw - br) * x / coneEnd
            else -> sw
        }
        val hl = Path()
        for (k in 0..24) {
            val x = -depth * 0.55f + (tl * 0.9f + depth * 0.55f) * k / 24f
            val px = bx + dx * x - nx * halfW(x) * 0.6f
            val py = by + dy * x - ny * halfW(x) * 0.6f
            if (k == 0) hl.moveTo(px, py) else hl.lineTo(px, py)
        }
        ScopeDraw.stroke.shader = null; ScopeDraw.stroke.strokeWidth = sc; ScopeDraw.stroke.color = rgba(255, 255, 255, 60)
        c.drawPath(hl, ScopeDraw.stroke)
        circle(c, bx - dx * depth * 0.35f - nx * br * 0.62f, by - dy * depth * 0.35f - ny * br * 0.62f, 0.9f * sc, rgba(255, 255, 255, 110))
        // socket: ridged cylinder seen at an angle
        val s0x = tx - dx * 0.4f * sc; val s0y = ty - dy * 0.4f * sc
        val s1x = s0x + dx * 4.6f * sc; val s1y = s0y + dy * 4.6f * sc
        val squash = 0.45f
        fun rimX(cx: Float, a: Double) = cx + nx * (cos(a).toFloat() * sw) + dx * (sin(a).toFloat() * sw * squash)
        fun rimY(cy: Float, a: Double) = cy + ny * (cos(a).toFloat() * sw) + dy * (sin(a).toFloat() * sw * squash)
        val body = Path()
        for (k in 0..16) { val a = PI + PI * k / 16.0; if (k == 0) body.moveTo(rimX(s0x, a), rimY(s0y, a)) else body.lineTo(rimX(s0x, a), rimY(s0y, a)) }
        for (k in 0..16) { val a = PI * k / 16.0; body.lineTo(rimX(s1x, a), rimY(s1y, a)) }
        body.close()
        fp.color = light; c.drawPath(body, fp)
        ScopeDraw.stroke.strokeWidth = 1.1f; ScopeDraw.stroke.color = ink; c.drawPath(body, ScopeDraw.stroke)
        for (t in floatArrayOf(0.3f, 0.55f, 0.8f)) {
            val cx = s0x + (s1x - s0x) * t; val cy = s0y + (s1y - s0y) * t
            val arc = Path()
            for (k in 0..12) { val a = PI * k / 12.0; if (k == 0) arc.moveTo(rimX(cx, a), rimY(cy, a)) else arc.lineTo(rimX(cx, a), rimY(cy, a)) }
            ScopeDraw.stroke.strokeWidth = 0.8f; c.drawPath(arc, ScopeDraw.stroke)
        }
        val top = Path()
        for (k in 0..12) { val a = PI * k / 12.0; if (k == 0) top.moveTo(rimX(s0x, a), rimY(s0y, a)) else top.lineTo(rimX(s0x, a), rimY(s0y, a)) }
        ScopeDraw.stroke.strokeWidth = 1f; c.drawPath(top, ScopeDraw.stroke)
        val ell = Path()
        for (k in 0 until 24) { val a = 2 * PI * k / 24.0; if (k == 0) ell.moveTo(rimX(s1x, a), rimY(s1y, a)) else ell.lineTo(rimX(s1x, a), rimY(s1y, a)) }
        ell.close()
        fp.color = light; c.drawPath(ell, fp)
        ScopeDraw.stroke.strokeWidth = 1.1f; c.drawPath(ell, ScopeDraw.stroke)
        for (k in 0 until 6) {
            val a = 2 * PI * k / 6.0
            circle(c, s1x + nx * cos(a).toFloat() * sw * 0.55f + dx * sin(a).toFloat() * sw * 0.25f,
                s1y + ny * cos(a).toFloat() * sw * 0.55f + dy * sin(a).toFloat() * sw * 0.25f, 0.55f * sc, ink)
        }
        // the disc with its sine trace
        circle(c, ex, ey, er + 0.4f, light)
        ScopeDraw.ring(c, ex, ey, er, 1.5f * sc, ink)
        val sine = Path()
        for (i in 0..240) {
            val t = i / 240f
            val x = -er + t * er * 2f
            val y = -sin(t * 2 * PI * 4).toFloat() * er * 0.44f
            if (i == 0) sine.moveTo(ex + x, ey + y) else sine.lineTo(ex + x, ey + y)
        }
        ScopeDraw.stroke.strokeWidth = 0.6f * sc; ScopeDraw.stroke.color = ink
        c.drawPath(sine, ScopeDraw.stroke)
        // slanted letters, rising and bowed
        val word = "TINOTRONIX"
        val size = 7.6f * sc
        val slope = Math.toRadians(-20.0).toFloat()
        val adv = size * 0.62f
        val n = word.length
        val halfLen = (n - 1) / 2f * adv
        val bow = 0.09f * er
        val ux = cos(slope); val uy = sin(slope)
        val upx = sin(slope); val upy = -cos(slope)
        val tp = ScopeDraw.text
        tp.typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        tp.textSize = size
        tp.textSkewX = -0.22f
        tp.textAlign = Paint.Align.CENTER
        val fm = tp.fontMetrics
        // white letters with a black shine straight below them – no outline, no sideways shadow
        // (light comes from above, the disc is flat) – as in the DMX Bridge plugin
        for (pass in 0..1) {
            val offs = if (pass == 0) listOf(0f to 1f, 0f to 0.6f) else listOf(0f to 0f)
            tp.color = if (pass == 1) Color.WHITE else ink
            for (i in 0 until n) {
                val sPos = (i - (n - 1) / 2f) * adv
                val q = sPos / halfLen
                val tgx = ux + upx * (-2f * bow * q / halfLen)
                val tgy = uy + upy * (-2f * bow * q / halfLen)
                val ang = atan2(tgy, tgx)
                val cx = ex + ux * sPos + upx * (bow * (1f - q * q) - bow * 0.5f)
                val cy = ey + uy * sPos + upy * (bow * (1f - q * q) - bow * 0.5f) - 1f
                for ((ofx, ofy) in offs) {
                    c.save()
                    c.translate(cx + ofx, cy + ofy)
                    c.rotate(Math.toDegrees(ang.toDouble()).toFloat())
                    c.drawText(word[i].toString(), 0f, -(fm.ascent + fm.descent) / 2f, tp)
                    c.restore()
                }
            }
        }
        tp.textSkewX = 0f
        tp.typeface = Typeface.MONOSPACE
        val mx = ex + er + 30f
        for (dxo in floatArrayOf(0f, 0.5f)) {
            textAt(c, "DMX512", mx + dxo, PLATE_Y0 - 10f, 20f, ink, Align.LEFT)
            textAt(c, "ART-NET MONITOR", mx + dxo * 0.6f, PLATE_Y0 + 9f, 11.5f, ink, Align.LEFT)
        }
    }

    // ---------------------------------------------------------------- graticule

    private fun warm(k: Float, dark: FloatArray): Int =
        ScopeDraw.lerpColor(dark, floatArrayOf(255f, 206f, 140f), k)

    private fun drawGraticule(c: Canvas, lit: Float) {
        c.save()
        c.clipPath(Path().apply { addRoundRect(RectF(SCREEN), 7f, 7f, Path.Direction.CW) })
        // the faceplate is lit from its edge: a warm band creeping in
        if (lit > 0.02f) {
            val k = lit * 0.32f
            val edge = rgba(255, 140, 50, (255 * k).toInt())
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 20f
                color = edge
                maskFilter = android.graphics.BlurMaskFilter(9f * s, android.graphics.BlurMaskFilter.Blur.NORMAL)
            }
            c.drawRoundRect(RectF(SCREEN), 7f, 7f, p)
        }
        val base = floatArrayOf(3f, 10f, 13f)
        val gcx = GRID.centerX(); val gcy = GRID.centerY()
        val ghx = GRID.width() / 2f; val ghy = GRID.height() / 2f
        fun bulb(x: Float, y: Float): Float {
            val dx = (x - gcx) / ghx; val dy = (y - gcy) / ghy
            return 1f - 0.45f * min(1f, dx * dx * 0.85f + dy * dy)
        }
        fun thin(x: Float, y: Float) = warm(lit * 0.42f * bulb(x, y), base)
        fun thick(x: Float, y: Float) = warm(lit * 0.7f * bulb(x, y), base)
        for (col in 0..COLS) {
            val x = GX + col * CW
            val major = col % 4 == 0
            for (r in 0 until ROWS) {
                val y0 = GY + r * CH; val y1 = y0 + CH
                val my = (y0 + y1) / 2f
                if (lit > 0.05f) line(c, x, y0, x, y1, 3.5f, fade(thin(x, my), 0.3f))
                line(c, x, y0, x, y1, 1f, if (major) thick(x, my) else thin(x, my))
            }
            if (major && col > 0 && col < COLS) {
                var k = 0
                var ty = GY
                while (ty <= GRID.bottom + 0.1f) {
                    val half = when { k % 5 == 0 -> 0f; k % 5 == 2 -> 3f; else -> 2f }
                    if (half > 0f) line(c, x - half, ty, x + half, ty, 1f, thick(x, ty))
                    ty += CH / 5f
                    k++
                }
            }
        }
        for (r in 0..ROWS) {
            val y = GY + r * CH
            for (col in 0 until COLS) {
                val x0 = GX + col * CW
                line(c, x0, y, x0 + CW, y, 1f, thin(x0 + CW / 2f, y))
            }
        }
        c.restore()
    }

    // ---------------------------------------------------------------- phosphor

    /** Beam colour: dim blue-green → cyan → (overdriven) white. */
    private fun beam(b0: Float): Int {
        val b = max(0f, b0)
        val lo = floatArrayOf(8f, 30f, 40f)
        val mid = floatArrayOf(92f, 214f, 238f)
        val hi = floatArrayOf(246f, 255f, 255f)
        return if (b <= 1f) ScopeDraw.lerpColor(lo, mid, b) else ScopeDraw.lerpColor(mid, hi, min(1f, (b - 1f) / 1.2f))
    }

    private fun beamT(b: Float) = fade(beam(b), (b / 0.35f).coerceIn(0f, 1f))

    private fun capsule(c: Canvas, x0: Float, y0: Float, x1: Float, y1: Float, w: Float, col: Int) {
        if (Color.alpha(col) == 0) return
        cap.strokeWidth = w
        cap.color = col
        c.drawLine(x0, y0, x1, y1, cap)
    }

    private fun drawPhosphor(c: Canvas) {
        val eff = (intensity * pwr).pow(1.6f)
        if (eff < 0.005f) return
        val blur = ((focus - 0.5f).let { abs(it) } * 2f).coerceIn(0f, 1f) * 2f
        val sCx = SCREEN.centerX(); val sCy = SCREEN.centerY()
        val hx = SCREEN.width() / 2f; val hy = SCREEN.height() / 2f
        fun edge(x: Float, y: Float): Float {
            val dx = (x - sCx) / hx; val dy = (y - sCy) / hy
            return min(1.5f, dx * dx * 0.8f + dy * dy)
        }
        val round = 4.5f
        val stepW = 0.45f + blur * 1.3f + max(0f, eff - 1f) * 0.35f

        fun bloom(r: RectF, k: Float) {
            if (k < 0.02f) return
            val bc = beam(min(k, 2.2f))
            val rings = 6
            val reach = stepW * 8f
            for (l in rings downTo 1) {
                val t = l.toFloat() / rings
                val g = reach * t
                val al = min(36f, min(k, 2.5f) * 9f * exp(-t * t * 3.2f) * 14f / rings)
                tmp.set(r.left - g, r.top - g, r.right + g, r.bottom + g)
                ScopeDraw.roundRect(c, tmp, min(min(r.height(), r.width()) / 2f, round + g) + g * 0.6f, fade(bc, al / 255f))
            }
        }

        // characters: they turn white first, then the bloom follows into wash-out
        fun text(x: Float, y: Float, align: Paint.Align, txt: String, size: Float, b: Float) {
            if (b < 0.02f) return
            val col = beamT(b * 1.6f)
            phos.typeface = scopeFont
            phos.textSize = size * 0.89f + 0.5f
            phos.textAlign = align
            val fm = phos.fontMetrics
            val by = y - (fm.ascent + fm.descent) / 2f
            if (b > 0.9f) {
                val w = txt.length * size * 0.5f
                val left = when (align) { Paint.Align.LEFT -> x; Paint.Align.RIGHT -> x - w; else -> x - w / 2f }
                bloom(RectF(left + 1f, y - size / 2f + 2f, left + w - 1f, y + size / 2f - 2f), (b - 0.9f) * 0.75f)
            }
            val ghost = blur * 2f + (0.15f + blur) * edge(x, y) * 0.8f
            // out of focus: faint ghost copies smeared sideways
            if (ghost > 0.15f) {
                phos.clearShadowLayer()
                phos.color = fade(col, 0.16f)
                val smear = 1f + 0.3f * min(1f, blur)
                c.drawText(txt, x - ghost * smear * 0.55f, by, phos)
                c.drawText(txt, x + ghost * smear * 0.55f, by, phos)
                phos.color = fade(col, 0.13f)
                c.drawText(txt, x, by - ghost * 0.55f, phos)
                c.drawText(txt, x, by + ghost * 0.55f, phos)
            }
            // a faint halo is always there: phosphor spreads a little
            phos.setShadowLayer(0.9f + ghost * 1.2f, 0f, 0f, fade(col, 0.55f))
            phos.color = col
            c.drawText(txt, x, by, phos)
            phos.clearShadowLayer()
        }

        val trace = display == 3
        val shown = if (hoverCh >= 0) hoverCh else channel

        // MEMORY: a channel that was on before and is at 0 now gets a short glowing dash
        if (memory && !trace) {
            val mb = 0.75f * eff
            if (mb > 0.02f) {
                val gc = beam(min(mb, 2f))
                for (i in 0 until N) {
                    if (!seen[i] || value(i) != 0) continue
                    val cx = GX + (i % COLS) * CW + CW / 2f
                    val cy = GY + (i / COLS) * CH + CH / 2f
                    val half = CW * 0.11f
                    val soft = blur + (0.12f + 0.5f * blur) * edge(cx, cy)
                    val reach = 3f + 3f * soft
                    for (l in 4 downTo 1) {
                        val t = l / 4f
                        val g = reach * t
                        val al = (min(mb, 1.5f) * 16f * exp(-t * t * 3f) * 2.2f).toInt()
                        capsule(c, cx - half, cy, cx + half, cy, 1.4f + 2f * g, rgba(Color.red(gc), Color.green(gc), Color.blue(gc), al))
                    }
                    capsule(c, cx - half, cy, cx + half, cy, 1.4f, beamT(mb * 1.3f))
                    if (mb > 0.9f) bloom(RectF(cx - half, cy - 0.7f, cx + half, cy + 0.7f), (mb - 0.9f) * 0.75f)
                }
            }
        }

        if (trace) drawTrace(c, eff, blur, ::text) else {
            for (r in 0 until ROWS) {
                text(GX - 4f, GY + r * CH + CH / 2f, Paint.Align.RIGHT, (r * COLS + 1).toString(), 10f, eff)
            }
            for (i in 0 until N) {
                val v = value(i)
                if (v > 0) text(GX + (i % COLS) * CW + CW / 2f, GY + (i / COLS) * CH + CH / 2f, Paint.Align.CENTER, fmt(v), 9.5f, eff)
            }
            // selected / hovered channel: a beam-drawn frame with its glow
            val fb = 1.2f * eff
            val cell = RectF(GX + (shown % COLS) * CW, GY + (shown / COLS) * CH, GX + (shown % COLS + 1) * CW, GY + (shown / COLS + 1) * CH)
            val k = fb - 0.8f
            if (k > 0.02f) {
                val bc = beam(min(k, 2.2f))
                val reach = stepW * 5f
                for (l in 5 downTo 1) {
                    val t = l / 5f
                    val d = reach * t
                    val al = min(44f, min(k, 2f) * 14f * exp(-t * t * 3f) * 2f).toInt()
                    tmp.set(cell.left - d, cell.top - d, cell.right + d, cell.bottom + d)
                    ScopeDraw.roundStroke(c, tmp, round + d, reach / 5f + 0.8f, rgba(Color.red(bc), Color.green(bc), Color.blue(bc), al))
                }
            }
            ScopeDraw.roundStroke(c, cell, round, 1.6f, beamT(fb * 1.3f))
        }
    }

    private fun fmt(v: Int): String = when (display) {
        1 -> ((v * 100 + 127) / 255).toString()
        2 -> "%02X".format(v)
        else -> v.toString()
    }

    private fun drawTrace(c: Canvas, eff: Float, blur: Float, text: (Float, Float, Paint.Align, String, Float, Float) -> Unit) {
        val vis = N shr zoom
        val first = block * vis
        val w = GRID.width() / vis
        fun xOf(i: Int) = GX + (i - first) * w
        fun yOf(v: Int) = GRID.bottom - v / 255f * GRID.height()
        val tb = 1.15f * eff
        // value scale on every 4th line
        for (r in 0..ROWS step 4) {
            text(GX - 4f, GY + r * CH, Paint.Align.RIGHT, (255 * (ROWS - r) / ROWS).toString(), 10f, eff)
        }
        if (tb <= 0.02f) return
        val gcol = beam(min(tb, 2f))
        val od = max(0f, tb - 1f)
        fun halo(x0: Float, y0: Float, x1: Float, y1: Float, k: Float) {
            val o = od * k
            val layers = arrayOf(
                floatArrayOf(14f + 10f * blur + 10f * o, 7f * min(o, 3f)),
                floatArrayOf(4.6f + 6f * blur + 5f * o, 8f + 8f * o),
                floatArrayOf(2.8f + 3f * blur + 2f * o, 18f + 12f * o),
            )
            for (l in layers) {
                val al = min(90f, l[1] * min(tb, 1.6f) * k).toInt()
                if (al > 0) capsule(c, x0, y0, x1, y1, l[0], rgba(Color.red(gcol), Color.green(gcol), Color.blue(gcol), al))
            }
        }
        val end = first + vis
        // afterglow: the old line fades where it was; we see the square of the energy
        for (i in first until end) {
            val e = ghostE[i]
            val gb = tb * 0.6f * e * e
            if (gb > 0.015f && ghostLv[i] != value(i)) {
                val y = yOf(ghostLv[i])
                capsule(c, xOf(i), y, xOf(i) + w, y, 3f + 2f * blur, fade(beam(gb), 0.25f))
                capsule(c, xOf(i), y, xOf(i) + w, y, 1.3f, beamT(gb))
            }
        }
        fun dim(i: Int) = memory && value(i) == 0 && !seen[i]
        // runs: neighbouring channels at the same level (and memory state) are one line
        val runs = ArrayList<IntArray>()
        var i = first
        while (i < end) {
            var j = i + 1
            while (j < end && value(j) == value(i) && dim(j) == dim(i)) j++
            runs.add(intArrayOf(i, j))
            i = j
        }
        // jumps first and faint (the beam races across them), under the runs
        for (k in 0 until runs.size - 1) {
            val a = runs[k][0]; val b = runs[k + 1][0]
            if (value(a) == value(b)) continue
            val y = yOf(value(a)); val y2 = yOf(value(b))
            val x = xOf(b)
            val kk = (5f / abs(y2 - y)).coerceIn(0.12f, 1f)
            val jb = tb * kk + od * 0.8f
            halo(x, y, x, y2, min(1f, kk * 0.6f + od * 0.25f))
            capsule(c, x, y, x, y2, 1.1f, beamT(jb))
        }
        for (r in runs) {
            val y = yOf(value(r[0]))
            halo(xOf(r[0]), y, xOf(r[1] - 1) + w, y, if (dim(r[0])) 0.55f else 1f)
        }
        for (r in runs) {
            val y = yOf(value(r[0]))
            capsule(c, xOf(r[0]), y, xOf(r[1] - 1) + w, y, 1.5f + 1.2f * min(od, 2f), beamT(tb * if (dim(r[0])) 0.55f else 1f))
        }
        // cursor: faint, hastily traced dashes and a bright spot on the trace
        val shown = if (hoverCh >= 0) hoverCh else channel
        if (shown in first until end) {
            val cx = xOf(shown) + w / 2f
            var y = GRID.top + 2f
            var k = 0
            while (y < GRID.bottom - 2f) {
                fun h(m: Int) = (((k * -1640531535 + m) ushr 11) % 1000) / 1000f
                val ln = 10f + 8f * h(1)
                val y2 = min(y + ln, GRID.bottom - 2f)
                val jx = (h(2) - 0.5f) * 0.8f
                val b = tb * (0.16f + 0.14f * h(3))
                capsule(c, cx + jx, y, cx + jx, y2, 3.4f + 2f * blur, fade(beam(b), 0.1f))
                capsule(c, cx + jx, y, cx + jx, y2, 1f, beamT(b))
                y = y2 + 6f + 6f * h(4)
                k++
            }
            val dy = yOf(value(shown))
            circle(c, cx, dy, 6f, fade(beamT(tb), 0.12f))
            circle(c, cx, dy, 3.5f, fade(beamT(tb), 0.3f))
            circle(c, cx, dy, 2f, beamT(tb * 1.6f))
        }
    }

    // ---------------------------------------------------------------- controls (per frame)

    private fun drawControls(c: Canvas) {
        val ink = INK
        // small knobs: INTENSITY, FOCUS, SCALE ILLUM
        val kv = floatArrayOf(intensity / 3f, focus, illum)
        for (k in 0 until 3) ScopeDraw.scopeKnob(c, SMALL_KNOBS[k].x, SMALL_KNOBS[k].y, SMALL_R, 135f + 270f * kv[k].coerceIn(0f, 1f), 0)
        ScopeDraw.timedivDial(c, TD.x, TD.y, TD_R, zoom, pwr, ink)
        val vis = N shr zoom
        val first = block * vis
        ScopeDraw.scopeKnob(c, POS.x, POS.y, 17f, -90f + (first / vis) * 22f, 2)
        val trace = display == 3
        textAt(c, "%03d-%03d".format(first + 1, first + vis), POS_WIN.centerX(), POS_WIN.centerY(), 13f,
            if (trace) rgb(236, 230, 214) else rgb(90, 88, 82))

        ScopeDraw.bakeliteButton(c, MEM_R, "MEMORY", memory, 0x3C6EF372)
        ScopeDraw.bakeliteButton(c, CLR_R, "CLEAR", clearDown, 0xA54FF53A.toInt())
        ScopeDraw.bakeliteButton(c, EXIT_R, "EXIT", exitDown, 0x1B873593)
        val names = arrayOf("DEC", "%", "HEX", "TRACE")
        for (i in 0 until 4) ScopeDraw.bakeliteButton(c, fbtn(i), names[i], i == display, 0x7F4A7C15 xor (i * 0x9E37))

        ScopeDraw.scopeKnob(c, KS.x, KS.y, BIG_R, -90f + (srcIndex % 12) * 30f, 1)
        ScopeDraw.scopeKnob(c, KC.x, KC.y, BIG_R, -90f + (channel % 24) * 15f, 1)

        // LINK lamp
        val on = if (linked) pwr else 0f
        ScopeDraw.radialDisc(c, LINK.x, LINK.y, 3.3f,
            ScopeDraw.lerpColor(floatArrayOf(132f, 124f, 110f), floatArrayOf(255f, 246f, 222f), on),
            ScopeDraw.lerpColor(floatArrayOf(88f, 82f, 72f), floatArrayOf(255f, 172f, 86f), on))
        if (on > 0.02f) ScopeDraw.glowDisc(c, LINK.x, LINK.y, 10f, rgba(255, 196, 120, (60 * on).toInt()))

        // windows
        textAt(c, srcLabel, SRC_WIN.centerX(), SRC_WIN.centerY(), 13f, rgb(236, 230, 214))
        val shown = if (hoverCh >= 0) hoverCh else channel
        textAt(c, "%03d".format(shown + 1), CH_WIN.centerX(), CH_WIN.centerY(), 15f, rgb(236, 230, 214))
        val v = value(shown)
        val vt = when (display) { 1 -> "${fmt(v)}%"; 2 -> "${fmt(v)} h"; else -> "%03d".format(v) }
        textAt(c, vt, VAL_WIN.centerX(), VAL_WIN.centerY(), 15f, rgb(236, 230, 214))

        // pilot lamp
        ScopeDraw.radialDisc(c, LAMP.x, LAMP.y, 4.4f,
            ScopeDraw.lerpColor(floatArrayOf(140f, 132f, 118f), floatArrayOf(255f, 248f, 230f), pwr),
            ScopeDraw.lerpColor(floatArrayOf(92f, 86f, 76f), floatArrayOf(255f, 178f, 92f), pwr))
        if (pwr > 0.02f) ScopeDraw.glowDisc(c, LAMP.x, LAMP.y, 13f, rgba(255, 200, 130, (70 * pwr).toInt()))
        // pull switch: pulled out = bigger, stem and a longer shadow
        val out = if (powerOn) 1f else 0f
        val capR = 10f + 1.5f * out
        ScopeDraw.shadowDisc(c, PW.x + 1f + 2f * out, PW.y + 2f + 3f * out, capR, 3f + 3f * out, 80)
        circle(c, PW.x, PW.y, 6.5f, gray(150))
        if (powerOn) ScopeDraw.roundRect(c, RectF(PW.x - 3f, PW.y, PW.x + 3f, PW.y + 6f), 1f, gray(170))
        ScopeDraw.shadedDisc(c, PW.x, PW.y, capR, rgb(132, 136, 96), rgb(62, 66, 40))
        ScopeDraw.shadedDisc(c, PW.x, PW.y, capR - 3f, rgb(118, 122, 84), rgb(80, 84, 54))
    }

    // ---------------------------------------------------------------- input

    private enum class Target { NONE, INTENSITY, FOCUS, ILLUM, TIMEDIV, POSITION, SOURCE, CHANNEL, GRID, MEM, CLR, D0, D1, D2, D3, POWER, EXIT }

    private var target = Target.NONE
    private var lastX = 0f; private var lastY = 0f
    private var downX = 0f; private var downY = 0f
    private var moved = false
    private var clearDown = false
    private var exitDown = false
    private var lastTapTarget = Target.NONE
    private var lastTapTime = 0L
    private var zoomAcc = 0f; private var posAcc = 0f; private var srcAcc = 0f; private var chAcc = 0f

    private fun dx(x: Float) = (x - ox) / s
    private fun dy(y: Float) = (y - oy) / s

    private fun near(px: Float, py: Float, cx: Float, cy: Float, r: Float) = (px - cx).pow(2) + (py - cy).pow(2) <= r * r

    private fun hit(x: Float, y: Float): Target {
        if (MEM_R.contains(x, y)) return Target.MEM
        if (CLR_R.contains(x, y)) return Target.CLR
        if (grow(EXIT_R, 6f).contains(x, y)) return Target.EXIT
        for (i in 0 until 4) if (fbtn(i).contains(x, y)) return Target.values()[Target.D0.ordinal + i]
        if (near(x, y, PW.x, PW.y, 18f)) return Target.POWER
        if (near(x, y, SMALL_KNOBS[0].x, SMALL_KNOBS[0].y, SMALL_R + 10f)) return Target.INTENSITY
        if (near(x, y, SMALL_KNOBS[1].x, SMALL_KNOBS[1].y, SMALL_R + 10f)) return Target.FOCUS
        if (near(x, y, SMALL_KNOBS[2].x, SMALL_KNOBS[2].y, SMALL_R + 10f)) return Target.ILLUM
        if (near(x, y, TD.x, TD.y, TD_R + 8f)) return Target.TIMEDIV
        if (near(x, y, POS.x, POS.y, 26f)) return Target.POSITION
        if (near(x, y, KS.x, KS.y, BIG_R + 8f)) return Target.SOURCE
        if (near(x, y, KC.x, KC.y, BIG_R + 8f)) return Target.CHANNEL
        if (GRID.contains(x, y)) return Target.GRID
        return Target.NONE
    }

    private fun channelAt(x: Float, y: Float): Int {
        if (display == 3) {
            val vis = N shr zoom
            val i = floor((x - GX) / GRID.width() * vis).toInt()
            return if (i < 0) -1 else min(N - 1, block * vis + i)
        }
        val col = floor((x - GX) / CW).toInt()
        val row = floor((y - GY) / CH).toInt()
        if (col !in 0 until COLS || row < 0) return -1
        return (row * COLS + col).takeIf { it < N } ?: -1
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val x = dx(e.x); val y = dy(e.y)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                target = hit(x, y)
                lastX = x; lastY = y; downX = x; downY = y; moved = false
                when (target) {
                    Target.GRID -> selectAt(x, y)
                    Target.CLR -> clearDown = true
                    Target.EXIT -> exitDown = true
                    else -> {}
                }
                invalidate()
                return target != Target.NONE
            }
            MotionEvent.ACTION_MOVE -> {
                val d = (x - lastX) - (y - lastY)
                lastX = x; lastY = y
                if (abs(x - downX) + abs(y - downY) > 4f) moved = true
                drag(target, d, x, y)
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (!moved) tap(target)
                clearDown = false
                exitDown = false
                target = Target.NONE
                savePrefs()
                invalidate()
                performClick()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                clearDown = false
                exitDown = false
                target = Target.NONE
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(e)
    }

    override fun performClick(): Boolean = super.performClick()

    /** Mouse on a tablet: hover previews a channel, the wheel turns the knob under the pointer. */
    override fun onGenericMotionEvent(e: MotionEvent): Boolean {
        if (e.isFromSource(InputDevice.SOURCE_CLASS_POINTER)) {
            val x = dx(e.x); val y = dy(e.y)
            when (e.actionMasked) {
                MotionEvent.ACTION_HOVER_MOVE -> {
                    val h = if (GRID.contains(x, y)) channelAt(x, y) else -1
                    if (h != hoverCh) { hoverCh = h; invalidate() }
                    return true
                }
                MotionEvent.ACTION_HOVER_EXIT -> {
                    if (hoverCh != -1) { hoverCh = -1; invalidate() }
                    return true
                }
                MotionEvent.ACTION_SCROLL -> {
                    val v = e.getAxisValue(MotionEvent.AXIS_VSCROLL) + e.getAxisValue(MotionEvent.AXIS_HSCROLL)
                    if (v == 0f) return false
                    val notch = if (v > 0) 1 else -1
                    val t = hit(x, y)
                    when (t) {
                        Target.INTENSITY -> intensity = (intensity + notch * 3f / 40f).coerceIn(0f, 3f)
                        Target.FOCUS -> focus = (focus + notch / 40f).coerceIn(0f, 1f)
                        Target.ILLUM -> illum = (illum + notch / 40f).coerceIn(0f, 1f)
                        Target.TIMEDIV -> drag(t, notch * 26f, x, y)
                        Target.POSITION -> drag(t, notch * 16f, x, y)
                        Target.SOURCE -> drag(t, notch * 22f, x, y)
                        Target.CHANNEL -> drag(t, notch * 9f, x, y)
                        else -> return false
                    }
                    savePrefs()
                    invalidate()
                    return true
                }
            }
        }
        return super.onGenericMotionEvent(e)
    }

    private fun selectAt(x: Float, y: Float) {
        val i = channelAt(x, y)
        if (i >= 0 && i != channel) { channel = i; invalidate() }
    }

    private fun drag(t: Target, d: Float, x: Float, y: Float) {
        val vis = N shr zoom
        when (t) {
            Target.INTENSITY -> intensity = (intensity + d * 3f / 180f).coerceIn(0f, 3f)
            Target.FOCUS -> focus = (focus + d / 180f).coerceIn(0f, 1f)
            Target.ILLUM -> illum = (illum + d / 180f).coerceIn(0f, 1f)
            Target.TIMEDIV -> {
                zoomAcc += d
                val old = zoom
                while (zoomAcc >= 26f) { zoomAcc -= 26f; zoom = min(5, zoom + 1) }
                while (zoomAcc <= -26f) { zoomAcc += 26f; zoom = max(0, zoom - 1) }
                if (zoom != old) block = channel / (N shr zoom) // zooming keeps the channel on screen
            }
            Target.POSITION -> {
                posAcc += d
                val before = block
                while (posAcc >= 16f) { posAcc -= 16f; block++ }
                while (posAcc <= -16f) { posAcc += 16f; block = max(0, block - 1) }
                block = min(block, N / vis - 1)
                if (block != before) channel = block * vis // POSITION takes the channel to the block start
            }
            Target.SOURCE -> {
                srcAcc += d
                while (srcAcc >= 22f) { srcAcc -= 22f; onSourceStep?.invoke(1) }
                while (srcAcc <= -22f) { srcAcc += 22f; onSourceStep?.invoke(-1) }
            }
            Target.CHANNEL -> {
                chAcc += d
                val before = channel
                while (chAcc >= 9f) { chAcc -= 9f; channel = min(N - 1, channel + 1) }
                while (chAcc <= -9f) { chAcc += 9f; channel = max(0, channel - 1) }
                if (channel != before) block = channel / vis // past the block edge, POSITION follows
            }
            Target.GRID -> selectAt(x, y)
            else -> return
        }
        invalidate()
    }

    private fun tap(t: Target) {
        val now = SystemClock.elapsedRealtime()
        val double = t == lastTapTarget && now - lastTapTime < 350
        lastTapTarget = t; lastTapTime = now
        when (t) {
            Target.MEM -> memory = !memory
            Target.CLR -> sourceKey?.let { monitor?.clearMemory(it) }
            Target.EXIT -> onExit?.invoke()
            Target.D0, Target.D1, Target.D2, Target.D3 -> display = t.ordinal - Target.D0.ordinal
            Target.POWER -> powerOn = !powerOn
            Target.INTENSITY -> if (double) intensity = 1f
            Target.FOCUS -> if (double) focus = 0.5f
            Target.ILLUM -> if (double) illum = 0.5f
            Target.TIMEDIV -> if (double) { zoom = 0; block = 0 }
            else -> {}
        }
    }

    // ---------------------------------------------------------------- persistence

    private fun loadPrefs() {
        val p = prefs ?: return
        intensity = p.getFloat("scope_intensity", 1f)
        focus = p.getFloat("scope_focus", 0.5f)
        illum = p.getFloat("scope_illum", 0.5f)
        powerOn = p.getBoolean("scope_power", true)
        pwr = if (powerOn) 1f else 0f
        display = p.getInt("scope_display", 0).coerceIn(0, 3)
        memory = p.getBoolean("scope_memory", true)
        zoom = p.getInt("scope_zoom", 0).coerceIn(0, 5)
        channel = p.getInt("scope_channel", 0).coerceIn(0, N - 1)
        block = channel / (N shr zoom)
        invalidate()
    }

    private fun savePrefs() {
        prefs?.edit()
            ?.putFloat("scope_intensity", intensity)
            ?.putFloat("scope_focus", focus)
            ?.putFloat("scope_illum", illum)
            ?.putBoolean("scope_power", powerOn)
            ?.putInt("scope_display", display)
            ?.putBoolean("scope_memory", memory)
            ?.putInt("scope_zoom", zoom)
            ?.putInt("scope_channel", channel)
            ?.apply()
    }

    // ---------------------------------------------------------------- layout constants

    private class P(val x: Float, val y: Float)

    companion object {
        private const val N = 512
        private const val FRAME_MS = 33L
        private const val COLS = 32
        private const val ROWS = 16
        private const val CW = 24f
        private const val CH = 16f
        private const val DW = 922f
        private const val DH = 530f
        private const val GX = 90f
        private const val GY = 96f
        private const val CY = 436f
        private const val PLATE_Y0 = 38f
        private const val SMALL_R = 12f
        private const val BIG_R = 24f
        private const val TD_R = 46f
        private val INK = Color.rgb(44, 42, 38)

        private val SCREEN = RectF(52f, 86f, 870f, 362f)
        private val BEZEL = RectF(32f, 66f, 890f, 382f)
        private val GRID = RectF(GX, GY, GX + COLS * CW, GY + ROWS * CH)

        private val SMALL_KNOBS = arrayOf(P(68f, CY), P(144f, CY), P(220f, CY)) // INTENSITY, FOCUS, SCALE ILLUM
        private val TD = P(306f, 454f)
        private val POS = P(408f, 444f)
        private val KS = P(532f, 444f)
        private val KC = P(626f, CY)
        private val PW = P(864f, 446f)
        private val LAMP = P(864f, 414f)
        private val LINK = P(488f, 440f)

        private val STRIP = RectF(423f, 20f, 567f, 56f)
        private val MEM_R = RectF(431f, 27f, 491f, 49f)
        private val CLR_R = RectF(499f, 27f, 559f, 49f)
        private val EXIT_STRIP = RectF(335f, 20f, 403f, 56f)
        private val EXIT_R = RectF(343f, 27f, 395f, 49f)
        private val FPLATE = RectF(639f, 20f, 890f, 56f)
        private fun fbtn(i: Int) = RectF(649f + i * 59f, 27f, 649f + i * 59f + 54f, 49f)

        private val POS_WIN = RectF(368f, 394f, 448f, 414f)
        private val SRC_WIN = RectF(505f, 394f, 559f, 414f)
        private val CH_WIN = RectF(672f, 422f, 740f, 446f)
        private val VAL_WIN = RectF(754f, 422f, 822f, 446f)
    }
}
