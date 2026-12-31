package com.mehedi.fndrcam.editor.ui

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Random
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Design tokens for the editor. Screens read these; nothing is hard-coded elsewhere. */
object MatteTokens {
    // colour
    const val FILL = 0x141414
    const val FILL_FALLBACK = 0x1C1C1C
    const val FILL_ALPHA = 0.60f
    const val FILL_ALPHA_FALLBACK = 0.92f
    const val FILL_ALPHA_BOOST = 0.75f       // over very light photo regions, and while pressed
    const val SELECTED_ALPHA = 0.92f          // light matte fill
    const val NOISE_ALPHA = 0.025f
    const val HAIRLINE_ALPHA = 0.08f
    const val CONTENT_ALPHA = 0.90f
    const val SECONDARY_ALPHA = 0.55f
    const val DISABLED_ALPHA = 0.38f
    const val INK = 0x0E0E0E                  // near-black content on selected controls
    const val ACCENT = 0xE9CE8C               // CKMRA yellow, for values and active marks
    const val CLIP_HIGH = 0xFF3B30
    const val CLIP_LOW = 0x3B82F6

    // geometry (dp)
    const val CIRCLE = 44f
    const val TOUCH = 48f
    const val PILL_H = 40f
    const val PILL_PAD = 16f
    const val SHEET_RADIUS = 28f
    const val HAIRLINE = 1f
    const val ELEVATION = 6f
    const val BLUR_RADIUS = 28f               // backdrop blur target (see DECISIONS.md)
    fun space(n: Int) = 4f * n                // 4dp grid

    // type (sp)
    const val TYPE_TITLE = 15f
    const val TYPE_BODY = 13f
    const val TYPE_LABEL = 12f
    const val TYPE_CAPTION = 10.5f

    // motion (ms)
    const val FAST = 150L
    const val MEDIUM = 200L
    const val SLOW = 250L
    const val PRESS = 120L
    const val PRESS_SCALE = 0.94f

    /** True on phones where the translucent fill is used (API 31+ and not in battery saver). */
    fun translucent(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT < 31) return false
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager
        return pm?.isPowerSaveMode != true
    }

    /** 0 when the user turned animations off; durations are multiplied by this. */
    fun animScale(ctx: Context): Float = try {
        Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    } catch (e: Exception) { 1f }

    fun dur(ctx: Context, ms: Long): Long = (ms * animScale(ctx)).toLong()

    fun white(alpha: Float) = Color.argb((alpha * 255).toInt(), 255, 255, 255)
    fun ink(alpha: Float = 1f) = Color.argb((alpha * 255).toInt(), 0x0E, 0x0E, 0x0E)
    val accent get() = Color.rgb(0xE9, 0xCE, 0x8C)

    /** Set from the editor when the photo behind the controls is very light. */
    var boost = false

    fun dp(ctx: Context, v: Float) = v * ctx.resources.displayMetrics.density
    fun sp(ctx: Context, v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, ctx.resources.displayMetrics)

    val typeface: Typeface by lazy { Typeface.create("sans-serif", Typeface.NORMAL) }
    val typefaceMedium: Typeface by lazy { Typeface.create("sans-serif-medium", Typeface.NORMAL) }

    private var noise: Bitmap? = null
    fun noiseBitmap(): Bitmap = noise ?: run {
        val r = Random(11)
        val px = IntArray(64 * 64) { val v = 96 + r.nextInt(160); Color.rgb(v, v, v) }
        Bitmap.createBitmap(px, 64, 64, Bitmap.Config.ARGB_8888).also { noise = it }
    }
}

/** The matte surface: translucent fill, static noise, inner hairline. Shapes: circle, pill, sheet, rounded. */
class MatteDrawable(private val ctx: Context, private val shape: Int, private val radiusDp: Float = 0f) : Drawable() {
    companion object { const val CIRCLE = 0; const val PILL = 1; const val SHEET = 2; const val ROUNDED = 3 }

