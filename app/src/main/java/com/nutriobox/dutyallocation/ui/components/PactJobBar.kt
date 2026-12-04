package com.nutriobox.dutyallocation.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nutriobox.dutyallocation.data.stock.PactJob
import com.nutriobox.dutyallocation.data.stock.PactJobTracker
import kotlinx.coroutines.delay

private val PostedGreen = Color(0xFF2E7D32)
private val FailedRed = Color(0xFFC62828)

/**
 * App-wide strip above every screen: one row per Stock Issue challan sent to PACT, with the
 * robot's percentage and current step. A posted job disappears 10 s after it finishes; a failed
 * one stays (red) until tapped. Draws nothing when no job is being tracked.
 */
@Composable
fun PactJobBar(modifier: Modifier = Modifier) {
    val jobs by PactJobTracker.jobs.collectAsState()
    val active = jobs.isNotEmpty()
    // Poll while anything is unfinished; tick once a second so finished jobs leave on time.
    LaunchedEffect(active) {
        var n = 0
        while (active) {
            if (n % 4 == 0) PactJobTracker.poll()
            PactJobTracker.expire()
            n++; delay(1_000)
        }
    }
    AnimatedVisibility(visible = active, modifier = modifier) {
        Column(
            Modifier.fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 6.dp),
        ) {
            jobs.forEach { JobRow(it) }
        }
    }
}

@Composable
private fun JobRow(j: PactJob) {
    val color = when (j.status) {
        "posted" -> PostedGreen
        "error", "cancelled" -> FailedRed
        else -> MaterialTheme.colorScheme.primary
    }
    Column(
        Modifier.fillMaxWidth()
            .then(if (j.status == "error" || j.status == "cancelled") Modifier.clickable { PactJobTracker.dismiss(j.id) } else Modifier)
            .padding(vertical = 3.dp),
    ) {
        Row(Modifier.fillMaxWidth()) {
            Text(
                "PACT · ${j.title}", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                when (j.status) { "posted" -> "100%"; "error" -> "Failed"; "cancelled" -> "Cancelled"; else -> "${j.pct}%" },
                style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = color,
            )
        }
        Spacer(Modifier.height(3.dp))
        LinearProgressIndicator(
            progress = { if (j.status == "posted") 1f else j.pct / 100f },
            modifier = Modifier.fillMaxWidth().height(5.dp),
            color = color,
            trackColor = MaterialTheme.colorScheme.surface,
        )
        Text(
            if (j.status == "error") "${j.step} · tap to close" else j.step,
            style = MaterialTheme.typography.labelSmall, color = if (j.status == "error") FailedRed else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp),
        )
    }
}
