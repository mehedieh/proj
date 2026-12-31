package com.mehedi.fndrcam.editor

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.BitmapFactory
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ProgressBar
import androidx.core.content.ContextCompat
import androidx.exifinterface.media.ExifInterface
import com.mehedi.fndrcam.LutLibrary
import com.mehedi.fndrcam.PhotoProcessor
import com.mehedi.fndrcam.R
import com.mehedi.fndrcam.editor.gl.Exporter
import com.mehedi.fndrcam.editor.ui.MatteSegmentedControl
import com.mehedi.fndrcam.editor.ui.Sheets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Export / share. Renders the edit at full resolution on the GPU (tiled, off screen) and writes a
 * NEW file to Pictures/CKMRA. The original is never touched.
 */
class ExportSheet(private val a: EditorActivity) {

    private val prefs = a.store.exportPrefs()

    fun show() {
        if (a.proxy == null || a.guides == null) { a.toast("Still loading"); return }
        val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        col.addView(Sheets.title(a, "Export"))

        fun seg(label: String, key: String, options: List<String>, def: Int): MatteSegmentedControl {
            col.addView(a.header(label))
            val s = MatteSegmentedControl(a)
            s.setOptions(options, prefs.getInt(key, def).coerceIn(0, options.size - 1))
            s.onSelect = { i -> prefs.edit().putInt(key, i).apply() }
            col.addView(s, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            return s
        }
        seg("Format", "fmt", listOf("JPEG", "PNG", "DNG"), 0)
        seg("JPEG quality", "q", listOf("80", "90", "95", "100"), 3)
        seg("Size", "size", listOf("Original", "4096", "2048", "1080"), 0)
        seg("Metadata", "meta", listOf("Keep", "Keep, no location", "Strip all"), 1)
        seg("File name", "name", listOf("Name_edit", "CKMRA_date"), 0)

        // matte progress: white fill on a solid charcoal groove (slider_track drawable)
        val bar = ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000; visibility = View.GONE
            progressDrawable = ContextCompat.getDrawable(a, R.drawable.slider_track)
            progressTintList = ColorStateList.valueOf(Color.WHITE)
            progressBackgroundTintList = ColorStateList.valueOf(Color.rgb(0x1E, 0x1E, 0x1E))
        }
        col.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, a.dp(24)).apply { topMargin = a.dp(14) })
        val status = Sheets.body(a, "Original stays untouched; a new copy is saved to Pictures/CKMRA. DNG = 16-bit linear raw file with your edits applied (about 6 bytes per pixel).")
        col.addView(status)

        val row = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, a.dp(14), 0, 0) }
        val dialog = Sheets.dialog(a, col)
        var exporter: Exporter? = null
        val cancel = Sheets.pill(a, 0, "Cancel") {
            exporter?.cancelled = true
            if (exporter == null) dialog.dismiss()
        }
        lateinit var go: View
        go = Sheets.pill(a, R.drawable.ic_e_export, "Export") {
            if (exporter != null) return@pill
            val ex = Exporter(a)
            exporter = ex
            go.isEnabled = false; go.alpha = 0.4f
            bar.visibility = View.VISIBLE
            dialog.setCancelable(false)
            run(ex,
                progress = { p -> a.runOnUiThread { bar.progress = (p * 1000).toInt(); status.text = "Rendering… ${(p * 100).toInt()}%" } },
                done = { uri, err ->
                    a.runOnUiThread {
                        exporter = null
                        dialog.setCancelable(true)
                        if (uri != null) {
                            dialog.dismiss()
                            Sheets.snackbar(a.b.root, "Saved to Pictures/CKMRA", long = true, action = "Share") { share(uri) }
                                .apply { if (!a.isWide) setAnchorView(a.b.bottomArea) }   // above the panel, never under it
                                .show()
                        } else {
                            go.isEnabled = true; go.alpha = 1f
                            bar.visibility = View.GONE
                            status.text = err ?: "Export failed. The original is unchanged."
                        }
                    }
                })
        }
        (go as? com.mehedi.fndrcam.editor.ui.MattePill)?.isPrimary = true
        row.addView(go, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(View(a), LinearLayout.LayoutParams(a.dp(8), 1))
        row.addView(cancel, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        col.addView(row)
        dialog.show()
    }

    private fun run(ex: Exporter, progress: (Float) -> Unit, done: (Uri?, String?) -> Unit) {
        val state = a.state
        val guides = a.guides!!
        val src = a.uri
        val look = a.looks.firstOrNull { it.id == state.lookId }
        val fmt = prefs.getInt("fmt", 0).coerceIn(0, 2)
        val png = fmt == 1
        val dng = fmt == 2
        val quality = intArrayOf(80, 90, 95, 100)[prefs.getInt("q", 3).coerceIn(0, 3)]
        val maxSide = intArrayOf(0, 4096, 2048, 1080)[prefs.getInt("size", 0).coerceIn(0, 3)]
        val meta = prefs.getInt("meta", 1)
        val base = when (prefs.getInt("name", 0)) {
            1 -> "CKMRA_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            else -> (a.b.fileName.text?.toString() ?: "photo").substringBeforeLast('.').replace(Regex("[^A-Za-z0-9_-]"), "_") + "_edit"
        }
        Thread {
            var out: Bitmap? = null
            var dest: Uri? = null
            try {
                val lut = look?.source?.let { s -> LutLibrary.open(a, s).use { BitmapFactory.decodeStream(it) } }
                out = ex.render(src, state, lut, guides, maxSide, progress, a.localMap)
                lut?.recycle()
                val mime = when { dng -> "image/x-adobe-dng"; png -> "image/png"; else -> "image/jpeg" }
                val ext = when { dng -> ".dng"; png -> ".png"; else -> ".jpg" }
                dest = PhotoProcessor.insertPending(a, base + ext, mime)
                    ?: throw IllegalStateException("Couldn't create the file")
                val bmp = out
                a.contentResolver.openOutputStream(dest)?.use { os ->
                    if (dng) writeDng(bmp, os)
                    else bmp.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, quality, os)
                } ?: throw IllegalStateException("Couldn't write the file")
                if (!png && !dng && meta < 2) copyMeta(src, dest, keepGps = meta == 0)
                PhotoProcessor.publish(a, dest)
                done(dest, null)
            } catch (e: Exporter.Cancelled) {
                dest?.let { runCatching { a.contentResolver.delete(it, null, null) } }
                done(null, "Export cancelled.")
            } catch (e: OutOfMemoryError) {
                dest?.let { runCatching { a.contentResolver.delete(it, null, null) } }
                done(null, "Not enough memory. Try a smaller size.")
            } catch (e: Exception) {
                e.printStackTrace()
                dest?.let { runCatching { a.contentResolver.delete(it, null, null) } }
                done(null, "Export failed (${e.javaClass.simpleName}). The original is unchanged.")
            } finally {
                out?.recycle()
            }
        }.start()
    }

    /**
     * Linear DNG (16-bit, edits applied) with a thumbnail and a JPEG preview so galleries show it.
     * Note: this keeps the developed image in a raw container for further editing elsewhere; it is
     * not the camera's original sensor data.
     */
    private fun writeDng(bmp: Bitmap, os: java.io.OutputStream) {
        val w = bmp.width; val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        fun scaled(max: Int): Bitmap {
            val s = minOf(1f, max.toFloat() / maxOf(w, h))
            return Bitmap.createScaledBitmap(bmp, maxOf(1, (w * s).toInt()), maxOf(1, (h * s).toInt()), true)
        }
        val t = scaled(256)
        val tp = IntArray(t.width * t.height); t.getPixels(tp, 0, t.width, 0, 0, t.width, t.height)
        val p = scaled(1024)
        val jpeg = java.io.ByteArrayOutputStream().also { p.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
        val date = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).format(Date())
        DngWriter.write(os, px, w, h, tp, t.width, t.height, jpeg, p.width, p.height, DngWriter.Meta(dateTime = date))
        if (t !== bmp) t.recycle(); if (p !== bmp) p.recycle()
    }

    private fun copyMeta(src: Uri, dest: Uri, keepGps: Boolean) {
        try {
            val tags = a.contentResolver.openInputStream(src)?.use { ins ->
                val ex = ExifInterface(ins)
                val list = PhotoProcessor.CAMERA_TAGS.filter { !it.startsWith("GPS") } + if (keepGps) GPS else emptyList()
                list.associateWith { ex.getAttribute(it) }
            } ?: return
            a.contentResolver.openFileDescriptor(dest, "rw")?.use { pfd ->
                val ex = ExifInterface(pfd.fileDescriptor)
                for ((k, v) in tags) if (v != null) ex.setAttribute(k, v)
                ex.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
                ex.setAttribute(ExifInterface.TAG_SOFTWARE, "CKMRA editor")
                ex.saveAttributes()
            }
        } catch (e: Exception) {
            e.printStackTrace() // the photo is fine without metadata
        }
    }

    private fun share(uri: Uri) {
        val i = Intent(Intent.ACTION_SEND).setType("image/*").putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try { a.startActivity(Intent.createChooser(i, "Share photo")) } catch (e: Exception) { a.toast("No app to share with") }
    }

    companion object {
        private val GPS = listOf(
            ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF,
            ExifInterface.TAG_GPS_LONGITUDE, ExifInterface.TAG_GPS_LONGITUDE_REF,
            ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_ALTITUDE_REF
        )
    }
}
