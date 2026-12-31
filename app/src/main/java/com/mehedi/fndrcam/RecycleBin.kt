package com.mehedi.fndrcam

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import android.util.Size
import com.mehedi.fndrcam.editor.Json
import java.io.File

/**
 * App recycle bin. "Delete" copies the photo into private storage (filesDir/bin) before it is
 * removed from the gallery; it can be restored for [HOLD_MS] (6 hours) and is then deleted for
 * good. An inexact alarm empties expired items even when the app isn't open; every app start
 * also purges, so nothing outlives its time by more than the alarm's delay.
 */
object RecycleBin {

    const val HOLD_MS = 6L * 60 * 60 * 1000

    data class Entry(
        val id: String,
        val name: String,
        val relPath: String,
        val mime: String,
        val dateTaken: Long,
        val deletedAt: Long
    ) {
        fun remaining(now: Long = System.currentTimeMillis()) = (deletedAt + HOLD_MS - now).coerceAtLeast(0L)
    }

    private fun dir(ctx: Context) = File(ctx.filesDir, "bin").also { it.mkdirs() }
    private fun data(ctx: Context, id: String) = File(dir(ctx), "$id.bin")
    private fun meta(ctx: Context, id: String) = File(dir(ctx), "$id.json")
    fun thumb(ctx: Context, id: String) = File(dir(ctx), "$id.jpg")

    /** Copies the photo into the bin. Returns the entry id, or null if it couldn't be copied. */
    fun stash(ctx: Context, uri: Uri): String? {
        val cr = ctx.contentResolver
        var name = "photo.jpg"; var rel = PhotoProcessor.FOLDER + "/"; var mime = "image/jpeg"; var taken = 0L
        try {
            cr.query(uri, arrayOf(MediaStore.Images.Media.DISPLAY_NAME, MediaStore.Images.Media.RELATIVE_PATH,
                MediaStore.Images.Media.MIME_TYPE, MediaStore.Images.Media.DATE_TAKEN), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    c.getString(0)?.let { name = it }
                    c.getString(1)?.let { rel = it }
                    c.getString(2)?.let { mime = it }
                    taken = c.getLong(3)
                }
            }
        } catch (e: Exception) {}
        val id = System.currentTimeMillis().toString() + "_" + (1000..9999).random()
        val out = data(ctx, id)
        return try {
            val input = cr.openInputStream(uri) ?: return null
            input.use { ins -> out.outputStream().use { ins.copyTo(it, 1 shl 16) } }
            if (out.length() == 0L) { out.delete(); return null }
            try {
                val t = cr.loadThumbnail(uri, Size(360, 360), null)
                thumb(ctx, id).outputStream().use { t.compress(Bitmap.CompressFormat.JPEG, 85, it) }
            } catch (e: Exception) {}
            val m = linkedMapOf<String, Any?>("name" to name, "rel" to rel, "mime" to mime,
                "taken" to taken, "deleted" to System.currentTimeMillis())  // Longs: written exactly
            meta(ctx, id).writeText(Json.write(m))
            schedule(ctx)
            id
        } catch (e: Exception) {
            discard(ctx, id)
            null
        }
    }

    /** The gallery delete didn't happen (cancelled / refused): forget the copy. */
    fun discard(ctx: Context, id: String) {
        data(ctx, id).delete(); meta(ctx, id).delete(); thumb(ctx, id).delete()
    }

    fun list(ctx: Context): List<Entry> {
        purgeExpired(ctx)
        val files = dir(ctx).listFiles { f -> f.name.endsWith(".json") } ?: return emptyList()
        return files.mapNotNull { read(ctx, it.name.removeSuffix(".json")) }.sortedByDescending { it.deletedAt }
    }

    fun count(ctx: Context) = list(ctx).size

    private fun read(ctx: Context, id: String): Entry? = try {
        val m = Json.parse(meta(ctx, id).readText()) as Map<*, *>
        Entry(id, m["name"] as? String ?: "photo.jpg", m["rel"] as? String ?: (PhotoProcessor.FOLDER + "/"),
            m["mime"] as? String ?: "image/jpeg", (m["taken"] as? Number)?.toLong() ?: 0L,
            (m["deleted"] as? Number)?.toLong() ?: 0L)
    } catch (e: Exception) { null }

    /** Puts the photo back in the gallery (same folder and name when possible). */
    fun restore(ctx: Context, id: String): Uri? {
        val e = read(ctx, id) ?: return null
        val src = data(ctx, id)
        if (!src.exists()) { discard(ctx, id); return null }
        val cr = ctx.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, e.name)
            put(MediaStore.Images.Media.MIME_TYPE, e.mime)
            put(MediaStore.Images.Media.RELATIVE_PATH, e.relPath)
            if (e.dateTaken > 0) put(MediaStore.Images.Media.DATE_TAKEN, e.dateTaken)
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val collection = if (e.mime.startsWith("video/")) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val uri = try { cr.insert(collection, values) } catch (x: Exception) { null } ?: return null
        return try {
            cr.openOutputStream(uri)?.use { out -> src.inputStream().use { it.copyTo(out, 1 shl 16) } }
                ?: throw IllegalStateException("no output")
            cr.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
            discard(ctx, id)
            schedule(ctx)
            uri
        } catch (x: Exception) {
            try { cr.delete(uri, null, null) } catch (_: Exception) {}
            null
        }
    }

    fun deleteForever(ctx: Context, id: String) { discard(ctx, id); schedule(ctx) }

    fun empty(ctx: Context) {
        dir(ctx).listFiles()?.forEach { it.delete() }
        schedule(ctx)
    }

    /** Removes everything older than 6 hours. Returns how many were removed. */
    fun purgeExpired(ctx: Context): Int {
        val files = dir(ctx).listFiles { f -> f.name.endsWith(".json") } ?: return 0
        val now = System.currentTimeMillis()
        var n = 0
        for (f in files) {
            val id = f.name.removeSuffix(".json")
            val e = read(ctx, id)
            if (e == null || e.remaining(now) == 0L) { discard(ctx, id); n++ }
        }
        // stray data without metadata (e.g. the app was killed mid-copy)
        dir(ctx).listFiles { f -> f.name.endsWith(".bin") }?.forEach { b ->
            if (!meta(ctx, b.name.removeSuffix(".bin")).exists() && now - b.lastModified() > 60_000) b.delete()
        }
        return n
    }

    /** Sets an alarm for the next expiry (or cancels it when the bin is empty). */
    fun schedule(ctx: Context) {
        try {
            val am = ctx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val pi = PendingIntent.getBroadcast(ctx, 7, Intent(ctx, BinPurgeReceiver::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val files = dir(ctx).listFiles { f -> f.name.endsWith(".json") } ?: emptyArray()
            val next = files.mapNotNull { read(ctx, it.name.removeSuffix(".json")) }.minOfOrNull { it.deletedAt + HOLD_MS }
            if (next == null) { am.cancel(pi); return }
            // inexact: no exact-alarm permission needed; Android may delay it by some minutes
            am.setAndAllowWhileIdle(AlarmManager.RTC, next + 5_000, pi)
        } catch (e: Exception) {}
    }

    fun label(ms: Long): String {
        val m = (ms + 59_999) / 60_000
        return when {
            m >= 60 -> "${m / 60}h ${m % 60}m"
            m > 0 -> "${m}m"
            else -> "<1m"
        }
    }
}

/** Empties expired bin items in the background and re-arms for the next one. */
class BinPurgeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        RecycleBin.purgeExpired(context)
        RecycleBin.schedule(context)
    }
}
