package com.mehedi.fndrcam.pro

import kotlin.math.min

/**
 * CKMRA pro monitor maths: histogram, waveform, clipping, zebra and focus
 * peaking computed from a downscaled luma plane.
 *
 * Everything here is pure Kotlin with no Android dependencies, so it can be
 * unit-tested on the JVM. Inputs are expected to be already downscaled
 * (for example 320x180 or smaller) so these can run per preview frame.
 *
 * Conventions:
 *  - Luma values are 0 (black) to 255 (white). [ByteArray] inputs are read
 *    unsigned; [IntArray] inputs are clamped into 0..255.
 *  - Planes are row-major with an optional [stride] (bytes/ints per row,
 *    >= width) so padded analysis buffers can be used without copying.
 *  - Functions that fill an output array take a reusable `out` parameter and
 *    zero/overwrite only the region they own, so a caller can allocate once
 *    and reuse every frame. No per-pixel allocation happens anywhere.
 */
object LumaMonitors {

    /** Number of luma levels; histogram and waveform bins are always this deep. */
    const val LEVELS: Int = 256

    /** Mask value for a pixel that is neither highlight- nor shadow-clipped. */
    const val MASK_NONE: Byte = 0

    /** Mask value for a highlight-clipped pixel (see [clippingMask]). */
    const val MASK_HIGHLIGHT: Byte = 1

    /** Mask value for a shadow-clipped pixel (see [clippingMask]). */
    const val MASK_SHADOW: Byte = 2

    /** Default luma at/above which a pixel counts as highlight-clipped. */
    const val DEFAULT_HIGHLIGHT_THRESHOLD: Int = 250

    /** Default luma at/below which a pixel counts as shadow-clipped. */
    const val DEFAULT_SHADOW_THRESHOLD: Int = 5

    /** Default zebra threshold: pixels at/above this luma get zebra stripes. */
    const val DEFAULT_ZEBRA_THRESHOLD: Int = 235

    // -----------------------------------------------------------------------
    // Histogram
    // -----------------------------------------------------------------------

    /**
     * Fills [out] (256 bins) with the count of pixels at each luma level and
     * returns it. [out] is zeroed first, so it can be reused across frames.
     */
    fun histogram(
        luma: ByteArray,
        width: Int,
        height: Int,
        stride: Int = width,
        out: IntArray = IntArray(LEVELS),
    ): IntArray {
        validatePlane(luma.size, width, height, stride)
        require(out.size >= LEVELS) { "out must hold $LEVELS bins, was ${out.size}" }
        out.fill(0, 0, LEVELS)
        for (y in 0 until height) {
            var index = y * stride
            val rowEnd = index + width
            while (index < rowEnd) {
                out[luma[index].toInt() and 0xFF]++
                index++
            }
        }
        return out
    }

    /** [IntArray] overload of [histogram]; values are clamped to 0..255. */
    fun histogram(
        luma: IntArray,
        width: Int,
        height: Int,
        stride: Int = width,
        out: IntArray = IntArray(LEVELS),
    ): IntArray {
        validatePlane(luma.size, width, height, stride)
        require(out.size >= LEVELS) { "out must hold $LEVELS bins, was ${out.size}" }
        out.fill(0, 0, LEVELS)
        for (y in 0 until height) {
            var index = y * stride
            val rowEnd = index + width
            while (index < rowEnd) {
                out[luma[index].coerceIn(0, 255)]++
                index++
            }
        }
        return out
    }

    /** Largest bin count in a histogram produced by [histogram]; 0 when empty. */
    fun histogramPeak(bins: IntArray): Int {
        var peak = 0
        val limit = min(bins.size, LEVELS)
        for (i in 0 until limit) {
            if (bins[i] > peak) peak = bins[i]
        }
        return peak
    }

    /**
     * Writes each bin as a 0..1 fraction of the tallest bin into [out]
     * (for drawing bars). An all-zero histogram yields all zeros.
     */
    fun normalizedHistogram(
        bins: IntArray,
        out: FloatArray = FloatArray(LEVELS),
    ): FloatArray {
        require(out.size >= LEVELS) { "out must hold $LEVELS values, was ${out.size}" }
        val peak = histogramPeak(bins)
        if (peak <= 0) {
            out.fill(0f, 0, LEVELS)
            return out
        }
        val scale = 1f / peak.toFloat()
        for (i in 0 until LEVELS) {
            out[i] = (if (i < bins.size) bins[i] else 0) * scale
        }
        return out
    }

