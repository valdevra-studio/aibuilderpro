package com.example.core.common

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.ui.theme.ThemePreference
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

private val Context.studioPrefsDataStore: DataStore<Preferences> by preferencesDataStore(name = "studio_settings")

data class VcimkSettings(
    val reasoningLevel: ThinkingEffort = ThinkingEffort.HIGH,
    val autonomyMode: String = "BALANCED",
    val planningEnabled: Boolean = true,
    val autoRepairEnabled: Boolean = true,
    val selfReviewEnabled: Boolean = true,
    val architectureDepth: String = "DEEP",
    val codeQualityTarget: String = "PROFESSIONAL",
    val providerTimeoutSeconds: Int = 120,
    val offlineDownloadWifiOnly: Boolean = true,
    val androidArchitecture: String = "CLEAN_ARCHITECTURE",
    val androidMinSdk: Int = 26,
    val androidDatabase: String = "ROOM",
    val androidDi: String = "HILT",
    val androidNetworking: String = "RETROFIT_OKHTTP",
    val androidTestingDepth: String = "COMPREHENSIVE",
    val maxAutoRepairs: Int = 5,
    val strictPrivacy: Boolean = true,
    val httpsOnlyPolicy: Boolean = true,
    val signingAskWhenReleasing: Boolean = true,
    val knowledgeInjectionEnabled: Boolean = true
) {
    companion object {
        val DEFAULT_PROFILE = VcimkSettings()
    }
}

data class LiteRtSettings(
    val backend: OfflineBackendType = OfflineBackendType.AUTO,
    val contextLength: Int = 4096,
    val maxOutputTokens: Int = 2048,
    val topK: Int = 16,
    val topP: Float = 0.90f,
    val temperature: Float = 0.15f,
    val seed: Int = 42,
    val cpuThreads: Int = 0,
    val activationType: OfflineActivationType = OfflineActivationType.AUTO,
    val enableThinking: Boolean = false,
    val thinkingBudget: Int = 256,
    val prefillPrefaceOnInit: Boolean = true,
    val speculativeDecoding: Boolean = false,
    val responseFormatJson: Boolean = true,
    val autoUnloadMinutes: Int = 5,
    val autoLoadLastModel: Boolean = true,
    val fastCodeMode: Boolean = true,
    val stripReasoningTags: Boolean = true
) {
    companion object {
        val BEST_AGENT_CODING = LiteRtSettings()
        val ULTRA_FAST = LiteRtSettings(
            backend = OfflineBackendType.AUTO,
            contextLength = 2048,
            maxOutputTokens = 1024,
            topK = 8,
            topP = 0.85f,
            temperature = 0.10f,
            seed = 42,
            enableThinking = false,
            prefillPrefaceOnInit = true,
            autoUnloadMinutes = 3,
            fastCodeMode = true
        )
        val DEEP_REASONING = LiteRtSettings(
            backend = OfflineBackendType.AUTO,
            contextLength = 8192,
            maxOutputTokens = 4096,
            topK = 24,
            topP = 0.92f,
            temperature = 0.25f,
            seed = 42,
            enableThinking = true,
            thinkingBudget = 512,
            prefillPrefaceOnInit = true,
            autoUnloadMinutes = 10,
            fastCodeMode = true
        )
        val LOW_RAM_SAFE = LiteRtSettings(
            backend = OfflineBackendType.CPU,
            contextLength = 2048,
            maxOutputTokens = 1024,
            topK = 12,
            topP = 0.90f,
            temperature = 0.15f,
            seed = 42,
            cpuThreads = 2,
            activationType = OfflineActivationType.INT8,
            enableThinking = false,
            prefillPrefaceOnInit = false,
            autoUnloadMinutes = 2,
            fastCodeMode = true
        )
    }
}

data class StudioSettings(
    val activeProviderId: String = AiProviderType.LITERT_OFFLINE.id,
    val activeModelId: String = AiProviderType.LITERT_OFFLINE.defaultModel,
    val resourceProfile: ResourceProfile = ResourceProfile.BALANCED,
    val themePreference: ThemePreference = ThemePreference.DARK,
    val autoFallbackEnabled: Boolean = true,
    val offlineAutoDetect: Boolean = true,
    val remoteBuildServerUrl: String = "",
    val activeProjectId: String? = null,
    val activeOfflineModelPath: String? = null,
    val offlineUseGpu: Boolean = false,
    val modelTemperature: Float = DEFAULT_MODEL_TEMPERATURE,
    val modelMaxTokens: Int = DEFAULT_MODEL_MAX_TOKENS,
    val modelTopP: Float = DEFAULT_MODEL_TOP_P,
    val modelStreamingEnabled: Boolean = true,
    val modelThinkingEffort: ThinkingEffort = ThinkingEffort.LOW,
    val customSystemPrompt: String = "",
    val loopGenerationEnabled: Boolean = false,
    val loopMaxIterations: Int = 4,
    val continuousProtectExisting: Boolean = true,
    val continuousRequireDepApproval: Boolean = true,
    val continuousMaxConcurrency: Int = 3,
    val continuousMaxRetries: Int = 3,
    val continuousTokenBudget: Long = 120_000L,
    val dynamicFrameworkTemplatesEnabled: Boolean = true,
    val liteRtSettings: LiteRtSettings = LiteRtSettings.BEST_AGENT_CODING,
    val vcimkSettings: VcimkSettings = VcimkSettings.DEFAULT_PROFILE
) {
    companion object {
        const val DEFAULT_MODEL_TEMPERATURE = 0.2f
        const val DEFAULT_MODEL_MAX_TOKENS = 8192
        const val DEFAULT_MODEL_TOP_P = 0.90f
    }
}

