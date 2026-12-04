package com.mehedi.fndrcam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExposureBlendTest {

    private fun px(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    private fun ch(c: Int, s: Int) = (c shr s) and 255
    private fun one(mode: BlendMode, vararg frames: Int): Int {
        val out = IntArray(1)
        ExposureBlend.blend(mode, frames.map { intArrayOf(it) }, 1, out)
        return out[0]
    }

    @Test fun linearRoundTripIsExact() {
        for (v in 0..255) assertEquals(v, ExposureBlend.fromLinear(ExposureBlend.toLinear(v)))
    }

    @Test fun additiveAddsLightNotCodeValues() {
        // two mid-greys = twice the light: brighter than 128, far below the naive 255
        val c = one(BlendMode.ADDITIVE, px(128, 128, 128), px(128, 128, 128))
        assertTrue(ch(c, 16) in 170..180)
        // adding black changes nothing
        val p = px(200, 90, 30)
        assertEquals(p, one(BlendMode.ADDITIVE, p, px(0, 0, 0)))
        // never wraps around, clips at white
        assertEquals(px(255, 255, 255), one(BlendMode.ADDITIVE, px(250, 250, 250), px(250, 250, 250), px(250, 250, 250)))
    }

    @Test fun averageKeepsExposure() {
        val p = px(37, 140, 222)
        assertEquals(p, one(BlendMode.AVERAGE, p, p, p))
        val mid = one(BlendMode.AVERAGE, px(0, 0, 0), px(255, 255, 255))
        assertTrue(ch(mid, 0) in 184..188) // half the light, not code 128
    }

    @Test fun brightAndDarkKeepWholePixels() {
        val red = px(255, 0, 0)
        val green = px(0, 200, 0)
        assertEquals(green, one(BlendMode.BRIGHT, red, green)) // brighter by luma, colours not mixed
        assertEquals(red, one(BlendMode.DARK, red, green))
        // ties keep the earlier frame
        val a = px(100, 100, 100)
        val b = px(100, 100, 100) // same luma
        assertEquals(a, one(BlendMode.BRIGHT, a, b))
    }

    @Test fun screenRules() {
        val p = px(90, 160, 20)
        assertEquals(p, one(BlendMode.SCREEN, p, px(0, 0, 0)))
        assertEquals(px(255, 255, 255), one(BlendMode.SCREEN, p, px(255, 255, 255)))
        val ab = one(BlendMode.SCREEN, px(100, 50, 200), px(30, 220, 10))
        val ba = one(BlendMode.SCREEN, px(30, 220, 10), px(100, 50, 200))
        assertEquals(ab, ba)
    }

    @Test fun orderDoesNotMatterForLightModes() {
        val f = listOf(px(10, 200, 90), px(240, 30, 60), px(120, 120, 5))
        for (mode in listOf(BlendMode.ADDITIVE, BlendMode.AVERAGE, BlendMode.SCREEN)) {
            val a = IntArray(1); val b = IntArray(1)
            ExposureBlend.blend(mode, f.map { intArrayOf(it) }, 1, a)
            ExposureBlend.blend(mode, f.reversed().map { intArrayOf(it) }, 1, b)
            for (s in intArrayOf(0, 8, 16)) assertTrue("$mode", kotlin.math.abs(ch(a[0], s) - ch(b[0], s)) <= 1)
        }
    }

    @Test fun outputIsOpaqueAndInPlaceWorks() {
        val base = IntArray(500) { (it * 2654435761L).toInt() and 0xFFFFFF } // alpha 0 inputs
        val other = IntArray(500) { (it * 40503) and 0xFFFFFF }
        for (mode in BlendMode.values()) {
            val a = base.copyOf()
            ExposureBlend.blend(mode, listOf(a, other), a.size, a) // out == first frame
            for (c in a) assertEquals(0xFF, c ushr 24)
        }
    }

    @Test fun singleFrameIsUnchanged() {
        val p = intArrayOf(px(1, 2, 3), px(250, 128, 0))
        val out = IntArray(2)
        for (mode in BlendMode.values()) {
            ExposureBlend.blend(mode, listOf(p), 2, out)
            assertEquals(p.toList(), out.toList())
        }
    }

    // ---------- silhouette, B&W base, strength ----------
    private fun me(p: MeParams, vararg frames: Int): Int {
        val out = IntArray(1)
        ExposureBlend.blend(p, frames.map { intArrayOf(it) }, 1, out)
        return out[0]
    }

    @Test fun silhouetteFillsDarkShapesOnly() {
        val p = MeParams(BlendMode.MASK, threshold = 0.35f, softness = 0.12f)
        val fill = px(30, 200, 60)
        assertEquals(fill, me(p, px(15, 15, 15), fill))                   // dark shape: all fill
        assertEquals(px(240, 230, 220), me(p, px(240, 230, 220), fill))   // bright background: untouched
        val edge = me(p, px(89, 89, 89), fill)                             // right at the threshold: half way
        assertTrue(ch(edge, 8) in 130..160)
    }

    @Test fun invertFillsTheBrightAreas() {
        val p = MeParams(BlendMode.MASK, threshold = 0.5f, softness = 0.1f, invert = true)
        val fill = px(20, 40, 200)
        assertEquals(fill, me(p, px(250, 250, 250), fill))
        assertEquals(px(10, 10, 10), me(p, px(10, 10, 10), fill))
    }

    @Test fun hardEdgeIsACleanCut() {
        val p = MeParams(BlendMode.MASK, threshold = 0.5f, softness = 0f)
        val fill = px(255, 0, 0)
        assertEquals(fill, me(p, px(120, 120, 120), fill))
        assertEquals(px(135, 135, 135), me(p, px(135, 135, 135), fill))
    }

    @Test fun blackAndWhiteBaseKeepsTheFillInColour() {
        val p = MeParams(BlendMode.MASK, monoBase = true)
        val bg = me(p, px(250, 200, 120), px(0, 255, 0))
        assertEquals(ch(bg, 16), ch(bg, 8)); assertEquals(ch(bg, 8), ch(bg, 0))   // background grey
        assertEquals(px(0, 255, 0), me(p, px(10, 5, 0), px(0, 255, 0)))          // shape in colour
        val single = me(MeParams(BlendMode.BRIGHT, monoBase = true), px(200, 40, 40))
        assertEquals(ch(single, 16), ch(single, 0))                                // one frame: grey preview
    }

    @Test fun strengthMixesTowardsTheBase() {
        val base = px(100, 100, 100)
        val other = px(250, 250, 250)
        assertEquals(base, me(MeParams(BlendMode.BRIGHT, opacity = 0f), base, other))
        assertEquals(other, me(MeParams(BlendMode.BRIGHT, opacity = 1f), base, other))
        val half = me(MeParams(BlendMode.BRIGHT, opacity = 0.5f), base, other)
        assertTrue(ch(half, 0) in 172..178)
        val maskHalf = me(MeParams(BlendMode.MASK, opacity = 0.5f), px(0, 0, 0), px(200, 200, 200))
        assertTrue(ch(maskHalf, 0) in 97..103)
    }

    @Test fun defaultParamsMatchThePlainModes() {
        val f = listOf(px(10, 200, 90), px(240, 30, 60), px(120, 120, 5))
        for (mode in listOf(BlendMode.ADDITIVE, BlendMode.AVERAGE, BlendMode.BRIGHT, BlendMode.DARK, BlendMode.SCREEN)) {
            val a = IntArray(1); val b = IntArray(1)
            ExposureBlend.blend(mode, f.map { intArrayOf(it) }, 1, a)
            ExposureBlend.blend(MeParams(mode), f.map { intArrayOf(it) }, 1, b)
            assertEquals(a[0], b[0])
        }
    }

    @Test fun placementIdentity() {
        assertTrue(FillTransform().identity)
        assertTrue(!FillTransform(scale = 1.2f).identity)
        assertTrue(!FillTransform(mirror = true).identity)
        assertTrue(!FillTransform(dx = 0.1f).identity)
    }
}
