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
import kotlinx.coroutines.flow.map

private val Context.studioPrefsDataStore: DataStore<Preferences> by preferencesDataStore(name = "studio_settings")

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
    val liteRtSettings: LiteRtSettings = LiteRtSettings.BEST_AGENT_CODING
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
            liteRtSettings = liteRt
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
}
