package com.example.core.ai.offline

import android.content.Context
import android.util.Log
import com.example.core.ai.AiRequest
import com.example.core.ai.AiStreamEvent
import com.example.core.ai.estimateGenerationPercent
import com.example.core.common.AiProviderType
import com.example.core.common.HardwareMonitor
import com.example.core.common.LiteRtSettings
import com.example.core.common.OfflineActivationType
import com.example.core.common.OfflineBackendType
import com.example.core.common.OfflineModelCategory
import com.example.core.common.ResourceProfile
import com.example.core.storage.WorkspaceStorage
import com.google.ai.edge.litertlm.ActivationDataType
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.ThinkingConfig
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
    val description: String,
    val category: OfflineModelCategory = OfflineModelCategory.BALANCED,
    val family: String = "Open",
    val contextWindow: Int = 4096,
    val badge: String = "FAST",
    val repoUrl: String = "https://huggingface.co/litert-community",
    val supportsGpu: Boolean = true,
    val supportsNpu: Boolean = false
)

data class InstalledOfflineModel(
    val name: String,
    val absolutePath: String,
    val sizeBytes: Long,
    val compatibleWithDevice: Boolean,
    val compatibilityNote: String,
    val sha256: String = ""
)

data class OfflineEngineState(
    val isLoaded: Boolean = false,
    val isLoading: Boolean = false,
    val isGenerating: Boolean = false,
    val generationProgressPercent: Int = 0,
    val generatedTokens: Int = 0,
    val loadedModelPath: String? = null,
    val loadedModelName: String? = null,
    val backendLabel: String = "CPU",
    val activeContextLength: Int = 4096,
    val downloadProgress: Int? = null,
    val downloadingModelId: String? = null,
    val downloadingModelName: String? = null,
    val downloadedBytes: Long = 0L,
    val downloadTotalBytes: Long = 0L,
    val installedModels: List<InstalledOfflineModel> = emptyList(),
    val statusMessage: String = "No offline model loaded",
    val error: String? = null
)

