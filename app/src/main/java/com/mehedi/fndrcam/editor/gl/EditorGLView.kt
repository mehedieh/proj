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

    init {
        setEGLContextClientVersion(2)
        preserveEGLContextOnPause = true
        setRenderer(r)
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    fun setImage(proxy: Bitmap, guides: Imaging.Guides, fullW: Int, fullH: Int) = queueEvent {
        r.pendingImage = proxy; r.pendingGuides = guides; r.fullW = fullW; r.fullH = fullH
        requestRender()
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
        clampPan(); requestRender()
    }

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
        clampPan(); requestRender()
    }

    fun panBy(dx: Float, dy: Float) {
        val (iw, ih) = fitted()
        if (iw <= 0) return
        panX += dx / (iw * zoom); panY += dy / (ih * zoom)
        clampPan(); requestRender()
    }

    /** Double-tap: fit ↔ 100% (one image pixel per screen pixel) at the tapped point. */
    fun toggleZoom(fx: Float, fy: Float) {
        if (zoom > 1.01f) { zoom = 1f; panX = 0f; panY = 0f; requestRender(); return }
        zoomBy(oneToOne() / zoom, fx, fy)
    }

    private fun oneToOne(): Float {
        val (iw, _) = fitted()
        return if (iw > 0) max(1.5f, r.fullW / iw) else 2f
    }

    private fun maxZoom() = max(4f, oneToOne() * 2f)

    private fun fitted(): Pair<Float, Float> {
        val fw = r.fullW.toFloat(); val fh = r.fullH.toFloat()
        if (fw <= 0 || fh <= 0 || width == 0 || height == 0) return 0f to 0f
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
        @Volatile var bypass = false
        @Volatile var clip = false
        @Volatile var histDirty = true
        @Volatile var seedX = 37f
        @Volatile var seedY = 91f
        var fullW = 0
        var fullH = 0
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
            pendingImage?.let { b -> pendingImage = null; prog.setSource(b); hasImage = true }
            pendingGuides?.let { g -> pendingGuides = null; prog.setGuides(g) }
            if (lutChanged) { lutChanged = false; prog.setLut(pendingLut); pendingLut = null }
            if (!hasImage || fullW == 0) return

            val s = state
            if (histDirty) { histDirty = false; histogram(s) }

            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            // draw into the visible area only (GL y runs bottom-up)
            val aw = max(1, vw - insL - insR)
            val ah = max(1, vh - insT - insB)
            GLES20.glViewport(insL, insB, aw, ah)
            // fit the image, then apply zoom and pan
            val sc = min(aw.toFloat() / fullW, ah.toFloat() / fullH)
            val sx = fullW * sc / aw * zoom
            val sy = fullH * sc / ah * zoom
            val view = floatArrayOf(sx, sy, panX * 2f * sx, -panY * 2f * sy)
            prog.draw(s, fullW, fullH, full, full, view, bypass, clip, seedX, seedY)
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
