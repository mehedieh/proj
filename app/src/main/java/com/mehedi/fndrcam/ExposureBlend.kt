package com.mehedi.fndrcam

import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Multiple-exposure blend modes (names follow Canon's "Multi-expos ctrl").
 * Pure maths, no Android types: the same formulas run on the full-resolution still (CPU) and,
 * as GLSL, on the live preview (CameraGLView), so what you line up is what you get.
 */
enum class BlendMode(val label: String, val hint: String) {
    ADDITIVE("ADDITIVE", "Adds the light of every frame, like film. Brighter with each shot: lower EV about 1 stop per extra frame"),
    AVERAGE("AVERAGE", "Each frame weighs the same; overall exposure stays as metered"),
    BRIGHT("BRIGHT", "Keeps the brighter frame at every pixel. Dark silhouettes fill with the other image"),
    DARK("DARK", "Keeps the darker frame at every pixel. Bright areas fill with the other image"),
    SCREEN("SCREEN", "Soft lighten: like two slides projected together. Never blows out");

    /** Integer code shared with the preview shader. */
    val code: Int get() = ordinal + 1
}

object ExposureBlend {

    /** Display gamma used for light-adding modes (same 2.2 curve as the preview shader). */
    private const val GAMMA = 2.2

    /** Linear light scale: 24 bits, so even code 1 (0.0005 % of white) survives the round trip. */
    private const val ONE = 1 shl 24

    /** 8-bit code -> linear light (0..ONE). */
    private val TO_LIN = IntArray(256) { ((it / 255.0).pow(GAMMA) * ONE).roundToInt() }

    /** Decision points between neighbouring codes, in linear light: code c wins from MID[c] up. */
    private val MID = IntArray(256) { if (it == 0) Int.MIN_VALUE else (TO_LIN[it - 1] + TO_LIN[it]) / 2 }

    /** Coarse first guess per 256 linear steps, refined against [MID] (at most a step or two). */
    private val COARSE = ByteArray((ONE shr 8) + 1).also { t ->
        var c = 0
        for (i in t.indices) {
            val l = i shl 8
            while (c < 255 && l >= MID[c + 1]) c++
            t[i] = c.toByte()
        }
    }

    fun toLinear(v: Int): Int = TO_LIN[v and 255]

    /** Linear light -> nearest 8-bit code (clipped). */
    fun fromLinear(l: Int): Int {
        if (l <= 0) return 0
        if (l >= ONE) return 255
        var c = COARSE[l shr 8].toInt() and 255
        while (c < 255 && l >= MID[c + 1]) c++
        while (c > 0 && l < MID[c]) c--
        return c
    }

    /** Rec.601 luma ×1000, used by BRIGHT / DARK to keep whole pixels (true colours, as Canon does). */
    private fun luma(c: Int): Int = 299 * ((c shr 16) and 255) + 587 * ((c shr 8) and 255) + 114 * (c and 255)

    /**
     * Blends pixel [n] values of every array in [frames] (opaque ARGB, same layout) into [out].
     * [out] may be one of the frames. Frames keep their order: on ties BRIGHT / DARK keep the earlier.
     */
    fun blend(mode: BlendMode, frames: List<IntArray>, n: Int, out: IntArray) {
        val k = frames.size
        require(k >= 1) { "no frames" }
        if (k == 1) { if (frames[0] !== out) System.arraycopy(frames[0], 0, out, 0, n); return }
        when (mode) {
            BlendMode.ADDITIVE, BlendMode.AVERAGE -> {
                val avg = mode == BlendMode.AVERAGE
                for (i in 0 until n) {
                    var r = 0; var g = 0; var b = 0
                    for (f in frames) {
                        val c = f[i]
                        r += TO_LIN[(c shr 16) and 255]; g += TO_LIN[(c shr 8) and 255]; b += TO_LIN[c and 255]
                    }
                    if (avg) { r = (r + k / 2) / k; g = (g + k / 2) / k; b = (b + k / 2) / k }
                    out[i] = (0xFF shl 24) or (fromLinear(r) shl 16) or (fromLinear(g) shl 8) or fromLinear(b)
                }
            }
            BlendMode.BRIGHT, BlendMode.DARK -> {
                val bright = mode == BlendMode.BRIGHT
                for (i in 0 until n) {
                    var best = frames[0][i]
                    var bl = luma(best)
                    for (j in 1 until k) {
                        val c = frames[j][i]
                        val l = luma(c)
                        if (if (bright) l > bl else l < bl) { best = c; bl = l }
                    }
                    out[i] = best or (0xFF shl 24)
                }
            }
            BlendMode.SCREEN -> {
                for (i in 0 until n) {
                    var r = 0; var g = 0; var b = 0   // running "inverse" products, start at black
                    var first = true
                    for (f in frames) {
                        val c = f[i]
                        val cr = (c shr 16) and 255; val cg = (c shr 8) and 255; val cb = c and 255
                        if (first) { r = cr; g = cg; b = cb; first = false } else {
                            r = 255 - ((255 - r) * (255 - cr) + 127) / 255
                            g = 255 - ((255 - g) * (255 - cg) + 127) / 255
                            b = 255 - ((255 - b) * (255 - cb) + 127) / 255
                        }
                    }
                    out[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
        }
    }

    /** Short rotation helper shared by the frame aligner: clockwise quarter turns only. */
    fun normRot(r: Int): Int = ((r % 360) + 360) % 360
}
