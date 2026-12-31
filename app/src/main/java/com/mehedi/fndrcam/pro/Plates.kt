package com.mehedi.fndrcam.pro

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject

/**
 * CKMRA control "plates": named layouts that decide which camera controls are
 * visible on the shooting deck. A plate only governs visibility — it never
 * changes capture settings (that is [CameraProfile]'s job).
 *
 * Integration: read [PlateStore.active] at startup, gate each control's
 * visibility with [PlateConfig.isVisible], and call [PlateStore.cycle] from
 * the plate switcher. Persisted customisations survive restarts.
 */

/** The three built-in plates, in cycle order. */
enum class PlateId(val label: String) {
    PROFESSIONAL("Professional"),
    MINIMAL("Minimal"),
    ADVANCED("Advanced");

    /** Next plate in cycle order, wrapping back to [PROFESSIONAL]. */
    fun next(): PlateId = entries[(ordinal + 1) % entries.size]

    /** Previous plate in cycle order, wrapping back to [ADVANCED]. */
    fun previous(): PlateId = entries[(ordinal - 1 + entries.size) % entries.size]

    companion object {
        fun fromName(name: String?): PlateId =
            entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: PROFESSIONAL
    }
}

/**
 * Every control a plate can show or hide. [key] is the stable string used in
 * persisted JSON and in [PlateConfig.visibility] lookups by name, so it must
 * never change once shipped.
 */
enum class ControlKey(val key: String, val label: String) {
    SS("ss", "Shutter speed"),
    EV("ev", "Exposure compensation"),
    ISO("iso", "ISO"),
    WB("wb", "White balance"),
    FOCUS("focus", "Focus"),
    FOCAL("focal", "Focal length"),
    READOUT("readout", "Readout"),
    HISTOGRAM("histogram", "Histogram"),
    TIMER("timer", "Timer"),
    FLASH("flash", "Flash"),
    FORMAT("format", "Format"),
    UTILITY("utility", "Utility");

    companion object {
        fun fromKey(key: String?): ControlKey? =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) }
    }
}

/**
 * Visibility map for one plate. Missing entries fall back to that plate's
 * defaults (see [PlateDefaults]), so a config deserialised from older JSON
 * still resolves every control.
 */
data class PlateConfig(
    val id: PlateId,
    val visibility: Map<ControlKey, Boolean> = PlateDefaults.forPlate(id)
) {
    fun isVisible(key: ControlKey): Boolean =
        visibility[key] ?: PlateDefaults.forPlate(id)[key] ?: false

    /** String-keyed lookup for UI code that works with [ControlKey.key] values. */
    fun isVisible(key: String): Boolean = ControlKey.fromKey(key)?.let { isVisible(it) } ?: false

    fun visibleKeys(): List<ControlKey> = ControlKey.entries.filter { isVisible(it) }

    fun hiddenKeys(): List<ControlKey> = ControlKey.entries.filter { !isVisible(it) }

    /** Copy with one control toggled/shown/hidden; the receiver is unchanged. */
    fun withVisibility(key: ControlKey, visible: Boolean): PlateConfig =
        copy(visibility = resolvedVisibility() + (key to visible))

    fun toggled(key: ControlKey): PlateConfig = withVisibility(key, !isVisible(key))

    /** Full map with defaults filled in for every [ControlKey]. */
    fun resolvedVisibility(): Map<ControlKey, Boolean> =
        ControlKey.entries.associateWith { isVisible(it) }

    fun toJson(): JSONObject = PlateJson.toJson(this)

    companion object {
        fun defaults(id: PlateId): PlateConfig = PlateConfig(id, PlateDefaults.forPlate(id))

        fun fromJson(json: JSONObject): PlateConfig = PlateJson.fromJson(json)
    }
}

/** Default visibility per plate. */
object PlateDefaults {

    fun forPlate(id: PlateId): Map<ControlKey, Boolean> = when (id) {
        // Everything a working shooter reaches for; histogram stays off so the
        // deck reads clean (Advanced turns it on).
        PlateId.PROFESSIONAL -> mapOf(
            ControlKey.SS to true,
            ControlKey.EV to true,
            ControlKey.ISO to true,
            ControlKey.WB to true,
            ControlKey.FOCUS to true,
            ControlKey.FOCAL to true,
            ControlKey.READOUT to true,
            ControlKey.HISTOGRAM to false,
            ControlKey.TIMER to true,
            ControlKey.FLASH to true,
            ControlKey.FORMAT to true,
            ControlKey.UTILITY to true
        )
        // Just framing + readout. Nothing else competes with the image.
        PlateId.MINIMAL -> mapOf(
            ControlKey.SS to false,
            ControlKey.EV to false,
            ControlKey.ISO to false,
            ControlKey.WB to false,
            ControlKey.FOCUS to false,
            ControlKey.FOCAL to true,
            ControlKey.READOUT to true,
            ControlKey.HISTOGRAM to false,
            ControlKey.TIMER to false,
            ControlKey.FLASH to false,
            ControlKey.FORMAT to false,
            ControlKey.UTILITY to false
        )
        // Professional plus histogram: every control visible.
        PlateId.ADVANCED -> ControlKey.entries.associateWith { true }
    }

