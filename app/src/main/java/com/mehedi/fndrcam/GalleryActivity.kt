package com.mehedi.fndrcam

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.LruCache
import android.util.Size
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.mehedi.fndrcam.databinding.ActivityGalleryBinding
import java.util.concurrent.Executors

class GalleryActivity : AppCompatActivity() {

    private lateinit var b: ActivityGalleryBinding
    private val items = mutableListOf<Uri>()
    private val dng = HashSet<Uri>()
    private val io = Executors.newFixedThreadPool(3)
    private val cache = object : LruCache<String, Bitmap>(32 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    private val askPhotos = registerForActivityResult(ActivityResultContracts.RequestPermission()) { load() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityGalleryBinding.inflate(layoutInflater)
        setContentView(b.root)
        SystemBars.fit(this, b.root)
        b.backButton.setOnClickListener { finish() }
        b.binButton.setOnClickListener { startActivity(Intent(this, BinActivity::class.java)) }
        val prefs = getSharedPreferences("ckmra", MODE_PRIVATE)
        val glm = GridLayoutManager(this, prefs.getInt("galleryCols", 3).coerceIn(2, 5))
        b.grid.layoutManager = glm
        b.grid.adapter = Adapter()
        // pinch the grid: spread for bigger photos, pinch together for more columns
        var acc = 1f
        val pinch = android.view.ScaleGestureDetector(this, object : android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(d: android.view.ScaleGestureDetector): Boolean { acc = 1f; return true }
            override fun onScale(d: android.view.ScaleGestureDetector): Boolean {
                acc *= d.scaleFactor
                val cols = glm.spanCount
                val next = when { acc > 1.25f -> cols - 1; acc < 0.8f -> cols + 1; else -> cols }.coerceIn(2, 5)
                if (next != cols) {
                    acc = 1f
                    glm.spanCount = next
                    b.grid.adapter?.notifyItemRangeChanged(0, b.grid.adapter?.itemCount ?: 0)
                    b.grid.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                    prefs.edit().putInt("galleryCols", next).apply()
                }
                return true
            }
        })
        b.grid.setOnTouchListener { _, e -> pinch.onTouchEvent(e); e.pointerCount > 1 }

        // Our own photos are always visible; this also shows ones from before a reinstall.
        val perm = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES
                   else Manifest.permission.READ_EXTERNAL_STORAGE
        if (checkSelfPermission(perm) != PackageManager.PERMISSION_GRANTED) askPhotos.launch(perm)
    }

    override fun onResume() {
        super.onResume()
        load()
    }

    override fun onDestroy() {
        io.shutdownNow()
        super.onDestroy()
    }

    @SuppressLint("NotifyDataSetChanged")
    private fun load() {
        io.execute {
            val all = MediaRepo.items(this)
            val list = all.map { it.first }
            val raws = all.filter { it.second }.map { it.first }.toSet()
            RecycleBin.purgeExpired(this)
            val binCount = RecycleBin.count(this)
            runOnUiThread {
                b.binButton.text = if (binCount > 0) "BIN · $binCount" else "BIN"
                items.clear()
                items.addAll(list)
                dng.clear(); dng.addAll(raws)
                b.empty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
                b.title.text = if (items.isEmpty()) "FILM ROLL" else "FILM ROLL · ${items.size} EXPOSED"
                b.grid.adapter?.notifyDataSetChanged()
            }
        }
    }

    inner class Adapter : RecyclerView.Adapter<Adapter.VH>() {
        inner class VH(val box: View, val img: ImageView, val badge: TextView) : RecyclerView.ViewHolder(box)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val v = LayoutInflater.from(parent.context).inflate(R.layout.item_photo, parent, false)
            return VH(v, v.findViewById(R.id.photo), v.findViewById(R.id.badge))
        }

        override fun getItemCount() = items.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            val uri = items[position]
            val key = uri.toString()
            holder.img.tag = key
            holder.badge.visibility = if (uri in dng) View.VISIBLE else View.GONE
            // square cells that follow the column count
            val span = (b.grid.layoutManager as? GridLayoutManager)?.spanCount ?: 3
            val side = if (b.grid.width > 0) b.grid.width / span else resources.displayMetrics.widthPixels / span
            val m = (4 * resources.displayMetrics.density).toInt()
            val lp = holder.box.layoutParams
            if (lp.height != side - m) { lp.height = side - m; holder.box.layoutParams = lp }
            val cached = cache.get(key)
            if (cached != null) {
                holder.img.setImageBitmap(cached)
            } else {
                holder.img.setImageDrawable(null)
                io.execute {
                    val bmp = try { contentResolver.loadThumbnail(uri, Size(360, 360), null) } catch (e: Exception) { null }
                    if (bmp != null) {
                        cache.put(key, bmp)
                        holder.img.post { if (holder.img.tag == key) holder.img.setImageBitmap(bmp) }
                    }
                }
            }
            holder.box.contentDescription = if (uri in dng) "RAW photo" else "Photo"
            holder.box.setOnClickListener {
                startActivity(Intent(this@GalleryActivity, ViewerActivity::class.java).putExtra("uri", key))
            }
        }
    }
}
