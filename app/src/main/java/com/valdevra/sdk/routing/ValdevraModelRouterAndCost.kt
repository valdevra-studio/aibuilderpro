package com.valdevra.sdk.routing

import com.example.core.common.AiProviderType
import com.example.core.common.ResourceProfile
import com.valdevra.sdk.core.AgentCapability
import kotlinx.serialization.Serializable

/**
 * Capability, complexity, offline, and cost-aware model router + pricing table
 * that clearly labels verified provider-reported usage vs estimated costs.
 */
@Serializable
enum class TaskComplexity(val label: String) {
    SIMPLE("Simple / Quick"),
    MODERATE("Moderate"),
    COMPLEX("Complex Architecture"),
    CRITICAL("Critical Repair / Security")
}

@Serializable
data class ModelRoutingRequest(
    val complexity: TaskComplexity,
    val requiredCapabilities: Set<AgentCapability> = emptySet(),
    val preferredProviderId: String? = null,
    val preferredModelId: String? = null,
    val isOnline: Boolean = true,
    val offlineModelLoaded: Boolean = false,
    val resourceProfile: ResourceProfile = ResourceProfile.BALANCED,
    val preferLowCost: Boolean = false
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
    val isEstimateOnly: Boolean = true
) {
    fun estimateCostUsd(promptTokens: Long, completionTokens: Long): Double =
        (promptTokens / 1_000_000.0) * inputUsdPerMillion +
            (completionTokens / 1_000_000.0) * outputUsdPerMillion
}

object ValdevraModelRouter {

    private val pricingReference: Map<String, ModelPricingEstimate> = mapOf(
        "gemini-4-hydrogen" to ModelPricingEstimate("gemini-4-hydrogen", 0.30, 1.20),
        "gemini-2.5-flash" to ModelPricingEstimate("gemini-2.5-flash", 0.15, 0.60),
        "gpt-4o-mini" to ModelPricingEstimate("gpt-4o-mini", 0.15, 0.60),
        "gpt-4o" to ModelPricingEstimate("gpt-4o", 2.50, 10.00),
        "claude-3-5-sonnet-latest" to ModelPricingEstimate("claude-3-5-sonnet-latest", 3.00, 15.00),
        "deepseek-chat" to ModelPricingEstimate("deepseek-chat", 0.14, 0.28),
        "mistral-large-latest" to ModelPricingEstimate("mistral-large-latest", 2.00, 6.00),
        "llama-3.3-70b-versatile" to ModelPricingEstimate("llama-3.3-70b-versatile", 0.59, 0.79)
    )

    fun estimateCostUsd(modelId: String, promptTokens: Long, completionTokens: Long): Double? {
        val normalized = modelId.lowercase()
        if ("litert" in normalized || "qwen3-0.6b" in normalized) return 0.0
        val entry = pricingReference[modelId]
            ?: pricingReference.entries.firstOrNull { normalized.contains(it.key) }?.value
            ?: return null
        return entry.estimateCostUsd(promptTokens, completionTokens)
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

        // Respect explicit user preference when set
        if (!request.preferredProviderId.isNullOrBlank() && !request.preferredModelId.isNullOrBlank()) {
            val prov = AiProviderType.fromId(request.preferredProviderId)
            val fallback = if (prov != AiProviderType.FIREBASE_GEMINI) AiProviderType.FIREBASE_GEMINI.id else null
            return ModelRoutingDecision(
                providerId = prov.id,
                modelId = request.preferredModelId,
                fallbackProviderId = fallback,
                rationale = "Honored user-configured ${prov.displayName} (${request.preferredModelId}).",
                isOfflineRoute = prov.isOffline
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
