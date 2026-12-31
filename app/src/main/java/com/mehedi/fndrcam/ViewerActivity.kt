package com.mehedi.fndrcam

import android.app.RecoverableSecurityException
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.View
import android.widget.MediaController
import android.widget.Toast
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.exifinterface.media.ExifInterface
import com.mehedi.fndrcam.databinding.ActivityViewerBinding
import com.mehedi.fndrcam.editor.ui.Sheets
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.roundToInt

class ViewerActivity : AppCompatActivity() {

    private lateinit var b: ActivityViewerBinding
    private var uri: Uri? = null
    /** The roll (same order as the gallery) for swiping. */
    private var roll: List<GalleryRoll.Entry> = emptyList()
    private var index = -1
    private var loadGen = 0
    private var binId: String? = null
    private var isVideo = false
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
        SystemBars.fit(this, b.root)

        val u = intent.getStringExtra("uri")?.let { Uri.parse(it) }
        if (u == null) { finish(); return }
        uri = u
        isVideo = intent.getBooleanExtra("isVideo", false) ||
            (contentResolver.getType(u)?.startsWith("video/") == true)

        b.backButton.setOnClickListener { finish() }
        // buttons always act on the photo currently shown
        b.editButton.setOnClickListener { uri?.let { startActivity(Intent(this, com.mehedi.fndrcam.editor.EditorActivity::class.java).putExtra("uri", it.toString())) } }
        b.cropButton.setOnClickListener { uri?.let { startActivity(Intent(this, CropActivity::class.java).putExtra("uri", it.toString())) } }
        b.shareButton.setOnClickListener { uri?.let { share(it) } }
        b.shareButton.setOnLongClickListener {
            uri?.let { u ->
                val meta = com.mehedi.fndrcam.pro.GalleryMetaReader.read(this, u)
                val req = com.mehedi.fndrcam.pro.GalleryMetaReader.favouriteRequest(
                    this, listOf(u), meta.isFavourite != true)
                if (req != null) {
                    try { startIntentSender(req.intentSender, null, 0, 0, 0) }
                    catch (e: Exception) { Toast.makeText(this, "Favourite failed", Toast.LENGTH_SHORT).show() }
                } else Toast.makeText(this, "Favourites need Android 11+", Toast.LENGTH_SHORT).show()
            }
            true
        }
        b.deleteButton.setOnClickListener { uri?.let { confirmDelete(it) } }

