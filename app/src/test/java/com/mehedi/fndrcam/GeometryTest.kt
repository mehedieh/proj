package com.mehedi.fndrcam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class GeometryTest {

    @Test
    fun fourQuarterTurnsAreIdentity() {
        var g = Geometry()
        repeat(4) { g = g.rotateCw() }
        assertTrue(g.isIdentity)
        var h = Geometry(mirrored = true)
        repeat(4) { h = h.rotateCcw() }
        assertEquals(Geometry(mirrored = true), h)
    }

    @Test
    fun flipsAreTheirOwnInverseInScreenSpace() {
        val g = Geometry().rotateCw()               // sideways
        assertEquals(g, g.flipHorizontal().flipHorizontal())
        assertEquals(g, g.flipVertical().flipVertical())
        // flip H then flip V on screen = 180 degree turn
        assertEquals(Geometry(2), Geometry().flipHorizontal().flipVertical())
    }

    @Test
    fun outputSizeSwapsOnQuarterTurns() {
        assertEquals(3000 to 4000, Geometry().outputSize(3000, 4000))
        assertEquals(4000 to 3000, Geometry().rotateCw().outputSize(3000, 4000))
        assertEquals(3000 to 4000, Geometry().rotateCw().rotateCw().outputSize(3000, 4000))
    }

    @Test
    fun straightenInsetNeverLeavesEmptyCorners() {
        for ((w, h) in listOf(4000 to 3000, 3000 to 4000, 3000 to 3000, 6000 to 2000)) {
            for (deg in listOf(-45f, -20f, -5f, -1f, 1f, 7.5f, 30f, 45f)) {
                val g = Geometry().withStraighten(deg)
                val (ow, oh) = g.outputSize(w, h)
                assertTrue(ow in 1..w && oh in 1..h)
                // every output corner must map back inside the source image
                for ((x, y) in listOf(0.0 to 0.0, ow.toDouble() to 0.0, 0.0 to oh.toDouble(), ow.toDouble() to oh.toDouble())) {
                    val (sx, sy) = g.inversePoint(w, h, x, y)
                    assertTrue("deg=$deg corner=($x,$y) -> ($sx,$sy) in ${w}x$h",
                        sx >= -1.0 && sx <= w + 1.0 && sy >= -1.0 && sy <= h + 1.0)
                }
                // aspect ratio is preserved (within rounding)
                assertEquals(w.toDouble() / h, ow.toDouble() / oh, 0.01)
            }
        }
    }

    @Test
    fun straightenZeroIsExactSize() {
        assertEquals(4000 to 3000, Geometry().withStraighten(0f).outputSize(4000, 3000))
    }

    @Test
    fun quarterTurnMappingIsExact() {
        val g = Geometry().rotateCw()
        // top-left corner of a 4000x3000 source goes to the top-right of the 3000x4000 output
        val (x, y) = g.mapPoint(4000, 3000, 0.0, 0.0)
        assertEquals(3000.0, x, 1e-9)
        assertEquals(0.0, y, 1e-9)
        val (bx, by) = g.inversePoint(4000, 3000, x, y)
        assertEquals(0.0, bx, 1e-9)
        assertEquals(0.0, by, 1e-9)
    }

    @Test
    fun mapInverseRoundTrips() {
        val g = Geometry().rotateCw().flipHorizontal().withStraighten(12.5f)
        for ((x, y) in listOf(0.0 to 0.0, 1234.0 to 2345.0, 3999.0 to 2999.0)) {
            val (ox, oy) = g.mapPoint(4000, 3000, x, y)
            val (bx, by) = g.inversePoint(4000, 3000, ox, oy)
            assertTrue(abs(bx - x) < 1e-6 && abs(by - y) < 1e-6)
        }
    }

    @Test
    fun cropRectFollowsRotationAndFlips() {
        val r = Geometry.rectAfterRotateCw(0.1f, 0.2f, 0.6f, 0.9f)
        assertEquals(0.1f, r[0], 1e-6f); assertEquals(0.1f, r[1], 1e-6f)
        assertEquals(0.8f, r[2], 1e-6f); assertEquals(0.6f, r[3], 1e-6f)
        val f = Geometry.rectAfterFlipH(0.1f, 0.2f, 0.6f, 0.9f)
        assertEquals(0.4f, f[0], 1e-6f); assertEquals(0.9f, f[2], 1e-6f)
        val v = Geometry.rectAfterFlipV(0.1f, 0.2f, 0.6f, 0.9f)
        assertEquals(0.1f, v[1], 1e-6f); assertEquals(0.8f, v[3], 1e-6f)
    }
}
