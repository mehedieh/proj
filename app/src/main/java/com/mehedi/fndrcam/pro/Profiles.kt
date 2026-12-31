package com.mehedi.fndrcam.pro

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * CKMRA camera profiles and mode slots.
 *
 * A [CameraProfile] is a complete, named capture setup (lens, format, look,
 * white balance, exposure, focus, video and plate). [ProfileStore] persists
 * profiles in SharedPreferences as JSON; [ModeStore] maps the four mode slots
 * ([CameraMode.NT], [CameraMode.NO], [CameraMode.FM], [CameraMode.MO]) to
 * user-configurable names and a profile each.
 *
 * [ProfileJson] is pure (de)serialisation with no Android state, so profile
 * round-trips can be unit-tested directly.
 *
 * Integration: on mode/profile selection, load the profile and apply its
 * fields to the camera pipeline; fields that are null mean "leave on auto /
 * device default" (e.g. [CameraProfile.iso] null = auto ISO). Always gate
 * manual/RAW/HEIF/video options through [Capability] before offering them.
 */

/** The four mode slots on the mode dial. Names are user-configurable via [ModeStore]. */
enum class CameraMode(val code: String, val defaultName: String) {
    NT("NT", "NT"),
    NO("NO", "NO"),
    FM("FM", "FM"),
    MO("MO", "MO");

    fun next(): CameraMode = entries[(ordinal + 1) % entries.size]

    companion object {
        fun fromCode(code: String?): CameraMode =
            entries.firstOrNull {
                it.code.equals(code, ignoreCase = true) || it.name.equals(code, ignoreCase = true)
            } ?: NT
    }
}

/** Still capture format. RAW variants save a DNG alongside the rendered image. */
enum class CaptureFormat(val label: String, val includesRaw: Boolean, val includesHeif: Boolean) {
    JPEG("JPEG", includesRaw = false, includesHeif = false),
    HEIF("HEIF", includesRaw = false, includesHeif = true),
    RAW("RAW", includesRaw = true, includesHeif = false),
    RAW_JPEG("RAW+JPEG", includesRaw = true, includesHeif = false),
    RAW_HEIF("RAW+HEIF", includesRaw = true, includesHeif = true);

    companion object {
        fun fromName(name: String?): CaptureFormat =
            entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: JPEG
    }
}

/** White-balance strategy. [KELVIN] uses [CameraProfile.kelvin]/[CameraProfile.tint]. */
enum class WbMode(val label: String) {
    AUTO("Auto"),
    KELVIN("Kelvin"),
    DAYLIGHT("Daylight"),
    CLOUDY("Cloudy"),
    SHADE("Shade"),
    TUNGSTEN("Tungsten"),
    FLUORESCENT("Fluorescent");

    companion object {
        fun fromName(name: String?): WbMode =
            entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: AUTO
    }
}

enum class FocusMode(val label: String) {
    AUTO("Auto"),
    CONTINUOUS("Continuous"),
    MANUAL("Manual"),
    INFINITY("Infinity"),
    MACRO("Macro");

    companion object {
        fun fromName(name: String?): FocusMode =
            entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: AUTO
    }
}

// VideoCodec (H264/HEVC/AV1) is defined by the video module in this package
// (VideoEngine.kt) and shared here; availability must be checked via
// [Capability] per device before offering a codec in a profile.

/**
 * One complete capture setup. Null exposure/focus fields mean auto/device
 * default; [CameraProfile.sanitized] clamps every numeric field into a sane
 * range and is applied on every store write and JSON read.
 */
