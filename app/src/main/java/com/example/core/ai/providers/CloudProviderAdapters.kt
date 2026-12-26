package com.example.core.ai.providers

import com.example.core.ai.AiProviderAdapter
import com.example.core.ai.AiRequest
import com.example.core.ai.AiStreamEvent
import com.example.core.ai.DiscoveredModel
import com.example.core.ai.estimateGenerationPercent
import com.example.core.common.AiProviderType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

object SharedHttpClient {
    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }
}

internal fun parseRetryAfterMs(header: String?, fallbackMs: Long = 1_200L): Long {
    val seconds = header?.trim()?.toLongOrNull() ?: return fallbackMs
    return (seconds * 1000L).coerceIn(300L, 6_000L)
}

/**
 * Adapter for OpenAI-compatible SSE chat completion APIs:
 * OpenAI, DeepSeek, Mistral AI, xAI (Grok), Groq, and OpenRouter.
 */
class OpenAiCompatibleAdapter(
    override val providerType: AiProviderType,
    private val httpClient: OkHttpClient = SharedHttpClient.client
) : AiProviderAdapter {

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    override fun streamGenerate(request: AiRequest, apiKey: String): Flow<AiStreamEvent> = flow {
        if (apiKey.isBlank()) {
            throw IllegalStateException("${providerType.displayName} API key is not configured.")
        }
        val model = request.modelId.ifBlank { providerType.defaultModel }
        val messages = JSONArray().apply {
            if (request.systemInstruction.isNotBlank()) {
                put(JSONObject().put("role", "system").put("content", request.systemInstruction))
            }
            request.history.takeLast(12).forEach { turn ->
                put(JSONObject().put("role", turn.role).put("content", turn.text))
            }
            put(JSONObject().put("role", "user").put("content", request.prompt))
        }

        val payload = JSONObject().apply {
            put("model", model)
            put("messages", messages)
            put("stream", request.stream)
            put("temperature", request.temperature)
            put("top_p", request.topP)
            put("max_tokens", request.maxTokens)
            if (request.stream && providerType in setOf(
                    AiProviderType.OPENAI,
                    AiProviderType.DEEPSEEK,
                    AiProviderType.GROQ,
                    AiProviderType.MISTRAL,
                    AiProviderType.XAI,
                    AiProviderType.OPENROUTER
                )
            ) {
                put("stream_options", JSONObject().put("include_usage", true))
            }
            if (request.jsonMode && providerType in setOf(
                    AiProviderType.OPENAI,
                    AiProviderType.DEEPSEEK,
                    AiProviderType.GROQ,
                    AiProviderType.MISTRAL,
                    AiProviderType.XAI
                )
            ) {
                put("response_format", JSONObject().put("type", "json_object"))
            }
        }

        val endpoint = "${providerType.baseUrl.trimEnd('/')}/chat/completions"
        val httpReq = Request.Builder()
            .url(endpoint)
            .header("Authorization", "Bearer $apiKey")
            .header("Content-Type", "application/json")
            .apply {
                if (providerType == AiProviderType.OPENROUTER) {
                    header("HTTP-Referer", "https://aiappbuilderpro.local")
                    header("X-Title", "AIBuilder Pro")
                }
            }
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()

        var attempt = 0
        var lastError: Exception? = null
        while (attempt < 2) {
            attempt++
            try {
                val response = httpClient.newCall(httpReq).execute()
                response.use { resp ->
                    if (resp.code == 429 || resp.code in 500..504) {
                        val errBody = resp.body?.string().orEmpty().take(300)
                        if (attempt < 2) {
                            val waitMs = parseRetryAfterMs(resp.header("Retry-After"), fallbackMs = 1200L)
                            delay(waitMs)
                            lastError = IOException("HTTP ${resp.code}: $errBody")
                            return@use
                        }
                        throw IOException("${providerType.displayName} HTTP ${resp.code}: $errBody")
                    }
                    if (!resp.isSuccessful) {
                        val errBody = resp.body?.string().orEmpty().take(400)
                        throw IOException("${providerType.displayName} HTTP ${resp.code}: $errBody")
                    }

                    var promptTokens = (request.prompt.length / 4).coerceAtLeast(1)
                    var completionTokens = 0
                    var verifiedUsage = false
                    val buffer = StringBuilder()

                    if (!request.stream) {
                        val rawJson = resp.body?.string().orEmpty()
                        val obj = JSONObject(rawJson)
                        obj.optJSONObject("usage")?.let { usage ->
                            if (usage.has("prompt_tokens") || usage.has("completion_tokens")) {
                                promptTokens = usage.optInt("prompt_tokens", promptTokens)
                                completionTokens = usage.optInt("completion_tokens", completionTokens)
                                verifiedUsage = true
                            }
                        }
                        val fullContent = obj.optJSONArray("choices")
                            ?.optJSONObject(0)
                            ?.optJSONObject("message")
                            ?.optString("content", "")
                            .orEmpty()
                        if (fullContent.isNotEmpty()) {
                            buffer.append(fullContent)
                            emit(AiStreamEvent.Delta(fullContent))
                        }
                    } else {
                        val source = resp.body?.source() ?: throw IOException("Empty response body")
                        while (!source.exhausted()) {
                            val line = source.readUtf8Line() ?: break
                            if (!line.startsWith("data:")) continue
                            val data = line.removePrefix("data:").trim()
                            if (data == "[DONE]") break
                            runCatching {
                                val obj = JSONObject(data)
                                obj.optJSONObject("usage")?.let { usage ->
                                    if (usage.has("prompt_tokens") || usage.has("completion_tokens")) {
                                        promptTokens = usage.optInt("prompt_tokens", promptTokens)
                                        completionTokens = usage.optInt("completion_tokens", completionTokens)
                                        verifiedUsage = true
                                    }
                                }
                                val choices = obj.optJSONArray("choices")
                                if (choices != null && choices.length() > 0) {
                                    val delta = choices.getJSONObject(0)
                                        .optJSONObject("delta")
                                        ?.optString("content", "")
                                        .orEmpty()
                                    if (delta.isNotEmpty()) {
                                        buffer.append(delta)
                                        val estTok = (buffer.length / 4).coerceAtLeast(1)
                                        val pct = estimateGenerationPercent(estTok, request.maxTokens, request.jsonMode, request.taskTag)
                                        emit(AiStreamEvent.Delta(delta, progressPercent = pct, estimatedTokens = estTok))
                                    }
                                }
                            }
                        }
                    }

                    val full = buffer.toString()
                    if (completionTokens == 0 && full.isNotEmpty()) {
                        completionTokens = (full.length / 4).coerceAtLeast(1)
                        verifiedUsage = false
                    }
                    emit(
                        AiStreamEvent.Completed(
                            fullText = full,
                            promptTokens = promptTokens,
                            completionTokens = completionTokens,
                            modelUsed = model,
                            providerUsed = providerType,
                            isVerifiedUsage = verifiedUsage
                        )
                    )
                    return@flow
                }
            } catch (e: IOException) {
                lastError = e
                if (attempt >= 2) throw e
            }
        }
        throw (lastError ?: IOException("Request failed"))
    }.flowOn(Dispatchers.IO)

    override suspend fun discoverModels(apiKey: String): Result<List<DiscoveredModel>> =
        withContext(Dispatchers.IO) {
            if (apiKey.isBlank()) {
                return@withContext Result.failure(IllegalStateException("API key required to discover models."))
            }
            runCatching {
                val url = "${providerType.baseUrl.trimEnd('/')}/models"
                val req = Request.Builder()
                    .url(url)
                    .header("Authorization", "Bearer $apiKey")
                    .get()
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IOException("HTTP ${resp.code}: ${resp.body?.string()?.take(200)}")
                    }
                    val root = JSONObject(resp.body?.string().orEmpty())
                    val arr = root.optJSONArray("data") ?: JSONArray()
                    val seen = linkedSetOf<String>()
                    val list = mutableListOf<DiscoveredModel>()
                    for (i in 0 until arr.length()) {
                        val item = arr.optJSONObject(i) ?: continue
                        val id = item.optString("id").trim()
                        if (id.isNotBlank() && seen.add(id)) {
                            val displayName = item.optString("name").takeIf { it.isNotBlank() } ?: id
                            val ctx = item.optInt("context_length", 0).takeIf { it > 0 }
                                ?: item.optInt("max_context_length", 0).takeIf { it > 0 }
                                ?: item.optJSONObject("top_provider")?.optInt("context_length", 0)?.takeIf { it > 0 }
                                ?: 128_000
                            list.add(DiscoveredModel(id = id, displayName = displayName, contextWindow = ctx))
                        }
                    }
                    list.sortedBy { it.id.lowercase() }
                }
            }
        }
}

