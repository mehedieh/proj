package com.mehedi.fndrcam.editor.ui

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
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
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Strict matte monochromatic design tokens for the whole app (non-camera screens here;
 * camera Compose mirrors the same values). Deep black ground, solid charcoal surfaces
 * (#141414–#1E1E1E), thin subtle borders, white active, muted grey secondary.
 * No translucency, no blur, no coloured chrome accent. Screens read these tokens.
 */
object MatteTokens {
    // colour — solid only; alpha tokens below are for text/icon content, never panels
    const val BG = 0x171717
    const val FILL = 0x1A1A1A                 // sheet / panel
    const val FILL_FALLBACK = 0x1A1A1A        // raised control
    const val RAISED = 0x1E1E1E
    const val WELL = 0x0E0E0E                 // recessed track / groove
    const val BORDER = 0x2A2A2A
    const val FILL_ALPHA = 1f
    const val FILL_ALPHA_FALLBACK = 1f
    const val FILL_ALPHA_BOOST = 1f
    const val SELECTED_ALPHA = 1f             // tonal graphite selected fill (never white block)
    const val NOISE_ALPHA = 0.06f    // fine micro-grain (v24 reference material)
    const val HAIRLINE_ALPHA = 0.16f
    const val CONTENT_ALPHA = 0.95f
    const val SECONDARY_ALPHA = 0.60f
    const val DISABLED_ALPHA = 0.35f
    const val INK = 0x0A0A0A                  // near-black content on white active controls
    const val ACCENT = 0xFFFFFF               // active mark = white (name kept for callers)
    const val CLIP_HIGH = 0xFF3B30            // functional histogram clip marker only
    const val CLIP_LOW = 0x3B82F6             // functional histogram clip marker only

    // geometry (dp)
    const val CIRCLE = 44f
    const val TOUCH = 48f
    const val PILL_H = 40f
    const val PILL_PAD = 16f
    const val SHEET_RADIUS = 24f
    const val CARD_RADIUS = 16f
    const val HAIRLINE = 1f
    const val ELEVATION = 2f
    fun space(n: Int) = 4f * n                // 4dp grid

    // type scale (sp) — mirrors CamType in Compose; SF treatment on Inter:
    // tight tracking, Semibold labels, Medium values, Regular secondary.
    const val TYPE_DISPLAY = 27f
    const val TYPE_TITLE = 17f
    const val TYPE_VALUE = 15f
    const val TYPE_BODY = 13f
    const val TYPE_LABEL = 12f
    const val TYPE_CAPTION = 11f
    const val TYPE_MICRO = 9f
    const val TRACK_TIGHT = -0.02f   // headlines / display
    const val TRACK_LABEL = -0.01f   // labels / values / body
    const val TRACK_CAPS = 0.08f     // small-caps section labels only

    // motion (ms)
    const val FAST = 150L
    const val MEDIUM = 200L
    const val SLOW = 250L
    const val PRESS = 120L
    const val PRESS_SCALE = 0.97f

    /** Surfaces are always solid matte charcoal. Kept for callers; never translucent. */
    @Suppress("UNUSED_PARAMETER")
    fun translucent(ctx: Context): Boolean = false

    /** 0 when the user turned animations off; durations are multiplied by this. */
    fun animScale(ctx: Context): Float = try {
        Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    } catch (e: Exception) { 1f }

    fun dur(ctx: Context, ms: Long): Long = (ms * animScale(ctx)).toLong()

    fun white(alpha: Float) = Color.argb((alpha * 255).toInt(), 255, 255, 255)
    fun grey(v: Int, alpha: Float = 1f) = Color.argb((alpha * 255).toInt(), v, v, v)
    fun ink(alpha: Float = 1f) = Color.argb((alpha * 255).toInt(), 0x0A, 0x0A, 0x0A)
    /** White active mark. Name kept so existing callers become monochromatic unchanged. */
    val accent get() = Color.WHITE
    val border get() = Color.rgb(0x2A, 0x2A, 0x2A)
    val separator get() = Color.rgb(0x24, 0x24, 0x24)

    /** Legacy flag from the editor; solid surfaces ignore it. */
    var boost = false

    fun dp(ctx: Context, v: Float) = v * ctx.resources.displayMetrics.density
    fun sp(ctx: Context, v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, ctx.resources.displayMetrics)

    fun typeface(ctx: Context): Typeface = com.mehedi.fndrcam.AppFonts.regular(ctx)
    fun typefaceMedium(ctx: Context): Typeface = com.mehedi.fndrcam.AppFonts.medium(ctx)
    fun typefaceSemiBold(ctx: Context): Typeface = com.mehedi.fndrcam.AppFonts.semiBold(ctx)
    fun typefaceBold(ctx: Context): Typeface = com.mehedi.fndrcam.AppFonts.bold(ctx)
}

/** One fixed grain tile shared by every View-side matte surface. */
object MatteGrain {
    val tile: List<Triple<Float, Float, Boolean>> by lazy {
        var s = 0x2F6E2B1
        fun next(): Float {
            s = s * 1103515245 + 12345
            return ((s ushr 16) and 0x7FFF) / 32767f
        }
        List(1500) { i -> Triple(next(), next(), i % 2 == 0) }
    }
}

/**
 * The matte surface: charcoal with a subtle vertical tonal falloff, fine
 * deterministic grain, soft inner top highlight / bottom shadow (inverted
 * when recessed), thin subtle border. No translucency, no gloss, no blur.
 * Selected = tonal graphite (lighter face, white content, status dot where
 * labelled); [primaryFill] = refined off-white for the main CTA only;
 * pressed = recessed tonal step, scale 0.97.
 * Shapes: circle, pill, sheet, rounded.
 */
class MatteDrawable(private val ctx: Context, private val shape: Int, private val radiusDp: Float = MatteTokens.CARD_RADIUS) : Drawable() {
    companion object { const val CIRCLE = 0; const val PILL = 1; const val SHEET = 2; const val ROUNDED = 3 }

    var selectedFill = false
        set(v) { field = v; invalidateSelf() }
    /** Refined off-white face, reserved for the main CTA (Save/Done/positive). */
    var primaryFill = false
        set(v) { field = v; invalidateSelf() }
    /** Charcoal fill with a white ring (look cards, where a white fill would swamp the thumbnail). */
    var selectedRing = false
        set(v) { field = v; invalidateSelf() }
    var pressedFill = false
        set(v) { field = v; invalidateSelf() }
    /** Recessed well (segmented track, grooves): darker solid, same thin border. */
    var recessed = false
        set(v) { field = v; invalidateSelf() }
    private var alphaFactor = 255
    /** Insets the visible shape inside the touch target (44dp circle in a 48dp view). */
    var insetPx = 0f

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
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
        // Tonal falloff only (top -> bottom), matching the Compose tokens:
        // raised #242424->#161616, sheet #1B1B1B->#101010, recessed/pressed
        // #0D0D0D->#191919, selected tonal graphite #383838->#282828,
        // primary CTA refined off-white #F7F7F7->#E2E2E2.
        val (top, bottom) = when {
            primaryFill && pressedFill -> 0xE8E8E8 to 0xD2D2D2
            primaryFill -> 0xF7F7F7 to 0xE2E2E2
            selectedFill && pressedFill -> 0x2E2E2E to 0x232323
            selectedFill -> 0x363636 to 0x282828
            recessed || pressedFill -> 0x0D0D0D to 0x191919
            shape == SHEET -> 0x181818 to 0x0E0E0E
            else -> 0x202020 to 0x121212
        }
        fill.shader = LinearGradient(
            0f, rect.top, 0f, rect.bottom,
            Color.rgb(top shr 16 and 0xFF, top shr 8 and 0xFF, top and 0xFF),
            Color.rgb(bottom shr 16 and 0xFF, bottom shr 8 and 0xFF, bottom and 0xFF),
            Shader.TileMode.CLAMP
        )
        fill.alpha = alphaFactor
        canvas.drawPath(path, fill)
        fill.shader = null
        canvas.save()
        canvas.clipPath(path)
        // Fine uniform micro-grain (v24): deterministic shared tile,
        // light + dark specks, clipped to the shape. Same seed/period
        // family as Compose MatteTexture so all screens share one material.
        run {
            val tilePx = MatteTokens.dp(ctx, 96f)
            val grainPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                strokeWidth = max(1f, MatteTokens.dp(ctx, 0.55f))
                strokeCap = Paint.Cap.ROUND
            }
            val lightA = if (primaryFill) 0.03f else 0.055f
            val darkA = if (primaryFill) 0.05f else 0.075f
            var oy = rect.top
            while (oy < rect.bottom) {
                var ox = rect.left
                while (ox < rect.right) {
                    for ((fx, fy, isLight) in MatteGrain.tile) {
                        grainPaint.color = if (isLight)
                            Color.argb((lightA * alphaFactor).toInt(), 255, 255, 255)
                        else Color.argb((darkA * alphaFactor).toInt(), 0, 0, 0)
                        canvas.drawPoint(ox + fx * tilePx, oy + fy * tilePx, grainPaint)
                    }
                    ox += tilePx
                }
                oy += tilePx
            }
            // Gentle edge ambient occlusion: inset strokes fading inward.
            val aoPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
            for (i in 1..2) {
                val inset = MatteTokens.dp(ctx, 1.6f * i)
                if (rect.width() <= inset * 2 || rect.height() <= inset * 2) break
                val inner = RectF(rect.left + inset, rect.top + inset, rect.right - inset, rect.bottom - inset)
                val ip = Path()
                when (shape) {
                    CIRCLE -> ip.addOval(inner, Path.Direction.CW)
                    PILL -> { val r = inner.height() / 2f; ip.addRoundRect(inner, r, r, Path.Direction.CW) }
                    SHEET -> { val r = MatteTokens.dp(ctx, MatteTokens.SHEET_RADIUS)
                        ip.addRoundRect(inner, floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f), Path.Direction.CW) }
                    else -> { val r = MatteTokens.dp(ctx, radiusDp); ip.addRoundRect(inner, r, r, Path.Direction.CW) }
                }
                aoPaint.strokeWidth = MatteTokens.dp(ctx, 1.4f)
                aoPaint.color = Color.argb(((if (primaryFill) 0.08f else 0.16f) * (1f - i * 0.38f) * alphaFactor).toInt(), 0, 0, 0)
                canvas.drawPath(ip, aoPaint)
            }
        }
        // Physical inner edge: raised = top highlight + bottom shade;
        // recessed/pressed inverts; light faces shade in dark.
        run {
            val band = min(rect.height() * 0.34f, MatteTokens.dp(ctx, 14f))
            val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = MatteTokens.dp(ctx, 1.4f)
            }
            val isRecessed = recessed || pressedFill
            edgePaint.color = when {
                isRecessed && !primaryFill -> Color.argb((0.42f * alphaFactor).toInt(), 0, 0, 0)
                primaryFill -> Color.argb((0.55f * alphaFactor).toInt(), 255, 255, 255)
                selectedFill -> Color.argb((0.13f * alphaFactor).toInt(), 255, 255, 255)
                else -> Color.argb((0.075f * alphaFactor).toInt(), 255, 255, 255)
            }
            canvas.save(); canvas.clipRect(rect.left, rect.top, rect.right, rect.top + band)
            canvas.drawPath(path, edgePaint); canvas.restore()
            edgePaint.color = when {
                isRecessed && !primaryFill -> Color.argb((0.075f * alphaFactor).toInt(), 255, 255, 255)
                primaryFill -> Color.argb((0.16f * alphaFactor).toInt(), 0, 0, 0)
                else -> Color.argb((0.34f * alphaFactor).toInt(), 0, 0, 0)
            }
            canvas.save(); canvas.clipRect(rect.left, rect.bottom - band, rect.right, rect.bottom)
            canvas.drawPath(path, edgePaint); canvas.restore()
        }
        edge.strokeWidth = if (selectedRing) hair * 2f else hair
        edge.color = when {
            selectedRing -> Color.rgb(0x9A, 0x9A, 0x9A)
            primaryFill -> Color.rgb(0xCF, 0xCF, 0xCF)
            selectedFill -> Color.rgb(0x4A, 0x4A, 0x4A)
            else -> MatteTokens.border
        }
        edge.alpha = alphaFactor
        canvas.drawPath(path, edge) // stroke centred on the edge, clipped = inner hairline
        canvas.restore()
    }

    override fun setAlpha(alpha: Int) { alphaFactor = alpha; fill.alpha = alpha; invalidateSelf() }
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.OPAQUE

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