    /** Mean luma (0..255) of the plane, or 0 for an empty plane. */
    fun meanLuma(luma: ByteArray, width: Int, height: Int, stride: Int = width): Double {
        validatePlane(luma.size, width, height, stride)
        if (width == 0 || height == 0) return 0.0
        var sum = 0L
        for (y in 0 until height) {
            var index = y * stride
            val rowEnd = index + width
            while (index < rowEnd) {
                sum += luma[index].toInt() and 0xFF
                index++
            }
        }
        return sum.toDouble() / (width.toDouble() * height.toDouble())
    }

    // -----------------------------------------------------------------------
    // Waveform
    // -----------------------------------------------------------------------

    /**
     * Luma waveform: for each output column, a 256-bin histogram of the
     * luma values in the image columns that map to it.
     *
     * [out] must hold at least `columns * 256` ints and is laid out as
     * `out[column * 256 + luma]`. It is zeroed over that region first.
     * When [columns] is smaller than [width], several image columns fold
     * into one output column; when larger, some output columns stay empty.
     * The natural choice is `columns == width` for a small analysis plane,
     * or the on-screen waveform width in pixels.
     */
    fun waveform(
        luma: ByteArray,
        width: Int,
        height: Int,
        columns: Int = width,
        stride: Int = width,
        out: IntArray = IntArray(columns * LEVELS),
    ): IntArray {
        validatePlane(luma.size, width, height, stride)
        require(columns > 0) { "columns must be positive, was $columns" }
        require(out.size >= columns * LEVELS) {
            "out must hold columns*256 = ${columns * LEVELS} ints, was ${out.size}"
        }
        out.fill(0, 0, columns * LEVELS)
        if (width == 0 || height == 0) return out
        for (y in 0 until height) {
            var index = y * stride
            for (x in 0 until width) {
                val column = x * columns / width
                out[column * LEVELS + (luma[index].toInt() and 0xFF)]++
                index++
            }
        }
        return out
    }

    /** [IntArray] overload of [waveform]; values are clamped to 0..255. */
    fun waveform(
        luma: IntArray,
        width: Int,
        height: Int,
        columns: Int = width,
        stride: Int = width,
        out: IntArray = IntArray(columns * LEVELS),
    ): IntArray {
        validatePlane(luma.size, width, height, stride)
        require(columns > 0) { "columns must be positive, was $columns" }
        require(out.size >= columns * LEVELS) {
            "out must hold columns*256 = ${columns * LEVELS} ints, was ${out.size}"
        }
        out.fill(0, 0, columns * LEVELS)
        if (width == 0 || height == 0) return out
        for (y in 0 until height) {
            var index = y * stride
            for (x in 0 until width) {
                val column = x * columns / width
                out[column * LEVELS + luma[index].coerceIn(0, 255)]++
                index++
            }
        }
        return out
    }

    /** Largest cell count in a waveform buffer; useful to scale dot brightness. */
    fun waveformPeak(waveform: IntArray, columns: Int): Int {
        require(columns > 0) { "columns must be positive, was $columns" }
        var peak = 0
        val limit = min(waveform.size, columns * LEVELS)
        for (i in 0 until limit) {
            if (waveform[i] > peak) peak = waveform[i]
        }
        return peak
    }

    // -----------------------------------------------------------------------
    // Clipping
    // -----------------------------------------------------------------------

    /** Highlight/shadow clipping counts and percentages for one frame. */
    data class ClippingStats(
        val highlightCount: Int,
        val shadowCount: Int,
        val totalPixels: Int,
    ) {
        /** Percentage (0..100) of pixels at/above the highlight threshold. */
        val highlightPercent: Double
            get() = if (totalPixels == 0) 0.0 else highlightCount * 100.0 / totalPixels

        /** Percentage (0..100) of pixels at/below the shadow threshold. */
        val shadowPercent: Double
            get() = if (totalPixels == 0) 0.0 else shadowCount * 100.0 / totalPixels
    }