data class CameraProfile(
    val id: String = "",
    val name: String = "Untitled",
    val mode: CameraMode = CameraMode.NT,
    /** Human lens label as shown in the UI, e.g. "24mm" or "Main". */
    val lensLabel: String = "Main",
    /** Target focal length in mm (35mm-equivalent label value), null = current lens. */
    val focalMm: Float? = null,
    val format: CaptureFormat = CaptureFormat.JPEG,
    /** e.g. "Full", "12MP", "50MP". Free-form so it can mirror device size labels. */
    val resolutionLabel: String = "Full",
    /** e.g. "4:3", "3:2", "16:9", "1:1", "Full". */
    val aspect: String = "4:3",
    /** LutLibrary look id, e.g. "natural"; null = no look. */
    val lookId: String? = "natural",
    /** 0f..1f. */
    val lookIntensity: Float = 1f,
    val wbMode: WbMode = WbMode.AUTO,
    /** Used when [wbMode] is [WbMode.KELVIN]; null = auto. */
    val kelvin: Int? = null,
    /** Green/magenta tint, -100..100. */
    val tint: Int = 0,
    /** Null = auto ISO. */
    val iso: Int? = null,
    /** Shutter exposure in nanoseconds; null = auto. 1/125s = 8_000_000. */
    val shutterNs: Long? = null,
    /** Exposure compensation in EV stops. */
    val ev: Float = 0f,
    val focusMode: FocusMode = FocusMode.AUTO,
    /** Manual focus distance in diopters (0 = infinity); null = auto. */
    val focusDiopters: Float? = null,
    /** f-number on variable-aperture devices; null = device default. */
    val aperture: Float? = null,
    val videoFps: Int = 30,
    /** e.g. "1080p", "4K", "720p". */
    val videoResolutionLabel: String = "1080p",
    val videoCodec: VideoCodec = VideoCodec.H264,
    val videoBitrateBps: Long = 20_000_000L,
    /** e.g. "SDR", "HDR10", "HLG", "Log". Free-form, gated by [Capability]. */
    val videoProfile: String = "SDR",
    val plateId: PlateId = PlateId.PROFESSIONAL,
    /** True for the seeded factory presets; they can still be edited/duplicated. */
    val isPreset: Boolean = false,
    val createdAtMs: Long = 0L,
    val updatedAtMs: Long = 0L
) {
    /** Shutter speed as a display label ("1/125", "2s", "Auto"). */
    fun shutterLabel(): String {
        val ns = shutterNs ?: return "Auto"
        if (ns <= 0L) return "Auto"
        val seconds = ns / 1_000_000_000.0
        return if (seconds >= 1.0) {
            if (seconds % 1.0 == 0.0) "${seconds.toInt()}s" else "%.1fs".format(seconds)
        } else {
            "1/${(1.0 / seconds).toInt().coerceAtLeast(1)}"
        }
    }

    /** Copy with every field clamped/defaulted into a safe range. */
    fun sanitized(): CameraProfile = copy(
        name = name.trim().ifBlank { "Untitled" },
        lensLabel = lensLabel.trim().ifBlank { "Main" },
        focalMm = focalMm?.takeIf { it > 0f }?.coerceIn(8f, 600f),
        resolutionLabel = resolutionLabel.trim().ifBlank { "Full" },
        aspect = aspect.trim().ifBlank { "4:3" },
        lookId = lookId?.trim()?.ifBlank { null },
        lookIntensity = lookIntensity.coerceIn(0f, 1f),
        kelvin = kelvin?.coerceIn(1500, 15000),
        tint = tint.coerceIn(-100, 100),
        iso = iso?.takeIf { it > 0 }?.coerceIn(25, 102400),
        shutterNs = shutterNs?.takeIf { it > 0L }?.coerceIn(50_000L, 60_000_000_000L),
        ev = ev.coerceIn(-5f, 5f),
        focusDiopters = focusDiopters?.coerceIn(0f, 20f),
        aperture = aperture?.takeIf { it > 0f }?.coerceIn(0.95f, 22f),
        videoFps = videoFps.coerceIn(1, 480),
        videoResolutionLabel = videoResolutionLabel.trim().ifBlank { "1080p" },
        videoBitrateBps = videoBitrateBps.coerceIn(100_000L, 400_000_000L),
        videoProfile = videoProfile.trim().ifBlank { "SDR" }
    )

    fun toJson(): JSONObject = ProfileJson.toJson(this)

    companion object {
        fun fromJson(json: JSONObject): CameraProfile = ProfileJson.fromJson(json)
    }
}

