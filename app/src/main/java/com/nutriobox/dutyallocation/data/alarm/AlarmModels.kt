package com.nutriobox.dutyallocation.data.alarm

/** A custom tone the phone uploaded (audio bytes live in Supabase, fetched by id). */
data class CustomTone(val id: String, val name: String)

/**
 * Alarm settings the phone controls and the monitor obeys. Volume is app-set
 * (0–100) so the iMin's own volume buttons don't matter; [tone] is a built-in id
 * or a custom tone id.
 */
data class AlarmConfig(
    val volume: Int = 80,
    val tone: String = "factory",
    val customTones: List<CustomTone> = emptyList()
)

/** Built-in tones both apps know by id (id -> display name). */
object AlarmTones {
    val BUILTIN: List<Pair<String, String>> = listOf(
        "factory" to "Factory Siren",
        "siren" to "Two-Tone Siren",
        "beep" to "Beeps",
        "bell" to "Bell",
        "alarm" to "Fast Alarm"
    )

    fun isBuiltin(id: String): Boolean = BUILTIN.any { it.first == id }

    fun label(id: String, custom: List<CustomTone>): String =
        BUILTIN.firstOrNull { it.first == id }?.second
            ?: custom.firstOrNull { it.id == id }?.name
            ?: id
}
