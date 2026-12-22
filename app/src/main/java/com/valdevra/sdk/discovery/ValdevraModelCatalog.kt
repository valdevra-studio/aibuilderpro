package com.valdevra.sdk.discovery

import kotlinx.serialization.Serializable

/**
 * Honest capability metadata for a configured AI provider/model adapter.
 * Undocumented limits remain null rather than invented.
 */
@Serializable
data class ValdevraProviderDescriptor(
    val providerId: String,
    val displayName: String,
    val defaultModelId: String,
    val requiresApiKey: Boolean,
    val isLocal: Boolean,
    val supportsStreaming: Boolean,
    val supportsStructuredOutput: Boolean,
    val endpointBaseUrl: String? = null,
    val documentedContextTokens: Int? = null,
    val availabilityNote: String,
    val supportsVision: Boolean = false,
    val modalities: List<String> = listOf("text")
)

/**
 * Static discovery baseline mirroring the real provider adapters supported in AIBuilder Pro.
 * Never fabricates model identifiers or unsupported capability claims.
 */
object ValdevraModelCatalog {
    fun builtInProviders(): List<ValdevraProviderDescriptor> = listOf(
        ValdevraProviderDescriptor(
            providerId = "firebase_gemini",
            displayName = "Google Gemini (Built-in)",
            defaultModelId = "gemini-4-hydrogen",
            requiresApiKey = false,
            isLocal = false,
            supportsStreaming = true,
            supportsStructuredOutput = true,
            availabilityNote = "Managed via Firebase AI Logic with App Check (no user API key required).",
            supportsVision = true,
            modalities = listOf("text", "image")
        ),
        ValdevraProviderDescriptor(
            providerId = "openai",
            displayName = "OpenAI",
            defaultModelId = "gpt-4o-mini",
            requiresApiKey = true,
            isLocal = false,
            supportsStreaming = true,
            supportsStructuredOutput = true,
            endpointBaseUrl = "https://api.openai.com/v1",
            availabilityNote = "Requires user-supplied API key stored in Android Keystore."
        ),
        ValdevraProviderDescriptor(
            providerId = "anthropic",
            displayName = "Anthropic",
            defaultModelId = "claude-3-5-sonnet-latest",
            requiresApiKey = true,
            isLocal = false,
            supportsStreaming = true,
            supportsStructuredOutput = false,
            endpointBaseUrl = "https://api.anthropic.com/v1",
            availabilityNote = "Requires user-supplied API key stored in Android Keystore."
        ),
        ValdevraProviderDescriptor(
            providerId = "gemini_api",
            displayName = "Google Gemini (API Key)",
            defaultModelId = "gemini-2.5-flash",
            requiresApiKey = true,
            isLocal = false,
            supportsStreaming = true,
            supportsStructuredOutput = true,
            endpointBaseUrl = "https://generativelanguage.googleapis.com/v1beta",
            availabilityNote = "Optional BYO key route for direct Gemini API access."
        ),
        ValdevraProviderDescriptor(
            providerId = "deepseek",
            displayName = "DeepSeek",
            defaultModelId = "deepseek-chat",
            requiresApiKey = true,
            isLocal = false,
            supportsStreaming = true,
            supportsStructuredOutput = true,
            endpointBaseUrl = "https://api.deepseek.com",
            availabilityNote = "Requires user-supplied API key stored in Android Keystore."
        ),
        ValdevraProviderDescriptor(
            providerId = "mistral",
            displayName = "Mistral AI",
            defaultModelId = "mistral-large-latest",
            requiresApiKey = true,
            isLocal = false,
            supportsStreaming = true,
            supportsStructuredOutput = false,
            endpointBaseUrl = "https://api.mistral.ai/v1",
            availabilityNote = "Requires user-supplied API key stored in Android Keystore."
        ),
        ValdevraProviderDescriptor(
            providerId = "xai",
            displayName = "xAI (Grok)",
            defaultModelId = "grok-2-latest",
            requiresApiKey = true,
            isLocal = false,
            supportsStreaming = true,
            supportsStructuredOutput = false,
            endpointBaseUrl = "https://api.x.ai/v1",
            availabilityNote = "Requires user-supplied API key stored in Android Keystore."
        ),
        ValdevraProviderDescriptor(
            providerId = "groq",
            displayName = "Groq",
            defaultModelId = "llama-3.3-70b-versatile",
            requiresApiKey = true,
            isLocal = false,
            supportsStreaming = true,
            supportsStructuredOutput = true,
            endpointBaseUrl = "https://api.groq.com/openai/v1",
            availabilityNote = "Requires user-supplied API key stored in Android Keystore."
        ),
        ValdevraProviderDescriptor(
            providerId = "openrouter",
            displayName = "OpenRouter",
            defaultModelId = "anthropic/claude-3.5-sonnet",
            requiresApiKey = true,
            isLocal = false,
            supportsStreaming = true,
            supportsStructuredOutput = false,
            endpointBaseUrl = "https://openrouter.ai/api/v1",
            availabilityNote = "Multi-provider gateway; requires user-supplied API key."
        ),
        ValdevraProviderDescriptor(
            providerId = "litert_offline",
            displayName = "LiteRT-LM (Offline)",
            defaultModelId = "Qwen3-0.6B.litertlm",
            requiresApiKey = false,
            isLocal = true,
            supportsStreaming = true,
            supportsStructuredOutput = false,
            availabilityNote = "On-device local inference when a compatible .litertlm model file is loaded."
        )
    )

    fun findByProviderId(providerId: String): ValdevraProviderDescriptor? =
        builtInProviders().firstOrNull { it.providerId.equals(providerId.trim(), ignoreCase = true) }

    fun findCapableProviders(
        requireStructuredOutput: Boolean = false,
        requireVision: Boolean = false,
        requireLocal: Boolean = false,
        requireNoApiKey: Boolean = false
    ): List<ValdevraProviderDescriptor> = builtInProviders().filter { p ->
        (!requireStructuredOutput || p.supportsStructuredOutput) &&
            (!requireVision || p.supportsVision) &&
            (!requireLocal || p.isLocal) &&
            (!requireNoApiKey || !p.requiresApiKey)
    }
}