    fun all(): List<PlateConfig> = PlateId.entries.map { PlateConfig.defaults(it) }
}

/** Pure JSON (de)serialisation for [PlateConfig]; no Android state involved. */
object PlateJson {

    fun toJson(config: PlateConfig): JSONObject {
        val visibility = JSONObject()
        for ((key, visible) in config.resolvedVisibility()) {
            visibility.put(key.key, visible)
        }
        return JSONObject()
            .put("id", config.id.name)
            .put("visibility", visibility)
    }

    fun encode(config: PlateConfig): String = toJson(config).toString()

    fun fromJson(json: JSONObject): PlateConfig {
        val id = PlateId.fromName(json.optString("id", PlateId.PROFESSIONAL.name))
        val visibility = PlateDefaults.forPlate(id).toMutableMap()
        val stored = json.optJSONObject("visibility")
        if (stored != null) {
            for (key in ControlKey.entries) {
                if (stored.has(key.key)) visibility[key] = stored.optBoolean(key.key, visibility[key] ?: false)
            }
        }
        return PlateConfig(id, visibility)
    }

    /** Returns null instead of throwing on malformed input. */
    fun decode(text: String?): PlateConfig? {
        if (text.isNullOrBlank()) return null
        return try {
            fromJson(JSONObject(text))
        } catch (e: Exception) {
            null
        }
    }
}

/**
 * Persists the active plate and any per-plate visibility customisations in
 * SharedPreferences. Construct with a [Context] in app code, or with a
 * [SharedPreferences] directly in tests.
 */
class PlateStore(private val prefs: SharedPreferences) {

    constructor(context: Context) : this(
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    )

    fun activeId(): PlateId = PlateId.fromName(prefs.getString(KEY_ACTIVE, null))

    /** The active plate with its persisted customisations applied. */
    fun active(): PlateConfig = config(activeId())

    fun setActive(id: PlateId): PlateConfig {
        prefs.edit().putString(KEY_ACTIVE, id.name).apply()
        return config(id)
    }

    /** Advance to the next plate (Professional -> Minimal -> Advanced -> ...). */
    fun cycle(): PlateConfig = setActive(activeId().next())

    /** Alias for [cycle], for call sites that read better as "next plate". */
    fun next(): PlateConfig = cycle()

    fun previous(): PlateConfig = setActive(activeId().previous())

    /** Stored config for [id], or its defaults if never customised. */
    fun config(id: PlateId): PlateConfig =
        PlateJson.decode(prefs.getString(keyFor(id), null))?.copy(id = id)
            ?: PlateConfig.defaults(id)

    fun all(): List<PlateConfig> = PlateId.entries.map { config(it) }

    /** Persist a (possibly customised) config for its plate. */
    fun save(config: PlateConfig): PlateConfig {
        prefs.edit().putString(keyFor(config.id), PlateJson.encode(config)).apply()
        return config
    }

    fun setVisibility(id: PlateId, key: ControlKey, visible: Boolean): PlateConfig =
        save(config(id).withVisibility(key, visible))

    fun toggleVisibility(id: PlateId, key: ControlKey): PlateConfig =
        save(config(id).toggled(key))

    /** Drop customisations for one plate, restoring its defaults. */
    fun reset(id: PlateId): PlateConfig {
        prefs.edit().remove(keyFor(id)).apply()
        return PlateConfig.defaults(id)
    }

    fun resetAll() {
        val editor = prefs.edit()
        for (id in PlateId.entries) editor.remove(keyFor(id))
        editor.apply()
    }

    private fun keyFor(id: PlateId): String = KEY_PREFIX_CONFIG + id.name.lowercase()

    companion object {
        const val PREFS_NAME = "ckmra_pro_plates"
        private const val KEY_ACTIVE = "active_plate"
        private const val KEY_PREFIX_CONFIG = "plate_config_"
    }
}
