package com.example.core.agent.continuous

import com.example.core.common.BuildProgressState
import com.example.core.common.DevelopmentPhase
import com.example.core.common.DiagnosticSeverity
import com.example.core.common.FrameworkType
import com.example.core.common.GenerationStatus
import com.example.core.common.PhaseState
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * Module: generation-progress
 * Real-time streaming event bus with backpressure handling and conversion
 * between ContinuousGenerationSession and BuildProgressState telemetry.
 */
sealed interface GenerationStreamEvent {
    val sessionId: String
    val timestamp: Long

    data class StateChanged(
        override val sessionId: String,
        val fromState: ExecutionState,
        val toState: ExecutionState,
        val operation: String,
        override val timestamp: Long = System.currentTimeMillis()
    ) : GenerationStreamEvent

    data class TaskStarted(
        override val sessionId: String,
        val task: GenerationTask,
        override val timestamp: Long = System.currentTimeMillis()
    ) : GenerationStreamEvent

    data class TaskCompleted(
        override val sessionId: String,
        val task: GenerationTask,
        override val timestamp: Long = System.currentTimeMillis()
    ) : GenerationStreamEvent

    data class TaskFailed(
        override val sessionId: String,
        val task: GenerationTask,
        val error: String,
        val category: ErrorCategory,
        override val timestamp: Long = System.currentTimeMillis()
    ) : GenerationStreamEvent

    data class AgentOutputDelta(
        override val sessionId: String,
        val agent: AgentRole,
        val taskId: String?,
        val filePath: String,
        val deltaText: String,
        override val timestamp: Long = System.currentTimeMillis()
    ) : GenerationStreamEvent

    data class FileMutation(
        override val sessionId: String,
        val operation: String, // CREATE, MODIFY, PATCH, DELETE
        val filePath: String,
        val agent: AgentRole,
        override val timestamp: Long = System.currentTimeMillis()
    ) : GenerationStreamEvent

    data class ValidationResultEvent(
        override val sessionId: String,
        val errors: Int,
        val warnings: Int,
        val detail: String,
        override val timestamp: Long = System.currentTimeMillis()
    ) : GenerationStreamEvent

    data class TestExecutionEvent(
        override val sessionId: String,
        val passed: Boolean,
        val summary: String,
        override val timestamp: Long = System.currentTimeMillis()
    ) : GenerationStreamEvent

    data class RepairApplied(
        override val sessionId: String,
        val targetPath: String,
        val summary: String,
        override val timestamp: Long = System.currentTimeMillis()
    ) : GenerationStreamEvent

    data class ApprovalRequired(
        override val sessionId: String,
        val request: PendingApprovalRequest,
        override val timestamp: Long = System.currentTimeMillis()
    ) : GenerationStreamEvent

    data class CheckpointSaved(
        override val sessionId: String,
        val version: Int,
        val state: ExecutionState,
        override val timestamp: Long = System.currentTimeMillis()
    ) : GenerationStreamEvent

    data class SessionFinished(
        override val sessionId: String,
        val state: ExecutionState,
        val evaluation: CompletionEvaluation?,
        override val timestamp: Long = System.currentTimeMillis()
    ) : GenerationStreamEvent
}

class GenerationStreamBus {
    private val _events = MutableSharedFlow<GenerationStreamEvent>(
        replay = 24,
        extraBufferCapacity = 256,
        onBufferOverflow = BufferOverflow.SUSPEND
    )
    val events: SharedFlow<GenerationStreamEvent> = _events.asSharedFlow()

    suspend fun emit(event: GenerationStreamEvent) {
        _events.emit(event)
    }

    fun tryEmit(event: GenerationStreamEvent) {
        _events.tryEmit(event)
    }
}

object GenerationProgressMapper {

