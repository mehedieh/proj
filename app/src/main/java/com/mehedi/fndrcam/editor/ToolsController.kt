package com.mehedi.fndrcam.editor

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.RectF
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.mehedi.fndrcam.R
import com.mehedi.fndrcam.editor.local.FRAME_RATIOS
import com.mehedi.fndrcam.editor.local.Frame
import com.mehedi.fndrcam.editor.local.FrameStyle
import com.mehedi.fndrcam.editor.local.LocalOps
import com.mehedi.fndrcam.editor.local.Mask
import com.mehedi.fndrcam.editor.local.MaskRaster
import com.mehedi.fndrcam.editor.local.MaskType
import com.mehedi.fndrcam.editor.local.PixelOps
import com.mehedi.fndrcam.editor.local.Spot
import com.mehedi.fndrcam.editor.local.Stroke
import com.mehedi.fndrcam.editor.ui.EditSlider
import com.mehedi.fndrcam.editor.ui.MatteChip
import com.mehedi.fndrcam.editor.ui.MattePill
import com.mehedi.fndrcam.editor.ui.MatteSegmentedControl
import com.mehedi.fndrcam.editor.ui.MatteSwitch
import com.mehedi.fndrcam.editor.ui.MatteTokens
import com.mehedi.fndrcam.editor.ui.Sheets
import com.mehedi.fndrcam.editor.ui.ToolOverlayView
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * The local tools of the Tools tab: masks, lens blur, retouch, censor and frames. Each has a panel
 * in the sheet and, where it makes sense, handles drawn on the photo ([ToolOverlayView]).
 * All edits go through EditorActivity.setState, so they are undoable and non-destructive.
 */
class ToolsController(private val a: EditorActivity) {

    /** Unavailable buttons stay readable (the old 0.3 alpha was hard to see). */
    private val DIM = 0.55f

    enum class T(val title: String) { MASKS("Masks"), RETOUCH("Retouch"), GRAIN("Grain"), FRAMES("Frames") }

    var active: T? = null
        private set
    private var selMask = -1
    private var selSpot = -1
    private var brushSize = 8f          // % of short side (diameter)
    private var brushErase = false
    private var spotSize = 3f           // % of short side (radius)
    private var showMask = true

    private val L get() = a.state.local
    private val d get() = a.resources.displayMetrics.density
    private val hit get() = 26f * d

    // ---------------------------------------------------------------- lifecycle
    fun open(t: T) {
        active = t
        selSpot = -1
        if (t == T.MASKS && L.masks.none { it.id == selMask }) selMask = L.masks.lastOrNull()?.id ?: -1
        a.overlay.tool = when (t) {
            T.MASKS -> maskTool
            T.RETOUCH -> retouchTool
            T.GRAIN, T.FRAMES -> null
        }
        updateMaskPreview()
        a.showCategory(4)
    }

    /** Leave the tool (back to the list, or another category was chosen). */
    fun close(showList: Boolean = true) {
        active = null
        a.overlay.tool = null
        a.overlay.maskPreview = null
        if (showList) a.showCategory(4)
    }

    /** The edit state changed (undo, history jump, paste): keep selections valid. */
    fun onStateChanged() {
        if (L.masks.none { it.id == selMask }) selMask = L.masks.lastOrNull()?.id ?: -1
        if (selSpot >= L.spots.size) selSpot = -1
        if (active == T.MASKS) updateMaskPreview()
        a.overlay.invalidate()
    }

    private fun commit(local: LocalOps, label: String, finished: Boolean) {
        a.setState(a.state.copy(local = local), label, finished)
        a.overlay.invalidate()
    }

    /** Rebuild the panel in place (keeps the scroll position). */
    private fun refresh() = a.showCategory(4, keepScroll = true)

    // ---------------------------------------------------------------- panel
    fun panel(): View {
        val t = active ?: return View(a)
        val col = a.column()
        col.addView(headerRow(t))
        when (t) {
            T.MASKS -> masksPanel(col)
            T.RETOUCH -> retouchPanel(col)
            T.GRAIN -> grainPanel(col)
            T.FRAMES -> framesPanel(col)
        }
        return ScrollView(a).apply { isVerticalScrollBarEnabled = false; clipToPadding = false; addView(col) }
    }

