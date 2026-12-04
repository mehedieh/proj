package com.mehedi.fndrcam.editor

import android.graphics.Bitmap
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import com.mehedi.fndrcam.Look
import com.mehedi.fndrcam.LutLibrary
import com.mehedi.fndrcam.LutTable
import com.mehedi.fndrcam.R
import com.mehedi.fndrcam.editor.ui.MatteDrawable
import com.mehedi.fndrcam.editor.ui.MattePill
import com.mehedi.fndrcam.editor.ui.MatteSegmentedControl
import com.mehedi.fndrcam.editor.ui.MatteTokens
import com.mehedi.fndrcam.editor.ui.Sheets

/**
 * Looks panel: Profiles (colour looks: built-in, Ember Procession, imported .cube) with an inline
 * 0–120 % intensity, Presets (saved edit recipes, Ember Procession built in) and None.
 * Must be constructed in onCreate (it registers activity-result launchers).
 */
class LooksPanel(private val a: EditorActivity) {

    /** 0 = Profiles, 1 = Presets, 2 = None */
    var mode = 0
        private set

    private val thumbs = HashMap<String, Bitmap>()
    private var thumbBase: Bitmap? = null
    private var root: LinearLayout? = null

    /** Several .cube files can be picked at once; the last one imported is applied. */
    private val importCube = a.registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
        if (uris.isNotEmpty()) a.io.execute {
            var last: com.mehedi.fndrcam.Look? = null
            var added = 0
            val failed = ArrayList<String>()
            for (uri in uris) {
                try {
                    last = LutLibrary.importCube(a, uri); added++
                } catch (e: Throwable) {
                    failed.add(LutLibrary.queryName(a, uri) ?: "a file")
                }
            }
            a.looks = LutLibrary.all(a)
            val look = last
            a.runOnUiThread {
                if (look != null) a.replaceState(a.state.copy(lookId = look.id), "Look: ${look.name}")
                a.toast(when {
                    failed.isEmpty() -> if (added == 1 && look != null) "Imported ${look.name}" else "Imported $added LUTs"
                    added == 0 -> "Couldn't read " + failed.take(3).joinToString(", ")
                    else -> "Imported $added, couldn't read " + failed.take(3).joinToString(", ")
                })
            }
        }
    }

    private var exportLook: Look? = null
    private val exportCube = a.registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri: Uri? ->
        val look = exportLook
        if (uri != null && look?.source != null) a.io.execute {
            try {
                val table = LutTable.load(a, look.source)
                val px = IntArray(1)
                val text = CubeParser.write(look.name, 33) { r, g, b, out ->
                    px[0] = (0xFF shl 24) or (q(r) shl 16) or (q(g) shl 8) or q(b)
                    table.apply(px, 1, 1f)
                    out[0] = ((px[0] shr 16) and 0xFF) / 255f
                    out[1] = ((px[0] shr 8) and 0xFF) / 255f
                    out[2] = (px[0] and 0xFF) / 255f
                }
                a.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) }
                a.runOnUiThread { a.toast("Exported ${look.name}.cube") }
            } catch (e: Exception) {
                a.runOnUiThread { a.toast("Export failed") }
            }
        }
    }

    private fun q(v: Float) = (v * 255f + 0.5f).toInt().coerceIn(0, 255)

    fun build(): View {
        val col = a.column()
        root = col
        val seg = MatteSegmentedControl(a)
        if (a.state.lookId == null && mode == 0 && a.state.isIdentity) mode = 0
        seg.setOptions(listOf("Profiles", "Presets", "None"), mode)
        seg.onSelect = { i ->
            if (i == 2) {
                a.replaceState(a.state.copy(lookId = null), "Look: none")
                mode = 0
            } else {
                mode = i
                a.showCategory(3)
            }
        }
        col.addView(seg, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = a.dp(6) })
        if (mode == 1) buildPresets(col) else buildProfiles(col)
        return ScrollView(a).apply { isVerticalScrollBarEnabled = false; addView(col) }
    }

    // ---------- Profiles ----------
    private fun buildProfiles(col: LinearLayout) {
        val favs = a.store.favoriteLooks()
        val looks = a.looks.filter { it.source != null }
        val ordered = looks.filter { it.id in favs } + looks.filter { it.id !in favs }

        val current = a.state.lookId
        if (current != null) {
            col.addView(a.slider(P.LOOK_AMOUNT, "", "Intensity"))
        }

        val strip = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, a.dp(10), 0, a.dp(4)) }
        for (look in ordered) strip.addView(card(look, look.id == current, look.id in favs))
        col.addView(HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false; addView(strip) })
        col.addView(Sheets.body(a, "Tap to apply · long-press to favourite, export or delete").apply { setPadding(0, a.dp(4), 0, a.dp(8)) })

        val row = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(Sheets.pill(a, R.drawable.ic_e_looks, "Import .cube") {
            importCube.launch(arrayOf("*/*"))
        })
        row.addView(View(a), LinearLayout.LayoutParams(a.dp(8), 1))
        row.addView(Sheets.pill(a, R.drawable.ic_e_star, "Save edit as filter") { saveAsFilter() })
        row.addView(View(a), LinearLayout.LayoutParams(a.dp(8), 1))
        val autoId = a.store.exportPrefs().getString("autoLook", null)
        val auto = MattePill(a).apply {
            set(0, if (autoId != null && autoId == current) "Auto-apply: on" else "Auto-apply to new photos", null)
            isSelected = autoId != null && autoId == current
            setOnClickListener {
                val on = autoId != null && autoId == current
                val e = a.store.exportPrefs().edit()
                if (on || current == null) e.remove("autoLook") else e.putString("autoLook", current)
                e.apply()
                a.toast(if (on || current == null) "Auto-apply off" else "New photos open with this look")
                a.showCategory(3)
            }
        }
        row.addView(auto)
        col.addView(HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false; addView(row) })
    }

    /**
     * Turns the current edit (look + light + colour, incl. RAW / DNG photos) into a reusable filter
     * that shows up in Profiles for every photo. Sharpening, grain, vignette and masks are not part
     * of a filter (they depend on position); save a preset to keep those too.
     */
    fun saveAsFilter() {
        val input = EditText(a).apply { hint = "Filter name"; setSingleLine() }
        AlertDialog.Builder(a).setTitle("Save edit as filter")
            .setMessage("Colour and tone become a filter you can use on any photo. Sharpening, grain, vignette and masks aren't included (use a preset for those).")
            .setView(input)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                val name = input.text.toString().trim().ifEmpty { "My filter" }
                val st = a.state
                val src = a.looks.firstOrNull { it.id == st.lookId }?.source
                a.toast("Saving filter…")
                a.io.execute {
                    try {
                        val lut = src?.let { LutLibrary.open(a, it).use { s -> android.graphics.BitmapFactory.decodeStream(s) } }
                        val baked = com.mehedi.fndrcam.editor.gl.Exporter(a).bakeFilter(st, lut)
                        lut?.recycle()
                        val look = LutLibrary.saveLook(a, name, baked)
                        baked.recycle()
                        a.looks = LutLibrary.all(a)
                        a.runOnUiThread {
                            a.toast("Saved filter ${look.name} · find it in Profiles")
                            if (a.currentCategory == 3) a.showCategory(3)
                        }
                    } catch (e: Exception) {
                        a.runOnUiThread { a.toast("Couldn't save the filter") }
                    }
                }
            }.show()
    }

    private fun card(look: Look, selected: Boolean, fav: Boolean): View {
        val size = a.dp(76)
        val box = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(a.dp(4), a.dp(4), a.dp(4), a.dp(6))
            background = MatteDrawable(a, MatteDrawable.ROUNDED).apply { selectedFill = selected }
            contentDescription = look.name + (if (selected) ", applied" else "") + (if (fav) ", favourite" else "")
            isClickable = true
            setOnClickListener {
                if (!selected) a.replaceState(a.state.copy(lookId = look.id), "Look: ${look.name}")
            }
            setOnLongClickListener { lookMenu(look, fav); true }
        }
        val img = ImageView(a).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            clipToOutline = true
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, a.dp(12).toFloat()) }
            }
            thumbs[look.id]?.let { setImageBitmap(it) } ?: run { setBackgroundColor(look.color); loadThumb(look, this) }
        }
        box.addView(img, LinearLayout.LayoutParams(size, size))
        box.addView(TextView(a).apply {
            text = (if (fav) "★ " else "") + look.short
            textSize = MatteTokens.TYPE_CAPTION
            typeface = MatteTokens.typefaceMedium
            maxLines = 1
            setTextColor(if (selected) MatteTokens.ink(0.9f) else MatteTokens.white(MatteTokens.CONTENT_ALPHA))
            setPadding(0, a.dp(4), 0, 0)
        })
        return box.also {
            it.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = a.dp(8) }
        }
    }

    /** Small preview of the photo through each look, made on the CPU from a 128 px proxy. */
    private fun loadThumb(look: Look, into: ImageView) {
        val proxy = a.proxy ?: return
        val src = look.source ?: return
        a.io.execute {
            try {
                val base = synchronized(this) {
                    thumbBase ?: run {
                        val s = 128f / maxOf(proxy.width, proxy.height)
                        Bitmap.createScaledBitmap(proxy, maxOf(1, (proxy.width * s * 1.4f).toInt()), maxOf(1, (proxy.height * s * 1.4f).toInt()), true)
                    }.also { thumbBase = it }
                }
                val px = IntArray(base.width * base.height)
                base.getPixels(px, 0, base.width, 0, 0, base.width, base.height)
                LutTable.load(a, src).apply(px, px.size, 1f)
                val out = Bitmap.createBitmap(px, base.width, base.height, Bitmap.Config.ARGB_8888)
                a.runOnUiThread { thumbs[look.id] = out; into.setImageBitmap(out) }
            } catch (e: Exception) {}
        }
    }

    private fun lookMenu(look: Look, fav: Boolean) {
        val items = ArrayList<Pair<String, () -> Unit>>()
        items.add((if (fav) "Remove from favourites" else "Add to favourites") to {
            a.store.setFavoriteLook(look.id, !fav); a.showCategory(3)
        })
        items.add("Export as .cube" to {
            exportLook = look
            exportCube.launch(look.name.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_') + ".cube")
        })
        if (look.custom) items.add("Delete" to {
            AlertDialog.Builder(a).setTitle("Delete ${look.name}?")
                .setMessage("Photos that use it will show without this look.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Delete") { _, _ ->
                    LutLibrary.delete(a, look)
                    a.looks = LutLibrary.all(a)
                    if (a.state.lookId == look.id) a.replaceState(a.state.copy(lookId = null), "Look: none") else a.showCategory(3)
                }.show()
        })
        AlertDialog.Builder(a).setTitle(look.name)
            .setItems(items.map { it.first }.toTypedArray()) { _, i -> items[i].second() }
            .show()
    }

    // ---------- Presets ----------
    private fun buildPresets(col: LinearLayout) {
        val list = a.store.presets()
        val ordered = list.filter { it.favorite } + list.filter { !it.favorite }
        col.addView(a.header("Presets"))
        for (p in ordered) {
            val row = LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = a.dp(52)
                isClickable = true
                contentDescription = "Preset ${p.name}" + if (p.favorite) ", favourite" else ""
                setOnClickListener {
                    a.replaceState(a.state.applyGroups(p.state, p.groups), "Preset: ${p.name}")
                    a.toast("Applied ${p.name}")
                }
                setOnLongClickListener { presetMenu(p, list); true }
            }
            val star = ImageView(a).apply {
                setImageResource(if (p.favorite) R.drawable.ic_e_star_filled else R.drawable.ic_e_star)
                imageTintList = android.content.res.ColorStateList.valueOf(if (p.favorite) MatteTokens.accent else MatteTokens.white(0.5f))
                contentDescription = if (p.favorite) "Unfavourite" else "Favourite"
                setPadding(a.dp(12), a.dp(12), a.dp(12), a.dp(12))
                setOnClickListener {
                    a.store.savePresets(list.map { if (it.id == p.id) it.copy(favorite = !it.favorite) else it })
                    a.showCategory(3)
                }
            }
            row.addView(star, LinearLayout.LayoutParams(a.dp(48), a.dp(48)))
            val t = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
            t.addView(TextView(a).apply {
                text = p.name; textSize = MatteTokens.TYPE_BODY + 1; typeface = MatteTokens.typefaceMedium
                setTextColor(MatteTokens.white(MatteTokens.CONTENT_ALPHA))
            })
            t.addView(Sheets.body(a, (if (p.builtIn) "Built in · " else "") + p.groups.joinToString(", ") { it.label }))
            row.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            col.addView(row)
        }
        col.addView(Sheets.body(a, "Long-press a preset to rename, move or delete it").apply { setPadding(0, a.dp(6), 0, a.dp(8)) })
        col.addView(Sheets.pill(a, R.drawable.ic_e_star, "Save current edit as preset") { savePreset(list) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    /** Switches to Presets and asks for a name for the current edit. */
    fun openPresets() {
        mode = 1
        a.showCategory(3)
        savePreset(a.store.presets())
    }

    private fun savePreset(list: List<Preset>) {
        val input = EditText(a).apply { hint = "Preset name"; setSingleLine() }
        AlertDialog.Builder(a).setTitle("Save preset").setView(input)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Next") { _, _ ->
                val name = input.text.toString().trim().ifEmpty { "Preset ${list.size + 1}" }
                a.pickGroups("Include which edits?") { groups ->
                    if (groups.isEmpty()) return@pickGroups
                    val p = Preset("preset:" + System.currentTimeMillis(), name, a.state.onlyGroups(groups), groups)
                    a.store.savePresets(list + p)
                    a.toast("Saved $name")
                    a.showCategory(3)
                }
            }.show()
    }

    private fun presetMenu(p: Preset, list: List<Preset>) {
        val items = ArrayList<Pair<String, () -> Unit>>()
        val i = list.indexOfFirst { it.id == p.id }
        if (i > 0) items.add("Move up" to { a.store.savePresets(list.toMutableList().apply { add(i - 1, removeAt(i)) }); a.showCategory(3) })
        if (i < list.size - 1) items.add("Move down" to { a.store.savePresets(list.toMutableList().apply { add(i + 1, removeAt(i)) }); a.showCategory(3) })
        if (!p.builtIn) {
            items.add("Rename" to {
                val input = EditText(a).apply { setText(p.name); setSingleLine() }
                AlertDialog.Builder(a).setTitle("Rename").setView(input).setNegativeButton("Cancel", null)
                    .setPositiveButton("OK") { _, _ ->
                        val n = input.text.toString().trim()
                        if (n.isNotEmpty()) { a.store.savePresets(list.map { if (it.id == p.id) it.copy(name = n) else it }); a.showCategory(3) }
                    }.show()
            })
            items.add("Delete" to { a.store.savePresets(list.filter { it.id != p.id }); a.showCategory(3) })
        }
        if (items.isEmpty()) return
        AlertDialog.Builder(a).setTitle(p.name).setItems(items.map { it.first }.toTypedArray()) { _, k -> items[k].second() }.show()
    }
}
