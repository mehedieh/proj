package com.mehedi.fndrcam

import android.app.Activity
import android.app.Dialog
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.mehedi.fndrcam.editor.ui.EditSlider
import com.mehedi.fndrcam.editor.ui.MatteSwitch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.atan2

/**
 * Multiple-exposure review: the darkroom step of an in-camera double exposure.
 *
 * Shows the frames blended at screen size with the current look, and lets the photographer
 *  - pick the blend (SILHOUETTE / BRIGHT / SCREEN / ADDITIVE / AVERAGE / DARK),
 *  - shape the silhouette mask (threshold, edge softness, invert),
 *  - place the second exposure inside the shape: drag, pinch, twist, mirror,
 *  - set its strength, turn the base black & white, swap base and fill,
 * then saves once at full resolution. The preview uses the same maths as the final photo
 * (ExposureBlend + the look's LUT); only grain/glow effects are left out of the preview.
 */
class MeReview(
    private val a: Activity,
    private val s: MultiExposure,
    private val lutSource: String?,
    private val lutAmount: Float,
    private val aspectLong: Int,
    private val aspectShort: Int,
    private val accent: Int,
    private val onSave: (MeParams) -> Unit,
    private val onClose: (MeParams) -> Unit,
    private val onDiscard: () -> Unit
) {
    private val d = a.resources.displayMetrics.density
    private var p = s.params
    private val dialog = Dialog(a, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
    private val image = ImageView(a).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
    private val worker = Executors.newSingleThreadExecutor()
    private val wanted = AtomicReference<MeParams?>(null)
    @Volatile private var busy = false
    @Volatile private var closed = false

    // preview inputs (worker thread only)
    private var layers: List<Bitmap> = emptyList()
    private var basePx: IntArray? = null
    private var lut: LutTable? = null
    private var lw = 0
    private var lh = 0
    // what is on screen, for mapping gestures
    @Volatile private var shownW = 1
    @Volatile private var shownH = 1

    private lateinit var maskRows: List<View>
    private val chips = HashMap<BlendMode, TextView>()
    private lateinit var monoChip: MatteSwitch
    private lateinit var invertChip: MatteSwitch
    private lateinit var mirrorChip: MatteSwitch
    private lateinit var invertWrap: View
    private lateinit var scaleSlider: EditSlider
    private lateinit var rotSlider: EditSlider

    fun show() {
        dialog.setContentView(build())
        dialog.setOnDismissListener { closed = true; worker.execute { recycleLayers() }; worker.shutdown() }
        dialog.setOnCancelListener { onClose(p) }
        dialog.show()
        load()
    }

    // ---------- preview ----------
    private fun load() = worker.execute {
        recycleLayers()
        layers = try { s.uprightLayers(1080) } catch (e: Throwable) { emptyList() }
        lut = try { lutSource?.let { LutTable.load(a, it) } } catch (e: Throwable) { null }
        if (layers.isNotEmpty()) {
            lw = layers[0].width; lh = layers[0].height
            basePx = IntArray(lw * lh).also { layers[0].getPixels(it, 0, lw, 0, 0, lw, lh) }
        }
        request()
    }

    private fun recycleLayers() { for (b in layers) b.recycle(); layers = emptyList(); basePx = null }

    private fun request() {
        wanted.set(p)
        if (busy) return
        busy = true
        worker.execute { drain() }
    }

    private fun drain() {
        try {
            while (!closed) {
                val q = wanted.getAndSet(null) ?: break
                val bmp = render(q) ?: continue
                a.runOnUiThread {
                    if (closed) { bmp.recycle(); return@runOnUiThread }
                    val old = (image.tag as? Bitmap)
                    image.setImageBitmap(bmp); image.tag = bmp
                    shownW = bmp.width; shownH = bmp.height
                    old?.recycle()
                }
            }
        } catch (e: Throwable) {
            e.printStackTrace()
        } finally {
            busy = false
            if (wanted.get() != null && !closed) request()
        }
    }

    private fun render(q: MeParams): Bitmap? {
        val base = basePx ?: return null
        val n = lw * lh
        val frames = ArrayList<IntArray>(layers.size)
        frames.add(base.copyOf())
        val m = Matrix()
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        for (i in 1 until layers.size) {
            val px = IntArray(n)
            if (q.fill.identity) layers[i].getPixels(px, 0, lw, 0, 0, lw, lh)
            else {
                val t = Bitmap.createBitmap(lw, lh, Bitmap.Config.ARGB_8888)
                Canvas(t).apply { drawColor(Color.BLACK); drawBitmap(layers[i], MultiExposure.userMatrix(q.fill, lw, lh, m), paint) }
                t.getPixels(px, 0, lw, 0, 0, lw, lh)
                t.recycle()
            }
            frames.add(px)
        }
        val out = frames[0]
        ExposureBlend.blend(q, frames, n, out)
        lut?.apply(out, n, lutAmount)
        val full = Bitmap.createBitmap(out, lw, lh, Bitmap.Config.ARGB_8888)
        val c = QualityPolicy.cropRect(lw, lh, aspectLong, aspectShort)
        if (c[2] == lw && c[3] == lh) return full
        val cropped = Bitmap.createBitmap(full, c[0], c[1], c[2], c[3])
        if (cropped !== full) full.recycle()
        return cropped
    }

    private fun set(q: MeParams) {
        p = q
        s.setParams(q)
        syncControls()
        request()
    }

    private fun setFill(t: FillTransform) = set(p.copy(fill = t))

    // ---------- UI ----------
    private fun chip(label: String, onClick: () -> Unit) = TextView(a).apply {
        text = label
        textSize = 11f
        letterSpacing = 0.12f
        typeface = AppFonts.medium(context)
        gravity = Gravity.CENTER
        setPadding((14 * d).toInt(), 0, (14 * d).toInt(), 0)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (36 * d).toInt()).apply {
            marginEnd = (8 * d).toInt()
        }
        isClickable = true
        setOnClickListener { it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); onClick() }
        style(this, false)
    }

    // Strict matte monochrome: the legacy [accent] argument is ignored; active = white,
    // inactive = solid charcoal with a thin border. No translucency.
    private fun style(v: TextView, on: Boolean) {
        v.background = GradientDrawable().apply {
            cornerRadius = 999f * d
            if (on) setColor(Color.WHITE)
            else { setColor(Color.rgb(0x1A, 0x1A, 0x1A)); setStroke((1 * d).toInt(), Color.rgb(0x2A, 0x2A, 0x2A)) }
        }
        v.setTextColor(if (on) Color.rgb(10, 10, 10) else Color.rgb(0xF2, 0xF2, 0xF2))
    }

    private fun slider(label: String, min: Float, max: Float, def: Float, value: Float, suffix: String, onValue: (Float) -> Unit) =
        EditSlider(a).apply {
            configure(label, "", min, max, def, 0, suffix)
            setValue(value)
            onChange = { v, _ -> onValue(v) }
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (52 * d).toInt())
        }

    private fun build(): View {
        val root = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(0x05, 0x05, 0x05))
        }
        // top bar
        val top = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((16 * d).toInt(), (14 * d).toInt(), (16 * d).toInt(), (6 * d).toInt())
        }
        top.addView(TextView(a).apply {
            text = "‹  CAMERA"; textSize = 12f; letterSpacing = 0.12f; setTextColor(Color.WHITE)
            typeface = AppFonts.medium(context)
            setPadding(0, (8 * d).toInt(), (16 * d).toInt(), (8 * d).toInt())
            setOnClickListener { onClose(p); dialog.dismiss() }
        })
        top.addView(TextView(a).apply {
            text = "MULTIPLE EXPOSURE · ${s.count}"; textSize = 12f; letterSpacing = 0.12f
            setTextColor(Color.rgb(0x9A, 0x9A, 0x9A)); typeface = AppFonts.regular(context)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            gravity = Gravity.END
        })
        root.addView(top)

        // preview with placement gestures
        val stage = FrameLayout(a).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        stage.addView(image, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        stage.addView(TextView(a).apply {
            text = "DRAG · PINCH · TWIST TO PLACE THE SECOND EXPOSURE"
            textSize = 9.5f; letterSpacing = 0.12f; setTextColor(Color.rgb(0xC8, 0xC8, 0xC8))
            typeface = AppFonts.regular(context)
            background = GradientDrawable().apply {
                cornerRadius = 999f * d; setColor(Color.rgb(0x14, 0x14, 0x14))
                setStroke((1 * d).toInt(), Color.rgb(0x2A, 0x2A, 0x2A))
            }
            setPadding((10 * d).toInt(), (5 * d).toInt(), (10 * d).toInt(), (5 * d).toInt())
            setShadowLayer(6f, 0f, 0f, Color.BLACK)
        }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = (8 * d).toInt() })
        attachGestures(stage)
        root.addView(stage)

        // controls
        val panel = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(0x14, 0x14, 0x14))
            setPadding((12 * d).toInt(), (10 * d).toInt(), (12 * d).toInt(), (10 * d).toInt())
        }
        val modes = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
        for (m in listOf(BlendMode.MASK, BlendMode.BRIGHT, BlendMode.SCREEN, BlendMode.ADDITIVE, BlendMode.AVERAGE, BlendMode.DARK)) {
            val c = chip(m.label) { set(p.copy(mode = m)); a.runOnUiThread { hint.text = m.hint } }
            chips[m] = c
            modes.addView(c)
        }
        panel.addView(HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false; addView(modes) })
        hint = TextView(a).apply {
            text = p.mode.hint; textSize = 11f; setTextColor(Color.rgb(0x9A, 0x9A, 0x9A))
            typeface = AppFonts.regular(context)
            setPadding((4 * d).toInt(), (8 * d).toInt(), (4 * d).toInt(), (4 * d).toInt())
        }
        panel.addView(hint)

        val sliders = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        val thr = slider("Threshold", 0f, 100f, 35f, p.threshold * 100f, "") { set(p.copy(threshold = it / 100f)) }
        val soft = slider("Edge", 0f, 100f, 12f, p.softness * 100f, "") { set(p.copy(softness = it / 100f)) }
        sliders.addView(thr); sliders.addView(soft)
        sliders.addView(slider("Strength", 0f, 100f, 100f, p.opacity * 100f, "%") { set(p.copy(opacity = it / 100f)) })
        scaleSlider = slider("Scale", 25f, 300f, 100f, p.fill.scale * 100f, "%") { setFill(p.fill.copy(scale = it / 100f)) }
        rotSlider = slider("Rotate", -180f, 180f, 0f, p.fill.angle, "°") { setFill(p.fill.copy(angle = it)) }
        sliders.addView(scaleSlider); sliders.addView(rotSlider)
        panel.addView(sliders)

        val toggles = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, (6 * d).toInt(), 0, 0) }
        fun switchCol(label: String, on: Boolean, onToggle: () -> Unit): Pair<View, MatteSwitch> {
            val sw = MatteSwitch(a).apply {
                contentDescription = label
                setChecked(on, animate = false)
                this.onToggle = { onToggle() }
            }
            val col = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = (10 * d).toInt() }
                addView(TextView(a).apply {
                    text = label; textSize = 9.5f; letterSpacing = 0.12f
                    typeface = AppFonts.medium(context)
                    setTextColor(Color.rgb(0xC8, 0xC8, 0xC8)); gravity = Gravity.CENTER
                })
                addView(sw)
            }
            return col to sw
        }
        val (invertCol, invertSw) = switchCol("INVERT", p.invert) { set(p.copy(invert = !p.invert)) }
        val (monoCol, monoSw) = switchCol("B&W BASE", p.monoBase) { set(p.copy(monoBase = !p.monoBase)) }
        val (mirrorCol, mirrorSw) = switchCol("MIRROR", p.fill.mirror) { setFill(p.fill.copy(mirror = !p.fill.mirror)) }
        invertChip = invertSw; monoChip = monoSw; mirrorChip = mirrorSw; invertWrap = invertCol
        toggles.addView(invertCol); toggles.addView(monoCol); toggles.addView(mirrorCol)
        if (s.count >= 2) toggles.addView(chip("SWAP") { s.swapFirstTwo { load() } })
        toggles.addView(chip("RESET") { setFill(FillTransform()) })
        panel.addView(HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false; addView(toggles) })
        maskRows = listOf(thr, soft, invertWrap)

        val scroll = ScrollView(a).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (a.resources.displayMetrics.heightPixels * 0.36f).toInt())
            addView(panel)
        }
        root.addView(scroll)

        // actions
        root.addView(View(a).apply { setBackgroundColor(Color.rgb(0x24, 0x24, 0x24)) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (1 * d).toInt()))
        val bar = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Color.rgb(0x14, 0x14, 0x14))
            setPadding((12 * d).toInt(), (10 * d).toInt(), (12 * d).toInt(), (16 * d).toInt())
        }
        fun button(t: String, primary: Boolean, weight: Float, click: () -> Unit) = TextView(a).apply {
            text = t; textSize = 13f; letterSpacing = 0.12f; gravity = Gravity.CENTER
            typeface = AppFonts.medium(context)
            layoutParams = LinearLayout.LayoutParams(0, (50 * d).toInt(), weight).apply { marginEnd = (8 * d).toInt() }
            style(this, primary)
            setOnClickListener { click() }
        }
        bar.addView(button("DISCARD", false, 1f) { dialog.dismiss(); onDiscard() })
        if (!s.full) bar.addView(button("SHOOT MORE", false, 1f) { onClose(p); dialog.dismiss() })
        bar.addView(button("SAVE", true, 1.4f) { dialog.dismiss(); onSave(p) })
        root.addView(bar)
        syncControls()
        return root
    }

    private lateinit var hint: TextView

    private fun syncControls() {
        for ((m, c) in chips) style(c, m == p.mode)
        val mask = p.mode == BlendMode.MASK
        for (v in maskRows) v.visibility = if (mask) View.VISIBLE else View.GONE
        invertChip.setChecked(p.invert)
        monoChip.setChecked(p.monoBase)
        mirrorChip.setChecked(p.fill.mirror)
    }

    // ---------- gestures: drag = move, pinch = scale, twist = rotate ----------
    private fun attachGestures(stage: View) {
        var lastX = 0f
        var lastY = 0f
        var lastAngle = Float.NaN
        val scaler = ScaleGestureDetector(a, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(det: ScaleGestureDetector): Boolean {
                val ns = (p.fill.scale * det.scaleFactor).coerceIn(0.25f, 3f)
                setFill(p.fill.copy(scale = ns)); scaleSlider.setValue(ns * 100f)
                return true
            }
        })
        stage.setOnTouchListener { v, e ->
            scaler.onTouchEvent(e)
            // screen pixels -> fraction of the (uncropped) upright frame
            val shown = minOf(v.width.toFloat() / shownW, v.height.toFloat() / shownH).coerceAtLeast(1e-3f)
            val toFracX = 1f / (shown * lw.coerceAtLeast(1))
            val toFracY = 1f / (shown * lh.coerceAtLeast(1))
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { lastX = e.x; lastY = e.y; lastAngle = Float.NaN }
                MotionEvent.ACTION_POINTER_DOWN -> {
                    lastAngle = angle(e); lastX = midX(e); lastY = midY(e)
                }
                MotionEvent.ACTION_MOVE -> {
                    val x = if (e.pointerCount > 1) midX(e) else e.x
                    val y = if (e.pointerCount > 1) midY(e) else e.y
                    var t = p.fill.copy(
                        dx = (p.fill.dx + (x - lastX) * toFracX).coerceIn(-1.5f, 1.5f),
                        dy = (p.fill.dy + (y - lastY) * toFracY).coerceIn(-1.5f, 1.5f)
                    )
                    if (e.pointerCount > 1) {
                        val ang = angle(e)
                        if (!lastAngle.isNaN()) {
                            var da = ang - lastAngle
                            if (da > 180f) da -= 360f
                            if (da < -180f) da += 360f
                            var na = t.angle + da
                            if (na > 180f) na -= 360f
                            if (na < -180f) na += 360f
                            t = t.copy(angle = na)
                            rotSlider.setValue(na)
                        }
                        lastAngle = ang
                    }
                    lastX = x; lastY = y
                    setFill(t)
                }
                MotionEvent.ACTION_POINTER_UP -> {
                    // continue dragging smoothly with the finger that stays
                    val keep = if (e.actionIndex == 0) 1 else 0
                    lastX = e.getX(keep); lastY = e.getY(keep); lastAngle = Float.NaN
                }
            }
            true
        }
    }

    private fun midX(e: MotionEvent) = (e.getX(0) + e.getX(1)) / 2f
    private fun midY(e: MotionEvent) = (e.getY(0) + e.getY(1)) / 2f
    private fun angle(e: MotionEvent) =
        Math.toDegrees(atan2((e.getY(1) - e.getY(0)).toDouble(), (e.getX(1) - e.getX(0)).toDouble())).toFloat()
}