    var selectedFill = false
        set(v) { field = v; invalidateSelf() }
    var pressedFill = false
        set(v) { field = v; invalidateSelf() }
    /** Recessed well (toggle tracks, grooves): dark inner shadow, faint bottom highlight. */
    var recessed = false
        set(v) { field = v; invalidateSelf() }
    private var alphaFactor = 255
    /** Insets the visible shape inside the touch target (44dp circle in a 48dp view). */
    var insetPx = 0f

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val noise = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = BitmapShader(MatteTokens.noiseBitmap(), Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
    }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val path = Path()
    private val rect = RectF()

    override fun draw(canvas: Canvas) {
        val b = bounds
        rect.set(b.left + insetPx, b.top + insetPx, b.right - insetPx, b.bottom - insetPx)
        val hair = MatteTokens.dp(ctx, MatteTokens.HAIRLINE)
        path.reset()
        when (shape) {
            CIRCLE -> path.addOval(rect, Path.Direction.CW)
            PILL -> { val r = rect.height() / 2f; path.addRoundRect(rect, r, r, Path.Direction.CW) }
            SHEET -> {
                val r = MatteTokens.dp(ctx, MatteTokens.SHEET_RADIUS)
                path.addRoundRect(rect, floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f), Path.Direction.CW)
            }
            else -> { val r = MatteTokens.dp(ctx, radiusDp); path.addRoundRect(rect, r, r, Path.Direction.CW) }
        }
        // tactile surface: vertical gradient, top highlight, bottom shade;
        // pressed inverts the gradient (pressed-in), recessed is a dark well,
        // selected is the pale film-yellow raised segment.
        val translucent = MatteTokens.translucent(ctx)
        var a = if (translucent) MatteTokens.FILL_ALPHA else MatteTokens.FILL_ALPHA_FALLBACK
        if (pressedFill || MatteTokens.boost) a = max(a, MatteTokens.FILL_ALPHA_BOOST)
        fun c(r: Int, g: Int, bl: Int, alpha: Float = a) =
            Color.argb((alpha * 255).toInt(), r, g, bl)
        val (topC, botC) = when {
            selectedFill && pressedFill -> c(0xDD, 0xBE, 0x7C, 0.97f) to c(0xE9, 0xCE, 0x8C, 0.97f)
            selectedFill -> c(0xF4, 0xDE, 0xA6, 0.97f) to c(0xE2, 0xC3, 0x7E, 0.97f)
            recessed -> c(0x0A, 0x0A, 0x0A, 0.96f) to c(0x17, 0x17, 0x17, 0.96f)
            pressedFill -> c(0x10, 0x10, 0x10) to c(0x1C, 0x1C, 0x1C)
            shape == CIRCLE -> c(0x2C, 0x2C, 0x2C) to c(0x15, 0x15, 0x15)
            else -> c(0x25, 0x25, 0x25) to c(0x14, 0x14, 0x14)
        }
        fill.shader = LinearGradient(0f, rect.top, 0f, rect.bottom, topC, botC, Shader.TileMode.CLAMP)
        fill.alpha = alphaFactor
        canvas.drawPath(path, fill)
        fill.shader = null
        noise.alpha = (MatteTokens.NOISE_ALPHA * 255).toInt().coerceAtLeast(4)
        canvas.drawPath(path, noise)
        canvas.save()
        canvas.clipPath(path)
        // top rim light (or inner shadow when recessed/pressed) + bottom shade/highlight
        val rimH = max(hair * 6f, rect.height() * 0.38f)
        val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        rimPaint.shader = LinearGradient(0f, rect.top, 0f, rect.top + rimH,
            if (recessed || pressedFill) Color.argb(120, 0, 0, 0)
            else if (selectedFill) Color.argb(90, 255, 252, 240)
            else Color.argb(46, 255, 250, 238),
            Color.TRANSPARENT, Shader.TileMode.CLAMP)
        canvas.drawRect(rect.left, rect.top, rect.right, rect.top + rimH, rimPaint)
        rimPaint.shader = LinearGradient(0f, rect.bottom - rimH, 0f, rect.bottom,
            Color.TRANSPARENT,
            if (recessed) Color.argb(40, 255, 250, 238) else Color.argb(90, 0, 0, 0),
            Shader.TileMode.CLAMP)
        canvas.drawRect(rect.left, rect.bottom - rimH, rect.right, rect.bottom, rimPaint)
        edge.strokeWidth = hair
        edge.color = if (selectedFill) MatteTokens.ink(0.10f) else MatteTokens.white(MatteTokens.HAIRLINE_ALPHA)
        canvas.drawPath(path, edge) // stroke centred on the edge, clipped = inner hairline
        canvas.restore()
    }

    override fun setAlpha(alpha: Int) { alphaFactor = alpha; fill.alpha = alpha; invalidateSelf() }
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT

    fun outline(view: View) {
        view.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: Outline) {
                val i = insetPx.toInt()
                when (shape) {
                    CIRCLE -> o.setOval(i, i, v.width - i, v.height - i)
                    PILL -> o.setRoundRect(i, i, v.width - i, v.height - i, (v.height - 2 * i) / 2f)
                    SHEET -> o.setRoundRect(0, 0, v.width, v.height + MatteTokens.dp(ctx, 40f).toInt(),
                        MatteTokens.dp(ctx, MatteTokens.SHEET_RADIUS))
                    else -> o.setRoundRect(i, i, v.width - i, v.height - i, MatteTokens.dp(ctx, radiusDp))
                }
                o.alpha = 0.3f
            }
        }
    }
}

