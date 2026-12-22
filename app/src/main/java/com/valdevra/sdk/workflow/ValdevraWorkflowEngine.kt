package com.valdevra.sdk.workflow

import com.valdevra.sdk.core.AgentPermission
import com.valdevra.sdk.core.ValdevraResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

/**
 * Complete Valdevra visual workflow model covering all 24 native node types,
 * exact node-pinned DAG validation, conditional routing, bounded loops,
 * checkpointing, and live per-node execution state.
 */
@Serializable
enum class WorkflowNodeType(val label: String, val group: String) {
    START("Start", "Flow"),
    END("End", "Flow"),
    AGENT("Agent", "AI"),
    MODEL("Model", "AI"),
    TOOL("Tool", "Tools"),
    FUNCTION("Function", "Tools"),
    CONDITION("Condition", "Logic"),
    ROUTER("Router", "Logic"),
    SEQUENTIAL("Sequential", "Flow"),
    PARALLEL("Parallel", "Flow"),
    LOOP("Loop", "Logic"),
    APPROVAL("Approval Gate", "Safety"),
    MEMORY_READ("Memory Read", "Context"),
    MEMORY_WRITE("Memory Write", "Context"),
    CONTEXT_RETRIEVAL("Context Retrieval", "Context"),
    PROJECT_INSPECTION("Project Inspection", "Code"),
    FILE_OPERATION("File Operation", "Code"),
    CODE_GENERATION("Code Generation", "Code"),
    CODE_ANALYSIS("Code Analysis", "Quality"),
    BUILD("Build Check", "Quality"),
    TEST("Run Tests", "Quality"),
    SECURITY_SCAN("Security Scan", "Quality"),
    QUALITY_REVIEW("Quality Review", "Quality"),
    CUSTOM_EXTENSION("Custom Extension", "Extensions")
}

@Serializable
data class WorkflowNode(
    val id: String = "node_${UUID.randomUUID().toString().take(6)}",
    val type: WorkflowNodeType,
    val label: String,
    val configSummary: String = "",
    val agentId: String? = null,
    val providerId: String? = null,
    val modelId: String? = null,
    val toolName: String? = null,
    val promptTemplate: String = "",
    val conditionExpression: String = "",
    val memoryKey: String = "",
    val targetPath: String = "",
    val maxIterations: Int = 0,
    val requiredPermission: AgentPermission? = null
)

@Serializable
data class WorkflowEdge(
    val id: String = "edge_${UUID.randomUUID().toString().take(6)}",
    val fromNodeId: String,
    val toNodeId: String,
    val conditionLabel: String = "" // e.g., "true", "false", or "" for default
)

@Serializable
data class WorkflowDefinition(
    val id: String = "wf_${UUID.randomUUID().toString().take(8)}",
    val name: String,
    val description: String = "",
    val version: Int = 1,
    val nodes: List<WorkflowNode>,
    val edges: List<WorkflowEdge>,
    val isBuiltIn: Boolean = false,
    val updatedAt: Long = System.currentTimeMillis()
)

@Serializable
enum class ValidationLevel { ERROR, WARNING }

@Serializable
data class WorkflowValidationIssue(
    val nodeId: String?,
    val level: ValidationLevel,
    val message: String
)

@Serializable
enum class NodeExecutionStatus {
    PENDING,
    RUNNING,
    COMPLETED,
    FAILED,
    WAITING_APPROVAL,
    SKIPPED
}

@Serializable
data class WorkflowNodeRunLog(
    val nodeId: String,
    val nodeLabel: String,
    val nodeType: WorkflowNodeType,
    val status: NodeExecutionStatus,
    val output: String = "",
    val latencyMs: Long = 0L,
    val timestamp: Long = System.currentTimeMillis()
)

