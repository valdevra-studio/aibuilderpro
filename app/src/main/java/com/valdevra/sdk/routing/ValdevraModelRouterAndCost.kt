package com.valdevra.sdk.routing

import com.example.core.common.AiProviderType
import com.example.core.common.ResourceProfile
import com.valdevra.sdk.core.AgentCapability
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import java.util.UUID

/**
 * Capability, complexity, health, offline, and cost-aware model router + pricing & budget tracker
 * that clearly distinguishes verified provider-reported usage from estimated costs.
 */
@Serializable
enum class TaskComplexity(val label: String) {
    SIMPLE("Simple / Quick"),
    MODERATE("Moderate"),
    COMPLEX("Complex Architecture"),
    CRITICAL("Critical Repair / Security")
}

@Serializable
enum class ProviderHealthStatus(val label: String) {
    HEALTHY("Healthy"),
    DEGRADED("Degraded"),
    UNAVAILABLE("Unavailable")
}

@Serializable
data class ProviderHealthRecord(
    val providerId: String,
    val status: ProviderHealthStatus,
    val consecutiveFailures: Int = 0,
    val lastLatencyMs: Long = 0L,
    val lastError: String? = null,
    val updatedAtMs: Long = System.currentTimeMillis()
)

@Serializable
data class ModelRoutingRequest(
    val complexity: TaskComplexity,
    val requiredCapabilities: Set<AgentCapability> = emptySet(),
    val preferredProviderId: String? = null,
    val preferredModelId: String? = null,
    val isOnline: Boolean = true,
    val offlineModelLoaded: Boolean = false,
    val resourceProfile: ResourceProfile = ResourceProfile.BALANCED,
    val preferLowCost: Boolean = false,
    val unhealthyProviderIds: Set<String> = emptySet()
)

@Serializable
data class ModelRoutingDecision(
    val providerId: String,
    val modelId: String,
    val fallbackProviderId: String?,
    val rationale: String,
    val isOfflineRoute: Boolean
)

@Serializable
data class ModelPricingEstimate(
    val modelId: String,
    val inputUsdPerMillion: Double,
    val outputUsdPerMillion: Double,
    val cachedInputUsdPerMillion: Double = 0.0,
    val isEstimateOnly: Boolean = true
) {
    fun estimateCostUsd(
        promptTokens: Long,
        completionTokens: Long,
        cachedTokens: Long = 0L
    ): Double {
        val nonCachedPrompt = (promptTokens - cachedTokens).coerceAtLeast(0L)
        return (nonCachedPrompt / 1_000_000.0) * inputUsdPerMillion +
            (cachedTokens.coerceAtLeast(0L) / 1_000_000.0) * cachedInputUsdPerMillion +
            (completionTokens.coerceAtLeast(0L) / 1_000_000.0) * outputUsdPerMillion
    }
}

@Serializable
data class UsageLedgerEntry(
    val id: String = "usage_${UUID.randomUUID().toString().take(8)}",
    val timestampMs: Long = System.currentTimeMillis(),
    val providerId: String,
    val modelId: String,
    val projectId: String? = null,
    val agentId: String? = null,
    val taskId: String? = null,
    val promptTokens: Long,
    val completionTokens: Long,
    val cachedTokens: Long = 0L,
    val isVerifiedProviderUsage: Boolean = false,
    val estimatedCostUsd: Double? = null
)

@Serializable
data class UsageSummary(
    val requestCount: Int,
    val verifiedRequestCount: Int,
    val estimatedRequestCount: Int,
    val promptTokens: Long,
    val completionTokens: Long,
    val cachedTokens: Long,
    val estimatedTotalCostUsd: Double,
    val budgetLimitUsd: Double? = null,
    val budgetExceeded: Boolean = false,
    val budgetAlertThresholdReached: Boolean = false
)

/**
 * Bounded in-memory usage and budget tracker that distinguishes provider-reported token counts
 * from client-estimated counts and computes per-agent, per-task, and per-project rollups.
 */
