package com.mehedi.fndrcam

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.Locale

/**
 * One colour look. [source] is null for "no grade", "asset:<name>" for a built-in LUT PNG,
 * or "file:<absolute path>" for a LUT the user imported from a .cube file.
 * Both the live preview (GPU) and the saved photo (CPU) read the same 512x512 LUT image,
 * so the photo always matches what was on screen.
 */
data class Look(
    val id: String,
    val name: String,
    val short: String,
    val source: String?,
    val custom: Boolean,
    /** Label colour on the recipe card. */
    val color: Int = 0xFF3A3A3A.toInt(),
    /** The recipe's default film effects (grain, halation, border...). */
    val fx: FxParams = FxParams()
)

object LutLibrary {

    const val DEFAULT_ID = "natural"
    private const val DIR = "luts"
    private const val N = 64          // output grid (matches the built-in 512x512 LUT images)
    

    private fun c(hex: String) = android.graphics.Color.parseColor(hex)

    /** Built-in recipes: a colour LUT (tools/lutgen.py) plus default effects. */
    private val builtIn by lazy {
        listOf(
            Look("none", "NONE", "NONE", null, false, c("#4A4A4A")),
            Look("natural", "NATURAL", "NATURAL", "asset:natural_lut.png", false, c("#B9A58A")),
            // Bali Sunset pair (bundled 33-point .cube, pure colour: no grain/glow/border added,
            // so the saved photo is exactly the LUT at the recipe intensity).
            Look("bali_sunset", "BALI SUNSET", "BALI", "cube-asset:luts/bali_sunset.cube", false, c("#E8762B")),
            Look("bali_daylight", "BALI DAYLIGHT", "BALI DAY", "cube-asset:luts/bali_sunset_daylight_v2.cube", false, c("#1F8A80")),
            // Midnight 2027 (bundled 33-point .cube, pure colour: deep teal-blue
            // shadows, warm golden highlights for night/fireworks/street lights).
            Look("midnight_2027", "MIDNIGHT 2027", "MDNT", "cube-asset:luts/midnight_2027.cube", false, c("#1B3A5C")),
            // Fuji film simulations (bundled 25-point .cube LUTs, generated and
            // validated by tools/fuji_sims.py, graded to Mehedi's film samples).
            // The LUTs are pure colour; light default grain below matches the
            // samples and can be zeroed per recipe in the editor.
            Look("fuji_provia", "FUJI PROVIA", "PROVIA", "cube-asset:luts/fuji_provia.cube", false, c("#356B4F")),
            Look("fuji_velvia", "FUJI VELVIA", "VELVIA", "cube-asset:luts/fuji_velvia.cube", false, c("#1E7A34"),
                FxParams(grain = 0.08f, grainSize = 0.3f, grainBlur = 0.45f)),
            Look("fuji_astia", "FUJI ASTIA", "ASTIA", "cube-asset:luts/fuji_astia.cube", false, c("#9A6355"),
                FxParams(grain = 0.06f, grainSize = 0.3f, grainBlur = 0.5f)),
            Look("fuji_classic_chrome", "FUJI CLASSIC CHROME", "C.CHROME", "cube-asset:luts/fuji_classic_chrome.cube", false, c("#4A5D5A"),
                FxParams(grain = 0.18f, grainSize = 0.35f, grainBlur = 0.45f)),
            Look("fuji_classic_neg", "FUJI CLASSIC NEG", "C.NEG", "cube-asset:luts/fuji_classic_neg.cube", false, c("#7A3B2E"),
                FxParams(grain = 0.28f, grainSize = 0.4f, grainBlur = 0.4f)),
            Look("fuji_nostalgic_neg", "FUJI NOSTALGIC NEG", "NOSTALGIC", "cube-asset:luts/fuji_nostalgic_neg.cube", false, c("#8A5518"),
                FxParams(grain = 0.25f, grainSize = 0.4f, grainBlur = 0.45f)),
            Look("fuji_pro_neg_hi", "FUJI PRO NEG HI", "PRO HI", "cube-asset:luts/fuji_pro_neg_hi.cube", false, c("#6E5546"),
                FxParams(grain = 0.08f, grainSize = 0.3f, grainBlur = 0.5f)),
            Look("fuji_pro_neg_std", "FUJI PRO NEG STD", "PRO STD", "cube-asset:luts/fuji_pro_neg_std.cube", false, c("#5C6B5A"),
                FxParams(grain = 0.06f, grainSize = 0.3f, grainBlur = 0.5f)),
            Look("fuji_eterna", "FUJI ETERNA", "ETERNA", "cube-asset:luts/fuji_eterna.cube", false, c("#3E5C66"),
                FxParams(grain = 0.22f, grainSize = 0.35f, grainBlur = 0.45f)),
            // Instant-print look: use the PRINT border in the recipe editor.
            Look("fuji_acros", "FUJI ACROS", "ACROS", "cube-asset:luts/fuji_acros.cube", false, c("#2B2B2B"),
                FxParams(grain = 0.30f, grainSize = 0.35f, grainBlur = 0.4f)),
            Look("portrait160", "PORTRAIT 160", "P160", "asset:portrait160_lut.png", false, c("#8E8AD8"),
                FxParams(grain = 0.18f, grainSize = 0.3f, grainBlur = 0.5f, halation = 0.12f)),
            Look("golden200", "GOLDEN 200", "G200", "asset:golden200_lut.png", false, c("#F0A733"),
                FxParams(grain = 0.3f, grainSize = 0.35f, grainBlur = 0.4f, halation = 0.2f, vignette = 0.2f)),
            Look("cine800t", "CINE 800T", "800T", "asset:cine800t_lut.png", false, c("#2F78B4"),
                FxParams(grain = 0.35f, grainSize = 0.4f, grainBlur = 0.45f, halation = 0.55f, bloom = 0.15f, vignette = 0.15f)),
            Look("teal_amber", "TEAL & AMBER", "T&A", "asset:teal_amber_lut.png", false, c("#23978F"),
                FxParams(grain = 0.12f, vignette = 0.25f, halation = 0.1f)),
            Look("muted", "MUTED", "MUTED", "asset:muted_lut.png", false, c("#7E8E74"),
                FxParams(grain = 0.2f, grainBlur = 0.6f, blur = 0.1f)),
            Look("alpine", "ALPINE", "ALPINE", "asset:alpine_lut.png", false, c("#4C7638"),
                FxParams(grain = 0.25f, grainSize = 0.35f, vignette = 0.2f, border = Borders.PRINT)),
            Look("bright400", "BRIGHT 400", "B400", "asset:bright400_lut.png", false, c("#E2BE3C"),
                FxParams(grain = 0.45f, grainSize = 0.5f, grainBlur = 0.55f, blur = 0.25f, bloom = 0.3f, border = Borders.FILM)),
            Look("digiccd", "DIGI CCD", "CCD", "asset:digiccd_lut.png", false, c("#3FB0E6"),
                FxParams(grain = 0.15f, grainSize = 0.1f, grainBlur = 0f, bloom = 0.35f)),
            Look("mono400", "MONO 400", "M400", "asset:mono400_lut.png", false, c("#8C8C8C"),
                FxParams(grain = 0.5f, grainSize = 0.45f, grainBlur = 0.35f, vignette = 0.25f)),
            Look("gr", "GR STREET", "GR", "asset:gr_lut.png", false, c("#B4552F")),
            Look("noir", "MONO NOIR", "NOIR", "asset:mono_noir_lut.png", false, c("#2B2B2B"),
                FxParams(grain = 0.3f, vignette = 0.3f)),
            Look("classic", "MONO CLASSIC", "CLASSIC", "asset:mono_classic_lut.png", false, c("#6E6E6E"),
                FxParams(grain = 0.25f)),
            Look("sage100", "SAGE 100", "SAGE", "asset:sage100_lut.png", false, c("#7A9471"),
                FxParams(grain = 0.15f)),
            Look("rose250", "ROSE 250", "ROSE", "asset:rose250_lut.png", false, c("#D98BA0"),
                FxParams(grain = 0.2f, halation = 0.15f)),
            Look("night_tungsten", "NIGHT TUNGSTEN", "NIGHT", "asset:night_tungsten_lut.png", false, c("#3B5BA8"),
                FxParams(grain = 0.35f, halation = 0.45f, bloom = 0.1f)),
            Look("faded_print", "FADED PRINT", "FADED", "asset:faded_print_lut.png", false, c("#B7A68C"),
                FxParams(grain = 0.25f, border = Borders.PRINT)),
            Look("high_noon", "HIGH NOON", "NOON", "asset:high_noon_lut.png", false, c("#2D8BD8")),
            Look("copper", "COPPER", "COPPER", "asset:copper_lut.png", false, c("#B86B3C"),
                FxParams(grain = 0.2f, vignette = 0.2f)),
            Look("bleach", "BLEACH BYPASS", "BLEACH", "asset:bleach_lut.png", false, c("#8E9490"),
                FxParams(grain = 0.3f)),
            Look("silver1600", "SILVER 1600", "S1600", "asset:silver1600_lut.png", false, c("#5C5C5C"),
                FxParams(grain = 0.6f, grainSize = 0.55f)),
            Look("sepia", "SEPIA PRINT", "SEPIA", "asset:sepia_lut.png", false, c("#A07850"),
                FxParams(grain = 0.25f, vignette = 0.2f, border = Borders.PRINT)),
            Look(EMBER_ID, "EMBER PROCESSION", "EMBER", "cube-asset:luts/ember_procession.cube", false, c("#C2532B"),
                FxParams(grain = 0.15f, grainSize = 0.2f, grainBlur = 0.5f)),
            // ---- bundled film LUTs (tools/cube2png.py). Pure colour transforms: no grain, glow,
            // blur or border is added, so the photo is exactly the LUT applied to the camera image.
            pure("kodak_portra400_v2", "KODAK PORTRA 400 V2", "PORTRA V2", "kodak_portra400_v2_lut.png", "#D9A07A"),
            pure("ml_portra160", "PORTRA 160 · MASTIN", "PTR 160", "ml_portra160_lut.png", "#C9A48C"),
            pure("ml_portra400", "PORTRA 400 · MASTIN", "PTR 400", "ml_portra400_lut.png", "#D19470"),
            pure("ml_portra800", "PORTRA 800 · MASTIN", "PTR 800", "ml_portra800_lut.png", "#B97A5E"),
            pure("ml_fuji160ns", "FUJI 160NS · MASTIN", "160NS", "ml_fuji160ns_lut.png", "#6F9C83"),
            pure("ml_400h_neutral", "FUJI 400H NEUTRAL · MASTIN", "400H N", "ml_400h_neutral_lut.png", "#8DA89A"),
            pure("ml_400h_blue", "FUJI 400H BLUE · MASTIN", "400H B", "ml_400h_blue_lut.png", "#6F95B8"),
            pure("natura1600", "NATURA 1600", "NAT1600", "natura1600_lut.png", "#7C8B5C"),
            pure("cinestill_800t", "CINESTILL 800T", "CS 800T", "cinestill_800t_lut.png", "#3D6FB0"),
            pure("asteroid_city", "ASTEROID CITY", "ASTEROID", "asteroid_city_lut.png", "#E0A84F"),
            pure("og_green_fade", "OG GREEN FADE", "OG FADE", "og_green_fade_lut.png", "#5E7D5A"),
            pure("cool_teal_25", "COOL TEAL", "TEAL 25", "lut25_lut.png", "#2E8C8C"),
            pure("ml_panf", "PAN F · MASTIN", "PAN F", "ml_panf_lut.png", "#9A9A9A"),
            pure("ml_hp5", "HP5 · MASTIN", "HP5", "ml_hp5_lut.png", "#7A7A7A"),
            pure("ml_delta3200", "DELTA 3200 · MASTIN", "D3200", "ml_delta3200_lut.png", "#5A5A5A"),
            pure("tmax_p3200", "T-MAX P3200", "TMAX3200", "tmax_p3200_lut.png", "#454545")
        )
    }

