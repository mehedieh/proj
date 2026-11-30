package com.mehedi.fndrcam

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.InputStreamReader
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
    private const val MAX_CUBE = 129  // largest .cube we accept (65 and 33 are the usual sizes)

    private fun c(hex: String) = android.graphics.Color.parseColor(hex)

    /** Built-in recipes: a colour LUT (tools/lutgen.py) plus default effects. */
    private val builtIn by lazy {
        listOf(
            Look("none", "NONE", "NONE", null, false, c("#4A4A4A")),
            Look("natural", "NATURAL", "NATURAL", "asset:natural_lut.png", false, c("#B9A58A")),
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
                FxParams(grain = 0.25f))
        )
    }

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

    fun open(ctx: Context, source: String): InputStream = when {
        source.startsWith("asset:") -> ctx.assets.open(source.removePrefix("asset:"))
        source.startsWith("file:") -> File(source.removePrefix("file:")).inputStream()
        else -> throw IllegalArgumentException("Unknown LUT source")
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
        val stream = ctx.contentResolver.openInputStream(uri) ?: throw ImportException("Could not open the file")
        val cube = stream.use { parseCube(it) }

        val title = (cube.title ?: displayName?.substringBeforeLast('.') ?: "CUSTOM")
        val clean = title.uppercase(Locale.US)
            .replace(Regex("[^A-Z0-9 ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(24)
            .ifEmpty { "CUSTOM" }

        val bmp = toLutBitmap(cube)
        val file = File(dir(ctx), "${System.currentTimeMillis()}_${clean.replace(' ', '_')}.png")
        try {
            FileOutputStream(file).use { out ->
                if (!bmp.compress(Bitmap.CompressFormat.PNG, 100, out)) throw ImportException("Could not save the LUT")
            }
        } finally {
            bmp.recycle()
        }
        return lookForFile(file)
    }

    private fun queryName(ctx: Context, uri: Uri): String? = try {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    } catch (e: Exception) {
        null
    }

    private class Cube(
        val size: Int,
        val data: FloatArray,     // r fastest, then g, then b; 3 floats per entry
        val min: FloatArray,
        val max: FloatArray,
        val title: String?
    )

    private fun parseCube(input: InputStream): Cube {
        val reader = BufferedReader(InputStreamReader(input, Charsets.UTF_8), 1 shl 16)
        var size = 0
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
            if (lineNo > 3_000_000) throw ImportException("File is too large")
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val first = line[0]
            if (first.isLetter()) {
                val key = line.substringBefore(' ').substringBefore('\t').uppercase(Locale.US)
                val rest = line.substring(key.length).trim()
                when (key) {
                    "TITLE" -> title = rest.trim('"').trim()
                    "LUT_3D_SIZE" -> {
                        size = rest.toIntOrNull() ?: throw ImportException("Bad LUT_3D_SIZE")
                        if (size < 2 || size > MAX_CUBE) throw ImportException("LUT size $size is not supported (2–$MAX_CUBE)")
                        total = size * size * size
                        data = FloatArray(total * 3)
                    }
                    "LUT_1D_SIZE" -> throw ImportException("1D LUTs aren't supported, use a 3D .cube")
                    "DOMAIN_MIN" -> readTriple(rest, ws, min)
                    "DOMAIN_MAX" -> readTriple(rest, ws, max)
                    "LUT_3D_INPUT_RANGE" -> {
                        val p = rest.split(ws)
                        val lo = p.getOrNull(0)?.toFloatOrNull()
                        val hi = p.getOrNull(1)?.toFloatOrNull()
                        if (lo != null && hi != null) { min.fill(lo); max.fill(hi) }
                    }
                    else -> { /* unknown keyword: ignore */ }
                }
                continue
            }
            val d = data ?: throw ImportException("Not a 3D .cube file (no LUT_3D_SIZE before the data)")
            if (count >= total) continue
            val p = line.split(ws)
            if (p.size < 3) throw ImportException("Bad data on line $lineNo")
            val r = p[0].toFloatOrNull()
            val g = p[1].toFloatOrNull()
            val b = p[2].toFloatOrNull()
            if (r == null || g == null || b == null) throw ImportException("Bad number on line $lineNo")
            val i = count * 3
            d[i] = r; d[i + 1] = g; d[i + 2] = b
            count++
        }
        val d = data ?: throw ImportException("Not a 3D .cube file")
        if (count < total) throw ImportException("LUT is incomplete ($count of $total entries)")
        for (c in 0..2) if (max[c] <= min[c]) throw ImportException("Bad DOMAIN_MIN / DOMAIN_MAX")
        return Cube(size, d, min, max, title)
    }

    private fun readTriple(s: String, ws: Regex, into: FloatArray) {
        val p = s.split(ws)
        for (i in 0..2) p.getOrNull(i)?.toFloatOrNull()?.let { into[i] = it }
    }

    /** Resample the cube to 64^3 (trilinear) and lay it out as 8x8 tiles of 64x64 (tile = blue). */
    private fun toLutBitmap(c: Cube): Bitmap {
        val px = IntArray(512 * 512)
        val n = c.size
        val nm1 = (n - 1).toFloat()
        val out = FloatArray(3)
        for (b in 0 until N) {
            val bn = norm(b, 2, c)
            for (g in 0 until N) {
                val gn = norm(g, 1, c)
                for (r in 0 until N) {
                    val rn = norm(r, 0, c)
                    sample(c, rn * nm1, gn * nm1, bn * nm1, out)
                    val x = (b % 8) * N + r
                    val y = (b / 8) * N + g
                    px[y * 512 + x] = (0xFF shl 24) or (to8(out[0]) shl 16) or (to8(out[1]) shl 8) or to8(out[2])
                }
            }
        }
        return Bitmap.createBitmap(px, 512, 512, Bitmap.Config.ARGB_8888)
    }

    /** Our grid value (0..1) expressed in the cube's input domain, as 0..1 along that axis. */
    private fun norm(i: Int, ch: Int, c: Cube): Float {
        val v = i / (N - 1).toFloat()
        return ((v - c.min[ch]) / (c.max[ch] - c.min[ch])).coerceIn(0f, 1f)
    }

    private fun to8(v: Float): Int = (v.coerceIn(0f, 1f) * 255f + 0.5f).toInt()

    private fun sample(c: Cube, x: Float, y: Float, z: Float, out: FloatArray) {
        val n = c.size
        val x0 = x.toInt().coerceIn(0, n - 2)
        val y0 = y.toInt().coerceIn(0, n - 2)
        val z0 = z.toInt().coerceIn(0, n - 2)
        val fx = (x - x0).coerceIn(0f, 1f)
        val fy = (y - y0).coerceIn(0f, 1f)
        val fz = (z - z0).coerceIn(0f, 1f)
        val d = c.data
        fun idx(r: Int, g: Int, b: Int) = ((b * n + g) * n + r) * 3
        val i000 = idx(x0, y0, z0); val i100 = idx(x0 + 1, y0, z0)
        val i010 = idx(x0, y0 + 1, z0); val i110 = idx(x0 + 1, y0 + 1, z0)
        val i001 = idx(x0, y0, z0 + 1); val i101 = idx(x0 + 1, y0, z0 + 1)
        val i011 = idx(x0, y0 + 1, z0 + 1); val i111 = idx(x0 + 1, y0 + 1, z0 + 1)
        for (k in 0..2) {
            val a = d[i000 + k] + (d[i100 + k] - d[i000 + k]) * fx
            val bb = d[i010 + k] + (d[i110 + k] - d[i010 + k]) * fx
            val cc = d[i001 + k] + (d[i101 + k] - d[i001 + k]) * fx
            val dd = d[i011 + k] + (d[i111 + k] - d[i011 + k]) * fx
            val e = a + (bb - a) * fy
            val f = cc + (dd - cc) * fy
            out[k] = e + (f - e) * fz
        }
    }
}