/** Shared press behaviour: scale 0.97 over 120 ms, face darkens, light haptic tick. */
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

    /** Main-CTA off-white face (Save/Done); selected alone is tonal graphite. */
    var isPrimary: Boolean = false
        set(v) { field = v; bg.primaryFill = v; applyTint() }

    override fun setSelected(selected: Boolean) {
        super.setSelected(selected)
        bg.selectedFill = selected
        applyTint()
        invalidate()
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        applyTint()
    }

    private fun applyTint() {
        val c = when {
            !isEnabled -> MatteTokens.white(MatteTokens.DISABLED_ALPHA)
            isPrimary -> MatteTokens.ink()
            isSelected -> Color.WHITE
            else -> MatteTokens.white(MatteTokens.CONTENT_ALPHA)
        }
        imageTintList = ColorStateList.valueOf(c)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (isSelected && !isPrimary && isEnabled) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
            canvas.drawCircle(width / 2f, height - MatteTokens.dp(context, 7f),
                MatteTokens.dp(context, 1.75f), p)
        }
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
        setPadding(pad, 0, pad, 0)
        minimumHeight = MatteTokens.dp(ctx, MatteTokens.TOUCH).toInt()
        val s = MatteTokens.dp(ctx, 20f).toInt()
        addView(icon, LayoutParams(s, s).apply { marginEnd = MatteTokens.dp(ctx, 6f).toInt() })
        val col = LinearLayout(ctx).apply { orientation = VERTICAL }
        label.textSize = MatteTokens.TYPE_BODY
        label.typeface = MatteTokens.typefaceSemiBold(ctx)
        label.letterSpacing = MatteTokens.TRACK_LABEL
        label.includeFontPadding = false
        label.maxLines = 1
        label.ellipsize = android.text.TextUtils.TruncateAt.END
        subtitle.textSize = MatteTokens.TYPE_CAPTION
        subtitle.typeface = MatteTokens.typeface(ctx)
        subtitle.letterSpacing = MatteTokens.TRACK_LABEL
        subtitle.includeFontPadding = false
        subtitle.maxLines = 1
        subtitle.ellipsize = android.text.TextUtils.TruncateAt.END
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

    /** Main-CTA off-white face (Save/Done/positive); selected alone is tonal graphite. */
    var isPrimary: Boolean = false
        set(v) { field = v; bg.primaryFill = v; setColors() }

    override fun setSelected(selected: Boolean) {
        super.setSelected(selected)
        bg.selectedFill = selected
        setColors()
    }

    private fun setColors() {
        val main = when {
            isPrimary -> MatteTokens.ink()
            isSelected -> Color.WHITE
            else -> MatteTokens.white(MatteTokens.CONTENT_ALPHA)
        }
        val sec = when {
            isPrimary -> MatteTokens.ink(0.6f)
            isSelected -> MatteTokens.white(0.72f)
            else -> MatteTokens.white(MatteTokens.SECONDARY_ALPHA)
        }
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
        typeface = MatteTokens.typefaceSemiBold(ctx)
        letterSpacing = MatteTokens.TRACK_LABEL
        includeFontPadding = false
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
        val p = MatteTokens.dp(ctx, 16f).toInt()
        setPadding(p, 0, p, 0)
        minHeight = MatteTokens.dp(ctx, 36f).toInt()
        minWidth = MatteTokens.dp(ctx, 48f).toInt()
        isClickable = true
        isFocusable = true
        refresh()
    }

    /** Main-CTA off-white face; selected alone is tonal graphite. */
    var isPrimary: Boolean = false
        set(v) { field = v; bg.primaryFill = v; refresh() }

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
            isPrimary -> MatteTokens.ink()
            isSelected -> Color.WHITE
            else -> MatteTokens.white(MatteTokens.CONTENT_ALPHA)
        })
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (isEnabled) mattePress(bg, event)
        return super.onTouchEvent(event)
    }
}

