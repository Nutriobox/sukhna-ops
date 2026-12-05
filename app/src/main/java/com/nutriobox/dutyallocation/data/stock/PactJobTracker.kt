package com.nutriobox.dutyallocation.data.stock

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** One Stock Issue challan on its way into PACT, as shown in the top progress bar. */
data class PactJob(
    val id: Long,
    val title: String,                 // "PMR 26-27/10317 · Batch 2"
    val status: String = "queued",     // queued | processing | posted | error | cancelled
    val pct: Int = 0,
    val step: String = "Waiting for the PACT robot",
    val voucherNo: String? = null,
    val finishedAt: Long? = null,      // phone time the job reached posted / error
) {
    val done get() = status == "posted" || status == "error" || status == "cancelled"
    /** Still worth asking the server about: a failed job can be put back in the queue on the PACT box
     *  and run again, so only posted / cancelled are final. */
    val watching get() = status != "posted" && status != "cancelled"
}

/**
 * Tracks the challans this phone queued for PACT (stock_issue_jobs) and polls
 * GET /api/stock-issue-status for their progress. The PACT worker writes
 * note = "progress:<pct>|<step>" while it runs, then posted (voucherNo) or error (note = reason).
 * Kept across app restarts (SharedPreferences) so the bar comes back while a job is still running.
 */
object PactJobTracker {
    private const val API = "https://opsdashboard.sukhnafoods.com/api/stock-issue-status"
    /** A posted job leaves the bar this long after it finishes (user ask, 2026-12-04). */
    const val HIDE_AFTER_MS = 10_000L

    private val http = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()
    private val _jobs = MutableStateFlow<List<PactJob>>(emptyList())
    val jobs: StateFlow<List<PactJob>> = _jobs
    private var prefs: android.content.SharedPreferences? = null

    fun init(context: Context) {
        if (prefs != null) return
        prefs = context.getSharedPreferences("pact_jobs", Context.MODE_PRIVATE)
        val raw = prefs?.getString("jobs", null) ?: return
        runCatching {
            val arr = JSONArray(raw)
            _jobs.value = (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                PactJob(o.getLong("id"), o.optString("title"))
            }
        }
    }

    private fun save() {
        val arr = JSONArray()
        _jobs.value.filter { it.watching }.forEach { arr.put(JSONObject().put("id", it.id).put("title", it.title)) }
        prefs?.edit()?.putString("jobs", arr.toString())?.apply()
    }

    fun track(id: Long, title: String) {
        if (_jobs.value.any { it.id == id }) return
        _jobs.value = _jobs.value + PactJob(id, title)
        save()
    }

    fun dismiss(id: Long) {
        _jobs.value = _jobs.value.filter { it.id != id }
        save()
    }

    /** Drop posted jobs [HIDE_AFTER_MS] after they finished. Errors stay until tapped away. */
    fun expire(now: Long = System.currentTimeMillis()) {
        val keep = _jobs.value.filter { j ->
            val f = j.finishedAt
            !(j.status != "error" && f != null && now - f >= HIDE_AFTER_MS)
        }
        if (keep.size != _jobs.value.size) { _jobs.value = keep; save() }
    }

    /** One status read for every job not posted / cancelled -- failed ones too, so a job re-queued
     *  on the PACT box shows its new run here. Network failures leave the bar as it was. */
    suspend fun poll() = withContext(Dispatchers.IO) {
        val open = _jobs.value.filter { it.watching }
        if (open.isEmpty()) return@withContext
        runCatching {
            val req = Request.Builder().url("$API?ids=${open.joinToString(",") { it.id.toString() }}&t=${System.currentTimeMillis()}").get().build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use
                val root = JSONObject(resp.body?.string().orEmpty())
                val items = root.optJSONArray("items") ?: return@use
                val byId = HashMap<Long, JSONObject>()
                for (i in 0 until items.length()) items.optJSONObject(i)?.let { byId[it.optLong("id")] = it }
                val now = System.currentTimeMillis()
                _jobs.value = _jobs.value.map { j ->
                    val o = byId[j.id] ?: return@map j
                    if (!j.watching) return@map j
                    val status = o.optString("status", j.status)
                    if (j.status == "error" && status == "error") return@map j     // still failed: keep its time
                    val note = o.optString("note").takeUnless { it == "null" }.orEmpty()
                    val voucher = o.optString("voucherNo").takeUnless { it.isBlank() || it == "null" }
                    when (status) {
                        "posted" -> j.copy(status = status, pct = 100, voucherNo = voucher,
                            step = "Posted in PACT" + (voucher?.let { " as $it" } ?: ""), finishedAt = now)
                        "error", "cancelled" -> j.copy(status = status, finishedAt = now,
                            step = if (status == "cancelled") "Cancelled" else note.ifBlank { "PACT robot failed" })
                        else -> {
                            // "progress:<pct>|<step>" while running; queued rows have no note yet.
                            val m = Regex("""^progress:(\d+)\|(.*)$""").find(note)
                            if (m != null) j.copy(status = status, finishedAt = null, voucherNo = null, pct = m.groupValues[1].toInt().coerceIn(0, 99),
                                step = m.groupValues[2].ifBlank { "Working in PACT" })
                            else j.copy(status = status, finishedAt = null, voucherNo = null, pct = 0, step = if (status == "queued")
                                (if (note.isNotBlank()) note else "Waiting for the PACT robot") else "Working in PACT")
                        }
                    }
                }
                save()
            }
        }
    }
}
