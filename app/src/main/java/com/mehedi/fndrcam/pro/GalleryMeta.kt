package com.mehedi.fndrcam.pro

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.exifinterface.media.ExifInterface
import java.util.Locale
import kotlin.math.roundToInt

/**
 * One photo's gallery metadata: MediaStore columns merged with EXIF, ready to render
 * in a viewer info sheet. Anything the file/store does not know is null — the UI hides
 * null rows instead of showing placeholders.
 *
 * [isFavourite] is null below API 30 (MediaStore has no IS_FAVORITE column there) and
 * also null when the Uri is not a MediaStore item.
 */
data class GalleryMeta(
    val uri: Uri,
    val displayName: String?,
    val mimeType: String?,
    val format: PhotoFormat?,
    val width: Int?,
    val height: Int?,
    val sizeBytes: Long?,
    /** Capture time (EXIF DateTimeOriginal, else MediaStore DATE_TAKEN), epoch millis. */
    val dateTakenMs: Long?,
    val relativePath: String?,
    val isFavourite: Boolean?,
    /** True for DNG and other camera-raw files; drives the RAW badge. */
    val isRaw: Boolean,
    /** Short badge text ("RAW", "HEIF", "TIFF") or null for plain JPEG. */
    val badge: String?,
    val make: String?,
    val model: String?,
    /** Lens model if recorded, else the lens label CKMRA stamped in the description. */
    val lens: String?,
    /** Look/recipe name CKMRA stamped in the description ("<look> / <lens>"), if present. */
    val look: String?,
    val iso: Int?,
    val shutterSeconds: Double?,
    val aperture: Double?,
    val focalMm: Double?,
    val focal35Mm: Int?,
    /** "Auto", "Daylight", "Tungsten", … or null when not recorded. */
    val whiteBalance: String?,
    val exposureBiasEv: Double?,
    val flashFired: Boolean?,
    /** EXIF orientation value 1..8. */
    val orientation: Int?
) {
    /** "6000 × 4000" or null. */
    val resolutionLabel: String?
        get() = if (width != null && height != null) "$width × $height" else null

    val megapixels: Double?
        get() = if (width != null && height != null) width.toDouble() * height / 1_000_000.0 else null

    val shutterLabel: String? get() = shutterSeconds?.let { Formats.shutterLabel(it) }

    /** "ƒ/1.8" or null. */
    val apertureLabel: String?
        get() = aperture?.let { "ƒ/" + trimNumber(it) }

    /** "24mm" (35mm-equivalent preferred) or null. */
    val focalLabel: String?
        get() = when {
            focal35Mm != null && focal35Mm > 0 -> "${focal35Mm}mm"
            focalMm != null -> "${trimNumber(focalMm)}mm"
            else -> null
        }

    val isoLabel: String? get() = iso?.let { "ISO $it" }

    /** One-line shooting summary, e.g. "24mm · ƒ/1.8 · 1/250 · ISO 100". */
    val shootingLine: String
        get() = listOfNotNull(focalLabel, apertureLabel, shutterLabel, isoLabel)
            .joinToString(" · ")

    private fun trimNumber(v: Double): String {
        val r = (v * 10).roundToInt() / 10.0
        return if (r == r.toInt().toDouble()) r.toInt().toString()
        else String.format(Locale.US, "%.1f", r)
    }
}

object GalleryMetaReader {

    private val RAW_EXTENSIONS = setOf(
        "dng", "cr2", "cr3", "nef", "arw", "orf", "rw2", "raf", "pef", "srw", "3fr", "iiq"
    )

    /**
     * Read metadata for [uri]. Works for MediaStore Uris (full data incl. favourite state)
     * and degrades gracefully for other content/file Uris (EXIF + name/size only).
     * Does file I/O — call off the main thread.
     */
    fun read(ctx: Context, uri: Uri): GalleryMeta {
        val store = readMediaStore(ctx, uri)
        val exif = readExif(ctx, uri)

        val displayName = store.displayName ?: queryDisplayName(ctx, uri)
        val mime = store.mimeType ?: ctx.contentResolver.getType(uri)
        val format = PhotoFormat.fromFileNameOrMime(displayName, mime)
        val ext = displayName?.substringAfterLast('.', "")?.lowercase(Locale.US)
        val isRaw = format == PhotoFormat.DNG || ext in RAW_EXTENSIONS ||
            mime == "image/x-adobe-dng"

        // CKMRA stamps "<look> / <lensLabel>" into ImageDescription (PhotoProcessor.writeMeta).
        val description = exif?.getAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION)
        val descLook = description?.substringBefore(" / ")?.trim()?.takeIf { it.isNotEmpty() }
        val descLens = description?.substringAfter(" / ", "")?.trim()?.takeIf { it.isNotEmpty() }

