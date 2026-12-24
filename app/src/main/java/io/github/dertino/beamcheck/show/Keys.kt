package io.github.dertino.beamcheck.show

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.widget.TextView

/**
 * One look for everything that can be tapped: a raised key with a light top, a dark bottom
 * edge and a shadow below – pressed it sinks in. Chosen keys are lit (amber, or the colour
 * they stand for), so what is selected never depends on a faint outline.
 */
object Keys {
    /** Plain key on the dark panels (blue-grey steel like the Rack '02 skin). */
    const val STEEL = 0xFF3A414B.toInt()
    /** Chosen: lit amber like a lit key on the plugin faceplate. */
    const val AMBER = 0xFFF0B53A.toInt()
    /** Running effect / chosen beam slot. */
    const val CYAN = 0xFF2FA8E0.toInt()
    const val RED = 0xFFD03030.toInt()

    fun lum(c: Int) = (0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)) / 255f

    fun mix(a: Int, b: Int, t: Float) = Color.rgb(
        (Color.red(a) * (1 - t) + Color.red(b) * t).toInt(),
        (Color.green(a) * (1 - t) + Color.green(b) * t).toInt(),
        (Color.blue(a) * (1 - t) + Color.blue(b) * t).toInt(),
    )

    /** Text colour that reads on [base]. */
    fun ink(base: Int) = if (lum(base) > 0.58f) 0xFF111111.toInt() else 0xFFF2F2F2.toInt()

    private fun body(base: Int, d: Float, r: Float, pressed: Boolean, lit: Boolean): GradientDrawable {
        val top = mix(base, Color.WHITE, if (pressed) 0.02f else 0.22f)
        val mid = base
        val bot = mix(base, Color.BLACK, if (pressed) 0.10f else 0.30f)
        return GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            if (pressed) intArrayOf(bot, mid, top) else intArrayOf(top, mid, bot)).apply {
            cornerRadius = r
            val edge = if (lit) mix(base, Color.WHITE, 0.55f) else mix(base, Color.WHITE, 0.18f)
            setStroke((if (lit) 2f * d else 1f * d).toInt().coerceAtLeast(1), edge)
        }
    }

    /** Key face for [base]; [lit] adds a bright rim (chosen / running). */
    fun face(ctx: Context, base: Int, lit: Boolean = false, radiusDp: Float = 7f): Drawable {
        val d = ctx.resources.displayMetrics.density
        val r = radiusDp * d
        val drop = (3f * d).toInt()
        fun shadow() = GradientDrawable().apply { cornerRadius = r; setColor(0xC0000000.toInt()) }
        val up = LayerDrawable(arrayOf(shadow(), body(base, d, r, false, lit))).apply {
            setLayerInset(0, 0, drop, 0, 0)
            setLayerInset(1, 0, 0, 0, drop)
        }
        val down = LayerDrawable(arrayOf(shadow(), body(mix(base, Color.BLACK, 0.12f), d, r, true, lit))).apply {
            setLayerInset(0, 0, drop, 0, 0)
            setLayerInset(1, 0, drop - (1f * d).toInt(), 0, 0)
        }
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), down)
            addState(intArrayOf(), up)
        }
    }

    /** Styles [v] as a key: plain steel, or lit in [litColor]. */
    fun style(v: TextView, lit: Boolean = false, litColor: Int = AMBER, plain: Int = STEEL) {
        val base = if (lit) litColor else plain
        v.background = face(v.context, base, lit)
        v.setTextColor(ink(base))
        v.stateListAnimator = null
        v.isAllCaps = false
        val d = v.resources.displayMetrics.density
        // room for the bottom edge
        v.setPadding(v.paddingLeft.coerceAtLeast((8 * d).toInt()), (2 * d).toInt(),
            v.paddingRight.coerceAtLeast((8 * d).toInt()), (5 * d).toInt())
        v.backgroundTintList = null as ColorStateList?
    }

    /** A colour swatch that still looks like a key. */
    fun swatch(ctx: Context, color: Int, lit: Boolean = false) = face(ctx, color, lit)
}
