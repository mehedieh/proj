package com.mehedi.fndrcam

import android.content.ContentUris
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.mehedi.fndrcam.databinding.ActivityGalleryBinding

class GalleryActivity : AppCompatActivity() {

    private lateinit var b: ActivityGalleryBinding
    private val items = mutableListOf<Uri>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityGalleryBinding.inflate(layoutInflater)
        setContentView(b.root)
        b.backButton.setOnClickListener { finish() }
        b.grid.layoutManager = GridLayoutManager(this, 3)
        b.grid.adapter = Adapter()
        loadPhotos()
    }

    private fun loadPhotos() {
        items.clear()
        val uri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val proj = arrayOf(MediaStore.Images.Media._ID)
        val sel = "${MediaStore.Images.Media.RELATIVE_PATH} LIKE ?"
        val args = arrayOf("%Pictures/FndrCam%")
        try {
            contentResolver.query(uri, proj, if (Build.VERSION.SDK_INT >= 29) sel else null,
                if (Build.VERSION.SDK_INT >= 29) args else null,
                "${MediaStore.Images.Media.DATE_ADDED} DESC")?.use { cur ->
                val idc = cur.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                while (cur.moveToNext()) items.add(ContentUris.withAppendedId(uri, cur.getLong(idc)))
            }
        } catch (_: Exception) {}
        b.empty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        b.grid.adapter?.notifyDataSetChanged()
    }

    override fun onResume() { super.onResume(); loadPhotos() }

    inner class Adapter : RecyclerView.Adapter<Adapter.VH>() {
        inner class VH(val img: ImageView) : RecyclerView.ViewHolder(img)
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val v = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_photo, parent, false) as ImageView
            return VH(v)
        }
        override fun getItemCount() = items.size
        override fun onBindViewHolder(holder: VH, position: Int) {
            holder.img.setImageURI(items[position])
            holder.img.setOnClickListener {
                startActivity(Intent(this@GalleryActivity, ViewerActivity::class.java)
                    .putExtra("uri", items[position].toString()))
            }
        }
    }
}
