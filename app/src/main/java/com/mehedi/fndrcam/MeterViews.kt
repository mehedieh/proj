package com.mehedi.fndrcam

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Live luma histogram drawn as a dot matrix; the right column turns red when highlights clip. */
class HistogramView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private val density = resources.displayMetrics.density
    private val cols = 32
    private val rows = 9
    private val levels = FloatArray(cols)
    private var clipHi = false
    private var clipLo = false

    private val lit = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(220, 255, 255, 255) }
    private val ghost = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(30, 255, 255, 255) }
    private val red = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#D71921") }

    fun setData(bins: IntArray) {
        if (bins.isEmpty()) return
        val per = max(1, bins.size / cols)
        var total = 0
        for (v in bins) total += v
        if (total <= 0) return
        var peak = 1f
        val tmp = FloatArray(cols)
        for (c in 0 until cols) {
            var s = 0
            for (k in 0 until per) s += bins.getOrElse(c * per + k) { 0 }
            tmp[c] = sqrt(s.toFloat())
            if (tmp[c] > peak) peak = tmp[c]
        }
        for (c in 0 until cols) {
            // ease towards the new value so the bars glide instead of flicker
            levels[c] = levels[c] * 0.4f + (tmp[c] / peak) * 0.6f
        }
        clipHi = bins[bins.size - 1] > total * 0.02f
        clipLo = bins[0] > total * 0.04f
        invalidate()
    }

    /** Draw as a smooth tinted curve (deck style) instead of the dot matrix. */
    var line = false
        set(value) { field = value; invalidate() }
    private val curve = android.graphics.Path()
    private val curvePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 1.8f * density; strokeJoin = Paint.Join.ROUND
    }
    private val basePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(200, 255, 255, 255); strokeWidth = 1.4f * density }
    private var shaderW = 0

    override fun onDraw(canvas: Canvas) {
        if (line) { drawLine(canvas); return }
        val pitchX = width.toFloat() / cols
        val pitchY = height.toFloat() / rows
        val r = minOf(pitchX, pitchY) * 0.34f
        for (c in 0 until cols) {
            val on = (levels[c] * rows).roundToInt()
            val edge = (c == cols - 1 && clipHi) || (c == 0 && clipLo)
            for (row in 0 until rows) {
                val x = c * pitchX + pitchX / 2f
                val y = height - (row * pitchY + pitchY / 2f)
                val p = if (row < on || (edge && row < 2)) (if (edge) red else lit) else ghost
                canvas.drawCircle(x, y, r, p)
            }
        }
    }

    private fun drawLine(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        if (shaderW != width) {
            shaderW = width
            curvePaint.shader = android.graphics.LinearGradient(0f, 0f, w, 0f,
                intArrayOf(Color.parseColor("#3B82F6"), Color.parseColor("#34C759"), Color.parseColor("#FF453A")),
                floatArrayOf(0.15f, 0.5f, 0.85f), android.graphics.Shader.TileMode.CLAMP)
        }
        val base = h - 2f * density
        val top = 3f * density
        curve.reset()
        for (c in 0 until cols) {
            val x = c / (cols - 1f) * w
            val y = base - levels[c] * (base - top)
            if (c == 0) curve.moveTo(x, y) else {
                val px = (c - 1) / (cols - 1f) * w
                val py = base - levels[c - 1] * (base - top)
                curve.cubicTo((px + x) / 2f, py, (px + x) / 2f, y, x, y)
            }
        }
        canvas.drawPath(curve, curvePaint)
        canvas.drawLine(0f, base, w, base, basePaint)
        if (clipHi) canvas.drawCircle(w - 2f * density, top, 2f * density, red)
        if (clipLo) canvas.drawCircle(2f * density, top, 2f * density, red)
    }
}

/**
 * Exposure scale "-3 .. 0 .. +3" with a marker: EV compensation in auto, or the light meter
 * reading in manual (how far the scene is from mid grey).
 */
class ExposureScaleView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private val density = resources.displayMetrics.density
    private var value = 0f
    private var shown = 0f

    private val tick = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(150, 255, 255, 255) }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(200, 255, 255, 255); textSize = 8.5f * density
        textAlign = Paint.Align.CENTER; typeface = Typeface.MONOSPACE
    }
    private val marker = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#D71921") }

    fun setValue(ev: Float) {
        value = ev.coerceIn(-3.4f, 3.4f)
        if (abs(value - shown) > 0.02f) { shown = shown + (value - shown) * 0.6f; invalidate() }
    }

    override fun onDraw(canvas: Canvas) {
        val pad = 6f * density
        val w = width - pad * 2
        val y = height * 0.42f
        for (i in -9..9) {
            val x = pad + (i + 9) / 18f * w
            val major = i % 3 == 0
            canvas.drawCircle(x, y, (if (major) 1.6f else 1f) * density, tick)
            if (major) {
                val label = when (val n = i / 3) { 0 -> "0"; else -> if (n > 0) "+$n" else "$n" }
                canvas.drawText(label, x, height - 1f * density, text)
            }
        }
        val mx = pad + (shown.coerceIn(-3f, 3f) + 3f) / 6f * w
        canvas.drawCircle(mx, y - 6f * density, 2.6f * density, marker)
        if (abs(shown) > 3f) {
            // off the scale: an arrow-ish double dot at the end
            canvas.drawCircle(mx + (if (shown > 0) 6f else -6f) * density, y - 6f * density, 1.6f * density, marker)
        }
    }
}
