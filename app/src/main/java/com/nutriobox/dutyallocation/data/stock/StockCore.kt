package com.nutriobox.dutyallocation.data.stock

import java.time.LocalDate

/** Pure Stock Issue logic, ported from app/src/stock-core.ts (kept behaviour-identical). */
object StockCore {

    const val EXPIRY_MARGIN_DAYS = 1

    val DEFAULT_CONFIG = ValidationConfig()

    private fun r3(x: Double): Double = Math.round(x * 1000.0) / 1000.0

    fun today(): String = LocalDate.now().toString()

    fun addDays(iso: String, d: Int): String = LocalDate.parse(iso).plusDays(d.toLong()).toString()

    fun isNearExpiry(expiry: String, todayIso: String, days: Int): Boolean {
        if (expiry.isBlank()) return false
        return expiry < addDays(todayIso, days)
    }

    fun effectiveRules(cfg: ValidationConfig) = EffectiveRules(
        fifo = cfg.masterOn && cfg.enforceFifo,
        nearExpiry = cfg.masterOn && cfg.blockNearExpiry,
        days = maxOf(0, cfg.nearExpiryDays),
    )

    private fun scannedFor(scans: List<ScanEntry>, materialCode: String): Double =
        scans.filter { it.materialCode == materialCode }.sumOf { it.qty }

    private fun lastScanFor(scans: List<ScanEntry>, materialCode: String): Long =
        scans.filter { it.materialCode == materialCode }.maxOfOrNull { it.at } ?: 0L

    fun issueLineViews(items: List<StockPmrItem>, scans: List<ScanEntry>): List<IssueLineView> =
        items.map { it ->
            val scanned = r3(it.issuedQty + scannedFor(scans, it.materialCode))
            IssueLineView(
                materialCode = it.materialCode,
                materialName = it.materialName,
                uom = it.uom,
                pmrQty = it.pmrQty,
                scannedQty = scanned,
                pendingQty = r3(it.pmrQty - scanned),
                lastScanAt = lastScanFor(scans, it.materialCode),
            )
        }

    /** Pending rows first, most-recently-scanned on top, fully-issued rows at the bottom. */
    fun reorderIssueLines(views: List<IssueLineView>): List<IssueLineView> =
        views.sortedWith(
            compareBy<IssueLineView> { if (it.pendingQty <= 0) 1 else 0 }
                .thenByDescending { it.lastScanAt }
                .thenBy { it.materialName }
        )

    fun canPostIssue(views: List<IssueLineView>): Boolean =
        views.isNotEmpty() && views.all { it.pendingQty <= 0 }

    /**
     * PACT Item Group for a product, derived from its product-master Inventory Category.
     * ASSUMED mapping — confirm and edit here. Anything unset ("-") falls back to Dry Store.
     */
    fun itemGroupFor(category: String?): String = when (category?.trim()) {
        "Finished Goods" -> "Cold Store"
        else -> "Dry Store"
    }

    /** A WIP / finished-good OUTPUT line (code WP…/FG…) — produced, not issued, so never shown
     *  in the issue table and never counted toward a PMR's pending quantity. */
    fun isOutputLine(item: StockPmrItem): Boolean {
        val c = item.materialCode.trim().uppercase()
        val n = item.materialName.uppercase()
        // WIP is identified by name (its codes are numeric or WN…), plus any WP/FG/WN prefix.
        return n.contains("WIP") || c.startsWith("WP") || c.startsWith("FG") || c.startsWith("WN")
    }

    /**
     * A scanned label. The printed codes carry three parts joined by "_":
     * material code, batch code, quantity — e.g. "SF0050_SD0015/03122601_200".
     * A bare batch code is still accepted, so older labels keep working.
     */
    data class ScannedLabel(val materialCode: String, val batchCode: String, val qty: Double?)

    fun parseLabel(raw: String): ScannedLabel {
        val t = raw.trim().uppercase()
        val parts = t.split("_")
        if (parts.size >= 3) {
            val qty = parts.last().toDoubleOrNull()
            // The batch is everything between the code and the trailing quantity (it may hold "_").
            val batch = parts.subList(1, if (qty != null) parts.size - 1 else parts.size).joinToString("_")
            if (batch.isNotBlank()) return ScannedLabel(parts[0], batch, qty)
        }
        return ScannedLabel("", t, null)
    }

