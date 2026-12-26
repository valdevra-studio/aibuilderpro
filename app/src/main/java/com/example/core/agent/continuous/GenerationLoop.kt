package com.example.core.agent.continuous

import com.example.core.agent.AutonomousBuilderEngine
import com.example.core.agent.GenerationPlan
import com.example.core.agent.PlannedFileSpec
import com.example.core.agent.ProCodeQualityValidator
import com.example.core.agent.ProLoopVerifier
import com.example.core.agent.ProjectScaffolder
import com.example.core.ai.AiRequest
import com.example.core.ai.AiStreamEvent
import com.example.core.ai.UnifiedAiEngine
import com.example.core.common.AiProviderType
import com.example.core.common.BuildDiagnostic
import com.example.core.common.DiagnosticSeverity
import com.example.core.common.FrameworkType
import com.example.core.common.ResourceProfile
import com.example.core.database.StudioRepository
import com.example.core.storage.ProjectIndexer
import com.example.core.storage.StaticAnalyzer
import com.example.core.storage.WorkspaceStorage
import com.valdevra.sdk.Valdevra
import com.valdevra.sdk.artifacts.ArtifactKind
import com.valdevra.sdk.core.ValdevraResult
import com.valdevra.sdk.hooks.LifecycleEventType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * Module: generation-loop
 * Continuous autonomous lifecycle executor:
 * analyze -> plan -> select ready task(s) -> generate -> policy gate -> apply changes ->
 * index -> integrate -> test -> analyze errors -> repair -> repeat until verified completion.
 */
data class ProposedFileMutation(
    val path: String,
    val content: String,
    val isPatch: Boolean = false
)

data class TaskRunOutput(
    val mutations: List<ProposedFileMutation> = emptyList(),
    val deletedPaths: List<String> = emptyList(),
    val tokensUsed: Int = 0,
    val outputText: String = "",
    val artifactSummary: String = ""
)

data class PlanPhaseOutput(
    val projectId: String,
    val projectName: String,
    val framework: FrameworkType,
    val architectureSummary: String,
    val dependencies: List<String>,
    val tasks: List<GenerationTask>,
    val tokensUsed: Int = 0,
    val protectedExistingPaths: Set<String> = emptySet()
)

data class ValidationPhaseOutput(
    val diagnostics: List<BuildDiagnostic>,
    val testsExecuted: Boolean,
    val testsPassed: Boolean,
    val buildPassed: Boolean,
    val integrationPassed: Boolean,
    val testSummary: String = "",
    val qualityScore: Int = 0,
    val qualityLabel: String = "",
    val missingRequirements: List<String> = emptyList()
)

interface GenerationWorkDelegate {
    suspend fun analyzeAndPlan(
        session: ContinuousGenerationSession,
        preferredFramework: FrameworkType?,
        onDelta: (String) -> Unit
    ): PlanPhaseOutput

    suspend fun executeTask(
        session: ContinuousGenerationSession,
        task: GenerationTask,
        onDelta: (String) -> Unit
    ): TaskRunOutput

    suspend fun runValidationAndTests(
        session: ContinuousGenerationSession
    ): ValidationPhaseOutput
}

