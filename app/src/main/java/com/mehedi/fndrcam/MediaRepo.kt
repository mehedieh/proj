package com.mehedi.fndrcam

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore

/** Finds the app's JPEG photos (current CKMRA folder plus the older FndrCam folder), newest first. */
object MediaRepo {

    fun photos(ctx: Context, limit: Int = 0): List<Uri> {
        val base = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val path = MediaStore.Images.Media.RELATIVE_PATH
        val sel = "($path LIKE ? OR $path LIKE ?) AND ${MediaStore.Images.Media.MIME_TYPE} = ?"
        val args = arrayOf("Pictures/CKMRA%", "Pictures/FndrCam%", "image/jpeg")
        val order = "${MediaStore.Images.Media.DATE_ADDED} DESC, ${MediaStore.Images.Media._ID} DESC"
        val out = ArrayList<Uri>()
        try {
            ctx.contentResolver.query(base, arrayOf(MediaStore.Images.Media._ID), sel, args, order)?.use { c ->
                val idCol = c.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                while (c.moveToNext()) {
                    out.add(ContentUris.withAppendedId(base, c.getLong(idCol)))
                    if (limit > 0 && out.size >= limit) break
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return out
    }
}