class SettingsPreferences(private val context: Context) {

    private object Keys {
        val ACTIVE_PROVIDER = stringPreferencesKey("active_provider")
        val ACTIVE_MODEL = stringPreferencesKey("active_model")
        val RESOURCE_PROFILE = stringPreferencesKey("resource_profile")
        val THEME_PREF = stringPreferencesKey("theme_pref")
        val AUTO_FALLBACK = booleanPreferencesKey("auto_fallback")
        val OFFLINE_AUTO_DETECT = booleanPreferencesKey("offline_auto_detect")
        val REMOTE_BUILD_URL = stringPreferencesKey("remote_build_url")
        val ACTIVE_PROJECT_ID = stringPreferencesKey("active_project_id")
        val ACTIVE_OFFLINE_MODEL = stringPreferencesKey("active_offline_model")
        val OFFLINE_USE_GPU = booleanPreferencesKey("offline_use_gpu")
        val MODEL_TEMPERATURE = stringPreferencesKey("model_temperature")
        val MODEL_MAX_TOKENS = stringPreferencesKey("model_max_tokens")
        val MODEL_TOP_P = stringPreferencesKey("model_top_p")
        val MODEL_STREAMING = booleanPreferencesKey("model_streaming")
        val MODEL_THINKING_EFFORT = stringPreferencesKey("model_thinking_effort")
        val CUSTOM_SYSTEM_PROMPT = stringPreferencesKey("custom_system_prompt")
        val LOOP_GENERATION_ENABLED = booleanPreferencesKey("loop_generation_enabled")
        val LOOP_MAX_ITERATIONS = stringPreferencesKey("loop_max_iterations")
        val CONTINUOUS_PROTECT_EXISTING = booleanPreferencesKey("continuous_protect_existing")
        val CONTINUOUS_REQUIRE_DEP_APPROVAL = booleanPreferencesKey("continuous_require_dep_approval")
        val CONTINUOUS_MAX_CONCURRENCY = stringPreferencesKey("continuous_max_concurrency")
        val CONTINUOUS_MAX_RETRIES = stringPreferencesKey("continuous_max_retries")
        val CONTINUOUS_TOKEN_BUDGET = stringPreferencesKey("continuous_token_budget")
        val DYNAMIC_FRAMEWORK_TEMPLATES = booleanPreferencesKey("dynamic_framework_templates_enabled")

        // Extended LiteRT-LM configuration keys
        val OFFLINE_BACKEND = stringPreferencesKey("offline_backend")
        val OFFLINE_CONTEXT_LENGTH = stringPreferencesKey("offline_context_length")
        val OFFLINE_MAX_OUTPUT_TOKENS = stringPreferencesKey("offline_max_output_tokens")
        val OFFLINE_TOP_K = stringPreferencesKey("offline_top_k")
        val OFFLINE_TOP_P = stringPreferencesKey("offline_top_p")
        val OFFLINE_TEMPERATURE = stringPreferencesKey("offline_temperature")
        val OFFLINE_SEED = stringPreferencesKey("offline_seed")
        val OFFLINE_CPU_THREADS = stringPreferencesKey("offline_cpu_threads")
        val OFFLINE_ACTIVATION_TYPE = stringPreferencesKey("offline_activation_type")
        val OFFLINE_ENABLE_THINKING = booleanPreferencesKey("offline_enable_thinking")
        val OFFLINE_THINKING_BUDGET = stringPreferencesKey("offline_thinking_budget")
        val OFFLINE_PREFILL_PREFACE = booleanPreferencesKey("offline_prefill_preface")
        val OFFLINE_SPECULATIVE_DECODING = booleanPreferencesKey("offline_speculative_decoding")
        val OFFLINE_RESPONSE_FORMAT_JSON = booleanPreferencesKey("offline_response_format_json")
        val OFFLINE_AUTO_UNLOAD_MINUTES = stringPreferencesKey("offline_auto_unload_minutes")
        val OFFLINE_AUTO_LOAD_LAST = booleanPreferencesKey("offline_auto_load_last")
        val OFFLINE_FAST_CODE_MODE = booleanPreferencesKey("offline_fast_code_mode")
        val OFFLINE_STRIP_REASONING = booleanPreferencesKey("offline_strip_reasoning")

