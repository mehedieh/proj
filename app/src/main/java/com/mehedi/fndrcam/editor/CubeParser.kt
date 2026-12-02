package com.mehedi.fndrcam.editor

import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.util.Locale

/**
 * Adobe / Resolve .cube reader (1D and 3D, any size). Pure Kotlin so it can be unit tested.
 * A 1D LUT is expanded to an equivalent 3D table. Data order: red fastest, then green, then blue.
 */
class CubeData(
    val size: Int,          // 3D grid size
    val data: FloatArray,   // size^3 * 3
    val min: FloatArray,
    val max: FloatArray,
    val title: String?,
    val entries: Int,       // data lines read from the file
    val was1D: Boolean
) {
    /** Trilinear sample at input colour (r, g, b) in 0..1 (display space). */
    fun sample(r: Float, g: Float, b: Float, out: FloatArray) {
        val n = size
        val nm1 = (n - 1).toFloat()
        fun norm(v: Float, ch: Int) = ((v - min[ch]) / (max[ch] - min[ch])).coerceIn(0f, 1f) * nm1
        val x = norm(r, 0); val y = norm(g, 1); val z = norm(b, 2)
        val x0 = x.toInt().coerceIn(0, n - 2); val y0 = y.toInt().coerceIn(0, n - 2); val z0 = z.toInt().coerceIn(0, n - 2)
        val fx = x - x0; val fy = y - y0; val fz = z - z0
        fun idx(a: Int, b2: Int, c: Int) = ((c * n + b2) * n + a) * 3
        for (k in 0..2) {
            val c000 = data[idx(x0, y0, z0) + k]; val c100 = data[idx(x0 + 1, y0, z0) + k]
            val c010 = data[idx(x0, y0 + 1, z0) + k]; val c110 = data[idx(x0 + 1, y0 + 1, z0) + k]
            val c001 = data[idx(x0, y0, z0 + 1) + k]; val c101 = data[idx(x0 + 1, y0, z0 + 1) + k]
            val c011 = data[idx(x0, y0 + 1, z0 + 1) + k]; val c111 = data[idx(x0 + 1, y0 + 1, z0 + 1) + k]
            val a = c000 + (c100 - c000) * fx; val bb = c010 + (c110 - c010) * fx
            val c = c001 + (c101 - c001) * fx; val d = c011 + (c111 - c011) * fx
            val e = a + (bb - a) * fy; val f = c + (d - c) * fy
            out[k] = e + (f - e) * fz
        }
    }
}

object CubeParser {
    class CubeException(msg: String) : Exception(msg)

    /** 144 (Presets Store style) is the largest seen in the wild; 160³ × 3 floats ≈ 49 MB. */
    const val MAX_3D = 160
    const val MAX_1D = 65536

