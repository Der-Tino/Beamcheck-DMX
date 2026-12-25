package io.github.dertino.beamcheck.show

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.StateListDrawable
import android.widget.TextView

/**
 * Keys like on a DMX / MIDI controller (Wolfmix W1): every key sits in a dark well with a light
 * lower lip (the relief). Unlit keys are black rubber with a soft rim; lit keys glow from behind –
 * bright in the middle, their own colour towards the edge, a soft light rim like silicone.
 */
object Keys {
    /** Chosen: amber. */
    const val AMBER = 0xFFF0B53A.toInt()
    /** Running effect / chosen beam slot. */
    const val CYAN = 0xFF2FA8E0.toInt()
    const val RED = 0xFFD03030.toInt()

    /** Page colours, like the W1: colour FX cyan, dimmer (beam) FX pink, move FX green, optics orange. */
    const val PAGE_COLOUR = 0xFF4FC8F0.toInt()
    const val PAGE_DIMMER = 0xFFE27BE0.toInt()
    const val PAGE_MOVE = 0xFF8FE07E.toInt()
    const val PAGE_BEAM = 0xFFFFB46A.toInt()
    val PAGES = intArrayOf(PAGE_COLOUR, PAGE_DIMMER, PAGE_MOVE, PAGE_BEAM)

    /** Legend colour of an unlit rubber key. */
    const val LEGEND = 0xFFE6E8EB.toInt()

