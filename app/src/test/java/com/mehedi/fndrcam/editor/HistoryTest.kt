package com.mehedi.fndrcam.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryTest {

    @Test
    fun undoRedoAndTruncate() {
        val h = History()
        val a = EditState().with(P.EXPOSURE, 1f)
        val b = a.with(P.CONTRAST, 20f)
        h.commit("Exposure", a)
        h.commit("Contrast", b)
        assertEquals(3, h.all.size)
        assertEquals(a, h.undo())
        assertEquals(b, h.redo())
        h.undo()
        h.commit("Grain", a.with(P.GRAIN, 10f))
        assertEquals(3, h.all.size) // the redo branch was dropped
        assertFalse(h.canRedo)
    }

    @Test
    fun sliderDragsMerge() {
        val h = History()
        h.commit("Exposure", EditState().with(P.EXPOSURE, 0.1f), merge = true)
        h.commit("Exposure", EditState().with(P.EXPOSURE, 0.2f), merge = true)
        assertEquals(2, h.all.size)
        assertEquals(0.2f, h.current[P.EXPOSURE], 0f)
    }

    @Test
    fun jumpAnywhere() {
        val h = History()
        repeat(5) { h.commit("Step $it", EditState().with(P.GRAIN, it + 1f)) }
        assertEquals(EditState(), h.jumpTo(0))
        assertTrue(h.canRedo)
        assertEquals(3f, h.jumpTo(3)[P.GRAIN], 0f)
    }
}
