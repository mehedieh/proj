package com.mehedi.fndrcam.editor

import com.mehedi.fndrcam.AppFonts

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.util.Size
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.exifinterface.media.ExifInterface
import com.mehedi.fndrcam.PhotoProcessor
import com.mehedi.fndrcam.R
import com.mehedi.fndrcam.editor.local.Img
import com.mehedi.fndrcam.editor.local.Merge
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Merge several photos into a new one: HDR (bracketed exposures of the same scene) or a panorama
 * (a left-to-right or right-to-left sweep). Everything runs on the phone, no network, no ML.
 * The originals are never changed; the result is saved as a new photo.
 */
class MergeActivity : AppCompatActivity() {

    private val io = Executors.newSingleThreadExecutor()
    private val picked = ArrayList<Uri>()
    private var mode = 0                         // 0 HDR, 1 panorama
    private var busy = false
    private var lastResult: Uri? = null

    private lateinit var root: LinearLayout
    private lateinit var strip: LinearLayout
    private lateinit var modeHdr: TextView
    private lateinit var modePano: TextView
    private lateinit var about: TextView
    private lateinit var mergeBtn: TextView
    private lateinit var bar: ProgressBar
    private lateinit var status: TextView
    private lateinit var preview: ImageView
    private lateinit var afterRow: LinearLayout

