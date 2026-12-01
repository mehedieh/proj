package com.mehedi.fndrcam.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EditStateTest {

    @Test
    fun clampsAndDropsDefaults() {
        val s = EditState().with(P.EXPOSURE, 9f).with(P.CONTRAST, 0f)
        assertEquals(5f, s[P.EXPOSURE], 0f)
        assertFalse(s.values.containsKey("contrast"))
        assertTrue(EditState().isIdentity)
    }

    @Test
    fun jsonRoundTrip() {
        val s = EditState(lookId = "golden200")
            .with(P.EXPOSURE, 0.25f).with(P.HIGHLIGHTS, -32f).with(P.GS_HUE, 200f)
            .let { it.copy(curves = it.curves.with(0, listOf(0f to 0.05f, 0.5f to 0.55f, 1f to 1f))) }
        val back = EditState.fromJson(s.toJson())
        assertEquals(s, back)
    }

    @Test
    fun unknownKeysAndBadJsonAreSafe() {
        val back = EditState.fromJson("{\"v\":9,\"values\":{\"future\":3,\"exposure\":1.5}}")
        assertEquals(1.5f, back[P.EXPOSURE], 0f)
        assertNull(back.lookId)
    }

    @Test
    fun applyGroupsCopiesOnlyThoseGroups() {
        val a = EditState().with(P.EXPOSURE, 1f).with(P.GRAIN, 30f)
        val b = EditState().with(P.EXPOSURE, -1f).with(P.GRAIN, 0f).copy(lookId = "x")
        val r = a.applyGroups(b, setOf(Group.EFFECTS, Group.LOOK))
        assertEquals(1f, r[P.EXPOSURE], 0f)
        assertEquals(0f, r[P.GRAIN], 0f)
        assertEquals("x", r.lookId)
        assertEquals(1, a.changedIn(Group.LIGHT))
    }

    @Test
    fun jsonEscapes() {
        val text = Json.write(mapOf("a" to "quote\" and \\ and\nnewline", "n" to listOf(1, 2.5f, null, true)))
        val back = Json.parse(text) as Map<*, *>
        assertEquals("quote\" and \\ and\nnewline", back["a"])
        assertEquals(listOf(1.0, 2.5, null, true), back["n"])
    }
}
