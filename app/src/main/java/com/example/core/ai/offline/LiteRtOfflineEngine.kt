package com.example.core.ai.offline

import android.content.Context
import android.util.Log
import com.example.core.ai.AiRequest
import com.example.core.ai.AiStreamEvent
import com.example.core.common.AiProviderType
import com.example.core.common.HardwareMonitor
import com.example.core.common.ResourceProfile
import com.example.core.storage.WorkspaceStorage
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.SamplerConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.InputStream
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

private const val TAG = "LiteRtOfflineEngine"

data class OfflineModelPreset(
    val id: String,
    val displayName: String,
    val fileName: String,
    val downloadUrl: String,
    val sizeBytes: Long,
    val minRamMb: Long,
    val quantization: String,
    val description: String
)

data class InstalledOfflineModel(
    val name: String,
    val absolutePath: String,
    val sizeBytes: Long,
    val compatibleWithDevice: Boolean,
    val compatibilityNote: String
)

data class OfflineEngineState(
    val isLoaded: Boolean = false,
    val isLoading: Boolean = false,
    val isGenerating: Boolean = false,
    val loadedModelPath: String? = null,
    val loadedModelName: String? = null,
    val backendLabel: String = "CPU",
    val downloadProgress: Int? = null,
    val downloadingModelName: String? = null,
    val installedModels: List<InstalledOfflineModel> = emptyList(),
    val statusMessage: String = "No offline model loaded",
    val error: String? = null
)

/**
 * Production LiteRT-LM offline inference engine with dedicated single-thread executor,
 * RAM/thermal safety checks, quantized model presets, local import, and auto-unload.
 */
