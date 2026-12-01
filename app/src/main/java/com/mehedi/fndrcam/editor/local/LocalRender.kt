package com.mehedi.fndrcam.editor.local

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Where the photo sits inside its frame. All in output pixels. */
data class FrameBox(val outW: Int, val outH: Int, val x: Int, val y: Int, val w: Int, val h: Int, val color: Int)

object Frames {
    /** Canvas size and photo position for [f] around a [w] × [h] photo. */
    fun layout(w: Int, h: Int, f: Frame): FrameBox {
        if (!f.on || w <= 0 || h <= 0) return FrameBox(w, h, 0, 0, w, h, 0xFF000000.toInt())
        val short = min(w, h).toFloat()
        val b = if (f.style == FrameStyle.NONE) 0f else max(1f, f.width * short)
        var left = b; var right = b; var top = b
        var bottom = if (f.style == FrameStyle.POLAROID) b * 3.2f + short * 0.04f else b
        if (f.style == FrameStyle.FILM) { top = b * 1.6f; bottom = b * 1.6f }
        var ow = w + left + right
        var oh = h + top + bottom
        val ratio = FRAME_RATIOS[f.ratio].second
        if (ratio > 0f) {
            // pad the shorter direction so the canvas has the chosen width / height ratio
            if (ow / oh < ratio) { val add = oh * ratio - ow; left += add / 2; right += add / 2; ow += add }
            else { val add = ow / ratio - oh; top += add / 2; bottom += add / 2; oh += add }
        }
        return FrameBox(ow.roundToInt(), oh.roundToInt(), left.roundToInt(), top.roundToInt(), w, h, f.style.color)
    }
}

/**
 * Rasterises masks into a small RGBA map the shader reads: R = exposure, G = saturation,
 * B = temperature, A = contrast, each encoded 128 ± 127 for ±(4 EV | 100). Several masks add up.
 */
object MaskRaster {

    /** Weight 0..1 of one mask at map resolution. [px] = the (edited) photo at map size, for luma / colour masks. */
    fun weight(m: Mask, w: Int, h: Int, px: IntArray?): FloatArray {
        val out = FloatArray(w * h)
        val short = min(w, h).toFloat()
        when (m.type) {
            MaskType.RADIAL -> {
                val rx = max(0.5f, m.rx * w); val ry = max(0.5f, m.ry * h)
                val inner = 1f - m.feather.coerceIn(0f, 1f) * 0.95f
                for (y in 0 until h) for (x in 0 until w) {
                    val dx = (x + 0.5f - m.cx * w) / rx; val dy = (y + 0.5f - m.cy * h) / ry
                    val d = sqrt(dx * dx + dy * dy)
                    out[y * w + x] = 1f - smooth(inner, 1f, d)
                }
            }
            MaskType.LINEAR -> {
                val ax = m.x0 * w; val ay = m.y0 * h
                val vx = m.x1 * w - ax; val vy = m.y1 * h - ay
                val len2 = max(1e-3f, vx * vx + vy * vy)
                for (y in 0 until h) for (x in 0 until w) {
                    val t = ((x + 0.5f - ax) * vx + (y + 0.5f - ay) * vy) / len2
                    out[y * w + x] = 1f - smooth(0f, 1f, t)
                }
            }
            MaskType.BRUSH -> for (s in m.strokes) paint(out, w, h, short, s)
            MaskType.LUMA -> if (px != null) {
                val lo = m.lo; val hi = max(m.lo, m.hi); val so = max(0.005f, m.soft)
                for (i in out.indices) {
                    val l = luma(px[i])
                    out[i] = smooth(lo - so, lo, l) * (1f - smooth(hi, hi + so, l))
                }
            }
            MaskType.COLOR -> if (px != null) {
                val hsv = FloatArray(3)
                for (i in out.indices) {
                    hsv(px[i], hsv)
                    val dh = abs(((hsv[0] - m.hue) % 1f + 1.5f) % 1f - 0.5f)
                    val hw = 1f - smooth(m.hueRange * 0.6f, m.hueRange * 1.4f, dh)
                    out[i] = hw * smooth(0.06f, 0.2f, hsv[1]) * smooth(0.04f, 0.12f, hsv[2])
                }
            }
        }
        if (m.invert) for (i in out.indices) out[i] = 1f - out[i]
        return out
    }

