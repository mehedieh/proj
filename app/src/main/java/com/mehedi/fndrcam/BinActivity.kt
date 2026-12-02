package com.mehedi.fndrcam

import android.annotation.SuppressLint
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.mehedi.fndrcam.databinding.ActivityBinBinding
import java.util.concurrent.Executors

/** Recycle bin: photos deleted from the roll, each with the time left before it's gone for good. */
class BinActivity : AppCompatActivity() {

    private lateinit var b: ActivityBinBinding
    private val io = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())
    private var items = listOf<RecycleBin.Entry>()

    /** Countdowns tick once a minute; expired items drop out. */
    private val tick = object : Runnable {
        override fun run() { refresh(); ui.postDelayed(this, 30_000) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityBinBinding.inflate(layoutInflater)
        setContentView(b.root)
        SystemBars.fit(this, b.root)
        b.backButton.setOnClickListener { finish() }
        b.grid.layoutManager = GridLayoutManager(this, 3)
        b.grid.adapter = Adapter()
        b.emptyButton.setOnClickListener {
            if (items.isEmpty()) return@setOnClickListener
            AlertDialog.Builder(this)
                .setTitle("Empty the bin?")
                .setMessage("${items.size} photo${if (items.size == 1) "" else "s"} will be deleted for good. This can't be undone.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Delete forever") { _, _ ->
                    io.execute { RecycleBin.empty(this); runOnUiThread { refresh(); toast("Bin emptied") } }
                }.show()
        }
    }

    override fun onResume() { super.onResume(); ui.post(tick) }
    override fun onPause() { ui.removeCallbacks(tick); super.onPause() }
    override fun onDestroy() { io.shutdownNow(); super.onDestroy() }

    @SuppressLint("NotifyDataSetChanged")
    private fun refresh() {
        io.execute {
            val list = RecycleBin.list(this)
            runOnUiThread {
                items = list
                b.empty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
                b.emptyButton.isEnabled = list.isNotEmpty()
                b.emptyButton.alpha = if (list.isEmpty()) 0.4f else 1f
                b.title.text = if (list.isEmpty()) "BIN" else "BIN · ${list.size}"
                b.grid.adapter?.notifyDataSetChanged()
            }
        }
    }

    private fun open(e: RecycleBin.Entry) {
        AlertDialog.Builder(this)
            .setTitle(e.name)
            .setMessage("Deleted for good in ${RecycleBin.label(e.remaining())}.")
            .setNeutralButton("Cancel", null)
            .setNegativeButton("Delete forever") { _, _ ->
                io.execute { RecycleBin.deleteForever(this, e.id); runOnUiThread { refresh() } }
            }
            .setPositiveButton("Restore") { _, _ ->
                io.execute {
                    val uri = RecycleBin.restore(this, e.id)
                    runOnUiThread {
                        toast(if (uri != null) "Restored to the roll" else "Couldn't restore this photo")
                        refresh()
                    }
                }
            }.show()
    }

    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_SHORT).show()

    inner class Adapter : RecyclerView.Adapter<Adapter.VH>() {
        inner class VH(val box: FrameLayout, val img: ImageView, val time: TextView) : RecyclerView.ViewHolder(box)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val d = resources.displayMetrics.density
            val box = FrameLayout(parent.context)
            val side = parent.width / 3
            box.layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, if (side > 0) side else (120 * d).toInt())
            box.setPadding((2 * d).toInt(), (2 * d).toInt(), (2 * d).toInt(), (2 * d).toInt())
            val img = ImageView(parent.context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundColor(Color.rgb(17, 17, 17))
                alpha = 0.75f
            }
            box.addView(img, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            val t = TextView(parent.context).apply {
                textSize = 10f
                typeface = android.graphics.Typeface.MONOSPACE
                setTextColor(Color.WHITE)
                setBackgroundResource(R.drawable.timer_chip)
                setPadding((7 * d).toInt(), (3 * d).toInt(), (7 * d).toInt(), (3 * d).toInt())
            }
            box.addView(t, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.START).apply { leftMargin = (6 * d).toInt(); bottomMargin = (6 * d).toInt() })
            return VH(box, img, t)
        }

        override fun getItemCount() = items.size

        override fun onBindViewHolder(h: VH, position: Int) {
            val e = items[position]
            val left = e.remaining()
            h.time.text = RecycleBin.label(left) + " left"
            h.time.setTextColor(if (left < 30 * 60_000L) Color.parseColor("#FF6B6B") else Color.WHITE)
            h.box.contentDescription = "${e.name}, deleted for good in ${RecycleBin.label(left)}. Tap to restore."
            h.img.tag = e.id
            h.img.setImageDrawable(null)
            io.execute {
                val bmp = try { BitmapFactory.decodeFile(RecycleBin.thumb(this@BinActivity, e.id).absolutePath) } catch (x: Exception) { null }
                if (bmp != null) h.img.post { if (h.img.tag == e.id) h.img.setImageBitmap(bmp) }
            }
            h.box.setOnClickListener { open(e) }
        }
    }
}
