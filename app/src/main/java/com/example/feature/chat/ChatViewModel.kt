package com.example.feature.chat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.graphics.scale
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.core.agent.AutonomousBuilderEngine
import com.example.core.agent.ImprovementSummaryBuilder
import com.example.core.agent.continuous.ApprovalPolicyConfig
import com.example.core.agent.continuous.ContinuousGenerationCore
import com.example.core.agent.continuous.ContinuousGenerationSession
import com.example.core.agent.continuous.ExecutionLimitsConfig
import com.example.core.agent.continuous.ExecutionState
import com.example.core.agent.continuous.GenerationProgressMapper
import com.example.core.agent.continuous.GenerationStreamEvent
import com.example.core.ai.AiChatTurn
import com.example.core.ai.AiRequest
import com.example.core.ai.AiStreamEvent
import com.example.core.ai.UnifiedAiEngine
import com.example.core.ai.offline.InstalledOfflineModel
import com.example.core.ai.offline.OfflineEngineState
import com.example.core.ai.offline.OfflineModelPreset
import com.example.core.common.AiProviderType
import com.example.core.common.BuildProgressState
import com.example.core.common.DeviceHardwareStatus
import com.example.core.common.FrameworkType
import com.example.core.common.GenerationStatus
import com.example.core.common.HardwareMonitor
import com.example.core.common.SettingsPreferences
import com.example.core.common.StudioSettings
import com.example.core.database.ChatMessageEntity
import com.example.core.database.ConversationSummary
import com.example.core.database.GitCommitEntity
import com.example.core.database.ProjectEntity
import com.example.core.database.StudioRepository
import com.example.core.security.KeystoreVault
import com.valdevra.sdk.Valdevra
import com.valdevra.sdk.core.ValdevraResult
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

const val AUTO_BUILDER_CONTEXT_KEY = "__auto_builder__"

data class PendingAttachment(
    val id: String = UUID.randomUUID().toString(),
    val displayName: String,
    val isImage: Boolean,
    val textSnippet: String? = null,
    val bitmap: Bitmap? = null
)

enum class ChatInteractionMode(val label: String, val shortHint: String) {
    PROJECT("Work in Project", "Builds & edits project files"),
    CHAT_ONLY("Just Chat", "Talk, plan & ask without changing files")
}

data class ChatUiState(
    val conversationId: String = "conv_auto_default",
    val contextProjectId: String? = null,
    val inputText: String = "",
    val attachments: List<PendingAttachment> = emptyList(),
    val interactionMode: ChatInteractionMode = ChatInteractionMode.PROJECT,
    val forceNewBuild: Boolean = false,
    val preferredFramework: FrameworkType? = null,
    val continuousEngineMode: Boolean = false,
    val isStreaming: Boolean = false,
    val streamingReplyText: String = "",
    val generationProgressPercent: Int = 0,
    val generationTokens: Int = 0,
    val errorBanner: String? = null,
    val lastUserPrompt: String? = null
)

private data class ConvStreamState(
    val isStreaming: Boolean = false,
    val streamingReplyText: String = "",
    val generationProgressPercent: Int = 0,
    val generationTokens: Int = 0,
    val errorBanner: String? = null,
    val lastUserPrompt: String? = null,
    val activeBuildSessionKey: String? = null,
    val job: Job? = null
)

private data class BoxedProjectSync(val projectId: String?)

