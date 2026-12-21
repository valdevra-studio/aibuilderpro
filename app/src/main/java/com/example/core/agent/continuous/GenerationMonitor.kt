package com.example.core.agent.continuous

/**
 * Module: generation-monitor
 * Enforces execution duration, task count, token budgets, concurrency limits,
 * idle timeouts, repeated-failure detection, and stalled-workflow detection.
 */
sealed interface LimitCheckResult {
    data object Ok : LimitCheckResult
    data class Exceeded(val reason: String, val isStall: Boolean = false) : LimitCheckResult
}

class GenerationMonitor {

    private var lastProgressSignature: String = ""
    private var stallCount: Int = 0
    private val failureSignatures = mutableMapOf<String, Int>()

    fun resetTracking() {
        lastProgressSignature = ""
        stallCount = 0
        failureSignatures.clear()
    }

    fun recordFailureSignature(signature: String): Int {
        val norm = signature.trim().take(160)
        val count = (failureSignatures[norm] ?: 0) + 1
        failureSignatures[norm] = count
        return count
    }

    fun checkLimits(
        session: ContinuousGenerationSession,
        nowMs: Long = System.currentTimeMillis(),
        recordProgressSnapshot: Boolean = false
    ): LimitCheckResult {
        val limits = session.limits
        val elapsedMs = nowMs - session.startedAt
        if (limits.maxDurationMs > 0 && elapsedMs > limits.maxDurationMs) {
            return LimitCheckResult.Exceeded("Maximum execution duration reached (${limits.maxDurationMs}ms).")
        }
        if (limits.idleTimeoutMs > 0 && (nowMs - session.lastActivityAt) > limits.idleTimeoutMs) {
            return LimitCheckResult.Exceeded("Session exceeded idle timeout (${limits.idleTimeoutMs}ms).", isStall = true)
        }
        if (limits.maxTokenBudget > 0 && session.totalTokensUsed >= limits.maxTokenBudget) {
            return LimitCheckResult.Exceeded("AI token budget reached (${session.totalTokensUsed}/${limits.maxTokenBudget} tokens).")
        }
        if (limits.maxTaskCount > 0 && session.tasks.size > limits.maxTaskCount) {
            return LimitCheckResult.Exceeded("Maximum task count limit reached (${session.tasks.size}/${limits.maxTaskCount}).")
        }

        val maxRepeatedFailure = failureSignatures.values.maxOrNull() ?: 0
        if (maxRepeatedFailure > limits.maxRetryCount + 1) {
            return LimitCheckResult.Exceeded(
                "Repeated identical failure detected ($maxRepeatedFailure times); halting to avoid infinite loop.",
                isStall = true
            )
        }

        if (recordProgressSnapshot) {
            val sig = buildString {
                append(session.state.name)
                append("|c=").append(session.completedTaskIds.size)
                append("|f=").append(session.failedTaskIds.size)
                append("|ops=").append(session.fileOperationHistory.size)
                append("|rep=").append(session.repairCount)
                append("|err=").append(session.validationResults.size)
            }
            if (sig == lastProgressSignature) {
                stallCount++
                if (stallCount >= limits.maxStallIterations.coerceAtLeast(1)) {
                    return LimitCheckResult.Exceeded(
                        "Workflow stalled for $stallCount consecutive iterations with no forward progress.",
                        isStall = true
                    )
                }
            } else {
                lastProgressSignature = sig
                stallCount = 0
            }
        }
        return LimitCheckResult.Ok
    }
}