        // VCIM-K authoritative engineering settings
        val VCIMK_REASONING = stringPreferencesKey("vcimk_reasoning")
        val VCIMK_AUTONOMY = stringPreferencesKey("vcimk_autonomy")
        val VCIMK_PLANNING = booleanPreferencesKey("vcimk_planning")
        val VCIMK_AUTO_REPAIR = booleanPreferencesKey("vcimk_auto_repair")
        val VCIMK_SELF_REVIEW = booleanPreferencesKey("vcimk_self_review")
        val VCIMK_ARCH_DEPTH = stringPreferencesKey("vcimk_arch_depth")
        val VCIMK_CODE_QUALITY = stringPreferencesKey("vcimk_code_quality")
        val VCIMK_PROVIDER_TIMEOUT_S = stringPreferencesKey("vcimk_provider_timeout_seconds")
        val VCIMK_OFFLINE_WIFI_ONLY = booleanPreferencesKey("vcimk_offline_wifi_only")
        val VCIMK_ANDROID_ARCH = stringPreferencesKey("vcimk_android_arch")
        val VCIMK_ANDROID_MIN_SDK = stringPreferencesKey("vcimk_android_min_sdk")
        val VCIMK_ANDROID_DB = stringPreferencesKey("vcimk_android_db")
        val VCIMK_ANDROID_DI = stringPreferencesKey("vcimk_android_di")
        val VCIMK_ANDROID_NET = stringPreferencesKey("vcimk_android_net")
        val VCIMK_ANDROID_TESTING = stringPreferencesKey("vcimk_android_testing")
        val VCIMK_MAX_AUTO_REPAIRS = stringPreferencesKey("vcimk_max_auto_repairs")
        val VCIMK_STRICT_PRIVACY = booleanPreferencesKey("vcimk_strict_privacy")
        val VCIMK_HTTPS_ONLY = booleanPreferencesKey("vcimk_https_only")
        val VCIMK_SIGNING_ASK = booleanPreferencesKey("vcimk_signing_ask")
        val VCIMK_KNOWLEDGE_INJECTION = booleanPreferencesKey("vcimk_knowledge_injection")
    }

    val settings: Flow<StudioSettings> = context.studioPrefsDataStore.data.map { prefs ->
        val profileName = prefs[Keys.RESOURCE_PROFILE] ?: ResourceProfile.BALANCED.name
        val themeName = prefs[Keys.THEME_PREF] ?: ThemePreference.DARK.name
        val thinkingName = prefs[Keys.MODEL_THINKING_EFFORT] ?: ThinkingEffort.LOW.name
        val offlineUseGpuSaved = prefs[Keys.OFFLINE_USE_GPU] ?: false
        val backendName = prefs[Keys.OFFLINE_BACKEND]
            ?: if (offlineUseGpuSaved) OfflineBackendType.GPU.name else OfflineBackendType.AUTO.name
        val activationName = prefs[Keys.OFFLINE_ACTIVATION_TYPE] ?: OfflineActivationType.AUTO.name
        val parsedBackend = runCatching { OfflineBackendType.valueOf(backendName) }
            .getOrDefault(OfflineBackendType.AUTO)

        val liteRt = LiteRtSettings(
            backend = parsedBackend,
            contextLength = prefs[Keys.OFFLINE_CONTEXT_LENGTH]?.toIntOrNull()?.coerceIn(1024, 32768) ?: 4096,
            maxOutputTokens = prefs[Keys.OFFLINE_MAX_OUTPUT_TOKENS]?.toIntOrNull()?.coerceIn(256, 8192) ?: 2048,
            topK = prefs[Keys.OFFLINE_TOP_K]?.toIntOrNull()?.coerceIn(1, 64) ?: 16,
            topP = prefs[Keys.OFFLINE_TOP_P]?.toFloatOrNull()?.coerceIn(0.1f, 1.0f) ?: 0.90f,
            temperature = prefs[Keys.OFFLINE_TEMPERATURE]?.toFloatOrNull()?.coerceIn(0f, 1.5f) ?: 0.15f,
            seed = prefs[Keys.OFFLINE_SEED]?.toIntOrNull()?.coerceAtLeast(0) ?: 42,
            cpuThreads = prefs[Keys.OFFLINE_CPU_THREADS]?.toIntOrNull()?.coerceIn(0, 12) ?: 0,
            activationType = runCatching { OfflineActivationType.valueOf(activationName) }
                .getOrDefault(OfflineActivationType.AUTO),
            enableThinking = prefs[Keys.OFFLINE_ENABLE_THINKING] ?: false,
            thinkingBudget = prefs[Keys.OFFLINE_THINKING_BUDGET]?.toIntOrNull()?.coerceIn(64, 2048) ?: 256,
            prefillPrefaceOnInit = prefs[Keys.OFFLINE_PREFILL_PREFACE] ?: true,
            speculativeDecoding = prefs[Keys.OFFLINE_SPECULATIVE_DECODING] ?: false,
            responseFormatJson = prefs[Keys.OFFLINE_RESPONSE_FORMAT_JSON] ?: true,
            autoUnloadMinutes = prefs[Keys.OFFLINE_AUTO_UNLOAD_MINUTES]?.toIntOrNull()?.coerceIn(0, 60) ?: 5,
            autoLoadLastModel = prefs[Keys.OFFLINE_AUTO_LOAD_LAST] ?: true,
            fastCodeMode = prefs[Keys.OFFLINE_FAST_CODE_MODE] ?: true,
            stripReasoningTags = prefs[Keys.OFFLINE_STRIP_REASONING] ?: true
        )

        val vcimk = readVcimkSettings(prefs)

        StudioSettings(
            activeProviderId = prefs[Keys.ACTIVE_PROVIDER] ?: AiProviderType.LITERT_OFFLINE.id,
            activeModelId = prefs[Keys.ACTIVE_MODEL] ?: AiProviderType.LITERT_OFFLINE.defaultModel,
            resourceProfile = runCatching { ResourceProfile.valueOf(profileName) }
                .getOrDefault(ResourceProfile.BALANCED),
            themePreference = runCatching { ThemePreference.valueOf(themeName) }
                .getOrDefault(ThemePreference.DARK),
            autoFallbackEnabled = prefs[Keys.AUTO_FALLBACK] ?: true,
            offlineAutoDetect = prefs[Keys.OFFLINE_AUTO_DETECT] ?: true,
            remoteBuildServerUrl = prefs[Keys.REMOTE_BUILD_URL] ?: "",
            activeProjectId = prefs[Keys.ACTIVE_PROJECT_ID],
            activeOfflineModelPath = prefs[Keys.ACTIVE_OFFLINE_MODEL],
            offlineUseGpu = parsedBackend == OfflineBackendType.GPU || offlineUseGpuSaved,
            modelTemperature = prefs[Keys.MODEL_TEMPERATURE]?.toFloatOrNull()?.coerceIn(0f, 2f)
                ?: StudioSettings.DEFAULT_MODEL_TEMPERATURE,
            modelMaxTokens = prefs[Keys.MODEL_MAX_TOKENS]?.toIntOrNull()?.coerceIn(256, 65536)
                ?: StudioSettings.DEFAULT_MODEL_MAX_TOKENS,
            modelTopP = prefs[Keys.MODEL_TOP_P]?.toFloatOrNull()?.coerceIn(0.05f, 1f)
                ?: StudioSettings.DEFAULT_MODEL_TOP_P,
            modelStreamingEnabled = prefs[Keys.MODEL_STREAMING] ?: true,
            modelThinkingEffort = runCatching { ThinkingEffort.valueOf(thinkingName) }
                .getOrDefault(ThinkingEffort.LOW),
            customSystemPrompt = prefs[Keys.CUSTOM_SYSTEM_PROMPT].orEmpty(),
            loopGenerationEnabled = prefs[Keys.LOOP_GENERATION_ENABLED] ?: false,
            loopMaxIterations = prefs[Keys.LOOP_MAX_ITERATIONS]?.toIntOrNull()?.coerceIn(2, 10) ?: 4,
            continuousProtectExisting = prefs[Keys.CONTINUOUS_PROTECT_EXISTING] ?: true,
            continuousRequireDepApproval = prefs[Keys.CONTINUOUS_REQUIRE_DEP_APPROVAL] ?: true,
            continuousMaxConcurrency = prefs[Keys.CONTINUOUS_MAX_CONCURRENCY]?.toIntOrNull()?.coerceIn(1, 4) ?: 3,
            continuousMaxRetries = prefs[Keys.CONTINUOUS_MAX_RETRIES]?.toIntOrNull()?.coerceIn(1, 5) ?: 3,
            continuousTokenBudget = prefs[Keys.CONTINUOUS_TOKEN_BUDGET]?.toLongOrNull()?.coerceIn(10_000L, 500_000L) ?: 120_000L,
            dynamicFrameworkTemplatesEnabled = prefs[Keys.DYNAMIC_FRAMEWORK_TEMPLATES] ?: true,
            liteRtSettings = liteRt,
            vcimkSettings = vcimk
        )
    }

