package com.example.feature.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.AutoAwesomeMotion
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.common.SettingsPreferences
import com.example.core.common.StudioSettings
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.IndigoSpark
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.valdevra.sdk.Valdevra
import com.valdevra.sdk.ValdevraSdkDocs
import com.valdevra.sdk.config.ValdevraSettingsRegistry
import com.valdevra.sdk.core.ValdevraSdkInfo
import com.valdevra.sdk.intelligence.ValdevraKnowledgeEngine
import com.valdevra.sdk.workflow.WorkflowNodeType
import kotlinx.coroutines.launch

/**
 * Dedicated Settings page for managing the embedded Valdevra Android Studio SDK,
 * launching the Agent Builder / Workflow Builder / SDK Ecosystem console, viewing live stats,
 * inspecting supported providers, and copying Gradle/Kotlin integration snippets.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SettingsValdevraSdkPane(
    valdevra: Valdevra?,
    remoteBuildUrl: String,
    activeProjectId: String? = null,
    settings: StudioSettings = StudioSettings(),
    settingsPrefs: SettingsPreferences? = null,
    onOpenAgentBuilder: () -> Unit,
    onOpenWorkflowBuilder: () -> Unit,
    onOpenValdevraEcosystem: () -> Unit,
    onCopied: (String) -> Unit
) {
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var profileStatus by remember { mutableStateOf<String?>(null) }
    var profileVerified by remember { mutableStateOf<Boolean?>(null) }
    var showImportDialog by remember { mutableStateOf(false) }
    var importJsonInput by remember { mutableStateOf("") }
    var importError by remember { mutableStateOf<String?>(null) }
    val vcimk = settings.vcimkSettings

    if (valdevra == null) {
        Column(
            modifier = Modifier.fillMaxSize().padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(ValdevraSdkInfo.SDK_NAME, style = MaterialTheme.typography.titleMedium)
            Text(
                "SDK runtime is not attached in this preview.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        return
    }

    LaunchedEffect(valdevra) { valdevra.ensureHydrated() }

    val agents by valdevra.agentRegistry.agents.collectAsStateWithLifecycle()
    val workflows by valdevra.workflowEngine.workflows.collectAsStateWithLifecycle()
    val plugins by valdevra.pluginRegistry.plugins.collectAsStateWithLifecycle()
    val tools by valdevra.toolRegistry.tools.collectAsStateWithLifecycle()
    val artifacts by valdevra.artifactRegistry.artifacts.collectAsStateWithLifecycle()
    val patches by valdevra.safePatchEngine.snapshots.collectAsStateWithLifecycle()
    val events by valdevra.eventBus.recentEvents.collectAsStateWithLifecycle()
    val sessions by valdevra.sessionManager.sessions.collectAsStateWithLifecycle()
    val recentBuilds by valdevra.codegen.recentBuilds.collectAsStateWithLifecycle()
    val providerHealth by valdevra.usageTracker.providerHealth.collectAsStateWithLifecycle()
    val codegenSummary = remember(recentBuilds) { valdevra.codegen.summarizeTelemetry() }
    val providers = remember(valdevra) { valdevra.listProviders() }
    val templates = remember(valdevra) { valdevra.listTemplates() }
    val buildEnv = remember(valdevra) { valdevra.detectBuildEnvironment() }

    val remoteStatus = remember(remoteBuildUrl) {
        val trimmed = remoteBuildUrl.trim()
        when {
            trimmed.startsWith("https://", ignoreCase = true) -> "Remote CI configured (HTTPS)"
            trimmed.isNotEmpty() -> "Invalid endpoint (HTTPS required)"
            else -> "Not configured (export ZIP / set URL in Device tab)"
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag("settings_valdevra_sdk_pane"),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // 1. SDK Identity & Live Summary
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Extension, contentDescription = null, tint = EmeraldSuccess)
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text(ValdevraSdkInfo.SDK_NAME, style = MaterialTheme.typography.titleSmall)
                            Text(
                                "v${ValdevraSdkInfo.SDK_VERSION} · ${ValdevraSdkInfo.BOM_ARTIFACT}",
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                color = ElectricCyan
                            )
                        }
                    }
                    Text(
                        "${agents.size} agents · ${workflows.size} workflows (${WorkflowNodeType.entries.size} node types) · " +
                            "${plugins.size} plugins · ${tools.size} tools · ${templates.size} templates",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        "Sessions: ${sessions.size} · Artifacts: ${artifacts.size} · Safe patches: ${patches.size} · Hooks: ${events.size}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "Build mode: ${buildEnv.recommendedBuildMode} · Remote CI: $remoteStatus",
                        style = MaterialTheme.typography.labelSmall,
                        color = AmberWarning
                    )
                    Text(
                        text = buildString {
                            append("Fast Codegen: ${codegenSummary.totalBuilds} build(s), ${codegenSummary.totalFilesGenerated} file(s)")
                            if (codegenSummary.totalAutoRepairs > 0 || codegenSummary.totalSkeletonFiles > 0) {
                                append(" · ${codegenSummary.totalAutoRepairs} repair(s), ${codegenSummary.totalSkeletonFiles} skeleton")
                            }
                            if (codegenSummary.totalBuilds > 0) {
                                append(" · ${codegenSummary.lastTier}")
                            }
                            if (providerHealth.isNotEmpty()) {
                                val healthyCount = providerHealth.values.count {
                                    it.status == com.valdevra.sdk.routing.ProviderHealthStatus.HEALTHY
                                }
                                append(" · Health: $healthyCount/${providerHealth.size} OK")
                            }
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = EmeraldSuccess,
                        modifier = Modifier.testTag("sdk_live_codegen_stats")
                    )
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                val bundle = valdevra.exportDiagnosticsBundleMarkdown(activeProjectId)
                                clipboard.setText(AnnotatedString(bundle))
                                onCopied("SDK diagnostics bundle")
                            }
                        },
                        modifier = Modifier.fillMaxWidth().testTag("sdk_export_bundle_button")
                    ) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Copy SDK Diagnostics Bundle")
                    }
                }
            }
        }

        // 1b. VCIM-K Configuration Center
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth().testTag("vcimk_config_center_card")
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Tune, contentDescription = null, tint = ElectricCyan)
                        Spacer(Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("VCIM-K Configuration Center", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "${ValdevraSettingsRegistry.schemas.size} schemas · ${ValdevraKnowledgeEngine.records.size} knowledge domains (retrieval, not trained weights)",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Text(
                        "Priority: Session > Project > Global > System Default",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                        color = ElectricCyan
                    )
                    Text(
                        "Reasoning: ${vcimk.reasoningLevel.name} · Timeout: ${vcimk.providerTimeoutSeconds}s · " +
                            "MinSDK: ${vcimk.androidMinSdk} · ${vcimk.androidArchitecture} · " +
                            "${vcimk.androidDatabase}/${vcimk.androidDi}/${vcimk.androidNetworking} · " +
                            "Max repairs: ${vcimk.maxAutoRepairs} · HTTPS-only · Strict privacy",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text("Reasoning Level (syncs runtime thinking effort)", style = MaterialTheme.typography.labelMedium)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        listOf(
                            com.example.core.common.ThinkingEffort.LOW,
                            com.example.core.common.ThinkingEffort.MEDIUM,
                            com.example.core.common.ThinkingEffort.HIGH
                        ).forEach { effort ->
                            FilterChip(
                                selected = vcimk.reasoningLevel == effort,
                                enabled = settingsPrefs != null,
                                onClick = {
                                    if (settingsPrefs != null) {
                                        scope.launch {
                                            settingsPrefs.updateVcimkSettings { it.copy(reasoningLevel = effort) }
                                            profileStatus = "Reasoning set to ${effort.displayName} (synced with AI runtime)"
                                            profileVerified = true
                                        }
                                    }
                                },
                                label = { Text(effort.displayName, style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier.testTag("vcimk_reasoning_${effort.name.lowercase()}")
                            )
                        }
                    }
                    Text("Provider Request Timeout", style = MaterialTheme.typography.labelMedium)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        listOf(60, 120, 180, 300).forEach { seconds ->
                            FilterChip(
                                selected = vcimk.providerTimeoutSeconds == seconds,
                                enabled = settingsPrefs != null,
                                onClick = {
                                    if (settingsPrefs != null) {
                                        scope.launch {
                                            settingsPrefs.updateVcimkSettings { it.copy(providerTimeoutSeconds = seconds) }
                                            profileStatus = "Timeout set to ${seconds}s (enforced via withTimeout)"
                                            profileVerified = true
                                        }
                                    }
                                },
                                label = { Text("${seconds}s", style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier.testTag("vcimk_timeout_$seconds")
                            )
                        }
                    }
                    Text("Max Auto-Repairs Per Build", style = MaterialTheme.typography.labelMedium)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        listOf(1, 3, 5).forEach { limit ->
                            FilterChip(
                                selected = vcimk.maxAutoRepairs == limit,
                                enabled = settingsPrefs != null,
                                onClick = {
                                    if (settingsPrefs != null) {
                                        scope.launch {
                                            settingsPrefs.updateVcimkSettings { it.copy(maxAutoRepairs = limit) }
                                            profileStatus = "Max auto-repairs set to $limit"
                                            profileVerified = true
                                        }
                                    }
                                },
                                label = { Text("$limit pass${if (limit == 1) "" else "es"}", style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier.testTag("vcimk_repairs_$limit")
                            )
                        }
                    }
                    Text("Target Android Min SDK", style = MaterialTheme.typography.labelMedium)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        listOf(24, 26, 28).forEach { sdk ->
                            FilterChip(
                                selected = vcimk.androidMinSdk == sdk,
                                enabled = settingsPrefs != null,
                                onClick = {
                                    if (settingsPrefs != null) {
                                        scope.launch {
                                            settingsPrefs.updateVcimkSettings { it.copy(androidMinSdk = sdk) }
                                            profileStatus = "Target minSdk set to API $sdk (builds & knowledge routing)"
                                            profileVerified = true
                                        }
                                    }
                                },
                                label = { Text("API $sdk", style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier.testTag("vcimk_minsdk_$sdk")
                            )
                        }
                    }
                    Text("Android Stack Defaults", style = MaterialTheme.typography.labelMedium)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        listOf("CLEAN_ARCHITECTURE" to "Clean Arch", "MVVM" to "MVVM").forEach { (value, label) ->
                            FilterChip(
                                selected = vcimk.androidArchitecture == value,
                                enabled = settingsPrefs != null,
                                onClick = {
                                    if (settingsPrefs != null) {
                                        scope.launch {
                                            settingsPrefs.updateVcimkSettings { it.copy(androidArchitecture = value) }
                                            profileStatus = "Architecture set to $label"
                                            profileVerified = true
                                        }
                                    }
                                },
                                label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier.testTag("vcimk_arch_${value.lowercase()}")
                            )
                        }
                        listOf("ROOM" to "Room", "DATASTORE" to "DataStore").forEach { (value, label) ->
                            FilterChip(
                                selected = vcimk.androidDatabase == value,
                                enabled = settingsPrefs != null,
                                onClick = {
                                    if (settingsPrefs != null) {
                                        scope.launch {
                                            settingsPrefs.updateVcimkSettings { it.copy(androidDatabase = value) }
                                            profileStatus = "Database set to $label"
                                            profileVerified = true
                                        }
                                    }
                                },
                                label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier.testTag("vcimk_db_${value.lowercase()}")
                            )
                        }
                        listOf("HILT" to "Hilt", "MANUAL_CONTAINER" to "Manual DI").forEach { (value, label) ->
                            FilterChip(
                                selected = vcimk.androidDi == value,
                                enabled = settingsPrefs != null,
                                onClick = {
                                    if (settingsPrefs != null) {
                                        scope.launch {
                                            settingsPrefs.updateVcimkSettings { it.copy(androidDi = value) }
                                            profileStatus = "DI strategy set to $label"
                                            profileVerified = true
                                        }
                                    }
                                },
                                label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier.testTag("vcimk_di_${value.lowercase()}")
                            )
                        }
                        listOf("RETROFIT_OKHTTP" to "Retrofit", "KTOR" to "Ktor").forEach { (value, label) ->
                            FilterChip(
                                selected = vcimk.androidNetworking == value,
                                enabled = settingsPrefs != null,
                                onClick = {
                                    if (settingsPrefs != null) {
                                        scope.launch {
                                            settingsPrefs.updateVcimkSettings { it.copy(androidNetworking = value) }
                                            profileStatus = "Networking set to $label"
                                            profileVerified = true
                                        }
                                    }
                                },
                                label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier.testTag("vcimk_net_${value.lowercase()}")
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text("Planning & architecture step", style = MaterialTheme.typography.bodySmall)
                            Text(
                                "Instructs AI to plan screens, state & files before coding",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = vcimk.planningEnabled,
                            enabled = settingsPrefs != null,
                            onCheckedChange = { enabled ->
                                if (settingsPrefs != null) {
                                    scope.launch {
                                        settingsPrefs.updateVcimkSettings { it.copy(planningEnabled = enabled) }
                                        profileStatus = if (enabled) "Planning step enabled" else "Planning step skipped"
                                        profileVerified = true
                                    }
                                }
                            },
                            modifier = Modifier.testTag("vcimk_planning_switch")
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text("Automatic error repair", style = MaterialTheme.typography.bodySmall)
                            Text(
                                "Enforced in AutonomousBuilderEngine repair passes",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = vcimk.autoRepairEnabled,
                            enabled = settingsPrefs != null,
                            onCheckedChange = { enabled ->
                                if (settingsPrefs != null) {
                                    scope.launch {
                                        settingsPrefs.updateVcimkSettings { it.copy(autoRepairEnabled = enabled) }
                                        profileStatus = if (enabled) "Auto-repair enabled" else "Auto-repair paused (manual review)"
                                        profileVerified = true
                                    }
                                }
                            },
                            modifier = Modifier.testTag("vcimk_auto_repair_switch")
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text("AI self-review audit", style = MaterialTheme.typography.bodySmall)
                            Text(
                                "Runs completeness & QA audit in Pro verification loop",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = vcimk.selfReviewEnabled,
                            enabled = settingsPrefs != null,
                            onCheckedChange = { enabled ->
                                if (settingsPrefs != null) {
                                    scope.launch {
                                        settingsPrefs.updateVcimkSettings { it.copy(selfReviewEnabled = enabled) }
                                        profileStatus = if (enabled) "AI self-review enabled" else "AI self-review skipped"
                                        profileVerified = true
                                    }
                                }
                            },
                            modifier = Modifier.testTag("vcimk_self_review_switch")
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text("Wi-Fi-only model downloads", style = MaterialTheme.typography.bodySmall)
                            Text(
                                "Enforced in LiteRT-LM download manager",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = vcimk.offlineDownloadWifiOnly,
                            enabled = settingsPrefs != null,
                            onCheckedChange = { enabled ->
                                if (settingsPrefs != null) {
                                    scope.launch {
                                        settingsPrefs.updateVcimkSettings { it.copy(offlineDownloadWifiOnly = enabled) }
                                        profileStatus = if (enabled) "Wi-Fi-only enforced" else "Metered downloads allowed"
                                        profileVerified = true
                                    }
                                }
                            },
                            modifier = Modifier.testTag("vcimk_wifi_only_switch")
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text("Kotlin/Android knowledge injection", style = MaterialTheme.typography.bodySmall)
                            Text(
                                "Loads only relevant specialist reference rules per prompt",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = vcimk.knowledgeInjectionEnabled,
                            enabled = settingsPrefs != null,
                            onCheckedChange = { enabled ->
                                if (settingsPrefs != null) {
                                    scope.launch {
                                        settingsPrefs.updateVcimkSettings { it.copy(knowledgeInjectionEnabled = enabled) }
                                        profileStatus = if (enabled) "Knowledge routing enabled" else "Knowledge routing disabled"
                                        profileVerified = true
                                    }
                                }
                            },
                            modifier = Modifier.testTag("vcimk_knowledge_switch")
                        )
                    }
                    if (profileStatus != null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.testTag("vcimk_profile_status")
                        ) {
                            Icon(
                                Icons.Rounded.Verified,
                                contentDescription = null,
                                tint = if (profileVerified == true) EmeraldSuccess else AmberWarning,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                profileStatus.orEmpty(),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (profileVerified == true) EmeraldSuccess else AmberWarning
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                if (settingsPrefs != null) {
                                    scope.launch {
                                        val (_, verified) = settingsPrefs.applyVcimkDefaultProfile()
                                        profileVerified = verified
                                        profileStatus = if (verified) {
                                            "VCIM-K default profile applied & verified via DataStore read-back"
                                        } else {
                                            "Applied profile, but read-back verification reported a mismatch"
                                        }
                                    }
                                }
                            },
                            enabled = settingsPrefs != null,
                            modifier = Modifier.weight(1f).testTag("vcimk_apply_profile_button")
                        ) {
                            Text("Apply & Verify")
                        }
                        OutlinedButton(
                            onClick = {
                                val md = buildString {
                                    appendLine("# Valdevra VCIM-K Configuration Schema (${ValdevraSettingsRegistry.schemas.size} settings)")
                                    appendLine()
                                    appendLine("Priority: `Session Override > Project Configuration > Global Configuration > System Default`")
                                    appendLine()
                                    appendLine("## Live Persisted Settings")
                                    appendLine("- Reasoning: `${vcimk.reasoningLevel.name}` · Planning: `${vcimk.planningEnabled}`")
                                    appendLine("- Auto-repair: `${vcimk.autoRepairEnabled}` (max `${vcimk.maxAutoRepairs}`) · Self-review: `${vcimk.selfReviewEnabled}`")
                                    appendLine("- Provider timeout: `${vcimk.providerTimeoutSeconds}s` · Wi-Fi-only: `${vcimk.offlineDownloadWifiOnly}` · HTTPS-only: `${vcimk.httpsOnlyPolicy}`")
                                    appendLine("- Android stack: `minSdk=${vcimk.androidMinSdk}` · `${vcimk.androidArchitecture}` · `${vcimk.androidDatabase}` · `${vcimk.androidDi}` · `${vcimk.androidNetworking}`")
                                    appendLine("- Knowledge routing: `${vcimk.knowledgeInjectionEnabled}` (curated retrieval references, NOT trained weights)")
                                    appendLine()
                                    appendLine("| ID | Default | Status | Handler |")
                                    appendLine("|---|---|---|---|")
                                    ValdevraSettingsRegistry.schemas.forEach { s ->
                                        appendLine("| `${s.id}` | `${s.defaultValue}` | ${s.supportStatus.label} | ${s.runtimeHandler} |")
                                    }
                                }.trim()
                                clipboard.setText(AnnotatedString(md))
                                onCopied("VCIM-K config schema")
                            },
                            modifier = Modifier.testTag("vcimk_copy_config_report_button")
                        ) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Schema MD")
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                if (settingsPrefs != null) {
                                    scope.launch {
                                        val jsonBackup = settingsPrefs.exportVcimkConfigJson()
                                        clipboard.setText(AnnotatedString(jsonBackup))
                                        profileStatus = "Exported VCIM-K JSON backup (secrets excluded)"
                                        profileVerified = true
                                        onCopied("VCIM-K JSON backup")
                                    }
                                }
                            },
                            enabled = settingsPrefs != null,
                            modifier = Modifier.weight(1f).testTag("vcimk_export_json_button")
                        ) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Export JSON")
                        }
                        OutlinedButton(
                            onClick = {
                                importError = null
                                importJsonInput = ""
                                showImportDialog = true
                            },
                            enabled = settingsPrefs != null,
                            modifier = Modifier.weight(1f).testTag("vcimk_import_json_button")
                        ) {
                            Text("Import JSON")
                        }
                    }
                }
            }
        }

        // 2. SDK Studios & Console Launchers (moved out of the left tools panel)
        item {
            Text("SDK Studios & Modules", style = MaterialTheme.typography.titleSmall)
        }
        item {
            SdkLauncherCard(
                title = "Agent Builder & Lab",
                subtitle = "Create agents, configure permissions, versions & run evaluations",
                icon = Icons.Rounded.SmartToy,
                accent = IndigoSpark,
                testTag = "sdk_open_agents_button",
                onClick = onOpenAgentBuilder
            )
        }
        item {
            SdkLauncherCard(
                title = "Workflow Builder",
                subtitle = "24-node DAG designer, validation, approval gates & JSON import/export",
                icon = Icons.Rounded.AutoAwesomeMotion,
                accent = ElectricCyan,
                testTag = "sdk_open_workflows_button",
                onClick = onOpenWorkflowBuilder
            )
        }
        item {
            SdkLauncherCard(
                title = "Ecosystem Console",
                subtitle = "Plugins, scoped memory, metrics, templates, quality gate & security audit",
                icon = Icons.Rounded.Extension,
                accent = EmeraldSuccess,
                testTag = "sdk_open_ecosystem_button",
                onClick = onOpenValdevraEcosystem
            )
        }

        // 3. Gradle & Kotlin Integration Snippets
        item {
            Text("Integration Snippets", style = MaterialTheme.typography.titleSmall)
        }
        item {
            SdkSnippetCard(
                title = "Gradle BOM",
                code = ValdevraSdkDocs.gradleBomSnippet,
                onCopy = {
                    clipboard.setText(AnnotatedString(ValdevraSdkDocs.gradleBomSnippet))
                    onCopied("Gradle BOM snippet")
                }
            )
        }
        item {
            SdkSnippetCard(
                title = "Kotlin Quickstart",
                code = ValdevraSdkDocs.kotlinInitSnippet,
                onCopy = {
                    clipboard.setText(AnnotatedString(ValdevraSdkDocs.kotlinInitSnippet))
                    onCopied("Kotlin quickstart snippet")
                }
            )
        }

        // 4. Model Discovery Catalog (10 real providers)
        item {
            Text("Supported Provider Catalog (${providers.size})", style = MaterialTheme.typography.titleSmall)
        }
        items(providers, key = { it.providerId }) { p ->
            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(p.displayName, style = MaterialTheme.typography.labelLarge)
                        Text(
                            if (p.isLocal) "Local" else if (p.requiresApiKey) "BYO Key" else "Built-in",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (p.isLocal) AmberWarning else if (p.requiresApiKey) ElectricCyan else EmeraldSuccess
                        )
                    }
                    Text(
                        "Default: ${p.defaultModelId} · Streaming: ${p.supportsStreaming}",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        p.availabilityNote,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }

    if (showImportDialog && settingsPrefs != null) {
        AlertDialog(
            onDismissRequest = { showImportDialog = false },
            title = { Text("Import VCIM-K Config JSON") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Paste a non-secret VCIM-K JSON backup. Invalid values are rejected without changing settings; HTTPS-only and signing approval remain enforced.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = importJsonInput,
                        onValueChange = {
                            importJsonInput = it
                            importError = null
                        },
                        placeholder = { Text("{\"androidMinSdk\": 28, \"reasoningLevel\": \"HIGH\"}") },
                        minLines = 4,
                        maxLines = 8,
                        isError = importError != null,
                        modifier = Modifier.fillMaxWidth().testTag("vcimk_import_json_input")
                    )
                    if (importError != null) {
                        Text(
                            text = importError.orEmpty(),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.testTag("vcimk_import_json_error")
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        scope.launch {
                            val (ok, msg) = settingsPrefs.importVcimkConfigJson(importJsonInput)
                            if (ok) {
                                profileStatus = msg
                                profileVerified = true
                                showImportDialog = false
                            } else {
                                importError = msg
                            }
                        }
                    },
                    modifier = Modifier.testTag("vcimk_import_json_confirm")
                ) {
                    Text("Validate & Apply")
                }
            },
            dismissButton = {
                TextButton(onClick = { showImportDialog = false }) {
                    Text("Cancel")
                }
            },
            modifier = Modifier.testTag("vcimk_import_json_dialog")
        )
    }
}

@Composable
private fun SdkLauncherCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    accent: Color,
    testTag: String,
    onClick: () -> Unit
) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag(testTag)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(26.dp))
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun SdkSnippetCard(
    title: String,
    code: String,
    onCopy: () -> Unit
) {
    Surface(
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Code, contentDescription = null, tint = ElectricCyan, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(title, style = MaterialTheme.typography.labelLarge)
                }
                IconButton(onClick = onCopy) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy $title", modifier = Modifier.size(18.dp))
                }
            }
            Text(
                code,
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
