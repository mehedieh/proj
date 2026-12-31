package com.mehedi.fndrcam

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Matrix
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
import android.hardware.camera2.params.ColorSpaceTransform
import android.hardware.camera2.params.MeteringRectangle
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.RggbChannelVector
import android.hardware.camera2.params.SessionConfiguration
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
import java.util.concurrent.atomic.AtomicInteger
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Viewfinder + camera engine.
 *  - Live preview graded on the GPU through the selected look (built-in or imported .cube LUT),
 *    with adjustable strength, focus peaking and zebra stripes.
 *  - One zoom control across every back lens: picks the best lens for the zoom factor and
 *    uses the camera's own zoom ratio in between (smooth on phones with a logical multi-camera).
 *  - Exposure: auto + EV, ISO priority, shutter priority (software metering loop) or full manual.
 *  - Manual white balance (Kelvin + tint), manual focus, AE/AF lock, flash (auto/on/torch).
 *  - Stills are captured into a queue: the next photo can be taken while earlier ones develop.
 */
class CameraGLView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : GLSurfaceView(context, attrs) {

    data class Caps(
        val front: Boolean,
        val manualSupported: Boolean,
        val isoRange: Range<Int>?,
        val exposureRange: Range<Long>?,
        val evMin: Int,
        val evMax: Int,
        val evStep: Double,
        val flashAvailable: Boolean,
        val rawAvailable: Boolean,
        val rawOn: Boolean,
        /** Android 14+ and this lens lists JPEG_R at the current still size. */
        val ultraHdrAvailable: Boolean = false,
        val ultraHdrOn: Boolean = false,
        val wbManual: Boolean,
        val awbModes: IntArray = IntArray(0),
        val focusManual: Boolean,
        val minFocusDiopters: Float,
        val hasFront: Boolean
    )

    /**
     * @param slow a "high resolution" size: listed by the phone outside its normal sizes because it
     *   can't stream at 20 fps. Fine for photos; the first size dropped if the phone refuses it.
     */
    data class Res(val label: String, val size: Size, val maxRes: Boolean, val slow: Boolean = false)

    data class ZoomInfo(val min: Float, val max: Float, val stops: List<Float>, val current: Float, val lensLabel: String)

    /** Live values reported by the camera (what auto is actually doing). */
    data class Meter(val iso: Int?, val exposureNs: Long?, val focusDiopters: Float?, val afState: Int?, val fNumber: Float? = null)

    data class CaptureSpec(
        val lookName: String,
        val lutSource: String?,
        val fx: FxParams,
        val aspectLong: Int,
        val aspectShort: Int,
        /** Also save the camera's untouched JPEG (Pictures/CKMRA/Originals) when the look changes pixels. */
        val keepOriginal: Boolean = true,
        /** Set while a multiple exposure is running: the frame joins it instead of being saved alone. */
        val multi: MultiExposure? = null
    )

    enum class Flash { OFF, AUTO, ON, TORCH }

    private val renderer = Engine(context)

    var onCaps: ((Caps) -> Unit)? = null
        set(value) { field = value; renderer.onCaps = value }
    var onResolutions: ((List<Res>, Int) -> Unit)? = null
        set(value) { field = value; renderer.onResolutions = value }
    var onZoom: ((ZoomInfo) -> Unit)? = null
        set(value) { field = value; renderer.onZoom = value }
    var onCameraError: ((String) -> Unit)? = null
        set(value) { field = value; renderer.onCameraError = value }
    var onMeter: ((Meter) -> Unit)? = null
        set(value) { field = value; renderer.onMeter = value }
    /** 64-bin luma histogram of the graded preview, and the light-meter offset in EV. */
    var onHistogram: ((IntArray, Float) -> Unit)? = null
        set(value) { field = value; renderer.onHistogram = value }
    var onThumb: ((Bitmap) -> Unit)? = null
        set(value) { field = value; renderer.onThumb = value }

    init {
        // softNrChip / effectiveNoiseMode are defined below; resolved lazily on first use
        post { renderer.nrMode = effectiveNoiseMode() }
        setEGLContextClientVersion(2)
        // Context is dropped on pause, so onSurfaceCreated always reopens the camera on resume.
        preserveEGLContextOnPause = false
        setRenderer(renderer)
        renderMode = RENDERMODE_CONTINUOUSLY
    }

    fun setLook(source: String?) = queueEvent { renderer.lookSource = source }
    /** Look strength + film effects; applied live to the preview. */
    fun setFx(fx: FxParams) = queueEvent { renderer.fx = fx }
    fun forgetLut(source: String) = queueEvent { renderer.forgetLut(source) }
    /** Portrait viewfinder shape: short side x long side (e.g. 3 x 4). */
    fun setAspect(shortSide: Int, longSide: Int) = queueEvent { renderer.setAspect(shortSide, longSide) }
    fun setEvSteps(steps: Int) = queueEvent { renderer.setEv(steps) }

    /**
     * Noise reduction for photos: 0 auto, 1 high, 2 low, 3 off.
     * "High" is the chip's strongest single-frame NR: fine on Qualcomm / Tensor, but on MediaTek and
     * Exynos it smears fine texture into a "watercolour" look, so Auto uses Low there.
     */
    var noiseMode = 0
        set(v) { field = v; renderer.nrMode = effectiveNoiseMode() }

    /** Phones whose high-quality noise reduction is known to smear detail. */
    val softNrChip: Boolean by lazy {
        val soc = if (Build.VERSION.SDK_INT >= 31) (Build.SOC_MANUFACTURER + " " + Build.SOC_MODEL) else ""
        val hw = (Build.HARDWARE + " " + Build.BOARD + " " + soc).lowercase(java.util.Locale.US)
        hw.contains("mediatek") || hw.contains("mt6") || hw.contains("mt8") || hw.contains("exynos") ||
            hw.contains("s5e") || hw.contains("universal") || hw.contains("unisoc") || hw.contains("ums")
    }

    /** The mode actually used (Auto resolved). */
    /**
     * AUTO = LOW (minimal noise reduction, light edge mode) on every phone: the camera's
     * HIGH_QUALITY mode smooths texture and sharpens edges, which counts as processing the user
     * didn't ask for. HIGH stays available as an explicit choice. [softNrChip] phones are the ones
     * where HIGH is worst (painted "watercolour" look), and the toast warns about it there.
     */
    fun effectiveNoiseMode(): Int = if (noiseMode != 0) noiseMode else 2
    /** null = auto. */
    fun setIsoManual(iso: Int?) = queueEvent { renderer.setIsoManual(iso) }
    /** null = auto. */
    fun setShutterManual(ns: Long?) = queueEvent { renderer.setShutterManual(ns) }
    /** kelvin null = auto white balance. */
    fun setWhiteBalance(kelvin: Int?, tint: Int) = queueEvent { renderer.setWb(kelvin, tint) }
    /** AWB preset mode (CameraMetadata.CONTROL_AWB_MODE_*), null = Kelvin/tint or auto. */
    fun setWbPreset(mode: Int?) = queueEvent { renderer.setWbPreset(mode) }
    /** pos: 0 = infinity .. 1 = closest; null = autofocus. */
    fun setManualFocus(pos: Float?) = queueEvent { renderer.setManualFocus(pos) }
    fun setZoomFactor(f: Float, settle: Boolean) = queueEvent { renderer.setZoomFactor(f, settle) }
    fun setFront(front: Boolean) = queueEvent { renderer.setFront(front) }
    fun setResolution(index: Int) = queueEvent { renderer.selectResolution(index) }
    fun setRaw(on: Boolean) = queueEvent { renderer.setRaw(on) }
    fun setUltraHdr(on: Boolean) = queueEvent { renderer.setUltraHdr(on) }
    /** Startup preference: applied when the camera opens, without reopening it. */
    fun preferUltraHdr(on: Boolean) { renderer.ultraHdrWanted = on }

    /**
     * Multiple exposure: [ghost] is the upright blend of the frames shot so far (null = none).
     * The preview then shows that blend combined with the live image using the same mode, so the
     * next exposure can be lined up exactly as it will come out.
     */
    fun setGhost(ghost: Bitmap?, params: MeParams, frames: Int) = queueEvent { renderer.setGhost(ghost, params, frames) }
    fun setFlash(mode: Flash) = queueEvent { renderer.setFlash(mode) }
    fun setPeaking(on: Boolean) = queueEvent { renderer.peaking = on }
    fun setZebra(on: Boolean) = queueEvent { renderer.zebra = on }
    fun setDeviceOrientation(deg: Int) = queueEvent { renderer.deviceOrientation = deg }
    /** u, v: tap position normalised to the visible frame (0..1, origin top-left). */
    fun focusAt(u: Float, v: Float, lock: Boolean) = queueEvent { renderer.focusAt(u, v, lock) }
    fun resetFocus() = queueEvent { renderer.resetFocus() }
    /** Grabs a small ungraded frame of the viewfinder (for look previews), delivered via onThumb. */
    fun requestThumb() = queueEvent { renderer.thumbRequested = true }
    fun takePicture(spec: CaptureSpec, onCaptured: () -> Unit, onSaved: (Uri?, String?) -> Unit) =
        queueEvent { renderer.takePicture(spec, onCaptured, onSaved) }

    fun onPauseView() { renderer.closeCamera(); onPause() }
    fun onResumeView() { onResume() }

    private class Engine(val context: Context) : Renderer, SurfaceTexture.OnFrameAvailableListener {
        /** Resolved noise-reduction mode for stills: 1 high, 2 low, 3 off (set by CameraGLView.noiseMode). */
        @Volatile var nrMode = 1

        var onCaps: ((Caps) -> Unit)? = null
        var onResolutions: ((List<Res>, Int) -> Unit)? = null
        var onZoom: ((ZoomInfo) -> Unit)? = null
        var onCameraError: ((String) -> Unit)? = null
        var onMeter: ((Meter) -> Unit)? = null
        var onHistogram: ((IntArray, Float) -> Unit)? = null
        var onThumb: ((Bitmap) -> Unit)? = null

        // ---------- GL ----------
        private var cameraTexId = 0
        private var cameraSurfaceTexture: SurfaceTexture? = null
        private val stMatrix = FloatArray(16)
        @Volatile private var frameAvailable = false

        private val lutTex = HashMap<String, Int>()
        @Volatile var lookSource: String? = "asset:natural_lut.png"
        @Volatile var fx = FxParams()
        @Volatile var peaking = false
        @Volatile var zebra = false
        @Volatile var thumbRequested = false

        private var program = 0
        private var aPosition = 0
        private var aTexCoord = 0
        private var uStMatrix = 0
        private var uScale = 0
        private var uCameraTex = 0
        private var uLutTex = 0
        private var uUseLut = 0
        private var uLutMix = 0
        private var uPeak = 0
        private var uZebra = 0
        private var uTexel = 0
        private var uFx1 = 0
        private var uFx2 = 0
        private var uSeed = 0
        private var uBlurTex = 0
        private var uNoiseN = 0
        private var uNoiseL = 0
        private var uGhostTex = 0
        private var uGhostP = 0
        private var uGhostRect = 0
        private var uMeP = 0
        private var ghostParams = MeParams()
        private var ghostTex = 0
        private var ghostBmp: Bitmap? = null
        private var ghostDirty = false
        private var ghostMode = 0
        private var ghostFrames = 0

        // blur passes for diffusion / bloom / halation: quarter-size ping-pong targets
        private var blurProgram = 0
        private var bPos = 0
        private var bTex = 0
        private var bStep = 0
        private var bSrc = 0
        private val fboIds = IntArray(2)
        private val fboTex = IntArray(2)
        private var fboW = 0
        private var fboH = 0
        private var fboOk = false
        // Liquid Glass: separate quarter-res scene blur + SDF region pass (screen only)
        private var glassProgram = 0
        private var gPos = 0
        private var gTex = 0
        private var gScene = 0
        private var gSurface = 0
        private var gCrop = 0
        private var gRegion = 0
        private var gParams = 0 // radius, press, amber, ambient
        private val glassFboIds = IntArray(2)
        private val glassFboTex = IntArray(2)
        private var glassFboW = 0
        private var glassFboH = 0
        private var glassFboOk = false
        private var noiseNearest = 0
        private var noiseLinear = 0
        private val seedRnd = java.util.Random()

