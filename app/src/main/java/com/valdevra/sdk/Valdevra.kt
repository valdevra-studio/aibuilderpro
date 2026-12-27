package com.valdevra.sdk

import android.content.Context
import com.example.core.ai.AiRequest
import com.example.core.ai.AiStreamEvent
import com.example.core.ai.UnifiedAiEngine
import com.example.core.common.AiProviderType
import com.example.core.common.DiagnosticSeverity
import com.example.core.common.FrameworkType
import com.example.core.common.HardwareMonitor
import com.example.core.common.ResourceProfile
import com.example.core.database.AppDatabase
import com.example.core.database.ProjectEntity
import com.example.core.database.StudioRepository
import com.example.core.storage.ProjectIndexer
import com.example.core.storage.StaticAnalyzer
import com.example.core.storage.WorkspaceStorage
import com.example.core.tools.AgentToolExecutor
import com.example.core.tools.ToolExecutionResult
import com.valdevra.sdk.agent.InMemoryValdevraAgentBackend
import com.valdevra.sdk.agent.ValdevraAgentBackend
import com.valdevra.sdk.agent.ValdevraAgentEvaluator
import com.valdevra.sdk.agent.ValdevraAgentRegistry
import com.valdevra.sdk.artifacts.ArtifactKind
import com.valdevra.sdk.artifacts.ValdevraArtifactRegistry
import com.valdevra.sdk.ci.RemoteBuildAdapter
import com.valdevra.sdk.ci.RemoteBuildRequest
import com.valdevra.sdk.ci.RemoteBuildResponse
import com.valdevra.sdk.ci.UnconfiguredRemoteBuildAdapter
import com.valdevra.sdk.codegen.ValdevraCodegenEngine
import com.valdevra.sdk.config.ValdevraConfigurationCenter
import com.valdevra.sdk.config.ValdevraSettingsRegistry
import com.valdevra.sdk.core.AgentCapability
import com.valdevra.sdk.discovery.ValdevraModelCatalog
import com.valdevra.sdk.discovery.ValdevraProviderDescriptor
import com.valdevra.sdk.intelligence.ValdevraKnowledgeEngine
import com.valdevra.sdk.hooks.LifecycleEventType
import com.valdevra.sdk.hooks.ValdevraEventBus
import com.valdevra.sdk.patch.PatchApplicationResult
import com.valdevra.sdk.patch.PatchRequest
import com.valdevra.sdk.patch.PatchSnapshot
import com.valdevra.sdk.patch.ValdevraSafePatchEngine
import com.valdevra.sdk.session.ValdevraSessionManager
import com.valdevra.sdk.session.ValdevraSessionStatus
import com.valdevra.sdk.preview.PreviewInspectionReport
import com.valdevra.sdk.preview.ValdevraPreviewEngine
import com.valdevra.sdk.testing.QualityGateReport
import com.valdevra.sdk.testing.ReleaseBuildEvidence
import com.valdevra.sdk.testing.ReleaseGateReport
import com.valdevra.sdk.testing.ValdevraQualityGate
import com.valdevra.sdk.testing.ValdevraReleaseGate
import com.valdevra.sdk.core.AgentDefinition
import com.valdevra.sdk.core.AgentEvaluationReport
import com.valdevra.sdk.core.AgentMemoryMode
import com.valdevra.sdk.core.AgentPermission
import com.valdevra.sdk.core.AgentTestCase
import com.valdevra.sdk.core.AgentTestCategory
import com.valdevra.sdk.core.ValdevraResult
import com.valdevra.sdk.core.ValdevraSdkInfo
import com.valdevra.sdk.core.ValdevraSecurityPolicy
import com.valdevra.sdk.memory.InMemoryValdevraMemoryBackend
import com.valdevra.sdk.memory.MemoryScope
import com.valdevra.sdk.memory.ValdevraMemoryBackend
import com.valdevra.sdk.memory.ValdevraMemoryStore
import com.valdevra.sdk.observability.TraceEventKind
import com.valdevra.sdk.observability.ValdevraObservability
import com.valdevra.sdk.planner.RequirementAnalysis
import com.valdevra.sdk.planner.ValdevraRequirementAnalyzer
import com.valdevra.sdk.orchestration.OrchestrationConfig
import com.valdevra.sdk.orchestration.OrchestrationReport
import com.valdevra.sdk.orchestration.OrchestrationTask
import com.valdevra.sdk.orchestration.ValdevraOrchestrator
import com.valdevra.sdk.persistence.RoomValdevraAgentBackend
import com.valdevra.sdk.persistence.RoomValdevraMemoryBackend
import com.valdevra.sdk.persistence.RoomValdevraPluginStateBackend
import com.valdevra.sdk.persistence.RoomValdevraWorkflowBackend
import com.valdevra.sdk.plugins.InMemoryPluginStateBackend
import com.valdevra.sdk.plugins.ValdevraPluginRegistry
import com.valdevra.sdk.plugins.ValdevraPluginStateBackend
import com.valdevra.sdk.plugins.ValdevraToolRegistry
import com.valdevra.sdk.routing.ModelRoutingDecision
import com.valdevra.sdk.routing.ModelRoutingRequest
import com.valdevra.sdk.routing.ValdevraModelRouter
import com.valdevra.sdk.routing.ValdevraUsageTracker
import com.valdevra.sdk.security.SecurityAuditReport
import com.valdevra.sdk.security.ValdevraSecurityAuditor
import com.valdevra.sdk.templates.BuildEnvironmentCapabilities
import com.valdevra.sdk.templates.NativeAndroidTemplate
import com.valdevra.sdk.templates.ValdevraBuildEnvDetector
import com.valdevra.sdk.templates.ValdevraTemplateCatalog
import com.valdevra.sdk.workflow.InMemoryValdevraWorkflowBackend
import com.valdevra.sdk.workflow.ValdevraWorkflowBackend
import com.valdevra.sdk.workflow.ValdevraWorkflowEngine
import com.valdevra.sdk.workflow.WorkflowDefinition
import com.valdevra.sdk.workflow.WorkflowExecutionReport
import com.valdevra.sdk.workflow.WorkflowNode
import com.valdevra.sdk.workflow.WorkflowNodeType
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.json.JSONObject

data class AgentRunOutcome(
    val output: String,
    val providerId: String,
    val modelId: String,
    val promptTokens: Int,
    val completionTokens: Int,
    val latencyMs: Long,
    val routeDecision: ModelRoutingDecision
)

data class WorkspaceAutoRepairResult(
    val projectId: String,
    val scannedFiles: Int,
    val repairedFiles: Map<String, List<String>>
) {
    val modifiedFileCount: Int get() = repairedFiles.size
    val totalFixesApplied: Int get() = repairedFiles.values.sumOf { it.size }
}

/**
 * Flagship public entry point for the Valdevra Android Studio SDK.
 * Designed for both AIBuilder Pro and third-party Android Kotlin hosts.
 */