/** Shared press behaviour: scale 0.94 over 120 ms, fill to 75%, light haptic tick. */
private fun View.mattePress(d: MatteDrawable, e: MotionEvent) {
    val dur = MatteTokens.dur(context, MatteTokens.PRESS)
    when (e.actionMasked) {
        MotionEvent.ACTION_DOWN -> {
            d.pressedFill = true
            animate().scaleX(MatteTokens.PRESS_SCALE).scaleY(MatteTokens.PRESS_SCALE).setDuration(dur).start()
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
            d.pressedFill = false
            animate().scaleX(1f).scaleY(1f).setDuration(dur).start()
        }
    }
}

/** Circular matte button: 44dp visible inside a 48dp touch target. */
class MatteIconButton @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : ImageView(ctx, attrs) {
    private val bg = MatteDrawable(ctx, MatteDrawable.CIRCLE).apply {
        insetPx = MatteTokens.dp(ctx, (MatteTokens.TOUCH - MatteTokens.CIRCLE) / 2f)
    }

    init {
        background = bg
        bg.outline(this)
        elevation = MatteTokens.dp(ctx, MatteTokens.ELEVATION)
        scaleType = ScaleType.CENTER
        isClickable = true
        isFocusable = true
        applyTint()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val s = MatteTokens.dp(context, MatteTokens.TOUCH).toInt()
        setMeasuredDimension(resolveSize(s, widthMeasureSpec), resolveSize(s, heightMeasureSpec))
    }

    override fun setSelected(selected: Boolean) {
        super.setSelected(selected)
        bg.selectedFill = selected
        applyTint()
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        applyTint()
    }

    private fun applyTint() {
        val c = when {
            !isEnabled -> MatteTokens.white(MatteTokens.DISABLED_ALPHA)
            isSelected -> MatteTokens.ink()
            else -> MatteTokens.white(MatteTokens.CONTENT_ALPHA)
        }
        imageTintList = ColorStateList.valueOf(c)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (isEnabled) mattePress(bg, event)
        return super.onTouchEvent(event)
    }
}