class LiteRtOfflineEngine(
    private val context: Context,
    private val storage: WorkspaceStorage,
    private val hardwareMonitor: HardwareMonitor
) {
    private val executor = Executors.newSingleThreadExecutor()
    private val engineDispatcher = executor.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + engineDispatcher)
    private val mutex = Mutex()

    private var engine: Engine? = null
    private var conversation: Conversation? = null
    private var autoUnloadJob: Job? = null
    private var activeDownloadCall: okhttp3.Call? = null

    private val downloadClient = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()

    private val _state = MutableStateFlow(OfflineEngineState())
    val state: StateFlow<OfflineEngineState> = _state.asStateFlow()

    val recommendedPresets: List<OfflineModelPreset> = listOf(
        OfflineModelPreset(
            id = "qwen3_0_6b",
            displayName = "Qwen3 0.6B (Low-RAM Friendly)",
            fileName = "Qwen3-0.6B.litertlm",
            downloadUrl = "https://huggingface.co/litert-community/Qwen3-0.6B/resolve/main/Qwen3-0.6B.litertlm",
            sizeBytes = 614_000_000L,
            minRamMb = 1200L,
            quantization = "INT4 / 4-bit",
            description = "Compact 0.6B model optimized for low-end Android devices (~600 MB)"
        ),
        OfflineModelPreset(
            id = "gemma_4_e2b",
            displayName = "Gemma 4 E2B IT (Balanced / High RAM)",
            fileName = "gemma-4-E2B-it.litertlm",
            downloadUrl = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/gemma-4-E2B-it.litertlm",
            sizeBytes = 2_600_000_000L,
            minRamMb = 3500L,
            quantization = "INT4 Quantized",
            description = "High-capability on-device Gemma 4 model (~2.6 GB, CPU & GPU)"
        )
    )

    init {
        refreshInstalledModels()
    }

    fun refreshInstalledModels() {
        val dir = storage.modelsRoot
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".litertlm", ignoreCase = true) }
            ?.sortedBy { it.name.lowercase() }
            ?: emptyList()
        val list = files.map { file ->
            val (safe, note) = hardwareMonitor.canSafelyLoadModel(file.length())
            InstalledOfflineModel(
                name = file.name,
                absolutePath = file.absolutePath,
                sizeBytes = file.length(),
                compatibleWithDevice = safe,
                compatibilityNote = note
            )
        }
        _state.update { it.copy(installedModels = list) }
    }

    suspend fun importModelStream(fileName: String, input: InputStream): Result<InstalledOfflineModel> =
        withContext(Dispatchers.IO) {
            runCatching {
                val safeName = if (fileName.endsWith(".litertlm", ignoreCase = true)) {
                    fileName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                } else {
                    "${fileName.replace(Regex("[^a-zA-Z0-9._-]"), "_")}.litertlm"
                }
                val dst = File(storage.modelsRoot, safeName)
                dst.outputStream().use { out ->
                    input.copyTo(out, bufferSize = 65_536)
                }
                refreshInstalledModels()
                _state.value.installedModels.first { it.absolutePath == dst.absolutePath }
            }
        }

    suspend fun downloadPreset(preset: OfflineModelPreset): Result<InstalledOfflineModel> =
        withContext(Dispatchers.IO) {
            runCatching {
                val dst = File(storage.modelsRoot, preset.fileName)
                val tmp = File(storage.modelsRoot, "${preset.fileName}.part")
                _state.update {
                    it.copy(
                        downloadProgress = 0,
                        downloadingModelName = preset.displayName,
                        error = null
                    )
                }
                val req = Request.Builder().url(preset.downloadUrl).get().build()
                val call = downloadClient.newCall(req)
                activeDownloadCall = call

                call.execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("Download failed with HTTP ${resp.code}")
                    }
                    val body = resp.body ?: throw IllegalStateException("Empty download response")
                    val total = body.contentLength().takeIf { it > 0 } ?: preset.sizeBytes
                    var downloaded = 0L
                    body.byteStream().use { input ->
                        tmp.outputStream().use { output ->
                            val buf = ByteArray(32_768)
                            while (true) {
                                val read = input.read(buf)
                                if (read == -1) break
                                output.write(buf, 0, read)
                                downloaded += read
                                val pct = ((downloaded * 100L) / total.coerceAtLeast(1L)).toInt().coerceIn(0, 99)
                                _state.update { it.copy(downloadProgress = pct) }
                            }
                        }
                    }
                }

                if (dst.exists()) dst.delete()
                if (!tmp.renameTo(dst)) {
                    tmp.copyTo(dst, overwrite = true)
                    tmp.delete()
                }
                activeDownloadCall = null
                _state.update {
                    it.copy(
                        downloadProgress = null,
                        downloadingModelName = null,
                        statusMessage = "Downloaded ${preset.fileName}"
                    )
                }
                refreshInstalledModels()
                _state.value.installedModels.first { it.absolutePath == dst.absolutePath }
            }.onFailure { err ->
                activeDownloadCall = null
                _state.update {
                    it.copy(
                        downloadProgress = null,
                        downloadingModelName = null,
                        error = err.localizedMessage ?: "Model download failed"
                    )
                }
            }
        }

    fun cancelDownload() {
        activeDownloadCall?.cancel()
        activeDownloadCall = null
        _state.update {
            it.copy(downloadProgress = null, downloadingModelName = null, statusMessage = "Download cancelled")
        }
    }

    suspend fun deleteModel(absolutePath: String) = withContext(Dispatchers.IO) {
        if (_state.value.loadedModelPath == absolutePath) {
            unloadModel()
        }
        File(absolutePath).delete()
        refreshInstalledModels()
    }

    suspend fun loadModel(
        modelPath: String,
        useGpu: Boolean,
        profile: ResourceProfile,
        systemInstruction: String = "You are AIBuilder Pro, an expert offline software architect and code assistant."
    ): Result<Unit> = withContext(engineDispatcher) {
        mutex.withLock {
            if (engine?.engineConfig?.modelPath == modelPath && _state.value.isLoaded) {
                return@withContext Result.success(Unit)
            }
            val file = File(modelPath)
            if (!file.exists()) {
                val msg = "Model file not found at $modelPath"
                _state.update { it.copy(error = msg, isLoading = false) }
                return@withContext Result.failure(IllegalStateException(msg))
            }

            val (canLoad, memoryNote) = hardwareMonitor.canSafelyLoadModel(file.length())
            if (!canLoad) {
                _state.update { it.copy(error = memoryNote, isLoading = false, statusMessage = memoryNote) }
                return@withContext Result.failure(IllegalStateException(memoryNote))
            }

            releaseLocked()
            _state.update {
                it.copy(
                    isLoading = true,
                    error = null,
                    statusMessage = "Loading ${file.name}..."
                )
            }

            return@withContext try {
                val backend = if (useGpu && profile != ResourceProfile.LOW_END) {
                    Backend.GPU()
                } else {
                    Backend.CPU()
                }
                val config = EngineConfig(
                    modelPath = modelPath,
                    backend = backend,
                    cacheDir = context.cacheDir.path
                )
                val initializedEngine = Engine(config).also { it.initialize() }
                engine = initializedEngine
                conversation = initializedEngine.createConversation(
                    ConversationConfig(
                        systemInstruction = Contents.of(systemInstruction),
                        samplerConfig = SamplerConfig(topK = 10, topP = 0.95, temperature = 0.7)
                    )
                )
                val backendName = if (useGpu && profile != ResourceProfile.LOW_END) "GPU (OpenCL)" else "CPU"
                _state.update {
                    it.copy(
                        isLoaded = true,
                        isLoading = false,
                        loadedModelPath = modelPath,
                        loadedModelName = file.name,
                        backendLabel = backendName,
                        statusMessage = "Loaded ${file.name} on $backendName",
                        error = null
                    )
                }
                scheduleAutoUnload(profile)
                Result.success(Unit)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to initialize LiteRT-LM engine", e)
                releaseLocked()
                val msg = e.localizedMessage ?: "Failed to load LiteRT-LM model"
                _state.update { it.copy(isLoading = false, error = msg, statusMessage = msg) }
                Result.failure(e)
            }
        }
    }

    fun streamGenerate(request: AiRequest, profile: ResourceProfile): Flow<AiStreamEvent> = flow {
        val loadedEngine = engine ?: throw IllegalStateException(
            "No LiteRT-LM model loaded. Open Settings → Offline AI to load or import a .litertlm model."
        )
        val isCodegenTask = request.jsonMode || request.taskTag?.startsWith("autonomous_") == true || request.taskTag?.startsWith("continuous_") == true
        val useFresh = request.freshContext || isCodegenTask
        val effectiveSys = request.systemInstruction.ifBlank {
            "You are AIBuilder Pro, an expert offline software architect and code assistant."
        }.take((profile.maxContextChars / 3).coerceAtLeast(400))

        val conv = if (useFresh) {
            runCatching { conversation?.close() }
            val safeTemp = if (request.jsonMode) request.temperature.coerceIn(0.0, 0.25) else request.temperature.coerceIn(0.0, 1.0)
            val safeTopP = request.topP.coerceIn(0.1, 1.0)
            val fresh = loadedEngine.createConversation(
                ConversationConfig(
                    systemInstruction = Contents.of(effectiveSys),
                    samplerConfig = SamplerConfig(
                        topK = if (isCodegenTask) 12 else 24,
                        topP = safeTopP,
                        temperature = safeTemp
                    )
                )
            )
            conversation = fresh
            fresh
        } else {
            conversation ?: loadedEngine.createConversation(
                ConversationConfig(
                    systemInstruction = Contents.of(effectiveSys),
                    samplerConfig = SamplerConfig(topK = 24, topP = 0.95, temperature = 0.6)
                )
            ).also { conversation = it }
        }

        autoUnloadJob?.cancel()
        _state.update { it.copy(isGenerating = true, error = null) }

        val boundedPrompt = if (useFresh) {
            request.prompt.take(profile.maxContextChars)
        } else {
            buildString {
                if (request.systemInstruction.isNotBlank()) {
                    append("[System Context]\n")
                    append(effectiveSys)
                    append("\n\n")
                }
                append(request.prompt.take(profile.maxContextChars))
            }
        }

        val buffer = StringBuilder()
        try {
            conv.sendMessageAsync(boundedPrompt).collect { chunk ->
                val text = chunk.toString()
                if (text.isNotEmpty()) {
                    buffer.append(text)
                    emit(AiStreamEvent.Delta(text))
                }
            }
            val rawFull = buffer.toString()
            val full = if (isCodegenTask) {
                com.valdevra.sdk.codegen.ValdevraAutoRepair.stripReasoningTags(rawFull)
            } else {
                rawFull
            }
            emit(
                AiStreamEvent.Completed(
                    fullText = full,
                    promptTokens = (boundedPrompt.length / 4).coerceAtLeast(1),
                    completionTokens = (rawFull.length / 4).coerceAtLeast(1),
                    modelUsed = _state.value.loadedModelName ?: "litert-lm",
                    providerUsed = AiProviderType.LITERT_OFFLINE,
                    isVerifiedUsage = false
                )
            )
        } catch (e: CancellationException) {
            runCatching { conv.cancelProcess() }
            throw e
        } catch (e: Exception) {
            _state.update { it.copy(error = e.localizedMessage ?: "Offline inference error") }
            throw e
        } finally {
            _state.update { it.copy(isGenerating = false) }
            scheduleAutoUnload(profile)
        }
    }.flowOn(engineDispatcher)

    fun cancelGeneration() {
        scope.launch {
            runCatching { conversation?.cancelProcess() }
            _state.update { it.copy(isGenerating = false) }
        }
    }

    suspend fun unloadModel() = withContext(engineDispatcher) {
        mutex.withLock {
            releaseLocked()
        }
    }

    private fun scheduleAutoUnload(profile: ResourceProfile) {
        autoUnloadJob?.cancel()
        autoUnloadJob = scope.launch {
            delay(profile.autoUnloadMinutes * 60_000L)
            mutex.withLock {
                if (!_state.value.isGenerating && _state.value.isLoaded) {
                    releaseLocked()
                    _state.update { it.copy(statusMessage = "Model auto-unloaded to free RAM") }
                }
            }
        }
    }

    private suspend fun releaseLocked() {
        autoUnloadJob?.cancel()
        _state.update { it.copy(isLoaded = false) }
        while (_state.value.isGenerating) {
            runCatching { conversation?.cancelProcess() }
            delay(100)
        }
        runCatching { conversation?.close() }
        conversation = null
        runCatching { engine?.close() }
        engine = null
        _state.update {
            it.copy(
                isLoaded = false,
                isLoading = false,
                loadedModelPath = null,
                loadedModelName = null,
                statusMessage = "Offline model unloaded"
            )
        }
    }

    fun shutdown() {
        scope.launch {
            mutex.withLock { releaseLocked() }
            executor.shutdown()
        }
    }
}