    fun parse(input: InputStream): CubeData {
        val reader = BufferedReader(InputStreamReader(input, Charsets.UTF_8), 1 shl 16)
        var size3 = 0
        var size1 = 0
        var title: String? = null
        val min = floatArrayOf(0f, 0f, 0f)
        val max = floatArrayOf(1f, 1f, 1f)
        var data: FloatArray? = null
        var count = 0
        var total = 0
        var lineNo = 0
        val ws = Regex("\\s+")
        while (true) {
            val raw = reader.readLine() ?: break
            lineNo++
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            if (line[0].isLetter()) {
                val key = line.substringBefore(' ').substringBefore('\t').uppercase(Locale.US)
                val rest = line.substring(key.length).trim()
                when (key) {
                    "TITLE" -> title = rest.trim('"').trim()
                    "LUT_3D_SIZE" -> {
                        size3 = rest.toIntOrNull() ?: throw CubeException("Bad LUT_3D_SIZE")
                        if (size3 < 2 || size3 > MAX_3D) throw CubeException("LUT size $size3 isn't supported (2–$MAX_3D)")
                        total = size3 * size3 * size3
                        data = FloatArray(total * 3)
                    }
                    "LUT_1D_SIZE" -> {
                        size1 = rest.toIntOrNull() ?: throw CubeException("Bad LUT_1D_SIZE")
                        if (size1 < 2 || size1 > MAX_1D) throw CubeException("1D LUT size $size1 isn't supported")
                        total = size1
                        data = FloatArray(total * 3)
                    }
                    "DOMAIN_MIN", "LUT_1D_INPUT_RANGE_MIN" -> readTriple(rest, ws, min)
                    "DOMAIN_MAX", "LUT_1D_INPUT_RANGE_MAX" -> readTriple(rest, ws, max)
                    "LUT_3D_INPUT_RANGE", "LUT_1D_INPUT_RANGE" -> {
                        val p = rest.split(ws)
                        val lo = p.getOrNull(0)?.toFloatOrNull(); val hi = p.getOrNull(1)?.toFloatOrNull()
                        if (lo != null && hi != null) { min.fill(lo); max.fill(hi) }
                    }
                    else -> {}
                }
                continue
            }
            val d = data ?: throw CubeException("No LUT_3D_SIZE / LUT_1D_SIZE before the data")
            if (count >= total) continue
            val p = line.split(ws)
            if (p.size < 3) throw CubeException("Bad data on line $lineNo")
            val r = p[0].toFloatOrNull(); val g = p[1].toFloatOrNull(); val b = p[2].toFloatOrNull()
            if (r == null || g == null || b == null) throw CubeException("Bad number on line $lineNo")
            d[count * 3] = r; d[count * 3 + 1] = g; d[count * 3 + 2] = b
            count++
        }
        val d = data ?: throw CubeException("Not a .cube LUT")
        if (count < total) throw CubeException("LUT is incomplete ($count of $total entries)")
        for (c in 0..2) if (max[c] <= min[c]) throw CubeException("Bad DOMAIN_MIN / DOMAIN_MAX")

        if (size3 > 0) return CubeData(size3, d, min, max, title, count, false)

        // 1D: per-channel curves -> 33^3 table with the same response
        val n = 33
        val out = FloatArray(n * n * n * 3)
        fun curve(ch: Int, v: Float): Float {
            val t = ((v - min[ch]) / (max[ch] - min[ch])).coerceIn(0f, 1f) * (size1 - 1)
            val i = t.toInt().coerceIn(0, size1 - 2)
            val f = t - i
            return d[i * 3 + ch] + (d[(i + 1) * 3 + ch] - d[i * 3 + ch]) * f
        }
        for (b in 0 until n) for (g in 0 until n) for (r in 0 until n) {
            val o = ((b * n + g) * n + r) * 3
            out[o] = curve(0, min[0] + (max[0] - min[0]) * r / (n - 1f))
            out[o + 1] = curve(1, min[1] + (max[1] - min[1]) * g / (n - 1f))
            out[o + 2] = curve(2, min[2] + (max[2] - min[2]) * b / (n - 1f))
        }
        return CubeData(n, out, min.copyOf(), max.copyOf(), title, count, true)
    }

    private fun readTriple(s: String, ws: Regex, into: FloatArray) {
        val p = s.split(ws)
        for (i in 0..2) p.getOrNull(i)?.toFloatOrNull()?.let { into[i] = it }
    }

    /** Writes a 3D .cube by sampling [fn] (display-space colour in -> out) on a size^3 grid. */
    fun write(title: String, size: Int, fn: (Float, Float, Float, FloatArray) -> Unit): String {
        val sb = StringBuilder()
        sb.append("TITLE \"").append(title.replace("\"", "'")).append("\"\n")
        sb.append("# Exported from CKMRA\n")
        sb.append("LUT_3D_SIZE ").append(size).append('\n')
        sb.append("DOMAIN_MIN 0.0 0.0 0.0\nDOMAIN_MAX 1.0 1.0 1.0\n")
        val o = FloatArray(3)
        val m = size - 1f
        for (b in 0 until size) for (g in 0 until size) for (r in 0 until size) {
            fn(r / m, g / m, b / m, o)
            sb.append(String.format(Locale.US, "%.6f %.6f %.6f\n", o[0].coerceIn(0f, 1f), o[1].coerceIn(0f, 1f), o[2].coerceIn(0f, 1f)))
        }
        return sb.toString()
    }
}
