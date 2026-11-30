package com.mehedi.fndrcam

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import kotlin.math.ceil

/**
 * A 5x7 dot-matrix font in the spirit of Nothing OS readouts. Digits are fixed width so numbers
 * don't jump around while they change; punctuation is narrow.
 */
object DotFont {

    const val ROWS = 7

    private val GLYPHS: Map<Char, Array<String>> = mapOf(
        '0' to arrayOf(".###.", "#...#", "#..##", "#.#.#", "##..#", "#...#", ".###."),
        '1' to arrayOf("..#..", ".##..", "..#..", "..#..", "..#..", "..#..", ".###."),
        '2' to arrayOf(".###.", "#...#", "....#", "...#.", "..#..", ".#...", "#####"),
        '3' to arrayOf("#####", "...#.", "..#..", "...#.", "....#", "#...#", ".###."),
        '4' to arrayOf("...#.", "..##.", ".#.#.", "#..#.", "#####", "...#.", "...#."),
        '5' to arrayOf("#####", "#....", "####.", "....#", "....#", "#...#", ".###."),
        '6' to arrayOf("..##.", ".#...", "#....", "####.", "#...#", "#...#", ".###."),
        '7' to arrayOf("#####", "....#", "...#.", "..#..", ".#...", ".#...", ".#..."),
        '8' to arrayOf(".###.", "#...#", "#...#", ".###.", "#...#", "#...#", ".###."),
        '9' to arrayOf(".###.", "#...#", "#...#", ".####", "....#", "...#.", ".##.."),
        'A' to arrayOf(".###.", "#...#", "#...#", "#####", "#...#", "#...#", "#...#"),
        'B' to arrayOf("####.", "#...#", "#...#", "####.", "#...#", "#...#", "####."),
        'C' to arrayOf(".###.", "#...#", "#....", "#....", "#....", "#...#", ".###."),
        'D' to arrayOf("###..", "#..#.", "#...#", "#...#", "#...#", "#..#.", "###.."),
        'E' to arrayOf("#####", "#....", "#....", "####.", "#....", "#....", "#####"),
        'F' to arrayOf("#####", "#....", "#....", "####.", "#....", "#....", "#...."),
        'G' to arrayOf(".###.", "#...#", "#....", "#.###", "#...#", "#...#", ".####"),
        'H' to arrayOf("#...#", "#...#", "#...#", "#####", "#...#", "#...#", "#...#"),
        'I' to arrayOf(".###.", "..#..", "..#..", "..#..", "..#..", "..#..", ".###."),
        'J' to arrayOf("..###", "...#.", "...#.", "...#.", "...#.", "#..#.", ".##.."),
        'K' to arrayOf("#...#", "#..#.", "#.#..", "##...", "#.#..", "#..#.", "#...#"),
        'L' to arrayOf("#....", "#....", "#....", "#....", "#....", "#....", "#####"),
        'M' to arrayOf("#...#", "##.##", "#.#.#", "#.#.#", "#...#", "#...#", "#...#"),
        'N' to arrayOf("#...#", "#...#", "##..#", "#.#.#", "#..##", "#...#", "#...#"),
        'O' to arrayOf(".###.", "#...#", "#...#", "#...#", "#...#", "#...#", ".###."),
        'P' to arrayOf("####.", "#...#", "#...#", "####.", "#....", "#....", "#...."),
        'Q' to arrayOf(".###.", "#...#", "#...#", "#...#", "#.#.#", "#..#.", ".##.#"),
        'R' to arrayOf("####.", "#...#", "#...#", "####.", "#.#..", "#..#.", "#...#"),
        'S' to arrayOf(".####", "#....", "#....", ".###.", "....#", "....#", "####."),
        'T' to arrayOf("#####", "..#..", "..#..", "..#..", "..#..", "..#..", "..#.."),
        'U' to arrayOf("#...#", "#...#", "#...#", "#...#", "#...#", "#...#", ".###."),
        'V' to arrayOf("#...#", "#...#", "#...#", "#...#", "#...#", ".#.#.", "..#.."),
        'W' to arrayOf("#...#", "#...#", "#...#", "#.#.#", "#.#.#", "#.#.#", ".#.#."),
        'X' to arrayOf("#...#", "#...#", ".#.#.", "..#..", ".#.#.", "#...#", "#...#"),
        'Y' to arrayOf("#...#", "#...#", ".#.#.", "..#..", "..#..", "..#..", "..#.."),
        'Z' to arrayOf("#####", "....#", "...#.", "..#..", ".#...", "#....", "#####"),
        '.' to arrayOf(".....", ".....", ".....", ".....", ".....", ".....", "..#.."),
        ',' to arrayOf(".....", ".....", ".....", ".....", ".....", "..#..", ".#..."),
        ':' to arrayOf(".....", "..#..", ".....", ".....", ".....", "..#..", "....."),
        '/' to arrayOf("....#", "....#", "...#.", "..#..", ".#...", "#....", "#...."),
        '+' to arrayOf(".....", "..#..", "..#..", "#####", "..#..", "..#..", "....."),
        '-' to arrayOf(".....", ".....", ".....", ".###.", ".....", ".....", "....."),
        '×' to arrayOf(".....", "#...#", ".#.#.", "..#..", ".#.#.", "#...#", "....."),
        '%' to arrayOf("##...", "##..#", "...#.", "..#..", ".#...", "#..##", "...##"),
        '°' to arrayOf(".##..", "#..#.", ".##..", ".....", ".....", ".....", "....."),
        '"' to arrayOf("#.#..", "#.#..", ".....", ".....", ".....", ".....", "....."),
        '\'' to arrayOf("#....", "#....", ".....", ".....", ".....", ".....", "....."),
        '∞' to arrayOf(".....", ".....", ".#.#.", "#.#.#", ".#.#.", ".....", "....."),
        '(' to arrayOf("...#.", "..#..", ".#...", ".#...", ".#...", "..#..", "...#."),
        ')' to arrayOf(".#...", "..#..", "...#.", "...#.", "...#.", "..#..", ".#..."),
        '·' to arrayOf(".....", ".....", ".....", "..#..", ".....", ".....", "....."),
        '!' to arrayOf("..#..", "..#..", "..#..", "..#..", "..#..", ".....", "..#.."),
        '?' to arrayOf(".###.", "#...#", "....#", "...#.", "..#..", ".....", "..#.."),
        '…' to arrayOf(".....", ".....", ".....", ".....", ".....", ".....", "#.#.#")
    )

