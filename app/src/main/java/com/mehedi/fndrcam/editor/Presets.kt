package com.mehedi.fndrcam.editor

/** A saved look + settings. Built-in presets are read-only (duplicate to change them). */
data class Preset(
    val id: String,
    val name: String,
    val state: EditState,
    val groups: Set<Group>,
    val favorite: Boolean = false,
    val builtIn: Boolean = false
) {
    fun toMap(): Map<String, Any?> = linkedMapOf(
        "id" to id, "name" to name, "fav" to favorite,
        "groups" to groups.map { it.name },
        "state" to Json.parse(state.toJson())
    )

    companion object {
        const val EMBER_ID = "preset:ember_procession"

        /** "Ember Procession": the LUT at 100%, light grain and light sharpening. All editable. */
        fun ember(): Preset {
            var s = EditState(lookId = LookIds.EMBER)
            s = s.with(P.LOOK_AMOUNT, 100f)
                .with(P.GRAIN, 15f).with(P.GRAIN_SIZE, 20f).with(P.GRAIN_ROUGH, 50f)
                .with(P.SHARP_AMOUNT, 25f).with(P.SHARP_RADIUS, 1.0f).with(P.SHARP_DETAIL, 25f)
            return Preset(EMBER_ID, "Ember Procession", s,
                setOf(Group.LOOK, Group.EFFECTS, Group.DETAIL), favorite = true, builtIn = true)
        }

        fun fromMap(m: Map<*, *>): Preset? {
            val id = m["id"] as? String ?: return null
            val name = m["name"] as? String ?: return null
            val groups = (m["groups"] as? List<*>)?.mapNotNull { g -> Group.values().firstOrNull { it.name == g } }?.toSet()
                ?: Group.values().toSet()
            val st = m["state"]?.let { EditState.fromJson(Json.write(it)) } ?: EditState()
            return Preset(id, name, st, groups, m["fav"] == true)
        }

        fun listToJson(list: List<Preset>): String = Json.write(list.filter { !it.builtIn }.map { it.toMap() })

        fun listFromJson(s: String): List<Preset> = try {
            (Json.parse(s) as? List<*>)?.mapNotNull { (it as? Map<*, *>)?.let { m -> fromMap(m) } } ?: emptyList()
        } catch (e: Exception) { emptyList() }
    }
}

object LookIds {
    const val EMBER = "ember_procession"
}
