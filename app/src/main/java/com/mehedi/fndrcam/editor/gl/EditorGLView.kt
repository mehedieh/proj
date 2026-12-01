package com.mehedi.fndrcam.editor.gl

import android.content.Context
import android.graphics.Bitmap
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.util.AttributeSet
import com.mehedi.fndrcam.editor.EditState
import com.mehedi.fndrcam.editor.Imaging
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.max
import kotlin.math.min

/**
 * Shows the edited photo. Renders only when something changes (edit, zoom, pan). The proxy is a
 * screen-sized copy of the photo; exports re-render the original at full resolution.
 */
class EditorGLView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : GLSurfaceView(ctx, attrs) {

    /** RGB + luma histogram of the edited image, plus mean brightness of the top / bottom bands. */
    var onHistogram: ((Array<IntArray>, Float, Float) -> Unit)? = null
    var onGlError: ((String) -> Unit)? = null

    private val r = R()

    // view transform (UI thread writes, GL thread reads)
    @Volatile var zoom = 1f          // 1 = fit
        private set
    @Volatile private var panX = 0f   // image offset in displayed-image widths (+ = right)
    @Volatile private var panY = 0f
    // screen area covered by bars / panels; the photo fits into what is left
    @Volatile private var insL = 0
    @Volatile private var insT = 0
    @Volatile private var insR = 0
    @Volatile private var insB = 0
    // frame (border / canvas ratio) shown around the photo
    @Volatile private var frame = com.mehedi.fndrcam.editor.local.Frame()
    /** Called on the UI thread when the on-screen photo rectangle changes (zoom, pan, insets, frame). */
    var onViewChanged: (() -> Unit)? = null
    /** Called once, on the UI thread, after the photo has been drawn for the first time. */
    var onFirstImage: (() -> Unit)? = null

