package com.nutriobox.dutyallocation.ui.outlet

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import com.nutriobox.dutyallocation.data.outlet.OutletAttendanceRow
import java.io.OutputStream
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val HM = DateTimeFormatter.ofPattern("HH:mm")
private val DateFull = DateTimeFormatter.ofPattern("EEE, d MMM yyyy", Locale.US)
private val DateCol = DateTimeFormatter.ofPattern("EEE dd-MMM", Locale.US)

private class Col(val title: String, val w: Float)

private fun hhmm(mins: Int) = "%d:%02d".format(mins / 60, mins % 60)

/**
 * Outlet attendance for a date range as a paginated A4-landscape PDF.
 * Day-wise rows in date order (night-shift outs marked "+1"), then a per-staff summary.
 */
fun writeOutletReportPdf(outlet: String, from: LocalDate, to: LocalDate, rows: List<OutletAttendanceRow>, out: OutputStream) {
    val pageW = 842; val pageH = 595
    val left = 24f; val right = pageW - 24f; val top = 42f; val bottom = pageH - 28f; val rowH = 17f

    val title = Paint().apply { textSize = 16f; isFakeBoldText = true; isAntiAlias = true }
    val sub = Paint().apply { textSize = 10f; color = 0xFF666666.toInt(); isAntiAlias = true }
    val hdr = Paint().apply { textSize = 10f; isFakeBoldText = true; isAntiAlias = true }
    val cell = Paint().apply { textSize = 10f; isAntiAlias = true }
    val red = Paint().apply { textSize = 10f; color = 0xFFC62828.toInt(); isAntiAlias = true }
    val green = Paint().apply { textSize = 10f; color = 0xFF2E7D32.toInt(); isAntiAlias = true }
    val line = Paint().apply { color = 0xFFDDDDDD.toInt(); strokeWidth = 0.5f }

    val rangeText = if (from == to) from.format(DateFull) else "${from.format(DateFull)}  to  ${to.format(DateFull)}"
    val staff = rows.map { it.biometricId }.distinct().size
    val lateTotal = rows.count { it.late }

    val doc = PdfDocument(); var pageNum = 0
    var page: PdfDocument.Page? = null; var canvas: Canvas? = null; var y = 0f
    var cols: List<Col> = emptyList(); var xs = FloatArray(0)

    fun setCols(c: List<Col>) {
        cols = c; xs = FloatArray(c.size); var cx = left
        for (i in c.indices) { xs[i] = cx; cx += c[i].w }
    }
    fun startPage(heading: String) {
        pageNum++
        page = doc.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, pageNum).create())
        canvas = page!!.canvas
        canvas!!.drawText("Outlet Attendance — $outlet   ($heading)", left, top, title)
        canvas!!.drawText("$rangeText   ·   $staff staff · ${rows.size} present days · $lateTotal late", left, top + 15f, sub)
        canvas!!.drawText("Page $pageNum", right - 50f, top + 15f, sub)
        y = top + 34f
        for (i in cols.indices) canvas!!.drawText(cols[i].title, xs[i], y, hdr)
        y += 5f; canvas!!.drawLine(left, y, right, y, line); y += rowH
    }

    // ---- 1. Day-wise detail ----
    setCols(listOf(
        Col("Date", 95f), Col("Name", 190f), Col("ID", 80f), Col("In", 60f), Col("Out", 80f),
        Col("Hours", 60f), Col("Late", 60f), Col("Status", 110f)
    ))
    startPage("Day-wise")
    val detail = rows.sortedWith(compareBy<OutletAttendanceRow> { it.date }.thenBy { it.arrival?.toSecondOfDay() ?: 0 })
    var lastDate: LocalDate? = null
    for (r in detail) {
        if (y > bottom) { doc.finishPage(page); startPage("Day-wise"); lastDate = null }
        if (lastDate != null && r.date != lastDate) { canvas!!.drawLine(left, y - rowH + 5f, right, y - rowH + 5f, line) }
        val outText = when {
            r.ongoing -> "in"
            r.present -> "—"
            else -> (r.departure?.format(HM) ?: "—") + if (r.departureNextDay) " (+1)" else ""
        }
        val status = when { r.ongoing -> "Still in"; r.present -> "No out punch"; else -> "Present" }
        canvas!!.drawText(if (r.date != lastDate) r.date.format(DateCol) else "", xs[0], y, cell)
        canvas!!.drawText(r.name, xs[1], y, cell)
        canvas!!.drawText(r.biometricId, xs[2], y, sub)
        canvas!!.drawText(r.arrival?.format(HM) ?: "—", xs[3], y, if (r.late) red else cell)
        canvas!!.drawText(outText, xs[4], y, if (r.ongoing) green else cell)
        canvas!!.drawText(hhmm(r.totalMins), xs[5], y, cell)
        canvas!!.drawText(if (r.late) "Late" else "", xs[6], y, red)
        canvas!!.drawText(status, xs[7], y, when { r.ongoing -> green; r.present -> red; else -> cell })
        lastDate = r.date
        y += rowH
    }
    doc.finishPage(page)

    // ---- 2. Per-staff summary ----
    setCols(listOf(
        Col("Name", 220f), Col("ID", 90f), Col("Days present", 100f), Col("Late days", 90f),
        Col("No out punch", 100f), Col("Total hours", 100f), Col("Avg / day", 90f)
    ))
    startPage("Summary")
    val byStaff = rows.groupBy { it.biometricId }.values.sortedBy { it.first().name.lowercase() }
    for (list in byStaff) {
        if (y > bottom) { doc.finishPage(page); startPage("Summary") }
        val days = list.map { it.date }.distinct().size
        val total = list.sumOf { it.totalMins }
        canvas!!.drawText(list.first().name, xs[0], y, cell)
        canvas!!.drawText(list.first().biometricId, xs[1], y, sub)
        canvas!!.drawText("$days", xs[2], y, cell)
        canvas!!.drawText("${list.count { it.late }}", xs[3], y, if (list.any { it.late }) red else cell)
        canvas!!.drawText("${list.count { it.present && !it.ongoing }}", xs[4], y, cell)
        canvas!!.drawText(hhmm(total), xs[5], y, cell)
        canvas!!.drawText(hhmm(if (days > 0) total / days else 0), xs[6], y, cell)
        y += rowH
    }
    doc.finishPage(page); doc.writeTo(out); doc.close()
}
