package com.mehedi.fndrcam

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.widget.OverScroller
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Horizontal ruler dial (like a lens ring seen edge-on): drag or fling, it snaps to detents with
 * a haptic tick per step. An optional readout of the current value sits above the ticks.
 */
class RulerDial @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    interface Listener {
        /** Called for every detent crossed (fromUser) or when set from code. */
        fun onDialChanged(index: Int, fromUser: Boolean)
        /** The dial came to rest after a user gesture. */
        fun onDialSettled(index: Int)
    }

    var listener: Listener? = null

    private val density = resources.displayMetrics.density
    private val spacing = 9f * density
    private var count = 1
    private var labelOf: (Int) -> String = { it.toString() }
    private var majorOf: (Int) -> String? = { null }

    /** Scroll position in px: index * spacing. */
    private var offset = 0f
    var index = 0
        private set

    /** Replaces the readout (e.g. "AUTO · 1/120"); the dial still shows where manual would start. */
    var readoutOverride: String? = null
        set(value) { field = value; invalidate() }

    /** When true the ticks are dimmed (the parameter is on auto). */
    var dimmed = false
        set(value) { field = value; invalidate() }

    private val scroller = OverScroller(context)
    private var velocity: VelocityTracker? = null
    private var lastX = 0f
    private var downX = 0f
    private var dragging = false
    private var settling = false
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val minFling = ViewConfiguration.get(context).scaledMinimumFlingVelocity

    /** Needle / readout colour. */
    var accent: Int = Color.parseColor("#E9CE8C")
        set(value) { field = value; needle.color = value; invalidate() }
    /** Value readout above the ticks. */
    var showReadout = true
        set(value) { field = value; invalidate() }
    /** Draw the centre mark as a small triangle under the ticks instead of a needle line. */
    var pointer = false
        set(value) { field = value; invalidate() }
    /** Monospaced readout and labels. */
    var mono = false
        set(value) {
            field = value
            val tf = if (value) Typeface.MONOSPACE else Typeface.create("sans-serif", Typeface.NORMAL)
            labelPaint.typeface = tf
            readoutPaint.typeface = if (value) Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL) else Typeface.create("sans-serif-medium", Typeface.NORMAL)
            readoutPaint.letterSpacing = if (value) 0f else 0.08f
            invalidate()
        }
    /** Readout colour when [pointer] is on (the pointer keeps [accent]). */
    var readoutColor: Int? = null
    private val tri = android.graphics.Path()
    /** Labels under major ticks. */
    var showLabels = true
        set(value) { field = value; invalidate() }

    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#EDEAE4"); strokeWidth = 1.1f * density; strokeCap = Paint.Cap.ROUND
    }
    private val needle = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E9CE8C"); strokeWidth = 1.8f * density; strokeCap = Paint.Cap.ROUND
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#B8B3AA"); textSize = 9f * density; textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif", Typeface.NORMAL); letterSpacing = 0.04f
    }
    private val readoutPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#EDEAE4"); textSize = 14f * density; textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); letterSpacing = 0.04f
    }

    fun setItems(count: Int, index: Int, labelOf: (Int) -> String, majorOf: (Int) -> String?) {
        this.count = count.coerceAtLeast(1)
        this.labelOf = labelOf
        this.majorOf = majorOf
        scroller.forceFinished(true)
        settling = false
        setIndexInternal(index.coerceIn(0, this.count - 1), notify = false)
        offset = this.index * spacing
        invalidate()
    }

    /** Moves the dial without a gesture (e.g. after pinch zoom); ignored while the user is dragging. */
    fun setIndex(i: Int, animate: Boolean) {
        if (dragging) return
        val t = i.coerceIn(0, count - 1)
        if (animate) {
            scroller.forceFinished(true)
            index = t
            scroller.startScroll(offset.roundToInt(), 0, (t * spacing - offset).roundToInt(), 0, 220)
            settling = false
            postInvalidateOnAnimation()
        } else {
            scroller.forceFinished(true)
            index = t
            offset = t * spacing
            invalidate()
        }
    }

    private fun maxOffset() = (count - 1) * spacing

    private fun setIndexInternal(i: Int, notify: Boolean) {
        if (i == index) return
        index = i
        if (notify) {
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            listener?.onDialChanged(i, true)
        }
    }

    private fun updateFromOffset() {
        setIndexInternal((offset / spacing).roundToInt().coerceIn(0, count - 1), notify = true)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!isEnabled) return false
        if (velocity == null) velocity = VelocityTracker.obtain()
        velocity?.addMovement(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                scroller.forceFinished(true)
                settling = false
                lastX = e.x; downX = e.x
                dragging = false
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!dragging && abs(e.x - downX) > touchSlop) dragging = true
                if (dragging) {
                    offset = (offset - (e.x - lastX)).coerceIn(0f, maxOffset())
                    updateFromOffset()
                    invalidate()
                }
                lastX = e.x
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val vt = velocity
                vt?.computeCurrentVelocity(1000)
                val vx = vt?.xVelocity ?: 0f
                vt?.recycle(); velocity = null
                if (!dragging && e.actionMasked == MotionEvent.ACTION_UP) {
                    // tap on a side of the dial: step one detent that way
                    val dir = if (e.x < width / 2f) -1 else 1
                    val t = (index + dir).coerceIn(0, count - 1)
                    if (t != index) {
                        offset = t * spacing
                        setIndexInternal(t, notify = true)
                        listener?.onDialSettled(t)
                        invalidate()
                    }
                } else if (abs(vx) > minFling * 2) {
                    settling = true
                    scroller.fling(offset.roundToInt(), 0, (-vx).roundToInt(), 0, 0, maxOffset().roundToInt(), 0, 0)
                    postInvalidateOnAnimation()
                } else {
                    snap()
                }
                dragging = false
                performClick()
            }
        }
        return true
    }

    override fun performClick(): Boolean { super.performClick(); return true }

    private fun snap() {
        val target = (offset / spacing).roundToInt().coerceIn(0, count - 1)
        val dx = (target * spacing - offset).roundToInt()
        settling = true
        if (dx == 0) {
            offset = target * spacing
            settling = false
            setIndexInternal(target, notify = true)
            listener?.onDialSettled(target)
            invalidate()
        } else {
            scroller.startScroll(offset.roundToInt(), 0, dx, 0, 160)
            postInvalidateOnAnimation()
        }
    }

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) {
            offset = scroller.currX.toFloat().coerceIn(0f, maxOffset())
            if (settling) updateFromOffset()
            postInvalidateOnAnimation()
        } else if (settling) {
            // a fling ended: snap onto the nearest detent, then report rest
            val aligned = abs(offset - (offset / spacing).roundToInt() * spacing) < 1f
            if (aligned) {
                settling = false
                offset = index * spacing
                listener?.onDialSettled(index)
                invalidate()
            } else {
                snap()
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val cx = w / 2f
        val labelsH = if (showLabels) 13f * density else if (pointer) 9f * density else 2f * density
        val tickBase = h - labelsH
        val top = if (showReadout) 24f * density else 4f * density

        if (showReadout) {
            val text = readoutOverride ?: labelOf(index)
            readoutPaint.color = if (dimmed) Color.argb(150, 255, 255, 255) else (readoutColor ?: accent)
            canvas.drawText(text, cx, 17f * density, readoutPaint)
        }

        // recessed band the ruler sits in: dark top inner shadow, faint bottom highlight
        val band = Paint(Paint.ANTI_ALIAS_FLAG)
        val bandTop = top - 2f * density
        val bandBot = tickBase + 3f * density
        band.shader = LinearGradient(0f, bandTop, 0f, bandBot,
            Color.rgb(8, 8, 8), Color.rgb(23, 23, 23), Shader.TileMode.CLAMP)
        canvas.drawRoundRect(RectF(2f * density, bandTop, w - 2f * density, bandBot),
            10f * density, 10f * density, band)
        band.shader = null
        band.color = Color.argb(42, 255, 250, 238); band.strokeWidth = 1f * density
        canvas.drawLine(8f * density, bandBot - 0.5f * density, w - 8f * density, bandBot - 0.5f * density, band)

        // ticks, fading out towards the edges (engraved: dark offset under each light tick)
        val first = ((offset - cx) / spacing).toInt() - 1
        val last = ((offset + cx) / spacing).toInt() + 1
        val maxLen = (tickBase - top) * 0.75f
        for (i in first..last) {
            if (i < 0 || i >= count) continue
            val x = cx + i * spacing - offset
            val d = abs(x - cx) / cx
            val fade = (1f - d * d).coerceIn(0f, 1f)
            val major = majorOf(i)
            val len = if (major != null) maxLen else maxLen * 0.5f
            val a = ((if (dimmed) 80 else 190) * fade).toInt()
            tickPaint.color = Color.BLACK; tickPaint.alpha = (a * 0.75f).toInt()
            canvas.drawLine(x, tickBase - len + 1f * density, x, tickBase + 1f * density, tickPaint)
            tickPaint.color = Color.parseColor("#EDEAE4"); tickPaint.alpha = a
            canvas.drawLine(x, tickBase - len, x, tickBase, tickPaint)
            if (showLabels && major != null && major.isNotEmpty()) {
                labelPaint.alpha = ((if (dimmed) 90 else 170) * fade).toInt()
                canvas.drawText(major, x, h - 2f * density, labelPaint)
            }
        }
        needle.alpha = if (dimmed) 150 else 255
        if (pointer) {
            val s = 4.5f * density
            val y = tickBase + 2f * density
            tri.reset()
            tri.moveTo(cx, y); tri.lineTo(cx - s, y + s * 1.3f); tri.lineTo(cx + s, y + s * 1.3f); tri.close()
            canvas.drawPath(tri, needle)
            return
        }
        // centre needle with a small marker on top
        canvas.drawLine(cx, top, cx, tickBase + 1f * density, needle)
        canvas.drawCircle(cx, top, 2.6f * density, needle)
    }
}
