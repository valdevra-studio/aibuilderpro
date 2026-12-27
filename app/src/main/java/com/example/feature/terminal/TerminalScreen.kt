package com.example.feature.terminal

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.agent.ProCodeQualityValidator
import com.example.core.agent.continuous.ContinuousGenerationSession
import com.example.core.ai.AiRequest
import com.example.core.ai.AiStreamEvent
import com.example.core.ai.UnifiedAiEngine
import com.example.core.common.AiProviderType
import com.example.core.common.DiagnosticSeverity
import com.example.core.common.FrameworkType
import com.example.core.common.SettingsPreferences
import com.example.core.database.StudioRepository
import com.example.core.storage.ProjectBlueprintParser
import com.example.core.storage.StaticAnalyzer
import com.example.core.storage.WorkspaceStorage
import com.example.core.tools.AgentToolExecutor
import com.example.core.tools.ToolExecutionResult
import com.example.feature.codeeditor.CodeLanguage
import com.example.feature.codeeditor.CodeSyntaxEngine
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.LocalSyntaxPalette
import com.example.ui.theme.RoseError
import com.valdevra.sdk.Valdevra
import com.valdevra.sdk.core.ValdevraSdkInfo
import com.valdevra.sdk.diagnostics.ValdevraErrorAnalyzer
import com.valdevra.sdk.planner.ValdevraRequirementAnalyzer
import com.valdevra.sdk.security.ValdevraSecurityAuditor
import com.valdevra.sdk.testing.ValdevraQualityGate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.json.JSONObject

enum class TerminalLineKind {
    COMMAND,
    OUTPUT,
    SUCCESS,
    WARNING,
    ERROR,
    INFO
}

data class TerminalOutputLine(
    val id: Long,
    val text: String,
    val kind: TerminalLineKind = TerminalLineKind.OUTPUT,
    val filePath: String? = null,
    val lineNumber: Int? = null
)

@Stable
class TerminalSession(
    val id: Int,
    val title: String
) {
    val lines: SnapshotStateList<TerminalOutputLine> = mutableStateListOf()
    val history: SnapshotStateList<String> = mutableStateListOf()
    private var nextLineId: Long = 1L

    fun append(
        text: String,
        kind: TerminalLineKind = TerminalLineKind.OUTPUT,
        filePath: String? = null,
        lineNumber: Int? = null
    ) {
        lines.add(
            TerminalOutputLine(
                id = nextLineId++,
                text = text,
                kind = kind,
                filePath = filePath,
                lineNumber = lineNumber
            )
        )
    }

    fun clear() {
        lines.clear()
    }
}

private val quickCommands = listOf(
    "help", "vcimk", "valdevra", "gate", "release", "preview", "skeleton", "repair", "security", "lint", "quality", "diagnose", "plan", "git", "blueprint", "report", "continuous", "symbols", "ls"
)

private val sessionJson = Json { ignoreUnknownKeys = true }

