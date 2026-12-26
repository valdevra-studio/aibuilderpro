package com.example.core.ai

import android.util.Log
import com.example.core.common.AiProviderType
import com.example.core.common.ThinkingEffort
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeout

private const val TAG = "FirebaseGeminiAdapter"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded"
)

class FirebaseGeminiAdapter : AiProviderAdapter {
    override val providerType: AiProviderType = AiProviderType.FIREBASE_GEMINI

    private fun buildModel(
        modelName: String,
        level: ThinkingLevel,
        systemInstruction: String,
        jsonMode: Boolean,
        maxTokens: Int,
        temperature: Double,
        topP: Double
    ): GenerativeModel {
        val sysContent = if (systemInstruction.isNotBlank()) {
            content { text(systemInstruction) }
        } else null

        return Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                this.temperature = temperature.toFloat().coerceIn(0f, 2f)
                this.topP = topP.toFloat().coerceIn(0.05f, 1f)
                if (jsonMode) {
                    responseMimeType = "application/json"
                    maxOutputTokens = maxTokens.coerceAtLeast(4096)
                } else if (maxTokens > 0) {
                    maxOutputTokens = maxTokens
                }
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            },
            systemInstruction = sysContent
        )
    }

    private fun thinkingLevelFor(modelName: String, requested: ThinkingEffort): ThinkingLevel {
        val desired = when (requested) {
            ThinkingEffort.MINIMAL -> ThinkingLevel.MINIMAL
            ThinkingEffort.LOW -> ThinkingLevel.LOW
            ThinkingEffort.MEDIUM -> ThinkingLevel.MEDIUM
            ThinkingEffort.HIGH -> ThinkingLevel.HIGH
        }
        return when (modelName) {
            "gemini-3.5-flash-lite" -> desired
            else -> if (desired == ThinkingLevel.MINIMAL) ThinkingLevel.LOW else desired
        }
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) return true
        if (e is ServerException) {
            val msg = e.message.orEmpty().lowercase()
            if ("app check" in msg || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(msg)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(msg) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { it in msg }
        }
        return false
    }

    override fun streamGenerate(request: AiRequest, apiKey: String): Flow<AiStreamEvent> = flow {
        val primaryModelName = request.modelId.ifBlank { "gemini-4-hydrogen" }
        val primaryModel by lazy {
            buildModel(
                modelName = primaryModelName,
                level = thinkingLevelFor(primaryModelName, request.thinkingEffort),
                systemInstruction = request.systemInstruction,
                jsonMode = request.jsonMode,
                maxTokens = request.maxTokens,
                temperature = request.temperature,
                topP = request.topP
            )
        }
        val fallbackModel by lazy {
            buildModel(
                modelName = "gemini-3.5-flash-lite",
                level = ThinkingLevel.MINIMAL,
                systemInstruction = request.systemInstruction,
                jsonMode = request.jsonMode,
                maxTokens = request.maxTokens,
                temperature = request.temperature,
                topP = request.topP
            )
        }

        val chatHistory: List<Content> = request.history.mapNotNull { turn ->
            if (turn.text.isBlank()) null
            else content(if (turn.role == "assistant") "model" else "user") {
                text(turn.text)
            }
        }

        val inputContent: Content = content("user") {
            request.images.forEach { bitmap -> image(bitmap) }
            text(request.prompt)
        }

        suspend fun runAttempt(model: GenerativeModel, usedModelName: String): AiStreamEvent.Completed {
            val buffer = StringBuilder()
            var promptTokens = (request.prompt.length / 4).coerceAtLeast(1)
            var completionTokens = 0
            var verifiedPrompt = false
            var verifiedCompletion = false

            if (chatHistory.isNotEmpty() && request.images.isEmpty()) {
                val chat = model.startChat(history = chatHistory)
                chat.sendMessageStream(request.prompt).collect { chunk ->
                    val delta = chunk.text
                    if (!delta.isNullOrEmpty()) {
                        buffer.append(delta)
                        val estTok = (buffer.length / 4).coerceAtLeast(1)
                        val pct = estimateGenerationPercent(estTok, request.maxTokens, request.jsonMode, request.taskTag)
                        emit(AiStreamEvent.Delta(delta, progressPercent = pct, estimatedTokens = estTok))
                    }
                    chunk.usageMetadata?.let { usage ->
                        if (usage.promptTokenCount > 0) {
                            promptTokens = usage.promptTokenCount
                            verifiedPrompt = true
                        }
                        usage.candidatesTokenCount?.takeIf { it > 0 }?.let {
                            completionTokens = it
                            verifiedCompletion = true
                        }
                    }
                }
            } else {
                model.generateContentStream(inputContent).collect { chunk ->
                    val delta = chunk.text
                    if (!delta.isNullOrEmpty()) {
                        buffer.append(delta)
                        val estTok = (buffer.length / 4).coerceAtLeast(1)
                        val pct = estimateGenerationPercent(estTok, request.maxTokens, request.jsonMode, request.taskTag)
                        emit(AiStreamEvent.Delta(delta, progressPercent = pct, estimatedTokens = estTok))
                    }
                    chunk.usageMetadata?.let { usage ->
                        if (usage.promptTokenCount > 0) {
                            promptTokens = usage.promptTokenCount
                            verifiedPrompt = true
                        }
                        usage.candidatesTokenCount?.takeIf { it > 0 }?.let {
                            completionTokens = it
                            verifiedCompletion = true
                        }
                    }
                }
            }

            val full = buffer.toString()
            if (completionTokens == 0 && full.isNotEmpty()) {
                completionTokens = (full.length / 4).coerceAtLeast(1)
                verifiedCompletion = false
            }
            return AiStreamEvent.Completed(
                fullText = full,
                promptTokens = promptTokens,
                completionTokens = completionTokens,
                modelUsed = usedModelName,
                providerUsed = AiProviderType.FIREBASE_GEMINI,
                isVerifiedUsage = verifiedPrompt && verifiedCompletion
            )
        }

        val completed = try {
            withTimeout(PRIMARY_TIMEOUT_MS) {
                runAttempt(primaryModel, primaryModelName)
            }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model $primaryModelName timed out; failing over to gemini-3.5-flash-lite", e)
            withTimeout(FALLBACK_TIMEOUT_MS) {
                runAttempt(fallbackModel, "gemini-3.5-flash-lite")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val msg = e.message.orEmpty().lowercase()
            if (e is IllegalStateException && ("firebaseapp" in msg || "not initialized" in msg)) {
                throw IllegalStateException(
                    "Firebase AI Logic is not configured yet. Add app/google-services.json or switch to a BYO API key or offline model in Settings.",
                    e
                )
            }
            if (!isTransientAiFailure(e)) {
                Log.e(TAG, "Non-transient Firebase AI failure", e)
                throw e
            }
            Log.w(TAG, "Primary model $primaryModelName hit transient error; failing over to gemini-3.5-flash-lite", e)
            withTimeout(FALLBACK_TIMEOUT_MS) {
                runAttempt(fallbackModel, "gemini-3.5-flash-lite")
            }
        }

        emit(completed)
    }

    override suspend fun discoverModels(apiKey: String): Result<List<DiscoveredModel>> = Result.success(
        listOf(
            DiscoveredModel("gemini-4-hydrogen", "Gemini 4 Hydrogen (Default)", 1_000_000),
            DiscoveredModel("gemini-3.5-flash-lite", "Gemini 3.5 Flash-Lite (Fast)", 1_000_000),
            DiscoveredModel("gemini-3.8-flash", "Gemini 3.8 Flash", 1_000_000),
            DiscoveredModel("gemini-4-argon", "Gemini 4 Argon (Deep Reasoning)", 1_000_000)
        )
    )
}
