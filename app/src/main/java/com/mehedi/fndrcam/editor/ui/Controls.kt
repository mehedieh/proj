package com.mehedi.fndrcam.editor.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.SweepGradient
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.Bundle
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import com.mehedi.fndrcam.editor.Spline
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Precision slider: [icon] Label (reset) ............ value
 *                   |||||||||||||[====]|||||||||||||||||
 * Fill runs from zero (or the minimum) to the thumb. Drag to change; move the finger up/down away
 * from the track for fine control; double-tap resets; haptic tick at zero and on detents.
 */
class EditSlider @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {

    var label = ""
    var glyph = ""                  // small leading symbol (keeps the row compact)
    var min = -100f
    var max = 100f
    var def = 0f
    var decimals = 0
    var suffix = ""
    var value = 0f
        private set
    /** value, finished (finger lifted / reset). */
    var onChange: ((Float, Boolean) -> Unit)? = null

    private val d = resources.displayMetrics.density
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = MatteTokens.sp(ctx, MatteTokens.TYPE_BODY); typeface = MatteTokens.typefaceMedium(ctx)
        letterSpacing = MatteTokens.TRACK_LABEL
        color = MatteTokens.white(MatteTokens.CONTENT_ALPHA)
    }
    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = MatteTokens.sp(ctx, MatteTokens.TYPE_BODY); typeface = MatteTokens.typefaceSemiBold(ctx)
        letterSpacing = MatteTokens.TRACK_LABEL
        textAlign = Paint.Align.RIGHT; fontFeatureSettings = "tnum"
    }
    private val glyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = MatteTokens.sp(ctx, MatteTokens.TYPE_LABEL); typeface = MatteTokens.typefaceMedium(ctx)
        color = MatteTokens.white(MatteTokens.SECONDARY_ALPHA)
    }
    private val tick = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 1.2f * d; strokeCap = Paint.Cap.ROUND }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 2.4f * d; strokeCap = Paint.Cap.ROUND }
    private val thumbFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(16, 16, 16) }
    private val thumbEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.6f * d; color = Color.WHITE }
    private val resetPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 1.3f * d; color = MatteTokens.white(MatteTokens.SECONDARY_ALPHA)
    }
    private val resetRect = RectF()

    private var lastX = 0f
    private var downY = 0f
    private var dragging = false
    private var lastTap = 0L
    private var downOnReset = false

    init {
        isFocusable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    fun configure(label: String, glyph: String, min: Float, max: Float, def: Float, decimals: Int, suffix: String = "") {
        this.label = label; this.glyph = glyph; this.min = min; this.max = max; this.def = def
        this.decimals = decimals; this.suffix = suffix
        contentDescription = label
        invalidate()
    }

    fun setValue(v: Float) {
        val c = v.coerceIn(min, max)
        if (c == value) return
        value = c
        invalidate()
    }

    fun format(v: Float): String = if (decimals == 0) "${v.roundToInt()}$suffix"
        else String.format(Locale.US, "%.${decimals}f", v) + suffix

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // fill the row: a slider is as wide as its panel (it used to stop at 320dp on wide screens)
        val w = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) (320 * d).toInt() else MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(w, resolveSize((64 * d).toInt(), heightMeasureSpec))
    }

    private val trackL get() = paddingLeft + 8f * d
    private val trackR get() = width - paddingRight - 8f * d
    private fun xOf(v: Float) = trackL + (v - min) / (max - min) * (trackR - trackL)

    override fun onDraw(canvas: Canvas) {
        val changed = value != def
        val rowY = 22f * d
        var x = paddingLeft.toFloat()
        if (glyph.isNotEmpty()) { canvas.drawText(glyph, x, rowY, glyphPaint); x += 16f * d }
        textPaint.alpha = if (isEnabled) 230 else 97
        canvas.drawText(label, x, rowY, textPaint)
        val lw = textPaint.measureText(label)
        // reset icon: a small circular arrow, only when changed
        if (changed) {
            val cx = x + lw + 14f * d; val cy = rowY - 5f * d; val r = 5f * d
            resetRect.set(cx - r, cy - r, cx + r, cy + r)
            canvas.drawArc(resetRect, -60f, 300f, false, resetPaint)
            canvas.drawLine(cx + r * 0.5f, cy - r * 1.1f, cx + r * 0.95f, cy - r * 0.35f, resetPaint)
            resetRect.inset(-10f * d, -10f * d)
        } else resetRect.setEmpty()
        valuePaint.color = if (changed) MatteTokens.white(0.95f) else MatteTokens.white(MatteTokens.SECONDARY_ALPHA)
        canvas.drawText(format(value), width - paddingRight.toFloat(), rowY, valuePaint)

        // solid recessed groove the ticks sit in, thin border
        val ty = 46f * d
        val groove = Paint(Paint.ANTI_ALIAS_FLAG)
        groove.color = Color.rgb(0x0E, 0x0E, 0x0E)
        canvas.drawRoundRect(trackL - 6f * d, ty - 11f * d, trackR + 6f * d, ty + 11f * d,
            11f * d, 11f * d, groove)
        groove.style = Paint.Style.STROKE
        groove.color = MatteTokens.border
        groove.strokeWidth = 1f * d
        canvas.drawRoundRect(trackL - 6f * d, ty - 11f * d, trackR + 6f * d, ty + 11f * d,
            11f * d, 11f * d, groove)
        // ruler ticks (engraved: dark offset under the light tick)
        val n = 41
        val zero = if (min < 0f && max > 0f) 0f else min
        val zx = xOf(zero); val vx = xOf(value)
        for (i in 0 until n) {
            val tx = trackL + (trackR - trackL) * i / (n - 1)
            val major = i % 10 == 0
            val inFill = tx in min(zx, vx)..max(zx, vx)
            tick.color = if (inFill && changed) MatteTokens.white(0.95f) else MatteTokens.white(if (major) 0.45f else 0.22f)
            val h = if (major) 7f * d else 4.5f * d
            val engrave = tick.alpha
            tick.color = Color.argb(140, 0, 0, 0)
            canvas.drawLine(tx, ty - h + 1f * d, tx, ty + h + 1f * d, tick)
            tick.color = if (inFill && changed) MatteTokens.white(0.95f) else MatteTokens.white(if (major) 0.45f else 0.22f)
            tick.alpha = engrave
            canvas.drawLine(tx, ty - h, tx, ty + h, tick)
        }
        if (changed) {
            fill.color = MatteTokens.white(0.95f)
            canvas.drawLine(zx, ty, vx, ty, fill)
        }
        // solid charcoal pill thumb, thin border, white marker line
        val tw = 10f * d; val th = 24f * d
        thumbFill.shader = null
        thumbFill.color = Color.rgb(0x26, 0x26, 0x26)
        thumbFill.setShadowLayer(3f * d, 0f, 1.5f * d, Color.argb(160, 0, 0, 0))
        canvas.drawRoundRect(vx - tw / 2, ty - th / 2, vx + tw / 2, ty + th / 2, tw / 2, tw / 2, thumbFill)
        thumbFill.clearShadowLayer()
        thumbEdge.color = Color.rgb(0x3A, 0x3A, 0x3A)
        canvas.drawRoundRect(vx - tw / 2, ty - th / 2, vx + tw / 2, ty + th / 2, tw / 2, tw / 2, thumbEdge)
        val marker = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE; strokeWidth = 1.6f * d; strokeCap = Paint.Cap.ROUND
        }
        canvas.drawLine(vx, ty - 6f * d, vx, ty + 6f * d, marker)
    }

    private val slop = android.view.ViewConfiguration.get(ctx).scaledTouchSlop.toFloat()
    private var downX = 0f
    /** true once the gesture is known to be a scroll of the panel: the value must not change. */
    private var scrolling = false

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!isEnabled) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // don't grab yet: the panel must still be able to scroll from here
                downOnReset = resetRect.contains(e.x, e.y)
                lastX = e.x; downX = e.x; downY = e.y; dragging = false; scrolling = false
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (scrolling) return false
                if (!dragging) {
                    val tdx = abs(e.x - downX); val tdy = abs(e.y - downY)
                    if (tdy > slop && tdy >= tdx * 0.8f) {
                        // vertical: hand the gesture to the scrolling panel, value unchanged
                        scrolling = true
                        parent?.requestDisallowInterceptTouchEvent(false)
                        return false
                    }
                    if (tdx > slop && tdx > tdy * 1.5f) {
                        dragging = true
                        lastX = e.x          // start from here: no jump by the slop distance
                        parent?.requestDisallowInterceptTouchEvent(true)
                        return true
                    }
                    return true
                }
                val dx = e.x - lastX
                if (dragging) {
                    // fine mode: the further the finger is from the row vertically, the slower
                    val away = abs(e.y - height / 2f)
                    val k = if (away > 56f * d) 0.25f else 1f
                    val dv = dx / (trackR - trackL) * (max - min) * k
                    setFromUser(value + dv, finished = false)
                    lastX = e.x
                }
            }
            MotionEvent.ACTION_UP -> {
                if (scrolling) { scrolling = false; return false }
                if (downOnReset && resetRect.contains(e.x, e.y)) { reset(); return true }
                if (dragging) onChange?.invoke(value, true)
                else {
                    // a still tap: double tap resets
                    val now = System.currentTimeMillis()
                    if (now - lastTap < 300) { reset(); lastTap = 0 } else lastTap = now
                }
                dragging = false
                performClick()
            }
            MotionEvent.ACTION_CANCEL -> { if (dragging) onChange?.invoke(value, true); dragging = false; scrolling = false }
        }
        return true
    }

    override fun performClick(): Boolean { super.performClick(); return true }

    private fun quantise(v: Float): Float {
        val q = if (decimals == 0) 1f else if (decimals == 1) 0.1f else 0.01f
        return (v / q).roundToInt() * q
    }

    private fun setFromUser(v: Float, finished: Boolean) {
        val nv = quantise(v.coerceIn(min, max))
        if (nv == value) return
        val crossedZero = (value < def && nv >= def) || (value > def && nv <= def)
        val detent = if (decimals == 0) ((value / 10f).toInt() != (nv / 10f).toInt()) else false
        value = nv
        if (crossedZero) performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        else if (detent) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        invalidate()
        onChange?.invoke(nv, finished)
    }

    private fun reset() {
        value = def
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        invalidate()
        onChange?.invoke(def, true)
    }

    // ---- accessibility: adjustable with scroll actions ----
    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = "android.widget.SeekBar"
        info.contentDescription = "$label, ${format(value)}"
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
        info.rangeInfo = AccessibilityNodeInfo.RangeInfo.obtain(AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_FLOAT, min, max, value)
    }

    override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean {
        val step = (max - min) / 50f
        when (action) {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> { setFromUser(value + step, true); return true }
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> { setFromUser(value - step, true); return true }
        }
        return super.performAccessibilityAction(action, arguments)
    }
}