    /**
     * Counts highlight-clipped (luma >= [highlightThreshold]) and
     * shadow-clipped (luma <= [shadowThreshold]) pixels.
     */
    fun clippingStats(
        luma: ByteArray,
        width: Int,
        height: Int,
        highlightThreshold: Int = DEFAULT_HIGHLIGHT_THRESHOLD,
        shadowThreshold: Int = DEFAULT_SHADOW_THRESHOLD,
        stride: Int = width,
    ): ClippingStats {
        validatePlane(luma.size, width, height, stride)
        validateThresholds(highlightThreshold, shadowThreshold)
        var highlights = 0
        var shadows = 0
        for (y in 0 until height) {
            var index = y * stride
            val rowEnd = index + width
            while (index < rowEnd) {
                val value = luma[index].toInt() and 0xFF
                if (value >= highlightThreshold) highlights++
                if (value <= shadowThreshold) shadows++
                index++
            }
        }
        return ClippingStats(highlights, shadows, width * height)
    }

    /** [IntArray] overload of [clippingStats]. */
    fun clippingStats(
        luma: IntArray,
        width: Int,
        height: Int,
        highlightThreshold: Int = DEFAULT_HIGHLIGHT_THRESHOLD,
        shadowThreshold: Int = DEFAULT_SHADOW_THRESHOLD,
        stride: Int = width,
    ): ClippingStats {
        validatePlane(luma.size, width, height, stride)
        validateThresholds(highlightThreshold, shadowThreshold)
        var highlights = 0
        var shadows = 0
        for (y in 0 until height) {
            var index = y * stride
            val rowEnd = index + width
            while (index < rowEnd) {
                val value = luma[index].coerceIn(0, 255)
                if (value >= highlightThreshold) highlights++
                if (value <= shadowThreshold) shadows++
                index++
            }
        }
        return ClippingStats(highlights, shadows, width * height)
    }

    /**
     * Fills [out] (`width * height` bytes, tightly packed regardless of the
     * input [stride]) with [MASK_HIGHLIGHT], [MASK_SHADOW] or [MASK_NONE]
     * per pixel, and returns the same counts as [clippingStats] so one pass
     * drives both the overlay and the percentages.
     */
    fun clippingMask(
        luma: ByteArray,
        width: Int,
        height: Int,
        highlightThreshold: Int = DEFAULT_HIGHLIGHT_THRESHOLD,
        shadowThreshold: Int = DEFAULT_SHADOW_THRESHOLD,
        stride: Int = width,
        out: ByteArray = ByteArray(width * height),
    ): ClippingStats {
        validatePlane(luma.size, width, height, stride)
        validateThresholds(highlightThreshold, shadowThreshold)
        require(out.size >= width * height) {
            "out must hold width*height = ${width * height} bytes, was ${out.size}"
        }
        var highlights = 0
        var shadows = 0
        var outIndex = 0
        for (y in 0 until height) {
            var index = y * stride
            val rowEnd = index + width
            while (index < rowEnd) {
                val value = luma[index].toInt() and 0xFF
                out[outIndex++] = when {
                    value >= highlightThreshold -> {
                        highlights++
                        MASK_HIGHLIGHT
                    }
                    value <= shadowThreshold -> {
                        shadows++
                        MASK_SHADOW
                    }
                    else -> MASK_NONE
                }
                index++
            }
        }
        return ClippingStats(highlights, shadows, width * height)
    }

    /**
     * Writes packed pixel indices (`y * width + x`) of clipped pixels into
     * [out] and returns how many were written. Highlight pixels are written
     * first, then shadow pixels; use [clippingStats] for the split point,
     * or pass [includeHighlights]/[includeShadows] to collect only one kind.
     * If [out] is too small, extra coordinates are dropped (the return value
     * is capped at `out.size`) rather than allocating.
     */
    fun clippingCoordinates(
        luma: ByteArray,
        width: Int,
        height: Int,
        highlightThreshold: Int = DEFAULT_HIGHLIGHT_THRESHOLD,
        shadowThreshold: Int = DEFAULT_SHADOW_THRESHOLD,
        includeHighlights: Boolean = true,
        includeShadows: Boolean = true,
        stride: Int = width,
        out: IntArray,
    ): Int {
        validatePlane(luma.size, width, height, stride)
        validateThresholds(highlightThreshold, shadowThreshold)
        var written = 0
        // Two passes keep highlights grouped before shadows without a
        // temporary buffer; the plane is small and already in cache.
        if (includeHighlights) {
            for (y in 0 until height) {
                var index = y * stride
                for (x in 0 until width) {
                    if ((luma[index].toInt() and 0xFF) >= highlightThreshold &&
                        written < out.size
                    ) {
                        out[written++] = y * width + x
                    }
                    index++
                }
            }
        }
        if (includeShadows) {
            for (y in 0 until height) {
                var index = y * stride
                for (x in 0 until width) {
                    if ((luma[index].toInt() and 0xFF) <= shadowThreshold &&
                        written < out.size
                    ) {
                        out[written++] = y * width + x
                    }
                    index++
                }
            }
        }
        return written
    }

