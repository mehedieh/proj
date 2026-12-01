package com.mehedi.fndrcam.editor

import kotlin.math.sqrt

/** Monotone cubic (Fritsch–Carlson) curve through tone-curve points: never overshoots. */
object Spline {

    /** Samples the curve through [pts] (x ascending, 0..1) at [n] evenly spaced x values. */
    fun sample(pts: List<Pair<Float, Float>>, n: Int = 256): FloatArray {
        val p = pts.sortedBy { it.first }.distinctBy { it.first }
        val out = FloatArray(n)
        if (p.size < 2) { for (i in 0 until n) out[i] = i / (n - 1f); return out }
        val k = p.size
        val xs = FloatArray(k) { p[it].first }
        val ys = FloatArray(k) { p[it].second }
        val d = FloatArray(k - 1) { (ys[it + 1] - ys[it]) / (xs[it + 1] - xs[it]) }
        val m = FloatArray(k)
        m[0] = d[0]; m[k - 1] = d[k - 2]
        for (i in 1 until k - 1) m[i] = if (d[i - 1] * d[i] <= 0f) 0f else (d[i - 1] + d[i]) / 2f
        for (i in 0 until k - 1) {
            if (d[i] == 0f) { m[i] = 0f; m[i + 1] = 0f; continue }
            val a = m[i] / d[i]
            val b = m[i + 1] / d[i]
            val s = a * a + b * b
            if (s > 9f) {
                val t = 3f / sqrt(s)
                m[i] = t * a * d[i]; m[i + 1] = t * b * d[i]
            }
        }
        var seg = 0
        for (j in 0 until n) {
            val x = j / (n - 1f)
            out[j] = when {
                x <= xs[0] -> ys[0]
                x >= xs[k - 1] -> ys[k - 1]
                else -> {
                    while (seg < k - 2 && x > xs[seg + 1]) seg++
                    val h = xs[seg + 1] - xs[seg]
                    val t = (x - xs[seg]) / h
                    val t2 = t * t; val t3 = t2 * t
                    (2 * t3 - 3 * t2 + 1) * ys[seg] + (t3 - 2 * t2 + t) * h * m[seg] +
                        (-2 * t3 + 3 * t2) * ys[seg + 1] + (t3 - t2) * h * m[seg + 1]
                }
            }.coerceIn(0f, 1f)
        }
        return out
    }

    /** Final per-channel curves: channel curve applied after the master curve. RGBA bytes, 256 wide. */
    fun bake(c: Curves): ByteArray {
        val m = sample(c.master); val r = sample(c.red); val g = sample(c.green); val b = sample(c.blue)
        fun look(a: FloatArray, x: Float): Float {
            val f = x * 255f
            val i = f.toInt().coerceIn(0, 254)
            val t = f - i
            return a[i] + (a[i + 1] - a[i]) * t
        }
        val out = ByteArray(256 * 4)
        for (i in 0 until 256) {
            val mv = m[i]
            out[i * 4] = (look(r, mv) * 255f + 0.5f).toInt().coerceIn(0, 255).toByte()
            out[i * 4 + 1] = (look(g, mv) * 255f + 0.5f).toInt().coerceIn(0, 255).toByte()
            out[i * 4 + 2] = (look(b, mv) * 255f + 0.5f).toInt().coerceIn(0, 255).toByte()
            out[i * 4 + 3] = 255.toByte()
        }
        return out
    }
}