    private fun paint(out: FloatArray, w: Int, h: Int, short: Float, s: Stroke) {
        val r = max(1f, s.size * short / 2f)
        val step = max(0.5f, r / 4f)
        val p = s.pts
        var i = 0
        var lx = p[0] * w; var ly = p[1] * h
        dab(out, w, h, lx, ly, r, s.erase)
        while (i + 3 < p.size) {
            val nx = p[i + 2] * w; val ny = p[i + 3] * h
            val dist = hypot(nx - lx, ny - ly)
            val n = (dist / step).toInt()
            for (k in 1..n) dab(out, w, h, lx + (nx - lx) * k / n, ly + (ny - ly) * k / n, r, s.erase)
            if (n == 0) dab(out, w, h, nx, ny, r, s.erase)
            lx = nx; ly = ny; i += 2
        }
    }

    private fun dab(out: FloatArray, w: Int, h: Int, cx: Float, cy: Float, r: Float, erase: Boolean) {
        val x0 = max(0, (cx - r).toInt()); val x1 = min(w - 1, (cx + r).toInt() + 1)
        val y0 = max(0, (cy - r).toInt()); val y1 = min(h - 1, (cy + r).toInt() + 1)
        for (y in y0..y1) for (x in x0..x1) {
            val d = hypot(x + 0.5f - cx, y + 0.5f - cy) / r
            if (d >= 1f) continue
            val a = 1f - smooth(0.5f, 1f, d)   // soft edge
            val i = y * w + x
            out[i] = if (erase) out[i] * (1f - a) else max(out[i], a)
        }
    }

    /** The shader map for all masks, or null when no mask has an effect. */
    fun encode(masks: List<Mask>, w: Int, h: Int, px: IntArray?): IntArray? {
        val active = masks.filter { it.hasEffect }
        if (active.isEmpty()) return null
        val ev = FloatArray(w * h); val sa = FloatArray(w * h); val te = FloatArray(w * h); val co = FloatArray(w * h)
        for (m in active) {
            val wt = weight(m, w, h, px)
            for (i in wt.indices) {
                val a = wt[i]
                if (a <= 0f) continue
                ev[i] += a * m.exposure / 4f; sa[i] += a * m.saturation / 100f
                te[i] += a * m.temp / 100f; co[i] += a * m.contrast / 100f
            }
        }
        return IntArray(w * h) { i -> (enc(co[i]) shl 24) or (enc(ev[i]) shl 16) or (enc(sa[i]) shl 8) or enc(te[i]) }
    }

    /** -1..1 → 1..255 with 128 = zero. */
    fun enc(v: Float): Int = (128 + v.coerceIn(-1f, 1f) * 127f).roundToInt().coerceIn(1, 255)
    fun dec(b: Int): Float = (b - 128) / 127f
}

/** CPU pixel operations on ARGB arrays (proxy for preview, full resolution for export). */
object PixelOps {

    fun apply(ops: LocalOps, px: IntArray, w: Int, h: Int) {
        for (s in ops.spots) heal(px, w, h, s)
        if (ops.blur.on) lensBlur(px, w, h, ops.blur)
        for (c in ops.censors) censor(px, w, h, c)
    }

    // ---------- retouch ----------
    /** Copies the source circle over the spot, matching its brightness / colour to the spot's surroundings. */
    fun heal(px: IntArray, w: Int, h: Int, s: Spot) {
        val short = min(w, h)
        val r = max(1.5f, s.r * short)
        val dx = s.x * w; val dy = s.y * h; val sx = s.sx * w; val sy = s.sy * h
        val ringD = ringMean(px, w, h, dx, dy, r)
        val ringS = ringMean(px, w, h, sx, sy, r)
        val off = FloatArray(3) { ringD[it] - ringS[it] }
        val x0 = max(0, (dx - r).toInt()); val x1 = min(w - 1, (dx + r).toInt() + 1)
        val y0 = max(0, (dy - r).toInt()); val y1 = min(h - 1, (dy + r).toInt() + 1)
        // read the source first, so overlapping source / target don't smear
        val bw = x1 - x0 + 1; val bh = y1 - y0 + 1
        if (bw <= 0 || bh <= 0) return
        val src = IntArray(bw * bh)
        for (y in 0 until bh) for (x in 0 until bw) {
            val qx = (x0 + x + (sx - dx)).roundToInt().coerceIn(0, w - 1)
            val qy = (y0 + y + (sy - dy)).roundToInt().coerceIn(0, h - 1)
            src[y * bw + x] = px[qy * w + qx]
        }
        for (y in y0..y1) for (x in x0..x1) {
            val d = hypot(x + 0.5f - dx, y + 0.5f - dy) / r
            if (d >= 1f) continue
            val a = 1f - smooth(0.6f, 1f, d)
            val c = src[(y - y0) * bw + (x - x0)]
            val i = y * w + x
            val o = px[i]
            val nr = mixc((o shr 16) and 255, ((c shr 16) and 255) + off[0], a)
            val ng = mixc((o shr 8) and 255, ((c shr 8) and 255) + off[1], a)
            val nb = mixc(o and 255, (c and 255) + off[2], a)
            px[i] = (0xFF shl 24) or (nr shl 16) or (ng shl 8) or nb
        }
    }

