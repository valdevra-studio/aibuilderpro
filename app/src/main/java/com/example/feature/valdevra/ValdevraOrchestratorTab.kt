package com.example.feature.valdevra

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountTree
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.IndigoSpark
import com.example.ui.theme.RoseError
import com.valdevra.sdk.Valdevra
import com.valdevra.sdk.orchestration.OrchestrationConfig
import com.valdevra.sdk.orchestration.OrchestrationReport
import com.valdevra.sdk.orchestration.OrchestrationTaskStatus
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AgentOrchestratorTab(
    valdevra: Valdevra,
    activeProjectId: String?,
    onMessage: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val liveStatuses by valdevra.orchestrator.activeStatuses.collectAsStateWithLifecycle()
    val liveMessages by valdevra.orchestrator.messageLog.collectAsStateWithLifecycle()

    var objective by remember { mutableStateOf("Build an offline-first Room notes screen with unit tests") }
    var maxConcurrency by remember { mutableFloatStateOf(2f) }
    var tokenBudgetK by remember { mutableFloatStateOf(48f) }
    var includeQaTests by remember { mutableStateOf(true) }
    var includeSecurityAudit by remember { mutableStateOf(true) }
    var failFast by remember { mutableStateOf(false) }
    var isRunning by remember { mutableStateOf(false) }
    var report by remember { mutableStateOf<OrchestrationReport?>(null) }

    val plannedTasks = remember(objective, includeQaTests, includeSecurityAudit) {
        valdevra.orchestrator.planCustomObjective(
            objective = objective,
            includeQaTests = includeQaTests,
            includeSecurityAudit = includeSecurityAudit
        )
    }
    val deadlocks = remember(plannedTasks) { valdevra.orchestrator.detectDeadlock(plannedTasks) }

    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag("orchestrator_list"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            OutlinedTextField(
                value = objective,
                onValueChange = { objective = it },
                label = { Text("Multi-Agent Objective") },
                minLines = 2,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("orchestrator_objective_input")
            )
        }
        item {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                FilterChip(
                    selected = includeQaTests,
                    onClick = { includeQaTests = !includeQaTests },
                    label = { Text("QA Tests") },
                    modifier = Modifier.testTag("orchestrator_toggle_qa")
                )
                FilterChip(
                    selected = includeSecurityAudit,
                    onClick = { includeSecurityAudit = !includeSecurityAudit },
                    label = { Text("Security Audit") },
                    modifier = Modifier.testTag("orchestrator_toggle_security")
                )
                FilterChip(
                    selected = failFast,
                    onClick = { failFast = !failFast },
                    label = { Text("Fail-Fast") },
                    modifier = Modifier.testTag("orchestrator_toggle_fail_fast")
                )
            }
        }
        item {
            Text(
                "Max Parallel Agents: ${maxConcurrency.toInt()}",
                style = MaterialTheme.typography.labelLarge
            )
            Slider(
                value = maxConcurrency,
                onValueChange = { maxConcurrency = it },
                valueRange = 1f..4f,
                steps = 2
            )
            Text(
                "Token Budget Guard: ${tokenBudgetK.toInt()}K tokens",
                style = MaterialTheme.typography.labelLarge
            )
            Slider(
                value = tokenBudgetK,
                onValueChange = { tokenBudgetK = it },
                valueRange = 8f..96f,
                steps = 10
            )
        }
        if (deadlocks.isNotEmpty()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = RoseError.copy(alpha = 0.14f)),
                    border = BorderStroke(1.dp, RoseError),
                    modifier = Modifier.testTag("orchestrator_deadlock_card")
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Dependency Deadlock Detected", style = MaterialTheme.typography.labelLarge, color = RoseError)
                        Text(
                            deadlocks.joinToString("\n") { "• $it" },
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        }
        item {
            Button(
                onClick = {
                    isRunning = true
                    scope.launch {
                        val res = valdevra.orchestrate(
                            objective = objective,
                            tasks = plannedTasks,
                            config = OrchestrationConfig(
                                maxConcurrency = maxConcurrency.toInt(),
                                maxDelegationDepth = 2,
                                totalTokenBudget = tokenBudgetK.toInt() * 1_000,
                                failFast = failFast
                            ),
                            projectId = activeProjectId
                        )
                        report = res
                        isRunning = false
                        onMessage(
                            if (res.succeeded) "Orchestration complete (${res.taskOutcomes.size} tasks)"
                            else res.failureReason ?: "Orchestration incomplete"
                        )
                    }
                },
                enabled = !isRunning && deadlocks.isEmpty() && objective.isNotBlank(),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("orchestrator_run_button")
            ) {
                if (isRunning) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("Coordinating Agents...")
                } else {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Run Multi-Agent Plan (${plannedTasks.size} tasks)")
                }
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.AccountTree, contentDescription = null, tint = ElectricCyan, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Planned Task Dependency DAG", style = MaterialTheme.typography.titleSmall)
            }
        }
        items(plannedTasks, key = { it.id }) { task ->
            val st = liveStatuses[task.id] ?: OrchestrationTaskStatus.PENDING
            val outcome = report?.taskOutcomes?.firstOrNull { it.taskId == task.id }
            val accent = when (st) {
                OrchestrationTaskStatus.COMPLETED -> EmeraldSuccess
                OrchestrationTaskStatus.RUNNING -> ElectricCyan
                OrchestrationTaskStatus.FAILED -> RoseError
                OrchestrationTaskStatus.SKIPPED -> AmberWarning
                else -> MaterialTheme.colorScheme.outlineVariant
            }
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                border = BorderStroke(1.dp, accent)
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(task.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text(
                                "${task.id} · priority ${task.priority}" +
                                    if (task.dependsOnTaskIds.isNotEmpty()) " · after ${task.dependsOnTaskIds.joinToString()}" else " · root wave",
                                style = MaterialTheme.typography.labelSmall,
                                color = IndigoSpark
                            )
                        }
                        Surface(
                            color = accent.copy(alpha = 0.16f),
                            shape = MaterialTheme.shapes.small
                        ) {
                            Text(
                                st.name,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (accent == MaterialTheme.colorScheme.outlineVariant) MaterialTheme.colorScheme.onSurfaceVariant else accent,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }
                    Text(
                        "Needs: ${task.requiredCapabilities.joinToString { it.displayName }}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    outcome?.let { out ->
                        Text(
                            "${out.assignedAgentName ?: "Unassigned"} · ${out.latencyMs}ms · ${out.tokensUsed} tok",
                            style = MaterialTheme.typography.labelSmall,
                            color = ElectricCyan
                        )
                        Text(
                            out.summary.take(240),
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                        )
                    }
                }
            }
        }
        report?.let { rep ->
            item {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = (if (rep.succeeded) EmeraldSuccess else AmberWarning).copy(alpha = 0.12f)
                    ),
                    border = BorderStroke(1.dp, if (rep.succeeded) EmeraldSuccess else AmberWarning),
                    modifier = Modifier.testTag("orchestrator_report_card")
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                if (rep.succeeded) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                tint = if (rep.succeeded) EmeraldSuccess else AmberWarning
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                if (rep.succeeded) "Objective Complete" else "Run Incomplete",
                                style = MaterialTheme.typography.titleSmall
                            )
                        }
                        Text(
                            rep.aggregatedSummary,
                            style = MaterialTheme.typography.bodySmall
                        )
                        OutlinedButton(
                            onClick = {
                                clipboard.setText(AnnotatedString(rep.exportMarkdownReport()))
                                onMessage("Orchestration report copied to clipboard")
                            },
                            modifier = Modifier.fillMaxWidth().testTag("orchestrator_copy_report_button")
                        ) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Copy Report MD")
                        }
                    }
                }
            }
        }
        if (liveMessages.isNotEmpty()) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Forum, contentDescription = null, tint = IndigoSpark, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Typed Agent Message History (${liveMessages.size})", style = MaterialTheme.typography.titleSmall)
                }
            }
            items(liveMessages.takeLast(20), key = { it.id }) { msg ->
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = MaterialTheme.shapes.small,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(modifier = Modifier.fillMaxWidth().padding(10.dp)) {
                        Text(
                            "[${msg.type.name}] ${msg.fromAgentId} -> ${msg.toAgentId} (${msg.taskId})",
                            style = MaterialTheme.typography.labelSmall,
                            color = ElectricCyan
                        )
                        Text(msg.summary, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}
