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
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.unit.dp
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.RoseError
import com.valdevra.sdk.Valdevra
import com.valdevra.sdk.diagnostics.ParsedDiagnostic
import com.valdevra.sdk.diagnostics.ValdevraErrorAnalyzer
import com.valdevra.sdk.security.PromptInjectionCheckResult
import com.valdevra.sdk.security.SecurityAuditReport
import com.valdevra.sdk.security.SecuritySeverity
import com.valdevra.sdk.security.ValdevraSecurityAuditor
import com.valdevra.sdk.testing.QualityGateReport
import com.valdevra.sdk.testing.ReleaseGateReport
import com.valdevra.sdk.testing.ReleaseGateStatus
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ValdevraSecurityTab(
    valdevra: Valdevra,
    activeProjectId: String?,
    onMessage: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    var scanning by remember { mutableStateOf(false) }
    var auditReport by remember { mutableStateOf<SecurityAuditReport?>(null) }
    var qualityReport by remember { mutableStateOf<QualityGateReport?>(null) }
    var releaseGateReport by remember { mutableStateOf<ReleaseGateReport?>(null) }
    var skeletonResult by remember { mutableStateOf<com.valdevra.sdk.codegen.SkeletonCompletionResult?>(null) }
    var repairResult by remember { mutableStateOf<com.valdevra.sdk.WorkspaceAutoRepairResult?>(null) }

    var injectionInput by remember { mutableStateOf("") }
    var injectionResult by remember { mutableStateOf<PromptInjectionCheckResult?>(null) }

    var errorLogInput by remember { mutableStateOf("") }
    var parsedDiagnostics by remember { mutableStateOf<List<ParsedDiagnostic>>(emptyList()) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. Workspace Security Audit
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Security, contentDescription = null, tint = EmeraldSuccess)
                        Spacer(Modifier.width(8.dp))
                        Text("Workspace Security Audit", style = MaterialTheme.typography.titleSmall)
                    }
                    Text(
                        if (activeProjectId != null) {
                            "Scans project files for hardcoded secrets, TLS bypass, dynamic code loading, cleartext HTTP, WebView JS, world-accessible storage, backup rules, and restricted Play permissions."
                        } else {
                            "Select or scaffold a project first to run a workspace security audit."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(
                        onClick = {
                            val pid = activeProjectId ?: return@Button
                            scanning = true
                            scope.launch {
                                val rep = valdevra.auditProjectSecurity(pid)
                                auditReport = rep
                                scanning = false
                                onMessage("Scanned ${rep.scannedFiles} file(s): ${rep.findings.size} finding(s)")
                            }
                        },
                        enabled = activeProjectId != null && !scanning,
                        modifier = Modifier.fillMaxWidth().testTag("security_run_audit_button")
                    ) {
                        if (scanning) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                            Text("Scanning...")
                        } else {
                            Text("Run Security Audit")
                        }
                    }
                    auditReport?.let { rep ->
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    if (rep.passed) Icons.Rounded.CheckCircle else Icons.Rounded.Warning,
                                    contentDescription = null,
                                    tint = if (rep.passed) EmeraldSuccess else RoseError,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    "${rep.scannedFiles} files · ${rep.criticalCount} critical · ${rep.highCount} high · ${rep.findings.size} total",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (rep.passed) EmeraldSuccess else RoseError
                                )
                            }
                            OutlinedButton(
                                onClick = {
                                    clipboard.setText(AnnotatedString(valdevra.securityPolicy.redactSecrets(rep.formatMarkdown())))
                                    onMessage("Security audit report copied to clipboard")
                                },
                                modifier = Modifier.fillMaxWidth().testTag("security_copy_audit_report_button")
                            ) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Copy Security Report MD")
                            }
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            val pid = activeProjectId ?: return@OutlinedButton
                            scanning = true
                            scope.launch {
                                val rep = valdevra.runQualityGate(pid)
                                qualityReport = rep
                                scanning = false
                                onMessage("Quality gate: ${rep.passedCount}/${rep.totalCount} checks (${if (rep.gatePassed) "PASSED" else "NEEDS ATTENTION"})")
                            }
                        },
                        enabled = activeProjectId != null && !scanning,
                        modifier = Modifier.fillMaxWidth().testTag("security_run_quality_gate_button")
                    ) {
                        Text("Run Independent Quality Gate")
                    }
                    qualityReport?.let { q ->
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                "Quality Gate: ${if (q.gatePassed) "PASSED" else "NEEDS ATTENTION"} (${q.passedCount}/${q.totalCount})",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (q.gatePassed) EmeraldSuccess else AmberWarning
                            )
                            q.checks.forEach { c ->
                                Text(
                                    "${if (c.passed) "✓" else if (c.required) "✗" else "!"} ${c.title}: ${c.evidence}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            OutlinedButton(
                                onClick = {
                                    clipboard.setText(AnnotatedString(valdevra.securityPolicy.redactSecrets(q.toMarkdown())))
                                    onMessage("Quality gate report copied to clipboard")
                                },
                                modifier = Modifier.fillMaxWidth().testTag("security_copy_quality_report_button")
                            ) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Copy Quality Report MD")
                            }
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            val pid = activeProjectId ?: return@OutlinedButton
                            scanning = true
                            scope.launch {
                                val rep = valdevra.evaluateReleaseGate(pid)
                                releaseGateReport = rep
                                scanning = false
                                onMessage("Release Gate: ${rep.currentStatus.name}${if (rep.evidenceStale) " (STALE)" else ""}")
                            }
                        },
                        enabled = activeProjectId != null && !scanning,
                        modifier = Modifier.fillMaxWidth().testTag("security_run_release_gate_button")
                    ) {
                        Text("Evaluate Release Gate")
                    }
                    releaseGateReport?.let { rg ->
                        val rgColor = when (rg.currentStatus) {
                            ReleaseGateStatus.RELEASE_READY -> EmeraldSuccess
                            ReleaseGateStatus.TEST_VERIFIED -> ElectricCyan
                            ReleaseGateStatus.BUILD_VERIFIED -> ElectricCyan
                            ReleaseGateStatus.GENERATED -> AmberWarning
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                "Release Gate: ${rg.currentStatus.name} (${rg.currentStatus.label})" +
                                    if (rg.evidenceStale) " · STALE" else "",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (rg.evidenceStale) AmberWarning else rgColor
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                rg.gates.forEach { g ->
                                    val chipColor = if (g.passed) EmeraldSuccess else MaterialTheme.colorScheme.onSurfaceVariant
                                    Surface(
                                        shape = MaterialTheme.shapes.extraSmall,
                                        color = if (g.passed) EmeraldSuccess.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceContainerLow,
                                        border = BorderStroke(1.dp, chipColor.copy(alpha = 0.35f))
                                    ) {
                                        Text(
                                            text = "${if (g.passed) "✓" else "○"} ${g.status.label}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = chipColor,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                            }
                            if (rg.currentFingerprint.isNotBlank()) {
                                Text(
                                    "Source fingerprint: ${rg.currentFingerprint}" +
                                        if (rg.evidenceStale) " (workspace modified since last verified build)" else "",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                    color = if (rg.evidenceStale) AmberWarning else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                rg.environmentNote,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            val failedPlay = rg.playReadiness.filter { it.required && !it.passed }
                            if (failedPlay.isNotEmpty()) {
                                Text(
                                    "Play blockers: ${failedPlay.joinToString { it.title }}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = RoseError
                                )
                            }
                            OutlinedButton(
                                onClick = {
                                    clipboard.setText(AnnotatedString(valdevra.securityPolicy.redactSecrets(rg.toMarkdown())))
                                    onMessage("Release Gate report copied to clipboard")
                                },
                                modifier = Modifier.fillMaxWidth().testTag("security_copy_release_gate_button")
                            ) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Copy Release Gate MD")
                            }
                            if (rg.hasRecordedEvidence && activeProjectId != null) {
                                OutlinedButton(
                                    onClick = {
                                        scope.launch {
                                            valdevra.clearReleaseEvidence(activeProjectId)
                                            releaseGateReport = valdevra.evaluateReleaseGate(activeProjectId)
                                            onMessage("Release evidence cleared. Gate reset to GENERATED.")
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth().testTag("security_clear_release_evidence_button")
                                ) {
                                    Text("Reset Evidence")
                                }
                            }
                        }
                    }
                }
            }
        }
        // 1b. Android Skeleton & Zero-Token Self-Repair
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.AutoFixHigh, contentDescription = null, tint = ElectricCyan)
                        Spacer(Modifier.width(8.dp))
                        Text("Android Skeleton & Self-Repair", style = MaterialTheme.typography.titleSmall)
                    }
                    Text(
                        "Deterministic zero-token tools: synthesize missing Gradle/Manifest/Theme/test files and auto-repair package headers, imports, fences, or minor brace deficits.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedButton(
                        onClick = {
                            val pid = activeProjectId ?: return@OutlinedButton
                            scanning = true
                            scope.launch {
                                val res = valdevra.completeAndroidProjectSkeleton(pid)
                                skeletonResult = res
                                if (res.totalChanges > 0 && releaseGateReport != null) {
                                    releaseGateReport = valdevra.evaluateReleaseGate(pid)
                                }
                                scanning = false
                                onMessage(
                                    if (res.totalChanges == 0) "Android project skeleton is already complete."
                                    else "Skeleton updated: ${res.addedPaths.size} added, ${res.updatedPaths.size} updated"
                                )
                            }
                        },
                        enabled = activeProjectId != null && !scanning,
                        modifier = Modifier.fillMaxWidth().testTag("security_complete_skeleton_button")
                    ) {
                        Icon(Icons.Rounded.Build, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Complete Android Skeleton")
                    }
                    OutlinedButton(
                        onClick = {
                            val pid = activeProjectId ?: return@OutlinedButton
                            scanning = true
                            scope.launch {
                                val res = valdevra.autoRepairWorkspace(pid)
                                repairResult = res
                                if (res.modifiedFileCount > 0 && releaseGateReport != null) {
                                    releaseGateReport = valdevra.evaluateReleaseGate(pid)
                                }
                                scanning = false
                                onMessage(
                                    if (res.modifiedFileCount == 0) "Scanned ${res.scannedFiles} file(s): no deterministic fixes needed."
                                    else "Auto-repaired ${res.modifiedFileCount} file(s) (${res.totalFixesApplied} fix(es))"
                                )
                            }
                        },
                        enabled = activeProjectId != null && !scanning,
                        modifier = Modifier.fillMaxWidth().testTag("security_auto_repair_button")
                    ) {
                        Icon(Icons.Rounded.AutoFixHigh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Auto-Repair Source Files")
                    }
                    skeletonResult?.let { sk ->
                        Text(
                            buildString {
                                append("Skeleton (${sk.detectedPackage}): ${sk.addedPaths.size} added · ${sk.updatedPaths.size} updated")
                                if (sk.inferredDependencies.isNotEmpty()) append(" · deps: ${sk.inferredDependencies.joinToString()}")
                                if (sk.inferredPermissions.isNotEmpty()) {
                                    append(" · perms: ${sk.inferredPermissions.joinToString { it.substringAfterLast('.') }}")
                                }
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = EmeraldSuccess
                        )
                    }
                    repairResult?.let { rp ->
                        Text(
                            if (rp.modifiedFileCount == 0) "Self-repair: ${rp.scannedFiles} file(s) already clean."
                            else "Self-repair: ${rp.modifiedFileCount} file(s) updated (${rp.totalFixesApplied} fix(es)).",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (rp.modifiedFileCount == 0) EmeraldSuccess else ElectricCyan
                        )
                        rp.repairedFiles.entries.take(6).forEach { (path, fixes) ->
                            Text(
                                "  • $path — ${fixes.joinToString()}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
        auditReport?.findings?.take(12)?.let { findings ->
            items(findings, key = { it.id }) { finding ->
                val accent = when (finding.severity) {
                    SecuritySeverity.CRITICAL, SecuritySeverity.HIGH -> RoseError
                    SecuritySeverity.MEDIUM -> AmberWarning
                    else -> ElectricCyan
                }
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = MaterialTheme.shapes.small,
                    border = BorderStroke(1.dp, accent.copy(alpha = 0.6f))
                ) {
                    Column(modifier = Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            "[${finding.severity.name}] ${finding.category}" + (finding.filePath?.let { " · $it:${finding.line ?: 0}" } ?: ""),
                            style = MaterialTheme.typography.labelSmall,
                            color = accent
                        )
                        Text(finding.message, style = MaterialTheme.typography.bodySmall)
                        Text("Fix: ${finding.remediation}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }

        // 2. Prompt-Injection Guard
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Shield, contentDescription = null, tint = ElectricCyan)
                        Spacer(Modifier.width(8.dp))
                        Text("Prompt-Injection Defense Tester", style = MaterialTheme.typography.titleSmall)
                    }
                    OutlinedTextField(
                        value = injectionInput,
                        onValueChange = { injectionInput = it },
                        label = { Text("Paste untrusted prompt or API text") },
                        modifier = Modifier.fillMaxWidth().testTag("security_injection_input")
                    )
                    OutlinedButton(
                        onClick = { injectionResult = ValdevraSecurityAuditor.checkPromptInjection(injectionInput) },
                        modifier = Modifier.fillMaxWidth().testTag("security_check_injection_button")
                    ) {
                        Text("Inspect for Injection")
                    }
                    injectionResult?.let { res ->
                        Text(
                            if (res.isSuspicious) "Flagged (risk ${res.riskScore}/100): ${res.matchedRules.joinToString()}"
                            else "No injection patterns detected (risk 0/100).",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (res.isSuspicious) RoseError else EmeraldSuccess
                        )
                    }
                }
            }
        }

        // 3. Kotlin Compiler & Stacktrace Analyzer
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.BugReport, contentDescription = null, tint = AmberWarning)
                        Spacer(Modifier.width(8.dp))
                        Text("Compiler & Stacktrace Analyzer", style = MaterialTheme.typography.titleSmall)
                    }
                    OutlinedTextField(
                        value = errorLogInput,
                        onValueChange = { errorLogInput = it },
                        label = { Text("Paste Kotlin compiler log or Android stack trace") },
                        minLines = 3,
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        modifier = Modifier.fillMaxWidth().testTag("security_error_log_input")
                    )
                    OutlinedButton(
                        onClick = {
                            parsedDiagnostics = ValdevraErrorAnalyzer.analyze(errorLogInput)
                            if (parsedDiagnostics.isEmpty()) onMessage("No structured errors matched.")
                        },
                        modifier = Modifier.fillMaxWidth().testTag("security_analyze_error_button")
                    ) {
                        Text("Analyze Root Cause")
                    }
                    if (parsedDiagnostics.isNotEmpty()) {
                        OutlinedButton(
                            onClick = {
                                val md = ValdevraErrorAnalyzer.formatReportMarkdown(parsedDiagnostics)
                                clipboard.setText(AnnotatedString(valdevra.securityPolicy.redactSecrets(md)))
                                onMessage("Diagnostics report copied to clipboard")
                            },
                            modifier = Modifier.fillMaxWidth().testTag("security_copy_diagnostics_button")
                        ) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Copy Diagnostics MD")
                        }
                    }
                    parsedDiagnostics.forEach { d ->
                        val accent = if (d.isFatal) RoseError else AmberWarning
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            shape = MaterialTheme.shapes.small,
                            border = BorderStroke(1.dp, accent.copy(alpha = 0.6f))
                        ) {
                            Column(modifier = Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    (if (d.isFatal) "[FATAL] " else "") + d.category.label + (d.filePath?.let { " · $it:${d.line ?: 0}" } ?: ""),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = accent
                                )
                                Text(d.summary, style = MaterialTheme.typography.bodySmall)
                                Text("Suggested fix: ${d.suggestedFix}", style = MaterialTheme.typography.labelSmall, color = ElectricCyan)
                                if (d.relatedFiles.size > 1) {
                                    Text(
                                        "Related: ${d.relatedFiles.take(5).joinToString(", ")}",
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
    }
}
