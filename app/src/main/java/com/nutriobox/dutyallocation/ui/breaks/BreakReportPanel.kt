package com.nutriobox.dutyallocation.ui.breaks

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nutriobox.dutyallocation.data.breaks.BreakRecord
import com.nutriobox.dutyallocation.ui.theme.Fresh
import com.nutriobox.dutyallocation.ui.theme.NumberStyle
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

private val DateFmt = DateTimeFormatter.ofPattern("d MMM", Locale.US)
private val DateFmtFull = DateTimeFormatter.ofPattern("EEE, d MMM yyyy", Locale.US)

private enum class DevFilter { MEAL_OVER, WASHROOM_OVER, MISSED }

// Fixed column widths (dp) for the horizontally scrollable table.
private const val W_WHEN = 116
private const val W_NAME = 140
private const val W_DEPT = 150
private const val W_TYPE = 92
private const val W_START = 82
private const val W_END = 82
private const val W_TOTAL = 74
private const val W_ALLOC = 84
private const val W_DEV = 96
private const val W_MIS = 84

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BreakReportPanel(viewModel: BreakViewModel) {
    val records by viewModel.reportRecords.collectAsStateWithLifecycle()
    val date by viewModel.reportDate.collectAsStateWithLifecycle()
    var filter by remember { mutableStateOf<DevFilter?>(null) }
    var showPicker by remember { mutableStateOf(false) }
    val today = LocalDate.now()

    // Download the full day's report as a CSV via the system file picker.
    val context = LocalContext.current
    val recordsLatest by rememberUpdatedState(records)
    val dateLatest by rememberUpdatedState(date)
    val savePdf = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri != null) {
            val ok = runCatching {
                context.contentResolver.openOutputStream(uri)?.use { writeBreakReportPdf(recordsLatest, dateLatest, it) }
            }.isSuccess
            Toast.makeText(context, if (ok) "Report downloaded" else "Couldn't save report", Toast.LENGTH_SHORT).show()
        }
    }

    val mealOver = records.count { !it.type.isWashroom && it.deviationMins > 0 }
    val washroomOver = records.count { it.type.isWashroom && it.deviationMins > 0 }
    val missed = records.count { it.mispunch }

    val filtered = when (filter) {
        DevFilter.MEAL_OVER -> records.filter { !it.type.isWashroom && it.deviationMins > 0 }
        DevFilter.WASHROOM_OVER -> records.filter { it.type.isWashroom && it.deviationMins > 0 }
        DevFilter.MISSED -> records.filter { it.mispunch }
        null -> records
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        // Date filter: ◀  date  ▶  (tap date for calendar) + Today
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            IconButton(onClick = { viewModel.setReportDate(date.minusDays(1)) }) {
                Icon(Icons.Filled.KeyboardArrowLeft, contentDescription = "Previous day")
            }
            OutlinedButton(onClick = { showPicker = true }) {
                Text(date.format(DateFmtFull), style = MaterialTheme.typography.titleSmall)
            }
            IconButton(
                onClick = { if (date.isBefore(today)) viewModel.setReportDate(date.plusDays(1)) },
                enabled = date.isBefore(today)
            ) {
                Icon(Icons.Filled.KeyboardArrowRight, contentDescription = "Next day")
            }
            Spacer(Modifier.weight(1f))
            if (date != today) {
                TextButton(onClick = { viewModel.setReportDate(today) }) { Text("Today") }
            }
        }
        Spacer(Modifier.height(10.dp))

        // The three deviations — tap one to filter the table below.
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            DevTile("Meal over-limit", mealOver, filter == DevFilter.MEAL_OVER, Modifier.weight(1f)) {
                filter = if (filter == DevFilter.MEAL_OVER) null else DevFilter.MEAL_OVER
            }
            DevTile("Washroom over-limit", washroomOver, filter == DevFilter.WASHROOM_OVER, Modifier.weight(1f)) {
                filter = if (filter == DevFilter.WASHROOM_OVER) null else DevFilter.WASHROOM_OVER
            }
            DevTile("Missed punch", missed, filter == DevFilter.MISSED, Modifier.weight(1f)) {
                filter = if (filter == DevFilter.MISSED) null else DevFilter.MISSED
            }
        }
        Spacer(Modifier.height(10.dp))

        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(
                when (filter) {
                    DevFilter.MEAL_OVER -> "Meal breaks over the limit"
                    DevFilter.WASHROOM_OVER -> "Washroom breaks over the limit"
                    DevFilter.MISSED -> "Missed punches"
                    null -> "All breaks"
                } + "  ·  ${filtered.size}",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            // Always exports the full day's report (all rows), not just the filtered view.
            TextButton(
                onClick = { savePdf.launch("break-report-$dateLatest.pdf") },
                enabled = records.isNotEmpty()
            ) { Text("Download") }
        }
        Spacer(Modifier.height(8.dp))

        if (filtered.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                Text(
                    "No records for this day.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 24.dp)
                )
            }
        } else {
            val hScroll = rememberScrollState()
            val vScroll = rememberScrollState()
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(vScroll)
                    .horizontalScroll(hScroll)
            ) {
                HeaderRow()
                // On screen: latest break on top. The downloaded PDF keeps normal
                // chronological order (it uses the unreversed records).
                filtered.asReversed().forEachIndexed { i, r -> RecordRow(r, zebra = i % 2 == 1) }
            }
        }
    }

    if (showPicker) {
        val state = rememberDatePickerState(
            initialSelectedDateMillis = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        )
        DatePickerDialog(
            onDismissRequest = { showPicker = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let {
                        viewModel.setReportDate(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate())
                    }
                    showPicker = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { showPicker = false }) { Text("Cancel") } }
        ) { DatePicker(state = state) }
    }
}

