package com.example.core.agent.continuous

import com.example.core.common.BuildDiagnostic
import com.example.core.common.FrameworkType
import kotlinx.serialization.Serializable

/**
 * Module: generation-state
 * Explicit lifecycle states, validated state transitions, task DAG models,
 * completion classification, and persistent session state.
 */
@Serializable
enum class ExecutionState {
    IDLE,
    INITIALIZING,
    ANALYZING,
    PLANNING,
    GENERATING,
    VALIDATING,
    APPLYING_CHANGES,
    INTEGRATING,
    TESTING,
    REPAIRING,
    CHECKPOINTING,
    WAITING_FOR_APPROVAL,
    PAUSED,
    RECOVERING,
    COMPLETED,
    FAILED,
    CANCELLED;

    val isTerminal: Boolean
        get() = this == COMPLETED || this == FAILED || this == CANCELLED

    val isActive: Boolean
        get() = !isTerminal && this != IDLE
}

object ExecutionStateMachine {

    private val allowedTransitions: Map<ExecutionState, Set<ExecutionState>> = mapOf(
        ExecutionState.IDLE to setOf(
            ExecutionState.INITIALIZING,
            ExecutionState.ANALYZING,
            ExecutionState.PLANNING,
            ExecutionState.RECOVERING,
            ExecutionState.CANCELLED
        ),
        ExecutionState.INITIALIZING to setOf(
            ExecutionState.ANALYZING,
            ExecutionState.PLANNING,
            ExecutionState.CHECKPOINTING,
            ExecutionState.PAUSED,
            ExecutionState.RECOVERING,
            ExecutionState.FAILED,
            ExecutionState.CANCELLED
        ),
        ExecutionState.ANALYZING to setOf(
            ExecutionState.PLANNING,
            ExecutionState.GENERATING,
            ExecutionState.VALIDATING,
            ExecutionState.CHECKPOINTING,
            ExecutionState.PAUSED,
            ExecutionState.RECOVERING,
            ExecutionState.FAILED,
            ExecutionState.CANCELLED
        ),
        ExecutionState.PLANNING to setOf(
            ExecutionState.GENERATING,
            ExecutionState.VALIDATING,
            ExecutionState.CHECKPOINTING,
            ExecutionState.PAUSED,
            ExecutionState.RECOVERING,
            ExecutionState.FAILED,
            ExecutionState.CANCELLED
        ),
        ExecutionState.GENERATING to setOf(
            ExecutionState.VALIDATING,
            ExecutionState.APPLYING_CHANGES,
            ExecutionState.WAITING_FOR_APPROVAL,
            ExecutionState.REPAIRING,
            ExecutionState.CHECKPOINTING,
            ExecutionState.PAUSED,
            ExecutionState.RECOVERING,
            ExecutionState.FAILED,
            ExecutionState.CANCELLED
        ),
        ExecutionState.VALIDATING to setOf(
            ExecutionState.APPLYING_CHANGES,
            ExecutionState.INTEGRATING,
            ExecutionState.TESTING,
            ExecutionState.REPAIRING,
            ExecutionState.GENERATING,
            ExecutionState.WAITING_FOR_APPROVAL,
            ExecutionState.CHECKPOINTING,
            ExecutionState.PAUSED,
            ExecutionState.RECOVERING,
            ExecutionState.COMPLETED,
            ExecutionState.FAILED,
            ExecutionState.CANCELLED
        ),
        ExecutionState.APPLYING_CHANGES to setOf(
            ExecutionState.VALIDATING,
            ExecutionState.INTEGRATING,
            ExecutionState.TESTING,
            ExecutionState.GENERATING,
            ExecutionState.REPAIRING,
            ExecutionState.WAITING_FOR_APPROVAL,
            ExecutionState.CHECKPOINTING,
            ExecutionState.PAUSED,
            ExecutionState.RECOVERING,
            ExecutionState.FAILED,
            ExecutionState.CANCELLED
        ),
        ExecutionState.INTEGRATING to setOf(
            ExecutionState.TESTING,
            ExecutionState.VALIDATING,
            ExecutionState.GENERATING,
            ExecutionState.REPAIRING,
            ExecutionState.WAITING_FOR_APPROVAL,
            ExecutionState.CHECKPOINTING,
            ExecutionState.PAUSED,
            ExecutionState.RECOVERING,
            ExecutionState.COMPLETED,
            ExecutionState.FAILED,
            ExecutionState.CANCELLED
        ),
        ExecutionState.TESTING to setOf(
            ExecutionState.PLANNING,
            ExecutionState.VALIDATING,
            ExecutionState.INTEGRATING,
            ExecutionState.REPAIRING,
            ExecutionState.GENERATING,
            ExecutionState.CHECKPOINTING,
            ExecutionState.PAUSED,
            ExecutionState.RECOVERING,
            ExecutionState.COMPLETED,
            ExecutionState.FAILED,
            ExecutionState.CANCELLED
        ),
        ExecutionState.REPAIRING to setOf(
            ExecutionState.APPLYING_CHANGES,
            ExecutionState.VALIDATING,
            ExecutionState.TESTING,
            ExecutionState.GENERATING,
            ExecutionState.WAITING_FOR_APPROVAL,
            ExecutionState.CHECKPOINTING,
            ExecutionState.PAUSED,
            ExecutionState.RECOVERING,
            ExecutionState.FAILED,
            ExecutionState.CANCELLED
        ),
        ExecutionState.CHECKPOINTING to setOf(
            ExecutionState.INITIALIZING,
            ExecutionState.ANALYZING,
            ExecutionState.PLANNING,
            ExecutionState.GENERATING,
            ExecutionState.VALIDATING,
            ExecutionState.APPLYING_CHANGES,
            ExecutionState.INTEGRATING,
            ExecutionState.TESTING,
            ExecutionState.REPAIRING,
            ExecutionState.WAITING_FOR_APPROVAL,
            ExecutionState.PAUSED,
            ExecutionState.RECOVERING,
            ExecutionState.COMPLETED,
            ExecutionState.FAILED,
            ExecutionState.CANCELLED
        ),
        ExecutionState.WAITING_FOR_APPROVAL to setOf(
            ExecutionState.GENERATING,
            ExecutionState.APPLYING_CHANGES,
            ExecutionState.INTEGRATING,
            ExecutionState.VALIDATING,
            ExecutionState.TESTING,
            ExecutionState.REPAIRING,
            ExecutionState.CHECKPOINTING,
            ExecutionState.PAUSED,
            ExecutionState.RECOVERING,
            ExecutionState.COMPLETED,
            ExecutionState.FAILED,
            ExecutionState.CANCELLED
        ),
        ExecutionState.PAUSED to setOf(
            ExecutionState.INITIALIZING,
            ExecutionState.ANALYZING,
            ExecutionState.PLANNING,
            ExecutionState.GENERATING,
            ExecutionState.VALIDATING,
            ExecutionState.APPLYING_CHANGES,
            ExecutionState.INTEGRATING,
            ExecutionState.TESTING,
            ExecutionState.REPAIRING,
            ExecutionState.WAITING_FOR_APPROVAL,
            ExecutionState.CHECKPOINTING,
            ExecutionState.RECOVERING,
            ExecutionState.COMPLETED,
            ExecutionState.FAILED,
            ExecutionState.CANCELLED
        ),
        ExecutionState.RECOVERING to setOf(
            ExecutionState.ANALYZING,
            ExecutionState.PLANNING,
            ExecutionState.GENERATING,
            ExecutionState.VALIDATING,
            ExecutionState.APPLYING_CHANGES,
            ExecutionState.INTEGRATING,
            ExecutionState.TESTING,
            ExecutionState.REPAIRING,
            ExecutionState.WAITING_FOR_APPROVAL,
            ExecutionState.CHECKPOINTING,
            ExecutionState.PAUSED,
            ExecutionState.COMPLETED,
            ExecutionState.FAILED,
            ExecutionState.CANCELLED
        ),
        ExecutionState.COMPLETED to setOf(
            ExecutionState.ANALYZING,
            ExecutionState.PLANNING,
            ExecutionState.GENERATING,
            ExecutionState.RECOVERING,
            ExecutionState.INITIALIZING
        ),
        ExecutionState.FAILED to setOf(
            ExecutionState.RECOVERING,
            ExecutionState.REPAIRING,
            ExecutionState.ANALYZING,
            ExecutionState.PLANNING,
            ExecutionState.GENERATING,
            ExecutionState.CHECKPOINTING,
            ExecutionState.CANCELLED
        ),
        ExecutionState.CANCELLED to setOf(
            ExecutionState.RECOVERING,
            ExecutionState.INITIALIZING,
            ExecutionState.ANALYZING,
            ExecutionState.PLANNING
        )
    )