    private val pick = registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(8)) { uris: List<Uri> ->
        for (u in uris) if (u !in picked) picked.add(u)
        while (picked.size > 8) picked.removeAt(picked.size - 1)
        refresh()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).roundToInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        intent.getStringExtra("uri")?.let { picked.add(Uri.parse(it)) }

        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.BLACK) }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(text("‹ BACK", 13f).apply { setPadding(dp(16), dp(16), dp(16), dp(16)); setOnClickListener { finish() } })
        top.addView(text("MERGE", 13f).apply { letterSpacing = 0.1f; gravity = Gravity.CENTER },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        top.addView(View(this), LinearLayout.LayoutParams(dp(80), 1))
        root.addView(top)

        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), 0, dp(16), dp(24)) }
        val modes = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        modeHdr = pill("HDR") { mode = 0; refresh() }
        modePano = pill("PANORAMA") { mode = 1; refresh() }
        modes.addView(modeHdr, LinearLayout.LayoutParams(0, dp(46), 1f).apply { marginEnd = dp(8) })
        modes.addView(modePano, LinearLayout.LayoutParams(0, dp(46), 1f))
        col.addView(modes)
        about = text("", 12f).apply { setTextColor(Color.argb(170, 255, 255, 255)); setPadding(0, dp(12), 0, dp(12)) }
        col.addView(about)

        val pickRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        pickRow.addView(pill("+ ADD PHOTOS") {
            try { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
            catch (e: Exception) { toast("No photo picker on this phone") }
        }, LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(8) })
        pickRow.addView(pill("CLEAR") { picked.clear(); refresh() }, LinearLayout.LayoutParams(dp(96), dp(44)))
        col.addView(pickRow)

        strip = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(12), 0, dp(12)) }
        col.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(strip) })

        mergeBtn = pill("MERGE", accent = true) { run() }
        col.addView(mergeBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(50)))
        bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 1000; visibility = View.GONE }
        col.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(24)).apply { topMargin = dp(10) })
        status = text("", 12f).apply { setTextColor(Color.argb(170, 255, 255, 255)) }
        col.addView(status)
        preview = ImageView(this).apply { adjustViewBounds = true; scaleType = ImageView.ScaleType.FIT_CENTER; visibility = View.GONE }
        col.addView(preview, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })
        afterRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; visibility = View.GONE }
        afterRow.addView(pill("OPEN IN EDITOR", accent = true) {
            lastResult?.let { startActivity(Intent(this, EditorActivity::class.java).putExtra("uri", it.toString())) }
        }, LinearLayout.LayoutParams(0, dp(46), 1f).apply { marginEnd = dp(8) })
        afterRow.addView(pill("SHARE") {
            lastResult?.let { u ->
                val i = Intent(Intent.ACTION_SEND).setType("image/jpeg").putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                try { startActivity(Intent.createChooser(i, "Share photo")) } catch (e: Exception) {}
            }
        }, LinearLayout.LayoutParams(0, dp(46), 1f))
        col.addView(afterRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })

        root.addView(ScrollView(this).apply { addView(col) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, ins ->
            val bars = ins.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom); ins
        }
        refresh()
    }

    override fun onDestroy() { io.shutdownNow(); super.onDestroy() }

    private fun text(t: String, size: Float) = TextView(this).apply {
        text = t; textSize = size; typeface = AppFonts.semiBold(context); setTextColor(Color.WHITE)
    }

    private fun pill(t: String, accent: Boolean = false, click: () -> Unit) = TextView(this).apply {
        text = t; textSize = 12f; typeface = AppFonts.semiBold(context); letterSpacing = -0.01f; includeFontPadding = false; gravity = Gravity.CENTER
        setTextColor(if (accent) Color.rgb(0x0A, 0x0A, 0x0A) else Color.WHITE)
        setBackgroundResource(if (accent) R.drawable.pill_btn_accent else R.drawable.pill_btn)
        isClickable = true; isFocusable = true
        setOnClickListener { if (!busy) click() }
    }

    private fun refresh() {
        modeHdr.setBackgroundResource(if (mode == 0) R.drawable.seg_active else R.drawable.pill_btn)
        modePano.setBackgroundResource(if (mode == 1) R.drawable.seg_active else R.drawable.pill_btn)
        modeHdr.setTextColor(if (mode == 0) Color.WHITE else Color.rgb(0xC8, 0xC8, 0xC8))
        modePano.setTextColor(if (mode == 1) Color.WHITE else Color.rgb(0xC8, 0xC8, 0xC8))
        about.text = if (mode == 0)
            "HDR: pick 2–5 photos of the same scene at different exposures (hold the phone steady). They are aligned and blended so both shadows and highlights keep detail."
        else
            "Panorama: pick 2–8 photos taken while turning in one direction, with about a third overlapping. Pick them in shooting order."
        strip.removeAllViews()
        for (u in picked) {
            val iv = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(Color.rgb(24, 24, 24)); clipToOutline = true
                background = getDrawable(R.drawable.thumb_bg) }
            strip.addView(iv, LinearLayout.LayoutParams(dp(72), dp(72)).apply { marginEnd = dp(8) })
            io.execute {
                val bmp = try { contentResolver.loadThumbnail(u, Size(200, 200), null) } catch (e: Exception) { null }
                if (bmp != null) iv.post { iv.setImageBitmap(bmp) }
            }
            iv.setOnLongClickListener { picked.remove(u); refresh(); true }
            iv.contentDescription = "Selected photo. Long-press to remove."
        }
        val need = if (mode == 0) 2..5 else 2..8
        val ok = picked.size in need
        mergeBtn.alpha = if (ok) 1f else 0.4f
        mergeBtn.isEnabled = ok
        status.text = when {
            picked.isEmpty() -> "No photos selected."
            !ok -> "${picked.size} selected · ${if (mode == 0) "HDR uses 2–5" else "panorama uses 2–8"}"
            else -> "${picked.size} selected · long-press a photo to remove it"
        }
    }

    private fun decode(u: Uri, maxSide: Int, exactW: Int = 0, exactH: Int = 0): Bitmap =
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, u)) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            if (exactW > 0) d.setTargetSize(exactW, exactH) else {
                val s = min(1f, maxSide.toFloat() / max(info.size.width, info.size.height))
                if (s < 1f) d.setTargetSize(max(1, (info.size.width * s).roundToInt()), max(1, (info.size.height * s).roundToInt()))
            }
        }

    private fun toImg(b: Bitmap): Img {
        val px = IntArray(b.width * b.height)
        b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
        val im = Img(px, b.width, b.height)
        b.recycle()
        return im
    }

    private fun run() {
        if (busy) return
        val list = picked.toList()
        busy = true
        bar.visibility = View.VISIBLE; bar.progress = 0
        afterRow.visibility = View.GONE; preview.visibility = View.GONE
        status.text = "Loading photos…"
        val m = mode
        io.execute {
            try {
                // memory-aware working size
                val heapMb = Runtime.getRuntime().maxMemory() / (1024 * 1024)
                val result: Img = if (m == 0) {
                    val side = if (heapMb >= 400) 2400 else if (heapMb >= 250) 2000 else 1600
                    val first = decode(list[0], side)
                    val w = first.width; val h = first.height
                    val imgs = ArrayList<Img>()
                    imgs.add(toImg(first))
                    for (u in list.drop(1)) {
                        val b = decode(u, side, w, h)  // same size as the first
                        imgs.add(toImg(b))
                    }
                    progress(0.15f, "Aligning and blending…")
                    Merge.hdr(imgs) { progress(0.15f + it * 0.8f, null) }
                } else {
                    val side = if (heapMb >= 400) 1600 else 1200
                    val imgs = list.map { toImg(decode(it, side)) }
                    val h0 = imgs[0].h
                    if (imgs.any { abs(it.h - h0) > 2 || abs(it.w - imgs[0].w) > 2 })
                        throw IllegalArgumentException("Panorama photos must all have the same size and orientation")
                    progress(0.1f, "Matching overlaps…")
                    Merge.panorama(imgs, focal35(list[0])) { progress(0.1f + it * 0.85f, null) }
                }
                progress(0.96f, "Saving…")
                val out = Bitmap.createBitmap(result.px, result.w, result.h, Bitmap.Config.ARGB_8888)
                val name = (if (m == 0) "CKMRA_HDR_" else "CKMRA_PANO_") + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".jpg"
                val dest = PhotoProcessor.insertPending(this, name, "image/jpeg") ?: throw IllegalStateException("Couldn't create the file")
                contentResolver.openOutputStream(dest)?.use { out.compress(Bitmap.CompressFormat.JPEG, 95, it) }
                copyExif(list[0], dest)
                PhotoProcessor.publish(this, dest)
                val small = Bitmap.createScaledBitmap(out, min(out.width, 1600), max(1, (min(out.width, 1600).toFloat() / out.width * out.height).toInt()), true)
                if (small !== out) out.recycle()
                runOnUiThread {
                    busy = false; lastResult = dest
                    bar.visibility = View.GONE
                    status.text = "Saved ${result.w} × ${result.h} to Pictures/CKMRA. The originals are unchanged."
                    preview.setImageBitmap(small); preview.visibility = View.VISIBLE
                    afterRow.visibility = View.VISIBLE
                }
            } catch (e: OutOfMemoryError) {
                fail("Not enough memory. Try fewer photos.")
            } catch (e: IllegalArgumentException) {
                fail(e.message ?: "These photos can't be merged.")
            } catch (e: Exception) {
                e.printStackTrace()
                fail("Merge failed (${e.javaClass.simpleName}). The originals are unchanged.")
            }
        }
    }

    private fun abs(v: Int) = kotlin.math.abs(v)

    private fun progress(p: Float, msg: String?) = runOnUiThread {
        bar.progress = (p * 1000).toInt(); if (msg != null) status.text = msg
    }

    private fun fail(msg: String) = runOnUiThread {
        busy = false; bar.visibility = View.GONE; status.text = msg
    }

    private fun focal35(u: Uri): Float = try {
        contentResolver.openInputStream(u)?.use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, 0) }
            ?.takeIf { it in 8..400 }?.toFloat() ?: 26f
    } catch (e: Exception) { 26f }

    private fun copyExif(src: Uri, dest: Uri) {
        try {
            val tags = contentResolver.openInputStream(src)?.use { ins ->
                val ex = ExifInterface(ins); PhotoProcessor.COPY_TAGS.associateWith { ex.getAttribute(it) }
            } ?: return
            contentResolver.openFileDescriptor(dest, "rw")?.use { pfd ->
                val ex = ExifInterface(pfd.fileDescriptor)
                for ((k, v) in tags) if (v != null) ex.setAttribute(k, v)
                ex.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
                ex.setAttribute(ExifInterface.TAG_SOFTWARE, "CKMRA merge")
                ex.saveAttributes()
            }
        } catch (e: Exception) {}
    }

    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_SHORT).show()
}