    fun lum(c: Int) = (0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)) / 255f

    fun mix(a: Int, b: Int, t: Float) = Color.rgb(
        (Color.red(a) * (1 - t) + Color.red(b) * t).toInt(),
        (Color.green(a) * (1 - t) + Color.green(b) * t).toInt(),
        (Color.blue(a) * (1 - t) + Color.blue(b) * t).toInt(),
    )

    /** Text colour on a chosen key of colour [c]: its middle is near white, so dark. */
    @Suppress("UNUSED_PARAMETER")
    fun ink(c: Int) = DARK_INK

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    /**
     * Paints one key into [r] (the whole cell incl. its well).
     * [lit] = its colour, null = black rubber. [dim] = stored but not chosen: the colour at base
     * brightness. Chosen keys (dim = false) are bright: near white in the middle, a light rim and a
     * glow – inside the well, and [glowOut] dp beyond [r] where there is room (the scene pads).
     */
    fun paint(c: Canvas, r: RectF, d: Float, lit: Int?, pressed: Boolean = false, dim: Boolean = false, glowOut: Float = 0f, radiusDp: Float = 8f) {
        val well = 3f * d
        val rad = radiusDp * d
        val k = RectF(r.left + well, r.top + well, r.right - well, r.bottom - well - 0.5f * d)
        val chosen = lit != null && !dim
        fill.shader = null; fill.maskFilter = null
        // glow beyond the cell (pads only)
        if (chosen && glowOut > 0f) {
            val steps = 7
            for (i in steps downTo 1) {
                val g = glowOut * d * i / steps
                fill.color = (lit!! and 0x00FFFFFF) or ((150 * (1f - (i - 1f) / steps) * (1f - (i - 1f) / steps)).toInt() shl 24)
                c.drawRoundRect(RectF(r.left - g, r.top - g, r.right + g, r.bottom + g), rad + well + g, rad + well + g, fill)
            }
        }
        // well with relief: dark recess, light lower lip
        fill.color = 0xFF08090B.toInt()
        c.drawRoundRect(r, rad + well, rad + well, fill)
        if (chosen) {
            // the light spills into the well
            fill.color = (lit!! and 0x00FFFFFF) or 0x8C000000.toInt()
            c.drawRoundRect(RectF(r.left + 0.5f * d, r.top + 0.5f * d, r.right - 0.5f * d, r.bottom - 0.5f * d), rad + well, rad + well, fill)
        } else {
            line.strokeWidth = 1f * d
            line.color = 0x8C4A5058.toInt()
            c.drawRoundRect(RectF(r.left + 0.5f * d, r.top + 1.5f * d, r.right - 0.5f * d, r.bottom - 0.5f * d), rad + well, rad + well, line)
        }
        if (pressed) k.inset(0.8f * d, 0.8f * d)
        val cx = k.centerX(); val cy = k.top + k.height() * 0.46f
        val radius = maxOf(k.width(), k.height()) * 0.68f
        if (lit == null) {
            // black rubber
            val top = if (pressed) 0xFF24272C.toInt() else 0xFF2E3238.toInt()
            fill.shader = RadialGradient(cx, k.top + k.height() * 0.4f, radius * 1.1f,
                intArrayOf(top, 0xFF1C1F23.toInt(), 0xFF141619.toInt()), floatArrayOf(0f, 0.8f, 1f), Shader.TileMode.CLAMP)
            c.drawRoundRect(k, rad, rad, fill)
            fill.shader = null
            line.strokeWidth = 2f * d
            line.color = 0x8C4A4F57.toInt()
            c.drawRoundRect(RectF(k.left + 1.5f * d, k.top + 1.5f * d, k.right - 1.5f * d, k.bottom - 1.5f * d), rad - d, rad - d, line)
            return
        }
        val base: Int; val centre: Int; val mid: Int; val edge: Int; val rim: Int; val rimAlpha: Int; val rimW: Float
        if (chosen) {
            base = if (pressed) mix(lit, Color.BLACK, 0.12f) else lit
            centre = mix(lit, Color.WHITE, 0.9f); mid = mix(lit, Color.WHITE, 0.55f); edge = mix(base, Color.BLACK, 0.08f)
            rim = mix(lit, Color.WHITE, 0.75f); rimAlpha = 0xF2; rimW = 3.5f
        } else {
            base = mix(lit, Color.BLACK, if (pressed) 0.42f else 0.30f)
            centre = mix(lit, Color.WHITE, 0.18f); mid = mix(base, centre, 0.5f); edge = mix(base, Color.BLACK, 0.2f)
            rim = mix(base, Color.WHITE, 0.35f); rimAlpha = 0x80; rimW = 2.5f
        }
        fill.shader = RadialGradient(cx, cy, radius, intArrayOf(centre, mid, base, edge), floatArrayOf(0f, 0.35f, 0.8f, 1f), Shader.TileMode.CLAMP)
        c.drawRoundRect(k, rad, rad, fill)
        fill.shader = null
        // soft light rim, like silicone
        line.strokeWidth = rimW * d
        line.color = (rim and 0x00FFFFFF) or (rimAlpha shl 24)
        c.drawRoundRect(RectF(k.left + 2f * d, k.top + 2f * d, k.right - 2f * d, k.bottom - 2f * d), rad - d, rad - d, line)
        line.strokeWidth = 1f * d
        line.color = mix(base, Color.BLACK, 0.4f)
        c.drawRoundRect(RectF(k.left + 0.5f * d, k.top + 0.5f * d, k.right - 0.5f * d, k.bottom - 0.5f * d), rad, rad, line)
    }

    /** Text on a chosen (bright) key is dark; on stored keys and rubber it is light. */
    const val DARK_INK = 0xFF141414.toInt()

    private class KeyDrawable(val d: Float, val lit: Int?, val pressed: Boolean, val radiusDp: Float) : Drawable() {
        override fun draw(canvas: Canvas) = paint(canvas, RectF(bounds), d, lit, pressed, radiusDp = radiusDp)
        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(colorFilter: ColorFilter?) {}
        @Deprecated("Deprecated in Java")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    /** Key background: [lit] = glow colour or null for black rubber. */
    fun face(ctx: Context, lit: Int?, radiusDp: Float = 8f): Drawable {
        val d = ctx.resources.displayMetrics.density
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), KeyDrawable(d, lit, true, radiusDp))
            addState(intArrayOf(), KeyDrawable(d, lit, false, radiusDp))
        }
    }

    /**
     * Styles [v] as a key: black rubber with a [legend]-coloured label, or lit in [litColor].
     */
    fun style(v: TextView, lit: Boolean = false, litColor: Int = AMBER, legend: Int = LEGEND) {
        v.background = face(v.context, if (lit) litColor else null)
        v.setTextColor(if (lit) ink(litColor) else legend)
        v.stateListAnimator = null
        v.isAllCaps = false
        v.typeface = android.graphics.Typeface.DEFAULT_BOLD
        val d = v.resources.displayMetrics.density
        v.setPadding(v.paddingLeft.coerceAtLeast((10 * d).toInt()), (3 * d).toInt(),
            v.paddingRight.coerceAtLeast((10 * d).toInt()), (4 * d).toInt())
    }

    /** A colour swatch: a pad in its colour at base brightness (black = rubber); [chosen] lights it up. */
    fun swatch(ctx: Context, color: Int, chosen: Boolean = false): Drawable {
        val d = ctx.resources.displayMetrics.density
        val lit = if ((color and 0xFFFFFF) == 0) null else color
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), SwatchDrawable(d, lit, true, chosen))
            addState(intArrayOf(), SwatchDrawable(d, lit, false, chosen))
        }
    }

    private class SwatchDrawable(val d: Float, val lit: Int?, val pressed: Boolean, val chosen: Boolean) : Drawable() {
        override fun draw(canvas: Canvas) = paint(canvas, RectF(bounds), d, lit, pressed, dim = !chosen && !pressed)
        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(colorFilter: ColorFilter?) {}
        @Deprecated("Deprecated in Java")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }
}