    /** X coordinate of a packed index from [clippingCoordinates]. */
    fun packedX(packedIndex: Int, width: Int): Int {
        require(width > 0) { "width must be positive, was $width" }
        return packedIndex % width
    }

    /** Y coordinate of a packed index from [clippingCoordinates]. */
    fun packedY(packedIndex: Int, width: Int): Int {
        require(width > 0) { "width must be positive, was $width" }
        return packedIndex / width
    }

    // -----------------------------------------------------------------------
    // Zebra
    // -----------------------------------------------------------------------

    /**
     * Fills [out] (`width * height` booleans, tightly packed) with true where
     * luma >= [threshold], and returns the number of zebra pixels. Combine
     * with [isZebraStripe] at draw time for the classic diagonal stripes.
     */
    fun zebraMask(
        luma: ByteArray,
        width: Int,
        height: Int,
        threshold: Int = DEFAULT_ZEBRA_THRESHOLD,
        stride: Int = width,
        out: BooleanArray = BooleanArray(width * height),
    ): Int {
        validatePlane(luma.size, width, height, stride)
        require(threshold in 0..256) { "threshold must be in 0..256, was $threshold" }
        require(out.size >= width * height) {
            "out must hold width*height = ${width * height} booleans, was ${out.size}"
        }
        var count = 0
        var outIndex = 0
        for (y in 0 until height) {
            var index = y * stride
            val rowEnd = index + width
            while (index < rowEnd) {
                val hit = (luma[index].toInt() and 0xFF) >= threshold
                out[outIndex++] = hit
                if (hit) count++
                index++
            }
        }
        return count
    }

    /** [IntArray] overload of [zebraMask]. */
    fun zebraMask(
        luma: IntArray,
        width: Int,
        height: Int,
        threshold: Int = DEFAULT_ZEBRA_THRESHOLD,
        stride: Int = width,
        out: BooleanArray = BooleanArray(width * height),
    ): Int {
        validatePlane(luma.size, width, height, stride)
        require(threshold in 0..256) { "threshold must be in 0..256, was $threshold" }
        require(out.size >= width * height) {
            "out must hold width*height = ${width * height} booleans, was ${out.size}"
        }
        var count = 0
        var outIndex = 0
        for (y in 0 until height) {
            var index = y * stride
            val rowEnd = index + width
            while (index < rowEnd) {
                val hit = luma[index].coerceIn(0, 255) >= threshold
                out[outIndex++] = hit
                if (hit) count++
                index++
            }
        }
        return count
    }

    /** Percentage (0..100) of pixels at/above the zebra [threshold]. */
    fun zebraPercent(
        luma: ByteArray,
        width: Int,
        height: Int,
        threshold: Int = DEFAULT_ZEBRA_THRESHOLD,
        stride: Int = width,
    ): Double {
        validatePlane(luma.size, width, height, stride)
        require(threshold in 0..256) { "threshold must be in 0..256, was $threshold" }
        if (width == 0 || height == 0) return 0.0
        var count = 0
        for (y in 0 until height) {
            var index = y * stride
            val rowEnd = index + width
            while (index < rowEnd) {
                if ((luma[index].toInt() and 0xFF) >= threshold) count++
                index++
            }
        }
        return count * 100.0 / (width.toDouble() * height.toDouble())
    }

    /**
     * Diagonal stripe pattern for zebra rendering: true on the "on" stripes.
     * Animate by passing a changing [phase] (for example elapsed time in
     * pixels) so the stripes crawl, as on dedicated video cameras.
     */
    fun isZebraStripe(x: Int, y: Int, stripeWidth: Int = 6, phase: Int = 0): Boolean {
        require(stripeWidth > 0) { "stripeWidth must be positive, was $stripeWidth" }
        val period = stripeWidth * 2
        val position = Math.floorMod(x + y + phase, period)
        return position < stripeWidth
    }

