package com.mehedi.fndrcam.editor.local

import com.mehedi.fndrcam.editor.EditState
import com.mehedi.fndrcam.editor.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

class LocalToolsTest {

    private fun texture(w: Int, h: Int, seed: Int = 3): IntArray {
        val r = Random(seed)
        // smooth-ish random texture: blocks of noise plus gradients
        val base = IntArray((w / 4 + 1) * (h / 4 + 1)) { r.nextInt(256) }
        return IntArray(w * h) { i ->
            val x = i % w; val y = i / w
            val v = (base[(y / 4) * (w / 4 + 1) + x / 4] * 0.7 + (x * 255.0 / w) * 0.3).toInt().coerceIn(0, 255)
            val g = (v + y * 40 / h).coerceIn(0, 255)
            (0xFF shl 24) or (v shl 16) or (g shl 8) or (255 - v)
        }
    }

    @Test fun localOpsRoundTrip() {
        val ops = LocalOps(
            masks = listOf(Mask(1, MaskType.RADIAL, cx = 0.3f, exposure = 1.5f, invert = true),
                Mask(2, MaskType.BRUSH, strokes = listOf(Stroke(0.1f, false, listOf(0.1f, 0.2f, 0.3f, 0.4f))), saturation = -40f)),
            spots = listOf(Spot(0.2f, 0.3f, 0.02f, 0.25f, 0.35f)),
            censors = listOf(Censor(0.1f, 0.1f, 0.2f, 0.1f, CensorStyle.BLUR, 0.7f)),
            blur = LensBlur(2, angle = 30f, amount = 0.8f),
            frame = Frame(FrameStyle.POLAROID, 0.04f, 2)
        )
        val back = LocalOps.fromMap(Json.parse(Json.write(ops.toMap())) as Map<*, *>)
        assertEquals(ops, back)
        val st = EditState(local = ops)
        assertEquals(st, EditState.fromJson(st.toJson()))
        assertTrue(!st.isIdentity)
    }

    @Test fun frameLayout() {
        val f = Frames.layout(1000, 500, Frame(FrameStyle.WHITE, 0.05f, 0))
        assertEquals(1050, f.outW); assertEquals(550, f.outH); assertEquals(25, f.x); assertEquals(25, f.y)
        val sq = Frames.layout(1000, 500, Frame(FrameStyle.WHITE, 0.05f, 1))
        assertEquals(sq.outW, sq.outH)
        val none = Frames.layout(800, 600, Frame())
        assertEquals(800, none.outW); assertEquals(0, none.x)
        val pol = Frames.layout(1000, 1000, Frame(FrameStyle.POLAROID, 0.05f, 0))
        assertTrue(pol.outH - pol.y - pol.h > pol.y * 2) // thick bottom
    }

    @Test fun radialMaskAndEncoding() {
        val m = Mask(1, MaskType.RADIAL, cx = 0.5f, cy = 0.5f, rx = 0.25f, ry = 0.25f, feather = 0.3f, exposure = 2f)
        val w = 64; val h = 64
        val wt = MaskRaster.weight(m, w, h, null)
        assertTrue(wt[32 * w + 32] > 0.99f)
        assertEquals(0f, wt[2 * w + 2], 1e-4f)
        val map = MaskRaster.encode(listOf(m), w, h, null)!!
        val r = (map[32 * w + 32] shr 16) and 255
        assertEquals(192f, r.toFloat(), 1.5f)
        assertEquals(128, (map[0] ushr 24) and 255)
        assertEquals(null, MaskRaster.encode(listOf(m.copy(exposure = 0f)), w, h, null))
        val inv = MaskRaster.weight(m.copy(invert = true), w, h, null)
        assertTrue(inv[32 * w + 32] < 0.01f)
    }

    @Test fun brushAndLumaMasks() {
        val w = 50; val h = 50
        val br = Mask(1, MaskType.BRUSH, strokes = listOf(Stroke(0.2f, false, listOf(0.2f, 0.5f, 0.8f, 0.5f))))
        val wt = MaskRaster.weight(br, w, h, null)
        assertTrue(wt[25 * w + 25] > 0.9f); assertTrue(wt[5 * w + 25] < 0.01f)
        val erased = MaskRaster.weight(br.copy(strokes = br.strokes + Stroke(0.2f, true, listOf(0.5f, 0.5f))), w, h, null)
        assertTrue(erased[25 * w + 25] < 0.05f)
        val px = IntArray(w * h) { if (it % w < 25) 0xFF101010.toInt() else 0xFFF0F0F0.toInt() }
        val lm = MaskRaster.weight(Mask(2, MaskType.LUMA, lo = 0.6f, hi = 1f, soft = 0.05f), w, h, px)
        assertTrue(lm[10] < 0.01f); assertTrue(lm[40] > 0.99f)
    }

