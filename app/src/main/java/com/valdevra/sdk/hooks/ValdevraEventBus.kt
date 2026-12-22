package com.valdevra.sdk.hooks

import com.valdevra.sdk.core.ValdevraSecurityPolicy
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable

@Serializable
enum class LifecycleEventType(val label: String) {
    AGENT_STARTED("Agent Started"),
    AGENT_COMPLETED("Agent Completed"),
    AGENT_FAILED("Agent Failed"),
    WORKFLOW_FINISHED("Workflow Finished"),
    SECURITY_AUDIT_COMPLETED("Security Audit"),
    PATCH_APPLIED("Patch Applied"),
    PATCH_ROLLED_BACK("Patch Rolled Back"),
    REMOTE_BUILD_TRIGGERED("Remote Build"),
    ARTIFACT_REGISTERED("Artifact Registered"),
    BUILD_STARTED("Build Started"),
    BUILD_COMPLETED("Build Completed"),
    BUILD_FAILED("Build Failed"),
    AI_REQUEST_COMPLETED("AI Request"),
    PROVIDER_FAILOVER("Provider Failover")
}

@Serializable
data class ValdevraLifecycleEvent(
    val type: LifecycleEventType,
    val subject: String,
    val detail: String = "",
    val projectId: String? = null,
    val success: Boolean = true,
    val timestampMs: Long = System.currentTimeMillis()
)

/**
 * Typed reactive hook and lifecycle event bus allowing host Android apps and third-party
 * extensions to subscribe to Valdevra operations with automatic secret redaction.
 */
class ValdevraEventBus(
    private val securityPolicy: ValdevraSecurityPolicy = ValdevraSecurityPolicy(),
    private val maxRecentEvents: Int = 100
) {
    private val _events = MutableSharedFlow<ValdevraLifecycleEvent>(extraBufferCapacity = 64)
    val events: SharedFlow<ValdevraLifecycleEvent> = _events.asSharedFlow()

    private val _recentEvents = MutableStateFlow<List<ValdevraLifecycleEvent>>(emptyList())
    val recentEvents: StateFlow<List<ValdevraLifecycleEvent>> = _recentEvents.asStateFlow()

    fun emit(
        type: LifecycleEventType,
        subject: String,
        detail: String = "",
        projectId: String? = null,
        success: Boolean = true
    ): ValdevraLifecycleEvent {
        val redacted = ValdevraLifecycleEvent(
            type = type,
            subject = securityPolicy.redactSecrets(subject.take(120)),
            detail = securityPolicy.redactSecrets(detail.take(400)),
            projectId = projectId,
            success = success
        )
        _recentEvents.update { (listOf(redacted) + it).take(maxRecentEvents) }
        _events.tryEmit(redacted)
        return redacted
    }

    fun clear() {
        _recentEvents.value = emptyList()
    }
}