/** Matte pill: icon + label + optional subtitle. 40dp high, 16dp horizontal padding. */
class MattePill @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : LinearLayout(ctx, attrs) {
    private val bg = MatteDrawable(ctx, MatteDrawable.PILL)
    val icon = ImageView(ctx)
    val label = TextView(ctx)
    val subtitle = TextView(ctx)

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = bg
        bg.outline(this)
        elevation = MatteTokens.dp(ctx, MatteTokens.ELEVATION)
        val pad = MatteTokens.dp(ctx, MatteTokens.PILL_PAD).toInt()
        setPadding(pad - MatteTokens.dp(ctx, 4f).toInt(), 0, pad, 0)
        minimumHeight = MatteTokens.dp(ctx, MatteTokens.TOUCH).toInt()
        val s = MatteTokens.dp(ctx, 20f).toInt()
        addView(icon, LayoutParams(s, s).apply { marginEnd = MatteTokens.dp(ctx, 8f).toInt() })
        val col = LinearLayout(ctx).apply { orientation = VERTICAL }
        label.textSize = MatteTokens.TYPE_BODY
        label.typeface = MatteTokens.typefaceMedium
        subtitle.textSize = MatteTokens.TYPE_CAPTION
        subtitle.typeface = MatteTokens.typeface
        col.addView(label); col.addView(subtitle)
        addView(col)
        isClickable = true
        isFocusable = true
        setColors()
    }

    fun set(iconRes: Int, text: String, sub: String?) {
        if (iconRes != 0) icon.setImageResource(iconRes)
        icon.visibility = if (iconRes != 0) VISIBLE else GONE
        label.text = text
        subtitle.text = sub ?: ""
        subtitle.visibility = if (sub.isNullOrEmpty()) GONE else VISIBLE
        contentDescription = if (sub.isNullOrEmpty()) text else "$text, $sub"
    }

    override fun setSelected(selected: Boolean) {
        super.setSelected(selected)
        bg.selectedFill = selected
        setColors()
    }

    private fun setColors() {
        val main = if (isSelected) MatteTokens.ink() else MatteTokens.white(MatteTokens.CONTENT_ALPHA)
        val sec = if (isSelected) MatteTokens.ink(0.6f) else MatteTokens.white(MatteTokens.SECONDARY_ALPHA)
        icon.imageTintList = ColorStateList.valueOf(main)
        label.setTextColor(main)
        subtitle.setTextColor(sec)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // visible height 40dp inside a 48dp target: the drawable is inset vertically
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        bg.insetPx = max(0f, (measuredHeight - MatteTokens.dp(context, MatteTokens.PILL_H)) / 2f)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (isEnabled) mattePress(bg, event)
        return super.onTouchEvent(event)
    }
}

/** Small matte text chip (bands, groups, badges). */
class MatteChip @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : TextView(ctx, attrs) {
    private val bg = MatteDrawable(ctx, MatteDrawable.PILL)

    init {
        background = bg
        gravity = Gravity.CENTER
        textSize = MatteTokens.TYPE_LABEL
        typeface = MatteTokens.typefaceMedium
        val p = MatteTokens.dp(ctx, 12f).toInt()
        setPadding(p, 0, p, 0)
        minHeight = MatteTokens.dp(ctx, 32f).toInt()
        minWidth = MatteTokens.dp(ctx, 48f).toInt()
        isClickable = true
        isFocusable = true
        refresh()
    }

    override fun setSelected(selected: Boolean) {
        super.setSelected(selected)
        bg.selectedFill = selected
        refresh()
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        refresh()
    }

    private fun refresh() {
        setTextColor(when {
            !isEnabled -> MatteTokens.white(MatteTokens.DISABLED_ALPHA)
            isSelected -> MatteTokens.ink()
            else -> MatteTokens.white(MatteTokens.CONTENT_ALPHA)
        })
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (isEnabled) mattePress(bg, event)
        return super.onTouchEvent(event)
    }
}

/** Matte segmented control: one selected option, light fill on the selection. */
class MatteSegmentedControl @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : LinearLayout(ctx, attrs) {
    var onSelect: ((Int) -> Unit)? = null
    var selectedIndex = 0
        private set
    private val items = ArrayList<TextView>()
    private val bg = MatteDrawable(ctx, MatteDrawable.PILL).apply { recessed = true }