/**
 * Anthropic Claude Messages API SSE adapter.
 */
class AnthropicAdapter(
    private val httpClient: OkHttpClient = SharedHttpClient.client
) : AiProviderAdapter {
    override val providerType: AiProviderType = AiProviderType.ANTHROPIC
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    override fun streamGenerate(request: AiRequest, apiKey: String): Flow<AiStreamEvent> = flow {
        if (apiKey.isBlank()) {
            throw IllegalStateException("Anthropic API key is not configured.")
        }
        val model = request.modelId.ifBlank { providerType.defaultModel }
        val messages = JSONArray().apply {
            request.history.takeLast(12).forEach { turn ->
                val role = if (turn.role == "assistant") "assistant" else "user"
                put(JSONObject().put("role", role).put("content", turn.text))
            }
            put(JSONObject().put("role", "user").put("content", request.prompt))
        }
        val payload = JSONObject().apply {
            put("model", model)
            put("max_tokens", request.maxTokens.coerceAtLeast(256))
            put("temperature", request.temperature.coerceIn(0.0, 1.0))
            put("stream", true)
            if (request.systemInstruction.isNotBlank()) {
                put("system", request.systemInstruction)
            }
            put("messages", messages)
        }

        val httpReq = Request.Builder()
            .url("${providerType.baseUrl}/messages")
            .header("x-api-key", apiKey)
            .header("anthropic-version", "2023-06-01")
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()

        var attempt = 0
        var lastError: Exception? = null
        while (attempt < 2) {
            attempt++
            try {
                httpClient.newCall(httpReq).execute().use { resp ->
                    if (resp.code == 429 || resp.code == 529 || resp.code in 500..504) {
                        val errBody = resp.body?.string().orEmpty().take(350)
                        if (attempt < 2) {
                            delay(parseRetryAfterMs(resp.header("Retry-After"), fallbackMs = 1_200L))
                            lastError = IOException("Anthropic HTTP ${resp.code}: $errBody")
                            return@use
                        }
                        throw IOException("Anthropic HTTP ${resp.code}: $errBody")
                    }
                    if (!resp.isSuccessful) {
                        throw IOException("Anthropic HTTP ${resp.code}: ${resp.body?.string()?.take(350)}")
                    }
                    val source = resp.body?.source() ?: throw IOException("Empty Anthropic response")
                    val buffer = StringBuilder()
                    var promptTokens = (request.prompt.length / 4).coerceAtLeast(1)
                    var completionTokens = 0
                    var verifiedPrompt = false
                    var verifiedCompletion = false

                    while (!source.exhausted()) {
                        val line = source.readUtf8Line() ?: break
                        if (!line.startsWith("data:")) continue
                        val data = line.removePrefix("data:").trim()
                        runCatching {
                            val obj = JSONObject(data)
                            when (obj.optString("type")) {
                                "message_start" -> {
                                    obj.optJSONObject("message")?.optJSONObject("usage")?.let { u ->
                                        if (u.has("input_tokens")) {
                                            promptTokens = u.optInt("input_tokens", promptTokens)
                                            verifiedPrompt = true
                                        }
                                    }
                                }
                                "content_block_delta" -> {
                                    val deltaText = obj.optJSONObject("delta")?.optString("text", "").orEmpty()
                                    if (deltaText.isNotEmpty()) {
                                        buffer.append(deltaText)
                                        val estTok = (buffer.length / 4).coerceAtLeast(1)
                                        val pct = estimateGenerationPercent(estTok, request.maxTokens, request.jsonMode, request.taskTag)
                                        emit(AiStreamEvent.Delta(deltaText, progressPercent = pct, estimatedTokens = estTok))
                                    }
                                }
                                "message_delta" -> {
                                    obj.optJSONObject("usage")?.let { u ->
                                        if (u.has("output_tokens")) {
                                            completionTokens = u.optInt("output_tokens", completionTokens)
                                            verifiedCompletion = true
                                        }
                                    }
                                }
                            }
                        }
                    }
                    val full = buffer.toString()
                    if (completionTokens == 0 && full.isNotEmpty()) {
                        completionTokens = (full.length / 4).coerceAtLeast(1)
                        verifiedCompletion = false
                    }
                    emit(
                        AiStreamEvent.Completed(
                            fullText = full,
                            promptTokens = promptTokens,
                            completionTokens = completionTokens,
                            modelUsed = model,
                            providerUsed = providerType,
                            isVerifiedUsage = verifiedPrompt && verifiedCompletion
                        )
                    )
                    return@flow
                }
            } catch (e: IOException) {
                lastError = e
                if (attempt >= 2) throw e
            }
        }
        throw (lastError ?: IOException("Anthropic request failed"))
    }.flowOn(Dispatchers.IO)

    override suspend fun discoverModels(apiKey: String): Result<List<DiscoveredModel>> =
        withContext(Dispatchers.IO) {
            if (apiKey.isBlank()) {
                return@withContext Result.failure(IllegalStateException("Anthropic API key required to fetch all models."))
            }
            runCatching {
                val allModels = mutableListOf<DiscoveredModel>()
                val seen = linkedSetOf<String>()
                var afterId: String? = null
                var page = 0
                while (page < 20) {
                    page++
                    val url = buildString {
                        append("${providerType.baseUrl}/models?limit=100")
                        if (!afterId.isNullOrBlank()) append("&after_id=$afterId")
                    }
                    val req = Request.Builder()
                        .url(url)
                        .header("x-api-key", apiKey)
                        .header("anthropic-version", "2023-06-01")
                        .get()
                        .build()
                    var hasMore = false
                    var lastId: String? = null
                    httpClient.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}: ${resp.body?.string()?.take(200)}")
                        val root = JSONObject(resp.body?.string().orEmpty())
                        val arr = root.optJSONArray("data") ?: JSONArray()
                        for (idx in 0 until arr.length()) {
                            val o = arr.optJSONObject(idx) ?: continue
                            val id = o.optString("id").trim()
                            if (id.isNotBlank() && seen.add(id)) {
                                allModels.add(DiscoveredModel(id, o.optString("display_name", id), 200_000))
                            }
                        }
                        hasMore = root.optBoolean("has_more", false)
                        lastId = root.optString("last_id").takeIf { it.isNotBlank() }
                    }
                    if (!hasMore || lastId == null || lastId == afterId) break
                    afterId = lastId
                }
                allModels
            }
        }
}

