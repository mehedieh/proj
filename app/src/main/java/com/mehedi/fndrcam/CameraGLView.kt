package com.mehedi.fndrcam

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureFailure
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.MeteringRectangle
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.Image
import android.media.ImageReader
import android.net.Uri
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.AttributeSet
import android.util.Range
import android.util.Size
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Viewfinder + camera engine.
 *  - Live preview graded on the GPU through the selected look (LUT).
 *  - Real stills from an ImageReader at the chosen resolution (incl. max-resolution sensor
 *    mode for 50MP-class sensors), processed at full resolution with the same look.
 *  - Lens switching, EV / manual ISO+shutter, tap-to-focus, pinch zoom, torch, RAW (DNG).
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
        val evStep: Double,
        val zoomMin: Float,
        val zoomMax: Float,
        val flashAvailable: Boolean,
        val rawAvailable: Boolean,
        val rawOn: Boolean
    )

    data class Res(val label: String, val size: Size, val maxRes: Boolean)

    data class CaptureSpec(
        val lookName: String,
        val lutAsset: String?,
        val aspectLong: Int,
        val aspectShort: Int,
        val lensLabel: String,
        val lutStrength: Float = 1f
    )

    private val renderer = LutRenderer(context)

    var onCaps: ((Caps) -> Unit)? = null
        set(value) { field = value; renderer.onCaps = value }
    var onLenses: ((List<String>, Int) -> Unit)? = null
        set(value) { field = value; renderer.onLenses = value }
    var onResolutions: ((List<Res>, Int) -> Unit)? = null
        set(value) { field = value; renderer.onResolutions = value }
    var onCameraError: ((String) -> Unit)? = null
        set(value) { field = value; renderer.onCameraError = value }

    init {
        setEGLContextClientVersion(2)
        // Context is dropped on pause, so onSurfaceCreated always reopens the camera on resume.
        preserveEGLContextOnPause = false
        setRenderer(renderer)
        renderMode = RENDERMODE_CONTINUOUSLY
    }

    fun setFilterIndex(i: Int) = queueEvent { renderer.filterIndex = i }
    fun setLutStrength(s: Float) = queueEvent { renderer.lutStrength = s.coerceIn(0f, 1f) }
    /** Portrait viewfinder shape: short side x long side (e.g. 3 x 4). */
    fun setAspect(shortSide: Int, longSide: Int) = queueEvent { renderer.setAspect(shortSide, longSide) }
    fun setEvSteps(steps: Int) = queueEvent { renderer.setEv(steps) }
    fun setManual(manual: Boolean) = queueEvent { renderer.setManual(manual) }
    fun setIso(iso: Int) = queueEvent { renderer.setIso(iso) }
    fun setExposure(ns: Long) = queueEvent { renderer.setExposure(ns) }
    fun setLens(index: Int) = queueEvent { renderer.selectLens(index) }
    fun setResolution(index: Int) = queueEvent { renderer.selectResolution(index) }
    fun setRaw(on: Boolean) = queueEvent { renderer.setRaw(on) }
    fun setTorch(on: Boolean) = queueEvent { renderer.setTorch(on) }
    fun setZoom(z: Float) = queueEvent { renderer.setZoom(z) }
    fun setDeviceOrientation(deg: Int) = queueEvent { renderer.deviceOrientation = deg }
    /** u, v: tap position normalised to the visible frame (0..1, origin top-left). */
    fun focusAt(u: Float, v: Float) = queueEvent { renderer.focusAt(u, v) }
    fun resetFocus() = queueEvent { renderer.resetFocus() }
    fun takePicture(spec: CaptureSpec, cb: (Uri?, String?) -> Unit) =
        queueEvent { renderer.takePicture(spec, cb) }

    fun onPauseView() { renderer.closeCamera(); onPause() }
    fun onResumeView() { onResume() }

    private class LutRenderer(val context: Context) : Renderer,
        SurfaceTexture.OnFrameAvailableListener {

        var onCaps: ((Caps) -> Unit)? = null
        var onLenses: ((List<String>, Int) -> Unit)? = null
        var onResolutions: ((List<Res>, Int) -> Unit)? = null
        var onCameraError: ((String) -> Unit)? = null

        // ---------- GL ----------
        private var cameraTexId = 0
        private var cameraSurfaceTexture: SurfaceTexture? = null
        private val stMatrix = FloatArray(16)
        @Volatile private var frameAvailable = false

        private val lutAssets = Looks.assets.filterNotNull()
        private val lutTexIds = IntArray(lutAssets.size)
        @Volatile var filterIndex = Looks.DEFAULT
        @Volatile var lutStrength = 1f

        private var program = 0
        private var aPosition = 0
        private var aTexCoord = 0
        private var uStMatrix = 0
        private var uRot = 0
        private var uScale = 0
        private var uCameraTex = 0
        private var uLutTex = 0
        private var uUseLut = 0
        private var uLutStrength = 0

        private var surfaceW = 0
        private var surfaceH = 0
        private var aspectShort = 3
        private var aspectLong = 4
        private var cropX = 0
        private var cropY = 0
        private var cropW = 0
        private var cropH = 0
        // Extra rotation on top of the camera texture's own transform. Camera2 already rotates
        // the preview upright for a phone in its natural (portrait) orientation, so this is 0.
        private var rotationDeg = 0
        private var scaleX = 1f
        private var scaleY = 1f

        private val quadVertices = floatBuf(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
        private val quadTex = floatBuf(floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f))

        // ---------- camera ----------
        private val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        private var chars: CameraCharacteristics? = null
        private var cameraDevice: CameraDevice? = null
        private var session: CameraCaptureSession? = null
        private var previewSurface: Surface? = null
        private var jpegReader: ImageReader? = null
        private var rawReader: ImageReader? = null
        private var bgThread: HandlerThread? = null
        private var bgHandler: Handler? = null
        private val processor = Executors.newSingleThreadExecutor()
        private var previewSize = Size(1440, 1080)
        private var sensorOrientation = 90
        private var activeArray: Rect? = null

        private val lenses = mutableListOf<Pair<String, String>>()
        private var lensIndex = 0
        private var resOptions: List<Res> = emptyList()
        private var resIndex = -1
        private var retriedConfig = false

        // ---------- controls ----------
        @Volatile private var evSteps = 0
        private var evStepSize = 0.5
        @Volatile private var manual = false
        @Volatile private var isoValue = 100
        @Volatile private var exposureNs = 10_000_000L
        private var isoRange: Range<Int>? = null
        private var exposureRange: Range<Long>? = null
        private var manualSupported = false
        @Volatile private var zoom = 1f
        private var zoomMin = 1f
        private var zoomMax = 1f
        private var zoomRatioSupported = false
        @Volatile private var torch = false
        private var flashAvailable = false
        @Volatile private var rawWanted = false
        private var rawAvailable = false
        @Volatile private var focusRegion: MeteringRectangle? = null
        private var afModes = IntArray(0)
        private var maxAfRegions = 0
        private var maxAeRegions = 0
        @Volatile var deviceOrientation = 0

        @Volatile private var job: Job? = null

        // ---------- simple setters ----------
        fun setAspect(shortSide: Int, longSide: Int) {
            aspectShort = shortSide; aspectLong = longSide; recomputeCrop()
        }
        fun setEv(s: Int) { evSteps = s; applyRepeating() }
        fun setManual(m: Boolean) { manual = m; applyRepeating() }
        fun setIso(v: Int) { isoValue = v; if (manual) applyRepeating() }
        fun setExposure(ns: Long) { exposureNs = ns; if (manual) applyRepeating() }
        fun setTorch(on: Boolean) { torch = on; applyRepeating() }
        fun setZoom(z: Float) {
            val maxRes = resOptions.getOrNull(resIndex)?.maxRes == true
            zoom = if (maxRes) 1f else z.coerceIn(zoomMin, zoomMax)
            applyRepeating()
        }
        fun setRaw(on: Boolean) { rawWanted = on; if (lenses.isNotEmpty()) openLens(lensIndex, keepRes = true) }
        fun selectLens(i: Int) { focusRegion = null; zoom = 1f; openLens(i, keepRes = false) }
        fun selectResolution(i: Int) { resIndex = i; openLens(lensIndex, keepRes = true) }

        // ---------- GL lifecycle ----------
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
            uLutStrength = GLES20.glGetUniformLocation(program, "uLutStrength")

            val tex = IntArray(1)
            GLES20.glGenTextures(1, tex, 0)
            cameraTexId = tex[0]
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, cameraTexId)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

            try { cameraSurfaceTexture?.release() } catch (_: Exception) {}
            val st = SurfaceTexture(cameraTexId)
            st.setOnFrameAvailableListener(this)
            cameraSurfaceTexture = st

            for (i in lutAssets.indices) lutTexIds[i] = loadLutTexture(lutAssets[i])

            if (lenses.isEmpty()) enumerateLenses()
            openLens(lensIndex, keepRes = resIndex >= 0)
        }

        override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
            surfaceW = width; surfaceH = height
            recomputeCrop()
            cameraSurfaceTexture?.setDefaultBufferSize(previewSize.width, previewSize.height)
        }

        private fun recomputeCrop() {
            if (surfaceW == 0 || surfaceH == 0) return
            val ra = aspectShort.toFloat() / aspectLong.toFloat() // portrait width / height
            var w = surfaceW
            var h = (w / ra).toInt()
            if (h > surfaceH) { h = surfaceH; w = (h * ra).toInt() }
            cropW = w; cropH = h
            cropX = (surfaceW - w) / 2
            cropY = (surfaceH - h) / 2
            recomputeCover()
        }

        /** The upright preview is portrait when the sensor is mounted sideways (almost every phone). */
        private fun portraitContent() = sensorOrientation % 180 != 0

        private fun recomputeCover() {
            val landscape = previewSize.width.toFloat() / previewSize.height.toFloat()
            val contentAspect = if (portraitContent()) 1f / landscape else landscape
            val regionAspect = if (cropH != 0) cropW.toFloat() / cropH.toFloat() else 1f
            val ratio = contentAspect / regionAspect
            if (ratio > 1f) { scaleX = 1f / ratio; scaleY = 1f } else { scaleX = 1f; scaleY = ratio }
        }

        override fun onDrawFrame(gl: GL10?) {
            val st = cameraSurfaceTexture ?: return
            synchronized(this) {
                if (frameAvailable) {
                    try {
                        st.updateTexImage()
                        st.getTransformMatrix(stMatrix)
                    } catch (_: Exception) {}
                    frameAvailable = false
                }
            }

            GLES20.glViewport(0, 0, surfaceW, surfaceH)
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
            GLES20.glUniform1f(uLutStrength, lutStrength)
            GLES20.glUniformMatrix4fv(uStMatrix, 1, false, stMatrix, 0)
            val rad = Math.toRadians(rotationDeg.toDouble())
            val c = cos(rad).toFloat()
            val s = sin(rad).toFloat()
            GLES20.glUniformMatrix2fv(uRot, 1, false, floatArrayOf(c, s, -s, c), 0)
            GLES20.glUniform2f(uScale, scaleX, scaleY)

            GLES20.glEnableVertexAttribArray(aPosition)
            GLES20.glVertexAttribPointer(aPosition, 2, GLES20.GL_FLOAT, false, 0, quadVertices)
            GLES20.glEnableVertexAttribArray(aTexCoord)
            GLES20.glVertexAttribPointer(aTexCoord, 2, GLES20.GL_FLOAT, false, 0, quadTex)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GLES20.glDisableVertexAttribArray(aPosition)
            GLES20.glDisableVertexAttribArray(aTexCoord)
        }

        override fun onFrameAvailable(st: SurfaceTexture?) { synchronized(this) { frameAvailable = true } }

        // ---------- lenses & resolutions ----------
        private fun ensureBgThread() {
            if (bgThread == null) {
                bgThread = HandlerThread("cam").also { it.start() }
                bgHandler = Handler(bgThread!!.looper)
            }
        }

        private fun equiv35(ch: CameraCharacteristics, focal: Float?): Int {
            val f = focal ?: return 0
            val s = ch.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE) ?: return 0
            val diag = Math.hypot(s.width.toDouble(), s.height.toDouble())
            if (diag <= 0.0) return 0
            return (f * 43.27 / diag).roundToInt() // 35mm-equivalent by diagonal (CIPA)
        }

        /** Discover back-facing cameras, one entry per real focal length, wide to tele. */
        private fun enumerateLenses() {
            data class L(val id: String, val equiv: Int)
            val found = mutableListOf<L>()
            try {
                for (id in manager.cameraIdList) {
                    val ch = manager.getCameraCharacteristics(id)
                    if (ch.get(CameraCharacteristics.LENS_FACING) != CameraCharacteristics.LENS_FACING_BACK) continue
                    val f = ch.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
                    found.add(L(id, equiv35(ch, f)))
                }
            } catch (e: Exception) { e.printStackTrace() }

            val uniq = found.filter { it.equiv > 0 }
                .groupBy { it.equiv }.map { it.value.first() }
                .sortedBy { it.equiv }
                .ifEmpty { found }

            lenses.clear()
            for (l in uniq) lenses.add(l.id to (if (l.equiv > 0) "${l.equiv}MM" else "MAIN"))
            if (lenses.isEmpty()) {
                try { manager.cameraIdList.firstOrNull()?.let { lenses.add(it to "MAIN") } } catch (_: Exception) {}
            }
            // default: the lens closest to a ~24mm main camera
            var best = 0
            var bestD = Int.MAX_VALUE
            for (i in uniq.indices) {
                val d = abs(uniq[i].equiv - 24)
                if (d < bestD) { bestD = d; best = i }
            }
            lensIndex = if (lenses.isEmpty()) 0 else best.coerceIn(0, lenses.size - 1)
            onLenses?.invoke(lenses.map { it.second }, lensIndex)
        }

        private fun mpLabel(s: Size): String {
            val mp = s.width.toLong() * s.height / 1_000_000.0
            return if (mp >= 20) "${mp.roundToInt()}MP"
            else {
                val one = (mp * 10).roundToInt() / 10.0
                if (one % 1.0 == 0.0) "${one.toInt()}MP" else "${one}MP"
            }
        }

        private fun area(s: Size) = s.width.toLong() * s.height

        /** Still sizes for this lens: normal sizes plus the full-resolution sensor mode if offered. */
        private fun buildResOptions(ch: CameraCharacteristics): List<Res> {
            val out = mutableListOf<Res>()
            val map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            val jpeg = map?.getOutputSizes(ImageFormat.JPEG)?.toList() ?: emptyList()
            val biggest = jpeg.maxByOrNull { area(it) }
            if (biggest != null) {
                val aspect = biggest.width.toDouble() / biggest.height
                val sameShape = jpeg.filter { abs(it.width.toDouble() / it.height - aspect) < 0.02 }
                    .sortedByDescending { area(it) }
                val seen = HashSet<String>()
                for (s in sameShape) {
                    if (area(s) < 2_000_000L) continue
                    // skip near-duplicates such as 12.6MP vs 12.5MP
                    if (out.any { abs(area(it.size) - area(s)) * 20 < area(it.size) }) continue
                    val label = mpLabel(s)
                    if (seen.add(label)) out.add(Res(label, s, false))
                    if (out.size >= 3) break
                }
            }
            if (Build.VERSION.SDK_INT >= 31) {
                val caps = ch.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: IntArray(0)
                if (CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_ULTRA_HIGH_RESOLUTION_SENSOR in caps) {
                    val maxMap = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION)
                    val big = maxMap?.getOutputSizes(ImageFormat.JPEG)?.maxByOrNull { area(it) }
                    if (big != null && (biggest == null || area(big) > area(biggest) * 3 / 2)) {
                        out.add(Res(mpLabel(big), big, true))
                    }
                }
            }
            return out.sortedByDescending { area(it.size) }
        }

        /** Default like an iPhone: the normal-mode size nearest 12MP (binned = cleaner, faster). */
        private fun defaultResIndex(list: List<Res>): Int {
            var best = -1
            var bestD = Long.MAX_VALUE
            for (i in list.indices) {
                if (list[i].maxRes) continue
                val d = abs(area(list[i].size) - 12_000_000L)
                if (d < bestD) { bestD = d; best = i }
            }
            return if (best >= 0) best else 0
        }

        private fun choosePreview(sizes: Array<Size>, aspect: Double): Size {
            val match = sizes.filter {
                max(it.width, it.height) <= 1920 && abs(it.width.toDouble() / it.height - aspect) < 0.02
            }
            return match.maxByOrNull { area(it) }
                ?: sizes.filter { max(it.width, it.height) <= 1920 }.maxByOrNull { area(it) }
                ?: sizes[0]
        }

        // ---------- open / session ----------
        private fun openLens(index: Int, keepRes: Boolean) {
            if (lenses.isEmpty()) return
            ensureBgThread()
            closeCaptureSession()
            lensIndex = index.coerceIn(0, lenses.size - 1)
            val id = lenses[lensIndex].first
            try {
                val ch = manager.getCameraCharacteristics(id)
                chars = ch
                sensorOrientation = ch.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
                activeArray = ch.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)

                val caps = ch.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: IntArray(0)
                manualSupported = CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR in caps
                isoRange = ch.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
                exposureRange = ch.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
                val evRange = ch.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
                val evStep = ch.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)
                evStepSize = if (evStep != null) evStep.numerator.toDouble() / evStep.denominator else 0.5
                isoValue = isoRange?.lower?.coerceAtLeast(100) ?: 100
                afModes = ch.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES) ?: IntArray(0)
                maxAfRegions = ch.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF) ?: 0
                maxAeRegions = ch.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AE) ?: 0
                flashAvailable = ch.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true

                zoomRatioSupported = false
                if (Build.VERSION.SDK_INT >= 30) {
                    ch.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)?.let { r ->
                        zoomRatioSupported = true
                        zoomMin = max(1f, r.lower)
                        zoomMax = max(zoomMin, r.upper)
                    }
                }
                if (!zoomRatioSupported) {
                    zoomMin = 1f
                    zoomMax = max(1f, ch.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 1f)
                }

                resOptions = buildResOptions(ch)
                if (!keepRes || resIndex !in resOptions.indices) resIndex = defaultResIndex(resOptions)
                val res = resOptions.getOrNull(resIndex)
                val maxRes = res?.maxRes == true
                zoom = if (maxRes) 1f else zoom.coerceIn(zoomMin, zoomMax)

                val map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                val rawSizes = map?.getOutputSizes(ImageFormat.RAW_SENSOR)
                rawAvailable = CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_RAW in caps &&
                    rawSizes != null && rawSizes.isNotEmpty()
                val rawOn = rawWanted && rawAvailable && !maxRes

                onCaps?.invoke(
                    Caps(
                        manualSupported, isoRange, exposureRange,
                        evRange?.lower ?: 0, evRange?.upper ?: 0, evStepSize,
                        zoomMin, if (maxRes) 1f else zoomMax,
                        flashAvailable, rawAvailable && !maxRes, rawOn
                    )
                )
                onResolutions?.invoke(resOptions, resIndex)

                if (res != null) {
                    jpegReader = ImageReader.newInstance(res.size.width, res.size.height, ImageFormat.JPEG, 2).also {
                        it.setOnImageAvailableListener({ r -> onJpegAvailable(r) }, bgHandler)
                    }
                }
                if (rawOn && rawSizes != null) {
                    val rs = rawSizes.maxByOrNull { area(it) }
                    if (rs != null) {
                        rawReader = ImageReader.newInstance(rs.width, rs.height, ImageFormat.RAW_SENSOR, 2).also {
                            it.setOnImageAvailableListener({ r -> onRawAvailable(r) }, bgHandler)
                        }
                    }
                }

                // preview with the same shape as the still, so the frame you see is the frame you get
                val capAspect = res?.let { it.size.width.toDouble() / it.size.height } ?: (4.0 / 3.0)
                map?.getOutputSizes(SurfaceTexture::class.java)?.let {
                    if (it.isNotEmpty()) previewSize = choosePreview(it, capAspect)
                }
                cameraSurfaceTexture?.setDefaultBufferSize(previewSize.width, previewSize.height)
                recomputeCrop()

                if (context.checkSelfPermission(android.Manifest.permission.CAMERA)
                    != PackageManager.PERMISSION_GRANTED) return

                manager.openCamera(id, object : CameraDevice.StateCallback() {
                    override fun onOpened(device: CameraDevice) {
                        cameraDevice = device
                        startSession(device, maxRes)
                    }
                    override fun onDisconnected(device: CameraDevice) {
                        device.close()
                        if (cameraDevice === device) cameraDevice = null
                    }
                    override fun onError(device: CameraDevice, error: Int) {
                        device.close()
                        if (cameraDevice === device) cameraDevice = null
                        onCameraError?.invoke("Camera error ($error)")
                    }
                }, bgHandler)
            } catch (e: Exception) {
                e.printStackTrace()
                onCameraError?.invoke("Could not open camera")
            }
        }

        private fun startSession(device: CameraDevice, maxRes: Boolean) {
            val st = cameraSurfaceTexture ?: return
            try {
                val surface = Surface(st)
                previewSurface = surface
                val outs = mutableListOf(OutputConfiguration(surface))
                jpegReader?.let { rd ->
                    val oc = OutputConfiguration(rd.surface)
                    if (maxRes && Build.VERSION.SDK_INT >= 31) {
                        oc.addSensorPixelModeUsed(CameraMetadata.SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION)
                    }
                    outs.add(oc)
                }
                rawReader?.let { outs.add(OutputConfiguration(it.surface)) }

                val exec = Executor { r -> bgHandler?.post(r) }
                val cfg = SessionConfiguration(
                    SessionConfiguration.SESSION_REGULAR, outs, exec,
                    object : CameraCaptureSession.StateCallback() {
                        override fun onConfigured(s: CameraCaptureSession) {
                            session = s
                            retriedConfig = false
                            applyRepeating()
                        }
                        override fun onConfigureFailed(s: CameraCaptureSession) {
                            if (!retriedConfig) {
                                // e.g. RAW + this resolution isn't a supported combination: fall back once
                                retriedConfig = true
                                rawWanted = false
                                resIndex = defaultResIndex(resOptions)
                                onCameraError?.invoke("That mode isn't supported on this lens, switched back")
                                bgHandler?.post { openLens(lensIndex, keepRes = true) }
                            } else {
                                onCameraError?.invoke("Camera configuration failed")
                            }
                        }
                    }
                )
                device.createCaptureSession(cfg)
            } catch (e: Exception) {
                e.printStackTrace()
                onCameraError?.invoke("Camera session error")
            }
        }

        private fun closeCaptureSession() {
            try { session?.close() } catch (_: Exception) {}
            try { cameraDevice?.close() } catch (_: Exception) {}
            try { previewSurface?.release() } catch (_: Exception) {}
            try { jpegReader?.close() } catch (_: Exception) {}
            try { rawReader?.close() } catch (_: Exception) {}
            session = null; cameraDevice = null; previewSurface = null
            jpegReader = null; rawReader = null
        }

        fun closeCamera() {
            job?.let { if (!it.isStarted()) it.fail("Camera closed before the photo was taken") }
            closeCaptureSession()
            bgThread?.quitSafely()
            bgThread = null
            bgHandler = null
        }

        // ---------- requests ----------
        private fun pickMode(avail: IntArray?, want: Int): Int? =
            if (avail != null && want in avail) want else null

        private fun jpegOrientation(): Int = (sensorOrientation + deviceOrientation) % 360

        private fun cropForZoom(): Rect? {
            val a = activeArray ?: return null
            val w = (a.width() / zoom).toInt()
            val h = (a.height() / zoom).toInt()
            val l = (a.width() - w) / 2
            val t = (a.height() - h) / 2
            return Rect(l, t, l + w, t + h)
        }

        private fun applyCommon(b: CaptureRequest.Builder, still: Boolean) {
            val ch = chars
            if (manual && manualSupported) {
                b.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
                isoRange?.let { b.set(CaptureRequest.SENSOR_SENSITIVITY, isoValue.coerceIn(it.lower, it.upper)) }
                val exp = exposureRange?.let { exposureNs.coerceIn(it.lower, it.upper) } ?: exposureNs
                b.set(CaptureRequest.SENSOR_EXPOSURE_TIME, exp)
                var fd = max(exp, 33_333_333L)
                ch?.get(CameraCharacteristics.SENSOR_INFO_MAX_FRAME_DURATION)?.let { fd = min(fd, it) }
                b.set(CaptureRequest.SENSOR_FRAME_DURATION, fd)
            } else {
                b.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                b.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, evSteps)
            }

            val region = focusRegion
            if (region != null && CaptureRequest.CONTROL_AF_MODE_AUTO in afModes) {
                b.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_AUTO)
                if (maxAfRegions > 0) b.set(CaptureRequest.CONTROL_AF_REGIONS, arrayOf(region))
                if (maxAeRegions > 0 && !(manual && manualSupported)) {
                    b.set(CaptureRequest.CONTROL_AE_REGIONS, arrayOf(region))
                }
            } else if (CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE in afModes) {
                b.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
            }

            ch?.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)?.let {
                if (CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON in it) {
                    b.set(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON)
                }
            }

            val maxResStill = still && resOptions.getOrNull(resIndex)?.maxRes == true
            if (!maxResStill) {
                if (zoomRatioSupported && Build.VERSION.SDK_INT >= 30) {
                    b.set(CaptureRequest.CONTROL_ZOOM_RATIO, zoom)
                } else if (zoom > 1.01f) {
                    cropForZoom()?.let { b.set(CaptureRequest.SCALER_CROP_REGION, it) }
                }
            }

            if (flashAvailable) {
                b.set(
                    CaptureRequest.FLASH_MODE,
                    if (torch) CaptureRequest.FLASH_MODE_TORCH else CaptureRequest.FLASH_MODE_OFF
                )
            }

            if (still) {
                // the ISP's best-quality path for stills: real noise reduction, natural sharpening
                pickMode(ch?.get(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES),
                    CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY)?.let { b.set(CaptureRequest.NOISE_REDUCTION_MODE, it) }
                pickMode(ch?.get(CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES),
                    CameraMetadata.EDGE_MODE_HIGH_QUALITY)?.let { b.set(CaptureRequest.EDGE_MODE, it) }
                pickMode(ch?.get(CameraCharacteristics.COLOR_CORRECTION_AVAILABLE_ABERRATION_MODES),
                    CameraMetadata.COLOR_CORRECTION_ABERRATION_MODE_HIGH_QUALITY)?.let { b.set(CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE, it) }
                pickMode(ch?.get(CameraCharacteristics.TONEMAP_AVAILABLE_TONE_MAP_MODES),
                    CameraMetadata.TONEMAP_MODE_HIGH_QUALITY)?.let { b.set(CaptureRequest.TONEMAP_MODE, it) }
                pickMode(ch?.get(CameraCharacteristics.SHADING_AVAILABLE_MODES),
                    CameraMetadata.SHADING_MODE_HIGH_QUALITY)?.let { b.set(CaptureRequest.SHADING_MODE, it) }
                pickMode(ch?.get(CameraCharacteristics.HOT_PIXEL_AVAILABLE_HOT_PIXEL_MODES),
                    CameraMetadata.HOT_PIXEL_MODE_HIGH_QUALITY)?.let { b.set(CaptureRequest.HOT_PIXEL_MODE, it) }
                b.set(CaptureRequest.JPEG_QUALITY, 100.toByte())
                b.set(CaptureRequest.JPEG_ORIENTATION, jpegOrientation())
            }
        }

        private fun applyRepeating() {
            val device = cameraDevice ?: return
            val s = session ?: return
            val surface = previewSurface ?: return
            try {
                val b = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                b.addTarget(surface)
                applyCommon(b, still = false)
                s.setRepeatingRequest(b.build(), null, bgHandler)
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }

        // ---------- focus ----------
        fun focusAt(u: Float, v: Float) {
            val a = activeArray ?: return
            val device = cameraDevice ?: return
            val s = session ?: return
            val surface = previewSurface ?: return

            // what is on screen is a centre crop of the frame; undo that first
            val contentAspect = if (portraitContent())
                previewSize.height.toFloat() / previewSize.width else previewSize.width.toFloat() / previewSize.height
            val regionAspect = if (cropH > 0) cropW.toFloat() / cropH else contentAspect
            var fu = 1f
            var fv = 1f
            if (contentAspect > regionAspect) fu = regionAspect / contentAspect else fv = contentAspect / regionAspect
            val uu = 0.5f + (u - 0.5f) * fu
            val vv = 0.5f + (v - 0.5f) * fv

            // portrait screen -> sensor coordinates for a back camera
            val sx: Float
            val sy: Float
            when (sensorOrientation) {
                90 -> { sx = vv; sy = 1f - uu }
                270 -> { sx = 1f - vv; sy = uu }
                180 -> { sx = 1f - uu; sy = 1f - vv }
                else -> { sx = uu; sy = vv }
            }
            val zx = 0.5f + (sx - 0.5f) / zoom
            val zy = 0.5f + (sy - 0.5f) / zoom
            val size = (min(a.width(), a.height()) * 0.12f / zoom).toInt().coerceAtLeast(64)
            val cx = (zx * a.width()).toInt()
            val cy = (zy * a.height()).toInt()
            val l = (cx - size / 2).coerceIn(0, max(0, a.width() - size))
            val t = (cy - size / 2).coerceIn(0, max(0, a.height() - size))
            focusRegion = MeteringRectangle(l, t, size, size, MeteringRectangle.METERING_WEIGHT_MAX - 1)

            try {
                applyRepeating()
                val b = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                b.addTarget(surface)
                applyCommon(b, still = false)
                b.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_START)
                s.capture(b.build(), null, bgHandler)
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }

        fun resetFocus() {
            focusRegion = null
            val device = cameraDevice ?: return
            val s = session ?: return
            val surface = previewSurface ?: return
            try {
                val b = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                b.addTarget(surface)
                applyCommon(b, still = false)
                b.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_CANCEL)
                s.capture(b.build(), null, bgHandler)
                applyRepeating()
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }

        // ---------- still capture ----------
        private inner class Job(
            val spec: CaptureSpec,
            val cb: (Uri?, String?) -> Unit,
            val wantRaw: Boolean,
            val jpegOrient: Int,
            val shotChars: CameraCharacteristics,
            val evBias: Double?
        ) {
            var jpeg: ByteArray? = null
            var raw: Image? = null
            var result: TotalCaptureResult? = null
            private var started = false
            private var finished = false

            @Synchronized fun isStarted() = started

            @Synchronized fun tryStart() {
                if (started || finished) return
                val bytes = jpeg ?: return
                val res = result ?: return
                if (wantRaw && raw == null) return
                started = true
                processor.execute { process(bytes, res) }
            }

            @Synchronized fun fail(msg: String) {
                if (finished) return
                finished = true
                try { raw?.close() } catch (_: Exception) {}
                if (job === this) job = null
                cb(null, msg)
            }

            private fun process(bytes: ByteArray, r: TotalCaptureResult) {
                var uri: Uri? = null
                var err: String? = null
                val name = PhotoProcessor.newBaseName()
                try {
                    val lut = spec.lutAsset?.let { LutTable.load(context, it) }
                    val bmp = PhotoProcessor.render(
                        bytes, PhotoProcessor.exifRotation(bytes), spec.aspectLong, spec.aspectShort, lut, spec.lutStrength
                    )
                    val focal = r.get(CaptureResult.LENS_FOCAL_LENGTH)
                    val meta = PhotoProcessor.Meta(
                        iso = r.get(CaptureResult.SENSOR_SENSITIVITY),
                        exposureNs = r.get(CaptureResult.SENSOR_EXPOSURE_TIME),
                        fNumber = r.get(CaptureResult.LENS_APERTURE),
                        focalMm = focal,
                        focal35 = equiv35(shotChars, focal),
                        evBias = evBias,
                        look = spec.lookName,
                        lensLabel = spec.lensLabel
                    )
                    uri = PhotoProcessor.saveJpeg(context, bmp, meta, name)
                    bmp.recycle()
                    if (uri == null) err = "Could not save the photo"
                } catch (e: OutOfMemoryError) {
                    err = "Not enough memory for this resolution"
                } catch (e: Exception) {
                    e.printStackTrace()
                    err = "Processing failed"
                }
                raw?.let { img ->
                    try {
                        PhotoProcessor.saveDng(
                            context, shotChars, r, img, PhotoProcessor.exifOrientationFor(jpegOrient), name
                        )
                    } catch (e: Exception) {
                        e.printStackTrace()
                    } finally {
                        try { img.close() } catch (_: Exception) {}
                    }
                }
                synchronized(this) { finished = true }
                if (job === this) job = null
                cb(uri, err)
            }
        }

        fun takePicture(spec: CaptureSpec, cb: (Uri?, String?) -> Unit) {
            val device = cameraDevice
            val s = session
            val rd = jpegReader
            val ch = chars
            if (device == null || s == null || rd == null || ch == null) { cb(null, "Camera not ready"); return }
            if (job != null) { cb(null, "Still saving the last photo"); return }

            val maxRes = resOptions.getOrNull(resIndex)?.maxRes == true
            val rr = rawReader
            val wantRaw = rr != null && !maxRes
            val evBias = if (manual && manualSupported) null else evSteps * evStepSize
            val j = Job(spec, cb, wantRaw, jpegOrientation(), ch, evBias)
            job = j
            try {
                val b = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE)
                b.addTarget(rd.surface)
                if (wantRaw && rr != null) b.addTarget(rr.surface)
                applyCommon(b, still = true)
                if (maxRes && Build.VERSION.SDK_INT >= 31) {
                    b.set(CaptureRequest.SENSOR_PIXEL_MODE, CameraMetadata.SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION)
                }
                s.capture(b.build(), object : CameraCaptureSession.CaptureCallback() {
                    override fun onCaptureCompleted(
                        session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult
                    ) {
                        j.result = result
                        j.tryStart()
                    }
                    override fun onCaptureFailed(
                        session: CameraCaptureSession, request: CaptureRequest, failure: CaptureFailure
                    ) {
                        j.fail("Capture failed")
                    }
                }, bgHandler)
            } catch (e: Exception) {
                e.printStackTrace()
                j.fail("Capture error")
            }
        }

        private fun onJpegAvailable(r: ImageReader) {
            val img = try { r.acquireNextImage() } catch (e: Exception) { null } ?: return
            val bytes = try {
                val buf = img.planes[0].buffer
                ByteArray(buf.remaining()).also { buf.get(it) }
            } catch (e: Exception) {
                null
            } finally {
                img.close()
            }
            val j = job ?: return
            if (bytes == null) { j.fail("Could not read the photo"); return }
            j.jpeg = bytes
            j.tryStart()
        }

        private fun onRawAvailable(r: ImageReader) {
            val img = try { r.acquireNextImage() } catch (e: Exception) { null } ?: return
            val j = job
            if (j == null || !j.wantRaw) { img.close(); return }
            j.raw = img
            j.tryStart()
        }

        // ---------- GL helpers ----------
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
                    // Crop (cover-scale) in screen space, then let the camera's own
                    // transform map it onto the texture: that transform already includes
                    // the sensor rotation and the OES flip.
                    vec2 uv = aTexCoord - vec2(0.5);
                    uv = uRot * uv;
                    uv = uv * uScale;
                    uv = uv + vec2(0.5);
                    vTexCoord = (uStMatrix * vec4(uv, 0.0, 1.0)).xy;
                }
            """

            private const val FRAG = """
                #extension GL_OES_EGL_image_external : require
                precision highp float;
                varying vec2 vTexCoord;
                uniform samplerExternalOES uCameraTex;
                uniform sampler2D uLutTex;
                uniform float uUseLut;
                uniform float uLutStrength;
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
                    vec4 graded = (uUseLut > 0.5) ? applyLut(cam) : cam;
                    gl_FragColor = mix(cam, graded, uLutStrength);
                }
            """
        }
    }
}
