package com.example.core.agent

import android.graphics.Bitmap
import android.util.Log
import com.example.core.ai.AiChatTurn
import com.example.core.ai.AiRequest
import com.example.core.ai.AiStreamEvent
import com.example.core.ai.UnifiedAiEngine
import com.example.core.common.AiProviderType
import com.example.core.common.BuildDiagnostic
import com.example.core.common.BuildProgressState
import com.example.core.common.DevelopmentPhase
import com.example.core.common.DiagnosticSeverity
import com.example.core.common.FrameworkType
import com.example.core.common.GenerationStatus
import com.example.core.common.PhaseState
import com.example.core.common.ResourceProfile
import com.example.core.database.ApiEndpointEntity
import com.example.core.database.EnvVariableEntity
import com.example.core.database.ProjectEntity
import com.example.core.database.StudioRepository
import com.example.core.storage.ProjectBlueprintParser
import com.example.core.storage.ProjectIndexer
import com.example.core.storage.StaticAnalyzer
import com.example.core.storage.WorkspaceStorage
import com.valdevra.sdk.Valdevra
import com.valdevra.sdk.artifacts.ArtifactKind
import com.valdevra.sdk.codegen.CompactRepairIssue
import com.valdevra.sdk.codegen.GenerationTier
import com.valdevra.sdk.core.ValdevraResult
import com.valdevra.sdk.hooks.LifecycleEventType
import com.valdevra.sdk.memory.MemoryScope
import com.valdevra.sdk.patch.PatchRequest
import com.valdevra.sdk.session.ValdevraSessionStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

private const val TAG = "AutonomousBuilder"

data class PlannedFileSpec(
    val path: String,
    val purpose: String,
    val category: String // config, core, api, ui, test
)

data class GenerationPlan(
    val projectName: String,
    val description: String,
    val framework: FrameworkType,
    val dependencies: List<String>,
    val files: List<PlannedFileSpec>
)

internal data class OrderedPlanBatches(
    val config: List<PlannedFileSpec>,
    val core: List<PlannedFileSpec>,
    val api: List<PlannedFileSpec>,
    val ui: List<PlannedFileSpec>,
    val test: List<PlannedFileSpec>
)

internal data class MutationApplySummary(
    val filesWritten: List<String>,
    val filesPatched: Int,
    val filesPatchedPaths: List<String>,
    val filesDeleted: List<String>
) {
    val hasAnyMutation: Boolean get() = filesWritten.isNotEmpty() || filesPatched > 0 || filesDeleted.isNotEmpty()
}