/** Tone curve editor: tap to add a point, drag to move, drag a point out of the box to delete it. */
class CurveView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {
    var points: List<Pair<Float, Float>> = listOf(0f to 0f, 1f to 1f)
        set(v) { field = v.sortedBy { it.first }; invalidate() }
    var channelColor = Color.WHITE
    private val cSlop = android.view.ViewConfiguration.get(ctx).scaledTouchSlop.toFloat()
    private var cDownX = 0f
    private var cDownY = 0f
    private var cMoved = false
        set(v) { field = v; invalidate() }
    /** points, finished */
    var onChange: ((List<Pair<Float, Float>>, Boolean) -> Unit)? = null

    private val d = resources.displayMetrics.density
    private val grid = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = MatteTokens.white(0.12f); strokeWidth = 1f * d }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f * d }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private var active = -1

    init { contentDescription = "Tone curve. Tap to add a point, drag to move it." }

    private val box get() = RectF(10f * d, 10f * d, width - 10f * d, height - 10f * d)

    override fun onDraw(canvas: Canvas) {
        val b = box
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(0x14, 0x14, 0x14) }
        canvas.drawRoundRect(b, 12f * d, 12f * d, bg)
        bg.style = Paint.Style.STROKE; bg.strokeWidth = 1f * d; bg.color = MatteTokens.border
        canvas.drawRoundRect(b, 12f * d, 12f * d, bg)
        for (i in 0..4) {
            val x = b.left + b.width() * i / 4f; val y = b.top + b.height() * i / 4f
            canvas.drawLine(x, b.top, x, b.bottom, grid); canvas.drawLine(b.left, y, b.right, y, grid)
        }
        val s = Spline.sample(points, 128)
        path.reset()
        for (i in s.indices) {
            val x = b.left + b.width() * i / (s.size - 1f)
            val y = b.bottom - b.height() * s[i]
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        line.color = channelColor
        canvas.drawPath(path, line)
        for ((i, p) in points.withIndex()) {
            val cx = b.left + b.width() * p.first; val cy = b.bottom - b.height() * p.second
            dot.style = Paint.Style.FILL
            dot.color = if (i == active) Color.WHITE else Color.rgb(0x9A, 0x9A, 0x9A)
            canvas.drawCircle(cx, cy, if (i == active) 6f * d else 5f * d, dot)
            dot.style = Paint.Style.STROKE; dot.strokeWidth = 1f * d; dot.color = Color.BLACK
            canvas.drawCircle(cx, cy, if (i == active) 6f * d else 5f * d, dot)
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val b = box
        val fx = ((e.x - b.left) / b.width())
        val fy = ((b.bottom - e.y) / b.height())
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                cDownX = e.x; cDownY = e.y; cMoved = false
                active = points.indices.minByOrNull { hypot(points[it].first - fx, points[it].second - fy) } ?: -1
                if (active >= 0 && hypot(points[active].first - fx, points[active].second - fy) <= 0.1f) {
                    // started on a point: it's a drag of that point
                    parent?.requestDisallowInterceptTouchEvent(true)
                } else active = -1       // elsewhere: wait — a tap adds a point, a vertical swipe scrolls
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (active < 0) {
                    if (hypot(e.x - cDownX, e.y - cDownY) > cSlop) { cMoved = true; return false }
                    return true
                }
                val outside = fy < -0.12f || fy > 1.12f
                val isEnd = active == 0 || active == points.size - 1
                if (outside && !isEnd && points.size > 2) {
                    points = points.filterIndexed { i, _ -> i != active }
                    active = -1
                    performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    onChange?.invoke(points, false)
                    return true
                }
                val lo = if (active > 0) points[active - 1].first + 0.01f else 0f
                val hi = if (active < points.size - 1) points[active + 1].first - 0.01f else 1f
                val nx = if (isEnd) points[active].first else fx.coerceIn(lo, hi)
                val l = points.toMutableList()
                l[active] = nx to fy.coerceIn(0f, 1f)
                points = l
                onChange?.invoke(points, false)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (active < 0 && !cMoved && e.actionMasked == MotionEvent.ACTION_UP) {
                    // tap on the curve area: add a point on the curve under the finger
                    val s = Spline.sample(points, 256)
                    val nx = fx.coerceIn(0.01f, 0.99f)
                    if (points.none { abs(it.first - nx) < 0.03f }) {
                        points = points + (nx to s[(nx * 255).toInt()])
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        onChange?.invoke(points, true)
                    }
                    performClick()
                    return true
                }
                val wasDragging = active >= 0
                active = -1
                invalidate()
                if (wasDragging) onChange?.invoke(points, true)
                performClick()
            }
        }
        return true
    }

    override fun performClick(): Boolean { super.performClick(); return true }
}

