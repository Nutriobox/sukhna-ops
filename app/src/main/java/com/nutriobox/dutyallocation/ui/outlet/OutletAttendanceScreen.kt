package com.nutriobox.dutyallocation.ui.outlet

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import com.nutriobox.dutyallocation.data.outlet.BioDevice
import com.nutriobox.dutyallocation.data.outlet.OutletAttendanceRow
import com.nutriobox.dutyallocation.data.outlet.OutletDevice
import kotlinx.coroutines.delay
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

private val Green = Color(0xFF2E7D32)
private val Hm = DateTimeFormatter.ofPattern("h:mm a", Locale.US)
private val DateFull = DateTimeFormatter.ofPattern("EEE, d MMM yyyy", Locale.US)
private val DateShort = DateTimeFormatter.ofPattern("d MMM yy", Locale.US)
private val DateHead = DateTimeFormatter.ofPattern("EEE, d MMM", Locale.US)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OutletAttendanceScreen(viewModel: OutletViewModel, onBack: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var showDevices by remember { mutableStateOf(false) }
    var showStatus by remember { mutableStateOf(false) }
    // null = closed; false = pick range to view; true = pick range to download.
    var rangePicker by remember { mutableStateOf<Boolean?>(null) }
    val latest by rememberUpdatedState(state)

    // Filters: search by staff name / biometric ID, plus a status filter.
    var query by remember { mutableStateOf("") }
    var statusFilter by remember { mutableStateOf("All") }
    var showSearch by remember { mutableStateOf(false) }
    var showFilters by remember { mutableStateOf(false) }
    val shown = remember(state.rows, query, statusFilter) {
        val q = query.trim()
        state.rows.filter { r ->
            (q.isEmpty() || r.name.contains(q, ignoreCase = true) || r.biometricId.contains(q, ignoreCase = true)) &&
                when (statusFilter) {
                    "Late" -> r.late
                    "On time" -> !r.late
                    "In now" -> r.ongoing
                    "No out punch" -> r.present && !r.ongoing
                    "Night shift" -> r.departureNextDay
                    else -> true
                }
        }
    }
    val latestShown by rememberUpdatedState(shown)

    // Machines' online/offline status refreshes every 15 s.
    LaunchedEffect(Unit) {
        while (true) { delay(15_000); viewModel.loadBioDevices() }
    }

    // Live refresh while viewing today (or yesterday+today).
    LaunchedEffect(state.selectedOutlet, state.from, state.to) {
        while (true) {
            delay(15_000)
            if (latest.to == LocalDate.now() && latest.dayCount <= 2 && latest.selectedOutlet != null && !latest.pendingDownload) {
                viewModel.loadAttendance()
            }
        }
    }

    val savePdf = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri != null) {
            val ok = runCatching {
                context.contentResolver.openOutputStream(uri)?.use {
                    writeOutletReportPdf(latest.selectedOutlet ?: "", latest.from, latest.to, latestShown, it)
                }
            }.isSuccess
            Toast.makeText(context, if (ok) "Report downloaded" else "Couldn't save", Toast.LENGTH_SHORT).show()
        }
    }

    // A download range finished loading -> open the save dialog.
    LaunchedEffect(state.pendingDownload) {
        if (state.pendingDownload) {
            viewModel.downloadHandled()
            val name = if (latest.singleDay) "attendance-${latest.selectedOutlet}-${latest.from}.pdf"
                       else "attendance-${latest.selectedOutlet}-${latest.from}_to_${latest.to}.pdf"
            savePdf.launch(name)
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Outlet Attendance", style = MaterialTheme.typography.titleLarge) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    IconButton(onClick = { showSearch = !showSearch; if (!showSearch) query = "" }) {
                        Icon(if (showSearch) Icons.Filled.Close else Icons.Filled.Search, contentDescription = "Search")
                    }
                    IconButton(onClick = { showFilters = !showFilters }) {
                        Icon(
                            Icons.Filled.FilterList, contentDescription = "Filter",
                            tint = if (statusFilter != "All") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                        )
                    }
                    if (state.isAdmin) {
                        IconButton(onClick = { showDevices = true }) {
                            Icon(Icons.Filled.Settings, contentDescription = "Devices")
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp)) {
            if (state.bioDevices.isNotEmpty()) MachinesBar(state.bioDevices) { showStatus = true }
            if (state.outlets.isEmpty() && !state.loading) {
                NoOutlets(isAdmin = state.isAdmin, onDevices = { showDevices = true })
            } else {
                // Outlet picker + date row
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
                    OutletPicker(state.outlets, state.selectedOutlet, viewModel::selectOutlet)
                    Spacer(Modifier.weight(1f))
                    if (state.selectedOutlet != null) {
                        TextButton(onClick = { rangePicker = true }) { Text("Download") }
                    }
                }
                DateRow(state.from, state.to, viewModel::setDate, viewModel::setRange, onOpenCalendar = { rangePicker = false })
                // Summary
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (state.singleDay) {
                        Stat("In now", shown.count { it.ongoing }, Green, Modifier.weight(1f))
                        Stat("Late", shown.count { it.late }, MaterialTheme.colorScheme.error, Modifier.weight(1f))
                        Stat("Staff", shown.size, MaterialTheme.colorScheme.onBackground, Modifier.weight(1f))
                    } else {
                        Stat("Staff", shown.map { it.biometricId }.distinct().size, MaterialTheme.colorScheme.onBackground, Modifier.weight(1f))
                        Stat("Present days", shown.size, Green, Modifier.weight(1f))
                        Stat("Late", shown.count { it.late }, MaterialTheme.colorScheme.error, Modifier.weight(1f))
                    }
                }
                // Search (opened from the 🔍 icon) + status filter (from the filter icon)
                if (showSearch) {
                    OutlinedTextField(
                        value = query, onValueChange = { query = it }, singleLine = true,
                        placeholder = { Text("Staff name or biometric ID") },
                        leadingIcon = { Icon(Icons.Filled.Search, null) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (showFilters || statusFilter != "All") {
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("All", "Late", "On time", "In now", "No out punch", "Night shift").forEach { f ->
                            FilterChip(selected = statusFilter == f, onClick = { statusFilter = f }, label = { Text(f) })
                        }
                    }
                }
                Text(
                    "Shift ${state.shiftStart.format(Hm)} – ${state.shiftEnd.format(Hm)}",
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(6.dp))
                when {
                    state.loading && state.rows.isEmpty() ->
                        Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
                    shown.isEmpty() ->
                        Box(Modifier.fillMaxSize(), Alignment.TopCenter) {
                            Text(if (state.rows.isNotEmpty()) "No staff match this filter." else if (state.singleDay) "No punches for this day." else "No punches in this date range.", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 24.dp))
                        }
                    else -> LazyColumn(
                        contentPadding = PaddingValues(bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (state.singleDay) {
                            items(shown, key = { it.key }) { AttendanceCard(it) }
                        } else {
                            // Newest day on top; each day's staff by arrival.
                            shown.groupBy { it.date }.toSortedMap(compareByDescending<LocalDate> { it }).forEach { (day, dayRows) ->
                                item(key = "h-$day") {
                                    Text(
                                        "${day.format(DateHead)}  ·  ${dayRows.size} staff",
                                        style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.padding(top = 10.dp, bottom = 2.dp)
                                    )
                                }
                                items(dayRows, key = { it.key }) { AttendanceCard(it) }
                            }
                        }
                    }
                }
            }
        }
    }

    rangePicker?.let { forDownload ->
        RangePickerDialog(
            from = state.from, to = state.to,
            title = if (forDownload) "Download — select dates" else "Select dates",
            confirm = if (forDownload) "Download" else "Show",
            onDismiss = { rangePicker = null },
            onConfirm = { a, b -> rangePicker = null; viewModel.setRange(a, b, download = forDownload) }
        )
    }

    if (showStatus) {
        MachineStatusDialog(state.bioDevices, onRefresh = viewModel::loadBioDevices, onDismiss = { showStatus = false })
    }

    if (showDevices) {
        DevicesDialog(
            devices = state.devices,
            onName = viewModel::nameDevice,
            onDelete = viewModel::deleteDevice,
            onDismiss = { showDevices = false }
        )
    }
}

