package io.github.dertino.beamcheck.show

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView

/**
 * A selector switch: positions side by side in one dark frame, exactly one is set and lit in its
 * colour – like the mode switch on a desk, not separate keys.
 */
class Selector(ctx: Context, labels: List<String>, private val colors: List<Int>, private val onPick: (Int) -> Unit) : LinearLayout(ctx) {
    private val d = ctx.resources.displayMetrics.density
    private val items = ArrayList<TextView>()
    var index = 0
        private set

    init {
        orientation = HORIZONTAL
        background = GradientDrawable().apply {
            cornerRadius = 11f * d; setColor(0xFF0B0D10.toInt()); setStroke((1.2f * d).toInt(), 0xFF3A414B.toInt())
        }
        setPadding((2 * d).toInt(), (2 * d).toInt(), (2 * d).toInt(), (2 * d).toInt())
        for ((i, l) in labels.withIndex()) {
            val t = TextView(ctx).apply {
                text = l; textSize = 16f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
                setPadding((16 * d).toInt(), 0, (16 * d).toInt(), 0)
                isClickable = true
                setOnClickListener { if (index != i) { select(i); onPick(i) } }
            }
            items.add(t)
            addView(t, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
        }
        select(0)
    }

    fun select(i: Int) {
        index = i
        for ((k, t) in items.withIndex()) {
            if (k == i) { t.background = Keys.face(context, colors[k], 8f); t.setTextColor(Keys.DARK_INK) }
            else { t.background = null; t.setTextColor(0xFF9AA0A8.toInt()) }
        }
    }
}
