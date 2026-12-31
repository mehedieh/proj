package com.mehedi.fndrcam

import android.Manifest
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.hardware.camera2.CameraMetadata
import android.media.MediaActionSound
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import android.util.Size
import android.view.GestureDetector
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.OrientationEventListener
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.R as MaterialR
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.mehedi.fndrcam.databinding.ActivityMainBinding
import androidx.activity.viewModels
import com.mehedi.fndrcam.ui.compose.*
import com.mehedi.fndrcam.editor.ui.MatteSwitch
import com.mehedi.fndrcam.pro.*
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {

    private lateinit var b: ActivityMainBinding
    private val composeVm: CameraControlsViewModel by viewModels()
    private var galleryBitmap: Bitmap? = null
    private var histogramLevels: List<Float> = emptyList()
    private lateinit var prefs: SharedPreferences

    /** What the PRO ruler controls. EV and white balance have their own cards. */
    private enum class Pro(val label: String) { ZOOM("ZOOM"), SS("SHUTTER"), ISO("ISO"), FOCUS("FOCUS") }

    private val yellow = Color.parseColor("#E9CE8C")   // pale film-yellow accent, used sparingly
    private val ink = Color.parseColor("#EDEAE4")
    private val warmGrey = Color.parseColor("#9A968E")
    private val green = Color.parseColor("#E9CE8C")
    private val needleRed = Color.parseColor("#C94F42")
    private val dim = Color.argb(140, 237, 234, 228)

    // ---------- recipes ----------
    private var looks = listOf<Look>()
    private var lookId = LutLibrary.DEFAULT_ID
    private var fx = FxParams()
    private lateinit var lookAdapter: LookAdapter
    /** What the deck's top slot shows. */
    private enum class Slot { EXPOSURE, DIAL, LOOKS }
    /** Which setting the ruler controls while [Slot.DIAL] is open. */
    private enum class Dial(val label: String) { EV("EV"), SS("SHUTTER"), ISO("ISO"), FOCUS("FOCUS"), WB("WB") }
    private var slot = Slot.EXPOSURE
    private var dialKind = Dial.EV
    private var cleanUi = false
    private var sessionShots = 0
    private var customSlot = 0                 // 0 = C1, 1 = C2

    // recipe editor
    private var editorOpen = false
    private var editorOriginal = FxParams()
    private val sliders = mutableListOf<Pair<RecipeSlider, (FxParams) -> Int>>()
    private val borderSegs = mutableListOf<TextView>()

    // (label, long side, short side). 4:3 is the sensor's native shape = most pixels.
    private val aspects = listOf(
        Triple("4:3", 4, 3), Triple("3:2", 3, 2), Triple("16:9", 16, 9),
        Triple("1:1", 1, 1), Triple("XPAN", 65, 24)
    )
    private var aspectIdx = 0

    private var resList = listOf<CameraGLView.Res>()
    private var resIdx = 0
    private var caps: CameraGLView.Caps? = null

    // ---------- exposure / focus / wb ----------
    private var evSteps = 0
    private var isoList = listOf<Int>()
    private var isoIdx = 0
    private var isoAuto = true
    private var ssList = listOf<Double>()     // seconds
    private var ssIdx = 0
    private var ssAuto = true
    private var wbKelvin: Int? = null
    private var wbTint = 0
    /** Explicit AWB preset (CONTROL_AWB_MODE_*); overrides Kelvin/tint until either changes. */
    private var wbPreset: Int? = null
    private var dialParam = DialParam.EV
    private var focusAuto = true
    private var focusIdx = 0                  // 0 = infinity .. 100 = closest
    private var liveIso: Int? = null
    private var liveExp: Long? = null
    private var liveFNumber: Float? = null
    private var liveFocus: Float? = null
    private var meterOffset = 0f
    private var tapFocusActive = false
    private var aeAfLocked = false

    // ---------- right dial: Exposure / WB presets / AUTO ----------
    private val wbPresetDefs = listOf(
        CameraMetadata.CONTROL_AWB_MODE_DAYLIGHT to "Daylight",
        CameraMetadata.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT to "Cloudy",
        CameraMetadata.CONTROL_AWB_MODE_SHADE to "Shade",
        CameraMetadata.CONTROL_AWB_MODE_INCANDESCENT to "Tungsten",
        CameraMetadata.CONTROL_AWB_MODE_FLUORESCENT to "Fluorescent"
    )

    private fun supportedWbPresets(): List<Pair<Int, String>> {
        val modes = caps?.awbModes ?: return emptyList()
        return wbPresetDefs.filter { it.first in modes }
    }

    private fun wbPresetName(): String? =
        wbPresetDefs.firstOrNull { it.first == wbPreset }?.second

    private fun setWbPreset(mode: Int?) {
        wbPreset = mode
        b.cameraView.setWbPreset(mode)
        updateWbCard()
        updateExposureKeys()
        syncCompose()
    }

    private fun onDialStep(dir: Int) {
        when (dialParam) {
            DialParam.EV -> {
                val lo = caps?.evMin ?: 0; val hi = caps?.evMax ?: 0
                if (hi <= lo) return
                evSteps = (evSteps + dir).coerceIn(lo, hi)
                b.cameraView.setEvSteps(evSteps)
                configureEvDial()
            }
            DialParam.WB -> {
                val presets = supportedWbPresets()
                if (presets.isEmpty()) { toast("White balance presets aren't supported here"); return }
                val cur = presets.indexOfFirst { it.first == wbPreset }
                val next = if (cur < 0) {
                    if (dir > 0) 0 else presets.lastIndex
                } else (cur + dir).coerceIn(0, presets.lastIndex)
                setWbPreset(presets[next].first)
                return
            }
        }
        syncCompose()
    }

    private fun onDialAuto() {
        when (dialParam) {
            DialParam.EV -> {
                evSteps = 0
                b.cameraView.setEvSteps(0)
                configureEvDial()
                toast("EV: 0")
            }
            DialParam.WB -> { setWbAuto(); toast("White balance: auto") }
        }
        syncCompose()
    }

    private fun dialAutoActive(): Boolean = when (dialParam) {
        DialParam.EV -> evSteps == 0
        DialParam.WB -> wbPreset == null && wbKelvin == null
    }

    private fun dialValueLabel(): String = when (dialParam) {
        DialParam.EV -> {
            val step = caps?.evStep ?: 0.5
            val ev = evSteps * step
            (if (ev > 0.01) "+" else if (ev < -0.01) "-" else "") +
                String.format(Locale.US, "%.1f EV", abs(ev))
        }
        DialParam.WB -> wbPresetName() ?: wbKelvin?.let { "${it}K" } ?: "AUTO"
    }

    // ---------- zoom ----------
    private var zoomInfo: CameraGLView.ZoomInfo? = null
    private var zoomCur = 1f
    private var zoomValues = FloatArray(0)
    private var zoomStops = listOf<Float>()
    private val zoomStopViews = mutableListOf<TextView>()
    private var zoomAnim: ValueAnimator? = null
    private var lastDialZoomAt = 0L

    // ---------- toggles (persisted) ----------
    private var flash = CameraGLView.Flash.OFF
    private val timers = listOf(0, 3, 5, 10)
    private var timerIdx = 0
    private var gridMode = OverlayView.GRID_OFF
    private var levelOn = true
    private var histOn = true
    private var peakMode = 0                  // 0 auto (manual focus), 1 always, 2 off
    private var zebraOn = false
    private var soundOn = true
    private var volumeAction = 0              // 0 shutter, 1 zoom, 2 off
    private var rawOn = false
    private var ultraHdrOn = false
    private var keepOriginal = true
    /** Look picker: true = grade baked into saved photo; false = Preview Only (saved photo ungraded). */
    private var bakedIn = true
    private var favLooks: Set<String> = emptySet()
    private var processingMode = ProcessingMode.NATURAL
    private var dreLevel = DreLevel.OFF

    // multiple exposure
    private var meOn = false
    private var meParams = MeParams()
    private val meMode: BlendMode get() = meParams.mode
    private var meTarget = 2
    private var meReviewOn = true
    /** seconds between automatic exposures after the first press (0 = off): motion / ICM blends */
    private var meAutoIdx = 0
    private val meAutoSecs = floatArrayOf(0f, 0.5f, 1f, 2f, 3f)
    private var meAutoLeft = 0
    private val meAutoShot = Runnable { if (meAutoLeft > 0 && meOn && !capturingNow) capture() }
    /** Lives in the companion so a half-shot sequence survives the activity being recreated. */
    private var meSession: MultiExposure?
        get() = heldMe
        set(v) { heldMe = v }
    private var front = false

    // ---------- CKMRA pro: plates / modes / profiles / video ----------
    private lateinit var profileStore: ProfileStore
    private lateinit var modeStore: ModeStore
    private lateinit var plateStore: PlateStore
    private var plateId = PlateId.PROFESSIONAL
    private var modeCode = CameraMode.NT
    private var profileName = ""
    private var photoFormat = "JPEG"          // JPEG / HEIF / TIFF (RAW is its own toggle)
    private var clipOn = false
    private var waveformOn = false
    private var desqueeze = 1f
    private var orientationLocked = false
    private var waveformLevels: List<Float> = emptyList()
    private var clipLabel = ""
    private var videoEngine: VideoEngine? = null
    private var audioMeter: AudioLevelMeter? = null
    private var audioDb = -60f
    private var recording = false
    private var recFile: java.io.File? = null
    private var videoFps = 30
    private var videoResLabel = "4K"
    private var videoCodec = VideoCodec.H264
    private var videoProfile = VideoProfile.STANDARD
    private val recTick = object : Runnable {
        override fun run() { if (recording) { syncCompose(); ui.postDelayed(this, 500) } }
    }

    // ---------- capture ----------
    private var pro = Pro.SS
    private var capturingNow = false
    private var pendingSaves = 0
    private var counting = false
    private var countdown = 0

    private val ui = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var sound: MediaActionSound? = null
    private var orientationListener: OrientationEventListener? = null
    private var uiRotation = 0f

    private val tick = Runnable { tickCountdown() }
    private val refreshThumbs = object : Runnable {
        override fun run() {
            if (slot != Slot.LOOKS || editorOpen) return
            b.cameraView.requestThumb()
            ui.postDelayed(this, 3000)
        }
    }

    private val requestPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) b.cameraView.onResumeView() else showPermissionDialog()
    }

    private fun showPermissionDialog() {
        val permanent = !shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("Camera permission needed")
            .setMessage("CKMRA needs the camera to show the viewfinder and take photos. " +
                "Nothing is recorded or sent anywhere; photos stay on this device.")
            .setPositiveButton(if (permanent) "Open settings" else "Allow camera") { _, _ ->
                if (permanent) startActivity(Intent(
                    android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", packageName, null)))
                else requestPermission.launch(Manifest.permission.CAMERA)
            }
            .setNegativeButton("Not now", null)
            .show()
    }

    private val pickCube = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) importCubes(uris)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)
        SystemBars.fit(this, b.root)
        onBackPressedDispatcher.addCallback(this, backCallback)
        prefs = getSharedPreferences("ckmra", MODE_PRIVATE)
        loadPrefs()
        profileStore = ProfileStore(this); modeStore = ModeStore(this); plateStore = PlateStore(this)
        plateId = plateStore.activeId(); modeCode = modeStore.activeMode()
        profileName = profileStore.active()?.name ?: ""
        photoFormat = prefs.getString("photoFormat", "JPEG") ?: "JPEG"
        clipOn = prefs.getBoolean("clipOn", false)
        desqueeze = prefs.getFloat("desqueeze", 1f)
        videoFps = prefs.getInt("videoFps", 30)
        videoResLabel = prefs.getString("videoRes", "4K") ?: "4K"
        videoCodec = VideoCodec.entries.firstOrNull { it.name == prefs.getString("videoCodec", "H264") } ?: VideoCodec.H264
        videoProfile = VideoProfile.entries.firstOrNull { it.name == prefs.getString("videoProfile", "STANDARD") } ?: VideoProfile.STANDARD

        sound = MediaActionSound().apply { load(MediaActionSound.SHUTTER_CLICK) }

        b.cameraView.onCaps = { c -> runOnUiThread { onCapsReady(c) } }
        b.cameraView.onResolutions = { list, sel -> runOnUiThread { onResolutionsReady(list, sel) } }
        b.cameraView.onZoom = { z -> runOnUiThread { onZoomReport(z) } }
        b.cameraView.onCameraError = { msg -> runOnUiThread { toast(msg) } }
        b.cameraView.onMeter = { m -> runOnUiThread { onMeter(m) } }
        b.cameraView.onHistogram = { h, off -> runOnUiThread { onHistogram(h, off) } }
        b.cameraView.onRgbHistogram = { r, g, bch -> runOnUiThread { if (histOn) b.histogram.setRgbData(r, g, bch) } }
        b.cameraView.onThumb = { bmp -> onThumb(bmp) }
        b.cameraView.onMonitors = { wave, hi, lo -> runOnUiThread {
            waveformLevels = wave.toList()
            clipLabel = if (clipOn) String.format(Locale.US, "HI %.1f%% · LO %.1f%%", hi, lo) else ""
            if (plateId == PlateId.ADVANCED || recording) syncCompose()
        } }
        b.cameraView.setClipping(clipOn)
        b.cameraView.setDesqueeze(desqueeze)

        // recipes
        lookAdapter = LookAdapter(
            onPick = { applyLook(it, fromUser = true) },
            onEdit = { openEditor() },
            onImport = { launchImport() },
            onLongPress = { confirmDeleteLook(it) }
        )
        b.lookStrip.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        b.lookStrip.adapter = lookAdapter
        reloadLooks()

        // dials
        b.dial.listener = object : RulerDial.Listener {
            override fun onDialChanged(index: Int, fromUser: Boolean) { if (fromUser) onProDial(index) }
            override fun onDialSettled(index: Int) { onProDialSettled(index) }
        }
        for (d in listOf(b.dial, b.evDial)) {
            d.mono = false; d.pointer = true; d.accent = yellow; d.readoutColor = ink
        }
        b.evDial.showReadout = true
        b.evDial.showLabels = false
        b.histogram.line = true
        b.evDial.listener = object : RulerDial.Listener {
            override fun onDialChanged(index: Int, fromUser: Boolean) {
                if (!fromUser) return
                evSteps = index + (caps?.evMin ?: 0)
                b.cameraView.setEvSteps(evSteps)
                updateEvCard()
            }
            override fun onDialSettled(index: Int) {}
        }
        b.wbPad.listener = { k, t, done -> onWbPad(k, t, done) }

        // push persisted state into the camera
        applyAspect()
        b.cameraView.setFlash(flash)
        b.cameraView.setZebra(zebraOn)
        b.overlay.grid = gridMode
        b.overlay.levelOn = levelOn
        b.histogram.visibility = if (histOn) View.VISIBLE else View.INVISIBLE
        updatePeaking()
        updateChips()
        showSlot(Slot.EXPOSURE)
        updateCustomKey()
        configureProDial()
        configureEvDial()
        updateWbCard()

        // ---- top bar ----
        b.settingsBtn.setOnClickListener { showSettings() }
        b.resChip.setOnClickListener { cycleResolution() }
        b.rawChip.setOnClickListener { toggleRaw() }
        b.gridBtn.setOnClickListener {
            gridMode = (gridMode + 1) % OverlayView.GRID_NAMES.size
            if (!cleanUi) b.overlay.grid = gridMode
            savePrefs(); updateChips(); tickHaptic(it)
            toast("Guides: " + OverlayView.GRID_NAMES[gridMode])
        }

        // ---- deck: exposure keys ----
        b.aeBtn.setOnClickListener { onAeKey(); tickHaptic(it) }
        b.evCell.setOnClickListener { openDial(Dial.EV); tickHaptic(it) }
        b.ssCell.setOnClickListener { openDial(Dial.SS); tickHaptic(it) }
        b.isoCell.setOnClickListener { openDial(Dial.ISO); tickHaptic(it) }
        b.awbBtn.setOnClickListener { openDial(Dial.WB); tickHaptic(it) }
        b.awbBtn.setOnLongClickListener { setWbAuto(); toast("White balance: auto"); true }
        b.tintCell.setOnClickListener { openDial(Dial.WB); tickHaptic(it) }
        b.afBtn.setOnClickListener { openDial(Dial.FOCUS); tickHaptic(it) }
        b.afBtn.setOnLongClickListener { dialKind = Dial.FOCUS; resetDial(); true }
        b.paramKey.setOnClickListener { resetDial() }
        b.dialDone.setOnClickListener { showSlot(Slot.EXPOSURE); tickHaptic(it) }

        // ---- deck: shutter well ----
        b.centerBtn.setOnClickListener { releaseFocus(); tickHaptic(it); toast("Focus and metering: centre") }
        b.customKey.setOnClickListener { switchCustom(); tickHaptic(it) }
        b.customKey.setOnLongClickListener { saveCustom(); true }
        b.shutterButton.setOnClickListener { onShutter() }
        b.timerBtn.setOnClickListener { timerIdx = (timerIdx + 1) % timers.size; savePrefs(); updateChips(); tickHaptic(it) }
        b.flashBtn.setOnClickListener { cycleFlash() }

        // ---- deck: bottom row ----
        b.hideBtn.setOnClickListener { setCleanUi(!cleanUi); tickHaptic(it) }
        b.galleryBox.setOnClickListener { startActivity(Intent(this, GalleryActivity::class.java)) }
        b.lookChip.setOnClickListener { showSlot(if (slot == Slot.LOOKS) Slot.EXPOSURE else Slot.LOOKS); tickHaptic(it) }
        b.lookChip.setOnLongClickListener { openEditor(); true }
        b.flipBtn.setOnClickListener { flipCamera() }

        // ---- format pill ----
        b.aspectBtn.setOnClickListener { aspectIdx = (aspectIdx + 1) % aspects.size; applyAspect(); savePrefs(); tickHaptic(it) }
        b.afBadge.setOnClickListener { releaseFocus() }
        b.meBadge.setOnClickListener { showMeActions() }

        // ---- editor ----
        buildEditor()
        b.editorCancel.setOnClickListener { closeEditor(save = false) }
        b.editorDone.setOnClickListener { closeEditor(save = true) }
        b.editorReset.setOnClickListener {
            currentLook()?.let { setFx(it.fx) }
            syncEditor()
            tickHaptic(it)
        }

        setupComposeControls()

        // ---- viewfinder gestures: tap = focus, long-press = AE/AF lock, pinch = zoom ----
        val tapDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true
            override fun onSingleTapUp(e: MotionEvent): Boolean { tapToFocus(e.x, e.y, lock = false); return true }
            override fun onLongPress(e: MotionEvent) { tapToFocus(e.x, e.y, lock = true) }
        })
        val scaleDetector = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean { zoomAnim?.cancel(); return true }
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                requestZoom(zoomCur * detector.scaleFactor, settle = false)
                return true
            }
            override fun onScaleEnd(detector: ScaleGestureDetector) { requestZoom(zoomCur, settle = true) }
        })
        b.cameraView.setOnTouchListener { v, ev ->
            scaleDetector.onTouchEvent(ev)
            if (!scaleDetector.isInProgress && ev.pointerCount == 1) tapDetector.onTouchEvent(ev)
            if (ev.actionMasked == MotionEvent.ACTION_UP) v.performClick()
            true
        }

        b.overlay.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> positionFrameOverlays() }

        orientationListener = object : OrientationEventListener(this) {
            override fun onOrientationChanged(o: Int) {
                if (o == ORIENTATION_UNKNOWN) return
                val rounded = ((o + 45) / 90 * 90) % 360
                b.cameraView.setDeviceOrientation(rounded)
                b.overlay.setLevel((((o + 45) % 90) - 45).toFloat())
                rotateIcons(rounded)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            b.cameraView.onResumeView()
        } else {
            requestPermission.launch(Manifest.permission.CAMERA)
        }
        applyPreviewFrame()
        orientationListener?.let { if (it.canDetectOrientation()) it.enable() }
        loadLatestThumb()
        updateShotsLeft()
        io.execute { RecycleBin.purgeExpired(this); RecycleBin.schedule(this) }
        ui.removeCallbacks(refreshThumbs)
        ui.postDelayed(refreshThumbs, 800)
    }

    override fun onPause() {
        if (recording) stopRecording()
        cancelCountdown()
        ui.removeCallbacks(refreshThumbs)
        orientationListener?.disable()
        b.cameraView.onPauseView()
        capturingNow = false
        setBusyUi()
        super.onPause()
    }

    override fun onDestroy() {
        // leaving the camera drops an unfinished multiple exposure (sources in Originals stay);
        // a recreated activity (theme / display change) keeps it
        meSession?.onChanged = null
        if (isFinishing) { meSession?.discard(); meSession = null }
        sound?.release()
        io.shutdown()
        super.onDestroy()
    }

    /**
     * Back closes the open editor / control slot / clean view first. Uses the back dispatcher:
     * apps targeting Android 16 no longer get onBackPressed() calls.
     */
    private val backCallback = object : androidx.activity.OnBackPressedCallback(true) {
        override fun handleOnBackPressed() {
            if (editorOpen) { closeEditor(save = false); return }
            // never lose a half-shot multiple exposure to a stray back gesture
            if ((meSession?.count ?: 0) > 0) { showMeActions(); return }
            if (slot != Slot.EXPOSURE) { showSlot(Slot.EXPOSURE); return }
            if (cleanUi) { setCleanUi(false); return }
            isEnabled = false
            onBackPressedDispatcher.onBackPressed()
            isEnabled = true
        }
    }

    // ---------- Jetpack Compose controls (hosted over Camera2/GL preview) ----------
    private var composeReady = false
    private fun syncComposeLater() { if (composeReady) ui.post { syncCompose() } }

    private fun setupComposeControls() {
        // XML top bar / deck / zoom row are replaced by Compose; IDs stay for state logic.
        b.topBar.visibility = View.GONE
        b.deck.visibility = View.GONE
        b.zoomRow.visibility = View.GONE
        b.composeControls.setContent {
            CameraControls(composeVm.state, CameraActions(
                onFlash = { cycleFlash() },
                onFlip = { flipCamera() },
                onFormat = { cycleResolution() },
                onRaw = { toggleRaw() },
                onAspect = { aspectIdx = (aspectIdx + 1) % aspects.size; applyAspect(); savePrefs() },
                onGrid = { b.gridBtn.performClick() },
                onFilterLibrary = { showSlot(if (slot == Slot.LOOKS) Slot.EXPOSURE else Slot.LOOKS) },
                onZoomStop = { animateZoomTo(it) },
                onZoomSwipe = { requestZoom(zoomCur * it, settle = false) },
                onParam = { param ->
                    openDial(when (param) {
                        ReadoutParam.EV -> Dial.EV; ReadoutParam.SHUTTER -> Dial.SS
                        ReadoutParam.KELVIN, ReadoutParam.TINT -> Dial.WB
                        ReadoutParam.ISO -> Dial.ISO; ReadoutParam.FOCUS -> Dial.FOCUS
                    })
                },
                onModeChip = { onAeKey() },
                onSliderFraction = { onComposeSlider(it) },
                onSliderReset = { resetDial() },
                onSliderDone = { showSlot(Slot.EXPOSURE) },
                onTimer = { timerIdx = (timerIdx + 1) % timers.size; savePrefs(); updateChips() },
                onTimerSelect = { sec ->
                    timerIdx = timers.indexOf(sec).coerceAtLeast(0)
                    savePrefs(); updateChips(); syncCompose()
                },
                onDialParam = { param -> dialParam = param; syncCompose() },
                onDialStep = { dir -> onDialStep(dir) },
                onDialAuto = { onDialAuto() },
                onDial = { mode ->
                    when (mode) {
                        DialMode.AUTO -> { onAeKey(); showSlot(Slot.EXPOSURE) }
                        DialMode.M -> openDial(Dial.SS)
                        DialMode.WB -> openDial(Dial.WB)
                        DialMode.EV -> openDial(Dial.EV)
                    }
                },
                onWheelStep = { onComposeWheel(it) },
                onGallery = { startActivity(Intent(this, GalleryActivity::class.java)) },
                onShutter = { onShutter() },
                onLook = { showSlot(if (slot == Slot.LOOKS) Slot.EXPOSURE else Slot.LOOKS) },
                onLookLong = { openEditor() },
                onPickLook = { id -> looks.firstOrNull { it.id == id }?.let { applyLook(it, fromUser = true); syncCompose() } },
                onEditLook = { openEditor() },
                onSettings = { showSettings() },
                onCentre = { releaseFocus(); toast("Focus and metering: centre") },
                onCustom = { switchCustom() },
                onCustomLong = { saveCustom() },
                onClean = { setCleanUi(!cleanUi) },
                onFlashMode = { setFlashMode(it) },
                onGridSwitch = { on -> setGridSwitch(on) },
                onHist = { setHistOn(!histOn) },
                onPlateSelect = { label -> plateId = plateStore.setActive(when (label) { "MIN" -> PlateId.MINIMAL; "ADV" -> PlateId.ADVANCED; else -> PlateId.PROFESSIONAL }).id; syncCompose() },
                onPlate = { plateId = plateStore.cycle().id; toast("Action Plate: " + plateId.name.lowercase(Locale.US).replaceFirstChar { it.uppercase() }); syncCompose() },
                onModeCode = { code -> setModeCode(CameraMode.fromCode(code)) },
                onProfile = { showProfiles() },
                onActivateProfile = { id -> profileStore.get(id)?.let { applyProfile(it) } },
                onNewProfile = { saveCurrentProfileDialog() },
                onExposurePriority = { setExposurePriority(it) },
                onFocusToggle = { toggleFocusMode() },
                onPhotoFormat = {
                    photoFormat = when (photoFormat) { "JPEG" -> "HEIF"; "HEIF" -> "TIFF"; else -> "JPEG" }
                    prefs.edit().putString("photoFormat", photoFormat).apply()
                    toast("Graded photos save as " + photoFormat)
                    syncCompose()
                },
                onSpecParam = { param ->
                    if (slot == Slot.DIAL && selectedSpecParam() == param) showSlot(Slot.EXPOSURE)
                    else openDial(when (param) {
                        SpecParam.ISO -> Dial.ISO; SpecParam.SHUTTER -> Dial.SS
                        SpecParam.EV -> Dial.EV; SpecParam.FOCUS -> Dial.FOCUS
                        SpecParam.WB -> Dial.WB
                    })
                    syncCompose()
                },
                onParamDisabled = { param ->
                    toast(paramReasons()[param] ?: (param.label + " isn't supported on this camera"))
                },
                onLevel = {
                    levelOn = !levelOn; b.overlay.levelOn = levelOn && !cleanUi
                    prefs.edit().putBoolean("levelOn", levelOn).apply()
                    toast("Level " + if (levelOn) "on" else "off"); syncCompose()
                },
                onBakedChange = { baked ->
                    bakedIn = baked
                    prefs.edit().putBoolean("bakedIn", baked).apply()
                    toast(if (baked) "Baked In: the look is saved into the photo"
                          else "Preview Only: saved photo stays ungraded")
                    syncCompose()
                },
                onIntensity = { pct ->
                    setFx(fx.copy(intensity = pct / 100f)); syncCompose()
                },
                onToggleFav = { id ->
                    favLooks = if (id in favLooks) favLooks - id else favLooks + id
                    prefs.edit().putStringSet("favLooks", favLooks).apply(); syncCompose()
                },
                onImportLook = { pickCube.launch(arrayOf("*/*")) },
                onUtilitiesFlash = { setting ->
                    if (caps?.flashAvailable != true) toast("No flash on this camera")
                    else setFlashMode(when (setting) {
                        FlashSetting.OFF -> 0; FlashSetting.AUTO -> 1
                        FlashSetting.ON -> 2; FlashSetting.TORCH -> 3
                    })
                    syncCompose()
                },
                onUtilitiesTimer = { setting ->
                    timerIdx = timers.indexOf(setting.seconds).coerceAtLeast(0)
                    savePrefs(); updateChips(); syncCompose()
                },
                onUtilitiesProcessing = { mode ->
                    when (mode) {
                        ProcessingMode.RAW -> if (caps?.rawAvailable == true) {
                            if (!rawOn) toggleRaw(); processingMode = mode
                        } else toast("RAW isn't supported on this camera")
                        ProcessingMode.NATURAL, ProcessingMode.STANDARD -> {
                            if (rawOn) toggleRaw(); processingMode = mode
                            // Natural = look colour only, no added film effects;
                            // Standard = the look's own default effects.
                            val look = currentLook()
                            if (look != null) setFx(
                                if (mode == ProcessingMode.NATURAL)
                                    FxParams(intensity = fx.intensity, border = fx.border)
                                else fxFor(look).copy(intensity = fx.intensity))
                            toast(if (mode == ProcessingMode.NATURAL)
                                "Natural: minimal processing" else "Standard processing")
                        }
                    }
                    prefs.edit().putString("processingMode", processingMode.name).apply()
                    syncCompose()
                },
                onUtilitiesDre = { level ->
                    // DRE maps to the real Ultra HDR gain-map pipeline:
                    // Off disables it, Light/Medium/Strong enable it where supported.
                    val c = caps
                    if (level != DreLevel.OFF && c?.ultraHdrAvailable != true) {
                        toast(if (!UltraHdr.platformSupports())
                            "Dynamic range enhancer needs Android 14 or newer"
                            else "Dynamic range enhancer isn't supported on this camera")
                    } else {
                        dreLevel = level
                        ultraHdrOn = level != DreLevel.OFF
                        prefs.edit().putString("dreLevel", level.name)
                            .putBoolean("ultraHdr", ultraHdrOn).apply()
                        b.cameraView.setUltraHdr(ultraHdrOn)
                        if (c != null) caps = c.copy(ultraHdrOn = ultraHdrOn)
                        toast("Dynamic range enhancer: " + level.name.lowercase(Locale.US))
                    }
                    syncCompose()
                },
                onUtilitiesDisabled = { reason -> toast(reason) }
            ))
        }
        composeReady = true
        syncCompose()
    }

    private fun onComposeSlider(fraction: Float) {
        val f = fraction.coerceIn(0f, 1f)
        when (dialKind) {
            Dial.EV -> { val lo = caps?.evMin ?: 0; val hi = caps?.evMax ?: 0
                evSteps = lo + (f * (hi - lo)).roundToInt(); b.cameraView.setEvSteps(evSteps); configureEvDial() }
            Dial.SS -> if (ssList.isNotEmpty()) { pro = Pro.SS; onProDial((f * (ssList.size - 1)).roundToInt()) }
            Dial.ISO -> if (isoList.isNotEmpty()) { pro = Pro.ISO; onProDial((f * (isoList.size - 1)).roundToInt()) }
            Dial.FOCUS -> { pro = Pro.FOCUS; onProDial((f * 100).roundToInt()) }
            Dial.WB -> onWbPad((2300 + f * 6700).roundToInt() / 100 * 100, wbTint, false)
        }
        syncCompose()
    }

    private fun onComposeWheel(dir: Int) {
        if (slot != Slot.DIAL) { stepZoomStop(dir); return }
        when (dialKind) {
            Dial.WB -> onWbPad(wbKelvin ?: 5600, (wbTint + dir * 5).coerceIn(-100, 100), false)
            Dial.EV -> { val lo = caps?.evMin ?: 0; val hi = caps?.evMax ?: 0
                evSteps = (evSteps + dir).coerceIn(lo, hi); b.cameraView.setEvSteps(evSteps); configureEvDial() }
            Dial.SS -> { pro = Pro.SS; onProDial((ssIdx + dir).coerceIn(0, maxOf(0, ssList.size - 1))) }
            Dial.ISO -> { pro = Pro.ISO; onProDial((isoIdx + dir).coerceIn(0, maxOf(0, isoList.size - 1))) }
            Dial.FOCUS -> { pro = Pro.FOCUS; onProDial((focusIdx + dir).coerceIn(0, 100)) }
        }
        syncCompose()
    }

    private fun composeSliderState(): SliderUiState? {
        if (slot != Slot.DIAL) return null
        return when (dialKind) {
            Dial.EV -> { val lo = caps?.evMin ?: 0; val hi = caps?.evMax ?: 0; val step = caps?.evStep ?: 0.5
                SliderUiState("Exposure", evLabel(evSteps * step).removePrefix("EV "),
                    if (hi > lo) (evSteps - lo).toFloat() / (hi - lo) else 0f,
                    evLabel(lo * step), evLabel(hi * step), enabled = hi > lo && !fullManual()) }
            Dial.SS -> SliderUiState("Shutter", if (ssAuto) "AUTO" else speedLabel(ssList.getOrElse(ssIdx) { 0.0 }),
                if (ssList.size > 1) ssIdx.toFloat() / (ssList.size - 1) else 0f,
                ssList.firstOrNull()?.let { speedLabel(it) } ?: "", ssList.lastOrNull()?.let { speedLabel(it) } ?: "",
                enabled = caps?.manualSupported == true && ssList.isNotEmpty())
            Dial.ISO -> SliderUiState("ISO", if (isoAuto) "AUTO" else isoList.getOrElse(isoIdx) { 0 }.toString(),
                if (isoList.size > 1) isoIdx.toFloat() / (isoList.size - 1) else 0f,
                isoList.firstOrNull()?.toString() ?: "", isoList.lastOrNull()?.toString() ?: "",
                enabled = caps?.manualSupported == true && isoList.isNotEmpty())
            Dial.FOCUS -> SliderUiState("Focus", if (focusAuto) "AF" else focusLabel(focusIdx),
                focusIdx / 100f, focusLabel(0), focusLabel(100), enabled = caps?.focusManual == true)
            Dial.WB -> SliderUiState("Temperature", wbKelvin?.let { "${it}k" } ?: "AUTO",
                ((wbKelvin ?: 5600) - 2300) / 6700f, "2300k", "9000k",
                enabled = caps?.wbManual != false, olive = true)
        }
    }

    private fun selectedSpecParam(): SpecParam? = if (slot != Slot.DIAL) null else when (dialKind) {
        Dial.ISO -> SpecParam.ISO; Dial.SS -> SpecParam.SHUTTER; Dial.EV -> SpecParam.EV
        Dial.FOCUS -> SpecParam.FOCUS; Dial.WB -> SpecParam.WB
    }

    private fun paramEnabled(): Map<SpecParam, Boolean> = mapOf(
        SpecParam.ISO to (caps?.manualSupported == true && isoList.isNotEmpty()),
        SpecParam.SHUTTER to (caps?.manualSupported == true && ssList.isNotEmpty()),
        SpecParam.EV to ((caps?.evMax ?: 0) > (caps?.evMin ?: 0) && !fullManual()),
        SpecParam.FOCUS to (caps?.focusManual == true),
        SpecParam.WB to (caps?.wbManual != false)
    )

    private fun paramReasons(): Map<SpecParam, String> = mapOf(
        SpecParam.ISO to "Manual ISO isn't supported on this camera; ISO stays automatic",
        SpecParam.SHUTTER to "Manual shutter isn't supported on this camera; shutter stays automatic",
        SpecParam.EV to if (fullManual()) "EV is fixed in full manual; change ISO or shutter"
            else "Exposure compensation isn't supported on this camera",
        SpecParam.FOCUS to "Manual focus isn't supported on this lens; autofocus stays on",
        SpecParam.WB to "Manual white balance isn't supported on this camera"
    )

    private fun batteryLabel(): String = try {
        val intent = registerReceiver(null,
            android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100) ?: 100
        if (level >= 0 && scale > 0) "${level * 100 / scale}%" else ""
    } catch (e: Exception) { "" }

    private fun lookCards(): List<LookCard> = looks.map { look ->
        val base = androidx.compose.ui.graphics.Color(look.color)
        LookCard(
            id = look.id, name = look.name,
            code = look.short.uppercase(Locale.US).take(6),
            favourite = look.id in favLooks,
            category = if (look.custom) "USER" else "EXAMPLES",
            dots = listOf(base, base.copy(alpha = 0.75f), base.copy(alpha = 0.5f),
                androidx.compose.ui.graphics.Color(0xFF8D979B))
        )
    }

    private fun utilitiesState(): UtilitiesState = UtilitiesState(
        flash = when (flash) {
            CameraGLView.Flash.OFF -> FlashSetting.OFF
            CameraGLView.Flash.AUTO -> FlashSetting.AUTO
            CameraGLView.Flash.ON -> FlashSetting.ON
            else -> FlashSetting.TORCH
        },
        flashEnabled = caps?.flashAvailable == true,
        flashDisabledReason = "No flash on this camera",
        timer = when (timers[timerIdx]) {
            3 -> TimerSetting.S3; 5 -> TimerSetting.S5; 10 -> TimerSetting.S10
            else -> TimerSetting.OFF
        },
        gridLabel = OverlayView.GRID_NAMES[gridMode],
        gridOn = gridMode != OverlayView.GRID_OFF,
        levelLabel = if (levelOn) "ON" else "OFF", levelOn = levelOn,
        exposureLabel = if (clipOn) "CLIP" else "OFF", exposureOn = clipOn,
        focusLabel = if (focusAuto) "AF" else "MF", focusOn = !focusAuto,
        monitorsLabel = if (histOn) "ON" else "OFF", monitorsOn = histOn,
        processing = if (rawOn) ProcessingMode.RAW else processingMode,
        processingEnabled = true,
        dre = dreLevel, dreEnabled = caps?.ultraHdrAvailable == true,
        dreDisabledReason = "Dynamic range enhancer isn't supported on this camera"
    )

    private fun syncCompose() {
        if (!composeReady) return
        composeVm.update(CameraUiState(
            flashMode = flash.ordinal, flashEnabled = caps?.flashAvailable != false,
            flipEnabled = caps?.hasFront != false,
            formatLabel = ((resList.getOrNull(resIdx)?.label ?: "—") + if (rawOn) " · RAW" else "").uppercase(Locale.US),
            rawOn = rawOn, rawEnabled = caps?.rawAvailable != false,
            gridOn = gridMode != OverlayView.GRID_OFF,
            zoomStops = zoomStops, zoomCur = zoomCur,
            ev = b.evValue.text.toString() + " EV", shutter = b.ssValue.text.toString(),
            aperture = b.fValue.text.toString(), kelvin = b.wbValue.text.toString(),
            tint = b.tintValue.text.toString(), iso = b.isoValue.text.toString(),
            mode = b.modeValue.text.toString(),
            manualSupported = caps?.manualSupported == true, wbSupported = caps?.wbManual != false,
            slider = composeSliderState(), timerSec = timers[timerIdx],
            dialParam = dialParam, dialValueLabel = dialValueLabel(),
            dialAutoActive = dialAutoActive(),
            dialMode = when { slot == Slot.DIAL && dialKind == Dial.WB -> DialMode.WB
                slot == Slot.DIAL && dialKind == Dial.EV -> DialMode.EV
                fullManual() -> DialMode.M else -> DialMode.AUTO },
            lookName = b.lookTitle.text.toString(),
            looks = looks.map { it.id to it.name }, lookId = lookId,
            showLooks = slot == Slot.LOOKS, customLabel = "C${customSlot + 1}",
            aspectLabel = aspects[aspectIdx].first, clean = cleanUi,
            histogram = histogramLevels, histOn = histOn,
            galleryBitmap = galleryBitmap, shotCount = sessionShots, capturing = capturingNow,
            plateLabel = when (plateId) { PlateId.PROFESSIONAL -> "PRO"; PlateId.MINIMAL -> "MIN"; PlateId.ADVANCED -> "ADV" },
            modeCode = modeCode.code, profileName = profileName,
            lookCode = (currentLook()?.short ?: "NTRL").uppercase(Locale.US).take(6),
            lookIntensity = (fx.intensity * 100).roundToInt().coerceIn(0, 100),
            profileCode = profileName.split(' ', '-', '_')
                .filter { it.isNotEmpty() }.take(2)
                .joinToString("") { it.first().uppercaseChar().toString() }
                .ifEmpty { "SK" },
            exposurePriority = when { fullManual() -> "M"; !ssAuto -> "S"; !isoAuto -> "I"; else -> "A" },
            focusLabel = if (focusAuto) "AF" else "MF",
            photoFormat = if (photoFormat == "JPEG") "JPG" else photoFormat,
            recording = recording,
            recLabel = videoEngine?.let { VideoStorage.formatElapsedMs(it.elapsedMs()) } ?: "",
            audioDb = audioDb, waveform = waveformLevels, clipLabel = clipLabel,
            batteryLabel = batteryLabel(),
            selectedParam = selectedSpecParam(),
            paramEnabled = paramEnabled(), paramReasons = paramReasons(),
            levelOn = levelOn, gridLabel = OverlayView.GRID_NAMES[gridMode],
            flashLabel = flash.name, timerLabel = if (timers[timerIdx] == 0) "OFF" else "${timers[timerIdx]}s",
            lookCards = lookCards(), bakedIn = bakedIn,
            utilities = utilitiesState(),
            profileCards = profileCards()
        ))
    }

    // ---------- hardware keys ----------
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val volume = keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
        if (keyCode == KeyEvent.KEYCODE_CAMERA || (volume && volumeAction != 2)) {
            if (keyCode == KeyEvent.KEYCODE_CAMERA || volumeAction == 0) {
                if (event.repeatCount == 0) onShutter()
            } else {
                stepZoomStop(if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) 1 else -1)
            }
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        val volume = keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
        if (keyCode == KeyEvent.KEYCODE_CAMERA || (volume && volumeAction != 2)) return true
        return super.onKeyUp(keyCode, event)
    }

    // ---------- camera callbacks ----------
    private fun onResolutionsReady(list: List<CameraGLView.Res>, sel: Int) {
        resList = list
        resIdx = sel
        updateChips()
        updateShotsLeft()
    }

    private fun onCapsReady(c: CameraGLView.Caps) {
        caps = c
        rawOn = c.rawOn
        front = c.front
        if (!c.flashAvailable && flash != CameraGLView.Flash.OFF) flash = CameraGLView.Flash.OFF

        val oldIso = isoList.getOrNull(isoIdx)
        isoList = c.isoRange?.let { r -> ISO_STOPS.filter { it in r.lower..r.upper } } ?: emptyList()
        if (isoList.isEmpty() && c.isoRange != null) isoList = listOf(c.isoRange.lower, c.isoRange.upper)
        isoIdx = nearestIndex(isoList.map { it.toDouble() }, (oldIso ?: 100).toDouble())

        val oldSs = ssList.getOrNull(ssIdx)
        ssList = c.exposureRange?.let { r ->
            SS_SECONDS.filter { (it * 1e9).toLong() in r.lower..r.upper }
        } ?: emptyList()
        ssIdx = nearestIndex(ssList, oldSs ?: (1.0 / 125))

        if (!c.manualSupported) { isoAuto = true; ssAuto = true }
        if (!c.focusManual) focusAuto = true
        evSteps = evSteps.coerceIn(c.evMin, c.evMax)

        b.flipBtn.alpha = if (c.hasFront) 1f else 0.35f
        updatePeaking()
        updateChips()
        configureProDial()
        configureEvDial()
        updateWbCard()
        updateExposureKeys()
    }

    private fun onZoomReport(z: CameraGLView.ZoomInfo) {
        zoomInfo = z
        val animating = zoomAnim?.isRunning == true
        if (!animating) zoomCur = z.current
        if (z.stops != zoomStops) buildZoomRow(z.stops)
        updateZoomRow()
        val dialRecently = System.currentTimeMillis() - lastDialZoomAt < 500
        if (pro == Pro.ZOOM) {
            if (zoomValues.isEmpty() || abs(zoomValues.first() - z.min) > 0.02f || abs(zoomValues.last() - z.max) > 0.02f) {
                configureProDial()
            } else if (!dialRecently && !animating) {
                b.dial.setIndex(nearestIndexF(zoomValues, zoomCur), animate = false)
            }
        }
        updateParamBtn()
    }

    private fun onMeter(m: CameraGLView.Meter) {
        liveIso = m.iso
        liveExp = m.exposureNs
        liveFNumber = m.fNumber
        liveFocus = m.focusDiopters
        if (tapFocusActive) b.overlay.setFocusLocked(m.afState == CameraMetadata.CONTROL_AF_STATE_FOCUSED_LOCKED)
        updateExposureKeys()
        if (pro != Pro.ZOOM) updateDialReadout()
    }

    private fun onHistogram(bins: IntArray, offsetEv: Float) {
        if (histOn) {
            // RGB channels arrive via onRgbHistogram and render in the same view
            val peak = (bins.maxOrNull() ?: 1).coerceAtLeast(1).toFloat()
            histogramLevels = (0 until 32).map { i ->
                val from = i * bins.size / 32; val to = maxOf(from + 1, (i + 1) * bins.size / 32)
                kotlin.math.sqrt(bins.slice(from until minOf(to, bins.size)).max().toFloat() / peak)
            }
            syncCompose()
        }
        b.statusDot.alpha = 1f
        meterOffset = offsetEv
        if (fullManual()) updateEvCard()
    }

    private fun fullManual() = !isoAuto && !ssAuto && caps?.manualSupported == true

    // ---------- deck slot: exposure keys / ruler / recipes ----------
    private fun showSlot(next: Slot) {
        slot = next
        b.expRow.visibility = if (next == Slot.EXPOSURE) View.VISIBLE else View.GONE
        b.dialRow.visibility = if (next == Slot.DIAL) View.VISIBLE else View.GONE
        b.lookStrip.visibility = if (next == Slot.LOOKS) View.VISIBLE else View.GONE
        val active = if (next == Slot.LOOKS) b.lookStrip else if (next == Slot.DIAL) b.dialRow else b.expRow
        active.alpha = 0f
        active.animate().alpha(1f).setDuration(160).start()
        b.lookChip.isSelected = next == Slot.LOOKS
        b.lookChip.alpha = 1f
        ui.removeCallbacks(refreshThumbs)
        if (next == Slot.LOOKS) {
            ui.post(refreshThumbs)
            b.lookStrip.scrollToPosition(lookAdapter.positionOf(lookId).coerceAtLeast(0))
        }
        if (next == Slot.EXPOSURE) updateExposureKeys()
        syncCompose()
    }

    /** Opens the ruler for one setting in place of the exposure keys. */
    private fun openDial(kind: Dial) {
        dialKind = kind
        b.dial.visibility = if (kind == Dial.SS || kind == Dial.ISO || kind == Dial.FOCUS) View.VISIBLE else View.GONE
        b.evDial.visibility = if (kind == Dial.EV) View.VISIBLE else View.GONE
        b.wbPad.visibility = if (kind == Dial.WB) View.VISIBLE else View.GONE
        b.dialCard.setBackgroundResource(if (kind == Dial.WB) R.drawable.olive_panel else R.drawable.card_dark)
        b.dialCard.setPadding(if (kind == Dial.WB) 0 else (12 * resources.displayMetrics.density).toInt(), (4 * resources.displayMetrics.density).toInt(), if (kind == Dial.WB) 0 else (12 * resources.displayMetrics.density).toInt(), (4 * resources.displayMetrics.density).toInt())
        when (kind) {
            Dial.SS -> { pro = Pro.SS; configureProDial() }
            Dial.ISO -> { pro = Pro.ISO; configureProDial() }
            Dial.FOCUS -> { pro = Pro.FOCUS; configureProDial() }
            Dial.EV -> {
                configureEvDial()
                // with both shutter and ISO fixed there is nothing for EV to move: say so instead of a dead ruler
                if (fullManual()) toast("Shutter and ISO are both manual, so this key is the light meter. Set shutter or ISO to AUTO to use EV")
            }
            Dial.WB -> updateWbCard()
        }
        updateParamBtn()
        showSlot(Slot.DIAL)
    }

    /** The round key left of the ruler: back to auto for that setting. */
    private fun resetDial() {
        b.paramKey.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        when (dialKind) {
            Dial.EV -> { evSteps = 0; b.cameraView.setEvSteps(0); configureEvDial(); toast("EV: 0") }
            Dial.WB -> { setWbAuto(); toast("White balance: auto") }
            Dial.SS -> { pro = Pro.SS; resetPro() }
            Dial.ISO -> { pro = Pro.ISO; resetPro() }
            Dial.FOCUS -> { pro = Pro.FOCUS; resetPro() }
        }
        updateParamBtn()
        updateExposureKeys()
    }

    /** M/S/I/A exposure priority from the reference plate. Real session state. */
    private fun setExposurePriority(priority: String) {
        if (caps?.manualSupported != true && priority != "A") {
            toast("Manual exposure not supported on this camera"); return
        }
        when (priority) {
            "M" -> {
                if (ssList.isNotEmpty()) { ssAuto = false
                    b.cameraView.setShutterManual((ssList[ssIdx] * 1e9).toLong()) }
                if (isoList.isNotEmpty()) { isoAuto = false
                    b.cameraView.setIsoManual(isoList[isoIdx]) }
            }
            "S" -> {
                if (ssList.isNotEmpty()) { ssAuto = false
                    b.cameraView.setShutterManual((ssList[ssIdx] * 1e9).toLong()) }
                isoAuto = true; b.cameraView.setIsoManual(null)
            }
            "I" -> {
                ssAuto = true; b.cameraView.setShutterManual(null)
                if (isoList.isNotEmpty()) { isoAuto = false
                    b.cameraView.setIsoManual(isoList[isoIdx]) }
            }
            else -> {
                ssAuto = true; isoAuto = true
                b.cameraView.setShutterManual(null); b.cameraView.setIsoManual(null)
            }
        }
        toast(when (priority) { "M" -> "Manual exposure"; "S" -> "Shutter priority"
            "I" -> "ISO priority"; else -> "Auto exposure" })
        configureProDial(); updateEvCard(); updateExposureKeys(); syncCompose()
    }

    /** AF/MF pill: toggles autofocus / manual focus at the current distance. */
    private fun toggleFocusMode() {
        if (focusAuto) {
            if (caps?.focusManual != true) { toast("Manual focus not supported"); return }
            focusAuto = false
            b.cameraView.setManualFocus(focusIdx / 100f)
            if (tapFocusActive) releaseFocus()
            toast("Manual focus")
        } else {
            focusAuto = true
            b.cameraView.setManualFocus(null)
            toast("Autofocus")
        }
        updatePeaking(); updateExposureKeys(); syncCompose()
    }

    /** AE key: back to auto exposure when shutter or ISO is manual, otherwise AE/AF lock at the centre. */
    private fun onAeKey() {
        if (!ssAuto || !isoAuto) {
            ssAuto = true; isoAuto = true
            b.cameraView.setShutterManual(null); b.cameraView.setIsoManual(null)
            configureProDial(); updateEvCard(); updateExposureKeys()
            toast("Auto exposure")
            return
        }
        if (aeAfLocked) { releaseFocus(); return }
        val f = b.overlay.frameRect()
        if (!f.isEmpty) tapToFocus(f.centerX(), f.centerY(), lock = true)
    }

    /** Values on the exposure keys: manual values in lime, live auto values in grey. */
    private fun updateExposureKeys() {
        syncComposeLater()
        val grey = Color.parseColor("#B8B3AA")
        if (fullManual()) {
            b.evLabel.text = "METER"
            val m = meterOffset
            b.evValue.text = (if (m >= 0) "+" else "-") + String.format(Locale.US, "%.1f", abs(m))
            b.evValue.setTextColor(if (abs(m) > 1f) needleRed else ink)
        } else {
            b.evLabel.text = "EV"
            val ev = evValue()
            b.evValue.text = (if (ev > 0.01) "+" else if (ev < -0.01) "-" else "") + String.format(Locale.US, "%.1f", abs(ev))
            b.evValue.setTextColor(if (evSteps != 0) yellow else grey)
        }
        b.ssValue.text = if (!ssAuto && ssList.isNotEmpty()) speedLabel(ssList[ssIdx]) else liveExp?.let { speedLabel(it / 1e9) } ?: "AUTO"
        b.ssValue.setTextColor(if (!ssAuto) yellow else grey)
        b.isoValue.text = if (!isoAuto && isoList.isNotEmpty()) isoList[isoIdx].toString() else liveIso?.toString() ?: "AUTO"
        b.isoValue.setTextColor(if (!isoAuto) yellow else grey)
        b.aeText.text = when { fullManual() -> "M"; !ssAuto -> "S"; !isoAuto -> "ISO"; aeAfLocked -> "AE-L"; else -> "AUTO" }
        b.aeText.setTextColor(if (aeAfLocked || !ssAuto || !isoAuto) yellow else ink)
        b.aeText.textSize = if (b.aeText.text.length > 2) 10f else 11f
        b.modeValue.text = when { fullManual() -> "M"; !ssAuto -> "S"; !isoAuto -> "ISO"; aeAfLocked -> "AE-L"; else -> "AUTO" }
        b.modeValue.setTextColor(if (b.modeValue.text == "AUTO") warmGrey else yellow)
        b.afText.text = if (focusAuto) "AF" else "MF"
        b.afText.setTextColor(if (focusAuto) ink else yellow)
        val k = wbKelvin
        b.awbText.text = if (k == null && wbPreset == null) "AWB" else "WB"
        b.awbText.setTextColor(if (k == null && wbPreset == null) warmGrey else yellow)
        b.wbValue.text = wbPresetName() ?: if (k == null) "AUTO" else "${k}K"
        b.wbValue.setTextColor(ink)
        b.tintValue.text = String.format(Locale.US, "%+.1f Tint", wbTint / 100f)
        b.tintValue.setTextColor(if (wbTint != 0) yellow else grey)
        b.fValue.text = liveFNumber?.let { "f/" + String.format(Locale.US, "%.1f", it) } ?: ""
        b.centerBtn.imageTintList = ColorStateList.valueOf(if (tapFocusActive) yellow else ink)
    }

    // ---------- clean viewfinder ----------
    private fun setCleanUi(on: Boolean) {
        cleanUi = on
        val v = if (on) View.INVISIBLE else View.VISIBLE
        b.formatPill.visibility = v
        b.statusBox.visibility = v
        b.zoomRow.visibility = View.INVISIBLE // Compose focal pill inside preview replaces XML zoom row
        b.overlay.grid = if (on) OverlayView.GRID_OFF else gridMode
        b.overlay.levelOn = !on && levelOn
        b.hideBtn.setImageResource(if (on) R.drawable.ic_eye else R.drawable.ic_eye_off)
        b.hideBtn.contentDescription = if (on) "Show viewfinder overlays" else "Hide viewfinder overlays"
        syncCompose()
    }

    // ---------- custom settings C1 / C2 ----------
    private fun customKeyName(i: Int) = "custom$i"

    private fun updateCustomKey() {
        syncComposeLater()
        b.customMain.text = "C${customSlot + 1}"
        b.customAlt.text = "C${2 - customSlot}"
        val saved = prefs.getString(customKeyName(customSlot), null) != null
        b.customMain.setTextColor(if (saved) ink else Color.argb(140, 237, 234, 228))
    }

    /** Saves recipe, aspect, EV, white balance and timer into the active slot. */
    private fun saveCustom() {
        val wb = wbKelvin?.toString() ?: ""
        val v = listOf(lookId, aspectIdx, evSteps, wb, wbTint, timerIdx).joinToString("|")
        prefs.edit().putString(customKeyName(customSlot), v).apply()
        b.customKey.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        updateCustomKey()
        toast("Saved to C${customSlot + 1}")
    }

    private fun switchCustom() {
        customSlot = 1 - customSlot
        val v = prefs.getString(customKeyName(customSlot), null)
        if (v == null) {
            updateCustomKey()
            toast("C${customSlot + 1} is empty · long-press to save the current setup")
            return
        }
        try {
            val p = v.split('|')
            looks.firstOrNull { it.id == p[0] }?.let { applyLook(it, fromUser = true) }
            aspectIdx = p[1].toInt().coerceIn(0, aspects.size - 1); applyAspect()
            val c = caps
            evSteps = if (c != null) p[2].toInt().coerceIn(c.evMin, c.evMax) else p[2].toInt()
            b.cameraView.setEvSteps(evSteps); configureEvDial()
            wbKelvin = p[3].toIntOrNull(); wbTint = p[4].toInt(); wbPreset = null
            b.cameraView.setWhiteBalance(wbKelvin, wbTint); updateWbCard()
            timerIdx = p[5].toInt().coerceIn(0, timers.size - 1)
            updateChips(); savePrefs()
            toast("C${customSlot + 1}")
        } catch (e: Exception) {
            toast("C${customSlot + 1} couldn't be restored")
        }
        updateCustomKey()
        updateExposureKeys()
    }

    private fun styleSeg(v: TextView, active: Boolean) {
        v.background = if (active) getDrawable(R.drawable.seg_active) else null
        v.setTextColor(if (active) yellow else dim)
    }

    // ---------- PRO ruler (zoom / shutter / ISO / focus) ----------
    private fun configureProDial() {
        val c = caps
        val d = b.dial
        d.isEnabled = true
        d.dimmed = false
        d.readoutOverride = null
        when (pro) {
            Pro.ZOOM -> {
                val z = zoomInfo
                val lo = z?.min ?: 1f
                val hi = z?.max ?: 1f
                val vals = ArrayList<Float>()
                var v = (lo * 10f).roundToInt() / 10f
                if (v < lo - 0.001f) v += 0.1f
                if (abs(v - lo) > 0.01f) vals.add(lo)
                while (v <= hi + 0.001f) {
                    vals.add(v)
                    v = ((v + if (v < 10f) 0.1f else 0.5f) * 10f).roundToInt() / 10f
                }
                if (vals.isEmpty()) vals.add(lo)
                if (vals.last() < hi - 0.01f) vals.add(hi)
                zoomValues = vals.toFloatArray()
                val stops = zoomStops
                d.setItems(zoomValues.size, nearestIndexF(zoomValues, zoomCur),
                    labelOf = { i -> zoomLabel(zoomValues[i]) },
                    majorOf = { i ->
                        val zv = zoomValues[i]
                        if (stops.any { abs(it - zv) < 0.051f } || (abs(zv - zv.roundToInt()) < 0.01f && zv >= 1f))
                            stopLabel(zv) else null
                    })
                if (zoomValues.size <= 1) { d.isEnabled = false; d.readoutOverride = "NO ZOOM" }
            }
            Pro.SS -> {
                if (c?.manualSupported != true || ssList.isEmpty()) {
                    d.setItems(1, 0, { "AUTO" }, { null })
                    d.isEnabled = false; d.readoutOverride = "AUTO ONLY ON THIS CAMERA"; d.dimmed = true
                } else {
                    d.setItems(ssList.size, ssIdx,
                        labelOf = { i -> speedLabel(ssList[i]) },
                        majorOf = { i -> if (speedLabel(ssList[i]) in SS_FULL) speedLabel(ssList[i]) else null })
                }
            }
            Pro.ISO -> {
                if (c?.manualSupported != true || isoList.isEmpty()) {
                    d.setItems(1, 0, { "AUTO" }, { null })
                    d.isEnabled = false; d.readoutOverride = "AUTO ONLY ON THIS CAMERA"; d.dimmed = true
                } else {
                    d.setItems(isoList.size, isoIdx,
                        labelOf = { i -> "ISO ${isoList[i]}" },
                        majorOf = { i -> if (isoList[i] in ISO_FULL) isoList[i].toString() else null })
                }
            }
            Pro.FOCUS -> {
                if (c?.focusManual != true) {
                    d.setItems(1, 0, { "AF" }, { null })
                    d.isEnabled = false; d.readoutOverride = "AUTOFOCUS ONLY"; d.dimmed = true
                } else {
                    d.setItems(101, focusIdx,
                        labelOf = { i -> focusLabel(i) },
                        majorOf = { i -> if (i % 20 == 0) focusLabel(i) else null })
                }
            }
        }
        updateDialReadout()
        updateParamBtn()
    }

    /** On auto, the ruler shows what the camera is doing right now. */
    private fun updateDialReadout() {
        val d = b.dial
        if (!d.isEnabled) return
        when (pro) {
            Pro.SS -> if (ssAuto) { d.readoutOverride = "AUTO  " + (liveExp?.let { speedLabel(it / 1e9) } ?: ""); d.dimmed = true }
                      else { d.readoutOverride = null; d.dimmed = false }
            Pro.ISO -> if (isoAuto) { d.readoutOverride = "AUTO  " + (liveIso?.toString() ?: ""); d.dimmed = true }
                       else { d.readoutOverride = null; d.dimmed = false }
            Pro.FOCUS -> if (focusAuto) { d.readoutOverride = "AF  " + (liveFocus?.let { distanceLabel(it) } ?: ""); d.dimmed = true }
                         else { d.readoutOverride = null; d.dimmed = false }
            Pro.ZOOM -> {}
        }
    }

    private fun updateParamBtn() {
        val manual = when (dialKind) {
            Dial.EV -> evSteps != 0
            Dial.WB -> wbKelvin != null
            Dial.SS -> !ssAuto
            Dial.ISO -> !isoAuto
            Dial.FOCUS -> !focusAuto
        }
        b.paramBtn.text = when (dialKind) { Dial.SS -> "S"; Dial.FOCUS -> "MF"; else -> dialKind.label }
        b.paramBtn.setTextColor(if (manual) yellow else ink)
        b.paramSub.text = if (manual) "AUTO ↺" else "AUTO"
        b.paramKey.contentDescription = "${dialKind.label}: back to auto"
    }

    private fun onProDial(index: Int) {
        when (pro) {
            Pro.ZOOM -> {
                zoomAnim?.cancel()
                lastDialZoomAt = System.currentTimeMillis()
                zoomValues.getOrNull(index)?.let { requestZoom(it, settle = false) }
            }
            Pro.SS -> {
                ssIdx = index; ssAuto = false
                b.cameraView.setShutterManual((ssList[index] * 1e9).toLong())
            }
            Pro.ISO -> {
                isoIdx = index; isoAuto = false
                b.cameraView.setIsoManual(isoList[index])
            }
            Pro.FOCUS -> {
                val wasAuto = focusAuto
                focusIdx = index; focusAuto = false
                b.cameraView.setManualFocus(index / 100f)
                if (wasAuto) { updatePeaking(); if (tapFocusActive) releaseFocus() }
            }
        }
        updateDialReadout()
        updateParamBtn()
        if (pro == Pro.SS || pro == Pro.ISO) updateEvCard()
        updateExposureKeys()
    }

    private fun onProDialSettled(index: Int) {
        if (pro == Pro.ZOOM) {
            lastDialZoomAt = System.currentTimeMillis()
            zoomValues.getOrNull(index)?.let { requestZoom(it, settle = true) }
        }
    }

    /** Long-press the parameter button: back to auto. */
    private fun resetPro() {
        b.paramKey.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        when (pro) {
            Pro.ZOOM -> animateZoomTo(1f)
            Pro.SS -> { ssAuto = true; b.cameraView.setShutterManual(null) }
            Pro.ISO -> { isoAuto = true; b.cameraView.setIsoManual(null) }
            Pro.FOCUS -> { focusAuto = true; b.cameraView.setManualFocus(null); updatePeaking() }
        }
        toast("${pro.label}: auto")
        configureProDial()
        updateEvCard()
        updateExposureKeys()
    }

    // ---------- EV card ----------
    private fun configureEvDial() {
        val c = caps
        val lo = c?.evMin ?: 0
        val hi = c?.evMax ?: 0
        val step = c?.evStep ?: 0.5
        b.evDial.setItems(max(1, hi - lo + 1), evSteps - lo,
            labelOf = { i -> evLabel((i + lo) * step) },
            majorOf = { i ->
                val ev = (i + lo) * step
                if (abs(ev - ev.roundToInt()) < 0.01) "" else null
            })
        b.evDial.isEnabled = hi > lo && !fullManual()
        updateEvCard()
    }

    private fun updateEvCard() {
        if (fullManual()) {
            // in full manual the EV ruler is replaced by the light meter on the EV key
            b.evDial.isEnabled = false
            b.evDial.dimmed = true
            b.evDial.readoutOverride = "METER " + (if (meterOffset >= 0) "+" else "-") + String.format(Locale.US, "%.1f", abs(meterOffset))
        } else {
            b.evDial.isEnabled = (caps?.evMax ?: 0) > (caps?.evMin ?: 0)
            b.evDial.dimmed = false
            b.evDial.readoutOverride = evLabel(evValue()).removePrefix("EV ")
            b.evDial.readoutColor = ink
        }
        b.evDial.invalidate()
        if (slot == Slot.DIAL) updateParamBtn()
        updateExposureKeys()
    }

    // ---------- WB card ----------
    private fun onWbPad(k: Int?, t: Int, done: Boolean) {
        wbKelvin = k; wbTint = t; wbPreset = null
        b.cameraView.setWhiteBalance(k, t)
        updateWbCard()
        updateParamBtn()
        if (done && k != null && caps?.wbManual == false) toast("Manual white balance isn't supported here")
    }

    private fun setWbAuto() {
        wbKelvin = null; wbTint = 0; wbPreset = null
        b.cameraView.setWhiteBalance(null, 0)
        b.wbPad.setValue(null, 0)
        updateWbCard()
        updateParamBtn()
        tickHaptic(b.awbBtn)
    }

    private fun updateWbCard() {
        b.wbPad.setValue(wbKelvin, wbTint)
        b.wbPad.isEnabled = caps?.wbManual != false
        updateExposureKeys()
    }

    // ---------- zoom ----------
    private fun requestZoom(f: Float, settle: Boolean) {
        val z = zoomInfo ?: return
        zoomCur = f.coerceIn(z.min, z.max)
        b.cameraView.setZoomFactor(zoomCur, settle)
        updateZoomRow()
        updateParamBtn()
        if (pro == Pro.ZOOM && System.currentTimeMillis() - lastDialZoomAt > 500) {
            b.dial.setIndex(nearestIndexF(zoomValues, zoomCur), animate = false)
        }
    }

    private fun animateZoomTo(target: Float) {
        val z = zoomInfo ?: return
        val to = target.coerceIn(z.min, z.max)
        zoomAnim?.cancel()
        zoomAnim = ValueAnimator.ofFloat(zoomCur, to).apply {
            duration = 260
            interpolator = DecelerateInterpolator()
            addUpdateListener { requestZoom(it.animatedValue as Float, settle = false) }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: android.animation.Animator) { cancelled = true }
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (!cancelled) requestZoom(to, settle = true)
                }
            })
            start()
        }
    }

    private fun stepZoomStop(dir: Int) {
        if (zoomStops.isEmpty()) return
        val next = if (dir > 0) zoomStops.firstOrNull { it > zoomCur * 1.03f } else zoomStops.lastOrNull { it < zoomCur * 0.97f }
        next?.let { animateZoomTo(it) }
    }

    private fun buildZoomRow(stops: List<Float>) {
        zoomStops = stops
        b.zoomRow.removeAllViews()
        zoomStopViews.clear()
        val d = resources.displayMetrics.density
        for (s in stops) {
            val tv = TextView(this).apply {
                layoutParams = LinearLayout.LayoutParams((48 * d).toInt(), (48 * d).toInt())
                gravity = Gravity.CENTER
                textSize = 12f
                setLineSpacing(0f, 0.9f)
                typeface = AppFonts.regular(context)
                setTextColor(ink)
                setShadowLayer(4f * d, 0f, 0f, Color.argb(140, 0, 0, 0))
                text = zoomLabel("", plainStop(s))
                contentDescription = "Zoom ${stopLabel(s)}"
                setOnClickListener { v -> tickHaptic(v); animateZoomTo(s) }
            }
            b.zoomRow.addView(tv)
            zoomStopViews.add(tv)
        }
        b.zoomRow.visibility = View.INVISIBLE
        positionFrameOverlays()
    }

    /** The stop at or below the current zoom sits in a dark capsule and shows the exact value. */
    private fun updateZoomRow() {
        var active = -1
        for (i in zoomStops.indices) if (zoomStops[i] <= zoomCur * 1.02f) active = i
        if (active < 0 && zoomStops.isNotEmpty()) active = 0
        for (i in zoomStopViews.indices) {
            val tv = zoomStopViews[i]
            if (i == active) {
                tv.background = null
                tv.text = zoomLabel("–\n", plainStop(zoomCur))
                tv.textSize = 14f
                tv.typeface = AppFonts.medium(this)
                tv.setTextColor(if (abs(zoomCur - zoomStops[i]) > 0.05f) yellow else ink)
            } else {
                tv.background = null
                tv.textSize = 12f
                tv.typeface = AppFonts.regular(this)
                tv.setTextColor(Color.argb(175, 237, 234, 228))
                tv.text = zoomLabel("\n", plainStop(zoomStops[i]))
            }
        }
    }

    /** Focal stop like the reference: tick, number, tiny × sub-label. */
    private fun zoomLabel(prefix: String, value: String): CharSequence {
        val full = prefix + value + "\n×"
        val span = android.text.SpannableString(full)
        span.setSpan(android.text.style.RelativeSizeSpan(0.62f), full.length - 1, full.length, 0)
        if (prefix.isNotEmpty()) span.setSpan(android.text.style.RelativeSizeSpan(0.7f), 0, prefix.length, 0)
        return span
    }

    /** "0.5", "1", "2", "2.7": no × sign, like the reference design. */
    private fun plainStop(z: Float): String {
        val r = (z * 10).roundToInt() / 10f
        return if (abs(r - r.roundToInt()) < 0.01f) r.roundToInt().toString() else String.format(Locale.US, "%.1f", r)
    }

    // ---------- shutter ----------
    private fun onShutter() {
        if (modeCode == CameraMode.MO) { toggleRecording(); return }
        if (meAutoLeft > 0) {
            meAutoLeft = 0; ui.removeCallbacks(meAutoShot); toast("Auto exposures stopped"); return
        }
        if (editorOpen) closeEditor(save = true)
        if (counting) { cancelCountdown(); toast("Timer cancelled"); return }
        if (capturingNow) return
        val secs = timers[timerIdx]
        if (secs > 0) {
            counting = true
            countdown = secs
            b.countdownText.visibility = View.VISIBLE
            b.shutterDot.visibility = View.VISIBLE
            tickCountdown()
        } else {
            capture()
        }
    }

    private fun tickCountdown() {
        if (!counting) return
        if (countdown <= 0) {
            counting = false
            b.countdownText.visibility = View.GONE
            b.shutterDot.visibility = View.INVISIBLE
            capture()
            return
        }
        b.countdownText.text = countdown.toString()
        b.countdownText.alpha = 1f
        b.countdownText.animate().alpha(0.3f).setDuration(900).start()
        countdown--
        ui.postDelayed(tick, 1000)
    }

    private fun cancelCountdown() {
        ui.removeCallbacks(tick)
        counting = false
        b.countdownText.visibility = View.GONE
        b.shutterDot.visibility = View.INVISIBLE
    }

    private fun capture() {
        if (capturingNow) return
        if (lowStorage) {
            toast("Storage almost full — free up space before shooting")
            updateShotsLeft(); return
        }
        capturingNow = true
        pendingSaves++
        setBusyUi()
        if (soundOn) sound?.play(MediaActionSound.SHUTTER_CLICK)
        b.shutterButton.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        b.shutterCore.animate().scaleX(0.84f).scaleY(0.84f).setDuration(70).withEndAction {
            b.shutterCore.animate().scaleX(1f).scaleY(1f).setDuration(160).start()
        }.start()
        b.shutterBlink.alpha = 0.9f
        b.shutterBlink.animate().alpha(0f).setDuration(220).start()

        val look = currentLook()
        val (_, long, short) = aspects[aspectIdx]
        val spec = CameraGLView.CaptureSpec(
            lookName = if (bakedIn) look?.name ?: "NONE" else "NONE",
            lutSource = if (bakedIn) look?.source else null,
            fx = if (bakedIn) fx else FxParams(),
            aspectLong = long,
            aspectShort = short,
            keepOriginal = bakedIn && keepOriginal,
            multi = if (meOn) meSessionOrNew() else null,
            format = photoFormat
        )
        val me = spec.multi
        if (me != null) {
            // AUTO: the first press fires the whole sequence at a steady rhythm (move the phone
            // between frames for motion blends: ICM swirls, drags, zoom bursts)
            if (meAutoLeft > 0) meAutoLeft--
            else if (meAutoSecs[meAutoIdx] > 0f) meAutoLeft = (me.target - me.count - 1).coerceAtLeast(0)
        }
        b.cameraView.takePicture(spec,
            onCaptured = { runOnUiThread {
                capturingNow = false; setBusyUi()
                if (meAutoLeft > 0 && meOn) ui.postDelayed(meAutoShot, (meAutoSecs[meAutoIdx] * 1000).toLong())
            } },
            onSaved = { uri, err ->
                runOnUiThread {
                    pendingSaves = max(0, pendingSaves - 1)
                    setBusyUi()
                    if (uri != null) {
                        sessionShots++
                        b.shotCount.text = sessionShots.toString()
                        showThumb(uri); updateShotsLeft()
                    } else if (err != null) toast(err)
                    else if (!meOn) toast("Capture failed")
                    // (no uri and no error: a multiple-exposure frame was stored; the badge updates itself)
                }
            })
    }

    private fun setBusyUi() {
        val developing = pendingSaves - (if (capturingNow) 1 else 0)
        b.savingLabel.visibility = if (developing > 0) View.VISIBLE else View.GONE
        b.savingLabel.text = if (developing > 1) "DEVELOPING ×$developing" else "DEVELOPING"
        b.shutterButton.alpha = if (capturingNow) 0.6f else 1f
        updateStatusDot(developing > 0)
    }

    // ---------- focus ----------
    private fun tapToFocus(x: Float, y: Float, lock: Boolean) {
        val r = b.overlay.frameRect()
        if (r.isEmpty || !r.contains(x, y)) return
        b.cameraView.focusAt((x - r.left) / r.width(), (y - r.top) / r.height(), lock)
        b.overlay.showFocus(x, y, locked = false)
        tapFocusActive = true
        aeAfLocked = lock
        if (lock) b.cameraView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        b.afBadge.text = if (lock) "AE/AF LOCK" else if (focusAuto) "TAP FOCUS" else "TAP METER"
        b.afBadge.visibility = View.VISIBLE
        positionFrameOverlays()
        updateExposureKeys()
    }

    private fun releaseFocus() {
        b.cameraView.resetFocus()
        b.overlay.hideFocus()
        tapFocusActive = false
        aeAfLocked = false
        b.afBadge.visibility = View.GONE
        updateExposureKeys()
    }

    // ---------- recipes ----------
    private fun currentLook(): Look? = looks.firstOrNull { it.id == lookId }

    private fun fxFor(look: Look): FxParams = FxParams.decode(prefs.getString("fx_" + look.id, null), look.fx)

    private fun reloadLooks() {
        looks = LutLibrary.all(this)
        if (looks.none { it.id == lookId }) lookId = LutLibrary.DEFAULT_ID
        lookAdapter.setLooks(looks, lookId)
        currentLook()?.let { applyLook(it, fromUser = false) }
    }

    private fun applyLook(look: Look, fromUser: Boolean) {
        lookId = look.id
        b.cameraView.setLook(look.source)
        setFx(fxFor(look))
        b.lookTitle.text = look.name.lowercase(Locale.US).split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.titlecase(Locale.US) } }
        lookAdapter.select(look.id)
        if (fromUser) savePrefs()
    }

    /** New effect values: live on the preview, and on the border preview. */
    private fun setFx(f: FxParams) {
        fx = f
        b.cameraView.setFx(f)
        b.overlay.border = f.border
    }

    // ---------- recipe editor ----------
    private fun buildEditor() {
        val d = resources.displayMetrics.density
        fun add(label: String, get: (FxParams) -> Float, set: (FxParams, Float) -> FxParams) {
            val s = RecipeSlider(this).apply {
                this.label = label
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (40 * d).toInt())
                onChange = { v, _ -> setFx(set(fx, v / 100f)) }
            }
            b.sliderList.addView(s)
            sliders.add(s to { f -> (get(f) * 100f).roundToInt() })
        }
        add("INTENSITY", { it.intensity }) { f, v -> f.copy(intensity = v) }
        add("GRAIN", { it.grain }) { f, v -> f.copy(grain = v) }
        add("GRAIN SIZE", { it.grainSize }) { f, v -> f.copy(grainSize = v) }
        add("GRAIN BLUR", { it.grainBlur }) { f, v -> f.copy(grainBlur = v) }
        add("BLUR", { it.blur }) { f, v -> f.copy(blur = v) }
        add("HALATION", { it.halation }) { f, v -> f.copy(halation = v) }
        add("BLOOM", { it.bloom }) { f, v -> f.copy(bloom = v) }
        add("VIGNETTE", { it.vignette }) { f, v -> f.copy(vignette = v) }

        // border: NONE / PRINT / FILM
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (46 * d).toInt())
        }
        val label = TextView(this).apply {
            text = "BORDER"
            textSize = 11f
            letterSpacing = 0.08f
            typeface = AppFonts.regular(context)
            setTextColor(Color.argb(200, 255, 255, 255))
            layoutParams = LinearLayout.LayoutParams((92 * d).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        row.addView(label)
        val seg = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = getDrawable(R.drawable.seg_bg)
            setPadding((2 * d).toInt(), (2 * d).toInt(), (2 * d).toInt(), (2 * d).toInt())
        }
        for ((i, name) in Borders.NAMES.withIndex()) {
            val t = TextView(this).apply {
                text = name
                textSize = 11f
                letterSpacing = 0.08f
                typeface = AppFonts.medium(context)
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams((64 * d).toInt(), (28 * d).toInt())
                setOnClickListener { v -> tickHaptic(v); setFx(fx.copy(border = i)); syncEditor() }
            }
            seg.addView(t)
            borderSegs.add(t)
        }
        row.addView(seg)
        b.sliderList.addView(row)
    }

    private fun syncEditor() {
        val look = currentLook()
        for ((s, get) in sliders) {
            s.setValue(get(fx))
            s.defaultValue = get(look?.fx ?: FxParams())
        }
        for ((i, t) in borderSegs.withIndex()) styleSeg(t, i == fx.border)
    }

    private fun openEditor() {
        val look = currentLook() ?: return
        if (editorOpen) return
        editorOpen = true
        editorOriginal = fx
        b.editorTitle.text = look.name
        b.editorSwatch.background = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.OVAL
            setColor(look.color)
        }
        syncEditor()
        ui.removeCallbacks(refreshThumbs)
        b.deck.visibility = View.INVISIBLE
        b.editorPanel.visibility = View.VISIBLE
        b.editorPanel.alpha = 0f
        b.editorPanel.translationY = 40f * resources.displayMetrics.density
        b.editorPanel.animate().alpha(1f).translationY(0f).setDuration(200).start()
    }

    private fun closeEditor(save: Boolean) {
        if (!editorOpen) return
        editorOpen = false
        val look = currentLook()
        if (save && look != null) {
            prefs.edit().putString("fx_" + look.id, fx.encode()).apply()
        } else {
            setFx(editorOriginal)
        }
        b.editorPanel.visibility = View.GONE
        b.deck.visibility = View.VISIBLE
        if (slot == Slot.LOOKS) ui.post(refreshThumbs)
    }

    /** A small ungraded frame arrives from the GL thread: grade it through every recipe. */
    private fun onThumb(src: Bitmap) {
        val list = looks
        io.execute {
            val w = src.width
            val h = src.height
            val base = IntArray(w * h)
            src.getPixels(base, 0, w, 0, 0, w, h)
            val out = HashMap<String, Bitmap>()
            for (look in list) {
                val px = base.copyOf()
                val s = look.source
                if (s != null) {
                    try { LutTable.load(this, s).apply(px, px.size) } catch (e: Exception) { continue }
                }
                out[look.id] = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
            }
            src.recycle()
            runOnUiThread { lookAdapter.setThumbs(out) }
        }
    }

    private fun launchImport() {
        try {
            pickCube.launch(arrayOf("*/*"))
        } catch (e: Exception) {
            toast("No file picker available")
        }
    }

    /** Imports one or many .cube files (select several in the picker). One bad file doesn't stop the rest. */
    private fun importCubes(uris: List<Uri>) {
        toast(if (uris.size == 1) "Importing LUT…" else "Importing ${uris.size} LUTs…")
        io.execute {
            val added = ArrayList<Look>()
            val failed = ArrayList<String>()
            for (uri in uris) {
                try {
                    added.add(LutLibrary.importCube(this, uri))
                } catch (e: OutOfMemoryError) {
                    failed.add((LutLibrary.queryName(this, uri) ?: "LUT") + " (too large)")
                } catch (e: Exception) {
                    if (e !is LutLibrary.ImportException) e.printStackTrace()
                    failed.add(LutLibrary.queryName(this, uri) ?: "a file")
                }
            }
            runOnUiThread {
                val last = added.lastOrNull()
                if (last != null) {
                    looks = LutLibrary.all(this)
                    lookAdapter.setLooks(looks, last.id)
                    applyLook(last, fromUser = true)
                    if (slot != Slot.LOOKS) showSlot(Slot.LOOKS)
                    b.cameraView.requestThumb()
                    b.lookStrip.scrollToPosition(lookAdapter.positionOf(last.id).coerceAtLeast(0))
                }
                val msg = when {
                    failed.isEmpty() && added.size == 1 -> "${added[0].name} added"
                    failed.isEmpty() -> "${added.size} LUTs added"
                    added.isEmpty() && failed.size == 1 -> "Couldn't import ${failed[0]}: not a valid .cube LUT"
                    else -> "${added.size} added, ${failed.size} couldn't be read: " + failed.take(3).joinToString(", ") +
                        (if (failed.size > 3) "…" else "")
                }
                Toast.makeText(this, msg, if (failed.isEmpty()) Toast.LENGTH_SHORT else Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun confirmDeleteLook(look: Look) {
        AlertDialog.Builder(this)
            .setTitle("Remove ${look.name}?")
            .setMessage("The imported LUT will be deleted from the app.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Remove") { _, _ ->
                look.source?.let { b.cameraView.forgetLut(it) }
                LutLibrary.delete(this, look)
                prefs.edit().remove("fx_" + look.id).apply()
                if (lookId == look.id) lookId = LutLibrary.DEFAULT_ID
                reloadLooks()
                b.cameraView.requestThumb()
            }
            .show()
    }

    // ---------- toggles ----------
    private fun cycleFlash() {
        if (caps?.flashAvailable != true) { toast("No flash on this camera"); return }
        val all = CameraGLView.Flash.values()
        flash = all[(flash.ordinal + 1) % all.size]
        b.cameraView.setFlash(flash)
        savePrefs()
        updateChips()
        toast("Flash ${flash.name}")
        tickHaptic(b.flashBtn)
    }

    private fun setFlashMode(index: Int) {
        if (caps?.flashAvailable != true) { toast("No flash on this camera"); syncCompose(); return }
        flash = CameraGLView.Flash.values().getOrElse(index) { CameraGLView.Flash.OFF }
        b.cameraView.setFlash(flash)
        savePrefs(); updateChips(); toast("Flash ${flash.name}")
    }

    private fun setGridSwitch(on: Boolean) {
        gridMode = if (on) { if (gridMode == OverlayView.GRID_OFF) 1 else gridMode } else OverlayView.GRID_OFF
        if (!cleanUi) b.overlay.grid = gridMode
        savePrefs(); updateChips()
        toast("Guides: " + OverlayView.GRID_NAMES[gridMode])
    }

    private fun setHistOn(on: Boolean) {
        histOn = on
        b.histogram.visibility = if (histOn) View.VISIBLE else View.INVISIBLE
        syncCompose()
    }

    private fun cycleResolution() {
        if (capturingNow) return
        if (resList.size <= 1) { toast(if (resList.isEmpty()) "Camera not ready" else "Only one resolution on this lens"); return }
        resIdx = (resIdx + 1) % resList.size
        val r = resList[resIdx]
        if (r.maxRes) toast("Full sensor ${r.size.width}×${r.size.height}: most detail, no zoom") else
            toast("${r.label} · ${r.size.width}×${r.size.height}")
        b.cameraView.setResolution(resIdx)
        updateChips()
        updateShotsLeft()
    }

    private fun toggleRaw() {
        if (capturingNow) return
        val c = caps
        if (c == null || !c.rawAvailable) {
            toast(if (resList.getOrNull(resIdx)?.maxRes == true) "RAW isn't available at full resolution"
                  else "RAW isn't available on this camera")
            return
        }
        rawOn = !rawOn
        b.cameraView.setRaw(rawOn)
        updateChips()
        updateShotsLeft()
        tickHaptic(b.rawChip)
    }

    private fun flipCamera() {
        if (capturingNow) return
        if (caps?.hasFront == false) { toast("Only one camera direction available"); return }
        front = !front
        releaseFocus()
        b.cameraView.setFront(front)
        b.flipBtn.animate().rotationBy(180f).setDuration(300).start()
    }

    private fun updatePeaking() {
        val on = when (peakMode) { 0 -> !focusAuto; 1 -> true; else -> false }
        b.cameraView.setPeaking(on)
    }

    private fun updateChips() {
        syncComposeLater()
        val flashOk = caps?.flashAvailable != false
        b.flashBtn.setImageResource(when (flash) {
            CameraGLView.Flash.OFF -> R.drawable.ic_flash_off
            CameraGLView.Flash.AUTO -> R.drawable.ic_flash_auto
            CameraGLView.Flash.ON -> R.drawable.ic_flash_on
            CameraGLView.Flash.TORCH -> R.drawable.ic_torch
        })
        b.flashBtn.imageTintList = ColorStateList.valueOf(if (flash != CameraGLView.Flash.OFF) yellow else ink)
        b.flashBtn.alpha = if (flashOk) 1f else 0.35f

        val t = timers[timerIdx]
        b.timerBtn.text = if (t == 0) "" else "${t}s"
        b.timerBtn.setTextColor(if (t > 0) yellow else ink)
        b.timerBtn.compoundDrawableTintList = ColorStateList.valueOf(if (t > 0) yellow else ink)

        b.gridBtn.imageTintList = ColorStateList.valueOf(if (gridMode != OverlayView.GRID_OFF) yellow else ink)
        b.gridBtn.contentDescription = "Frame guides: " + OverlayView.GRID_NAMES[gridMode]

        b.aspectBtn.text = aspects[aspectIdx].first
        b.resChip.text = resList.getOrNull(resIdx)?.label ?: "—"
        b.rawChip.text = if (rawOn) "RAW" else "JPG"
        b.resChip.text = (resList.getOrNull(resIdx)?.label ?: "—").uppercase(Locale.US)
        b.rawChip.setTextColor(if (rawOn) yellow else ink)
        b.rawChip.alpha = if (caps?.rawAvailable == false) 0.45f else 1f
    }

    /** Fixed preview frame: top-bar + fixed deck insets, plate-independent. */
    private fun applyPreviewFrame() {
        val dm = resources.displayMetrics
        val screenDp = dm.heightPixels / dm.density
        val topPx = (PreviewFrame.TOP_BAR_DP * dm.density).toInt()
        val bottomPx = (PreviewFrame.deckHeightDp(screenDp) * dm.density).toInt()
        val sidePx = (PreviewFrame.SIDE_MARGIN_DP * dm.density).toInt()
        b.cameraView.setPreviewInsets(topPx, bottomPx, sidePx)
        b.overlay.setPreviewInsets(topPx, bottomPx, sidePx)
    }

    private fun applyAspect() {
        val (_, long, short) = aspects[aspectIdx]
        applyPreviewFrame()
        b.cameraView.setAspect(short, long)
        b.overlay.setAspect(short, long)
        b.overlay.hideFocus()
        updateChips()
        b.overlay.post { positionFrameOverlays() }
    }

    /** Status, histogram, readout, badges and zoom stops sit inside the visible frame. */
    private fun positionFrameOverlays() {
        val f = b.overlay.frameRect()
        if (f.isEmpty) return
        val h = b.overlay.height.toFloat()
        // the format pill lives in the top bar now; frame badges track the visible frame
        b.statusBox.translationX = f.left
        b.statusBox.translationY = f.top
        b.afBadge.translationY = f.top
        b.meBadge.translationX = -(b.overlay.width - f.right)
        b.meBadge.translationY = f.top
        b.zoomRow.translationY = -(h - f.bottom)
    }

    private fun rotateIcons(orientation: Int) {
        val target = when (orientation) { 90 -> -90f; 180 -> 180f; 270 -> 90f; else -> 0f }
        if (target == uiRotation) return
        uiRotation = target
        val views = mutableListOf<View>(b.settingsBtn, b.gridBtn, b.galleryThumb, b.flashBtn, b.timerBtn,
            b.centerBtn, b.hideBtn, b.flipBtn, b.countdownText)
        views.addAll(zoomStopViews)
        for (v in views) {
            val cur = v.rotation
            val diff = ((target - cur) % 360f + 540f) % 360f - 180f
            v.animate().rotation(cur + diff).setDuration(280).start()
        }
    }

    // ---------- settings sheet ----------
    private fun showSettings() {
        val dialog = BottomSheetDialog(this)
        val d = resources.displayMetrics.density
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((18 * d).toInt(), (18 * d).toInt(), (18 * d).toInt(), (24 * d).toInt())
        }
        val title = TextView(this).apply {
            text = "SETTINGS"
            setTextColor(Color.WHITE)
            textSize = 17f
            typeface = AppFonts.semiBold(context)
            letterSpacing = 0.1f
            setPadding((4 * d).toInt(), 0, 0, (12 * d).toInt())
        }
        list.addView(title)

        fun row(label: String, value: () -> String, onClick: () -> Unit) {
            val r = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding((20 * d).toInt(), 0, (20 * d).toInt(), 0)
                background = getDrawable(R.drawable.leather_pill)
                elevation = 8 * d
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (56 * d).toInt())
                    .apply { bottomMargin = (10 * d).toInt() }
                isClickable = true
                isFocusable = true
            }
            val l = TextView(this).apply {
                text = label; setTextColor(Color.WHITE); textSize = 13f
                typeface = AppFonts.semiBold(context); letterSpacing = 0f; includeFontPadding = false
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            val v = TextView(this).apply {
                text = value(); setTextColor(Color.argb(255, 200, 200, 200)); textSize = 12f
                typeface = AppFonts.medium(context); letterSpacing = -0.01f; includeFontPadding = false; fontFeatureSettings = "tnum"
            }
            r.addView(l); r.addView(v)
            r.setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                onClick()
                v.text = value()
            }
            list.addView(r)
        }
        fun onOff(on: Boolean) = if (on) "ON" else "OFF"

        // Binary setting as a skeuomorphic sliding switch (recessed track, dot-grip thumb).
        fun switchRow(label: String, checked: () -> Boolean, enabled: () -> Boolean = { true },
                      onToggle: () -> Unit) {
            val r = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding((20 * d).toInt(), 0, (8 * d).toInt(), 0)
                background = getDrawable(R.drawable.leather_pill)
                elevation = 8 * d
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (56 * d).toInt())
                    .apply { bottomMargin = (10 * d).toInt() }
            }
            val l = TextView(this).apply {
                text = label; setTextColor(Color.WHITE); textSize = 13f
                typeface = AppFonts.semiBold(context); letterSpacing = 0f; includeFontPadding = false
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            val sw = MatteSwitch(this).apply {
                contentDescription = label
                setChecked(checked(), animate = false)
                isEnabled = enabled()
                this.onToggle = { onToggle(); post { setChecked(checked()); isEnabled = enabled() } }
            }
            r.addView(l); r.addView(sw)
            list.addView(r)
        }

        row("RESOLUTION", { resList.getOrNull(resIdx)?.let { "${it.label} · ${it.size.width}×${it.size.height}" } ?: "—" }) { cycleResolution() }
        switchRow("RAW + JPG", { rawOn }, { caps?.rawAvailable == true }) { toggleRaw() }
        switchRow("ULTRA HDR", { caps?.ultraHdrOn == true },
            { caps?.ultraHdrAvailable == true }) {
            val c = caps
            if (c == null || !c.ultraHdrAvailable) {
                toast(if (!UltraHdr.platformSupports()) "Ultra HDR needs Android 14 or newer"
                      else "This lens doesn't offer Ultra HDR at this resolution")
            } else {
                ultraHdrOn = !c.ultraHdrOn
                prefs.edit().putBoolean("ultraHdr", ultraHdrOn).apply()
                b.cameraView.setUltraHdr(ultraHdrOn)
                caps = c.copy(ultraHdrOn = ultraHdrOn)
            }
        }
        switchRow("KEEP ORIGINAL", { keepOriginal }) {
            keepOriginal = !keepOriginal
            prefs.edit().putBoolean("keepOriginal", keepOriginal).apply()
            toast(if (keepOriginal) "With a look or effects on, the untouched camera JPEG is also saved to Pictures/CKMRA/Originals"
                  else "Only the graded photo is saved")
        }
        row("MULTI EXPOSURE", { if (meOn) "$meTarget · ${meMode.label}" else "OFF" }) {
            dialog.dismiss(); showMultiExposureSheet()
        }
        row("NOISE REDUCTION", {
            val names = listOf("AUTO", "HIGH", "LOW", "OFF")
            val m = b.cameraView.noiseMode
            if (m == 0) "AUTO · " + names[b.cameraView.effectiveNoiseMode()] else names[m]
        }) {
            b.cameraView.noiseMode = (b.cameraView.noiseMode + 1) % 4
            prefs.edit().putInt("noiseMode", b.cameraView.noiseMode).apply()
            toast(when (b.cameraView.effectiveNoiseMode()) {
                1 -> if (b.cameraView.softNrChip) "High: smoothest, but on this phone it can look painted (watercolour)"
                     else "High: the camera's strongest smoothing and sharpening"
                2 -> "Low: keeps fine texture, a little grain in the dark"
                else -> "Off: most detail and most noise"
            })
        }
        row("GRID", { OverlayView.GRID_NAMES[gridMode] }) {
            gridMode = (gridMode + 1) % OverlayView.GRID_NAMES.size; if (!cleanUi) b.overlay.grid = gridMode; updateChips()
        }
        switchRow("LEVEL", { levelOn }) { levelOn = !levelOn; b.overlay.levelOn = levelOn && !cleanUi }
        switchRow("HISTOGRAM", { histOn }) { setHistOn(!histOn) }
        row("FOCUS PEAKING", { listOf("MANUAL FOCUS", "ALWAYS", "OFF")[peakMode] }) { peakMode = (peakMode + 1) % 3; updatePeaking() }
        switchRow("ZEBRA STRIPES", { zebraOn }) { zebraOn = !zebraOn; b.cameraView.setZebra(zebraOn) }
        switchRow("SHUTTER SOUND", { soundOn }) { soundOn = !soundOn }
        switchRow("CLEAN VIEW", { cleanUi }) { setCleanUi(!cleanUi) }
        row("VOLUME KEYS", { listOf("SHUTTER", "ZOOM", "VOLUME")[volumeAction] }) { volumeAction = (volumeAction + 1) % 3 }
        row("IMPORT .CUBE LUT", { "+" }) { dialog.dismiss(); launchImport() }
        if (BuildConfig.SHOW_DONATE) {
            row("BUY ME A COFFEE", { "›" }) { dialog.dismiss(); com.mehedi.fndrcam.editor.ui.Sheets.coffee(this) }
        }
        row("ACTION PLATE", { plateId.name }) {
            plateId = plateStore.cycle().id; syncCompose()
        }
        row("PROFILES", { profileName.ifEmpty { "—" } }) { dialog.dismiss(); showProfiles() }
        row("PHOTO FORMAT", { photoFormat }) {
            photoFormat = when (photoFormat) { "JPEG" -> "HEIF"; "HEIF" -> "TIFF"; else -> "JPEG" }
            prefs.edit().putString("photoFormat", photoFormat).apply()
            toast("Graded photos save as " + photoFormat + if (photoFormat == "HEIF") " (.heic)" else "")
        }
        row("VIDEO", { videoResLabel + " · " + videoFps + "fps · " + videoCodec.name }) {
            videoResLabel = when (videoResLabel) { "4K" -> "1080p"; "1080p" -> "720p"; else -> "4K" }
            prefs.edit().putString("videoRes", videoResLabel).apply()
        }
        row("VIDEO FPS", { videoFps.toString() }) {
            videoFps = when (videoFps) { 24 -> 25; 25 -> 30; 30 -> 60; else -> 24 }
            prefs.edit().putInt("videoFps", videoFps).apply()
        }
        row("VIDEO CODEC", { videoCodec.name }) {
            videoCodec = VideoCodec.entries[(videoCodec.ordinal + 1) % VideoCodec.entries.size]
            prefs.edit().putString("videoCodec", videoCodec.name).apply()
            toast("Codec availability is device-dependent; unsupported combos are refused, not faked")
        }
        row("VIDEO PROFILE", { videoProfile.displayName }) {
            videoProfile = VideoProfile.entries[(videoProfile.ordinal + 1) % VideoProfile.entries.size]
            prefs.edit().putString("videoProfile", videoProfile.name).apply()
            toast(videoProfile.description)
        }
        switchRow("CLIPPING WARNINGS", { clipOn }) {
            clipOn = !clipOn; b.cameraView.setClipping(clipOn)
            prefs.edit().putBoolean("clipOn", clipOn).apply(); syncCompose()
        }
        row("ANAMORPHIC DESQUEEZE", { if (desqueeze == 1f) "OFF" else desqueeze.toString() + "x" }) {
            desqueeze = when (desqueeze) { 1f -> 1.33f; 1.33f -> 1.5f; else -> 1f }
            b.cameraView.setDesqueeze(desqueeze)
            prefs.edit().putFloat("desqueeze", desqueeze).apply()
            toast("Preview desqueeze only; recorded file is not stretched")
        }
        switchRow("ORIENTATION LOCK", { orientationLocked }) {
            orientationLocked = !orientationLocked
            requestedOrientation = if (orientationLocked)
                android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LOCKED
            else android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
        row("CAPABILITIES", { "›" }) {
            dialog.dismiss()
            val lines = try {
                Capability.reports(this).flatMap { it.summaryLines() }
            } catch (e: Exception) { listOf("Capability check failed: " + e.message) }
            AlertDialog.Builder(this).setTitle("CKMRA capabilities")
                .setMessage(lines.joinToString("\n"))
                .setPositiveButton("Close", null).show()
        }
        row("ABOUT", { "›" }) { dialog.dismiss(); openAbout() }

        val scroll = ScrollView(this).apply {
            background = getDrawable(R.drawable.sheet_bg)
            addView(list)
        }
        dialog.setContentView(scroll)
        dialog.setOnShowListener {
            dialog.findViewById<View>(MaterialR.id.design_bottom_sheet)?.setBackgroundColor(Color.TRANSPARENT)
        }
        dialog.setOnDismissListener { savePrefs() }
        dialog.show()
    }

    // ---------- prefs ----------
    private fun loadPrefs() {
        lookId = prefs.getString("look", LutLibrary.DEFAULT_ID) ?: LutLibrary.DEFAULT_ID
        aspectIdx = prefs.getInt("aspect", 0).coerceIn(0, aspects.size - 1)
        flash = CameraGLView.Flash.values().getOrElse(prefs.getInt("flash", 0)) { CameraGLView.Flash.OFF }
        timerIdx = if (prefs.contains("timerSec")) {
            timers.indexOf(prefs.getInt("timerSec", 0)).coerceAtLeast(0)
        } else {
            // v8 stored an index into [0,3,10]; map it to seconds, then to the new list
            timers.indexOf(listOf(0, 3, 10).getOrElse(prefs.getInt("timer", 0)) { 0 }).coerceAtLeast(0)
        }
        b.cameraView.noiseMode = prefs.getInt("noiseMode", 0).coerceIn(0, 3)
        keepOriginal = prefs.getBoolean("keepOriginal", true)
        bakedIn = prefs.getBoolean("bakedIn", true)
        favLooks = prefs.getStringSet("favLooks", emptySet()) ?: emptySet()
        processingMode = ProcessingMode.entries.firstOrNull {
            it.name == prefs.getString("processingMode", "NATURAL") } ?: ProcessingMode.NATURAL
        dreLevel = DreLevel.entries.firstOrNull {
            it.name == prefs.getString("dreLevel", "OFF") } ?: DreLevel.OFF
        meOn = prefs.getBoolean("meOn", false)
        meParams = MeParams(
            mode = BlendMode.values().getOrNull(prefs.getInt("meMode", BlendMode.BRIGHT.ordinal)) ?: BlendMode.BRIGHT,
            opacity = prefs.getFloat("meOpacity", 1f),
            threshold = prefs.getFloat("meThreshold", 0.35f),
            softness = prefs.getFloat("meSoftness", 0.12f),
            invert = prefs.getBoolean("meInvert", false),
            monoBase = prefs.getBoolean("meMono", false)
        )
        meTarget = prefs.getInt("meTarget", 2).coerceIn(2, 9)
        meReviewOn = prefs.getBoolean("meReview", true)
        meAutoIdx = prefs.getInt("meAuto", 0).coerceIn(0, meAutoSecs.size - 1)
        meSession?.let { s ->
            if (s.closed) meSession = null
            else { bindMe(s); s.configure(s.params, s.target) } // re-sends the ghost to the new view
        }
        updateMeBadge()
        ultraHdrOn = prefs.getBoolean("ultraHdr", false)
        b.cameraView.preferUltraHdr(ultraHdrOn)
        gridMode = prefs.getInt("grid", OverlayView.GRID_CROSS).coerceIn(0, OverlayView.GRID_NAMES.size - 1)
        levelOn = prefs.getBoolean("level", true)
        histOn = prefs.getBoolean("hist", true)
        peakMode = prefs.getInt("peak", 0).coerceIn(0, 2)
        zebraOn = prefs.getBoolean("zebra", false)
        soundOn = prefs.getBoolean("sound", true)
        volumeAction = prefs.getInt("volume", 0).coerceIn(0, 2)
        customSlot = prefs.getInt("customSlot", 0).coerceIn(0, 1)
    }

    private fun savePrefs() {
        prefs.edit()
            .putString("look", lookId)
            .putInt("aspect", aspectIdx)
            .putInt("flash", flash.ordinal)
            .putInt("timer", timerIdx)
            .putInt("timerSec", timers[timerIdx])
            .putInt("grid", gridMode)
            .putBoolean("level", levelOn)
            .putBoolean("hist", histOn)
            .putInt("peak", peakMode)
            .putBoolean("zebra", zebraOn)
            .putBoolean("sound", soundOn)
            .putInt("volume", volumeAction)
            .putInt("customSlot", customSlot)
            .apply()
    }

    // ---------- shots left ----------
    private fun updateShotsLeft() {
        val res = resList.getOrNull(resIdx)
        val raw = rawOn
        io.execute {
            val free = try { StatFs(filesDir.path).availableBytes } catch (e: Exception) { -1L }
            val px = res?.let { it.size.width.toLong() * it.size.height } ?: 12_000_000L
            // ~0.7 bytes per pixel for a quality-100 JPEG (twice with KEEP ORIGINAL), plus ~2 for a DNG
            val jpg = if (keepOriginal) 1.4 else 0.7
            val perShot = (px * (if (raw) jpg + 2.0 else jpg)).toLong().coerceAtLeast(1L)
            val shots = if (free < 0) -1L else free / perShot
            runOnUiThread {
                b.shotsLeft.text = when {
                    shots < 0 -> "—"
                    shots > 9999 -> "9999+"
                    else -> shots.toString()
                }
                b.shotsLeft.setTextColor(if (shots in 0L..49L) needleRed else ink)
                lowStorage = shots in 0L..49L
                updateStatusDot(pendingSaves > 0)
            }
        }
    }

    // ---------- thumbnails / navigation ----------
    private fun loadLatestThumb() {
        io.execute {
            val latest = MediaRepo.photos(this, limit = 1).firstOrNull() ?: return@execute
            runOnUiThread { showThumb(latest) }
        }
    }

    private fun showThumb(uri: Uri) {
        io.execute {
            val bmp = try { contentResolver.loadThumbnail(uri, Size(240, 240), null) } catch (e: Exception) { null }
            if (bmp != null) runOnUiThread {
                galleryBitmap = bmp
                b.galleryThumb.setImageBitmap(bmp)
                syncCompose()
                b.galleryThumb.clipToOutline = true
                b.galleryThumb.scaleX = 0.8f; b.galleryThumb.scaleY = 0.8f
                b.galleryThumb.animate().scaleX(1f).scaleY(1f).setDuration(220).start()
            }
        }
    }

    private var lowStorage = false

    /** Top-bar LED matrix: pale yellow ready, brighter while developing, muted red when storage is nearly full. */
    private fun updateStatusDot(busy: Boolean) {
        val c = when { lowStorage -> needleRed; busy -> Color.parseColor("#FFF6DE"); else -> Color.parseColor("#FFF3D6") }
        b.statusDot.imageTintList = ColorStateList.valueOf(c)
        b.statusDot.alpha = 1f
        b.statusDot.contentDescription = when { lowStorage -> "Storage almost full"; busy -> "Saving"; else -> "Camera ready" }
    }

    private fun openAbout() {
        startActivity(Intent(this, AboutActivity::class.java))
        @Suppress("DEPRECATION")
        overridePendingTransition(R.anim.slide_in_right, R.anim.slide_out_left)
    }

    // ---------- formatting ----------
    private fun evValue(): Double = evSteps * (caps?.evStep ?: 0.5)

    private fun evLabel(ev: Double): String =
        if (abs(ev) < 0.01) "EV 0.0" else "EV " + (if (ev > 0) "+" else "-") + String.format(Locale.US, "%.1f", abs(ev))

    private fun speedLabel(sec: Double): String {
        if (sec <= 0) return "—"
        return if (sec >= 0.3) {
            val s = if (sec >= 10 || abs(sec - sec.roundToInt()) < 0.05) sec.roundToInt().toString()
                    else String.format(Locale.US, "%.1f", sec)
            "$s\""
        } else "1/${(1 / sec).roundToInt()}"
    }

    private fun focusDiopters(idx: Int): Float = idx / 100f * (caps?.minFocusDiopters ?: 0f)

    private fun focusLabel(idx: Int): String = distanceLabel(focusDiopters(idx))

    private fun distanceLabel(diopters: Float): String {
        if (diopters < 0.02f) return "∞"
        val m = 1f / diopters
        return when {
            m >= 10f -> "${m.roundToInt()}M"
            m >= 1f -> String.format(Locale.US, "%.1fM", m)
            else -> "${(m * 100).roundToInt()}CM"
        }
    }

    private fun zoomLabel(z: Float): String {
        val r = (z * 10).roundToInt() / 10f
        return if (abs(r - r.roundToInt()) < 0.01f && r >= 1f) "${r.roundToInt()}×"
        else String.format(Locale.US, "%.1f×", r).removePrefix("0")
    }

    private fun stopLabel(z: Float): String {
        val r = (z * 10).roundToInt() / 10f
        return if (r < 1f) String.format(Locale.US, "%.1f", r).removePrefix("0")
        else if (abs(r - r.roundToInt()) < 0.01f) "${r.roundToInt()}×"
        else String.format(Locale.US, "%.1f", r)
    }

    private fun nearestIndex(list: List<Double>, v: Double): Int {
        if (list.isEmpty()) return 0
        var best = 0
        for (i in list.indices) if (abs(list[i] - v) < abs(list[best] - v)) best = i
        return best
    }

    private fun nearestIndexF(arr: FloatArray, v: Float): Int {
        if (arr.isEmpty()) return 0
        var best = 0
        for (i in arr.indices) if (abs(arr[i] - v) < abs(arr[best] - v)) best = i
        return best
    }

    private fun tickHaptic(v: View) { v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }


    // ---------- CKMRA pro: modes / profiles / video ----------
    private fun setModeCode(mode: CameraMode) {
        if (recording && mode != CameraMode.MO) stopRecording()
        modeCode = mode
        modeStore.setActiveMode(mode)
        modeStore.profileId(mode)?.let { id -> profileStore.get(id)?.let { applyProfile(it, announce = false) } }
        toast(modeStore.name(mode) + " mode" + if (mode == CameraMode.MO) " · shutter records video" else "")
        syncCompose()
    }

    private fun applyProfile(p: CameraProfile, announce: Boolean = true) {
        profileStore.setActive(p.id)
        profileName = p.name
        modeCode = p.mode; modeStore.setActiveMode(p.mode)
        plateId = p.plateId; plateStore.setActive(p.plateId)
        p.lookId?.let { id -> looks.firstOrNull { it.id == id }?.let { applyLook(it, fromUser = true) } }
        aspects.indexOfFirst { it.first == p.aspect }.takeIf { it >= 0 }?.let { aspectIdx = it; applyAspect() }
        photoFormat = when (p.format) {
            CaptureFormat.HEIF, CaptureFormat.RAW_HEIF -> "HEIF"
            else -> "JPEG"
        }
        if (p.format.includesRaw && !rawOn && caps?.rawAvailable == true) toggleRaw()
        if (!p.format.includesRaw && rawOn) toggleRaw()
        val c = caps
        if (c != null && c.evStep > 0) {
            evSteps = (p.ev / c.evStep).roundToInt().coerceIn(c.evMin, c.evMax)
            b.cameraView.setEvSteps(evSteps); configureEvDial()
        }
        when (p.wbMode) {
            WbMode.AUTO -> setWbAuto()
            WbMode.KELVIN -> onWbPad(p.kelvin ?: 5600, p.tint, true)
            else -> {
                val awb = when (p.wbMode) {
                    WbMode.DAYLIGHT -> CameraMetadata.CONTROL_AWB_MODE_DAYLIGHT
                    WbMode.CLOUDY -> CameraMetadata.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT
                    WbMode.SHADE -> CameraMetadata.CONTROL_AWB_MODE_SHADE
                    WbMode.TUNGSTEN -> CameraMetadata.CONTROL_AWB_MODE_INCANDESCENT
                    else -> CameraMetadata.CONTROL_AWB_MODE_FLUORESCENT
                }
                if (supportedWbPresets().any { it.first == awb }) setWbPreset(awb)
                else onWbPad(p.kelvin ?: 5600, p.tint, true)
            }
        }
        if (caps?.manualSupported == true) {
            if (p.iso != null && isoList.isNotEmpty()) {
                isoIdx = isoList.indices.minByOrNull { abs(isoList[it] - p.iso) } ?: 0
                isoAuto = false; b.cameraView.setIsoManual(isoList[isoIdx])
            } else { isoAuto = true; b.cameraView.setIsoManual(null) }
            if (p.shutterNs != null && ssList.isNotEmpty()) {
                val secs = p.shutterNs / 1e9
                ssIdx = ssList.indices.minByOrNull { abs(ssList[it] - secs) } ?: 0
                ssAuto = false; b.cameraView.setShutterManual((ssList[ssIdx] * 1e9).toLong())
            } else { ssAuto = true; b.cameraView.setShutterManual(null) }
        }
        if (p.focusMode == FocusMode.MANUAL && caps?.focusManual == true) {
            focusAuto = false; focusIdx = 50
            b.cameraView.setManualFocus(0.5f)
        } else { focusAuto = true; b.cameraView.setManualFocus(null) }
        videoFps = p.videoFps; videoResLabel = p.videoResolutionLabel
        videoCodec = p.videoCodec
        prefs.edit().putString("photoFormat", photoFormat).putInt("videoFps", videoFps)
            .putString("videoRes", videoResLabel).putString("videoCodec", videoCodec.name).apply()
        updateExposureKeys(); updateChips(); savePrefs()
        if (announce) {
            val skipped = mutableListOf<String>()
            if (p.format.includesRaw && caps?.rawAvailable != true) skipped += "RAW"
            if ((p.iso != null || p.shutterNs != null) && caps?.manualSupported != true)
                skipped += "manual ISO/shutter"
            if (p.focusMode == FocusMode.MANUAL && caps?.focusManual != true)
                skipped += "manual focus"
            if (p.lookId != null && looks.none { it.id == p.lookId }) skipped += "look"
            toast("Profile: " + p.name +
                if (skipped.isEmpty()) "" else " (not supported here: " + skipped.joinToString(", ") + ")")
        }
        syncCompose()
    }

    private fun currentAsProfile(name: String): CameraProfile = CameraProfile(
        id = "", name = name, mode = modeCode,
        format = when {
            rawOn && photoFormat == "HEIF" -> CaptureFormat.RAW_HEIF
            rawOn -> CaptureFormat.RAW_JPEG
            photoFormat == "HEIF" -> CaptureFormat.HEIF
            else -> CaptureFormat.JPEG
        },
        resolutionLabel = resList.getOrNull(resIdx)?.label ?: "",
        aspect = aspects[aspectIdx].first, lookId = lookId,
        wbMode = when {
            wbPreset != null -> WbMode.DAYLIGHT
            wbKelvin != null -> WbMode.KELVIN
            else -> WbMode.AUTO
        },
        kelvin = wbKelvin, tint = wbTint,
        iso = if (isoAuto) null else isoList.getOrNull(isoIdx),
        shutterNs = if (ssAuto) null else ssList.getOrNull(ssIdx)?.let { (it * 1e9).toLong() },
        ev = evValue().toFloat(),
        focusMode = if (focusAuto) FocusMode.AUTO else FocusMode.MANUAL,
        videoFps = videoFps, videoResolutionLabel = videoResLabel,
        videoCodec = videoCodec, plateId = plateId
    )

    /** Light-sheet profile cards from the real store (v23). */
    private fun profileCards(): List<ProfileCard> {
        val activeId = profileStore.active()?.id
        return profileStore.list().map { p ->
            val lookLabel = looks.firstOrNull { it.id == p.lookId }?.short?.uppercase(Locale.US)
                ?: (p.lookId ?: "NTRL").uppercase(Locale.US)
            ProfileCard(
                id = p.id, name = p.name, modeCode = p.mode.code,
                slot = p.mode.ordinal + 1, active = p.id == activeId,
                specLine = listOf(lookLabel, p.format.label,
                    p.resolutionLabel.ifBlank { "12 MP" }, p.aspect)
                    .joinToString("  ·  "),
                lookLabel = lookLabel,
                wbLabel = when (p.wbMode) {
                    WbMode.AUTO -> "AWB"
                    WbMode.KELVIN -> "${p.kelvin ?: 5600}K"
                    else -> p.wbMode.label
                },
                evLabel = "A " + String.format(Locale.US, "%+.1f EV", p.ev)
                    .replace("+0.0", "0.0"),
                lensLabel = p.focalMm?.let { "${it.toInt()}mm" }
                    ?: p.lensLabel.ifBlank { "24mm" },
                fileLabel = "Library"
            )
        }
    }

    private fun saveCurrentProfileDialog() {
        val profiles = profileStore.list()
        val input = android.widget.EditText(this).apply { hint = "Profile name" }
        AlertDialog.Builder(this).setTitle("Save profile").setView(input)
            .setPositiveButton("Save") { _, _ ->
                val name = input.text.toString().ifBlank { "Profile " + (profiles.size + 1) }
                val saved = profileStore.create(currentAsProfile(name))
                applyProfile(saved)
            }
            .setNegativeButton("Cancel", null).show()
    }

    private fun showProfiles() {
        val profiles = profileStore.list()
        val labels = profiles.map { p ->
            (if (p.name == profileName) "● " else "○ ") + p.name + "  ·  " + p.mode.code +
                "  ·  " + (p.lookId ?: "natural")
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("CKMRA Profiles")
            .setItems(labels) { _, which -> applyProfile(profiles[which]) }
            .setPositiveButton("Save current") { _, _ ->
                val input = android.widget.EditText(this).apply { hint = "Profile name" }
                AlertDialog.Builder(this).setTitle("Save profile").setView(input)
                    .setPositiveButton("Save") { _, _ ->
                        val name = input.text.toString().ifBlank { "Profile " + (profiles.size + 1) }
                        val saved = profileStore.create(currentAsProfile(name))
                        applyProfile(saved)
                    }
                    .setNegativeButton("Cancel", null).show()
            }
            .setNeutralButton("Duplicate active") { _, _ ->
                profileStore.active()?.let { profileStore.duplicate(it.id); toast("Duplicated " + it.name) }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun toggleRecording() { if (recording) stopRecording() else startRecording() }

    private fun startRecording() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermission.launch(Manifest.permission.RECORD_AUDIO)
            toast("Microphone permission needed for video audio — tap shutter again after allowing")
            return
        }
        val (w, h) = when (videoResLabel) {
            "4K" -> 3840 to 2160; "1080p" -> 1920 to 1080; else -> 1280 to 720
        }
        val dir = java.io.File(getExternalFilesDir(null), "CKMRA/Video").apply { mkdirs() }
        val file = java.io.File(dir, "CKMRA_" + System.currentTimeMillis() + ".mp4")
        try {
            val engine = VideoEngine()
            val config = VideoConfig.recommended(w, h, videoFps, videoCodec,
                audioEnabled = true, profile = videoProfile)
            val surface = engine.prepare(this, config, file)
            videoEngine = engine; recFile = file
            b.cameraView.setVideoSurface(surface, videoFps)
            // session rebuild is async on the GL thread; start once it has had a beat
            ui.postDelayed({
                try {
                    engine.start(); recording = true
                    audioMeter = AudioLevelMeter().also { m ->
                        m.start(this) { level -> runOnUiThread { audioDb = level.rmsDbFs.toFloat() } }
                    }
                    ui.post(recTick); syncCompose()
                    toast("Recording " + videoResLabel + " " + videoFps + "fps " + videoCodec.name)
                } catch (e: Exception) {
                    toast("Video start failed: " + (e.message ?: "unsupported on this lens"))
                    b.cameraView.setVideoSurface(null, videoFps)
                    engine.release(); videoEngine = null
                }
            }, 700)
        } catch (e: Exception) {
            toast("Video not supported at " + videoResLabel + "/" + videoFps + "fps " +
                videoCodec.name + " on this device — change it in Settings")
        }
    }

    private fun stopRecording() {
        val engine = videoEngine ?: return
        recording = false
        ui.removeCallbacks(recTick)
        audioMeter?.stop(); audioMeter = null
        val result = try { engine.stop() } catch (e: Exception) { null }
        b.cameraView.setVideoSurface(null, videoFps)
        engine.release(); videoEngine = null
        val file = recFile; recFile = null
        if (result?.success == true && file != null && file.exists()) {
            // publish to Movies/CKMRA
            io.execute {
                try {
                    val values = android.content.ContentValues().apply {
                        put(android.provider.MediaStore.Video.Media.DISPLAY_NAME, file.name)
                        put(android.provider.MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                        put(android.provider.MediaStore.Video.Media.RELATIVE_PATH, "Movies/CKMRA")
                    }
                    val uri = contentResolver.insert(
                        android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                    if (uri != null) contentResolver.openOutputStream(uri)?.use { out ->
                        file.inputStream().use { it.copyTo(out) }
                    }
                    runOnUiThread { toast("Video saved to Movies/CKMRA · " +
                        VideoStorage.formatElapsedMs(result.durationMs)) }
                } catch (e: Exception) {
                    runOnUiThread { toast("Video kept at " + file.absolutePath) }
                }
            }
        } else {
            file?.delete()
            toast("Recording discarded (too short or no frames)")
        }
        syncCompose()
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    // ---------- multiple exposure ----------
    private fun saveMePrefs() {
        prefs.edit().putBoolean("meOn", meOn).putInt("meMode", meParams.mode.ordinal).putInt("meTarget", meTarget)
            .putFloat("meOpacity", meParams.opacity).putFloat("meThreshold", meParams.threshold)
            .putFloat("meSoftness", meParams.softness).putBoolean("meInvert", meParams.invert)
            .putBoolean("meMono", meParams.monoBase).putBoolean("meReview", meReviewOn).putInt("meAuto", meAutoIdx).apply()
    }

    private fun meSessionOrNew(): MultiExposure {
        meSession?.let { if (!it.closed) return it }
        MultiExposure.clearCache(this) // leftovers of a sequence the system killed
        val s = MultiExposure(this, meParams.copy(fill = FillTransform()), meTarget, review = meReviewOn)
        bindMe(s)
        meSession = s
        return s
    }

    private fun bindMe(s: MultiExposure) {
        s.onChanged = { count, target, ghost ->
            runOnUiThread {
                if (meSession !== s) { ghost?.recycle(); return@runOnUiThread }
                if (s.closed) meSession = null
                b.cameraView.setGhost(ghost, s.params, count)
                updateMeBadge(count, target)
                if (count > 0 && ghost != null) b.cameraView.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            }
        }
        s.onReady = {
            runOnUiThread {
                meAutoLeft = 0; ui.removeCallbacks(meAutoShot)
                if (meSession === s && !isFinishing) openMeReview(s)
            }
        }
    }

    private fun updateMeBadge(count: Int = meSession?.count ?: 0, target: Int = meSession?.target ?: meTarget) {
        if (!meOn) { b.meBadge.visibility = View.GONE; return }
        b.meBadge.visibility = View.VISIBLE
        val auto = if (meAutoSecs[meAutoIdx] > 0f) " · AUTO" else ""
        b.meBadge.text = "ME ${count}/${target} · ${(meSession?.mode ?: meMode).label}$auto"
    }

    /** The review / darkroom screen: place, blend, refine, save. */
    private fun openMeReview(s: MultiExposure) {
        if (s.count < 2) { toast("Take at least two exposures first"); return }
        val look = currentLook()
        val (_, long, short) = aspects[aspectIdx]
        MeReview(this, s, look?.source, fx.intensity, long, short, yellow,
            onSave = { p ->
                meParams = p.copy(fill = FillTransform()); saveMePrefs()
                pendingSaves++; setBusyUi()
                s.finishNow(p) { r ->
                    runOnUiThread {
                        pendingSaves = max(0, pendingSaves - 1); setBusyUi()
                        if (r.uri != null) {
                            sessionShots++
                            b.shotCount.text = sessionShots.toString()
                            showThumb(r.uri); updateShotsLeft()
                            toast("Multiple exposure saved")
                        } else toast(r.error ?: "Could not save")
                    }
                }
            },
            onClose = { p ->
                // back to the camera with the frames kept; the viewfinder follows the new settings
                meParams = p.copy(fill = FillTransform()); saveMePrefs()
                s.configure(p, s.target)
            },
            onDiscard = {
                s.discard(); meSession = null
                b.cameraView.setGhost(null, meParams, 0)
                updateMeBadge()
            }
        ).show()
    }

    /** Review / undo / discard, from the badge or the back gesture. */
    private fun showMeActions() {
        val s = meSession
        val n = s?.count ?: 0
        if (s == null || n == 0) { showMultiExposureSheet(); return }
        val items = ArrayList<String>()
        if (n >= 2) items.add("Review & save · $n exposures")
        items.add("Undo last exposure")
        items.add("Settings")
        items.add("Discard sequence")
        AlertDialog.Builder(this)
            .setTitle("Multiple exposure · $n of ${s.target}")
            .setItems(items.toTypedArray()) { _, i ->
                val it = items[i]
                when {
                    it.startsWith("Review") -> openMeReview(s)
                    it.startsWith("Undo") -> s.undo { }
                    it == "Settings" -> showMultiExposureSheet()
                    else -> confirmDiscardMe()
                }
            }
            .setNegativeButton("Keep shooting", null)
            .show()
    }

    private fun confirmDiscardMe(then: () -> Unit = {}) {
        val s = meSession
        if (s == null || s.count == 0) { then(); return }
        AlertDialog.Builder(this)
            .setTitle("Discard ${s.count} exposure(s)?")
            .setMessage(if (keepOriginal) "The blend is lost. Source frames already saved in Pictures/CKMRA/Originals stay there."
                        else "The frames shot so far will be lost.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Discard") { _, _ ->
                meAutoLeft = 0; ui.removeCallbacks(meAutoShot)
                s.discard()
                meSession = null
                b.cameraView.setGhost(null, meParams, 0)
                updateMeBadge()
                then()
            }
            .show()
    }

    /**
     * Starting points that photographers use for in-camera multiple exposures. Each sets the blend,
     * frames and helpers, and explains how to shoot it.
     */
    private class MeStyle(val name: String, val how: String, val params: MeParams, val frames: Int, val auto: Int)
    private val meStyles = listOf(
        MeStyle("SILHOUETTE PORTRAIT",
            "1) Backlit profile against a bright sky or wall, exposed for the background so the person is dark. " +
            "2) Flowers, leaves or a city, filling the dark shape. Raise THRESHOLD if the fill leaks, lower it if the shape stays empty.",
            MeParams(BlendMode.MASK, threshold = 0.35f, softness = 0.12f, monoBase = false), 2, 0),
        MeStyle("COLOUR IN B&W",
            "1) Your subject, a shadow on pavement, or hands against a white sky. It turns black & white. " +
            "2) Something colourful: it appears only inside the dark shape.",
            MeParams(BlendMode.MASK, threshold = 0.30f, softness = 0.06f, monoBase = true), 2, 0),
        MeStyle("SKY IN THE SHAPE",
            "1) A dark shape on a bright background; INVERT puts the fill into the bright parts instead. " +
            "2) Clouds, foliage or texture.",
            MeParams(BlendMode.MASK, threshold = 0.62f, softness = 0.10f, invert = true), 2, 0),
        MeStyle("CLASSIC DOUBLE",
            "Canon-style double exposure: the brighter of the two frames wins at every point. Portrait first, texture second.",
            MeParams(BlendMode.BRIGHT), 2, 0),
        MeStyle("NEON / DREAMY",
            "Two portraits or a portrait and lights, layered softly. Move or scale the second face in review.",
            MeParams(BlendMode.SCREEN, opacity = 0.85f), 2, 0),
        MeStyle("MOTION BLOOM (ICM)",
            "Press once: 4 exposures, 1 s apart. Keep the first still, then twist or drag the phone between the next ones. " +
            "Sharp flowers float over painted motion.",
            MeParams(BlendMode.AVERAGE), 4, 2),
        MeStyle("FILM ADDITIVE",
            "Adds light like film. Lower EV about 1 stop per extra frame or the result will be bright.",
            MeParams(BlendMode.ADDITIVE), 2, 0)
    )

    private fun showMultiExposureSheet() {
        val dialog = BottomSheetDialog(this)
        val d = resources.displayMetrics.density
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((18 * d).toInt(), (18 * d).toInt(), (18 * d).toInt(), (24 * d).toInt())
        }
        fun text(t: String, size: Float, alpha: Int, bold: Boolean = false) = TextView(this).apply {
            text = t; textSize = size; setTextColor(Color.argb(alpha, 255, 255, 255))
            typeface = if (bold) AppFonts.medium(context) else AppFonts.regular(context)
            letterSpacing = if (bold) 0.1f else 0f
            setPadding((4 * d).toInt(), 0, (4 * d).toInt(), (10 * d).toInt())
        }
        list.addView(text("MULTIPLE EXPOSURE", 15f, 255, bold = true))
        list.addView(text("The camera holds each frame and shows the blend live, so you can line up the next one. " +
            "After the last frame you can move, scale and rotate it and fine-tune the blend before saving.", 12f, 170))
        val hint = text(meMode.hint, 12f, 200)
        val refresh = ArrayList<() -> Unit>()
        fun apply() {
            saveMePrefs()
            meSession?.configure(meParams.copy(fill = meSession?.params?.fill ?: FillTransform()), meTarget)
            hint.text = meMode.hint
            updateMeBadge()
            for (r in refresh) r()
        }
        fun row(label: String, value: () -> String, onClick: () -> Unit) {
            val r = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding((20 * d).toInt(), 0, (20 * d).toInt(), 0)
                background = getDrawable(R.drawable.leather_pill)
                elevation = 8 * d
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (56 * d).toInt())
                    .apply { bottomMargin = (10 * d).toInt() }
                isClickable = true; isFocusable = true
            }
            val l = TextView(this).apply {
                text = label; setTextColor(Color.argb(235, 242, 239, 233)); textSize = 12f
                typeface = AppFonts.regular(context); letterSpacing = 0.04f; includeFontPadding = false
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            val v = TextView(this).apply {
                text = value(); setTextColor(yellow); textSize = 12f
                typeface = AppFonts.medium(context); letterSpacing = -0.01f; includeFontPadding = false; fontFeatureSettings = "tnum"
            }
            r.addView(l); r.addView(v)
            refresh.add { v.text = value() }
            r.setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                onClick(); v.text = value()
            }
            list.addView(r)
        }
        fun switchRow(label: String, checked: () -> Boolean, onToggle: () -> Unit) {
            val r = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding((20 * d).toInt(), 0, (8 * d).toInt(), 0)
                background = getDrawable(R.drawable.leather_pill)
                elevation = 8 * d
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (56 * d).toInt())
                    .apply { bottomMargin = (10 * d).toInt() }
            }
            val l = TextView(this).apply {
                text = label; setTextColor(Color.argb(235, 242, 239, 233)); textSize = 12f
                typeface = AppFonts.regular(context); letterSpacing = 0.04f; includeFontPadding = false
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            val sw = MatteSwitch(this).apply {
                contentDescription = label
                setChecked(checked(), animate = false)
                this.onToggle = { onToggle(); post { setChecked(checked()) } }
            }
            refresh.add { sw.setChecked(checked()) }
            r.addView(l); r.addView(sw)
            list.addView(r)
            list.addView(View(this@MainActivity).apply {
                setBackgroundColor(Color.argb(18, 255, 255, 255))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1)
            })
        }
        switchRow("MULTIPLE EXPOSURE", { meOn }) {
            if (meOn && (meSession?.count ?: 0) > 0) {
                dialog.dismiss()
                confirmDiscardMe { meOn = false; apply() }
            } else {
                meOn = !meOn
                if (!meOn) {
                    meAutoLeft = 0; ui.removeCallbacks(meAutoShot)
                    meSession?.discard(); meSession = null; b.cameraView.setGhost(null, meParams, 0)
                }
                apply()
            }
        }
        var styleIdx = -1
        val styleHow = text("", 11.5f, 190)
        row("STYLE", { if (styleIdx < 0) "CHOOSE ›" else meStyles[styleIdx].name }) {
            styleIdx = (styleIdx + 1) % meStyles.size
            val st = meStyles[styleIdx]
            meOn = true
            meParams = st.params
            meTarget = maxOf(st.frames, (meSession?.count ?: 0) + 1).coerceAtMost(9)
            meAutoIdx = st.auto
            styleHow.text = st.how
            apply()
        }
        list.addView(styleHow)
        row("BLEND", { meMode.label }) {
            val order = listOf(BlendMode.MASK, BlendMode.BRIGHT, BlendMode.SCREEN, BlendMode.ADDITIVE, BlendMode.AVERAGE, BlendMode.DARK)
            meParams = meParams.copy(mode = order[(order.indexOf(meMode) + 1) % order.size])
            apply()
        }
        row("EXPOSURES", { "$meTarget" }) {
            val min = maxOf(2, (meSession?.count ?: 0) + 1)
            meTarget = if (meTarget >= 9) min else maxOf(min, meTarget + 1)
            apply()
        }
        switchRow("B&W BASE", { meParams.monoBase }) {
            meParams = meParams.copy(monoBase = !meParams.monoBase); apply()
        }
        row("AUTO EXPOSURES", { val v = meAutoSecs[meAutoIdx]; if (v <= 0f) "OFF" else "EVERY ${if (v < 1f) "½" else v.toInt().toString()} S" }) {
            meAutoIdx = (meAutoIdx + 1) % meAutoSecs.size; apply()
        }
        switchRow("REVIEW BEFORE SAVING", { meReviewOn }) {
            meReviewOn = !meReviewOn
            if ((meSession?.count ?: 0) == 0) { meSession?.discard(); meSession = null }
            apply()
        }
        list.addView(hint)
        list.addView(text(
            "Exposure, focus, white balance, lens and front/back camera can all change between frames. " +
            "Tip: lock exposure on the bright background (long-press) for clean silhouettes. " +
            "The look is applied once to the blend. RAW is not saved for multiple exposures" +
            (if (keepOriginal) "; each source frame is kept in Originals." else "."), 11f, 140))
        dialog.setContentView(ScrollView(this).apply { addView(list) })
        dialog.show()
    }

    companion object {
        private var heldMe: MultiExposure? = null
        private val ISO_STOPS = listOf(
            25, 32, 40, 50, 64, 80, 100, 125, 160, 200, 250, 320, 400, 500, 640, 800, 1000, 1250,
            1600, 2000, 2500, 3200, 4000, 5000, 6400, 8000, 10000, 12800, 16000, 25600
        )
        private val ISO_FULL = setOf(25, 50, 100, 200, 400, 800, 1600, 3200, 6400, 12800, 25600)
        private val SS_SECONDS = listOf(
            1 / 8000.0, 1 / 6400.0, 1 / 5000.0, 1 / 4000.0, 1 / 3200.0, 1 / 2500.0, 1 / 2000.0, 1 / 1600.0,
            1 / 1250.0, 1 / 1000.0, 1 / 800.0, 1 / 640.0, 1 / 500.0, 1 / 400.0, 1 / 320.0, 1 / 250.0,
            1 / 200.0, 1 / 160.0, 1 / 125.0, 1 / 100.0, 1 / 80.0, 1 / 60.0, 1 / 50.0, 1 / 40.0, 1 / 30.0,
            1 / 25.0, 1 / 20.0, 1 / 15.0, 1 / 13.0, 1 / 10.0, 1 / 8.0, 1 / 6.0, 1 / 5.0, 1 / 4.0,
            0.3, 0.4, 0.5, 0.6, 0.8, 1.0, 1.3, 1.6, 2.0, 2.5, 3.2, 4.0, 5.0, 6.0, 8.0, 10.0, 13.0, 15.0,
            20.0, 25.0, 30.0
        )
        private val SS_FULL = setOf(
            "1/8000", "1/4000", "1/2000", "1/1000", "1/500", "1/250", "1/125", "1/60", "1/30", "1/15",
            "1/8", "1/4", "1\"", "2\"", "4\"", "8\"", "15\"", "30\""
        )
    }
}