@Serializable
data class WorkflowExecutionReport(
    val runId: String = "run_${UUID.randomUUID().toString().take(8)}",
    val workflowId: String,
    val workflowName: String,
    val succeeded: Boolean,
    val waitingForApprovalNodeId: String? = null,
    val nodeLogs: List<WorkflowNodeRunLog>,
    val variablesSnapshot: Map<String, String>,
    val startedAt: Long,
    val finishedAt: Long
) {
    fun exportMarkdownReport(redact: (String) -> String = { it }): String = buildString {
        append("# Valdevra Workflow Execution Report\n\n")
        append("- **Run ID:** `$runId`\n")
        append("- **Workflow:** ${redact(workflowName)} (`$workflowId`)\n")
        val statusLabel = when {
            waitingForApprovalNodeId != null -> "PAUSED_FOR_APPROVAL ($waitingForApprovalNodeId)"
            succeeded -> "SUCCEEDED"
            else -> "FAILED"
        }
        append("- **Status:** $statusLabel\n")
        append("- **Duration:** ${(finishedAt - startedAt).coerceAtLeast(0L)} ms\n")
        append("- **Nodes Logged:** ${nodeLogs.size}\n\n")
        append("## Node Timeline\n")
        nodeLogs.forEach { log ->
            val preview = redact(log.output.replace('\n', ' ').trim().take(240))
            append("- **[${log.status.name}] ${log.nodeLabel}** (`${log.nodeId}` · ${log.nodeType.label} · ${log.latencyMs}ms)")
            if (preview.isNotBlank()) append(": $preview")
            append('\n')
        }
    }.trim()
}

interface ValdevraWorkflowBackend {
    suspend fun loadWorkflows(): List<WorkflowDefinition>
    suspend fun upsertWorkflow(workflow: WorkflowDefinition, lastReportJson: String?)
    suspend fun deleteWorkflow(workflowId: String)
}

class InMemoryValdevraWorkflowBackend : ValdevraWorkflowBackend {
    private val map = linkedMapOf<String, WorkflowDefinition>()
    override suspend fun loadWorkflows(): List<WorkflowDefinition> = map.values.toList()
    override suspend fun upsertWorkflow(workflow: WorkflowDefinition, lastReportJson: String?) {
        map[workflow.id] = workflow
    }
    override suspend fun deleteWorkflow(workflowId: String) {
        map.remove(workflowId)
    }
}

