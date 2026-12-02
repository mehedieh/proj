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
}
