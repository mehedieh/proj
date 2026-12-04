package com.mehedi.fndrcam

import kotlin.math.abs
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
    SCREEN("SCREEN", "Soft lighten: like two slides projected together. Never blows out"),
    MASK("SILHOUETTE", "The first frame's dark shapes are filled with the next frame; its bright areas stay clean. Shoot a backlit subject or shadow first, then the texture");

    /** Integer code shared with the preview shader. */
    val code: Int get() = ordinal + 1
}

/**
 * Placement of the second (and later) exposures in the frame, set in the review screen.
 * Offsets are fractions of the frame; angle in degrees, clockwise.
 */
data class FillTransform(
    val scale: Float = 1f,
    val dx: Float = 0f,
    val dy: Float = 0f,
    val angle: Float = 0f,
    val mirror: Boolean = false
) {
    val identity: Boolean get() = abs(scale - 1f) < 1e-3f && abs(dx) < 1e-4f && abs(dy) < 1e-4f && abs(angle) < 0.05f && !mirror
}

/**
 * Everything that shapes a multiple exposure.
 * @param opacity strength of the later exposures over the first, 0..1
 * @param threshold SILHOUETTE: brightness (0..1) of the first frame where the fill takes over
 * @param softness SILHOUETTE: width of the edge, 0 = cut-out hard, 0.5 = very soft
 * @param invert SILHOUETTE: fill the bright areas (sky, white walls) instead of the dark ones
 * @param monoBase the first frame in black & white, later frames in colour (the "colour inside the shape" look)
 */
data class MeParams(
    val mode: BlendMode = BlendMode.BRIGHT,
    val opacity: Float = 1f,
    val threshold: Float = 0.35f,
    val softness: Float = 0.12f,
    val invert: Boolean = false,
    val monoBase: Boolean = false,
    val fill: FillTransform = FillTransform()
)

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

    private fun gray(c: Int): Int {
        val y = (luma(c) + 500) / 1000
        return (0xFF shl 24) or (y shl 16) or (y shl 8) or y
    }

    /**
     * Full multiple-exposure blend: optional black & white first frame, the mode, then the strength
     * of the later frames over the first. [out] may be one of the frames.
     */
    fun blend(p: MeParams, frames: List<IntArray>, n: Int, out: IntArray) {
        val k = frames.size
        require(k >= 1) { "no frames" }
        val op = p.opacity.coerceIn(0f, 1f)
        val op256 = (op * 256f + 0.5f).toInt()
        if (p.mode == BlendMode.MASK) {
            val t = p.threshold.coerceIn(0f, 1f)
            val s = p.softness.coerceIn(0.004f, 1f)
            val lo = t - s / 2f
            val base0 = frames[0]
            for (i in 0 until n) {
                var b = base0[i]
                if (p.monoBase) b = gray(b)
                if (k == 1) { out[i] = b or (0xFF shl 24); continue }
                // fill: the next frame, or the brightest of several (more texture per shape)
                var f = frames[1][i]
                if (k > 2) {
                    var fl = luma(f)
                    for (j in 2 until k) { val c = frames[j][i]; val l = luma(c); if (l > fl) { f = c; fl = l } }
                }
                val l = luma(b) / 255000f
                var m = ((l - lo) / s).coerceIn(0f, 1f)
                m = m * m * (3f - 2f * m)                 // smoothstep: soft but clean edge
                if (!p.invert) m = 1f - m                 // dark areas take the fill
                val w = (m * op * 256f + 0.5f).toInt()
                out[i] = mix(b, f, w)
            }
            return
        }
        if (!p.monoBase && op256 >= 256) { blend(p.mode, frames, n, out); return }
        // keep the (optionally grey) first frame aside, blend, then mix by strength
        val base = IntArray(n)
        for (i in 0 until n) base[i] = if (p.monoBase) gray(frames[0][i]) else frames[0][i]
        val layers = if (p.monoBase) listOf(base) + frames.drop(1) else frames
        blend(p.mode, layers, n, out)
        if (op256 < 256) for (i in 0 until n) out[i] = mix(base[i], out[i], op256)
    }

    /** a + (b - a) * w / 256, per channel, opaque. */
    private fun mix(a: Int, b: Int, w: Int): Int {
        if (w <= 0) return a or (0xFF shl 24)
        if (w >= 256) return b or (0xFF shl 24)
        val r = ((a shr 16) and 255) + ((((b shr 16) and 255) - ((a shr 16) and 255)) * w shr 8)
        val g = ((a shr 8) and 255) + ((((b shr 8) and 255) - ((a shr 8) and 255)) * w shr 8)
        val bl = (a and 255) + (((b and 255) - (a and 255)) * w shr 8)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or bl
    }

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
            BlendMode.MASK -> blend(MeParams(mode = BlendMode.MASK), frames, n, out)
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
