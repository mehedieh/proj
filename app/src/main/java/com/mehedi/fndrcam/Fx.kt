package com.mehedi.fndrcam

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import java.util.Random
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Film effects applied on top of a look. All values are 0..1. The GPU preview (CameraGLView's
 * shader) and the CPU photo path ([Effects]) use the same formulas, constants and noise table,
 * and sizes are relative to the frame's short side, so the saved photo matches the viewfinder.
 */
data class FxParams(
    val intensity: Float = 1f,   // look (LUT) strength
    val grain: Float = 0f,
    val grainSize: Float = 0.3f,
    val grainBlur: Float = 0.3f, // 0 = crisp grain, 1 = soft, clumped grain
    val blur: Float = 0f,        // soft focus / diffusion
    val halation: Float = 0f,    // red glow around highlights
    val bloom: Float = 0f,       // white glow around highlights
    val vignette: Float = 0f,
    val border: Int = Borders.NONE
) {
    fun needsBlurMap() = blur > 0.001f || bloom > 0.001f || halation > 0.001f

    fun encode(): String = listOf(intensity, grain, grainSize, grainBlur, blur, halation, bloom, vignette)
        .joinToString(",") { "%.3f".format(java.util.Locale.US, it) } + ",$border"

    companion object {
        fun decode(s: String?, fallback: FxParams): FxParams {
            if (s == null) return fallback
            val p = s.split(",")
            if (p.size < 9) return fallback
            fun f(i: Int) = (p[i].toFloatOrNull() ?: 0f).coerceIn(0f, 1f)
            return FxParams(f(0), f(1), f(2), f(3), f(4), f(5), f(6), f(7),
                (p[8].toIntOrNull() ?: 0).coerceIn(0, Borders.NAMES.size - 1))
        }
    }
}

object Effects {
    /** Blur radius (gaussian sigma) as a fraction of the frame's short side. */
    const val BLUR_SIGMA = 0.012f
    const val NOISE_SIZE = 256

    /** Shared grain texture: 256x256 bytes, roughly gaussian around 128. Same seed everywhere. */
    val NOISE: ByteArray by lazy {
        val r = Random(20241130L)
        ByteArray(NOISE_SIZE * NOISE_SIZE) {
            val g = (r.nextFloat() + r.nextFloat() + r.nextFloat() - 1.5f) / 1.5f // -1..1, bell-shaped
            (128 + g * 127f).toInt().coerceIn(0, 255).toByte()
        }
    }

    /** Grain cell size in pixels for a frame whose short side is [shortSide]. */
    fun grainCellPx(fx: FxParams, shortSide: Int): Float = max(1f, (1f + fx.grainSize * 3f) * shortSide / 1000f)

    private val THREADS = Runtime.getRuntime().availableProcessors().coerceIn(2, 8)
    private val pool = Executors.newFixedThreadPool(THREADS)

    /** A small blurred copy of the graded frame (for blur, bloom and halation). */
    class BlurMap(val w: Int, val h: Int, val r: FloatArray, val g: FloatArray, val b: FloatArray)

    /** Builds a [BlurMap] from small graded pixels; sigma is relative to the map's own short side. */
    fun buildBlurMap(px: IntArray, w: Int, h: Int): BlurMap {
        val n = w * h
        val r = FloatArray(n); val g = FloatArray(n); val b = FloatArray(n)
        for (i in 0 until n) {
            val c = px[i]
            r[i] = ((c shr 16) and 255) / 255f
            g[i] = ((c shr 8) and 255) / 255f
            b[i] = (c and 255) / 255f
        }
        val sigma = BLUR_SIGMA * min(w, h)
        // three box blurs ~ one gaussian: sigma^2 = 3 * (width^2 - 1) / 12
        val width = sqrt(12f * sigma * sigma / 3f + 1f)
        val rad = max(1, ((width - 1f) / 2f).toInt())
        val tmp = FloatArray(n)
        for (ch in arrayOf(r, g, b)) repeat(3) { boxH(ch, tmp, w, h, rad); boxV(tmp, ch, w, h, rad) }
        return BlurMap(w, h, r, g, b)
    }

    private fun boxH(src: FloatArray, dst: FloatArray, w: Int, h: Int, rad: Int) {
        val inv = 1f / (rad * 2 + 1)
        for (y in 0 until h) {
            val row = y * w
            var acc = 0f
            for (k in -rad..rad) acc += src[row + k.coerceIn(0, w - 1)]
            for (x in 0 until w) {
                dst[row + x] = acc * inv
                acc += src[row + (x + rad + 1).coerceAtMost(w - 1)] - src[row + (x - rad).coerceAtLeast(0)]
            }
        }
    }

