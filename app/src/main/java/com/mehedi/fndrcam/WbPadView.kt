package com.mehedi.fndrcam

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Shader
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.RectF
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
    private val pale = Color.parseColor("#E9CE8C")
    private var lastStepK = 0
    private var lastStepT = 0

    // reference temperature panel: olive fill, pale-yellow type, thin track, crosshair thumb
    private val panel = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#26220F") }
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(90, 233, 206, 140); strokeWidth = 1.4f * density; strokeCap = Paint.Cap.ROUND
    }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(70, 233, 206, 140); strokeWidth = 1f * density; strokeCap = Paint.Cap.ROUND
    }
    private val crossPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = pale; strokeWidth = 2f * density; strokeCap = Paint.Cap.ROUND
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = pale; textSize = 13f * density
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val dimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(165, 233, 206, 140); textSize = 10.5f * density
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    }
    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = pale; textSize = 24f * density; textAlign = Paint.Align.RIGHT
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    }
    private val endPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(140, 233, 206, 140); textSize = 9.5f * density
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    }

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
        rect.set(0f, 0f, w.toFloat(), h.toFloat())
        val r = 24f * density
        clip.reset()
        clip.addRoundRect(rect, r, r, Path.Direction.CW)
    }

    private fun trackLeft() = rect.left + 18f * density
    private fun trackRight() = rect.right - 18f * density
    private fun trackY() = rect.top + rect.height() * 0.72f
    private fun xFor(k: Int) = trackLeft() + (k - K_MIN).toFloat() / (K_MAX - K_MIN) * (trackRight() - trackLeft())
    private fun yFor(t: Int) = trackY() - t.toFloat() / TINT_MAX * 10f * density

    override fun onDraw(canvas: Canvas) {
        canvas.save()
        canvas.clipPath(clip)
        panel.shader = LinearGradient(0f, rect.top, 0f, rect.bottom,
            Color.parseColor("#2E2913"), Color.parseColor("#1E1A0C"), Shader.TileMode.CLAMP)
        canvas.drawRect(rect, panel)
        panel.shader = LinearGradient(0f, rect.top, 0f, rect.top + rect.height() * 0.4f,
            Color.argb(36, 255, 246, 220), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        canvas.drawRect(rect, panel)
        panel.shader = null
        canvas.restore()

        val pad = 18f * density
        // tint row above, temperature label + big value, like the reference
        val tintText = "Tint  " + String.format(java.util.Locale.US, "%+.1f", tint / 100f)
        canvas.drawText(tintText, pad, rect.top + 20f * density, dimPaint)
        canvas.drawText("Temperature", pad, rect.top + 40f * density, labelPaint)
        val k = kelvin
        canvas.drawText(if (k == null) "AUTO" else "${k}k", rect.right - pad, rect.top + 40f * density, valuePaint)

        // recessed slider groove with end labels
        val y = trackY()
        val groove = Paint(Paint.ANTI_ALIAS_FLAG)
        groove.shader = LinearGradient(0f, y - 7f * density, 0f, y + 7f * density,
            Color.rgb(10, 9, 4), Color.rgb(38, 34, 16), Shader.TileMode.CLAMP)
        canvas.drawRoundRect(RectF(trackLeft() - 8f * density, y - 7f * density,
            trackRight() + 8f * density, y + 7f * density), 7f * density, 7f * density, groove)
        groove.shader = null
        groove.color = Color.argb(52, 233, 206, 140); groove.strokeWidth = 1f * density
        canvas.drawLine(trackLeft() - 4f * density, y + 6.5f * density,
            trackRight() + 4f * density, y + 6.5f * density, groove)
        canvas.drawLine(trackLeft(), y, trackRight(), y, trackPaint)
        for (i in 0..12) {
            val x = trackLeft() + (trackRight() - trackLeft()) * i / 12f
            canvas.drawLine(x, y - 3.5f * density, x, y + 3.5f * density, tickPaint)
        }
        canvas.drawText("${K_MIN}k", trackLeft(), rect.bottom - 8f * density, endPaint)
        endPaint.textAlign = Paint.Align.RIGHT
        canvas.drawText("${K_MAX}k", trackRight(), rect.bottom - 8f * density, endPaint)
        endPaint.textAlign = Paint.Align.LEFT

        // crosshair thumb; vertical offset shows tint
        val kx = if (k == null) (trackLeft() + trackRight()) / 2f else xFor(k)
        val ky = if (k == null) y else yFor(tint)
        // raised thumb disc under the crosshair
        val thumb = Paint(Paint.ANTI_ALIAS_FLAG)
        thumb.shader = android.graphics.RadialGradient(kx - 4f * density, ky - 5f * density,
            15f * density, Color.rgb(58, 52, 30), Color.rgb(24, 21, 10), Shader.TileMode.CLAMP)
        thumb.setShadowLayer(3f * density, 0f, 1.5f * density, Color.argb(170, 0, 0, 0))
        canvas.drawCircle(kx, ky, 12f * density, thumb)
        thumb.clearShadowLayer(); thumb.shader = null
        thumb.style = Paint.Style.STROKE; thumb.strokeWidth = 1f * density
        thumb.color = Color.argb(80, 233, 206, 140)
        canvas.drawCircle(kx, ky, 12f * density, thumb)
        crossPaint.alpha = if (k == null) 110 else 255
        val arm = 8f * density
        canvas.drawLine(kx - arm, ky, kx + arm, ky, crossPaint)
        canvas.drawLine(kx, ky - arm * 0.62f, kx, ky + arm * 0.62f, crossPaint)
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
                val fx = ((e.x - trackLeft()) / (trackRight() - trackLeft())).coerceIn(0f, 1f)
                val fy = ((e.y - trackY()) / (rect.height() / 2f)).coerceIn(-1f, 1f)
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
