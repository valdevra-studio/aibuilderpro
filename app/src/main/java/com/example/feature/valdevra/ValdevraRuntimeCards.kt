package com.example.feature.valdevra

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Timeline
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.IndigoSpark
import com.example.ui.theme.RoseError
import com.valdevra.sdk.hooks.ValdevraLifecycleEvent
import com.valdevra.sdk.patch.PatchSnapshot
import com.valdevra.sdk.session.ValdevraSessionRecord
import com.valdevra.sdk.session.ValdevraSessionStatus

@Composable
internal fun SessionsRuntimeCard(
    sessions: List<ValdevraSessionRecord>,
    onClearSessions: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.History, contentDescription = null, tint = IndigoSpark, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Agent Sessions (${sessions.size})", style = MaterialTheme.typography.titleSmall)
                }
                if (sessions.isNotEmpty()) {
                    TextButton(onClick = onClearSessions, modifier = Modifier.testTag("eco_clear_sessions_button")) {
                        Text("Clear")
                    }
                }
            }
            if (sessions.isEmpty()) {
                Text(
                    "No recorded agent sessions yet. Run an agent to track checkpoints and reported tokens.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                sessions.take(6).forEach { s ->
                    val statusColor = when (s.status) {
                        ValdevraSessionStatus.COMPLETED -> EmeraldSuccess
                        ValdevraSessionStatus.ACTIVE -> ElectricCyan
                        ValdevraSessionStatus.PAUSED -> AmberWarning
                        ValdevraSessionStatus.FAILED, ValdevraSessionStatus.CANCELLED -> RoseError
                    }
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, statusColor.copy(alpha = 0.45f))
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(s.status.label, style = MaterialTheme.typography.labelSmall, color = statusColor)
                                Text(
                                    "v${s.checkpointVersion} · ${s.stepCount} step(s) · ${s.tokensReported} tok",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                s.objective,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun PatchSnapshotsCard(
    snapshots: List<PatchSnapshot>,
    canRollback: Boolean,
    onRollback: (PatchSnapshot) -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Restore, contentDescription = null, tint = EmeraldSuccess, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Safe Patch Snapshots (${snapshots.size})", style = MaterialTheme.typography.titleSmall)
            }
            if (snapshots.isEmpty()) {
                Text(
                    "No safe patches recorded yet. Applied incremental patches appear here with diffs and rollback.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                snapshots.take(6).forEach { snap ->
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    snap.relativePath,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = ElectricCyan,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    "+${snap.linesAdded}/-${snap.linesRemoved}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = AmberWarning
                                )
                            }
                            Text(snap.description, style = MaterialTheme.typography.bodySmall)
                            if (snap.diffPreview.isNotBlank()) {
                                Text(
                                    snap.diffPreview.lines().take(6).joinToString("\n"),
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (canRollback) {
                                OutlinedButton(
                                    onClick = { onRollback(snap) },
                                    modifier = Modifier.testTag("eco_rollback_patch_${snap.id}")
                                ) {
                                    Text("Rollback Snapshot")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun LifecycleEventsCard(
    events: List<ValdevraLifecycleEvent>,
    onClearEvents: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Timeline, contentDescription = null, tint = ElectricCyan, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Lifecycle Hook Events (${events.size})", style = MaterialTheme.typography.titleSmall)
                }
                if (events.isNotEmpty()) {
                    TextButton(onClick = onClearEvents, modifier = Modifier.testTag("eco_clear_events_button")) {
                        Text("Clear")
                    }
                }
            }
            if (events.isEmpty()) {
                Text(
                    "No lifecycle hook events emitted yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                events.take(8).forEach { evt ->
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, (if (evt.success) EmeraldSuccess else RoseError).copy(alpha = 0.45f))
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                "${evt.type.label} · ${evt.subject}",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (evt.success) EmeraldSuccess else RoseError
                            )
                            if (evt.detail.isNotBlank()) {
                                Text(
                                    evt.detail,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