    /** Narrow glyphs are trimmed to the columns they use. */
    private val NARROW = setOf('.', ',', ':', '"', '\'', '·', '!', '(', ')')

    private class Glyph(val cols: Int, val dots: List<Pair<Int, Int>>) // (col, row)

    private val cache = HashMap<Char, Glyph>()

    private fun glyph(c: Char): Glyph = synchronized(cache) {
        cache.getOrPut(c) {
            val key = when (c) { '−' -> '-'; 'x' -> '×'; else -> c.uppercaseChar() }
            val rows = GLYPHS[key]
            if (rows == null) {
                Glyph(3, emptyList()) // space and anything unknown
            } else {
                var first = 0
                var last = 4
                if (key in NARROW) {
                    first = (0..4).firstOrNull { col -> rows.any { it[col] == '#' } } ?: 0
                    last = (4 downTo 0).firstOrNull { col -> rows.any { it[col] == '#' } } ?: 0
                }
                val dots = ArrayList<Pair<Int, Int>>()
                for (r in 0 until ROWS) for (col in first..last) if (rows[r][col] == '#') dots.add((col - first) to r)
                Glyph(last - first + 1, dots)
            }
        }
    }

    /** Width in dot columns, including one blank column between characters. */
    fun columns(text: String): Int {
        if (text.isEmpty()) return 0
        var n = 0
        for (c in text) n += glyph(c).cols + 1
        return n - 1
    }

    fun width(text: String, pitch: Float): Float = columns(text) * pitch

    /**
     * Draws [text] with its top-left at (x, y). [ghost], if given, paints the unlit dots of each
     * cell (the faint grid you see on a dot-matrix display).
     */
    fun draw(canvas: Canvas, text: String, x: Float, y: Float, pitch: Float, paint: Paint, ghost: Paint? = null) {
        val r = pitch * 0.36f
        var cx = x
        for (c in text) {
            val g = glyph(c)
            if (ghost != null) {
                for (row in 0 until ROWS) for (col in 0 until g.cols) {
                    canvas.drawCircle(cx + col * pitch + pitch / 2f, y + row * pitch + pitch / 2f, r, ghost)
                }
            }
            for ((col, row) in g.dots) {
                canvas.drawCircle(cx + col * pitch + pitch / 2f, y + row * pitch + pitch / 2f, r, paint)
            }
            cx += (g.cols + 1) * pitch
        }
    }
}

/** A single-line dot-matrix label. */
class DotMatrixView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private val density = resources.displayMetrics.density

    var text: String = ""
        set(value) {
            if (field == value) return
            val relayout = DotFont.columns(field) != DotFont.columns(value)
            field = value
            if (relayout) requestLayout()
            invalidate()
        }

    var pitch: Float = 3f * density
        set(value) { field = value; requestLayout(); invalidate() }

    var color: Int = Color.WHITE
        set(value) { field = value; paint.color = value; invalidate() }

    /** Show the unlit dots faintly. */
    var ghost: Boolean = false
        set(value) { field = value; invalidate() }

    /** -1 start, 0 centre, 1 end. */
    var align: Int = 0
        set(value) { field = value; invalidate() }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val ghostPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(26, 255, 255, 255) }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = ceil(DotFont.width(text, pitch)).toInt() + paddingLeft + paddingRight
        val h = ceil(DotFont.ROWS * pitch).toInt() + paddingTop + paddingBottom
        setMeasuredDimension(resolveSize(w, widthMeasureSpec), resolveSize(h, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        val tw = DotFont.width(text, pitch)
        val avail = width - paddingLeft - paddingRight
        val x = paddingLeft + when (align) {
            -1 -> 0f
            1 -> avail - tw
            else -> (avail - tw) / 2f
        }
        val y = paddingTop + (height - paddingTop - paddingBottom - DotFont.ROWS * pitch) / 2f
        DotFont.draw(canvas, text, x, y, pitch, paint, if (ghost) ghostPaint else null)
    }
}
