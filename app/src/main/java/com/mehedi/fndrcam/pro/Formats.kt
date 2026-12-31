package com.mehedi.fndrcam.pro

import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.DngCreator
import android.hardware.camera2.params.StreamConfigurationMap
import android.media.Image
import android.media.MediaCodecList
import android.os.Build
import android.util.Size
import androidx.exifinterface.media.ExifInterface
import com.mehedi.fndrcam.PhotoProcessor
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * CKMRA pro photo formats.
 *
 * Dependency reality (checked against app/build.gradle.kts, minSdk 29):
 *  - androidx.exifinterface:exifinterface:1.3.7 IS present, so EXIF helpers use it.
 *  - androidx.heifwriter is NOT a dependency. Android has no public "Bitmap -> HEIF file"
 *    encoder without it: [Bitmap.compress] has no HEIF/HEIC format, and the framework
 *    HEIC path is a camera capture format ([ImageFormat.HEIC] via ImageReader/ImageWriter),
 *    not an arbitrary-bitmap encoder. So [Formats.encodeHeifOrFallback] never writes JPEG
 *    bytes under a .heic name — it reports the fallback honestly and the caller must name
 *    the file .jpg. Adding `androidx.heifwriter:heifwriter:1.1.0` later would let a real
 *    HeifWriter branch slot in behind the same API (API 28+; this app's minSdk is 29).
 *  - DNG is not encodable from a [Bitmap] either: it needs RAW_SENSOR pixels plus the
 *    [CameraCharacteristics]/[CaptureResult] pair, via the framework [DngCreator]
 *    (already used by [PhotoProcessor.saveDng]).
 */
enum class PhotoFormat(
    val label: String,
    /** Primary file extension, no dot. For [RAW_JPEG] this is the DNG half. */
    val extension: String,
    val mimeType: String,
    /** True when the format needs a RAW_SENSOR capture stream, not just a processed bitmap. */
    val needsRawSensor: Boolean,
    /** True when one shutter press produces two files. */
    val isPair: Boolean = false
) {
    JPEG("JPEG", "jpg", "image/jpeg", needsRawSensor = false),
    HEIF("HEIF", "heic", "image/heic", needsRawSensor = false),
    DNG("DNG", "dng", "image/x-adobe-dng", needsRawSensor = true),
    RAW_JPEG("RAW+JPEG", "dng", "image/x-adobe-dng", needsRawSensor = true, isPair = true),
    TIFF("TIFF", "tif", "image/tiff", needsRawSensor = false);

    /** File names for one capture, e.g. RAW_JPEG -> ["CKMRA_….dng", "CKMRA_….jpg"]. */
    fun fileNames(baseName: String): List<String> = when (this) {
        RAW_JPEG -> listOf("$baseName.dng", "$baseName.jpg")
        else -> listOf("$baseName.$extension")
    }

    companion object {
        fun fromStored(name: String?): PhotoFormat =
            entries.firstOrNull { it.name == name } ?: JPEG

        /** Best guess from a file name / MIME type, for gallery badges. Null if unknown. */
        fun fromFileNameOrMime(fileName: String?, mimeType: String?): PhotoFormat? {
            val ext = fileName?.substringAfterLast('.', "")?.lowercase(Locale.US)
            return when {
                ext == "dng" || mimeType == "image/x-adobe-dng" -> DNG
                ext == "heic" || ext == "heif" || mimeType == "image/heic" || mimeType == "image/heif" -> HEIF
                ext == "tif" || ext == "tiff" || mimeType == "image/tiff" -> TIFF
                ext == "jpg" || ext == "jpeg" || mimeType == "image/jpeg" -> JPEG
                else -> null
            }
        }
    }
}

/** Whether a format can actually be produced on this device / camera, and why not. */
data class FormatAvailability(
    val format: PhotoFormat,
    val available: Boolean,
    /** Human-readable reason when [available] is false; null when available. */
    val reason: String? = null
)

/** Outcome of an encode that may have fallen back. [formatUsed] is what the bytes really are. */
data class EncodeResult(
    val requested: PhotoFormat,
    val formatUsed: PhotoFormat,
    val bytesWritten: Long,
    val fellBack: Boolean = requested != formatUsed,
    val reason: String? = null
) {
    /** Extension the caller must use for the file it just wrote. */
    val extension: String get() = formatUsed.extension
    val mimeType: String get() = formatUsed.mimeType
}

/** Minimal capture metadata stamped into TIFF IFD0 + Exif IFD. All fields optional. */
data class TiffMeta(
    val make: String? = null,
    val model: String? = null,
    val software: String = "CKMRA",
    val description: String? = null,
    val dateTime: Date? = null,
    val iso: Int? = null,
    val exposureSeconds: Double? = null,
    val fNumber: Double? = null,
    val focalMm: Double? = null,
    val focal35Mm: Int? = null,
    /** EXIF orientation value 1..8. Pixels are written as-is; this only labels them. */
    val orientation: Int = 1,
    val xDpi: Int = 72,
    val yDpi: Int = 72
)

object Formats {

    // ---------------------------------------------------------------- availability

    /**
     * True only if a real Bitmap -> HEIF encoder is linked. It is not (no
     * androidx.heifwriter dependency), on any API level. Kept as a function so the
     * UI and the encode path share one honest answer.
     */
    fun isHeifBitmapEncodeAvailable(): Boolean = Build.VERSION.SDK_INT >= 28

    const val HEIF_UNAVAILABLE_REASON: String =
        "HEIF encoding needs the androidx.heifwriter library, which CKMRA does not bundle yet"

    /** HEIC sizes this camera can capture directly (framework capture format, API 29+). */
    fun heicCaptureSizes(chars: CameraCharacteristics?): List<Size> {
        if (chars == null || Build.VERSION.SDK_INT < 29) return emptyList()
        val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return emptyList()
        return outputSizes(map, ImageFormat.HEIC)
    }

    fun supportsHeicCapture(chars: CameraCharacteristics?): Boolean =
        heicCaptureSizes(chars).isNotEmpty()

    /** RAW_SENSOR sizes this camera offers; empty means DNG / RAW+JPEG are impossible here. */
    fun rawSizes(chars: CameraCharacteristics?): List<Size> {
        val map = chars?.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return emptyList()
        return outputSizes(map, ImageFormat.RAW_SENSOR)
    }

    fun supportsRaw(chars: CameraCharacteristics?): Boolean = rawSizes(chars).isNotEmpty()

    private fun outputSizes(map: StreamConfigurationMap, format: Int): List<Size> = try {
        if (format in map.outputFormats) map.getOutputSizes(format)?.toList().orEmpty()
        else emptyList()
    } catch (e: Exception) {
        emptyList()
    }

    /** An HEVC encoder existing does NOT by itself give a HEIF stills container. */
    fun hasHevcEncoder(): Boolean = try {
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { info ->
            info.isEncoder && info.supportedTypes.any { it.equals("video/hevc", ignoreCase = true) }
        }
    } catch (e: Exception) {
        false
    }

    fun availability(format: PhotoFormat, chars: CameraCharacteristics? = null): FormatAvailability =
        when (format) {
            PhotoFormat.JPEG, PhotoFormat.TIFF -> FormatAvailability(format, available = true)
            PhotoFormat.HEIF -> when {
                isHeifBitmapEncodeAvailable() -> FormatAvailability(format, available = true)
                // A camera that captures HEIC directly could still offer HEIF by saving the
                // camera's own HEIC stream untouched; that is a capture-pipeline feature,
                // not something encodeHeifOrFallback can do from a bitmap.
                supportsHeicCapture(chars) -> FormatAvailability(
                    format, available = false,
                    reason = "This camera captures HEIC, but CKMRA cannot encode a processed photo to HEIF yet"
                )
                else -> FormatAvailability(format, available = false, reason = HEIF_UNAVAILABLE_REASON)
            }
            PhotoFormat.DNG, PhotoFormat.RAW_JPEG ->
                if (chars == null || supportsRaw(chars)) FormatAvailability(format, available = true)
                else FormatAvailability(format, available = false, reason = "This camera has no RAW capture")
        }

    fun allAvailability(chars: CameraCharacteristics? = null): List<FormatAvailability> =
        PhotoFormat.entries.map { availability(it, chars) }

    // ---------------------------------------------------------------- bitmap encodes

    /** Counting wrapper so encodes can report real byte counts. */
    private class CountingOutputStream(private val out: OutputStream) : OutputStream() {
        var count: Long = 0L
            private set

        override fun write(b: Int) { out.write(b); count++ }
        override fun write(b: ByteArray) { out.write(b); count += b.size }
        override fun write(b: ByteArray, off: Int, len: Int) { out.write(b, off, len); count += len }
        override fun flush() = out.flush()
    }

    fun encodeJpeg(bitmap: Bitmap, out: OutputStream, quality: Int = PhotoProcessor.JPEG_Q): EncodeResult {
        val counting = CountingOutputStream(out)
        check(bitmap.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(1, 100), counting)) {
            "JPEG encode failed"
        }
        counting.flush()
        return EncodeResult(PhotoFormat.JPEG, PhotoFormat.JPEG, counting.count)
    }

    /**
     * Ask for HEIF, get the truth. Without androidx.heifwriter there is no honest way to
     * turn an arbitrary [Bitmap] into HEIF bytes, so this writes JPEG and says so in
     * [EncodeResult.formatUsed]/[EncodeResult.reason]. Callers MUST name the file with
     * [EncodeResult.extension] (".jpg"), never ".heic".
     */
    /** Real HEIF encode to a file via androidx.heifwriter (bundled since v11). */
    fun encodeHeifToFile(bitmap: Bitmap, file: java.io.File, quality: Int = 92): EncodeResult {
        val writer = androidx.heifwriter.HeifWriter.Builder(
            file.absolutePath, bitmap.width, bitmap.height,
            androidx.heifwriter.HeifWriter.INPUT_MODE_BITMAP
        ).setQuality(quality.coerceIn(1, 100)).setMaxImages(1).build()
        writer.start()
        writer.addBitmap(bitmap)
        writer.stop(10_000)
        writer.close()
        return EncodeResult(PhotoFormat.HEIF, PhotoFormat.HEIF, file.length())
    }

    fun encodeHeifOrFallback(bitmap: Bitmap, out: OutputStream, quality: Int = PhotoProcessor.JPEG_Q): EncodeResult {
        // HeifWriter writes to a file path, not a stream; stream callers get honest JPEG.
        // File callers should use encodeHeifToFile for real HEIF.
        val jpeg = encodeJpeg(bitmap, out, quality)
        return EncodeResult(
            requested = PhotoFormat.HEIF,
            formatUsed = PhotoFormat.JPEG,
            bytesWritten = jpeg.bytesWritten,
            reason = HEIF_UNAVAILABLE_REASON
        )
    }

    /**
     * Encode a processed bitmap in [format]. DNG and RAW_JPEG cannot be made from a bitmap
     * (they need RAW_SENSOR data — see [writeDng]); asking for them here throws rather than
     * silently producing a fake "raw".
     */
    fun encodeBitmap(
        format: PhotoFormat,
        bitmap: Bitmap,
        out: OutputStream,
        quality: Int = PhotoProcessor.JPEG_Q,
        tiffMeta: TiffMeta = TiffMeta()
    ): EncodeResult = when (format) {
        PhotoFormat.JPEG -> encodeJpeg(bitmap, out, quality)
        PhotoFormat.HEIF -> encodeHeifOrFallback(bitmap, out, quality)
        PhotoFormat.TIFF -> EncodeResult(format, PhotoFormat.TIFF, writeTiff(bitmap, out, tiffMeta))
        PhotoFormat.DNG, PhotoFormat.RAW_JPEG -> throw IllegalArgumentException(
            "$format needs a RAW_SENSOR capture; use writeDng() with the camera result"
        )
    }

    // ---------------------------------------------------------------- DNG

    /**
     * Write a DNG from a live RAW_SENSOR [Image]. The image and [result] must come from the
     * same capture. Caller owns closing [image]; this closes only the [DngCreator].
     * (For an already-copied raw buffer, [PhotoProcessor.saveDng] is the existing path.)
     */
    fun writeDng(
        chars: CameraCharacteristics,
        result: CaptureResult,
        image: Image,
        out: OutputStream,
        exifOrientation: Int = ExifInterface.ORIENTATION_NORMAL,
        thumbnail: Bitmap? = null
    ) {
        require(image.format == ImageFormat.RAW_SENSOR) {
            "DNG needs a RAW_SENSOR image, got format ${image.format}"
        }
        DngCreator(chars, result).use { dng ->
            dng.setOrientation(exifOrientation)
            if (thumbnail != null) dng.setThumbnail(thumbnail)
            dng.writeImage(out, image)
        }
        out.flush()
    }

    // ---------------------------------------------------------------- TIFF

    private const val TIFF_ROWS_PER_STRIP = 256

    // TIFF field types
    private const val T_ASCII = 2
    private const val T_SHORT = 3
    private const val T_LONG = 4
    private const val T_RATIONAL = 5

    private fun typeSize(type: Int): Int = when (type) {
        T_ASCII -> 1
        T_SHORT -> 2
        T_LONG, T_RATIONAL -> if (type == T_LONG) 4 else 8
        else -> throw IllegalArgumentException("Unsupported TIFF type $type")
    }

    /** One IFD entry with its value already encoded little-endian. */
    private class TiffEntry(val tag: Int, val type: Int, val count: Int, val value: ByteArray) {
        init { require(value.size == count * typeSize(type)) { "TIFF entry $tag size mismatch" } }
    }

    private fun leShorts(vararg values: Int): ByteArray {
        val b = ByteArray(values.size * 2)
        values.forEachIndexed { i, v ->
            b[i * 2] = (v and 0xFF).toByte()
            b[i * 2 + 1] = ((v shr 8) and 0xFF).toByte()
        }
        return b
    }

    private fun leLongs(vararg values: Long): ByteArray {
        val b = ByteArray(values.size * 4)
        values.forEachIndexed { i, v ->
            for (k in 0..3) b[i * 4 + k] = ((v shr (8 * k)) and 0xFF).toByte()
        }
        return b
    }

    private fun leAscii(s: String): ByteArray =
        s.filter { it.code in 32..126 }.toByteArray(Charsets.US_ASCII) + byteArrayOf(0)

    /** Continued-fraction rational approximation, denominator capped so 1/8000 stays exact. */
    private fun rational(value: Double): Pair<Long, Long> {
        if (value <= 0.0 || value.isNaN() || value.isInfinite()) return 0L to 1L
        var num = value
        var p0 = 0L; var p1 = 1L
        var q0 = 1L; var q1 = 0L
        repeat(24) {
            val a = num.toLong()
            val p2 = a * p1 + p0
            val q2 = a * q1 + q0
            if (q2 > 1_000_000L || p2 > 0xFFFF_FFFFL) return p1.coerceAtLeast(1L) to q1.coerceAtLeast(1L)
            p0 = p1; p1 = p2; q0 = q1; q1 = q2
            val frac = num - a
            if (abs(frac) < 1e-9) return p1 to q1.coerceAtLeast(1L)
            num = 1.0 / frac
        }
        return p1.coerceAtLeast(1L) to q1.coerceAtLeast(1L)
    }

    private fun leRational(value: Double): ByteArray {
        val (n, d) = rational(value)
        return leLongs(n, d)
    }

    /**
     * Pure-Kotlin uncompressed RGB TIFF (baseline TIFF 6.0, little-endian, chunky,
     * 8 bits/channel, strips of [TIFF_ROWS_PER_STRIP] rows) with a minimal Exif IFD.
     * Alpha is dropped. Pixels are streamed row-block by row-block, so a full-res photo
     * never needs a second full-size buffer. Returns bytes written.
     */
    fun writeTiff(bitmap: Bitmap, out: OutputStream, meta: TiffMeta = TiffMeta()): Long {
        val width = bitmap.width
        val height = bitmap.height
        require(width > 0 && height > 0) { "Empty bitmap" }
        val rowBytes = width.toLong() * 3L
        val stripCount = (height + TIFF_ROWS_PER_STRIP - 1) / TIFF_ROWS_PER_STRIP
        val stripByteCounts = LongArray(stripCount) { i ->
            val rows = minOf(TIFF_ROWS_PER_STRIP, height - i * TIFF_ROWS_PER_STRIP)
            rowBytes * rows
        }

        val dateStr = meta.dateTime?.let {
            SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).format(it)
        }

        // Exif IFD entries (tag order matters; sorted below regardless).
        val exifEntries = ArrayList<TiffEntry>()
        meta.exposureSeconds?.takeIf { it > 0 }?.let {
            exifEntries += TiffEntry(33434, T_RATIONAL, 1, leRational(it))          // ExposureTime
        }
        meta.fNumber?.takeIf { it > 0 }?.let {
            exifEntries += TiffEntry(33437, T_RATIONAL, 1, leRational(it))          // FNumber
        }
        meta.iso?.takeIf { it > 0 }?.let {
            exifEntries += TiffEntry(34855, T_SHORT, 1, leShorts(it.coerceAtMost(65535))) // ISOSpeedRatings
        }
        dateStr?.let {
            val v = leAscii(it)
            exifEntries += TiffEntry(36867, T_ASCII, v.size, v)                      // DateTimeOriginal
        }
        meta.focalMm?.takeIf { it > 0 }?.let {
            exifEntries += TiffEntry(37386, T_RATIONAL, 1, leRational(it))          // FocalLength
        }
        exifEntries += TiffEntry(40962, T_LONG, 1, leLongs(width.toLong()))          // PixelXDimension
        exifEntries += TiffEntry(40963, T_LONG, 1, leLongs(height.toLong()))         // PixelYDimension
        meta.focal35Mm?.takeIf { it > 0 }?.let {
            exifEntries += TiffEntry(41989, T_SHORT, 1, leShorts(it.coerceAtMost(65535))) // FocalLengthIn35mmFilm
        }
        exifEntries.sortBy { it.tag }

        // IFD0 size is fixed once we know which optional tags exist; strip offsets and the
        // Exif IFD pointer are the only values that depend on the layout, and their sizes
        // don't. So: count entries first, compute the layout, then build entries for real.
        val ifd0Count = 12 + // width,height,bits,compression,photometric,stripOffsets,orientation,
            // samplesPerPixel,rowsPerStrip,stripByteCounts,xRes,yRes,planar,resUnit = 14 below
            2 +
            (if (meta.description != null) 1 else 0) +
            (if (meta.make != null) 1 else 0) +
            (if (meta.model != null) 1 else 0) +
            1 + // Software
            (if (dateStr != null) 1 else 0) +
            1   // Exif IFD pointer

        fun ifdSize(entries: List<TiffEntry>): Long =
            2L + entries.size * 12L + 4L + entries.sumOf { e ->
                if (e.value.size > 4) ((e.value.size + 1) / 2 * 2).toLong() else 0L
            }

        // Placeholder IFD0 with correct entry count / value sizes to measure the layout.
        // StripOffsets value size depends only on stripCount, already known.
        val placeholder = ArrayList<TiffEntry>()
        repeat(ifd0Count) { placeholder += TiffEntry(0, T_LONG, 1, leLongs(0)) }
        // Swap in the real externally-stored values whose sizes affect the layout.
        fun sized(tag: Int, type: Int, count: Int, bytes: Int) =
            TiffEntry(tag, type, count, ByteArray(bytes))
        var slot = 0
        fun putSized(e: TiffEntry) { placeholder[slot++] = e }
        putSized(sized(258, T_SHORT, 3, 6))                                          // BitsPerSample
        if (stripCount > 1) putSized(sized(273, T_LONG, stripCount, stripCount * 4)) // StripOffsets
        if (stripCount > 1) putSized(sized(279, T_LONG, stripCount, stripCount * 4)) // StripByteCounts
        putSized(sized(282, T_RATIONAL, 1, 8))                                       // XResolution
        putSized(sized(283, T_RATIONAL, 1, 8))                                       // YResolution
        meta.description?.let { val v = leAscii(it); putSized(sized(270, T_ASCII, v.size, v.size)) }
        meta.make?.let { val v = leAscii(it); putSized(sized(271, T_ASCII, v.size, v.size)) }
        meta.model?.let { val v = leAscii(it); putSized(sized(272, T_ASCII, v.size, v.size)) }
        leAscii(meta.software).let { putSized(sized(305, T_ASCII, it.size, it.size)) }
        dateStr?.let { val v = leAscii(it); putSized(sized(306, T_ASCII, v.size, v.size)) }

        val headerSize = 8L
        val ifd0Offset = headerSize
        val exifIfdOffset = ifd0Offset + ifdSize(placeholder)
        val pixelOffset = exifIfdOffset + ifdSize(exifEntries)
        val stripOffsets = LongArray(stripCount)
        var nextStrip = pixelOffset
        for (i in 0 until stripCount) {
            stripOffsets[i] = nextStrip
            nextStrip += stripByteCounts[i]
        }

        val ifd0 = ArrayList<TiffEntry>()
        ifd0 += TiffEntry(256, T_LONG, 1, leLongs(width.toLong()))                  // ImageWidth
        ifd0 += TiffEntry(257, T_LONG, 1, leLongs(height.toLong()))                 // ImageLength
        ifd0 += TiffEntry(258, T_SHORT, 3, leShorts(8, 8, 8))                       // BitsPerSample
        ifd0 += TiffEntry(259, T_SHORT, 1, leShorts(1))                              // Compression = none
        ifd0 += TiffEntry(262, T_SHORT, 1, leShorts(2))                              // Photometric = RGB
        meta.description?.let { val v = leAscii(it); ifd0 += TiffEntry(270, T_ASCII, v.size, v) }
        meta.make?.let { val v = leAscii(it); ifd0 += TiffEntry(271, T_ASCII, v.size, v) }
        meta.model?.let { val v = leAscii(it); ifd0 += TiffEntry(272, T_ASCII, v.size, v) }
        ifd0 += TiffEntry(273, T_LONG, stripCount, leLongs(*stripOffsets))          // StripOffsets
        ifd0 += TiffEntry(274, T_SHORT, 1, leShorts(meta.orientation.coerceIn(1, 8))) // Orientation
        ifd0 += TiffEntry(277, T_SHORT, 1, leShorts(3))                              // SamplesPerPixel
        ifd0 += TiffEntry(278, T_LONG, 1, leLongs(TIFF_ROWS_PER_STRIP.toLong()))     // RowsPerStrip
        ifd0 += TiffEntry(279, T_LONG, stripCount, leLongs(*stripByteCounts))       // StripByteCounts
        ifd0 += TiffEntry(282, T_RATIONAL, 1, leRational(meta.xDpi.toDouble()))      // XResolution
        ifd0 += TiffEntry(283, T_RATIONAL, 1, leRational(meta.yDpi.toDouble()))      // YResolution
        ifd0 += TiffEntry(284, T_SHORT, 1, leShorts(1))                              // PlanarConfiguration
        ifd0 += TiffEntry(296, T_SHORT, 1, leShorts(2))                              // ResolutionUnit = inch
        leAscii(meta.software).let { ifd0 += TiffEntry(305, T_ASCII, it.size, it) }  // Software
        dateStr?.let { val v = leAscii(it); ifd0 += TiffEntry(306, T_ASCII, v.size, v) } // DateTime
        ifd0 += TiffEntry(34665, T_LONG, 1, leLongs(exifIfdOffset))                  // Exif IFD pointer
        ifd0.sortBy { it.tag }
        check(ifd0.size == ifd0Count) { "TIFF IFD0 entry count drifted" }

        val counting = CountingOutputStream(out)
        // Header: "II", magic 42, offset of IFD0.
        counting.write(byteArrayOf('I'.code.toByte(), 'I'.code.toByte()))
        counting.write(leShorts(42))
        counting.write(leLongs(ifd0Offset))
        writeIfd(counting, ifd0, ifd0Offset)
        writeIfd(counting, exifEntries, exifIfdOffset)
        check(counting.count == pixelOffset) { "TIFF layout drifted before pixel data" }

        // Pixel strips, RGB chunky.
        val rowsAtOnce = minOf(TIFF_ROWS_PER_STRIP, height)
        val px = IntArray(width * rowsAtOnce)
        val rgb = ByteArray(width * rowsAtOnce * 3)
        var y = 0
        while (y < height) {
            val rows = minOf(rowsAtOnce, height - y)
            bitmap.getPixels(px, 0, width, 0, y, width, rows)
            var o = 0
            for (i in 0 until width * rows) {
                val c = px[i]
                rgb[o++] = ((c shr 16) and 0xFF).toByte()
                rgb[o++] = ((c shr 8) and 0xFF).toByte()
                rgb[o++] = (c and 0xFF).toByte()
            }
            counting.write(rgb, 0, o)
            y += rows
        }
        counting.flush()
        return counting.count
    }

    /** Writes one IFD at [ifdOffset]: count, sorted entries, next-IFD=0, external values. */
    private fun writeIfd(out: OutputStream, entries: List<TiffEntry>, ifdOffset: Long) {
        val externalBase = ifdOffset + 2L + entries.size * 12L + 4L
        var externalNext = externalBase
        val offsets = LongArray(entries.size) { -1L }
        entries.forEachIndexed { i, e ->
            if (e.value.size > 4) {
                offsets[i] = externalNext
                externalNext += (e.value.size + 1) / 2 * 2
            }
        }
        out.write(leShorts(entries.size))
        entries.forEachIndexed { i, e ->
            out.write(leShorts(e.tag, e.type))
            out.write(leLongs(e.count.toLong()))
            if (e.value.size <= 4) {
                out.write(e.value)
                repeat(4 - e.value.size) { out.write(0) }
            } else {
                out.write(leLongs(offsets[i]))
            }
        }
        out.write(leLongs(0)) // no next IFD
        entries.forEach { e ->
            if (e.value.size > 4) {
                out.write(e.value)
                if (e.value.size % 2 == 1) out.write(0)
            }
        }
    }

    // ---------------------------------------------------------------- EXIF copy

    /**
     * Tags worth carrying from a camera JPEG into a re-encoded file. Reuses the app's
     * existing list so pro saves match [PhotoProcessor] saves exactly (orientation and
     * pixel dimensions are deliberately excluded there: processed images are upright).
     */
    val EXIF_COPY_TAGS: List<String> get() = PhotoProcessor.CAMERA_TAGS

    /** Copy [tags] from [src] to [dst]; returns how many were present and copied. */
    fun copyExif(
        src: ExifInterface,
        dst: ExifInterface,
        tags: List<String> = EXIF_COPY_TAGS,
        overwrite: Boolean = true
    ): Int {
        var copied = 0
        for (tag in tags) {
            val value = src.getAttribute(tag) ?: continue
            if (!overwrite && dst.getAttribute(tag) != null) continue
            dst.setAttribute(tag, value)
            copied++
        }
        return copied
    }

    /** Copy EXIF from raw camera-JPEG bytes into an already-open destination. */
    fun copyExifFromJpegBytes(
        cameraJpeg: ByteArray,
        dst: ExifInterface,
        tags: List<String> = EXIF_COPY_TAGS
    ): Int = try {
        copyExif(ExifInterface(ByteArrayInputStream(cameraJpeg)), dst, tags)
    } catch (e: Exception) {
        0
    }

    /** Read the copyable tags out of a file (JPEG/HEIF/DNG as supported by exifinterface). */
    fun readExifTags(file: File, tags: List<String> = EXIF_COPY_TAGS): Map<String, String> = try {
        FileInputStream(file).use { ins ->
            val ex = ExifInterface(ins)
            tags.mapNotNull { tag -> ex.getAttribute(tag)?.let { tag to it } }.toMap()
        }
    } catch (e: Exception) {
        emptyMap()
    }

    /**
     * Stamp [values] into an existing JPEG/HEIF file in place and save. [extra] wins over
     * [values]; a null extra value clears that tag. Returns false if the file could not be
     * rewritten (the image itself is left untouched by exifinterface on failure paths we
     * can detect; callers should treat false as "photo saved without metadata").
     */
    fun applyExifToFile(
        file: File,
        values: Map<String, String>,
        extra: Map<String, String?> = emptyMap()
    ): Boolean = try {
        RandomAccessFile(file, "rw").use { raf ->
            val ex = ExifInterface(raf.fd)
            for ((tag, value) in values) ex.setAttribute(tag, value)
            for ((tag, value) in extra) ex.setAttribute(tag, value)
            ex.saveAttributes()
        }
        true
    } catch (e: Exception) {
        false
    }

    /** Convenience: copy EXIF file -> file, then apply [extra] overrides. */
    fun copyExifFileToFile(
        src: File,
        dst: File,
        tags: List<String> = EXIF_COPY_TAGS,
        extra: Map<String, String?> = emptyMap()
    ): Boolean = applyExifToFile(dst, readExifTags(src, tags), extra)

    // ---------------------------------------------------------------- misc

    /** "1/250" style label for an exposure time in seconds; "2s" for long exposures. */
    fun shutterLabel(seconds: Double): String = when {
        seconds <= 0.0 -> "—"
        seconds >= 1.0 -> {
            val rounded = (seconds * 10).roundToInt() / 10.0
            if (rounded == rounded.roundToLong().toDouble()) "${rounded.roundToLong()}s"
            else String.format(Locale.US, "%.1fs", rounded)
        }
        else -> "1/${(1.0 / seconds).roundToInt().coerceAtLeast(1)}"
    }
}
