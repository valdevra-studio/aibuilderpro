package com.example.core.agent.continuous

import com.example.core.agent.GenerationPlan
import com.example.core.agent.PlannedFileSpec
import java.util.Locale

/**
 * Module: generation-scheduler
 * Dependency-aware task DAG builder & scheduler supporting sequential, parallel,
 * dependency, conditional, iterative, priority, and recovery execution while
 * preventing duplicate task dispatch and conflicting concurrent file writes.
 */
object GenerationScheduler {

    fun buildTaskGraph(plan: GenerationPlan): List<GenerationTask> {
        val specs = plan.files.distinctBy { it.path.trim().trimStart('/') }
        val byKind = specs.groupBy { classifyKind(it) }

        val configIds = mutableListOf<String>()
        val coreIds = mutableListOf<String>()
        val apiIds = mutableListOf<String>()
        val uiIds = mutableListOf<String>()
        val tasks = mutableListOf<GenerationTask>()

        fun makeId(prefix: String, path: String, idx: Int): String {
            val slug = path.lowercase(Locale.US).replace(Regex("[^a-z0-9]+"), "_").trim('_').take(28)
            return "task_${prefix}_${idx}_$slug"
        }

        // 1. Config / manifest tasks (parallel-safe across distinct files, highest priority)
        byKind[TaskKind.CONFIG].orEmpty().forEachIndexed { idx, spec ->
            val id = makeId("cfg", spec.path, idx)
            configIds.add(id)
            tasks.add(
                GenerationTask(
                    id = id,
                    title = "Configure ${spec.path.substringAfterLast('/')}",
                    targetPath = spec.path,
                    purpose = spec.purpose,
                    kind = TaskKind.CONFIG,
                    dependsOn = emptyList(),
                    priority = 100 - idx,
                    mode = ExecutionMode.PARALLEL,
                    assignedAgent = AgentRole.ARCHITECT
                )
            )
        }

        // 2. Core domain/model/storage tasks (depend on config)
        byKind[TaskKind.CORE].orEmpty().forEachIndexed { idx, spec ->
            val id = makeId("core", spec.path, idx)
            coreIds.add(id)
            tasks.add(
                GenerationTask(
                    id = id,
                    title = "Implement ${spec.path.substringAfterLast('/')}",
                    targetPath = spec.path,
                    purpose = spec.purpose,
                    kind = TaskKind.CORE,
                    dependsOn = configIds.toList(),
                    priority = 85 - idx,
                    mode = ExecutionMode.PARALLEL,
                    assignedAgent = AgentRole.CODER
                )
            )
        }

        // 3. API / networking / repository integration tasks (depend on config + core)
        byKind[TaskKind.API].orEmpty().forEachIndexed { idx, spec ->
            val id = makeId("api", spec.path, idx)
            apiIds.add(id)
            tasks.add(
                GenerationTask(
                    id = id,
                    title = "Integrate ${spec.path.substringAfterLast('/')}",
                    targetPath = spec.path,
                    purpose = spec.purpose,
                    kind = TaskKind.API,
                    dependsOn = (configIds + coreIds).distinct(),
                    priority = 75 - idx,
                    mode = ExecutionMode.PARALLEL,
                    assignedAgent = AgentRole.INTEGRATOR
                )
            )
        }

        // 4. UI component tasks (depend on config + core + api)
        byKind[TaskKind.UI].orEmpty().forEachIndexed { idx, spec ->
            val id = makeId("ui", spec.path, idx)
            uiIds.add(id)
            tasks.add(
                GenerationTask(
                    id = id,
                    title = "Build UI ${spec.path.substringAfterLast('/')}",
                    targetPath = spec.path,
                    purpose = spec.purpose,
                    kind = TaskKind.UI,
                    dependsOn = (configIds + coreIds + apiIds).distinct(),
                    priority = 65 - idx,
                    mode = ExecutionMode.PARALLEL,
                    assignedAgent = AgentRole.CODER
                )
            )
        }

        // 5. Test generation & verification tasks (depend on all source tasks)
        val allSourceIds = (configIds + coreIds + apiIds + uiIds).distinct()
        val testIds = mutableListOf<String>()
        byKind[TaskKind.TEST].orEmpty().forEachIndexed { idx, spec ->
            val id = makeId("test", spec.path, idx)
            testIds.add(id)
            tasks.add(
                GenerationTask(
                    id = id,
                    title = "Author tests ${spec.path.substringAfterLast('/')}",
                    targetPath = spec.path,
                    purpose = spec.purpose,
                    kind = TaskKind.TEST,
                    dependsOn = allSourceIds,
                    priority = 50 - idx,
                    mode = ExecutionMode.DEPENDENCY,
                    assignedAgent = AgentRole.TESTER
                )
            )
        }

        // 6. Final integration & verification task
        tasks.add(
            GenerationTask(
                id = "task_integrate_verify",
                title = "Run integration, validation & test verification",
                targetPath = "__workspace_verification__",
                purpose = "Verify cross-file imports, dependencies, syntax, tests, and completion criteria.",
                kind = TaskKind.VALIDATION,
                dependsOn = (allSourceIds + testIds).distinct(),
                priority = 20,
                mode = ExecutionMode.SEQUENTIAL,
                assignedAgent = AgentRole.VALIDATOR
            )
        )

        return tasks
    }