@Composable
fun TerminalScreen(
    projectId: String,
    repository: StudioRepository,
    storage: WorkspaceStorage,
    analyzer: StaticAnalyzer,
    toolExecutor: AgentToolExecutor,
    aiEngine: UnifiedAiEngine,
    settingsPrefs: SettingsPreferences,
    valdevra: Valdevra? = null,
    embeddedInWorkspace: Boolean = false,
    sharedSessions: SnapshotStateList<TerminalSession>? = null,
    sharedActiveSessionIdx: Int = 0,
    onActiveSessionIdxChange: ((Int) -> Unit)? = null,
    onOpenFileInEditor: ((String, Int?) -> Unit)? = null,
    onFileMutated: ((String) -> Unit)? = null,
    onBack: () -> Unit = {}
) {
    val localSessions = remember(projectId) { mutableStateListOf(TerminalSession(1, "Session 1")) }
    val sessions = sharedSessions ?: localSessions
    var localActiveIdx by remember(projectId) { mutableIntStateOf(0) }
    val activeIdx = (if (sharedSessions != null) sharedActiveSessionIdx else localActiveIdx)
        .coerceIn(0, (sessions.size - 1).coerceAtLeast(0))

    val activeSession = sessions.getOrNull(activeIdx) ?: remember(projectId) {
        TerminalSession(1, "Session 1").also { sessions.add(it) }
    }

    var commandInput by remember { mutableStateOf("") }
    var isRunning by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val syntax = LocalSyntaxPalette.current

    LaunchedEffect(activeSession.id) {
        if (activeSession.lines.isEmpty()) {
            activeSession.append(
                "AIBuilder Pro Sandbox Terminal ready. Type 'help' for commands.",
                TerminalLineKind.INFO
            )
        }
    }

    LaunchedEffect(activeSession.lines.size) {
        if (activeSession.lines.isNotEmpty()) {
            listState.scrollToItem(activeSession.lines.lastIndex)
        }
    }

    fun executeCommand(raw: String) {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || isRunning) return
        activeSession.history.add(trimmed)
        activeSession.append("$ $trimmed", TerminalLineKind.COMMAND)
        commandInput = ""
        isRunning = true

        scope.launch {
            try {
                runTerminalCommand(
                    commandLine = trimmed,
                    session = activeSession,
                    projectId = projectId,
                    repository = repository,
                    storage = storage,
                    analyzer = analyzer,
                    toolExecutor = toolExecutor,
                    aiEngine = aiEngine,
                    settingsPrefs = settingsPrefs,
                    valdevra = valdevra,
                    onFileMutated = onFileMutated
                )
            } catch (e: Exception) {
                activeSession.append("Error: ${e.message ?: "Command failed"}", TerminalLineKind.ERROR)
            } finally {
                isRunning = false
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(syntax.background)
            .then(if (!embeddedInWorkspace) Modifier.statusBarsPadding().navigationBarsPadding() else Modifier)
            .imePadding()
    ) {
        // Header bar
        Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 1.dp) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (!embeddedInWorkspace) {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("terminal_back_button")) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                }
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    sessions.forEachIndexed { idx, session ->
                        FilterChip(
                            selected = idx == activeIdx,
                            onClick = {
                                if (sharedSessions != null) {
                                    onActiveSessionIdxChange?.invoke(idx)
                                } else {
                                    localActiveIdx = idx
                                }
                            },
                            label = { Text(session.title, maxLines = 1) }
                        )
                    }
                    IconButton(
                        onClick = {
                            val nextId = (sessions.maxOfOrNull { it.id } ?: 0) + 1
                            sessions.add(TerminalSession(nextId, "Session $nextId"))
                            val newIdx = sessions.lastIndex
                            if (sharedSessions != null) {
                                onActiveSessionIdxChange?.invoke(newIdx)
                            } else {
                                localActiveIdx = newIdx
                            }
                        },
                        modifier = Modifier.testTag("terminal_new_session_button")
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = "New terminal session")
                    }
                }
                IconButton(
                    onClick = { activeSession.clear() },
                    modifier = Modifier.testTag("terminal_clear_button")
                ) {
                    Icon(Icons.Rounded.DeleteSweep, contentDescription = "Clear terminal output")
                }
            }
        }

        // Quick command chips
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            quickCommands.forEach { cmd ->
                AssistChip(
                    onClick = { executeCommand(cmd) },
                    label = {
                        Text(
                            text = cmd,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp
                        )
                    }
                )
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        // Output list
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .testTag("terminal_output_list"),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            items(activeSession.lines, key = { it.id }) { line ->
                val color = when (line.kind) {
                    TerminalLineKind.COMMAND -> ElectricCyan
                    TerminalLineKind.SUCCESS -> EmeraldSuccess
                    TerminalLineKind.WARNING -> AmberWarning
                    TerminalLineKind.ERROR -> RoseError
                    TerminalLineKind.INFO -> MaterialTheme.colorScheme.secondary
                    TerminalLineKind.OUTPUT -> syntax.plainText
                }
                val clickModifier = if (line.filePath != null && onOpenFileInEditor != null) {
                    Modifier.clickable { onOpenFileInEditor(line.filePath, line.lineNumber) }
                } else {
                    Modifier
                }
                Text(
                    text = line.text,
                    color = color,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = if (line.kind == TerminalLineKind.COMMAND) FontWeight.SemiBold else FontWeight.Normal,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(clickModifier)
                        .padding(vertical = 1.dp)
                )
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        // Command input bar
        Surface(color = MaterialTheme.colorScheme.surface) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = commandInput,
                    onValueChange = { commandInput = it },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("terminal_command_input"),
                    placeholder = {
                        Text(
                            text = "Enter command (help, lint, quality, gate...)",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 13.sp
                        )
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { executeCommand(commandInput) })
                )
                Spacer(Modifier.width(8.dp))
                IconButton(
                    onClick = { executeCommand(commandInput) },
                    enabled = !isRunning,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("terminal_run_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Send,
                        contentDescription = "Run terminal command",
                        tint = if (isRunning) MaterialTheme.colorScheme.outline else ElectricCyan
                    )
                }
            }
        }
    }
}

