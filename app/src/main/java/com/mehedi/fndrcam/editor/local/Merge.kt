package com.mehedi.fndrcam.editor.local

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.math.tan

/** An ARGB image in memory. Alpha 0 marks pixels with no data (panorama warps). */
class Img(val px: IntArray, val w: Int, val h: Int)

/**
 * Merging several photos into one, without any ML:
 * - HDR: median-threshold-bitmap alignment (exposure-invariant) + Mertens exposure fusion
 *   (contrast × saturation × well-exposedness weights blended with Laplacian pyramids).
 * - Panorama: cylindrical projection, translation found by normalised cross-correlation on a
 *   coarse-to-fine search, feathered blending, then cropped to the fully covered rectangle.
 */
object Merge {

    // ---------------- alignment (Ward's MTB) ----------------
    fun gray(img: Img): FloatArray = FloatArray(img.w * img.h) { luma(img.px[it]) }

    private fun half(g: FloatArray, w: Int, h: Int): Triple<FloatArray, Int, Int> {
        val nw = max(1, w / 2); val nh = max(1, h / 2)
        val o = FloatArray(nw * nh)
        for (y in 0 until nh) for (x in 0 until nw) {
            val x2 = min(w - 1, x * 2); val y2 = min(h - 1, y * 2)
            val x3 = min(w - 1, x2 + 1); val y3 = min(h - 1, y2 + 1)
            o[y * nw + x] = (g[y2 * w + x2] + g[y2 * w + x3] + g[y3 * w + x2] + g[y3 * w + x3]) * 0.25f
        }
        return Triple(o, nw, nh)
    }

    private fun median(g: FloatArray): Float {
        val hist = IntArray(256)
        for (v in g) hist[(v * 255).roundToInt().coerceIn(0, 255)]++
        var acc = 0
        for (i in 0 until 256) { acc += hist[i]; if (acc >= g.size / 2) return i / 255f }
        return 0.5f
    }

    /** Pixel shift (dx, dy) to apply to [img] so it lines up with [ref]. Works across exposures. */
    fun alignShift(ref: FloatArray, img: FloatArray, w: Int, h: Int, levels: Int = 6): Pair<Int, Int> {
        val pr = ArrayList<Triple<FloatArray, Int, Int>>(); val pi = ArrayList<FloatArray>()
        var cur = Triple(ref, w, h); var curI = img
        pr.add(cur); pi.add(curI)
        for (l in 1 until levels) {
            if (cur.second < 32 || cur.third < 32) break
            val nr = half(cur.first, cur.second, cur.third); val ni = half(curI, cur.second, cur.third).first
            cur = nr; curI = ni; pr.add(cur); pi.add(curI)
        }
        var sx = 0; var sy = 0
        for (l in pr.indices.reversed()) {
            val (a, lw, lh) = pr[l]; val b = pi[l]
            sx *= 2; sy *= 2
            val ma = median(a); val mb = median(b)
            var best = Long.MAX_VALUE; var bx = sx; var by = sy
            for (dy in -1..1) for (dx in -1..1) {
                val tx = sx + dx; val ty = sy + dy
                var err = 0L
                for (y in 0 until lh step 1) {
                    val yy = y - ty
                    if (yy < 0 || yy >= lh) continue
                    for (x in 0 until lw) {
                        val xx = x - tx
                        if (xx < 0 || xx >= lw) continue
                        val va = a[y * lw + x]; val vb = b[yy * lw + xx]
                        // exclusion band around the median: noisy pixels don't vote
                        if (abs(va - ma) < 0.016f || abs(vb - mb) < 0.016f) continue
                        if ((va > ma) != (vb > mb)) err++
                    }
                }
                if (err < best) { best = err; bx = tx; by = ty }
            }
            sx = bx; sy = by
        }
        return sx to sy
    }

    /** Moves [img] by (dx, dy), repeating edge pixels. */
    fun shift(img: Img, dx: Int, dy: Int): Img {
        if (dx == 0 && dy == 0) return img
        val o = IntArray(img.w * img.h)
        for (y in 0 until img.h) {
            val sy = (y - dy).coerceIn(0, img.h - 1)
            for (x in 0 until img.w) o[y * img.w + x] = img.px[sy * img.w + (x - dx).coerceIn(0, img.w - 1)]
        }
        return Img(o, img.w, img.h)
    }