    private fun classifyKind(spec: PlannedFileSpec): TaskKind {
        val cat = spec.category.lowercase(Locale.US)
        val pathLower = spec.path.lowercase(Locale.US)
        return when {
            cat == "test" || "test/" in pathLower || "tests/" in pathLower ||
                pathLower.contains("test.") || pathLower.endsWith("test.kt") -> TaskKind.TEST
            cat == "config" -> TaskKind.CONFIG
            cat == "api" -> TaskKind.API
            cat == "ui" -> TaskKind.UI
            cat == "core" -> TaskKind.CORE
            pathLower.endsWith(".json") || pathLower.endsWith(".toml") ||
                pathLower.endsWith(".yaml") || pathLower.endsWith(".yml") ||
                pathLower.endsWith(".gradle.kts") || pathLower.endsWith("requirements.txt") ||
                pathLower.endsWith("readme.md") || pathLower.endsWith("androidmanifest.xml") -> TaskKind.CONFIG
            "api" in pathLower || "route" in pathLower || "client" in pathLower || "service" in pathLower -> TaskKind.API
            "ui/" in pathLower || "screen" in pathLower || "component" in pathLower ||
                pathLower.endsWith(".tsx") || pathLower.endsWith(".jsx") || pathLower.endsWith(".vue") ||
                pathLower.endsWith(".svelte") || pathLower.endsWith(".html") || pathLower.endsWith(".css") -> TaskKind.UI
            else -> TaskKind.CORE
        }
    }

    fun propagateBlockedTasks(tasks: List<GenerationTask>): List<GenerationTask> {
        val byId = tasks.associateBy { it.id }.toMutableMap()
        var changed = true
        while (changed) {
            changed = false
            for (task in tasks) {
                val current = byId[task.id] ?: continue
                if (current.status != TaskStatus.PENDING) continue
                val failedDep = current.dependsOn.firstOrNull { depId ->
                    val st = byId[depId]?.status
                    st == TaskStatus.FAILED || st == TaskStatus.BLOCKED
                }
                if (failedDep != null) {
                    byId[current.id] = current.copy(
                        status = TaskStatus.BLOCKED,
                        lastError = "Blocked by failed dependency '$failedDep'",
                        updatedAt = System.currentTimeMillis()
                    )
                    changed = true
                }
            }
        }
        return tasks.map { byId[it.id] ?: it }
    }

    fun hasDependencyCycle(tasks: List<GenerationTask>): Boolean {
        val inDegree = mutableMapOf<String, Int>()
        val dependents = mutableMapOf<String, MutableList<String>>()
        val ids = tasks.map { it.id }.toSet()
        for (t in tasks) {
            val validDeps = t.dependsOn.filter { it in ids }
            inDegree[t.id] = validDeps.size
            for (dep in validDeps) {
                dependents.getOrPut(dep) { mutableListOf() }.add(t.id)
            }
        }
        val queue = ArrayDeque(inDegree.filterValues { it == 0 }.keys)
        var visited = 0
        while (queue.isNotEmpty()) {
            val id = queue.removeFirst()
            visited++
            dependents[id].orEmpty().forEach { next ->
                val deg = (inDegree[next] ?: 1) - 1
                inDegree[next] = deg
                if (deg == 0) queue.addLast(next)
            }
        }
        return visited < tasks.size
    }

    /**
     * Selects up to [maxConcurrency] executable tasks that:
     * 1) Are currently PENDING
     * 2) Have all dependencies COMPLETED (or SKIPPED)
     * 3) Satisfy optional conditional predicates
     * 4) Do not share a conflicting targetPath with already-running tasks or each other
     */
    fun selectExecutableBatch(
        tasks: List<GenerationTask>,
        maxConcurrency: Int,
        activeFileLocks: Set<String> = emptySet(),
        activeConditions: Set<String> = emptySet()
    ): List<GenerationTask> {
        val byId = tasks.associateBy { it.id }
        val runningPaths = tasks.filter { it.status == TaskStatus.RUNNING }
            .map { normalizeTarget(it.targetPath) }
            .toMutableSet()
        runningPaths.addAll(activeFileLocks.map(::normalizeTarget))

        val ready = tasks.filter { task ->
            task.status == TaskStatus.PENDING &&
                (task.conditionKey == null || task.conditionKey in activeConditions) &&
                task.dependsOn.all { depId ->
                    val depStatus = byId[depId]?.status
                    depStatus == null || depStatus == TaskStatus.COMPLETED || depStatus == TaskStatus.SKIPPED
                }
        }.sortedWith(
            compareByDescending<GenerationTask> { it.mode == ExecutionMode.RECOVERY }
                .thenByDescending { it.priority }
                .thenBy { it.id }
        )

        if (ready.isEmpty()) return emptyList()

        val selected = mutableListOf<GenerationTask>()
        val cap = maxConcurrency.coerceAtLeast(1)

        for (candidate in ready) {
            val normPath = normalizeTarget(candidate.targetPath)
            if (normPath in runningPaths) continue

            if (candidate.mode == ExecutionMode.SEQUENTIAL ||
                candidate.kind == TaskKind.VALIDATION ||
                candidate.kind == TaskKind.INTEGRATION
            ) {
                if (selected.isEmpty() && tasks.none { it.status == TaskStatus.RUNNING }) {
                    selected.add(candidate)
                }
                break
            }

            selected.add(candidate)
            runningPaths.add(normPath)
            if (selected.size >= cap) break
        }
        return selected
    }

    private fun normalizeTarget(path: String): String =
        path.trim().trimStart('/').lowercase(Locale.US)
}
