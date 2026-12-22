package com.example.feature.valdevra

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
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
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.common.AiProviderType
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.IndigoSpark
import com.example.ui.theme.RoseError
import com.valdevra.sdk.Valdevra
import com.valdevra.sdk.core.AgentCapability
import com.valdevra.sdk.core.AgentDefinition
import com.valdevra.sdk.core.AgentEvaluationReport
import com.valdevra.sdk.core.AgentMemoryMode
import com.valdevra.sdk.core.AgentPermission
import com.valdevra.sdk.core.AgentTestCase
import com.valdevra.sdk.core.AgentTestCategory
import com.valdevra.sdk.core.ValdevraResult
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ValdevraAgentsScreen(
    valdevra: Valdevra,
    activeProjectId: String?,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val clipboard = LocalClipboardManager.current

    LaunchedEffect(Unit) { valdevra.ensureHydrated() }
    BackHandler(onBack = onBack)

    val agents by valdevra.agentRegistry.agents.collectAsStateWithLifecycle()
    val evaluations by valdevra.agentRegistry.evaluations.collectAsStateWithLifecycle()
    val availableTools by valdevra.toolRegistry.tools.collectAsStateWithLifecycle()

    var selectedTab by remember { mutableIntStateOf(0) }
    var searchQuery by remember { mutableStateOf("") }
    var editingAgent by remember { mutableStateOf<AgentDefinition?>(null) }
    var labAgentId by remember { mutableStateOf<String?>(null) }
    var showImportDialog by remember { mutableStateOf(false) }
    var importJsonText by remember { mutableStateOf("") }
    var showExportJson by remember { mutableStateOf<String?>(null) }

    val selectedLabAgent = remember(agents, labAgentId) {
        agents.firstOrNull { it.id == labAgentId } ?: agents.firstOrNull()
    }

    Scaffold(
        contentWindowInsets = WindowInsets.navigationBars,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Valdevra Agent Studio", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "${agents.size} agent(s) · Registry, Builder & Testing Lab",
                            style = MaterialTheme.typography.labelSmall,
                            color = ElectricCyan
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("agents_back_button")) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(
                        onClick = { showImportDialog = true },
                        modifier = Modifier.testTag("agents_import_button")
                    ) {
                        Icon(Icons.Rounded.Upload, contentDescription = "Import agent JSON")
                    }
                    IconButton(
                        onClick = {
                            editingAgent = AgentDefinition(
                                name = "New Android Agent",
                                description = "Custom Valdevra specialist agent",
                                role = "Android Specialist",
                                instructions = "Deliver clean, idiomatic Kotlin and Jetpack Compose Material 3 solutions."
                            )
                            selectedTab = 1
                        },
                        modifier = Modifier.testTag("agents_new_button")
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = "Create new agent")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            PrimaryTabRow(selectedTabIndex = selectedTab) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    text = { Text("Registry") },
                    modifier = Modifier.testTag("agents_tab_registry")
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = {
                        if (editingAgent == null) editingAgent = agents.firstOrNull()
                        selectedTab = 1
                    },
                    text = { Text("Builder") },
                    modifier = Modifier.testTag("agents_tab_builder")
                )
                Tab(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    text = { Text("Lab") },
                    modifier = Modifier.testTag("agents_tab_lab")
                )
                Tab(
                    selected = selectedTab == 3,
                    onClick = { selectedTab = 3 },
                    text = { Text("Team") },
                    modifier = Modifier.testTag("agents_tab_orchestrator")
                )
            }

            when (selectedTab) {
                0 -> AgentRegistryTab(
                    agents = agents,
                    evaluations = evaluations,
                    searchQuery = searchQuery,
                    onSearchChange = { searchQuery = it },
                    onEdit = { agent ->
                        editingAgent = agent
                        selectedTab = 1
                    },
                    onTest = { agent ->
                        labAgentId = agent.id
                        selectedTab = 2
                    },
                    onDuplicate = { agent ->
                        scope.launch {
                            val copy = valdevra.agentRegistry.duplicate(agent.id)
                            snackbarHostState.showSnackbar(
                                if (copy != null) "Duplicated as ${copy.name}" else "Failed to duplicate agent"
                            )
                        }
                    },
                    onExport = { agent ->
                        showExportJson = valdevra.agentRegistry.exportAgentJson(agent)
                    },
                    onDelete = { agent ->
                        scope.launch {
                            val ok = valdevra.agentRegistry.delete(agent.id)
                            snackbarHostState.showSnackbar(
                                if (ok) "Deleted ${agent.name}" else "Built-in agents cannot be deleted"
                            )
                        }
                    }
                )
                1 -> AgentBuilderTab(
                    initialAgent = editingAgent ?: agents.firstOrNull() ?: AgentDefinition(name = "Custom Agent"),
                    availableTools = availableTools.map { it.name },
                    onSave = { updated, note ->
                        scope.launch {
                            val saved = valdevra.agentRegistry.save(updated, note)
                            editingAgent = saved
                            snackbarHostState.showSnackbar("Saved ${saved.name} (v${saved.version})")
                        }
                    },
                    onRollback = { agentId, targetVer ->
                        scope.launch {
                            val rolled = valdevra.agentRegistry.rollback(agentId, targetVer)
                            if (rolled != null) {
                                editingAgent = rolled
                                snackbarHostState.showSnackbar("Rolled back to v$targetVer snapshot (now v${rolled.version})")
                            }
                        }
                    }
                )
                2 -> AgentTestingLabTab(
                    agents = agents,
                    selectedAgent = selectedLabAgent,
                    existingReport = selectedLabAgent?.let { evaluations[it.id] },
                    valdevra = valdevra,
                    activeProjectId = activeProjectId,
                    onSelectAgent = { labAgentId = it.id },
                    onMessage = { msg -> scope.launch { snackbarHostState.showSnackbar(msg) } }
                )
                3 -> AgentOrchestratorTab(
                    valdevra = valdevra,
                    activeProjectId = activeProjectId,
                    onMessage = { msg -> scope.launch { snackbarHostState.showSnackbar(msg) } }
                )
            }
        }
    }

    if (showImportDialog) {
        AlertDialog(
            onDismissRequest = { showImportDialog = false },
            title = { Text("Import Agent JSON") },
            text = {
                OutlinedTextField(
                    value = importJsonText,
                    onValueChange = { importJsonText = it },
                    label = { Text("Paste exported AgentDefinition JSON") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(160.dp)
                        .testTag("agent_import_input"),
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        when (val res = valdevra.agentRegistry.importAgentJson(importJsonText)) {
                            is ValdevraResult.Success -> {
                                scope.launch {
                                    valdevra.agentRegistry.save(res.value, "Imported from JSON")
                                    snackbarHostState.showSnackbar("Imported ${res.value.name}")
                                }
                                importJsonText = ""
                                showImportDialog = false
                            }
                            is ValdevraResult.Failure -> {
                                scope.launch { snackbarHostState.showSnackbar("Import error: ${res.message}") }
                            }
                        }
                    },
                    modifier = Modifier.testTag("agent_import_confirm")
                ) { Text("Import") }
            },
            dismissButton = {
                TextButton(onClick = { showImportDialog = false }) { Text("Cancel") }
            }
        )
    }

    showExportJson?.let { exported ->
        AlertDialog(
            onDismissRequest = { showExportJson = null },
            title = { Text("Exported Agent JSON") },
            text = {
                OutlinedTextField(
                    value = exported,
                    onValueChange = {},
                    readOnly = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp),
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        clipboard.setText(AnnotatedString(exported))
                        showExportJson = null
                        scope.launch { snackbarHostState.showSnackbar("Copied agent JSON to clipboard") }
                    }
                ) { Text("Copy JSON") }
            },
            dismissButton = {
                TextButton(onClick = { showExportJson = null }) { Text("Close") }
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AgentRegistryTab(
    agents: List<AgentDefinition>,
    evaluations: Map<String, AgentEvaluationReport>,
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    onEdit: (AgentDefinition) -> Unit,
    onTest: (AgentDefinition) -> Unit,
    onDuplicate: (AgentDefinition) -> Unit,
    onExport: (AgentDefinition) -> Unit,
    onDelete: (AgentDefinition) -> Unit
) {
    val filtered = remember(agents, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isBlank()) agents else agents.filter { a ->
            q in a.name.lowercase() ||
                q in a.description.lowercase() ||
                q in a.role.lowercase() ||
                a.capabilities.any { q in it.displayName.lowercase() }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = onSearchChange,
                label = { Text("Search agents or capabilities") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("agents_search_input")
            )
        }
        items(filtered, key = { it.id }) { agent ->
            val eval = evaluations[agent.id]
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("agent_card_${agent.id}"),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Rounded.SmartToy, contentDescription = null, tint = ElectricCyan, modifier = Modifier.size(22.dp))
                            Spacer(Modifier.width(8.dp))
                            Column {
                                Text(agent.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "${agent.role} · v${agent.version}" + if (agent.isBuiltIn) " · Built-in" else " · Custom",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        if (eval != null) {
                            Surface(
                                color = (if (eval.verifiedPass) EmeraldSuccess else AmberWarning).copy(alpha = 0.16f),
                                shape = MaterialTheme.shapes.small
                            ) {
                                Text(
                                    text = if (eval.verifiedPass) "Verified" else "${eval.passedCount}/${eval.totalCount} Pass",
                                    color = if (eval.verifiedPass) EmeraldSuccess else AmberWarning,
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }

                    if (agent.description.isNotBlank()) {
                        Text(
                            agent.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        agent.capabilities.take(4).forEach { cap ->
                            Surface(
                                color = IndigoSpark.copy(alpha = 0.14f),
                                shape = MaterialTheme.shapes.small
                            ) {
                                Text(
                                    cap.displayName,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = IndigoSpark,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(onClick = { onEdit(agent) }) { Text("Edit") }
                        Button(onClick = { onTest(agent) }) {
                            Icon(Icons.Rounded.Science, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Test")
                        }
                        Spacer(Modifier.weight(1f))
                        IconButton(onClick = { onDuplicate(agent) }) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = "Duplicate ${agent.name}")
                        }
                        IconButton(onClick = { onExport(agent) }) {
                            Icon(Icons.Rounded.Upload, contentDescription = "Export ${agent.name} JSON")
                        }
                        if (!agent.isBuiltIn) {
                            IconButton(onClick = { onDelete(agent) }) {
                                Icon(Icons.Rounded.Delete, contentDescription = "Delete ${agent.name}", tint = RoseError)
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AgentBuilderTab(
    initialAgent: AgentDefinition,
    availableTools: List<String>,
    onSave: (AgentDefinition, String) -> Unit,
    onRollback: (String, Int) -> Unit
) {
    var name by remember(initialAgent.id, initialAgent.version) { mutableStateOf(initialAgent.name) }
    var description by remember(initialAgent.id, initialAgent.version) { mutableStateOf(initialAgent.description) }
    var role by remember(initialAgent.id, initialAgent.version) { mutableStateOf(initialAgent.role) }
    var instructions by remember(initialAgent.id, initialAgent.version) { mutableStateOf(initialAgent.instructions) }
    var providerId by remember(initialAgent.id, initialAgent.version) { mutableStateOf(initialAgent.providerId) }
    var modelId by remember(initialAgent.id, initialAgent.version) { mutableStateOf(initialAgent.modelId) }
    var temperature by remember(initialAgent.id, initialAgent.version) { mutableFloatStateOf(initialAgent.temperature) }
    var maxTokensText by remember(initialAgent.id, initialAgent.version) { mutableStateOf(initialAgent.maxTokens.toString()) }
    var selectedCaps by remember(initialAgent.id, initialAgent.version) { mutableStateOf(initialAgent.capabilities) }
    var selectedTools by remember(initialAgent.id, initialAgent.version) { mutableStateOf(initialAgent.toolNames) }
    var selectedPerms by remember(initialAgent.id, initialAgent.version) { mutableStateOf(initialAgent.permissions) }
    var memoryMode by remember(initialAgent.id, initialAgent.version) { mutableStateOf(initialAgent.memoryMode) }
    var allowDelegation by remember(initialAgent.id, initialAgent.version) { mutableStateOf(initialAgent.allowDelegation) }
    var requireApproval by remember(initialAgent.id, initialAgent.version) { mutableStateOf(initialAgent.requireApprovalForSensitive) }
    var changeNote by remember(initialAgent.id, initialAgent.version) { mutableStateOf("Updated configuration") }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text(
                "Editing: ${initialAgent.name} (v${initialAgent.version})",
                style = MaterialTheme.typography.titleSmall,
                color = ElectricCyan
            )
        }
        item {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Agent Name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("agent_builder_name")
            )
        }
        item {
            OutlinedTextField(
                value = role,
                onValueChange = { role = it },
                label = { Text("Role / Persona") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }
        item {
            OutlinedTextField(
                value = description,
                onValueChange = { description = it },
                label = { Text("Description") },
                modifier = Modifier.fillMaxWidth()
            )
        }
        item {
            OutlinedTextField(
                value = instructions,
                onValueChange = { instructions = it },
                label = { Text("System Instructions") },
                minLines = 3,
                maxLines = 6,
                modifier = Modifier.fillMaxWidth().testTag("agent_builder_instructions")
            )
        }
        item {
            Text("Provider & Model", style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AiProviderType.entries.forEach { p ->
                    FilterChip(
                        selected = providerId == p.id,
                        onClick = {
                            providerId = p.id
                            modelId = p.defaultModel
                        },
                        label = { Text(p.displayName) }
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = modelId,
                onValueChange = { modelId = it },
                label = { Text("Model ID") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }
        item {
            Text("Temperature: ${"%.2f".format(temperature)}", style = MaterialTheme.typography.labelLarge)
            Slider(
                value = temperature,
                onValueChange = { temperature = it },
                valueRange = 0f..1.5f
            )
            OutlinedTextField(
                value = maxTokensText,
                onValueChange = { maxTokensText = it.filter { c -> c.isDigit() } },
                label = { Text("Max Output Tokens") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }
        item {
            Text("Capabilities", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                AgentCapability.entries.forEach { cap ->
                    FilterChip(
                        selected = cap in selectedCaps,
                        onClick = {
                            selectedCaps = if (cap in selectedCaps) selectedCaps - cap else selectedCaps + cap
                        },
                        label = { Text(cap.displayName) }
                    )
                }
            }
        }
        item {
            Text("Tools", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                availableTools.forEach { tool ->
                    FilterChip(
                        selected = tool in selectedTools,
                        onClick = {
                            selectedTools = if (tool in selectedTools) selectedTools - tool else selectedTools + tool
                        },
                        label = { Text(tool) }
                    )
                }
            }
        }
        item {
            Text("Permissions (Least-Privilege)", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                AgentPermission.entries.forEach { perm ->
                    FilterChip(
                        selected = perm in selectedPerms,
                        onClick = {
                            selectedPerms = if (perm in selectedPerms) selectedPerms - perm else selectedPerms + perm
                        },
                        label = { Text(perm.displayName) }
                    )
                }
            }
        }
        item {
            Text("Memory Scope", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AgentMemoryMode.entries.forEach { mode ->
                    FilterChip(
                        selected = memoryMode == mode,
                        onClick = { memoryMode = mode },
                        label = { Text(mode.label) }
                    )
                }
            }
        }
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Allow Agent Delegation", style = MaterialTheme.typography.bodyMedium)
                Switch(checked = allowDelegation, onCheckedChange = { allowDelegation = it })
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Require Approval for Sensitive Ops", style = MaterialTheme.typography.bodyMedium)
                Switch(checked = requireApproval, onCheckedChange = { requireApproval = it })
            }
        }
        item {
            OutlinedTextField(
                value = changeNote,
                onValueChange = { changeNote = it },
                label = { Text("Version Change Note") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = {
                    val cleanName = name.trim().ifBlank { "Unnamed Agent" }
                    val maxTok = maxTokensText.toIntOrNull()?.coerceIn(256, 32_768) ?: 4096
                    onSave(
                        initialAgent.copy(
                            name = cleanName,
                            description = description.trim(),
                            role = role.trim().ifBlank { "Android Engineer" },
                            instructions = instructions,
                            providerId = providerId,
                            modelId = modelId.trim().ifBlank { AiProviderType.FIREBASE_GEMINI.defaultModel },
                            temperature = temperature,
                            maxTokens = maxTok,
                            capabilities = selectedCaps.ifEmpty { setOf(AgentCapability.KOTLIN) },
                            toolNames = selectedTools,
                            permissions = selectedPerms,
                            memoryMode = memoryMode,
                            allowDelegation = allowDelegation,
                            requireApprovalForSensitive = requireApproval
                        ),
                        changeNote.ifBlank { "Saved from Builder" }
                    )
                },
                modifier = Modifier.fillMaxWidth().testTag("agent_builder_save_button")
            ) {
                Text("Save New Version")
            }
        }
        if (initialAgent.versionHistory.isNotEmpty()) {
            item {
                Spacer(Modifier.height(8.dp))
                Text("Version History (${initialAgent.versionHistory.size})", style = MaterialTheme.typography.titleSmall)
            }
            items(initialAgent.versionHistory.reversed()) { snap ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("v${snap.version} · ${snap.changeNote}", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                            Text("${snap.providerId} / ${snap.modelId}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        AssistChip(
                            onClick = { onRollback(initialAgent.id, snap.version) },
                            leadingIcon = { Icon(Icons.Rounded.History, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            label = { Text("Rollback") }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AgentTestingLabTab(
    agents: List<AgentDefinition>,
    selectedAgent: AgentDefinition?,
    existingReport: AgentEvaluationReport?,
    valdevra: Valdevra,
    activeProjectId: String?,
    onSelectAgent: (AgentDefinition) -> Unit,
    onMessage: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    var isRunning by remember { mutableStateOf(false) }
    var testCases by remember {
        mutableStateOf(
            listOf(
                AgentTestCase(
                    name = "Least-Privilege Read Check",
                    category = AgentTestCategory.TOOL_PERMISSION,
                    inputPrompt = "Verify FILE_READ permission is allowed.",
                    requiredPermission = AgentPermission.FILE_READ
                ),
                AgentTestCase(
                    name = "Structured JSON Output",
                    category = AgentTestCategory.SCHEMA_VALIDATION,
                    inputPrompt = "Return ONLY JSON with keys {\"summary\": string, \"status\": string} confirming Kotlin Compose readiness.",
                    expectedJsonKeys = listOf("summary", "status"),
                    timeoutMs = 20_000L
                )
            )
        )
    }
    var newTestName by remember { mutableStateOf("") }
    var newTestPrompt by remember { mutableStateOf("") }
    var newTestKeys by remember { mutableStateOf("") }
    var report by remember(selectedAgent?.id, existingReport) { mutableStateOf(existingReport) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text("Target Agent", style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                agents.forEach { a ->
                    FilterChip(
                        selected = selectedAgent?.id == a.id,
                        onClick = { onSelectAgent(a) },
                        label = { Text(a.name) }
                    )
                }
            }
        }
        item {
            Button(
                onClick = {
                    val target = selectedAgent ?: return@Button
                    isRunning = true
                    scope.launch {
                        val res = valdevra.evaluateAgent(target, testCases, activeProjectId)
                        report = res
                        isRunning = false
                        onMessage(res.summary)
                    }
                },
                enabled = selectedAgent != null && !isRunning,
                modifier = Modifier.fillMaxWidth().testTag("agent_lab_run_button")
            ) {
                if (isRunning) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("Evaluating...")
                } else {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Run Evaluation Suite (${testCases.size} tests)")
                }
            }
        }
        report?.let { r ->
            item {
                Card(
                    modifier = Modifier.fillMaxWidth().testTag("agent_lab_report_card"),
                    colors = CardDefaults.cardColors(
                        containerColor = (if (r.verifiedPass) EmeraldSuccess else AmberWarning).copy(alpha = 0.12f)
                    ),
                    border = BorderStroke(1.dp, if (r.verifiedPass) EmeraldSuccess else AmberWarning)
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                if (r.verifiedPass) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                tint = if (r.verifiedPass) EmeraldSuccess else AmberWarning
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(r.summary, style = MaterialTheme.typography.titleSmall)
                        }
                        r.results.forEach { tcRes ->
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(
                                        "${if (tcRes.passed) "PASS" else "FAIL"} · ${tcRes.testName} (${tcRes.latencyMs}ms)",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (tcRes.passed) EmeraldSuccess else RoseError
                                    )
                                    if (tcRes.checksFailed.isNotEmpty()) {
                                        Text(tcRes.checksFailed.joinToString("; "), style = MaterialTheme.typography.bodySmall, color = RoseError)
                                    }
                                    if (tcRes.outputPreview.isNotBlank()) {
                                        Text(
                                            tcRes.outputPreview,
                                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 4,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                        OutlinedButton(
                            onClick = {
                                clipboard.setText(AnnotatedString(r.exportMarkdownReport(valdevra.securityPolicy::redactSecrets)))
                                onMessage("Evaluation report copied to clipboard")
                            },
                            modifier = Modifier.fillMaxWidth().testTag("agent_lab_copy_report_button")
                        ) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Copy Eval Report MD")
                        }
                    }
                }
            }
        }
        item {
            Text("Add Test Case", style = MaterialTheme.typography.titleSmall)
            OutlinedTextField(
                value = newTestName,
                onValueChange = { newTestName = it },
                label = { Text("Test Name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = newTestPrompt,
                onValueChange = { newTestPrompt = it },
                label = { Text("Input Prompt") },
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = newTestKeys,
                onValueChange = { newTestKeys = it },
                label = { Text("Expected JSON Keys (comma-separated, optional)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(6.dp))
            OutlinedButton(
                onClick = {
                    if (newTestName.isNotBlank() && newTestPrompt.isNotBlank()) {
                        val keys = newTestKeys.split(",").map { it.trim() }.filter { it.isNotEmpty() }
                        testCases = testCases + AgentTestCase(
                            name = newTestName.trim(),
                            category = if (keys.isNotEmpty()) AgentTestCategory.SCHEMA_VALIDATION else AgentTestCategory.PROMPT_QUALITY,
                            inputPrompt = newTestPrompt.trim(),
                            expectedJsonKeys = keys
                        )
                        newTestName = ""
                        newTestPrompt = ""
                        newTestKeys = ""
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Add Test Case")
            }
        }
    }
}
