package com.example.feature.terminal

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.agent.ProCodeQualityValidator
import com.example.core.agent.ProjectScaffolder
import com.example.core.agent.continuous.ApprovalDecisionStatus
import com.example.core.agent.continuous.ContinuousGenerationSession
import com.example.core.agent.continuous.TaskStatus
import com.example.core.ai.AiRequest
import com.example.core.ai.AiStreamEvent
import com.example.core.ai.UnifiedAiEngine
import com.example.core.common.AiProviderType
import com.example.core.common.DiagnosticSeverity
import com.example.core.common.FrameworkType
import com.example.core.common.SettingsPreferences
import com.example.core.common.StudioSettings
import com.example.core.database.EnvVariableEntity
import com.example.core.database.StudioRepository
import com.example.core.storage.ProjectBlueprintParser
import com.example.core.storage.ProjectIndexer
import com.example.core.storage.StaticAnalyzer
import com.example.core.storage.WorkspaceStorage
import com.example.core.tools.AgentToolExecutor
import com.example.feature.apimanager.ApiRequestEngine
import com.example.feature.codeeditor.CodeLanguage
import com.example.feature.codeeditor.CodeSyntaxEngine
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.IndigoSpark
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.ObsidianCanvas
import com.example.ui.theme.RoseError
import com.valdevra.sdk.core.ValdevraSdkInfo
import com.valdevra.sdk.diagnostics.ValdevraErrorAnalyzer
import com.valdevra.sdk.planner.ValdevraRequirementAnalyzer
import com.valdevra.sdk.plugins.ValdevraPluginRegistry
import com.valdevra.sdk.plugins.ValdevraToolRegistry
import com.valdevra.sdk.security.ValdevraSecurityAuditor
import com.valdevra.sdk.templates.ValdevraTemplateCatalog
import com.valdevra.sdk.testing.ValdevraQualityGate
import com.valdevra.sdk.workflow.WorkflowNodeType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import java.util.UUID

private val terminalJson = Json { ignoreUnknownKeys = true }

data class TerminalLine(
    val text: String,
    val isError: Boolean = false,
    val isCommand: Boolean = false,
    val isAi: Boolean = false,
    val clickPath: String? = null,
    val clickLine: Int? = null
)

