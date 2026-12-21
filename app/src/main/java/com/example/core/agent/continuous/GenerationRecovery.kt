package com.example.core.agent.continuous

import com.example.core.common.BuildDiagnostic
import com.example.core.common.DiagnosticSeverity
import com.example.core.common.FrameworkType
import java.util.UUID
import kotlin.math.min
import kotlin.math.pow

/**
 * Module: generation-recovery
 * Classifies generation/validation/test errors, applies bounded exponential backoff,
 * creates minimal recovery tasks, and isolates permanent failures so unrelated tasks proceed.
 */
enum class ErrorCategory(val label: String) {
    SYNTAX_OR_TYPE("Syntax / Type Error"),
    UNRESOLVED_IMPORT("Unresolved Import / Symbol"),
    MISSING_DEPENDENCY("Missing Dependency"),
    TEST_FAILURE("Test Failure"),
    NETWORK_OR_PROVIDER("Network / AI Provider Failure"),
    RATE_LIMIT("Provider Rate Limit"),
    POLICY_OR_PROTECTED_FILE("Policy / Protected File"),
    TIMEOUT_OR_STALLED("Timeout / Stalled Execution"),
    UNKNOWN("Unexpected Error")
}

sealed interface RecoveryAction {
    data class RetryWithBackoff(
        val task: GenerationTask,
        val repairTask: GenerationTask?,
        val backoffMs: Long,
        val category: ErrorCategory
    ) : RecoveryAction

    data class IsolatePermanentFailure(
        val failedTask: GenerationTask,
        val category: ErrorCategory,
        val reason: String
    ) : RecoveryAction
}

object GenerationRecovery {

    fun classifyError(
        message: String,
        diagnostics: List<BuildDiagnostic> = emptyList()
    ): ErrorCategory {
        val lower = message.lowercase()
        val rules = diagnostics.map { it.rule.lowercase() }.toSet()
        return when {
            "rate limit" in lower || "429" in lower || "too many requests" in lower -> ErrorCategory.RATE_LIMIT
            "protected" in lower || "rejected" in lower || "approval" in lower -> ErrorCategory.POLICY_OR_PROTECTED_FILE
            "timeout" in lower || "stalled" in lower -> ErrorCategory.TIMEOUT_OR_STALLED
            "network" in lower || "offline" in lower || "socket" in lower || "503" in lower -> ErrorCategory.NETWORK_OR_PROVIDER
            "test" in lower && ("fail" in lower || "assert" in lower) -> ErrorCategory.TEST_FAILURE
            rules.any { "import" in it } || "unresolved" in lower || "cannot find symbol" in lower -> ErrorCategory.UNRESOLVED_IMPORT
            rules.any { "dep" in it || "manifest" in it } || "missing package" in lower -> ErrorCategory.MISSING_DEPENDENCY
            diagnostics.any { it.severity == DiagnosticSeverity.ERROR } || "syntax" in lower -> ErrorCategory.SYNTAX_OR_TYPE
            else -> ErrorCategory.UNKNOWN
        }
    }

    fun computeBackoffMs(retryAttempt: Int, baseDelayMs: Long = 150L, maxDelayMs: Long = 4_000L): Long {
        if (retryAttempt <= 0) return 0L
        val exp = (baseDelayMs * 2.0.pow((retryAttempt - 1).coerceAtMost(6))).toLong()
        return min(exp, maxDelayMs)
    }

    fun planRecovery(
        session: ContinuousGenerationSession,
        failedTask: GenerationTask,
        errorMessage: String,
        diagnostics: List<BuildDiagnostic> = emptyList()
    ): RecoveryAction {
        val category = classifyError(errorMessage, diagnostics)
        val effectiveMaxRetries = min(failedTask.maxRetries, session.limits.maxRetryCount).coerceAtLeast(0)
        val currentRetries = maxOf(failedTask.retryCount, session.retryCounters[failedTask.id] ?: 0)

        if (category == ErrorCategory.POLICY_OR_PROTECTED_FILE) {
            return RecoveryAction.IsolatePermanentFailure(
                failedTask = failedTask.copy(
                    status = TaskStatus.FAILED,
                    lastError = errorMessage,
                    updatedAt = System.currentTimeMillis()
                ),
                category = category,
                reason = errorMessage
            )
        }

        if (currentRetries >= effectiveMaxRetries) {
            return RecoveryAction.IsolatePermanentFailure(
                failedTask = failedTask.copy(
                    status = TaskStatus.FAILED,
                    retryCount = currentRetries,
                    lastError = "Exceeded retry limit ($effectiveMaxRetries): $errorMessage",
                    updatedAt = System.currentTimeMillis()
                ),
                category = category,
                reason = "Retry budget exhausted after $currentRetries attempt(s): $errorMessage"
            )
        }

        val nextAttempt = currentRetries + 1
        val backoff = computeBackoffMs(nextAttempt)

        val updatedFailed = failedTask.copy(
            status = TaskStatus.PENDING,
            retryCount = nextAttempt,
            lastError = errorMessage,
            updatedAt = System.currentTimeMillis()
        )

        val repairTask = if (category in setOf(
                ErrorCategory.SYNTAX_OR_TYPE,
                ErrorCategory.UNRESOLVED_IMPORT,
                ErrorCategory.MISSING_DEPENDENCY,
                ErrorCategory.TEST_FAILURE
            ) && failedTask.kind != TaskKind.REPAIR
        ) {
            GenerationTask(
                id = "task_repair_${failedTask.id}_$nextAttempt",
                title = "Repair ${failedTask.targetPath.substringAfterLast('/')}",
                targetPath = failedTask.targetPath,
                purpose = "Diagnose & generate minimal patch for ${category.label}: $errorMessage",
                kind = TaskKind.REPAIR,
                dependsOn = emptyList(),
                priority = 95,
                mode = ExecutionMode.RECOVERY,
                assignedAgent = AgentRole.REPAIRER,
                retryCount = nextAttempt,
                maxRetries = effectiveMaxRetries,
                lastError = errorMessage
            )
        } else null

        return RecoveryAction.RetryWithBackoff(
            task = updatedFailed,
            repairTask = repairTask,
            backoffMs = backoff,
            category = category
        )
    }

