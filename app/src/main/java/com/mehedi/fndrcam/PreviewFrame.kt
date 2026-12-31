package com.mehedi.fndrcam

/**
 * Single source of truth for the full-screen camera frame.
 * The preview fills the whole display edge-to-edge, behind the top pills
 * and the deck. The capture frame is the largest true-aspect rectangle
 * centred in the display and used as the overlay guide; the live preview
 * is a single full-display GL pass with one texture transform, so there
 * are no black bars, no distortion and no seam at the frame edge.
 * Plate/mode
 * never change the frame.
 */
object PreviewFrame {
    const val TOP_BAR_DP = 64f

    /**
     * Exact height of the deck's normal content, top pad to bottom
     * pad: 10 + SS/EV pills 66 + 10 + WB/readout row 50 + 12 +
     * shutter row 78 + 10 + gallery/PHOTO-VIDEO row 50 + 10 bottom
     * pad = 296dp (between the original 324dp and the pressed
     * 260dp). The deck is exactly this tall on every
     * screen — never stretched by screen height, never shorter than
     * its content — so no row is squeezed/clipped at either edge and
     * the preview gains the freed space.
     */
    const val DECK_CONTENT_DP = 296f

    fun deckHeightDp(screenHeightDp: Float): Float = DECK_CONTENT_DP

    /** Largest (width, height) of aspect short:long fitting regionW x regionH. */
    fun frameSize(regionW: Float, regionH: Float, shortSide: Int, longSide: Int): Pair<Float, Float> {
        if (regionW <= 0f || regionH <= 0f) return 0f to 0f
        val ra = shortSide.toFloat() / longSide.toFloat() // portrait width / height
        val w = minOf(regionW, regionH * ra)
        return w to w / ra
    }
}
