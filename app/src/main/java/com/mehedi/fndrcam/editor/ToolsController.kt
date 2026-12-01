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
import com.mehedi.fndrcam.editor.local.Censor
import com.mehedi.fndrcam.editor.local.CensorStyle
import com.mehedi.fndrcam.editor.local.FRAME_RATIOS
import com.mehedi.fndrcam.editor.local.Frame
import com.mehedi.fndrcam.editor.local.FrameStyle
import com.mehedi.fndrcam.editor.local.LensBlur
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

    enum class T(val title: String) { MASKS("Masks"), BLUR("Lens blur"), RETOUCH("Retouch"), CENSOR("Censor"), FRAMES("Frames") }

    var active: T? = null
        private set
    private var selMask = -1
    private var selSpot = -1
    private var selCensor = -1
    private var brushSize = 8f          // % of short side (diameter)
    private var brushErase = false
    private var spotSize = 3f           // % of short side (radius)
    private var censorStyle = CensorStyle.PIXELATE
    private var showMask = true

    private val L get() = a.state.local
    private val d get() = a.resources.displayMetrics.density
    private val hit get() = 26f * d

    // ---------------------------------------------------------------- lifecycle
    fun open(t: T) {
        active = t
        selSpot = -1; selCensor = -1
        if (t == T.MASKS && L.masks.none { it.id == selMask }) selMask = L.masks.lastOrNull()?.id ?: -1
        a.overlay.tool = when (t) {
            T.MASKS -> maskTool
            T.BLUR -> blurTool
            T.RETOUCH -> retouchTool
            T.CENSOR -> censorTool
            T.FRAMES -> null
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
        if (selCensor >= L.censors.size) selCensor = -1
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
            T.BLUR -> blurPanel(col)
            T.RETOUCH -> retouchPanel(col)
            T.CENSOR -> censorPanel(col)
            T.FRAMES -> framesPanel(col)
        }
        return ScrollView(a).apply { isVerticalScrollBarEnabled = false; clipToPadding = false; addView(col) }
    }

    private fun headerRow(t: T): View {
        val row = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, a.dp(4), 0, a.dp(4)) }
        row.addView(Sheets.pill(a, R.drawable.ic_e_back, "Tools") { close() }.apply { contentDescription = "Back to tools" })
        row.addView(TextView(a).apply {
            text = t.title; textSize = MatteTokens.TYPE_TITLE; typeface = MatteTokens.typefaceMedium
            setTextColor(MatteTokens.white(MatteTokens.CONTENT_ALPHA)); gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(Sheets.pill(a, 0, "Done") { close() })
        return row
    }

    private fun hint(col: LinearLayout, text: String) = col.addView(Sheets.body(a, text).apply { setPadding(0, a.dp(6), 0, a.dp(6)) })

    private fun hscroll(vararg views: View): View {
        val r = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        for (v in views) r.addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = a.dp(8) })
        return HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false; addView(r); setPadding(0, a.dp(4), 0, a.dp(4)) }
    }

    private fun toggle(text: String, on: Boolean, click: () -> Unit) = MattePill(a).apply {
        set(0, text, null); isSelected = on; setOnClickListener { click() }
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
        a.toast(when (type) {
            MaskType.RADIAL -> "Drag the circle and its handles"
            MaskType.LINEAR -> "Drag the lines: the effect fades from solid to dashed"
            MaskType.BRUSH -> "Paint over the area"
            MaskType.LUMA -> "Set the brightness range below"
            MaskType.COLOR -> "Tap the photo to pick a colour"
        })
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
            toggle(if (showMask) "Overlay on" else "Overlay off", showMask) { showMask = !showMask; updateMaskPreview(); refresh() },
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
                updateMask(selectedMask()!!.copy(feather = v / 100f), "Mask: feather", done) })
            MaskType.LINEAR -> hint(col, "Solid line = full effect, dashed line = none. Drag either line or the middle dot.")
            MaskType.BRUSH -> {
                addFull(col, segmented(listOf("Paint", "Erase"), if (brushErase) 1 else 0) { brushErase = it == 1 })
                col.addView(fslider("Brush size", 1f, 40f, 8f, 0, brushSize, "%") { v, _ -> brushSize = v })
            }
            MaskType.LUMA -> {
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
    private val handleFill = ToolOverlayView.fill(Color.WHITE)
    private val accentFill get() = ToolOverlayView.fill(MatteTokens.accent)

    private fun handle(c: Canvas, x: Float, y: Float, on: Boolean = false) {
        c.drawCircle(x, y, 7f * d, if (on) accentFill else handleFill)
        c.drawCircle(x, y, 7f * d, ToolOverlayView.stroke(a, Color.argb(120, 0, 0, 0), 1f))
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

    // ================================================================ LENS BLUR
    private var liveBlur: LensBlur? = null

    private fun blurPanel(col: LinearLayout) {
        val b = L.blur
        addFull(col, segmented(listOf("Off", "Radial", "Linear"), b.mode) { i ->
            commit(L.copy(blur = L.blur.copy(mode = i)), "Lens blur", true); refresh()
        })
        if (b.mode == 0) { hint(col, "Blurs everything outside a focus area, like a wide-open lens. Choose Radial or Linear."); return }
        col.addView(fslider("Amount", 0f, 100f, 50f, 0, b.amount * 100f) { v, done ->
            if (done) commit(L.copy(blur = L.blur.copy(amount = v / 100f)), "Lens blur", true) })
        col.addView(fslider("Fall-off", 0f, 100f, 50f, 0, b.falloff * 100f) { v, done ->
            if (done) commit(L.copy(blur = L.blur.copy(falloff = v / 100f)), "Lens blur", true) })
        hint(col, if (b.mode == 1) "Drag the circle to place the sharp area; drag the handle to resize."
                  else "Drag the band to move it, the side handle to widen it and the end handle to rotate it.")
    }

    private val blurTool = object : ToolOverlayView.Tool {
        var mode = 0; var ox = 0f; var oy = 0f

        private fun geo(b: LensBlur, img: RectF): FloatArray {
            val cx = img.left + b.cx * img.width(); val cy = img.top + b.cy * img.height()
            val short = min(img.width(), img.height())
            val r = b.r * short
            val fall = short * (0.04f + b.falloff * 0.5f)
            return floatArrayOf(cx, cy, r, fall, short)
        }

        override fun draw(c: Canvas, img: RectF) {
            val b = liveBlur ?: L.blur
            if (b.mode == 0) return
            val (cx, cy, r, fall) = geo(b, img)
            c.save(); c.clipRect(img)
            if (b.mode == 1) {
                c.drawCircle(cx, cy, r, white); c.drawCircle(cx, cy, r + fall, dashed)
                c.restore(); handle(c, cx, cy, true); handle(c, cx + r, cy)
            } else {
                val ang = Math.toRadians(b.angle.toDouble())
                val ux = cos(ang).toFloat(); val uy = sin(ang).toFloat()   // along the band
                val nxv = -uy; val nyv = ux                                  // across
                val ext = hypot(img.width(), img.height())
                for ((off, p) in listOf(r to white, -r to white, r + fall to dashed, -r - fall to dashed)) {
                    c.drawLine(cx + nxv * off - ux * ext, cy + nyv * off - uy * ext, cx + nxv * off + ux * ext, cy + nyv * off + uy * ext, p)
                }
                c.restore()
                handle(c, cx, cy, true); handle(c, cx + nxv * r, cy + nyv * r)
                val rl = min(img.width(), img.height()) * 0.35f
                handle(c, cx + ux * rl, cy + uy * rl)
            }
        }

        override fun down(x: Float, y: Float, img: RectF): Boolean {
            val b = L.blur
            if (b.mode == 0) return false
            val (cx, cy, r) = geo(b, img)
            val ang = Math.toRadians(b.angle.toDouble())
            val ux = cos(ang).toFloat(); val uy = sin(ang).toFloat()
            val rl = min(img.width(), img.height()) * 0.35f
            mode = when {
                b.mode == 1 && hypot(x - (cx + r), y - cy) < hit -> 2
                b.mode == 2 && hypot(x - (cx - uy * r), y - (cy + ux * r)) < hit -> 2
                b.mode == 2 && hypot(x - (cx + ux * rl), y - (cy + uy * rl)) < hit -> 3
                b.mode == 1 && hypot(x - cx, y - cy) < max(r, hit) -> 1
                b.mode == 2 && abs((x - cx) * -uy + (y - cy) * ux) < max(r, hit) -> 1
                else -> 0
            }
            ox = x - cx; oy = y - cy
            liveBlur = b
            return mode != 0
        }

        override fun move(x: Float, y: Float, img: RectF) {
            val b = liveBlur ?: return
            val (cx, cy, _, _, short) = geo(b, img)
            liveBlur = when (mode) {
                1 -> b.copy(cx = nx(x - ox, img), cy = ny(y - oy, img))
                2 -> b.copy(r = max(0.02f, if (b.mode == 1) hypot(x - cx, y - cy) / short else {
                    val ang = Math.toRadians(b.angle.toDouble()); abs((x - cx) * -sin(ang).toFloat() + (y - cy) * cos(ang).toFloat()) / short }))
                3 -> b.copy(angle = Math.toDegrees(atan2((y - cy).toDouble(), (x - cx).toDouble())).toFloat())
                else -> b
            }
            a.overlay.invalidate()
        }

        override fun up(x: Float, y: Float, img: RectF) {
            liveBlur?.let { commit(L.copy(blur = it), "Lens blur", true) }
            liveBlur = null; mode = 0
        }

        override fun cancel() { liveBlur = null; mode = 0 }
    }

    // ================================================================ RETOUCH
    private fun retouchPanel(col: LinearLayout) {
        hint(col, "Tap a spot or brush over it to heal it with nearby texture. Tap a healed spot to select it, then drag its dashed source circle to pick a different source.")
        col.addView(fslider("Brush size", 0.5f, 10f, 3f, 1, spotSize, "%") { v, _ -> spotSize = v })
        val n = L.spots.size
        col.addView(hscroll(
            Sheets.pill(a, R.drawable.ic_e_undo, "Undo last") {
                if (n > 0) { commit(L.copy(spots = L.spots.dropLast(1)), "Retouch: undo", true); selSpot = -1; refresh() }
            }.apply { alpha = if (n > 0) 1f else MatteTokens.DISABLED_ALPHA },
            Sheets.pill(a, 0, "Delete selected") {
                if (selSpot in L.spots.indices) { commit(L.copy(spots = L.spots.filterIndexed { i, _ -> i != selSpot }), "Retouch: delete", true); selSpot = -1; refresh() }
            }.apply { alpha = if (selSpot >= 0) 1f else MatteTokens.DISABLED_ALPHA },
            Sheets.pill(a, 0, "Clear all") {
                if (n > 0) { commit(L.copy(spots = emptyList()), "Retouch: clear", true); selSpot = -1; refresh() }
            }.apply { alpha = if (n > 0) 1f else MatteTokens.DISABLED_ALPHA }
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

    // ================================================================ CENSOR
    private fun censorPanel(col: LinearLayout) {
        hint(col, "Drag on the photo to cover an area. Tap a box to select it, drag to move it, drag its corner to resize.")
        addFull(col, segmented(CensorStyle.values().map { it.label }, censorStyle.ordinal) { i ->
            censorStyle = CensorStyle.values()[i]
            if (selCensor in L.censors.indices) commit(L.copy(censors = L.censors.mapIndexed { k, c -> if (k == selCensor) c.copy(style = censorStyle) else c }), "Censor: style", true)
        })
        val cur = L.censors.getOrNull(selCensor)
        col.addView(fslider("Strength", 0f, 100f, 50f, 0, (cur?.strength ?: 0.5f) * 100f) { v, done ->
            if (done && selCensor in L.censors.indices)
                commit(L.copy(censors = L.censors.mapIndexed { k, c -> if (k == selCensor) c.copy(strength = v / 100f) else c }), "Censor: strength", true)
        })
        val n = L.censors.size
        col.addView(hscroll(
            Sheets.pill(a, 0, "Delete selected") {
                if (selCensor in L.censors.indices) { commit(L.copy(censors = L.censors.filterIndexed { i, _ -> i != selCensor }), "Censor: delete", true); selCensor = -1; refresh() }
            }.apply { alpha = if (cur != null) 1f else MatteTokens.DISABLED_ALPHA },
            Sheets.pill(a, 0, "Clear all") {
                if (n > 0) { commit(L.copy(censors = emptyList()), "Censor: clear", true); selCensor = -1; refresh() }
            }.apply { alpha = if (n > 0) 1f else MatteTokens.DISABLED_ALPHA }
        ))
    }

    private val censorTool = object : ToolOverlayView.Tool {
        var mode = 0  // 1 create, 2 move, 3 resize
        var live: Censor? = null
        var sx = 0f; var sy = 0f
        var orig: Censor? = null

        private fun rect(c: Censor, img: RectF) = RectF(img.left + c.x * img.width(), img.top + c.y * img.height(),
            img.left + (c.x + c.w) * img.width(), img.top + (c.y + c.h) * img.height())

        override fun draw(c: Canvas, img: RectF) {
            val faint = ToolOverlayView.stroke(a, Color.argb(170, 255, 255, 255), 1.2f)
            for ((i, cs) in L.censors.withIndex()) {
                val r = rect(if (i == selCensor && live != null && mode != 1) live!! else cs, img)
                c.drawRect(r, if (i == selCensor) white else faint)
                if (i == selCensor) handle(c, r.right, r.bottom, true)
            }
            if (mode == 1) live?.let { c.drawRect(rect(it, img), dashed) }
        }

        override fun down(x: Float, y: Float, img: RectF): Boolean {
            sx = x; sy = y
            L.censors.getOrNull(selCensor)?.let { cs ->
                val r = rect(cs, img)
                if (hypot(x - r.right, y - r.bottom) < hit) { mode = 3; orig = cs; live = cs; return true }
            }
            val idx = L.censors.indexOfLast { rect(it, img).contains(x, y) }
            if (idx >= 0) { selCensor = idx; mode = 2; orig = L.censors[idx]; live = orig; a.overlay.invalidate(); return true }
            mode = 1; live = Censor(nx(x, img), ny(y, img), 0f, 0f, censorStyle, 0.5f)
            return true
        }

        override fun move(x: Float, y: Float, img: RectF) {
            val o = orig
            live = when (mode) {
                1 -> {
                    val x0 = nx(min(sx, x), img); val y0 = ny(min(sy, y), img)
                    Censor(x0, y0, nx(max(sx, x), img) - x0, ny(max(sy, y), img) - y0, censorStyle, 0.5f)
                }
                2 -> o?.let { it.copy(x = (it.x + (x - sx) / img.width()).coerceIn(0f, 1f - it.w), y = (it.y + (y - sy) / img.height()).coerceIn(0f, 1f - it.h)) }
                3 -> o?.let { it.copy(w = max(0.01f, nx(x, img) - it.x), h = max(0.01f, ny(y, img) - it.y)) }
                else -> live
            }
            a.overlay.invalidate()
        }

        override fun up(x: Float, y: Float, img: RectF) {
            val c = live
            when (mode) {
                1 -> if (c != null && c.w * img.width() > 12 * d && c.h * img.height() > 12 * d) {
                    selCensor = L.censors.size
                    commit(L.copy(censors = L.censors + c), "Censor", true); refresh()
                }
                2, 3 -> if (c != null && c != orig) commit(L.copy(censors = L.censors.mapIndexed { i, o -> if (i == selCensor) c else o }), "Censor: move", true)
                    else refresh()
            }
            live = null; orig = null; mode = 0
        }

        override fun cancel() { live = null; orig = null; mode = 0 }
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