/** Factory presets seeded on first launch. Ids are stable across versions. */
object ProfilePresets {

    fun all(): List<CameraProfile> = listOf(
        CameraProfile(
            id = "preset_natural", name = "Natural", mode = CameraMode.NT,
            lensLabel = "Main", focalMm = 24f, format = CaptureFormat.JPEG,
            aspect = "4:3", lookId = "natural", lookIntensity = 1f,
            plateId = PlateId.PROFESSIONAL, isPreset = true
        ),
        CameraProfile(
            id = "preset_cinematic", name = "Cinematic", mode = CameraMode.MO,
            lensLabel = "Main", focalMm = 24f, format = CaptureFormat.JPEG,
            aspect = "16:9", lookId = "natural", lookIntensity = 1f,
            wbMode = WbMode.AUTO, kelvin = null, shutterNs = 20_000_000L, // 1/50
            videoFps = 24, videoResolutionLabel = "4K", videoCodec = VideoCodec.HEVC,
            videoBitrateBps = 60_000_000L, videoProfile = "Log",
            plateId = PlateId.PROFESSIONAL, isPreset = true
        ),
        CameraProfile(
            id = "preset_street", name = "Street", mode = CameraMode.NT,
            lensLabel = "Main", focalMm = 28f, format = CaptureFormat.JPEG,
            aspect = "3:2", lookId = "gr", lookIntensity = 1f,
            iso = 400, shutterNs = 4_000_000L, // 1/250
            focusMode = FocusMode.CONTINUOUS,
            plateId = PlateId.MINIMAL, isPreset = true
        ),
        CameraProfile(
            id = "preset_portrait", name = "Portrait", mode = CameraMode.NO,
            lensLabel = "Tele", focalMm = 50f, format = CaptureFormat.JPEG,
            aspect = "4:3", lookId = "portrait160", lookIntensity = 0.85f,
            wbMode = WbMode.KELVIN, kelvin = 5200, ev = 0.3f,
            plateId = PlateId.PROFESSIONAL, isPreset = true
        ),
        CameraProfile(
            id = "preset_night", name = "Night", mode = CameraMode.NO,
            lensLabel = "Main", focalMm = 24f, format = CaptureFormat.JPEG,
            aspect = "4:3", lookId = "night_tungsten", lookIntensity = 0.9f,
            wbMode = WbMode.KELVIN, kelvin = 3200, iso = 1600,
            shutterNs = 33_333_333L, // 1/30
            plateId = PlateId.ADVANCED, isPreset = true
        ),
        CameraProfile(
            id = "preset_raw", name = "RAW", mode = CameraMode.FM,
            lensLabel = "Main", focalMm = 24f, format = CaptureFormat.RAW_JPEG,
            aspect = "4:3", lookId = "none", lookIntensity = 0f,
            plateId = PlateId.ADVANCED, isPreset = true
        ),
        CameraProfile(
            id = "preset_film", name = "Film", mode = CameraMode.FM,
            lensLabel = "Main", focalMm = 35f, format = CaptureFormat.JPEG,
            aspect = "3:2", lookId = "fuji_classic_neg", lookIntensity = 1f,
            wbMode = WbMode.KELVIN, kelvin = 5500, iso = 400,
            plateId = PlateId.PROFESSIONAL, isPreset = true
        )
    ).map { it.sanitized() }
}

/**
 * Pure JSON (de)serialisation for [CameraProfile]. Unknown/missing fields fall
 * back to defaults, so older stored JSON keeps loading after app updates.
 */
object ProfileJson {

