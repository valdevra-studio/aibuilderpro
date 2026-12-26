package com.example.core.ai

import android.graphics.Bitmap
import com.example.core.common.AiProviderType
import com.example.core.common.ThinkingEffort
import kotlinx.coroutines.flow.Flow

data class AiChatTurn(
    val role: String, // "user", "assistant", "system"
    val text: String
)

data class AiRequest(
    val prompt: String,
    val systemInstruction: String = "",
    val history: List<AiChatTurn> = emptyList(),
    val modelId: String,
    val images: List<Bitmap> = emptyList(),
    val jsonMode: Boolean = false,
    val temperature: Double = 0.4,
    val maxTokens: Int = 4096,
    val topP: Double = 0.95,
    val stream: Boolean = true,
    val thinkingEffort: ThinkingEffort = ThinkingEffort.LOW,
    val freshContext: Boolean = false,
    val taskTag: String? = null,
    val projectId: String? = null
)

sealed interface AiStreamEvent {
    data class Delta(
        val text: String,
        val progressPercent: Int? = null,
        val estimatedTokens: Int = 0
    ) : AiStreamEvent
    data class Completed(
        val fullText: String,
        val promptTokens: Int,
        val completionTokens: Int,
        val modelUsed: String,
        val providerUsed: AiProviderType,
        val isVerifiedUsage: Boolean = false
    ) : AiStreamEvent
}

/**
 * Estimates a smooth real-time generation percentage (1..98%) from tokens generated so far
 * against the request's expected output budget, snapping to 100% only on Completed.
 */
fun estimateGenerationPercent(
    estimatedTokens: Int,
    maxTokens: Int,
    jsonMode: Boolean = false,
    taskTag: String? = null
): Int {
    if (estimatedTokens <= 0) return 1
    val targetTokens = when {
        jsonMode -> maxTokens.coerceIn(512, 2400)
        taskTag == "chat" -> maxTokens.coerceIn(256, 750)
        taskTag == "idea_discovery" -> 420
        else -> maxTokens.coerceIn(512, 1600)
    }.toDouble()
    val ratio = 1.0 - kotlin.math.exp(-estimatedTokens.toDouble() / (targetTokens * 0.45))
    return (ratio * 96.0).toInt().coerceIn(3, 98)
}

data class DiscoveredModel(
    val id: String,
    val displayName: String,
    val contextWindow: Int = 128_000
)

data class ProviderTestResult(
    val success: Boolean,
    val provider: AiProviderType,
    val modelId: String,
    val latencyMs: Long,
    val message: String,
    val sampleOutput: String = ""
)

interface AiProviderAdapter {
    val providerType: AiProviderType
    fun streamGenerate(request: AiRequest, apiKey: String): Flow<AiStreamEvent>
    suspend fun discoverModels(apiKey: String): Result<List<DiscoveredModel>>
}
