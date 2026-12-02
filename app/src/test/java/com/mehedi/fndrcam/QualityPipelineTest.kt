package com.mehedi.fndrcam

import com.mehedi.fndrcam.editor.CubeParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO

/**
 * Capture-quality guarantees that don't need a phone: crop geometry never scales, default
 * resolution choice, the bundled LUT tables vs their source .cube files, identity behaviour.
 * Run from the project's app/ directory (the paths below are relative to it).
 */
class QualityPipelineTest {

    private val assets = File("src/main/assets")
    private val sources = File("../tools/lut-src")

    // ---------- geometry: output pixels = camera pixels ----------

    @Test fun nativeAspectIsNeverCropped() {
        for ((w, h) in listOf(4000 to 3000, 3000 to 4000, 8160 to 6120, 4080 to 3072, 16320 to 12240)) {
            val r = QualityPolicy.cropRect(w, h, 4, 3)
            assertEquals(0, r[0]); assertEquals(0, r[1])
            assertEquals(w, r[2]); assertEquals(h, r[3])
            assertTrue(QualityPolicy.isFullFrame(w, h, 4, 3))
        }
    }

    @Test fun onePixelRoundingDoesNotCrop() {
        // 4080x3072 is 1.328, not exactly 4:3: the 1-pixel sliver must be kept, not cut
        val r = QualityPolicy.cropRect(4080, 3061, 4, 3)
        assertEquals(4080, r[2]); assertEquals(3061, r[3])
    }

    @Test fun otherAspectsCropWithoutScaling() {
        val r = QualityPolicy.cropRect(4000, 3000, 16, 9)
        assertEquals(4000, r[2]); assertEquals(2250, r[3]); assertEquals(375, r[1])
        val sq = QualityPolicy.cropRect(3000, 4000, 1, 1)
        assertEquals(3000, sq[2]); assertEquals(3000, sq[3]); assertEquals(500, sq[1])
        assertTrue(!QualityPolicy.isFullFrame(4000, 3000, 16, 9))
    }

    // ---------- default resolution ----------

    @Test fun defaultIsLargestNormalSizeThatFits() {
        val areas = listOf(50_000_000L, 12_500_000L, 8_000_000L, 200_000_000L)
        val max = listOf(false, false, false, true)
        assertEquals(0, QualityPolicy.defaultResIndex(areas, max, 512L shl 20))  // 50 MP fits in 512 MB
        assertEquals(1, QualityPolicy.defaultResIndex(areas, max, 256L shl 20))  // 50 MP doesn't in 256 MB
        assertEquals(2, QualityPolicy.defaultResIndex(areas, max, 1L shl 20))   // nothing fits: smallest
    }

    @Test fun fullSensorModeIsNeverTheDefault() {
        val i = QualityPolicy.defaultResIndex(listOf(200_000_000L, 12_500_000L), listOf(true, false), 8L shl 30)
        assertEquals(1, i)
    }

    // ---------- LUT maths ----------

    private fun identityCore(): LutCore {
        val px = IntArray(512 * 512)
        for (b in 0 until 64) for (g in 0 until 64) for (r in 0 until 64) {
            fun q(v: Int) = (v * 255f / 63f + 0.5f).toInt()
            px[((b / 8) * 64 + g) * 512 + (b % 8) * 64 + r] = (0xFF shl 24) or (q(r) shl 16) or (q(g) shl 8) or q(b)
        }
        return LutCore.fromTiles(px, 512)
    }

    @Test fun identityLutLeavesPixelsAlone() {
        val core = identityCore()
        val px = IntArray(256 * 256) { i -> (0xFF shl 24) or ((i and 255) shl 16) or (((i shr 8) and 255) shl 8) or ((i * 7) and 255) }
        val orig = px.copyOf()
        core.applyRange(px, 0, px.size, 256)
        var worst = 0
        for (i in px.indices) for (sh in intArrayOf(0, 8, 16)) {
            worst = maxOf(worst, kotlin.math.abs(((px[i] shr sh) and 255) - ((orig[i] shr sh) and 255)))
        }
        assertTrue("identity LUT moved a value by $worst", worst <= 1)
        for (i in px.indices) assertEquals(orig[i] ushr 24, px[i] ushr 24)  // alpha untouched
    }