    fun toJson(profile: CameraProfile): JSONObject {
        val p = profile.sanitized()
        val json = JSONObject()
        json.put("id", p.id)
        json.put("name", p.name)
        json.put("mode", p.mode.code)
        json.put("lensLabel", p.lensLabel)
        putNullable(json, "focalMm", p.focalMm?.toDouble())
        json.put("format", p.format.name)
        json.put("resolutionLabel", p.resolutionLabel)
        json.put("aspect", p.aspect)
        putNullable(json, "lookId", p.lookId)
        json.put("lookIntensity", p.lookIntensity.toDouble())
        json.put("wbMode", p.wbMode.name)
        putNullable(json, "kelvin", p.kelvin)
        json.put("tint", p.tint)
        putNullable(json, "iso", p.iso)
        putNullable(json, "shutterNs", p.shutterNs)
        json.put("ev", p.ev.toDouble())
        json.put("focusMode", p.focusMode.name)
        putNullable(json, "focusDiopters", p.focusDiopters?.toDouble())
        putNullable(json, "aperture", p.aperture?.toDouble())
        json.put("videoFps", p.videoFps)
        json.put("videoResolutionLabel", p.videoResolutionLabel)
        json.put("videoCodec", p.videoCodec.name)
        json.put("videoBitrateBps", p.videoBitrateBps)
        json.put("videoProfile", p.videoProfile)
        json.put("plateId", p.plateId.name)
        json.put("isPreset", p.isPreset)
        json.put("createdAtMs", p.createdAtMs)
        json.put("updatedAtMs", p.updatedAtMs)
        return json
    }

    fun fromJson(json: JSONObject): CameraProfile {
        val defaults = CameraProfile()
        return CameraProfile(
            id = json.optString("id", defaults.id),
            name = json.optString("name", defaults.name),
            mode = CameraMode.fromCode(json.optString("mode", defaults.mode.code)),
            lensLabel = json.optString("lensLabel", defaults.lensLabel),
            focalMm = optNullableDouble(json, "focalMm")?.toFloat(),
            format = CaptureFormat.fromName(json.optString("format", defaults.format.name)),
            resolutionLabel = json.optString("resolutionLabel", defaults.resolutionLabel),
            aspect = json.optString("aspect", defaults.aspect),
            lookId = optNullableString(json, "lookId", defaults.lookId),
            lookIntensity = json.optDouble("lookIntensity", defaults.lookIntensity.toDouble()).toFloat(),
            wbMode = WbMode.fromName(json.optString("wbMode", defaults.wbMode.name)),
            kelvin = optNullableInt(json, "kelvin"),
            tint = json.optInt("tint", defaults.tint),
            iso = optNullableInt(json, "iso"),
            shutterNs = optNullableLong(json, "shutterNs"),
            ev = json.optDouble("ev", defaults.ev.toDouble()).toFloat(),
            focusMode = FocusMode.fromName(json.optString("focusMode", defaults.focusMode.name)),
            focusDiopters = optNullableDouble(json, "focusDiopters")?.toFloat(),
            aperture = optNullableDouble(json, "aperture")?.toFloat(),
            videoFps = json.optInt("videoFps", defaults.videoFps),
            videoResolutionLabel = json.optString("videoResolutionLabel", defaults.videoResolutionLabel),
            videoCodec = videoCodecFromName(json.optString("videoCodec", defaults.videoCodec.name)),
            videoBitrateBps = json.optLong("videoBitrateBps", defaults.videoBitrateBps),
            videoProfile = json.optString("videoProfile", defaults.videoProfile),
            plateId = PlateId.fromName(json.optString("plateId", defaults.plateId.name)),
            isPreset = json.optBoolean("isPreset", defaults.isPreset),
            createdAtMs = json.optLong("createdAtMs", defaults.createdAtMs),
            updatedAtMs = json.optLong("updatedAtMs", defaults.updatedAtMs)
        ).sanitized()
    }

