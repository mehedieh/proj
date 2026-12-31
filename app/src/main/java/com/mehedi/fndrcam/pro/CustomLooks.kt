package com.mehedi.fndrcam.pro

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.mehedi.fndrcam.Look
import com.mehedi.fndrcam.LutLibrary
import com.mehedi.fndrcam.LutTable
import com.mehedi.fndrcam.editor.CubeParser
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

/**
 * Per-look adjustments stored alongside an imported .cube. Every value is -1..1 with
 * 0 = neutral. These are registered/persisted here; applying them is the renderer's job
 * (contrast/saturation/temperature/tint collapse into [CustomLooks.adjustmentMatrix];
 * highlights/shadows are a tone curve and need the shader/CPU pass).
 */
data class LookAdjustments(
    val contrast: Float = 0f,
    val saturation: Float = 0f,
    val highlights: Float = 0f,
    val shadows: Float = 0f,
    /** -1 cooler (bluer) … +1 warmer (redder). */
    val temperature: Float = 0f,
    /** -1 greener … +1 more magenta. */
    val tint: Float = 0f
) {
    fun normalized(): LookAdjustments = LookAdjustments(
        contrast.coerceIn(-1f, 1f),
        saturation.coerceIn(-1f, 1f),
        highlights.coerceIn(-1f, 1f),
        shadows.coerceIn(-1f, 1f),
        temperature.coerceIn(-1f, 1f),
        tint.coerceIn(-1f, 1f)
    )

    val isNeutral: Boolean get() = normalized() == LookAdjustments()
}

/**
 * One user-imported .cube look registered by [CustomLooks]. The original .cube is kept
 * in app files (so it can be re-exported / re-baked) next to a 512×512 LUT PNG in the
 * exact layout the existing preview/save pipeline already consumes.
 */
data class CustomLook(
    val id: String,
    val name: String,
    /** File name (not path) of the retained .cube inside the pro-looks directory. */
    val cubeFileName: String,
    /** File name of the baked 512×512 LUT PNG. */
    val lutFileName: String,
    /** Cube grid size after parsing (1D LUTs are expanded to 33 by CubeParser). */
    val cubeSize: Int,
    val was1D: Boolean,
    /** LUT strength 0..1. */
    val intensity: Float = 1f,
    val adjustments: LookAdjustments = LookAdjustments(),
    val createdAtMs: Long = System.currentTimeMillis()
) {
    fun cubeFile(ctx: Context): File = File(CustomLooks.dir(ctx), cubeFileName)
    fun lutFile(ctx: Context): File = File(CustomLooks.dir(ctx), lutFileName)

    /**
     * Bridge into the existing look pipeline: source "file:<lut png>" is exactly what
     * [LutLibrary.open] / LutTable already load, so preview and saved photo grade
     * identically with no renderer changes.
     */
    fun toLook(ctx: Context): Look = Look(
        id = "pro:$id",
        name = name,
        short = if (name.length <= 10) name else name.take(9).trimEnd() + "…",
        source = "file:" + lutFile(ctx).absolutePath,
        custom = true,
        color = 0xFF5A5A5A.toInt()
    )
}

/**
 * Registry for imported .cube looks with intensity + adjustments.
 *
 * Relationship to the existing code: [LutLibrary.importCube] already imports a .cube but
 * keeps only the baked PNG — the original cube, its size, and any per-look settings are
 * lost. This module is the pro path: validate with the existing
 * [CubeParser.parse] (com.mehedi.fndrcam.editor, throws CubeParser.CubeException),
 * retain the .cube, bake the same 512×512 PNG via [LutLibrary.toLutBitmap], and persist
 * name/intensity/adjustments as JSON in SharedPreferences ("ckmra_pro_looks").
 *
 * All functions do file I/O; call off the main thread.
 */
object CustomLooks {

    class ImportException(msg: String) : Exception(msg)

    /** What validation learned about a .cube, without registering it. */
    data class CubeInfo(
        val size: Int,
        val was1D: Boolean,
        val title: String?,
        val entries: Int
    )

    private const val PREFS = "ckmra_pro_looks"
    private const val KEY = "custom_looks_v1"
    private const val DIR = "pro_looks"