    private fun pure(id: String, name: String, short: String, asset: String, color: String) =
        Look(id, name, short, "asset:$asset", false, c(color))


    /** Your bundled LUT; a low-key warm festival grade (sRGB/Rec.709 in, Rec.709 out). */
    const val EMBER_ID = "ember_procession"

    private fun dir(ctx: Context): File = File(ctx.filesDir, DIR).also { it.mkdirs() }

    /** Built-in looks first, then imported LUTs, oldest import first. */
    fun all(ctx: Context): List<Look> {
        val files = dir(ctx).listFiles { f -> f.isFile && f.name.endsWith(".png") }
            ?.sortedBy { it.name } ?: emptyList()
        return builtIn + files.map { lookForFile(it) }
    }

    private fun lookForFile(f: File): Look {
        // file name: <millis>_<SANITISED_NAME>.png
        val stem = f.name.removeSuffix(".png")
        val name = stem.substringAfter('_', stem).replace('_', ' ').trim().ifEmpty { "CUSTOM" }
        return Look("file:" + f.name, name, shortName(name), "file:" + f.absolutePath, true, 0xFF5A5A5A.toInt())
    }

    private fun shortName(name: String): String =
        if (name.length <= 10) name else name.take(9).trimEnd() + "…"

    /** Opens the 512x512 LUT image for a look source. Bundled .cube files are converted once and cached. */
    fun open(ctx: Context, source: String): InputStream = when {
        source.startsWith("asset:") -> ctx.assets.open(source.removePrefix("asset:"))
        source.startsWith("file:") -> File(source.removePrefix("file:")).inputStream()
        source.startsWith("cube-asset:") -> cachedCube(ctx, source.removePrefix("cube-asset:")).inputStream()
        else -> throw IllegalArgumentException("Unknown LUT source")
    }

