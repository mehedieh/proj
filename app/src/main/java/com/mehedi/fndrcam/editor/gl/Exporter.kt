package com.mehedi.fndrcam.editor.gl

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES20
import com.mehedi.fndrcam.editor.EditState
import com.mehedi.fndrcam.editor.P
import com.mehedi.fndrcam.editor.Imaging
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Renders an edit at full resolution, tile by tile on an off-screen GL context, so large photos
 * never need one huge texture. Call from a background thread.
 */
class Exporter(private val ctx: Context) {

    class Cancelled : Exception()

    @Volatile var cancelled = false

    /**
     * @param maxLongSide 0 = original size
     * @param guides      the same guides the preview used (built from the proxy), so results match
     */
    fun render(
        uri: Uri, state: EditState, lut: Bitmap?, guides: Imaging.Guides,
        maxLongSide: Int, progress: (Float) -> Unit,
        localMap: Triple<IntArray, Int, Int>? = null
    ): Bitmap {
        var src = decodeUpright(uri, maxLongSide)
        val ops = state.local
        if (ops.hasPixelOps) {
            // retouch / blur / censor at full resolution (same normalised geometry as the preview)
            val w = src.width; val h = src.height
            val px = IntArray(w * h)
            src.getPixels(px, 0, w, 0, 0, w, h)
            src.recycle()
            if (cancelled) throw Cancelled()
            com.mehedi.fndrcam.editor.local.PixelOps.apply(ops, px, w, h)
            src = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
        }
        progress(0.05f)
        val developed = try {
            renderBitmap(src, state, lut, guides, localMap) { progress(0.05f + it * 0.9f) }
        } finally {
            src.recycle()
        }
        if (!ops.frame.on) return developed
        // border / canvas ratio around the finished photo
        val box = com.mehedi.fndrcam.editor.local.Frames.layout(developed.width, developed.height, ops.frame)
        val out = Bitmap.createBitmap(box.outW, box.outH, Bitmap.Config.ARGB_8888)
        out.eraseColor(box.color)
        android.graphics.Canvas(out).drawBitmap(developed, box.x.toFloat(), box.y.toFloat(), null)
        developed.recycle()
        progress(1f)
        return out
    }

    /**
     * Captures the edit's colour as a 64³ LUT (512 × 512, the app's look format): an identity grid is
     * developed with only the colour / tone part of [state]. Things that depend on neighbouring
     * pixels or position (sharpening, noise reduction, grain, glow, halation, vignette, masks,
     * retouch) can't live in a LUT and are left out. Highlights / shadows / clarity act per pixel here.
     */
    fun bakeFilter(state: EditState, lut: Bitmap?): Bitmap {
        val n = 64
        val px = IntArray(512 * 512)
        for (b in 0 until n) for (g in 0 until n) for (r in 0 until n) {
            val x = (b % 8) * n + r; val y = (b / 8) * n + g
            px[y * 512 + x] = (0xFF shl 24) or (q(r) shl 16) or (q(g) shl 8) or q(b)
        }
        // guides = the pixels themselves (no blur): local tone terms become per-colour curves
        val large = IntArray(px.size) { i ->
            val c = px[i]
            val rr = ((c shr 16) and 255); val gg = ((c shr 8) and 255); val bb = c and 255
            val l = (rr * 0.2126f + gg * 0.7152f + bb * 0.0722f).toInt().coerceIn(0, 255)
            (0xFF shl 24) or (l shl 16) or (minOf(rr, minOf(gg, bb)) shl 8) or maxOf(rr, maxOf(gg, bb))
        }
        val guides = Imaging.Guides(512, 512, px, 512, 512, large)
        var s = state.copy(local = com.mehedi.fndrcam.editor.local.LocalOps())
        for (p in listOf(P.SHARP_AMOUNT, P.NR_LUMA, P.NR_COLOR, P.GRAIN, P.GLOW, P.HALATION, P.VIGNETTE,
                P.TEXTURE, P.CLARITY, P.STRUCTURE)) s = s.with(p, p.def)
        val src = Bitmap.createBitmap(px, 512, 512, Bitmap.Config.ARGB_8888)
        try {
            return renderBitmap(src, s, lut, guides, null) {}
        } finally {
            src.recycle()
        }
    }

    private fun q(i: Int) = (i * 255 + 31) / 63

    /** Decodes the original (EXIF orientation applied). Falls back to smaller sizes if memory is short. */
    private fun decodeUpright(uri: Uri, maxLongSide: Int): Bitmap {
        var limit = maxLongSide
        var attempt = 0
        while (true) {
            try {
                val source = ImageDecoder.createSource(ctx.contentResolver, uri)
                return ImageDecoder.decodeBitmap(source) { d, info, _ ->
                    d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    d.isMutableRequired = false
                    val w = info.size.width; val h = info.size.height
                    // keep the decoded image and the output under ~45% of the heap together
                    val heapPx = (Runtime.getRuntime().maxMemory() * 0.45 / 8).toLong()
                    var scale = 1.0
                    if (limit > 0 && max(w, h) > limit) scale = limit.toDouble() / max(w, h)
                    if (w.toLong() * h * scale * scale > heapPx) scale = sqrt(heapPx.toDouble() / (w.toLong() * h))
                    if (scale < 1.0) d.setTargetSize(max(1, (w * scale).roundToInt()), max(1, (h * scale).roundToInt()))
                }
            } catch (e: OutOfMemoryError) {
                attempt++
                if (attempt > 3) throw e
                System.gc()
                limit = if (limit == 0) 6000 else (limit * 0.7).toInt()
            }
        }
    }