    private fun mixc(a: Int, b: Float, t: Float) = (a + (b - a) * t).roundToInt().coerceIn(0, 255)

    private fun ringMean(px: IntArray, w: Int, h: Int, cx: Float, cy: Float, r: Float): FloatArray {
        val sum = FloatArray(3); var n = 0
        val samples = 48
        for (k in 0 until samples) {
            val ang = k * (Math.PI * 2 / samples)
            for (rr in floatArrayOf(1.1f, 1.3f)) {
                val x = (cx + cos(ang) * r * rr).roundToInt(); val y = (cy + sin(ang) * r * rr).roundToInt()
                if (x !in 0 until w || y !in 0 until h) continue
                val c = px[y * w + x]
                sum[0] += ((c shr 16) and 255).toFloat(); sum[1] += ((c shr 8) and 255).toFloat(); sum[2] += (c and 255).toFloat(); n++
            }
        }
        if (n == 0) return sum
        return FloatArray(3) { sum[it] / n }
    }

    /**
     * Picks a nearby source that looks like the spot's surroundings (texture-matched ring), so a tap is
     * enough. Returns normalised (sx, sy).
     */
    fun autoSource(px: IntArray, w: Int, h: Int, x: Float, y: Float, r: Float): Pair<Float, Float> {
        val short = min(w, h)
        val rp = max(1.5f, r * short)
        val cx = x * w; val cy = y * h
        val ref = ringSamples(px, w, h, cx, cy, rp)
        var best = Float.MAX_VALUE; var bx = cx; var by = cy - 2.5f * rp
        for (dist in floatArrayOf(2.2f, 3f, 4f)) for (k in 0 until 16) {
            val ang = k * Math.PI * 2 / 16
            val qx = (cx + cos(ang) * rp * dist).toFloat(); val qy = (cy + sin(ang) * rp * dist).toFloat()
            if (qx - rp * 1.3f < 0 || qy - rp * 1.3f < 0 || qx + rp * 1.3f >= w || qy + rp * 1.3f >= h) continue
            val cand = ringSamples(px, w, h, qx, qy, rp)
            var score = 0f
            for (i in ref.indices) score += abs(ref[i] - cand[i])
            score *= (1f + dist * 0.05f) // prefer closer sources
            if (score < best) { best = score; bx = qx; by = qy }
        }
        return (bx / w).coerceIn(0f, 1f) to (by / h).coerceIn(0f, 1f)
    }

    private fun ringSamples(px: IntArray, w: Int, h: Int, cx: Float, cy: Float, r: Float): FloatArray {
        val out = FloatArray(24 * 3)
        for (k in 0 until 24) {
            val ang = k * Math.PI * 2 / 24
            val x = (cx + cos(ang) * r * 1.2f).roundToInt().coerceIn(0, w - 1)
            val y = (cy + sin(ang) * r * 1.2f).roundToInt().coerceIn(0, h - 1)
            val c = px[y * w + x]
            out[k * 3] = ((c shr 16) and 255).toFloat(); out[k * 3 + 1] = ((c shr 8) and 255).toFloat(); out[k * 3 + 2] = (c and 255).toFloat()
        }
        return out
    }

