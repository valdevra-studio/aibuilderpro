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
    data class Delta(val text: String) : AiStreamEvent
    data class Completed(
        val fullText: String,
        val promptTokens: Int,
        val completionTokens: Int,
        val modelUsed: String,
        val providerUsed: AiProviderType,
        val isVerifiedUsage: Boolean = false
    ) : AiStreamEvent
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
