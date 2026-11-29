package com.mehedi.fndrcam

import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.mehedi.fndrcam.databinding.ActivityCropBinding
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Locale

class CropActivity : AppCompatActivity() {

    private lateinit var b: ActivityCropBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityCropBinding.inflate(layoutInflater)
        setContentView(b.root)

        val uriStr = intent.getStringExtra("uri")
        if (uriStr == null) { finish(); return }
        val src = loadBitmap(Uri.parse(uriStr))
        if (src == null) { Toast.makeText(this, "Could not open image", Toast.LENGTH_SHORT).show(); finish(); return }
        b.cropView.setBitmap(src)

        b.aspectFree.setOnClickListener { b.cropView.setAspect(0f) }
        b.aspect11.setOnClickListener { b.cropView.setAspect(1f) }
        b.aspect45.setOnClickListener { b.cropView.setAspect(4f / 5f) }
        b.aspect169.setOnClickListener { b.cropView.setAspect(16f / 9f) }

        b.cancelButton.setOnClickListener { finish() }
        b.saveButton.setOnClickListener {
            val cropped = b.cropView.getCroppedBitmap()
            if (cropped == null) { Toast.makeText(this, "Nothing to crop", Toast.LENGTH_SHORT).show() }
            else { save(cropped); finish() }
        }
    }

    private fun loadBitmap(uri: Uri): Bitmap? = try {
        contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
            })
        }
    } catch (e: Exception) { null }

    private fun save(bmp: Bitmap) {
        val name = "CKMRA_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(System.currentTimeMillis()) + "_crop"
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "$name.jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/CKMRA")
        }
        val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: run {
            Toast.makeText(this, "Could not save", Toast.LENGTH_SHORT).show(); return
        }
        try {
            val out: OutputStream? = contentResolver.openOutputStream(uri)
            out?.use { bmp.compress(Bitmap.CompressFormat.JPEG, 95, it) }
            Toast.makeText(this, "Cropped copy saved", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Save error: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }
}
