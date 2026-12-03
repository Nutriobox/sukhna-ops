package com.nutriobox.dutyallocation.ui.stock

import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nutriobox.dutyallocation.data.stock.ScanEntry
import com.nutriobox.dutyallocation.data.stock.StockCore
import com.nutriobox.dutyallocation.data.stock.StockEntryKind
import com.nutriobox.dutyallocation.data.stock.StockEntryLine
import com.nutriobox.dutyallocation.data.stock.StockPmr
import com.nutriobox.dutyallocation.data.stock.StockRepository
import com.nutriobox.dutyallocation.ui.theme.Fresh
import kotlinx.coroutines.launch

/**
 * Stock Issue list / table.
 *  - [submittedMode] = false → "Pending PMR": PMRs still owed raw material; scan to issue; Post → Challan.
 *  - [submittedMode] = true  → "Submitted PMR": PMRs already fully issued (pending 0); view only.
 *
 * Flow: product card (batches clubbed) → table with a batch-tab row across the top → scan.
 * A barcode scan lands on whichever batch of the product still needs that material.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StockIssueScreen(repo: StockRepository, operator: String, submittedMode: Boolean, onBack: () -> Unit) {
    val config by repo.config.collectAsState()
    val rules = StockCore.effectiveRules(config)
    val today = StockCore.today()
    val scope = rememberCoroutineScope()

    var date by remember { mutableStateOf(StockCore.today()) }
    var pmrs by remember { mutableStateOf<List<StockPmr>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var selProduct by remember { mutableStateOf<String?>(null) }
    var sel by remember { mutableStateOf<StockPmr?>(null) }
    var expanded by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var scanText by remember { mutableStateOf("") }
    var manualFocused by remember { mutableStateOf(false) }

    // Product master categories (PACT) — drive each item's category and the PMR's Item Group.
    var categories by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    LaunchedEffect(Unit) { categories = repo.productCategories() }

    LaunchedEffect(date, submittedMode) {
        loading = true; sel = null; selProduct = null
        pmrs = if (submittedMode) repo.submittedPmrs(date) else repo.pendingPmrs(date)
        loading = false
    }

    // Scans are kept per PMR-batch so switching batch tabs never loses what was scanned.
    val scanMap = remember { mutableStateMapOf<String, SnapshotStateList<ScanEntry>>() }
    fun keyOf(p: StockPmr) = "${p.pmrNo}#${p.batchNo}"
    val selKey = sel?.let { keyOf(it) } ?: ""
    val scans: SnapshotStateList<ScanEntry> = remember(selKey) { scanMap.getOrPut(selKey) { mutableStateListOf() } }

    val batchMap = remember(sel) {
        sel?.let { s -> StockCore.issuableItems(s.items).map { it.materialCode }.distinct().associateWith { repo.batchCodesFor(it) } } ?: emptyMap()
    }
    val views = sel?.let { s ->
        StockCore.reorderIssueLines(StockCore.issueLineViews(StockCore.issuableItems(s.items), scans.toList()))
    } ?: emptyList()
    // Show rows that were scanned/issued, plus rows still owed (pending > 0) so they can be scanned.
    // WIP/FG output lines never appear here.
    val visibleViews = views.filter { it.scannedQty > 0 || it.pendingQty > 0 }

    // Pending owed for one material on one PMR (requested − already issued − scanned in app).
    fun pendingOf(p: StockPmr, mat: String): Double {
        val item = StockCore.issuableItems(p.items).firstOrNull { it.materialCode == mat } ?: return 0.0
        val scanned = scanMap[keyOf(p)]?.filter { it.materialCode == mat }?.sumOf { it.qty } ?: 0.0
        return maxOf(0.0, item.pmrQty - item.issuedQty - scanned)
    }

    // Batches of the open product, in order (Batch 1, 2, 3 …).
    val productBatches = pmrs.filter { it.bomName == selProduct }.sortedBy { it.batchNo }
    fun batchDone(p: StockPmr): Boolean = StockCore.issuableItems(p.items).all { pendingOf(p, it.materialCode) <= 0 }
    // Chronological rule: only the first batch that still has something owed can take scans.
    val activeBatch: StockPmr? = productBatches.firstOrNull { !batchDone(it) }

    // Barcode-gun / typed path. Scans only into the active batch, in order. Batch 2 can't take a
    // scan until Batch 1 is fully issued.
    fun registerScanned(raw: String) {
        val norm = raw.trim().uppercase()
        if (norm.isEmpty()) return
        val lot = repo.lotByCode(norm)
        if (lot == null) { error = "Batch \"$raw\" is not a stock lot."; return }
        val mat = lot.materialCode
        val target = activeBatch
        if (target == null) { error = "All batches of this product are already issued."; return }
        if (pendingOf(target, mat) <= 0) {
            error = "${lot.materialCode} is not owed on Batch ${target.batchNo}. Finish Batch ${target.batchNo} first, in order."
            return
        }
        val list = scanMap.getOrPut(keyOf(target)) { mutableStateListOf() }
        val check = StockCore.validateIssueScan(lot, repo.batchCodesFor(mat), mat, today, config, list.toList())
        if (!check.ok) { error = check.reason; return }
        list.add(ScanEntry(mat, lot.batchCode, pendingOf(target, mat), System.currentTimeMillis()))
        if (keyOf(target) != selKey) sel = target
        scanText = ""
    }

    // Swipe the table left/right to move to the next / previous batch tab.
    val batchesNow = rememberUpdatedState(productBatches)
    val selNow = rememberUpdatedState(sel)

    fun onPost() {
        val s = sel ?: return
        val byBatch = LinkedHashMap<String, com.nutriobox.dutyallocation.data.stock.StockEntryLine>()
        for (sc in scans) {
            val item = s.items.first { it.materialCode == sc.materialCode }
            val k = "${sc.materialCode}:${sc.batchCode}"
            val cur = byBatch[k]
            byBatch[k] = StockEntryLine(sc.materialCode, item.materialName, sc.batchCode, (cur?.qty ?: 0.0) + sc.qty, item.uom)
        }
        val entry = repo.post(
            kind = StockEntryKind.ISSUE, bomCode = s.bomCode, batchNo = s.batchNo, jobName = s.jobName,
            date = s.productionDate, pmrNo = s.pmrNo, lines = byBatch.values.toList(), createdBy = operator,
        )
        result = entry.challanNo
        // Queue the voucher for the PACT worker (queue only — nothing is written to PACT here).
        val group = StockCore.issuableItems(s.items).groupingBy { StockCore.itemGroupFor(categories[it.materialCode]) }
            .eachCount().maxByOrNull { it.value }?.key ?: "Dry Store"
        val queued = byBatch.values.map { Triple(it.materialCode ?: "", it.materialName ?: "", Pair(it.batchCode, it.qty)) }
        scope.launch {
            val err = repo.queueStockIssueToPact(
                date = s.productionDate, pmrNo = s.pmrNo, jobName = s.jobName, bomName = s.bomName,
                itemGroup = group, createdBy = operator, lines = queued,
            )
            if (err != null) error = "Posted locally, but $err — the challan is saved on this phone."
            pmrs = repo.pendingPmrs(date)
        }
    }

    if (error != null) {
        AlertDialog(
            onDismissRequest = { error = null },
            confirmButton = { TextButton(onClick = { error = null }) { Text("OK") } },
            title = { Text("Blocked by validation") },
            text = { Text(error!!) },
        )
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    val s = sel
                    if (s != null) Column {
                        Text(s.bomName, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                        Text("${s.pmrNo} · Batch ${s.batchNo}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else Text(if (submittedMode) "Submitted PMRs" else "Pending PMRs")
                },
                navigationIcon = {
                    IconButton(onClick = {
                        if (result == null && sel != null) { sel = null; selProduct = null; scanText = "" } else onBack()
                    }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp)) {
            when {
                result != null -> ResultSticker("STOCK ISSUE · CHALLAN", result!!, sel!!.bomName, "${sel!!.pmrNo} · Batch ${sel!!.batchNo}",
                    scans.map { "${it.batchCode} — ${fmtQty(it.qty)}" }) {
                    scans.clear(); sel = null; selProduct = null; result = null
                    scope.launch { pmrs = repo.pendingPmrs(date) }
                }
                sel == null -> {
                    ValidationChip(rules); Spacer(Modifier.height(8.dp))
                    // Date filter — the Process Flow Report feeds PMRs by production date.
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { date = StockCore.addDays(date, -1) }) { Icon(Icons.Filled.ChevronLeft, "Previous day") }
                        Text(date.split("-").reversed().joinToString("/"), Modifier.weight(1f), textAlign = TextAlign.Center, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                        IconButton(onClick = { date = StockCore.addDays(date, 1) }) { Icon(Icons.Filled.ChevronRight, "Next day") }
                        TextButton(onClick = { date = StockCore.today() }) { Text("Today") }
                    }
                    if (loading) Text("Loading…", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 24.dp))
                    else if (pmrs.isEmpty()) Text(
                        if (submittedMode) "No submitted PMRs for this date." else "No pending PMRs for this date.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 24.dp),
                    )
                    // One card per product — its batches are clubbed together.
                    val products = pmrs.groupBy { it.bomName }.toList()
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(products) { (name, batches) ->
                            Card(
                                onClick = { selProduct = name; sel = batches.minByOrNull { it.batchNo }; scanText = "" },
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            ) {
                                Column(Modifier.padding(14.dp)) {
                                    Text(name, fontWeight = FontWeight.Bold)
                                    Text("${batches.size} batch${if (batches.size == 1) "" else "es"}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
                else -> {
                    ValidationChip(rules)
                    Spacer(Modifier.height(6.dp))
                    // Grand total across every batch of this product, shown at the end of the batch row.
                    // It is the OUTPUT (WIP / finished-good) line — what the batches produce. The issuable
                    // raw lines are different materials in different UOMs, so those can't be summed.
                    val outLines = productBatches.flatMap { it.items }.filter { StockCore.isOutputLine(it) }
                    val outTotal = outLines.sumOf { it.pmrQty }
                    val outUom = outLines.map { it.uom.trim() }.filter { it.isNotEmpty() }.distinct().singleOrNull().orEmpty()
                    // Batch tabs across the top, left → right.
                    if (productBatches.size > 1) {
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            productBatches.forEach { p ->
                                FilterChip(
                                    selected = keyOf(p) == selKey,
                                    onClick = { sel = p; scanText = ""; expanded = null },
                                    label = { Text("Batch ${p.batchNo}") },
                                    modifier = Modifier.padding(end = 8.dp),
                                )
                            }
                            if (outTotal > 0) {
                                Text(
                                    "Total ${fmtQty(outTotal)}" + (if (outUom.isNotEmpty()) " $outUom" else ""),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(start = 4.dp, end = 4.dp),
                                )
                            }
                        }
                    }
                    // PMR Item Group = the group most of its issuable items fall in (from product master).
                    val groupCounts = StockCore.issuableItems(sel!!.items)
                        .groupingBy { StockCore.itemGroupFor(categories[it.materialCode]) }.eachCount()
                    val pmrGroup = groupCounts.maxByOrNull { it.value }?.key ?: "—"
                    Text("Item Group: $pmrGroup", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 4.dp))
                    HeaderRow()
                    // Keep the hidden barcode sink focused so a gun registers without tapping anything.
                    if (!submittedMode) {
                        val scannerFocus = remember { FocusRequester() }
                        val hwBuffer = remember { StringBuilder() }
                        var hwLastAt by remember { mutableStateOf(0L) }
                        LaunchedEffect(sel, manualFocused, error) {
                            if (!manualFocused && error == null) runCatching { scannerFocus.requestFocus() }
                        }
                        Box(
                            Modifier.size(1.dp).focusRequester(scannerFocus).focusable().onKeyEvent { ke ->
                                if (ke.type != KeyEventType.KeyDown) return@onKeyEvent false
                                val now = System.currentTimeMillis()
                                if (now - hwLastAt > 400) hwBuffer.setLength(0)
                                hwLastAt = now
                                when (ke.key) {
                                    Key.Enter, Key.NumPadEnter -> {
                                        val code = hwBuffer.toString(); hwBuffer.setLength(0)
                                        if (code.isNotBlank()) registerScanned(code)
                                        true
                                    }
                                    else -> {
                                        val c = ke.utf16CodePoint
                                        if (c in 32..126) { hwBuffer.append(c.toChar()); true } else false
                                    }
                                }
                            }
                        )
                    }
                    LazyColumn(
                        Modifier.weight(1f).pointerInput(productBatches.size) {
                            var total = 0f
                            detectHorizontalDragGestures(
                                onDragStart = { total = 0f },
                                onDragEnd = {
                                    val list = batchesNow.value
                                    val cur = list.indexOfFirst { keyOf(it) == (selNow.value?.let { keyOf(it) } ?: "") }
                                    val next = when {
                                        total < -100f -> cur + 1
                                        total > 100f -> cur - 1
                                        else -> cur
                                    }
                                    if (cur >= 0 && next in list.indices && next != cur) { sel = list[next]; scanText = "" }
                                },
                                onHorizontalDrag = { _, dragAmount -> total += dragAmount },
                            )
                        }
                    ) {
                        items(visibleViews) { v ->
                            val all = repo.batchCodesFor(v.materialCode)
                            val usable = StockCore.issuableBatches(all, v.materialCode, today, config)
                            val blocked = if (rules.nearExpiry) all.filter { StockCore.isNearExpiry(it.expiry, today, rules.days) } else emptyList()
                            val isOpen = expanded == v.materialCode
                            Column {
                                Row(
                                    Modifier.fillMaxWidth().clickable { expanded = if (isOpen) null else v.materialCode }.padding(vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(v.materialName, fontWeight = FontWeight.SemiBold)
                                        Text(
                                            "${categories[v.materialCode] ?: "…"} · ${StockCore.itemGroupFor(categories[v.materialCode])}",
                                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        Text("${usable.size} issuable" + (if (blocked.isNotEmpty()) " · ${blocked.size} blocked" else "") + (if (isOpen) " ▾" else " ▸"),
                                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    NumCell(fmtQty(v.pmrQty))
                                    NumCell(fmtQty(v.scannedQty), if (v.scannedQty > 0) Fresh else MaterialTheme.colorScheme.onSurfaceVariant)
                                    NumCell(fmtQty(v.pendingQty), if (v.pendingQty < 0) ExcessAmber else if (v.pendingQty <= 0.0) Fresh else PendingRed, bold = true)
                                }
                                if (isOpen && !submittedMode) {
                                    usable.forEach { b ->
                                        val isBlocked = blocked.contains(b)
                                        Row(
                                            Modifier.fillMaxWidth().clickable(enabled = !isBlocked) { registerScanned(b.batchCode) }.padding(vertical = 8.dp, horizontal = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Column(Modifier.width(110.dp)) {
                                                Text(b.batchCode, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall)
                                                Text("recv ${b.receivedAt}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                            Text("exp ${b.expiry}", Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            Text("${fmtQty(b.availableQty)} ${b.uom}", style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (!submittedMode) {
                        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = scanText, onValueChange = { scanText = it },
                                modifier = Modifier.weight(1f).onFocusChanged { manualFocused = it.isFocused }, singleLine = true,
                                label = { Text("Type batch code (auto-scan is on)") },
                                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.Characters),
                                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { registerScanned(scanText) }),
                            )
                            Spacer(Modifier.width(8.dp))
                            OutlinedButton(onClick = { registerScanned(scanText) }) { Text("Add") }
                        }
                        // Post only when EVERY raw line is fully issued, not just the visible ones.
                        val canPost = StockCore.canPostIssue(views)
                        Button(onClick = { onPost() }, enabled = canPost, modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
                            Text(if (canPost) "Post → Challan" else "Pending ${views.count { it.pendingQty > 0 }}")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HeaderRow() {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Text("Item", Modifier.weight(1f), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
        NumCell("PMR", bold = true); NumCell("Scan", bold = true); NumCell("Pend", bold = true)
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.NumCell(text: String, color: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurface, bold: Boolean = false) {
    Text(text, Modifier.width(62.dp), color = color, textAlign = TextAlign.End, fontSize = 13.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal)
}

@Composable
fun ResultSticker(tag: String, challanNo: String, job: String, sub: String, lines: List<String>, onAgain: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(tag, color = Fresh, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                Text(challanNo, fontWeight = FontWeight.Bold, fontSize = 30.sp)
                Text(job, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(10.dp))
                lines.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        }
        Spacer(Modifier.height(16.dp))
        Button(onClick = onAgain, modifier = Modifier.fillMaxWidth()) { Text("Done") }
    }
}