    fun encode(profile: CameraProfile): String = toJson(profile).toString()

    /** Returns null instead of throwing on malformed input. */
    fun decode(text: String?): CameraProfile? {
        if (text.isNullOrBlank()) return null
        return try {
            fromJson(JSONObject(text))
        } catch (e: Exception) {
            null
        }
    }

    fun encodeList(profiles: List<CameraProfile>): String {
        val array = JSONArray()
        for (profile in profiles) array.put(toJson(profile))
        return array.toString()
    }

    /** Malformed entries are skipped; malformed top-level JSON yields an empty list. */
    fun decodeList(text: String?): List<CameraProfile> {
        if (text.isNullOrBlank()) return emptyList()
        val array = try {
            JSONArray(text)
        } catch (e: Exception) {
            return emptyList()
        }
        val result = mutableListOf<CameraProfile>()
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            try {
                result.add(fromJson(item))
            } catch (e: Exception) {
                // Skip the broken entry, keep the rest.
            }
        }
        return result
    }

    private fun videoCodecFromName(name: String?): VideoCodec =
        VideoCodec.entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: VideoCodec.H264

    private fun putNullable(json: JSONObject, key: String, value: Any?) {
        if (value == null) json.put(key, JSONObject.NULL) else json.put(key, value)
    }

    private fun optNullableString(json: JSONObject, key: String, fallback: String?): String? =
        if (!json.has(key)) fallback
        else if (json.isNull(key)) null
        else json.optString(key, fallback ?: "")

    private fun optNullableInt(json: JSONObject, key: String): Int? =
        if (!json.has(key) || json.isNull(key)) null else json.optInt(key)

    private fun optNullableLong(json: JSONObject, key: String): Long? =
        if (!json.has(key) || json.isNull(key)) null else json.optLong(key)

    private fun optNullableDouble(json: JSONObject, key: String): Double? =
        if (!json.has(key) || json.isNull(key)) null else json.optDouble(key)
}

/**
 * Persists profiles + the active profile id in SharedPreferences.
 * Presets are seeded exactly once (first launch); deleting a preset does not
 * resurrect it. Use [resetPresets] to restore factory presets on demand.
 */
class ProfileStore(private val prefs: SharedPreferences) {

    constructor(context: Context) : this(
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    )

    init {
        ensureSeeded()
    }

    fun ensureSeeded() {
        // v12 bug: seeded Cinematic forced manual 5600K WB, giving a strong
        // green/teal cast indoors when switching to VIDEO. Migrate stored
        // copies that still carry that factory value back to AWB + natural.
        if (!prefs.getBoolean(KEY_CINEMATIC_WB_FIX, false)) {
            val all = readAll()
            if (all.isNotEmpty()) {
                writeAll(all.map { p ->
                    if (p.id == "preset_cinematic" && p.wbMode == WbMode.KELVIN && p.kelvin == 5600)
                        p.copy(wbMode = WbMode.AUTO, kelvin = null, lookId = "natural", lookIntensity = 1f)
                    else p
                })
            }
            prefs.edit().putBoolean(KEY_CINEMATIC_WB_FIX, true).apply()
        }
        if (prefs.getBoolean(KEY_SEEDED, false)) return
        val existing = readAll()
        val merged = if (existing.isEmpty()) {
            ProfilePresets.all()
        } else {
            // Stored profiles exist but seeding never ran (e.g. restored prefs):
            // add only the presets that are missing, keep user profiles first.
            val ids = existing.map { it.id }.toSet()
            existing + ProfilePresets.all().filter { it.id !in ids }
        }
        writeAll(merged)
        if (prefs.getString(KEY_ACTIVE, null) == null) {
            prefs.edit().putString(KEY_ACTIVE, merged.firstOrNull()?.id).apply()
        }
        prefs.edit().putBoolean(KEY_SEEDED, true).apply()
    }