class EngineGenerationWorkDelegate(
    private val aiEngine: UnifiedAiEngine,
    private val builderEngine: AutonomousBuilderEngine,
    private val repository: StudioRepository,
    private val storage: WorkspaceStorage,
    private val indexer: ProjectIndexer,
    private val analyzer: StaticAnalyzer,
    private val provider: AiProviderType = AiProviderType.FIREBASE_GEMINI,
    private val modelId: String = AiProviderType.FIREBASE_GEMINI.defaultModel,
    private val profile: ResourceProfile = ResourceProfile.BALANCED,
    private val autoFallback: Boolean = true,
    private val protectExistingFiles: Boolean = true,
    private val dynamicFrameworkTemplatesEnabled: Boolean = true,
    private val valdevra: Valdevra? = null
) : GenerationWorkDelegate {

    override suspend fun analyzeAndPlan(
        session: ContinuousGenerationSession,
        preferredFramework: FrameworkType?,
        onDelta: (String) -> Unit
    ): PlanPhaseOutput = withContext(Dispatchers.IO) {
        val existingProject = if (session.projectId.isNotBlank()) {
            repository.getProject(session.projectId)
        } else null

        val inferredFramework = FrameworkType.coerceToAndroid(
            preferredFramework
                ?: existingProject?.let { FrameworkType.fromId(it.frameworkId) }
                ?: FrameworkType.inferFromPrompt(session.originalRequirements)
        )

        val existingPaths = if (existingProject != null) {
            storage.listSourcePaths(existingProject.id).toSet()
        } else emptySet()

        val execProfile = valdevra?.codegen?.profileFor(
            providerId = provider.id,
            modelId = modelId,
            isOffline = provider.isOffline,
            isLowEndDevice = profile == ResourceProfile.LOW_END,
            isProLoop = true
        )
        val fastSpec = if (execProfile != null) {
            valdevra.codegen.prepareFastPlanContext(
                prompt = session.originalRequirements,
                frameworkDisplayName = inferredFramework.displayName,
                tier = execProfile.tier,
                existingFilesCount = existingPaths.size
            )
        } else null
        val sdkMemory = runCatching {
            valdevra?.memoryStore?.retrieveRelevantContext(
                query = session.originalRequirements,
                projectId = existingProject?.id,
                maxChars = 700
            ).orEmpty()
        }.getOrDefault("")

        val prompt = buildString {
            append("Analyze requirements and plan a complete modular NATIVE ANDROID application.\n")
            append("Platform Policy: Generate a 100% NATIVE ANDROID project ONLY (${inferredFramework.displayName}). Never plan web/HTML/CSS/JS, React, Flutter, React Native, Python, Node, Go, Rust, or iOS projects.\n")
            append("Requirements:\n").append(session.originalRequirements).append("\n")
            if (preferredFramework != null) {
                val targetFw = FrameworkType.coerceToAndroid(preferredFramework)
                append("Required Framework: ${targetFw.id} (${targetFw.displayName}). Strictly use it.\n")
            }
            if (fastSpec != null) {
                append("\n").append(fastSpec.compactSpecBlock).append("\n")
            }
            if (sdkMemory.isNotBlank()) {
                append("\nRelevant SDK Memory:\n").append(sdkMemory).append("\n")
            }
            if (existingPaths.isNotEmpty()) {
                append("Existing workspace files (${existingPaths.size}): ${existingPaths.take(40).joinToString(", ")}\n")
                append("Preserve existing working files and only plan missing/needed files or targeted updates.\n")
            }
            append(ProLoopVerifier.PRO_ARCHITECTURE_DIRECTIVE).append("\n")
            append(ProjectScaffolder.proGuidelinesFor(inferredFramework)).append("\n")
            if (dynamicFrameworkTemplatesEnabled) {
                append("\n")
                    .append(ProjectScaffolder.dynamicTemplateGuidanceFor(inferredFramework, session.originalRequirements))
                    .append("\n")
            }
            append(
                """
                Return ONLY a valid JSON object:
                {
                  "projectName": "Short Clean Name",
                  "description": "Architecture summary",
                  "frameworkId": "${inferredFramework.id}",
                  "dependencies": ["dep1"],
                  "files": [
                    {"path": "relative/path.ext", "purpose": "purpose", "category": "config|core|api|ui|test"}
                  ]
                }
                """.trimIndent()
            )
        }

        val (rawPlan, tokens) = collectAi(
            provider = provider,
            request = AiRequest(
                prompt = prompt,
                systemInstruction = "You are ArchitectAgent & PlannerAgent for a native Android-only studio. Plan strictly native Android apps (Kotlin + Jetpack Compose by default). Output strictly valid JSON with dependencies, cohesive files, tests, and README.md.",
                modelId = modelId,
                jsonMode = true,
                temperature = execProfile?.planTemperature ?: 0.15,
                maxTokens = execProfile?.planMaxTokens ?: if (provider.isOffline) 1024 else 3072,
                freshContext = execProfile?.useFreshOfflineContext ?: provider.isOffline,
                taskTag = "continuous_plan",
                projectId = existingProject?.id
            ),
            onDelta = onDelta
        )

        val fallbackName = existingProject?.name ?: session.projectName.ifBlank { "ContinuousApp" }
        val parsed = builderEngine.parseGenerationPlan(rawPlan, fallbackName, inferredFramework)
        val coercedTarget = FrameworkType.coerceToAndroid(preferredFramework ?: inferredFramework)
        val effectivePlan = if (parsed.framework != coercedTarget) {
            parsed.copy(framework = coercedTarget)
        } else parsed
        valdevra?.eventBus?.emit(
            type = LifecycleEventType.BUILD_STARTED,
            subject = effectivePlan.projectName,
            detail = "Continuous plan (${effectivePlan.files.size} files, tier=${execProfile?.tier?.label ?: "default"})",
            projectId = existingProject?.id
        )

        val project = existingProject ?: repository.createProject(
            name = effectivePlan.projectName,
            description = effectivePlan.description,
            framework = effectivePlan.framework
        ).also { created ->
            repository.initGit(created.id)
            ProjectScaffolder.defaultDirectories(effectivePlan.framework).forEach { dir ->
                storage.createFolder(created.id, dir)
            }
        }

        builderEngine.savePlanMeta(project.id, session.originalRequirements, effectivePlan)

        val remainingSpecs = if (existingPaths.isNotEmpty()) {
            val plannedModificationPaths = effectivePlan.files.filter { it.path !in existingPaths }
            val reqLower = session.originalRequirements.lowercase()
            val explicitModifyIntent = listOf("fix", "repair", "update", "modify", "refactor", "edit", "replace", "improve", "upgrade")
                .any { it in reqLower }
            when {
                explicitModifyIntent && effectivePlan.files.isNotEmpty() -> effectivePlan.files
                plannedModificationPaths.isNotEmpty() -> plannedModificationPaths
                else -> effectivePlan.files
            }
        } else {
            effectivePlan.files
        }
        val effectiveTasks = GenerationScheduler.buildTaskGraph(
            effectivePlan.copy(files = remainingSpecs)
        )

        PlanPhaseOutput(
            projectId = project.id,
            projectName = project.name,
            framework = effectivePlan.framework,
            architectureSummary = effectivePlan.description,
            dependencies = effectivePlan.dependencies,
            tasks = effectiveTasks,
            tokensUsed = tokens,
            protectedExistingPaths = if (protectExistingFiles) existingPaths else emptySet()
        )
    }

    override suspend fun executeTask(
        session: ContinuousGenerationSession,
        task: GenerationTask,
        onDelta: (String) -> Unit
    ): TaskRunOutput = withContext(Dispatchers.IO) {
        if (task.kind == TaskKind.VALIDATION) {
            return@withContext TaskRunOutput(artifactSummary = "Deferred to integrated validation & test stage.")
        }

        val framework = FrameworkType.fromId(session.frameworkId)
        val existingBundle = if (session.projectId.isNotBlank()) {
            indexer.buildContextForQuery(session.projectId, "${task.targetPath} ${task.title} ${task.purpose}", profile)
        } else null

        val execProfile = valdevra?.codegen?.profileFor(
            providerId = provider.id,
            modelId = modelId,
            isOffline = provider.isOffline,
            isLowEndDevice = profile == ResourceProfile.LOW_END,
            isProLoop = true
        )
        val symbolBudget = execProfile?.symbolBudgetChars ?: 2_400
        val snippetBudget = execProfile?.snippetCharsPerFile ?: 1_600
        val symbolSummary = existingBundle?.let { indexer.buildSymbolMapSummary(it.symbols, maxChars = symbolBudget) }.orEmpty()
        val existingTargetContent = if (session.projectId.isNotBlank() && task.targetPath.isNotBlank() && !task.targetPath.startsWith("__")) {
            runCatching { storage.readFile(session.projectId, task.targetPath, maxChars = 12_000) }.getOrNull().orEmpty()
        } else ""

        val completedSummary = session.tasks
            .filter { it.status == TaskStatus.COMPLETED && it.targetPath != task.targetPath }
            .takeLast(12)
            .joinToString("\n") { "- ${it.targetPath}: ${it.artifactSummary.ifBlank { it.title }}" }

        val knownErrors = session.validationResults
            .filter { it.severity == DiagnosticSeverity.ERROR }
            .take(8)
            .joinToString("\n") { "- ${it.filePath}:${it.line} [${it.rule}] ${it.message}" }

        val prompt = buildString {
            append("Original User Requirements:\n").append(session.originalRequirements).append("\n\n")
            append("Project: ${session.projectName} (${framework.displayName}, ${framework.language})\n")
            if (session.projectArchitectureSummary.isNotBlank()) {
                append("Architecture: ${session.projectArchitectureSummary}\n")
            }
            if (dynamicFrameworkTemplatesEnabled) {
                append("\n")
                    .append(ProjectScaffolder.dynamicTemplateGuidanceFor(framework, session.originalRequirements))
                    .append("\n")
            }
            if (completedSummary.isNotBlank()) {
                append("\nAlready Completed Modules (do NOT duplicate existing functionality):\n")
                append(completedSummary).append("\n")
            }
            if (symbolSummary.isNotBlank()) {
                append("\nIndexed Workspace Symbols (match exact package/function/class names):\n")
                append(symbolSummary).append("\n")
            }
            if (existingBundle != null && existingBundle.selectedFiles.isNotEmpty()) {
                val maxItems = if (provider.isOffline) 3 else 5
                val ranked = valdevra?.codegen?.rankContextFiles(
                    query = "${task.title} ${task.purpose}",
                    targetPaths = listOf(task.targetPath),
                    files = existingBundle.selectedFiles.toMap(),
                    limit = maxItems
                ) ?: existingBundle.selectedFiles.take(maxItems)
                append("\nRelevant Existing Context Files:\n")
                ranked.forEach { (p, body) ->
                    append("--- $p ---\n").append(body.take(snippetBudget)).append("\n\n")
                }
            }
            if (existingTargetContent.isNotBlank()) {
                append("\nCurrent Contents of ${task.targetPath} (preserve working code; use minimal <patch> if modifying):\n")
                append(existingTargetContent.take(if (provider.isOffline) 2_000 else 3_500)).append("\n")
            }
            if (knownErrors.isNotBlank()) {
                append("\nCurrent Known Errors to Fix:\n").append(knownErrors).append("\n")
            }
            append("\nCurrent Task [${task.assignedAgent.displayName} / ${task.mode.name}]: ${task.title}\n")
            append("Target File: ${task.targetPath}\n")
            append("Purpose: ${task.purpose}\n")
            if (!task.lastError.isNullOrBlank()) {
                append("Previous Failure to Resolve: ${task.lastError}\n")
            }
            append("\n")
            append(
                valdevra?.codegen?.buildCompactFileDirective(
                    targetPaths = listOf(task.targetPath),
                    language = framework.language,
                    tier = execProfile?.tier ?: com.valdevra.sdk.codegen.GenerationTier.PRO_CLOUD
                ) ?: """
                    Emit complete code inside:
                    <file path="${task.targetPath}">
                    ...complete valid file content...
                    </file>
                    Or, for surgical repairs/modifications on existing files:
                    <patch path="${task.targetPath}">
                    <search>...</search>
                    <replace>...</replace>
                    </patch>
                """.trimIndent()
            )
        }

        val (raw, tokens) = collectAi(
            provider = provider,
            request = AiRequest(
                prompt = prompt,
                systemInstruction = "You are ${task.assignedAgent.displayName} inside an autonomous continuous engineering loop. Produce complete, compilable, bug-free ${framework.language} code.",
                modelId = modelId,
                temperature = execProfile?.codeTemperature ?: 0.25,
                maxTokens = execProfile?.maxOutputTokens ?: if (provider.isOffline) 2048 else 6144,
                freshContext = execProfile?.useFreshOfflineContext ?: provider.isOffline,
                taskTag = "continuous_task",
                projectId = session.projectId.ifBlank { null }
            ),
            onDelta = onDelta
        )

        val parsedFiles = ProjectScaffolder.parseFileBlocks(raw).ifEmpty {
            valdevra?.codegen?.recoverMultipleFiles(raw, fallbackTargetPath = null).orEmpty()
        }
        val parsedPatches = ProjectScaffolder.parsePatchBlocks(raw)
        val parsedDeletes = ProjectScaffolder.parseDeletePaths(raw)

        val mutations = mutableListOf<ProposedFileMutation>()
        parsedFiles.forEach { (path, content) ->
            val pathCheck = valdevra?.safePatchEngine?.validatePath(path)
            if (pathCheck !is ValdevraResult.Failure) {
                val sanitized = ProCodeQualityValidator.sanitizeGeneratedFile(path, content)
                val repaired = valdevra?.autoRepairFileContent(path, sanitized)?.content?.takeIf { it.isNotBlank() } ?: sanitized
                mutations.add(ProposedFileMutation(path, repaired, isPatch = false))
            }
        }
        if (mutations.isEmpty() && parsedPatches.isEmpty() && raw.isNotBlank() && !task.targetPath.startsWith("__")) {
            val recovered = valdevra?.codegen?.recoverSingleFileContent(raw) ?: raw.trim()
            val pathCheck = valdevra?.safePatchEngine?.validatePath(task.targetPath)
            if (recovered.isNotBlank() && pathCheck !is ValdevraResult.Failure) {
                val sanitized = ProCodeQualityValidator.sanitizeGeneratedFile(task.targetPath, recovered)
                val repaired = valdevra?.autoRepairFileContent(task.targetPath, sanitized)?.content?.takeIf { it.isNotBlank() } ?: sanitized
                mutations.add(
                    ProposedFileMutation(
                        path = task.targetPath,
                        content = repaired,
                        isPatch = false
                    )
                )
            }
        }
        if (parsedPatches.isNotEmpty()) {
            parsedPatches.groupBy { it.path }.forEach { (p, hunks) ->
                val base = if (p == task.targetPath && existingTargetContent.isNotBlank()) {
                    existingTargetContent
                } else if (session.projectId.isNotBlank()) {
                    runCatching { storage.readFile(session.projectId, p) }.getOrDefault("")
                } else ""
                if (base.isNotEmpty()) {
                    val (updated, applied) = ProjectScaffolder.applyPatchHunks(base, hunks)
                    if (applied > 0) {
                        val repaired = valdevra?.autoRepairFileContent(p, updated)?.content?.takeIf { it.isNotBlank() } ?: updated
                        mutations.add(ProposedFileMutation(p, repaired, isPatch = true))
                    }
                }
            }
        }
        if (mutations.isEmpty() && raw.isNotBlank() && task.targetPath.isNotBlank() && !task.targetPath.startsWith("__")) {
            val pathCheck = valdevra?.safePatchEngine?.validatePath(task.targetPath)
            if (pathCheck !is ValdevraResult.Failure) {
                val sanitized = ProCodeQualityValidator.sanitizeGeneratedFile(task.targetPath, raw)
                val repaired = valdevra?.autoRepairFileContent(task.targetPath, sanitized)?.content?.takeIf { it.isNotBlank() } ?: sanitized
                mutations.add(
                    ProposedFileMutation(
                        path = task.targetPath,
                        content = repaired,
                        isPatch = false
                    )
                )
            }
        }

        if (session.projectId.isNotBlank() && valdevra != null) {
            mutations.forEach { mut ->
                valdevra.artifactRegistry.registerContent(
                    projectId = session.projectId,
                    path = mut.path,
                    kind = if (mut.path.contains("/test/", ignoreCase = true) || mut.path.endsWith("Test.kt", true)) {
                        ArtifactKind.TEST
                    } else {
                        ArtifactKind.SOURCE
                    },
                    content = mut.content,
                    origin = "ContinuousGeneration/${task.assignedAgent.displayName}",
                    summary = if (mut.isPatch) "Patched by continuous loop" else "Generated by continuous loop"
                )
            }
        }

        TaskRunOutput(
            mutations = mutations,
            deletedPaths = parsedDeletes,
            tokensUsed = tokens,
            outputText = raw,
            artifactSummary = "${mutations.size} file mutation(s) prepared"
        )
    }

    override suspend fun runValidationAndTests(
        session: ContinuousGenerationSession
    ): ValidationPhaseOutput = withContext(Dispatchers.IO) {
        val framework = FrameworkType.fromId(session.frameworkId)
        if (session.projectId.isBlank()) {
            return@withContext ValidationPhaseOutput(
                diagnostics = emptyList(),
                testsExecuted = false,
                testsPassed = false,
                buildPassed = false,
                integrationPassed = false,
                testSummary = "Workspace not initialized"
            )
        }
        if (framework == FrameworkType.KOTLIN_COMPOSE && valdevra != null) {
            runCatching {
                valdevra.completeAndroidProjectSkeleton(
                    projectId = session.projectId,
                    projectName = session.projectName.ifBlank { "AndroidApp" }
                )
            }
        }
        var (diagnostics, quality) = builderEngine.runCombinedDiagnostics(session.projectId, framework)
        if (builderEngine.applyDeterministicAutoFixes(session.sessionId, session.projectId, framework, diagnostics).isNotEmpty()) {
            val refreshed = builderEngine.runCombinedDiagnostics(session.projectId, framework)
            diagnostics = refreshed.first
            quality = refreshed.second
        }
        builderEngine.syncProjectMetadataAndEnv(session.sessionId, session.projectId, framework, quality)

        val errors = diagnostics.filter { it.severity == DiagnosticSeverity.ERROR }
        val testsExist = quality.hasTests
        val testErrors = errors.filter { "test" in it.filePath.lowercase() }
        val testsOk = testsExist && testErrors.isEmpty() && errors.isEmpty()
        val importsOk = diagnostics.none { it.rule == "cross-file-import" && it.severity == DiagnosticSeverity.ERROR }
        val trivialTests = diagnostics.filter { it.rule == "trivial-test-file" }.map { "${it.filePath}: ${it.message}" }
        val missingReqs = buildList {
            if (!testsExist && framework != FrameworkType.VANILLA_WEB) {
                add("Automated test suite missing")
            }
            if (!quality.hasReadme) {
                add("README.md documentation missing")
            }
            if (quality.missingEnvKeysInExample.isNotEmpty()) {
                add("Undocumented environment keys: ${quality.missingEnvKeysInExample.joinToString(", ")}")
            }
            addAll(trivialTests)
        }

        val sdkGate = valdevra?.let { sdk ->
            runCatching { sdk.runQualityGate(session.projectId) }.getOrNull()
        }
        valdevra?.eventBus?.emit(
            type = if (errors.isEmpty() && (sdkGate?.gatePassed != false)) {
                LifecycleEventType.BUILD_COMPLETED
            } else {
                LifecycleEventType.BUILD_FAILED
            },
            subject = session.projectName.ifBlank { session.projectId },
            detail = "Continuous validation: ${quality.score}/100, ${errors.size} error(s)" +
                (sdkGate?.let { ", Gate ${it.passedCount}/${it.checks.size}" } ?: ""),
            projectId = session.projectId,
            success = errors.isEmpty() && (sdkGate?.gatePassed != false)
        )

        ValidationPhaseOutput(
            diagnostics = diagnostics,
            testsExecuted = testsExist,
            testsPassed = testsOk,
            buildPassed = errors.isEmpty(),
            integrationPassed = importsOk && errors.isEmpty(),
            testSummary = if (testsOk) "Tests & static checks passed (${quality.score}/100)"
            else "${errors.size} error(s), testsExist=$testsExist",
            qualityScore = quality.score,
            qualityLabel = quality.label,
            missingRequirements = missingReqs
        )
    }

    private suspend fun collectAi(
        provider: AiProviderType,
        request: AiRequest,
        onDelta: (String) -> Unit
    ): Pair<String, Int> {
        val sb = StringBuilder()
        var tokens = 0
        aiEngine.stream(provider, request, profile, autoFallback).collect { evt ->
            when (evt) {
                is AiStreamEvent.Delta -> {
                    sb.append(evt.text)
                    onDelta(evt.text)
                }
                is AiStreamEvent.Completed -> {
                    if (sb.isEmpty() && evt.fullText.isNotEmpty()) {
                        sb.append(evt.fullText)
                        onDelta(evt.fullText)
                    }
                    tokens += evt.promptTokens + evt.completionTokens
                }
            }
        }
        return sb.toString() to tokens
    }
}

