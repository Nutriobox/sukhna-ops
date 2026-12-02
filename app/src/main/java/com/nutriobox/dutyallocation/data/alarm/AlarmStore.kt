package com.nutriobox.dutyallocation.data.alarm

import com.nutriobox.dutyallocation.data.auth.SupabaseConfig
import com.nutriobox.dutyallocation.data.remote.SupabaseRest
import org.json.JSONArray
import org.json.JSONObject

/**
 * Reads/writes the alarm config (volume + selected tone) and custom tone audio to
 * Supabase, so this phone's changes reach the washroom monitor.
 */
object AlarmStore {

    fun load(): AlarmConfig? {
        if (!SupabaseConfig.isConfigured) return null
        val text = runCatching { SupabaseRest.rpc("get_alarm_config", JSONObject()) }.getOrNull()?.trim() ?: return null
        if (text.isEmpty() || text == "null") return AlarmConfig()
        val o = runCatching { JSONObject(text) }.getOrNull() ?: return AlarmConfig()
        return fromJson(o)
    }

    fun fromJson(o: JSONObject): AlarmConfig {
        val volume = o.optInt("volume", 80).coerceIn(0, 100)
        val tone = o.optString("tone", "factory").ifEmpty { "factory" }
        val arr = o.optJSONArray("customTones")
        val list = ArrayList<CustomTone>()
        if (arr != null) for (i in 0 until arr.length()) {
            val t = arr.optJSONObject(i) ?: continue
            val id = t.optString("id")
            if (id.isNotEmpty()) list.add(CustomTone(id, t.optString("name").ifEmpty { id }))
        }
        return AlarmConfig(volume, tone, list)
    }

    fun toJson(c: AlarmConfig): JSONObject {
        val arr = JSONArray()
        for (t in c.customTones) arr.put(JSONObject().put("id", t.id).put("name", t.name))
        return JSONObject().put("volume", c.volume).put("tone", c.tone).put("customTones", arr)
    }

    fun save(c: AlarmConfig) {
        if (!SupabaseConfig.isConfigured) return
        SupabaseRest.rpc("set_alarm_config", JSONObject().put("p_data", toJson(c)))
    }

    fun listTones(): List<CustomTone> {
        if (!SupabaseConfig.isConfigured) return emptyList()
        val text = runCatching { SupabaseRest.rpc("list_alarm_tones", JSONObject()) }.getOrNull() ?: return emptyList()
        val arr = runCatching { JSONArray(text) }.getOrNull() ?: return emptyList()
        val list = ArrayList<CustomTone>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id")
            if (id.isNotEmpty()) list.add(CustomTone(id, o.optString("name", id)))
        }
        return list
    }

    /** The base64 audio for a custom tone id, or null. */
    fun toneAudioB64(id: String): String? {
        if (!SupabaseConfig.isConfigured) return null
        val text = runCatching { SupabaseRest.rpc("get_alarm_tone", JSONObject().put("p_id", id)) }.getOrNull()?.trim()
            ?: return null
        if (text.isEmpty() || text == "null") return null
        return text.trim('"').takeIf { it.isNotEmpty() }
    }

    fun addTone(id: String, name: String, b64: String) {
        if (!SupabaseConfig.isConfigured) return
        SupabaseRest.rpc("add_alarm_tone", JSONObject().put("p_id", id).put("p_name", name).put("p_b64", b64))
    }

    fun deleteTone(id: String) {
        if (!SupabaseConfig.isConfigured) return
        SupabaseRest.rpc("delete_alarm_tone", JSONObject().put("p_id", id))
    }
}