        private var surfaceW = 0
        private var surfaceH = 0
        private var aspectShort = 3
        private var aspectLong = 4
        private var cropX = 0
        private var cropY = 0
        private var cropW = 0
        private var cropH = 0
        private var scaleX = 1f
        private var scaleY = 1f

        private val quadVertices = floatBuf(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
        private val quadTex = floatBuf(floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f))

        // metering read-back (small graded copy of the frame)
        private val meterSize = 64
        private val meterBuf: ByteBuffer = ByteBuffer.allocateDirect(64 * 64 * 4).order(ByteOrder.nativeOrder())
        private val hist = IntArray(64)
        private var frameNo = 0L

        // ---------- camera ----------
        private val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        private var chars: CameraCharacteristics? = null
        @Volatile private var cameraDevice: CameraDevice? = null
        @Volatile private var session: CameraCaptureSession? = null
        @Volatile private var previewSurface: Surface? = null
        @Volatile private var jpegReader: ImageReader? = null
        @Volatile private var rawReader: ImageReader? = null
        private var bgThread: HandlerThread? = null
        @Volatile private var bgHandler: Handler? = null
        private val processor = Executors.newSingleThreadExecutor()
        private var previewSize = Size(1440, 1080)
        private var sensorOrientation = 90
        private var activeArray: Rect? = null

        /**
         * @param physicalOf for a lens that only exists inside a logical multi-camera (many phones
         *   hide the telephoto this way): the logical id that is opened, streaming from [id].
         */
        private class Lens(val id: String, val equiv: Int, val zrLo: Float, val zrHi: Float, val ratioApi: Boolean,
                           val physicalOf: String? = null) {
            val openId: String get() = physicalOf ?: id
            var factor = 1f
            val label: String get() = if (equiv > 0) "${equiv}MM" else "MAIN"
        }
        private val backLenses = mutableListOf<Lens>()
        private val frontLenses = mutableListOf<Lens>()
        private var defaultBack = 0
        @Volatile private var front = false
        private var lensIndex = 0
        private var pendingRatio: Float? = null
        private var resOptions: List<Res> = emptyList()
        private var resIndex = -1
        private var configLevel = 0   // 0 normal, 1 no RAW + default size, 2 safe mode (small streams)
        private var openRetries = 0

        // ---------- controls ----------
        @Volatile private var evSteps = 0
        private var evStepSize = 0.5
        @Volatile private var isoManual: Int? = null
        @Volatile private var shutterManual: Long? = null
        @Volatile private var curIso = 100
        @Volatile private var curExp = 10_000_000L
        private var isoRange: Range<Int>? = null
        private var exposureRange: Range<Long>? = null
        private var manualSupported = false
        @Volatile private var zoom = 1f
        private var zoomMin = 1f
        private var zoomMax = 1f
        private var zoomRatioSupported = false
        @Volatile private var flash = Flash.OFF
        private var flashAvailable = false
        private var aeModes = IntArray(0)
        @Volatile private var rawWanted = false
        @Volatile var ultraHdrWanted = false
        /** Set when this lens refused a JPEG_R session; cleared when the lens or setting changes. */
        private var ultraHdrBlocked = false
        private var usingJpegR = false
        private var rawAvailable = false
        @Volatile private var focusRegion: MeteringRectangle? = null
        @Volatile private var aeLock = false
        private var afModes = IntArray(0)
        private var maxAfRegions = 0
        private var maxAeRegions = 0
        @Volatile private var wbKelvin: Int? = null
        @Volatile private var wbTint = 0
        @Volatile private var wbPreset: Int? = null
        private var awbModes = IntArray(0)
        private var wbManualOk = false
        @Volatile private var focusPos: Float? = null
        private var minFocus = 0f
        @Volatile var deviceOrientation = 0

        // last values metered by the camera's own auto exposure / white balance
        @Volatile private var meterIso = 0
        @Volatile private var meterExp = 0L

        // priority-mode exposure loop (ISO or shutter fixed, the other one solved by the app)
        @Volatile private var resultIso = 0
        @Volatile private var resultExp = 0L
        private var pendingIso = 0
        private var pendingExp = 0L
        private var pendingFrame = -1L
        private var landedFrame = -1L
        private var aeHunting = false
        @Volatile private var awbTransform: ColorSpaceTransform? = null
        @Volatile private var lastMeterPost = 0L

        // ---------- capture queue ----------
        @Volatile private var capturing: Shot? = null
        private val developing = AtomicInteger(0)
        @Volatile private var precapShot: Shot? = null
        @Volatile private var precapState = 0
        @Volatile private var precapFrames = 0
        private val precapTimeout = Runnable { finishPrecapture() }

        private fun manualActive() = manualSupported && (isoManual != null || shutterManual != null)
        private fun lenses(): List<Lens> = if (front && frontLenses.isNotEmpty()) frontLenses else backLenses
        private fun curLens(): Lens? = lenses().getOrNull(lensIndex)
        private fun maxResNow() = resOptions.getOrNull(resIndex)?.maxRes == true

        // ---------- setters ----------
        fun setAspect(shortSide: Int, longSide: Int) {
            aspectShort = shortSide; aspectLong = longSide; recomputeCrop()
        }
        fun setEv(s: Int) { evSteps = s; resetPriorityLoop(); applyRepeating() }

        private fun resetPriorityLoop() { pendingFrame = -1L; landedFrame = -1L; aeHunting = false }

        fun setIsoManual(iso: Int?) {
            resetPriorityLoop()
            val wasManual = manualActive()
            isoManual = iso
            if (iso != null) curIso = clampIso(iso)
            if (!wasManual && manualActive()) seedFromMeter()
            if (manualActive() && shutterManual == null && iso != null) {
                // ISO priority: keep the same overall exposure while the loop settles
                val p = exposureProduct()
                if (p > 0) curExp = clampExp((p / curIso).toLong(), preview = true)
            }
            applyRepeating()
        }

        fun setShutterManual(ns: Long?) {
            resetPriorityLoop()
            val wasManual = manualActive()
            shutterManual = ns
            if (ns != null) curExp = clampExp(ns, preview = false)
            if (!wasManual && manualActive()) seedFromMeter()
            if (manualActive() && isoManual == null && ns != null) {
                val p = exposureProduct()
                if (p > 0) curIso = clampIso((p / curExp).roundToInt())
            }
            applyRepeating()
        }

        /** Start manual exposure from whatever auto exposure last chose. */
        private fun seedFromMeter() {
            if (isoManual == null && meterIso > 0) curIso = clampIso(meterIso)
            if (shutterManual == null && meterExp > 0) curExp = clampExp(meterExp, preview = true)
            isoManual?.let { curIso = clampIso(it) }
            shutterManual?.let { curExp = clampExp(it, preview = false) }
        }

        private fun exposureProduct(): Double =
            if (meterIso > 0 && meterExp > 0) meterIso.toDouble() * meterExp else curIso.toDouble() * curExp

        private fun clampIso(v: Int): Int = isoRange?.let { v.coerceIn(it.lower, it.upper) } ?: v
        private fun clampExp(v: Long, preview: Boolean): Long {
            var e = exposureRange?.let { v.coerceIn(it.lower, it.upper) } ?: v
            if (preview) e = min(e, 125_000_000L) // auto-solved shutter stays hand-holdable
            return e
        }

        fun setWb(kelvin: Int?, tint: Int) { wbKelvin = kelvin; wbTint = tint; wbPreset = null; applyRepeating() }
        fun setWbPreset(mode: Int?) { wbPreset = mode; applyRepeating() }
        fun setManualFocus(pos: Float?) {
            focusPos = if (minFocus > 0f) pos?.coerceIn(0f, 1f) else null
            if (focusPos != null) { focusRegion = null }
            applyRepeating()
        }
        fun setFlash(mode: Flash) { flash = mode; applyRepeating() }
        fun setRaw(on: Boolean) { rawWanted = on; configLevel = 0; if (lenses().isNotEmpty()) openLens(lensIndex, keepRes = true) }
        fun setUltraHdr(on: Boolean) {
            ultraHdrWanted = on; ultraHdrBlocked = false; configLevel = 0
            if (lenses().isNotEmpty()) openLens(lensIndex, keepRes = true)
        }
        fun selectResolution(i: Int) { resIndex = i; configLevel = 0; openLens(lensIndex, keepRes = true) }

        fun setFront(on: Boolean) {
            if (on && frontLenses.isEmpty()) return
            if (front == on) return
            front = on
            focusRegion = null; aeLock = false
            pendingRatio = 1f
            openLens(if (on) 0 else defaultBack, keepRes = false)
        }

        fun forgetLut(source: String) {
            lutTex.remove(source)?.let { if (it != 0) GLES20.glDeleteTextures(1, intArrayOf(it), 0) }
        }

        // ---------- zoom ----------
        private fun reach(l: Lens): Pair<Float, Float> = (l.factor * l.zrLo) to (l.factor * l.zrHi)

        private fun covers(i: Int, t: Float): Boolean {
            val l = lenses().getOrNull(i) ?: return false
            val (lo, hi) = reach(l)
            return t >= lo * 0.999f && t <= hi * 1.001f
        }

        /** Stay on the current lens when it can reach t, unless a longer lens gives a sharper picture. */
        private fun chooseLens(t: Float): Int {
            val ls = lenses()
            if (ls.isEmpty()) return 0
            val tele = ls.indices
                .filter { ls[it].factor <= t * 1.001f && t <= ls[it].factor * ls[it].zrHi * 1.001f }
                .maxByOrNull { ls[it].factor }
            if (covers(lensIndex, t)) {
                val cur = ls[lensIndex]
                if (tele != null && ls[tele].factor > cur.factor + 0.05f) return tele
                return lensIndex
            }
            if (tele != null) return tele
            ls.indices.firstOrNull { covers(it, t) }?.let { return it }
            return ls.indices.minByOrNull { i ->
                val (lo, hi) = reach(ls[i]); if (t < lo) lo - t else t - hi
            } ?: 0
        }

        private fun zoomBounds(): Pair<Float, Float> {
            val ls = lenses()
            if (ls.isEmpty()) return 1f to 1f
            if (maxResNow()) { val f = curLens()?.factor ?: 1f; return f to f }
            val lo = ls.minOf { it.factor * it.zrLo }
            val hi = min(ls.maxOf { it.factor * it.zrHi }, 50f)
            return lo to max(lo, hi)
        }

        private fun zoomStops(): List<Float> {
            val ls = lenses()
            val (lo, hi) = zoomBounds()
            val stops = ArrayList<Float>()
            for (l in ls) stops.add(l.factor)
            val main = ls.minByOrNull { abs(it.factor - 1f) }
            if (main != null && main.zrLo < 0.95f && ls.none { it.factor < 0.95f }) stops.add(main.factor * main.zrLo)
            for (want in floatArrayOf(2f, 5f, 10f)) {
                if (want <= hi * 1.001f && stops.none { abs(it - want) / want < 0.3f }) stops.add(want)
            }
            val sorted = stops.filter { it >= lo * 0.999f && it <= hi * 1.001f }.sorted()
            val out = ArrayList<Float>()
            for (s in sorted) if (out.none { abs(it - s) / s < 0.08f }) out.add(s)
            return out.take(5)
        }

        private fun reportZoom() {
            val l = curLens() ?: return
            val (lo, hi) = zoomBounds()
            onZoom?.invoke(ZoomInfo(lo, hi, zoomStops(), l.factor * zoom, l.label))
        }

        fun setZoomFactor(t: Float, settle: Boolean) {
            val ls = lenses()
            if (ls.isEmpty()) return
            val (lo, hi) = zoomBounds()
            val target = t.coerceIn(lo, hi)
            if (settle && !maxResNow()) {
                val best = chooseLens(target)
                if (best != lensIndex) {
                    if (capturing != null) return
                    pendingRatio = target / ls[best].factor
                    focusRegion = null; aeLock = false
                    openLens(best, keepRes = false)
                    return
                }
            }
            val l = curLens() ?: return
            zoom = if (maxResNow()) 1f else (target / l.factor).coerceIn(zoomMin, zoomMax)
            applyRepeating()
            reportZoom()
        }

