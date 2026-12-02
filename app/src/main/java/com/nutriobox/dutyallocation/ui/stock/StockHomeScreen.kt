package com.nutriobox.dutyallocation.ui.stock

import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ListAlt
import androidx.compose.material.icons.filled.EditCalendar
import androidx.compose.material.icons.filled.Factory
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nutriobox.dutyallocation.data.stock.EffectiveRules
import com.nutriobox.dutyallocation.ui.components.PressableCard
import com.nutriobox.dutyallocation.ui.theme.DutyColors
import com.nutriobox.dutyallocation.ui.theme.dutyColorsFor

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StockHomeScreen(
    rules: EffectiveRules,
    isAdmin: Boolean,
    onIssue: () -> Unit,
    onPlan: () -> Unit,
    onSubmitted: () -> Unit,
    onWip: () -> Unit,
    onReport: () -> Unit,
    onSettings: () -> Unit,
    onBack: () -> Unit,
) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Sukhna Job & Issuance", style = MaterialTheme.typography.titleLarge)
                        Text("Production jobs & stock issue", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp).verticalScroll(rememberScrollState())) {
            ValidationChip(rules)
            Spacer(Modifier.height(14.dp))
            Tile("Stock Issue", "Scan batch codes against a pending PMR", Icons.Filled.Inventory2, dutyColorsFor(0), onIssue)
            Spacer(Modifier.height(14.dp))
            Tile("Plan Production (Job + PMR)", "Pick BOMs, set batches, submit to PACT", Icons.Filled.EditCalendar, dutyColorsFor(1), onPlan)
            Spacer(Modifier.height(14.dp))
            Tile("Submitted", "Track Job / PMR numbers from PACT", Icons.AutoMirrored.Filled.ListAlt, dutyColorsFor(2), onSubmitted)
            Spacer(Modifier.height(14.dp))
            Tile("WIP Punch", "Punch WIP output per Job / Batch", Icons.Filled.Factory, dutyColorsFor(3), onWip)
            Spacer(Modifier.height(14.dp))
            Tile("Stock Report", "Date-wise ideal / punched / pending", Icons.Filled.TableChart, dutyColorsFor(4), onReport)
            if (isAdmin) {
                Spacer(Modifier.height(14.dp))
                Tile("Validation Settings", "FIFO & near-expiry rules (admin)", Icons.Filled.Settings, dutyColorsFor(5), onSettings)
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
private fun Tile(title: String, subtitle: String, icon: ImageVector, colors: DutyColors, onClick: () -> Unit) {
    PressableCard(
        onClick = onClick,
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = colors.container, contentColor = colors.onContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(modifier = Modifier.fillMaxWidth().padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier.size(50.dp).background(MaterialTheme.colorScheme.surface, RoundedCornerShape(15.dp)),
                contentAlignment = Alignment.Center,
            ) { Icon(icon, contentDescription = null, tint = colors.accent, modifier = Modifier.size(27.dp)) }
            Spacer(Modifier.size(16.dp))
            Column {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(2.dp))
                Text(subtitle, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
