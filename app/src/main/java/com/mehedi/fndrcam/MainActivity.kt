package com.mehedi.fndrcam

import android.Manifest
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.GestureDetector
import android.view.MotionEvent
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.mehedi.fndrcam.databinding.ActivityMainBinding
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {

    private lateinit var b: ActivityMainBinding

    // filters: index 0 = ORIGINAL; 1..n map to lutAssets in CameraGLView, in the same order
    private val filterNames = listOf("NONE", "GR STREET", "MONO NOIR", "MONO CLASSIC")
    private val filterShort = listOf("NONE", "GR", "NOIR", "CLASSIC")
    private var filterIndex = 1

    // aspect options
    private val aspects = listOf(Triple("3:2", 3, 2), Triple("16:9", 9, 16), Triple("1:1", 1, 1))
    private var aspectIdx = 0

    // mode
    private val modes = listOf("P", "M")
    private var modeIdx = 0

    // controls
    private var caps: CameraGLView.Caps? = null
    private var evSteps = 0
    private var isoList = listOf<Int>()
    private var isoPos = 0
    private var speedList = listOf<Long>() // exposure times in ns
    private var speedPos = 0

    private lateinit var gestureDetector: GestureDetector

    private val requestPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) b.cameraView.onResumeView()
        else Toast.makeText(this, "Camera permission required", Toast.LENGTH_LONG).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)

        b.cameraView.onCaps = { c -> runOnUiThread { onCapsReady(c) } }

        applyAspect(); applyFilter(); updateModeUi()
        b.cameraView.setFilterIndex(filterIndex)

        b.aspectBadge.setOnClickListener {
            aspectIdx = (aspectIdx + 1) % aspects.size; applyAspect()
        }
        b.cellPreset.setOnClickListener { showFilterPicker() }
        b.cellMode.setOnClickListener {
            modeIdx = (modeIdx + 1) % modes.size
            val manual = modes[modeIdx] == "M"
            if (manual && caps?.manualSupported != true) {
                modeIdx = 0
                Toast.makeText(this, "Manual not supported on this camera", Toast.LENGTH_SHORT).show()
            }
            b.cameraView.setManual(modes[modeIdx] == "M")
            updateModeUi()
        }
        b.cellIso.setOnClickListener {
            if (modes[modeIdx] != "M" || isoList.isEmpty()) { manualHint(); return@setOnClickListener }
            isoPos = (isoPos + 1) % isoList.size
            b.cameraView.setIso(isoList[isoPos]); updateModeUi()
        }
        b.cellSpeed.setOnClickListener {
            if (modes[modeIdx] != "M" || speedList.isEmpty()) { manualHint(); return@setOnClickListener }
            speedPos = (speedPos + 1) % speedList.size
            b.cameraView.setExposure(speedList[speedPos]); updateModeUi()
        }
        b.evMinus.setOnClickListener { nudgeEv(-1) }
        b.evPlus.setOnClickListener { nudgeEv(+1) }

        b.galleryThumb.setOnClickListener { startActivity(Intent(this, GalleryActivity::class.java)) }

        // swipe left anywhere on the viewfinder opens About, like turning the camera over
        gestureDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vX: Float, vY: Float): Boolean {
                if (e1 == null) return false
                val dx = e2.x - e1.x
                val dy = e2.y - e1.y
                if (dx < -140 && abs(dx) > abs(dy) * 1.5f && abs(vX) > 250) {
                    openAbout(); return true
                }
                return false
            }
        })
        b.brand.setOnClickListener { openAbout() }

        b.shutterButton.setOnClickListener {
            b.shutterButton.isEnabled = false
            b.cameraView.capture { bmp ->
                runOnUiThread {
                    b.shutterButton.isEnabled = true
                    if (bmp != null) savePhoto(bmp)
                    else Toast.makeText(this, "Capture failed", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun onCapsReady(c: CameraGLView.Caps) {
        caps = c
        isoList = c.isoRange?.let { r ->
            listOf(50, 100, 200, 400, 800, 1600, 3200, 6400).filter { it in r.lower..r.upper }
        } ?: emptyList()
        if (isoList.isEmpty() && c.isoRange != null) isoList = listOf(c.isoRange.lower, c.isoRange.upper)
        speedList = c.exposureRange?.let { r ->
            // common shutter speeds as ns: 1/4000 .. 1/4 s
            listOf(4000, 2000, 1000, 500, 250, 125, 60, 30, 15, 8, 4)
                .map { 1_000_000_000L / it }
                .filter { it in r.lower..r.upper }
        } ?: emptyList()
        updateModeUi()
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (::gestureDetector.isInitialized) gestureDetector.onTouchEvent(ev)
        return super.dispatchTouchEvent(ev)
    }

    private fun openAbout() {
        startActivity(Intent(this, AboutActivity::class.java))
        overridePendingTransition(R.anim.slide_in_right, R.anim.slide_out_left)
    }

    private fun manualHint() =
        Toast.makeText(this, "Switch MODE to M to set this", Toast.LENGTH_SHORT).show()

    private fun applyAspect() {
        val (label, w, h) = aspects[aspectIdx]
        b.aspectBadge.text = label
        b.cameraView.setAspect(w, h)
    }

    private fun showFilterPicker() {
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("PRESET")
            .setSingleChoiceItems(filterNames.toTypedArray(), filterIndex) { dlg, which ->
                filterIndex = which
                applyFilter()
                dlg.dismiss()
            }
            .show()
    }

    private fun applyFilter() {
        b.presetValue.text = filterShort[filterIndex]
        b.cameraView.setFilterIndex(filterIndex)
    }

    private fun nudgeEv(dir: Int) {
        val c = caps ?: return
        if (modes[modeIdx] == "M") { manualHint(); return }
        evSteps = (evSteps + dir).coerceIn(c.evMin, c.evMax)
        b.cameraView.setEvSteps(evSteps)
        val ev = evSteps * c.evStep
        b.evValue.text = "EV " + (if (ev >= 0) "+" else "") + String.format(Locale.US, "%.1f", ev)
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
        val denom = (1_000_000_000.0 / ns).roundToInt()
        return if (denom >= 1) "1/$denom" else "${ns / 1_000_000_000.0}s"
    }

    override fun onResume() {
        super.onResume()
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
            b.cameraView.onResumeView()
        else requestPermission.launch(Manifest.permission.CAMERA)
        loadThumb()
    }

    override fun onPause() { b.cameraView.onPauseView(); super.onPause() }

    private fun loadThumb() {
        val uri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val proj = arrayOf(MediaStore.Images.Media._ID)
        val sel = "${MediaStore.Images.Media.RELATIVE_PATH} LIKE ?"
        val args = arrayOf("%Pictures/FndrCam%")
        try {
            contentResolver.query(uri, proj, if (Build.VERSION.SDK_INT >= 29) sel else null,
                if (Build.VERSION.SDK_INT >= 29) args else null,
                "${MediaStore.Images.Media.DATE_ADDED} DESC")?.use { cur ->
                if (cur.moveToFirst()) {
                    val id = cur.getLong(0)
                    val content = android.content.ContentUris.withAppendedId(uri, id)
                    b.galleryThumb.setImageURI(content)
                }
            }
        } catch (_: Exception) {}
    }

    private fun savePhoto(bmp: Bitmap) {
        val name = "FNDR_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(System.currentTimeMillis())
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "$name.jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/FndrCam")
        }
        val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: run {
            Toast.makeText(this, "Could not save", Toast.LENGTH_SHORT).show(); return
        }
        try {
            val out: OutputStream? = contentResolver.openOutputStream(uri)
            out?.use { bmp.compress(Bitmap.CompressFormat.JPEG, 95, it) }
            Toast.makeText(this, "Saved", Toast.LENGTH_SHORT).show()
            b.galleryThumb.setImageURI(uri)
        } catch (e: Exception) {
            Toast.makeText(this, "Save error: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }
}
