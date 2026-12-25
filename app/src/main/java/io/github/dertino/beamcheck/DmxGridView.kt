package io.github.dertino.beamcheck

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View

/**
 * Live grid of all 512 DMX channels, 8 or 16 per row: channel number, value and a level bar per tile.
 * Cells that just changed light up briefly. Values can be shown as DEC, HEX or percent.
 */
class DmxGridView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null,
) : View(context, attrs) {

    enum class Format { DEC, HEX, PERCENT }

    var format: Format = Format.DEC
        set(value) { field = value; invalidate() }

    /** No signal any more: the last values stay visible, but greyed out. */
    var stale = false
        set(value) { if (field != value) { field = value; invalidate() } }
    private val stalePaint = Paint().apply { color = Color.argb(0x55, 0x80, 0x80, 0x80) }

    private val values = IntArray(512)
    private val changedAt = LongArray(512)
    private var hasData = false

    private val density = resources.displayMetrics.density

    /** Columns: 8, 16, 32 or 0 = as many as fit (8, 12, 16, 24 or 32; tiles at least 46 dp wide). */
    var columnSetting = 0
        set(value) { field = if (value == 8 || value == 16 || value == 32) value else 0; requestLayout(); invalidate() }

    val columns: Int
        get() {
            if (columnSetting > 0) return columnSetting
            val w = (if (width > 0) width else resources.displayMetrics.widthPixels) / density
            return intArrayOf(32, 24, 16, 12, 8).firstOrNull { w >= it * 46f } ?: 8
        }

    /** Every cell is a small tile: channel number top left, value bottom right, level bar along the bottom. */
    private val cellH = 42f * density
    private val gap = 3f * density

    private val bgPaint = Paint().apply { color = Color.rgb(0x15, 0x17, 0x1B) }
    private val tilePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(0x26, 0x2A, 0x30) }
    private val tileEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(0x38, 0x3E, 0x47); style = Paint.Style.STROKE; strokeWidth = 1f * density }
    private val barBack = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(0x1A, 0x1D, 0x22) }
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(0xF0, 0xB5, 0x3A) }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(0x40, 0xF0, 0xB5, 0x3A) }
    private val flashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(0x30, 0xFF, 0xFF, 0xFF) }
    private val numberPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(0xA8, 0xB0, 0xBA); textSize = 13f * density; textAlign = Paint.Align.LEFT
    }
    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = 19f * density; textAlign = Paint.Align.RIGHT; typeface = android.graphics.Typeface.DEFAULT_BOLD
    }
    private val zeroPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(0x5C, 0x62, 0x6B); textSize = 19f * density; textAlign = Paint.Align.RIGHT
    }

    /** Updates the grid; [data] = 512 values or null for "nothing received". */
    fun setData(data: ByteArray?) {
        val now = SystemClock.elapsedRealtime()
        if (data == null) {
            if (hasData) { values.fill(0); hasData = false; invalidate() }
            return
        }
        var changed = !hasData
        for (i in 0 until 512) {
            val v = data[i].toInt() and 0xFF
            if (v != values[i]) {
                if (hasData) changedAt[i] = now
                values[i] = v
                changed = true
            }
        }
        hasData = true
        if (changed || now - changedAt.max() < FLASH_MS) invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val rows = 512 / columns
        val h = (rows * cellH + gap).toInt()
        setMeasuredDimension(width, h)
    }

    override fun onDraw(canvas: Canvas) {
        val now = SystemClock.elapsedRealtime()
        val cols = columns
        val cellW = (width - gap) / cols
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)
        val r = RectF()
        val rad = 4f * density
        val barH = 3f * density
        val vSize = minOf(19f * density, cellW * 0.42f)
        valuePaint.textSize = vSize; zeroPaint.textSize = vSize
        numberPaint.textSize = minOf(13f * density, cellW * 0.3f)
        for (i in 0 until 512) {
            val left = gap + (i % cols) * cellW
            val top = gap + (i / cols) * cellH
            r.set(left, top, left + cellW - gap, top + cellH - gap)
            val v = values[i]
            canvas.drawRoundRect(r, rad, rad, tilePaint)
            if (v > 0 && !stale) {
                // the tile glows a little with the level
                glowPaint.alpha = 20 + v * 70 / 255
                canvas.drawRoundRect(r, rad, rad, glowPaint)
            }
            canvas.drawRoundRect(r, rad, rad, tileEdge)
            if (!stale && now - changedAt[i] < FLASH_MS) canvas.drawRoundRect(r, rad, rad, flashPaint)
            // channel number top left
            canvas.drawText((i + 1).toString(), r.left + 4f * density, r.top + numberPaint.textSize + 1f * density, numberPaint)
            // value in the middle
            val text = when (format) {
                Format.DEC -> v.toString()
                Format.HEX -> "%02X".format(v)
                Format.PERCENT -> "${(v * 100 + 127) / 255}%"
            }
            // value bottom right
            canvas.drawText(text, r.right - 4f * density, r.bottom - barH - 4f * density, if (v == 0 || stale) zeroPaint else valuePaint)
            // level bar along the bottom
            val bl = r.left + 3f * density; val br = r.right - 3f * density; val bb = r.bottom - 2f * density
            canvas.drawRect(bl, bb - barH, br, bb, barBack)
            if (v > 0) canvas.drawRect(bl, bb - barH, bl + (br - bl) * v / 255f, bb, if (stale) stalePaint else barPaint)
        }
    }

    companion object {
        private const val FLASH_MS = 400L
    }
}