class ValdevraUsageTracker(
    private val maxEntries: Int = 500
) {
    private val _entries = MutableStateFlow<List<UsageLedgerEntry>>(emptyList())
    val entries: StateFlow<List<UsageLedgerEntry>> = _entries.asStateFlow()

    private val _budgetLimitUsd = MutableStateFlow<Double?>(null)
    val budgetLimitUsd: StateFlow<Double?> = _budgetLimitUsd.asStateFlow()

    private val _providerHealth = MutableStateFlow<Map<String, ProviderHealthRecord>>(emptyMap())
    val providerHealth: StateFlow<Map<String, ProviderHealthRecord>> = _providerHealth.asStateFlow()

    fun setBudgetLimitUsd(limit: Double?) {
        _budgetLimitUsd.value = limit?.takeIf { it >= 0.0 }
    }

    fun recordProviderHealth(
        providerId: String,
        success: Boolean,
        latencyMs: Long,
        errorMessage: String? = null
    ): ProviderHealthRecord {
        var updatedRecord: ProviderHealthRecord? = null
        _providerHealth.update { current ->
            val prev = current[providerId]
            val failures = if (success) 0 else (prev?.consecutiveFailures ?: 0) + 1
            val status = when {
                success -> ProviderHealthStatus.HEALTHY
                failures >= 3 -> ProviderHealthStatus.UNAVAILABLE
                else -> ProviderHealthStatus.DEGRADED
            }
            val next = ProviderHealthRecord(
                providerId = providerId,
                status = status,
                consecutiveFailures = failures,
                lastLatencyMs = latencyMs.coerceAtLeast(0L),
                lastError = if (success) null else errorMessage?.take(180)
            )
            updatedRecord = next
            current + (providerId to next)
        }
        return updatedRecord!!
    }

    fun unhealthyProviderIds(): Set<String> =
        _providerHealth.value.values
            .filter { it.status == ProviderHealthStatus.UNAVAILABLE }
            .map { it.providerId }
            .toSet()

    fun record(
        providerId: String,
        modelId: String,
        promptTokens: Long,
        completionTokens: Long,
        cachedTokens: Long = 0L,
        projectId: String? = null,
        agentId: String? = null,
        taskId: String? = null,
        isVerifiedProviderUsage: Boolean = false
    ): UsageLedgerEntry {
        val estCost = ValdevraModelRouter.estimateCostUsd(
            modelId = modelId,
            promptTokens = promptTokens,
            completionTokens = completionTokens,
            cachedTokens = cachedTokens
        )
        val entry = UsageLedgerEntry(
            providerId = providerId,
            modelId = modelId,
            projectId = projectId,
            agentId = agentId,
            taskId = taskId,
            promptTokens = promptTokens.coerceAtLeast(0L),
            completionTokens = completionTokens.coerceAtLeast(0L),
            cachedTokens = cachedTokens.coerceAtLeast(0L),
            isVerifiedProviderUsage = isVerifiedProviderUsage,
            estimatedCostUsd = estCost
        )
        _entries.update { current ->
            (listOf(entry) + current).take(maxEntries)
        }
        return entry
    }

    fun summarize(
        projectId: String? = null,
        agentId: String? = null,
        taskId: String? = null
    ): UsageSummary {
        val filtered = _entries.value.filter { e ->
            (projectId == null || e.projectId == projectId) &&
                (agentId == null || e.agentId == agentId) &&
                (taskId == null || e.taskId == taskId)
        }
        val verifiedCount = filtered.count { it.isVerifiedProviderUsage }
        val totalCost = filtered.sumOf { it.estimatedCostUsd ?: 0.0 }
        val limit = _budgetLimitUsd.value
        return UsageSummary(
            requestCount = filtered.size,
            verifiedRequestCount = verifiedCount,
            estimatedRequestCount = filtered.size - verifiedCount,
            promptTokens = filtered.sumOf { it.promptTokens },
            completionTokens = filtered.sumOf { it.completionTokens },
            cachedTokens = filtered.sumOf { it.cachedTokens },
            estimatedTotalCostUsd = totalCost,
            budgetLimitUsd = limit,
            budgetExceeded = limit != null && totalCost >= limit,
            budgetAlertThresholdReached = limit != null && limit > 0.0 && totalCost >= limit * 0.8
        )
    }

    fun clear() {
        _entries.value = emptyList()
        _providerHealth.value = emptyMap()
    }
}

