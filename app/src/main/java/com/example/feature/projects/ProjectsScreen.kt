package com.example.feature.projects

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Unarchive
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.agent.BackgroundBackupWorker
import com.example.core.agent.ProjectScaffolder
import com.example.core.agent.continuous.ContinuousGenerationSession
import com.example.core.agent.continuous.ExecutionState
import com.example.core.common.FrameworkCategory
import com.example.core.common.FrameworkType
import com.example.core.common.SettingsPreferences
import com.example.core.database.ProjectEntity
import com.example.core.database.StudioRepository
import com.example.core.storage.WorkspaceStorage
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.RoseError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ProjectsScreen(
    repository: StudioRepository,
    storage: WorkspaceStorage,
    settingsPrefs: SettingsPreferences,
    continuousSessionsByProject: Map<String, ContinuousGenerationSession> = emptyMap(),
    onBack: () -> Unit,
    onOpenInChat: (String) -> Unit,
    onOpenStudio: (String) -> Unit
) {
    val allProjects by repository.allProjects.collectAsStateWithLifecycle(initialValue = emptyList())
    val settings by settingsPrefs.settings.collectAsStateWithLifecycle(
        initialValue = com.example.core.common.StudioSettings()
    )

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var searchQuery by remember { mutableStateOf("") }
    var showArchived by remember { mutableStateOf(false) }
    var showCreateDialog by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<ProjectEntity?>(null) }
    var deleteTarget by remember { mutableStateOf<ProjectEntity?>(null) }
    var pendingExportProjectId by remember { mutableStateOf<String?>(null) }

    val projectSizes = remember { mutableStateMapOf<String, Long>() }

    LaunchedEffect(allProjects) {
        allProjects.forEach { proj ->
            projectSizes[proj.id] = storage.getProjectStorageBytes(proj.id)
        }
    }

    val exportZipLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri: Uri? ->
        val pid = pendingExportProjectId
        if (uri != null && pid != null) {
            scope.launch {
                val count = withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        storage.exportProjectZip(pid, out)
                    } ?: 0
                }
                snackbarHostState.showSnackbar("Exported $count project files to ZIP (secrets excluded).")
            }
        }
        pendingExportProjectId = null
    }

    val importZipLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val rawZipName = withContext(Dispatchers.IO) {
                    context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0 && cursor.moveToFirst()) cursor.getString(idx) else null
                    }
                }?.replace(Regex("\\.zip$", RegexOption.IGNORE_CASE), "")?.trim()?.ifBlank { null } ?: "Imported Project"

                val proj = repository.createProject(
                    name = rawZipName,
                    description = "Imported from $rawZipName.zip",
                    framework = FrameworkType.KOTLIN_COMPOSE
                )
                val count = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        storage.importProjectZip(proj.id, input)
                    } ?: 0
                }
                if (count == 0) {
                    repository.deleteProject(proj.id)
                    snackbarHostState.showSnackbar("No valid workspace files found in selected ZIP.")
                    return@launch
                }
                val detectedFramework = withContext(Dispatchers.IO) {
                    val importedFiles = storage.listSourcePaths(proj.id)
                    detectImportedFramework(proj.id, importedFiles, storage)
                }
                if (detectedFramework != FrameworkType.KOTLIN_COMPOSE) {
                    repository.updateProject(
                        proj.copy(
                            frameworkId = detectedFramework.id,
                            language = detectedFramework.language,
                            packageManager = detectedFramework.packageManager.command
                        )
                    )
                }
                repository.initGit(proj.id)
                settingsPrefs.setActiveProjectId(proj.id)
                snackbarHostState.showSnackbar("Imported $count files into '${proj.name}' (${detectedFramework.displayName}).")
            }
        }
    }

    val filtered = remember(allProjects, searchQuery, showArchived) {
        allProjects.filter { p ->
            (showArchived || !p.isArchived) &&
                (searchQuery.isBlank() ||
                    p.name.contains(searchQuery, ignoreCase = true) ||
                    p.language.contains(searchQuery, ignoreCase = true) ||
                    p.frameworkId.contains(searchQuery, ignoreCase = true))
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets.navigationBars,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text("Projects (${filtered.size})") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(
                        onClick = { importZipLauncher.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) },
                        modifier = Modifier.testTag("import_zip_project_button")
                    ) {
                        Icon(Icons.Rounded.Download, contentDescription = "Import ZIP")
                    }
                }
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = { showCreateDialog = true },
                containerColor = ElectricCyan,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.testTag("create_project_fab")
            ) {
                Icon(Icons.Rounded.Add, contentDescription = "Create Project")
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp)
        ) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Search projects, frameworks, languages...") },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = !showArchived,
                    onClick = { showArchived = false },
                    label = { Text("Active") }
                )
                FilterChip(
                    selected = showArchived,
                    onClick = { showArchived = true },
                    label = { Text("Include Archived") }
                )
            }
            Spacer(Modifier.height(8.dp))

            if (filtered.isEmpty()) {
                Surface(
                    modifier = Modifier.fillMaxWidth().padding(top = 24.dp),
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainerLow
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(40.dp), tint = ElectricCyan)
                        Spacer(Modifier.height(10.dp))
                        Text("No projects yet", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Describe an app in Chat or tap + to create a multi-framework workspace.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 84.dp)
                ) {
                    items(filtered, key = { it.id }) { proj ->
                        ProjectRowCard(
                            project = proj,
                            isActive = proj.id == settings.activeProjectId,
                            sizeBytes = projectSizes[proj.id] ?: 0L,
                            continuousSession = continuousSessionsByProject[proj.id],
                            onOpenStudio = {
                                scope.launch { settingsPrefs.setActiveProjectId(proj.id) }
                                onOpenStudio(proj.id)
                            },
                            onOpenInChat = {
                                scope.launch { settingsPrefs.setActiveProjectId(proj.id) }
                                onOpenInChat(proj.id)
                            },
                            onRename = { renameTarget = proj },
                            onDuplicate = {
                                scope.launch {
                                    val copy = repository.duplicateProject(proj.id)
                                    if (copy != null) {
                                        snackbarHostState.showSnackbar("Duplicated as '${copy.name}'")
                                    }
                                }
                            },
                            onToggleArchive = {
                                scope.launch { repository.archiveProject(proj.id, !proj.isArchived) }
                            },
                            onBackup = {
                                BackgroundBackupWorker.enqueue(context, proj.id, proj.name)
                                scope.launch {
                                    snackbarHostState.showSnackbar("Background ZIP backup scheduled via WorkManager.")
                                }
                            },
                            onExportZip = {
                                pendingExportProjectId = proj.id
                                exportZipLauncher.launch("${proj.name.replace(' ', '_')}.zip")
                            },
                            onDelete = { deleteTarget = proj }
                        )
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        CreateProjectDialog(
            onDismiss = { showCreateDialog = false },
            onCreate = { name, desc, fw ->
                scope.launch {
                    val proj = repository.createProject(name, desc, fw)
                    ProjectScaffolder.defaultDirectories(fw).forEach { dir ->
                        storage.createFolder(proj.id, dir)
                    }
                    val (ciPath, ciContent) = ProjectScaffolder.ciWorkflowFile(fw, name)
                    storage.writeFile(proj.id, ciPath, ciContent)
                    repository.initGit(proj.id)
                    settingsPrefs.setActiveProjectId(proj.id)
                    showCreateDialog = false
                    onOpenStudio(proj.id)
                }
            }
        )
    }

    renameTarget?.let { target ->
        var editedName by remember(target.id) { mutableStateOf(target.name) }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Rename Project") },
            text = {
                OutlinedTextField(
                    value = editedName,
                    onValueChange = { editedName = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (editedName.isNotBlank()) {
                        scope.launch { repository.renameProject(target.id, editedName) }
                        renameTarget = null
                    }
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text("Cancel") }
            }
        )
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Delete '${target.name}'?") },
            text = { Text("This permanently deletes all workspace files, commits, and project metadata.") },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        repository.deleteProject(target.id)
                        if (settings.activeProjectId == target.id) {
                            settingsPrefs.setActiveProjectId(null)
                        }
                    }
                    deleteTarget = null
                }) { Text("Delete", color = RoseError) }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun ProjectRowCard(
    project: ProjectEntity,
    isActive: Boolean,
    sizeBytes: Long,
    continuousSession: ContinuousGenerationSession? = null,
    onOpenStudio: () -> Unit,
    onOpenInChat: () -> Unit,
    onRename: () -> Unit,
    onDuplicate: () -> Unit,
    onToggleArchive: () -> Unit,
    onBackup: () -> Unit,
    onExportZip: () -> Unit,
    onDelete: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val fw = FrameworkType.fromId(project.frameworkId)
    val dateStr = remember(project.updatedAt) {
        SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date(project.updatedAt))
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpenStudio),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = if (isActive) BorderStroke(1.dp, ElectricCyan) else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = project.name,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (project.isArchived) {
                            Spacer(Modifier.width(8.dp))
                            Text("Archived", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Text(
                        text = "${fw.displayName} • ${project.language} • ${sizeBytes / 1024} KB",
                        style = MaterialTheme.typography.labelSmall,
                        color = ElectricCyan
                    )
                }

                IconButton(onClick = { menuExpanded = true }) {
                    Icon(Icons.Rounded.MoreVert, contentDescription = "Project actions")
                }
                DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                    DropdownMenuItem(
                        text = { Text("Rename") },
                        leadingIcon = { Icon(Icons.Rounded.DriveFileRenameOutline, null) },
                        onClick = { menuExpanded = false; onRename() }
                    )
                    DropdownMenuItem(
                        text = { Text("Duplicate") },
                        leadingIcon = { Icon(Icons.Rounded.ContentCopy, null) },
                        onClick = { menuExpanded = false; onDuplicate() }
                    )
                    DropdownMenuItem(
                        text = { Text("Export ZIP") },
                        leadingIcon = { Icon(Icons.Rounded.Upload, null) },
                        onClick = { menuExpanded = false; onExportZip() }
                    )
                    DropdownMenuItem(
                        text = { Text("Backup Now") },
                        leadingIcon = { Icon(Icons.Rounded.Backup, null) },
                        onClick = { menuExpanded = false; onBackup() }
                    )
                    DropdownMenuItem(
                        text = { Text(if (project.isArchived) "Unarchive" else "Archive") },
                        leadingIcon = { Icon(if (project.isArchived) Icons.Rounded.Unarchive else Icons.Rounded.Archive, null) },
                        onClick = { menuExpanded = false; onToggleArchive() }
                    )
                    DropdownMenuItem(
                        text = { Text("Delete", color = RoseError) },
                        leadingIcon = { Icon(Icons.Rounded.Delete, null, tint = RoseError) },
                        onClick = { menuExpanded = false; onDelete() }
                    )
                }
            }

            if (project.description.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = project.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (continuousSession != null) {
                Spacer(Modifier.height(6.dp))
                val sessionTint = when (continuousSession.state) {
                    ExecutionState.COMPLETED -> EmeraldSuccess
                    ExecutionState.FAILED -> RoseError
                    ExecutionState.WAITING_FOR_APPROVAL, ExecutionState.PAUSED -> AmberWarning
                    else -> ElectricCyan
                }
                val evalLabel = continuousSession.completionEvaluation?.let {
                    "${it.classification.label} (${it.completionPercent}%)"
                } ?: "${continuousSession.state.name} · Ckpt v${continuousSession.checkpointVersion}"
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = sessionTint.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, sessionTint.copy(alpha = 0.45f)),
                    modifier = Modifier.testTag("project_continuous_badge_${project.id}")
                ) {
                    Text(
                        text = "Continuous Engine: $evalLabel",
                        style = MaterialTheme.typography.labelSmall,
                        color = sessionTint,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "Branch: ${project.gitBranch} · $dateStr",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onOpenInChat) { Text("Chat") }
                TextButton(onClick = onOpenStudio) { Text("Open Studio") }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CreateProjectDialog(
    onDismiss: () -> Unit,
    onCreate: (String, String, FrameworkType) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var desc by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf(FrameworkCategory.ANDROID) }
    var selectedFramework by remember { mutableStateOf(FrameworkType.KOTLIN_COMPOSE) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Create Project Workspace") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Project name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = desc,
                    onValueChange = { desc = it },
                    label = { Text("Description (optional)") },
                    maxLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
                Text("Category", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FrameworkCategory.entries.forEach { cat ->
                        InputChip(
                            selected = cat == selectedCategory,
                            onClick = {
                                selectedCategory = cat
                                selectedFramework = FrameworkType.entries.first { it.category == cat }
                            },
                            label = { Text(cat.label) }
                        )
                    }
                }
                Text("Framework", style = MaterialTheme.typography.labelMedium)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    FrameworkType.entries.filter { it.category == selectedCategory }.forEach { fw ->
                        InputChip(
                            selected = fw == selectedFramework,
                            onClick = { selectedFramework = fw },
                            label = { Text(fw.displayName) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (name.isNotBlank()) {
                    onCreate(name.trim(), desc.trim(), selectedFramework)
                }
            }) { Text("Create") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

private suspend fun detectImportedFramework(
    projectId: String,
    paths: List<String>,
    storage: WorkspaceStorage
): FrameworkType {
    val lowerPaths = paths.map { it.lowercase() }
    if (lowerPaths.any { it.endsWith("pubspec.yaml") }) return FrameworkType.FLUTTER
    if (lowerPaths.any { it.endsWith("cargo.toml") }) return FrameworkType.RUST
    if (lowerPaths.any { it.endsWith("go.mod") }) return FrameworkType.GO
    if (lowerPaths.any { it.endsWith("composer.json") }) return FrameworkType.PHP_LARAVEL
    if (lowerPaths.any { it.endsWith("requirements.txt") || it.endsWith("pyproject.toml") }) {
        val req = paths.firstOrNull {
            val l = it.lowercase()
            l.endsWith("requirements.txt") || l.endsWith("pyproject.toml")
        }
            ?.let { storage.readFile(projectId, it, maxChars = 4000).lowercase() }
            .orEmpty()
        return when {
            "django" in req -> FrameworkType.DJANGO
            "flask" in req -> FrameworkType.FLASK
            else -> FrameworkType.PYTHON_FASTAPI
        }
    }
    if (lowerPaths.any { it.endsWith("package.json") }) {
        val pkgPath = paths.first { it.lowercase().endsWith("package.json") }
        val pkg = storage.readFile(projectId, pkgPath, maxChars = 6000).lowercase()
        return when {
            "\"next\"" in pkg -> FrameworkType.NEXTJS
            "\"nuxt\"" in pkg -> FrameworkType.NUXT
            "\"astro\"" in pkg -> FrameworkType.ASTRO
            "\"@angular/core\"" in pkg -> FrameworkType.ANGULAR
            "\"vue\"" in pkg -> FrameworkType.VUE
            "\"svelte\"" in pkg -> FrameworkType.SVELTE
            "\"solid-js\"" in pkg -> FrameworkType.SOLIDJS
            "\"@nestjs/core\"" in pkg -> FrameworkType.NESTJS
            "\"fastify\"" in pkg -> FrameworkType.FASTIFY
            "\"react-native\"" in pkg -> FrameworkType.REACT_NATIVE
            "\"react\"" in pkg -> FrameworkType.REACT
            "\"express\"" in pkg -> FrameworkType.NODE_EXPRESS
            else -> FrameworkType.VANILLA_WEB
        }
    }
    if (lowerPaths.any { it.endsWith("index.html") }) return FrameworkType.VANILLA_WEB
    if (lowerPaths.any { it.endsWith(".java") } && lowerPaths.none { it.endsWith(".kt") }) return FrameworkType.ANDROID_JAVA
    return FrameworkType.KOTLIN_COMPOSE
}
