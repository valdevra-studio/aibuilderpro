package com.example.feature.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.common.BuildProgressState
import com.example.core.common.GenerationStatus
import com.example.core.common.PhaseState
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.IndigoSpark
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.RoseError
import java.text.NumberFormat

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LiveBuildProgressCard(
    progress: BuildProgressState,
    modifier: Modifier = Modifier,
    onPause: () -> Unit = {},
    onResume: () -> Unit = {},
    onCancel: () -> Unit = {},
    onRetry: () -> Unit = {},
    onContinue: () -> Unit = {},
    onViewFiles: () -> Unit = {},
    onOpenProject: () -> Unit = {},
    onOpenDiagnostic: (String, Int) -> Unit = { _, _ -> }
) {
    var expanded by remember(progress.sessionId) {
        mutableStateOf(progress.status == GenerationStatus.RUNNING || progress.status == GenerationStatus.PAUSED)
    }
    var showLogs by remember { mutableStateOf(false) }
    var showErrors by remember { mutableStateOf(false) }

    val animatedFraction by animateFloatAsState(
        targetValue = (progress.progressPercent.coerceIn(0, 100) / 100f),
        animationSpec = tween(durationMillis = 350),
        label = "build_progress_fraction"
    )

    val pulseTransition = rememberInfiniteTransition(label = "phase_pulse")
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(750, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse_alpha"
    )

    val statusColor = when (progress.status) {
        GenerationStatus.RUNNING -> ElectricCyan
        GenerationStatus.PAUSED -> AmberWarning
        GenerationStatus.COMPLETED -> EmeraldSuccess
        GenerationStatus.CANCELLED -> MaterialTheme.colorScheme.onSurfaceVariant
        GenerationStatus.FAILED -> RoseError
        GenerationStatus.IDLE -> MaterialTheme.colorScheme.outline
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize()
            .testTag("live_build_progress_card"),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, statusColor.copy(alpha = 0.45f)),
        tonalElevation = 4.dp
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            // Header row
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(statusColor)
                        .alpha(if (progress.status == GenerationStatus.RUNNING) pulseAlpha else 1f)
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "PROJECT GENERATION",
                        style = MaterialTheme.typography.labelSmall,
                        color = statusColor
                    )
                    Text(
                        text = progress.projectName.ifBlank { "Workspace Project" },
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = statusColor.copy(alpha = 0.14f)
                ) {
                    Text(
                        text = "${progress.progressPercent}%",
                        style = MaterialTheme.typography.labelLarge.copy(fontFamily = JetBrainsMonoFontFamily),
                        color = statusColor,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
                IconButton(
                    onClick = { expanded = !expanded },
                    modifier = Modifier.testTag("progress_expand_toggle")
                ) {
                    Icon(
                        imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = if (expanded) "Collapse progress" else "Expand progress"
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            // Animated Gradient Progress Bar
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(animatedFraction)
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(
                            Brush.horizontalGradient(
                                colors = listOf(ElectricCyan, IndigoSpark, statusColor)
                            )
                        )
                )
            }

            Spacer(Modifier.height(10.dp))

            // Current operation & file
            Text(
                text = progress.currentOperation,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (progress.currentFile.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = progress.currentFile,
                    style = MaterialTheme.typography.labelSmall,
                    color = ElectricCyan,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(Modifier.height(10.dp))

            // Compact meta pills
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                MetaPill(label = progress.frameworkName.ifBlank { "Multi-Framework" })
                if (progress.codegenTierLabel.isNotBlank()) {
                    MetaPill(label = progress.codegenTierLabel)
                }
                if (progress.isProEdition) {
                    MetaPill(label = "PRO EDITION")
                }
                if (progress.isLoopMode) {
                    MetaPill(label = "LOOP ${progress.loopPass.coerceAtLeast(1)}/${progress.maxLoopPasses}")
                }
                if (progress.autoRepairsCount > 0) {
                    MetaPill(label = "+${progress.autoRepairsCount} repaired")
                }
                if (progress.skeletonFilesCount > 0) {
                    MetaPill(label = "+${progress.skeletonFilesCount} skeleton")
                }
                if (progress.qualityScore > 0) {
                    val qColor = when {
                        progress.qualityScore >= 90 -> EmeraldSuccess
                        progress.qualityScore >= 75 -> ElectricCyan
                        else -> AmberWarning
                    }
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = qColor.copy(alpha = 0.16f)
                    ) {
                        Text(
                            text = "Quality ${progress.qualityScore}/100" +
                                if (progress.qualityLabel.isNotBlank()) " • ${progress.qualityLabel}" else "",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = qColor,
                            modifier = Modifier
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                                .testTag("progress_quality_badge"),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (progress.providerName.isNotBlank()) {
                    MetaPill(label = "${progress.providerName} • ${progress.modelName}")
                }
                MetaPill(
                    label = "${progress.filesCreated} created · ${progress.filesModified} mod · ${progress.tokensGenerated} tok"
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(modifier = Modifier.padding(top = 14.dp)) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Spacer(Modifier.height(12.dp))

                    // Development phases
                    Text(
                        text = "Development Phases",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(Modifier.height(8.dp))
                    progress.phases.forEach { phase ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            when (phase.status) {
                                PhaseState.COMPLETED -> Icon(
                                    imageVector = Icons.Rounded.CheckCircle,
                                    contentDescription = "Completed",
                                    tint = EmeraldSuccess,
                                    modifier = Modifier.size(16.dp)
                                )
                                PhaseState.IN_PROGRESS -> Box(
                                    modifier = Modifier
                                        .size(16.dp)
                                        .padding(3.dp)
                                        .clip(CircleShape)
                                        .background(ElectricCyan)
                                        .alpha(pulseAlpha)
                                )
                                PhaseState.FAILED -> Icon(
                                    imageVector = Icons.Rounded.Cancel,
                                    contentDescription = "Failed",
                                    tint = RoseError,
                                    modifier = Modifier.size(16.dp)
                                )
                                PhaseState.PENDING -> Icon(
                                    imageVector = Icons.Rounded.RadioButtonUnchecked,
                                    contentDescription = "Pending",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = phase.title,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = if (phase.status == PhaseState.IN_PROGRESS) FontWeight.SemiBold else FontWeight.Normal,
                                color = when (phase.status) {
                                    PhaseState.COMPLETED -> MaterialTheme.colorScheme.onSurface
                                    PhaseState.IN_PROGRESS -> ElectricCyan
                                    PhaseState.FAILED -> RoseError
                                    PhaseState.PENDING -> MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                    }

                    Spacer(Modifier.height(12.dp))
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Spacer(Modifier.height(12.dp))

                    // Live statistics grid
                    Text(
                        text = "Live Telemetry",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(Modifier.height(8.dp))
                    val fmt = remember { NumberFormat.getIntegerInstance() }
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            StatTile("Created", fmt.format(progress.filesCreated), EmeraldSuccess, Modifier.weight(1f))
                            StatTile("Modified", fmt.format(progress.filesModified), ElectricCyan, Modifier.weight(1f))
                            StatTile("Deleted", fmt.format(progress.filesDeleted), RoseError, Modifier.weight(1f))
                            StatTile("Total", fmt.format(progress.totalFiles), MaterialTheme.colorScheme.onSurface, Modifier.weight(1f))
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            StatTile("Chars", fmt.format(progress.charactersWritten), MaterialTheme.colorScheme.onSurface, Modifier.weight(1f))
                            StatTile("Words", fmt.format(progress.wordsWritten), MaterialTheme.colorScheme.onSurface, Modifier.weight(1f))
                            StatTile("Tokens", fmt.format(progress.tokensGenerated), IndigoSpark, Modifier.weight(1f))
                            StatTile("Rem. Ops", fmt.format(progress.estimatedRemainingOps), MaterialTheme.colorScheme.onSurfaceVariant, Modifier.weight(1f))
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            StatTile(
                                "Errors",
                                fmt.format(progress.errorCount),
                                if (progress.errorCount > 0) RoseError else EmeraldSuccess,
                                Modifier.weight(1f)
                            )
                            StatTile(
                                "Warnings",
                                fmt.format(progress.warningCount),
                                if (progress.warningCount > 0) AmberWarning else MaterialTheme.colorScheme.onSurfaceVariant,
                                Modifier.weight(1f)
                            )
                            StatTile(
                                "Build",
                                progress.buildStatusText,
                                statusColor,
                                Modifier.weight(2f)
                            )
                        }
                    }

                    if (progress.generatedFilePaths.isNotEmpty() && progress.projectId.isNotBlank()) {
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = "Generated Files (tap to inspect)",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(Modifier.height(6.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            progress.generatedFilePaths.takeLast(8).forEach { filePath ->
                                AssistChip(
                                    onClick = { onOpenDiagnostic(filePath, 1) },
                                    label = {
                                        Text(
                                            text = filePath.substringAfterLast('/'),
                                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                )
                            }
                        }
                    }

                    // Inline Logs drawer
                    AnimatedVisibility(visible = showLogs && progress.logs.isNotEmpty()) {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 10.dp),
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.background
                        ) {
                            Column(
                                modifier = Modifier
                                    .heightIn(max = 160.dp)
                                    .verticalScroll(rememberScrollState())
                                    .padding(10.dp)
                            ) {
                                progress.logs.forEach { logLine ->
                                    Text(
                                        text = logLine,
                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }

                    // Inline Errors drawer
                    AnimatedVisibility(visible = showErrors) {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 10.dp),
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.background
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                if (progress.diagnostics.isEmpty() && progress.errorMessage == null) {
                                    Text(
                                        text = "No errors or warnings recorded.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = EmeraldSuccess
                                    )
                                } else {
                                    progress.errorMessage?.let { err ->
                                        Text(
                                            text = "Error: $err",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = RoseError
                                        )
                                    }
                                    progress.diagnostics.take(15).forEach { diag ->
                                        Text(
                                            text = "[${diag.severity.name}] ${diag.filePath}:${diag.line} — ${diag.message}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (diag.severity.name == "ERROR") RoseError else AmberWarning,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable(enabled = progress.projectId.isNotBlank()) {
                                                    onOpenDiagnostic(diag.filePath, diag.line)
                                                }
                                                .padding(vertical = 4.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            // Controls & Quick Navigation
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (progress.status == GenerationStatus.RUNNING) {
                    FilledTonalButton(
                        onClick = onPause,
                        modifier = Modifier.testTag("progress_pause_button")
                    ) {
                        Icon(Icons.Rounded.Pause, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Pause")
                    }
                    OutlinedButton(
                        onClick = onCancel,
                        modifier = Modifier.testTag("progress_cancel_button")
                    ) {
                        Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Cancel")
                    }
                } else if (progress.status == GenerationStatus.PAUSED) {
                    Button(
                        onClick = onResume,
                        modifier = Modifier.testTag("progress_resume_button")
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Resume")
                    }
                    OutlinedButton(onClick = onCancel) {
                        Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Cancel")
                    }
                } else if (progress.status == GenerationStatus.FAILED || progress.status == GenerationStatus.CANCELLED) {
                    if (progress.projectId.isNotBlank()) {
                        Button(
                            onClick = onContinue,
                            modifier = Modifier.testTag("progress_continue_button")
                        ) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Continue")
                        }
                    }
                    FilledTonalButton(
                        onClick = onRetry,
                        modifier = Modifier.testTag("progress_retry_button")
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Retry")
                    }
                }

                if (progress.projectId.isNotBlank()) {
                    Button(
                        onClick = onOpenProject,
                        colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan, contentColor = MaterialTheme.colorScheme.onPrimary),
                        modifier = Modifier.testTag("progress_open_project_button")
                    ) {
                        Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Open Project")
                    }
                    AssistChip(
                        onClick = onViewFiles,
                        label = { Text("Files (${progress.totalFiles})") }
                    )
                }

                AssistChip(
                    onClick = { expanded = true; showLogs = !showLogs },
                    leadingIcon = { Icon(Icons.Rounded.Terminal, contentDescription = null, modifier = Modifier.size(14.dp)) },
                    label = { Text("Logs") }
                )

                if (progress.errorCount > 0 || progress.warningCount > 0 || progress.errorMessage != null) {
                    AssistChip(
                        onClick = { expanded = true; showErrors = !showErrors },
                        leadingIcon = { Icon(Icons.Rounded.BugReport, contentDescription = null, modifier = Modifier.size(14.dp)) },
                        label = { Text("Issues (${progress.errorCount + progress.warningCount})") }
                    )
                }
            }
        }
    }
}

@Composable
private fun MetaPill(label: String) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun StatTile(
    label: String,
    value: String,
    valueColor: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
            Text(
                text = value,
                style = MaterialTheme.typography.labelLarge.copy(fontFamily = JetBrainsMonoFontFamily),
                color = valueColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
