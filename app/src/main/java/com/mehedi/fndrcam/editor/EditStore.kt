package com.mehedi.fndrcam.editor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.File
import java.security.MessageDigest

/**
 * Non-destructive storage. Each photo's edit is a small JSON file keyed by a hash of its
 * MediaStore URI; originals are never written. Also stores presets, favourite looks and a disk
 * cache of screen-sized previews for instant re-opening.
 */
class EditStore(private val ctx: Context) {

    private fun key(uri: Uri): String {
        val md = MessageDigest.getInstance("SHA-1").digest(uri.toString().toByteArray())
        return md.joinToString("") { "%02x".format(it) }
    }

    private val editDir get() = File(ctx.filesDir, "edits").also { it.mkdirs() }
    private val previewDir get() = File(ctx.cacheDir, "previews").also { it.mkdirs() }
    private val prefs get() = ctx.getSharedPreferences("ckmra_editor", Context.MODE_PRIVATE)

    fun load(uri: Uri): EditState = try {
        val f = File(editDir, key(uri) + ".json")
        if (f.exists()) EditState.fromJson(f.readText()) else EditState()
    } catch (e: Exception) { EditState() }

    fun save(uri: Uri, s: EditState) {
        val f = File(editDir, key(uri) + ".json")
        if (s.isIdentity) { f.delete(); return }
        val tmp = File(editDir, f.name + ".tmp")
        tmp.writeText(s.toJson())
        tmp.renameTo(f)
    }

    fun hasEdit(uri: Uri) = File(editDir, key(uri) + ".json").exists()

    // ---- preview cache ----
    fun cachedPreview(uri: Uri): Bitmap? = try {
        val f = File(previewDir, key(uri) + ".jpg")
        if (f.exists()) BitmapFactory.decodeFile(f.absolutePath) else null
    } catch (e: Exception) { null }

    fun cachePreview(uri: Uri, bmp: Bitmap) {
        try {
            val f = File(previewDir, key(uri) + ".jpg")
            f.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            // keep the cache small: newest 60 previews
            previewDir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(60)?.forEach { it.delete() }
        } catch (e: Exception) {}
    }

    // ---- presets ----
    fun presets(): List<Preset> {
        val custom = Preset.listFromJson(prefs.getString("presets", "[]") ?: "[]")
        val emberFav = prefs.getBoolean("emberPresetFav", true)
        val order = (prefs.getString("presetOrder", "") ?: "").split(',').filter { it.isNotEmpty() }
        val all = listOf(Preset.ember().copy(favorite = emberFav)) + custom
        return all.sortedBy { p -> order.indexOf(p.id).let { if (it < 0) Int.MAX_VALUE else it } }
    }

    fun savePresets(list: List<Preset>) {
        prefs.edit()
            .putString("presets", Preset.listToJson(list))
            .putBoolean("emberPresetFav", list.firstOrNull { it.id == Preset.EMBER_ID }?.favorite ?: true)
            .putString("presetOrder", list.joinToString(",") { it.id })
            .apply()
    }

    // ---- favourite looks (Ember Procession is a favourite until the user un-stars it) ----
    fun favoriteLooks(): Set<String> =
        prefs.getStringSet("favLooks", setOf(LookIds.EMBER))?.toSet() ?: setOf(LookIds.EMBER)

    fun setFavoriteLook(id: String, fav: Boolean) {
        val s = favoriteLooks().toMutableSet()
        if (fav) s.add(id) else s.remove(id)
        prefs.edit().putStringSet("favLooks", s).apply()
    }

    // ---- clipboard for copy / paste edits ----
    fun copyEdits(s: EditState, groups: Set<Group>) {
        prefs.edit().putString("clip", s.onlyGroups(groups).toJson())
            .putString("clipGroups", groups.joinToString(",") { it.name }).apply()
    }

    fun clipboard(): Pair<EditState, Set<Group>>? {
        val j = prefs.getString("clip", null) ?: return null
        val g = (prefs.getString("clipGroups", "") ?: "").split(',')
            .mapNotNull { n -> Group.values().firstOrNull { it.name == n } }.toSet()
        return EditState.fromJson(j) to g
    }

    // ---- export settings ----
    fun exportPrefs() = prefs
}
