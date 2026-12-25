package com.example.feature.valdevra

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.HealthAndSafety
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.RocketLaunch
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.database.UsageMetricEntity
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.IndigoSpark
import com.example.ui.theme.RoseError
import com.valdevra.sdk.Valdevra
import com.valdevra.sdk.ValdevraSdkDocs
import com.valdevra.sdk.core.ValdevraResult
import com.valdevra.sdk.core.ValdevraSdkInfo
import com.valdevra.sdk.memory.MemoryScope
import com.valdevra.sdk.routing.ValdevraModelRouter
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ValdevraEcosystemScreen(
    valdevra: Valdevra,
    activeProjectId: String?,
    usageMetricsFlow: Flow<List<UsageMetricEntity>>,
    remoteBuildUrlFlow: Flow<String> = kotlinx.coroutines.flow.emptyFlow(),
    onOpenScaffoldedProject: (String) -> Unit,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val clipboard = LocalClipboardManager.current

    LaunchedEffect(Unit) { valdevra.ensureHydrated() }
    BackHandler(onBack = onBack)

    var selectedTab by remember { mutableIntStateOf(0) }
    val plugins by valdevra.pluginRegistry.plugins.collectAsStateWithLifecycle()
    val tools by valdevra.toolRegistry.tools.collectAsStateWithLifecycle()
    val memoryEntries by valdevra.memoryStore.entries.collectAsStateWithLifecycle(initialValue = emptyList())
    val traces by valdevra.observability.events.collectAsStateWithLifecycle()
    val artifacts by valdevra.artifactRegistry.artifacts.collectAsStateWithLifecycle()
    val patchSnapshots by valdevra.safePatchEngine.snapshots.collectAsStateWithLifecycle()
    val lifecycleEvents by valdevra.eventBus.recentEvents.collectAsStateWithLifecycle()
    val sessions by valdevra.sessionManager.sessions.collectAsStateWithLifecycle()
    val usageEntries by valdevra.usageTracker.entries.collectAsStateWithLifecycle()
    val budgetLimitUsd by valdevra.usageTracker.budgetLimitUsd.collectAsStateWithLifecycle()
    val recentBuilds by valdevra.codegen.recentBuilds.collectAsStateWithLifecycle()
    val providerHealthMap by valdevra.usageTracker.providerHealth.collectAsStateWithLifecycle()
    val usageMetrics by usageMetricsFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val remoteBuildUrl by remoteBuildUrlFlow.collectAsStateWithLifecycle(initialValue = "")
    val liveRemoteBuildStatus = remember(remoteBuildUrl, valdevra.remoteBuildAdapter) {
        val trimmed = remoteBuildUrl.trim()
        when {
            trimmed.startsWith("https://", ignoreCase = true) ->
                "${com.valdevra.sdk.ci.BuildOrigin.REMOTE_CI.displayName} (configured)"
            trimmed.isNotEmpty() ->
                "Invalid endpoint (HTTPS required)"
            else ->
                "${valdevra.remoteBuildAdapter.origin.displayName} (${if (valdevra.remoteBuildAdapter.isConfigured) "configured" else "not configured"})"
        }
    }
    val buildEnv = remember { valdevra.detectBuildEnvironment() }
    val templates = remember { valdevra.listTemplates() }

    Scaffold(
        contentWindowInsets = WindowInsets.navigationBars,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(ValdevraSdkInfo.SDK_NAME, style = MaterialTheme.typography.titleMedium)
                        Text(
                            "v${ValdevraSdkInfo.SDK_VERSION} · Plugins, Memory, Metrics, Templates, Security & Zero-Tokens",
                            style = MaterialTheme.typography.labelSmall,
                            color = ElectricCyan
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("ecosystem_back_button")) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            ScrollableTabRow(selectedTabIndex = selectedTab, edgePadding = 8.dp) {
                Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }, text = { Text("Plugins") }, modifier = Modifier.testTag("eco_tab_plugins"))
                Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }, text = { Text("Memory") }, modifier = Modifier.testTag("eco_tab_memory"))
                Tab(selected = selectedTab == 2, onClick = { selectedTab = 2 }, text = { Text("Metrics") }, modifier = Modifier.testTag("eco_tab_metrics"))
                Tab(selected = selectedTab == 3, onClick = { selectedTab = 3 }, text = { Text("Templates") }, modifier = Modifier.testTag("eco_tab_templates"))
                Tab(selected = selectedTab == 4, onClick = { selectedTab = 4 }, text = { Text("Security") }, modifier = Modifier.testTag("eco_tab_security"))
                Tab(selected = selectedTab == 5, onClick = { selectedTab = 5 }, text = { Text("Zero-Tokens") }, modifier = Modifier.testTag("eco_tab_zero_tokens"))
            }

            when (selectedTab) {
                0 -> PluginsTab(
                    plugins = plugins,
                    tools = tools,
                    onToggle = { id, enabled ->
                        scope.launch {
                            snackbarHostState.showSnackbar(valdevra.pluginRegistry.setEnabled(id, enabled))
                        }
                    },
                    onDiagnostics = { id ->
                        snackbarHostState.let { host ->
                            scope.launch { host.showSnackbar(valdevra.pluginRegistry.runDiagnostics(id)) }
                        }
                    },
                    onExportRegistry = {
                        clipboard.setText(AnnotatedString(valdevra.pluginRegistry.exportRegistryMarkdown()))
                        scope.launch { snackbarHostState.showSnackbar("Plugin registry copied to clipboard") }
                    }
                )
                1 -> MemoryTab(
                    entries = memoryEntries,
                    activeProjectId = activeProjectId,
                    onAdd = { memScope, key, content, onResult ->
                        scope.launch {
                            when (val res = valdevra.memoryStore.remember(memScope, activeProjectId ?: "global", key, content, "user")) {
                                is ValdevraResult.Success -> {
                                    snackbarHostState.showSnackbar("Saved memory '${res.value.key}'")
                                    onResult(true)
                                }
                                is ValdevraResult.Failure -> {
                                    snackbarHostState.showSnackbar(res.message)
                                    onResult(false)
                                }
                            }
                        }
                    },
                    onDelete = { id -> scope.launch { valdevra.memoryStore.forget(id) } },
                    onPrune = {
                        scope.launch {
                            val removed = valdevra.memoryStore.pruneExpired()
                            snackbarHostState.showSnackbar("Pruned $removed expired memory entry(s)")
                        }
                    },
                    onExport = {
                        val md = valdevra.memoryStore.exportMarkdownReport(activeProjectId)
                        clipboard.setText(AnnotatedString(md))
                        scope.launch { snackbarHostState.showSnackbar("Memory snapshot copied to clipboard") }
                    }
                )
                2 -> ObservabilityTab(
                    traces = traces,
                    usageMetrics = usageMetrics,
                    usageSummary = remember(usageEntries, budgetLimitUsd) { valdevra.usageTracker.summarize() },
                    onSetBudgetLimit = { limit ->
                        valdevra.usageTracker.setBudgetLimitUsd(limit)
                        scope.launch {
                            snackbarHostState.showSnackbar(
                                if (limit == null) "Budget alert cleared" else "Budget alert set to $${"%.2f".format(limit)}"
                            )
                        }
                    },
                    buildEnv = buildEnv,
                    remoteBuildStatus = liveRemoteBuildStatus,
                    artifactCount = artifacts.size,
                    sessions = sessions,
                    patchSnapshots = patchSnapshots,
                    lifecycleEvents = lifecycleEvents,
                    canRollback = activeProjectId != null,
                    onRollbackPatch = { snap ->
                        val pid = activeProjectId ?: return@ObservabilityTab
                        scope.launch {
                            when (val res = valdevra.rollbackPatch(pid, snap.id)) {
                                is ValdevraResult.Success -> snackbarHostState.showSnackbar("Rolled back ${res.value.relativePath}")
                                is ValdevraResult.Failure -> snackbarHostState.showSnackbar(res.message)
                            }
                        }
                    },
                    onClearSessions = { valdevra.sessionManager.clear() },
                    onClearEvents = { valdevra.eventBus.clear() },
                    onExportManifest = {
                        clipboard.setText(AnnotatedString(valdevra.artifactRegistry.exportManifestMarkdown(activeProjectId)))
                        scope.launch { snackbarHostState.showSnackbar("Artifact manifest copied to clipboard") }
                    },
                    onExportReport = {
                        clipboard.setText(AnnotatedString(valdevra.observability.exportMarkdownReport()))
                        scope.launch { snackbarHostState.showSnackbar("Diagnostics Markdown copied to clipboard") }
                    },
                    onClearTraces = { valdevra.observability.clear() },
                    codegenSummary = remember(recentBuilds) { valdevra.codegen.summarizeTelemetry() },
                    recentBuilds = recentBuilds,
                    providerHealth = remember(providerHealthMap) { providerHealthMap.values.sortedBy { it.providerId } },
                    onResetHealth = {
                        valdevra.usageTracker.clear()
                        scope.launch { snackbarHostState.showSnackbar("Provider health and session usage reset") }
                    }
                )
                3 -> TemplatesAndSdkTab(
                    templates = templates,
                    onScaffold = { tplId ->
                        scope.launch {
                            when (val res = valdevra.scaffoldTemplate(tplId)) {
                                is ValdevraResult.Success -> {
                                    snackbarHostState.showSnackbar("Scaffolded ${res.value.name}")
                                    onOpenScaffoldedProject(res.value.id)
                                }
                                is ValdevraResult.Failure -> snackbarHostState.showSnackbar(res.message)
                            }
                        }
                    },
                    onCopy = { label, text ->
                        clipboard.setText(AnnotatedString(text))
                        scope.launch { snackbarHostState.showSnackbar("Copied $label") }
                    }
                )
                4 -> ValdevraSecurityTab(
                    valdevra = valdevra,
                    activeProjectId = activeProjectId,
                    onMessage = { msg -> scope.launch { snackbarHostState.showSnackbar(msg) } }
                )
                5 -> ValdevraZeroTokenTab(
                    valdevra = valdevra,
                    activeProjectId = activeProjectId,
                    onOpenProject = onOpenScaffoldedProject,
                    onMessage = { msg -> scope.launch { snackbarHostState.showSnackbar(msg) } }
                )
            }
        }
    }
}

