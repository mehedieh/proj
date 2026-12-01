package com.mehedi.fndrcam.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PresetAndImagingTest {

    @Test
    fun emberPresetValues() {
        val p = Preset.ember()
        assertEquals(LookIds.EMBER, p.state.lookId)
        assertEquals(100f, p.state[P.LOOK_AMOUNT], 0f)
        assertEquals(15f, p.state[P.GRAIN], 0f)
        assertEquals(20f, p.state[P.GRAIN_SIZE], 0f)
        assertEquals(50f, p.state[P.GRAIN_ROUGH], 0f)
        assertEquals(25f, p.state[P.SHARP_AMOUNT], 0f)
        assertEquals(1.0f, p.state[P.SHARP_RADIUS], 0f)
        assertEquals(25f, p.state[P.SHARP_DETAIL], 0f)
        assertTrue(p.favorite && p.builtIn)
    }

    @Test
    fun presetListRoundTripSkipsBuiltIns() {
        val custom = Preset("p1", "Mine", EditState().with(P.CLARITY, 20f), setOf(Group.EFFECTS))
        val back = Preset.listFromJson(Preset.listToJson(listOf(Preset.ember(), custom)))
        assertEquals(listOf(custom), back)
    }

    @Test
    fun histogramCountsEveryPixel() {
        val n = 1000
        val rgba = ByteArray(n * 4) { (it * 7).toByte() }
        val h = Imaging.histogram(rgba, n)
        for (ch in 0..3) assertEquals(n, h[ch].sum())
    }

    @Test
    fun grayImageNeedsNoWhiteBalance() {
        val px = IntArray(10_000) { (0xFF shl 24) or (128 shl 16) or (128 shl 8) or 128 }
        val (t, tint) = Imaging.autoWhiteBalance(px)
        assertEquals(0f, t, 0.5f); assertEquals(0f, tint, 0.5f)
    }

    @Test
    fun guidesHaveExpectedSizes() {
        val w = 64; val h = 48
        val g = Imaging.guides(IntArray(w * h) { -1 }, w, h)
        assertEquals(w * h, g.small.size)
        assertEquals(16 * 12, g.large.size)
    }
}
