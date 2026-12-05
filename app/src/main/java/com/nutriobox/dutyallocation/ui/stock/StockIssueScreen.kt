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
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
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
 *  - [submittedMode] = false → "Pending Stock Issue": PMRs still owed raw material; scan to issue; Post → Challan.
 *  - [submittedMode] = true  → "Submitted Stock Issue": PMRs already fully issued (pending 0); view only.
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
    // The batch row's last tab: all batches of the open product in one table (read-only).
    var totalTab by remember { mutableStateOf(false) }
    // What the PACT queue is doing after a Post: "" = idle, otherwise a line to show the operator.
    var queueMsg by remember { mutableStateOf("") }
    var queueBusy by remember { mutableStateOf(false) }

    // Product master categories (PACT) — drive each item's category and the PMR's Item Group.
    var categories by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    LaunchedEffect(Unit) { categories = repo.productCategories() }

    // Real batch stock from the ERP snapshot. Until this lands there is nothing to scan against,
    // so the screen says so rather than silently rejecting every barcode.
    var lotsReady by remember { mutableStateOf(false) }
    var lotsBusy by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) { lotsBusy = true; lotsReady = repo.loadLots(); lotsBusy = false }
    // The validation rules are set centrally; take whatever the master app last published.
    LaunchedEffect(Unit) { repo.loadSharedConfig() }

    LaunchedEffect(date, submittedMode) {
        loading = true; sel = null; selProduct = null; totalTab = false
        pmrs = if (submittedMode) repo.submittedPmrs(date) else repo.pendingPmrs(date)
        loading = false
    }

    // Pull the PMRs from PACT again when the screen opens (and on Refresh): otherwise a PMR raised
    // in PACT shows up only at the next 6-hourly scheduled pull. Skipped if the feed is < 10 min old.
    // The list updates in place, so an operator already scanning a PMR is not thrown out of it.
    var pfBusy by remember { mutableStateOf(false) }
    var pfTick by remember { mutableStateOf(0) }
    var pfAge by remember { mutableStateOf(repo.pfAgeMinutes()) }
    LaunchedEffect(pfTick) {
        pfBusy = true
        val fresh = repo.refreshPmrsFromPact(minAgeMin = if (pfTick == 0) 10 else 2)
        pfBusy = false
        pfAge = repo.pfAgeMinutes()
        if (fresh) pmrs = if (submittedMode) repo.submittedPmrs(date) else repo.pendingPmrs(date)
    }

    // Scans are kept per PMR-batch so switching batch tabs never loses what was scanned.
    val scanMap = remember { mutableStateMapOf<String, SnapshotStateList<ScanEntry>>() }
    fun keyOf(p: StockPmr) = "${p.pmrNo}#${p.batchNo}"
    val selKey = sel?.let { keyOf(it) } ?: ""
    val scans: SnapshotStateList<ScanEntry> = remember(selKey) { scanMap.getOrPut(selKey) { mutableStateListOf() } }

    val batchMap = remember(sel) {
        sel?.let { s -> StockCore.issuableItems(s.items).map { it.materialCode }.distinct().associateWith { repo.batchCodesFor(it) } } ?: emptyMap()
    }
    // Lines already issued on an earlier challan from this device count as issued: the PMR feed
    // only learns of them once PACT has processed the queue.
    fun withPosted(p: StockPmr) = StockCore.issuableItems(p.items)
        .map { it.copy(issuedQty = it.issuedQty + repo.postedQty(p.pmrNo, it.materialCode)) }
    val views = sel?.let { s ->
        StockCore.reorderIssueLines(StockCore.issueLineViews(withPosted(s), scans.toList()))
    } ?: emptyList()
    // (visibleViews is built further down — it depends on the batches of the open product.)

    // Pending owed for one material on one PMR (requested − already issued − scanned in app).
    fun pendingOf(p: StockPmr, mat: String): Double {
        val item = StockCore.issuableItems(p.items).firstOrNull { it.materialCode == mat } ?: return 0.0
        val scanned = scanMap[keyOf(p)]?.filter { it.materialCode == mat }?.sumOf { it.qty } ?: 0.0
        return maxOf(0.0, item.pmrQty - item.issuedQty - repo.postedQty(p.pmrNo, mat) - scanned)
    }

    // Batches of the open product, in order (Batch 1, 2, 3 …).
    val productBatches = pmrs.filter { it.bomName == selProduct }.sortedBy { it.batchNo }
    fun batchDone(p: StockPmr): Boolean = StockCore.issuableItems(p.items).all { pendingOf(p, it.materialCode) <= 0 }

    // The "Total" tab: every batch of this product in ONE table, each material's PMR / Scan / Pend
    // summed across the batches. It is a read-only summary — scanning and posting stay per batch,
    // because each batch is its own PMR and its own challan.
    val totalViews = if (!totalTab) emptyList() else {
        val merged = productBatches.flatMap { withPosted(it) }
            .groupBy { it.materialCode }
            .map { (_, g) -> g.first().copy(pmrQty = g.sumOf { it.pmrQty }, issuedQty = g.sumOf { it.issuedQty }) }
        val allScans = productBatches.flatMap { scanMap[keyOf(it)]?.toList() ?: emptyList() }
        StockCore.reorderIssueLines(StockCore.issueLineViews(merged, allScans))
    }
    // Per batch: rows scanned/issued plus rows still owed, so they can be scanned. On the Total tab
    // every line shows, including the ones already fully issued. WIP/FG output lines never appear.
    val visibleViews = if (totalTab) totalViews else views.filter { it.scannedQty > 0 || it.pendingQty > 0 }

    // Barcode-gun / typed path. A scan goes to the FIRST batch, in order, that still owes that
    // material — so scanning Black Pepper fills Batch 1's 60, scanning it again fills Batch 2's,
    // then Batch 3's. Order per material is kept: Batch 2 can never take it before Batch 1.
    fun registerScanned(raw: String) {
        val norm = raw.trim().uppercase()
        if (norm.isEmpty()) return
        if (!repo.lotsLoaded) { error = "Stock list has not loaded yet — tap Reload stock, then scan again."; return }
        // Printed labels are CODE_BATCH_QTY; fall back to treating the whole string as a batch code.
        val label = StockCore.parseLabel(norm)
        val lot = repo.lotByCode(label.batchCode) ?: repo.lotByCode(norm)
        // With FIFO off (or the master switch off) a batch missing from the phone's stock snapshot
        // is not blocked: the label carries the material code, so the scan registers as printed and
        // PACT itself checks the batch when the robot posts the challan. The snapshot is only a few
        // hours old, so batches received or decanted since then are often missing from it.
        if (lot == null && !StockCore.effectiveRules(config).fifo && label.materialCode.isNotEmpty()) {
            val mat = label.materialCode
            val target = productBatches.firstOrNull { pendingOf(it, mat) > 0 }
            if (target == null) {
                error = if (productBatches.any { p -> StockCore.issuableItems(p.items).any { it.materialCode == mat } })
                    "$mat is already fully issued on every batch of this product."
                else "$mat is not on this product's PMR."
                return
            }
            val list = scanMap.getOrPut(keyOf(target)) { mutableStateListOf() }
            list.add(ScanEntry(mat, label.batchCode, pendingOf(target, mat), System.currentTimeMillis()))
            if (!totalTab && keyOf(target) != selKey) sel = target
            scanText = ""
            return
        }
        if (lot == null) {
            val snap = repo.lotsSyncedAt?.take(16)?.replace("T", " ")
            // Point at the batch that SHOULD be scanned: FIFO's next allowed lot for this material,
            // i.e. the oldest stock still available. The label carries the material code.
            val mine = if (label.materialCode.isNotEmpty()) repo.batchCodesFor(label.materialCode) else emptyList()
            val wanted = StockCore.nextAllowedBatch(mine, label.materialCode, today, config, emptyList())
                ?: StockCore.issuableBatches(mine, label.materialCode, today, config).firstOrNull()?.batchCode
            val oldest = mine.firstOrNull { it.batchCode == wanted }
            error = "Batch \"${label.batchCode}\" is not in the stock snapshot" +
                (if (snap != null) " (synced $snap)" else "") + "." +
                when {
                    oldest != null ->
                        " Oldest stock for ${label.materialCode} is ${oldest.batchCode}" +
                            (if (oldest.receivedAt.isNotEmpty()) " (mfg ${oldest.receivedAt})" else "") +
                            ", ${fmtQty(oldest.availableQty)} ${oldest.uom} — scan that one."
                    mine.isNotEmpty() -> " ${mine.size} other lot(s) exist for ${label.materialCode}, none currently issuable."
                    else -> " If this batch was made today, the snapshot predates it — sync stock and scan again."
                }
            return
        }
        val mat = lot.materialCode
        val target = productBatches.firstOrNull { pendingOf(it, mat) > 0 }
        if (target == null) {
            error = "${lot.materialCode} is already fully issued on every batch of this product."
            return
        }
        val list = scanMap.getOrPut(keyOf(target)) { mutableStateListOf() }
        val check = StockCore.validateIssueScan(lot, repo.batchCodesFor(mat), mat, today, config, list.toList())
        if (!check.ok) { error = check.reason; return }
        list.add(ScanEntry(mat, lot.batchCode, pendingOf(target, mat), System.currentTimeMillis()))
        // On a batch tab, follow the scan to the batch it landed on. On Total, stay on Total.
        if (!totalTab && keyOf(target) != selKey) sel = target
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
        queueBusy = true; queueMsg = "Sending to the PACT queue…"
        scope.launch {
            val err = repo.queueStockIssueToPact(
                date = s.productionDate, pmrNo = s.pmrNo, jobName = s.jobName, bomName = s.bomName,
                itemGroup = group, createdBy = operator, lines = queued,
                trackTitle = "${s.pmrNo} · Batch ${s.batchNo}",
            )
            queueBusy = false
            queueMsg = if (err == null) "✓ Queued for PACT — ${queued.size} line(s) will post when the worker runs."
                       else "✗ NOT queued: $err. The challan is saved on this phone only."
            if (err != null) error = "Posted locally, but $err — the challan is saved on this phone."
            pmrs = repo.pendingPmrs(date)
        }
    }

    if (error != null) {
        AlertDialog(
            onDismissRequest = { error = null; scanText = "" },
            confirmButton = { TextButton(onClick = { error = null; scanText = "" }) { Text("OK") } },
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
                        Text(
                            if (totalTab) "All ${productBatches.size} batches" else "${s.pmrNo} · Batch ${s.batchNo}",
                            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else Text(if (submittedMode) "Submitted Stock Issue" else "Pending Stock Issue")
                },
                navigationIcon = {
                    IconButton(onClick = {
                        if (result == null && sel != null) { sel = null; selProduct = null; scanText = ""; totalTab = false } else onBack()
                    }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp)) {
            when {
                result != null -> Column {
                    if (queueBusy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 6.dp))
                    if (queueMsg.isNotEmpty()) Text(
                        queueMsg,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (queueMsg.startsWith("✗")) PendingRed else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 6.dp),
                    )
                    ResultSticker("STOCK ISSUE · CHALLAN", result!!, sel!!.bomName, "${sel!!.pmrNo} · Batch ${sel!!.batchNo}",
                    scans.map { "${it.batchCode} — ${fmtQty(it.qty)}" }) {
                    scans.clear(); sel = null; selProduct = null; result = null; totalTab = false
                    queueMsg = ""
                    scope.launch { pmrs = repo.pendingPmrs(date) }
                    }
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
                    // How fresh the PMR list is, and a manual pull from PACT.
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            when {
                                pfBusy -> "Refreshing PMRs from PACT… (1–3 min)"
                                pfAge == null -> "PMRs from PACT"
                                pfAge!! < 1 -> "PMRs from PACT · updated just now"
                                pfAge!! < 60 -> "PMRs from PACT · updated ${pfAge} min ago"
                                else -> "PMRs from PACT · updated ${pfAge!! / 60} h ago"
                            },
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(enabled = !pfBusy, onClick = { pfTick++ }) { Text(if (pfBusy) "Refreshing…" else "Refresh") }
                    }
                    if (pfBusy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(bottom = 4.dp))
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
                                onClick = { selProduct = name; sel = batches.minByOrNull { it.batchNo }; scanText = ""; totalTab = false },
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
                                    selected = !totalTab && keyOf(p) == selKey,
                                    onClick = { totalTab = false; sel = p; scanText = ""; expanded = null },
                                    label = { Text("Batch ${p.batchNo}") },
                                    modifier = Modifier.padding(end = 8.dp),
                                )
                            }
                            // Last tab: all batches together.
                            FilterChip(
                                selected = totalTab,
                                onClick = { totalTab = true; scanText = ""; expanded = null },
                                label = {
                                    Text("Total" + if (outTotal > 0) " ${fmtQty(outTotal)}${if (outUom.isNotEmpty()) " $outUom" else ""}" else "")
                                },
                                modifier = Modifier.padding(end = 8.dp),
                            )
                        }
                    }
                    // PMR Item Group = the group most of its issuable items fall in (from product master).
                    val groupCounts = StockCore.issuableItems(sel!!.items)
                        .groupingBy { StockCore.itemGroupFor(categories[it.materialCode]) }.eachCount()
                    val pmrGroup = groupCounts.maxByOrNull { it.value }?.key ?: "—"
                    Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Item Group: $pmrGroup", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, maxLines = 1)
                        Spacer(Modifier.width(8.dp))
                        // Where the scannable lots came from, and how old the ERP snapshot is.
                        val synced = repo.lotsSyncedAt?.take(16)?.replace("T", " ")
                        Text(
                            when {
                                lotsBusy -> "Stock: loading…"
                                lotsReady -> "Stock: " + (synced ?: "loaded")
                                else -> "Stock: not loaded"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (lotsReady || lotsBusy) MaterialTheme.colorScheme.onSurfaceVariant else PendingRed,
                            maxLines = 1,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        // Always offer the sync: a batch produced in-house an hour ago is not in the
                        // snapshot until the worker re-reads PACT, and without this the operator would
                        // have to find someone with the dashboard open.
                        TextButton(
                            enabled = !lotsBusy,
                            onClick = {
                                scope.launch {
                                    lotsBusy = true
                                    val before = repo.lotsSyncedAt
                                    val queued = repo.requestStockSync()
                                    if (!queued) {
                                        lotsReady = repo.loadLots(force = true)
                                        lotsBusy = false
                                        if (!lotsReady) error = "Could not reach the stock sync. Check the connection and try again."
                                        return@launch
                                    }
                                    // The worker takes a minute or two; poll until the snapshot moves.
                                    var moved = false
                                    for (i in 0 until 12) {
                                        kotlinx.coroutines.delay(15_000)
                                        repo.loadLots(force = true)
                                        if (repo.lotsSyncedAt != before) { moved = true; break }
                                    }
                                    lotsReady = repo.lotsLoaded
                                    lotsBusy = false
                                    if (!moved) error = "Sync queued, but the stock snapshot has not refreshed yet. Give it a minute and tap Sync stock again."
                                }
                            },
                        ) { Text(if (lotsBusy) "Syncing…" else "Sync", maxLines = 1) }
                    }
                    // Scan bar at the TOP of the table (operator ask, 2026-12-05). Scanning works on a
                    // batch tab AND on Total; only Post (at the bottom) stays per batch.
                    if (!submittedMode) {
                        val scanFocus = remember { FocusRequester() }
                        val keyboard = LocalSoftwareKeyboardController.current
                        // Park focus in the scan box whenever the screen settles, so a scan registers
                        // without anyone tapping anything. The soft keyboard does NOT open for that
                        // (showKeyboardOnFocus = false); tapping the box opens it to type a code by hand.
                        LaunchedEffect(sel, totalTab, error, submittedMode) {
                            if (error == null) { runCatching { scanFocus.requestFocus() }; keyboard?.hide() }
                        }
                        // A wedge commits the whole barcode in one go. Once the box stops changing,
                        // run the validations and add it — no Add press, no Enter suffix needed.
                        LaunchedEffect(scanText) {
                            val code = scanText.trim()
                            if (code.length >= 6 && error == null) {
                                kotlinx.coroutines.delay(300)
                                if (scanText.trim() == code) registerScanned(code)
                            }
                        }
                        Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = scanText,
                                onValueChange = { v ->
                                    // Wedges that end the barcode with a newline submit it straight away.
                                    if (v.endsWith("\n") || v.endsWith("\r")) registerScanned(v.trim()) else scanText = v
                                },
                                modifier = Modifier.weight(1f).focusRequester(scanFocus).onFocusChanged { manualFocused = it.isFocused }, singleLine = true,
                                label = { Text("Scan or type batch code") },
                                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                                    capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.Characters,
                                    showKeyboardOnFocus = false,
                                ),
                                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { registerScanned(scanText) }),
                            )
                            Spacer(Modifier.width(8.dp))
                            OutlinedButton(onClick = { registerScanned(scanText) }) { Text("Add") }
                        }
                    }
                    HeaderRow()
                    // NOTE: there is deliberately no hidden key-event sink here. The Honeywell wedge
                    // injects the barcode as TEXT into the focused input (InputConnection), not as key
                    // events, so only a real text field can receive it — see the scan box above, which
                    // is kept focused with the soft keyboard hidden.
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
                                    Modifier.fillMaxWidth()
                                        .clickable { expanded = if (isOpen) null else v.materialCode }
                                        .padding(vertical = 10.dp),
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
                                    UomCell(v.uom)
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
                    // Scanning works on a batch tab AND on Total. Only Post stays per batch,
                    // because each batch is its own PMR and its own challan.
                    if (!submittedMode) {
                        // Post only when EVERY raw line is fully issued, not just the visible ones.
                        if (!totalTab) {
                            // Post what has been scanned: a batch can go out over several challans, and
                            // what is still owed stays owed for the next one.
                            val lines = scans.map { it.materialCode }.distinct().size
                            val left = views.count { it.pendingQty > 0 }
                            Button(onClick = { onPost() }, enabled = lines > 0, modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
                                Text(
                                    when {
                                        lines == 0 -> "Scan an item to post"
                                        left == 0 -> "Post → Challan ($lines line${if (lines == 1) "" else "s"})"
                                        else -> "Post $lines scanned · $left still owed"
                                    }
                                )
                            }
                        } else {
                            val left = productBatches.count { b -> StockCore.issuableItems(b.items).any { pendingOf(b, it.materialCode) > 0 } }
                            Text(
                                if (left == 0) "All batches scanned — open a batch tab to Post its challan."
                                else "$left batch${if (left == 1) "" else "es"} still owed — open a batch tab to Post.",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                            )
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
        UomCell("UOM", bold = true)
        NumCell("PMR", bold = true); NumCell("Scan", bold = true); NumCell("Pending", bold = true)
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.NumCell(text: String, color: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurface, bold: Boolean = false) {
    Text(text, Modifier.width(58.dp), color = color, textAlign = TextAlign.End, fontSize = 13.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal, maxLines = 1)
}

/** Unit of measure of a line (the PMR's request unit: Gms, Nos, ML …). */
@Composable
private fun androidx.compose.foundation.layout.RowScope.UomCell(text: String, bold: Boolean = false) {
    Text(text, Modifier.width(44.dp), textAlign = TextAlign.End, fontSize = 12.sp, maxLines = 1,
        color = if (bold) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal)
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
