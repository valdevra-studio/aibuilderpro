package com.example.feature.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.rounded.Assessment
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.agent.continuous.ApprovalDecisionStatus
import com.example.core.agent.continuous.CompletionClassification
import com.example.core.agent.continuous.ContinuousGenerationSession
import com.example.core.agent.continuous.ExecutionState
import com.example.core.agent.continuous.TaskStatus
import com.example.core.common.DiagnosticSeverity
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.IndigoSpark
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.RoseError

private enum class InspectionTab(val label: String) {
    TASKS("Tasks & Agents"),
    FILES("Files & Mods"),
    HISTORY("History & Errors"),
    REPORT("Report")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ContinuousExecutionPanel(
    session: ContinuousGenerationSession,
    isActivelyRunning: Boolean = true,
    liveStreamOutput: String = "",
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
    onRetryStage: () -> Unit,
    onRetryTask: (String) -> Unit,
    onApproveOperation: (String) -> Unit,
    onRejectOperation: (String) -> Unit,
    onOpenFile: (String) -> Unit = {},
    onOpenStudio: (() -> Unit)? = null,
    onOpenFiles: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    var expanded by remember(session.sessionId) { mutableStateOf(true) }
    var activeTab by remember(session.sessionId) {
        mutableStateOf(
            if (session.completionEvaluation != null) InspectionTab.REPORT else InspectionTab.TASKS
        )
    }
    val isRecoveredPaused = !isActivelyRunning &&
        !session.state.isTerminal &&
        session.state != ExecutionState.IDLE &&
        session.state != ExecutionState.WAITING_FOR_APPROVAL

    val pendingApprovals = session.pendingApprovals.filter { it.status == ApprovalDecisionStatus.PENDING }
    val stateColor = when (session.state) {
        ExecutionState.COMPLETED -> EmeraldSuccess
        ExecutionState.FAILED -> RoseError
        ExecutionState.CANCELLED -> MaterialTheme.colorScheme.onSurfaceVariant
        ExecutionState.PAUSED, ExecutionState.WAITING_FOR_APPROVAL, ExecutionState.REPAIRING, ExecutionState.RECOVERING -> AmberWarning
        ExecutionState.IDLE -> MaterialTheme.colorScheme.outline
        else -> ElectricCyan
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize()
            .testTag("continuous_execution_panel"),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, stateColor.copy(alpha = 0.5f)),
        tonalElevation = 4.dp
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(stateColor)
                )
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "CONTINUOUS AUTONOMOUS ENGINE",
                        style = MaterialTheme.typography.labelSmall,
                        color = stateColor
                    )
                    Text(
                        text = session.projectName.ifBlank { "Session ${session.sessionId.take(10)}" },
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = stateColor.copy(alpha = 0.14f)
                    ) {
                        Text(
                            text = "${session.progressPercent.coerceIn(0, 100)}%",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = JetBrainsMonoFontFamily,
                                fontWeight = FontWeight.Bold
                            ),
                            color = stateColor,
                            modifier = Modifier
                                .padding(horizontal = 7.dp, vertical = 4.dp)
                                .testTag("continuous_progress_percent_badge")
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = stateColor.copy(alpha = 0.16f)
                    ) {
                        Text(
                            text = session.state.name,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = JetBrainsMonoFontFamily,
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = stateColor,
                            modifier = Modifier
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                                .testTag("continuous_state_badge")
                        )
                    }
                }
                IconButton(
                    onClick = { expanded = !expanded },
                    modifier = Modifier.testTag("continuous_expand_btn")
                ) {
                    Icon(
                        imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = if (expanded) "Collapse execution details" else "Expand execution details"
                    )
                }
            }

            LinearProgressIndicator(
                progress = { (session.progressPercent.coerceIn(0, 100) / 100f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp)),
                color = stateColor
            )

            // Live Agent / File / Checkpoint telemetry strip
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                SmallBadge("Agent: ${session.currentAgent.displayName}")
                SmallBadge("Tasks: ${session.completedTaskIds.size}/${session.tasks.size}")
                SmallBadge("Ckpt v${session.checkpointVersion}")
                SmallBadge("Repairs: ${session.repairCount}")
                SmallBadge("Tokens: ${session.totalTokensUsed}")
                SmallBadge("Time: ${((session.lastActivityAt - session.startedAt).coerceAtLeast(0L) / 1000L)}s")
                if (session.currentFile.isNotBlank()) {
                    SmallBadge("File: ${session.currentFile.substringAfterLast('/')}")
                }
            }

            Text(
                text = session.currentOperation,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface
            )

            if (isRecoveredPaused) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = AmberWarning.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, AmberWarning.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("interrupted_recovery_notice")
                ) {
                    Text(
                        text = "Checkpoint recovered (v${session.checkpointVersion}). Tap Resume to continue remaining tasks without repeating completed work.",
                        style = MaterialTheme.typography.labelSmall,
                        color = AmberWarning,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            if (liveStreamOutput.isNotBlank() && isActivelyRunning) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.background,
                    border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("continuous_live_stream_box")
                ) {
                    Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "LIVE STREAM · ${session.currentAgent.displayName}",
                            style = MaterialTheme.typography.labelSmall,
                            color = ElectricCyan
                        )
                        Text(
                            text = liveStreamOutput.takeLast(320),
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 5,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // Pending Security / Protected File Approvals
            pendingApprovals.forEach { req ->
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = AmberWarning.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, AmberWarning.copy(alpha = 0.55f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("pending_approval_card_${req.id}")
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Rounded.Shield, contentDescription = "Approval required", tint = AmberWarning, modifier = Modifier.size(18.dp))
                            Text(
                                text = "Approval Required: ${req.operationType.label}",
                                style = MaterialTheme.typography.titleSmall,
                                color = AmberWarning
                            )
                        }
                        Text(req.description, style = MaterialTheme.typography.bodySmall)
                        Text(
                            req.rationale,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { onApproveOperation(req.id) },
                                colors = ButtonDefaults.buttonColors(containerColor = EmeraldSuccess),
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("approve_op_${req.id}")
                            ) {
                                Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Approve")
                            }
                            OutlinedButton(
                                onClick = { onRejectOperation(req.id) },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("reject_op_${req.id}")
                            ) {
                                Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Reject")
                            }
                        }
                    }
                }
            }

            // Lifecycle Action Controls (18.12)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (isActivelyRunning && session.state.isActive && session.state != ExecutionState.PAUSED && session.state != ExecutionState.WAITING_FOR_APPROVAL) {
                    FilledTonalButton(
                        onClick = onPause,
                        modifier = Modifier.minimumInteractiveComponentSize().testTag("continuous_pause_btn")
                    ) {
                        Icon(Icons.Rounded.Pause, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Pause")
                    }
                    OutlinedButton(
                        onClick = onStop,
                        modifier = Modifier.minimumInteractiveComponentSize().testTag("continuous_stop_btn")
                    ) {
                        Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Stop")
                    }
                } else if (session.state == ExecutionState.PAUSED || isRecoveredPaused) {
                    Button(
                        onClick = onResume,
                        modifier = Modifier.minimumInteractiveComponentSize().testTag("continuous_resume_btn")
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Resume")
                    }
                    OutlinedButton(
                        onClick = onStop,
                        modifier = Modifier.minimumInteractiveComponentSize().testTag("continuous_stop_btn")
                    ) {
                        Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Stop")
                    }
                }

                if (session.state == ExecutionState.FAILED || session.failedTaskIds.isNotEmpty()) {
                    FilledTonalButton(
                        onClick = onRetryStage,
                        modifier = Modifier.minimumInteractiveComponentSize().testTag("continuous_retry_stage_btn")
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Retry Failed Stage")
                    }
                }

                if (session.projectId.isNotBlank() && session.fileOperationHistory.any { it.authorized }) {
                    onOpenStudio?.let { openStudio ->
                        FilledTonalButton(
                            onClick = openStudio,
                            modifier = Modifier.minimumInteractiveComponentSize().testTag("continuous_open_studio_btn")
                        ) {
                            Icon(Icons.Rounded.Code, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Open Studio")
                        }
                    }
                    onOpenFiles?.let { openFiles ->
                        OutlinedButton(
                            onClick = openFiles,
                            modifier = Modifier.minimumInteractiveComponentSize().testTag("continuous_open_files_btn")
                        ) {
                            Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Files")
                        }
                    }
                }
            }

            AnimatedVisibility(visible = expanded) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        InspectionTab.entries.forEach { tab ->
                            FilterChip(
                                selected = activeTab == tab,
                                onClick = { activeTab = tab },
                                label = { Text(tab.label, style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("inspect_tab_${tab.name.lowercase()}")
                            )
                        }
                    }

                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.background,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 90.dp, max = 260.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .verticalScroll(rememberScrollState())
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            when (activeTab) {
                                InspectionTab.TASKS -> {
                                    if (session.agentStates.isNotEmpty()) {
                                        Text("Agent Activity", style = MaterialTheme.typography.labelMedium, color = ElectricCyan)
                                        session.agentStates.values.forEach { act ->
                                            Text(
                                                text = "• ${act.agent.displayName}: ${act.state} (${act.operationsCount} ops)${act.currentFile?.let { " -> $it" } ?: ""}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                    }
                                    if (session.tasks.isEmpty()) {
                                        Text("No tasks scheduled yet.", style = MaterialTheme.typography.bodySmall)
                                    } else {
                                        session.tasks.forEach { t ->
                                            val tColor = when (t.status) {
                                                TaskStatus.COMPLETED -> EmeraldSuccess
                                                TaskStatus.FAILED, TaskStatus.BLOCKED -> RoseError
                                                TaskStatus.RUNNING -> ElectricCyan
                                                TaskStatus.WAITING_APPROVAL -> AmberWarning
                                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                                            }
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = "[${t.status.name}] ${t.title}",
                                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                                        color = tColor
                                                    )
                                                    Text(
                                                        text = "${t.assignedAgent.displayName} · ${t.targetPath} (retries ${t.retryCount}/${t.maxRetries})",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                    t.lastError?.let { err ->
                                                        Text(err, style = MaterialTheme.typography.labelSmall, color = RoseError)
                                                    }
                                                }
                                                if (t.status == TaskStatus.FAILED || t.status == TaskStatus.BLOCKED) {
                                                    TextButton(
                                                        onClick = { onRetryTask(t.id) },
                                                        modifier = Modifier
                                                            .minimumInteractiveComponentSize()
                                                            .testTag("retry_task_${t.id}")
                                                    ) {
                                                        Text("Retry")
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                InspectionTab.FILES -> {
                                    if (session.fileOperationHistory.isEmpty()) {
                                        Text("No filesystem operations recorded yet.", style = MaterialTheme.typography.bodySmall)
                                    } else {
                                        session.fileOperationHistory.reversed().forEach { op ->
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                if (!op.authorized) {
                                                    Icon(Icons.Rounded.Lock, contentDescription = "Blocked by policy", tint = AmberWarning, modifier = Modifier.size(14.dp))
                                                }
                                                Text(
                                                    text = "[${op.operation}] ${op.path} (${op.agentRole.displayName}, ${op.charsDelta}c)",
                                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                                    color = if (op.authorized) MaterialTheme.colorScheme.onSurface else AmberWarning,
                                                    modifier = Modifier.weight(1f)
                                                )
                                                if (op.authorized && op.operation != "DELETE" && session.projectId.isNotBlank()) {
                                                    TextButton(
                                                        onClick = { onOpenFile(op.path) },
                                                        modifier = Modifier
                                                            .minimumInteractiveComponentSize()
                                                            .testTag("open_generated_file_${op.path}")
                                                    ) {
                                                        Text("Open")
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                InspectionTab.HISTORY -> {
                                    if (session.validationResults.isNotEmpty()) {
                                        Text(
                                            "Validation Diagnostics (${session.validationResults.size})",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = AmberWarning
                                        )
                                        session.validationResults.take(20).forEach { diag ->
                                            Text(
                                                text = "[${diag.severity.name}] ${diag.filePath}:${diag.line} (${diag.rule}) ${diag.message}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (diag.severity == DiagnosticSeverity.ERROR) RoseError else AmberWarning
                                            )
                                        }
                                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                    }
                                    Text("Execution History", style = MaterialTheme.typography.labelMedium, color = ElectricCyan)
                                    session.executionHistory.takeLast(30).reversed().forEach { entry ->
                                        Text(
                                            text = "[${entry.state.name}] ${entry.agentRole?.displayName ?: ""} ${entry.message}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }

                                InspectionTab.REPORT -> {
                                    val eval = session.completionEvaluation
                                    if (eval == null) {
                                        Text(
                                            "Completion report will be generated after verification & test checks.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    } else {
                                        val clipboard = LocalClipboardManager.current
                                        var copiedReport by remember(session.sessionId, eval.completionPercent) { mutableStateOf(false) }
                                        val clsColor = when (eval.classification) {
                                            CompletionClassification.FULLY_COMPLETED -> EmeraldSuccess
                                            CompletionClassification.COMPLETED_WITH_LIMITATIONS -> IndigoSpark
                                            CompletionClassification.BLOCKED -> AmberWarning
                                            else -> RoseError
                                        }
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Icon(
                                                imageVector = if (eval.allCriteriaSatisfied) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                                                contentDescription = eval.classification.label,
                                                tint = clsColor,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Text(
                                                text = "${eval.classification.label} (${eval.completionPercent}%)",
                                                style = MaterialTheme.typography.titleSmall,
                                                color = clsColor,
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .testTag("completion_classification_text")
                                            )
                                            TextButton(
                                                onClick = {
                                                    clipboard.setText(AnnotatedString(eval.summaryReport))
                                                    copiedReport = true
                                                },
                                                modifier = Modifier
                                                    .minimumInteractiveComponentSize()
                                                    .testTag("copy_completion_report_btn")
                                            ) {
                                                Icon(
                                                    imageVector = if (copiedReport) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                                                    contentDescription = "Copy report",
                                                    modifier = Modifier.size(15.dp)
                                                )
                                                Spacer(Modifier.width(4.dp))
                                                Text(if (copiedReport) "Copied" else "Copy")
                                            }
                                        }
                                        Text(
                                            text = eval.summaryReport,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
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
private fun SmallBadge(text: String) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