/**
 * Production LiteRT-LM offline inference engine with dedicated single-thread executor,
 * RAM/thermal safety checks, expanded model catalog, full EngineConfig/ConversationConfig
 * tuning, backend auto-fallback (NPU -> GPU -> CPU), real-time generation progress, and auto-unload.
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
    private var loadedSignature: String? = null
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
            displayName = "Qwen3 0.6B",
            fileName = "Qwen3-0.6B.litertlm",
            downloadUrl = "https://huggingface.co/litert-community/Qwen3-0.6B/resolve/main/Qwen3-0.6B.litertlm",
            sizeBytes = 614_000_000L,
            minRamMb = 1200L,
            quantization = "INT4",
            description = "Ultra-fast default model for Kotlin/Compose snippets, edits, and low-RAM phones.",
            category = OfflineModelCategory.ULTRA_LITE,
            family = "Qwen3",
            contextWindow = 8192,
            badge = "DEFAULT",
            repoUrl = "https://huggingface.co/litert-community/Qwen3-0.6B",
            supportsGpu = true,
            supportsNpu = true
        ),
        OfflineModelPreset(
            id = "gemma_3_270m",
            displayName = "Gemma 3 270M IT",
            fileName = "gemma-3-270m-it.litertlm",
            downloadUrl = "https://huggingface.co/litert-community/gemma-3-270m-it/resolve/main/gemma-3-270m-it.litertlm",
            sizeBytes = 285_000_000L,
            minRamMb = 800L,
            quantization = "INT4",
            description = "Smallest instant-boot offline model for quick refactors, drafts, and entry-level devices.",
            category = OfflineModelCategory.ULTRA_LITE,
            family = "Gemma 3",
            contextWindow = 4096,
            badge = "TINY",
            repoUrl = "https://huggingface.co/litert-community/gemma-3-270m-it",
            supportsGpu = true,
            supportsNpu = true
        ),
        OfflineModelPreset(
            id = "functiongemma_270m",
            displayName = "FunctionGemma 270M",
            fileName = "functiongemma-270m-ft-mobile-actions.litertlm",
            downloadUrl = "https://huggingface.co/litert-community/functiongemma-270m-ft-mobile-actions/resolve/main/functiongemma-270m-ft-mobile-actions.litertlm",
            sizeBytes = 290_000_000L,
            minRamMb = 850L,
            quantization = "INT4",
            description = "Specialized for structured JSON tool-calling, Android intents, and agent planning.",
            category = OfflineModelCategory.FAST,
            family = "Gemma",
            contextWindow = 4096,
            badge = "TOOLS",
            repoUrl = "https://huggingface.co/litert-community/functiongemma-270m-ft-mobile-actions",
            supportsGpu = true,
            supportsNpu = true
        ),
        OfflineModelPreset(
            id = "gemma_3_1b",
            displayName = "Gemma 3 1B IT",
            fileName = "Gemma3-1B-IT_multi-prefill-seq_q4_ekv2048.task",
            downloadUrl = "https://huggingface.co/litert-community/Gemma3-1B-IT/resolve/main/Gemma3-1B-IT_multi-prefill-seq_q4_ekv2048.task",
            sizeBytes = 555_000_000L,
            minRamMb = 1600L,
            quantization = "INT4",
            description = "Fast on-device Gemma 3 tuned for crisp mobile chat, XML/Gradle fixes, and explanations.",
            category = OfflineModelCategory.FAST,
            family = "Gemma 3",
            contextWindow = 4096,
            badge = "FAST",
            repoUrl = "https://huggingface.co/litert-community/Gemma3-1B-IT",
            supportsGpu = true,
            supportsNpu = true
        ),
        OfflineModelPreset(
            id = "llama_3_2_1b",
            displayName = "Llama 3.2 1B Instruct",
            fileName = "Llama-3.2-1B-Instruct.litertlm",
            downloadUrl = "https://huggingface.co/litert-community/Llama-3.2-1B-Instruct/resolve/main/Llama-3.2-1B-Instruct.litertlm",
            sizeBytes = 1_050_000_000L,
            minRamMb = 2000L,
            quantization = "INT4",
            description = "Balanced compact assistant for general Android coding, summaries, and documentation.",
            category = OfflineModelCategory.FAST,
            family = "Llama 3.2",
            contextWindow = 8192,
            badge = "FAST",
            repoUrl = "https://huggingface.co/litert-community/Llama-3.2-1B-Instruct",
            supportsGpu = true,
            supportsNpu = false
        ),
        OfflineModelPreset(
            id = "qwen2_5_1_5b",
            displayName = "Qwen2.5 1.5B Instruct",
            fileName = "Qwen2.5-1.5B-Instruct.litertlm",
            downloadUrl = "https://huggingface.co/litert-community/Qwen2.5-1.5B-Instruct/resolve/main/Qwen2.5-1.5B-Instruct.litertlm",
            sizeBytes = 1_100_000_000L,
            minRamMb = 2200L,
            quantization = "INT4 / INT8",
            description = "Reliable mid-size model with strong Kotlin syntax accuracy and structured JSON adherence.",
            category = OfflineModelCategory.CODING,
            family = "Qwen2.5",
            contextWindow = 8192,
            badge = "CODER",
            repoUrl = "https://huggingface.co/litert-community/Qwen2.5-1.5B-Instruct",
            supportsGpu = true,
            supportsNpu = false
        ),
        OfflineModelPreset(
            id = "qwen3_1_7b",
            displayName = "Qwen3 1.7B",
            fileName = "Qwen3-1.7B.litertlm",
            downloadUrl = "https://huggingface.co/litert-community/Qwen3-1.7B/resolve/main/Qwen3-1.7B.litertlm",
            sizeBytes = 1_250_000_000L,
            minRamMb = 2500L,
            quantization = "INT4",
            description = "Sweet-spot speed and intelligence for Jetpack Compose screens, ViewModels, and Room DAOs.",
            category = OfflineModelCategory.CODING,
            family = "Qwen3",
            contextWindow = 8192,
            badge = "CODER",
            repoUrl = "https://huggingface.co/litert-community/Qwen3-1.7B",
            supportsGpu = true,
            supportsNpu = true
        ),
        OfflineModelPreset(
            id = "deepseek_r1_qwen_1_5b",
            displayName = "DeepSeek-R1 Distill 1.5B",
            fileName = "DeepSeek-R1-Distill-Qwen-1.5B.litertlm",
            downloadUrl = "https://huggingface.co/litert-community/DeepSeek-R1-Distill-Qwen-1.5B/resolve/main/DeepSeek-R1-Distill-Qwen-1.5B.litertlm",
            sizeBytes = 1_600_000_000L,
            minRamMb = 3000L,
            quantization = "INT8 / INT4",
            description = "Step-by-step reasoning distill for architecture planning, debugging, and tricky Gradle fixes.",
            category = OfflineModelCategory.REASONING,
            family = "DeepSeek-R1",
            contextWindow = 8192,
            badge = "REASON",
            repoUrl = "https://huggingface.co/litert-community/DeepSeek-R1-Distill-Qwen-1.5B",
            supportsGpu = true,
            supportsNpu = false
        ),
        OfflineModelPreset(
            id = "phi_4_mini",
            displayName = "Phi-4 Mini Instruct",
            fileName = "Phi-4-mini-instruct.litertlm",
            downloadUrl = "https://huggingface.co/litert-community/Phi-4-mini-instruct/resolve/main/Phi-4-mini-instruct.litertlm",
            sizeBytes = 2_400_000_000L,
            minRamMb = 4200L,
            quantization = "INT4",
            description = "Microsoft compact reasoning & coding powerhouse for clean Kotlin logic and unit tests.",
            category = OfflineModelCategory.REASONING,
            family = "Phi-4",
            contextWindow = 16384,
            badge = "LOGIC",
            repoUrl = "https://huggingface.co/litert-community/Phi-4-mini-instruct",
            supportsGpu = true,
            supportsNpu = false
        ),
        OfflineModelPreset(
            id = "qwen3_4b",
            displayName = "Qwen3 4B",
            fileName = "Qwen3-4B.litertlm",
            downloadUrl = "https://huggingface.co/litert-community/Qwen3-4B/resolve/main/Qwen3-4B.litertlm",
            sizeBytes = 2_550_000_000L,
            minRamMb = 4800L,
            quantization = "INT4",
            description = "High-accuracy local coding model for multi-file Android features, Retrofit APIs, and fixes.",
            category = OfflineModelCategory.CODING,
            family = "Qwen3",
            contextWindow = 16384,
            badge = "PRO CODER",
            repoUrl = "https://huggingface.co/litert-community/Qwen3-4B",
            supportsGpu = true,
            supportsNpu = true
        ),
        OfflineModelPreset(
            id = "gemma_4_e2b",
            displayName = "Gemma 4 E2B IT",
            fileName = "gemma-4-E2B-it.litertlm",
            downloadUrl = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/gemma-4-E2B-it.litertlm",
            sizeBytes = 2_600_000_000L,
            minRamMb = 3500L,
            quantization = "INT4",
            description = "Balanced flagship edge Gemma 4 model for full Android Agent AI workflows on CPU or GPU.",
            category = OfflineModelCategory.BALANCED,
            family = "Gemma 4",
            contextWindow = 16384,
            badge = "AGENT",
            repoUrl = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm",
            supportsGpu = true,
            supportsNpu = true
        ),
        OfflineModelPreset(
            id = "gemma_4_e4b",
            displayName = "Gemma 4 E4B IT",
            fileName = "gemma-4-E4B-it.litertlm",
            downloadUrl = "https://huggingface.co/litert-community/gemma-4-E4B-it-litert-lm/resolve/main/gemma-4-E4B-it.litertlm",
            sizeBytes = 4_400_000_000L,
            minRamMb = 6500L,
            quantization = "INT4",
            description = "Largest on-device Gemma 4 model for flagship phones (12+ GB RAM) and deep code synthesis.",
            category = OfflineModelCategory.FLAGSHIP,
            family = "Gemma 4",
            contextWindow = 32768,
            badge = "FLAGSHIP",
            repoUrl = "https://huggingface.co/litert-community/gemma-4-E4B-it-litert-lm",
            supportsGpu = true,
            supportsNpu = true
        )
    )

    init {
        refreshInstalledModels()
    }

    fun recommendedPresetForDevice(totalRamMb: Long): OfflineModelPreset {
        return when {
            totalRamMb >= 10_000L -> recommendedPresets.first { it.id == "gemma_4_e2b" }
            totalRamMb >= 6_000L -> recommendedPresets.first { it.id == "qwen3_1_7b" }
            totalRamMb >= 3_500L -> recommendedPresets.first { it.id == "qwen2_5_1_5b" }
            totalRamMb >= 2_200L -> recommendedPresets.first { it.id == "qwen3_0_6b" }
            else -> recommendedPresets.first { it.id == "gemma_3_270m" }
        }
    }

    fun isSupportedModelFile(name: String): Boolean {
        return name.endsWith(".litertlm", ignoreCase = true) ||
            name.endsWith(".task", ignoreCase = true)
    }

    fun refreshInstalledModels() {
        val dir = storage.modelsRoot
        val files = dir.listFiles { f -> f.isFile && isSupportedModelFile(f.name) }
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

    private fun computeFileSha256(file: File): String = runCatching {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(65_536)
            while (true) {
                val read = input.read(buf)
                if (read == -1) break
                digest.update(buf, 0, read)
            }
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    }.getOrDefault("")

    fun currentFreeStorageBytes(): Long = hardwareMonitor.availableStorageBytes()

    fun isOnWifiOrUnmetered(): Boolean = hardwareMonitor.isOnWifiOrUnmetered()

    suspend fun verifyInstalledModelSha256(absolutePath: String): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val file = File(absolutePath)
                require(file.isFile) { "Model file no longer exists on disk." }
                val hash = computeFileSha256(file)
                require(hash.isNotBlank()) { "Failed to compute SHA-256 digest." }
                _state.update { current ->
                    current.copy(
                        installedModels = current.installedModels.map { model ->
                            if (model.absolutePath == absolutePath) model.copy(sha256 = hash) else model
                        },
                        statusMessage = "Verified ${file.name} (SHA-256: ${hash.take(12)}…)"
                    )
                }
                hash
            }
        }

    suspend fun importModelStream(fileName: String, input: InputStream): Result<InstalledOfflineModel> =
        withContext(Dispatchers.IO) {
            runCatching {
                val cleaned = fileName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                val safeName = if (isSupportedModelFile(cleaned)) cleaned else "$cleaned.litertlm"
                val dst = File(storage.modelsRoot, safeName)
                dst.outputStream().use { out ->
                    input.copyTo(out, bufferSize = 65_536)
                }
                val hash = computeFileSha256(dst)
                refreshInstalledModels()
                _state.value.installedModels.first { it.absolutePath == dst.absolutePath }.copy(sha256 = hash)
            }
        }

    suspend fun downloadPreset(
        preset: OfflineModelPreset,
        wifiOnly: Boolean = true,
        expectedSha256: String? = null
    ): Result<InstalledOfflineModel> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (!preset.downloadUrl.startsWith("https://", ignoreCase = true)) {
                    throw IllegalStateException("Refused insecure download URL. Only https:// model downloads are permitted.")
                }
                if (wifiOnly && !hardwareMonitor.isOnWifiOrUnmetered()) {
                    throw IllegalStateException(
                        "Wi-Fi-only download policy is enabled. Connect to Wi-Fi/unmetered network or disable Wi-Fi-only in Settings."
                    )
                }
                val freeBytes = hardwareMonitor.availableStorageBytes()
                val requiredBytes = preset.sizeBytes + (256L * 1024L * 1024L)
                if (freeBytes > 0L && freeBytes < requiredBytes) {
                    val freeMb = freeBytes / (1024L * 1024L)
                    val needMb = requiredBytes / (1024L * 1024L)
                    throw IllegalStateException(
                        "Insufficient free storage for ${preset.displayName} (${freeMb} MB free, ~${needMb} MB required)."
                    )
                }

                val dst = File(storage.modelsRoot, preset.fileName)
                val tmp = File(storage.modelsRoot, "${preset.fileName}.part")
                val existingBytes = if (tmp.isFile && tmp.length() in 1L until preset.sizeBytes) tmp.length() else 0L
                _state.update {
                    it.copy(
                        downloadProgress = if (existingBytes > 0L) {
                            ((existingBytes * 100L) / preset.sizeBytes.coerceAtLeast(1L)).toInt().coerceIn(0, 99)
                        } else 0,
                        downloadingModelId = preset.id,
                        downloadingModelName = preset.displayName,
                        downloadedBytes = existingBytes,
                        downloadTotalBytes = preset.sizeBytes,
                        error = null
                    )
                }
                val req = Request.Builder()
                    .url(preset.downloadUrl)
                    .header("User-Agent", "AIBuilderPro-LiteRT/1.0")
                    .apply {
                        if (existingBytes > 0L) {
                            header("Range", "bytes=$existingBytes-")
                        }
                    }
                    .get()
                    .build()
                val call = downloadClient.newCall(req)
                activeDownloadCall = call

                call.execute().use { resp ->
                    if (!resp.isSuccessful && resp.code != 206) {
                        val hint = when (resp.code) {
                            401, 403 -> "Repository requires Hugging Face access. Tap Repo to download manually and use Import."
                            404 -> "File moved in repository. Tap Repo to download the latest .litertlm/.task file and use Import."
                            else -> "HTTP ${resp.code}"
                        }
                        throw IllegalStateException("Download failed ($hint)")
                    }
                    val body = resp.body ?: throw IllegalStateException("Empty download response")
                    val resumed = resp.code == 206 && existingBytes > 0L
                    val contentLen = body.contentLength()
                    val total = when {
                        resumed && contentLen > 0L -> existingBytes + contentLen
                        contentLen > 0L -> contentLen
                        else -> preset.sizeBytes
                    }
                    var downloaded = if (resumed) existingBytes else 0L
                    var lastEmittedPct = -1
                    _state.update { it.copy(downloadTotalBytes = total, downloadedBytes = downloaded) }
                    body.byteStream().use { input ->
                        java.io.FileOutputStream(tmp, resumed).use { output ->
                            val buf = ByteArray(65_536)
                            while (true) {
                                val read = input.read(buf)
                                if (read == -1) break
                                output.write(buf, 0, read)
                                downloaded += read
                                val pct = ((downloaded * 100L) / total.coerceAtLeast(1L)).toInt().coerceIn(0, 99)
                                if (pct != lastEmittedPct) {
                                    lastEmittedPct = pct
                                    _state.update {
                                        it.copy(
                                            downloadProgress = pct,
                                            downloadedBytes = downloaded,
                                            downloadTotalBytes = total
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                val actualSha = computeFileSha256(tmp)
                if (!expectedSha256.isNullOrBlank() && !actualSha.equals(expectedSha256.trim(), ignoreCase = true)) {
                    tmp.delete()
                    throw IllegalStateException("Downloaded model failed SHA-256 integrity verification and was removed.")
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
                        downloadingModelId = null,
                        downloadingModelName = null,
                        downloadedBytes = 0L,
                        downloadTotalBytes = 0L,
                        statusMessage = "Downloaded ${preset.displayName} (SHA-256: ${actualSha.take(12)}…)"
                    )
                }
                refreshInstalledModels()
                _state.value.installedModels.first { it.absolutePath == dst.absolutePath }.copy(sha256 = actualSha)
            }.onFailure { err ->
                activeDownloadCall = null
                _state.update {
                    it.copy(
                        downloadProgress = null,
                        downloadingModelId = null,
                        downloadingModelName = null,
                        downloadedBytes = 0L,
                        downloadTotalBytes = 0L,
                        error = err.localizedMessage ?: "Model download failed"
                    )
                }
            }
        }

    fun cancelDownload() {
        activeDownloadCall?.cancel()
        activeDownloadCall = null
        _state.update {
            it.copy(
                downloadProgress = null,
                downloadingModelId = null,
                downloadingModelName = null,
                downloadedBytes = 0L,
                downloadTotalBytes = 0L,
                statusMessage = "Download cancelled"
            )
        }
    }

    suspend fun deleteModel(absolutePath: String) = withContext(Dispatchers.IO) {
        if (_state.value.loadedModelPath == absolutePath) {
            unloadModel()
        }
        File(absolutePath).delete()
        refreshInstalledModels()
    }

    private fun resolveActivationType(type: OfflineActivationType): ActivationDataType? = when (type) {
        OfflineActivationType.AUTO -> null
        OfflineActivationType.FLOAT16 -> ActivationDataType.FLOAT16
        OfflineActivationType.FLOAT32 -> ActivationDataType.FLOAT32
        OfflineActivationType.INT8 -> ActivationDataType.INT8
        OfflineActivationType.INT16 -> ActivationDataType.INT16
    }

    private fun resolveBackendCandidates(
        settings: LiteRtSettings,
        profile: ResourceProfile,
        modelFileSizeBytes: Long
    ): List<Pair<Backend, String>> {
        val hw = hardwareMonitor.snapshot()
        val cpuThreads = if (settings.cpuThreads > 0) settings.cpuThreads else profile.cpuThreads.coerceIn(2, hw.cpuCores.coerceAtLeast(2))
        val cpuPair = Backend.CPU(threadCount = cpuThreads) to "CPU (${cpuThreads}T)"
        val gpuPair = Backend.GPU() to "GPU (OpenCL)"
        val npuDir = runCatching { context.applicationInfo.nativeLibraryDir }.getOrNull().orEmpty()
        val npuPair = if (npuDir.isNotBlank()) Backend.NPU(nativeLibraryDir = npuDir) to "NPU" else null

        return when (settings.backend) {
            OfflineBackendType.CPU -> listOf(cpuPair)
            OfflineBackendType.GPU -> listOf(gpuPair, cpuPair)
            OfflineBackendType.NPU -> listOfNotNull(npuPair, gpuPair, cpuPair)
            OfflineBackendType.AUTO -> {
                val preferGpu = profile != ResourceProfile.LOW_END &&
                    !hw.isThermalThrottled &&
                    hw.availableRamMb > (modelFileSizeBytes / (1024L * 1024L)) + 1400L
                if (preferGpu) listOf(gpuPair, cpuPair) else listOf(cpuPair)
            }
        }
    }

    suspend fun loadModel(
        modelPath: String,
        useGpu: Boolean = false,
        profile: ResourceProfile,
        liteRtSettings: LiteRtSettings? = null,
        systemInstruction: String = "You are AIBuilder Pro, an expert offline native Android architect specializing in Kotlin, Jetpack Compose, and Material 3."
    ): Result<Unit> = withContext(engineDispatcher) {
        mutex.withLock {
            val effectiveSettings = liteRtSettings ?: LiteRtSettings(
                backend = if (useGpu) OfflineBackendType.GPU else OfflineBackendType.AUTO
            )
            val signature = "$modelPath|${effectiveSettings.backend}|${effectiveSettings.contextLength}|${effectiveSettings.cpuThreads}|${effectiveSettings.activationType}"
            if (loadedSignature == signature && _state.value.isLoaded) {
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

            val candidates = resolveBackendCandidates(effectiveSettings, profile, file.length())
            val activationType = resolveActivationType(effectiveSettings.activationType)
            var lastError: Exception? = null

            for ((backend, backendLabel) in candidates) {
                try {
                    val config = EngineConfig(
                        modelPath = modelPath,
                        backend = backend,
                        maxNumTokens = effectiveSettings.contextLength.coerceIn(1024, 32768),
                        cacheDir = context.cacheDir.path,
                        activationDataType = activationType
                    )
                    val initializedEngine = Engine(config).also { it.initialize() }
                    engine = initializedEngine
                    conversation = initializedEngine.createConversation(
                        buildConversationConfig(
                            systemInstruction = systemInstruction,
                            liteRtSettings = effectiveSettings,
                            isCodegenTask = effectiveSettings.fastCodeMode,
                            jsonMode = false,
                            requestMaxTokens = effectiveSettings.maxOutputTokens,
                            requestTemp = effectiveSettings.temperature.toDouble(),
                            requestTopP = effectiveSettings.topP.toDouble()
                        )
                    )
                    loadedSignature = signature
                    _state.update {
                        it.copy(
                            isLoaded = true,
                            isLoading = false,
                            loadedModelPath = modelPath,
                            loadedModelName = file.name,
                            backendLabel = backendLabel,
                            activeContextLength = effectiveSettings.contextLength,
                            statusMessage = "Loaded ${file.name} on $backendLabel (${effectiveSettings.contextLength / 1024}K ctx)",
                            error = null
                        )
                    }
                    scheduleAutoUnload(effectiveSettings.autoUnloadMinutes)
                    return@withContext Result.success(Unit)
                } catch (e: Exception) {
                    lastError = e
                    Log.w(TAG, "LiteRT-LM failed on $backendLabel, trying next fallback", e)
                    runCatching { engine?.close() }
                    engine = null
                    conversation = null
                }
            }

            releaseLocked()
            val msg = lastError?.localizedMessage ?: "Failed to load LiteRT-LM model"
            _state.update { it.copy(isLoading = false, error = msg, statusMessage = msg) }
            Result.failure(lastError ?: IllegalStateException(msg))
        }
    }

    private fun buildConversationConfig(
        systemInstruction: String,
        liteRtSettings: LiteRtSettings,
        isCodegenTask: Boolean,
        jsonMode: Boolean,
        requestMaxTokens: Int,
        requestTemp: Double,
        requestTopP: Double
    ): ConversationConfig {
        val safeTemp = when {
            jsonMode -> minOf(requestTemp, 0.20).coerceIn(0.0, 1.0)
            isCodegenTask && liteRtSettings.fastCodeMode -> minOf(requestTemp, 0.25).coerceIn(0.0, 1.0)
            else -> requestTemp.coerceIn(0.0, 1.5)
        }
        val safeTopK = when {
            jsonMode -> minOf(liteRtSettings.topK, 12).coerceIn(1, 64)
            isCodegenTask && liteRtSettings.fastCodeMode -> minOf(liteRtSettings.topK, 16).coerceIn(1, 64)
            else -> liteRtSettings.topK.coerceIn(1, 64)
        }
        val safeTopP = requestTopP.coerceIn(0.1, 1.0)
        val effectiveMaxOut = requestMaxTokens.coerceIn(256, liteRtSettings.maxOutputTokens.coerceIn(256, 8192))
        val enableThinking = liteRtSettings.enableThinking && !jsonMode

        return ConversationConfig(
            systemInstruction = Contents.of(systemInstruction),
            samplerConfig = SamplerConfig(
                topK = safeTopK,
                topP = safeTopP,
                temperature = safeTemp,
                seed = liteRtSettings.seed.coerceAtLeast(0)
            ),
            prefillPrefaceOnInit = liteRtSettings.prefillPrefaceOnInit,
            maxOutputToken = effectiveMaxOut,
            thinkingConfig = ThinkingConfig(
                enableThinking = enableThinking,
                thinkingTokenBudget = if (enableThinking) liteRtSettings.thinkingBudget.coerceIn(64, 2048) else 0
            ),
            enableResponseFormat = jsonMode && liteRtSettings.responseFormatJson,
            enableSpeculativeDecoding = if (liteRtSettings.speculativeDecoding) true else null
        )
    }

    fun streamGenerate(
        request: AiRequest,
        profile: ResourceProfile,
        liteRtSettings: LiteRtSettings = LiteRtSettings.BEST_AGENT_CODING
    ): Flow<AiStreamEvent> = flow {
        val loadedEngine = engine ?: throw IllegalStateException(
            "No LiteRT-LM model loaded yet. Open Settings → Offline AI to download & activate a model, or add an API key in Settings → Cloud AI."
        )
        val isCodegenTask = request.jsonMode ||
            request.taskTag?.startsWith("autonomous_") == true ||
            request.taskTag?.startsWith("continuous_") == true
        val useFresh = request.freshContext || isCodegenTask
        val maxContextChars = minOf(
            profile.maxContextChars,
            liteRtSettings.contextLength * 3
        ).coerceAtLeast(3000)
        val effectiveSys = request.systemInstruction.ifBlank {
            "You are AIBuilder Pro, an expert offline native Android architect specializing in Kotlin, Jetpack Compose, and Material 3."
        }.take((maxContextChars / 3).coerceAtLeast(400))

        val effectiveTemp = if (request.jsonMode) {
            minOf(liteRtSettings.temperature.toDouble(), request.temperature, 0.20)
        } else {
            liteRtSettings.temperature.toDouble()
        }
        val effectiveTopP = liteRtSettings.topP.toDouble()
        val effectiveMaxOut = minOf(request.maxTokens, liteRtSettings.maxOutputTokens).coerceIn(256, 8192)

        val conv = if (useFresh) {
            runCatching { conversation?.close() }
            val fresh = loadedEngine.createConversation(
                buildConversationConfig(
                    systemInstruction = effectiveSys,
                    liteRtSettings = liteRtSettings,
                    isCodegenTask = isCodegenTask,
                    jsonMode = request.jsonMode,
                    requestMaxTokens = effectiveMaxOut,
                    requestTemp = effectiveTemp,
                    requestTopP = effectiveTopP
                )
            )
            conversation = fresh
            fresh
        } else {
            conversation ?: loadedEngine.createConversation(
                buildConversationConfig(
                    systemInstruction = effectiveSys,
                    liteRtSettings = liteRtSettings,
                    isCodegenTask = isCodegenTask,
                    jsonMode = request.jsonMode,
                    requestMaxTokens = effectiveMaxOut,
                    requestTemp = effectiveTemp,
                    requestTopP = effectiveTopP
                )
            ).also { conversation = it }
        }

        autoUnloadJob?.cancel()
        _state.update {
            it.copy(
                isGenerating = true,
                generationProgressPercent = 1,
                generatedTokens = 0,
                error = null
            )
        }
        emit(AiStreamEvent.Delta(text = "", progressPercent = 1, estimatedTokens = 0))

        val boundedPrompt = if (useFresh) {
            request.prompt.take(maxContextChars)
        } else {
            buildString {
                if (request.systemInstruction.isNotBlank()) {
                    append("[System Context]\n")
                    append(effectiveSys)
                    append("\n\n")
                }
                append(request.prompt.take(maxContextChars))
            }
        }

        val buffer = StringBuilder()
        try {
            conv.sendMessageAsync(boundedPrompt).collect { chunk ->
                val text = chunk.toString()
                if (text.isNotEmpty()) {
                    buffer.append(text)
                    val estTokens = (buffer.length / 4).coerceAtLeast(1)
                    val pct = estimateGenerationPercent(
                        estimatedTokens = estTokens,
                        maxTokens = effectiveMaxOut,
                        jsonMode = request.jsonMode,
                        taskTag = request.taskTag
                    )
                    _state.update {
                        it.copy(
                            generationProgressPercent = pct,
                            generatedTokens = estTokens
                        )
                    }
                    emit(AiStreamEvent.Delta(text = text, progressPercent = pct, estimatedTokens = estTokens))
                }
            }
            val rawFull = buffer.toString()
            val full = if (liteRtSettings.stripReasoningTags || isCodegenTask) {
                com.valdevra.sdk.codegen.ValdevraAutoRepair.stripReasoningTags(rawFull)
            } else {
                rawFull
            }
            _state.update {
                it.copy(
                    generationProgressPercent = 100,
                    generatedTokens = (rawFull.length / 4).coerceAtLeast(1)
                )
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
            _state.update {
                it.copy(
                    isGenerating = false,
                    generationProgressPercent = 0,
                    generatedTokens = 0
                )
            }
            scheduleAutoUnload(liteRtSettings.autoUnloadMinutes)
        }
    }.flowOn(engineDispatcher)

    fun cancelGeneration() {
        scope.launch {
            runCatching { conversation?.cancelProcess() }
            _state.update {
                it.copy(isGenerating = false, generationProgressPercent = 0, generatedTokens = 0)
            }
        }
    }

    suspend fun unloadModel() = withContext(engineDispatcher) {
        mutex.withLock {
            releaseLocked()
        }
    }

    private fun scheduleAutoUnload(minutes: Int) {
        autoUnloadJob?.cancel()
        if (minutes <= 0) return
        autoUnloadJob = scope.launch {
            delay(minutes * 60_000L)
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
        loadedSignature = null
        _state.update {
            it.copy(
                isLoaded = false,
                isLoading = false,
                generationProgressPercent = 0,
                generatedTokens = 0,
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