    private fun renderBitmap(src: Bitmap, state: EditState, lut: Bitmap?, guides: Imaging.Guides,
                             localMap: Triple<IntArray, Int, Int>?, progress: (Float) -> Unit): Bitmap {
        val w = src.width; val h = src.height
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val egl = OffscreenGl()
        egl.start()
        val prog = DevelopProgram()
        try {
            prog.init()
            prog.setGuides(guides)
            prog.setLut(lut)
            localMap?.let { (px, mw, mh) -> prog.setLocalMap(px, mw, mh) }
            val maxTex = IntArray(1)
            GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, maxTex, 0)
            val tile = min(1024, max(256, maxTex[0] / 2))
            val pad = 16
            val target = Gl.target(tile, tile) ?: throw IllegalStateException("No render target")
            val buf = ByteBuffer.allocateDirect(tile * tile * 4).order(ByteOrder.nativeOrder())
            val bytes = ByteArray(tile * tile * 4)
            val row = IntArray(tile)
            val tilesX = ceil(w / tile.toDouble()).toInt()
            val tilesY = ceil(h / tile.toDouble()).toInt()
            val total = tilesX * tilesY
            var done = 0
            val identity = floatArrayOf(1f, 1f, 0f, 0f)
            for (ty in 0 until tilesY) for (tx in 0 until tilesX) {
                if (cancelled) throw Cancelled()
                val x0 = tx * tile; val y0 = ty * tile
                val cw = min(tile, w - x0); val ch = min(tile, h - y0)
                // source tile with a margin, so sharpening at tile edges sees its neighbours
                val sx0 = max(0, x0 - pad); val sy0 = max(0, y0 - pad)
                val sx1 = min(w, x0 + cw + pad); val sy1 = min(h, y0 + ch + pad)
                val piece = Bitmap.createBitmap(src, sx0, sy0, sx1 - sx0, sy1 - sy0)
                prog.setSource(piece)
                if (piece !== src) piece.recycle()
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, target[0])
                GLES20.glViewport(0, 0, cw, ch)
                val srcRect = floatArrayOf(sx0 / w.toFloat(), sy0 / h.toFloat(), (sx1 - sx0) / w.toFloat(), (sy1 - sy0) / h.toFloat())
                val outRect = floatArrayOf(x0 / w.toFloat(), y0 / h.toFloat(), cw / w.toFloat(), ch / h.toFloat())
                prog.draw(state, w, h, srcRect, outRect, identity, false, false, 37f, 91f)
                buf.rewind()
                GLES20.glReadPixels(0, 0, cw, ch, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf)
                buf.rewind(); buf.get(bytes, 0, cw * ch * 4)
                // GL rows are bottom-up
                for (y in 0 until ch) {
                    val srcRow = (ch - 1 - y) * cw * 4
                    for (x in 0 until cw) {
                        val i = srcRow + x * 4
                        row[x] = (0xFF shl 24) or ((bytes[i].toInt() and 255) shl 16) or
                            ((bytes[i + 1].toInt() and 255) shl 8) or (bytes[i + 2].toInt() and 255)
                    }
                    out.setPixels(row, 0, cw, x0, y0 + y, cw, 1)
                }
                done++
                progress(done / total.toFloat())
            }
            Gl.deleteTarget(target)
            return out
        } catch (t: Throwable) {
            out.recycle()
            throw t
        } finally {
            prog.release()
            egl.stop()
        }
    }

    /** A 1x1 pbuffer EGL context for off-screen rendering on the calling thread. */
    private class OffscreenGl {
        private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
        private var context: EGLContext = EGL14.EGL_NO_CONTEXT
        private var surface: EGLSurface = EGL14.EGL_NO_SURFACE

        fun start() {
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            val v = IntArray(2)
            if (!EGL14.eglInitialize(display, v, 0, v, 1)) throw IllegalStateException("EGL init failed")
            val attrs = intArrayOf(
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_NONE
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val n = IntArray(1)
            if (!EGL14.eglChooseConfig(display, attrs, 0, configs, 0, 1, n, 0) || n[0] == 0) throw IllegalStateException("No EGL config")
            val cfg = configs[0]
            context = EGL14.eglCreateContext(display, cfg, EGL14.EGL_NO_CONTEXT,
                intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
            surface = EGL14.eglCreatePbufferSurface(display, cfg, intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
            if (!EGL14.eglMakeCurrent(display, surface, surface, context)) throw IllegalStateException("EGL make current failed")
        }

        fun stop() {
            if (display == EGL14.EGL_NO_DISPLAY) return
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
            if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
            EGL14.eglTerminate(display)
            display = EGL14.EGL_NO_DISPLAY
        }
    }
}