    fun list(): List<CameraProfile> = readAll()

    fun listForMode(mode: CameraMode): List<CameraProfile> = readAll().filter { it.mode == mode }

    fun get(id: String?): CameraProfile? =
        if (id.isNullOrBlank()) null else readAll().firstOrNull { it.id == id }

    fun activeId(): String? = prefs.getString(KEY_ACTIVE, null)

    /** Active profile, falling back to the first stored profile. */
    fun active(): CameraProfile? = get(activeId()) ?: readAll().firstOrNull()

    fun setActive(id: String): Boolean {
        if (get(id) == null) return false
        prefs.edit().putString(KEY_ACTIVE, id).apply()
        return true
    }

    /**
     * Create a new profile. A blank or already-used id is replaced with a
     * fresh UUID; the stored copy (with its real id) is returned.
     */
    fun create(profile: CameraProfile): CameraProfile {
        val now = System.currentTimeMillis()
        val all = readAll().toMutableList()
        val id = if (profile.id.isBlank() || all.any { it.id == profile.id }) {
            UUID.randomUUID().toString()
        } else {
            profile.id
        }
        val stored = profile.copy(
            id = id,
            isPreset = false,
            createdAtMs = if (profile.createdAtMs > 0L) profile.createdAtMs else now,
            updatedAtMs = now
        ).sanitized()
        all.add(stored)
        writeAll(all)
        return stored
    }

    /** Edit an existing profile in place. Returns false if the id is unknown. */
    fun edit(profile: CameraProfile): Boolean {
        val all = readAll().toMutableList()
        val index = all.indexOfFirst { it.id == profile.id }
        if (index < 0) return false
        val previous = all[index]
        all[index] = profile.copy(
            createdAtMs = previous.createdAtMs,
            updatedAtMs = System.currentTimeMillis()
        ).sanitized()
        writeAll(all)
        return true
    }

    /** Create-or-edit convenience for editor screens. Returns the stored copy. */
    fun upsert(profile: CameraProfile): CameraProfile =
        if (get(profile.id) != null) {
            edit(profile)
            get(profile.id) ?: profile.sanitized()
        } else {
            create(profile)
        }

    /** Duplicate a profile under a new id; default name is "<name> Copy". */
    fun duplicate(id: String, newName: String? = null): CameraProfile? {
        val source = get(id) ?: return null
        val copy = source.copy(
            id = "",
            name = newName?.trim()?.ifBlank { null } ?: "${source.name} Copy",
            isPreset = false,
            createdAtMs = 0L,
            updatedAtMs = 0L
        )
        return create(copy)
    }

    fun rename(id: String, newName: String): Boolean {
        val trimmed = newName.trim()
        if (trimmed.isBlank()) return false
        val profile = get(id) ?: return false
        return edit(profile.copy(name = trimmed))
    }

    /**
     * Delete a profile. If it was active, the first remaining profile becomes
     * active (or none, if the list is now empty).
     */
    fun delete(id: String): Boolean {
        val all = readAll().toMutableList()
        if (!all.removeAll { it.id == id }) return false
        writeAll(all)
        if (activeId() == id) {
            prefs.edit().putString(KEY_ACTIVE, all.firstOrNull()?.id).apply()
        }
        return true
    }

    /** Restore factory presets, keeping user-created profiles. */
    fun resetPresets(): List<CameraProfile> {
        val userProfiles = readAll().filter { !it.isPreset }
        val merged = ProfilePresets.all() + userProfiles
        writeAll(merged)
        if (get(activeId()) == null) {
            prefs.edit().putString(KEY_ACTIVE, merged.firstOrNull()?.id).apply()
        }
        prefs.edit().putBoolean(KEY_SEEDED, true).apply()
        return merged
    }

    private fun readAll(): List<CameraProfile> =
        ProfileJson.decodeList(prefs.getString(KEY_PROFILES, null))