    /** A 160³ cube is ~15 MB of text; anything far beyond that is not a look. */
    private const val MAX_CUBE_BYTES = 64L * 1024 * 1024

    fun dir(ctx: Context): File = File(ctx.filesDir, DIR).also { it.mkdirs() }

    // ---------------------------------------------------------------- validation

    /** Parse-only validation. Throws [ImportException] with a user-readable reason. */
    fun validate(bytes: ByteArray): CubeInfo {
        val cube = try {
            CubeParser.parse(ByteArrayInputStream(bytes))
        } catch (e: CubeParser.CubeException) {
            throw ImportException(e.message ?: "Not a valid .cube LUT")
        } catch (e: OutOfMemoryError) {
            throw ImportException("This LUT is too large for the memory available")
        }
        return CubeInfo(cube.size, cube.was1D, cube.title, cube.entries)
    }

    // ---------------------------------------------------------------- registry

    /** All registered looks, oldest first. Entries whose files vanished are skipped. */
    fun list(ctx: Context): List<CustomLook> =
        readRegistry(ctx).filter { it.cubeFile(ctx).isFile && it.lutFile(ctx).isFile }

    fun get(ctx: Context, id: String): CustomLook? = list(ctx).firstOrNull { it.id == id }

    /**
     * Import a .cube from [uri]: read it once, validate via CubeParser, retain the
     * original, bake the pipeline LUT PNG, and register name/intensity/adjustments.
     * [name] overrides the file/TITLE-derived name. Throws [ImportException] on any
     * problem, leaving no half-registered look behind.
     */
    fun importCube(
        ctx: Context,
        uri: Uri,
        name: String? = null,
        intensity: Float = 1f,
        adjustments: LookAdjustments = LookAdjustments()
    ): CustomLook {
        val displayName = LutLibrary.queryName(ctx, uri)
        if (displayName != null && !displayName.lowercase(Locale.US).endsWith(".cube") &&
            '.' in displayName
        ) {
            throw ImportException("$displayName isn't a .cube file")
        }
        val bytes = readAll(ctx, uri)
        val cube = try {
            CubeParser.parse(ByteArrayInputStream(bytes))
        } catch (e: CubeParser.CubeException) {
            throw ImportException(e.message ?: "Not a valid .cube LUT")
        } catch (e: OutOfMemoryError) {
            throw ImportException("This LUT is too large for the memory available")
        }

        val clean = uniqueName(
            ctx,
            name?.let { cleanName(it) }?.takeIf { it.length >= 2 }
                ?: displayName?.substringBeforeLast('.')?.let { cleanName(it) }
                    ?.takeIf { it.length >= 2 }
                ?: cube.title?.let { cleanName(it) }?.takeIf { it.isNotEmpty() }
                ?: "CUSTOM"
        )

        val stamp = "${System.currentTimeMillis()}${(System.nanoTime() % 1000).toString().padStart(3, '0')}"
        val id = stamp
        val stem = "${stamp}_${clean.replace(' ', '_')}"
        val cubeFile = File(dir(ctx), "$stem.cube")
        val lutFile = File(dir(ctx), "$stem.png")
        try {
            writeAtomically(cubeFile, bytes)
            val bmp = LutLibrary.toLutBitmap(cube)
            try {
                val tmp = File(dir(ctx), lutFile.name + ".tmp")
                FileOutputStream(tmp).use { out ->
                    if (!bmp.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                        throw ImportException("Could not save the LUT")
                    }
                }
                if (!tmp.renameTo(lutFile)) {
                    tmp.delete()
                    throw ImportException("Could not save the LUT")
                }
            } finally {
                bmp.recycle()
            }
        } catch (e: Exception) {
            cubeFile.delete()
            lutFile.delete()
            if (e is ImportException) throw e
            throw ImportException("Could not import this LUT")
        }

        val look = CustomLook(
            id = id,
            name = clean,
            cubeFileName = cubeFile.name,
            lutFileName = lutFile.name,
            cubeSize = cube.size,
            was1D = cube.was1D,
            intensity = intensity.coerceIn(0f, 1f),
            adjustments = adjustments.normalized()
        )
        writeRegistry(ctx, readRegistry(ctx) + look)
        return look
    }

