package com.example.feature.filemanager

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.DriveFileMove
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.CheckBoxOutlineBlank
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.UnfoldLess
import androidx.compose.material.icons.rounded.UnfoldMore
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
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
import androidx.compose.runtime.mutableLongStateOf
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
import com.example.core.database.StudioRepository
import com.example.core.storage.FileSearchHit
import com.example.core.storage.FileVersionSnapshot
import com.example.core.storage.WorkspaceFileNode
import com.example.core.storage.WorkspaceStorage
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.RoseError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class FileTemplateOption(
    val label: String,
    val suggestedPath: String,
    val content: String
)

private val starterTemplates = listOf(
    FileTemplateOption("Blank", "", ""),
    FileTemplateOption(
        "Compose Screen",
        "src/ui/NewScreen.kt",
        """
        package com.example.ui

        import androidx.compose.foundation.layout.Column
        import androidx.compose.foundation.layout.padding
        import androidx.compose.material3.MaterialTheme
        import androidx.compose.material3.Text
        import androidx.compose.runtime.Composable
        import androidx.compose.ui.Modifier
        import androidx.compose.ui.unit.dp

        @Composable
        fun NewScreen(modifier: Modifier = Modifier) {
            Column(modifier = modifier.padding(16.dp)) {
                Text("New Screen", style = MaterialTheme.typography.headlineSmall)
            }
        }
        """.trimIndent()
    ),
    FileTemplateOption(
        "Room Entity & DAO",
        "app/src/main/java/com/example/data/ItemEntity.kt",
        """
        package com.example.data

        import androidx.room.Dao
        import androidx.room.Entity
        import androidx.room.Insert
        import androidx.room.OnConflictStrategy
        import androidx.room.PrimaryKey
        import androidx.room.Query
        import kotlinx.coroutines.flow.Flow

        @Entity(tableName = "items")
        data class ItemEntity(
            @PrimaryKey val id: String,
            val title: String
        )

        @Dao
        interface ItemDao {
            @Query("SELECT * FROM items")
            fun observeAll(): Flow<List<ItemEntity>>

            @Insert(onConflict = OnConflictStrategy.REPLACE)
            suspend fun upsert(item: ItemEntity)
        }
        """.trimIndent()
    ),
    FileTemplateOption(
        "Kotlin ViewModel",
        "app/src/main/java/com/example/viewmodel/MainViewModel.kt",
        """
        package com.example.viewmodel

        import androidx.lifecycle.ViewModel
        import kotlinx.coroutines.flow.MutableStateFlow
        import kotlinx.coroutines.flow.StateFlow
        import kotlinx.coroutines.flow.asStateFlow

        data class MainUiState(
            val isLoading: Boolean = false,
            val items: List<String> = emptyList(),
            val errorMessage: String? = null
        )

        class MainViewModel : ViewModel() {
            private val _uiState = MutableStateFlow(MainUiState())
            val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()
        }
        """.trimIndent()
    ),
    FileTemplateOption(
        "AndroidManifest.xml",
        "app/src/main/AndroidManifest.xml",
        """
        <?xml version="1.0" encoding="utf-8"?>
        <manifest xmlns:android="http://schemas.android.com/apk/res/android">
            <application
                android:allowBackup="false"
                android:label="@string/app_name">
                <activity
                    android:name=".MainActivity"
                    android:exported="true">
                    <intent-filter>
                        <action android:name="android.intent.action.MAIN" />
                        <category android:name="android.intent.category.LAUNCHER" />
                    </intent-filter>
                </activity>
            </application>
        </manifest>
        """.trimIndent()
    ),
    FileTemplateOption(
        "strings.xml",
        "app/src/main/res/values/strings.xml",
        """
        <resources>
            <string name="app_name">MyAndroidApp</string>
        </resources>
        """.trimIndent()
    ),
    FileTemplateOption(
        ".gitignore",
        ".gitignore",
        """
        .env
        .gradle/
        build/
        app/build/
        local.properties
        *.keystore
        *.jks
        *.log
        """.trimIndent()
    ),
    FileTemplateOption(
        "Unit Test",
        "src/test/AppLogicTest.kt",
        """
        import org.junit.Assert.assertTrue
        import org.junit.Test

        class AppLogicTest {
            @Test
            fun `sample verification`() {
                assertTrue(true)
            }
        }
        """.trimIndent()
    )
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun FileManagerScreen(
    projectId: String,
    repository: StudioRepository,
    storage: WorkspaceStorage,
    embeddedInWorkspace: Boolean = false,
    onBack: () -> Unit,
    onOpenFileInEditor: (String) -> Unit,
    onOpenFileAtLine: (String, Int) -> Unit = { path, _ -> onOpenFileInEditor(path) },
    onFileMutated: (String) -> Unit = {},
    onAskAiAboutFile: (String) -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var nodes by remember { mutableStateOf<List<WorkspaceFileNode>>(emptyList()) }
    var storageBytes by remember { mutableLongStateOf(0L) }
    var searchQuery by remember { mutableStateOf("") }
    var contentSearchMode by remember { mutableStateOf(false) }
    var contentHits by remember { mutableStateOf<List<FileSearchHit>>(emptyList()) }
    var collapsedFolders by remember { mutableStateOf<Set<String>>(emptySet()) }

    var multiSelectMode by remember { mutableStateOf(false) }
    var selectedPaths by remember { mutableStateOf<Set<String>>(emptySet()) }
    var clipboardCopyPath by remember { mutableStateOf<String?>(null) }

    var showNewFileDialog by remember { mutableStateOf(false) }
    var showNewFolderDialog by remember { mutableStateOf(false) }
    var renameNode by remember { mutableStateOf<WorkspaceFileNode?>(null) }
    var moveNode by remember { mutableStateOf<WorkspaceFileNode?>(null) }
    var historyTargetPath by remember { mutableStateOf<String?>(null) }
    var historySnapshots by remember { mutableStateOf<List<FileVersionSnapshot>>(emptyList()) }
    var deleteConfirmNode by remember { mutableStateOf<WorkspaceFileNode?>(null) }
    var showBulkDeleteConfirm by remember { mutableStateOf(false) }

    suspend fun refresh() {
        nodes = storage.listFilesFlat(projectId)
        storageBytes = storage.getProjectStorageBytes(projectId)
        if (contentSearchMode && searchQuery.length >= 2) {
            contentHits = storage.searchInsideFiles(projectId, searchQuery)
        }
    }

    LaunchedEffect(projectId) { refresh() }

    LaunchedEffect(searchQuery, contentSearchMode) {
        if (contentSearchMode && searchQuery.length >= 2) {
            contentHits = storage.searchInsideFiles(projectId, searchQuery)
        } else {
            contentHits = emptyList()
        }
    }

    val importFileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val (resolvedName, content) = withContext(Dispatchers.IO) {
                    val name = resolveSafDisplayName(context, uri)
                        ?: "imported_${System.currentTimeMillis()}.txt"
                    val body = context.contentResolver.openInputStream(uri)?.use {
                        it.bufferedReader().readText()
                    }.orEmpty()
                    name to body
                }
                storage.writeFile(projectId, resolvedName, content)
                repository.logAudit(projectId, "import_file", resolvedName, "${content.length} chars", "OK")
                refresh()
                snackbarHostState.showSnackbar("Imported $resolvedName")
            }
        }
    }

    val exportZipLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val count = withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        storage.exportProjectZip(projectId, out)
                    } ?: 0
                }
                snackbarHostState.showSnackbar("Exported $count files to ZIP")
            }
        }
    }

    val visibleNodes = remember(nodes, searchQuery, contentSearchMode, collapsedFolders) {
        if (contentSearchMode) emptyList()
        else if (searchQuery.isNotBlank()) {
            nodes.filter { it.relativePath.contains(searchQuery, ignoreCase = true) }
        } else {
            nodes.filter { node ->
                val parts = node.relativePath.split('/')
                var hiddenByCollapsed = false
                for (i in 1 until parts.size) {
                    val ancestor = parts.take(i).joinToString("/")
                    if (ancestor in collapsedFolders) {
                        hiddenByCollapsed = true
                        break
                    }
                }
                !hiddenByCollapsed
            }
        }
    }

    val allFolders = remember(nodes) { nodes.filter { it.isDirectory }.map { it.relativePath }.toSet() }

    Scaffold(
        contentWindowInsets = if (embeddedInWorkspace) WindowInsets(0, 0, 0, 0) else WindowInsets.navigationBars,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            if (!embeddedInWorkspace) {
                TopAppBar(
                    title = {
                        Column {
                            Text("File Explorer", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "${nodes.count { !it.isDirectory }} files · ${storageBytes / 1024} KB",
                                style = MaterialTheme.typography.labelSmall,
                                color = ElectricCyan
                            )
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                        }
                    },
                    actions = {
                        FileManagerActionIcons(
                            multiSelectMode = multiSelectMode,
                            selectedCount = selectedPaths.size,
                            onDeleteSelected = { showBulkDeleteConfirm = true },
                            onNewFile = { showNewFileDialog = true },
                            onNewFolder = { showNewFolderDialog = true },
                            onExportZip = { exportZipLauncher.launch("${projectId}.zip") }
                        )
                    }
                )
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 14.dp)
        ) {
            if (embeddedInWorkspace) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "${nodes.count { !it.isDirectory }} files · ${allFolders.size} folders · ${storageBytes / 1024} KB",
                        style = MaterialTheme.typography.labelSmall,
                        color = ElectricCyan,
                        modifier = Modifier.weight(1f)
                    )
                    FileManagerActionIcons(
                        multiSelectMode = multiSelectMode,
                        selectedCount = selectedPaths.size,
                        onDeleteSelected = { showBulkDeleteConfirm = true },
                        onNewFile = { showNewFileDialog = true },
                        onNewFolder = { showNewFolderDialog = true },
                        onExportZip = { exportZipLauncher.launch("${projectId}.zip") }
                    )
                }
            }

            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text(if (contentSearchMode) "Search inside files..." else "Filter files by path...") },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("fm_search_input")
            )
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterChip(
                    selected = !contentSearchMode,
                    onClick = { contentSearchMode = false },
                    label = { Text("Tree") }
                )
                FilterChip(
                    selected = contentSearchMode,
                    onClick = { contentSearchMode = true },
                    label = { Text("Grep Content") }
                )
                FilterChip(
                    selected = multiSelectMode,
                    onClick = {
                        multiSelectMode = !multiSelectMode
                        if (!multiSelectMode) selectedPaths = emptySet()
                    },
                    label = { Text("Select") }
                )
                if (!contentSearchMode && allFolders.isNotEmpty()) {
                    val anyExpanded = collapsedFolders.size < allFolders.size
                    TextButton(onClick = {
                        collapsedFolders = if (anyExpanded) allFolders else emptySet()
                    }) {
                        Icon(
                            if (anyExpanded) Icons.Rounded.UnfoldLess else Icons.Rounded.UnfoldMore,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(if (anyExpanded) "Collapse" else "Expand")
                    }
                }
                TextButton(onClick = { importFileLauncher.launch(arrayOf("*/*")) }) {
                    Text("Import")
                }
                clipboardCopyPath?.let { clip ->
                    TextButton(onClick = {
                        scope.launch {
                            val ok = storage.copyPath(projectId, clip, "")
                            if (ok) {
                                clipboardCopyPath = null
                                refresh()
                                snackbarHostState.showSnackbar("Pasted $clip to root")
                            } else {
                                snackbarHostState.showSnackbar("Could not paste $clip to root")
                            }
                        }
                    }) {
                        Text("Paste", color = ElectricCyan)
                    }
                }
            }
            Spacer(Modifier.height(6.dp))

            if (contentSearchMode) {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    contentPadding = PaddingValues(bottom = 24.dp)
                ) {
                    items(contentHits) { hit ->
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onOpenFileAtLine(hit.relativePath, hit.lineNumber) },
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.surfaceContainerLow
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Text(
                                    "${hit.relativePath}:${hit.lineNumber}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ElectricCyan
                                )
                                Text(
                                    hit.linePreview,
                                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    contentPadding = PaddingValues(bottom = 24.dp)
                ) {
                    items(visibleNodes, key = { it.relativePath }) { node ->
                        val isCollapsed = node.isDirectory && node.relativePath in collapsedFolders
                        FileNodeRow(
                            node = node,
                            isCollapsed = isCollapsed,
                            multiSelectMode = multiSelectMode,
                            isSelected = node.relativePath in selectedPaths,
                            onClick = {
                                if (multiSelectMode) {
                                    selectedPaths = if (node.relativePath in selectedPaths) {
                                        selectedPaths - node.relativePath
                                    } else {
                                        selectedPaths + node.relativePath
                                    }
                                } else if (node.isDirectory) {
                                    collapsedFolders = if (isCollapsed) {
                                        collapsedFolders - node.relativePath
                                    } else {
                                        collapsedFolders + node.relativePath
                                    }
                                } else {
                                    onOpenFileInEditor(node.relativePath)
                                }
                            },
                            onRename = { renameNode = node },
                            onMove = { moveNode = node },
                            onDuplicate = {
                                scope.launch {
                                    storage.duplicateFile(projectId, node.relativePath)
                                    refresh()
                                }
                            },
                            onCopy = { clipboardCopyPath = node.relativePath },
                            onPasteIntoFolder = if (node.isDirectory && clipboardCopyPath != null) {
                                {
                                    scope.launch {
                                        val ok = storage.copyPath(projectId, clipboardCopyPath!!, node.relativePath)
                                        if (ok) {
                                            clipboardCopyPath = null
                                            refresh()
                                            snackbarHostState.showSnackbar("Pasted into ${node.relativePath}")
                                        } else {
                                            snackbarHostState.showSnackbar("Could not paste into ${node.relativePath}")
                                        }
                                    }
                                }
                            } else null,
                            onHistory = {
                                historyTargetPath = node.relativePath
                                scope.launch {
                                    historySnapshots = storage.getFileHistory(projectId, node.relativePath)
                                }
                            },
                            onAskAi = { onAskAiAboutFile(node.relativePath) },
                            onDelete = { deleteConfirmNode = node }
                        )
                    }
                }
            }
        }
    }

    if (showNewFileDialog) {
        var path by remember { mutableStateOf("") }
        var lastSuggestedPath by remember { mutableStateOf("") }
        var selectedTemplate by remember { mutableStateOf(starterTemplates.first()) }
        AlertDialog(
            onDismissRequest = { showNewFileDialog = false },
            title = { Text("Create File") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = path,
                        onValueChange = { path = it },
                        label = { Text("Relative path (e.g. src/Utils.kt)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text("Starter Template", style = MaterialTheme.typography.labelMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        starterTemplates.forEach { tpl ->
                            InputChip(
                                selected = selectedTemplate.label == tpl.label,
                                onClick = {
                                    selectedTemplate = tpl
                                    if (tpl.suggestedPath.isNotBlank() && (path.isBlank() || path == lastSuggestedPath)) {
                                        path = tpl.suggestedPath
                                        lastSuggestedPath = tpl.suggestedPath
                                    }
                                },
                                label = { Text(tpl.label) }
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (path.isNotBlank()) {
                        scope.launch {
                            storage.writeFile(projectId, path.trim(), selectedTemplate.content)
                            refresh()
                            showNewFileDialog = false
                            onOpenFileInEditor(path.trim())
                        }
                    }
                }) { Text("Create") }
            },
            dismissButton = { TextButton(onClick = { showNewFileDialog = false }) { Text("Cancel") } }
        )
    }

    if (showNewFolderDialog) {
        var path by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showNewFolderDialog = false },
            title = { Text("Create Folder") },
            text = {
                OutlinedTextField(
                    value = path,
                    onValueChange = { path = it },
                    label = { Text("Folder path (e.g. src/models)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (path.isNotBlank()) {
                        scope.launch {
                            val ok = storage.createFolder(projectId, path.trim())
                            refresh()
                            showNewFolderDialog = false
                            if (!ok) snackbarHostState.showSnackbar("Folder already exists or invalid path")
                        }
                    }
                }) { Text("Create") }
            },
            dismissButton = { TextButton(onClick = { showNewFolderDialog = false }) { Text("Cancel") } }
        )
    }

    renameNode?.let { target ->
        var newPath by remember(target.relativePath) { mutableStateOf(target.relativePath) }
        AlertDialog(
            onDismissRequest = { renameNode = null },
            title = { Text("Rename") },
            text = {
                OutlinedTextField(
                    value = newPath,
                    onValueChange = { newPath = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (newPath.isNotBlank() && newPath != target.relativePath) {
                        scope.launch {
                            val ok = storage.renameOrMove(projectId, target.relativePath, newPath.trim())
                            refresh()
                            renameNode = null
                            if (!ok) snackbarHostState.showSnackbar("Rename failed: destination already exists or invalid")
                        }
                    }
                }) { Text("Rename") }
            },
            dismissButton = { TextButton(onClick = { renameNode = null }) { Text("Cancel") } }
        )
    }

    moveNode?.let { target ->
        var destPath by remember(target.relativePath) { mutableStateOf(target.relativePath) }
        AlertDialog(
            onDismissRequest = { moveNode = null },
            title = { Text("Move '${target.name}'") },
            text = {
                OutlinedTextField(
                    value = destPath,
                    onValueChange = { destPath = it },
                    label = { Text("Destination relative path") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        val ok = storage.renameOrMove(projectId, target.relativePath, destPath.trim())
                        refresh()
                        moveNode = null
                        if (!ok) snackbarHostState.showSnackbar("Move failed: destination already exists or invalid")
                    }
                }) { Text("Move") }
            },
            dismissButton = { TextButton(onClick = { moveNode = null }) { Text("Cancel") } }
        )
    }

    historyTargetPath?.let { path ->
        val fmt = remember { SimpleDateFormat("MMM d HH:mm:ss", Locale.getDefault()) }
        var previewVersionId by remember(path) { mutableStateOf<String?>(null) }
        var previewText by remember(path) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { historyTargetPath = null },
            title = { Text("History: $path") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (historySnapshots.isEmpty()) {
                        Text("No prior versions saved yet for this file.", style = MaterialTheme.typography.bodySmall)
                    } else {
                        historySnapshots.forEach { snap ->
                            val isPreviewing = previewVersionId == snap.versionId
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(fmt.format(Date(snap.timestamp)), style = MaterialTheme.typography.labelMedium)
                                            Text("${snap.sizeBytes} bytes", style = MaterialTheme.typography.labelSmall)
                                        }
                                        TextButton(onClick = {
                                            if (isPreviewing) {
                                                previewVersionId = null
                                            } else {
                                                scope.launch {
                                                    previewText = storage.readFileSnapshotContent(projectId, path, snap.versionId)
                                                    previewVersionId = snap.versionId
                                                }
                                            }
                                        }) {
                                            Text(if (isPreviewing) "Hide" else "Preview")
                                        }
                                        TextButton(onClick = {
                                            scope.launch {
                                                val ok = storage.restoreFileSnapshot(projectId, path, snap.versionId)
                                                if (ok) onFileMutated(path)
                                                refresh()
                                                historyTargetPath = null
                                                snackbarHostState.showSnackbar(if (ok) "Restored $path" else "Restore failed")
                                            }
                                        }) {
                                            Icon(Icons.Rounded.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("Restore")
                                        }
                                    }
                                    if (isPreviewing) {
                                        Surface(
                                            shape = MaterialTheme.shapes.extraSmall,
                                            color = MaterialTheme.colorScheme.background,
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text(
                                                text = previewText.take(1600).ifBlank { "(empty snapshot)" },
                                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                                maxLines = 10,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.padding(8.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { historyTargetPath = null }) { Text("Close") }
            }
        )
    }

    deleteConfirmNode?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteConfirmNode = null },
            title = { Text(if (target.isDirectory) "Delete folder?" else "Delete file?") },
            text = {
                Text(
                    if (target.isDirectory) {
                        "Delete '${target.relativePath}' and all files inside it? This cannot be undone."
                    } else {
                        "Delete '${target.relativePath}' from the workspace? This cannot be undone."
                    }
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        scope.launch {
                            storage.deletePath(projectId, target.relativePath)
                            onFileMutated(target.relativePath)
                            repository.logAudit(projectId, "delete_file", target.relativePath, "Deleted via File Manager", "OK")
                            deleteConfirmNode = null
                            refresh()
                            snackbarHostState.showSnackbar("Deleted ${target.relativePath}")
                        }
                    },
                    modifier = Modifier.testTag("fm_confirm_delete_button")
                ) { Text("Delete", color = RoseError) }
            },
            dismissButton = {
                TextButton(onClick = { deleteConfirmNode = null }) { Text("Cancel") }
            }
        )
    }

    if (showBulkDeleteConfirm) {
        val count = selectedPaths.size
        AlertDialog(
            onDismissRequest = { showBulkDeleteConfirm = false },
            title = { Text("Delete $count selected item(s)?") },
            text = { Text("Selected files and folders (including any nested contents) will be permanently deleted.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        scope.launch {
                            selectedPaths.forEach { path ->
                                storage.deletePath(projectId, path)
                                onFileMutated(path)
                                repository.logAudit(projectId, "bulk_delete", path, "Deleted", "OK")
                            }
                            selectedPaths = emptySet()
                            multiSelectMode = false
                            showBulkDeleteConfirm = false
                            refresh()
                            snackbarHostState.showSnackbar("Deleted $count item(s)")
                        }
                    },
                    modifier = Modifier.testTag("fm_confirm_bulk_delete_button")
                ) { Text("Delete All", color = RoseError) }
            },
            dismissButton = {
                TextButton(onClick = { showBulkDeleteConfirm = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun FileManagerActionIcons(
    multiSelectMode: Boolean,
    selectedCount: Int,
    onDeleteSelected: () -> Unit,
    onNewFile: () -> Unit,
    onNewFolder: () -> Unit,
    onExportZip: () -> Unit
) {
    if (multiSelectMode && selectedCount > 0) {
        IconButton(onClick = onDeleteSelected) {
            Icon(Icons.Rounded.Delete, contentDescription = "Delete selected", tint = RoseError)
        }
    }
    IconButton(onClick = onNewFile, modifier = Modifier.testTag("fm_new_file")) {
        Icon(Icons.Rounded.Add, contentDescription = "New file")
    }
    IconButton(onClick = onNewFolder, modifier = Modifier.testTag("fm_new_folder")) {
        Icon(Icons.Rounded.CreateNewFolder, contentDescription = "New folder")
    }
    IconButton(onClick = onExportZip) {
        Icon(Icons.Rounded.Upload, contentDescription = "Export ZIP")
    }
}

@Composable
private fun FileNodeRow(
    node: WorkspaceFileNode,
    isCollapsed: Boolean,
    multiSelectMode: Boolean,
    isSelected: Boolean,
    onClick: () -> Unit,
    onRename: () -> Unit,
    onMove: () -> Unit,
    onDuplicate: () -> Unit,
    onCopy: () -> Unit,
    onPasteIntoFolder: (() -> Unit)?,
    onHistory: () -> Unit,
    onAskAi: () -> Unit,
    onDelete: () -> Unit
) {
    var menuOpen by remember { mutableStateOf(false) }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = MaterialTheme.shapes.small,
        color = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        border = if (isSelected) BorderStroke(1.dp, ElectricCyan) else null
    ) {
        Row(
            modifier = Modifier
                .padding(start = (8 + node.depth * 14).dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (multiSelectMode) {
                Icon(
                    imageVector = if (isSelected) Icons.Rounded.CheckBox else Icons.Rounded.CheckBoxOutlineBlank,
                    contentDescription = null,
                    tint = ElectricCyan,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(6.dp))
            }
            if (node.isDirectory) {
                Icon(
                    imageVector = if (isCollapsed) Icons.Rounded.ChevronRight else Icons.Rounded.ExpandMore,
                    contentDescription = if (isCollapsed) "Expand folder" else "Collapse folder",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(2.dp))
            } else {
                Spacer(Modifier.width(18.dp))
            }
            Icon(
                imageVector = if (node.isDirectory) {
                    if (isCollapsed) Icons.Rounded.Folder else Icons.Rounded.FolderOpen
                } else Icons.AutoMirrored.Rounded.InsertDriveFile,
                contentDescription = null,
                tint = if (node.isDirectory) AmberWarning else ElectricCyan,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = node.name,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!node.isDirectory) {
                    Text(
                        text = "${node.sizeBytes} B",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            IconButton(onClick = { menuOpen = true }) {
                Icon(Icons.Rounded.MoreVert, contentDescription = "File options", modifier = Modifier.size(18.dp))
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                if (onPasteIntoFolder != null) {
                    DropdownMenuItem(
                        text = { Text("Paste Here", color = ElectricCyan) },
                        leadingIcon = { Icon(Icons.Rounded.ContentCopy, null, tint = ElectricCyan) },
                        onClick = { menuOpen = false; onPasteIntoFolder() }
                    )
                }
                if (!node.isDirectory) {
                    DropdownMenuItem(
                        text = { Text("Ask AI About File") },
                        leadingIcon = { Icon(Icons.Rounded.AutoAwesome, null, tint = ElectricCyan) },
                        onClick = { menuOpen = false; onAskAi() }
                    )
                }
                DropdownMenuItem(
                    text = { Text("Rename") },
                    leadingIcon = { Icon(Icons.Rounded.DriveFileRenameOutline, null) },
                    onClick = { menuOpen = false; onRename() }
                )
                DropdownMenuItem(
                    text = { Text("Move") },
                    leadingIcon = { Icon(Icons.AutoMirrored.Rounded.DriveFileMove, null) },
                    onClick = { menuOpen = false; onMove() }
                )
                if (!node.isDirectory) {
                    DropdownMenuItem(
                        text = { Text("Duplicate") },
                        leadingIcon = { Icon(Icons.Rounded.ContentCopy, null) },
                        onClick = { menuOpen = false; onDuplicate() }
                    )
                    DropdownMenuItem(
                        text = { Text("Copy") },
                        leadingIcon = { Icon(Icons.Rounded.ContentCopy, null) },
                        onClick = { menuOpen = false; onCopy() }
                    )
                    DropdownMenuItem(
                        text = { Text("Version History") },
                        leadingIcon = { Icon(Icons.Rounded.History, null) },
                        onClick = { menuOpen = false; onHistory() }
                    )
                }
                DropdownMenuItem(
                    text = { Text("Delete", color = RoseError) },
                    leadingIcon = { Icon(Icons.Rounded.Delete, null, tint = RoseError) },
                    onClick = { menuOpen = false; onDelete() }
                )
            }
        }
    }
}

internal fun resolveSafDisplayName(context: Context, uri: Uri): String? {
    return runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
        }?.takeIf { it.isNotBlank() }?.replace(Regex("[^a-zA-Z0-9._-]"), "_")
    }.getOrNull()
}
