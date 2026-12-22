package com.valdevra.sdk.orchestration

import com.valdevra.sdk.agent.ValdevraAgentRegistry
import com.valdevra.sdk.core.AgentCapability
import com.valdevra.sdk.core.AgentDefinition
import com.valdevra.sdk.core.ValdevraResult
import com.valdevra.sdk.core.ValdevraSecurityPolicy
import com.valdevra.sdk.observability.TraceEventKind
import com.valdevra.sdk.observability.ValdevraObservability
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import java.util.UUID

/**
 * Native Kotlin multi-agent orchestration engine with capability-based assignment,
 * bounded parallel waves, typed inter-agent messages, delegation loop prevention,
 * deadlock detection, retry policies, and token budgets.
 */
@Serializable
enum class AgentMessageType {
    TASK_REQUEST,
    TASK_RESPONSE,
    STATUS_EVENT,
    DELEGATION_REQUEST,
    APPROVAL_REQUEST,
    ERROR
}

@Serializable
data class AgentMessage(
    val id: String = "msg_${UUID.randomUUID().toString().take(8)}",
    val type: AgentMessageType,
    val fromAgentId: String,
    val toAgentId: String,
    val taskId: String,
    val summary: String,
    val timestamp: Long = System.currentTimeMillis()
)

@Serializable
enum class OrchestrationTaskStatus {
    PENDING,
    RUNNING,
    COMPLETED,
    FAILED,
    CANCELLED,
    SKIPPED
}

@Serializable
data class OrchestrationTask(
    val id: String = "task_${UUID.randomUUID().toString().take(6)}",
    val title: String,
    val prompt: String,
    val requiredCapabilities: Set<AgentCapability> = emptySet(),
    val dependsOnTaskIds: Set<String> = emptySet(),
    val priority: Int = 1, // higher executes first in tie-breaks
    val maxRetries: Int = 1,
    val timeoutMs: Long = 30_000L,
    val assignedAgentId: String? = null,
    val delegationDepth: Int = 0
)

@Serializable
data class OrchestrationTaskOutcome(
    val taskId: String,
    val title: String,
    val assignedAgentId: String?,
    val assignedAgentName: String?,
    val status: OrchestrationTaskStatus,
    val summary: String,
    val attempts: Int = 0,
    val tokensUsed: Int = 0,
    val latencyMs: Long = 0L
)

@Serializable
data class OrchestrationConfig(
    val maxConcurrency: Int = 2,
    val maxDelegationDepth: Int = 2,
    val totalTokenBudget: Int = 48_000,
    val failFast: Boolean = false
)

@Serializable
data class OrchestrationReport(
    val runId: String = "orch_${UUID.randomUUID().toString().take(8)}",
    val objective: String,
    val succeeded: Boolean,
    val deadlockDetected: Boolean = false,
    val budgetExceeded: Boolean = false,
    val failureReason: String? = null,
    val taskOutcomes: List<OrchestrationTaskOutcome>,
    val messages: List<AgentMessage>,
    val totalTokensUsed: Int,
    val aggregatedSummary: String,
    val startedAt: Long,
    val finishedAt: Long
) {
    fun exportMarkdownReport(): String = buildString {
        append("# Valdevra Multi-Agent Orchestration Report\n\n")
        append("- **Run ID:** `$runId`\n")
        append("- **Objective:** $objective\n")
        append("- **Status:** ${if (succeeded) "SUCCEEDED" else "INCOMPLETE"}\n")
        append("- **Duration:** ${(finishedAt - startedAt).coerceAtLeast(0L)} ms\n")
        append("- **Reported Tokens:** $totalTokensUsed\n")
        if (deadlockDetected) append("- **Deadlock Detected:** true\n")
        if (budgetExceeded) append("- **Budget Exceeded:** true\n")
        failureReason?.let { append("- **Failure Reason:** $it\n") }
        append("\n## Task Outcomes (${taskOutcomes.size})\n")
        taskOutcomes.forEach { o ->
            append("- **[${o.status.name}] ${o.title}** (`${o.taskId}` · ${o.assignedAgentName ?: "unassigned"} · ${o.attempts} attempt(s) · ${o.latencyMs}ms · ${o.tokensUsed} tok): ${o.summary}\n")
        }
        if (messages.isNotEmpty()) {
            append("\n## Agent Messages (${messages.size})\n")
            messages.takeLast(30).forEach { m ->
                append("- `[${m.type.name}]` ${m.fromAgentId} → ${m.toAgentId} (`${m.taskId}`): ${m.summary}\n")
            }
        }
    }.trim()
}