/** Colour-grading wheel: angle = hue, distance from centre = saturation. */
class ColorWheelView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {
    var hue = 0f
        private set
    var sat = 0f
        private set
    var title = ""
    /** hue (0..360), saturation (0..100), finished */
    var onChange: ((Float, Float, Boolean) -> Unit)? = null

    private val d = resources.displayMetrics.density
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shade = Paint(Paint.ANTI_ALIAS_FLAG)
    private val knob = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f * d; color = Color.WHITE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = MatteTokens.sp(ctx, MatteTokens.TYPE_CAPTION); typeface = MatteTokens.typefaceMedium(ctx)
        letterSpacing = MatteTokens.TRACK_LABEL; fontFeatureSettings = "tnum"
        color = MatteTokens.white(MatteTokens.SECONDARY_ALPHA)
        textAlign = Paint.Align.CENTER
    }
    private var lastTap = 0L

    fun set(h: Float, s: Float) { hue = h; sat = s; invalidate() }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = resolveSize((100 * d).toInt(), widthMeasureSpec)
        setMeasuredDimension(w, resolveSize(w + (18 * d).toInt(), heightMeasureSpec))
    }

    private fun radius() = min(width.toFloat(), height - 18f * d) / 2f - 4f * d

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f; val r = radius(); val cy = r + 4f * d
        ring.shader = SweepGradient(cx, cy, intArrayOf(Color.RED, Color.MAGENTA, Color.BLUE, Color.CYAN, Color.GREEN, Color.YELLOW, Color.RED), null)
        canvas.drawCircle(cx, cy, r, ring)
        shade.shader = RadialGradient(cx, cy, r, intArrayOf(Color.rgb(40, 40, 40), Color.argb(150, 40, 40, 40), Color.argb(0, 40, 40, 40)),
            floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, r, shade)
        val a = Math.toRadians(-hue.toDouble())
        val kr = r * sat / 100f
        canvas.drawCircle(cx + (cos(a) * kr).toFloat(), cy + (sin(a) * kr).toFloat(), 7f * d, knob)
        canvas.drawText(if (sat > 0f) "$title ${hue.roundToInt()}° · ${sat.roundToInt()}" else title, cx, height - 3f * d, text)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val cx = width / 2f; val r = radius(); val cy = r + 4f * d
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                wDownX = e.x; wDownY = e.y; wMoved = false
                // grab only when starting on the handle; elsewhere a tap sets, a swipe scrolls the panel
                val a = Math.toRadians(hue.toDouble())
                val hx = cx + (cos(a) * sat / 100f * r).toFloat(); val hy = cy - (sin(a) * sat / 100f * r).toFloat()
                wGrab = hypot(e.x - hx, e.y - hy) < 26f * d
                if (wGrab) parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> {
                if (wGrab) update(e.x - cx, e.y - cy, r, false)
                else if (hypot(e.x - wDownX, e.y - wDownY) > wSlop) { wMoved = true; return false }
            }
            MotionEvent.ACTION_UP -> {
                if (wGrab) onChange?.invoke(hue, sat, true)
                else if (!wMoved) {
                    val now = System.currentTimeMillis()
                    if (now - lastTap < 300) { set(hue, 0f); onChange?.invoke(hue, 0f, true); lastTap = 0 }
                    else { lastTap = now; update(e.x - cx, e.y - cy, r, false); onChange?.invoke(hue, sat, true) }
                }
                wGrab = false
                performClick()
            }
            MotionEvent.ACTION_CANCEL -> { if (wGrab) onChange?.invoke(hue, sat, true); wGrab = false }
        }
        return true
    }

    override fun performClick(): Boolean { super.performClick(); return true }

    private val wSlop = android.view.ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private var wDownX = 0f
    private var wDownY = 0f
    private var wMoved = false
    private var wGrab = false

    private fun update(dx: Float, dy: Float, r: Float, done: Boolean) {
        var h = Math.toDegrees(atan2(-dy.toDouble(), dx.toDouble())).toFloat()
        if (h < 0) h += 360f
        val s = (hypot(dx, dy) / r * 100f).coerceIn(0f, 100f)
        hue = h; sat = s
        invalidate()
        onChange?.invoke(h, s, done)
    }
}

