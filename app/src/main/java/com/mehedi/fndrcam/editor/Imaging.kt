package com.mehedi.fndrcam.editor

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * CPU helpers that feed the GPU develop shader: blurred "guide" images used for halo-free
 * highlights/shadows, clarity, texture, dehaze, noise reduction and glow, plus histograms.
 * Pure Kotlin (no Android types) so they can be unit tested.
 */
object Imaging {

    /** Guides for one image. Small = proxy resolution, large = quarter resolution. ARGB ints. */
    class Guides(val smallW: Int, val smallH: Int, val small: IntArray, val largeW: Int, val largeH: Int, val large: IntArray)

    /** Fraction of the short side used as blur sigma. */
    const val SIGMA_SMALL = 0.004f
    const val SIGMA_LARGE = 0.03f

    fun guides(px: IntArray, w: Int, h: Int): Guides {
        val n = w * h
        val r = FloatArray(n); val g = FloatArray(n); val b = FloatArray(n)
        for (i in 0 until n) {
            val c = px[i]
            r[i] = ((c shr 16) and 255) / 255f; g[i] = ((c shr 8) and 255) / 255f; b[i] = (c and 255) / 255f
        }
        // small: blurred colour at full proxy resolution
        val sSmall = max(1f, SIGMA_SMALL * min(w, h))
        val br = r.copyOf(); val bg = g.copyOf(); val bb = b.copyOf()
        gaussian(br, w, h, sSmall); gaussian(bg, w, h, sSmall); gaussian(bb, w, h, sSmall)
        val small = IntArray(n) { i ->
            (0xFF shl 24) or (to8(br[i]) shl 16) or (to8(bg[i]) shl 8) or to8(bb[i])
        }
        // large: quarter resolution; R = luma, G = dark channel (min rgb), B = brightness (max rgb)
        val lw = max(1, w / 4); val lh = max(1, h / 4)
        val luma = FloatArray(lw * lh); val dark = FloatArray(lw * lh); val bright = FloatArray(lw * lh)
        for (y in 0 until lh) for (x in 0 until lw) {
            var sl = 0f; var sd = 0f; var sb = 0f; var cnt = 0
            for (dy in 0 until 4) for (dx in 0 until 4) {
                val sx = min(w - 1, x * 4 + dx); val sy = min(h - 1, y * 4 + dy)
                val i = sy * w + sx
                sl += r[i] * 0.2126f + g[i] * 0.7152f + b[i] * 0.0722f
                sd += min(r[i], min(g[i], b[i]))
                sb += max(r[i], max(g[i], b[i]))
                cnt++
            }
            val o = y * lw + x
            luma[o] = sl / cnt; dark[o] = sd / cnt; bright[o] = sb / cnt
        }
        val sLarge = max(1f, SIGMA_LARGE * min(lw, lh))
        gaussian(luma, lw, lh, sLarge); gaussian(dark, lw, lh, sLarge); gaussian(bright, lw, lh, sLarge)
        val large = IntArray(lw * lh) { i ->
            (0xFF shl 24) or (to8(luma[i]) shl 16) or (to8(dark[i]) shl 8) or to8(bright[i])
        }
        return Guides(w, h, small, lw, lh, large)
    }

    private fun to8(v: Float) = (v.coerceIn(0f, 1f) * 255f + 0.5f).toInt()

    /** Approximate gaussian: three box blurs (separable). */
    fun gaussian(a: FloatArray, w: Int, h: Int, sigma: Float) {
        val width = sqrt(12f * sigma * sigma / 3f + 1f)
        val rad = max(1, ((width - 1f) / 2f).toInt())
        val tmp = FloatArray(a.size)
        repeat(3) { boxH(a, tmp, w, h, rad); boxV(tmp, a, w, h, rad) }
    }

    private fun boxH(src: FloatArray, dst: FloatArray, w: Int, h: Int, rad: Int) {
        val inv = 1f / (rad * 2 + 1)
        for (y in 0 until h) {
            val row = y * w
            var acc = 0f
            for (k in -rad..rad) acc += src[row + k.coerceIn(0, w - 1)]
            for (x in 0 until w) {
                dst[row + x] = acc * inv
                acc += src[row + min(x + rad + 1, w - 1)] - src[row + max(x - rad, 0)]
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
                acc += src[min(y + rad + 1, h - 1) * w + x] - src[max(y - rad, 0) * w + x]
            }
        }
    }

    /** Histogram (64 bins) of R, G, B and luma from RGBA bytes. Index 0..3 = r, g, b, luma. */
    fun histogram(rgba: ByteArray, count: Int): Array<IntArray> {
        val out = Array(4) { IntArray(64) }
        for (i in 0 until count) {
            val r = rgba[i * 4].toInt() and 255
            val g = rgba[i * 4 + 1].toInt() and 255
            val b = rgba[i * 4 + 2].toInt() and 255
            out[0][r shr 2]++; out[1][g shr 2]++; out[2][b shr 2]++
            out[3][(r * 54 + g * 183 + b * 19) shr 10]++
        }
        return out
    }

    /** Gray-world white balance: (temp, tint) slider values that neutralise the average colour. */
    fun autoWhiteBalance(px: IntArray): Pair<Float, Float> {
        var sr = 0.0; var sg = 0.0; var sb = 0.0; var n = 0
        val step = max(1, px.size / 40000)
        var i = 0
        while (i < px.size) {
            val c = px[i]
            val r = ((c shr 16) and 255) / 255.0; val g = ((c shr 8) and 255) / 255.0; val b = (c and 255) / 255.0
            val mx = max(r, max(g, b))
            if (mx in 0.05..0.95) { sr += r; sg += g; sb += b; n++ } // skip clipped / black pixels
            i += step
        }
        if (n == 0 || sg <= 0.0) return 0f to 0f
        val rr = sr / sg; val bb = sb / sg
        // temp gains: r *= 1 + 0.3t, b *= 1 - 0.3t  ->  t from the red/blue imbalance
        val temp = ((bb - rr) / 0.6 * 100).toFloat().coerceIn(-100f, 100f)
        val tint = (((rr + bb) / 2 - 1.0) / 0.2 * 100).toFloat().coerceIn(-100f, 100f)
        return temp to tint
    }
}
