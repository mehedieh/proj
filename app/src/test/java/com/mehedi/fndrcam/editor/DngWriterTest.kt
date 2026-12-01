package com.mehedi.fndrcam.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Reads the written DNG back with a minimal TIFF parser and checks the structure and pixel values. */
class DngWriterTest {

    private class Tiff(val b: ByteBuffer) {
        fun u16(o: Int) = b.getShort(o).toInt() and 0xFFFF
        fun u32(o: Int) = b.getInt(o).toLong() and 0xFFFFFFFFL
        /** tag → (type, count, value-or-offset position) */
        fun ifd(off: Int): Map<Int, Triple<Int, Int, Int>> {
            val n = u16(off)
            val m = HashMap<Int, Triple<Int, Int, Int>>()
            for (i in 0 until n) {
                val e = off + 2 + i * 12
                val type = u16(e + 2); val count = b.getInt(e + 4)
                val size = count * when (type) { 1, 2 -> 1; 3 -> 2; 4 -> 4; else -> 8 }
                m[u16(e)] = Triple(type, count, if (size <= 4) e + 8 else u32(e + 8).toInt())
            }
            return m
        }
        fun longs(t: Triple<Int, Int, Int>) = LongArray(t.second) { if (t.first == 3) u16(t.third + it * 2).toLong() else u32(t.third + it * 4) }
    }

    @Test fun writesReadableLinearDng() {
        val w = 40; val h = 70
        val px = IntArray(w * h) { i -> if (i == 5 * w + 7) 0xFF80FF00.toInt() else 0xFF000000.toInt() or (i % 256) }
        val thumb = IntArray(8 * 14) { 0xFF808080.toInt() }
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2, 3, 0xFF.toByte(), 0xD9.toByte())
        val out = java.io.ByteArrayOutputStream()
        DngWriter.write(out, px, w, h, thumb, 8, 14, jpeg, 20, 35, DngWriter.Meta(dateTime = "2026:12:01 21:00:00"))
        val bytes = out.toByteArray()
        val t = Tiff(ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN))
        assertEquals(0x4949, t.u16(0)); assertEquals(42, t.u16(2))
        val ifd0 = t.ifd(t.u32(4).toInt())
        assertTrue(50706 in ifd0); assertTrue(50721 in ifd0); assertEquals(21, t.u16(ifd0[50778]!!.third))
        assertEquals(1L, t.longs(ifd0[254]!!)[0])
        // tags must be in ascending order (TIFF rule)
        val n0 = t.u16(t.u32(4).toInt()); var last = -1
        for (i in 0 until n0) { val tag = t.u16(t.u32(4).toInt() + 2 + i * 12); assertTrue(tag > last); last = tag }
        val subs = t.longs(ifd0[330]!!)
        assertEquals(2, subs.size)
        val raw = t.ifd(subs[0].toInt())
        assertEquals(w.toLong(), t.longs(raw[256]!!)[0]); assertEquals(h.toLong(), t.longs(raw[257]!!)[0])
        assertEquals(34892, t.u16(raw[262]!!.third))
        assertEquals(listOf(16L, 16L, 16L), t.longs(raw[258]!!).toList())
        val offs = t.longs(raw[273]!!); val counts = t.longs(raw[279]!!)
        assertEquals(2, offs.size)   // 70 rows / 64 per strip
        assertEquals(bytes.size.toLong(), offs.last() + counts.last())
        // pixel (7, 5) = (128, 255, 0) → linear 16-bit
        val p = offs[0].toInt() + (5 * w + 7) * 6
        assertEquals(DngWriter.LINEAR16[128], t.u16(p)); assertEquals(65535, t.u16(p + 2)); assertEquals(0, t.u16(p + 4))
        near(14146, DngWriter.LINEAR16[128], 30)  // sRGB mid grey ≈ 21.6 % linear
        val pv = t.ifd(subs[1].toInt())
        assertEquals(7, t.u16(pv[259]!!.third))
        val po = t.longs(pv[273]!!)[0].toInt()
        assertEquals(0xFF, bytes[po].toInt() and 255); assertEquals(0xD8, bytes[po + 1].toInt() and 255)
    }

    private fun near(e: Int, a: Int, tol: Int) = assertTrue("expected $e±$tol got $a", kotlin.math.abs(e - a) <= tol)
}