object ValdevraModelRouter {

    private val pricingReference: Map<String, ModelPricingEstimate> = mapOf(
        "gemini-4-hydrogen" to ModelPricingEstimate("gemini-4-hydrogen", 0.30, 1.20, 0.075),
        "gemini-3.5-flash-lite" to ModelPricingEstimate("gemini-3.5-flash-lite", 0.08, 0.30, 0.02),
        "gemini-2.5-flash" to ModelPricingEstimate("gemini-2.5-flash", 0.15, 0.60, 0.0375),
        "gpt-4o-mini" to ModelPricingEstimate("gpt-4o-mini", 0.15, 0.60, 0.075),
        "gpt-4o" to ModelPricingEstimate("gpt-4o", 2.50, 10.00, 1.25),
        "claude-3-5-sonnet-latest" to ModelPricingEstimate("claude-3-5-sonnet-latest", 3.00, 15.00, 0.30),
        "deepseek-chat" to ModelPricingEstimate("deepseek-chat", 0.14, 0.28, 0.014),
        "mistral-large-latest" to ModelPricingEstimate("mistral-large-latest", 2.00, 6.00, 0.0),
        "llama-3.3-70b-versatile" to ModelPricingEstimate("llama-3.3-70b-versatile", 0.59, 0.79, 0.0)
    )

    fun pricingTable(): List<ModelPricingEstimate> = pricingReference.values.toList()

    fun estimateCostUsd(
        modelId: String,
        promptTokens: Long,
        completionTokens: Long,
        cachedTokens: Long = 0L
    ): Double? {
        val normalized = modelId.lowercase()
        if ("litert" in normalized || "qwen3-0.6b" in normalized) return 0.0
        val entry = pricingReference[modelId]
            ?: pricingReference.entries.firstOrNull { normalized.contains(it.key) }?.value
            ?: return null
        return entry.estimateCostUsd(promptTokens, completionTokens, cachedTokens)
    }

    fun classifyComplexity(prompt: String): TaskComplexity {
        val lower = prompt.lowercase()
        val len = prompt.length
        return when {
            listOf("security", "migration", "crash", "deadlock", "race condition", "production bug").any { it in lower } ->
                TaskComplexity.CRITICAL
            len > 450 || listOf("architecture", "multi-module", "clean architecture", "full app", "orchestrat", "workflow").any { it in lower } ->
                TaskComplexity.COMPLEX
            len > 120 || listOf("screen", "viewmodel", "repository", "database", "room", "api", "test").any { it in lower } ->
                TaskComplexity.MODERATE
            else -> TaskComplexity.SIMPLE
        }
    }

