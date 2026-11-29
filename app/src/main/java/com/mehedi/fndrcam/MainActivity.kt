package com.mehedi.fndrcam

import android.Manifest
import android.content.ContentValues
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.mehedi.fndrcam.databinding.ActivityMainBinding
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding

    // Filter 0 = ORIGINAL, 1 = GR STREET. Add more LUT assets + names to extend.
    private val filterNames = listOf("ORIGINAL", "GR STREET")
    private var filterIndex = 1 // start on GR so the look is visible immediately

    private val requestPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            binding.cameraView.onResumeView()
        } else {
            Toast.makeText(this, "Camera permission is required", Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        updateFilterLabel()
        binding.cameraView.setFilterIndex(filterIndex)

        binding.filterButton.setOnClickListener {
            filterIndex = (filterIndex + 1) % filterNames.size
            binding.cameraView.setFilterIndex(filterIndex)
            updateFilterLabel()
        }

        binding.shutterButton.setOnClickListener {
            binding.shutterButton.isEnabled = false
            binding.cameraView.capture { bmp ->
                runOnUiThread {
                    binding.shutterButton.isEnabled = true
                    if (bmp != null) savePhoto(bmp)
                    else Toast.makeText(this, "Capture failed", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun updateFilterLabel() {
        binding.filterButton.text = filterNames[filterIndex]
    }

    override fun onResume() {
        super.onResume()
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            binding.cameraView.onResumeView()
        } else {
            requestPermission.launch(Manifest.permission.CAMERA)
        }
    }

    override fun onPause() {
        binding.cameraView.onPauseView()
        super.onPause()
    }

    private fun savePhoto(bmp: Bitmap) {
        val name = "FNDR_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(System.currentTimeMillis())
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "$name.jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/FndrCam")
            }
        }
        val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        if (uri == null) {
            Toast.makeText(this, "Could not save", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val out: OutputStream? = contentResolver.openOutputStream(uri)
            out?.use { bmp.compress(Bitmap.CompressFormat.JPEG, 95, it) }
            Toast.makeText(this, "Saved to Pictures/FndrCam", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Save error: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }
}