    // -----------------------------------------------------------------------
    // Focus peaking (Sobel edge strength)
    // -----------------------------------------------------------------------

    /**
     * Sobel edge strength per pixel, written tightly packed into [out]
     * (`width * height` ints) as `|gx| + |gy|`, in the range 0..2040 for
     * 8-bit luma. Border pixels are 0 (no full 3x3 neighbourhood).
     * Returns the maximum strength found.
     */
    fun edgeStrength(
        luma: ByteArray,
        width: Int,
        height: Int,
        stride: Int = width,
        out: IntArray = IntArray(width * height),
    ): Int {
        validatePlane(luma.size, width, height, stride)
        require(out.size >= width * height) {
            "out must hold width*height = ${width * height} ints, was ${out.size}"
        }
        out.fill(0, 0, width * height)
        if (width < 3 || height < 3) return 0
        var peak = 0
        for (y in 1 until height - 1) {
            val rowAbove = (y - 1) * stride
            val row = y * stride
            val rowBelow = (y + 1) * stride
            var outIndex = y * width + 1
            for (x in 1 until width - 1) {
                val topLeft = luma[rowAbove + x - 1].toInt() and 0xFF
                val top = luma[rowAbove + x].toInt() and 0xFF
                val topRight = luma[rowAbove + x + 1].toInt() and 0xFF
                val left = luma[row + x - 1].toInt() and 0xFF
                val right = luma[row + x + 1].toInt() and 0xFF
                val bottomLeft = luma[rowBelow + x - 1].toInt() and 0xFF
                val bottom = luma[rowBelow + x].toInt() and 0xFF
                val bottomRight = luma[rowBelow + x + 1].toInt() and 0xFF
                val gx = (topRight + 2 * right + bottomRight) -
                    (topLeft + 2 * left + bottomLeft)
                val gy = (bottomLeft + 2 * bottom + bottomRight) -
                    (topLeft + 2 * top + topRight)
                val strength = abs(gx) + abs(gy)
                out[outIndex++] = strength
                if (strength > peak) peak = strength
            }
        }
        return peak
    }

    /** [IntArray] overload of [edgeStrength]; values are clamped to 0..255. */
    fun edgeStrength(
        luma: IntArray,
        width: Int,
        height: Int,
        stride: Int = width,
        out: IntArray = IntArray(width * height),
    ): Int {
        validatePlane(luma.size, width, height, stride)
        require(out.size >= width * height) {
            "out must hold width*height = ${width * height} ints, was ${out.size}"
        }
        out.fill(0, 0, width * height)
        if (width < 3 || height < 3) return 0
        var peak = 0
        for (y in 1 until height - 1) {
            val rowAbove = (y - 1) * stride
            val row = y * stride
            val rowBelow = (y + 1) * stride
            var outIndex = y * width + 1
            for (x in 1 until width - 1) {
                val topLeft = luma[rowAbove + x - 1].coerceIn(0, 255)
                val top = luma[rowAbove + x].coerceIn(0, 255)
                val topRight = luma[rowAbove + x + 1].coerceIn(0, 255)
                val left = luma[row + x - 1].coerceIn(0, 255)
                val right = luma[row + x + 1].coerceIn(0, 255)
                val bottomLeft = luma[rowBelow + x - 1].coerceIn(0, 255)
                val bottom = luma[rowBelow + x].coerceIn(0, 255)
                val bottomRight = luma[rowBelow + x + 1].coerceIn(0, 255)
                val gx = (topRight + 2 * right + bottomRight) -
                    (topLeft + 2 * left + bottomLeft)
                val gy = (bottomLeft + 2 * bottom + bottomRight) -
                    (topLeft + 2 * top + topRight)
                val strength = abs(gx) + abs(gy)
                out[outIndex++] = strength
                if (strength > peak) peak = strength
            }
        }
        return peak
    }

