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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeout

fun interface AiTelemetryListener {
    fun onCallRecorded(
        providerId: String,
        modelId: String,
        promptTokens: Long,
        completionTokens: Long,
        latencyMs: Long,
        success: Boolean,
        fallbackFromProviderId: String?,
        errorMessage: String?,
        projectId: String?,
        isVerifiedProviderUsage: Boolean
    )
}

class UnifiedAiEngine(
    private val firebaseAdapter: FirebaseGeminiAdapter,
    val offlineEngine: LiteRtOfflineEngine,
    private val vault: KeystoreVault,
    private val hardwareMonitor: HardwareMonitor,
    private val repository: StudioRepository,
    private val settingsPrefs: SettingsPreferences? = null,
    overrideAdapters: Map<AiProviderType, AiProviderAdapter> = emptyMap(),
    private val unhealthyProviderIdsProvider: () -> Set<String> = { emptySet() }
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

    @Volatile
    private var telemetryListener: AiTelemetryListener? = null

    fun setTelemetryListener(listener: AiTelemetryListener?) {
        telemetryListener = listener
    }

    suspend fun currentVcimkSettings(): com.example.core.common.VcimkSettings =
        runCatching { settingsPrefs?.settings?.first()?.vcimkSettings }.getOrNull()
            ?: com.example.core.common.VcimkSettings.DEFAULT_PROFILE

    private fun isTransientFreeApiError(message: String?): Boolean {
        val msg = message?.lowercase().orEmpty()
        return listOf(
            "429", "rate limit", "rate-limit", "too many requests",
            "503", "502", "504", "overloaded", "temporarily unavailable",
            "timeout", "timed out", "connection reset"
        ).any { it in msg }
    }

    fun stream(
        provider: AiProviderType,
        request: AiRequest,
        profile: ResourceProfile,
        autoFallback: Boolean,
        respectRequestParams: Boolean = false,
        skipTelemetry: Boolean = false
    ): Flow<AiStreamEvent> = flow {
        val isOnline = hardwareMonitor.isOnline.value
        val startMs = System.currentTimeMillis()
        val savedSettings = runCatching { settingsPrefs?.settings?.first() }.getOrNull()
        val vcimk = savedSettings?.vcimkSettings ?: com.example.core.common.VcimkSettings.DEFAULT_PROFILE
        val timeoutMs = vcimk.providerTimeoutSeconds.coerceIn(15, 300) * 1000L
        val liteRtConfig = savedSettings?.liteRtSettings ?: com.example.core.common.LiteRtSettings.BEST_AGENT_CODING
        val knowledgeContext = if (vcimk.knowledgeInjectionEnabled && !request.jsonMode) {
            val taskText = request.prompt
            com.valdevra.sdk.intelligence.ValdevraKnowledgeEngine.buildPromptContext(
                taskPrompt = taskText,
                reasoningLevel = vcimk.reasoningLevel.name,
                architecturePattern = vcimk.androidArchitecture,
                minSdk = vcimk.androidMinSdk,
                database = vcimk.androidDatabase,
                di = vcimk.androidDi,
                networking = vcimk.androidNetworking,
                codeQuality = vcimk.codeQualityTarget,
                httpsOnly = vcimk.httpsOnlyPolicy,
                planningEnabled = vcimk.planningEnabled,
                maxChars = if (provider == AiProviderType.LITERT_OFFLINE) 700 else 1_600
            )
        } else {
            ""
        }
        val configuredRequest = if (savedSettings != null) {
            val mergedSys = listOf(
                request.systemInstruction.trim(),
                knowledgeContext,
                savedSettings.customSystemPrompt.trim()
            )
                .filter { it.isNotEmpty() }
                .joinToString("\n\n")
            if (respectRequestParams) {
                request.copy(
                    systemInstruction = mergedSys,
                    thinkingEffort = savedSettings.modelThinkingEffort
                )
            } else {
                request.copy(
                    systemInstruction = mergedSys,
                    temperature = if (request.jsonMode) {
                        minOf(savedSettings.modelTemperature.toDouble(), 0.25)
                    } else {
                        savedSettings.modelTemperature.toDouble()
                    },
                    maxTokens = if (request.jsonMode) maxOf(request.maxTokens, savedSettings.modelMaxTokens) else savedSettings.modelMaxTokens,
                    topP = savedSettings.modelTopP.toDouble(),
                    stream = savedSettings.modelStreamingEnabled,
                    thinkingEffort = savedSettings.modelThinkingEffort
                )
            }
        } else {
            request
        }

        suspend fun runOffline(): AiStreamEvent.Completed = withTimeout(timeoutMs) {
            var completed: AiStreamEvent.Completed? = null
            offlineEngine.streamGenerate(configuredRequest, profile, liteRtConfig).collect { evt ->
                emit(evt)
                if (evt is AiStreamEvent.Completed) completed = evt
            }
            completed ?: throw IllegalStateException("Offline inference completed without output.")
        }

        suspend fun runCloud(targetProvider: AiProviderType, targetModel: String): AiStreamEvent.Completed = withTimeout(timeoutMs) {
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
            completed ?: throw IllegalStateException("${targetProvider.displayName} returned empty stream.")
        }

        var fallbackFrom: String? = null
        try {
            val result = if (provider == AiProviderType.LITERT_OFFLINE || (!isOnline && autoFallback && offlineEngine.state.value.isLoaded)) {
                if (provider != AiProviderType.LITERT_OFFLINE) fallbackFrom = provider.id
                if (provider == AiProviderType.LITERT_OFFLINE && !offlineEngine.state.value.isLoaded) {
                    throw IllegalStateException(
                        "LiteRT-LM offline model is not loaded yet. Download & load a model in Settings → Offline AI, or add an API key in Settings → Cloud AI."
                    )
                }
                runOffline()
            } else {
                if (!isOnline) {
                    throw IllegalStateException(
                        "Device is offline. Load a LiteRT-LM model in Settings → Offline AI or reconnect to the internet."
                    )
                }
                var lastErr: Exception? = null
                var cloudSuccess: AiStreamEvent.Completed? = null
                val isKnownUnhealthy = provider.id in runCatching { unhealthyProviderIdsProvider() }.getOrDefault(emptySet())
                val maxAttempts = if (autoFallback && !isKnownUnhealthy) 2 else 1
                for (attempt in 1..maxAttempts) {
                    try {
                        cloudSuccess = runCloud(provider, configuredRequest.modelId)
                        break
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        lastErr = e
                        if (attempt < maxAttempts && isTransientFreeApiError(e.message)) {
                            delay(650L * attempt)
                            continue
                        }
                        break
                    }
                }
                cloudSuccess ?: run {
                    val primaryErr = lastErr ?: IllegalStateException("${provider.displayName} request failed")
                    if (!autoFallback) throw primaryErr
                    fallbackFrom = provider.id
                    try {
                        if (provider != AiProviderType.FIREBASE_GEMINI) {
                            runCloud(AiProviderType.FIREBASE_GEMINI, AiProviderType.FIREBASE_GEMINI.defaultModel)
                        } else {
                            throw primaryErr
                        }
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (fallbackErr: Exception) {
                        if (offlineEngine.state.value.isLoaded) {
                            runOffline()
                        } else {
                            throw primaryErr
                        }
                    }
                }
            }

            val elapsed = System.currentTimeMillis() - startMs
            repository.recordUsage(
                providerId = result.providerUsed.id,
                modelName = result.modelUsed,
                promptTokens = result.promptTokens,
                completionTokens = result.completionTokens,
                latencyMs = elapsed,
                success = true
            )
            if (!skipTelemetry) {
                telemetryListener?.onCallRecorded(
                    providerId = result.providerUsed.id,
                    modelId = result.modelUsed,
                    promptTokens = result.promptTokens.toLong(),
                    completionTokens = result.completionTokens.toLong(),
                    latencyMs = elapsed,
                    success = true,
                    fallbackFromProviderId = fallbackFrom,
                    errorMessage = null,
                    projectId = configuredRequest.projectId,
                    isVerifiedProviderUsage = result.isVerifiedUsage
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val elapsed = System.currentTimeMillis() - startMs
            repository.recordUsage(
                providerId = provider.id,
                modelName = configuredRequest.modelId,
                promptTokens = 0,
                completionTokens = 0,
                latencyMs = elapsed,
                success = false
            )
            if (!skipTelemetry) {
                telemetryListener?.onCallRecorded(
                    providerId = provider.id,
                    modelId = configuredRequest.modelId,
                    promptTokens = 0L,
                    completionTokens = 0L,
                    latencyMs = elapsed,
                    success = false,
                    fallbackFromProviderId = fallbackFrom,
                    errorMessage = e.localizedMessage,
                    projectId = configuredRequest.projectId,
                    isVerifiedProviderUsage = false
                )
            }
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
                message = if (loaded) "Offline LiteRT-LM engine ready" else "No local .litertlm / .task model loaded"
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
            val acc = StringBuilder()
            var output = ""
            withTimeout(20_000L) {
                adapter.streamGenerate(testReq, key).collect { evt ->
                    when (evt) {
                        is AiStreamEvent.Delta -> acc.append(evt.text)
                        is AiStreamEvent.Completed -> output = evt.fullText.ifBlank { acc.toString() }.trim()
                    }
                }
            }
            val cleanedOutput = com.valdevra.sdk.codegen.ValdevraAutoRepair.stripReasoningTags(output).trim()
            val elapsed = System.currentTimeMillis() - startMs
            ProviderTestResult(
                success = true,
                provider = provider,
                modelId = chosenModel,
                latencyMs = elapsed,
                message = "Connected to ${provider.displayName} ($chosenModel) in ${elapsed}ms",
                sampleOutput = cleanedOutput.take(80)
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
