package com.mehedi.fndrcam

import android.Manifest
import android.annotation.SuppressLint
import android.app.RecoverableSecurityException
import android.content.ContentUris
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.result.IntentSenderRequest
import com.mehedi.fndrcam.editor.ui.Sheets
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

/**
 * The photo roll including every format CKMRA saves — JPEG, HEIF (.heic),
 * TIFF and DNG — newest first. [MediaRepo.items] only returns JPEG+DNG, so
 * HEIF/TIFF captures were invisible in the gallery; this query (same folders,
 * Originals excluded) is what Gallery/Viewer use. Falls back to MediaRepo if
 * the query fails.
 */
internal object GalleryRoll {
    data class Entry(
        val uri: Uri,
        val isDng: Boolean,
        val isVideo: Boolean,
        val durationMs: Long = 0,
        /** "RAW" / "HEIF" / "TIFF", or null for plain JPEG. */
        val badge: String? = null,
        val mime: String? = null,
    )

    private val PHOTO_MIMES = arrayOf(
        "image/jpeg", "image/heic", "image/heif", "image/tiff", MediaRepo.DNG_MIME
    )

    fun badgeFor(mime: String?): String? = when (mime) {
        MediaRepo.DNG_MIME -> "RAW"
        "image/heic", "image/heif" -> "HEIF"
        "image/tiff" -> "TIFF"
        else -> null
    }

    fun photos(ctx: android.content.Context): List<Entry> {
        val base = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val path = MediaStore.Images.Media.RELATIVE_PATH
        val mimeCol = MediaStore.Images.Media.MIME_TYPE
        val inList = PHOTO_MIMES.joinToString(",") { "?" }
        val sel = "($path LIKE ? OR $path LIKE ?) AND $path NOT LIKE ? AND $mimeCol IN ($inList)"
        val args = arrayOf("Pictures/CKMRA%", "Pictures/FndrCam%",
            "${PhotoProcessor.ORIGINALS}%") + PHOTO_MIMES
        val order = "${MediaStore.Images.Media.DATE_ADDED} DESC, ${MediaStore.Images.Media._ID} DESC"
        return try {
            val out = ArrayList<Entry>()
            ctx.contentResolver.query(base, arrayOf(MediaStore.Images.Media._ID, mimeCol), sel, args, order)?.use { c ->
                while (c.moveToNext()) {
                    val mime = c.getString(1)
                    out.add(Entry(
                        uri = ContentUris.withAppendedId(base, c.getLong(0)),
                        isDng = mime == MediaRepo.DNG_MIME,
                        isVideo = false,
                        badge = badgeFor(mime),
                        mime = mime,
                    ))
                }
            }
            out
        } catch (e: Exception) {
            e.printStackTrace()
            MediaRepo.items(ctx).map { (uri, isDng) ->
                Entry(uri, isDng, false, badge = if (isDng) "RAW" else null)
            }
        }
    }
}

class GalleryActivity : AppCompatActivity() {

    private lateinit var b: ActivityGalleryBinding
    private val photos = mutableListOf<GalleryRoll.Entry>()
    private val videos = mutableListOf<GalleryRoll.Entry>()
    private var videosTab = false
    private val items: List<GalleryRoll.Entry> get() = if (videosTab) videos else photos
    private val io = Executors.newFixedThreadPool(3)
    private val cache = object : LruCache<String, Bitmap>(32 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    private val askPhotos = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { load() }

    private var pendingDeleteUri: Uri? = null
    private var pendingBinId: String? = null
    private val deleteConsent = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { r ->
        if (r.resultCode == RESULT_OK) {
            if (Build.VERSION.SDK_INT == 29) pendingDeleteUri?.let {
                try { contentResolver.delete(it, null, null) } catch (_: Exception) {}
            }
            Toast.makeText(this, "Moved to bin · deleted for good in 6 h", Toast.LENGTH_SHORT).show()
            load()
        } else {
            pendingBinId?.let { id -> io.execute { RecycleBin.discard(this, id) } }
        }
        pendingDeleteUri = null; pendingBinId = null
    }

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
        b.empty.text = if (videosTab) "NO VIDEOS YET\nRecord one with the VIDEO switch" else "NO PHOTOS YET"
        b.empty.gravity = android.view.Gravity.CENTER
        b.empty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        b.title.text = if (videosTab) {
            if (videos.isEmpty()) "VIDEO ROLL" else "VIDEO ROLL · ${videos.size}"
        } else if (photos.isEmpty()) "FILM ROLL" else "FILM ROLL · ${photos.size} EXPOSED"
    }