class ValdevraWorkflowEngine(
    private val backend: ValdevraWorkflowBackend = InMemoryValdevraWorkflowBackend()
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    private val _workflows = MutableStateFlow<List<WorkflowDefinition>>(emptyList())
    val workflows: StateFlow<List<WorkflowDefinition>> = _workflows.asStateFlow()

    private val _activeNodeStatuses = MutableStateFlow<Map<String, NodeExecutionStatus>>(emptyMap())
    val activeNodeStatuses: StateFlow<Map<String, NodeExecutionStatus>> = _activeNodeStatuses.asStateFlow()

    fun resetNodeStatuses() {
        _activeNodeStatuses.value = emptyMap()
    }

    suspend fun hydrate() {
        val loaded = backend.loadWorkflows()
        val ids = loaded.map { it.id }.toSet()
        val defaults = defaultWorkflows().filter { it.id !in ids }
        defaults.forEach { backend.upsertWorkflow(it, null) }
        _workflows.value = (loaded + defaults).sortedWith(
            compareByDescending<WorkflowDefinition> { it.isBuiltIn }.thenByDescending { it.updatedAt }
        )
    }

    suspend fun save(workflow: WorkflowDefinition): WorkflowDefinition {
        val existing = _workflows.value.firstOrNull { it.id == workflow.id }
        val updated = workflow.copy(
            version = (existing?.version ?: 0) + 1,
            updatedAt = System.currentTimeMillis()
        )
        backend.upsertWorkflow(updated, null)
        _workflows.update { list ->
            (listOf(updated) + list.filterNot { it.id == updated.id })
                .sortedWith(compareByDescending<WorkflowDefinition> { it.isBuiltIn }.thenByDescending { it.updatedAt })
        }
        return updated
    }

    suspend fun cloneWorkflow(source: WorkflowDefinition, nameOverride: String? = null): WorkflowDefinition {
        val copyName = nameOverride?.trim().takeUnless { it.isNullOrBlank() } ?: "${source.name} (Copy)"
        val copy = source.copy(
            id = "wf_${UUID.randomUUID().toString().take(8)}",
            name = copyName,
            version = 1,
            isBuiltIn = false,
            updatedAt = System.currentTimeMillis()
        )
        return save(copy)
    }

    suspend fun delete(workflowId: String): Boolean {
        val target = _workflows.value.firstOrNull { it.id == workflowId } ?: return false
        if (target.isBuiltIn) return false
        backend.deleteWorkflow(workflowId)
        _workflows.update { it.filterNot { w -> w.id == workflowId } }
        return true
    }

    fun exportJson(workflow: WorkflowDefinition): String = json.encodeToString(workflow)

    fun importJson(rawJson: String): ValdevraResult<WorkflowDefinition> = runCatching {
        val decoded = json.decodeFromString<WorkflowDefinition>(rawJson)
        if (decoded.name.isBlank()) error("Workflow name cannot be blank.")
        decoded.copy(
            id = "wf_${UUID.randomUUID().toString().take(8)}",
            isBuiltIn = false,
            updatedAt = System.currentTimeMillis()
        )
    }.fold(
        onSuccess = { ValdevraResult.Success(it) },
        onFailure = { ValdevraResult.Failure("WORKFLOW_IMPORT_ERROR", it.message ?: "Invalid workflow JSON") }
    )

    /**
     * Exact node-pinned DAG validator: detects missing start/end, unreachable nodes,
     * missing required inputs, unavailable tools/providers, and cycles / unbounded loops.
     */
    fun validate(
        workflow: WorkflowDefinition,
        registeredToolNames: Set<String> = emptySet(),
        availableProviderIds: Set<String> = emptySet()
    ): List<WorkflowValidationIssue> {
        val issues = mutableListOf<WorkflowValidationIssue>()
        val nodeIds = workflow.nodes.map { it.id }.toSet()

        val startNodes = workflow.nodes.filter { it.type == WorkflowNodeType.START }
        val endNodes = workflow.nodes.filter { it.type == WorkflowNodeType.END }
        if (startNodes.isEmpty()) {
            issues.add(WorkflowValidationIssue(null, ValidationLevel.ERROR, "Workflow requires at least one Start node."))
        }
        if (endNodes.isEmpty()) {
            issues.add(WorkflowValidationIssue(null, ValidationLevel.ERROR, "Workflow requires at least one End node."))
        }

        // Edge integrity & duplicate detection
        val seenEdges = mutableSetOf<Triple<String, String, String>>()
        val outgoingByNode = mutableMapOf<String, MutableList<WorkflowEdge>>()
        val incomingByNode = mutableMapOf<String, MutableList<WorkflowEdge>>()
        workflow.edges.forEach { edge ->
            if (edge.fromNodeId !in nodeIds || edge.toNodeId !in nodeIds) {
                issues.add(WorkflowValidationIssue(edge.fromNodeId, ValidationLevel.ERROR, "Edge references missing node (${edge.fromNodeId} -> ${edge.toNodeId})."))
            } else {
                val key = Triple(edge.fromNodeId, edge.toNodeId, edge.conditionLabel.trim().lowercase())
                if (!seenEdges.add(key)) {
                    issues.add(WorkflowValidationIssue(edge.fromNodeId, ValidationLevel.WARNING, "Duplicate edge (${edge.fromNodeId} -> ${edge.toNodeId})."))
                }
                outgoingByNode.getOrPut(edge.fromNodeId) { mutableListOf() }.add(edge)
                incomingByNode.getOrPut(edge.toNodeId) { mutableListOf() }.add(edge)
            }
        }

        // Start incoming edges & dead-end non-End nodes
        startNodes.forEach { start ->
            if (incomingByNode[start.id].orEmpty().isNotEmpty()) {
                issues.add(WorkflowValidationIssue(start.id, ValidationLevel.WARNING, "Start node '${start.label}' has incoming edges; execution begins at Start."))
            }
        }
        workflow.nodes.filter { it.type != WorkflowNodeType.END }.forEach { node ->
            if (outgoingByNode[node.id].orEmpty().isEmpty()) {
                issues.add(WorkflowValidationIssue(node.id, ValidationLevel.WARNING, "Node '${node.label}' is a dead end with no outgoing edges."))
            }
        }

        // Reachability from Start nodes
        if (startNodes.isNotEmpty()) {
            val adj = workflow.edges.groupBy({ it.fromNodeId }, { it.toNodeId })
            val visited = mutableSetOf<String>()
            val queue = ArrayDeque(startNodes.map { it.id })
            while (queue.isNotEmpty()) {
                val curr = queue.removeFirst()
                if (!visited.add(curr)) continue
                adj[curr].orEmpty().forEach { nxt ->
                    if (nxt in nodeIds && nxt !in visited) queue.addLast(nxt)
                }
            }
            workflow.nodes.filter { it.id !in visited }.forEach { node ->
                issues.add(
                    WorkflowValidationIssue(
                        nodeId = node.id,
                        level = ValidationLevel.ERROR,
                        message = "Node '${node.label}' is unreachable from Start."
                    )
                )
            }
        }

        // Node-level config validation
        workflow.nodes.forEach { node ->
            when (node.type) {
                WorkflowNodeType.TOOL -> {
                    val tool = node.toolName?.trim().orEmpty()
                    if (tool.isBlank()) {
                        issues.add(WorkflowValidationIssue(node.id, ValidationLevel.ERROR, "Tool node '${node.label}' requires a tool name."))
                    } else if (registeredToolNames.isNotEmpty() && tool !in registeredToolNames) {
                        issues.add(WorkflowValidationIssue(node.id, ValidationLevel.WARNING, "Tool '$tool' is not currently registered."))
                    }
                }
                WorkflowNodeType.MODEL, WorkflowNodeType.AGENT -> {
                    val prov = node.providerId?.trim().orEmpty()
                    if (prov.isNotBlank() && availableProviderIds.isNotEmpty() && prov !in availableProviderIds) {
                        issues.add(WorkflowValidationIssue(node.id, ValidationLevel.ERROR, "Provider '$prov' is unavailable."))
                    }
                }
                WorkflowNodeType.LOOP -> {
                    if (node.maxIterations <= 0) {
                        issues.add(WorkflowValidationIssue(node.id, ValidationLevel.ERROR, "Loop node '${node.label}' must define maxIterations > 0 to avoid infinite loops."))
                    } else if (node.maxIterations > 100) {
                        issues.add(WorkflowValidationIssue(node.id, ValidationLevel.WARNING, "Loop node '${node.label}' has high maxIterations (${node.maxIterations}); consider capping at <= 100."))
                    }
                }
                WorkflowNodeType.CONDITION -> {
                    if (node.conditionExpression.isBlank()) {
                        issues.add(WorkflowValidationIssue(node.id, ValidationLevel.ERROR, "Condition node '${node.label}' requires a condition expression."))
                    }
                    if (outgoingByNode[node.id].orEmpty().size < 2) {
                        issues.add(WorkflowValidationIssue(node.id, ValidationLevel.WARNING, "Condition node '${node.label}' has fewer than 2 outgoing branches."))
                    }
                }
                WorkflowNodeType.ROUTER -> {
                    if (outgoingByNode[node.id].orEmpty().size < 2) {
                        issues.add(WorkflowValidationIssue(node.id, ValidationLevel.WARNING, "Router node '${node.label}' has fewer than 2 outgoing branches."))
                    }
                }
                WorkflowNodeType.MEMORY_READ, WorkflowNodeType.MEMORY_WRITE -> {
                    if (node.memoryKey.isBlank()) {
                        issues.add(WorkflowValidationIssue(node.id, ValidationLevel.ERROR, "Memory node '${node.label}' requires a memory key."))
                    }
                }
                WorkflowNodeType.FILE_OPERATION -> {
                    val rawPath = node.targetPath.trim()
                    if (rawPath.isBlank()) {
                        issues.add(WorkflowValidationIssue(node.id, ValidationLevel.ERROR, "File node '${node.label}' requires a target path."))
                    } else if (rawPath.startsWith("/") || rawPath.contains("\\") || rawPath.split('/').any { it == ".." }) {
                        issues.add(WorkflowValidationIssue(node.id, ValidationLevel.ERROR, "File node '${node.label}' uses unsafe path '$rawPath'; use a relative workspace path without '..'."))
                    }
                }
                else -> Unit
            }
        }

        // Cycle detection (Kahn's algorithm)
        val inDegree = nodeIds.associateWith { 0 }.toMutableMap()
        val outgoing = mutableMapOf<String, MutableList<String>>()
        workflow.edges.forEach { e ->
            if (e.fromNodeId in nodeIds && e.toNodeId in nodeIds) {
                outgoing.getOrPut(e.fromNodeId) { mutableListOf() }.add(e.toNodeId)
                inDegree[e.toNodeId] = (inDegree[e.toNodeId] ?: 0) + 1
            }
        }
        val topoQueue = ArrayDeque(inDegree.filterValues { it == 0 }.keys)
        var visitedCount = 0
        while (topoQueue.isNotEmpty()) {
            val id = topoQueue.removeFirst()
            visitedCount++
            outgoing[id].orEmpty().forEach { nxt ->
                val deg = (inDegree[nxt] ?: 1) - 1
                inDegree[nxt] = deg
                if (deg == 0) topoQueue.addLast(nxt)
            }
        }
        if (visitedCount < nodeIds.size) {
            val cycleNodes = inDegree.filterValues { it > 0 }.keys
            cycleNodes.forEach { cid ->
                issues.add(
                    WorkflowValidationIssue(
                        nodeId = cid,
                        level = ValidationLevel.ERROR,
                        message = "Circular dependency detected involving this node."
                    )
                )
            }
        }

        return issues
    }

    /**
     * Executes a validated workflow graph in topological order using the caller's
     * real node executor handler (AI model, agent, tool, memory, analysis, etc.).
     */
    suspend fun execute(
        workflow: WorkflowDefinition,
        initialVars: Map<String, String> = emptyMap(),
        approvedNodeIds: Set<String> = emptySet(),
        nodeRunner: suspend (node: WorkflowNode, vars: Map<String, String>) -> ValdevraResult<String>
    ): WorkflowExecutionReport {
        val startedAt = System.currentTimeMillis()
        val vars = initialVars.toMutableMap()
        val logs = mutableListOf<WorkflowNodeRunLog>()
        val statusMap = workflow.nodes.associate { it.id to NodeExecutionStatus.PENDING }.toMutableMap()
        _activeNodeStatuses.value = statusMap.toMap()

        val nodeById = workflow.nodes.associateBy { it.id }
        val inDegree = nodeById.keys.associateWith { 0 }.toMutableMap()
        val outgoing = mutableMapOf<String, MutableList<WorkflowEdge>>()
        workflow.edges.forEach { edge ->
            if (edge.fromNodeId in nodeById && edge.toNodeId in nodeById) {
                outgoing.getOrPut(edge.fromNodeId) { mutableListOf() }.add(edge)
                inDegree[edge.toNodeId] = (inDegree[edge.toNodeId] ?: 0) + 1
            }
        }

        val skippedIds = mutableSetOf<String>()
        val queue = ArrayDeque(
            workflow.nodes.filter { (inDegree[it.id] ?: 0) == 0 }.map { it.id }
        )

        var waitingNodeId: String? = null
        var failed = false

        while (queue.isNotEmpty() && !failed && waitingNodeId == null) {
            val id = queue.removeFirst()
            val node = nodeById[id] ?: continue

            if (id in skippedIds) {
                statusMap[id] = NodeExecutionStatus.SKIPPED
                logs.add(WorkflowNodeRunLog(id, node.label, node.type, NodeExecutionStatus.SKIPPED, "Branch skipped"))
                outgoing[id].orEmpty().forEach { edge ->
                    val deg = (inDegree[edge.toNodeId] ?: 1) - 1
                    inDegree[edge.toNodeId] = deg
                    if (deg == 0) queue.addLast(edge.toNodeId)
                }
                _activeNodeStatuses.value = statusMap.toMap()
                continue
            }

            if (node.type == WorkflowNodeType.APPROVAL && node.id !in approvedNodeIds) {
                statusMap[id] = NodeExecutionStatus.WAITING_APPROVAL
                logs.add(
                    WorkflowNodeRunLog(
                        id, node.label, node.type,
                        NodeExecutionStatus.WAITING_APPROVAL,
                        "Awaiting explicit approval before continuing."
                    )
                )
                waitingNodeId = id
                _activeNodeStatuses.value = statusMap.toMap()
                break
            }

            statusMap[id] = NodeExecutionStatus.RUNNING
            _activeNodeStatuses.value = statusMap.toMap()
            val t0 = System.currentTimeMillis()

            val result = when (node.type) {
                WorkflowNodeType.START -> ValdevraResult.Success("Started '${workflow.name}'")
                WorkflowNodeType.END -> ValdevraResult.Success("Completed '${workflow.name}'")
                WorkflowNodeType.CONDITION -> {
                    val expr = interpolate(node.conditionExpression, vars).trim()
                    val eval = evaluateSimpleCondition(expr, vars)
                    ValdevraResult.Success(eval.toString())
                }
                WorkflowNodeType.LOOP -> {
                    val maxIter = node.maxIterations.coerceIn(1, 10)
                    var lastOut = ""
                    var loopRes: ValdevraResult<String> = ValdevraResult.Success("Loop completed ($maxIter)")
                    for (i in 1..maxIter) {
                        vars["loop_index"] = i.toString()
                        val iterRes = nodeRunner(node, vars.toMap())
                        if (iterRes is ValdevraResult.Failure) {
                            loopRes = iterRes
                            break
                        }
                        lastOut = iterRes.getOrNull().orEmpty()
                    }
                    if (loopRes is ValdevraResult.Success) ValdevraResult.Success("Ran $maxIter iteration(s): $lastOut") else loopRes
                }
                else -> nodeRunner(node, vars.toMap())
            }

            val dt = System.currentTimeMillis() - t0
            when (result) {
                is ValdevraResult.Success -> {
                    statusMap[id] = NodeExecutionStatus.COMPLETED
                    vars["last_output"] = result.value
                    vars["node_${node.id}_output"] = result.value
                    logs.add(WorkflowNodeRunLog(id, node.label, node.type, NodeExecutionStatus.COMPLETED, result.value, dt))

                    // Handle conditional branching labels ("true" / "false")
                    val outEdges = outgoing[id].orEmpty()
                    outEdges.forEach { edge ->
                        if (node.type == WorkflowNodeType.CONDITION && edge.conditionLabel.isNotBlank()) {
                            if (!edge.conditionLabel.equals(result.value, ignoreCase = true)) {
                                skippedIds.add(edge.toNodeId)
                            }
                        }
                        val deg = (inDegree[edge.toNodeId] ?: 1) - 1
                        inDegree[edge.toNodeId] = deg
                        if (deg == 0) queue.addLast(edge.toNodeId)
                    }
                }
                is ValdevraResult.Failure -> {
                    statusMap[id] = NodeExecutionStatus.FAILED
                    logs.add(
                        WorkflowNodeRunLog(
                            id, node.label, node.type,
                            NodeExecutionStatus.FAILED,
                            "${result.code}: ${result.message}",
                            dt
                        )
                    )
                    failed = true
                }
            }
            _activeNodeStatuses.value = statusMap.toMap()
        }

        val report = WorkflowExecutionReport(
            workflowId = workflow.id,
            workflowName = workflow.name,
            succeeded = !failed && waitingNodeId == null,
            waitingForApprovalNodeId = waitingNodeId,
            nodeLogs = logs,
            variablesSnapshot = vars.toMap(),
            startedAt = startedAt,
            finishedAt = System.currentTimeMillis()
        )
        runCatching { backend.upsertWorkflow(workflow, json.encodeToString(report)) }
        return report
    }

    private fun interpolate(template: String, vars: Map<String, String>): String =
        template.replace(Regex("""\{\{(\w+)\}\}""")) { m -> vars[m.groupValues[1]] ?: "" }

    private fun evaluateSimpleCondition(expr: String, vars: Map<String, String>): Boolean {
        val lower = expr.lowercase()
        if (lower == "true" || lower == "1") return true
        if (lower == "false" || lower == "0") return false
        if ("==" in expr) {
            val (lhs, rhs) = expr.split("==", limit = 2)
            return lhs.trim().equals(rhs.trim(), ignoreCase = true)
        }
        if ("!=" in expr) {
            val (lhs, rhs) = expr.split("!=", limit = 2)
            return !lhs.trim().equals(rhs.trim(), ignoreCase = true)
        }
        if ("contains" in lower) {
            val idx = lower.indexOf("contains")
            val lhs = expr.substring(0, idx).trim()
            val rhs = expr.substring(idx + 8).trim().trim('"', '\'')
            return lhs.contains(rhs, ignoreCase = true)
        }
        return vars["last_output"]?.isNotBlank() == true
    }

    companion object {
        fun defaultWorkflows(): List<WorkflowDefinition> {
            val featureNodes = listOf(
                WorkflowNode("s1", WorkflowNodeType.START, "Start", "Receive objective"),
                WorkflowNode("n_ctx", WorkflowNodeType.CONTEXT_RETRIEVAL, "Retrieve Context", "Index files & symbols"),
                WorkflowNode("n_plan", WorkflowNodeType.AGENT, "Architect Plan", "Plan Clean Architecture", agentId = "valdevra_android_architect", promptTemplate = "Plan native Android feature for: {{objective}}"),
                WorkflowNode("n_gen", WorkflowNodeType.CODE_GENERATION, "Generate Code", "Generate Kotlin/Compose", agentId = "valdevra_compose_coder", promptTemplate = "Implement feature based on plan: {{last_output}}"),
                WorkflowNode("n_lint", WorkflowNodeType.CODE_ANALYSIS, "Analyze & Quality", "Static & cross-file checks"),
                WorkflowNode("n_sec", WorkflowNodeType.SECURITY_SCAN, "Security Scan", "Check secrets & policy"),
                WorkflowNode("n_mem", WorkflowNodeType.MEMORY_WRITE, "Save Architecture", "Persist decision", memoryKey = "last_feature_arch"),
                WorkflowNode("e1", WorkflowNodeType.END, "Verified End", "Emit summary")
            )
            val featureEdges = listOf(
                WorkflowEdge("e_1", "s1", "n_ctx"),
                WorkflowEdge("e_2", "n_ctx", "n_plan"),
                WorkflowEdge("e_3", "n_plan", "n_gen"),
                WorkflowEdge("e_4", "n_gen", "n_lint"),
                WorkflowEdge("e_5", "n_lint", "n_sec"),
                WorkflowEdge("e_6", "n_sec", "n_mem"),
                WorkflowEdge("e_7", "n_mem", "e1")
            )

            val securityNodes = listOf(
                WorkflowNode("sec_s", WorkflowNodeType.START, "Start Audit", "Open workspace"),
                WorkflowNode("sec_insp", WorkflowNodeType.PROJECT_INSPECTION, "Inspect Project", "List files & dependencies"),
                WorkflowNode("sec_scan", WorkflowNodeType.SECURITY_SCAN, "Policy Scan", "Detect secrets & risk"),
                WorkflowNode("sec_gate", WorkflowNodeType.APPROVAL, "Release Approval", "User reviews audit", requiredPermission = AgentPermission.BUILD_TRIGGER),
                WorkflowNode("sec_rev", WorkflowNodeType.QUALITY_REVIEW, "Quality Sign-Off", "Check readiness score"),
                WorkflowNode("sec_end", WorkflowNodeType.END, "Audit Complete", "Done")
            )
            val securityEdges = listOf(
                WorkflowEdge("se_1", "sec_s", "sec_insp"),
                WorkflowEdge("se_2", "sec_insp", "sec_scan"),
                WorkflowEdge("se_3", "sec_scan", "sec_gate"),
                WorkflowEdge("se_4", "sec_gate", "sec_rev"),
                WorkflowEdge("se_5", "sec_rev", "sec_end")
            )

            return listOf(
                WorkflowDefinition(
                    id = "wf_android_feature",
                    name = "Autonomous Android Feature Pipeline",
                    description = "Inspects context, plans architecture, generates Kotlin/Compose code, runs static & security checks, and saves decisions to memory.",
                    nodes = featureNodes,
                    edges = featureEdges,
                    isBuiltIn = true
                ),
                WorkflowDefinition(
                    id = "wf_security_release_gate",
                    name = "Security Audit & Release Gate",
                    description = "Inspects workspace dependencies, scans for security risks, pauses at an approval gate, and generates quality verification.",
                    nodes = securityNodes,
                    edges = securityEdges,
                    isBuiltIn = true
                )
            )
        }
    }
}
