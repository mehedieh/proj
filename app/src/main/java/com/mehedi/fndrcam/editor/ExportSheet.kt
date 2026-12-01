package com.mehedi.fndrcam.editor

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ProgressBar
import androidx.exifinterface.media.ExifInterface
import com.google.android.material.snackbar.Snackbar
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
        seg("Format", "fmt", listOf("JPEG", "PNG"), 0)
        seg("JPEG quality", "q", listOf("80", "90", "95", "100"), 2)
        seg("Size", "size", listOf("Original", "4096", "2048", "1080"), 0)
        seg("Metadata", "meta", listOf("Keep", "Keep, no location", "Strip all"), 1)
        seg("File name", "name", listOf("Name_edit", "CKMRA_date"), 0)

        val bar = ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000; visibility = View.GONE
        }
        col.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, a.dp(24)).apply { topMargin = a.dp(14) })
        val status = Sheets.body(a, "Original stays untouched; a new copy is saved to Pictures/CKMRA.")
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
                            Snackbar.make(a.b.root, "Saved to Pictures/CKMRA", Snackbar.LENGTH_LONG)
                                .apply { if (!a.isWide) setAnchorView(a.b.bottomArea) }   // above the panel, never under it
                                .setAction("Share") { share(uri) }.show()
                        } else {
                            go.isEnabled = true; go.alpha = 1f
                            bar.visibility = View.GONE
                            status.text = err ?: "Export failed. The original is unchanged."
                        }
                    }
                })
        }
        row.addView(go); row.addView(View(a), LinearLayout.LayoutParams(a.dp(8), 1)); row.addView(cancel)
        col.addView(row)
        dialog.show()
    }

    private fun run(ex: Exporter, progress: (Float) -> Unit, done: (Uri?, String?) -> Unit) {
        val state = a.state
        val guides = a.guides!!
        val src = a.uri
        val look = a.looks.firstOrNull { it.id == state.lookId }
        val png = prefs.getInt("fmt", 0) == 1
        val quality = intArrayOf(80, 90, 95, 100)[prefs.getInt("q", 2).coerceIn(0, 3)]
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
                val mime = if (png) "image/png" else "image/jpeg"
                dest = PhotoProcessor.insertPending(a, base + if (png) ".png" else ".jpg", mime)
                    ?: throw IllegalStateException("Couldn't create the file")
                a.contentResolver.openOutputStream(dest)?.use {
                    out.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, quality, it)
                } ?: throw IllegalStateException("Couldn't write the file")
                if (!png && meta < 2) copyMeta(src, dest, keepGps = meta == 0)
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

    private fun copyMeta(src: Uri, dest: Uri, keepGps: Boolean) {
        try {
            val tags = a.contentResolver.openInputStream(src)?.use { ins ->
                val ex = ExifInterface(ins)
                val list = PhotoProcessor.COPY_TAGS + if (keepGps) GPS else emptyList()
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
