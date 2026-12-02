package com.mehedi.fndrcam

import kotlin.math.roundToInt

/**
 * Pure decisions behind "maximum native quality" (no Android types, unit tested on the JVM).
 */
object QualityPolicy {

    /** Bytes of working memory a processed still needs per output pixel (ARGB bitmap + strips + headroom). */
    const val BYTES_PER_PIXEL = 5L

    /** Share of the app's heap a single still may use, leaving room for the preview and the UI. */
    const val HEAP_SHARE = 0.6

    /**
     * Centre crop (x, y, w, h) of a [sw]×[sh] image whose long:short sides should be
     * [aspectLong]:[aspectShort]. Never scales; within 1 % of the source shape = no crop.
     */
    fun cropRect(sw: Int, sh: Int, aspectLong: Int, aspectShort: Int): IntArray {
        val target = aspectLong.toDouble() / aspectShort.toDouble()
        val srcLong = maxOf(sw, sh)
        val srcShort = minOf(sw, sh)
        var cropLong = srcLong
        var cropShort = srcShort
        if (srcLong.toDouble() / srcShort > target) cropLong = (srcShort * target).roundToInt()
        else cropShort = (srcLong / target).roundToInt()
        // Sensors are rarely exactly 4:3 (4080×3072 is 1.328). Within 1 % of the requested shape the
        // user means "the sensor's frame": keep every pixel instead of trimming a sliver.
        if (kotlin.math.abs(srcLong.toDouble() / srcShort / target - 1.0) < 0.01) { cropLong = srcLong; cropShort = srcShort }
        val cw = if (sw >= sh) cropLong else cropShort
        val ch = if (sw >= sh) cropShort else cropLong
        return intArrayOf((sw - cw) / 2, (sh - ch) / 2, cw, ch)
    }

    fun isFullFrame(sw: Int, sh: Int, aspectLong: Int, aspectShort: Int): Boolean {
        val r = cropRect(sw, sh, aspectLong, aspectShort)
        return r[2] == sw && r[3] == sh
    }

    /**
     * Default still size: the largest normal-mode (non full-sensor) size that can be processed
     * within the heap. Full-sensor "max res" modes stay opt-in: they are slower, disable RAW and on
     * quad-Bayer sensors are often noisier per pixel than the binned native output.
     * @return index into the lists, or 0 if nothing qualifies
     */
    fun defaultResIndex(areas: List<Long>, maxRes: List<Boolean>, heapBytes: Long): Int {
        val budget = (heapBytes * HEAP_SHARE).toLong()
        var best = -1
        var fallback = -1
        for (i in areas.indices) {
            if (maxRes[i]) continue
            if (fallback < 0 || areas[i] < areas[fallback]) fallback = i
            if (areas[i] * BYTES_PER_PIXEL > budget) continue
            if (best < 0 || areas[i] > areas[best]) best = i
        }
        return when {
            best >= 0 -> best
            fallback >= 0 -> fallback   // nothing fits: the smallest normal size
            else -> 0
        }
    }
}
