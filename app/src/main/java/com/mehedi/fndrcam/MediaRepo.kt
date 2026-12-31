package com.mehedi.fndrcam

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore

/**
 * Finds the app's photos (current CKMRA folder plus the older FndrCam folder), newest first.
 * JPEGs always; with [withDng] also DNG raw files (RAW captures and DNG exports).
 */
object MediaRepo {

    const val DNG_MIME = "image/x-adobe-dng"

    fun photos(ctx: Context, limit: Int = 0, withDng: Boolean = false): List<Uri> = items(ctx, limit, withDng).map { it.first }

    data class VideoItem(val uri: Uri, val durationMs: Long, val width: Int, val height: Int)

    /** App videos (Movies/CKMRA, plus older Movies/FndrCam), newest first. */
    fun videos(ctx: Context, limit: Int = 0): List<VideoItem> {
        val base = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val path = MediaStore.Video.Media.RELATIVE_PATH
        val sel = "($path LIKE ? OR $path LIKE ?)"
        val args = arrayOf("Movies/CKMRA%", "Movies/FndrCam%")
        val order = "${MediaStore.Video.Media.DATE_ADDED} DESC, ${MediaStore.Video.Media._ID} DESC"
        val cols = arrayOf(MediaStore.Video.Media._ID, MediaStore.Video.Media.DURATION,
            MediaStore.Video.Media.WIDTH, MediaStore.Video.Media.HEIGHT)
        val out = ArrayList<VideoItem>()
        try {
            ctx.contentResolver.query(base, cols, sel, args, order)?.use { c ->
                while (c.moveToNext()) {
                    out.add(VideoItem(ContentUris.withAppendedId(base, c.getLong(0)),
                        c.getLong(1), c.getInt(2), c.getInt(3)))
                    if (limit > 0 && out.size >= limit) break
                }
            }
        } catch (e: Exception) { e.printStackTrace() }
        return out
    }

    /** (uri, isDng) pairs. */
    fun items(ctx: Context, limit: Int = 0, withDng: Boolean = true): List<Pair<Uri, Boolean>> {
        val base = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val path = MediaStore.Images.Media.RELATIVE_PATH
        val mimeCol = MediaStore.Images.Media.MIME_TYPE
        // untouched originals of graded shots (KEEP ORIGINAL) live in a subfolder and stay out of the roll
        val sel = "($path LIKE ? OR $path LIKE ?) AND $path NOT LIKE ? AND ($mimeCol = ?" + (if (withDng) " OR $mimeCol = ?)" else ")")
        val args = if (withDng) arrayOf("Pictures/CKMRA%", "Pictures/FndrCam%", "${PhotoProcessor.ORIGINALS}%", "image/jpeg", DNG_MIME)
                   else arrayOf("Pictures/CKMRA%", "Pictures/FndrCam%", "${PhotoProcessor.ORIGINALS}%", "image/jpeg")
        val order = "${MediaStore.Images.Media.DATE_ADDED} DESC, ${MediaStore.Images.Media._ID} DESC"
        val out = ArrayList<Pair<Uri, Boolean>>()
        try {
            ctx.contentResolver.query(base, arrayOf(MediaStore.Images.Media._ID, mimeCol), sel, args, order)?.use { c ->
                val idCol = c.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                val mCol = c.getColumnIndexOrThrow(mimeCol)
                while (c.moveToNext()) {
                    out.add(ContentUris.withAppendedId(base, c.getLong(idCol)) to (c.getString(mCol) == DNG_MIME))
                    if (limit > 0 && out.size >= limit) break
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return out
    }
}
