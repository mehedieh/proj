package com.mehedi.fndrcam

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.os.Handler
import android.os.HandlerThread
import android.util.AttributeSet
import android.util.Range
import android.util.Size
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Live camera preview filtered through a 2D lookup-table (LUT) on the GPU, with
 * VWFNDR-style controls: EV compensation, manual ISO / shutter (where the device
 * supports it), and aspect-ratio crop. What you see is what you capture.
 */
class CameraGLView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : GLSurfaceView(context, attrs) {

    data class Caps(
        val manualSupported: Boolean,
        val isoRange: Range<Int>?,
        val exposureRange: Range<Long>?,
        val evMin: Int,
        val evMax: Int,
        val evStep: Double
    )

    private val renderer = LutRenderer(context)
    var onCaps: ((Caps) -> Unit)? = null
        set(value) { field = value; renderer.onCaps = value }

    init {
        setEGLContextClientVersion(2)
        setRenderer(renderer)
        renderMode = RENDERMODE_CONTINUOUSLY
    }

    fun setFilterIndex(i: Int) = queueEvent { renderer.filterIndex = i }
    fun setAspect(w: Int, h: Int) = queueEvent { renderer.setAspect(w, h) }
    fun setEvSteps(steps: Int) = queueEvent { renderer.setEv(steps) }
    fun setManual(manual: Boolean) = queueEvent { renderer.setManual(manual) }
    fun setIso(iso: Int) = queueEvent { renderer.setIso(iso) }
    fun setExposure(ns: Long) = queueEvent { renderer.setExposure(ns) }

    fun capture(cb: (Bitmap?) -> Unit) = queueEvent { renderer.requestCapture(cb) }

    fun onPauseView() { renderer.closeCamera(); onPause() }
    fun onResumeView() { onResume() }

    private class LutRenderer(val context: Context) : Renderer,
        SurfaceTexture.OnFrameAvailableListener {

        var onCaps: ((Caps) -> Unit)? = null

        private var cameraTexId = 0
        private lateinit var cameraSurfaceTexture: SurfaceTexture
        private val stMatrix = FloatArray(16)
        @Volatile private var frameAvailable = false

        private val lutAssets = listOf("gr_lut.png", "mono_noir_lut.png", "mono_classic_lut.png")
        private val lutTexIds = IntArray(lutAssets.size)
        @Volatile var filterIndex = 0

        private var program = 0
        private var aPosition = 0
        private var aTexCoord = 0
        private var uStMatrix = 0
        private var uRot = 0
        private var uScale = 0
        private var uCameraTex = 0
        private var uLutTex = 0
        private var uUseLut = 0

        private var surfaceW = 0
        private var surfaceH = 0

        // aspect crop (portrait width:height). 0 => full surface.
        private var aspectW = 3
        private var aspectH = 2
        private var cropX = 0; private var cropY = 0; private var cropW = 0; private var cropH = 0

        // orientation / cover-scale
        private var rotationDeg = 90
        private var scaleX = 1f
        private var scaleY = 1f

        // camera2
        private var cameraDevice: CameraDevice? = null
        private var session: CameraCaptureSession? = null
        private var previewSurface: Surface? = null
        private var bgThread: HandlerThread? = null
        private var bgHandler: Handler? = null
        private var previewSize = Size(1280, 720)

        // controls
        @Volatile private var evSteps = 0
        @Volatile private var manual = false
        @Volatile private var isoValue = 100
        @Volatile private var exposureNs = 1_000_000_0L // 1/100s default
        private var isoRange: Range<Int>? = null
        private var exposureRange: Range<Long>? = null
        private var manualSupported = false

        @Volatile private var captureCallback: ((Bitmap?) -> Unit)? = null

        private val quadVertices = floatBuf(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
        private val quadTex = floatBuf(floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f))

        fun setAspect(w: Int, h: Int) { aspectW = w; aspectH = h; recomputeCrop() }
        fun setEv(s: Int) { evSteps = s; applyControls() }
        fun setManual(m: Boolean) { manual = m; applyControls() }
        fun setIso(v: Int) { isoValue = v; if (manual) applyControls() }
        fun setExposure(ns: Long) { exposureNs = ns; if (manual) applyControls() }
        fun requestCapture(cb: (Bitmap?) -> Unit) { captureCallback = cb }

        override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
            program = buildProgram(VERT, FRAG)
            aPosition = GLES20.glGetAttribLocation(program, "aPosition")
            aTexCoord = GLES20.glGetAttribLocation(program, "aTexCoord")
            uStMatrix = GLES20.glGetUniformLocation(program, "uStMatrix")
            uRot = GLES20.glGetUniformLocation(program, "uRot")
            uScale = GLES20.glGetUniformLocation(program, "uScale")
            uCameraTex = GLES20.glGetUniformLocation(program, "uCameraTex")
            uLutTex = GLES20.glGetUniformLocation(program, "uLutTex")
            uUseLut = GLES20.glGetUniformLocation(program, "uUseLut")

            val tex = IntArray(1)
            GLES20.glGenTextures(1, tex, 0)
            cameraTexId = tex[0]
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, cameraTexId)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

