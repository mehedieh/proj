package com.mehedi.fndrcam

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import kotlin.math.roundToInt

/**
 * White balance pad: left/right = colour temperature (cool to warm), up/down = tint
 * (magenta to green). Drag the knob; double-tap for auto white balance.
 */
class WbPadView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    /** kelvin null = auto. done = finger lifted. */
    var listener: ((kelvin: Int?, tint: Int, done: Boolean) -> Unit)? = null

    companion object {
        const val K_MIN = 2300
        const val K_MAX = 9000
        const val TINT_MAX = 50
    }

    var kelvin: Int? = null
        private set
    var tint = 0
        private set

    private val density = resources.displayMetrics.density
    private val rect = RectF()
    private val clip = Path()
    private val accent = Color.parseColor("#D71921")
    private var lastStepK = 0
    private var lastStepT = 0

    private val tempPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tintPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shade = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(70, 0, 0, 0) }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(60, 255, 255, 255); strokeWidth = 1f * density
    }
    private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 1f * density; color = Color.argb(70, 255, 255, 255)
    }
    private val knobFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(90, 255, 255, 255) }
    private val knobRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 1.5f * density; color = Color.WHITE
    }
    private val knobDot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDoubleTap(e: MotionEvent): Boolean {
            kelvin = null; tint = 0
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            listener?.invoke(null, 0, true)
            invalidate()
            return true
        }
    })

    fun setValue(k: Int?, t: Int) {
        kelvin = k?.coerceIn(K_MIN, K_MAX)
        tint = t.coerceIn(-TINT_MAX, TINT_MAX)
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val inset = 1f * density
        rect.set(inset, inset, w - inset, h - inset)
        val r = 18f * density
        clip.reset()
        clip.addRoundRect(rect, r, r, Path.Direction.CW)
        tempPaint.shader = LinearGradient(
            rect.left, 0f, rect.right, 0f,
            intArrayOf(Color.parseColor("#3B5BFF"), Color.parseColor("#6E7BD9"), Color.parseColor("#3A3A3A"),
                Color.parseColor("#D99A4E"), Color.parseColor("#FF8A1F")),
            null, Shader.TileMode.CLAMP
        )
        tintPaint.shader = LinearGradient(
            0f, rect.top, 0f, rect.bottom,
            intArrayOf(Color.argb(150, 200, 60, 230), Color.argb(0, 0, 0, 0), Color.argb(150, 40, 200, 110)),
            null, Shader.TileMode.CLAMP
        )
    }

    private fun xFor(k: Int) = rect.left + (k - K_MIN).toFloat() / (K_MAX - K_MIN) * rect.width()
    private fun yFor(t: Int) = rect.centerY() - t.toFloat() / TINT_MAX * rect.height() / 2f

    override fun onDraw(canvas: Canvas) {
        canvas.save()
        canvas.clipPath(clip)
        canvas.drawRect(rect, tempPaint)
        canvas.drawRect(rect, tintPaint)
        canvas.drawRect(rect, shade)
        canvas.drawLine(rect.centerX(), rect.top, rect.centerX(), rect.bottom, linePaint)
        canvas.drawLine(rect.left, rect.centerY(), rect.right, rect.centerY(), linePaint)
        // dot grid
        val step = 14f * density
        dotPaint.alpha = 40
        var y = rect.top + step / 2f
        while (y < rect.bottom) {
            var x = rect.left + step / 2f
            while (x < rect.right) { canvas.drawCircle(x, y, 0.9f * density, dotPaint); x += step }
            y += step
        }
        canvas.restore()
        canvas.drawPath(clip, border)

        val k = kelvin
        val kx = if (k == null) rect.centerX() else xFor(k)
        val ky = if (k == null) rect.centerY() else yFor(tint)
        val r = 13f * density
        if (k == null) {
            knobRing.alpha = 110
            canvas.drawCircle(kx, ky, r, knobRing)
        } else {
            knobRing.alpha = 255
            canvas.drawCircle(kx, ky, r, knobFill)
            canvas.drawCircle(kx, ky, r, knobRing)
            canvas.drawCircle(kx, ky, 3f * density, knobDot)
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!isEnabled) return false
        gestures.onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                if (rect.width() <= 0f) return true
                val fx = ((e.x - rect.left) / rect.width()).coerceIn(0f, 1f)
                val fy = ((e.y - rect.centerY()) / (rect.height() / 2f)).coerceIn(-1f, 1f)
                val nk = ((K_MIN + fx * (K_MAX - K_MIN)) / 50f).roundToInt() * 50
                val nt = (-fy * TINT_MAX).roundToInt()
                val moved = e.actionMasked == MotionEvent.ACTION_MOVE
                if (moved || kelvin != null) {
                    kelvin = nk; tint = nt
                    if (nk / 250 != lastStepK || nt / 10 != lastStepT) {
                        lastStepK = nk / 250; lastStepT = nt / 10
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    }
                    listener?.invoke(nk, nt, !moved)
                    invalidate()
                }
                if (!moved) performClick()
            }
            MotionEvent.ACTION_CANCEL -> listener?.invoke(kelvin, tint, true)
        }
        return true
    }

    override fun performClick(): Boolean { super.performClick(); return true }
}