@Composable
private fun PluginsTab(
    plugins: List<com.valdevra.sdk.plugins.ValdevraPluginRecord>,
    tools: List<com.valdevra.sdk.plugins.ValdevraToolDefinition>,
    onToggle: (String, Boolean) -> Unit,
    onDiagnostics: (String) -> Unit,
    onExportRegistry: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Plugins (${plugins.size})", style = MaterialTheme.typography.titleSmall, color = ElectricCyan)
                OutlinedButton(
                    onClick = onExportRegistry,
                    modifier = Modifier.testTag("eco_export_plugins_button")
                ) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Copy MD")
                }
            }
        }
        items(plugins, key = { it.metadata.id }) { rec ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                border = BorderStroke(1.dp, if (rec.enabled) EmeraldSuccess.copy(alpha = 0.5f) else MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Rounded.Extension, contentDescription = null, tint = IndigoSpark)
                            Spacer(Modifier.width(8.dp))
                            Column {
                                Text(rec.metadata.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "${rec.metadata.category.label} · v${rec.metadata.version} · ${rec.status}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (rec.enabled) EmeraldSuccess else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Switch(checked = rec.enabled, onCheckedChange = { onToggle(rec.metadata.id, it) })
                    }
                    Text(rec.metadata.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (rec.metadata.dependsOnPluginIds.isNotEmpty()) {
                        Text("Requires: ${rec.metadata.dependsOnPluginIds.joinToString()}", style = MaterialTheme.typography.labelSmall, color = AmberWarning)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(rec.lastDiagnostic, style = MaterialTheme.typography.labelSmall, color = ElectricCyan, modifier = Modifier.weight(1f))
                        OutlinedButton(onClick = { onDiagnostics(rec.metadata.id) }) {
                            Icon(Icons.Rounded.HealthAndSafety, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Check")
                        }
                    }
                }
            }
        }
        item {
            Spacer(Modifier.height(6.dp))
            Text("Registered Workspace Tools (${tools.size})", style = MaterialTheme.typography.titleSmall, color = ElectricCyan)
        }
        items(tools, key = { it.name }) { tool ->
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = MaterialTheme.shapes.small,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Row(modifier = Modifier.padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(tool.name, style = MaterialTheme.typography.labelLarge.copy(fontFamily = FontFamily.Monospace))
                        Text(tool.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(tool.requiredPermission.name, style = MaterialTheme.typography.labelSmall, color = AmberWarning)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MemoryTab(
    entries: List<com.valdevra.sdk.memory.ValdevraMemoryEntry>,
    activeProjectId: String?,
    onAdd: (MemoryScope, String, String, (Boolean) -> Unit) -> Unit,
    onDelete: (String) -> Unit,
    onPrune: () -> Unit,
    onExport: () -> Unit
) {
    var selectedScope by remember { mutableStateOf(MemoryScope.PROJECT) }
    var keyInput by remember { mutableStateOf("") }
    var contentInput by remember { mutableStateOf("") }
    var search by remember { mutableStateOf("") }

    val filtered = remember(entries, search) {
        val q = search.trim().lowercase()
        if (q.isBlank()) entries else entries.filter { e ->
            q in e.key.lowercase() ||
                q in e.content.lowercase() ||
                q in e.scope.label.lowercase() ||
                e.tags.any { q in it.lowercase() }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Add Scoped Memory (Secrets Blocked Automatically)",
                        style = MaterialTheme.typography.titleSmall,
                        color = ElectricCyan
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        MemoryScope.entries.forEach { s ->
                            FilterChip(selected = selectedScope == s, onClick = { selectedScope = s }, label = { Text(s.label) })
                        }
                    }
                    OutlinedTextField(
                        value = keyInput,
                        onValueChange = { keyInput = it },
                        label = { Text("Memory Key") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("memory_key_input")
                    )
                    OutlinedTextField(
                        value = contentInput,
                        onValueChange = { contentInput = it },
                        label = { Text("Content (owner: ${activeProjectId ?: "global"})") },
                        modifier = Modifier.fillMaxWidth().testTag("memory_content_input")
                    )
                    Button(
                        onClick = {
                            onAdd(selectedScope, keyInput, contentInput) { saved ->
                                if (saved) {
                                    keyInput = ""
                                    contentInput = ""
                                }
                            }
                        },
                        enabled = keyInput.isNotBlank() && contentInput.isNotBlank(),
                        modifier = Modifier.fillMaxWidth().testTag("memory_save_button")
                    ) { Text("Save Memory") }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onPrune, modifier = Modifier.weight(1f)) { Text("Prune") }
                        OutlinedButton(
                            onClick = onExport,
                            modifier = Modifier.weight(1f).testTag("memory_export_button")
                        ) { Text("Copy MD") }
                    }
                }
            }
        }
        item {
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                label = { Text("Search saved memory") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }
        items(filtered, key = { it.id }) { e ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Memory, contentDescription = null, tint = IndigoSpark, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(e.key, style = MaterialTheme.typography.titleSmall)
                        }
                        Text("${e.scope.label} · ${e.ownerId} · via ${e.provenance}", style = MaterialTheme.typography.labelSmall, color = ElectricCyan)
                        Text(e.content, style = MaterialTheme.typography.bodySmall)
                    }
                    IconButton(onClick = { onDelete(e.id) }) {
                        Icon(Icons.Rounded.Delete, contentDescription = "Delete memory ${e.key}", tint = RoseError)
                    }
                }
            }
        }
    }
}

