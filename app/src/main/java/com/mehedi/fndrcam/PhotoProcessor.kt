package com.mehedi.fndrcam

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.DngCreator
import android.media.Image
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayInputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Full-resolution still processing: decode the camera JPEG in strips, centre-crop to the chosen
 * aspect, apply the look, rotate upright, and save with EXIF. Strip-based so even 50MP photos
 * only ever hold one output bitmap in memory.
 */
object PhotoProcessor {

    const val FOLDER = "Pictures/CKMRA"
    private const val STRIP = 256

    data class Meta(
        val iso: Int?,
        val exposureNs: Long?,
        val fNumber: Float?,
        val focalMm: Float?,
        val focal35: Int?,
        val evBias: Double?,
        val look: String,
        val lensLabel: String
    )

    fun newBaseName(): String =
        "CKMRA_" + SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())

    /** Clockwise rotation (degrees) stored in the JPEG's EXIF by the camera, 0 if none. */
    fun exifRotation(jpeg: ByteArray): Int = try {
        val ex = ExifInterface(ByteArrayInputStream(jpeg))
        when (ex.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90
            ExifInterface.ORIENTATION_ROTATE_180 -> 180
            ExifInterface.ORIENTATION_ROTATE_270 -> 270
            else -> 0
        }
    } catch (e: Exception) {
        0
    }

    fun exifOrientationFor(degrees: Int): Int = when (((degrees % 360) + 360) % 360) {
        90 -> ExifInterface.ORIENTATION_ROTATE_90
        180 -> ExifInterface.ORIENTATION_ROTATE_180
        270 -> ExifInterface.ORIENTATION_ROTATE_270
        else -> ExifInterface.ORIENTATION_NORMAL
    }

    /**
     * @param rotation clockwise degrees needed to make the decoded pixels upright
     * @param aspectLong/aspectShort target shape, e.g. 4:3, applied to the long/short sides
     */
    fun render(
        jpeg: ByteArray, rotation: Int, aspectLong: Int, aspectShort: Int,
        lut: LutTable?, fx: FxParams = FxParams()
    ): Bitmap {
        val strength = fx.intensity
        @Suppress("DEPRECATION")
        val dec = BitmapRegionDecoder.newInstance(jpeg, 0, jpeg.size, false)
            ?: throw IllegalStateException("Could not read camera image")
        try {
            val sw = dec.width
            val sh = dec.height

            // centre-crop in source space so long:short matches the chosen aspect
            val target = aspectLong.toDouble() / aspectShort.toDouble()
            val srcLong = maxOf(sw, sh)
            val srcShort = minOf(sw, sh)
            var cropLong = srcLong
            var cropShort = srcShort
            if (srcLong.toDouble() / srcShort > target) cropLong = (srcShort * target).roundToInt()
            else cropShort = (srcLong / target).roundToInt()
            val cw = if (sw >= sh) cropLong else cropShort
            val ch = if (sw >= sh) cropShort else cropLong
            val cx0 = (sw - cw) / 2
            val cy0 = (sh - ch) / 2

            val rot = ((rotation % 360) + 360) % 360
            val turned = rot == 90 || rot == 270
            val dw = if (turned) ch else cw
            val dh = if (turned) cw else ch
            val out = Bitmap.createBitmap(dw, dh, Bitmap.Config.ARGB_8888)

            val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }

            // blur / bloom / halation read a small blurred copy of the graded frame
            val map = if (fx.needsBlurMap()) {
                var sample = 1
                while (minOf(cw, ch) / (sample * 2) >= 600) sample *= 2
                val so = BitmapFactory.Options().apply {
                    inPreferredConfig = Bitmap.Config.ARGB_8888; inSampleSize = sample
                }
                val small = dec.decodeRegion(Rect(cx0, cy0, cx0 + cw, cy0 + ch), so)
                val mw = small.width
                val mh = small.height
                val mp = IntArray(mw * mh)
                small.getPixels(mp, 0, mw, 0, 0, mw, mh)
                small.recycle()
                lut?.apply(mp, mp.size, strength)
                Effects.buildBlurMap(mp, mw, mh)
            } else null
            val rnd = java.util.Random()
            val seedX = rnd.nextFloat() * Effects.NOISE_SIZE
            val seedY = rnd.nextFloat() * Effects.NOISE_SIZE
            val px = IntArray(cw * STRIP)
            val tmp = if (rot != 0) IntArray(cw * STRIP) else null

            var y0 = 0
            while (y0 < ch) {
                val h = minOf(STRIP, ch - y0)
                val region = dec.decodeRegion(Rect(cx0, cy0 + y0, cx0 + cw, cy0 + y0 + h), opts)
                region.getPixels(px, 0, cw, 0, 0, cw, h)
                region.recycle()
                val n = cw * h
                lut?.apply(px, n, strength)
                Effects.apply(px, cw, h, y0, cw, ch, map, fx, seedX, seedY)
                when (rot) {
                    0 -> out.setPixels(px, 0, cw, 0, y0, cw, h)
                    180 -> {
                        val t = tmp!!
                        for (i in 0 until n) t[i] = px[n - 1 - i]
                        out.setPixels(t, 0, cw, 0, dh - y0 - h, cw, h)
                    }
                    90 -> {
                        // source (x, y) -> destination (ch - 1 - y, x)
                        val t = tmp!!
                        for (yy in 0 until h) {
                            val row = yy * cw
                            val col = h - 1 - yy
                            for (x in 0 until cw) t[x * h + col] = px[row + x]
                        }
                        out.setPixels(t, 0, h, dw - y0 - h, 0, h, cw)
                    }
                    else -> { // 270: source (x, y) -> destination (y, cw - 1 - x)
                        val t = tmp!!
                        for (yy in 0 until h) {
                            val row = yy * cw
                            for (x in 0 until cw) t[(cw - 1 - x) * h + yy] = px[row + x]
                        }
                        out.setPixels(t, 0, h, y0, 0, h, cw)
                    }
                }
                y0 += h
            }
            if (fx.border != Borders.NONE) {
                Borders.draw(android.graphics.Canvas(out), 0f, 0f, dw.toFloat(), dh.toFloat(), fx.border)
            }
            return out
        } finally {
            dec.recycle()
        }
    }

    internal fun insertPending(ctx: Context, displayName: String, mime: String): Uri? {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Images.Media.MIME_TYPE, mime)
            put(MediaStore.Images.Media.RELATIVE_PATH, FOLDER)
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        return ctx.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
    }

    internal fun publish(ctx: Context, uri: Uri) {
        val values = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
        ctx.contentResolver.update(uri, values, null, null)
    }

    fun saveJpeg(ctx: Context, bmp: Bitmap, meta: Meta, baseName: String): Uri? {
        val cr = ctx.contentResolver
        val uri = insertPending(ctx, "$baseName.jpg", "image/jpeg") ?: return null
        try {
            cr.openOutputStream(uri)?.use { bmp.compress(Bitmap.CompressFormat.JPEG, 97, it) }
                ?: throw IllegalStateException("no output stream")
            try {
                cr.openFileDescriptor(uri, "rw")?.use { pfd ->
                    val ex = ExifInterface(pfd.fileDescriptor)
                    writeMeta(ex, meta)
                    ex.saveAttributes()
                }
            } catch (e: Exception) {
                e.printStackTrace() // photo is fine without metadata
            }
            publish(ctx, uri)
            return uri
        } catch (e: Exception) {
            e.printStackTrace()
            try { cr.delete(uri, null, null) } catch (_: Exception) {}
            return null
        }
    }

    private fun writeMeta(ex: ExifInterface, m: Meta) {
        val now = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).format(Date())
        ex.setAttribute(ExifInterface.TAG_MAKE, Build.MANUFACTURER)
        ex.setAttribute(ExifInterface.TAG_MODEL, Build.MODEL)
        ex.setAttribute(ExifInterface.TAG_SOFTWARE, "CKMRA")
        ex.setAttribute(ExifInterface.TAG_DATETIME, now)
        ex.setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, now)
        ex.setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION, "${m.look} / ${m.lensLabel}")
        ex.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
        m.iso?.let { ex.setAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, it.toString()) }
        m.exposureNs?.let { ex.setAttribute(ExifInterface.TAG_EXPOSURE_TIME, (it / 1_000_000_000.0).toString()) }
        m.fNumber?.let { ex.setAttribute(ExifInterface.TAG_F_NUMBER, it.toString()) }
        m.focalMm?.let { ex.setAttribute(ExifInterface.TAG_FOCAL_LENGTH, "${(it * 1000).roundToInt()}/1000") }
        m.focal35?.let { if (it > 0) ex.setAttribute(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, it.toString()) }
        m.evBias?.let { ex.setAttribute(ExifInterface.TAG_EXPOSURE_BIAS_VALUE, "${(it * 100).roundToInt()}/100") }
    }

    /** RAW pixels copied out of the camera's buffer, so the reader can be reused at once. */
    class RawData(val width: Int, val height: Int, val pixels: java.nio.ByteBuffer)

    /** Copy a RAW_SENSOR image into a densely packed buffer (2 bytes per pixel, no row padding). */
    fun copyRaw(image: Image): RawData {
        val plane = image.planes[0]
        val w = image.width
        val h = image.height
        val rowBytes = w * 2
        val src = plane.buffer
        val stride = plane.rowStride
        val dst = java.nio.ByteBuffer.allocateDirect(rowBytes * h)
        val row = ByteArray(rowBytes)
        for (y in 0 until h) {
            src.position(y * stride)
            src.get(row, 0, rowBytes)
            dst.put(row)
        }
        dst.rewind()
        return RawData(w, h, dst)
    }

    fun saveDng(
        ctx: Context, chars: CameraCharacteristics, result: CaptureResult,
        raw: RawData, exifOrientation: Int, baseName: String
    ): Uri? {
        val cr = ctx.contentResolver
        val uri = insertPending(ctx, "$baseName.dng", "image/x-adobe-dng") ?: return null
        return try {
            DngCreator(chars, result).use { dng ->
                dng.setOrientation(exifOrientation)
                cr.openOutputStream(uri)?.use {
                    dng.writeByteBuffer(it, android.util.Size(raw.width, raw.height), raw.pixels, 0)
                } ?: throw IllegalStateException("no output stream")
            }
            publish(ctx, uri)
            uri
        } catch (e: Exception) {
            e.printStackTrace()
            try { cr.delete(uri, null, null) } catch (_: Exception) {}
            null
        }
    }

    internal val COPY_TAGS = listOf(
        ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_DATETIME,
        ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,
        ExifInterface.TAG_EXPOSURE_TIME, ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_FOCAL_LENGTH,
        ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, ExifInterface.TAG_EXPOSURE_BIAS_VALUE,
        ExifInterface.TAG_IMAGE_DESCRIPTION
    )

    /** Save a cropped copy, carrying over the source photo's camera metadata. */
    fun saveCropped(ctx: Context, bmp: Bitmap, source: Uri): Uri? {
        val cr = ctx.contentResolver
        val src = try {
            cr.openInputStream(source)?.use { ins ->
                val ex = ExifInterface(ins)
                COPY_TAGS.associateWith { ex.getAttribute(it) }
            }
        } catch (e: Exception) { null }

        val uri = insertPending(ctx, newBaseName() + "_crop.jpg", "image/jpeg") ?: return null
        try {
            cr.openOutputStream(uri)?.use { bmp.compress(Bitmap.CompressFormat.JPEG, 97, it) }
                ?: throw IllegalStateException("no output stream")
            try {
                cr.openFileDescriptor(uri, "rw")?.use { pfd ->
                    val ex = ExifInterface(pfd.fileDescriptor)
                    src?.forEach { (k, v) -> if (v != null) ex.setAttribute(k, v) }
                    ex.setAttribute(ExifInterface.TAG_SOFTWARE, "CKMRA")
                    ex.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
                    ex.saveAttributes()
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
            publish(ctx, uri)
            return uri
        } catch (e: Exception) {
            e.printStackTrace()
            try { cr.delete(uri, null, null) } catch (_: Exception) {}
            return null
        }
    }
}
