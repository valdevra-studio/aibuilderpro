package com.example.feature.chat

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Quiz
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.InputChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.core.agent.continuous.ExecutionState
import com.example.core.common.AiProviderType
import com.example.core.common.FrameworkCategory
import com.example.core.common.FrameworkType
import com.example.core.common.GenerationStatus
import com.example.core.common.PhaseState
import com.example.core.database.ChatMessageEntity
import com.example.core.database.ProjectEntity
import com.example.core.storage.WorkspaceStorage
import com.example.feature.preview.FullScreenLivePreviewDialog
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.IndigoSpark
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.RoseError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ChatScreen(
    viewModel: ChatViewModel,
    storage: WorkspaceStorage? = null,
    onOpenWorkspaceHub: () -> Unit,
    onOpenProjectFiles: (String) -> Unit,
    onOpenCodeEditor: (String) -> Unit,
    onOpenProjectFileAtLine: (String, String, Int) -> Unit = { pid, _, _ -> onOpenCodeEditor(pid) },
    onOpenSettings: () -> Unit
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val messages by viewModel.messages.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val isOnline by viewModel.isOnline.collectAsStateWithLifecycle()
    val offlineState by viewModel.offlineState.collectAsStateWithLifecycle()
    val liveProgress by viewModel.liveProgress.collectAsStateWithLifecycle()
    val projects by viewModel.activeProjects.collectAsStateWithLifecycle()
    val conversations by viewModel.conversationSummaries.collectAsStateWithLifecycle()
    val activeBuildsByProject by viewModel.activeBuildsByProject.collectAsStateWithLifecycle()
    val activeContinuousSession by viewModel.activeContinuousSession.collectAsStateWithLifecycle()
    val isContinuousRunning by viewModel.isContinuousSessionRunning.collectAsStateWithLifecycle()
    val recoverableSessions by viewModel.recoverableContinuousSessions.collectAsStateWithLifecycle()
    val continuousLiveOutput by viewModel.activeContinuousLiveOutput.collectAsStateWithLifecycle()
    val androidIdeas by viewModel.androidIdeas.collectAsStateWithLifecycle()
    val isLoadingMoreIdeas by viewModel.isLoadingMoreIdeas.collectAsStateWithLifecycle()
    val restorePoints by viewModel.restorePoints.collectAsStateWithLifecycle()
    val statusNotice by viewModel.statusNotice.collectAsStateWithLifecycle()
    val wizardState by viewModel.wizardState.collectAsStateWithLifecycle()
    val configuredProviderIds by viewModel.configuredProviderIds.collectAsStateWithLifecycle()
    val hardwareStatus = remember(wizardState.isVisible, offlineState.isLoaded, isOnline) {
        viewModel.hardwareSnapshot()
    }
    val recommendedPreset = remember(hardwareStatus.totalRamMb) {
        viewModel.recommendedOfflinePreset()
    }

    val effectiveProjectId = uiState.contextProjectId ?: settings.activeProjectId
    val activeProject = projects.firstOrNull { it.id == effectiveProjectId }
    val activeProvider = AiProviderType.fromId(settings.activeProviderId)
    val backgroundBuildsCount = activeBuildsByProject.count { (key, _) ->
        key != activeProject?.id && key != uiState.conversationId
    }

    var showProjectSheet by remember { mutableStateOf(false) }
    var showProviderSheet by remember { mutableStateOf(false) }
    var showHistorySheet by remember { mutableStateOf(false) }
    var showNewProjectDialog by remember { mutableStateOf(false) }
    var showFullScreenPreview by remember { mutableStateOf(false) }
    var showRestorePointsSheet by remember { mutableStateOf(false) }
    var rollbackRefreshNonce by remember { mutableIntStateOf(0) }
    var stickyWorkspaceFileCount by remember(effectiveProjectId) { mutableIntStateOf(0) }

    val latestSavedProgress = remember(messages, effectiveProjectId) {
        messages.asReversed()
            .asSequence()
            .mapNotNull { viewModel.decodeProgress(it.progressJson) }
            .firstOrNull { prog ->
                effectiveProjectId.isNullOrBlank() || prog.projectId.isBlank() || prog.projectId == effectiveProjectId
            }
    }

    val previewProjectId = activeProject?.id
        ?: liveProgress.projectId.takeIf { it.isNotBlank() }
        ?: activeContinuousSession?.projectId?.takeIf { it.isNotBlank() }

    LaunchedEffect(
        previewProjectId,
        storage,
        liveProgress.filesCreated,
        liveProgress.filesModified,
        activeContinuousSession?.checkpointVersion
    ) {
        if (storage != null && !previewProjectId.isNullOrBlank()) {
            stickyWorkspaceFileCount = withContext(Dispatchers.IO) {
                runCatching { storage.listSourcePaths(previewProjectId).size }.getOrDefault(0)
            }
        } else {
            stickyWorkspaceFileCount = 0
        }
    }

    val stickyBuildStatus = when {
        activeContinuousSession != null && isContinuousRunning -> GenerationStatus.RUNNING
        activeContinuousSession?.state == ExecutionState.PAUSED -> GenerationStatus.PAUSED
        activeContinuousSession?.state == ExecutionState.FAILED -> GenerationStatus.FAILED
        liveProgress.status == GenerationStatus.RUNNING -> GenerationStatus.RUNNING
        liveProgress.status == GenerationStatus.PAUSED -> GenerationStatus.PAUSED
        liveProgress.status == GenerationStatus.FAILED -> GenerationStatus.FAILED
        uiState.isStreaming && activeProject != null && uiState.interactionMode == ChatInteractionMode.PROJECT -> GenerationStatus.RUNNING
        stickyWorkspaceFileCount > 0 -> GenerationStatus.COMPLETED
        latestSavedProgress?.status == GenerationStatus.COMPLETED -> GenerationStatus.COMPLETED
        else -> GenerationStatus.IDLE
    }

    val stickyBuildPercent = when {
        activeContinuousSession != null && isContinuousRunning -> activeContinuousSession!!.progressPercent
        liveProgress.status == GenerationStatus.RUNNING || liveProgress.status == GenerationStatus.PAUSED -> liveProgress.progressPercent
        uiState.isStreaming && uiState.interactionMode == ChatInteractionMode.PROJECT && uiState.generationProgressPercent > 0 -> uiState.generationProgressPercent
        activeContinuousSession != null && activeContinuousSession!!.progressPercent > 0 -> activeContinuousSession!!.progressPercent
        latestSavedProgress != null && latestSavedProgress.progressPercent > 0 -> latestSavedProgress.progressPercent
        stickyWorkspaceFileCount > 0 -> 100
        else -> 0
    }.coerceIn(0, 100)

    val stickyOperation = when {
        activeContinuousSession != null && isContinuousRunning -> activeContinuousSession!!.currentOperation
        liveProgress.status == GenerationStatus.RUNNING -> liveProgress.currentOperation
        uiState.isStreaming && uiState.interactionMode == ChatInteractionMode.PROJECT -> "Improving app with your prompt..."
        else -> ""
    }

    val stickyTotalFiles = maxOf(
        stickyWorkspaceFileCount,
        liveProgress.totalFiles,
        latestSavedProgress?.totalFiles ?: 0
    )

    val stickyCurrentFile = when {
        activeContinuousSession != null && isContinuousRunning ->
            activeContinuousSession!!.currentFile
        else -> liveProgress.currentFile
    }

    val stickyActivePhaseTitle = liveProgress.phases
        .firstOrNull { it.status == PhaseState.IN_PROGRESS }
        ?.title.orEmpty()

    val stickyTokensGenerated = maxOf(
        if (activeContinuousSession != null && isContinuousRunning) activeContinuousSession!!.totalTokensUsed else 0L,
        liveProgress.tokensGenerated,
        uiState.generationTokens.toLong(),
        if (stickyBuildStatus != GenerationStatus.RUNNING) {
            maxOf(
                activeContinuousSession?.totalTokensUsed ?: 0L,
                latestSavedProgress?.tokensGenerated ?: 0L
            )
        } else 0L
    )

    val stickyFilesCreated = if (liveProgress.status == GenerationStatus.RUNNING || liveProgress.filesCreated > 0) {
        liveProgress.filesCreated
    } else latestSavedProgress?.filesCreated ?: 0

    val stickyFilesModified = if (liveProgress.status == GenerationStatus.RUNNING || liveProgress.filesModified > 0) {
        liveProgress.filesModified
    } else latestSavedProgress?.filesModified ?: 0

    val stickyErrors = if (liveProgress.status == GenerationStatus.RUNNING) {
        liveProgress.errorCount
    } else latestSavedProgress?.errorCount ?: liveProgress.errorCount

    val stickyWarnings = if (liveProgress.status == GenerationStatus.RUNNING) {
        liveProgress.warningCount
    } else latestSavedProgress?.warningCount ?: liveProgress.warningCount

    val stickyQuality = maxOf(liveProgress.qualityScore, latestSavedProgress?.qualityScore ?: 0)
    val stickyModelLabel = when {
        liveProgress.modelName.isNotBlank() -> liveProgress.modelName
        activeProvider.isOffline -> offlineState.loadedModelName ?: "Offline AI"
        else -> settings.activeModelId.ifBlank { activeProvider.displayName }
    }

    val showStickyProjectBlock = activeProject != null ||
        (activeContinuousSession != null && isContinuousRunning) ||
        liveProgress.status == GenerationStatus.RUNNING ||
        liveProgress.status == GenerationStatus.PAUSED
    val isProjectLoading = (activeContinuousSession != null && isContinuousRunning) ||
        liveProgress.status == GenerationStatus.RUNNING ||
        uiState.isStreaming
    var showProjectLoadingBlock by rememberSaveable { mutableStateOf(false) }

    val listState = rememberLazyListState()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    LaunchedEffect(statusNotice) {
        val msg = statusNotice ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.consumeStatusNotice()
    }

    val imagePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) viewModel.attachImageUri(uri)
    }

    val filePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.attachFileUri(uri)
    }

    val voiceLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = result.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
            if (!spoken.isNullOrBlank()) {
                viewModel.appendVoiceText(spoken)
            }
        }
    }

    LaunchedEffect(
        uiState.conversationId,
        messages.size,
        uiState.streamingReplyText,
        liveProgress.status,
        activeContinuousSession?.sessionId,
        activeContinuousSession?.state,
        activeContinuousSession?.checkpointVersion,
        wizardState.isVisible,
        wizardState.step
    ) {
        val totalItems = messages.size +
            (if (activeContinuousSession != null) 1 else 0) +
            (if (wizardState.isVisible) 1 else 0)
        if (totalItems > 0) {
            listState.animateScrollToItem((totalItems - 1).coerceAtLeast(0))
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            val activeGenPercent = when {
                activeContinuousSession != null && isContinuousRunning -> activeContinuousSession!!.progressPercent
                liveProgress.status == GenerationStatus.RUNNING -> liveProgress.progressPercent
                uiState.isStreaming && uiState.generationProgressPercent > 0 -> uiState.generationProgressPercent
                else -> 0
            }
            StudioChatTopBar(
                activeProject = activeProject,
                activeProvider = activeProvider,
                activeModel = settings.activeModelId,
                isOnline = isOnline,
                offlineLoaded = offlineState.isLoaded,
                loopGenerationEnabled = settings.loopGenerationEnabled,
                backgroundBuildsCount = backgroundBuildsCount,
                activeGenerationPercent = activeGenPercent,
                isProjectBlockExpanded = showProjectLoadingBlock,
                isProjectLoading = isProjectLoading,
                onToggleProjectBlockClick = { showProjectLoadingBlock = !showProjectLoadingBlock },
                onOpenWorkspaceHub = onOpenWorkspaceHub,
                onSelectProjectClick = { showProjectSheet = true },
                onSelectProviderClick = { showProviderSheet = true },
                onHistoryClick = { showHistorySheet = true },
                onSettingsClick = onOpenSettings
            )
        },
        bottomBar = {
            ChatComposerBar(
                text = uiState.inputText,
                attachments = uiState.attachments,
                isStreaming = uiState.isStreaming,
                interactionMode = uiState.interactionMode,
                activeProjectName = activeProject?.name,
                showBuildToggle = activeProject == null && uiState.interactionMode == ChatInteractionMode.PROJECT,
                forceNewBuild = uiState.forceNewBuild,
                continuousEngineMode = uiState.continuousEngineMode,
                preferredFramework = uiState.preferredFramework,
                onSelectInteractionMode = viewModel::setInteractionMode,
                onToggleForceNewBuild = viewModel::toggleForceNewBuild,
                onToggleContinuousMode = viewModel::toggleContinuousEngineMode,
                onSelectFramework = viewModel::setPreferredFramework,
                onTextChange = viewModel::onInputChanged,
                onAttachFile = { filePicker.launch(arrayOf("*/*")) },
                onAttachImage = {
                    imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                },
                onVoiceInput = {
                    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        putExtra(RecognizerIntent.EXTRA_PROMPT, "Describe what you want to build")
                    }
                    runCatching { voiceLauncher.launch(intent) }.onFailure {
                        scope.launch {
                            snackbarHostState.showSnackbar("Speech recognition service unavailable on this device.")
                        }
                    }
                },
                onRemoveAttachment = viewModel::removeAttachment,
                onOpenSetupWizard = {
                    viewModel.openSetupWizard(
                        step = ChatWizardStep.OVERVIEW,
                        pendingPrompt = uiState.inputText.takeIf { it.isNotBlank() }
                    )
                },
                onOpenPlanWizard = { viewModel.openProjectPlanWizard(uiState.inputText) },
                onSend = { viewModel.sendMessage() },
                onStop = { viewModel.cancelGeneration() }
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 820.dp)
                    .align(Alignment.TopCenter)
            ) {
                AnimatedVisibility(
                    visible = showProjectLoadingBlock,
                    enter = expandVertically(animationSpec = spring()) + fadeIn(animationSpec = tween(180)),
                    exit = shrinkVertically(animationSpec = spring()) + fadeOut(animationSpec = tween(150))
                ) {
                    if (showStickyProjectBlock) {
                        ActiveProjectBlockCard(
                            project = activeProject,
                            projectNameFallback = liveProgress.projectName.ifBlank {
                                activeContinuousSession?.projectName.orEmpty()
                            },
                            buildPercent = stickyBuildPercent,
                            buildStatus = stickyBuildStatus,
                            currentOperation = stickyOperation,
                            currentFile = stickyCurrentFile,
                            activePhaseTitle = stickyActivePhaseTitle,
                            tokensGenerated = stickyTokensGenerated,
                            filesCreated = stickyFilesCreated,
                            filesModified = stickyFilesModified,
                            totalFiles = stickyTotalFiles,
                            errorCount = stickyErrors,
                            warningCount = stickyWarnings,
                            qualityScore = stickyQuality,
                            modelLabel = stickyModelLabel,
                            restorePointsCount = restorePoints.size,
                            canPreview = storage != null && !previewProjectId.isNullOrBlank(),
                            canRestore = activeProject != null,
                            onOpenFullPreview = { showFullScreenPreview = true },
                            onOpenRestorePoints = { showRestorePointsSheet = true },
                            onOpenFiles = {
                                if (!previewProjectId.isNullOrBlank()) {
                                    onOpenProjectFiles(previewProjectId)
                                }
                            },
                            onOpenStudio = {
                                if (!previewProjectId.isNullOrBlank()) {
                                    onOpenCodeEditor(previewProjectId)
                                }
                            },
                            onQuickImprove = { prompt -> viewModel.sendMessage(prompt) }
                        )
                    } else {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                                .testTag("empty_project_loading_block_card")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Info,
                                    contentDescription = null,
                                    tint = ElectricCyan,
                                    modifier = Modifier.size(18.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "No active project loaded",
                                        style = MaterialTheme.typography.titleSmall
                                    )
                                    Text(
                                        text = "Select a project or start a build to inspect live loading status here.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }

                uiState.errorBanner?.let { err ->
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        shape = MaterialTheme.shapes.small
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = err,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(onClick = viewModel::dismissError) {
                                Icon(Icons.Rounded.Close, contentDescription = "Dismiss error", modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }

                if (activeContinuousSession == null && recoverableSessions.isNotEmpty()) {
                    val latestRecovered = recoverableSessions.first()
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = AmberWarning.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, AmberWarning.copy(alpha = 0.45f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp)
                            .testTag("recoverable_session_banner")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Interrupted Build Recovered (${latestRecovered.completedTaskIds.size}/${latestRecovered.tasks.size} tasks)",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = AmberWarning
                                )
                                Text(
                                    text = "${latestRecovered.projectName.ifBlank { "Session" }} · ${latestRecovered.state.name} (ckpt v${latestRecovered.checkpointVersion})",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            TextButton(
                                onClick = { viewModel.resumeRecoveredSession(latestRecovered) },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("recover_resume_btn")
                            ) {
                                Text("Resume")
                            }
                            IconButton(
                                onClick = { viewModel.dismissRecoveredSession(latestRecovered.sessionId) },
                                modifier = Modifier.testTag("recover_dismiss_btn")
                            ) {
                                Icon(Icons.Rounded.Close, contentDescription = "Dismiss recovered session", modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }


                if (messages.isEmpty() && !uiState.isStreaming && activeContinuousSession == null) {
                    if (wizardState.isVisible) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            InChatSetupWizardCard(
                                wizard = wizardState,
                                hardware = hardwareStatus,
                                isOnline = isOnline,
                                offlineState = offlineState,
                                recommendedPreset = recommendedPreset,
                                catalogPresets = viewModel.offlinePresets,
                                configuredProviderIds = configuredProviderIds,
                                onSelectStep = viewModel::selectWizardStep,
                                onSelectProvider = viewModel::selectWizardProvider,
                                onApiKeyChange = viewModel::updateWizardApiKey,
                                onTestKey = viewModel::testWizardApiKey,
                                onSaveKeyAndContinue = viewModel::saveWizardApiKeyAndContinue,
                                onDownloadPreset = viewModel::downloadAndLoadOfflineModel,
                                onCancelDownload = viewModel::cancelOfflineDownload,
                                onLoadInstalledModel = viewModel::loadInstalledOfflineModelAndContinue,
                                onRunLocalZeroToken = { viewModel.runLocalZeroTokenAndContinue() },
                                onUpdatePlan = viewModel::updateWizardPlan,
                                onSubmitPlan = viewModel::submitProjectPlanWizard,
                                onOpenSettingsFallback = {
                                    viewModel.dismissSetupWizard()
                                    onOpenSettings()
                                },
                                onDismiss = viewModel::dismissSetupWizard,
                                activeProjectName = activeProject?.name
                            )
                        }
                    } else {
                        EmptyChatHero(
                            activeProject = activeProject,
                            ideas = androidIdeas,
                            isLoadingMoreIdeas = isLoadingMoreIdeas,
                            onLoadMoreIdeas = { viewModel.loadMoreAndroidIdeas() },
                            onQuickPrompt = { prompt -> viewModel.sendMessage(prompt) },
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                        )
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(messages, key = { it.id }) { msg ->
                            val savedProgress = remember(msg.progressJson) {
                                viewModel.decodeProgress(msg.progressJson)
                            }
                            ChatMessageItem(
                                message = msg,
                                progress = savedProgress,
                                onViewFiles = { pid -> onOpenProjectFiles(pid) },
                                onOpenProject = { pid -> onOpenCodeEditor(pid) },
                                onOpenDiagnostic = { pid, path, line -> onOpenProjectFileAtLine(pid, path, line) },
                                onRetry = { viewModel.retryLastPrompt() },
                                onContinue = { pid -> viewModel.continueBuild(pid) }
                            )
                        }

                        activeContinuousSession?.let { cSession ->
                            item(key = "continuous_session_${cSession.sessionId}") {
                                ContinuousExecutionPanel(
                                    session = cSession,
                                    isActivelyRunning = isContinuousRunning,
                                    liveStreamOutput = continuousLiveOutput,
                                    onPause = viewModel::pauseContinuous,
                                    onResume = viewModel::resumeContinuous,
                                    onStop = viewModel::stopContinuous,
                                    onRetryStage = viewModel::retryContinuousStage,
                                    onRetryTask = viewModel::retryContinuousTask,
                                    onApproveOperation = viewModel::approveContinuousOp,
                                    onRejectOperation = viewModel::rejectContinuousOp,
                                    onOpenFile = { path ->
                                        if (cSession.projectId.isNotBlank()) {
                                            onOpenProjectFileAtLine(cSession.projectId, path, 1)
                                        }
                                    },
                                    onOpenStudio = if (cSession.projectId.isNotBlank()) {
                                        { onOpenCodeEditor(cSession.projectId) }
                                    } else null,
                                    onOpenFiles = if (cSession.projectId.isNotBlank()) {
                                        { onOpenProjectFiles(cSession.projectId) }
                                    } else null
                                )
                            }
                        }

                        if (uiState.isStreaming) {
                            if (activeContinuousSession == null && (liveProgress.status == GenerationStatus.RUNNING ||
                                liveProgress.status == GenerationStatus.PAUSED)
                            ) {
                                item(key = "active_live_progress") {
                                    LiveBuildProgressCard(
                                        progress = liveProgress,
                                        onPause = viewModel::pauseGeneration,
                                        onResume = viewModel::resumeGeneration,
                                        onCancel = viewModel::cancelGeneration,
                                        onRetry = viewModel::retryLastPrompt,
                                        onContinue = {
                                            if (liveProgress.projectId.isNotBlank()) {
                                                viewModel.continueBuild(liveProgress.projectId)
                                            }
                                        },
                                        onViewFiles = {
                                            if (liveProgress.projectId.isNotBlank()) {
                                                onOpenProjectFiles(liveProgress.projectId)
                                            }
                                        },
                                        onOpenProject = {
                                            if (liveProgress.projectId.isNotBlank()) {
                                                onOpenCodeEditor(liveProgress.projectId)
                                            }
                                        },
                                        onOpenDiagnostic = { path, line ->
                                            if (liveProgress.projectId.isNotBlank()) {
                                                onOpenProjectFileAtLine(liveProgress.projectId, path, line)
                                            }
                                        }
                                    )
                                }
                            }
                            if (uiState.streamingReplyText.isNotBlank() || liveProgress.status == GenerationStatus.IDLE) {
                                item(key = "streaming_assistant_bubble") {
                                    StreamingAssistantCard(
                                        text = uiState.streamingReplyText,
                                        progressPercent = if (uiState.generationProgressPercent > 0) uiState.generationProgressPercent
                                        else offlineState.generationProgressPercent,
                                        tokensGenerated = if (uiState.generationTokens > 0) uiState.generationTokens
                                        else offlineState.generatedTokens,
                                        providerLabel = if (activeProvider.isOffline) {
                                            offlineState.loadedModelName ?: "LiteRT-LM Offline"
                                        } else {
                                            settings.activeModelId.ifBlank { activeProvider.displayName }
                                        }
                                    )
                                }
                            }
                        }
                        if (wizardState.isVisible) {
                            item(key = "in_chat_setup_wizard") {
                                InChatSetupWizardCard(
                                    wizard = wizardState,
                                    hardware = hardwareStatus,
                                    isOnline = isOnline,
                                    offlineState = offlineState,
                                    recommendedPreset = recommendedPreset,
                                    catalogPresets = viewModel.offlinePresets,
                                    configuredProviderIds = configuredProviderIds,
                                    onSelectStep = viewModel::selectWizardStep,
                                    onSelectProvider = viewModel::selectWizardProvider,
                                    onApiKeyChange = viewModel::updateWizardApiKey,
                                    onTestKey = viewModel::testWizardApiKey,
                                    onSaveKeyAndContinue = viewModel::saveWizardApiKeyAndContinue,
                                    onDownloadPreset = viewModel::downloadAndLoadOfflineModel,
                                    onCancelDownload = viewModel::cancelOfflineDownload,
                                    onLoadInstalledModel = viewModel::loadInstalledOfflineModelAndContinue,
                                    onRunLocalZeroToken = { viewModel.runLocalZeroTokenAndContinue() },
                                    onUpdatePlan = viewModel::updateWizardPlan,
                                    onSubmitPlan = viewModel::submitProjectPlanWizard,
                                    onOpenSettingsFallback = {
                                        viewModel.dismissSetupWizard()
                                        onOpenSettings()
                                    },
                                    onDismiss = viewModel::dismissSetupWizard,
                                    activeProjectName = activeProject?.name
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // Project Selector Sheet
    if (showProjectSheet) {
        ModalBottomSheet(onDismissRequest = { showProjectSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp)
                    .navigationBarsPadding()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Project Context", style = MaterialTheme.typography.titleLarge)
                        Text(
                            "Each project keeps an independent chat, draft, files & builds",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    TextButton(
                        onClick = {
                            showProjectSheet = false
                            showNewProjectDialog = true
                        },
                        modifier = Modifier.testTag("new_project_sheet_btn")
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("New Project")
                    }
                }
                Spacer(Modifier.height(10.dp))

                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("project_option_autonomous")
                        .clickable {
                            viewModel.selectActiveProject(null, startFreshIfNull = true)
                            showProjectSheet = false
                        },
                    shape = MaterialTheme.shapes.medium,
                    color = if (activeProject == null) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                    border = if (activeProject == null) BorderStroke(1.dp, ElectricCyan) else null
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = ElectricCyan)
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Autonomous Mode (New Independent App)", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "Start an isolated chat to architect and generate a brand-new app",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))
                projects.forEach { proj ->
                    val selected = proj.id == activeProject?.id
                    val bgBuild = activeBuildsByProject[proj.id]
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                            .testTag("project_option_${proj.id}")
                            .clickable {
                                viewModel.selectActiveProject(proj.id)
                                showProjectSheet = false
                            },
                        shape = MaterialTheme.shapes.medium,
                        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                        border = if (selected) BorderStroke(1.dp, ElectricCyan) else null
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Rounded.Folder, contentDescription = null, tint = if (selected) ElectricCyan else MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        proj.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    if (bgBuild != null) {
                                        Spacer(Modifier.width(8.dp))
                                        Surface(
                                            shape = RoundedCornerShape(6.dp),
                                            color = ElectricCyan.copy(alpha = 0.16f)
                                        ) {
                                            Text(
                                                text = if (bgBuild.status == GenerationStatus.PAUSED) {
                                                    "Paused ${bgBuild.progressPercent}%"
                                                } else {
                                                    "Building ${bgBuild.progressPercent}%"
                                                },
                                                style = MaterialTheme.typography.labelSmall,
                                                color = ElectricCyan,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                }
                                Text(
                                    "${FrameworkType.fromId(proj.frameworkId).displayName} • ${proj.language}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            TextButton(onClick = {
                                showProjectSheet = false
                                onOpenCodeEditor(proj.id)
                            }) {
                                Text("Studio")
                            }
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    // AI Provider / Model Quick Switcher Sheet
    if (showProviderSheet) {
        ModalBottomSheet(onDismissRequest = { showProviderSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp)
                    .navigationBarsPadding()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("AI Engine & Model", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    TextButton(onClick = {
                        showProviderSheet = false
                        onOpenSettings()
                    }) {
                        Text("Configure Keys")
                    }
                }
                Spacer(Modifier.height(8.dp))
                AiProviderType.entries.forEach { provider ->
                    val selected = provider == activeProvider
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 3.dp)
                            .clickable {
                                viewModel.selectProvider(provider)
                                showProviderSheet = false
                            },
                        shape = MaterialTheme.shapes.medium,
                        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (provider.isOffline) Icons.Rounded.Memory else Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                tint = if (provider.isOffline) EmeraldSuccess else ElectricCyan,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(provider.displayName, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    if (provider.isOffline) {
                                        offlineState.loadedModelName ?: "Requires .litertlm model in Settings"
                                    } else {
                                        provider.defaultModel
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (selected) {
                                Text("Active", style = MaterialTheme.typography.labelMedium, color = ElectricCyan)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    // Conversation History Sheet
    if (showHistorySheet) {
        ModalBottomSheet(onDismissRequest = { showHistorySheet = false }) {
            var showAllProjectsHistory by remember(showHistorySheet) { mutableStateOf(activeProject == null) }
            val displayedConversations = remember(conversations, activeProject, showAllProjectsHistory) {
                if (activeProject != null && !showAllProjectsHistory) {
                    conversations.filter { it.projectId == activeProject.id }
                } else {
                    conversations
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp)
                    .navigationBarsPadding()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Conversations", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    TextButton(
                        onClick = {
                            viewModel.startNewConversation(clearProjectContext = false)
                            showHistorySheet = false
                        },
                        modifier = Modifier.testTag("new_chat_in_project_btn")
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (activeProject != null) "New Thread" else "New Chat")
                    }
                    if (activeProject != null) {
                        TextButton(
                            onClick = {
                                viewModel.startNewConversation(clearProjectContext = true)
                                showHistorySheet = false
                            },
                            modifier = Modifier.testTag("new_autobuild_chat_btn")
                        ) {
                            Text("New App")
                        }
                    }
                }

                if (activeProject != null) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(top = 4.dp)
                    ) {
                        FilterChip(
                            selected = !showAllProjectsHistory,
                            onClick = { showAllProjectsHistory = false },
                            label = { Text("${activeProject.name} Only") }
                        )
                        FilterChip(
                            selected = showAllProjectsHistory,
                            onClick = { showAllProjectsHistory = true },
                            label = { Text("All Projects (${conversations.size})") }
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))
                val fmt = remember { SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()) }
                if (displayedConversations.isEmpty()) {
                    Text(
                        if (activeProject != null && !showAllProjectsHistory) {
                            "No saved chats for '${activeProject.name}' yet."
                        } else {
                            "No saved conversations yet."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 16.dp)
                    )
                } else {
                    displayedConversations.take(20).forEach { conv ->
                        val projName = projects.firstOrNull { it.id == conv.projectId }?.name ?: "Auto Builder"
                        val isBuilding = activeBuildsByProject.containsKey(conv.projectId ?: conv.conversationId)
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 3.dp)
                                .clickable {
                                    viewModel.openConversation(conv.conversationId, conv.projectId)
                                    showHistorySheet = false
                                },
                            shape = MaterialTheme.shapes.small,
                            color = if (conv.conversationId == uiState.conversationId) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerLow
                            }
                        ) {
                            Row(
                                modifier = Modifier.padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(projName, style = MaterialTheme.typography.titleSmall)
                                        if (isBuilding) {
                                            Spacer(Modifier.width(6.dp))
                                            Text(
                                                "Running",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = ElectricCyan
                                            )
                                        }
                                    }
                                    Text(
                                        "${conv.messageCount} msgs · ${fmt.format(Date(conv.lastTs))}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                IconButton(
                                    onClick = { viewModel.deleteConversation(conv.conversationId) },
                                    modifier = Modifier.testTag("delete_conversation_${conv.conversationId}")
                                ) {
                                    Icon(
                                        Icons.Rounded.DeleteOutline,
                                        contentDescription = "Delete conversation",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    // Quick New Project Dialog
    if (showNewProjectDialog) {
        var newName by remember { mutableStateOf("") }
        var selectedFw by remember { mutableStateOf(FrameworkType.KOTLIN_COMPOSE) }
        AlertDialog(
            onDismissRequest = { showNewProjectDialog = false },
            title = { Text("New Android Workspace") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it },
                        label = { Text("Project name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text("Android Stack", style = MaterialTheme.typography.labelMedium)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FrameworkType.androidOnlyFrameworks.forEach { fw ->
                            InputChip(
                                selected = fw == selectedFw,
                                onClick = { selectedFw = fw },
                                label = { Text(fw.displayName, maxLines = 1) }
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (newName.isNotBlank()) {
                            viewModel.createQuickProject(newName.trim(), selectedFw)
                            showNewProjectDialog = false
                        }
                    }
                ) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { showNewProjectDialog = false }) { Text("Cancel") }
            }
        )
    }

    // Restore Points & Rollback Sheet
    if (showRestorePointsSheet && activeProject != null) {
        RestorePointsSheet(
            projectName = activeProject.name,
            restorePoints = restorePoints,
            isBuilding = stickyBuildStatus == GenerationStatus.RUNNING,
            onCreateRestorePoint = { label -> viewModel.createRestorePoint(label) },
            onRollback = { commit ->
                viewModel.rollbackToRestorePoint(commit)
                rollbackRefreshNonce++
            },
            onDismiss = { showRestorePointsSheet = false }
        )
    }

    // Full-Screen Real-Time Native Android Preview
    if (showFullScreenPreview && storage != null && !previewProjectId.isNullOrBlank()) {
        FullScreenLivePreviewDialog(
            projectId = previewProjectId,
            projectName = activeProject?.name?.ifBlank { liveProgress.projectName }
                ?: liveProgress.projectName.ifBlank { "Android App" },
            storage = storage,
            isBuilding = stickyBuildStatus == GenerationStatus.RUNNING,
            buildPercent = stickyBuildPercent,
            liveOperation = stickyOperation,
            liveCurrentFile = stickyCurrentFile,
            tokensGenerated = stickyTokensGenerated,
            errorCount = stickyErrors,
            externalRefreshNonce = liveProgress.filesCreated +
                liveProgress.filesModified +
                rollbackRefreshNonce +
                (activeContinuousSession?.checkpointVersion ?: 0),
            onOpenRestorePoints = if (activeProject != null) {
                { showRestorePointsSheet = true }
            } else null,
            onSendImprovePrompt = { prompt -> viewModel.sendMessage(prompt) },
            onDismiss = { showFullScreenPreview = false }
        )
    }
}

@Composable
private fun StudioChatTopBar(
    activeProject: ProjectEntity?,
    activeProvider: AiProviderType,
    activeModel: String,
    isOnline: Boolean,
    offlineLoaded: Boolean,
    loopGenerationEnabled: Boolean,
    backgroundBuildsCount: Int,
    activeGenerationPercent: Int = 0,
    isProjectBlockExpanded: Boolean = false,
    isProjectLoading: Boolean = false,
    onToggleProjectBlockClick: () -> Unit = {},
    onOpenWorkspaceHub: () -> Unit,
    onSelectProjectClick: () -> Unit,
    onSelectProviderClick: () -> Unit,
    onHistoryClick: () -> Unit,
    onSettingsClick: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp
    ) {
        Column(modifier = Modifier.statusBarsPadding()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 2.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onOpenWorkspaceHub,
                    modifier = Modifier.testTag("open_workspace_hub_button")
                ) {
                    Icon(Icons.Rounded.Menu, contentDescription = "Open Workspace Hub")
                }

                // Active Project Pill
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(onClick = onSelectProjectClick)
                        .testTag("project_context_selector"),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (activeProject != null) Icons.Rounded.Folder else Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            tint = ElectricCyan,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = activeProject?.name ?: "Auto Builder",
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (backgroundBuildsCount > 0) {
                            Spacer(Modifier.width(6.dp))
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = ElectricCyan.copy(alpha = 0.18f),
                                modifier = Modifier.testTag("background_builds_badge")
                            ) {
                                Text(
                                    text = "+$backgroundBuildsCount bg",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ElectricCyan,
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                )
                            }
                        }
                        Icon(
                            Icons.Rounded.KeyboardArrowDown,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                // Small icon button between project and model AI to toggle project loading block
                IconButton(
                    onClick = onToggleProjectBlockClick,
                    modifier = Modifier.testTag("toggle_project_loading_block_button")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(
                                    if (isProjectBlockExpanded) {
                                        ElectricCyan.copy(alpha = 0.18f)
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainer
                                    }
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (isProjectBlockExpanded) Icons.Rounded.Info else Icons.Outlined.Info,
                                contentDescription = if (isProjectBlockExpanded) "Hide project loading info" else "Show project loading info",
                                tint = if (isProjectBlockExpanded || isProjectLoading) {
                                    ElectricCyan
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        if (isProjectLoading && !isProjectBlockExpanded) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(ElectricCyan)
                                    .testTag("project_loading_indicator_dot")
                            )
                        }
                    }
                }

                // Online / Offline indicator
                val statusOk = isOnline || offlineLoaded
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (isOnline) EmeraldSuccess.copy(alpha = 0.14f) else if (offlineLoaded) ElectricCyan.copy(alpha = 0.14f) else AmberWarning.copy(alpha = 0.14f),
                    modifier = Modifier.clickable(onClick = onSelectProviderClick)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (isOnline) Icons.Rounded.Wifi else Icons.Rounded.CloudOff,
                            contentDescription = if (isOnline) "Online" else "Offline",
                            tint = if (isOnline) EmeraldSuccess else if (statusOk) ElectricCyan else AmberWarning,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = when {
                                activeGenerationPercent in 1..99 -> "$activeGenerationPercent%"
                                activeProvider.isOffline -> "Offline AI"
                                else -> activeModel.take(12)
                            },
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = if (activeGenerationPercent in 1..99) JetBrainsMonoFontFamily else MaterialTheme.typography.labelSmall.fontFamily
                            ),
                            color = if (activeGenerationPercent in 1..99) ElectricCyan else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            modifier = Modifier.testTag("top_bar_status_label")
                        )
                    }
                }

                IconButton(onClick = onHistoryClick, modifier = Modifier.testTag("chat_history_button")) {
                    Icon(Icons.Rounded.History, contentDescription = "Conversation History")
                }
                IconButton(onClick = onSettingsClick, modifier = Modifier.testTag("chat_settings_button")) {
                    Icon(Icons.Rounded.Settings, contentDescription = "Settings")
                }
            }
            if (loopGenerationEnabled) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onSettingsClick)
                        .padding(horizontal = 14.dp, vertical = 4.dp)
                        .testTag("chat_loop_pro_banner"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = ElectricCyan,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = "PRO LOOP MODE ACTIVE • Builds 100% complete Pro apps automatically",
                        style = MaterialTheme.typography.labelSmall,
                        color = ElectricCyan,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

@Composable
private fun EmptyChatHero(
    activeProject: ProjectEntity?,
    ideas: List<AndroidAppIdea>,
    isLoadingMoreIdeas: Boolean,
    onLoadMoreIdeas: () -> Unit,
    onQuickPrompt: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val projectPrompts = if (activeProject != null) {
        listOf(
            AndroidAppIdea(
                id = "proj_audit",
                title = "Audit & Fix Issues",
                apiTag = "Static Audit",
                fullPrompt = "Analyze all files in ${activeProject.name}, fix any syntax, wiring, or security issues, and summarize what was improved."
            ),
            AndroidAppIdea(
                id = "proj_feature",
                title = "Add New Feature Screen",
                apiTag = "Compose UI",
                fullPrompt = "Implement a complete new native Android feature screen for ${activeProject.name} matching its ${FrameworkType.fromId(activeProject.frameworkId).displayName} architecture."
            ),
            AndroidAppIdea(
                id = "proj_tests",
                title = "Add Comprehensive Tests",
                apiTag = "JUnit",
                fullPrompt = "Generate clean JUnit unit tests for ${activeProject.name}'s core Android logic and edge cases."
            ),
            AndroidAppIdea(
                id = "proj_polish",
                title = "Polish UI & Error Handling",
                apiTag = "Material 3",
                fullPrompt = "Review ${activeProject.name} and upgrade Jetpack Compose loading states, accessibility labels, validation, and responsive Material 3 layout."
            )
        )
    } else {
        ideas
    }

    val heroListState = rememberLazyListState()
    if (activeProject == null) {
        val currentLoading by rememberUpdatedState(isLoadingMoreIdeas)
        val currentOnLoadMore by rememberUpdatedState(onLoadMoreIdeas)
        var lastTriggeredTotal by remember { mutableIntStateOf(-1) }
        LaunchedEffect(heroListState) {
            var armed = true
            snapshotFlow {
                val layoutInfo = heroListState.layoutInfo
                val total = layoutInfo.totalItemsCount
                val lastVisible = layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                val hasItems = total > 0 && layoutInfo.visibleItemsInfo.isNotEmpty()
                val userMoved = heroListState.firstVisibleItemIndex > 0 ||
                    heroListState.firstVisibleItemScrollOffset > 0 ||
                    heroListState.isScrollInProgress
                val atEnd = hasItems && lastVisible >= total - 2
                Triple(userMoved && atEnd, hasItems && !atEnd, total)
            }
                .distinctUntilChanged()
                .collect { (shouldTrigger, movedAwayFromEnd, total) ->
                    if (movedAwayFromEnd) {
                        armed = true
                    } else if (shouldTrigger && armed && !currentLoading && total > lastTriggeredTotal) {
                        armed = false
                        lastTriggeredTotal = total
                        currentOnLoadMore()
                    }
                }
        }
    }

    LazyColumn(
        state = heroListState,
        modifier = modifier.testTag("start_building_list"),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "hero_banner") {
            Surface(
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column {
                    Image(
                        painter = painterResource(id = R.drawable.img_studio_hero_1797073432609),
                        contentDescription = "AIBuilder Pro Studio",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(146.dp)
                            .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                    )
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Image(
                                painter = painterResource(id = R.drawable.img_ai_avatar_1797073432719),
                                contentDescription = "AI Architect",
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                            )
                            Spacer(Modifier.width(10.dp))
                            Column {
                                Text(
                                    text = activeProject?.name ?: "AIBuilder Pro",
                                    style = MaterialTheme.typography.titleLarge
                                )
                                Text(
                                    text = if (activeProject != null) {
                                        "Independent chat · ${FrameworkType.fromId(activeProject.frameworkId).displayName} (${activeProject.language})"
                                    } else {
                                        "Describe any Android app — I'll architect, code in Kotlin & Compose, validate, and prepare the build."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }

        item(key = "start_building_header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp)
                    .testTag("start_building_header"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Start Building",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (activeProject == null) {
                    Text(
                        text = "${projectPrompts.size} Android + API ideas · Scroll for more",
                        style = MaterialTheme.typography.labelSmall,
                        color = ElectricCyan
                    )
                }
            }
        }

        items(projectPrompts, key = { it.id }) { idea ->
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.medium)
                    .clickable { onQuickPrompt(idea.fullPrompt) }
                    .testTag("idea_card_${idea.id}"),
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(Brush.linearGradient(listOf(ElectricCyan, IndigoSpark)))
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = idea.title,
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = ElectricCyan.copy(alpha = 0.14f)
                            ) {
                                Text(
                                    text = idea.apiTag,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ElectricCyan,
                                    maxLines = 1,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                            if (idea.isAiGenerated) {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = IndigoSpark.copy(alpha = 0.22f)
                                ) {
                                    Text(
                                        text = "AI",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = IndigoSpark,
                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                        Text(
                            text = idea.fullPrompt,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        if (activeProject == null) {
            item(key = "ideas_infinite_footer") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    if (isLoadingMoreIdeas) {
                        Row(
                            modifier = Modifier.testTag("ideas_loading_footer"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = ElectricCyan
                            )
                            Text(
                                text = "Loading more Android app & API ideas...",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else {
                        TextButton(
                            onClick = onLoadMoreIdeas,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("load_more_ideas_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = "Load more Android app ideas",
                                modifier = Modifier.size(16.dp),
                                tint = ElectricCyan
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "Load more Android + API ideas",
                                color = ElectricCyan
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatMessageItem(
    message: ChatMessageEntity,
    progress: com.example.core.common.BuildProgressState?,
    onViewFiles: (String) -> Unit,
    onOpenProject: (String) -> Unit,
    onOpenDiagnostic: (String, String, Int) -> Unit,
    onRetry: () -> Unit,
    onContinue: (String) -> Unit = {}
) {
    val isUser = message.role == "user"
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start
    ) {
        if (isUser) {
            Surface(
                modifier = Modifier.widthIn(max = 320.dp),
                shape = RoundedCornerShape(18.dp, 18.dp, 4.dp, 18.dp),
                color = MaterialTheme.colorScheme.primaryContainer
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    if (!message.attachmentsSummary.isNullOrBlank()) {
                        Text(
                            text = "Attached: ${message.attachmentsSummary}",
                            style = MaterialTheme.typography.labelSmall,
                            color = ElectricCyan,
                            modifier = Modifier.padding(bottom = 4.dp)
                        )
                    }
                    Text(
                        text = message.content,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }
        } else {
            if (progress != null && progress.sessionId.isNotBlank()) {
                LiveBuildProgressCard(
                    progress = progress,
                    onRetry = onRetry,
                    onContinue = {
                        if (progress.projectId.isNotBlank()) onContinue(progress.projectId)
                    },
                    onViewFiles = {
                        if (progress.projectId.isNotBlank()) onViewFiles(progress.projectId)
                    },
                    onOpenProject = {
                        if (progress.projectId.isNotBlank()) onOpenProject(progress.projectId)
                    },
                    onOpenDiagnostic = { path, line ->
                        if (progress.projectId.isNotBlank()) onOpenDiagnostic(progress.projectId, path, line)
                    }
                )
                Spacer(Modifier.height(8.dp))
            }
            if (message.content.isNotBlank()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(4.dp, 18.dp, 18.dp, 18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Image(
                                painter = painterResource(id = R.drawable.img_ai_avatar_1797073432719),
                                contentDescription = "AI Assistant",
                                modifier = Modifier
                                    .size(22.dp)
                                    .clip(CircleShape)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = message.modelName ?: "Studio AI",
                                style = MaterialTheme.typography.labelSmall,
                                color = ElectricCyan
                            )
                            if (message.tokenCount > 0) {
                                Spacer(Modifier.weight(1f))
                                Text(
                                    text = "${message.tokenCount} tok",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = message.content,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StreamingAssistantCard(
    text: String,
    progressPercent: Int = 0,
    tokensGenerated: Int = 0,
    providerLabel: String = ""
) {
    val clampedPct = progressPercent.coerceIn(0, 100)
    val animatedFraction by animateFloatAsState(
        targetValue = (clampedPct / 100f).coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 220),
        label = "stream_progress_fraction"
    )
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("streaming_assistant_card"),
        shape = RoundedCornerShape(4.dp, 18.dp, 18.dp, 18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.45f))
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = if (providerLabel.isNotBlank()) "Generating · $providerLabel" else "Generating...",
                    style = MaterialTheme.typography.labelSmall,
                    color = ElectricCyan,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (tokensGenerated > 0) {
                    Text(
                        text = "$tokensGenerated tok",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = ElectricCyan.copy(alpha = 0.16f)
                ) {
                    Text(
                        text = if (clampedPct > 0) "$clampedPct%" else "...",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = ElectricCyan,
                        modifier = Modifier
                            .padding(horizontal = 7.dp, vertical = 2.dp)
                            .testTag("streaming_progress_percent")
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            if (clampedPct > 0) {
                LinearProgressIndicator(
                    progress = { animatedFraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp)),
                    color = ElectricCyan
                )
            } else {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp)),
                    color = ElectricCyan
                )
            }
            if (text.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChatComposerBar(
    text: String,
    attachments: List<PendingAttachment>,
    isStreaming: Boolean,
    interactionMode: ChatInteractionMode,
    activeProjectName: String?,
    showBuildToggle: Boolean,
    forceNewBuild: Boolean,
    continuousEngineMode: Boolean,
    preferredFramework: FrameworkType?,
    onSelectInteractionMode: (ChatInteractionMode) -> Unit,
    onToggleForceNewBuild: () -> Unit,
    onToggleContinuousMode: () -> Unit,
    onSelectFramework: (FrameworkType?) -> Unit,
    onTextChange: (String) -> Unit,
    onAttachFile: () -> Unit,
    onAttachImage: () -> Unit,
    onVoiceInput: () -> Unit,
    onRemoveAttachment: (String) -> Unit,
    onOpenSetupWizard: () -> Unit,
    onOpenPlanWizard: () -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit
) {
    val isChatOnly = interactionMode == ChatInteractionMode.CHAT_ONLY
    var isPromptExpanded by remember { mutableStateOf(false) }
    var showFrameworkPicker by remember { mutableStateOf(false) }
    val hasText = text.isNotEmpty()
    LaunchedEffect(hasText) {
        if (!hasText) {
            isPromptExpanded = false
        }
    }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 3.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 12.dp, vertical = 10.dp)
                .animateContentSize(animationSpec = spring())
        ) {
            if (attachments.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    attachments.forEach { att ->
                        InputChip(
                            selected = true,
                            onClick = { onRemoveAttachment(att.id) },
                            label = { Text(att.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            trailingIcon = {
                                Icon(Icons.Rounded.Close, contentDescription = "Remove attachment", modifier = Modifier.size(14.dp))
                            }
                        )
                    }
                }
            }

            Surface(
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(
                    width = 1.dp,
                    color = when {
                        hasText && isChatOnly -> IndigoSpark.copy(alpha = 0.6f)
                        hasText -> ElectricCyan.copy(alpha = 0.5f)
                        isChatOnly -> IndigoSpark.copy(alpha = 0.32f)
                        else -> MaterialTheme.colorScheme.outline
                    }
                )
            ) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                    if (hasText) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            val lineCount = remember(text) { text.lines().size }
                            Text(
                                text = "${text.length} chars · $lineCount line${if (lineCount == 1) "" else "s"}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(start = 4.dp)
                            )
                            IconButton(
                                onClick = { isPromptExpanded = !isPromptExpanded },
                                modifier = Modifier.testTag("toggle_prompt_expand_button")
                            ) {
                                Icon(
                                    imageVector = if (isPromptExpanded) Icons.Rounded.ExpandMore else Icons.Rounded.ExpandLess,
                                    contentDescription = if (isPromptExpanded) "Collapse prompt input" else "Expand prompt input",
                                    tint = ElectricCyan
                                )
                            }
                        }
                    }

                    BasicTextField(
                        value = text,
                        onValueChange = onTextChange,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(
                                min = if (hasText) 96.dp else 0.dp,
                                max = when {
                                    !hasText -> 80.dp
                                    isPromptExpanded -> 420.dp
                                    else -> 260.dp
                                }
                            )
                            .padding(horizontal = 4.dp, vertical = 6.dp)
                            .testTag("chat_message_input"),
                        textStyle = MaterialTheme.typography.bodyLarge.copy(
                            color = MaterialTheme.colorScheme.onSurface
                        ),
                        cursorBrush = SolidColor(ElectricCyan),
                        minLines = if (hasText) 4 else 1,
                        maxLines = when {
                            !hasText -> 2
                            isPromptExpanded -> 22
                            else -> 12
                        },
                        decorationBox = { inner ->
                            if (!hasText) {
                                Text(
                                    text = when {
                                        isChatOnly && !activeProjectName.isNullOrBlank() ->
                                            "Just chat about $activeProjectName (no files changed)..."
                                        isChatOnly ->
                                            "Just talk with AI — ask, plan, or get code help..."
                                        forceNewBuild ->
                                            "Describe the Android app to scaffold & generate..."
                                        !activeProjectName.isNullOrBlank() ->
                                            "Improve, fix, or add features in $activeProjectName..."
                                        else ->
                                            "Describe an Android app to build, or switch to Just Chat..."
                                    },
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            inner()
                        }
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(top = 2.dp, bottom = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        InputChip(
                            selected = !isChatOnly,
                            onClick = { onSelectInteractionMode(ChatInteractionMode.PROJECT) },
                            label = {
                                Text(
                                    text = "Project",
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    Icons.Rounded.Code,
                                    contentDescription = "Work in Project mode",
                                    modifier = Modifier.size(14.dp),
                                    tint = if (!isChatOnly) ElectricCyan else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            },
                            modifier = Modifier.testTag("chat_mode_project_tag")
                        )
                        InputChip(
                            selected = isChatOnly,
                            onClick = { onSelectInteractionMode(ChatInteractionMode.CHAT_ONLY) },
                            label = {
                                Text(
                                    text = "Chat",
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    Icons.Rounded.ChatBubbleOutline,
                                    contentDescription = "Just Chat mode",
                                    modifier = Modifier.size(14.dp),
                                    tint = if (isChatOnly) IndigoSpark else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            },
                            modifier = Modifier.testTag("chat_mode_talk_tag")
                        )
                        if (showBuildToggle) {
                            InputChip(
                                selected = forceNewBuild,
                                onClick = onToggleForceNewBuild,
                                label = {
                                    Text(
                                        text = "Build App",
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        Icons.Rounded.AutoAwesome,
                                        contentDescription = null,
                                        modifier = Modifier.size(14.dp),
                                        tint = if (forceNewBuild) ElectricCyan else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                },
                                modifier = Modifier.testTag("force_new_build_chip")
                            )
                        }
                        if (!isChatOnly) {
                            InputChip(
                                selected = continuousEngineMode,
                                onClick = onToggleContinuousMode,
                                label = {
                                    Text(
                                        text = "Continuous",
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                },
                                modifier = Modifier.testTag("continuous_mode_chip")
                            )
                        }
                        if (showBuildToggle) {
                            val stackLabel = preferredFramework?.displayName?.substringBefore(" (") ?: "Auto Stack"
                            InputChip(
                                selected = preferredFramework != null,
                                onClick = { showFrameworkPicker = true },
                                label = {
                                    Text(
                                        text = if (preferredFramework != null) "Stack: $stackLabel" else "Stack: Auto",
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        Icons.Rounded.Memory,
                                        contentDescription = null,
                                        modifier = Modifier.size(14.dp),
                                        tint = if (preferredFramework != null) ElectricCyan else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                },
                                trailingIcon = {
                                    Icon(
                                        Icons.Rounded.KeyboardArrowDown,
                                        contentDescription = null,
                                        modifier = Modifier.size(14.dp)
                                    )
                                },
                                modifier = Modifier.testTag("target_framework_chip")
                            )
                        }
                        InputChip(
                            selected = false,
                            onClick = onOpenSetupWizard,
                            label = {
                                Text(
                                    text = "Setup",
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    Icons.Rounded.Key,
                                    contentDescription = "Open in-chat AI setup wizard",
                                    modifier = Modifier.size(14.dp),
                                    tint = ElectricCyan
                                )
                            },
                            modifier = Modifier.testTag("chat_open_setup_wizard_chip")
                        )
                        if (!isChatOnly) {
                            InputChip(
                                selected = false,
                                onClick = onOpenPlanWizard,
                                label = {
                                    Text(
                                        text = "Plan",
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        Icons.Rounded.Quiz,
                                        contentDescription = "Open app planning wizard",
                                        modifier = Modifier.size(14.dp),
                                        tint = AmberWarning
                                    )
                                },
                                modifier = Modifier.testTag("chat_open_plan_wizard_chip")
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = onAttachFile,
                            modifier = Modifier.testTag("attach_file_button")
                        ) {
                            Icon(
                                Icons.Rounded.AttachFile,
                                contentDescription = "Attach file",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(
                            onClick = onAttachImage,
                            modifier = Modifier.testTag("attach_image_button")
                        ) {
                            Icon(
                                Icons.Rounded.Image,
                                contentDescription = "Attach image",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(
                            onClick = onVoiceInput,
                            modifier = Modifier.testTag("voice_input_button")
                        ) {
                            Icon(
                                Icons.Rounded.Mic,
                                contentDescription = "Voice input",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.weight(1f))

                        if (isStreaming) {
                            FilledIconButton(
                                onClick = onStop,
                                colors = IconButtonDefaults.filledIconButtonColors(
                                    containerColor = RoseError,
                                    contentColor = Color.White
                                ),
                                modifier = Modifier.testTag("stop_generation_button")
                            ) {
                                Icon(Icons.Rounded.Stop, contentDescription = "Stop generation")
                            }
                        } else {
                            FilledIconButton(
                                onClick = onSend,
                                enabled = text.isNotBlank() || attachments.isNotEmpty(),
                                colors = IconButtonDefaults.filledIconButtonColors(
                                    containerColor = ElectricCyan,
                                    contentColor = MaterialTheme.colorScheme.onPrimary
                                ),
                                modifier = Modifier.testTag("send_message_button")
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = "Send message")
                            }
                        }
                    }
                }
            }
        }
    }

    if (showFrameworkPicker) {
        AlertDialog(
            onDismissRequest = { showFrameworkPicker = false },
            title = { Text("Target Android Stack") },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 380.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        "Pick a native Android stack for your next build, or keep Auto (Kotlin + Compose default).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FilterChip(
                        selected = preferredFramework == null,
                        onClick = {
                            onSelectFramework(null)
                            showFrameworkPicker = false
                        },
                        label = { Text("Auto (Kotlin + Compose default)") },
                        modifier = Modifier.testTag("framework_option_auto")
                    )
                    Text(
                        text = FrameworkCategory.ANDROID.label,
                        style = MaterialTheme.typography.labelMedium,
                        color = ElectricCyan
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FrameworkType.androidOnlyFrameworks.forEach { fw ->
                            FilterChip(
                                selected = preferredFramework == fw,
                                onClick = {
                                    onSelectFramework(fw)
                                    showFrameworkPicker = false
                                },
                                label = { Text(fw.displayName, maxLines = 1) },
                                modifier = Modifier.testTag("framework_option_${fw.id}")
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showFrameworkPicker = false }) {
                    Text("Close")
                }
            }
        )
    }
}
