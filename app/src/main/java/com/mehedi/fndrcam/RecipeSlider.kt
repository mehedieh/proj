package com.mehedi.fndrcam

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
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
    private val accent = Color.parseColor("#FFD23F")
    private val ticks = 34
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(200, 255, 255, 255); textSize = 10.5f * density
        typeface = Typeface.create("sans-serif-condensed", Typeface.NORMAL); letterSpacing = 0.12f
    }
    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = accent; textSize = 11f * density; textAlign = Paint.Align.RIGHT
        typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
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
        val on = (value / 100f * (ticks - 1)).roundToInt()
        for (i in 0 until ticks) {
            val x = x0 + (x1 - x0) * i / (ticks - 1)
            val active = i == on
            tick.color = when {
                active -> accent
                i < on -> Color.argb(220, 255, 255, 255)
                else -> Color.argb(70, 255, 255, 255)
            }
            val len = if (active) 11f * density else 7f * density
            canvas.drawLine(x, cy - len, x, cy + len, tick)
        }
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
