package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AccountTree
import androidx.compose.material.icons.rounded.Api
import androidx.compose.material.icons.rounded.AutoAwesomeMotion
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderCopy
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.example.core.common.AppContainer
import com.example.core.common.FrameworkType
import com.example.core.common.StudioSettings
import com.example.feature.chat.ChatScreen
import com.example.feature.chat.ChatViewModel
import com.example.feature.projects.ProjectsScreen
import com.example.feature.settings.SettingsScreen
import com.example.feature.valdevra.ValdevraAgentsScreen
import com.example.feature.valdevra.ValdevraEcosystemScreen
import com.example.feature.valdevra.ValdevraWorkflowsScreen
import com.example.feature.workspace.ProjectWorkspaceScreen
import com.example.feature.workspace.WorkspaceToolTab
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.IndigoSpark
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable

@Serializable object ChatRoute
@Serializable object WorkspaceHubRoute
@Serializable object ProjectsRoute
@Serializable data class ProjectWorkspaceRoute(
    val projectId: String,
    val initialTabName: String = WorkspaceToolTab.EDITOR.name,
    val initialFilePath: String? = null,
    val initialLine: Int? = null
)
@Serializable object SettingsRoute
@Serializable object ValdevraAgentsRoute
@Serializable object ValdevraWorkflowsRoute
@Serializable object ValdevraEcosystemRoute