class ChatViewModel(
    private val appContext: Context,
    private val repository: StudioRepository,
    private val settingsPrefs: SettingsPreferences,
    private val hardwareMonitor: HardwareMonitor,
    private val aiEngine: UnifiedAiEngine,
    private val builderEngine: AutonomousBuilderEngine,
    private val continuousCore: ContinuousGenerationCore? = null,
    private val vault: KeystoreVault? = null,
    private val valdevra: Valdevra? = null
) : ViewModel() {

    private val initialAutoConvId = "conv_auto_${UUID.randomUUID().toString().take(8)}"

    private val activeConvByContext = mutableMapOf<String, String>(
        AUTO_BUILDER_CONTEXT_KEY to initialAutoConvId
    )
    private val draftsByContext = mutableMapOf<String, Pair<String, List<PendingAttachment>>>()
    private val convertedAutoConvIds = mutableSetOf<String>()

    private val _streamStates = MutableStateFlow<Map<String, ConvStreamState>>(emptyMap())
    private val _uiState = MutableStateFlow(ChatUiState(conversationId = initialAutoConvId))
    val uiState: StateFlow<ChatUiState> = _uiState.asStateFlow()

    private val _androidIdeas = MutableStateFlow(AndroidAppIdeaCatalog.initialBatch)
    val androidIdeas: StateFlow<List<AndroidAppIdea>> = _androidIdeas.asStateFlow()

    private val _isLoadingMoreIdeas = MutableStateFlow(false)
    val isLoadingMoreIdeas: StateFlow<Boolean> = _isLoadingMoreIdeas.asStateFlow()

    @Volatile
    private var ideasBatchCounter: Int = 1

    @Volatile
    private var pendingProjectSync: BoxedProjectSync? = null

    private var knownProjectIds: Set<String> = emptySet()

    val settings: StateFlow<StudioSettings> = settingsPrefs.settings.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        StudioSettings()
    )

    val isOnline: StateFlow<Boolean> = hardwareMonitor.isOnline
    val offlineState: StateFlow<OfflineEngineState> = aiEngine.offlineEngine.state

    val activeProjects: StateFlow<List<ProjectEntity>> = repository.activeProjects.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        emptyList()
    )

    val conversationSummaries: StateFlow<List<ConversationSummary>> =
        repository.conversationSummaries.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            emptyList()
        )

    val liveProgress: StateFlow<BuildProgressState> = combine(
        builderEngine.sessionsProgress,
        _uiState,
        _streamStates
    ) { sessionsMap, ui, streams ->
        val stream = streams[ui.conversationId]
        val sessionKey = stream?.activeBuildSessionKey
            ?: ui.contextProjectId
            ?: ui.conversationId
        val candidate = sessionsMap[sessionKey]
            ?: sessionsMap[ui.conversationId]
            ?: BuildProgressState()
        val expectedPid = ui.contextProjectId
        when {
            expectedPid != null && candidate.projectId.isNotBlank() && candidate.projectId != expectedPid ->
                BuildProgressState()
            expectedPid == null && candidate.projectId.isNotBlank() && sessionKey != ui.conversationId ->
                BuildProgressState()
            else -> candidate
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, BuildProgressState())

    val activeBuildsByProject: StateFlow<Map<String, BuildProgressState>> = builderEngine.sessionsProgress
        .map { all ->
            all.values
                .filter {
                    it.sessionId.isNotBlank() &&
                        (it.status == GenerationStatus.RUNNING || it.status == GenerationStatus.PAUSED)
                }
                .associateBy { it.projectId.ifBlank { it.sessionId } }
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    @OptIn(ExperimentalCoroutinesApi::class)
    val messages: StateFlow<List<ChatMessageEntity>> = _uiState
        .map { it.conversationId }
        .distinctUntilChanged()
        .flatMapLatest { convId -> repository.observeMessages(convId) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    @OptIn(ExperimentalCoroutinesApi::class)
    val restorePoints: StateFlow<List<GitCommitEntity>> = combine(
        _uiState.map { it.contextProjectId }.distinctUntilChanged(),
        settings.map { it.activeProjectId }.distinctUntilChanged()
    ) { ctxPid, settingsPid -> ctxPid ?: settingsPid }
        .distinctUntilChanged()
        .flatMapLatest { pid ->
            if (pid.isNullOrBlank()) flowOf(emptyList())
            else repository.observeGitCommits(pid)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _statusNotice = MutableStateFlow<String?>(null)
    val statusNotice: StateFlow<String?> = _statusNotice.asStateFlow()

    val configuredProviderIds: StateFlow<Set<String>> =
        (vault?.observeConfiguredProviders() ?: flowOf(emptySet()))
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    private val _wizardState = MutableStateFlow(ChatWizardState())
    val wizardState: StateFlow<ChatWizardState> = _wizardState.asStateFlow()

    val offlinePresets: List<OfflineModelPreset>
        get() = aiEngine.offlineEngine.recommendedPresets

    fun hardwareSnapshot(): DeviceHardwareStatus = hardwareMonitor.snapshot()

    fun recommendedOfflinePreset(): OfflineModelPreset =
        aiEngine.offlineEngine.recommendedPresetForDevice(hardwareMonitor.snapshot().totalRamMb)

    fun consumeStatusNotice() {
        _statusNotice.value = null
    }

    fun openSetupWizard(
        step: ChatWizardStep = ChatWizardStep.OVERVIEW,
        pendingPrompt: String? = null,
        friendlyNote: String? = null
    ) {
        aiEngine.offlineEngine.refreshInstalledModels()
        val seedPrompt = pendingPrompt ?: _wizardState.value.pendingPrompt
        val suggestedName = seedPrompt?.let { ChatSetupWizardHelper.extractSuggestedAppName(it) }.orEmpty()
        _wizardState.update { current ->
            current.copy(
                isVisible = true,
                step = step,
                pendingPrompt = seedPrompt,
                friendlyNote = friendlyNote,
                inlineStatus = null,
                planAnswers = if (current.planAnswers.appName.isBlank() && suggestedName.isNotBlank()) {
                    current.planAnswers.copy(appName = suggestedName)
                } else current.planAnswers
            )
        }
    }

    fun openProjectPlanWizard(seedPrompt: String = _uiState.value.inputText) {
        val trimmed = seedPrompt.trim()
        val suggestedName = ChatSetupWizardHelper.extractSuggestedAppName(trimmed)
        _wizardState.update { current ->
            current.copy(
                isVisible = true,
                step = ChatWizardStep.PROJECT_PLAN,
                pendingPrompt = trimmed.ifBlank { current.pendingPrompt },
                friendlyNote = "Answer a few quick choices and I'll generate a tailored native Android app.",
                inlineStatus = null,
                planAnswers = current.planAnswers.copy(appName = suggestedName)
            )
        }
    }

    fun dismissSetupWizard() {
        _wizardState.update { it.copy(isVisible = false, apiKeyInput = "", inlineStatus = null) }
    }

    fun selectWizardStep(step: ChatWizardStep) {
        if (step == ChatWizardStep.OFFLINE_MODEL) {
            aiEngine.offlineEngine.refreshInstalledModels()
        }
        _wizardState.update { it.copy(step = step, inlineStatus = null) }
    }

    fun selectWizardProvider(provider: AiProviderType) {
        _wizardState.update {
            it.copy(
                selectedProvider = provider,
                selectedModelId = provider.defaultModel,
                apiKeyInput = "",
                inlineStatus = null
            )
        }
    }

    fun updateWizardApiKey(value: String) {
        _wizardState.update { it.copy(apiKeyInput = value, inlineStatus = null) }
    }

    fun updateWizardPlan(plan: ProjectPlanAnswers) {
        _wizardState.update { it.copy(planAnswers = plan) }
    }

    fun testWizardApiKey() {
        val snap = _wizardState.value
        val provider = snap.selectedProvider
        val keyOverride = snap.apiKeyInput.trim().takeIf { it.isNotBlank() }
        viewModelScope.launch {
            _wizardState.update { it.copy(isTestingConnection = true, inlineStatus = "Testing connection to ${provider.displayName}...", inlineStatusIsPositive = true) }
            val result = aiEngine.testProviderConnection(
                provider = provider,
                modelId = snap.selectedModelId,
                apiKeyOverride = keyOverride
            )
            _wizardState.update {
                it.copy(
                    isTestingConnection = false,
                    inlineStatus = result.message,
                    inlineStatusIsPositive = result.success
                )
            }
        }
    }

    fun saveWizardApiKeyAndContinue() {
        val snap = _wizardState.value
        val provider = snap.selectedProvider
        val rawKey = snap.apiKeyInput.trim()
        val pending = snap.pendingPrompt

        viewModelScope.launch {
            _wizardState.update { it.copy(isSavingOrLoading = true, inlineStatus = null) }
            val result = runCatching {
                if (provider.requiresApiKey) {
                    val v = vault ?: throw IllegalStateException("Secure vault unavailable on this screen.")
                    if (rawKey.isNotBlank()) {
                        v.saveProviderKey(provider.id, rawKey)
                    } else if (v.getProviderKey(provider.id).isBlank()) {
                        throw IllegalStateException("Paste an API key for ${provider.displayName} to continue.")
                    }
                }
                settingsPrefs.setActiveProvider(provider, snap.selectedModelId.ifBlank { provider.defaultModel })
            }
            result.onSuccess {
                // Immediately wipe raw key from in-memory UI state
                _wizardState.update {
                    it.copy(
                        isVisible = false,
                        isSavingOrLoading = false,
                        apiKeyInput = "",
                        pendingPrompt = null,
                        inlineStatus = null
                    )
                }
                _statusNotice.value = "Connected ${provider.displayName} — ready right in chat!"
                if (!pending.isNullOrBlank()) {
                    sendMessage(overridePrompt = pending)
                }
            }.onFailure { err ->
                _wizardState.update {
                    it.copy(
                        isSavingOrLoading = false,
                        inlineStatus = err.localizedMessage ?: "Could not save provider key.",
                        inlineStatusIsPositive = false
                    )
                }
            }
        }
    }

    fun downloadAndLoadOfflineModel(preset: OfflineModelPreset) {
        val pending = _wizardState.value.pendingPrompt
        viewModelScope.launch {
            _wizardState.update {
                it.copy(
                    inlineStatus = "Downloading ${preset.displayName} right inside chat...",
                    inlineStatusIsPositive = true
                )
            }
            val wifiOnly = settingsPrefs.settings.first().vcimkSettings.offlineDownloadWifiOnly
            val dlResult = aiEngine.offlineEngine.downloadPreset(preset, wifiOnly = wifiOnly)
            dlResult.onSuccess { installed ->
                loadInstalledOfflineModelInternal(installed, pending)
            }.onFailure { err ->
                _wizardState.update {
                    it.copy(
                        inlineStatus = err.localizedMessage ?: "Download interrupted. Check Wi-Fi or try a smaller model.",
                        inlineStatusIsPositive = false
                    )
                }
            }
        }
    }

    fun cancelOfflineDownload() {
        aiEngine.offlineEngine.cancelDownload()
        _wizardState.update {
            it.copy(inlineStatus = "Download cancelled.", inlineStatusIsPositive = false)
        }
    }

    fun loadInstalledOfflineModelAndContinue(model: InstalledOfflineModel) {
        val pending = _wizardState.value.pendingPrompt
        viewModelScope.launch {
            loadInstalledOfflineModelInternal(model, pending)
        }
    }

    private suspend fun loadInstalledOfflineModelInternal(
        model: InstalledOfflineModel,
        pending: String?
    ) {
        val curSettings = settings.value
        _wizardState.update {
            it.copy(
                isLoadingOfflineModelPath = model.absolutePath,
                inlineStatus = "Loading ${model.name} into memory...",
                inlineStatusIsPositive = true
            )
        }
        val loadResult = aiEngine.offlineEngine.loadModel(
            modelPath = model.absolutePath,
            useGpu = curSettings.offlineUseGpu,
            profile = curSettings.resourceProfile,
            liteRtSettings = curSettings.liteRtSettings
        )
        loadResult.onSuccess {
            settingsPrefs.setActiveOfflineModel(model.absolutePath)
            settingsPrefs.setActiveProvider(AiProviderType.LITERT_OFFLINE, model.name)
            _wizardState.update {
                it.copy(
                    isVisible = false,
                    isLoadingOfflineModelPath = null,
                    pendingPrompt = null,
                    inlineStatus = null
                )
            }
            _statusNotice.value = "Loaded ${model.name} offline — ready!"
            if (!pending.isNullOrBlank()) {
                sendMessage(overridePrompt = pending)
            }
        }.onFailure { err ->
            _wizardState.update {
                it.copy(
                    isLoadingOfflineModelPath = null,
                    inlineStatus = err.localizedMessage ?: "Could not load ${model.name}. Try a smaller model.",
                    inlineStatusIsPositive = false
                )
            }
        }
    }

    fun runLocalZeroTokenAndContinue(
        appNameOverride: String? = null,
        promptOverride: String? = null
    ) {
        val snap = _wizardState.value
        val sdk = valdevra ?: run {
            _wizardState.update {
                it.copy(
                    inlineStatus = "Local engine is unavailable in this session. Add an API key or offline model.",
                    inlineStatusIsPositive = false
                )
            }
            return
        }
        val convId = _uiState.value.conversationId
        val targetProjectId = _uiState.value.contextProjectId ?: settings.value.activeProjectId
        val activeProject = targetProjectId?.let { pid -> activeProjects.value.firstOrNull { it.id == pid } }
        val prompt = (promptOverride ?: snap.pendingPrompt ?: _uiState.value.inputText)
            .trim()
            .ifBlank { "Build a clean native Android Kotlin and Jetpack Compose starter app" }
        val appName = (appNameOverride ?: snap.planAnswers.appName)
            .trim()
            .ifBlank { ChatSetupWizardHelper.extractSuggestedAppName(prompt) }

        _wizardState.update { it.copy(isVisible = false, pendingPrompt = null, apiKeyInput = "", inlineStatus = null) }
        _uiState.update { it.copy(inputText = "", errorBanner = null, isStreaming = true) }

        viewModelScope.launch {
            try {
                repository.saveMessage(
                    projectId = activeProject?.id,
                    conversationId = convId,
                    role = "user",
                    content = prompt
                )
                if (activeProject == null) {
                    when (val res = sdk.zeroTokenGenerateFullApp(appName = appName, prompt = prompt)) {
                        is ValdevraResult.Success -> {
                            val (project, report) = res.value
                            repository.assignConversationToProject(convId, project.id)
                            convertedAutoConvIds.add(convId)
                            activeConvByContext[project.id] = convId
                            if (activeConvByContext[AUTO_BUILDER_CONTEXT_KEY] == convId) {
                                activeConvByContext[AUTO_BUILDER_CONTEXT_KEY] =
                                    "conv_auto_${UUID.randomUUID().toString().take(8)}"
                            }
                            if (_uiState.value.conversationId == convId) {
                                pendingProjectSync = BoxedProjectSync(project.id)
                                _uiState.update { it.copy(contextProjectId = project.id) }
                                settingsPrefs.setActiveProjectId(project.id)
                            }
                            runCatching { repository.commitProject(project.id, "Initial local scaffold (0 tokens)") }
                            val msg = buildString {
                                append("Built **${project.name}** using the local deterministic Kotlin + Compose engine (0 AI tokens — not AI-generated).\n\n")
                                append("- Generated **${report.addedPaths.size}** native Android files (${report.architectureTier})\n")
                                append("- Quality Gate: **${report.qualityGateAfter.passedCount}/${report.qualityGateAfter.totalCount}** checks\n")
                                append("- Security audit: **${if (report.securityPassed) "Passed" else "${report.securityFindingsCount} note(s)"}**\n\n")
                                append("Tap **Preview** above to inspect your screens live, or add an API key / offline model anytime in the Setup Wizard for custom AI edits.")
                            }
                            repository.saveMessage(
                                projectId = project.id,
                                conversationId = convId,
                                role = "assistant",
                                content = msg,
                                providerId = "valdevra_zero_token",
                                modelName = "Local Deterministic Engine (0 Tokens)"
                            )
                            _statusNotice.value = "Created ${project.name} locally (${report.addedPaths.size} files, 0 tokens)"
                        }
                        is ValdevraResult.Failure -> {
                            repository.saveMessage(
                                projectId = null,
                                conversationId = convId,
                                role = "assistant",
                                content = "Could not run local scaffold yet: ${res.message}. You can add an API key or offline model right inside the Setup Wizard."
                            )
                        }
                    }
                } else {
                    runCatching {
                        repository.commitProject(activeProject.id, "Before local improve: ${prompt.take(36)}")
                    }
                    val repairReport = when (val repairRes = sdk.zeroTokenRepairApp(activeProject.id)) {
                        is ValdevraResult.Success -> repairRes.value
                        is ValdevraResult.Failure -> null
                    }
                    when (val res = sdk.zeroTokenImproveApp(activeProject.id)) {
                        is ValdevraResult.Success -> {
                            val improveReport = res.value
                            val combinedChanges = (repairReport?.totalChanges ?: 0) + improveReport.totalChanges
                            if (combinedChanges > 0) {
                                runCatching {
                                    repository.commitProject(activeProject.id, "After local improve ($combinedChanges changes)")
                                }
                            }
                            val msg = ImprovementSummaryBuilder.buildLocalZeroTokenImprovementReport(
                                projectName = activeProject.name,
                                userPrompt = prompt,
                                repairReport = repairReport,
                                improveReport = improveReport
                            )
                            repository.saveMessage(
                                projectId = activeProject.id,
                                conversationId = convId,
                                role = "assistant",
                                content = msg,
                                providerId = "valdevra_zero_token",
                                modelName = "Local Deterministic Engine (0 Tokens)"
                            )
                            _statusNotice.value = if (combinedChanges > 0) {
                                "Improved ${activeProject.name} locally ($combinedChanges changes)"
                            } else {
                                "${activeProject.name} passed all local checks"
                            }
                        }
                        is ValdevraResult.Failure -> {
                            repository.saveMessage(
                                projectId = activeProject.id,
                                conversationId = convId,
                                role = "assistant",
                                content = "Local improvement note: ${res.message}"
                            )
                        }
                    }
                }
            } finally {
                _uiState.update { it.copy(isStreaming = false) }
            }
        }
    }

    fun submitProjectPlanWizard() {
        val snap = _wizardState.value
        val enriched = ChatSetupWizardHelper.buildEnrichedPlanPrompt(
            originalPrompt = snap.pendingPrompt.orEmpty(),
            plan = snap.planAnswers
        )
        val appName = snap.planAnswers.appName.trim()
            .ifBlank { ChatSetupWizardHelper.extractSuggestedAppName(enriched) }
        _wizardState.update { it.copy(isVisible = false, pendingPrompt = null, inlineStatus = null) }
        sendMessage(overridePrompt = enriched, preferredAppNameHint = appName)
    }

    private suspend fun resolveUsableProviderOrShowWizard(
        preferredProvider: AiProviderType,
        preferredModelId: String,
        currentSettings: StudioSettings,
        promptForWizard: String,
        appNameHint: String? = null
    ): Pair<AiProviderType, String>? {
        val online = hardwareMonitor.isOnline.value
        val offlineLoaded = aiEngine.offlineEngine.state.value.isLoaded

        if (preferredProvider == AiProviderType.LITERT_OFFLINE) {
            if (offlineLoaded) return preferredProvider to preferredModelId
            // Smart auto-load: if a compatible local model is already installed on device, load it seamlessly!
            aiEngine.offlineEngine.refreshInstalledModels()
            val candidate = aiEngine.offlineEngine.state.value.installedModels
                .firstOrNull { it.compatibleWithDevice }
            if (candidate != null) {
                _statusNotice.value = "Auto-loading ${candidate.name}..."
                val loaded = aiEngine.offlineEngine.loadModel(
                    modelPath = candidate.absolutePath,
                    useGpu = currentSettings.offlineUseGpu,
                    profile = currentSettings.resourceProfile,
                    liteRtSettings = currentSettings.liteRtSettings
                )
                if (loaded.isSuccess) {
                    settingsPrefs.setActiveOfflineModel(candidate.absolutePath)
                    settingsPrefs.setActiveProvider(AiProviderType.LITERT_OFFLINE, candidate.name)
                    _statusNotice.value = "Loaded ${candidate.name} automatically"
                    return AiProviderType.LITERT_OFFLINE to candidate.name
                }
            }
            // If user enabled fallback and has a saved cloud key online, smartly route to it
            if (online && currentSettings.autoFallbackEnabled) {
                val fallbackCloud = findConfiguredCloudProvider(exclude = preferredProvider)
                if (fallbackCloud != null) {
                    _statusNotice.value = "Using saved ${fallbackCloud.displayName} (no offline model loaded)"
                    return fallbackCloud to fallbackCloud.defaultModel
                }
            }
            // Zero errors: launch interactive in-chat Setup Wizard!
            openSetupWizard(
                step = ChatWizardStep.OVERVIEW,
                pendingPrompt = promptForWizard,
                friendlyNote = "Let's connect an API key, download an offline model, or build right now with the local engine."
            )
            if (!appNameHint.isNullOrBlank()) {
                _wizardState.update { it.copy(planAnswers = it.planAnswers.copy(appName = appNameHint)) }
            }
            return null
        }

        if (preferredProvider.requiresApiKey) {
            val savedKey = vault?.getProviderKey(preferredProvider.id).orEmpty()
            if (savedKey.isBlank()) {
                // Check another configured cloud provider or loaded offline model first
                if (currentSettings.autoFallbackEnabled) {
                    if (online) {
                        val altCloud = findConfiguredCloudProvider(exclude = preferredProvider)
                        if (altCloud != null) {
                            _statusNotice.value = "Switched to saved ${altCloud.displayName} (${preferredProvider.displayName} has no key yet)"
                            return altCloud to altCloud.defaultModel
                        }
                    }
                    if (offlineLoaded) {
                        val loadedName = aiEngine.offlineEngine.state.value.loadedModelName ?: preferredModelId
                        _statusNotice.value = "Using loaded offline model $loadedName"
                        return AiProviderType.LITERT_OFFLINE to loadedName
                    }
                }
                openSetupWizard(
                    step = ChatWizardStep.CLOUD_API,
                    pendingPrompt = promptForWizard,
                    friendlyNote = "Add your ${preferredProvider.displayName} key right here (encrypted in Keystore) — or switch to Offline / Local 0-Token."
                )
                _wizardState.update { it.copy(selectedProvider = preferredProvider, selectedModelId = preferredProvider.defaultModel) }
                return null
            }
        }

        if (!online && !offlineLoaded) {
            openSetupWizard(
                step = ChatWizardStep.OFFLINE_MODEL,
                pendingPrompt = promptForWizard,
                friendlyNote = "You're offline right now. Load an offline model or build instantly with the local engine."
            )
            return null
        }

        return preferredProvider to preferredModelId
    }

    private suspend fun findConfiguredCloudProvider(exclude: AiProviderType): AiProviderType? {
        val v = vault ?: return null
        return AiProviderType.cloudProviders
            .filter { it.requiresApiKey && it != exclude }
            .firstOrNull { v.getProviderKey(it.id).isNotBlank() }
    }

    fun createRestorePoint(label: String? = null) {
        val pid = _uiState.value.contextProjectId ?: settings.value.activeProjectId ?: return
        viewModelScope.launch {
            runCatching {
                val safeLabel = label?.trim()?.takeIf { it.isNotBlank() }
                    ?: "Manual restore point"
                repository.commitProject(pid, safeLabel)
            }.onSuccess { commit ->
                _statusNotice.value = "Saved restore point #${commit.id.take(6)}: ${commit.message}"
            }.onFailure { err ->
                updateConvStream(_uiState.value.conversationId) {
                    it.copy(errorBanner = "Could not save restore point: ${err.localizedMessage ?: "unknown error"}")
                }
            }
        }
    }

    fun rollbackToRestorePoint(commit: GitCommitEntity) {
        val pid = _uiState.value.contextProjectId ?: settings.value.activeProjectId ?: return
        val convId = _uiState.value.conversationId
        if (_streamStates.value[convId]?.isStreaming == true) {
            _statusNotice.value = "Stop the active build before rolling back."
            return
        }
        viewModelScope.launch {
            runCatching {
                // Save a safety snapshot of current state before rolling back
                runCatching { repository.commitProject(pid, "Safety backup before rollback to #${commit.id.take(6)}") }
                repository.restoreCommit(pid, commit)
            }.onSuccess { restoredCount ->
                if (restoredCount > 0) {
                    repository.saveMessage(
                        projectId = pid,
                        conversationId = convId,
                        role = "assistant",
                        content = "Rolled back $restoredCount file(s) to restore point #${commit.id.take(6)} (\"${commit.message}\"). A safety backup of your previous state was saved first."
                    )
                    _statusNotice.value = "Rolled back $restoredCount files to #${commit.id.take(6)}"
                } else {
                    _statusNotice.value = "Restore point snapshot files were unavailable."
                }
            }.onFailure { err ->
                updateConvStream(convId) {
                    it.copy(errorBanner = "Rollback failed: ${err.localizedMessage ?: "unknown error"}")
                }
            }
        }
    }

    private val _continuousLiveDelta = MutableStateFlow<Map<String, String>>(emptyMap())

    val activeContinuousSession: StateFlow<ContinuousGenerationSession?> = combine(
        continuousCore?.controller?.sessions ?: MutableStateFlow(emptyMap()),
        _uiState
    ) { allSessions, ui ->
        val pid = ui.contextProjectId
        allSessions.values
            .filter { s ->
                s.conversationId == ui.conversationId ||
                    (!pid.isNullOrBlank() && s.projectId == pid)
            }
            .maxByOrNull { it.lastActivityAt }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val isContinuousSessionRunning: StateFlow<Boolean> = combine(
        activeContinuousSession,
        continuousCore?.controller?.activeRunningSessionIds ?: MutableStateFlow(emptySet())
    ) { sess, runningIds ->
        sess != null && sess.sessionId in runningIds
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val recoverableContinuousSessions: StateFlow<List<ContinuousGenerationSession>> = combine(
        continuousCore?.controller?.sessions ?: MutableStateFlow(emptyMap()),
        continuousCore?.controller?.activeRunningSessionIds ?: MutableStateFlow(emptySet())
    ) { allSessions, runningIds ->
        allSessions.values
            .filter { !it.state.isTerminal && it.state != ExecutionState.IDLE && it.sessionId !in runningIds }
            .sortedByDescending { it.lastActivityAt }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val activeContinuousLiveOutput: StateFlow<String> = combine(
        activeContinuousSession,
        _continuousLiveDelta
    ) { sess, deltas ->
        if (sess == null) "" else deltas[sess.sessionId].orEmpty()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")

    init {
        viewModelScope.launch {
            continuousCore?.controller?.loadRecoverableSessions()
        }
        viewModelScope.launch {
            continuousCore?.controller?.events?.collect { evt ->
                when (evt) {
                    is GenerationStreamEvent.AgentOutputDelta -> {
                        _continuousLiveDelta.update { map ->
                            val next = ((map[evt.sessionId].orEmpty()) + evt.deltaText).takeLast(1400)
                            map + (evt.sessionId to next)
                        }
                    }
                    is GenerationStreamEvent.TaskStarted -> {
                        _continuousLiveDelta.update { map ->
                            map + (evt.sessionId to "// [${evt.task.assignedAgent.displayName}] ${evt.task.targetPath}\n")
                        }
                    }
                    is GenerationStreamEvent.FileMutation -> {
                        _continuousLiveDelta.update { map ->
                            val next = ((map[evt.sessionId].orEmpty()) + "\n[${evt.operation}] ${evt.filePath}\n").takeLast(1400)
                            map + (evt.sessionId to next)
                        }
                    }
                    is GenerationStreamEvent.RepairApplied -> {
                        _continuousLiveDelta.update { map ->
                            val next = ((map[evt.sessionId].orEmpty()) + "\n[REPAIR] ${evt.targetPath}: ${evt.summary}\n").takeLast(1400)
                            map + (evt.sessionId to next)
                        }
                    }
                    is GenerationStreamEvent.SessionFinished -> Unit
                    else -> Unit
                }
            }
        }
        viewModelScope.launch {
            var isFirstEmission = true
            settingsPrefs.settings
                .map { it.activeProjectId }
                .distinctUntilChanged()
                .collect { externalPid ->
                    if (isFirstEmission) {
                        isFirstEmission = false
                        if (externalPid == _uiState.value.contextProjectId) {
                            return@collect
                        }
                    }
                    val currentPid = _uiState.value.contextProjectId
                    val pending = pendingProjectSync
                    if (pending != null) {
                        if (pending.projectId == externalPid) {
                            pendingProjectSync = null
                        }
                        return@collect
                    }
                    if (externalPid != currentPid) {
                        switchContextInternal(
                            projectId = externalPid,
                            persistSelection = false
                        )
                    }
                }
        }

        viewModelScope.launch {
            repository.allProjects.collect { projects ->
                val currentIds = projects.map { it.id }.toSet()
                val removedIds = knownProjectIds - currentIds
                removedIds.forEach { removedId ->
                    cleanupDeletedProjectState(removedId)
                }
                knownProjectIds = currentIds
            }
        }
    }

    private fun contextKey(projectId: String?): String = projectId ?: AUTO_BUILDER_CONTEXT_KEY

    private fun updateConvStream(convId: String, transform: (ConvStreamState) -> ConvStreamState) {
        var updatedState: ConvStreamState? = null
        _streamStates.update { map ->
            val prev = map[convId] ?: ConvStreamState()
            val next = transform(prev)
            updatedState = next
            map + (convId to next)
        }
        val activeState = updatedState ?: return
        if (_uiState.value.conversationId == convId) {
            _uiState.update { ui ->
                if (ui.conversationId == convId) {
                    ui.copy(
                        isStreaming = activeState.isStreaming,
                        streamingReplyText = activeState.streamingReplyText,
                        generationProgressPercent = activeState.generationProgressPercent,
                        generationTokens = activeState.generationTokens,
                        errorBanner = activeState.errorBanner,
                        lastUserPrompt = activeState.lastUserPrompt
                    )
                } else ui
            }
        }
    }

    private fun cleanupDeletedProjectState(projectId: String) {
        val mappedConv = activeConvByContext.remove(projectId)
        draftsByContext.remove(projectId)
        val affectedConvs = _streamStates.value.filterValues { it.activeBuildSessionKey == projectId }.keys +
            listOfNotNull(mappedConv)
        affectedConvs.forEach { cid ->
            _streamStates.value[cid]?.job?.cancel()
        }
        _streamStates.update { it - affectedConvs }
        builderEngine.markCancelled(projectId)
        builderEngine.clearSession(projectId)
        if (_uiState.value.contextProjectId == projectId) {
            switchContextInternal(projectId = null, startFreshAutoIfNeeded = true, persistSelection = true)
        }
    }

    private fun switchContextInternal(
        projectId: String?,
        targetConvIdOverride: String? = null,
        prefillPrompt: String? = null,
        clearDraft: Boolean = false,
        startFreshAutoIfNeeded: Boolean = false,
        persistSelection: Boolean = true
    ) {
        val current = _uiState.value
        val fromKey = contextKey(current.contextProjectId)
        draftsByContext[fromKey] = current.inputText to current.attachments
        if (current.conversationId.isNotBlank()) {
            if (current.contextProjectId != null || current.conversationId !in convertedAutoConvIds) {
                activeConvByContext[fromKey] = current.conversationId
            }
        }

        val toKey = contextKey(projectId)
        val shouldCheckDbLatest = targetConvIdOverride == null &&
            projectId != null &&
            activeConvByContext[projectId] == null

        val resolvedConvId = when {
            targetConvIdOverride != null -> targetConvIdOverride
            projectId != null -> {
                activeConvByContext[projectId]
                    ?: conversationSummaries.value.firstOrNull { it.projectId == projectId }?.conversationId
                    ?: "conv_${projectId.take(10)}_${UUID.randomUUID().toString().take(6)}"
            }
            else -> {
                val existingAuto = activeConvByContext[AUTO_BUILDER_CONTEXT_KEY]
                val existingSummary = existingAuto?.let { cid ->
                    conversationSummaries.value.firstOrNull { it.conversationId == cid }
                }
                val isAlreadyBound = existingAuto == null ||
                    existingAuto in convertedAutoConvIds ||
                    existingSummary?.projectId != null ||
                    builderEngine.progressForKey(existingAuto).projectId.isNotBlank()
                if (startFreshAutoIfNeeded || isAlreadyBound) {
                    "conv_auto_${UUID.randomUUID().toString().take(8)}"
                } else {
                    existingAuto
                }
            }
        }

        activeConvByContext[toKey] = resolvedConvId
        if (clearDraft) {
            draftsByContext.remove(toKey)
        }
        val restoredDraft = if (clearDraft) null else draftsByContext[toKey]
        val nextInput = prefillPrompt ?: restoredDraft?.first.orEmpty()
        val nextAttachments = restoredDraft?.second.orEmpty()
        val st = _streamStates.value[resolvedConvId] ?: ConvStreamState()

        _uiState.value = ChatUiState(
            conversationId = resolvedConvId,
            contextProjectId = projectId,
            inputText = nextInput,
            attachments = nextAttachments,
            interactionMode = current.interactionMode,
            forceNewBuild = false,
            preferredFramework = if (projectId == null && !clearDraft) current.preferredFramework else null,
            isStreaming = st.isStreaming,
            streamingReplyText = st.streamingReplyText,
            generationProgressPercent = st.generationProgressPercent,
            generationTokens = st.generationTokens,
            errorBanner = st.errorBanner,
            lastUserPrompt = st.lastUserPrompt
        )

        if (persistSelection) {
            pendingProjectSync = BoxedProjectSync(projectId)
            viewModelScope.launch {
                settingsPrefs.setActiveProjectId(projectId)
            }
        }

        val checkDbProjectId = if (shouldCheckDbLatest) projectId else null
        if (checkDbProjectId != null) {
            viewModelScope.launch {
                val latestInDb = repository.getLatestConversationIdForProject(checkDbProjectId)
                if (!latestInDb.isNullOrBlank() && latestInDb != resolvedConvId) {
                    val activeUi = _uiState.value
                    val placeholderHasMessages = repository.getConversationMessages(resolvedConvId).isNotEmpty()
                    val placeholderStreaming = _streamStates.value[resolvedConvId]?.isStreaming == true
                    if (!placeholderHasMessages && !placeholderStreaming) {
                        activeConvByContext[checkDbProjectId] = latestInDb
                        if (activeUi.contextProjectId == checkDbProjectId && activeUi.conversationId == resolvedConvId) {
                            val existingStream = _streamStates.value[latestInDb] ?: ConvStreamState()
                            _uiState.update {
                                it.copy(
                                    conversationId = latestInDb,
                                    isStreaming = existingStream.isStreaming,
                                    streamingReplyText = existingStream.streamingReplyText,
                                    generationProgressPercent = existingStream.generationProgressPercent,
                                    generationTokens = existingStream.generationTokens,
                                    errorBanner = existingStream.errorBanner,
                                    lastUserPrompt = existingStream.lastUserPrompt
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    fun onInputChanged(text: String) {
        _uiState.update {
            val updated = it.copy(inputText = text, errorBanner = null)
            draftsByContext[contextKey(updated.contextProjectId)] = updated.inputText to updated.attachments
            updated
        }
        updateConvStream(_uiState.value.conversationId) { it.copy(errorBanner = null) }
    }

    fun appendVoiceText(spoken: String) {
        if (spoken.isBlank()) return
        _uiState.update {
            val sep = if (it.inputText.isBlank()) "" else " "
            val updated = it.copy(inputText = it.inputText + sep + spoken)
            draftsByContext[contextKey(updated.contextProjectId)] = updated.inputText to updated.attachments
            updated
        }
    }

    fun dismissError() {
        val convId = _uiState.value.conversationId
        updateConvStream(convId) { it.copy(errorBanner = null) }
    }

    fun toggleForceNewBuild() {
        _uiState.update { it.copy(forceNewBuild = !it.forceNewBuild) }
    }

    fun setInteractionMode(mode: ChatInteractionMode) {
        _uiState.update {
            it.copy(
                interactionMode = mode,
                forceNewBuild = if (mode == ChatInteractionMode.CHAT_ONLY) false else it.forceNewBuild,
                continuousEngineMode = if (mode == ChatInteractionMode.CHAT_ONLY) false else it.continuousEngineMode
            )
        }
    }

    fun toggleInteractionMode() {
        _uiState.update {
            val next = if (it.interactionMode == ChatInteractionMode.PROJECT) {
                ChatInteractionMode.CHAT_ONLY
            } else {
                ChatInteractionMode.PROJECT
            }
            it.copy(
                interactionMode = next,
                forceNewBuild = if (next == ChatInteractionMode.CHAT_ONLY) false else it.forceNewBuild,
                continuousEngineMode = if (next == ChatInteractionMode.CHAT_ONLY) false else it.continuousEngineMode
            )
        }
    }

    fun toggleContinuousEngineMode() {
        _uiState.update { it.copy(continuousEngineMode = !it.continuousEngineMode) }
    }

    fun setContinuousEngineMode(enabled: Boolean) {
        _uiState.update { it.copy(continuousEngineMode = enabled) }
    }

    fun setPreferredFramework(framework: FrameworkType?) {
        val coerced = framework?.let { FrameworkType.coerceToAndroid(it) }
        _uiState.update { it.copy(preferredFramework = coerced) }
    }

    /**
     * Loads the next batch of native Android + public API starter app ideas for infinite scroll.
     * Attempts live AI generation when online and idle; seamlessly falls back to the curated
     * offline catalog so scrolling never errors or runs out of complete app prompts.
     */
    fun loadMoreAndroidIdeas(useAiIfAvailable: Boolean = true) {
        if (_isLoadingMoreIdeas.value) return
        val currentIdeas = _androidIdeas.value
        val existingTitles = currentIdeas.map { it.title }.toSet()
        val batchSeed = ideasBatchCounter++
        _isLoadingMoreIdeas.value = true

        viewModelScope.launch {
            try {
                val aiIdeas = if (useAiIfAvailable && isOnline.value && !_uiState.value.isStreaming) {
                    val currentSettings = settings.value
                    val provider = AiProviderType.fromId(currentSettings.activeProviderId)
                    val avoidList = currentIdeas.takeLast(12).joinToString(", ") { it.title }
                    val prompt = buildString {
                        append("Generate ${AndroidAppIdeaCatalog.BATCH_SIZE} unique, practical, complete native Android app ideas (Kotlin + Jetpack Compose + Material 3).\n")
                        append("Each idea MUST pair with a real public HTTPS API (no-key preferred) or Android Jetpack/Room API suitable for generating a complete working app.\n")
                        append("Avoid repeating these existing titles: $avoidList\n")
                        append(
                            """
                            Return ONLY a valid JSON array (no markdown fences) with this exact schema:
                            [
                              {
                                "title": "Short Android App Title",
                                "api": "Short API Name",
                                "prompt": "Build a complete native Android app in Kotlin and Jetpack Compose with Material 3 using [API name and https URL] via Retrofit, Room offline cache, ViewModel + StateFlow, screens, features, and JUnit tests."
                              }
                            ]
                            """.trimIndent()
                        )
                    }
                    runCatching {
                        withTimeoutOrNull(6_000L) {
                            val buf = StringBuilder()
                            aiEngine.stream(
                                provider = provider,
                                request = AiRequest(
                                    prompt = prompt,
                                    systemInstruction = "You are a native Android product architect. Return ONLY a strict JSON array of Kotlin + Jetpack Compose app ideas with real HTTPS APIs.",
                                    modelId = currentSettings.activeModelId,
                                    jsonMode = true,
                                    temperature = 0.7,
                                    maxTokens = 1024,
                                    freshContext = true,
                                    taskTag = "idea_discovery"
                                ),
                                profile = currentSettings.resourceProfile,
                                autoFallback = currentSettings.autoFallbackEnabled
                            ).collect { evt ->
                                when (evt) {
                                    is AiStreamEvent.Delta -> buf.append(evt.text)
                                    is AiStreamEvent.Completed -> {
                                        if (buf.isEmpty() && evt.fullText.isNotEmpty()) {
                                            buf.append(evt.fullText)
                                        }
                                    }
                                }
                            }
                            AndroidAppIdeaCatalog.parseAiIdeasJson(
                                raw = buf.toString(),
                                existingTitles = existingTitles,
                                seedIndex = batchSeed
                            )
                        }
                    }.getOrNull().orEmpty()
                } else {
                    emptyList()
                }

                val batch = if (aiIdeas.isNotEmpty()) {
                    aiIdeas
                } else {
                    AndroidAppIdeaCatalog.nextCuratedBatch(
                        existingTitles = existingTitles,
                        existingCount = currentIdeas.size,
                        count = AndroidAppIdeaCatalog.BATCH_SIZE
                    )
                }

                if (batch.isNotEmpty()) {
                    _androidIdeas.update { prev ->
                        val prevTitles = prev.map { it.title.lowercase() }.toSet()
                        prev + batch.filter { it.title.lowercase() !in prevTitles }
                    }
                }
            } finally {
                _isLoadingMoreIdeas.value = false
            }
        }
    }

    fun pauseContinuous() {
        activeContinuousSession.value?.let { continuousCore?.controller?.pauseSession(it.sessionId) }
    }

    fun resumeContinuous() {
        val sid = activeContinuousSession.value?.sessionId ?: return
        viewModelScope.launch {
            continuousCore?.controller?.resumeSession(sid)
        }
    }

    fun stopContinuous() {
        val sid = activeContinuousSession.value?.sessionId ?: return
        viewModelScope.launch {
            continuousCore?.controller?.cancelSession(sid)
        }
    }

    fun retryContinuousStage() {
        val sid = activeContinuousSession.value?.sessionId ?: return
        viewModelScope.launch {
            continuousCore?.controller?.retryFailedStage(sid)
        }
    }

    fun retryContinuousTask(taskId: String) {
        val sid = activeContinuousSession.value?.sessionId ?: return
        viewModelScope.launch {
            continuousCore?.controller?.retryFailedTask(sid, taskId)
        }
    }

    fun approveContinuousOp(approvalId: String) {
        val sid = activeContinuousSession.value?.sessionId ?: return
        viewModelScope.launch {
            continuousCore?.controller?.approvePendingOperation(sid, approvalId)
        }
    }

    fun rejectContinuousOp(approvalId: String) {
        val sid = activeContinuousSession.value?.sessionId ?: return
        viewModelScope.launch {
            continuousCore?.controller?.rejectPendingOperation(sid, approvalId)
        }
    }

    fun resumeRecoveredSession(session: ContinuousGenerationSession) {
        viewModelScope.launch {
            if (session.projectId.isNotBlank()) {
                switchContextInternal(
                    projectId = session.projectId,
                    targetConvIdOverride = session.conversationId.ifBlank { null },
                    persistSelection = true
                )
            } else if (session.conversationId.isNotBlank()) {
                switchContextInternal(
                    projectId = null,
                    targetConvIdOverride = session.conversationId,
                    persistSelection = false
                )
            }
            val currentSettings = settings.value
            val provider = AiProviderType.fromId(currentSettings.activeProviderId)
            continuousCore?.configureProvider(
                provider = provider,
                modelId = currentSettings.activeModelId,
                profile = currentSettings.resourceProfile,
                autoFallbackEnabled = currentSettings.autoFallbackEnabled,
                protectExisting = currentSettings.continuousProtectExisting
            )
            continuousCore?.controller?.resumeSession(session.sessionId)
        }
    }

    fun dismissRecoveredSession(sessionId: String) {
        viewModelScope.launch {
            continuousCore?.controller?.cancelSession(sessionId)
        }
    }

    fun startNewConversation(clearProjectContext: Boolean = false) {
        val targetProjectId = if (clearProjectContext) null else _uiState.value.contextProjectId
        val newConvId = if (targetProjectId != null) {
            "conv_${targetProjectId.take(10)}_${UUID.randomUUID().toString().take(6)}"
        } else {
            "conv_auto_${UUID.randomUUID().toString().take(8)}"
        }
        switchContextInternal(
            projectId = targetProjectId,
            targetConvIdOverride = newConvId,
            clearDraft = true,
            persistSelection = clearProjectContext
        )
    }

    fun openConversation(conversationId: String, projectId: String?) {
        switchContextInternal(
            projectId = projectId,
            targetConvIdOverride = conversationId,
            persistSelection = true
        )
    }

    fun deleteConversation(conversationId: String) {
        _streamStates.value[conversationId]?.job?.cancel()
        _streamStates.update { it - conversationId }
        val wasActive = _uiState.value.conversationId == conversationId
        activeConvByContext.entries.removeAll { it.value == conversationId }
        if (wasActive) {
            startNewConversation(clearProjectContext = false)
        }
        viewModelScope.launch {
            repository.deleteConversation(conversationId)
        }
    }

    fun selectActiveProject(
        projectId: String?,
        prefillPrompt: String? = null,
        startFreshIfNull: Boolean = false
    ) {
        val current = _uiState.value
        if (current.contextProjectId == projectId && prefillPrompt == null && !(projectId == null && startFreshIfNull)) {
            return
        }
        switchContextInternal(
            projectId = projectId,
            prefillPrompt = prefillPrompt,
            startFreshAutoIfNeeded = startFreshIfNull,
            persistSelection = true
        )
    }

    fun createQuickProject(name: String, framework: FrameworkType) {
        viewModelScope.launch {
            val androidFramework = FrameworkType.coerceToAndroid(framework)
            val proj = repository.createProject(name, "Native Android project created in Studio", androidFramework)
            repository.initGit(proj.id)
            val newConvId = "conv_${proj.id.take(10)}_${UUID.randomUUID().toString().take(6)}"
            switchContextInternal(
                projectId = proj.id,
                targetConvIdOverride = newConvId,
                clearDraft = true,
                persistSelection = true
            )
        }
    }

    fun selectProvider(provider: AiProviderType, model: String = provider.defaultModel) {
        viewModelScope.launch {
            settingsPrefs.setActiveProvider(provider, model)
        }
    }

    fun attachImageUri(uri: Uri) {
        val targetContextKey = contextKey(_uiState.value.contextProjectId)
        val targetConvId = _uiState.value.conversationId
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val name = queryDisplayName(uri) ?: "image_${System.currentTimeMillis()}.jpg"
                appContext.contentResolver.openInputStream(uri)?.use { stream ->
                    val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
                    val raw = BitmapFactory.decodeStream(stream, null, opts) ?: return@use
                    val scaled = if (raw.width > 1024 || raw.height > 1024) {
                        val ratio = minOf(1024f / raw.width, 1024f / raw.height)
                        val resized = raw.scale(
                            (raw.width * ratio).toInt().coerceAtLeast(1),
                            (raw.height * ratio).toInt().coerceAtLeast(1),
                            true
                        )
                        if (resized !== raw) raw.recycle()
                        resized
                    } else raw
                    val attachment = PendingAttachment(
                        displayName = name,
                        isImage = true,
                        bitmap = scaled
                    )
                    if (_uiState.value.conversationId == targetConvId) {
                        _uiState.update {
                            val updated = it.copy(attachments = it.attachments + attachment)
                            draftsByContext[targetContextKey] = updated.inputText to updated.attachments
                            updated
                        }
                    } else {
                        val existing = draftsByContext[targetContextKey]
                        draftsByContext[targetContextKey] = (existing?.first.orEmpty()) to ((existing?.second.orEmpty()) + attachment)
                    }
                }
            }
        }
    }

    fun attachFileUri(uri: Uri) {
        val targetContextKey = contextKey(_uiState.value.contextProjectId)
        val targetConvId = _uiState.value.conversationId
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val name = queryDisplayName(uri) ?: "file.txt"
                val content = appContext.contentResolver.openInputStream(uri)?.use { stream ->
                    stream.bufferedReader().readText().take(8000)
                }.orEmpty()
                val attachment = PendingAttachment(
                    displayName = name,
                    isImage = false,
                    textSnippet = content
                )
                if (_uiState.value.conversationId == targetConvId) {
                    _uiState.update {
                        val updated = it.copy(attachments = it.attachments + attachment)
                        draftsByContext[targetContextKey] = updated.inputText to updated.attachments
                        updated
                    }
                } else {
                    val existing = draftsByContext[targetContextKey]
                    draftsByContext[targetContextKey] = (existing?.first.orEmpty()) to ((existing?.second.orEmpty()) + attachment)
                }
            }
        }
    }

    fun removeAttachment(id: String) {
        _uiState.update {
            val updated = it.copy(attachments = it.attachments.filterNot { a -> a.id == id })
            draftsByContext[contextKey(updated.contextProjectId)] = updated.inputText to updated.attachments
            updated
        }
    }

    private fun activeSessionKeyForCurrentUi(): String {
        val ui = _uiState.value
        return _streamStates.value[ui.conversationId]?.activeBuildSessionKey
            ?: ui.contextProjectId
            ?: ui.conversationId
    }

    fun pauseGeneration() = builderEngine.pause(activeSessionKeyForCurrentUi())

    fun resumeGeneration() = builderEngine.resume(activeSessionKeyForCurrentUi())

    fun cancelGeneration() {
        val ui = _uiState.value
        val convId = ui.conversationId
        val sessionKey = activeSessionKeyForCurrentUi()
        _streamStates.value[convId]?.job?.cancel()
        builderEngine.markCancelled(sessionKey)
        aiEngine.offlineEngine.cancelGeneration()
        updateConvStream(convId) {
            it.copy(
                isStreaming = false,
                streamingReplyText = "",
                generationProgressPercent = 0,
                generationTokens = 0,
                job = null
            )
        }
    }

    fun retryLastPrompt() {
        val last = _uiState.value.lastUserPrompt
            ?: messages.value.lastOrNull { it.role == "user" }?.content
            ?: return
        _uiState.update {
            val updated = it.copy(inputText = last)
            draftsByContext[contextKey(updated.contextProjectId)] = updated.inputText to updated.attachments
            updated
        }
        sendMessage()
    }

    fun continueBuild(targetProjectId: String? = null) {
        val snapshotUi = _uiState.value
        val convId = snapshotUi.conversationId
        val pid = targetProjectId ?: snapshotUi.contextProjectId ?: return
        if (_streamStates.value[convId]?.isStreaming == true) return
        if (_streamStates.value.values.any { it.isStreaming && it.activeBuildSessionKey == pid }) {
            updateConvStream(convId) {
                it.copy(errorBanner = "A build is already running for this project.")
            }
            return
        }
        val currentSettings = settings.value

        val job = viewModelScope.launch {
            try {
                val resolvedProject = repository.getProject(pid) ?: return@launch
                repository.saveMessage(
                    projectId = resolvedProject.id,
                    conversationId = convId,
                    role = "user",
                    content = "Continue incomplete build for ${resolvedProject.name}"
                )
                val provider = resolvedProject.providerOverrideId?.let { AiProviderType.fromId(it) }
                    ?: AiProviderType.fromId(currentSettings.activeProviderId)
                val modelId = resolvedProject.modelOverride ?: currentSettings.activeModelId

                val result = builderEngine.runContinueBuild(
                    project = resolvedProject,
                    provider = provider,
                    modelId = modelId,
                    profile = currentSettings.resourceProfile,
                    autoFallback = currentSettings.autoFallbackEnabled,
                    remoteBuildUrl = currentSettings.remoteBuildServerUrl,
                    loopGenerationEnabled = currentSettings.loopGenerationEnabled,
                    maxLoopIterations = currentSettings.loopMaxIterations,
                    dynamicFrameworkTemplatesEnabled = currentSettings.dynamicFrameworkTemplatesEnabled,
                    sessionKey = resolvedProject.id,
                    onStreamSummary = { summary ->
                        updateConvStream(convId) { it.copy(streamingReplyText = summary) }
                    }
                )
                result.onSuccess { (summary, finalProgress) ->
                    repository.saveMessage(
                        projectId = resolvedProject.id,
                        conversationId = convId,
                        role = "assistant",
                        content = summary,
                        progressState = finalProgress,
                        providerId = provider.id,
                        modelName = finalProgress.modelName.ifBlank { modelId },
                        tokenCount = finalProgress.tokensGenerated.toInt()
                    )
                }.onFailure { err ->
                    val msg = err.localizedMessage ?: "Continue build failed"
                    val snap = builderEngine.progressForKey(resolvedProject.id)
                    updateConvStream(convId) { it.copy(errorBanner = msg) }
                    repository.saveMessage(
                        projectId = resolvedProject.id,
                        conversationId = convId,
                        role = "assistant",
                        content = "Continue build encountered an error: $msg",
                        progressState = snap,
                        providerId = provider.id,
                        modelName = modelId
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                updateConvStream(convId) {
                    it.copy(errorBanner = e.localizedMessage ?: "Continue build failed")
                }
            } finally {
                updateConvStream(convId) {
                    it.copy(isStreaming = false, streamingReplyText = "", job = null)
                }
            }
        }

        updateConvStream(convId) {
            it.copy(
                isStreaming = true,
                streamingReplyText = "",
                errorBanner = null,
                activeBuildSessionKey = pid,
                job = job
            )
        }
    }

    fun sendMessage(overridePrompt: String? = null, preferredAppNameHint: String? = null) {
        val snapshotUi = _uiState.value
        val convId = snapshotUi.conversationId
        val rawPrompt = (overridePrompt ?: snapshotUi.inputText).trim()
        if (rawPrompt.isEmpty() || _streamStates.value[convId]?.isStreaming == true) return

        val currentSettings = settings.value
        val targetProjectId = snapshotUi.contextProjectId ?: currentSettings.activeProjectId
        val activeProject = targetProjectId?.let { pid ->
            activeProjects.value.firstOrNull { it.id == pid }
        }

        // Prevent concurrent mutations on the exact same project workspace, while allowing parallel builds on other projects
        if (activeProject != null &&
            _streamStates.value.values.any { it.isStreaming && it.activeBuildSessionKey == activeProject.id }
        ) {
            _statusNotice.value = "'${activeProject.name}' already has a build running — switch projects or stop it first."
            return
        }

        val attachments = snapshotUi.attachments
        val currentMode = snapshotUi.interactionMode
        val currentForceBuild = snapshotUi.forceNewBuild && currentMode == ChatInteractionMode.PROJECT
        val selectedFramework = snapshotUi.preferredFramework
        val currentContinuousMode = snapshotUi.continuousEngineMode && currentMode == ChatInteractionMode.PROJECT
        val sessionKey = activeProject?.id ?: convId

        val attachmentSummary = if (attachments.isNotEmpty()) {
            attachments.joinToString(", ") { it.displayName }
        } else null

        val attachmentTextContext = attachments
            .filter { !it.isImage && !it.textSnippet.isNullOrBlank() }
            .joinToString("\n\n") { "Attached file (${it.displayName}):\n${it.textSnippet}" }

        val attachedImages = attachments.mapNotNull { it.bitmap }

        val job = viewModelScope.launch {
            try {
                val resolvedProject = activeProject ?: targetProjectId?.let { repository.getProject(it) }
                val effectiveProjectId = resolvedProject?.id

                val requestedProvider = resolvedProject?.providerOverrideId?.let { AiProviderType.fromId(it) }
                    ?: AiProviderType.fromId(currentSettings.activeProviderId)
                val requestedModelId = resolvedProject?.modelOverride ?: currentSettings.activeModelId

                // Smart zero-error pre-flight check: auto-load/auto-switch or open interactive Setup Wizard in chat
                val resolvedRoute = resolveUsableProviderOrShowWizard(
                    preferredProvider = requestedProvider,
                    preferredModelId = requestedModelId,
                    currentSettings = currentSettings,
                    promptForWizard = rawPrompt,
                    appNameHint = preferredAppNameHint
                ) ?: run {
                    return@launch
                }
                val provider = resolvedRoute.first
                val modelId = resolvedRoute.second

                // Only clear composer and persist user bubble once we are actually running (no duplicate bubbles on wizard resume)
                _uiState.update {
                    val updated = it.copy(
                        inputText = if (overridePrompt == null) "" else it.inputText,
                        attachments = emptyList(),
                        forceNewBuild = false,
                        preferredFramework = null,
                        errorBanner = null,
                        lastUserPrompt = rawPrompt
                    )
                    draftsByContext[contextKey(updated.contextProjectId)] = updated.inputText to updated.attachments
                    updated
                }

                repository.saveMessage(
                    projectId = effectiveProjectId,
                    conversationId = convId,
                    role = "user",
                    content = rawPrompt,
                    attachmentsSummary = attachmentSummary
                )

                val isChatOnly = currentMode == ChatInteractionMode.CHAT_ONLY
                val shouldCreateNewProject = !isChatOnly && resolvedProject == null &&
                    (currentForceBuild || currentContinuousMode || isBuildOrCreateIntent(rawPrompt))
                val shouldRunContinuousExisting = !isChatOnly && resolvedProject != null && currentContinuousMode

                if (!isChatOnly && (shouldCreateNewProject || shouldRunContinuousExisting) && currentContinuousMode && continuousCore != null) {
                    continuousCore.configureProvider(
                        provider = provider,
                        modelId = modelId,
                        profile = currentSettings.resourceProfile,
                        autoFallbackEnabled = currentSettings.autoFallbackEnabled,
                        protectExisting = currentSettings.continuousProtectExisting,
                        dynamicFrameworkTemplates = currentSettings.dynamicFrameworkTemplatesEnabled
                    )
                    val policyConfig = ApprovalPolicyConfig(
                        requireApprovalForProtectedOverwrite = currentSettings.continuousProtectExisting,
                        requireApprovalForProtectedDelete = currentSettings.continuousProtectExisting,
                        requireApprovalForUnsafeDependencies = currentSettings.continuousRequireDepApproval
                    )
                    val limitsConfig = ExecutionLimitsConfig(
                        maxRetryCount = currentSettings.continuousMaxRetries.coerceIn(1, 5),
                        maxConcurrency = currentSettings.continuousMaxConcurrency.coerceIn(1, 4),
                        maxTokenBudget = currentSettings.continuousTokenBudget.coerceAtLeast(10_000L)
                    )
                    val reqText = buildString {
                        append(rawPrompt)
                        if (attachmentTextContext.isNotBlank()) append("\n\n").append(attachmentTextContext)
                    }
                    val started = continuousCore.controller.startSession(
                        requirements = reqText,
                        projectId = resolvedProject?.id.orEmpty(),
                        conversationId = convId,
                        projectName = resolvedProject?.name.orEmpty(),
                        preferredFramework = selectedFramework?.let { FrameworkType.coerceToAndroid(it) }
                            ?: resolvedProject?.let { FrameworkType.coerceToAndroid(FrameworkType.fromId(it.frameworkId)) },
                        approvalPolicy = policyConfig,
                        limits = limitsConfig
                    )
                    val finalSession = continuousCore.controller.awaitSessionCompletion(started.sessionId)
                    if (finalSession != null && finalSession.projectId.isNotBlank()) {
                        repository.assignConversationToProject(convId, finalSession.projectId)
                        convertedAutoConvIds.add(convId)
                        activeConvByContext[finalSession.projectId] = convId
                        if (activeConvByContext[AUTO_BUILDER_CONTEXT_KEY] == convId) {
                            activeConvByContext[AUTO_BUILDER_CONTEXT_KEY] =
                                "conv_auto_${UUID.randomUUID().toString().take(8)}"
                        }
                        if (_uiState.value.conversationId == convId && resolvedProject == null) {
                            pendingProjectSync = BoxedProjectSync(finalSession.projectId)
                            _uiState.update { it.copy(contextProjectId = finalSession.projectId) }
                            settingsPrefs.setActiveProjectId(finalSession.projectId)
                        }
                        val mappedProgress = GenerationProgressMapper.toBuildProgressState(
                            session = finalSession,
                            providerName = provider.displayName,
                            modelName = modelId
                        )
                        repository.saveMessage(
                            projectId = finalSession.projectId,
                            conversationId = convId,
                            role = "assistant",
                            content = finalSession.completionEvaluation?.summaryReport
                                ?: "Continuous build finished with state: ${finalSession.state.name}",
                            progressState = mappedProgress,
                            providerId = provider.id,
                            modelName = modelId,
                            tokenCount = finalSession.totalTokensUsed.toInt()
                        )
                        runCatching {
                            repository.commitProject(
                                finalSession.projectId,
                                if (resolvedProject == null) "Initial continuous build" else "After: ${rawPrompt.take(42)}"
                            )
                        }
                    } else if (finalSession != null && finalSession.state == ExecutionState.FAILED) {
                        val reason = finalSession.stopReason ?: "Continuous execution failed"
                        if (ChatSetupWizardHelper.isMissingAiSetupError(reason)) {
                            openSetupWizard(
                                step = ChatSetupWizardHelper.suggestedStepForError(reason, hardwareMonitor.isOnline.value),
                                pendingPrompt = rawPrompt,
                                friendlyNote = "Finish connecting an API key or offline model right here to continue."
                            )
                        } else {
                            updateConvStream(convId) { it.copy(errorBanner = reason) }
                        }
                    }
                } else if (shouldCreateNewProject) {
                    val result = builderEngine.runAutonomousCreate(
                        userPrompt = rawPrompt,
                        attachmentContext = attachmentTextContext,
                        images = attachedImages,
                        provider = provider,
                        modelId = modelId,
                        profile = currentSettings.resourceProfile,
                        autoFallback = currentSettings.autoFallbackEnabled,
                        remoteBuildUrl = currentSettings.remoteBuildServerUrl,
                        loopGenerationEnabled = currentSettings.loopGenerationEnabled,
                        maxLoopIterations = currentSettings.loopMaxIterations,
                        dynamicFrameworkTemplatesEnabled = currentSettings.dynamicFrameworkTemplatesEnabled,
                        sessionKey = convId,
                        preferredFramework = selectedFramework?.let { FrameworkType.coerceToAndroid(it) },
                        onStreamSummary = { summary ->
                            updateConvStream(convId) { it.copy(streamingReplyText = summary) }
                        }
                    )

                    result.onSuccess { (project, finalProgress) ->
                        repository.assignConversationToProject(convId, project.id)
                        convertedAutoConvIds.add(convId)
                        activeConvByContext[project.id] = convId
                        if (activeConvByContext[AUTO_BUILDER_CONTEXT_KEY] == convId) {
                            activeConvByContext[AUTO_BUILDER_CONTEXT_KEY] =
                                "conv_auto_${UUID.randomUUID().toString().take(8)}"
                        }

                        // Only focus the newly created project if user hasn't navigated to a different project/chat
                        if (_uiState.value.conversationId == convId) {
                            pendingProjectSync = BoxedProjectSync(project.id)
                            _uiState.update { it.copy(contextProjectId = project.id) }
                            settingsPrefs.setActiveProjectId(project.id)
                        }

                        val summaryText = _streamStates.value[convId]?.streamingReplyText.orEmpty()
                        repository.saveMessage(
                            projectId = project.id,
                            conversationId = convId,
                            role = "assistant",
                            content = summaryText,
                            progressState = finalProgress,
                            providerId = provider.id,
                            modelName = finalProgress.modelName.ifBlank { modelId },
                            tokenCount = finalProgress.tokensGenerated.toInt()
                        )
                        runCatching {
                            repository.commitProject(project.id, "Initial generated app")
                        }
                    }.onFailure { err ->
                        val msg = err.localizedMessage ?: "Generation failed"
                        if (ChatSetupWizardHelper.isMissingAiSetupError(msg)) {
                            openSetupWizard(
                                step = ChatSetupWizardHelper.suggestedStepForError(msg, hardwareMonitor.isOnline.value),
                                pendingPrompt = rawPrompt,
                                friendlyNote = "Choose a cloud API key, download an offline model, or build now with the local 0-token engine."
                            )
                        } else {
                            val progressSnapshot = builderEngine.progressForKey(convId)
                            updateConvStream(convId) { it.copy(errorBanner = msg) }
                            repository.saveMessage(
                                projectId = progressSnapshot.projectId.ifBlank { null },
                                conversationId = convId,
                                role = "assistant",
                                content = "Generation note: $msg",
                                progressState = progressSnapshot,
                                providerId = provider.id,
                                modelName = modelId
                            )
                        }
                    }
                } else if (!isChatOnly && resolvedProject != null && isContinueBuildIntent(rawPrompt)) {
                    val result = builderEngine.runContinueBuild(
                        project = resolvedProject,
                        provider = provider,
                        modelId = modelId,
                        profile = currentSettings.resourceProfile,
                        autoFallback = currentSettings.autoFallbackEnabled,
                        remoteBuildUrl = currentSettings.remoteBuildServerUrl,
                        loopGenerationEnabled = currentSettings.loopGenerationEnabled,
                        maxLoopIterations = currentSettings.loopMaxIterations,
                        dynamicFrameworkTemplatesEnabled = currentSettings.dynamicFrameworkTemplatesEnabled,
                        sessionKey = resolvedProject.id,
                        onStreamSummary = { summary ->
                            updateConvStream(convId) { it.copy(streamingReplyText = summary) }
                        }
                    )
                    result.onSuccess { (summary, finalProgress) ->
                        repository.saveMessage(
                            projectId = resolvedProject.id,
                            conversationId = convId,
                            role = "assistant",
                            content = summary,
                            progressState = finalProgress,
                            providerId = provider.id,
                            modelName = finalProgress.modelName.ifBlank { modelId },
                            tokenCount = finalProgress.tokensGenerated.toInt()
                        )
                    }.onFailure { err ->
                        val msg = err.localizedMessage ?: "Continue build failed"
                        if (ChatSetupWizardHelper.isMissingAiSetupError(msg)) {
                            openSetupWizard(
                                step = ChatSetupWizardHelper.suggestedStepForError(msg, hardwareMonitor.isOnline.value),
                                pendingPrompt = rawPrompt,
                                friendlyNote = "Finish connecting an API key or offline model right here to continue your build."
                            )
                        } else {
                            val snap = builderEngine.progressForKey(resolvedProject.id)
                            updateConvStream(convId) { it.copy(errorBanner = msg) }
                            repository.saveMessage(
                                projectId = resolvedProject.id,
                                conversationId = convId,
                                role = "assistant",
                                content = "Continue build note: $msg",
                                progressState = snap,
                                providerId = provider.id,
                                modelName = modelId
                            )
                        }
                    }
                } else if (!isChatOnly && resolvedProject != null) {
                    val history = repository.getConversationMessages(convId)
                        .takeLast(10)
                        .map { AiChatTurn(it.role, it.content) }

                    val fullPrompt = if (attachmentTextContext.isNotBlank()) {
                        "$rawPrompt\n\n$attachmentTextContext"
                    } else rawPrompt

                    runCatching {
                        repository.commitProject(resolvedProject.id, "Before: ${rawPrompt.take(48)}")
                    }

                    val result = builderEngine.runProjectModification(
                        project = resolvedProject,
                        userPrompt = fullPrompt,
                        history = history,
                        images = attachedImages,
                        provider = provider,
                        modelId = modelId,
                        profile = currentSettings.resourceProfile,
                        autoFallback = currentSettings.autoFallbackEnabled,
                        loopGenerationEnabled = currentSettings.loopGenerationEnabled,
                        maxLoopIterations = currentSettings.loopMaxIterations,
                        dynamicFrameworkTemplatesEnabled = currentSettings.dynamicFrameworkTemplatesEnabled,
                        sessionKey = resolvedProject.id,
                        onStreamDelta = { partial ->
                            updateConvStream(convId) { it.copy(streamingReplyText = partial) }
                        }
                    )

                    result.onSuccess { (reply, maybeProgress) ->
                        if (maybeProgress != null) {
                            runCatching {
                                repository.commitProject(resolvedProject.id, "After: ${rawPrompt.take(42)}")
                            }
                        }
                        repository.saveMessage(
                            projectId = resolvedProject.id,
                            conversationId = convId,
                            role = "assistant",
                            content = reply,
                            progressState = maybeProgress,
                            providerId = provider.id,
                            modelName = modelId,
                            tokenCount = maybeProgress?.tokensGenerated?.toInt() ?: (reply.length / 4)
                        )
                    }.onFailure { err ->
                        val msg = err.localizedMessage ?: "Request failed"
                        if (ChatSetupWizardHelper.isMissingAiSetupError(msg)) {
                            openSetupWizard(
                                step = ChatSetupWizardHelper.suggestedStepForError(msg, hardwareMonitor.isOnline.value),
                                pendingPrompt = rawPrompt,
                                friendlyNote = "Let's finish connecting an AI provider or offline model right here to continue."
                            )
                        } else {
                            updateConvStream(convId) { it.copy(errorBanner = msg) }
                            repository.saveMessage(
                                projectId = resolvedProject.id,
                                conversationId = convId,
                                role = "assistant",
                                content = "Note: $msg",
                                providerId = provider.id,
                                modelName = modelId
                            )
                        }
                    }
                } else {
                    val history = repository.getConversationMessages(convId)
                        .takeLast(14)
                        .map { AiChatTurn(it.role, it.content) }

                    val readOnlyProjectContext = if (resolvedProject != null) {
                        builderEngine.buildReadOnlyChatContext(
                            project = resolvedProject,
                            userPrompt = rawPrompt,
                            profile = currentSettings.resourceProfile
                        )
                    } else ""

                    val fullPrompt = if (attachmentTextContext.isNotBlank()) {
                        "$rawPrompt\n\n$attachmentTextContext"
                    } else rawPrompt

                    val smartChatSystemPrompt = buildString {
                        append(
                            "You are AIBuilder Pro, a principal native Android architect and helpful engineering partner " +
                                "(Kotlin, Jetpack Compose, Material 3, Coroutines/Flow, Room, DataStore, Navigation Compose, Retrofit, Testing, Play policy).\n"
                        )
                        append(
                            "The user is currently in JUST CHAT mode: answer directly in chat and DO NOT modify files or emit " +
                                "<file>, <patch>, or <delete> XML mutation blocks.\n"
                        )
                        append(
                            "Give the user everything they need right here in chat: clear explanations, complete ready-to-use Kotlin/Compose " +
                                "examples when helpful, architecture trade-offs, step-by-step plans, edge cases, security/accessibility advice, " +
                                "and 2-3 specific prompts they can run when switching back to 'Work in Project'.\n"
                        )
                        append(
                            "Stay honest about device capabilities (on-device Compose preview is blueprint-level; full APK build/emulator " +
                                "needs Gradle/CI). Focus on native Android unless the user explicitly asks about another topic.\n"
                        )
                        if (readOnlyProjectContext.isNotBlank()) {
                            append("\n").append(readOnlyProjectContext)
                        }
                    }

                    val replyBuffer = StringBuilder()
                    var usedModel = modelId
                    var usedProvider = provider
                    var totalTokens = 0

                    aiEngine.stream(
                        provider = provider,
                        request = AiRequest(
                            prompt = fullPrompt,
                            systemInstruction = smartChatSystemPrompt,
                            history = history,
                            modelId = modelId,
                            images = attachedImages,
                            taskTag = "chat",
                            projectId = effectiveProjectId
                        ),
                        profile = currentSettings.resourceProfile,
                        autoFallback = currentSettings.autoFallbackEnabled
                    ).collect { evt ->
                        when (evt) {
                            is AiStreamEvent.Delta -> {
                                if (evt.text.isNotEmpty()) {
                                    replyBuffer.append(evt.text)
                                }
                                val estTok = if (evt.estimatedTokens > 0) evt.estimatedTokens else (replyBuffer.length / 4).coerceAtLeast(0)
                                val pct = evt.progressPercent ?: com.example.core.ai.estimateGenerationPercent(
                                    estimatedTokens = estTok,
                                    maxTokens = currentSettings.modelMaxTokens,
                                    jsonMode = false,
                                    taskTag = "chat"
                                )
                                updateConvStream(convId) {
                                    it.copy(
                                        streamingReplyText = replyBuffer.toString(),
                                        generationProgressPercent = pct.coerceIn(1, 99),
                                        generationTokens = estTok
                                    )
                                }
                            }
                            is AiStreamEvent.Completed -> {
                                if (replyBuffer.isEmpty() && evt.fullText.isNotEmpty()) {
                                    replyBuffer.append(evt.fullText)
                                }
                                usedModel = evt.modelUsed
                                usedProvider = evt.providerUsed
                                totalTokens = evt.promptTokens + evt.completionTokens
                                updateConvStream(convId) {
                                    it.copy(
                                        streamingReplyText = replyBuffer.toString(),
                                        generationProgressPercent = 100,
                                        generationTokens = evt.completionTokens.coerceAtLeast(it.generationTokens)
                                    )
                                }
                            }
                        }
                    }

                    val finalReply = replyBuffer.toString()
                    if (finalReply.isNotBlank()) {
                        repository.saveMessage(
                            projectId = effectiveProjectId,
                            conversationId = convId,
                            role = "assistant",
                            content = finalReply,
                            providerId = usedProvider.id,
                            modelName = usedModel,
                            tokenCount = totalTokens
                        )
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                val msg = e.localizedMessage ?: "AI request failed"
                if (ChatSetupWizardHelper.isMissingAiSetupError(msg)) {
                    openSetupWizard(
                        step = ChatSetupWizardHelper.suggestedStepForError(msg, hardwareMonitor.isOnline.value),
                        pendingPrompt = rawPrompt,
                        friendlyNote = "Finish setup right inside chat — add a key, load an offline model, or build locally."
                    )
                } else {
                    updateConvStream(convId) { it.copy(errorBanner = msg) }
                }
            } finally {
                updateConvStream(convId) {
                    it.copy(
                        isStreaming = false,
                        streamingReplyText = "",
                        generationProgressPercent = 0,
                        generationTokens = 0,
                        job = null
                    )
                }
            }
        }

        updateConvStream(convId) {
            it.copy(
                isStreaming = true,
                streamingReplyText = "",
                generationProgressPercent = 1,
                generationTokens = 0,
                errorBanner = null,
                lastUserPrompt = rawPrompt,
                activeBuildSessionKey = sessionKey,
                job = job
            )
        }
    }

    internal fun isBuildOrCreateIntent(prompt: String): Boolean {
        val lower = prompt.lowercase()
        val verbs = listOf(
            "build", "create", "generate", "make", "develop",
            "scaffold", "implement", "write", "design"
        )
        val nouns = listOf(
            "app", "application", "website", "web", "site", "api", "backend", "server",
            "dashboard", "game", "clone", "system", "tracker", "store", "shop",
            "ecommerce", "e-commerce", "todo", "notes", "portfolio", "calculator",
            "quiz", "chat", "blog", "crm", "tool", "utility", "platform", "editor",
            "player", "service", "client", "bot", "script", "component", "page",
            "compose", "flutter", "react", "fastapi", "html", "next.js", "vue", "svelte",
            "rust", "golang", "android", "kotlin"
        )
        return verbs.any { it in lower } && (nouns.any { it in lower } || lower.length > 45)
    }

    internal fun isContinueBuildIntent(prompt: String): Boolean {
        val lower = prompt.trim().lowercase()
        val exactOrShort = setOf(
            "continue", "resume", "continue build", "resume build",
            "finish build", "finish the build", "complete build", "complete the build"
        )
        if (lower in exactOrShort) return true
        val verbs = listOf("continue", "resume", "finish", "complete")
        val targets = listOf("build", "generating", "generation", "missing files", "remaining files", "project")
        return lower.length <= 64 && verbs.any { it in lower } && targets.any { it in lower }
    }

    private suspend fun queryDisplayName(uri: Uri): String? = withContext(Dispatchers.IO) {
        appContext.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) cursor.getString(idx) else null
        }
    }

    fun decodeProgress(json: String?): BuildProgressState? = repository.decodeProgress(json)

    class Factory(
        private val context: Context,
        private val repository: StudioRepository,
        private val settingsPrefs: SettingsPreferences,
        private val hardwareMonitor: HardwareMonitor,
        private val aiEngine: UnifiedAiEngine,
        private val builderEngine: AutonomousBuilderEngine,
        private val continuousCore: ContinuousGenerationCore? = null,
        private val vault: KeystoreVault? = null,
        private val valdevra: Valdevra? = null
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return ChatViewModel(
                appContext = context.applicationContext,
                repository = repository,
                settingsPrefs = settingsPrefs,
                hardwareMonitor = hardwareMonitor,
                aiEngine = aiEngine,
                builderEngine = builderEngine,
                continuousCore = continuousCore,
                vault = vault,
                valdevra = valdevra
            ) as T
        }
    }
}
