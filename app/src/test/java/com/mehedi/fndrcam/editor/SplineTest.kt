package com.mehedi.fndrcam.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SplineTest {

    @Test
    fun straightLineIsIdentity() {
        val s = Spline.sample(Curves.LINE)
        for (i in s.indices) assertEquals(i / 255f, s[i], 1e-5f)
    }

    @Test
    fun monotoneAndBounded() {
        val pts = listOf(0f to 0f, 0.25f to 0.1f, 0.3f to 0.6f, 0.7f to 0.62f, 1f to 1f)
        val s = Spline.sample(pts)
        for (i in 1 until s.size) assertTrue("not monotone at $i", s[i] >= s[i - 1] - 1e-6f)
        assertTrue(s.all { it in 0f..1f })
        assertEquals(0.1f, s[(0.25f * 255).toInt()], 0.02f)
    }

    @Test
    fun bakeAppliesMasterThenChannel() {
        val c = Curves(master = listOf(0f to 0f, 1f to 0.5f))
        val b = Spline.bake(c)
        val top = b[255 * 4].toInt() and 255
        assertTrue("was $top", top in 127..128) // 0.5 in 8 bits
    }
}