@Composable
private fun ObservabilityTab(
    traces: List<com.valdevra.sdk.observability.ValdevraTraceEvent>,
    usageMetrics: List<UsageMetricEntity>,
    usageSummary: com.valdevra.sdk.routing.UsageSummary,
    onSetBudgetLimit: (Double?) -> Unit,
    buildEnv: com.valdevra.sdk.templates.BuildEnvironmentCapabilities,
    remoteBuildStatus: String,
    artifactCount: Int,
    sessions: List<com.valdevra.sdk.session.ValdevraSessionRecord>,
    patchSnapshots: List<com.valdevra.sdk.patch.PatchSnapshot>,
    lifecycleEvents: List<com.valdevra.sdk.hooks.ValdevraLifecycleEvent>,
    canRollback: Boolean,
    onRollbackPatch: (com.valdevra.sdk.patch.PatchSnapshot) -> Unit,
    onClearSessions: () -> Unit,
    onClearEvents: () -> Unit,
    onExportManifest: () -> Unit,
    onExportReport: () -> Unit,
    onClearTraces: () -> Unit,
    codegenSummary: com.valdevra.sdk.codegen.CodegenTelemetrySummary,
    recentBuilds: List<com.valdevra.sdk.codegen.CodegenBuildTelemetry>,
    providerHealth: List<com.valdevra.sdk.routing.ProviderHealthRecord>,
    onResetHealth: () -> Unit
) {
    val totalPrompt = usageMetrics.sumOf { it.promptTokens.toLong() }
    val totalCompletion = usageMetrics.sumOf { it.completionTokens.toLong() }
    val estCost = usageMetrics.sumOf {
        ValdevraModelRouter.estimateCostUsd(it.modelName, it.promptTokens.toLong(), it.completionTokens.toLong()) ?: 0.0
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag("eco_metrics_list"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Build, contentDescription = null, tint = AmberWarning)
                        Spacer(Modifier.width(8.dp))
                        Text("Build Environment & Toolchain", style = MaterialTheme.typography.titleSmall)
                    }
                    Text("Device: ${buildEnv.deviceModel} (API ${buildEnv.androidApiLevel})", style = MaterialTheme.typography.bodySmall)
                    Text("RAM: ${buildEnv.availableRamMb} MB free / ${buildEnv.totalRamMb} MB · ${buildEnv.cpuCores} cores · Thermal: ${buildEnv.thermalStatus}", style = MaterialTheme.typography.bodySmall)
                    Text("JDK: ${buildEnv.localJdkAvailable} · Android SDK: ${buildEnv.localAndroidSdkAvailable} · Gradle: ${buildEnv.localGradleAvailable}", style = MaterialTheme.typography.labelSmall, color = ElectricCyan)
                    Text("Mode: ${buildEnv.recommendedBuildMode}", style = MaterialTheme.typography.labelMedium, color = EmeraldSuccess)
                    Text("Remote CI: $remoteBuildStatus", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(buildEnv.honestyNote, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        item {
            var budgetDraft by remember(usageSummary.budgetLimitUsd) {
                mutableStateOf(usageSummary.budgetLimitUsd?.let { "%.2f".format(it) }.orEmpty())
            }
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                border = BorderStroke(
                    1.dp,
                    if (usageSummary.budgetExceeded) RoseError
                    else if (usageSummary.budgetAlertThresholdReached) AmberWarning
                    else MaterialTheme.colorScheme.outlineVariant
                )
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Token & Cost Ledger (Recorded Usage)", style = MaterialTheme.typography.titleSmall, color = ElectricCyan)
                    Text("Room logged: ${usageMetrics.size} req · Prompt: $totalPrompt · Completion: $totalCompletion", style = MaterialTheme.typography.bodySmall)
                    Text(
                        "SDK session tracker: ${usageSummary.requestCount} req (${usageSummary.verifiedRequestCount} verified / ${usageSummary.estimatedRequestCount} est.) · Cached: ${usageSummary.cachedTokens}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "Estimated Cost (Reference Table — Estimate Only): $${"%.4f".format(estCost + usageSummary.estimatedTotalCostUsd)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (usageSummary.budgetExceeded) RoseError else AmberWarning
                    )
                    if (usageSummary.budgetExceeded) {
                        Text(
                            "Budget limit exceeded ($${"%.2f".format(usageSummary.budgetLimitUsd ?: 0.0)}).",
                            style = MaterialTheme.typography.labelSmall,
                            color = RoseError
                        )
                    } else if (usageSummary.budgetAlertThresholdReached) {
                        Text(
                            "Approaching budget limit (80%+ of $${"%.2f".format(usageSummary.budgetLimitUsd ?: 0.0)}).",
                            style = MaterialTheme.typography.labelSmall,
                            color = AmberWarning
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = budgetDraft,
                            onValueChange = { budgetDraft = it },
                            label = { Text("Alert limit (USD)") },
                            singleLine = true,
                            modifier = Modifier.weight(1f).testTag("eco_budget_input")
                        )
                        OutlinedButton(
                            onClick = {
                                val parsed = budgetDraft.trim().toDoubleOrNull()
                                onSetBudgetLimit(parsed)
                            },
                            modifier = Modifier.testTag("eco_budget_save_button")
                        ) {
                            Text("Set")
                        }
                    }
                }
            }
        }
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Artifacts, Patches & Lifecycle Hooks", style = MaterialTheme.typography.titleSmall, color = IndigoSpark)
                    Text(
                        "Artifacts: $artifactCount · Sessions: ${sessions.size} · Patch Snapshots: ${patchSnapshots.size} · Hook Events: ${lifecycleEvents.size}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedButton(
                        onClick = onExportManifest,
                        modifier = Modifier.fillMaxWidth().testTag("eco_export_manifest_button")
                    ) {
                        Text("Copy Artifact Manifest MD")
                    }
                }
            }
        }
        item {
            FastCodegenTelemetryCard(summary = codegenSummary, recentBuilds = recentBuilds)
        }
        item {
            ProviderHealthCard(healthRecords = providerHealth, onResetHealth = onResetHealth)
        }
        item {
            SessionsRuntimeCard(sessions = sessions, onClearSessions = onClearSessions)
        }
        item {
            PatchSnapshotsCard(
                snapshots = patchSnapshots,
                canRollback = canRollback,
                onRollback = onRollbackPatch
            )
        }
        item {
            LifecycleEventsCard(events = lifecycleEvents, onClearEvents = onClearEvents)
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onExportReport, modifier = Modifier.weight(1f).testTag("eco_export_report_button")) {
                    Text("Export Diagnostics MD")
                }
                OutlinedButton(onClick = onClearTraces) { Text("Clear Traces") }
            }
        }
        item {
            Text("Structured Trace Timeline (${traces.size})", style = MaterialTheme.typography.titleSmall)
        }
        items(traces.take(40), key = { it.id }) { evt ->
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = MaterialTheme.shapes.small,
                border = BorderStroke(1.dp, if (evt.success) MaterialTheme.colorScheme.outlineVariant else RoseError)
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(10.dp)) {
                    Text(
                        "[${evt.kind.name}] ${evt.title} · ${evt.latencyMs}ms",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (evt.success) EmeraldSuccess else RoseError
                    )
                    Text(evt.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TemplatesAndSdkTab(
    templates: List<com.valdevra.sdk.templates.NativeAndroidTemplate>,
    onScaffold: (String) -> Unit,
    onCopy: (String, String) -> Unit
) {
    var query by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf<String?>(null) }
    val categories = remember(templates) { templates.map { it.category }.distinct().sorted() }
    val gateReports = remember(templates) {
        templates.associate { tpl ->
            tpl.id to com.valdevra.sdk.testing.ValdevraQualityGate.evaluate(tpl.id, tpl.files)
        }
    }
    val filtered = remember(templates, query, selectedCategory) {
        val q = query.trim().lowercase()
        templates.filter { tpl ->
            val catOk = selectedCategory == null || tpl.category == selectedCategory
            val qOk = q.isEmpty() ||
                tpl.name.lowercase().contains(q) ||
                tpl.description.lowercase().contains(q) ||
                tpl.category.lowercase().contains(q) ||
                tpl.architectureLabel.lowercase().contains(q)
            catOk && qOk
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag("templates_list"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text(
                "Native Android Templates (${filtered.size}/${templates.size})",
                style = MaterialTheme.typography.titleSmall,
                color = ElectricCyan
            )
        }
        item {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text("Search templates") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("templates_search_input")
            )
        }
        item {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                FilterChip(
                    selected = selectedCategory == null,
                    onClick = { selectedCategory = null },
                    label = { Text("All") },
                    modifier = Modifier.testTag("template_cat_all")
                )
                categories.forEach { cat ->
                    val slug = cat.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_')
                    FilterChip(
                        selected = selectedCategory == cat,
                        onClick = { selectedCategory = if (selectedCategory == cat) null else cat },
                        label = { Text(cat) },
                        modifier = Modifier.testTag("template_cat_$slug")
                    )
                }
            }
        }
        if (filtered.isEmpty()) {
            item {
                Text(
                    "No templates match your current filter.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp)
                )
            }
        }
        items(filtered, key = { it.id }) { tpl ->
            val qg = gateReports[tpl.id]
            val qgColor = when {
                qg == null -> MaterialTheme.colorScheme.onSurfaceVariant
                !qg.gatePassed -> RoseError
                qg.passedCount < qg.totalCount -> AmberWarning
                else -> EmeraldSuccess
            }
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(tpl.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text("${tpl.category} · ${tpl.architectureLabel} · ${tpl.files.size} files", style = MaterialTheme.typography.labelSmall, color = IndigoSpark)
                        }
                        Button(
                            onClick = { onScaffold(tpl.id) },
                            modifier = Modifier.testTag("scaffold_${tpl.id}")
                        ) {
                            Icon(Icons.Rounded.RocketLaunch, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Create")
                        }
                    }
                    Text(tpl.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (qg != null) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            shape = MaterialTheme.shapes.small,
                            border = BorderStroke(1.dp, qgColor.copy(alpha = 0.6f))
                        ) {
                            Text(
                                text = "Quality Gate ${qg.passedCount}/${qg.totalCount}" +
                                    if (qg.passedCount == qg.totalCount) " · Verified" else if (qg.gatePassed) " · Warnings" else " · Blocked",
                                style = MaterialTheme.typography.labelSmall,
                                color = qgColor,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }
        }
        item {
            Spacer(Modifier.height(6.dp))
            BlueprintAnalyzerCard()
        }
        item {
            Spacer(Modifier.height(6.dp))
            Text("Third-Party Developer SDK Integration", style = MaterialTheme.typography.titleSmall, color = ElectricCyan)
        }
        item {
            SdkSnippetCard(
                title = "Gradle BOM Setup (${ValdevraSdkInfo.BOM_ARTIFACT})",
                snippet = ValdevraSdkDocs.gradleBomSnippet,
                onCopy = { onCopy("Gradle BOM snippet", ValdevraSdkDocs.gradleBomSnippet) }
            )
        }
        item {
            SdkSnippetCard(
                title = "Public Kotlin API Quickstart",
                snippet = ValdevraSdkDocs.kotlinInitSnippet,
                onCopy = { onCopy("Kotlin quickstart snippet", ValdevraSdkDocs.kotlinInitSnippet) }
            )
        }
    }
}

@Composable
private fun BlueprintAnalyzerCard() {
    var idea by remember { mutableStateOf("") }
    var analysis by remember { mutableStateOf<com.valdevra.sdk.planner.RequirementAnalysis?>(null) }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Requirement & Architecture Analyzer", style = MaterialTheme.typography.titleSmall, color = ElectricCyan)
            OutlinedTextField(
                value = idea,
                onValueChange = { idea = it },
                label = { Text("Describe your Android app idea") },
                modifier = Modifier.fillMaxWidth().testTag("blueprint_idea_input")
            )
            OutlinedButton(
                onClick = { analysis = com.valdevra.sdk.planner.ValdevraRequirementAnalyzer.analyze(idea) },
                enabled = idea.isNotBlank(),
                modifier = Modifier.fillMaxWidth().testTag("blueprint_analyze_button")
            ) {
                Text("Analyze Architecture & Gaps")
            }
            analysis?.let { a ->
                Text("Tier: ${a.architectureTier.label}", style = MaterialTheme.typography.labelMedium, color = EmeraldSuccess)
                Text("Screens: ${a.screens.joinToString()}", style = MaterialTheme.typography.bodySmall)
                Text("Models: ${a.dataModels.joinToString()}", style = MaterialTheme.typography.bodySmall)
                Text("Permissions: ${a.permissions.joinToString()}", style = MaterialTheme.typography.bodySmall, color = AmberWarning)
                if (a.clarifyingQuestions.isNotEmpty()) {
                    Text(
                        "Questions to clarify:\n" + a.clarifyingQuestions.joinToString("\n") { "• $it" },
                        style = MaterialTheme.typography.bodySmall,
                        color = ElectricCyan
                    )
                }
            }
        }
    }
}

@Composable
private fun SdkSnippetCard(title: String, snippet: String, onCopy: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Rounded.Code, contentDescription = null, tint = ElectricCyan, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(title, style = MaterialTheme.typography.labelLarge)
                }
                IconButton(onClick = onCopy) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy $title")
                }
            }
            Text(
                snippet,
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
