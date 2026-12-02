package com.nutriobox.dutyallocation.ui.stock

import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.Divider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.nutriobox.dutyallocation.data.stock.ProductionRow
import com.nutriobox.dutyallocation.data.stock.StockCore
import com.nutriobox.dutyallocation.data.stock.StockRepository
import com.nutriobox.dutyallocation.ui.theme.Fresh

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProductionTrackingScreen(repo: StockRepository, onBack: () -> Unit) {
    var date by remember { mutableStateOf(StockCore.today()) }
    var rows by remember { mutableStateOf<List<ProductionRow>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    LaunchedEffect(date) { loading = true; rows = repo.productionRows(date); loading = false }
    val ddmmyyyy = date.split("-").reversed().joinToString("/")

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Sukhna Production Tracking", style = MaterialTheme.typography.titleLarge, maxLines = 1)
                        Text("Stage-1 input · ideal · pending", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { date = StockCore.addDays(date, -1) }) { Icon(Icons.Filled.ChevronLeft, "Previous day") }
                Text(ddmmyyyy, Modifier.weight(1f), textAlign = TextAlign.Center, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                IconButton(onClick = { date = StockCore.addDays(date, 1) }) { Icon(Icons.Filled.ChevronRight, "Next day") }
                TextButton(onClick = { date = StockCore.today() }) { Text("Today") }
            }
            Spacer(Modifier.height(8.dp))
            when {
                loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                    Text("Loading…", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 24.dp))
                }
                rows.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                    Text("No production for $ddmmyyyy.", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 24.dp))
                }
                else -> Row(Modifier.horizontalScroll(rememberScrollState())) {
                    Column {
                        Row(Modifier.padding(vertical = 8.dp)) {
                            H("Product", 170); H("Stage-1 input", 110); H("Ideal", 90); H("Pending", 80)
                        }
                        Divider()
                        Column(Modifier.verticalScroll(rememberScrollState())) {
                            rows.forEach { r ->
                                Row(Modifier.padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(r.productName, Modifier.width(170.dp), fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                                    C("${fmtQty(r.stage1Input)} ${r.stage1Unit}", 110)
                                    C("${fmtQty(r.ideal)} ${r.idealUnit}", 90, Fresh, true)
                                    C(fmtQty(r.pending), 80, if (r.pending > 0) PendingRed else Fresh, true)
                                }
                                Divider()
                            }
                            val tIn = rows.sumOf { it.stage1Input }; val tId = rows.sumOf { it.ideal }; val tPe = rows.sumOf { it.pending }
                            Row(Modifier.padding(vertical = 10.dp)) {
                                Text("Total · ${rows.size}", Modifier.width(170.dp), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall)
                                C(fmtQty(tIn), 110, bold = true); C(fmtQty(tId), 90, bold = true); C(fmtQty(tPe), 80, bold = true)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun H(text: String, w: Int) = Text(text, Modifier.width(w.dp), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)

@Composable
private fun C(text: String, w: Int, color: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurface, bold: Boolean = false) =
    Text(text, Modifier.width(w.dp), color = color, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal, style = MaterialTheme.typography.bodySmall)
