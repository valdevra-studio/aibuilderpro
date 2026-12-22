package com.example.feature.valdevra

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import com.example.core.common.AiProviderType
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.IndigoSpark
import com.example.ui.theme.RoseError
import com.valdevra.sdk.Valdevra
import com.valdevra.sdk.workflow.NodeExecutionStatus
import com.valdevra.sdk.workflow.ValidationLevel
import com.valdevra.sdk.workflow.WorkflowDefinition
import com.valdevra.sdk.workflow.WorkflowEdge
import com.valdevra.sdk.core.ValdevraResult
import com.valdevra.sdk.workflow.WorkflowExecutionReport
import com.valdevra.sdk.workflow.WorkflowNode
import com.valdevra.sdk.workflow.WorkflowNodeType
import kotlinx.coroutines.launch
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ValdevraWorkflowsScreen(
    valdevra: Valdevra,
    activeProjectId: String?,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val clipboard = LocalClipboardManager.current

    LaunchedEffect(Unit) { valdevra.ensureHydrated() }
    BackHandler(onBack = onBack)

    val workflows by valdevra.workflowEngine.workflows.collectAsStateWithLifecycle()
    val nodeStatuses by valdevra.workflowEngine.activeNodeStatuses.collectAsStateWithLifecycle()
    val toolNames = remember(valdevra.toolRegistry) { valdevra.toolRegistry.names() }
    val providerIds = remember { AiProviderType.entries.map { it.id }.toSet() }

    var selectedWfId by remember { mutableStateOf<String?>(null) }
    val activeWorkflow = remember(workflows, selectedWfId) {
        workflows.firstOrNull { it.id == selectedWfId } ?: workflows.firstOrNull()
    }

    var objectiveInput by remember { mutableStateOf("Build a clean Jetpack Compose feature screen with tests") }
    var isRunning by remember { mutableStateOf(false) }
    var lastReport by remember { mutableStateOf<WorkflowExecutionReport?>(null) }
    var showAddNodeDialog by remember { mutableStateOf(false) }
    var showAddEdgeDialog by remember { mutableStateOf(false) }
    var showImportDialog by remember { mutableStateOf(false) }
    var importJsonText by remember { mutableStateOf("") }
    var showExportDialog by remember { mutableStateOf<String?>(null) }
    var approvedNodeIds by remember(activeWorkflow?.id) { mutableStateOf(emptySet<String>()) }

    val validationIssues = remember(activeWorkflow, toolNames, providerIds) {
        activeWorkflow?.let {
            valdevra.workflowEngine.validate(it, toolNames, providerIds)
        }.orEmpty()
    }
    val hasErrors = validationIssues.any { it.level == ValidationLevel.ERROR }

    Scaffold(
        contentWindowInsets = WindowInsets.navigationBars,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Visual Workflow Studio", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "${WorkflowNodeType.entries.size} node types · ${workflows.size} workflow(s)",
                            style = MaterialTheme.typography.labelSmall,
                            color = ElectricCyan
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("workflows_back_button")) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(
                        onClick = { showImportDialog = true },
                        modifier = Modifier.testTag("workflows_import_button")
                    ) {
                        Icon(Icons.Rounded.Download, contentDescription = "Import workflow JSON")
                    }
                    activeWorkflow?.let { wf ->
                        IconButton(
                            onClick = {
                                scope.launch {
                                    val cloned = valdevra.workflowEngine.cloneWorkflow(wf)
                                    selectedWfId = cloned.id
                                    lastReport = null
                                    snackbarHostState.showSnackbar("Cloned to ${cloned.name}")
                                }
                            },
                            modifier = Modifier.testTag("workflows_clone_button")
                        ) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = "Clone workflow")
                        }
                        IconButton(onClick = { showExportDialog = valdevra.workflowEngine.exportJson(wf) }) {
                            Icon(Icons.Rounded.Upload, contentDescription = "Export workflow JSON")
                        }
                        if (!wf.isBuiltIn) {
                            IconButton(
                                onClick = {
                                    scope.launch {
                                        val ok = valdevra.workflowEngine.delete(wf.id)
                                        if (ok) {
                                            selectedWfId = null
                                            lastReport = null
                                            snackbarHostState.showSnackbar("Deleted ${wf.name}")
                                        }
                                    }
                                },
                                modifier = Modifier.testTag("workflows_delete_button")
                            ) {
                                Icon(Icons.Rounded.Delete, contentDescription = "Delete workflow", tint = RoseError)
                            }
                        }
                    }
                    IconButton(
                        onClick = {
                            scope.launch {
                                val start = WorkflowNode("s_${UUID.randomUUID().toString().take(4)}", WorkflowNodeType.START, "Start")
                                val end = WorkflowNode("e_${UUID.randomUUID().toString().take(4)}", WorkflowNodeType.END, "End")
                                val created = valdevra.workflowEngine.save(
                                    WorkflowDefinition(
                                        name = "Custom Workflow ${workflows.size + 1}",
                                        description = "User-authored DAG workflow",
                                        nodes = listOf(start, end),
                                        edges = listOf(WorkflowEdge(fromNodeId = start.id, toNodeId = end.id)),
                                        isBuiltIn = false
                                    )
                                )
                                selectedWfId = created.id
                                snackbarHostState.showSnackbar("Created ${created.name}")
                            }
                        },
                        modifier = Modifier.testTag("workflows_new_button")
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = "Create workflow")
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    workflows.forEach { wf ->
                        FilterChip(
                            selected = activeWorkflow?.id == wf.id,
                            onClick = {
                                selectedWfId = wf.id
                                lastReport = null
                                valdevra.workflowEngine.resetNodeStatuses()
                            },
                            label = { Text(wf.name) }
                        )
                    }
                }
            }

            activeWorkflow?.let { wf ->
                item {
                    OutlinedTextField(
                        value = objectiveInput,
                        onValueChange = { objectiveInput = it },
                        label = { Text("Workflow Objective ({{objective}})") },
                        modifier = Modifier.fillMaxWidth().testTag("workflow_objective_input")
                    )
                }

                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                isRunning = true
                                scope.launch {
                                    val rep = valdevra.executeWorkflow(
                                        workflow = wf,
                                        objective = objectiveInput,
                                        projectId = activeProjectId,
                                        approvedNodeIds = approvedNodeIds
                                    )
                                    lastReport = rep
                                    isRunning = false
                                    snackbarHostState.showSnackbar(
                                        when {
                                            rep.waitingForApprovalNodeId != null -> "Paused at approval gate"
                                            rep.succeeded -> "Workflow completed (${rep.nodeLogs.size} nodes)"
                                            else -> "Workflow finished with failure"
                                        }
                                    )
                                }
                            },
                            enabled = !isRunning && !hasErrors,
                            modifier = Modifier.weight(1f).testTag("workflow_run_button")
                        ) {
                            if (isRunning) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Rounded.PlayArrow, contentDescription = null)
                            }
                            Spacer(Modifier.width(6.dp))
                            Text(if (hasErrors) "Fix Errors to Run" else "Run Workflow")
                        }
                        OutlinedButton(
                            onClick = { showAddNodeDialog = true },
                            enabled = !wf.isBuiltIn,
                            modifier = Modifier.testTag("workflow_add_node_button")
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text("Node")
                        }
                        IconButton(
                            onClick = { showAddEdgeDialog = true },
                            enabled = !wf.isBuiltIn,
                            modifier = Modifier.testTag("workflow_add_edge_button")
                        ) {
                            Icon(Icons.Rounded.Link, contentDescription = "Connect nodes")
                        }
                        IconButton(
                            onClick = {
                                approvedNodeIds = emptySet()
                                lastReport = null
                                valdevra.workflowEngine.resetNodeStatuses()
                            },
                            modifier = Modifier.testTag("workflow_reset_button")
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "Reset workflow run")
                        }
                    }
                    if (wf.isBuiltIn) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Built-in template · tap Clone in the top bar to add or remove nodes.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                lastReport?.waitingForApprovalNodeId?.let { gateId ->
                    item {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = AmberWarning.copy(alpha = 0.14f)),
                            border = BorderStroke(1.dp, AmberWarning)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(14.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                    Icon(Icons.Rounded.VerifiedUser, contentDescription = null, tint = AmberWarning)
                                    Spacer(Modifier.width(8.dp))
                                    Text("Approval gate paused at node '$gateId'.", style = MaterialTheme.typography.bodySmall)
                                }
                                Button(
                                    onClick = {
                                        val updated = approvedNodeIds + gateId
                                        approvedNodeIds = updated
                                        isRunning = true
                                        scope.launch {
                                            val rep = valdevra.executeWorkflow(wf, objectiveInput, activeProjectId, updated)
                                            lastReport = rep
                                            isRunning = false
                                        }
                                    },
                                    modifier = Modifier.testTag("workflow_approve_gate_button")
                                ) {
                                    Text("Approve")
                                }
                            }
                        }
                    }
                }

                lastReport?.let { rep ->
                    item {
                        val accent = when {
                            rep.waitingForApprovalNodeId != null -> AmberWarning
                            rep.succeeded -> EmeraldSuccess
                            else -> RoseError
                        }
                        Card(
                            colors = CardDefaults.cardColors(containerColor = accent.copy(alpha = 0.12f)),
                            border = BorderStroke(1.dp, accent),
                            modifier = Modifier.testTag("workflow_report_card")
                        ) {
                            Column(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        if (rep.succeeded) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                                        contentDescription = null,
                                        tint = accent,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        when {
                                            rep.waitingForApprovalNodeId != null -> "Paused for Approval · ${rep.nodeLogs.size} node(s)"
                                            rep.succeeded -> "Run Succeeded · ${rep.nodeLogs.size} node(s) · ${(rep.finishedAt - rep.startedAt).coerceAtLeast(0L)}ms"
                                            else -> "Run Failed · ${rep.nodeLogs.size} node(s)"
                                        },
                                        style = MaterialTheme.typography.labelLarge,
                                        color = accent
                                    )
                                }
                                OutlinedButton(
                                    onClick = {
                                        val md = rep.exportMarkdownReport(valdevra.securityPolicy::redactSecrets)
                                        clipboard.setText(AnnotatedString(md))
                                        scope.launch { snackbarHostState.showSnackbar("Workflow report copied to clipboard") }
                                    },
                                    modifier = Modifier.fillMaxWidth().testTag("workflow_copy_report_button")
                                ) {
                                    Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Copy Run Report MD")
                                }
                            }
                        }
                    }
                }

                if (validationIssues.isNotEmpty()) {
                    item {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = RoseError.copy(alpha = 0.12f)),
                            border = BorderStroke(1.dp, RoseError)
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("Validation Issues (${validationIssues.size})", style = MaterialTheme.typography.labelLarge, color = RoseError)
                                validationIssues.forEach { issue ->
                                    Text(
                                        "• [${issue.level.name}] ${issue.nodeId?.let { "Node $it: " } ?: ""}${issue.message}",
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                        }
                    }
                } else {
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = EmeraldSuccess, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("DAG valid · ${wf.nodes.size} nodes, ${wf.edges.size} edges", style = MaterialTheme.typography.labelMedium, color = EmeraldSuccess)
                        }
                    }
                }

                items(wf.nodes, key = { it.id }) { node ->
                    val status = nodeStatuses[node.id] ?: NodeExecutionStatus.PENDING
                    val nodeIssues = validationIssues.filter { it.nodeId == node.id }
                    val log = lastReport?.nodeLogs?.firstOrNull { it.nodeId == node.id }
                    val borderColor = when {
                        nodeIssues.any { it.level == ValidationLevel.ERROR } -> RoseError
                        status == NodeExecutionStatus.COMPLETED -> EmeraldSuccess
                        status == NodeExecutionStatus.WAITING_APPROVAL -> AmberWarning
                        status == NodeExecutionStatus.FAILED -> RoseError
                        status == NodeExecutionStatus.RUNNING -> ElectricCyan
                        else -> MaterialTheme.colorScheme.outlineVariant
                    }

                    Card(
                        modifier = Modifier.fillMaxWidth().testTag("workflow_node_${node.id}"),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                        border = BorderStroke(1.dp, borderColor)
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(node.label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        "${node.type.group} · ${node.type.label} · ${node.id}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = IndigoSpark
                                    )
                                }
                                Surface(
                                    color = borderColor.copy(alpha = 0.16f),
                                    shape = MaterialTheme.shapes.small
                                ) {
                                    Text(
                                        status.name,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (borderColor == MaterialTheme.colorScheme.outlineVariant) MaterialTheme.colorScheme.onSurfaceVariant else borderColor,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }
                                if (node.type != WorkflowNodeType.START && node.type != WorkflowNodeType.END && !wf.isBuiltIn) {
                                    IconButton(
                                        onClick = {
                                            scope.launch {
                                                valdevra.workflowEngine.save(
                                                    wf.copy(
                                                        nodes = wf.nodes.filterNot { it.id == node.id },
                                                        edges = wf.edges.filterNot { it.fromNodeId == node.id || it.toNodeId == node.id }
                                                    )
                                                )
                                            }
                                        }
                                    ) {
                                        Icon(Icons.Rounded.Delete, contentDescription = "Remove node", tint = RoseError)
                                    }
                                }
                            }
                            if (node.configSummary.isNotBlank()) {
                                Text(node.configSummary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            nodeIssues.forEach { iss ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = RoseError, modifier = Modifier.size(14.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(iss.message, style = MaterialTheme.typography.labelSmall, color = RoseError)
                                }
                            }
                            log?.output?.takeIf { it.isNotBlank() }?.let { out ->
                                Text(
                                    out.take(280),
                                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                    color = ElectricCyan
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddNodeDialog && activeWorkflow != null) {
        var pickedType by remember { mutableStateOf(WorkflowNodeType.AGENT) }
        var nodeLabel by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddNodeDialog = false },
            title = { Text("Add Workflow Node") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = nodeLabel,
                        onValueChange = { nodeLabel = it },
                        label = { Text("Node Label") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text("Select Node Type (24 available)", style = MaterialTheme.typography.labelMedium)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier
                            .height(220.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        WorkflowNodeType.entries.forEach { type ->
                            FilterChip(
                                selected = pickedType == type,
                                onClick = { pickedType = type },
                                label = { Text(type.label) }
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val wf = activeWorkflow
                        val newNode = WorkflowNode(
                            id = "n_${UUID.randomUUID().toString().take(5)}",
                            type = pickedType,
                            label = nodeLabel.trim().ifBlank { pickedType.label },
                            configSummary = "Added ${pickedType.label} step",
                            toolName = if (pickedType == WorkflowNodeType.TOOL) "inspect_project" else null,
                            conditionExpression = if (pickedType == WorkflowNodeType.CONDITION) "true" else "",
                            memoryKey = if (pickedType == WorkflowNodeType.MEMORY_READ || pickedType == WorkflowNodeType.MEMORY_WRITE) "wf_note" else "",
                            targetPath = if (pickedType == WorkflowNodeType.FILE_OPERATION) "README.md" else "",
                            maxIterations = if (pickedType == WorkflowNodeType.LOOP) 2 else 0
                        )
                        val endNode = wf.nodes.lastOrNull { it.type == WorkflowNodeType.END }
                        val prevEdge = endNode?.let { end -> wf.edges.lastOrNull { it.toNodeId == end.id } }
                        val updatedEdges = if (endNode != null && prevEdge != null) {
                            wf.edges.filterNot { it.id == prevEdge.id } +
                                WorkflowEdge(fromNodeId = prevEdge.fromNodeId, toNodeId = newNode.id) +
                                WorkflowEdge(fromNodeId = newNode.id, toNodeId = endNode.id)
                        } else {
                            wf.edges
                        }
                        scope.launch {
                            valdevra.workflowEngine.save(
                                wf.copy(
                                    nodes = wf.nodes.dropLastWhile { it.type == WorkflowNodeType.END } + newNode + wf.nodes.filter { it.type == WorkflowNodeType.END },
                                    edges = updatedEdges
                                )
                            )
                        }
                        showAddNodeDialog = false
                    }
                ) { Text("Add") }
            },
            dismissButton = {
                TextButton(onClick = { showAddNodeDialog = false }) { Text("Cancel") }
            }
        )
    }

    showExportDialog?.let { exported ->
        AlertDialog(
            onDismissRequest = { showExportDialog = null },
            title = { Text("Export Workflow JSON") },
            text = {
                OutlinedTextField(
                    value = exported,
                    onValueChange = {},
                    readOnly = true,
                    modifier = Modifier.fillMaxWidth().height(220.dp),
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                )
            },
            confirmButton = {
                Button(onClick = {
                    clipboard.setText(AnnotatedString(exported))
                    showExportDialog = null
                    scope.launch { snackbarHostState.showSnackbar("Copied workflow JSON") }
                }) { Text("Copy") }
            },
            dismissButton = {
                TextButton(onClick = { showExportDialog = null }) { Text("Close") }
            }
        )
    }

    if (showImportDialog) {
        AlertDialog(
            onDismissRequest = { showImportDialog = false },
            title = { Text("Import Workflow JSON") },
            text = {
                OutlinedTextField(
                    value = importJsonText,
                    onValueChange = { importJsonText = it },
                    label = { Text("Paste exported WorkflowDefinition JSON") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(180.dp)
                        .testTag("workflow_import_input"),
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        when (val res = valdevra.workflowEngine.importJson(importJsonText)) {
                            is ValdevraResult.Success -> {
                                scope.launch {
                                    val saved = valdevra.workflowEngine.save(res.value)
                                    selectedWfId = saved.id
                                    snackbarHostState.showSnackbar("Imported ${saved.name}")
                                }
                                importJsonText = ""
                                showImportDialog = false
                            }
                            is ValdevraResult.Failure -> {
                                scope.launch { snackbarHostState.showSnackbar("Import error: ${res.message}") }
                            }
                        }
                    },
                    modifier = Modifier.testTag("workflow_import_confirm")
                ) { Text("Import") }
            },
            dismissButton = {
                TextButton(onClick = { showImportDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showAddEdgeDialog && activeWorkflow != null) {
        val wf = activeWorkflow
        var fromId by remember { mutableStateOf(wf.nodes.firstOrNull()?.id.orEmpty()) }
        var toId by remember { mutableStateOf(wf.nodes.lastOrNull()?.id.orEmpty()) }
        var condLabel by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddEdgeDialog = false },
            title = { Text("Connect Nodes") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("From Node", style = MaterialTheme.typography.labelMedium)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.height(72.dp).verticalScroll(rememberScrollState())
                    ) {
                        wf.nodes.forEach { n ->
                            FilterChip(selected = fromId == n.id, onClick = { fromId = n.id }, label = { Text(n.label) })
                        }
                    }
                    Text("To Node", style = MaterialTheme.typography.labelMedium)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.height(72.dp).verticalScroll(rememberScrollState())
                    ) {
                        wf.nodes.forEach { n ->
                            FilterChip(selected = toId == n.id, onClick = { toId = n.id }, label = { Text(n.label) })
                        }
                    }
                    OutlinedTextField(
                        value = condLabel,
                        onValueChange = { condLabel = it },
                        label = { Text("Condition Label (optional: true / false)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = fromId.isNotBlank() && toId.isNotBlank() && fromId != toId,
                    onClick = {
                        scope.launch {
                            valdevra.workflowEngine.save(
                                wf.copy(edges = wf.edges + WorkflowEdge(fromNodeId = fromId, toNodeId = toId, conditionLabel = condLabel.trim()))
                            )
                            snackbarHostState.showSnackbar("Connected $fromId -> $toId")
                        }
                        showAddEdgeDialog = false
                    }
                ) { Text("Connect") }
            },
            dismissButton = {
                TextButton(onClick = { showAddEdgeDialog = false }) { Text("Cancel") }
            }
        )
    }
}