    suspend fun setActiveProvider(provider: AiProviderType, model: String = provider.defaultModel) {
        context.studioPrefsDataStore.edit {
            it[Keys.ACTIVE_PROVIDER] = provider.id
            it[Keys.ACTIVE_MODEL] = model
        }
    }

    suspend fun setResourceProfile(profile: ResourceProfile) {
        context.studioPrefsDataStore.edit { it[Keys.RESOURCE_PROFILE] = profile.name }
    }

    suspend fun setThemePreference(theme: ThemePreference) {
        context.studioPrefsDataStore.edit { it[Keys.THEME_PREF] = theme.name }
    }

    suspend fun setAutoFallback(enabled: Boolean) {
        context.studioPrefsDataStore.edit { it[Keys.AUTO_FALLBACK] = enabled }
    }

    suspend fun setOfflineAutoDetect(enabled: Boolean) {
        context.studioPrefsDataStore.edit { it[Keys.OFFLINE_AUTO_DETECT] = enabled }
    }

    suspend fun setRemoteBuildServerUrl(url: String) {
        context.studioPrefsDataStore.edit { it[Keys.REMOTE_BUILD_URL] = url.trim() }
    }

    suspend fun setActiveProjectId(projectId: String?) {
        context.studioPrefsDataStore.edit {
            if (projectId == null) it.remove(Keys.ACTIVE_PROJECT_ID)
            else it[Keys.ACTIVE_PROJECT_ID] = projectId
        }
    }

    suspend fun setActiveOfflineModel(path: String?) {
        context.studioPrefsDataStore.edit {
            if (path == null) it.remove(Keys.ACTIVE_OFFLINE_MODEL)
            else it[Keys.ACTIVE_OFFLINE_MODEL] = path
        }
    }

    suspend fun setOfflineUseGpu(useGpu: Boolean) {
        context.studioPrefsDataStore.edit {
            it[Keys.OFFLINE_USE_GPU] = useGpu
            it[Keys.OFFLINE_BACKEND] = if (useGpu) OfflineBackendType.GPU.name else OfflineBackendType.CPU.name
        }
    }

