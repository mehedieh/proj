package com.mehedi.fndrcam

/**
 * Single source of truth for the full-screen camera frame.
 * The preview fills the whole display edge-to-edge, behind the top pills
 * and the deck. The capture frame is the largest true-aspect rectangle
 * centred in the display; outside it the same preview is cover-filled at
 * full brightness in GL, so there are no black bars and no distortion.
 * Plate/mode
 * never change the frame.
 */
object PreviewFrame {
    const val TOP_BAR_DP = 64f

    /**
     * Exact height of the deck's normal content, top pad to bottom pad:
     * 12 + SS/EV pills 76 + 12 + WB/readout row 52 + 14 + shutter row 84
     * + 10 + gallery/PHOTO-VIDEO row 52 + 12 bottom pad = 324dp.
     * The deck must never be shorter than this or its top row (SS/EV
     * pills) is squeezed/clipped at the deck's top edge. The old 318dp
     * floor was 6dp short of the content.
     */
    const val DECK_CONTENT_DP = 324f

    fun deckHeightDp(screenHeightDp: Float): Float =
        (screenHeightDp * 0.38f).coerceIn(DECK_CONTENT_DP, 344f)

    /** Largest (width, height) of aspect short:long fitting regionW x regionH. */
    fun frameSize(regionW: Float, regionH: Float, shortSide: Int, longSide: Int): Pair<Float, Float> {
        if (regionW <= 0f || regionH <= 0f) return 0f to 0f
        val ra = shortSide.toFloat() / longSide.toFloat() // portrait width / height
        val w = minOf(regionW, regionH * ra)
        return w to w / ra
    }
}
