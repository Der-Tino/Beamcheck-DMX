package io.github.dertino.beamcheck

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject

/**
 * A lamp = a group of DMX channels that belong to one fixture, driven by one colour.
 *
 * The layout string has one letter per DMX channel, starting at [address]:
 *   D dimmer · R G B W colour · A amber · U UV · S strobe (0, set by the strobe button) · F full (255) · 0 off
 * Example: a common 8-channel RGBW wash = "DRGBWS00".
 */
data class Lamp(
    var name: String,
    var address: Int,               // 1 … 512
    var layout: String,
    var r: Int = 0, var g: Int = 0, var b: Int = 0, var w: Int = 0,
    var amber: Int = 0, var uv: Int = 0,
    var dimmer: Int = 255,
    var selected: Boolean = true,
    /** Takes part in BLINDER; [blinderCh] = colour channels driven to full ("" = all of R G B W it has). */
    var blinder: Boolean = true,
    var blinderCh: String = "",
    /** Takes part in STROBE; [strobeBlink] = blink by the app even if it has its own S channel. */
    var strobe: Boolean = true,
    var strobeBlink: Boolean = false,
) {
    val channelCount get() = layout.length

    /** Colour channels this lamp has (in RGBWAU order). */
    fun colourChannels() = "RGBWAU".filter { layout.contains(it) }

    fun blinderChannels() = blinderCh.filter { layout.contains(it) }.ifEmpty { "RGBW".filter { layout.contains(it) } }

    /** Strobes with its own S channel (else the app blinks it). */
    fun ownStrobe() = layout.contains('S') && !strobeBlink

    /** BLINDER: the chosen colour channels and any dimmer to full, highest value wins. */
    fun writeBlinder(frame: ByteArray, strobe: Int) {
        val ch = blinderChannels()
        for ((k, c) in layout.withIndex()) {
            val idx = address - 1 + k
            if (idx !in 0 until 512) continue
            val v = when {
                c == 'D' || c == 'F' || ch.contains(c) -> 255
                c == 'S' -> strobe
                else -> 0
            }
            if (v > (frame[idx].toInt() and 0xFF)) frame[idx] = v.toByte()
        }
    }

    /** Writes this lamp into a 512-byte frame; on overlaps the highest value wins. */
    fun writeInto(frame: ByteArray, strobe: Int = 0) {
        val hasDimmer = layout.contains('D')
        val hasWhite = layout.contains('W')
        // a lamp without a white channel shows white through R, G and B
        val rr = if (hasWhite) r else minOf(255, r + w)
        val gg = if (hasWhite) g else minOf(255, g + w)
        val bb = if (hasWhite) b else minOf(255, b + w)
        // without a dimmer channel the dimmer scales the colour
        fun dim(v: Int) = if (hasDimmer) v else v * dimmer / 255
        for ((k, ch) in layout.withIndex()) {
            val idx = address - 1 + k
            if (idx !in 0 until 512) continue
            val v = when (ch) {
                'D' -> dimmer
                'R' -> dim(rr)
                'G' -> dim(gg)
                'B' -> dim(bb)
                'W' -> dim(w)
                'A' -> dim(amber)
                'U' -> dim(uv)
                'S' -> strobe
                'F' -> 255
                else -> 0
            }
            if (v > (frame[idx].toInt() and 0xFF)) frame[idx] = v.toByte()
        }
    }

    /** Colour for the swatch on screen. */
    fun swatch(): Int {
        val k = dimmer / 255f
        val rr = minOf(255, r + w + amber).toFloat()
        val gg = minOf(255, g + w + amber / 2).toFloat()
        val bb = minOf(255, b + w + uv / 2).toFloat()
        return Color.rgb((rr * k).toInt(), (gg * k).toInt(), (bb * k).toInt())
    }

    fun toJson() = JSONObject().apply {
        put("name", name); put("address", address); put("layout", layout)
        put("r", r); put("g", g); put("b", b); put("w", w); put("a", amber); put("u", uv)
        put("dim", dimmer); put("sel", selected)
        put("blinder", blinder); put("blinderCh", blinderCh); put("strobe", strobe); put("strobeBlink", strobeBlink)
    }

    fun setColor(c: IntArray) { r = c[0]; g = c[1]; b = c[2]; w = c[3]; amber = c[4]; uv = c[5] }
    fun color() = intArrayOf(r, g, b, w, amber, uv)

    companion object {
        val VALID = Regex("[DRGBWAUSF0]+")

        fun fromJson(o: JSONObject) = Lamp(
            o.optString("name", "Lamp"), o.optInt("address", 1), o.optString("layout", "RGB"),
            o.optInt("r"), o.optInt("g"), o.optInt("b"), o.optInt("w"), o.optInt("a"), o.optInt("u"),
            o.optInt("dim", 255), o.optBoolean("sel", true),
            o.optBoolean("blinder", true), o.optString("blinderCh", ""),
            o.optBoolean("strobe", true), o.optBoolean("strobeBlink", false),
        )

        fun listToJson(l: List<Lamp>) = JSONArray().apply { l.forEach { put(it.toJson()) } }
        fun listFromJson(s: String?): MutableList<Lamp> {
            if (s.isNullOrEmpty()) return mutableListOf()
            return try {
                val a = JSONArray(s)
                MutableList(a.length()) { fromJson(a.getJSONObject(it)) }
            } catch (_: Exception) { mutableListOf() }
        }
    }
}