    /** Aligns every bracket to the middle one, fuses, and trims the shifted borders. */
    fun hdr(images: List<Img>, progress: (Float) -> Unit = {}): Img {
        require(images.size >= 2) { "Need at least two photos" }
        val w = images[0].w; val h = images[0].h
        require(images.all { it.w == w && it.h == h }) { "Photos must be the same size" }
        val refIdx = images.size / 2
        val ref = gray(images[refIdx])
        var mx = 0; var my = 0
        val aligned = images.mapIndexed { i, im ->
            if (i == refIdx) im else {
                val (dx, dy) = alignShift(ref, gray(im), w, h)
                mx = max(mx, abs(dx)); my = max(my, abs(dy))
                shift(im, dx, dy)
            }
        }
        progress(0.25f)
        val fused = fuse(aligned.map { it.px }, w, h) { progress(0.25f + it * 0.7f) }
        return crop(Img(fused, w, h), mx, my, w - 2 * mx, h - 2 * my)
    }

    fun crop(img: Img, x: Int, y: Int, cw: Int, ch: Int): Img {
        val x0 = x.coerceIn(0, img.w - 1); val y0 = y.coerceIn(0, img.h - 1)
        val ww = cw.coerceIn(1, img.w - x0); val hh = ch.coerceIn(1, img.h - y0)
        if (x0 == 0 && y0 == 0 && ww == img.w && hh == img.h) return img
        val o = IntArray(ww * hh)
        for (r in 0 until hh) System.arraycopy(img.px, (y0 + r) * img.w + x0, o, r * ww, ww)
        return Img(o, ww, hh)
    }

