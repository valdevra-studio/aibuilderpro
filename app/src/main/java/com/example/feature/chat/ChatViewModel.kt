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
import com.example.core.ai.offline.OfflineEngineState
import com.example.core.common.AiProviderType
import com.example.core.common.BuildProgressState
import com.example.core.common.FrameworkType
import com.example.core.common.GenerationStatus
import com.example.core.common.HardwareMonitor
import com.example.core.common.SettingsPreferences
import com.example.core.common.StudioSettings
import com.example.core.database.ChatMessageEntity
import com.example.core.database.ConversationSummary
import com.example.core.database.ProjectEntity
import com.example.core.database.StudioRepository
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

data class ChatUiState(
    val conversationId: String = "conv_auto_default",
    val contextProjectId: String? = null,
    val inputText: String = "",
    val attachments: List<PendingAttachment> = emptyList(),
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
    private val continuousCore: ContinuousGenerationCore? = null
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

    fun sendMessage(overridePrompt: String? = null) {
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
            updateConvStream(convId) {
                it.copy(errorBanner = "'${activeProject.name}' already has an active build running. Switch projects or stop it first.")
            }
            return
        }

        val attachments = snapshotUi.attachments
        val currentForceBuild = snapshotUi.forceNewBuild
        val selectedFramework = snapshotUi.preferredFramework
        val currentContinuousMode = snapshotUi.continuousEngineMode
        val sessionKey = activeProject?.id ?: convId

        _uiState.update {
            val updated = it.copy(
                inputText = if (overridePrompt == null) "" else it.inputText,
                attachments = emptyList(),
                forceNewBuild = false,
                preferredFramework = null,
                isStreaming = true,
                streamingReplyText = "",
                errorBanner = null,
                lastUserPrompt = rawPrompt
            )
            draftsByContext[contextKey(updated.contextProjectId)] = updated.inputText to updated.attachments
            updated
        }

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

                repository.saveMessage(
                    projectId = effectiveProjectId,
                    conversationId = convId,
                    role = "user",
                    content = rawPrompt,
                    attachmentsSummary = attachmentSummary
                )

                val provider = resolvedProject?.providerOverrideId?.let { AiProviderType.fromId(it) }
                    ?: AiProviderType.fromId(currentSettings.activeProviderId)
                val modelId = resolvedProject?.modelOverride ?: currentSettings.activeModelId

                val shouldCreateNewProject = resolvedProject == null &&
                    (currentForceBuild || currentContinuousMode || isBuildOrCreateIntent(rawPrompt))
                val shouldRunContinuousExisting = resolvedProject != null && currentContinuousMode

                if ((shouldCreateNewProject || shouldRunContinuousExisting) && currentContinuousMode && continuousCore != null) {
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
                    } else if (finalSession != null && finalSession.state == ExecutionState.FAILED) {
                        updateConvStream(convId) {
                            it.copy(errorBanner = finalSession.stopReason ?: "Continuous execution failed")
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
                    }.onFailure { err ->
                        val msg = err.localizedMessage ?: "Generation failed"
                        val progressSnapshot = builderEngine.progressForKey(convId)
                        updateConvStream(convId) { it.copy(errorBanner = msg) }
                        repository.saveMessage(
                            projectId = progressSnapshot.projectId.ifBlank { null },
                            conversationId = convId,
                            role = "assistant",
                            content = "Generation encountered an error: $msg",
                            progressState = progressSnapshot,
                            providerId = provider.id,
                            modelName = modelId
                        )
                    }
                } else if (resolvedProject != null && isContinueBuildIntent(rawPrompt)) {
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
                } else if (resolvedProject != null) {
                    val history = repository.getConversationMessages(convId)
                        .takeLast(10)
                        .map { AiChatTurn(it.role, it.content) }

                    val fullPrompt = if (attachmentTextContext.isNotBlank()) {
                        "$rawPrompt\n\n$attachmentTextContext"
                    } else rawPrompt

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
                        updateConvStream(convId) { it.copy(errorBanner = msg) }
                        repository.saveMessage(
                            projectId = resolvedProject.id,
                            conversationId = convId,
                            role = "assistant",
                            content = "Error: $msg",
                            providerId = provider.id,
                            modelName = modelId
                        )
                    }
                } else {
                    val history = repository.getConversationMessages(convId)
                        .takeLast(10)
                        .map { AiChatTurn(it.role, it.content) }

                    val fullPrompt = if (attachmentTextContext.isNotBlank()) {
                        "$rawPrompt\n\n$attachmentTextContext"
                    } else rawPrompt

                    val replyBuffer = StringBuilder()
                    var usedModel = modelId
                    var usedProvider = provider
                    var totalTokens = 0

                    aiEngine.stream(
                        provider = provider,
                        request = AiRequest(
                            prompt = fullPrompt,
                            systemInstruction = "You are AIBuilder Pro, a native Android-only AI software engineering studio. Help the user plan, design, or build native Android apps (Kotlin + Jetpack Compose + Material 3, or Java + Views if requested) concisely and accurately. Do not generate web, Flutter, React Native, Python, Node, or iOS projects.",
                            history = history,
                            modelId = modelId,
                            images = attachedImages,
                            taskTag = "chat",
                            projectId = _uiState.value.contextProjectId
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
                            projectId = null,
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
                updateConvStream(convId) { it.copy(errorBanner = msg) }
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
        private val continuousCore: ContinuousGenerationCore? = null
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
                continuousCore = continuousCore
            ) as T
        }
    }
}