/** Matte segmented control: recessed track, tonal graphite selection + white text. */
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
                typeface = MatteTokens.typefaceSemiBold(context)
                letterSpacing = MatteTokens.TRACK_LABEL
                includeFontPadding = false
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                minHeight = MatteTokens.dp(context, 40f).toInt()
                val p = MatteTokens.dp(context, 16f).toInt()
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
            t.setTextColor(if (on) Color.WHITE else MatteTokens.white(MatteTokens.SECONDARY_ALPHA + 0.1f))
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
        handle.background = MatteDrawable(ctx, MatteDrawable.PILL).apply { pressedFill = true }
        handle.alpha = 1f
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

/**
 * Matte monochromatic ON/OFF sliding switch: solid recessed charcoal track with a thin
 * border, solid raised charcoal thumb with a 4x4 dot grip, OFF muted grey / ON white
 * inside the track (no glow, no colour). Tap or drag; thumb springs, haptic tick.
 */
class MatteSwitch @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {
    var onToggle: ((Boolean) -> Unit)? = null
    var checked: Boolean = false
        set(v) { if (field != v) { field = v; animateTo(if (v) 1f else 0f) } }
    private var fraction = 0f
    private var anim: ValueAnimator? = null
    private var downX = 0f
    private var startFraction = 0f
    private var dragging = false
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = com.mehedi.fndrcam.AppFonts.medium(ctx)
        textAlign = Paint.Align.CENTER
    }
    init {
        isClickable = true
        isFocusable = true
        minimumWidth = MatteTokens.dp(ctx, 88f).toInt()
        minimumHeight = MatteTokens.dp(ctx, 48f).toInt()
    }

    fun setChecked(v: Boolean, animate: Boolean = true) {
        checked = v
        if (!animate) { anim?.cancel(); fraction = if (v) 1f else 0f; invalidate() }
    }

    private fun animateTo(target: Float) {
        anim?.cancel()
        if (MatteTokens.animScale(context) == 0f) { fraction = target; invalidate(); return }
        anim = ValueAnimator.ofFloat(fraction, target).apply {
            duration = MatteTokens.dur(context, 260)
            interpolator = OvershootInterpolator(0.9f)
            addUpdateListener { fraction = (it.animatedValue as Float).coerceIn(-0.04f, 1.04f); invalidate() }
            start()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(
            resolveSize(MatteTokens.dp(context, 88f).toInt(), widthMeasureSpec),
            resolveSize(MatteTokens.dp(context, 48f).toInt(), heightMeasureSpec)
        )
    }

    override fun onDraw(canvas: Canvas) {
        val d = resources.displayMetrics.density
        val trackH = 40f * d
        val top = (height - trackH) / 2f
        val track = RectF(0f, top, width.toFloat(), top + trackH)
        val radius = 10f * d
        val alpha = if (isEnabled) 255 else 97
        // solid recessed track + thin border
        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.color = Color.rgb(0x0E, 0x0E, 0x0E)
        paint.alpha = alpha
        canvas.drawRoundRect(track, radius, radius, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1f * d
        paint.color = MatteTokens.border
        paint.alpha = alpha
        canvas.drawRoundRect(track, radius, radius, paint)
        paint.style = Paint.Style.FILL
        canvas.save()
        val clip = Path().apply { addRoundRect(track, radius, radius, Path.Direction.CW) }
        canvas.clipPath(clip)
        // labels opposite the thumb: ON white, OFF muted grey
        val f = fraction.coerceIn(0f, 1f)
        textPaint.textSize = 11f * d
        val baseline = track.centerY() - (textPaint.descent() + textPaint.ascent()) / 2f
        textPaint.color = Color.WHITE
        textPaint.alpha = (alpha * f).toInt()
        canvas.drawText("ON", width * 0.25f, baseline, textPaint)
        textPaint.color = Color.rgb(0x8A, 0x8A, 0x8A)
        textPaint.alpha = (alpha * (1f - f)).toInt()
        canvas.drawText("OFF", width * 0.75f, baseline, textPaint)
        canvas.restore()
        // raised thumb
        val thumbW = width * 0.45f
        val travel = width - thumbW - 4f * d
        val left = 2f * d + fraction * travel
        val thumb = RectF(left, top + 2f * d, left + thumbW, track.bottom - 2f * d)
        paint.shader = null
        paint.color = Color.argb(120, 0, 0, 0)
        paint.alpha = (alpha * 0.55f).toInt()
        canvas.drawRoundRect(RectF(thumb.left, thumb.top + 3f * d, thumb.right, thumb.bottom + 3f * d),
            8f * d, 8f * d, paint)
        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.color = Color.rgb(0x26, 0x26, 0x26)
        paint.alpha = alpha
        canvas.drawRoundRect(thumb, 8f * d, 8f * d, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1f * d
        paint.color = Color.rgb(0x38, 0x38, 0x38)
        paint.alpha = alpha
        canvas.drawRoundRect(thumb, 8f * d, 8f * d, paint)
        paint.style = Paint.Style.FILL
        // 4x4 dot grip
        val dotR = 1.15f * d
        for (row in 0 until 4) for (col in 0 until 4) {
            val cx = thumb.left + thumbW * (col + 0.5f) / 4f * 0.55f + thumbW * 0.225f
            val cy = thumb.top + thumb.height() * (row + 0.5f) / 4f * 0.62f + thumb.height() * 0.19f
            paint.color = Color.argb(140, 0, 0, 0)
            canvas.drawCircle(cx, cy + dotR * 0.5f, dotR, paint)
            paint.color = Color.argb((alpha * 0.78f).toInt(), 0xB0, 0xB0, 0xB0)
            canvas.drawCircle(cx, cy, dotR, paint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x; startFraction = fraction; dragging = false
                anim?.cancel(); return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - downX
                if (abs(dx) > 6f * resources.displayMetrics.density) dragging = true
                if (dragging) {
                    val travel = width * 0.55f
                    fraction = (startFraction + dx / travel).coerceIn(0f, 1f)
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                val next = if (dragging) fraction > 0.5f else !checked
                dragging = false
                if (next != checked) {
                    checked = next
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    onToggle?.invoke(next)
                } else animateTo(if (checked) 1f else 0f)
                performClick()
                return true
            }
            MotionEvent.ACTION_CANCEL -> { dragging = false; animateTo(if (checked) 1f else 0f); return true }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean { super.performClick(); return true }
}