    fun canTransition(from: ExecutionState, to: ExecutionState): Boolean {
        if (from == to) return true
        return allowedTransitions[from]?.contains(to) == true
    }

    fun validateTransition(from: ExecutionState, to: ExecutionState): ExecutionState {
        require(canTransition(from, to)) {
            "Illegal continuous execution state transition: $from -> $to"
        }
        return to
    }
}

@Serializable
enum class TaskStatus {
    PENDING,
    RUNNING,
    WAITING_APPROVAL,
    COMPLETED,
    FAILED,
    BLOCKED,
    SKIPPED
}

@Serializable
enum class TaskKind {
    CONFIG,
    CORE,
    API,
    UI,
    INTEGRATION,
    TEST,
    VALIDATION,
    REPAIR
}

@Serializable
enum class ExecutionMode {
    SEQUENTIAL,
    PARALLEL,
    DEPENDENCY,
    CONDITIONAL,
    ITERATIVE,
    PRIORITY,
    RECOVERY
}

@Serializable
enum class AgentRole(val displayName: String) {
    ARCHITECT("ArchitectAgent"),
    PLANNER("PlannerAgent"),
    CODER("CoderAgent"),
    INTEGRATOR("IntegratorAgent"),
    TESTER("TestAgent"),
    VALIDATOR("ValidatorAgent"),
    REPAIRER("RepairAgent"),
    REVIEWER("CompletionReviewer")
}

