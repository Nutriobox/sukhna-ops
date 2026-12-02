package com.nutriobox.dutyallocation.data.breaks

import com.nutriobox.dutyallocation.data.auth.SupabaseConfig
import com.nutriobox.dutyallocation.data.remote.SupabaseRest
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalTime

/**
 * Reads/writes the editable break schedule to Supabase so the Sukhna Ops phone
 * app's edits reach the washroom Break Monitor. Per shift, stored as JSON:
 *   { "windows": [ { type, start, end, allocatedMins, batched } ],
 *     "washroom": { perBreakMins, count } }
 * Unknown/missing fields fall back to the built-in default for that shift.
 */
object ScheduleStore {

    fun toJson(s: ShiftSchedule): JSONObject {
        val windows = JSONArray()
        for (w in s.windows) {
            windows.put(
                JSONObject()
                    .put("type", w.type.name)
                    .put("start", w.start.toString())
                    .put("end", w.end.toString())
                    .put("allocatedMins", w.allocatedMins)
                    .put("batched", w.batched)
            )
        }
        return JSONObject()
            .put("windows", windows)
            .put(
                "washroom",
                JSONObject()
                    .put("perBreakMins", s.washroom.perBreakMins)
                    .put("count", s.washroom.count)
            )
    }

    fun fromJson(shift: Shift, data: JSONObject): ShiftSchedule {
        val fallback = BreakSeed.defaultSchedules().getValue(shift)
        val windows = ArrayList<BreakWindow>()
        val arr = data.optJSONArray("windows")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val type = runCatching { BreakType.valueOf(o.getString("type")) }.getOrNull() ?: continue
                val start = runCatching { LocalTime.parse(o.getString("start")) }.getOrNull() ?: continue
                val end = runCatching { LocalTime.parse(o.getString("end")) }.getOrNull() ?: continue
                windows.add(
                    BreakWindow(
                        type = type,
                        start = start,
                        end = end,
                        allocatedMins = o.optInt("allocatedMins", 0),
                        batched = o.optBoolean("batched", false)
                    )
                )
            }
        }
        val wq = data.optJSONObject("washroom")
        val washroom = if (wq != null) {
            WashroomRule(
                perBreakMins = wq.optInt("perBreakMins", fallback.washroom.perBreakMins),
                count = wq.optInt("count", fallback.washroom.count)
            )
        } else fallback.washroom
        return ShiftSchedule(shift, if (windows.isEmpty()) fallback.windows else windows, washroom)
    }

    /** Loads a shift's schedule from Supabase; null if unset, unreachable, or not configured. */
    fun load(shift: Shift): ShiftSchedule? {
        if (!SupabaseConfig.isConfigured) return null
        val text = runCatching {
            SupabaseRest.rpc("get_break_schedule", JSONObject().put("p_shift", shift.name))
        }.getOrNull()?.trim() ?: return null
        if (text.isEmpty() || text == "null") return null
        val data = runCatching { JSONObject(text) }.getOrNull() ?: return null
        return runCatching { fromJson(shift, data) }.getOrNull()
    }

    /** Saves a shift's schedule to Supabase (no-op if not configured). Throws on network error. */
    fun save(shift: Shift, schedule: ShiftSchedule) {
        if (!SupabaseConfig.isConfigured) return
        SupabaseRest.rpc(
            "set_break_schedule",
            JSONObject().put("p_shift", shift.name).put("p_data", toJson(schedule))
        )
    }
}
