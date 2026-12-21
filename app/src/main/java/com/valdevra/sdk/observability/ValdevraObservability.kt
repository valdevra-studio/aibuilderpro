package com.valdevra.sdk.observability

import com.valdevra.sdk.core.ValdevraSecurityPolicy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import java.util.UUID

/**
 * Structured native telemetry, trace timeline, and diagnostics exporter.
 * Reports only actually recorded events and clearly flags estimated vs reported tokens.
 */
@Serializable
enum class TraceEventKind {
    AGENT_RUN,
    WORKFLOW_RUN,
    TOOL_CALL,
    MODEL_CALL,
    MEMORY_OP,
    PLUGIN_OP,
    SECURITY_BLOCK,
    EVALUATION
}

@Serializable
data class ValdevraTraceEvent(
    val id: String = "tr_${UUID.randomUUID().toString().take(8)}",
    val kind: TraceEventKind,
    val title: String,
    val detail: String,
    val success: Boolean = true,
    val latencyMs: Long = 0L,
    val tokensReported: Int = 0,
    val tokensEstimated: Int = 0,
    val timestamp: Long = System.currentTimeMillis()
)

class ValdevraObservability(
    private val securityPolicy: ValdevraSecurityPolicy = ValdevraSecurityPolicy()
) {
    private val _events = MutableStateFlow<List<ValdevraTraceEvent>>(emptyList())
    val events: StateFlow<List<ValdevraTraceEvent>> = _events.asStateFlow()

    fun record(
        kind: TraceEventKind,
        title: String,
        detail: String,
        success: Boolean = true,
        latencyMs: Long = 0L,
        tokensReported: Int = 0,
        tokensEstimated: Int = 0
    ) {
        val evt = ValdevraTraceEvent(
            kind = kind,
            title = title,
            detail = securityPolicy.redactSecrets(detail).take(320),
            success = success,
            latencyMs = latencyMs,
            tokensReported = tokensReported,
            tokensEstimated = tokensEstimated
        )
        _events.update { curr -> (listOf(evt) + curr).take(150) }
    }

    fun clear() {
        _events.value = emptyList()
    }

    fun exportMarkdownReport(): String = buildString {
        append("# Valdevra Diagnostics Report\n")
        append("Recorded events: ${_events.value.size}\n\n")
        _events.value.take(50).forEach { e ->
            val badge = if (e.success) "OK" else "FAIL"
            append("- [$badge][${e.kind.name}] ${e.title} (${e.latencyMs}ms): ${e.detail}\n")
        }
    }
}
