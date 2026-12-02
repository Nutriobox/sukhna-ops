package com.nutriobox.dutyallocation.ui.breaks

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import com.nutriobox.dutyallocation.data.breaks.BreakRecord
import java.io.OutputStream
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private val PdfTime = DateTimeFormatter.ofPattern("HH:mm:ss")
private val PdfDateFull = DateTimeFormatter.ofPattern("EEE, d MMM yyyy")

private class Col(val title: String, val w: Float)

/** Renders the break report to a PDF (A4 landscape, paginated) and writes it to [out]. */
fun writeBreakReportPdf(records: List<BreakRecord>, date: LocalDate, out: OutputStream) {
    val pageW = 842
    val pageH = 595 // A4 landscape, points
    val left = 24f
    val right = pageW - 24f
    val top = 42f
    val bottom = pageH - 28f
    val rowH = 16f

    val titlePaint = Paint().apply { textSize = 16f; isFakeBoldText = true; isAntiAlias = true }
    val subPaint = Paint().apply { textSize = 10f; color = 0xFF666666.toInt(); isAntiAlias = true }
    val headerPaint = Paint().apply { textSize = 9f; isFakeBoldText = true; isAntiAlias = true }
    val cellPaint = Paint().apply { textSize = 9f; isAntiAlias = true }
    val cellRed = Paint().apply { textSize = 9f; color = 0xFFC0392B.toInt(); isAntiAlias = true }
    val linePaint = Paint().apply { color = 0xFFDDDDDD.toInt(); strokeWidth = 0.5f }
    val footPaint = Paint().apply { textSize = 8f; color = 0xFF999999.toInt(); isAntiAlias = true }

    val cols = listOf(
        Col("Time", 56f), Col("Name", 130f), Col("Department", 128f), Col("Break", 68f),
        Col("Start", 52f), Col("End", 52f), Col("Total", 46f), Col("Allocated", 56f),
        Col("Deviation", 60f), Col("Flags", 86f)
    )
    val devIndex = 8
    val xs = FloatArray(cols.size)
    var cx = left
    for (i in cols.indices) { xs[i] = cx; cx += cols[i].w }

    fun ellipsize(s: String, p: Paint, w: Float): String {
        if (p.measureText(s) <= w - 4f) return s
        var t = s
        while (t.isNotEmpty() && p.measureText("$t…") > w - 4f) t = t.dropLast(1)
        return "$t…"
    }

    val doc = PdfDocument()
    var pageNum = 0
    var page: PdfDocument.Page? = null
    var canvas: Canvas? = null
    var y = 0f

    fun startPage() {
        pageNum++
        val info = PdfDocument.PageInfo.Builder(pageW, pageH, pageNum).create()
        page = doc.startPage(info)
        canvas = page!!.canvas
        canvas!!.drawText("Break Report", left, top, titlePaint)
        canvas!!.drawText("${date.format(PdfDateFull)}   ·   ${records.size} breaks", left, top + 15f, subPaint)
        y = top + 34f
        for (i in cols.indices) canvas!!.drawText(cols[i].title, xs[i], y, headerPaint)
        y += 5f
        canvas!!.drawLine(left, y, right, y, linePaint)
        y += rowH
    }

    fun finishPage() {
        page?.let {
            canvas!!.drawText("Page $pageNum", right - 50f, bottom + 18f, footPaint)
            doc.finishPage(it)
        }
    }

    startPage()
    for (r in records) {
        if (y > bottom) { finishPage(); startPage() }
        val flags = buildString {
            if (r.mispunch) append("Mispunch")
            if (r.systemClosed) { if (isNotEmpty()) append(", "); append("System") }
        }.ifEmpty { "—" }
        val dev = if (r.deviationMins > 0) "+${r.deviationMins}m" else "${r.deviationMins}m"
        val values = listOf(
            r.punchTime.format(PdfTime), r.name, r.department, r.type.label,
            r.start.format(PdfTime), r.end.format(PdfTime),
            "${r.totalMins}m", "${r.allocatedMins}m", dev, flags
        )
        for (i in cols.indices) {
            val p = if (i == devIndex && r.deviationMins > 0) cellRed else cellPaint
            canvas!!.drawText(ellipsize(values[i], p, cols[i].w), xs[i], y, p)
        }
        y += rowH
    }
    finishPage()
    doc.writeTo(out)
    doc.close()
}