        // ---------- GL lifecycle ----------
        override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
            program = buildProgram(VERT, FRAG)
            aPosition = GLES20.glGetAttribLocation(program, "aPosition")
            aTexCoord = GLES20.glGetAttribLocation(program, "aTexCoord")
            uStMatrix = GLES20.glGetUniformLocation(program, "uStMatrix")
            uScale = GLES20.glGetUniformLocation(program, "uScale")
            uCameraTex = GLES20.glGetUniformLocation(program, "uCameraTex")
            uLutTex = GLES20.glGetUniformLocation(program, "uLutTex")
            uUseLut = GLES20.glGetUniformLocation(program, "uUseLut")
            uLutMix = GLES20.glGetUniformLocation(program, "uLutMix")
            uPeak = GLES20.glGetUniformLocation(program, "uPeak")
            uZebra = GLES20.glGetUniformLocation(program, "uZebra")
            uTexel = GLES20.glGetUniformLocation(program, "uTexel")
            uFx1 = GLES20.glGetUniformLocation(program, "uFx1")
            uFx2 = GLES20.glGetUniformLocation(program, "uFx2")
            uSeed = GLES20.glGetUniformLocation(program, "uSeed")
            uBlurTex = GLES20.glGetUniformLocation(program, "uBlurTex")
            uNoiseN = GLES20.glGetUniformLocation(program, "uNoiseN")
            uNoiseL = GLES20.glGetUniformLocation(program, "uNoiseL")
            uGhostTex = GLES20.glGetUniformLocation(program, "uGhostTex")
            uGhostP = GLES20.glGetUniformLocation(program, "uGhostP")
            uGhostRect = GLES20.glGetUniformLocation(program, "uGhostRect")
            uMeP = GLES20.glGetUniformLocation(program, "uMeP")

            glassProgram = try {
                val gp = buildProgram(BLUR_VERT, GLASS_FRAG)
                gPos = GLES20.glGetAttribLocation(gp, "aPosition")
                gTex = GLES20.glGetAttribLocation(gp, "aTexCoord")
                gScene = GLES20.glGetUniformLocation(gp, "uScene")
                gSurface = GLES20.glGetUniformLocation(gp, "uSurface")
                gCrop = GLES20.glGetUniformLocation(gp, "uCrop")
                gRegion = GLES20.glGetUniformLocation(gp, "uRegion")
                gParams = GLES20.glGetUniformLocation(gp, "uParams")
                gp
            } catch (e: Exception) { e.printStackTrace(); 0 }
            glassFboW = 0; glassFboH = 0; glassFboOk = false

            blurProgram = buildProgram(BLUR_VERT, BLUR_FRAG)
            bPos = GLES20.glGetAttribLocation(blurProgram, "aPosition")
            bTex = GLES20.glGetAttribLocation(blurProgram, "aTexCoord")
            bStep = GLES20.glGetUniformLocation(blurProgram, "uStep")
            bSrc = GLES20.glGetUniformLocation(blurProgram, "uTex")

            // give every sampler its own texture unit up front: drivers may refuse to draw when a
            // sampler2D and the external camera sampler both point at unit 0, even if unused
            GLES20.glUseProgram(program)
            GLES20.glUniform1i(uCameraTex, 0)
            GLES20.glUniform1i(uLutTex, 1)
            GLES20.glUniform1i(uBlurTex, 2)
            GLES20.glUniform1i(uNoiseN, 3)
            GLES20.glUniform1i(uNoiseL, 4)
            GLES20.glUniform1i(uGhostTex, 5)
            ghostTex = 0
            ghostDirty = ghostBmp != null // the texture died with the old context

            noiseNearest = makeNoiseTexture(GLES20.GL_NEAREST)
            noiseLinear = makeNoiseTexture(GLES20.GL_LINEAR)
            fboW = 0; fboH = 0; fboOk = false // old targets died with the old context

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

            lutTex.clear() // the old GL context (and its textures) is gone

            if (backLenses.isEmpty() && frontLenses.isEmpty()) enumerateLenses()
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

        fun setGhost(bmp: Bitmap?, params: MeParams, frames: Int) {
            val old = ghostBmp
            ghostBmp = bmp
            ghostParams = params
            ghostMode = if (bmp == null) 0 else params.mode.code
            ghostFrames = frames
            ghostDirty = true
            if (old != null && old !== bmp) old.recycle()
        }

