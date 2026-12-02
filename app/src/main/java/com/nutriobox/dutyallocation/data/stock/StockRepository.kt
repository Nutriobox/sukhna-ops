package com.nutriobox.dutyallocation.data.stock

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * In-memory Stock Issue store. Self-contained (seed data, no backend) so the module is
 * usable on-device immediately — the clearly-marked seam where a real PACT pending-PMR /
 * batch feed + a posting worker would plug in later.
 */
class StockRepository {

    private val day = StockCore.today()

    private val pmrs = StockSeed.pmrs(day).toMutableList()
    private val lots = StockSeed.batchCodes(day).toMutableList()
    private val wip = StockSeed.wipBatches(day).toMutableList()
    private val entries = mutableListOf<StockEntry>()
    private var challanSeq = 5000

    private val _config = MutableStateFlow(ValidationConfig())
    val config: StateFlow<ValidationConfig> = _config

    fun setConfig(cfg: ValidationConfig) { _config.value = cfg }

    // ---- PACT Process Flow Report feed (same pipeline as the BOM feed) ----
    private val pfUrl = "https://opsdashboard.sukhnafoods.com/api/costing/pf"
    private val http = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
    private var pfRows: List<List<Any?>>? = null
    private var pfFetchedAt = 0L
    private val pfTtlMs = 120_000L

    private fun loadPfRows(force: Boolean): List<List<Any?>>? {
        val cached = pfRows
        if (!force && cached != null && System.currentTimeMillis() - pfFetchedAt < pfTtlMs) return cached
        return runCatching {
            val req = Request.Builder().url("$pfUrl?t=${System.currentTimeMillis()}").get().build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw RuntimeException("pf ${resp.code}")
                val data = JSONObject(resp.body?.string().orEmpty()).optJSONArray("data") ?: return@use null
                val rows = (0 until data.length()).map { i ->
                    val row = data.optJSONArray(i)
                    if (row == null) emptyList<Any?>() else (0 until row.length()).map { c -> row.opt(c) }
                }
                pfRows = rows; pfFetchedAt = System.currentTimeMillis(); rows
            }
        }.getOrNull() ?: cached   // keep last good snapshot if a refresh fails
    }

    /**
     * Pending PMRs for a production date, from the PACT **Process Flow Report** (served at
     * /api/costing/pf by the costing sync, the same pipeline as the BOM feed). Fully-issued PMRs
     * and ones already posted here are filtered out. Falls back to seed only if the feed is
     * unreachable, so the screen is never blank.
     */
    suspend fun pendingPmrs(date: String): List<StockPmr> = withContext(Dispatchers.IO) {
        val rows = loadPfRows(force = false)
        val base = if (rows == null) StockSeed.pmrs(date) else ProcessFlow.transform(rows, date)
        val done = entries.filter { it.kind == StockEntryKind.ISSUE }.map { "${it.bomCode}:${it.batchNo}" }.toSet()
        base.filter { "${it.bomCode}:${it.batchNo}" !in done }
    }

    /**
     * Sukhna Production Tracking rows for a production date, from the same PACT Process Flow
     * Report feed: Stage-1 input (Σ Request Qty), Ideal (Σ FG Qty) and Pending per job.
     */
    suspend fun productionRows(date: String): List<ProductionRow> = withContext(Dispatchers.IO) {
        val rows = loadPfRows(force = false) ?: return@withContext emptyList()
        ProductionFlow.transform(rows, date)
    }

    /** PMRs already fully issued (pending = 0) for a production date. */
    suspend fun submittedPmrs(date: String): List<StockPmr> = withContext(Dispatchers.IO) {
        val rows = loadPfRows(force = false) ?: return@withContext emptyList()
        ProcessFlow.transform(rows, date, submitted = true)
    }

    /** Stock lot by its batch code (any material), for barcode-gun scans. */
    fun lotByCode(code: String): BatchCode? =
        lots.firstOrNull { it.batchCode.equals(code, ignoreCase = true) && it.availableQty > 0 }

    fun batchCodesFor(material: String): List<BatchCode> =
        lots.filter { it.materialCode == material && it.availableQty > 0 }

    fun pendingWip(): List<WipBatch> {
        val done = entries.filter { it.kind == StockEntryKind.WIP }.map { "${it.bomCode}:${it.batchNo}" }.toSet()
        return wip.filter { "${it.bomCode}:${it.batchNo}" !in done }
    }

    fun reportFor(date: String): List<StockEntry> = entries.filter { it.date == date }

    fun reportDates(): List<String> = entries.map { it.date }.distinct().sortedDescending()

    fun post(
        kind: StockEntryKind,
        bomCode: String,
        batchNo: Int,
        jobName: String,
        date: String,
        pmrNo: String? = null,
        lines: List<StockEntryLine> = emptyList(),
        idealWipQty: Double? = null,
        punchedQty: Double? = null,
        createdBy: String = "unknown",
    ): StockEntry {
        val challanNo = StockCore.formatChallanNo(++challanSeq, date)
        val entry = StockEntry(
            id = "${System.currentTimeMillis()}-$challanSeq",
            kind = kind, challanNo = challanNo, date = date, jobName = jobName,
            bomCode = bomCode, batchNo = batchNo, pmrNo = pmrNo, lines = lines,
            idealWipQty = idealWipQty, punchedQty = punchedQty, createdBy = createdBy,
        )
        entries.removeAll { it.kind == kind && it.bomCode == bomCode && it.batchNo == batchNo }
        entries.add(entry)
        // Decrement issued lot quantities.
        for (l in lines) {
            val idx = lots.indexOfFirst { it.batchCode == l.batchCode }
            if (idx >= 0) {
                val cur = lots[idx]
                lots[idx] = cur.copy(availableQty = maxOf(0.0, Math.round((cur.availableQty - l.qty) * 1000.0) / 1000.0))
            }
        }
        return entry
    }
}