    fun route(request: ModelRoutingRequest): ModelRoutingDecision {
        // Offline-first fallback when connectivity is absent
        if (!request.isOnline) {
            return if (request.offlineModelLoaded) {
                ModelRoutingDecision(
                    providerId = AiProviderType.LITERT_OFFLINE.id,
                    modelId = AiProviderType.LITERT_OFFLINE.defaultModel,
                    fallbackProviderId = null,
                    rationale = "Device is offline; routed to loaded LiteRT-LM on-device model.",
                    isOfflineRoute = true
                )
            } else {
                ModelRoutingDecision(
                    providerId = AiProviderType.LITERT_OFFLINE.id,
                    modelId = AiProviderType.LITERT_OFFLINE.defaultModel,
                    fallbackProviderId = AiProviderType.FIREBASE_GEMINI.id,
                    rationale = "Device is offline and no local model is loaded yet; cloud fallback queued.",
                    isOfflineRoute = true
                )
            }
        }

        val unhealthy = request.unhealthyProviderIds

        // Respect explicit user preference when set and healthy
        if (!request.preferredProviderId.isNullOrBlank() && !request.preferredModelId.isNullOrBlank()) {
            val prov = AiProviderType.fromId(request.preferredProviderId)
            if (prov.id !in unhealthy) {
                val fallback = when {
                    prov != AiProviderType.FIREBASE_GEMINI && AiProviderType.FIREBASE_GEMINI.id !in unhealthy ->
                        AiProviderType.FIREBASE_GEMINI.id
                    request.offlineModelLoaded -> AiProviderType.LITERT_OFFLINE.id
                    else -> null
                }
                return ModelRoutingDecision(
                    providerId = prov.id,
                    modelId = request.preferredModelId,
                    fallbackProviderId = fallback,
                    rationale = "Honored user-configured ${prov.displayName} (${request.preferredModelId}).",
                    isOfflineRoute = prov.isOffline
                )
            }
            // Preferred provider marked unhealthy -> fail over honestly
            if (AiProviderType.FIREBASE_GEMINI.id !in unhealthy) {
                return ModelRoutingDecision(
                    providerId = AiProviderType.FIREBASE_GEMINI.id,
                    modelId = AiProviderType.FIREBASE_GEMINI.defaultModel,
                    fallbackProviderId = if (request.offlineModelLoaded) AiProviderType.LITERT_OFFLINE.id else null,
                    rationale = "${prov.displayName} is currently unhealthy; failed over to built-in Gemini.",
                    isOfflineRoute = false
                )
            }
            if (request.offlineModelLoaded) {
                return ModelRoutingDecision(
                    providerId = AiProviderType.LITERT_OFFLINE.id,
                    modelId = AiProviderType.LITERT_OFFLINE.defaultModel,
                    fallbackProviderId = null,
                    rationale = "Cloud providers unhealthy; failed over to loaded LiteRT-LM local model.",
                    isOfflineRoute = true
                )
            }
        }

        if (AiProviderType.FIREBASE_GEMINI.id in unhealthy && request.offlineModelLoaded) {
            return ModelRoutingDecision(
                providerId = AiProviderType.LITERT_OFFLINE.id,
                modelId = AiProviderType.LITERT_OFFLINE.defaultModel,
                fallbackProviderId = null,
                rationale = "Built-in Gemini is marked unhealthy; routed to loaded LiteRT-LM local model.",
                isOfflineRoute = true
            )
        }

        return when {
            request.preferLowCost || request.resourceProfile == ResourceProfile.LOW_END -> ModelRoutingDecision(
                providerId = AiProviderType.FIREBASE_GEMINI.id,
                modelId = AiProviderType.FIREBASE_GEMINI.defaultModel,
                fallbackProviderId = if (request.offlineModelLoaded) AiProviderType.LITERT_OFFLINE.id else null,
                rationale = "Low-cost / balanced routing selected ${AiProviderType.FIREBASE_GEMINI.defaultModel}.",
                isOfflineRoute = false
            )
            request.complexity == TaskComplexity.CRITICAL || request.complexity == TaskComplexity.COMPLEX -> ModelRoutingDecision(
                providerId = AiProviderType.FIREBASE_GEMINI.id,
                modelId = AiProviderType.FIREBASE_GEMINI.defaultModel,
                fallbackProviderId = if (request.offlineModelLoaded) AiProviderType.LITERT_OFFLINE.id else null,
                rationale = "${request.complexity.label} task routed to built-in Gemini with fallback protection.",
                isOfflineRoute = false
            )
            else -> ModelRoutingDecision(
                providerId = AiProviderType.FIREBASE_GEMINI.id,
                modelId = AiProviderType.FIREBASE_GEMINI.defaultModel,
                fallbackProviderId = if (request.offlineModelLoaded) AiProviderType.LITERT_OFFLINE.id else null,
                rationale = "Default native routing via Google Gemini (built-in).",
                isOfflineRoute = false
            )
        }
    }
}
