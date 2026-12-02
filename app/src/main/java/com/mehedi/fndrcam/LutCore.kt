package com.mehedi.fndrcam

/**
 * The CPU LUT maths, free of Android types so it can be unit tested against the source .cube
 * files. 64x64x64 RGB bytes, index ((b * 64 + g) * 64 + r) * 3; fixed-point trilinear lookup.
 */
class LutCore(private val data: ByteArray) {

    init { require(data.size == N * N * N * 3) { "LUT must be 64^3" } }

    /** Grades px[start until end] in place; [s256] = strength 0..256. */
    fun applyRange(px: IntArray, start: Int, end: Int, s256: Int) {
        val d = data
        val dr = 3
        val dg = N * 3
        val db = N * N * 3
        for (i in start until end) {
            val c = px[i]
            val r = (c shr 16) and 255
            val g = (c shr 8) and 255
            val b = c and 255
            val base = ((LO[b] * N + LO[g]) * N + LO[r]) * 3
            val fr = FR[r]
            val fg = FR[g]
            val fb = FR[b]
            var outR = tri(d, base, dr, dg, db, fr, fg, fb)
            var outG = tri(d, base + 1, dr, dg, db, fr, fg, fb)
            var outB = tri(d, base + 2, dr, dg, db, fr, fg, fb)
            if (s256 < 256) {
                outR = r + (((outR - r) * s256) shr 8)
                outG = g + (((outG - g) * s256) shr 8)
                outB = b + (((outB - b) * s256) shr 8)
            }
            px[i] = (c and -0x1000000) or (outR shl 16) or (outG shl 8) or outB
        }
    }

    /** Fixed-point trilinear blend of one channel; fractions are 0..256. */
    private fun tri(d: ByteArray, base: Int, dr: Int, dg: Int, db: Int, fr: Int, fg: Int, fb: Int): Int {
        val c000 = d[base].toInt() and 255
        val c100 = d[base + dr].toInt() and 255
        val c010 = d[base + dg].toInt() and 255
        val c110 = d[base + dg + dr].toInt() and 255
        val c001 = d[base + db].toInt() and 255
        val c101 = d[base + db + dr].toInt() and 255
        val c011 = d[base + db + dg].toInt() and 255
        val c111 = d[base + db + dg + dr].toInt() and 255
        val x00 = (c000 shl 8) + (c100 - c000) * fr
        val x10 = (c010 shl 8) + (c110 - c010) * fr
        val x01 = (c001 shl 8) + (c101 - c001) * fr
        val x11 = (c011 shl 8) + (c111 - c011) * fr
        val y0 = x00 + (((x10 - x00) * fg) shr 8)
        val y1 = x01 + (((x11 - x01) * fg) shr 8)
        val z = y0 + (((y1 - y0) * fb) shr 8)
        val v = (z + 128) shr 8
        return if (v < 0) 0 else if (v > 255) 255 else v
    }

    companion object {
        const val N = 64

        /** Lower grid index and 0..256 fraction for every 8-bit value. */
        private val LO = IntArray(256)
        private val FR = IntArray(256)

        init {
            for (v in 0..255) {
                val f = v * (N - 1) / 255f
                val i = f.toInt().coerceAtMost(N - 2)
                LO[v] = i
                FR[v] = ((f - i) * 256f + 0.5f).toInt().coerceIn(0, 256)
            }
        }

        /** Reads the 512x512 tile layout (8x8 tiles of 64x64: tile = blue, column = red, row = green). */
        fun fromTiles(px: IntArray, w: Int): LutCore {
            val d = ByteArray(N * N * N * 3)
            for (b in 0 until N) {
                val tx = (b % 8) * N
                val ty = (b / 8) * N
                for (g in 0 until N) {
                    for (r in 0 until N) {
                        val c = px[(ty + g) * w + tx + r]
                        val i = ((b * N + g) * N + r) * 3
                        d[i] = ((c shr 16) and 255).toByte()
                        d[i + 1] = ((c shr 8) and 255).toByte()
                        d[i + 2] = (c and 255).toByte()
                    }
                }
            }
            return LutCore(d)
        }
    }
}
