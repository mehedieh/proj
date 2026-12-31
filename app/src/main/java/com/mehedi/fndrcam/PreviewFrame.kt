package com.mehedi.fndrcam

/**
 * Single source of truth for the kept matte camera frame (reference UI).
 * Top bar 64dp, preview inset 16dp each side with rounded corners, fixed
 * deck below. Frame width is always screen width minus the 16dp margins;
 * height follows the selected aspect but is capped to the region between
 * top bar and deck, with the image cover-cropped inside the frame. A tall
 * aspect (16:9 portrait) therefore never produces narrow black side bars.
 * Plate/mode never change the frame.
 */
object PreviewFrame {
    const val TOP_BAR_DP = 64f
    const val SIDE_MARGIN_DP = 16f
    fun deckHeightDp(screenHeightDp: Float): Float =
        (screenHeightDp * 0.38f).coerceIn(318f, 344f)
}