private suspend fun runTerminalCommand(
    commandLine: String,
    session: TerminalSession,
    projectId: String,
    repository: StudioRepository,
    storage: WorkspaceStorage,
    analyzer: StaticAnalyzer,
    toolExecutor: AgentToolExecutor,
    aiEngine: UnifiedAiEngine,
    settingsPrefs: SettingsPreferences,
    valdevra: Valdevra?,
    onFileMutated: ((String) -> Unit)?
) {
    val parts = commandLine.split(Regex("\\s+"), limit = 2)
    val cmd = parts[0].lowercase()
    val arg = parts.getOrNull(1)?.trim().orEmpty()

    when (cmd) {
        "help" -> {
            session.append("Available sandbox commands:", TerminalLineKind.INFO)
            session.append("  ls                  List project workspace files")
            session.append("  cat <path>          Print file contents")
            session.append("  symbols [query]     Search indexed code symbols")
            session.append("  deps                Inspect project dependency declarations")
            session.append("  lint                Run static analyzer + Pro Readiness checks")
            session.append("  quality             Run Pro Quality Report")
            session.append("  format <path>       Format a workspace source file")
            session.append("  autofix             Apply deterministic quality fixes")
            session.append("  gate                Run Valdevra 7-check Quality Gate")
            session.append("  release [clear]     Evaluate 4-stage Release Gate & Play checklist (or clear saved evidence)")
            session.append("  preview             Inspect Compose preview targets & runtime modes")
            session.append("  skeleton            Synthesize missing Android Gradle/Manifest/Theme/Test files")
            session.append("  repair              Run zero-token auto-repair on workspace source files")
            session.append("  security            Run Valdevra security & Play-policy audit")
            session.append("  valdevra            Show embedded Valdevra SDK runtime status")
            session.append("  vcimk [subcmd]      Show/apply VCIM-K config (status|apply|knowledge|agents)")
            session.append("  diagnose <log>      Analyze Kotlin/Gradle/Logcat error text")
            session.append("  plan <objective>    Generate Android architecture requirement plan")
            session.append("  git                 Inspect branch, diff summary, and recent commits")
            session.append("  ai <prompt>         Query active AI provider directly")
            session.append("  blueprint           Parse screens, routes, and endpoints")
            session.append("  report              Display saved build report.md")
            session.append("  continuous          Inspect latest continuous generation checkpoint")
            session.append("  pwd                 Show workspace root label")
            session.append("  clear               Clear terminal output")
        }

        "valdevra" -> {
            if (valdevra == null) {
                session.append("${ValdevraSdkInfo.SDK_NAME} v${ValdevraSdkInfo.SDK_VERSION} (not attached in standalone view)", TerminalLineKind.INFO)
            } else {
                valdevra.ensureHydrated()
                val env = valdevra.detectBuildEnvironment()
                val usage = valdevra.usageTracker.summarize(projectId = projectId)
                session.append("${ValdevraSdkInfo.SDK_NAME} v${ValdevraSdkInfo.SDK_VERSION}", TerminalLineKind.SUCCESS)
                session.append("  BOM: ${ValdevraSdkInfo.BOM_ARTIFACT}")
                session.append("  Agents: ${valdevra.agentRegistry.agents.value.size} · Workflows: ${valdevra.workflowEngine.workflows.value.size} · Plugins: ${valdevra.pluginRegistry.plugins.value.size} · Tools: ${valdevra.toolRegistry.tools.value.size}")
                session.append("  Templates: ${valdevra.listTemplates().size} · Sessions: ${valdevra.sessionManager.sessions.value.size} · Patches: ${valdevra.safePatchEngine.snapshots.value.size}")
                session.append("  Usage: ${usage.requestCount} req (${usage.verifiedRequestCount} verified / ${usage.estimatedRequestCount} est.) · est. $${"%.4f".format(usage.estimatedTotalCostUsd)}")
                session.append("  Build Env: ${env.recommendedBuildMode} (JDK=${env.localJdkAvailable}, SDK=${env.localAndroidSdkAvailable}, Gradle=${env.localGradleAvailable})", TerminalLineKind.INFO)
            }
        }

        "vcimk" -> {
            val sub = arg.lowercase().ifBlank { "status" }
            when (sub) {
                "apply" -> {
                    val (applied, verified) = settingsPrefs.applyVcimkDefaultProfile()
                    session.append(
                        if (verified) "VCIM-K default profile applied & verified via DataStore read-back."
                        else "VCIM-K default profile applied, but read-back verification reported a mismatch.",
                        if (verified) TerminalLineKind.SUCCESS else TerminalLineKind.WARNING
                    )
                    session.append("  Reasoning=${applied.reasoningLevel.name} · Timeout=${applied.providerTimeoutSeconds}s · MinSDK=${applied.androidMinSdk} · MaxRepairs=${applied.maxAutoRepairs} · WiFiOnly=${applied.offlineDownloadWifiOnly}")
                }
                "knowledge" -> {
                    val records = com.valdevra.sdk.intelligence.ValdevraKnowledgeEngine.records
                    session.append("VCIM-K Knowledge Domains (${records.size}) — Curated retrieval references (NOT trained model weights):", TerminalLineKind.INFO)
                    records.forEach { r ->
                        session.append("  • [${r.domain.displayName}] ${r.title} (v${r.version})")
                    }
                }
                "agents" -> {
                    val agents = valdevra?.agentRegistry?.agents?.value?.takeIf { it.isNotEmpty() }
                        ?: com.valdevra.sdk.agent.ValdevraAgentRegistry.defaultBuiltInAgents()
                    session.append("VCIM-K Specialized Agents (${agents.size}):", TerminalLineKind.INFO)
                    agents.forEach { a ->
                        session.append("  • ${a.name} (${a.id}) — perms: ${a.permissions.joinToString { it.name }}")
                    }
                }
                "export" -> {
                    val exported = settingsPrefs.exportVcimkConfigJson()
                    session.append("VCIM-K JSON Backup (secrets excluded):", TerminalLineKind.SUCCESS)
                    exported.lines().forEach { line -> session.append(line) }
                }
                "validate" -> {
                    val catalogIssues = com.valdevra.sdk.intelligence.ValdevraKnowledgeEngine.validateCatalog()
                    val schemas = com.valdevra.sdk.config.ValdevraSettingsRegistry.schemas
                    val vcimk = settingsPrefs.settings.first().vcimkSettings
                    val schemaIssues = buildList {
                        if (vcimk.providerTimeoutSeconds !in 15..300) add("providerTimeoutSeconds out of range (${vcimk.providerTimeoutSeconds})")
                        if (vcimk.androidMinSdk !in 24..36) add("androidMinSdk out of range (${vcimk.androidMinSdk})")
                        if (vcimk.maxAutoRepairs !in 1..5) add("maxAutoRepairs out of range (${vcimk.maxAutoRepairs})")
                        if (!vcimk.httpsOnlyPolicy) add("httpsOnlyPolicy must remain true")
                    }
                    val allIssues = catalogIssues + schemaIssues
                    session.append(
                        if (allIssues.isEmpty()) {
                            "VCIM-K Validation: OK (${schemas.size} schemas, ${com.valdevra.sdk.intelligence.ValdevraKnowledgeEngine.records.size} knowledge domains, 0 issues)"
                        } else {
                            "VCIM-K Validation: ${allIssues.size} issue(s) found"
                        },
                        if (allIssues.isEmpty()) TerminalLineKind.SUCCESS else TerminalLineKind.ERROR
                    )
                    allIssues.forEach { issue -> session.append("  • $issue", TerminalLineKind.ERROR) }
                }
                else -> {
                    val vcimk = settingsPrefs.settings.first().vcimkSettings
                    session.append("VCIM-K Configuration Center (${com.valdevra.sdk.config.ValdevraSettingsRegistry.schemas.size} schemas)", TerminalLineKind.SUCCESS)
                    session.append("  Priority: Session > Project > Global > System Default", TerminalLineKind.INFO)
                    session.append("  Subcommands: status | apply | knowledge | agents | export | validate", TerminalLineKind.INFO)
                    session.append("  Intelligence: reasoning=${vcimk.reasoningLevel.name} · autoRepair=${vcimk.autoRepairEnabled} (max=${vcimk.maxAutoRepairs}) · selfReview=${vcimk.selfReviewEnabled} · knowledge=${vcimk.knowledgeInjectionEnabled}")
                    session.append("  Provider/Offline: timeout=${vcimk.providerTimeoutSeconds}s · wifiOnly=${vcimk.offlineDownloadWifiOnly} · httpsOnly=${vcimk.httpsOnlyPolicy}")
                    session.append("  Android Stack: minSdk=${vcimk.androidMinSdk} · arch=${vcimk.androidArchitecture} · db=${vcimk.androidDatabase} · di=${vcimk.androidDi} · net=${vcimk.androidNetworking}")
                    session.append("  Knowledge provenance: curated retrieval references (NOT trained model weights)", TerminalLineKind.INFO)
                }
            }
        }

        "diagnose" -> {
            if (arg.isBlank()) {
                session.append("Usage: diagnose <compiler error or Android Logcat text>", TerminalLineKind.WARNING)
                return
            }
            val parsed = ValdevraErrorAnalyzer.analyze(arg)
            if (parsed.isEmpty()) {
                session.append("No structured compiler, Gradle, or runtime diagnostics matched.", TerminalLineKind.INFO)
            } else {
                session.append("Diagnosed ${parsed.size} issue(s):", TerminalLineKind.INFO)
                parsed.forEach { d ->
                    val loc = d.filePath?.let { p -> if (d.line != null) "$p:${d.line}" else p } ?: "unknown"
                    session.append(
                        "  [${d.category.label}]${if (d.isFatal) " [FATAL]" else ""} $loc — ${d.summary}",
                        if (d.isFatal) TerminalLineKind.ERROR else TerminalLineKind.WARNING,
                        filePath = d.filePath,
                        lineNumber = d.line
                    )
                    session.append("    Fix: ${d.suggestedFix}", TerminalLineKind.SUCCESS)
                    if (d.relatedFiles.size > 1) {
                        session.append("    Related: ${d.relatedFiles.take(5).joinToString(", ")}")
                    }
                }
            }
        }

        "plan" -> {
            val objective = arg.ifBlank {
                val proj = withContext(Dispatchers.IO) { repository.getProject(projectId) }
                proj?.description?.takeIf { it.isNotBlank() } ?: proj?.name.orEmpty()
            }
            if (objective.isBlank()) {
                session.append("Usage: plan <app objective>", TerminalLineKind.WARNING)
                return
            }
            val analysis = ValdevraRequirementAnalyzer.analyze(objective)
            session.append("Architecture Plan: ${analysis.architectureTier.label}", TerminalLineKind.SUCCESS)
            analysis.formatMarkdown().lines().forEach { line ->
                session.append("  $line")
            }
        }

        "git" -> {
            val project = withContext(Dispatchers.IO) { repository.getProject(projectId) }
            val commits = withContext(Dispatchers.IO) { repository.getGitCommits(projectId) }
            val diffs = withContext(Dispatchers.IO) { repository.computeWorkingDiff(projectId) }
            session.append("Branch: ${project?.gitBranch ?: "main"} · Uncommitted changes: ${diffs.size}", TerminalLineKind.INFO)
            if (diffs.isNotEmpty()) {
                diffs.take(15).forEach { d ->
                    session.append("  [${d.changeType}] ${d.path}", TerminalLineKind.WARNING, filePath = d.path, lineNumber = 1)
                }
            }
            if (commits.isEmpty()) {
                session.append("No commits recorded yet.", TerminalLineKind.INFO)
            } else {
                session.append("Recent commits (${commits.size}):", TerminalLineKind.SUCCESS)
                commits.take(10).forEach { c ->
                    session.append("  • [${c.branch}] ${c.message} (${c.filesChangedCount} files)")
                }
            }
        }

        "ai" -> {
            if (arg.isBlank()) {
                session.append("Usage: ai <question or coding prompt>", TerminalLineKind.WARNING)
                return
            }
            val settings = settingsPrefs.settings.first()
            val provider = AiProviderType.fromId(settings.activeProviderId)
            val modelId = settings.activeModelId.ifBlank { provider.defaultModel }
            session.append("Querying ${provider.displayName} ($modelId)...", TerminalLineKind.INFO)
            val req = AiRequest(
                prompt = arg,
                systemInstruction = "You are a concise native Android/Kotlin assistant inside AIBuilder Pro terminal. Reply in plain text.",
                modelId = modelId
            )
            var completed: AiStreamEvent.Completed? = null
            aiEngine.stream(
                provider = provider,
                request = req,
                profile = settings.resourceProfile,
                autoFallback = settings.autoFallbackEnabled
            ).collect { evt ->
                if (evt is AiStreamEvent.Completed) completed = evt
            }
            val finalEvt = completed
            if (finalEvt != null) {
                valdevra?.usageTracker?.record(
                    providerId = finalEvt.providerUsed.id,
                    modelId = finalEvt.modelUsed,
                    promptTokens = finalEvt.promptTokens.toLong(),
                    completionTokens = finalEvt.completionTokens.toLong(),
                    projectId = projectId,
                    isVerifiedProviderUsage = false
                )
                finalEvt.fullText.lines().take(60).forEach { session.append(it) }
                session.append(
                    "Done (${finalEvt.modelUsed} · ~${finalEvt.promptTokens} in / ~${finalEvt.completionTokens} out)",
                    TerminalLineKind.SUCCESS
                )
            } else {
                session.append("No response received from provider.", TerminalLineKind.WARNING)
            }
        }

        "clear" -> session.clear()

        "pwd" -> session.append("/workspace/$projectId", TerminalLineKind.OUTPUT)

        "ls" -> {
            val files = withContext(Dispatchers.IO) { storage.listSourcePaths(projectId) }
            if (files.isEmpty()) {
                session.append("(workspace is empty)", TerminalLineKind.INFO)
            } else {
                files.forEach { path ->
                    session.append(path, TerminalLineKind.OUTPUT, filePath = path, lineNumber = 1)
                }
                session.append("${files.size} file(s)", TerminalLineKind.SUCCESS)
            }
        }

        "cat" -> {
            if (arg.isBlank()) {
                session.append("Usage: cat <relative-path>", TerminalLineKind.WARNING)
                return
            }
            val content = withContext(Dispatchers.IO) { storage.readFile(projectId, arg, maxChars = 16_000) }
            if (content.isBlank()) {
                session.append("File not found or empty: $arg", TerminalLineKind.WARNING)
            } else {
                content.lines().take(200).forEachIndexed { idx, line ->
                    session.append("${idx + 1}: $line", TerminalLineKind.OUTPUT, filePath = arg, lineNumber = idx + 1)
                }
            }
        }

        "format" -> {
            if (arg.isBlank()) {
                session.append("Usage: format <relative-path>", TerminalLineKind.WARNING)
                return
            }
            val safeRel = arg.replace('\\', '/').trimStart('/')
            if (safeRel.split('/').any { it == ".." }) {
                session.append("Invalid path: $arg", TerminalLineKind.ERROR)
                return
            }
            val existing = withContext(Dispatchers.IO) { storage.readFile(projectId, safeRel, maxChars = 120_000) }
            if (existing.isEmpty()) {
                session.append("File not found or empty: $safeRel", TerminalLineKind.WARNING)
                return
            }
            val lang = CodeLanguage.detect(safeRel)
            val formatted = CodeSyntaxEngine.formatCode(existing, lang)
            withContext(Dispatchers.IO) { storage.writeFile(projectId, safeRel, formatted) }
            onFileMutated?.invoke(safeRel)
            session.append("Formatted $safeRel (${lang.label})", TerminalLineKind.SUCCESS, filePath = safeRel, lineNumber = 1)
        }

        "symbols" -> {
            val res = toolExecutor.execute(
                projectId = projectId,
                toolName = "search_symbols",
                args = JSONObject().put("query", arg)
            )
            when (res) {
                is ToolExecutionResult.Ok -> {
                    session.append(res.summary, TerminalLineKind.SUCCESS)
                    if (res.payload.isNotBlank()) {
                        res.payload.lines().forEach { session.append("  $it") }
                    }
                }
                is ToolExecutionResult.Error -> session.append(res.summary, TerminalLineKind.ERROR)
                is ToolExecutionResult.NeedsApproval -> session.append(res.summary, TerminalLineKind.WARNING)
            }
        }

        "deps" -> {
            val res = toolExecutor.execute(projectId, "inspect_dependencies", JSONObject())
            when (res) {
                is ToolExecutionResult.Ok -> {
                    session.append(res.summary, TerminalLineKind.SUCCESS)
                    if (res.payload.isNotBlank()) {
                        res.payload.lines().forEach { session.append("  $it") }
                    }
                }
                is ToolExecutionResult.Error -> session.append(res.summary, TerminalLineKind.ERROR)
                is ToolExecutionResult.NeedsApproval -> session.append(res.summary, TerminalLineKind.WARNING)
            }
        }

        "lint" -> {
            val project = withContext(Dispatchers.IO) { repository.getProject(projectId) }
            val framework = project?.let { FrameworkType.fromId(it.frameworkId) } ?: FrameworkType.KOTLIN_COMPOSE
            val staticDiags = withContext(Dispatchers.IO) { analyzer.analyzeProject(projectId) }
            val report = ProCodeQualityValidator.auditWorkspace(projectId, framework, storage, staticDiags)
            val allDiags = (staticDiags + report.extraDiagnostics)
                .distinctBy { "${it.filePath}:${it.line}:${it.rule}:${it.message}" }

            session.append(
                "Pro Readiness Score: ${report.score}/100 (${report.label})",
                if (report.score >= 80) TerminalLineKind.SUCCESS else TerminalLineKind.WARNING
            )
            if (allDiags.isEmpty()) {
                session.append("No static diagnostics detected.", TerminalLineKind.SUCCESS)
            } else {
                allDiags.take(80).forEach { diag ->
                    val kind = when (diag.severity) {
                        DiagnosticSeverity.ERROR -> TerminalLineKind.ERROR
                        DiagnosticSeverity.WARNING -> TerminalLineKind.WARNING
                        DiagnosticSeverity.INFO -> TerminalLineKind.INFO
                    }
                    session.append(
                        "[${diag.severity}] ${diag.filePath}:${diag.line} (${diag.rule}) ${diag.message}",
                        kind,
                        filePath = diag.filePath,
                        lineNumber = diag.line
                    )
                }
            }
        }

        "quality" -> {
            val project = withContext(Dispatchers.IO) { repository.getProject(projectId) }
            val framework = project?.let { FrameworkType.fromId(it.frameworkId) } ?: FrameworkType.KOTLIN_COMPOSE
            val staticDiags = withContext(Dispatchers.IO) { analyzer.analyzeProject(projectId) }
            val report = ProCodeQualityValidator.auditWorkspace(projectId, framework, storage, staticDiags)
            session.append("Pro Quality Report — ${project?.name ?: projectId}", TerminalLineKind.INFO)
            session.append("Readiness: ${report.score}/100 (${report.label})", TerminalLineKind.SUCCESS)
            report.summaryBullets.forEach { bullet ->
                session.append("  • $bullet")
            }
            report.extraDiagnostics.take(30).forEach { diag ->
                session.append(
                    "  [${diag.severity}] ${diag.filePath}:${diag.line} ${diag.message}",
                    TerminalLineKind.WARNING,
                    filePath = diag.filePath,
                    lineNumber = diag.line
                )
            }
        }

        "autofix" -> {
            val project = withContext(Dispatchers.IO) { repository.getProject(projectId) }
            val framework = project?.let { FrameworkType.fromId(it.frameworkId) } ?: FrameworkType.KOTLIN_COMPOSE
            val staticDiags = withContext(Dispatchers.IO) { analyzer.analyzeProject(projectId) }
            val fixed = ProCodeQualityValidator.autoFixDeterministicIssues(
                projectId = projectId,
                framework = framework,
                storage = storage,
                existingDiagnostics = staticDiags
            )
            if (fixed.isEmpty()) {
                session.append("No deterministic auto-fixes needed.", TerminalLineKind.INFO)
            } else {
                fixed.forEach { path ->
                    onFileMutated?.invoke(path)
                    session.append("Fixed: $path", TerminalLineKind.SUCCESS, filePath = path, lineNumber = 1)
                }
            }
        }

        "gate" -> {
            val files = loadWorkspaceFilesMap(projectId, storage)
            val gate = ValdevraQualityGate.evaluate(projectId, files)
            session.append(
                "Quality Gate: ${if (gate.gatePassed) "PASSED" else "NEEDS ATTENTION"} (${gate.passedCount}/${gate.totalCount} checks)",
                if (gate.gatePassed) TerminalLineKind.SUCCESS else TerminalLineKind.WARNING
            )
            gate.checks.forEach { check ->
                val tag = if (check.passed) "PASS" else if (check.required) "FAIL" else "WARN"
                val kind = if (check.passed) TerminalLineKind.SUCCESS else if (check.required) TerminalLineKind.ERROR else TerminalLineKind.WARNING
                session.append("  [$tag] ${check.title} — ${check.evidence}", kind)
            }
        }

        "skeleton" -> {
            val projectName = withContext(Dispatchers.IO) { repository.getProject(projectId)?.name ?: projectId }
            val configuredMinSdk = settingsPrefs.settings.first().vcimkSettings.androidMinSdk
            if (valdevra != null) {
                val res = valdevra.completeAndroidProjectSkeleton(projectId, projectName, minSdk = configuredMinSdk)
                if (res.totalChanges == 0) {
                    session.append("Android skeleton complete (${res.detectedPackage}) — no files needed.", TerminalLineKind.SUCCESS)
                } else {
                    session.append(
                        "Skeleton completed (${res.detectedPackage}, minSdk=$configuredMinSdk): ${res.addedPaths.size} added, ${res.updatedPaths.size} updated",
                        TerminalLineKind.SUCCESS
                    )
                    res.addedPaths.forEach { path ->
                        onFileMutated?.invoke(path)
                        session.append("  + $path", TerminalLineKind.SUCCESS, filePath = path, lineNumber = 1)
                    }
                    res.updatedPaths.forEach { path ->
                        onFileMutated?.invoke(path)
                        session.append("  ~ $path", TerminalLineKind.INFO, filePath = path, lineNumber = 1)
                    }
                    if (res.inferredDependencies.isNotEmpty()) {
                        session.append("  Inferred deps: ${res.inferredDependencies.joinToString()}", TerminalLineKind.INFO)
                    }
                }
            } else {
                val files = loadWorkspaceFilesMap(projectId, storage)
                val res = com.valdevra.sdk.codegen.ValdevraAndroidProjectSynthesizer.completeProjectSkeleton(
                    projectName = projectName,
                    existingFiles = files,
                    minSdk = configuredMinSdk
                )
                res.filesToWrite.forEach { (path, content) ->
                    withContext(Dispatchers.IO) { storage.writeFile(projectId, path, content, saveHistorySnapshot = true) }
                    onFileMutated?.invoke(path)
                }
                session.append(
                    "Skeleton completed (${res.detectedPackage}, minSdk=$configuredMinSdk): ${res.addedPaths.size} added, ${res.updatedPaths.size} updated",
                    TerminalLineKind.SUCCESS
                )
            }
        }

        "repair" -> {
            if (valdevra != null) {
                val res = valdevra.autoRepairWorkspace(projectId)
                if (res.modifiedFileCount == 0) {
                    session.append("Auto-Repair: scanned ${res.scannedFiles} file(s), no deterministic fixes needed.", TerminalLineKind.SUCCESS)
                } else {
                    session.append(
                        "Auto-Repair: ${res.modifiedFileCount} file(s) repaired (${res.totalFixesApplied} fix(es))",
                        TerminalLineKind.SUCCESS
                    )
                    res.repairedFiles.forEach { (path, fixes) ->
                        onFileMutated?.invoke(path)
                        session.append("  ✓ $path — ${fixes.joinToString()}", TerminalLineKind.SUCCESS, filePath = path, lineNumber = 1)
                    }
                }
            } else {
                val files = loadWorkspaceFilesMap(projectId, storage)
                var fixedCount = 0
                files.forEach { (path, content) ->
                    val out = com.valdevra.sdk.codegen.ValdevraAutoRepair.repairGeneratedFile(path, content)
                    if (out.wasRepaired && out.content != content) {
                        withContext(Dispatchers.IO) { storage.writeFile(projectId, path, out.content, saveHistorySnapshot = true) }
                        onFileMutated?.invoke(path)
                        fixedCount++
                        session.append("  ✓ $path — ${out.appliedFixes.joinToString()}", TerminalLineKind.SUCCESS, filePath = path, lineNumber = 1)
                    }
                }
                session.append(
                    if (fixedCount == 0) "Auto-Repair: scanned ${files.size} file(s), no deterministic fixes needed."
                    else "Auto-Repair: $fixedCount file(s) repaired.",
                    TerminalLineKind.SUCCESS
                )
            }
        }

        "security" -> {
            val files = loadWorkspaceFilesMap(projectId, storage)
            val sec = ValdevraSecurityAuditor.auditFiles(files)
            session.append(
                "Security Audit: ${if (sec.passed) "PASSED" else "ISSUES FOUND"} (${sec.scannedFiles} files, ${sec.criticalCount} critical, ${sec.highCount} high)",
                if (sec.passed) TerminalLineKind.SUCCESS else TerminalLineKind.ERROR
            )
            sec.findings.take(40).forEach { f ->
                val loc = f.filePath?.let { p -> if (f.line != null) "$p:${f.line}" else p } ?: "workspace"
                session.append(
                    "  [${f.severity}] $loc — ${f.message}",
                    if (f.severity.name in setOf("CRITICAL", "HIGH")) TerminalLineKind.ERROR else TerminalLineKind.WARNING,
                    filePath = f.filePath,
                    lineNumber = f.line
                )
            }
        }

        "release" -> {
            if (arg.equals("clear", ignoreCase = true)) {
                if (valdevra != null) {
                    valdevra.clearReleaseEvidence(projectId)
                } else {
                    storage.writeInternalMeta(projectId, "release_evidence.json", "")
                }
                session.append("Cleared recorded release evidence. Gate reset to GENERATED.", TerminalLineKind.INFO)
                return
            }
            val report = if (valdevra != null) {
                valdevra.evaluateReleaseGate(projectId)
            } else {
                val projectName = withContext(Dispatchers.IO) { repository.getProject(projectId)?.name ?: projectId }
                val files = loadWorkspaceFilesMap(projectId, storage)
                val rawEv = storage.readInternalMeta(projectId, "release_evidence.json")
                val ev = if (rawEv.isNotBlank()) {
                    runCatching { sessionJson.decodeFromString<com.valdevra.sdk.testing.ReleaseBuildEvidence>(rawEv) }
                        .getOrDefault(com.valdevra.sdk.testing.ReleaseBuildEvidence())
                } else {
                    com.valdevra.sdk.testing.ReleaseBuildEvidence()
                }
                com.valdevra.sdk.testing.ValdevraReleaseGate.evaluate(projectId, projectName, files, ev)
            }
            session.append(
                "Release Gate: ${report.currentStatus.name} (${report.currentStatus.label})" +
                    if (report.currentFingerprint.isNotBlank()) " · fp=${report.currentFingerprint}" else "",
                if (report.isReleaseReady) TerminalLineKind.SUCCESS else TerminalLineKind.WARNING
            )
            if (report.evidenceStale) {
                session.append("  [STALE] Workspace files changed since the last verified build.", TerminalLineKind.WARNING)
            }
            report.gates.forEach { g ->
                session.append(
                    "  [${if (g.passed) "PASS" else "WAIT"}] ${g.status.name} — ${g.evidence}",
                    if (g.passed) TerminalLineKind.SUCCESS else TerminalLineKind.INFO
                )
                g.blockers.take(2).forEach { b ->
                    session.append("       ↳ $b", TerminalLineKind.WARNING)
                }
            }
            val failedPlay = report.playReadiness.filter { !it.passed && it.required }
            if (failedPlay.isNotEmpty()) {
                session.append("Play blockers: ${failedPlay.joinToString { it.title }}", TerminalLineKind.ERROR)
            } else {
                session.append("Play readiness static checks: OK", TerminalLineKind.SUCCESS)
            }
        }

        "preview" -> {
            val report = if (valdevra != null) {
                valdevra.inspectPreview(projectId)
            } else {
                val files = loadWorkspaceFilesMap(projectId, storage)
                val env = com.valdevra.sdk.templates.ValdevraBuildEnvDetector.detect(
                    com.example.core.common.DeviceHardwareStatus(
                        availableRamMb = 0L,
                        totalRamMb = 0L,
                        isLowMemory = false,
                        cpuCores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1),
                        thermalLevel = "Unknown",
                        isThermalThrottled = false,
                        batteryPercent = 100,
                        isCharging = false,
                        isOnline = true,
                        recommendedProfile = com.example.core.common.ResourceProfile.BALANCED
                    )
                )
                com.valdevra.sdk.preview.ValdevraPreviewEngine.inspect(projectId, files, env)
            }
            session.append("Preview SDK: ${report.activeMode.label} (${report.targets.size} target(s))", TerminalLineKind.INFO)
            report.capabilities.forEach { c ->
                session.append(
                    "  [${if (c.available) "OK" else "EXT"}] ${c.mode.label} — ${c.statusLabel}",
                    if (c.available) TerminalLineKind.SUCCESS else TerminalLineKind.INFO
                )
            }
            report.targets.take(12).forEach { t ->
                val tag = if (t.hasPreviewAnnotation) "@Preview" else "Screen"
                session.append("  • ${t.composableName} [$tag] — ${t.filePath}:${t.line}", filePath = t.filePath, lineNumber = t.line)
            }
        }

        "blueprint" -> {
            val project = withContext(Dispatchers.IO) { repository.getProject(projectId) }
            val framework = project?.let { FrameworkType.fromId(it.frameworkId) } ?: FrameworkType.KOTLIN_COMPOSE
            val staticDiags = withContext(Dispatchers.IO) { analyzer.analyzeProject(projectId) }
            val errCount = staticDiags.count { it.severity == DiagnosticSeverity.ERROR }
            val blueprint = ProjectBlueprintParser(storage).parse(projectId, framework, errCount)
            session.append(
                "Blueprint (${blueprint.framework.displayName}, ${blueprint.totalFiles} files)",
                TerminalLineKind.INFO
            )
            if (blueprint.screens.isNotEmpty()) {
                session.append("Screens (${blueprint.screens.size}):", TerminalLineKind.SUCCESS)
                blueprint.screens.forEach { s ->
                    session.append("  • ${s.name} — ${s.filePath}:${s.line}", filePath = s.filePath, lineNumber = s.line)
                }
            }
            if (blueprint.routes.isNotEmpty()) {
                session.append("Routes (${blueprint.routes.size}):", TerminalLineKind.SUCCESS)
                blueprint.routes.forEach { r ->
                    session.append("  • ${r.routeName} (${r.path}) — ${r.filePath}:${r.line}", filePath = r.filePath, lineNumber = r.line)
                }
            }
            if (blueprint.endpoints.isNotEmpty()) {
                session.append("Endpoints (${blueprint.endpoints.size}):", TerminalLineKind.SUCCESS)
                blueprint.endpoints.forEach { e ->
                    session.append("  • ${e.method} ${e.path} -> ${e.handler}", filePath = e.filePath, lineNumber = e.line)
                }
            }
            if (blueprint.models.isNotEmpty()) {
                session.append("Models: ${blueprint.models.take(20).joinToString(", ")}")
            }
        }

        "report" -> {
            val reportMd = withContext(Dispatchers.IO) { storage.readInternalMeta(projectId, "report.md") }
            if (reportMd.isBlank()) {
                session.append("No saved build report.md found. Run 'quality' or generate the project.", TerminalLineKind.INFO)
            } else {
                reportMd.lines().forEach { session.append(it) }
            }
        }

        "continuous" -> {
            val raw = withContext(Dispatchers.IO) {
                storage.readInternalMeta(projectId, "continuous_checkpoint.json")
            }
            if (raw.isBlank()) {
                session.append("No continuous generation checkpoint found for this project.", TerminalLineKind.INFO)
            } else {
                val ckpt = runCatching {
                    sessionJson.decodeFromString<ContinuousGenerationSession>(raw)
                }.getOrNull()
                if (ckpt == null) {
                    session.append("Unable to parse continuous_checkpoint.json", TerminalLineKind.ERROR)
                } else {
                    session.append("Session: ${ckpt.sessionId} [${ckpt.state}]", TerminalLineKind.INFO)
                    session.append(
                        "Progress: ${ckpt.progressPercent}% | Repairs: ${ckpt.repairCount} | Tokens: ${ckpt.totalTokensUsed}"
                    )
                    if (ckpt.currentOperation.isNotBlank()) {
                        session.append("Status: ${ckpt.currentOperation}", TerminalLineKind.SUCCESS)
                    }
                    ckpt.tasks.forEach { task ->
                        session.append(
                            "  [${task.status}] ${task.title} (${task.targetPath})",
                            filePath = task.targetPath.ifBlank { null },
                            lineNumber = 1
                        )
                    }
                }
            }
        }

        else -> {
            session.append("Unknown command '$cmd'. Type 'help' for available sandbox commands.", TerminalLineKind.WARNING)
        }
    }
}

private suspend fun loadWorkspaceFilesMap(
    projectId: String,
    storage: WorkspaceStorage
): Map<String, String> = withContext(Dispatchers.IO) {
    val paths = storage.listSourcePaths(projectId)
    val map = linkedMapOf<String, String>()
    for (path in paths.take(200)) {
        val content = storage.readFile(projectId, path, maxChars = 60_000)
        map[path] = content
    }
    map
}
