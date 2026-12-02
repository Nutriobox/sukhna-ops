package com.nutriobox.dutyallocation.data.stock

/**
 * Builds Sukhna Production Tracking rows from the PACT "Process Flow Report" feed
 * (served at /api/costing/pf, the same array-of-arrays pipeline as the Stock Issue feed).
 *
 * Each feed row is one line of a job. A job's rows share the JOB string and Production Date:
 *   - raw-material **request** lines carry Request No + Request Qty  → stage-1 input
 *   - **FG** rows carry FG No + FG Qty                               → ideal / produced
 *
 * Per job, for the chosen production date:
 *   stage1Input = Σ Request Qty, ideal = Σ FG Qty, pending = ideal − produced (0 for now).
 */
object ProductionFlow {

    private fun norm(s: Any?): String = (s?.toString() ?: "").lowercase().replace(Regex("[^a-z0-9]"), "")
    private fun num(s: Any?): Double {
        val n = (s?.toString() ?: "").replace(Regex("[,₹%\\s]"), "").toDoubleOrNull()
        return if (n != null && n.isFinite()) n else 0.0
    }
    private fun str(s: Any?): String = (s?.toString() ?: "").trim()
    private fun datePart(s: Any?): String = str(s).take(10)
    private fun r3(x: Double): Double = Math.round(x * 1000.0) / 1000.0

    fun transform(rows: List<List<Any?>>, date: String): List<ProductionRow> {
        if (rows.isEmpty()) return emptyList()
        val header = rows[0]
        fun col(vararg names: String): Int {
            val want = names.map { norm(it) }
            for (i in header.indices) if (norm(header[i]) in want) return i
            return -1
        }
        val cJob = col("JOB"); val cDate = col("Production Date"); val cName = col("Product Name")
        val cReqNo = col("Request No"); val cReqUnit = col("Request Unit"); val cReqQty = col("Request Qty")
        val cFgNo = col("FG No"); val cFgUnit = col("FG Units"); val cFgQty = col("FG Qty")
        if (cJob < 0 || cDate < 0) return emptyList()
        fun get(r: List<Any?>, i: Int): Any? = if (i in r.indices && i >= 0) r[i] else ""

        data class Agg(
            var job: String, var productName: String, var date: String,
            var stage1: Double, var stage1Unit: String, var ideal: Double, var idealUnit: String,
        )
        val byJob = LinkedHashMap<String, Agg>()
        for (idx in 1 until rows.size) {
            val r = rows[idx]
            if (datePart(get(r, cDate)) != date) continue
            val job = str(get(r, cJob))
            if (job.isEmpty()) continue
            val agg = byJob.getOrPut(job) {
                Agg(job, "", datePart(get(r, cDate)), 0.0, "", 0.0, "")
            }
            // Stage-1 input: a raw-material request line.
            val reqNo = str(get(r, cReqNo))
            val reqQty = num(get(r, cReqQty))
            if (reqNo.isNotEmpty() && reqQty > 0) {
                agg.stage1 += reqQty
                if (agg.stage1Unit.isEmpty()) agg.stage1Unit = str(get(r, cReqUnit)).ifEmpty { "Gms" }
            }
            // Ideal / produced: a finished-goods row.
            val fgNo = str(get(r, cFgNo))
            val fgQty = num(get(r, cFgQty))
            if ((fgNo.isNotEmpty() || fgQty > 0)) {
                agg.ideal += fgQty
                if (agg.idealUnit.isEmpty()) agg.idealUnit = str(get(r, cFgUnit)).ifEmpty { "Pcs" }
                val fgName = str(get(r, cName))
                if (agg.productName.isEmpty() && fgName.isNotEmpty()) agg.productName = fgName
            }
        }

        return byJob.values
            .filter { it.stage1 > 0 || it.ideal > 0 }
            .map { a ->
                // Live WIP punch would feed "produced"; until then pending is 0 by definition.
                val produced = a.ideal
                ProductionRow(
                    job = a.job,
                    productName = a.productName.ifEmpty { a.job.replace(Regex(" \\d{2}-\\d{2}-\\d{4}.*$"), "").trim() },
                    productionDate = a.date,
                    stage1Input = r3(a.stage1),
                    stage1Unit = a.stage1Unit.ifEmpty { "Gms" },
                    ideal = r3(a.ideal),
                    idealUnit = a.idealUnit.ifEmpty { "Pcs" },
                    pending = r3(a.ideal - produced),
                )
            }
            .sortedBy { it.productName.ifEmpty { it.job } }
    }
}
