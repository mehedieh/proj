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
 * Recipe strip: an "import .cube" card first, then every recipe as a card with a live preview of
 * the current scene and a coloured name label. Tap a card to use it, tap the selected card again
 * to edit it, long-press an imported LUT to remove it.
 */
class LookAdapter(
    private val onPick: (Look) -> Unit,
    private val onEdit: (Look) -> Unit,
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
        val selection: View = v.findViewById(R.id.selection)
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

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_look, parent, false)
        v.clipToOutline = true // round the thumbnail and label with the card
        return Holder(v)
    }

    override fun onBindViewHolder(h: Holder, position: Int) {
        if (position == 0) {
            h.thumb.setImageDrawable(null)
            h.plus.visibility = View.VISIBLE
            h.dot.visibility = View.GONE
            h.selection.visibility = View.GONE
            h.name.text = "+ LUT"
            h.name.setBackgroundColor(Color.TRANSPARENT)
            h.name.setTextColor(Color.argb(200, 237, 234, 228))
            h.card.setOnClickListener { onImport() }
            h.card.setOnLongClickListener(null)
            h.card.contentDescription = "Import a .cube LUT"
            return
        }
        val look = looks[position - 1]
        val sel = look.id == selectedId
        h.plus.visibility = View.GONE
        h.dot.visibility = if (look.custom) View.VISIBLE else View.GONE
        h.selection.visibility = if (sel) View.VISIBLE else View.GONE
        h.thumb.setImageBitmap(thumbs[look.id])
        h.name.text = look.short
        h.name.setBackgroundColor(Color.TRANSPARENT)
        h.name.setTextColor(if (sel) Color.parseColor("#E9CE8C") else Color.parseColor("#EDEAE4"))
        h.card.contentDescription = look.name
        h.card.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            if (look.id == selectedId) onEdit(look) else onPick(look)
        }
        h.card.setOnLongClickListener {
            if (look.custom) { onLongPress(look); true } else false
        }
    }
}
