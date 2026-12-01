package com.mehedi.fndrcam.editor

/**
 * Edit parameters. Everything the editor can change is a [P] (a number) plus the tone curves and
 * the chosen look. Groups drive presets, copy/paste and the XMP-style mapping.
 */
enum class Group(val label: String) {
    LIGHT("Light"), CURVE("Tone curve"), WB("White balance"), COLOR("Color"), HSL("Color mixer"),
    GRADING("Color grading"), BW("Black & white"), DETAIL("Detail"), EFFECTS("Effects"), LOOK("Look"),
    MASKS("Masks"), RETOUCH("Retouch & censor"), BLUR("Lens blur"), FRAME("Frame")
}

enum class P(
    val key: String, val label: String, val min: Float, val max: Float,
    val def: Float, val group: Group, val decimals: Int = 0
) {
    // Light
    EXPOSURE("exposure", "Exposure", -5f, 5f, 0f, Group.LIGHT, 2),
    CONTRAST("contrast", "Contrast", -100f, 100f, 0f, Group.LIGHT),
    HIGHLIGHTS("highlights", "Highlights", -100f, 100f, 0f, Group.LIGHT),
    SHADOWS("shadows", "Shadows", -100f, 100f, 0f, Group.LIGHT),
    WHITES("whites", "Whites", -100f, 100f, 0f, Group.LIGHT),
    BLACKS("blacks", "Blacks", -100f, 100f, 0f, Group.LIGHT),

    // White balance (relative for JPEG; as-shot = 0)
    TEMP("temp", "Temperature", -100f, 100f, 0f, Group.WB),
    TINT("tint", "Tint", -100f, 100f, 0f, Group.WB),

    // Color
    VIBRANCE("vibrance", "Vibrance", -100f, 100f, 0f, Group.COLOR),
    SATURATION("saturation", "Saturation", -100f, 100f, 0f, Group.COLOR),
    HUE("hue", "Hue", -180f, 180f, 0f, Group.COLOR),

    // 8-band mixer: hue / saturation / luminance per band
    H0("h0", "Hue", -100f, 100f, 0f, Group.HSL), H1("h1", "Hue", -100f, 100f, 0f, Group.HSL),
    H2("h2", "Hue", -100f, 100f, 0f, Group.HSL), H3("h3", "Hue", -100f, 100f, 0f, Group.HSL),
    H4("h4", "Hue", -100f, 100f, 0f, Group.HSL), H5("h5", "Hue", -100f, 100f, 0f, Group.HSL),
    H6("h6", "Hue", -100f, 100f, 0f, Group.HSL), H7("h7", "Hue", -100f, 100f, 0f, Group.HSL),
    S0("s0", "Saturation", -100f, 100f, 0f, Group.HSL), S1("s1", "Saturation", -100f, 100f, 0f, Group.HSL),
    S2("s2", "Saturation", -100f, 100f, 0f, Group.HSL), S3("s3", "Saturation", -100f, 100f, 0f, Group.HSL),
    S4("s4", "Saturation", -100f, 100f, 0f, Group.HSL), S5("s5", "Saturation", -100f, 100f, 0f, Group.HSL),
    S6("s6", "Saturation", -100f, 100f, 0f, Group.HSL), S7("s7", "Saturation", -100f, 100f, 0f, Group.HSL),
    L0("l0", "Luminance", -100f, 100f, 0f, Group.HSL), L1("l1", "Luminance", -100f, 100f, 0f, Group.HSL),
    L2("l2", "Luminance", -100f, 100f, 0f, Group.HSL), L3("l3", "Luminance", -100f, 100f, 0f, Group.HSL),
    L4("l4", "Luminance", -100f, 100f, 0f, Group.HSL), L5("l5", "Luminance", -100f, 100f, 0f, Group.HSL),
    L6("l6", "Luminance", -100f, 100f, 0f, Group.HSL), L7("l7", "Luminance", -100f, 100f, 0f, Group.HSL),

    // Color grading: hue (0..360) + saturation per range, then balance and blending
    GS_HUE("gsHue", "Shadows hue", 0f, 360f, 220f, Group.GRADING),
    GS_SAT("gsSat", "Shadows", 0f, 100f, 0f, Group.GRADING),
    GM_HUE("gmHue", "Midtones hue", 0f, 360f, 40f, Group.GRADING),
    GM_SAT("gmSat", "Midtones", 0f, 100f, 0f, Group.GRADING),
    GH_HUE("ghHue", "Highlights hue", 0f, 360f, 45f, Group.GRADING),
    GH_SAT("ghSat", "Highlights", 0f, 100f, 0f, Group.GRADING),
    G_BALANCE("gBalance", "Balance", -100f, 100f, 0f, Group.GRADING),
    G_BLEND("gBlend", "Blending", 0f, 100f, 50f, Group.GRADING),

    // Black & white with an 8-band gray mixer
    BW("bw", "Black & white", 0f, 1f, 0f, Group.BW),
    G0("g0", "Reds", -100f, 100f, 0f, Group.BW), G1("g1", "Oranges", -100f, 100f, 0f, Group.BW),
    G2("g2", "Yellows", -100f, 100f, 0f, Group.BW), G3("g3", "Greens", -100f, 100f, 0f, Group.BW),
    G4("g4", "Aquas", -100f, 100f, 0f, Group.BW), G5("g5", "Blues", -100f, 100f, 0f, Group.BW),
    G6("g6", "Purples", -100f, 100f, 0f, Group.BW), G7("g7", "Magentas", -100f, 100f, 0f, Group.BW),

    // Detail
    SHARP_AMOUNT("sharpAmount", "Sharpening", 0f, 150f, 0f, Group.DETAIL),
    SHARP_RADIUS("sharpRadius", "Radius", 0.5f, 3f, 1f, Group.DETAIL, 1),
    SHARP_DETAIL("sharpDetail", "Detail", 0f, 100f, 25f, Group.DETAIL),
    SHARP_MASK("sharpMask", "Masking", 0f, 100f, 0f, Group.DETAIL),
    NR_LUMA("nrLuma", "Noise reduction", 0f, 100f, 0f, Group.DETAIL),
    NR_COLOR("nrColor", "Color noise", 0f, 100f, 0f, Group.DETAIL),

    // Effects
    TEXTURE("texture", "Texture", -100f, 100f, 0f, Group.EFFECTS),
    CLARITY("clarity", "Clarity", -100f, 100f, 0f, Group.EFFECTS),
    STRUCTURE("structure", "Structure", -100f, 100f, 0f, Group.EFFECTS),
    DEHAZE("dehaze", "Dehaze", -100f, 100f, 0f, Group.EFFECTS),
    GRAIN("grain", "Grain", 0f, 100f, 0f, Group.EFFECTS),
    GRAIN_SIZE("grainSize", "Grain size", 0f, 100f, 25f, Group.EFFECTS),
    GRAIN_ROUGH("grainRough", "Roughness", 0f, 100f, 50f, Group.EFFECTS),
    GLOW("glow", "Glow", 0f, 100f, 0f, Group.EFFECTS),
    HALATION("halation", "Halation", 0f, 100f, 0f, Group.EFFECTS),
    VIGNETTE("vignette", "Vignette", -100f, 100f, 0f, Group.EFFECTS),

    // Look strength (the look itself is EditState.lookId)
    LOOK_AMOUNT("lookAmount", "Intensity", 0f, 120f, 100f, Group.LOOK);

    fun clamp(v: Float) = v.coerceIn(min, max)

    companion object {
        private val byKey = values().associateBy { it.key }
        fun of(key: String): P? = byKey[key]
        val HSL_BANDS = listOf("Red", "Orange", "Yellow", "Green", "Aqua", "Blue", "Purple", "Magenta")
        val hue = listOf(H0, H1, H2, H3, H4, H5, H6, H7)
        val sat = listOf(S0, S1, S2, S3, S4, S5, S6, S7)
        val lum = listOf(L0, L1, L2, L3, L4, L5, L6, L7)
        val gray = listOf(G0, G1, G2, G3, G4, G5, G6, G7)
    }
}

