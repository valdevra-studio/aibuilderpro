package com.valdevra.sdk.session

import com.valdevra.sdk.core.ValdevraResult
import com.valdevra.sdk.core.ValdevraSecurityPolicy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
enum class ValdevraSessionStatus(val label: String) {
    ACTIVE("Active"),
    PAUSED("Paused"),
    COMPLETED("Completed"),
    FAILED("Failed"),
    CANCELLED("Cancelled")
}

@Serializable
data class ValdevraSessionMessage(
    val role: String, // "user", "assistant", "tool", "system"
    val content: String,
    val timestampMs: Long = System.currentTimeMillis()
)

@Serializable
data class ValdevraSessionRecord(
    val id: String = "sess_${UUID.randomUUID().toString().take(8)}",
    val projectId: String?,
    val agentId: String?,
    val objective: String,
    val status: ValdevraSessionStatus = ValdevraSessionStatus.ACTIVE,
    val stepCount: Int = 0,
    val tokensReported: Long = 0L,
    val checkpointVersion: Int = 0,
    val messages: List<ValdevraSessionMessage> = emptyList(),
    val metadata: Map<String, String> = emptyMap(),
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis()
)

/**
 * Lightweight, secret-safe session manager supporting checkpointing, pause/resume/cancel,
 * and bounded message history for Valdevra agents.
 */
class ValdevraSessionManager(
    private val securityPolicy: ValdevraSecurityPolicy = ValdevraSecurityPolicy(),
    private val maxSessions: Int = 50,
    private val maxMessagesPerSession: Int = 80
) {
    private val _sessions = MutableStateFlow<List<ValdevraSessionRecord>>(emptyList())
    val sessions: StateFlow<List<ValdevraSessionRecord>> = _sessions.asStateFlow()

    fun startSession(
        objective: String,
        projectId: String? = null,
        agentId: String? = null
    ): ValdevraSessionRecord {
        val record = ValdevraSessionRecord(
            projectId = projectId,
            agentId = agentId,
            objective = securityPolicy.redactSecrets(objective.trim().take(500))
        )
        _sessions.update { (listOf(record) + it).take(maxSessions) }
        return record
    }

    fun appendMessage(
        sessionId: String,
        role: String,
        content: String,
        tokensDelta: Long = 0L
    ): ValdevraResult<ValdevraSessionRecord> {
        val existing = _sessions.value.firstOrNull { it.id == sessionId }
            ?: return ValdevraResult.Failure("SESSION_NOT_FOUND", "Session '$sessionId' not found.")
        val safeMsg = ValdevraSessionMessage(
            role = role,
            content = securityPolicy.redactSecrets(content.take(4_000))
        )
        val updated = existing.copy(
            messages = (existing.messages + safeMsg).takeLast(maxMessagesPerSession),
            stepCount = existing.stepCount + 1,
            tokensReported = existing.tokensReported + tokensDelta.coerceAtLeast(0L),
            updatedAtMs = System.currentTimeMillis()
        )
        replaceRecord(updated)
        return ValdevraResult.Success(updated)
    }

    fun checkpoint(
        sessionId: String,
        status: ValdevraSessionStatus? = null,
        metadataUpdate: Map<String, String> = emptyMap()
    ): ValdevraResult<ValdevraSessionRecord> {
        val existing = _sessions.value.firstOrNull { it.id == sessionId }
            ?: return ValdevraResult.Failure("SESSION_NOT_FOUND", "Session '$sessionId' not found.")
        val safeMeta = metadataUpdate.mapValues { (_, v) -> securityPolicy.redactSecrets(v.take(300)) }
        val updated = existing.copy(
            status = status ?: existing.status,
            checkpointVersion = existing.checkpointVersion + 1,
            metadata = existing.metadata + safeMeta,
            updatedAtMs = System.currentTimeMillis()
        )
        replaceRecord(updated)
        return ValdevraResult.Success(updated)
    }

    fun getSession(sessionId: String): ValdevraSessionRecord? =
        _sessions.value.firstOrNull { it.id == sessionId }

    fun clear() {
        _sessions.value = emptyList()
    }

    private fun replaceRecord(updated: ValdevraSessionRecord) {
        _sessions.update { list ->
            list.map { if (it.id == updated.id) updated else it }
        }
    }
}