    @Test fun censorStyles() {
        val w = 40; val h = 40
        val px = texture(w, h)
        PixelOps.censor(px, w, h, Censor(0.25f, 0.25f, 0.5f, 0.5f, CensorStyle.BLACK))
        assertEquals(0xFF000000.toInt(), px[20 * w + 20]); assertTrue(px[0] != 0xFF000000.toInt())
        val bw = 200
        val p2 = texture(bw, bw)
        PixelOps.censor(p2, bw, bw, Censor(0f, 0f, 1f, 1f, CensorStyle.PIXELATE, 1f))
        val distinct = p2.toSet().size
        // block = 8.5 % of 200 = 17 px → at most 12 × 12 blocks
        assertTrue("pixelated to few blocks: $distinct", distinct <= 144)
    }

    @Test fun healRemovesSpot() {
        val w = 80; val h = 80
        val px = IntArray(w * h) { 0xFF808080.toInt() }
        for (y in 36..44) for (x in 36..44) px[y * w + x] = 0xFF000000.toInt()
        val (sx, sy) = PixelOps.autoSource(px, w, h, 0.5f, 0.5f, 0.08f)
        assertTrue(abs(sx - 0.5f) + abs(sy - 0.5f) > 0.1f)
        PixelOps.heal(px, w, h, Spot(0.5f, 0.5f, 0.08f, sx, sy))
        near(0x80, (px[40 * w + 40] shr 16) and 255, 3)
    }

    private fun near(e: Int, a: Int, tol: Int) = assertTrue("expected $e got $a", abs(e - a) <= tol)

    @Test fun lensBlurKeepsFocus() {
        val w = 100; val h = 100
        val px = texture(w, h); val orig = px.copyOf()
        PixelOps.lensBlur(px, w, h, LensBlur(1, 0.5f, 0.5f, 0.2f, 0f, 1f, 0.2f))
        assertEquals(orig[50 * w + 50], px[50 * w + 50])
        assertTrue(orig[2 * w + 2] != px[2 * w + 2] || orig[3 * w + 3] != px[3 * w + 3])
    }

    @Test fun lensBlurDownscaledPath() {
        val w = 400; val h = 300
        val px = texture(w, h); val orig = px.copyOf()
        PixelOps.lensBlur(px, w, h, LensBlur(2, 0.5f, 0.5f, 0.1f, 0f, 1f, 0.1f))   // sigma 6.6 px → computed at 1/1 .. 1/2 size
        assertEquals(orig[150 * w + 200], px[150 * w + 200])
        var changed = 0
        for (x in 0 until w) if (orig[5 * w + x] != px[5 * w + x]) changed++
        assertTrue("edge rows blurred: $changed", changed > w / 2)
        val big = texture(1200, 900); val o2 = big.copyOf()
        PixelOps.lensBlur(big, 1200, 900, LensBlur(1, 0.5f, 0.5f, 0.15f, 0f, 1f, 0.3f))  // sigma ≈ 20 → factor 4
        assertEquals(o2[450 * 1200 + 600], big[450 * 1200 + 600])
        assertTrue(o2[10 * 1200 + 10] != big[10 * 1200 + 10] || o2[20 * 1200 + 30] != big[20 * 1200 + 30])
    }

    @Test fun alignFindsShift() {
        val w = 200; val h = 150
        val ref = Img(texture(w, h, 5), w, h)
        val moved = Merge.shift(ref, -5, 3)
        val (dx, dy) = Merge.alignShift(Merge.gray(ref), Merge.gray(moved), w, h)
        assertEquals(5, dx); assertEquals(-3, dy)
    }

    @Test fun fusionOfIdenticalIsIdentity() {
        val w = 64; val h = 48
        val a = texture(w, h)
        val out = Merge.fuse(listOf(a, a.copyOf()), w, h)
        var maxErr = 0
        for (i in a.indices) maxErr = maxOf(maxErr, abs(((a[i] shr 8) and 255) - ((out[i] shr 8) and 255)))
        assertTrue("max err $maxErr", maxErr <= 3)
    }

    @Test fun fusionUsesBestExposure() {
        val w = 64; val h = 48
        val dark = IntArray(w * h) { 0xFF080808.toInt() }
        val mid = texture(w, h)
        val out = Merge.fuse(listOf(dark, mid), w, h)
        var diff = 0L
        for (i in mid.indices) diff += abs(((mid[i] shr 8) and 255) - ((out[i] shr 8) and 255))
        assertTrue("fused should follow the well exposed frame: ${diff / mid.size}", diff / mid.size < 40)
    }

    @Test fun panoramaRecoversWidth() {
        val W = 900; val H = 260
        val scene = texture(W, H, 9)
        fun cut(x0: Int, cw: Int): Img { val o = IntArray(cw * H); for (y in 0 until H) System.arraycopy(scene, y * W + x0, o, y * cw, cw); return Img(o, cw, H) }
        val a = cut(0, 500); val b = cut(360, 500)
        val (dx, dy) = Merge.panOffset(a, b)
        near(360, dx, 2); near(0, dy, 2)
        val p = Merge.panorama(listOf(a, b), 4000f)
        assertTrue("width ${p.w}", abs(p.w - 860) <= 12)
        assertTrue("height ${p.h}", p.h >= H - 12)
    }
}
