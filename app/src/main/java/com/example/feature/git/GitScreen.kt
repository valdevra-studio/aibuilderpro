package com.example.feature.git

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.AccountTree
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.ai.AiRequest
import com.example.core.ai.AiStreamEvent
import com.example.core.ai.UnifiedAiEngine
import com.example.core.common.AiProviderType
import com.example.core.common.SettingsPreferences
import com.example.core.common.StudioSettings
import com.example.core.database.GitCommitEntity
import com.example.core.database.GitWorkingDiff
import com.example.core.database.StudioRepository
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalSyntaxPalette
import com.example.ui.theme.RoseError
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun GitScreen(
    projectId: String,
    repository: StudioRepository,
    aiEngine: UnifiedAiEngine,
    settingsPrefs: SettingsPreferences,
    embeddedInWorkspace: Boolean = false,
    onOpenFileInEditor: (String) -> Unit = {},
    onFileDiscarded: (String) -> Unit = {},
    onWorkspaceRestored: () -> Unit = {},
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val syntaxPalette = LocalSyntaxPalette.current

    val settings by settingsPrefs.settings.collectAsStateWithLifecycle(initialValue = StudioSettings())
    val project by repository.observeProject(projectId).collectAsStateWithLifecycle(initialValue = null)
    val commits by repository.observeGitCommits(projectId).collectAsStateWithLifecycle(initialValue = emptyList())

    var workingDiffs by remember { mutableStateOf<List<GitWorkingDiff>>(emptyList()) }
    var commitMessage by remember { mutableStateOf("") }
    var isGeneratingCommitMsg by remember { mutableStateOf(false) }
    var showBranchDialog by remember { mutableStateOf(false) }
    var restoreConfirm by remember { mutableStateOf<GitCommitEntity?>(null) }
    var discardConfirmPath by remember { mutableStateOf<String?>(null) }
    var showDiscardAllConfirm by remember { mutableStateOf(false) }
    var inspectingCommit by remember { mutableStateOf<GitCommitEntity?>(null) }
    var inspectedCommitDiffs by remember { mutableStateOf<List<GitWorkingDiff>>(emptyList()) }

    suspend fun refreshDiff() {
        workingDiffs = repository.computeWorkingDiff(projectId)
    }

    LaunchedEffect(projectId, commits.size) { refreshDiff() }

    Scaffold(
        contentWindowInsets = if (embeddedInWorkspace) WindowInsets(0, 0, 0, 0) else WindowInsets.navigationBars,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            if (!embeddedInWorkspace) {
                TopAppBar(
                    title = {
                        Column {
                            Text("Git & Version Control", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Branch: ${project?.gitBranch ?: "main"} · ${commits.size} commits",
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
                        OutlinedButton(
                            onClick = { showBranchDialog = true },
                            modifier = Modifier.padding(end = 8.dp)
                        ) {
                            Icon(Icons.Rounded.AccountTree, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(project?.gitBranch ?: "main")
                        }
                    }
                )
            }
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .testTag("git_list"),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (embeddedInWorkspace) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "Branch: ${project?.gitBranch ?: "main"} · ${commits.size} commits",
                            style = MaterialTheme.typography.labelMedium,
                            color = ElectricCyan,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedButton(onClick = { showBranchDialog = true }) {
                            Icon(Icons.Rounded.AccountTree, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Switch Branch")
                        }
                    }
                }
            }

            item {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Commit Changes (${workingDiffs.size} modified)", style = MaterialTheme.typography.titleSmall)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedTextField(
                                value = commitMessage,
                                onValueChange = { commitMessage = it },
                                placeholder = { Text("Commit message (e.g. feat: add checkout flow)") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                enabled = workingDiffs.isNotEmpty() && !isGeneratingCommitMsg,
                                onClick = {
                                    isGeneratingCommitMsg = true
                                    scope.launch {
                                        runCatching {
                                            val diffSummary = workingDiffs.take(10).joinToString("\n") {
                                                "${it.changeType} ${it.path}: ${it.diffLines.take(4).joinToString(" | ")}"
                                            }
                                            val provider = AiProviderType.fromId(settings.activeProviderId)
                                            val acc = StringBuilder()
                                            aiEngine.stream(
                                                provider = provider,
                                                request = AiRequest(
                                                    prompt = diffSummary,
                                                    systemInstruction = "Generate a single concise conventional git commit message (under 65 chars, no quotes).",
                                                    modelId = settings.activeModelId,
                                                    temperature = 0.2
                                                ),
                                                profile = settings.resourceProfile,
                                                autoFallback = settings.autoFallbackEnabled
                                            ).collect { evt ->
                                                if (evt is AiStreamEvent.Delta) acc.append(evt.text)
                                                if (evt is AiStreamEvent.Completed) {
                                                    val msg = evt.fullText.ifBlank { acc.toString() }.lines().firstOrNull().orEmpty().trim().trim('"', '`')
                                                    if (msg.isNotBlank()) commitMessage = msg.take(72)
                                                }
                                            }
                                        }.onFailure { err ->
                                            snackbarHostState.showSnackbar(err.localizedMessage ?: "AI commit message failed")
                                        }
                                        isGeneratingCommitMsg = false
                                    }
                                },
                                modifier = Modifier.testTag("git_ai_commit_msg_btn")
                            ) {
                                Icon(Icons.Rounded.AutoAwesome, contentDescription = "AI generate commit message", tint = ElectricCyan)
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    scope.launch {
                                        val c = repository.commitProject(projectId, commitMessage)
                                        commitMessage = ""
                                        refreshDiff()
                                        snackbarHostState.showSnackbar("Committed ${c.id} on ${c.branch}")
                                    }
                                },
                                modifier = Modifier.testTag("git_commit_button")
                            ) {
                                Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Commit Snapshot")
                            }
                            OutlinedButton(onClick = {
                                scope.launch {
                                    repository.initGit(projectId)
                                    refreshDiff()
                                    snackbarHostState.showSnackbar("Repository initialized")
                                }
                            }) {
                                Text("Git Init")
                            }
                            OutlinedButton(onClick = {
                                scope.launch {
                                    val existing = repository.storage.readFile(projectId, ".gitignore")
                                    if (existing.isBlank()) {
                                        repository.storage.writeFile(
                                            projectId,
                                            ".gitignore",
                                            ".env\n.gradle/\nbuild/\ndist/\nnode_modules/\n__pycache__/\n*.log\n"
                                        )
                                        refreshDiff()
                                    }
                                    onOpenFileInEditor(".gitignore")
                                }
                            }) {
                                Text(".gitignore")
                            }
                        }
                    }
                }
            }

            if (workingDiffs.isNotEmpty()) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Working Tree Diff", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                        TextButton(onClick = { showDiscardAllConfirm = true }) {
                            Text("Discard All", color = RoseError)
                        }
                    }
                }
                items(workingDiffs, key = { it.path }) { diff ->
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = diff.changeType,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = when (diff.changeType) {
                                        "ADDED" -> EmeraldSuccess
                                        "DELETED" -> RoseError
                                        else -> AmberWarning
                                    }
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = diff.path,
                                    style = MaterialTheme.typography.labelMedium,
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable { if (diff.changeType != "DELETED") onOpenFileInEditor(diff.path) }
                                )
                                val addedLines = diff.diffLines.count { it.startsWith("+") }
                                val removedLines = diff.diffLines.count { it.startsWith("-") }
                                Text(
                                    text = "+$addedLines / -$removedLines",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                IconButton(
                                    onClick = { discardConfirmPath = diff.path },
                                    modifier = Modifier.testTag("git_discard_${diff.path}")
                                ) {
                                    Icon(Icons.AutoMirrored.Rounded.Undo, contentDescription = "Discard file changes", tint = RoseError, modifier = Modifier.size(18.dp))
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            diff.diffLines.forEach { dl ->
                                val isAdd = dl.startsWith("+")
                                val isDel = dl.startsWith("-")
                                Text(
                                    text = dl,
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                    color = when {
                                        isAdd -> syntaxPalette.diffAddedText
                                        isDel -> syntaxPalette.diffRemovedText
                                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(
                                            when {
                                                isAdd -> syntaxPalette.diffAddedBg
                                                isDel -> syntaxPalette.diffRemovedBg
                                                else -> MaterialTheme.colorScheme.surfaceContainerLow
                                            }
                                        )
                                        .padding(horizontal = 6.dp, vertical = 1.dp)
                                )
                            }
                        }
                    }
                }
            }

            item {
                Text("Commit History (${commits.size})", style = MaterialTheme.typography.titleSmall)
            }

            items(commits, key = { it.id }) { c ->
                val fmt = remember(c.createdAt) {
                    SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date(c.createdAt))
                }
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.clickable {
                        inspectingCommit = c
                        scope.launch {
                            inspectedCommitDiffs = repository.getCommitDiffs(projectId, c)
                        }
                    }
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(c.message, style = MaterialTheme.typography.titleSmall)
                            Text(
                                "${c.id} · ${c.branch} · ${c.filesChangedCount} files · $fmt",
                                style = MaterialTheme.typography.labelSmall,
                                color = ElectricCyan
                            )
                            if (c.diffSummary.isNotBlank()) {
                                Text(
                                    c.diffSummary,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1
                                )
                            }
                        }
                        TextButton(onClick = { restoreConfirm = c }) {
                            Icon(Icons.Rounded.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Restore")
                        }
                    }
                }
            }
        }
    }

    inspectingCommit?.let { commit ->
        AlertDialog(
            onDismissRequest = { inspectingCommit = null },
            title = { Text("Commit ${commit.id}: ${commit.message}") },
            text = {
                LazyColumn(
                    modifier = Modifier.heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (inspectedCommitDiffs.isEmpty()) {
                        item {
                            Text("No file deltas recorded for this snapshot.", style = MaterialTheme.typography.bodySmall)
                        }
                    } else {
                        items(inspectedCommitDiffs) { diff ->
                            Column {
                                Text(
                                    "${diff.changeType}: ${diff.path}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = when (diff.changeType) {
                                        "ADDED" -> EmeraldSuccess
                                        "DELETED" -> RoseError
                                        else -> AmberWarning
                                    }
                                )
                                diff.diffLines.take(12).forEach { dl ->
                                    Text(
                                        dl,
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                        color = when {
                                            dl.startsWith("+") -> syntaxPalette.diffAddedText
                                            dl.startsWith("-") -> syntaxPalette.diffRemovedText
                                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val target = commit
                    inspectingCommit = null
                    restoreConfirm = target
                }) { Text("Restore Snapshot") }
            },
            dismissButton = {
                TextButton(onClick = { inspectingCommit = null }) { Text("Close") }
            }
        )
    }

    discardConfirmPath?.let { path ->
        AlertDialog(
            onDismissRequest = { discardConfirmPath = null },
            title = { Text("Discard changes to $path?") },
            text = { Text("This will revert the file to the latest committed snapshot (or remove it if untracked).") },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        val ok = repository.discardWorkingFile(projectId, path)
                        if (ok) onFileDiscarded(path)
                        refreshDiff()
                        discardConfirmPath = null
                        snackbarHostState.showSnackbar(if (ok) "Discarded changes in $path" else "Could not discard $path")
                    }
                }) { Text("Discard", color = RoseError) }
            },
            dismissButton = {
                TextButton(onClick = { discardConfirmPath = null }) { Text("Cancel") }
            }
        )
    }

    if (showDiscardAllConfirm) {
        AlertDialog(
            onDismissRequest = { showDiscardAllConfirm = false },
            title = { Text("Discard all ${workingDiffs.size} change(s)?") },
            text = { Text("This will revert all modified files to the latest snapshot and delete untracked files.") },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        val n = repository.discardAllWorkingFiles(projectId)
                        if (n > 0) onWorkspaceRestored()
                        refreshDiff()
                        showDiscardAllConfirm = false
                        snackbarHostState.showSnackbar("Discarded changes across $n file(s)")
                    }
                }) { Text("Discard All", color = RoseError) }
            },
            dismissButton = {
                TextButton(onClick = { showDiscardAllConfirm = false }) { Text("Cancel") }
            }
        )
    }

    if (showBranchDialog) {
        var branchName by remember { mutableStateOf(project?.gitBranch ?: "main") }
        val knownBranches = remember(commits, project?.gitBranch) {
            (listOf("main") + listOfNotNull(project?.gitBranch) + commits.map { it.branch }).distinct()
        }
        AlertDialog(
            onDismissRequest = { showBranchDialog = false },
            title = { Text("Switch or Create Branch") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (knownBranches.isNotEmpty()) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            knownBranches.forEach { b ->
                                FilterChip(
                                    selected = branchName == b,
                                    onClick = { branchName = b },
                                    label = { Text(b) }
                                )
                            }
                        }
                    }
                    OutlinedTextField(
                        value = branchName,
                        onValueChange = { branchName = it },
                        label = { Text("Branch name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = branchName.isNotBlank(),
                    onClick = {
                        scope.launch {
                            repository.switchOrCreateBranch(projectId, branchName)
                            showBranchDialog = false
                        }
                    }
                ) { Text("Switch") }
            },
            dismissButton = { TextButton(onClick = { showBranchDialog = false }) { Text("Cancel") } }
        )
    }

    restoreConfirm?.let { commit ->
        AlertDialog(
            onDismissRequest = { restoreConfirm = null },
            title = { Text("Restore commit ${commit.id}?") },
            text = {
                Text(
                    if (workingDiffs.isNotEmpty()) {
                        "Warning: You have ${workingDiffs.size} uncommitted change(s). Restoring will replace working files with snapshot '${commit.message}'."
                    } else {
                        "Restore workspace files to snapshot '${commit.message}'?"
                    }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        val n = repository.restoreCommit(projectId, commit)
                        onWorkspaceRestored()
                        refreshDiff()
                        restoreConfirm = null
                        snackbarHostState.showSnackbar("Restored $n files from ${commit.id}")
                    }
                }) { Text("Restore", color = AmberWarning) }
            },
            dismissButton = { TextButton(onClick = { restoreConfirm = null }) { Text("Cancel") } }
        )
    }
}
