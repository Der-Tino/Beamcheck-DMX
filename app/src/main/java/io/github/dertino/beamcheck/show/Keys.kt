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

    /** Text colour that reads on a lit key of colour [c]. */
    fun ink(c: Int) = if (lum(c) > 0.5f) 0xFF111111.toInt() else 0xFFFFFFFF.toInt()

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    /**
     * Paints one key into [r] (the whole cell incl. its well).
     * [lit] = colour it glows in, null = black rubber; [dim] = stored but not playing (pads);
     * [glow] = halo around it (the playing pad).
     */
    fun paint(c: Canvas, r: RectF, d: Float, lit: Int?, pressed: Boolean = false, dim: Boolean = false, glow: Boolean = false, radiusDp: Float = 8f) {
        val well = 3f * d
        val rad = radiusDp * d
        // well with relief: dark recess, light lower lip
        fill.shader = null
        fill.color = 0xFF08090B.toInt()
        c.drawRoundRect(r, rad + well, rad + well, fill)
        line.strokeWidth = 1f * d
        line.color = 0x8C4A5058.toInt()
        c.drawRoundRect(RectF(r.left + 0.5f * d, r.top + 1.5f * d, r.right - 0.5f * d, r.bottom - 0.5f * d), rad + well, rad + well, line)
        val k = RectF(r.left + well, r.top + well, r.right - well, r.bottom - well - 0.5f * d)
        if (pressed) k.inset(0.8f * d, 0.8f * d)
        if (glow && lit != null) {
            fill.color = (lit and 0x00FFFFFF) or 0x66000000
            fill.maskFilter = android.graphics.BlurMaskFilter(8f * d, android.graphics.BlurMaskFilter.Blur.OUTER)
            c.drawRoundRect(k, rad, rad, fill)
            fill.maskFilter = null
        }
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
        } else {
            val base = if (dim) mix(lit, Color.BLACK, 0.5f) else if (pressed) mix(lit, Color.BLACK, 0.15f) else lit
            val centre = if (dim) mix(base, Color.WHITE, 0.28f) else mix(lit, Color.WHITE, 0.72f)
            fill.shader = RadialGradient(cx, cy, radius,
                intArrayOf(centre, mix(base, centre, 0.45f), base, mix(base, Color.BLACK, 0.2f)),
                floatArrayOf(0f, 0.35f, 0.78f, 1f), Shader.TileMode.CLAMP)
            c.drawRoundRect(k, rad, rad, fill)
            fill.shader = null
            // soft light rim, like silicone
            line.strokeWidth = 3f * d
            line.color = (mix(base, Color.WHITE, 0.45f) and 0x00FFFFFF) or 0x8C000000.toInt()
            c.drawRoundRect(RectF(k.left + 2f * d, k.top + 2f * d, k.right - 2f * d, k.bottom - 2f * d), rad - d, rad - d, line)
            line.strokeWidth = 1f * d
            line.color = mix(base, Color.BLACK, 0.4f)
            c.drawRoundRect(RectF(k.left + 0.5f * d, k.top + 0.5f * d, k.right - 0.5f * d, k.bottom - 0.5f * d), rad, rad, line)
        }
    }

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

    /** A colour swatch: a pad lit in its colour (black = an unlit rubber pad). */
    fun swatch(ctx: Context, color: Int) = face(ctx, if ((color and 0xFFFFFF) == 0) null else color)
}
