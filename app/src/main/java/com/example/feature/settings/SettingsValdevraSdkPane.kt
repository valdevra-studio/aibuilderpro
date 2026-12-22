package com.example.feature.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.IndigoSpark
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.valdevra.sdk.Valdevra
import com.valdevra.sdk.ValdevraSdkDocs
import com.valdevra.sdk.core.ValdevraSdkInfo
import com.valdevra.sdk.workflow.WorkflowNodeType
import kotlinx.coroutines.launch

/**
 * Dedicated Settings page for managing the embedded Valdevra Android Studio SDK,
 * launching the Agent Builder / Workflow Builder / SDK Ecosystem console, viewing live stats,
 * inspecting supported providers, and copying Gradle/Kotlin integration snippets.
 */
@Composable
internal fun SettingsValdevraSdkPane(
    valdevra: Valdevra?,
    remoteBuildUrl: String,
    activeProjectId: String? = null,
    onOpenAgentBuilder: () -> Unit,
    onOpenWorkflowBuilder: () -> Unit,
    onOpenValdevraEcosystem: () -> Unit,
    onCopied: (String) -> Unit
) {
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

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