    private fun headerRow(t: T): View {
        val row = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, a.dp(4), 0, a.dp(4)) }
        row.addView(Sheets.pill(a, R.drawable.ic_e_back, "Tools") { close() }.apply { contentDescription = "Back to tools" })
        row.addView(TextView(a).apply {
            text = t.title; textSize = MatteTokens.TYPE_TITLE; typeface = MatteTokens.typefaceSemiBold(a)
            letterSpacing = MatteTokens.TRACK_TIGHT; includeFontPadding = false
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
            setTextColor(MatteTokens.white(MatteTokens.CONTENT_ALPHA)); gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(Sheets.pill(a, 0, "Done") { close() }.apply { (this as? com.mehedi.fndrcam.editor.ui.MattePill)?.isPrimary = true })
        return row
    }

    private fun hint(col: LinearLayout, text: String) = col.addView(Sheets.body(a, text).apply { setPadding(0, a.dp(6), 0, a.dp(6)) })

    private fun hscroll(vararg views: View): View {
        val r = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        for (v in views) r.addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = a.dp(8) })
        return HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false; addView(r); setPadding(0, a.dp(4), 0, a.dp(4)) }
    }

    /** Binary editor toggle as a matte monochromatic sliding switch (ON = white) with its label above. */
    private fun toggle(text: String, on: Boolean, click: () -> Unit): View {
        val col = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        col.addView(TextView(a).apply {
            this.text = text; textSize = MatteTokens.TYPE_CAPTION
            typeface = MatteTokens.typefaceSemiBold(a)
            letterSpacing = MatteTokens.TRACK_LABEL; includeFontPadding = false
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(0, 0, 0, a.dp(4))
            setTextColor(MatteTokens.white(MatteTokens.CONTENT_ALPHA))
            gravity = Gravity.CENTER
        })
        col.addView(MatteSwitch(a).apply {
            contentDescription = text
            setChecked(on, animate = false)
            onToggle = { click() }
        })
        return col
    }

    private fun fslider(label: String, min: Float, max: Float, def: Float, decimals: Int, value: Float, suffix: String = "",
                        onChange: (Float, Boolean) -> Unit) = EditSlider(a).apply {
        configure(label, "", min, max, def, decimals, suffix)
        setValue(value)
        this.onChange = onChange
    }

    private fun segmented(options: List<String>, sel: Int, onSel: (Int) -> Unit) = MatteSegmentedControl(a).apply {
        setOptions(options, sel); onSelect = onSel
    }

    private fun addFull(col: LinearLayout, v: View) =
        col.addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = a.dp(6) })

    // ================================================================ MASKS
    private fun selectedMask(): Mask? = L.masks.firstOrNull { it.id == selMask }

    private fun updateMask(m: Mask, label: String, finished: Boolean) {
        commit(L.copy(masks = L.masks.map { if (it.id == m.id) m else it }), label, finished)
        if (finished) updateMaskPreview()
    }

    private fun addMask(type: MaskType) {
        val id = (L.masks.maxOfOrNull { it.id } ?: 0) + 1
        val ar = a.fullW.toFloat() / max(1, a.fullH)
        val m = when (type) {
            MaskType.RADIAL -> Mask(id, type, rx = 0.25f, ry = 0.25f * ar)
            MaskType.LINEAR -> Mask(id, type, x0 = 0.5f, y0 = 0.15f, x1 = 0.5f, y1 = 0.55f)
            else -> Mask(id, type)
        }
        selMask = id
        commit(L.copy(masks = L.masks + m), "Mask: ${type.label}", true)
        updateMaskPreview()
        refresh()
        // (no toast: it covered the sliders; each mask type shows its hint in the panel)
    }

    private fun masksPanel(col: LinearLayout) {
        col.addView(a.header("Add mask"))
        col.addView(hscroll(*MaskType.values().map { t -> Sheets.pill(a, R.drawable.ic_e_masks, t.label) { addMask(t) } }.toTypedArray()))
        val masks = L.masks
        if (masks.isEmpty()) {
            hint(col, "Masks change exposure, contrast, saturation and temperature in one part of the photo. Two fingers zoom while a tool is open.")
            return
        }
        col.addView(a.header("Masks"))
        col.addView(hscroll(*masks.mapIndexed { i, m ->
            MatteChip(a).apply {
                text = "${i + 1} · ${m.type.label}"
                isSelected = m.id == selMask
                contentDescription = "Mask ${i + 1}, ${m.type.label}"
                setOnClickListener { selMask = m.id; updateMaskPreview(); refresh() }
            }
        }.toTypedArray()))
        val m = selectedMask() ?: return
        col.addView(hscroll(
            toggle("Overlay", showMask) { showMask = !showMask; updateMaskPreview(); refresh() },
            toggle("Invert", m.invert) { updateMask(m.copy(invert = !m.invert), "Mask: invert", true); refresh() },
            Sheets.pill(a, R.drawable.ic_e_copy, "Duplicate") {
                val id = (L.masks.maxOfOrNull { it.id } ?: 0) + 1
                selMask = id
                commit(L.copy(masks = L.masks + m.copy(id = id)), "Mask: duplicate", true); updateMaskPreview(); refresh()
            },
            Sheets.pill(a, 0, "Delete") {
                commit(L.copy(masks = L.masks.filter { it.id != m.id }), "Mask: delete", true)
                selMask = L.masks.lastOrNull()?.id ?: -1
                updateMaskPreview(); refresh()
            }
        ))
        when (m.type) {
            MaskType.RADIAL -> col.addView(fslider("Feather", 0f, 100f, 50f, 0, m.feather * 100f) { v, done ->
                updateMask(selectedMask()!!.copy(feather = v / 100f), "Mask: feather", done) }).also {
                hint(col, "Drag the circle to move it; drag the side and bottom dots to resize.") }
            MaskType.LINEAR -> hint(col, "Solid line = full effect, dashed line = none. Drag either line or the middle dot.")
            MaskType.BRUSH -> {
                hint(col, "Paint over the area on the photo. Use two fingers to zoom in.")
                addFull(col, segmented(listOf("Paint", "Erase"), if (brushErase) 1 else 0) { brushErase = it == 1 })
                col.addView(fslider("Brush size", 1f, 40f, 8f, 0, brushSize, "%") { v, _ -> brushSize = v })
            }
            MaskType.LUMA -> {
                hint(col, "Selects pixels by brightness (0 = black, 100 = white).")
                col.addView(fslider("From", 0f, 100f, 60f, 0, m.lo * 100f) { v, done -> updateMask(selectedMask()!!.copy(lo = v / 100f), "Mask: range", done) })
                col.addView(fslider("To", 0f, 100f, 100f, 0, m.hi * 100f) { v, done -> updateMask(selectedMask()!!.copy(hi = v / 100f), "Mask: range", done) })
                col.addView(fslider("Softness", 0f, 50f, 15f, 0, m.soft * 100f) { v, done -> updateMask(selectedMask()!!.copy(soft = v / 100f), "Mask: range", done) })
            }
            MaskType.COLOR -> {
                val sw = View(a).apply {
                    background = android.graphics.drawable.GradientDrawable().apply {
                        shape = android.graphics.drawable.GradientDrawable.OVAL
                        setColor(Color.HSVToColor(floatArrayOf(m.hue * 360f, 0.8f, 0.9f)))
                    }
                }
                val r = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                r.addView(sw, LinearLayout.LayoutParams(a.dp(22), a.dp(22)))
                r.addView(Sheets.body(a, "  Tap the photo to pick the colour"))
                col.addView(r)
                col.addView(fslider("Range", 2f, 50f, 8f, 0, m.hueRange * 100f) { v, done -> updateMask(selectedMask()!!.copy(hueRange = v / 100f), "Mask: range", done) })
            }
        }
        col.addView(a.header("Adjust"))
        col.addView(fslider("Exposure", -4f, 4f, 0f, 2, m.exposure, " EV") { v, done -> updateMask(selectedMask()!!.copy(exposure = v), "Mask: exposure", done) })
        col.addView(fslider("Contrast", -100f, 100f, 0f, 0, m.contrast) { v, done -> updateMask(selectedMask()!!.copy(contrast = v), "Mask: contrast", done) })
        col.addView(fslider("Saturation", -100f, 100f, 0f, 0, m.saturation) { v, done -> updateMask(selectedMask()!!.copy(saturation = v), "Mask: saturation", done) })
        col.addView(fslider("Temperature", -100f, 100f, 0f, 0, m.temp) { v, done -> updateMask(selectedMask()!!.copy(temp = v), "Mask: temperature", done) })
    }

    /** Red overlay of the selected mask's weight. */
    fun updateMaskPreview() {
        val m = selectedMask()
        if (active != T.MASKS || m == null || !showMask) { a.overlay.maskPreview = null; return }
        val gen = ++previewGen
        a.work.execute {
            if (gen != previewGen) return@execute   // a newer request is queued: skip this one
            val (px, w, h) = a.mapPixels() ?: return@execute
            val wt = MaskRaster.weight(m, w, h, px)
            val out = IntArray(w * h) { (((wt[it] * 160f).toInt().coerceIn(0, 255)) shl 24) or 0xFF3B30 }
            val bmp = Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
            a.runOnUiThread { if (gen == previewGen && active == T.MASKS) a.overlay.maskPreview = bmp }
        }
    }
    @Volatile private var previewGen = 0

    private val white get() = ToolOverlayView.stroke(a)
    private val dashed get() = ToolOverlayView.stroke(a).apply { pathEffect = DashPathEffect(floatArrayOf(8f * d, 6f * d), 0f) }
    private val handleFill = ToolOverlayView.fill(Color.rgb(0x9A, 0x9A, 0x9A))
    private val activeFill = ToolOverlayView.fill(Color.WHITE)

    private fun handle(c: Canvas, x: Float, y: Float, on: Boolean = false) {
        c.drawCircle(x, y, if (on) 8f * d else 7f * d, if (on) activeFill else handleFill)
        c.drawCircle(x, y, if (on) 8f * d else 7f * d, ToolOverlayView.stroke(a, Color.argb(160, 0, 0, 0), 1f))
    }

    private fun nx(x: Float, img: RectF) = ((x - img.left) / img.width()).coerceIn(0f, 1f)
    private fun ny(y: Float, img: RectF) = ((y - img.top) / img.height()).coerceIn(0f, 1f)

    private val maskTool = object : ToolOverlayView.Tool {
        var mode = 0            // 1 move, 2 rx, 3 ry, 4 p0, 5 p1, 6 mid, 7 brush, 8 pick
        var ox = 0f; var oy = 0f
        var start: Mask? = null
        var live: Mask? = null
        val pts = ArrayList<Float>()

        override fun draw(c: Canvas, img: RectF) {
            val m = live ?: selectedMask() ?: return
            when (m.type) {
                MaskType.RADIAL -> {
                    val cx = img.left + m.cx * img.width(); val cy = img.top + m.cy * img.height()
                    val rx = m.rx * img.width(); val ry = m.ry * img.height()
                    c.drawOval(RectF(cx - rx, cy - ry, cx + rx, cy + ry), white)
                    val k = 1f - m.feather * 0.95f
                    c.drawOval(RectF(cx - rx * k, cy - ry * k, cx + rx * k, cy + ry * k), dashed)
                    handle(c, cx, cy, true); handle(c, cx + rx, cy); handle(c, cx, cy + ry)
                }
                MaskType.LINEAR -> {
                    val p0x = img.left + m.x0 * img.width(); val p0y = img.top + m.y0 * img.height()
                    val p1x = img.left + m.x1 * img.width(); val p1y = img.top + m.y1 * img.height()
                    val dx = p1x - p0x; val dy = p1y - p0y
                    val len = max(1f, hypot(dx, dy)); val px = -dy / len; val py = dx / len
                    val ext = hypot(img.width(), img.height())
                    c.save(); c.clipRect(img)
                    c.drawLine(p0x - px * ext, p0y - py * ext, p0x + px * ext, p0y + py * ext, white)
                    c.drawLine(p1x - px * ext, p1y - py * ext, p1x + px * ext, p1y + py * ext, dashed)
                    c.restore()
                    handle(c, p0x, p0y); handle(c, p1x, p1y); handle(c, (p0x + p1x) / 2, (p0y + p1y) / 2, true)
                }
                MaskType.BRUSH -> if (pts.size >= 2) {
                    val r = brushSize / 100f * min(img.width(), img.height()) / 2f
                    val lx = img.left + pts[pts.size - 2] * img.width(); val ly = img.top + pts[pts.size - 1] * img.height()
                    c.drawCircle(lx, ly, r, white)
                    val p = android.graphics.Path()
                    for (i in pts.indices step 2) {
                        val x = img.left + pts[i] * img.width(); val y = img.top + pts[i + 1] * img.height()
                        if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
                    }
                    c.drawPath(p, ToolOverlayView.stroke(a, if (brushErase) Color.argb(160, 255, 255, 255) else Color.argb(160, 255, 59, 48), r * 2f / d))
                }
                else -> {}
            }
        }

        override fun down(x: Float, y: Float, img: RectF): Boolean {
            val m = selectedMask() ?: return false
            start = m; live = null; mode = 0
            when (m.type) {
                MaskType.RADIAL -> {
                    val cx = img.left + m.cx * img.width(); val cy = img.top + m.cy * img.height()
                    val rx = m.rx * img.width(); val ry = m.ry * img.height()
                    mode = when {
                        hypot(x - (cx + rx), y - cy) < hit -> 2
                        hypot(x - cx, y - (cy + ry)) < hit -> 3
                        hypot((x - cx) / max(1f, rx), (y - cy) / max(1f, ry)) < 1f || hypot(x - cx, y - cy) < hit -> 1
                        else -> 0
                    }
                    ox = x - cx; oy = y - cy
                }
                MaskType.LINEAR -> {
                    val p0x = img.left + m.x0 * img.width(); val p0y = img.top + m.y0 * img.height()
                    val p1x = img.left + m.x1 * img.width(); val p1y = img.top + m.y1 * img.height()
                    mode = when {
                        hypot(x - p0x, y - p0y) < hit -> 4
                        hypot(x - p1x, y - p1y) < hit -> 5
                        hypot(x - (p0x + p1x) / 2, y - (p0y + p1y) / 2) < hit * 1.4f -> 6
                        else -> 0
                    }
                    ox = x; oy = y
                }
                MaskType.BRUSH -> { mode = 7; pts.clear(); pts.add(nx(x, img)); pts.add(ny(y, img)) }
                MaskType.COLOR -> mode = 8
                MaskType.LUMA -> mode = 0
            }
            return mode != 0
        }

        override fun move(x: Float, y: Float, img: RectF) {
            val m = start ?: return
            val n = when (mode) {
                1 -> m.copy(cx = nx(x - ox, img), cy = ny(y - oy, img))
                2 -> m.copy(rx = max(0.02f, abs(x - (img.left + m.cx * img.width())) / img.width()))
                3 -> m.copy(ry = max(0.02f, abs(y - (img.top + m.cy * img.height())) / img.height()))
                4 -> m.copy(x0 = nx(x, img), y0 = ny(y, img))
                5 -> m.copy(x1 = nx(x, img), y1 = ny(y, img))
                6 -> {
                    val ddx = (x - ox) / img.width(); val ddy = (y - oy) / img.height()
                    m.copy(x0 = m.x0 + ddx, y0 = m.y0 + ddy, x1 = m.x1 + ddx, y1 = m.y1 + ddy)
                }
                7 -> { pts.add(nx(x, img)); pts.add(ny(y, img)); null }
                else -> null
            }
            if (n != null) { live = n; updateMask(n, "Mask: move", false) }
        }

        override fun up(x: Float, y: Float, img: RectF) {
            val m = start ?: return
            when (mode) {
                7 -> {
                    val s = Stroke(brushSize / 100f, brushErase, pts.toList())
                    pts.clear()
                    updateMask(m.copy(strokes = m.strokes + s), if (brushErase) "Mask: erase" else "Mask: paint", true)
                }
                8 -> {
                    val hsv = FloatArray(3)
                    Color.colorToHSV(a.samplePixel(nx(x, img), ny(y, img)), hsv)
                    updateMask(m.copy(hue = hsv[0] / 360f), "Mask: pick colour", true)
                    refresh()
                }
                else -> live?.let { updateMask(it, "Mask: ${m.type.label.lowercase()}", true) }
            }
            live = null; start = null; mode = 0
        }

        override fun cancel() {
            start?.let { if (mode in 1..6) updateMask(it, "Mask", false) }
            pts.clear(); live = null; start = null; mode = 0
        }
    }

    // ================================================================ RETOUCH
    private fun retouchPanel(col: LinearLayout) {
        hint(col, "Tap a spot or brush over it to heal it with nearby texture. Tap a healed spot to select it, then drag its dashed source circle to pick a different source.")
        col.addView(fslider("Brush size", 0.5f, 10f, 3f, 1, spotSize, "%") { v, _ -> spotSize = v })
        val n = L.spots.size
        col.addView(hscroll(
            Sheets.pill(a, R.drawable.ic_e_undo, "Undo last") {
                if (n > 0) { commit(L.copy(spots = L.spots.dropLast(1)), "Retouch: undo", true); selSpot = -1; refresh() }
            }.apply { alpha = if (n > 0) 1f else DIM },
            Sheets.pill(a, 0, "Delete selected") {
                if (selSpot in L.spots.indices) { commit(L.copy(spots = L.spots.filterIndexed { i, _ -> i != selSpot }), "Retouch: delete", true); selSpot = -1; refresh() }
            }.apply { alpha = if (selSpot >= 0) 1f else DIM },
            Sheets.pill(a, 0, "Clear all") {
                if (n > 0) { commit(L.copy(spots = emptyList()), "Retouch: clear", true); selSpot = -1; refresh() }
            }.apply { alpha = if (n > 0) 1f else DIM }
        ))
        hint(col, if (n == 0) "No spots yet." else "$n spot${if (n == 1) "" else "s"} healed.")
    }

    private val retouchTool = object : ToolOverlayView.Tool {
        var mode = 0     // 1 new stroke, 2 drag source, 3 maybe-select
        val pts = ArrayList<Float>()
        var moveSrc: Spot? = null
        var downX = 0f; var downY = 0f

        private fun rpx(s: Spot, img: RectF) = s.r * min(img.width(), img.height())

        override fun draw(c: Canvas, img: RectF) {
            val faint = ToolOverlayView.stroke(a, Color.argb(150, 255, 255, 255), 1.2f)
            for ((i, s0) in L.spots.withIndex()) {
                val s = if (i == selSpot) moveSrc ?: s0 else s0
                val x = img.left + s.x * img.width(); val y = img.top + s.y * img.height(); val r = rpx(s, img)
                c.drawCircle(x, y, r, if (i == selSpot) white else faint)
                if (i == selSpot) {
                    val sx = img.left + s.sx * img.width(); val sy = img.top + s.sy * img.height()
                    c.drawCircle(sx, sy, r, dashed); c.drawLine(x, y, sx, sy, dashed); handle(c, sx, sy, true)
                }
            }
            if (mode == 1 && pts.size >= 2) {
                val r = spotSize / 100f * min(img.width(), img.height())
                for (i in pts.indices step 2) c.drawCircle(img.left + pts[i] * img.width(), img.top + pts[i + 1] * img.height(), r, white)
            }
        }

        override fun down(x: Float, y: Float, img: RectF): Boolean {
            downX = x; downY = y; pts.clear(); moveSrc = null
            L.spots.getOrNull(selSpot)?.let { s ->
                val sx = img.left + s.sx * img.width(); val sy = img.top + s.sy * img.height()
                if (hypot(x - sx, y - sy) < max(rpx(s, img), hit)) { mode = 2; moveSrc = s; return true }
            }
            val idx = L.spots.indexOfLast { s -> hypot(x - (img.left + s.x * img.width()), y - (img.top + s.y * img.height())) < max(rpx(s, img), hit * 0.6f) }
            if (idx >= 0) { mode = 3; selSpot = idx; return true }
            mode = 1; pts.add(nx(x, img)); pts.add(ny(y, img))
            return true
        }

        override fun move(x: Float, y: Float, img: RectF) {
            when (mode) {
                2 -> moveSrc = moveSrc?.copy(sx = nx(x, img), sy = ny(y, img))
                1 -> {
                    // new dabs one radius apart along the brush path
                    val r = spotSize / 100f * min(img.width(), img.height())
                    val lx = img.left + pts[pts.size - 2] * img.width(); val ly = img.top + pts[pts.size - 1] * img.height()
                    if (hypot(x - lx, y - ly) >= r) { pts.add(nx(x, img)); pts.add(ny(y, img)) }
                }
                3 -> if (hypot(x - downX, y - downY) > hit) { mode = 0 }
            }
            a.overlay.invalidate()
        }

        override fun up(x: Float, y: Float, img: RectF) {
            when (mode) {
                2 -> moveSrc?.let { s -> commit(L.copy(spots = L.spots.mapIndexed { i, o -> if (i == selSpot) s else o }), "Retouch: source", true) }
                3 -> refresh()
                1 -> {
                    val centers = pts.toList(); pts.clear()
                    val r = spotSize / 100f
                    a.work.execute {
                        val (px, w, h) = a.proxyPixels() ?: return@execute
                        val newSpots = (centers.indices step 2).map { i ->
                            val (sx, sy) = PixelOps.autoSource(px, w, h, centers[i], centers[i + 1], r)
                            Spot(centers[i], centers[i + 1], r, sx, sy)
                        }
                        a.runOnUiThread {
                            selSpot = L.spots.size + newSpots.size - 1
                            commit(L.copy(spots = L.spots + newSpots), "Retouch", true)
                            refresh()
                        }
                    }
                }
            }
            mode = 0; moveSrc = null
        }

        override fun cancel() { mode = 0; pts.clear(); moveSrc = null }
    }

    // ================================================================ GRAIN
    /** Film grain looks: amount / size / roughness (same values as Effects → Grain). */
    private val grainPresets = listOf(
        Triple("Off", 0f, Pair(25f, 50f)),
        Triple("Fine 100", 12f, Pair(15f, 35f)),
        Triple("Classic 400", 25f, Pair(30f, 50f)),
        Triple("Push 1600", 45f, Pair(45f, 70f)),
        Triple("Super 8", 60f, Pair(70f, 80f))
    )

    private fun grainPanel(col: LinearLayout) {
        val st = a.state
        col.addView(a.header("Film grain"))
        col.addView(hscroll(*grainPresets.map { (name, amt, sr) ->
            MatteChip(a).apply {
                text = name
                isSelected = st[P.GRAIN] == amt && (amt == 0f || (st[P.GRAIN_SIZE] == sr.first && st[P.GRAIN_ROUGH] == sr.second))
                setOnClickListener {
                    a.replaceState(a.state.with(P.GRAIN, amt).with(P.GRAIN_SIZE, sr.first).with(P.GRAIN_ROUGH, sr.second), "Grain: $name")
                }
            }
        }.toTypedArray()))
        col.addView(a.slider(P.GRAIN, "", "Amount"))
        col.addView(a.slider(P.GRAIN_SIZE, "", "Size"))
        col.addView(a.slider(P.GRAIN_ROUGH, "", "Roughness"))
        hint(col, "Grain is drawn at the photo's own resolution, so it looks the same in the export. Hold the photo to compare with the original.")
    }

    // ================================================================ FRAMES
    private fun framesPanel(col: LinearLayout) {
        val f = L.frame
        col.addView(a.header("Style"))
        col.addView(hscroll(*FrameStyle.values().map { st ->
            MatteChip(a).apply {
                text = st.label; isSelected = f.style == st
                setOnClickListener { commit(L.copy(frame = L.frame.copy(style = st)), "Frame: ${st.label}", true); refresh() }
            }
        }.toTypedArray()))
        if (f.style != FrameStyle.NONE) col.addView(fslider("Border", 0f, 20f, 5f, 1, f.width * 100f, "%") { v, done ->
            commit(L.copy(frame = L.frame.copy(width = v / 100f)), "Frame: border", done) })
        col.addView(a.header("Canvas"))
        col.addView(hscroll(*FRAME_RATIOS.mapIndexed { i, (label, _) ->
            MatteChip(a).apply {
                text = label; isSelected = f.ratio == i
                setOnClickListener { commit(L.copy(frame = L.frame.copy(ratio = i)), "Frame: $label", true); refresh() }
            }
        }.toTypedArray()))
        hint(col, "The frame is added around the exported photo; the photo itself is not cropped.")
        if (f.on) col.addView(Sheets.pill(a, R.drawable.ic_e_undo, "Remove frame") {
            commit(L.copy(frame = Frame()), "Frame: remove", true); refresh()
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = a.dp(6) })
    }
}
