package com.example.core.ai

import com.example.core.ai.offline.LiteRtOfflineEngine
import com.example.core.ai.providers.AnthropicAdapter
import com.example.core.ai.providers.GeminiApiKeyAdapter
import com.example.core.ai.providers.OpenAiCompatibleAdapter
import com.example.core.common.AiProviderType
import com.example.core.common.HardwareMonitor
import com.example.core.common.ResourceProfile
import com.example.core.common.SettingsPreferences
import com.example.core.database.StudioRepository
import com.example.core.security.KeystoreVault
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeout

class UnifiedAiEngine(
    private val firebaseAdapter: FirebaseGeminiAdapter,
    val offlineEngine: LiteRtOfflineEngine,
    private val vault: KeystoreVault,
    private val hardwareMonitor: HardwareMonitor,
    private val repository: StudioRepository,
    private val settingsPrefs: SettingsPreferences? = null,
    overrideAdapters: Map<AiProviderType, AiProviderAdapter> = emptyMap()
) {
    private val adapters: Map<AiProviderType, AiProviderAdapter> = mapOf(
        AiProviderType.FIREBASE_GEMINI to firebaseAdapter,
        AiProviderType.OPENAI to OpenAiCompatibleAdapter(AiProviderType.OPENAI),
        AiProviderType.ANTHROPIC to AnthropicAdapter(),
        AiProviderType.GEMINI_API to GeminiApiKeyAdapter(),
        AiProviderType.DEEPSEEK to OpenAiCompatibleAdapter(AiProviderType.DEEPSEEK),
        AiProviderType.MISTRAL to OpenAiCompatibleAdapter(AiProviderType.MISTRAL),
        AiProviderType.XAI to OpenAiCompatibleAdapter(AiProviderType.XAI),
        AiProviderType.GROQ to OpenAiCompatibleAdapter(AiProviderType.GROQ),
        AiProviderType.OPENROUTER to OpenAiCompatibleAdapter(AiProviderType.OPENROUTER)
    ) + overrideAdapters

    fun stream(
        provider: AiProviderType,
        request: AiRequest,
        profile: ResourceProfile,
        autoFallback: Boolean
    ): Flow<AiStreamEvent> = flow {
        val isOnline = hardwareMonitor.isOnline.value
        val startMs = System.currentTimeMillis()
        val savedSettings = runCatching { settingsPrefs?.settings?.first() }.getOrNull()
        val configuredRequest = if (savedSettings != null) {
            val mergedSys = listOf(request.systemInstruction.trim(), savedSettings.customSystemPrompt.trim())
                .filter { it.isNotEmpty() }
                .joinToString("\n\n")
            request.copy(
                systemInstruction = mergedSys,
                temperature = savedSettings.modelTemperature.toDouble(),
                maxTokens = if (request.jsonMode) maxOf(request.maxTokens, savedSettings.modelMaxTokens) else savedSettings.modelMaxTokens,
                topP = savedSettings.modelTopP.toDouble(),
                stream = savedSettings.modelStreamingEnabled,
                thinkingEffort = savedSettings.modelThinkingEffort
            )
        } else {
            request
        }

        suspend fun runOffline(): AiStreamEvent.Completed {
            var completed: AiStreamEvent.Completed? = null
            offlineEngine.streamGenerate(configuredRequest, profile).collect { evt ->
                emit(evt)
                if (evt is AiStreamEvent.Completed) completed = evt
            }
            return completed ?: throw IllegalStateException("Offline inference completed without output.")
        }

        suspend fun runCloud(targetProvider: AiProviderType, targetModel: String): AiStreamEvent.Completed {
            val adapter = adapters[targetProvider]
                ?: throw IllegalStateException("Unsupported provider: ${targetProvider.displayName}")
            val key = if (targetProvider.requiresApiKey) vault.getProviderKey(targetProvider.id) else ""
            if (targetProvider.requiresApiKey && key.isBlank()) {
                throw IllegalStateException("${targetProvider.displayName} API key missing. Add it in Settings → Cloud AI.")
            }
            var completed: AiStreamEvent.Completed? = null
            adapter.streamGenerate(configuredRequest.copy(modelId = targetModel), key).collect { evt ->
                emit(evt)
                if (evt is AiStreamEvent.Completed) completed = evt
            }
            return completed ?: throw IllegalStateException("${targetProvider.displayName} returned empty stream.")
        }

        try {
            val result = if (provider == AiProviderType.LITERT_OFFLINE || (!isOnline && autoFallback && offlineEngine.state.value.isLoaded)) {
                runOffline()
            } else {
                if (!isOnline) {
                    throw IllegalStateException(
                        "Device is offline. Load a LiteRT-LM model in Settings → Offline AI or reconnect to the internet."
                    )
                }
                try {
                    runCloud(provider, configuredRequest.modelId)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (autoFallback && provider != AiProviderType.FIREBASE_GEMINI) {
                        runCloud(AiProviderType.FIREBASE_GEMINI, AiProviderType.FIREBASE_GEMINI.defaultModel)
                    } else {
                        throw e
                    }
                }
            }

            repository.recordUsage(
                providerId = result.providerUsed.id,
                modelName = result.modelUsed,
                promptTokens = result.promptTokens,
                completionTokens = result.completionTokens,
                latencyMs = System.currentTimeMillis() - startMs,
                success = true
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            repository.recordUsage(
                providerId = provider.id,
                modelName = configuredRequest.modelId,
                promptTokens = 0,
                completionTokens = 0,
                latencyMs = System.currentTimeMillis() - startMs,
                success = false
            )
            throw e
        }
    }

    suspend fun discoverModels(
        provider: AiProviderType,
        apiKeyOverride: String? = null
    ): Result<List<DiscoveredModel>> {
        if (provider == AiProviderType.LITERT_OFFLINE) {
            offlineEngine.refreshInstalledModels()
            return Result.success(
                offlineEngine.state.value.installedModels.map {
                    DiscoveredModel(it.name, "${it.name} (${it.sizeBytes / (1024 * 1024)} MB)", 8192)
                }
            )
        }
        val adapter = adapters[provider] ?: return Result.failure(IllegalArgumentException("Unknown provider"))
        val key = if (provider.requiresApiKey) {
            apiKeyOverride?.trim()?.takeIf { it.isNotBlank() } ?: vault.getProviderKey(provider.id)
        } else ""
        return adapter.discoverModels(key)
    }

    suspend fun testProviderConnection(
        provider: AiProviderType,
        modelId: String,
        apiKeyOverride: String? = null
    ): ProviderTestResult {
        val startMs = System.currentTimeMillis()
        val chosenModel = modelId.ifBlank { provider.defaultModel }
        if (provider == AiProviderType.LITERT_OFFLINE) {
            val loaded = offlineEngine.state.value.isLoaded
            return ProviderTestResult(
                success = loaded,
                provider = provider,
                modelId = chosenModel,
                latencyMs = System.currentTimeMillis() - startMs,
                message = if (loaded) "Offline LiteRT-LM engine ready" else "No local .litertlm model loaded"
            )
        }
        if (!hardwareMonitor.isOnline.value) {
            return ProviderTestResult(
                success = false,
                provider = provider,
                modelId = chosenModel,
                latencyMs = System.currentTimeMillis() - startMs,
                message = "Device is offline. Connect to the internet to test ${provider.displayName}."
            )
        }
        val adapter = adapters[provider]
            ?: return ProviderTestResult(false, provider, chosenModel, 0L, "Unsupported provider")
        val key = if (provider.requiresApiKey) {
            apiKeyOverride?.trim()?.takeIf { it.isNotBlank() } ?: vault.getProviderKey(provider.id)
        } else ""
        if (provider.requiresApiKey && key.isBlank()) {
            return ProviderTestResult(
                success = false,
                provider = provider,
                modelId = chosenModel,
                latencyMs = System.currentTimeMillis() - startMs,
                message = "Enter or save an API key for ${provider.displayName} before testing."
            )
        }

        return try {
            val testReq = AiRequest(
                prompt = "Reply with OK.",
                modelId = chosenModel,
                temperature = 0.0,
                maxTokens = 32,
                stream = false
            )
            var output = ""
            withTimeout(20_000L) {
                adapter.streamGenerate(testReq, key).collect { evt ->
                    if (evt is AiStreamEvent.Completed) output = evt.fullText.trim()
                }
            }
            val elapsed = System.currentTimeMillis() - startMs
            ProviderTestResult(
                success = true,
                provider = provider,
                modelId = chosenModel,
                latencyMs = elapsed,
                message = "Connected to ${provider.displayName} ($chosenModel) in ${elapsed}ms",
                sampleOutput = output.take(80)
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val elapsed = System.currentTimeMillis() - startMs
            ProviderTestResult(
                success = false,
                provider = provider,
                modelId = chosenModel,
                latencyMs = elapsed,
                message = e.localizedMessage ?: "Connection test failed"
            )
        }
    }
}