    @Test fun zeroStrengthIsANoOp() {
        val core = identityCore()
        val px = IntArray(1000) { it * 16777 or (0xFF shl 24) }
        val orig = px.copyOf()
        core.applyRange(px, 0, px.size, 0)
        for (i in px.indices) assertEquals(orig[i], px[i])
    }

    @Test fun parserAcceptsSize144() {
        val text = CubeParser.write("big", 144) { r, g, b, out -> out[0] = r; out[1] = g; out[2] = b }
        val cube = CubeParser.parse(text.byteInputStream())
        assertEquals(144, cube.size)
        val o = FloatArray(3)
        cube.sample(0.3f, 0.6f, 0.9f, o)
        assertEquals(0.3f, o[0], 1e-4f); assertEquals(0.9f, o[2], 1e-4f)
    }

    /** Every bundled film LUT, through the app's own lookup, against its source .cube. */
    @Test fun bundledLutsMatchTheirSourceCubes() {
        val pairs = mapOf(
            "cool_teal_25" to "lut25_lut.png", "ml_portra160" to "ml_portra160_lut.png",
            "og_green_fade" to "og_green_fade_lut.png", "ml_portra800" to "ml_portra800_lut.png",
            "ml_400h_blue" to "ml_400h_blue_lut.png", "ml_fuji160ns" to "ml_fuji160ns_lut.png",
            "ml_panf" to "ml_panf_lut.png", "ml_400h_neutral" to "ml_400h_neutral_lut.png",
            "tmax_p3200" to "tmax_p3200_lut.png", "ml_hp5" to "ml_hp5_lut.png",
            "asteroid_city" to "asteroid_city_lut.png", "ml_portra400" to "ml_portra400_lut.png",
            "cinestill_800t" to "cinestill_800t_lut.png", "ml_delta3200" to "ml_delta3200_lut.png",
            "natura1600" to "natura1600_lut.png"
        )
        val rnd = java.util.Random(11)
        for ((src, png) in pairs) {
            val img = ImageIO.read(File(assets, png))
            assertEquals(512, img.width); assertEquals(512, img.height)
            val tiles = img.getRGB(0, 0, 512, 512, null, 0, 512)
            val core = LutCore.fromTiles(tiles, 512)
            val cube = File(sources, "$src.cube").inputStream().use { CubeParser.parse(it) }
            val n = 60_000
            val px = IntArray(n) { (0xFF shl 24) or rnd.nextInt(1 shl 24) }
            val input = px.copyOf()
            core.applyRange(px, 0, n, 256)
            val o = FloatArray(3)
            var sum = 0.0
            val errs = DoubleArray(n * 3)
            for (i in 0 until n) {
                val c = input[i]
                cube.sample(((c shr 16) and 255) / 255f, ((c shr 8) and 255) / 255f, (c and 255) / 255f, o)
                for (ch in 0..2) {
                    val ref = o[ch].coerceIn(0f, 1f) * 255.0
                    val got = (px[i] shr (16 - 8 * ch)) and 255
                    val e = kotlin.math.abs(got - ref)
                    errs[i * 3 + ch] = e; sum += e
                }
            }
            errs.sort()
            val mean = sum / errs.size
            val p999 = errs[(errs.size * 0.999).toInt()]
            println("  %-16s mean %.3f  p99.9 %.2f  max %.2f".format(src, mean, p999, errs.last()))
            assertTrue("$src mean error $mean", mean < 1.0)
            assertTrue("$src p99.9 error $p999", p999 < 12.0)
        }
    }

    @Test fun everyLookAssetExists() {
        val src = File("src/main/java/com/mehedi/fndrcam/LutLibrary.kt").readText()
        val names = Regex("\"asset:([a-z0-9_]+\\.png)\"|pure\\([^)]*\"([a-z0-9_]+_lut\\.png)\"").findAll(src)
            .map { it.groupValues[1].ifEmpty { it.groupValues[2] } }.toList()
        assertTrue(names.size >= 38)
        for (n in names) assertTrue("missing asset $n", File(assets, n).isFile)
    }
}
