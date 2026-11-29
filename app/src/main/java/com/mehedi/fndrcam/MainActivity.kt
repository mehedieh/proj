package com.mehedi.fndrcam

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaActionSound
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Size
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.OrientationEventListener
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.mehedi.fndrcam.databinding.ActivityMainBinding
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {

    private lateinit var b: ActivityMainBinding

    private var filterIndex = Looks.DEFAULT

    // (label, long side, short side). 4:3 is the sensor's native shape = most pixels.
    private val aspects = listOf(
        Triple("4:3", 4, 3), Triple("3:2", 3, 2), Triple("16:9", 16, 9), Triple("1:1", 1, 1)
    )
    private var aspectIdx = 0

    private val modes = listOf("P", "M")
    private var modeIdx = 0

    private var lensLabels = listOf<String>()
    private var lensIdx = 0
    private var resList = listOf<CameraGLView.Res>()
    private var resIdx = 0

    private var caps: CameraGLView.Caps? = null
    private var evSteps = 0
    private var isoList = listOf<Int>()
    private var isoPos = 0
    private var speedList = listOf<Long>()
    private var speedPos = 0

    private var zoom = 1f
    private var torchOn = false
    private var rawOn = false
    private val timers = listOf(0, 3, 10)
    private var timerIdx = 0
    private var gridOn = false

    private var busy = false
    private var counting = false
    private var countdown = 0

    private val ui = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var sound: MediaActionSound? = null
    private var orientationListener: OrientationEventListener? = null
    private lateinit var flingDetector: GestureDetector
    private var multiTouch = false

    private val hideZoom = Runnable { b.zoomLabel.animate().alpha(0f).setDuration(250).start() }
    private val tick = Runnable { tickCountdown() }

    private val requestPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) b.cameraView.onResumeView()
        else Toast.makeText(this, "Camera permission is required", Toast.LENGTH_LONG).show()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)

        sound = MediaActionSound().apply { load(MediaActionSound.SHUTTER_CLICK) }

        b.cameraView.onCaps = { c -> runOnUiThread { onCapsReady(c) } }
        b.cameraView.onLenses = { labels, def -> runOnUiThread { onLensesReady(labels, def) } }
        b.cameraView.onResolutions = { list, sel -> runOnUiThread { onResolutionsReady(list, sel) } }
        b.cameraView.onCameraError = { msg -> runOnUiThread { toast(msg) } }

        applyAspect()
        applyFilter()
        updateModeUi()
        updateChips()

        // ---- top row ----
        b.aspectBadge.setOnClickListener { aspectIdx = (aspectIdx + 1) % aspects.size; applyAspect() }
        b.resChip.setOnClickListener { showResolutionPicker() }
        b.rawChip.setOnClickListener { toggleRaw() }
        b.flashChip.setOnClickListener { toggleTorch() }
        b.timerChip.setOnClickListener { timerIdx = (timerIdx + 1) % timers.size; updateChips() }
        b.gridChip.setOnClickListener { gridOn = !gridOn; b.overlay.gridOn = gridOn; updateChips() }

        // ---- cells ----
        b.cellPreset.setOnClickListener { showFilterPicker() }
        b.cellLens.setOnClickListener {
            if (busy) { toast("Developing the last photo…"); return@setOnClickListener }
            if (lensLabels.size <= 1) { toast("Only one lens available"); return@setOnClickListener }
            lensIdx = (lensIdx + 1) % lensLabels.size
            b.lensValue.text = lensLabels[lensIdx]
            zoom = 1f
            b.overlay.hideFocus()
            b.cameraView.setLens(lensIdx)
        }
        b.cellMode.setOnClickListener {
            modeIdx = (modeIdx + 1) % modes.size
            if (modes[modeIdx] == "M" && caps?.manualSupported != true) {
                modeIdx = 0
                toast("Manual exposure isn't supported on this lens")
            }
            b.cameraView.setManual(modes[modeIdx] == "M")
            updateModeUi()
        }
        b.cellIso.setOnClickListener {
            if (modes[modeIdx] != "M" || isoList.isEmpty()) { manualHint(); return@setOnClickListener }
            isoPos = (isoPos + 1) % isoList.size
            b.cameraView.setIso(isoList[isoPos])
            updateModeUi()
        }
        b.cellSpeed.setOnClickListener {
            if (modes[modeIdx] != "M" || speedList.isEmpty()) { manualHint(); return@setOnClickListener }
            speedPos = (speedPos + 1) % speedList.size
            b.cameraView.setExposure(speedList[speedPos])
            updateModeUi()
        }
        b.evMinus.setOnClickListener { nudgeEv(-1) }
        b.evPlus.setOnClickListener { nudgeEv(+1) }

        b.galleryThumb.setOnClickListener { startActivity(Intent(this, GalleryActivity::class.java)) }
        b.shutterButton.setOnClickListener { onShutter() }

        // ---- viewfinder gestures: tap = focus/meter, long-press = back to auto, pinch = zoom ----
        val tapDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true
            override fun onSingleTapUp(e: MotionEvent): Boolean { tapToFocus(e.x, e.y); return true }
            override fun onLongPress(e: MotionEvent) {
                b.cameraView.resetFocus()
                b.overlay.hideFocus()
                toast("Focus: auto")
            }
        })
        val scaleDetector = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                setZoom(zoom * detector.scaleFactor)
                return true
            }
        })
        b.cameraView.setOnTouchListener { v, ev ->
            scaleDetector.onTouchEvent(ev)
            if (!scaleDetector.isInProgress && ev.pointerCount == 1) tapDetector.onTouchEvent(ev)
            if (ev.actionMasked == MotionEvent.ACTION_UP) v.performClick()
            true
        }

        // ---- swipe left anywhere: About ----
        flingDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vX: Float, vY: Float): Boolean {
                if (e1 == null || multiTouch) return false
                val dx = e2.x - e1.x
                val dy = e2.y - e1.y
                if (dx < -140 && abs(dx) > abs(dy) * 1.5f && abs(vX) > 250) { openAbout(); return true }
                return false
            }
        })
        b.brand.setOnClickListener { openAbout() }

        // ---- device orientation: upright photos when shooting landscape + level ----
        orientationListener = object : OrientationEventListener(this) {
            override fun onOrientationChanged(o: Int) {
                if (o == ORIENTATION_UNKNOWN) return
                val rounded = ((o + 45) / 90 * 90) % 360
                b.cameraView.setDeviceOrientation(rounded)
                val tilt = (((o + 45) % 90) - 45).toFloat()
                b.overlay.setLevel(tilt)
            }
        }
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) multiTouch = false
        if (ev.pointerCount > 1) multiTouch = true
        if (::flingDetector.isInitialized) flingDetector.onTouchEvent(ev)
        return super.dispatchTouchEvent(ev)
    }

    override fun onResume() {
        super.onResume()
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            b.cameraView.onResumeView()
        } else {
            requestPermission.launch(Manifest.permission.CAMERA)
        }
        orientationListener?.let { if (it.canDetectOrientation()) it.enable() }
        loadLatestThumb()
    }

    override fun onPause() {
        cancelCountdown()
        orientationListener?.disable()
        b.cameraView.onPauseView()
        super.onPause()
    }

    override fun onDestroy() {
        sound?.release()
        io.shutdown()
        super.onDestroy()
    }

    // ---------- camera callbacks ----------
    private fun onLensesReady(labels: List<String>, default: Int) {
        lensLabels = labels
        lensIdx = default.coerceIn(0, max(0, labels.size - 1))
        b.lensValue.text = labels.getOrElse(lensIdx) { "MAIN" }
    }

    private fun onResolutionsReady(list: List<CameraGLView.Res>, sel: Int) {
        resList = list
        resIdx = sel
        updateChips()
    }

    private fun onCapsReady(c: CameraGLView.Caps) {
        caps = c
        rawOn = c.rawOn
        zoom = zoom.coerceIn(c.zoomMin, max(c.zoomMin, c.zoomMax))
        if (!c.flashAvailable) torchOn = false
        isoList = c.isoRange?.let { r ->
            listOf(50, 100, 200, 400, 800, 1600, 3200, 6400).filter { it in r.lower..r.upper }
        } ?: emptyList()
        if (isoList.isEmpty() && c.isoRange != null) isoList = listOf(c.isoRange.lower, c.isoRange.upper)
        isoPos = isoPos.coerceIn(0, max(0, isoList.size - 1))
        speedList = c.exposureRange?.let { r ->
            listOf(4000, 2000, 1000, 500, 250, 125, 60, 30, 15, 8, 4, 2)
                .map { 1_000_000_000L / it }
                .filter { it in r.lower..r.upper }
        } ?: emptyList()
        speedPos = speedPos.coerceIn(0, max(0, speedList.size - 1))
        if (modes[modeIdx] == "M" && !c.manualSupported) {
            modeIdx = 0
            b.cameraView.setManual(false)
        }
        evSteps = evSteps.coerceIn(c.evMin, c.evMax)
        updateEvLabel()
        updateModeUi()
        updateChips()
    }

    // ---------- shutter ----------
    private fun onShutter() {
        if (counting) { cancelCountdown(); toast("Timer cancelled"); return }
        if (busy) { toast("Developing the last photo…"); return }
        val secs = timers[timerIdx]
        if (secs > 0) {
            counting = true
            countdown = secs
            b.countdownText.visibility = View.VISIBLE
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
            capture()
            return
        }
        b.countdownText.text = countdown.toString()
        countdown--
        ui.postDelayed(tick, 1000)
    }

    private fun cancelCountdown() {
        ui.removeCallbacks(tick)
        counting = false
        b.countdownText.visibility = View.GONE
    }

    private fun capture() {
        if (busy) return
        busy = true
        setBusyUi(true)
        sound?.play(MediaActionSound.SHUTTER_CLICK)
        b.shutterButton.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        b.shutterBlink.alpha = 0.9f
        b.shutterBlink.animate().alpha(0f).setDuration(220).start()

        val (_, long, short) = aspects[aspectIdx]
        val spec = CameraGLView.CaptureSpec(
            lookName = Looks.names[filterIndex],
            lutAsset = Looks.assets[filterIndex],
            aspectLong = long,
            aspectShort = short,
            lensLabel = lensLabels.getOrElse(lensIdx) { "MAIN" }
        )
        b.cameraView.takePicture(spec) { uri, err ->
            runOnUiThread {
                busy = false
                setBusyUi(false)
                if (uri != null) showThumb(uri) else toast(err ?: "Capture failed")
            }
        }
    }

    private fun setBusyUi(on: Boolean) {
        b.savingLabel.visibility = if (on) View.VISIBLE else View.GONE
        b.shutterButton.alpha = if (on) 0.5f else 1f
    }

    // ---------- pro controls ----------
    private fun tapToFocus(x: Float, y: Float) {
        val r = b.overlay.frameRect()
        if (r.isEmpty || !r.contains(x, y)) return
        b.cameraView.focusAt((x - r.left) / r.width(), (y - r.top) / r.height())
        b.overlay.showFocus(x, y)
    }

    private fun setZoom(z: Float) {
        val c = caps ?: return
        val hi = max(c.zoomMin, c.zoomMax)
        if (hi <= c.zoomMin + 0.01f) {
            if (resList.getOrNull(resIdx)?.maxRes == true) toast("Zoom is off at full resolution")
            return
        }
        zoom = z.coerceIn(c.zoomMin, hi)
        b.cameraView.setZoom(zoom)
        b.zoomLabel.text = String.format(Locale.US, "%.1f×", zoom)
        b.zoomLabel.animate().cancel()
        b.zoomLabel.alpha = 1f
        ui.removeCallbacks(hideZoom)
        ui.postDelayed(hideZoom, 1200)
    }

    private fun toggleTorch() {
        if (caps?.flashAvailable != true) { toast("No flash on this lens"); return }
        torchOn = !torchOn
        b.cameraView.setTorch(torchOn)
        updateChips()
    }

    private fun toggleRaw() {
        if (busy) { toast("Developing the last photo…"); return }
        val c = caps
        if (c == null || !c.rawAvailable) {
            toast(if (resList.getOrNull(resIdx)?.maxRes == true) "RAW isn't available at full resolution"
                  else "RAW isn't available on this lens")
            return
        }
        rawOn = !rawOn
        b.cameraView.setRaw(rawOn)
        updateChips()
    }

    private fun showResolutionPicker() {
        if (busy) { toast("Developing the last photo…"); return }
        if (resList.isEmpty()) { toast("Camera not ready"); return }
        val labels = resList.map { r ->
            val px = "${r.size.width}×${r.size.height}"
            if (r.maxRes) "${r.label}  ·  $px  ·  FULL SENSOR" else "${r.label}  ·  $px"
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("RESOLUTION")
            .setSingleChoiceItems(labels, resIdx) { dlg, which ->
                dlg.dismiss()
                if (which != resIdx) {
                    resIdx = which
                    if (resList[which].maxRes) toast("Full sensor: most detail, slower, best in good light")
                    zoom = 1f
                    b.cameraView.setResolution(which)
                    updateChips()
                }
            }
            .show()
    }

    private fun updateChips() {
        b.resChip.text = resList.getOrNull(resIdx)?.label ?: "—"
        setChip(b.rawChip, if (rawOn) "RAW+JPG" else "RAW OFF", rawOn)
        val flashOk = caps?.flashAvailable == true
        setChip(b.flashChip, if (!flashOk) "FLASH —" else if (torchOn) "FLASH ON" else "FLASH OFF", torchOn)
        val t = timers[timerIdx]
        setChip(b.timerChip, if (t == 0) "TIMER OFF" else "TIMER ${t}S", t > 0)
        setChip(b.gridChip, "GRID", gridOn)
    }

    private fun setChip(v: TextView, text: String, active: Boolean) {
        v.text = text
        v.setTextColor(if (active) 0xFFC6F432.toInt() else 0xFFFFFFFF.toInt())
    }

    // ---------- exposure / look / aspect ----------
    private fun manualHint() = toast("Switch MODE to M to set this")

    private fun applyAspect() {
        val (label, long, short) = aspects[aspectIdx]
        b.aspectBadge.text = label
        b.cameraView.setAspect(short, long)
        b.overlay.setAspect(short, long)
        b.overlay.hideFocus()
    }

    private fun showFilterPicker() {
        AlertDialog.Builder(this)
            .setTitle("PRESET")
            .setSingleChoiceItems(Looks.names.toTypedArray(), filterIndex) { dlg, which ->
                filterIndex = which
                applyFilter()
                dlg.dismiss()
            }
            .show()
    }

    private fun applyFilter() {
        b.presetValue.text = Looks.short[filterIndex]
        b.cameraView.setFilterIndex(filterIndex)
    }

    private fun nudgeEv(dir: Int) {
        val c = caps ?: return
        if (modes[modeIdx] == "M") { manualHint(); return }
        evSteps = (evSteps + dir).coerceIn(c.evMin, c.evMax)
        b.cameraView.setEvSteps(evSteps)
        updateEvLabel()
    }

    private fun updateEvLabel() {
        val step = caps?.evStep ?: 0.5
        val ev = evSteps * step
        b.evValue.text = if (evSteps == 0) "EV 0"
        else "EV " + (if (ev > 0) "+" else "") + String.format(Locale.US, "%.1f", ev)
    }

    private fun updateModeUi() {
        b.modeValue.text = modes[modeIdx]
        val manual = modes[modeIdx] == "M"
        if (manual && isoList.isNotEmpty()) {
            b.isoValue.text = isoList[isoPos].toString()
            b.speedValue.text = speedLabel(speedList.getOrElse(speedPos) { 0L })
        } else {
            b.isoValue.text = "AUTO"
            b.speedValue.text = "AUTO"
        }
    }

    private fun speedLabel(ns: Long): String {
        if (ns <= 0) return "AUTO"
        val sec = ns / 1_000_000_000.0
        return if (sec >= 0.5) String.format(Locale.US, "%.1fs", sec) else "1/${(1 / sec).roundToInt()}"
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
            if (bmp != null) runOnUiThread { b.galleryThumb.setImageBitmap(bmp) }
        }
    }

    private fun openAbout() {
        startActivity(Intent(this, AboutActivity::class.java))
        @Suppress("DEPRECATION")
        overridePendingTransition(R.anim.slide_in_right, R.anim.slide_out_left)
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}