@Serializable
data class GenerationTask(
    val id: String,
    val title: String,
    val targetPath: String,
    val purpose: String,
    val kind: TaskKind,
    val dependsOn: List<String> = emptyList(),
    val priority: Int = 50,
    val mode: ExecutionMode = ExecutionMode.DEPENDENCY,
    val assignedAgent: AgentRole = AgentRole.CODER,
    val conditionKey: String? = null,
    val status: TaskStatus = TaskStatus.PENDING,
    val retryCount: Int = 0,
    val maxRetries: Int = 3,
    val lastError: String? = null,
    val artifactSummary: String = "",
    val updatedAt: Long = System.currentTimeMillis()
)

@Serializable
data class ExecutionHistoryEntry(
    val timestamp: Long = System.currentTimeMillis(),
    val state: ExecutionState,
    val agentRole: AgentRole? = null,
    val taskId: String? = null,
    val message: String
)

@Serializable
data class FileOperationRecord(
    val timestamp: Long = System.currentTimeMillis(),
    val operation: String, // CREATE, MODIFY, PATCH, DELETE, PROTECTED_BLOCKED
    val path: String,
    val taskId: String? = null,
    val agentRole: AgentRole = AgentRole.CODER,
    val authorized: Boolean = true,
    val charsDelta: Long = 0L
)

@Serializable
data class AgentActivityRecord(
    val agent: AgentRole,
    val state: String, // IDLE, RUNNING, COMPLETED, FAILED
    val currentTaskId: String? = null,
    val currentFile: String? = null,
    val operationsCount: Int = 0,
    val lastUpdatedAt: Long = System.currentTimeMillis()
)

@Serializable
enum class ApprovalOperationType(val label: String) {
    DELETE_PROTECTED_FILE("Delete Protected File"),
    OVERWRITE_PROTECTED_FILE("Overwrite Protected File"),
    DESTRUCTIVE_MIGRATION("Destructive Migration"),
    UNSAFE_DEPENDENCY("Potentially Unsafe Dependency"),
    PRIVILEGED_COMMAND("Privileged Command"),
    RESTRICTED_DIRECTORY("Restricted Directory Access"),
    DEPLOY_APPLICATION("Deploy Application"),
    PUBLISH_NPM_PACKAGE("Publish Package"),
    EXPOSE_SECRET("Secret Exposure Risk"),
    OTHER_SECURITY_SENSITIVE("Security-Sensitive Operation")
}

@Serializable
enum class ApprovalDecisionStatus {
    PENDING,
    APPROVED,
    REJECTED
}

@Serializable
data class PendingApprovalRequest(
    val id: String,
    val sessionId: String,
    val operationType: ApprovalOperationType,
    val targetPath: String,
    val description: String,
    val rationale: String,
    val agentRole: AgentRole = AgentRole.CODER,
    val taskId: String? = null,
    val proposedContent: String? = null,
    val status: ApprovalDecisionStatus = ApprovalDecisionStatus.PENDING,
    val createdAt: Long = System.currentTimeMillis()
)

@Serializable
enum class CompletionClassification(val label: String) {
    FULLY_COMPLETED("Fully Completed"),
    COMPLETED_WITH_LIMITATIONS("Completed with Known Limitations"),
    PARTIALLY_COMPLETED("Partially Completed"),
    BLOCKED("Blocked"),
    FAILED("Failed")
}

@Serializable
data class CompletionVerificationChecks(
    val allRequiredTasksHandled: Boolean = false,
    val requiredFilesExist: Boolean = false,
    val importsResolved: Boolean = false,
    val dependenciesAvailable: Boolean = false,
    val syntaxAndTypesValid: Boolean = false,
    val relevantTestsPassed: Boolean = false,
    val buildSucceeded: Boolean = false,
    val integrationPassed: Boolean = false,
    val noUnresolvedCriticalFailures: Boolean = false
)

