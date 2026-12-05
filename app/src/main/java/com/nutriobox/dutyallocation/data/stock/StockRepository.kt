package com.nutriobox.dutyallocation.data.stock

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.MediaType.Companion.toMediaType
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * In-memory Stock Issue store. Self-contained (seed data, no backend) so the module is
 * usable on-device immediately — the clearly-marked seam where a real PACT pending-PMR /
 * batch feed + a posting worker would plug in later.
 */
class StockRepository(private val appContext: android.content.Context? = null) {

    private val day = StockCore.today()

    private val pmrs = StockSeed.pmrs(day).toMutableList()
    // Real batch stock, loaded from the PACT inventory snapshot by loadLots(). Empty until then:
    // a scan can only match a lot the ERP actually holds, never a demo one.
    private val lots = mutableListOf<BatchCode>()
    private val wip = StockSeed.wipBatches(day).toMutableList()
    private val entries = mutableListOf<StockEntry>()
    private var challanSeq = 5000

    // Validation rules are admin-set and must SURVIVE A RESTART, so they are written to the
    // device's preferences. (They are still per-device: a toggle on one handset does not reach
    // another — that needs a shared store on the server.)
    private val prefs = appContext?.getSharedPreferences("stock_validations", android.content.Context.MODE_PRIVATE)

    private fun loadConfig(): ValidationConfig {
        val p = prefs ?: return ValidationConfig()
        val d = ValidationConfig()
        return ValidationConfig(
            masterOn = p.getBoolean("masterOn", d.masterOn),
            enforceFifo = p.getBoolean("enforceFifo", d.enforceFifo),
            blockNearExpiry = p.getBoolean("blockNearExpiry", d.blockNearExpiry),
            nearExpiryDays = p.getInt("nearExpiryDays", d.nearExpiryDays),
        )
    }

    private val _config = MutableStateFlow(loadConfig())
    val config: StateFlow<ValidationConfig> = _config

    fun setConfig(cfg: ValidationConfig) {
        _config.value = cfg
        prefs?.edit()
            ?.putBoolean("masterOn", cfg.masterOn)
            ?.putBoolean("enforceFifo", cfg.enforceFifo)
            ?.putBoolean("blockNearExpiry", cfg.blockNearExpiry)
            ?.putInt("nearExpiryDays", cfg.nearExpiryDays)
            ?.apply()
    }

    // ---- PACT Process Flow Report feed (same pipeline as the BOM feed) ----
    private val pfUrl = "https://opsdashboard.sukhnafoods.com/api/costing/pf"
    private val http = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
    private var pfRows: List<List<Any?>>? = null
    private var pfFetchedAt = 0L
    private val pfTtlMs = 120_000L
    /** When the PMR feed (PACT Process Flow Report) was last pulled from PACT. Null until loaded. */
    var pfSyncedAt: String? = null
        private set

    /** Minutes since the PMR feed was pulled from PACT, or null if unknown. */
    fun pfAgeMinutes(): Long? = pfSyncedAt?.let { s ->
        runCatching { java.time.Duration.between(java.time.OffsetDateTime.parse(s).toInstant(), java.time.Instant.now()).toMinutes() }.getOrNull()
    }

    /**
     * Ask the dashboard to pull the Process Flow Report from PACT again (the sync worker on the
     * PACT box takes ~1–3 min), then wait until the feed's synced_at moves. Without this a PMR
     * raised in PACT reaches Stock Issue only at the next 6-hourly scheduled pull.
     * Skipped when the feed is younger than [minAgeMin] minutes, so phones opening the screen
     * one after another don't each start a PACT pull. Returns true when fresh rows are in hand.
     */
    suspend fun refreshPmrsFromPact(minAgeMin: Long = 10): Boolean = withContext(Dispatchers.IO) {
        loadPfRows(force = true)
        val age = pfAgeMinutes()
        if (age != null && age < minAgeMin) return@withContext false
        val before = pfSyncedAt
        val queued = runCatching {
            val req = Request.Builder().url("https://opsdashboard.sukhnafoods.com/api/sync-costing?report=pf")
                .post("{}".toRequestBody("application/json".toMediaType())).build()
            http.newCall(req).execute().use { resp -> resp.isSuccessful && JSONObject(resp.body?.string().orEmpty()).optBoolean("ok", false) }
        }.getOrElse { false }
        if (!queued) return@withContext false
        // Each check re-reads the feed (~285 KB gzipped); a pull usually lands in ~1.5 min.
        for (i in 0 until 15) {                       // up to ~5 min
            kotlinx.coroutines.delay(20_000)
            loadPfRows(force = true)
            if (pfSyncedAt != null && pfSyncedAt != before) return@withContext true
        }
        false
    }