    /** Rename / re-tune a look. Null arguments keep their current values. */
    fun update(
        ctx: Context,
        id: String,
        name: String? = null,
        intensity: Float? = null,
        adjustments: LookAdjustments? = null
    ): CustomLook? {
        val all = readRegistry(ctx).toMutableList()
        val index = all.indexOfFirst { it.id == id }
        if (index < 0) return null
        val old = all[index]
        val updated = old.copy(
            name = name?.let { cleanName(it) }?.takeIf { it.isNotEmpty() }
                ?.let { uniqueName(ctx, it, excludingId = id) } ?: old.name,
            intensity = intensity?.coerceIn(0f, 1f) ?: old.intensity,
            adjustments = adjustments?.normalized() ?: old.adjustments
        )
        all[index] = updated
        writeRegistry(ctx, all)
        return updated
    }

    /** Remove a look, its retained .cube, its baked PNG, and any cached LUT table. */
    fun delete(ctx: Context, id: String): Boolean {
        val all = readRegistry(ctx)
        val look = all.firstOrNull { it.id == id } ?: return false
        LutTable.evict("file:" + look.lutFile(ctx).absolutePath)
        look.cubeFile(ctx).delete()
        look.lutFile(ctx).delete()
        writeRegistry(ctx, all.filterNot { it.id == id })
        return true
    }

    // ---------------------------------------------------------------- adjustments

    /**
     * 4×5 colour matrix (Android ColorMatrix layout, 0..255 space) for the matrix-able
     * adjustments: contrast, saturation, temperature, tint. Highlights/shadows are NOT
     * in here — they are a luminance tone curve for the shader/CPU pass.
     */
    fun adjustmentMatrix(adj: LookAdjustments): FloatArray {
        val a = adj.normalized()
        // Saturation (Rec. 709 luma weights, matching the app's colour pipeline).
        val s = 1f + a.saturation
        val inv = 1f - s
        val rW = 0.2126f; val gW = 0.7152f; val bW = 0.0722f
        var m = floatArrayOf(
            inv * rW + s, inv * gW, inv * bW, 0f, 0f,
            inv * rW, inv * gW + s, inv * bW, 0f, 0f,
            inv * rW, inv * gW, inv * bW + s, 0f, 0f,
            0f, 0f, 0f, 1f, 0f
        )
        // Temperature / tint channel gains.
        val rGain = 1f + 0.15f * a.temperature
        val gGain = 1f - 0.10f * a.tint
        val bGain = 1f - 0.15f * a.temperature
        m = multiply(
            floatArrayOf(
                rGain, 0f, 0f, 0f, 0f,
                0f, gGain, 0f, 0f, 0f,
                0f, 0f, bGain, 0f, 0f,
                0f, 0f, 0f, 1f, 0f
            ), m
        )
        // Contrast around mid-grey.
        val c = 1f + a.contrast
        val t = (1f - c) * 127.5f
        m = multiply(
            floatArrayOf(
                c, 0f, 0f, 0f, t,
                0f, c, 0f, 0f, t,
                0f, 0f, c, 0f, t,
                0f, 0f, 0f, 1f, 0f
            ), m
        )
        return m
    }

    /** outer ∘ inner for 4×5 colour matrices. */
    private fun multiply(outer: FloatArray, inner: FloatArray): FloatArray {
        val out = FloatArray(20)
        for (row in 0..3) {
            for (col in 0..3) {
                var sum = 0f
                for (k in 0..3) sum += outer[row * 5 + k] * inner[k * 5 + col]
                out[row * 5 + col] = sum
            }
            var offset = outer[row * 5 + 4]
            for (k in 0..3) offset += outer[row * 5 + k] * inner[k * 5 + 4]
            out[row * 5 + 4] = offset
        }
        return out
    }

    /**
     * Highlights/shadows tone curve for one channel value in 0..1. Shadows lift/crush the
     * dark end, highlights roll off / push the bright end; both fade out at mid-grey.
     */
    fun toneCurve(value: Float, adj: LookAdjustments): Float {
        val a = adj.normalized()
        val v = value.coerceIn(0f, 1f)
        val shadowWeight = (1f - v) * (1f - v) * v * 4f       // peaks in the shadows
        val highlightWeight = v * v * (1f - v) * 4f           // peaks in the highlights
        return (v + a.shadows * 0.25f * shadowWeight +
            a.highlights * 0.25f * highlightWeight).coerceIn(0f, 1f)
    }

