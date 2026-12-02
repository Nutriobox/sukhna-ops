package com.nutriobox.dutyallocation.ui.breaks

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BreakHomeScreen(
    viewModel: BreakViewModel,
    isAdmin: Boolean,
    onBack: () -> Unit
) {
    val now by viewModel.now.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    // Schedule & Alarm are admin-only config; everyone else gets view-only tabs.
    val tabs = if (isAdmin) listOf("Live", "Schedule", "Report", "Alarm") else listOf("Live", "Report")
    val current = tab.coerceIn(0, tabs.lastIndex)

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Washroom Break", style = MaterialTheme.typography.titleLarge)
                        Text(
                            "${now.format(ClockSecFmt)} · live",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            TabRow(
                selectedTabIndex = current,
                containerColor = MaterialTheme.colorScheme.background
            ) {
                tabs.forEachIndexed { i, title ->
                    Tab(
                        selected = current == i,
                        onClick = { tab = i },
                        text = { Text(title, style = MaterialTheme.typography.titleSmall) }
                    )
                }
            }
            when (tabs[current]) {
                "Schedule" -> BreakSchedulePanel(viewModel)
                "Report" -> BreakReportPanel(viewModel)
                "Alarm" -> AlarmPanel(viewModel)
                else -> BreakLivePanel(viewModel)
            }
        }
    }
}