/**
 * BYO Google Gemini REST API SSE adapter (when user configures their own Gemini API key).
 */
class GeminiApiKeyAdapter(
    private val httpClient: OkHttpClient = SharedHttpClient.client
) : AiProviderAdapter {
    override val providerType: AiProviderType = AiProviderType.GEMINI_API
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    override fun streamGenerate(request: AiRequest, apiKey: String): Flow<AiStreamEvent> = flow {
        if (apiKey.isBlank()) {
            throw IllegalStateException("Google Gemini API key is not configured.")
        }
        val model = request.modelId.ifBlank { providerType.defaultModel }
        val contents = JSONArray().apply {
            request.history.takeLast(12).forEach { turn ->
                val role = if (turn.role == "assistant") "model" else "user"
                put(
                    JSONObject().put("role", role)
                        .put("parts", JSONArray().put(JSONObject().put("text", turn.text)))
                )
            }
            put(
                JSONObject().put("role", "user")
                    .put("parts", JSONArray().put(JSONObject().put("text", request.prompt)))
            )
        }
        val genConfig = JSONObject().apply {
            put("temperature", request.temperature)
            put("topP", request.topP)
            put("maxOutputTokens", request.maxTokens.coerceAtLeast(256))
            if (request.jsonMode) {
                put("responseMimeType", "application/json")
            }
        }
        val payload = JSONObject().apply {
            put("contents", contents)
            if (request.systemInstruction.isNotBlank()) {
                put(
                    "systemInstruction",
                    JSONObject().put("parts", JSONArray().put(JSONObject().put("text", request.systemInstruction)))
                )
            }
            put("generationConfig", genConfig)
        }

        val url = "${providerType.baseUrl}/models/$model:streamGenerateContent?alt=sse"
        val httpReq = Request.Builder()
            .url(url)
            .header("x-goog-api-key", apiKey)
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()

        var attempt = 0
        var lastError: Exception? = null
        while (attempt < 2) {
            attempt++
            try {
                httpClient.newCall(httpReq).execute().use { resp ->
                    if (resp.code == 429 || resp.code == 503 || resp.code == 504) {
                        val errBody = resp.body?.string().orEmpty().take(350)
                        if (attempt < 2) {
                            delay(parseRetryAfterMs(resp.header("Retry-After"), fallbackMs = 1_200L))
                            lastError = IOException("Gemini API HTTP ${resp.code}: $errBody")
                            return@use
                        }
                        throw IOException("Gemini API HTTP ${resp.code}: $errBody")
                    }
                    if (!resp.isSuccessful) {
                        throw IOException("Gemini API HTTP ${resp.code}: ${resp.body?.string()?.take(350)}")
                    }
                    val source = resp.body?.source() ?: throw IOException("Empty Gemini API response")
                    val buffer = StringBuilder()
                    var promptTokens = (request.prompt.length / 4).coerceAtLeast(1)
                    var completionTokens = 0
                    var verifiedUsage = false

                    while (!source.exhausted()) {
                        val line = source.readUtf8Line() ?: break
                        if (!line.startsWith("data:")) continue
                        val data = line.removePrefix("data:").trim()
                        runCatching {
                            val obj = JSONObject(data)
                            obj.optJSONObject("usageMetadata")?.let { u ->
                                if (u.has("promptTokenCount") || u.has("candidatesTokenCount")) {
                                    promptTokens = u.optInt("promptTokenCount", promptTokens)
                                    completionTokens = u.optInt("candidatesTokenCount", completionTokens)
                                    verifiedUsage = true
                                }
                            }
                            val parts = obj.optJSONArray("candidates")
                                ?.optJSONObject(0)
                                ?.optJSONObject("content")
                                ?.optJSONArray("parts")
                            if (parts != null) {
                                for (i in 0 until parts.length()) {
                                    val text = parts.getJSONObject(i).optString("text", "")
                                    if (text.isNotEmpty()) {
                                        buffer.append(text)
                                        val estTok = (buffer.length / 4).coerceAtLeast(1)
                                        val pct = estimateGenerationPercent(estTok, request.maxTokens, request.jsonMode, request.taskTag)
                                        emit(AiStreamEvent.Delta(text, progressPercent = pct, estimatedTokens = estTok))
                                    }
                                }
                            }
                        }
                    }
                    val full = buffer.toString()
                    if (completionTokens == 0 && full.isNotEmpty()) {
                        completionTokens = (full.length / 4).coerceAtLeast(1)
                        verifiedUsage = false
                    }
                    emit(
                        AiStreamEvent.Completed(
                            fullText = full,
                            promptTokens = promptTokens,
                            completionTokens = completionTokens,
                            modelUsed = model,
                            providerUsed = providerType,
                            isVerifiedUsage = verifiedUsage
                        )
                    )
                    return@flow
                }
            } catch (e: IOException) {
                lastError = e
                if (attempt >= 2) throw e
            }
        }
        throw (lastError ?: IOException("Gemini API request failed"))
    }.flowOn(Dispatchers.IO)

    override suspend fun discoverModels(apiKey: String): Result<List<DiscoveredModel>> =
        withContext(Dispatchers.IO) {
            if (apiKey.isBlank()) {
                return@withContext Result.failure(IllegalStateException("Gemini API key required."))
            }
            runCatching {
                val allModels = mutableListOf<DiscoveredModel>()
                val seen = linkedSetOf<String>()
                var pageToken: String? = null
                var page = 0
                while (page < 15) {
                    page++
                    val url = buildString {
                        append("${providerType.baseUrl}/models?pageSize=1000")
                        if (!pageToken.isNullOrBlank()) append("&pageToken=$pageToken")
                    }
                    val req = Request.Builder()
                        .url(url)
                        .header("x-goog-api-key", apiKey)
                        .get()
                        .build()
                    var nextToken: String? = null
                    httpClient.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}: ${resp.body?.string()?.take(200)}")
                        val root = JSONObject(resp.body?.string().orEmpty())
                        val arr = root.optJSONArray("models") ?: JSONArray()
                        for (idx in 0 until arr.length()) {
                            val o = arr.optJSONObject(idx) ?: continue
                            val name = o.optString("name").removePrefix("models/").trim()
                            if (name.isBlank() || !seen.add(name)) continue
                            val methods = o.optJSONArray("supportedGenerationMethods")
                            val supportsGenerate = methods == null || (0 until methods.length()).any {
                                methods.optString(it) == "generateContent"
                            }
                            if (supportsGenerate) {
                                val ctx = o.optInt("inputTokenLimit", 128_000).takeIf { it > 0 } ?: 128_000
                                allModels.add(
                                    DiscoveredModel(
                                        id = name,
                                        displayName = o.optString("displayName", name).ifBlank { name },
                                        contextWindow = ctx
                                    )
                                )
                            }
                        }
                        nextToken = root.optString("nextPageToken").takeIf { it.isNotBlank() }
                    }
                    if (nextToken == null) break
                    pageToken = nextToken
                }
                allModels.sortedBy { it.id.lowercase() }
            }
        }
}
