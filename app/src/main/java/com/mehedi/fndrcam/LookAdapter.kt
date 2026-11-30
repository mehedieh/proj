package com.mehedi.fndrcam

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Color
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

/**
 * Film strip of looks: an "import .cube" card first, then every look with a live preview of the
 * current scene graded through it. Long-press an imported look to remove it.
 */
class LookAdapter(
    private val onPick: (Look) -> Unit,
    private val onImport: () -> Unit,
    private val onLongPress: (Look) -> Unit
) : RecyclerView.Adapter<LookAdapter.Holder>() {

    private var looks: List<Look> = emptyList()
    private var selectedId: String = LutLibrary.DEFAULT_ID
    private val thumbs = HashMap<String, Bitmap>()

    class Holder(v: View) : RecyclerView.ViewHolder(v) {
        val card: View = v.findViewById(R.id.card)
        val thumb: ImageView = v.findViewById(R.id.thumb)
        val plus: View = v.findViewById(R.id.plus)
        val dot: View = v.findViewById(R.id.customDot)
        val name: TextView = v.findViewById(R.id.name)
    }

    @SuppressLint("NotifyDataSetChanged")
    fun setLooks(list: List<Look>, selected: String) {
        looks = list
        selectedId = selected
        notifyDataSetChanged()
    }

    fun select(id: String) {
        val old = positionOf(selectedId)
        selectedId = id
        if (old >= 0) notifyItemChanged(old)
        val now = positionOf(id)
        if (now >= 0) notifyItemChanged(now)
    }

    fun positionOf(id: String): Int {
        val i = looks.indexOfFirst { it.id == id }
        return if (i < 0) -1 else i + 1
    }

    @SuppressLint("NotifyDataSetChanged")
    fun setThumbs(map: Map<String, Bitmap>) {
        thumbs.clear()
        thumbs.putAll(map)
        notifyDataSetChanged()
    }

    override fun getItemCount() = looks.size + 1

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_look, parent, false))

    override fun onBindViewHolder(h: Holder, position: Int) {
        if (position == 0) {
            h.thumb.setImageDrawable(null)
            h.plus.visibility = View.VISIBLE
            h.dot.visibility = View.GONE
            h.name.text = "IMPORT"
            h.name.setTextColor(Color.argb(180, 255, 255, 255))
            h.card.setBackgroundResource(R.drawable.glass_card)
            h.card.setOnClickListener { onImport() }
            h.card.setOnLongClickListener(null)
            h.card.contentDescription = "Import a .cube LUT"
            return
        }
        val look = looks[position - 1]
        val sel = look.id == selectedId
        h.plus.visibility = View.GONE
        h.dot.visibility = if (look.custom) View.VISIBLE else View.GONE
        h.thumb.setImageBitmap(thumbs[look.id])
        h.name.text = look.short
        h.name.setTextColor(if (sel) Color.parseColor("#D71921") else Color.WHITE)
        h.card.setBackgroundResource(if (sel) R.drawable.glass_card_active else R.drawable.glass_card)
        h.card.contentDescription = look.name
        h.card.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            onPick(look)
        }
        h.card.setOnLongClickListener {
            if (look.custom) { onLongPress(look); true } else false
        }
    }
}