    suspend fun saveLiteRtSettings(config: LiteRtSettings) {
        context.studioPrefsDataStore.edit {
            it[Keys.OFFLINE_BACKEND] = config.backend.name
            it[Keys.OFFLINE_USE_GPU] = config.backend == OfflineBackendType.GPU
            it[Keys.OFFLINE_CONTEXT_LENGTH] = config.contextLength.coerceIn(1024, 32768).toString()
            it[Keys.OFFLINE_MAX_OUTPUT_TOKENS] = config.maxOutputTokens.coerceIn(256, 8192).toString()
            it[Keys.OFFLINE_TOP_K] = config.topK.coerceIn(1, 64).toString()
            it[Keys.OFFLINE_TOP_P] = config.topP.coerceIn(0.1f, 1.0f).toString()
            it[Keys.OFFLINE_TEMPERATURE] = config.temperature.coerceIn(0f, 1.5f).toString()
            it[Keys.OFFLINE_SEED] = config.seed.coerceAtLeast(0).toString()
            it[Keys.OFFLINE_CPU_THREADS] = config.cpuThreads.coerceIn(0, 12).toString()
            it[Keys.OFFLINE_ACTIVATION_TYPE] = config.activationType.name
            it[Keys.OFFLINE_ENABLE_THINKING] = config.enableThinking
            it[Keys.OFFLINE_THINKING_BUDGET] = config.thinkingBudget.coerceIn(64, 2048).toString()
            it[Keys.OFFLINE_PREFILL_PREFACE] = config.prefillPrefaceOnInit
            it[Keys.OFFLINE_SPECULATIVE_DECODING] = config.speculativeDecoding
            it[Keys.OFFLINE_RESPONSE_FORMAT_JSON] = config.responseFormatJson
            it[Keys.OFFLINE_AUTO_UNLOAD_MINUTES] = config.autoUnloadMinutes.coerceIn(0, 60).toString()
            it[Keys.OFFLINE_AUTO_LOAD_LAST] = config.autoLoadLastModel
            it[Keys.OFFLINE_FAST_CODE_MODE] = config.fastCodeMode
            it[Keys.OFFLINE_STRIP_REASONING] = config.stripReasoningTags
        }
    }

    suspend fun resetLiteRtSettings() {
        saveLiteRtSettings(LiteRtSettings.BEST_AGENT_CODING)
    }

    suspend fun saveModelConfiguration(
        temperature: Float,
        maxTokens: Int,
        topP: Float,
        streamingEnabled: Boolean,
        thinkingEffort: ThinkingEffort,
        customSystemPrompt: String
    ) {
        context.studioPrefsDataStore.edit {
            it[Keys.MODEL_TEMPERATURE] = temperature.coerceIn(0f, 2f).toString()
            it[Keys.MODEL_MAX_TOKENS] = maxTokens.coerceIn(256, 65536).toString()
            it[Keys.MODEL_TOP_P] = topP.coerceIn(0.05f, 1f).toString()
            it[Keys.MODEL_STREAMING] = streamingEnabled
            it[Keys.MODEL_THINKING_EFFORT] = thinkingEffort.name
            it[Keys.CUSTOM_SYSTEM_PROMPT] = customSystemPrompt.trim()
        }
    }

    suspend fun resetModelConfiguration() {
        context.studioPrefsDataStore.edit {
            it.remove(Keys.MODEL_TEMPERATURE)
            it.remove(Keys.MODEL_MAX_TOKENS)
            it.remove(Keys.MODEL_TOP_P)
            it.remove(Keys.MODEL_STREAMING)
            it.remove(Keys.MODEL_THINKING_EFFORT)
            it.remove(Keys.CUSTOM_SYSTEM_PROMPT)
        }
    }

    suspend fun setLoopGenerationEnabled(enabled: Boolean) {
        context.studioPrefsDataStore.edit { it[Keys.LOOP_GENERATION_ENABLED] = enabled }
    }

    suspend fun setLoopMaxIterations(maxIterations: Int) {
        context.studioPrefsDataStore.edit {
            it[Keys.LOOP_MAX_ITERATIONS] = maxIterations.coerceIn(2, 10).toString()
        }
    }

    suspend fun saveContinuousConfig(
        protectExisting: Boolean,
        requireDepApproval: Boolean,
        maxConcurrency: Int,
        maxRetries: Int,
        tokenBudget: Long
    ) {
        context.studioPrefsDataStore.edit {
            it[Keys.CONTINUOUS_PROTECT_EXISTING] = protectExisting
            it[Keys.CONTINUOUS_REQUIRE_DEP_APPROVAL] = requireDepApproval
            it[Keys.CONTINUOUS_MAX_CONCURRENCY] = maxConcurrency.coerceIn(1, 4).toString()
            it[Keys.CONTINUOUS_MAX_RETRIES] = maxRetries.coerceIn(1, 5).toString()
            it[Keys.CONTINUOUS_TOKEN_BUDGET] = tokenBudget.coerceIn(10_000L, 500_000L).toString()
        }
    }

    suspend fun setDynamicFrameworkTemplatesEnabled(enabled: Boolean) {
        context.studioPrefsDataStore.edit { it[Keys.DYNAMIC_FRAMEWORK_TEMPLATES] = enabled }
    }