        val width = store.width ?: exif?.getAttributeInt(ExifInterface.TAG_PIXEL_X_DIMENSION, 0)
            ?.takeIf { it > 0 }
        val height = store.height ?: exif?.getAttributeInt(ExifInterface.TAG_PIXEL_Y_DIMENSION, 0)
            ?.takeIf { it > 0 }

        return GalleryMeta(
            uri = uri,
            displayName = displayName,
            mimeType = mime,
            format = format,
            width = width,
            height = height,
            sizeBytes = store.sizeBytes,
            dateTakenMs = exifDateTakenMs(exif) ?: store.dateTakenMs,
            relativePath = store.relativePath,
            isFavourite = store.isFavourite,
            isRaw = isRaw,
            badge = when {
                isRaw -> "RAW"
                format == PhotoFormat.HEIF -> "HEIF"
                format == PhotoFormat.TIFF -> "TIFF"
                else -> null
            },
            make = exif?.getAttribute(ExifInterface.TAG_MAKE)?.trim()?.takeIf { it.isNotEmpty() },
            model = exif?.getAttribute(ExifInterface.TAG_MODEL)?.trim()?.takeIf { it.isNotEmpty() },
            lens = exif?.getAttribute(ExifInterface.TAG_LENS_MODEL)?.trim()
                ?.takeIf { it.isNotEmpty() } ?: descLens,
            look = descLook,
            iso = exif?.getAttributeInt(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, 0)
                ?.takeIf { it > 0 },
            shutterSeconds = exif?.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, 0.0)
                ?.takeIf { it > 0.0 },
            aperture = exif?.getAttributeDouble(ExifInterface.TAG_F_NUMBER, 0.0)
                ?.takeIf { it > 0.0 },
            focalMm = exif?.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH, 0.0)
                ?.takeIf { it > 0.0 },
            focal35Mm = exif?.getAttributeInt(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, 0)
                ?.takeIf { it > 0 },
            whiteBalance = whiteBalanceLabel(exif),
            exposureBiasEv = exif?.getAttributeDouble(ExifInterface.TAG_EXPOSURE_BIAS_VALUE, Double.NaN)
                ?.takeIf { !it.isNaN() },
            flashFired = exif?.getAttributeInt(ExifInterface.TAG_FLASH, -1)
                ?.takeIf { it >= 0 }?.let { (it and 0x01) != 0 },
            orientation = exif?.getAttributeInt(ExifInterface.TAG_ORIENTATION, 0)
                ?.takeIf { it in 1..8 }
        )
    }

    // ---------------------------------------------------------------- MediaStore

    private data class StoreRow(
        val displayName: String? = null,
        val mimeType: String? = null,
        val width: Int? = null,
        val height: Int? = null,
        val sizeBytes: Long? = null,
        val dateTakenMs: Long? = null,
        val relativePath: String? = null,
        val isFavourite: Boolean? = null
    )

    private fun readMediaStore(ctx: Context, uri: Uri): StoreRow {
        val columns = ArrayList<String>()
        columns += MediaStore.MediaColumns.DISPLAY_NAME
        columns += MediaStore.MediaColumns.MIME_TYPE
        columns += MediaStore.MediaColumns.WIDTH
        columns += MediaStore.MediaColumns.HEIGHT
        columns += MediaStore.MediaColumns.SIZE
        columns += MediaStore.Images.Media.DATE_TAKEN
        if (Build.VERSION.SDK_INT >= 29) columns += MediaStore.MediaColumns.RELATIVE_PATH
        // IS_FAVORITE only exists on API 30+; asking for it below that fails the query.
        if (Build.VERSION.SDK_INT >= 30) columns += MediaStore.MediaColumns.IS_FAVORITE

        return try {
            ctx.contentResolver.query(uri, columns.toTypedArray(), null, null, null)?.use { c ->
                if (!c.moveToFirst()) return@use StoreRow()
                fun str(col: String): String? {
                    val i = c.getColumnIndex(col)
                    return if (i >= 0 && !c.isNull(i)) c.getString(i) else null
                }
                fun int(col: String): Int? {
                    val i = c.getColumnIndex(col)
                    return if (i >= 0 && !c.isNull(i)) c.getInt(i).takeIf { it > 0 } else null
                }
                fun long(col: String): Long? {
                    val i = c.getColumnIndex(col)
                    return if (i >= 0 && !c.isNull(i)) c.getLong(i).takeIf { it > 0 } else null
                }
                StoreRow(
                    displayName = str(MediaStore.MediaColumns.DISPLAY_NAME),
                    mimeType = str(MediaStore.MediaColumns.MIME_TYPE),
                    width = int(MediaStore.MediaColumns.WIDTH),
                    height = int(MediaStore.MediaColumns.HEIGHT),
                    sizeBytes = long(MediaStore.MediaColumns.SIZE),
                    dateTakenMs = long(MediaStore.Images.Media.DATE_TAKEN),
                    relativePath = if (Build.VERSION.SDK_INT >= 29)
                        str(MediaStore.MediaColumns.RELATIVE_PATH) else null,
                    isFavourite = if (Build.VERSION.SDK_INT >= 30) {
                        val i = c.getColumnIndex(MediaStore.MediaColumns.IS_FAVORITE)
                        if (i >= 0 && !c.isNull(i)) c.getInt(i) != 0 else null
                    } else null
                )
            } ?: StoreRow()
        } catch (e: Exception) {
            StoreRow()
        }
    }

    private fun queryDisplayName(ctx: Context, uri: Uri): String? = try {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null }
    } catch (e: Exception) {
        null
    }

    // ---------------------------------------------------------------- EXIF

    private fun readExif(ctx: Context, uri: Uri): ExifInterface? = try {
        ctx.contentResolver.openInputStream(uri)?.use { ExifInterface(it) }
    } catch (e: Exception) {
        null
    }

    private fun exifDateTakenMs(exif: ExifInterface?): Long? {
        if (exif == null) return null
        // getDateTimeOriginal() honours the offset-time tag when present (androidx 1.3+).
        return try {
            exif.dateTimeOriginal?.takeIf { it > 0L }
        } catch (e: Exception) {
            null
        }
    }

    private fun whiteBalanceLabel(exif: ExifInterface?): String? {
        if (exif == null) return null
        // LightSource is the more specific signal when the camera recorded it.
        when (exif.getAttributeInt(ExifInterface.TAG_LIGHT_SOURCE, -1)) {
            1 -> return "Daylight"
            2 -> return "Fluorescent"
            3 -> return "Tungsten"
            4 -> return "Flash"
            9 -> return "Fine weather"
            10 -> return "Cloudy"
            11 -> return "Shade"
            12 -> return "Daylight fluorescent"
            13 -> return "Day white fluorescent"
            14 -> return "Cool white fluorescent"
            15 -> return "White fluorescent"
            17 -> return "Standard light A"
            18 -> return "Standard light B"
            19 -> return "Standard light C"
            20 -> return "D55"
            21 -> return "D65"
            22 -> return "D75"
            23 -> return "D50"
            24 -> return "ISO studio tungsten"
        }
        return when (exif.getAttributeInt(ExifInterface.TAG_WHITE_BALANCE, -1)) {
            0 -> "Auto"
            1 -> "Manual"
            else -> null
        }
    }

    // ---------------------------------------------------------------- favourite

    /**
     * PendingIntent that asks the user to set/unset favourite on [uris] (API 30+).
     * MediaStore only lets the owning app change IS_FAVORITE directly; for anything else
     * this system consent flow is the supported route. Launch it with
     * `startIntentSenderForResult(pendingIntent.intentSender, …)`.
     * Returns null below API 30, where favourites do not exist in MediaStore.
     */
    fun favouriteRequest(ctx: Context, uris: List<Uri>, favourite: Boolean): PendingIntent? {
        if (Build.VERSION.SDK_INT < 30 || uris.isEmpty()) return null
        return try {
            MediaStore.createFavoriteRequest(ctx.contentResolver, uris, favourite)
        } catch (e: Exception) {
            null
        }
    }

    // ---------------------------------------------------------------- sharing

    /**
     * ACTION_SEND intent for the untouched original file (no re-encode, no resize).
     * [mimeType] should be the real type from [GalleryMeta.mimeType]; pass null to let
     * the resolver decide, falling back to a wildcard.
     */
    fun shareOriginalIntent(ctx: Context, uri: Uri, mimeType: String? = null): Intent {
        val type = mimeType ?: ctx.contentResolver.getType(uri) ?: "*/*"
        return Intent(Intent.ACTION_SEND).apply {
            this.type = type
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            clipData = android.content.ClipData.newRawUri(null, uri)
        }
    }

    /** Chooser wrapping [shareOriginalIntent], titled for the original file. */
    fun shareOriginalChooser(ctx: Context, meta: GalleryMeta): Intent =
        Intent.createChooser(
            shareOriginalIntent(ctx, meta.uri, meta.mimeType),
            "Share original"
        ).apply { addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }

    /** ACTION_SEND_MULTIPLE for a selection of originals (e.g. a RAW+JPEG pair). */
    fun shareOriginalsIntent(ctx: Context, uris: List<Uri>, mimeType: String? = null): Intent {
        val type = mimeType ?: "*/*"
        return Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            this.type = type
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (uris.isNotEmpty()) {
                clipData = android.content.ClipData.newRawUri(null, uris[0]).also { clip ->
                    for (i in 1 until uris.size) clip.addItem(android.content.ClipData.Item(uris[i]))
                }
            }
        }
    }
}
