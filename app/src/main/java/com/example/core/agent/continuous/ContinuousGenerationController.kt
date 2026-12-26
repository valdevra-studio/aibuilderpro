package com.example.core.agent.continuous

import com.example.core.common.FrameworkType
import com.example.core.database.StudioRepository
import com.example.core.storage.WorkspaceStorage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Module: generation-controller
 * Independent Continuous Generation Controller managing session lifecycles,
 * checkpoints, pause/resume, immediate cancellation, failed task/stage retries,
 * approval/rejection workflows, and restart recovery.
 */
class ContinuousGenerationController(
    private val storage: WorkspaceStorage,
    private val checkpointStore: GenerationCheckpointStore,
    private val streamBus: GenerationStreamBus = GenerationStreamBus(),
    private val delegateFactory: (ContinuousGenerationSession) -> GenerationWorkDelegate,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val repository: StudioRepository? = null
) {
    private val _sessions = MutableStateFlow<Map<String, ContinuousGenerationSession>>(emptyMap())
    val sessions: StateFlow<Map<String, ContinuousGenerationSession>> = _sessions.asStateFlow()

    private val _activeRunningSessionIds = MutableStateFlow<Set<String>>(emptySet())
    val activeRunningSessionIds: StateFlow<Set<String>> = _activeRunningSessionIds.asStateFlow()

    val events: SharedFlow<GenerationStreamEvent> = streamBus.events

    private val runningJobs = ConcurrentHashMap<String, Job>()
    private val pausedFlags = ConcurrentHashMap<String, MutableStateFlow<Boolean>>()

    private fun pauseFlagFor(sessionId: String): MutableStateFlow<Boolean> =
        pausedFlags.getOrPut(sessionId) { MutableStateFlow(false) }

    fun getSession(sessionId: String): ContinuousGenerationSession? = _sessions.value[sessionId]

    suspend fun loadRecoverableSessions(): List<ContinuousGenerationSession> {
        val persisted = checkpointStore.loadAllSessions()
        _sessions.update { curr ->
            val next = curr.toMutableMap()
            persisted.forEach { s ->
                if (!next.containsKey(s.sessionId)) next[s.sessionId] = s
            }
            next
        }
        return persisted.filter { !it.state.isTerminal && it.state != ExecutionState.IDLE }
    }

    fun startSession(
        requirements: String,
        projectId: String = "",
        conversationId: String = "",
        projectName: String = "",
        preferredFramework: FrameworkType? = null,
        approvalPolicy: ApprovalPolicyConfig = ApprovalPolicyConfig(),
        limits: ExecutionLimitsConfig = ExecutionLimitsConfig(),
        protectedFilePaths: Set<String> = emptySet(),
        sessionId: String = "cgen_${UUID.randomUUID().toString().take(8)}"
    ): ContinuousGenerationSession {
        val effectiveFramework = FrameworkType.coerceToAndroid(
            preferredFramework ?: FrameworkType.inferFromPrompt(requirements)
        )
        val initial = ContinuousGenerationSession(
            sessionId = sessionId,
            projectId = projectId,
            conversationId = conversationId,
            projectName = projectName,
            frameworkId = effectiveFramework.id,
            state = ExecutionState.IDLE,
            originalRequirements = requirements,
            protectedFilePaths = protectedFilePaths,
            approvalPolicy = approvalPolicy,
            limits = limits
        )
        _sessions.update { it + (sessionId to initial) }
        launchLoopJob(initial, effectiveFramework)
        return initial
    }

    /**
     * Starts or resumes a session cleanly; if not in memory, reloads the persisted checkpoint
     * (recovering after process death / app restart / worker failure).
     */
    suspend fun resumeSession(sessionId: String): ContinuousGenerationSession? {
        val flag = pauseFlagFor(sessionId)
        if (flag.value && runningJobs[sessionId]?.isActive == true) {
            flag.value = false
            return _sessions.value[sessionId]
        }

        val session = _sessions.value[sessionId] ?: checkpointStore.loadCheckpoint(sessionId) ?: return null
        if (session.pendingApprovals.any { it.status == ApprovalDecisionStatus.PENDING }) {
            _sessions.update { it + (sessionId to session) }
            return session
        }

        flag.value = false
        val prepared = if (session.state.isTerminal || session.state == ExecutionState.PAUSED) {
            session.copy(state = ExecutionState.RECOVERING, stopReason = null)
        } else session
        _sessions.update { it + (sessionId to prepared) }
        if (runningJobs[sessionId]?.isActive != true) {
            launchLoopJob(prepared, FrameworkType.fromId(prepared.frameworkId))
        }
        return prepared
    }

    fun pauseSession(sessionId: String) {
        pauseFlagFor(sessionId).value = true
        _sessions.update { map ->
            val curr = map[sessionId] ?: return@update map
            if (curr.state.isTerminal) return@update map
            val next = curr.copy(
                previousStateBeforePause = curr.state.takeIf { it != ExecutionState.PAUSED } ?: curr.previousStateBeforePause,
                state = ExecutionState.PAUSED,
                currentOperation = "Pause requested by user"
            )
            map + (sessionId to next)
        }
    }

    suspend fun cancelSession(sessionId: String) {
        pauseFlagFor(sessionId).value = false
        val job = runningJobs.remove(sessionId)
        _activeRunningSessionIds.update { it - sessionId }
        job?.cancel()
        val existing = _sessions.value[sessionId] ?: checkpointStore.loadCheckpoint(sessionId) ?: return
        val cancelled = existing.copy(
            state = ExecutionState.CANCELLED,
            currentOperation = "Cancelled by user",
            stopReason = "Cancelled by user"
        )
        val saved = checkpointStore.saveCheckpoint(cancelled)
        _sessions.update { it + (sessionId to saved) }
        streamBus.tryEmit(GenerationStreamEvent.SessionFinished(sessionId, ExecutionState.CANCELLED, saved.completionEvaluation))
    }

    suspend fun retryFailedTask(sessionId: String, taskId: String): Boolean {
        val current = _sessions.value[sessionId] ?: checkpointStore.loadCheckpoint(sessionId) ?: return false
        val updatedTasks = current.tasks.map { t ->
            if (t.id == taskId || taskId in t.dependsOn && t.status == TaskStatus.BLOCKED) {
                t.copy(status = TaskStatus.PENDING, retryCount = 0, lastError = null)
            } else t
        }
        if (updatedTasks == current.tasks) return false
        val reset = checkpointStore.saveCheckpoint(
            current.copy(
                tasks = updatedTasks,
                state = ExecutionState.RECOVERING,
                stopReason = null,
                retryCounters = current.retryCounters - taskId
            )
        )
        _sessions.update { it + (sessionId to reset) }
        resumeSession(sessionId)
        return true
    }

    suspend fun retryFailedStage(sessionId: String): Boolean {
        val current = _sessions.value[sessionId] ?: checkpointStore.loadCheckpoint(sessionId) ?: return false
        val updatedTasks = current.tasks.map { t ->
            if (t.status == TaskStatus.FAILED || t.status == TaskStatus.BLOCKED) {
                t.copy(status = TaskStatus.PENDING, retryCount = 0, lastError = null)
            } else t
        }
        val reset = checkpointStore.saveCheckpoint(
            current.copy(
                tasks = updatedTasks,
                state = ExecutionState.RECOVERING,
                stopReason = null,
                retryCounters = emptyMap()
            )
        )
        _sessions.update { it + (sessionId to reset) }
        resumeSession(sessionId)
        return true
    }

    suspend fun approvePendingOperation(sessionId: String, approvalId: String): Boolean {
        val current = _sessions.value[sessionId] ?: checkpointStore.loadCheckpoint(sessionId) ?: return false
        val targetReq = current.pendingApprovals.firstOrNull { it.id == approvalId } ?: return false
        val opKey = GenerationPolicyEngine.operationKey(targetReq.operationType, targetReq.targetPath)

        // Apply authorized pending write or delete if proposed
        val extraFileOps = mutableListOf<FileOperationRecord>()
        if (current.projectId.isNotBlank()) {
            if (targetReq.operationType == ApprovalOperationType.DELETE_PROTECTED_FILE) {
                if (storage.deletePath(current.projectId, targetReq.targetPath)) {
                    extraFileOps.add(
                        FileOperationRecord(
                            operation = "DELETE",
                            path = targetReq.targetPath,
                            taskId = targetReq.taskId,
                            agentRole = targetReq.agentRole,
                            authorized = true
                        )
                    )
                }
            } else if (targetReq.proposedContent != null &&
                targetReq.operationType in setOf(
                    ApprovalOperationType.OVERWRITE_PROTECTED_FILE,
                    ApprovalOperationType.DESTRUCTIVE_MIGRATION,
                    ApprovalOperationType.EXPOSE_SECRET
                )
            ) {
                val out = storage.writeFile(current.projectId, targetReq.targetPath, targetReq.proposedContent, saveHistorySnapshot = true)
                val op = if (out.created) "CREATE" else "MODIFY"
                extraFileOps.add(
                    FileOperationRecord(
                        operation = op,
                        path = targetReq.targetPath,
                        taskId = targetReq.taskId,
                        agentRole = targetReq.agentRole,
                        authorized = true,
                        charsDelta = out.charsWritten
                    )
                )
            }
        }

        val updatedApprovals = current.pendingApprovals.map {
            if (it.id == approvalId) it.copy(status = ApprovalDecisionStatus.APPROVED) else it
        }
        val updatedTasks = current.tasks.map { t ->
            if (t.id == targetReq.taskId && t.status == TaskStatus.WAITING_APPROVAL) {
                t.copy(status = TaskStatus.COMPLETED, lastError = null, artifactSummary = "Authorized & applied")
            } else t
        }
        val stillWaiting = updatedApprovals.any { it.status == ApprovalDecisionStatus.PENDING }
        val nextSession = checkpointStore.saveCheckpoint(
            current.copy(
                pendingApprovals = updatedApprovals.filter { it.status == ApprovalDecisionStatus.PENDING },
                approvedOperationKeys = current.approvedOperationKeys + opKey,
                tasks = updatedTasks,
                fileOperationHistory = current.fileOperationHistory + extraFileOps,
                state = if (stillWaiting) ExecutionState.WAITING_FOR_APPROVAL else ExecutionState.RECOVERING,
                executionHistory = current.executionHistory + ExecutionHistoryEntry(
                    state = if (stillWaiting) ExecutionState.WAITING_FOR_APPROVAL else ExecutionState.RECOVERING,
                    agentRole = targetReq.agentRole,
                    taskId = targetReq.taskId,
                    message = "Approved ${targetReq.operationType.label}: ${targetReq.targetPath}"
                )
            )
        )
        _sessions.update { it + (sessionId to nextSession) }
        if (!stillWaiting) {
            resumeSession(sessionId)
        }
        return true
    }

    suspend fun rejectPendingOperation(sessionId: String, approvalId: String): Boolean {
        val current = _sessions.value[sessionId] ?: checkpointStore.loadCheckpoint(sessionId) ?: return false
        val targetReq = current.pendingApprovals.firstOrNull { it.id == approvalId } ?: return false
        val opKey = GenerationPolicyEngine.operationKey(targetReq.operationType, targetReq.targetPath)

        val updatedTasks = GenerationScheduler.propagateBlockedTasks(
            current.tasks.map { t ->
                if (t.id == targetReq.taskId && t.status == TaskStatus.WAITING_APPROVAL) {
                    t.copy(status = TaskStatus.FAILED, lastError = "User rejected: ${targetReq.description}")
                } else t
            }
        )
        val remainingApprovals = current.pendingApprovals.filter { it.id != approvalId && it.status == ApprovalDecisionStatus.PENDING }
        val rejectedDep = targetReq.operationType == ApprovalOperationType.UNSAFE_DEPENDENCY
        val updatedDependencies = if (rejectedDep) {
            current.dependencies.filterNot { it.equals(targetReq.targetPath, ignoreCase = true) }
        } else {
            current.dependencies
        }
        val nextSession = checkpointStore.saveCheckpoint(
            current.copy(
                pendingApprovals = remainingApprovals,
                rejectedOperationKeys = current.rejectedOperationKeys + opKey,
                dependencies = updatedDependencies,
                tasks = updatedTasks,
                state = if (remainingApprovals.isNotEmpty()) ExecutionState.WAITING_FOR_APPROVAL else ExecutionState.RECOVERING,
                executionHistory = current.executionHistory + ExecutionHistoryEntry(
                    state = ExecutionState.FAILED,
                    agentRole = targetReq.agentRole,
                    taskId = targetReq.taskId,
                    message = "Rejected ${targetReq.operationType.label}: ${targetReq.targetPath}"
                )
            )
        )
        _sessions.update { it + (sessionId to nextSession) }
        if (remainingApprovals.isEmpty()) {
            resumeSession(sessionId)
        }
        return true
    }

    suspend fun awaitSessionCompletion(sessionId: String): ContinuousGenerationSession? {
        runningJobs[sessionId]?.join()
        return _sessions.value[sessionId] ?: checkpointStore.loadCheckpoint(sessionId)
    }

    fun inspectHistory(sessionId: String): List<ExecutionHistoryEntry> =
        _sessions.value[sessionId]?.executionHistory.orEmpty()

    private fun launchLoopJob(
        session: ContinuousGenerationSession,
        preferredFramework: FrameworkType?
    ) {
        runningJobs[session.sessionId]?.cancel()
        val pauseFlag = pauseFlagFor(session.sessionId)
        val job = scope.launch {
            val executor = GenerationLoopExecutor(
                delegate = delegateFactory(session),
                storage = storage,
                checkpointStore = checkpointStore,
                streamBus = streamBus,
                repository = repository
            )
            try {
                val finalSession = executor.runLoop(
                    initialSession = session,
                    preferredFramework = preferredFramework,
                    isPauseRequested = { pauseFlag.value },
                    waitWhilePaused = {
                        while (pauseFlag.value) {
                            delay(80L)
                        }
                    },
                    onSessionUpdated = { updated ->
                        _sessions.update { it + (updated.sessionId to updated) }
                    }
                )
                _sessions.update { it + (finalSession.sessionId to finalSession) }
            } catch (_: CancellationException) {
                // Already handled cleanly inside executor / cancelSession
            } finally {
                runningJobs.remove(session.sessionId)
                _activeRunningSessionIds.update { it - session.sessionId }
            }
        }
        runningJobs[session.sessionId] = job
        _activeRunningSessionIds.update { it + session.sessionId }
    }
}
