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
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.mehedi.fndrcam.databinding.ActivityGalleryBinding
import java.util.concurrent.Executors

class GalleryActivity : AppCompatActivity() {

    private lateinit var b: ActivityGalleryBinding
    private val items = mutableListOf<Uri>()
    private val io = Executors.newFixedThreadPool(3)
    private val cache = object : LruCache<String, Bitmap>(32 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    private val askPhotos = registerForActivityResult(ActivityResultContracts.RequestPermission()) { load() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityGalleryBinding.inflate(layoutInflater)
        setContentView(b.root)
        b.backButton.setOnClickListener { finish() }
        b.grid.layoutManager = GridLayoutManager(this, 3)
        b.grid.adapter = Adapter()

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
            val list = MediaRepo.photos(this)
            runOnUiThread {
                items.clear()
                items.addAll(list)
                b.empty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
                b.title.text = if (items.isEmpty()) "FILM ROLL" else "FILM ROLL · ${items.size} EXPOSED"
                b.grid.adapter?.notifyDataSetChanged()
            }
        }
    }

    inner class Adapter : RecyclerView.Adapter<Adapter.VH>() {
        inner class VH(val img: ImageView) : RecyclerView.ViewHolder(img)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val v = LayoutInflater.from(parent.context).inflate(R.layout.item_photo, parent, false) as ImageView
            return VH(v)
        }

        override fun getItemCount() = items.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            val uri = items[position]
            val key = uri.toString()
            holder.img.tag = key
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
            holder.img.setOnClickListener {
                startActivity(Intent(this@GalleryActivity, ViewerActivity::class.java).putExtra("uri", key))
            }
        }
    }
}