class Valdevra private constructor(
    val context: Context,
    val securityPolicy: ValdevraSecurityPolicy,
    val observability: ValdevraObservability,
    val memoryStore: ValdevraMemoryStore,
    val agentRegistry: ValdevraAgentRegistry,
    val agentEvaluator: ValdevraAgentEvaluator,
    val workflowEngine: ValdevraWorkflowEngine,
    val toolRegistry: ValdevraToolRegistry,
    val pluginRegistry: ValdevraPluginRegistry,
    val orchestrator: ValdevraOrchestrator,
    val remoteBuildAdapter: RemoteBuildAdapter,
    val safePatchEngine: ValdevraSafePatchEngine,
    val artifactRegistry: ValdevraArtifactRegistry,
    val eventBus: ValdevraEventBus,
    val sessionManager: ValdevraSessionManager,
    private val aiEngine: UnifiedAiEngine?,
    private val toolExecutor: AgentToolExecutor?,
    private val repository: StudioRepository?,
    private val storage: WorkspaceStorage?,
    private val analyzer: StaticAnalyzer?,
    private val indexer: ProjectIndexer?,
    private val hardwareMonitor: HardwareMonitor?
) {
    val usageTracker: ValdevraUsageTracker = ValdevraUsageTracker()
    val codegen: ValdevraCodegenEngine = ValdevraCodegenEngine(securityPolicy)
    val configurationCenter: ValdevraConfigurationCenter = ValdevraConfigurationCenter()
    private val hydrateMutex = Mutex()
    @Volatile
    private var hydrated = false

    suspend fun ensureHydrated() {
        if (hydrated) return
        hydrateMutex.withLock {
            if (hydrated) return
            memoryStore.hydrate()
            agentRegistry.hydrate()
            workflowEngine.hydrate()
            pluginRegistry.hydrate()
            hydrated = true
            observability.record(
                kind = TraceEventKind.PLUGIN_OP,
                title = "${ValdevraSdkInfo.SDK_NAME} ready",
                detail = "v${ValdevraSdkInfo.SDK_VERSION} · ${agentRegistry.agents.value.size} agents, ${workflowEngine.workflows.value.size} workflows, ${pluginRegistry.plugins.value.size} plugins"
            )
        }
    }

    fun detectBuildEnvironment(): BuildEnvironmentCapabilities {
        val hw = hardwareMonitor?.snapshot()
            ?: com.example.core.common.DeviceHardwareStatus(
                availableRamMb = 0L,
                totalRamMb = 0L,
                isLowMemory = false,
                cpuCores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1),
                thermalLevel = "Unknown",
                isThermalThrottled = false,
                batteryPercent = 100,
                isCharging = false,
                isOnline = true,
                recommendedProfile = ResourceProfile.BALANCED
            )
        return ValdevraBuildEnvDetector.detect(hw)
    }

    fun listTemplates(): List<NativeAndroidTemplate> = ValdevraTemplateCatalog.templates()

    fun listProviders(): List<ValdevraProviderDescriptor> = ValdevraModelCatalog.builtInProviders()

    suspend fun runQualityGate(projectId: String): QualityGateReport {
        val ws = storage ?: return ValdevraQualityGate.evaluate(projectId, emptyMap())
        val paths = ws.listSourcePaths(projectId).take(160)
        val fileContents = buildMap {
            paths.forEach { rel ->
                runCatching { ws.readFile(projectId, rel, maxChars = 40_000) }
                    .getOrNull()
                    ?.let { put(rel, it) }
            }
        }
        val report = ValdevraQualityGate.evaluate(projectId, fileContents)
        observability.record(
            kind = TraceEventKind.EVALUATION,
            title = "Quality gate: $projectId",
            detail = "${report.passedCount}/${report.totalCount} checks · gatePassed=${report.gatePassed}",
            success = report.gatePassed
        )
        return report
    }

    private val releaseEvidenceJson = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private suspend fun readWorkspaceFilesForEvaluation(projectId: String): Map<String, String> {
        val ws = storage ?: return emptyMap()
        return buildMap {
            ws.listSourcePaths(projectId).take(160).forEach { rel ->
                runCatching { ws.readFile(projectId, rel, maxChars = 40_000) }
                    .getOrNull()
                    ?.let { put(rel, it) }
            }
        }
    }

    /**
     * Loads persisted external build/test/signing evidence for [projectId], if recorded.
     */
    suspend fun loadReleaseEvidence(projectId: String): ReleaseBuildEvidence {
        val ws = storage ?: return ReleaseBuildEvidence()
        val raw = runCatching { ws.readInternalMeta(projectId, "release_evidence.json") }.getOrDefault("")
        if (raw.isBlank()) return ReleaseBuildEvidence()
        return runCatching {
            releaseEvidenceJson.decodeFromString<ReleaseBuildEvidence>(raw)
        }.getOrDefault(ReleaseBuildEvidence())
    }

    /**
     * Persists verifiable external build/test/signing evidence for [projectId], stamping
     * the current workspace SHA-256 fingerprint so subsequent edits automatically mark it stale.
     */
    suspend fun recordReleaseEvidence(
        projectId: String,
        evidence: ReleaseBuildEvidence
    ): ReleaseBuildEvidence {
        val ws = storage
        val stamped = evidence.copy(
            sourceFingerprint = evidence.sourceFingerprint.ifBlank {
                ValdevraReleaseGate.computeSourceFingerprint(readWorkspaceFilesForEvaluation(projectId))
            },
            recordedAtMs = if (evidence.recordedAtMs > 0L) evidence.recordedAtMs else System.currentTimeMillis()
        )
        if (ws != null) {
            ws.writeInternalMeta(
                projectId,
                "release_evidence.json",
                releaseEvidenceJson.encodeToString(stamped)
            )
        }
        observability.record(
            kind = TraceEventKind.EVALUATION,
            title = "Release evidence recorded: $projectId",
            detail = "build=${stamped.buildSucceeded} · tests=${stamped.testsPassed} · signed=${stamped.signedArtifactVerified} · fp=${stamped.sourceFingerprint}",
            success = stamped.buildSucceeded
        )
        return stamped
    }

    /**
     * Clears persisted release evidence so the project resets honestly to GENERATED.
     */
    suspend fun clearReleaseEvidence(projectId: String) {
        storage?.writeInternalMeta(projectId, "release_evidence.json", "")
        observability.record(
            kind = TraceEventKind.EVALUATION,
            title = "Release evidence cleared: $projectId",
            detail = "Reset release lifecycle gate to GENERATED.",
            success = true
        )
    }

    /**
     * Evaluates the four mandatory production release gates
     * (GENERATED -> BUILD_VERIFIED -> TEST_VERIFIED -> RELEASE_READY) honestly.
     * When [evidence] is null, any persisted evidence for [projectId] is loaded and checked
     * against the current source fingerprint to catch stale builds.
     */
    suspend fun evaluateReleaseGate(
        projectId: String,
        evidence: ReleaseBuildEvidence? = null,
        minTargetApi: Int = 35
    ): ReleaseGateReport {
        val projectName = repository?.getProject(projectId)?.name?.takeIf { it.isNotBlank() } ?: projectId
        val fileContents = readWorkspaceFilesForEvaluation(projectId)
        val effectiveEvidence = evidence ?: loadReleaseEvidence(projectId)
        val report = ValdevraReleaseGate.evaluate(
            projectId = projectId,
            projectName = projectName,
            files = fileContents,
            evidence = effectiveEvidence,
            minTargetApi = minTargetApi
        )
        observability.record(
            kind = TraceEventKind.EVALUATION,
            title = "Release gate: $projectName",
            detail = "Status=${report.currentStatus.name} · QG=${report.qualityGate.passedCount}/${report.qualityGate.totalCount}${if (report.evidenceStale) " · STALE" else ""}",
            success = report.isReleaseReady
        )
        return report
    }

    /**
     * Inspects workspace Compose previews, screen targets, and honest runtime/device preview capabilities.
     */
    suspend fun inspectPreview(
        projectId: String,
        buildVerified: Boolean? = null,
        installVerified: Boolean? = null
    ): PreviewInspectionReport {
        val fileContents = readWorkspaceFilesForEvaluation(projectId)
        val effectiveBuildVerified: Boolean
        val effectiveInstallVerified: Boolean
        if (buildVerified == null || installVerified == null) {
            val saved = loadReleaseEvidence(projectId)
            val fp = ValdevraReleaseGate.computeSourceFingerprint(fileContents)
            val fresh = saved.buildSucceeded && (saved.sourceFingerprint.isBlank() || saved.sourceFingerprint == fp)
            effectiveBuildVerified = buildVerified ?: fresh
            effectiveInstallVerified = installVerified ?: (fresh && saved.installVerified)
        } else {
            effectiveBuildVerified = buildVerified
            effectiveInstallVerified = installVerified
        }
        val env = detectBuildEnvironment()
        return ValdevraPreviewEngine.inspect(
            projectId = projectId,
            files = fileContents,
            env = env,
            remoteBuildConfigured = remoteBuildAdapter.isConfigured,
            buildVerified = effectiveBuildVerified,
            installVerified = effectiveInstallVerified
        )
    }

    /**
     * Generates a single secret-redacted Markdown diagnostics bundle combining SDK counts,
     * build environment capabilities, optional Quality Gate results, artifact manifest,
     * scoped memory snapshot, and recent observability traces.
     */
    suspend fun exportDiagnosticsBundleMarkdown(projectId: String? = null): String {
        ensureHydrated()
        val env = detectBuildEnvironment()
        val qualitySection = if (projectId != null && storage != null) {
            runQualityGate(projectId).toMarkdown().trim()
        } else {
            "_No active workspace selected; quality gate skipped._"
        }
        val releaseSection = if (projectId != null && storage != null) {
            evaluateReleaseGate(projectId).toMarkdown().trim()
        } else {
            "_No active workspace selected; release gate skipped._"
        }
        val previewSection = if (projectId != null && storage != null) {
            inspectPreview(projectId).toMarkdown().trim()
        } else {
            "_No active workspace selected; preview inspection skipped._"
        }
        val raw = buildString {
            appendLine("# ${ValdevraSdkInfo.SDK_NAME} Diagnostics Bundle")
            appendLine()
            appendLine("- **Version:** `${ValdevraSdkInfo.SDK_VERSION}`")
            appendLine("- **BOM Artifact:** `${ValdevraSdkInfo.BOM_ARTIFACT}`")
            appendLine("- **Registry:** ${agentRegistry.agents.value.size} agents · ${workflowEngine.workflows.value.size} workflows (${WorkflowNodeType.entries.size} node types) · ${pluginRegistry.plugins.value.size} plugins · ${toolRegistry.tools.value.size} tools · ${listTemplates().size} templates")
            val usageSummary = usageTracker.summarize(projectId = projectId)
            appendLine("- **Runtime:** ${sessionManager.sessions.value.size} session(s) · ${artifactRegistry.artifacts.value.size} artifact(s) · ${safePatchEngine.snapshots.value.size} safe patch(es) · ${eventBus.recentEvents.value.size} hook event(s)")
            appendLine("- **SDK Usage Tracker:** ${usageSummary.requestCount} req (${usageSummary.verifiedRequestCount} verified / ${usageSummary.estimatedRequestCount} est.) · ${usageSummary.promptTokens} in / ${usageSummary.completionTokens} out / ${usageSummary.cachedTokens} cached · est. $${"%.4f".format(usageSummary.estimatedTotalCostUsd)}")
            val healthEntries = usageTracker.providerHealth.value.values
            if (healthEntries.isNotEmpty()) {
                val healthStr = healthEntries.joinToString(" · ") { "${it.providerId}:${it.status.label}(${it.lastLatencyMs}ms)" }
                appendLine("- **Provider Health:** $healthStr")
            }
            appendLine("- **Build Environment:** ${env.deviceModel} (API ${env.androidApiLevel}) · ${env.recommendedBuildMode} · Remote CI: ${remoteBuildAdapter.origin.displayName} (configured=${remoteBuildAdapter.isConfigured})")
            appendLine("- **VCIM-K Config & Knowledge:** ${ValdevraSettingsRegistry.schemas.size} setting schemas (`Session > Project > Global > System Default`) · ${ValdevraKnowledgeEngine.records.size} specialist knowledge domains (curated retrieval references, NOT trained model weights) · ${configurationCenter.history().size} config change(s)")
            appendLine()
            appendLine(codegen.summaryMarkdown())
            appendLine()
            appendLine(qualitySection)
            appendLine()
            appendLine(releaseSection)
            appendLine()
            appendLine(previewSection)
            appendLine()
            appendLine(artifactRegistry.exportManifestMarkdown(projectId).trim())
            appendLine()
            appendLine(memoryStore.exportMarkdownReport(projectId).trim())
            appendLine()
            appendLine(observability.exportMarkdownReport().trim())
        }.trim()
        return securityPolicy.redactSecrets(raw)
    }

    /**
     * Records host app AI engine usage, provider health, and lifecycle events into the SDK
     * so Settings, Ecosystem Console, and diagnostics bundles stay live across the entire app.
     */
    fun recordHostAiCall(
        providerId: String,
        modelId: String,
        promptTokens: Long,
        completionTokens: Long,
        latencyMs: Long,
        success: Boolean,
        fallbackFromProviderId: String? = null,
        errorMessage: String? = null,
        projectId: String? = null,
        isVerifiedProviderUsage: Boolean = false
    ) {
        val safeErr = errorMessage?.let { securityPolicy.redactSecrets(it.take(180)) }
        usageTracker.recordProviderHealth(
            providerId = providerId,
            success = success,
            latencyMs = latencyMs,
            errorMessage = safeErr
        )
        if (success) {
            usageTracker.record(
                providerId = providerId,
                modelId = modelId,
                promptTokens = promptTokens,
                completionTokens = completionTokens,
                projectId = projectId,
                isVerifiedProviderUsage = isVerifiedProviderUsage
            )
        }
        if (fallbackFromProviderId != null && fallbackFromProviderId != providerId) {
            usageTracker.recordProviderHealth(
                providerId = fallbackFromProviderId,
                success = false,
                latencyMs = latencyMs,
                errorMessage = "Failed over to $providerId ($modelId)"
            )
            eventBus.emit(
                type = LifecycleEventType.PROVIDER_FAILOVER,
                subject = "$fallbackFromProviderId → $providerId",
                detail = "Switched to $modelId (${latencyMs}ms)",
                projectId = projectId,
                success = success
            )
        }
        observability.record(
            kind = TraceEventKind.MODEL_CALL,
            title = "Host AI: $providerId ($modelId)",
            detail = if (success) {
                "${promptTokens + completionTokens} tok (${if (isVerifiedProviderUsage) "verified" else "est."}) · ${latencyMs}ms"
            } else {
                "FAILED (${latencyMs}ms): ${safeErr ?: "error"}"
            },
            latencyMs = latencyMs,
            tokensEstimated = (promptTokens + completionTokens).coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
            success = success
        )
        eventBus.emit(
            type = LifecycleEventType.AI_REQUEST_COMPLETED,
            subject = "$providerId/$modelId",
            detail = if (success) "${promptTokens + completionTokens} tok · ${latencyMs}ms" else (safeErr ?: "failed"),
            projectId = projectId,
            success = success
        )
    }

    /**
     * Completes a native Android Kotlin/Compose workspace with any missing Gradle, Manifest,
     * resource, Theme, MainActivity, JUnit test, .gitignore, and README files without LLM calls.
     * Existing user/AI-written files are preserved verbatim unless a safe additive update
     * (INTERNET permission, exported attribute, or inferred dependency) is needed.
     */
    suspend fun completeAndroidProjectSkeleton(
        projectId: String,
        projectName: String = "",
        minSdk: Int = 24
    ): com.valdevra.sdk.codegen.SkeletonCompletionResult {
        val resolvedName = projectName.trim().ifBlank {
            repository?.getProject(projectId)?.name?.takeIf { it.isNotBlank() } ?: projectId
        }
        val ws = storage ?: return com.valdevra.sdk.codegen.SkeletonCompletionResult(
            filesToWrite = emptyMap(),
            addedPaths = emptyList(),
            updatedPaths = emptyList(),
            inferredDependencies = emptyList(),
            detectedPackage = "com.app.starter"
        )
        val existingPaths = ws.listSourcePaths(projectId)
        val snapshot = linkedMapOf<String, String>()
        existingPaths.take(150).forEach { path ->
            snapshot[path] = ws.readFile(projectId, path, maxChars = 60_000)
        }
        val result = codegen.completeAndroidSkeleton(resolvedName, snapshot, minSdk = minSdk)
        result.filesToWrite.forEach { (path, content) ->
            val valid = safePatchEngine.validatePath(path)
            if (valid is ValdevraResult.Success) {
                ws.writeFile(projectId, path, content, saveHistorySnapshot = true)
                artifactRegistry.registerContent(
                    projectId = projectId,
                    path = path,
                    kind = if (path.contains("/test/", ignoreCase = true) || path.endsWith("Test.kt", true)) {
                        ArtifactKind.TEST
                    } else {
                        ArtifactKind.SOURCE
                    },
                    content = content,
                    origin = "ValdevraAndroidProjectSynthesizer",
                    summary = if (path in result.addedPaths) "Synthesized Android skeleton file" else "Added inferred dependency/permission"
                )
            }
        }
        if (result.totalChanges > 0) {
            observability.record(
                kind = TraceEventKind.TOOL_CALL,
                title = "Skeleton Completed: $projectName",
                detail = "${result.addedPaths.size} added, ${result.updatedPaths.size} updated · deps=${result.inferredDependencies.size}",
                success = true
            )
            eventBus.emit(
                type = LifecycleEventType.ARTIFACT_REGISTERED,
                subject = projectName,
                detail = "Completed ${result.totalChanges} Android Studio project file(s) locally",
                projectId = projectId,
                success = true
            )
        }
        return result
    }

    /**
     * Zero-token deterministic cleanup & repair for generated source files.
     */
    fun autoRepairFileContent(
        path: String,
        rawContent: String
    ): com.valdevra.sdk.codegen.FileRepairOutcome = codegen.repairFile(path, rawContent)

    /**
     * Scans workspace source files and applies deterministic zero-token repairs
     * (strip think tags/prose/fences, insert missing JVM package headers, recover common
     * Kotlin/Compose imports, and close tiny 1–2 brace truncation deficits).
     */
    suspend fun autoRepairWorkspace(projectId: String): WorkspaceAutoRepairResult {
        val ws = storage ?: return WorkspaceAutoRepairResult(projectId, 0, emptyMap())
        val supportedExts = setOf("kt", "java", "kts", "js", "ts", "tsx", "jsx", "py", "xml", "json", "css")
        val targetPaths = ws.listSourcePaths(projectId)
            .filter { it.substringAfterLast('.', "").lowercase() in supportedExts }
            .take(160)
        val repaired = linkedMapOf<String, List<String>>()
        targetPaths.forEach { path ->
            if (safePatchEngine.validatePath(path) !is ValdevraResult.Success) return@forEach
            val original = runCatching { ws.readFile(projectId, path, maxChars = 80_000) }.getOrNull() ?: return@forEach
            if (original.isBlank()) return@forEach
            val outcome = codegen.repairFile(path, original)
            if (outcome.wasRepaired && outcome.content != original) {
                ws.writeFile(projectId, path, outcome.content, saveHistorySnapshot = true)
                repaired[path] = outcome.appliedFixes
                artifactRegistry.registerContent(
                    projectId = projectId,
                    path = path,
                    kind = if (path.contains("/test/", ignoreCase = true) || path.endsWith("Test.kt", true)) {
                        ArtifactKind.TEST
                    } else {
                        ArtifactKind.SOURCE
                    },
                    content = outcome.content,
                    origin = "ValdevraAutoRepair",
                    summary = outcome.appliedFixes.joinToString(", ")
                )
            }
        }
        if (repaired.isNotEmpty()) {
            val totalFixes = repaired.values.sumOf { it.size }
            observability.record(
                kind = TraceEventKind.TOOL_CALL,
                title = "Auto-Repair Workspace: $projectId",
                detail = "${repaired.size} file(s) repaired ($totalFixes fix(es)) across ${targetPaths.size} scanned",
                success = true
            )
            eventBus.emit(
                type = LifecycleEventType.ARTIFACT_REGISTERED,
                subject = "AutoRepair",
                detail = "${repaired.size} file(s) repaired ($totalFixes deterministic fix(es))",
                projectId = projectId,
                success = true
            )
        }
        return WorkspaceAutoRepairResult(
            projectId = projectId,
            scannedFiles = targetPaths.size,
            repairedFiles = repaired
        )
    }

    /**
     * Generates a complete, production-ready native Android Studio Kotlin/Compose app
     * locally using 0 LLM tokens, persisting all files into a new project workspace.
     */
    suspend fun zeroTokenGenerateFullApp(
        appName: String,
        prompt: String
    ): ValdevraResult<Pair<ProjectEntity, com.valdevra.sdk.codegen.ZeroTokenRunReport>> {
        val repo = repository
            ?: return ValdevraResult.Failure("NO_REPOSITORY", "Project repository is not attached.")
        val ws = storage
            ?: return ValdevraResult.Failure("NO_STORAGE", "Workspace storage is not attached.")
        val startMs = System.currentTimeMillis()
        val bundle = com.valdevra.sdk.codegen.ValdevraZeroTokenAppGenerator.generateFullApp(appName, prompt)
        val project = repo.createProject(
            name = bundle.projectName,
            description = prompt.trim().ifBlank { "Zero-Tokens generated native Android app (${bundle.architectureTier})" }.take(240),
            framework = FrameworkType.KOTLIN_COMPOSE
        )
        bundle.files.forEach { (path, content) ->
            if (safePatchEngine.validatePath(path) is ValdevraResult.Success) {
                ws.writeFile(project.id, path, content, saveHistorySnapshot = false)
                artifactRegistry.registerContent(
                    projectId = project.id,
                    path = path,
                    kind = if (path.contains("/test/", ignoreCase = true) || path.endsWith("Test.kt", true)) {
                        ArtifactKind.TEST
                    } else {
                        ArtifactKind.SOURCE
                    },
                    content = content,
                    origin = "ValdevraZeroTokenAppGenerator",
                    summary = "Zero-Tokens full app (${bundle.featureModules.joinToString(", ")})"
                )
            }
        }
        val qg = ValdevraQualityGate.evaluate(project.id, bundle.files)
        val sec = ValdevraSecurityAuditor.auditFiles(bundle.files)
        val durationMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
        val steps = listOf(
            com.valdevra.sdk.codegen.ZeroTokenStepOutcome(
                title = "App Architecture",
                detail = "${bundle.architectureTier} · ${bundle.packageName}",
                changesCount = bundle.files.size
            ),
            com.valdevra.sdk.codegen.ZeroTokenStepOutcome(
                title = "Generated Modules",
                detail = bundle.featureModules.joinToString(", "),
                changesCount = bundle.featureModules.size
            ),
            com.valdevra.sdk.codegen.ZeroTokenStepOutcome(
                title = "Quality Gate",
                detail = "${qg.passedCount}/${qg.totalCount} checks · ${if (qg.gatePassed) "PASSED" else "NEEDS_ATTENTION"}",
                changesCount = 0,
                passed = qg.gatePassed
            )
        )
        val report = com.valdevra.sdk.codegen.ZeroTokenRunReport(
            action = com.valdevra.sdk.codegen.ZeroTokenAction.GENERATE_FULL_APP,
            projectId = project.id,
            projectName = project.name,
            architectureTier = bundle.architectureTier,
            addedPaths = bundle.files.keys.toList(),
            updatedPaths = emptyList(),
            repairedFiles = emptyMap(),
            inferredDependencies = bundle.inferredDependencies,
            inferredPermissions = bundle.inferredPermissions,
            improvementsApplied = bundle.featureModules,
            productionHardening = listOf("Zero-Token R8/ProGuard rules & release minify enabled", "Play-compliant app name & manifest exported hygiene"),
            steps = steps,
            qualityGateBefore = null,
            qualityGateAfter = qg,
            securityPassed = sec.passed,
            securityFindingsCount = sec.findings.size,
            tokensUsed = 0,
            durationMs = durationMs
        )
        val score = ((qg.passedCount.toFloat() / qg.totalCount.coerceAtLeast(1)) * 100f).toInt()
        codegen.recordBuildCompleted(
            projectName = project.name,
            tier = com.valdevra.sdk.codegen.GenerationTier.OFFLINE_SMALL,
            filesGenerated = bundle.files.size,
            durationMs = durationMs,
            parallelBatches = 1,
            qualityScore = score,
            gatePassed = qg.gatePassed,
            autoRepairsApplied = 0,
            skeletonFilesAdded = bundle.files.size
        )
        observability.record(
            kind = TraceEventKind.TOOL_CALL,
            title = "Zero-Tokens Full App: ${project.name}",
            detail = "${bundle.files.size} file(s) · 0 tokens · Gate ${qg.passedCount}/${qg.totalCount}",
            success = qg.gatePassed,
            latencyMs = durationMs,
            tokensReported = 0
        )
        eventBus.emit(
            type = LifecycleEventType.ARTIFACT_REGISTERED,
            subject = project.name,
            detail = "Generated complete Android app locally (${bundle.files.size} files, 0 tokens)",
            projectId = project.id,
            success = qg.gatePassed
        )
        return ValdevraResult.Success(project to report)
    }

    suspend fun zeroTokenRepairApp(projectId: String): ValdevraResult<com.valdevra.sdk.codegen.ZeroTokenRunReport> =
        applyZeroTokenAction(projectId, com.valdevra.sdk.codegen.ZeroTokenAction.REPAIR_APP)

    suspend fun zeroTokenImproveApp(projectId: String): ValdevraResult<com.valdevra.sdk.codegen.ZeroTokenRunReport> =
        applyZeroTokenAction(projectId, com.valdevra.sdk.codegen.ZeroTokenAction.IMPROVE_APP)

    suspend fun zeroTokenMakeProductionReady(projectId: String): ValdevraResult<com.valdevra.sdk.codegen.ZeroTokenRunReport> =
        applyZeroTokenAction(projectId, com.valdevra.sdk.codegen.ZeroTokenAction.MAKE_PRODUCTION_READY)

    private suspend fun applyZeroTokenAction(
        projectId: String,
        action: com.valdevra.sdk.codegen.ZeroTokenAction
    ): ValdevraResult<com.valdevra.sdk.codegen.ZeroTokenRunReport> {
        val ws = storage
            ?: return ValdevraResult.Failure("NO_STORAGE", "Workspace storage is not attached.")
        val projectName = repository?.getProject(projectId)?.name?.takeIf { it.isNotBlank() } ?: projectId
        val paths = ws.listSourcePaths(projectId).take(160)
        val snapshot = linkedMapOf<String, String>()
        paths.forEach { rel ->
            runCatching { ws.readFile(projectId, rel, maxChars = 80_000) }
                .getOrNull()
                ?.let { snapshot[rel] = it }
        }
        val patch = when (action) {
            com.valdevra.sdk.codegen.ZeroTokenAction.REPAIR_APP ->
                com.valdevra.sdk.codegen.ValdevraZeroTokenEngine.repairWorkspace(projectName, snapshot)
            com.valdevra.sdk.codegen.ZeroTokenAction.IMPROVE_APP ->
                com.valdevra.sdk.codegen.ValdevraZeroTokenEngine.improveWorkspace(projectName, snapshot)
            com.valdevra.sdk.codegen.ZeroTokenAction.MAKE_PRODUCTION_READY ->
                com.valdevra.sdk.codegen.ValdevraZeroTokenEngine.makeProductionReady(projectName, snapshot)
            com.valdevra.sdk.codegen.ZeroTokenAction.GENERATE_FULL_APP ->
                return ValdevraResult.Failure("UNSUPPORTED_ACTION", "Use zeroTokenGenerateFullApp for new apps.")
        }
        patch.filesToWrite.forEach { (path, content) ->
            if (safePatchEngine.validatePath(path) is ValdevraResult.Success) {
                ws.writeFile(projectId, path, content, saveHistorySnapshot = true)
                artifactRegistry.registerContent(
                    projectId = projectId,
                    path = path,
                    kind = if (path.contains("/test/", ignoreCase = true) || path.endsWith("Test.kt", true)) {
                        ArtifactKind.TEST
                    } else {
                        ArtifactKind.SOURCE
                    },
                    content = content,
                    origin = "ValdevraZeroToken:${action.name}",
                    summary = "${action.label} (0 tokens)"
                )
            }
        }
        val score = ((patch.qualityGateAfter.passedCount.toFloat() / patch.qualityGateAfter.totalCount.coerceAtLeast(1)) * 100f).toInt()
        codegen.recordBuildCompleted(
            projectName = projectName,
            tier = com.valdevra.sdk.codegen.GenerationTier.OFFLINE_SMALL,
            filesGenerated = patch.addedPaths.size,
            durationMs = patch.durationMs,
            parallelBatches = 1,
            qualityScore = score,
            gatePassed = patch.qualityGateAfter.gatePassed,
            autoRepairsApplied = patch.repairedFiles.values.sumOf { it.size },
            skeletonFilesAdded = patch.addedPaths.size
        )
        observability.record(
            kind = TraceEventKind.TOOL_CALL,
            title = "Zero-Tokens ${action.label}: $projectName",
            detail = "${patch.addedPaths.size} added, ${patch.updatedPaths.size} updated · 0 tokens · Gate ${patch.qualityGateAfter.passedCount}/${patch.qualityGateAfter.totalCount}",
            success = patch.qualityGateAfter.gatePassed,
            latencyMs = patch.durationMs,
            tokensReported = 0
        )
        eventBus.emit(
            type = LifecycleEventType.ARTIFACT_REGISTERED,
            subject = projectName,
            detail = "Zero-Tokens ${action.label}: ${patch.totalChanges} file(s) changed (0 tokens)",
            projectId = projectId,
            success = patch.qualityGateAfter.gatePassed
        )
        val archTier = com.valdevra.sdk.planner.ValdevraRequirementAnalyzer.analyze(projectName).architectureTier.label
        return ValdevraResult.Success(
            com.valdevra.sdk.codegen.ZeroTokenRunReport(
                action = action,
                projectId = projectId,
                projectName = projectName,
                architectureTier = archTier,
                addedPaths = patch.addedPaths,
                updatedPaths = patch.updatedPaths,
                repairedFiles = patch.repairedFiles,
                inferredDependencies = patch.inferredDependencies,
                inferredPermissions = patch.inferredPermissions,
                improvementsApplied = patch.improvementsApplied,
                productionHardening = patch.productionHardening,
                steps = patch.steps,
                qualityGateBefore = patch.qualityGateBefore,
                qualityGateAfter = patch.qualityGateAfter,
                securityPassed = patch.securityPassed,
                securityFindingsCount = patch.securityFindingsCount,
                tokensUsed = 0,
                durationMs = patch.durationMs
            )
        )
    }

    suspend fun triggerRemoteBuild(request: RemoteBuildRequest): ValdevraResult<RemoteBuildResponse> {
        val result = remoteBuildAdapter.triggerBuild(request)
        observability.record(
            kind = TraceEventKind.TOOL_CALL,
            title = "Remote build: ${request.projectName}",
            detail = when (result) {
                is ValdevraResult.Success -> "${result.value.origin.displayName} · job=${result.value.jobId} (${result.value.status})"
                is ValdevraResult.Failure -> "${remoteBuildAdapter.origin.displayName} · ${result.code}: ${result.message}"
            },
            success = result is ValdevraResult.Success
        )
        eventBus.emit(
            type = LifecycleEventType.REMOTE_BUILD_TRIGGERED,
            subject = request.projectName,
            detail = when (result) {
                is ValdevraResult.Success -> "${result.value.origin.displayName} (${result.value.status})"
                is ValdevraResult.Failure -> "${result.code}: ${result.message}"
            },
            projectId = request.projectId,
            success = result is ValdevraResult.Success
        )
        return result
    }

    suspend fun applySafePatch(
        projectId: String,
        relativePath: String,
        targetSnippet: String,
        replacementSnippet: String,
        allowMultiple: Boolean = false,
        description: String = "Incremental patch"
    ): ValdevraResult<PatchApplicationResult> {
        val ws = storage ?: return ValdevraResult.Failure("NO_STORAGE", "Workspace storage is not attached.")
        val validPath = safePatchEngine.validatePath(relativePath)
        if (validPath is ValdevraResult.Failure) return validPath
        val safePath = (validPath as ValdevraResult.Success).value
        val original = runCatching { ws.readFile(projectId, safePath) }
            .getOrElse { return ValdevraResult.Failure("FILE_READ_FAILED", "Could not read '$safePath': ${it.message}") }
        val result = safePatchEngine.applyPatch(
            PatchRequest(
                relativePath = safePath,
                originalContent = original,
                targetSnippet = targetSnippet,
                replacementSnippet = replacementSnippet,
                allowMultiple = allowMultiple,
                description = description
            )
        )
        if (result is ValdevraResult.Success) {
            ws.writeFile(projectId, safePath, result.value.updatedContent, saveHistorySnapshot = true)
            val snap = result.value.snapshot
            artifactRegistry.registerContent(
                projectId = projectId,
                path = safePath,
                kind = ArtifactKind.SOURCE,
                content = result.value.updatedContent,
                origin = "ValdevraSafePatchEngine",
                summary = "+${snap.linesAdded}/-${snap.linesRemoved} · ${snap.description}"
            )
            eventBus.emit(
                type = LifecycleEventType.PATCH_APPLIED,
                subject = safePath,
                detail = "+${snap.linesAdded}/-${snap.linesRemoved} lines (${snap.id})",
                projectId = projectId,
                success = true
            )
        }
        return result
    }

    suspend fun rollbackPatch(projectId: String, snapshotId: String): ValdevraResult<PatchSnapshot> {
        val ws = storage ?: return ValdevraResult.Failure("NO_STORAGE", "Workspace storage is not attached.")
        val snapRes = safePatchEngine.rollback(snapshotId)
        if (snapRes is ValdevraResult.Failure) return snapRes
        val snap = (snapRes as ValdevraResult.Success).value
        ws.writeFile(projectId, snap.relativePath, snap.previousContent, saveHistorySnapshot = true)
        artifactRegistry.registerContent(
            projectId = projectId,
            path = snap.relativePath,
            kind = ArtifactKind.SOURCE,
            content = snap.previousContent,
            origin = "ValdevraSafePatchEngine:rollback",
            summary = "Restored snapshot ${snap.id}"
        )
        observability.record(
            kind = TraceEventKind.TOOL_CALL,
            title = "Rollback: ${snap.relativePath}",
            detail = "Restored snapshot ${snap.id}",
            success = true
        )
        eventBus.emit(
            type = LifecycleEventType.PATCH_ROLLED_BACK,
            subject = snap.relativePath,
            detail = "Restored snapshot ${snap.id}",
            projectId = projectId,
            success = true
        )
        return ValdevraResult.Success(snap)
    }

    fun analyzeRequirements(prompt: String): RequirementAnalysis =
        ValdevraRequirementAnalyzer.analyze(prompt)

    suspend fun auditProjectSecurity(projectId: String): SecurityAuditReport {
        val ws = storage ?: return SecurityAuditReport(0, emptyList())
        val paths = ws.listSourcePaths(projectId).take(120)
        val fileContents = buildMap {
            paths.forEach { rel ->
                runCatching { ws.readFile(projectId, rel, maxChars = 40_000) }
                    .getOrNull()
                    ?.let { put(rel, it) }
            }
        }
        val report = ValdevraSecurityAuditor.auditFiles(fileContents)
        observability.record(
            kind = TraceEventKind.SECURITY_BLOCK,
            title = "Security audit: $projectId",
            detail = "Scanned ${report.scannedFiles} file(s) · ${report.findings.size} finding(s) (${report.criticalCount} critical)",
            success = report.passed
        )
        eventBus.emit(
            type = LifecycleEventType.SECURITY_AUDIT_COMPLETED,
            subject = projectId,
            detail = "${report.scannedFiles} file(s), ${report.findings.size} finding(s) (${report.criticalCount} critical)",
            projectId = projectId,
            success = report.passed
        )
        return report
    }

    suspend fun scaffoldTemplate(
        templateId: String,
        projectNameOverride: String? = null
    ): ValdevraResult<ProjectEntity> {
        val template = ValdevraTemplateCatalog.templates().firstOrNull { it.id == templateId }
            ?: return ValdevraResult.Failure("TEMPLATE_NOT_FOUND", "Unknown template: $templateId")
        val repo = repository
            ?: return ValdevraResult.Failure("NO_REPOSITORY", "Project repository is not attached.")
        val ws = storage
            ?: return ValdevraResult.Failure("NO_STORAGE", "Workspace storage is not attached.")

        val name = projectNameOverride?.trim().takeUnless { it.isNullOrBlank() } ?: template.name
        val project = repo.createProject(
            name = name,
            description = template.description,
            framework = FrameworkType.KOTLIN_COMPOSE
        )
        template.files.forEach { (relPath, content) ->
            ws.writeFile(project.id, relPath, content, saveHistorySnapshot = false)
            val kind = if (relPath.contains("/test/", ignoreCase = true) || relPath.endsWith("Test.kt")) {
                ArtifactKind.TEST
            } else {
                ArtifactKind.TEMPLATE
            }
            artifactRegistry.registerContent(
                projectId = project.id,
                path = relPath,
                kind = kind,
                content = content,
                origin = "template:${template.id}",
                summary = template.name
            )
        }
        val skeleton = completeAndroidProjectSkeleton(project.id, name)
        val totalFiles = template.files.size + skeleton.addedPaths.size
        eventBus.emit(
            type = LifecycleEventType.ARTIFACT_REGISTERED,
            subject = template.name,
            detail = "Scaffolded ${template.files.size} template file(s) + ${skeleton.addedPaths.size} Android skeleton file(s)",
            projectId = project.id,
            success = true
        )
        observability.record(
            kind = TraceEventKind.TOOL_CALL,
            title = "Scaffolded ${template.name}",
            detail = "Created ${project.id} with $totalFiles native Android file(s) (skeleton added=${skeleton.addedPaths.size}, updated=${skeleton.updatedPaths.size})"
        )
        return ValdevraResult.Success(project)
    }

    suspend fun executeAgent(
        agent: AgentDefinition,
        prompt: String,
        projectId: String? = null,
        preferLowCost: Boolean = false,
        sessionId: String? = null
    ): ValdevraResult<AgentRunOutcome> {
        ensureHydrated()
        val activeSessionId = sessionId?.takeIf { sessionManager.getSession(it) != null }
            ?: sessionManager.startSession(objective = prompt, projectId = projectId, agentId = agent.id).id
        sessionManager.appendMessage(activeSessionId, role = "user", content = prompt)
        eventBus.emit(
            type = LifecycleEventType.AGENT_STARTED,
            subject = agent.name,
            detail = prompt.take(180),
            projectId = projectId,
            success = true
        )
        val engine = aiEngine
            ?: run {
                val msg = "No AI engine attached to Valdevra instance."
                sessionManager.checkpoint(activeSessionId, status = ValdevraSessionStatus.FAILED, metadataUpdate = mapOf("error" to "AI_ENGINE_UNAVAILABLE"))
                eventBus.emit(
                    type = LifecycleEventType.AGENT_FAILED,
                    subject = agent.name,
                    detail = msg,
                    projectId = projectId,
                    success = false
                )
                return ValdevraResult.Failure("AI_ENGINE_UNAVAILABLE", msg)
            }
        val t0 = System.currentTimeMillis()
        val complexity = ValdevraModelRouter.classifyComplexity(prompt)
        val isOnline = hardwareMonitor?.isOnline?.value ?: true
        val offlineLoaded = engine.offlineEngine.state.value.isLoaded
        val profile = hardwareMonitor?.snapshot()?.recommendedProfile ?: ResourceProfile.BALANCED
        val decision = ValdevraModelRouter.route(
            ModelRoutingRequest(
                complexity = complexity,
                requiredCapabilities = agent.capabilities,
                preferredProviderId = agent.providerId,
                preferredModelId = agent.modelId,
                isOnline = isOnline,
                offlineModelLoaded = offlineLoaded,
                resourceProfile = profile,
                preferLowCost = preferLowCost,
                unhealthyProviderIds = usageTracker.unhealthyProviderIds()
            )
        )

        val memoryBlock = if (agent.memoryMode != AgentMemoryMode.DISABLED &&
            securityPolicy.isPermissionAllowed(agent, AgentPermission.MEMORY_READ)
        ) {
            memoryStore.retrieveRelevantContext(
                query = prompt,
                projectId = projectId,
                agentId = agent.id,
                maxChars = 1_800
            )
        } else ""

        val systemPrompt = buildString {
            append("You are ${agent.name} (${agent.role}).\n")
            if (agent.instructions.isNotBlank()) {
                append(agent.instructions.trim()).append('\n')
            }
            if (agent.capabilities.isNotEmpty()) {
                append("Capabilities: ${agent.capabilities.joinToString { it.displayName }}\n")
            }
            if (memoryBlock.isNotBlank()) {
                append("\nApproved Scoped Memory:\n").append(memoryBlock).append('\n')
            }
            if (agent.responseConstraint.isNotBlank()) {
                append("\nResponse constraint: ${agent.responseConstraint.trim()}\n")
            }
        }

        val providerType = AiProviderType.fromId(decision.providerId)
        val req = AiRequest(
            prompt = prompt,
            systemInstruction = systemPrompt,
            modelId = decision.modelId,
            temperature = agent.temperature.toDouble(),
            maxTokens = agent.maxTokens,
            topP = agent.topP.toDouble(),
            stream = false
        )

        return try {
            var completed: AiStreamEvent.Completed? = null
            val sb = StringBuilder()
            engine.stream(
                provider = providerType,
                request = req,
                profile = profile,
                autoFallback = true,
                respectRequestParams = true,
                skipTelemetry = true
            ).collect { evt ->
                when (evt) {
                    is AiStreamEvent.Delta -> sb.append(evt.text)
                    is AiStreamEvent.Completed -> completed = evt
                }
            }
            val finalOutput = completed?.fullText?.takeIf { it.isNotBlank() } ?: sb.toString()
            val dt = System.currentTimeMillis() - t0
            val pTok = completed?.promptTokens ?: 0
            val cTok = completed?.completionTokens ?: 0
            val resolvedProviderId = completed?.providerUsed?.id ?: decision.providerId
            val resolvedModel = completed?.modelUsed ?: decision.modelId
            if (resolvedProviderId != decision.providerId) {
                usageTracker.recordProviderHealth(
                    providerId = decision.providerId,
                    success = false,
                    latencyMs = dt,
                    errorMessage = "Failed over to $resolvedProviderId ($resolvedModel)"
                )
            }
            usageTracker.recordProviderHealth(
                providerId = resolvedProviderId,
                success = true,
                latencyMs = dt
            )
            usageTracker.record(
                providerId = resolvedProviderId,
                modelId = resolvedModel,
                promptTokens = pTok.toLong(),
                completionTokens = cTok.toLong(),
                projectId = projectId,
                agentId = agent.id,
                taskId = activeSessionId,
                isVerifiedProviderUsage = completed?.isVerifiedUsage ?: false
            )
            sessionManager.appendMessage(
                activeSessionId,
                role = "assistant",
                content = finalOutput,
                tokensDelta = (pTok + cTok).toLong()
            )
            sessionManager.checkpoint(
                activeSessionId,
                status = ValdevraSessionStatus.COMPLETED,
                metadataUpdate = mapOf("model" to resolvedModel, "latencyMs" to dt.toString())
            )
            eventBus.emit(
                type = LifecycleEventType.AGENT_COMPLETED,
                subject = agent.name,
                detail = "$resolvedModel · ${finalOutput.length} chars · ${dt}ms",
                projectId = projectId,
                success = true
            )
            observability.record(
                kind = TraceEventKind.AGENT_RUN,
                title = "Agent: ${agent.name}",
                detail = "$resolvedModel · ${finalOutput.length} chars",
                success = true,
                latencyMs = dt,
                tokensReported = pTok + cTok
            )
            ValdevraResult.Success(
                AgentRunOutcome(
                    output = finalOutput,
                    providerId = resolvedProviderId,
                    modelId = resolvedModel,
                    promptTokens = pTok,
                    completionTokens = cTok,
                    latencyMs = dt,
                    routeDecision = decision
                )
            )
        } catch (e: Exception) {
            val dt = System.currentTimeMillis() - t0
            val msg = e.localizedMessage ?: e::class.simpleName ?: "Agent execution error"
            usageTracker.recordProviderHealth(
                providerId = decision.providerId,
                success = false,
                latencyMs = dt,
                errorMessage = securityPolicy.redactSecrets(msg.take(180))
            )
            sessionManager.checkpoint(
                activeSessionId,
                status = ValdevraSessionStatus.FAILED,
                metadataUpdate = mapOf("error" to msg.take(180))
            )
            eventBus.emit(
                type = LifecycleEventType.AGENT_FAILED,
                subject = agent.name,
                detail = msg,
                projectId = projectId,
                success = false
            )
            observability.record(
                kind = TraceEventKind.AGENT_RUN,
                title = "Agent failed: ${agent.name}",
                detail = msg,
                success = false,
                latencyMs = dt
            )
            ValdevraResult.Failure("AGENT_EXECUTION_FAILED", msg, e::class.simpleName)
        }
    }

    suspend fun evaluateAgent(
        agent: AgentDefinition,
        testCases: List<AgentTestCase>,
        projectId: String? = null
    ): AgentEvaluationReport {
        ensureHydrated()
        val requiresStructured = testCases.any {
            it.expectedJsonKeys.isNotEmpty() || it.category == AgentTestCategory.SCHEMA_VALIDATION
        }
        val compatWarnings = agentEvaluator.checkProviderCompatibility(agent, requiresStructuredOutput = requiresStructured)
        compatWarnings.forEach { warn ->
            observability.record(
                kind = TraceEventKind.EVALUATION,
                title = "Provider compatibility note: ${agent.name}",
                detail = warn,
                success = true
            )
        }
        val report = agentEvaluator.evaluate(agent, testCases) { def, prompt ->
            when (val res = executeAgent(def, prompt, projectId = projectId)) {
                is ValdevraResult.Success -> res.value.output to (res.value.promptTokens + res.value.completionTokens)
                is ValdevraResult.Failure -> throw IllegalStateException("${res.code}: ${res.message}")
            }
        }
        agentRegistry.recordEvaluation(report)
        observability.record(
            kind = TraceEventKind.EVALUATION,
            title = "Evaluated ${agent.name} v${agent.version}",
            detail = report.summary,
            success = report.verifiedPass
        )
        return report
    }

    suspend fun orchestrate(
        objective: String,
        tasks: List<OrchestrationTask> = orchestrator.planObjective(objective),
        config: OrchestrationConfig = OrchestrationConfig(),
        projectId: String? = null
    ): OrchestrationReport {
        ensureHydrated()
        val session = sessionManager.startSession(
            objective = "Orchestrate: $objective",
            projectId = projectId,
            agentId = "orchestrator"
        )
        sessionManager.appendMessage(session.id, role = "user", content = objective)
        val report = orchestrator.execute(objective, tasks, config) { agent, task, renderedPrompt ->
            if (aiEngine == null) {
                ValdevraResult.Success("[${agent.name}] Completed '${task.title}' for: ${renderedPrompt.take(120)}" to 0)
            } else {
                when (val res = executeAgent(agent, renderedPrompt, projectId = projectId, sessionId = session.id)) {
                    is ValdevraResult.Success ->
                        ValdevraResult.Success(res.value.output to (res.value.promptTokens + res.value.completionTokens))
                    is ValdevraResult.Failure -> res
                }
            }
        }
        sessionManager.checkpoint(
            session.id,
            status = if (report.succeeded) ValdevraSessionStatus.COMPLETED else ValdevraSessionStatus.FAILED,
            metadataUpdate = mapOf(
                "runId" to report.runId,
                "tasks" to "${report.taskOutcomes.size}",
                "tokens" to "${report.totalTokensUsed}"
            )
        )
        eventBus.emit(
            type = LifecycleEventType.WORKFLOW_FINISHED,
            subject = "Orchestration",
            detail = "${report.taskOutcomes.count { it.status == com.valdevra.sdk.orchestration.OrchestrationTaskStatus.COMPLETED }}/${report.taskOutcomes.size} tasks · ${report.totalTokensUsed} tok",
            projectId = projectId,
            success = report.succeeded
        )
        return report
    }

    suspend fun executeWorkflow(
        workflow: WorkflowDefinition,
        objective: String,
        projectId: String? = null,
        approvedNodeIds: Set<String> = emptySet()
    ): WorkflowExecutionReport {
        ensureHydrated()
        val startMs = System.currentTimeMillis()
        val report = workflowEngine.execute(
            workflow = workflow,
            initialVars = mapOf("objective" to objective, "last_output" to objective),
            approvedNodeIds = approvedNodeIds
        ) { node, vars ->
            runWorkflowNode(node, vars, projectId)
        }
        val wfDetail = if (report.waitingForApprovalNodeId != null) {
            "Paused for approval at ${report.waitingForApprovalNodeId}"
        } else {
            "${report.nodeLogs.size} node(s) executed · succeeded=${report.succeeded}"
        }
        val wfOk = report.succeeded || report.waitingForApprovalNodeId != null
        observability.record(
            kind = TraceEventKind.WORKFLOW_RUN,
            title = "Workflow: ${workflow.name}",
            detail = wfDetail,
            success = wfOk,
            latencyMs = System.currentTimeMillis() - startMs
        )
        eventBus.emit(
            type = LifecycleEventType.WORKFLOW_FINISHED,
            subject = workflow.name,
            detail = wfDetail,
            projectId = projectId,
            success = wfOk
        )
        return report
    }

    private suspend fun runWorkflowNode(
        node: WorkflowNode,
        vars: Map<String, String>,
        projectId: String?
    ): ValdevraResult<String> {
        val objective = vars["objective"].orEmpty()
        val lastOutput = vars["last_output"].orEmpty()
        val renderedPrompt = node.promptTemplate
            .ifBlank { objective.ifBlank { lastOutput } }
            .replace("{{objective}}", objective)
            .replace("{{last_output}}", lastOutput)

        return when (node.type) {
            WorkflowNodeType.AGENT, WorkflowNodeType.CODE_GENERATION, WorkflowNodeType.QUALITY_REVIEW -> {
                val chosen = node.agentId?.let { id -> agentRegistry.agents.value.firstOrNull { it.id == id } }
                    ?: agentRegistry.findBestAgentFor(
                        when (node.type) {
                            WorkflowNodeType.CODE_GENERATION -> setOf(AgentCapability.CODE_GENERATION, AgentCapability.KOTLIN)
                            WorkflowNodeType.QUALITY_REVIEW -> setOf(AgentCapability.TESTING, AgentCapability.SECURITY_ANALYSIS)
                            else -> emptySet()
                        }
                    )
                    ?: return ValdevraResult.Failure("NO_AGENT", "No active agent available for node '${node.label}'.")
                if (aiEngine == null) {
                    ValdevraResult.Success("[${chosen.name}] Planned step for: ${renderedPrompt.take(120)}")
                } else {
                    when (val res = executeAgent(chosen, renderedPrompt, projectId)) {
                        is ValdevraResult.Success -> ValdevraResult.Success(res.value.output.take(1_200))
                        is ValdevraResult.Failure -> res
                    }
                }
            }
            WorkflowNodeType.MODEL -> {
                val def = AgentDefinition(
                    id = "ephemeral_model_${node.id}",
                    name = node.label,
                    providerId = node.providerId ?: AiProviderType.FIREBASE_GEMINI.id,
                    modelId = node.modelId ?: AiProviderType.FIREBASE_GEMINI.defaultModel
                )
                if (aiEngine == null) {
                    ValdevraResult.Success("Model node simulated (no AI engine attached)")
                } else {
                    when (val res = executeAgent(def, renderedPrompt, projectId)) {
                        is ValdevraResult.Success -> ValdevraResult.Success(res.value.output.take(1_200))
                        is ValdevraResult.Failure -> res
                    }
                }
            }
            WorkflowNodeType.TOOL -> {
                val pid = projectId ?: return ValdevraResult.Failure("NO_PROJECT", "Select an active project to run tool '${node.toolName}'.")
                val executor = toolExecutor ?: return ValdevraResult.Failure("NO_TOOLS", "Tool executor unavailable.")
                val toolName = node.toolName.orEmpty().ifBlank { "inspect_project" }
                when (val res = executor.execute(pid, toolName, JSONObject(), requireApprovalForDestructive = true)) {
                    is ToolExecutionResult.Ok -> ValdevraResult.Success("${res.summary}\n${res.payload.take(400)}".trim())
                    is ToolExecutionResult.NeedsApproval -> ValdevraResult.Failure("NEEDS_APPROVAL", res.summary)
                    is ToolExecutionResult.Error -> ValdevraResult.Failure("TOOL_ERROR", res.summary)
                }
            }
            WorkflowNodeType.MEMORY_READ -> {
                val ctx = memoryStore.retrieveRelevantContext(
                    query = node.memoryKey,
                    projectId = projectId,
                    maxChars = 1_200
                )
                ValdevraResult.Success(ctx.ifBlank { "No saved memory for key '${node.memoryKey}'." })
            }
            WorkflowNodeType.MEMORY_WRITE -> {
                val key = node.memoryKey.ifBlank { "workflow_${node.id}" }
                val value = lastOutput.ifBlank { objective }.take(800)
                when (val res = memoryStore.remember(MemoryScope.PROJECT, projectId ?: "global", key, value, provenance = "workflow:${node.label}")) {
                    is ValdevraResult.Success -> ValdevraResult.Success("Saved memory '$key' (${value.length} chars)")
                    is ValdevraResult.Failure -> res
                }
            }
            WorkflowNodeType.CONTEXT_RETRIEVAL, WorkflowNodeType.PROJECT_INSPECTION -> {
                val pid = projectId
                val ws = storage
                if (pid != null && ws != null) {
                    val files = ws.listSourcePaths(pid)
                    val symCount = indexer?.extractSymbols(pid)?.size ?: 0
                    ValdevraResult.Success("Indexed ${files.size} files and $symCount symbols in project.")
                } else {
                    ValdevraResult.Success("No project selected; continuing with prompt context only.")
                }
            }
            WorkflowNodeType.SECURITY_SCAN -> {
                val pid = projectId
                if (pid != null && storage != null) {
                    val report = auditProjectSecurity(pid)
                    val note = "Security audit: ${report.scannedFiles} file(s), ${report.findings.size} finding(s) (${report.criticalCount} critical)"
                    if (report.passed) {
                        ValdevraResult.Success(note)
                    } else {
                        ValdevraResult.Failure("SECURITY_AUDIT_FAILED", note, recoverable = true)
                    }
                } else {
                    ValdevraResult.Success("Security scan skipped (no active workspace selected).")
                }
            }
            WorkflowNodeType.CODE_ANALYSIS, WorkflowNodeType.BUILD -> {
                val pid = projectId
                val an = analyzer
                if (pid != null && an != null) {
                    val diags = an.analyzeProject(pid)
                    val errs = diags.count { it.severity == DiagnosticSeverity.ERROR }
                    val warns = diags.count { it.severity == DiagnosticSeverity.WARNING }
                    val buildNote = if (node.type == WorkflowNodeType.BUILD) {
                        " · Mode: ${detectBuildEnvironment().recommendedBuildMode} · Remote: ${remoteBuildAdapter.origin.displayName}"
                    } else ""
                    ValdevraResult.Success("Checked project: $errs error(s), $warns warning(s)$buildNote")
                } else {
                    ValdevraResult.Success("Check skipped (no active workspace selected).")
                }
            }
            WorkflowNodeType.TEST -> {
                val pid = projectId
                if (pid != null && storage != null) {
                    val gate = runQualityGate(pid)
                    val summary = "Quality Gate: ${gate.passedCount}/${gate.totalCount} checks (${if (gate.gatePassed) "PASSED" else "FAILED"})"
                    if (gate.gatePassed) {
                        ValdevraResult.Success(summary)
                    } else {
                        val failedChecks = gate.checks.filter { !it.passed && it.required }.joinToString { it.title }
                        ValdevraResult.Failure("QUALITY_GATE_FAILED", "$summary — Failed: $failedChecks", recoverable = true)
                    }
                } else {
                    ValdevraResult.Success("Test gate skipped (no active workspace selected).")
                }
            }
            WorkflowNodeType.FILE_OPERATION -> {
                val pid = projectId ?: return ValdevraResult.Failure("NO_PROJECT", "Select a project for file operation.")
                val ws = storage ?: return ValdevraResult.Failure("NO_STORAGE", "Workspace storage unavailable.")
                if (node.targetPath.isBlank()) {
                    return ValdevraResult.Failure("MISSING_PATH", "Target path is empty.")
                }
                val validPath = safePatchEngine.validatePath(node.targetPath)
                if (validPath is ValdevraResult.Failure) return validPath
                val safePath = (validPath as ValdevraResult.Success).value
                val content = ws.readFile(pid, safePath, maxChars = 600)
                ValdevraResult.Success("Read $safePath (${content.length} chars)")
            }
            WorkflowNodeType.ROUTER, WorkflowNodeType.SEQUENTIAL, WorkflowNodeType.PARALLEL,
            WorkflowNodeType.FUNCTION, WorkflowNodeType.CUSTOM_EXTENSION -> {
                ValdevraResult.Success("Executed ${node.type.label} node '${node.label}' (${lastOutput.take(120)})")
            }
            WorkflowNodeType.START, WorkflowNodeType.END, WorkflowNodeType.CONDITION,
            WorkflowNodeType.LOOP, WorkflowNodeType.APPROVAL -> {
                ValdevraResult.Success("OK")
            }
        }
    }

    class Builder(private val context: Context) {
        private var securityPolicy: ValdevraSecurityPolicy = ValdevraSecurityPolicy()
        private var database: AppDatabase? = null
        private var aiEngine: UnifiedAiEngine? = null
        private var toolExecutor: AgentToolExecutor? = null
        private var repository: StudioRepository? = null
        private var storage: WorkspaceStorage? = null
        private var analyzer: StaticAnalyzer? = null
        private var indexer: ProjectIndexer? = null
        private var hardwareMonitor: HardwareMonitor? = null

        private var agentBackend: ValdevraAgentBackend? = null
        private var workflowBackend: ValdevraWorkflowBackend? = null
        private var memoryBackend: ValdevraMemoryBackend? = null
        private var pluginBackend: ValdevraPluginStateBackend? = null
        private var remoteBuildAdapter: RemoteBuildAdapter? = null

        fun securityPolicy(policy: ValdevraSecurityPolicy) = apply { securityPolicy = policy }
        fun database(db: AppDatabase) = apply { database = db }
        fun aiEngine(engine: UnifiedAiEngine) = apply { aiEngine = engine }
        fun toolExecutor(executor: AgentToolExecutor) = apply { toolExecutor = executor }
        fun repository(repo: StudioRepository) = apply { repository = repo }
        fun workspaceStorage(ws: WorkspaceStorage) = apply { storage = ws }
        fun staticAnalyzer(an: StaticAnalyzer) = apply { analyzer = an }
        fun projectIndexer(idx: ProjectIndexer) = apply { indexer = idx }
        fun hardwareMonitor(monitor: HardwareMonitor) = apply { hardwareMonitor = monitor }
        fun remoteBuildAdapter(adapter: RemoteBuildAdapter) = apply { remoteBuildAdapter = adapter }

        fun customBackends(
            agents: ValdevraAgentBackend? = null,
            workflows: ValdevraWorkflowBackend? = null,
            memory: ValdevraMemoryBackend? = null,
            plugins: ValdevraPluginStateBackend? = null
        ) = apply {
            agents?.let { agentBackend = it }
            workflows?.let { workflowBackend = it }
            memory?.let { memoryBackend = it }
            plugins?.let { pluginBackend = it }
        }

        fun build(): Valdevra {
            val db = database
            val finalAgentBackend = agentBackend ?: db?.let { RoomValdevraAgentBackend(it.valdevraAgentDao()) } ?: InMemoryValdevraAgentBackend()
            val finalWorkflowBackend = workflowBackend ?: db?.let { RoomValdevraWorkflowBackend(it.valdevraWorkflowDao()) } ?: InMemoryValdevraWorkflowBackend()
            val finalMemoryBackend = memoryBackend ?: db?.let { RoomValdevraMemoryBackend(it.valdevraMemoryDao()) } ?: InMemoryValdevraMemoryBackend()
            val finalPluginBackend = pluginBackend ?: db?.let { RoomValdevraPluginStateBackend(it.valdevraPluginStateDao()) } ?: InMemoryPluginStateBackend()

            val observability = ValdevraObservability(securityPolicy)
            val memoryStore = ValdevraMemoryStore(finalMemoryBackend, securityPolicy)
            val agentRegistry = ValdevraAgentRegistry(finalAgentBackend)
            val agentEvaluator = ValdevraAgentEvaluator(securityPolicy)
            val workflowEngine = ValdevraWorkflowEngine(finalWorkflowBackend)
            val toolRegistry = ValdevraToolRegistry()
            val pluginRegistry = ValdevraPluginRegistry(finalPluginBackend)
            val orchestrator = ValdevraOrchestrator(agentRegistry, observability, securityPolicy)
            val resolvedBuildAdapter = remoteBuildAdapter ?: UnconfiguredRemoteBuildAdapter()
            val safePatchEngine = ValdevraSafePatchEngine()
            val artifactRegistry = ValdevraArtifactRegistry(securityPolicy)
            val eventBus = ValdevraEventBus(securityPolicy)
            val sessionManager = ValdevraSessionManager(securityPolicy)

            return Valdevra(
                context = context.applicationContext,
                securityPolicy = securityPolicy,
                observability = observability,
                memoryStore = memoryStore,
                agentRegistry = agentRegistry,
                agentEvaluator = agentEvaluator,
                workflowEngine = workflowEngine,
                toolRegistry = toolRegistry,
                pluginRegistry = pluginRegistry,
                orchestrator = orchestrator,
                remoteBuildAdapter = resolvedBuildAdapter,
                safePatchEngine = safePatchEngine,
                artifactRegistry = artifactRegistry,
                eventBus = eventBus,
                sessionManager = sessionManager,
                aiEngine = aiEngine,
                toolExecutor = toolExecutor,
                repository = repository,
                storage = storage,
                analyzer = analyzer,
                indexer = indexer,
                hardwareMonitor = hardwareMonitor
            )
        }
    }

    companion object {
        fun builder(context: Context): Builder = Builder(context)
    }
}

object ValdevraSdkDocs {
    val gradleBomSnippet = """
        dependencies {
            implementation(platform("${ValdevraSdkInfo.BOM_ARTIFACT}"))
            implementation("com.valdevra.sdk:valdevra-core")
            implementation("com.valdevra.sdk:valdevra-agent")
            implementation("com.valdevra.sdk:valdevra-workflow")
            implementation("com.valdevra.sdk:valdevra-memory")
            implementation("com.valdevra.sdk:valdevra-plugins")
            implementation("com.valdevra.sdk:valdevra-observability")
        }
    """.trimIndent()

    val kotlinInitSnippet = """
        val valdevra = Valdevra.builder(context)
            .securityPolicy(ValdevraSecurityPolicy(blockSecretStorageInMemory = true))
            .build()

        val agent = ValdevraAgent.builder()
            .name("AndroidCodingAgent")
            .capabilities(AgentCapability.KOTLIN, AgentCapability.COMPOSE)
            .permissions(AgentPermission.FILE_READ, AgentPermission.FILE_WRITE, AgentPermission.RUN_LINTER)
            .tools("list_files", "read_file", "apply_patch", "run_linter")
            .build()
    """.trimIndent()
}
