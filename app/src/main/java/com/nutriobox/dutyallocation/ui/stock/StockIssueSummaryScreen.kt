package com.nutriobox.dutyallocation.ui.stock

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nutriobox.dutyallocation.data.stock.StockCore
import com.nutriobox.dutyallocation.data.stock.StockPmr
import com.nutriobox.dutyallocation.data.stock.StockRepository
import com.nutriobox.dutyallocation.ui.theme.Fresh

/** One product's need for one material (all its PMRs that day): a row under an item in the table. */
private data class SumLine(val product: String, val sub: String, val required: Double, val issued: Double) {
    val pending get() = maxOf(0.0, required - issued)
}

/** One material of the chosen department: its PMR rows and their total. */
private data class SumItem(val name: String, val uom: String, val lines: List<SumLine>) {
    val required get() = lines.sumOf { it.required }
    val issued get() = lines.sumOf { it.issued }
    val pending get() = lines.sumOf { it.pending }
}

/**
 * Department-wise Stock Issue Summary.
 *  1. Date first: the latest production date (not after today) in the PACT Process Flow Report
 *     comes up by itself; the arrows step to older / newer dates that have PMR lines.
 *  2. Then the department: the departments with lines on that date, where a material's department
 *     is its Group in the PACT product master (RM-Dry Store, RM-Chiller, RM-Cold Store, RM-PM …).
 *  3. Table: Item → each product whose PMRs ask for it · UOM · Required · Issued · Pending,
 *     with a Total row per item. Quantities come from the Process Flow Report feed;
 *     challans posted from this phone that PACT has not processed yet count as issued.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StockIssueSummaryScreen(repo: StockRepository, onBack: () -> Unit) {
    var categories by remember { mutableStateOf<Map<String, String>?>(null) }
    var groups by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var codesByDate by remember { mutableStateOf<Map<String, Set<String>>?>(null) }
    var dept by remember { mutableStateOf<String?>(null) }
    var date by remember { mutableStateOf<String?>(null) }
    var pmrs by remember { mutableStateOf<List<StockPmr>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val c = repo.productCategories()
        groups = repo.productGroups()
        categories = c
        codesByDate = repo.requestCodesByDate()
    }
    val cats = categories ?: emptyMap()
    // Department = the product's Group in the PACT product master (RM-Dry Store, RM-Chiller, RM-PM …).
    // A product with no Group (or before the feed carries the column) falls back to Dry / Cold Store.
    fun deptOf(code: String) = groups[code] ?: StockCore.itemGroupFor(cats[code])
    // Output lines (WIP / FG) are produced, not issued: never part of a department's issue.
    fun isOutputCode(code: String) = code.trim().uppercase().let { it.startsWith("WP") || it.startsWith("FG") || it.startsWith("WN") }

    val ready = categories != null && codesByDate != null
    // Production dates in the Process Flow feed that have something to issue, newest first.
    val dates = if (!ready) emptyList() else
        codesByDate!!.filter { (_, codes) -> codes.any { !isOutputCode(it) } }.keys.sortedDescending()
    // Departments (product-master Group) that have PMR lines on the chosen date.
    val departments = if (!ready || date == null) emptyList() else
        (codesByDate!![date] ?: emptySet()).asSequence().filterNot { isOutputCode(it) }.map { deptOf(it) }.distinct().sorted().toList()

    // The latest date (not after today) comes up by itself once the feed has loaded.
    LaunchedEffect(ready) {
        if (ready && date == null) {
            val today = StockCore.today()
            date = dates.firstOrNull { it <= today } ?: dates.firstOrNull()
        }
    }
    // A department that has nothing on the newly chosen date is cleared.
    LaunchedEffect(date, ready) {
        if (ready && dept != null && dept !in departments) dept = null
    }
    LaunchedEffect(date) {
        val d = date ?: return@LaunchedEffect
        loading = true
        pmrs = repo.allPmrs(d)
        loading = false
    }

    val items: List<SumItem> = if (dept == null || date == null) emptyList() else
        pmrs.flatMap { p -> StockCore.issuableItems(p.items).filter { deptOf(it.materialCode) == dept }.map { p to it } }
            .groupBy { (_, it) -> it.materialCode + "|" + it.uom.trim().lowercase() }
            .map { (_, list) ->
                val first = list.first().second
                SumItem(
                    name = first.materialName.ifBlank { first.materialCode },
                    uom = first.uom,
                    // One row per PRODUCT (its batches / PMRs summed), like the paper summary:
                    // Salt → Aloo Tikki, Galouti, Momo. The PMR numbers stay underneath.
                    lines = list.groupBy { (p, _) -> p.bomName }.map { (product, rows) ->
                        val nos = rows.map { (p, _) -> p.pmrNo }.distinct()
                        SumLine(
                            product = product,
                            sub = if (nos.size == 1) "PMR ${nos[0]}" else "${nos.size} PMRs · ${nos.first()} …",
                            required = rows.sumOf { (_, it) -> it.pmrQty },
                            issued = rows.sumOf { (p, it) -> it.issuedQty + repo.postedQty(p.pmrNo, it.materialCode) },
                        )
                    }.sortedBy { it.product },
                )
            }
            .sortedBy { it.name.lowercase() }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Stock Issue Summary", style = MaterialTheme.typography.titleLarge)
                        Text("Department-wise", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp)) {
            // 1) Date — the latest one comes up by itself; arrows move between dates that have PMR lines.
            Text("Date", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
            if (!ready) {
                Text("Loading PMRs from PACT…", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 8.dp))
                return@Column
            }
            if (dates.isEmpty()) {
                Text("No PMR lines in the PACT feed.", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 8.dp))
                return@Column
            }
            val idx = dates.indexOf(date)
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(enabled = idx >= 0 && idx < dates.size - 1, onClick = { date = dates[idx + 1] }) { Icon(Icons.Filled.ChevronLeft, "Older date") }
                Text(
                    date?.split("-")?.reversed()?.joinToString("/") ?: "No dates",
                    Modifier.weight(1f), textAlign = TextAlign.Center, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium,
                )
                IconButton(enabled = idx > 0, onClick = { date = dates[idx - 1] }) { Icon(Icons.Filled.ChevronRight, "Newer date") }
            }

            // 2) Department — the ones with PMR lines on that date.
            Text("Department", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 4.dp)) {
                departments.forEach { d ->
                    FilterChip(selected = dept == d, onClick = { dept = d }, label = { Text(d) }, modifier = Modifier.padding(end = 8.dp))
                }
            }
            if (dept == null) {
                Text("Choose a department to see its stock issue.", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 16.dp))
                return@Column
            }

            // 3) Table
            if (loading) {
                Text("Loading…", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 16.dp)); return@Column
            }
            if (items.isEmpty()) {
                Text("Nothing to issue for $dept on this date.", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 16.dp)); return@Column
            }
            val owed = items.count { it.pending > 0 }
            Text(
                "${items.size} item${if (items.size == 1) "" else "s"} · " +
                    if (owed == 0) "all issued" else "$owed still pending",
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 4.dp),
            )
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Text("Item / PMR", Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                Cell("UOM", 40, bold = true); Cell("Required", bold = true); Cell("Issued", bold = true); Cell("Pending", bold = true)
            }
            HorizontalDivider()
            LazyColumn(Modifier.weight(1f)) {
                items(items) { it_ ->
                    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                        Text(it_.name, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
                        it_.lines.forEach { l ->
                            Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f).padding(start = 8.dp)) {
                                    Text(l.product, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    Text(l.sub, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                                }
                                Cell(it_.uom, 40, muted = true)
                                Cell(fmtQty(l.required)); Cell(fmtQty(l.issued))
                                Cell(fmtQty(l.pending), color = if (l.pending > 0) PendingRed else Fresh, bold = true)
                            }
                        }
                        if (it_.lines.size > 1) {
                            HorizontalDivider(Modifier.padding(top = 6.dp))
                            Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                                Text("Total", Modifier.weight(1f).padding(start = 8.dp), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                Cell(it_.uom, 40, bold = true)
                                Cell(fmtQty(it_.required), bold = true); Cell(fmtQty(it_.issued), bold = true)
                                Cell(fmtQty(it_.pending), color = if (it_.pending > 0) PendingRed else Fresh, bold = true)
                            }
                        }
                    }
                    HorizontalDivider()
                }
                item { Spacer(Modifier.height(16.dp)) }
            }
        }
    }
}

@Composable
private fun RowScope.Cell(text: String, widthDp: Int = 60, bold: Boolean = false, muted: Boolean = false, color: Color = Color.Unspecified) {
    Text(
        text, Modifier.width(widthDp.dp), textAlign = TextAlign.End, fontSize = 12.sp, maxLines = 1,
        fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
        color = if (color != Color.Unspecified) color else if (muted) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
    )
}
