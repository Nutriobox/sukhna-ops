package com.nutriobox.dutyallocation.data.stock

/**
 * Transforms the PACT "Process Flow Report" feed (served at /api/costing/pf as an
 * array-of-arrays, same pipeline as the BOM feed) into pending PMRs for a production date.
 *
 * Each feed row is one material line of a PMR:
 *   JOB · Production Date · Batch Allocation · Product Code · Product Name · Warehouse ·
 *   Request No (= PMR no) · Request Unit · Request Qty · Issue No · Issue Units · Issue Qty · …
 *
 * A material row counts when it has a Request No and a Request Qty > 0. Rows are grouped by
 * Request No into one PMR; a PMR is "pending" if any item still has Request Qty > Issue Qty.
 */
object ProcessFlow {

    private fun norm(s: Any?): String = (s?.toString() ?: "").lowercase().replace(Regex("[^a-z0-9]"), "")
    private fun num(s: Any?): Double {
        val n = (s?.toString() ?: "").replace(Regex("[,₹%\\s]"), "").toDoubleOrNull()
        return if (n != null && n.isFinite()) n else 0.0
    }
    private fun str(s: Any?): String = (s?.toString() ?: "").trim()
    private fun datePart(s: Any?): String = str(s).take(10) // "2026-11-21T00:00:00" -> "2026-11-21"

    /**
     * Production date → material codes requested on a PMR that day. The department summary uses it
     * to find the latest date a department (item group) has anything to issue, without building
     * every day's PMRs.
     */
    fun requestCodesByDate(rows: List<List<Any?>>): Map<String, Set<String>> {
        if (rows.isEmpty()) return emptyMap()
        val header = rows[0]
        fun col(name: String): Int = header.indexOfFirst { norm(it) == norm(name) }
        val cDate = col("Production Date"); val cReqNo = col("Request No"); val cReqQty = col("Request Qty"); val cCode = col("Product Code")
        if (cDate < 0 || cReqNo < 0 || cCode < 0) return emptyMap()
        val out = HashMap<String, MutableSet<String>>()
        for (idx in 1 until rows.size) {
            val r = rows[idx]
            fun get(i: Int): Any? = if (i in r.indices) r[i] else ""
            if (str(get(cReqNo)).isEmpty() || (cReqQty >= 0 && num(get(cReqQty)) <= 0)) continue
            val d = datePart(get(cDate)); val code = str(get(cCode))
            if (d.length == 10 && code.isNotEmpty()) out.getOrPut(d) { HashSet() }.add(code)
        }
        return out
    }

    /** [submitted] = true returns PMRs already fully issued (pending 0); false returns the still-pending ones. */
    fun transform(rows: List<List<Any?>>, date: String, submitted: Boolean = false): List<StockPmr> {
        if (rows.isEmpty()) return emptyList()
        val header = rows[0]
        fun col(vararg names: String): Int {
            val want = names.map { norm(it) }
            for (i in header.indices) if (norm(header[i]) in want) return i
            return -1
        }
        val cJob = col("JOB"); val cDate = col("Production Date"); val cBatch = col("Batch Allocation")
        val cCode = col("Product Code"); val cName = col("Product Name")
        val cReqNo = col("Request No"); val cReqUnit = col("Request Unit"); val cReqQty = col("Request Qty")
        val cIssueQty = col("Issue Qty")
        if (cReqNo < 0 || cDate < 0) return emptyList()
        fun get(r: List<Any?>, i: Int): Any? = if (i in r.indices && i >= 0) r[i] else ""

        // group material lines by PMR (Request No) for the selected production date
        data class Agg(val pmrNo: String, val job: String, val batchNo: Int, val date: String, val items: MutableList<StockPmrItem>)
        val byPmr = LinkedHashMap<String, Agg>()
        for (idx in 1 until rows.size) {
            val r = rows[idx]
            if (datePart(get(r, cDate)) != date) continue
            val reqNoRaw = str(get(r, cReqNo))
            if (reqNoRaw.isEmpty()) continue                       // not a request (issue / FG) line
            val reqQty = num(get(r, cReqQty))
            if (reqQty <= 0) continue
            val code = str(get(r, cCode))
            if (code.isEmpty()) continue
            val pmrNo = reqNoRaw.removePrefix("PMR-").removePrefix("PMR ")
            val batchNo = Regex("(\\d+)").find(str(get(r, cBatch)))?.value?.toIntOrNull() ?: 1
            val key = reqNoRaw
            val agg = byPmr.getOrPut(key) {
                Agg(pmrNo, str(get(r, cJob)), batchNo, datePart(get(r, cDate)), mutableListOf())
            }
            // Merge duplicate material lines (the same raw material can appear across recipe
            // stages) into one row — a material code is unique within a PMR, so the issue table
            // keys cleanly and shows one PMR qty / scanned / pending line per material.
            val existing = agg.items.indexOfFirst { it.materialCode == code }
            if (existing >= 0) {
                val cur = agg.items[existing]
                agg.items[existing] = cur.copy(
                    pmrQty = cur.pmrQty + reqQty,
                    issuedQty = cur.issuedQty + num(get(r, cIssueQty)),
                )
            } else {
                agg.items.add(
                    StockPmrItem(
                        materialCode = code,
                        materialName = str(get(r, cName)),
                        uom = str(get(r, cReqUnit)).ifEmpty { "Gms" },
                        pmrQty = reqQty,
                        issuedQty = num(get(r, cIssueQty)),
                    )
                )
            }
        }

        return byPmr.values
            // Split by issue state: pending = some raw material still owed; submitted = all issued.
            .filter { agg -> StockCore.pmrIsSubmitted(agg.items) == submitted }
            .map { agg ->
                StockPmr(
                    pmrNo = agg.pmrNo,
                    jobName = agg.job,
                    bomCode = agg.job,            // JOB string is a stable per-job key (batch codes fetch by materialCode)
                    bomName = agg.job.replace(Regex(" \\d{2}-\\d{2}-\\d{4}.*$"), "").trim().ifEmpty { agg.job },
                    batchNo = agg.batchNo,
                    productionDate = agg.date,
                    items = agg.items,
                )
            }
            .sortedWith(compareBy({ it.jobName }, { it.batchNo }))
    }
}
