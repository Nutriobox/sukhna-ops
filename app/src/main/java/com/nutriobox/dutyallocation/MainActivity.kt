package com.nutriobox.dutyallocation

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.nutriobox.dutyallocation.data.stock.PactJobTracker
import com.nutriobox.dutyallocation.ui.components.PactJobBar
import com.nutriobox.dutyallocation.ui.navigation.AppNavGraph
import com.nutriobox.dutyallocation.ui.theme.DutyTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        PactJobTracker.init(applicationContext)
        setContent {
            DutyTheme {
                val jobs by PactJobTracker.jobs.collectAsState()
                Column(Modifier.fillMaxSize()) {
                    // PACT progress strip on top of every screen (only while a challan is tracked).
                    PactJobBar()
                    // The strip already sits under the status bar, so screens below must not pad for it again.
                    Box(
                        Modifier.weight(1f).then(
                            if (jobs.isNotEmpty()) Modifier.consumeWindowInsets(WindowInsets.statusBars) else Modifier
                        )
                    ) { AppNavGraph() }
                }
            }
        }
    }
}