    init {
        orientation = HORIZONTAL
        background = bg
        val p = MatteTokens.dp(ctx, 3f).toInt()
        setPadding(p, p, p, p)
    }

    fun setOptions(labels: List<String>, selected: Int) {
        removeAllViews(); items.clear()
        for ((i, l) in labels.withIndex()) {
            val t = TextView(context).apply {
                text = l
                gravity = Gravity.CENTER
                textSize = MatteTokens.TYPE_BODY
                typeface = MatteTokens.typefaceMedium
                minHeight = MatteTokens.dp(context, 36f).toInt()
                val p = MatteTokens.dp(context, 14f).toInt()
                setPadding(p, 0, p, 0)
                isClickable = true
                isFocusable = true
                contentDescription = l
                setOnClickListener { v ->
                    v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    select(i, notify = true)
                }
            }
            addView(t, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            items.add(t)
        }
        select(selected, notify = false)
    }

    fun select(i: Int, notify: Boolean) {
        selectedIndex = i
        for ((k, t) in items.withIndex()) {
            val on = k == i
            t.background = if (on) MatteDrawable(context, MatteDrawable.PILL).apply { selectedFill = true } else null
            t.setTextColor(if (on) MatteTokens.ink() else MatteTokens.white(MatteTokens.SECONDARY_ALPHA + 0.1f))
            t.isSelected = on
        }
        if (notify) onSelect?.invoke(i)
    }
}

/**
 * Matte bottom sheet with a drag handle. Snaps between collapsed, half and full height with a
 * spring-like settle. The content area is a child added via [content].
 */
class MatteSheet @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : LinearLayout(ctx, attrs) {
    enum class Snap { COLLAPSED, HALF, FULL }

    var snap = Snap.HALF
        private set
    var onHeightChanged: ((Int) -> Unit)? = null
    /** Height of the screen area the sheet lives in. Defaults to the window's root view. */
    var hostHeight: (() -> Int)? = null
    val content = FrameLayout(ctx)
    private val handle = View(ctx)
    private val bg = MatteDrawable(ctx, MatteDrawable.SHEET)
    private var downY = 0f
    private var startH = 0
    private var dragging = false
    private var anim: ValueAnimator? = null
    private var velocity: android.view.VelocityTracker? = null

    init {
        orientation = VERTICAL
        background = bg
        bg.outline(this)
        elevation = MatteTokens.dp(ctx, MatteTokens.ELEVATION)
        val grip = FrameLayout(ctx)
        handle.background = MatteDrawable(ctx, MatteDrawable.PILL).apply { selectedFill = true }
        handle.alpha = 0.55f
        grip.addView(handle, FrameLayout.LayoutParams(MatteTokens.dp(ctx, 40f).toInt(), MatteTokens.dp(ctx, 5f).toInt(), Gravity.CENTER))
        grip.contentDescription = "Panel handle. Drag to resize, tap to expand or shrink."
        grip.isClickable = true
        grip.setOnClickListener { snapTo(if (snap == Snap.FULL) Snap.HALF else Snap.FULL, true) }
        grip.setOnTouchListener { v, e -> dragHandle(v, e) }
        addView(grip, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, MatteTokens.dp(ctx, 32f).toInt()))
        addView(content, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
    }

    /** Never the parent's height: the parent wraps the sheet, so that would shrink it to nothing. */
    private fun hostH(): Int {
        val h = hostHeight?.invoke() ?: rootView?.height ?: 0
        return if (h > 0) h else resources.displayMetrics.heightPixels
    }

    private fun minH() = MatteTokens.dp(context, 32f).toInt()          // just the grip
    /** Largest allowed height, from the host (space left under the top bar); 72% of the host if not set. */
    var maxHeight: (() -> Int)? = null
    private fun maxH(): Int {
        val m = maxHeight?.invoke() ?: (hostH() * 0.72f).toInt()
        return max(minH(), m)
    }

    fun heightFor(s: Snap): Int = when (s) {
        Snap.COLLAPSED -> minH()
        Snap.HALF -> max(MatteTokens.dp(context, 200f).toInt(), (hostH() * 0.36f).toInt()).coerceAtMost(max(minH(), (maxH() * 0.62f).toInt()))
        Snap.FULL -> maxH()
    }