    // ---------- censor ----------
    fun censor(px: IntArray, w: Int, h: Int, c: Censor) {
        val x0 = (c.x * w).toInt().coerceIn(0, w); val y0 = (c.y * h).toInt().coerceIn(0, h)
        val x1 = ((c.x + c.w) * w).roundToInt().coerceIn(0, w); val y1 = ((c.y + c.h) * h).roundToInt().coerceIn(0, h)
        if (x1 <= x0 || y1 <= y0) return
        val short = min(w, h)
        when (c.style) {
            CensorStyle.BLACK -> for (y in y0 until y1) for (x in x0 until x1) px[y * w + x] = 0xFF000000.toInt()
            CensorStyle.PIXELATE -> {
                val block = max(2, (short * (0.015f + c.strength * 0.07f)).roundToInt())
                var by = y0
                while (by < y1) {
                    var bx = x0
                    val ey = min(y1, by + block)
                    while (bx < x1) {
                        val ex = min(x1, bx + block)
                        var r = 0L; var g = 0L; var b = 0L; var n = 0
                        for (y in by until ey) for (x in bx until ex) { val p = px[y * w + x]; r += (p shr 16) and 255; g += (p shr 8) and 255; b += p and 255; n++ }
                        val col = (0xFF shl 24) or ((r / n).toInt() shl 16) or ((g / n).toInt() shl 8) or (b / n).toInt()
                        for (y in by until ey) for (x in bx until ex) px[y * w + x] = col
                        bx = ex
                    }
                    by = ey
                }
            }
            CensorStyle.BLUR -> {
                val sigma = max(2f, short * (0.01f + c.strength * 0.05f))
                val pad = (sigma * 3).toInt()
                val rx0 = max(0, x0 - pad); val ry0 = max(0, y0 - pad); val rx1 = min(w, x1 + pad); val ry1 = min(h, y1 + pad)
                val rw = rx1 - rx0; val rh = ry1 - ry0
                val sub = IntArray(rw * rh)
                for (y in 0 until rh) System.arraycopy(px, (ry0 + y) * w + rx0, sub, y * rw, rw)
                val bl = gaussian(sub, rw, rh, sigma)
                for (y in y0 until y1) for (x in x0 until x1) px[y * w + x] = bl[(y - ry0) * rw + (x - rx0)]
            }
        }
    }

    // ---------- lens blur ----------
    /** 0 inside the focus area → 1 far outside. */
    fun blurWeight(b: LensBlur, w: Int, h: Int, x: Float, y: Float): Float {
        val short = min(w, h).toFloat()
        val r = b.r * short
        val fall = short * (0.04f + b.falloff * 0.5f)
        val d = when (b.mode) {
            1 -> hypot(x - b.cx * w, y - b.cy * h)
            2 -> {
                val a = Math.toRadians(b.angle.toDouble())
                abs((x - b.cx * w) * (-sin(a)) + (y - b.cy * h) * cos(a)).toFloat()
            }
            else -> return 0f
        }
        return smooth(r, r + fall, d)
    }

    fun lensBlur(px: IntArray, w: Int, h: Int, b: LensBlur) {
        val short = min(w, h).toFloat()
        val sigma = max(1f, short * 0.022f * b.amount)
        // blur is smooth, so it is computed on a smaller copy and blended back (fast, low memory)
        val f = (sigma / 4f).toInt().coerceIn(1, 8)
        val sw = max(1, (w + f - 1) / f); val sh = max(1, (h + f - 1) / f)
        val small = if (f == 1) px.copyOf() else downsample(px, w, h, f, sw, sh)
        val half = gaussian(small, sw, sh, max(0.5f, sigma * 0.45f / f))
        val full = gaussian(small, sw, sh, max(0.5f, sigma / f))
        for (y in 0 until h) for (x in 0 until w) {
            val t = blurWeight(b, w, h, x + 0.5f, y + 0.5f)
            if (t <= 0f) continue
            val i = y * w + x
            val fx = (x + 0.5f) / f - 0.5f; val fy = (y + 0.5f) / f - 0.5f
            val hv = if (f == 1) half[i] else sample(half, sw, sh, fx, fy)
            // two blur levels for a gradual fall-off instead of a hard sharp/blurred edge
            px[i] = if (t < 0.5f) mixArgb(px[i], hv, t * 2f)
                    else mixArgb(hv, if (f == 1) full[i] else sample(full, sw, sh, fx, fy), (t - 0.5f) * 2f)
        }
    }

    private fun downsample(px: IntArray, w: Int, h: Int, f: Int, sw: Int, sh: Int): IntArray {
        val out = IntArray(sw * sh)
        for (y in 0 until sh) for (x in 0 until sw) {
            var r = 0; var g = 0; var bl = 0; var n = 0
            for (yy in y * f until min(h, y * f + f)) for (xx in x * f until min(w, x * f + f)) {
                val p = px[yy * w + xx]; r += (p shr 16) and 255; g += (p shr 8) and 255; bl += p and 255; n++
            }
            out[y * sw + x] = (0xFF shl 24) or ((r / n) shl 16) or ((g / n) shl 8) or (bl / n)
        }
        return out
    }