@Serializable
data class CompletionEvaluation(
    val classification: CompletionClassification = CompletionClassification.PARTIALLY_COMPLETED,
    val completionPercent: Int = 0,
    val allCriteriaSatisfied: Boolean = false,
    val checks: CompletionVerificationChecks = CompletionVerificationChecks(),
    val incompleteReasons: List<String> = emptyList(),
    val missingFeatures: List<String> = emptyList(),
    val summaryReport: String = ""
)

@Serializable
data class ApprovalPolicyConfig(
    val requireApprovalForProtectedOverwrite: Boolean = true,
    val requireApprovalForProtectedDelete: Boolean = true,
    val requireApprovalForDestructiveMigration: Boolean = true,
    val requireApprovalForUnsafeDependencies: Boolean = true,
    val requireApprovalForPrivilegedCommands: Boolean = true,
    val requireApprovalForDeployOrPublish: Boolean = true,
    val requireApprovalForSecretExposure: Boolean = true,
    val protectedPaths: List<String> = emptyList(),
    val protectedPatterns: List<String> = listOf(
        ".env",
        "*.keystore",
        "google-services.json",
        "proguard-rules.pro",
        "migrations/"
    ),
    val unsafeDependencyPatterns: List<String> = listOf(
        "eval-vm",
        "child-pty-root",
        "sudo-",
        "unsafe-native-exec",
        "malicious"
    )
)

@Serializable
data class ExecutionLimitsConfig(
    val maxDurationMs: Long = 10 * 60_000L,
    val maxTaskCount: Int = 48,
    val maxRetryCount: Int = 3,
    val maxTokenBudget: Long = 250_000L,
    val rateLimitDelayMs: Long = 0L,
    val maxConcurrency: Int = 3,
    val maxStallIterations: Int = 3,
    val idleTimeoutMs: Long = 120_000L
)

@Serializable
data class ContinuousGenerationSession(
    val sessionId: String,
    val projectId: String = "",
    val conversationId: String = "",
    val projectName: String = "",
    val frameworkId: String = FrameworkType.KOTLIN_COMPOSE.id,
    val state: ExecutionState = ExecutionState.IDLE,
    val previousStateBeforePause: ExecutionState? = null,
    val previousStateBeforeApproval: ExecutionState? = null,
    val originalRequirements: String = "",
    val projectArchitectureSummary: String = "",
    val dependencies: List<String> = emptyList(),
    val tasks: List<GenerationTask> = emptyList(),
    val protectedFilePaths: Set<String> = emptySet(),
    val pendingApprovals: List<PendingApprovalRequest> = emptyList(),
    val approvedOperationKeys: Set<String> = emptySet(),
    val rejectedOperationKeys: Set<String> = emptySet(),
    val agentStates: Map<String, AgentActivityRecord> = emptyMap(),
    val fileOperationHistory: List<FileOperationRecord> = emptyList(),
    val executionHistory: List<ExecutionHistoryEntry> = emptyList(),
    val validationResults: List<BuildDiagnostic> = emptyList(),
    val repairCount: Int = 0,
    val iterationCount: Int = 0,
    val testsPassed: Boolean = false,
    val testsExecuted: Boolean = false,
    val buildSucceeded: Boolean = false,
    val integrationPassed: Boolean = false,
    val retryCounters: Map<String, Int> = emptyMap(),
    val totalTokensUsed: Long = 0L,
    val currentAgent: AgentRole = AgentRole.ARCHITECT,
    val currentTaskId: String? = null,
    val currentFile: String = "",
    val currentOperation: String = "Ready",
    val progressPercent: Int = 0,
    val checkpointVersion: Int = 0,
    val startedAt: Long = System.currentTimeMillis(),
    val lastActivityAt: Long = System.currentTimeMillis(),
    val completionEvaluation: CompletionEvaluation? = null,
    val stopReason: String? = null,
    val approvalPolicy: ApprovalPolicyConfig = ApprovalPolicyConfig(),
    val limits: ExecutionLimitsConfig = ExecutionLimitsConfig()
) {
    val completedTaskIds: List<String>
        get() = tasks.filter { it.status == TaskStatus.COMPLETED }.map { it.id }

    val pendingTaskIds: List<String>
        get() = tasks.filter { it.status == TaskStatus.PENDING || it.status == TaskStatus.RUNNING || it.status == TaskStatus.WAITING_APPROVAL }.map { it.id }

    val failedTaskIds: List<String>
        get() = tasks.filter { it.status == TaskStatus.FAILED || it.status == TaskStatus.BLOCKED }.map { it.id }
}