@Composable
private fun NoOutlets(isAdmin: Boolean, onDevices: () -> Unit) {
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                "No outlets yet.\nA device must be assigned to an outlet before its attendance shows here.",
                style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (isAdmin) {
                Spacer(Modifier.height(16.dp))
                OutlinedButton(onClick = onDevices) { Text("Manage devices") }
            }
        }
    }
}

@Composable
private fun OutletPicker(outlets: List<String>, selected: String?, onSelect: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }) {
            Text(selected ?: "Select outlet", fontWeight = FontWeight.Bold)
            Icon(Icons.Filled.ArrowDropDown, null)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            outlets.forEach { o -> DropdownMenuItem(text = { Text(o) }, onClick = { onSelect(o); open = false }) }
        }
    }
}

@Composable
private fun DateRow(
    from: LocalDate,
    to: LocalDate,
    onDate: (LocalDate) -> Unit,
    onRange: (LocalDate, LocalDate, Boolean) -> Unit,
    onOpenCalendar: () -> Unit
) {
    val today = LocalDate.now()
    val span = java.time.temporal.ChronoUnit.DAYS.between(from, to) + 1
    Row(verticalAlignment = Alignment.CenterVertically) {
        // Arrows move by the selected span (1 day, or the whole range).
        IconButton(onClick = {
            if (from == to) onDate(from.minusDays(1)) else onRange(from.minusDays(span), to.minusDays(span), false)
        }) { Text("◀") }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.clickable { onOpenCalendar() }.padding(vertical = 6.dp)
        ) {
            Text(
                if (from == to) from.format(DateFull) else "${from.format(DateShort)} – ${to.format(DateShort)}",
                style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold
            )
            Text(" 📅", style = MaterialTheme.typography.titleSmall)
        }
        IconButton(onClick = {
            if (from == to) onDate(from.plusDays(1)) else onRange(from.plusDays(span), to.plusDays(span), false)
        }, enabled = to.isBefore(today)) { Text("▶") }
        Spacer(Modifier.weight(1f))
        if (from != today || to != today) TextButton(onClick = { onDate(today) }) { Text("Today") }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RangePickerDialog(
    from: LocalDate,
    to: LocalDate,
    title: String,
    confirm: String,
    onDismiss: () -> Unit,
    onConfirm: (LocalDate, LocalDate) -> Unit
) {
    fun ms(d: LocalDate) = d.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    fun day(m: Long) = Instant.ofEpochMilli(m).atZone(ZoneOffset.UTC).toLocalDate()
    val state = rememberDateRangePickerState(
        initialSelectedStartDateMillis = ms(from),
        initialSelectedEndDateMillis = ms(to)
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                enabled = state.selectedStartDateMillis != null,
                onClick = {
                    val a = state.selectedStartDateMillis?.let { day(it) }
                    if (a != null) onConfirm(a, state.selectedEndDateMillis?.let { day(it) } ?: a) // one tap = single day
                }
            ) { Text(confirm) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    ) {
        DateRangePicker(
            state = state,
            title = { Text(title, modifier = Modifier.padding(start = 24.dp, top = 16.dp)) },
            showModeToggle = false,
            modifier = Modifier.height(520.dp)
        )
    }
}

@Composable
private fun Stat(label: String, value: Int, color: Color, modifier: Modifier = Modifier) {
    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface, modifier = modifier) {
        Column(Modifier.padding(14.dp)) {
            Text("$value", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = color)
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun AttendanceCard(r: OutletAttendanceRow) {
    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).background(if (r.ongoing) Green else MaterialTheme.colorScheme.outline, CircleShape))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(r.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f, fill = false))
                    Spacer(Modifier.width(8.dp))
                    Text(r.biometricId, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                }
                Row {
                    Text(
                        "In ${r.arrival?.format(Hm) ?: "—"}",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (r.late) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(
                        when {
                            r.ongoing -> "still in"
                            r.present -> "no out punch"
                            else -> "Out ${r.departure?.format(Hm) ?: "—"}" + if (r.departureNextDay) " (next day)" else ""
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = when {
                            r.ongoing -> Green
                            r.present -> MaterialTheme.colorScheme.error
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                Text("%d:%02d".format(r.totalMins / 60, r.totalMins % 60), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                if (r.late) Text("Late", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                else Text("hrs", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun DevicesDialog(
    devices: List<OutletDevice>,
    onName: (String, String) -> Unit,
    onDelete: (String) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
        title = { Text("Outlet devices") },
        text = {
            Column {
                if (devices.isEmpty()) {
                    Text("No devices have reached the server yet. Point a machine's cloud server at the bridge; it appears here on its first punch.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    devices.forEach { d -> DeviceRow(d, onName, onDelete); Spacer(Modifier.height(10.dp)) }
                }
            }
        }
    )
}

@Composable
private fun DeviceRow(d: OutletDevice, onName: (String, String) -> Unit, onDelete: (String) -> Unit) {
    var name by remember(d.serial) { mutableStateOf(d.outlet ?: "") }
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(9.dp).background(if (d.online) Green else MaterialTheme.colorScheme.error, CircleShape))
                Spacer(Modifier.width(8.dp))
                Text(d.serial, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                Text(if (d.online) "online" else "offline", style = MaterialTheme.typography.labelSmall,
                    color = if (d.online) Green else MaterialTheme.colorScheme.error)
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = name, onValueChange = { name = it },
                    label = { Text("Outlet name") }, singleLine = true, modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                TextButton(onClick = { onName(d.serial, name) }, enabled = name.isNotBlank()) { Text("Save") }
            }
            TextButton(onClick = { onDelete(d.serial) }) { Text("Remove device", color = MaterialTheme.colorScheme.error) }
        }
    }
}

private val HmA = DateTimeFormatter.ofPattern("h:mm a", Locale.US)
private val DHmA = DateTimeFormatter.ofPattern("d MMM, h:mm a", Locale.US)

private fun ago(secs: Double): String {
    val s = secs.toLong()
    return when {
        s < 60 -> "${s}s"
        s < 3600 -> "${s / 60}m"
        s < 86400 -> "${s / 3600}h ${(s % 3600) / 60}m"
        else -> "${s / 86400}d ${(s % 86400) / 3600}h"
    }
}

private fun lastSeenText(secs: Double): String {
    val t = LocalDateTime.now().minus(Duration.ofSeconds(secs.toLong()))
    return if (t.toLocalDate() == LocalDate.now()) t.format(HmA) else t.format(DHmA)
}

/** "● 9 of 12 machines live" — tap for the full device list. */
@Composable
private fun MachinesBar(devices: List<BioDevice>, onClick: () -> Unit) {
    val live = devices.count { it.online }
    val allLive = live == devices.size
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp).clickable { onClick() }
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).background(if (allLive) Green else MaterialTheme.colorScheme.error, CircleShape))
            Spacer(Modifier.width(10.dp))
            Text("$live of ${devices.size} machines live", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            val off = devices.size - live
            if (off > 0) Text("$off offline", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
            Text("  ›", style = MaterialTheme.typography.titleSmall)
        }
    }
}

/** Device status list, like the eSSL portal: name, serial, online/offline and since when. */
@Composable
private fun MachineStatusDialog(devices: List<BioDevice>, onRefresh: () -> Unit, onDismiss: () -> Unit) {
    val live = devices.count { it.online }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        dismissButton = { TextButton(onClick = onRefresh) { Text("Refresh") } },
        title = {
            Column {
                Text("Biometric machines")
                Text(
                    "$live online · ${devices.size - live} offline · ${devices.size} total",
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                devices.forEach { d ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(10.dp).background(if (d.online) Green else MaterialTheme.colorScheme.error, CircleShape))
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(d.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            Text("${d.serial} · ${d.kind}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            val secs = d.secondsAgo
                            when {
                                secs == null -> Text("Never connected", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
                                d.online -> {
                                    Text("Online", style = MaterialTheme.typography.labelMedium, color = Green, fontWeight = FontWeight.Bold)
                                    Text("ping ${ago(secs)} ago", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                else -> {
                                    Text("Offline since ${lastSeenText(secs)}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
                                    Text("${ago(secs)} ago", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
        }
    )
}