/** Tone curve control points (x, y in 0..1) per channel. The default is a straight line. */
data class Curves(
    val master: List<Pair<Float, Float>> = LINE,
    val red: List<Pair<Float, Float>> = LINE,
    val green: List<Pair<Float, Float>> = LINE,
    val blue: List<Pair<Float, Float>> = LINE
) {
    fun channel(i: Int) = when (i) { 1 -> red; 2 -> green; 3 -> blue; else -> master }
    fun with(i: Int, pts: List<Pair<Float, Float>>): Curves {
        val s = pts.sortedBy { it.first }
        return when (i) { 1 -> copy(red = s); 2 -> copy(green = s); 3 -> copy(blue = s); else -> copy(master = s) }
    }
    val isIdentity get() = master == LINE && red == LINE && green == LINE && blue == LINE

    companion object {
        val LINE = listOf(0f to 0f, 1f to 1f)
    }
}

/**
 * Immutable, serialisable edit state. Originals are never touched: this is stored next to the
 * photo's URI and replayed by the renderer.
 */
data class EditState(
    val values: Map<String, Float> = emptyMap(),
    val curves: Curves = Curves(),
    val lookId: String? = null,
    val local: com.mehedi.fndrcam.editor.local.LocalOps = com.mehedi.fndrcam.editor.local.LocalOps()
) {
    operator fun get(p: P): Float = values[p.key] ?: p.def

    fun with(p: P, v: Float): EditState {
        val c = p.clamp(v)
        val m = values.toMutableMap()
        if (c == p.def) m.remove(p.key) else m[p.key] = c
        return copy(values = m)
    }

    fun isDefault(p: P) = this[p] == p.def

    val isIdentity get() = values.isEmpty() && curves.isIdentity && lookId == null && local.isEmpty

    /** Number of changed parameters in [g] (for badges). */
    fun changedIn(g: Group): Int = P.values().count { it.group == g && !isDefault(it) } +
        (if (g == Group.CURVE && !curves.isIdentity) 1 else 0) +
        (if (g == Group.LOOK && lookId != null) 1 else 0) +
        (if (g == Group.MASKS) local.masks.size else 0) +
        (if (g == Group.RETOUCH) local.spots.size + local.censors.size else 0) +
        (if (g == Group.BLUR && local.blur.on) 1 else 0) +
        (if (g == Group.FRAME && local.frame.on) 1 else 0)

    /** Copy only the chosen groups from [src] onto this state (presets, paste). */
    fun applyGroups(src: EditState, groups: Set<Group>): EditState {
        val m = values.toMutableMap()
        for (p in P.values()) if (p.group in groups) {
            val v = src.values[p.key]
            if (v == null) m.remove(p.key) else m[p.key] = v
        }
        val l = local.copy(
            masks = if (Group.MASKS in groups) src.local.masks else local.masks,
            spots = if (Group.RETOUCH in groups) src.local.spots else local.spots,
            censors = if (Group.RETOUCH in groups) src.local.censors else local.censors,
            blur = if (Group.BLUR in groups) src.local.blur else local.blur,
            frame = if (Group.FRAME in groups) src.local.frame else local.frame
        )
        return EditState(
            m,
            if (Group.CURVE in groups) src.curves else curves,
            if (Group.LOOK in groups) src.lookId else lookId,
            l
        )
    }

    /** Keep only the chosen groups (what a custom preset stores). */
    fun onlyGroups(groups: Set<Group>): EditState = EditState().applyGroups(this, groups)

    fun toJson(): String {
        val sb = StringBuilder("{\"v\":1")
        if (lookId != null) sb.append(",\"look\":").append(Json.quote(lookId))
        sb.append(",\"values\":{")
        values.entries.sortedBy { it.key }.forEachIndexed { i, e ->
            if (i > 0) sb.append(',')
            sb.append(Json.quote(e.key)).append(':').append(Json.num(e.value))
        }
        sb.append("},\"curves\":{")
        val names = listOf("m", "r", "g", "b")
        for (i in 0..3) {
            if (i > 0) sb.append(',')
            sb.append('"').append(names[i]).append("\":[")
            curves.channel(i).forEachIndexed { j, pt ->
                if (j > 0) sb.append(',')
                sb.append(Json.num(pt.first)).append(',').append(Json.num(pt.second))
            }
            sb.append(']')
        }
        sb.append('}')
        if (!local.isEmpty) sb.append(",\"local\":").append(Json.write(local.toMap()))
        sb.append('}')
        return sb.toString()
    }

    companion object {
        fun fromJson(s: String): EditState {
            val root = Json.parse(s) as? Map<*, *> ?: return EditState()
            val vals = HashMap<String, Float>()
            (root["values"] as? Map<*, *>)?.forEach { (k, v) ->
                val p = P.of(k as String) ?: return@forEach // unknown keys from newer versions are skipped
                val f = (v as? Double)?.toFloat() ?: return@forEach
                if (f.isFinite()) { val c = p.clamp(f); if (c != p.def) vals[p.key] = c }
            }
            fun pts(x: Any?): List<Pair<Float, Float>> {
                val l = (x as? List<*>)?.mapNotNull { (it as? Double)?.toFloat() } ?: return Curves.LINE
                if (l.size < 4 || l.size % 2 != 0) return Curves.LINE
                return l.chunked(2).map { it[0].coerceIn(0f, 1f) to it[1].coerceIn(0f, 1f) }.sortedBy { it.first }
            }
            val c = root["curves"] as? Map<*, *>
            val curves = if (c == null) Curves() else Curves(pts(c["m"]), pts(c["r"]), pts(c["g"]), pts(c["b"]))
            val local = try { com.mehedi.fndrcam.editor.local.LocalOps.fromMap(root["local"] as? Map<*, *>) }
                catch (e: Exception) { com.mehedi.fndrcam.editor.local.LocalOps() }
            return EditState(vals, curves, root["look"] as? String, local)
        }
    }
}