    private val cubeLock = Any()

    private fun cachedCube(ctx: Context, asset: String): File = synchronized(cubeLock) {
        val dir = File(ctx.filesDir, "lutcache").also { it.mkdirs() }
        val out = File(dir, asset.replace('/', '_') + ".v1.png")
        if (out.exists() && out.length() > 0) return out
        val cube = ctx.assets.open(asset).use { com.mehedi.fndrcam.editor.CubeParser.parse(it) }
        val bmp = toLutBitmap(cube)
        val tmp = File(dir, out.name + ".tmp")
        FileOutputStream(tmp).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()
        tmp.renameTo(out)
        out
    }

    fun delete(ctx: Context, look: Look): Boolean {
        val src = look.source ?: return false
        if (!look.custom || !src.startsWith("file:")) return false
        LutTable.evict(src)
        return File(src.removePrefix("file:")).delete()
    }

    class ImportException(msg: String) : Exception(msg)

    /**
     * Reads a 3D .cube LUT (Adobe / Resolve format), resamples it to a 64x64x64 grid and stores
     * it as a 512x512 LUT image next to the built-in ones. Returns the new look.
     */
    fun importCube(ctx: Context, uri: Uri): Look {
        val displayName = queryName(ctx, uri)
        if (displayName != null && !displayName.lowercase(Locale.US).endsWith(".cube") && '.' in displayName) {
            throw ImportException("$displayName isn't a .cube file")
        }
        val stream = ctx.contentResolver.openInputStream(uri) ?: throw ImportException("Could not open the file")
        val cube = try {
            stream.use { com.mehedi.fndrcam.editor.CubeParser.parse(it) }
        } catch (e: com.mehedi.fndrcam.editor.CubeParser.CubeException) {
            throw ImportException(e.message ?: "Not a valid .cube LUT")
        } catch (e: OutOfMemoryError) {
            throw ImportException("This LUT is too large for the memory available")
        }

        // The file name first: it's what the user picked and sees. TITLE lines are often generic
        // ("Neutral-512", "lutCreatorJs_25") and identical across a whole pack.
        fun cleanName(t: String) = t.uppercase(Locale.US)
            .replace(Regex("[^A-Z0-9 ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(24)
        val fromFile = displayName?.substringBeforeLast('.')?.let { cleanName(it) }?.takeIf { it.length >= 2 }
        val base = fromFile ?: cube.title?.let { cleanName(it) }?.ifEmpty { null } ?: "CUSTOM"
        // never two looks with the same name (bulk imports of a pack)
        val taken = all(ctx).map { it.name }.toSet()
        var clean = base
        var n = 2
        while (clean in taken) clean = "${base.take(21)} ${n++}"

        val bmp = toLutBitmap(cube)
        val file = File(dir(ctx), "${System.currentTimeMillis()}${(System.nanoTime() % 1000).toString().padStart(3, '0')}_${clean.replace(' ', '_')}.png")
        try {
            FileOutputStream(file).use { out ->
                if (!bmp.compress(Bitmap.CompressFormat.PNG, 100, out)) throw ImportException("Could not save the LUT")
            }
        } finally {
            bmp.recycle()
        }
        return lookForFile(file)
    }

    /** Saves a baked 512 × 512 LUT (e.g. an edit captured as a filter) as a new custom look. */
    fun saveLook(ctx: Context, name: String, bmp: Bitmap): Look {
        val clean = name.uppercase(Locale.US).replace(Regex("[^A-Z0-9 ]"), " ").replace(Regex("\\s+"), " ").trim().take(24).ifEmpty { "MY FILTER" }
        val file = File(dir(ctx), "${System.currentTimeMillis()}_${clean.replace(' ', '_')}.png")
        FileOutputStream(file).use { out ->
            if (!bmp.compress(Bitmap.CompressFormat.PNG, 100, out)) throw ImportException("Could not save the filter")
        }
        return lookForFile(file)
    }

    fun queryName(ctx: Context, uri: Uri): String? = try {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    } catch (e: Exception) {
        null
    }

    /** Resamples a parsed cube onto the app's 64^3 grid, laid out as 8x8 tiles of 64x64 (tile = blue). */
    fun toLutBitmap(c: com.mehedi.fndrcam.editor.CubeData): Bitmap {
        val px = IntArray(512 * 512)
        val out = FloatArray(3)
        for (b in 0 until N) {
            val bv = b / (N - 1f)
            for (g in 0 until N) {
                val gv = g / (N - 1f)
                for (r in 0 until N) {
                    c.sample(r / (N - 1f), gv, bv, out)
                    val x = (b % 8) * N + r
                    val y = (b / 8) * N + g
                    px[y * 512 + x] = (0xFF shl 24) or (to8(out[0]) shl 16) or (to8(out[1]) shl 8) or to8(out[2])
                }
            }
        }
        return Bitmap.createBitmap(px, 512, 512, Bitmap.Config.ARGB_8888)
    }

    private fun to8(v: Float): Int = (v.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
}