    fun synthesizeDiagnosticRepairTask(
        diagnostics: List<BuildDiagnostic>,
        iteration: Int,
        maxRetries: Int
    ): GenerationTask? = synthesizeDiagnosticRepairTasks(diagnostics, iteration, maxRetries, maxTasksPerWave = 1).firstOrNull()

    fun synthesizeDiagnosticRepairTasks(
        diagnostics: List<BuildDiagnostic>,
        iteration: Int,
        maxRetries: Int,
        maxTasksPerWave: Int = 3
    ): List<GenerationTask> {
        val errorsByFile = diagnostics
            .filter { it.severity == DiagnosticSeverity.ERROR }
            .groupBy { it.filePath.ifBlank { "__workspace_repair__" } }
        if (errorsByFile.isEmpty()) return emptyList()
        return errorsByFile.entries
            .take(maxTasksPerWave.coerceAtLeast(1))
            .mapIndexed { idx, (path, fileErrors) ->
                val primary = fileErrors.first()
                val summary = fileErrors.take(3).joinToString("; ") { "L${it.line}: ${it.message}" }
                GenerationTask(
                    id = "task_diag_repair_${iteration}_${idx}_${UUID.randomUUID().toString().take(6)}",
                    title = "Repair ${path.substringAfterLast('/')} (${primary.rule})",
                    targetPath = path,
                    purpose = "Minimal corrective patch for $path ($summary)",
                    kind = TaskKind.REPAIR,
                    dependsOn = emptyList(),
                    priority = 98 - idx,
                    mode = ExecutionMode.RECOVERY,
                    assignedAgent = AgentRole.REPAIRER,
                    retryCount = 0,
                    maxRetries = maxRetries.coerceAtLeast(1),
                    lastError = summary
                )
            }
    }

    fun defaultTestPathFor(framework: FrameworkType): String = when (framework) {
        FrameworkType.KOTLIN_COMPOSE -> "app/src/test/java/com/app/AppUnitTest.kt"
        FrameworkType.ANDROID_JAVA -> "app/src/test/java/com/app/AppUnitTest.java"
        FrameworkType.PYTHON_FASTAPI, FrameworkType.FLASK, FrameworkType.DJANGO -> "tests/test_app.py"
        FrameworkType.FLUTTER -> "test/widget_test.dart"
        FrameworkType.GO -> "internal/app_test.go"
        FrameworkType.RUST -> "tests/integration_test.rs"
        FrameworkType.PHP_LARAVEL -> "tests/Feature/AppTest.php"
        FrameworkType.CSHARP_DOTNET -> "tests/AppTests.cs"
        FrameworkType.NODE_EXPRESS, FrameworkType.VANILLA_WEB -> "tests/app.test.js"
        else -> "tests/app.test.ts"
    }

    fun synthesizeMissingTestTask(
        framework: FrameworkType,
        iteration: Int,
        maxRetries: Int
    ): GenerationTask {
        val targetPath = defaultTestPathFor(framework)
        return GenerationTask(
            id = "task_synth_test_${iteration}_${UUID.randomUUID().toString().take(6)}",
            title = "Generate automated test suite (${targetPath.substringAfterLast('/')})",
            targetPath = targetPath,
            purpose = "Create real unit/integration tests covering core functionality and API/UI assertions for ${framework.displayName}.",
            kind = TaskKind.TEST,
            dependsOn = emptyList(),
            priority = 92,
            mode = ExecutionMode.RECOVERY,
            assignedAgent = AgentRole.TESTER,
            retryCount = 0,
            maxRetries = maxRetries.coerceAtLeast(1)
        )
    }
}
