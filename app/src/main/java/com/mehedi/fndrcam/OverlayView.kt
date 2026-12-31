package com.mehedi.fndrcam

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import android.view.animation.DecelerateInterpolator
import kotlin.math.abs

/**
 * Draws on top of the viewfinder without taking touches: framing grids, a horizon level, the
 * focus ring, and the rounded corners of the frame. Uses the same frame maths as the renderer.
 */
class OverlayView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    companion object {
        const val GRID_OFF = 0
        const val GRID_THIRDS = 1
        const val GRID_QUARTERS = 2
        const val GRID_GOLDEN = 3
        const val GRID_CROSS = 4
        /** Both frame diagonals plus 45° lines from each corner (diagonal method). */
        const val GRID_DIAGONAL = 5
        /**
         * Square-celled grid: lines spaced by a quarter of the frame's short
         * side on both axes, so cells stay square at any aspect — distinct
         * from [GRID_QUARTERS] (4×4), whose cells stretch with the frame.
         */
        const val GRID_SQUARE = 6
        // Appended only: existing indices (and saved prefs) are unchanged.
        val GRID_NAMES = listOf("OFF", "3×3", "4×4", "GOLDEN", "CROSS", "DIAGONAL", "SQUARE")
    }

    private var aspectShort = 3
    private var aspectLong = 4
    private var insetTopPx = 0
    private var insetBottomPx = 0
    private var insetSidePx = 0
    private val frame = RectF()
    private val corners = Path()

    var grid = GRID_OFF
        set(value) { field = value; invalidate() }
    var levelOn = true
        set(value) { field = value; invalidate() }
    /** Print border preview (same drawing as the saved photo). */
    var border = Borders.NONE
        set(value) { field = value; invalidate() }

    private var levelDeg = 0f
    private var focusX = -1f
    private var focusY = -1f
    private var focusAlpha = 0f
    private var focusScale = 1f
    private var focusLocked = false
    private var focusAnim: ValueAnimator? = null

    private val accent = Color.parseColor("#E9CE8C")
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(64, 237, 234, 228); strokeWidth = dp(0.7f)
    }
    private val levelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = dp(2.2f); strokeCap = Paint.Cap.ROUND
    }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = dp(1.2f); color = Color.parseColor("#EDEAE4")
    }
    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dp(1f) }
    private val jointPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val arcRect = RectF()
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent }
    private val mask = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#050505") }
    private val crossPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(130, 237, 234, 228); strokeWidth = dp(1f); strokeCap = Paint.Cap.ROUND
    }

    fun setAspect(shortSide: Int, longSide: Int) {
        aspectShort = shortSide; aspectLong = longSide; invalidate()
    }

    /** Fixed preview-frame insets; identical maths to CameraGLView (PreviewFrame). */
    fun setPreviewInsets(topPx: Int, bottomPx: Int, sidePx: Int = 0) {
        insetTopPx = topPx.coerceAtLeast(0); insetBottomPx = bottomPx.coerceAtLeast(0)
        insetSidePx = sidePx.coerceAtLeast(0)
        invalidate()
    }

    /** The visible camera frame in this view's coordinates. */
    fun frameRect(): RectF { computeFrame(); return RectF(frame) }

    /** Degrees the phone is tilted away from level (-45..45). */
    fun setLevel(deg: Float) {
        if (abs(deg - levelDeg) > 0.2f) { levelDeg = deg; if (levelOn) invalidate() }
    }

    fun showFocus(x: Float, y: Float, locked: Boolean) {
        focusX = x; focusY = y; focusLocked = locked
        focusAnim?.cancel()
        // ring shrinks onto the point, stays bright, then settles dim to show focus is held there
        focusAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1800
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                val t = it.animatedValue as Float
                focusScale = if (t < 0.15f) 1.5f - t / 0.15f * 0.5f else 1f
                focusAlpha = if (t < 0.6f) 1f else 1f - (t - 0.6f) / 0.4f * 0.6f
                invalidate()
            }
            start()
        }
    }

    /** Marks the current focus point as found (solid) or not. */
    fun setFocusLocked(locked: Boolean) {
        if (focusLocked != locked) { focusLocked = locked; invalidate() }
    }

    fun hideFocus() {
        focusAnim?.cancel()
        focusAlpha = 0f
        invalidate()
    }

    private fun computeFrame() {
        if (width == 0 || height == 0) return
        // Same fixed region as the GL crop: between top bar and fixed deck.
        val regionH = (height - insetTopPx - insetBottomPx).coerceAtLeast(1).toFloat()
        val ra = aspectShort.toFloat() / aspectLong.toFloat()
        // Identical to GL: fixed frame width, capped height, cover crop.
        val w = (width - insetSidePx * 2).coerceAtLeast(1).toFloat()
        val h = (w / ra).coerceAtMost(regionH)
        val l = insetSidePx.toFloat()
        val t = insetTopPx + (regionH - h) / 2f
        frame.set(l, t, l + w, t + h)
    }

    override fun onDraw(canvas: Canvas) {
        computeFrame()
        when (grid) {
            GRID_THIRDS -> lines(canvas, floatArrayOf(1 / 3f, 2 / 3f))
            GRID_QUARTERS -> lines(canvas, floatArrayOf(0.25f, 0.5f, 0.75f))
            GRID_GOLDEN -> lines(canvas, floatArrayOf(0.382f, 0.618f))
            GRID_DIAGONAL -> diagonalLines(canvas)
            GRID_SQUARE -> squareLines(canvas)
        }

        val cx = frame.centerX()
        val cy = frame.centerY()
        val ringR = frame.width() * 0.085f
        if (grid == GRID_CROSS) {
            // long hairline cross through the frame, open around the level ring
            canvas.drawLine(cx, frame.top, cx, cy - ringR * 1.45f, gridPaint)
            canvas.drawLine(cx, cy + ringR * 1.45f, cx, frame.bottom, gridPaint)
            canvas.drawLine(frame.left, cy, cx - frame.width() * 0.22f, cy, gridPaint)
            canvas.drawLine(cx + frame.width() * 0.22f, cy, frame.right, cy, gridPaint)
        } else if (!levelOn) {
            val c = dp(6f)
            canvas.drawLine(cx - c, cy, cx + c, cy, crossPaint)
            canvas.drawLine(cx, cy - c, cx, cy + c, crossPaint)
        }

        if (levelOn) {
            // horizon level: segmented line with joints, inside a fixed open ring; green when level
            val level = abs(levelDeg) < 1f
            val col = if (level) accent else Color.argb(190, 237, 234, 228)
            arcPaint.color = Color.argb(100, 237, 234, 228)
            arcRect.set(cx - ringR, cy - ringR, cx + ringR, cy + ringR)
            canvas.drawArc(arcRect, 200f, 140f, false, arcPaint)
            canvas.drawArc(arcRect, 20f, 140f, false, arcPaint)
            val half = frame.width() * 0.14f
            val joint = frame.width() * 0.08f
            val gap = dp(4f)
            levelPaint.color = col
            canvas.save()
            canvas.rotate(-levelDeg, cx, cy)
            canvas.drawLine(cx - half, cy, cx - joint - gap, cy, levelPaint)
            canvas.drawLine(cx - joint + gap, cy, cx + joint - gap, cy, levelPaint)
            canvas.drawLine(cx + joint + gap, cy, cx + half, cy, levelPaint)
            jointPaint.color = Color.parseColor("#EDEAE4")
            canvas.drawCircle(cx - joint, cy, dp(2.4f), jointPaint)
            canvas.drawCircle(cx + joint, cy, dp(2.4f), jointPaint)
            jointPaint.color = col
            canvas.drawCircle(cx, cy, dp(3.6f), jointPaint)
            canvas.restore()
        }

        if (focusAlpha > 0f && focusX >= 0f) {
            val a = (focusAlpha * 255).toInt().coerceIn(0, 255)
            ring.alpha = a
            ring.color = if (focusLocked) accent else Color.parseColor("#EDEAE4")
            ring.alpha = a
            val r = dp(30f) * focusScale
            canvas.drawCircle(focusX, focusY, r, ring)
            dot.alpha = a
            canvas.drawCircle(focusX, focusY, dp(2.5f), dot)
            // four ticks on the ring, like a lens mount
            for (i in 0 until 4) {
                canvas.save()
                canvas.rotate(i * 90f, focusX, focusY)
                canvas.drawLine(focusX, focusY - r - dp(5f), focusX, focusY - r + dp(1f), ring)
                canvas.restore()
            }
        }

        Borders.draw(canvas, frame.left, frame.top, frame.width(), frame.height(), border)

        // rounded frame corners, inset on the matte black deck like the reference design
        val rad = dp(28f)
        corners.reset()
        corners.fillType = Path.FillType.EVEN_ODD
        corners.addRect(frame, Path.Direction.CW)
        corners.addRoundRect(frame, rad, rad, Path.Direction.CW)
        canvas.drawPath(corners, mask)
    }

    /** Diagonal method: both corner-to-corner diagonals, plus a 45° line from each corner. */
    private fun diagonalLines(canvas: Canvas) {
        canvas.save()
        canvas.clipRect(frame)
        canvas.drawLine(frame.left, frame.top, frame.right, frame.bottom, gridPaint)
        canvas.drawLine(frame.right, frame.top, frame.left, frame.bottom, gridPaint)
        val d = maxOf(frame.width(), frame.height())
        // 45° rays from each corner, clipped to the frame above
        canvas.drawLine(frame.left, frame.top, frame.left + d, frame.top + d, gridPaint)
        canvas.drawLine(frame.right, frame.top, frame.right - d, frame.top + d, gridPaint)
        canvas.drawLine(frame.left, frame.bottom, frame.left + d, frame.bottom - d, gridPaint)
        canvas.drawLine(frame.right, frame.bottom, frame.right - d, frame.bottom - d, gridPaint)
        canvas.restore()
    }

    /** Square cells: spacing is a quarter of the short side on both axes, centred on the frame. */
    private fun squareLines(canvas: Canvas) {
        val step = minOf(frame.width(), frame.height()) / 4f
        if (step <= 0f) return
        var x = frame.centerX() - step * 2f
        while (x < frame.right - 0.5f) {
            if (x > frame.left + 0.5f) canvas.drawLine(x, frame.top, x, frame.bottom, gridPaint)
            x += step
        }
        var y = frame.centerY() - step * 2f
        while (y < frame.bottom - 0.5f) {
            if (y > frame.top + 0.5f) canvas.drawLine(frame.left, y, frame.right, y, gridPaint)
            y += step
        }
    }

    private fun lines(canvas: Canvas, at: FloatArray) {
        for (f in at) {
            val x = frame.left + frame.width() * f
            val y = frame.top + frame.height() * f
            canvas.drawLine(x, frame.top, x, frame.bottom, gridPaint)
            canvas.drawLine(frame.left, y, frame.right, y, gridPaint)
        }
    }

    private fun dp(v: Float) = v * resources.displayMetrics.density
}
