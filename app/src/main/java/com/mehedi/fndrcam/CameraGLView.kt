package com.mehedi.fndrcam

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.os.Handler
import android.os.HandlerThread
import android.util.AttributeSet
import android.util.Size
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.IntBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.abs

/**
 * A GLSurfaceView that shows the camera preview filtered through a 2D lookup-table (LUT)
 * shader on the GPU. The LUT assets are named in [lutAssets]; index 0 is treated as
 * "no filter" (original) by convention in [MainActivity].
 *
 * Capture is done by reading the filtered GL framebuffer (glReadPixels), so what you
 * save is exactly what you see.
 */
class CameraGLView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : GLSurfaceView(context, attrs) {

    private val renderer: LutRenderer

    init {
        setEGLContextClientVersion(2)
        renderer = LutRenderer(context)
        setRenderer(renderer)
        renderMode = RENDERMODE_CONTINUOUSLY
    }

    /** 0 = original (bypass LUT), >=1 = lutAssets[index-1]. */
    fun setFilterIndex(index: Int) {
        queueEvent { renderer.setFilterIndex(index) }
    }

    /** Capture the current filtered frame as a Bitmap on a background thread. */
    fun capture(callback: (Bitmap?) -> Unit) {
        queueEvent { renderer.requestCapture(callback) }
    }

    fun onPauseView() {
        renderer.closeCamera()
        onPause()
    }

    fun onResumeView() {
        onResume()
    }

    private class LutRenderer(val context: Context) : Renderer,
        SurfaceTexture.OnFrameAvailableListener {

        // --- camera texture (external OES) ---
        private var cameraTexId = 0
        private lateinit var cameraSurfaceTexture: SurfaceTexture
        private val stMatrix = FloatArray(16)
        @Volatile private var frameAvailable = false

        // --- LUT textures ---
        private val lutAssets = listOf("gr_lut.png")
        private val lutTexIds = IntArray(lutAssets.size)
        @Volatile private var filterIndex = 0 // 0 = original

        // --- GL program ---
        private var program = 0
        private var aPosition = 0
        private var aTexCoord = 0
        private var uStMatrix = 0
        private var uCameraTex = 0
        private var uLutTex = 0
        private var uUseLut = 0
        private var uIntensity = 0

        private var surfaceW = 0
        private var surfaceH = 0

        // --- camera2 ---
        private var cameraDevice: CameraDevice? = null
        private var bgThread: HandlerThread? = null
        private var bgHandler: Handler? = null
        private var previewSize = Size(1280, 720)
        private var sensorOrientation = 90

        // --- capture ---
        @Volatile private var captureCallback: ((Bitmap?) -> Unit)? = null

        private val quadVertices: FloatBuffer = floatBuf(
            floatArrayOf(
                -1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f
            )
        )
        // Texture coords map the full OES texture; the ST matrix handles cropping/flip.
        private val quadTex: FloatBuffer = floatBuf(
            floatArrayOf(
                0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f
            )
        )

        fun setFilterIndex(index: Int) { filterIndex = index }

        fun requestCapture(cb: (Bitmap?) -> Unit) { captureCallback = cb }

        override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
            program = buildProgram(VERT, FRAG)
            aPosition = GLES20.glGetAttribLocation(program, "aPosition")
            aTexCoord = GLES20.glGetAttribLocation(program, "aTexCoord")
            uStMatrix = GLES20.glGetUniformLocation(program, "uStMatrix")
            uCameraTex = GLES20.glGetUniformLocation(program, "uCameraTex")
            uLutTex = GLES20.glGetUniformLocation(program, "uLutTex")
            uUseLut = GLES20.glGetUniformLocation(program, "uUseLut")
            uIntensity = GLES20.glGetUniformLocation(program, "uIntensity")

            // camera external texture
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

            // LUT textures
            for (i in lutAssets.indices) {
                lutTexIds[i] = loadLutTexture(lutAssets[i])
            }

            openCamera()
        }

        override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
            surfaceW = width
            surfaceH = height
            GLES20.glViewport(0, 0, width, height)
            cameraSurfaceTexture.setDefaultBufferSize(previewSize.width, previewSize.height)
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

