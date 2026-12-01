package com.mehedi.fndrcam.editor.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View

/**
 * Draws a tool's handles over the photo and routes one-finger touches to it. Two fingers always
 * go to the photo (pinch zoom / pan), so you can zoom in to work precisely. With no tool, touches
 * pass straight through to the photo underneath.
 */
class ToolOverlayView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {

    /** A touch tool. Coordinates are view pixels; [img] is the photo's rectangle on screen. */
    interface Tool {
        fun draw(c: Canvas, img: RectF)
        /** Return true to take the gesture. */
        fun down(x: Float, y: Float, img: RectF): Boolean
        fun move(x: Float, y: Float, img: RectF)
        fun up(x: Float, y: Float, img: RectF)
        /** A second finger arrived: undo whatever the first finger started. */
        fun cancel() {}
    }

    var tool: Tool? = null
        set(value) { field?.cancel(); field = value; dragging = false; invalidate() }
    var imageRect: () -> RectF? = { null }
    /** Touches the tool doesn't take (pinch zoom, pan) go here. */
    var passThrough: (MotionEvent) -> Boolean = { false }
    /** Optional red mask preview stretched over the photo. */
    var maskPreview: Bitmap? = null
        set(value) { field = value; invalidate() }

    private var dragging = false
    private var zooming = false
    private val maskPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = 150 }
    private val rectF = RectF()

    override fun onDraw(c: Canvas) {
        val img = imageRect() ?: return
        maskPreview?.let { bm -> if (!bm.isRecycled) c.drawBitmap(bm, null, img, maskPaint) }
        tool?.draw(c, img)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val t = tool ?: return false   // no tool: the photo underneath gets the touch itself
        val img = imageRect() ?: return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                zooming = false
                dragging = t.down(e.x, e.y, img)
                if (!dragging) passThrough(e)
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (dragging) { t.cancel(); dragging = false }
                zooming = true
                passThrough(e)
            }
            MotionEvent.ACTION_MOVE -> if (dragging && !zooming) t.move(e.x, e.y, img) else passThrough(e)
            MotionEvent.ACTION_UP -> {
                if (dragging && !zooming) t.up(e.x, e.y, img) else passThrough(e)
                dragging = false; zooming = false
                performClick()
            }
            MotionEvent.ACTION_CANCEL -> {
                if (dragging) t.cancel()
                passThrough(e)
                dragging = false; zooming = false
            }
            else -> passThrough(e)
        }
        invalidate()
        return true
    }

    override fun performClick(): Boolean { super.performClick(); return true }

    companion object {
        /** Shared handle paints. */
        fun stroke(ctx: Context, color: Int = Color.WHITE, w: Float = 1.6f) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = w * ctx.resources.displayMetrics.density; this.color = color
            setShadowLayer(3f * ctx.resources.displayMetrics.density, 0f, 0f, Color.argb(140, 0, 0, 0))
        }
        fun fill(color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
    }

    @Suppress("unused") private fun unused() = rectF
}