    /** Bilinear sample of an ARGB image at (x, y) in its pixel coordinates. */
    private fun sample(px: IntArray, w: Int, h: Int, x: Float, y: Float): Int {
        val cx = x.coerceIn(0f, w - 1f); val cy = y.coerceIn(0f, h - 1f)
        val x0 = cx.toInt(); val y0 = cy.toInt(); val x1 = min(w - 1, x0 + 1); val y1 = min(h - 1, y0 + 1)
        val tx = cx - x0; val ty = cy - y0
        return mixArgb(mixArgb(px[y0 * w + x0], px[y0 * w + x1], tx), mixArgb(px[y1 * w + x0], px[y1 * w + x1], tx), ty)
    }

    fun mixArgb(a: Int, b: Int, t: Float): Int {
        val r = (((a shr 16) and 255) + (((b shr 16) and 255) - ((a shr 16) and 255)) * t).roundToInt()
        val g = (((a shr 8) and 255) + (((b shr 8) and 255) - ((a shr 8) and 255)) * t).roundToInt()
        val bl = ((a and 255) + ((b and 255) - (a and 255)) * t).roundToInt()
        return (0xFF shl 24) or (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or bl.coerceIn(0, 255)
    }

    /** Channel-at-a-time Gaussian (three box passes): needs only two extra planes of memory. */
    fun gaussian(px: IntArray, w: Int, h: Int, sigma: Float): IntArray {
        val boxes = boxesFor(sigma)
        val out = IntArray(w * h) { 0xFF shl 24 }
        val ch = IntArray(w * h); val tmp = IntArray(w * h)
        for (shift in intArrayOf(16, 8, 0)) {
            for (i in px.indices) ch[i] = (px[i] shr shift) and 255
            for (bx in boxes) { boxH(ch, tmp, w, h, bx); boxV(tmp, ch, w, h, bx) }
            for (i in out.indices) out[i] = out[i] or (ch[i].coerceIn(0, 255) shl shift)
        }
        return out
    }

    private fun boxesFor(sigma: Float): IntArray {
        val n = 3
        val wIdeal = sqrt(12.0 * sigma * sigma / n + 1)
        var wl = wIdeal.toInt(); if (wl % 2 == 0) wl--
        val wu = wl + 2
        val mIdeal = (12.0 * sigma * sigma - n * wl * wl - 4.0 * n * wl - 3.0 * n) / (-4.0 * wl - 4)
        val m = mIdeal.roundToInt()
        return IntArray(n) { ((if (it < m) wl else wu) - 1) / 2 }
    }

    private fun boxH(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int) {
        if (r <= 0) { System.arraycopy(src, 0, dst, 0, src.size); return }
        val div = 2 * r + 1
        for (y in 0 until h) {
            val o = y * w
            var acc = 0
            for (k in -r..r) acc += src[o + k.coerceIn(0, w - 1)]
            for (x in 0 until w) {
                dst[o + x] = acc / div
                acc += src[o + min(w - 1, x + r + 1)] - src[o + max(0, x - r)]
            }
        }
    }

    private fun boxV(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int) {
        if (r <= 0) { System.arraycopy(src, 0, dst, 0, src.size); return }
        val div = 2 * r + 1
        for (x in 0 until w) {
            var acc = 0
            for (k in -r..r) acc += src[k.coerceIn(0, h - 1) * w + x]
            for (y in 0 until h) {
                dst[y * w + x] = acc / div
                acc += src[min(h - 1, y + r + 1) * w + x] - src[max(0, y - r) * w + x]
            }
        }
    }
}

internal fun smooth(e0: Float, e1: Float, x: Float): Float {
    if (e1 <= e0) return if (x < e0) 0f else 1f
    val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

internal fun luma(c: Int): Float = (((c shr 16) and 255) * 0.2126f + ((c shr 8) and 255) * 0.7152f + (c and 255) * 0.0722f) / 255f

/** h 0..1, s 0..1, v 0..1 */
internal fun hsv(c: Int, out: FloatArray) {
    val r = ((c shr 16) and 255) / 255f; val g = ((c shr 8) and 255) / 255f; val b = (c and 255) / 255f
    val mx = max(r, max(g, b)); val mn = min(r, min(g, b)); val d = mx - mn
    var hh = when {
        d < 1e-6f -> 0f
        mx == r -> ((g - b) / d) % 6f
        mx == g -> (b - r) / d + 2f
        else -> (r - g) / d + 4f
    } / 6f
    if (hh < 0f) hh += 1f
    out[0] = hh; out[1] = if (mx <= 0f) 0f else d / mx; out[2] = mx
}

