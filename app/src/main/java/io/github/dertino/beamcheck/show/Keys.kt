package io.github.dertino.beamcheck.show

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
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
     * Paints one silicone key (Wolfmix / TPU style) centred in [r].
     * [col] = its colour, null = plain grey rubber. Not [chosen]: the colour dark and a bit milky,
     * like an unlit pad. Chosen: the full colour, near white in the middle (lit from behind) and a
     * glow onto the panel. [inset] dp is left free around the key inside [r]; the glow reaches
     * [glow] dp beyond the key (keep it ≤ inset in a View, more is fine on a free canvas).
     */
    fun paint(c: Canvas, r: RectF, d: Float, col: Int?, chosen: Boolean = false, pressed: Boolean = false,
              radiusDp: Float = 9f, inset: Float = 6f, glow: Float = 6f) {
        val rad = radiusDp * d
        val gap = 2.5f * d
        val k = RectF(r.left + inset * d, r.top + inset * d, r.right - inset * d, r.bottom - inset * d)
        val lit = col != null && (chosen || pressed)
        fill.shader = null; fill.maskFilter = null
        // glow onto the panel
        if (lit && glow > 0f) {
            val steps = 8
            for (i in steps downTo 1) {
                val g = gap + glow * d * i / steps
                val a = (0.34f * Math.pow(1.0 - (i - 1.0) / steps, 1.5)).toFloat()
                fill.color = (col!! and 0x00FFFFFF) or ((a * 255).toInt() shl 24)
                c.drawRoundRect(RectF(k.left - g, k.top - g, k.right + g, k.bottom + g), rad + g, rad + g, fill)
            }
        }
        // cut-out in the panel: a dark gap (light leaks into it when lit), light lower lip
        fill.color = if (lit) mix(col!!, Color.BLACK, 0.55f) else 0xFF060708.toInt()
        val hole = RectF(k.left - gap, k.top - gap, k.right + gap, k.bottom + gap)
        c.drawRoundRect(hole, rad + gap, rad + gap, fill)
        line.strokeWidth = 0.8f * d; line.color = 0x12FFFFFF
        c.drawRoundRect(RectF(hole.left, hole.top + 0.8f * d, hole.right, hole.bottom + 0.8f * d), rad + gap, rad + gap, line)
        if (pressed) k.inset(0.6f * d, 0.6f * d)
        val body = when {
            col == null -> if (pressed) 0xFF383C42.toInt() else 0xFF2C2F34.toInt()
            lit -> col
            else -> mix(mix(col, Color.BLACK, 0.62f), 0xFF464646.toInt(), 0.18f)
        }
        // body: lit = white core → full colour; unlit = matte, a little lighter in the middle
        val ky = k.top + k.height() * (if (lit) 0.47f else 0.42f)
        val rg = if (lit) RadialGradient(k.centerX(), ky, k.height() * 0.72f,
            intArrayOf(mix(col!!, Color.WHITE, 0.72f), mix(col, Color.WHITE, 0.35f), col, mix(col, Color.BLACK, 0.12f)),
            floatArrayOf(0f, 0.30f, 0.70f, 1f), Shader.TileMode.CLAMP)
        else RadialGradient(k.centerX(), ky, k.height() * 0.75f,
            intArrayOf(mix(body, Color.WHITE, 0.10f), body, mix(body, Color.BLACK, 0.25f)),
            floatArrayOf(0f, 0.75f, 1f), Shader.TileMode.CLAMP)
        // stretch the round light to the key's shape (wide keys)
        rg.setLocalMatrix(android.graphics.Matrix().apply { setScale(k.width() / k.height(), 1f, k.centerX(), ky) })
        fill.shader = rg
        c.drawRoundRect(k, rad, rad, fill)
        // silicone dome: faint sheen on top, darker towards the bottom
        fill.shader = LinearGradient(0f, k.top, 0f, k.bottom,
            intArrayOf(if (lit) 0x24FFFFFF else 0x1AFFFFFF, 0x00FFFFFF, if (lit) 0x1A000000 else 0x38000000),
            floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        c.drawRoundRect(k, rad, rad, fill)
        fill.shader = null
        // soft rim
        line.strokeWidth = 1.4f * d
        line.color = (mix(body, Color.WHITE, if (lit) 0.55f else 0.25f) and 0x00FFFFFF) or (if (lit) 0xB3000000.toInt() else 0x73000000)
        c.drawRoundRect(RectF(k.left + d, k.top + d, k.right - d, k.bottom - d), rad - d, rad - d, line)
    }

    /** Text on a chosen (bright) key is dark; on stored keys and rubber it is light. */
    const val DARK_INK = 0xFF141414.toInt()

    private class KeyDrawable(val d: Float, val col: Int?, val chosen: Boolean, val pressed: Boolean, val radiusDp: Float) : Drawable() {
        override fun draw(canvas: Canvas) = paint(canvas, RectF(bounds), d, col, chosen, pressed, radiusDp, inset = 5f, glow = 5f)
        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(colorFilter: ColorFilter?) {}
        @Deprecated("Deprecated in Java")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    /** Key background: lit in [lit], or plain rubber (null) that lights up in amber while pressed. */
    fun face(ctx: Context, lit: Int?, radiusDp: Float = 8f): Drawable {
        val d = ctx.resources.displayMetrics.density
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), KeyDrawable(d, lit ?: 0xFF8A919B.toInt(), true, true, radiusDp))
            addState(intArrayOf(), KeyDrawable(d, lit, lit != null, false, radiusDp))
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
        v.setPadding(v.paddingLeft.coerceAtLeast((14 * d).toInt()), (3 * d).toInt(),
            v.paddingRight.coerceAtLeast((14 * d).toInt()), (3 * d).toInt())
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
        override fun draw(canvas: Canvas) = paint(canvas, RectF(bounds), d, lit, chosen, pressed, inset = 5f, glow = 5f)
        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(colorFilter: ColorFilter?) {}
        @Deprecated("Deprecated in Java")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }
}
