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

    /** Columns: 8, 16, 32 or 0 = as many as fit (cells at least ~44 dp wide). */
    var columnSetting = 0
        set(value) { field = value; requestLayout(); invalidate() }

    private val columns: Int
        get() {
            if (columnSetting > 0) return columnSetting
            val w = (if (width > 0) width else resources.displayMetrics.widthPixels) / density - LABEL_DP
            return when { w >= 32 * 40 -> 32; w >= 16 * 40 -> 16; else -> 8 }
        }

    /** Smallest cell height: below that the grid scrolls instead of shrinking further. */
    private val minCell = 22f * density
    private val labelW get() = if (columns >= 16) LABEL_DP * density else 0f
    /** Column numbers above the grid (+1 … +cols) whenever the cells are too small for their own number. */
    private val headerH get() = if (labelW > 0f) 16f * density else 0f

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
        val min = (rows * minCell).toInt() + (headerH).toInt() + 1
        // fill the free space (ScrollView fillViewport passes it as EXACTLY); scroll only below the minimum
        val h = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY) maxOf(MeasureSpec.getSize(heightMeasureSpec), min) else min
        setMeasuredDimension(width, h)
    }

    override fun onDraw(canvas: Canvas) {
        val now = SystemClock.elapsedRealtime()
        val cols = columns
        val rows = 512 / cols
        val lw = labelW
        val hh = headerH
        val cellW = (width - lw) / cols
        val cellH = (height - hh) / rows
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

        // channel number in every cell when it fits; the value below/right of it
        val small = minOf(10f * density, cellH * 0.34f, cellW * 0.28f)
        val showNumbers = small >= 7f * density
        val big = minOf(cellW * 0.4f, (if (showNumbers) cellH * 0.48f else cellH * 0.55f), 16f * density)
        valuePaint.textSize = big; zeroPaint.textSize = big

        // header: column offsets, so row label + column = channel
        numberPaint.textSize = minOf(10f * density, hh * 0.7f)
        numberPaint.textAlign = Paint.Align.CENTER
        for (c in 0 until cols) canvas.drawText("+$c", lw + c * cellW + cellW / 2, hh * 0.75f, numberPaint)
        numberPaint.textAlign = Paint.Align.LEFT
        if (lw > 0f) for (r in 0 until rows) {
            numberPaint.textSize = minOf(11f * density, cellH * 0.45f)
            canvas.drawText((r * cols + 1).toString(), 3 * density, hh + r * cellH + cellH / 2 + numberPaint.textSize / 3, numberPaint)
        }
        numberPaint.textSize = small

        for (i in 0 until 512) {
            val col = i % cols
            val row = i / cols
            val left = lw + col * cellW
            val top = hh + row * cellH
            val v = values[i]

            if (v > 0) {
                val barH = cellH * v / 255f
                canvas.drawRect(left, top + cellH - barH, left + cellW, top + cellH, if (stale) stalePaint else barPaint)
            }
            if (!stale && now - changedAt[i] < FLASH_MS) {
                canvas.drawRect(left, top, left + cellW, top + cellH, flashPaint)
            }
            if (showNumbers) canvas.drawText((i + 1).toString(), left + 3 * density, top + small + 1.5f * density, numberPaint)
            val text = when (format) {
                Format.DEC -> v.toString()
                Format.HEX -> "%02X".format(v)
                Format.PERCENT -> if (cellW < 34f * density) ((v * 100 + 127) / 255).toString() else "${(v * 100 + 127) / 255}%"
            }
            val y = if (showNumbers) top + cellH - cellH * 0.14f else top + cellH / 2 + big / 3
            canvas.drawText(text, left + cellW / 2, y, if (v == 0 || stale) zeroPaint else valuePaint)
        }
        for (c in 0..cols) canvas.drawLine(lw + c * cellW, hh, lw + c * cellW, height.toFloat(), gridPaint)
        for (r in 0..rows) canvas.drawLine(lw, hh + r * cellH, width.toFloat(), hh + r * cellH, gridPaint)
    }

    companion object {
        private const val FLASH_MS = 400L
        private const val LABEL_DP = 30f
    }
}