class GenerationLoopExecutor(
    private val delegate: GenerationWorkDelegate,
    private val storage: WorkspaceStorage,
    private val checkpointStore: GenerationCheckpointStore,
    private val streamBus: GenerationStreamBus,
    private val repository: StudioRepository? = null
) {
    private val fileLocks = ConcurrentHashMap<String, String>()

    suspend fun runLoop(
        initialSession: ContinuousGenerationSession,
        preferredFramework: FrameworkType?,
        isPauseRequested: () -> Boolean,
        waitWhilePaused: suspend () -> Unit,
        onSessionUpdated: (ContinuousGenerationSession) -> Unit
    ): ContinuousGenerationSession {
        val monitor = GenerationMonitor()
        var session = initialSession

        suspend fun publishAndCheckpoint(
            updated: ContinuousGenerationSession,
            saveCheckpoint: Boolean = false
        ): ContinuousGenerationSession {
            session = updated.copy(lastActivityAt = System.currentTimeMillis())
            onSessionUpdated(session)
            if (saveCheckpoint) {
                val preState = session.state
                if (preState != ExecutionState.PAUSED &&
                    !isPauseRequested() &&
                    ExecutionStateMachine.canTransition(preState, ExecutionState.CHECKPOINTING)
                ) {
                    val ckptState = session.copy(state = ExecutionState.CHECKPOINTING)
                    onSessionUpdated(ckptState)
                    val saved = checkpointStore.saveCheckpoint(ckptState.copy(state = preState))
                    session = saved
                    onSessionUpdated(session)
                    streamBus.emit(GenerationStreamEvent.CheckpointSaved(session.sessionId, saved.checkpointVersion, saved.state))
                } else {
                    session = checkpointStore.saveCheckpoint(session)
                    onSessionUpdated(session)
                    streamBus.emit(GenerationStreamEvent.CheckpointSaved(session.sessionId, session.checkpointVersion, session.state))
                }
            }
            return session
        }

        suspend fun saveCompletionReportIfPresent(saved: ContinuousGenerationSession, eval: CompletionEvaluation) {
            if (saved.projectId.isNotBlank() && eval.summaryReport.isNotBlank()) {
                runCatching { storage.writeInternalMeta(saved.projectId, "report.md", eval.summaryReport) }
            }
        }

        suspend fun transition(
            toState: ExecutionState,
            operation: String,
            agent: AgentRole = session.currentAgent,
            taskId: String? = session.currentTaskId
        ): ContinuousGenerationSession {
            val validated = if (ExecutionStateMachine.canTransition(session.state, toState)) {
                ExecutionStateMachine.validateTransition(session.state, toState)
            } else {
                toState
            }
            val from = session.state
            val entry = ExecutionHistoryEntry(
                state = validated,
                agentRole = agent,
                taskId = taskId,
                message = operation
            )
            val next = session.copy(
                state = validated,
                currentAgent = agent,
                currentOperation = operation,
                executionHistory = (session.executionHistory + entry).takeLast(120)
            )
            val published = publishAndCheckpoint(next, saveCheckpoint = false)
            streamBus.emit(GenerationStreamEvent.StateChanged(session.sessionId, from, validated, operation))
            return published
        }

        suspend fun pauseBarrier() {
            if (isPauseRequested()) {
                val prev = session.state
                transition(ExecutionState.PAUSED, "Paused by user")
                publishAndCheckpoint(session.copy(previousStateBeforePause = prev), saveCheckpoint = true)
                waitWhilePaused()
                val resumeTarget = session.previousStateBeforePause?.takeIf { !it.isTerminal && it != ExecutionState.PAUSED }
                    ?: ExecutionState.GENERATING
                transition(resumeTarget, "Resumed execution")
                publishAndCheckpoint(session.copy(previousStateBeforePause = null), saveCheckpoint = true)
            }
        }

        try {
            if (session.state == ExecutionState.IDLE) {
                transition(ExecutionState.INITIALIZING, "Initializing continuous generation session", AgentRole.ARCHITECT)
            } else if (session.state == ExecutionState.PAUSED || session.state == ExecutionState.FAILED || session.state == ExecutionState.CANCELLED) {
                transition(ExecutionState.RECOVERING, "Recovering interrupted session from checkpoint v${session.checkpointVersion}", AgentRole.ARCHITECT)
            }

            // Analyze & Plan if tasks haven't been built yet
            if (session.tasks.isEmpty()) {
                pauseBarrier()
                transition(ExecutionState.ANALYZING, "Analyzing requirements & inspecting workspace", AgentRole.ARCHITECT)
                val planOut = delegate.analyzeAndPlan(session, preferredFramework) { delta ->
                    streamBus.tryEmit(
                        GenerationStreamEvent.AgentOutputDelta(session.sessionId, AgentRole.PLANNER, null, "", delta)
                    )
                }

                // Check dependency policies before scheduling
                val depApprovals = mutableListOf<PendingApprovalRequest>()
                val deniedDeps = mutableListOf<String>()
                planOut.dependencies.forEach { dep ->
                    when (val decision = GenerationPolicyEngine.evaluateDependencyInstall(session, dep, AgentRole.ARCHITECT)) {
                        is PolicyDecision.NeedsApproval -> depApprovals.add(decision.request)
                        is PolicyDecision.Denied -> deniedDeps.add(decision.reason)
                        PolicyDecision.Allowed -> Unit
                    }
                }
                if (deniedDeps.isNotEmpty()) {
                    val failed = transition(ExecutionState.FAILED, deniedDeps.first(), AgentRole.ARCHITECT)
                    val eval = GenerationCompletionDetector.evaluate(failed, storage, emptyList(), planOut.framework)
                    return publishAndCheckpoint(
                        failed.copy(stopReason = deniedDeps.first(), completionEvaluation = eval),
                        saveCheckpoint = true
                    )
                }

                transition(ExecutionState.PLANNING, "Planned ${planOut.tasks.size} dependency-ordered tasks", AgentRole.PLANNER)
                val withPlan = session.copy(
                    projectId = planOut.projectId,
                    projectName = planOut.projectName,
                    frameworkId = planOut.framework.id,
                    projectArchitectureSummary = planOut.architectureSummary,
                    dependencies = planOut.dependencies,
                    tasks = planOut.tasks,
                    protectedFilePaths = (session.protectedFilePaths + planOut.protectedExistingPaths).toSet(),
                    totalTokensUsed = session.totalTokensUsed + planOut.tokensUsed,
                    pendingApprovals = session.pendingApprovals + depApprovals
                )
                publishAndCheckpoint(withPlan, saveCheckpoint = true)

                if (depApprovals.isNotEmpty()) {
                    depApprovals.forEach { streamBus.emit(GenerationStreamEvent.ApprovalRequired(session.sessionId, it)) }
                    val pausedForApproval = transition(
                        ExecutionState.WAITING_FOR_APPROVAL,
                        "Awaiting approval for dependency policy (${depApprovals.first().targetPath})",
                        AgentRole.ARCHITECT
                    )
                    return publishAndCheckpoint(
                        pausedForApproval.copy(previousStateBeforeApproval = ExecutionState.GENERATING),
                        saveCheckpoint = true
                    )
                }
            } else {
                // Re-running from checkpoint: reset any tasks left RUNNING during crash back to PENDING
                val sanitizedTasks = session.tasks.map {
                    if (it.status == TaskStatus.RUNNING) it.copy(status = TaskStatus.PENDING) else it
                }
                publishAndCheckpoint(session.copy(tasks = sanitizedTasks), saveCheckpoint = true)
            }

            // Continuous execution loop
            while (true) {
                pauseBarrier()

                // Check pending approval gate before continuing
                if (session.pendingApprovals.any { it.status == ApprovalDecisionStatus.PENDING }) {
                    val waiting = transition(
                        ExecutionState.WAITING_FOR_APPROVAL,
                        "Waiting for user approval on ${session.pendingApprovals.first { it.status == ApprovalDecisionStatus.PENDING }.targetPath}",
                        AgentRole.ARCHITECT
                    )
                    return publishAndCheckpoint(waiting, saveCheckpoint = true)
                }

                // Check resource limits & stall detection
                when (val limitCheck = monitor.checkLimits(session, recordProgressSnapshot = true)) {
                    is LimitCheckResult.Exceeded -> {
                        val fw = FrameworkType.fromId(session.frameworkId)
                        val halted = session.copy(stopReason = limitCheck.reason)
                        val eval = GenerationCompletionDetector.evaluate(halted, storage, halted.validationResults, fw)
                        val finalSession = transition(ExecutionState.FAILED, limitCheck.reason, AgentRole.REVIEWER)
                        val saved = publishAndCheckpoint(
                            finalSession.copy(stopReason = limitCheck.reason, completionEvaluation = eval),
                            saveCheckpoint = true
                        )
                        saveCompletionReportIfPresent(saved, eval)
                        streamBus.emit(GenerationStreamEvent.SessionFinished(saved.sessionId, saved.state, eval))
                        return saved
                    }
                    LimitCheckResult.Ok -> Unit
                }

                val propagatedTasks = GenerationScheduler.propagateBlockedTasks(session.tasks)
                if (propagatedTasks != session.tasks) {
                    publishAndCheckpoint(session.copy(tasks = propagatedTasks), saveCheckpoint = false)
                }

                val readyBatch = GenerationScheduler.selectExecutableBatch(
                    tasks = session.tasks,
                    maxConcurrency = session.limits.maxConcurrency
                )

                val nonValidationReady = readyBatch.filter { it.kind != TaskKind.VALIDATION }
                if (nonValidationReady.isNotEmpty()) {
                    if (session.limits.rateLimitDelayMs > 0) {
                        delay(session.limits.rateLimitDelayMs)
                    }
                    val batchMode = if (nonValidationReady.any { it.kind == TaskKind.REPAIR }) {
                        ExecutionState.REPAIRING
                    } else {
                        ExecutionState.GENERATING
                    }
                    transition(
                        batchMode,
                        "Dispatching ${nonValidationReady.size} task(s): ${nonValidationReady.joinToString { it.title }}",
                        nonValidationReady.first().assignedAgent,
                        nonValidationReady.first().id
                    )

                    val runningIds = nonValidationReady.map { it.id }.toSet()
                    val markedRunning = session.tasks.map { t ->
                        if (t.id in runningIds) t.copy(status = TaskStatus.RUNNING, updatedAt = System.currentTimeMillis()) else t
                    }
                    val updatedAgents = session.agentStates.toMutableMap()
                    nonValidationReady.forEach { t ->
                        fileLocks[t.targetPath.lowercase()] = t.id
                        updatedAgents[t.assignedAgent.name] = AgentActivityRecord(
                            agent = t.assignedAgent,
                            state = "RUNNING",
                            currentTaskId = t.id,
                            currentFile = t.targetPath,
                            operationsCount = (updatedAgents[t.assignedAgent.name]?.operationsCount ?: 0) + 1
                        )
                        streamBus.emit(GenerationStreamEvent.TaskStarted(session.sessionId, t))
                    }
                    publishAndCheckpoint(
                        session.copy(
                            tasks = markedRunning,
                            currentTaskId = nonValidationReady.first().id,
                            currentFile = nonValidationReady.first().targetPath,
                            agentStates = updatedAgents
                        ),
                        saveCheckpoint = false
                    )

                    // Execute batch (parallel across distinct target paths)
                    val results: List<Pair<GenerationTask, Result<TaskRunOutput>>> = try {
                        coroutineScope {
                            nonValidationReady.map { task ->
                                async {
                                    val r = runCatching {
                                        delegate.executeTask(session, task) { delta ->
                                            streamBus.tryEmit(
                                                GenerationStreamEvent.AgentOutputDelta(
                                                    sessionId = session.sessionId,
                                                    agent = task.assignedAgent,
                                                    taskId = task.id,
                                                    filePath = task.targetPath,
                                                    deltaText = delta
                                                )
                                            )
                                        }
                                    }
                                    task to r
                                }
                            }.awaitAll()
                        }
                    } finally {
                        nonValidationReady.forEach { fileLocks.remove(it.targetPath.lowercase()) }
                    }

                    // Process outcomes & policy approvals
                    val mutableTasks = session.tasks.associateBy { it.id }.toMutableMap()
                    val extraTasks = mutableListOf<GenerationTask>()
                    val newFileOps = mutableListOf<FileOperationRecord>()
                    val newPendingApprovals = mutableListOf<PendingApprovalRequest>()
                    val newRetryCounters = session.retryCounters.toMutableMap()
                    var addedTokens = 0L
                    var newRepairs = session.repairCount
                    var backoffToAwait = 0L
                    var existingOnDisk = if (session.projectId.isNotBlank()) {
                        storage.listSourcePaths(session.projectId).map { it.trim().trimStart('/') }.toSet()
                    } else emptySet()

                    pauseBarrier()
                    transition(ExecutionState.APPLYING_CHANGES, "Verifying policies & applying generated changes", AgentRole.VALIDATOR)

                    for ((task, res) in results) {
                        res.onSuccess { out ->
                            addedTokens += out.tokensUsed
                            var blockedByPolicy: PendingApprovalRequest? = null
                            var deniedReason: String? = null

                            for (mut in out.mutations) {
                                val existsNow = mut.path.trim().trimStart('/') in existingOnDisk
                                when (
                                    val decision = GenerationPolicyEngine.evaluateFileWrite(
                                        session = session,
                                        relativePath = mut.path,
                                        newContent = mut.content,
                                        fileAlreadyExistsOnDisk = existsNow,
                                        agentRole = task.assignedAgent,
                                        taskId = task.id
                                    )
                                ) {
                                    is PolicyDecision.Allowed -> {
                                        if (session.projectId.isNotBlank()) {
                                            val outcome = storage.writeFile(session.projectId, mut.path, mut.content, saveHistorySnapshot = true)
                                            existingOnDisk = existingOnDisk + mut.path.trim().trimStart('/')
                                            val opType = when {
                                                mut.isPatch -> "PATCH"
                                                outcome.created -> "CREATE"
                                                else -> "MODIFY"
                                            }
                                            newFileOps.add(
                                                FileOperationRecord(
                                                    operation = opType,
                                                    path = mut.path,
                                                    taskId = task.id,
                                                    agentRole = task.assignedAgent,
                                                    authorized = true,
                                                    charsDelta = outcome.charsWritten
                                                )
                                            )
                                            streamBus.emit(GenerationStreamEvent.FileMutation(session.sessionId, opType, mut.path, task.assignedAgent))
                                            if (task.kind == TaskKind.REPAIR) {
                                                newRepairs++
                                                streamBus.emit(GenerationStreamEvent.RepairApplied(session.sessionId, mut.path, task.title))
                                            }
                                            repository?.logAudit(session.projectId, opType.lowercase(), mut.path, "Continuous task ${task.id}", "OK")
                                        }
                                    }
                                    is PolicyDecision.NeedsApproval -> {
                                        blockedByPolicy = decision.request
                                        newFileOps.add(
                                            FileOperationRecord(
                                                operation = "PROTECTED_BLOCKED",
                                                path = mut.path,
                                                taskId = task.id,
                                                agentRole = task.assignedAgent,
                                                authorized = false
                                            )
                                        )
                                        break
                                    }
                                    is PolicyDecision.Denied -> {
                                        deniedReason = decision.reason
                                        break
                                    }
                                }
                            }

                            if (blockedByPolicy == null && deniedReason == null) {
                                for (delPath in out.deletedPaths) {
                                    when (
                                        val decision = GenerationPolicyEngine.evaluateFileDelete(
                                            session = session,
                                            relativePath = delPath,
                                            agentRole = task.assignedAgent,
                                            taskId = task.id
                                        )
                                    ) {
                                        is PolicyDecision.Allowed -> {
                                            if (session.projectId.isNotBlank() && storage.deletePath(session.projectId, delPath)) {
                                                newFileOps.add(
                                                    FileOperationRecord(
                                                        operation = "DELETE",
                                                        path = delPath,
                                                        taskId = task.id,
                                                        agentRole = task.assignedAgent,
                                                        authorized = true
                                                    )
                                                )
                                                streamBus.emit(GenerationStreamEvent.FileMutation(session.sessionId, "DELETE", delPath, task.assignedAgent))
                                            }
                                        }
                                        is PolicyDecision.NeedsApproval -> {
                                            blockedByPolicy = decision.request
                                            break
                                        }
                                        is PolicyDecision.Denied -> {
                                            deniedReason = decision.reason
                                            break
                                        }
                                    }
                                }
                            }

                            when {
                                blockedByPolicy != null -> {
                                    newPendingApprovals.add(blockedByPolicy)
                                    mutableTasks[task.id] = task.copy(
                                        status = TaskStatus.WAITING_APPROVAL,
                                        lastError = blockedByPolicy.description,
                                        updatedAt = System.currentTimeMillis()
                                    )
                                }
                                deniedReason != null -> {
                                    mutableTasks[task.id] = task.copy(
                                        status = TaskStatus.FAILED,
                                        lastError = deniedReason,
                                        updatedAt = System.currentTimeMillis()
                                    )
                                }
                                else -> {
                                    val doneTask = task.copy(
                                        status = TaskStatus.COMPLETED,
                                        lastError = null,
                                        artifactSummary = out.artifactSummary.ifBlank { task.title },
                                        updatedAt = System.currentTimeMillis()
                                    )
                                    mutableTasks[task.id] = doneTask
                                    streamBus.emit(GenerationStreamEvent.TaskCompleted(session.sessionId, doneTask))
                                    // If a repair task successfully patched a file, mark any waiting retried sibling for that same file as recovered
                                    if (task.kind == TaskKind.REPAIR && out.mutations.isNotEmpty()) {
                                        val repairedPaths = out.mutations.map { it.path.replace('\\', '/').trim().trimStart('/').lowercase() }.toSet()
                                        mutableTasks.values
                                            .filter { sibling ->
                                                sibling.id != task.id &&
                                                    sibling.status == TaskStatus.PENDING &&
                                                    sibling.retryCount > 0 &&
                                                    task.id in sibling.dependsOn &&
                                                    sibling.targetPath.replace('\\', '/').trim().trimStart('/').lowercase() in repairedPaths
                                            }
                                            .forEach { sibling ->
                                                val recoveredSibling = sibling.copy(
                                                    status = TaskStatus.COMPLETED,
                                                    lastError = null,
                                                    artifactSummary = "Recovered by ${task.id}",
                                                    updatedAt = System.currentTimeMillis()
                                                )
                                                mutableTasks[sibling.id] = recoveredSibling
                                                streamBus.emit(GenerationStreamEvent.TaskCompleted(session.sessionId, recoveredSibling))
                                            }
                                    }
                                }
                            }
                        }.onFailure { err ->
                            if (err is CancellationException) throw err
                            val errMsg = err.message ?: "Task execution error"
                            monitor.recordFailureSignature("${task.id}:$errMsg")
                            val action = GenerationRecovery.planRecovery(session, task, errMsg, session.validationResults)
                            val cat = when (action) {
                                is RecoveryAction.RetryWithBackoff -> action.category
                                is RecoveryAction.IsolatePermanentFailure -> action.category
                            }
                            streamBus.emit(GenerationStreamEvent.TaskFailed(session.sessionId, task, errMsg, cat))
                            when (action) {
                                is RecoveryAction.RetryWithBackoff -> {
                                    newRetryCounters[task.id] = action.task.retryCount
                                    val repairTask = action.repairTask
                                    mutableTasks[task.id] = if (repairTask != null) {
                                        action.task.copy(dependsOn = (action.task.dependsOn + repairTask.id).distinct())
                                    } else {
                                        action.task
                                    }
                                    repairTask?.let { rt ->
                                        if (mutableTasks.values.none { it.id == rt.id }) {
                                            extraTasks.add(rt)
                                        }
                                    }
                                    backoffToAwait = maxOf(backoffToAwait, action.backoffMs)
                                }
                                is RecoveryAction.IsolatePermanentFailure -> {
                                    mutableTasks[task.id] = action.failedTask
                                }
                            }
                        }
                    }

                    val combinedTasks = GenerationScheduler.propagateBlockedTasks(
                        mutableTasks.values.toList() + extraTasks
                    )
                    val completedCount = combinedTasks.count { it.status == TaskStatus.COMPLETED }
                    val pct = if (combinedTasks.isEmpty()) 0 else ((completedCount * 85) / combinedTasks.size).coerceIn(5, 90)
                    val nextIteration = session.iterationCount + 1

                    publishAndCheckpoint(
                        session.copy(
                            tasks = combinedTasks,
                            fileOperationHistory = (session.fileOperationHistory + newFileOps).takeLast(200),
                            pendingApprovals = session.pendingApprovals + newPendingApprovals,
                            retryCounters = newRetryCounters,
                            totalTokensUsed = session.totalTokensUsed + addedTokens,
                            repairCount = newRepairs,
                            iterationCount = nextIteration,
                            progressPercent = pct
                        ),
                        saveCheckpoint = true
                    )

                    if (newPendingApprovals.isNotEmpty()) {
                        newPendingApprovals.forEach {
                            streamBus.emit(GenerationStreamEvent.ApprovalRequired(session.sessionId, it))
                        }
                        val waiting = transition(
                            ExecutionState.WAITING_FOR_APPROVAL,
                            "Authorization required: ${newPendingApprovals.first().description}",
                            AgentRole.VALIDATOR
                        )
                        return publishAndCheckpoint(
                            waiting.copy(previousStateBeforeApproval = ExecutionState.GENERATING),
                            saveCheckpoint = true
                        )
                    }

                    if (backoffToAwait > 0) {
                        transition(ExecutionState.RECOVERING, "Applying backoff (${backoffToAwait}ms) before retry", AgentRole.REPAIRER)
                        delay(backoffToAwait)
                    }
                    continue
                }

                // No non-validation source tasks left in ready queue — check if validation/testing stage should run!
                val pendingNonValidation = session.tasks.any {
                    it.kind != TaskKind.VALIDATION && (it.status == TaskStatus.PENDING || it.status == TaskStatus.WAITING_APPROVAL)
                }
                if (!pendingNonValidation) {
                    pauseBarrier()
                    transition(ExecutionState.VALIDATING, "Validating workspace, dependencies & cross-file imports", AgentRole.VALIDATOR)
                    transition(ExecutionState.INTEGRATING, "Running integration checks & endpoint/env sync", AgentRole.INTEGRATOR)
                    transition(ExecutionState.TESTING, "Executing automated test & build checks", AgentRole.TESTER)

                    val valOut = delegate.runValidationAndTests(session)
                    val errCount = valOut.diagnostics.count { it.severity == DiagnosticSeverity.ERROR }
                    val warnCount = valOut.diagnostics.count { it.severity == DiagnosticSeverity.WARNING }
                    streamBus.emit(
                        GenerationStreamEvent.ValidationResultEvent(
                            session.sessionId, errCount, warnCount, valOut.testSummary
                        )
                    )
                    streamBus.emit(
                        GenerationStreamEvent.TestExecutionEvent(
                            session.sessionId, valOut.testsPassed, valOut.testSummary
                        )
                    )

                    val fw = FrameworkType.fromId(session.frameworkId)
                    val hasRepairFailures = errCount > 0 || (valOut.testsExecuted && !valOut.testsPassed)
                    val hasMissingTestsGap = !hasRepairFailures &&
                        !valOut.testsExecuted &&
                        fw != FrameworkType.VANILLA_WEB &&
                        session.tasks.none { it.kind == TaskKind.TEST && (it.status == TaskStatus.FAILED || it.status == TaskStatus.BLOCKED) } &&
                        !session.retryCounters.containsKey("__missing_test_synthesized__")
                    val repairAttempt = session.retryCounters["__validation_repair__"] ?: 0
                    val updatedTasksAfterVal = session.tasks.map { t ->
                        if (t.kind == TaskKind.VALIDATION && !hasRepairFailures && !hasMissingTestsGap) {
                            t.copy(status = TaskStatus.COMPLETED, artifactSummary = valOut.testSummary)
                        } else t
                    }

                    val interim = session.copy(
                        tasks = updatedTasksAfterVal,
                        validationResults = valOut.diagnostics,
                        testsExecuted = valOut.testsExecuted,
                        testsPassed = valOut.testsPassed,
                        buildSucceeded = valOut.buildPassed,
                        integrationPassed = valOut.integrationPassed
                    )

                    if (hasRepairFailures && repairAttempt < session.limits.maxRetryCount) {
                        val nextAttempt = repairAttempt + 1
                        val sig = "val:$errCount:${valOut.diagnostics.firstOrNull()?.filePath}:${valOut.diagnostics.firstOrNull()?.message}"
                        monitor.recordFailureSignature(sig)
                        val repairTasks = GenerationRecovery.synthesizeDiagnosticRepairTasks(
                            diagnostics = valOut.diagnostics,
                            iteration = nextAttempt,
                            maxRetries = session.limits.maxRetryCount,
                            maxTasksPerWave = session.limits.maxConcurrency.coerceIn(1, 3)
                        ).ifEmpty {
                            listOf(
                                GenerationTask(
                                    id = "task_test_repair_$nextAttempt",
                                    title = "Repair test/integration failure",
                                    targetPath = session.tasks.lastOrNull { it.kind == TaskKind.TEST }?.targetPath ?: "__workspace_repair__",
                                    purpose = "Fix failing tests or integration issues: ${valOut.testSummary}",
                                    kind = TaskKind.REPAIR,
                                    dependsOn = emptyList(),
                                    priority = 98,
                                    mode = ExecutionMode.RECOVERY,
                                    assignedAgent = AgentRole.REPAIRER,
                                    lastError = valOut.testSummary
                                )
                            )
                        }
                        val waveDesc = if (repairTasks.size == 1) repairTasks.first().title else "${repairTasks.size} parallel repair tasks"
                        transition(ExecutionState.REPAIRING, "Scheduling minimal repair wave: $waveDesc", AgentRole.REPAIRER, repairTasks.first().id)
                        val backoff = GenerationRecovery.computeBackoffMs(nextAttempt)
                        if (backoff > 0) delay(backoff)
                        publishAndCheckpoint(
                            interim.copy(
                                tasks = interim.tasks + repairTasks,
                                retryCounters = interim.retryCounters + ("__validation_repair__" to nextAttempt),
                                progressPercent = 82
                            ),
                            saveCheckpoint = true
                        )
                        continue
                    }

                    if (hasMissingTestsGap && repairAttempt < session.limits.maxRetryCount) {
                        val nextAttempt = repairAttempt + 1
                        val testTask = GenerationRecovery.synthesizeMissingTestTask(
                            framework = fw,
                            iteration = nextAttempt,
                            maxRetries = session.limits.maxRetryCount
                        )
                        transition(ExecutionState.PLANNING, "Synthesizing missing test suite: ${testTask.targetPath}", AgentRole.TESTER, testTask.id)
                        publishAndCheckpoint(
                            interim.copy(
                                tasks = interim.tasks + testTask,
                                retryCounters = interim.retryCounters +
                                    ("__validation_repair__" to nextAttempt) +
                                    ("__missing_test_synthesized__" to 1),
                                progressPercent = 84
                            ),
                            saveCheckpoint = true
                        )
                        continue
                    }

                    // Mark validation task completed or failed based on actual verification
                    val finalizedTasks = interim.tasks.map { t ->
                        if (t.kind == TaskKind.VALIDATION) {
                            if (hasRepairFailures) {
                                t.copy(status = TaskStatus.FAILED, lastError = valOut.testSummary)
                            } else {
                                t.copy(status = TaskStatus.COMPLETED, artifactSummary = valOut.testSummary)
                            }
                        } else t
                    }
                    val evaluatedSession = interim.copy(tasks = finalizedTasks)
                    val eval = GenerationCompletionDetector.evaluate(
                        session = evaluatedSession,
                        storage = storage,
                        diagnostics = valOut.diagnostics,
                        framework = fw,
                        hasTestRunnerResult = valOut.testsExecuted,
                        testRunnerPassed = valOut.testsPassed,
                        buildSucceeded = valOut.buildPassed,
                        integrationPassed = valOut.integrationPassed,
                        missingRequirements = valOut.missingRequirements
                    )

                    val terminalState = when (eval.classification) {
                        CompletionClassification.FULLY_COMPLETED,
                        CompletionClassification.COMPLETED_WITH_LIMITATIONS -> ExecutionState.COMPLETED
                        CompletionClassification.BLOCKED -> ExecutionState.WAITING_FOR_APPROVAL
                        CompletionClassification.PARTIALLY_COMPLETED,
                        CompletionClassification.FAILED -> ExecutionState.FAILED
                    }

                    var preFinish = evaluatedSession
                    val repo = repository
                    if (terminalState == ExecutionState.COMPLETED &&
                        repo != null &&
                        preFinish.projectId.isNotBlank() &&
                        preFinish.fileOperationHistory.any { it.authorized }
                    ) {
                        runCatching {
                            val commit = repo.commitProject(
                                projectId = preFinish.projectId,
                                message = "Continuous Pro Build: ${preFinish.projectName.ifBlank { preFinish.projectId }} (${eval.classification.label})"
                            )
                            preFinish = preFinish.copy(
                                executionHistory = (
                                    preFinish.executionHistory + ExecutionHistoryEntry(
                                        state = ExecutionState.COMPLETED,
                                        agentRole = AgentRole.REVIEWER,
                                        message = "Git snapshot committed: ${commit.id.take(8)} (${commit.filesChangedCount} change(s))"
                                    )
                                    ).takeLast(120)
                            )
                        }
                    }

                    session = preFinish
                    val finished = transition(terminalState, eval.classification.label, AgentRole.REVIEWER)
                    val saved = publishAndCheckpoint(
                        finished.copy(
                            completionEvaluation = eval,
                            progressPercent = if (terminalState == ExecutionState.COMPLETED) 100 else eval.completionPercent,
                            stopReason = if (terminalState == ExecutionState.FAILED) eval.incompleteReasons.firstOrNull() else null
                        ),
                        saveCheckpoint = true
                    )
                    saveCompletionReportIfPresent(saved, eval)
                    streamBus.emit(GenerationStreamEvent.SessionFinished(saved.sessionId, saved.state, eval))
                    return saved
                } else {
                    // Remaining tasks are blocked by failed dependencies -> evaluate & finish truthfully
                    val fw = FrameworkType.fromId(session.frameworkId)
                    val eval = GenerationCompletionDetector.evaluate(session, storage, session.validationResults, fw)
                    val finished = transition(ExecutionState.FAILED, "Blocked on failed dependencies", AgentRole.REVIEWER)
                    val saved = publishAndCheckpoint(
                        finished.copy(
                            completionEvaluation = eval,
                            progressPercent = eval.completionPercent,
                            stopReason = eval.incompleteReasons.firstOrNull() ?: "Blocked on failed dependency"
                        ),
                        saveCheckpoint = true
                    )
                    saveCompletionReportIfPresent(saved, eval)
                    streamBus.emit(GenerationStreamEvent.SessionFinished(saved.sessionId, saved.state, eval))
                    return saved
                }
            }
        } catch (ce: CancellationException) {
            val cancelled = if (ExecutionStateMachine.canTransition(session.state, ExecutionState.CANCELLED)) {
                session.copy(state = ExecutionState.CANCELLED, currentOperation = "Cancelled by user")
            } else session.copy(state = ExecutionState.CANCELLED, currentOperation = "Cancelled by user")
            publishAndCheckpoint(cancelled, saveCheckpoint = true)
            streamBus.tryEmit(GenerationStreamEvent.SessionFinished(cancelled.sessionId, cancelled.state, cancelled.completionEvaluation))
            throw ce
        } catch (e: Exception) {
            val errMsg = e.localizedMessage ?: "Continuous execution failed"
            val fw = FrameworkType.fromId(session.frameworkId)
            val failed = transition(ExecutionState.FAILED, errMsg, AgentRole.REVIEWER)
            val eval = GenerationCompletionDetector.evaluate(failed, storage, failed.validationResults, fw)
            val saved = publishAndCheckpoint(
                failed.copy(stopReason = errMsg, completionEvaluation = eval),
                saveCheckpoint = true
            )
            saveCompletionReportIfPresent(saved, eval)
            streamBus.emit(GenerationStreamEvent.SessionFinished(saved.sessionId, saved.state, eval))
            return saved
        }
    }
}