    init {
        setEGLContextClientVersion(2)
        preserveEGLContextOnPause = true
        setRenderer(r)
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    fun setImage(proxy: Bitmap, guides: Imaging.Guides, fullW: Int, fullH: Int) {
        // sizes are needed on the UI thread right away (layout of touch tools)
        r.fullW = fullW; r.fullH = fullH
        queueEvent { r.pendingImage = proxy; r.pendingGuides = guides; requestRender() }
        post { onViewChanged?.invoke() }
    }

    /** New source pixels (after retouch / censor / blur) with matching guides. */
    fun updateSource(proxy: Bitmap, guides: Imaging.Guides) = queueEvent {
        r.pendingImage = proxy; r.pendingGuides = guides; r.histDirty = true; requestRender()
    }

    fun setState(s: EditState) { r.state = s; r.histDirty = true; requestRender() }
    fun setLut(bmp: Bitmap?) = queueEvent { r.pendingLut = bmp; r.lutChanged = true; r.histDirty = true; requestRender() }
    fun setBypass(on: Boolean) { r.bypass = on; requestRender() }
    fun setClipOverlay(on: Boolean) { r.clip = on; requestRender() }
    fun setGrainSeed(x: Float, y: Float) { r.seedX = x; r.seedY = y }

    /** Pixels covered by the top bar, the tool panel, etc. The photo is fitted into the rest. */
    fun setInsets(left: Int, top: Int, right: Int, bottom: Int) {
        if (left == insL && top == insT && right == insR && bottom == insB) return
        insL = max(0, left); insT = max(0, top); insR = max(0, right); insB = max(0, bottom)
        clampPan(); changed()
    }

    fun setFrame(f: com.mehedi.fndrcam.editor.local.Frame) { if (f != frame) { frame = f; clampPan(); changed() } }

    /** Mask adjustment map (MaskRaster.encode), null = none. */
    fun setLocalMap(px: IntArray?, w: Int, h: Int) {
        // applied on the next frame (never before the GL context exists)
        r.curLocal = if (px == null) null else Triple(px, w, h)
        r.localDirty = true
        requestRender()
    }

    private fun changed() { requestRender(); onViewChanged?.invoke() }

    /**
     * Where the framed result and the photo itself sit, in view pixels (top-left origin):
     * [0] = framed canvas, [1] = photo. Shared by drawing and by touch tools.
     */
    fun layoutRects(vw: Int = width, vh: Int = height): Array<android.graphics.RectF>? {
        val fw0 = r.fullW; val fh0 = r.fullH
        if (fw0 <= 0 || fh0 <= 0 || vw <= 0 || vh <= 0) return null
        val box = com.mehedi.fndrcam.editor.local.Frames.layout(fw0, fh0, frame)
        val aw = max(1, vw - insL - insR).toFloat(); val ah = max(1, vh - insT - insB).toFloat()
        val s = min(aw / box.outW, ah / box.outH)
        val w = box.outW * s * zoom; val h = box.outH * s * zoom
        val cx = insL + aw / 2f + panX * w; val cy = insT + ah / 2f + panY * h
        val outer = android.graphics.RectF(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f)
        val k = w / box.outW
        val inner = android.graphics.RectF(outer.left + box.x * k, outer.top + box.y * k,
            outer.left + (box.x + box.w) * k, outer.top + (box.y + box.h) * k)
        return arrayOf(outer, inner)
    }

    /** The photo's rectangle on screen, or null before it is loaded. */
    fun imageRectOnScreen(): android.graphics.RectF? = layoutRects()?.get(1)

    private fun areaW() = max(1, width - insL - insR)
    private fun areaH() = max(1, height - insT - insB)

    /** Zoom relative to "fit". [fx], [fy] = focus point in view pixels. */
    fun zoomBy(f: Float, fx: Float, fy: Float) {
        val nz = (zoom * f).coerceIn(1f, maxZoom())
        val (iw, ih) = fitted()
        if (iw > 0 && ih > 0) {
            // keep the image point under the fingers where it is
            val cx = fx - (insL + areaW() / 2f)
            val cy = fy - (insT + areaH() / 2f)
            val ux = cx / (iw * zoom) - panX
            val uy = cy / (ih * zoom) - panY
            panX = cx / (iw * nz) - ux
            panY = cy / (ih * nz) - uy
        }
        zoom = nz
        clampPan(); changed()
    }

    fun panBy(dx: Float, dy: Float) {
        val (iw, ih) = fitted()
        if (iw <= 0) return
        panX += dx / (iw * zoom); panY += dy / (ih * zoom)
        clampPan(); changed()
    }

    /** Double-tap: fit ↔ 100% (one image pixel per screen pixel) at the tapped point. */
    fun toggleZoom(fx: Float, fy: Float) {
        if (zoom > 1.01f) { zoom = 1f; panX = 0f; panY = 0f; changed(); return }
        zoomBy(oneToOne() / zoom, fx, fy)
    }

    private fun oneToOne(): Float {
        val (iw, _) = fitted()
        return if (iw > 0) max(1.5f, r.fullW / iw) else 2f
    }

    private fun maxZoom() = max(4f, oneToOne() * 2f)

    /** Size of the framed result at zoom 1 (the pan / zoom reference). */
    private fun fitted(): Pair<Float, Float> {
        if (r.fullW <= 0 || r.fullH <= 0 || width == 0 || height == 0) return 0f to 0f
        val box = com.mehedi.fndrcam.editor.local.Frames.layout(r.fullW, r.fullH, frame)
        val fw = box.outW.toFloat(); val fh = box.outH.toFloat()
        val s = min(areaW() / fw, areaH() / fh)
        return fw * s to fh * s
    }

    private fun clampPan() {
        val lim = max(0f, (1f - 1f / zoom) / 2f)
        panX = panX.coerceIn(-lim, lim); panY = panY.coerceIn(-lim, lim)
    }

    private inner class R : Renderer {
        val prog = DevelopProgram()
        @Volatile var state = EditState()
        @Volatile var pendingImage: Bitmap? = null
        @Volatile var pendingGuides: Imaging.Guides? = null
        @Volatile var pendingLut: Bitmap? = null
        @Volatile var lutChanged = false
        // last uploaded content, re-uploaded if Android recreates the GL context
        @Volatile var curImage: Bitmap? = null
        @Volatile var curGuides: Imaging.Guides? = null
        @Volatile var curLut: Bitmap? = null
        @Volatile var curLocal: Triple<IntArray, Int, Int>? = null
        @Volatile var localDirty = false
        @Volatile var shownOnce = false
        @Volatile var bypass = false
        @Volatile var clip = false
        @Volatile var histDirty = true
        @Volatile var seedX = 37f
        @Volatile var seedY = 91f
        @Volatile var fullW = 0
        @Volatile var fullH = 0
        private var ready = false
        private var hasImage = false
        private var vw = 0
        private var vh = 0
        private var histTarget: IntArray? = null
        private val histSize = 96
        private val histBuf: ByteBuffer = ByteBuffer.allocateDirect(96 * 96 * 4).order(ByteOrder.nativeOrder())
        private val full = floatArrayOf(0f, 0f, 1f, 1f)
        private val identity = floatArrayOf(1f, 1f, 0f, 0f)

        override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
            try {
                prog.init()
                ready = true
                hasImage = false
                histTarget = null
                // a new context has no textures: restore what was shown
                if (pendingImage == null) pendingImage = curImage
                if (pendingGuides == null) pendingGuides = curGuides
                if (!lutChanged && curLut != null) { pendingLut = curLut; lutChanged = true }
                localDirty = true
                histDirty = true
            } catch (e: Exception) {
                ready = false
                onGlError?.invoke("This phone's graphics driver couldn't start the editor (${e.message})")
            }
        }

        override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) { vw = width; vh = height }

