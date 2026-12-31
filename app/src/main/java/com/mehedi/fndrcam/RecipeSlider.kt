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
import android.view.View
import kotlin.math.roundToInt

/**
 * One adjustment row of the recipe editor: LABEL  ||||||||||||  VALUE.
 * Ticks up to the value are lit, the value tick is yellow. Drag anywhere on the row to set 0..100;
 * double-tap returns to the recipe's default.
 */
class RecipeSlider @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    var label: String = ""
        set(value) { field = value; invalidate() }

    /** 0..100 */
    var value: Int = 0
        private set

    var defaultValue: Int = 0

    var onChange: ((Int, Boolean) -> Unit)? = null  // value, finished

    private val density = resources.displayMetrics.density
    private val accent = Color.parseColor("#E9CE8C")
    private val ticks = 34
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(190, 237, 234, 228); textSize = 10.5f * density
        typeface = Typeface.create("sans-serif", Typeface.NORMAL); letterSpacing = 0.1f
    }
    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = accent; textSize = 11f * density; textAlign = Paint.Align.RIGHT
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val tick = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 1.4f * density; strokeCap = Paint.Cap.ROUND }
    private var lastTap = 0L
    private var dragging = false

    private val labelW get() = 92f * density
    private val valueW get() = 40f * density

    fun setValue(v: Int, notify: Boolean = false) {
        val n = v.coerceIn(0, 100)
        if (n == value) return
        value = n
        invalidate()
        if (notify) onChange?.invoke(n, false)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(resolveSize((300 * density).toInt(), widthMeasureSpec),
            resolveSize((40 * density).toInt(), heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        val h = height.toFloat()
        val cy = h / 2f
        canvas.drawText(label, 0f, cy + 4f * density, labelPaint)
        canvas.drawText(value.toString(), width.toFloat(), cy + 4f * density, valuePaint)
        val x0 = labelW
        val x1 = width - valueW - 6f * density
        // recessed groove behind the ticks
        val groove = Paint(Paint.ANTI_ALIAS_FLAG)
        groove.shader = LinearGradient(0f, cy - 10f * density, 0f, cy + 10f * density,
            Color.rgb(8, 8, 8), Color.rgb(23, 23, 23), Shader.TileMode.CLAMP)
        canvas.drawRoundRect(RectF(x0 - 8f * density, cy - 10f * density, x1 + 8f * density, cy + 10f * density),
            10f * density, 10f * density, groove)
        groove.shader = null
        groove.color = Color.argb(42, 255, 250, 238); groove.strokeWidth = 1f * density
        canvas.drawLine(x0 - 4f * density, cy + 9.5f * density, x1 + 4f * density, cy + 9.5f * density, groove)
        val on = (value / 100f * (ticks - 1)).roundToInt()
        for (i in 0 until ticks) {
            val x = x0 + (x1 - x0) * i / (ticks - 1)
            val active = i == on
            tick.color = when {
                active -> accent
                i < on -> Color.argb(200, 237, 234, 228)
                else -> Color.argb(56, 237, 234, 228)
            }
            val len = if (active) 8f * density else 6f * density
            canvas.drawLine(x, cy - len, x, cy + len, tick)
        }
        // raised thumb at the value, pale marker line
        val vx = x0 + (x1 - x0) * on / (ticks - 1)
        val thumb = Paint(Paint.ANTI_ALIAS_FLAG)
        thumb.shader = LinearGradient(0f, cy - 11f * density, 0f, cy + 11f * density,
            Color.rgb(52, 52, 52), Color.rgb(18, 18, 18), Shader.TileMode.CLAMP)
        thumb.setShadowLayer(3f * density, 0f, 1.5f * density, Color.argb(160, 0, 0, 0))
        canvas.drawRoundRect(RectF(vx - 5f * density, cy - 11f * density, vx + 5f * density, cy + 11f * density),
            5f * density, 5f * density, thumb)
        thumb.shader = null; thumb.clearShadowLayer()
        thumb.color = accent; thumb.strokeWidth = 1.6f * density; thumb.strokeCap = Paint.Cap.ROUND
        canvas.drawLine(vx, cy - 5.5f * density, vx, cy + 5.5f * density, thumb)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val x0 = labelW
        val x1 = width - valueW - 6f * density
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val now = System.currentTimeMillis()
                if (now - lastTap < 300) {
                    setValue(defaultValue, notify = true)
                    onChange?.invoke(value, true)
                    performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    lastTap = 0L
                    return true
                }
                lastTap = now
                dragging = e.x >= x0 - 12f * density
                parent?.requestDisallowInterceptTouchEvent(true)
                if (dragging) move(e.x, x0, x1)
                return true
            }
            MotionEvent.ACTION_MOVE -> if (dragging) move(e.x, x0, x1)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (dragging) onChange?.invoke(value, true)
                dragging = false
                performClick()
            }
        }
        return true
    }

    private fun move(x: Float, x0: Float, x1: Float) {
        val v = (((x - x0) / (x1 - x0)) * 100f).roundToInt().coerceIn(0, 100)
        if (v != value) {
            if (v / 5 != value / 5) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            setValue(v, notify = true)
        }
    }

    override fun performClick(): Boolean { super.performClick(); return true }
}
