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

/**
 * Live histogram. Luma-only via [setData] (dot matrix, or a smooth curve when
 * [line] is on; the edge column/dot turns red when highlights/shadows clip),
 * or full RGB via [setRgbData]: red/green/blue channel fills + polylines with
 * the luma curve on top, all normalised to one common peak so channel heights
 * stay comparable. Calling [setData] again returns to luma-only.
 */
class HistogramView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private val density = resources.displayMetrics.density
    private val cols = 32
    private val rows = 9
    private val levels = FloatArray(cols)
    private val rLevels = FloatArray(cols)
    private val gLevels = FloatArray(cols)
    private val bLevels = FloatArray(cols)
    private var clipHi = false
    private var clipLo = false

    /** True while RGB channel data is being shown (set by [setRgbData]). */
    var rgbMode = false
        private set

    private val lit = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(220, 237, 234, 228) }
    private val ghost = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(30, 255, 255, 255) }
    private val red = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#C94F42") }

    /** Luma-only histogram (existing API). [bins] may be any length (e.g. 64 or 256). */
    fun setData(bins: IntArray) {
        if (bins.isEmpty()) return
        rgbMode = false
        val tmp = bucketize(bins)
        val peak = max(1f, tmp.maxOrNull() ?: 1f)
        easeInto(tmp, peak, levels)
        var total = 0L
        for (v in bins) total += v
        if (total > 0) {
            clipHi = bins[bins.size - 1] > total * 0.02f
            clipLo = bins[0] > total * 0.04f
        }
        invalidate()
    }

    /**
     * RGB histogram: one bin array per channel (any common length, e.g. 64 or
     * 256). Renders the three channels plus a luma curve derived per bin as
     * the Rec.601-weighted channel sum. Clip dots light when any channel
     * piles up at either end.
     */
    fun setRgbData(r: IntArray, g: IntArray, b: IntArray) {
        if (r.isEmpty() || g.isEmpty() || b.isEmpty()) return
        rgbMode = true
        val rt = bucketize(r); val gt = bucketize(g); val bt = bucketize(b)
        // one common peak: a weak channel must look weak, not full-height
        val peak = max(1f, max(rt.maxOrNull() ?: 1f, max(gt.maxOrNull() ?: 1f, bt.maxOrNull() ?: 1f)))
        easeInto(rt, peak, rLevels)
        easeInto(gt, peak, gLevels)
        easeInto(bt, peak, bLevels)
        val n = minOf(r.size, g.size, b.size)
        val luma = IntArray(n) { i -> (r[i] * 77 + g[i] * 150 + b[i] * 29) shr 8 }
        easeInto(bucketize(luma), peak, levels)
        var total = 0L
        for (i in 0 until n) total += maxOf(r[i], g[i], b[i])
        if (total > 0) {
            clipHi = maxOf(r[r.size - 1], g[g.size - 1], b[b.size - 1]) > total * 0.02f
            clipLo = maxOf(r[0], g[0], b[0]) > total * 0.04f
        }
        invalidate()
    }

    /** Back to luma-only rendering, keeping the last luma levels. */
    fun clearRgb() {
        if (rgbMode) { rgbMode = false; invalidate() }
    }

    /** Bins folded into [cols] columns, sqrt-scaled (as the dot matrix always was). */
    private fun bucketize(bins: IntArray): FloatArray {
        val per = max(1, bins.size / cols)
        val tmp = FloatArray(cols)
        for (c in 0 until cols) {
            var s = 0
            for (k in 0 until per) s += bins.getOrElse(c * per + k) { 0 }
            tmp[c] = sqrt(s.toFloat())
        }
        return tmp
    }

    private fun easeInto(tmp: FloatArray, peak: Float, into: FloatArray) {
        for (c in 0 until cols) {
            // ease towards the new value so the bars glide instead of flicker
            into[c] = into[c] * 0.4f + (tmp[c] / peak) * 0.6f
        }
    }

    /** Draw as a smooth tinted curve (deck style) instead of the dot matrix. */
    var line = false
        set(value) { field = value; invalidate() }
    private val curve = android.graphics.Path()
    private val curvePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 1.4f * density; strokeJoin = Paint.Join.ROUND; color = Color.argb(215, 237, 234, 228)
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val basePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(90, 237, 234, 228); strokeWidth = 1f * density }
    private var shaderW = 0

    override fun onDraw(canvas: Canvas) {
        // RGB channels need curves/fills; the dot matrix stays luma-only.
        if (line || rgbMode) { drawLine(canvas); return }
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

    private fun traceCurve(lv: FloatArray, w: Float, base: Float, top: Float) {
        curve.reset()
        for (c in 0 until cols) {
            val x = c / (cols - 1f) * w
            val y = base - lv[c].coerceIn(0f, 1f) * (base - top)
            if (c == 0) curve.moveTo(x, y) else {
                val px = (c - 1) / (cols - 1f) * w
                val py = base - lv[c - 1].coerceIn(0f, 1f) * (base - top)
                curve.cubicTo((px + x) / 2f, py, (px + x) / 2f, y, x, y)
            }
        }
    }

    private fun drawChannel(canvas: Canvas, lv: FloatArray, w: Float, base: Float, top: Float, argb: Int) {
        traceCurve(lv, w, base, top)
        // translucent fill under the curve, then the polyline itself
        curve.lineTo(w, base); curve.lineTo(0f, base); curve.close()
        fillPaint.color = Color.argb(56, Color.red(argb), Color.green(argb), Color.blue(argb))
        canvas.drawPath(curve, fillPaint)
        traceCurve(lv, w, base, top)
        curvePaint.color = Color.argb(215, Color.red(argb), Color.green(argb), Color.blue(argb))
        canvas.drawPath(curve, curvePaint)
    }

    private fun drawLine(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        curvePaint.shader = null // quiet warm-white line, no rainbow gradient
        val base = h - 2f * density
        val top = 3f * density
        if (rgbMode) {
            drawChannel(canvas, rLevels, w, base, top, Color.rgb(232, 84, 72))
            drawChannel(canvas, gLevels, w, base, top, Color.rgb(92, 199, 110))
            drawChannel(canvas, bLevels, w, base, top, Color.rgb(84, 132, 235))
        }
        traceCurve(levels, w, base, top)
        curvePaint.color = Color.argb(215, 237, 234, 228)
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
        color = Color.argb(200, 255, 255, 255); textSize = 9f * density
        textAlign = Paint.Align.CENTER; typeface = AppFonts.regular(context)
    }
    private val marker = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#E9CE8C") }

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