            GLES20.glUseProgram(program)

            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, cameraTexId)
            GLES20.glUniform1i(uCameraTex, 0)

            val useLut = filterIndex >= 1 && filterIndex <= lutTexIds.size
            if (useLut) {
                GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, lutTexIds[filterIndex - 1])
                GLES20.glUniform1i(uLutTex, 1)
            }
            GLES20.glUniform1f(uUseLut, if (useLut) 1f else 0f)
            GLES20.glUniform1f(uIntensity, 1f)
            GLES20.glUniformMatrix4fv(uStMatrix, 1, false, stMatrix, 0)

            GLES20.glEnableVertexAttribArray(aPosition)
            GLES20.glVertexAttribPointer(aPosition, 2, GLES20.GL_FLOAT, false, 0, quadVertices)
            GLES20.glEnableVertexAttribArray(aTexCoord)
            GLES20.glVertexAttribPointer(aTexCoord, 2, GLES20.GL_FLOAT, false, 0, quadTex)

            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

            GLES20.glDisableVertexAttribArray(aPosition)
            GLES20.glDisableVertexAttribArray(aTexCoord)

            captureCallback?.let { cb ->
                captureCallback = null
                val bmp = readPixelsToBitmap(surfaceW, surfaceH)
                cb(bmp)
            }
        }

        override fun onFrameAvailable(st: SurfaceTexture?) {
            synchronized(this) { frameAvailable = true }
        }

        private fun readPixelsToBitmap(w: Int, h: Int): Bitmap? {
            if (w <= 0 || h <= 0) return null
            val buf = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
            GLES20.glReadPixels(0, 0, w, h, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf)
            buf.rewind()
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            bmp.copyPixelsFromBuffer(buf)
            // GL origin is bottom-left; flip vertically.
            val m = android.graphics.Matrix().apply { preScale(1f, -1f) }
            return Bitmap.createBitmap(bmp, 0, 0, w, h, m, false)
        }

        // --- camera2 setup ---
        fun openCamera() {
            val mgr = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            try {
                val cameraId = mgr.cameraIdList.firstOrNull { id ->
                    val ch = mgr.getCameraCharacteristics(id)
                    ch.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
                } ?: mgr.cameraIdList.firstOrNull() ?: return

                val ch = mgr.getCameraCharacteristics(cameraId)
                sensorOrientation = ch.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
                val map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                val sizes = map?.getOutputSizes(SurfaceTexture::class.java)
                if (sizes != null && sizes.isNotEmpty()) {
                    previewSize = chooseSize(sizes)
                }
                cameraSurfaceTexture.setDefaultBufferSize(previewSize.width, previewSize.height)

                bgThread = HandlerThread("cam").also { it.start() }
                bgHandler = Handler(bgThread!!.looper)

                if (context.checkSelfPermission(android.Manifest.permission.CAMERA)
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    return
                }
                mgr.openCamera(cameraId, object : CameraDevice.StateCallback() {
                    override fun onOpened(device: CameraDevice) {
                        cameraDevice = device
                        startPreview(device)
                    }
                    override fun onDisconnected(device: CameraDevice) { device.close() }
                    override fun onError(device: CameraDevice, error: Int) { device.close() }
                }, bgHandler)
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }

        private fun chooseSize(sizes: Array<Size>): Size {
            // Prefer ~1920x1080, 16:9-ish, not larger than 1080p for speed.
            val target = 1920 * 1080
            return sizes.filter { it.width <= 1920 && it.height <= 1920 }
                .minByOrNull { abs(it.width * it.height - target) } ?: sizes[0]
        }

        private fun startPreview(device: CameraDevice) {
            try {
                val surface = Surface(cameraSurfaceTexture)
                val builder = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                builder.addTarget(surface)
                builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                @Suppress("DEPRECATION")
                device.createCaptureSession(listOf(surface),
                    object : android.hardware.camera2.CameraCaptureSession.StateCallback() {
                        override fun onConfigured(session: android.hardware.camera2.CameraCaptureSession) {
                            try {
                                session.setRepeatingRequest(builder.build(), null, bgHandler)
                            } catch (e: Exception) { e.printStackTrace() }
                        }
                        override fun onConfigureFailed(session: android.hardware.camera2.CameraCaptureSession) {}
                    }, bgHandler)
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }

        fun closeCamera() {
            try { cameraDevice?.close() } catch (_: Exception) {}
            cameraDevice = null
            bgThread?.quitSafely()
            bgThread = null
            bgHandler = null
        }

        private fun loadLutTexture(assetName: String): Int {
            val bmp: Bitmap = context.assets.open(assetName).use { BitmapFactory.decodeStream(it) }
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

            private fun buildProgram(vsrc: String, fsrc: String): Int {
                val vs = compile(GLES20.GL_VERTEX_SHADER, vsrc)
                val fs = compile(GLES20.GL_FRAGMENT_SHADER, fsrc)
                val p = GLES20.glCreateProgram()
                GLES20.glAttachShader(p, vs)
                GLES20.glAttachShader(p, fs)
                GLES20.glLinkProgram(p)
                val status = IntArray(1)
                GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, status, 0)
                if (status[0] == 0) {
                    val log = GLES20.glGetProgramInfoLog(p)
                    GLES20.glDeleteProgram(p)
                    throw RuntimeException("Program link failed: $log")
                }
                return p
            }

            private fun compile(type: Int, src: String): Int {
                val s = GLES20.glCreateShader(type)
                GLES20.glShaderSource(s, src)
                GLES20.glCompileShader(s)
                val status = IntArray(1)
                GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, status, 0)
                if (status[0] == 0) {
                    val log = GLES20.glGetShaderInfoLog(s)
                    GLES20.glDeleteShader(s)
                    throw RuntimeException("Shader compile failed: $log")
                }
                return s
            }

            private const val VERT = """
                attribute vec4 aPosition;
                attribute vec4 aTexCoord;
                uniform mat4 uStMatrix;
                varying vec2 vTexCoord;
                void main() {
                    gl_Position = aPosition;
                    vTexCoord = (uStMatrix * aTexCoord).xy;
                }
            """

            // Standard GPUImage-style 2D lookup (512x512, 64 levels) with blue interpolation.
            private const val FRAG = """
                #extension GL_OES_EGL_image_external : require
                precision highp float;
                varying vec2 vTexCoord;
                uniform samplerExternalOES uCameraTex;
                uniform sampler2D uLutTex;
                uniform float uUseLut;
                uniform float uIntensity;

                vec4 applyLut(vec4 color) {
                    float blueColor = color.b * 63.0;
                    vec2 quad1;
                    quad1.y = floor(floor(blueColor) / 8.0);
                    quad1.x = floor(blueColor) - (quad1.y * 8.0);
                    vec2 quad2;
                    quad2.y = floor(ceil(blueColor) / 8.0);
                    quad2.x = ceil(blueColor) - (quad2.y * 8.0);
                    vec2 texPos1;
                    texPos1.x = (quad1.x * 0.125) + 0.5/512.0 + ((0.125 - 1.0/512.0) * color.r);
                    texPos1.y = (quad1.y * 0.125) + 0.5/512.0 + ((0.125 - 1.0/512.0) * color.g);
                    vec2 texPos2;
                    texPos2.x = (quad2.x * 0.125) + 0.5/512.0 + ((0.125 - 1.0/512.0) * color.r);
                    texPos2.y = (quad2.y * 0.125) + 0.5/512.0 + ((0.125 - 1.0/512.0) * color.g);
                    vec4 newColor1 = texture2D(uLutTex, texPos1);
                    vec4 newColor2 = texture2D(uLutTex, texPos2);
                    vec4 newColor = mix(newColor1, newColor2, fract(blueColor));
                    return vec4(newColor.rgb, color.a);
                }

                void main() {
                    vec4 cam = texture2D(uCameraTex, vTexCoord);
                    if (uUseLut > 0.5) {
                        vec4 graded = applyLut(cam);
                        gl_FragColor = mix(cam, graded, uIntensity);
                    } else {
                        gl_FragColor = cam;
                    }
                }
            """
        }
    }
}