    private fun boxV(src: FloatArray, dst: FloatArray, w: Int, h: Int, rad: Int) {
        val inv = 1f / (rad * 2 + 1)
        for (x in 0 until w) {
            var acc = 0f
            for (k in -rad..rad) acc += src[k.coerceIn(0, h - 1) * w + x]
            for (y in 0 until h) {
                dst[y * w + x] = acc * inv
                acc += src[(y + rad + 1).coerceAtMost(h - 1) * w + x] - src[(y - rad).coerceAtLeast(0) * w + x]
            }
        }
    }

    private fun smooth(e0: Float, e1: Float, x: Float): Float {
        val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun bil(a: FloatArray, i00: Int, i10: Int, i01: Int, i11: Int, tx: Float, ty: Float): Float {
        val top = a[i00] + (a[i10] - a[i00]) * tx
        val bot = a[i01] + (a[i11] - a[i01]) * tx
        return top + (bot - top) * ty
    }

    private fun noiseAt(ix: Int, iy: Int): Float {
        val x = ((ix % NOISE_SIZE) + NOISE_SIZE) % NOISE_SIZE
        val y = ((iy % NOISE_SIZE) + NOISE_SIZE) % NOISE_SIZE
        return (NOISE[y * NOISE_SIZE + x].toInt() and 255) / 255f * 2f - 1f
    }

    /**
     * Applies blur / bloom / halation / vignette / grain to [rows] rows of graded pixels that start
     * at row [y0] of a [fullW] x [fullH] frame. Multi-threaded; matches the preview shader.
     */
    fun apply(
        px: IntArray, w: Int, rows: Int, y0: Int, fullW: Int, fullH: Int,
        map: BlurMap?, fx: FxParams, seedX: Float, seedY: Float
    ) {
        val anyFx = fx.grain > 0.001f || fx.vignette > 0.001f || (map != null && fx.needsBlurMap())
        if (!anyFx || rows <= 0) return
        val parts = THREADS
        val chunk = (rows + parts - 1) / parts
        val tasks = ArrayList<Callable<Unit>>(parts)
        for (t in 0 until parts) {
            val a = t * chunk
            val bEnd = min(rows, a + chunk)
            if (a >= bEnd) break
            tasks.add(Callable { applyRows(px, w, a, bEnd, y0, fullW, fullH, map, fx, seedX, seedY) })
        }
        pool.invokeAll(tasks)
    }

    private fun applyRows(
        px: IntArray, w: Int, r0: Int, r1: Int, y0: Int, fullW: Int, fullH: Int,
        map: BlurMap?, fx: FxParams, seedX: Float, seedY: Float
    ) {
        val cell = grainCellPx(fx, min(fullW, fullH))
        val sx = if (map != null) map.w.toFloat() / fullW else 0f
        val sy = if (map != null) map.h.toFloat() / fullH else 0f
        val useMap = map != null && fx.needsBlurMap()
        for (ry in r0 until r1) {
            val y = y0 + ry
            val v = (y + 0.5f) / fullH
            for (x in 0 until w) {
                val i = ry * w + x
                val c = px[i]
                var r = ((c shr 16) and 255) / 255f
                var g = ((c shr 8) and 255) / 255f
                var b = (c and 255) / 255f

                if (useMap && map != null) {
                    // bilinear sample of the blurred map
                    val fxm = ((x + 0.5f) * sx - 0.5f).coerceIn(0f, map.w - 1f)
                    val fym = ((y + 0.5f) * sy - 0.5f).coerceIn(0f, map.h - 1f)
                    val x0 = min(fxm.toInt(), map.w - 2).coerceAtLeast(0)
                    val yy0 = min(fym.toInt(), map.h - 2).coerceAtLeast(0)
                    val tx = (fxm - x0).coerceIn(0f, 1f)
                    val ty = (fym - yy0).coerceIn(0f, 1f)
                    val x1 = min(x0 + 1, map.w - 1)
                    val y1 = min(yy0 + 1, map.h - 1)
                    val i00 = yy0 * map.w + x0; val i10 = yy0 * map.w + x1
                    val i01 = y1 * map.w + x0; val i11 = y1 * map.w + x1
                    val br = bil(map.r, i00, i10, i01, i11, tx, ty)
                    val bg = bil(map.g, i00, i10, i01, i11, tx, ty)
                    val bb = bil(map.b, i00, i10, i01, i11, tx, ty)
                    if (fx.blur > 0.001f) {
                        val k = fx.blur * 0.85f
                        r += (br - r) * k; g += (bg - g) * k; b += (bb - b) * k
                    }
                    val lb = br * 0.299f + bg * 0.587f + bb * 0.114f
                    if (fx.bloom > 0.001f) {
                        val k = smooth(0.55f, 1f, lb) * fx.bloom * 0.6f
                        r = 1f - (1f - r) * (1f - br * k)
                        g = 1f - (1f - g) * (1f - bg * k)
                        b = 1f - (1f - b) * (1f - bb * k)
                    }
                    if (fx.halation > 0.001f) {
                        val k = smooth(0.7f, 1f, lb) * fx.halation * 0.7f
                        r = 1f - (1f - r) * (1f - 1.0f * k)
                        g = 1f - (1f - g) * (1f - 0.35f * k)
                        b = 1f - (1f - b) * (1f - 0.15f * k)
                    }
                }

                if (fx.vignette > 0.001f) {
                    val qx = ((x + 0.5f) / fullW - 0.5f) * 2f
                    val qy = (v - 0.5f) * 2f
                    val d = sqrt(qx * qx + qy * qy) / 1.4142f
                    val m = 1f - fx.vignette * 0.6f * smooth(0.35f, 1f, d)
                    r *= m; g *= m; b *= m
                }

                if (fx.grain > 0.001f) {
                    val gx = x / cell + seedX
                    val gy = y / cell + seedY
                    val ns = noiseAt(floor(gx).toInt(), floor(gy).toInt())
                    val lx = gx - 0.5f
                    val ly = gy - 0.5f
                    val ix = floor(lx).toInt(); val iy = floor(ly).toInt()
                    val fxn = lx - ix; val fyn = ly - iy
                    val n0 = noiseAt(ix, iy) + (noiseAt(ix + 1, iy) - noiseAt(ix, iy)) * fxn
                    val n1 = noiseAt(ix, iy + 1) + (noiseAt(ix + 1, iy + 1) - noiseAt(ix, iy + 1)) * fxn
                    val nl = n0 + (n1 - n0) * fyn
                    val n = ns + (nl - ns) * fx.grainBlur
                    val l = r * 0.299f + g * 0.587f + b * 0.114f
                    val amp = fx.grain * 0.14f * (0.35f + 0.65f * (1f - abs(2f * l - 1f)))
                    r += n * amp; g += n * amp; b += n * amp
                }

                val ir = (r * 255f + 0.5f).toInt().coerceIn(0, 255)
                val ig = (g * 255f + 0.5f).toInt().coerceIn(0, 255)
                val ib = (b * 255f + 0.5f).toInt().coerceIn(0, 255)
                px[i] = (c and -0x1000000) or (ir shl 16) or (ig shl 8) or ib
            }
        }
    }
}

/** Print borders, drawn the same way on the viewfinder and on the saved photo (inside the frame). */
object Borders {
    const val NONE = 0
    const val PRINT = 1
    const val FILM = 2
    val NAMES = listOf("NONE", "PRINT", "FILM")

