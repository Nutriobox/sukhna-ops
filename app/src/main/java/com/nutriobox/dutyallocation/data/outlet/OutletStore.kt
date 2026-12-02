package com.nutriobox.dutyallocation.data.outlet

import com.nutriobox.dutyallocation.data.auth.SupabaseConfig
import com.nutriobox.dutyallocation.data.remote.SupabaseRest
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime

/** Reads/writes outlet attendance data via the outlet_* Supabase RPCs. */
object OutletStore {

    fun listDevices(): List<OutletDevice> {
        if (!SupabaseConfig.isConfigured) return emptyList()
        val text = runCatching { SupabaseRest.rpc("list_outlet_devices", JSONObject()) }.getOrNull() ?: return emptyList()
        val arr = runCatching { JSONArray(text) }.getOrNull() ?: return emptyList()
        return List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            OutletDevice(
                serial = o.optString("serial"),
                outlet = o.optString("outlet").ifBlank { null }.takeUnless { it == "null" },
                secondsAgo = o.optDouble("seconds_ago", Double.MAX_VALUE)
            )
        }
    }

    /** Heartbeats: device key (machine serial) -> seconds since the bridge last heard from it. */
    fun deviceHeartbeats(): Map<String, Double> {
        if (!SupabaseConfig.isConfigured) return emptyMap()
        val text = runCatching { SupabaseRest.rpc("get_device_status", JSONObject()) }.getOrNull() ?: return emptyMap()
        val arr = runCatching { JSONArray(text) }.getOrNull() ?: return emptyMap()
        val m = HashMap<String, Double>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val d = o.optString("device"); val s = o.optDouble("seconds_ago", Double.NaN)
            if (d.isNotBlank() && !s.isNaN()) m[d] = s
        }
        return m
    }

    /** biometric_id -> name, pulled from the eSSL devices. */
    fun listEmployees(): Map<String, String> {
        if (!SupabaseConfig.isConfigured) return emptyMap()
        val text = runCatching { SupabaseRest.rpc("list_outlet_employees", JSONObject()) }.getOrNull() ?: return emptyMap()
        val arr = runCatching { JSONArray(text) }.getOrNull() ?: return emptyMap()
        val m = HashMap<String, String>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val id = o.optString("biometric_id"); val name = o.optString("name")
            if (id.isNotBlank() && name.isNotBlank()) m[id] = name
        }
        return m
    }

    fun listOutlets(): List<String> {
        if (!SupabaseConfig.isConfigured) return emptyList()
        val text = runCatching { SupabaseRest.rpc("list_outlets", JSONObject()) }.getOrNull() ?: return emptyList()
        val arr = runCatching { JSONArray(text) }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { arr.getJSONObject(it).optString("outlet").ifBlank { null } }
    }

    fun setDevice(token: String, serial: String, outlet: String) {
        SupabaseRest.rpc("set_outlet_device", JSONObject().put("p_token", token).put("p_serial", serial).put("p_outlet", outlet))
    }

    fun deleteDevice(token: String, serial: String) {
        SupabaseRest.rpc("delete_outlet_device", JSONObject().put("p_token", token).put("p_serial", serial))
    }

    /** Raw punches for an outlet on a date: biometricId -> sorted punch times. */
    fun punchesOn(outlet: String, date: LocalDate): Map<String, List<LocalTime>> {
        if (!SupabaseConfig.isConfigured) return emptyMap()
        val text = runCatching {
            SupabaseRest.rpc("outlet_punches_on", JSONObject().put("p_outlet", outlet).put("p_date", date.toString()))
        }.getOrNull() ?: return emptyMap()
        val arr = runCatching { JSONArray(text) }.getOrNull() ?: return emptyMap()
        val map = HashMap<String, MutableList<LocalTime>>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val id = o.optString("biometric_id")
            val t = runCatching { LocalTime.parse(o.getString("t")) }.getOrNull() ?: continue
            if (id.isNotBlank()) map.getOrPut(id) { mutableListOf() }.add(t)
        }
        return map
    }

    /** Outlet shift window (start, end) as "HH:mm"; defaults if unset. */
    fun getShift(outlet: String): Pair<LocalTime, LocalTime> {
        val def = LocalTime.of(9, 0) to LocalTime.of(18, 0)
        if (!SupabaseConfig.isConfigured) return def
        val text = runCatching { SupabaseRest.rpc("get_outlet_shift", JSONObject().put("p_outlet", outlet)) }.getOrNull()
            ?: return def
        val arr = runCatching { JSONArray(text) }.getOrNull() ?: return def
        if (arr.length() == 0) return def
        val o = arr.getJSONObject(0)
        val s = runCatching { LocalTime.parse(o.getString("start_time")) }.getOrNull() ?: def.first
        val e = runCatching { LocalTime.parse(o.getString("end_time")) }.getOrNull() ?: def.second
        return s to e
    }

    fun setShift(token: String, outlet: String, start: String, end: String) {
        SupabaseRest.rpc(
            "set_outlet_shift",
            JSONObject().put("p_token", token).put("p_outlet", outlet).put("p_start", start).put("p_end", end)
        )
    }
}