    private fun writeAll(profiles: List<CameraProfile>) {
        prefs.edit().putString(KEY_PROFILES, ProfileJson.encodeList(profiles)).apply()
    }

    companion object {
        const val PREFS_NAME = "ckmra_pro_profiles"
        private const val KEY_PROFILES = "profiles_json"
        private const val KEY_ACTIVE = "active_profile_id"
        private const val KEY_SEEDED = "presets_seeded_v1"
        private const val KEY_CINEMATIC_WB_FIX = "cinematic_wb_fix_v1"
    }
}

/** One mode slot: its configurable display name and assigned profile. */
data class ModeSlot(
    val mode: CameraMode,
    val name: String = mode.defaultName,
    val profileId: String? = null
)

/**
 * Persists the four mode slots: a user-configurable name and a per-mode
 * profile id for each of NT / NO / FM / MO. Default profile assignments point
 * at the seeded presets (NT=Natural, NO=Portrait, FM=Film, MO=Cinematic);
 * resolve ids through [ProfileStore.get] and tolerate nulls (profile deleted).
 */
class ModeStore(private val prefs: SharedPreferences) {

    constructor(context: Context) : this(
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    )

    fun slot(mode: CameraMode): ModeSlot = ModeSlot(
        mode = mode,
        name = name(mode),
        profileId = profileId(mode)
    )

    fun slots(): List<ModeSlot> = CameraMode.entries.map { slot(it) }

    fun name(mode: CameraMode): String =
        prefs.getString(keyName(mode), null)?.trim()?.ifBlank { null } ?: mode.defaultName

    /** Blank names reset the slot to its default code (NT/NO/FM/MO). */
    fun setName(mode: CameraMode, name: String) {
        val trimmed = name.trim()
        val editor = prefs.edit()
        if (trimmed.isBlank() || trimmed == mode.defaultName) {
            editor.remove(keyName(mode))
        } else {
            editor.putString(keyName(mode), trimmed)
        }
        editor.apply()
    }

    fun profileId(mode: CameraMode): String? =
        if (prefs.contains(keyProfile(mode))) {
            prefs.getString(keyProfile(mode), null)
        } else {
            defaultProfileId(mode)
        }

    /** Assign a profile to a mode; null clears the assignment. */
    fun setProfileId(mode: CameraMode, profileId: String?) {
        prefs.edit().putString(keyProfile(mode), profileId).apply()
    }

    fun setSlot(slot: ModeSlot) {
        setName(slot.mode, slot.name)
        setProfileId(slot.mode, slot.profileId)
    }

    /** Mode currently selected on the dial (persisted across restarts). */
    fun activeMode(): CameraMode = CameraMode.fromCode(prefs.getString(KEY_ACTIVE_MODE, null))

    fun setActiveMode(mode: CameraMode) {
        prefs.edit().putString(KEY_ACTIVE_MODE, mode.code).apply()
    }

    fun cycleActiveMode(): CameraMode {
        val next = activeMode().next()
        setActiveMode(next)
        return next
    }

    fun reset() {
        val editor = prefs.edit()
        for (mode in CameraMode.entries) {
            editor.remove(keyName(mode))
            editor.remove(keyProfile(mode))
        }
        editor.remove(KEY_ACTIVE_MODE)
        editor.apply()
    }

    private fun keyName(mode: CameraMode): String = "mode_name_${mode.code.lowercase()}"
    private fun keyProfile(mode: CameraMode): String = "mode_profile_${mode.code.lowercase()}"

    companion object {
        const val PREFS_NAME = "ckmra_pro_modes"
        private const val KEY_ACTIVE_MODE = "active_mode"

        fun defaultProfileId(mode: CameraMode): String = when (mode) {
            CameraMode.NT -> "preset_natural"
            CameraMode.NO -> "preset_portrait"
            CameraMode.FM -> "preset_film"
            CameraMode.MO -> "preset_cinematic"
        }
    }
}
