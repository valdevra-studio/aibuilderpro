package com.example.feature.workspace

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.FolderCopy
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.common.AppContainer
import com.example.core.common.FrameworkType
import com.example.feature.apimanager.ApiManagerScreen
import com.example.feature.codeeditor.CodeEditorScreen
import com.example.feature.filemanager.FileManagerScreen
import com.example.feature.git.GitScreen
import com.example.feature.preview.PreviewScreen
import com.example.feature.terminal.TerminalScreen
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.RoseError

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProjectWorkspaceScreen(
    projectId: String,
    initialTab: WorkspaceToolTab,
    initialFilePath: String?,
    initialLine: Int? = null,
    container: AppContainer,
    onBackToChat: () -> Unit,
    onOpenProjects: () -> Unit,
    onOpenSettings: () -> Unit,
    onAskAiInChat: (String) -> Unit
) {
    val project by container.repository.observeProject(projectId).collectAsStateWithLifecycle(initialValue = null)
    val coordinator = remember(projectId) {
        WorkspaceCoordinator(initialTab = initialTab, initialFilePath = initialFilePath, initialLine = initialLine)
    }

    var showLeaveUnsavedDialog by remember { mutableStateOf(false) }

    fun attemptExitToChat() {
        if (coordinator.unsavedTabsCount > 0) {
            showLeaveUnsavedDialog = true
        } else {
            onBackToChat()
        }
    }

    BackHandler {
        if (coordinator.activeTab != WorkspaceToolTab.EDITOR) {
            coordinator.activeTab = WorkspaceToolTab.EDITOR
        } else {
            attemptExitToChat()
        }
    }

    val framework = project?.let { FrameworkType.fromId(it.frameworkId) } ?: FrameworkType.KOTLIN_COMPOSE
    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            topBar = {
                Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp) {
                    Column(modifier = Modifier.statusBarsPadding()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 6.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(
                                onClick = { attemptExitToChat() },
                                modifier = Modifier.testTag("workspace_back_button")
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back to Chat")
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = project?.name ?: "Workspace",
                                        style = MaterialTheme.typography.titleMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    if (coordinator.unsavedTabsCount > 0) {
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            text = "${coordinator.unsavedTabsCount} unsaved",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = AmberWarning
                                        )
                                    }
                                }
                                Text(
                                    text = "${framework.displayName} · ${project?.gitBranch ?: "main"}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ElectricCyan,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (coordinator.diagnosticCount > 0) {
                                IconButton(
                                    onClick = {
                                        onAskAiInChat(
                                            "Analyze and continuously repair the ${coordinator.diagnosticCount} workspace diagnostic issue(s) across affected files."
                                        )
                                    },
                                    modifier = Modifier.testTag("workspace_fix_errors_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.AutoFixHigh,
                                        contentDescription = "Auto-fix diagnostics continuously",
                                        tint = AmberWarning
                                    )
                                }
                            }
                            IconButton(
                                onClick = { attemptExitToChat() },
                                modifier = Modifier.testTag("workspace_chat_button")
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.Chat, contentDescription = "AI Chat", tint = ElectricCyan)
                            }
                            IconButton(
                                onClick = onOpenProjects,
                                modifier = Modifier.testTag("workspace_projects_button")
                            ) {
                                Icon(Icons.Rounded.FolderCopy, contentDescription = "Switch Project")
                            }
                            IconButton(
                                onClick = onOpenSettings,
                                modifier = Modifier.testTag("workspace_settings_button")
                            ) {
                                Icon(Icons.Rounded.Settings, contentDescription = "Studio Settings")
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }
            },
            bottomBar = {
                if (!useRail && !imeVisible) {
                    NavigationBar(
                        windowInsets = WindowInsets.navigationBars,
                        containerColor = MaterialTheme.colorScheme.surface,
                        tonalElevation = 4.dp
                    ) {
                        WorkspaceToolTab.entries.forEach { tab ->
                            val selected = coordinator.activeTab == tab
                            NavigationBarItem(
                                selected = selected,
                                onClick = { coordinator.activeTab = tab },
                                icon = {
                                    if (tab == WorkspaceToolTab.EDITOR && coordinator.diagnosticCount > 0) {
                                        BadgedBox(
                                            badge = {
                                                Badge(containerColor = RoseError) {
                                                    Text(coordinator.diagnosticCount.coerceAtMost(99).toString())
                                                }
                                            }
                                        ) {
                                            Icon(tab.icon, contentDescription = tab.label, modifier = Modifier.size(20.dp))
                                        }
                                    } else {
                                        Icon(tab.icon, contentDescription = tab.label, modifier = Modifier.size(20.dp))
                                    }
                                },
                                label = { Text(tab.label, maxLines = 1) },
                                modifier = Modifier.testTag("workspace_tab_${tab.name.lowercase()}")
                            )
                        }
                    }
                }
            }
        ) { padding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) {
                if (useRail) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxHeight()
                    ) {
                        WorkspaceToolTab.entries.forEach { tab ->
                            NavigationRailItem(
                                selected = coordinator.activeTab == tab,
                                onClick = { coordinator.activeTab = tab },
                                icon = {
                                    if (tab == WorkspaceToolTab.EDITOR && coordinator.diagnosticCount > 0) {
                                        BadgedBox(
                                            badge = {
                                                Badge(containerColor = RoseError) {
                                                    Text(coordinator.diagnosticCount.coerceAtMost(99).toString())
                                                }
                                            }
                                        ) {
                                            Icon(tab.icon, contentDescription = tab.label)
                                        }
                                    } else {
                                        Icon(tab.icon, contentDescription = tab.label)
                                    }
                                },
                                label = { Text(tab.label) },
                                modifier = Modifier.testTag("workspace_rail_${tab.name.lowercase()}")
                            )
                        }
                    }
                    VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }

                Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    when (coordinator.activeTab) {
                        WorkspaceToolTab.EDITOR -> CodeEditorScreen(
                            projectId = projectId,
                            initialFilePath = coordinator.pendingFilePath,
                            jumpToLine = coordinator.pendingFileLine,
                            fileOpenNonce = coordinator.fileOpenNonce,
                            repository = container.repository,
                            storage = container.workspaceStorage,
                            indexer = container.projectIndexer,
                            analyzer = container.staticAnalyzer,
                            aiEngine = container.unifiedAiEngine,
                            settingsPrefs = container.settingsPreferences,
                            embeddedInWorkspace = true,
                            sharedTabs = coordinator.editorTabs,
                            sharedActiveIndex = coordinator.activeEditorTabIndex,
                            onActiveIndexChange = { coordinator.activeEditorTabIndex = it },
                            sharedDarkMode = coordinator.editorDarkMode,
                            onDarkModeChange = { coordinator.editorDarkMode = it },
                            sharedFontSizeSp = coordinator.editorFontSizeSp,
                            onFontSizeChange = { coordinator.editorFontSizeSp = it },
                            sharedWordWrap = coordinator.editorWordWrap,
                            onWordWrapChange = { coordinator.editorWordWrap = it },
                            onConsumePendingFile = {
                                coordinator.pendingFilePath = null
                                coordinator.pendingFileLine = null
                            },
                            onUnsavedCountChanged = { coordinator.unsavedTabsCount = it },
                            onDiagnosticsCountChanged = { coordinator.diagnosticCount = it },
                            onBack = { attemptExitToChat() },
                            onOpenFileManager = { coordinator.activeTab = WorkspaceToolTab.FILES }
                        )

                        WorkspaceToolTab.FILES -> FileManagerScreen(
                            projectId = projectId,
                            repository = container.repository,
                            storage = container.workspaceStorage,
                            embeddedInWorkspace = true,
                            onBack = { coordinator.activeTab = WorkspaceToolTab.EDITOR },
                            onOpenFileInEditor = { path -> coordinator.openFileInEditor(path) },
                            onOpenFileAtLine = { path, line -> coordinator.openFileInEditor(path, line) },
                            onFileMutated = { path -> coordinator.clearTabDirtyForPath(path) },
                            onAskAiAboutFile = { path ->
                                onAskAiInChat("Inspect and help me improve `$path` in this project.")
                            }
                        )

                        WorkspaceToolTab.PREVIEW -> PreviewScreen(
                            projectId = projectId,
                            repository = container.repository,
                            storage = container.workspaceStorage,
                            analyzer = container.staticAnalyzer,
                            blueprintParser = container.projectBlueprintParser,
                            settingsPrefs = container.settingsPreferences,
                            hardwareMonitor = container.hardwareMonitor,
                            embeddedInWorkspace = true,
                            onBack = { coordinator.activeTab = WorkspaceToolTab.EDITOR },
                            onOpenFileInEditor = { path, line -> coordinator.openFileInEditor(path, line) },
                            onTestEndpointInApi = { ep -> coordinator.openEndpointInApiManager(ep) }
                        )

                        WorkspaceToolTab.TERMINAL -> TerminalScreen(
                            projectId = projectId,
                            repository = container.repository,
                            storage = container.workspaceStorage,
                            analyzer = container.staticAnalyzer,
                            toolExecutor = container.agentToolExecutor,
                            aiEngine = container.unifiedAiEngine,
                            settingsPrefs = container.settingsPreferences,
                            valdevra = container.valdevra,
                            embeddedInWorkspace = true,
                            sharedSessions = coordinator.terminalSessions,
                            sharedActiveSessionIdx = coordinator.activeTerminalSessionIndex,
                            onActiveSessionIdxChange = { coordinator.activeTerminalSessionIndex = it },
                            onOpenFileInEditor = { path, line -> coordinator.openFileInEditor(path, line) },
                            onFileMutated = { path -> coordinator.clearTabDirtyForPath(path) },
                            onBack = { coordinator.activeTab = WorkspaceToolTab.EDITOR }
                        )

                        WorkspaceToolTab.API -> ApiManagerScreen(
                            projectId = projectId,
                            repository = container.repository,
                            storage = container.workspaceStorage,
                            pendingDraft = coordinator.consumePendingEndpoint(),
                            embeddedInWorkspace = true,
                            onBack = { coordinator.activeTab = WorkspaceToolTab.EDITOR }
                        )

                        WorkspaceToolTab.GIT -> GitScreen(
                            projectId = projectId,
                            repository = container.repository,
                            aiEngine = container.unifiedAiEngine,
                            settingsPrefs = container.settingsPreferences,
                            embeddedInWorkspace = true,
                            onOpenFileInEditor = { path -> coordinator.openFileInEditor(path) },
                            onFileDiscarded = { path -> coordinator.clearTabDirtyForPath(path) },
                            onWorkspaceRestored = { coordinator.clearAllTabsDirty() },
                            onBack = { coordinator.activeTab = WorkspaceToolTab.EDITOR }
                        )
                    }
                }
            }
        }
    }

    if (showLeaveUnsavedDialog) {
        AlertDialog(
            onDismissRequest = { showLeaveUnsavedDialog = false },
            title = { Text("Unsaved Changes") },
            text = {
                Text("You have ${coordinator.unsavedTabsCount} unsaved file(s) in the Code Editor. Leave workspace anyway?")
            },
            confirmButton = {
                TextButton(onClick = {
                    showLeaveUnsavedDialog = false
                    onBackToChat()
                }) { Text("Leave", color = RoseError) }
            },
            dismissButton = {
                TextButton(onClick = { showLeaveUnsavedDialog = false }) { Text("Stay & Save") }
            }
        )
    }
}
