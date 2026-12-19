package io.github.dertino.beamcheck

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View

/**
 * Live grid of all 512 DMX channels: channel number, value and a level bar per cell.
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
    private val columns = 8
    private val cellHeight = 40f * density

    private val bgPaint = Paint().apply { color = Color.rgb(0x1E, 0x1E, 0x1E) }
    private val barPaint = Paint().apply { color = Color.argb(0x99, 0xFF, 0xB3, 0x00) }
    private val flashPaint = Paint().apply { color = Color.argb(0x55, 0xFF, 0xFF, 0xFF) }
    private val gridPaint = Paint().apply { color = Color.rgb(0x33, 0x33, 0x33); strokeWidth = 1f }
    private val numberPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(0x99, 0x99, 0x99); textSize = 10f * density
    }
    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = 15f * density; textAlign = Paint.Align.CENTER
    }
    private val zeroPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(0x66, 0x66, 0x66); textSize = 15f * density; textAlign = Paint.Align.CENTER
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
        setMeasuredDimension(width, (rows * cellHeight).toInt() + 1)
    }

    override fun onDraw(canvas: Canvas) {
        val now = SystemClock.elapsedRealtime()
        val cellW = width.toFloat() / columns
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

        for (i in 0 until 512) {
            val col = i % columns
            val row = i / columns
            val left = col * cellW
            val top = row * cellHeight
            val v = values[i]

            if (v > 0) {
                val barH = cellHeight * v / 255f
                canvas.drawRect(left, top + cellHeight - barH, left + cellW, top + cellHeight, if (stale) stalePaint else barPaint)
            }
            if (!stale && now - changedAt[i] < FLASH_MS) {
                canvas.drawRect(left, top, left + cellW, top + cellHeight, flashPaint)
            }
            canvas.drawText((i + 1).toString(), left + 3 * density, top + 11 * density, numberPaint)
            val text = when (format) {
                Format.DEC -> v.toString()
                Format.HEX -> "%02X".format(v)
                Format.PERCENT -> "${(v * 100 + 127) / 255}%"
            }
            canvas.drawText(text, left + cellW / 2, top + cellHeight - 8 * density, if (v == 0 || stale) zeroPaint else valuePaint)
        }
        for (c in 1 until columns) canvas.drawLine(c * cellW, 0f, c * cellW, height.toFloat(), gridPaint)
        for (r in 0..512 / columns) canvas.drawLine(0f, r * cellHeight, width.toFloat(), r * cellHeight, gridPaint)
    }

    companion object {
        private const val FLASH_MS = 400L
    }
}
