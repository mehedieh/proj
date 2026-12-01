package com.mehedi.fndrcam.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

class CubeParserTest {

    private fun asset(name: String): File {
        // Gradle runs unit tests from the module directory
        val candidates = listOf(File("src/main/assets/$name"), File("app/src/main/assets/$name"))
        return candidates.firstOrNull { it.exists() } ?: error("asset $name not found")
    }

    @Test
    fun emberProcessionIs33Cubed() {
        val cube = asset("luts/ember_procession.cube").inputStream().use { CubeParser.parse(it) }
        assertEquals(33, cube.size)
        assertEquals(35_937, cube.entries)
        assertEquals(35_937 * 3, cube.data.size)
        assertTrue(cube.title!!.startsWith("Ember Procession"))
        val o = FloatArray(3)
        cube.sample(0.5f, 0.5f, 0.5f, o)
        for (v in o) assertTrue(v in 0f..1f)
    }

    @Test
    fun parses1dAndExpandsTo3d() {
        val src = buildString {
            append("TITLE \"Gamma\"\nLUT_1D_SIZE 3\n0 0 0\n0.25 0.25 0.25\n1 1 1\n")
        }
        val cube = CubeParser.parse(src.byteInputStream())
        assertTrue(cube.was1D)
        assertEquals(33, cube.size)
        val o = FloatArray(3)
        cube.sample(0.5f, 0.5f, 0.5f, o)
        assertEquals(0.25f, o[0], 0.01f)
    }

    @Test
    fun honoursDomain() {
        val sb = StringBuilder("LUT_3D_SIZE 2\nDOMAIN_MIN 0 0 0\nDOMAIN_MAX 2 2 2\n")
        for (b in 0..1) for (g in 0..1) for (r in 0..1) sb.append("$r $g $b\n")
        val cube = CubeParser.parse(sb.toString().byteInputStream())
        val o = FloatArray(3)
        cube.sample(1f, 1f, 1f, o) // middle of the 0..2 domain
        assertEquals(0.5f, o[0], 1e-4f)
    }

    @Test
    fun rejectsIncomplete() {
        try {
            CubeParser.parse("LUT_3D_SIZE 2\n0 0 0\n".byteInputStream())
            fail("expected an error")
        } catch (e: CubeParser.CubeException) {
            assertTrue(e.message!!.contains("incomplete"))
        }
    }

    @Test
    fun writeThenReadIsIdentity() {
        val text = CubeParser.write("Id", 5) { r, g, b, o -> o[0] = r; o[1] = g; o[2] = b }
        val cube = CubeParser.parse(text.byteInputStream())
        assertEquals(5, cube.size)
        val o = FloatArray(3)
        cube.sample(0.3f, 0.6f, 0.9f, o)
        assertEquals(0.3f, o[0], 1e-4f); assertEquals(0.6f, o[1], 1e-4f); assertEquals(0.9f, o[2], 1e-4f)
    }
}