    private fun readVcimkSettings(prefs: Preferences): VcimkSettings = VcimkSettings(
        reasoningLevel = runCatching {
            ThinkingEffort.valueOf(prefs[Keys.VCIMK_REASONING] ?: ThinkingEffort.HIGH.name)
        }.getOrDefault(ThinkingEffort.HIGH),
        autonomyMode = prefs[Keys.VCIMK_AUTONOMY] ?: "BALANCED",
        planningEnabled = prefs[Keys.VCIMK_PLANNING] ?: true,
        autoRepairEnabled = prefs[Keys.VCIMK_AUTO_REPAIR] ?: true,
        selfReviewEnabled = prefs[Keys.VCIMK_SELF_REVIEW] ?: true,
        architectureDepth = prefs[Keys.VCIMK_ARCH_DEPTH] ?: "DEEP",
        codeQualityTarget = prefs[Keys.VCIMK_CODE_QUALITY] ?: "PROFESSIONAL",
        providerTimeoutSeconds = prefs[Keys.VCIMK_PROVIDER_TIMEOUT_S]?.toIntOrNull()?.coerceIn(15, 300) ?: 120,
        offlineDownloadWifiOnly = prefs[Keys.VCIMK_OFFLINE_WIFI_ONLY] ?: true,
        androidArchitecture = prefs[Keys.VCIMK_ANDROID_ARCH] ?: "CLEAN_ARCHITECTURE",
        androidMinSdk = prefs[Keys.VCIMK_ANDROID_MIN_SDK]?.toIntOrNull()?.coerceIn(24, 36) ?: 26,
        androidDatabase = prefs[Keys.VCIMK_ANDROID_DB] ?: "ROOM",
        androidDi = prefs[Keys.VCIMK_ANDROID_DI] ?: "HILT",
        androidNetworking = prefs[Keys.VCIMK_ANDROID_NET] ?: "RETROFIT_OKHTTP",
        androidTestingDepth = prefs[Keys.VCIMK_ANDROID_TESTING] ?: "COMPREHENSIVE",
        maxAutoRepairs = prefs[Keys.VCIMK_MAX_AUTO_REPAIRS]?.toIntOrNull()?.coerceIn(1, 5) ?: 5,
        strictPrivacy = prefs[Keys.VCIMK_STRICT_PRIVACY] ?: true,
        httpsOnlyPolicy = prefs[Keys.VCIMK_HTTPS_ONLY] ?: true,
        signingAskWhenReleasing = prefs[Keys.VCIMK_SIGNING_ASK] ?: true,
        knowledgeInjectionEnabled = prefs[Keys.VCIMK_KNOWLEDGE_INJECTION] ?: true
    )

    suspend fun saveVcimkSettings(config: VcimkSettings) {
        updateVcimkSettings { config }
    }

    suspend fun updateVcimkSettings(transform: (VcimkSettings) -> VcimkSettings) {
        context.studioPrefsDataStore.edit {
            val prev = readVcimkSettings(it)
            val config = transform(prev)
            it[Keys.VCIMK_REASONING] = config.reasoningLevel.name
            if (config.reasoningLevel != prev.reasoningLevel) {
                it[Keys.MODEL_THINKING_EFFORT] = config.reasoningLevel.name
            }
            it[Keys.VCIMK_AUTONOMY] = config.autonomyMode
            it[Keys.VCIMK_PLANNING] = config.planningEnabled
            it[Keys.VCIMK_AUTO_REPAIR] = config.autoRepairEnabled
            it[Keys.VCIMK_SELF_REVIEW] = config.selfReviewEnabled
            it[Keys.VCIMK_ARCH_DEPTH] = config.architectureDepth
            it[Keys.VCIMK_CODE_QUALITY] = config.codeQualityTarget
            it[Keys.VCIMK_PROVIDER_TIMEOUT_S] = config.providerTimeoutSeconds.coerceIn(15, 300).toString()
            it[Keys.VCIMK_OFFLINE_WIFI_ONLY] = config.offlineDownloadWifiOnly
            it[Keys.VCIMK_ANDROID_ARCH] = config.androidArchitecture
            it[Keys.VCIMK_ANDROID_MIN_SDK] = config.androidMinSdk.coerceIn(24, 36).toString()
            it[Keys.VCIMK_ANDROID_DB] = config.androidDatabase
            it[Keys.VCIMK_ANDROID_DI] = config.androidDi
            it[Keys.VCIMK_ANDROID_NET] = config.androidNetworking
            it[Keys.VCIMK_ANDROID_TESTING] = config.androidTestingDepth
            it[Keys.VCIMK_MAX_AUTO_REPAIRS] = config.maxAutoRepairs.coerceIn(1, 5).toString()
            it[Keys.VCIMK_STRICT_PRIVACY] = config.strictPrivacy
            it[Keys.VCIMK_HTTPS_ONLY] = true // enforced HTTPS-only security policy
            it[Keys.VCIMK_SIGNING_ASK] = true // enforced explicit signing approval policy
            it[Keys.VCIMK_KNOWLEDGE_INJECTION] = config.knowledgeInjectionEnabled
        }
    }