    fun snapTo(s: Snap, animate: Boolean) {
        snap = s
        animateH(heightFor(s), animate)
    }

    private fun animateH(target: Int, animate: Boolean) {
        anim?.cancel()
        val from = if (height > 0) height else target
        if (!animate || MatteTokens.animScale(context) == 0f || from == target) { setH(target); return }
        anim = ValueAnimator.ofInt(from, target).apply {
            duration = MatteTokens.dur(context, MatteTokens.SLOW + 40)
            interpolator = OvershootInterpolator(0.6f)
            addUpdateListener { setH(it.animatedValue as Int) }
            start()
        }
    }

    private fun setH(h: Int) {
        val lp = layoutParams ?: return
        if (lp.height == h) return
        lp.height = h
        layoutParams = lp
        onHeightChanged?.invoke(h)
    }

    /**
     * Drag the grip to any height (the panel stays where you leave it). A quick flick goes to the
     * next size; dropping it near the bottom collapses it to the grip.
     */
    private fun dragHandle(v: View, e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downY = e.rawY; startH = height; dragging = false; anim?.cancel()
                velocity?.recycle(); velocity = android.view.VelocityTracker.obtain()
                velocity?.addMovement(e)
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> {
                velocity?.addMovement(e)
                val dy = downY - e.rawY
                if (abs(dy) > MatteTokens.dp(context, 4f)) dragging = true
                if (dragging) setH((startH + dy).toInt().coerceIn(minH(), maxH()))
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                velocity?.addMovement(e)
                velocity?.computeCurrentVelocity(1000)
                val vy = velocity?.yVelocity ?: 0f
                velocity?.recycle(); velocity = null
                if (!dragging) { if (e.actionMasked == MotionEvent.ACTION_UP) v.performClick(); return true }
                v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                val h = height
                val flick = MatteTokens.dp(context, 900f)
                when {
                    vy < -flick -> snapTo(if (h < heightFor(Snap.HALF)) Snap.HALF else Snap.FULL, true)
                    vy > flick -> snapTo(if (h > heightFor(Snap.HALF)) Snap.HALF else Snap.COLLAPSED, true)
                    h < minH() + MatteTokens.dp(context, 56f) -> snapTo(Snap.COLLAPSED, true)
                    else -> {
                        // free size: keep it, remember the nearest named size for the tap toggle
                        snap = Snap.values().minByOrNull { abs(heightFor(it) - h) } ?: Snap.HALF
                        onHeightChanged?.invoke(h)
                    }
                }
            }
        }
        return true
    }

    /** Re-applies the current size after rotation or a window resize. */
    fun refit() { if (snap == Snap.FULL || snap == Snap.COLLAPSED) snapTo(snap, false) else if (height > maxH()) setH(maxH()) }
}

/** Shimmer placeholder used while the photo decodes. */
class ShimmerView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {
    private val paint = Paint()
    private var phase = 0f
    private val anim = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1200
        repeatCount = ValueAnimator.INFINITE
        interpolator = DecelerateInterpolator()
        addUpdateListener { phase = it.animatedValue as Float; invalidate() }
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); if (MatteTokens.animScale(context) > 0f) anim.start() }
    override fun onDetachedFromWindow() { anim.cancel(); super.onDetachedFromWindow() }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val x = -w + phase * w * 2f
        paint.shader = android.graphics.LinearGradient(x, 0f, x + w, 0f,
            intArrayOf(Color.rgb(20, 20, 20), Color.rgb(38, 38, 38), Color.rgb(20, 20, 20)), null, Shader.TileMode.CLAMP)
        val r = MatteTokens.dp(context, 16f)
        canvas.drawRoundRect(0f, 0f, w, height.toFloat(), r, r, paint)
    }

    @Suppress("unused")
    private fun clamp(v: Float) = min(1f, max(0f, v))
}