        /** Uploads a new ghost bitmap on the GL thread. */
        private fun syncGhost() {
            if (!ghostDirty) return
            ghostDirty = false
            val b = ghostBmp
            if (b == null || b.isRecycled) {
                if (ghostTex != 0) { GLES20.glDeleteTextures(1, intArrayOf(ghostTex), 0); ghostTex = 0 }
                return
            }
            if (ghostTex == 0) {
                val t = IntArray(1)
                GLES20.glGenTextures(1, t, 0)
                ghostTex = t[0]
            }
            GLES20.glActiveTexture(GLES20.GL_TEXTURE5)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, ghostTex)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, b, 0)
        }

        private fun lutTexture(src: String?): Int {
            if (src == null) return 0
            lutTex[src]?.let { return it }
            val t = try { loadLutTexture(src) } catch (e: Exception) { e.printStackTrace(); 0 }
            lutTex[src] = t
            return t
        }

        private fun drawQuad(lut: Int, mix: Float, effects: Boolean, blurTex: Int = 0, ghost: Boolean = true) {
            GLES20.glUseProgram(program)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, cameraTexId)
            GLES20.glUniform1i(uCameraTex, 0)
            val useLut = lut != 0 && mix > 0.001f
            if (useLut) {
                GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, lut)
                GLES20.glUniform1i(uLutTex, 1)
            }
            GLES20.glUniform1f(uUseLut, if (useLut) 1f else 0f)
            GLES20.glUniform1f(uLutMix, mix.coerceIn(0f, 1f))
            GLES20.glUniform1f(uPeak, if (effects && peaking) 1f else 0f)
            GLES20.glUniform1f(uZebra, if (effects && zebra) 1f else 0f)
            GLES20.glUniform2f(uTexel, 1.5f / previewSize.width, 1.5f / previewSize.height)
            val f = fx
            if (effects) {
                GLES20.glUniform4f(uFx1, f.blur, f.bloom, f.halation, f.vignette)
                val cell = Effects.grainCellPx(f, min(cropW, cropH))
                GLES20.glUniform4f(uFx2, f.grain, cell, f.grainBlur, if (blurTex != 0) 1f else 0f)
                GLES20.glUniform2f(uSeed, seedRnd.nextFloat() * 256f, seedRnd.nextFloat() * 256f)
                GLES20.glActiveTexture(GLES20.GL_TEXTURE2)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, blurTex)
                GLES20.glUniform1i(uBlurTex, 2)
                GLES20.glActiveTexture(GLES20.GL_TEXTURE3)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, noiseNearest)
                GLES20.glUniform1i(uNoiseN, 3)
                GLES20.glActiveTexture(GLES20.GL_TEXTURE4)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, noiseLinear)
                GLES20.glUniform1i(uNoiseL, 4)
            } else {
                GLES20.glUniform4f(uFx1, 0f, 0f, 0f, 0f)
                GLES20.glUniform4f(uFx2, 0f, 1f, 0f, 0f)
            }
            val g = ghostBmp
            if (ghost && ghostTex != 0 && ghostMode != 0 && g != null && cropW > 0 && cropH > 0) {
                GLES20.glActiveTexture(GLES20.GL_TEXTURE5)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, ghostTex)
                GLES20.glUniform1i(uGhostTex, 5)
                // centre-crop the upright full-frame ghost to the framed aspect, like the still
                val ga = g.width.toFloat() / g.height
                val ra = cropW.toFloat() / cropH
                var sx = 1f
                var sy = 1f
                if (ga > ra) sx = ra / ga else sy = ga / ra
                GLES20.glUniform4f(uGhostRect, (1f - sx) / 2f, (1f - sy) / 2f, sx, sy)
                // the front preview is mirrored, the saved frames are not
                GLES20.glUniform4f(uGhostP, ghostMode.toFloat(), ghostFrames.toFloat(), if (front) 1f else 0f, 0f)
                val gp = ghostParams
                // the ghost already holds the black & white base; the shader only needs the mask and strength
                GLES20.glUniform4f(uMeP, gp.threshold, maxOf(gp.softness, 0.004f), if (gp.invert) 1f else 0f, gp.opacity)
            } else {
                GLES20.glUniform4f(uGhostP, 0f, 0f, 0f, 0f)
            }
            GLES20.glUniformMatrix4fv(uStMatrix, 1, false, stMatrix, 0)
            GLES20.glUniform2f(uScale, scaleX, scaleY)

            GLES20.glEnableVertexAttribArray(aPosition)
            GLES20.glVertexAttribPointer(aPosition, 2, GLES20.GL_FLOAT, false, 0, quadVertices)
            GLES20.glEnableVertexAttribArray(aTexCoord)
            GLES20.glVertexAttribPointer(aTexCoord, 2, GLES20.GL_FLOAT, false, 0, quadTex)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GLES20.glDisableVertexAttribArray(aPosition)
            GLES20.glDisableVertexAttribArray(aTexCoord)
        }

        override fun onDrawFrame(gl: GL10?) {
            val st = cameraSurfaceTexture ?: return
            var fresh = false
            synchronized(this) {
                if (frameAvailable) {
                    try {
                        st.updateTexImage()
                        st.getTransformMatrix(stMatrix)
                        fresh = true
                    } catch (_: Exception) {}
                    frameAvailable = false
                }
            }

            val lut = lutTexture(lookSource)
            val mix = fx.intensity
            syncGhost()

            // Side passes drawn into the back buffer's corner, read back, then painted over below.
            if (cropW > 0 && cropH > 0 && surfaceW >= 160 && surfaceH >= 160) {
                if (thumbRequested && fresh) {
                    thumbRequested = false
                    grabThumb()
                }
                if (fresh) {
                    frameNo++
                    if (frameNo % 4L == 0L) meter(lut, mix)
                }
            }

            // blurred quarter-size copy for diffusion / bloom / halation
            var blurred = 0
            if (fx.needsBlurMap() && cropW > 0 && cropH > 0) blurred = blurPasses(lut, mix)

            // Liquid Glass scene blur (Android 13+ full effect; older = Compose fallback).
            // Screen-only: stills come from ImageReader + PhotoProcessor, never this pass.
            val glassRegions = if (Build.VERSION.SDK_INT >= 33 && glassProgram != 0)
                GlassRegions.snapshot else emptyList()
            var glassScene = 0
            if (glassRegions.isNotEmpty() && cropW > 0 && cropH > 0) {
                glassScene = glassBlurPasses(lut, mix)
            }

            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            GLES20.glViewport(0, 0, surfaceW, surfaceH)
            GLES20.glClearColor(0f, 0f, 0f, 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            if (cropW == 0 || cropH == 0) return
            if (glassScene != 0) drawGlassAmbient(glassScene)
            GLES20.glViewport(cropX, cropY, cropW, cropH)
            drawQuad(lut, mix, effects = true, blurTex = blurred)
            if (glassScene != 0) drawGlassRegions(glassScene, glassRegions)
        }

        private fun ensureGlassFbos(w: Int, h: Int): Boolean {
            if (glassFboOk && w == glassFboW && h == glassFboH) return true
            if (glassFboW != 0) {
                GLES20.glDeleteFramebuffers(2, glassFboIds, 0)
                GLES20.glDeleteTextures(2, glassFboTex, 0)
            }
            glassFboW = w; glassFboH = h
            GLES20.glGenFramebuffers(2, glassFboIds, 0)
            GLES20.glGenTextures(2, glassFboTex, 0)
            glassFboOk = true
            for (i in 0..1) {
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, glassFboTex[i])
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
                GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0,
                    GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, glassFboIds[i])
                GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0,
                    GLES20.GL_TEXTURE_2D, glassFboTex[i], 0)
                if (GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) != GLES20.GL_FRAMEBUFFER_COMPLETE)
                    glassFboOk = false
            }
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            return glassFboOk
        }

        /** Graded scene at quarter res, gaussian-blurred ~20dp: the Liquid Glass backdrop. */
        private fun glassBlurPasses(lut: Int, mix: Float): Int {
            val w = max(16, cropW / 4)
            val h = max(16, cropH / 4)
            if (!ensureGlassFbos(w, h)) return 0
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, glassFboIds[0])
            GLES20.glViewport(0, 0, w, h)
            drawQuad(lut, mix, effects = false)
            val density = context.resources.displayMetrics.density
            // 20dp blur radius at full res -> sigma in quarter-res texels, taps 2 apart
            val step = max(1f, 20f * density / 4f / 2f)
            blurPass(glassFboTex[0], glassFboIds[1], step / w, 0f, w, h)
            blurPass(glassFboTex[1], glassFboIds[0], 0f, step / h, w, h)
            return glassFboTex[0]
        }

        private fun bindGlass(sceneTex: Int) {
            GLES20.glUseProgram(glassProgram)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, sceneTex)
            GLES20.glUniform1i(gScene, 0)
            GLES20.glUniform2f(gSurface, surfaceW.toFloat(), surfaceH.toFloat())
            // crop rect in top-origin surface px: x, yTop, w, h
            GLES20.glUniform4f(gCrop, cropX.toFloat(), (surfaceH - cropY - cropH).toFloat(),
                cropW.toFloat(), cropH.toFloat())
            if (gPos >= 0) {
                GLES20.glEnableVertexAttribArray(gPos)
                GLES20.glVertexAttribPointer(gPos, 2, GLES20.GL_FLOAT, false, 0, quadVertices)
            }
            if (gTex >= 0) {
                GLES20.glEnableVertexAttribArray(gTex)
                GLES20.glVertexAttribPointer(gTex, 2, GLES20.GL_FLOAT, false, 0, quadTex)
            }
        }

        private fun unbindGlass() {
            if (gPos >= 0) GLES20.glDisableVertexAttribArray(gPos)
            if (gTex >= 0) GLES20.glDisableVertexAttribArray(gTex)
            GLES20.glDisable(GLES20.GL_BLEND)
        }

        /** Blurred scene extension behind the deck/top bar so glass has a backdrop everywhere. */
        private fun drawGlassAmbient(sceneTex: Int) {
            GLES20.glViewport(0, 0, surfaceW, surfaceH)
            bindGlass(sceneTex)
            GLES20.glUniform4f(gRegion, 0f, 0f, surfaceW.toFloat(), surfaceH.toFloat())
            GLES20.glUniform4f(gParams, 0f, 0f, 0f, 1f)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            unbindGlass()
        }

        private fun drawGlassRegions(sceneTex: Int, regions: List<GlassRegions.Region>) {
            GLES20.glEnable(GLES20.GL_BLEND)
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
            bindGlass(sceneTex)
            for (r in regions) {
                val x = (r.x - GlassRegions.originX).roundToInt()
                val yTop = (r.y - GlassRegions.originY).roundToInt()
                val w = r.w.roundToInt()
                val h = r.h.roundToInt()
                if (w <= 0 || h <= 0) continue
                // GL viewport origin is bottom-left
                GLES20.glViewport(x, surfaceH - yTop - h, w, h)
                GLES20.glUniform4f(gRegion, x.toFloat(), yTop.toFloat(), w.toFloat(), h.toFloat())
                GLES20.glUniform4f(gParams, r.radius, r.press, if (r.amber) 1f else 0f, 0f)
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            }
            unbindGlass()
            GLES20.glViewport(0, 0, surfaceW, surfaceH)
        }

        private fun makeNoiseTexture(filter: Int): Int {
            val t = IntArray(1)
            GLES20.glGenTextures(1, t, 0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, t[0])
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, filter)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, filter)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_REPEAT)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_REPEAT)
            GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
            val n = Effects.NOISE_SIZE
            val buf = ByteBuffer.allocateDirect(n * n).order(ByteOrder.nativeOrder())
            buf.put(Effects.NOISE); buf.rewind()
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_LUMINANCE, n, n, 0,
                GLES20.GL_LUMINANCE, GLES20.GL_UNSIGNED_BYTE, buf)
            return t[0]
        }

        private fun ensureFbos(w: Int, h: Int): Boolean {
            if (fboOk && w == fboW && h == fboH) return true
            if (fboW != 0) {
                GLES20.glDeleteFramebuffers(2, fboIds, 0)
                GLES20.glDeleteTextures(2, fboTex, 0)
            }
            fboW = w; fboH = h
            GLES20.glGenFramebuffers(2, fboIds, 0)
            GLES20.glGenTextures(2, fboTex, 0)
            fboOk = true
            for (i in 0..1) {
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, fboTex[i])
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
                GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0,
                    GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboIds[i])
                GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0,
                    GLES20.GL_TEXTURE_2D, fboTex[i], 0)
                if (GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) != GLES20.GL_FRAMEBUFFER_COMPLETE) fboOk = false
            }
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            return fboOk
        }

        /** Grade into a quarter-size target, then blur it (separable 9-tap gaussian). Returns the texture. */
        private fun blurPasses(lut: Int, mix: Float): Int {
            val w = max(16, cropW / 4)
            val h = max(16, cropH / 4)
            if (!ensureFbos(w, h)) return 0
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboIds[0])
            GLES20.glViewport(0, 0, w, h)
            drawQuad(lut, mix, effects = false)
            // sigma relative to the frame's short side; taps are 2 sigma-units apart / 2
            val sigma = Effects.BLUR_SIGMA * min(w, h)
            val step = sigma / 2f
            blurPass(fboTex[0], fboIds[1], step / w, 0f, w, h)
            blurPass(fboTex[1], fboIds[0], 0f, step / h, w, h)
            return fboTex[0]
        }

        private fun blurPass(src: Int, dst: Int, sx: Float, sy: Float, w: Int, h: Int) {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, dst)
            GLES20.glViewport(0, 0, w, h)
            GLES20.glUseProgram(blurProgram)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, src)
            GLES20.glUniform1i(bSrc, 0)
            GLES20.glUniform2f(bStep, sx, sy)
            GLES20.glEnableVertexAttribArray(bPos)
            GLES20.glVertexAttribPointer(bPos, 2, GLES20.GL_FLOAT, false, 0, quadVertices)
            GLES20.glEnableVertexAttribArray(bTex)
            GLES20.glVertexAttribPointer(bTex, 2, GLES20.GL_FLOAT, false, 0, quadTex)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GLES20.glDisableVertexAttribArray(bPos)
            GLES20.glDisableVertexAttribArray(bTex)
        }

        private fun grabThumb() {
            val tw = 120
            val th = (tw * cropH.toFloat() / cropW).roundToInt().coerceIn(40, 240)
            GLES20.glViewport(0, 0, tw, th)
            drawQuad(0, 0f, effects = false)
            val buf = ByteBuffer.allocateDirect(tw * th * 4).order(ByteOrder.nativeOrder())
            GLES20.glReadPixels(0, 0, tw, th, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf)
            buf.rewind()
            try {
                val raw = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888)
                raw.copyPixelsFromBuffer(buf)
                val m = Matrix().apply { preScale(1f, -1f) } // GL rows start at the bottom
                val bmp = Bitmap.createBitmap(raw, 0, 0, tw, th, m, false)
                if (bmp !== raw) raw.recycle()
                onThumb?.invoke(bmp)
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }

        /** Histogram + light meter from a 64x64 graded copy; also drives ISO / shutter priority. */
        private fun meter(lut: Int, mix: Float) {
            val n = meterSize
            GLES20.glViewport(0, 0, n, n)
            // Meter the camera image itself: not the look (a contrasty LUT would make the exposure
            // loop over-react) and not the held multiple-exposure frames (each exposure is metered alone).
            drawQuad(0, 0f, effects = false, ghost = false)
            meterBuf.rewind()
            GLES20.glReadPixels(0, 0, n, n, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, meterBuf)
            meterBuf.rewind()
            java.util.Arrays.fill(hist, 0)
            var sumLin = 0.0
            val count = n * n
            for (i in 0 until count) {
                val r = meterBuf.get().toInt() and 255
                val g = meterBuf.get().toInt() and 255
                val b = meterBuf.get().toInt() and 255
                meterBuf.get()
                val y = (r * 77 + g * 150 + b * 29) shr 8
                hist[y shr 2]++
                sumLin += LIN[y]
            }
            // average in linear light, back to display gamma
            val meanLin = (sumLin / count).coerceAtLeast(1e-5)
            val targetLin = MID_GREY_LIN
            val offsetEv = (ln(meanLin / targetLin) / ln(2.0)).toFloat()

            if (manualActive() && (isoManual == null) != (shutterManual == null)) priorityStep(meanLin, targetLin)
            if (frameNo % 8L == 0L) onHistogram?.invoke(hist.copyOf(), offsetEv)
        }

        /**
         * One step of the priority-mode exposure loop (ISO fixed → app picks the shutter, or the
         * reverse), aiming at mid grey + EV compensation.
         *
         * The old loop nudged every 4th frame while the camera needs 3–8 frames to apply a change,
         * and it metered the graded image (a contrasty look raises the loop gain), so it overshot
         * and the picture pumped bright/dark. Now it:
         *  - meters the ungraded camera image (see [meter]),
         *  - waits until the camera reports the requested value and it has reached the screen (max ~1 s),
         *  - only starts correcting beyond ¼ EV and stops inside 0.1 EV (hysteresis),
         *  - corrects 75 % of the error per step.
         */
        private fun priorityStep(meanLin: Double, targetLin: Double) {
            if (pendingFrame >= 0) {
                if (landedFrame < 0) {
                    val landed = if (shutterManual != null) pendingIso > 0 && abs(resultIso - pendingIso) <= pendingIso * 0.04
                                 else pendingExp > 0 && abs(resultExp - pendingExp) <= pendingExp * 0.04
                    if (landed) landedFrame = frameNo
                }
                // the camera reported the new value: give that frame time to reach the screen.
                // HALs that report a slightly different value: stop waiting after ~1 s.
                val ready = (landedFrame >= 0 && frameNo - landedFrame >= 6) || frameNo - pendingFrame >= 30
                if (!ready) return
                pendingFrame = -1L
                landedFrame = -1L
            }
            val wantLin = targetLin * 2.0.pow(evSteps * evStepSize)
            val err = ln(wantLin / meanLin)                 // natural log units: 0.17 ≈ ¼ EV
            val e = abs(err)
            if (!aeHunting && e < 0.17) return
            if (aeHunting && e < 0.07) { aeHunting = false; return }
            aeHunting = true
            val ratio = kotlin.math.exp(err * 0.75).coerceIn(0.25, 4.0)
            if (shutterManual != null) {
                val nIso = clampIso((curIso * ratio).roundToInt())
                if (nIso == curIso) { aeHunting = false; return }   // at the ISO limit: nothing to chase
                curIso = nIso
                pendingIso = nIso
            } else {
                val nExp = clampExp((curExp * ratio).toLong(), preview = true)
                if (nExp == curExp) { aeHunting = false; return }   // at the shutter limit
                curExp = nExp
                pendingExp = nExp
            }
            pendingFrame = frameNo
            applyRepeating()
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

        private fun zoomRange(ch: CameraCharacteristics): Triple<Float, Float, Boolean> {
            if (Build.VERSION.SDK_INT >= 30) {
                ch.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)?.let { r ->
                    val lo = r.lower.coerceIn(0.3f, 1f)
                    return Triple(lo, max(lo, r.upper), true)
                }
            }
            return Triple(1f, max(1f, ch.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 1f), false)
        }

        /** True for cameras an app can stream from (not depth / IR-only sensors). */
        private fun usable(ch: CameraCharacteristics): Boolean {
            val caps = ch.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: return false
            if (CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_BACKWARD_COMPATIBLE !in caps) return false
            val map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return false
            val jpeg = map.getOutputSizes(ImageFormat.JPEG) ?: return false
            val prev = map.getOutputSizes(SurfaceTexture::class.java) ?: return false
            return jpeg.isNotEmpty() && prev.isNotEmpty()
        }

        private fun maxJpegArea(ch: CameraCharacteristics): Long =
            ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                ?.getOutputSizes(ImageFormat.JPEG)?.maxOfOrNull { area(it) } ?: 0L

        /**
         * Discover cameras: back lenses (one per real focal length, wide to tele) and the front camera.
         * Works across vendors: Pixels expose one logical back camera (ultra-wide and tele are reached
         * through its zoom ratio), Samsung exposes logical + physical ids, and some Xiaomi / Oppo /
         * Realme builds leave extra lenses out of the id list, so a few ids beyond it are probed.
         * Depth, macro-only and IR sensors are skipped.
         */
        private fun enumerateLenses() {
            data class Cand(val lens: Lens, val facing: Int?, val px: Long, val listed: Boolean)
            val cands = mutableListOf<Cand>()
            val listed = try { manager.cameraIdList.toList() } catch (e: Exception) { emptyList() }
            val probe = (0..9).map { it.toString() }.filter { it !in listed }
            for (id in listed + probe) {
                try {
                    val ch = manager.getCameraCharacteristics(id)
                    if (!usable(ch)) continue
                    val f = ch.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
                    val (lo, hi, api) = zoomRange(ch)
                    cands.add(Cand(Lens(id, equiv35(ch, f), lo, hi, api), ch.get(CameraCharacteristics.LENS_FACING),
                        maxJpegArea(ch), id in listed))
                } catch (e: Throwable) {
                    // unknown / hidden id on this phone: ignore
                }
            }

            // Lenses that exist only as physical cameras of a logical multi-camera (very common for
            // the telephoto): reachable by streaming from that physical camera through the logical one.
            for (c in cands.filter { it.listed }.toList()) {
                try {
                    val lch = manager.getCameraCharacteristics(c.lens.id)
                    val lcaps = lch.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: continue
                    if (CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA !in lcaps) continue
                    for (pid in lch.physicalCameraIds) {
                        if (pid in listed) continue // apps can open it directly
                        // a hidden id found by probing is better reached through its logical camera
                        cands.removeAll { it.lens.id == pid && !it.listed }
                        try {
                            val pch = manager.getCameraCharacteristics(pid)
                            if (!usable(pch)) continue
                            val f = pch.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
                            // a physical stream can't use the logical zoom: fixed 1× on that lens
                            cands.add(Cand(Lens(pid, equiv35(pch, f), 1f, 1f, false, physicalOf = c.lens.id),
                                pch.get(CameraCharacteristics.LENS_FACING) ?: c.facing, maxJpegArea(pch), false))
                        } catch (e: Throwable) { /* this physical camera isn't described: skip */ }
                    }
                } catch (e: Throwable) { }
            }

            val backC = cands.filter { it.facing == CameraCharacteristics.LENS_FACING_BACK }
            val frontC = cands.filter { it.facing == CameraCharacteristics.LENS_FACING_FRONT }
            // 2MP macro / depth helpers make poor "lenses"; keep them only if nothing else exists
            val goodBack = backC.filter { it.px >= 3_000_000L }.ifEmpty { backC }

            // one camera per focal length: listed ids first (the logical / primary one), then most pixels
            val uniq = goodBack.filter { it.lens.equiv > 0 }
                .groupBy { it.lens.equiv }
                .map { g -> g.value.sortedWith(compareByDescending<Cand> { it.listed }.thenByDescending { it.px }).first() }
                // drop lenses whose focal length is within 8% of one already kept
                .sortedBy { it.lens.equiv }
                .fold(mutableListOf<Cand>()) { acc, c ->
                    val prev = acc.lastOrNull()
                    if (prev != null && c.lens.equiv < prev.lens.equiv * 1.08f) {
                        if (!prev.listed && c.listed) { acc[acc.size - 1] = c }
                    } else acc.add(c)
                    acc
                }
                .map { it.lens }
                .ifEmpty { goodBack.take(1).map { it.lens } }

            backLenses.clear(); backLenses.addAll(uniq)
            frontLenses.clear()
            frontC.sortedWith(compareByDescending<Cand> { it.listed }.thenByDescending { it.px })
                .firstOrNull()?.let { frontLenses.add(it.lens) }
            if (backLenses.isEmpty() && frontLenses.isNotEmpty()) front = true
            recomputeFactors()
            // A probed (unlisted) lens is only worth it when no listed camera can zoom to it:
            // on Pixels the hidden physical lenses can't be opened directly but the logical
            // camera reaches them through its zoom ratio anyway.
            // physical-stream lenses are kept: a logical camera's digital zoom range says nothing about
            // whether it really switches to that lens (many phones just crop the main sensor)
            val probed = cands.filter { !it.listed && it.lens.physicalOf == null }.map { it.lens.id }.toSet()
            val listedBack = backLenses.filter { it.id !in probed }
            val redundant = backLenses.filter { l ->
                l.id in probed && listedBack.any { o -> l.factor >= o.factor * o.zrLo * 0.97f && l.factor <= o.factor * o.zrHi * 1.03f }
            }
            if (redundant.isNotEmpty() && listedBack.isNotEmpty()) {
                backLenses.removeAll(redundant)
                recomputeFactors()
            }
            lensIndex = if (front) 0 else defaultBack
        }

        /** Zoom factors are relative to the main (~24mm) back lens. */
        private fun recomputeFactors() {
            var best = 0
            var bestD = Int.MAX_VALUE
            for (i in backLenses.indices) {
                val d = abs(backLenses[i].equiv - 24)
                if (d < bestD) { bestD = d; best = i }
            }
            defaultBack = best
            val mainEq = backLenses.getOrNull(best)?.equiv ?: 0
            for (l in backLenses) l.factor = if (l.equiv > 0 && mainEq > 0) l.equiv.toFloat() / mainEq else 1f
            frontLenses.forEach { it.factor = 1f }
        }

        /** A lens the phone listed but won't open for apps: forget it and fall back to the main one. */
        private fun dropLens(id: String) {
            val wasFront = front
            val ls = if (wasFront) frontLenses else backLenses
            if (ls.size <= 1) return
            val mainId = backLenses.getOrNull(defaultBack)?.id
            if (!wasFront && id == mainId) return
            ls.removeAll { it.id == id }
            recomputeFactors()
            configLevel = 0
            pendingRatio = 1f
            onCameraError?.invoke("That lens isn't available to apps on this phone")
            openLens(if (wasFront) 0 else defaultBack, keepRes = false)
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
            val normal = map?.getOutputSizes(ImageFormat.JPEG)?.toList() ?: emptyList()
            // Many phones (budget MediaTek / Unisoc, some Samsung A and Xiaomi models) list their real
            // photo sizes only as "high resolution" sizes; reading just the normal list capped the
            // app at a few megapixels on them.
            val high = try { map?.getHighResolutionOutputSizes(ImageFormat.JPEG)?.toList() } catch (e: Exception) { null } ?: emptyList()
            val slowSet = high.filter { h -> normal.none { it.width == h.width && it.height == h.height } }
                .map { "${it.width}x${it.height}" }.toSet()
            val jpeg = (normal + high).distinctBy { "${it.width}x${it.height}" }
            val biggest = jpeg.maxByOrNull { area(it) }
            if (biggest != null) {
                val aspect = biggest.width.toDouble() / biggest.height
                val sameShape = jpeg.filter { abs(it.width.toDouble() / it.height - aspect) < 0.02 }
                    .sortedByDescending { area(it) }
                val seen = HashSet<String>()
                for (s in sameShape) {
                    if (area(s) < 2_000_000L) continue
                    if (out.any { abs(area(it.size) - area(s)) * 20 < area(it.size) }) continue
                    val label = mpLabel(s)
                    if (seen.add(label)) out.add(Res(label, s, false, slow = "${s.width}x${s.height}" in slowSet))
                    if (out.size >= 3) break
                }
                if (out.isEmpty()) out.add(Res(mpLabel(biggest), biggest, false, slow = "${biggest.width}x${biggest.height}" in slowSet))
                // keep a normal-speed size in the list, so there is always one the phone guarantees
                if (out.all { it.slow }) normal.filter { area(it) >= 2_000_000L }.maxByOrNull { area(it) }
                    ?.let { out.add(Res(mpLabel(it), it, false)) }
            }
            if (Build.VERSION.SDK_INT >= 31) {
                val caps = ch.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: IntArray(0)
                if (CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_ULTRA_HIGH_RESOLUTION_SENSOR in caps) {
                    val maxMap = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION)
                    val big = maxMap?.getOutputSizes(ImageFormat.JPEG)?.maxByOrNull { area(it) }
                    if (big != null && (biggest == null || area(big) > area(biggest) * 5 / 4)) {
                        out.add(Res(mpLabel(big), big, true))
                    }
                }
            }
            return out.sortedByDescending { area(it.size) }
        }

        /** Largest normal-mode size that fits in memory; see [QualityPolicy.defaultResIndex]. */
        private fun defaultResIndex(list: List<Res>, allowSlow: Boolean = configLevel == 0): Int =
            QualityPolicy.defaultResIndex(list.map { area(it.size) }, list.map { it.maxRes || (it.slow && !allowSlow) },
                Runtime.getRuntime().maxMemory())

        private fun choosePreview(sizes: Array<Size>, aspect: Double): Size {
            // safe mode: 1280 preview is a guaranteed stream combination with a JPEG on every phone
            val cap = if (configLevel >= 2) 1280 else 1920
            val match = sizes.filter {
                max(it.width, it.height) <= cap && abs(it.width.toDouble() / it.height - aspect) < 0.02
            }
            return match.maxByOrNull { area(it) }
                ?: sizes.filter { max(it.width, it.height) <= cap }.maxByOrNull { area(it) }
                ?: sizes.minByOrNull { area(it) }!!
        }

        // ---------- open / session ----------
        private fun openLens(index: Int, keepRes: Boolean) {
            val ls = lenses()
            if (ls.isEmpty()) return
            ensureBgThread()
            capturing?.fail("Capture interrupted")
            cancelPrecapture()
            closeCaptureSession()
            lensIndex = index.coerceIn(0, ls.size - 1)
            val lens = ls[lensIndex]
            val id = lens.id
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
                evSteps = evSteps.coerceIn(evRange?.lower ?: 0, evRange?.upper ?: 0)
                afModes = ch.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES) ?: IntArray(0)
                aeModes = ch.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES) ?: IntArray(0)
                awbModes = ch.get(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES) ?: IntArray(0)
                wbManualOk = CameraMetadata.CONTROL_AWB_MODE_OFF in awbModes &&
                    CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_POST_PROCESSING in caps
                // Regions in a request are in the logical camera's coordinates, not the physical
                // lens's: on a physical-stream lens tap-to-focus would land in the wrong place, so
                // it uses whole-frame AF / AE there.
                maxAfRegions = if (lens.physicalOf != null) 0 else ch.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF) ?: 0
                maxAeRegions = if (lens.physicalOf != null) 0 else ch.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AE) ?: 0
                flashAvailable = ch.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                if (!flashAvailable) flash = Flash.OFF
                minFocus = ch.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
                if (minFocus <= 0f) focusPos = null
                if (!manualSupported) { isoManual = null; shutterManual = null }
                isoManual?.let { curIso = clampIso(it) }
                shutterManual?.let { curExp = clampExp(it, preview = false) }
                meterIso = 0; meterExp = 0L; awbTransform = null

                zoomRatioSupported = lens.ratioApi
                zoomMin = lens.zrLo
                zoomMax = lens.zrHi

                resOptions = buildResOptions(ch)
                if (configLevel >= 2) resOptions = resOptions.filter { !it.maxRes }.ifEmpty { resOptions }
                if (!keepRes || resIndex !in resOptions.indices) resIndex = defaultResIndex(resOptions)
                if (configLevel >= 2 && resOptions.isNotEmpty()) {
                    resIndex = resOptions.indices.minByOrNull { area(resOptions[it].size) } ?: 0
                }
                val res = resOptions.getOrNull(resIndex)
                val maxRes = res?.maxRes == true
                val wantRatio = pendingRatio ?: zoom
                pendingRatio = null
                zoom = if (maxRes) 1f else wantRatio.coerceIn(zoomMin, zoomMax)

                val map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                val rawSizes = map?.getOutputSizes(ImageFormat.RAW_SENSOR)
                rawAvailable = CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_RAW in caps &&
                    rawSizes != null && rawSizes.isNotEmpty()
                val rawOn = rawWanted && rawAvailable && !maxRes
                val hdrAvail = !maxRes && configLevel == 0 && !ultraHdrBlocked && UltraHdr.supported(map, res?.size)
                usingJpegR = ultraHdrWanted && hdrAvail

                onCaps?.invoke(
                    Caps(
                        front = front,
                        manualSupported = manualSupported,
                        isoRange = isoRange,
                        exposureRange = exposureRange,
                        evMin = evRange?.lower ?: 0,
                        evMax = evRange?.upper ?: 0,
                        evStep = evStepSize,
                        flashAvailable = flashAvailable,
                        rawAvailable = rawAvailable && !maxRes,
                        rawOn = rawOn,
                        ultraHdrAvailable = hdrAvail,
                        ultraHdrOn = usingJpegR,
                        wbManual = wbManualOk || awbModes.size > 1,
                        awbModes = awbModes.copyOf(),
                        focusManual = minFocus > 0f,
                        minFocusDiopters = minFocus,
                        hasFront = frontLenses.isNotEmpty() && backLenses.isNotEmpty()
                    )
                )
                onResolutions?.invoke(resOptions, resIndex)
                reportZoom()

                if (res != null) {
                    // JPEG_R = Ultra HDR (SDR JPEG + camera gain map); only when the lens offers it
                    val fmt = if (usingJpegR && Build.VERSION.SDK_INT >= 34) ImageFormat.JPEG_R else ImageFormat.JPEG
                    jpegReader = ImageReader.newInstance(res.size.width, res.size.height, fmt, 2).also {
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

                manager.openCamera(lens.openId, object : CameraDevice.StateCallback() {
                    override fun onOpened(device: CameraDevice) {
                        cameraDevice = device
                        openRetries = 0
                        startSession(device, maxRes)
                    }
                    override fun onDisconnected(device: CameraDevice) {
                        device.close()
                        if (cameraDevice === device) cameraDevice = null
                    }
                    override fun onError(device: CameraDevice, error: Int) {
                        device.close()
                        if (cameraDevice === device) cameraDevice = null
                        onOpenFailed(id, error)
                    }
                }, bgHandler)
            } catch (e: Exception) {
                e.printStackTrace()
                // CameraAccessException = busy / not ready yet; anything else = this id can't be opened
                onOpenFailed(id, if (e is android.hardware.camera2.CameraAccessException) -1 else -2)
            }
        }

        /**
         * Busy camera (another app, or the last session not yet released on slower phones): retry a
         * few times. A lens that refuses to open at all is dropped in favour of the main lens.
         */
        private fun onOpenFailed(id: String, error: Int) {
            val busy = error == CameraDevice.StateCallback.ERROR_CAMERA_IN_USE ||
                error == CameraDevice.StateCallback.ERROR_MAX_CAMERAS_IN_USE || error == -1
            if (busy && openRetries < 3) {
                openRetries++
                bgHandler?.postDelayed({ openLens(lensIndex, keepRes = true) }, 500L * openRetries)
                return
            }
            openRetries = 0
            val main = if (front) frontLenses.firstOrNull()?.id else backLenses.getOrNull(defaultBack)?.id
            if (id != main) { bgHandler?.post { dropLens(id) }; return }
            if (configLevel < 2) {
                configLevel = 2
                bgHandler?.post { openLens(lensIndex, keepRes = false) }
                return
            }
            onCameraError?.invoke(if (error == CameraDevice.StateCallback.ERROR_CAMERA_DISABLED)
                "Camera is disabled by a device policy" else "Camera is in use or unavailable ($error)")
        }

        private fun startSession(device: CameraDevice, maxRes: Boolean) {
            val st = cameraSurfaceTexture ?: return
            try {
                val surface = Surface(st)
                previewSurface = surface
                val physical = curLens()?.takeIf { it.physicalOf != null }?.id
                fun cfgOf(sf: Surface) = OutputConfiguration(sf).also { if (physical != null) it.setPhysicalCameraId(physical) }
                val outs = mutableListOf(cfgOf(surface))
                jpegReader?.let { rd ->
                    val oc = cfgOf(rd.surface)
                    if (maxRes && Build.VERSION.SDK_INT >= 31) {
                        oc.addSensorPixelModeUsed(CameraMetadata.SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION)
                    }
                    outs.add(oc)
                }
                rawReader?.let { outs.add(cfgOf(it.surface)) }

                val exec = Executor { r -> bgHandler?.post(r) }
                val cfg = SessionConfiguration(
                    SessionConfiguration.SESSION_REGULAR, outs, exec,
                    object : CameraCaptureSession.StateCallback() {
                        override fun onConfigured(s: CameraCaptureSession) {
                            if (cameraDevice !== device) { try { s.close() } catch (_: Exception) {}; return }
                            session = s
                            applyRepeating()
                        }
                        override fun onConfigureFailed(s: CameraCaptureSession) {
                            // Not every phone supports every stream combination (RAW + 50MP, big
                            // previews on budget chips...). Step down until one works.
                            if (usingJpegR) {
                                    // drop Ultra HDR first; keep the user's RAW and resolution
                                    usingJpegR = false
                                    ultraHdrBlocked = true
                                    onCameraError?.invoke("Ultra HDR isn't available with these settings, using standard JPEG")
                                    bgHandler?.post { openLens(lensIndex, keepRes = true) }
                                    return
                                }
                            when (configLevel) {
                                0 -> {
                                    configLevel = 1
                                    rawWanted = false
                                    resIndex = defaultResIndex(resOptions, allowSlow = false)
                                    onCameraError?.invoke("That mode isn't supported on this lens, switched back")
                                    bgHandler?.post { openLens(lensIndex, keepRes = true) }
                                }
                                1 -> {
                                    // a lens reached through its logical camera that still won't stream: drop it
                                    val cl = curLens()
                                    if (cl?.physicalOf != null) { bgHandler?.post { dropLens(cl.id) }; return }
                                    configLevel = 2
                                    bgHandler?.post { openLens(lensIndex, keepRes = false) }
                                }
                                else -> onCameraError?.invoke("Camera configuration failed on this lens")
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
            capturing?.fail("Camera closed before the photo was taken")
            cancelPrecapture()
            closeCaptureSession()
            bgThread?.quitSafely()
            bgThread = null
            bgHandler = null
        }

        // ---------- requests ----------
        private fun pickMode(avail: IntArray?, want: Int): Int? =
            if (avail != null && want in avail) want else null

        private fun jpegOrientation(): Int {
            val dev = if (front) -deviceOrientation else deviceOrientation
            return ((sensorOrientation + dev) % 360 + 360) % 360
        }

        private fun cropForZoom(): Rect? {
            val a = activeArray ?: return null
            val w = (a.width() / zoom).toInt()
            val h = (a.height() / zoom).toInt()
            val l = (a.width() - w) / 2
            val t = (a.height() - h) / 2
            return Rect(l, t, l + w, t + h)
        }

        private fun aeModeFor(): Int {
            val want = when (flash) {
                Flash.AUTO -> CameraMetadata.CONTROL_AE_MODE_ON_AUTO_FLASH
                Flash.ON -> CameraMetadata.CONTROL_AE_MODE_ON_ALWAYS_FLASH
                else -> CameraMetadata.CONTROL_AE_MODE_ON
            }
            return if (flashAvailable && want in aeModes) want else CameraMetadata.CONTROL_AE_MODE_ON
        }

        private fun applyCommon(b: CaptureRequest.Builder, still: Boolean) {
            val ch = chars
            val manual = manualActive()
            if (manual) {
                b.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
                b.set(CaptureRequest.SENSOR_SENSITIVITY, clampIso(curIso))
                val exp = exposureRange?.let { curExp.coerceIn(it.lower, it.upper) } ?: curExp
                b.set(CaptureRequest.SENSOR_EXPOSURE_TIME, exp)
                var fd = max(exp, 33_333_333L)
                ch?.get(CameraCharacteristics.SENSOR_INFO_MAX_FRAME_DURATION)?.let { fd = min(fd, it) }
                b.set(CaptureRequest.SENSOR_FRAME_DURATION, fd)
            } else {
                b.set(CaptureRequest.CONTROL_AE_MODE, aeModeFor())
                b.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, evSteps)
                if (aeLock) b.set(CaptureRequest.CONTROL_AE_LOCK, true)
            }

            // focus: manual distance, tap region, or continuous
            val fp = focusPos
            val region = focusRegion
            if (fp != null && minFocus > 0f && CameraMetadata.CONTROL_AF_MODE_OFF in afModes) {
                b.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
                b.set(CaptureRequest.LENS_FOCUS_DISTANCE, fp * minFocus)
            } else if (region != null && CaptureRequest.CONTROL_AF_MODE_AUTO in afModes) {
                b.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_AUTO)
                if (maxAfRegions > 0) b.set(CaptureRequest.CONTROL_AF_REGIONS, arrayOf(region))
            } else if (CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE in afModes) {
                b.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
            }
            if (region != null && maxAeRegions > 0 && !manual) {
                b.set(CaptureRequest.CONTROL_AE_REGIONS, arrayOf(region))
            }

            // white balance precedence: explicit AWB preset, then Kelvin + tint, then auto
            val k = wbKelvin
            val preset = wbPreset
            if (preset != null && preset in awbModes) {
                b.set(CaptureRequest.CONTROL_AWB_MODE, preset)
            } else if (k == null) {
                b.set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO)
            } else if (wbManualOk) {
                b.set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_OFF)
                b.set(CaptureRequest.COLOR_CORRECTION_MODE, CaptureRequest.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX)
                b.set(CaptureRequest.COLOR_CORRECTION_GAINS, kelvinGains(k, wbTint))
                awbTransform?.let { b.set(CaptureRequest.COLOR_CORRECTION_TRANSFORM, it) }
            } else {
                b.set(CaptureRequest.CONTROL_AWB_MODE, presetFor(k))
            }

            ch?.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)?.let {
                if (CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON in it) {
                    b.set(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON)
                }
            }

            val maxResStill = still && maxResNow()
            if (!maxResStill) {
                if (zoomRatioSupported && Build.VERSION.SDK_INT >= 30) {
                    b.set(CaptureRequest.CONTROL_ZOOM_RATIO, zoom)
                } else if (zoom > 1.01f) {
                    cropForZoom()?.let { b.set(CaptureRequest.SCALER_CROP_REGION, it) }
                }
            }

            if (flashAvailable) {
                // with an auto/always-flash AE mode the camera drives the flash itself
                val torch = flash == Flash.TORCH
                if (torch || manual || aeModeFor() == CameraMetadata.CONTROL_AE_MODE_ON) {
                    b.set(CaptureRequest.FLASH_MODE,
                        if (torch) CaptureRequest.FLASH_MODE_TORCH else CaptureRequest.FLASH_MODE_OFF)
                }
            }

            if (still) {
                // noise reduction / sharpening: see noiseMode. Each falls back to what the camera offers.
                val nrAvail = ch?.get(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES)
                val edgeAvail = ch?.get(CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES)
                val (nrWant, edgeWant) = when (nrMode) {
                    2 -> listOf(CameraMetadata.NOISE_REDUCTION_MODE_MINIMAL, CameraMetadata.NOISE_REDUCTION_MODE_FAST) to
                         listOf(CameraMetadata.EDGE_MODE_FAST)
                    3 -> listOf(CameraMetadata.NOISE_REDUCTION_MODE_OFF, CameraMetadata.NOISE_REDUCTION_MODE_MINIMAL) to
                         listOf(CameraMetadata.EDGE_MODE_OFF, CameraMetadata.EDGE_MODE_FAST)
                    else -> listOf(CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY) to listOf(CameraMetadata.EDGE_MODE_HIGH_QUALITY)
                }
                nrWant.firstOrNull { nrAvail != null && it in nrAvail }?.let { b.set(CaptureRequest.NOISE_REDUCTION_MODE, it) }
                edgeWant.firstOrNull { edgeAvail != null && it in edgeAvail }?.let { b.set(CaptureRequest.EDGE_MODE, it) }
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

        /** Colour gains that neutralise light of the given colour temperature (lower K = cooler photo). */
        private fun kelvinGains(kelvin: Int, tint: Int): RggbChannelVector {
            val t = kelvin.coerceIn(1500, 15000) / 100.0
            val r = if (t <= 66) 255.0 else 329.698727446 * (t - 60).pow(-0.1332047592)
            val g = if (t <= 66) 99.4708025861 * ln(t) - 161.1195681661 else 288.1221695283 * (t - 60).pow(-0.0755148492)
            val b = when {
                t >= 66 -> 255.0
                t <= 19 -> 0.0
                else -> 138.5177312231 * ln(t - 10) - 305.0447927307
            }
            val rr = r.coerceIn(1.0, 255.0)
            val gg = g.coerceIn(1.0, 255.0)
            val bb = b.coerceIn(1.0, 255.0)
            var gr = (gg / rr).toFloat().coerceIn(0.25f, 4f)
            var gb = (gg / bb).toFloat().coerceIn(0.25f, 4f)
            var gG = (1.0 - tint.coerceIn(-50, 50) / 200.0).toFloat() // + tint = magenta
            val m = minOf(gr, gG, gb)
            gr /= m; gb /= m; gG /= m
            return RggbChannelVector(gr, gG, gG, gb)
        }

        private fun presetFor(k: Int): Int {
            val presets = listOf(
                2850 to CameraMetadata.CONTROL_AWB_MODE_INCANDESCENT,
                4000 to CameraMetadata.CONTROL_AWB_MODE_FLUORESCENT,
                5500 to CameraMetadata.CONTROL_AWB_MODE_DAYLIGHT,
                6500 to CameraMetadata.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT,
                7500 to CameraMetadata.CONTROL_AWB_MODE_SHADE
            ).filter { it.second in awbModes }
            return presets.minByOrNull { abs(it.first - k) }?.second ?: CameraMetadata.CONTROL_AWB_MODE_AUTO
        }

        private val repeatCb = object : CameraCaptureSession.CaptureCallback() {
            override fun onCaptureCompleted(s: CameraCaptureSession, request: CaptureRequest, r: TotalCaptureResult) {
                val iso = r.get(CaptureResult.SENSOR_SENSITIVITY)
                val exp = r.get(CaptureResult.SENSOR_EXPOSURE_TIME)
                if (iso != null) resultIso = iso
                if (exp != null) resultExp = exp
                if (!manualActive()) {
                    if (iso != null) meterIso = iso
                    if (exp != null) meterExp = exp
                }
                if (wbKelvin == null && wbPreset == null) r.get(CaptureResult.COLOR_CORRECTION_TRANSFORM)?.let { awbTransform = it }

                if (precapShot != null) stepPrecapture(r.get(CaptureResult.CONTROL_AE_STATE))

                val now = System.currentTimeMillis()
                if (now - lastMeterPost > 180) {
                    lastMeterPost = now
                    onMeter?.invoke(Meter(iso, exp, r.get(CaptureResult.LENS_FOCUS_DISTANCE), r.get(CaptureResult.CONTROL_AF_STATE), r.get(CaptureResult.LENS_APERTURE)))
                }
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
                s.setRepeatingRequest(b.build(), repeatCb, bgHandler)
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }

        // ---------- focus ----------
        fun focusAt(u: Float, v: Float, lock: Boolean) {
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
            var uu = 0.5f + (u - 0.5f) * fu
            val vv = 0.5f + (v - 0.5f) * fv
            if (front) uu = 1f - uu // the front preview is mirrored

            // portrait screen -> sensor coordinates
            val sx: Float
            val sy: Float
            when (sensorOrientation) {
                90 -> { sx = vv; sy = 1f - uu }
                270 -> { sx = 1f - vv; sy = uu }
                180 -> { sx = 1f - uu; sy = 1f - vv }
                else -> { sx = uu; sy = vv }
            }
            // with the zoom-ratio API, regions are relative to the zoomed field of view already
            val z = if (zoomRatioSupported) 1f else zoom
            val zx = 0.5f + (sx - 0.5f) / z
            val zy = 0.5f + (sy - 0.5f) / z
            val size = (min(a.width(), a.height()) * 0.12f / z).toInt().coerceAtLeast(64)
            val cx = (zx * a.width()).toInt()
            val cy = (zy * a.height()).toInt()
            val l = (cx - size / 2).coerceIn(0, max(0, a.width() - size))
            val t = (cy - size / 2).coerceIn(0, max(0, a.height() - size))
            focusRegion = MeteringRectangle(l, t, size, size, MeteringRectangle.METERING_WEIGHT_MAX - 1)
            aeLock = false

            try {
                applyRepeating()
                if (focusPos == null) {
                    val b = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                    b.addTarget(surface)
                    applyCommon(b, still = false)
                    b.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_START)
                    s.capture(b.build(), null, bgHandler)
                }
                if (lock) {
                    // let exposure settle on the new point, then hold it
                    bgHandler?.postDelayed({ if (focusRegion != null) { aeLock = true; applyRepeating() } }, 450)
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }

        fun resetFocus() {
            focusRegion = null
            aeLock = false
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
        private inner class Shot(
            val spec: CaptureSpec,
            val onCaptured: () -> Unit,
            val onSaved: (Uri?, String?) -> Unit,
            val wantRaw: Boolean,
            val jpegOrient: Int,
            val shotChars: CameraCharacteristics,
            val evBias: Double?,
            val lensLabel: String,
            val focal35: Int
        ) {
            var jpeg: ByteArray? = null
            var raw: PhotoProcessor.RawData? = null
            var result: TotalCaptureResult? = null
            private var done = false
            val watchdog = Runnable { fail("Capture timed out") }

            /** Once the sensor data is in, free the camera for the next shot and develop in the background. */
            @Synchronized fun tryStart() {
                if (done) return
                val bytes = jpeg ?: return
                val res = result ?: return
                if (wantRaw && raw == null) return
                done = true
                bgHandler?.removeCallbacks(watchdog)
                if (capturing === this) capturing = null
                developing.incrementAndGet()
                onCaptured()
                val rawData = raw
                processor.execute { process(bytes, res, rawData) }
            }

            @Synchronized fun fail(msg: String) {
                if (done) return
                done = true
                bgHandler?.removeCallbacks(watchdog)
                if (capturing === this) capturing = null
                if (precapShot === this) precapShot = null
                onCaptured()
                onSaved(null, msg)
            }

            private fun process(bytes: ByteArray, r: TotalCaptureResult, rawData: PhotoProcessor.RawData?) {
                var uri: Uri? = null
                var err: String? = null
                val name = PhotoProcessor.newBaseName()
                try {
                    val focal = r.get(CaptureResult.LENS_FOCAL_LENGTH)
                    val meta = PhotoProcessor.Meta(
                        iso = r.get(CaptureResult.SENSOR_SENSITIVITY),
                        exposureNs = r.get(CaptureResult.SENSOR_EXPOSURE_TIME),
                        fNumber = r.get(CaptureResult.LENS_APERTURE),
                        focalMm = focal,
                        focal35 = focal35,
                        evBias = evBias,
                        look = spec.lookName,
                        lensLabel = lensLabel
                    )
                    val dims = PhotoProcessor.jpegSize(bytes)
                    val me = spec.multi
                    if (me != null) {
                        // one exposure of a sequence: stored (and, on the last frame, blended and saved)
                        val res = me.addFrame(bytes, meta, spec)
                        developing.decrementAndGet()
                        onSaved(res.uri, res.error)
                        return
                    }
                    if (PhotoProcessor.canPassThrough(spec.lutSource, spec.fx, dims[0], dims[1], spec.aspectLong, spec.aspectShort)) {
                        // nothing to change: keep the camera's file bit-for-bit (incl. an Ultra HDR gain map)
                        uri = PhotoProcessor.saveCameraJpeg(context, bytes, meta, name)
                    } else {
                        if (spec.keepOriginal) {
                            // untouched source first, so a processing failure can never lose the shot
                            PhotoProcessor.saveCameraJpeg(context, bytes, meta.copy(look = "ORIGINAL"), name + "_ORIG", PhotoProcessor.ORIGINALS)
                        }
                        val lut = spec.lutSource?.let { LutTable.load(context, it) }
                        val rot = PhotoProcessor.exifRotation(bytes)
                        val bmp = PhotoProcessor.render(bytes, rot, spec.aspectLong, spec.aspectShort, lut, spec.fx)
                        UltraHdr.carryGainmap(bytes, bmp, rot, spec.aspectLong, spec.aspectShort)
                        uri = PhotoProcessor.saveJpeg(context, bmp, meta, name, cameraJpeg = bytes)
                        bmp.recycle()
                    }
                    if (uri == null) err = "Could not save the photo"
                } catch (e: OutOfMemoryError) {
                    err = "Not enough memory for this resolution"
                } catch (e: Exception) {
                    e.printStackTrace()
                    err = "Processing failed"
                }
                rawData?.let { rd ->
                    try {
                        PhotoProcessor.saveDng(
                            context, shotChars, r, rd, PhotoProcessor.exifOrientationFor(jpegOrient), name
                        )
                    } catch (e: Exception) {
                        e.printStackTrace()
                    }
                }
                developing.decrementAndGet()
                onSaved(uri, err)
            }
        }

        fun takePicture(spec: CaptureSpec, onCaptured: () -> Unit, onSaved: (Uri?, String?) -> Unit) {
            val device = cameraDevice
            val s = session
            val rd = jpegReader
            val ch = chars
            val lens = curLens()
            if (device == null || s == null || rd == null || ch == null || lens == null) {
                onCaptured(); onSaved(null, "Camera not ready"); return
            }
            if (capturing != null) { onCaptured(); onSaved(null, "Still taking the last photo"); return }
            if (developing.get() >= 3) { onCaptured(); onSaved(null, "Still developing, one moment"); return }

            val maxRes = maxResNow()
            // a multiple-exposure frame is one layer of a blend: no DNG for it
            val wantRaw = rawReader != null && !maxRes && spec.multi == null
            val evBias = if (manualActive()) null else evSteps * evStepSize
            // field of view as a 35mm-equivalent focal length, including zoom
            val eff = if (lens.equiv > 0) (lens.equiv * zoom).roundToInt() else 0
            val shot = Shot(spec, onCaptured, onSaved, wantRaw, jpegOrientation(), ch, evBias,
                if (eff > 0) "${eff}MM" + (if (front) " FRONT" else "") else lens.label, eff)
            capturing = shot

            val expMs = (if (manualActive()) curExp else max(meterExp, 0L)) / 1_000_000L
            val needFlash = !manualActive() && flashAvailable && (flash == Flash.AUTO || flash == Flash.ON)
            bgHandler?.postDelayed(shot.watchdog, 5000L + expMs * 3 + (if (needFlash) 2500L else 0L))

            if (needFlash) startPrecapture(shot) else captureStill(shot)
        }

        private fun startPrecapture(shot: Shot) {
            val device = cameraDevice
            val s = session
            val surface = previewSurface
            if (device == null || s == null || surface == null) { captureStill(shot); return }
            try {
                val b = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                b.addTarget(surface)
                applyCommon(b, still = false)
                b.set(CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER, CameraMetadata.CONTROL_AE_PRECAPTURE_TRIGGER_START)
                precapFrames = 0
                precapState = 1
                precapShot = shot
                s.capture(b.build(), null, bgHandler)
                bgHandler?.postDelayed(precapTimeout, 1500)
            } catch (e: Exception) {
                e.printStackTrace()
                precapShot = null; precapState = 0
                captureStill(shot)
            }
        }

        /** Runs on the camera thread for every preview result while a flash shot is metering. */
        private fun stepPrecapture(ae: Int?) {
            precapFrames++
            when (precapState) {
                1 -> if (ae == null || ae == CameraMetadata.CONTROL_AE_STATE_PRECAPTURE ||
                    ae == CameraMetadata.CONTROL_AE_STATE_FLASH_REQUIRED || precapFrames > 8) precapState = 2
                2 -> if (ae == null || ae != CameraMetadata.CONTROL_AE_STATE_PRECAPTURE) finishPrecapture()
            }
        }

        private fun finishPrecapture() {
            bgHandler?.removeCallbacks(precapTimeout)
            val shot = precapShot ?: return
            precapShot = null
            precapState = 0
            captureStill(shot)
        }

        private fun cancelPrecapture() {
            bgHandler?.removeCallbacks(precapTimeout)
            precapShot = null
            precapState = 0
        }

        private fun captureStill(shot: Shot) {
            val device = cameraDevice
            val s = session
            val rd = jpegReader
            if (device == null || s == null || rd == null) { shot.fail("Camera not ready"); return }
            try {
                val b = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE)
                b.addTarget(rd.surface)
                val rr = rawReader
                if (shot.wantRaw && rr != null) b.addTarget(rr.surface)
                applyCommon(b, still = true)
                if (maxResNow() && Build.VERSION.SDK_INT >= 31) {
                    b.set(CaptureRequest.SENSOR_PIXEL_MODE, CameraMetadata.SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION)
                }
                s.capture(b.build(), object : CameraCaptureSession.CaptureCallback() {
                    override fun onCaptureCompleted(
                        session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult
                    ) {
                        shot.result = result
                        shot.tryStart()
                    }
                    override fun onCaptureFailed(
                        session: CameraCaptureSession, request: CaptureRequest, failure: CaptureFailure
                    ) {
                        shot.fail("Capture failed")
                    }
                }, bgHandler)
            } catch (e: Exception) {
                e.printStackTrace()
                shot.fail("Capture error")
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
            val shot = capturing ?: return
            if (bytes == null) { shot.fail("Could not read the photo"); return }
            shot.jpeg = bytes
            shot.tryStart()
        }

        private fun onRawAvailable(r: ImageReader) {
            val img = try { r.acquireNextImage() } catch (e: Exception) { null } ?: return
            val shot = capturing
            if (shot == null || !shot.wantRaw) { img.close(); return }
            val data = try { PhotoProcessor.copyRaw(img) } catch (e: Throwable) { null } finally { img.close() }
            if (data == null) { shot.fail("Could not read the RAW data"); return }
            shot.raw = data
            shot.tryStart()
        }

        // ---------- GL helpers ----------
        private fun loadLutTexture(source: String): Int {
            val bmp = LutLibrary.open(context, source).use { BitmapFactory.decodeStream(it) }
                ?: throw IllegalStateException("Could not read LUT")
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
            /** display-gamma byte -> linear light (approx. sRGB). */
            private val LIN = DoubleArray(256) { (it / 255.0).pow(2.2) }
            private val MID_GREY_LIN = 0.46.pow(2.2)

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
                uniform vec2 uScale;
                varying vec2 vTexCoord;
                varying vec2 vUv;
                void main() {
                    gl_Position = aPosition;
                    vUv = aTexCoord;
                    // Crop (cover-scale) in screen space, then let the camera's own transform map it
                    // onto the texture: that transform already includes the sensor rotation, the OES
                    // flip, and the mirror for the front camera.
                    vec2 uv = (aTexCoord - vec2(0.5)) * uScale + vec2(0.5);
                    vTexCoord = (uStMatrix * vec4(uv, 0.0, 1.0)).xy;
                }
            """

            private const val BLUR_VERT = """
                attribute vec4 aPosition;
                attribute vec2 aTexCoord;
                varying vec2 vUv;
                void main() { gl_Position = aPosition; vUv = aTexCoord; }
            """

            private const val BLUR_FRAG = """
                #ifdef GL_FRAGMENT_PRECISION_HIGH
                precision highp float;
                #else
                precision mediump float;
                #endif
                varying vec2 vUv;
                uniform sampler2D uTex;
                uniform vec2 uStep;
                void main() {
                    // 9 taps, gaussian with sigma = 2 taps
                    vec3 c = texture2D(uTex, vUv).rgb * 0.2042;
                    c += (texture2D(uTex, vUv + uStep).rgb + texture2D(uTex, vUv - uStep).rgb) * 0.1802;
                    c += (texture2D(uTex, vUv + uStep * 2.0).rgb + texture2D(uTex, vUv - uStep * 2.0).rgb) * 0.1238;
                    c += (texture2D(uTex, vUv + uStep * 3.0).rgb + texture2D(uTex, vUv - uStep * 3.0).rgb) * 0.0663;
                    c += (texture2D(uTex, vUv + uStep * 4.0).rgb + texture2D(uTex, vUv - uStep * 4.0).rgb) * 0.0276;
                    gl_FragColor = vec4(c, 1.0);
                }
            """

            // Liquid Glass: SDF rounded-rect mask over the blurred scene texture.
            // Refraction bends sampling near edges (SDF gradient), centre stays clear;
            // saturation boost, 25% dark tint, 1dp gradient rim + inner highlight.
            private const val GLASS_FRAG = """
                #ifdef GL_FRAGMENT_PRECISION_HIGH
                precision highp float;
                #else
                precision mediump float;
                #endif
                uniform sampler2D uScene;
                uniform vec2 uSurface;
                uniform vec4 uCrop;    // x, yTop, w, h (surface px, top origin)
                uniform vec4 uRegion;  // x, yTop, w, h (surface px, top origin)
                uniform vec4 uParams;  // radius, press, amber, ambient
                varying vec2 vUv;
                float sdRoundRect(vec2 p, vec2 halfSize, float r) {
                    vec2 q = abs(p) - halfSize + r;
                    return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
                }
                vec3 saturate(vec3 c, float s) {
                    float l = dot(c, vec3(0.2126, 0.7152, 0.0722));
                    return clamp(mix(vec3(l), c, s), 0.0, 1.0);
                }
                void main() {
                    // fragment in top-origin surface px
                    vec2 sp = vec2(gl_FragCoord.x, uSurface.y - gl_FragCoord.y);
                    vec2 uv = vec2((sp.x - uCrop.x) / uCrop.z, 1.0 - (sp.y - uCrop.y) / uCrop.w);
                    if (uParams.w > 0.5) {
                        vec3 amb = saturate(texture2D(uScene, clamp(uv, 0.001, 0.999)).rgb, 1.12);
                        gl_FragColor = vec4(amb * 0.42, 1.0);
                        return;
                    }
                    vec2 local = sp - uRegion.xy;
                    vec2 halfSize = uRegion.zw * 0.5;
                    float radius = min(uParams.x, min(halfSize.x, halfSize.y));
                    float d = sdRoundRect(local - halfSize, halfSize, radius);
                    float alpha = 1.0 - smoothstep(-1.0, 0.5, d);
                    if (alpha <= 0.001) discard;
                    // refraction: strongest within ~18px of the edge, clear centre
                    float edge = 1.0 - smoothstep(0.0, 18.0, -d);
                    vec2 grad = normalize(local - halfSize + vec2(0.001));
                    vec2 ruv = uv + grad * edge * edge * 0.028;
                    vec3 col = saturate(texture2D(uScene, clamp(ruv, 0.001, 0.999)).rgb, 1.15);
                    col = mix(col, vec3(0.0), 0.25);              // dark tint for icon legibility
                    if (uParams.z > 0.5) col = mix(col, vec3(0.95, 0.84, 0.46), 0.42);
                    col += uParams.y * 0.12;                       // press brightening
                    // soft inner highlight near the top
                    float inner = smoothstep(14.0, 0.0, local.y) * smoothstep(0.0, 6.0, -d);
                    col += inner * 0.08;
                    // 1dp gradient rim, brighter top-left and bottom-right
                    float rimBand = smoothstep(2.2, 0.8, abs(d + 0.8));
                    float rimGrad = 0.35 + 0.65 * abs((local.x / uRegion.z) - (local.y / uRegion.w));
                    col += rimBand * rimGrad * (0.35 + 0.30 * uParams.y);
                    gl_FragColor = vec4(col, alpha);
                }
            """

            private const val FRAG = """
                #extension GL_OES_EGL_image_external : require
                #ifdef GL_FRAGMENT_PRECISION_HIGH
                precision highp float;
                #else
                precision mediump float;
                #endif
                varying vec2 vTexCoord;
                uniform samplerExternalOES uCameraTex;
                uniform sampler2D uLutTex;
                uniform float uUseLut;
                uniform float uLutMix;
                uniform float uPeak;
                uniform float uZebra;
                uniform vec2 uTexel;
                uniform vec4 uFx1;   // blur, bloom, halation, vignette
                uniform vec4 uFx2;   // grain, grain cell (px), grain blur, has blur texture
                uniform vec2 uSeed;
                uniform sampler2D uBlurTex;
                uniform sampler2D uNoiseN;
                uniform sampler2D uNoiseL;
                uniform sampler2D uGhostTex;
                uniform vec4 uGhostP;     // mode (0 = off), frames already shot, mirror, -
                uniform vec4 uGhostRect;  // crop of the ghost: offset xy, size zw
                uniform vec4 uMeP;        // silhouette threshold, edge softness, invert, strength
                varying vec2 vUv;
                vec3 screen(vec3 a, vec3 b) { return vec3(1.0) - (vec3(1.0) - a) * (vec3(1.0) - b); }
                vec3 applyLut(vec3 color) {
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
                    return mix(n1, n2, fract(blueColor)).rgb;
                }
                float luma(vec3 c) { return dot(c, vec3(0.299, 0.587, 0.114)); }
                // multiple exposure: same formulas as ExposureBlend.kt (gamma 2.2 light maths)
                vec3 meMode(vec3 live, vec3 g, float mode, float k) {
                    if (mode < 1.5) return pow(min(pow(live, vec3(2.2)) + pow(g, vec3(2.2)), vec3(1.0)), vec3(1.0 / 2.2));
                    if (mode < 2.5) return pow((pow(g, vec3(2.2)) * k + pow(live, vec3(2.2))) / (k + 1.0), vec3(1.0 / 2.2));
                    if (mode < 3.5) return luma(live) > luma(g) ? live : g;
                    if (mode < 4.5) return luma(live) < luma(g) ? live : g;
                    if (mode < 5.5) return vec3(1.0) - (vec3(1.0) - live) * (vec3(1.0) - g);
                    // silhouette: the held frame's dark shapes (or bright, inverted) take the live image
                    float m = smoothstep(uMeP.x - uMeP.y * 0.5, uMeP.x + uMeP.y * 0.5, luma(g));
                    if (uMeP.z < 0.5) m = 1.0 - m;
                    return mix(g, live, m);
                }
                vec3 meBlend(vec3 live, vec3 g, float mode, float k) {
                    return mix(g, meMode(live, g, mode, k), uMeP.w);
                }
                void main() {
                    vec3 col = texture2D(uCameraTex, vTexCoord).rgb;
                    if (uGhostP.x > 0.5) {
                        vec2 gu = vec2(uGhostP.z > 0.5 ? 1.0 - vUv.x : vUv.x, 1.0 - vUv.y);
                        vec3 g = texture2D(uGhostTex, uGhostRect.xy + gu * uGhostRect.zw).rgb;
                        col = meBlend(clamp(col, 0.0, 1.0), g, uGhostP.x, max(uGhostP.y, 1.0));
                    }
                    if (uUseLut > 0.5) col = mix(col, applyLut(clamp(col, 0.0, 1.0)), uLutMix);
                    // film effects: same formulas as Effects.kt (CPU photo path)
                    if (uFx2.w > 0.5) {
                        vec3 b = texture2D(uBlurTex, vUv).rgb;
                        col = mix(col, b, uFx1.x * 0.85);
                        float lb = luma(b);
                        if (uFx1.y > 0.001) col = screen(col, b * (smoothstep(0.55, 1.0, lb) * uFx1.y * 0.6));
                        if (uFx1.z > 0.001) col = screen(col, vec3(1.0, 0.35, 0.15) * (smoothstep(0.7, 1.0, lb) * uFx1.z * 0.7));
                    }
                    if (uFx1.w > 0.001) {
                        vec2 q = (vUv - 0.5) * 2.0;
                        float dv = length(q) / 1.4142;
                        col *= 1.0 - uFx1.w * 0.6 * smoothstep(0.35, 1.0, dv);
                    }
                    if (uFx2.x > 0.001) {
                        vec2 p = gl_FragCoord.xy / uFx2.y + uSeed;
                        float ns = texture2D(uNoiseN, p / 256.0).r * 2.0 - 1.0;
                        float nl = texture2D(uNoiseL, p / 256.0).r * 2.0 - 1.0;
                        float n = mix(ns, nl, uFx2.z);
                        float lg = luma(col);
                        col += vec3(n * uFx2.x * 0.14 * (0.35 + 0.65 * (1.0 - abs(2.0 * lg - 1.0))));
                    }
                    if (uZebra > 0.5 && luma(col) > 0.96) {
                        float s = mod(floor((gl_FragCoord.x + gl_FragCoord.y) / 7.0), 2.0);
                        col = mix(col, vec3(0.0), s * 0.8);
                    }
                    if (uPeak > 0.5) {
                        float l = luma(texture2D(uCameraTex, vTexCoord + vec2(uTexel.x, 0.0)).rgb);
                        float r = luma(texture2D(uCameraTex, vTexCoord - vec2(uTexel.x, 0.0)).rgb);
                        float u = luma(texture2D(uCameraTex, vTexCoord + vec2(0.0, uTexel.y)).rgb);
                        float d = luma(texture2D(uCameraTex, vTexCoord - vec2(0.0, uTexel.y)).rgb);
                        float e = abs(l - r) + abs(u - d);
                        if (e > 0.22) col = mix(col, vec3(0.843, 0.098, 0.129), 0.9);
                    }
                    gl_FragColor = vec4(clamp(col, 0.0, 1.0), 1.0);
                }
            """
        }
    }
}