    // ---------------------------------------------------------------- internals

    private fun readAll(ctx: Context, uri: Uri): ByteArray {
        val stream = ctx.contentResolver.openInputStream(uri)
            ?: throw ImportException("Could not open the file")
        return stream.use { input ->
            val buffer = ByteArray(64 * 1024)
            val out = java.io.ByteArrayOutputStream()
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                out.write(buffer, 0, n)
                if (out.size() > MAX_CUBE_BYTES) throw ImportException("This LUT file is too large")
            }
            out.toByteArray()
        }
    }

    private fun writeAtomically(file: File, bytes: ByteArray) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        FileOutputStream(tmp).use { it.write(bytes) }
        if (!tmp.renameTo(file)) {
            tmp.delete()
            throw ImportException("Could not save the LUT")
        }
    }

    private fun cleanName(t: String): String = t.uppercase(Locale.US)
        .replace(Regex("[^A-Z0-9 ]"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()
        .take(24)

    /** Never two pro looks (or a pro look and a built-in/imported look) with one name. */
    private fun uniqueName(ctx: Context, base: String, excludingId: String? = null): String {
        val taken = HashSet<String>()
        LutLibrary.all(ctx).forEach { taken += it.name }
        readRegistry(ctx).forEach { if (it.id != excludingId) taken += it.name }
        if (base !in taken) return base
        var n = 2
        while (true) {
            val candidate = "${base.take(21)} ${n++}"
            if (candidate !in taken) return candidate
        }
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun readRegistry(ctx: Context): List<CustomLook> {
        val raw = prefs(ctx).getString(KEY, null) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { i ->
                val o = array.optJSONObject(i) ?: return@mapNotNull null
                val adj = o.optJSONObject("adj")
                CustomLook(
                    id = o.optString("id"),
                    name = o.optString("name", "CUSTOM"),
                    cubeFileName = o.optString("cube"),
                    lutFileName = o.optString("lut"),
                    cubeSize = o.optInt("size", 0),
                    was1D = o.optBoolean("was1D", false),
                    intensity = o.optDouble("intensity", 1.0).toFloat().coerceIn(0f, 1f),
                    adjustments = LookAdjustments(
                        contrast = adj?.optDouble("contrast", 0.0)?.toFloat() ?: 0f,
                        saturation = adj?.optDouble("saturation", 0.0)?.toFloat() ?: 0f,
                        highlights = adj?.optDouble("highlights", 0.0)?.toFloat() ?: 0f,
                        shadows = adj?.optDouble("shadows", 0.0)?.toFloat() ?: 0f,
                        temperature = adj?.optDouble("temperature", 0.0)?.toFloat() ?: 0f,
                        tint = adj?.optDouble("tint", 0.0)?.toFloat() ?: 0f
                    ).normalized(),
                    createdAtMs = o.optLong("created", 0L)
                ).takeIf { it.id.isNotEmpty() && it.cubeFileName.isNotEmpty() }
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun writeRegistry(ctx: Context, looks: List<CustomLook>) {
        val array = JSONArray()
        for (look in looks) {
            val adj = JSONObject()
                .put("contrast", look.adjustments.contrast.toDouble())
                .put("saturation", look.adjustments.saturation.toDouble())
                .put("highlights", look.adjustments.highlights.toDouble())
                .put("shadows", look.adjustments.shadows.toDouble())
                .put("temperature", look.adjustments.temperature.toDouble())
                .put("tint", look.adjustments.tint.toDouble())
            array.put(
                JSONObject()
                    .put("id", look.id)
                    .put("name", look.name)
                    .put("cube", look.cubeFileName)
                    .put("lut", look.lutFileName)
                    .put("size", look.cubeSize)
                    .put("was1D", look.was1D)
                    .put("intensity", look.intensity.toDouble())
                    .put("adj", adj)
                    .put("created", look.createdAtMs)
            )
        }
        prefs(ctx).edit().putString(KEY, array.toString()).apply()
    }
}