    @SuppressLint("NotifyDataSetChanged")
    private fun load() {
        io.execute {
            val all = GalleryRoll.photos(this)
            val vids = MediaRepo.videos(this)
            RecycleBin.purgeExpired(this)
            val binCount = RecycleBin.count(this)
            runOnUiThread {
                b.binButton.text = if (binCount > 0) "BIN · $binCount" else "BIN"
                photos.clear()
                photos.addAll(all)
                videos.clear()
                videos.addAll(vids.map { GalleryRoll.Entry(it.uri, false, true, it.durationMs) })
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
            holder.badge.visibility = if (entry.badge != null) View.VISIBLE else View.GONE
            holder.badge.text = entry.badge ?: ""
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
            holder.box.contentDescription = when {
                entry.isVideo -> "Video ${formatDuration(entry.durationMs)}"
                entry.badge != null -> "${entry.badge} photo"
                else -> "Photo"
            }
            holder.box.setOnClickListener {
                startActivity(Intent(this@GalleryActivity, ViewerActivity::class.java)
                    .putExtra("uri", key).putExtra("isVideo", entry.isVideo))
            }
            // long-press: delete, always with confirmation (same bin flow as the viewer)
            holder.box.setOnLongClickListener {
                confirmDelete(entry)
                true
            }
        }
    }

    private fun confirmDelete(entry: GalleryRoll.Entry) {
        Sheets.alert(this, "Move to bin?",
            message = "You can restore it from the bin for 6 hours. After that it's deleted for good.",
            positive = "Move to bin") { delete(entry.uri) }
    }

    /** Copies into the app's bin first, then removes from the gallery (consent if needed). */
    private fun delete(u: Uri) {
        io.execute {
            val id = RecycleBin.stash(this, u)
            runOnUiThread {
                if (id == null) {
                    Sheets.alert(this, "Couldn't copy to the bin",
                        message = "Delete it permanently instead?",
                        positive = "Delete") { removeFromGallery(u, null) }
                } else removeFromGallery(u, id)
            }
        }
    }

    private fun removeFromGallery(u: Uri, binId: String?) {
        try {
            contentResolver.delete(u, null, null)
            Toast.makeText(this,
                if (binId != null) "Moved to bin · deleted for good in 6 h" else "Deleted",
                Toast.LENGTH_SHORT).show()
            load()
        } catch (e: SecurityException) {
            try {
                val sender = when {
                    Build.VERSION.SDK_INT >= 30 ->
                        MediaStore.createDeleteRequest(contentResolver, listOf(u)).intentSender
                    e is RecoverableSecurityException -> e.userAction.actionIntent.intentSender
                    else -> null
                }
                if (sender != null) {
                    pendingDeleteUri = u; pendingBinId = binId
                    deleteConsent.launch(IntentSenderRequest.Builder(sender).build())
                } else failDelete(binId)
            } catch (_: Exception) {
                failDelete(binId)
            }
        }
    }

    private fun failDelete(binId: String?) {
        binId?.let { id -> io.execute { RecycleBin.discard(this, id) } }
        Toast.makeText(this, "Can't delete this photo", Toast.LENGTH_SHORT).show()
    }

    private fun formatDuration(ms: Long): String {
        val total = (ms / 1000).coerceAtLeast(0)
        val h = total / 3600; val m = (total % 3600) / 60; val sec = total % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
    }
}
