package com.mehedi.fndrcam

import android.app.RecoverableSecurityException
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.exifinterface.media.ExifInterface
import com.mehedi.fndrcam.databinding.ActivityViewerBinding
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.roundToInt

class ViewerActivity : AppCompatActivity() {

    private lateinit var b: ActivityViewerBinding
    private var uri: Uri? = null
    private var binId: String? = null
    private val io = Executors.newSingleThreadExecutor()

    private val deleteConsent = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { r ->
        if (r.resultCode == RESULT_OK) {
            // Android 10 needs the delete repeated after consent; 11+ already deleted it
            if (Build.VERSION.SDK_INT == 29) uri?.let { try { contentResolver.delete(it, null, null) } catch (_: Exception) {} }
            movedToBin()
        } else {
            // the user said no: the photo stays, so drop the bin copy
            binId?.let { id -> io.execute { RecycleBin.discard(this, id) } }
            binId = null
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityViewerBinding.inflate(layoutInflater)
        setContentView(b.root)

        val u = intent.getStringExtra("uri")?.let { Uri.parse(it) }
        if (u == null) { finish(); return }
        uri = u

        b.backButton.setOnClickListener { finish() }
        b.editButton.setOnClickListener {
            startActivity(Intent(this, com.mehedi.fndrcam.editor.EditorActivity::class.java).putExtra("uri", u.toString()))
        }
        b.cropButton.setOnClickListener {
            startActivity(Intent(this, CropActivity::class.java).putExtra("uri", u.toString()))
        }
        b.shareButton.setOnClickListener { share(u) }
        b.deleteButton.setOnClickListener { confirmDelete(u) }

        io.execute {
            val bmp = decodeForScreen(u)
            val info = readInfo(u)
            runOnUiThread {
                if (bmp != null) b.image.setImageBitmap(bmp)
                else Toast.makeText(this, "Could not open photo", Toast.LENGTH_SHORT).show()
                b.infoTop.text = info.first
                b.infoTopRight.text = info.second
                b.infoBottom.text = info.third
            }
        }
    }

    override fun onDestroy() {
        io.shutdownNow()
        super.onDestroy()
    }

    /** Screen-sized decode: a 50MP photo never needs to be fully decoded just to look at it. */
    private fun decodeForScreen(u: Uri): Bitmap? = try {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, u)) { decoder, info, _ ->
            val w = info.size.width
            val h = info.size.height
            val s = max(w, h) / 2560f
            if (s > 1f) decoder.setTargetSize((w / s).roundToInt(), (h / s).roundToInt())
        }
    } catch (e: Exception) {
        null
    }

    /** (date, look, exposure strip) from the photo's EXIF. */
    private fun readInfo(u: Uri): Triple<String, String, String> {
        return try {
            contentResolver.openInputStream(u)?.use { ins ->
                val ex = ExifInterface(ins)
                val date = ex.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)?.let { raw ->
                    try {
                        val d = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).parse(raw)
                        if (d != null) SimpleDateFormat("yyyy.MM.dd  HH:mm", Locale.US).format(d) else raw
                    } catch (_: Exception) { raw }
                } ?: ""
                val look = ex.getAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION)?.uppercase(Locale.US) ?: ""

                val parts = ArrayList<String>()
                val w = ex.getAttributeInt(ExifInterface.TAG_IMAGE_WIDTH, 0)
                val h = ex.getAttributeInt(ExifInterface.TAG_IMAGE_LENGTH, 0)
                if (w > 0 && h > 0) parts.add(shape(w, h))
                val f35 = ex.getAttributeInt(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, 0)
                if (f35 > 0) parts.add("${f35}MM")
                val iso = ex.getAttributeInt(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, 0)
                if (iso > 0) parts.add("ISO $iso")
                val t = ex.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, 0.0)
                if (t > 0) parts.add("S " + if (t >= 0.5) String.format(Locale.US, "%.1fs", t) else "1/${(1 / t).roundToInt()}")
                val fn = ex.getAttributeDouble(ExifInterface.TAG_F_NUMBER, 0.0)
                if (fn > 0) parts.add(String.format(Locale.US, "F%.1f", fn))
                if (ex.getAttribute(ExifInterface.TAG_EXPOSURE_BIAS_VALUE) != null) {
                    val ev = ex.getAttributeDouble(ExifInterface.TAG_EXPOSURE_BIAS_VALUE, 0.0)
                    parts.add(if (ev == 0.0) "EV 0" else String.format(Locale.US, "EV %+.1f", ev))
                }
                if (w > 0 && h > 0) parts.add(String.format(Locale.US, "%.1fMP", w.toLong() * h / 1_000_000.0))
                Triple(date, look, parts.joinToString("   "))
            } ?: Triple("", "", "")
        } catch (e: Exception) {
            Triple("", "", "")
        }
    }

    private fun shape(w: Int, h: Int): String {
        val r = max(w, h).toDouble() / minOf(w, h)
        return when {
            kotlin.math.abs(r - 1.0) < 0.03 -> "1:1"
            kotlin.math.abs(r - 4.0 / 3) < 0.03 -> if (w > h) "4:3" else "3:4"
            kotlin.math.abs(r - 1.5) < 0.03 -> if (w > h) "3:2" else "2:3"
            kotlin.math.abs(r - 16.0 / 9) < 0.03 -> if (w > h) "16:9" else "9:16"
            else -> "${w}×${h}"
        }
    }

    private fun share(u: Uri) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "image/jpeg"
            putExtra(Intent.EXTRA_STREAM, u)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(send, "Share photo"))
    }

    private fun confirmDelete(u: Uri) {
        AlertDialog.Builder(this)
            .setTitle("Move to bin?")
            .setMessage("You can restore it from the bin for 6 hours. After that it's deleted for good.")
            .setPositiveButton("Move to bin") { _, _ -> delete(u) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /** Copies the photo into the app's bin first, then removes it from the gallery. */
    private fun delete(u: Uri) {
        b.deleteButton.isEnabled = false
        io.execute {
            val id = RecycleBin.stash(this, u)
            runOnUiThread {
                b.deleteButton.isEnabled = true
                if (id == null) {
                    AlertDialog.Builder(this)
                        .setTitle("Couldn't copy to the bin")
                        .setMessage("Delete it permanently instead?")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Delete") { _, _ -> removeFromGallery(u) }
                        .show()
                } else {
                    binId = id
                    removeFromGallery(u)
                }
            }
        }
    }

    private fun movedToBin() {
        val inBin = binId != null
        binId = null
        Toast.makeText(this, if (inBin) "Moved to bin · deleted for good in 6 h" else "Deleted", Toast.LENGTH_SHORT).show()
        finish()
    }

    private fun removeFromGallery(u: Uri) {
        try {
            contentResolver.delete(u, null, null)
            movedToBin()
        } catch (e: SecurityException) {
            // a photo this install didn't create needs the user's OK
            try {
                val sender = when {
                    Build.VERSION.SDK_INT >= 30 ->
                        MediaStore.createDeleteRequest(contentResolver, listOf(u)).intentSender
                    e is RecoverableSecurityException -> e.userAction.actionIntent.intentSender
                    else -> null
                }
                if (sender != null) deleteConsent.launch(IntentSenderRequest.Builder(sender).build())
                else failDelete()
            } catch (_: Exception) {
                failDelete()
            }
        }
    }

    private fun failDelete() {
        binId?.let { id -> io.execute { RecycleBin.discard(this, id) } }
        binId = null
        Toast.makeText(this, "Can't delete this photo", Toast.LENGTH_SHORT).show()
    }
}