@Composable
fun StudioNavHost(container: AppContainer) {
    val navController = rememberNavController()
    val context = LocalContext.current

    val chatViewModel: ChatViewModel = viewModel(
        factory = ChatViewModel.Factory(
            context = context,
            repository = container.repository,
            settingsPrefs = container.settingsPreferences,
            hardwareMonitor = container.hardwareMonitor,
            aiEngine = container.unifiedAiEngine,
            builderEngine = container.autonomousBuilderEngine,
            continuousCore = container.continuousGenerationCore
        )
    )

    val settings by container.settingsPreferences.settings.collectAsStateWithLifecycle(initialValue = StudioSettings())
    val activeProjects by container.repository.activeProjects.collectAsStateWithLifecycle(initialValue = emptyList())
    val allContinuousSessions by container.continuousGenerationCore.controller.sessions.collectAsStateWithLifecycle()
    val continuousByProject = allContinuousSessions.values
        .filter { it.projectId.isNotBlank() }
        .groupBy { it.projectId }
        .mapValues { (_, list) -> list.maxBy { it.lastActivityAt } }
    val activeProjectId = settings.activeProjectId ?: activeProjects.firstOrNull()?.id

    fun navigateToWorkspace(pid: String, tab: WorkspaceToolTab, filePath: String? = null, line: Int? = null) {
        navController.navigate(ProjectWorkspaceRoute(pid, tab.name, filePath, line))
    }

    NavHost(
        navController = navController,
        startDestination = ChatRoute
    ) {
        composable<ChatRoute> {
            ChatScreen(
                viewModel = chatViewModel,
                onOpenWorkspaceHub = { navController.navigate(WorkspaceHubRoute) },
                onOpenProjectFiles = { pid -> navigateToWorkspace(pid, WorkspaceToolTab.FILES) },
                onOpenCodeEditor = { pid -> navigateToWorkspace(pid, WorkspaceToolTab.EDITOR) },
                onOpenProjectFileAtLine = { pid, path, line ->
                    navigateToWorkspace(pid, WorkspaceToolTab.EDITOR, path, line)
                },
                onOpenSettings = { navController.navigate(SettingsRoute) }
            )
        }

        composable<WorkspaceHubRoute> {
            WorkspaceHubScreen(
                projectId = activeProjectId,
                projectName = activeProjects.firstOrNull { it.id == activeProjectId }?.name,
                frameworkLabel = activeProjects.firstOrNull { it.id == activeProjectId }?.let {
                    FrameworkType.fromId(it.frameworkId).displayName
                },
                onBack = { navController.popBackStack() },
                onOpenProjects = { navController.navigate(ProjectsRoute) },
                onOpenFiles = { pid -> navigateToWorkspace(pid, WorkspaceToolTab.FILES) },
                onOpenEditor = { pid -> navigateToWorkspace(pid, WorkspaceToolTab.EDITOR) },
                onOpenTerminal = { pid -> navigateToWorkspace(pid, WorkspaceToolTab.TERMINAL) },
                onOpenApi = { pid -> navigateToWorkspace(pid, WorkspaceToolTab.API) },
                onOpenGit = { pid -> navigateToWorkspace(pid, WorkspaceToolTab.GIT) },
                onOpenPreview = { pid -> navigateToWorkspace(pid, WorkspaceToolTab.PREVIEW) },
                onOpenAgentBuilder = { navController.navigate(ValdevraAgentsRoute) },
                onOpenWorkflowBuilder = { navController.navigate(ValdevraWorkflowsRoute) },
                onOpenValdevraEcosystem = { navController.navigate(ValdevraEcosystemRoute) },
                onOpenSettings = { navController.navigate(SettingsRoute) }
            )
        }

        composable<ProjectsRoute> {
            ProjectsScreen(
                repository = container.repository,
                storage = container.workspaceStorage,
                settingsPrefs = container.settingsPreferences,
                continuousSessionsByProject = continuousByProject,
                onBack = { navController.popBackStack() },
                onOpenInChat = { pid ->
                    chatViewModel.selectActiveProject(pid)
                    navController.popBackStack(ChatRoute, inclusive = false)
                },
                onOpenStudio = { pid -> navigateToWorkspace(pid, WorkspaceToolTab.EDITOR) }
            )
        }

        composable<ProjectWorkspaceRoute> { backStackEntry ->
            val route = backStackEntry.toRoute<ProjectWorkspaceRoute>()
            val startTab = runCatching { WorkspaceToolTab.valueOf(route.initialTabName) }
                .getOrDefault(WorkspaceToolTab.EDITOR)
            ProjectWorkspaceScreen(
                projectId = route.projectId,
                initialTab = startTab,
                initialFilePath = route.initialFilePath,
                initialLine = route.initialLine,
                container = container,
                onBackToChat = {
                    chatViewModel.selectActiveProject(route.projectId)
                    navController.popBackStack(ChatRoute, inclusive = false)
                },
                onOpenProjects = { navController.navigate(ProjectsRoute) },
                onOpenSettings = { navController.navigate(SettingsRoute) },
                onAskAiInChat = { prompt ->
                    chatViewModel.selectActiveProject(route.projectId, prefillPrompt = prompt)
                    if ("continuously repair" in prompt.lowercase()) {
                        chatViewModel.setContinuousEngineMode(true)
                    }
                    navController.popBackStack(ChatRoute, inclusive = false)
                }
            )
        }

        composable<SettingsRoute> {
            SettingsScreen(
                settingsPrefs = container.settingsPreferences,
                vault = container.keystoreVault,
                hardwareMonitor = container.hardwareMonitor,
                aiEngine = container.unifiedAiEngine,
                offlineEngine = container.liteRtOfflineEngine,
                repository = container.repository,
                valdevra = container.valdevra,
                resolvedActiveProjectId = activeProjectId,
                onOpenAgentBuilder = { navController.navigate(ValdevraAgentsRoute) },
                onOpenWorkflowBuilder = { navController.navigate(ValdevraWorkflowsRoute) },
                onOpenValdevraEcosystem = { navController.navigate(ValdevraEcosystemRoute) },
                onBack = { navController.popBackStack() }
            )
        }

        composable<ValdevraAgentsRoute> {
            ValdevraAgentsScreen(
                valdevra = container.valdevra,
                activeProjectId = activeProjectId,
                onBack = { navController.popBackStack() }
            )
        }

        composable<ValdevraWorkflowsRoute> {
            ValdevraWorkflowsScreen(
                valdevra = container.valdevra,
                activeProjectId = activeProjectId,
                onBack = { navController.popBackStack() }
            )
        }

        composable<ValdevraEcosystemRoute> {
            ValdevraEcosystemScreen(
                valdevra = container.valdevra,
                activeProjectId = activeProjectId,
                usageMetricsFlow = container.repository.recentUsageMetrics,
                remoteBuildUrlFlow = remember { container.settingsPreferences.settings.map { it.remoteBuildServerUrl } },
                onOpenScaffoldedProject = { pid ->
                    chatViewModel.selectActiveProject(pid)
                    navigateToWorkspace(pid, WorkspaceToolTab.EDITOR)
                },
                onBack = { navController.popBackStack() }
            )
        }
    }
}