    private val paper = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#F3EFE6") }
    private val cream = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#E6DAC2") }
    private val black = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#0B0A09") }

    fun draw(canvas: Canvas, left: Float, top: Float, w: Float, h: Float, type: Int) {
        if (type == NONE || w <= 0f || h <= 0f) return
        val s = min(w, h)
        val right = left + w
        val bottom = top + h
        val path = Path()
        path.fillType = Path.FillType.EVEN_ODD
        if (type == PRINT) {
            val m = s * 0.05f
            path.addRect(left, top, right, bottom, Path.Direction.CW)
            path.addRect(left + m, top + m, right - m, bottom - m, Path.Direction.CW)
            canvas.drawPath(path, paper)
            return
        }
        // FILM: thin cream rebate, then a rough black edge, like a scanned negative carrier
        val c = s * 0.014f
        path.addRect(left, top, right, bottom, Path.Direction.CW)
        path.addRect(left + c, top + c, right - c, bottom - c, Path.Direction.CW)
        canvas.drawPath(path, cream)

        val rnd = Random(7L)
        val base = s * 0.022f
        val jag = s * 0.012f
        val step = s * 0.012f
        val inner = Path()
        val l = left + c; val t = top + c; val r = right - c; val b = bottom - c
        fun off() = base + (rnd.nextFloat() * rnd.nextFloat()) * jag
        inner.moveTo(l + off(), t + off())
        var x = l + step
        while (x < r - step) { inner.lineTo(x, t + off()); x += step * (0.6f + rnd.nextFloat()) }
        var y = t + step
        while (y < b - step) { inner.lineTo(r - off(), y); y += step * (0.6f + rnd.nextFloat()) }
        x = r - step
        while (x > l + step) { inner.lineTo(x, b - off()); x -= step * (0.6f + rnd.nextFloat()) }
        y = b - step
        while (y > t + step) { inner.lineTo(l + off(), y); y -= step * (0.6f + rnd.nextFloat()) }
        inner.close()
        val band = Path()
        band.fillType = Path.FillType.EVEN_ODD
        band.addRect(l, t, r, b, Path.Direction.CW)
        band.addPath(inner)
        canvas.drawPath(band, black)
    }
}
