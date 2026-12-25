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
import com.valdevra.sdk.codegen.CodegenBuildTelemetry
import com.valdevra.sdk.codegen.CodegenTelemetrySummary
import com.valdevra.sdk.hooks.ValdevraLifecycleEvent
import com.valdevra.sdk.patch.PatchSnapshot
import com.valdevra.sdk.routing.ProviderHealthRecord
import com.valdevra.sdk.routing.ProviderHealthStatus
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

@Composable
internal fun FastCodegenTelemetryCard(
    summary: CodegenTelemetrySummary,
    recentBuilds: List<CodegenBuildTelemetry>
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Fast Codegen Engine (${summary.totalBuilds} build(s))", style = MaterialTheme.typography.titleSmall, color = ElectricCyan)
            Text(
                "Files: ${summary.totalFilesGenerated} · Avg: ${summary.averageBuildMs}ms · Last Tier: ${summary.lastTier}",
                style = MaterialTheme.typography.bodySmall
            )
            Text(
                "Zero-token wins: ${summary.totalAutoRepairs} auto-repair(s) · ${summary.totalSkeletonFiles} skeleton file(s)",
                style = MaterialTheme.typography.labelSmall,
                color = EmeraldSuccess
            )
            if (recentBuilds.isEmpty()) {
                Text(
                    "No autonomous builds recorded in this session yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                recentBuilds.take(5).forEach { b ->
                    val statusColor = if (b.gatePassed) EmeraldSuccess else AmberWarning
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
                                Text(b.projectName, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                Text("${b.qualityScore}/100", style = MaterialTheme.typography.labelSmall, color = statusColor)
                            }
                            Text(
                                "${b.tier.label} · ${b.filesGenerated} files · ${b.durationMs}ms · ${b.parallelBatches} parallel",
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

@Composable
internal fun ProviderHealthCard(
    healthRecords: List<ProviderHealthRecord>,
    onResetHealth: () -> Unit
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
                Text("Provider Health (${healthRecords.size})", style = MaterialTheme.typography.titleSmall, color = IndigoSpark)
                if (healthRecords.isNotEmpty()) {
                    TextButton(onClick = onResetHealth, modifier = Modifier.testTag("eco_reset_health_button")) {
                        Text("Reset")
                    }
                }
            }
            if (healthRecords.isEmpty()) {
                Text(
                    "No provider calls recorded yet. Health and latency appear here live as AI calls run.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                healthRecords.forEach { h ->
                    val statusColor = when (h.status) {
                        ProviderHealthStatus.HEALTHY -> EmeraldSuccess
                        ProviderHealthStatus.DEGRADED -> AmberWarning
                        ProviderHealthStatus.UNAVAILABLE -> RoseError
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
                                Text(h.providerId, style = MaterialTheme.typography.labelMedium)
                                Text("${h.status.label} · ${h.lastLatencyMs}ms", style = MaterialTheme.typography.labelSmall, color = statusColor)
                            }
                            if (h.consecutiveFailures > 0 || !h.lastError.isNullOrBlank()) {
                                Text(
                                    "Failures: ${h.consecutiveFailures}" + (h.lastError?.let { " · $it" }.orEmpty()),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = RoseError,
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