data class TerminalSession(
    val id: Int,
    val name: String,
    val lines: List<TerminalLine> = listOf(
        TerminalLine("AIBuilder Pro Sandboxed Terminal v2.0"),
        TerminalLine("Type 'help' for workspace commands or 'ai <prompt>' for live workspace AI.")
    ),
    val history: List<String> = emptyList()
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TerminalScreen(
    projectId: String,
    repository: StudioRepository,
    storage: WorkspaceStorage,
    analyzer: StaticAnalyzer,
    toolExecutor: AgentToolExecutor,
    aiEngine: UnifiedAiEngine,
    settingsPrefs: SettingsPreferences,
    embeddedInWorkspace: Boolean = false,
    sharedSessions: SnapshotStateList<TerminalSession>? = null,
    sharedActiveSessionIdx: Int? = null,
    onActiveSessionIdxChange: ((Int) -> Unit)? = null,
    onOpenFileInEditor: (String, Int?) -> Unit = { _, _ -> },
    onFileMutated: (String) -> Unit = {},
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val settings by settingsPrefs.settings.collectAsStateWithLifecycle(initialValue = StudioSettings())
    val localSessions = remember { mutableStateListOf(TerminalSession(1, "Session 1")) }
    val sessions = sharedSessions ?: localSessions
    var localActiveSessionIdx by remember { mutableIntStateOf(0) }
    val activeSessionIdx = sharedActiveSessionIdx ?: localActiveSessionIdx
    fun setActiveSessionIdx(value: Int) {
        if (onActiveSessionIdxChange != null) onActiveSessionIdxChange(value) else localActiveSessionIdx = value
    }
    var historyCursor by remember { mutableIntStateOf(-1) }
    var commandInput by remember { mutableStateOf("") }
    var runningJob by remember { mutableStateOf<Job?>(null) }
    val listState = rememberLazyListState()

    val currentSession = sessions.getOrNull(activeSessionIdx) ?: sessions.first()

    LaunchedEffect(currentSession.lines.size) {
        if (currentSession.lines.isNotEmpty()) {
            listState.animateScrollToItem(currentSession.lines.lastIndex)
        }
    }

    fun appendLines(vararg newLines: TerminalLine) {
        val idx = activeSessionIdx
        val s = sessions[idx]
        sessions[idx] = s.copy(lines = (s.lines + newLines).takeLast(500))
    }

    fun stepHistory(older: Boolean) {
        val hist = currentSession.history
        if (hist.isEmpty()) return
        if (older) {
            historyCursor = (historyCursor + 1).coerceAtMost(hist.lastIndex)
            commandInput = hist[historyCursor]
        } else {
            historyCursor = (historyCursor - 1).coerceAtLeast(-1)
            commandInput = if (historyCursor < 0) "" else hist[historyCursor]
        }
    }

    fun executeCommand(rawCmd: String) {
        val cmd = rawCmd.trim()
        if (cmd.isEmpty()) return
        commandInput = ""
        historyCursor = -1
        val idx = activeSessionIdx
        val s = sessions[idx]
        sessions[idx] = s.copy(
            lines = (s.lines + TerminalLine("$ $cmd", isCommand = true)).takeLast(500),
            history = (listOf(cmd) + s.history).distinct().take(30)
        )

        var launchedJob: Job? = null
        launchedJob = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val parts = cmd.split(Regex("\\s+"))
                val base = parts.firstOrNull()?.lowercase().orEmpty()
                val arg1 = parts.getOrNull(1).orEmpty()
                val arg2 = parts.getOrNull(2).orEmpty()

                when (base) {
                    "clear" -> {
                        sessions[idx] = sessions[idx].copy(lines = emptyList())
                    }
                    "help" -> {
                        appendLines(
                            TerminalLine("Supported sandboxed workspace commands:"),
                            TerminalLine("  ls | tree            - List workspace files"),
                            TerminalLine("  cat|head|tail <path> - View file (optional line count)"),
                            TerminalLine("  open <path>[:line]   - Open file in Code Editor"),
                            TerminalLine("  format <path>        - Auto-format file in place"),
                            TerminalLine("  grep <query>         - Search inside workspace files"),
                            TerminalLine("  find <name>          - Find files matching name"),
                            TerminalLine("  wc <path>            - Line, word, char count"),
                            TerminalLine("  mkdir|touch|rm <p>   - Create folder/file or remove"),
                            TerminalLine("  mv|cp <src> <dst>    - Move or copy workspace path"),
                            TerminalLine("  echo <txt> > <path>  - Write/append (>>) text to file"),
                            TerminalLine("  lint | analyze       - Run static & cross-file analyzer"),
                            TerminalLine("  quality              - Pro Readiness Score & coverage check"),
                            TerminalLine("  autofix              - Auto-fix manifest, packages & .env.example"),
                            TerminalLine("  report               - View saved final build report"),
                            TerminalLine("  continuous           - Inspect autonomous engine checkpoint & DAG tasks"),
                            TerminalLine("  security             - Run Valdevra secret & Play-policy workspace audit"),
                            TerminalLine("  gate                 - Run independent Valdevra Quality Gate (6 checks)"),
                            TerminalLine("  valdevra             - Inspect Valdevra SDK version, plugins & templates"),
                            TerminalLine("  diagnose <log>       - Analyze Kotlin compiler error or stack trace"),
                            TerminalLine("  plan <idea>          - Analyze app requirements & architecture tier"),
                            TerminalLine("  blueprint | routes   - Inspect UI screens, routes & APIs"),
                            TerminalLine("  symbols [query]      - Search indexed classes & functions"),
                            TerminalLine("  deps                 - Inspect project dependencies"),
                            TerminalLine("  env [set [Env] K=V|unset K]"),
                            TerminalLine("  api list|test <q>    - List or execute saved API endpoints"),
                            TerminalLine("  git status|diff [p]|discard <p>|log|branch|commit <msg>"),
                            TerminalLine("  ai <prompt>          - Ask or apply code changes via AI"),
                            TerminalLine("  pwd | clear          - Workspace path / clear terminal")
                        )
                    }
                    "pwd" -> {
                        appendLines(TerminalLine(storage.getProjectDir(projectId).absolutePath))
                    }
                    "ls", "tree" -> {
                        val nodes = storage.listFilesFlat(projectId)
                        if (nodes.isEmpty()) {
                            appendLines(TerminalLine("(empty workspace)"))
                        } else {
                            nodes.forEach { n ->
                                val prefix = "  ".repeat(n.depth) + if (n.isDirectory) "📁 " else "📄 "
                                appendLines(
                                    TerminalLine(
                                        text = "$prefix${n.name}",
                                        clickPath = if (n.isDirectory) null else n.relativePath
                                    )
                                )
                            }
                        }
                    }
                    "cat" -> {
                        if (arg1.isBlank()) appendLines(TerminalLine("Usage: cat <relative_path>", isError = true))
                        else if (!storage.resolveSafe(projectId, arg1).isFile) {
                            appendLines(TerminalLine("File not found: $arg1", isError = true))
                        } else {
                            val text = storage.readFile(projectId, arg1)
                            if (text.isEmpty()) appendLines(TerminalLine("(empty file)"))
                            else text.lines().take(150).forEach { appendLines(TerminalLine(it)) }
                        }
                    }
                    "head" -> {
                        val n = arg2.toIntOrNull()?.coerceIn(1, 200) ?: 20
                        if (arg1.isBlank() || !storage.resolveSafe(projectId, arg1).isFile) {
                            appendLines(TerminalLine("File not found: $arg1", isError = true))
                        } else {
                            val text = storage.readFile(projectId, arg1)
                            text.lines().take(n).forEach { appendLines(TerminalLine(it)) }
                        }
                    }
                    "tail" -> {
                        val n = arg2.toIntOrNull()?.coerceIn(1, 200) ?: 20
                        if (arg1.isBlank() || !storage.resolveSafe(projectId, arg1).isFile) {
                            appendLines(TerminalLine("File not found: $arg1", isError = true))
                        } else {
                            val text = storage.readFile(projectId, arg1)
                            text.lines().takeLast(n).forEach { appendLines(TerminalLine(it)) }
                        }
                    }
                    "format" -> {
                        if (arg1.isBlank() || !storage.resolveSafe(projectId, arg1).isFile) {
                            appendLines(TerminalLine("Usage: format <relative_path>", isError = true))
                        } else {
                            val raw = storage.readFile(projectId, arg1)
                            val lang = CodeLanguage.detect(arg1)
                            val formatted = CodeSyntaxEngine.formatCode(raw, lang)
                            storage.writeFile(projectId, arg1, formatted, saveHistorySnapshot = true)
                            onFileMutated(arg1)
                            appendLines(TerminalLine("✓ Formatted $arg1 (${lang.label})", clickPath = arg1))
                        }
                    }
                    "open" -> {
                        if (arg1.isBlank()) appendLines(TerminalLine("Usage: open <relative_path>[:line]", isError = true))
                        else {
                            val path = arg1.substringBefore(':')
                            val line = arg1.substringAfter(':', "").toIntOrNull()
                            onOpenFileInEditor(path, line)
                            appendLines(TerminalLine("✓ Opening $path in Code Editor"))
                        }
                    }
                    "grep" -> {
                        val query = cmd.removePrefix("grep").trim()
                        val hits = storage.searchInsideFiles(projectId, query)
                        if (hits.isEmpty()) appendLines(TerminalLine("No matches for '$query'"))
                        else hits.forEach {
                            appendLines(
                                TerminalLine(
                                    text = "${it.relativePath}:${it.lineNumber}: ${it.linePreview}",
                                    clickPath = it.relativePath,
                                    clickLine = it.lineNumber
                                )
                            )
                        }
                    }
                    "find" -> {
                        val matches = storage.listSourcePaths(projectId).filter { it.contains(arg1, ignoreCase = true) }
                        if (matches.isEmpty()) appendLines(TerminalLine("No files matching '$arg1'"))
                        else matches.forEach { appendLines(TerminalLine(it, clickPath = it)) }
                    }
                    "wc" -> {
                        if (arg1.isBlank() || !storage.resolveSafe(projectId, arg1).isFile) {
                            appendLines(TerminalLine("File not found: $arg1", isError = true))
                        } else {
                            val text = storage.readFile(projectId, arg1)
                            val lines = if (text.isEmpty()) 0 else text.lines().size
                            val words = text.trim().split(Regex("\\s+")).count { it.isNotEmpty() }
                            appendLines(TerminalLine("  $lines lines  $words words  ${text.length} chars  $arg1"))
                        }
                    }
                    "mkdir" -> {
                        val ok = storage.createFolder(projectId, arg1)
                        appendLines(TerminalLine(if (ok) "Created $arg1" else "Could not create $arg1", isError = !ok))
                    }
                    "touch" -> {
                        storage.writeFile(projectId, arg1, "")
                        appendLines(TerminalLine("Created $arg1"))
                    }
                    "rm" -> {
                        val ok = storage.deletePath(projectId, arg1)
                        if (ok) onFileMutated(arg1)
                        appendLines(TerminalLine(if (ok) "Removed $arg1" else "Not found: $arg1", isError = !ok))
                    }
                    "mv" -> {
                        val ok = storage.renameOrMove(projectId, arg1, arg2)
                        if (ok) {
                            onFileMutated(arg1)
                            onFileMutated(arg2)
                        }
                        appendLines(TerminalLine(if (ok) "Moved $arg1 -> $arg2" else "Move failed", isError = !ok))
                    }
                    "cp" -> {
                        val ok = storage.copyPath(projectId, arg1, arg2)
                        appendLines(TerminalLine(if (ok) "Copied $arg1 -> $arg2" else "Copy failed", isError = !ok))
                    }
                    "echo" -> {
                        val payload = cmd.substringAfter("echo", "").trim()
                        when {
                            ">>" in payload -> {
                                val text = payload.substringBefore(">>").trim().trim('"', '\'')
                                val target = payload.substringAfter(">>").trim()
                                val prev = storage.readFile(projectId, target)
                                val combined = if (prev.isEmpty()) text else "$prev\n$text"
                                storage.writeFile(projectId, target, combined)
                                onFileMutated(target)
                                appendLines(TerminalLine("✓ Appended to $target"))
                            }
                            ">" in payload -> {
                                val text = payload.substringBefore(">").trim().trim('"', '\'')
                                val target = payload.substringAfter(">").trim()
                                storage.writeFile(projectId, target, text)
                                onFileMutated(target)
                                appendLines(TerminalLine("✓ Wrote $target"))
                            }
                            else -> appendLines(TerminalLine(payload))
                        }
                    }
                    "lint", "analyze" -> {
                        val proj = repository.getProject(projectId)
                        val fw = proj?.let { FrameworkType.fromId(it.frameworkId) } ?: FrameworkType.KOTLIN_COMPOSE
                        val baseDiags = analyzer.analyzeProject(projectId)
                        val quality = ProCodeQualityValidator.auditWorkspace(projectId, fw, storage, baseDiags)
                        val diags = (baseDiags + quality.extraDiagnostics)
                            .distinctBy { "${it.filePath}:${it.line}:${it.rule}:${it.message}" }
                        appendLines(TerminalLine("Pro Readiness Score: ${quality.score}/100 (${quality.label})"))
                        if (diags.isEmpty()) {
                            appendLines(TerminalLine("✓ Static & cross-file analysis passed with 0 errors and 0 warnings."))
                        } else {
                            diags.forEach { d ->
                                appendLines(
                                    TerminalLine(
                                        text = "${d.severity.name} ${d.filePath}:${d.line} — ${d.message}",
                                        isError = d.severity == DiagnosticSeverity.ERROR,
                                        clickPath = d.filePath,
                                        clickLine = d.line
                                    )
                                )
                            }
                        }
                    }
                    "quality" -> {
                        val proj = repository.getProject(projectId)
                        val fw = proj?.let { FrameworkType.fromId(it.frameworkId) } ?: FrameworkType.KOTLIN_COMPOSE
                        val baseDiags = analyzer.analyzeProject(projectId)
                        val quality = ProCodeQualityValidator.auditWorkspace(projectId, fw, storage, baseDiags)
                        appendLines(
                            TerminalLine("✓ Pro Quality Report (${proj?.name ?: projectId} • ${fw.displayName})"),
                            TerminalLine("  Score: ${quality.score}/100 (${quality.label})"),
                            TerminalLine("  Tests: ${if (quality.hasTests) "Present" else "Missing"} | README: ${if (quality.hasReadme) "Present" else "Missing"}")
                        )
                        if (quality.missingEnvKeysInExample.isNotEmpty()) {
                            appendLines(
                                TerminalLine(
                                    "  Undocumented env vars: ${quality.missingEnvKeysInExample.joinToString(", ")}",
                                    isError = true
                                )
                            )
                        }
                        quality.extraDiagnostics.take(15).forEach { d ->
                            appendLines(
                                TerminalLine(
                                    text = "  ${d.severity.name} ${d.filePath}:${d.line} — ${d.message}",
                                    isError = d.severity == DiagnosticSeverity.ERROR,
                                    clickPath = d.filePath,
                                    clickLine = d.line
                                )
                            )
                        }
                    }
                    "autofix" -> {
                        val proj = repository.getProject(projectId)
                        val fw = proj?.let { FrameworkType.fromId(it.frameworkId) } ?: FrameworkType.KOTLIN_COMPOSE
                        val baseDiags = analyzer.analyzeProject(projectId)
                        val fixed = ProCodeQualityValidator.autoFixDeterministicIssues(projectId, fw, storage, baseDiags)
                        if (fixed.isEmpty()) {
                            appendLines(TerminalLine("✓ No deterministic structural fixes needed."))
                        } else {
                            fixed.forEach { path ->
                                onFileMutated(path)
                                appendLines(TerminalLine("✓ Auto-fixed $path", clickPath = path, clickLine = 1))
                            }
                            val refreshedBase = analyzer.analyzeProject(projectId)
                            val updatedQuality = ProCodeQualityValidator.auditWorkspace(projectId, fw, storage, refreshedBase)
                            appendLines(TerminalLine("Updated Pro Score: ${updatedQuality.score}/100 (${updatedQuality.label})"))
                        }
                    }
                    "report" -> {
                        val savedReport = storage.readInternalMeta(projectId, "report.md")
                        if (savedReport.isNotBlank()) {
                            appendLines(TerminalLine("✓ Saved Build Report:"))
                            savedReport.lines().forEach { line ->
                                if (line.isNotBlank()) appendLines(TerminalLine(line))
                            }
                        } else {
                            val proj = repository.getProject(projectId)
                            val fw = proj?.let { FrameworkType.fromId(it.frameworkId) } ?: FrameworkType.KOTLIN_COMPOSE
                            val baseDiags = analyzer.analyzeProject(projectId)
                            val quality = ProCodeQualityValidator.auditWorkspace(projectId, fw, storage, baseDiags)
                            val bp = ProjectBlueprintParser(storage).parse(projectId, fw, baseDiags.count { it.severity == DiagnosticSeverity.ERROR })
                            appendLines(
                                TerminalLine("Live Project Report: ${proj?.name ?: projectId} (${fw.displayName})"),
                                TerminalLine("  Files: ${bp.totalFiles} · Screens: ${bp.screens.size} · Routes: ${bp.routes.size} · APIs: ${bp.endpoints.size}"),
                                TerminalLine("  Pro Readiness: ${quality.score}/100 (${quality.label})"),
                                TerminalLine("  Tests: ${if (quality.hasTests) "Present" else "Missing"} · README: ${if (quality.hasReadme) "Present" else "Missing"}")
                            )
                        }
                    }
                    "continuous" -> {
                        val rawCkpt = storage.readInternalMeta(projectId, "continuous_checkpoint.json")
                        if (rawCkpt.isBlank()) {
                            appendLines(TerminalLine("No continuous autonomous engine checkpoint found for this workspace."))
                        } else {
                            val sess = runCatching {
                                terminalJson.decodeFromString<ContinuousGenerationSession>(rawCkpt)
                            }.getOrNull()
                            if (sess == null) {
                                appendLines(TerminalLine("Unable to parse continuous checkpoint metadata.", isError = true))
                            } else {
                                appendLines(
                                    TerminalLine("✓ Continuous Engine Session ${sess.sessionId} [${sess.state.name}] (ckpt v${sess.checkpointVersion})"),
                                    TerminalLine("  Progress: ${sess.progressPercent}% · Tasks: ${sess.completedTaskIds.size}/${sess.tasks.size} · Repairs: ${sess.repairCount} · Tokens: ${sess.totalTokensUsed}"),
                                    TerminalLine("  Operation: ${sess.currentOperation}")
                                )
                                sess.tasks.take(25).forEach { t ->
                                    val clickable = !t.targetPath.startsWith("__") && storage.resolveSafe(projectId, t.targetPath).isFile
                                    appendLines(
                                        TerminalLine(
                                            text = "  [${t.status.name}] ${t.title} (${t.assignedAgent.displayName}) -> ${t.targetPath}",
                                            isError = t.status == TaskStatus.FAILED || t.status == TaskStatus.BLOCKED,
                                            clickPath = if (clickable) t.targetPath else null,
                                            clickLine = if (clickable) 1 else null
                                        )
                                    )
                                }
                                sess.pendingApprovals.filter { it.status == ApprovalDecisionStatus.PENDING }.forEach { req ->
                                    appendLines(
                                        TerminalLine(
                                            text = "  ⚠ Pending approval: ${req.operationType.label} on ${req.targetPath}",
                                            isError = true
                                        )
                                    )
                                }
                                sess.completionEvaluation?.let { ev ->
                                    appendLines(
                                        TerminalLine("  Verification: ${ev.classification.label} (${ev.completionPercent}%)")
                                    )
                                }
                            }
                        }
                    }
                    "security" -> {
                        val paths = storage.listSourcePaths(projectId).take(120)
                        val files = buildMap {
                            paths.forEach { rel ->
                                runCatching { storage.readFile(projectId, rel, maxChars = 40_000) }
                                    .getOrNull()
                                    ?.let { put(rel, it) }
                            }
                        }
                        val secReport = ValdevraSecurityAuditor.auditFiles(files)
                        appendLines(
                            TerminalLine(
                                text = "Valdevra Security Audit: ${secReport.scannedFiles} file(s), " +
                                    "${secReport.criticalCount} critical, ${secReport.highCount} high, ${secReport.findings.size} total",
                                isError = !secReport.passed
                            )
                        )
                        secReport.findings.take(20).forEach { f ->
                            appendLines(
                                TerminalLine(
                                    text = "  [${f.severity.name}] ${f.filePath ?: "-"}:${f.line ?: 0} ${f.message}",
                                    isError = f.severity.name == "CRITICAL" || f.severity.name == "HIGH",
                                    clickPath = f.filePath,
                                    clickLine = f.line
                                )
                            )
                        }
                        if (secReport.findings.isEmpty()) {
                            appendLines(TerminalLine("  ✓ No hardcoded secrets or Play-policy issues detected."))
                        }
                    }
                    "valdevra" -> {
                        appendLines(
                            TerminalLine("${ValdevraSdkInfo.SDK_NAME} v${ValdevraSdkInfo.SDK_VERSION}"),
                            TerminalLine("  BOM Artifact: ${ValdevraSdkInfo.BOM_ARTIFACT}"),
                            TerminalLine("  Built-in Plugins: ${ValdevraPluginRegistry.builtInPlugins().size} · Tools: ${ValdevraToolRegistry.defaultBuiltInTools().size}"),
                            TerminalLine("  Workflow Node Types: ${WorkflowNodeType.entries.size}"),
                            TerminalLine("  Native Android Templates: ${ValdevraTemplateCatalog.templates().size}")
                        )
                    }
                    "gate" -> {
                        val files = storage.listSourcePaths(projectId).take(160).mapNotNull { rel ->
                            runCatching { storage.readFile(projectId, rel, maxChars = 40_000) }.getOrNull()?.let { rel to it }
                        }.toMap()
                        val report = ValdevraQualityGate.evaluate(projectId, files)
                        val outputLines = buildList {
                            add(
                                TerminalLine(
                                    text = "Quality Gate: ${if (report.gatePassed) "PASSED" else "NEEDS_ATTENTION"} (${report.passedCount}/${report.totalCount} checks)",
                                    isError = !report.gatePassed
                                )
                            )
                            report.checks.forEach { c ->
                                val badge = if (c.passed) "PASS" else if (c.required) "FAIL" else "WARN"
                                add(
                                    TerminalLine(
                                        text = "  [$badge] ${c.title} — ${c.evidence}",
                                        isError = !c.passed && c.required
                                    )
                                )
                            }
                        }
                        appendLines(*outputLines.toTypedArray())
                    }
                    "diagnose" -> {
                        val rawLog = cmd.removePrefix("diagnose").trim()
                        if (rawLog.isBlank()) {
                            appendLines(TerminalLine("Usage: diagnose <compiler error or stacktrace>", isError = true))
                        } else {
                            val diags = ValdevraErrorAnalyzer.analyze(rawLog)
                            if (diags.isEmpty()) {
                                appendLines(TerminalLine("No structured compiler or runtime error matched."))
                            } else {
                                appendLines(TerminalLine("Valdevra Diagnostics (${diags.size} match(es)):"))
                                diags.forEach { d ->
                                    val loc = d.filePath?.let { p -> " · $p:${d.line ?: 0}" }.orEmpty()
                                    appendLines(
                                        TerminalLine(
                                            text = "  [${d.category.label}]$loc ${d.summary}",
                                            isError = true,
                                            clickPath = d.filePath,
                                            clickLine = d.line
                                        ),
                                        TerminalLine("    Fix: ${d.suggestedFix}")
                                    )
                                }
                            }
                        }
                    }
                    "plan" -> {
                        val idea = cmd.removePrefix("plan").trim()
                        if (idea.isBlank()) {
                            appendLines(TerminalLine("Usage: plan <app idea>", isError = true))
                        } else {
                            val a = ValdevraRequirementAnalyzer.analyze(idea)
                            appendLines(
                                TerminalLine("Architecture Tier: ${a.architectureTier.name}"),
                                TerminalLine("  Screens: ${a.screens.joinToString()}"),
                                TerminalLine("  Models: ${a.dataModels.joinToString()}"),
                                TerminalLine("  Permissions: ${a.permissions.ifEmpty { listOf("None") }.joinToString()}"),
                                TerminalLine("  Integrations: ${a.integrations.ifEmpty { listOf("Standard AndroidX") }.joinToString()}")
                            )
                            a.clarifyingQuestions.take(3).forEach { q ->
                                appendLines(TerminalLine("  ? $q"))
                            }
                        }
                    }
                    "blueprint", "routes" -> {
                        val proj = repository.getProject(projectId)
                        val fw = proj?.let { FrameworkType.fromId(it.frameworkId) } ?: FrameworkType.KOTLIN_COMPOSE
                        val bp = ProjectBlueprintParser(storage).parse(projectId, fw, diagnosticErrorCount = 0)
                        appendLines(
                            TerminalLine(
                                "Blueprint (${fw.displayName}): ${bp.screens.size} screens, " +
                                    "${bp.routes.size} routes, ${bp.endpoints.size} endpoints, ${bp.models.size} models"
                            )
                        )
                        bp.screens.take(12).forEach { s ->
                            appendLines(TerminalLine("  [Screen] ${s.name} (${s.filePath}:${s.line})", clickPath = s.filePath, clickLine = s.line))
                        }
                        bp.endpoints.take(12).forEach { ep ->
                            appendLines(TerminalLine("  [${ep.method}] ${ep.path} -> ${ep.handler}", clickPath = ep.filePath, clickLine = ep.line))
                        }
                        bp.routes.take(10).forEach { r ->
                            appendLines(TerminalLine("  [Route] ${r.routeName} (${r.path})", clickPath = r.filePath, clickLine = r.line))
                        }
                    }
                    "symbols" -> {
                        val query = cmd.removePrefix("symbols").trim()
                        val matches = ProjectIndexer(storage).findSymbolDefinitions(projectId, query)
                        if (matches.isEmpty()) {
                            appendLines(TerminalLine("No symbols found" + if (query.isNotBlank()) " matching '$query'." else "."))
                        } else {
                            appendLines(TerminalLine("Indexed symbols (${matches.size} match(es)):"))
                            matches.take(35).forEach { sym ->
                                appendLines(
                                    TerminalLine(
                                        text = "  [${sym.kind}] ${sym.name} — ${sym.filePath}:${sym.line}",
                                        clickPath = sym.filePath,
                                        clickLine = sym.line
                                    )
                                )
                            }
                        }
                    }
                    "deps" -> {
                        val deps = toolExecutor.inspectDependencies(projectId)
                        if (deps.isEmpty()) appendLines(TerminalLine("No package manifests found."))
                        else deps.forEach { appendLines(TerminalLine(it)) }
                    }
                    "env" -> {
                        when (arg1.lowercase()) {
                            "set" -> {
                                val rest = cmd.substringAfter("set", "").trim()
                                val possibleEnv = rest.substringBefore(' ', "")
                                val hasExplicitEnv = possibleEnv in listOf("Development", "Staging", "Production") && '=' !in possibleEnv
                                val targetEnv = if (hasExplicitEnv) possibleEnv else "Development"
                                val pair = if (hasExplicitEnv) rest.substringAfter(' ', "").trim() else rest
                                val key = pair.substringBefore('=').trim()
                                val value = pair.substringAfter('=', "").trim()
                                if (key.isBlank() || '=' !in pair) {
                                    appendLines(TerminalLine("Usage: env set [Development|Staging|Production] KEY=VALUE", isError = true))
                                } else {
                                    repository.upsertEnvVar(
                                        EnvVariableEntity(
                                            id = UUID.randomUUID().toString(),
                                            projectId = projectId,
                                            environment = targetEnv,
                                            varKey = key,
                                            varValue = value,
                                            isSecret = "KEY" in key.uppercase() || "SECRET" in key.uppercase() || "TOKEN" in key.uppercase()
                                        )
                                    )
                                    appendLines(TerminalLine("✓ Set $key in $targetEnv environment"))
                                }
                            }
                            "unset" -> {
                                val vars = repository.getEnvVars(projectId).filter { it.varKey == arg2 }
                                if (vars.isEmpty()) {
                                    appendLines(TerminalLine("Variable not found: $arg2", isError = true))
                                } else {
                                    vars.forEach { repository.deleteEnvVar(it.id) }
                                    appendLines(TerminalLine("✓ Removed $arg2"))
                                }
                            }
                            else -> {
                                val vars = repository.getEnvVars(projectId)
                                if (vars.isEmpty()) appendLines(TerminalLine("No project environment variables configured."))
                                else vars.forEach { v ->
                                    val value = if (v.isSecret) "••••••••" else v.varValue
                                    appendLines(TerminalLine("[${v.environment}] ${v.varKey}=$value"))
                                }
                            }
                        }
                    }
                    "api" -> {
                        val endpoints = repository.observeEndpoints(projectId).first()
                        val envVars = repository.getEnvVars(projectId)
                        when (arg1.lowercase()) {
                            "list", "" -> {
                                if (endpoints.isEmpty()) {
                                    appendLines(TerminalLine("No API endpoints saved. Create one in the API tab."))
                                } else {
                                    endpoints.forEach { ep ->
                                        appendLines(TerminalLine("[${ep.environment}] ${ep.method} ${ep.url} (${ep.name})"))
                                    }
                                }
                            }
                            "test" -> {
                                val query = cmd.substringAfter("test", "").trim()
                                val target = if (query.isBlank()) endpoints.firstOrNull()
                                else endpoints.firstOrNull {
                                    it.name.contains(query, ignoreCase = true) ||
                                        it.url.contains(query, ignoreCase = true) ||
                                        it.method.equals(query, ignoreCase = true)
                                }
                                if (target == null) {
                                    appendLines(TerminalLine("No matching endpoint found for '$query'.", isError = true))
                                } else {
                                    appendLines(TerminalLine("Sending ${target.method} ${ApiRequestEngine.interpolate(target.url, envVars, target.environment)}..."))
                                    val res = ApiRequestEngine.execute(target, envVars)
                                    repository.upsertEndpoint(res.updatedEndpoint)
                                    val code = res.updatedEndpoint.lastStatusCode ?: 0
                                    appendLines(
                                        TerminalLine(
                                            "HTTP $code (${res.updatedEndpoint.lastLatencyMs ?: 0}ms) -> ${res.resolvedUrl}",
                                            isError = code !in 200..299
                                        )
                                    )
                                    (res.prettyJson ?: res.updatedEndpoint.lastResponseBody.orEmpty())
                                        .lines()
                                        .take(20)
                                        .forEach { appendLines(TerminalLine(it)) }
                                }
                            }
                            else -> appendLines(TerminalLine("Use: api list | api test [name_or_url]"))
                        }
                    }
                    "git" -> {
                        when (arg1.lowercase()) {
                            "status" -> {
                                val diffs = repository.computeWorkingDiff(projectId)
                                if (diffs.isEmpty()) appendLines(TerminalLine("Working tree clean."))
                                else diffs.forEach { d ->
                                    appendLines(TerminalLine("${d.changeType}: ${d.path}", clickPath = if (d.changeType != "DELETED") d.path else null))
                                }
                            }
                            "diff" -> {
                                val diffs = repository.computeWorkingDiff(projectId)
                                    .let { all -> if (arg2.isBlank()) all else all.filter { it.path.contains(arg2, ignoreCase = true) } }
                                if (diffs.isEmpty()) {
                                    appendLines(TerminalLine("No working diff."))
                                } else {
                                    diffs.forEach { d ->
                                        appendLines(TerminalLine("--- ${d.changeType} ${d.path} ---", clickPath = if (d.changeType != "DELETED") d.path else null))
                                        d.diffLines.take(20).forEach { dl ->
                                            appendLines(TerminalLine("  $dl", isError = dl.startsWith("-")))
                                        }
                                    }
                                }
                            }
                            "discard" -> {
                                if (arg2.isBlank()) {
                                    appendLines(TerminalLine("Usage: git discard <relative_path>", isError = true))
                                } else {
                                    val ok = repository.discardWorkingFile(projectId, arg2)
                                    if (ok) onFileMutated(arg2)
                                    appendLines(TerminalLine(if (ok) "✓ Reverted $arg2" else "Nothing to discard for $arg2", isError = !ok))
                                }
                            }
                            "log" -> {
                                val proj = repository.getProject(projectId)
                                val commits = repository.getGitCommits(projectId)
                                appendLines(TerminalLine("Branch: ${proj?.gitBranch ?: "main"} · Commits: ${commits.size}"))
                                if (commits.isEmpty()) {
                                    appendLines(TerminalLine("No commits yet. Run 'git commit <msg>' to snapshot."))
                                } else {
                                    commits.take(15).forEach { c ->
                                        appendLines(TerminalLine("${c.id} [${c.branch}] (${c.filesChangedCount} files) ${c.message}"))
                                    }
                                }
                            }
                            "branch" -> {
                                if (arg2.isBlank()) {
                                    val proj = repository.getProject(projectId)
                                    appendLines(TerminalLine("* ${proj?.gitBranch ?: "main"}"))
                                } else {
                                    repository.switchOrCreateBranch(projectId, arg2)
                                    appendLines(TerminalLine("✓ Switched to branch '$arg2'"))
                                }
                            }
                            "commit" -> {
                                val msg = cmd.substringAfter("commit", "").trim().ifBlank { "Terminal commit" }
                                val c = repository.commitProject(projectId, msg)
                                appendLines(TerminalLine("✓ [${c.branch} ${c.id}] ${c.message} (${c.filesChangedCount} files changed)"))
                            }
                            else -> appendLines(TerminalLine("Use: git status | git diff [path] | git discard <path> | git log | git branch [name] | git commit <msg>"))
                        }
                    }
                    "ai" -> {
                        val prompt = cmd.removePrefix("ai").trim()
                        if (prompt.isBlank()) {
                            appendLines(TerminalLine("Usage: ai <question or code command>", isError = true))
                        } else {
                            val proj = repository.getProject(projectId)
                            val fw = proj?.let { FrameworkType.fromId(it.frameworkId) } ?: FrameworkType.KOTLIN_COMPOSE
                            val indexer = ProjectIndexer(storage)
                            val contextBundle = indexer.buildContextForQuery(projectId, prompt, settings.resourceProfile)
                            val symbolSummary = indexer.buildSymbolMapSummary(contextBundle.symbols, maxChars = 1_800)
                            val baseDiags = analyzer.analyzeProject(projectId)
                            val quality = ProCodeQualityValidator.auditWorkspace(projectId, fw, storage, baseDiags)
                            val diags = (baseDiags + quality.extraDiagnostics).take(10)
                                .joinToString("; ") { "${it.filePath}:${it.line} ${it.message}" }
                            val fileSnippets = contextBundle.selectedFiles.take(4).joinToString("\n\n") { (p, body) ->
                                "--- $p ---\n${body.take(1400)}"
                            }
                            val provider = AiProviderType.fromId(settings.activeProviderId)
                            appendLines(TerminalLine("🤖 Querying ${provider.displayName} (${settings.activeModelId})...", isAi = true))

                            val acc = StringBuilder()
                            aiEngine.stream(
                                provider = provider,
                                request = AiRequest(
                                    prompt = "Project: ${proj?.name ?: projectId} (${fw.displayName})\n" +
                                        "Files:\n${contextBundle.treeSummary.take(1500)}\n" +
                                        (if (symbolSummary.isNotBlank()) "Symbols:\n$symbolSummary\n" else "") +
                                        "Diagnostics: [$diags]\n" +
                                        (if (fileSnippets.isNotBlank()) "\nRelevant Files:\n$fileSnippets\n" else "") +
                                        "\nRequest: $prompt",
                                    systemInstruction = "You are AIBuilder Pro Terminal Coding Agent. " +
                                        "For questions, answer concisely in plain text. " +
                                        "If asked to edit/fix/create code, emit complete files inside <file path=\"...\">...</file>, surgical patches inside <patch path=\"...\"><search>...</search><replace>...</replace></patch>, or <delete path=\"...\" /> plus a brief summary.",
                                    modelId = settings.activeModelId,
                                    temperature = 0.2
                                ),
                                profile = settings.resourceProfile,
                                autoFallback = settings.autoFallbackEnabled
                            ).collect { evt ->
                                if (evt is AiStreamEvent.Delta) acc.append(evt.text)
                                if (evt is AiStreamEvent.Completed) {
                                    val finalText = evt.fullText.ifBlank { acc.toString() }
                                    val parsedFiles = ProjectScaffolder.parseFileBlocks(finalText)
                                    val parsedPatches = ProjectScaffolder.parsePatchBlocks(finalText)
                                    val deletedPaths = ProjectScaffolder.parseDeletePaths(finalText)
                                    for ((path, body) in parsedFiles) {
                                        storage.writeFile(projectId, path, body, saveHistorySnapshot = true)
                                        onFileMutated(path)
                                        appendLines(TerminalLine("✓ Updated $path (${body.length} chars)", clickPath = path, clickLine = 1))
                                    }
                                    for ((patchPath, hunks) in parsedPatches.groupBy { it.path }) {
                                        val existing = storage.readFile(projectId, patchPath, maxChars = 250_000)
                                        if (existing.isNotBlank()) {
                                            val (updated, applied) = ProjectScaffolder.applyPatchHunks(existing, hunks)
                                            if (applied > 0 && updated != existing) {
                                                storage.writeFile(projectId, patchPath, updated, saveHistorySnapshot = true)
                                                onFileMutated(patchPath)
                                                appendLines(TerminalLine("✓ Patched $patchPath ($applied hunk(s))", clickPath = patchPath, clickLine = 1))
                                            }
                                        }
                                    }
                                    for (delPath in deletedPaths) {
                                        if (storage.deletePath(projectId, delPath)) {
                                            onFileMutated(delPath)
                                            appendLines(TerminalLine("✓ Deleted $delPath"))
                                        }
                                    }
                                    val cleanNote = ProjectScaffolder.stripDirectives(finalText)
                                    cleanNote.lines().filter { it.isNotBlank() }.take(60).forEach { line ->
                                        appendLines(TerminalLine(line, isAi = true))
                                    }
                                }
                            }
                        }
                    }
                    else -> {
                        appendLines(
                            TerminalLine(
                                "Command '$base' is restricted in the Android sandbox. Type 'help' for supported local commands.",
                                isError = true
                            )
                        )
                    }
                }
            } catch (ce: CancellationException) {
                appendLines(TerminalLine("Command cancelled.", isError = true))
                throw ce
            } catch (se: SecurityException) {
                appendLines(TerminalLine("Security error: ${se.message}", isError = true))
            } catch (e: Exception) {
                appendLines(TerminalLine("Error: ${e.message}", isError = true))
            } finally {
                if (runningJob === launchedJob) {
                    runningJob = null
                }
            }
        }
        runningJob = launchedJob
        launchedJob.start()
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            if (!embeddedInWorkspace) {
                TopAppBar(
                    title = { Text("Terminal (${currentSession.name})") },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                        }
                    },
                    actions = {
                        IconButton(onClick = {
                            val nextId = (sessions.maxOfOrNull { it.id } ?: 0) + 1
                            sessions.add(TerminalSession(nextId, "Session $nextId"))
                            setActiveSessionIdx(sessions.lastIndex)
                        }) {
                            Icon(Icons.Rounded.Add, contentDescription = "New terminal session")
                        }
                        IconButton(onClick = {
                            sessions[activeSessionIdx] = currentSession.copy(lines = emptyList())
                        }) {
                            Icon(Icons.Rounded.DeleteSweep, contentDescription = "Clear terminal")
                        }
                    }
                )
            }
        },
        bottomBar = {
            Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 3.dp) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(if (embeddedInWorkspace) Modifier.imePadding() else Modifier.navigationBarsPadding().imePadding())
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    val quickChips = remember(currentSession.history) {
                        val defaults = listOf("gate", "security", "valdevra", "plan expense tracker with room", "quality", "autofix", "continuous", "report", "lint", "blueprint", "symbols", "tree", "deps", "env", "git status", "ai review this project")
                        (currentSession.history.take(4) + defaults).distinct()
                    }
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(bottom = 6.dp)
                    ) {
                        items(quickChips) { chipCmd ->
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .clickable {
                                        if (chipCmd.startsWith("ai ")) commandInput = chipCmd
                                        else executeCommand(chipCmd)
                                    }
                            ) {
                                Text(
                                    text = chipCmd,
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                    color = if (chipCmd.startsWith("ai ")) IndigoSpark else ElectricCyan,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("$", style = MaterialTheme.typography.labelLarge.copy(fontFamily = JetBrainsMonoFontFamily), color = ElectricCyan)
                            Spacer(Modifier.width(6.dp))
                            BasicTextField(
                                value = commandInput,
                                onValueChange = { commandInput = it },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                keyboardActions = KeyboardActions(onSend = { executeCommand(commandInput) }),
                                textStyle = MaterialTheme.typography.bodyMedium.copy(
                                    fontFamily = JetBrainsMonoFontFamily,
                                    color = MaterialTheme.colorScheme.onSurface
                                ),
                                cursorBrush = SolidColor(ElectricCyan),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("terminal_command_input")
                            )
                            IconButton(
                                onClick = { stepHistory(older = true) },
                                enabled = currentSession.history.isNotEmpty(),
                                modifier = Modifier.testTag("terminal_history_up")
                            ) {
                                Icon(Icons.Rounded.KeyboardArrowUp, contentDescription = "Previous command", modifier = Modifier.size(18.dp))
                            }
                            IconButton(
                                onClick = { stepHistory(older = false) },
                                enabled = currentSession.history.isNotEmpty(),
                                modifier = Modifier.testTag("terminal_history_down")
                            ) {
                                Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "Next command", modifier = Modifier.size(18.dp))
                            }
                            if (runningJob != null) {
                                IconButton(onClick = { runningJob?.cancel(); runningJob = null }) {
                                    Icon(Icons.Rounded.Stop, contentDescription = "Cancel command", tint = RoseError)
                                }
                            } else {
                                IconButton(
                                    onClick = { executeCommand(commandInput) },
                                    modifier = Modifier.testTag("terminal_run_button")
                                ) {
                                    Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = "Run command", tint = ElectricCyan)
                                }
                            }
                        }
                    }
                }
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    sessions.forEachIndexed { idx, s ->
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (idx == activeSessionIdx) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .clickable { setActiveSessionIdx(idx) }
                        ) {
                            Text(
                                text = s.name,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (idx == activeSessionIdx) ElectricCyan else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
                if (embeddedInWorkspace) {
                    IconButton(onClick = {
                        val nextId = (sessions.maxOfOrNull { it.id } ?: 0) + 1
                        sessions.add(TerminalSession(nextId, "Session $nextId"))
                        setActiveSessionIdx(sessions.lastIndex)
                    }) {
                        Icon(Icons.Rounded.Add, contentDescription = "New terminal session", modifier = Modifier.size(18.dp))
                    }
                    IconButton(onClick = {
                        sessions[activeSessionIdx] = currentSession.copy(lines = emptyList())
                    }) {
                        Icon(Icons.Rounded.DeleteSweep, contentDescription = "Clear terminal", modifier = Modifier.size(18.dp))
                    }
                }
            }

            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(ObsidianCanvas)
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .testTag("terminal_output_list"),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                items(currentSession.lines) { line ->
                    Text(
                        text = line.text,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 12.sp,
                            lineHeight = 17.sp
                        ),
                        color = when {
                            line.isError -> RoseError
                            line.isCommand -> ElectricCyan
                            line.isAi -> IndigoSpark
                            line.text.startsWith("✓") -> EmeraldSuccess
                            else -> MaterialTheme.colorScheme.onSurface
                        },
                        modifier = if (line.clickPath != null) {
                            Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize()
                                .clickable { onOpenFileInEditor(line.clickPath, line.clickLine) }
                                .padding(vertical = 2.dp)
                        } else Modifier
                    )
                }
            }
        }
    }
}