/** RGB + luminance histogram with clipping markers. */
class RgbHistogramView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {
    private var data: Array<IntArray>? = null
    private val d = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    var clipHigh = false
        private set
    var clipLow = false
        private set

    fun set(h: Array<IntArray>) {
        data = h
        val total = max(1, h[3].sum())
        clipHigh = h[3][63] > total * 0.01f || h[0][63] > total * 0.01f || h[2][63] > total * 0.01f
        clipLow = h[3][0] > total * 0.02f
        contentDescription = "Histogram" + (if (clipHigh) ", highlights clipped" else "") + (if (clipLow) ", shadows clipped" else "")
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat(); val ht = height.toFloat()
        // solid charcoal panel behind the (functional RGB) histogram
        p.style = Paint.Style.FILL; p.color = Color.rgb(0x14, 0x14, 0x14)
        canvas.drawRoundRect(0f, 0f, w, ht, 10f * d, 10f * d, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = 1f * d; p.color = MatteTokens.border
        canvas.drawRoundRect(0f, 0f, w, ht, 10f * d, 10f * d, p)
        p.style = Paint.Style.FILL
        val h = data ?: return
        var peak = 1
        for (c in 0..3) for (i in 1 until 63) peak = max(peak, h[c][i])
        val colors = intArrayOf(Color.argb(140, 255, 70, 60), Color.argb(140, 70, 220, 90), Color.argb(140, 70, 120, 255), Color.argb(110, 255, 255, 255))
        for (c in 0..3) {
            path.reset(); path.moveTo(0f, ht)
            for (i in 0 until 64) path.lineTo(w * i / 63f, ht - ht * min(1f, h[c][i].toFloat() / peak))
            path.lineTo(w, ht); path.close()
            p.color = colors[c]
            canvas.drawPath(path, p)
        }
        // clipping markers: small triangles in the corners
        if (clipLow) { p.color = Color.rgb(59, 130, 246); canvas.drawRect(0f, 0f, 6f * d, 6f * d, p) }
        if (clipHigh) { p.color = Color.rgb(255, 59, 48); canvas.drawRect(w - 6f * d, 0f, w, 6f * d, p) }
    }
}
