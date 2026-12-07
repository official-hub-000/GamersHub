package com.aistudio.gamershub.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.aistudio.gamershub.R
import com.aistudio.gamershub.data.model.DownloadStatus
import com.aistudio.gamershub.data.model.DownloadTaskState
import com.aistudio.gamershub.ui.components.HubCard
import com.aistudio.gamershub.ui.components.PillBadge
import com.aistudio.gamershub.ui.theme.EmberOrange
import com.aistudio.gamershub.ui.theme.FreePromoGreen
import com.aistudio.gamershub.ui.theme.WarningAmber

@Composable
fun DownloadsScreen(
    tasks: List<DownloadTaskState>,
    onBack: () -> Unit,
    onCancelTask: (String) -> Unit,
    onClearCompleted: () -> Unit
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("downloads_screen"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        item {
            Row(
                modifier = Modifier
                    .widthIn(max = 960.dp)
                    .fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("downloads_back_button")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.cd_back))
                    }
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.downloads_title), style = MaterialTheme.typography.titleLarge)
                }
                if (tasks.any { it.status != DownloadStatus.ACTIVE }) {
                    OutlinedButton(onClick = onClearCompleted, modifier = Modifier.testTag("clear_downloads_button")) {
                        Icon(Icons.Filled.DeleteSweep, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Clear")
                    }
                }
            }
        }

        if (tasks.isEmpty()) {
            item {
                HubCard(modifier = Modifier.widthIn(max = 960.dp)) {
                    Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Download Queue Empty", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Active and completed component or game package downloads appear here with live foreground notification progress.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        } else {
            items(tasks, key = { it.id }) { task ->
                val statusColor = when (task.status) {
                    DownloadStatus.ACTIVE -> EmberOrange
                    DownloadStatus.COMPLETED -> FreePromoGreen
                    DownloadStatus.ERROR -> MaterialTheme.colorScheme.error
                    DownloadStatus.CANCELLED -> WarningAmber
                }
                HubCard(modifier = Modifier.widthIn(max = 960.dp)) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(task.title, style = MaterialTheme.typography.titleMedium)
                                Text(task.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                PillBadge(text = task.badge, color = statusColor)
                                if (task.status == DownloadStatus.ACTIVE) {
                                    IconButton(
                                        onClick = { onCancelTask(task.id) },
                                        modifier = Modifier.testTag("cancel_dl_${task.id}")
                                    ) {
                                        Icon(Icons.Filled.Cancel, contentDescription = "Cancel download", tint = MaterialTheme.colorScheme.error)
                                    }
                                }
                            }
                        }
                        if (task.status == DownloadStatus.ACTIVE) {
                            LinearProgressIndicator(
                                progress = { task.progressPct / 100f },
                                modifier = Modifier.fillMaxWidth(),
                                color = EmberOrange
                            )
                        }
                        if (task.destinationPath.isNotEmpty()) {
                            Text(
                                task.destinationPath,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}