        override fun onDrawFrame(gl: GL10?) {
            GLES20.glClearColor(0f, 0f, 0f, 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            if (!ready) return
            pendingImage?.let { b -> pendingImage = null; if (!b.isRecycled) { prog.setSource(b); hasImage = true; curImage = b } }
            pendingGuides?.let { g -> pendingGuides = null; prog.setGuides(g); curGuides = g }
            if (lutChanged) { lutChanged = false; val l = pendingLut; prog.setLut(l); curLut = l; pendingLut = null }
            if (localDirty) { localDirty = false; val m = curLocal; prog.setLocalMap(m?.first, m?.second ?: 0, m?.third ?: 0) }
            if (!hasImage || fullW == 0) return
            if (!shownOnce) { shownOnce = true; post { onFirstImage?.invoke() } }

            val s = state
            if (histDirty) { histDirty = false; histogram(s) }

            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            val rects = layoutRects(vw, vh) ?: return
            val outer = rects[0]; val img = rects[1]
            // everything is clipped to the visible area (GL y runs bottom-up)
            val aw = max(1, vw - insL - insR)
            val ah = max(1, vh - insT - insB)
            GLES20.glViewport(0, 0, vw, vh)
            GLES20.glEnable(GLES20.GL_SCISSOR_TEST)
            val f = frame
            if (f.on) {
                val c = com.mehedi.fndrcam.editor.local.Frames.layout(fullW, fullH, f).color
                val l = max(insL.toFloat(), outer.left); val rr = min((vw - insR).toFloat(), outer.right)
                val t = max(insT.toFloat(), outer.top); val b = min((vh - insB).toFloat(), outer.bottom)
                if (rr > l && b > t) {
                    GLES20.glScissor(l.toInt(), (vh - b).toInt(), (rr - l).toInt(), (b - t).toInt())
                    GLES20.glClearColor(((c shr 16) and 255) / 255f, ((c shr 8) and 255) / 255f, (c and 255) / 255f, 1f)
                    GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
                }
            }
            GLES20.glScissor(insL, insB, aw, ah)
            val view = floatArrayOf(img.width() / vw, img.height() / vh,
                (img.centerX() - vw / 2f) / (vw / 2f), -(img.centerY() - vh / 2f) / (vh / 2f))
            prog.draw(s, fullW, fullH, full, full, view, bypass, clip, seedX, seedY)
            GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
        }

        private fun histogram(s: EditState) {
            var t = histTarget
            if (t == null) { t = Gl.target(histSize, histSize); histTarget = t }
            if (t == null) return
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, t[0])
            GLES20.glViewport(0, 0, histSize, histSize)
            prog.draw(s, fullW, fullH, full, full, identity, false, false, seedX, seedY)
            histBuf.rewind()
            GLES20.glReadPixels(0, 0, histSize, histSize, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, histBuf)
            val bytes = ByteArray(histSize * histSize * 4)
            histBuf.rewind(); histBuf.get(bytes)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            val h = Imaging.histogram(bytes, histSize * histSize)
            // GL rows are bottom-up: the last rows are the top of the image
            fun band(y0: Int, y1: Int): Float {
                var sum = 0L; var n = 0
                for (y in y0 until y1) for (x in 0 until histSize) {
                    val i = (y * histSize + x) * 4
                    sum += ((bytes[i].toInt() and 255) * 54 + (bytes[i + 1].toInt() and 255) * 183 + (bytes[i + 2].toInt() and 255) * 19) shr 8
                    n++
                }
                return if (n == 0) 0f else sum / (n * 255f)
            }
            val top = band(histSize * 85 / 100, histSize)
            val bottom = band(0, histSize * 30 / 100)
            onHistogram?.invoke(h, top, bottom)
        }
    }
}
