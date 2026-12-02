package com.nutriobox.dutyallocation.ui.breaks

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nutriobox.dutyallocation.data.breaks.WorkerBreak
import com.nutriobox.dutyallocation.ui.components.PressableCard
import com.nutriobox.dutyallocation.ui.theme.Fresh
import com.nutriobox.dutyallocation.ui.theme.NumberStyle
import com.nutriobox.dutyallocation.ui.theme.dutyColorsFor
import java.time.LocalTime

private enum class LiveFilter { ALLOCATED, UNALLOCATED }

// Whole-row status colours: green while a break is within time, red once over.
private val OkCard = Color(0xFFC8EACF)
private val OverCard = Color(0xFFF6C3BE)
private val OkAccent = Color(0xFF2E7D32)

@Composable
fun BreakLivePanel(viewModel: BreakViewModel) {
    val state by viewModel.liveState.collectAsStateWithLifecycle()
    val now by viewModel.now.collectAsStateWithLifecycle()
    val health by viewModel.deviceHealth.collectAsStateWithLifecycle()
    var selectedWorker by remember { mutableStateOf<LiveWorker?>(null) }

    var liveFilter by remember { mutableStateOf(LiveFilter.ALLOCATED) }
    var menuOpen by remember { mutableStateOf(false) }

    // Multi-select "remove from break" mode (phone only).
    var removeMode by remember { mutableStateOf(false) }
    val selectedIds = remember { mutableStateListOf<String>() }
    var showConfirm by remember { mutableStateOf(false) }

    fun exitRemove() { removeMode = false; selectedIds.clear() }
    fun switchTo(f: LiveFilter) { liveFilter = f; menuOpen = false; exitRemove() }

    val showingUnallocated = liveFilter == LiveFilter.UNALLOCATED
    val allocatedOnBreak = (state.onBreak - state.unallocatedOnBreak.size).coerceAtLeast(0)
    val canRemove = if (showingUnallocated) state.unallocatedOnBreak.isNotEmpty() else allocatedOnBreak > 0

    fun toggle(w: LiveWorker) {
        val id = w.employee.biometricId
        if (!removeMode) selectedWorker = w
        else if (w.onBreak) { if (id in selectedIds) selectedIds.remove(id) else selectedIds.add(id) }
    }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = if (removeMode) 96.dp else 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item { DeviceStatusBar(health) }
            item {
                Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.fillMaxWidth()) {
                    if (showingUnallocated) {
                        Text(state.unallocatedOnBreak.size.toString(), style = NumberStyle.copy(fontSize = 40.sp), color = MaterialTheme.colorScheme.onBackground)
                        Spacer(Modifier.width(8.dp))
                        Text("unallocated on break", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 6.dp))
                    } else {
                        Text(state.onDuty.toString(), style = NumberStyle.copy(fontSize = 40.sp), color = MaterialTheme.colorScheme.onBackground)
                        Spacer(Modifier.width(8.dp))
                        Text("on duty · $allocatedOnBreak on break now", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 6.dp))
                    }
                    Spacer(Modifier.weight(1f))
                    if (removeMode) {
                        TextButton(onClick = { exitRemove() }, modifier = Modifier.padding(bottom = 2.dp)) { Text("Cancel") }
                    } else if (canRemove) {
                        TextButton(onClick = { removeMode = true }, modifier = Modifier.padding(bottom = 2.dp)) { Text("Remove") }
                    }
                }
                Spacer(Modifier.height(8.dp))

                // Allocated / Unallocated view selector.
                Box {
                    OutlinedButton(onClick = { menuOpen = true }) {
                        Text(if (showingUnallocated) "Unallocated" else "Allocated")
                        Text("  ▾")
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(text = { Text("Allocated") }, onClick = { switchTo(LiveFilter.ALLOCATED) })
                        DropdownMenuItem(text = { Text("Unallocated") }, onClick = { switchTo(LiveFilter.UNALLOCATED) })
                    }
                }
                if (removeMode) {
                    Spacer(Modifier.height(4.dp))
                    Text("Select workers to end their break.", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(4.dp))
            }

            if (!showingUnallocated) {
                if (state.byDepartment.isEmpty()) {
                    item { EmptyNote("No one is on duty yet.\nAllocate workers to a duty line in Duty Allocation, and anyone present will appear here.") }
                } else {
                    state.byDepartment.forEach { (line, workers) ->
                        item(key = "h_${line.name}") {
                            GroupHeader(line.displayName, dutyColorsFor(line.ordinal).accent, workers.size)
                        }
                        items(workers, key = { it.employee.biometricId }) { w ->
                            WorkerRow(worker = w, now = now, removeMode = removeMode, checked = w.employee.biometricId in selectedIds, onClick = { toggle(w) })
                        }
                    }
                }
            } else {
                if (state.unallocatedOnBreak.isEmpty()) {
                    item { EmptyNote("No one is on an unallocated break right now.") }
                } else {
                    items(state.unallocatedOnBreak, key = { "u_${it.employee.biometricId}" }) { w ->
                        WorkerRow(worker = w, now = now, removeMode = removeMode, checked = w.employee.biometricId in selectedIds, onClick = { toggle(w) })
                    }
                }
            }
        }

        // Bottom action bar while removing.
        if (removeMode) {
            Surface(
                tonalElevation = 3.dp,
                shadowElevation = 8.dp,
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()
            ) {
                Row(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${selectedIds.size} selected", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                    Spacer(Modifier.weight(1f))
                    Button(
                        onClick = { showConfirm = true },
                        enabled = selectedIds.isNotEmpty(),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                    ) { Text("Remove ${selectedIds.size}") }
                }
            }
        }
    }

    if (showConfirm) {
        val n = selectedIds.size
        AlertDialog(
            onDismissRequest = { showConfirm = false },
            title = { Text("End break for $n worker${if (n == 1) "" else "s"}?") },
            text = { Text("Their current break will be closed now and shown as completed through system.") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.removeFromBreak(selectedIds.toList())
                    showConfirm = false
                    exitRemove()
                }) { Text("End break") }
            },
            dismissButton = { TextButton(onClick = { showConfirm = false }) { Text("Cancel") } }
        )
    }

    selectedWorker?.let { worker ->
        WorkerBreakSheet(
            worker = worker,
            breaks = viewModel.breaksFor(worker.employee.biometricId),
            now = now,
            onDismiss = { selectedWorker = null }
        )
    }
}

