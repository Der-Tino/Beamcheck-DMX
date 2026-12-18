package io.github.dertino.beamcheck

import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Drawing helpers for the Tinotronix scope, ported from the MIDI ArtNet Bridge plugin
 * (editor.rs: grad_rounded, glow_disc, shadow_disc, shaded_disc, knurl, scope_knob,
 * timediv_dial, pistachio_plate, bakelite_button, weathering …).
 * All coordinates are in the scope's design units; the caller scales the canvas.
 */
object ScopeDraw {

    fun rgb(r: Int, g: Int, b: Int) = Color.rgb(r, g, b)
    fun rgba(r: Int, g: Int, b: Int, a: Int) = Color.argb(a.coerceIn(0, 255), r, g, b)
    fun gray(v: Int) = Color.rgb(v, v, v)

    /** egui's gamma_multiply: scales the colour's opacity. */
    fun fade(c: Int, f: Float) = Color.argb((Color.alpha(c) * f).toInt().coerceIn(0, 255), Color.red(c), Color.green(c), Color.blue(c))

    val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.BUTT }
    val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.MONOSPACE }
    private val rect = RectF()

    fun line(c: Canvas, x0: Float, y0: Float, x1: Float, y1: Float, w: Float, col: Int, round: Boolean = false) {
        stroke.shader = null
        stroke.strokeWidth = w
        stroke.color = col
        stroke.strokeCap = if (round) Paint.Cap.ROUND else Paint.Cap.BUTT
        c.drawLine(x0, y0, x1, y1, stroke)
    }

    fun circle(c: Canvas, x: Float, y: Float, r: Float, col: Int) {
        fill.shader = null
        fill.color = col
        c.drawCircle(x, y, r, fill)
    }

    fun ring(c: Canvas, x: Float, y: Float, r: Float, w: Float, col: Int) {
        stroke.shader = null
        stroke.strokeWidth = w
        stroke.color = col
        c.drawCircle(x, y, r, stroke)
    }

    fun roundRect(c: Canvas, r: RectF, rad: Float, col: Int) {
        fill.shader = null
        fill.color = col
        c.drawRoundRect(r, rad, rad, fill)
    }

    fun roundStroke(c: Canvas, r: RectF, rad: Float, w: Float, col: Int) {
        stroke.shader = null
        stroke.strokeWidth = w
        stroke.color = col
        c.drawRoundRect(r, rad, rad, stroke)
    }

    /** Vertical gradient in a rounded rectangle. */
    fun gradRounded(c: Canvas, r: RectF, rad: Float, top: Int, bottom: Int) {
        fill.color = Color.WHITE
        fill.shader = LinearGradient(0f, r.top, 0f, r.bottom, top, bottom, Shader.TileMode.CLAMP)
        c.drawRoundRect(r, rad, rad, fill)
        fill.shader = null
    }

    /** Radial gradient (centre → edge) in a rounded rectangle. */
    fun radialRounded(c: Canvas, r: RectF, rad: Float, cx: Float, cy: Float, inner: Int, outer: Int) {
        val reach = sqrt((r.width() / 2) * (r.width() / 2) + (r.height() / 2) * (r.height() / 2))
        fill.color = Color.WHITE
        fill.shader = RadialGradient(cx, cy, reach, inner, outer, Shader.TileMode.CLAMP)
        c.drawRoundRect(r, rad, rad, fill)
        fill.shader = null
    }

    /** Elliptical darkening towards the edge of the curved glass. */
    fun rimFade(c: Canvas, r: RectF, rad: Float, edge: Int) {
        val g = RadialGradient(
            0f, 0f, 1f,
            intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, fade(edge, 0.3f), edge),
            floatArrayOf(0f, 0.62f, 0.88f, 1f), Shader.TileMode.CLAMP,
        )
        val m = android.graphics.Matrix()
        m.setScale(r.width() / 2 * 1.08f, r.height() / 2 * 1.12f)
        m.postTranslate(r.centerX(), r.centerY())
        g.setLocalMatrix(m)
        fill.color = Color.WHITE
        fill.shader = g
        c.drawRoundRect(r, rad, rad, fill)
        fill.shader = null
    }

    /** Light glow: colour in the middle fading smoothly (quadratically) to nothing at r. */
    fun glowDisc(c: Canvas, x: Float, y: Float, r: Float, col: Int) {
        if (r <= 0f) return
        fill.color = Color.WHITE
        fill.shader = RadialGradient(
            x, y, r,
            intArrayOf(col, fade(col, 0.5625f), fade(col, 0.25f), fade(col, 0.0625f), Color.TRANSPARENT),
            floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f), Shader.TileMode.CLAMP,
        )
        c.drawCircle(x, y, r, fill)
        fill.shader = null
    }

    /** Soft drop shadow under a disc. */
    fun shadowDisc(c: Canvas, x: Float, y: Float, r: Float, spread: Float, alpha: Int) {
        val outer = r + spread
        val base = rgba(0, 0, 0, alpha)
        val inner = ((r - 1f).coerceAtLeast(0f) / outer).coerceIn(0f, 0.99f)
        val mid = inner + (1f - inner) * 0.4f
        fill.color = Color.WHITE
        fill.shader = RadialGradient(
            x, y, outer,
            intArrayOf(base, base, fade(base, 0.36f), Color.TRANSPARENT),
            floatArrayOf(0f, inner, mid, 1f), Shader.TileMode.CLAMP,
        )
        c.drawCircle(x, y, outer, fill)
        fill.shader = null
    }

    /** Disc lit from the top left: highlight offset, darker rim. */
    fun shadedDisc(c: Canvas, x: Float, y: Float, r: Float, light: Int, dark: Int) {
        if (r <= 0f) return
        fill.color = Color.WHITE
        fill.shader = RadialGradient(x - r * 0.35f, y - r * 0.4f, r * 1.5f, light, dark, Shader.TileMode.CLAMP)
        c.drawCircle(x, y, r, fill)
        fill.shader = null
        ring(c, x, y, r - 0.3f, 0.9f, dark)
    }

    /** Centre-lit disc (a bulb behind glass). */
    fun radialDisc(c: Canvas, x: Float, y: Float, r: Float, centre: Int, rim: Int) {
        fill.color = Color.WHITE
        fill.shader = RadialGradient(x, y, r, centre, rim, Shader.TileMode.CLAMP)
        c.drawCircle(x, y, r, fill)
        fill.shader = null
    }

    // --- text -----------------------------------------------------------------

    enum class Align { LEFT, CENTER, RIGHT }

    fun textAt(c: Canvas, s: String, x: Float, y: Float, size: Float, col: Int, align: Align = Align.CENTER, tf: Typeface = Typeface.MONOSPACE) {
        text.typeface = tf
        text.textSize = size
        text.color = col
        text.textAlign = when (align) {
            Align.LEFT -> Paint.Align.LEFT
            Align.CENTER -> Paint.Align.CENTER
            Align.RIGHT -> Paint.Align.RIGHT
        }
        val fm = text.fontMetrics
        c.drawText(s, x, y - (fm.ascent + fm.descent) / 2f, text)
    }

    // --- wear ------------------------------------------------------------------

    /** xorshift, identical every frame for the same seed. */
    private class Grain(var s: Int) {
        fun next(): Float {
            s = s xor (s shl 13)
            s = s xor (s ushr 17)
            s = s xor (s shl 5)
            return (s.toUInt() % 10_000u).toFloat() / 10_000f
        }
    }

    /** Fine scratches and specks of dirt, denser towards the bottom. */
    fun weathering(c: Canvas, r: RectF, seed: Int, scratches: Int, specks: Int, light: Boolean, strength: Float) {
        var h = seed * 0x9E3779B9.toInt() xor 0x85EBCA6B.toInt()
        h = h xor (h ushr 15)
        h *= 0xC2B2AE35.toInt()
        h = h xor (h ushr 13)
        val g = Grain(h or 1)
        repeat(4) { g.next() }
        val rgb = if (light) intArrayOf(255, 255, 255) else intArrayOf(0, 0, 0)
        val halo = if (light) 0.35f else 0.3f
        repeat(scratches) {
            val ax = r.left + g.next() * r.width()
            val ay = r.top + g.next() * r.height()
            val ang = Math.toRadians((g.next() * 50f - 25f + if (g.next() > 0.7f) 90f else 0f).toDouble())
            val len = 4f + g.next() * g.next() * 46f
            val dx = cos(ang).toFloat()
            val dy = sin(ang).toFloat()
            val peak = strength * if (light) 5f + g.next() * 11f else 4f + g.next() * 9f
            val w = 0.4f + g.next() * 0.4f
            val segs = 8
            for (k in 0 until segs) {
                val t0 = k.toFloat() / segs
                val t1 = (k + 1).toFloat() / segs
                val fadeK = sin(PI * (t0 + t1) / 2.0).toFloat()
                val al = peak * fadeK
                val x0 = ax + dx * len * t0
                val y0 = ay + dy * len * t0
                val x1 = ax + dx * len * t1
                val y1 = ay + dy * len * t1
                line(c, x0, y0, x1, y1, w + 1.6f, rgba(rgb[0], rgb[1], rgb[2], (al * halo).toInt()))
                line(c, x0, y0, x1, y1, w, rgba(rgb[0], rgb[1], rgb[2], (al * 0.7f).toInt()))
            }
        }
        repeat(specks) {
            val yk = sqrt(g.next())
            val cx = r.left + g.next() * r.width()
            val cy = r.top + yk * r.height()
            val rr = 0.4f + g.next() * g.next() * 1.4f
            val (sc, al) = if (light) intArrayOf(200, 200, 190) to strength * (8f + g.next() * 18f)
            else intArrayOf(40, 32, 20) to strength * (10f + g.next() * 24f)
            circle(c, cx, cy, rr * 2f, rgba(sc[0], sc[1], sc[2], (al * 0.3f).toInt()))
            circle(c, cx, cy, rr, rgba(sc[0], sc[1], sc[2], (al * 0.7f).toInt()))
        }
    }

    private fun seeded(seed: Int): Grain {
        var h = seed * 0x9E3779B9.toInt() xor 0x85EBCA6B.toInt()
        h = h xor (h ushr 15)
        h *= 0xC2B2AE35.toInt()
        h = h xor (h ushr 13)
        return Grain(h or 1).also { repeat(4) { _ -> it.next() } }
    }

    /** A point on the outline of [r] at t (0 … 1, clockwise from top left), pulled in by [inset]. */
    private fun edgePoint(r: RectF, t: Float, inset: Float): FloatArray {
        val w = r.width(); val h = r.height()
        var d = (t - floor(t)) * 2f * (w + h)
        return when {
            d < w -> floatArrayOf(r.left + d, r.top + inset)
            (d - w).also { d = it } < h -> floatArrayOf(r.right - inset, r.top + d)
            (d - h).also { d = it } < w -> floatArrayOf(r.right - d, r.bottom - inset)
            else -> floatArrayOf(r.left + inset, r.bottom - (d - w))
        }
    }

    /**
     * Grime gathered in the edges and corners: a soft dark band plus blotches and specks that
     * get denser towards the edge. Only for software (bitmap) canvases – it uses blur.
     */
    fun grime(c: Canvas, r: RectF, rad: Float, seed: Int, depth: Float, strength: Float, warm: Boolean = true) {
        val g = seeded(seed)
        val dirt = if (warm) intArrayOf(46, 36, 22) else intArrayOf(20, 20, 18)
        val band = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = depth
            color = rgba(dirt[0], dirt[1], dirt[2], (70 * strength).toInt())
            maskFilter = BlurMaskFilter(depth * 0.55f, BlurMaskFilter.Blur.NORMAL)
        }
        c.save()
        c.clipRect(r)
        c.drawRoundRect(RectF(r.left + depth * 0.15f, r.top + depth * 0.15f, r.right - depth * 0.15f, r.bottom - depth * 0.15f), rad, rad, band)
        // corners collect the most
        for ((cx, cy) in listOf(r.left to r.top, r.right to r.top, r.left to r.bottom, r.right to r.bottom)) {
            band.style = Paint.Style.FILL
            band.color = rgba(dirt[0], dirt[1], dirt[2], (55 * strength).toInt())
            c.drawCircle(cx, cy, depth * 1.2f, band)
        }
        val blot = Paint(Paint.ANTI_ALIAS_FLAG).apply { maskFilter = BlurMaskFilter(1.2f, BlurMaskFilter.Blur.NORMAL) }
        val count = ((r.width() + r.height()) * 0.35f * strength).toInt()
        repeat(count) {
            val k = g.next()
            val p = edgePoint(r, g.next(), depth * k * k * 1.4f)
            val rr = 0.5f + g.next() * g.next() * 3.2f
            blot.color = rgba(dirt[0], dirt[1], dirt[2], (strength * (25f + 70f * (1f - k))).toInt())
            c.drawCircle(p[0], p[1], rr, blot)
        }
        c.restore()
    }

    /**
     * Dry brush: broken light streaks where paint rubbed off a raised edge, so the edge catches light.
     */
    fun dryBrush(c: Canvas, r: RectF, seed: Int, strength: Float, light: IntArray = intArrayOf(250, 246, 236)) {
        val g = seeded(seed)
        val perim = 2f * (r.width() + r.height())
        var t = 0f
        while (t < 1f) {
            val segLen = (4f + g.next() * 18f) / perim
            if (g.next() < 0.55f) {
                val inset = 0.6f + g.next() * 1.4f
                val a = edgePoint(r, t, inset)
                val b = edgePoint(r, min(1f, t + segLen), inset)
                // a corner inside the segment: draw only the first leg
                if (abs(a[0] - b[0]) < 0.01f || abs(a[1] - b[1]) < 0.01f) {
                    line(c, a[0], a[1], b[0], b[1], 0.5f + g.next() * 0.9f,
                        rgba(light[0], light[1], light[2], (strength * (40f + g.next() * 90f)).toInt()))
                }
            }
            t += segLen + (2f + g.next() * 10f) / perim
        }
    }

    /** Dirt ring where a knob meets the panel. */
    fun knobDirt(c: Canvas, x: Float, y: Float, r: Float, seed: Int, strength: Float) {
        val g = seeded(seed)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 5f
            color = rgba(46, 36, 22, (60 * strength).toInt())
            maskFilter = BlurMaskFilter(3.5f, BlurMaskFilter.Blur.NORMAL)
        }
        c.drawCircle(x, y, r + 2.5f, p)
        val blot = Paint(Paint.ANTI_ALIAS_FLAG).apply { maskFilter = BlurMaskFilter(1f, BlurMaskFilter.Blur.NORMAL) }
        repeat((r * 2.2f).toInt()) {
            val a = g.next() * 2f * PI.toFloat()
            val d = r + 1f + g.next() * g.next() * 9f
            blot.color = rgba(40, 32, 20, (strength * (30f + 60f * g.next())).toInt())
            c.drawCircle(x + cos(a) * d, y + sin(a) * d, 0.5f + g.next() * 1.6f, blot)
        }
    }

    /** Glass grime: greasy finger smudges and dust that settled near the frame. */
    fun glassGrime(c: Canvas, r: RectF, seed: Int, strength: Float) {
        val g = seeded(seed)
        val smudge = Paint(Paint.ANTI_ALIAS_FLAG).apply { maskFilter = BlurMaskFilter(10f, BlurMaskFilter.Blur.NORMAL) }
        repeat(5) {
            val cx = r.left + g.next() * r.width()
            val cy = r.top + (0.35f + 0.65f * g.next()) * r.height()
            val rw = 14f + g.next() * 26f
            val rh = rw * (0.5f + g.next() * 0.4f)
            smudge.color = rgba(220, 230, 225, (strength * (6f + g.next() * 8f)).toInt())
            c.save()
            c.rotate(g.next() * 180f, cx, cy)
            c.drawOval(RectF(cx - rw, cy - rh, cx + rw, cy + rh), smudge)
            c.restore()
        }
        val dust = Paint(Paint.ANTI_ALIAS_FLAG).apply { maskFilter = BlurMaskFilter(0.8f, BlurMaskFilter.Blur.NORMAL) }
        val count = (260 * strength).toInt()
        repeat(count) {
            val k = g.next()
            val p = edgePoint(r, g.next(), 2f + 26f * k * k)
            dust.color = rgba(196, 196, 184, (strength * (18f + 40f * (1f - k))).toInt())
            c.drawCircle(p[0], p[1], 0.4f + g.next() * g.next() * 1.3f, dust)
        }
    }

    // --- knobs -----------------------------------------------------------------

    /** Knurled ring between two radii, ribs lit from the top left; turns with angle (rad). */
    fun knurl(c: Canvas, x: Float, y: Float, rIn: Float, rOut: Float, base: Int, light: IntArray, angle: Float) {
        circle(c, x, y, rOut, base)
        val ridges = (rOut * 2.4f).toInt().coerceAtLeast(6)
        val tau = (2 * PI).toFloat()
        for (n in 0 until ridges) {
            val ra = n.toFloat() / ridges * tau + angle
            val dx = cos(ra); val dy = sin(ra)
            val lit = (0.5f - 0.5f * cos(ra + 2.2f)).coerceIn(0f, 1f)
            line(c, x + dx * rIn, y + dy * rIn, x + dx * (rOut - 0.6f), y + dy * (rOut - 0.6f), 1.2f,
                rgba(light[0], light[1], light[2], (30f + 110f * lit).toInt()))
            val sa = ra + 0.5f / ridges * tau
            val sx = cos(sa); val sy = sin(sa)
            line(c, x + sx * (rIn + 0.3f), y + sy * (rIn + 0.3f), x + sx * (rOut - 0.8f), y + sy * (rOut - 0.8f), 0.9f,
                rgba(16, 16, 12, (50f + 70f * (1f - lit)).toInt()))
        }
        ring(c, x, y, rOut - 0.4f, 0.8f, rgba(0, 0, 0, 110))
    }

    private val WHITE_MARK = rgb(244, 240, 230)

    /**
     * Knobs after the Tektronix 475:
     * 0 – INTENSITY / FOCUS / SCALE ILLUM: olive-grey knurled skirt, plain black centre, short white mark
     * 1 – SOURCE / CHANNEL: grey knurled skirt, thin black ring, red knurled knob with a short white bar
     * 2 – POSITION: olive-grey knurled skirt, knurled tan cap with a white line
     */
    fun scopeKnob(c: Canvas, x: Float, y: Float, r: Float, angleDeg: Float, kind: Int) {
        val a = Math.toRadians(angleDeg.toDouble()).toFloat()
        val dx = cos(a); val dy = sin(a)
        shadowDisc(c, x + 0.8f, y + 2.4f, r, 4f, 90)
        when (kind) {
            0 -> {
                knurl(c, x, y, r * 0.66f, r, rgb(78, 80, 64), intArrayOf(168, 170, 146), a)
                val cr = r * 0.64f
                shadedDisc(c, x, y, cr, gray(40), gray(10))
                ring(c, x, y, cr, 0.8f, gray(4))
                line(c, x + dx * (cr - 2.5f), y + dy * (cr - 2.5f), x + dx * (cr + 2.5f), y + dy * (cr + 2.5f), 1.5f, WHITE_MARK)
            }
            1 -> {
                knurl(c, x, y, r * 0.78f, r, rgb(126, 126, 122), intArrayOf(226, 226, 220), a)
                line(c, x + dx * r * 0.8f, y + dy * r * 0.8f, x + dx * (r - 1.2f), y + dy * (r - 1.2f), 1.6f, WHITE_MARK)
                circle(c, x, y, r * 0.76f, gray(14))
                ring(c, x, y, r * 0.76f, 0.8f, rgba(255, 255, 255, 30))
                val cr = r * 0.48f
                circle(c, x + 0.4f, y + 1.2f, cr + 0.6f, rgba(0, 0, 0, 120))
                knurl(c, x, y, cr * 0.82f, cr, rgb(168, 34, 26), intArrayOf(255, 150, 136), a)
                shadedDisc(c, x, y, cr * 0.82f, rgb(222, 68, 56), rgb(130, 20, 14))
                line(c, x + dx * cr * 0.35f, y + dy * cr * 0.35f, x + dx * cr * 0.78f, y + dy * cr * 0.78f, 1.6f, WHITE_MARK)
            }
            else -> {
                knurl(c, x, y, r * 0.74f, r, rgb(78, 80, 64), intArrayOf(168, 170, 146), a)
                val cr = r * 0.72f
                circle(c, x + 0.4f, y + 1f, cr + 0.6f, rgba(0, 0, 0, 110))
                knurl(c, x, y, cr * 0.74f, cr, rgb(170, 146, 98), intArrayOf(236, 220, 180), a)
                shadedDisc(c, x, y, cr * 0.74f, rgb(212, 190, 140), rgb(160, 136, 90))
                line(c, x + dx * cr * 0.2f, y + dy * cr * 0.2f, x + dx * (cr - 1f), y + dy * (cr - 1f), 1.5f, WHITE_MARK)
            }
        }
    }

    /**
     * CH/DIV dial after the 475's TIME/DIV: values and a black scale line printed on the panel
     * under a clear skirt; two black window lines on the skirt frame the chosen value (lit from
     * behind). In the middle: grey knurled knob, black disc with "CH/DIV" / "ZOOM", red trim.
     */
    fun timedivDial(c: Canvas, x: Float, y: Float, r: Float, step: Int, lit: Float, ink: Int) {
        val labels = arrayOf("64", "32", "16", "8", "4", "2")
        fun ang(i: Float) = Math.toRadians((-160.0 + i * 28.0)).toFloat()
        val kr = r * 0.54f
        val numR = r - 9f
        val lineR = kr + 4f
        val s0 = ang(-0.45f); val s1 = ang(5.45f)
        // printed scale line with end stops and a mark per value
        val arc = Path()
        for (k in 0..40) {
            val a = s0 + (s1 - s0) * k / 40f
            val px = x + cos(a) * lineR; val py = y + sin(a) * lineR
            if (k == 0) arc.moveTo(px, py) else arc.lineTo(px, py)
        }
        stroke.shader = null; stroke.strokeWidth = 1.5f; stroke.color = ink; stroke.strokeCap = Paint.Cap.BUTT
        c.drawPath(arc, stroke)
        for (i in labels.indices) {
            val a = ang(i.toFloat())
            line(c, x + cos(a) * lineR, y + sin(a) * lineR, x + cos(a) * (lineR + 3f), y + sin(a) * (lineR + 3f), 1f, ink)
        }
        for (e in floatArrayOf(s0, s1)) {
            line(c, x + cos(e) * lineR, y + sin(e) * lineR, x + cos(e) * (r - 2f), y + sin(e) * (r - 2f), 1.3f, ink)
        }
        val sa = ang(step.toFloat())
        if (lit > 0.02f) glowDisc(c, x + cos(sa) * numR, y + sin(sa) * numR, 9f, rgba(255, 214, 150, (170 * lit).toInt()))
        for (i in labels.indices) {
            val a = ang(i.toFloat())
            textAt(c, labels[i], x + cos(a) * numR, y + sin(a) * numR, 8.5f, ink)
        }
        // clear skirt
        shadowDisc(c, x + 0.5f, y + 1.4f, r, 2.5f, 30)
        circle(c, x, y, r, rgba(240, 244, 236, 16))
        ring(c, x, y, r - 0.5f, 1f, rgba(40, 44, 40, 110))
        ring(c, x, y, r - 1.8f, 0.7f, rgba(40, 44, 40, 35))
        val hl = Path()
        for (k in 0..16) {
            val a = Math.toRadians(-165.0 + 90.0 * k / 16.0).toFloat()
            val px = x + cos(a) * (r - 1.2f); val py = y + sin(a) * (r - 1.2f)
            if (k == 0) hl.moveTo(px, py) else hl.lineTo(px, py)
        }
        stroke.strokeWidth = 1.3f; stroke.color = rgba(255, 255, 255, 130)
        c.drawPath(hl, stroke)
        // window lines on the skirt
        for (sgn in floatArrayOf(-1f, 1f)) {
            val a = sa + sgn * Math.toRadians(10.0).toFloat()
            line(c, x + cos(a) * (kr + 1.5f), y + sin(a) * (kr + 1.5f), x + cos(a) * (r - 1f), y + sin(a) * (r - 1f), 1.3f, ink)
        }
        // the knob, turning with the skirt
        shadowDisc(c, x + 0.8f, y + 2f, kr, 3f, 90)
        knurl(c, x, y, kr * 0.84f, kr, rgb(126, 126, 122), intArrayOf(226, 226, 220), sa)
        val br = kr * 0.84f
        circle(c, x, y, br, gray(16))
        shadedDisc(c, x, y, br - 0.8f, gray(40), gray(14))
        // white ring lettering
        val ringR = br - 4.2f
        fun letters(txt: String, centreDeg: Float, below: Boolean) {
            val stepDeg = 15f
            val n = txt.length
            for (k in txt.indices) {
                val off = (k - (n - 1) / 2f) * stepDeg * if (below) -1f else 1f
                val a = Math.toRadians((centreDeg + off).toDouble()).toFloat() + sa + (PI / 2).toFloat()
                val rot = a + if (below) -(PI / 2).toFloat() else (PI / 2).toFloat()
                c.save()
                c.translate(x + cos(a) * ringR, y + sin(a) * ringR)
                c.rotate(Math.toDegrees(rot.toDouble()).toFloat())
                textAt(c, txt[k].toString(), 0f, 0f, 5.2f, rgb(232, 230, 222))
                c.restore()
            }
        }
        letters("CH/DIV", -90f, false)
        letters("ZOOM", 90f, true)
        // red trim, blank, turning with the knob
        val tr = br * 0.48f
        circle(c, x + 0.4f, y + 1f, tr + 0.8f, rgba(0, 0, 0, 110))
        knurl(c, x, y, tr * 0.78f, tr, rgb(168, 34, 26), intArrayOf(255, 150, 136), sa)
        shadedDisc(c, x, y, tr * 0.78f, rgb(222, 68, 56), rgb(130, 20, 14))
        line(c, x + cos(sa) * tr * 0.3f, y + sin(sa) * tr * 0.3f, x + cos(sa) * tr * 0.72f, y + sin(sa) * tr * 0.72f, 1.4f, rgb(245, 236, 226))
    }

    /** Pistachio anodised plate that carries bakelite buttons. */
    fun pistachioPlate(c: Canvas, r: RectF) {
        for ((g, a) in listOf(2f to 18, 1f to 34)) {
            rect.set(r.left - g, r.top - g + 1.2f, r.right + g, r.bottom + g + 1.2f)
            roundRect(c, rect, 3f + g, rgba(0, 0, 0, a))
        }
        gradRounded(c, r, 3f, rgb(196, 214, 176), rgb(140, 162, 124))
        rect.set(r.left + 2f, r.top + 2f, r.right - 2f, r.centerY())
        gradRounded(c, RectF(rect), 2f, rgba(255, 255, 255, 34), Color.TRANSPARENT)
        rect.set(r.left + 0.4f, r.top + 0.4f, r.right - 0.4f, r.bottom - 0.4f)
        roundStroke(c, rect, 3f, 0.8f, rgba(0, 0, 0, 90))
    }

    /** Yellowed bakelite push button; down = pressed / latched. */
    fun bakeliteButton(c: Canvas, r0: RectF, label: String, down: Boolean, seed: Int) {
        val r = RectF(r0)
        if (down) r.offset(0f, 1.2f)
        if (!down) {
            rect.set(r.left, r.top + 1.8f, r.right, r.bottom + 1.8f)
            roundRect(c, rect, 2.5f, rgba(0, 0, 0, 70))
        }
        if (down) gradRounded(c, r, 2.5f, rgb(206, 192, 142), rgb(222, 210, 164))
        else gradRounded(c, r, 2.5f, rgb(240, 230, 186), rgb(208, 194, 144))
        rect.set(r.left + 0.4f, r.top + 0.4f, r.right - 0.4f, r.bottom - 0.4f)
        roundStroke(c, rect, 2.5f, 0.8f, rgba(70, 56, 24, 110))
        if (!down) line(c, r.left + 3f, r.top + 1f, r.right - 3f, r.top + 1f, 0.8f, rgba(255, 255, 240, 110))
        weathering(c, r, seed, 0, 4, false, 1f)
        textAt(c, label, r.centerX(), r.centerY(), 8.5f, rgb(52, 46, 34))
    }

    /** Black display window with a light caption underneath. */
    fun window(c: Canvas, r: RectF) {
        rect.set(r.left - 1.5f, r.top - 1.5f, r.right + 1.5f, r.bottom + 1.5f)
        roundRect(c, rect, 3f, rgb(120, 116, 106))
        gradRounded(c, r, 2f, rgb(4, 4, 4), rgb(24, 23, 21))
        line(c, r.left + 2f, r.top + 1f, r.right - 2f, r.top + 1f, 1.5f, rgba(0, 0, 0, 160))
    }

    fun lerpColor(a: FloatArray, b: FloatArray, k: Float): Int {
        val t = k.coerceIn(0f, 1f)
        return rgb((a[0] + (b[0] - a[0]) * t).toInt(), (a[1] + (b[1] - a[1]) * t).toInt(), (a[2] + (b[2] - a[2]) * t).toInt())
    }

    fun clampf(v: Float, lo: Float, hi: Float) = max(lo, min(hi, v))
}