    /**
     * Focus-peaking mask: true where Sobel edge strength is at/above
     * [threshold] (a starting point is 120; lower is more sensitive;
     * a threshold of 0 disables peaking and yields an empty mask).
     * Fills [out] tightly packed and returns the number of peaking pixels.
     * [strengthScratch], when supplied, is reused for the strength plane so
     * repeated calls allocate nothing.
     */
    fun peakingMask(
        luma: ByteArray,
        width: Int,
        height: Int,
        threshold: Int = 120,
        stride: Int = width,
        strengthScratch: IntArray = IntArray(width * height),
        out: BooleanArray = BooleanArray(width * height),
    ): Int {
        require(threshold >= 0) { "threshold must be >= 0, was $threshold" }
        require(out.size >= width * height) {
            "out must hold width*height = ${width * height} booleans, was ${out.size}"
        }
        edgeStrength(luma, width, height, stride, strengthScratch)
        var count = 0
        val total = width * height
        for (i in 0 until total) {
            val hit = strengthScratch[i] >= threshold && threshold > 0
            out[i] = hit
            if (hit) count++
        }
        return count
    }

    /** [IntArray] overload of [peakingMask]. */
    fun peakingMask(
        luma: IntArray,
        width: Int,
        height: Int,
        threshold: Int = 120,
        stride: Int = width,
        strengthScratch: IntArray = IntArray(width * height),
        out: BooleanArray = BooleanArray(width * height),
    ): Int {
        require(threshold >= 0) { "threshold must be >= 0, was $threshold" }
        require(out.size >= width * height) {
            "out must hold width*height = ${width * height} booleans, was ${out.size}"
        }
        edgeStrength(luma, width, height, stride, strengthScratch)
        var count = 0
        val total = width * height
        for (i in 0 until total) {
            val hit = strengthScratch[i] >= threshold && threshold > 0
            out[i] = hit
            if (hit) count++
        }
        return count
    }

    /**
     * Shader edge threshold (|Δluma| left-right + up-down, 0..2) for a
     * peaking [sensitivity] of 0..1: 0 = least sensitive (only hard edges,
     * threshold 0.45), 0.5 = the historical default (0.22), 1 = most
     * sensitive (0.06). Piecewise-linear through those anchors so the
     * middle of the slider keeps the long-standing look.
     */
    fun peakingThresholdForSensitivity(sensitivity: Float): Float {
        val s = sensitivity.coerceIn(0f, 1f)
        return if (s <= 0.5f) 0.45f - (0.45f - 0.22f) * (s / 0.5f)
        else 0.22f - (0.22f - 0.06f) * ((s - 0.5f) / 0.5f)
    }

    /** Sobel-strength equivalent of [peakingThresholdForSensitivity] for [peakingMask]. */
    fun peakingSobelThreshold(sensitivity: Float): Int =
        (peakingThresholdForSensitivity(sensitivity) * 255f * 2f).toInt().coerceAtLeast(1)

    // -----------------------------------------------------------------------
    // Downscale helper
    // -----------------------------------------------------------------------

    /** Dimensions of a plane produced by [downscaleLuma]. */
    data class DownscaledSize(val width: Int, val height: Int)

    /**
     * Box-downscales a luma plane by an integer [factor] (averaging each
     * factor x factor block, with partial blocks at the right/bottom edges
     * averaged over the pixels they actually contain). Writes tightly packed
     * into [out] and returns the resulting dimensions, which are
     * `ceil(width / factor)` by `ceil(height / factor)`.
     */
    fun downscaleLuma(
        luma: ByteArray,
        width: Int,
        height: Int,
        factor: Int,
        stride: Int = width,
        out: ByteArray,
    ): DownscaledSize {
        validatePlane(luma.size, width, height, stride)
        require(factor >= 1) { "factor must be >= 1, was $factor" }
        val outWidth = if (width == 0) 0 else (width + factor - 1) / factor
        val outHeight = if (height == 0) 0 else (height + factor - 1) / factor
        require(out.size >= outWidth * outHeight) {
            "out must hold ${outWidth * outHeight} bytes, was ${out.size}"
        }
        var outIndex = 0
        for (outY in 0 until outHeight) {
            val yStart = outY * factor
            val yEnd = min(yStart + factor, height)
            for (outX in 0 until outWidth) {
                val xStart = outX * factor
                val xEnd = min(xStart + factor, width)
                var sum = 0
                var count = 0
                for (y in yStart until yEnd) {
                    var index = y * stride + xStart
                    for (x in xStart until xEnd) {
                        sum += luma[index].toInt() and 0xFF
                        count++
                        index++
                    }
                }
                out[outIndex++] = if (count == 0) 0 else (sum / count).toByte()
            }
        }
        return DownscaledSize(outWidth, outHeight)
    }

