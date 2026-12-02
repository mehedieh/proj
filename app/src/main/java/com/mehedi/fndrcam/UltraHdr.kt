package com.mehedi.fndrcam

import android.graphics.Bitmap
import android.graphics.BitmapRegionDecoder
import android.graphics.Gainmap
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.hardware.camera2.params.StreamConfigurationMap
import android.os.Build
import android.util.Size
import androidx.annotation.RequiresApi

/**
 * Ultra HDR (JPEG_R: an SDR JPEG plus a gain map that HDR screens use to brighten highlights).
 *
 * Only offered when the phone runs Android 14+ AND the lens lists JPEG_R as an output at the
 * chosen still size. Nothing is synthesised: the gain map always comes from the camera.
 *  - NONE look, no effects, no crop: the camera's JPEG_R file is saved byte-for-byte.
 *  - With a look: the LUT grades the SDR base and the camera's gain map is re-attached
 *    (cropped/rotated to match), so HDR screens still get the camera's highlight boost.
 */
object UltraHdr {

    fun platformSupports(): Boolean = Build.VERSION.SDK_INT >= 34

    /** True if this lens can deliver JPEG_R at exactly [size]. */
    fun supported(map: StreamConfigurationMap?, size: Size?): Boolean {
        if (!platformSupports() || map == null || size == null) return false
        return try {
            map.getOutputSizes(ImageFormat.JPEG_R)?.any { it.width == size.width && it.height == size.height } == true
        } catch (e: Throwable) {
            false
        }
    }

    /**
     * Copies the camera's gain map onto the processed photo [out] (already cropped to the aspect and
     * rotated upright by [rotation]). No-op below Android 14 or when the camera JPEG has no gain map.
     * @return true if a gain map was attached
     */
    fun carryGainmap(jpeg: ByteArray, out: Bitmap, rotation: Int, aspectLong: Int, aspectShort: Int): Boolean {
        if (!platformSupports()) return false
        return try {
            attach(jpeg, out, rotation, aspectLong, aspectShort)
        } catch (e: Throwable) {
            e.printStackTrace()
            false // the SDR photo is still saved; it just isn't HDR
        }
    }

    @RequiresApi(34)
    private fun attach(jpeg: ByteArray, out: Bitmap, rotation: Int, aspectLong: Int, aspectShort: Int): Boolean {
        @Suppress("DEPRECATION")
        val dec = BitmapRegionDecoder.newInstance(jpeg, 0, jpeg.size, false) ?: return false
        try {
            val sw = dec.width
            val sh = dec.height
            val crop = PhotoProcessor.cropRect(sw, sh, aspectLong, aspectShort)
            // Decode the cropped region small (≤ ~4 MP): the gain map comes with it at the same
            // relative scale. Gain maps are smooth (usually ¼ resolution already), so this costs
            // little detail and keeps memory low even on 50 MP+ shots.
            var sample = 1
            while (crop[2].toLong() * crop[3] / (sample.toLong() * sample) > 4_000_000L) sample *= 2
            val opts = android.graphics.BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
                inSampleSize = sample
            }
            val base = dec.decodeRegion(Rect(crop[0], crop[1], crop[0] + crop[2], crop[1] + crop[3]), opts)
                ?: return false
            try {
                val gm = base.gainmap ?: return false
                val contents = gm.gainmapContents
                val rot = ((rotation % 360) + 360) % 360
                val m = Matrix().apply { if (rot != 0) postRotate(rot.toFloat()) }
                var turned = Bitmap.createBitmap(contents, 0, 0, contents.width, contents.height, m, true)
                // own copy, independent of the decode we're about to recycle
                if (turned === contents) turned = contents.copy(contents.config ?: Bitmap.Config.ARGB_8888, false)
                val g = Gainmap(turned)
                gm.ratioMin.let { g.setRatioMin(it[0], it[1], it[2]) }
                gm.ratioMax.let { g.setRatioMax(it[0], it[1], it[2]) }
                gm.gamma.let { g.setGamma(it[0], it[1], it[2]) }
                gm.epsilonSdr.let { g.setEpsilonSdr(it[0], it[1], it[2]) }
                gm.epsilonHdr.let { g.setEpsilonHdr(it[0], it[1], it[2]) }
                g.displayRatioForFullHdr = gm.displayRatioForFullHdr
                g.minDisplayRatioForHdrTransition = gm.minDisplayRatioForHdrTransition
                out.gainmap = g
                return true
            } finally {
                base.recycle()
            }
        } finally {
            dec.recycle()
        }
    }
}