    /** Water comes from the tap, not from a store: it is on the BOM but is never issued against a
     *  challan, so it never belongs in the issue table. Matches "Water", "Water.", "RO Water",
     *  "Chilled Water" — but not "Watermelon", which merely starts with the word. */
    fun isWaterLine(item: StockPmrItem): Boolean {
        val n = item.materialName.uppercase().filter { it.isLetter() }
        return n == "WATER" || n.endsWith("WATER")
    }

    /** The real issuable (raw/packaging) lines of a PMR — everything except WIP / finished-good
     *  output and water. */
    fun issuableItems(items: List<StockPmrItem>): List<StockPmrItem> =
        items.filter { !isOutputLine(it) && !isWaterLine(it) }

    /** Submitted = every issuable line is fully issued (pending 0). Pending = anything still owed. */
    fun pmrIsSubmitted(items: List<StockPmrItem>): Boolean {
        val issuable = issuableItems(items)
        return issuable.isNotEmpty() && issuable.all { it.issuedQty >= it.pmrQty - 1e-6 }
    }

    private fun remainingQty(batch: BatchCode, scans: List<ScanEntry>): Double {
        val used = scans.filter { it.batchCode == batch.batchCode }.sumOf { it.qty }
        return r3(batch.availableQty - used)
    }

    /** Issuable lots for a material, ordered the way the rules want them used (FIFO or FEFO). */
    fun issuableBatches(all: List<BatchCode>, materialCode: String, todayIso: String, cfg: ValidationConfig): List<BatchCode> {
        val eff = effectiveRules(cfg)
        var list = all.filter { it.materialCode == materialCode && it.availableQty > 0 }
        if (eff.nearExpiry) list = list.filter { !isNearExpiry(it.expiry, todayIso, eff.days) }
        return if (eff.fifo)
            list.sortedWith(compareBy({ it.receivedAt }, { it.expiry }))
        else
            list.sortedWith(compareBy({ it.expiry }, { it.receivedAt }))
    }

    /** Under FIFO, the single lot allowed next (earliest with stock left). null if FIFO off. */
    fun nextAllowedBatch(all: List<BatchCode>, materialCode: String, todayIso: String, cfg: ValidationConfig, scans: List<ScanEntry>): String? {
        if (!effectiveRules(cfg).fifo) return null
        return issuableBatches(all, materialCode, todayIso, cfg).firstOrNull { remainingQty(it, scans) > 0 }?.batchCode
    }

    data class Check(val ok: Boolean, val reason: String? = null)

    fun validateIssueScan(batch: BatchCode, all: List<BatchCode>, materialCode: String, todayIso: String, cfg: ValidationConfig, scans: List<ScanEntry>): Check {
        val eff = effectiveRules(cfg)
        if (eff.nearExpiry && isNearExpiry(batch.expiry, todayIso, eff.days))
            return Check(false, "${batch.batchCode} expires ${batch.expiry} — within the ${eff.days}-day limit, so it can't be issued.")
        if (eff.fifo) {
            val allowed = nextAllowedBatch(all, materialCode, todayIso, cfg, scans)
            if (allowed != null && batch.batchCode != allowed)
                return Check(false, "FIFO: issue $allowed first (received earlier).")
        }
        return Check(true)
    }

    fun wipVariance(ideal: Double, punched: Double): Double = r3(punched - ideal)

    fun reportRows(entries: List<StockEntry>, date: String): List<ReportRow> =
        entries.filter { it.date == date }
            .sortedWith(compareBy({ it.jobName }, { it.batchNo }))
            .map { e ->
                val ideal = e.idealWipQty ?: 0.0
                val punched = e.punchedQty ?: if (e.kind == StockEntryKind.ISSUE) e.lines.sumOf { it.qty } else 0.0
                ReportRow(e.jobName, e.batchNo, ideal, punched, r3(ideal - punched), e.challanNo, e.kind)
            }

    /** Fiscal-year challan number like PACT's "26-27/9724". */
    fun formatChallanNo(seq: Int, todayIso: String = today()): String {
        val y = todayIso.substring(0, 4).toInt()
        val m = todayIso.substring(5, 7).toInt()
        val startYear = if (m >= 4) y else y - 1
        val fy = "%02d-%02d".format(startYear % 100, (startYear + 1) % 100)
        return "$fy/%04d".format(seq)
    }
}