class AutonomousBuilderEngine(
    private val aiEngine: UnifiedAiEngine,
    private val repository: StudioRepository,
    private val storage: WorkspaceStorage,
    private val indexer: ProjectIndexer,
    private val analyzer: StaticAnalyzer,
    private val blueprintParser: ProjectBlueprintParser = ProjectBlueprintParser(storage),
    private val valdevra: Valdevra? = null
) {
    private class SessionController(
        val progress: MutableStateFlow<BuildProgressState> = MutableStateFlow(BuildProgressState()),
        val isPaused: MutableStateFlow<Boolean> = MutableStateFlow(false)
    )

    private val sessions = ConcurrentHashMap<String, SessionController>()
    private val projectAliases = ConcurrentHashMap<String, String>()

    @Volatile
    private var lastActiveSessionKey: String = "default"

    private val _sessionsProgress = MutableStateFlow<Map<String, BuildProgressState>>(emptyMap())
    val sessionsProgress: StateFlow<Map<String, BuildProgressState>> = _sessionsProgress.asStateFlow()

    private val _progress = MutableStateFlow(BuildProgressState())
    val progress: StateFlow<BuildProgressState> = _progress.asStateFlow()

    private fun controllerFor(sessionKey: String): SessionController =
        sessions.getOrPut(sessionKey) { SessionController() }

    private fun updateSession(sessionKey: String, transform: (BuildProgressState) -> BuildProgressState) {
        val ctrl = controllerFor(sessionKey)
        ctrl.progress.update(transform)
        val snapshot = ctrl.progress.value
        _sessionsProgress.update { current ->
            val mutable = current.toMutableMap()
            mutable[sessionKey] = snapshot
            if (snapshot.projectId.isNotBlank()) {
                mutable[snapshot.projectId] = snapshot
            }
            mutable
        }
        if (lastActiveSessionKey == sessionKey) {
            _progress.value = snapshot
        }
    }

    fun progressForKey(key: String?): BuildProgressState {
        if (key.isNullOrBlank()) return BuildProgressState()
        val resolvedKey = projectAliases[key] ?: key
        return _sessionsProgress.value[resolvedKey]
            ?: _sessionsProgress.value[key]
            ?: BuildProgressState()
    }

    fun resolveSessionKeyFor(projectId: String?, conversationId: String): String =
        if (!projectId.isNullOrBlank()) projectAliases[projectId] ?: projectId else conversationId

    fun clearSession(sessionKey: String) {
        sessions.remove(sessionKey)
        _sessionsProgress.update { it - sessionKey }
    }

    fun pause(sessionKey: String = lastActiveSessionKey) {
        val key = projectAliases[sessionKey] ?: sessionKey
        val ctrl = sessions[key] ?: return
        ctrl.isPaused.value = true
        updateSession(key) {
            if (it.status == GenerationStatus.RUNNING) {
                it.copy(
                    status = GenerationStatus.PAUSED,
                    currentOperation = "Generation paused by user",
                    logs = it.logs + "[PAUSED] Waiting for resume..."
                )
            } else it
        }
    }

    fun resume(sessionKey: String = lastActiveSessionKey) {
        val key = projectAliases[sessionKey] ?: sessionKey
        val ctrl = sessions[key] ?: return
        ctrl.isPaused.value = false
        updateSession(key) {
            if (it.status == GenerationStatus.PAUSED) {
                it.copy(
                    status = GenerationStatus.RUNNING,
                    logs = it.logs + "[RESUMED] Continuing build..."
                )
            } else it
        }
    }

    fun markCancelled(sessionKey: String = lastActiveSessionKey) {
        val key = projectAliases[sessionKey] ?: sessionKey
        val ctrl = sessions[key] ?: return
        ctrl.isPaused.value = false
        updateSession(key) {
            it.copy(
                status = GenerationStatus.CANCELLED,
                currentOperation = "Generation cancelled",
                buildStatusText = "Cancelled",
                logs = it.logs + "[CANCELLED] Operation stopped by user."
            )
        }
    }

    private suspend fun awaitIfPaused(sessionKey: String) {
        val ctrl = controllerFor(sessionKey)
        while (ctrl.isPaused.value) {
            delay(200L)
        }
    }

    private fun updatePhase(sessionKey: String, phaseId: String, state: PhaseState, currentOperation: String) {
        updateSession(sessionKey) { current ->
            val updatedPhases = current.phases.map { p ->
                if (p.id == phaseId) p.copy(status = state) else p
            }
            val earned = updatedPhases.sumOf { p ->
                when (p.status) {
                    PhaseState.COMPLETED -> p.weight
                    PhaseState.IN_PROGRESS -> p.weight / 2
                    else -> 0
                }
            }
            current.copy(
                phases = updatedPhases,
                progressPercent = earned.coerceIn(0, 100),
                currentOperation = currentOperation
            )
        }
    }

    private fun appendLog(sessionKey: String, line: String) {
        updateSession(sessionKey) { current ->
            current.copy(logs = (current.logs + line).takeLast(120))
        }
    }

    private suspend fun recordWrittenFile(
        sessionKey: String,
        projectId: String,
        path: String,
        content: String
    ) {
        val outcome = storage.writeFile(projectId, path, content, saveHistorySnapshot = true)
        val total = storage.listSourcePaths(projectId).size
        updateSession(sessionKey) { curr ->
            val updatedPaths = (curr.generatedFilePaths + path).distinct()
            curr.copy(
                filesCreated = curr.filesCreated + if (outcome.created) 1 else 0,
                filesModified = curr.filesModified + if (!outcome.created) 1 else 0,
                totalFiles = total,
                charactersWritten = curr.charactersWritten + outcome.charsWritten,
                wordsWritten = curr.wordsWritten + outcome.wordsWritten,
                currentFile = path,
                generatedFilePaths = updatedPaths
            )
        }
        repository.logAudit(
            projectId = projectId,
            action = if (outcome.created) "create_file" else "update_file",
            targetPath = path,
            detail = "${outcome.charsWritten} chars written",
            status = "OK"
        )
    }

    private suspend fun recordDeletedFile(
        sessionKey: String,
        projectId: String,
        path: String
    ) {
        val deleted = runCatching { storage.deletePath(projectId, path) }.getOrDefault(false)
        if (!deleted) return
        val total = storage.listSourcePaths(projectId).size
        updateSession(sessionKey) { curr ->
            curr.copy(
                filesDeleted = curr.filesDeleted + 1,
                totalFiles = total,
                generatedFilePaths = curr.generatedFilePaths.filterNot { it == path }
            )
        }
        repository.logAudit(
            projectId = projectId,
            action = "delete_file",
            targetPath = path,
            detail = "Deleted obsolete file during refactor",
            status = "OK"
        )
        appendLog(sessionKey, "[DELETE] Removed $path")
    }

    private suspend fun applyResponseMutations(
        sessionKey: String,
        projectId: String,
        rawResponse: String,
        fallbackTargetPath: String? = null,
        onFileWritten: (String, String) -> Unit = { _, _ -> }
    ): MutationApplySummary {
        val parsedFiles = ProjectScaffolder.parseFileBlocks(rawResponse).ifEmpty {
            valdevra?.codegen?.recoverMultipleFiles(rawResponse, fallbackTargetPath = null).orEmpty()
        }.ifEmpty {
            if (!fallbackTargetPath.isNullOrBlank()) {
                valdevra?.codegen?.recoverMultipleFiles(rawResponse, fallbackTargetPath = fallbackTargetPath).orEmpty()
            } else emptyList()
        }
        val parsedPatches = ProjectScaffolder.parsePatchBlocks(rawResponse)
        val parsedDeletes = ProjectScaffolder.parseDeletePaths(rawResponse)
        val written = mutableListOf<String>()
        var patched = 0
        val patchedPaths = mutableListOf<String>()
        val deleted = mutableListOf<String>()
        var repairsInBatch = 0

        for ((path, rawBody) in parsedFiles) {
            awaitIfPaused(sessionKey)
            val pathCheck = valdevra?.safePatchEngine?.validatePath(path)
            if (pathCheck is ValdevraResult.Failure) {
                appendLog(sessionKey, "[BLOCKED] ${pathCheck.message}")
                continue
            }
            val repairOutcome = valdevra?.autoRepairFileContent(path, rawBody)
            val body = repairOutcome?.content?.takeIf { it.isNotBlank() } ?: rawBody
            if (repairOutcome != null && repairOutcome.wasRepaired) {
                repairsInBatch++
                appendLog(sessionKey, "[SDK-REPAIR] $path (${repairOutcome.appliedFixes.joinToString(", ")})")
            }
            recordWrittenFile(sessionKey, projectId, path, body)
            valdevra?.artifactRegistry?.registerContent(
                projectId = projectId,
                path = path,
                kind = if (path.contains("/test/", ignoreCase = true) || path.endsWith("Test.kt", true)) {
                    ArtifactKind.TEST
                } else {
                    ArtifactKind.SOURCE
                },
                content = body,
                origin = "AutonomousBuilderEngine",
                summary = if (repairOutcome?.wasRepaired == true) "Auto-repaired (${repairOutcome.appliedFixes.joinToString()})" else "Generated"
            )
            onFileWritten(path, body)
            written.add(path)
            appendLog(sessionKey, "[WRITE] Updated $path (${body.length} chars)")
        }
        for ((patchPath, hunks) in parsedPatches.groupBy { it.path }) {
            awaitIfPaused(sessionKey)
            val pathCheck = valdevra?.safePatchEngine?.validatePath(patchPath)
            if (pathCheck is ValdevraResult.Failure) {
                appendLog(sessionKey, "[BLOCKED] ${pathCheck.message}")
                continue
            }
            val existing = storage.readFile(projectId, patchPath, maxChars = 250_000)
            if (existing.isNotBlank()) {
                val (updated, applied) = ProjectScaffolder.applyPatchHunks(existing, hunks)
                if (applied > 0 && updated != existing) {
                    val sanitizedRaw = ProCodeQualityValidator.sanitizeGeneratedFile(patchPath, updated)
                    val repairOutcome = valdevra?.autoRepairFileContent(patchPath, sanitizedRaw)
                    val sanitized = repairOutcome?.content?.takeIf { it.isNotBlank() } ?: sanitizedRaw
                    if (repairOutcome != null && repairOutcome.wasRepaired) repairsInBatch++
                    valdevra?.safePatchEngine?.applyPatch(
                        PatchRequest(
                            relativePath = patchPath,
                            originalContent = existing,
                            targetSnippet = existing,
                            replacementSnippet = sanitized,
                            description = "AIBuilder Pro patch ($applied hunk(s))"
                        )
                    )
                    recordWrittenFile(sessionKey, projectId, patchPath, sanitized)
                    onFileWritten(patchPath, sanitized)
                    patched++
                    patchedPaths.add(patchPath)
                    appendLog(sessionKey, "[PATCH] Patched $patchPath ($applied hunk(s))")
                }
            }
        }
        for (delPath in parsedDeletes) {
            awaitIfPaused(sessionKey)
            val pathCheck = valdevra?.safePatchEngine?.validatePath(delPath)
            if (pathCheck is ValdevraResult.Failure) {
                appendLog(sessionKey, "[BLOCKED] ${pathCheck.message}")
                continue
            }
            recordDeletedFile(sessionKey, projectId, delPath)
            deleted.add(delPath)
        }
        if (repairsInBatch > 0) {
            updateSession(sessionKey) { it.copy(autoRepairsCount = it.autoRepairsCount + repairsInBatch) }
        }
        return MutationApplySummary(
            filesWritten = written,
            filesPatched = patched,
            filesPatchedPaths = patchedPaths,
            filesDeleted = deleted
        )
    }

    internal suspend fun completeAndroidSkeletonIfApplicable(
        sessionKey: String,
        project: ProjectEntity,
        framework: FrameworkType
    ): Int {
        if (framework != FrameworkType.KOTLIN_COMPOSE) return 0
        val sdk = valdevra ?: return 0
        val vcimk = aiEngine.currentVcimkSettings()
        val result = runCatching {
            sdk.completeAndroidProjectSkeleton(project.id, project.name, minSdk = vcimk.androidMinSdk)
        }.getOrNull() ?: return 0
        if (result.totalChanges > 0) {
            val total = storage.listSourcePaths(project.id).size
            updateSession(sessionKey) { curr ->
                curr.copy(
                    filesCreated = curr.filesCreated + result.addedPaths.size,
                    filesModified = curr.filesModified + result.updatedPaths.size,
                    totalFiles = total,
                    skeletonFilesCount = curr.skeletonFilesCount + result.totalChanges,
                    generatedFilePaths = (curr.generatedFilePaths + result.addedPaths + result.updatedPaths).distinct()
                )
            }
            appendLog(
                sessionKey,
                "[VALDEVRA-SKELETON] Completed ${result.addedPaths.size} missing / ${result.updatedPaths.size} updated Android Studio file(s)" +
                    if (result.inferredDependencies.isNotEmpty()) " (deps: ${result.inferredDependencies.take(5).joinToString()})" else ""
            )
        }
        return result.totalChanges
    }

    internal suspend fun runCombinedDiagnostics(
        projectId: String,
        framework: FrameworkType
    ): Pair<List<BuildDiagnostic>, ProQualityReport> {
        val staticDiags = analyzer.analyzeProject(projectId)
        val quality = ProCodeQualityValidator.auditWorkspace(
            projectId = projectId,
            framework = framework,
            storage = storage,
            existingDiagnostics = staticDiags
        )
        val combined = (staticDiags + quality.extraDiagnostics)
            .distinctBy { "${it.filePath}:${it.line}:${it.rule}:${it.message}" }
        return combined to quality
    }

    internal suspend fun applyDeterministicAutoFixes(
        sessionKey: String,
        projectId: String,
        framework: FrameworkType,
        currentDiagnostics: List<BuildDiagnostic>
    ): List<String> {
        val fixed = ProCodeQualityValidator.autoFixDeterministicIssues(
            projectId = projectId,
            framework = framework,
            storage = storage,
            existingDiagnostics = currentDiagnostics
        )
        if (fixed.isNotEmpty()) {
            val total = storage.listSourcePaths(projectId).size
            updateSession(sessionKey) { curr ->
                curr.copy(
                    filesModified = curr.filesModified + fixed.size,
                    totalFiles = total,
                    generatedFilePaths = (curr.generatedFilePaths + fixed).distinct()
                )
            }
            fixed.forEach { path ->
                repository.logAudit(projectId, "auto_fix", path, "Deterministic Pro quality auto-fix", "OK")
            }
            appendLog(sessionKey, "[AUTO-FIX] Repaired ${fixed.joinToString(", ")}")
        }
        return fixed
    }

    internal suspend fun syncProjectMetadataAndEnv(
        sessionKey: String,
        projectId: String,
        framework: FrameworkType,
        quality: ProQualityReport
    ): Pair<Int, Int> {
        // 1. Auto-populate missing keys in .env.example if referenced by source code
        if (quality.missingEnvKeysInExample.isNotEmpty()) {
            val existingEnvExample = storage.readFile(projectId, ".env.example", maxChars = 20_000)
            val updated = ProCodeQualityValidator.buildMissingEnvExampleContent(
                existingContent = existingEnvExample,
                missingKeys = quality.missingEnvKeysInExample
            )
            if (updated != existingEnvExample && updated.isNotBlank()) {
                recordWrittenFile(sessionKey, projectId, ".env.example", updated)
                appendLog(sessionKey, "[ENV] Added ${quality.missingEnvKeysInExample.size} key(s) to .env.example")
            }
        }

        // 2. Sync .env.example keys into project's EnvVariableEntity store (Development)
        var syncedEnvCount = 0
        val envText = storage.readFile(projectId, ".env.example", maxChars = 20_000)
        if (envText.isNotBlank()) {
            val parsedEnv = ProCodeQualityValidator.parseEnvKeys(envText)
            val existingVars = repository.getEnvVars(projectId).map { it.varKey }.toSet()
            for ((key, value) in parsedEnv) {
                if (key !in existingVars) {
                    val isSecretLike = "KEY" in key || "SECRET" in key || "TOKEN" in key || "PASS" in key
                    repository.upsertEnvVar(
                        EnvVariableEntity(
                            id = UUID.randomUUID().toString(),
                            projectId = projectId,
                            environment = "Development",
                            varKey = key,
                            varValue = value,
                            isSecret = isSecretLike
                        )
                    )
                    syncedEnvCount++
                }
            }
        }

        // 3. Sync discovered API routes from source into ApiEndpointEntity store for instant API Manager testing
        var syncedEndpoints = 0
        val blueprint = blueprintParser.parse(projectId, framework, diagnosticErrorCount = 0)
        if (blueprint.endpoints.isNotEmpty()) {
            val existingEndpoints = repository.observeEndpoints(projectId).first()
                .map { "${it.method.uppercase()}:${it.url}" }
                .toSet()
            for (ep in blueprint.endpoints.take(15)) {
                val method = if (ep.method == "ANY" || ep.method == "ROUTE") "GET" else ep.method.uppercase()
                val fullUrl = if (ep.path.startsWith("http")) ep.path else "{{BASE_URL}}${if (ep.path.startsWith("/")) ep.path else "/${ep.path}"}"
                if ("$method:$fullUrl" !in existingEndpoints) {
                    repository.upsertEndpoint(
                        ApiEndpointEntity(
                            id = UUID.randomUUID().toString(),
                            projectId = projectId,
                            name = "${ep.handler} ($method ${ep.path})".take(48),
                            method = method,
                            url = fullUrl,
                            environment = "Development"
                        )
                    )
                    syncedEndpoints++
                }
            }
        }
        return syncedEnvCount to syncedEndpoints
    }

    suspend fun runAutonomousCreate(
        userPrompt: String,
        attachmentContext: String,
        images: List<Bitmap>,
        provider: AiProviderType,
        modelId: String,
        profile: ResourceProfile,
        autoFallback: Boolean,
        remoteBuildUrl: String,
        loopGenerationEnabled: Boolean = false,
        maxLoopIterations: Int = 4,
        preferredFramework: FrameworkType? = null,
        dynamicFrameworkTemplatesEnabled: Boolean = true,
        sessionKey: String = "gen_${UUID.randomUUID().toString().take(8)}",
        onStreamSummary: (String) -> Unit
    ): Result<Pair<ProjectEntity, BuildProgressState>> {
        lastActiveSessionKey = sessionKey
        controllerFor(sessionKey).isPaused.value = false
        val sessionId = "gen_${UUID.randomUUID().toString().take(8)}"
        val buildStartMs = System.currentTimeMillis()
        val inferredFramework = FrameworkType.coerceToAndroid(
            preferredFramework ?: FrameworkType.inferFromPrompt(userPrompt)
        )
        val initialName = ProjectScaffolder.inferProjectName(userPrompt, inferredFramework)
        val effectiveMaxPasses = if (loopGenerationEnabled) maxLoopIterations.coerceIn(2, 10) else 1
        val execProfile = valdevra?.codegen?.profileFor(
            providerId = provider.id,
            modelId = modelId,
            isOffline = provider.isOffline,
            isLowEndDevice = profile == ResourceProfile.LOW_END,
            isProLoop = loopGenerationEnabled
        )
        val sdkSession = valdevra?.sessionManager?.startSession(
            objective = userPrompt,
            projectId = null,
            agentId = "aibuilder_autonomous"
        )
        valdevra?.eventBus?.emit(
            type = LifecycleEventType.BUILD_STARTED,
            subject = initialName,
            detail = "Framework=${inferredFramework.displayName}, Tier=${execProfile?.tier?.label ?: "Standard"}, Parallel=${execProfile?.maxParallelBatches ?: 1}"
        )

        updateSession(sessionKey) {
            BuildProgressState(
                sessionId = sessionId,
                projectName = initialName,
                currentOperation = if (loopGenerationEnabled) {
                    "Pro Loop Mode active — analyzing full requirements..."
                } else {
                    "Analyzing request & requirements..."
                },
                status = GenerationStatus.RUNNING,
                providerName = provider.displayName,
                modelName = modelId,
                frameworkName = inferredFramework.displayName,
                buildStatusText = if (loopGenerationEnabled) "Pro Loop 1/$effectiveMaxPasses" else "In Progress",
                isLoopMode = loopGenerationEnabled,
                loopPass = 1,
                maxLoopPasses = effectiveMaxPasses,
                isProEdition = loopGenerationEnabled,
                codegenTierLabel = execProfile?.tier?.label.orEmpty(),
                logs = listOf(
                    if (loopGenerationEnabled) {
                        "[PRO-LOOP] Starting autonomous Pro build (up to $effectiveMaxPasses verification passes) with ${provider.displayName} ($modelId)"
                    } else {
                        "[START] Analyzing prompt with ${provider.displayName} ($modelId)"
                    }
                )
            )
        }

        var createdProject: ProjectEntity? = null

        return try {
            // Phase 1: Analyze requirements
            updatePhase(sessionKey, "analyze", PhaseState.IN_PROGRESS, "Analyzing application type and requirements...")
            awaitIfPaused(sessionKey)

            // Phase 2: Plan architecture via real AI structured JSON output
            updatePhase(sessionKey, "analyze", PhaseState.COMPLETED, "Requirements analyzed")
            updatePhase(sessionKey, "plan", PhaseState.IN_PROGRESS, "Planning modular architecture & file manifest...")

            val fastSpec = if (execProfile != null) {
                valdevra.codegen.prepareFastPlanContext(
                    prompt = userPrompt,
                    frameworkDisplayName = inferredFramework.displayName,
                    tier = execProfile.tier
                )
            } else null
            val sdkMemory = runCatching {
                valdevra?.memoryStore?.retrieveRelevantContext(
                    query = userPrompt,
                    projectId = null,
                    maxChars = if (execProfile?.tier == GenerationTier.OFFLINE_SMALL) 350 else 800
                ).orEmpty()
            }.getOrDefault("")

            val planPrompt = buildString {
                append("User Request: ").append(userPrompt).append("\n")
                val targetFw = FrameworkType.coerceToAndroid(preferredFramework ?: inferredFramework)
                append("Platform Policy: Generate a 100% NATIVE ANDROID application ONLY (${targetFw.displayName}). Never generate web/HTML/CSS/JS, React, Flutter, React Native, Python, Node, Go, Rust, or iOS projects.\n")
                if (preferredFramework != null) {
                    append("Required Target Framework: ${targetFw.id} (${targetFw.displayName}, ${targetFw.language}). Strictly use this stack.\n")
                }
                if (fastSpec != null) {
                    append("\n").append(fastSpec.compactSpecBlock).append("\n")
                }
                if (sdkMemory.isNotBlank()) {
                    append("\nSaved SDK Preferences/Context:\n").append(sdkMemory).append("\n")
                }
                if (attachmentContext.isNotBlank()) {
                    val attLimit = if (execProfile?.tier == GenerationTier.OFFLINE_SMALL) 1_200 else 4_000
                    append("Attached Context:\n").append(attachmentContext.take(attLimit)).append("\n")
                }
                append("\n").append(ProjectScaffolder.proGuidelinesFor(inferredFramework)).append("\n")
                if (dynamicFrameworkTemplatesEnabled) {
                    append("\n")
                        .append(ProjectScaffolder.dynamicTemplateGuidanceFor(inferredFramework, userPrompt))
                        .append("\n")
                }
                if (loopGenerationEnabled) {
                    append("\n").append(ProLoopVerifier.PRO_ARCHITECTURE_DIRECTIVE).append("\n")
                }
                append("\n")
                val fileRange = if (execProfile != null) {
                    "${execProfile.minPlanFiles} to ${execProfile.maxPlanFiles}"
                } else when {
                    provider.isOffline || profile == ResourceProfile.LOW_END -> "4 to 7"
                    loopGenerationEnabled -> "8 to 14"
                    else -> "6 to 10"
                }
                append(
                    """
                    Return ONLY a valid JSON object (no markdown fences) with this exact schema:
                    {
                      "projectName": "Short Clean Name",
                      "description": "One-sentence technical description",
                      "frameworkId": "${if (preferredFramework != null) FrameworkType.coerceToAndroid(preferredFramework).id else "one of: kotlin_compose, android_java"}",
                      "dependencies": ["dep1", "dep2"],
                      "files": [
                        {"path": "relative/path.ext", "purpose": "short purpose", "category": "config|core|api|ui|test"}
                      ]
                    }
                    Plan $fileRange essential, cohesive, production-grade native Android files (Gradle build config, AndroidManifest.xml, theme/UI screens in Jetpack Compose, ViewModel/state, data/repository layer, automated JUnit tests, README.md).
                    """.trimIndent()
                )
            }

            val planResponse = collectAiResponse(
                sessionKey = sessionKey,
                provider = provider,
                request = AiRequest(
                    prompt = planPrompt,
                    systemInstruction = if (loopGenerationEnabled) {
                        "You are a principal native Android architect building a commercial Pro Android application (Kotlin + Jetpack Compose by default). Never plan web, Flutter, React Native, Python, Node, or iOS projects. Output strictly valid JSON."
                    } else {
                        "You are a principal native Android architect building native Android applications (Kotlin + Jetpack Compose by default). Never plan web, Flutter, React Native, Python, Node, or iOS projects. Output strictly valid JSON."
                    },
                    modelId = modelId,
                    images = images,
                    jsonMode = true,
                    temperature = execProfile?.planTemperature ?: 0.15,
                    maxTokens = execProfile?.planMaxTokens ?: if (provider.isOffline) 1024 else 4096,
                    freshContext = execProfile?.useFreshOfflineContext ?: provider.isOffline,
                    taskTag = "autonomous_plan"
                ),
                profile = profile,
                autoFallback = autoFallback,
                respectRequestParams = execProfile != null
            )

            val plan = parseGenerationPlan(planResponse, initialName, inferredFramework)
            updatePhase(sessionKey, "plan", PhaseState.COMPLETED, "Planned ${plan.files.size} files for ${plan.framework.displayName}")
            appendLog(sessionKey, "[PLAN] ${plan.projectName} (${plan.framework.displayName}) — ${plan.files.size} planned files")
            if (execProfile != null) {
                appendLog(
                    sessionKey,
                    "[VALDEVRA-SDK] Tier: ${execProfile.tier.label} · batch=${execProfile.batchSize} · parallel=${execProfile.maxParallelBatches}x"
                )
            }
            if (dynamicFrameworkTemplatesEnabled) {
                appendLog(sessionKey, "[TEMPLATE] Applying non-limiting dynamic template hints for ${plan.framework.displayName}")
            }

            // Phase 3: Create workspace & directory structure
            updatePhase(sessionKey, "structure", PhaseState.IN_PROGRESS, "Creating isolated workspace directories...")
            awaitIfPaused(sessionKey)
            val project = repository.createProject(
                name = plan.projectName,
                description = plan.description,
                framework = plan.framework
            )
            createdProject = project
            projectAliases[project.id] = sessionKey
            repository.initGit(project.id)
            savePlanMeta(project.id, userPrompt, plan)

            updateSession(sessionKey) {
                it.copy(
                    projectId = project.id,
                    projectName = project.name,
                    frameworkName = plan.framework.displayName,
                    estimatedRemainingOps = plan.files.size + 3
                )
            }

            ProjectScaffolder.defaultDirectories(plan.framework).forEach { dir ->
                storage.createFolder(project.id, dir)
            }
            if (plan.files.none { it.path == ".gitignore" }) {
                recordWrittenFile(sessionKey, project.id, ".gitignore", ProjectScaffolder.defaultGitIgnore(plan.framework))
            }
            val (ciPath, ciContent) = ProjectScaffolder.ciWorkflowFile(plan.framework, plan.projectName)
            recordWrittenFile(sessionKey, project.id, ciPath, ciContent)
            updatePhase(sessionKey, "structure", PhaseState.COMPLETED, "Workspace & Git initialized")

            // Accumulated cross-file context across phases so later layers match exact package names, models, and routes
            val accumulatedContext = linkedMapOf<String, String>()

            val ordered = partitionOrderedBatches(plan.files)

            // Phase 4: Configure dependencies & manifest
            updatePhase(sessionKey, "deps", PhaseState.IN_PROGRESS, "Configuring dependencies & environment...")
            awaitIfPaused(sessionKey)
            if (ordered.config.isNotEmpty()) {
                generateBatch(
                    sessionKey = sessionKey,
                    project = project,
                    userPrompt = userPrompt,
                    plan = plan,
                    batch = ordered.config,
                    provider = provider,
                    modelId = modelId,
                    profile = profile,
                    autoFallback = autoFallback,
                    isProEdition = loopGenerationEnabled,
                    dynamicFrameworkTemplatesEnabled = dynamicFrameworkTemplatesEnabled,
                    existingContext = accumulatedContext,
                    onFileWritten = { p, b -> accumulatedContext[p] = b }
                )
            }
            updatePhase(sessionKey, "deps", PhaseState.COMPLETED, "Dependencies & configuration ready")

            // Phase 5: Generate core source code
            updatePhase(sessionKey, "source", PhaseState.IN_PROGRESS, "Generating core modules & business logic...")
            awaitIfPaused(sessionKey)
            if (ordered.core.isNotEmpty()) {
                generateBatch(
                    sessionKey = sessionKey,
                    project = project,
                    userPrompt = userPrompt,
                    plan = plan,
                    batch = ordered.core,
                    provider = provider,
                    modelId = modelId,
                    profile = profile,
                    autoFallback = autoFallback,
                    isProEdition = loopGenerationEnabled,
                    dynamicFrameworkTemplatesEnabled = dynamicFrameworkTemplatesEnabled,
                    existingContext = accumulatedContext,
                    onFileWritten = { p, b -> accumulatedContext[p] = b }
                )
            }
            updatePhase(sessionKey, "source", PhaseState.COMPLETED, "Core business logic generated")

            // Phase 6: API & backend integration
            updatePhase(sessionKey, "api", PhaseState.IN_PROGRESS, "Implementing API & data integration...")
            awaitIfPaused(sessionKey)
            if (ordered.api.isNotEmpty()) {
                generateBatch(
                    sessionKey = sessionKey,
                    project = project,
                    userPrompt = userPrompt,
                    plan = plan,
                    batch = ordered.api,
                    provider = provider,
                    modelId = modelId,
                    profile = profile,
                    autoFallback = autoFallback,
                    isProEdition = loopGenerationEnabled,
                    dynamicFrameworkTemplatesEnabled = dynamicFrameworkTemplatesEnabled,
                    existingContext = accumulatedContext,
                    onFileWritten = { p, b -> accumulatedContext[p] = b }
                )
            }
            updatePhase(sessionKey, "api", PhaseState.COMPLETED, "API & data layer configured")

            // Phase 7: UI components
            updatePhase(sessionKey, "ui", PhaseState.IN_PROGRESS, "Generating responsive UI screens & design tokens...")
            awaitIfPaused(sessionKey)
            if (ordered.ui.isNotEmpty()) {
                generateBatch(
                    sessionKey = sessionKey,
                    project = project,
                    userPrompt = userPrompt,
                    plan = plan,
                    batch = ordered.ui,
                    provider = provider,
                    modelId = modelId,
                    profile = profile,
                    autoFallback = autoFallback,
                    isProEdition = loopGenerationEnabled,
                    dynamicFrameworkTemplatesEnabled = dynamicFrameworkTemplatesEnabled,
                    existingContext = accumulatedContext,
                    onFileWritten = { p, b -> accumulatedContext[p] = b }
                )
            }
            updatePhase(sessionKey, "ui", PhaseState.COMPLETED, "UI components generated")

            // Phase 8: Automated test suite (with complete app context), static validation & Pro Loop
            updatePhase(
                sessionKey,
                "validate",
                PhaseState.IN_PROGRESS,
                if (ordered.test.isNotEmpty()) "Generating automated tests & running validation..."
                else if (loopGenerationEnabled) "Running Pro Loop verification & cross-file checks..."
                else "Running static, cross-file & security checks..."
            )
            awaitIfPaused(sessionKey)
            if (ordered.test.isNotEmpty()) {
                generateBatch(
                    sessionKey = sessionKey,
                    project = project,
                    userPrompt = userPrompt,
                    plan = plan,
                    batch = ordered.test,
                    provider = provider,
                    modelId = modelId,
                    profile = profile,
                    autoFallback = autoFallback,
                    isProEdition = loopGenerationEnabled,
                    dynamicFrameworkTemplatesEnabled = dynamicFrameworkTemplatesEnabled,
                    existingContext = accumulatedContext,
                    onFileWritten = { p, b -> accumulatedContext[p] = b }
                )
                updatePhase(
                    sessionKey,
                    "validate",
                    PhaseState.IN_PROGRESS,
                    if (loopGenerationEnabled) "Running Pro Loop verification & cross-file checks..."
                    else "Running static, cross-file & security checks..."
                )
            }
            // Zero-token Valdevra Android Studio project skeleton completion before static validation
            completeAndroidSkeletonIfApplicable(sessionKey, project, plan.framework)
            var (diagnostics, qualityReport) = runCombinedDiagnostics(project.id, plan.framework)
            if (applyDeterministicAutoFixes(sessionKey, project.id, plan.framework, diagnostics).isNotEmpty()) {
                val refreshedFix = runCombinedDiagnostics(project.id, plan.framework)
                diagnostics = refreshedFix.first
                qualityReport = refreshedFix.second
            }
            var errors = diagnostics.filter { it.severity == DiagnosticSeverity.ERROR }
            var completedPasses = 1

            if (loopGenerationEnabled) {
                val loopOutcome = runProVerificationLoop(
                    sessionKey = sessionKey,
                    project = project,
                    plan = plan,
                    userPrompt = userPrompt,
                    provider = provider,
                    modelId = modelId,
                    profile = profile,
                    autoFallback = autoFallback,
                    maxPasses = effectiveMaxPasses,
                    dynamicFrameworkTemplatesEnabled = dynamicFrameworkTemplatesEnabled
                )
                diagnostics = loopOutcome.first
                errors = diagnostics.filter { it.severity == DiagnosticSeverity.ERROR }
                completedPasses = loopOutcome.second
                qualityReport = ProCodeQualityValidator.auditWorkspace(project.id, plan.framework, storage, diagnostics)
            } else if (errors.isNotEmpty()) {
                appendLog(sessionKey, "[FIX] Detected ${errors.size} static/cross-file error(s); running repair pass...")
                repairStaticErrors(
                    sessionKey, project, errors, provider, modelId, profile, autoFallback,
                    dynamicFrameworkTemplatesEnabled = dynamicFrameworkTemplatesEnabled
                )
                val rechecked = runCombinedDiagnostics(project.id, plan.framework)
                diagnostics = rechecked.first
                qualityReport = rechecked.second
                errors = diagnostics.filter { it.severity == DiagnosticSeverity.ERROR }
            }

            // Auto-sync .env.example keys & discovered API endpoints into project metadata stores
            val (syncedEnvCount, syncedEndpoints) = syncProjectMetadataAndEnv(
                sessionKey = sessionKey,
                projectId = project.id,
                framework = plan.framework,
                quality = qualityReport
            )
            if (syncedEnvCount > 0 || syncedEndpoints > 0) {
                appendLog(sessionKey, "[SYNC] Synced $syncedEnvCount env key(s) and $syncedEndpoints API route(s) to Workspace.")
                val refreshed = runCombinedDiagnostics(project.id, plan.framework)
                diagnostics = refreshed.first
                qualityReport = refreshed.second
                errors = diagnostics.filter { it.severity == DiagnosticSeverity.ERROR }
            }

            val warnings = diagnostics.filter { it.severity == DiagnosticSeverity.WARNING }
            updateSession(sessionKey) {
                it.copy(
                    diagnostics = diagnostics,
                    errorCount = errors.size,
                    warningCount = warnings.size,
                    loopPass = completedPasses,
                    qualityScore = qualityReport.score,
                    qualityLabel = qualityReport.label
                )
            }
            updatePhase(
                sessionKey,
                "validate",
                PhaseState.COMPLETED,
                if (loopGenerationEnabled) {
                    "Pro Loop ($completedPasses/$effectiveMaxPasses): ${qualityReport.score}/100 · ${errors.size} errors"
                } else {
                    "Quality ${qualityReport.score}/100 · ${errors.size} errors, ${warnings.size} warnings"
                }
            )

            // Phase 9: Build verification & Git initial commit
            updatePhase(sessionKey, "build", PhaseState.IN_PROGRESS, "Finalizing build verification & initial commit...")
            awaitIfPaused(sessionKey)
            val buildMsg = when {
                loopGenerationEnabled && errors.isEmpty() -> "Pro Verified ($completedPasses/$effectiveMaxPasses passes) • ${qualityReport.score}/100"
                plan.framework.supportsLiveWebPreview -> "Executable web preview ready • ${qualityReport.score}/100"
                remoteBuildUrl.isNotBlank() && remoteBuildUrl.trim().startsWith("https://", ignoreCase = true) ->
                    "Remote runner configured ($remoteBuildUrl)"
                remoteBuildUrl.isNotBlank() ->
                    "Remote runner blocked (HTTPS-only policy) • ${qualityReport.score}/100"
                else -> "Validated (${qualityReport.score}/100) • Export ZIP or CI ready"
            }
            val commitMsg = if (loopGenerationEnabled) {
                "Pro Loop autonomous build ($completedPasses passes, score ${qualityReport.score}/100): ${plan.projectName}"
            } else {
                "Initial autonomous generation (${qualityReport.score}/100): ${plan.projectName}"
            }
            repository.commitProject(project.id, commitMsg)

            updatePhase(sessionKey, "build", PhaseState.COMPLETED, "Project ready")
            updateSession(sessionKey) {
                it.copy(
                    status = GenerationStatus.COMPLETED,
                    progressPercent = 100,
                    estimatedRemainingOps = 0,
                    currentOperation = "Build complete — ${it.filesCreated} files created",
                    buildStatusText = buildMsg,
                    qualityScore = qualityReport.score,
                    qualityLabel = qualityReport.label,
                    logs = it.logs + "[DONE] Project ${project.name} ready ($buildMsg)."
                )
            }

            val buildDurationMs = System.currentTimeMillis() - buildStartMs
            val sdkGate = runCatching { valdevra?.runQualityGate(project.id) }.getOrNull()
            if (valdevra != null && sdkGate != null) {
                appendLog(sessionKey, "[VALDEVRA-GATE] ${sdkGate.passedCount}/${sdkGate.totalCount} checks (passed=${sdkGate.gatePassed})")
            }

            val finalState = progressForKey(sessionKey)
            val summary = buildFinalReport(
                project = project,
                framework = plan.framework,
                finalState = finalState,
                qualityReport = qualityReport,
                errorsCount = errors.size,
                warningsCount = warnings.size,
                syncedEndpoints = syncedEndpoints,
                syncedEnvCount = syncedEnvCount,
                completedPasses = completedPasses,
                effectiveMaxPasses = effectiveMaxPasses,
                loopGenerationEnabled = loopGenerationEnabled,
                buildMsg = buildMsg,
                actionVerb = "Created"
            )
            storage.writeInternalMeta(project.id, "report.md", summary)
            if (valdevra != null) {
                valdevra.codegen.recordBuildCompleted(
                    projectName = project.name,
                    tier = execProfile?.tier ?: GenerationTier.PRO_CLOUD,
                    filesGenerated = finalState.filesCreated + finalState.filesModified,
                    durationMs = buildDurationMs,
                    parallelBatches = execProfile?.maxParallelBatches ?: 1,
                    qualityScore = qualityReport.score,
                    gatePassed = sdkGate?.gatePassed ?: (errors.isEmpty()),
                    autoRepairsApplied = finalState.autoRepairsCount,
                    skeletonFilesAdded = finalState.skeletonFilesCount
                )
                valdevra.artifactRegistry.registerContent(
                    projectId = project.id,
                    path = ".aibuilder_meta/report.md",
                    kind = ArtifactKind.REPORT,
                    content = summary,
                    origin = "AutonomousBuilderEngine",
                    summary = "Quality ${qualityReport.score}/100 · ${buildDurationMs}ms"
                )
                val sdk = valdevra
                runCatching {
                    sdk.memoryStore.remember(
                        scope = MemoryScope.ARCHITECTURE,
                        ownerId = project.id,
                        key = "project_stack_${project.id}",
                        content = "${project.name} uses ${plan.framework.displayName} (${plan.files.size} files, quality ${qualityReport.score}/100).",
                        provenance = "autonomous_build"
                    )
                }
                sdkSession?.let {
                    valdevra.sessionManager.checkpoint(
                        sessionId = it.id,
                        status = ValdevraSessionStatus.COMPLETED,
                        metadataUpdate = mapOf(
                            "projectId" to project.id,
                            "qualityScore" to qualityReport.score.toString(),
                            "durationMs" to buildDurationMs.toString()
                        )
                    )
                }
                valdevra.eventBus.emit(
                    type = LifecycleEventType.BUILD_COMPLETED,
                    subject = project.name,
                    detail = "${finalState.totalFiles} files in ${buildDurationMs}ms · Quality ${qualityReport.score}/100",
                    projectId = project.id,
                    success = errors.isEmpty()
                )
            }
            onStreamSummary(summary)
            Result.success(project to finalState)
        } catch (ce: CancellationException) {
            markCancelled(sessionKey)
            sdkSession?.let {
                valdevra.sessionManager.checkpoint(it.id, status = ValdevraSessionStatus.CANCELLED)
            }
            throw ce
        } catch (e: Exception) {
            Log.e(TAG, "Autonomous generation failed", e)
            val errMsg = e.localizedMessage ?: "Project generation failed"
            sdkSession?.let {
                valdevra.sessionManager.checkpoint(
                    it.id,
                    status = ValdevraSessionStatus.FAILED,
                    metadataUpdate = mapOf("error" to errMsg.take(200))
                )
            }
            valdevra?.eventBus?.emit(
                type = LifecycleEventType.BUILD_FAILED,
                subject = createdProject?.name ?: initialName,
                detail = errMsg,
                projectId = createdProject?.id,
                success = false
            )
            updateSession(sessionKey) { curr ->
                val failedPhases = curr.phases.map { p ->
                    if (p.status == PhaseState.IN_PROGRESS) p.copy(status = PhaseState.FAILED) else p
                }
                curr.copy(
                    status = GenerationStatus.FAILED,
                    phases = failedPhases,
                    buildStatusText = "Failed",
                    errorMessage = errMsg,
                    errorCount = curr.errorCount + 1,
                    currentOperation = "Failed: $errMsg",
                    logs = curr.logs + "[ERROR] $errMsg"
                )
            }
            if (createdProject != null) {
                repository.logAudit(createdProject.id, "autonomous_create", "/", errMsg, "ERROR")
            }
            Result.failure(e)
        }
    }

    /**
     * Builds a rich, read-only project intelligence snapshot for "Just Chat" mode so the AI
     * deeply understands the user's app (files, symbols, live diagnostics, relevant code)
     * without modifying any workspace files.
     */
    suspend fun buildReadOnlyChatContext(
        project: ProjectEntity,
        userPrompt: String,
        profile: ResourceProfile
    ): String = runCatching {
        val framework = FrameworkType.fromId(project.frameworkId)
        val contextBundle = indexer.buildContextForQuery(project.id, userPrompt, profile)
        val symbolSummary = indexer.buildSymbolMapSummary(contextBundle.symbols)
        val diagnostics = runCatching { analyzer.analyzeProject(project.id) }.getOrDefault(emptyList())
        val errorDiags = diagnostics.filter { it.severity == DiagnosticSeverity.ERROR }
        val warnDiags = diagnostics.filter { it.severity == DiagnosticSeverity.WARNING }

        buildString {
            append("ACTIVE PROJECT (READ-ONLY CONTEXT — DO NOT EDIT FILES):\n")
            append("- Name: ${project.name}\n")
            append("- Stack: ${framework.displayName} (${framework.language})\n")
            append("- Total files: ${contextBundle.totalFilesCount}\n")
            append("- Static diagnostics: ${errorDiags.size} error(s), ${warnDiags.size} warning(s)\n\n")
            append("Workspace tree:\n").append(contextBundle.treeSummary.take(2400)).append("\n\n")
            if (symbolSummary.isNotBlank()) {
                append("Key symbols:\n").append(symbolSummary.take(1800)).append("\n\n")
            }
            if (diagnostics.isNotEmpty()) {
                append("Top current issues:\n")
                diagnostics.take(12).forEach { d ->
                    append("- [${d.severity.name}] ${d.filePath}:${d.line} — ${d.message}\n")
                }
                append("\n")
            }
            if (contextBundle.selectedFiles.isNotEmpty()) {
                append("Relevant source excerpts:\n")
                contextBundle.selectedFiles.take(5).forEach { (path, content) ->
                    append("--- $path ---\n").append(content.take(2200)).append("\n\n")
                }
            }
        }.trim()
    }.getOrDefault("")

    suspend fun runProjectModification(
        project: ProjectEntity,
        userPrompt: String,
        history: List<AiChatTurn>,
        images: List<Bitmap>,
        provider: AiProviderType,
        modelId: String,
        profile: ResourceProfile,
        autoFallback: Boolean,
        loopGenerationEnabled: Boolean = false,
        maxLoopIterations: Int = 4,
        dynamicFrameworkTemplatesEnabled: Boolean = true,
        sessionKey: String = project.id,
        onStreamDelta: (String) -> Unit
    ): Result<Pair<String, BuildProgressState?>> {
        lastActiveSessionKey = sessionKey
        controllerFor(sessionKey).isPaused.value = false
        projectAliases[project.id] = sessionKey
        val framework = FrameworkType.fromId(project.frameworkId)
        val contextBundle = indexer.buildContextForQuery(project.id, userPrompt, profile)
        val existingDiagnostics = runCatching { analyzer.analyzeProject(project.id) }.getOrDefault(emptyList())
        val existingErrors = existingDiagnostics.filter { it.severity == DiagnosticSeverity.ERROR }
        val existingWarnings = existingDiagnostics.filter { it.severity == DiagnosticSeverity.WARNING }
        val beforeErrorsCount = existingErrors.size
        val beforeWarningsCount = existingWarnings.size
        val beforeQualityReport = runCatching {
            ProCodeQualityValidator.auditWorkspace(project.id, framework, storage, existingDiagnostics)
        }.getOrNull()
        val beforeQualityScore = beforeQualityReport?.score ?: 0
        val beforeFilesSnapshot = runCatching {
            storage.listSourcePaths(project.id).take(120).associateWith { path ->
                runCatching { storage.readFile(project.id, path, maxChars = 120_000) }.getOrDefault("")
            }
        }.getOrDefault(emptyMap())
        val effectiveMaxPasses = if (loopGenerationEnabled) maxLoopIterations.coerceIn(2, 10) else 1

        val symbolSummary = indexer.buildSymbolMapSummary(contextBundle.symbols)
        val systemPrompt = buildString {
            append("You are AIBuilder Pro, a principal native Android engineer modifying project '${project.name}' (${framework.displayName}, ${framework.language}).\n")
            append(
                "Think carefully before editing: understand the user's goal, preserve working architecture and naming conventions, " +
                    "handle loading/empty/error states, keep 48.dp touch targets and edge-to-edge safe insets, avoid TODOs or placeholders, " +
                    "and fix any existing errors in files you touch.\n"
            )
            append(ProjectScaffolder.proGuidelinesFor(framework)).append("\n")
            if (dynamicFrameworkTemplatesEnabled) {
                append(ProjectScaffolder.dynamicTemplateGuidanceFor(framework, userPrompt)).append("\n")
            }
            if (loopGenerationEnabled) {
                append(ProLoopVerifier.PRO_ARCHITECTURE_DIRECTIVE).append("\n")
            }
            append("Workspace files (${contextBundle.totalFilesCount} total):\n")
            append(contextBundle.treeSummary.take(3000)).append("\n\n")
            if (existingDiagnostics.isNotEmpty()) {
                append("Current static diagnostics (${existingErrors.size} error(s), ${existingWarnings.size} warning(s)):\n")
                existingDiagnostics.take(16).forEach { d ->
                    append("- [${d.severity.name}] ${d.filePath}:${d.line} — ${d.message}\n")
                }
                append("\n")
            }
            if (symbolSummary.isNotBlank()) {
                append("Indexed symbols:\n").append(symbolSummary).append("\n\n")
            }
            if (contextBundle.selectedFiles.isNotEmpty()) {
                append("Relevant file contents:\n")
                contextBundle.selectedFiles.forEach { (path, content) ->
                    append("--- $path ---\n$content\n\n")
                }
            }
            append(
                """
                When creating or rewriting files, emit complete file contents inside:
                <file path="relative/path.ext">
                ...complete file content...
                </file>
                For targeted edits on existing files, you may alternatively emit surgical search/replace patches:
                <patch path="relative/path.ext">
                <search>
                ...exact existing lines to match...
                </search>
                <replace>
                ...updated lines...
                </replace>
                </patch>
                If an obsolete file should be deleted during refactor, emit:
                <delete path="relative/path.ext" />
                After the file/patch blocks, give the user a clear, thorough response in chat covering:
                1. What changed and why (in plain language).
                2. Important implementation details, edge cases, or security/Play-policy notes they should know.
                3. Any caveats (honestly note what still requires an external Gradle build/emulator test).
                4. 2-3 helpful next prompt ideas they can send to keep improving the app.
                """.trimIndent()
            )
        }

        val modStartMs = System.currentTimeMillis()
        val modExecProfile = valdevra?.codegen?.profileFor(
            providerId = provider.id,
            modelId = modelId,
            isOffline = provider.isOffline,
            isLowEndDevice = profile == ResourceProfile.LOW_END,
            isProLoop = loopGenerationEnabled
        )
        val sessionId = "mod_${UUID.randomUUID().toString().take(8)}"
        valdevra?.eventBus?.emit(
            type = LifecycleEventType.BUILD_STARTED,
            subject = project.name,
            detail = "Project modification (${framework.displayName}, tier=${modExecProfile?.tier?.label ?: "Standard"})",
            projectId = project.id
        )
        updateSession(sessionKey) {
            BuildProgressState(
                sessionId = sessionId,
                projectId = project.id,
                projectName = project.name,
                currentOperation = "Inspecting project context (${contextBundle.selectedFiles.size} files)...",
                status = GenerationStatus.RUNNING,
                providerName = provider.displayName,
                modelName = modelId,
                frameworkName = framework.displayName,
                totalFiles = contextBundle.totalFilesCount,
                buildStatusText = if (loopGenerationEnabled) "Pro Loop 1/$effectiveMaxPasses" else "Updating",
                isLoopMode = loopGenerationEnabled,
                loopPass = 1,
                maxLoopPasses = effectiveMaxPasses,
                isProEdition = loopGenerationEnabled,
                codegenTierLabel = modExecProfile?.tier?.label.orEmpty()
            )
        }

        return try {
            updatePhase(sessionKey, "analyze", PhaseState.COMPLETED, "Inspected ${contextBundle.totalFilesCount} files")
            updatePhase(sessionKey, "plan", PhaseState.COMPLETED, "Selected ${contextBundle.selectedFiles.size} relevant files")
            updatePhase(sessionKey, "source", PhaseState.IN_PROGRESS, "Generating code updates...")

            val fullText = StringBuilder()
            val baseTokens = progressForKey(sessionKey).tokensGenerated
            var lastReportedTokens = baseTokens
            aiEngine.stream(
                provider = provider,
                request = AiRequest(
                    prompt = userPrompt,
                    systemInstruction = systemPrompt,
                    history = history,
                    modelId = modelId,
                    images = images,
                    maxTokens = if (provider.isOffline) 3072 else 6144,
                    projectId = project.id,
                    taskTag = "autonomous_modify"
                ),
                profile = profile,
                autoFallback = autoFallback
            ).collect { evt ->
                awaitIfPaused(sessionKey)
                when (evt) {
                    is AiStreamEvent.Delta -> {
                        fullText.append(evt.text)
                        val deltaTok = if (evt.estimatedTokens > 0) evt.estimatedTokens.toLong()
                            else (fullText.length / 4).toLong()
                        val liveTotal = baseTokens + deltaTok
                        if (liveTotal - lastReportedTokens >= 12L) {
                            lastReportedTokens = liveTotal
                            updateSession(sessionKey) {
                                it.copy(
                                    tokensGenerated = liveTotal,
                                    charactersWritten = it.charactersWritten.coerceAtLeast(fullText.length.toLong()),
                                    currentOperation = "Writing updates ($deltaTok tok streamed)..."
                                )
                            }
                        }
                        onStreamDelta(fullText.toString())
                    }
                    is AiStreamEvent.Completed -> {
                        if (fullText.isEmpty() && evt.fullText.isNotEmpty()) {
                            fullText.append(evt.fullText)
                            onStreamDelta(fullText.toString())
                        }
                        val exactDelta = (evt.promptTokens + evt.completionTokens).toLong()
                            .coerceAtLeast((fullText.length / 4).toLong())
                        updateSession(sessionKey) {
                            it.copy(
                                tokensGenerated = baseTokens + exactDelta,
                                providerName = evt.providerUsed.displayName,
                                modelName = evt.modelUsed
                            )
                        }
                    }
                }
            }

            var rawResponse = fullText.toString()
            var mutations = applyResponseMutations(sessionKey, project.id, rawResponse)
            var usedAutoRetry = false

            // Smart automatic follow-up: if user clearly asked to improve/update the app
            // and the model responded with prose only, request concrete file/patch edits once.
            if (!mutations.hasAnyMutation && ImprovementSummaryBuilder.isLikelyImprovementIntent(userPrompt)) {
                usedAutoRetry = true
                updateSession(sessionKey) {
                    it.copy(currentOperation = "Applying concrete improvements to project files...")
                }
                val retryPrompt = buildString {
                    append("The user asked to improve this existing project:\n\"")
                    append(userPrompt.take(1600))
                    append("\"\n\nYour previous reply did not include any <file>, <patch>, or <delete> blocks, so nothing changed on disk.\n")
                    append("Now emit concrete, complete <file path=\"...\">...</file> or <patch path=\"...\">...</patch> updates that directly improve the project, ")
                    append("followed by a concise plain-language summary of every improvement you made.")
                }
                val retryBuffer = StringBuilder()
                val retryBaseTokens = progressForKey(sessionKey).tokensGenerated
                try {
                    aiEngine.stream(
                        provider = provider,
                        request = AiRequest(
                            prompt = retryPrompt,
                            systemInstruction = systemPrompt,
                            history = history.takeLast(4),
                            modelId = modelId,
                            images = emptyList(),
                            maxTokens = if (provider.isOffline) 3072 else 6144,
                            projectId = project.id,
                            taskTag = "autonomous_modify_retry"
                        ),
                        profile = profile,
                        autoFallback = autoFallback
                    ).collect { evt ->
                        awaitIfPaused(sessionKey)
                        when (evt) {
                            is AiStreamEvent.Delta -> {
                                retryBuffer.append(evt.text)
                                val deltaTok = if (evt.estimatedTokens > 0) evt.estimatedTokens.toLong()
                                    else (retryBuffer.length / 4).toLong()
                                updateSession(sessionKey) {
                                    it.copy(tokensGenerated = retryBaseTokens + deltaTok)
                                }
                                onStreamDelta(retryBuffer.toString())
                            }
                            is AiStreamEvent.Completed -> {
                                if (retryBuffer.isEmpty() && evt.fullText.isNotEmpty()) {
                                    retryBuffer.append(evt.fullText)
                                }
                                val exactDelta = (evt.promptTokens + evt.completionTokens).toLong()
                                    .coerceAtLeast((retryBuffer.length / 4).toLong())
                                updateSession(sessionKey) {
                                    it.copy(tokensGenerated = retryBaseTokens + exactDelta)
                                }
                            }
                        }
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Exception) {
                    // Best-effort retry; fall back to original response if retry fails
                }
                val retryResponse = retryBuffer.toString()
                if (retryResponse.isNotBlank()) {
                    val retryMutations = applyResponseMutations(sessionKey, project.id, retryResponse)
                    if (retryMutations.hasAnyMutation) {
                        rawResponse = retryResponse
                        mutations = retryMutations
                    }
                }
            }

            if (!mutations.hasAnyMutation) {
                updateSession(sessionKey) { BuildProgressState() } // pure Q&A / explanation, no progress card needed
                return Result.success(rawResponse to null)
            }

            updatePhase(
                sessionKey,
                "source",
                PhaseState.COMPLETED,
                "Generated ${mutations.filesWritten.size} file(s), ${mutations.filesPatched} patch(es)"
            )
            updatePhase(sessionKey, "ui", PhaseState.IN_PROGRESS, "Applying updates to workspace...")
            updatePhase(
                sessionKey,
                "ui",
                PhaseState.COMPLETED,
                "Applied ${mutations.filesWritten.size} file(s), ${mutations.filesPatched} patch(es), ${mutations.filesDeleted.size} delete(s)"
            )

            updatePhase(sessionKey, "validate", PhaseState.IN_PROGRESS, "Running static & cross-file checks...")
            completeAndroidSkeletonIfApplicable(sessionKey, project, framework)
            var (diags, modQuality) = runCombinedDiagnostics(project.id, framework)
            if (applyDeterministicAutoFixes(sessionKey, project.id, framework, diags).isNotEmpty()) {
                val refreshedFix = runCombinedDiagnostics(project.id, framework)
                diags = refreshedFix.first
                modQuality = refreshedFix.second
            }
            var errors = diags.count { it.severity == DiagnosticSeverity.ERROR }
            var completedPasses = 1

            if (loopGenerationEnabled) {
                val modPlan = GenerationPlan(
                    projectName = project.name,
                    description = project.description,
                    framework = framework,
                    dependencies = emptyList(),
                    files = emptyList()
                )
                val loopOutcome = runProVerificationLoop(
                    sessionKey = sessionKey,
                    project = project,
                    plan = modPlan,
                    userPrompt = userPrompt,
                    provider = provider,
                    modelId = modelId,
                    profile = profile,
                    autoFallback = autoFallback,
                    maxPasses = effectiveMaxPasses,
                    dynamicFrameworkTemplatesEnabled = dynamicFrameworkTemplatesEnabled
                )
                diags = loopOutcome.first
                errors = diags.count { it.severity == DiagnosticSeverity.ERROR }
                completedPasses = loopOutcome.second
                modQuality = ProCodeQualityValidator.auditWorkspace(project.id, framework, storage, diags)
                repository.commitProject(project.id, "Pro Loop update ($completedPasses passes)")
            } else if (errors > 0) {
                val errList = diags.filter { it.severity == DiagnosticSeverity.ERROR }
                repairStaticErrors(
                    sessionKey, project, errList, provider, modelId, profile, autoFallback,
                    dynamicFrameworkTemplatesEnabled = dynamicFrameworkTemplatesEnabled
                )
                val rechecked = runCombinedDiagnostics(project.id, framework)
                diags = rechecked.first
                modQuality = rechecked.second
                errors = diags.count { it.severity == DiagnosticSeverity.ERROR }
            }

            val (syncedEnvCount, syncedEndpoints) = syncProjectMetadataAndEnv(sessionKey, project.id, framework, modQuality)
            if (syncedEnvCount > 0 || syncedEndpoints > 0) {
                val refreshedSync = runCombinedDiagnostics(project.id, framework)
                diags = refreshedSync.first
                modQuality = refreshedSync.second
                errors = diags.count { it.severity == DiagnosticSeverity.ERROR }
            }

            val warnings = diags.count { it.severity == DiagnosticSeverity.WARNING }
            updatePhase(sessionKey, "validate", PhaseState.COMPLETED, "Quality ${modQuality.score}/100 · $errors errors, $warnings warnings")
            updatePhase(sessionKey, "build", PhaseState.COMPLETED, "Workspace updated")

            updateSession(sessionKey) {
                it.copy(
                    status = GenerationStatus.COMPLETED,
                    progressPercent = 100,
                    diagnostics = diags,
                    errorCount = errors,
                    warningCount = warnings,
                    loopPass = completedPasses,
                    qualityScore = modQuality.score,
                    qualityLabel = modQuality.label,
                    buildStatusText = when {
                        loopGenerationEnabled && errors == 0 -> "Pro Verified ($completedPasses/$effectiveMaxPasses) • ${modQuality.score}/100"
                        errors == 0 -> "Validated • ${modQuality.score}/100"
                        else -> "$errors Errors • ${modQuality.score}/100"
                    },
                    currentOperation = "Applied ${mutations.filesWritten.size + mutations.filesPatched} update(s) • Quality ${modQuality.score}/100"
                )
            }

            val totalUpdated = mutations.filesWritten.size + mutations.filesPatched
            val finalModState = progressForKey(sessionKey)
            val afterPaths = runCatching { storage.listSourcePaths(project.id).take(120) }.getOrDefault(emptyList())
            val afterFilesSnapshot = (afterPaths + mutations.filesWritten + mutations.filesPatchedPaths)
                .distinct()
                .filterNot { it in mutations.filesDeleted }
                .take(120)
                .associateWith { path ->
                    runCatching { storage.readFile(project.id, path, maxChars = 120_000) }.getOrDefault("")
                }
            val fileChangeStats = ImprovementSummaryBuilder.computeFileChanges(
                beforeFiles = beforeFilesSnapshot,
                afterFiles = afterFilesSnapshot,
                touchedPaths = mutations.filesWritten + mutations.filesPatchedPaths,
                deletedPaths = mutations.filesDeleted
            )
            val verifiedImprovementReport = ImprovementSummaryBuilder.buildAiImprovementReport(
                fileChanges = fileChangeStats,
                beforeQuality = beforeQualityScore,
                afterQuality = modQuality.score,
                beforeErrors = beforeErrorsCount,
                afterErrors = errors,
                beforeWarnings = beforeWarningsCount,
                afterWarnings = warnings,
                autoRepairs = finalModState.autoRepairsCount,
                syncedEnvCount = syncedEnvCount,
                syncedEndpoints = syncedEndpoints,
                loopPasses = completedPasses,
                usedAutoRetry = usedAutoRetry
            )
            val narrativeReply = com.valdevra.sdk.codegen.ValdevraAutoRepair.stripReasoningTags(
                ProjectScaffolder.stripDirectives(rawResponse)
            ).trim().ifBlank {
                buildString {
                    if (mutations.filesWritten.isNotEmpty()) {
                        append("Updated ${mutations.filesWritten.size} file(s): ${mutations.filesWritten.joinToString()}.")
                    }
                    if (mutations.filesPatched > 0) append(" Patched ${mutations.filesPatched} file(s).")
                    if (mutations.filesDeleted.isNotEmpty()) append(" Removed: ${mutations.filesDeleted.joinToString()}.")
                    if (isEmpty() && totalUpdated == 0) append("Applied project checks and verified the workspace.")
                }
            }
            val cleanReply = "$narrativeReply\n\n$verifiedImprovementReport"
            val modReport = buildFinalReport(
                project = project,
                framework = framework,
                finalState = finalModState,
                qualityReport = modQuality,
                errorsCount = errors,
                warningsCount = warnings,
                syncedEndpoints = syncedEndpoints,
                syncedEnvCount = syncedEnvCount,
                completedPasses = completedPasses,
                effectiveMaxPasses = effectiveMaxPasses,
                loopGenerationEnabled = loopGenerationEnabled,
                buildMsg = finalModState.buildStatusText,
                actionVerb = "Updated"
            )
            storage.writeInternalMeta(project.id, "report.md", modReport)
            val modDurationMs = (System.currentTimeMillis() - modStartMs).coerceAtLeast(1L)
            valdevra?.let { sdk ->
                sdk.codegen.recordBuildCompleted(
                    projectName = project.name,
                    tier = modExecProfile?.tier ?: GenerationTier.PRO_CLOUD,
                    filesGenerated = totalUpdated,
                    durationMs = modDurationMs,
                    parallelBatches = modExecProfile?.maxParallelBatches ?: 1,
                    qualityScore = modQuality.score,
                    gatePassed = errors == 0,
                    autoRepairsApplied = finalModState.autoRepairsCount,
                    skeletonFilesAdded = finalModState.skeletonFilesCount
                )
                sdk.artifactRegistry.registerContent(
                    projectId = project.id,
                    path = ".aibuilder_meta/report.md",
                    kind = ArtifactKind.REPORT,
                    content = modReport,
                    origin = "AutonomousBuilderEngine/modify",
                    summary = "Quality ${modQuality.score}/100 · ${modDurationMs}ms"
                )
                sdk.eventBus.emit(
                    type = LifecycleEventType.BUILD_COMPLETED,
                    subject = project.name,
                    detail = "Modified $totalUpdated file(s) in ${modDurationMs}ms · Quality ${modQuality.score}/100",
                    projectId = project.id,
                    success = errors == 0
                )
            }

            Result.success(cleanReply to finalModState)
        } catch (ce: CancellationException) {
            markCancelled(sessionKey)
            throw ce
        } catch (e: Exception) {
            valdevra?.eventBus?.emit(
                type = LifecycleEventType.BUILD_FAILED,
                subject = project.name,
                detail = e.localizedMessage ?: "Modification failed",
                projectId = project.id,
                success = false
            )
            updateSession(sessionKey) {
                it.copy(
                    status = GenerationStatus.FAILED,
                    errorMessage = e.localizedMessage,
                    buildStatusText = "Failed"
                )
            }
            Result.failure(e)
        }
    }

    /**
     * Continues an incomplete, paused, cancelled, or partially-generated project build
     * using the saved .aibuilder_meta/plan.json (or framework defaults), generating only
     * missing or empty files and then running static/cross-file/Pro-Loop verification.
     */
    suspend fun runContinueBuild(
        project: ProjectEntity,
        provider: AiProviderType,
        modelId: String,
        profile: ResourceProfile,
        autoFallback: Boolean,
        remoteBuildUrl: String = "",
        loopGenerationEnabled: Boolean = false,
        maxLoopIterations: Int = 4,
        dynamicFrameworkTemplatesEnabled: Boolean = true,
        sessionKey: String = project.id,
        onStreamSummary: (String) -> Unit
    ): Result<Pair<String, BuildProgressState>> {
        lastActiveSessionKey = sessionKey
        controllerFor(sessionKey).isPaused.value = false
        projectAliases[project.id] = sessionKey

        val framework = FrameworkType.fromId(project.frameworkId)
        val (savedPrompt, plan) = loadPlanMeta(project)
        val effectivePrompt = savedPrompt.ifBlank {
            "Complete and finalize ${project.name} (${framework.displayName}): ${project.description}"
        }
        val effectiveMaxPasses = if (loopGenerationEnabled) maxLoopIterations.coerceIn(2, 10) else 1
        val existingPaths = storage.listSourcePaths(project.id)
        val existingSet = existingPaths.toSet()
        val missingSpecs = plan.files.filter { it.path !in existingSet }
        val contStartMs = System.currentTimeMillis()
        val contExecProfile = valdevra?.codegen?.profileFor(
            providerId = provider.id,
            modelId = modelId,
            isOffline = provider.isOffline,
            isLowEndDevice = profile == ResourceProfile.LOW_END,
            isProLoop = loopGenerationEnabled
        )
        val sessionId = "cont_${UUID.randomUUID().toString().take(8)}"
        valdevra?.eventBus?.emit(
            type = LifecycleEventType.BUILD_STARTED,
            subject = project.name,
            detail = "Continue build (${missingSpecs.size} missing file(s), tier=${contExecProfile?.tier?.label ?: "Standard"})",
            projectId = project.id
        )

        updateSession(sessionKey) {
            BuildProgressState(
                sessionId = sessionId,
                projectId = project.id,
                projectName = project.name,
                currentOperation = "Continuing build — ${missingSpecs.size} missing file(s) queued...",
                status = GenerationStatus.RUNNING,
                providerName = provider.displayName,
                modelName = modelId,
                frameworkName = framework.displayName,
                codegenTierLabel = contExecProfile?.tier?.label.orEmpty(),
                totalFiles = existingPaths.size,
                estimatedRemainingOps = (missingSpecs.size + 2).coerceAtLeast(2),
                buildStatusText = if (loopGenerationEnabled) "Pro Loop 1/$effectiveMaxPasses" else "Continuing",
                isLoopMode = loopGenerationEnabled,
                loopPass = 1,
                maxLoopPasses = effectiveMaxPasses,
                isProEdition = loopGenerationEnabled,
                logs = listOf("[CONTINUE] Resuming '${project.name}' (${existingPaths.size} existing, ${missingSpecs.size} remaining)")
            )
        }

        return try {
            updatePhase(sessionKey, "analyze", PhaseState.COMPLETED, "Scanned ${existingPaths.size} existing files")
            updatePhase(sessionKey, "plan", PhaseState.COMPLETED, "Queued ${missingSpecs.size} remaining planned files")
            updatePhase(sessionKey, "structure", PhaseState.COMPLETED, "Workspace verified")
            updatePhase(sessionKey, "deps", PhaseState.IN_PROGRESS, "Checking configuration & environment...")
            awaitIfPaused(sessionKey)

            val existingContext = linkedMapOf<String, String>()
            existingPaths.take(if (profile == ResourceProfile.LOW_END) 6 else 12).forEach { p ->
                existingContext[p] = storage.readFile(project.id, p, maxChars = 2_400)
            }

            val orderedMissing = partitionOrderedBatches(missingSpecs)

            if (orderedMissing.config.isNotEmpty()) {
                generateBatch(
                    sessionKey = sessionKey,
                    project = project,
                    userPrompt = effectivePrompt,
                    plan = plan,
                    batch = orderedMissing.config,
                    provider = provider,
                    modelId = modelId,
                    profile = profile,
                    autoFallback = autoFallback,
                    isProEdition = loopGenerationEnabled,
                    dynamicFrameworkTemplatesEnabled = dynamicFrameworkTemplatesEnabled,
                    existingContext = existingContext,
                    onFileWritten = { p, b -> existingContext[p] = b }
                )
            }
            updatePhase(sessionKey, "deps", PhaseState.COMPLETED, "Configuration ready")

            updatePhase(sessionKey, "source", PhaseState.IN_PROGRESS, "Generating remaining core modules...")
            awaitIfPaused(sessionKey)
            if (orderedMissing.core.isNotEmpty()) {
                generateBatch(
                    sessionKey = sessionKey,
                    project = project,
                    userPrompt = effectivePrompt,
                    plan = plan,
                    batch = orderedMissing.core,
                    provider = provider,
                    modelId = modelId,
                    profile = profile,
                    autoFallback = autoFallback,
                    isProEdition = loopGenerationEnabled,
                    dynamicFrameworkTemplatesEnabled = dynamicFrameworkTemplatesEnabled,
                    existingContext = existingContext,
                    onFileWritten = { p, b -> existingContext[p] = b }
                )
            }
            updatePhase(sessionKey, "source", PhaseState.COMPLETED, "Core modules synced")

            updatePhase(sessionKey, "api", PhaseState.IN_PROGRESS, "Completing API & integration layer...")
            awaitIfPaused(sessionKey)
            if (orderedMissing.api.isNotEmpty()) {
                generateBatch(
                    sessionKey = sessionKey,
                    project = project,
                    userPrompt = effectivePrompt,
                    plan = plan,
                    batch = orderedMissing.api,
                    provider = provider,
                    modelId = modelId,
                    profile = profile,
                    autoFallback = autoFallback,
                    isProEdition = loopGenerationEnabled,
                    dynamicFrameworkTemplatesEnabled = dynamicFrameworkTemplatesEnabled,
                    existingContext = existingContext,
                    onFileWritten = { p, b -> existingContext[p] = b }
                )
            }
            updatePhase(sessionKey, "api", PhaseState.COMPLETED, "API layer synced")

            updatePhase(sessionKey, "ui", PhaseState.IN_PROGRESS, "Completing remaining UI & modules...")
            awaitIfPaused(sessionKey)
            if (orderedMissing.ui.isNotEmpty()) {
                generateBatch(
                    sessionKey = sessionKey,
                    project = project,
                    userPrompt = effectivePrompt,
                    plan = plan,
                    batch = orderedMissing.ui,
                    provider = provider,
                    modelId = modelId,
                    profile = profile,
                    autoFallback = autoFallback,
                    isProEdition = loopGenerationEnabled,
                    dynamicFrameworkTemplatesEnabled = dynamicFrameworkTemplatesEnabled,
                    existingContext = existingContext,
                    onFileWritten = { p, b -> existingContext[p] = b }
                )
            }
            updatePhase(sessionKey, "ui", PhaseState.COMPLETED, "Remaining components generated")

            updatePhase(
                sessionKey,
                "validate",
                PhaseState.IN_PROGRESS,
                if (orderedMissing.test.isNotEmpty()) "Generating missing tests & verifying integrity..."
                else "Verifying cross-file integrity & quality..."
            )
            awaitIfPaused(sessionKey)
            if (orderedMissing.test.isNotEmpty()) {
                generateBatch(
                    sessionKey = sessionKey,
                    project = project,
                    userPrompt = effectivePrompt,
                    plan = plan,
                    batch = orderedMissing.test,
                    provider = provider,
                    modelId = modelId,
                    profile = profile,
                    autoFallback = autoFallback,
                    isProEdition = loopGenerationEnabled,
                    dynamicFrameworkTemplatesEnabled = dynamicFrameworkTemplatesEnabled,
                    existingContext = existingContext,
                    onFileWritten = { p, b -> existingContext[p] = b }
                )
            }
            completeAndroidSkeletonIfApplicable(sessionKey, project, framework)
            var (diagnostics, qualityReport) = runCombinedDiagnostics(project.id, framework)
            if (applyDeterministicAutoFixes(sessionKey, project.id, framework, diagnostics).isNotEmpty()) {
                val refreshedFix = runCombinedDiagnostics(project.id, framework)
                diagnostics = refreshedFix.first
                qualityReport = refreshedFix.second
            }
            var errors = diagnostics.filter { it.severity == DiagnosticSeverity.ERROR }
            var completedPasses = 1

            if (loopGenerationEnabled) {
                val loopOutcome = runProVerificationLoop(
                    sessionKey = sessionKey,
                    project = project,
                    plan = plan,
                    userPrompt = effectivePrompt,
                    provider = provider,
                    modelId = modelId,
                    profile = profile,
                    autoFallback = autoFallback,
                    maxPasses = effectiveMaxPasses,
                    dynamicFrameworkTemplatesEnabled = dynamicFrameworkTemplatesEnabled
                )
                diagnostics = loopOutcome.first
                errors = diagnostics.filter { it.severity == DiagnosticSeverity.ERROR }
                completedPasses = loopOutcome.second
                qualityReport = ProCodeQualityValidator.auditWorkspace(project.id, framework, storage, diagnostics)
            } else if (errors.isNotEmpty()) {
                repairStaticErrors(
                    sessionKey, project, errors, provider, modelId, profile, autoFallback,
                    dynamicFrameworkTemplatesEnabled = dynamicFrameworkTemplatesEnabled
                )
                val rechecked = runCombinedDiagnostics(project.id, framework)
                diagnostics = rechecked.first
                qualityReport = rechecked.second
                errors = diagnostics.filter { it.severity == DiagnosticSeverity.ERROR }
            }

            val (syncedEnvCount, syncedEndpoints) = syncProjectMetadataAndEnv(sessionKey, project.id, framework, qualityReport)
            if (syncedEnvCount > 0 || syncedEndpoints > 0) {
                val refreshed = runCombinedDiagnostics(project.id, framework)
                diagnostics = refreshed.first
                qualityReport = refreshed.second
                errors = diagnostics.filter { it.severity == DiagnosticSeverity.ERROR }
            }

            val warnings = diagnostics.filter { it.severity == DiagnosticSeverity.WARNING }
            updatePhase(sessionKey, "validate", PhaseState.COMPLETED, "Quality ${qualityReport.score}/100 · ${errors.size} errors")
            updatePhase(sessionKey, "build", PhaseState.IN_PROGRESS, "Committing continued build...")

            val buildMsg = when {
                loopGenerationEnabled && errors.isEmpty() -> "Pro Verified ($completedPasses/$effectiveMaxPasses) • ${qualityReport.score}/100"
                remoteBuildUrl.isNotBlank() && remoteBuildUrl.trim().startsWith("https://", ignoreCase = true) ->
                    "Remote runner configured • ${qualityReport.score}/100"
                remoteBuildUrl.isNotBlank() ->
                    "Remote runner blocked (HTTPS-only policy) • ${qualityReport.score}/100"
                else -> "Continued & Validated (${qualityReport.score}/100)"
            }
            repository.commitProject(project.id, "Continued autonomous build (${qualityReport.score}/100): ${project.name}")
            updatePhase(sessionKey, "build", PhaseState.COMPLETED, "Build continued cleanly")

            updateSession(sessionKey) {
                it.copy(
                    status = GenerationStatus.COMPLETED,
                    progressPercent = 100,
                    estimatedRemainingOps = 0,
                    diagnostics = diagnostics,
                    errorCount = errors.size,
                    warningCount = warnings.size,
                    loopPass = completedPasses,
                    qualityScore = qualityReport.score,
                    qualityLabel = qualityReport.label,
                    buildStatusText = buildMsg,
                    currentOperation = "Build continued — ${it.filesCreated} created, ${it.filesModified} updated",
                    logs = it.logs + "[DONE] Continued ${project.name} ($buildMsg)"
                )
            }
            val finalState = progressForKey(sessionKey)
            val summary = buildFinalReport(
                project = project,
                framework = framework,
                finalState = finalState,
                qualityReport = qualityReport,
                errorsCount = errors.size,
                warningsCount = warnings.size,
                syncedEndpoints = syncedEndpoints,
                syncedEnvCount = syncedEnvCount,
                completedPasses = completedPasses,
                effectiveMaxPasses = effectiveMaxPasses,
                loopGenerationEnabled = loopGenerationEnabled,
                buildMsg = buildMsg,
                actionVerb = "Continued"
            )
            storage.writeInternalMeta(project.id, "report.md", summary)
            val contDurationMs = (System.currentTimeMillis() - contStartMs).coerceAtLeast(1L)
            valdevra?.let { sdk ->
                sdk.codegen.recordBuildCompleted(
                    projectName = project.name,
                    tier = contExecProfile?.tier ?: GenerationTier.PRO_CLOUD,
                    filesGenerated = finalState.filesCreated + finalState.filesModified,
                    durationMs = contDurationMs,
                    parallelBatches = contExecProfile?.maxParallelBatches ?: 1,
                    qualityScore = qualityReport.score,
                    gatePassed = errors.isEmpty(),
                    autoRepairsApplied = finalState.autoRepairsCount,
                    skeletonFilesAdded = finalState.skeletonFilesCount
                )
                sdk.artifactRegistry.registerContent(
                    projectId = project.id,
                    path = ".aibuilder_meta/report.md",
                    kind = ArtifactKind.REPORT,
                    content = summary,
                    origin = "AutonomousBuilderEngine/continue",
                    summary = "Quality ${qualityReport.score}/100 · ${contDurationMs}ms"
                )
                sdk.eventBus.emit(
                    type = LifecycleEventType.BUILD_COMPLETED,
                    subject = project.name,
                    detail = "Continued build in ${contDurationMs}ms · Quality ${qualityReport.score}/100",
                    projectId = project.id,
                    success = errors.isEmpty()
                )
            }
            onStreamSummary(summary)
            Result.success(summary to finalState)
        } catch (ce: CancellationException) {
            markCancelled(sessionKey)
            throw ce
        } catch (e: Exception) {
            val errMsg = e.localizedMessage ?: "Continue build failed"
            valdevra?.eventBus?.emit(
                type = LifecycleEventType.BUILD_FAILED,
                subject = project.name,
                detail = errMsg,
                projectId = project.id,
                success = false
            )
            updateSession(sessionKey) {
                it.copy(
                    status = GenerationStatus.FAILED,
                    errorMessage = errMsg,
                    buildStatusText = "Failed",
                    currentOperation = "Continue failed: $errMsg"
                )
            }
            Result.failure(e)
        }
    }

    private suspend fun runProVerificationLoop(
        sessionKey: String,
        project: ProjectEntity,
        plan: GenerationPlan,
        userPrompt: String,
        provider: AiProviderType,
        modelId: String,
        profile: ResourceProfile,
        autoFallback: Boolean,
        maxPasses: Int,
        dynamicFrameworkTemplatesEnabled: Boolean = true
    ): Pair<List<BuildDiagnostic>, Int> {
        var (diagnostics, qualityReport) = runCombinedDiagnostics(project.id, plan.framework)
        var pass = 1
        var staleRounds = 0

        while (pass <= maxPasses) {
            awaitIfPaused(sessionKey)
            updateSession(sessionKey) {
                it.copy(
                    loopPass = pass,
                    maxLoopPasses = maxPasses,
                    qualityScore = qualityReport.score,
                    qualityLabel = qualityReport.label,
                    buildStatusText = "Pro Loop $pass/$maxPasses",
                    currentOperation = "Loop Pass $pass/$maxPasses — Auditing 100% completeness & quality (${qualityReport.score}/100)..."
                )
            }

            if (applyDeterministicAutoFixes(sessionKey, project.id, plan.framework, diagnostics).isNotEmpty()) {
                val refreshedFix = runCombinedDiagnostics(project.id, plan.framework)
                diagnostics = refreshedFix.first
                qualityReport = refreshedFix.second
            }

            val vcimkLoop = aiEngine.currentVcimkSettings()
            val errors = diagnostics.filter { it.severity == DiagnosticSeverity.ERROR }
            if (errors.isNotEmpty()) {
                if (!vcimkLoop.autoRepairEnabled) {
                    appendLog(sessionKey, "[SKIP] Auto-repair disabled in VCIM-K settings (${errors.size} error(s) left for manual review).")
                } else if (pass > vcimkLoop.maxAutoRepairs.coerceIn(1, 5)) {
                    appendLog(sessionKey, "[SKIP] Reached VCIM-K maxAutoRepairs limit (${vcimkLoop.maxAutoRepairs}).")
                } else {
                    appendLog(sessionKey, "[LOOP $pass/$maxPasses] Fixing ${errors.size} static/cross-file error(s)...")
                    repairStaticErrors(
                        sessionKey, project, errors, provider, modelId, profile, autoFallback,
                        dynamicFrameworkTemplatesEnabled = dynamicFrameworkTemplatesEnabled
                    )
                    val rechecked = runCombinedDiagnostics(project.id, plan.framework)
                    diagnostics = rechecked.first
                    qualityReport = rechecked.second
                }
            }

            val existingPaths = storage.listSourcePaths(project.id)
            val missingPlanned = ProLoopVerifier.findMissingPlannedFiles(plan.files, existingPaths)

            // Build context snapshot + compact symbol map for AI 100% completeness + Pro quality audit
            val inspectedFiles = linkedMapOf<String, String>()
            val contextLimit = if (profile == ResourceProfile.LOW_END) 6 else 14
            for (path in existingPaths.take(contextLimit)) {
                inspectedFiles[path] = storage.readFile(project.id, path, maxChars = 2600)
            }
            val symbolMap = indexer.buildSymbolMapSummary(
                indexer.extractSymbols(project.id, maxFiles = contextLimit * 2)
            )

            val auditPrompt = ProLoopVerifier.buildAuditPrompt(
                projectName = project.name,
                framework = plan.framework,
                userPrompt = userPrompt,
                fileContents = inspectedFiles,
                diagnostics = diagnostics,
                missingPlannedPaths = missingPlanned.map { it.path },
                symbolSummary = symbolMap,
                qualitySummaryBullets = qualityReport.summaryBullets
            )
            val auditProfile = valdevra?.codegen?.profileFor(
                providerId = provider.id,
                modelId = modelId,
                isOffline = provider.isOffline,
                isLowEndDevice = profile == ResourceProfile.LOW_END,
                isProLoop = true
            )
            val auditRaw = if (!vcimkLoop.selfReviewEnabled) {
                appendLog(sessionKey, "[SKIP] AI self-review audit disabled in VCIM-K settings.")
                ""
            } else {
                runCatching {
                    collectAiResponse(
                        sessionKey = sessionKey,
                        provider = provider,
                        request = AiRequest(
                            prompt = auditPrompt,
                            systemInstruction = "You are a strict Pro-app QA architect. Output strictly valid JSON.",
                            modelId = modelId,
                            jsonMode = true,
                            temperature = auditProfile?.planTemperature ?: 0.1,
                            maxTokens = auditProfile?.planMaxTokens ?: 4096,
                            freshContext = auditProfile?.useFreshOfflineContext ?: provider.isOffline,
                            taskTag = "autonomous_audit",
                            projectId = project.id
                        ),
                        profile = profile,
                        autoFallback = autoFallback,
                        respectRequestParams = auditProfile != null
                    )
                }.getOrDefault("")
            }

            val audit = ProLoopVerifier.parseAuditResponse(auditRaw)
            val currentErrors = diagnostics.filter { it.severity == DiagnosticSeverity.ERROR }

            val combinedTasks = (missingPlanned + audit.filesToFixOrAdd)
                .distinctBy { it.path }

            appendLog(
                sessionKey,
                "[LOOP $pass/$maxPasses] Completeness: ${audit.completionPercent}% · " +
                    "Errors: ${currentErrors.size} · Tasks: ${combinedTasks.size}"
            )

            if (currentErrors.isEmpty() &&
                missingPlanned.isEmpty() &&
                (audit.isProReady || (audit.completionPercent >= 98 && combinedTasks.isEmpty()))
            ) {
                appendLog(sessionKey, "[PRO-VERIFIED] Reached 100% completion with 0 errors on pass $pass.")
                return diagnostics to pass
            }

            if (combinedTasks.isEmpty()) {
                staleRounds++
                if (currentErrors.isEmpty() || staleRounds >= 2 || pass >= maxPasses) {
                    return diagnostics to pass
                }
            } else {
                staleRounds = 0
                if (pass >= maxPasses) {
                    generateBatch(
                        sessionKey = sessionKey,
                        project = project,
                        userPrompt = userPrompt,
                        plan = plan,
                        batch = combinedTasks,
                        provider = provider,
                        modelId = modelId,
                        profile = profile,
                        autoFallback = autoFallback,
                        isProEdition = true,
                        dynamicFrameworkTemplatesEnabled = dynamicFrameworkTemplatesEnabled,
                        existingContext = inspectedFiles
                    )
                    diagnostics = runCombinedDiagnostics(project.id, plan.framework).first
                    return diagnostics to pass
                }
                generateBatch(
                    sessionKey = sessionKey,
                    project = project,
                    userPrompt = userPrompt,
                    plan = plan,
                    batch = combinedTasks,
                    provider = provider,
                    modelId = modelId,
                    profile = profile,
                    autoFallback = autoFallback,
                    isProEdition = true,
                    dynamicFrameworkTemplatesEnabled = dynamicFrameworkTemplatesEnabled,
                    existingContext = inspectedFiles
                )
                val rechecked = runCombinedDiagnostics(project.id, plan.framework)
                diagnostics = rechecked.first
                qualityReport = rechecked.second
            }
            pass++
        }
        return diagnostics to pass.coerceAtMost(maxPasses)
    }

    private suspend fun repairStaticErrors(
        sessionKey: String,
        project: ProjectEntity,
        errors: List<BuildDiagnostic>,
        provider: AiProviderType,
        modelId: String,
        profile: ResourceProfile,
        autoFallback: Boolean,
        dynamicFrameworkTemplatesEnabled: Boolean = true
    ) {
        val vcimk = aiEngine.currentVcimkSettings()
        if (!vcimk.autoRepairEnabled) {
            appendLog(sessionKey, "[SKIP] Auto-repair disabled in VCIM-K settings.")
            return
        }
        val framework = FrameworkType.fromId(project.frameworkId)
        val targetPaths = errors.map { it.filePath }.distinct().take(8)
        val neighborContext = indexer.buildContextForQuery(project.id, targetPaths.joinToString(" "), profile)
        val symbolSummary = indexer.buildSymbolMapSummary(
            neighborContext.symbols,
            maxChars = if (profile == ResourceProfile.LOW_END) 1_400 else 2_600
        )
        val neighborSnippets = neighborContext.selectedFiles
            .filter { (p, _) -> p !in targetPaths }
            .take(4)

        val execProfile = valdevra?.codegen?.profileFor(
            providerId = provider.id,
            modelId = modelId,
            isOffline = provider.isOffline,
            isLowEndDevice = profile == ResourceProfile.LOW_END
        )
        val fileContentsMap = linkedMapOf<String, String>()
        targetPaths.forEach { path ->
            fileContentsMap[path] = storage.readFile(project.id, path, maxChars = 16_000)
        }
        val fixPrompt = if (valdevra != null && execProfile?.useCompactRepairWindow == true) {
            valdevra.codegen.buildCompactRepairPrompt(
                projectName = project.name,
                frameworkDisplayName = framework.displayName,
                issues = errors.take(10).map {
                    CompactRepairIssue(it.filePath, it.line, it.rule, it.message)
                },
                files = fileContentsMap,
                symbolSummary = symbolSummary,
                usePatchOutput = execProfile.tier != GenerationTier.OFFLINE_SMALL
            )
        } else {
            buildString {
                append("Fix these static & cross-file errors in '${project.name}' (${framework.displayName}, ${framework.language}):\n")
                errors.take(10).forEach { err ->
                    append("- ${err.filePath}:${err.line} [${err.rule}] -> ${err.message}\n")
                }
                append("\n").append(ProjectScaffolder.proGuidelinesFor(framework)).append("\n")
                if (dynamicFrameworkTemplatesEnabled) {
                    append(ProjectScaffolder.dynamicTemplateGuidanceFor(framework)).append("\n")
                }
                if (symbolSummary.isNotBlank()) {
                    append("\nWorkspace Indexed Symbols & Packages (match exact names):\n")
                    append(symbolSummary).append("\n")
                }
                if (neighborSnippets.isNotEmpty()) {
                    append("\nRelated neighboring modules for reference:\n")
                    neighborSnippets.forEach { (p, body) ->
                        append("--- $p ---\n${body.take(1_600)}\n\n")
                    }
                }
                append("\nFiles needing repair:\n")
                targetPaths.forEach { path ->
                    val fileBody = fileContentsMap[path].orEmpty().take(4_200)
                    append("--- $path ---\n$fileBody\n\n")
                }
                append(
                    "Output corrected files inside <file path=\"...\">...</file> blocks, or targeted <patch path=\"...\"><search>...</search><replace>...</replace></patch> hunks."
                )
            }
        }
        val fixText = collectAiResponse(
            sessionKey = sessionKey,
            provider = provider,
            request = AiRequest(
                prompt = fixPrompt,
                systemInstruction = "Fix all reported errors completely while preserving cross-file imports and signatures. Emit <file> or <patch> blocks.",
                modelId = modelId,
                temperature = execProfile?.codeTemperature ?: 0.2,
                maxTokens = execProfile?.maxOutputTokens ?: 6144,
                freshContext = execProfile?.useFreshOfflineContext ?: provider.isOffline,
                projectId = project.id,
                taskTag = "autonomous_repair"
            ),
            profile = profile,
            autoFallback = autoFallback,
            respectRequestParams = execProfile != null
        )
        applyResponseMutations(sessionKey, project.id, fixText, fallbackTargetPath = targetPaths.singleOrNull())
    }

    private suspend fun generateBatch(
        sessionKey: String,
        project: ProjectEntity,
        userPrompt: String,
        plan: GenerationPlan,
        batch: List<PlannedFileSpec>,
        provider: AiProviderType,
        modelId: String,
        profile: ResourceProfile,
        autoFallback: Boolean,
        isProEdition: Boolean = false,
        dynamicFrameworkTemplatesEnabled: Boolean = true,
        existingContext: Map<String, String> = emptyMap(),
        isRetryAttempt: Boolean = false,
        retryReason: String = "",
        onFileWritten: (String, String) -> Unit = { _, _ -> }
    ) {
        if (batch.isEmpty()) return
        val execProfile = valdevra?.codegen?.profileFor(
            providerId = provider.id,
            modelId = modelId,
            isOffline = provider.isOffline,
            isLowEndDevice = profile == ResourceProfile.LOW_END,
            isProLoop = isProEdition
        )
        val chunkSize = execProfile?.batchSize ?: if (provider.isOffline) 1 else if (profile == ResourceProfile.LOW_END) 2 else 3
        val parallelLanes = (execProfile?.maxParallelBatches ?: 1).coerceIn(1, 3)
        val spacingMs = execProfile?.minRequestSpacingMs ?: 0L
        val groups = batch.chunked(chunkSize)
        val contextSnapshot = existingContext.toMap()
        val semaphore = Semaphore(parallelLanes)
        val writtenLock = Any()

        coroutineScope {
            groups.mapIndexed { groupIdx, group ->
                async {
                    if (spacingMs > 0L && groupIdx > 0) {
                        delay(spacingMs * groupIdx.coerceAtMost(4))
                    }
                    semaphore.withPermit {
                        awaitIfPaused(sessionKey)
                        val fileList = group.joinToString("\n") { "- ${it.path}: ${it.purpose}" }
                        appendLog(sessionKey, "[GEN] Generating: ${group.joinToString { it.path }}")
                        updateSession(sessionKey) { it.copy(currentFile = group.first().path) }

                        val symbolBudget = execProfile?.symbolBudgetChars ?: if (profile == ResourceProfile.LOW_END) 1_600 else 3_200
                        val symbolSummary = indexer.buildSymbolMapSummary(
                            indexer.extractSymbols(project.id, maxFiles = if (provider.isOffline || profile == ResourceProfile.LOW_END) 16 else 32),
                            maxChars = symbolBudget
                        )
                        val maxContextItems = if (provider.isOffline) 2 else if (profile == ResourceProfile.LOW_END) 4 else 8
                        val maxSnippetChars = execProfile?.snippetCharsPerFile ?: if (profile == ResourceProfile.LOW_END) 1_200 else 1_800
                        val rankedContext = if (valdevra != null) {
                            valdevra.codegen.rankContextFiles(
                                query = "$userPrompt ${group.joinToString(" ") { it.purpose }}",
                                targetPaths = group.map { it.path },
                                files = contextSnapshot,
                                limit = maxContextItems
                            )
                        } else {
                            contextSnapshot.entries.toList().takeLast(maxContextItems).map { it.key to it.value }
                        }

                        val prompt = buildString {
                            append("Project: ${plan.projectName} (${plan.framework.displayName}, ${plan.framework.language})\n")
                            append("Goal: $userPrompt\n")
                            append(ProjectScaffolder.proGuidelinesFor(plan.framework)).append("\n")
                            if (dynamicFrameworkTemplatesEnabled) {
                                append(ProjectScaffolder.dynamicTemplateGuidanceFor(plan.framework, userPrompt)).append("\n")
                            }
                            if (isProEdition) {
                                append(ProLoopVerifier.PRO_ARCHITECTURE_DIRECTIVE).append("\n")
                            }
                            if (plan.dependencies.isNotEmpty()) {
                                append("Dependencies: ${plan.dependencies.joinToString(", ")}\n")
                            }
                            if (plan.files.isNotEmpty()) {
                                append("All planned files: ${plan.files.joinToString(", ") { it.path }}\n")
                            }
                            if (symbolSummary.isNotBlank()) {
                                append("\nAlready generated symbols & packages (use exact names & imports):\n")
                                append(symbolSummary).append("\n")
                            }
                            if (rankedContext.isNotEmpty()) {
                                append("\nRelevant existing project files:\n")
                                rankedContext.forEach { (p, body) ->
                                    append("--- $p ---\n").append(body.take(maxSnippetChars)).append("\n\n")
                                }
                            }
                            append("\nGenerate complete, production-ready code for ONLY these files:\n$fileList\n\n")
                            append(
                                if (isRetryAttempt && group.size == 1 && valdevra != null) {
                                    valdevra.codegen.buildRetryDirective(
                                        targetPath = group.first().path,
                                        language = plan.framework.language,
                                        failureReason = retryReason.ifBlank { "omitted in multi-file batch" }
                                    )
                                } else {
                                    valdevra?.codegen?.buildCompactFileDirective(
                                        targetPaths = group.map { it.path },
                                        language = plan.framework.language,
                                        tier = execProfile?.tier ?: GenerationTier.PRO_CLOUD
                                    ) ?: """
                                        Format EVERY file strictly as:
                                        <file path="exact/relative/path.ext">
                                        ...complete valid file contents without markdown fences...
                                        </file>
                                    """.trimIndent()
                                }
                            )
                        }

                        val response = collectAiResponse(
                            sessionKey = sessionKey,
                            provider = provider,
                            request = AiRequest(
                                prompt = prompt,
                                systemInstruction = if (isProEdition) {
                                    "You are a principal ${plan.framework.language} engineer building a commercial Pro version. Write clean, complete, compilable, bug-free code with zero placeholders or TODOs."
                                } else {
                                    "You are a senior ${plan.framework.language} engineer. Write clean, complete, compilable, cohesive code with zero placeholders."
                                },
                                modelId = modelId,
                                temperature = if (isRetryAttempt) 0.1 else (execProfile?.codeTemperature ?: 0.25),
                                maxTokens = execProfile?.maxOutputTokens ?: if (provider.isOffline) 2048 else 6144,
                                freshContext = execProfile?.useFreshOfflineContext ?: provider.isOffline,
                                taskTag = if (isRetryAttempt) "autonomous_retry" else "autonomous_batch",
                                projectId = project.id
                            ),
                            profile = profile,
                            autoFallback = autoFallback,
                            respectRequestParams = execProfile != null
                        )

                        val safeCallback: (String, String) -> Unit = { p, b ->
                            synchronized(writtenLock) { onFileWritten(p, b) }
                        }
                        val mutations = applyResponseMutations(
                            sessionKey = sessionKey,
                            projectId = project.id,
                            rawResponse = response,
                            fallbackTargetPath = group.singleOrNull()?.path,
                            onFileWritten = safeCallback
                        )
                        val writtenPaths = (mutations.filesWritten + mutations.filesPatchedPaths).toMutableSet()

                        // Retry any files in a multi-file batch that the model omitted (max 1 focused retry)
                        if (!isRetryAttempt && group.size > 1) {
                            val missingFromGroup = group.filter { it.path !in writtenPaths }
                            for (missingSpec in missingFromGroup) {
                                awaitIfPaused(sessionKey)
                                appendLog(sessionKey, "[RETRY] Generating omitted file ${missingSpec.path}...")
                                generateBatch(
                                    sessionKey = sessionKey,
                                    project = project,
                                    userPrompt = userPrompt,
                                    plan = plan,
                                    batch = listOf(missingSpec),
                                    provider = provider,
                                    modelId = modelId,
                                    profile = ResourceProfile.LOW_END.takeIf { profile == ResourceProfile.LOW_END } ?: profile,
                                    autoFallback = autoFallback,
                                    isProEdition = isProEdition,
                                    dynamicFrameworkTemplatesEnabled = dynamicFrameworkTemplatesEnabled,
                                    existingContext = contextSnapshot,
                                    isRetryAttempt = true,
                                    retryReason = "omitted from multi-file batch",
                                    onFileWritten = safeCallback
                                )
                            }
                        }

                        updateSession(sessionKey) {
                            it.copy(estimatedRemainingOps = (it.estimatedRemainingOps - group.size).coerceAtLeast(1))
                        }
                    }
                }
            }.awaitAll()
        }
    }

    private suspend fun collectAiResponse(
        sessionKey: String,
        provider: AiProviderType,
        request: AiRequest,
        profile: ResourceProfile,
        autoFallback: Boolean,
        respectRequestParams: Boolean = false
    ): String {
        val sb = StringBuilder()
        val baseTokens = progressForKey(sessionKey).tokensGenerated
        var lastReportedTokens = baseTokens
        aiEngine.stream(provider, request, profile, autoFallback, respectRequestParams = respectRequestParams).collect { evt ->
            awaitIfPaused(sessionKey)
            when (evt) {
                is AiStreamEvent.Delta -> {
                    sb.append(evt.text)
                    val deltaTok = if (evt.estimatedTokens > 0) evt.estimatedTokens.toLong()
                        else (sb.length / 4).toLong()
                    val liveTotal = baseTokens + deltaTok
                    if (liveTotal - lastReportedTokens >= 16L) {
                        lastReportedTokens = liveTotal
                        updateSession(sessionKey) { curr ->
                            curr.copy(tokensGenerated = liveTotal)
                        }
                    }
                }
                is AiStreamEvent.Completed -> {
                    if (sb.isEmpty() && evt.fullText.isNotEmpty()) {
                        sb.append(evt.fullText)
                    }
                    val exactDelta = (evt.promptTokens + evt.completionTokens).toLong()
                        .coerceAtLeast((sb.length / 4).toLong())
                    updateSession(sessionKey) { curr ->
                        curr.copy(
                            tokensGenerated = baseTokens + exactDelta,
                            providerName = evt.providerUsed.displayName,
                            modelName = evt.modelUsed
                        )
                    }
                }
            }
        }
        return sb.toString()
    }

    private fun buildFinalReport(
        project: ProjectEntity,
        framework: FrameworkType,
        finalState: BuildProgressState,
        qualityReport: ProQualityReport,
        errorsCount: Int,
        warningsCount: Int,
        syncedEndpoints: Int,
        syncedEnvCount: Int,
        completedPasses: Int,
        effectiveMaxPasses: Int,
        loopGenerationEnabled: Boolean,
        buildMsg: String,
        actionVerb: String
    ): String = buildString {
        append("$actionVerb **${project.name}** (${framework.displayName})")
        if (loopGenerationEnabled) append(" — **Pro Edition**")
        append(".\n\n")
        append("• **Files created / modified:** ${finalState.filesCreated} created, ${finalState.filesModified} modified (${finalState.totalFiles} total)\n")
        append("• **Pro Readiness:** ${qualityReport.score}/100 (${qualityReport.label})\n")
        append("• **Automated Tests:** ${if (qualityReport.hasTests) "Included" else "Missing"} · **Docs:** ${if (qualityReport.hasReadme) "README.md present" else "Missing"}\n")
        if (loopGenerationEnabled) {
            append("• **Loop passes completed:** $completedPasses / $effectiveMaxPasses\n")
        }
        if (syncedEndpoints > 0 || syncedEnvCount > 0) {
            append("• **Workspace sync:** $syncedEndpoints API route(s), $syncedEnvCount env key(s)\n")
        }
        if (finalState.autoRepairsCount > 0 || finalState.skeletonFilesCount > 0) {
            append("• **Valdevra Zero-Token Acceleration:** ${finalState.autoRepairsCount} auto-repair(s), ${finalState.skeletonFilesCount} Android skeleton file(s)\n")
        }
        append("• **Tokens used:** ${finalState.tokensGenerated}\n")
        append("• **Validation:** $errorsCount errors, $warningsCount warnings\n")
        append("• **Build:** $buildMsg\n\n")
        append("Tap **Open Project** in the progress card to browse files, edit code, run terminal checks, or preview.")
    }

    internal suspend fun savePlanMeta(projectId: String, userPrompt: String, plan: GenerationPlan) {
        val root = JSONObject().apply {
            put("userPrompt", userPrompt)
            put("projectName", plan.projectName)
            put("description", plan.description)
            put("frameworkId", plan.framework.id)
            put("dependencies", JSONArray(plan.dependencies))
            put(
                "files",
                JSONArray().apply {
                    plan.files.forEach { f ->
                        put(
                            JSONObject().apply {
                                put("path", f.path)
                                put("purpose", f.purpose)
                                put("category", f.category)
                            }
                        )
                    }
                }
            )
        }
        storage.writeInternalMeta(projectId, "plan.json", root.toString())
    }

    internal suspend fun loadPlanMeta(project: ProjectEntity): Pair<String, GenerationPlan> {
        val framework = FrameworkType.fromId(project.frameworkId)
        val raw = storage.readInternalMeta(project.id, "plan.json")
        if (raw.isNotBlank()) {
            runCatching {
                val obj = JSONObject(raw)
                val prompt = obj.optString("userPrompt", "")
                val parsed = parseGenerationPlan(raw, project.name, framework)
                return prompt to parsed
            }
        }
        return "" to GenerationPlan(
            projectName = project.name,
            description = project.description,
            framework = framework,
            dependencies = emptyList(),
            files = defaultFilePlanFor(framework)
        )
    }

    internal fun partitionOrderedBatches(files: List<PlannedFileSpec>): OrderedPlanBatches {
        val config = files.filter { it.category.equals("config", ignoreCase = true) }
        val core = files.filter { it.category.equals("core", ignoreCase = true) }
        val api = files.filter { it.category.equals("api", ignoreCase = true) }
        val test = files.filter {
            it.category.equals("test", ignoreCase = true) ||
                (it.category.lowercase() !in setOf("config", "core", "api", "ui") &&
                    it.path.contains("test", ignoreCase = true))
        }
        val handled = (config + core + api + test).map { it.path }.toSet()
        val ui = files.filter { it.path !in handled }
        return OrderedPlanBatches(config = config, core = core, api = api, ui = ui, test = test)
    }

    internal fun parseGenerationPlan(
        raw: String,
        fallbackName: String,
        fallbackFramework: FrameworkType
    ): GenerationPlan {
        val jsonSlice = valdevra?.codegen?.extractJsonObject(raw) ?: run {
            val cleaned = raw.trim()
                .removePrefix("```json")
                .removePrefix("```")
                .removeSuffix("```")
                .trim()
            val jsonStart = cleaned.indexOf('{')
            val jsonEnd = cleaned.lastIndexOf('}')
            if (jsonStart >= 0 && jsonEnd > jsonStart) cleaned.substring(jsonStart, jsonEnd + 1) else cleaned
        }

        return runCatching {
            val obj = JSONObject(jsonSlice)
            val name = obj.optString("projectName").ifBlank { fallbackName }
            val desc = obj.optString("description").ifBlank { "Generated by AIBuilder Pro" }
            val fw = FrameworkType.coerceToAndroid(
                obj.optString("frameworkId").let {
                    if (it.isBlank()) fallbackFramework else FrameworkType.fromId(it)
                }
            )
            val depsArr = obj.optJSONArray("dependencies") ?: JSONArray()
            val deps = (0 until depsArr.length()).mapNotNull { depsArr.optString(it).takeIf(String::isNotBlank) }

            val filesArr = obj.optJSONArray("files") ?: JSONArray()
            val parsedFiles = (0 until filesArr.length()).mapNotNull { idx ->
                val fObj = filesArr.optJSONObject(idx) ?: return@mapNotNull null
                val path = ProjectScaffolder.normalizeParsedPath(fObj.optString("path"))
                if (path.isBlank()) null else PlannedFileSpec(
                    path = path,
                    purpose = fObj.optString("purpose", "Project file"),
                    category = fObj.optString("category", "core")
                )
            }.distinctBy { it.path }.toMutableList()
            if (parsedFiles.isEmpty()) throw IllegalStateException("Empty file plan")

            // Enforce Pro standards: guarantee a test suite and README.md in every generated plan
            val defaults = defaultFilePlanFor(fw)
            val hasTest = parsedFiles.any {
                it.category.equals("test", ignoreCase = true) || it.path.contains("test", ignoreCase = true)
            }
            if (!hasTest) {
                defaults.firstOrNull { it.category == "test" }?.let { testSpec ->
                    if (parsedFiles.none { it.path.equals(testSpec.path, ignoreCase = true) }) {
                        parsedFiles.add(testSpec)
                    }
                }
            }
            val hasReadme = parsedFiles.any { it.path.equals("README.md", ignoreCase = true) }
            if (!hasReadme) {
                defaults.firstOrNull { it.path.equals("README.md", ignoreCase = true) }?.let {
                    parsedFiles.add(it)
                }
            }

            GenerationPlan(name, desc, fw, deps, parsedFiles)
        }.getOrElse {
            GenerationPlan(
                projectName = fallbackName,
                description = "Autonomous ${fallbackFramework.displayName} application",
                framework = fallbackFramework,
                dependencies = emptyList(),
                files = defaultFilePlanFor(fallbackFramework)
            )
        }
    }

    internal fun defaultFilePlanFor(framework: FrameworkType): List<PlannedFileSpec> = when (framework) {
        FrameworkType.VANILLA_WEB -> listOf(
            PlannedFileSpec("index.html", "Main semantic HTML5 entry point", "ui"),
            PlannedFileSpec("styles/main.css", "Responsive modern CSS design tokens and layout", "ui"),
            PlannedFileSpec("scripts/app.js", "Interactive application logic and state", "core"),
            PlannedFileSpec("tests/app.test.js", "Automated unit checks for state and DOM helpers", "test"),
            PlannedFileSpec("README.md", "Project documentation and usage", "config")
        )
        FrameworkType.REACT, FrameworkType.NEXTJS, FrameworkType.VUE, FrameworkType.SVELTE,
        FrameworkType.ANGULAR, FrameworkType.SOLIDJS, FrameworkType.ASTRO, FrameworkType.NUXT -> listOf(
            PlannedFileSpec("package.json", "Project dependencies and scripts", "config"),
            PlannedFileSpec(".env.example", "Frontend environment configuration template", "config"),
            PlannedFileSpec("index.html", "App HTML shell and root mount", "ui"),
            PlannedFileSpec("src/styles/main.css", "Design system styles and responsive grid", "ui"),
            PlannedFileSpec("src/services/api.js", "Typed API client and state service", "api"),
            PlannedFileSpec("src/App.jsx", "Root application component and routes", "ui"),
            PlannedFileSpec("src/App.test.jsx", "Component and service unit tests", "test"),
            PlannedFileSpec("README.md", "Setup and build instructions", "config")
        )
        FrameworkType.PYTHON_FASTAPI, FrameworkType.DJANGO, FrameworkType.FLASK -> listOf(
            PlannedFileSpec("requirements.txt", "Python dependencies", "config"),
            PlannedFileSpec(".env.example", "Backend environment variables template", "config"),
            PlannedFileSpec("app/main.py", "Application entry point, health check, and routes", "core"),
            PlannedFileSpec("app/routers/items.py", "REST API endpoints", "api"),
            PlannedFileSpec("app/models/schemas.py", "Data models and validation schemas", "core"),
            PlannedFileSpec("tests/test_api.py", "Pytest API integration tests", "test"),
            PlannedFileSpec("README.md", "API documentation", "config")
        )
        FrameworkType.NODE_EXPRESS, FrameworkType.NESTJS, FrameworkType.FASTIFY -> listOf(
            PlannedFileSpec("package.json", "Node.js dependencies and scripts", "config"),
            PlannedFileSpec(".env.example", "Server environment variables template", "config"),
            PlannedFileSpec("src/index.js", "Server bootstrap, health endpoint, and middleware", "core"),
            PlannedFileSpec("src/routes/api.js", "REST endpoints and handlers", "api"),
            PlannedFileSpec("src/services/store.js", "Service logic and data persistence", "core"),
            PlannedFileSpec("tests/api.test.js", "Automated API endpoint tests", "test"),
            PlannedFileSpec("README.md", "Server setup and endpoints guide", "config")
        )
        FrameworkType.FLUTTER -> listOf(
            PlannedFileSpec("pubspec.yaml", "Flutter dependencies and assets", "config"),
            PlannedFileSpec("lib/main.dart", "Material 3 application entry point", "ui"),
            PlannedFileSpec("lib/models/item.dart", "Domain models", "core"),
            PlannedFileSpec("lib/services/api_service.dart", "HTTP client and storage service", "api"),
            PlannedFileSpec("lib/screens/home_screen.dart", "Primary interactive screen", "ui"),
            PlannedFileSpec("test/widget_test.dart", "Flutter widget and state unit tests", "test"),
            PlannedFileSpec("README.md", "Flutter setup guide", "config")
        )
        FrameworkType.GO -> listOf(
            PlannedFileSpec("go.mod", "Go module definition", "config"),
            PlannedFileSpec(".env.example", "Service environment configuration", "config"),
            PlannedFileSpec("cmd/server/main.go", "HTTP server entry point", "core"),
            PlannedFileSpec("internal/handlers/routes.go", "API handlers", "api"),
            PlannedFileSpec("internal/handlers/routes_test.go", "Go HTTP handler unit tests", "test"),
            PlannedFileSpec("README.md", "Run and test guide", "config")
        )
        FrameworkType.RUST -> listOf(
            PlannedFileSpec("Cargo.toml", "Rust crate dependencies", "config"),
            PlannedFileSpec(".env.example", "Service environment configuration", "config"),
            PlannedFileSpec("src/main.rs", "Application entry point", "core"),
            PlannedFileSpec("src/routes.rs", "Service handlers", "api"),
            PlannedFileSpec("tests/integration_test.rs", "Rust integration tests", "test"),
            PlannedFileSpec("README.md", "Cargo build and test guide", "config")
        )
        FrameworkType.PHP_LARAVEL -> listOf(
            PlannedFileSpec("composer.json", "Composer dependencies and autoloading", "config"),
            PlannedFileSpec(".env.example", "Laravel environment configuration", "config"),
            PlannedFileSpec("routes/api.php", "API route definitions", "api"),
            PlannedFileSpec("app/Http/Controllers/ItemController.php", "REST controller", "core"),
            PlannedFileSpec("app/Models/Item.php", "Eloquent domain model", "core"),
            PlannedFileSpec("tests/Feature/ItemApiTest.php", "PHPUnit API feature tests", "test"),
            PlannedFileSpec("README.md", "Laravel setup guide", "config")
        )
        FrameworkType.CSHARP_DOTNET -> listOf(
            PlannedFileSpec("App.csproj", ".NET project configuration", "config"),
            PlannedFileSpec("Program.cs", "Application entry point and DI setup", "core"),
            PlannedFileSpec("Services/AppService.cs", "Core business service", "api"),
            PlannedFileSpec("Tests/AppServiceTests.cs", "xUnit service unit tests", "test"),
            PlannedFileSpec("README.md", ".NET run and test guide", "config")
        )
        FrameworkType.CPP -> listOf(
            PlannedFileSpec("CMakeLists.txt", "CMake build configuration", "config"),
            PlannedFileSpec("src/main.cpp", "C++ application entry point", "core"),
            PlannedFileSpec("include/app.hpp", "Core module header", "core"),
            PlannedFileSpec("tests/app_test.cpp", "C++ unit tests", "test"),
            PlannedFileSpec("README.md", "CMake build guide", "config")
        )
        FrameworkType.SWIFT -> listOf(
            PlannedFileSpec("Package.swift", "Swift Package Manager manifest", "config"),
            PlannedFileSpec("Sources/App/ContentView.swift", "Primary SwiftUI interface", "ui"),
            PlannedFileSpec("Sources/App/AppApp.swift", "SwiftUI application entry point", "core"),
            PlannedFileSpec("Tests/AppTests/AppTests.swift", "XCTest unit tests", "test"),
            PlannedFileSpec("README.md", "Swift build guide", "config")
        )
        FrameworkType.UNITY -> listOf(
            PlannedFileSpec("Assets/Scripts/GameManager.cs", "Core Unity game loop manager", "core"),
            PlannedFileSpec("Assets/Scripts/PlayerController.cs", "Player input and physics controller", "ui"),
            PlannedFileSpec("Tests/EditMode/GameManagerTests.cs", "Unity EditMode unit tests", "test"),
            PlannedFileSpec("README.md", "Unity scene setup guide", "config")
        )
        FrameworkType.GODOT -> listOf(
            PlannedFileSpec("project.godot", "Godot project configuration", "config"),
            PlannedFileSpec("scripts/main.gd", "Main scene GDScript controller", "core"),
            PlannedFileSpec("scripts/player.gd", "Player node script", "ui"),
            PlannedFileSpec("tests/test_main.gd", "Godot unit tests", "test"),
            PlannedFileSpec("README.md", "Godot run guide", "config")
        )
        FrameworkType.ANDROID_JAVA -> listOf(
            PlannedFileSpec("app/build.gradle", "Gradle build configuration", "config"),
            PlannedFileSpec("app/src/main/AndroidManifest.xml", "Android manifest and permissions", "config"),
            PlannedFileSpec("app/src/main/java/com/app/MainActivity.java", "Main Activity entry point", "ui"),
            PlannedFileSpec("app/src/main/java/com/app/data/Repository.java", "Data repository", "api"),
            PlannedFileSpec("app/src/test/java/com/app/RepositoryTest.java", "JUnit repository tests", "test"),
            PlannedFileSpec("README.md", "Android Java setup guide", "config")
        )
        else -> listOf(
            PlannedFileSpec("app/build.gradle.kts", "Gradle build configuration and dependencies", "config"),
            PlannedFileSpec("app/src/main/AndroidManifest.xml", "Android manifest and permissions", "config"),
            PlannedFileSpec("app/src/main/java/com/app/data/Repository.kt", "Data repository and models", "api"),
            PlannedFileSpec("app/src/main/java/com/app/viewmodel/MainViewModel.kt", "MVVM state management", "core"),
            PlannedFileSpec("app/src/main/java/com/app/ui/theme/Theme.kt", "Material 3 theme and typography", "ui"),
            PlannedFileSpec("app/src/main/java/com/app/ui/screens/HomeScreen.kt", "Material 3 Compose interface", "ui"),
            PlannedFileSpec("app/src/main/java/com/app/MainActivity.kt", "Application entry point", "ui"),
            PlannedFileSpec("app/src/test/java/com/app/MainViewModelTest.kt", "ViewModel & Repository unit tests", "test"),
            PlannedFileSpec("README.md", "Architecture and setup guide", "config")
        )
    }
}
