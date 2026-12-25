package com.example.feature.codeeditor

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.FormatAlignLeft
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.automirrored.rounded.WrapText
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.FindReplace
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.TextDecrease
import androidx.compose.material.icons.rounded.TextIncrease
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.agent.ProCodeQualityValidator
import com.example.core.agent.ProQualityReport
import com.example.core.ai.UnifiedAiEngine
import com.example.core.common.BuildDiagnostic
import com.example.core.common.DiagnosticSeverity
import com.example.core.common.FrameworkType
import com.example.core.common.SettingsPreferences
import com.example.core.database.StudioRepository
import com.example.core.storage.IndexedSymbol
import com.example.core.storage.ProjectIndexer
import com.example.core.storage.StaticAnalyzer
import com.example.core.storage.WorkspaceStorage
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.DarkSyntaxPalette
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LightSyntaxPalette
import com.example.ui.theme.RoseError
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield

data class EditorTabState(
    val path: String,
    val value: TextFieldValue,
    val isDirty: Boolean = false,
    val undoStack: List<TextFieldValue> = emptyList(),
    val redoStack: List<TextFieldValue> = emptyList()
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CodeEditorScreen(
    projectId: String,
    initialFilePath: String?,
    jumpToLine: Int? = null,
    fileOpenNonce: Int = 0,
    repository: StudioRepository,
    storage: WorkspaceStorage,
    indexer: ProjectIndexer,
    analyzer: StaticAnalyzer,
    aiEngine: UnifiedAiEngine,
    settingsPrefs: SettingsPreferences,
    embeddedInWorkspace: Boolean = false,
    sharedTabs: SnapshotStateList<EditorTabState>? = null,
    sharedActiveIndex: Int? = null,
    onActiveIndexChange: ((Int) -> Unit)? = null,
    sharedDarkMode: Boolean? = null,
    onDarkModeChange: ((Boolean) -> Unit)? = null,
    sharedFontSizeSp: Int? = null,
    onFontSizeChange: ((Int) -> Unit)? = null,
    sharedWordWrap: Boolean? = null,
    onWordWrapChange: ((Boolean) -> Unit)? = null,
    onConsumePendingFile: () -> Unit = {},
    onUnsavedCountChanged: (Int) -> Unit = {},
    onDiagnosticsCountChanged: (Int) -> Unit = {},
    onBack: () -> Unit,
    onOpenFileManager: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val localTabs = remember { mutableStateListOf<EditorTabState>() }
    val tabs = sharedTabs ?: localTabs
    var localActiveIndex by remember { mutableIntStateOf(0) }
    val activeIndex = sharedActiveIndex ?: localActiveIndex
    fun setActiveIndex(value: Int) {
        if (onActiveIndexChange != null) onActiveIndexChange(value) else localActiveIndex = value
    }

    var localDarkMode by remember { mutableStateOf(true) }
    val editorDarkMode = sharedDarkMode ?: localDarkMode
    fun setEditorDarkMode(value: Boolean) {
        if (onDarkModeChange != null) onDarkModeChange(value) else localDarkMode = value
    }

    var localFontSizeSp by remember { mutableIntStateOf(13) }
    val fontSizeSp = sharedFontSizeSp ?: localFontSizeSp
    fun setFontSizeSp(value: Int) {
        if (onFontSizeChange != null) onFontSizeChange(value) else localFontSizeSp = value
    }

    var localWordWrap by remember { mutableStateOf(false) }
    val wordWrap = sharedWordWrap ?: localWordWrap
    fun setWordWrap(value: Boolean) {
        if (onWordWrapChange != null) onWordWrapChange(value) else localWordWrap = value
    }
    val palette = if (editorDarkMode) DarkSyntaxPalette else LightSyntaxPalette

    var projectSymbols by remember { mutableStateOf<List<IndexedSymbol>>(emptyList()) }
    var diagnostics by remember { mutableStateOf<List<BuildDiagnostic>>(emptyList()) }
    var qualityReport by remember { mutableStateOf<ProQualityReport?>(null) }
    var activeFrameworkName by remember { mutableStateOf("") }
    var showDiagnostics by remember { mutableStateOf(false) }
    var showFindReplace by remember { mutableStateOf(false) }
    var showSymbolSearch by remember { mutableStateOf(false) }
    var showGoToLine by remember { mutableStateOf(false) }
    var confirmCloseTabIdx by remember { mutableStateOf<Int?>(null) }

    var showAiAssistSheet by remember { mutableStateOf(false) }
    var aiInitialPrompt by remember { mutableStateOf("") }

    var findQuery by remember { mutableStateOf("") }
    var replaceQuery by remember { mutableStateOf("") }
    var findCaseSensitive by remember { mutableStateOf(false) }
    var currentMatchIndex by remember { mutableIntStateOf(0) }

    val editorVerticalScroll = rememberScrollState()
    val density = androidx.compose.ui.platform.LocalDensity.current

    fun lineOffset(text: String, targetLine: Int): Int {
        var offset = 0
        val lines = text.lines()
        for (i in 0 until (targetLine - 1).coerceIn(0, lines.size)) {
            offset += lines[i].length + 1
        }
        return offset.coerceIn(0, text.length)
    }

    suspend fun scrollToLine(targetLine: Int) {
        if (targetLine <= 1) {
            editorVerticalScroll.scrollTo(0)
            return
        }
        // Wait for Compose layout pass when a new tab was just opened
        yield()
        delay(36)
        val lineHeightPx = with(density) { (fontSizeSp + 7).sp.toPx() }
        val targetY = ((targetLine - 2).coerceAtLeast(0) * lineHeightPx).toInt()
        val maxScroll = editorVerticalScroll.maxValue
        editorVerticalScroll.animateScrollTo(if (maxScroll > 0) targetY.coerceAtMost(maxScroll) else targetY)
    }

    fun closeTabAt(index: Int) {
        if (index !in tabs.indices) return
        tabs.removeAt(index)
        when {
            tabs.isEmpty() -> setActiveIndex(0)
            index < activeIndex -> setActiveIndex((activeIndex - 1).coerceAtLeast(0))
            activeIndex >= tabs.size -> setActiveIndex((tabs.size - 1).coerceAtLeast(0))
        }
    }

    suspend fun openFile(path: String, line: Int? = null) {
        val existingIdx = tabs.indexOfFirst { it.path == path }
        if (existingIdx >= 0) {
            setActiveIndex(existingIdx)
            if (line != null && line >= 1) {
                val tab = tabs[existingIdx]
                val offset = lineOffset(tab.value.text, line)
                tabs[existingIdx] = tab.copy(value = tab.value.copy(selection = TextRange(offset)))
                scrollToLine(line)
            }
            return
        }
        val content = storage.readFile(projectId, path)
        val initialSelection = if (line != null && line > 1) TextRange(lineOffset(content, line)) else TextRange.Zero
        tabs.add(EditorTabState(path = path, value = TextFieldValue(content, initialSelection)))
        setActiveIndex(tabs.lastIndex)
        if (line != null && line > 1) {
            scrollToLine(line)
        }
    }

    suspend fun refreshAnalysis() {
        projectSymbols = indexer.extractSymbols(projectId)
        val baseDiags = analyzer.analyzeProject(projectId)
        val proj = repository.getProject(projectId)
        val fw = proj?.let { FrameworkType.fromId(it.frameworkId) } ?: FrameworkType.KOTLIN_COMPOSE
        activeFrameworkName = fw.displayName
        val quality = ProCodeQualityValidator.auditWorkspace(projectId, fw, storage, baseDiags)
        qualityReport = quality
        diagnostics = (baseDiags + quality.extraDiagnostics)
            .distinctBy { "${it.filePath}:${it.line}:${it.rule}:${it.message}" }
        onDiagnosticsCountChanged(diagnostics.size)
    }

    suspend fun syncCleanTabsWithDisk() {
        val existingPaths = storage.listSourcePaths(projectId).toSet()
        for (i in tabs.indices.reversed()) {
            val tab = tabs[i]
            if (tab.path !in existingPaths && !tab.isDirty) {
                closeTabAt(i)
            } else if (!tab.isDirty) {
                val diskContent = storage.readFile(projectId, tab.path)
                if (diskContent != tab.value.text) {
                    tabs[i] = tab.copy(value = TextFieldValue(diskContent, TextRange.Zero))
                }
            }
        }
        if (activeIndex >= tabs.size) {
            setActiveIndex((tabs.size - 1).coerceAtLeast(0))
        }
    }

    LaunchedEffect(projectId, fileOpenNonce) {
        syncCleanTabsWithDisk()
        refreshAnalysis()
        if (!initialFilePath.isNullOrBlank()) {
            openFile(initialFilePath, jumpToLine)
            onConsumePendingFile()
        } else if (tabs.isEmpty()) {
            val paths = storage.listSourcePaths(projectId)
            val first = paths.firstOrNull { !it.startsWith(".") } ?: paths.firstOrNull()
            if (first != null) openFile(first)
        }
    }

    val dirtyCount = tabs.count { it.isDirty }
    LaunchedEffect(dirtyCount) {
        onUnsavedCountChanged(dirtyCount)
    }

    val activeTab = tabs.getOrNull(activeIndex)
    val activeLanguage = activeTab?.let { CodeLanguage.detect(it.path) } ?: CodeLanguage.PLAIN
    val fileDiagnostics = remember(diagnostics, activeTab?.path) {
        if (activeTab == null) emptyList()
        else diagnostics.filter { it.filePath == activeTab.path }
    }

    val currentWordPrefix = remember(activeTab?.value) {
        val v = activeTab?.value ?: return@remember ""
        val cursor = v.selection.start.coerceIn(0, v.text.length)
        val before = v.text.substring(0, cursor)
        before.takeLastWhile { it.isLetterOrDigit() || it == '_' }
    }

    val autocompleteSuggestions = remember(currentWordPrefix, activeLanguage, activeTab?.value?.text, projectSymbols) {
        if (activeTab == null) emptyList()
        else CodeSyntaxEngine.suggestCompletions(
            prefix = currentWordPrefix,
            language = activeLanguage,
            currentBuffer = activeTab.value.text,
            projectSymbols = projectSymbols
        )
    }

    fun updateActiveValue(newValue: TextFieldValue, pushUndo: Boolean = true) {
        val tab = tabs.getOrNull(activeIndex) ?: return
        val changed = newValue.text != tab.value.text
        val newUndo = if (pushUndo && changed) {
            (tab.undoStack + tab.value).takeLast(35)
        } else tab.undoStack
        tabs[activeIndex] = tab.copy(
            value = newValue,
            isDirty = changed || tab.isDirty,
            undoStack = newUndo,
            redoStack = if (pushUndo && changed) emptyList() else tab.redoStack
        )
    }

    fun saveTab(index: Int, closeAfter: Boolean = false) {
        val tab = tabs.getOrNull(index) ?: return
        scope.launch {
            storage.writeFile(projectId, tab.path, tab.value.text, saveHistorySnapshot = true)
            repository.logAudit(projectId, "edit_file", tab.path, "Saved ${tab.value.text.length} chars", "OK")
            if (closeAfter) {
                closeTabAt(index)
            } else {
                tabs[index] = tab.copy(isDirty = false)
            }
            refreshAnalysis()
            snackbarHostState.showSnackbar("Saved ${tab.path}")
        }
    }

    fun saveAllDirtyTabs() {
        val dirtyIndices = tabs.indices.filter { tabs[it].isDirty }
        if (dirtyIndices.isEmpty()) return
        scope.launch {
            for (i in dirtyIndices) {
                val tab = tabs.getOrNull(i) ?: continue
                storage.writeFile(projectId, tab.path, tab.value.text, saveHistorySnapshot = true)
                repository.logAudit(projectId, "edit_file", tab.path, "Saved ${tab.value.text.length} chars", "OK")
                tabs[i] = tab.copy(isDirty = false)
            }
            refreshAnalysis()
            snackbarHostState.showSnackbar("Saved ${dirtyIndices.size} file(s)")
        }
    }

    Scaffold(
        contentWindowInsets = if (embeddedInWorkspace) WindowInsets(0, 0, 0, 0) else WindowInsets.navigationBars,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            if (!embeddedInWorkspace) {
                TopAppBar(
                    title = {
                        Column {
                            Text(
                                text = activeTab?.path?.substringAfterLast('/') ?: "Code Editor",
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${activeLanguage.label} · ${fileDiagnostics.size} issues",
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
                        IconButton(onClick = onOpenFileManager) {
                            Icon(Icons.Rounded.FolderOpen, contentDescription = "Open file explorer")
                        }
                        IconButton(onClick = { showSymbolSearch = true }) {
                            Icon(Icons.Rounded.Search, contentDescription = "Symbol search")
                        }
                        IconButton(onClick = { showFindReplace = !showFindReplace }) {
                            Icon(Icons.Rounded.FindReplace, contentDescription = "Find & replace")
                        }
                        IconButton(
                            onClick = { saveTab(activeIndex) },
                            enabled = activeTab?.isDirty == true,
                            modifier = Modifier.testTag("editor_save_button")
                        ) {
                            Icon(
                                Icons.Rounded.Save,
                                contentDescription = "Save file",
                                tint = if (activeTab?.isDirty == true) ElectricCyan else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                )
            }
        },
        bottomBar = {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 3.dp
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(if (embeddedInWorkspace) Modifier.imePadding() else Modifier.navigationBarsPadding().imePadding())
                ) {
                    AnimatedVisibility(visible = autocompleteSuggestions.isNotEmpty()) {
                        LazyRow(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            items(autocompleteSuggestions) { suggestion ->
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .clickable {
                                            val tab = tabs.getOrNull(activeIndex) ?: return@clickable
                                            val cursor = tab.value.selection.start.coerceIn(0, tab.value.text.length)
                                            val startReplace = (cursor - currentWordPrefix.length).coerceAtLeast(0)
                                            val newText = tab.value.text.replaceRange(startReplace, cursor, suggestion)
                                            val newCursor = startReplace + suggestion.length
                                            updateActiveValue(TextFieldValue(newText, TextRange(newCursor)))
                                        }
                                ) {
                                    Text(
                                        text = suggestion,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = ElectricCyan,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                    )
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = {
                                val tab = tabs.getOrNull(activeIndex) ?: return@IconButton
                                val prev = tab.undoStack.lastOrNull() ?: return@IconButton
                                tabs[activeIndex] = tab.copy(
                                    value = prev,
                                    isDirty = true,
                                    undoStack = tab.undoStack.dropLast(1),
                                    redoStack = (tab.redoStack + tab.value).takeLast(35)
                                )
                            },
                            enabled = (activeTab?.undoStack?.isNotEmpty() == true)
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.Undo, contentDescription = "Undo")
                        }
                        IconButton(
                            onClick = {
                                val tab = tabs.getOrNull(activeIndex) ?: return@IconButton
                                val next = tab.redoStack.lastOrNull() ?: return@IconButton
                                tabs[activeIndex] = tab.copy(
                                    value = next,
                                    isDirty = true,
                                    undoStack = (tab.undoStack + tab.value).takeLast(35),
                                    redoStack = tab.redoStack.dropLast(1)
                                )
                            },
                            enabled = (activeTab?.redoStack?.isNotEmpty() == true)
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.Redo, contentDescription = "Redo")
                        }
                        IconButton(
                            onClick = {
                                val tab = tabs.getOrNull(activeIndex) ?: return@IconButton
                                val formatted = CodeSyntaxEngine.formatCode(tab.value.text, activeLanguage)
                                updateActiveValue(TextFieldValue(formatted, TextRange(0)))
                                scope.launch { snackbarHostState.showSnackbar("Formatted ${activeLanguage.label}") }
                            },
                            modifier = Modifier.testTag("editor_format_button")
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.FormatAlignLeft, contentDescription = "Format code")
                        }
                        IconButton(
                            onClick = {
                                val tab = tabs.getOrNull(activeIndex) ?: return@IconButton
                                val outcome = com.valdevra.sdk.codegen.ValdevraAutoRepair.repairGeneratedFile(
                                    path = tab.path,
                                    rawContent = tab.value.text
                                )
                                if (outcome.wasRepaired && outcome.content != tab.value.text) {
                                    updateActiveValue(TextFieldValue(outcome.content, TextRange(0)))
                                    scope.launch {
                                        snackbarHostState.showSnackbar("Auto-repaired: ${outcome.appliedFixes.joinToString(", ")}")
                                    }
                                } else {
                                    scope.launch {
                                        snackbarHostState.showSnackbar("No deterministic auto-repairs needed.")
                                    }
                                }
                            },
                            enabled = activeTab != null,
                            modifier = Modifier.testTag("editor_auto_repair_button")
                        ) {
                            Icon(Icons.Rounded.AutoFixHigh, contentDescription = "Zero-token auto-repair")
                        }
                        IconButton(
                            onClick = {
                                if (activeTab != null) {
                                    aiInitialPrompt = ""
                                    showAiAssistSheet = true
                                }
                            },
                            enabled = activeTab != null,
                            modifier = Modifier.testTag("editor_ai_assist_button")
                        ) {
                            Icon(Icons.Rounded.AutoAwesome, contentDescription = "AI Fix & Refactor", tint = ElectricCyan)
                        }
                        TextButton(onClick = { showGoToLine = true }) { Text("Line") }
                        TextButton(onClick = { showDiagnostics = !showDiagnostics }) {
                            Icon(
                                Icons.Rounded.BugReport,
                                contentDescription = null,
                                tint = if (diagnostics.any { it.severity == DiagnosticSeverity.ERROR }) RoseError else EmeraldSuccess,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text("${diagnostics.size}")
                        }
                        IconButton(onClick = { setWordWrap(!wordWrap) }) {
                            Icon(
                                Icons.AutoMirrored.Rounded.WrapText,
                                contentDescription = "Toggle word wrap",
                                tint = if (wordWrap) ElectricCyan else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(onClick = { setFontSizeSp((fontSizeSp - 1).coerceAtLeast(10)) }) {
                            Icon(Icons.Rounded.TextDecrease, contentDescription = "Decrease font")
                        }
                        IconButton(onClick = { setFontSizeSp((fontSizeSp + 1).coerceAtMost(20)) }) {
                            Icon(Icons.Rounded.TextIncrease, contentDescription = "Increase font")
                        }
                        IconButton(onClick = { setEditorDarkMode(!editorDarkMode) }) {
                            Icon(
                                if (editorDarkMode) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
                                contentDescription = "Toggle editor theme"
                            )
                        }
                        listOf("    ", "{", "}", "(", ")", ";", "=").forEach { sym ->
                            TextButton(onClick = {
                                val tab = tabs.getOrNull(activeIndex) ?: return@TextButton
                                val c = tab.value.selection.start.coerceIn(0, tab.value.text.length)
                                val inserted = tab.value.text.substring(0, c) + sym + tab.value.text.substring(c)
                                updateActiveValue(TextFieldValue(inserted, TextRange(c + sym.length)))
                            }) {
                                Text(if (sym == "    ") "TAB" else sym, fontFamily = JetBrainsMonoFontFamily)
                            }
                        }
                    }
                }
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (embeddedInWorkspace) {
                Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val cursorPos = activeTab?.let { tab ->
                            val idx = tab.value.selection.start.coerceIn(0, tab.value.text.length)
                            val before = tab.value.text.substring(0, idx)
                            val line = before.count { it == '\n' } + 1
                            val col = idx - before.lastIndexOf('\n')
                            "Ln $line, Col $col"
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = activeTab?.path ?: "No file open",
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = listOfNotNull(
                                    activeLanguage.label,
                                    "${fileDiagnostics.size} issues",
                                    cursorPos,
                                    "${fontSizeSp}sp"
                                ).joinToString(" · "),
                                style = MaterialTheme.typography.labelSmall,
                                color = ElectricCyan,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (dirtyCount > 1) {
                            TextButton(
                                onClick = { saveAllDirtyTabs() },
                                modifier = Modifier.testTag("editor_save_all_button")
                            ) {
                                Text("Save All ($dirtyCount)")
                            }
                        }
                        IconButton(onClick = { showSymbolSearch = true }) {
                            Icon(Icons.Rounded.Search, contentDescription = "Symbol search", modifier = Modifier.size(18.dp))
                        }
                        IconButton(onClick = { showFindReplace = !showFindReplace }) {
                            Icon(Icons.Rounded.FindReplace, contentDescription = "Find & replace", modifier = Modifier.size(18.dp))
                        }
                        IconButton(
                            onClick = { saveTab(activeIndex) },
                            enabled = activeTab?.isDirty == true,
                            modifier = Modifier.testTag("editor_save_button")
                        ) {
                            Icon(
                                Icons.Rounded.Save,
                                contentDescription = "Save file",
                                tint = if (activeTab?.isDirty == true) ElectricCyan else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }

            if (tabs.isNotEmpty()) {
                LazyRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(tabs.indices.toList()) { idx ->
                        val tab = tabs[idx]
                        val selected = idx == activeIndex
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                            border = if (selected) BorderStroke(1.dp, ElectricCyan) else null,
                            modifier = Modifier.clickable { setActiveIndex(idx) }
                        ) {
                            Row(
                                modifier = Modifier.padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = tab.path.substringAfterLast('/') + if (tab.isDirty) " *" else "",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (selected) ElectricCyan else MaterialTheme.colorScheme.onSurface
                                )
                                IconButton(
                                    onClick = {
                                        if (tab.isDirty) {
                                            confirmCloseTabIdx = idx
                                        } else {
                                            closeTabAt(idx)
                                        }
                                    }
                                ) {
                                    Icon(Icons.Rounded.Close, contentDescription = "Close tab", modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }

            AnimatedVisibility(visible = showFindReplace) {
                val findMatches = remember(activeTab?.value?.text, findQuery, findCaseSensitive) {
                    val text = activeTab?.value?.text.orEmpty()
                    if (findQuery.isEmpty()) emptyList()
                    else {
                        val opts = if (findCaseSensitive) emptySet() else setOf(RegexOption.IGNORE_CASE)
                        Regex.escape(findQuery).toRegex(opts).findAll(text).map { it.range }.toList()
                    }
                }
                val safeMatchIdx = if (findMatches.isEmpty()) 0 else currentMatchIndex.coerceIn(0, findMatches.lastIndex)

                fun jumpToMatch(idx: Int) {
                    val tab = tabs.getOrNull(activeIndex) ?: return
                    val range = findMatches.getOrNull(idx) ?: return
                    currentMatchIndex = idx
                    val lineNum = tab.value.text.substring(0, range.first).count { it == '\n' } + 1
                    updateActiveValue(
                        tab.value.copy(selection = TextRange(range.first, range.last + 1)),
                        pushUndo = false
                    )
                    scope.launch { scrollToLine(lineNum) }
                }

                Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                    Column(modifier = Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedTextField(
                                value = findQuery,
                                onValueChange = {
                                    findQuery = it
                                    currentMatchIndex = 0
                                },
                                placeholder = { Text("Find") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = replaceQuery,
                                onValueChange = { replaceQuery = it },
                                placeholder = { Text("Replace") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(onClick = { findCaseSensitive = !findCaseSensitive }) {
                                Text(
                                    "Aa",
                                    color = if (findCaseSensitive) ElectricCyan else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                text = if (findQuery.isEmpty()) "0/0" else if (findMatches.isEmpty()) "0/0" else "${safeMatchIdx + 1}/${findMatches.size}",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (findMatches.isNotEmpty()) ElectricCyan else AmberWarning
                            )
                            IconButton(
                                onClick = {
                                    if (findMatches.isNotEmpty()) {
                                        val prev = if (safeMatchIdx - 1 < 0) findMatches.lastIndex else safeMatchIdx - 1
                                        jumpToMatch(prev)
                                    }
                                },
                                enabled = findMatches.isNotEmpty()
                            ) {
                                Icon(Icons.Rounded.KeyboardArrowUp, contentDescription = "Previous match")
                            }
                            IconButton(
                                onClick = {
                                    if (findMatches.isNotEmpty()) {
                                        val next = (safeMatchIdx + 1) % findMatches.size
                                        jumpToMatch(next)
                                    }
                                },
                                enabled = findMatches.isNotEmpty()
                            ) {
                                Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "Next match")
                            }
                            Spacer(Modifier.weight(1f))
                            TextButton(
                                enabled = findMatches.isNotEmpty(),
                                onClick = {
                                    val tab = tabs.getOrNull(activeIndex) ?: return@TextButton
                                    val targetRange = findMatches.getOrNull(safeMatchIdx) ?: return@TextButton
                                    val updated = tab.value.text.replaceRange(targetRange.first, targetRange.last + 1, replaceQuery)
                                    val newCursor = targetRange.first + replaceQuery.length
                                    updateActiveValue(TextFieldValue(updated, TextRange(newCursor)))
                                }
                            ) { Text("Replace") }
                            TextButton(
                                enabled = findMatches.isNotEmpty(),
                                onClick = {
                                    val tab = tabs.getOrNull(activeIndex) ?: return@TextButton
                                    val opts = if (findCaseSensitive) emptySet() else setOf(RegexOption.IGNORE_CASE)
                                    val replaced = Regex.escape(findQuery).toRegex(opts)
                                        .replace(tab.value.text, Regex.escapeReplacement(replaceQuery))
                                    updateActiveValue(TextFieldValue(replaced, TextRange(0)))
                                    scope.launch { snackbarHostState.showSnackbar("Replaced ${findMatches.size} occurrence(s)") }
                                }
                            ) { Text("All") }
                        }
                    }
                }
            }

            AnimatedVisibility(visible = showDiagnostics) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            val scoreBadge = qualityReport?.let { " · Quality ${it.score}/100" }.orEmpty()
                            Text(
                                text = "Static Diagnostics (${diagnostics.size})$scoreBadge",
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.weight(1f)
                            )
                            val hasAutoFixable = ProCodeQualityValidator.hasAutoFixableDiagnostics(diagnostics, qualityReport)
                            if (hasAutoFixable) {
                                TextButton(
                                    onClick = {
                                        scope.launch {
                                            val proj = repository.getProject(projectId)
                                            val fw = proj?.let { FrameworkType.fromId(it.frameworkId) } ?: FrameworkType.KOTLIN_COMPOSE
                                            val fixed = ProCodeQualityValidator.autoFixDeterministicIssues(projectId, fw, storage, diagnostics)
                                            syncCleanTabsWithDisk()
                                            refreshAnalysis()
                                            snackbarHostState.showSnackbar(
                                                if (fixed.isNotEmpty()) "Auto-fixed ${fixed.size} file(s): ${fixed.joinToString()}"
                                                else "No automatic structural fixes needed."
                                            )
                                        }
                                    },
                                    modifier = Modifier.testTag("editor_autofix_button")
                                ) {
                                    Text("Auto-Fix")
                                }
                            }
                            if (fileDiagnostics.isNotEmpty() && activeTab != null) {
                                TextButton(onClick = {
                                    aiInitialPrompt = "Fix all ${fileDiagnostics.size} diagnostics in ${activeTab.path}."
                                    showAiAssistSheet = true
                                }) {
                                    Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(14.dp), tint = ElectricCyan)
                                    Spacer(Modifier.width(4.dp))
                                    Text("Fix with AI")
                                }
                            }
                        }
                        if (diagnostics.isEmpty()) {
                            Text("No static errors or warnings across project.", style = MaterialTheme.typography.bodySmall, color = EmeraldSuccess)
                        } else {
                            diagnostics.take(8).forEach { d ->
                                Text(
                                    text = "${d.severity.name}: ${d.filePath}:${d.line} — ${d.message}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (d.severity == DiagnosticSeverity.ERROR) RoseError else AmberWarning,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .minimumInteractiveComponentSize()
                                        .clickable {
                                            scope.launch { openFile(d.filePath, d.line) }
                                        }
                                        .padding(vertical = 4.dp)
                                )
                            }
                        }
                    }
                }
            }

            if (activeTab == null) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("No file open", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(8.dp))
                        TextButton(onClick = onOpenFileManager) {
                            Text("Browse Workspace Files")
                        }
                    }
                }
            } else {
                val lines = remember(activeTab.value.text) { activeTab.value.text.lines() }
                val highlighted = remember(activeTab.value.text, activeLanguage, palette) {
                    CodeSyntaxEngine.highlight(activeTab.value.text, activeLanguage, palette)
                }
                val lineHeightSp = (fontSizeSp + 7).sp

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(palette.background)
                        .verticalScroll(editorVerticalScroll)
                ) {
                    Row(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier
                                .background(palette.gutterBackground)
                                .padding(horizontal = 8.dp, vertical = 12.dp),
                            horizontalAlignment = Alignment.End
                        ) {
                            for (i in 1..lines.size.coerceAtLeast(1)) {
                                Text(
                                    text = i.toString(),
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontSize = fontSizeSp.sp,
                                        lineHeight = lineHeightSp
                                    ),
                                    color = palette.lineNumber
                                )
                            }
                        }

                        val hScrollMod = if (wordWrap) Modifier else Modifier.horizontalScroll(rememberScrollState())
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .then(hScrollMod)
                                .padding(12.dp)
                        ) {
                            BasicTextField(
                                value = activeTab.value,
                                onValueChange = { updateActiveValue(it) },
                                textStyle = MaterialTheme.typography.bodyMedium.copy(
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = fontSizeSp.sp,
                                    lineHeight = lineHeightSp,
                                    color = palette.plainText
                                ),
                                visualTransformation = { _ ->
                                    TransformedText(highlighted, OffsetMapping.Identity)
                                },
                                cursorBrush = SolidColor(ElectricCyan),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 420.dp)
                                    .testTag("code_editor_textfield")
                            )
                        }
                    }
                }
            }
        }
    }

    if (showAiAssistSheet && activeTab != null) {
        val symbolSummary = remember(projectSymbols) {
            indexer.buildSymbolMapSummary(projectSymbols, maxChars = 1_600)
        }
        AiEditorAssistSheet(
            filePath = activeTab.path,
            currentContent = activeTab.value.text,
            fileDiagnostics = fileDiagnostics,
            initialInstruction = aiInitialPrompt,
            aiEngine = aiEngine,
            settingsPrefs = settingsPrefs,
            frameworkName = activeFrameworkName,
            projectSymbolsSummary = symbolSummary,
            projectId = projectId,
            onApplyCode = { patched ->
                updateActiveValue(TextFieldValue(patched, TextRange(0)))
                scope.launch { snackbarHostState.showSnackbar("Applied AI patch to ${activeTab.path} (tap Save to persist)") }
            },
            onDismiss = { showAiAssistSheet = false }
        )
    }

    confirmCloseTabIdx?.let { idx ->
        val tab = tabs.getOrNull(idx)
        AlertDialog(
            onDismissRequest = { confirmCloseTabIdx = null },
            title = { Text("Save changes to ${tab?.path?.substringAfterLast('/')}?") },
            text = { Text("You have unsaved edits in this tab.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmCloseTabIdx = null
                    saveTab(idx, closeAfter = true)
                }) { Text("Save & Close") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        confirmCloseTabIdx = null
                        closeTabAt(idx)
                    }) { Text("Discard", color = RoseError) }
                    TextButton(onClick = { confirmCloseTabIdx = null }) { Text("Cancel") }
                }
            }
        )
    }

    if (showSymbolSearch) {
        var symQuery by remember { mutableStateOf("") }
        val filteredSyms = remember(symQuery, projectSymbols) {
            if (symQuery.isBlank()) projectSymbols.take(30)
            else projectSymbols.filter { it.name.contains(symQuery, ignoreCase = true) }.take(30)
        }
        AlertDialog(
            onDismissRequest = { showSymbolSearch = false },
            title = { Text("Symbol Search") },
            text = {
                Column {
                    OutlinedTextField(
                        value = symQuery,
                        onValueChange = { symQuery = it },
                        placeholder = { Text("Search classes, functions...") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    LazyColumn(modifier = Modifier.height(240.dp)) {
                        items(filteredSyms) { sym ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        showSymbolSearch = false
                                        scope.launch { openFile(sym.filePath, sym.line) }
                                    }
                                    .padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(sym.kind, style = MaterialTheme.typography.labelSmall, color = ElectricCyan)
                                Spacer(Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(sym.name, style = MaterialTheme.typography.bodyMedium)
                                    Text("${sym.filePath}:${sym.line}", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showSymbolSearch = false }) { Text("Close") } }
        )
    }

    if (showGoToLine) {
        var lineInput by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showGoToLine = false },
            title = { Text("Go to Line") },
            text = {
                OutlinedTextField(
                    value = lineInput,
                    onValueChange = { lineInput = it.filter(Char::isDigit) },
                    label = { Text("Line number") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val targetLine = (lineInput.toIntOrNull() ?: 1).coerceAtLeast(1)
                    val tab = tabs.getOrNull(activeIndex)
                    if (tab != null) {
                        val offset = lineOffset(tab.value.text, targetLine)
                        updateActiveValue(
                            tab.value.copy(selection = TextRange(offset)),
                            pushUndo = false
                        )
                        scope.launch { scrollToLine(targetLine) }
                    }
                    showGoToLine = false
                }) { Text("Jump") }
            },
            dismissButton = { TextButton(onClick = { showGoToLine = false }) { Text("Cancel") } }
        )
    }
}
