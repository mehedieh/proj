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
    private data class Entry(val uri: Uri, val isDng: Boolean, val isVideo: Boolean, val durationMs: Long = 0)
    private val photos = mutableListOf<Entry>()
    private val videos = mutableListOf<Entry>()
    private var videosTab = false
    private val items: List<Entry> get() = if (videosTab) videos else photos
    private val io = Executors.newFixedThreadPool(3)
    private val cache = object : LruCache<String, Bitmap>(32 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    private val askPhotos = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { load() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityGalleryBinding.inflate(layoutInflater)
        setContentView(b.root)
        SystemBars.fit(this, b.root)
        b.backButton.setOnClickListener { finish() }
        videosTab = getSharedPreferences("ckmra", MODE_PRIVATE).getBoolean("galleryVideosTab", false)
        b.photosTab.setOnClickListener { setTab(false) }
        b.videosTab.setOnClickListener { setTab(true) }
        paintTabs()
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
        val perms = if (Build.VERSION.SDK_INT >= 33)
            arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
        else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        if (perms.any { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }) askPhotos.launch(perms)
    }

    override fun onResume() {
        super.onResume()
        load()
    }

    override fun onDestroy() {
        io.shutdownNow()
        super.onDestroy()
    }

    private fun setTab(videos: Boolean) {
        if (videosTab == videos) return
        videosTab = videos
        getSharedPreferences("ckmra", MODE_PRIVATE).edit().putBoolean("galleryVideosTab", videos).apply()
        paintTabs()
        refreshHeader()
        b.grid.adapter?.notifyDataSetChanged()
        b.grid.scrollToPosition(0)
    }

    private fun paintTabs() {
        b.photosTab.setBackgroundResource(if (videosTab) 0 else R.drawable.seg_active)
        b.videosTab.setBackgroundResource(if (videosTab) R.drawable.seg_active else 0)
        val active = 0xFFFFFFFF.toInt()
        val inactive = 0xFF9A9A9A.toInt()
        b.photosTabLabel.setTextColor(if (videosTab) inactive else active)
        b.videosTabLabel.setTextColor(if (videosTab) active else inactive)
        b.photosTabIcon.setColorFilter(if (videosTab) inactive else active)
        b.videosTabIcon.setColorFilter(if (videosTab) active else inactive)
    }

    private fun refreshHeader() {
        b.photosTabLabel.text = "PHOTOS · ${photos.size}"
        b.videosTabLabel.text = "VIDEOS · ${videos.size}"
        b.empty.text = if (videosTab) "NO VIDEOS YET\nRecord one with the VIDEO switch" else "NO PHOTOS YET\nTake one with the shutter"
        b.empty.gravity = android.view.Gravity.CENTER
        b.empty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        b.title.text = if (videosTab) {
            if (videos.isEmpty()) "VIDEO ROLL" else "VIDEO ROLL · ${videos.size}"
        } else if (photos.isEmpty()) "FILM ROLL" else "FILM ROLL · ${photos.size} EXPOSED"
    }

    @SuppressLint("NotifyDataSetChanged")
    private fun load() {
        io.execute {
            val all = MediaRepo.items(this)
            val vids = MediaRepo.videos(this)
            RecycleBin.purgeExpired(this)
            val binCount = RecycleBin.count(this)
            runOnUiThread {
                b.binButton.text = if (binCount > 0) "BIN · $binCount" else "BIN"
                photos.clear()
                photos.addAll(all.map { Entry(it.first, it.second, false) })
                videos.clear()
                videos.addAll(vids.map { Entry(it.uri, false, true, it.durationMs) })
                refreshHeader()
                b.grid.adapter?.notifyDataSetChanged()
            }
        }
    }

    inner class Adapter : RecyclerView.Adapter<Adapter.VH>() {
        inner class VH(val box: View, val img: ImageView, val badge: TextView, val play: View, val duration: TextView) : RecyclerView.ViewHolder(box)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val v = LayoutInflater.from(parent.context).inflate(R.layout.item_photo, parent, false)
            return VH(v, v.findViewById(R.id.photo), v.findViewById(R.id.badge), v.findViewById(R.id.playBadge), v.findViewById(R.id.durationBadge))
        }

        override fun getItemCount() = items.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            val entry = items[position]
            val uri = entry.uri
            val key = uri.toString()
            holder.img.tag = key
            holder.badge.visibility = if (entry.isDng) View.VISIBLE else View.GONE
            holder.play.visibility = if (entry.isVideo) View.VISIBLE else View.GONE
            holder.duration.visibility = if (entry.isVideo) View.VISIBLE else View.GONE
            if (entry.isVideo) holder.duration.text = formatDuration(entry.durationMs)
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
            holder.box.contentDescription = when { entry.isVideo -> "Video ${formatDuration(entry.durationMs)}"; entry.isDng -> "RAW photo"; else -> "Photo" }
            holder.box.setOnClickListener {
                startActivity(Intent(this@GalleryActivity, ViewerActivity::class.java)
                    .putExtra("uri", key).putExtra("isVideo", entry.isVideo))
            }
        }
    }

    private fun formatDuration(ms: Long): String {
        val total = (ms / 1000).coerceAtLeast(0)
        val h = total / 3600; val m = (total % 3600) / 60; val sec = total % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
    }
}