    /**
     * Atomically applies the authoritative VCIM-K default profile across StudioSettings,
     * LiteRT-LM settings, Continuous Engine limits, and VcimkSettings, then reads values back
     * from DataStore to verify persistence.
     */
    suspend fun applyVcimkDefaultProfile(): Pair<VcimkSettings, Boolean> {
        val target = VcimkSettings.DEFAULT_PROFILE
        context.studioPrefsDataStore.edit {
            it[Keys.MODEL_THINKING_EFFORT] = target.reasoningLevel.name
            it[Keys.MODEL_TEMPERATURE] = "0.3"
            it[Keys.MODEL_STREAMING] = true
            it[Keys.AUTO_FALLBACK] = true
            it[Keys.RESOURCE_PROFILE] = ResourceProfile.BALANCED.name
            it[Keys.THEME_PREF] = ThemePreference.SYSTEM.name
            it[Keys.CONTINUOUS_PROTECT_EXISTING] = true
            it[Keys.CONTINUOUS_REQUIRE_DEP_APPROVAL] = true
            it[Keys.CONTINUOUS_MAX_RETRIES] = target.maxAutoRepairs.toString()
            it[Keys.OFFLINE_BACKEND] = OfflineBackendType.AUTO.name
            it[Keys.OFFLINE_ACTIVATION_TYPE] = OfflineActivationType.AUTO.name
            it[Keys.OFFLINE_CPU_THREADS] = "0"
            it[Keys.VCIMK_REASONING] = target.reasoningLevel.name
            it[Keys.VCIMK_AUTONOMY] = target.autonomyMode
            it[Keys.VCIMK_PLANNING] = target.planningEnabled
            it[Keys.VCIMK_AUTO_REPAIR] = target.autoRepairEnabled
            it[Keys.VCIMK_SELF_REVIEW] = target.selfReviewEnabled
            it[Keys.VCIMK_ARCH_DEPTH] = target.architectureDepth
            it[Keys.VCIMK_CODE_QUALITY] = target.codeQualityTarget
            it[Keys.VCIMK_PROVIDER_TIMEOUT_S] = target.providerTimeoutSeconds.toString()
            it[Keys.VCIMK_OFFLINE_WIFI_ONLY] = target.offlineDownloadWifiOnly
            it[Keys.VCIMK_ANDROID_ARCH] = target.androidArchitecture
            it[Keys.VCIMK_ANDROID_MIN_SDK] = target.androidMinSdk.toString()
            it[Keys.VCIMK_ANDROID_DB] = target.androidDatabase
            it[Keys.VCIMK_ANDROID_DI] = target.androidDi
            it[Keys.VCIMK_ANDROID_NET] = target.androidNetworking
            it[Keys.VCIMK_ANDROID_TESTING] = target.androidTestingDepth
            it[Keys.VCIMK_MAX_AUTO_REPAIRS] = target.maxAutoRepairs.toString()
            it[Keys.VCIMK_STRICT_PRIVACY] = target.strictPrivacy
            it[Keys.VCIMK_HTTPS_ONLY] = true
            it[Keys.VCIMK_SIGNING_ASK] = true
            it[Keys.VCIMK_KNOWLEDGE_INJECTION] = target.knowledgeInjectionEnabled
        }
        val readBack = settings.first()
        val verified = readBack.vcimkSettings == target &&
            readBack.modelThinkingEffort == ThinkingEffort.HIGH &&
            readBack.modelTemperature == 0.3f &&
            readBack.themePreference == ThemePreference.SYSTEM &&
            readBack.continuousMaxRetries == target.maxAutoRepairs
        return readBack.vcimkSettings to verified
    }

    /**
     * Exports non-secret VCIM-K configuration values as a pretty-printed JSON backup.
     * API keys and Keystore secrets are intentionally excluded.
     */
    suspend fun exportVcimkConfigJson(): String {
        val vcimk = settings.first().vcimkSettings
        val obj = buildJsonObject {
            put("schemaVersion", 1)
            put("reasoningLevel", vcimk.reasoningLevel.name)
            put("autonomyMode", vcimk.autonomyMode)
            put("planningEnabled", vcimk.planningEnabled)
            put("autoRepairEnabled", vcimk.autoRepairEnabled)
            put("selfReviewEnabled", vcimk.selfReviewEnabled)
            put("architectureDepth", vcimk.architectureDepth)
            put("codeQualityTarget", vcimk.codeQualityTarget)
            put("providerTimeoutSeconds", vcimk.providerTimeoutSeconds)
            put("offlineDownloadWifiOnly", vcimk.offlineDownloadWifiOnly)
            put("androidArchitecture", vcimk.androidArchitecture)
            put("androidMinSdk", vcimk.androidMinSdk)
            put("androidDatabase", vcimk.androidDatabase)
            put("androidDi", vcimk.androidDi)
            put("androidNetworking", vcimk.androidNetworking)
            put("androidTestingDepth", vcimk.androidTestingDepth)
            put("maxAutoRepairs", vcimk.maxAutoRepairs)
            put("strictPrivacy", vcimk.strictPrivacy)
            put("httpsOnlyPolicy", true)
            put("signingAskWhenReleasing", true)
            put("knowledgeInjectionEnabled", vcimk.knowledgeInjectionEnabled)
        }
        return vcimkJson.encodeToString(JsonObject.serializer(), obj)
    }

    /**
     * Validates and atomically imports a VCIM-K JSON backup into DataStore, then reads back
     * to verify persistence. Rejects malformed JSON or out-of-range/unsupported values without
     * mutating existing settings, and preserves mandatory HTTPS-only and signing-approval policies.
     */
    suspend fun importVcimkConfigJson(rawJson: String): Pair<Boolean, String> {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) {
            return false to "Paste a VCIM-K JSON backup before importing."
        }
        val parsed = runCatching {
            vcimkJson.parseToJsonElement(trimmed) as? JsonObject
        }.getOrNull() ?: return false to "Invalid JSON object: expected a VCIM-K config JSON backup."