    // -----------------------------------------------------------------------
    // Validation / small helpers
    // -----------------------------------------------------------------------

    private fun validatePlane(arraySize: Int, width: Int, height: Int, stride: Int) {
        require(width >= 0) { "width must be >= 0, was $width" }
        require(height >= 0) { "height must be >= 0, was $height" }
        require(stride >= width) { "stride ($stride) must be >= width ($width)" }
        if (width == 0 || height == 0) return
        val needed = (height - 1) * stride + width
        require(arraySize >= needed) {
            "luma array too small: need at least $needed elements for " +
                "${width}x$height with stride $stride, was $arraySize"
        }
    }

    private fun validateThresholds(highlightThreshold: Int, shadowThreshold: Int) {
        require(highlightThreshold in 0..256) {
            "highlightThreshold must be in 0..256, was $highlightThreshold"
        }
        require(shadowThreshold in -1..255) {
            "shadowThreshold must be in -1..255, was $shadowThreshold"
        }
    }

    private fun abs(value: Int): Int = if (value < 0) -value else value
}

/**
 * RGB histogram maths companion to [LumaMonitors]: per-channel 256-bin
 * histograms plus luma, from a downscaled ARGB plane. Pure Kotlin, reusable
 * output arrays, no per-pixel allocation — feed the result straight to a
 * histogram view's RGB mode.
 */
object RgbMonitors {

    /** Channel + luma bins (256 each). Arrays are the caller's `out` arrays. */
    data class RgbHistogram(
        val r: IntArray,
        val g: IntArray,
        val b: IntArray,
        val luma: IntArray,
        val totalPixels: Int,
    ) {
        /** Largest bin across all three channels (common normalisation peak). */
        val channelPeak: Int
            get() = maxOf(
                r.maxOrNull() ?: 0, g.maxOrNull() ?: 0, b.maxOrNull() ?: 0
            )

        /** Pixels with any channel at 255 (channel clipping), as a 0..100 percent. */
        val highlightClipPercent: Double
            get() = if (totalPixels == 0) 0.0
            else maxOf(r[255], g[255], b[255]) * 100.0 / totalPixels

        /** Pixels with any channel at 0, as a 0..100 percent. */
        val shadowClipPercent: Double
            get() = if (totalPixels == 0) 0.0
            else maxOf(r[0], g[0], b[0]) * 100.0 / totalPixels
    }

    /**
     * Fills 256-bin R/G/B/luma histograms from packed ARGB [pixels]
     * (alpha ignored, Rec.601 luma) and returns them wrapped. [out] arrays
     * are zeroed first so they can be reused every frame.
     */
    fun rgbHistogram(
        pixels: IntArray,
        width: Int,
        height: Int,
        stride: Int = width,
        outR: IntArray = IntArray(LumaMonitors.LEVELS),
        outG: IntArray = IntArray(LumaMonitors.LEVELS),
        outB: IntArray = IntArray(LumaMonitors.LEVELS),
        outLuma: IntArray = IntArray(LumaMonitors.LEVELS),
    ): RgbHistogram {
        require(width >= 0 && height >= 0) { "width/height must be >= 0" }
        require(stride >= width) { "stride ($stride) must be >= width ($width)" }
        for (out in listOf(outR, outG, outB, outLuma)) {
            require(out.size >= LumaMonitors.LEVELS) { "out must hold 256 bins, was ${out.size}" }
            out.fill(0, 0, LumaMonitors.LEVELS)
        }
        if (width == 0 || height == 0) return RgbHistogram(outR, outG, outB, outLuma, 0)
        require(pixels.size >= (height - 1) * stride + width) {
            "pixel array too small for ${width}x$height with stride $stride"
        }
        for (y in 0 until height) {
            var index = y * stride
            val rowEnd = index + width
            while (index < rowEnd) {
                val c = pixels[index++]
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF
                outR[r]++; outG[g]++; outB[b]++
                outLuma[(r * 77 + g * 150 + b * 29) shr 8]++
            }
        }
        return RgbHistogram(outR, outG, outB, outLuma, width * height)
    }
}
