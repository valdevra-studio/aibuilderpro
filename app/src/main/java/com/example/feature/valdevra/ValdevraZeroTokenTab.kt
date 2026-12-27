package com.example.feature.valdevra

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.RocketLaunch
import androidx.compose.material.icons.rounded.Upgrade
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.IndigoSpark
import com.example.ui.theme.ObsidianCanvas
import com.example.ui.theme.RoseError
import com.valdevra.sdk.Valdevra
import com.valdevra.sdk.codegen.ZeroTokenAction
import com.valdevra.sdk.codegen.ZeroTokenRunReport
import com.valdevra.sdk.core.ValdevraResult
import com.valdevra.sdk.planner.ValdevraRequirementAnalyzer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ValdevraZeroTokenTab(
    valdevra: Valdevra,
    activeProjectId: String?,
    onOpenProject: (String) -> Unit,
    onMessage: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current

    var enabled by remember { mutableStateOf(true) }
    var appName by remember { mutableStateOf("") }
    var appPrompt by remember { mutableStateOf("") }
    var targetProjectId by remember(activeProjectId) { mutableStateOf(activeProjectId) }
    var runningAction by remember { mutableStateOf<ZeroTokenAction?>(null) }
    var lastReport by remember { mutableStateOf<ZeroTokenRunReport?>(null) }

    val previewAnalysis = remember(appPrompt) {
        if (appPrompt.isBlank()) null else ValdevraRequirementAnalyzer.analyze(appPrompt)
    }

    val presets = remember {
        listOf(
            Triple(
                "zero_token_preset_tasks",
                "Task Tracker",
                "Offline task tracker app with Room database, reminders, and notification alerts"
            ),
            Triple(
                "zero_token_preset_expenses",
                "Expense Ledger",
                "Personal expense budget app with Room persistence and analytics dashboard chart"
            ),
            Triple(
                "zero_token_preset_sync",
                "Field Sync",
                "Offline notes app with REST API sync and periodic WorkManager background worker"
            )
        )
    }

    val listState = rememberLazyListState()
    LaunchedEffect(lastReport) {
        if (lastReport != null) {
            val targetIdx = (listState.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)
            listState.scrollToItem(targetIdx)
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().testTag("eco_zero_tokens_list"),
        contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Hero activation banner
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                border = BorderStroke(
                    1.dp,
                    if (enabled) EmeraldSuccess.copy(alpha = 0.55f) else MaterialTheme.colorScheme.outlineVariant
                )
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.horizontalGradient(
                                colors = if (enabled) {
                                    listOf(
                                        EmeraldSuccess.copy(alpha = 0.14f),
                                        ElectricCyan.copy(alpha = 0.10f)
                                    )
                                } else {
                                    listOf(
                                        MaterialTheme.colorScheme.surfaceContainer,
                                        MaterialTheme.colorScheme.surfaceContainerLow
                                    )
                                }
                            )
                        )
                        .padding(16.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Surface(
                                    shape = MaterialTheme.shapes.small,
                                    color = if (enabled) EmeraldSuccess.copy(alpha = 0.18f) else MaterialTheme.colorScheme.surfaceVariant
                                ) {
                                    Box(modifier = Modifier.padding(8.dp)) {
                                        Icon(
                                            Icons.Rounded.Bolt,
                                            contentDescription = "Zero-Tokens engine",
                                            tint = if (enabled) EmeraldSuccess else MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                                Spacer(Modifier.width(10.dp))
                                Column {
                                    Text(
                                        "Zero-Tokens Studio",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        if (enabled) "Active · 0 LLM Tokens · On-Device Engine"
                                        else "Paused · Toggle on to run local actions",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (enabled) EmeraldSuccess else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Switch(
                                checked = enabled,
                                onCheckedChange = { enabled = it },
                                modifier = Modifier.testTag("zero_token_mode_switch")
                            )
                        }
                        Text(
                            "Generate complete native Android Studio apps, repair source & manifest defects, improve UX/accessibility, and harden projects for production — deterministically with zero API tokens.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (!enabled) {
                            Button(
                                onClick = { enabled = true },
                                modifier = Modifier.fillMaxWidth().testTag("zero_token_activate_button")
                            ) {
                                Icon(Icons.Rounded.Bolt, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Activate Zero-Tokens")
                            }
                        }
                    }
                }
            }
        }

        // 1. Generate Full App Complete (shown while Zero-Tokens is active)
        if (enabled) {
            item(key = "zero_token_generate_card") {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.45f))
                ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.RocketLaunch, contentDescription = null, tint = ElectricCyan, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    "Generate Full App Complete",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            Text(
                                "Creates a full Kotlin + Jetpack Compose Material 3 project with MVVM state, navigation, Gradle, Manifest, R8 rules, unit tests, and 7/7 Quality Gate checks.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            OutlinedTextField(
                                value = appName,
                                onValueChange = { appName = it },
                                label = { Text("App name (optional)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth().testTag("zero_token_app_name_input")
                            )
                            OutlinedTextField(
                                value = appPrompt,
                                onValueChange = { appPrompt = it },
                                label = { Text("Describe features (Room, API, Charts, Sync...)") },
                                minLines = 2,
                                maxLines = 4,
                                modifier = Modifier.fillMaxWidth().testTag("zero_token_app_prompt_input")
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                presets.forEach { (tag, label, presetPrompt) ->
                                    FilterChip(
                                        selected = appPrompt == presetPrompt,
                                        onClick = {
                                            if (appName.isBlank()) appName = label
                                            appPrompt = presetPrompt
                                        },
                                        label = { Text(label) },
                                        modifier = Modifier.testTag(tag)
                                    )
                                }
                            }
                            previewAnalysis?.let { plan ->
                                Surface(
                                    shape = MaterialTheme.shapes.small,
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                ) {
                                    Column(
                                        modifier = Modifier.fillMaxWidth().padding(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Text(
                                            "Planned Tier: ${plan.architectureTier.label}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = ElectricCyan
                                        )
                                        Text(
                                            "Integrations: ${plan.integrations.joinToString(", ")}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                            Button(
                                onClick = {
                                    runningAction = ZeroTokenAction.GENERATE_FULL_APP
                                    val nameArg = appName
                                    val promptArg = appPrompt.ifBlank { "Offline task manager with Room database and analytics chart" }
                                    scope.launch {
                                        val res = withContext(Dispatchers.IO) {
                                            valdevra.zeroTokenGenerateFullApp(
                                                appName = nameArg,
                                                prompt = promptArg
                                            )
                                        }
                                        runningAction = null
                                        when (res) {
                                            is ValdevraResult.Success -> {
                                                val (project, report) = res.value
                                                targetProjectId = project.id
                                                lastReport = report
                                                onMessage(
                                                    "Generated '${project.name}' (${report.addedPaths.size} files, 0 tokens, Gate ${report.qualityGateAfter.passedCount}/${report.qualityGateAfter.totalCount})"
                                                )
                                            }
                                            is ValdevraResult.Failure -> onMessage(res.message)
                                        }
                                    }
                                },
                                enabled = runningAction == null,
                                modifier = Modifier.fillMaxWidth().testTag("zero_token_generate_button")
                            ) {
                                if (runningAction == ZeroTokenAction.GENERATE_FULL_APP) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                    Spacer(Modifier.width(8.dp))
                                    Text("Generating...")
                                } else {
                                    Icon(Icons.Rounded.Bolt, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Generate Full App · 0 Tokens")
                                }
                            }
                        }
                    }
            }

            // 2. Improve, Repair & Production Ready actions for workspace
            item(key = "zero_token_actions_card") {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.Build, contentDescription = null, tint = IndigoSpark, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    "Workspace Actions (0 Tokens)",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            Text(
                                if (targetProjectId != null) {
                                    "Target workspace ready. Run Improve, Repair, or the full Production-Ready pipeline locally."
                                } else {
                                    "Open an existing project or generate one above to unlock Improve, Repair, and Production Hardening."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        val pid = targetProjectId ?: return@OutlinedButton
                                        runningAction = ZeroTokenAction.IMPROVE_APP
                                        scope.launch {
                                            val res = withContext(Dispatchers.IO) {
                                                valdevra.zeroTokenImproveApp(pid)
                                            }
                                            runningAction = null
                                            when (res) {
                                                is ValdevraResult.Success -> {
                                                    lastReport = res.value
                                                    onMessage("Improved app (${res.value.totalChanges} file(s), 0 tokens)")
                                                }
                                                is ValdevraResult.Failure -> onMessage(res.message)
                                            }
                                        }
                                    },
                                    enabled = targetProjectId != null && runningAction == null,
                                    modifier = Modifier.weight(1f).testTag("zero_token_improve_button")
                                ) {
                                    Icon(Icons.Rounded.Upgrade, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Improve")
                                }
                                OutlinedButton(
                                    onClick = {
                                        val pid = targetProjectId ?: return@OutlinedButton
                                        runningAction = ZeroTokenAction.REPAIR_APP
                                        scope.launch {
                                            val res = withContext(Dispatchers.IO) {
                                                valdevra.zeroTokenRepairApp(pid)
                                            }
                                            runningAction = null
                                            when (res) {
                                                is ValdevraResult.Success -> {
                                                    lastReport = res.value
                                                    onMessage("Repaired app (${res.value.totalChanges} file(s), 0 tokens)")
                                                }
                                                is ValdevraResult.Failure -> onMessage(res.message)
                                            }
                                        }
                                    },
                                    enabled = targetProjectId != null && runningAction == null,
                                    modifier = Modifier.weight(1f).testTag("zero_token_repair_button")
                                ) {
                                    Icon(Icons.Rounded.AutoFixHigh, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Repair")
                                }
                            }
                            Button(
                                onClick = {
                                    val pid = targetProjectId ?: return@Button
                                    runningAction = ZeroTokenAction.MAKE_PRODUCTION_READY
                                    scope.launch {
                                        val res = withContext(Dispatchers.IO) {
                                            valdevra.zeroTokenMakeProductionReady(pid)
                                        }
                                        runningAction = null
                                        when (res) {
                                            is ValdevraResult.Success -> {
                                                lastReport = res.value
                                                val qg = res.value.qualityGateAfter
                                                onMessage("Production pipeline done · Gate ${qg.passedCount}/${qg.totalCount} (0 tokens)")
                                            }
                                            is ValdevraResult.Failure -> onMessage(res.message)
                                        }
                                    }
                                },
                                enabled = targetProjectId != null && runningAction == null,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = EmeraldSuccess,
                                    contentColor = ObsidianCanvas
                                ),
                                modifier = Modifier.fillMaxWidth().testTag("zero_token_production_button")
                            ) {
                                if (runningAction == ZeroTokenAction.MAKE_PRODUCTION_READY) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                    Spacer(Modifier.width(8.dp))
                                    Text("Hardening for Production...")
                                } else {
                                    Icon(Icons.Rounded.Verified, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Make Production Ready")
                                }
                            }
                        }
                    }
            }
        }

        // Live execution report
        lastReport?.let { report ->
            item(key = "zero_token_report_item") {
                ZeroTokenReportCard(
                    report = report,
                    onCopyReport = {
                        val text = formatReportMarkdown(report)
                        clipboard.setText(AnnotatedString(text))
                        onMessage("Zero-Tokens report copied to clipboard")
                    },
                    onOpenProject = { onOpenProject(report.projectId) }
                )
            }
        }

        item(key = "zero_token_bottom_spacer") {
            Spacer(
                modifier = Modifier.height(96.dp).testTag("zero_token_bottom_spacer")
            )
        }
    }
}

@Composable
private fun ZeroTokenReportCard(
    report: ZeroTokenRunReport,
    onCopyReport: () -> Unit,
    onOpenProject: () -> Unit
) {
    val qg = report.qualityGateAfter
    val accentColor = if (qg.gatePassed && report.securityPassed) EmeraldSuccess else AmberWarning
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.6f)),
        modifier = Modifier.fillMaxWidth().testTag("zero_token_report_card")
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Icon(
                        if (qg.gatePassed) Icons.Rounded.CheckCircle else Icons.Rounded.Warning,
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text(
                            "${report.action.label}: ${report.projectName}",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            "${report.tokensUsed} tokens · ${report.durationMs}ms · +${report.addedPaths.size} added / ${report.updatedPaths.size} updated",
                            style = MaterialTheme.typography.labelSmall,
                            color = accentColor
                        )
                    }
                }
            }

            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.surfaceContainerLow
            ) {
                val gateDelta = report.qualityGateBefore?.let { before ->
                    "${before.passedCount}/${before.totalCount} → ${qg.passedCount}/${qg.totalCount}"
                } ?: "${qg.passedCount}/${qg.totalCount}"
                Text(
                    "Quality Gate: $gateDelta (${if (qg.gatePassed) "PASSED" else "NEEDS_ATTENTION"}) · Security: ${if (report.securityPassed) "PASSED" else "${report.securityFindingsCount} finding(s)"}\nRelease Gate: GENERATED (static only — run CI/Gradle build & tests for BUILD_VERIFIED / RELEASE_READY)",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = if (qg.gatePassed) EmeraldSuccess else RoseError,
                    modifier = Modifier.fillMaxWidth().padding(10.dp).testTag("zero_token_release_gate_note")
                )
            }

            report.steps.forEach { step ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        if (step.passed) Icons.Rounded.CheckCircle else Icons.Rounded.Warning,
                        contentDescription = null,
                        tint = if (step.passed) EmeraldSuccess else AmberWarning,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "${step.title}: ${step.detail}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            if (report.inferredPermissions.isNotEmpty() || report.inferredDependencies.isNotEmpty()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                if (report.inferredPermissions.isNotEmpty()) {
                    Text(
                        "Permissions: ${report.inferredPermissions.joinToString { it.substringAfterLast('.') }}",
                        style = MaterialTheme.typography.labelSmall,
                        color = ElectricCyan
                    )
                }
                if (report.inferredDependencies.isNotEmpty()) {
                    Text(
                        "Dependencies: ${report.inferredDependencies.joinToString(", ")}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (report.productionHardening.isNotEmpty()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                report.productionHardening.take(5).forEach { note ->
                    Text("• $note", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onCopyReport,
                    modifier = Modifier.weight(1f).testTag("zero_token_copy_report_button")
                ) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Copy Report")
                }
                Button(
                    onClick = onOpenProject,
                    modifier = Modifier.weight(1f).testTag("zero_token_open_project_button")
                ) {
                    Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Open Project")
                }
            }
        }
    }
}