            cameraSurfaceTexture = SurfaceTexture(cameraTexId)
            cameraSurfaceTexture.setOnFrameAvailableListener(this)

            for (i in lutAssets.indices) lutTexIds[i] = loadLutTexture(lutAssets[i])
            openCamera()
        }

        override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
            surfaceW = width; surfaceH = height
            recomputeCrop()
            cameraSurfaceTexture.setDefaultBufferSize(previewSize.width, previewSize.height)
        }

        private fun recomputeCrop() {
            if (surfaceW == 0 || surfaceH == 0) return
            // target region aspect (w:h) in portrait
            val ra = aspectW.toFloat() / aspectH.toFloat()
            var w = surfaceW; var h = (w / ra).toInt()
            if (h > surfaceH) { h = surfaceH; w = (h * ra).toInt() }
            cropW = w; cropH = h
            cropX = (surfaceW - w) / 2
            cropY = (surfaceH - h) / 2
            recomputeCover()
        }

        private fun recomputeCover() {
            // content aspect (w/h) as displayed after rotation
            val landscape = previewSize.width.toFloat() / previewSize.height.toFloat()
            val contentAspect = if (rotationDeg == 90 || rotationDeg == 270) 1f / landscape else landscape
            val regionAspect = if (cropH != 0) cropW.toFloat() / cropH.toFloat() else 1f
            val ratio = contentAspect / regionAspect
            if (ratio > 1f) { scaleX = 1f / ratio; scaleY = 1f } else { scaleX = 1f; scaleY = ratio }
        }

        override fun onDrawFrame(gl: GL10?) {
            synchronized(this) {
                if (frameAvailable) {
                    cameraSurfaceTexture.updateTexImage()
                    cameraSurfaceTexture.getTransformMatrix(stMatrix)
                    frameAvailable = false
                }
            }

            GLES20.glClearColor(0f, 0f, 0f, 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            if (cropW == 0 || cropH == 0) return
            GLES20.glViewport(cropX, cropY, cropW, cropH)

            GLES20.glUseProgram(program)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, cameraTexId)
            GLES20.glUniform1i(uCameraTex, 0)

            val useLut = filterIndex in 1..lutTexIds.size
            if (useLut) {
                GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, lutTexIds[filterIndex - 1])
                GLES20.glUniform1i(uLutTex, 1)
            }
            GLES20.glUniform1f(uUseLut, if (useLut) 1f else 0f)
            GLES20.glUniformMatrix4fv(uStMatrix, 1, false, stMatrix, 0)
            val rad = Math.toRadians(rotationDeg.toDouble())
            val c = cos(rad).toFloat(); val s = sin(rad).toFloat()
            GLES20.glUniformMatrix2fv(uRot, 1, false, floatArrayOf(c, s, -s, c), 0)
            GLES20.glUniform2f(uScale, scaleX, scaleY)

            GLES20.glEnableVertexAttribArray(aPosition)
            GLES20.glVertexAttribPointer(aPosition, 2, GLES20.GL_FLOAT, false, 0, quadVertices)
            GLES20.glEnableVertexAttribArray(aTexCoord)
            GLES20.glVertexAttribPointer(aTexCoord, 2, GLES20.GL_FLOAT, false, 0, quadTex)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GLES20.glDisableVertexAttribArray(aPosition)
            GLES20.glDisableVertexAttribArray(aTexCoord)

            captureCallback?.let { cb ->
                captureCallback = null
                cb(readPixelsToBitmap(cropX, cropY, cropW, cropH))
            }
        }

        override fun onFrameAvailable(st: SurfaceTexture?) { synchronized(this) { frameAvailable = true } }

        private fun readPixelsToBitmap(x: Int, y: Int, w: Int, h: Int): Bitmap? {
            if (w <= 0 || h <= 0) return null
            val buf = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
            GLES20.glReadPixels(x, y, w, h, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf)
            buf.rewind()
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            bmp.copyPixelsFromBuffer(buf)
            val m = android.graphics.Matrix().apply { preScale(1f, -1f) }
            return Bitmap.createBitmap(bmp, 0, 0, w, h, m, false)
        }

        fun openCamera() {
            val mgr = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            try {
                val cameraId = mgr.cameraIdList.firstOrNull {
                    mgr.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) ==
                        CameraCharacteristics.LENS_FACING_BACK
                } ?: mgr.cameraIdList.firstOrNull() ?: return

                val ch = mgr.getCameraCharacteristics(cameraId)
                val sensor = ch.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
                // Rotate the sampled image upright for a portrait device + back camera.
                // If the preview ends up upside-down flip to `sensor`; if mirrored-90 use 90.
                rotationDeg = (360 - sensor) % 360
                val caps = ch.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: IntArray(0)
                manualSupported = caps.contains(
                    CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR)
                isoRange = ch.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
                exposureRange = ch.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
                val evRange = ch.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
                val evStep = ch.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)
                val evStepD = if (evStep != null) evStep.numerator.toDouble() / evStep.denominator else 0.5
                isoValue = isoRange?.lower?.coerceAtLeast(100) ?: 100

                onCaps?.invoke(
                    Caps(manualSupported, isoRange, exposureRange,
                        evRange?.lower ?: 0, evRange?.upper ?: 0, evStepD)
                )

                val map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                map?.getOutputSizes(SurfaceTexture::class.java)?.let { if (it.isNotEmpty()) previewSize = chooseSize(it) }
                cameraSurfaceTexture.setDefaultBufferSize(previewSize.width, previewSize.height)
                recomputeCrop()

                bgThread = HandlerThread("cam").also { it.start() }
                bgHandler = Handler(bgThread!!.looper)

                if (context.checkSelfPermission(android.Manifest.permission.CAMERA)
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) return

                mgr.openCamera(cameraId, object : CameraDevice.StateCallback() {
                    override fun onOpened(device: CameraDevice) { cameraDevice = device; startPreview(device) }
                    override fun onDisconnected(device: CameraDevice) { device.close() }
                    override fun onError(device: CameraDevice, error: Int) { device.close() }
                }, bgHandler)
            } catch (e: Exception) { e.printStackTrace() }
        }

        private fun chooseSize(sizes: Array<Size>): Size {
            val target = 1920 * 1080
            return sizes.filter { it.width <= 1920 && it.height <= 1920 }
                .minByOrNull { abs(it.width * it.height - target) } ?: sizes[0]
        }

        private fun buildRequest(device: CameraDevice): CaptureRequest {
            val b = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
            previewSurface?.let { b.addTarget(it) }
            if (manual && manualSupported) {
                b.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
                isoRange?.let { b.set(CaptureRequest.SENSOR_SENSITIVITY, isoValue.coerceIn(it.lower, it.upper)) }
                exposureRange?.let { b.set(CaptureRequest.SENSOR_EXPOSURE_TIME, exposureNs.coerceIn(it.lower, it.upper)) }
                b.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
            } else {
                b.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                b.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, evSteps)
                b.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
            }
            return b.build()
        }

        private fun startPreview(device: CameraDevice) {
            try {
                val surface = Surface(cameraSurfaceTexture)
                previewSurface = surface
                @Suppress("DEPRECATION")
                device.createCaptureSession(listOf(surface),
                    object : CameraCaptureSession.StateCallback() {
                        override fun onConfigured(s: CameraCaptureSession) {
                            session = s
                            try { s.setRepeatingRequest(buildRequest(device), null, bgHandler) }
                            catch (e: Exception) { e.printStackTrace() }
                        }
                        override fun onConfigureFailed(s: CameraCaptureSession) {}
                    }, bgHandler)
            } catch (e: Exception) { e.printStackTrace() }
        }

        private fun applyControls() {
            val device = cameraDevice ?: return
            val s = session ?: return
            try {
                s.setRepeatingRequest(buildRequest(device), null, bgHandler)
            } catch (e: Exception) { e.printStackTrace() }
        }

        fun closeCamera() {
            try { session?.close() } catch (_: Exception) {}
            try { cameraDevice?.close() } catch (_: Exception) {}
            try { previewSurface?.release() } catch (_: Exception) {}
            session = null; cameraDevice = null; previewSurface = null
            bgThread?.quitSafely(); bgThread = null; bgHandler = null
        }

        private fun loadLutTexture(assetName: String): Int {
            val bmp = context.assets.open(assetName).use { BitmapFactory.decodeStream(it) }
            val tex = IntArray(1)
            GLES20.glGenTextures(1, tex, 0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[0])
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
            bmp.recycle()
            return tex[0]
        }

        companion object {
            private fun floatBuf(a: FloatArray): FloatBuffer =
                ByteBuffer.allocateDirect(a.size * 4).order(ByteOrder.nativeOrder())
                    .asFloatBuffer().apply { put(a); position(0) }

            private fun buildProgram(vs: String, fs: String): Int {
                val v = compile(GLES20.GL_VERTEX_SHADER, vs)
                val f = compile(GLES20.GL_FRAGMENT_SHADER, fs)
                val p = GLES20.glCreateProgram()
                GLES20.glAttachShader(p, v); GLES20.glAttachShader(p, f); GLES20.glLinkProgram(p)
                val st = IntArray(1)
                GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, st, 0)
                if (st[0] == 0) { val l = GLES20.glGetProgramInfoLog(p); GLES20.glDeleteProgram(p); throw RuntimeException("link: $l") }
                return p
            }

            private fun compile(type: Int, src: String): Int {
                val s = GLES20.glCreateShader(type)
                GLES20.glShaderSource(s, src); GLES20.glCompileShader(s)
                val st = IntArray(1)
                GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, st, 0)
                if (st[0] == 0) { val l = GLES20.glGetShaderInfoLog(s); GLES20.glDeleteShader(s); throw RuntimeException("compile: $l") }
                return s
            }

            private const val VERT = """
                attribute vec4 aPosition;
                attribute vec2 aTexCoord;
                uniform mat4 uStMatrix;
                uniform mat2 uRot;
                uniform vec2 uScale;
                varying vec2 vTexCoord;
                void main() {
                    gl_Position = aPosition;
                    // Apply the camera transform (crop + OES flip) first, then rotate
                    // and cover-scale in texture space so orientation is predictable.
                    vec2 uv = (uStMatrix * vec4(aTexCoord, 0.0, 1.0)).xy;
                    uv = uv - vec2(0.5);
                    uv = uRot * uv;
                    uv = uv * uScale;
                    uv = uv + vec2(0.5);
                    vTexCoord = uv;
                }
            """

            private const val FRAG = """
                #extension GL_OES_EGL_image_external : require
                precision highp float;
                varying vec2 vTexCoord;
                uniform samplerExternalOES uCameraTex;
                uniform sampler2D uLutTex;
                uniform float uUseLut;
                vec4 applyLut(vec4 color) {
                    float blueColor = color.b * 63.0;
                    vec2 quad1;
                    quad1.y = floor(floor(blueColor) / 8.0);
                    quad1.x = floor(blueColor) - (quad1.y * 8.0);
                    vec2 quad2;
                    quad2.y = floor(ceil(blueColor) / 8.0);
                    quad2.x = ceil(blueColor) - (quad2.y * 8.0);
                    vec2 t1;
                    t1.x = (quad1.x * 0.125) + 0.5/512.0 + ((0.125 - 1.0/512.0) * color.r);
                    t1.y = (quad1.y * 0.125) + 0.5/512.0 + ((0.125 - 1.0/512.0) * color.g);
                    vec2 t2;
                    t2.x = (quad2.x * 0.125) + 0.5/512.0 + ((0.125 - 1.0/512.0) * color.r);
                    t2.y = (quad2.y * 0.125) + 0.5/512.0 + ((0.125 - 1.0/512.0) * color.g);
                    vec4 n1 = texture2D(uLutTex, t1);
                    vec4 n2 = texture2D(uLutTex, t2);
                    vec4 n = mix(n1, n2, fract(blueColor));
                    return vec4(n.rgb, color.a);
                }
                void main() {
                    vec4 cam = texture2D(uCameraTex, vTexCoord);
                    gl_FragColor = (uUseLut > 0.5) ? applyLut(cam) : cam;
                }
            """
        }
    }
}
