package com.mehedi.fndrcam

/**
 * Single source of truth for the camera preview frame.
 *
 * The preview rect is determined ONLY by the selected aspect ratio and the
 * screen size. It must never depend on the Action Plate (PRO/MIN/ADV), the
 * NT/NO/FM/MO mode, or how many controls a plate shows: switching plates
 * changes only the control deck, never the framing. The deck therefore has
 * a fixed height on every plate; shorter plates absorb the difference as
 * matte spacing inside the deck, and taller content (waveform, recipe
 * strip, recording strip) overlays above the deck instead of shrinking it.
 */
object PreviewFrame {
    /** Reference top bar: tiny gear / centred status / hexagon, 44dp tall. */
    const val TOP_BAR_DP = 44f

    /** Fixed control-deck height for a screen of [screenHeightDp]. Plate-independent. */
    fun deckHeightDp(screenHeightDp: Float): Float =
        (screenHeightDp * 0.30f).coerceIn(238f, 264f)
}
