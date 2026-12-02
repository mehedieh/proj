package com.mehedi.fndrcam

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.ImageDecoder
import android.graphics.Rect
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.mehedi.fndrcam.databinding.ActivityCropBinding
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Crop with a screen-sized preview, then cut the selected region straight out of the original
 * file at full resolution (no quality loss, no need to load a 50MP photo into memory).
 * The app saves photos already upright (EXIF orientation normal), so preview and file agree.
 */
class CropActivity : AppCompatActivity() {

    private lateinit var b: ActivityCropBinding
    private val io = Executors.newSingleThreadExecutor()
    private var fullW = 0
    private var fullH = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityCropBinding.inflate(layoutInflater)
        setContentView(b.root)
        SystemBars.fit(this, b.root)

        val u = intent.getStringExtra("uri")?.let { Uri.parse(it) }
        if (u == null) { finish(); return }

        b.aspectFree.setOnClickListener { b.cropView.setAspect(0f) }
        b.aspect11.setOnClickListener { b.cropView.setAspect(1f) }
        b.aspect45.setOnClickListener { b.cropView.setAspect(4f / 5f) }
        b.aspect169.setOnClickListener { b.cropView.setAspect(16f / 9f) }
        b.cancelButton.setOnClickListener { finish() }
        b.saveButton.setOnClickListener { save(u) }
        b.saveButton.isEnabled = false

        io.execute {
            val preview = try {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, u)) { decoder, info, _ ->
                    fullW = info.size.width
                    fullH = info.size.height
                    val s = max(fullW, fullH) / 2048f
                    if (s > 1f) decoder.setTargetSize((fullW / s).roundToInt(), (fullH / s).roundToInt())
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
            } catch (e: Exception) {
                null
            }
            runOnUiThread {
                if (preview == null) {
                    Toast.makeText(this, "Could not open image", Toast.LENGTH_SHORT).show()
                    finish()
                } else {
                    b.cropView.setBitmap(preview)
                    b.saveButton.isEnabled = true
                }
            }
        }
    }

    override fun onDestroy() {
        io.shutdown()
        super.onDestroy()
    }

    private fun save(u: Uri) {
        val n = b.cropView.getCropNormalized() ?: return
        if (fullW <= 0 || fullH <= 0) return
        b.saveButton.isEnabled = false
        b.saveButton.text = "SAVING…"
        io.execute {
            val saved: Uri? = try {
                val l = (n.left * fullW).roundToInt().coerceIn(0, fullW - 1)
                val t = (n.top * fullH).roundToInt().coerceIn(0, fullH - 1)
                val r = (n.right * fullW).roundToInt().coerceIn(l + 1, fullW)
                val btm = (n.bottom * fullH).roundToInt().coerceIn(t + 1, fullH)
                contentResolver.openInputStream(u)?.use { ins ->
                    @Suppress("DEPRECATION")
                    val dec = BitmapRegionDecoder.newInstance(ins, false)
                        ?: throw IllegalStateException("Could not read image")
                    try {
                        val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
                        val region = dec.decodeRegion(Rect(l, t, r, btm), opts)
                        val out = PhotoProcessor.saveCropped(this, region, u)
                        region.recycle()
                        out
                    } finally {
                        dec.recycle()
                    }
                }
            } catch (e: Throwable) {
                null
            }
            runOnUiThread {
                Toast.makeText(this, if (saved != null) "Cropped copy saved" else "Crop failed", Toast.LENGTH_SHORT).show()
                finish()
            }
        }
    }
}
