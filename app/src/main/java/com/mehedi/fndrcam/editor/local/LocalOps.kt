package com.mehedi.fndrcam.editor.local

/**
 * Local (position-based) edits, all stored with normalised coordinates (0..1 of the image width /
 * height; sizes as a fraction of the short side) so they replay identically on the screen proxy
 * and on the full-resolution export.
 *
 * - masks: local exposure / contrast / saturation / temperature, rendered on the GPU
 * - spots (retouch), censors, lens blur: pixel operations on the source image (CPU)
 * - frame: border / canvas ratio, added around the finished image
 */
data class LocalOps(
    val masks: List<Mask> = emptyList(),
    val spots: List<Spot> = emptyList(),
    val censors: List<Censor> = emptyList(),
    val blur: LensBlur = LensBlur(),
    val frame: Frame = Frame()
) {
    val isEmpty get() = masks.isEmpty() && spots.isEmpty() && censors.isEmpty() && !blur.on && !frame.on

    /** True when the source pixels change (retouch, censor, blur). */
    val hasPixelOps get() = spots.isNotEmpty() || censors.isNotEmpty() || blur.on

    /** What the CPU pixel stage depends on (to know when to recompute the preview). */
    val pixelKey get() = Triple(spots, censors, blur)

    fun toMap(): Map<String, Any?> = linkedMapOf(
        "masks" to masks.map { it.toMap() },
        "spots" to spots.map { it.toMap() },
        "censors" to censors.map { it.toMap() },
        "blur" to blur.toMap(),
        "frame" to frame.toMap()
    )

    companion object {
        fun fromMap(m: Map<*, *>?): LocalOps {
            if (m == null) return LocalOps()
            fun list(k: String) = (m[k] as? List<*>)?.mapNotNull { it as? Map<*, *> } ?: emptyList()
            return LocalOps(
                list("masks").mapNotNull { Mask.fromMap(it) },
                list("spots").mapNotNull { Spot.fromMap(it) },
                list("censors").mapNotNull { Censor.fromMap(it) },
                (m["blur"] as? Map<*, *>)?.let { LensBlur.fromMap(it) } ?: LensBlur(),
                (m["frame"] as? Map<*, *>)?.let { Frame.fromMap(it) } ?: Frame()
            )
        }
    }
}

internal fun Map<*, *>.f(k: String, def: Float): Float = ((this[k] as? Number)?.toFloat() ?: def).let { if (it.isFinite()) it else def }
internal fun Map<*, *>.i(k: String, def: Int): Int = (this[k] as? Number)?.toInt() ?: def
internal fun Map<*, *>.b(k: String): Boolean = this[k] == true

enum class MaskType(val label: String) { RADIAL("Radial"), LINEAR("Linear"), BRUSH("Brush"), LUMA("Luminance"), COLOR("Color") }

/** One brush stroke: [pts] = x0, y0, x1, y1, ... normalised; [size] = diameter / short side. */
data class Stroke(val size: Float, val erase: Boolean, val pts: List<Float>) {
    fun toMap(): Map<String, Any?> = linkedMapOf("s" to size, "e" to erase, "p" to pts)
    companion object {
        fun fromMap(m: Map<*, *>): Stroke? {
            val p = (m["p"] as? List<*>)?.mapNotNull { (it as? Number)?.toFloat() } ?: return null
            if (p.size < 2 || p.size % 2 != 0) return null
            return Stroke(m.f("s", 0.08f).coerceIn(0.005f, 0.5f), m.b("e"), p)
        }
    }
}

/**
 * A local adjustment. Ranges: exposure -4..4 EV, contrast / saturation / temperature -100..100.
 * Geometry by type: RADIAL (cx, cy, rx, ry, feather), LINEAR (x0, y0 = full effect → x1, y1 = none),
 * BRUSH (strokes), LUMA (lo..hi, soft), COLOR (hue 0..1, range).
 */
data class Mask(
    val id: Int,
    val type: MaskType,
    val cx: Float = 0.5f, val cy: Float = 0.5f, val rx: Float = 0.25f, val ry: Float = 0.25f,
    val feather: Float = 0.5f,
    val x0: Float = 0.5f, val y0: Float = 0.25f, val x1: Float = 0.5f, val y1: Float = 0.6f,
    val strokes: List<Stroke> = emptyList(),
    val lo: Float = 0.6f, val hi: Float = 1f, val soft: Float = 0.15f,
    val hue: Float = 0.58f, val hueRange: Float = 0.08f,
    val invert: Boolean = false,
    val exposure: Float = 0f, val contrast: Float = 0f, val saturation: Float = 0f, val temp: Float = 0f
) {
    val hasEffect get() = exposure != 0f || contrast != 0f || saturation != 0f || temp != 0f

    fun toMap(): Map<String, Any?> = linkedMapOf(
        "id" to id, "t" to type.name, "cx" to cx, "cy" to cy, "rx" to rx, "ry" to ry, "fe" to feather,
        "x0" to x0, "y0" to y0, "x1" to x1, "y1" to y1, "st" to strokes.map { it.toMap() },
        "lo" to lo, "hi" to hi, "so" to soft, "hu" to hue, "hr" to hueRange, "inv" to invert,
        "ev" to exposure, "co" to contrast, "sa" to saturation, "te" to temp
    )

    companion object {
        fun fromMap(m: Map<*, *>): Mask? {
            val t = MaskType.values().firstOrNull { it.name == m["t"] } ?: return null
            return Mask(
                m.i("id", 0), t, m.f("cx", 0.5f), m.f("cy", 0.5f), m.f("rx", 0.25f).coerceIn(0.01f, 2f),
                m.f("ry", 0.25f).coerceIn(0.01f, 2f), m.f("fe", 0.5f).coerceIn(0f, 1f),
                m.f("x0", 0.5f), m.f("y0", 0.25f), m.f("x1", 0.5f), m.f("y1", 0.6f),
                (m["st"] as? List<*>)?.mapNotNull { (it as? Map<*, *>)?.let { s -> Stroke.fromMap(s) } } ?: emptyList(),
                m.f("lo", 0.6f).coerceIn(0f, 1f), m.f("hi", 1f).coerceIn(0f, 1f), m.f("so", 0.15f).coerceIn(0f, 0.5f),
                m.f("hu", 0.58f).coerceIn(0f, 1f), m.f("hr", 0.08f).coerceIn(0.01f, 0.5f), m.b("inv"),
                m.f("ev", 0f).coerceIn(-4f, 4f), m.f("co", 0f).coerceIn(-100f, 100f),
                m.f("sa", 0f).coerceIn(-100f, 100f), m.f("te", 0f).coerceIn(-100f, 100f)
            )
        }
    }
}