    fun toBuildProgressState(
        session: ContinuousGenerationSession,
        providerName: String = "",
        modelName: String = "",
        qualityScore: Int = 0,
        qualityLabel: String = ""
    ): BuildProgressState {
        val status = when (session.state) {
            ExecutionState.IDLE -> GenerationStatus.IDLE
            ExecutionState.PAUSED -> GenerationStatus.PAUSED
            ExecutionState.COMPLETED -> GenerationStatus.COMPLETED
            ExecutionState.CANCELLED -> GenerationStatus.CANCELLED
            ExecutionState.FAILED -> GenerationStatus.FAILED
            else -> GenerationStatus.RUNNING
        }
        val errors = session.validationResults.count { it.severity == DiagnosticSeverity.ERROR }
        val warnings = session.validationResults.count { it.severity == DiagnosticSeverity.WARNING }
        val created = session.fileOperationHistory.count { it.operation == "CREATE" }
        val modified = session.fileOperationHistory.count { it.operation == "MODIFY" || it.operation == "PATCH" }
        val deleted = session.fileOperationHistory.count { it.operation == "DELETE" }
        val chars = session.fileOperationHistory.sumOf { it.charsDelta.coerceAtLeast(0L) }
        val touchedFiles = session.fileOperationHistory
            .filter { it.operation != "DELETE" && it.authorized }
            .map { it.path }
            .distinct()

        return BuildProgressState(
            sessionId = session.sessionId,
            projectId = session.projectId,
            projectName = session.projectName.ifBlank { "Continuous Build" },
            currentOperation = "${session.currentAgent.displayName} [${session.state.name}]: ${session.currentOperation}",
            progressPercent = session.progressPercent,
            status = status,
            phases = mapPhases(session),
            filesCreated = created,
            filesModified = modified,
            filesDeleted = deleted,
            totalFiles = touchedFiles.size.coerceAtLeast(session.tasks.count { it.kind != TaskKind.VALIDATION && it.status == TaskStatus.COMPLETED }),
            charactersWritten = chars,
            wordsWritten = chars / 5L,
            tokensGenerated = session.totalTokensUsed,
            estimatedRemainingOps = session.pendingTaskIds.size,
            providerName = providerName,
            modelName = modelName,
            frameworkName = FrameworkType.fromId(session.frameworkId).displayName,
            currentFile = session.currentFile,
            buildStatusText = session.completionEvaluation?.classification?.label ?: session.state.name,
            errorCount = errors,
            warningCount = warnings,
            logs = session.executionHistory.takeLast(60).map { "[${it.state.name}] ${it.message}" },
            diagnostics = session.validationResults,
            generatedFilePaths = touchedFiles,
            errorMessage = session.stopReason,
            isLoopMode = true,
            loopPass = session.iterationCount.coerceAtLeast(1),
            maxLoopPasses = session.limits.maxStallIterations.coerceAtLeast(1),
            isProEdition = true,
            qualityScore = qualityScore,
            qualityLabel = qualityLabel
        )
    }

    private fun mapPhases(session: ContinuousGenerationSession): List<DevelopmentPhase> {
        fun phaseForKind(kind: TaskKind): PhaseState {
            val matching = session.tasks.filter { it.kind == kind }
            if (matching.isEmpty()) {
                return if (session.state == ExecutionState.COMPLETED) PhaseState.COMPLETED else PhaseState.PENDING
            }
            return when {
                matching.any { it.status == TaskStatus.RUNNING || it.status == TaskStatus.WAITING_APPROVAL } -> PhaseState.IN_PROGRESS
                matching.any { it.status == TaskStatus.FAILED || it.status == TaskStatus.BLOCKED } -> PhaseState.FAILED
                matching.all { it.status == TaskStatus.COMPLETED || it.status == TaskStatus.SKIPPED } -> PhaseState.COMPLETED
                else -> PhaseState.PENDING
            }
        }
        return listOf(
            DevelopmentPhase(
                "analyze",
                "Analyzing & Architecture",
                10,
                if (session.tasks.isNotEmpty()) PhaseState.COMPLETED
                else if (session.state == ExecutionState.ANALYZING || session.state == ExecutionState.INITIALIZING) PhaseState.IN_PROGRESS
                else PhaseState.PENDING
            ),
            DevelopmentPhase(
                "plan",
                "Planning Task DAG",
                10,
                if (session.tasks.isNotEmpty()) PhaseState.COMPLETED
                else if (session.state == ExecutionState.PLANNING) PhaseState.IN_PROGRESS
                else PhaseState.PENDING
            ),
            DevelopmentPhase("deps", "Config & Dependencies", 12, phaseForKind(TaskKind.CONFIG)),
            DevelopmentPhase("source", "Core Source Modules", 24, phaseForKind(TaskKind.CORE)),
            DevelopmentPhase("api", "API & Integrations", 14, phaseForKind(TaskKind.API)),
            DevelopmentPhase("ui", "UI Components", 14, phaseForKind(TaskKind.UI)),
            DevelopmentPhase(
                "validate",
                "Validation, Repairs & Tests",
                12,
                when {
                    session.state == ExecutionState.VALIDATING ||
                        session.state == ExecutionState.TESTING ||
                        session.state == ExecutionState.REPAIRING -> PhaseState.IN_PROGRESS
                    session.state == ExecutionState.COMPLETED -> PhaseState.COMPLETED
                    session.state == ExecutionState.FAILED -> PhaseState.FAILED
                    else -> phaseForKind(TaskKind.TEST)
                }
            ),
            DevelopmentPhase(
                "build",
                "Completion Verification",
                4,
                when (session.state) {
                    ExecutionState.COMPLETED -> PhaseState.COMPLETED
                    ExecutionState.FAILED -> PhaseState.FAILED
                    ExecutionState.INTEGRATING -> PhaseState.IN_PROGRESS
                    else -> PhaseState.PENDING
                }
            )
        )
    }
}
