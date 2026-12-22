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

data class StudioSettings(
    val activeProviderId: String = AiProviderType.FIREBASE_GEMINI.id,
    val activeModelId: String = AiProviderType.FIREBASE_GEMINI.defaultModel,
    val resourceProfile: ResourceProfile = ResourceProfile.BALANCED,
    val themePreference: ThemePreference = ThemePreference.DARK,
    val autoFallbackEnabled: Boolean = true,
    val offlineAutoDetect: Boolean = true,
    val remoteBuildServerUrl: String = "",
    val activeProjectId: String? = null,
    val activeOfflineModelPath: String? = null,
    val offlineUseGpu: Boolean = false,
    val modelTemperature: Float = 0.4f,
    val modelMaxTokens: Int = 4096,
    val modelTopP: Float = 0.95f,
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
    val dynamicFrameworkTemplatesEnabled: Boolean = true
)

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
    }

    val settings: Flow<StudioSettings> = context.studioPrefsDataStore.data.map { prefs ->
        val profileName = prefs[Keys.RESOURCE_PROFILE] ?: ResourceProfile.BALANCED.name
        val themeName = prefs[Keys.THEME_PREF] ?: ThemePreference.DARK.name
        val thinkingName = prefs[Keys.MODEL_THINKING_EFFORT] ?: ThinkingEffort.LOW.name
        StudioSettings(
            activeProviderId = prefs[Keys.ACTIVE_PROVIDER] ?: AiProviderType.FIREBASE_GEMINI.id,
            activeModelId = prefs[Keys.ACTIVE_MODEL] ?: AiProviderType.FIREBASE_GEMINI.defaultModel,
            resourceProfile = runCatching { ResourceProfile.valueOf(profileName) }
                .getOrDefault(ResourceProfile.BALANCED),
            themePreference = runCatching { ThemePreference.valueOf(themeName) }
                .getOrDefault(ThemePreference.DARK),
            autoFallbackEnabled = prefs[Keys.AUTO_FALLBACK] ?: true,
            offlineAutoDetect = prefs[Keys.OFFLINE_AUTO_DETECT] ?: true,
            remoteBuildServerUrl = prefs[Keys.REMOTE_BUILD_URL] ?: "",
            activeProjectId = prefs[Keys.ACTIVE_PROJECT_ID],
            activeOfflineModelPath = prefs[Keys.ACTIVE_OFFLINE_MODEL],
            offlineUseGpu = prefs[Keys.OFFLINE_USE_GPU] ?: false,
            modelTemperature = prefs[Keys.MODEL_TEMPERATURE]?.toFloatOrNull()?.coerceIn(0f, 2f) ?: 0.4f,
            modelMaxTokens = prefs[Keys.MODEL_MAX_TOKENS]?.toIntOrNull()?.coerceIn(256, 65536) ?: 4096,
            modelTopP = prefs[Keys.MODEL_TOP_P]?.toFloatOrNull()?.coerceIn(0.05f, 1f) ?: 0.95f,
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
            dynamicFrameworkTemplatesEnabled = prefs[Keys.DYNAMIC_FRAMEWORK_TEMPLATES] ?: true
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
        context.studioPrefsDataStore.edit { it[Keys.OFFLINE_USE_GPU] = useGpu }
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