/** Retouch spot: heal the circle at (x, y) with pixels from (sx, sy). [r] = radius / short side. */
data class Spot(val x: Float, val y: Float, val r: Float, val sx: Float, val sy: Float) {
    fun toMap(): Map<String, Any?> = linkedMapOf("x" to x, "y" to y, "r" to r, "sx" to sx, "sy" to sy)
    companion object {
        fun fromMap(m: Map<*, *>): Spot? = Spot(m.f("x", -1f), m.f("y", -1f), m.f("r", 0.03f).coerceIn(0.003f, 0.3f), m.f("sx", -1f), m.f("sy", -1f))
            .takeIf { it.x in 0f..1f && it.y in 0f..1f && it.sx in 0f..1f && it.sy in 0f..1f }
    }
}

enum class CensorStyle(val label: String) { PIXELATE("Pixelate"), BLUR("Blur"), BLACK("Black bar") }

/** Censored rectangle (normalised). [strength] 0..1 sets block / blur size. */
data class Censor(val x: Float, val y: Float, val w: Float, val h: Float, val style: CensorStyle, val strength: Float = 0.5f) {
    fun toMap(): Map<String, Any?> = linkedMapOf("x" to x, "y" to y, "w" to w, "h" to h, "s" to style.name, "k" to strength)
    companion object {
        fun fromMap(m: Map<*, *>): Censor? {
            val st = CensorStyle.values().firstOrNull { it.name == m["s"] } ?: CensorStyle.PIXELATE
            val c = Censor(m.f("x", 0f).coerceIn(0f, 1f), m.f("y", 0f).coerceIn(0f, 1f), m.f("w", 0f), m.f("h", 0f), st, m.f("k", 0.5f).coerceIn(0f, 1f))
            return c.takeIf { it.w > 0.002f && it.h > 0.002f }
        }
    }
}

/**
 * Lens blur: everything outside a focus area is blurred, more with distance.
 * mode 0 = off, 1 = radial focus (cx, cy, r), 2 = linear / tilt-shift band (cx, cy, r = half
 * width, angle in degrees). [r] is a fraction of the short side.
 */
data class LensBlur(
    val mode: Int = 0, val cx: Float = 0.5f, val cy: Float = 0.5f, val r: Float = 0.22f,
    val angle: Float = 0f, val amount: Float = 0.5f, val falloff: Float = 0.5f
) {
    val on get() = mode != 0 && amount > 0.001f
    fun toMap(): Map<String, Any?> = linkedMapOf("m" to mode, "cx" to cx, "cy" to cy, "r" to r, "a" to angle, "k" to amount, "f" to falloff)
    companion object {
        fun fromMap(m: Map<*, *>) = LensBlur(m.i("m", 0).coerceIn(0, 2), m.f("cx", 0.5f), m.f("cy", 0.5f), m.f("r", 0.22f).coerceIn(0.01f, 2f),
            m.f("a", 0f), m.f("k", 0.5f).coerceIn(0f, 1f), m.f("f", 0.5f).coerceIn(0f, 1f))
    }
}

enum class FrameStyle(val label: String, val color: Int) {
    NONE("None", 0xFF000000.toInt()), WHITE("White", 0xFFFFFFFF.toInt()), BLACK("Black", 0xFF000000.toInt()),
    FILM("Film", 0xFF111111.toInt()), POLAROID("Instant", 0xFFF4F1EA.toInt())
}

/** Canvas ratios a frame can pad to (0 = keep the photo's own shape). */
val FRAME_RATIOS = listOf("Original" to 0f, "1:1" to 1f, "4:5" to 0.8f, "9:16" to 0.5625f, "16:9" to 16f / 9f, "3:2" to 1.5f)

/** Border around the finished photo. [width] = border / short side (0..0.2); [ratio] = index in [FRAME_RATIOS]. */
data class Frame(val style: FrameStyle = FrameStyle.NONE, val width: Float = 0.05f, val ratio: Int = 0) {
    val on get() = style != FrameStyle.NONE || ratio != 0
    fun toMap(): Map<String, Any?> = linkedMapOf("s" to style.name, "w" to width, "r" to ratio)
    companion object {
        fun fromMap(m: Map<*, *>) = Frame(FrameStyle.values().firstOrNull { it.name == m["s"] } ?: FrameStyle.NONE,
            m.f("w", 0.05f).coerceIn(0f, 0.2f), m.i("r", 0).coerceIn(0, FRAME_RATIOS.size - 1))
    }
}
