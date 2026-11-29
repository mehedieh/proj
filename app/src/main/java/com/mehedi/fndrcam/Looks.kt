package com.mehedi.fndrcam

/**
 * The colour looks, shared by the live preview (GPU) and the saved photo (CPU) so they always match.
 * Index 0 is "no grade"; every other entry has a 512x512 LUT asset.
 */
object Looks {
    val names = listOf("NONE", "NATURAL", "GR STREET", "MONO NOIR", "MONO CLASSIC")
    val short = listOf("NONE", "NATURAL", "GR", "NOIR", "CLASSIC")
    val assets: List<String?> = listOf(
        null,
        "natural_lut.png",
        "gr_lut.png",
        "mono_noir_lut.png",
        "mono_classic_lut.png"
    )

    /** NATURAL: an iPhone-inspired rendering, used by default. */
    const val DEFAULT = 1
}
