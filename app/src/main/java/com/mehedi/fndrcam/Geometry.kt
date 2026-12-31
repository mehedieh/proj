package com.mehedi.fndrcam

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Image orientation edit: quarter turns + mirror (the dihedral part) and a fine straighten angle.
 *
 * Pure Kotlin (no Android types) so the geometry is unit-testable. The transform applied to the
 * source pixels is, in order: mirror (if [mirrored]), rotate [quarterTurns] x 90 degrees
 * clockwise, then rotate [straightenDeg] degrees clockwise about the centre and crop to the
 * largest centred rectangle of the same aspect ratio that fits inside the rotated image, so a
 * straightened photo never has empty corners.
 *
 * Button operations ([rotateCw], [flipHorizontal], [flipVertical]) compose in *screen* space:
 * tapping "flip horizontal" always mirrors what is currently on screen, whatever the current
 * quarter turns are. Internally that is matrix composition followed by decomposition back to
 * (quarterTurns, mirrored).
 */
data class Geometry(
    val quarterTurns: Int = 0,
    val mirrored: Boolean = false,
    val straightenDeg: Float = 0f
) {
    val isIdentity get() = quarterTurns % 4 == 0 && !mirrored && straightenDeg == 0f
    val isQuarterOnly get() = straightenDeg == 0f

    fun rotateCw(): Geometry = compose(ROT_CW)
    fun rotateCcw(): Geometry = compose(ROT_CCW)
    fun flipHorizontal(): Geometry = compose(FLIP_H)
    fun flipVertical(): Geometry = compose(FLIP_V)

    fun withStraighten(deg: Float): Geometry =
        copy(straightenDeg = deg.coerceIn(-45f, 45f))

    /** Dihedral matrix of the quarter/mirror part: x' = a*x + b*y, y' = c*x + d*y (centred coords). */
    fun dihedral(): IntArray {
        // R(q) clockwise in image coordinates (y down): (x, y) -> (-y, x) per quarter turn.
        var a = 1; var b = 0; var c = 0; var d = 1
        if (mirrored) { a = -1 }                       // mirror across the vertical axis first
        repeat(((quarterTurns % 4) + 4) % 4) {
            val na = -c; val nb = -d; val nc = a; val nd = b
            a = na; b = nb; c = nc; d = nd
        }
        return intArrayOf(a, b, c, d)
    }

    private fun compose(op: IntArray): Geometry {
        val m = dihedral()
        // result = op * m
        val a = op[0] * m[0] + op[1] * m[2]
        val b = op[0] * m[1] + op[1] * m[3]
        val c = op[2] * m[0] + op[3] * m[2]
        val d = op[2] * m[1] + op[3] * m[3]
        return fromDihedral(a, b, c, d, straightenDeg)
    }

    /** Size after quarter turns / mirror, before straightening. */
    fun preSize(w: Int, h: Int): Pair<Int, Int> =
        if (quarterTurns % 2 != 0) h to w else w to h

    /**
     * Output size after straightening: the largest centred rectangle with the same aspect ratio
     * as the pre-straighten image that fits inside it when rotated by [straightenDeg].
     */
    fun outputSize(w: Int, h: Int): Pair<Int, Int> {
        val (pw, ph) = preSize(w, h)
        if (straightenDeg == 0f) return pw to ph
        val t = Math.toRadians(abs(straightenDeg.toDouble()))
        val cosT = cos(t); val sinT = sin(t)
        // Crop rect (ow x oh, oh = ow * ph / pw) rotated by t must fit in pw x ph:
        //   ow*cos + oh*sin <= pw   and   ow*sin + oh*cos <= ph
        val k = ph.toDouble() / pw
        val ow = minOf(pw / (cosT + k * sinT), ph / (sinT + k * cosT))
        val oh = ow * k
        return max(1, ow.roundToInt()) to max(1, oh.roundToInt())
    }

    /**
     * Affine map from source pixels to output pixels as [a, b, tx, c, d, ty]:
     * x' = a*x + b*y + tx, y' = c*x + d*y + ty. Pixel centres are at half-integers; using
     * continuous coordinates with the image spanning [0, w] x [0, h] keeps quarter turns exact.
     */
    fun affine(w: Int, h: Int): DoubleArray {
        val m = dihedral()
        val (pw, ph) = preSize(w, h)
        val (ow, oh) = outputSize(w, h)
        val t = Math.toRadians(straightenDeg.toDouble())
        val cosT = cos(t); val sinT = sin(t)
        // straighten rotation (clockwise, y down): x' = cos*x - sin*y, y' = sin*x + cos*y
        val a = cosT * m[0] - sinT * m[2]
        val b = cosT * m[1] - sinT * m[3]
        val c = sinT * m[0] + cosT * m[2]
        val d = sinT * m[1] + cosT * m[3]
        // centre of the source maps to the centre of the output
        val tx = ow / 2.0 - (a * w / 2.0 + b * h / 2.0)
        val ty = oh / 2.0 - (c * w / 2.0 + d * h / 2.0)
        return doubleArrayOf(a, b, tx, c, d, ty)
    }

    fun mapPoint(w: Int, h: Int, x: Double, y: Double): Pair<Double, Double> {
        val m = affine(w, h)
        return (m[0] * x + m[1] * y + m[2]) to (m[3] * x + m[4] * y + m[5])
    }

    fun inversePoint(w: Int, h: Int, x: Double, y: Double): Pair<Double, Double> {
        val m = affine(w, h)
        val det = m[0] * m[4] - m[1] * m[3]
        val dx = x - m[2]; val dy = y - m[5]
        return ((m[4] * dx - m[1] * dy) / det) to ((-m[3] * dx + m[0] * dy) / det)
    }

    companion object {
        // screen-space operations as dihedral matrices [a, b, c, d]
        private val ROT_CW = intArrayOf(0, -1, 1, 0)
        private val ROT_CCW = intArrayOf(0, 1, -1, 0)
        private val FLIP_H = intArrayOf(-1, 0, 0, 1)
        private val FLIP_V = intArrayOf(1, 0, 0, -1)

        fun fromDihedral(a: Int, b: Int, c: Int, d: Int, straightenDeg: Float = 0f): Geometry {
            // Try every (quarterTurns, mirrored) and keep the one whose matrix matches.
            for (q in 0..3) for (mir in listOf(false, true)) {
                val g = Geometry(q, mir, straightenDeg)
                val m = g.dihedral()
                if (m[0] == a && m[1] == b && m[2] == c && m[3] == d) return g
            }
            return Geometry(0, false, straightenDeg)
        }

        /** A normalised crop rect (l, t, r, b) carried through a screen-space operation. */
        fun rectAfterRotateCw(l: Float, t: Float, r: Float, b: Float) =
            floatArrayOf(1f - b, l, 1f - t, r)
        fun rectAfterRotateCcw(l: Float, t: Float, r: Float, b: Float) =
            floatArrayOf(t, 1f - r, b, 1f - l)
        fun rectAfterFlipH(l: Float, t: Float, r: Float, b: Float) =
            floatArrayOf(1f - r, t, 1f - l, b)
        fun rectAfterFlipV(l: Float, t: Float, r: Float, b: Float) =
            floatArrayOf(l, 1f - b, r, 1f - t)
    }
}