    // ---------------- exposure fusion ----------------
    fun fusionWeight(px: IntArray, w: Int, h: Int): FloatArray {
        val g = FloatArray(w * h) { luma(px[it]) }
        val out = FloatArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x
            val c = px[i]
            val r = ((c shr 16) and 255) / 255f; val gg = ((c shr 8) and 255) / 255f; val b = (c and 255) / 255f
            // contrast: |laplacian|
            val lap = abs(4 * g[i] - g[y * w + max(0, x - 1)] - g[y * w + min(w - 1, x + 1)] -
                g[max(0, y - 1) * w + x] - g[min(h - 1, y + 1) * w + x])
            val m = (r + gg + b) / 3f
            val sat = sqrt(((r - m) * (r - m) + (gg - m) * (gg - m) + (b - m) * (b - m)) / 3f)
            fun we(v: Float) = exp(-((v - 0.5f) * (v - 0.5f)) / (2f * 0.2f * 0.2f))
            out[i] = (lap + 0.02f) * (sat + 0.02f) * we(r) * we(gg) * we(b) + 1e-6f
        }
        return out
    }

    private fun down(src: FloatArray, w: Int, h: Int): Triple<FloatArray, Int, Int> {
        val k = floatArrayOf(1f, 4f, 6f, 4f, 1f)
        val tmp = FloatArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            var s = 0f
            for (j in -2..2) s += src[y * w + (x + j).coerceIn(0, w - 1)] * k[j + 2]
            tmp[y * w + x] = s / 16f
        }
        val nw = (w + 1) / 2; val nh = (h + 1) / 2
        val o = FloatArray(nw * nh)
        for (y in 0 until nh) for (x in 0 until nw) {
            var s = 0f
            val sx = min(w - 1, x * 2)
            for (j in -2..2) s += tmp[(y * 2 + j).coerceIn(0, h - 1) * w + sx] * k[j + 2]
            o[y * nw + x] = s / 16f
        }
        return Triple(o, nw, nh)
    }

    private fun up(src: FloatArray, sw: Int, sh: Int, w: Int, h: Int): FloatArray {
        val o = FloatArray(w * h)
        for (y in 0 until h) {
            val fy = (y * 0.5f).coerceAtMost(sh - 1f); val y0 = floor(fy).toInt(); val y1 = min(sh - 1, y0 + 1); val ty = fy - y0
            for (x in 0 until w) {
                val fx = (x * 0.5f).coerceAtMost(sw - 1f); val x0 = floor(fx).toInt(); val x1 = min(sw - 1, x0 + 1); val tx = fx - x0
                val a = src[y0 * sw + x0] + (src[y0 * sw + x1] - src[y0 * sw + x0]) * tx
                val b = src[y1 * sw + x0] + (src[y1 * sw + x1] - src[y1 * sw + x0]) * tx
                o[y * w + x] = a + (b - a) * ty
            }
        }
        return o
    }

    private class Level(val w: Int, val h: Int)

    private fun levelsFor(w: Int, h: Int): List<Level> {
        val n = max(1, min(9, (ln(min(w, h).toFloat()) / ln(2f)).toInt() - 3))
        val out = ArrayList<Level>(); var cw = w; var ch = h
        for (i in 0 until n) { out.add(Level(cw, ch)); cw = (cw + 1) / 2; ch = (ch + 1) / 2 }
        return out
    }

    private fun gaussPyr(src: FloatArray, lv: List<Level>): List<FloatArray> {
        val out = ArrayList<FloatArray>(); var cur = src
        out.add(cur)
        for (i in 1 until lv.size) { cur = down(cur, lv[i - 1].w, lv[i - 1].h).first; out.add(cur) }
        return out
    }

    private fun lapPyr(src: FloatArray, lv: List<Level>): List<FloatArray> {
        val g = gaussPyr(src, lv)
        return List(lv.size) { i ->
            if (i == lv.size - 1) g[i] else {
                val u = up(g[i + 1], lv[i + 1].w, lv[i + 1].h, lv[i].w, lv[i].h)
                FloatArray(g[i].size) { g[i][it] - u[it] }
            }
        }
    }

    /** Mertens exposure fusion of same-size, aligned images. */
    fun fuse(images: List<IntArray>, w: Int, h: Int, progress: (Float) -> Unit = {}): IntArray {
        val ws = images.map { fusionWeight(it, w, h) }
        for (i in 0 until w * h) {
            var s = 0f
            for (k in ws.indices) s += ws[k][i]
            for (k in ws.indices) ws[k][i] /= s
        }
        val lv = levelsFor(w, h)
        val acc = Array(3) { lv.map { FloatArray(it.w * it.h) } }
        for ((k, img) in images.withIndex()) {
            val wp = gaussPyr(ws[k], lv)
            for (ch in 0 until 3) {
                val shiftB = 16 - ch * 8
                val chan = FloatArray(w * h) { ((img[it] shr shiftB) and 255) / 255f }
                val lp = lapPyr(chan, lv)
                for (l in lv.indices) { val a = acc[ch][l]; val wl = wp[l]; val ll = lp[l]; for (i in a.indices) a[i] += wl[i] * ll[i] }
            }
            progress((k + 1f) / images.size)
        }
        val outCh = Array(3) { ch ->
            var cur = acc[ch][lv.size - 1]
            for (l in lv.size - 2 downTo 0) {
                val u = up(cur, lv[l + 1].w, lv[l + 1].h, lv[l].w, lv[l].h)
                val a = acc[ch][l]
                cur = FloatArray(a.size) { a[it] + u[it] }
            }
            cur
        }
        return IntArray(w * h) { i ->
            fun q(v: Float) = (v * 255f).roundToInt().coerceIn(0, 255)
            (0xFF shl 24) or (q(outCh[0][i]) shl 16) or (q(outCh[1][i]) shl 8) or q(outCh[2][i])
        }
    }

    // ---------------- panorama ----------------
    /** Cylindrical projection. [f] = focal length in pixels. Pixels outside the source get alpha 0. */
    fun cylindrical(img: Img, f: Float): Img {
        val w = img.w; val h = img.h
        val cx = w / 2f; val cy = h / 2f
        val o = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val th = (x - cx) / f
            if (abs(th) >= 1.5f) continue
            val sx = f * tan(th) + cx
            val sy = (y - cy) / cos(th) + cy
            if (sx < 0 || sy < 0 || sx > w - 1 || sy > h - 1) continue
            o[y * w + x] = bilinear(img, sx, sy)
        }
        return Img(o, w, h)
    }

    private fun bilinear(img: Img, x: Float, y: Float): Int {
        val x0 = x.toInt(); val y0 = y.toInt(); val x1 = min(img.w - 1, x0 + 1); val y1 = min(img.h - 1, y0 + 1)
        val tx = x - x0; val ty = y - y0
        val a = img.px[y0 * img.w + x0]; val b = img.px[y0 * img.w + x1]; val c = img.px[y1 * img.w + x0]; val d = img.px[y1 * img.w + x1]
        var out = 0xFF shl 24
        for (s in intArrayOf(16, 8, 0)) {
            val v = (((a shr s) and 255) * (1 - tx) + ((b shr s) and 255) * tx) * (1 - ty) +
                (((c shr s) and 255) * (1 - tx) + ((d shr s) and 255) * tx) * ty
            out = out or (v.roundToInt().coerceIn(0, 255) shl s)
        }
        return out
    }

    private class Small(val g: FloatArray, val valid: BooleanArray, val w: Int, val h: Int, val scale: Float)

    private fun small(img: Img, target: Int): Small {
        val s = min(1f, target.toFloat() / max(img.w, img.h))
        val w = max(8, (img.w * s).roundToInt()); val h = max(8, (img.h * s).roundToInt())
        val g = FloatArray(w * h); val v = BooleanArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val p = img.px[min(img.h - 1, (y / s).toInt()) * img.w + min(img.w - 1, (x / s).toInt())]
            v[y * w + x] = (p ushr 24) != 0
            g[y * w + x] = luma(p)
        }
        return Small(g, v, w, h, s)
    }

    /** Normalised cross-correlation of b placed at (dx, dy) relative to a, over their common valid pixels. */
    private fun ncc(a: Small, b: Small, dx: Int, dy: Int, step: Int): Float {
        var n = 0; var sa = 0.0; var sb = 0.0; var saa = 0.0; var sbb = 0.0; var sab = 0.0
        val x0 = max(0, dx); val x1 = min(a.w, dx + b.w)
        val y0 = max(0, dy); val y1 = min(a.h, dy + b.h)
        var y = y0
        while (y < y1) {
            var x = x0
            while (x < x1) {
                val ia = y * a.w + x; val ib = (y - dy) * b.w + (x - dx)
                if (a.valid[ia] && b.valid[ib]) {
                    val va = a.g[ia].toDouble(); val vb = b.g[ib].toDouble()
                    sa += va; sb += vb; saa += va * va; sbb += vb * vb; sab += va * vb; n++
                }
                x += step
            }
            y += step
        }
        if (n < 200 / (step * step) + 20) return -1f
        val cov = sab - sa * sb / n
        val den = sqrt(max(1e-9, (saa - sa * sa / n) * (sbb - sb * sb / n)))
        return (cov / den).toFloat()
    }

    /** Offset of [b] relative to [a] (in full pixels) for photos taken while panning left or right. */
    fun panOffset(a: Img, b: Img): Pair<Int, Int> {
        val sa = small(a, 320); val sb = small(b, 320)
        var best = -2f; var bx = (sa.w * 0.6f).toInt(); var by = 0
        val maxDy = (sa.h * 0.12f).toInt()
        for (sign in intArrayOf(1, -1)) {
            var dx = (sa.w * 0.15f).toInt()
            while (dx <= (sa.w * 0.92f).toInt()) {
                for (dy in -maxDy..maxDy step 2) {
                    val s = ncc(sa, sb, dx * sign, dy, 2)
                    if (s > best) { best = s; bx = dx * sign; by = dy }
                }
                dx += 2
            }
        }
        // refine on a finer grid
        val fa = small(a, 960); val fb = small(b, 960)
        val k = fa.w / sa.w.toFloat()
        var rx = (bx * k).roundToInt(); var ry = (by * k).roundToInt()
        var fbest = -2f; var fx = rx; var fy = ry
        val r = (k * 2).roundToInt() + 2
        for (dy in -r..r) for (dx in -r..r) {
            val s = ncc(fa, fb, rx + dx, ry + dy, 1)
            if (s > fbest) { fbest = s; fx = rx + dx; fy = ry + dy }
        }
        rx = fx; ry = fy
        return (rx / fa.scale).roundToInt() to (ry / fa.scale).roundToInt()
    }

    /**
     * Stitches photos taken in a horizontal sweep (either direction). [focal35] = 35 mm-equivalent
     * focal length from EXIF (26 if unknown).
     */
    fun panorama(input: List<Img>, focal35: Float, progress: (Float) -> Unit = {}): Img {
        require(input.size >= 2) { "Need at least two photos" }
        val f0 = input[0]
        val diag = sqrt((f0.w * f0.w + f0.h * f0.h).toFloat())
        val fpx = focal35 / 43.27f * diag
        val warped = input.map { cylindrical(it, fpx) }
        progress(0.2f)
        val posX = IntArray(warped.size); val posY = IntArray(warped.size)
        for (i in 1 until warped.size) {
            val (dx, dy) = panOffset(warped[i - 1], warped[i])
            posX[i] = posX[i - 1] + dx; posY[i] = posY[i - 1] + dy
            progress(0.2f + 0.5f * i / (warped.size - 1))
        }
        val minX = posX.indices.minOf { posX[it] }; val minY = posY.indices.minOf { posY[it] }
        val maxX = posX.indices.maxOf { posX[it] + warped[it].w }; val maxY = posY.indices.maxOf { posY[it] + warped[it].h }
        val W = maxX - minX; val H = maxY - minY
        require(W.toLong() * H < 120_000_000L) { "Panorama too large" }
        val accR = FloatArray(W * H); val accG = FloatArray(W * H); val accB = FloatArray(W * H); val accW = FloatArray(W * H)
        for ((k, im) in warped.withIndex()) {
            val ox = posX[k] - minX; val oy = posY[k] - minY
            for (y in 0 until im.h) for (x in 0 until im.w) {
                val p = im.px[y * im.w + x]
                if ((p ushr 24) == 0) continue
                // feather: weight falls to the image's left/right edges, so seams blend
                val wgt = min(x + 1, im.w - x).toFloat() / (im.w / 2f) + 1e-3f
                val i = (y + oy) * W + (x + ox)
                accR[i] += ((p shr 16) and 255) * wgt; accG[i] += ((p shr 8) and 255) * wgt; accB[i] += (p and 255) * wgt; accW[i] += wgt
            }
        }
        progress(0.85f)
        val out = IntArray(W * H)
        for (i in out.indices) {
            val wv = accW[i]
            if (wv <= 0f) continue
            out[i] = (0xFF shl 24) or ((accR[i] / wv).roundToInt().coerceIn(0, 255) shl 16) or
                ((accG[i] / wv).roundToInt().coerceIn(0, 255) shl 8) or (accB[i] / wv).roundToInt().coerceIn(0, 255)
        }
        return cropCovered(Img(out, W, H))
    }

    /** Largest fully covered band: trims ragged warped edges. */
    fun cropCovered(img: Img): Img {
        val w = img.w; val h = img.h
        fun cov(x: Int, y: Int) = (img.px[y * w + x] ushr 24) != 0
        val colOk = BooleanArray(w) { x -> var n = 0; for (y in 0 until h) if (cov(x, y)) n++; n > h * 0.6f }
        var l = colOk.indexOfFirst { it }; var r = colOk.indexOfLast { it }
        if (l < 0) return img
        // rows fully covered within [l, r]
        val rowOk = BooleanArray(h) { y -> var miss = 0; for (x in l..r) if (!cov(x, y)) miss++; miss <= (r - l + 1) * 0.004f }
        var bestS = 0; var bestLen = 0; var s = -1
        for (y in 0..h) {
            val ok = y < h && rowOk[y]
            if (ok && s < 0) s = y
            if (!ok && s >= 0) { if (y - s > bestLen) { bestLen = y - s; bestS = s }; s = -1 }
        }
        if (bestLen < h / 4) return img
        val t = bestS; val b = bestS + bestLen - 1
        while (l < r && (t..b).any { !cov(l, it) }) l++
        while (r > l && (t..b).any { !cov(r, it) }) r--
        return crop(img, l, t, r - l + 1, b - t + 1)
    }
}