        if (isVideo) {
            b.image.visibility = View.GONE
            b.video.visibility = View.VISIBLE
            b.editButton.visibility = View.GONE
            b.cropButton.visibility = View.GONE
            b.backButton.text = "‹ VIDEOS"
            val mc = MediaController(this)
            mc.setAnchorView(b.video)
            b.video.setMediaController(mc)
            b.video.setVideoURI(u)
            b.video.setOnPreparedListener { it.isLooping = true; b.video.start() }
            b.video.setOnClickListener { if (b.video.isPlaying) b.video.pause() else b.video.start() }
            io.execute {
                val v = MediaRepo.videos(this).firstOrNull { it.uri == u }
                runOnUiThread {
                    b.infoTop.text = "VIDEO"
                    b.infoTopRight.text = if (v != null && v.width > 0) "${v.width}×${v.height}" else ""
                    b.infoBottom.text = if (v != null) formatDuration(v.durationMs) else ""
                }
            }
        } else {
            // swipe left / right through the roll
            b.image.onSwipe = { dir -> slide(dir) }
            io.execute {
                val list = GalleryRoll.photos(this)
                runOnUiThread { roll = list; index = list.indexOfFirst { it.uri == uri } }
            }
            load(u, 0)
        }
    }

    /** Shows the next (+1) or previous (-1) photo with a slide. False when there is none. */
    private fun slide(dir: Int): Boolean {
        val ni = index + dir
        if (index < 0 || ni !in roll.indices) {
            Toast.makeText(this, if (dir > 0) "Last photo" else "First photo", Toast.LENGTH_SHORT).show()
            return false
        }
        index = ni
        val next = roll[ni].uri
        val w = b.image.width.toFloat()
        b.image.animate().translationX(-dir * w).alpha(0f).setDuration(140).withEndAction {
            b.image.setImageDrawable(null)
            b.image.translationX = dir * w * 0.35f
            load(next, dir)
        }.start()
        return true
    }

    private fun load(u: Uri, dir: Int) {
        uri = u
        val gen = ++loadGen
        io.execute {
            val bmp = decodeForScreen(u)
            val info = readInfo(u)
            val entry = roll.firstOrNull { it.uri == u }
            val mime = entry?.mime ?: contentResolver.getType(u)
            val badge = entry?.badge ?: GalleryRoll.badgeFor(mime)
            // MediaStore+EXIF metadata fills gaps the EXIF strip cannot (HEIF/DNG
            // often carry no readable EXIF: format, size, resolution, date).
            val meta = try { com.mehedi.fndrcam.pro.GalleryMetaReader.read(this, u) } catch (_: Exception) { null }
            runOnUiThread {
                if (gen != loadGen) return@runOnUiThread
                if (bmp != null) b.image.setImageBitmap(bmp)
                else Toast.makeText(this, "Could not open photo", Toast.LENGTH_SHORT).show()
                val date = info.first.ifEmpty {
                    meta?.dateTakenMs?.let {
                        SimpleDateFormat("yyyy.MM.dd  HH:mm", Locale.US).format(java.util.Date(it))
                    } ?: ""
                }
                b.infoTop.text = date
                val formatLabel = when (badge) {
                    "RAW" -> "RAW · DNG"
                    "HEIF" -> "HEIF"
                    "TIFF" -> "TIFF"
                    else -> ""
                }
                b.infoTopRight.text = listOf(formatLabel, info.second.ifEmpty { meta?.look?.uppercase(Locale.US) ?: "" })
                    .filter { it.isNotEmpty() }.joinToString("  ")
                b.infoBottom.text = info.third.ifEmpty {
                    listOfNotNull(
                        meta?.resolutionLabel,
                        meta?.megapixels?.let { String.format(Locale.US, "%.1fMP", it) },
                        meta?.shootingLine?.takeIf { it.isNotEmpty() },
                        meta?.sizeBytes?.let { formatBytes(it) },
                    ).joinToString("   ")
                }
                if (dir != 0) b.image.animate().translationX(0f).alpha(1f).setDuration(160).start()
                else { b.image.translationX = 0f; b.image.alpha = 1f }
            }
        }
    }

    override fun onPause() {
        super.onPause()
        if (isVideo && b.video.isPlaying) b.video.pause()
    }

    override fun onDestroy() {
        if (isVideo) b.video.stopPlayback()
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
        // DNG/TIFF (and HEIF without a codec) may not decode directly:
        // MediaStore's thumbnail (embedded preview for DNG) still shows the photo.
        try {
            contentResolver.loadThumbnail(u, android.util.Size(2048, 2048), null)
        } catch (_: Exception) {
            null
        }
    }

    private fun formatBytes(bytes: Long): String = when {
        bytes >= 1_000_000 -> String.format(Locale.US, "%.1f MB", bytes / 1_000_000.0)
        bytes >= 1_000 -> String.format(Locale.US, "%.0f KB", bytes / 1_000.0)
        else -> "$bytes B"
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
            type = contentResolver.getType(u) ?: if (isVideo) "video/mp4" else "image/jpeg"
            putExtra(Intent.EXTRA_STREAM, u)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(send, if (isVideo) "Share video" else "Share photo"))
    }

    private fun confirmDelete(u: Uri) {
        Sheets.alert(this, "Move to bin?",
            message = "You can restore it from the bin for 6 hours. After that it's deleted for good.",
            positive = "Move to bin") { delete(u) }
    }

    /** Copies the photo into the app's bin first, then removes it from the gallery. */
    private fun delete(u: Uri) {
        b.deleteButton.isEnabled = false
        io.execute {
            val id = RecycleBin.stash(this, u)
            runOnUiThread {
                b.deleteButton.isEnabled = true
                if (id == null) {
                    Sheets.alert(this, "Couldn't copy to the bin",
                        message = "Delete it permanently instead?",
                        positive = "Delete") { removeFromGallery(u) }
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

    private fun formatDuration(ms: Long): String {
        val total = (ms / 1000).coerceAtLeast(0)
        val h = total / 3600; val m = (total % 3600) / 60; val sec = total % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
    }
}