    private fun loadPfRows(force: Boolean): List<List<Any?>>? {
        val cached = pfRows
        if (!force && cached != null && System.currentTimeMillis() - pfFetchedAt < pfTtlMs) return cached
        return runCatching {
            val req = Request.Builder().url("$pfUrl?t=${System.currentTimeMillis()}").get().build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw RuntimeException("pf ${resp.code}")
                val root = JSONObject(resp.body?.string().orEmpty())
                val data = root.optJSONArray("data") ?: return@use null
                val rows = (0 until data.length()).map { i ->
                    val row = data.optJSONArray(i)
                    if (row == null) emptyList<Any?>() else (0 until row.length()).map { c -> row.opt(c) }
                }
                pfSyncedAt = root.optString("synced_at").takeIf { it.isNotBlank() && it != "null" }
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

    // ---- PACT Product Master (pm feed): product code → Inventory Category ----
    private val pmUrl = "https://opsdashboard.sukhnafoods.com/api/costing/pm"
    private var pmCategories: Map<String, String>? = null
    private var pmFetchedAt = 0L
    // Product code → PACT product Group (RM-Dry Store, RM-Chiller, RM-PM, SFG-Chiller, FG …):
    // the department in the Stock Issue summary. Empty until the pm feed carries the Group column.
    private var pmGroups: Map<String, String> = emptyMap()

    /** Product code → product-master Group (the summary's department). Loads the pm feed if needed. */
    suspend fun productGroups(): Map<String, String> { productCategories(); return pmGroups }

    /** Product code → Inventory Category ("Raw Material", "Finished Goods", …; "-" when unset). Cached 10 min. */
    // ---- Shared validation rules ---------------------------------------------------------
    // Company rules, not device preferences: the master app POSTs them and every handset GETs
    // them, so FIFO cannot be switched off on one scanner. The preference copy written by
    // setConfig() is the offline fallback — the last rules this device was told about.
    private val cfgUrl = "https://opsdashboard.sukhnafoods.com/api/stock-validations"
    /** When the shared rules were last read. Null if this device has never reached the server. */
    var configSyncedAt: Long? = null
        private set

    /** Pull the shared rules. False leaves this device on its last known copy. */
    suspend fun loadSharedConfig(): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder().url("$cfgUrl?t=${System.currentTimeMillis()}").get().build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw RuntimeException("config ${resp.code}")
                val o = JSONObject(resp.body?.string().orEmpty())
                if (!o.optBoolean("ok", false)) throw RuntimeException("config not ok")
                val cur = _config.value
                setConfig(
                    ValidationConfig(
                        masterOn = o.optBoolean("masterOn", cur.masterOn),
                        enforceFifo = o.optBoolean("enforceFifo", cur.enforceFifo),
                        blockNearExpiry = o.optBoolean("blockNearExpiry", cur.blockNearExpiry),
                        nearExpiryDays = o.optInt("nearExpiryDays", cur.nearExpiryDays),
                    )
                )
                configSyncedAt = System.currentTimeMillis()
                true
            }
        }.getOrElse { false }
    }

    /** Save the rules for EVERY device. The local copy is updated either way. */
    suspend fun saveSharedConfig(cfg: ValidationConfig, by: String = "app"): Boolean = withContext(Dispatchers.IO) {
        setConfig(cfg)
        runCatching {
            val body = JSONObject()
                .put("masterOn", cfg.masterOn)
                .put("enforceFifo", cfg.enforceFifo)
                .put("blockNearExpiry", cfg.blockNearExpiry)
                .put("nearExpiryDays", cfg.nearExpiryDays)
                .put("updatedBy", by)
            val req = Request.Builder().url(cfgUrl)
                .post(body.toString().toRequestBody("application/json".toMediaType())).build()
            http.newCall(req).execute().use { resp ->
                resp.isSuccessful && JSONObject(resp.body?.string().orEmpty()).optBoolean("ok", false)
            }
        }.getOrElse { false }
    }

    // ---- Live batch stock (PACT inventory snapshot) -------------------------------------
    // /api/inventory serves one row per product+batch+warehouse with qty, unit, mfg and expiry.
    // It is what a scanned barcode is matched against, and what FIFO / near-expiry read.
    private val invUrl = "https://opsdashboard.sukhnafoods.com/api/inventory"
    private var lotsFetchedAt = 0L
    private val lotsTtlMs = 600_000L
    /** syncedAt reported by the feed — how old the ERP snapshot is. Null until a load succeeds. */
    var lotsSyncedAt: String? = null
        private set
    /** True once real lots are in hand. While false nothing can be scanned, by design. */
    var lotsLoaded: Boolean = false
        private set

    /** The feed sends "09/May/2026"; the app compares ISO dates as plain strings. */
    private fun isoDate(raw: String?): String {
        val t = (raw ?: "").trim()
        if (t.isEmpty() || t == "-") return ""
        return runCatching {
            java.time.LocalDate.parse(
                t, java.time.format.DateTimeFormatter.ofPattern("d/MMM/uuuu", java.util.Locale.ENGLISH)
            ).toString()
        }.getOrElse { "" }
    }

    /**
     * Ask the dashboard to queue a fresh inventory sync on the warm AWS worker, which re-reads
     * PACT and writes a new snapshot. Returns true if the job was accepted — the snapshot itself
     * lands a minute or two later, so callers poll loadLots(force = true) until syncedAt moves.
     * This is what makes a batch produced in-house TODAY scannable the same day.
     */
    suspend fun requestStockSync(): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("https://opsdashboard.sukhnafoods.com/api/sync-inventory")
                .post("{}".toRequestBody("application/json".toMediaType()))
                .build()
            http.newCall(req).execute().use { resp ->
                resp.isSuccessful && JSONObject(resp.body?.string().orEmpty()).optBoolean("ok", false)
            }
        }.getOrElse { false }
    }

    /**
     * Load the batch stock. Returns true if lots are in hand (fresh or cached).
     * A material+batch can sit in several warehouses (Dry Store, De-Canting Area …); those rows are
     * merged into one lot — quantities summed, the earliest mfg and expiry kept — so a scan sees the
     * whole holding of that batch rather than whichever warehouse happened to come first.
     */
    suspend fun loadLots(force: Boolean = false): Boolean = withContext(Dispatchers.IO) {
        if (!force && lotsLoaded && System.currentTimeMillis() - lotsFetchedAt < lotsTtlMs) return@withContext true
        runCatching {
            val req = Request.Builder().url("$invUrl?t=${System.currentTimeMillis()}").get().build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw RuntimeException("inventory ${resp.code}")
                val root = JSONObject(resp.body?.string().orEmpty())
                val arr = root.optJSONArray("data") ?: throw RuntimeException("no data")
                val merged = LinkedHashMap<String, BatchCode>()
                val byStore = HashMap<String, HashMap<String, Double>>()   // lot -> warehouse -> qty
                for (i in 0 until arr.length()) {
                    val r = arr.optJSONObject(i) ?: continue
                    val code = r.optString("code").trim()
                    val batch = r.optString("batch").trim()
                    val qty = r.optDouble("qty", 0.0)
                    if (code.isEmpty() || batch.isEmpty() || qty <= 0.0) continue
                    val key = "$code|$batch"
                    val cur = merged[key]
                    val wh = r.optString("warehouse").trim().takeUnless { it.isEmpty() || it == "-" || it == "null" }.orEmpty()
                    val stores = byStore.getOrPut(key) { HashMap() }
                    if (wh.isNotEmpty()) stores[wh] = (stores[wh] ?: 0.0) + qty
                    val mainStore = stores.maxByOrNull { it.value }?.key.orEmpty()
                    val mfg = isoDate(r.optString("mfg"))
                    val exp = isoDate(r.optString("exp"))
                    merged[key] = if (cur == null) {
                        BatchCode(code, batch, mfg, exp, qty, r.optString("unit").trim(), mainStore)
                    } else {
                        cur.copy(
                            receivedAt = listOf(cur.receivedAt, mfg).filter { it.isNotEmpty() }.minOrNull().orEmpty(),
                            expiry = listOf(cur.expiry, exp).filter { it.isNotEmpty() }.minOrNull().orEmpty(),
                            availableQty = cur.availableQty + qty,
                            warehouse = mainStore,
                        )
                    }
                }
                lots.clear(); lots.addAll(merged.values)
                lotsSyncedAt = root.optString("syncedAt").takeIf { it.isNotBlank() && it != "null" }
                lotsLoaded = true
                lotsFetchedAt = System.currentTimeMillis()
                true
            }
        }.getOrElse { false }
    }

    suspend fun productCategories(): Map<String, String> = withContext(Dispatchers.IO) {
        val cached = pmCategories
        if (cached != null && System.currentTimeMillis() - pmFetchedAt < 600_000L) return@withContext cached
        runCatching {
            val req = Request.Builder().url("$pmUrl?t=${System.currentTimeMillis()}").get().build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw RuntimeException("pm ${resp.code}")
                val data = JSONObject(resp.body?.string().orEmpty()).optJSONArray("data")
                    ?: return@use emptyMap<String, String>()
                var codeCol = 0
                var catCol = 8
                var groupCol = -1
                data.optJSONArray(0)?.let { header ->
                    for (i in 0 until header.length()) when (header.optString(i).trim()) {
                        "Product Code" -> codeCol = i
                        "Inventory Category" -> catCol = i
                        "Group" -> groupCol = i
                    }
                }
                val map = HashMap<String, String>()
                val groups = HashMap<String, String>()
                for (i in 1 until data.length()) {
                    val row = data.optJSONArray(i) ?: continue
                    val code = row.optString(codeCol).trim()
                    if (code.isEmpty()) continue
                    val cat = row.optString(catCol).trim()
                    map[code] = if (cat.isEmpty() || cat == "null") "-" else cat
                    if (groupCol >= 0) {
                        val g = row.optString(groupCol).trim()
                        if (g.isNotEmpty() && g != "null" && g != "-") groups[code] = g
                    }
                }
                pmGroups = groups
                pmCategories = map; pmFetchedAt = System.currentTimeMillis(); map
            }
        }.getOrNull() ?: cached ?: emptyMap()
    }

    /**
     * Queue a posted Stock Issue challan for the PACT worker (POST /api/stock-issue-inbox).
     * Only queues — nothing is written to PACT here. Returns an error message, or null on success.
     */
    suspend fun queueStockIssueToPact(
        date: String, pmrNo: String, jobName: String, bomName: String, itemGroup: String,
        createdBy: String, lines: List<Triple<String, String, Pair<String, Double>>>,
        trackTitle: String? = null,
    ): String? = withContext(Dispatchers.IO) {
        runCatching {
            val arr = org.json.JSONArray()
            lines.forEach { (code, name, bq) ->
                // The store that holds the scanned batch: the PACT robot switches the line's
                // Warehouse to it when it differs from the PMR's (e.g. De-Canting Area vs Dry Store).
                val store = lots.firstOrNull { it.materialCode.equals(code, true) && it.batchCode.equals(bq.first, true) }?.warehouse.orEmpty()
                arr.put(JSONObject().put("materialCode", code).put("materialName", name)
                    .put("batchCode", bq.first).put("qty", bq.second)
                    .apply { if (store.isNotEmpty()) put("warehouse", store) })
            }
            // One key per CHALLAN, not per PMR+day: without it the server keyed on "PMR#date",
            // so a second (partial / other item group) challan for the same PMR that day was
            // treated as a duplicate and never reached PACT. Built from the challan's content,
            // so a retry of the same challan after a network drop still dedupes.
            val canon = lines.map { (code, _, bq) -> "${code.trim().uppercase()}|${bq.first.trim().uppercase()}|${"%.3f".format(java.util.Locale.ROOT, bq.second)}" }
                .sorted().joinToString(";")
            val digest = java.security.MessageDigest.getInstance("SHA-256")
                .digest("$pmrNo#$date#$itemGroup#$canon".toByteArray())
                .joinToString("") { "%02x".format(it) }.take(16)
            val body = JSONObject()
                .put("issueDate", date).put("pmrNo", pmrNo).put("jobName", jobName)
                .put("bomName", bomName).put("itemGroup", itemGroup).put("createdBy", createdBy)
                .put("lines", arr)
                .put("dedupeKey", "$pmrNo#$date#$itemGroup#$digest")
            val req = Request.Builder().url("https://opsdashboard.sukhnafoods.com/api/stock-issue-inbox")
                .post(body.toString().toRequestBody("application/json".toMediaType())).build()
            http.newCall(req).execute().use { resp ->
                val res = JSONObject(resp.body?.string().orEmpty())
                val ok = res.optBoolean("ok", false)
                if (ok && resp.isSuccessful && trackTitle != null && res.optLong("id", 0L) > 0L)
                    PactJobTracker.track(res.optLong("id"), trackTitle)
                if (!resp.isSuccessful || !ok) "Queue failed (${resp.code})" else null
            }
        }.getOrElse { "Queue failed: ${it.message}" }
    }

    /** PMRs already fully issued (pending = 0) for a production date. */
    suspend fun submittedPmrs(date: String): List<StockPmr> = withContext(Dispatchers.IO) {
        val rows = loadPfRows(force = false) ?: return@withContext emptyList()
        ProcessFlow.transform(rows, date, submitted = true)
    }

    /** EVERY PMR of a production date, pending and fully issued alike (the department summary). */
    suspend fun allPmrs(date: String): List<StockPmr> = withContext(Dispatchers.IO) {
        val rows = loadPfRows(force = false) ?: return@withContext emptyList()
        ProcessFlow.transform(rows, date, submitted = false) + ProcessFlow.transform(rows, date, submitted = true)
    }

    /** Production date → material codes requested that day (see [ProcessFlow.requestCodesByDate]). */
    suspend fun requestCodesByDate(force: Boolean = false): Map<String, Set<String>> = withContext(Dispatchers.IO) {
        val rows = loadPfRows(force) ?: return@withContext emptyMap()
        ProcessFlow.requestCodesByDate(rows)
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

    /**
     * How much of a material this PMR has ALREADY gone out on a challan from this device.
     * Partial posting makes this essential: the PMR feed only learns of an issue once PACT has
     * processed it, so without this the same lines would look owed again and be issued twice.
     */
    fun postedQty(pmrNo: String?, materialCode: String): Double {
        if (pmrNo == null) return 0.0
        return entries.filter { it.kind == StockEntryKind.ISSUE && it.pmrNo == pmrNo }
            .flatMap { it.lines }
            .filter { it.materialCode == materialCode }
            .sumOf { it.qty }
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
        // A batch may be issued over SEVERAL challans (issue what is scanned, come back for the rest),
        // so ISSUE entries accumulate. WIP is a single punch per batch and still replaces.
        if (kind != StockEntryKind.ISSUE) {
            entries.removeAll { it.kind == kind && it.bomCode == bomCode && it.batchNo == batchNo }
        }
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