class ValdevraOrchestrator(
    private val agentRegistry: ValdevraAgentRegistry,
    private val observability: ValdevraObservability = ValdevraObservability(),
    private val securityPolicy: ValdevraSecurityPolicy = ValdevraSecurityPolicy()
) {
    private val _activeStatuses = MutableStateFlow<Map<String, OrchestrationTaskStatus>>(emptyMap())
    val activeStatuses: StateFlow<Map<String, OrchestrationTaskStatus>> = _activeStatuses.asStateFlow()

    private val _messageLog = MutableStateFlow<List<AgentMessage>>(emptyList())
    val messageLog: StateFlow<List<AgentMessage>> = _messageLog.asStateFlow()

    /**
     * Generates a default 4-stage multi-agent plan DAG for an Android engineering objective
     * using capability-based assignment rather than hardcoded agent IDs.
     */
    fun planObjective(objective: String): List<OrchestrationTask> =
        planCustomObjective(objective = objective, includeQaTests = true, includeSecurityAudit = true)

    fun planCustomObjective(
        objective: String,
        includeQaTests: Boolean = true,
        includeSecurityAudit: Boolean = true
    ): List<OrchestrationTask> {
        val clean = objective.trim().ifBlank { "Build a native Android feature" }
        val tasks = mutableListOf<OrchestrationTask>()
        tasks += OrchestrationTask(
            id = "t_arch",
            title = "Architecture & Criteria",
            prompt = "Define modular Clean Architecture plan and acceptance criteria for: $clean",
            requiredCapabilities = setOf(AgentCapability.ANDROID_ARCHITECTURE, AgentCapability.PROJECT_PLANNING),
            priority = 3
        )
        tasks += OrchestrationTask(
            id = "t_impl",
            title = "Kotlin & Compose Implementation",
            prompt = "Implement native Kotlin + Compose Material 3 code based on architecture summary: {{t_arch}}",
            requiredCapabilities = setOf(AgentCapability.KOTLIN, AgentCapability.COMPOSE, AgentCapability.CODE_GENERATION),
            dependsOnTaskIds = setOf("t_arch"),
            priority = 2
        )
        if (includeQaTests) {
            tasks += OrchestrationTask(
                id = "t_qa",
                title = "QA & Verification Tests",
                prompt = "Review implementation and outline targeted unit/Robolectric tests for: {{t_impl}}",
                requiredCapabilities = setOf(AgentCapability.TESTING, AgentCapability.DEBUGGING),
                dependsOnTaskIds = setOf("t_impl"),
                priority = 2
            )
        }
        if (includeSecurityAudit) {
            tasks += OrchestrationTask(
                id = "t_sec",
                title = "Security & Policy Audit",
                prompt = "Audit permissions, secret handling, and edge-case safety for: {{t_impl}}",
                requiredCapabilities = setOf(AgentCapability.SECURITY_ANALYSIS),
                dependsOnTaskIds = setOf("t_impl"),
                priority = 1
            )
        }
        return tasks
    }

    /**
     * Detects circular task dependencies before running the orchestration graph.
     */
    fun detectDeadlock(tasks: List<OrchestrationTask>): List<String> {
        val taskIds = tasks.map { it.id }.toSet()
        val inDegree = taskIds.associateWith { 0 }.toMutableMap()
        val outgoing = mutableMapOf<String, MutableList<String>>()
        tasks.forEach { task ->
            task.dependsOnTaskIds.filter { it in taskIds }.forEach { dep ->
                outgoing.getOrPut(dep) { mutableListOf() }.add(task.id)
                inDegree[task.id] = (inDegree[task.id] ?: 0) + 1
            }
        }
        val queue = ArrayDeque(inDegree.filterValues { it == 0 }.keys)
        var visited = 0
        while (queue.isNotEmpty()) {
            val id = queue.removeFirst()
            visited++
            outgoing[id].orEmpty().forEach { nxt ->
                val d = (inDegree[nxt] ?: 1) - 1
                inDegree[nxt] = d
                if (d == 0) queue.addLast(nxt)
            }
        }
        return if (visited < taskIds.size) {
            inDegree.filterValues { it > 0 }.keys.toList()
        } else {
            emptyList()
        }
    }

    /**
     * Validates a bounded nested delegation request to prevent infinite agent loops.
     */
    fun validateDelegation(
        callStack: List<String>,
        targetAgentId: String,
        maxDepth: Int
    ): ValdevraResult<Int> {
        if (callStack.size >= maxDepth) {
            return ValdevraResult.Failure(
                "DELEGATION_DEPTH_EXCEEDED",
                "Delegation depth limit ($maxDepth) reached."
            )
        }
        if (targetAgentId in callStack) {
            return ValdevraResult.Failure(
                "DELEGATION_CYCLE_DETECTED",
                "Circular delegation prevented for agent '$targetAgentId'."
            )
        }
        return ValdevraResult.Success(callStack.size + 1)
    }

    /**
     * Executes tasks in dependency-ordered, concurrency-bounded parallel waves.
     */
    suspend fun execute(
        objective: String,
        tasks: List<OrchestrationTask>,
        config: OrchestrationConfig = OrchestrationConfig(),
        runner: suspend (agent: AgentDefinition, task: OrchestrationTask, prompt: String) -> ValdevraResult<Pair<String, Int>>
    ): OrchestrationReport {
        val startedAt = System.currentTimeMillis()
        val messages = mutableListOf<AgentMessage>()
        val msgMutex = Mutex()
        val outcomes = linkedMapOf<String, OrchestrationTaskOutcome>()
        val summariesByTask = linkedMapOf<String, String>()
        val statusMap = tasks.associate { it.id to OrchestrationTaskStatus.PENDING }.toMutableMap()
        _activeStatuses.value = statusMap.toMap()
        _messageLog.value = emptyList()

        suspend fun emitMsg(msg: AgentMessage) {
            val safeMsg = msg.copy(summary = securityPolicy.redactSecrets(msg.summary))
            msgMutex.withLock {
                messages.add(safeMsg)
                _messageLog.update { it + safeMsg }
            }
        }

        // Pre-flight deadlock check
        val cycleIds = detectDeadlock(tasks)
        if (cycleIds.isNotEmpty()) {
            val reason = "Deadlock detected across task cycle: ${cycleIds.joinToString()}"
            emitMsg(
                AgentMessage(
                    type = AgentMessageType.ERROR,
                    fromAgentId = "orchestrator",
                    toAgentId = "user",
                    taskId = cycleIds.first(),
                    summary = reason
                )
            )
            return OrchestrationReport(
                objective = objective,
                succeeded = false,
                deadlockDetected = true,
                failureReason = reason,
                taskOutcomes = tasks.map {
                    OrchestrationTaskOutcome(it.id, it.title, null, null, OrchestrationTaskStatus.FAILED, "Blocked by dependency cycle")
                },
                messages = messages.toList(),
                totalTokensUsed = 0,
                aggregatedSummary = reason,
                startedAt = startedAt,
                finishedAt = System.currentTimeMillis()
            )
        }

        val semaphore = Semaphore(config.maxConcurrency.coerceIn(1, 6))
        val remaining = tasks.associateBy { it.id }.toMutableMap()
        val completedIds = mutableSetOf<String>()
        val failedIds = mutableSetOf<String>()
        var totalTokens = 0
        val spentTokensCounter = AtomicInteger(0)
        val hitBudget = AtomicBoolean(false)
        var budgetExceeded = false
        var abortReason: String? = null

        suspend fun updateTaskStatus(taskId: String, status: OrchestrationTaskStatus) {
            msgMutex.withLock {
                statusMap[taskId] = status
                _activeStatuses.value = statusMap.toMap()
            }
        }

        while (remaining.isNotEmpty()) {
            if (budgetExceeded || (config.failFast && failedIds.isNotEmpty())) {
                remaining.values.forEach { t ->
                    statusMap[t.id] = OrchestrationTaskStatus.SKIPPED
                    outcomes[t.id] = OrchestrationTaskOutcome(
                        t.id, t.title, null, null,
                        OrchestrationTaskStatus.SKIPPED,
                        if (budgetExceeded) "Skipped: token budget exceeded" else "Skipped: fail-fast triggered"
                    )
                }
                remaining.clear()
                _activeStatuses.value = statusMap.toMap()
                break
            }

            // Skip tasks whose dependency failed
            val blockedByFailure = remaining.values.filter { t ->
                t.dependsOnTaskIds.any { it in failedIds }
            }
            blockedByFailure.forEach { t ->
                remaining.remove(t.id)
                failedIds.add(t.id)
                statusMap[t.id] = OrchestrationTaskStatus.SKIPPED
                outcomes[t.id] = OrchestrationTaskOutcome(
                    t.id, t.title, null, null,
                    OrchestrationTaskStatus.SKIPPED,
                    "Skipped: upstream dependency failed"
                )
            }

            val readyWave = remaining.values
                .filter { t -> t.dependsOnTaskIds.all { it in completedIds } }
                .sortedByDescending { it.priority }

            if (readyWave.isEmpty()) {
                if (remaining.isEmpty()) break
                val reason = "Unresolvable dependency deadlock for: ${remaining.keys.joinToString()}"
                remaining.values.forEach { t ->
                    statusMap[t.id] = OrchestrationTaskStatus.FAILED
                    outcomes[t.id] = OrchestrationTaskOutcome(
                        t.id, t.title, null, null,
                        OrchestrationTaskStatus.FAILED,
                        reason
                    )
                }
                _activeStatuses.value = statusMap.toMap()
                return OrchestrationReport(
                    objective = objective,
                    succeeded = false,
                    deadlockDetected = true,
                    failureReason = reason,
                    taskOutcomes = outcomes.values.toList(),
                    messages = messages.toList(),
                    totalTokensUsed = totalTokens,
                    aggregatedSummary = reason,
                    startedAt = startedAt,
                    finishedAt = System.currentTimeMillis()
                )
            }

            readyWave.forEach { remaining.remove(it.id) }

            val waveResults = coroutineScope {
                readyWave.map { task ->
                    async {
                        semaphore.acquire()
                        try {
                            if (task.delegationDepth > config.maxDelegationDepth) {
                                return@async OrchestrationTaskOutcome(
                                    task.id, task.title, null, null,
                                    OrchestrationTaskStatus.FAILED,
                                    "Delegation depth ${task.delegationDepth} exceeds max ${config.maxDelegationDepth}"
                                )
                            }

                            val agent = task.assignedAgentId
                                ?.let { id -> agentRegistry.agents.value.firstOrNull { it.id == id && it.isActive } }
                                ?: agentRegistry.findBestAgentFor(task.requiredCapabilities)
                                ?: return@async OrchestrationTaskOutcome(
                                    task.id, task.title, null, null,
                                    OrchestrationTaskStatus.FAILED,
                                    "No active agent matches capabilities: ${task.requiredCapabilities.joinToString { it.displayName }}"
                                )

                            updateTaskStatus(task.id, OrchestrationTaskStatus.RUNNING)

                            val renderedPrompt = task.prompt.replace(Regex("""\{\{(\w+)\}\}""")) { m ->
                                summariesByTask[m.groupValues[1]]?.take(600).orEmpty()
                            }

                            emitMsg(
                                AgentMessage(
                                    type = AgentMessageType.TASK_REQUEST,
                                    fromAgentId = "orchestrator",
                                    toAgentId = agent.id,
                                    taskId = task.id,
                                    summary = "Assigned '${task.title}' to ${agent.name}"
                                )
                            )

                            val t0 = System.currentTimeMillis()
                            var attempts = 0
                            var lastError = ""
                            val maxAttempts = (task.maxRetries.coerceIn(0, 3)) + 1

                            while (attempts < maxAttempts) {
                                if (spentTokensCounter.get() >= config.totalTokenBudget) {
                                    hitBudget.set(true)
                                    lastError = "Skipped: token budget reached (${spentTokensCounter.get()} / ${config.totalTokenBudget})"
                                    break
                                }
                                attempts++
                                try {
                                    val res = withTimeout(task.timeoutMs.coerceIn(500L, 60_000L)) {
                                        runner(agent, task, renderedPrompt)
                                    }
                                    when (res) {
                                        is ValdevraResult.Success -> {
                                            val (outText, usedTok) = res.value
                                            spentTokensCounter.addAndGet(usedTok.coerceAtLeast(0))
                                            val concise = securityPolicy.redactSecrets(outText.trim().take(500))
                                            emitMsg(
                                                AgentMessage(
                                                    type = AgentMessageType.TASK_RESPONSE,
                                                    fromAgentId = agent.id,
                                                    toAgentId = "orchestrator",
                                                    taskId = task.id,
                                                    summary = concise.take(180)
                                                )
                                            )
                                            return@async OrchestrationTaskOutcome(
                                                task.id, task.title, agent.id, agent.name,
                                                OrchestrationTaskStatus.COMPLETED,
                                                concise, attempts, usedTok,
                                                System.currentTimeMillis() - t0
                                            )
                                        }
                                        is ValdevraResult.Failure -> {
                                            lastError = securityPolicy.redactSecrets("${res.code}: ${res.message}")
                                        }
                                    }
                                } catch (ce: CancellationException) {
                                    throw ce
                                } catch (e: Exception) {
                                    lastError = securityPolicy.redactSecrets(e.localizedMessage ?: e::class.simpleName ?: "Execution failure")
                                }
                            }

                            emitMsg(
                                AgentMessage(
                                    type = AgentMessageType.ERROR,
                                    fromAgentId = agent.id,
                                    toAgentId = "orchestrator",
                                    taskId = task.id,
                                    summary = "Failed after $attempts attempt(s): $lastError"
                                )
                            )
                            OrchestrationTaskOutcome(
                                task.id, task.title, agent.id, agent.name,
                                OrchestrationTaskStatus.FAILED,
                                lastError.ifBlank { "Task failed" },
                                attempts, 0,
                                System.currentTimeMillis() - t0
                            )
                        } finally {
                            semaphore.release()
                        }
                    }
                }.awaitAll()
            }

            waveResults.forEach { outcome ->
                outcomes[outcome.taskId] = outcome
                statusMap[outcome.taskId] = outcome.status
                totalTokens += outcome.tokensUsed
                if (outcome.status == OrchestrationTaskStatus.COMPLETED) {
                    completedIds.add(outcome.taskId)
                    summariesByTask[outcome.taskId] = outcome.summary
                } else {
                    failedIds.add(outcome.taskId)
                }
            }
            if (totalTokens > config.totalTokenBudget || hitBudget.get()) {
                budgetExceeded = true
                abortReason = "Token budget exceeded ($totalTokens / ${config.totalTokenBudget})"
            }
            _activeStatuses.value = statusMap.toMap()
        }

        val succeeded = failedIds.isEmpty() && !budgetExceeded
        val aggregated = buildString {
            append(if (succeeded) "Orchestration succeeded" else "Orchestration incomplete")
            append(" (${completedIds.size}/${tasks.size} tasks completed, $totalTokens tokens):\n")
            outcomes.values.forEach { o ->
                append("- [${o.status.name}] ${o.title} (${o.assignedAgentName ?: "unassigned"}): ${o.summary.take(160)}\n")
            }
        }.trim()

        observability.record(
            kind = TraceEventKind.AGENT_RUN,
            title = "Orchestration: ${objective.take(40)}",
            detail = "${completedIds.size}/${tasks.size} completed · ${messages.size} messages",
            success = succeeded,
            latencyMs = System.currentTimeMillis() - startedAt,
            tokensReported = totalTokens
        )

        return OrchestrationReport(
            objective = objective,
            succeeded = succeeded,
            deadlockDetected = false,
            budgetExceeded = budgetExceeded,
            failureReason = abortReason ?: if (!succeeded) "One or more tasks failed." else null,
            taskOutcomes = outcomes.values.toList(),
            messages = messages.toList(),
            totalTokensUsed = totalTokens,
            aggregatedSummary = aggregated,
            startedAt = startedAt,
            finishedAt = System.currentTimeMillis()
        )
    }
}