private data class HubToolItem(
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val accent: Color,
    val requiresProject: Boolean,
    val onClick: (String?) -> Unit
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WorkspaceHubScreen(
    projectId: String?,
    projectName: String?,
    frameworkLabel: String?,
    onBack: () -> Unit,
    onOpenProjects: () -> Unit,
    onOpenFiles: (String) -> Unit,
    onOpenEditor: (String) -> Unit,
    onOpenTerminal: (String) -> Unit,
    onOpenApi: (String) -> Unit,
    onOpenGit: (String) -> Unit,
    onOpenPreview: (String) -> Unit,
    onOpenAgentBuilder: () -> Unit,
    onOpenWorkflowBuilder: () -> Unit,
    onOpenValdevraEcosystem: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val tools = listOf(
        HubToolItem("Projects", "Manage workspaces & ZIP export", Icons.Rounded.FolderCopy, ElectricCyan, false) {
            onOpenProjects()
        },
        HubToolItem("Code Editor", "Syntax highlight, symbols & autocomplete", Icons.Rounded.Code, IndigoSpark, true) {
            it?.let(onOpenEditor)
        },
        HubToolItem("File Explorer", "Tree, grep, history & bulk ops", Icons.Rounded.Folder, AmberWarning, true) {
            it?.let(onOpenFiles)
        },
        HubToolItem("Live Preview", "Device frames, blueprints & build check", Icons.Rounded.PlayCircle, EmeraldSuccess, true) {
            it?.let(onOpenPreview)
        },
        HubToolItem("Terminal", "Sandboxed CLI, lint & git", Icons.Rounded.Terminal, ElectricCyan, true) {
            it?.let(onOpenTerminal)
        },
        HubToolItem("API Manager", "HTTP tester, OpenAPI & secrets", Icons.Rounded.Api, IndigoSpark, true) {
            it?.let(onOpenApi)
        },
        HubToolItem("Git Control", "Branches, diffs & snapshots", Icons.Rounded.AccountTree, EmeraldSuccess, true) {
            it?.let(onOpenGit)
        },
        HubToolItem("Agent Studio", "Build, version & evaluate Valdevra agents", Icons.Rounded.SmartToy, IndigoSpark, false) {
            onOpenAgentBuilder()
        },
        HubToolItem("Workflow Studio", "24-node DAG designer & approval gates", Icons.Rounded.AutoAwesomeMotion, ElectricCyan, false) {
            onOpenWorkflowBuilder()
        },
        HubToolItem("SDK Ecosystem", "Plugins, memory, security & templates", Icons.Rounded.Extension, EmeraldSuccess, false) {
            onOpenValdevraEcosystem()
        },
        HubToolItem("Settings & SDK", "AI providers, Valdevra SDK & device profile", Icons.Rounded.Settings, AmberWarning, false) {
            onOpenSettings()
        }
    )

    Scaffold(
        contentWindowInsets = WindowInsets.navigationBars,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Developer Workspace", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = if (projectName != null) "$projectName · ${frameworkLabel.orEmpty()}" else "Select or create a project",
                            style = MaterialTheme.typography.labelSmall,
                            color = ElectricCyan
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back to chat")
                    }
                }
            )
        }
    ) { padding ->
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 160.dp),
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(tools) { tool ->
                val enabled = !tool.requiresProject || projectId != null
                val cardTag = "hub_card_" + tool.title.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_')
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(124.dp)
                        .testTag(cardTag)
                        .clickable(enabled = enabled) { tool.onClick(projectId) },
                    shape = MaterialTheme.shapes.large,
                    color = if (enabled) MaterialTheme.colorScheme.surfaceContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        Icon(
                            imageVector = tool.icon,
                            contentDescription = null,
                            tint = if (enabled) tool.accent else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                            modifier = Modifier.size(28.dp)
                        )
                        Column {
                            Text(
                                text = tool.title,
                                style = MaterialTheme.typography.titleSmall,
                                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = if (enabled) tool.subtitle else "Create or open a project first",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2
                            )
                        }
                    }
                }
            }
        }
    }
}