/** Quick colours for a band that just needs "blue, please": r, g, b, w, amber, uv. */
object QuickColors {
    val list = listOf(
        "Red" to intArrayOf(255, 0, 0, 0, 0, 0),
        "Amber" to intArrayOf(255, 110, 0, 0, 255, 0),
        "Yellow" to intArrayOf(255, 200, 0, 0, 0, 0),
        "Green" to intArrayOf(0, 255, 0, 0, 0, 0),
        "Cyan" to intArrayOf(0, 255, 255, 0, 0, 0),
        "Blue" to intArrayOf(0, 0, 255, 0, 0, 0),
        "Purple" to intArrayOf(120, 0, 255, 0, 0, 255),
        "Magenta" to intArrayOf(255, 0, 200, 0, 0, 0),
        "White" to intArrayOf(255, 255, 255, 255, 0, 0),
        "Warm" to intArrayOf(255, 140, 40, 160, 120, 0),
        "Off" to intArrayOf(0, 0, 0, 0, 0, 0),
    )
}

/** Dialogs for lamps: colour picker, lamp editor. Built in code, no extra libraries. */
object LampDialogs {

    private fun dp(ctx: Context, v: Int) = (v * ctx.resources.displayMetrics.density).toInt()

    /**
     * Colour picker that applies live: [onChange] runs on every move. Cancel calls [onCancel]
     * if given, otherwise it restores [initial] through [onChange].
     */
    fun pickColor(ctx: Context, title: String, initial: IntArray, onCancel: (() -> Unit)? = null, onChange: (IntArray) -> Unit) {
        val cancel = { if (onCancel != null) onCancel() else onChange(initial.copyOf()) }
        val cur = initial.copyOf()
        val pad = dp(ctx, 16)
        val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad / 2, pad, 0) }
        val preview = View(ctx).apply { minimumHeight = dp(ctx, 36) }
        fun previewColor() = Color.rgb(
            minOf(255, cur[0] + cur[3] + cur[4]), minOf(255, cur[1] + cur[3] + cur[4] / 2), minOf(255, cur[2] + cur[3] + cur[5] / 2),
        )
        fun paintPreview() {
            preview.background = GradientDrawable().apply { setColor(previewColor()); cornerRadius = dp(ctx, 6).toFloat() }
        }
        box.addView(preview, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(ctx, 36)))

        val bars = ArrayList<SeekBar>()
        val labels = ArrayList<TextView>()
        fun syncBars() { for (k in bars.indices) { bars[k].progress = cur[k]; labels[k].text = cur[k].toString() } }

        // quick colours
        val grid = GridLayout(ctx).apply { columnCount = 4; setPadding(0, pad / 2, 0, pad / 2) }
        for ((name, c) in QuickColors.list) {
            val b = Button(ctx).apply {
                text = ctx.getString(quickColorName(name))
                isAllCaps = false
                textSize = 13f
                val swatch = Color.rgb(minOf(255, c[0] + c[3] + c[4]), minOf(255, c[1] + c[3] + c[4] / 2), minOf(255, c[2] + c[3] + c[5] / 2))
                background = GradientDrawable().apply {
                    setColor(swatch); cornerRadius = dp(ctx, 6).toFloat(); setStroke(dp(ctx, 1), Color.GRAY)
                }
                setTextColor(if (Color.red(swatch) * 0.3 + Color.green(swatch) * 0.59 + Color.blue(swatch) * 0.11 > 140) Color.BLACK else Color.WHITE)
                setOnClickListener { c.copyInto(cur); syncBars(); paintPreview(); onChange(cur.copyOf()) }
            }
            grid.addView(b, GridLayout.LayoutParams().apply {
                width = 0; height = dp(ctx, 40)
                columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                setMargins(dp(ctx, 3), dp(ctx, 3), dp(ctx, 3), dp(ctx, 3))
            })
        }
        box.addView(grid)

        val names = arrayOf("R", "G", "B", "W", "A", "UV")
        for (k in names.indices) {
            val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            row.addView(TextView(ctx).apply { text = names[k]; minWidth = dp(ctx, 28) })
            val sb = SeekBar(ctx).apply { max = 255; progress = cur[k] }
            val lbl = TextView(ctx).apply { minWidth = dp(ctx, 36); gravity = Gravity.END; text = cur[k].toString() }
            sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    cur[k] = p; lbl.text = p.toString(); paintPreview(); onChange(cur.copyOf())
                }
                override fun onStartTrackingTouch(s: SeekBar) {}
                override fun onStopTrackingTouch(s: SeekBar) {}
            })
            bars.add(sb); labels.add(lbl)
            row.addView(sb, LinearLayout.LayoutParams(0, dp(ctx, 40), 1f))
            row.addView(lbl)
            box.addView(row)
        }
        paintPreview()

        AlertDialog.Builder(ctx)
            .setTitle(title)
            .setView(ScrollView(ctx).apply { addView(box) })
            .setPositiveButton(R.string.ok, null)
            .setNegativeButton(R.string.cancel) { _, _ -> cancel() }
            .setOnCancelListener { cancel() }
            .show()
    }

    private fun quickColorName(n: String) = when (n) {
        "Red" -> R.string.col_red
        "Amber" -> R.string.col_amber
        "Yellow" -> R.string.col_yellow
        "Green" -> R.string.col_green
        "Cyan" -> R.string.col_cyan
        "Blue" -> R.string.col_blue
        "Purple" -> R.string.col_purple
        "Magenta" -> R.string.col_magenta
        "White" -> R.string.col_white
        "Warm" -> R.string.col_warm
        else -> R.string.col_off
    }

    /** Add or edit a lamp. [onDelete] is null for a new lamp. */
    fun editLamp(ctx: Context, lamp: Lamp?, nextAddress: Int, onSave: (Lamp) -> Unit, onDelete: (() -> Unit)?) {
        val pad = dp(ctx, 16)
        val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad / 2, pad, 0) }
        fun label(res: Int) = TextView(ctx).apply { setText(res); setPadding(0, pad / 2, 0, 0) }
        val name = EditText(ctx).apply { setText(lamp?.name ?: ctx.getString(R.string.lamp_default_name)); inputType = InputType.TYPE_CLASS_TEXT }
        val addr = EditText(ctx).apply { setText((lamp?.address ?: nextAddress).toString()); inputType = InputType.TYPE_CLASS_NUMBER }
        val layout = EditText(ctx).apply {
            setText(lamp?.layout ?: "RGB")
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
        }
        box.addView(label(R.string.lamp_name)); box.addView(name)
        box.addView(label(R.string.lamp_address)); box.addView(addr)
        box.addView(label(R.string.lamp_layout)); box.addView(layout)
        // common layouts in one tap
        val quick = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        for (q in listOf("RGB", "RGBW", "DRGB", "DRGBW", "DRGBWS00")) {
            quick.addView(Button(ctx, null, android.R.attr.borderlessButtonStyle).apply {
                text = q; isAllCaps = false; textSize = 12f
                setOnClickListener { layout.setText(q) }
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        box.addView(quick)
        box.addView(TextView(ctx).apply { setText(R.string.lamp_layout_help); alpha = 0.65f; textSize = 12f })

        val b = AlertDialog.Builder(ctx)
            .setTitle(if (lamp == null) R.string.lamp_add else R.string.lamp_edit)
            .setView(ScrollView(ctx).apply { addView(box) })
            .setPositiveButton(R.string.ok) { _, _ ->
                val lay = layout.text.toString().uppercase().replace(" ", "")
                val a = addr.text.toString().toIntOrNull()?.coerceIn(1, 512) ?: 1
                val l = (lamp ?: Lamp("", a, "RGB")).also {
                    it.name = name.text.toString().ifBlank { ctx.getString(R.string.lamp_default_name) }
                    it.address = a
                    it.layout = if (lay.matches(Lamp.VALID)) lay else "RGB"
                }
                onSave(l)
            }
            .setNegativeButton(R.string.cancel, null)
        if (onDelete != null) b.setNeutralButton(R.string.delete) { _, _ -> onDelete() }
        b.show()
    }
}
