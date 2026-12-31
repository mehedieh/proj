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

    /** JPEG quality for every image this app encodes. 100 = least loss; the file is larger. */
    const val JPEG_Q = 100
    const val ORIGINALS = "$FOLDER/Originals"

    /** Centre crop (x, y, w, h); see [QualityPolicy.cropRect]. */
    fun cropRect(sw: Int, sh: Int, aspectLong: Int, aspectShort: Int): IntArray =
        QualityPolicy.cropRect(sw, sh, aspectLong, aspectShort)

    /** True when the look and effects would not change a single pixel. */
    fun isNeutral(lutSource: String?, fx: FxParams): Boolean =
        (lutSource == null || fx.intensity <= 0.001f) && fx.grain <= 0.001f && fx.blur <= 0.001f &&
            fx.halation <= 0.001f && fx.bloom <= 0.001f && fx.vignette <= 0.001f && fx.border == Borders.NONE

    /**
     * True when the camera's own JPEG can be saved byte-for-byte: no look, no effects and no crop.
     * Then nothing is decoded or re-encoded, so there is zero generation loss.
     */
    fun canPassThrough(lutSource: String?, fx: FxParams, sw: Int, sh: Int, aspectLong: Int, aspectShort: Int): Boolean {
        return isNeutral(lutSource, fx) && QualityPolicy.isFullFrame(sw, sh, aspectLong, aspectShort)
    }

    /** Pixel size of the camera JPEG, read from its header without decoding it. */
    fun jpegSize(jpeg: ByteArray): IntArray {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, o)
        return intArrayOf(o.outWidth, o.outHeight)
    }

    /**
     * @param rotation clockwise degrees needed to make the decoded pixels upright
     * @param aspectLong/aspectShort target shape, e.g. 4:3, applied to the long/short sides
     */
    fun render(
        jpeg: ByteArray, rotation: Int, aspectLong: Int, aspectShort: Int,
        lut: LutTable?, fx: FxParams = FxParams(),
        /** Further exposures, already aligned to [jpeg] (same size and rotation): multiple exposure. */
        extra: List<ByteArray> = emptyList(),
        me: MeParams = MeParams()
    ): Bitmap {
        val strength = fx.intensity
        @Suppress("DEPRECATION")
        val dec = BitmapRegionDecoder.newInstance(jpeg, 0, jpeg.size, false)
            ?: throw IllegalStateException("Could not read camera image")
        val extraDec = ArrayList<BitmapRegionDecoder>(extra.size)
        try {
            val sw = dec.width
            val sh = dec.height
            for (e in extra) {
                @Suppress("DEPRECATION")
                val d = BitmapRegionDecoder.newInstance(e, 0, e.size, false)
                    ?: throw IllegalStateException("Could not read an exposure")
                extraDec.add(d)
                if (d.width != sw || d.height != sh) throw IllegalStateException("Exposures differ in size")
            }

            // centre-crop in source space so long:short matches the chosen aspect (no scaling)
            val cr = cropRect(sw, sh, aspectLong, aspectShort)
            val cx0 = cr[0]
            val cy0 = cr[1]
            val cw = cr[2]
            val ch = cr[3]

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
                val rect = Rect(cx0, cy0, cx0 + cw, cy0 + ch)
                val small = dec.decodeRegion(rect, so)
                val mw = small.width
                val mh = small.height
                val mp = IntArray(mw * mh)
                small.getPixels(mp, 0, mw, 0, 0, mw, mh)
                small.recycle()
                if (extraDec.isNotEmpty()) {
                    val layers = arrayListOf(mp)
                    for (d in extraDec) {
                        val eb = d.decodeRegion(rect, so)
                        val ep = IntArray(mw * mh)
                        // same rect and sample size give the same size; guard anyway
                        eb.getPixels(ep, 0, mw, 0, 0, minOf(mw, eb.width), minOf(mh, eb.height))
                        eb.recycle()
                        layers.add(ep)
                    }
                    ExposureBlend.blend(me, layers, mp.size, mp)
                }
                lut?.apply(mp, mp.size, strength)
                Effects.buildBlurMap(mp, mw, mh)
            } else null
            val rnd = java.util.Random()
            val seedX = rnd.nextFloat() * Effects.NOISE_SIZE
            val seedY = rnd.nextFloat() * Effects.NOISE_SIZE
            val px = IntArray(cw * STRIP)
            val tmp = if (rot != 0) IntArray(cw * STRIP) else null
            val layerBufs = List(extraDec.size) { IntArray(cw * STRIP) }
            val layers = if (extraDec.isEmpty()) null else listOf(px) + layerBufs

            var y0 = 0
            while (y0 < ch) {
                val h = minOf(STRIP, ch - y0)
                val region = dec.decodeRegion(Rect(cx0, cy0 + y0, cx0 + cw, cy0 + y0 + h), opts)
                region.getPixels(px, 0, cw, 0, 0, cw, h)
                region.recycle()
                val n = cw * h
                if (layers != null) {
                    // multiple exposure: blend the camera frames first, then grade once (like film)
                    for ((i, d) in extraDec.withIndex()) {
                        val rr = d.decodeRegion(Rect(cx0, cy0 + y0, cx0 + cw, cy0 + y0 + h), opts)
                        rr.getPixels(layerBufs[i], 0, cw, 0, 0, cw, h)
                        rr.recycle()
                    }
                    ExposureBlend.blend(me, layers, n, px)
                }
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
            for (d in extraDec) d.recycle()
        }
    }

    internal fun insertPending(ctx: Context, displayName: String, mime: String, folder: String = FOLDER): Uri? {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Images.Media.MIME_TYPE, mime)
            put(MediaStore.Images.Media.RELATIVE_PATH, folder)
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        return ctx.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
    }

    internal fun publish(ctx: Context, uri: Uri) {
        val values = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
        ctx.contentResolver.update(uri, values, null, null)
    }

    /**
     * Saves the processed photo at JPEG quality [JPEG_Q]. [cameraJpeg] is the camera's original
     * file: its EXIF (exposure, white balance, flash, capture time, sub-seconds, lens...) is copied
     * across, then the app's own tags are added. If the bitmap carries an Ultra HDR gain map
     * (Android 14+), Bitmap.compress writes it too.
     */
    /** JPEG / HEIF / TIFF graded save. HEIF via HeifWriter to a temp file then MediaStore. */
    fun saveFormatted(ctx: Context, bmp: Bitmap, meta: Meta, baseName: String,
                      format: String, cameraJpeg: ByteArray? = null): Uri? {
        if (format == "JPEG") return saveJpeg(ctx, bmp, meta, baseName, cameraJpeg)
        val ext = if (format == "HEIF") "heic" else "tif"
        val mime = if (format == "HEIF") "image/heic" else "image/tiff"
        val uri = insertPending(ctx, "$baseName.$ext", mime) ?: return null
        return try {
            if (format == "HEIF") {
                val tmp = java.io.File(ctx.cacheDir, "$baseName.heic")
                com.mehedi.fndrcam.pro.Formats.encodeHeifToFile(bmp, tmp)
                ctx.contentResolver.openOutputStream(uri)?.use { out ->
                    tmp.inputStream().use { it.copyTo(out) }
                } ?: throw IllegalStateException("no output stream")
                tmp.delete()
            } else {
                ctx.contentResolver.openOutputStream(uri)?.use { out ->
                    com.mehedi.fndrcam.pro.Formats.writeTiff(bmp, out,
                        com.mehedi.fndrcam.pro.TiffMeta(
                            make = android.os.Build.MANUFACTURER, model = android.os.Build.MODEL,
                            software = "CKMRA", description = meta.look + " / " + meta.lensLabel,
                            iso = meta.iso, exposureSeconds = meta.exposureNs?.let { it / 1e9 },
                            fNumber = meta.fNumber?.toDouble(), focalMm = meta.focalMm?.toDouble(),
                            focal35Mm = meta.focal35))
                } ?: throw IllegalStateException("no output stream")
            }
            publish(ctx, uri); uri
        } catch (e: Exception) {
            e.printStackTrace()
            try { ctx.contentResolver.delete(uri, null, null) } catch (_: Exception) {}
            null
        }
    }

    fun saveJpeg(ctx: Context, bmp: Bitmap, meta: Meta, baseName: String, cameraJpeg: ByteArray? = null): Uri? {
        val cr = ctx.contentResolver
        val uri = insertPending(ctx, "$baseName.jpg", "image/jpeg") ?: return null
        try {
            cr.openOutputStream(uri)?.use { bmp.compress(Bitmap.CompressFormat.JPEG, JPEG_Q, it) }
                ?: throw IllegalStateException("no output stream")
            try {
                cr.openFileDescriptor(uri, "rw")?.use { pfd ->
                    val ex = ExifInterface(pfd.fileDescriptor)
                    cameraJpeg?.let { copyCameraExif(it, ex) }
                    writeMeta(ex, meta, keepCameraTime = cameraJpeg != null)
                    ex.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
                    ex.setAttribute(ExifInterface.TAG_PIXEL_X_DIMENSION, bmp.width.toString())
                    ex.setAttribute(ExifInterface.TAG_PIXEL_Y_DIMENSION, bmp.height.toString())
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

    private fun writeMeta(ex: ExifInterface, m: Meta, keepCameraTime: Boolean = false) {
        val now = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).format(Date())
        if (ex.getAttribute(ExifInterface.TAG_MAKE) == null) ex.setAttribute(ExifInterface.TAG_MAKE, Build.MANUFACTURER)
        if (ex.getAttribute(ExifInterface.TAG_MODEL) == null) ex.setAttribute(ExifInterface.TAG_MODEL, Build.MODEL)
        ex.setAttribute(ExifInterface.TAG_SOFTWARE, "CKMRA")
        // the moment the shutter fired, not the moment processing finished
        if (!keepCameraTime || ex.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL) == null) {
            ex.setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, now)
            ex.setAttribute(ExifInterface.TAG_DATETIME_DIGITIZED, now)
        }
        if (ex.getAttribute(ExifInterface.TAG_DATETIME) == null || !keepCameraTime) ex.setAttribute(ExifInterface.TAG_DATETIME, now)
        if (ex.getAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL) == null) {
            val off = SimpleDateFormat("XXX", Locale.US).format(Date())
            ex.setAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL, off)
            ex.setAttribute(ExifInterface.TAG_OFFSET_TIME, off)
        }
        ex.setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION, "${m.look} / ${m.lensLabel}")
        m.iso?.let { ex.setAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, it.toString()) }
        m.exposureNs?.let { ex.setAttribute(ExifInterface.TAG_EXPOSURE_TIME, (it / 1_000_000_000.0).toString()) }
        m.fNumber?.let { ex.setAttribute(ExifInterface.TAG_F_NUMBER, it.toString()) }
        m.focalMm?.let { ex.setAttribute(ExifInterface.TAG_FOCAL_LENGTH, "${(it * 1000).roundToInt()}/1000") }
        m.focal35?.let { if (it > 0) ex.setAttribute(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, it.toString()) }
        m.evBias?.let { ex.setAttribute(ExifInterface.TAG_EXPOSURE_BIAS_VALUE, "${(it * 100).roundToInt()}/100") }
    }

    /**
     * Every EXIF tag worth keeping from the camera's JPEG. Orientation, pixel dimensions and the
     * embedded thumbnail are left out on purpose: the processed image is upright and may be cropped.
     */
    internal val CAMERA_TAGS = listOf(
        ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_DATETIME,
        ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME_DIGITIZED,
        ExifInterface.TAG_SUBSEC_TIME, ExifInterface.TAG_SUBSEC_TIME_ORIGINAL, ExifInterface.TAG_SUBSEC_TIME_DIGITIZED,
        ExifInterface.TAG_OFFSET_TIME, ExifInterface.TAG_OFFSET_TIME_ORIGINAL, ExifInterface.TAG_OFFSET_TIME_DIGITIZED,
        ExifInterface.TAG_EXPOSURE_TIME, ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_APERTURE_VALUE,
        ExifInterface.TAG_SHUTTER_SPEED_VALUE, ExifInterface.TAG_BRIGHTNESS_VALUE, ExifInterface.TAG_MAX_APERTURE_VALUE,
        ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, ExifInterface.TAG_SENSITIVITY_TYPE,
        ExifInterface.TAG_EXPOSURE_PROGRAM, ExifInterface.TAG_EXPOSURE_MODE, ExifInterface.TAG_EXPOSURE_BIAS_VALUE,
        ExifInterface.TAG_METERING_MODE, ExifInterface.TAG_LIGHT_SOURCE, ExifInterface.TAG_FLASH,
        ExifInterface.TAG_WHITE_BALANCE, ExifInterface.TAG_FOCAL_LENGTH, ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM,
        ExifInterface.TAG_DIGITAL_ZOOM_RATIO, ExifInterface.TAG_SCENE_CAPTURE_TYPE, ExifInterface.TAG_SCENE_TYPE,
        ExifInterface.TAG_SUBJECT_DISTANCE, ExifInterface.TAG_SUBJECT_DISTANCE_RANGE,
        ExifInterface.TAG_LENS_MAKE, ExifInterface.TAG_LENS_MODEL, ExifInterface.TAG_LENS_SPECIFICATION,
        ExifInterface.TAG_COLOR_SPACE, ExifInterface.TAG_EXIF_VERSION, ExifInterface.TAG_GAIN_CONTROL,
        ExifInterface.TAG_CONTRAST, ExifInterface.TAG_SATURATION, ExifInterface.TAG_SHARPNESS,
        ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF, ExifInterface.TAG_GPS_LONGITUDE,
        ExifInterface.TAG_GPS_LONGITUDE_REF, ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_ALTITUDE_REF,
        ExifInterface.TAG_GPS_TIMESTAMP, ExifInterface.TAG_GPS_DATESTAMP, ExifInterface.TAG_GPS_PROCESSING_METHOD
    )

    private fun copyCameraExif(cameraJpeg: ByteArray, dst: ExifInterface) {
        try {
            val src = ExifInterface(ByteArrayInputStream(cameraJpeg))
            for (t in CAMERA_TAGS) src.getAttribute(t)?.let { dst.setAttribute(t, it) }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    /**
     * Saves the camera's JPEG exactly as delivered (pixels untouched, never re-encoded) and adds the
     * app's tags. The camera's EXIF orientation is kept, so viewers turn it upright.
     * [folder] is [FOLDER] for a normal photo or [ORIGINALS] for the untouched copy of a graded shot.
     */
    fun saveCameraJpeg(ctx: Context, jpeg: ByteArray, meta: Meta, baseName: String, folder: String = FOLDER): Uri? {
        val cr = ctx.contentResolver
        val uri = insertPending(ctx, "$baseName.jpg", "image/jpeg", folder) ?: return null
        try {
            cr.openOutputStream(uri)?.use { it.write(jpeg) } ?: throw IllegalStateException("no output stream")
            try {
                cr.openFileDescriptor(uri, "rw")?.use { pfd ->
                    // saveAttributes rewrites only the EXIF segment; the compressed image data is copied as-is
                    val ex = ExifInterface(pfd.fileDescriptor)
                    writeMeta(ex, meta, keepCameraTime = true)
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
            cr.openOutputStream(uri)?.use { bmp.compress(Bitmap.CompressFormat.JPEG, JPEG_Q, it) }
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