@Composable
private fun EmptyNote(text: String) {
    Box(Modifier.fillMaxWidth().padding(top = 48.dp, start = 16.dp, end = 16.dp), contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun GroupHeader(name: String, accent: androidx.compose.ui.graphics.Color, count: Int) {
    Spacer(Modifier.height(6.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(modifier = Modifier.size(10.dp).background(accent, RoundedCornerShape(50)))
        Spacer(Modifier.width(8.dp))
        Text(name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        Spacer(Modifier.width(8.dp))
        Text("$count", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun DeviceStatusBar(health: DeviceHealth) {
    Row(modifier = Modifier.fillMaxWidth().padding(bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        DeviceLight("Biometric", health.biometricOnline, health.known)
        Spacer(Modifier.width(20.dp))
        DeviceLight("Monitor", health.monitorOnline, health.known)
    }
}

@Composable
private fun DeviceLight(label: String, online: Boolean, known: Boolean) {
    val color = when {
        !known -> MaterialTheme.colorScheme.outline
        online -> OkAccent
        else -> MaterialTheme.colorScheme.error
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(11.dp).background(color, CircleShape))
        Spacer(Modifier.width(6.dp))
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(4.dp))
        Text(
            if (!known) "…" else if (online) "on" else "off",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = color
        )
    }
}

@Composable
private fun WorkerRow(worker: LiveWorker, now: LocalTime, removeMode: Boolean, checked: Boolean, onClick: () -> Unit) {
    val overdue = worker.onBreak && worker.ongoingStart != null &&
        secondsBetween(worker.ongoingStart, now) > worker.ongoingAllocatedMins * 60
    val accent = when {
        overdue -> MaterialTheme.colorScheme.error
        worker.onBreak -> OkAccent
        else -> worker.dutyLine?.let { dutyColorsFor(it.ordinal).accent } ?: MaterialTheme.colorScheme.onSurfaceVariant
    }
    val dimmed = removeMode && !worker.onBreak
    // The card itself shows status at a glance: green = on break & on time, red = over.
    val cardBg = when {
        overdue -> OverCard
        worker.onBreak -> OkCard
        else -> MaterialTheme.colorScheme.surface
    }
    PressableCard(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = cardBg),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().height(60.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(modifier = Modifier.width(5.dp).fillMaxHeight().background(if (dimmed) accent.copy(alpha = 0.3f) else accent))
            if (removeMode) {
                Checkbox(
                    checked = checked,
                    onCheckedChange = null, // the whole row toggles selection
                    enabled = worker.onBreak,
                    modifier = Modifier.padding(start = 6.dp)
                )
            }
            Column(modifier = Modifier.weight(1f).padding(horizontal = 14.dp)) {
                Text(
                    worker.employee.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = when {
                        overdue -> MaterialTheme.colorScheme.error
                        dimmed -> MaterialTheme.colorScheme.onSurfaceVariant
                        else -> MaterialTheme.colorScheme.onSurface
                    }
                )
                Text(
                    worker.dutyLine?.displayName ?: "Unallocated",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (worker.onBreak) {
                val badgeBg = if (overdue) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer
                val badgeFg = if (overdue) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSecondaryContainer
                Box(
                    modifier = Modifier
                        .background(badgeBg, RoundedCornerShape(50))
                        .padding(horizontal = 9.dp, vertical = 3.dp)
                ) {
                    Text(
                        if (overdue) "Over" else "On break",
                        style = MaterialTheme.typography.labelSmall,
                        color = badgeFg,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Spacer(Modifier.width(10.dp))
            }
            CountBadge(worker.breakCount)
            Spacer(Modifier.width(14.dp))
        }
    }
}

@Composable
private fun CountBadge(count: Int) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(count.toString(), style = NumberStyle.copy(fontSize = 20.sp), color = MaterialTheme.colorScheme.onBackground)
        Text("breaks", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WorkerBreakSheet(
    worker: LiveWorker,
    breaks: List<WorkerBreak>,
    now: LocalTime,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 28.dp)) {
            Text(worker.employee.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text(
                "${worker.dutyLine?.displayName ?: "Unallocated"} · ${worker.employee.id}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.Bottom) {
                Text(breaks.size.toString(), style = NumberStyle.copy(fontSize = 34.sp), color = MaterialTheme.colorScheme.onBackground)
                Spacer(Modifier.width(8.dp))
                Text("breaks today", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 4.dp))
            }
            Spacer(Modifier.height(14.dp))
            if (breaks.isEmpty()) {
                Text("No breaks taken yet today.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                breaks.forEach { b ->
                    BreakLine(b, now)
                    Spacer(Modifier.height(10.dp))
                }
            }
        }
    }
}

@Composable
private fun BreakLine(b: WorkerBreak, now: LocalTime) {
    val accent = dutyColorsFor(b.type.ordinal).accent
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .background(accent.copy(alpha = 0.16f), RoundedCornerShape(50))
                .padding(horizontal = 10.dp, vertical = 3.dp)
        ) {
            Text(b.type.label, style = MaterialTheme.typography.labelMedium, color = accent, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                if (b.ongoing) "${b.start.clock()} · ongoing" else "${b.start.clock()} – ${b.end!!.clock()}",
                style = MaterialTheme.typography.bodyMedium
            )
            Text(
                if (b.systemClosed) "completed through system" else "allowed ${minutesLabel(b.allocatedMins)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (b.mispunch) {
            StatusTag("Mispunch")
            Spacer(Modifier.width(8.dp))
        } else if (b.systemClosed) {
            StatusTag("System")
            Spacer(Modifier.width(8.dp))
        }
        BreakDurationLabel(b, now)
    }
}

@Composable
private fun StatusTag(text: String) {
    Box(
        modifier = Modifier
            .background(MaterialTheme.colorScheme.errorContainer, RoundedCornerShape(50))
            .padding(horizontal = 8.dp, vertical = 2.dp)
    ) {
        Text(text, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onErrorContainer)
    }
}

@Composable
private fun BreakDurationLabel(b: WorkerBreak, now: LocalTime) {
    if (b.ongoing) {
        val secs = secondsBetween(b.start, now)
        val over = secs > b.allocatedMins * 60
        Text(
            mmss(secs),
            style = NumberStyle.copy(fontSize = 16.sp),
            color = if (over) MaterialTheme.colorScheme.error else Fresh
        )
    } else {
        val dev = b.deviationMins ?: 0
        val color = when {
            dev > 0 -> MaterialTheme.colorScheme.error
            dev < 0 -> Fresh
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(minutesLabel(b.totalMins ?: 0), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            Text(deviationLabel(dev), style = MaterialTheme.typography.labelSmall, color = color)
        }
    }
}