        val errors = mutableListOf<String>()
        val enforcedNotes = mutableListOf<String>()
        val allowedArch = setOf("CLEAN_ARCHITECTURE", "MVVM")
        val allowedDb = setOf("ROOM", "DATASTORE")
        val allowedDi = setOf("HILT", "MANUAL_CONTAINER")
        val allowedNet = setOf("RETROFIT_OKHTTP", "KTOR")

        val current = settings.first().vcimkSettings
        var next = current

        parsed["reasoningLevel"]?.jsonPrimitive?.contentOrNull?.let { raw ->
            val parsedEffort = runCatching { ThinkingEffort.valueOf(raw.uppercase()) }.getOrNull()
            if (parsedEffort == null) errors.add("Unknown reasoningLevel '$raw'")
            else next = next.copy(reasoningLevel = parsedEffort)
        }
        parsed["providerTimeoutSeconds"]?.jsonPrimitive?.intOrNull?.let { v ->
            if (v !in 15..300) errors.add("providerTimeoutSeconds must be 15..300 (got $v)")
            else next = next.copy(providerTimeoutSeconds = v)
        }
        parsed["androidMinSdk"]?.jsonPrimitive?.intOrNull?.let { v ->
            if (v !in 24..36) errors.add("androidMinSdk must be 24..36 (got $v)")
            else next = next.copy(androidMinSdk = v)
        }
        parsed["maxAutoRepairs"]?.jsonPrimitive?.intOrNull?.let { v ->
            if (v !in 1..5) errors.add("maxAutoRepairs must be 1..5 (got $v)")
            else next = next.copy(maxAutoRepairs = v)
        }
        parsed["androidArchitecture"]?.jsonPrimitive?.contentOrNull?.uppercase()?.let { v ->
            if (v !in allowedArch) errors.add("Unsupported androidArchitecture '$v'")
            else next = next.copy(androidArchitecture = v)
        }
        parsed["androidDatabase"]?.jsonPrimitive?.contentOrNull?.uppercase()?.let { v ->
            if (v !in allowedDb) errors.add("Unsupported androidDatabase '$v'")
            else next = next.copy(androidDatabase = v)
        }
        parsed["androidDi"]?.jsonPrimitive?.contentOrNull?.uppercase()?.let { v ->
            if (v !in allowedDi) errors.add("Unsupported androidDi '$v'")
            else next = next.copy(androidDi = v)
        }
        parsed["androidNetworking"]?.jsonPrimitive?.contentOrNull?.uppercase()?.let { v ->
            if (v !in allowedNet) errors.add("Unsupported androidNetworking '$v'")
            else next = next.copy(androidNetworking = v)
        }
        parsed["planningEnabled"]?.jsonPrimitive?.booleanOrNull?.let { next = next.copy(planningEnabled = it) }
        parsed["autoRepairEnabled"]?.jsonPrimitive?.booleanOrNull?.let { next = next.copy(autoRepairEnabled = it) }
        parsed["selfReviewEnabled"]?.jsonPrimitive?.booleanOrNull?.let { next = next.copy(selfReviewEnabled = it) }
        parsed["offlineDownloadWifiOnly"]?.jsonPrimitive?.booleanOrNull?.let { next = next.copy(offlineDownloadWifiOnly = it) }
        parsed["strictPrivacy"]?.jsonPrimitive?.booleanOrNull?.let { next = next.copy(strictPrivacy = it) }
        parsed["knowledgeInjectionEnabled"]?.jsonPrimitive?.booleanOrNull?.let { next = next.copy(knowledgeInjectionEnabled = it) }
        parsed["autonomyMode"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let {
            next = next.copy(autonomyMode = it.uppercase())
        }
        parsed["architectureDepth"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let {
            next = next.copy(architectureDepth = it.uppercase())
        }
        parsed["codeQualityTarget"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let {
            next = next.copy(codeQualityTarget = it.uppercase())
        }
        parsed["androidTestingDepth"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let {
            next = next.copy(androidTestingDepth = it.uppercase())
        }
        if (parsed["httpsOnlyPolicy"]?.jsonPrimitive?.booleanOrNull == false) {
            enforcedNotes.add("httpsOnlyPolicy kept true")
        }
        if (parsed["signingAskWhenReleasing"]?.jsonPrimitive?.booleanOrNull == false) {
            enforcedNotes.add("signingAskWhenReleasing kept true")
        }
        next = next.copy(httpsOnlyPolicy = true, signingAskWhenReleasing = true)

        if (errors.isNotEmpty()) {
            return false to "Import rejected: ${errors.joinToString("; ")}"
        }

        updateVcimkSettings { next }
        val readBack = settings.first().vcimkSettings
        val verified = readBack == next
        if (!verified) {
            return false to "Import applied, but DataStore read-back verification failed."
        }
        val note = if (enforcedNotes.isNotEmpty()) " (${enforcedNotes.joinToString(", ")})" else ""
        return true to "VCIM-K JSON imported & verified via DataStore read-back$note."
    }

    private companion object {
        val vcimkJson = Json {
            prettyPrint = true
            ignoreUnknownKeys = true
        }
    }
}