private fun formatReportMarkdown(report: ZeroTokenRunReport): String = buildString {
    appendLine("# Valdevra Zero-Tokens Report — ${report.projectName}")
    appendLine()
    appendLine("- **Action:** ${report.action.label}")
    appendLine("- **Tokens Used:** ${report.tokensUsed}")
    appendLine("- **Duration:** ${report.durationMs}ms")
    appendLine("- **Changes:** ${report.addedPaths.size} added, ${report.updatedPaths.size} updated")
    appendLine("- **Quality Gate:** ${report.qualityGateAfter.passedCount}/${report.qualityGateAfter.totalCount} (${if (report.qualityGateAfter.gatePassed) "PASSED" else "NEEDS_ATTENTION"})")
    appendLine("- **Security:** ${if (report.securityPassed) "PASSED" else "ISSUES FOUND"} (${report.securityFindingsCount} finding(s))")
    appendLine("- **Release Gate:** GENERATED (static only — record external Gradle/CI build, test, and signing evidence for BUILD_VERIFIED / RELEASE_READY)")
    if (report.steps.isNotEmpty()) {
        appendLine()
        appendLine("## Steps")
        report.steps.forEach { appendLine("- [${if (it.passed) "x" else " "}] **${it.title}** — ${it.detail}") }
    }
    if (report.productionHardening.isNotEmpty()) {
        appendLine()
        appendLine("## Production Hardening")
        report.productionHardening.forEach { appendLine("- $it") }
    }
}.trim()
