package com.nutriobox.dutyallocation.ui.breaks

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.rememberCoroutineScope
import com.nutriobox.dutyallocation.data.alarm.AlarmPreview
import com.nutriobox.dutyallocation.data.alarm.AlarmTones
import com.nutriobox.dutyallocation.data.alarm.CustomTone
import kotlinx.coroutines.launch

@Composable
fun AlarmPanel(viewModel: BreakViewModel) {
    val alarm by viewModel.alarm.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) {
            val (name, bytes) = readAudio(context, uri)
            when {
                bytes == null -> Toast.makeText(context, "Couldn't read that file", Toast.LENGTH_SHORT).show()
                bytes.size > 1_500_000 -> Toast.makeText(context, "Too large — use a short clip (under ~1.5 MB)", Toast.LENGTH_LONG).show()
                else -> {
                    viewModel.addCustomTone(name, bytes)
                    Toast.makeText(context, "Tone added", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    fun preview(id: String) = scope.launch { AlarmPreview.preview(context, id, alarm.volume / 100f) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        item {
            Text("Alarm volume", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(
                "Set the siren volume here. The monitor plays at this level and ignores its own volume buttons.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Slider(
                    value = alarm.volume.toFloat(),
                    onValueChange = { viewModel.setAlarmVolumeLocal(it.toInt()) },
                    onValueChangeFinished = { viewModel.saveAlarm() },
                    valueRange = 0f..100f,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(10.dp))
                Text("${alarm.volume}%", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(8.dp))
            Text("Notification tone", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        }

        items(AlarmTones.BUILTIN, key = { it.first }) { (id, label) ->
            ToneRow(
                name = label,
                selected = alarm.tone == id,
                onSelect = { viewModel.setAlarmTone(id) },
                onPreview = { preview(id) },
                onDelete = null
            )
        }

        if (alarm.customTones.isNotEmpty()) {
            item {
                Spacer(Modifier.height(6.dp))
                Text("Uploaded tones", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(alarm.customTones, key = { it.id }) { t: CustomTone ->
                ToneRow(
                    name = t.name,
                    selected = alarm.tone == t.id,
                    onSelect = { viewModel.setAlarmTone(t.id) },
                    onPreview = { preview(t.id) },
                    onDelete = { viewModel.removeCustomTone(t.id) }
                )
            }
        }

        item {
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = { picker.launch("audio/*") }, modifier = Modifier.fillMaxWidth()) {
                Text("Upload tone")
            }
            Text(
                "Add a short audio file (a few seconds) as a new tone. It's stored centrally and the monitor will use it.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun ToneRow(
    name: String,
    selected: Boolean,
    onSelect: () -> Unit,
    onPreview: () -> Unit,
    onDelete: (() -> Unit)?
) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = selected, onClick = onSelect)
        Text(
            name,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            modifier = Modifier.weight(1f)
        )
        TextButton(onClick = onPreview) { Text("Play") }
        if (onDelete != null) {
            TextButton(onClick = onDelete) {
                Text("Delete", color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

/** Read a picked audio file's display name (without extension) and bytes. */
private fun readAudio(context: Context, uri: Uri): Pair<String, ByteArray?> {
    var name = "Custom tone"
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) c.getString(idx)?.let { name = it.substringBeforeLast('.') }
            }
        }
    }
    val bytes = runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
    return name to bytes
}