@Composable
private fun DevTile(label: String, value: Int, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val accent = MaterialTheme.colorScheme.error
    Column(
        modifier = modifier
            .background(
                if (selected) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surface,
                RoundedCornerShape(14.dp)
            )
            .let {
                if (selected) it.border(BorderStroke(2.dp, accent), RoundedCornerShape(14.dp)) else it
            }
            .clickable(onClick = onClick)
            .padding(14.dp)
    ) {
        Text(value.toString(), style = NumberStyle.copy(fontSize = 26.sp), color = if (value > 0) accent else MaterialTheme.colorScheme.onBackground)
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun HeaderRow() {
    Row(
        modifier = Modifier
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .height(44.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        HeaderCell("Date & Time", W_WHEN)
        HeaderCell("Name", W_NAME)
        HeaderCell("Department", W_DEPT)
        HeaderCell("Break", W_TYPE)
        HeaderCell("Start", W_START)
        HeaderCell("End", W_END)
        HeaderCell("Total", W_TOTAL)
        HeaderCell("Allocated", W_ALLOC)
        HeaderCell("Deviation", W_DEV)
        HeaderCell("Mispunch", W_MIS)
    }
}

@Composable
private fun RecordRow(r: BreakRecord, zebra: Boolean) {
    val devColor = when {
        r.deviationMins > 0 -> MaterialTheme.colorScheme.error
        r.deviationMins < 0 -> Fresh
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Row(
        modifier = Modifier
            .background(if (zebra) MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f) else Color.Transparent)
            .height(52.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Cell(W_WHEN) {
            Column {
                Text(r.date.format(DateFmt), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                Text(r.punchTime.clock(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        TextCell(r.name, W_NAME, weight = FontWeight.Medium)
        TextCell(r.department, W_DEPT)
        TextCell(r.type.label, W_TYPE)
        TextCell(r.start.clock(), W_START)
        Cell(W_END) {
            Column {
                Text(r.end.clock(), style = MaterialTheme.typography.bodySmall)
                if (r.systemClosed) {
                    Text("system", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
        TextCell(minutesLabel(r.totalMins), W_TOTAL)
        TextCell(minutesLabel(r.allocatedMins), W_ALLOC)
        Cell(W_DEV) {
            Text(deviationLabel(r.deviationMins), style = MaterialTheme.typography.bodySmall, color = devColor, fontWeight = FontWeight.SemiBold)
        }
        Cell(W_MIS) {
            if (r.mispunch) {
                Box(
                    modifier = Modifier
                        .background(MaterialTheme.colorScheme.errorContainer, RoundedCornerShape(50))
                        .padding(horizontal = 10.dp, vertical = 3.dp)
                ) {
                    Text("Yes", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onErrorContainer, fontWeight = FontWeight.Bold)
                }
            } else {
                Text("No", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun HeaderCell(text: String, width: Int) {
    Box(modifier = Modifier.width(width.dp).padding(horizontal = 10.dp)) {
        Text(
            text,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun Cell(width: Int, content: @Composable () -> Unit) {
    Box(modifier = Modifier.width(width.dp).padding(horizontal = 10.dp), contentAlignment = Alignment.CenterStart) {
        content()
    }
}

@Composable
private fun TextCell(text: String, width: Int, weight: FontWeight = FontWeight.Normal) {
    Cell(width) {
        Text(text, style = MaterialTheme.typography.bodySmall, fontWeight = weight)
    }
}
